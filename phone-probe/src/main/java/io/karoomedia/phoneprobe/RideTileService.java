package io.karoomedia.phoneprobe;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** A user action starts/stops a bounded session; never an autonomous wake trigger. */
public final class RideTileService extends TileService {
    static void refresh(Context c){
        try{requestListeningState(c,new ComponentName(c,RideTileService.class));}
        catch(RuntimeException ignored){}
    }
    @Override public void onStartListening(){super.onStartListening();update();}
    private void update(){
        Tile t=getQsTile();if(t==null)return;
        t.setLabel("Karoo Music");
        t.setState(PhoneBridgeService.running?Tile.STATE_ACTIVE:Tile.STATE_INACTIVE);
        t.setSubtitle(PhoneBridgeService.running?(PhoneBridgeService.connected?"Connected":"Waiting for Karoo"):"Off");
        t.updateTile();
    }
    @Override public void onClick(){
        super.onClick();
        if(PhoneBridgeService.running){PhoneAvailability.stop(this);return;}
        if(isLocked()){unlockAndRun(this::startRide);return;}
        startRide();
    }
    private void startRide(){
        if(PhoneAvailability.start(this))return;
        Intent i=new Intent(this,PhoneProbeActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if(Build.VERSION.SDK_INT>=34){
            startActivityAndCollapse(PendingIntent.getActivity(this,42,i,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE));
        }else startActivityAndCollapse(i);
    }
}
