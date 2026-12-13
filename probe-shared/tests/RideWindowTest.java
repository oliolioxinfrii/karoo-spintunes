import io.karoomedia.protocol.RideWindow;
public final class RideWindowTest {
    static void check(boolean v){if(!v)throw new AssertionError("ride window");}
    public static void main(String[] args){
        RideWindow w=new RideWindow(100,600,7200);
        check(w.deadline()==700&&!w.expired(699)&&w.expired(700));
        w.disconnected(400);check(w.deadline()==700);
        w.connected();check(w.deadline()==7300&&!w.expired(700));
        w.disconnected(1000);check(w.deadline()==1600);
        w.disconnected(1500);check(w.deadline()==1600);
        w.connected();w.disconnected(7100);check(w.deadline()==7300&&w.expired(7300));
        System.out.println("PASS: initial timeout, reconnect deadline, nonrenewal, absolute limit");
    }
}
