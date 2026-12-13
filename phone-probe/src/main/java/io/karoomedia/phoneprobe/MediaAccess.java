package io.karoomedia.phoneprobe;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.AudioManager;
import android.app.KeyguardManager;
import android.os.Build;
import android.os.PowerManager;
import android.util.Log;
import android.view.KeyEvent;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.SystemClock;
import io.karoomedia.protocol.MediaChannel;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;

final class MediaAccess {
    private static final String YOUTUBE_MUSIC = "com.google.android.apps.youtube.music";
    enum Dispatch {
        TRANSPORT("Transport controls (baseline)"),
        SESSION_BUTTON("Session media buttons"),
        SYSTEM_KEY("System media keys");

        private final String label;
        Dispatch(String label) { this.label = label; }
        @Override public String toString() { return label; }
    }

    private MediaAccess() {}

    static ComponentName component(Context context) {
        return new ComponentName(context, MediaListener.class);
    }

    private static MediaController select(Context context) {
        MediaController selected = null;
        MediaSessionManager manager = context.getSystemService(MediaSessionManager.class);
        for (MediaController c : manager.getActiveSessions(component(context))) {
            if (!YOUTUBE_MUSIC.equals(c.getPackageName())) continue;
            if (selected == null) selected = c;
            PlaybackState s = c.getPlaybackState();
            if (s != null && s.getState() == PlaybackState.STATE_PLAYING) return c;
        }
        return selected;
    }

    static byte[] execute(Context context, int command, Dispatch method) throws Exception {
        MediaController controller = null;
        String result = "snapshot";
        try {
            controller = select(context);
        } catch (SecurityException e) { result = "Media access denied"; }
        PlaybackState state = controller == null ? null : controller.getPlaybackState();
        int mask = mask(state);
        if (command != MediaChannel.REFRESH) {
            int required = command == MediaChannel.PLAY ? 1 : command == MediaChannel.PAUSE ? 2
                    : command == MediaChannel.PREVIOUS ? 4 : 8;
            if (controller == null || (mask & required) == 0) result = "Command unavailable";
            else {
                try {
                    result = dispatch(context, controller, command, method);
                } catch (RuntimeException e) {
                    result = "Dispatch failed: " + e.getClass().getSimpleName();
                }
            }
            Log.i("KarooPhoneProbe", "Media dispatch: method=" + method.name()
                    + " command=" + command
                    + " locked=" + context.getSystemService(KeyguardManager.class).isDeviceLocked()
                    + " interactive=" + context.getSystemService(PowerManager.class).isInteractive()
                    + " result=" + result);
        }
        MediaMetadata metadata = controller == null ? null : controller.getMetadata();
        state = controller == null ? null : controller.getPlaybackState();
        long duration = metadata != null && metadata.containsKey(MediaMetadata.METADATA_KEY_DURATION)
                ? metadata.getLong(MediaMetadata.METADATA_KEY_DURATION) : -1;
        long position = state == null ? -1 : state.getPosition();
        if (position >= 0 && state.getState() == PlaybackState.STATE_PLAYING && state.getLastPositionUpdateTime() > 0)
            position += (long) (Math.max(0, SystemClock.elapsedRealtime() - state.getLastPositionUpdateTime())
                    * state.getPlaybackSpeed());
        if (position >= 0 && duration >= 0) position = Math.min(position, duration);
        JSONObject snapshot = new JSONObject();
        snapshot.put("title", field(metadata, MediaMetadata.METADATA_KEY_TITLE));
        snapshot.put("artist", field(metadata, MediaMetadata.METADATA_KEY_ARTIST));
        snapshot.put("album", field(metadata, MediaMetadata.METADATA_KEY_ALBUM));
        snapshot.put("state", controller == null ? "No YouTube Music session" : stateName(state));
        snapshot.put("position", position);
        snapshot.put("duration", duration);
        snapshot.put("actions", mask(state));
        snapshot.put("result", result);
        return snapshot.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static String dispatch(Context context, MediaController controller, int command,
            Dispatch method) {
        if (method == Dispatch.TRANSPORT) {
            MediaController.TransportControls controls = controller.getTransportControls();
            switch (command) {
                case MediaChannel.PLAY: controls.play(); break;
                case MediaChannel.PAUSE: controls.pause(); break;
                case MediaChannel.PREVIOUS: controls.skipToPrevious(); break;
                case MediaChannel.NEXT: controls.skipToNext(); break;
                default: throw new IllegalArgumentException("command");
            }
            return "Command dispatched; awaiting player state";
        }

        int code;
        switch (command) {
            case MediaChannel.PLAY: code = KeyEvent.KEYCODE_MEDIA_PLAY; break;
            case MediaChannel.PAUSE: code = KeyEvent.KEYCODE_MEDIA_PAUSE; break;
            case MediaChannel.PREVIOUS: code = KeyEvent.KEYCODE_MEDIA_PREVIOUS; break;
            case MediaChannel.NEXT: code = KeyEvent.KEYCODE_MEDIA_NEXT; break;
            default: throw new IllegalArgumentException("command");
        }
        long now = SystemClock.uptimeMillis();
        KeyEvent down = new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0);
        KeyEvent up = new KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0);
        if (method == Dispatch.SESSION_BUTTON) {
            boolean downAccepted = controller.dispatchMediaButtonEvent(down);
            boolean upAccepted = controller.dispatchMediaButtonEvent(up);
            return "Session buttons: down=" + downAccepted + " up=" + upAccepted;
        }
        if (method == Dispatch.SYSTEM_KEY) {
            // Global dispatch has no atomic target selection. Limit the experiment
            // to the currently selected YouTube Music session; never fall back.
            if (Build.VERSION.SDK_INT < 33) return "System keys require Android 13+ for target check";
            MediaSessionManager manager = context.getSystemService(MediaSessionManager.class);
            if (!YOUTUBE_MUSIC.equals(manager.getMediaKeyEventSessionPackageName())
                    || !controller.getSessionToken().equals(manager.getMediaKeyEventSession()))
                return "System keys blocked: YouTube Music not selected by Android";
            AudioManager audio = context.getSystemService(AudioManager.class);
            audio.dispatchMediaKeyEvent(down);
            audio.dispatchMediaKeyEvent(up);
            return "System keys submitted; awaiting player state";
        }
        throw new IllegalArgumentException("dispatch method");
    }

    private static String field(MediaMetadata metadata, String key) {
        String text = metadata == null ? null : metadata.getString(key);
        if (text == null) return "";
        int count = text.codePointCount(0, text.length());
        return count > 128 ? text.substring(0, text.offsetByCodePoints(0, 128)) : text;
    }

    private static int mask(PlaybackState state) {
        if (state == null) return 0;
        long a = state.getActions();
        int result = 0;
        if ((a & PlaybackState.ACTION_PLAY) != 0) result |= 1;
        if ((a & PlaybackState.ACTION_PAUSE) != 0) result |= 2;
        if ((a & PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0) result |= 4;
        if ((a & PlaybackState.ACTION_SKIP_TO_NEXT) != 0) result |= 8;
        return result;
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
