package app.local.yandexmusicbld;

import android.media.MediaDataSource;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.net.ssl.HttpsURLConnection;
import static app.local.yandexmusicbld.Core.*;

final class StreamCache extends MediaDataSource {
    private static final ExecutorService cleanup=Executors.newSingleThreadExecutor();
    private final RangeFile data;
    private final AtomicBoolean closed=new AtomicBoolean();
    private final String label,key;
    private static final AtomicInteger nextKey=new AtomicInteger();
    private static volatile int epoch;
    private final int ticket;
    private final String user;
    private final File location;

    static File folder(){return new File(app.getCacheDir(),"stream-"+Net.uid());}
    static long limit(){return Math.max(0,number("audioMB",256))*1000000L;}
    private static String key(Track t,String quality){
        if(!Store.trackKey(t.id))throw new IllegalArgumentException();
        String q=quality.matches("lossless|high|normal|low")?quality:"normal";
        return t.id+"-"+q;
    }
    static File file(Track t,String quality){return new File(folder(),key(t,quality)+".audio");}
    static File find(Track t){
        if(!Net.signed()||t.local()||!on("musicCache"))return null;
        File preferred=file(t,get("quality"));
        long now=System.currentTimeMillis();
        if(CacheFiles.fresh(preferred,now))return preferred;
        if(on("offline"))for(String q:new String[]{"lossless","high","normal","low"}){
            File other=file(t,q);if(CacheFiles.fresh(other,now))return other;
        }
        return null;
    }
    static String label(File file){
        String name=file.getName().replace(".audio","");
        return get("cached."+Net.uid()+"."+name);
    }
    static void clear(File folder){
        epoch++;
        cleanup.execute(()->{
            File[] files=folder.listFiles();
            if(files!=null)for(File f:files)if(f.isFile()&&f.delete()&&f.getName().endsWith(".audio"))forget(f);
            Offline.refresh();Net.ui.post(Core::update);
        });
    }
    static void trim(){File folder=folder();cleanup.execute(()->{trim(folder,limit());Offline.refresh();});}
    static void forget(File file){
        File dir=file.getParentFile();if(dir==null||!dir.getName().startsWith("stream-"))return;
        String id=dir.getName().substring(7);
        String name=file.getName().replace(".audio","");
        prefs.edit().remove("cached."+id+"."+name).apply();
    }
    static void trim(File dir,long maximum){
        CacheFiles.streams(dir,maximum,System.currentTimeMillis(),name->forget(new File(dir,name)));
    }

    private static long total(HttpsURLConnection c)throws IOException{
        if(c.getResponseCode()==200)return c.getContentLengthLong();
        String range=c.getHeaderField("Content-Range");
        if(range==null||!range.matches("bytes [0-9]+-[0-9]+/[0-9]+"))throw new IOException();
        try{return Long.parseLong(range.substring(range.indexOf('/')+1));}
        catch(NumberFormatException e){throw new IOException(e);}
    }
    private static InputStream input(HttpsURLConnection c,long at,long len,String etag)throws IOException{
        try{
            if(at>0){
                String range=c.getHeaderField("Content-Range");
                if(c.getResponseCode()!=206||range==null||!range.startsWith("bytes "+at+"-")||total(c)!=len)throw new IOException("wrong range");
                if(etag!=null&&!etag.equals(c.getHeaderField("ETag")))throw new IOException("changed source");
            }
            return new FilterInputStream(c.getInputStream()){
                @Override public void close()throws IOException{try{super.close();}finally{c.disconnect();}}
            };
        }catch(IOException e){c.disconnect();throw e;}
    }
    private volatile HttpsURLConnection initial;
    private volatile Net.Status refused;
    Net.Status refusal(){return refused;}
    private StreamCache(Track t,Net.Stream src,String q,HttpsURLConnection conn,long length,File dir,int epochSnapshot,String userId)throws IOException{
        ticket=epochSnapshot;user=userId;location=dir;key=key(t,q);label=src.label;
        String etag=conn.getHeaderField("ETag");
        initial=conn;
        File pending=new File(dir,key+"-"+nextKey.incrementAndGet()+".part");
        data=new RangeFile(pending,new File(dir,key+".audio"),length,at->{
            if(closed.get()||!user.equals(Net.uid())||on("offline"))throw new InterruptedIOException();
            if(refused!=null)throw refused;
            HttpsURLConnection c=initial;initial=null;
            if(at!=0&&c!=null){c.disconnect();c=null;}
            if(c==null){
                try{c=Net.range(src.url,at);}
                catch(Net.Status e){if(e.code!=416)refused=e;throw e;}
                catch(Exception e){throw new IOException(e);}
            }
            return input(c,at,length,etag);
        });
    }
    // Called off the main thread. A server without byte range support uses
    // Android's direct network playback instead of a second full download.
    static StreamCache open(Track t,Net.Stream src,String q)throws Net.Status{
        if(!on("musicCache")||!Net.signed()||on("offline"))return null;
        File dir=folder();int snapshot=epoch;String uid=Net.uid();long max=limit();
        if(max<=0||(!dir.isDirectory()&&!dir.mkdirs()))return null;
        HttpsURLConnection conn=null;
        try{
            conn=Net.range(src.url,0);
            long length=total(conn);
            if(length<1||length>Math.min(1073741824L,max)||dir.getUsableSpace()<length+64000000L||conn.getResponseCode()!=206)return null;
            trim(dir,max-length);
            StreamCache source=new StreamCache(t,src,q,conn,length,dir,snapshot,uid);
            conn=null;return source;
        }catch(Net.Status s){
            if(s.code==416)return null;
            throw s;
        }catch(Exception e){Journal.event("stream_cache_fallback",0);return null;}
        finally{if(conn!=null)conn.disconnect();}
    }
    @Override public int readAt(long at,byte[] buf,int off,int size)throws IOException{
        if(closed.get())throw new InterruptedIOException();
        return data.readAt(at,buf,off,size);
    }
    AudioHeader audio(){return data.audio;}
    @Override public long getSize(){return data.length;}
    @Override public void close(){
        if(!closed.compareAndSet(false,true))return;
        cleanup.execute(()->{
            if(initial!=null)initial.disconnect();
            data.cancel();
            try{data.close();}catch(IOException ignored){}
            if(data.published()){
                if(epoch!=ticket||!user.equals(Net.uid()))data.complete.delete();
                else put("cached."+user+"."+key,data.audio!=null?data.audio.describe(label):label);
                trim(location,limit());Offline.refresh();
            }
        });
    }
}
