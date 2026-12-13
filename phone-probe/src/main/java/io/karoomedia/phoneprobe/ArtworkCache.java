package io.karoomedia.phoneprobe;

import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.os.SystemClock;
import android.util.Log;
import io.karoomedia.protocol.ArtworkWire;
import java.io.ByteArrayOutputStream;
import org.json.JSONObject;

/** One in-memory encoded image for the current snapshot; no network/URI access. */
final class ArtworkCache {
    private Bitmap previous;
    private byte[] bytes;
    private String id = "", status = "absent";
    void update(MediaMetadata metadata) {
        Bitmap source = null;
        try {
            if (metadata != null) {
                for (String key : new String[]{MediaMetadata.METADATA_KEY_ALBUM_ART,
                        MediaMetadata.METADATA_KEY_ART, MediaMetadata.METADATA_KEY_DISPLAY_ICON}) {
                    source = metadata.getBitmap(key);
                    if (source != null) break;
                }
            }
            if (source == null) { clear(); return; }
            if (source.getConfig() == Bitmap.Config.HARDWARE)
                source = source.copy(Bitmap.Config.ARGB_8888, false);
            if (source == null) throw new IllegalStateException("bitmap copy");
            // Exact pixel equality, not sampled hash equality. Keep only a bounded image.
            Bitmap canonical = scale(source, ArtworkWire.MAX_DIMENSION);
            if (canonical.getConfig() != Bitmap.Config.ARGB_8888)
                canonical = canonical.copy(Bitmap.Config.ARGB_8888, false);
            if (canonical == null) throw new IllegalStateException("bitmap conversion");
            if (previous != null && canonical.sameAs(previous)) return;
            clear();
            long start = SystemClock.elapsedRealtime();
            for (int dimension : new int[]{480, 360, 240, 160}) {
                Bitmap scaled = scale(canonical, dimension);
                for (int quality : new int[]{78, 60, 42}) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    if (!scaled.compress(Bitmap.CompressFormat.JPEG, quality, out))
                        throw new IllegalStateException("JPEG encoding");
                    if (out.size() <= ArtworkWire.MAX_IMAGE) {
                        bytes = out.toByteArray();
                        id = ArtworkWire.id(bytes);
                        status = "ready";
                        previous = canonical.copy(Bitmap.Config.ARGB_8888, false);
                        Log.i("KarooArtworkProbe", "Encoded JPEG " + scaled.getWidth() + "x" + scaled.getHeight()
                                + " bytes=" + bytes.length + " quality=" + quality
                                + " ms=" + (SystemClock.elapsedRealtime() - start));
                        return;
                    }
                }
            }
            status = "encode_failed";
            previous = canonical.copy(Bitmap.Config.ARGB_8888, false);
            Log.w("KarooArtworkProbe", "Artwork exceeded bounded JPEG budget");
        } catch (Exception e) {
            clear();
            status = "encode_failed";
            Log.w("KarooArtworkProbe", "Artwork encode failed: " + e.getClass().getSimpleName());
        }
    }
    private static Bitmap scale(Bitmap b, int max) {
        int edge = Math.max(b.getWidth(), b.getHeight());
        if (edge <= max) return b;
        return Bitmap.createScaledBitmap(b, Math.max(1, Math.round((float)b.getWidth()*max/edge)),
                Math.max(1, Math.round((float)b.getHeight()*max/edge)), true);
    }
    void describe(JSONObject snapshot) throws org.json.JSONException {
        snapshot.put("artId", id);
        snapshot.put("artBytes", bytes == null ? 0 : bytes.length);
        snapshot.put("artStatus", status);
    }
    byte[] block(int index) {
        if (bytes == null) throw new IllegalStateException("artwork absent");
        return ArtworkWire.block(bytes, index);
    }
    void clear() { previous = null; bytes = null; id = ""; status = "absent"; }
}
