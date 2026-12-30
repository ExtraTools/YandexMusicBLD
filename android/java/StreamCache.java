package app.local.yandexmusicbld;

import android.media.MediaDataSource;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.net.ssl.HttpsURLConnection;
import static app.local.yandexmusicbld.Core.*;

final class StreamCache extends MediaDataSource {
    private static final ExecutorService cleanup=Workers.pool("cache",1);
    private final RangeFile data;
    private final AtomicBoolean closed=new AtomicBoolean();
    private final String label,key;
    private static final AtomicInteger nextKey=new AtomicInteger();
    private static volatile int epoch,cleared;
    private static final ConcurrentMap<File,Integer> writing=new ConcurrentHashMap<>();
    private final int ticket;
    private final String user;
    private final File location;
    boolean persistent(){return location!=null;}

    static File folder(String user){return new File(app.getCacheDir(),"stream-"+user);}
    static File folder(){return folder(Net.uid());}
    static long limit(){return Math.max(0,number("audioMB",256))*1000000L;}
    private static String key(Track t,String quality){
        if(!Store.trackKey(t.id))throw new IllegalArgumentException();
        String q=quality.matches("lossless|high|normal|low")?quality:"normal";
        return t.id+"-"+q;
    }
    static File file(Track t,String quality){return new File(folder(),key(t,quality)+".audio");}
    static File find(Track t){
        if(!Net.signed()||t.local()||!on("musicCache")||cleared!=epoch)return null;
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
    static void clear(File existing){clear(existing,Net.uid());}
    static void clearUser(String user){
        if(user.equals(Net.uid()))clear(null,user);
    }
    private static void clear(File existing,String user){
        int generation=++epoch;
        cleanup.execute(()->{
            try{
                File folder=existing!=null?existing:folder(user);
                File[] files=folder.listFiles();
                if(files!=null)for(File f:files){
                    Integer owner=writing.get(f);
                    if(owner!=null&&owner>=generation)continue;
                    if(f.isFile()&&f.delete()&&f.getName().endsWith(".audio"))forget(f);
                }
            }finally{cleared=generation;Offline.streamChanged();}
        });
    }
    static void trim(){
        String user=Net.uid();
        cleanup.execute(()->{if(user.equals(Net.uid())){trim(folder(user),limit());Offline.streamChanged();}});
    }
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
    private void release(HttpsURLConnection c){
        if(receiving.compareAndSet(c,null))c.disconnect();
    }
    private InputStream input(HttpsURLConnection c,long at,long len,String etag)throws IOException{
        try{
            String range=c.getHeaderField("Content-Range");
            if(c.getResponseCode()!=206||range==null||!range.startsWith("bytes "+at+"-")||total(c)!=len)throw new IOException("wrong range");
            if(etag!=null&&!etag.equals(c.getHeaderField("ETag")))throw new IOException("changed source");
            return new FilterInputStream(c.getInputStream()){
                @Override public void close()throws IOException{try{super.close();}finally{release(c);}}
            };
        }catch(IOException|RuntimeException e){release(c);throw e;}
    }
    // RangeFile opens one response at a time. Keep that socket reachable
    // through getInputStream() and the body, even before the first byte
    // arrives. Disk maintenance must not delay a skip.
    private final AtomicReference<HttpsURLConnection> receiving=new AtomicReference<>();
    private final MediaRequest rangeRequest=new MediaRequest();
    private volatile Net.Status rangeError;
    private volatile int prefixLimit;
    Net.Status refusal(){
        Net.Status error=rangeError;
        return error!=null&&error.code!=416?error:null;
    }
    private StreamCache(Track t,Net.Stream src,String q,HttpsURLConnection conn,long length,File dir,int epochSnapshot,String userId)throws IOException{
        ticket=epochSnapshot;user=userId;location=dir;key=dir==null?"":key(t,q);label=src.label;
        String etag=conn.getHeaderField("ETag");
        receiving.set(conn);
        RangeFile.Source source=at->{
            if(closed.get()||!user.equals(Net.uid())||on("offline"))throw new InterruptedIOException();
            // Resume short transfers, but do not repeat rejected ranges
            // even if the extractor retries the same read.
            if(rangeError!=null)throw rangeError;
            HttpsURLConnection c=receiving.get();
            if(at!=0&&c!=null){release(c);c=null;}
            if(c==null){
                try{
                    int limit=prefixLimit;
                    c=rangeRequest.open(()->Net.range(src.url,at,limit>0?limit-1L:-1));
                    receiving.set(c);
                }
                catch(Net.Status e){rangeError=e;throw e;}
                catch(Exception e){throw new IOException(e);}
            }
            if(closed.get()){release(c);throw new InterruptedIOException();}
            return input(c,at,length,etag);
        };
        if(dir==null){
            data=new RangeFile(length,source,t.ms);
            return;
        }
        File pending=new File(dir,key+"-"+nextKey.incrementAndGet()+".part");
        writing.put(pending,ticket);
        try{
            data=new RangeFile(pending,new File(dir,key+".audio"),length,source,
                file->cleanup.execute(()->commit(file)));
        }catch(IOException|RuntimeException failure){
            writing.remove(pending);
            throw failure;
        }
    }
    // Serialize the atomic rename with clears and trimming, without
    // delaying the extractor's last read. A stale deck never deletes
    // a file another decoder published under the same track key.
    private void commit(RangeFile file){
        if(epoch!=ticket||!user.equals(Net.uid())||!on("musicCache"))return;
        try{
            if(!file.publish())return;
            put("cached."+user+"."+key,file.audio!=null?file.audio.describe(label):label);
            trim(location,limit());Offline.streamChanged();
        }catch(IOException failure){Journal.event("stream_cache_write_error",0);}
    }
    // Called off the main thread. A server without byte range support uses
    // Android's direct network playback instead of a second full download.
    static StreamCache open(Track t,Net.Stream src,String q)throws Net.Status{
        return on("musicCache")?connect(t,src,q,true):null;
    }
    // With persistent caching disabled, share a bounded input window
    // between the extractor and the quality display. No temporary file,
    // offline entry, extra header request or background cache sweep.
    static StreamCache playback(Track t,Net.Stream src,String q)throws Net.Status{
        return connect(t,src,q,on("musicCache"));
    }
    private static StreamCache connect(Track t,Net.Stream src,String q,boolean persist)throws Net.Status{
        return connect(t,src,q,persist,0);
    }
    static StreamCache preview(Track t,Net.Stream src,String q,int limit)throws Net.Status{
        if(limit!=RangeFile.BLOCK&&limit!=2*RangeFile.BLOCK)throw new IllegalArgumentException("prefix");
        return connect(t,src,q,on("musicCache"),limit);
    }
    int warm(java.util.function.BooleanSupplier demanded)throws IOException{
        int until=(int)Math.min(data.length,prefixLimit),offset=0;
        if(until<=0)return 0;
        byte[] scratch=new byte[16384];
        try{
            do{
                int count=readAt(offset,scratch,0,Math.min(until-offset,offset==0?8192:scratch.length));
                if(count<=0)throw new EOFException();
                offset+=count;
            }while(offset<until&&!demanded.getAsBoolean());
            return offset;
        }finally{
            data.park();
            prefixLimit=0;
        }
    }
    private static StreamCache connect(Track t,Net.Stream src,String q,boolean persist,int prefix)throws Net.Status{
        if(!Net.signed()||on("offline"))return null;
        int snapshot=epoch;String uid=Net.uid();
        File dir=persist?folder(uid):null;
        long max=persist?Math.min(1073741824L,limit()):1073741824L;
        if(max<=0||persist&&!dir.isDirectory()&&!dir.mkdirs())return null;
        HttpsURLConnection conn=null;
        try{
            conn=Net.range(src.url,0,prefix>0?prefix-1L:-1);
            long length=total(conn);
            if(length<1||length>max||conn.getResponseCode()!=206||
                    persist&&dir.getUsableSpace()<length+64000000L)return null;
            // Eviction may have to sort hundreds of entries. Do it on the
            // housekeeping worker while the decoder consumes its first block.
            StreamCache source=new StreamCache(t,src,q,conn,length,dir,snapshot,uid);
            conn=null;
            // A skipped suggestion must never evict a complete track to make
            // room for an entire file that the listener may never request.
            source.prefixLimit=prefix;
            if(!persist||prefix>0)return source;
            File reserved=source.data.complete;
            cleanup.execute(()->{
                if(snapshot==epoch&&uid.equals(Net.uid())&&CacheFiles.streams(dir,
                        Math.max(0,limit()-length),System.currentTimeMillis(),name->forget(new File(dir,name)),reserved))
                    Offline.streamChanged();
            });
            return source;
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
    // This view never owns or closes the player's source. It exposes only
    // bytes received for playback, even when streaming without disk cache.
    MediaDataSource bufferedView(){
        return new MediaDataSource(){
            @Override public int readAt(long at,byte[] buf,int off,int size)throws IOException{
                int done=0;
                while(done<size){
                    int n=done==0?data.follow(at,buf,off,size):data.peek(at+done,buf,off+done,size-done);
                    if(n<=0)break;
                    done+=n;
                }
                return done==0&&size>0?-1:done;
            }
            @Override public long getSize(){return data.length;}
            @Override public void close(){}
        };
    }
    AudioHeader audio(){return data.audio;}
    @Override public long getSize(){return data.length;}
    @Override public void close(){
        if(!closed.compareAndSet(false,true))return;
        data.signalCancel();
        rangeRequest.cancel();
        MediaRequest.disconnect(receiving.getAndSet(null));
        cleanup.execute(()->{
            data.cancel();
            try{data.close();}catch(IOException ignored){}
            finally{if(persistent())writing.remove(data.inProgress);}
        });
    }
}
