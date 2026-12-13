package io.karoomedia.bleprobe;

import android.graphics.*;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import java.util.Locale;

/** Native Canvas translation of HTML design study 02, in its 480px reference units. */
final class MusicFieldRenderer {
    enum Kind { SQUARE, COMPACT, MEDIUM, HALF, FULL }
    static Kind kind(int cols,int rows){
        if(cols<=30)return Kind.SQUARE;
        if(rows>=45)return Kind.FULL;
        if(rows>=30)return Kind.HALF;
        if(rows>=18)return Kind.MEDIUM;
        return Kind.COMPACT;
    }
    private final Canvas c;
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final int bg,fg,secondary,track,empty;
    private MusicFieldRenderer(Canvas c,boolean dark){
        this.c=c;bg=dark?0xff080808:0xffffffff;fg=dark?0xffffffff:0xff111111;
        secondary=dark?0xffc3c3c3:0xff484848;track=dark?0xff424242:0xffd8d8d8;
        empty=dark?0xff282828:0xffe6e6e6;
    }
    static Bitmap render(int width,int height,Kind kind,DisplayState s,boolean dark){
        // Bound each IPC image to < 700 KiB of RGB565 pixel storage.
        double ratio=Math.min(1d,Math.min(480d/Math.max(1,width),720d/Math.max(1,height)));
        int w=Math.max(1,(int)(width*ratio)),h=Math.max(1,(int)(height*ratio));
        Bitmap b=Bitmap.createBitmap(w,h,Bitmap.Config.RGB_565);
        Canvas canvas=new Canvas(b);MusicFieldRenderer r=new MusicFieldRenderer(canvas,dark);
        canvas.drawColor(r.bg);
        float reference=kind==Kind.SQUARE?240:480;
        canvas.scale(w/reference,w/reference);
        r.draw(reference,h*reference/w,kind,s);
        return b;
    }
    private void rect(float x,float y,float w,float h,int color){
        p.setColor(color);c.drawRect(x,y,x+Math.max(0,w),y+Math.max(0,h),p);
    }
    private void art(float x,float y,float w,float h,DisplayState s){
        if(w<=0||h<=0)return;
        if(s.art!=null&&!s.stale()){
            float scale=Math.min(w/s.art.getWidth(),h/s.art.getHeight()),aw=s.art.getWidth()*scale,ah=s.art.getHeight()*scale;
            p.setColor(Color.WHITE);
            c.drawBitmap(s.art,null,new RectF(x+(w-aw)/2,y+(h-ah)/2,x+(w+aw)/2,y+(h+ah)/2),p);
        }else if("preview".equals(s.artStatus)){
            float a=Math.min(w,h),xx=x+(w-a)/2,yy=y+(h-a)/2;
            rect(xx,yy,a,a,0xff123c42);p.setColor(0xffe4b25a);c.drawCircle(xx+.64f*a,yy+.34f*a,.27f*a,p);
            p.setColor(0xffe9e1c9);Path path=new Path();path.moveTo(xx,yy+.78f*a);path.lineTo(xx+.27f*a,yy+.41f*a);
            path.lineTo(xx+.59f*a,yy+.86f*a);path.lineTo(xx+a,yy+.48f*a);path.lineTo(xx+a,yy+a);path.lineTo(xx,yy+a);path.close();c.drawPath(path,p);
            p.setColor(0xff123c42);Path front=new Path();front.moveTo(xx,yy+.93f*a);front.lineTo(xx+.4f*a,yy+.62f*a);
            front.lineTo(xx+.72f*a,yy+a);front.lineTo(xx,yy+a);front.close();c.drawPath(front,p);
        }else{
            rect(x,y,w,h,empty);
            TextPaint tp=new TextPaint(Paint.ANTI_ALIAS_FLAG);tp.setColor(secondary);tp.setTextSize(Math.min(42,Math.min(w,h)*.25f));
            tp.setTextAlign(Paint.Align.CENTER);c.drawText(s.received==0||s.stale()?"—":"♫",x+w/2,y+h/2-(tp.ascent()+tp.descent())/2,tp);
        }
    }
    private StaticLayout text(String value,float width,float size,int color,boolean bold,int lines,boolean mono){
        TextPaint t=new TextPaint(Paint.ANTI_ALIAS_FLAG);t.setColor(color);t.setTextSize(size);
        t.setTypeface(Typeface.create(mono?"monospace":"sans-serif",bold?Typeface.BOLD:Typeface.NORMAL));
        return StaticLayout.Builder.obtain(value,0,value.length(),t,Math.max(1,(int)width))
                .setIncludePad(false).setAlignment(Layout.Alignment.ALIGN_NORMAL).setMaxLines(lines)
                .setEllipsize(TextUtils.TruncateAt.END).build();
    }
    private void drawText(StaticLayout l,float x,float y){c.save();c.translate(x,y);l.draw(c);c.restore();}
    private static String time(long ms){if(ms<0)return "--:--";long sec=ms/1000;return String.format(Locale.ROOT,"%d:%02d",sec/60,sec%60);}
    private void draw(float w,float h,Kind k,DisplayState s){
        if(s.idle()||s.received==0||s.stale()){
            String label=s.stale()?"Connection stale":s.title;
            float pad=10, size=Math.min(k==Kind.SQUARE?21:26,Math.max(12,h*.17f));
            TextPaint t=new TextPaint(Paint.ANTI_ALIAS_FLAG);t.setColor(secondary);t.setTextSize(size);
            t.setTypeface(Typeface.create("sans-serif",Typeface.NORMAL));
            StaticLayout l=StaticLayout.Builder.obtain(label,0,label.length(),t,Math.max(1,(int)(w-2*pad)))
                    .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false).setMaxLines(3)
                    .setEllipsize(TextUtils.TruncateAt.END).build();
            drawText(l,pad,Math.max(0,(h-l.getHeight())/2));
            return;
        }
        if(k==Kind.SQUARE){art(3,3,w-6,h-6,s);return;}
        boolean full=k==Kind.FULL,half=k==Kind.HALF,compact=k==Kind.COMPACT;
        float pad=full||half?12:8,gap=full||half?14:12, available=Math.max(1,h-2*pad);
        float a=full?Math.max(1,Math.min(w-2*pad,available*.66f)):
                Math.max(1,Math.min(compact?104:half?224:210,Math.min(available,w*.49f)));
        float mx=full?pad:pad+a+gap,my=full?pad+a+gap:pad;
        float mw=Math.max(1,w-mx-pad),mh=Math.max(1,full?h-my-pad:available);
        art(pad,full?pad:(h-a)/2,full?w-2*pad:a,a,s);
        String status=s.stale()?"Connection stale":s.artStatus.equals("encode_failed")?"Artwork unavailable":
                s.artId.length()>0&&s.art==null?"Loading artwork":("Playing".equals(s.state)?"":s.state);
        // Preserve the study's hierarchy, but shrink type if an actual field is shorter than assumed.
        float base=full?36:half?28:compact?24:25;
        float factor=1;
        java.util.ArrayList<StaticLayout> lines=new java.util.ArrayList<>();
        float total=0,progressHeight=0,spacing=full||half?6:4;
        boolean showProgress=!compact&&s.duration>0&&!s.stale(),showAlbum=(full||half)&&!s.album.isEmpty();
        for(int attempt=0;attempt<8;attempt++){
            lines.clear();float ts=base*factor;
            lines.add(text(s.title,mw,ts,fg,true,full||half?3:2,false));
            if(!s.artist.isEmpty())lines.add(text(s.artist,mw,(full?27:half?22:20)*factor,secondary,false,1,false));
            if(showAlbum)lines.add(text(s.album,mw,(full?22:18)*factor,secondary,false,1,false));
            if(!status.isEmpty())lines.add(text(status,mw,(full?19:compact?15:17)*factor,secondary,false,1,false));
            total=0;for(StaticLayout l:lines)total+=l.getHeight()+spacing;
            total=Math.max(0,total-spacing);
            progressHeight=showProgress?(full?21:15)*factor*1.3f+10:0;
            if(total+progressHeight<=mh||attempt==7)break;
            factor*=.87f;
        }
        float y=my+Math.max(0,(mh-total-progressHeight)/2);
        c.save();c.clipRect(mx,my,mx+mw,my+mh);
        for(StaticLayout l:lines){drawText(l,mx,y);y+=l.getHeight()+spacing;}
        if(showProgress){
            float ts=(full?21:15)*factor;String elapsed=time(s.elapsed()),duration=time(s.duration);
            StaticLayout left=text(elapsed,mw,ts,fg,false,1,true),right=text(duration,mw,ts,fg,false,1,true);
            float lw=left.getLineWidth(0),rw=right.getLineWidth(0),barW=mw-lw-rw-18;
            y+=4;drawText(left,mx,y);drawText(right,mx+mw-rw,y);
            if(barW>0){
                float bh=full?9:7,by=y+(left.getHeight()-bh)/2,bx=mx+lw+9;
                rect(bx,by,barW,bh,track);rect(bx,by,barW*Math.max(0,Math.min(1,(float)s.elapsed()/s.duration)),bh,fg);
            }
        }
        c.restore();
    }
}
