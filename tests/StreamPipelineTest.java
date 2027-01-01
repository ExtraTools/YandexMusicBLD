package app.local.yandexmusicbld;

import java.io.*;
import java.net.URL;
import java.nio.file.*;
import java.security.cert.Certificate;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.HttpsURLConnection;

// Small host substitutes for Android preferences, logging and HTTP.
class Core {
    static final Core app=new Core(),prefs=app;
    static int mb=1;
    static boolean offline,wifiOnly,cache=true;
    static class Track {
        final String id;
        int ms=20000;
        boolean local(){return false;}
        Track(String key){id=key;}
    }
    File getCacheDir(){return new File(System.getProperty("java.io.tmpdir"));}
    static int number(String key,int def){return mb;}
    static boolean on(String key){
        return key.equals("musicCache")?cache:key.equals("offline")?offline:key.equals("wifi")&&wifiOnly;
    }
    static final Map<String,String> values=new ConcurrentHashMap<>();
    static String get(String key){return values.getOrDefault(key,key.equals("quality")?"high":"");}
    static void put(String key,String value){values.put(key,value);}
    Core edit(){return this;}
    Core remove(String key){values.remove(key);return this;}
    void apply(){}
}
class TraceLine {
    final Map<String,Long> values=new HashMap<>();
    TraceLine n(String key,long val){values.put(key,val);return this;}
    TraceLine error(Exception e){return this;}
}
class Journal {
    static volatile Map<String,Long> last;
    static void event(Object... args){
        if("stream_stats".equals(args[0])){
            TraceLine stats=(TraceLine)args[2];
            stats.n("bytes",((Number)args[1]).longValue());last=stats.values;
        }
    }
    static long now(){return 0;}
    static long elapsed(long val){return 0;}
    static TraceLine span(long value){return new TraceLine();}
}
class Transfers {static boolean saved(Core.Track t){return false;}}
class Offline {static int changes;static void streamChanged(){changes++;}}
class Store {static boolean trackKey(String id){return TrackKey.valid(id);}}
class Net {
    static class Status extends IOException {
        final int code;
        Status(int code){this.code=code;}
    }
    static class Stream {String label="FLAC",url="fake",tier="";}
    static String user="1";
    static boolean signed(){return !user.isEmpty();}
    static String uid(){return user;}
    static int network=PrefetchNetwork.WIFI,lookups;
    static int prefetchTransport(){return network;}
    static int transport(){return PrefetchNetwork.physical(network);}
    static void station(int epoch,MediaRequest owner,Runnable task){owner.run(task);}
    static void guard()throws IOException{MediaRequest.check();}
    static Stream source(Core.Track t,String quality){
        lookups++;
        if(mode.equals("lostWifi"))network=PrefetchNetwork.OTHER;
        return new Stream();
    }
    static final byte[] track=new byte[500000];
    static {new Random(191).nextBytes(track);}
    static String mode="";
    static int headers,bytes;
    static Fake nextRange,lastPrefix;
    static final List<Long> requests=new ArrayList<>();
    static HttpsURLConnection prefix(String link,long at,int limit)throws IOException{
        requests.add(at);
        if(mode.equals("timeout"))throw new java.net.SocketTimeoutException();
        return lastPrefix=new Fake((int)at,Math.min(track.length,limit));
    }
    static HttpsURLConnection range(String link,long at)throws IOException{
        requests.add(at);
        if(nextRange!=null){
            Fake reply=nextRange;nextRange=null;
            if(reply.at!=at)throw new AssertionError("unexpected offset "+at);
            // Same ownership boundary as Net.open: headers can stall before
            // a connection has been handed to the reader of the body.
            MediaRequest.watch(reply);
            try{reply.headers();return reply;}
            finally{MediaRequest.detach(reply);}
        }
        if(mode.equals("start416"))throw new Status(416);
        if(at>0&&mode.equals("timeout"))throw new java.net.SocketTimeoutException();
        if(at>0&&mode.startsWith("4"))throw new Status(Integer.parseInt(mode));
        return new Fake((int)at,track.length);
    }
    static class Fake extends HttpsURLConnection {
        final int at,end;
        volatile boolean disconnected;
        void headers()throws IOException{}
        Fake(int at,int end)throws IOException{
            super(new URL("https://unused.invalid/"+(mode.equals("redirect")&&at>0?"other":"")));
            this.at=at;this.end=end;
        }
        public int getResponseCode(){return mode.equals("200")?200:206;}
        public String getHeaderField(String name){
            if(name.equals("ETag")&&(mode.equals("saved")||mode.equals("redirect")))return "\"stable\"";
            if(name.equals("ETag"))return at>0&&mode.equals("etag")?"changed":"same";
            if(!name.equals("Content-Range"))return null;
            headers++;
            int start=mode.equals("offset")?at+1:at;
            int last=mode.equals("last")?end:end-1;
            if(mode.equals("chunk")&&at==0)last=3430;
            return "bytes "+start+"-"+last+"/"+track.length;
        }
        public long getContentLengthLong(){return mode.equals("chunk")?-1:mode.equals("size")?end-at-1:end-at;}
        public InputStream getInputStream(){
            return new ByteArrayInputStream(track,at,mode.equals("short")&&at==0?3431:end-at){
                @Override public int read(byte[] out,int dest,int len){
                    if(disconnected)throw new IllegalStateException("response already disconnected");
                    int n=super.read(out,dest,len);
                    if(n>=0)bytes+=n;
                    return n;
                }
            };
        }
        public void disconnect(){disconnected=true;}
        public void connect(){throw new AssertionError();}
        public boolean usingProxy(){return false;}
        public String getCipherSuite(){return "test";}
        public Certificate[] getLocalCertificates(){return null;}
        public Certificate[] getServerCertificates(){return null;}
    }
}

