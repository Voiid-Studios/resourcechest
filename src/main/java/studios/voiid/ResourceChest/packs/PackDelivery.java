package studios.voiid.ResourceChest.packs;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.UserDisconnectEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.configuration.client.WrapperConfigClientSettings;
import com.github.retrooper.packetevents.wrapper.handshaking.client.WrapperHandshakingClientHandshake;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientResourcePackStatus;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientSettings;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerResourcePackRemove;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerResourcePackSend;
import java.net.URI;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.scheduler.BukkitTask;
import studios.voiid.ResourceChest.RCBootstrap;
import studios.voiid.ResourceChest.core.managers.AdventureManager;
import studios.voiid.ResourceChest.core.managers.ConfigManager;
import studios.voiid.ResourceChest.hosting.SelfHost;
import studios.voiid.ResourceChest.listeners.PlayerProtection;

public final class PackDelivery implements AutoCloseable {
    private static final int STACKING_PROTOCOL = ServerVersion.V_1_20_3.getProtocolVersion();
    private static final long PROGRESS_TIMEOUT = 6000;

    private static final class Offer {
        private final String name;
        private final String url;
        private final String hash;
        private final boolean local;

        private Offer(String name, String url, String hash, boolean local) {
            this.name = name;
            this.url = url;
            this.hash = hash;
            this.local = local;
        }
    }

    private static final class Connection {
        final Player player;
        final List<UUID> installed = new ArrayList<>();
        final ArrayDeque<Offer> pending = new ArrayDeque<>();
        String loginAddress;
        Offer current;
        volatile UUID id;
        PackRegistry registry;
        boolean singlePack;
        boolean supportsPrompt;
        boolean resendRequested;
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
    private final int serverProtocol;
    private final ConfigManager config;
    private final SelfHost host;
    private final PlayerProtection protection;
    private final AdventureManager adventure;
    private final Map<UUID, Connection> connections = new ConcurrentHashMap<>();
    private final Map<User, Integer> handshakeProtocols = new ConcurrentHashMap<>();
    private final Map<User, String> clientLocales = new ConcurrentHashMap<>();
    private final Map<Player, String> loginAddresses = new ConcurrentHashMap<>();
    private final AtomicBoolean warnedAboutLegacyClient = new AtomicBoolean();
    private volatile boolean active = true;

    private final PacketListenerAbstract packets = new PacketListenerAbstract() {
        @Override
        public void onUserDisconnect(UserDisconnectEvent event) {
            handshakeProtocols.remove(event.getUser());
            clientLocales.remove(event.getUser());
        }

        @Override
        public void onPacketReceive(PacketReceiveEvent event) {
            if (!active) return;
            if (event.getPacketType() == PacketType.Handshaking.Client.HANDSHAKE) {
                WrapperHandshakingClientHandshake handshake = new WrapperHandshakingClientHandshake(event);
                if (handshake.getNextConnectionState() == ConnectionState.LOGIN && handshake.getProtocolVersion() >= 0) {
                    handshakeProtocols.put(event.getUser(), handshake.getProtocolVersion());
                }
                return;
            }
            if (event.getPacketType() == PacketType.Play.Client.CLIENT_SETTINGS) {
                rememberLocale(event.getUser(), new WrapperPlayClientSettings(event).getLocale());
                return;
            }
            if (event.getPacketType() == PacketType.Configuration.Client.CLIENT_SETTINGS) {
                rememberLocale(event.getUser(), new WrapperConfigClientSettings(event).getLocale());
                return;
            }
            if (event.getPacketType() != PacketType.Play.Client.RESOURCE_PACK_STATUS) return;
            Player player = event.getPlayer();
            if (player == null) return;
            Connection connection = connections.get(player.getUniqueId());
            if (connection == null || connection.player != player) return;
            UUID offer = connection.id;
            if (offer == null) return;
            WrapperPlayClientResourcePackStatus status = new WrapperPlayClientResourcePackStatus(event);
            UUID id = status.getPackId();
            String result = status.getResult().name();
            try {
                Bukkit.getScheduler().runTask(plugin, () -> receive(connection, offer, id, result));
            } catch (IllegalPluginAccessException disabled) {
                // The plugin was disabled while the packet was being handled.
            }
        }
    };

