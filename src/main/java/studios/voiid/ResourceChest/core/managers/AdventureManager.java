package studios.voiid.ResourceChest.core.managers;

import com.github.retrooper.packetevents.util.adventure.AdventureSerializer;
import voiidstudios.tsunamilib.TsunamiLib;
import voiidstudios.tsunamilib.libs.adventure.text.Component;
import voiidstudios.tsunamilib.libs.adventure.text.serializer.gson.GsonComponentSerializer;
import voiidstudios.tsunamilib.libs.adventure.text.serializer.legacy.LegacyComponentSerializer;

public final class AdventureManager {
    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
        .character('§').hexColors().useUnusualXRepeatedCharacterHexFormat().build();

    private final voiidstudios.tsunamilib.managers.AdventureManager bridge;

    public AdventureManager() {
        bridge = TsunamiLib.getAPI().getAdventureManager();
        if (!bridge.isReady()) {
            throw new IllegalStateException("TsunamiLib's Adventure bridge is not ready.");
        }
    }

    public net.kyori.adventure.text.Component packetComponent(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        // TsunamiLib and PacketEvents use different Adventure namespaces.
        String json = GsonComponentSerializer.gson().serialize(parse(text));
        return AdventureSerializer.serializer().fromJson(json);
    }

    public String legacy(String text) {
        return text == null || text.trim().isEmpty() ? "" : LEGACY.serialize(parse(text));
    }

    private Component parse(String text) {
        String value = text.trim();
        if (!value.contains("<")) return bridge.legacy(value);
        try {
            return bridge.mini(value);
        } catch (IllegalArgumentException invalid) {
            return Component.text(value);
        }
    }
}