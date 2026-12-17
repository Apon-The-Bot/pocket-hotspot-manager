package bd.phm.pocket;
import android.app.Instrumentation;
import android.content.*;
import android.database.sqlite.*;
import android.os.Bundle;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public class IsolatedChecks extends Instrumentation {
    private boolean scanNames;
    private String ownTestMac;
    public void onCreate(Bundle args) {super.onCreate(args);scanNames=args.containsKey("names");ownTestMac=args.getString("lab");start();}
    // Test APK only. Use exclusively with the operator's verified Wi-Fi adapter,
    // on a secondary path, with no other manager rules present.
    void live(Store s,String mac) throws Exception {
        Policy.rule(mac,0,0,false);
        Engine engine=new Engine(s);
        try {
            for(int i=0;i<10;i++){
                engine.scan();
                if(s.confirmed.contains(mac))break;
                Thread.sleep(1300);
            }
            Policy.check(s.confirmed.contains(mac),"Client not reachable");
            s.command(new JSONObject().put("action","save").put("mac",mac).put("name","Lab")
                .put("managed",true).put("mb",1).put("total",true).put("block",false).put("down",2000).put("up",1000));
            engine.start();
            boolean active=false,blocked=false;
            for(int tick=0;tick<120;tick++){
                Thread.sleep(400);
                synchronized(s){
                    if(!s.error.isEmpty())throw new IOException(s.error);
                    JSONObject p=s.selected().get(0);
                    if(s.engine.startsWith("Active")&&!active){report("LAB_READY");active=true;}
                    if(active && Store.blocked(p) && !blocked && s.engine.startsWith("Active")){
                        report("THRESHOLD rx="+p.optLong("rx")+" tx="+p.optLong("tx"));
                        blocked=true;
                    }
                }
                if(blocked)break;
            }
            Policy.check(blocked,"Quota timeout");
            Thread.sleep(4000);
            synchronized(s){
                Policy.check(s.engine.startsWith("Active")&&s.error.isEmpty(),"Reapply failed");
                report("LAB_BLOCKED");
            }
            Thread.sleep(8500);
            s.command(new JSONObject().put("action","reset").put("mac",mac));
            Thread.sleep(4300);
            synchronized(s){
                Policy.check(!Store.blocked(s.selected().get(0))&&s.engine.startsWith("Active")&&s.error.isEmpty(),"Reset failed");
                report("LAB_RESET");
            }
            Thread.sleep(5500);
        } finally {
            engine.closeEngine();
            engine.join(10000);
            Policy.check(!engine.isAlive()&&s.error.isEmpty(),"Verify cleanup: "+s.error);
        }
    }
    void report(String result) {
        Bundle b=new Bundle();b.putString("result",result);sendStatus(0,b);
    }
    String run(String script) throws Exception {
        // A failed unshare exits before the first networking command.
        Process p=new ProcessBuilder("su","-c","exec /system/bin/unshare -n /system/bin/sh -s")
            .redirectErrorStream(true).start();
        try(OutputStream os=p.getOutputStream()){os.write(script.getBytes("UTF-8"));}
        if(!p.waitFor(20,TimeUnit.SECONDS)){p.destroy();throw new IOException("timeout");}
        String out;
        try(Scanner scan=new Scanner(p.getInputStream()).useDelimiter("\\A")) {
            out=scan.hasNext()?scan.next():"";
        }
        report(out.substring(0,Math.min(1250,out.length())));
        if(p.exitValue()!=0)throw new IOException("Kernel experiment failed "+p.exitValue());
        return out;
    }
    public void onStart(){
        Bundle b=new Bundle();
        try{
            Context c=new ContextWrapper(getTargetContext()){
                @Override public SQLiteDatabase openOrCreateDatabase(String n,int mode, SQLiteDatabase.CursorFactory cf) {
                    return SQLiteDatabase.create(null);
                }
            };
            Store s=new Store(c);
            if(ownTestMac!=null){
                live(s,ownTestMac);
                b.putString("result","LAB_DONE");finish(0,b);return;
            }
            if(scanNames){
                Store probe=new Store(c);
                new Engine(probe).scan();
                int names=0;
                for(JSONObject v:probe.live.values())if(v.has("hostname"))names++;
                report("Hotspot count="+probe.count+" verified online="+probe.confirmed.size()+" known="+probe.associationsKnown+" neighbor records="+probe.live.size()+" named="+names);
                int namedOnline=0;
                for(String id:probe.confirmed)if(probe.live.get(id).has("hostname"))namedOnline++;
                report("Named online="+namedOnline+" system blocked="+probe.systemBlocked.size());
                probe.db.close();
            }
            String mac="02:00:00:00:00:01";
            Map<String,JSONObject> sample=new HashMap<>();
            sample.put(mac,new JSONObject().put("state","STALE").put("ip","192.0.2.2").put("hostname","Study-Tablet"));
            s.scan("test0",1,sample,Collections.singleton(mac),Collections.emptySet());
            Policy.check(s.snapshot().getJSONArray("devices").getJSONObject(0).getBoolean("online"),"Idle station");
            s.scan("test0",0,new HashMap<>(),Collections.emptySet(),Collections.emptySet());
            Policy.check(!s.snapshot().getJSONArray("devices").getJSONObject(0).getBoolean("online"),"Disconnected");
            s.scan("test0",1,new HashMap<>(),Collections.emptySet(),Collections.emptySet());
            Policy.check(!s.snapshot().getJSONArray("devices").getJSONObject(0).has("online"),"Ambiguous count");
            s.scan("test0",1,sample,Collections.singleton(mac),Collections.emptySet());
            s.command(new JSONObject().put("action","save").put("mac",mac).put("name","Test")
                .put("managed",true).put("mb",1).put("total",true).put("block",false).put("down",2000).put("up",512));
            Policy.check("Study-Tablet".equals(s.selected().get(0).getString("hostname")) &&
                "Test".equals(s.selected().get(0).getString("name")),"Hostname and nickname");
            s.sample(s.selected(),new long[]{200000,799999},new long[]{400000,2000000},2000);
            JSONObject measured=s.snapshot().getJSONArray("devices").getJSONObject(0);
            Policy.check(measured.getLong("offeredDown")==1000000 && measured.getLong("dr")==399999 &&
                measured.getLong("offeredUp")==200000 && measured.getLong("ur")==100000,"Directional stats");
            Policy.check(!Store.over(s.selected().get(0)),"Early block");
            s.sample(s.selected(),new long[]{1,0},new long[]{7,0},2000);
            Policy.check(Store.blocked(s.selected().get(0)),"Late block");
            s.command(new JSONObject().put("action","reset").put("mac",mac));
            Policy.check(!Store.blocked(s.selected().get(0)) && s.snapshot().getJSONArray("days").length()==1,"Reset");
            report("SQLite quota, reset and history passed");
            String prod=new Engine(s).script;
            String core=prod.substring(prod.indexOf("owned=\"\""),prod.indexOf("echo READY"));
            String setup="set -eu\nPATH=/system/bin:/system/xbin\nfail(){ echo ERROR \"$*\";exit 2; }\n"+
                "ip link set lo up\ntc qdisc add dev lo clsact\nap=lo\nidx=1\nindex(){ echo 1; }\ncount=2\n";
            for(int mode=0;mode<3;mode++){
                String rates=mode==0?"0 0 0":mode==1?"2000 1000 0":"0 0 1";
                String cmd=setup+"set -- manage 00:00:00:00:00:00 "+rates+" 02:00:00:00:00:02 0 0 0\n"+
                    core+"\nif ping -c 1 -W 1 127.0.0.1 >/dev/null; then echo PASS_PACKET; else echo DROP_PACKET; fi\n"+
                    "snapshot\n"+(mode==1?"block_slot 0\nif ping -c 1 -W 1 127.0.0.1 >/dev/null; then exit 5; else echo AUTO_DROP; fi\n":"")+"rollback\n";
                String res=run(cmd);
                Policy.check(res.contains(mode==2?"DROP_PACKET":"PASS_PACKET"),"Block state");
                if(mode==1)Policy.check(res.contains("OFFER a80 ") && res.contains("OFFER b80 "),"Before-limit stats");
                if(mode==1)Policy.check(res.contains("AUTO_DROP"),"Inline quota block");
                if(mode!=2)for(String k:new String[]{"a80","b80"})Policy.check(res.matches("(?s).*METER "+k+" [1-9][0-9]*.*"),"Counter "+k);
                Policy.check(res.contains("METER a81 0")&&res.contains("METER b81 0")&&res.contains("REMOVED"),"Isolation or cleanup");
            }
            // Three slots, abandoned controller, foreign priority and a clean restart.
            String args="set -- manage 00:00:00:00:00:00 256 128 0 02:00:00:00:00:02 2000 1000 0 02:00:00:00:00:04 0 0 0\n";
            String stale=setup+args+core+"\ntrap - EXIT HUP INT TERM\n"+args+core+"\nsnapshot\nrollback\n";
            String result=run(stale);
            Policy.check(result.contains("RECOVERED") && result.contains("REMOVED") &&
                result.contains("METER a82") && result.contains("METER b82"),"Recovery failed");
            String foreign=setup+args+core+"\ntrap - EXIT HUP INT TERM\n"+
                "if (set -- manage 02:00:00:00:00:06 0 0 0\n"+core+"\n); then exit 7; fi\n"+
                "snapshot\nrollback\n";
            result=run(foreign);
            Policy.check(result.contains("unrecognized filters") && result.contains("METER a82"),"Foreign filter changed");
            s.problem("priority in use");
            s.gap("Counter coverage interrupted");
            s.command(new JSONObject().put("action","ackGap"));
            Policy.check(s.snapshot().getString("gap").isEmpty() && s.snapshot().getJSONArray("events").toString().contains("priority in use"),"Logs");
            report("Three-client stale recovery, foreign priority and log history passed");
            b.putString("result","PASS");finish(0,b);
        }catch(Throwable t){b.putString("result",t.toString()+" "+t.getStackTrace()[0]);finish(1,b);}
    }
}
