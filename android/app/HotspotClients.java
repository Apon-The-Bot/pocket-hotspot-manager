package bd.phm.pocket;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Looper;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;

/** Read the tethered Soft AP callback in the authorized Android helper process. */
public final class HotspotClients {
    public static void main(String[] args) {
        try {
            Looper.prepareMainLooper();
            Class<?> at=Class.forName("android.app.ActivityThread");
            Object thread=at.getMethod("systemMain").invoke(null);
            Context context=(Context)at.getMethod("getSystemContext").invoke(thread);
            WifiManager wifi=context.getSystemService(WifiManager.class);
            Class<?> callback=Class.forName("android.net.wifi.WifiManager$SoftApCallback");
            BlockingQueue<List<String>> snapshots=new LinkedBlockingQueue<>();
            Object listener=Proxy.newProxyInstance(callback.getClassLoader(),new Class<?>[]{callback},(proxy,m,a)->{
                switch(m.getName()){
                    case "hashCode":return System.identityHashCode(proxy);
                    case "equals":return proxy==a[0];
                    case "toString":return "HotspotClients";
                    case "onConnectedClientsChanged":
                        if(a.length==1 && a[0] instanceof List){
                            List<String> rows=new ArrayList<>();
                            for(Object client:(List<?>)a[0])
                                rows.add(client.getClass().getMethod("getMacAddress").invoke(client).toString());
                            snapshots.offer(rows);
                        }
                }
                return null;
            });
            WifiManager.class.getMethod("registerSoftApCallback",Executor.class,callback)
                .invoke(wifi,(Executor)Runnable::run,listener);
            try {
                List<String> clients=snapshots.poll(2,TimeUnit.SECONDS);
                if(clients!=null){
                    for(String mac:clients)System.out.println("STATION "+mac);
                    System.out.println("STATIONS "+clients.size());
                }
            } finally {
                WifiManager.class.getMethod("unregisterSoftApCallback",callback).invoke(wifi,listener);
            }
        } catch(Throwable e){
            while(e.getCause()!=null)e=e.getCause();
            System.out.println("UNAVAILABLE "+e.getClass().getSimpleName());
        }
        System.exit(0);
    }
}
