package studios.voiid.ResourceChest.core.managers;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import org.bukkit.GameMode;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import studios.voiid.ResourceChest.RCBootstrap;
import studios.voiid.ResourceChest.hosting.SimpleHost;
import studios.voiid.ResourceChest.packs.PackRegistry;
import studios.voiid.ResourceChest.utils.YamlFiles;

public final class ConfigManager {
    private static final String PROTECTION = "Config.player_protection.";
    private static final String HOST = "Config.self_host.";
    private static final String UPDATE = "Config.auto_updater.";

    public record Protection(boolean vanish, GameMode mode, boolean commands, boolean teleport, boolean movement, boolean titleEnabled, String title, String subtitle) {}
    public record Hosting(boolean enabled, URI address, boolean gameOnly, int simultaneous, int megabytes) {}

    private final RCBootstrap plugin;
    private final Path configFile;
    private YamlFiles.Source source;
    private MessagesManager messages;
    private PackRegistry packs;
    private Protection protection;

    public ConfigManager(RCBootstrap plugin) {
        this.plugin = plugin;
        configFile = plugin.getDataFolder().toPath().resolve("config.yml");
    }

    public void reload(SimpleHost host) throws IOException, InvalidConfigurationException, ReflectiveOperationException {
        if (!Files.exists(configFile)) {
            plugin.saveDefaultConfig();
            LanguageFiles.installBundled(plugin);
            String locale = Locale.getDefault().getLanguage();
            if (LanguageFiles.resolve(plugin, locale) != null && !LanguageFiles.DEFAULT_LANGUAGE.equals(locale)) {
                var initial = YamlFiles.read(configFile);
                initial.yaml().set("Messages.language", locale);
                YamlFiles.save(configFile, initial);
            }
        }

        var candidate = YamlFiles.read(configFile);
        var yaml = candidate.yaml();
        Hosting hosting = readHosting(yaml);
        String mode = yaml.getString(PROTECTION + "temporal_gamemode", "SPECTATOR").trim();
        GameMode gameMode = mode.equalsIgnoreCase("SAME") ? null : GameMode.valueOf(mode.toUpperCase(Locale.ROOT));
        var registry = PackRegistry.read(yaml, plugin.getDataFolder().toPath(), hosting.enabled(), plugin.getYALogger()::warning);
        var translations = new MessagesManager(plugin, yaml.getString("Messages.language", LanguageFiles.DEFAULT_LANGUAGE), plugin.getYALogger());
        var playerProtection = new Protection(yaml.getBoolean(PROTECTION + "vanish", true), gameMode,
            yaml.getBoolean(PROTECTION + "cancel_commands", true), yaml.getBoolean(PROTECTION + "cancel_teleport", true),
            yaml.getBoolean(PROTECTION + "cancel_movement", true), yaml.getBoolean(PROTECTION + "title.enabled", true),
            yaml.getString(PROTECTION + "title.title", translations.getTranslations().get("player.protection.title")),
            yaml.getString(PROTECTION + "title.subtitle", translations.getTranslations().get("player.protection.subtitle")));

        host.configure(hosting, registry.hosted());
        source = candidate;
        messages = translations;
        packs = registry;
        protection = playerProtection;
    }

    public void saveHashes(PackRegistry original, List<PackRegistry.HashChange> updates)
            throws IOException, InvalidConfigurationException {
        var saved = YamlFiles.read(configFile);
        if (packs != original || !source.fingerprint().equals(saved.fingerprint())) {
            throw new IOException("config.yml changed. Run /rc reload and generate the hashes again.");
        }
        for (var change : updates) {
            PackRegistry.saveHash(saved.yaml(), change);
        }
        YamlFiles.save(configFile, saved);
    }

    private static Hosting readHosting(YamlConfiguration yaml) {
        boolean enabled = yaml.getBoolean(HOST + "enabled");
        String address = yaml.getString(HOST + "address", "AUTO").trim();
        URI uri = null;
        if (enabled && !address.equalsIgnoreCase("AUTO")) {
            uri = URI.create(address.contains("://") ? address : "http://" + address);
            if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())) || uri.getHost() == null || uri.getUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getPort() == 0 || uri.getPort() > 65535) {
                throw new IllegalArgumentException("Config.self_host.address must be AUTO or an HTTP(S) address");
            }
        }
        return new Hosting(enabled, uri, yaml.getBoolean(HOST + "advanced.block_non_game_requests", true), yaml.getInt(HOST + "advanced.max_simultaneous_downloads", 5), Math.max(0, yaml.getInt(HOST + "advanced.max_mbps", 30)));
    }

    public YamlConfiguration getConfig() {
        return source.yaml();
    }

    public boolean isLoaded() {
        return source != null;
    }

    public MessagesManager getMessages() {
        return messages;
    }

    public PackRegistry getPacks() {
        return packs;
    }

    public Protection getProtection() {
        return protection;
    }

    public boolean isRequired() {
        return getConfig().getBoolean("Resource_Packs.required", true);
    }

    public long getPromptDelay() {
        return Math.max(1, getConfig().getLong("Config.prompt_screen.delay", 20));
    }

    public long getPromptTimeout() {
        return getConfig().getLong("Config.prompt_screen.timeout", -1);
    }

    public String getPromptMessage() {
        return getConfig().getString("Config.prompt_screen.message", messages.getTranslations().get("player.prompt"));
    }

    public boolean shouldRetry(String status) {
        return getConfig().getBoolean("Config.retries.status." + status + ".enabled");
    }

    public int getMaxRetries() {
        return Math.max(0, getConfig().getInt("Config.retries.max", 2));
    }

    public boolean shouldKickOnMaxRetries() {
        return getConfig().getBoolean("Config.retries.kick", true);
    }

    public String getKickMessage(String status) {
        String path = "Config.kick.status." + status + ".";
        if (!getConfig().getBoolean(path + "enabled")) return null;
        String fallback = messages.getTranslations().get("player.kick." + status);
        return getConfig().getString(path + "kick_message", fallback == null ? "Resource pack: " + status : fallback);
    }

    public long getKickDelay() {
        return Math.max(1, getConfig().getLong("Config.kick.delay"));
    }

    public boolean isMetricsEnabled() {
        return getConfig().getBoolean("Config.metrics", true);
    }

    public String getUpdateProject() {
        return System.getProperty("resourcechest.modrinth.project", getConfig().getString(UPDATE + "project", "")).trim();
    }

    public boolean isAutoUpdate() {
        return getConfig().getBoolean(UPDATE + "download", true);
    }

    public boolean isUpdateNotification() {
        return getConfig().getBoolean(UPDATE + "notify", true);
    }

    public int getUpdateCheckDelay() {
        return Math.max(300, getConfig().getInt(UPDATE + "delay", 43200));
    }
}