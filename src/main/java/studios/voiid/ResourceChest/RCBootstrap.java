package studios.voiid.ResourceChest;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import java.util.stream.Collectors;

import java.io.IOException;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.plugin.java.JavaPlugin;
import studios.voiid.ResourceChest.core.PluginContext;
import studios.voiid.ResourceChest.core.managers.AdventureManager;
import studios.voiid.ResourceChest.core.managers.ConfigManager;
import studios.voiid.ResourceChest.core.managers.MainCommandManager;
import studios.voiid.ResourceChest.core.metrics.MetricsManager;
import studios.voiid.ResourceChest.hosting.SelfHost;
import studios.voiid.ResourceChest.listeners.PackListener;
import studios.voiid.ResourceChest.listeners.PlayerProtection;
import studios.voiid.ResourceChest.listeners.UpdateNotifyListener;
import studios.voiid.ResourceChest.packs.PackDelivery;
import studios.voiid.ResourceChest.packs.PackRegistry;
import studios.voiid.ResourceChest.update.UpdateChecker;
import studios.voiid.ResourceChest.update.UpdateCheckerResult;
import studios.voiid.ResourceChest.update.UpdateDownloader;
import studios.voiid.ResourceChest.utils.DownloadSource;
import voiidstudios.tsunamilib.log.ConsoleBox;
import voiidstudios.tsunamilib.log.JavaLoggerImpl;
import voiidstudios.tsunamilib.log.LogPrefixStyle;
import voiidstudios.tsunamilib.log.YALogger;

public final class RCBootstrap extends JavaPlugin {
    public String version = getDescription().getVersion();

    private static final String LOADED_PROPERTY = "resourcechest.jvm.loaded";
    private static final LogPrefixStyle WE_PREFIX = LogPrefixStyle.of("§8[§aResourceChest§8] §r", "§e[ResourceChest] ", "§c[ResourceChest] ");

    private PluginContext context;
    private YALogger yaLogger;
    private String downloadSource = DownloadSource.UNKNOWN;
    private MetricsManager metricsManager;
    private BukkitTask updateTask;
    private SelfHost host;
    private PlayerProtection protection;
    private PackDelivery delivery;
    private boolean reloadingConfig;

    private UpdateChecker updateChecker;
    private UpdateDownloader updateDownloader;
    private volatile String foundNewVersion;
    private boolean firstUpdateCheck = true;

