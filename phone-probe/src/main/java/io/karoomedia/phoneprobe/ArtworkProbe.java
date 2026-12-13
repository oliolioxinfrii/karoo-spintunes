package io.karoomedia.phoneprobe;

import android.app.KeyguardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.net.Uri;
import android.os.PowerManager;
import android.util.Log;
import java.util.Arrays;

// Per-service diagnostic state only. No files, image transfer or URI access.
final class ArtworkProbe {
    private static final String TAG = "KarooArtworkProbe";
    private static final String[] BITMAP_KEYS = {
            MediaMetadata.METADATA_KEY_ALBUM_ART, MediaMetadata.METADATA_KEY_ART,
            MediaMetadata.METADATA_KEY_DISPLAY_ICON
    };
    private static final String[] URI_KEYS = {
            MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_ART_URI,
            MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI
    };
    private String[] track;
    private int sequence;
    private String lastReport;
    private String[] lastSamples;

    void inspect(Context context, MediaMetadata metadata) {
        try {
            boolean locked = context.getSystemService(KeyguardManager.class).isDeviceLocked();
            boolean interactive = context.getSystemService(PowerManager.class).isInteractive();
            String status = "locked=" + locked + " interactive=" + interactive;
            if (metadata == null) {
                track = null;
                lastSamples = null;
                String report = status + " metadata=absent";
                if (!report.equals(lastReport)) Log.i(TAG, report);
                lastReport = report;
                return;
            }
            String[] identity = {
                    metadata.getString(MediaMetadata.METADATA_KEY_MEDIA_ID),
                    metadata.getString(MediaMetadata.METADATA_KEY_TITLE),
                    metadata.getString(MediaMetadata.METADATA_KEY_ARTIST),
                    metadata.getString(MediaMetadata.METADATA_KEY_ALBUM)
            };
            boolean trackChanged = !Arrays.equals(track, identity);
            if (trackChanged) { sequence++; track = identity; }
            StringBuilder report = new StringBuilder("track=").append(sequence).append(' ').append(status);
            String[] samples = new String[BITMAP_KEYS.length];
            String[] names = {"albumArt", "art", "displayIcon"};
            for (int i = 0; i < BITMAP_KEYS.length; i++) {
                Bitmap b = metadata.getBitmap(BITMAP_KEYS[i]);
                String dimensions = b == null ? "absent" : b.getWidth() + "x" + b.getHeight();
                samples[i] = sample(b);
                report.append(' ').append(names[i]).append('=').append(dimensions)
                        .append(" uri=").append(scheme(metadata.getString(URI_KEYS[i])));
            }
            String current = report.toString();
            boolean changed = lastSamples != null && !Arrays.equals(lastSamples, samples);
            if (!current.equals(lastReport) || changed)
                Log.i(TAG, current + " sampledArtworkChanged=" + (lastSamples == null ? "initial" : changed));
            lastReport = current;
            lastSamples = samples;
        } catch (RuntimeException e) {
            Log.w(TAG, "Artwork inventory failed: " + e.getClass().getSimpleName());
        }
    }

    private static String sample(Bitmap b) {
        if (b == null) return "absent";
        if (b.isRecycled() || b.getConfig() == Bitmap.Config.HARDWARE) return "unsampled";
        // Sparse pixel sample is deliberately only a change heuristic.
        int hash = 1;
        for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++)
            hash = 31 * hash + b.getPixel((int) ((long) x * (b.getWidth() - 1) / 7),
                    (int) ((long) y * (b.getHeight() - 1) / 7));
        return b.getWidth() + "x" + b.getHeight() + ":" + hash;
    }

    private static String scheme(String uri) {
        if (uri == null || uri.isEmpty()) return "absent";
        String scheme = Uri.parse(uri).getScheme();
        if ("content".equals(scheme) || "https".equals(scheme) || "http".equals(scheme)
                || "android.resource".equals(scheme) || "file".equals(scheme)) return scheme;
        return "other";
    }
}
