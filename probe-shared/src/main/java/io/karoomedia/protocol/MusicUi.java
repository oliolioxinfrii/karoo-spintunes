package io.karoomedia.protocol;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.*;

/** Shared, native rider-settings styling; the ride renderer remains monochrome. */
public final class MusicUi {
    public static final int BG=0xfff3f6f5, CARD=0xffffffff, INK=0xff132b2a,
            MUTED=0xff526967, TEAL=0xff116a63, BORDER=0xffdae5e3, STOP=0xffa23d3d;
    private MusicUi(){}
    public static int dp(Context c,int n){return Math.round(n*c.getResources().getDisplayMetrics().density);}
    public static GradientDrawable shape(Context c,int color,int radius){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(c,radius));return d;
    }
    public static void button(Button b,boolean primary,int accent){
        Context c=b.getContext();
        int bg=primary?accent:0xffe8efee;
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22808888),shape(c,bg,13),null));
        b.setTextColor(new ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},
                new int[]{0xff91a09e,primary?Color.WHITE:INK}));
        b.setAllCaps(false);b.setTextSize(15);b.setMinHeight(dp(c,48));b.setMinimumHeight(dp(c,48));
        b.setPadding(dp(c,16),dp(c,11),dp(c,16),dp(c,11));
    }
    public static void addButton(LinearLayout parent,Button b){
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.setMargins(0,dp(parent.getContext(),4),0,dp(parent.getContext(),4));parent.addView(b,lp);
    }
    public static LinearLayout card(LinearLayout parent){
        Context c=parent.getContext();LinearLayout box=new LinearLayout(c);box.setOrientation(LinearLayout.VERTICAL);
        int pad=dp(c,16);box.setPadding(pad,pad,pad,pad);GradientDrawable bg=shape(c,CARD,18);
        bg.setStroke(dp(c,1),BORDER);box.setBackground(bg);
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.setMargins(0,dp(c,6),0,dp(c,10));parent.addView(box,lp);return box;
    }
    public static TextView label(LinearLayout parent,String text,int size){
        Context c=parent.getContext();TextView t=new TextView(c);t.setText(text);t.setTextSize(size);
        t.setTextColor(size>=17?INK:MUTED);if(size>=17)t.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        t.setPadding(0,dp(c,5),0,dp(c,5));parent.addView(t);return t;
    }
    public static void header(LinearLayout parent,int icon,String title,String subtitle){
        Context c=parent.getContext();LinearLayout row=new LinearLayout(c);row.setOrientation(LinearLayout.HORIZONTAL);row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView image=new ImageView(c);image.setImageResource(icon);image.setContentDescription(null);row.addView(image,new LinearLayout.LayoutParams(dp(c,54),dp(c,54)));
        LinearLayout words=new LinearLayout(c);words.setOrientation(LinearLayout.VERTICAL);words.setPadding(dp(c,14),0,0,0);
        label(words,title,24);label(words,subtitle,13);row.addView(words,new LinearLayout.LayoutParams(0,-2,1));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(c,16);parent.addView(row,lp);
    }
}
