package io.karoomedia.bleprobe;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.os.Build;
import android.os.Bundle;
import android.os.ParcelUuid;
import android.util.Log;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.UUID;

public final class ProbeActivity extends Activity {
    private static final String TAG = "KarooBleProbe";
    private static final UUID NUS = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID RX = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID TX = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e");
    private static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");

    private TextView output;
    private BluetoothLease lease;
    private BluetoothGattServer server;
    private BluetoothLeAdvertiser advertiser;
    private AdvertiseCallback advertisement;
    private int generation;
    private boolean advertisingConfirmed;

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(12, 12, 12, 12);
        Button music = new Button(this);
        music.setText("Music display (diagnostic)");
        music.setOnClickListener(v -> startActivity(new android.content.Intent(this, ScanProbeActivity.class)
                .putExtra("music", true)));
        layout.addView(music);
        Button companion = new Button(this);
        companion.setText("Test custom companion");
        companion.setOnClickListener(v -> startActivity(new android.content.Intent(this, ScanProbeActivity.class)
                .putExtra("companion", true)));
        layout.addView(companion);
        Button start = new Button(this);
        start.setText("Test Nordic UART advertising");
        start.setOnClickListener(v -> startProbe());
        layout.addView(start);
        Button gmcs = new Button(this);
        gmcs.setText("Test phone media service");
        gmcs.setOnClickListener(v -> startActivity(new android.content.Intent(this, MediaProbeActivity.class)));
        layout.addView(gmcs);
        Button scan = new Button(this);
        scan.setText("Test phone BLE advertisement");
        scan.setOnClickListener(v -> startActivity(new android.content.Intent(this, ScanProbeActivity.class)));
        layout.addView(scan);
        Button stop = new Button(this);
        stop.setText("Stop");
        stop.setOnClickListener(v -> { stopProbe(); report("Stopped"); });
        layout.addView(stop);
        output = new TextView(this);
        output.setTextSize(15);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(output);
        layout.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(layout);
        lease = new BluetoothLease(this, "nus-probe", this::report);
        report("Karoo BLE Probe v0.11; Android API " + Build.VERSION.SDK_INT);
        report("Choose a diagnostic. Bluetooth is requested automatically.");
    }

    private void report(String message) {
        Log.i(TAG, message);
        output.append(message + "\n");
    }

    private void startProbe() {
        stopProbe();
        output.setText("");
        lease.acquire(this::runProbe, this::stopProbe);
    }

    private void runProbe() {
        final int attempt = generation;
        report("Android API " + Build.VERSION.SDK_INT);
        try {
            BluetoothManager manager = getSystemService(BluetoothManager.class);
            BluetoothAdapter adapter = manager == null ? null : manager.getAdapter();
            if (adapter == null) { report("FAIL: no Bluetooth adapter"); return; }
            report("Adapter enabled: " + adapter.isEnabled());
            if (!adapter.isEnabled()) { report("FAIL: Bluetooth disabled"); return; }
            report("Adapter name: " + adapter.getName());
            report("Multiple advertising supported: " + adapter.isMultipleAdvertisementSupported());
            advertiser = adapter.getBluetoothLeAdvertiser();
            report("Advertiser available: " + (advertiser != null));
            if (advertiser == null) { report("FAIL: advertiser unavailable"); return; }

            BluetoothGattServerCallback callback = new BluetoothGattServerCallback() {
                @Override public void onServiceAdded(int status, BluetoothGattService service) {
                    runOnUiThread(() -> {
                        if (attempt != generation) return;
                        report("GATT service status: " + status);
                        if (status == BluetoothGatt.GATT_SUCCESS) startAdvertising(attempt);
                        else fail("GATT service registration", status);
                    });
                }

                @Override public void onConnectionStateChange(BluetoothDevice device, int status, int newState) {
                    runOnUiThread(() -> {
                        if (attempt != generation) return;
                        report("Peer state: " + newState + ", status: " + status);
                        if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS)
                            report("PASS: phone GATT connection");
                    });
                }

                @Override public void onCharacteristicWriteRequest(BluetoothDevice device, int requestId,
                        BluetoothGattCharacteristic characteristic, boolean preparedWrite,
                        boolean responseNeeded, int offset, byte[] value) {
                    runOnUiThread(() -> {
                        if (attempt != generation || server == null) return;
                        int status = !preparedWrite && offset == 0 && RX.equals(characteristic.getUuid())
                                ? BluetoothGatt.GATT_SUCCESS : BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED;
                        if (responseNeeded) server.sendResponse(device, requestId, status, 0, null);
                        if (status == BluetoothGatt.GATT_SUCCESS)
                            report("RX received " + value.length + " bytes (discarded)");
                    });
                }

                @Override public void onDescriptorWriteRequest(BluetoothDevice device, int requestId,
                        BluetoothGattDescriptor descriptor, boolean preparedWrite, boolean responseNeeded,
                        int offset, byte[] value) {
                    runOnUiThread(() -> {
                        if (attempt != generation || server == null) return;
                        boolean enabled = java.util.Arrays.equals(value, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                        boolean disabled = java.util.Arrays.equals(value, BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE);
                        int status = CCCD.equals(descriptor.getUuid()) && !preparedWrite && offset == 0 && (enabled || disabled)
                                ? BluetoothGatt.GATT_SUCCESS : BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED;
                        if (responseNeeded) server.sendResponse(device, requestId, status, 0, null);
                        if (status == BluetoothGatt.GATT_SUCCESS) report("TX subscription: " + enabled);
                    });
                }
            };
            server = manager.openGattServer(this, callback);
            if (server == null) { fail("openGattServer returned null", -1); return; }
            BluetoothGattService service = new BluetoothGattService(NUS, BluetoothGattService.SERVICE_TYPE_PRIMARY);
            BluetoothGattCharacteristic rx = new BluetoothGattCharacteristic(RX,
                    BluetoothGattCharacteristic.PROPERTY_WRITE | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                    BluetoothGattCharacteristic.PERMISSION_WRITE);
            BluetoothGattCharacteristic tx = new BluetoothGattCharacteristic(TX,
                    BluetoothGattCharacteristic.PROPERTY_NOTIFY, 0);
            tx.addDescriptor(new BluetoothGattDescriptor(CCCD,
                    BluetoothGattDescriptor.PERMISSION_WRITE));
            service.addCharacteristic(rx);
            service.addCharacteristic(tx);
            if (!server.addService(service)) { fail("addService rejected", -1); return; }
            output.postDelayed(() -> {
                if (attempt == generation && advertisement == null)
                    fail("GATT service callback timed out", -1);
            }, 8000);
        } catch (RuntimeException e) {
            report("FAIL: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            stopProbe();
        }
    }

    private void startAdvertising(int attempt) {
        advertisement = new AdvertiseCallback() {
            @Override public void onStartSuccess(AdvertiseSettings settings) {
                runOnUiThread(() -> {
                    if (attempt == generation) {
                        advertisingConfirmed = true;
                        report("PASS: advertising started; scan for Nordic UART on phone");
                    }
                });
            }
            @Override public void onStartFailure(int errorCode) {
                runOnUiThread(() -> {
                    if (attempt == generation) fail("Advertising", errorCode);
                });
            }
        };
        try {
            AdvertiseSettings settings = new AdvertiseSettings.Builder()
                    .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                    .setConnectable(true).build();
            // Keep the 128-bit UUID within the legacy advertising payload budget.
            AdvertiseData data = new AdvertiseData.Builder()
                    .addServiceUuid(new ParcelUuid(NUS)).build();
            advertiser.startAdvertising(settings, data, advertisement);
            final AdvertiseCallback pending = advertisement;
            output.postDelayed(() -> {
                if (attempt == generation && advertisement == pending && !advertisingConfirmed)
                    fail("Advertising callback timed out", -1);
            }, 8000);
        } catch (RuntimeException e) {
            report("FAIL: advertising threw " + e.getClass().getSimpleName() + ": " + e.getMessage());
            stopProbe();
        }
    }

    private void fail(String stage, int status) {
        report("FAIL: " + stage + " (status " + status + ")");
        stopProbe();
    }

    private void stopProbe() {
        generation++;
        advertisingConfirmed = false;
        if (advertiser != null && advertisement != null) {
            try { advertiser.stopAdvertising(advertisement); }
            catch (RuntimeException e) { report("Stop advertising failed: " + e.getMessage()); }
        }
        advertisement = null;
        advertiser = null;
        if (server != null) {
            try { server.close(); }
            catch (RuntimeException e) { report("Close GATT server failed: " + e.getMessage()); }
            server = null;
        }
        if (lease != null) lease.release();
    }

    @Override protected void onStop() {
        stopProbe();
        report("Activity stopped; restart probe to advertise again.");
        super.onStop();
    }
}
