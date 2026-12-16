import java.io.*;
import java.util.*;
import java.util.regex.*;
import java.util.stream.Collectors;

/** Read-only diagnostics. Run via USB with a JDK, or under Android's shell UID. */
public final class Inspect {
    private final String adb;
    Inspect(String adb) { this.adb = adb; }

    private String read(String... args) throws Exception {
        List<String> command = new ArrayList<>();
        if (adb != null) Collections.addAll(command, adb, "-d", "shell");
        Collections.addAll(command, args);
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        StringBuilder output = new StringBuilder();
        try (BufferedReader lines = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            boolean clients = false;
            while ((line = lines.readLine()) != null) {
                // Discard unrelated diagnostics, including Wi-Fi credentials and flow logs.
                if (args[0].equals("dumpsys")) {
                    String s = line.trim();
                    boolean keep = clients || s.startsWith("mApInterfaceName:") ||
                        s.startsWith("getConnectedClientList().size():") ||
                        s.matches("[A-Za-z0-9_.-]+ - TetheredState - lastError = 0") ||
                        s.startsWith("Current upstream interface(s):") ||
                        s.startsWith("mIsBpfEnabled:") || s.equals("Offload disabled");
                    clients = s.equals("Client Information:");
                    if (!keep) continue;
                }
                output.append(line).append('\n');
            }
        } catch (IOException e) {
            process.destroy();
            throw e;
        }
        if (process.waitFor() != 0) throw new IOException("Read failed: " + args[0]);
        return output.toString().trim();
    }
    static String one(String text, String pattern) {
        Matcher m = Pattern.compile(pattern, Pattern.MULTILINE).matcher(text);
        if (!m.find()) throw new IllegalStateException("Missing evidence: " + pattern);
        String result = m.group(1);
        if (m.find()) throw new IllegalStateException("Ambiguous evidence: " + pattern);
        return result;
    }
    private String prop(String key) throws Exception { return read("getprop", key); }
    void preflight() throws Exception {
        String device = prop("ro.product.device");
        String rom = prop("ro.evolution.build.version");
        String kernel = read("uname", "-r");
        System.out.println(device + " " + prop("ro.product.model") + " Android " +
            prop("ro.build.version.release") + " " + rom + "\n" + kernel);
        System.out.println("Build: " + prop("ro.build.fingerprint") +
            "\nSystem: " + prop("ro.system.build.fingerprint"));
        if (!device.equals("lavender") || !rom.equals("EvolutionX-17.0-20260817-lavender-12.1-Vanilla-Unofficial")
            || !kernel.equals("4.19.325-cip135-st19-SouthWest-NG-0.17.3-dynamic"))
            throw new IllegalStateException("Baseline changed. Repeat compatibility review.");
        System.out.println("Boot: " + prop("ro.boot.flash.locked") + " " +
            prop("ro.boot.vbmeta.device_state") + " " + prop("ro.boot.verifiedbootstate") +
            " cmdline=" + one(read("cat", "/proc/cmdline"), "\\bandroidboot.verifiedbootstate=(\\w+)") +
            " | installation HOLD");
        System.out.println("uid=" + read("id", "-u") + " SELinux=" + read("getenforce") +
            " CapEff=" + one(read("cat","/proc/self/status"), "^CapEff:\\s*(\\w+)"));
        String packages = read("pm", "list", "packages", "com.topjohnwu.magisk");
        System.out.println("Standard Magisk package visible: " +
            packages.contains("package:com.topjohnwu.magisk"));
        String tools = read("ls", "/system/bin");
        System.out.println("System directory entries (execution not guaranteed): " + Arrays.stream(tools.split("\\s+"))
            .filter(t -> t.matches("su|magisk|ip|tc|iptables|ip6tables|nft|iw|bpftool"))
            .collect(Collectors.joining(" ")));
        String config = read("zcat", "/proc/config.gz");
        for (String feature : "MODULES NET_SCH_HTB NET_SCH_CAKE IFB NET_ACT_POLICE NET_CLS_U32 NET_CLS_BPF NET_ACT_BPF NF_TABLES IP_NF_FILTER IP6_NF_FILTER".split(" ")) {
            String key = "CONFIG_" + feature;
            System.out.print(feature + "=" + (config.contains(key+"=y\n") ? "y" :
                config.contains("# "+key+" is not set") ? "n" : "?") + " ");
        }
        System.out.println();
    }

