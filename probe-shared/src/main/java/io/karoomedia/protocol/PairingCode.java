package io.karoomedia.protocol;

import java.util.Locale;

/** 128-bit out-of-band pairing secret, represented as four groups of eight hex digits. */
public final class PairingCode {
    private static final String QR_PREFIX = "KAROO-MUSIC:1:";
    private PairingCode() {}
    public static String qrPayload(byte[] key) {
        if (key == null || key.length != ProbeAuth.SIZE)
            throw new IllegalArgumentException("Invalid pairing key length");
        return QR_PREFIX + ProbeAuth.hex(key).toUpperCase(Locale.ROOT);
    }
    public static byte[] parseQr(String text) {
        if (text == null || text.length() != QR_PREFIX.length() + ProbeAuth.SIZE * 2
                || !text.startsWith(QR_PREFIX))
            throw new IllegalArgumentException("Not a Karoo music pairing QR code");
        return ProbeAuth.parseKey(text.substring(QR_PREFIX.length()));
    }
    public static String format(byte[] key) {
        if (key == null || key.length != ProbeAuth.SIZE)
            throw new IllegalArgumentException("Invalid pairing key length");
        String hex = ProbeAuth.hex(key).toUpperCase(Locale.ROOT);
        return hex.substring(0,8) + "-" + hex.substring(8,16) + "-"
                + hex.substring(16,24) + "-" + hex.substring(24,32);
    }
    public static byte[] parse(String text) {
        if (text == null || text.length() > 80)
            throw new IllegalArgumentException("Enter the 32 hexadecimal digits shown on Karoo");
        String clean = text.replaceAll("[ \\t\\r\\n-]", "");
        if (!clean.matches("[0-9a-fA-F]{32}"))
            throw new IllegalArgumentException("Enter the 32 hexadecimal digits shown on Karoo");
        return ProbeAuth.parseKey(clean);
    }
}
