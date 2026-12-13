import io.karoomedia.protocol.RetryBackoff;
public final class RetryBackoffTest {
    public static void main(String[] args){
        RetryBackoff b=new RetryBackoff();
        for(long n:new long[]{5000,10000,20000,40000,60000,120000,120000})
            if(b.nextMillis()!=n)throw new AssertionError("retry delay");
        b.reset();
        if(b.nextMillis()!=5000)throw new AssertionError("reset");
        System.out.println("PASS: bounded retry delays and reset");
    }
}
