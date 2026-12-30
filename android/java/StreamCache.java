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
    volatile int flow;
    // The extractor serializes reads in RangeFile. Collect counters where
    // bytes actually arrive, not on memory hits or spectrum reads.
    private volatile long wireBytes,readMs,slowestRead,slowestOpen;
    private volatile int requests=1,slowReads;
    private final long connected=Journal.now();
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
        if(receiving.compareAndSet(c,null))MediaRequest.release(c);
    }
    private InputStream input(HttpsURLConnection c,long at,long len,String etag)throws IOException{
        try{
            String range=c.getHeaderField("Content-Range");
            if(c.getResponseCode()!=206||range==null||!range.startsWith("bytes "+at+"-")||total(c)!=len)throw new IOException("wrong range");
            if(etag!=null&&!etag.equals(c.getHeaderField("ETag")))throw new IOException("changed source");
            return new FilterInputStream(c.getInputStream()){
                @Override public int read(byte[] b,int off,int len)throws IOException{
                    long start=Journal.now();
                    int got=super.read(b,off,len);
                    long duration=Journal.elapsed(start);
                    if(got>0){
                        boolean first=wireBytes==0;
                        wireBytes+=got;
                        readMs+=duration;slowestRead=Math.max(slowestRead,duration);
                        if(first)Journal.event("stream_first_bytes",got,Journal.span(connected).n("read_ms",duration).n("flow",flow));
                        // Bound the detailed slow reads. The total and worst
                        // read remain available when the stream is closed.
                        if(duration>=350&&++slowReads<=6)Journal.event("stream_slow",duration,
                            new TraceLine().n("bytes",got).n("at",wireBytes-got).n("flow",flow));
                    }
                    return got;
                }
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
    private static final class PrefixStopped extends InterruptedIOException {}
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
                if(prefixLimit>0){
                    int allowed=AudioLead.allowedBudget(prefixLimit);
                    if(at>=allowed)throw new PrefixStopped();
                    prefixLimit=allowed;
                }
                try{
                    int limit=prefixLimit;
                    long begin=Journal.now();
                    c=rangeRequest.open(()->limit>0?Net.prefix(src.url,at,limit):Net.range(src.url,at));
                    receiving.set(c);
                    long cost=Journal.elapsed(begin);
                    slowestOpen=Math.max(slowestOpen,cost);
                    if(++requests<=8||cost>=500)Journal.event("stream_range_ms",cost,
                        new TraceLine().n("at",at).n("limit",limit).n("flow",flow));
                }
                catch(Net.Status e){rangeError=e;throw e;}
                // Preserve timeouts opening a resumed range for the same
                // prefix handoff as a timeout while reading the body.
                catch(java.net.SocketTimeoutException e){throw e;}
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
        try{return connect(t,src,q,persist,0);}
        catch(Net.Status refusal){throw refusal;}
        catch(IOException unavailable){return null;}
    }
    static StreamCache preview(Track t,Net.Stream src,String q,int limit)throws IOException{
        if(limit!=RangeFile.BLOCK&&limit!=2*RangeFile.BLOCK)throw new IllegalArgumentException("prefix");
        return connect(t,src,q,on("musicCache"),limit);
    }
    int warm(java.util.function.BooleanSupplier demanded)throws IOException{
        if(prefixLimit<=0)return 0;
        if(closed.get())throw new InterruptedIOException();
        try{
            // Recheck at the boundary, not on every 8 KiB read. A short
            // response may already have resumed with a smaller upper bound.
            return data.warm(prefixLimit,()->demanded.getAsBoolean()||
                wireBytes==RangeFile.BLOCK&&AudioLead.allowedBudget(prefixLimit)<=RangeFile.BLOCK);
        }catch(PrefixStopped stopped){
            // A disconnect in the second block leaves the first verified
            // block available to the decoder, even with no disk cache.
            if(wireBytes<RangeFile.BLOCK)throw stopped;
            return RangeFile.BLOCK;
        }
        finally{prefixLimit=0;}
    }
    private static StreamCache connect(Track t,Net.Stream src,String q,boolean persist,int prefix)throws IOException{
        if(!Net.signed()||on("offline"))return null;
        int snapshot=epoch;String uid=Net.uid();
        File dir=persist?folder(uid):null;
        long max=persist?Math.min(1073741824L,limit()):1073741824L;
        if(persist&&(max<=0||!dir.isDirectory()&&!dir.mkdirs()))dir=null;
        HttpsURLConnection conn=null;
        long start=Journal.now();
        try{
            conn=prefix>0?Net.prefix(src.url,0,prefix):Net.range(src.url,0);
            long length=total(conn);
            if(length<1||length>1073741824L||conn.getResponseCode()!=206)return null;
            // Keep a valid response even when persistent storage is full or
            // this track is larger than the user's cache budget.
            if(dir!=null&&(length>max||dir.getUsableSpace()<length+64000000L))dir=null;
            final File storage=dir;
            // Eviction may have to sort hundreds of entries. Do it on the
            // housekeeping worker while the decoder consumes its first block.
            StreamCache source=new StreamCache(t,src,q,conn,length,storage,snapshot,uid);
            conn=null;
            // A skipped suggestion must never evict a complete track to make
            // room for an entire file that the listener may never request.
            source.prefixLimit=prefix;
            if(storage==null||prefix>0)return source;
            File reserved=source.data.complete;
            cleanup.execute(()->{
                if(snapshot==epoch&&uid.equals(Net.uid())&&CacheFiles.streams(storage,
                        Math.max(0,limit()-length),System.currentTimeMillis(),name->forget(new File(storage,name)),reserved))
                    Offline.streamChanged();
            });
            return source;
        }catch(Net.Status s){
            if(s.code==416&&prefix==0)return null;
            throw s;
        }catch(Exception e){
            boolean cancelled=e instanceof InterruptedIOException&&!(e instanceof java.net.SocketTimeoutException);
            if(!Thread.currentThread().isInterrupted()&&!cancelled)
                Journal.event("stream_cache_fallback",prefix,Journal.span(start).error(e));
            if(e instanceof IOException)throw (IOException)e;
            throw new IOException(e);
        }finally{if(conn!=null)MediaRequest.release(conn);}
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
    byte[] header(long at,int limit)throws IOException{
        if(at<0||limit<=0||limit>RangeFile.PREFIX)throw new IOException();
        byte[] bytes=new byte[limit];int filled=0;
        while(filled<limit){
            int n=data.peek(at+filled,bytes,filled,limit-filled);
            if(n<=0)break;
            filled+=n;
        }
        if(filled==0)throw new EOFException();
        return filled==limit?bytes:Arrays.copyOf(bytes,filled);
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
            Journal.event("stream_stats",wireBytes,Journal.span(connected).n("flow",flow).n("ranges",requests)
                .n("read_ms",readMs).n("max_read_ms",slowestRead).n("max_open_ms",slowestOpen)
                .n("slow_reads",slowReads).n("disk",persistent()?1:0));
        });
    }
}
