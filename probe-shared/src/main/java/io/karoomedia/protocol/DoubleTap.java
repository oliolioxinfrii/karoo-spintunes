package io.karoomedia.protocol;

/** Two clicks on the same field in the same session, using monotonic milliseconds. */
public final class DoubleTap {
    private final long interval;
    private String lastField;
    private int lastSession;
    private long lastTime;
    public DoubleTap(long interval){
        if(interval<=0)throw new IllegalArgumentException("tap interval");
        this.interval=interval;
    }
    public boolean tap(String field,int session,long now){
        if(field==null||now<0)throw new IllegalArgumentException("tap");
        long gap=now-lastTime;
        if(field.equals(lastField)&&session==lastSession&&gap>=0&&gap<=interval){
            lastField=null;
            return true;
        }
        lastField=field;lastSession=session;lastTime=now;
        return false;
    }
}
