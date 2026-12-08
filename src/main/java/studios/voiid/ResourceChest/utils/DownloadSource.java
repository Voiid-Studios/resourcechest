package studios.voiid.ResourceChest.utils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

public final class DownloadSource {
    private static final String FILE_NAME = "internal.yml";
    private static final String KEY = "Internal.Download_Source";
    public static final String UNKNOWN = "Unknown";

    private DownloadSource() {}

    public static String load(Plugin plugin) {
        Path file = plugin.getDataFolder().toPath().resolve(FILE_NAME);
        try {
            if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
                install(plugin, file);
            }
            YamlConfiguration settings = YamlFiles.read(file).yaml();
            if (settings.isInt(KEY)) {
                switch (settings.getInt(KEY)) {
                    case 134: return "Modrinth";
                    case 78: return "GitHub";
                    default: return UNKNOWN;
                }
            }
        } catch (IOException | InvalidConfigurationException failure) {
            plugin.getLogger().warning("Could not read " + FILE_NAME + ": " + failure.getMessage());
        }
        return UNKNOWN;
    }

    private static void install(Plugin plugin, Path file) throws IOException {
        Files.createDirectories(file.getParent());
        try (InputStream resource = plugin.getResource(FILE_NAME)) {
            if (resource == null) throw new IOException("Missing bundled " + FILE_NAME);
            Files.copy(resource, file);
        } catch (FileAlreadyExistsException alreadyInstalled) {
            // Keep the existing copy if it appeared during installation.
        }
    }
}
