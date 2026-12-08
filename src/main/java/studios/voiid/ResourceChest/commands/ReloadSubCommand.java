package studios.voiid.ResourceChest.commands;

import java.io.IOException;
import java.util.Collections;
import org.bukkit.configuration.InvalidConfigurationException;
import studios.voiid.ResourceChest.api.RCCommand;
import studios.voiid.ResourceChest.commands.interfaces.CmdSender;
import studios.voiid.ResourceChest.core.PluginContext;
import studios.voiid.ResourceChest.core.managers.ConfigManager;
import studios.voiid.ResourceChest.core.managers.MessagesManager;

public final class ReloadSubCommand implements RCCommand {
    private final PluginContext context;

    public ReloadSubCommand(PluginContext context) {
        this.context = context;
    }

    @Override
    public String getName() {
        return "reload";
    }

    @Override
    public boolean requiresConfiguration() {
        return false;
    }

    @Override
    public void execute(CmdSender sender, ConfigManager config, String[] args) {
        long start = System.nanoTime();
        MessagesManager previousMessages = config.getMessages();
        if (previousMessages != null) sender.sendMsg(previousMessages.get("command.reload.process"));
        try {
            context.getPlugin().reloadResourceChest();
        } catch (IOException | InvalidConfigurationException | ReflectiveOperationException | RuntimeException failure) {
            context.getPlugin().getYALogger().warning("Could not reload ResourceChest config", failure);
            sender.sendMsg(previousMessages == null ? "&cCould not load ResourceChest config. &7" + failure.getMessage() : previousMessages.get("command.error", Collections.singletonMap("%ERROR%", failure.toString())));
            return;
        }

        MessagesManager messages = config.getMessages();
        sender.sendMsg(messages.get("command.reload.success_config"));
        sender.sendMsg(messages.get("command.reload.success_messages"));
        sender.sendMsg(messages.get("command.reload.done", Collections.singletonMap("%MS%", Long.toString((System.nanoTime() - start) / 1_000_000L))));
    }
}