package io.karoomedia.phoneprobe;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.Log;
import android.view.WindowManager;
import android.view.WindowInsets;
import android.graphics.Insets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import io.karoomedia.protocol.ProbeAuth;
import io.karoomedia.protocol.ProbeKey;
import io.karoomedia.protocol.MediaChannel;
import java.security.GeneralSecurityException;
import android.content.Intent;
import android.provider.Settings;
import android.app.NotificationManager;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.Arrays;

public final class PhoneProbeActivity extends Activity {
    private static final String TAG = "KarooPhoneProbe";
    private static final String[] PERMISSIONS = {
            Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE
    };
    private final Handler handler = new Handler(Looper.getMainLooper());
    private BluetoothGattServer server;
    private BluetoothLeAdvertiser advertiser;
    private AdvertiseCallback advertisement;
    private Button start, startMusic;
    private boolean music;
    private MediaChannel channel;
    private byte[] pendingFrame;
    private int frameOffset;
    private TextView keyView, output;
    private byte[] key, phoneNonce, karooNonce;
    private BluetoothDevice peer;
    private int phase, generation;
    private boolean advertising;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        // Target SDK 35 uses edge-to-edge on recent Android versions.
        getWindow().setDecorFitsSystemWindows(false);
        layout.setOnApplyWindowInsetsListener((view, windowInsets) -> {
            Insets safe = windowInsets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.systemGestures());
            view.setPadding(safe.left + dp(16), safe.top + dp(32),
                    safe.right + dp(16), safe.bottom + dp(16));
            return windowInsets;
        });
        start = new Button(this);
        start.setText("Start ADB-provisioned test");
        start.setOnClickListener(v -> startTest(false));
        Button access = new Button(this);
        access.setText("Grant media access");
        access.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        layout.addView(access);
        startMusic = new Button(this);
        startMusic.setText("Start music remote");
        startMusic.setOnClickListener(v -> startTest(true));
        layout.addView(startMusic);
        layout.addView(start);
        Button stop = new Button(this);
        stop.setText("Stop");
        stop.setOnClickListener(v -> finishTest("Stopped"));
        layout.addView(stop);
        keyView = new TextView(this);
        keyView.setTextSize(18);
        keyView.setSaveEnabled(false);
        layout.addView(keyView);
        output = new TextView(this);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(output);
        layout.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(layout);
        layout.requestApplyInsets();
        report("Karoo Phone Probe v0.4");
        report("Foreground key-possession diagnostic. No media permissions or data.");
        report("Provision a fresh key on both devices via WSL before starting.");
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void report(String message) {
        Log.i(TAG, message);
        output.append(message + "\n");
    }

    private void startTest(boolean musicMode) {
        for (String permission : PERMISSIONS) {
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(PERMISSIONS, 1);
                return;
            }
        }
        if (musicMode && !getSystemService(NotificationManager.class)
                .isNotificationListenerAccessGranted(MediaAccess.component(this))) {
            report("FAIL: enable media access in notification access settings first");
            return;
        }
        music = musicMode;
        start.setEnabled(false);
        startMusic.setEnabled(false);
        output.setText("");
        int attempt = ++generation;
        try {
            BluetoothManager manager = getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            if (adapter == null || !adapter.isEnabled()) {
                finishTest("FAIL: Bluetooth unavailable or off");
                return;
            }
            advertiser = adapter.getBluetoothLeAdvertiser();
            if (advertiser == null) { finishTest("FAIL: advertiser unavailable"); return; }
            try { key = ProbeKey.consume(this); }
            catch (IOException | IllegalArgumentException | SecurityException e) {
                finishTest("FAIL: " + e.getMessage() + "; provision a fresh key via WSL");
                return;
            }
            keyView.setText("Temporary test key loaded. Start the Karoo test.");
            report("PASS: ADB-provisioned key loaded");
            server = manager.openGattServer(this, callbacks(attempt));
            if (server == null) { finishTest("FAIL: openGattServer returned null"); return; }
            BluetoothGattService service = new BluetoothGattService(ProbeAuth.SERVICE,
                    BluetoothGattService.SERVICE_TYPE_PRIMARY);
            service.addCharacteristic(new BluetoothGattCharacteristic(ProbeAuth.AUTH,
                    BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_WRITE,
                    BluetoothGattCharacteristic.PERMISSION_READ | BluetoothGattCharacteristic.PERMISSION_WRITE));
            if (music) service.addCharacteristic(new BluetoothGattCharacteristic(MediaChannel.DATA,
                    BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_WRITE,
                    BluetoothGattCharacteristic.PERMISSION_READ | BluetoothGattCharacteristic.PERMISSION_WRITE));
            if (!server.addService(service)) { finishTest("FAIL: addService rejected"); return; }
            handler.postDelayed(() -> {
                if (attempt == generation && !advertising) finishTest("FAIL: advertising setup timed out");
            }, 15000);
            handler.postDelayed(() -> {
                if (attempt == generation) finishTest("Five-minute test window complete");
            }, 300000);
        } catch (RuntimeException e) { finishTest("FAIL: start: " + e); }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == 1) report("Permission result received. Press Start again.");
    }

    private void advertise(int attempt) {
        advertisement = new AdvertiseCallback() {
            @Override public void onStartSuccess(AdvertiseSettings settings) {
                handler.post(() -> {
                    if (attempt != generation) return;
                    advertising = true;
                    report("PASS: companion advertisement started");
                });
            }
            @Override public void onStartFailure(int error) {
                handler.post(() -> {
                    if (attempt == generation) finishTest("FAIL: advertising status=" + error);
                });
            }
        };
        try {
            advertiser.startAdvertising(new AdvertiseSettings.Builder()
                            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                            .setConnectable(true).build(),
                    new AdvertiseData.Builder().addServiceUuid(new ParcelUuid(ProbeAuth.SERVICE)).build(),
                    advertisement);
        } catch (RuntimeException e) { finishTest("FAIL: advertising: " + e); }
    }

    private BluetoothGattServerCallback callbacks(int attempt) {
        return new BluetoothGattServerCallback() {
            @Override public void onServiceAdded(int status, BluetoothGattService service) {
                handler.post(() -> {
                    if (attempt != generation) return;
                    if (status == BluetoothGatt.GATT_SUCCESS && ProbeAuth.SERVICE.equals(service.getUuid())) {
                        report("PASS: companion service registered");
                        advertise(attempt);
                    } else finishTest("FAIL: service registration status=" + status);
                });
            }

            @Override public void onConnectionStateChange(BluetoothDevice device, int status, int state) {
                handler.post(() -> {
                    if (attempt != generation || server == null) return;
                    // Android can deliver connection events from other GATT clients.
                    // Claim a peer only when it reads this diagnostic characteristic.
                    if (state == BluetoothProfile.STATE_DISCONNECTED && device.equals(peer)) {
                        clearPeer();
                        report("Peer disconnected; status=" + status);
                    }
                });
            }

            @Override public void onCharacteristicReadRequest(BluetoothDevice device, int id, int offset,
                    BluetoothGattCharacteristic characteristic) {
                handler.post(() -> {
                    if (attempt != generation || server == null) return;
                    if (MediaChannel.DATA.equals(characteristic.getUuid())) {
                        byte[] chunk = null;
                        if (offset == 0 && device.equals(peer) && channel != null && pendingFrame != null) {
                            int end = Math.min(frameOffset + MediaChannel.CHUNK, pendingFrame.length);
                            chunk = Arrays.copyOfRange(pendingFrame, frameOffset, end);
                            frameOffset = end;
                            if (end == pendingFrame.length) { pendingFrame = null; frameOffset = 0; }
                        }
                        respond(device, id, chunk == null ? BluetoothGatt.GATT_FAILURE : BluetoothGatt.GATT_SUCCESS, chunk);
                        return;
                    }
                    byte[] value = null;
                    if (offset == 0 && ProbeAuth.AUTH.equals(characteristic.getUuid())) {
                        if (peer == null) {
                            peer = device;
                            phoneNonce = ProbeAuth.random();
                            phase = 0;
                            report("Authentication characteristic requested; bond state=" + device.getBondState());
                        }
                        if (device.equals(peer) && phase == 0) { value = phoneNonce; phase = 1; }
                        else if (device.equals(peer) && phase == 2) {
                            value = ProbeAuth.proof(key, phoneNonce, karooNonce, true);
                            phase = 3;
                        }
                    }
                    respond(device, id, value == null ? BluetoothGatt.GATT_FAILURE : BluetoothGatt.GATT_SUCCESS, value);
                });
            }

            @Override public void onCharacteristicWriteRequest(BluetoothDevice device, int id,
                    BluetoothGattCharacteristic characteristic, boolean prepared, boolean responseNeeded,
                    int offset, byte[] value) {
                byte[] copy = value == null ? new byte[0] : value.clone();
                handler.post(() -> {
                    if (attempt != generation || server == null) return;
                    if (MediaChannel.DATA.equals(characteristic.getUuid())) {
                        if (!responseNeeded) return;
                        int status = BluetoothGatt.GATT_FAILURE;
                        if (device.equals(peer) && channel != null && !prepared && offset == 0 && pendingFrame == null) {
                            try {
                                if (copy.length != 17) throw new GeneralSecurityException("command size");
                                byte[] command = channel.open(copy);
                                if (command.length != 1 || !MediaChannel.validCommand(command[0]))
                                    throw new GeneralSecurityException("command type");
                                byte[] snapshot = MediaAccess.execute(PhoneProbeActivity.this, command[0]);
                                pendingFrame = MediaChannel.frame(channel.seal(snapshot));
                                frameOffset = 0;
                                status = BluetoothGatt.GATT_SUCCESS;
                                if (command[0] != MediaChannel.REFRESH) report("Authenticated playback request: " + command[0]);
                            } catch (Exception e) {
                                report("FAIL: encrypted command or media snapshot (" + e.getClass().getSimpleName() + ")");
                                channel.close();
                                channel = null;
                                pendingFrame = null;
                            }
                        }
                        respond(device, id, status, null);
                        return;
                    }
                    boolean valid = device.equals(peer) && !prepared && responseNeeded && offset == 0
                            && ProbeAuth.AUTH.equals(characteristic.getUuid()) && copy.length == ProbeAuth.SIZE;
                    int status = BluetoothGatt.GATT_FAILURE;
                    boolean authenticated = false;
                    if (valid && phase == 1) {
                        karooNonce = copy;
                        phase = 2;
                        status = BluetoothGatt.GATT_SUCCESS;
                    } else if (valid && phase == 3) {
                        authenticated = MessageDigest.isEqual(copy,
                                ProbeAuth.proof(key, phoneNonce, karooNonce, false));
                        phase = 4;
                        if (authenticated) {
                            try {
                                if (music) channel = new MediaChannel(key, phoneNonce, karooNonce, true);
                                status = BluetoothGatt.GATT_SUCCESS;
                            } catch (GeneralSecurityException e) {
                                authenticated = false;
                                report("FAIL: session key derivation");
                            }
                        } else report("FAIL: Karoo proof mismatch");
                    }
                    if (responseNeeded && respond(device, id, status, null) && authenticated)
                        report("PASS: Karoo proved possession of test key");
                });
            }
        };
    }

    private boolean respond(BluetoothDevice device, int id, int status, byte[] value) {
        try {
            if (server.sendResponse(device, id, status, 0, value)) return true;
            report("FAIL: sendResponse rejected");
        } catch (RuntimeException e) { report("FAIL: sendResponse: " + e); }
        finishTest("GATT response failed");
        return false;
    }

    private void clearPeer() {
        peer = null;
        if (channel != null) channel.close();
        channel = null;
        pendingFrame = null;
        frameOffset = 0;
        phoneNonce = karooNonce = null;
        phase = 0;
    }

    private void finishTest(String reason) {
        ++generation;
        handler.removeCallbacksAndMessages(null);
        if (advertiser != null && advertisement != null) {
            try { advertiser.stopAdvertising(advertisement); }
            catch (RuntimeException e) { report("FAIL: stop advertising: " + e); }
        }
        advertisement = null;
        advertiser = null;
        advertising = false;
        if (server != null) {
            try { server.close(); }
            catch (RuntimeException e) { report("FAIL: close server: " + e); }
            server = null;
        }
        clearPeer();
        if (key != null) Arrays.fill(key, (byte) 0);
        key = null;
        keyView.setText("");
        start.setEnabled(true);
        startMusic.setEnabled(true);
        report(reason);
    }

    @Override protected void onStop() {
        if (!start.isEnabled()) finishTest("Activity stopped");
        super.onStop();
    }
}
