package io.karoomedia.bleprobe;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import io.karoomedia.protocol.PairingStore;
import java.util.concurrent.atomic.AtomicBoolean;

/** Same-process live-view demand. All mutable counters are main-thread only. */
final class MusicDemand {
    private static final String TAG="KarooMusicDisplay", PREF="auto_connect";
    private static final Handler h=new Handler(Looper.getMainLooper());
    private static int views;
    private static boolean manual;
    private static Context app;
    private static final Runnable idle=()->{
        if(views==0&&!manual&&app!=null){
            Log.i(TAG,"No live music fields; stopping after grace period");
            app.stopService(new Intent(app,MusicDisplayService.class));
        }
    };
    private MusicDemand(){}
    static boolean enabled(Context c){return c.getSharedPreferences("music_display",Context.MODE_PRIVATE).getBoolean(PREF,true);}
    private static void set(Context c,boolean on){c.getSharedPreferences("music_display",Context.MODE_PRIVATE).edit().putBoolean(PREF,on).apply();}
    static void enable(Context c){app=c.getApplicationContext();set(c,true);if(views>0)ensure();}
    static void disable(Context c){
        app=c.getApplicationContext();set(c,false);manual=false;h.removeCallbacks(idle);
        app.stopService(new Intent(app,MusicDisplayService.class));
        Log.i(TAG,"Automatic ride-field connection disabled");
    }
    static void manualStart(Context c){app=c.getApplicationContext();manual=true;h.removeCallbacks(idle);ensure();}
    static void endManual(){
        manual=false;
        if(views==0){h.removeCallbacks(idle);h.postDelayed(idle,30000);}
    }
    private static void ensure(){
        if(app==null||MusicDisplayService.running)return;
        if(!PairingStore.exists(app)){DisplayState.current=DisplayState.empty("Pair phone first");return;}
        if(app.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED
                ||Settings.Secure.getInt(app.getContentResolver(),Settings.Secure.LOCATION_MODE,0)==0){
            DisplayState.current=DisplayState.empty("Location permission required");return;
        }
        try{
            Log.i(TAG,"Starting connection; live fields="+views+" manual="+manual);
            app.startForegroundService(new Intent(app,MusicDisplayService.class).setAction(MusicDisplayService.START));
        }catch(RuntimeException e){
            Log.w(TAG,"Automatic connection start failed: "+e.getClass().getSimpleName());
            DisplayState.current=DisplayState.empty("Open music display settings");
        }
    }
    static final class ViewHandle{
        private final Context context;
        private final AtomicBoolean closed=new AtomicBoolean();
        private boolean counted;
        ViewHandle(Context c){context=c.getApplicationContext();}
        void open(){
            h.post(()->{
                if(closed.get()||counted)return;
                app=context;counted=true;views++;h.removeCallbacks(idle);
                Log.i(TAG,"Live music fields="+views);
                if(enabled(app))ensure();
            });
        }
        void close(){
            if(!closed.compareAndSet(false,true))return;
            h.post(()->{
                if(!counted)return;
                counted=false;views--;
                Log.i(TAG,"Live music fields="+views);
                if(views==0&&!manual){h.removeCallbacks(idle);h.postDelayed(idle,30000);}
            });
        }
    }
}
