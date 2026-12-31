package app.local.yandexmusicbld;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static app.local.yandexmusicbld.RangeFile.*;

/** Count actual bytes consumed from a deterministic in-memory range origin.
 * No HTTP buffering, socket or CDN traffic is included in these counts. */
final class RangeTrafficTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static final class Origin implements Source {
        final byte[] track=new byte[64*BLOCK+5191];
        int opens,closes,bytes;
        Origin(){new Random(479).nextBytes(track);}
        public InputStream open(long pos){
            opens++;
            return new ByteArrayInputStream(track,(int)pos,track.length-(int)pos){
                @Override public int read(byte[] out,int at,int len){
                    int n=super.read(out,at,len);
                    if(n>0)bytes+=n;
                    return n;
                }
                @Override public void close(){closes++;}
            };
        }
    }
    private static void read(RangeFile file,Origin source,int at,int size,byte[] buf)throws IOException{
        int got=file.readAt(at,buf,3,size);
        check(got==Math.min(size,Math.min(BLOCK-at%BLOCK,source.track.length-at)));
        check(Arrays.equals(source.track,at,at+got,buf,3,3+got));
    }
    private static void alternate(boolean measure)throws Exception{
        Origin source=new Origin();
        byte[] buf=new byte[1027];
        try(RangeFile file=new RangeFile(source.track.length,source)){
            // Two four-page regions, 384 KiB apart. Both fit in the
            // minimum 48-page playback window at the same time.
            for(int i=0;i<16;i++)for(int first:new int[]{16,64})
                for(int p=0;p<4;p++)read(file,source,(first+p)*PREFIX+123,1024,buf);
            System.out.printf("RAM alternating seeks: %d bytes, %d opens%n",source.bytes,source.opens);
            if(!measure)check(source.bytes==8*PREFIX&&source.opens==2);
        }
        check(source.opens==source.closes);
    }
    private static void rewind(boolean measure)throws Exception{
        // The 15-second spoken-audio rewind crosses the 48-page minimum
        // window at 256 kbit/s. Replaying into it must retain the near pages.
        Origin source=new Origin();
        int rate=32000,end=60*rate;
        byte[] buf=new byte[4099];
        try(RangeFile file=new RangeFile(source.track.length,source,(int)(source.track.length*1000L/rate))){
            for(int start:new int[]{0,end-15*rate}){
                int bytes=source.bytes,opens=source.opens;
                for(int pos=start;pos<end;){
                    int n=Math.min(4096,Math.min(end-pos,BLOCK-pos%BLOCK));
                    read(file,source,pos,n,buf);pos+=n;
                }
                if(start==0)continue;
                int replay=source.bytes-bytes,requests=source.opens-opens;
                System.out.printf("RAM 15-second rewind: %d bytes, %d opens%n",replay,requests);
                if(!measure)check(replay<=24*PREFIX&&requests<=2);
                int sample=end-3*rate;
                check(file.peek(sample,buf,0,1)==1&&buf[0]==source.track[sample]);
            }
        }
        check(source.opens==source.closes);
    }
    private static void probes(Path root,boolean measure)throws Exception{
        Origin source=new Origin();
        byte[] buf=new byte[BLOCK+3];
        File part=root.resolve("seeks.part").toFile(),dest=root.resolve("seeks.audio").toFile();
        try(RangeFile file=new RangeFile(part,dest,source.track.length,source)){
            for(int pass=0;pass<3;pass++)for(int i=1;i<=16;i++){
                int at=3*i*BLOCK+2*PREFIX;
                read(file,source,at+301,4096,buf);
                if(!measure){
                    check(file.peek(at-1,buf,0,1)==-1&&file.peek(at+PREFIX,buf,0,1)==-1);
                    check(file.peek(at+PREFIX-17,buf,0,40)==17);
                    check(Arrays.equals(source.track,at+PREFIX-17,at+PREFIX,buf,0,17));
                }
            }
            System.out.printf("Disk isolated probes: %d bytes, %d opens%n",source.bytes,source.opens);
            if(!measure)check(source.bytes==16*PREFIX&&source.opens==16);
            check(!file.published());
            for(int pos=0;pos<source.track.length;){
                read(file,source,pos,6617,buf);
                pos+=Math.min(BLOCK-pos%BLOCK,6617);
            }
            System.out.printf("Disk probes + full read: %d bytes, %d opens%n",source.bytes,source.opens);
            check(source.bytes==source.track.length&&source.opens==33);
            check(file.published()&&Arrays.equals(source.track,Files.readAllBytes(dest.toPath())));
        }finally{Files.deleteIfExists(dest.toPath());}
        check(source.opens==source.closes);
    }
    private static void mixed(Path root)throws Exception{
        Origin source=new Origin();
        byte[] buf=new byte[BLOCK+3];
        File part=root.resolve("mixed.part").toFile(),dest=root.resolve("mixed.audio").toFile();
        Random random=new Random(271);
        try(RangeFile file=new RangeFile(part,dest,source.track.length,source)){
            check(file.warm(2*BLOCK,()->source.bytes>=BLOCK+PREFIX)==BLOCK+PREFIX);
            for(int i=0;i<2200;i++){
                int pos=random.nextInt(source.track.length);
                int size=1+random.nextInt(i%13==0?BLOCK:PREFIX);
                read(file,source,pos,size,buf);
                int read=source.bytes;
                int probe=i%2==0?pos:random.nextInt(source.track.length);
                int n=file.peek(probe,buf,0,BLOCK);
                if(n>0)check(Arrays.equals(buf,0,n,source.track,probe,probe+n));
                else check(pos!=probe&&n==-1);
                check(source.bytes==read);
            }
            for(int i=0;i<source.track.length;i+=BLOCK)read(file,source,i,BLOCK,buf);
            check(file.published()&&source.bytes==source.track.length);
            check(Arrays.equals(source.track,Files.readAllBytes(dest.toPath())));
        }finally{Files.deleteIfExists(dest.toPath());}
        check(source.opens==source.closes);
    }
    private static void interrupted(Path root)throws Exception{
        Origin source=new Origin();
        byte[] buf=new byte[BLOCK+3];
        File part=root.resolve("retry.part").toFile(),dest=root.resolve("retry.audio").toFile();
        int at=3*BLOCK+4*PREFIX;
        List<Long> starts=new ArrayList<>();
        Source flaky=pos->{
            starts.add(pos);
            if(starts.size()==2||starts.size()==3)
                return new ByteArrayInputStream(source.track,(int)pos,71);
            return source.open(pos);
        };
        try(RangeFile file=new RangeFile(part,dest,source.track.length,flaky)){
            read(file,source,at,1,buf);
            try{file.readAt(at-PREFIX,buf,0,1);throw new AssertionError();}
            catch(EOFException expected){}
            check(file.peek(at-PREFIX,buf,0,1)==-1&&file.peek(at,buf,0,4)==4);
            check(Arrays.equals(buf,0,4,source.track,at,at+4));
            read(file,source,at-PREFIX,2*PREFIX,buf);
            check(starts.equals(Arrays.asList((long)at,at-(long)PREFIX,at-(long)PREFIX+71,at-(long)PREFIX)));
            check(!file.published()&&!dest.exists());
        }
        check(!part.exists()&&source.opens==source.closes);
    }
    private static void cancelled(Path root)throws Exception{
        File part=root.resolve("cancel.part").toFile(),dest=root.resolve("cancel.audio").toFile();
        for(boolean disk:new boolean[]{true,false}){
            CountDownLatch blocked=new CountDownLatch(1),disconnected=new CountDownLatch(1);
            Source origin=pos->new InputStream(){
                @Override public int read()throws IOException{
                    blocked.countDown();
                    try{check(disconnected.await(3,TimeUnit.SECONDS));}
                    catch(InterruptedException e){throw new InterruptedIOException();}
                    throw new IllegalStateException("response closed by decoder");
                }
                @Override public void close(){disconnected.countDown();}
            };
            ExecutorService worker=Executors.newSingleThreadExecutor();
            try(RangeFile file=disk?new RangeFile(part,dest,8*BLOCK,origin):new RangeFile(8*BLOCK,origin)){
                Future<Boolean> read=worker.submit(()->{
                    try{file.readAt(5*BLOCK+11,new byte[100],0,100);return false;}
                    catch(InterruptedIOException stopped){return true;}
                });
                check(blocked.await(3,TimeUnit.SECONDS));
                file.cancel();
                check(read.get(3,TimeUnit.SECONDS)&&!file.published());
            }finally{worker.shutdownNow();}
            check(!part.exists()&&!dest.exists());
        }
    }
    public static void main(String[] args)throws Exception{
        boolean measure=args.length==1&&args[0].equals("--measure");
        Path root=Files.createTempDirectory("bld-range-traffic-");
        try{
            alternate(measure);rewind(measure);probes(root,measure);
            if(!measure){
                mixed(root);interrupted(root);cancelled(root);
                System.out.println("PASS: mixed seeks, read-only peeks, failed page retry, RAM/disk cancellation");
            }
        }
        finally{Files.delete(root);}
    }
}
