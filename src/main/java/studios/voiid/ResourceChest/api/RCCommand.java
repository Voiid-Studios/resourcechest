package studios.voiid.ResourceChest.api;

import java.util.List;
import org.bukkit.command.CommandSender;
import studios.voiid.ResourceChest.commands.interfaces.CmdSender;
import studios.voiid.ResourceChest.core.managers.ConfigManager;

public interface RCCommand {
    String getName();

    void execute(CmdSender sender, ConfigManager config, String[] args);

    default boolean requiresConfiguration() {
        return true;
    }

    default List<String> tabComplete(CommandSender sender, ConfigManager config, String[] args) {
        return List.of();
    }
}
