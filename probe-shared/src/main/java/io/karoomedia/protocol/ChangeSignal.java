package io.karoomedia.protocol;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Separate, session-bound authentication for change hints, not metadata.
 * 4-byte sequence + 16-byte HMAC, fits even the default ATT MTU.
 * Gaps permitted because a hint requests current state; replays rejected. */
public final class ChangeSignal {
    private final byte[] secret;
    private long sent, received;
    private boolean closed;
    public ChangeSignal(byte[] key,byte[] phone,byte[] karoo)throws GeneralSecurityException{
        if(key.length!=16||phone.length!=16||karoo.length!=16)throw new GeneralSecurityException("signal key or nonce");
        Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(key,"HmacSHA256"));
        mac.update("KarooMusic-v4/change-hint".getBytes(StandardCharsets.US_ASCII));mac.update(phone);mac.update(karoo);
        secret=mac.doFinal();
    }
    private byte[] packet(long sequence)throws GeneralSecurityException{
        if(closed||sequence<1||sequence>0xffffffffL)throw new GeneralSecurityException("signal counter");
        byte[] seq=ByteBuffer.allocate(4).putInt((int)sequence).array();
        Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(secret,"HmacSHA256"));
        byte[] tag=mac.doFinal(seq);
        return ByteBuffer.allocate(20).put(seq).put(tag,0,16).array();
    }
    public byte[] next()throws GeneralSecurityException{
        byte[] out=packet(sent+1);sent++;return out;
    }
    public void accept(byte[] input)throws GeneralSecurityException{
        if(input.length!=20)throw new GeneralSecurityException("signal size");
        long n=Integer.toUnsignedLong(ByteBuffer.wrap(input).getInt());
        if(n<=received||!MessageDigest.isEqual(input,packet(n)))throw new GeneralSecurityException("invalid change hint");
        received=n;
    }
    public void close(){closed=true;Arrays.fill(secret,(byte)0);}
}
