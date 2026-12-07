package studios.voiid.ResourceChest.core;

import studios.voiid.ResourceChest.RCBootstrap;
import studios.voiid.ResourceChest.core.managers.AdventureManager;
import studios.voiid.ResourceChest.core.managers.CommandManager;
import studios.voiid.ResourceChest.core.managers.ConfigManager;
import studios.voiid.ResourceChest.core.managers.MessagesManager;

public final class PluginContext {
    private final RCBootstrap plugin;
    private final ConfigManager configManager;
    private final CommandManager commandManager;
    private final AdventureManager adventureManager;

    public PluginContext(RCBootstrap plugin) {
        this.plugin = plugin;
        configManager = new ConfigManager(plugin);
        commandManager = new CommandManager(this);
        adventureManager = new AdventureManager();
    }

    public RCBootstrap getPlugin() {
        return plugin;
    }

    public ConfigManager getConfigManager() {
        return configManager;
    }

    public MessagesManager getMessagesManager() {
        return configManager.getMessages();
    }

    public CommandManager getCommandManager() {
        return commandManager;
    }

    public AdventureManager getAdventureManager() {
        return adventureManager;
    }
}