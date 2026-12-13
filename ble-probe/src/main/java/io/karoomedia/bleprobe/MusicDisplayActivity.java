package io.karoomedia.bleprobe;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.*;
import android.widget.*;
import io.karoomedia.protocol.PairingStore;
import io.karoomedia.protocol.PairingUi;

public final class MusicDisplayActivity extends Activity {
    private final Handler h=new Handler(Looper.getMainLooper());
    private ImageView preview;
    private TextView status;
    private Button start,stop,pair;
    private PairingUi pairing;
    private Spinner size;
    private Switch theme,automatic;
    private boolean updatingSwitch;
    private DisplayState last;
    private int lastSize=-1;
    private boolean lastTheme,lastStale;
    private long lastTick=Long.MIN_VALUE;
    private final int[][] dimensions={{240,240},{480,120},{480,240},{480,360},{480,720}};
    private final Runnable update=new Runnable(){
        @Override public void run(){
            render();h.postDelayed(this,1100);
        }
    };
    @Override public void onCreate(Bundle b){
        super.onCreate(b);
        LinearLayout layout=new LinearLayout(this);layout.setOrientation(LinearLayout.VERTICAL);
        pairing=new PairingUi(this,()->MusicDisplayService.running);
        pair=new Button(this);pair.setText("Pair / forget");
        pair.setOnClickListener(v->pairing.open(true));layout.addView(pair);
        start=new Button(this);start.setText("Connect music display");
        start.setOnClickListener(v->{
            if(!PairingStore.exists(this)){pairing.open(true);return;}
            if(checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED){
                requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION},1);return;}
            MusicDemand.manualStart(this);
        });layout.addView(start);
        stop=new Button(this);stop.setText("Stop / disable automatic connection");stop.setOnClickListener(v->MusicDemand.disable(this));layout.addView(stop);
        automatic=new Switch(this);automatic.setText("Automatic ride-field connection");
        automatic.setChecked(MusicDemand.enabled(this));
        automatic.setOnCheckedChangeListener((v,on)->{
            if(updatingSwitch)return;
            if(on&&checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED){
                updatingSwitch=true;automatic.setChecked(false);updatingSwitch=false;
                requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION},1);return;
            }
            if(on)MusicDemand.enable(this);else MusicDemand.disable(this);
        });layout.addView(automatic);
        status=new TextView(this);layout.addView(status);
        theme=new Switch(this);theme.setText("Dark ride theme");theme.setChecked(getSharedPreferences("music_display",MODE_PRIVATE).getBoolean("dark",false));
        theme.setOnCheckedChangeListener((v,on)->{getSharedPreferences("music_display",MODE_PRIVATE).edit().putBoolean("dark",on).apply();render();});
        layout.addView(theme);
        size=new Spinner(this);ArrayAdapter<String> a=new ArrayAdapter<>(this,android.R.layout.simple_spinner_item,
                new String[]{"Small square","Compact wide","Medium wide","Half page","Full page"});
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);size.setAdapter(a);size.setSelection(4);layout.addView(size);
        TextView hint=new TextView(this);hint.setText("Live native preview. Add Music display to a ride profile. With automatic connection enabled, live fields connect on demand; editor previews do not connect.");layout.addView(hint);
        preview=new ImageView(this);preview.setScaleType(ImageView.ScaleType.FIT_CENTER);preview.setAdjustViewBounds(true);
        layout.addView(preview,new LinearLayout.LayoutParams(-1,0,1));setContentView(layout);
        size.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener(){
            @Override public void onItemSelected(AdapterView<?> parent,android.view.View view,int pos,long id){render();}
            @Override public void onNothingSelected(AdapterView<?> parent){}
        });
    }
    private void render(){
        if(preview==null)return;int n=Math.max(0,size.getSelectedItemPosition());
        boolean running=MusicDisplayService.running,saved=PairingStore.exists(this);
        start.setEnabled(!running&&saved);stop.setEnabled(running||MusicDemand.enabled(this));pair.setEnabled(!running);
        updatingSwitch=true;automatic.setChecked(MusicDemand.enabled(this));updatingSwitch=false;
        status.setText((saved?"Pairing credential saved":"No saved pairing — select Pair / forget")+"\n"+MusicDisplayService.message);
        DisplayState state=DisplayState.current;MusicFieldRenderer.Kind kind=MusicFieldRenderer.Kind.values()[n];
        boolean dark=theme.isChecked(),stale=state.stale();long tick=state.progressTick(kind);
        if(state!=last||n!=lastSize||dark!=lastTheme||stale!=lastStale||tick!=lastTick){
            preview.setImageBitmap(MusicFieldRenderer.render(dimensions[n][0],dimensions[n][1],kind,state,dark));
            last=state;lastSize=n;lastTheme=dark;lastStale=stale;lastTick=tick;
        }
    }
    @Override protected void onResume(){super.onResume();h.removeCallbacks(update);h.post(update);}
    @Override protected void onPause(){h.removeCallbacks(update);if(pairing!=null)pairing.close();super.onPause();}
}
