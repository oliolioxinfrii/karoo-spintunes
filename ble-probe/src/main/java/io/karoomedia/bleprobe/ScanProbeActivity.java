package io.karoomedia.bleprobe;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothProfile;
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
import io.karoomedia.protocol.ProbeKey;
import io.karoomedia.protocol.MediaChannel;
import java.security.GeneralSecurityException;
import org.json.JSONObject;
import java.io.IOException;
import io.karoomedia.protocol.ProbeAuth;
import java.security.MessageDigest;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.nio.charset.StandardCharsets;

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
    private Button start, connect;
    private boolean companion, music;
    private MediaChannel channel;
    private BluetoothGattCharacteristic mediaData;
    private MediaChannel.FrameReader frame;
    private TextView nowPlaying;
    private Button play, pause, previous, next, refresh;
    private int lastActions;
    private long readyUntil;
    private final Runnable poll = () -> sendMedia(MediaChannel.REFRESH);
    private ParcelUuid scanTarget;
    private byte[] key, phoneNonce, karooNonce;
    private BluetoothGattCharacteristic auth;
    private BluetoothDevice target;
    private boolean ambiguous;
    private BluetoothGatt gatt;
    private String stage;
    private static final UUID GMCS = UUID.fromString("00001849-0000-1000-8000-00805f9b34fb");
    private static final UUID TRACK_TITLE = UUID.fromString("00002b97-0000-1000-8000-00805f9b34fb");
    private int total, matches, intervalTotal, intervalMatches;
    private long scanStarted;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        music = getIntent().getBooleanExtra("music", false);
        companion = music || getIntent().getBooleanExtra("companion", false);
        scanTarget = companion ? new ParcelUuid(ProbeAuth.SERVICE) : TARGET;
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        start = new Button(this);
        start.setText(music ? "Connect music remote" : companion ? "Start ADB-provisioned test" : "Start 60-second scan");
        start.setOnClickListener(v -> requestScan());
        layout.addView(start);
        connect = new Button(this);
        connect.setText(companion ? "Connect and authenticate" : "Connect and read media title");
        connect.setEnabled(false);
        connect.setOnClickListener(v -> connectTarget());
        if (!companion) layout.addView(connect);
        Button stop = new Button(this);
        stop.setText("Stop");
        stop.setOnClickListener(v -> finishScan("Stopped by user"));
        layout.addView(stop);
        if (music) {
            nowPlaying = new TextView(this);
            nowPlaying.setTextSize(18);
            nowPlaying.setText("Not connected");
            layout.addView(nowPlaying);
            LinearLayout controls = new LinearLayout(this);
            previous = mediaButton(controls, "Prev", MediaChannel.PREVIOUS);
            play = mediaButton(controls, "Play", MediaChannel.PLAY);
            pause = mediaButton(controls, "Pause", MediaChannel.PAUSE);
            next = mediaButton(controls, "Next", MediaChannel.NEXT);
            layout.addView(controls);
            refresh = new Button(this);
            refresh.setText("Refresh");
            refresh.setEnabled(false);
            refresh.setOnClickListener(v -> sendMedia(MediaChannel.REFRESH));
            layout.addView(refresh);
        }
        output = new TextView(this);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(output);
        layout.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(layout);
        lease = new BluetoothLease(this, "scan-probe", this::report);
        report("Target UUID: " + scanTarget);
        report("Scan unfiltered; only target UUID matches are identified.");
        if (companion) report("Provision a fresh key on both devices via WSL before starting.");
    }

    private Button mediaButton(LinearLayout row, String label, int command) {
        Button button = new Button(this);
        button.setText(label);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(0, 0, 0, 0);
        button.setEnabled(false);
        button.setOnClickListener(v -> sendMedia(command));
        row.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
        return button;
    }

    private void setMediaButtons(boolean enabled) {
        if (!music) return;
        refresh.setEnabled(enabled);
        play.setEnabled(enabled && (lastActions & 1) != 0);
        pause.setEnabled(enabled && (lastActions & 2) != 0);
        previous.setEnabled(enabled && (lastActions & 4) != 0);
        next.setEnabled(enabled && (lastActions & 8) != 0);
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
        if (companion) {
            try { key = ProbeKey.consume(this); }
            catch (IOException | IllegalArgumentException | SecurityException e) {
                report("FAIL: " + e.getMessage() + "; provision a fresh key via WSL");
                return;
            }
            report("PASS: ADB-provisioned key loaded");
        }
        start.setEnabled(false);
        total = matches = intervalTotal = intervalMatches = 0;
        target = null;
        ambiguous = false;
        connect.setEnabled(false);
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
        if (uuids != null && uuids.contains(scanTarget)) {
            matches++;
            intervalMatches++;
            if (matches == 1)
                report("PASS: target UUID received, RSSI=" + result.getRssi()
                        + " dBm; connectable=" + result.isConnectable());
            if (result.isConnectable()) {
                BluetoothDevice device = result.getDevice();
                if (target == null) {
                    target = device;
                    if (companion) {
                        report("Connectable target detected; attempting authentication immediately.");
                        connectTarget();
                        return;
                    }
                    report("Connectable target detected. Press Connect to test GATT.");
                } else if (!target.equals(device) && !ambiguous) {
                    ambiguous = true;
                    report("FAIL: multiple target identities; connection disabled.");
                }
                connect.setEnabled(!ambiguous);
            }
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

    private boolean stopScanning() {
        handler.removeCallbacksAndMessages(null);
        ScanCallback old = callback;
        callback = null;
        BluetoothLeScanner oldScanner = scanner;
        scanner = null;
        connect.setEnabled(false);
        if (oldScanner != null && old != null) {
            try { oldScanner.stopScan(old); }
            catch (RuntimeException e) {
                report("FAIL: stopScan: " + e);
                return false;
            }
        }
        return true;
    }

    private void connectTarget() {
        if (callback == null || target == null || ambiguous) return;
        BluetoothDevice device = target;
        if (!stopScanning()) {
            finishScan("Connection not attempted: scan stop failed");
            return;
        }
        report("Scan stopped for connection; total=" + total + " target=" + matches);
        report("Connecting to observed device; bond state=" + device.getBondState());
        stage = "connect";
        try {
            gatt = device.connectGatt(this, false, gattCallback, BluetoothDevice.TRANSPORT_LE);
            if (gatt == null) {
                finishScan("FAIL: connectGatt returned null");
                return;
            }
            armTimeout(30000);
        } catch (RuntimeException e) {
            finishScan("FAIL: connectGatt: " + e);
        }
    }

    private void armTimeout(long millis) {
        handler.removeCallbacksAndMessages(null);
        handler.postDelayed(() -> finishScan("FAIL: " + stage + " timed out"), millis);
    }

    private final BluetoothGattCallback gattCallback = new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt current, int status, int state) {
            runOnUiThread(() -> {
                if (current != gatt) return;
                report("GATT connection status=" + status + " state=" + state);
                if (status != BluetoothGatt.GATT_SUCCESS || state == BluetoothProfile.STATE_DISCONNECTED) {
                    finishScan("FAIL: GATT connection ended during " + stage);
                } else if (state == BluetoothProfile.STATE_CONNECTED && "connect".equals(stage)) {
                    report("PASS: BLE GATT connection established");
                    stage = "discover";
                    try {
                        if (current.discoverServices()) armTimeout(20000);
                        else finishScan("FAIL: service discovery rejected");
                    } catch (RuntimeException e) {
                        finishScan("FAIL: discoverServices: " + e);
                    }
                }
            });
        }

        @Override public void onServicesDiscovered(BluetoothGatt current, int status) {
            runOnUiThread(() -> {
                if (current != gatt || !"discover".equals(stage)) return;
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    finishScan("FAIL: service discovery status=" + status);
                    return;
                }
                report("PASS: GATT service discovery; count=" + current.getServices().size());
                for (BluetoothGattService service : current.getServices())
                    report("Service " + service.getUuid());
                if (companion) {
                    BluetoothGattService service = current.getService(ProbeAuth.SERVICE);
                    auth = service == null ? null : service.getCharacteristic(ProbeAuth.AUTH);
                    if (auth == null) {
                        finishScan("FAIL: companion authentication characteristic absent");
                        return;
                    }
                    if (music) {
                        mediaData = service.getCharacteristic(MediaChannel.DATA);
                        if (mediaData == null) { finishScan("FAIL: phone music mode unavailable"); return; }
                    }
                    stage = "phone nonce";
                    readAuth(current);
                    return;
                }
                BluetoothGattService media = current.getService(GMCS);
                if (media == null) {
                    finishScan("GMCS absent; GATT transport verified");
                    return;
                }
                report("PASS: GMCS 0x1849 discovered");
                BluetoothGattCharacteristic title = media.getCharacteristic(TRACK_TITLE);
                if (title == null || (title.getProperties() & BluetoothGattCharacteristic.PROPERTY_READ) == 0) {
                    finishScan("Track Title absent or not readable");
                    return;
                }
                stage = "title read";
                report("Reading Track Title; check phone for authorization prompt");
                try {
                    if (current.readCharacteristic(title)) armTimeout(45000);
                    else finishScan("FAIL: Track Title read rejected");
                } catch (RuntimeException e) {
                    finishScan("FAIL: readCharacteristic: " + e);
                }
            });
        }

        @Override public void onCharacteristicRead(BluetoothGatt current,
                BluetoothGattCharacteristic characteristic, int status) {
            byte[] raw = characteristic.getValue();
            final byte[] value = raw == null ? new byte[0] : raw.clone();
            runOnUiThread(() -> {
                if (current != gatt) return;
                if (companion) {
                    if (ProbeAuth.AUTH.equals(characteristic.getUuid())) handleAuthRead(current, status, value);
                    else if (music && MediaChannel.DATA.equals(characteristic.getUuid())) handleMediaRead(current, status, value);
                    return;
                }
                if (!"title read".equals(stage)
                        || !TRACK_TITLE.equals(characteristic.getUuid())) return;
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    report("PASS: Track Title read; value="
                            + (value.length == 0 ? "(empty)" : new String(value, StandardCharsets.UTF_8)));
                    finishScan("Read complete");
                } else finishScan("FAIL: Track Title read status=" + status);
            });
        }
        @Override public void onCharacteristicWrite(BluetoothGatt current,
                BluetoothGattCharacteristic characteristic, int status) {
            runOnUiThread(() -> {
                if (!companion || current != gatt) return;
                if (music && MediaChannel.DATA.equals(characteristic.getUuid()) && "media write".equals(stage)) {
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        finishScan("FAIL: encrypted command write status=" + status);
                    } else {
                        stage = "media read";
                        frame = new MediaChannel.FrameReader();
                        readMedia(current);
                    }
                    return;
                }
                if (!ProbeAuth.AUTH.equals(characteristic.getUuid())) return;
                if (status != BluetoothGatt.GATT_SUCCESS) {
                    finishScan("FAIL: " + stage + " status=" + status);
                    return;
                }
                if ("Karoo nonce".equals(stage)) {
                    stage = "phone proof";
                    readAuth(current);
                } else if ("Karoo proof".equals(stage)) {
                    report("PASS: phone accepted Karoo proof");
                    if (!music) { finishScan("PASS: mutual key-possession test complete"); return; }
                    try {
                        channel = new MediaChannel(key, phoneNonce, karooNonce, false);
                        java.util.Arrays.fill(key, (byte) 0);
                        key = phoneNonce = karooNonce = null;
                        report("PASS: encrypted music session initialized");
                        readyUntil = SystemClock.elapsedRealtime() + 240000;
                        stage = "media ready";
                        sendMedia(MediaChannel.REFRESH);
                    } catch (GeneralSecurityException e) {
                        finishScan("FAIL: session key derivation");
                    }
                }
            });
        }
    };

    private void readAuth(BluetoothGatt current) {
        try {
            if (current.readCharacteristic(auth)) armTimeout(15000);
            else finishScan("FAIL: " + stage + " read rejected");
        } catch (RuntimeException e) { finishScan("FAIL: read: " + e); }
    }

    private void writeAuth(BluetoothGatt current, byte[] value) {
        try {
            auth.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            if (auth.setValue(value) && current.writeCharacteristic(auth)) armTimeout(15000);
            else finishScan("FAIL: " + stage + " write rejected");
        } catch (RuntimeException e) { finishScan("FAIL: write: " + e); }
    }

    private void handleAuthRead(BluetoothGatt current, int status, byte[] value) {
        if (status != BluetoothGatt.GATT_SUCCESS || value.length != ProbeAuth.SIZE) {
            finishScan("FAIL: " + stage + " status=" + status + " length=" + value.length);
            return;
        }
        if ("phone nonce".equals(stage)) {
            phoneNonce = value;
            karooNonce = ProbeAuth.random();
            stage = "Karoo nonce";
            writeAuth(current, karooNonce);
        } else if ("phone proof".equals(stage)) {
            if (!MessageDigest.isEqual(value, ProbeAuth.proof(key, phoneNonce, karooNonce, true))) {
                finishScan("FAIL: phone proof mismatch");
                return;
            }
            report("PASS: phone proved possession of test key");
            stage = "Karoo proof";
            writeAuth(current, ProbeAuth.proof(key, phoneNonce, karooNonce, false));
        }
    }

    private void sendMedia(int command) {
        if (!"media ready".equals(stage) || channel == null || gatt == null) return;
        if (SystemClock.elapsedRealtime() >= readyUntil) {
            finishScan("Four-minute music session complete");
            return;
        }
        handler.removeCallbacks(poll);
        setMediaButtons(false);
        try {
            byte[] sealed = channel.seal(new byte[]{(byte) command});
            mediaData.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            stage = "media write";
            if (mediaData.setValue(sealed) && gatt.writeCharacteristic(mediaData)) armTimeout(15000);
            else finishScan("FAIL: encrypted command write rejected");
        } catch (GeneralSecurityException | RuntimeException e) {
            finishScan("FAIL: encrypted command preparation");
        }
    }

    private void readMedia(BluetoothGatt current) {
        try {
            if (current.readCharacteristic(mediaData)) armTimeout(15000);
            else finishScan("FAIL: encrypted response read rejected");
        } catch (RuntimeException e) { finishScan("FAIL: encrypted response read"); }
    }

    private void handleMediaRead(BluetoothGatt current, int status, byte[] value) {
        if (!"media read".equals(stage)) return;
        if (status != BluetoothGatt.GATT_SUCCESS) {
            finishScan("FAIL: encrypted response read status=" + status);
            return;
        }
        try {
            byte[] sealed = frame.add(value);
            if (sealed == null) { readMedia(current); return; }
            byte[] plain = channel.open(sealed);
            JSONObject snapshot = new JSONObject(new String(plain, StandardCharsets.UTF_8));
            String state = snapshot.getString("state");
            String title = snapshot.getString("title");
            String artist = snapshot.getString("artist");
            String album = snapshot.getString("album");
            String result = snapshot.getString("result");
            long position = snapshot.getLong("position");
            long duration = snapshot.getLong("duration");
            lastActions = snapshot.getInt("actions");
            nowPlaying.setText((title.isEmpty() ? "No track title" : title) + "\n"
                    + artist + "\n" + album + "\n" + state + "  "
                    + formatTime(position) + " / " + formatTime(duration) + "\n" + result);
            if (frame != null) frame = null;
            handler.removeCallbacksAndMessages(null);
            stage = "media ready";
            setMediaButtons(true);
            // Do not log private metadata. Commands are asynchronous; the next
            // snapshot, not the ATT acknowledgement, shows the playback state.
            if (!"snapshot".equals(result)) report("Encrypted command response: " + result);
            else if (!firstSnapshot) {
                firstSnapshot = true;
                report("PASS: decrypted media snapshot");
            }
            handler.postDelayed(poll, 2000);
        } catch (Exception e) {
            finishScan("FAIL: encrypted response invalid (" + e.getClass().getSimpleName() + ")");
        }
    }

    private boolean firstSnapshot;
    private static String formatTime(long millis) {
        if (millis < 0) return "--:--";
        long seconds = millis / 1000;
        return String.format(java.util.Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    private void finishScan(String reason) {
        stopScanning();
        BluetoothGatt old = gatt;
        gatt = null;
        stage = null;
        auth = null;
        mediaData = null;
        frame = null;
        if (channel != null) channel.close();
        channel = null;
        firstSnapshot = false;
        lastActions = 0;
        setMediaButtons(false);
        if (nowPlaying != null) nowPlaying.setText("Disconnected");
        if (key != null) java.util.Arrays.fill(key, (byte) 0);
        key = phoneNonce = karooNonce = null;
        target = null;
        ambiguous = false;
        if (old != null) {
            try { old.close(); }
            catch (RuntimeException e) { report("FAIL: GATT close: " + e); }
        }
        report(reason + "; total=" + total + " target=" + matches);
        if (lease != null) lease.release();
        start.setEnabled(true);
    }

    @Override protected void onStop() {
        if (!start.isEnabled()) finishScan("Activity stopped");
        super.onStop();
    }
}
