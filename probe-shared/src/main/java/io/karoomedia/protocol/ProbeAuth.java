package io.karoomedia.protocol;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Test-only mutual key-possession exchange; not an encrypted media protocol. */
public final class ProbeAuth {
    public static final UUID SERVICE = UUID.fromString("9b751b02-64e3-4ef4-9ce1-3ba88c65e721");
    public static final UUID AUTH = UUID.fromString("9b751b03-64e3-4ef4-9ce1-3ba88c65e721");
    public static final int SIZE = 16;
    private static final SecureRandom RNG = new SecureRandom();

    private ProbeAuth() {}

    public static byte[] random() {
        byte[] value = new byte[SIZE];
        RNG.nextBytes(value);
        return value;
    }

    public static String hex(byte[] value) {
        StringBuilder out = new StringBuilder(value.length * 2);
        for (byte b : value) {
            out.append(Character.forDigit((b & 0xff) >>> 4, 16));
            out.append(Character.forDigit(b & 15, 16));
        }
        return out.toString();
    }

    public static byte[] parseKey(String hex) {
        if (hex.length() != SIZE * 2 || !hex.matches("[0-9a-fA-F]{32}"))
            throw new IllegalArgumentException("Expected 32 hex digits");
        byte[] key = new byte[SIZE];
        for (int i = 0; i < SIZE; i++)
            key[i] = (byte) Integer.parseInt(hex.substring(2 * i, 2 * i + 2), 16);
        return key;
    }

    public static byte[] proof(byte[] key, byte[] phone, byte[] karoo, boolean phoneRole) {
        if (key.length != SIZE || phone.length != SIZE || karoo.length != SIZE)
            throw new IllegalArgumentException("Invalid key or nonce length");
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            mac.update((phoneRole ? "KarooProbe-v1/phone" : "KarooProbe-v1/karoo")
                    .getBytes(StandardCharsets.US_ASCII));
            mac.update(phone);
            mac.update(karoo);
            return Arrays.copyOf(mac.doFinal(), SIZE);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC unavailable", e);
        }
    }
}
