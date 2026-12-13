package io.karoomedia.protocol;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.Key;
import java.security.KeyStore;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Single explicitly configured peer. Encrypted at rest, never backed up.
 * No debug import fallback and no silent regeneration if storage is invalid. */
public final class PairingStore {
    private static final String ALIAS = "karoo-music-pairing-wrap-v1";
    private static final String FILE = "music-pairing-v1.bin";
    private static final int VERSION=1, IV_BYTES=12, SEALED_BYTES=ProbeAuth.SIZE+16;
    private PairingStore() {}
    private static File base(Context context) {
        return new File(context.getNoBackupFilesDir(), FILE);
    }
    private static AtomicFile file(Context context) { return new AtomicFile(base(context)); }
    public static synchronized boolean exists(Context context) {
        File f=base(context);
        return f.exists() || new File(f.getPath()+".bak").exists()
                || new File(f.getPath()+".new").exists();
    }
    private static KeyStore store() throws Exception {
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        return ks;
    }
    private static SecretKey wrappingKey(boolean create) throws Exception {
        KeyStore ks=store();
        Key key=ks.getKey(ALIAS,null);
        if (key instanceof SecretKey) return (SecretKey)key;
        if (key!=null || !create) throw new GeneralSecurityException("Pairing wrapping key unavailable");
        KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .setUserAuthenticationRequired(false)
                .build());
        return generator.generateKey();
    }
    private static byte[] aad(Context context) {
        return ("KarooMusic/PairingStore/v1/"+context.getPackageName()).getBytes(StandardCharsets.UTF_8);
    }
    public static synchronized byte[] load(Context context) throws Exception {
        if (!exists(context)) throw new IOException("No pairing saved; configure pairing first");
        byte[] data=new byte[1+IV_BYTES+SEALED_BYTES];
        try {
            try (FileInputStream in=file(context).openRead()) {
                int n=0;
                while(n<data.length){
                    int count=in.read(data,n,data.length-n);
                    if(count<0)break;
                    n+=count;
                }
                if(n!=data.length || in.read()!=-1 || (data[0]&255)!=VERSION)
                    throw new IOException("Invalid stored pairing format");
            }
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,wrappingKey(false),new GCMParameterSpec(128,data,1,IV_BYTES));
            cipher.updateAAD(aad(context));
            byte[] key=cipher.doFinal(data,1+IV_BYTES,SEALED_BYTES);
            if(key.length!=ProbeAuth.SIZE){Arrays.fill(key,(byte)0);throw new GeneralSecurityException("Invalid stored key");}
            return key;
        } finally { Arrays.fill(data,(byte)0); }
    }
    public static synchronized void saveNew(Context context,byte[] key) throws Exception {
        if(key==null||key.length!=ProbeAuth.SIZE)throw new IllegalArgumentException("Invalid pairing key");
        if(exists(context))throw new IOException("Forget existing pairing before replacing it");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE,wrappingKey(true));
        cipher.updateAAD(aad(context));
        byte[] iv=cipher.getIV(), encrypted=cipher.doFinal(key);
        if(iv.length!=IV_BYTES||encrypted.length!=SEALED_BYTES)throw new GeneralSecurityException("Invalid encrypted pairing format");
        AtomicFile f=file(context);
        FileOutputStream out=null;
        try{
            out=f.startWrite();
            out.write(VERSION);out.write(iv);out.write(encrypted);
            f.finishWrite(out);out=null;
        }catch(Exception e){if(out!=null)f.failWrite(out);throw e;}
        byte[] verify=load(context);
        try{if(!MessageDigest.isEqual(key,verify))throw new GeneralSecurityException("Pairing storage verification failed");}
        finally{Arrays.fill(verify,(byte)0);}
    }
    public static synchronized void forget(Context context) throws Exception {
        KeyStore ks=store();
        if(ks.containsAlias(ALIAS))ks.deleteEntry(ALIAS);
        file(context).delete();
        if(exists(context))throw new IOException("Pairing file removal failed");
    }
}
