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
import io.karoomedia.protocol.MusicUi;
import android.view.WindowInsetsController;
import java.util.Locale;

public final class PhoneProbeActivity extends Activity {
    private static final String[] BLE_PERMISSIONS={Manifest.permission.BLUETOOTH_CONNECT,Manifest.permission.BLUETOOTH_ADVERTISE};
    private final Handler handler=new Handler(Looper.getMainLooper());
    private Button ride,pair,access,nearby,notifications,diagnostic;
    private TextView status,remaining,output;
    private ProgressBar searching;
    private boolean lastBusy,lastConnected,buttonStyled;
    private Spinner timeout,limit;
    private LinearLayout advanced;
    private PairingUi pairing;
    private final Runnable update=new Runnable(){
        @Override public void run(){refresh();handler.postDelayed(this,1000);}
    };
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView label(LinearLayout parent,String value,int size){
        return MusicUi.label(parent,value,size);
    }
    private Button button(LinearLayout parent,String name,Runnable click){
        Button b=new Button(this);b.setText(name);b.setOnClickListener(v->click.run());
        MusicUi.button(b,false,MusicUi.TEAL);MusicUi.addButton(parent,b);return b;
    }
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
        getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
        ScrollView scroll=new ScrollView(this);scroll.setBackgroundColor(MusicUi.BG);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);
        root.setOnApplyWindowInsetsListener((view,insets)->{
            Insets safe=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            view.setPadding(safe.left+dp(20),safe.top+dp(24),safe.right+dp(20),safe.bottom+dp(24));
            return insets;
        });
        scroll.addView(root);setContentView(scroll);
        MusicUi.header(root,R.drawable.ic_karoo_music,"Karoo Music","Ride companion");
        LinearLayout session=MusicUi.card(root);
        status=label(session,"Inactive",22);
        searching=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        searching.setIndeterminate(true);searching.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(MusicUi.TEAL));
        session.addView(searching,new LinearLayout.LayoutParams(-1,dp(5)));searching.setVisibility(View.GONE);
        remaining=label(session,"",14);
        ride=button(session,"Start ride connection",()->{
            if(PhoneAvailability.busy())PhoneAvailability.stop(this);else startRide();
            refresh();
        });
        LinearLayout settings=MusicUi.card(root);
        label(settings,"Connection settings",18);
        pairing=new PairingUi(this,PhoneAvailability::busy,
                ()->startActivity(new Intent(this,PairingScanActivity.class)));
        pair=button(settings,"Pair with Karoo",()->{
            if(PairingStore.exists(this))pairing.delete(()->PhoneAvailability.stopForPairing(this));
            else pairing.open(false);
        });
        access=button(settings,"Grant media access",()->startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        nearby=button(settings,"Grant Nearby devices access",()->requestPermissions(BLE_PERMISSIONS,1));
        notifications=button(settings,"Allow ride notification",()->{
            if(Build.VERSION.SDK_INT>=33)requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},2);
        });
        label(settings,"Disconnected timeout",15);
        timeout=spinner(settings,PhoneAvailability.TIMEOUTS,PhoneAvailability.timeoutMinutes(this)," min",true);
        label(settings,"Maximum session",15);
        limit=spinner(settings,PhoneAvailability.LIMITS,PhoneAvailability.limitHours(this)," h",false);
        label(root,"Quick Settings: add Karoo Music, then tap to start or stop. Long-press to open this screen. Ride sessions continue with your phone locked.",14);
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
        root.requestApplyInsets();
        // Android 14 can throw if Window.getInsetsController() is called before
        // its decor exists. The theme supplies the initial bar appearance; use
        // the attached content view to reassert it once the window is ready.
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
            @Override public void onViewAttachedToWindow(View v){applyBarAppearance(v);}
            @Override public void onViewDetachedFromWindow(View v){}
        });
        if(root.isAttachedToWindow())applyBarAppearance(root);
        refresh();
    }
    private void applyBarAppearance(View view){
        if(!view.isAttachedToWindow())return;
        WindowInsetsController controller=view.getWindowInsetsController();
        if(controller==null)return;
        int flags=WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                |WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        controller.setSystemBarsAppearance(flags,flags);
    }
    @Override public void onWindowFocusChanged(boolean hasFocus){
        super.onWindowFocusChanged(hasFocus);
        if(hasFocus)applyBarAppearance(getWindow().getDecorView());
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
        if(!PhoneAvailability.start(this))Toast.makeText(this,PhoneAvailability.error(),Toast.LENGTH_LONG).show();
    }
    private void refresh(){
        boolean running=PhoneBridgeService.running,saved=PairingStore.exists(this),busy=PhoneAvailability.busy();
        boolean connected=running&&PhoneBridgeService.connected&&!PhoneAvailability.stopping();
        String state=PhoneAvailability.stopping()?"Stopping…":PhoneAvailability.starting()?"Starting…":
                connected?"Connected":running?"Searching for Karoo…":"Inactive";
        status.setText(state);status.setTextColor(connected?MusicUi.TEAL:MusicUi.INK);
        searching.setVisibility(busy&&!connected&&!PhoneAvailability.stopping()?View.VISIBLE:View.GONE);
        pair.setText(saved?"Delete pairing":"Pair with Karoo");
        long ms=Math.max(0,PhoneBridgeService.deadline-SystemClock.elapsedRealtime());
        if(running&&PhoneBridgeService.deadline>0){
            long seconds=(ms+999)/1000;
            remaining.setText((PhoneBridgeService.connected?"Maximum session remaining: ":"Stops if not connected in: ")+
                    String.format(Locale.ROOT,"%d:%02d:%02d",seconds/3600,(seconds/60)%60,seconds%60));
        }else remaining.setText(!PhoneAvailability.error().isEmpty()?PhoneAvailability.error():
                PhoneAvailability.starting()?"Starting ride connection":PhoneBridgeService.status.startsWith("FAIL:")?PhoneBridgeService.status:
                PhoneBridgeService.status.equals("Ride connection timed out")?"Previous session stopped automatically":"No background advertising while inactive.");
        ride.setText(busy?"Stop ride connection":"Start ride connection");
        if(!buttonStyled||busy!=lastBusy||connected!=lastConnected){
            MusicUi.button(ride,true,busy?MusicUi.STOP:MusicUi.TEAL);buttonStyled=true;lastBusy=busy;lastConnected=connected;
        }
        pair.setEnabled(saved||!busy);timeout.setEnabled(!busy);limit.setEnabled(!busy);diagnostic.setEnabled(!busy);
        access.setVisibility(getSystemService(NotificationManager.class).isNotificationListenerAccessGranted(MediaAccess.component(this))?View.GONE:View.VISIBLE);
        nearby.setVisibility(checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)==PackageManager.PERMISSION_GRANTED&&
                checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE)==PackageManager.PERMISSION_GRANTED?View.GONE:View.VISIBLE);
        notifications.setVisibility(Build.VERSION.SDK_INT>=33&&checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED?View.VISIBLE:View.GONE);
        if(advanced.getVisibility()==View.VISIBLE)output.setText(PhoneBridgeService.messages());
    }
    @Override protected void onResume(){super.onResume();handler.removeCallbacks(update);handler.post(update);}
    @Override protected void onPause(){handler.removeCallbacks(update);if(pairing!=null)pairing.close();super.onPause();}
}
