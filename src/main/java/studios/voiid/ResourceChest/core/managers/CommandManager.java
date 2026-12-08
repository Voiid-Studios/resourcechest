package studios.voiid.ResourceChest.core.managers;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.bukkit.command.CommandSender;
import studios.voiid.ResourceChest.api.RCCommand;
import studios.voiid.ResourceChest.commands.GenerateHashesSubCommand;
import studios.voiid.ResourceChest.commands.HelpSubCommand;
import studios.voiid.ResourceChest.commands.ReloadSubCommand;
import studios.voiid.ResourceChest.commands.ResendSubCommand;
import studios.voiid.ResourceChest.core.PluginContext;
import studios.voiid.ResourceChest.packs.PackDelivery;

public final class CommandManager {
    private final PluginContext context;
    private final Map<String, RCCommand> commands = new LinkedHashMap<>();

    public CommandManager(PluginContext context) {
        this.context = context;
    }

    public int loadCoreCommands(PackDelivery delivery) {
        for (RCCommand subCommand : Arrays.asList(new HelpSubCommand(context), new ReloadSubCommand(context),
            new ResendSubCommand(delivery), new GenerateHashesSubCommand(context))) {
            commands.put(subCommand.getName(), subCommand);
        }
        return commands.size();
    }

    RCCommand findCommand(String name) {
        return commands.get(name);
    }

    public boolean canUse(CommandSender sender, String name) {
        RCCommand subCommand = findCommand(name);
        return subCommand != null && subCommand.canUse(sender);
    }

    List<String> names(CommandSender sender) {
        return commands.values().stream()
            .filter(command -> command.canUse(sender))
            .map(RCCommand::getName)
            .collect(Collectors.toList());
    }
}