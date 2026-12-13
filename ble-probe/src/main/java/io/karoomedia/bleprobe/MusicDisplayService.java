package io.karoomedia.bleprobe;

import android.Manifest;
import android.app.*;
import android.bluetooth.*;
import android.bluetooth.le.*;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.*;
import android.provider.Settings;
import android.util.Log;
import android.util.LruCache;
import io.karoomedia.protocol.*;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import org.json.JSONObject;

/** User-started, bounded read-only BLE session; retries use fresh authentication. */
public final class MusicDisplayService extends Service {
    private static final String TAG="KarooMusicDisplay";
    static final String START="start", STOP="stop";
    static volatile boolean running;
    static volatile String message="Stopped";
    private static MusicDisplayService active;
    private RideWindow window;
    private boolean connected;
    private final Handler deadlineHandler=new Handler(Looper.getMainLooper());
    private final Runnable expire=this::checkDeadline;
    static void stopNow(){if(active!=null)active.finish("Stopped");}
    private void scheduleDeadline(){
        deadlineHandler.removeCallbacks(expire);
        if(window!=null)deadlineHandler.postDelayed(expire,
                Math.max(0,window.deadline()-SystemClock.elapsedRealtime()));
    }
    private boolean expired(){
        if(window!=null&&window.expired(SystemClock.elapsedRealtime())){
            finish("Connection timed out");return true;
        }
        return false;
    }
    private void checkDeadline(){if(running&&!expired())scheduleDeadline();}
    private void markConnected(){
        if(!connected&&window!=null){connected=true;window.connected();scheduleDeadline();}
    }
    private final Handler h=new Handler(Looper.getMainLooper());
    private BluetoothLease lease;
    private BluetoothLeScanner scanner;
    private ScanCallback scan;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic auth,data,changed;
    private ChangeSignal signal;
    private boolean dirty;
    private int signalsReceived;
    private byte[] key,phoneNonce,karooNonce;
    private MediaChannel channel;
    private MediaChannel.FrameReader frame;
    private boolean writeAck;
    private byte[] completedRecord;
    private String stage="";
    private final RetryBackoff backoff=new RetryBackoff();
    private final Runnable retryConnect=this::beginAttempt;
    private int chunk=20, snapshots, requestedBlock=-1;
    private String imageId="";
    private int imageBytes, previewBytes;
    private String previewId="";
    private ByteArrayOutputStream image;
    private Bitmap decoded;
    private final LruCache<String,Bitmap> covers=new LruCache<String,Bitmap>(8*1024*1024){
        @Override protected int sizeOf(String id,Bitmap b){return b.getAllocationByteCount();}
    };
    private long imageStarted;
    private final Runnable refresh=()->send(new byte[]{ArtworkWire.REFRESH},-1);
    private final Runnable timeout=()->retry("FAIL: "+stage+" timed out");
    @Override public IBinder onBind(Intent i){return null;}
    @Override public int onStartCommand(Intent i,int flags,int startId){
        if(i!=null&&STOP.equals(i.getAction())){
            MusicDemand.stop(this);return START_NOT_STICKY;
        }
        if(i==null){finish("Stopped");return START_NOT_STICKY;}
        if(!START.equals(i.getAction())){if(!running)stopSelf();return START_NOT_STICKY;}
        if(running)return START_NOT_STICKY;
        if(!MusicDemand.accept(i)){stopSelfResult(startId);return START_NOT_STICKY;}
        running=true;active=this;connected=false;
        window=new RideWindow(SystemClock.elapsedRealtime(),600000L,43200000L);
        DisplayState.publish(DisplayState.empty("Connecting"));
        scheduleDeadline();
        try{
            NotificationManager nm=getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("music_display","Music display",NotificationManager.IMPORTANCE_LOW));
            PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MusicDisplayActivity.class),PendingIntent.FLAG_UPDATE_CURRENT);
            PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,MusicDisplayService.class).setAction(STOP),PendingIntent.FLAG_UPDATE_CURRENT);
            startForeground(21,new Notification.Builder(this,"music_display").setSmallIcon(R.drawable.ic_music_notification)
                    .setContentTitle("Karoo music display").setContentText("Read-only phone connection").setContentIntent(open)
                    .setOngoing(true).addAction(new Notification.Action.Builder(null,"Stop",stop).build()).build());
            backoff.reset();
            beginAttempt();
        }catch(Exception e){finish("FAIL: "+e.getClass().getSimpleName()+": "+e.getMessage());}
        return START_NOT_STICKY;
    }
    private void beginAttempt(){
        if(!running||expired())return;
        stage="lease";
        if(checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED
                ||Settings.Secure.getInt(getContentResolver(),Settings.Secure.LOCATION_MODE,0)==0){
            finish("Location permission/services required");return;
        }
        if(!PairingStore.exists(this)){finish("No saved pairing; pair phone first");return;}
        try{key=PairingStore.load(this);}
        catch(Exception e){finish("FAIL: saved pairing could not be loaded ("+e.getClass().getSimpleName()+")");return;}
        DisplayState.publish(DisplayState.empty("Connecting to phone"));
        report("PASS: saved pairing credential loaded");
        try{
            lease=new BluetoothLease(this,"music-display",this::report);
            lease.acquire(this::beginScan,()->retry("Bluetooth resource failure"));
        }catch(RuntimeException e){retry("FAIL: Bluetooth lease "+e.getClass().getSimpleName());}
    }
    private void report(String s){message=s;Log.i(TAG,s);}
    private void arm(String s,long ms){stage=s;h.removeCallbacks(timeout);h.postDelayed(timeout,ms);}
    private void beginScan(){
        if(!running||expired())return;
        try{
            BluetoothAdapter a=getSystemService(BluetoothManager.class).getAdapter();
            scanner=a.getBluetoothLeScanner();
            if(scanner==null){retry("FAIL: scanner unavailable");return;}
            scan=new ScanCallback(){
                @Override public void onScanResult(int type,ScanResult result){h.post(()->{
                    if(scan!=this||!running||!result.isConnectable()||result.getScanRecord()==null
                            ||result.getScanRecord().getServiceUuids()==null
                            ||!result.getScanRecord().getServiceUuids().contains(new ParcelUuid(ProbeAuth.SERVICE)))return;
                    connect(result.getDevice());
                });}
                @Override public void onScanFailed(int code){h.post(()->{if(scan==this)retry("FAIL: scan status="+code);});}
            };
            scanner.startScan(Collections.singletonList(new ScanFilter.Builder()
                    .setServiceUuid(new ParcelUuid(ProbeAuth.SERVICE)).build()),new ScanSettings.Builder().setLegacy(true)
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setReportDelay(0).build(),scan);
            report("Scanning for companion");
            arm("scan",20000);
        }catch(RuntimeException e){retry("FAIL: scan "+e.getClass().getSimpleName());}
    }
    private boolean stopScan(){
        ScanCallback old=scan;BluetoothLeScanner s=scanner;scan=null;scanner=null;
        if(s!=null&&old!=null)try{s.stopScan(old);}catch(RuntimeException e){report("FAIL: stop scan "+e.getClass().getSimpleName());return false;}
        return true;
    }
    private void connect(BluetoothDevice d){
        if(!stopScan()){retry("FAIL: scan stop");return;}
        try{
            gatt=d.connectGatt(this,false,callback,BluetoothDevice.TRANSPORT_LE);
            if(gatt==null){retry("FAIL: connectGatt null");return;}
            arm("connect",30000);
        }catch(RuntimeException e){retry("FAIL: connect "+e.getClass().getSimpleName());}
    }
    private final BluetoothGattCallback callback=new BluetoothGattCallback(){
        @Override public void onConnectionStateChange(BluetoothGatt g,int status,int state){h.post(()->{
            if(g!=gatt)return;
            if(status!=BluetoothGatt.GATT_SUCCESS||state==BluetoothProfile.STATE_DISCONNECTED){retry("FAIL: GATT disconnected status="+status);return;}
            if(state==BluetoothProfile.STATE_CONNECTED&&"connect".equals(stage)){
                report("PASS: GATT connected");
                try{if(g.discoverServices())arm("discover",20000);else retry("FAIL: discovery rejected");}
                catch(RuntimeException e){retry("FAIL: discovery "+e.getClass().getSimpleName());}
            }
        });}
        @Override public void onServicesDiscovered(BluetoothGatt g,int status){h.post(()->{
            if(g!=gatt||!"discover".equals(stage))return;
            if(status!=BluetoothGatt.GATT_SUCCESS){retry("FAIL: discovery status="+status);return;}
            BluetoothGattService s=g.getService(ProbeAuth.SERVICE);
            auth=s==null?null:s.getCharacteristic(ProbeAuth.AUTH);data=s==null?null:s.getCharacteristic(ArtworkWire.DATA);
            changed=s==null?null:s.getCharacteristic(ArtworkWire.CHANGED);
            if(auth==null||data==null||changed==null){finish("FAIL: companion V4 missing; install both new APKs");return;}
            read(auth,"phone nonce");
        });}
        @Override public void onMtuChanged(BluetoothGatt g,int mtu,int status){h.post(()->{
            if(g!=gatt)return;
            if(!"mtu".equals(stage)){finish("FAIL: unexpected MTU change");return;}
            if(status==BluetoothGatt.GATT_SUCCESS)chunk=ArtworkWire.chunk(mtu);
            else {retry("FAIL: MTU negotiation status="+status);return;}
            report("Negotiated ATT MTU="+mtu+" chunk="+chunk);
            subscribe(data,"subscribe data");
        });}
        @Override public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor descriptor,int status){
            h.post(()->{
                if(g!=gatt)return;
                if(status!=BluetoothGatt.GATT_SUCCESS||!ArtworkWire.CCCD.equals(descriptor.getUuid())){
                    retry("FAIL: notification subscription status="+status);return;
                }
                if("subscribe data".equals(stage)&&ArtworkWire.DATA.equals(descriptor.getCharacteristic().getUuid())){
                    subscribe(changed,"subscribe changes");return;
                }
                if(!"subscribe changes".equals(stage)||!ArtworkWire.CHANGED.equals(descriptor.getCharacteristic().getUuid())){
                    finish("FAIL: unexpected notification subscription");return;
                }
                report("PASS: data and change notification subscriptions");
                stage="ready";send(new byte[]{ArtworkWire.REFRESH},-1);
            });
        }
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic characteristic){
            byte[] raw=characteristic.getValue(); final byte[] value=raw==null?new byte[0]:raw.clone();
            h.post(()->{
                if(g!=gatt)return;
                try{
                    if(ArtworkWire.CHANGED.equals(characteristic.getUuid())){
                        if(signal==null)throw new SecurityException("unexpected change hint");
                        signal.accept(value);
                        dirty=true;
                        report("PASS: media change notification "+(++signalsReceived));
                        if("ready".equals(stage)){
                            h.removeCallbacks(refresh);h.post(refresh);
                        }
                        return;
                    }
                    if(!ArtworkWire.DATA.equals(characteristic.getUuid())||!"data response".equals(stage)
                            ||frame==null||completedRecord!=null)throw new IllegalStateException("unexpected notification");
                    completedRecord=frame.add(value);
                    completeResponse();
                }catch(Exception e){finish("FAIL: notification response "+e.getClass().getSimpleName());}
            });
        }
        @Override public void onCharacteristicRead(BluetoothGatt g,BluetoothGattCharacteristic c,int status){
            byte[] v=c.getValue();final byte[] value=v==null?new byte[0]:v.clone();
            h.post(()->{
                if(g!=gatt)return;
                if(status!=BluetoothGatt.GATT_SUCCESS){retry("FAIL: "+stage+" read status="+status);return;}
                try{
                    if(ProbeAuth.AUTH.equals(c.getUuid())){
                        if(value.length!=ProbeAuth.SIZE)throw new IllegalStateException("proof size");
                        if("phone nonce".equals(stage)){phoneNonce=value;karooNonce=ProbeAuth.random();write(auth,karooNonce,"Karoo nonce");}
                        else if("phone proof".equals(stage)){
                            if(!MessageDigest.isEqual(value,ProbeAuth.proof(key,phoneNonce,karooNonce,true)))throw new SecurityException("phone proof mismatch");
                            report("PASS: phone proof verified");write(auth,ProbeAuth.proof(key,phoneNonce,karooNonce,false),"Karoo proof");
                        }else throw new IllegalStateException("unexpected auth read");
                    }else throw new IllegalStateException("unexpected read");
                }catch(Exception e){finish("FAIL: "+stage+" "+e.getClass().getSimpleName());}
            });
        }
        @Override public void onCharacteristicWrite(BluetoothGatt g,BluetoothGattCharacteristic c,int status){h.post(()->{
            if(g!=gatt)return;
            if(status!=BluetoothGatt.GATT_SUCCESS){retry("FAIL: "+stage+" write status="+status);return;}
            try{
                if(ProbeAuth.AUTH.equals(c.getUuid())&&"Karoo nonce".equals(stage))read(auth,"phone proof");
                else if(ProbeAuth.AUTH.equals(c.getUuid())&&"Karoo proof".equals(stage)){
                    channel=new MediaChannel(key,phoneNonce,karooNonce,false);
                    signal=new ChangeSignal(key,phoneNonce,karooNonce);
                    Arrays.fill(key,(byte)0);key=phoneNonce=karooNonce=null;
                    report("PASS: saved pairing verified; mutually authenticated encrypted session");
                    if(g.requestMtu(247))arm("mtu",15000);
                    else retry("FAIL: MTU request rejected; no unverified fallback");
                }else if(ArtworkWire.DATA.equals(c.getUuid())&&"data response".equals(stage)){
                    if(writeAck)throw new IllegalStateException("duplicate write callback");
                    writeAck=true;
                    completeResponse();
                }else throw new IllegalStateException("unexpected write");
            }catch(Exception e){finish("FAIL: "+stage+" "+e.getClass().getSimpleName());}
        });}
    };
    private void subscribe(BluetoothGattCharacteristic c,String name){
        try{
            BluetoothGattDescriptor d=c.getDescriptor(ArtworkWire.CCCD);
            if(d==null||!gatt.setCharacteristicNotification(c,true)
                    ||!d.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    ||!gatt.writeDescriptor(d)){
                retry("FAIL: "+name+" rejected");return;
            }
            arm(name,15000);
        }catch(RuntimeException e){retry("FAIL: "+name+" "+e.getClass().getSimpleName());}
    }
    private void read(BluetoothGattCharacteristic c,String s){
        try{if(gatt.readCharacteristic(c))arm(s,15000);else retry("FAIL: "+s+" rejected");}
        catch(RuntimeException e){retry("FAIL: "+s+" "+e.getClass().getSimpleName());}
    }
    private void write(BluetoothGattCharacteristic c,byte[] value,String s){
        try{c.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            if(c.setValue(value)&&gatt.writeCharacteristic(c))arm(s,15000);else retry("FAIL: "+s+" rejected");}
        catch(RuntimeException e){retry("FAIL: "+s+" "+e.getClass().getSimpleName());}
    }
    private void send(byte[] request,int block){
        if(!running||expired()||!"ready".equals(stage)||channel==null)return;
        h.removeCallbacks(refresh);requestedBlock=block;
        if(block==-1)dirty=false;
        try{
            frame=new MediaChannel.FrameReader(chunk);writeAck=false;completedRecord=null;
            write(data,channel.seal(request),"data response");
        }catch(Exception e){finish("FAIL: encryption "+e.getClass().getSimpleName());}
    }
    // The first notification can arrive before the write acknowledgement.
    // Complete only once both the write and authenticated record are available.
    private void completeResponse()throws Exception{
        if(!running||expired()||!writeAck||completedRecord==null)return;
        byte[] plain=channel.open(completedRecord);
        completedRecord=null;frame=null;writeAck=false;
        h.removeCallbacks(timeout);stage="ready";
        if(requestedBlock==-1)handleSnapshot(plain);
        else if(requestedBlock==-2)handlePreview(plain);
        else handleBlock(plain);
    }
    private void handleSnapshot(byte[] plain)throws Exception{
        JSONObject j=new JSONObject(new String(plain,StandardCharsets.UTF_8));
        String id=j.getString("artId");int bytes=j.getInt("artBytes");
        String thumbId=j.getString("previewId");int thumbBytes=j.getInt("previewBytes");
        if(bytes<0||bytes>ArtworkWire.MAX_IMAGE||(bytes==0?!id.isEmpty():!ArtworkWire.validId(id))
                ||thumbBytes<0||thumbBytes>ArtworkWire.PREVIEW_MAX
                ||(thumbBytes==0?!thumbId.isEmpty():!ArtworkWire.validId(thumbId))
                ||(thumbBytes>0&&(bytes==0||thumbBytes>=bytes)))
            throw new IllegalArgumentException("art descriptor");
        if(!imageId.equals(id)||imageBytes!=bytes){
            imageId=id;imageBytes=bytes;decoded=null;image=null;
            if(bytes>0){
                decoded=covers.get(id);
                if(decoded!=null)report("PASS: artwork cache hit "+decoded.getWidth()+"x"+decoded.getHeight());
                else{
                    image=new ByteArrayOutputStream(bytes);
                    imageStarted=SystemClock.elapsedRealtime();report("New artwork bytes="+bytes+" previewBytes="+thumbBytes);
                }
            }
        }
        previewBytes=thumbBytes;previewId=thumbId;
        DisplayState snapshot=DisplayState.parse(j,decoded);
        markConnected();
        DisplayState.publish(snapshot);
        backoff.reset();
        if(++snapshots==1||snapshots%10==0)report("PASS: decrypted snapshots="+snapshots);
        if(image!=null){
            if(decoded==null&&previewBytes>0)send(new byte[]{ArtworkWire.PREVIEW},-2);
            else {
                int block=image.size()/ArtworkWire.BLOCK;
                send(ArtworkWire.request(block),block);
            }
        }else h.postDelayed(refresh,dirty?0:ArtworkWire.SYNC_MS);
    }
    private static Bitmap decode(byte[] jpeg,int max)throws Exception{
        BitmapFactory.Options bounds=new BitmapFactory.Options();bounds.inJustDecodeBounds=true;
        BitmapFactory.decodeByteArray(jpeg,0,jpeg.length,bounds);
        if(bounds.outWidth<1||bounds.outHeight<1||bounds.outWidth>max||bounds.outHeight>max
                ||!"image/jpeg".equals(bounds.outMimeType))throw new IllegalArgumentException("art dimensions or format");
        Bitmap bitmap=BitmapFactory.decodeByteArray(jpeg,0,jpeg.length);
        if(bitmap==null)throw new IllegalArgumentException("art decode");
        return bitmap;
    }
    private void handlePreview(byte[] plain)throws Exception{
        if(image==null||decoded!=null||plain.length!=previewBytes||!previewId.equals(ArtworkWire.id(plain)))
            throw new SecurityException("preview mismatch");
        decoded=decode(plain,ArtworkWire.PREVIEW_DIMENSION);
        DisplayState.publish(DisplayState.current.withArt(decoded));
        report("PASS: artwork preview "+decoded.getWidth()+"x"+decoded.getHeight()+" bytes="+previewBytes
                +" ms="+(SystemClock.elapsedRealtime()-imageStarted));
        h.post(refresh);
    }
    private void handleBlock(byte[] plain)throws Exception{
        if(image==null||image.size()!=requestedBlock*ArtworkWire.BLOCK
                ||plain.length!=ArtworkWire.blockLength(imageBytes,requestedBlock))throw new IllegalArgumentException("art block");
        image.write(plain);
        if(image.size()==imageBytes){
            byte[] jpg=image.toByteArray();
            if(!imageId.equals(ArtworkWire.id(jpg)))throw new SecurityException("art digest");
            decoded=decode(jpg,ArtworkWire.MAX_DIMENSION);
            covers.put(imageId,decoded);
            image=null;
            DisplayState.publish(DisplayState.current.withArt(decoded));
            report("PASS: artwork decoded "+decoded.getWidth()+"x"+decoded.getHeight()+" bytes="+imageBytes
                    +" ms="+(SystemClock.elapsedRealtime()-imageStarted));
        }
        h.post(refresh);
    }
    private void releaseTransport(){
        h.removeCallbacksAndMessages(null);stopScan();
        BluetoothGatt old=gatt;gatt=null;
        if(old!=null){
            try{old.disconnect();}catch(RuntimeException e){Log.w(TAG,"GATT disconnect failed");}
            try{old.close();}catch(RuntimeException e){Log.w(TAG,"GATT close failed");}
        }
        if(channel!=null)channel.close();channel=null;
        if(signal!=null)signal.close();signal=null;dirty=false;signalsReceived=0;
        if(key!=null)Arrays.fill(key,(byte)0);key=phoneNonce=karooNonce=null;
        auth=data=changed=null;frame=null;completedRecord=null;writeAck=false;image=null;decoded=null;
        imageId=previewId="";imageBytes=previewBytes=0;chunk=20;snapshots=0;stage="";
        if(lease!=null){lease.release();lease=null;}
    }
    private void retry(String reason){
        if(!running||"backoff".equals(stage)||expired())return;
        if(connected){connected=false;window.disconnected(SystemClock.elapsedRealtime());scheduleDeadline();}
        releaseTransport();
        long delay=backoff.nextMillis();
        stage="backoff";
        DisplayState.publish(DisplayState.empty("Phone unavailable"));
        report(reason+"; retry in "+(delay/1000)+" s");
        h.postDelayed(retryConnect,delay);
    }
    private void release(){
        running=false;active=null;connected=false;window=null;deadlineHandler.removeCallbacks(expire);
        MusicDemand.ended();releaseTransport();covers.evictAll();
        DisplayState.publish(DisplayState.empty("Tap to connect"));
    }
    private void finish(String s){report(s);release();stopForeground(true);stopSelf();}
    @Override public void onDestroy(){if(running){release();report("Service destroyed; Bluetooth released");}stopForeground(true);super.onDestroy();}
}
