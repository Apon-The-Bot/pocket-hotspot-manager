package bd.phm.pocket;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.util.*;
import org.json.*;

final class Store {
    final SQLiteDatabase db;
    final Map<String,JSONObject> peers=new LinkedHashMap<>();
    final Map<String,JSONObject> live=new LinkedHashMap<>();
    final Map<String,long[]> rates=new HashMap<>();
    final Set<String> confirmed=new HashSet<>();
    String status="Checking hotspot", ap="", error="", engine="Idle";
    int count;
    long version, lastScan, lastSample, lastView;
    boolean associationsKnown;
    final Set<String> systemBlocked=new LinkedHashSet<>();
    boolean refresh=true;
    String lastProblem="",lastDiscovery="";
    long lastProblemAt;
    int attempts;
    final Context context;
    Store(Context c) throws Exception {
        context=c;
        db=c.openOrCreateDatabase("hotspot.db",0,null);
        db.execSQL("CREATE TABLE IF NOT EXISTS devices(mac TEXT PRIMARY KEY, data TEXT NOT NULL)");
        db.execSQL("CREATE TABLE IF NOT EXISTS events(t INTEGER, detail TEXT)");
        db.execSQL("CREATE TABLE IF NOT EXISTS daily(day TEXT,mac TEXT,down INTEGER,up INTEGER,PRIMARY KEY(day,mac))");
        db.execSQL("CREATE TABLE IF NOT EXISTS settings(k TEXT PRIMARY KEY,v TEXT)");
        try(Cursor cur=db.rawQuery("SELECT mac,data FROM devices ORDER BY mac",null)) {
            while(cur.moveToNext()) peers.put(cur.getString(0),new JSONObject(cur.getString(1)));
        }
        event("Service started · "+peers.size()+" saved devices");
        if(setting("running","0").equals("1")) gap("Service interrupted. Usage may be incomplete.");
    }
    String setting(String key,String fallback) {
        try(Cursor c=db.rawQuery("SELECT v FROM settings WHERE k=?",new String[]{key})) {
            return c.moveToFirst()?c.getString(0):fallback;
        }
    }
    void set(String key,String value) {
        db.execSQL("INSERT OR REPLACE INTO settings VALUES(?,?)",new Object[]{key,value});
    }
    void event(String detail) {
        db.execSQL("INSERT INTO events VALUES(?,?)",new Object[]{System.currentTimeMillis(),detail});
        db.execSQL("DELETE FROM events WHERE rowid NOT IN (SELECT rowid FROM events ORDER BY rowid DESC LIMIT 300)");
    }
    synchronized void problem(String reason) {
        long now=System.currentTimeMillis();
        attempts++;
        if(!reason.equals(lastProblem)||now-lastProblemAt>=300000){
            event("Error · "+reason+" · retry "+attempts);
            lastProblemAt=now;
            lastProblem=reason;
        }
    }
    synchronized void discoveryEvent(String text) {
        if(!text.equals(lastDiscovery)){event("Wi-Fi · "+text);lastDiscovery=text;}
    }
    synchronized void gap(String reason) {
        if(!reason.equals(setting("gap",""))) event(reason);
        set("gap",reason);
    }
    void save(JSONObject p) throws Exception {
        db.execSQL("INSERT OR REPLACE INTO devices VALUES(?,?)",new Object[]{p.getString("mac"),p.toString()});
    }
    static boolean over(JSONObject p) {
        return Policy.exhausted(p.optLong("quota"),p.optBoolean("total"),p.optLong("rx"),p.optLong("tx"));
    }
    static boolean blocked(JSONObject p) { return p.optBoolean("block") || over(p); }
    synchronized List<JSONObject> selected() throws Exception {
        List<JSONObject> list=new ArrayList<>();
        if(!setting("enabled","1").equals("1")) return list;
        for(JSONObject p:peers.values()) if(p.optBoolean("managed")) list.add(new JSONObject(p.toString()));
        return list;
    }
    synchronized void scan(String name,int n,Map<String,JSONObject> found,Set<String> stations,Set<String> denied) throws Exception {
        systemBlocked.clear();
        systemBlocked.addAll(denied);
        for(String key:denied)found.putIfAbsent(key,new JSONObject());
        associationsKnown=stations.size()==n;
        confirmed.clear();
        if(associationsKnown)confirmed.addAll(stations);
        for(String key:confirmed)found.putIfAbsent(key,new JSONObject());
        // Keep recently seen clients in memory after the neighbor cache expires.
        for(String key:live.keySet()){
            if(found.size()>=64)break;
            found.putIfAbsent(key,new JSONObject());
        }
        long now=System.currentTimeMillis();
        for(String key:found.keySet()) {
            JSONObject v=found.get(key), old=live.get(key);
            if(old!=null && !v.has("ip"))v.put("lastIp",old.optString("ip",old.optString("lastIp")));
            if(old!=null && !v.has("hostname"))v.put("hostname",old.opt("hostname"));
            JSONObject saved=peers.get(key);
            if(saved!=null && v.has("hostname") && !v.optString("hostname").equals(saved.optString("hostname"))){
                saved.put("hostname",v.getString("hostname"));
                save(saved);
            }
            if(confirmed.contains(key))v.put("since",old==null?now:old.optLong("since",now));
        }
        live.clear(); live.putAll(found);
        confirmed.retainAll(live.keySet());
        ap=name; count=n; lastScan=now;
        discoveryEvent(name.isEmpty()?"Hotspot off":name+" · "+n+" online · "+stations.size()+" verified");
        status=name.isEmpty()?"Hotspot off":associationsKnown?"Hotspot on":"Checking Wi-Fi connections";
    }
    synchronized void sample(List<JSONObject> applied,long[] increment,long[] beforeLimit,long elapsed) throws Exception {
        Map<String,JSONObject> changes=new HashMap<>();
        db.beginTransaction();
        try {
            for(int i=0;i<applied.size();i++) {
                String mac=applied.get(i).getString("mac");
                JSONObject p=new JSONObject(peers.get(mac).toString());
                long up=increment[i*2], down=increment[i*2+1];
                rates.put(mac,new long[]{down*1000/elapsed,up*1000/elapsed,
                    beforeLimit[i*2+1]<0?-1:beforeLimit[i*2+1]*1000/elapsed,
                    beforeLimit[i*2]<0?-1:beforeLimit[i*2]*1000/elapsed});
                if(up==0 && down==0) continue;
                boolean before=over(p);
                p.put("rx",Math.addExact(p.optLong("rx"),down));
                p.put("tx",Math.addExact(p.optLong("tx"),up));
                if(!before && over(p)) {
                    event("Quota reached · "+p.optString("name",mac));
                }
                db.execSQL("INSERT INTO daily VALUES(date('now','localtime'),?,?,?) ON CONFLICT(day,mac) DO UPDATE SET down=down+excluded.down,up=up+excluded.up",new Object[]{mac,down,up});
                save(p); changes.put(mac,p);
            }
            db.setTransactionSuccessful();
        } finally { db.endTransaction(); }
        peers.putAll(changes);
        lastSample=System.currentTimeMillis();
    }
    static long number(JSONObject o,String key) throws Exception {
        Object v=o.get(key);
        Policy.check(v instanceof Long || v instanceof Integer,"Whole numbers required");
        return ((Number)v).longValue();
    }
    static String name(String value) {
        value=value.trim();
        Policy.check(value.length()<=40 && !value.matches("(?s).*\\p{Cntrl}.*"),"Use a short name");
        return value;
    }
    synchronized void command(JSONObject req) throws Exception {
        String action=req.getString("action");
        if(action.equals("ackGap")){
            Policy.check(error.isEmpty() && (engine.startsWith("Active")||engine.equals("Idle")),"Wait for recovery first");
            set("gap","");event("Usage gap acknowledged · historical totals may be incomplete");return;
        }
        if(action.equals("refresh")){refresh=true;return;}
        if(action.equals("settings")){
            boolean enabled=req.getBoolean("enabled");
            set("enabled",enabled?"1":"0");
            context.getSharedPreferences("phm",0).edit().putBoolean("restart",req.getBoolean("restart")).apply();
            event(enabled?"Management enabled":"Management paused");
            version++; refresh=true; return;
        }
        if(action.equals("profiles")){
            JSONArray profiles=req.getJSONArray("profiles");
            Policy.check(profiles.length()==5,"Five profiles required");
            for(int i=0;i<5;i++){
                JSONObject p=profiles.getJSONObject(i);
                Policy.rate(number(p,"down"));Policy.rate(number(p,"up"));
                Policy.check(!name(p.getString("name")).isEmpty(),"Enter a profile name");
            }
            set("profiles",profiles.toString()); return;
        }
        String mac=req.getString("mac");
        Policy.check(mac.matches(Policy.MAC) && (peers.containsKey(mac)||live.containsKey(mac)),"Unknown device");
        JSONObject p=peers.containsKey(mac)?new JSONObject(peers.get(mac).toString()):new JSONObject().put("mac",mac);
        if(action.equals("save")){
            boolean managed=req.getBoolean("managed");
            if(managed && !p.optBoolean("managed")){
                Policy.check(confirmed.contains(mac),"Connect this device to the hotspot and refresh before enabling control.");
                int active=0;
                for(JSONObject row:peers.values()) if(row.optBoolean("managed")) active++;
                Policy.check(active<10,"Up to ten managed devices");
            }
            long mb=number(req,"mb");
            Policy.check(mb>=0 && mb<=1000000,"Quota must be 0–1000000 MB");
            if(live.containsKey(mac) && live.get(mac).has("hostname"))
                p.put("hostname",live.get(mac).getString("hostname"));
            p.put("name",name(req.getString("name"))).put("managed",managed)
                .put("down",Policy.rate(number(req,"down"))).put("up",Policy.rate(number(req,"up")))
                .put("quota",mb*1000000L).put("total",req.getBoolean("total")).put("block",req.getBoolean("block"));
        }else if(action.equals("reset")){
            p.put("rx",0L).put("tx",0L);
        }else if(action.equals("unblock")){
            if(over(p)) p.put("quota",0);
            p.put("block",false);
        }else throw new IllegalArgumentException("Unknown action");
        save(p); peers.put(mac,p);
        event(action+" · "+(p.optString("name").isEmpty()?mac:p.optString("name")));
        if(action.equals("save"))event("Policy · "+(p.optBoolean("managed")?
            "down "+p.getInt("down")+" / up "+p.getInt("up")+" Kbps · "+(blocked(p)?"blocked":"allowed"):"management off"));
        version++; refresh=true;
    }
    synchronized JSONObject snapshot() throws Exception {
        lastView=android.os.SystemClock.elapsedRealtime();
        JSONObject data=new JSONObject();
        long now=System.currentTimeMillis();
        Set<String> keys=new LinkedHashSet<>(live.keySet()); keys.addAll(peers.keySet());
        JSONArray devices=new JSONArray(),history=new JSONArray(),daily=new JSONArray();
        for(String mac:keys){
            JSONObject p=new JSONObject(peers.containsKey(mac)?peers.get(mac).toString():"{}");
            p.put("mac",mac).put("live",live.get(mac)).put("exhausted",over(p)).put("blocked",blocked(p));
            p.put("systemBlocked",systemBlocked.contains(mac));
            if(associationsKnown && now-lastScan<25000)p.put("online",confirmed.contains(mac));
            long[] r=rates.get(mac);
            if(r!=null && now-lastSample<7000){
                p.put("dr",r[0]).put("ur",r[1]);
                if(r[2]>=0)p.put("offeredDown",r[2]);
                if(r[3]>=0)p.put("offeredUp",r[3]);
            }
            devices.put(p);
        }
        try(Cursor c=db.rawQuery("SELECT t,detail FROM events ORDER BY rowid DESC LIMIT 150",null)){
            while(c.moveToNext()) history.put(new JSONArray().put(c.getLong(0)).put(c.getString(1)));
        }
        try(Cursor c=db.rawQuery("SELECT day,sum(down),sum(up) FROM daily GROUP BY day ORDER BY day DESC LIMIT 30",null)){
            while(c.moveToNext()) daily.put(new JSONArray().put(c.getString(0)).put(c.getLong(1)).put(c.getLong(2)));
        }
        return data.put("attempts",attempts).put("devices",devices).put("events",history).put("days",daily).put("ap",ap).put("count",count)
            .put("profiles",new JSONArray(setting("profiles","[]"))).put("status",status).put("engine",engine)
            .put("error",error).put("gap",setting("gap","")).put("sample",lastSample).put("scan",lastScan)
            .put("enabled",setting("enabled","1").equals("1"))
            .put("restart",context.getSharedPreferences("phm",0).getBoolean("restart",true));
    }
}
