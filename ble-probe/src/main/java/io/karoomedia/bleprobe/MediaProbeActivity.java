package io.karoomedia.bleprobe;

import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.*;
import android.os.Bundle;
import android.util.Log;
import android.view.WindowManager;
import android.widget.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.*;

public final class MediaProbeActivity extends Activity {
    private static final String TAG = "KarooBleProbe";
    private static final int[] IDS = {0x2b93,0x2b97,0x2b98,0x2b99,0x2ba3,0x2ba5};
    private static final String[] NAMES = {"Player","Title","Duration","Position","State","Opcodes"};
    private BluetoothGatt gatt;
    private BluetoothLease lease;
    private BluetoothGattService service;
    private TextView output;
    private Button read, play, pause;
    private int index, mask;
    private boolean stateKnown;
    private String stage;
    private long epoch;
    private static UUID uuid(int id) {
        return UUID.fromString(String.format(Locale.ROOT,"0000%04x-0000-1000-8000-00805f9b34fb",id));
    }
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        Button choose = button("Choose bonded phone", () -> choose());
        read = button("Read media state", () -> startReads());
        play = button("Play", () -> command(1));
        pause = button("Pause", () -> command(2));
        layout.addView(choose); layout.addView(read);
        LinearLayout row = new LinearLayout(this);
        row.addView(play,new LinearLayout.LayoutParams(0,-2,1));
        row.addView(pause,new LinearLayout.LayoutParams(0,-2,1));
        layout.addView(row);
        layout.addView(button("Close connection", () -> { close(); report("Closed"); }));
        output = new TextView(this);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(output);
        layout.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(layout);
        lease = new BluetoothLease(this, "gmcs-probe", this::report);
        buttons();
        report("Start music on the phone, then choose your own bonded device.");
    }
    private Button button(String title, Runnable action) {
        Button b = new Button(this);
        b.setText(title); b.setOnClickListener(v -> action.run()); return b;
    }
    private void report(String s) { Log.i(TAG,s); output.append(s+"\n"); }
    private void buttons() {
        boolean ready = gatt != null && service != null && stage == null;
        read.setEnabled(ready); play.setEnabled(ready && stateKnown && (mask&1)!=0);
        pause.setEnabled(ready && stateKnown && (mask&2)!=0);
    }
    private void begin(String name) {
        stage=name;
        long token=++epoch;
        buttons();
        output.postDelayed(() -> {
            if (epoch==token && stage!=null) fail(name+" timeout");
        },45000);
    }
    private void done() { stage=null; epoch++; }
    private void close() {
        BluetoothGatt old=gatt;
        gatt=null; service=null; mask=0; stateKnown=false; done();
        if(old!=null) old.close();
        if(lease!=null) lease.release();
        buttons();
    }
    private void fail(String s) { report("FAIL: "+s); close(); }
    private void choose() {
        close();
        lease.acquire(this::showDevices, this::close);
    }
    private void showDevices() {
        BluetoothManager manager=getSystemService(BluetoothManager.class);
        BluetoothAdapter a=manager==null?null:manager.getAdapter();
        if(a==null || !a.isEnabled()) { fail("Bluetooth unavailable"); return; }
        ArrayList<BluetoothDevice> devices=new ArrayList<>(a.getBondedDevices());
        if(devices.isEmpty()) { fail("No bonded devices visible"); return; }
        String[] names=new String[devices.size()];
        for(int i=0;i<names.length;i++) {
            BluetoothDevice d=devices.get(i);
            names[i]=String.valueOf(d.getName())+" …"+d.getAddress().substring(12);
        }
        new AlertDialog.Builder(this).setTitle("Select your phone").setItems(names,(d,i)->{
            begin("connect");
            try {
                gatt=devices.get(i).connectGatt(this,false,callback,BluetoothDevice.TRANSPORT_LE);
                if(gatt==null) fail("connectGatt returned null");
            } catch(RuntimeException e) { fail(e.toString()); }
        }).setNegativeButton("Cancel",(d,w)->close()).setOnCancelListener(d->close()).show();
    }
    private final BluetoothGattCallback callback=new BluetoothGattCallback() {
        @Override public void onConnectionStateChange(BluetoothGatt g,int status,int state) {
            runOnUiThread(()->{
                if(g!=gatt) return;
                report("Connection status="+status+" state="+state);
                if(status!=0 || state==BluetoothProfile.STATE_DISCONNECTED) fail("connection ended");
                else if(state==BluetoothProfile.STATE_CONNECTED && "connect".equals(stage)) {
                    begin("discover");
                    if(!g.discoverServices()) fail("discovery rejected");
                }
            });
        }
        @Override public void onServicesDiscovered(BluetoothGatt g,int status) {
            runOnUiThread(()->{
                if(g!=gatt || !"discover".equals(stage)) return;
                done(); report("Discovery status="+status);
                if(status!=0) { fail("discovery failed"); return; }
                for(BluetoothGattService s:g.getServices()) report("Service "+s.getUuid());
                service=g.getService(uuid(0x1849));
                if(service==null) { fail("GMCS 0x1849 absent"); return; }
                report("PASS: GMCS discovered");
                startReads();
            });
        }
        @Override public void onCharacteristicRead(BluetoothGatt g,BluetoothGattCharacteristic c,int status) {
            byte[] raw=c.getValue();
            final byte[] value=raw==null?new byte[0]:raw.clone();
            runOnUiThread(()->{
                if(g!=gatt || !"read".equals(stage) || !uuid(IDS[index]).equals(c.getUuid())) return;
                done();
                if(status!=0) report(NAMES[index]+" FAIL status="+status);
                else report(NAMES[index]+": "+decode(index,value));
                index++; nextRead();
            });
        }
        @Override public void onCharacteristicWrite(BluetoothGatt g,BluetoothGattCharacteristic c,int status) {
            runOnUiThread(()->{
                if(g!=gatt || !"write".equals(stage) || !uuid(0x2ba4).equals(c.getUuid())) return;
                done(); report("Write status="+status+" (ATT only). Check phone and read state again.");
                buttons();
            });
        }
    };
    private String decode(int i,byte[] b) {
        if(i<2) return b.length==0?"(empty)":new String(b,StandardCharsets.UTF_8);
        if(i==4) {
            if(b.length!=1 || (b[0]&255)>3) return "invalid state";
            stateKnown=true;
            return new String[]{"INACTIVE","PLAYING","PAUSED","SEEKING"}[b[0]&255];
        }
        if(b.length!=4) return "invalid length "+b.length;
        int n=ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getInt();
        if(i==5) { mask=n; return String.format(Locale.ROOT,"0x%08x",n); }
        return n==-1?"unknown":String.format(Locale.ROOT,"%.2f s",n/100.0);
    }
    private void startReads() {
        if(service==null || stage!=null) return;
        index=0; mask=0; stateKnown=false; nextRead();
    }
    private void nextRead() {
        while(index<IDS.length) {
            BluetoothGattCharacteristic c=service.getCharacteristic(uuid(IDS[index]));
            if(c==null || (c.getProperties()&BluetoothGattCharacteristic.PROPERTY_READ)==0) {
                report(NAMES[index]+" absent/not readable"); index++; continue;
            }
            begin("read"); report("Reading "+NAMES[index]+"; check phone for authorization");
            if(!gatt.readCharacteristic(c)) fail("read rejected");
            return;
        }
        report("Read sequence complete"); buttons();
    }
    private void command(int opcode) {
        if(stage!=null || service==null || !stateKnown || (mask&opcode)==0) return;
        BluetoothGattCharacteristic c=service.getCharacteristic(uuid(0x2ba4));
        if(c==null || (c.getProperties()&BluetoothGattCharacteristic.PROPERTY_WRITE)==0) {
            report("Control point has no acknowledged write"); return;
        }
        c.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
        c.setValue(new byte[]{(byte)opcode});
        begin("write"); report("Sending "+(opcode==1?"Play":"Pause"));
        if(!gatt.writeCharacteristic(c)) fail("write rejected");
    }
    @Override protected void onStop() { close(); super.onStop(); }
}
