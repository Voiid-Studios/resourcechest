package studios.voiid.ResourceChest.packs;

import com.github.retrooper.packetevents.manager.server.ServerVersion;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

public final class PackRegistry {
    private final Map<String, List<PackRegistry.Variant>> definitions;
    private final List<String> order;
    private final Map<String, PackFiles.Local> hosted;

    public PackRegistry(Map<String, List<PackRegistry.Variant>> definitions, List<String> order,
        Map<String, PackFiles.Local> hosted) {
        this.definitions = definitions;
        this.order = order;
        this.hosted = hosted;
    }

    public Map<String, List<PackRegistry.Variant>> definitions() { return definitions; }
    public List<String> order() { return order; }
    public Map<String, PackFiles.Local> hosted() { return hosted; }

    private static final Map<String, Integer> PROTOCOLS = protocols();
    private static final String PACKS = "Resource_Packs.list";

    public static final class Range {
        private static final String OPERATOR = "(==|>=|<=|>|<)\\s*";
        private static final Pattern VERSION_EXPRESSION = Pattern.compile(OPERATOR + "([0-9]+(?:\\.[0-9]+)+)");
        private static final Pattern PROTOCOL_EXPRESSION = Pattern.compile(OPERATOR + "([0-9]+)");

        private final int protocol;
        private final String operator;
        private final boolean numeric;

        public Range(int protocol, boolean minimum) {
            this(protocol, minimum ? ">=" : "==", false);
        }

        private Range(int protocol, String operator, boolean numeric) {
            this.protocol = protocol;
            this.operator = operator;
            this.numeric = numeric;
        }

        public int protocol() { return protocol; }
        public boolean minimum() { return operator.equals(">="); }

        private static Matcher matchExpression(String expression, boolean numeric) {
            Matcher match = (numeric ? PROTOCOL_EXPRESSION : VERSION_EXPRESSION).matcher(expression);
            if (!match.matches()) {
                throw new IllegalArgumentException("invalid Minecraft " + (numeric ? "protocol" : "version")
                    + " expression '" + expression + "'. Use ==, >, >=, <, or <=, e.g. "
                    + (numeric ? "== 47" : ">= 1.20.3"));
            }
            return match;
        }

        private static Range parseProtocol(String expression) {
            Matcher match = matchExpression(expression, true);
            try {
                return new Range(Integer.parseInt(match.group(2)), match.group(1), true);
            } catch (NumberFormatException failure) {
                throw new IllegalArgumentException("Minecraft protocol number is out of range in '" + expression + "'");
            }
        }

        boolean matches(int versionProtocol, int clientProtocol) {
            int candidate = numeric ? clientProtocol : versionProtocol;
            if (candidate < 0) return false;
            switch (operator) {
                case ">": return candidate > protocol;
                case ">=": return candidate >= protocol;
                case "<": return candidate < protocol;
                case "<=": return candidate <= protocol;
                default: return candidate == protocol;
            }
        }
    }

    public static final class Variant {
        private final String name;
        private final int index;
        private final String source;
        private final boolean local;
        private final String hash;
        private final String configuredHash;
        private final List<String> versions;
        private final List<String> protocolRules;
        private final List<Range> ranges;

        public Variant(String name, int index, String source, boolean local, String hash, String configuredHash,
            List<String> versions, List<Range> ranges) {
            this(name, index, source, local, hash, configuredHash, versions, Collections.emptyList(), ranges);
        }

        private Variant(String name, int index, String source, boolean local, String hash, String configuredHash,
            List<String> versions, List<String> protocolRules, List<Range> ranges) {
            this.name = name;
            this.index = index;
            this.source = source;
            this.local = local;
            this.hash = hash;
            this.configuredHash = configuredHash;
            this.versions = versions;
            this.protocolRules = protocolRules;
            this.ranges = ranges;
        }

