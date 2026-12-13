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
import android.os.SystemClock;
import android.provider.Settings;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.*;
import io.karoomedia.protocol.PairingStore;
import io.karoomedia.protocol.PairingUi;
import java.util.Locale;

public final class PhoneProbeActivity extends Activity {
    private static final String[] BLE_PERMISSIONS={Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.BLUETOOTH_ADVERTISE};
    private final Handler handler=new Handler(Looper.getMainLooper());
    private Button ride,pair,access,nearby,notifications,diagnostic;
    private TextView status,remaining,output;
    private Spinner timeout,limit;
    private LinearLayout advanced;
    private PairingUi pairing;
    private final Runnable update=new Runnable(){
        @Override public void run(){refresh();handler.postDelayed(this,1000);}
    };
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView label(LinearLayout parent,String value,int size){
        TextView t=new TextView(this);t.setText(value);t.setTextSize(size);
        t.setPadding(0,dp(6),0,dp(6));parent.addView(t);return t;
    }
    private Button button(LinearLayout parent,String name,Runnable click){
        Button b=new Button(this);b.setText(name);b.setAllCaps(false);b.setOnClickListener(v->click.run());parent.addView(b);return b;
    }
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setDecorFitsSystemWindows(false);
        ScrollView scroll=new ScrollView(this);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        root.setOnApplyWindowInsetsListener((view,insets)->{
            Insets safe=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            view.setPadding(safe.left+dp(20),safe.top+dp(24),safe.right+dp(20),safe.bottom+dp(24));
            return insets;
        });
        scroll.addView(root);setContentView(scroll);
        label(root,"Karoo Music",26);
        status=label(root,"Inactive",18);
        remaining=label(root,"",14);
        ride=button(root,"Start ride connection",()->{
            if(PhoneBridgeService.running)PhoneAvailability.stop(this);else startRide();
        });
        label(root,"Connection settings",17);
        pairing=new PairingUi(this,()->PhoneBridgeService.running,
                ()->startActivity(new Intent(this,PairingScanActivity.class)));
        pair=button(root,"Manage pairing",()->pairing.open(false));
        access=button(root,"Grant media access",()->startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        nearby=button(root,"Grant Nearby devices access",()->requestPermissions(BLE_PERMISSIONS,1));
        notifications=button(root,"Allow ride notification",()->{
            if(Build.VERSION.SDK_INT>=33)requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},2);
        });
        label(root,"Disconnected timeout",15);
        timeout=spinner(root,PhoneAvailability.TIMEOUTS,PhoneAvailability.timeoutMinutes(this)," min",true);
        label(root,"Maximum session",15);
        limit=spinner(root,PhoneAvailability.LIMITS,PhoneAvailability.limitHours(this)," h",false);
        label(root,"Start from Quick Settings: edit the tiles and add Karoo Music. The service continues with the screen locked and stops when its time limit expires.",14);
        advanced=new LinearLayout(this);advanced.setOrientation(LinearLayout.VERTICAL);
        button(root,"Advanced diagnostics",()->advanced.setVisibility(advanced.getVisibility()==View.VISIBLE?View.GONE:View.VISIBLE));
        root.addView(advanced);advanced.setVisibility(View.GONE);
        diagnostic=button(advanced,"Start ADB-provisioned test",()->{
            if(PhoneBridgeService.running)return;
            for(String permission:BLE_PERMISSIONS)if(checkSelfPermission(permission)!=PackageManager.PERMISSION_GRANTED){
                requestPermissions(BLE_PERMISSIONS,1);return;
            }
            try{startForegroundService(new Intent(this,PhoneBridgeService.class).setAction(PhoneBridgeService.START)
                    .putExtra(PhoneBridgeService.MUSIC,false));}
            catch(RuntimeException e){Toast.makeText(this,"Diagnostic start failed",Toast.LENGTH_LONG).show();}
        });
        output=label(advanced,"",12);
        root.requestApplyInsets();refresh();
    }
    private Spinner spinner(LinearLayout parent,int[] options,int selected,String suffix,boolean idle){
        Spinner s=new Spinner(this);String[] labels=new String[options.length];int index=0;
        for(int n=0;n<options.length;n++){labels[n]=options[n]+suffix;if(options[n]==selected)index=n;}
        ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,labels);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);s.setAdapter(a);s.setSelection(index);
        s.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            @Override public void onItemSelected(AdapterView<?> p,View v,int pos,long id){
                if(idle)PhoneAvailability.setTimeout(PhoneProbeActivity.this,options[pos]);
                else PhoneAvailability.setLimit(PhoneProbeActivity.this,options[pos]);
            }
            @Override public void onNothingSelected(AdapterView<?> p){}
        });parent.addView(s);return s;
    }
    private void startRide(){
        if(!PairingStore.exists(this)){pairing.open(false);return;}
        for(String permission:BLE_PERMISSIONS)if(checkSelfPermission(permission)!=PackageManager.PERMISSION_GRANTED){
            requestPermissions(BLE_PERMISSIONS,1);return;
        }
        String missing=PhoneAvailability.prerequisite(this);
        if(missing!=null){Toast.makeText(this,missing,Toast.LENGTH_LONG).show();return;}
        if(!PhoneAvailability.start(this))Toast.makeText(this,"Could not start ride connection",Toast.LENGTH_LONG).show();
    }
    private void refresh(){
        boolean running=PhoneBridgeService.running,saved=PairingStore.exists(this);
        status.setText((saved?"Paired with Karoo":"Not paired")+"\n"+(running?PhoneBridgeService.status:"Inactive"));
        long ms=Math.max(0,PhoneBridgeService.deadline-SystemClock.elapsedRealtime());
        if(running&&PhoneBridgeService.deadline>0){
            long seconds=(ms+999)/1000;
            remaining.setText((PhoneBridgeService.connected?"Maximum session remaining: ":"Stops if not connected in: ")+
                    String.format(Locale.ROOT,"%d:%02d:%02d",seconds/3600,(seconds/60)%60,seconds%60));
        }else remaining.setText(PhoneBridgeService.status.equals("Ride connection timed out")?"Previous session stopped automatically":"No background advertising while inactive.");
        ride.setText(running?"Stop ride connection":"Start ride connection");
        pair.setEnabled(!running);timeout.setEnabled(!running);limit.setEnabled(!running);diagnostic.setEnabled(!running);
        access.setVisibility(getSystemService(NotificationManager.class).isNotificationListenerAccessGranted(MediaAccess.component(this))?View.GONE:View.VISIBLE);
        nearby.setVisibility(checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED&&
                checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE)==PackageManager.PERMISSION_GRANTED?View.GONE:View.VISIBLE);
        notifications.setVisibility(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED?View.VISIBLE:View.GONE);
        if(advanced.getVisibility()==View.VISIBLE)output.setText(PhoneBridgeService.messages());
    }
    @Override protected void onResume(){super.onResume();handler.removeCallbacks(update);handler.post(update);}
    @Override protected void onPause(){handler.removeCallbacks(update);if(pairing!=null)pairing.close();super.onPause();}
}
