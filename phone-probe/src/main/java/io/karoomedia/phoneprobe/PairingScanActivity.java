package io.karoomedia.phoneprobe;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.graphics.Insets;
import android.os.Bundle;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Toast;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.ResultPoint;
import com.journeyapps.barcodescanner.BarcodeCallback;
import com.journeyapps.barcodescanner.BarcodeResult;
import com.journeyapps.barcodescanner.DecoratedBarcodeView;
import com.journeyapps.barcodescanner.DefaultDecoderFactory;
import io.karoomedia.protocol.PairingCode;
import io.karoomedia.protocol.PairingStore;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Non-exported local scanner; never returns the credential in an Intent. */
public final class PairingScanActivity extends Activity {
    private static final int CAMERA_PERMISSION=31;
    private DecoratedBarcodeView scanner;
    private boolean resumed, cameraActive, askedPermission, saving;
    private byte[] pending;
    private AlertDialog confirm;
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        if(PhoneBridgeService.running||PairingStore.exists(this)){finish();return;}
        LinearLayout layout=new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setOnApplyWindowInsetsListener((v,insets)->{
            Insets safe=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout());
            v.setPadding(safe.left,safe.top,safe.right,safe.bottom);return insets;
        });
        scanner=new DecoratedBarcodeView(this);
        scanner.setSaveEnabled(false);
        scanner.getBarcodeView().setDecoderFactory(new DefaultDecoderFactory(Collections.singletonList(BarcodeFormat.QR_CODE)));
        scanner.setStatusText("Scan the pairing QR code on Karoo");
        layout.addView(scanner,new LinearLayout.LayoutParams(-1,0,1));
        Button cancel=new Button(this);cancel.setText("Cancel");cancel.setOnClickListener(v->finish());
        layout.addView(cancel);setContentView(layout);layout.requestApplyInsets();
    }
    private final BarcodeCallback callback=new BarcodeCallback(){
        @Override public void barcodeResult(BarcodeResult result){
            if(!resumed||!cameraActive||pending!=null||saving||isFinishing())return;
            try{
                pending=PairingCode.parseQr(result.getText());
            }catch(IllegalArgumentException e){
                scanner.setStatusText("Not a Karoo music pairing QR code. Try again.");return;
            }
            stopCamera();
            confirm=new AlertDialog.Builder(PairingScanActivity.this)
                    .setTitle("Save pairing?")
                    .setMessage("Save the credential from the QR code and connect to verify it.")
                    .setNegativeButton("Scan again",null)
                    .setPositiveButton("Save",(d,w)->savePairing()).create();
            confirm.setOnDismissListener(d->{
                confirm=null;clearPending();
                if(!saving&&resumed&&!isFinishing())startCamera();
            });
            if(confirm.getWindow()!=null)confirm.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            confirm.show();
        }
        @Override public void possibleResultPoints(List<ResultPoint> points){}
    };
    private void savePairing(){
        saving=true;
        try{
            if(PhoneBridgeService.running||PairingStore.exists(this)||pending==null)
                throw new IllegalStateException("Pairing state changed");
            PairingStore.saveNew(this,pending);
            Toast.makeText(this,"Credential saved. Connect to verify pairing.",Toast.LENGTH_LONG).show();
        }catch(Exception e){
            Toast.makeText(this,"Pairing storage error ("+e.getClass().getSimpleName()+").",Toast.LENGTH_LONG).show();
        }finally{clearPending();finish();}
    }
    private void clearPending(){if(pending!=null){Arrays.fill(pending,(byte)0);pending=null;}}
    private void startCamera(){
        if(scanner==null||cameraActive||!resumed||saving||confirm!=null||isFinishing())return;
        if(checkSelfPermission(Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)return;
        try{
            cameraActive=true;scanner.setStatusText("Scan the pairing QR code on Karoo");
            scanner.decodeContinuous(callback);scanner.resume();
        }catch(RuntimeException e){
            stopCamera();Toast.makeText(this,"Camera unavailable. Try again or use manual entry.",Toast.LENGTH_LONG).show();finish();
        }
    }
    private void stopCamera(){if(scanner!=null&&cameraActive){cameraActive=false;scanner.pause();}}
    @Override protected void onResume(){
        super.onResume();resumed=true;
        if(scanner==null||isFinishing())return;
        if(checkSelfPermission(Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED)startCamera();
        else if(!askedPermission){askedPermission=true;requestPermissions(new String[]{Manifest.permission.CAMERA},CAMERA_PERMISSION);}
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results){
        super.onRequestPermissionsResult(request,permissions,results);
        if(request!=CAMERA_PERMISSION)return;
        if(results.length>0&&results[0]==PackageManager.PERMISSION_GRANTED)startCamera();
        else{Toast.makeText(this,"Camera permission required for QR pairing.",Toast.LENGTH_LONG).show();finish();}
    }
    @Override protected void onPause(){
        resumed=false;stopCamera();if(confirm!=null)confirm.dismiss();clearPending();super.onPause();
    }
}
