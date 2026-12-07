package studios.voiid.ResourceChest.packs;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientResourcePackStatus;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerResourcePackRemove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerResourcePackSend;
import java.net.URI;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.scheduler.BukkitTask;
import studios.voiid.ResourceChest.RCBootstrap;
import studios.voiid.ResourceChest.core.managers.AdventureManager;
import studios.voiid.ResourceChest.core.managers.ConfigManager;
import studios.voiid.ResourceChest.hosting.SimpleHost;
import studios.voiid.ResourceChest.listeners.PlayerProtection;

public final class PackDelivery implements AutoCloseable {
    private static final int MIN_PROTOCOL = ServerVersion.V_1_20_3.getProtocolVersion();
    private static final long PROGRESS_TIMEOUT = 6000;

    private record Offer(String name, String url, String hash, boolean local) {}

    private static final class Connection {
        final Player player;
        final List<UUID> installed = new ArrayList<>();
        final ArrayDeque<Offer> pending = new ArrayDeque<>();
        String loginAddress;
        Offer current;
        UUID id;
        int retries;
        boolean waitingForPrompt;
        BukkitTask task;
        BukkitTask promptTimeout;
        BukkitTask progressTimeout;

        Connection(Player player) {
            this.player = player;
        }
    }

    private final RCBootstrap plugin;
    private final ConfigManager config;
    private final SimpleHost host;
    private final PlayerProtection protection;
    private final AdventureManager adventure;
    private final Map<UUID, Connection> connections = new HashMap<>();
    private volatile boolean active = true;

    private final PacketListenerAbstract packets = new PacketListenerAbstract() {
        @Override
        public void onPacketReceive(PacketReceiveEvent event) {
            if (!active || event.getPacketType() != PacketType.Play.Client.RESOURCE_PACK_STATUS) return;
            Player player = event.getPlayer();
            if (player == null) return;
            var status = new WrapperPlayClientResourcePackStatus(event);
            UUID id = status.getPackId();
            String result = status.getResult().name();
            try {
                Bukkit.getScheduler().runTask(plugin, () -> receive(player, id, result));
            } catch (IllegalPluginAccessException shuttingDown) {
                // The scheduled callback is unnecessary once Bukkit disables the plugin.
            }
        }
    };

    public PackDelivery(RCBootstrap plugin, ConfigManager config, SimpleHost host,
                        PlayerProtection protection, AdventureManager adventure) {
        this.plugin = plugin;
        this.config = config;
        this.host = host;
        this.protection = protection;
        this.adventure = adventure;
        PacketEvents.getAPI().getEventManager().registerListener(packets);
    }

