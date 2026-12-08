package studios.voiid.ResourceChest.utils;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

public final class YamlFiles {
    public static final class Source {
        private final YamlConfiguration yaml;
        private final String fingerprint;

        public Source(YamlConfiguration yaml, String fingerprint) {
            this.yaml = yaml;
            this.fingerprint = fingerprint;
        }

        public YamlConfiguration yaml() { return yaml; }
        public String fingerprint() { return fingerprint; }
    }

    private YamlFiles() {}

    public static Source read(Path file) throws IOException, InvalidConfigurationException {
        byte[] bytes = Files.readAllBytes(file);
        YamlConfiguration yaml = new YamlConfiguration();
        try (InputStreamReader reader = new InputStreamReader(new ByteArrayInputStream(bytes), StandardCharsets.UTF_8)) {
            yaml.load(reader);
        }
        return new Source(yaml, fingerprint(bytes));
    }

    public static void save(Path file, Source original) throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException();
        Path temporary = Files.createTempFile(file.toAbsolutePath().getParent(), "resourcechest-", ".yml");
        try {
            byte[] bytes = original.yaml.saveToString().getBytes(StandardCharsets.UTF_8);
            Files.write(temporary, bytes);
            if (!original.fingerprint.equals(fingerprint(Files.readAllBytes(file)))) {
                throw new IOException(file.getFileName() + " changed during the operation. Run /rc reload again.");
            }
            try {
                Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static String fingerprint(byte[] bytes) {
        try {
            return TextUtils.toHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
