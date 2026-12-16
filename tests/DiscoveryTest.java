public class DiscoveryTest {
    public static void main(String[] args) {
        String wifi = "mApInterfaceName: softap7";
        String state = "usb0 - TetheredState - lastError = 0\nsoftap7 - TetheredState - lastError = 0\n"
            + "Current upstream interface(s): [mobile3]\n";
        assert Inspect.hotspot(wifi,state).equals("softap7");
        String active = wifi + "\ngetConnectedClientList().size(): 3\n";
        String idle = "mApInterfaceName: null\ngetConnectedClientList().size(): 0\n";
        for (String dump : new String[]{active + idle, idle + active}) {
            assert Inspect.stationCount(dump, Inspect.hotspot(dump, state)) == 3;
        }
        assert Inspect.upstream(state).equals("mobile3");
        String mac = "02:00:00:00:00:01";
        String entry = "downstream: 9 (ap), client: /192.0.2.1 ("+mac+")";
        String neigh = "192.0.2.1 dev softap7 lladdr "+mac+" REACHABLE";
        assert Inspect.candidates(entry,neigh,"softap7","9").size() == 1;
        assert Inspect.candidates(entry,neigh,"softap7","8").isEmpty();
        assert Inspect.candidates(entry,neigh,"usb0","9").isEmpty();
        assert Inspect.candidates(entry,neigh.replace("REACHABLE","FAILED"),"softap7","9").isEmpty();
        assert Inspect.candidates(entry,neigh.replace("192.0.2.1","192.0.2.2"),"softap7","9").isEmpty();
        try {
            Inspect.hotspot(wifi,state.replace("softap7","other"));
            throw new AssertionError();
        } catch (IllegalStateException expected) {}
        try {
            Inspect.upstream(state.replace("mobile3","mobile3, mobile4"));
            throw new AssertionError();
        } catch (IllegalStateException expected) {}
        long[] bytes = Inspect.counters("softap7: 200 0 0 0 0 0 0 0 9000000000 0 0 0 0 0 0 0","softap7");
        assert bytes[0] == 9000000000L && bytes[1] == 200;
        System.out.println("Discovery checks passed");
    }
}
