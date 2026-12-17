package bd.phm.pocket;

import android.app.*;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.webkit.*;
import android.widget.TextView;
import android.widget.FrameLayout;
import java.io.ByteArrayInputStream;
import java.util.*;
import java.util.concurrent.*;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private static final String ORIGIN="https://appassets.androidplatform.net";
    private WebView web;
    private WebMessagePort port;
    private final ExecutorService jobs=Executors.newSingleThreadExecutor();
    private final Handler handler=new Handler(Looper.getMainLooper());
    private boolean loaded;
    private volatile boolean foreground;
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        // Request a supported rate for this window only. Android decides the actual cadence.
        Display display=getWindowManager().getDefaultDisplay();
        Display.Mode current=display.getMode();
        float preferred=0;
        for(Display.Mode mode:display.getSupportedModes()){
            float hz=mode.getRefreshRate();
            if(mode.getPhysicalWidth()==current.getPhysicalWidth() &&
               mode.getPhysicalHeight()==current.getPhysicalHeight() &&
               hz>60.5f && hz<=120.5f) preferred=Math.max(preferred,hz);
        }
        if(preferred>0 && current.getRefreshRate()<=120.5f){
            WindowManager.LayoutParams params=getWindow().getAttributes();
            params.preferredRefreshRate=preferred;
            getWindow().setAttributes(params);
        }
        web=new WebView(this);
        web.setBackgroundColor(Color.rgb(247,247,240));
        FrameLayout frame=new FrameLayout(this);
        frame.addView(web);
        frame.setOnApplyWindowInsetsListener((v,w)->{
            v.setPadding(w.getSystemWindowInsetLeft(),w.getSystemWindowInsetTop(),
                         w.getSystemWindowInsetRight(),w.getSystemWindowInsetBottom());
            return w.consumeSystemWindowInsets();
        });
        WebSettings settings=web.getSettings();
        settings.setAllowFileAccess(false); settings.setAllowContentAccess(false);
        settings.setJavaScriptEnabled(true);settings.setDomStorageEnabled(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        web.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest req){return true;}
            @Override public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest req){
                LocalApi api=ManagerService.api;
                String path=req.getUrl().getPath();
                if(api!=null && path!=null && req.getMethod().equals("GET") &&
                   (ORIGIN+path).equals(req.getUrl().toString()) && api.assets.containsKey(path)){
                    Map<String,String> headers=new HashMap<>();
                    headers.put("Cache-Control","no-store");
                    headers.put("Content-Security-Policy","default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'");
                    String mime=path.endsWith(".js")?"text/javascript":path.endsWith(".css")?"text/css":"text/html";
                    return new WebResourceResponse(mime,"UTF-8",200,"OK",headers,new ByteArrayInputStream(api.assets.get(path)));
                }
                return new WebResourceResponse("text/plain","UTF-8",null);
            }
            @Override public void onPageFinished(WebView v,String url){
                if(!url.equals(ORIGIN+"/index.html") || isDestroyed())return;
                if(port!=null)port.close();
                WebMessagePort[] channel=v.createWebMessageChannel();
                port=channel[0];
                port.setWebMessageCallback(new WebMessagePort.WebMessageCallback(){
                    @Override public void onMessage(WebMessagePort source,WebMessage message){
                        String data=message.getData();
                        if(data==null || data.length()>8192 || source!=port || jobs.isShutdown())return;
                        if(data.startsWith("pulse:")){
                            pulse(data.substring(6));
                            return;
                        }
                        jobs.execute(()->handle(source,data));
                    }
                });
                v.postWebMessage(new WebMessage("pocket",new WebMessagePort[]{channel[1]}),Uri.parse(ORIGIN));
            }
        });
        setContentView(frame);
        startForegroundService(new Intent(this,ManagerService.class));
    }
    private long lastPulse;
    private boolean vibrationEnabled(){
        return getSharedPreferences("phm",0).getBoolean("vibration",true);
    }
    // Only the visible dashboard can request fixed, short feedback. No background alerts.
    private void pulse(String kind){
        if(!foreground || !web.hasWindowFocus() || !vibrationEnabled()
                || getSystemService(KeyguardManager.class).isDeviceLocked())return;
        long now=SystemClock.uptimeMillis();
        if(now-lastPulse<90)return;
        int duration, amplitude;
        switch(kind){
            case "select": duration=12; amplitude=95; break;
            case "confirm": duration=22; amplitude=160; break;
            case "error": duration=35; amplitude=190; break;
            default: return;
        }
        try{
            Vibrator motor=getSystemService(Vibrator.class);
            if(motor==null || !motor.hasVibrator())return;
            lastPulse=now;
            motor.vibrate(VibrationEffect.createOneShot(duration,
                motor.hasAmplitudeControl()?amplitude:VibrationEffect.DEFAULT_AMPLITUDE));
        }catch(RuntimeException ignored){ /* Feedback is optional. */ }
    }
    private void handle(WebMessagePort source,String data){
        try {
            JSONObject envelope=new JSONObject(data);
            JSONObject response=new JSONObject().put("id",envelope.getInt("id"));
            LocalApi api=ManagerService.api;
            if(!foreground || getSystemService(KeyguardManager.class).isDeviceLocked()){
                response.put("error","Unlock to use Pocket Hotspot");
            }else if(api==null){
                response.put("error","Reopen Pocket Hotspot");
            }else{
                try{
                    if(envelope.has("body")){
                        JSONObject request=envelope.getJSONObject("body");
                        if("vibration".equals(request.optString("action"))){
                            getSharedPreferences("phm",0).edit()
                                .putBoolean("vibration",request.getBoolean("enabled")).apply();
                        }else api.store.command(request);
                        response.put("value",new JSONObject().put("saved",true));
                    }else response.put("value",api.store.snapshot()
                        .put("vibration",vibrationEnabled())
                        .put("reduceMotion",!android.animation.ValueAnimator.areAnimatorsEnabled()));
                }catch(IllegalArgumentException e){response.put("error",e.getMessage());}
                catch(Exception e){response.put("error","Could not read or save settings");}
            }
            handler.post(()->{if(port==source&&!isDestroyed()) source.postMessage(new WebMessage(response.toString()));});
        }catch(Exception ignored){ /* Reject invalid envelopes. */ }
    }
    private void display(){
        if(isFinishing()||isDestroyed()||loaded)return;
        if(ManagerService.api==null){
            if(ManagerService.failure!=null){
                TextView t=new TextView(this);t.setText(ManagerService.failure);setContentView(t);
            }else handler.postDelayed(this::display,400);
            return;
        }
        loaded=true;
        web.loadUrl(ORIGIN+"/index.html");
    }
    @Override protected void onResume(){super.onResume();foreground=true;display();}
    @Override protected void onPause(){foreground=false;super.onPause();}
    @Override protected void onDestroy(){
        handler.removeCallbacksAndMessages(null);
        if(port!=null){port.close();port=null;}
        jobs.shutdownNow();web.destroy();super.onDestroy();
    }
}
