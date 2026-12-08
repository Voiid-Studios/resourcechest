package studios.voiid.ResourceChest.commands;

import java.util.Collections;
import studios.voiid.ResourceChest.api.RCCommand;
import studios.voiid.ResourceChest.commands.interfaces.CmdSender;
import studios.voiid.ResourceChest.core.PluginContext;
import studios.voiid.ResourceChest.core.managers.ConfigManager;
import studios.voiid.ResourceChest.core.managers.MessagesManager;

public final class HelpSubCommand implements RCCommand {
    private final PluginContext context;

    public HelpSubCommand(PluginContext context) {
        this.context = context;
    }

    @Override
    public String getName() {
        return "help";
    }

    @Override
    public void execute(CmdSender sender, ConfigManager config, String[] args) {
        MessagesManager messages = config.getMessages();
        sender.sendMsg(messages.get("command.help.header", Collections.singletonMap("%VERSION%", context.getPlugin().getDescription().getVersion())));
        messages.getList("command.help.lines").forEach(sender::sendMsg);
    }
}