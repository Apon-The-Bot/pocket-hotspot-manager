package bd.phm.pocket;
import android.os.SystemClock;
import org.json.JSONObject;
import java.io.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

final class Engine extends Thread {
    final Store store;
    final String script;
    volatile boolean closed;
    volatile Process running;
    Engine(Store s) throws Exception {
        store=s;
        try(Scanner in=new Scanner(s.context.getAssets().open("manage.sh"),"UTF-8")){
            script=in.useDelimiter("\\A").next();
        }
    }
    Process startCommand(String args) throws IOException {
        return new ProcessBuilder("su","-c","set -- "+args+"\n"+script).redirectErrorStream(true).start();
    }
    void scan() throws Exception {
        String apk=store.context.getPackageCodePath();
        Policy.check(apk.matches("/data/app/[A-Za-z0-9_./=~+-]+/base[.]apk"),"Unexpected APK location");
        Process p=startCommand("list '"+apk+"'");
        String ap="",reason="Check Magisk access for Pocket Hotspot";
        int count=0;
        Set<String> stations=new LinkedHashSet<>(), denied=new LinkedHashSet<>();
        Map<String,JSONObject> found=new LinkedHashMap<>();
        try {
            if(!p.waitFor(14,TimeUnit.SECONDS)) throw new IOException("Discovery timeout");
            try(BufferedReader b=new BufferedReader(new InputStreamReader(p.getInputStream()))){
                for(String line;(line=b.readLine())!=null;){
                    String[] t=line.split(" ");
                    if(t.length==2 && t[0].equals("DENIED") && t[1].matches(Policy.MAC))denied.add(t[1]);
                    if(t.length==3 && t[0].equals("LABEL") && t[1].matches(Policy.MAC) && t[2].matches("[a-zA-Z0-9_.-]{1,63}"))
                        found.put(t[1],new JSONObject().put("hostname",t[2]));
                    if(line.equals("OFF")){store.scan("",0,found,stations,denied);return;}
                    if(t.length==2 && t[0].equals("STATION") && t[1].matches(Policy.MAC))stations.add(t[1]);
                    if(line.startsWith("ERROR ")) reason=line.substring(6);
                    if(t.length==4 && t[0].equals("AP")){
                        ap=t[1]; count=Integer.parseInt(t[3]);
                    }
                    if((t.length==4 || t.length==5) && t[0].equals("PEER") && t[1].matches(Policy.MAC) && t[2].matches("[0-9.]{7,15}"))
                        {
                        JSONObject peer=new JSONObject().put("ip",t[2]).put("state",t[3]);
                        if(t.length==5 && t[4].matches("[a-zA-Z0-9_][a-zA-Z0-9_.-]{0,62}"))
                            peer.put("hostname",t[4]);
                        found.put(t[1],peer);
                    }
                }
            }
            if(p.exitValue()!=0 || ap.isEmpty()) throw new IOException(reason);
            store.scan(ap,count,found,stations,denied);
        } finally { if(p.isAlive()) p.destroy(); }
    }
    void monitor(List<JSONObject> rows,long version) throws Exception {
        StringBuilder args=new StringBuilder("manage");
        for(JSONObject row:rows)
            args.append(Policy.rule(row.getString("mac"),row.getInt("down"),row.getInt("up"),Store.blocked(row)));
        Process p=startCommand(args.toString());
        running=p;
        long last=SystemClock.elapsedRealtime();
        long[] prev=new long[rows.size()*2],current=new long[prev.length];
        Arrays.fill(current,-1);
        boolean stopping=false, removed=false, ready=false, fast=false;
        Set<Integer> pending=new HashSet<>();
        String failure="No verified rule readback";
        try(BufferedReader in=new BufferedReader(new InputStreamReader(p.getInputStream()))){
            while(true){
                synchronized(store){
                    if((closed || version!=store.version) && !stopping){
                        stopping=true;
                        store.engine="Removing previous rules";
                        p.getOutputStream().close();
                    }
                }
                if(!in.ready() && p.isAlive()){
                    if(SystemClock.elapsedRealtime()-last>18000) throw new IOException("No kernel samples");
                    Thread.sleep(fast?25:120);continue;
                }
                String line=in.readLine();
                if(line==null) break;
                if(line.equals("READY")) ready=true;
                if(line.startsWith("ERROR ")) failure=line.substring(6);
                if(line.equals("REMOVED")) removed=true;
                if(line.matches("BLOCKED [0-9]")){
                    int i=line.charAt(8)-'0';
                    Policy.check(pending.remove(i),"Unexpected block response");
                    rows.get(i).put("block",true);
                }
                if(line.matches("METER [ab]8[0-9] [0-9]+")){
                    String[] fields=line.split(" ");
                    int i=(fields[1].charAt(2)-'0')*2+(fields[1].startsWith("b")?1:0);
                    Policy.check(i<current.length && current[i]<0,"Ambiguous traffic counters");
                    current[i]=Long.parseLong(fields[2]);
                }
                if(line.equals("END")){
                    long now=SystemClock.elapsedRealtime();
                    long[] delta=new long[prev.length];
                    for(int i=0;i<prev.length;i++){
                        if(Store.blocked(rows.get(i/2))) continue;
                        Policy.check(current[i]>=0,"Missing traffic counter");
                        delta[i]=Policy.delta(current[i],prev[i]);prev[i]=current[i];
                    }
                    store.sample(rows,delta,Math.max(1,now-last));
                    Arrays.fill(current,-1); last=now;
                    synchronized(store){
                        if(!stopping && ready && version==store.version && !closed) {
                            StringBuilder commands=new StringBuilder();
                            boolean near=false;
                            for(int i=0;i<rows.size();i++){
                                if(Store.blocked(rows.get(i))) continue;
                                JSONObject row=store.peers.get(rows.get(i).getString("mac"));
                                long quota=row.optLong("quota");
                                if(quota<=0)continue;
                                long left=quota-row.optLong("rx")-(row.optBoolean("total")?row.optLong("tx"):0);
                                if(left<=0){
                                    if(pending.add(i))commands.append("block").append(i).append('\n');
                                }else if(left<=4000000L) near=true;
                            }
                            if(near!=fast){fast=near;commands.append(fast?"fast\n":"normal\n");}
                            if(commands.length()>0){
                                p.getOutputStream().write(commands.toString().getBytes("US-ASCII"));
                                p.getOutputStream().flush();
                            }
                            store.engine=pending.isEmpty()?"Active · "+rows.size()+" managed":"Applying quota block";
                            store.error="";
                        }
                    }
                }
            }
            if(p.waitFor()!=0 || !ready || !removed || !stopping)
                throw new IOException(failure);
        } finally {
            running=null;
            try {p.getOutputStream().close();} catch(IOException ignored){}
            if(!p.waitFor(6,TimeUnit.SECONDS)) p.destroy();
            synchronized(store){store.rates.clear();}
        }
    }
    @Override public void run(){
        while(!closed){
            long version;
            try{
                List<JSONObject> selected;
                synchronized(store){
                    version=store.version;
                    selected=store.selected();
                    store.engine=selected.isEmpty()?"Idle":"Applying rules";
                    store.set("running",selected.isEmpty()?"0":"1");
                }
                if(selected.isEmpty()){Thread.sleep(800);continue;}
                monitor(selected,version);
                synchronized(store){store.set("running","0");}
            } catch(Exception e) {
                synchronized(store){
                    store.engine="Waiting to retry";
                    store.error=e.getMessage()==null?"Engine interrupted":e.getMessage();
                    store.gap("Counter coverage interrupted. Totals may be incomplete.");
                }
                SystemClock.sleep(8000);
            }
        }
    }
    void discovery(){
        while(!closed){
            synchronized(store){store.refresh=false;}
            try {scan();}
            catch(Exception e){
                synchronized(store){
                    store.associationsKnown=false;store.confirmed.clear();store.ap="";store.count=0;
                    store.status=e.getMessage()==null?"No hotspot":e.getMessage();
                }
            }
            for(int i=0;i<60 && !closed;i++){
                synchronized(store){if(store.refresh || (i>=16 && SystemClock.elapsedRealtime()-store.lastView<6500)) break;}
                SystemClock.sleep(250);
            }
        }
    }
    void closeEngine(){
        closed=true;
        Process p=running;
        if(p!=null) try{p.getOutputStream().close();}catch(IOException ignored){}
    }
}
