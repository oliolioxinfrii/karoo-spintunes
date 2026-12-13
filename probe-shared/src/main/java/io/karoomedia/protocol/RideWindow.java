package io.karoomedia.protocol;

/** Elapsed-realtime deadlines. Unauthenticated attempts never renew a discovery window. */
public final class RideWindow {
    private final long timeout, absolute;
    private long disconnectedDeadline;
    private boolean connected;
    public RideWindow(long now,long timeout,long limit){
        if(now<0||timeout<=0||limit<=0)throw new IllegalArgumentException("ride window");
        this.timeout=timeout;absolute=now+limit;disconnectedDeadline=now+timeout;
    }
    public void connected(){connected=true;}
    public void disconnected(long now){if(connected){connected=false;disconnectedDeadline=now+timeout;}}
    public long deadline(){return connected?absolute:Math.min(absolute,disconnectedDeadline);}
    public boolean expired(long now){return now>=deadline();}
}
