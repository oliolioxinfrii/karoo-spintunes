package io.karoomedia.phoneprobe;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;

final class MediaAccess {
    private MediaAccess() {}

    static ComponentName component(Context context) {
        return new ComponentName(context, MediaListener.class);
    }

    private static MediaController select(Context context) {
        MediaController selected = null;
        MediaSessionManager manager = context.getSystemService(MediaSessionManager.class);
        for (MediaController c : manager.getActiveSessions(component(context))) {
            PlaybackState s = c.getPlaybackState();
            if (s == null) continue;
            if (s.getState() == PlaybackState.STATE_PLAYING) return c;
            if (selected == null && c.getMetadata() != null &&
                    (s.getState() == PlaybackState.STATE_PAUSED || s.getState() == PlaybackState.STATE_BUFFERING))
                selected = c;
        }
        return selected;
    }

    static byte[] execute(Context context, ArtworkProbe artwork, ArtworkCache cache) throws Exception {
        MediaController controller = null;
        String result = "snapshot";
        try {
            controller = select(context);
        } catch (SecurityException e) { result = "Media access denied"; }
        MediaMetadata metadata = controller == null ? null : controller.getMetadata();
        artwork.inspect(context, metadata);
        cache.update(metadata);
        PlaybackState state = controller == null ? null : controller.getPlaybackState();
        long duration = metadata != null && metadata.containsKey(MediaMetadata.METADATA_KEY_DURATION)
                ? metadata.getLong(MediaMetadata.METADATA_KEY_DURATION) : -1;
        long position = state == null ? -1 : state.getPosition();
        if (position >= 0 && state.getState() == PlaybackState.STATE_PLAYING && state.getLastPositionUpdateTime() > 0)
            position += (long) (Math.max(0, SystemClock.elapsedRealtime() - state.getLastPositionUpdateTime())
                    * state.getPlaybackSpeed());
        if (position >= 0 && duration >= 0) position = Math.min(position, duration);
        double speed=state==null?0:state.getPlaybackSpeed();
        if(!Double.isFinite(speed)||Math.abs(speed)>16)speed=0;
        JSONObject snapshot = new JSONObject();
        snapshot.put("title", field(metadata, MediaMetadata.METADATA_KEY_TITLE));
        snapshot.put("artist", field(metadata, MediaMetadata.METADATA_KEY_ARTIST));
        snapshot.put("album", field(metadata, MediaMetadata.METADATA_KEY_ALBUM));
        snapshot.put("state", controller == null ? "No music playing" : stateName(state));
        snapshot.put("position", position);
        snapshot.put("duration", duration);
        snapshot.put("speed", speed);
        snapshot.put("actions", 0); // Retain the existing wire schema; never advertise controls.
        snapshot.put("result", result);
        cache.describe(snapshot);
        return snapshot.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String field(MediaMetadata metadata, String key) {
        String text = metadata == null ? null : metadata.getString(key);
        if (text == null) return "";
        int count = text.codePointCount(0, text.length());
        return count > 128 ? text.substring(0, text.offsetByCodePoints(0, 128)) : text;
    }

    private static String stateName(PlaybackState state) {
        if (state == null) return "Unknown";
        switch (state.getState()) {
            case PlaybackState.STATE_PLAYING: return "Playing";
            case PlaybackState.STATE_PAUSED: return "Paused";
            case PlaybackState.STATE_BUFFERING: return "Buffering";
            case PlaybackState.STATE_STOPPED: return "Stopped";
            default: return "State " + state.getState();
        }
    }
}
