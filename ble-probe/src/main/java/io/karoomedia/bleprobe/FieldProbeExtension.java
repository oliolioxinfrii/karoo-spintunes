package io.karoomedia.bleprobe;

import android.content.Context;
import android.content.res.Configuration;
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
import kotlin.Unit;

public final class FieldProbeExtension extends KarooExtension {
    private static final String ID = "karoo-display-probe";
    private static final String TAG = "KarooFieldProbe";
    private final List<DataTypeImpl> types = Collections.singletonList(new Field());

    public FieldProbeExtension() { super(ID, "0.11"); }

    @Override public List<DataTypeImpl> getTypes() { return types; }

    private static final class Field extends DataTypeImpl {
        Field() { super(ID, "field-size"); }

        @Override public void startView(Context context, ViewConfig config, ViewEmitter emitter) {
            int cols = config.getGridSize().getFirst();
            int rows = config.getGridSize().getSecond();
            int width = config.getViewSize().getFirst();
            int height = config.getViewSize().getSecond();
            int night = context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            Log.i(TAG, "grid=" + cols + "x" + rows + " px=" + width + "x" + height
                    + " textSp=" + config.getTextSize() + " density=" + context.getResources().getDisplayMetrics().density
                    + " preview=" + config.getPreview() + " boundaries=" + config.getBoundariesEnabled()
                    + " alignment=" + config.getAlignment() + " contextNightMode=" + night + " header=false");
            emitter.setCancellable(() -> { Log.i(TAG, "Field stopped grid=" + cols + "x" + rows); return Unit.INSTANCE; });
            emitter.onNext(new UpdateGraphicConfig(false, null));
            emitter.onNext(new ShowCustomStreamState("", null));
            RemoteViews view = new RemoteViews(context.getPackageName(), R.layout.field_probe);
            view.setTextViewText(R.id.field_probe_text, width + " x " + height + " px\n" + cols + " x " + rows + " grid");
            emitter.updateView(view);
        }
    }
}
