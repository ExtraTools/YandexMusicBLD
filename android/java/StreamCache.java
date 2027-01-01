package app.local.yandexmusicbld;

import android.media.MediaDataSource;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.regex.*;
import javax.net.ssl.HttpsURLConnection;
import static app.local.yandexmusicbld.Core.*;

final class StreamCache extends MediaDataSource {
    private static final ExecutorService cleanup=Workers.pool("cache",1);
    private final RangeFile data;
    volatile int flow;
    // The extractor serializes reads in RangeFile. Collect counters where
    // bytes actually arrive, not on memory hits or spectrum reads.
    private final StreamCoverage coverage=new StreamCoverage();
    private long leadBytes;
    private volatile boolean started;
    void markStarted(){started=true;}
    private volatile long wireBytes,readMs,slowestRead,slowestOpen;
    private volatile int requests=1,slowReads;
    private final long connected=Journal.now();
    private final AtomicBoolean closed=new AtomicBoolean();
    private final String label,key;
    private final String trackId,quality,resource,validator,finalResource;
    private volatile boolean changedResource;
    private static final AtomicInteger nextKey=new AtomicInteger();
    private static volatile int epoch,cleared;
    private static final ConcurrentMap<File,Integer> writing=new ConcurrentHashMap<>();
    private final int ticket;
    private final String user;
    private final File location;
    boolean persistent(){return location!=null;}
    boolean published(){return data.published();}
    boolean usingDownload(){return data.usingDownload();}
    // Equal validators are meaningful only on the same resource. Reject
    // different signed URLs, variants, accounts and weak/missing validators.
    // Both URLs already belong to this session. Nothing is logged or saved.
    boolean useDownload(String owner,Track t,String q,Net.Stream src,DownloadFile.Receipt receipt,File file){
        if(closed.get()||!user.equals(owner)||!user.equals(Net.uid())||!trackId.equals(t.id)
                ||!quality.equals(q)||!resource.equals(src.url)||!label.equals(src.label)
                ||receipt==null||!receipt.matches(validator,finalResource))return false;
        MediaRequest previous;
        HttpsURLConnection body;
        synchronized(this){
            if(changedResource||closed.get()||!data.useDownload(file))return false;
            previous=rangeRequest;
            rangeRequest=new MediaRequest();
            body=receiving.getAndSet(null);
        }
        // Stop both a pending handshake and an open body. A later disk
        // failure may still fall back to HTTP through the fresh request.
        previous.cancel();
        MediaRequest.disconnect(body);
        return true;
    }

