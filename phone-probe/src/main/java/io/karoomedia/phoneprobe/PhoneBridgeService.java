package io.karoomedia.phoneprobe;

import android.Manifest;
import android.app.Service;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.PendingIntent;
import android.content.pm.ServiceInfo;
import android.os.IBinder;
import java.util.ArrayDeque;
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
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.util.Log;
import io.karoomedia.protocol.ProbeAuth;
import io.karoomedia.protocol.ProbeKey;
import io.karoomedia.protocol.MediaChannel;
import io.karoomedia.protocol.ArtworkWire;
import java.security.GeneralSecurityException;
import android.content.Intent;
import android.app.NotificationManager;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.Arrays;

public final class PhoneBridgeService extends Service {
    private static final String TAG = "KarooPhoneProbe";
    private static final String[] PERMISSIONS = {
            Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE
    };
    private final Handler handler = new Handler(Looper.getMainLooper());
    private BluetoothGattServer server;
    private BluetoothLeAdvertiser advertiser;
    private AdvertiseCallback advertisement;
    static final String START = "io.karoomedia.phoneprobe.START";
    static final String STOP = "io.karoomedia.phoneprobe.STOP";
    static final String MUSIC = "music";
    private ArtworkProbe artwork;
    private final ArtworkCache artCache = new ArtworkCache();
    private int chunkSize = MediaChannel.CHUNK;
    private static final String CHANNEL_ID = "karoo_connection";
    private static final int NOTIFICATION_ID = 11;
    private static final ArrayDeque<String> lines = new ArrayDeque<>();
    // Activity and service use the same process and main thread.
    static boolean running;
    private int snapshots;
    static String messages() { return String.join("\n", lines); }
    private boolean music;
    private MediaChannel channel;
    private byte[] pendingFrame;
    private int frameOffset;
    private byte[] key, phoneNonce, karooNonce;
    private BluetoothDevice peer;
    private int phase, generation;
    private boolean advertising;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || STOP.equals(intent.getAction())) {
            finishTest("Stopped");
            return START_NOT_STICKY;
        }
        if (!START.equals(intent.getAction())) {
            if (!running) stopSelf();
            return START_NOT_STICKY;
        }
        if (running) return START_NOT_STICKY;
        lines.clear();
        running = true;
        music = intent.getBooleanExtra(MUSIC, false);
        snapshots = 0;
        try {
            NotificationManager manager = getSystemService(NotificationManager.class);
            manager.createNotificationChannel(new NotificationChannel(CHANNEL_ID,
                    "Karoo connection", NotificationManager.IMPORTANCE_LOW));
            PendingIntent open = PendingIntent.getActivity(this, 0,
                    new Intent(this, PhoneProbeActivity.class),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            PendingIntent stop = PendingIntent.getService(this, 1,
                    new Intent(this, PhoneBridgeService.class).setAction(STOP),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification notification = new Notification.Builder(this, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.ic_media_play)
                    .setContentTitle(music ? "Karoo music display" : "Karoo authentication test")
                    .setContentText("Bluetooth connection service running")
                    .setContentIntent(open)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .addAction(new Notification.Action.Builder(null, "Stop", stop).build())
                    .build();
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            report("PASS: connectedDevice foreground service started");
            artwork = new ArtworkProbe();
            if (music) report("Read-only music display V2; artwork transfer enabled");
            startTest();
        } catch (RuntimeException e) {
            finishTest("FAIL: foreground service start: " + e.getClass().getSimpleName());
        }
        return START_NOT_STICKY;
    }

    private void report(String message) {
        Log.i(TAG, message);
        if (lines.size() >= 80) lines.removeFirst();
        lines.addLast(message);
    }

    private final Runnable health = new Runnable() {
        @Override public void run() {
            if (!running) return;
            try {
                BluetoothManager manager = getSystemService(BluetoothManager.class);
                BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
                if (adapter == null || !adapter.isEnabled()) {
                    finishTest("FAIL: Bluetooth disabled during service");
                    return;
                }
                if (music && !getSystemService(NotificationManager.class)
                        .isNotificationListenerAccessGranted(MediaAccess.component(PhoneBridgeService.this))) {
                    finishTest("FAIL: media access revoked");
                    return;
                }
                handler.postDelayed(this, 10000);
            } catch (RuntimeException e) {
                finishTest("FAIL: service prerequisite check: " + e.getClass().getSimpleName());
            }
        }
    };

    private void startTest() {
        for (String permission : PERMISSIONS) {
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                finishTest("FAIL: Nearby devices permission missing");
                return;
            }
        }
        if (music && !getSystemService(NotificationManager.class)
                .isNotificationListenerAccessGranted(MediaAccess.component(this))) {
            finishTest("FAIL: media access missing");
            return;
        }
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
            report("PASS: ADB-provisioned key loaded");
            server = manager.openGattServer(this, callbacks(attempt));
            if (server == null) { finishTest("FAIL: openGattServer returned null"); return; }
            BluetoothGattService service = new BluetoothGattService(ProbeAuth.SERVICE,
                    BluetoothGattService.SERVICE_TYPE_PRIMARY);
            service.addCharacteristic(new BluetoothGattCharacteristic(ProbeAuth.AUTH,
                    BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_WRITE,
                    BluetoothGattCharacteristic.PERMISSION_READ | BluetoothGattCharacteristic.PERMISSION_WRITE));
            if (music) service.addCharacteristic(new BluetoothGattCharacteristic(ArtworkWire.DATA,
                    BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_WRITE,
                    BluetoothGattCharacteristic.PERMISSION_READ | BluetoothGattCharacteristic.PERMISSION_WRITE));
            if (!server.addService(service)) { finishTest("FAIL: addService rejected"); return; }
            handler.postDelayed(() -> {
                if (attempt == generation && !advertising) finishTest("FAIL: advertising setup timed out");
            }, 15000);
            if (!music) handler.postDelayed(() -> {
                if (attempt == generation) finishTest("Five-minute authentication test window complete");
            }, 300000);
            handler.postDelayed(health, 10000);
        } catch (RuntimeException e) { finishTest("FAIL: start: " + e); }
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

            @Override public void onMtuChanged(BluetoothDevice device, int mtu) {
                handler.post(() -> {
                    if (attempt != generation || !device.equals(peer)) return;
                    chunkSize = ArtworkWire.chunk(mtu);
                    report("Negotiated ATT MTU=" + mtu + " chunk=" + chunkSize);
                });
            }

            @Override public void onCharacteristicReadRequest(BluetoothDevice device, int id, int offset,
                    BluetoothGattCharacteristic characteristic) {
                handler.post(() -> {
                    if (attempt != generation || server == null) return;
                    if (ArtworkWire.DATA.equals(characteristic.getUuid())) {
                        byte[] chunk = null;
                        if (offset == 0 && device.equals(peer) && channel != null && pendingFrame != null) {
                            int end = Math.min(frameOffset + chunkSize, pendingFrame.length);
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
                    if (ArtworkWire.DATA.equals(characteristic.getUuid())) {
                        if (!responseNeeded) return;
                        int status = BluetoothGatt.GATT_FAILURE;
                        if (device.equals(peer) && channel != null && !prepared && offset == 0 && pendingFrame == null) {
                            try {
                                if (copy.length != 17 && copy.length != 18)
                                    throw new GeneralSecurityException("request size");
                                byte[] command = channel.open(copy);
                                byte[] response;
                                if (command.length == 1 && command[0] == ArtworkWire.REFRESH) {
                                    response = MediaAccess.execute(PhoneBridgeService.this, artwork, artCache);
                                    if (++snapshots == 1 || snapshots % 10 == 0)
                                        report("Encrypted media snapshots prepared: " + snapshots);
                                } else if (command.length == 2 && command[0] == ArtworkWire.ART_BLOCK) {
                                    response = artCache.block(command[1] & 255);
                                } else throw new GeneralSecurityException("read-only request type");
                                pendingFrame = MediaChannel.frame(channel.seal(response));
                                frameOffset = 0;
                                status = BluetoothGatt.GATT_SUCCESS;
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
        chunkSize = MediaChannel.CHUNK;
        artCache.clear();
        if (channel != null) channel.close();
        channel = null;
        pendingFrame = null;
        frameOffset = 0;
        phoneNonce = karooNonce = null;
        phase = 0;
    }

    private void releaseResources() {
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
        artwork = null;
        running = false;
    }

    private void finishTest(String reason) {
        releaseResources();
        report(reason);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onDestroy() {
        if (running) {
            releaseResources();
            report("Service destroyed; Bluetooth resources released");
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