        public String name() { return name; }
        public int index() { return index; }
        public String source() { return source; }
        public boolean local() { return local; }
        public String hash() { return hash; }
        public String configuredHash() { return configuredHash; }
        public List<String> versions() { return versions; }
        public List<String> protocolRules() { return protocolRules; }
        public List<Range> ranges() { return ranges; }

        boolean matches(int versionProtocol, int clientProtocol) {
            return ranges.isEmpty() || ranges.stream().anyMatch(range -> range.matches(versionProtocol, clientProtocol));
        }
    }

    public static final class HashChange {
        private final Variant variant;
        private final String hash;

        public HashChange(Variant variant, String hash) {
            this.variant = variant;
            this.hash = hash;
        }

        public Variant variant() { return variant; }
        public String hash() { return hash; }
    }

    public static final class HashResult {
        private final int unchanged;
        private final int failed;
        private final List<HashChange> updates;

        public HashResult(int unchanged, int failed, List<HashChange> updates) {
            this.unchanged = unchanged;
            this.failed = failed;
            this.updates = updates;
        }

        public int unchanged() { return unchanged; }
        public int failed() { return failed; }
        public List<HashChange> updates() { return updates; }
    }

    public static PackRegistry read(YamlConfiguration yaml, boolean hostEnabled,
                                    Consumer<String> warning) {
        Map<String, List<Variant>> definitions = new LinkedHashMap<String, List<Variant>>();
        Map<String, PackFiles.Local> routes = new HashMap<String, PackFiles.Local>();
        Map<Path, String> localHashes = new HashMap<Path, String>();
        ConfigurationSection packs = yaml.getConfigurationSection(PACKS);
        if (packs != null) {
            for (String name : packs.getKeys(false)) {
                Object value = packs.get(name);
                List<Variant> variants = new ArrayList<>();
                if (value instanceof ConfigurationSection) {
                    ConfigurationSection section = (ConfigurationSection) value;
                    readVariant(name, -1, section.getValues(false), variants, routes, localHashes, hostEnabled, warning);
                } else if (value instanceof List<?>) {
                    List<?> entries = (List<?>) value;
                    for (int index = 0; index < entries.size(); index++) {
                        if (entries.get(index) instanceof Map<?, ?>) {
                            Map<?, ?> fields = (Map<?, ?>) entries.get(index);
                            readVariant(name, index, fields, variants, routes, localHashes, hostEnabled, warning);
                        } else {
                            warning.accept(name + " #" + (index + 1) + " must be a pack mapping");
                        }
                    }
                } else {
                    warning.accept(name + " must be a pack mapping or list of variants");
                }
                definitions.put(name, Collections.unmodifiableList(variants));
            }
        }
        List<String> order = Collections.unmodifiableList(new ArrayList<>(new LinkedHashSet<>(yaml.getStringList("Resource_Packs.apply"))));
        for (String name : order) {
            if (!definitions.containsKey(name)) warning.accept("Unknown pack in Resource_Packs.apply: " + name);
        }
        return new PackRegistry(Collections.unmodifiableMap(definitions), order, Collections.unmodifiableMap(routes));
    }

