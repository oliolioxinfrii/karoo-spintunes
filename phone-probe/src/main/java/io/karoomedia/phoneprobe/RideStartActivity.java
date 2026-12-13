package io.karoomedia.phoneprobe;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.TextView;
import io.karoomedia.protocol.MusicUi;

/** Visible fallback for the explicit tile tap if direct FGS launch is restricted. */
public final class RideStartActivity extends Activity {
    private boolean attempted;
    @Override protected void onCreate(Bundle saved){
        super.onCreate(saved);
        TextView label=new TextView(this);label.setGravity(Gravity.CENTER);
        label.setBackgroundColor(MusicUi.BG);label.setTextColor(MusicUi.INK);
        label.setTextSize(20);label.setText("Starting Karoo Music…");setContentView(label);
    }
    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        if(!focus||attempted||isFinishing())return;
        attempted=true;
        if(!PhoneAvailability.start(this))startActivity(new Intent(this,PhoneProbeActivity.class));
        finish();
    }
}
