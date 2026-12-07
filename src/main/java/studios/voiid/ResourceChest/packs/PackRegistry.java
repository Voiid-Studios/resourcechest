package studios.voiid.ResourceChest.packs;

import com.github.retrooper.packetevents.manager.server.ServerVersion;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

public record PackRegistry(Map<String, List<PackRegistry.Variant>> definitions, List<String> order,
                           Map<String, PackFiles.Local> hosted) {
    private static final Map<String, Integer> PROTOCOLS = protocols();
    private static final String PACKS = "Resource_Packs.list";

    public record Range(int protocol, boolean minimum) {
        boolean matches(int candidate) {
            return minimum ? candidate >= protocol : candidate == protocol;
        }
    }

    public record Variant(String name, int index, String source, boolean local, String hash, String configuredHash,
                          List<String> versions, List<Range> ranges) {
        boolean matches(int protocol) {
            return ranges.isEmpty() || ranges.stream().anyMatch(range -> range.matches(protocol));
        }
    }

    public record HashChange(Variant variant, String hash) {}
    public record HashResult(int unchanged, int failed, List<HashChange> updates) {}

    public static PackRegistry read(YamlConfiguration yaml, Path data, boolean hostEnabled,
                                    Consumer<String> warning) {
        var definitions = new LinkedHashMap<String, List<Variant>>();
        var routes = new HashMap<String, PackFiles.Local>();
        var localHashes = new HashMap<Path, String>();
        ConfigurationSection packs = yaml.getConfigurationSection(PACKS);
        if (packs != null) {
            for (String name : packs.getKeys(false)) {
                Object value = packs.get(name);
                List<Variant> variants = new ArrayList<>();
                if (value instanceof ConfigurationSection section) {
                    readVariant(name, -1, section.getValues(false), variants, routes, localHashes, data, hostEnabled, warning);
                } else if (value instanceof List<?> entries) {
                    for (int index = 0; index < entries.size(); index++) {
                        if (entries.get(index) instanceof Map<?, ?> fields) {
                            readVariant(name, index, fields, variants, routes, localHashes, data, hostEnabled, warning);
                        } else {
                            warning.accept(name + " #" + (index + 1) + " must be a pack mapping");
                        }
                    }
                } else {
                    warning.accept(name + " must be a pack mapping or list of variants");
                }
                definitions.put(name, List.copyOf(variants));
            }
        }
        List<String> order = List.copyOf(new LinkedHashSet<>(yaml.getStringList("Resource_Packs.apply")));
        for (String name : order) {
            if (!definitions.containsKey(name)) warning.accept("Unknown pack in Resource_Packs.apply: " + name);
        }
        return new PackRegistry(java.util.Collections.unmodifiableMap(definitions), order, Map.copyOf(routes));
    }

    private static void readVariant(String name, int index, Map<?, ?> fields, List<Variant> variants,
                                    Map<String, PackFiles.Local> routes, Map<Path, String> localHashes,
                                    Path data, boolean hostEnabled, Consumer<String> warning) {
        String url = str(fields.get("url"));
        String file = str(fields.get("file"));
        String hash = str(fields.get("hash")).toLowerCase(Locale.ROOT);
        String configuredHash = hash;
        if (url.isEmpty() && file.isEmpty()) return;
        try {
            if (!url.isEmpty() && !file.isEmpty()) throw new IllegalArgumentException("choose url or file");
            boolean local = !file.isEmpty();
            var versions = new ArrayList<String>();
            var ranges = new ArrayList<Range>();
            Object versionField = fields.get("versions");
            if (versionField != null && !(versionField instanceof List<?>)) {
                throw new IllegalArgumentException("versions must be a list");
            }
            if (versionField instanceof List<?> list) {
                for (Object element : list) {
                    String expression = str(element);
                    boolean minimum = expression.endsWith("+");
                    String version = minimum ? expression.substring(0, expression.length() - 1) : expression;
                    Integer protocol = PROTOCOLS.get(normalize(version));
                    if (protocol == null) throw new IllegalArgumentException("unknown Minecraft version " + expression);
                    versions.add(expression);
                    ranges.add(new Range(protocol, minimum));
                }
            }
            if (local) {
                hash = "";
                if (hostEnabled) {
                    try {
                        PackFiles.Local source = PackFiles.local(data, file);
                        hash = localHashes.get(source.path());
                        if (hash == null) {
                            hash = PackFiles.sha1(source);
                            localHashes.put(source.path(), hash);
                        }
                        routes.putIfAbsent(hash, source);
                    } catch (IOException failure) {
                        warning.accept(name + ": " + failure.getMessage());
                    }
                }
            } else {
                PackFiles.httpUri(url);
                if (!hash.matches("[0-9a-f]{40}")) {
                    warning.accept(name + " needs a SHA-1. Run /rc generate_hashes " + name);
                    hash = "";
                }
            }
            variants.add(new Variant(name, index, local ? file : url, local, hash, configuredHash,
                List.copyOf(versions), List.copyOf(ranges)));
        } catch (IllegalArgumentException failure) {
            warning.accept(name + (index < 0 ? "" : " #" + (index + 1)) + ": " + failure.getMessage());
        }
    }

    public List<Variant> select(int protocol, boolean canHost) {
        List<Variant> result = new ArrayList<>();
        for (String name : order) {
            for (Variant variant : definitions.getOrDefault(name, List.of())) {
                if (!variant.hash().isEmpty() && (!variant.local() || canHost) && variant.matches(protocol)) {
                    result.add(variant);
                    break;
                }
            }
        }
        return result;
    }

    public HashResult generate(String name, Path data, Consumer<String> warning) {
        int unchanged = 0;
        int failed = 0;
        List<HashChange> changes = new ArrayList<>();
        List<Variant> variants = name.equalsIgnoreCase("all")
            ? definitions.values().stream().flatMap(List::stream).toList()
            : definitions.getOrDefault(name, List.of());
        for (Variant variant : variants) {
            try {
                String hash = variant.local() ? PackFiles.sha1(PackFiles.local(data, variant.source()))
                    : PackFiles.sha1(URI.create(variant.source()));
                if (hash.equals(variant.configuredHash())) unchanged++;
                else changes.add(new HashChange(variant, hash));
            } catch (IOException | IllegalArgumentException error) {
                failed++;
                warning.accept(variant.name() + ": " + error.getMessage());
            }
        }
        return new HashResult(unchanged, failed, List.copyOf(changes));
    }

    public static void saveHash(YamlConfiguration yaml, HashChange change) throws IOException {
        Variant variant = change.variant();
        String key = PACKS + "." + variant.name();
        String field = variant.local() ? "file" : "url";
        if (variant.index() < 0 && variant.source().equals(str(yaml.getString(key + "." + field)))) {
            yaml.set(key + ".hash", change.hash());
            return;
        }
        List<?> old = yaml.getList(key);
        if (old != null && variant.index() >= 0 && variant.index() < old.size()
            && old.get(variant.index()) instanceof Map<?, ?> map && variant.source().equals(str(map.get(field)))) {
            var updated = new ArrayList<Object>(old);
            var fields = new LinkedHashMap<Object, Object>(map);
            fields.put("hash", change.hash());
            updated.set(variant.index(), fields);
            yaml.set(key, updated);
            return;
        }
        throw new IOException("Pack definition changed: " + variant.name());
    }

    private static Map<String, Integer> protocols() {
        Map<String, Integer> result = new HashMap<>();
        for (ServerVersion version : ServerVersion.values()) {
            if (version.name().startsWith("V_")) {
                result.put(normalize(version.name().substring(2).replace('_', '.')), version.getProtocolVersion());
            }
        }
        int legacy = ServerVersion.V_1_8.getProtocolVersion();
        for (int i = 1; i <= 9; i++) result.put("1.8." + i, legacy);
        return Map.copyOf(result);
    }

    private static String normalize(String version) {
        return version.matches("\\d+\\.\\d+\\.0") ? version.substring(0, version.length() - 2) : version;
    }

    private static String str(Object value) {
        return value == null ? "" : value.toString().trim();
    }
}
