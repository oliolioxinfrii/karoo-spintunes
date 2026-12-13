package io.karoomedia.bleprobe;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.*;
import android.view.View;
import android.widget.*;
import io.karoomedia.protocol.PairingStore;
import io.karoomedia.protocol.PairingUi;
import io.karoomedia.protocol.MusicUi;

/** Rider-facing setup; the ride field itself never contains debug output or controls. */
public final class MusicDisplayActivity extends Activity {
    private final Handler h=new Handler(Looper.getMainLooper());
    private TextView status,connectionHint,details;
    private Button pair,connect,qr;
    private Switch theme;
    private Spinner size;
    private ImageView preview;
    private LinearLayout advanced;
    private PairingUi pairing;
    private boolean connectAfterPermission,styled,lastBusy;
    private DisplayState last;
    private int lastSize=-1;
    private boolean lastTheme,lastStale;
    private long lastTick=Long.MIN_VALUE;
    private final int[][] dimensions={{240,240},{480,120},{480,240},{480,360},{480,720}};
    private final Runnable update=new Runnable(){
        @Override public void run(){render();h.postDelayed(this,1100);}
    };
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private TextView label(LinearLayout l,String text,int size){
        return MusicUi.label(l,text,size);
    }
    private Button button(LinearLayout l,String text,Runnable action){
        Button b=new Button(this);b.setText(text);b.setOnClickListener(v->action.run());
        MusicUi.button(b,false,MusicUi.TEAL);MusicUi.addButton(l,b);return b;
    }
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        ScrollView scroll=new ScrollView(this);scroll.setBackgroundColor(MusicUi.BG);LinearLayout layout=new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);layout.setPadding(dp(16),dp(12),dp(16),dp(16));
        scroll.addView(layout);setContentView(scroll);
        MusicUi.header(layout,R.drawable.ic_karoo_music,"Karoo Music","Music display");
        LinearLayout connection=MusicUi.card(layout);
        status=label(connection,"",18);
        connectionHint=label(connection,"",13);
        pairing=new PairingUi(this,MusicDemand::busy);
        connect=button(connection,"Connect",()->{
            if(MusicDemand.busy())MusicDemand.stop(this);else startConnection();
            render();
        });
        pair=button(connection,"Pair phone",()->{
            if(PairingStore.exists(this))pairing.delete(()->MusicDemand.stop(this));
            else pairing.open(true);
        });
        qr=button(connection,"Show pairing QR code",()->pairing.showSavedCode());
        LinearLayout display=MusicUi.card(layout);label(display,"Display",18);
        theme=new Switch(this);theme.setText("Dark ride theme");theme.setChecked(getSharedPreferences("music_display",MODE_PRIVATE).getBoolean("dark",false));
        theme.setOnCheckedChangeListener((v,on)->{getSharedPreferences("music_display",MODE_PRIVATE).edit().putBoolean("dark",on).apply();render();});
        display.addView(theme);
        label(layout,"Start Karoo Music on your phone, then connect here or tap the inactive ride field. Disconnect using this screen or by double-tapping the active ride field. Saved pairing is retained.",14);
        advanced=new LinearLayout(this);advanced.setOrientation(LinearLayout.VERTICAL);
        button(layout,"Preview & diagnostics",()->{
            boolean show=advanced.getVisibility()!=View.VISIBLE;
            advanced.setVisibility(show?View.VISIBLE:View.GONE);
            if(show){last=null;render();}
        });
        layout.addView(advanced);advanced.setVisibility(View.GONE);
        details=label(advanced,"",12);
        size=new Spinner(this);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,
                new String[]{"Small square","Compact wide","Medium wide","Half page","Full page"});
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);size.setAdapter(a);size.setSelection(4);advanced.addView(size);
        preview=new ImageView(this);preview.setScaleType(ImageView.ScaleType.FIT_CENTER);preview.setAdjustViewBounds(true);
        advanced.addView(preview,new LinearLayout.LayoutParams(-1,dp(320)));
        size.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            @Override public void onItemSelected(AdapterView<?> p,View v,int pos,long id){render();}
            @Override public void onNothingSelected(AdapterView<?> p){}
        });
        button(advanced,"Open BLE diagnostics",()->startActivity(new Intent(this,ProbeActivity.class)));
        render();
    }
    private void render(){
        if(preview==null)return;
        boolean busy=MusicDemand.busy(),saved=PairingStore.exists(this);
        DisplayState state=DisplayState.current;
        boolean connected=busy&&state.received>0&&!state.stale();
        status.setText((saved?"Pairing saved":"Not paired")+"\n"+(connected?"Connected":busy?state.friendlyStatus():"Inactive"));
        status.setTextColor(connected?MusicUi.TEAL:MusicUi.INK);
        String msg=MusicDisplayService.message;
        connectionHint.setText(connected?(state.idle()?"No music playing":"Receiving music information"):
                busy?"Searching stops after 10 minutes without a connection":
                msg.equals("Connection timed out")?"Previous connection timed out":
                msg.startsWith("FAIL:")?msg:"Bluetooth search is off.");
        if(!styled||lastBusy!=busy){
            MusicUi.button(connect,true,busy?MusicUi.STOP:MusicUi.TEAL);styled=true;lastBusy=busy;
        }
        pair.setText(saved?"Delete pairing":"Pair phone");
        qr.setVisibility(saved?View.VISIBLE:View.GONE);
        qr.setEnabled(!busy);
        connect.setText(busy?"Disconnect":"Connect");
        if(advanced.getVisibility()!=View.VISIBLE)return;
        details.setText(MusicDisplayService.message);
        int n=Math.max(0,size.getSelectedItemPosition());
        MusicFieldRenderer.Kind kind=MusicFieldRenderer.Kind.values()[n];
        boolean dark=theme.isChecked(),stale=state.stale();long tick=state.progressTick(kind);
        if(state!=last||n!=lastSize||dark!=lastTheme||stale!=lastStale||tick!=lastTick){
            preview.setImageBitmap(MusicFieldRenderer.render(dimensions[n][0],dimensions[n][1],kind,state,dark));
            last=state;lastSize=n;lastTheme=dark;lastStale=stale;lastTick=tick;
        }
    }
    private void startConnection(){
        if(!PairingStore.exists(this)){pairing.open(true);return;}
        if(checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED){
            connectAfterPermission=true;
            requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION},1);return;
        }
        if(!MusicDemand.start(this)){
            String missing=MusicDemand.prerequisite(this);
            Toast.makeText(this,missing!=null?missing:"Could not start connection",Toast.LENGTH_LONG).show();
        }
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){
        super.onRequestPermissionsResult(request,permissions,results);
        if(request==1&&connectAfterPermission){
            connectAfterPermission=false;
            if(results.length>0&&results[0]==PackageManager.PERMISSION_GRANTED)startConnection();
        }
    }
    @Override protected void onResume(){super.onResume();h.removeCallbacks(update);h.post(update);}
    @Override protected void onPause(){
        h.removeCallbacks(update);if(pairing!=null)pairing.close();
        super.onPause();
    }
}
