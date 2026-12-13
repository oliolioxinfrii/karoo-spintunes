import io.karoomedia.protocol.ArtworkWire;
import io.karoomedia.protocol.MediaChannel;
import java.util.Arrays;
import java.io.ByteArrayOutputStream;
public class ArtworkWireTest {
    public static void main(String[] args) throws Exception {
        byte[] source = new byte[ArtworkWire.MAX_IMAGE];
        new java.util.Random(42).nextBytes(source);
        byte[] key = new byte[16], phone = new byte[16], karoo = new byte[16];
        karoo[0]=1;
        for (int mtu : new int[]{23, 64, 185, 247, 517}) {
            MediaChannel sender = new MediaChannel(key, phone, karoo, true);
            MediaChannel receiver = new MediaChannel(key, phone, karoo, false);
            ByteArrayOutputStream received = new ByteArrayOutputStream();
            int chunk = ArtworkWire.chunk(mtu);
            for (int i=0; i<(source.length+ArtworkWire.BLOCK-1)/ArtworkWire.BLOCK; i++) {
                byte[] framed = MediaChannel.frame(sender.seal(ArtworkWire.block(source,i)));
                MediaChannel.FrameReader reader = new MediaChannel.FrameReader(chunk);
                byte[] sealed = null;
                for (int p=0; p<framed.length; p+=chunk) {
                    sealed = reader.add(Arrays.copyOfRange(framed,p,Math.min(framed.length,p+chunk)));
                    if (p+chunk<framed.length && sealed!=null) throw new AssertionError("premature frame");
                }
                received.write(receiver.open(sealed));
            }
            if (!Arrays.equals(source,received.toByteArray())) throw new AssertionError("roundtrip");
            if (!ArtworkWire.id(source).equals(ArtworkWire.id(received.toByteArray()))) throw new AssertionError("digest");
            sender.close();receiver.close();
        }
        try { ArtworkWire.blockLength(1,1); throw new AssertionError("range"); } catch (IllegalArgumentException ok) {}
        try { ArtworkWire.blockLength(ArtworkWire.MAX_IMAGE+1,0); throw new AssertionError("size"); } catch (IllegalArgumentException ok) {}
        System.out.println("ArtworkWireTest PASS");
    }
}
