package io.karoomedia.phoneprobe;

import android.Manifest;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import io.karoomedia.protocol.PairingStore;

/** Only preferences persist. Neither boot nor reopening the app starts a ride session. */
final class PhoneAvailability {
    static final int[] TIMEOUTS={5,10,15,30}, LIMITS={6,12,24};
    private PhoneAvailability(){}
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
        if(PhoneBridgeService.running)return true;
        if(prerequisite(c)!=null)return false;
        try{
            c.startForegroundService(new Intent(c,PhoneBridgeService.class)
                    .setAction(PhoneBridgeService.START).putExtra(PhoneBridgeService.MUSIC,true));
            return true;
        }catch(RuntimeException e){android.util.Log.w("KarooPhoneProbe","Ride start rejected: "+e.getClass().getSimpleName());return false;}
    }
    static void stop(Context c){c.stopService(new Intent(c,PhoneBridgeService.class));}
}