    static final String IFACE = "([a-zA-Z0-9_][a-zA-Z0-9_.-]{0,14})";
    static final String MAC = "((?:[0-9a-fA-F]{2}:){5}[0-9a-fA-F]{2})";
    static final String IP = "((?:[0-9]{1,3}\\.){3}[0-9]{1,3})";
    static String hotspot(String wifi, String tether) {
        String ap = one(wifi, "^\\s*mApInterfaceName: (?!null$)"+IFACE+"$");
        if (!Pattern.compile("(?m)^\\s*"+Pattern.quote(ap)+" - TetheredState - lastError = 0$").matcher(tether).find())
            throw new IllegalStateException("No confirmed tethered Soft AP");
        return ap;
    }
    static int stationCount(String wifi, String ap) {
        // Android can retain an inactive SoftApManager with its own zero count.
        for (String section : wifi.split("(?m)(?=^mApInterfaceName:)")) {
            if (section.startsWith("mApInterfaceName: "+ap+"\n"))
                return Integer.parseInt(one(section,
                    "^\\s*getConnectedClientList\\(\\).size\\(\\): (\\d+)$"));
        }
        throw new IllegalStateException("Missing active Soft AP statistics");
    }
    static String upstream(String tether) {
        return one(tether, "^\\s*Current upstream interface\\(s\\): \\["+IFACE+"\\]$");
    }
    static Map<String,String> candidates(String tether, String neighbors, String ap, String index) {
        Set<String> pairs = new HashSet<>();
        Matcher c = Pattern.compile("downstream: "+Pattern.quote(index)+" \\([^)]+\\), client: /"+IP+" \\("+MAC+"\\)").matcher(tether);
        while (c.find()) pairs.add(c.group(1)+" "+c.group(2).toLowerCase(Locale.ROOT));
        Matcher n = Pattern.compile("(?m)^"+IP+" dev "+Pattern.quote(ap)+" lladdr "+MAC+" (REACHABLE|DELAY|PROBE|STALE)$").matcher(neighbors);
        Map<String,String> result = new TreeMap<>();
        while (n.find()) {
            String mac = n.group(2).toLowerCase(Locale.ROOT);
            if (!pairs.contains(n.group(1)+" "+mac)) continue;
            if (result.containsKey(mac) || result.containsValue(n.group(1)))
                throw new IllegalStateException("Conflicting neighbor identities");
            result.put(mac,n.group(1));
        }
        return result;
    }
    String index(String name) throws Exception {
        return one(read("ip","-4","addr","show","dev",name),
            "^(\\d+): "+Pattern.quote(name)+": <[^>]*\\bUP\\b[^>]*>");
    }
    static long[] counters(String dev, String name) {
        String[] row = one(dev,"^\\s*"+Pattern.quote(name)+":\\s*([0-9 ]+)$").split("\\s+");
        if (row.length != 16) throw new IllegalStateException("Unknown counter format");
        return new long[]{Long.parseLong(row[8]),Long.parseLong(row[0])};
    }
    void filters(String name, String direction) throws Exception {
        String listing = read("tc","filter","show","dev",name,direction);
        Matcher m = Pattern.compile("(?m)^filter protocol (\\S+) pref (\\d+) bpf .*handle .*prog_offload_schedcls_tether_(\\w+)").matcher(listing);
        int seen = 0;
        while (m.find()) {
            System.out.println(name+" "+direction+" Android BPF "+m.group(1)+
                " priority="+m.group(2)+" "+m.group(3));
            seen++;
        }
        if (seen == 0) System.out.println(name+" "+direction+
            (listing.isEmpty() ? " no filters reported" : " unrecognized filter output"));
    }
    void snapshot(boolean details) throws Exception {
        String wifi = read("dumpsys","wifi");
        String tether = read("dumpsys","tethering");
        String ap = hotspot(wifi,tether), up = upstream(tether);
        if (ap.equals(up)) throw new IllegalStateException("Invalid upstream");
        String id = index(ap);
        filters(ap,"ingress");
        filters(ap,"egress");
        filters(up,"ingress");
        int count = stationCount(wifi,ap);
        String neighbors = read("ip","-4","neigh","show");
        Map<String,String> found = candidates(tether,neighbors,ap,id);
        long[] bytes = counters(read("cat","/proc/net/dev"),ap);
        String after = read("dumpsys","tethering");
        String wifiAfter = read("dumpsys","wifi");
        if (!ap.equals(hotspot(wifiAfter,after)) || !up.equals(upstream(after)) || !id.equals(index(ap))
            || count != stationCount(wifiAfter,ap))
            throw new IllegalStateException("Tether changed during observation");
        found.entrySet().retainAll(candidates(after,neighbors,ap,id).entrySet());
        System.out.println("Wi-Fi="+ap+" ifindex="+id+" upstream="+up+
            " BPF="+one(after,"^\\s*mIsBpfEnabled: (true|false)$"));
        System.out.println("SoftAP count="+count+" IPv4 candidates="+found.size()+
            " (neighbor evidence only, potentially stale)");
        if (details) found.forEach((mac,ip) -> System.out.println(mac+" "+ip));
        System.out.println("AP device totals only, bytes TX/download="+bytes[0]+" RX/upload="+bytes[1]);
        System.out.println("Per-client usage unavailable. Enforcement disabled.");
    }
    public static void main(String[] args) throws Exception {
        Inspect probe = new Inspect(System.getenv("PHM_ADB"));
        probe.preflight();
        probe.snapshot(Arrays.asList(args).contains("--details"));
    }
}
