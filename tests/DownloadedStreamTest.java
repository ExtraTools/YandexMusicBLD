package app.local.yandexmusicbld;

import java.io.*;
import java.util.*;
import java.nio.file.*;
import java.util.concurrent.*;
import static app.local.yandexmusicbld.StreamPipelineTest.*;

/** The bytes of a complete, validated save may take over only an identical
 * stream. All fake ranges and local files are checked against the fixture. */
final class DownloadedStreamTest {
    private static final String TAG="\"stable\"";
    private static final String FINAL="https://unused.invalid/";
    private static final DownloadFile.Receipt ok=new DownloadFile.Receipt(TAG,FINAL);
    private static final Net.Stream src=new Net.Stream();
    private static boolean use(StreamCache s,File f){
        return s.useDownload(Net.user,song,"high",src,ok,f);
    }
    private static void run(Path path,boolean disk)throws Exception{
        Core.cache=disk;
        File saved=path.toFile();
        int plain;
        try(StreamCache s=open("saved")){
            check(s.readAt(0,new byte[1],0,1)==1);
            int start=Net.bytes;
            readAll(s);plain=Net.bytes-start;
        }
        barrier();
        Files.deleteIfExists(StreamCache.file(song,"high").toPath());
        try(StreamCache s=open("saved")){
            check(s.readAt(0,new byte[1],0,1)==1);
            s.markStarted();
            int start=Net.bytes;
            check(!use(s,saved));
            Files.write(path,new byte[Net.track.length-1]);
            check(!use(s,saved));
            Files.write(path,Net.track);
            check(!s.useDownload("other",song,"high",src,ok,saved));
            check(!s.useDownload(Net.user,old,"high",src,ok,saved));
            check(!s.useDownload(Net.user,song,"low",src,ok,saved));
            for(String invalid:new String[]{null,"","W/"+TAG,"\"other\""})
                check(!s.useDownload(Net.user,song,"high",src,new DownloadFile.Receipt(invalid,FINAL),saved));
            check(!s.useDownload(Net.user,song,"high",src,null,saved));
            check(!s.useDownload(Net.user,song,"high",src,new DownloadFile.Receipt(TAG,FINAL+"other"),saved));
            Net.Stream other=new Net.Stream();
            other.url="different-url";
            check(!s.useDownload(Net.user,song,"high",other,ok,saved));
            other.url=src.url;other.label="MP3";
            check(!s.useDownload(Net.user,song,"high",other,ok,saved));
            Net.user="2";
            try{check(!use(s,saved));}finally{Net.user="1";}
            check(!s.usingDownload()&&use(s,saved)&&s.usingDownload()&&!use(s,saved));
            // Erase + save again. The active decoder must keep the original inode.
            Files.delete(path);Files.write(path,new byte[Net.track.length]);
            byte[] buf=new byte[3000];
            check(s.bufferedView().readAt(400000,buf,0,buf.length)==buf.length);
            check(Arrays.equals(buf,Arrays.copyOfRange(Net.track,400000,403000)));
            Core.offline=true;
            try{readAll(s);readAll(s);}finally{Core.offline=false;}
            check(Net.bytes==start&&Net.requests.size()==1&&!s.published());
            System.out.printf("save during playback: disk=%s observed payload after save without/with handoff=%d/%d%n",
                disk,plain,Net.bytes-start);
        }
        barrier();check(!StreamCache.file(song,"high").exists());
        check(Journal.last.get("saved_b")==Net.track.length*2+3000L&&Journal.last.get("started")==1L);
        check(Journal.last.get("lead_b")==0L&&Journal.last.get("repeat_b")==0L&&Journal.last.get("bytes")==8192L);
        Files.write(path,Net.track);
        CountDownLatch closed=new CountDownLatch(1);
        Net.nextRange=new Net.Fake(0,Net.track.length){
            @Override public void disconnect(){super.disconnect();closed.countDown();}
        };
        try(StreamCache s=open("saved")){
            check(s.readAt(0,new byte[8],0,8)==8&&use(s,saved));
            // A failed descriptor cannot resume the disconnected HTTP body.
            check(closed.await(3,TimeUnit.SECONDS));
            try(RandomAccessFile r=new RandomAccessFile(saved,"rw")){r.setLength(1);}
            readAll(s);check(!s.usingDownload()&&Net.requests.equals(List.of(0L,(long)RangeFile.PREFIX)));
        }
        barrier();
        Files.deleteIfExists(StreamCache.file(song,"high").toPath());
        Files.write(path,Net.track);
        try(StreamCache s=open("redirect")){
            check(s.readAt(0,new byte[1],0,1)==1);
            check(s.readAt(240000,new byte[1],0,1)==1);
            check(!use(s,saved));
        }
        barrier();
        for(int i=0;i<32;i++){
            StreamCache s=open("saved");
            Thread close=new Thread(s::close);
            close.start();use(s,saved);close.join();barrier();
            check(!s.usingDownload()&&!use(s,saved));
        }
        Files.delete(path);
    }
    private static void duringHeaders(Path path,boolean lateSuccess)throws Exception{
        Files.write(path,Net.track);
        ExecutorService decoder=Executors.newSingleThreadExecutor();
        CountDownLatch waiting=new CountDownLatch(1),cancelled=new CountDownLatch(1);
        int at=3*RangeFile.BLOCK;
        try(StreamCache s=open("saved")){
            byte[] buf=new byte[1];
            check(s.readAt(0,buf,0,1)==1);
            int before=Net.bytes;
            Net.nextRange=new Net.Fake(at,Net.track.length){
                @Override void headers()throws IOException{
                    waiting.countDown();
                    try{check(cancelled.await(5,TimeUnit.SECONDS));}
                    catch(InterruptedException stopped){throw new InterruptedIOException();}
                    if(!lateSuccess)throw new InterruptedIOException();
                }
                @Override public void disconnect(){super.disconnect();cancelled.countDown();}
                @Override public InputStream getInputStream(){throw new AssertionError("stale response opened");}
            };
            Future<Integer> read=decoder.submit(()->s.readAt(at,buf,0,1));
            check(waiting.await(3,TimeUnit.SECONDS)&&use(s,path.toFile()));
            check(cancelled.await(3,TimeUnit.SECONDS)&&read.get(3,TimeUnit.SECONDS)==1);
            check(buf[0]==Net.track[at]&&Net.bytes==before&&Net.requests.equals(List.of(0L,(long)at)));
            // Cancelling the old handshake must not cancel future HTTP
            // requests if the local descriptor later fails.
            try(RandomAccessFile r=new RandomAccessFile(path.toFile(),"rw")){r.setLength(1);}
            int next=at+2*RangeFile.BLOCK;
            check(s.readAt(next,buf,0,1)==1&&buf[0]==Net.track[next]&&!s.usingDownload());
            check(Net.requests.equals(List.of(0L,(long)at,(long)next)));
        }finally{
            cancelled.countDown();decoder.shutdownNow();Files.delete(path);
        }
        barrier();check(!StreamCache.file(song,"high").exists());
    }
    private static void duringRead(Path path,boolean unchecked)throws Exception{
        Files.write(path,Net.track);
        CountDownLatch blocked=new CountDownLatch(1),disconnected=new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicInteger opens=new java.util.concurrent.atomic.AtomicInteger();
        ExecutorService worker=Executors.newSingleThreadExecutor();
        try(RangeFile file=new RangeFile(Net.track.length,at->{
            opens.incrementAndGet();
            return new InputStream(){
                @Override public int read()throws IOException{throw new AssertionError();}
                @Override public int read(byte[] b,int offset,int size)throws IOException{
                    blocked.countDown();
                    try{check(disconnected.await(3,TimeUnit.SECONDS));}
                    catch(InterruptedException stopped){throw new InterruptedIOException();}
                    if(unchecked)throw new IllegalStateException("disconnected");
                    throw new java.net.SocketTimeoutException();
                }
            };
        })){
            byte[] buf=new byte[RangeFile.BLOCK];
            Future<Integer> read=worker.submit(()->file.readAt(0,buf,0,buf.length));
            check(blocked.await(3,TimeUnit.SECONDS));
            check(file.useDownload(path.toFile()));
            disconnected.countDown();
            check(read.get(3,TimeUnit.SECONDS)==buf.length&&opens.get()==1);
            check(Arrays.equals(buf,Arrays.copyOf(Net.track,buf.length)));
        }finally{
            disconnected.countDown();worker.shutdownNow();Files.delete(path);
        }
    }
    public static void main(String[] args)throws Exception{
        java.lang.reflect.Field field=StreamCache.class.getDeclaredField("cleanup");
        field.setAccessible(true);
        cleanup=(ExecutorService)field.get(null);
        Path path=StreamCache.folder().toPath().resolve("download.data");
        Files.createDirectories(path.getParent());
        try{
            for(boolean disk:new boolean[]{false,true}){
                run(path,disk);
                duringHeaders(path,false);duringHeaders(path,true);
            }
            duringRead(path,false);duringRead(path,true);
            int scans=Offline.changes;
            StreamCache.trimDuringScan();barrier();check(Offline.changes==scans);
            StreamCache.trim();barrier();check(Offline.changes==scans+1);
            File expired=StreamCache.file(song,"high");
            Files.write(expired.toPath(),Net.track);check(expired.setLastModified(1));
            StreamCache.trimDuringScan();barrier();
            check(Offline.changes==scans+2&&!expired.exists());
        }
        finally{
            cleanup.shutdown();
            check(cleanup.awaitTermination(5,TimeUnit.SECONDS));
        }
    }
}
