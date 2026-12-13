package io.karoomedia.phoneprobe;

import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.SystemClock;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Watch active Android media sessions; coalesce callbacks and ignore routine position ticks. */
final class MediaWatch {
    private final Context context;
    private final Handler h;
    private final Runnable notify;
    private final MediaSessionManager manager;
    private final Map<MediaSession.Token,Watch> controllers=new HashMap<>();
    private boolean running, scheduled;
    private long lastSignal;
    private final Runnable emit=this::emitChange;
    private void emitChange(){
        scheduled=false;
        if(running){lastSignal=SystemClock.elapsedRealtime();notify.run();}
    }
    private final MediaSessionManager.OnActiveSessionsChangedListener sessions=list->{
        if(!running)return;
        reconcile(list);dirty();
    };
    MediaWatch(Context c,Handler h,Runnable notify){
        context=c;this.h=h;this.notify=notify;
        manager=c.getSystemService(MediaSessionManager.class);
    }
    void start(){
        running=true;
        manager.addOnActiveSessionsChangedListener(sessions,MediaAccess.component(context),h);
        reconcile(manager.getActiveSessions(MediaAccess.component(context)));
    }
    private void dirty(){
        if(!running||scheduled)return;
        scheduled=true;
        h.postDelayed(emit,Math.max(250,1000-(SystemClock.elapsedRealtime()-lastSignal)));
    }
    private void reconcile(List<MediaController> list){
        Set<MediaSession.Token> keep=new HashSet<>();
        if(list!=null)for(MediaController c:list){
            MediaSession.Token token=c.getSessionToken();keep.add(token);
            if(!controllers.containsKey(token)){
                Watch w=new Watch(c);controllers.put(token,w);c.registerCallback(w,h);
            }
        }
        java.util.Iterator<Map.Entry<MediaSession.Token,Watch>> it=controllers.entrySet().iterator();
        while(it.hasNext()){
            Map.Entry<MediaSession.Token,Watch> entry=it.next();
            if(!keep.contains(entry.getKey())){entry.getValue().controller.unregisterCallback(entry.getValue());it.remove();}
        }
    }
    private final class Watch extends MediaController.Callback {
        final MediaController controller;
        PlaybackState previous;
        Watch(MediaController c){controller=c;previous=c.getPlaybackState();}
        @Override public void onMetadataChanged(MediaMetadata m){dirty();}
        @Override public void onSessionDestroyed(){dirty();}
        @Override public void onPlaybackStateChanged(PlaybackState s){
            PlaybackState old=previous;previous=s;
            if(old==null||s==null||old.getState()!=s.getState()||old.getPlaybackSpeed()!=s.getPlaybackSpeed()
                    ||old.getActiveQueueItemId()!=s.getActiveQueueItemId()){dirty();return;}
            long expected=position(old),actual=position(s);
            if(expected<0||actual<0){if(expected!=actual)dirty();}
            else if(Math.abs((double)actual-expected)>1200)dirty();
        }
    }
    private static long position(PlaybackState s){
        long p=s.getPosition();
        if(p>=0&&s.getState()==PlaybackState.STATE_PLAYING&&s.getLastPositionUpdateTime()>0)
            p+=(long)(Math.max(0,SystemClock.elapsedRealtime()-s.getLastPositionUpdateTime())*s.getPlaybackSpeed());
        return p;
    }
    void close(){
        running=false;h.removeCallbacks(emit);scheduled=false;
        try{manager.removeOnActiveSessionsChangedListener(sessions);}catch(RuntimeException ignored){}
        for(Watch w:controllers.values())try{w.controller.unregisterCallback(w);}catch(RuntimeException ignored){}
        controllers.clear();
    }
}
