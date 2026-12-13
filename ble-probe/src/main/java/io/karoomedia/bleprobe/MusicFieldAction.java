package io.karoomedia.bleprobe;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Explicit actions prevent repeated taps from toggling back on. */
public final class MusicFieldAction extends BroadcastReceiver {
    static final String CONNECT="io.karoomedia.bleprobe.CONNECT_FIELD";
    static final String DISCONNECT="io.karoomedia.bleprobe.DISCONNECT_FIELD";
    @Override public void onReceive(Context c,Intent i){
        if(DISCONNECT.equals(i.getAction())){
            Log.i("KarooFieldProbe","Field disconnect tapped");MusicDemand.stop(c);
        }else if(CONNECT.equals(i.getAction())){
            Log.i("KarooFieldProbe","Field connect tapped");
            if(!MusicDemand.start(c))c.startActivity(new Intent(c,MusicDisplayActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }
}
