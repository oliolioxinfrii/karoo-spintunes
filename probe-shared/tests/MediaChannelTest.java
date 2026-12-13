import io.karoomedia.protocol.MediaChannel;
import java.security.GeneralSecurityException;
import java.util.Arrays;

public final class MediaChannelTest {
    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
    }
    private interface Checked { void run() throws Exception; }
    private static void rejects(Checked test, String name) throws Exception {
        try { test.run(); } catch (GeneralSecurityException expected) { return; }
        throw new AssertionError(name);
    }
    private static byte[] sequence(int start) {
        byte[] a = new byte[16];
        for (int i = 0; i < a.length; i++) a[i] = (byte)(start + i);
        return a;
    }
    private static String hex(byte[] data) {
        StringBuilder out = new StringBuilder();
        for (byte b : data) out.append(String.format("%02x", b & 255));
        return out.toString();
    }
    public static void main(String[] args) throws Exception {
        byte[] key = sequence(0), phone = sequence(16), karoo = sequence(32);
        MediaChannel client = new MediaChannel(key, phone, karoo, false);
        MediaChannel server = new MediaChannel(key, phone, karoo, true);
        byte[] command = client.seal(new byte[]{1});
        check(hex(command).equals("1d86768c8a02e3acdb5cccc6f8c3d7cc0d"), "client vector");
        check(Arrays.equals(server.open(command), new byte[]{1}), "client round trip");
        rejects(() -> server.open(command), "replay");
        rejects(() -> client.open(command), "direction separation");
        byte[] response = server.seal(new byte[]{1});
        check(hex(response).equals("34c708c84d0ca576e747b8e45dee81744b"), "server vector");
        check(Arrays.equals(client.open(response), new byte[]{1}), "server round trip");
        byte[] payload = new byte[MediaChannel.MAX_PLAIN];
        for (int i = 0; i < payload.length; i++) payload[i] = (byte)i;
        byte[] frame = MediaChannel.frame(server.seal(payload));
        MediaChannel.FrameReader reader = new MediaChannel.FrameReader();
        byte[] sealed = null;
        for (int i = 0; i < frame.length; i += MediaChannel.CHUNK) {
            sealed = reader.add(Arrays.copyOfRange(frame, i, Math.min(i + MediaChannel.CHUNK, frame.length)));
            check((sealed != null) == (i + MediaChannel.CHUNK >= frame.length), "frame completion");
        }
        check(Arrays.equals(payload, client.open(sealed)), "maximum-length multi-chunk response");
        byte[] valid = client.seal(new byte[]{2}), damaged = valid.clone();
        damaged[0] ^= 1;
        rejects(() -> server.open(damaged), "tampered ciphertext");
        check(Arrays.equals(server.open(valid), new byte[]{2}), "failed tag did not advance counter");
        MediaChannel wrong = new MediaChannel(sequence(1), phone, karoo, true);
        rejects(() -> wrong.open(command), "wrong key");
        MediaChannel fresh = new MediaChannel(key, sequence(17), karoo, true);
        rejects(() -> fresh.open(command), "cross-session replay");
        rejects(() -> new MediaChannel.FrameReader().add(new byte[]{0, 1}), "invalid frame length");
        rejects(() -> new MediaChannel.FrameReader().add(new byte[]{0, 40, 0}), "short intermediate chunk");
        rejects(() -> client.seal(new byte[MediaChannel.MAX_PLAIN + 1]), "oversized record");
        client.close(); server.close(); wrong.close(); fresh.close();
        rejects(() -> client.seal(new byte[]{0}), "closed channel");
        System.out.println("PASS: independent AES-GCM vectors, bidirectional round trips, replay, direction separation, framing, tamper, wrong key, new session, invalid bounds, close");
    }
}
