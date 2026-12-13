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

/** User-started, read-only BLE session; independent of ride-page/activity lifetime. */
public final class MusicDisplayService extends Service {
    private static final String TAG="KarooMusicDisplay";
    static final String START="start", STOP="stop";
    static volatile boolean running;
    static volatile String message="Stopped";
    private final Handler h=new Handler(Looper.getMainLooper());
    private BluetoothLease lease;
    private BluetoothLeScanner scanner;
    private ScanCallback scan;
    private BluetoothGatt gatt;
    private BluetoothGattCharacteristic auth,data;
    private byte[] key,phoneNonce,karooNonce;
    private MediaChannel channel;
    private MediaChannel.FrameReader frame;
    private boolean writeAck;
    private byte[] completedRecord;
    private String stage="";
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
    private final Runnable timeout=()->finish("FAIL: "+stage+" timed out");
    @Override public IBinder onBind(Intent i){return null;}
    @Override public int onStartCommand(Intent i,int flags,int startId){
        if(i==null||STOP.equals(i.getAction())){finish("Stopped");return START_NOT_STICKY;}
        if(!START.equals(i.getAction())){if(!running)stopSelf();return START_NOT_STICKY;}
        if(running)return START_NOT_STICKY;
        running=true;
        DisplayState.current=DisplayState.empty("Connecting");
        try{
            NotificationManager nm=getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("music_display","Music display",NotificationManager.IMPORTANCE_LOW));
            PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MusicDisplayActivity.class),PendingIntent.FLAG_UPDATE_CURRENT);
            PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,MusicDisplayService.class).setAction(STOP),PendingIntent.FLAG_UPDATE_CURRENT);
            startForeground(21,new Notification.Builder(this,"music_display").setSmallIcon(android.R.drawable.ic_media_play)
                    .setContentTitle("Karoo music display").setContentText("Read-only phone connection").setContentIntent(open)
                    .setOngoing(true).addAction(new Notification.Action.Builder(null,"Stop",stop).build()).build());
            if(checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED
                    ||Settings.Secure.getInt(getContentResolver(),Settings.Secure.LOCATION_MODE,0)==0)
                throw new IllegalStateException("Location permission/services required");
            if(!PairingStore.exists(this)){finish("FAIL: no saved pairing; use Pair / forget");return START_NOT_STICKY;}
            try{key=PairingStore.load(this);}
            catch(Exception e){finish("FAIL: saved pairing could not be loaded ("+e.getClass().getSimpleName()+")");return START_NOT_STICKY;}
            report("PASS: saved pairing credential loaded");
            lease=new BluetoothLease(this,"music-display",this::report);
            lease.acquire(this::beginScan,()->finish("Bluetooth resource failure"));
        }catch(Exception e){finish("FAIL: "+e.getClass().getSimpleName()+": "+e.getMessage());}
        return START_NOT_STICKY;
    }
    private void report(String s){message=s;Log.i(TAG,s);}
    private void arm(String s,long ms){stage=s;h.removeCallbacks(timeout);h.postDelayed(timeout,ms);}
    private void beginScan(){
        try{
            BluetoothAdapter a=getSystemService(BluetoothManager.class).getAdapter();
            scanner=a.getBluetoothLeScanner();
            if(scanner==null){finish("FAIL: scanner unavailable");return;}
            scan=new ScanCallback(){
                @Override public void onScanResult(int type,ScanResult result){h.post(()->{
                    if(scan!=this||!running||!result.isConnectable()||result.getScanRecord()==null
                            ||result.getScanRecord().getServiceUuids()==null
                            ||!result.getScanRecord().getServiceUuids().contains(new ParcelUuid(ProbeAuth.SERVICE)))return;
                    connect(result.getDevice());
                });}
                @Override public void onScanFailed(int code){h.post(()->{if(scan==this)finish("FAIL: scan status="+code);});}
            };
            scanner.startScan(Collections.emptyList(),new ScanSettings.Builder().setLegacy(true)
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setReportDelay(0).build(),scan);
            report("Scanning for companion");
            arm("scan",60000);
        }catch(RuntimeException e){finish("FAIL: scan "+e.getClass().getSimpleName());}
    }
    private boolean stopScan(){
        ScanCallback old=scan;BluetoothLeScanner s=scanner;scan=null;scanner=null;
        if(s!=null&&old!=null)try{s.stopScan(old);}catch(RuntimeException e){report("FAIL: stop scan "+e.getClass().getSimpleName());return false;}
        return true;
    }
    private void connect(BluetoothDevice d){
        if(!stopScan()){finish("FAIL: scan stop");return;}
        try{
            gatt=d.connectGatt(this,false,callback,BluetoothDevice.TRANSPORT_LE);
            if(gatt==null){finish("FAIL: connectGatt null");return;}
            arm("connect",30000);
        }catch(RuntimeException e){finish("FAIL: connect "+e.getClass().getSimpleName());}
    }
    private final BluetoothGattCallback callback=new BluetoothGattCallback(){
        @Override public void onConnectionStateChange(BluetoothGatt g,int status,int state){h.post(()->{
            if(g!=gatt)return;
            if(status!=BluetoothGatt.GATT_SUCCESS||state==BluetoothProfile.STATE_DISCONNECTED){finish("FAIL: GATT disconnected status="+status);return;}
            if(state==BluetoothProfile.STATE_CONNECTED&&"connect".equals(stage)){
                report("PASS: GATT connected");
                try{if(g.discoverServices())arm("discover",20000);else finish("FAIL: discovery rejected");}
                catch(RuntimeException e){finish("FAIL: discovery "+e.getClass().getSimpleName());}
            }
        });}
        @Override public void onServicesDiscovered(BluetoothGatt g,int status){h.post(()->{
            if(g!=gatt||!"discover".equals(stage))return;
            if(status!=BluetoothGatt.GATT_SUCCESS){finish("FAIL: discovery status="+status);return;}
            BluetoothGattService s=g.getService(ProbeAuth.SERVICE);
            auth=s==null?null:s.getCharacteristic(ProbeAuth.AUTH);data=s==null?null:s.getCharacteristic(ArtworkWire.DATA);
            if(auth==null||data==null){finish("FAIL: companion V3 missing; install both new APKs");return;}
            read(auth,"phone nonce");
        });}
        @Override public void onMtuChanged(BluetoothGatt g,int mtu,int status){h.post(()->{
            if(g!=gatt)return;
            if(!"mtu".equals(stage)){finish("FAIL: unexpected MTU change");return;}
            if(status==BluetoothGatt.GATT_SUCCESS)chunk=ArtworkWire.chunk(mtu);
            else {finish("FAIL: MTU negotiation status="+status);return;}
            report("Negotiated ATT MTU="+mtu+" chunk="+chunk);
            try{
                BluetoothGattDescriptor cccd=data.getDescriptor(ArtworkWire.CCCD);
                if(cccd==null||!g.setCharacteristicNotification(data,true)
                        ||!cccd.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                        ||!g.writeDescriptor(cccd)){
                    finish("FAIL: notification subscription rejected");return;
                }
                arm("subscribe",15000);
            }catch(RuntimeException e){finish("FAIL: subscribe "+e.getClass().getSimpleName());}
        });}
        @Override public void onDescriptorWrite(BluetoothGatt g,BluetoothGattDescriptor descriptor,int status){
            h.post(()->{
                if(g!=gatt)return;
                if(!"subscribe".equals(stage)||status!=BluetoothGatt.GATT_SUCCESS
                        ||!ArtworkWire.CCCD.equals(descriptor.getUuid())
                        ||!ArtworkWire.DATA.equals(descriptor.getCharacteristic().getUuid())){
                    finish("FAIL: notification subscription status="+status);return;
                }
                report("PASS: notification subscription");
                stage="ready";send(new byte[]{ArtworkWire.REFRESH},-1);
            });
        }
        @Override public void onCharacteristicChanged(BluetoothGatt g,BluetoothGattCharacteristic characteristic){
            byte[] raw=characteristic.getValue(); final byte[] value=raw==null?new byte[0]:raw.clone();
            h.post(()->{
                if(g!=gatt)return;
                try{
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
                if(status!=BluetoothGatt.GATT_SUCCESS){finish("FAIL: "+stage+" read status="+status);return;}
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
            if(status!=BluetoothGatt.GATT_SUCCESS){finish("FAIL: "+stage+" write status="+status);return;}
            try{
                if(ProbeAuth.AUTH.equals(c.getUuid())&&"Karoo nonce".equals(stage))read(auth,"phone proof");
                else if(ProbeAuth.AUTH.equals(c.getUuid())&&"Karoo proof".equals(stage)){
                    channel=new MediaChannel(key,phoneNonce,karooNonce,false);
                    Arrays.fill(key,(byte)0);key=phoneNonce=karooNonce=null;
                    report("PASS: saved pairing verified; mutually authenticated encrypted session");
                    if(g.requestMtu(247))arm("mtu",15000);
                    else finish("FAIL: MTU request rejected; no unverified fallback");
                }else if(ArtworkWire.DATA.equals(c.getUuid())&&"data response".equals(stage)){
                    if(writeAck)throw new IllegalStateException("duplicate write callback");
                    writeAck=true;
                    completeResponse();
                }else throw new IllegalStateException("unexpected write");
            }catch(Exception e){finish("FAIL: "+stage+" "+e.getClass().getSimpleName());}
        });}
    };
    private void read(BluetoothGattCharacteristic c,String s){
        try{if(gatt.readCharacteristic(c))arm(s,15000);else finish("FAIL: "+s+" rejected");}
        catch(RuntimeException e){finish("FAIL: "+s+" "+e.getClass().getSimpleName());}
    }
    private void write(BluetoothGattCharacteristic c,byte[] value,String s){
        try{c.setWriteType(BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
            if(c.setValue(value)&&gatt.writeCharacteristic(c))arm(s,15000);else finish("FAIL: "+s+" rejected");}
        catch(RuntimeException e){finish("FAIL: "+s+" "+e.getClass().getSimpleName());}
    }
    private void send(byte[] request,int block){
        if(!running||!"ready".equals(stage)||channel==null)return;
        h.removeCallbacks(refresh);requestedBlock=block;
        try{
            frame=new MediaChannel.FrameReader(chunk);writeAck=false;completedRecord=null;
            write(data,channel.seal(request),"data response");
        }catch(Exception e){finish("FAIL: encryption "+e.getClass().getSimpleName());}
    }
    // The first notification can arrive before the write acknowledgement.
    // Complete only once both the write and authenticated record are available.
    private void completeResponse()throws Exception{
        if(!writeAck||completedRecord==null)return;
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
        DisplayState.current=DisplayState.parse(j,decoded);
        if(++snapshots==1||snapshots%10==0)report("PASS: decrypted snapshots="+snapshots);
        if(image!=null){
            if(decoded==null&&previewBytes>0)send(new byte[]{ArtworkWire.PREVIEW},-2);
            else {
                int block=image.size()/ArtworkWire.BLOCK;
                send(ArtworkWire.request(block),block);
            }
        }else h.postDelayed(refresh,2000);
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
        DisplayState.current=DisplayState.current.withArt(decoded);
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
            DisplayState.current=DisplayState.current.withArt(decoded);
            report("PASS: artwork decoded "+decoded.getWidth()+"x"+decoded.getHeight()+" bytes="+imageBytes
                    +" ms="+(SystemClock.elapsedRealtime()-imageStarted));
        }
        h.post(refresh);
    }
    private void release(){
        h.removeCallbacksAndMessages(null);stopScan();
        BluetoothGatt old=gatt;gatt=null;
        if(old!=null)try{old.close();}catch(RuntimeException e){Log.w(TAG,"GATT close failed");}
        if(channel!=null)channel.close();channel=null;
        if(key!=null)Arrays.fill(key,(byte)0);key=phoneNonce=karooNonce=null;
        auth=data=null;frame=null;completedRecord=null;writeAck=false;image=null;decoded=null;
        imageId=previewId="";imageBytes=previewBytes=0;chunk=20;snapshots=0;stage="";covers.evictAll();
        if(lease!=null){lease.release();lease=null;}
        running=false;DisplayState.current=DisplayState.empty("Phone disconnected");
    }
    private void finish(String s){release();report(s);stopForeground(true);stopSelf();}
    @Override public void onDestroy(){if(running){release();report("Service destroyed; Bluetooth released");}stopForeground(true);super.onDestroy();}
}
