package studios.voiid.ResourceChest.listeners;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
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
import studios.voiid.ResourceChest.core.managers.ConfigManager.Protection;

public final class PlayerProtection implements Listener, AutoCloseable {
    private record State(Player player, Protection settings, GameMode original) {}

    private final Plugin plugin;
    private final AdventureManager adventure;
    private final Map<UUID, State> protectedPlayers = new HashMap<>();

    public PlayerProtection(Plugin plugin, AdventureManager adventure) {
        this.plugin = plugin;
        this.adventure = adventure;
    }

    public void start(Player player, Protection settings) {
        finish(player);
        if (!settings.vanish() && settings.mode() == null && !settings.commands() && !settings.teleport() && !settings.movement() && !settings.titleEnabled()) return;
        State state = new State(player, settings, player.getGameMode());
        protectedPlayers.put(player.getUniqueId(), state);
        if (settings.vanish()) {
            for (Player viewer : Bukkit.getOnlinePlayers()) {
                if (viewer != player) viewer.hidePlayer(plugin, player);
            }
        }
        if (settings.mode() != null && player.getGameMode() != settings.mode()) player.setGameMode(settings.mode());
        if (settings.titleEnabled()) {
            player.sendTitle(adventure.legacy(settings.title()), adventure.legacy(settings.subtitle()), 5, 6000, 10);
        }
    }

    public void finish(Player player) {
        State state = protectedPlayers.remove(player.getUniqueId());
        if (state == null) return;
        if (state.settings.mode() != null && player.getGameMode() != state.original) player.setGameMode(state.original);
        if (state.settings.vanish()) {
            for (Player viewer : Bukkit.getOnlinePlayers()) viewer.showPlayer(plugin, player);
        }
        if (state.settings.titleEnabled()) player.resetTitle();
    }

    @EventHandler
    public void hideFromNewViewer(PlayerJoinEvent event) {
        for (State state : protectedPlayers.values()) {
            if (state.settings.vanish() && state.player != event.getPlayer()) {
                event.getPlayer().hidePlayer(plugin, state.player);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCommands(PlayerCommandPreprocessEvent event) {
        State state = protectedPlayers.get(event.getPlayer().getUniqueId());
        if (state == null || !state.settings.commands()) return;
        String command = event.getMessage().split("\\s+", 2)[0];
        if (event.getPlayer().hasPermission("resourcechest.admin") && (command.equalsIgnoreCase("/rc") || command.equalsIgnoreCase("/resourcechest") || command.equalsIgnoreCase("/resourcechest:resourcechest") || command.equalsIgnoreCase("/resourcechest:rc"))) return;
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
        for (State state : java.util.List.copyOf(protectedPlayers.values())) finish(state.player);
    }
}