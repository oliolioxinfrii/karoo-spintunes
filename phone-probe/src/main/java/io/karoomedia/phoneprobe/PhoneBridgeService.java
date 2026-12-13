package io.karoomedia.phoneprobe;

import android.Manifest;
import android.app.Service;
import android.app.AlarmManager;
import io.karoomedia.protocol.RideWindow;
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
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothStatusCodes;
import android.os.Build;
import android.os.SystemClock;
import io.karoomedia.protocol.RetryBackoff;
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
import io.karoomedia.protocol.PairingStore;
import io.karoomedia.protocol.MediaChannel;
import io.karoomedia.protocol.ArtworkWire;
import io.karoomedia.protocol.ChangeSignal;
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
    static boolean connected;
    static long deadline;
    static String status="Inactive";
    private static PhoneBridgeService active;
    static void stopNowForPairing(){if(active!=null)active.finishTest("Stopped for pairing deletion");}
    private RideWindow window;
    private final Handler timer=new Handler(Looper.getMainLooper());
    private final Runnable expire=this::checkDeadline;
    static void alarmFired(){if(active!=null)active.checkDeadline();}
    private PendingIntent expiryIntent(){
        return PendingIntent.getBroadcast(this,41,new Intent(this,RideExpiryReceiver.class),
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
    }
    private void cancelDeadline(){
        timer.removeCallbacks(expire);
        getSystemService(AlarmManager.class).cancel(expiryIntent());
        deadline=0;
    }
    private void scheduleDeadline(){
        if(window==null)return;
        cancelDeadline();deadline=window.deadline();
        long left=Math.max(0,deadline-SystemClock.elapsedRealtime());
        timer.postDelayed(expire,left);
        getSystemService(AlarmManager.class).setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,deadline,expiryIntent());
    }
    private void checkDeadline(){
        if(running&&window!=null){
            if(window.expired(SystemClock.elapsedRealtime()))finishTest("Ride connection timed out");
            else scheduleDeadline();
        }
    }
    private boolean expired(){
        if(window!=null&&window.expired(SystemClock.elapsedRealtime())){
            finishTest("Ride connection timed out");return true;
        }
        return false;
    }
    private void markConnected(){
        if(window==null||connected)return;
        window.connected();connected=true;status="Connected";
        scheduleDeadline();RideTileService.refresh(this);
        // Keep the proven GATT server, but no longer advertise once a valid snapshot is requested.
        if(advertiser!=null&&advertisement!=null){
            try{advertiser.stopAdvertising(advertisement);advertisement=null;report("Advertising stopped while connected");}
            catch(RuntimeException e){report("FAIL: stop advertising "+e.getClass().getSimpleName());}
        }
    }
    private int snapshots;
    static String messages() { return String.join("\n", lines); }
    private boolean music;
    private MediaChannel channel;
    private byte[] pendingFrame;
    private int frameOffset;
    private BluetoothGattCharacteristic stream, changed;
    private ChangeSignal signal;
    private MediaWatch watch;
    private boolean signalSubscribed, signalPending;
    private int signalsSent;
    private boolean subscribed, notificationInFlight;
    private final Runnable notifyTimeout = () -> recover("FAIL: notification callback timed out");
    private final RetryBackoff backoff = new RetryBackoff();
    private final Runnable restartTransport = this::startTest;
    private long lastPeerRequest;
    private byte[] key, phoneNonce, karooNonce;
    private BluetoothDevice peer;
    private int phase, generation;
    private boolean advertising;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && STOP.equals(intent.getAction())) {
            finishTest("Stopped");
            return START_NOT_STICKY;
        }
        if (intent != null && !START.equals(intent.getAction())) {
            if (!running) stopSelf();
            return START_NOT_STICKY;
        }
        if (running) return START_NOT_STICKY;
        if (intent==null){stopSelf();return START_NOT_STICKY;}
        music = intent.getBooleanExtra(MUSIC, false);
        if(music&&!PhoneAvailability.acceptStart(intent)){
            // A canceled or stale start must never leave advertising running.
            stopSelfResult(startId);RideTileService.refresh(this);return START_NOT_STICKY;
        }
        lines.clear();
        running = true;active=this;connected=false;
        status=music?"Waiting for Karoo":"Diagnostic running";
        if(music)window=new RideWindow(SystemClock.elapsedRealtime(),
                PhoneAvailability.timeoutMinutes(this)*60000L,PhoneAvailability.limitHours(this)*3600000L);
        RideTileService.refresh(this);
        backoff.reset();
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
                    .setSmallIcon(R.drawable.ic_tile_off)
                    .setContentTitle(music ? "Karoo music display" : "Karoo authentication test")
                    .setContentText(music ? "Ride connection active; automatically stops when idle" : "Bluetooth diagnostic running")
                    .setContentIntent(open)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .addAction(new Notification.Action.Builder(null, "Stop", stop).build())
                    .build();
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            report("PASS: connectedDevice foreground service started");
            if (music){report("Read-only music display V4; timed ride connection");scheduleDeadline();}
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
            if (!running||expired()) return;
            try {
                BluetoothManager manager = getSystemService(BluetoothManager.class);
                BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
                if (adapter == null || !adapter.isEnabled()) {
                    recover("Bluetooth disabled; waiting for adapter");
                    return;
                }
                if (music && !getSystemService(NotificationManager.class)
                        .isNotificationListenerAccessGranted(MediaAccess.component(PhoneBridgeService.this))) {
                    finishTest("FAIL: media access revoked");
                    return;
                }
                if(music && peer!=null && SystemClock.elapsedRealtime()-lastPeerRequest > ArtworkWire.PEER_IDLE_MS){
                    recover("Peer idle timeout; reopening companion server");return;
                }
                handler.postDelayed(this, 10000);
            } catch (RuntimeException e) {
                finishTest("FAIL: service prerequisite check: " + e.getClass().getSimpleName());
            }
        }
    };

    private void startTest() {
        if(!running||expired())return;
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
        artwork = new ArtworkProbe();
        try {
            BluetoothManager manager = getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            if (adapter == null || !adapter.isEnabled()) {
                recover("Bluetooth unavailable or off");
                return;
            }
            advertiser = adapter.getBluetoothLeAdvertiser();
            if (advertiser == null) { recover("FAIL: advertiser unavailable"); return; }
            if (music) {
                if (!PairingStore.exists(this)) { finishTest("FAIL: no saved pairing; use Pair / forget"); return; }
                try { key = PairingStore.load(this); }
                catch (Exception e) {
                    finishTest("FAIL: saved pairing could not be loaded (" + e.getClass().getSimpleName() + ")");
                    return;
                }
                report("PASS: saved pairing credential loaded");
            } else {
                try { key = ProbeKey.consume(this); }
                catch (IOException | IllegalArgumentException | SecurityException e) {
                    finishTest("FAIL: " + e.getMessage() + "; provision a fresh key via WSL");
                    return;
                }
                report("PASS: ADB-provisioned key loaded");
            }
            server = manager.openGattServer(this, callbacks(attempt));
            if (server == null) { recover("FAIL: openGattServer returned null"); return; }
            BluetoothGattService service = new BluetoothGattService(ProbeAuth.SERVICE,
                    BluetoothGattService.SERVICE_TYPE_PRIMARY);
            service.addCharacteristic(new BluetoothGattCharacteristic(ProbeAuth.AUTH,
                    BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_WRITE,
                    BluetoothGattCharacteristic.PERMISSION_READ | BluetoothGattCharacteristic.PERMISSION_WRITE));
            if (music) {
                stream = new BluetoothGattCharacteristic(ArtworkWire.DATA,
                        BluetoothGattCharacteristic.PROPERTY_WRITE | BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                        BluetoothGattCharacteristic.PERMISSION_WRITE);
                stream.addDescriptor(new BluetoothGattDescriptor(ArtworkWire.CCCD,
                        BluetoothGattDescriptor.PERMISSION_READ | BluetoothGattDescriptor.PERMISSION_WRITE));
                service.addCharacteristic(stream);
                changed=new BluetoothGattCharacteristic(ArtworkWire.CHANGED,
                        BluetoothGattCharacteristic.PROPERTY_NOTIFY,0);
                changed.addDescriptor(new BluetoothGattDescriptor(ArtworkWire.CCCD,
                        BluetoothGattDescriptor.PERMISSION_READ | BluetoothGattDescriptor.PERMISSION_WRITE));
                service.addCharacteristic(changed);
            }
            if (!server.addService(service)) { recover("FAIL: addService rejected"); return; }
            handler.postDelayed(() -> {
                if (attempt == generation && !advertising && !connected) recover("FAIL: advertising setup timed out");
            }, 15000);
            if (!music) handler.postDelayed(() -> {
                if (attempt == generation) finishTest("Five-minute authentication test window complete");
            }, 300000);
            handler.postDelayed(health, 10000);
        } catch (RuntimeException e) { recover("FAIL: start: " + e.getClass().getSimpleName()); }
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
                    if (attempt == generation) recover("FAIL: advertising status=" + error);
                });
            }
        };
        try {
            advertiser.startAdvertising(new AdvertiseSettings.Builder()
                            .setAdvertiseMode(music?AdvertiseSettings.ADVERTISE_MODE_LOW_POWER:AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                            .setConnectable(true).build(),
                    new AdvertiseData.Builder().addServiceUuid(new ParcelUuid(ProbeAuth.SERVICE)).build(),
                    advertisement);
        } catch (RuntimeException e) { recover("FAIL: advertising: " + e.getClass().getSimpleName()); }
    }

    private BluetoothGattServerCallback callbacks(int attempt) {
        return new BluetoothGattServerCallback() {
            @Override public void onServiceAdded(int status, BluetoothGattService service) {
                handler.post(() -> {
                    if (attempt != generation) return;
                    if (status == BluetoothGatt.GATT_SUCCESS && ProbeAuth.SERVICE.equals(service.getUuid())) {
                        report("PASS: companion service registered");
                        advertise(attempt);
                    } else recover("FAIL: service registration status=" + status);
                });
            }

            @Override public void onConnectionStateChange(BluetoothDevice device, int status, int state) {
                handler.post(() -> {
                    if (attempt != generation || server == null) return;
                    // Android can deliver connection events from other GATT clients.
                    // Claim a peer only when it reads this diagnostic characteristic.
                    if (state == BluetoothProfile.STATE_DISCONNECTED && device.equals(peer)) {
                        if(music){
                            // Reopen server/advertising, invalidating all callbacks from the old session.
                            recover("Peer disconnected; status="+status);
                        }else{
                            clearPeer();
                            report("Peer disconnected; status=" + status);
                        }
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
                    byte[] value = null;
                    if (offset == 0 && ProbeAuth.AUTH.equals(characteristic.getUuid())) {
                        if (peer == null) {
                            peer = device;
                            phoneNonce = ProbeAuth.random();
                            phase = 0;
                            lastPeerRequest=SystemClock.elapsedRealtime();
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

            @Override public void onDescriptorReadRequest(BluetoothDevice device,int id,int offset,BluetoothGattDescriptor descriptor) {
                handler.post(() -> {
                    if (attempt != generation || server == null) return;
                    boolean isSignal=ArtworkWire.CHANGED.equals(descriptor.getCharacteristic().getUuid());
                    boolean valid = offset == 0 && device.equals(peer) && channel != null
                            && ArtworkWire.CCCD.equals(descriptor.getUuid())
                            && (isSignal || ArtworkWire.DATA.equals(descriptor.getCharacteristic().getUuid()));
                    respond(device,id,valid ? BluetoothGatt.GATT_SUCCESS : BluetoothGatt.GATT_FAILURE,
                            valid ? ((isSignal?signalSubscribed:subscribed) ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                                    : BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE) : null);
                });
            }

            @Override public void onDescriptorWriteRequest(BluetoothDevice device,int id,BluetoothGattDescriptor descriptor,
                    boolean prepared,boolean responseNeeded,int offset,byte[] value) {
                byte[] copy = value == null ? new byte[0] : value.clone();
                handler.post(() -> {
                    if (attempt != generation || server == null || !responseNeeded) return;
                    boolean isSignal=ArtworkWire.CHANGED.equals(descriptor.getCharacteristic().getUuid());
                    boolean valid = device.equals(peer) && channel != null && !prepared && offset == 0
                            && pendingFrame == null && !notificationInFlight
                            && ArtworkWire.CCCD.equals(descriptor.getUuid())
                            && (isSignal || ArtworkWire.DATA.equals(descriptor.getCharacteristic().getUuid()))
                            && (Arrays.equals(copy,BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                            || Arrays.equals(copy,BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE));
                    boolean enable=Arrays.equals(copy,BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    if (valid && isSignal && enable && !subscribed) valid=false;
                    if (valid) {
                        if(isSignal) signalSubscribed=enable; else subscribed=enable;
                        report((isSignal?"Change":"Data")+" notification subscription="+enable);
                    }
                    if(respond(device,id,valid ? BluetoothGatt.GATT_SUCCESS : BluetoothGatt.GATT_FAILURE,null)&&valid&&isSignal){
                        if(watch!=null){watch.close();watch=null;}
                        signalPending=false;
                        if(enable){
                            try{watch=new MediaWatch(PhoneBridgeService.this,handler,PhoneBridgeService.this::mediaChanged);watch.start();}
                            catch(RuntimeException e){recover("FAIL: media callback registration "+e.getClass().getSimpleName());}
                        }
                    }
                });
            }

            @Override public void onNotificationSent(BluetoothDevice device,int status) {
                handler.post(() -> {
                    if (attempt != generation || server == null || !device.equals(peer) || !notificationInFlight) return;
                    handler.removeCallbacks(notifyTimeout);
                    notificationInFlight = false;
                    if (status != BluetoothGatt.GATT_SUCCESS) {
                        recover("FAIL: notification status=" + status); return;
                    }
                    pumpNotification();
                });
            }

            @Override public void onCharacteristicWriteRequest(BluetoothDevice device, int id,
                    BluetoothGattCharacteristic characteristic, boolean prepared, boolean responseNeeded,
                    int offset, byte[] value) {
                byte[] copy = value == null ? new byte[0] : value.clone();
                handler.post(() -> {
                    if (attempt != generation || server == null) return;
                    if(expired())return;
                    if (ArtworkWire.DATA.equals(characteristic.getUuid())) {
                        if (!responseNeeded) return;
                        int status = BluetoothGatt.GATT_FAILURE;
                        if (device.equals(peer) && channel != null && subscribed && !prepared && offset == 0 && pendingFrame == null) {
                            try {
                                if (copy.length != 17 && copy.length != 18)
                                    throw new GeneralSecurityException("request size");
                                byte[] command = channel.open(copy);
                                lastPeerRequest=SystemClock.elapsedRealtime();
                                backoff.reset();
                                byte[] response;
                                if (command.length == 1 && command[0] == ArtworkWire.REFRESH) {
                                    signalPending=false;
                                    response = MediaAccess.execute(PhoneBridgeService.this, artwork, artCache);
                                    if (++snapshots == 1 || snapshots % 10 == 0)
                                        report("Encrypted media snapshots prepared: " + snapshots);
                                } else if (command.length == 1 && command[0] == ArtworkWire.PREVIEW) {
                                    response = artCache.preview();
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
                        if (respond(device, id, status, null)) {
                            if(status == BluetoothGatt.GATT_SUCCESS){
                                if(music&&signalSubscribed)markConnected();
                                pumpNotification();
                            }
                            else if(music && device.equals(peer))recover("FAIL: peer request rejected");
                        }
                        return;
                    }
                    boolean valid = device.equals(peer) && !prepared && responseNeeded && offset == 0
                            && ProbeAuth.AUTH.equals(characteristic.getUuid()) && copy.length == ProbeAuth.SIZE;
                    int status = BluetoothGatt.GATT_FAILURE;
                    boolean authenticated = false;
                    if(valid)lastPeerRequest=SystemClock.elapsedRealtime();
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
                                if (music) {
                                    channel = new MediaChannel(key, phoneNonce, karooNonce, true);
                                    signal = new ChangeSignal(key,phoneNonce,karooNonce);
                                }
                                status = BluetoothGatt.GATT_SUCCESS;
                            } catch (GeneralSecurityException e) {
                                authenticated = false;
                                report("FAIL: session key derivation");
                            }
                        } else report("FAIL: Karoo proof mismatch");
                    }
                    if (responseNeeded && respond(device, id, status, null)) {
                        if(authenticated)report(music ? "PASS: saved pairing verified; Karoo authenticated" : "PASS: Karoo proved possession of test key");
                        else if(music && device.equals(peer) && phase==4)recover("FAIL: peer authentication rejected");
                    }
                });
            }
        };
    }

    // Android requires waiting for onNotificationSent before the next notification.
    // Clear the frame after its last chunk is accepted; a new request may queue a
    // frame before the last callback, but cannot send until that callback arrives.
    private void mediaChanged(){
        if(!running||expired()||!signalSubscribed||channel==null)return;
        signalPending=true;pumpNotification();
    }
    private void pumpNotification() {
        if (notificationInFlight || server == null || peer == null || !subscribed) return;
        boolean event=pendingFrame==null;
        if(event&&(!signalSubscribed||!signalPending||signal==null))return;
        try {
            int end=event?0:Math.min(frameOffset+chunkSize,pendingFrame.length);
            byte[] part=event?signal.next():Arrays.copyOfRange(pendingFrame,frameOffset,end);
            BluetoothGattCharacteristic target=event?changed:stream;
            notificationInFlight = true;
            boolean accepted;
            if (Build.VERSION.SDK_INT >= 33) {
                accepted = server.notifyCharacteristicChanged(peer,target,false,part) == BluetoothStatusCodes.SUCCESS;
            } else {
                accepted = target.setValue(part) && server.notifyCharacteristicChanged(peer,target,false);
            }
            if (!accepted) { recover("FAIL: notification rejected"); return; }
            if(event){
                signalPending=false;
                report("Media change notification "+(++signalsSent));
            }else{
                frameOffset = end;
                if (end == pendingFrame.length) { pendingFrame = null; frameOffset = 0; }
            }
            handler.postDelayed(notifyTimeout,10000);
        } catch (Exception e) {
            recover("FAIL: notification " + e.getClass().getSimpleName());
        }
    }

    private boolean respond(BluetoothDevice device, int id, int status, byte[] value) {
        try {
            if (server.sendResponse(device, id, status, 0, value)) return true;
            report("FAIL: sendResponse rejected");
        } catch (RuntimeException e) { report("FAIL: sendResponse: " + e); }
        recover("GATT response failed");
        return false;
    }

    private void clearPeer() {
        peer = null;
        handler.removeCallbacks(notifyTimeout);
        if(watch!=null){watch.close();watch=null;}
        if(signal!=null){signal.close();signal=null;}
        signalSubscribed=signalPending=false;signalsSent=0;
        subscribed = notificationInFlight = false;
        chunkSize = MediaChannel.CHUNK;
        artCache.clear();
        if (channel != null) channel.close();
        channel = null;
        pendingFrame = null;
        frameOffset = 0;
        phoneNonce = karooNonce = null;
        phase = 0;
        lastPeerRequest=0;
    }

    private void releaseTransport() {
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
            if(peer!=null)try{server.cancelConnection(peer);}catch(RuntimeException e){report("FAIL: cancel peer connection");}
            try { server.close(); }
            catch (RuntimeException e) { report("FAIL: close server: " + e); }
            server = null;
        }
        clearPeer();
        stream = changed = null;
        if (key != null) Arrays.fill(key, (byte) 0);
        key = null;
        artwork = null;
    }

    private void recover(String reason){
        if(!running)return;
        if(!music){finishTest(reason);return;}
        if(expired())return;
        if(connected){
            window.disconnected(SystemClock.elapsedRealtime());connected=false;status="Reconnecting";
            scheduleDeadline();RideTileService.refresh(this);
        }
        releaseTransport();
        long delay=backoff.nextMillis();
        report(reason+"; restarting transport in "+delay/1000+" s");
        handler.postDelayed(restartTransport,delay);
    }
    private void releaseResources(){
        running=false;connected=false;active=null;window=null;cancelDeadline();
        releaseTransport();PhoneAvailability.serviceEnded(this);
    }

    private void finishTest(String reason) {
        status=reason;
        releaseResources();
        report(reason);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override public void onDestroy() {
        if (running) {
            status="Inactive";
            releaseResources();
            report("Service destroyed; Bluetooth resources released");
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
