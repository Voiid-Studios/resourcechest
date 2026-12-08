package studios.voiid.ResourceChest.listeners;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTitle;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTitle.TitleAction;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.Plugin;
import studios.voiid.ResourceChest.core.managers.AdventureManager;
import studios.voiid.ResourceChest.core.managers.CommandManager;
import studios.voiid.ResourceChest.core.managers.ConfigManager.Protection;

public final class PlayerProtection implements Listener, AutoCloseable {
    private static final class State {
        private final Player player;
        private final Protection settings;
        private final GameMode original;
        private boolean titleShown;

        public State(Player player, Protection settings, GameMode original) {
            this.player = player;
            this.settings = settings;
            this.original = original;
        }
    }

    private final Plugin plugin;
    private final AdventureManager adventure;
    private final CommandManager commands;
    private final boolean legacyPlayerApi;
    private final Map<UUID, State> protectedPlayers = new HashMap<>();

    public PlayerProtection(Plugin plugin, AdventureManager adventure, CommandManager commands, ServerVersion serverVersion) {
        this.plugin = plugin;
        this.adventure = adventure;
        this.commands = commands;
        this.legacyPlayerApi = serverVersion.isOlderThan(ServerVersion.V_1_13);
    }

    public void start(Player player, Protection settings) {
        finish(player);
        if (!settings.vanish() && settings.mode() == null && !settings.commands() && !settings.teleport() && !settings.movement() && !settings.titleEnabled()) return;
        State state = new State(player, settings, player.getGameMode());
        protectedPlayers.put(player.getUniqueId(), state);
        if (settings.vanish()) {
            for (Player viewer : Bukkit.getOnlinePlayers()) {
                if (viewer != player) hide(viewer, player);
            }
        }
        if (settings.mode() != null && player.getGameMode() != settings.mode()) player.setGameMode(settings.mode());
    }

    public void showLoadingTitle(Player player, Protection settings) {
        State state = protectedPlayers.get(player.getUniqueId());
        if (state == null || state.player != player || state.titleShown || !settings.titleEnabled()) return;
        state.titleShown = true;
        sendTitle(player, settings);
    }

    public void clearLoadingTitle(Player player) {
        State state = protectedPlayers.get(player.getUniqueId());
        if (state != null && state.player == player) clearLoadingTitle(state);
    }

    private void clearLoadingTitle(State state) {
        if (!state.titleShown) return;
        state.titleShown = false;
        state.player.resetTitle();
    }

    public void finish(Player player) {
        State state = protectedPlayers.get(player.getUniqueId());
        if (state == null || state.player != player || !protectedPlayers.remove(player.getUniqueId(), state)) return;
        if (state.settings.mode() != null && player.getGameMode() != state.original) player.setGameMode(state.original);
        if (state.settings.vanish()) {
            for (Player viewer : Bukkit.getOnlinePlayers()) {
                if (legacyPlayerApi) viewer.showPlayer(player);
                else viewer.showPlayer(plugin, player);
            }
        }
        clearLoadingTitle(state);
    }

    private void hide(Player viewer, Player player) {
        if (legacyPlayerApi) viewer.hidePlayer(player);
        else viewer.hidePlayer(plugin, player);
    }

    private void sendTitle(Player player, Protection settings) {
        if (!legacyPlayerApi) {
            player.sendTitle(adventure.legacy(settings.title()), adventure.legacy(settings.subtitle()), 5, 6000, 10);
            return;
        }

        Component title = adventure.packetComponent(settings.title());
        Component subtitle = adventure.packetComponent(settings.subtitle());
        sendLegacyTitle(player, TitleAction.SET_TIMES_AND_DISPLAY, null, null);
        sendLegacyTitle(player, TitleAction.SET_SUBTITLE, null, subtitle == null ? Component.empty() : subtitle);
        sendLegacyTitle(player, TitleAction.SET_TITLE, title == null ? Component.empty() : title, null);
    }

    private static void sendLegacyTitle(Player player, TitleAction action, Component title, Component subtitle) {
        PacketEvents.getAPI().getPlayerManager().sendPacket(player,
            new WrapperPlayServerTitle(action, title, subtitle, null, 5, 6000, 10));
    }

    @EventHandler
    public void hideFromNewViewer(PlayerJoinEvent event) {
        for (State state : protectedPlayers.values()) {
            if (state.settings.vanish() && state.player != event.getPlayer()) {
                hide(event.getPlayer(), state.player);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCommands(PlayerCommandPreprocessEvent event) {
        State state = protectedPlayers.get(event.getPlayer().getUniqueId());
        if (state == null || !state.settings.commands()) return;
        String[] args = event.getMessage().split("\\s+", 3);
        String command = args[0].toLowerCase(Locale.ROOT);
        if (command.equals("/rc") || command.equals("/resourcechest") ||
            command.equals("/resourcechest:resourcechest") || command.equals("/resourcechest:rc")) {
            String subCommand = args.length == 1 ? "help" : args[1].toLowerCase(Locale.ROOT);
            if (commands.canUse(event.getPlayer(), subCommand)) return;
        }
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        State state = protectedPlayers.get(event.getPlayer().getUniqueId());
        if (state != null && state.settings.teleport()) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        State state = protectedPlayers.get(event.getPlayer().getUniqueId());
        Location to = event.getTo();
        if (state == null || !state.settings.movement() || event instanceof PlayerTeleportEvent || to == null) return;
        Location from = event.getFrom();
        if (from.getX() != to.getX() || from.getY() != to.getY() || from.getZ() != to.getZ()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (protectedPlayers.containsKey(event.getEntity().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onTarget(EntityTargetEvent event) {
        if (event.getTarget() != null && protectedPlayers.containsKey(event.getTarget().getUniqueId())) {
            event.setCancelled(true);
        }
    }

    @Override
    public void close() {
        for (State state : new ArrayList<>(protectedPlayers.values())) finish(state.player);
    }
}