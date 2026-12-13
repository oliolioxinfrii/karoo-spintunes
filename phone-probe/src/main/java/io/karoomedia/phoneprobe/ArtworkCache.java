package io.karoomedia.phoneprobe;

import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.os.SystemClock;
import android.util.Log;
import io.karoomedia.protocol.ArtworkWire;
import java.io.ByteArrayOutputStream;
import org.json.JSONObject;

/** Current cover and thumbnail held only in RAM. No network/URI access. */
final class ArtworkCache {
    private Bitmap previous;
    private byte[] bytes, thumbnail;
    private String id = "", previewId = "", status = "absent";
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
            Bitmap canonical = scale(source, ArtworkWire.MAX_DIMENSION);
            if (canonical.getConfig() != Bitmap.Config.ARGB_8888)
                canonical = canonical.copy(Bitmap.Config.ARGB_8888, false);
            if (canonical == null) throw new IllegalStateException("bitmap conversion");
            if (previous != null && canonical.sameAs(previous)) return;
            clear();
            previous = canonical.copy(Bitmap.Config.ARGB_8888, false);
            long start = SystemClock.elapsedRealtime();
            int qualityUsed = 0;
            // Prefer the previous 32 KiB budget, but do not reduce dimensions.
            for (int quality : new int[]{78, 60, 42}) {
                byte[] candidate = jpeg(canonical, quality);
                if (candidate.length <= ArtworkWire.TARGET_IMAGE) {
                    bytes = candidate; qualityUsed = quality; break;
                }
                if (quality == 42 && candidate.length <= ArtworkWire.MAX_IMAGE) {
                    bytes = candidate; qualityUsed = quality; break;
                }
            }
            if (bytes == null) {
                for (int quality : new int[]{30, 20, 10}) {
                    byte[] candidate = jpeg(canonical, quality);
                    if (candidate.length <= ArtworkWire.MAX_IMAGE) {
                        bytes = candidate; qualityUsed = quality; break;
                    }
                }
            }
            if (bytes == null) {
                status = "encode_failed";
                Log.w("KarooArtworkProbe", "Artwork exceeded JPEG budget at original target dimensions");
                return;
            }
            id = ArtworkWire.id(bytes);
            status = "ready";
            Bitmap small = scale(canonical, ArtworkWire.PREVIEW_DIMENSION);
            for (int q : new int[]{70, 50, 30, 10}) {
                byte[] candidate = jpeg(small, q);
                if (candidate.length <= ArtworkWire.PREVIEW_MAX) {
                    // No extra transfer when full image is already equally small.
                    if (candidate.length < bytes.length && small != canonical) {
                        thumbnail = candidate;
                        previewId = ArtworkWire.id(thumbnail);
                    }
                    break;
                }
            }
            Log.i("KarooArtworkProbe", "Encoded JPEG " + canonical.getWidth() + "x" + canonical.getHeight()
                    + " bytes=" + bytes.length + " quality=" + qualityUsed + " previewBytes="
                    + (thumbnail == null ? 0 : thumbnail.length) + " ms=" + (SystemClock.elapsedRealtime() - start));
        } catch (Exception e) {
            clear();
            status = "encode_failed";
            Log.w("KarooArtworkProbe", "Artwork encode failed: " + e.getClass().getSimpleName());
        }
    }
    private static byte[] jpeg(Bitmap b,int quality) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!b.compress(Bitmap.CompressFormat.JPEG, quality, out))
            throw new IllegalStateException("JPEG encoding");
        return out.toByteArray();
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
        snapshot.put("previewId", previewId);
        snapshot.put("previewBytes", thumbnail == null ? 0 : thumbnail.length);
    }
    byte[] preview() {
        if (thumbnail == null) throw new IllegalStateException("preview absent");
        return thumbnail;
    }
    byte[] block(int index) {
        if (bytes == null) throw new IllegalStateException("artwork absent");
        return ArtworkWire.block(bytes, index);
    }
    void clear() { previous = null; bytes = thumbnail = null; id = previewId = ""; status = "absent"; }
}
