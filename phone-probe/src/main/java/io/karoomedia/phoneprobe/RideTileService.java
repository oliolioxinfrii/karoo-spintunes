package io.karoomedia.phoneprobe;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

/** Actual service state, not a separate persisted tile toggle. */
public final class RideTileService extends TileService {
    private static RideTileService listening;
    static void refresh(Context c){
        // In non-active mode SystemUI binds on opening Quick Settings, so every
        // visit gets a fresh state even after process death. Update live when bound.
        if(listening!=null)listening.update();
    }
    @Override public void onStartListening(){super.onStartListening();listening=this;update();}
    @Override public void onStopListening(){if(listening==this)listening=null;super.onStopListening();}
    @Override public void onDestroy(){if(listening==this)listening=null;super.onDestroy();}
    @Override public void onTileAdded(){super.onTileAdded();update();}
    private void update(){
        Tile t=getQsTile();if(t==null)return;
        boolean active=PhoneBridgeService.running&&PhoneBridgeService.connected&&!PhoneAvailability.stopping();
        boolean busy=PhoneAvailability.busy();
        String subtitle=PhoneAvailability.stopping()?"Stopping…":active?"Connected":busy?"Searching…":"Off";
        int icon=active?R.drawable.ic_tile_connected:busy?R.drawable.ic_tile_search:R.drawable.ic_tile_off;
        t.setLabel("Karoo Music");t.setSubtitle(subtitle);
        // Android only offers active, inactive and non-clickable unavailable.
        // Keep searching clickable and visually distinguish it by icon and label.
        t.setState(active?Tile.STATE_ACTIVE:Tile.STATE_INACTIVE);
        t.setIcon(Icon.createWithResource(this,icon));
        t.setContentDescription("Karoo Music, "+subtitle);
        t.updateTile();
    }
    @Override public void onClick(){
        super.onClick();
        if(PhoneAvailability.busy()){PhoneAvailability.stop(this);update();return;}
        if(isLocked()){unlockAndRun(this::startRide);return;}
        startRide();
    }
    private void startRide(){
        if(PhoneAvailability.busy()){update();return;}
        if(PhoneAvailability.start(this)){update();return;}
        // Some Android builds restrict direct foreground-service startup from tiles.
        // Retry from a visible, non-exported activity only when setup is complete.
        Class<?> target=PhoneAvailability.prerequisite(this)==null
                ?RideStartActivity.class:PhoneProbeActivity.class;
        Intent i=new Intent(this,target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if(Build.VERSION.SDK_INT>=34){
            startActivityAndCollapse(PendingIntent.getActivity(this,42,i,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE));
        }else startActivityAndCollapse(i);
    }
}
