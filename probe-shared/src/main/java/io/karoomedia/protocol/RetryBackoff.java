package io.karoomedia.protocol;

/** Retry delays are bounded and reset after a healthy session. */
public final class RetryBackoff {
    private static final long[] DELAYS={5000,10000,20000,40000,60000,120000};
    private int attempt;
    public long nextMillis(){
        long delay=DELAYS[attempt];
        if(attempt<DELAYS.length-1)attempt++;
        return delay;
    }
    public void reset(){attempt=0;}
}
