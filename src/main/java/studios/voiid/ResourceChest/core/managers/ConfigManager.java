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
import studios.voiid.ResourceChest.hosting.SelfHost;
import studios.voiid.ResourceChest.packs.PackRegistry;
import studios.voiid.ResourceChest.utils.YamlFiles;

public final class ConfigManager {
    private static final String PROTECTION = "Config.player_protection.";
    private static final String HOST = "Config.self_host.";
    private static final String UPDATE = "Config.auto_updater.";
    private static final String USE_PLAYER_LOCALE = "Messages.use_player_locale";

    public static final class Protection {
        private final boolean vanish;
        private final GameMode mode;
        private final boolean commands;
        private final boolean teleport;
        private final boolean movement;
        private final boolean titleEnabled;
        private final String title;
        private final String subtitle;

        public Protection(boolean vanish, GameMode mode, boolean commands, boolean teleport, boolean movement,
            boolean titleEnabled, String title, String subtitle) {
            this.vanish = vanish;
            this.mode = mode;
            this.commands = commands;
            this.teleport = teleport;
            this.movement = movement;
            this.titleEnabled = titleEnabled;
            this.title = title;
            this.subtitle = subtitle;
        }

        public boolean vanish() { return vanish; }
        public GameMode mode() { return mode; }
        public boolean commands() { return commands; }
        public boolean teleport() { return teleport; }
        public boolean movement() { return movement; }
        public boolean titleEnabled() { return titleEnabled; }
        public String title() { return title; }
        public String subtitle() { return subtitle; }

        private Protection withTitle(String title, String subtitle) {
            return new Protection(vanish, mode, commands, teleport, movement, titleEnabled, title, subtitle);
        }
    }

    public static final class Hosting {
        private final boolean enabled;
        private final URI address;
        private final boolean gameOnly;
        private final int simultaneous;
        private final int megabytes;

        public Hosting(boolean enabled, URI address, boolean gameOnly, int simultaneous, int megabytes) {
            this.enabled = enabled;
            this.address = address;
            this.gameOnly = gameOnly;
            this.simultaneous = simultaneous;
            this.megabytes = megabytes;
        }

        public boolean enabled() { return enabled; }
        public URI address() { return address; }
        public boolean gameOnly() { return gameOnly; }
        public int simultaneous() { return simultaneous; }
        public int megabytes() { return megabytes; }
    }

    private final RCBootstrap plugin;
    private final Path configFile;
    public static final class Loaded {
        final YamlFiles.Source source;
        final MessagesManager messages;
        final PackRegistry packs;
        final Protection protection;
        final Hosting hosting;

        Loaded(YamlFiles.Source source, MessagesManager messages, PackRegistry packs, Protection protection, Hosting hosting) {
            this.source = source;
            this.messages = messages;
            this.packs = packs;
            this.protection = protection;
            this.hosting = hosting;
        }

        public PackRegistry packs() { return packs; }

        public Protection getProtection(String locale) {
            YamlConfiguration yaml = source.yaml();
            if (!protection.titleEnabled() || locale == null || !yaml.getBoolean(USE_PLAYER_LOCALE)) return protection;
            TranslationManager translations = messages.getTranslations();
            return protection.withTitle(translations.getForLocale("player.protection.title", locale),
                translations.getForLocale("player.protection.subtitle", locale));
        }

        public boolean isRequired() {
            return source.yaml().getBoolean("Resource_Packs.required", true);
        }

        public long getPromptTimeout() {
            return source.yaml().getLong("Config.prompt_screen.timeout", -1);
        }

        public String getPromptMessage(String locale) {
            return playerMessage(source.yaml(), messages, "Config.prompt_screen.message", "player.prompt", locale);
        }

        public boolean shouldRetry(String status) {
            return source.yaml().getBoolean("Config.retries.status." + status + ".enabled");
        }

        public int getMaxRetries() {
            return Math.max(0, source.yaml().getInt("Config.retries.max", 2));
        }

        public boolean shouldKickOnMaxRetries() {
            return source.yaml().getBoolean("Config.retries.kick", true);
        }