    private static void readVariant(String name, int index, Map<?, ?> fields, List<Variant> variants,
                                    Map<String, PackFiles.Local> routes, Map<Path, String> localHashes,
                                    boolean hostEnabled, Consumer<String> warning) {
        String url = str(fields.get("url"));
        String file = str(fields.get("file"));
        String hash = str(fields.get("hash")).toLowerCase(Locale.ROOT);
        String configuredHash = hash;
        if (url.isEmpty() && file.isEmpty()) return;
        String label = name + (index < 0 ? "" : " #" + (index + 1));
        try {
            if (!url.isEmpty() && !file.isEmpty()) throw new IllegalArgumentException("choose url or file");
            boolean local = !file.isEmpty();
            List<String> protocols = readRules(fields, "protocols");
            List<String> versions = readRules(fields, "versions");
            List<Range> ranges = new ArrayList<>();
            for (String expression : protocols) {
                ranges.add(Range.parseProtocol(expression));
            }
            for (String expression : versions) {
                Matcher match = Range.matchExpression(expression, false);
                String version = match.group(2);
                Integer protocol = PROTOCOLS.get(normalize(version));
                if (protocol == null) {
                    String message = "unknown Minecraft version " + version;
                    if (protocols.isEmpty()) throw new IllegalArgumentException(message);
                    warning.accept(label + ": " + message + ". Keeping the numeric protocol rules.");
                    continue;
                }
                ranges.add(new Range(protocol, match.group(1), false));
            }
            if (local) {
                hash = "";
                if (hostEnabled) {
                    try {
                        PackFiles.Local source = PackFiles.local(file);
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
                versions, protocols, Collections.unmodifiableList(ranges)));
        } catch (IllegalArgumentException failure) {
            warning.accept(label + ": " + failure.getMessage());
        }
    }

    private static List<String> readRules(Map<?, ?> fields, String key) {
        Object field = fields.get(key);
        if (field == null) return Collections.emptyList();
        if (!(field instanceof List<?>)) throw new IllegalArgumentException(key + " must be a list");

        return Collections.unmodifiableList(((List<?>) field).stream()
            .map(PackRegistry::str)
            .collect(Collectors.toList()));
    }

    public List<Variant> select(int protocol, boolean canHost) {
        return select(protocol, canHost, false);
    }

    public List<Variant> select(int protocol, boolean canHost, boolean singlePack) {
        return select(protocol, protocol, canHost, singlePack);
    }

    public List<Variant> select(int versionProtocol, int clientProtocol, boolean canHost, boolean singlePack) {
        List<Variant> result = new ArrayList<>();
        for (String name : order) {
            for (Variant variant : definitions.getOrDefault(name, Collections.emptyList())) {
                if (!variant.hash().isEmpty() && (!variant.local() || canHost) && variant.matches(versionProtocol, clientProtocol)) {
                    result.add(variant);
                    break;
                }
            }
        }
        if (singlePack && result.size() > 1) {
            return Collections.singletonList(result.get(result.size() - 1));
        }
        return result;
    }

    public HashResult generate(String name, Consumer<String> warning) {
        int unchanged = 0;
        int failed = 0;
        List<HashChange> changes = new ArrayList<>();
        List<Variant> variants = name.equalsIgnoreCase("all")
            ? definitions.values().stream().flatMap(List::stream).collect(Collectors.toList())
            : definitions.getOrDefault(name, Collections.emptyList());
        for (Variant variant : variants) {
            try {
                String hash = variant.local() ? PackFiles.sha1(PackFiles.local(variant.source()))
                    : PackFiles.sha1(URI.create(variant.source()));
                if (hash.equals(variant.configuredHash())) unchanged++;
                else changes.add(new HashChange(variant, hash));
            } catch (IOException | IllegalArgumentException error) {
                failed++;
                warning.accept(variant.name() + ": " + error.getMessage());
            }
        }
        return new HashResult(unchanged, failed, Collections.unmodifiableList(changes));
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
            && old.get(variant.index()) instanceof Map<?, ?>) {
            Map<?, ?> map = (Map<?, ?>) old.get(variant.index());
            if (!variant.source().equals(str(map.get(field)))) {
                throw new IOException("Pack definition changed: " + variant.name());
            }
            List<Object> updated = new ArrayList<Object>(old);
            Map<Object, Object> fields = new LinkedHashMap<Object, Object>(map);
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
        return Collections.unmodifiableMap(result);
    }

    private static String normalize(String version) {
        return version.matches("\\d+\\.\\d+\\.0") ? version.substring(0, version.length() - 2) : version;
    }

    private static String str(Object value) {
        return value == null ? "" : value.toString().trim();
    }
}
