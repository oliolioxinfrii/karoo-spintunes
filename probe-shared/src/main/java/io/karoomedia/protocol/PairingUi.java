package io.karoomedia.protocol;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.view.Gravity;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import java.util.EnumMap;
import java.util.Map;
import android.text.InputType;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.Toast;
import java.util.Arrays;
import java.util.function.BooleanSupplier;

/** Explicit local setup only. No secret in intents, logs, clipboard or saved view state. */
public final class PairingUi {
    private final Activity activity;
    private final BooleanSupplier running;
    private AlertDialog dialog;
    private final Runnable scanQr;
    public PairingUi(Activity activity,BooleanSupplier running) {
        this(activity,running,null);
    }
    public PairingUi(Activity activity,BooleanSupplier running,Runnable scanQr) {
        this.activity=activity;this.running=running;this.scanQr=scanQr;
        activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }
    public void close() {
        if(dialog!=null){dialog.dismiss();dialog=null;}
    }
    private void show(AlertDialog next) {
        close();
        dialog=next;
        if(dialog.getWindow()!=null)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.show();
    }
    private boolean idle() {
        if(!running.getAsBoolean())return true;
        notice("Stop the connection before changing pairing.");
        return false;
    }
    private void notice(String text){Toast.makeText(activity,text,Toast.LENGTH_LONG).show();}
    private void failure(Exception e) {
        // Exception messages from providers are not displayed or logged.
        notice("Pairing storage error ("+e.getClass().getSimpleName()+"). Forget pairing and retry if needed.");
    }
    public void open(boolean karoo) {
        if(!idle())return;
        if(PairingStore.exists(activity)){
            AlertDialog.Builder b=new AlertDialog.Builder(activity)
                    .setTitle("Saved pairing credential")
                    .setMessage("The devices verify the credential when connecting. Stop both music sessions before replacing it.")
                    .setNegativeButton("Cancel",null)
                    .setPositiveButton("Forget pairing",(d,w)->confirmForget());
            if(karoo)b.setNeutralButton("Show QR code",(d,w)->showCode(false));
            show(b.create());
        }else if(karoo){
            show(new AlertDialog.Builder(activity).setTitle("Pair a phone")
                    .setMessage("Generate a private pairing QR code. Scan it from the Pixel companion app; do not share it with anyone else.")
                    .setNegativeButton("Cancel",null)
                    .setPositiveButton("Generate QR code",(d,w)->showCode(true)).create());
        }else if(scanQr!=null){
            show(new AlertDialog.Builder(activity).setTitle("Pair with Karoo")
                    .setMessage("Scan the pairing QR code displayed on your Karoo.")
                    .setPositiveButton("Scan QR code",(d,w)->{if(idle())scanQr.run();})
                    .setNeutralButton("Enter manually",(d,w)->importCode())
                    .setNegativeButton("Cancel",null).create());
        }else importCode();
    }
    private void showCode(boolean create) {
        if(!idle())return;
        byte[] key=null;
        try{
            if(create){key=ProbeAuth.random();PairingStore.saveNew(activity,key);}
            else key=PairingStore.load(activity);
            // Render at integer module scale, including a four-module quiet zone.
            int edge=Math.max(120,Math.min((int)(activity.getResources().getDisplayMetrics().widthPixels*.68f),
                    Math.round(260*activity.getResources().getDisplayMetrics().density)));
            Map<EncodeHintType,Object> hints=new EnumMap<>(EncodeHintType.class);
            hints.put(EncodeHintType.MARGIN,4);
            hints.put(EncodeHintType.ERROR_CORRECTION,ErrorCorrectionLevel.M);
            BitMatrix matrix=new QRCodeWriter().encode(PairingCode.qrPayload(key),BarcodeFormat.QR_CODE,edge,edge,hints);
            int[] pixels=new int[edge*edge];
            for(int y=0;y<edge;y++)for(int x=0;x<edge;x++)
                pixels[y*edge+x]=matrix.get(x,y)?Color.BLACK:Color.WHITE;
            Bitmap bitmap=Bitmap.createBitmap(pixels,edge,edge,Bitmap.Config.ARGB_8888);
            Arrays.fill(pixels,0);
            LinearLayout panel=new LinearLayout(activity);panel.setOrientation(LinearLayout.VERTICAL);
            panel.setGravity(Gravity.CENTER_HORIZONTAL);
            ImageView qr=new ImageView(activity);qr.setImageBitmap(bitmap);qr.setScaleType(ImageView.ScaleType.CENTER);
            qr.setContentDescription("Private pairing QR code");qr.setSaveEnabled(false);
            panel.addView(qr,new LinearLayout.LayoutParams(edge,edge));
            TextView help=new TextView(activity);help.setText("On Pixel: Pair / forget → Scan QR code. Keep this QR code private.");
            help.setGravity(Gravity.CENTER);int padding=Math.round(12*activity.getResources().getDisplayMetrics().density);
            help.setPadding(padding,padding,padding,padding);panel.addView(help);
            AlertDialog next=new AlertDialog.Builder(activity).setTitle("Scan with your Pixel")
                    .setView(panel).setPositiveButton("Done",null)
                    .setNeutralButton("Manual code",(d,w)->showManualCode()).create();
            next.setOnDismissListener(d->{qr.setImageDrawable(null);bitmap.recycle();});
            show(next);
        }catch(Exception e){failure(e);}
        finally{if(key!=null)Arrays.fill(key,(byte)0);}
    }
    private void showManualCode() {
        if(!idle())return;
        byte[] key=null;
        try{
            key=PairingStore.load(activity);
            show(new AlertDialog.Builder(activity).setTitle("Manual pairing code")
                    .setMessage(PairingCode.format(key).replace("-","\n"))
                    .setPositiveButton("Done",null).create());
        }catch(Exception e){failure(e);}
        finally{if(key!=null)Arrays.fill(key,(byte)0);}
    }
    private void importCode() {
        final EditText input=new EditText(activity);
        input.setSingleLine(true);
        input.setSaveEnabled(false);
        input.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        input.setHint("32 hex digits");
        AlertDialog next=new AlertDialog.Builder(activity).setTitle("Pair with Karoo")
                .setMessage("Enter the four groups displayed on your Karoo. Hyphens and spaces are optional.")
                .setView(input).setNegativeButton("Cancel",null).setPositiveButton("Save",null).create();
        next.setOnDismissListener(d->input.setText(""));
        show(next);
        next.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            if(!idle()){next.dismiss();return;}
            byte[] key=null;
            try{
                key=PairingCode.parse(input.getText().toString());
                PairingStore.saveNew(activity,key);
                next.dismiss();
                notice("Credential saved. Connect to verify pairing.");
            }catch(IllegalArgumentException e){input.setError("Enter exactly 32 hexadecimal digits");}
            catch(Exception e){next.dismiss();failure(e);}
            finally{if(key!=null)Arrays.fill(key,(byte)0);}
        });
    }
    private void confirmForget(){
        show(new AlertDialog.Builder(activity).setTitle("Forget pairing?")
                .setMessage("Removes the credential on this device only. Forget it on the other device before pairing again. Hammerhead Bluetooth pairings are unaffected.")
                .setNegativeButton("Cancel",null).setPositiveButton("Forget",(d,w)->{
                    if(!idle())return;
                    try{PairingStore.forget(activity);notice("Pairing forgotten");}
                    catch(Exception e){failure(e);}
                }).create());
    }
}
