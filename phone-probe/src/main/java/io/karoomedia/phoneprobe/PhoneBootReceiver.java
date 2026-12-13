package io.karoomedia.phoneprobe;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Normal credential-encrypted storage is available after user unlock. */
public final class PhoneBootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c,Intent i){
        String action=i.getAction();
        if(Intent.ACTION_BOOT_COMPLETED.equals(action)||Intent.ACTION_MY_PACKAGE_REPLACED.equals(action))
            PhoneAvailability.startIfEnabled(c);
    }
}
