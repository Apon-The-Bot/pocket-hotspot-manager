package bd.phm.pocket;

import android.app.KeyguardManager;
import android.content.Context;
import android.util.Base64;
import org.json.JSONObject;
import java.net.*;
import java.io.*;
import java.security.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

// No LAN listener. A new random credential is issued for every service lifetime.
final class LocalApi extends Thread {
    final ServerSocket server;
    final Store store;
    final String origin,secret;
    final Map<String,byte[]> assets=new HashMap<>();
    final ThreadPoolExecutor workers=new ThreadPoolExecutor(2,4,20,TimeUnit.SECONDS,new ArrayBlockingQueue<>(12));
    LocalApi(Store s) throws Exception {
        store=s;
        for(String file:new String[]{"index.html","main.js","main.css"}){
            try(InputStream in=s.context.getAssets().open(file);ByteArrayOutputStream bytes=new ByteArrayOutputStream()){
                byte[] chunk=new byte[8192];
                for(int n;(n=in.read(chunk))!=-1;) bytes.write(chunk,0,n);
                assets.put("/"+file,bytes.toByteArray());
            }
        }
        byte[] key=new byte[32];new SecureRandom().nextBytes(key);
        secret=Base64.encodeToString(key,Base64.NO_WRAP|Base64.NO_PADDING|Base64.URL_SAFE);
        server=new ServerSocket(0,10,InetAddress.getByName("127.0.0.1"));
        origin="http://127.0.0.1:"+server.getLocalPort();
    }
    static String line(InputStream in) throws IOException {
        StringBuilder b=new StringBuilder();
        while(b.length()<4096){
            int c=in.read();
            if(c<0) throw new EOFException();
            if(c=='\n')return b.toString();
            if(c!='\r')b.append((char)c);
        }
        throw new IOException("Long header");
    }
    static void send(Socket client,int status,String type,byte[] body) throws IOException{
        String headers="HTTP/1.1 "+status+(status==200?" OK":" Error")+"\r\nConnection: close\r\n"+
            "Content-Type: "+type+"; charset=utf-8\r\nContent-Length: "+body.length+
            "\r\nX-Content-Type-Options: nosniff\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\n"+
            "Content-Security-Policy: default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'\r\n\r\n";
        OutputStream out=client.getOutputStream();
        out.write(headers.getBytes(StandardCharsets.US_ASCII));out.write(body);
    }
    static void json(Socket c,int code,JSONObject body) throws IOException{
        send(c,code,"application/json",body.toString().getBytes(StandardCharsets.UTF_8));
    }
    void serve(Socket client) {
        try(Socket c=client){
            c.setSoTimeout(3500);
            DataInputStream in=new DataInputStream(new BufferedInputStream(c.getInputStream()));
            String[] request=line(in).split(" ");
            if(request.length!=3)return;
            Map<String,String> headers=new HashMap<>();
            for(int i=0;i<40;i++){
                String h=line(in);if(h.isEmpty())break;
                int n=h.indexOf(':');if(n<1 || i==39)return;
                if(headers.put(h.substring(0,n).toLowerCase(Locale.ROOT),h.substring(n+1).trim())!=null)return;
            }
            if(!origin.equals("http://"+headers.get("host")) || headers.containsKey("transfer-encoding"))return;
            String path=request[1].equals("/")?"/index.html":request[1];
            if(request[0].equals("GET") && assets.containsKey(path)){
                send(c,200,path.endsWith(".js")?"text/javascript":path.endsWith(".css")?"text/css":"text/html",assets.get(path));
                return;
            }
            KeyguardManager kg=(KeyguardManager)store.context.getSystemService(Context.KEYGUARD_SERVICE);
            if(kg.isDeviceLocked() || !MessageDigest.isEqual(("Bearer "+secret).getBytes(StandardCharsets.UTF_8),
                headers.getOrDefault("authorization","").getBytes(StandardCharsets.UTF_8))){
                json(c,403,new JSONObject().put("message","Unlock and reopen Pocket Hotspot"));return;
            }
            if(path.equals("/api/status") && request[0].equals("GET")){
                json(c,200,store.snapshot());return;
            }
            if(path.equals("/api/control") && request[0].equals("POST") && origin.equals(headers.get("origin"))
                    && "application/json".equals(headers.get("content-type"))){
                int n=Integer.parseInt(headers.getOrDefault("content-length","0"));
                if(n<=0 || n>8192)return;
                byte[] body=new byte[n];in.readFully(body);
                try{
                    store.command(new JSONObject(new String(body,StandardCharsets.UTF_8)));
                    json(c,200,new JSONObject().put("saved",true));
                }catch(IllegalArgumentException e){
                    json(c,400,new JSONObject().put("message",e.getMessage()));
                }catch(Exception e){
                    json(c,400,new JSONObject().put("message","Invalid settings or database error"));
                }
                return;
            }
            json(c,404,new JSONObject());
        }catch(Exception ignored){ /* Bad or disconnected requests have no further work. */ }
    }
    public void run(){
        while(!server.isClosed()){
            try{
                Socket c=server.accept();
                try {workers.execute(()->serve(c));}catch(RejectedExecutionException e){c.close();}
            }catch(IOException e){break;}
        }
    }
    void shutdown() {
        try{server.close();}catch(IOException ignored){}
        workers.shutdownNow();
    }
}
