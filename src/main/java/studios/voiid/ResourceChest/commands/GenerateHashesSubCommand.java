package studios.voiid.ResourceChest.commands;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.plugin.IllegalPluginAccessException;
import studios.voiid.ResourceChest.api.RCCommand;
import studios.voiid.ResourceChest.commands.interfaces.CmdSender;
import studios.voiid.ResourceChest.core.PluginContext;
import studios.voiid.ResourceChest.core.managers.ConfigManager;
import studios.voiid.ResourceChest.packs.PackRegistry;

public final class GenerateHashesSubCommand implements RCCommand {
    private final PluginContext context;
    private boolean generating;

    public GenerateHashesSubCommand(PluginContext context) {
        this.context = context;
    }

    @Override
    public String getName() {
        return "generate_hashes";
    }

    @Override
    public void execute(CmdSender sender, ConfigManager config, String[] args) {
        var messages = config.getMessages();
        var packs = config.getPacks();
        if (args.length != 1 || !(args[0].equalsIgnoreCase("all") || packs.definitions().containsKey(args[0]))) {
            sender.sendMsg(messages.get("command.generate_hashes.usage"));
            return;
        }
        if (generating) {
            sender.sendMsg(messages.get("command.busy"));
            return;
        }

        var plugin = context.getPlugin();
        var scheduler = plugin.getServer().getScheduler();
        String target = args[0];
        var dataFolder = plugin.getDataFolder().toPath();
        generating = true;
        sender.sendMsg(messages.get("command.generate_hashes.process"));
        scheduler.runTaskAsynchronously(plugin, () -> {
            try {
                var result = packs.generate(target, dataFolder, plugin.getYALogger()::warning);
                scheduler.runTask(plugin, () -> finish(sender, config, packs, result));
            } catch (IllegalPluginAccessException shuttingDown) {
                // Bukkit has disabled the plugin.
            } catch (RuntimeException failure) {
                if (plugin.isEnabled()) {
                    scheduler.runTask(plugin, () -> reportFailure(sender, config, failure));
                }
            }
        });
    }

    private void finish(CmdSender sender, ConfigManager config, PackRegistry packs, PackRegistry.HashResult result) {
        try {
            if (!result.updates().isEmpty()) {
                config.saveHashes(packs, result.updates());
                context.getPlugin().reloadResourceChest();
            }
        } catch (IOException | InvalidConfigurationException | ReflectiveOperationException | RuntimeException failure) {
            reportFailure(sender, config, failure);
            return;
        }

        generating = false;
        var messages = config.getMessages();
        sender.sendMsg(messages.get("command.generate_hashes.done", Map.of("%UPTODATE%", Integer.toString(result.unchanged()), "%UPDATED%", Integer.toString(result.updates().size()), "%FAILED%", Integer.toString(result.failed()))));
        for (var change : result.updates()) {
            var variant = change.variant();
            sender.sendMsg(messages.get("command.generate_hashes.updated_entry", Map.of("%NAME%", variant.name(), "%VERSIONS%", String.join(", ", variant.versions()), "%OLDHASH%", variant.configuredHash().isEmpty() ? "-" : variant.configuredHash(), "%NEWHASH%", change.hash())));
        }
    }

    private void reportFailure(CmdSender sender, ConfigManager config, Exception failure) {
        generating = false;
        context.getPlugin().getYALogger().warning("Could not generate ResourceChest hashes", failure);
        sender.sendMsg(config.getMessages().get("command.error", Map.of("%ERROR%", failure.toString())));
    }

    @Override
    public List<String> tabComplete(CommandSender sender, ConfigManager config, String[] args) {
        if (args.length != 1 || !config.isLoaded()) return List.of();
        List<String> choices = new ArrayList<>();
        choices.add("all");
        choices.addAll(config.getPacks().definitions().keySet());
        return choices;
    }
}