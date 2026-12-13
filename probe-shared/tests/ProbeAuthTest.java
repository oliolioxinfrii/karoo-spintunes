import io.karoomedia.protocol.ProbeAuth;
import java.security.MessageDigest;

public final class ProbeAuthTest {
    private static void check(boolean ok, String name) {
        if (!ok) throw new AssertionError(name);
    }
    public static void main(String[] args) {
        byte[] key = ProbeAuth.parseKey("000102030405060708090a0b0c0d0e0f");
        byte[] phone = ProbeAuth.parseKey("101112131415161718191a1b1c1d1e1f");
        byte[] karoo = ProbeAuth.parseKey("202122232425262728292a2b2c2d2e2f");
        byte[] p = ProbeAuth.proof(key, phone, karoo, true);
        byte[] k = ProbeAuth.proof(key, phone, karoo, false);
        check(ProbeAuth.hex(p).equals("d78f98881582c0282650dacaa15f0cf8"), "phone vector");
        check(ProbeAuth.hex(k).equals("fca1111ac717442f98f965c811cfb284"), "Karoo vector");
        check(!MessageDigest.isEqual(p, k), "role separation");
        key[0] ^= 1;
        check(!MessageDigest.isEqual(p, ProbeAuth.proof(key, phone, karoo, true)), "wrong key");
        key[0] ^= 1;
        phone[0] ^= 1;
        check(!MessageDigest.isEqual(p, ProbeAuth.proof(key, phone, karoo, true)), "fresh nonce");
        try {
            ProbeAuth.parseKey("1234");
            throw new AssertionError("accepted short key");
        } catch (IllegalArgumentException expected) {}
        System.out.println("PASS: two HMAC vectors, role separation, wrong key, changed nonce, invalid key");
    }
}
