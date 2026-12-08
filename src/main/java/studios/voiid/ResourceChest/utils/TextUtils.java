package studios.voiid.ResourceChest.utils;

public final class TextUtils {
    private TextUtils() {}

    public static String toHex(byte[] bytes) {
        char[] hex = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            hex[i * 2] = Character.forDigit((bytes[i] & 0xff) >>> 4, 16);
            hex[i * 2 + 1] = Character.forDigit(bytes[i] & 0x0f, 16);
        }
        return new String(hex);
    }

    public static String toLegacy(String message) {
        return message.replace("&", "\u00A7");
    }
}
