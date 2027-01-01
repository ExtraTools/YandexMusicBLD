package app.local.yandexmusicbld;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.os.SystemClock;
import java.io.*;
import java.net.URL;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.HttpsURLConnection;
import static app.local.yandexmusicbld.Core.*;

/**
 * Public typography source used by mobile RS when the official Android
 * application is absent. Nothing is redistributed in the APK. Each record is
 * a name and pinned SHA-256 digests of the WOFF and decoded TrueType data.
 * No account headers, forwarding, executable content or font provider.
 */
final class RsFonts {
    private static final String[][] ASSETS={
        {"YSText-Regular","lr+3+Ylp09xVRmzynnkFxt1nuyT9V/ODcylHvYTBL70=","4u/qO5Af9MhuiNEpFYy0HGITXrc1lZo69ZWb3TFsBnk="},
        {"YSText-Medium","hW1xj//iW37U3cdo55qU2vV+MxqFrna3whwWL0vUyZo=","FJi2Ngv9KMDw3SA4CVuk/ULVZ5FwV5DfBOVsIM99F2w="},
        {"YSText-Bold","v8xUzqI308E2C82hE+0S2xXSfGtYT45bYP4YaRhcEbE=","HLHxubYQSt1MJxWuojYKcJ9+Hj6dOz3f5T+ui4pNJqc="},
        {"YSText-Heavy","Oe9zW30pWY7NdFfBa1ZhRgpZaMORDP7qRgwRG7DsYUI=","+OiWA1cAGAbyRZ3c34v6U1FPVjk4rJYbXUt2ARDog00="},
        {"YSText-Black","q13fHJbPyLn5abvIaiZJupBO7/9g8pFcTMHOVi1aTLs=","mK5A7JBsRDbIFP2yqAbd4xRChAE2tPfvQwTCW1r/jXI="},
        {"YSText-Light","ew+p3/tc91o67TWEnwxrS8m2W7mP7RjSEzw/P1x+XeA=","oGc3TKE01iEaZnMRcP0YTihYX2VaIvrKHBMuPCYWlH0="},
        {"YSMusic-HeadlineBold","M9tx3VkvjZvXk8csEn+bWHQgQBZCWtHzcoKpnBr1CXs=","oaZrAZ04d2YAnfLqhgBAo/FCCbSJ5aOXUs1vgVltnzI="},
    };
    private static final AtomicBoolean running=new AtomicBoolean();
    private static volatile Typeface[] current=new Typeface[ASSETS.length];
    private static volatile boolean complete;
    private static volatile long retry;
    private RsFonts(){}
    private static File file(Context context,int i){
        return new File(new File(context.getCacheDir(),"type"),ASSETS[i][0]+".ttf");
    }
    private static byte[] read(InputStream is,int max,String hash)throws Exception{
        try(InputStream stream=is;ByteArrayOutputStream data=new ByteArrayOutputStream()){
            byte[] buf=new byte[8192];
            int n;
            while((n=stream.read(buf))!=-1){
                if(n>max-data.size())throw new IOException();
                data.write(buf,0,n);
            }
            byte[] bytes=data.toByteArray();
            if(!MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(bytes),Base64.getDecoder().decode(hash)))
                throw new IOException("Unknown typeface");
            return bytes;
        }
    }
    private static Typeface cached(Context context,int n){
        File f=file(context,n);
        if(!f.isFile()||f.length()>FontContainer.MAX_OUTPUT)return null;
        try{
            read(new FileInputStream(f),FontContainer.MAX_OUTPUT,ASSETS[n][2]);
            return new Typeface.Builder(f).setFallback("sans-serif").build();
        }catch(Exception invalid){return null;}
    }
    static void restore(Context context){
        Typeface[] result=new Typeface[ASSETS.length];
        int ready=0;
        for(int i=0;i<result.length;i++)if((result[i]=cached(context,i))!=null)ready++;
        current=result;complete=ready==result.length;
    }
    static Typeface type(int weight,boolean hero){
        Typeface[] f=current;
        int n=hero?6:weight>=850?4:weight>=750?3:weight>=600?2:weight>=450?1:weight<=350?5:0;
        if(f[n]!=null)return f[n];
        return weight>=600&&f[2]!=null?f[2]:f[0];
    }
    private static boolean canRead(){
        if(on("offline")||on("eco")||!Net.signed())return false;
        ConnectivityManager manager=app.getSystemService(ConnectivityManager.class);
        return manager!=null&&manager.getActiveNetwork()!=null&&!manager.isActiveNetworkMetered();
    }
    static void prepare(){
        if(complete||RsResources.hasFonts()||SystemClock.elapsedRealtime()<retry||
            app.checkSelfPermission("android.permission.INTERNET")!=PackageManager.PERMISSION_GRANTED||
            !running.compareAndSet(false,true))return;
        int epoch=Net.epoch;
        Net.io.execute(()->{
            try{
                if(epoch!=Net.epoch||!canRead())return;
                retry=SystemClock.elapsedRealtime()+15*60*1000L;
                Typeface[] result=current.clone();
                int ready=0,loaded=0;
                for(int i=0;i<result.length;i++){
                    if(result[i]==null){
                        if(epoch!=Net.epoch||!canRead())break;
                        try{
                            result[i]=request(i);
                            if(result[i]!=null)loaded++;
                        }catch(Exception unavailable){
                            if(ready==0)break;
                        }
                    }
                    if(result[i]!=null)ready++;
                }
                // The next render can use all newly available faces. Never
                // rebuild a visible list seven times or move it during a drag.
                if(loaded>0){
                    current=result;
                    Journal.event("ui_typography",loaded);
                }
                complete=ready==result.length;
            }catch(RuntimeException unavailable){/* Built-in fallback. */}
            finally{running.set(false);}
        });
    }
    private static Typeface request(int i)throws Exception{
        HttpsURLConnection cn=(HttpsURLConnection)new URL("https://music.yandex.ru/fonts/"+ASSETS[i][0]+".woff").openConnection();
        cn.setInstanceFollowRedirects(false);cn.setUseCaches(false);
        cn.setConnectTimeout(5000);cn.setReadTimeout(10000);
        byte[] raw;
        try{
            if(cn.getResponseCode()!=200||cn.getContentLengthLong()>FontContainer.MAX_FILE)throw new IOException();
            raw=FontContainer.unpack(read(cn.getInputStream(),FontContainer.MAX_FILE,ASSETS[i][1]));
        }finally{cn.disconnect();}
        File f=file(app,i),dir=f.getParentFile();
        if(!dir.isDirectory()&&!dir.mkdirs()&&!dir.isDirectory())throw new IOException();
        File tmp=File.createTempFile("face-",".part",dir);
        try{
            try(FileOutputStream writer=new FileOutputStream(tmp)){writer.write(raw);}
            if(!tmp.renameTo(f))throw new IOException();
            return cached(app,i);
        }finally{if(tmp.isFile())tmp.delete();}
    }
}
