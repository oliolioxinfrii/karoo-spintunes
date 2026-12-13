package io.karoomedia.protocol;

import java.security.MessageDigest;
import java.security.GeneralSecurityException;
import java.util.UUID;
import java.util.Arrays;

/** V4 notification characteristics: same authenticated record layer, bounded JPEG blocks. */
public final class ArtworkWire {
    public static final UUID DATA = UUID.fromString("9b751b07-64e3-4ef4-9ce1-3ba88c65e721");
    public static final UUID CHANGED = UUID.fromString("9b751b08-64e3-4ef4-9ce1-3ba88c65e721");
    public static final long SYNC_MS = 60000, STALE_MS = 90000, PEER_IDLE_MS = 150000;
    public static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    public static final int MAX_IMAGE = 65536, TARGET_IMAGE = 32768, MAX_DIMENSION = 480, BLOCK = 3072;
    public static final int PREVIEW_MAX = 3072, PREVIEW_DIMENSION = 96;
    public static final byte REFRESH = 0, ART_BLOCK = 5, PREVIEW = 6;
    private ArtworkWire() {}
    public static int chunk(int mtu) { return Math.max(20, Math.min(244, mtu - 3)); }
    public static byte[] request(int index) {
        if (index < 0 || index >= (MAX_IMAGE + BLOCK - 1) / BLOCK)
            throw new IllegalArgumentException("block index");
        return new byte[]{ART_BLOCK, (byte) index};
    }
    public static int blockLength(int total, int index) {
        if (total < 1 || total > MAX_IMAGE || index < 0 || index >= (total + BLOCK - 1) / BLOCK)
            throw new IllegalArgumentException("block range");
        return Math.min(BLOCK, total - index * BLOCK);
    }
    public static byte[] block(byte[] image, int index) {
        int n = blockLength(image.length, index);
        return Arrays.copyOfRange(image, index * BLOCK, index * BLOCK + n);
    }
    public static String id(byte[] image) throws GeneralSecurityException {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(image);
        char[] hex = "0123456789abcdef".toCharArray();
        StringBuilder out = new StringBuilder(64);
        for (byte b : digest) { out.append(hex[(b & 255) >>> 4]); out.append(hex[b & 15]); }
        return out.toString();
    }
    public static boolean validId(String id) { return id != null && id.matches("[0-9a-f]{64}"); }
}
