package bd.phm.pocket;
import android.content.*;
public class Startup extends BroadcastReceiver {
    public void onReceive(Context context,Intent intent){
        if(Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction()) &&
           context.getSharedPreferences("phm",0).getBoolean("restart",true)){
            context.startForegroundService(new Intent(context,ManagerService.class));
        }
    }
}
