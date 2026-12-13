package io.karoomedia.phoneprobe;

import android.Manifest;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.content.pm.PackageManager;
import io.karoomedia.protocol.PairingStore;

/** Only preferences persist. Neither boot nor reopening the app starts a ride session. */
final class PhoneAvailability {
    static final int[] TIMEOUTS={5,10,15,30}, LIMITS={6,12,24};
    private static final Handler MAIN=new Handler(Looper.getMainLooper());
    private static boolean pending,stopping;
    private static int sequence;
    private static String error="";
    private PhoneAvailability(){}
    static boolean busy(){return pending||stopping||PhoneBridgeService.running;}
    static boolean starting(){return pending;}
    static boolean stopping(){return stopping;}
    static String error(){return error;}
    static boolean acceptStart(Intent i){
        if(!pending||i.getIntExtra("ride_request",0)!=sequence)return false;
        pending=false;error="";return true;
    }
    static void serviceEnded(Context c){
        pending=false;stopping=false;
        RideTileService.refresh(c);
    }
    private static SharedPreferences prefs(Context c){return c.getSharedPreferences("ride_settings",Context.MODE_PRIVATE);}
    static int timeoutMinutes(Context c){int n=prefs(c).getInt("timeout",10);for(int v:TIMEOUTS)if(n==v)return n;return 10;}
    static int limitHours(Context c){int n=prefs(c).getInt("limit",12);for(int v:LIMITS)if(n==v)return n;return 12;}
    static void setTimeout(Context c,int n){prefs(c).edit().putInt("timeout",n).apply();}
    static void setLimit(Context c,int n){prefs(c).edit().putInt("limit",n).apply();}
    static String prerequisite(Context c){
        if(!PairingStore.exists(c))return "Pair with Karoo first";
        if(c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED
                ||c.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE)!=PackageManager.PERMISSION_GRANTED)
            return "Grant Nearby devices permission";
        if(!c.getSystemService(NotificationManager.class).isNotificationListenerAccessGranted(MediaAccess.component(c)))
            return "Grant media access";
        return null;
    }
    static boolean start(Context c){
        if(busy())return true;
        String missing=prerequisite(c);
        if(missing!=null){error=missing;return false;}
        Context app=c.getApplicationContext();
        final int request=++sequence;pending=true;error="";
        try{
            c.startForegroundService(new Intent(c,PhoneBridgeService.class)
                    .setAction(PhoneBridgeService.START).putExtra(PhoneBridgeService.MUSIC,true)
                    .putExtra("ride_request",request));
            MAIN.postDelayed(()->{
                if(pending&&sequence==request){
                    pending=false;error="Service did not start. Open Karoo Music and try again.";
                    app.stopService(new Intent(app,PhoneBridgeService.class));
                    RideTileService.refresh(app);
                }
            },8000);
            RideTileService.refresh(c);
            return true;
        }catch(RuntimeException e){
            pending=false;error="Ride start rejected ("+e.getClass().getSimpleName()+"). Open the app to start.";
            android.util.Log.w("KarooPhoneProbe",error);RideTileService.refresh(c);return false;
        }
    }
    static void stopForPairing(Context c){
        // Cancel pending starts, then synchronously release the authenticated transport.
        stop(c);PhoneBridgeService.stopNowForPairing();
    }
    static void stop(Context c){
        ++sequence;pending=false;error="";
        stopping=PhoneBridgeService.running;
        if(!c.stopService(new Intent(c,PhoneBridgeService.class)))stopping=false;
        RideTileService.refresh(c);
    }
}