public class StreamPipelineTest {
    static ExecutorService cleanup;
    static final Core.Track song=new Core.Track("8"),old=new Core.Track("4");
    static void check(boolean ok){if(!ok)throw new AssertionError(Net.mode+" "+Net.requests);}
    static StreamCache open(String mode)throws Exception{
        Net.mode=mode;Net.requests.clear();Net.bytes=0;
        return StreamCache.playback(song,new Net.Stream(),"high");
    }
    static void barrier()throws Exception{cleanup.submit(()->{}).get(5,TimeUnit.SECONDS);}
    static void readAll(StreamCache stream)throws Exception{
        byte[] result=new byte[Net.track.length];
        for(int i=0;i<result.length;){
            int n=stream.readAt(i,result,i,result.length-i);
            check(n>0);i+=n;
        }
        check(Arrays.equals(Net.track,result));
    }
    static void rejected(String mode,File target)throws Exception{
        try(StreamCache stream=open("")){
            byte[] data=new byte[1];
            check(stream.readAt(0,data,0,1)==1);
            Net.mode=mode;
            for(int i=0;i<5;i++)try{
                stream.readAt(220000,data,0,1);
                throw new AssertionError("invalid range accepted");
            }catch(IOException expected){}
            check((stream.refusal()!=null)==(mode.equals("429")||mode.equals("451")));
            // Repeated failed seeks must neither refetch those headers nor
            // prevent a rewind within a previously verified page.
            check(stream.readAt(0,data,0,1)==1&&data[0]==Net.track[0]);
            check(Net.requests.size()==2&&Net.bytes==RangeFile.PREFIX);
            Net.mode="";
            try{readAll(stream);throw new AssertionError("mixed response published");}
            catch(IOException expected){check(Net.requests.size()==2);}
        }
        barrier();
        check(!target.exists()&&StreamCache.folder().list().length==0);
    }
    static void lead()throws Exception{
        Core.wifiOnly=true;
        for(String mode:new String[]{"noLink","lostWifi","offset","timeout"}){
            Net.requests.clear();Net.lookups=0;Net.mode=mode;
            Net.network=mode.equals("noLink")?PrefetchNetwork.NONE:PrefetchNetwork.WIFI;
            AudioLead lead=new AudioLead(song,"high",1,2*RangeFile.BLOCK,1);
            try{
                Net.Stream source=lead.take();
                check((source==null)==mode.equals("noLink")&&!lead.hasPrefix());
                check(Net.lookups==(mode.equals("noLink")?0:1));
                check(Net.requests.size()==(mode.equals("noLink")||mode.equals("lostWifi")?0:1));
                check(lead.triedRange()==mode.equals("offset"));
            }finally{lead.cancel();}
        }
        Net.mode="";Net.network=PrefetchNetwork.METERED_WIFI;
        for(boolean expire:new boolean[]{false,true}){
            Net.requests.clear();Net.lookups=0;Net.bytes=0;
            AudioLead parked=new AudioLead(song,"high",1,2*RangeFile.BLOCK,1);
            try{
                check(parked.hasPrefix()&&Net.lastPrefix.disconnected&&Net.bytes==RangeFile.BLOCK);
                if(expire){
                    android.os.SystemClock.now+=299999;
                    check(parked.hasPrefix());
                    android.os.SystemClock.now++;
                    check(!parked.hasPrefix()&&parked.take()==null);
                }else parked.cancel();
                check(!parked.hasPrefix()&&parked.transfer()==null&&Net.lookups==1&&Net.requests.size()==1);
            }finally{parked.cancel();android.os.SystemClock.now=0;}
        }
        Core.wifiOnly=false;Net.network=PrefetchNetwork.WIFI;
        barrier();
    }
    public static void main(String[] args)throws Exception{
        // A FIFO barrier on the actual cleanup pool avoids sleeps and gives
        // the clear/commit race a reproducible order, even on a slow host.
        java.lang.reflect.Field field=StreamCache.class.getDeclaredField("cleanup");
        field.setAccessible(true);
        cleanup=(ExecutorService)field.get(null);
        try{
            File dir=StreamCache.folder();check(dir.mkdirs());
            File prior=StreamCache.file(old,"high"),target=StreamCache.file(song,"high");
            Files.write(prior.toPath(),new byte[850000]);
            check(prior.setLastModified(System.currentTimeMillis()-10000));
            try(StreamCache stream=open("")){
                check(stream!=null&&stream.persistent());
                check(stream.readAt(0,new byte[100],0,100)==100);
            }
            barrier();
            System.out.println("Skipped track. Content-Range reads="+Net.headers+", prior track retained="+prior.exists());
            if(args[0].equals("baseline"))return;
            check(prior.exists()&&Net.headers==1&&!target.exists()&&Offline.changes==0);
            for(String mode:new String[]{"short","chunk"}){
                try(StreamCache stream=open(mode)){
                    readAll(stream);
                    check(Net.bytes==Net.track.length&&Net.requests.equals(List.of(0L,3431L)));
                }
                barrier();
                check(target.equals(StreamCache.find(song))&&!prior.exists());
                check(Arrays.equals(Net.track,Files.readAllBytes(target.toPath())));
                StreamCache.clear(dir);barrier();
            }
            for(String mode:new String[]{"offset","last","size","200","start416"})check(open(mode)==null);
            lead();
            for(boolean cache:new boolean[]{false,true}){
                Core.cache=cache;
                for(String mode:new String[]{"etag","416","429","451","offset","size","last","200"})
                    rejected(mode,target);
            }
            try(StreamCache stream=open("timeout")){
                check(stream.readAt(0,new byte[1],0,1)==1);
                try{stream.readAt(220000,new byte[1],0,1);throw new AssertionError();}
                catch(java.net.SocketTimeoutException expected){check(stream.refusal()==null);}
                Net.mode="";readAll(stream);
                check(Net.bytes==Net.track.length);
            }
            barrier();check(Arrays.equals(Net.track,Files.readAllBytes(target.toPath())));
            StreamCache.clear(dir);barrier();
            try(StreamCache stream=open("")){
                Core.mb=0;readAll(stream);
            }
            barrier();check(!target.exists());Core.mb=1;
            File other=StreamCache.file(song,"normal");
            Files.write(other.toPath(),Net.track);
            check(StreamCache.find(song)==null);
            Core.offline=true;
            check(other.equals(StreamCache.find(song))&&open("")==null&&Net.requests.isEmpty());
            Core.offline=false;check(other.delete());
            try(StreamCache stream=open("")){
                check(stream.readAt(0,new byte[1],0,1)==1);
                Net.user="2";
                try{stream.readAt(220000,new byte[1],0,1);throw new AssertionError();}
                catch(IOException expected){check(Net.requests.equals(List.of(0L)));}
            }
            barrier();check(!target.exists());Net.user="1";
            for(boolean cache:new boolean[]{false,true}){
                Core.cache=cache;
                Net.requests.clear();Net.bytes=0;
                int limit=2*RangeFile.BLOCK;
                try(StreamCache stream=StreamCache.preview(song,new Net.Stream(),"high",limit)){
                    check(stream.warm(()->false)==limit);
                    readAll(stream);
                    check(Net.bytes==Net.track.length&&Net.requests.equals(List.of(0L,(long)limit)));
                }
                barrier();check(target.exists()==cache);
                check(Journal.last.get("lead_b")==limit&&Journal.last.get("started")==0L);
                check(Journal.last.get("repeat_b")==0L&&Journal.last.get("bytes")==Net.track.length);
                check(Journal.last.get("ranges")==2L&&Journal.last.get("saved_b")==0L);
            }
            StreamCache.clear(dir);barrier();
            CountDownLatch proceed=new CountDownLatch(1);
            try(StreamCache stale=open("")){
                cleanup.submit(()->proceed.await(5,TimeUnit.SECONDS));
                readAll(stale);
                StreamCache.clear(dir);
                try(StreamCache fresh=open("")){
                    proceed.countDown();barrier();check(!target.exists());
                    readAll(fresh);
                }
            }finally{proceed.countDown();}
            barrier();check(target.exists()&&target.equals(StreamCache.find(song)));
            System.out.println("PASS stream headers, ETag, 416/429/451, short body, preview, publication, eviction and concurrent clear");
        }finally{
            cleanup.shutdown();check(cleanup.awaitTermination(5,TimeUnit.SECONDS));
        }
    }
}
