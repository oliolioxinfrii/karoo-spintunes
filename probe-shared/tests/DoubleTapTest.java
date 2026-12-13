import io.karoomedia.protocol.DoubleTap;
public final class DoubleTapTest {
    private static void check(boolean result){if(!result)throw new AssertionError("double tap");}
    public static void main(String[] args){
        DoubleTap d=new DoubleTap(500);
        check(!d.tap("a",1,100));
        check(d.tap("a",1,600)); // inclusive limit
        check(!d.tap("a",1,650)); // consumed pair
        check(!d.tap("a",1,1151)); // too slow
        check(!d.tap("b",1,1200)); // different field
        check(!d.tap("b",2,1250)); // different session
        check(d.tap("b",2,1300));
        check(!d.tap("a",3,2000));
        check(!d.tap("a",3,1999)); // reversed clock cannot count
        check(d.tap("a",3,2200));
        System.out.println("PASS: double tap timing, pair consumption, field and session isolation");
    }
}
