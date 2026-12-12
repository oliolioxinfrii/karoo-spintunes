package io.karoomedia.bleprobe;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.Collections;
import java.util.List;

public final class ScanProbeActivity extends Activity {
    private static final String TAG = "KarooBleProbe";
    private static final ParcelUuid TARGET =
            ParcelUuid.fromString("9b751b01-64e3-4ef4-9ce1-3ba88c65e721");
    private static final int LOCATION_REQUEST = 1;
    private static final long DURATION_MS = 60000;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private BluetoothLease lease;
    private BluetoothLeScanner scanner;
    private ScanCallback callback;
    private TextView output;
    private Button start;
    private int total, matches, intervalTotal, intervalMatches;
    private long scanStarted;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        start = new Button(this);
        start.setText("Start 60-second scan");
        start.setOnClickListener(v -> requestScan());
        layout.addView(start);
        Button stop = new Button(this);
        stop.setText("Stop");
        stop.setOnClickListener(v -> finishScan("Stopped by user"));
        layout.addView(stop);
        output = new TextView(this);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(output);
        layout.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(layout);
        lease = new BluetoothLease(this, "scan-probe", this::report);
        report("Target UUID: " + TARGET);
        report("Scan unfiltered; only target UUID matches are identified.");
    }

    private void report(String text) {
        Log.i(TAG, "SCAN: " + text);
        output.append(text + "\n");
    }

    private void requestScan() {
        if (checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION},
                    LOCATION_REQUEST);
            return;
        }
        int location = Settings.Secure.getInt(getContentResolver(),
                Settings.Secure.LOCATION_MODE, Settings.Secure.LOCATION_MODE_OFF);
        report("Location permission granted; location mode=" + location);
        if (location == Settings.Secure.LOCATION_MODE_OFF) {
            report("FAIL: Location services OFF; enable them before testing reception.");
            return;
        }
        start.setEnabled(false);
        total = matches = intervalTotal = intervalMatches = 0;
        lease.acquire(this::beginScan, () -> finishScan("Bluetooth resource failure"));
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions,
            int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == LOCATION_REQUEST) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED)
                report("Location permission granted. Press Start again.");
            else report("FAIL: Location permission denied; scan not attempted.");
        }
    }

    private void beginScan() {
        try {
            BluetoothManager manager = getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            scanner = adapter == null ? null : adapter.getBluetoothLeScanner();
            if (scanner == null) {
                finishScan("FAIL: scanner unavailable");
                return;
            }
            callback = new ScanCallback() {
                @Override public void onScanResult(int type, ScanResult result) {
                    runOnUiThread(() -> {
                        if (callback == this) record(result);
                    });
                }
                @Override public void onBatchScanResults(List<ScanResult> results) {
                    runOnUiThread(() -> {
                        if (callback == this)
                            for (ScanResult result : results) record(result);
                    });
                }
                @Override public void onScanFailed(int code) {
                    runOnUiThread(() -> {
                        if (callback == this) finishScan("FAIL: onScanFailed code=" + code);
                    });
                }
            };
            ScanSettings settings = new ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .setReportDelay(0)
                    .setLegacy(true)
                    .build();
            scanStarted = SystemClock.elapsedRealtime();
            scanner.startScan(Collections.emptyList(), settings, callback);
            report("Scan requested: legacy, low latency, unfiltered, 60 seconds");
            handler.postDelayed(tick, 5000);
            handler.postDelayed(() -> finishScan("Scan window complete"), DURATION_MS);
        } catch (RuntimeException e) {
            finishScan("FAIL: startScan: " + e);
        }
    }

    private void record(ScanResult result) {
        total++;
        intervalTotal++;
        ScanRecord record = result.getScanRecord();
        List<ParcelUuid> uuids = record == null ? null : record.getServiceUuids();
        if (uuids != null && uuids.contains(TARGET)) {
            matches++;
            intervalMatches++;
            if (matches == 1)
                report("PASS: target UUID received, RSSI=" + result.getRssi() + " dBm");
        }
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (callback == null) return;
            report("t=" + ((SystemClock.elapsedRealtime() - scanStarted) / 1000)
                    + "s interval: total=" + intervalTotal + " target=" + intervalMatches
                    + "; cumulative: total=" + total + " target=" + matches);
            intervalTotal = intervalMatches = 0;
            handler.postDelayed(this, 5000);
        }
    };

    private void finishScan(String reason) {
        handler.removeCallbacksAndMessages(null);
        ScanCallback old = callback;
        callback = null;
        if (scanner != null && old != null) {
            try { scanner.stopScan(old); }
            catch (RuntimeException e) { report("FAIL: stopScan: " + e); }
        }
        scanner = null;
        report(reason + "; total=" + total + " target=" + matches);
        if (lease != null) lease.release();
        start.setEnabled(true);
    }

    @Override protected void onStop() {
        if (!start.isEnabled()) finishScan("Activity stopped");
        super.onStop();
    }
}
