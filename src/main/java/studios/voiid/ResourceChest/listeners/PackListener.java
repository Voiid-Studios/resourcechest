package studios.voiid.ResourceChest.listeners;

import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import studios.voiid.ResourceChest.packs.PackDelivery;

public final class PackListener implements Listener {
    private final PackDelivery delivery;

    public PackListener(PackDelivery delivery) {
        this.delivery = delivery;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLogin(PlayerLoginEvent event) {
        if (event.getResult() == PlayerLoginEvent.Result.ALLOWED) {
            delivery.rememberLogin(event.getPlayer(), event.getHostname());
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        delivery.schedule(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        delivery.disconnect(event.getPlayer());
    }
}