    public PackDelivery(RCBootstrap plugin, ConfigManager config, SelfHost host,
                        PlayerProtection protection, AdventureManager adventure) {
        this.plugin = plugin;
        this.serverProtocol = PacketEvents.getAPI().getServerManager().getVersion().getProtocolVersion();
        this.config = config;
        this.host = host;
        this.protection = protection;
        this.adventure = adventure;
        PacketEvents.getAPI().getEventManager().registerListener(packets);
    }

    private void rememberLocale(User user, String locale) {
        if (user == null) return;
        if (locale == null || locale.isEmpty()) clientLocales.remove(user);
        else clientLocales.put(user, locale);
    }

    private String clientLocale(Player player) {
        User user = PacketEvents.getAPI().getPlayerManager().getUser(player);
        return user == null ? null : clientLocales.get(user);
    }

    public void rememberLogin(Player player, String hostname) {
        if (hostname == null || hostname.isEmpty()) return;
        loginAddresses.put(player, hostname);
        Bukkit.getScheduler().runTaskLater(plugin, () -> loginAddresses.remove(player, hostname), 600L);
    }

    public void join(Player player) {
        Connection connection = new Connection(player);
        connection.loginAddress = loginAddresses.remove(player);
        connections.put(player.getUniqueId(), connection);
        schedule(connection);
    }

    public void disconnect(Player player) {
        Connection connection = connections.get(player.getUniqueId());
        if (connection != null && connection.player == player) {
            connections.remove(player.getUniqueId(), connection);
            stop(connection, false);
        }
    }

    public void schedule(Player player) {
        if (!active || !player.isOnline()) return;
        Connection connection = connections.get(player.getUniqueId());
        if (connection == null || connection.player != player) {
            connection = new Connection(player);
            connections.put(player.getUniqueId(), connection);
        }
        // The one-pack protocol cannot distinguish a response to an overlapping offer.
        if (connection.singlePack && connection.id != null && connection.registry == config.getPacks()) {
            connection.resendRequested = true;
            return;
        }
        schedule(connection);
    }

    private void schedule(Connection connection) {
        stop(connection, true);
        if (!config.isLoaded()) return;
        connection.registry = config.getPacks();
        connection.task = Bukkit.getScheduler().runTaskLater(plugin, () -> offer(connection), config.getPromptDelay());
    }

    private void offer(Connection connection) {
        Player player = connection.player;
        if (!active || !player.isOnline() || connection.registry != config.getPacks()) return;
        ClientVersion client = PacketEvents.getAPI().getPlayerManager().getClientVersion(player);
        User user = PacketEvents.getAPI().getPlayerManager().getUser(player);
        Integer handshake = user == null ? null : handshakeProtocols.get(user);
        int clientProtocol = resolveProtocol(client, handshake);
        int protocol = clientProtocol < 0 ? serverProtocol : clientProtocol;
        connection.singlePack = protocol < STACKING_PROTOCOL || serverProtocol < STACKING_PROTOCOL;
        connection.supportsPrompt = Math.min(protocol, serverProtocol) >= ServerVersion.V_1_17.getProtocolVersion();
        URI base = host.baseFor(player, connection.loginAddress, Bukkit.getPort());
        List<PackRegistry.Variant> selected = connection.registry.select(protocol, clientProtocol, base != null, connection.singlePack);
        if (connection.singlePack && !selected.isEmpty() && serverProtocol >= STACKING_PROTOCOL
            && warnedAboutLegacyClient.compareAndSet(false, true)) {
            plugin.getYALogger().warning("Clients older than 1.20.3 receive only the last compatible pack in Resource_Packs.apply.");
        }
        for (PackRegistry.Variant variant : selected) {
            String url = variant.local() ? SelfHost.url(base, variant.hash()) : variant.source();
            connection.pending.add(new Offer(variant.name(), url, variant.hash(), variant.local()));
        }
        String clientInfo;
        if (clientProtocol < 0) {
            clientInfo = "unknown (server protocol: " + protocol + ")";
        } else {
            String version = client != null && client.getProtocolVersion() == protocol ? client.getReleaseName() : "unknown";
            clientInfo = version + " (protocol: " + protocol + ")";
        }
        debug(connection, "Client " + clientInfo + ", packs "
            + connection.pending.stream().map(pack -> pack.name).collect(Collectors.toList()));
        for (UUID id : new ArrayList<>(connection.installed)) remove(connection, id);
        if (connection.pending.isEmpty()) return;
        try {
            protection.start(player, config.getProtection(null));
        } catch (RuntimeException | LinkageError failure) {
            plugin.getYALogger().warning("Could not apply player protection to " + player.getName(), failure);
            protection.finish(player);
        }
        advance(connection);
    }

