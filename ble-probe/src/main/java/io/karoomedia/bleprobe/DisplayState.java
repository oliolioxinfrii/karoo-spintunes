package io.karoomedia.bleprobe;

import android.graphics.Bitmap;
import android.os.SystemClock;
import io.karoomedia.protocol.ArtworkWire;
import org.json.JSONObject;

/** Immutable received state; local monotonic-clock interpolation between snapshots. */
final class DisplayState {
    static volatile DisplayState current = empty("Tap to connect");
    // Publication and observation are main-thread only; no idle polling.
    private static final java.util.Set<Runnable> observers=new java.util.HashSet<>();
    static void observe(Runnable listener){observers.add(listener);}
    static void unobserve(Runnable listener){observers.remove(listener);}
    static void publish(DisplayState state){
        current=state;
        for(Runnable listener:new java.util.ArrayList<>(observers))listener.run();
    }
    final String title, artist, album, state, artId, artStatus;
    final long position, duration, received;
    final double speed;
    final Bitmap art;
    private DisplayState(String title,String artist,String album,String state,long position,long duration,
                         double speed,String artId,String artStatus,Bitmap art,long received){
        this.title=title;this.artist=artist;this.album=album;this.state=state;
        this.position=position;this.duration=duration;this.speed=speed;
        this.artId=artId;this.artStatus=artStatus;this.art=art;this.received=received;
    }
    static DisplayState empty(String message){
        return new DisplayState(message,"","","",-1,-1,0,"","absent",null,0);
    }
    static DisplayState parse(JSONObject j,Bitmap art)throws Exception{
        String state=j.getString("state"),title=j.getString("title");
        if("No music playing".equals(state)){
            return new DisplayState("No music playing","","",state,-1,-1,0,"","absent",null,SystemClock.elapsedRealtime());
        }
        if(title.isEmpty())title="Unknown track";
        double speed=j.getDouble("speed");
        if(!Double.isFinite(speed)||Math.abs(speed)>16)throw new IllegalArgumentException("playback speed");
        return new DisplayState(title,j.getString("artist"),j.getString("album"),state,
                j.getLong("position"),j.getLong("duration"),speed,j.getString("artId"),j.getString("artStatus"),
                art,SystemClock.elapsedRealtime());
    }
    DisplayState withArt(Bitmap b){
        return new DisplayState(title,artist,album,state,position,duration,speed,artId,artStatus,b,received);
    }
    boolean idle(){return received>0&&"No music playing".equals(state);}
    String friendlyStatus(){
        if(stale())return "Reconnecting to phone";
        if(idle())return "No music playing";
        if(received>0)return "Connected";
        if(title.contains("Pair")||title.contains("pairing"))return "Pair phone in Karoo Music";
        if(title.contains("Location")||title.contains("permission"))return "Check connection permissions";
        if(title.startsWith("FAIL:"))return "Check Karoo Music settings";
        if(title.equals("Tap to connect"))return title;
        if(title.contains("Connecting")||title.contains("unavailable"))return "Searching for phone";
        return "Tap to connect";
    }
    boolean stale(){return !"preview".equals(artStatus)&&received>0&&SystemClock.elapsedRealtime()-received>ArtworkWire.STALE_MS;}
    boolean moving(){return "Playing".equals(state)&&!"preview".equals(artStatus)&&!stale()&&speed!=0&&position>=0;}
    long elapsed(){
        if(position<0)return -1;
        long p=position;
        if(moving())p+=(long)(Math.max(0,SystemClock.elapsedRealtime()-received)*speed);
        return Math.max(0,duration>=0?Math.min(p,duration):p);
    }
    long progressTick(MusicFieldRenderer.Kind kind){
        if(kind==MusicFieldRenderer.Kind.SQUARE||kind==MusicFieldRenderer.Kind.COMPACT||duration<=0||!moving())return -1;
        return elapsed()/1000;
    }
    static DisplayState preview(){
        return new DisplayState("Heavy Drops","Adam Ben Ezra","Pin Drop","Playing",104000,249000,0,
                "","preview",null,SystemClock.elapsedRealtime());
    }
}
