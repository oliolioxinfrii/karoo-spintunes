package io.karoomedia.protocol;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Experimental record layer, not an independently audited protocol. */
public final class MediaChannel {
    public static final UUID DATA = UUID.fromString("9b751b04-64e3-4ef4-9ce1-3ba88c65e721");
    public static final int REFRESH = 0, PLAY = 1, PAUSE = 2, PREVIOUS = 3, NEXT = 4;
    public static final int CHUNK = 20, MAX_PLAIN = 4096, MAX_SEALED = MAX_PLAIN + 16;
    private final byte[] tx, rx;
    private long txCounter, rxCounter;
    private boolean closed;

    public MediaChannel(byte[] key, byte[] phone, byte[] karoo, boolean phoneRole)
            throws GeneralSecurityException {
        if (key.length != 16 || phone.length != 16 || karoo.length != 16)
            throw new GeneralSecurityException("invalid key or nonce");
        tx = derive(key, phone, karoo, phoneRole);
        rx = derive(key, phone, karoo, !phoneRole);
    }

    private static byte[] derive(byte[] key, byte[] phone, byte[] karoo, boolean fromPhone)
            throws GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        mac.update((fromPhone ? "KarooMedia-v1/phone-to-karoo" : "KarooMedia-v1/karoo-to-phone")
                .getBytes(StandardCharsets.US_ASCII));
        mac.update(phone);
        mac.update(karoo);
        return Arrays.copyOf(mac.doFinal(), 16);
    }

    public static boolean validCommand(int command) {
        return command >= REFRESH && command <= NEXT;
    }

    private static byte[] crypt(int mode, byte[] key, long counter, byte[] input)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        byte[] nonce = ByteBuffer.allocate(12).putInt(0).putLong(counter).array();
        cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        return cipher.doFinal(input);
    }

    public byte[] seal(byte[] plain) throws GeneralSecurityException {
        if (closed || txCounter == Long.MAX_VALUE || plain.length > MAX_PLAIN || plain.length == 0)
            throw new GeneralSecurityException("invalid send");
        byte[] result = crypt(Cipher.ENCRYPT_MODE, tx, txCounter, plain);
        txCounter++;
        return result;
    }

    public byte[] open(byte[] sealed) throws GeneralSecurityException {
        if (closed || rxCounter == Long.MAX_VALUE || sealed.length > MAX_SEALED || sealed.length < 17)
            throw new GeneralSecurityException("invalid receive");
        byte[] result = crypt(Cipher.DECRYPT_MODE, rx, rxCounter, sealed);
        rxCounter++;
        return result;
    }

    public void close() {
        closed = true;
        Arrays.fill(tx, (byte) 0);
        Arrays.fill(rx, (byte) 0);
    }

    /** Two-byte ciphertext length followed by encrypted record. Read in <=20-byte chunks. */
    public static byte[] frame(byte[] sealed) throws GeneralSecurityException {
        if (sealed.length < 17 || sealed.length > MAX_SEALED)
            throw new GeneralSecurityException("invalid frame size");
        return ByteBuffer.allocate(2 + sealed.length).putShort((short) sealed.length).put(sealed).array();
    }

    public static final class FrameReader {
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private int expected = -1;
        private final int chunkSize;
        public FrameReader() { this(CHUNK); }
        public FrameReader(int chunkSize) {
            if (chunkSize < CHUNK || chunkSize > 244) throw new IllegalArgumentException("chunk size");
            this.chunkSize = chunkSize;
        }

        public byte[] add(byte[] chunk) throws GeneralSecurityException {
            if (chunk.length == 0 || chunk.length > chunkSize || buffer.size() + chunk.length > MAX_SEALED + 2)
                throw new GeneralSecurityException("invalid chunk");
            buffer.write(chunk, 0, chunk.length);
            byte[] bytes = buffer.toByteArray();
            if (expected < 0 && bytes.length >= 2) {
                expected = ((bytes[0] & 255) << 8) | (bytes[1] & 255);
                if (expected < 17 || expected > MAX_SEALED)
                    throw new GeneralSecurityException("invalid length");
            }
            if (expected < 0 || bytes.length < expected + 2) {
                if (chunk.length != chunkSize) throw new GeneralSecurityException("short intermediate chunk");
                return null;
            }
            if (bytes.length != expected + 2) throw new GeneralSecurityException("trailing data");
            return Arrays.copyOfRange(bytes, 2, bytes.length);
        }
    }
}