    @Override
    public void onEnable() {
        yaLogger = new YALogger(new JavaLoggerImpl(getServer().getLogger()), true, WE_PREFIX);
        
        ServerVersion serverVersion = PacketEvents.getAPI().getServerManager().getVersion();
        if (serverVersion.isOlderThan(ServerVersion.V_1_8_8)) {
            yaLogger.severe("ResourceChest requires Minecraft 1.8.8 or newer.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        long pluginStart = System.nanoTime();

        yaLogger.process("Warming up...");

        downloadSource = DownloadSource.load(this);
        sendConsoleBanner();

        sendConsoleInformationMessage();

        yaLogger.process("Getting everything ready for you...");

        if (Boolean.getBoolean(LOADED_PROPERTY)) {
            sendConsoleReloadWarning();
        } else {
            System.setProperty(LOADED_PROPERTY, "true");
        }

        context = new PluginContext(this);
        metricsManager = new MetricsManager(context);
        host = new SelfHost();
        AdventureManager adventure = context.getAdventureManager();
        protection = new PlayerProtection(this, adventure, context.getCommandManager(), serverVersion);
        delivery = new PackDelivery(this, context.getConfigManager(), host, protection, adventure);

        PluginManager plugins = getServer().getPluginManager();
        plugins.registerEvents(protection, this);
        plugins.registerEvents(new PackListener(delivery), this);

        yaLogger.process("Looking for commands...");

        long cmdsStart = System.nanoTime();
        int cmdsCount = context.getCommandManager().loadCoreCommands(delivery);
        registerMainCommand();
        long cmdsMs = elapsedMs(cmdsStart);

        yaLogger.success("§bRegistered " + cmdsCount + " commands. They're all ears! §7(" + cmdsMs + "ms)");

        yaLogger.process("Looking for resource packs...");

        long packsStart = System.nanoTime();
        try {
            applyResourceChestConfig(context.getConfigManager().prepare());
        } catch (IOException | InvalidConfigurationException | ReflectiveOperationException | RuntimeException failure) {
            yaLogger.severe("Could not load ResourceChest config. Fix the error and run /rc reload.", failure);
            return;
        }

        List<String> packs = context.getConfigManager().getPacks().definitions().entrySet().stream()
            .filter(entry -> entry.getValue().stream().anyMatch(variant -> !variant.hash().isEmpty()))
            .map(Map.Entry::getKey)
            .collect(Collectors.toList());
        if (packs.isEmpty()) {
            yaLogger.passiveInfo("§9No valid resource packs found");
        } else {
            yaLogger.success("§bLoaded " + packs.size() + " resource packs. They're ready for action! §7(" + elapsedMs(packsStart) + "ms)");
            for (String pack : packs) {
                yaLogger.info("  §7- §f" + pack);
            }
        }

        if (context.getConfigManager().isMetricsEnabled()) {
            yaLogger.process("Connecting the satellites...");
            metricsManager.start();
        }

        getServer().getPluginManager().registerEvents(new UpdateNotifyListener(this, context), this);

        updateChecker = new UpdateChecker(version, yaLogger);
        updateDownloader = new UpdateDownloader(yaLogger, updateChecker);

        scheduleUpdateChecks();
        
        long totalMs = elapsedMs(pluginStart);
        yaLogger.success("§aAll set! ResourceChest is set up correctly §7(" + totalMs + "ms)");
    }

    @Override
    public void onDisable() {
        yaLogger.process("Turning everything off...");

        if (updateTask != null) updateTask.cancel();
        if (delivery != null) delivery.close();
        if (protection != null) protection.close();
        if (host != null) host.close();
        if (metricsManager != null) metricsManager.stop();

        yaLogger.success("See you next time! <3");
    }

    private void scheduleUpdateChecks() {
        int delaySeconds = context.getConfigManager().getUpdateCheckDelay();

        Runnable checkTask = () -> {
            if (firstUpdateCheck) {
                yaLogger.process("Checking for updates...");
                firstUpdateCheck = false;
            } else {
                yaLogger.process("Checking for updates again...");
            }

            checkUpdates(updateChecker.check());
        };

        updateTask = getServer().getScheduler().runTaskTimerAsynchronously(this, checkTask, 0L, delaySeconds * 20L);
    }

    private void checkUpdates(UpdateCheckerResult result) {
        if (result.isError()) {
            yaLogger.passiveWarning("Failed to check for updates: " + result.getErrorMessage());
            return;
        }

        String latest = result.getLatestVersion();
        if (latest == null) {
            return;
        }

        if (version.contains("+")) {
            yaLogger.passiveSevere("Internal / testing version detected, skipping update check...");
            return;
        }

        int comparison = compareVersions(version, latest);

        if (comparison == 0) {
            return;
        }

        if (comparison > 0) {
            yaLogger.passiveQuestion("...wait, you're running a version newer than the latest stable release?");
            yaLogger.passiveSevere("Either you're a time traveler, or something went very wrong. Skipping...");
            return;
        }

        foundNewVersion = latest;

        yaLogger.passiveInfo("Latest version found: §9v" + latest);
        yaLogger.passiveInfo("Current version: §6v" + version);

        List<String> box = ConsoleBox.builder()
                .borderColor("§a")
                .title("§a!!! NEW UPDATE AVAILABLE !!!")
                .line("§aA newer version of WonderEvents is ready for you.")
                .blank()
                .line("§aLatest version: §f" + latest)
                .line("§aCurrent version: §f" + version)
                .blank()
                .line("§aDownload it at:")
                .line("§f" + UpdateChecker.RELEASES_PAGE_URL)
                .build();

        box.forEach(yaLogger::info);

        if (context.getConfigManager().isUpdateNotification()) {
            try {
                getServer().getScheduler().runTask(this, this::notifyOnlineNow);
            } catch (IllegalPluginAccessException disabled) {
                // The plugin was disabled while the update check was running.
            }
        }

        if (context.getConfigManager().isAutoUpdate()) {
            yaLogger.process("Auto-update enabled. §bDownloading " + latest + "...");
            updateDownloader.downloadUpdate();
        }
    }

    private void notifyOnlineNow() {
        if (foundNewVersion == null) {
            return;
        }

        Map<String, String> placeholders = new HashMap<>();
        placeholders.put("%LATEST%", foundNewVersion);
        placeholders.put("%CURRENT%", version);
        placeholders.put("%UPDATELINK%", UpdateChecker.RELEASES_PAGE_URL);

        for (Player player : getServer().getOnlinePlayers()) {
            if (player.hasPermission(UpdateNotifyListener.PERMISSION)) {
                context.getMessagesManager().sendList(player, "system.update.available", placeholders);
            }
        }
    }

    private int compareVersions(String v1, String v2) {
        try {
            String[] parts1 = v1.split("[.+\\-]");
            String[] parts2 = v2.split("[.+\\-]");
            int len = Math.max(parts1.length, parts2.length);
            for (int i = 0; i < len; i++) {
                int a = i < parts1.length ? Integer.parseInt(parts1[i]) : 0;
                int b = i < parts2.length ? Integer.parseInt(parts2[i]) : 0;
                if (a != b) return a - b;
            }
            return 0;
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    public String getFoundNewVersion() {
        return foundNewVersion;
    }

    public void reloadResourceChest(Consumer<Exception> completion) {
        reloadResourceChest(null, Collections.emptyList(), completion);
    }

    public void reloadResourceChest(PackRegistry original, List<PackRegistry.HashChange> updates, Consumer<Exception> completion) {
        if (reloadingConfig) {
            completion.accept(new IOException("ResourceChest is already reloading"));
            return;
        }
        reloadingConfig = true;
        ConfigManager config = context.getConfigManager();
        getServer().getScheduler().runTaskAsynchronously(this, () -> {
            Runnable finish;
            try {
                if (!updates.isEmpty()) config.saveHashes(original, updates);
                ConfigManager.Loaded candidate = config.prepare();
                finish = () -> finishResourceChestReload(candidate, completion);
            } catch (IOException | InvalidConfigurationException | RuntimeException failure) {
                finish = () -> {
                    reloadingConfig = false;
                    completion.accept(failure);
                };
            }
            try {
                getServer().getScheduler().runTask(this, finish);
            } catch (IllegalPluginAccessException disabled) {
                // The plugin was disabled while the config was being loaded.
            }
        });
    }

    private void finishResourceChestReload(ConfigManager.Loaded candidate, Consumer<Exception> completion) {
        Exception error = null;
        try {
            applyResourceChestConfig(candidate);
        } catch (IOException | ReflectiveOperationException | RuntimeException failure) {
            error = failure;
        }
        reloadingConfig = false;
        completion.accept(error);
    }

    private void applyResourceChestConfig(ConfigManager.Loaded candidate) throws IOException, ReflectiveOperationException {
        ConfigManager config = context.getConfigManager();
        config.apply(candidate, host);
        if (PacketEvents.getAPI().getServerManager().getVersion().isOlderThan(ServerVersion.V_1_20_3)) {
            yaLogger.warning("Minecraft versions before 1.20.3 receive only the last compatible pack in Resource_Packs.apply.");
        }
        yaLogger.setDebug(config.getConfig().getBoolean("Config.debug"));
        host.logDownloads(getServer().getPort(), this::debug);
    }

    private void registerMainCommand() {
        PluginCommand command = Objects.requireNonNull(getCommand("resourcechest"));
        MainCommandManager manager = new MainCommandManager(context);
        command.setExecutor(manager);
        command.setTabCompleter(manager);
    }

    public PluginContext getPluginContext() {
        return context;
    }

    public void debug(String message) {
        yaLogger.debug(ChatColor.GOLD + "(DEBUG)" + ChatColor.RESET + " " + message);
    }

    public YALogger getYALogger() {
        return yaLogger;
    }

    private long elapsedMs(long startNano) {
        return (System.nanoTime() - startNano) / 1_000_000L;
    }

    private void sendConsoleBanner(){
        yaLogger.info("");
        yaLogger.info("    ::::::::::::::::::::::::    ");
        yaLogger.info("    ::::::::::::::::::::::::    ");
        yaLogger.info("::::::::::::::::::::::::::::::::");
        yaLogger.info("::::::::::::::::::::::::::::::::");
        yaLogger.info(":::::::::::::     ::::::::::::::");;
        yaLogger.info(":::::::::::  :::::  ::::::::::::");
        yaLogger.info("             :::::              ");
        yaLogger.info(":::::::::::  :::::  ::::::::::::");
        yaLogger.info(":::::::::::  :::::  ::::::::::::");
        yaLogger.info(":::::::::::::     ::::::::::::::");
        yaLogger.info("::::::::::::::::::::::::::::::::");
        yaLogger.info("::::::::::::::::::::::::::::::::");
        yaLogger.info("::::::::::::::::::::::::::::::::");
        yaLogger.info("::::::::::::::::::::::::::::::::");
        yaLogger.info("::::::::::::::::::::::::::::::::");
        yaLogger.info("::::::::::::::::::::::::::::::::");
        yaLogger.info("");
    }

    public String getDownloadSource() {
        return downloadSource;
    }

    public void sendConsoleInformationMessage() {
        List<String> box = ConsoleBox.builder()
                .borderColor("§8")
                .title("§aResourceChest")
                .line("§fVersion: §a" + version)
                .line("§fRunning on: " + platformInfo())
                .line("§fDownloaded from: §a" + downloadSource)
                .footer(dateText())
                .build();

        box.forEach(yaLogger::info);
    }

    private void sendConsoleReloadWarning() {
        final String[] RELOAD_PREFIXES = {
            "WHAT ARE YOU DOING?!",
            "OH HELL NO.",
            "...seriously?",
            "bro.",
            "nope. nope. nope.",
            "have you tried NOT doing that?",
            "the council does not approve.",
            "skill issue.",
            "i am so tired of you.",
            "do you feel powerful? does this make you feel powerful?",
            "i will not stand for this.",
            "i will not tolerate such ingratitude.",
            "i love you very much, but this time you've really gone too far."
        };

        String prefix = RELOAD_PREFIXES[ThreadLocalRandom.current().nextInt(RELOAD_PREFIXES.length)];

        List<String> box = ConsoleBox.builder()
                .title("⚠ " + prefix + " ⚠")
                .line("Server reload detected by ResourceChest.")
                .line("This usually happens when you use /bukkit:reload, PlugMan, or similar.")
                .blank()
                .line("This action IS NOT SUPPORTED and may cause SERIOUS PROBLEMS WITH THE")
                .line("RESOURCE PACKS BEING SERVED!!!")
                .blank()
                .line("YOU WILL GET NO SUPPORT FOR THE PLUGIN FOR ANY ISSUES YOU ENCOUNTER")
                .line("AFTER THE SERVER RELOAD!")
                .blank()
                .line("Please restart the server and don't do hot reloads, they hurt the plugins'")
                .line("feelings :(")
                .blank()
                .line("More info: https://madelinemiller.dev/blog/problem-with-reload/")
                .footer("#RestartYourServerAndNeverReloadIt")
                .build();

        box.forEach(yaLogger::warning);
    }

    public static String platformInfo(){
        try{
            Class.forName("io.papermc.paper.ServerBuildInfo");
            return modernInfo();
        }catch(ClassNotFoundException ignored){
            return legacyInfo();
        }
    }
    
    private static String modernInfo(){
        io.papermc.paper.ServerBuildInfo info = io.papermc.paper.ServerBuildInfo.buildInfo();
        
        String name = info.brandName();
        String mcVersion = info.minecraftVersionName();

        OptionalInt build = info.buildNumber();
        if(!build.isPresent())
            return String.format("§a%s §7(MC: %s)", name, mcVersion);
        
        return String.format("§a%s §7(MC: %s, Build: %s)", name, mcVersion, build.getAsInt());
    }
    
    private static String legacyInfo(){
        String bukkitVersion = Bukkit.getBukkitVersion(); // "1.8.8-R0.1-SNAPSHOT"
        String mcVersion = bukkitVersion.split("-")[0];
        
        String raw = Bukkit.getVersion(); // "git-Paper-1618 (MC: 1.16.5)"
        String name = extractBrand(raw);
        
        return String.format("§a%s §7(MC: %s)", name, mcVersion);
    }
    
    private static String extractBrand(String rawVersion){
        if(rawVersion != null && rawVersion.startsWith("git-")){
            String stripped = rawVersion.substring(4);
            int dash = stripped.indexOf('-');
            if(dash > 0)
                return stripped.substring(0, dash);
        }
        
        return Bukkit.getName();
    }

    private String dateText() {
        LocalDate date = LocalDate.now();

        switch (date.getMonth()) {
            case JANUARY:
                if (date.getDayOfMonth() == 1) {
                    return "§fNew year, new bugs... uh, I mean, adventures!! <3";
                }
                break;
            case FEBRUARY:
                if (date.getDayOfMonth() == 29) {
                    return "§fFebruary 29. I guess that's better than seeing a friendly creeper.";
                }
                break;
            case MARCH:
                if (date.getDayOfMonth() == 13) {
                    return "§fToday is my dev's birthday. Happy birthday, MaxxVoiid! :D";
                }
                break;
            case APRIL:
                if (date.getDayOfMonth() == 1) {
                    return "§fToday is April 1. If something explodes... maybe it was on purpose.";
                }
                break;
            case JUNE:
                String[] PRIDE_MESSAGES = {
                        "§cHap§6py P§erid§ae Mo§9nth§d! <3",
                        "§cJune i§6s here§e. Time §ato bri§bng out §9the co§dlors ;)",
                        "§cHave §6a won§ederf§aul Pr§bide M§9onth§d! <3"
                };

                return PRIDE_MESSAGES[ThreadLocalRandom.current().nextInt(PRIDE_MESSAGES.length)];
            case OCTOBER:
                if (date.getDayOfMonth() == 31) {
                    return "§fTonight, even the bugs are scarier... Happy Halloween!";
                }
                break;
            case DECEMBER:
                if (date.getDayOfMonth() > 23 && date.getDayOfMonth() < 27) {
                    return "§fMerry Christmas! Hopefully no plugins will give you any errors today <3";
                }
                break;
            default:
                break;
        }

        String[] VS_MESSAGES = {
                "§fMade with <3 from Voiid Studios",
                "§fThe Voiid Studios Team says hello ;)",
                "§fVoiid Studios on top! <3",
                "§fVoiid Studios was here :D"
        };

        return VS_MESSAGES[ThreadLocalRandom.current().nextInt(VS_MESSAGES.length)];
    }
}