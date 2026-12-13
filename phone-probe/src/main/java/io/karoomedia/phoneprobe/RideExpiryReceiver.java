package io.karoomedia.phoneprobe;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
public final class RideExpiryReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context,Intent intent){PhoneBridgeService.alarmFired();}
}
