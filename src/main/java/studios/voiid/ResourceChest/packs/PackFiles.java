package studios.voiid.ResourceChest.packs;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

public final class PackFiles {
    private static final long MAX_BYTES = 512L * 1024 * 1024;

    public record Local(Path path, BasicFileAttributes attributes) {
        public boolean isCurrent() throws IOException {
            var current = Files.readAttributes(path, BasicFileAttributes.class);
            return current.isRegularFile() && current.size() == attributes.size()
                && current.lastModifiedTime().equals(attributes.lastModifiedTime())
                && java.util.Objects.equals(current.fileKey(), attributes.fileKey());
        }
    }

    private PackFiles() {}

    public static URI httpUri(String value) {
        URI uri = URI.create(value);
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
            || uri.getHost() == null || uri.getUserInfo() != null || uri.getPort() > 65535 || uri.getPort() == 0) {
            throw new IllegalArgumentException("Expected an HTTP(S) URL with a valid host");
        }
        return uri;
    }

    public static Local local(Path dataDirectory, String name) throws IOException {
        Path relative = Path.of(name);
        if (relative.isAbsolute() || !name.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            throw new IOException("Pack files must be relative ZIP paths");
        }
        Path data = dataDirectory.toRealPath();
        Path plugins = dataDirectory.toAbsolutePath().getParent().toRealPath();
        Path path = data.resolve(relative);
        if (!Files.exists(path)) path = plugins.resolve(relative);
        path = path.toRealPath();
        if (!path.startsWith(plugins) && !path.startsWith(data)) throw new IOException("Pack path is outside plugins");
        var attributes = Files.readAttributes(path, BasicFileAttributes.class);
        if (!attributes.isRegularFile() || attributes.size() > MAX_BYTES) {
            throw new IOException("Expected a ZIP file up to 512 MiB");
        }
        return new Local(path, attributes);
    }

    public static String sha1(Local local) throws IOException {
        String hash;
        try (InputStream input = Files.newInputStream(local.path())) {
            hash = digest(input);
        }
        if (!local.isCurrent()) throw new IOException("Pack changed while its SHA-1 was being calculated");
        return hash;
    }

    public static String sha1(URI uri) throws IOException {
        for (int redirects = 0; redirects <= 5; redirects++) {
            var connection = (HttpURLConnection) uri.toURL().openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(10000);
            connection.setRequestProperty("Accept-Encoding", "identity");
            try {
                int status = connection.getResponseCode();
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) throw new IOException("Redirect without location");
                    uri = httpUri(uri.resolve(location).toString());
                    continue;
                }
                if (status != 200) throw new IOException("HTTP " + status);
                if (connection.getContentLengthLong() > MAX_BYTES) throw new IOException("Pack exceeds 512 MiB");
                try (InputStream input = connection.getInputStream()) {
                    return digest(input);
                }
            } finally {
                connection.disconnect();
            }
        }
        throw new IOException("Too many redirects");
    }

    private static String digest(InputStream input) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-1");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
        long deadline = System.nanoTime() + java.util.concurrent.TimeUnit.MINUTES.toNanos(2);
        byte[] buffer = new byte[65536];
        long total = 0;
        int size;
        while ((size = input.read(buffer)) != -1) {
            total += size;
            if (total > MAX_BYTES) throw new IOException("Pack exceeds 512 MiB");
            if (Thread.currentThread().isInterrupted() || System.nanoTime() > deadline) {
                throw new IOException("Pack read interrupted or timed out");
            }
            digest.update(buffer, 0, size);
        }
        if (total == 0) throw new IOException("Pack is empty");
        return HexFormat.of().formatHex(digest.digest());
    }
}
