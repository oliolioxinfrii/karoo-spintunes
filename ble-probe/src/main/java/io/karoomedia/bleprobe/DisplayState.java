package io.karoomedia.bleprobe;

import android.graphics.Bitmap;
import android.os.SystemClock;
import org.json.JSONObject;

/** Immutable published snapshots shared by the foreground service and views. */
final class DisplayState {
    static volatile DisplayState current = empty("Phone disconnected");
    final String title, artist, album, state, artId, artStatus;
    final long position, duration, received;
    final Bitmap art;
    private DisplayState(String title, String artist, String album, String state,
            long position, long duration, String artId, String artStatus, Bitmap art, long received) {
        this.title=title; this.artist=artist; this.album=album; this.state=state;
        this.position=position; this.duration=duration; this.artId=artId; this.artStatus=artStatus;
        this.art=art; this.received=received;
    }
    static DisplayState empty(String message) {
        return new DisplayState(message,"","","",-1,-1,"","absent",null,0);
    }
    static DisplayState parse(JSONObject j, Bitmap art) throws Exception {
        String state=j.getString("state"), title=j.getString("title");
        if (title.isEmpty()) title="No YouTube Music track";
        return new DisplayState(title,j.getString("artist"),j.getString("album"),state,
                j.getLong("position"),j.getLong("duration"),j.getString("artId"),j.getString("artStatus"),
                art,SystemClock.elapsedRealtime());
    }
    DisplayState withArt(Bitmap b) {
        return new DisplayState(title,artist,album,state,position,duration,artId,artStatus,b,received);
    }
    boolean stale() { return !"preview".equals(artStatus) && received>0 && SystemClock.elapsedRealtime()-received>20000; }
    long elapsed() {
        if (position<0) return -1;
        long p=position;
        if ("Playing".equals(state) && !"preview".equals(artStatus) && !stale()) p+=Math.max(0,SystemClock.elapsedRealtime()-received);
        return duration>=0?Math.min(p,duration):p;
    }
    static DisplayState preview() {
        return new DisplayState("Heavy Drops","Adam Ben Ezra","Pin Drop","Playing",104000,249000,
                "","preview",null,SystemClock.elapsedRealtime());
    }
}
