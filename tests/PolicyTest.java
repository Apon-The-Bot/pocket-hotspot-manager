package bd.phm.pocket;
public class PolicyTest {
    static void rejects(Runnable r){
        try{ r.run(); throw new AssertionError("Expected rejection"); }
        catch(IllegalArgumentException expected){}
    }
    public static void main(String[] args) {
        assert Policy.delta(9000000000L,5000000000L)==4000000000L;
        rejects(()->Policy.delta(10,20));
        assert !Policy.exhausted(0,true,100000000,5000000);
        assert !Policy.exhausted(100,false,75,25);
        assert Policy.exhausted(100,true,75,25);
        assert Policy.exhausted(100,false,100,0);
        assert !Policy.exhausted(100,true,75,24);
        assert Policy.exhausted(100,true,Long.MAX_VALUE,1);
        assert Policy.rule("02:00:00:00:00:01",2000,512,false).equals(" 02:00:00:00:00:01 2000 512 0");
        assert Policy.rule("10:cc:7a:8d:be:12",0,0,true).endsWith(" 0 0 1");
        rejects(()->Policy.rule("01:00:00:00:00:01",10,10,false));
        rejects(()->Policy.rule("00:00:00:00:00:00",10,10,false));
        rejects(()->Policy.rule("02:00:00:00:00:01 x",10,10,false));
        rejects(()->Policy.rate(-1));
        rejects(()->Policy.rate(9));
        rejects(()->Policy.rate(100001));
        System.out.println("Rate, quota, identity and counter checks passed");
    }
}