    private static int resolveProtocol(ClientVersion client, Integer handshake) {
        int detected = client == null ? -1 : client.getProtocolVersion();
        // PacketEvents can substitute the closest supported version for an unknown handshake number.
        // Keep the exact number unless its API reports a different version, for example through a translator.
        if (handshake != null && (detected < 0 || client == ClientVersion.getById(handshake))) {
            return handshake;
        }
        return detected;
    }

    private void advance(Connection connection) {
        connection.current = connection.pending.pollFirst();
        connection.retries = 0;
        if (connection.current == null) complete(connection);
        else send(connection);
    }

    private void complete(Connection connection) {
        if (connection.resendRequested) schedule(connection);
        else protection.finish(connection.player);
    }

    private void send(Connection connection) {
        protection.clearLoadingTitle(connection.player);
        Offer pack = connection.current;
        UUID id = UUID.randomUUID();
        connection.id = id;
        connection.waitingForPrompt = true;
        try {
            Component prompt = connection.supportsPrompt ? adventure.packetComponent(config.getPromptMessage(clientLocale(connection.player))) : null;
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
        if (timeout >= 0) {
            connection.promptTimeout = Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (id.equals(connection.id) && connection.waitingForPrompt) fail(connection, "PROMPT_TIMEOUT");
            }, Math.max(1, timeout));
        }
        watchdog(connection);
    }

    private void receive(Connection connection, UUID offer, UUID id, String result) {
        if (!active || connections.get(connection.player.getUniqueId()) != connection || !offer.equals(connection.id)) return;
        if (id == null ? !connection.singlePack : !id.equals(offer)) return;
        debug(connection, connection.current.name + " returned " + result);
        switch (result) {
            case "ACCEPTED":
            case "DOWNLOADED":
                if (connection.waitingForPrompt) {
                    connection.waitingForPrompt = false;
                    cancel(connection.promptTimeout);
                    connection.promptTimeout = null;
                    watchdog(connection);
                } else if (result.equals("DOWNLOADED")) {
                    watchdog(connection);
                }
                if (result.equals("ACCEPTED")) {
                    try {
                        Player player = connection.player;
                        protection.showLoadingTitle(player, config.getProtection(clientLocale(player)));
                    } catch (RuntimeException | LinkageError failure) {
                        plugin.getYALogger().warning("Could not show the loading title to " + connection.player.getName(), failure);
                    }
                }
                break;
            case "SUCCESSFULLY_LOADED":
                clearTimeouts(connection);
                if (!connection.singlePack) connection.installed.add(connection.id);
                connection.id = null;
                advance(connection);
                break;
            default:
                fail(connection, result);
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
        String message = config.getKickMessage(status, clientLocale(connection.player));
        if (message == null) return false;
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
        long delay = connection.waitingForPrompt && timeout >= 0
            ? Math.max(PROGRESS_TIMEOUT, timeout) : PROGRESS_TIMEOUT;
        connection.progressTimeout = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (id.equals(connection.id)) {
                debug(connection, "Pack stopped reporting progress");
                if (connection.waitingForPrompt) {
                    if (connection.resendRequested) schedule(connection);
                    else stop(connection, true);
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
        connection.resendRequested = false;
        connection.pending.clear();
        protection.finish(connection.player);
    }

    private void remove(Connection connection, UUID id) {
        connection.installed.remove(id);
        if (connection.singlePack) return;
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
        plugin.debug(connection.player.getName() + ": " + message);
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
        for (Connection connection : connections.values()) {
            boolean online = connection.player.isOnline();
            stop(connection, online);
            if (online) {
                for (UUID id : new ArrayList<>(connection.installed)) remove(connection, id);
            }
        }
        handshakeProtocols.clear();
        clientLocales.clear();
        loginAddresses.clear();
        connections.clear();
    }
}
