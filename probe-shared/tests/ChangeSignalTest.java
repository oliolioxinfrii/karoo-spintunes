import io.karoomedia.protocol.ChangeSignal;
import java.security.GeneralSecurityException;
import java.util.Arrays;
public final class ChangeSignalTest {
    interface Attempt {void run()throws Exception;}
    static void rejects(Attempt a)throws Exception{
        try{a.run();throw new AssertionError("accepted invalid signal");}
        catch(GeneralSecurityException expected){}
    }
    public static void main(String[] args)throws Exception{
        byte[] k=new byte[16],p=new byte[16],c=new byte[16];c[0]=1;
        ChangeSignal tx=new ChangeSignal(k,p,c),rx=new ChangeSignal(k,p,c);
        byte[] first=tx.next();if(first.length!=20)throw new AssertionError("size");
        rx.accept(first);rejects(()->rx.accept(first));
        tx.next();byte[] third=tx.next();rx.accept(third);
        byte[] fourth=tx.next(),bad=fourth.clone();bad[19]^=1;
        rejects(()->rx.accept(bad));rx.accept(fourth);
        byte[] other=c.clone();other[0]=2;
        ChangeSignal fresh=new ChangeSignal(k,p,other);
        rejects(()->fresh.accept(first));rejects(()->fresh.accept(new byte[19]));
        tx.close();rejects(()->tx.next());rx.close();fresh.close();
        System.out.println("PASS: change hint authentication, sequence gaps, replay, tampering, new session");
    }
}
