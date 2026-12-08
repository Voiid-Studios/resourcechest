package studios.voiid.ResourceChest.commands;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import studios.voiid.ResourceChest.api.RCCommand;
import studios.voiid.ResourceChest.commands.interfaces.CmdSender;
import studios.voiid.ResourceChest.core.managers.ConfigManager;
import studios.voiid.ResourceChest.core.managers.MessagesManager;
import studios.voiid.ResourceChest.packs.PackDelivery;

public final class ResendSubCommand implements RCCommand {
    private final PackDelivery delivery;

    public ResendSubCommand(PackDelivery delivery) {
        this.delivery = delivery;
    }

    @Override
    public String getName() {
        return "resend";
    }

    @Override
    public void execute(CmdSender sender, ConfigManager config, String[] args) {
        MessagesManager messages = config.getMessages();
        if (args.length != 1) {
            sender.sendMsg(messages.get("command.resend.usage"));
            return;
        }
        if (args[0].equals("*")) {
            Bukkit.getOnlinePlayers().forEach(delivery::schedule);
            sender.sendMsg(messages.get("command.resend.all"));
            return;
        }

        Player player = Bukkit.getPlayerExact(args[0]);
        if (player == null) {
            sender.sendMsg(messages.get("command.resend.not_found", Collections.singletonMap("%PLAYER%", args[0])));
            return;
        }
        delivery.schedule(player);
        sender.sendMsg(messages.get("command.resend.singular", Collections.singletonMap("%PLAYER%", player.getName())));
    }

    @Override
    public List<String> tabComplete(CommandSender sender, ConfigManager config, String[] args) {
        if (args.length != 1) return Collections.emptyList();
        List<String> choices = new ArrayList<>();
        choices.add("*");
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (!(sender instanceof Player) || ((Player) sender).canSee(player)) choices.add(player.getName());
        }
        return choices;
    }
}