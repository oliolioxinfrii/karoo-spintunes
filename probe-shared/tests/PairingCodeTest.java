import io.karoomedia.protocol.PairingCode;
import io.karoomedia.protocol.ProbeAuth;
import java.util.Arrays;
import java.util.Locale;

public final class PairingCodeTest {
    private static void rejects(String s) {
        try { PairingCode.parse(s); throw new AssertionError("Accepted invalid code"); }
        catch (IllegalArgumentException expected) {}
    }
    public static void main(String[] args) {
        byte[] vector = new byte[16];
        for (int i=0;i<vector.length;i++) vector[i]=(byte)i;
        String expected="00010203-04050607-08090A0B-0C0D0E0F";
        if (!expected.equals(PairingCode.format(vector))) throw new AssertionError("format vector");
        for (int i=0;i<100;i++) {
            byte[] key=ProbeAuth.random();
            String code=PairingCode.format(key);
            if (!Arrays.equals(key,PairingCode.parse(code))) throw new AssertionError("roundtrip");
            if (!Arrays.equals(key,PairingCode.parseQr(PairingCode.qrPayload(key)))) throw new AssertionError("QR roundtrip");
            if (!Arrays.equals(key,PairingCode.parse(code.toLowerCase(Locale.ROOT).replace("-"," \n"))))
                throw new AssertionError("case and whitespace");
            if (!Arrays.equals(key,PairingCode.parse(code.replace("-","")))) throw new AssertionError("compact");
        }
        rejects(null);rejects("");rejects(expected.substring(1));rejects(expected+"0");
        rejects(expected.replace('A','Z'));rejects(expected.replace("-","_"));
        for (String invalid : new String[]{expected,"https://example.com","KAROO-MUSIC:2:"+ProbeAuth.hex(vector),
                PairingCode.qrPayload(vector)+"0",PairingCode.qrPayload(vector).replace('A','Z')}) {
            try { PairingCode.parseQr(invalid); throw new AssertionError("Accepted invalid QR"); }
            catch (IllegalArgumentException ok) {}
        }
        System.out.println("PASS: pairing code and QR payload format, random round trips, invalid input");
    }
}
