package io.karoomedia.bleprobe;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.net.Uri;
import java.util.UUID;
import android.widget.RemoteViews;
import io.hammerhead.karooext.extension.DataTypeImpl;
import io.hammerhead.karooext.extension.KarooExtension;
import io.hammerhead.karooext.internal.ViewEmitter;
import io.hammerhead.karooext.models.ShowCustomStreamState;
import io.hammerhead.karooext.models.UpdateGraphicConfig;
import io.hammerhead.karooext.models.ViewConfig;
import io.karoomedia.protocol.ArtworkWire;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import kotlin.Unit;

public final class FieldProbeExtension extends KarooExtension {
    private static final String ID="karoo-display-probe",TAG="KarooFieldProbe";
    private final List<DataTypeImpl> types=Collections.singletonList(new Field());
    public FieldProbeExtension(){super(ID,"0.21");}
    @Override public List<DataTypeImpl> getTypes(){return types;}
    private static final class Field extends DataTypeImpl {
        Field(){super(ID,"music");}
        @Override public void startView(Context context,ViewConfig config,ViewEmitter emitter){
            int cols=config.getGridSize().getFirst(),rows=config.getGridSize().getSecond();
            int width=config.getViewSize().getFirst(),height=config.getViewSize().getSecond();
            Log.i(TAG,"grid="+cols+"x"+rows+" px="+width+"x"+height+" preview="+config.getPreview());
            if(width<=0||height<=0)return;
            MusicFieldRenderer.Kind kind=MusicFieldRenderer.kind(cols,rows);
            Handler h=new Handler(Looper.getMainLooper());
            AtomicBoolean cancelled=new AtomicBoolean();
            DisplayState sample=DisplayState.preview();
            boolean preview=config.getPreview();
            SharedPreferences prefs=context.getSharedPreferences("music_display",Context.MODE_PRIVATE);
            // Explicit, immutable, non-exported broadcast targets. No action in editor previews.
            PendingIntent start=preview?null:PendingIntent.getBroadcast(context,71,
                    new Intent(context,MusicFieldAction.class).setAction(MusicFieldAction.CONNECT),
                    PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
            String fieldId=UUID.randomUUID().toString();
            class Draw implements Runnable {
                long lastDraw=-1000,lastTick=Long.MIN_VALUE;
                DisplayState last;boolean lastDark,lastStale,lastBusy;
                PendingIntent activeTap;
                int tapSession=-1;
                void clearTap(){if(activeTap!=null){activeTap.cancel();activeTap=null;}tapSession=-1;}
                PendingIntent activeAction(){
                    int session=MusicDemand.generation();
                    if(activeTap==null||tapSession!=session){
                        clearTap();tapSession=session;
                        Intent action=new Intent(context,MusicFieldAction.class)
                                .setAction(MusicFieldAction.ACTIVE_TAP)
                                .setData(Uri.parse("karoo-music://field/"+fieldId+"/"+session))
                                .putExtra("field",fieldId).putExtra("session",session);
                        activeTap=PendingIntent.getBroadcast(context,72,action,
                                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
                    }
                    return activeTap;
                }
                void request(){
                    if(cancelled.get())return;
                    h.removeCallbacks(this);
                    h.postDelayed(this,Math.max(0,1000-(SystemClock.uptimeMillis()-lastDraw)));
                }
                @Override public void run(){
                    if(cancelled.get())return;
                    try{
                        DisplayState state=preview?sample:DisplayState.current;
                        boolean dark=prefs.getBoolean("dark",false),stale=state.stale(),busy=!preview&&MusicDemand.busy();
                        long tick=state.progressTick(kind);
                        if(state!=last||dark!=lastDark||stale!=lastStale||busy!=lastBusy||tick!=lastTick){
                            RemoteViews view=new RemoteViews(context.getPackageName(),R.layout.music_field);
                            view.setImageViewBitmap(R.id.music_field_image,MusicFieldRenderer.render(width,height,kind,state,dark));
                            if(!preview){
                                if(!busy)clearTap();
                                view.setOnClickPendingIntent(R.id.music_field_image,busy?activeAction():start);
                                view.setContentDescription(R.id.music_field_image,busy?"Music display. Double tap to disconnect":"Connect phone");
                            }
                            emitter.updateView(view);last=state;lastDark=dark;lastStale=stale;lastBusy=busy;lastTick=tick;
                            lastDraw=SystemClock.uptimeMillis();
                        }
                        if(!preview&&!cancelled.get()){
                            // Only moving progress needs a periodic refresh; a paused snapshot
                            // needs one stale transition. Dormant fields schedule neither.
                            if(tick>=0)h.postDelayed(this,1100);
                            else if(state.received>0&&!stale)h.postDelayed(this,
                                    Math.max(1000,ArtworkWire.STALE_MS+1-(SystemClock.elapsedRealtime()-state.received)));
                        }
                    }catch(RuntimeException e){Log.e(TAG,"Field rendering failed",e);cancelled.set(true);h.post(cleanup);}
                }
                Runnable cleanup=()->{};
            }
            Draw draw=new Draw();
            Runnable listener=draw::request;
            SharedPreferences.OnSharedPreferenceChangeListener theme=(p,key)->{if("dark".equals(key))draw.request();};
            Runnable cleanup=()->{h.removeCallbacks(draw);draw.clearTap();DisplayState.unobserve(listener);prefs.unregisterOnSharedPreferenceChangeListener(theme);};
            draw.cleanup=cleanup;
            emitter.setCancellable(()->{cancelled.set(true);h.post(cleanup);Log.i(TAG,"Field stopped");return Unit.INSTANCE;});
            h.post(()->{
                if(cancelled.get())return;
                try{
                    emitter.onNext(new UpdateGraphicConfig(false,null));emitter.onNext(new ShowCustomStreamState("",null));
                    if(!preview)DisplayState.observe(listener);
                    prefs.registerOnSharedPreferenceChangeListener(theme);draw.run();
                }catch(RuntimeException e){Log.e(TAG,"Field initialization failed",e);cancelled.set(true);cleanup.run();}
            });
        }
    }
}
