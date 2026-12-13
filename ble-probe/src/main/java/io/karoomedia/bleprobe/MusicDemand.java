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

/** Explicit, process-local ride activation. A live field or preview never starts BLE. */
final class MusicDemand {
    private static final Handler main=new Handler(Looper.getMainLooper());
    private static boolean requested;
    private static int sequence;
    private MusicDemand(){}
    static boolean busy(){return requested||MusicDisplayService.running;}
    static int generation(){return sequence;}
    static String prerequisite(Context c){
        if(!PairingStore.exists(c))return "Pair phone first";
        if(c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED
                ||Settings.Secure.getInt(c.getContentResolver(),Settings.Secure.LOCATION_MODE,0)==0)
            return "Location permission/services required";
        return null;
    }
    static boolean start(Context c){
        if(busy())return true;
        String missing=prerequisite(c);
        if(missing!=null){DisplayState.publish(DisplayState.empty(missing));return false;}
        Context app=c.getApplicationContext();
        requested=true;final int request=++sequence;
        DisplayState.publish(DisplayState.empty("Connecting to phone"));
        try{
            app.startForegroundService(new Intent(app,MusicDisplayService.class)
                    .setAction(MusicDisplayService.START).putExtra("request",request));
            main.postDelayed(()->{
                if(requested&&sequence==request&&!MusicDisplayService.running){
                    stop(app);DisplayState.publish(DisplayState.empty("FAIL: connection service did not start"));
                }
            },8000);
            return true;
        }catch(RuntimeException e){
            requested=false;Log.w("KarooMusicDisplay","Connection start rejected",e);
            DisplayState.publish(DisplayState.empty("FAIL: connection start rejected"));return false;
        }
    }
    static boolean accept(Intent i){return requested&&i.getIntExtra("request",0)==sequence;}
    static void ended(){requested=false;}
    static void stop(Context c){
        requested=false;++sequence;
        // Release the active transport synchronously, before deleting a saved key.
        MusicDisplayService.stopNow();
        c.stopService(new Intent(c,MusicDisplayService.class));
        DisplayState.publish(DisplayState.empty("Tap to connect"));
    }
}