    static File folder(String user){return new File(app.getCacheDir(),"stream-"+user);}
    static File folder(){return folder(Net.uid());}
    static long limit(){return Math.max(0,number("audioMB",256))*1000000L;}
    private static final String[] QUALITIES={"lossless","high","normal","low"};
    private static String key(Track t,String quality){
        if(!Store.trackKey(t.id))throw new IllegalArgumentException();
        for(String q:QUALITIES)if(q.equals(quality))return t.id+"-"+q;
        return t.id+"-normal";
    }
    static File file(Track t,String quality){return new File(folder(),key(t,quality)+".audio");}
    static File find(Track t){
        if(!Net.signed()||t.local()||!on("musicCache")||cleared!=epoch)return null;
        File dir=folder();
        File preferred=new File(dir,key(t,get("quality"))+".audio");
        long now=System.currentTimeMillis();
        if(CacheFiles.fresh(preferred,now)&&(on("offline")||matchesRequest(preferred,get("quality"))))return preferred;
        if(on("offline"))for(String q:QUALITIES){
            File other=new File(dir,t.id+"-"+q+".audio");
            if(!other.equals(preferred)&&CacheFiles.fresh(other,now))return other;
        }
        return null;
    }
    // Older builds stored a lossy fallback under the requested lossless key.
    // Keep it for offline playback. Online, prefer the actual representation.
    static boolean matchesRequest(File file,String wanted){
        if(!"lossless".equals(wanted))return true;
        try{return "FLAC".equals(AudioHeader.inspect(file).codec);}
        catch(IOException missing){return false;}
    }
    // An online quality upgrade may have skipped a playable cached copy.
    // Use it only after a transport failure resolving the source. Never
    // reinterpret a service refusal, TLS error or user cancellation as offline.
    static File networkCopy(Track track,String owner,Exception failure){
        if(!(failure instanceof java.net.UnknownHostException||failure instanceof java.net.ConnectException||
                failure instanceof java.net.NoRouteToHostException||failure instanceof java.net.SocketTimeoutException))return null;
        if(!on("musicCache")||!Net.signed()||!owner.equals(Net.uid())||track.local()||cleared!=epoch)return null;
        int snapshot=epoch;
        File dir=folder(owner);
        long now=System.currentTimeMillis();
        for(String quality:QUALITIES){
            File candidate=new File(dir,key(track,quality)+".audio");
            if(!CacheFiles.fresh(candidate,now))continue;
            try{
                AudioHeader.inspect(candidate);
                if(epoch!=snapshot||!owner.equals(Net.uid())||!on("musicCache"))return null;
                return candidate;
            }catch(IOException unreadable){/* Try the next complete representation. */}
        }
        return null;
    }
    static File fallback(Track track,String wanted,Net.Stream src){
        if(!"lossless".equals(wanted)||!on("musicCache")||!Net.signed()||cleared!=epoch
                ||src.tier.isEmpty()||"lossless".equals(src.tier)||src.label.startsWith("FLAC"))return null;
        long now=System.currentTimeMillis();
        for(String q:new String[]{src.tier,wanted}){
            File hit=file(track,q);
            if(!CacheFiles.fresh(hit,now))continue;
            String saved=label(hit);
            if(!saved.equals(src.label)&&!saved.startsWith(src.label+" · "))continue;
            try{
                if(src.label.startsWith(AudioHeader.inspect(hit).codec))return hit;
            }catch(IOException ignored){}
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
    private static synchronized void clear(File existing,String user){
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
    static void trim(){trimAsync(false);}
    static void trimDuringScan(){trimAsync(true);}
    private static void trimAsync(boolean scanning){
        String user=Net.uid();
        cleanup.execute(()->{
            if(!user.equals(Net.uid()))return;
            boolean changed=trim(folder(user),limit());
            if(changed||!scanning)Offline.streamChanged();
        });
    }
    static void forget(File file){
        File dir=file.getParentFile();if(dir==null||!dir.getName().startsWith("stream-"))return;
        String id=dir.getName().substring(7);
        String name=file.getName().replace(".audio","");
        prefs.edit().remove("cached."+id+"."+name).apply();
    }
    static boolean trim(File dir,long maximum){
        return CacheFiles.streams(dir,maximum,System.currentTimeMillis(),name->forget(new File(dir,name)));
    }

    private static final Pattern RANGE=Pattern.compile("bytes ([0-9]+)-([0-9]+)/([0-9]+)");
    static final class InvalidRange extends IOException {
        InvalidRange(String message){super(message);}
    }
    private static final class Slice {
        final long total,bytes;
        Slice(long total,long bytes){this.total=total;this.bytes=bytes;}
    }
    private static Slice slice(HttpsURLConnection c,long at)throws IOException{
        if(c.getResponseCode()!=206)return null;
        String range=c.getHeaderField("Content-Range");
        Matcher match=RANGE.matcher(range==null?"":range);
        if(!match.matches())throw new InvalidRange("invalid range");
        try{
            long first=Long.parseLong(match.group(1)),last=Long.parseLong(match.group(2));
            long total=Long.parseLong(match.group(3));
            long bytes=c.getContentLengthLong();
            if(first!=at||last<first||last>=total||bytes>=0&&bytes!=last-first+1)
                throw new InvalidRange("inconsistent range");
            return new Slice(total,last-first+1);
        }catch(NumberFormatException e){throw new InvalidRange("invalid range length");}
    }
    private void release(HttpsURLConnection c){
        if(receiving.compareAndSet(c,null))MediaRequest.release(c);
    }
    private InputStream input(HttpsURLConnection c,long at,long len,String etag,Slice initial)throws IOException{
        try{
            // The first response was already checked by connect(). Every
            // resumed body must describe the same resource and exact offset.
            Slice response=initial!=null?initial:slice(c,at);
            if(initial==null){
                if(response==null||response.total!=len)throw new InvalidRange("wrong range");
                // A CDN can redirect a later range somewhere else. This can
                // still play, but a live switch no longer has one resource.
                if(!finalResource.equals(c.getURL().toExternalForm()))synchronized(this){
                    changedResource=true;
                    if(data.usingDownload())throw new InterruptedIOException();
                }
                if(etag!=null&&!etag.equals(c.getHeaderField("ETag")))throw new InvalidRange("changed source");
            }
            return new FilterInputStream(c.getInputStream()){
                // Content-Length is optional. Never use trailing bytes beyond
                // the declared range, even from a chunked response.
                private long remaining=response.bytes;
                @Override public int read(byte[] b,int off,int len)throws IOException{
                    if(remaining==0)return len==0?0:-1;
                    long start=Journal.now();
                    int got=super.read(b,off,(int)Math.min(len,remaining));
                    long duration=Journal.elapsed(start);
                    if(got>0){
                        coverage.read(at+response.bytes-remaining,got);
                        if(prefixLimit>0)leadBytes+=got;
                        remaining-=got;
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
        }catch(IOException|RuntimeException e){
            // Retrying a changed representation could mix two tracks on
            // disk. Keep verified pages readable, but stop opening ranges.
            if(e instanceof InvalidRange)rangeError=(InvalidRange)e;
            release(c);throw e;
        }
    }
    // RangeFile opens one response at a time. Keep that socket reachable
    // through getInputStream() and the body, even before the first byte
    // arrives. Disk maintenance must not delay a skip.
    private final AtomicReference<HttpsURLConnection> receiving=new AtomicReference<>();
    private volatile MediaRequest rangeRequest=new MediaRequest();
    private volatile IOException rangeError;
    private volatile int prefixLimit;
    private static final class PrefixStopped extends InterruptedIOException {}
    Net.Status refusal(){
        IOException error=rangeError;
        return error instanceof Net.Status&&((Net.Status)error).code!=416?(Net.Status)error:null;
    }
    private StreamCache(Track t,Net.Stream src,String q,HttpsURLConnection conn,Slice first,File dir,int epochSnapshot,String userId)throws IOException{
        ticket=epochSnapshot;user=userId;location=dir;label=src.label;
        String tier="lossless".equals(q)&&!src.tier.isEmpty()?src.tier:q;
        key=dir==null?"":key(t,tier);
        long length=first.total;
        String etag=conn.getHeaderField("ETag");
        trackId=t.id;quality=q;resource=src.url;validator=etag;finalResource=conn.getURL().toExternalForm();
        receiving.set(conn);
        RangeFile.Source source=at->{
            if(closed.get()||!user.equals(Net.uid())||on("offline"))throw new InterruptedIOException();
            // Resume short transfers, but do not repeat rejected ranges
            // even if the extractor retries the same read.
            if(rangeError!=null)throw rangeError;
            HttpsURLConnection c=receiving.get();
            if(at!=0&&c!=null){release(c);c=null;}
            Slice initial=c!=null?first:null;
            if(c==null){
                if(prefixLimit>0){
                    int allowed=AudioLead.allowedBudget(prefixLimit);
                    if(at>=allowed)throw new PrefixStopped();
                    prefixLimit=allowed;
                }
                try{
                    int limit=prefixLimit;
                    long begin=Journal.now();
                    MediaRequest request;
                    synchronized(this){
                        if(closed.get()||usingDownload())throw new InterruptedIOException();
                        request=rangeRequest;
                    }
                    c=request.open(()->limit>0?Net.prefix(src.url,at,limit):Net.range(src.url,at));
                    receiving.set(c);
                    if(request!=rangeRequest||closed.get()||usingDownload()){
                        release(c);throw new InterruptedIOException();
                    }
                    long cost=Journal.elapsed(begin);
                    slowestOpen=Math.max(slowestOpen,cost);
                    if(++requests<=8||cost>=500)Journal.event("stream_range_ms",cost,
                        new TraceLine().n("at",at).n("limit",limit).n("flow",flow));
                }
                catch(Net.Status e){if(!usingDownload())rangeError=e;throw e;}
                // Preserve timeouts opening a resumed range for the same
                // prefix handoff as a timeout while reading the body.
                catch(java.net.SocketTimeoutException e){throw e;}
                catch(Exception e){throw new IOException(e);}
            }
            if(closed.get()){release(c);throw new InterruptedIOException();}
            return input(c,at,length,etag,initial);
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
        if(rangeError!=null||epoch!=ticket||!user.equals(Net.uid())||!on("musicCache"))return;
        try{
            // The user may lower the budget during playback.
            if(file.length>limit())return;
            if(key.endsWith("-lossless")&&!matchesRequest(file.inProgress,"lossless"))return;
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
            Slice first=slice(conn,0);
            if(first==null||first.total>1073741824L)return null;
            long length=first.total;
            // Keep a valid response even when persistent storage is full or
            // this track is larger than the user's cache budget.
            if(dir!=null&&(length>max||!CacheFiles.canStage(dir.getUsableSpace(),length)))dir=null;
            // Trim once, when a completed file is committed. A single
            // read or a skipped preview must not evict an entire track.
            StreamCache source=new StreamCache(t,src,q,conn,first,dir,snapshot,uid);
            conn=null;
            source.prefixLimit=prefix;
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
    private volatile FlacMp4 mapped;
    private volatile AudioHeader mappedHeader;
    MediaDataSource decoder()throws IOException{
        if(!label.startsWith("FLAC"))return this;
        FlacMp4 view=FlacMp4.open(this);
        if(view==null)return this;
        // The native index has already produced a verified STREAMINFO,
        // even for a moov at the very end. No extra HTTP range or disk read.
        byte[] prefix=new byte[42];
        if(view.readAt(0,prefix,0,prefix.length)==prefix.length)
            mappedHeader=AudioHeader.read(prefix,prefix.length);
        mapped=view;
        Journal.event("flac_seek_points",view.seekPoints(),new TraceLine().n("flow",flow));
        return view;
    }
    MediaDataSource bufferedView(){
        MediaDataSource bytes=new MediaDataSource(){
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
        FlacMp4 view=mapped;
        return view==null?bytes:view.view(bytes);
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
    AudioHeader audio(){return mappedHeader!=null?mappedHeader:data.audio;}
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
            // The synchronized close has joined the last extractor read.
            // These are response payloads, excluding headers, socket buffers
            // and bytes read by the platform's direct playback fallback.
            TraceLine stats=Journal.span(connected).n("flow",flow).n("ranges",requests)
                .n("read_ms",readMs).n("max_read_ms",slowestRead).n("max_open_ms",slowestOpen)
                .n("slow_reads",slowReads).n("disk",persistent()?1:0)
                .n("length",data.length).n("lead_b",leadBytes).n("saved_b",data.savedBytes()).n("started",started?1:0);
            long repeated=coverage.repeats(wireBytes);
            if(repeated>=0)stats.n("repeat_b",repeated);
            Journal.event("stream_stats",wireBytes,stats);
        });
    }
}