        public String getKickMessage(String status, String locale) {
            YamlConfiguration yaml = source.yaml();
            String path = "Config.kick.status." + status + ".";
            if ("PROMPT_TIMEOUT".equals(status) && !yaml.contains(path + "enabled")) {
                path = "Config.kick.status.DECLINED.";
            }
            if (!yaml.getBoolean(path + "enabled")) return null;
            String message = playerMessage(yaml, messages, path + "kick_message", "player.kick." + status, locale);
            return message == null ? "Resource pack: " + status : message;
        }

        public long getKickDelay() {
            return Math.max(1, source.yaml().getLong("Config.kick.delay"));
        }
    }

    private volatile Loaded loaded;

    public ConfigManager(RCBootstrap plugin) {
        this.plugin = plugin;
        configFile = plugin.getDataFolder().toPath().resolve("config.yml");
    }

    public Loaded prepare() throws IOException, InvalidConfigurationException {
        if (!Files.exists(configFile)) {
            plugin.saveDefaultConfig();
            LanguageFiles.installBundled(plugin);
            String locale = Locale.getDefault().getLanguage();
            if (LanguageFiles.resolve(plugin, locale) != null && !LanguageFiles.DEFAULT_LANGUAGE.equals(locale)) {
                YamlFiles.Source initial = YamlFiles.read(configFile);
                initial.yaml().set("Messages.language", locale);
                YamlFiles.save(configFile, initial);
            }
        }

        YamlFiles.Source candidate = YamlFiles.read(configFile);
        YamlConfiguration yaml = candidate.yaml();
        Hosting hosting = readHosting(yaml);
        String mode = yaml.getString(PROTECTION + "temporal_gamemode", "SPECTATOR").trim();
        GameMode gameMode = mode.equalsIgnoreCase("SAME") ? null : GameMode.valueOf(mode.toUpperCase(Locale.ROOT));
        PackRegistry registry = PackRegistry.read(yaml, hosting.enabled(), plugin.getYALogger()::warning);
        MessagesManager translations = new MessagesManager(plugin, yaml.getString("Messages.language", LanguageFiles.DEFAULT_LANGUAGE), plugin.getYALogger());
        Protection playerProtection = new Protection(yaml.getBoolean(PROTECTION + "vanish", true), gameMode,
            yaml.getBoolean(PROTECTION + "cancel_commands", true), yaml.getBoolean(PROTECTION + "cancel_teleport", true),
            yaml.getBoolean(PROTECTION + "cancel_movement", true), yaml.getBoolean(PROTECTION + "title.enabled", true),
            playerMessage(yaml, translations, PROTECTION + "title.title", "player.protection.title", null),
            playerMessage(yaml, translations, PROTECTION + "title.subtitle", "player.protection.subtitle", null));

        return new Loaded(candidate, translations, registry, playerProtection, hosting);
    }

    public void apply(Loaded candidate, SelfHost host) throws IOException, ReflectiveOperationException {
        host.configure(candidate.hosting, candidate.packs.hosted());
        loaded = candidate;
    }

    public Loaded snapshot() {
        return loaded;
    }

    public void saveHashes(PackRegistry original, List<PackRegistry.HashChange> updates)
            throws IOException, InvalidConfigurationException {
        YamlFiles.Source saved = YamlFiles.read(configFile);
        Loaded current = loaded;
        if (current.packs != original || !current.source.fingerprint().equals(saved.fingerprint())) {
            throw new IOException("config.yml changed. Run /rc reload and generate the hashes again.");
        }
        for (PackRegistry.HashChange change : updates) {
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
        return loaded.source.yaml();
    }

    public boolean isLoaded() {
        return loaded != null;
    }

    public MessagesManager getMessages() {
        Loaded current = loaded;
        return current == null ? null : current.messages;
    }

    public PackRegistry getPacks() {
        return loaded.packs;
    }

    public long getPromptDelay() {
        return Math.max(1, getConfig().getLong("Config.prompt_screen.delay", 20));
    }

    private static String playerMessage(YamlConfiguration yaml, MessagesManager messages, String legacyPath,
                                        String translationKey, String locale) {
        String message = messages.getTranslations().getForLocale(translationKey,
            yaml.getBoolean(USE_PLAYER_LOCALE) ? locale : null);
        // Keep explicit overrides from configurations written before messages moved to the language files.
        return yaml.contains(USE_PLAYER_LOCALE) ? message : yaml.getString(legacyPath, message);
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