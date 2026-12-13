package io.karoomedia.bleprobe;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.widget.RemoteViews;
import io.hammerhead.karooext.extension.DataTypeImpl;
import io.hammerhead.karooext.extension.KarooExtension;
import io.hammerhead.karooext.internal.ViewEmitter;
import io.hammerhead.karooext.models.ShowCustomStreamState;
import io.hammerhead.karooext.models.UpdateGraphicConfig;
import io.hammerhead.karooext.models.ViewConfig;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import kotlin.Unit;

public final class FieldProbeExtension extends KarooExtension {
    private static final String ID="karoo-display-probe",TAG="KarooFieldProbe";
    private final List<DataTypeImpl> types=Collections.singletonList(new Field());
    public FieldProbeExtension(){super(ID,"0.17");}
    @Override public List<DataTypeImpl> getTypes(){return types;}
    private static final class Field extends DataTypeImpl {
        Field(){super(ID,"music");}
        @Override public void startView(Context context,ViewConfig config,ViewEmitter emitter){
            int cols=config.getGridSize().getFirst(),rows=config.getGridSize().getSecond();
            int width=config.getViewSize().getFirst(),height=config.getViewSize().getSecond();
            Log.i(TAG,"grid="+cols+"x"+rows+" px="+width+"x"+height+" preview="+config.getPreview()+" boundaries="+config.getBoundariesEnabled());
            if(width<=0||height<=0){Log.w(TAG,"Invalid field size");return;}
            MusicFieldRenderer.Kind kind=MusicFieldRenderer.kind(cols,rows);
            Handler h=new Handler(Looper.getMainLooper());AtomicBoolean cancelled=new AtomicBoolean();
            DisplayState sample=DisplayState.preview();
            // Only live views contribute demand, not profile-editor previews.
            MusicDemand.ViewHandle demand=config.getPreview()?null:new MusicDemand.ViewHandle(context);
            Runnable draw=new Runnable(){
                DisplayState last;boolean lastDark,lastStale;long lastTick=Long.MIN_VALUE;
                @Override public void run(){
                    if(cancelled.get())return;
                    try{
                        DisplayState state=config.getPreview()?sample:DisplayState.current;
                        boolean dark=context.getSharedPreferences("music_display",Context.MODE_PRIVATE).getBoolean("dark",false),stale=state.stale();
                        long tick=state.progressTick(kind);
                        if(state!=last||dark!=lastDark||stale!=lastStale||tick!=lastTick){
                            RemoteViews view=new RemoteViews(context.getPackageName(),R.layout.music_field);
                            view.setImageViewBitmap(R.id.music_field_image,MusicFieldRenderer.render(width,height,kind,state,dark));
                            emitter.updateView(view);last=state;lastDark=dark;lastStale=stale;lastTick=tick;
                        }
                        if(!cancelled.get())h.postDelayed(this,1100);
                    }catch(RuntimeException e){Log.e(TAG,"Field rendering failed",e);if(demand!=null)demand.close();}
                }
            };
            emitter.setCancellable(()->{cancelled.set(true);h.removeCallbacks(draw);if(demand!=null)demand.close();Log.i(TAG,"Field stopped");return Unit.INSTANCE;});
            h.post(()->{
                if(cancelled.get())return;
                try{emitter.onNext(new UpdateGraphicConfig(false,null));emitter.onNext(new ShowCustomStreamState("",null));if(demand!=null)demand.open();draw.run();}
                catch(RuntimeException e){Log.e(TAG,"Field initialization failed",e);if(demand!=null)demand.close();}
            });
        }
    }
}
