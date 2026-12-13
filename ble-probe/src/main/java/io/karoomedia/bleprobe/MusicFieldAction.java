package io.karoomedia.bleprobe;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.util.Log;
import io.karoomedia.protocol.DoubleTap;

/** Single tap to start; two taps on the same active field to stop. */
public final class MusicFieldAction extends BroadcastReceiver {
    static final String CONNECT="io.karoomedia.bleprobe.CONNECT_FIELD";
    static final String ACTIVE_TAP="io.karoomedia.bleprobe.ACTIVE_FIELD_TAP";
    private static final DoubleTap taps=new DoubleTap(500);
    @Override public void onReceive(Context c,Intent i){
        if(ACTIVE_TAP.equals(i.getAction())){
            int session=i.getIntExtra("session",-1);
            String field=i.getStringExtra("field");
            if(!MusicDemand.busy()||session!=MusicDemand.generation()||field==null)return;
            boolean twice=taps.tap(field,session,SystemClock.elapsedRealtime());
            Log.i("KarooFieldProbe",twice?"Field double tap: disconnect":"Active field single tap");
            if(twice)MusicDemand.stop(c);
        }else if(CONNECT.equals(i.getAction())){
            if(MusicDemand.busy())return;
            Log.i("KarooFieldProbe","Field connect tapped");
            if(!MusicDemand.start(c))c.startActivity(new Intent(c,MusicDisplayActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }
}
