package bd.phm.pocket;

final class Policy {
    static final String MAC="(?:[0-9a-f][02468ace]:)(?:[0-9a-f]{2}:){4}[0-9a-f]{2}";
    static void check(boolean ok,String message) {
        if (!ok) throw new IllegalArgumentException(message);
    }
    static int rate(long n) {
        check(n==0 || (n>=10 && n<=100000),"Rates must be 0 or 10–100000 Kbps");
        return (int)n;
    }
    static boolean exhausted(long quota,boolean both,long down,long up) {
        return quota>0 && (down>=quota || (both && up>=quota-down));
    }
    static long delta(long current,long previous) {
        check(current>=previous && previous>=0,"Traffic counter went backwards");
        return current-previous;
    }
    static String rule(String mac,int down,int up,boolean blocked) {
        check(mac.matches(MAC) && !mac.equals("00:00:00:00:00:00"),"Invalid MAC");
        return " "+mac+" "+rate(down)+" "+rate(up)+" "+(blocked?"1":"0");
    }
}
