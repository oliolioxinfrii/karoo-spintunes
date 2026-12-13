package io.karoomedia.protocol;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** One-use, debug-only ADB provisioning. Never logs the secret. */
public final class ProbeKey {
    private ProbeKey() {}

    public static byte[] consume(Context context) throws IOException {
        if ((context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0)
            throw new SecurityException("ADB key import requires a debug APK");
        File file = new File(context.getFilesDir(), "probe-key.txt");
        if (!file.isFile()) throw new IOException("ADB key file missing");
        byte[] raw = new byte[32];
        try {
            try (FileInputStream input = new FileInputStream(file)) {
                int read = 0;
                while (read < raw.length) {
                    int n = input.read(raw, read, raw.length - read);
                    if (n < 0) break;
                    read += n;
                }
                if (read != raw.length || input.read() != -1)
                    throw new IOException("ADB key file must contain exactly 32 hex digits");
            }
            if (!file.delete()) throw new IOException("Could not consume ADB key file");
            return ProbeAuth.parseKey(new String(raw, StandardCharsets.US_ASCII));
        } finally {
            Arrays.fill(raw, (byte) 0);
            if (file.exists()) file.delete();
        }
    }
}
