package studios.voiid.ResourceChest.commands;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.scheduler.BukkitScheduler;
import studios.voiid.ResourceChest.RCBootstrap;
import studios.voiid.ResourceChest.api.RCCommand;
import studios.voiid.ResourceChest.commands.interfaces.CmdSender;
import studios.voiid.ResourceChest.core.PluginContext;
import studios.voiid.ResourceChest.core.managers.ConfigManager;
import studios.voiid.ResourceChest.core.managers.MessagesManager;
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
        MessagesManager messages = config.getMessages();
        PackRegistry packs = config.getPacks();
        if (args.length != 1 || !(args[0].equalsIgnoreCase("all") || packs.definitions().containsKey(args[0]))) {
            sender.sendMsg(messages.get("command.generate_hashes.usage"));
            return;
        }
        if (generating) {
            sender.sendMsg(messages.get("command.busy"));
            return;
        }

        RCBootstrap plugin = context.getPlugin();
        BukkitScheduler scheduler = plugin.getServer().getScheduler();
        String target = args[0];
        sender.sendMsg(messages.get("command.generate_hashes.process"));
        generating = true;
        scheduler.runTaskAsynchronously(plugin, () -> {
            Runnable completion;
            try {
                PackRegistry.HashResult result = packs.generate(target, plugin.getYALogger()::warning);
                completion = () -> finish(sender, config, packs, result);
            } catch (RuntimeException failure) {
                completion = () -> reportFailure(sender, config, failure);
            }
            try {
                scheduler.runTask(plugin, completion);
            } catch (IllegalPluginAccessException disabled) {
                // The plugin was disabled while the hashes were being generated.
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
        MessagesManager messages = config.getMessages();
        Map<String, String> totals = new HashMap<>();
        totals.put("%UPTODATE%", Integer.toString(result.unchanged()));
        totals.put("%UPDATED%", Integer.toString(result.updates().size()));
        totals.put("%FAILED%", Integer.toString(result.failed()));
        sender.sendMsg(messages.get("command.generate_hashes.done", totals));
        for (PackRegistry.HashChange change : result.updates()) {
            PackRegistry.Variant variant = change.variant();
            Map<String, String> replacements = new HashMap<>();
            replacements.put("%NAME%", variant.name());
            List<String> rules = new ArrayList<>(variant.versions());
            for (String rule : variant.protocolRules()) rules.add("protocol " + rule);
            replacements.put("%VERSIONS%", String.join(", ", rules));
            replacements.put("%OLDHASH%", variant.configuredHash().isEmpty() ? "-" : variant.configuredHash());
            replacements.put("%NEWHASH%", change.hash());
            sender.sendMsg(messages.get("command.generate_hashes.updated_entry", replacements));
        }
    }

    private void reportFailure(CmdSender sender, ConfigManager config, Exception failure) {
        generating = false;
        context.getPlugin().getYALogger().warning("Could not generate ResourceChest hashes", failure);
        String message = config.getMessages().get("command.error", Collections.singletonMap("%ERROR%", failure.toString()));
        sender.sendMsg(message);
    }

    @Override
    public List<String> tabComplete(CommandSender sender, ConfigManager config, String[] args) {
        if (args.length != 1 || !config.isLoaded()) return Collections.emptyList();
        List<String> choices = new ArrayList<>();
        choices.add("all");
        choices.addAll(config.getPacks().definitions().keySet());
        return choices;
    }
}