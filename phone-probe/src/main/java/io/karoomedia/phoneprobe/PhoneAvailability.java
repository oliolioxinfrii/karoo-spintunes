package io.karoomedia.phoneprobe;

import android.Manifest;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.util.Log;
import io.karoomedia.protocol.PairingStore;

/** Explicit availability opt-in, independent of the saved pairing. */
final class PhoneAvailability {
    private static final String PREF="phone_availability", ENABLED="enabled";
    private PhoneAvailability(){}
    static boolean enabled(Context c){
        return c.getSharedPreferences(PREF,Context.MODE_PRIVATE).getBoolean(ENABLED,false);
    }
    static void setEnabled(Context c,boolean enabled){
        if(!c.getSharedPreferences(PREF,Context.MODE_PRIVATE).edit().putBoolean(ENABLED,enabled).commit())
            Log.w("KarooPhoneProbe","Could not persist automatic availability setting");
    }
    static void startIfEnabled(Context c){
        if(!enabled(c)||!PairingStore.exists(c)||PhoneBridgeService.running)return;
        if(c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)!=PackageManager.PERMISSION_GRANTED
                ||c.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE)!=PackageManager.PERMISSION_GRANTED
                ||!c.getSystemService(NotificationManager.class).isNotificationListenerAccessGranted(MediaAccess.component(c))){
            Log.w("KarooPhoneProbe","Automatic availability waiting for required permissions");return;
        }
        try{
            c.startForegroundService(new Intent(c,PhoneBridgeService.class)
                    .setAction(PhoneBridgeService.START).putExtra(PhoneBridgeService.MUSIC,true));
            Log.i("KarooPhoneProbe","Automatic availability start requested");
        }catch(RuntimeException e){
            Log.w("KarooPhoneProbe","Automatic availability start rejected: "+e.getClass().getSimpleName());
        }
    }
}