    public void rememberLogin(Player player, String hostname) {
        Connection connection = new Connection(player);
        connection.loginAddress = hostname;
        Connection previous = connections.get(player.getUniqueId());
        if (previous != null && previous.player.isOnline()) return;
        connections.put(player.getUniqueId(), connection);
        connection.task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline()) connections.remove(player.getUniqueId(), connection);
        }, 600L);
    }

    public void disconnect(Player player) {
        Connection connection = connections.get(player.getUniqueId());
        if (connection != null && connection.player == player) {
            connections.remove(player.getUniqueId(), connection);
            stop(connection, false);
        }
    }

    public void schedule(Player player) {
        Connection connection = connections.get(player.getUniqueId());
        if (connection == null || connection.player != player) {
            connection = new Connection(player);
            connections.put(player.getUniqueId(), connection);
        }
        stop(connection, true);
        if (!config.isLoaded()) return;
        Connection selected = connection;
        connection.task = Bukkit.getScheduler().runTaskLater(plugin, () -> offer(selected),
            config.getPromptDelay());
    }

    private void offer(Connection connection) {
        Player player = connection.player;
        if (!player.isOnline()) return;
        var client = PacketEvents.getAPI().getPlayerManager().getClientVersion(player);
        int protocol = client == null ? -1 : client.getProtocolVersion();
        if (protocol < MIN_PROTOCOL) {
            debug(connection, "Client protocol " + protocol + " is below 1.20.3");
            return;
        }
        URI base = host.baseFor(player, connection.loginAddress, Bukkit.getPort());
        for (var variant : config.getPacks().select(protocol, base != null)) {
            String url = variant.local() ? SimpleHost.url(base, variant.hash()) : variant.source();
            connection.pending.add(new Offer(variant.name(), url, variant.hash(), variant.local()));
        }
        debug(connection, "Client protocol " + protocol + ", packs " + connection.pending.stream().map(Offer::name).toList());
        for (UUID id : List.copyOf(connection.installed)) remove(connection, id);
        if (connection.pending.isEmpty()) return;
        try {
            protection.start(player, config.getProtection());
        } catch (RuntimeException | LinkageError failure) {
            plugin.getYALogger().warning("Could not apply player protection to " + player.getName(), failure);
            protection.finish(player);
        }
        advance(connection);
    }

    private void advance(Connection connection) {
        connection.current = connection.pending.pollFirst();
        connection.retries = 0;
        if (connection.current == null) protection.finish(connection.player);
        else send(connection);
    }

    private void send(Connection connection) {
        Offer pack = connection.current;
        UUID id = UUID.randomUUID();
        connection.id = id;
        connection.waitingForPrompt = true;
        try {
            var prompt = adventure.packPrompt(config.getPromptMessage());
            String url = connection.retries > 0 && pack.local ? retryUrl(pack.url, id) : pack.url;
            PacketEvents.getAPI().getPlayerManager().sendPacket(connection.player,
                new WrapperPlayServerResourcePackSend(id, url, pack.hash, config.isRequired(), prompt));
        } catch (RuntimeException | LinkageError failure) {
            plugin.getYALogger().warning("Could not send " + pack.name + " to " + connection.player.getName(), failure);
            connection.id = null;
            if (!kick(connection, "INVALID_URL")) advance(connection);
            return;
        }
        long timeout = config.getPromptTimeout();
        if (config.isRequired() && timeout >= 0) {
            connection.promptTimeout = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (id.equals(connection.id) && connection.waitingForPrompt) fail(connection, "DECLINED");
            }, Math.max(1, timeout));
        }
        watchdog(connection);
    }

    private void receive(Player player, UUID id, String result) {
        Connection connection = connections.get(player.getUniqueId());
        if (connection == null || connection.player != player || id == null || !id.equals(connection.id)) return;
        debug(connection, connection.current.name + " returned " + result);
        switch (result) {
            case "ACCEPTED", "DOWNLOADED" -> {
                if (connection.waitingForPrompt) {
                    connection.waitingForPrompt = false;
                    cancel(connection.promptTimeout);
                    connection.promptTimeout = null;
                    watchdog(connection);
                } else if (result.equals("DOWNLOADED")) {
                    watchdog(connection);
                }
            }
            case "SUCCESSFULLY_LOADED" -> {
                clearTimeouts(connection);
                connection.installed.add(connection.id);
                connection.id = null;
                advance(connection);
            }
            default -> fail(connection, result);
        }
    }

    private void fail(Connection connection, String result) {
        clearTimeouts(connection);
        remove(connection, connection.id);
        connection.id = null;
        if (config.shouldRetry(result)) {
            if (connection.retries < config.getMaxRetries()) {
                connection.retries++;
                connection.task = Bukkit.getScheduler().runTaskLater(plugin, () -> send(connection), 1);
                return;
            }
            if (config.shouldKickOnMaxRetries() && kick(connection, "MAX_RETRIES_REACHED")) return;
        }
        if (!kick(connection, result)) advance(connection);
    }

    private boolean kick(Connection connection, String status) {
        String message = config.getKickMessage(status);
        if (!config.isRequired() || message == null) return false;
        stop(connection, true);
        connection.task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (connection.player.isOnline()) connection.player.kickPlayer(adventure.legacy(message));
        }, config.getKickDelay());
        return true;
    }

    private void watchdog(Connection connection) {
        cancel(connection.progressTimeout);
        UUID id = connection.id;
        long timeout = config.getPromptTimeout();
        long delay = connection.waitingForPrompt && config.isRequired() && timeout >= 0
            ? Math.max(PROGRESS_TIMEOUT, timeout) : PROGRESS_TIMEOUT;
        connection.progressTimeout = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (id.equals(connection.id)) {
                debug(connection, "Pack stopped reporting progress");
                if (connection.waitingForPrompt) {
                    stop(connection, true);
                } else {
                    fail(connection, "FAILED_DOWNLOAD");
                }
            }
        }, delay);
    }

    private static void clearTimeouts(Connection connection) {
        cancel(connection.promptTimeout);
        cancel(connection.progressTimeout);
        connection.promptTimeout = null;
        connection.progressTimeout = null;
    }

    private void stop(Connection connection, boolean sendRemove) {
        cancel(connection.task);
        clearTimeouts(connection);
        if (sendRemove && connection.id != null) remove(connection, connection.id);
        connection.id = null;
        connection.current = null;
        connection.pending.clear();
        protection.finish(connection.player);
    }

    private void remove(Connection connection, UUID id) {
        connection.installed.remove(id);
        try {
            PacketEvents.getAPI().getPlayerManager().sendPacket(connection.player, new WrapperPlayServerResourcePackRemove(id));
        } catch (RuntimeException failure) {
            debug(connection, "Could not remove pack " + id + ": " + failure);
        }
    }

    private static String retryUrl(String url, UUID id) {
        int fragment = url.indexOf('#');
        String base = fragment < 0 ? url : url.substring(0, fragment);
        return base + (base.contains("?") ? "&" : "?") + "_rc_retry=" + id
            + (fragment < 0 ? "" : url.substring(fragment));
    }

    private static void cancel(BukkitTask task) {
        if (task != null) task.cancel();
    }

    private void debug(Connection connection, String message) {
        plugin.getYALogger().debug(connection.player.getName() + ": " + message);
    }

    public void resetPending() {
        for (Connection connection : connections.values()) {
            if (connection.player.isOnline()) stop(connection, true);
        }
    }

    @Override
    public void close() {
        active = false;
        PacketEvents.getAPI().getEventManager().unregisterListener(packets);
        resetPending();
        for (Connection connection : connections.values()) {
            if (connection.player.isOnline()) {
                for (UUID id : List.copyOf(connection.installed)) remove(connection, id);
            }
        }
        connections.clear();
    }
}
