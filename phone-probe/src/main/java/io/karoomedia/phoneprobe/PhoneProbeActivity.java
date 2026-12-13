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
import android.widget.Spinner;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public final class PhoneProbeActivity extends Activity {
    private static final String[] BLE_PERMISSIONS = {
            Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE
    };
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Button music, diagnostic, stop;
    private Spinner dispatch;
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
        TextView label = new TextView(this);
        label.setText("Playback command method (fixed until Stop)");
        layout.addView(label);
        dispatch = new Spinner(this);
        ArrayAdapter<MediaAccess.Dispatch> methods = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, MediaAccess.Dispatch.values());
        methods.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        dispatch.setAdapter(methods);
        dispatch.setSelection(getPreferences(MODE_PRIVATE).getInt("dispatch", 0));
        layout.addView(dispatch);
        music = new Button(this);
        music.setText("Start background music remote");
        music.setOnClickListener(v -> start(true));
        layout.addView(music);
        diagnostic = new Button(this);
        diagnostic.setText("Start ADB-provisioned test");
        diagnostic.setOnClickListener(v -> start(false));
        layout.addView(diagnostic);
        stop = new Button(this);
        stop.setText("Stop");
        stop.setOnClickListener(v -> {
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
        music.setEnabled(!running);
        diagnostic.setEnabled(!running);
        stop.setEnabled(running);
        dispatch.setEnabled(!running);
        status.setText("Karoo Phone Probe v0.6 — " + (running ? "Service running" : "Service stopped"));
        String messages = PhoneBridgeService.messages();
        if (messages.isEmpty()) messages = "Provision a fresh key on both devices via WSL before starting.";
        if (!messages.contentEquals(output.getText())) output.setText(messages);
    }

    private void start(boolean musicMode) {
        if (PhoneBridgeService.running) return;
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
            MediaAccess.Dispatch method = (MediaAccess.Dispatch) dispatch.getSelectedItem();
            getPreferences(MODE_PRIVATE).edit().putInt("dispatch", method.ordinal()).apply();
            startForegroundService(new Intent(this, PhoneBridgeService.class)
                    .setAction(PhoneBridgeService.START).putExtra(PhoneBridgeService.MUSIC, musicMode)
                    .putExtra(PhoneBridgeService.DISPATCH, method.name()));
        } catch (RuntimeException e) {
            android.widget.Toast.makeText(this, "Service start failed: " + e.getClass().getSimpleName(),
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        handler.removeCallbacks(update);
        handler.post(update);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(update);
        super.onPause();
    }
}
