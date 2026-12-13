package io.karoomedia.bleprobe;

import android.content.Context;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import io.hammerhead.karooext.KarooSystemService;
import io.hammerhead.karooext.models.RequestBluetooth;
import io.hammerhead.karooext.models.ReleaseBluetooth;
import java.util.function.Consumer;
import kotlin.Unit;

/** Holds one Karoo Bluetooth resource while a foreground diagnostic is running. */
final class BluetoothLease {
    private final Context activity;
    private final String id;
    private final Consumer<String> report;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private KarooSystemService system;
    private boolean requested;
    private boolean ready;
    private int generation;

    BluetoothLease(Context activity, String id, Consumer<String> report) {
        this.activity = activity;
        this.id = id;
        this.report = report;
    }

    void acquire(Runnable onReady, Runnable onFailure) {
        release();
        final int attempt = generation;
        final long deadline = SystemClock.elapsedRealtime() + 20000;
        KarooSystemService client = new KarooSystemService(activity);
        system = client;
        report.accept("Binding KarooSystemService for " + id);
        try {
            client.connect(connected -> {
                handler.post(() -> {
                    if (attempt != generation || system != client) return;
                    report.accept("KarooSystem connected=" + connected);
                    if (!connected && requested) {
                        fail("KarooSystem disconnected", onFailure);
                    } else if (connected && !requested) {
                        try {
                            requested = client.dispatch(new RequestBluetooth(id));
                            report.accept("RequestBluetooth dispatched=" + requested);
                            if (!requested) fail("RequestBluetooth rejected", onFailure);
                        } catch (RuntimeException e) {
                            fail("RequestBluetooth: " + e, onFailure);
                        }
                    }
                });
                return Unit.INSTANCE;
            });
        } catch (RuntimeException e) {
            fail("KarooSystem bind: " + e, onFailure);
            return;
        }
        handler.post(new Runnable() {
            @Override public void run() {
                if (attempt != generation || system != client) return;
                BluetoothManager manager = activity.getSystemService(BluetoothManager.class);
                BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
                if (requested && adapter != null && adapter.isEnabled()) {
                    if (!ready) {
                        ready = true;
                        report.accept("PASS: Bluetooth ON after resource request");
                        onReady.run();
                    }
                } else if (ready) {
                    fail("Bluetooth switched OFF while resource held", onFailure);
                    return;
                } else if (SystemClock.elapsedRealtime() >= deadline) {
                    fail("Timeout: connected=" + client.getConnected() + ", requested=" + requested
                            + ", adapterState=" + (adapter == null ? "missing" : adapter.getState()), onFailure);
                    return;
                }
                if (attempt == generation) handler.postDelayed(this, 500);
            }
        });
    }

    private void fail(String message, Runnable onFailure) {
        report.accept("FAIL: " + message);
        release();
        onFailure.run();
    }

    void release() {
        generation++;
        handler.removeCallbacksAndMessages(null);
        KarooSystemService old = system;
        system = null;
        boolean held = requested;
        requested = false;
        ready = false;
        if (old == null) return;
        try {
            if (held) report.accept("ReleaseBluetooth dispatched=" + old.dispatch(new ReleaseBluetooth(id)));
        } catch (RuntimeException e) {
            report.accept("ReleaseBluetooth failed: " + e);
        } finally {
            try { old.disconnect(); }
            catch (RuntimeException e) { report.accept("KarooSystem disconnect failed: " + e); }
        }
    }
}
