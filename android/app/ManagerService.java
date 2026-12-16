package bd.phm.pocket;
import android.app.*;
import android.content.*;
import android.os.IBinder;

public class ManagerService extends Service {
    static volatile LocalApi api;
    static volatile String failure;
    private Engine engine;
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public void onCreate(){
        super.onCreate();
        NotificationManager nm=getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("control","Hotspot management",NotificationManager.IMPORTANCE_LOW));
        PendingIntent open=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class),PendingIntent.FLAG_IMMUTABLE);
        startForeground(12,new Notification.Builder(this,"control")
            .setContentTitle("Pocket Hotspot").setContentText("Open the dashboard to manage Wi-Fi limits")
            .setContentIntent(open).setSmallIcon(android.R.drawable.stat_notify_sync_noanim).setOngoing(true).build());
        failure=null;
        try{
            Store s=new Store(this);
            engine=new Engine(s);
            LocalApi local=new LocalApi(s);
            local.start(); api=local;
            engine.start();
            new Thread(engine::discovery,"phm-discovery").start();
        }catch(Exception e){failure="Could not start the local service. Reopen the app.";stopSelf();}
    }
    @Override public int onStartCommand(Intent intent,int flags,int id){return START_STICKY;}
    @Override public void onDestroy(){
        if(engine!=null)engine.closeEngine();
        LocalApi current=api;api=null;
        if(current!=null)current.shutdown();
        super.onDestroy();
    }
}
