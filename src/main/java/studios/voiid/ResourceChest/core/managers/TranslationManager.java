package studios.voiid.ResourceChest.core.managers;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import voiidstudios.tsunamilib.log.YALogger;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class TranslationManager {
    private final JavaPlugin plugin;
    private final YALogger logger;

    private final Map<String, FileConfiguration> clientLanguages = new HashMap<>();
    private FileConfiguration jarLangBase;
    private FileConfiguration langBase;
    private FileConfiguration langSelected;
    private String currentLang = LanguageFiles.DEFAULT_LANGUAGE;

    public TranslationManager(JavaPlugin plugin, YALogger logger) {
        this.plugin = plugin;
        this.logger = logger;
    }

    public void loadLanguage(String langCode) {
        LanguageFiles.installBundled(plugin);
        this.currentLang = (langCode == null || langCode.trim().isEmpty()) ? LanguageFiles.DEFAULT_LANGUAGE : langCode.trim();
        String resolvedLanguage = LanguageFiles.resolve(plugin, currentLang);
        if (resolvedLanguage == null) {
            logger.passiveWarning("Language '" + currentLang + "' was not found in langs; using en.");
            currentLang = LanguageFiles.DEFAULT_LANGUAGE;
        } else {
            currentLang = resolvedLanguage;
        }

        jarLangBase = loadYamlFromResource("langs/en.yml");
        langBase = loadYaml("langs/en.yml");
        langSelected = currentLang.equals(LanguageFiles.DEFAULT_LANGUAGE) ? langBase : loadClientLanguage(currentLang);
        clientLanguages.clear();
        clientLanguages.put(LanguageFiles.DEFAULT_LANGUAGE, langBase);
        clientLanguages.put(currentLang, langSelected);

        syncMissingKeys();
    }

    private FileConfiguration loadClientLanguage(String language) {
        String path = "langs/" + language + ".yml";
        FileConfiguration config = loadYaml(path);
        config.setDefaults(loadYamlFromResource(path));
        return config;
    }

    private FileConfiguration loadYaml(String path) {
        File file = new File(plugin.getDataFolder(), path);
        if (!file.exists()) {
            return new YamlConfiguration();
        }
        try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.load(reader);
            return yaml;
        } catch (IOException | InvalidConfigurationException e) {
            logger.passiveWarning("Could not load " + path + ": " + e.getMessage());
            return new YamlConfiguration();
        }
    }

    private FileConfiguration loadYamlFromResource(String resourcePath) {
        InputStream is = plugin.getResource(resourcePath);
        if (is == null) {
            return new YamlConfiguration();
        }
        try (InputStreamReader reader = new InputStreamReader(is, StandardCharsets.UTF_8)) {
            return YamlConfiguration.loadConfiguration(reader);
        } catch (IOException e) {
            logger.passiveWarning("Failed to load message resource: " + resourcePath + " (" + e.getMessage() + ")");
            return new YamlConfiguration();
        }
    }

    public void syncMissingKeys() {
        if (jarLangBase == null) {
            return;
        }

        File baseFile = LanguageFiles.file(plugin, LanguageFiles.DEFAULT_LANGUAGE);
        boolean changedBase = false;

        for (String key : jarLangBase.getKeys(true)) {
            if (jarLangBase.isConfigurationSection(key)) {
                continue;
            }
            Object value = jarLangBase.get(key);
            if (!langBase.contains(key)) {
                langBase.set(key, value);
                changedBase = true;
            }
        }

        try {
            if (changedBase) {
                baseFile.getParentFile().mkdirs();
                Files.write(baseFile.toPath(), langBase.saveToString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            logger.severe("Failed to save language files during sync: " + e.getMessage());
        }
    }

    public String get(String key) {
        return getFromSources(key, getSources());
    }

    public String getForLocale(String key, String clientLocale) {
        String language = LanguageFiles.clientLanguage(clientLocale);
        if (language != null) {
            FileConfiguration messages = clientLanguages.computeIfAbsent(language, this::loadClientLanguage);
            String message = messages.getString(key);
            if (message != null) return message;
        }
        return get(key);
    }

    public List<String> getStringList(String key) {
        return asStringList(key, getSources());
    }

    public String formatKey(String key, Map<String, String> placeholders) {
        String raw = get(key);
        if (raw == null) {
            return null;
        }
        return formatRaw(raw, placeholders);
    }

    public String formatRaw(String raw, Map<String, String> placeholders) {
        if (raw == null) {
            return null;
        }
        if (placeholders != null) {
            for (Map.Entry<String, String> entry : placeholders.entrySet()) {
                raw = raw.replace(entry.getKey(), entry.getValue());
            }
        }
        return raw;
    }

    private List<FileConfiguration> getSources() {
        List<FileConfiguration> sources = new ArrayList<>();
        addSource(langSelected, sources);
        addSource(langBase, sources);
        addSource(jarLangBase, sources);
        return sources;
    }

    private void addSource(FileConfiguration config, List<FileConfiguration> list) {
        if (config == null) {
            return;
        }
        list.add(config);
    }

    private String getFromSources(String key, List<FileConfiguration> sources) {
        for (FileConfiguration source : sources) {
            if (source.contains(key)) {
                return source.getString(key);
            }
        }
        return null;
    }

    private List<String> asStringList(String key, List<FileConfiguration> sources) {
        for (FileConfiguration source : sources) {
            if (source.isList(key)) {
                return source.getStringList(key);
            }
        }

        String raw = getFromSources(key, sources);
        if (raw == null) {
            return Collections.emptyList();
        }
        if (!raw.contains("\n")) {
            return Collections.singletonList(raw);
        }
        return Arrays.asList(raw.split("\n"));
    }

    public String getCurrentLanguage() {
        return currentLang;
    }
}