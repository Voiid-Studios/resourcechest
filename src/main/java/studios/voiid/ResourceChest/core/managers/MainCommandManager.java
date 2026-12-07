package studios.voiid.ResourceChest.core.managers;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import studios.voiid.ResourceChest.core.PluginContext;
import studios.voiid.ResourceChest.commands.interfaces.BukkitCmdSender;
import studios.voiid.ResourceChest.api.RCCommand;

public final class MainCommandManager implements TabExecutor {
    private static final String PERMISSION = "resourcechest.admin";

    private final PluginContext context;

    public MainCommandManager(PluginContext context) {
        this.context = context;
    }

    @Override
    public boolean onCommand(CommandSender source, Command command, String label, String[] args) {
        var sender = new BukkitCmdSender(source);
        var config = context.getConfigManager();
        if (!source.hasPermission(PERMISSION)) {
            sender.sendMsg(!config.isLoaded() ? "&cYou don't have permission to use this command." : config.getMessages().get("command.no_permissions"));
            return true;
        }

        String name = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        RCCommand subCommand = context.getCommandManager().findCommand(name);
        if (!config.isLoaded() && (subCommand == null || subCommand.requiresConfiguration())) {
            sender.sendMsg("&eResourceChest config is unavailable. Use /rc reload.");
        } else if (subCommand == null) {
            sender.sendMsg(config.getMessages().get("command.unknown"));
        } else {
            subCommand.execute(sender, config, args.length == 0 ? args : Arrays.copyOfRange(args, 1, args.length));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission(PERMISSION) || args.length == 0) return List.of();
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        if (args.length == 1) {
            return context.getCommandManager().names().stream().filter(name -> name.startsWith(prefix)).toList();
        }

        RCCommand subCommand = context.getCommandManager().findCommand(args[0].toLowerCase(Locale.ROOT));
        if (subCommand == null) return List.of();
        var remaining = Arrays.copyOfRange(args, 1, args.length);
        return subCommand.tabComplete(sender, context.getConfigManager(), remaining).stream().filter(option -> option.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }
}