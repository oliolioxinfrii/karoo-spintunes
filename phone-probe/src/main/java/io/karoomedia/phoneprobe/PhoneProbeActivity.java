package io.karoomedia.phoneprobe;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import io.karoomedia.protocol.PairingStore;
import io.karoomedia.protocol.PairingUi;

public final class PhoneProbeActivity extends Activity {
    private static final String[] BLE_PERMISSIONS = {
            Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE
    };
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Button music, diagnostic, stop, pair;
    private PairingUi pairing;
    private TextView status, output;
    private final Runnable update = new Runnable() {
        @Override public void run() {
            refresh();
            handler.postDelayed(this, 500);
        }
    };

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setDecorFitsSystemWindows(false);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setOnApplyWindowInsetsListener((view, windowInsets) -> {
            Insets safe = windowInsets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.systemGestures());
            view.setPadding(safe.left + dp(16), safe.top + dp(32),
                    safe.right + dp(16), safe.bottom + dp(16));
            return windowInsets;
        });
        Button access = new Button(this);
        access.setText("Grant media access");
        access.setOnClickListener(v -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        layout.addView(access);
        if (Build.VERSION.SDK_INT >= 33) {
            Button notifications = new Button(this);
            notifications.setText("Allow service notification");
            notifications.setOnClickListener(v -> {
                if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
                else status.setText("Service notification permission granted");
            });
            layout.addView(notifications);
        }
        pairing = new PairingUi(this, () -> PhoneBridgeService.running,
                () -> startActivity(new Intent(this, PairingScanActivity.class)));
        pair = new Button(this);
        pair.setText("Pair / forget");
        pair.setOnClickListener(v -> pairing.open(false));
        layout.addView(pair);
        music = new Button(this);
        music.setText("Enable automatic music display");
        music.setOnClickListener(v -> start(true));
        layout.addView(music);
        diagnostic = new Button(this);
        diagnostic.setText("Start ADB-provisioned test");
        diagnostic.setOnClickListener(v -> start(false));
        layout.addView(diagnostic);
        stop = new Button(this);
        stop.setText("Stop / disable automatic availability");
        stop.setOnClickListener(v -> {
            PhoneAvailability.setEnabled(this,false);
            stopService(new Intent(this, PhoneBridgeService.class));
        });
        layout.addView(stop);
        status = new TextView(this);
        layout.addView(status);
        output = new TextView(this);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(output);
        layout.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(layout);
        layout.requestApplyInsets();
        refresh();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void refresh() {
        boolean running = PhoneBridgeService.running;
        boolean saved = PairingStore.exists(this);
        music.setEnabled(!running && saved);
        pair.setEnabled(!running);
        diagnostic.setEnabled(!running);
        stop.setEnabled(running || PhoneAvailability.enabled(this));
        status.setText("Karoo Phone Probe v0.12 — " + (running ? "Service running" : "Service stopped")
                + "\n" + (PhoneAvailability.enabled(this) ? "Automatic availability enabled" : "Automatic availability disabled")
                + "\n" + (saved ? "Pairing credential saved" : "No saved pairing — select Pair / forget"));
        String messages = PhoneBridgeService.messages();
        if (messages.isEmpty()) messages = "Enable automatic music display once. It stays available in the background and starts after reboot/unlock. Stop disables automatic availability.";
        if (!messages.contentEquals(output.getText())) output.setText(messages);
    }

    private void start(boolean musicMode) {
        if (PhoneBridgeService.running) return;
        if (musicMode && !PairingStore.exists(this)) { pairing.open(false); return; }
        for (String permission : BLE_PERMISSIONS) {
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(BLE_PERMISSIONS, 1);
                return;
            }
        }
        if (musicMode && !getSystemService(NotificationManager.class)
                .isNotificationListenerAccessGranted(MediaAccess.component(this))) {
            android.widget.Toast.makeText(this, "Enable media access first", android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        try {
            if(musicMode)PhoneAvailability.setEnabled(this,true);
            else PhoneAvailability.setEnabled(this,false);
            startForegroundService(new Intent(this, PhoneBridgeService.class)
                    .setAction(PhoneBridgeService.START).putExtra(PhoneBridgeService.MUSIC, musicMode));
        } catch (RuntimeException e) {
            android.widget.Toast.makeText(this, "Service start failed: " + e.getClass().getSimpleName(),
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        handler.removeCallbacks(update);
        handler.post(update);
        PhoneAvailability.startIfEnabled(this);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(update);
        if (pairing != null) pairing.close();
        super.onPause();
    }
}
