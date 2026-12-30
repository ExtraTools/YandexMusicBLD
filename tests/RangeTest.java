package app.local.yandexmusicbld;

import java.util.*;
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.*;

final class RangeTest {
    static void expect(boolean ok){if(!ok)throw new AssertionError();}
    private static void streaming(byte[] reference)throws Exception{
        AtomicInteger received=new AtomicInteger(),opens=new AtomicInteger();
        RangeFile.Source counted=at->{
            opens.incrementAndGet();
            return new ByteArrayInputStream(reference,(int)at,reference.length-(int)at){
                public int read(byte[] b,int off,int len){
                    int n=super.read(b,off,Math.min(473,len));
                    if(n>0)received.addAndGet(n);
                    return n;
                }
            };
        };
        byte[] all=new byte[reference.length];
        try(RangeFile reader=new RangeFile(reference.length,counted)){
            expect(reader.inProgress==null&&reader.complete==null);
            expect(reader.peek(0,all,0,9)==-1&&received.get()==0);
            expect(reader.readAt(0,all,0,9)==9&&received.get()==RangeFile.PREFIX);
            expect(reader.peek(0,all,0,RangeFile.BLOCK)==RangeFile.PREFIX);
            expect(reader.peek(RangeFile.PREFIX,all,0,9)==-1&&received.get()==RangeFile.PREFIX);
            for(int at=9;at<reference.length;)at+=reader.readAt(at,all,at,Math.min(reference.length-at,3931));
            expect(Arrays.equals(reference,all)&&!reader.publish()&&!reader.published());
            expect(received.get()==all.length&&opens.get()==1);
            expect(reader.readAt(0,all,0,1191)==1191&&reader.readAt(all.length-20005,all,0,204)==204);
            expect(reader.readAt(all.length,all,0,9)==-1&&opens.get()==1);
            expect(reader.peek(all.length-20005,all,0,204)==204);
            expect(Arrays.equals(all,0,204,reference,all.length-20005,all.length-20005+204));
            expect(reader.peek(0,all,0,111)==111&&received.get()==all.length);
            Random random=new Random(916);
            for(int i=0;i<1500;i++){
                int pos=random.nextInt(reference.length);
                int request=1+random.nextInt(RangeFile.BLOCK+93);
                int n=reader.readAt(pos,all,13,request);
                expect(n>0&&n<=request&&n<=reference.length-pos);
                expect(Arrays.equals(all,13,13+n,reference,pos,pos+n));
            }
            // The AAC index stays queryable after unrelated ring pages
            // cycle through their slots. Peeking cannot touch the network.
            int tail=reference.length-11030;
            reader.readAt(tail,all,0,1024);
            for(int page=16;page<78;page++)reader.readAt(page*RangeFile.PREFIX,all,0,16);
            int before=received.get();
            expect(reader.peek(tail,all,0,1024)==1024);
            expect(Arrays.equals(all,0,1024,reference,tail,tail+1024)&&before==received.get());
            reader.cancel();
            try{reader.readAt(0,all,0,20);throw new AssertionError("read after cancel");}
            catch(IOException expected){}
        }
        for(int size:new int[]{1,8191,8192,8193,65535,65536,65537}){
            int cut=size/3;
            Arrays.fill(all,(byte)0);
            try(RangeFile reader=new RangeFile(size,at->new ByteArrayInputStream(reference,
                    (int)at,(at==0&&cut>0?cut:size)-(int)at))){
                for(int at=0;at<size;)at+=reader.readAt(at,all,at,size-at);
                expect(Arrays.equals(all,0,size,reference,0,size));
            }
        }
        System.out.println("PASS memory stream: single transfer, warm head/tail, 1500 seeks, 7 interruption boundaries, no file");
    }
    private static void follower(byte[] data)throws Exception{
        AtomicInteger opens=new AtomicInteger();
        ExecutorService worker=Executors.newSingleThreadExecutor();
        try(RangeFile file=new RangeFile(data.length,at->{
            opens.incrementAndGet();
            return new ByteArrayInputStream(data,(int)at,data.length-(int)at);
        })){
            byte[] play=new byte[128],copy=new byte[128];
            int frontier=RangeFile.PREFIX;
            expect(file.readAt(0,play,0,play.length)==play.length);
            CountDownLatch began=new CountDownLatch(1);
            Future<Integer> waiting=worker.submit(()->{
                began.countDown();
                return file.follow(frontier,copy,0,copy.length);
            });
            expect(began.await(1,TimeUnit.SECONDS));
            // The visual reader cannot block media reads or issue one
            // of its own. A hole outside the frontier is never awaited.
            expect(file.follow(frontier*8L,copy,0,copy.length)==-1);
            expect(file.readAt(frontier,play,0,play.length)==play.length);
            expect(waiting.get(1,TimeUnit.SECONDS)==copy.length);
            expect(opens.get()==1&&Arrays.equals(play,copy));
            file.cancel();
            expect(file.follow(frontier*2L,copy,0,copy.length)==-1);
        }finally{worker.shutdownNow();}
        System.out.println("PASS: analyser follows a pending page without taking over playback");
    }
    private static void lookAhead()throws Exception{
        byte[] pcm=new byte[5*1024*1024+5031],block=new byte[RangeFile.BLOCK];
        new Random(28).nextBytes(pcm);
        AtomicInteger starts=new AtomicInteger();
        RangeFile.Source source=at->{
            starts.incrementAndGet();
            return new ByteArrayInputStream(pcm,(int)at,pcm.length-(int)at);
        };
        // At ~930 kbit/s the player can be a megabyte past the point
        // being heard. The visual reader must not open another response.
        for(int ms:new int[]{45000,220000}){
            try(RangeFile reader=new RangeFile(pcm.length,source,ms)){
                int start=2621440;
                for(int at=start;at<start+15*RangeFile.BLOCK;)
                    at+=reader.readAt(at,block,0,block.length);
                int before=starts.get();
                int n=reader.peek(start,block,0,block.length);
                if(ms==45000)expect(n==block.length&&Arrays.equals(block,0,n,pcm,start,start+n));
                else expect(n==-1);
                expect(starts.get()==before&&reader.peek(0,block,0,16)==-1);
                // No unbounded growth or stale pages after several seeks.
                for(int at=start+15*RangeFile.BLOCK;at<pcm.length;)
                    at+=reader.readAt(at,block,0,block.length);
                expect(reader.peek(start,block,0,block.length)==-1);
                expect(reader.peek(pcm.length-3073,block,0,3073)==3073&&starts.get()==before);
            }
        }
        System.out.println("PASS: bounded playback window at two bitrates, data reuse, no spectrum requests");
    }
    public static void main(String[] args)throws Exception{
        lookAhead();
        byte[] reference=new byte[RangeFile.BLOCK*11+529];
        new Random(247).nextBytes(reference);
        streaming(reference);
        follower(reference);
        Path dir=Files.createTempDirectory("bld-cache-");
        File target=dir.resolve("full").toFile(),working=dir.resolve("temp").toFile();
        AtomicInteger opens=new AtomicInteger();
        RangeFile.Source valid=pos->{
            opens.incrementAndGet();
            return new ByteArrayInputStream(reference,(int)pos,reference.length-(int)pos);
        };
        byte[] result=new byte[reference.length];Arrays.fill(result,(byte)88);
        try(RangeFile reader=new RangeFile(working,target,reference.length,valid)){
            expect(reader.peek(0,result,0,6)==-1);
            expect(reader.readAt(reference.length-2,result,1,6)==2);
            expect(reader.peek(reference.length-2,result,1,6)==2&&opens.get()==1);
            expect(reader.peek(0,result,0,6)==-1);
            expect(result[1]==reference[reference.length-2]);
            expect(reader.readAt(reference.length,result,0,9)==-1);
            expect(reader.readAt(0,result,0,0)==0);
            expect(!target.exists());
            int at=0;
            while(at<reference.length){
                int n=reader.readAt(at,result,at,Math.min(4901,reference.length-at));
                expect(n>0);at+=n;
            }
            expect(Arrays.equals(result,reference));expect(reader.published());
            expect(opens.get()==2);
            for(int i=1;i<200;i++){
                int pos=(i*37691)%reference.length;
                int n=reader.readAt(pos,result,0,6481);
                for(int off=0;off<n;off++)expect(result[off]==reference[pos+off]);
            }
            expect(opens.get()==2);
        }
        expect(Arrays.equals(Files.readAllBytes(target.toPath()),reference));target.delete();
        // The first short extractor probe must finish without waiting
        // for the rest of the block, and must never publish a partial file.
        AtomicInteger received=new AtomicInteger(),requests=new AtomicInteger();
        RangeFile.Source counted=pos->{
            requests.incrementAndGet();
            return new ByteArrayInputStream(reference,(int)pos,reference.length-(int)pos){
                public int read(byte[] b,int at,int len){
                    int n=super.read(b,at,len);
                    if(n>0)received.addAndGet(n);
                    return n;
                }
            };
        };
        try(RangeFile probe=new RangeFile(working,target,reference.length,counted)){
            expect(probe.readAt(0,result,0,24)==24);
            expect(probe.readAt(99,result,10,88)==88);
            expect(received.get()==8192&&requests.get()==1&&!target.exists());
            expect(probe.readAt(8088,result,0,512)==512);
            for(int i=0;i<512;i++)expect(result[i]==reference[8088+i]);
            expect(received.get()==RangeFile.BLOCK&&requests.get()==1);
        }
        expect(!working.exists()&&!target.exists());
        // Simulate signal loss in the middle of a range, including the
        // initial sniff and the continuation of an already sniffed block.
        for(int cut:new int[]{231,RangeFile.PREFIX+45,RangeFile.BLOCK-1}){
            AtomicInteger opensAfterLoss=new AtomicInteger();
            Arrays.fill(result,(byte)0);
            try(RangeFile reconnect=new RangeFile(working,target,reference.length,start->{
                if(opensAfterLoss.getAndIncrement()==0)return new ByteArrayInputStream(reference,0,cut);
                expect(start==cut);
                return valid.open(start);
            })){
                expect(reconnect.readAt(0,result,0,12)==12);
                for(int at=0;at<reference.length;)at+=reconnect.readAt(at,result,at,Math.min(4096,reference.length-at));
                expect(reconnect.published()&&opensAfterLoss.get()==2&&Arrays.equals(result,reference));
            }
            expect(Arrays.equals(reference,Files.readAllBytes(target.toPath())));target.delete();
        }
        // A trailing M4A index may be inspected between prefix and body.
        // On return the range must resume at the first unread byte.
        received.set(0);requests.set(0);
        try(RangeFile interleaved=new RangeFile(working,target,reference.length,counted)){
            expect(interleaved.readAt(0,result,0,8)==8);
            expect(interleaved.readAt(reference.length-7,result,0,7)==7);
            expect(interleaved.readAt(0,result,0,15)==15);
            for(int at=0;at<reference.length;)at+=interleaved.readAt(at,result,at,Math.min(3777,reference.length-at));
            expect(interleaved.published()&&requests.get()==3&&received.get()==reference.length);
        }
        expect(Arrays.equals(reference,Files.readAllBytes(target.toPath())));target.delete();
        try(RangeFile broken=new RangeFile(working,target,reference.length,p->new ByteArrayInputStream(new byte[11]))){
            try{broken.readAt(0,result,0,7);throw new AssertionError("short block");}catch(EOFException ok){}
            expect(!broken.published());
        }
        expect(!working.exists()&&!target.exists());
        try(RangeFile partial=new RangeFile(working,target,reference.length,valid)){
            partial.readAt(33333,result,30,85);partial.cancel();
            try{partial.readAt(21,result,0,15);throw new AssertionError("cancelled");}catch(IOException ok){}
        }
        expect(!working.exists()&&!target.exists());
        // A failed fill must not turn a partly overwritten buffer into a
        // hit for the block that came before it. Also exercise the retry path.
        AtomicInteger retry=new AtomicInteger();
        try(RangeFile reader=new RangeFile(working,target,reference.length,start->{
            if(start==0)return new ByteArrayInputStream(reference,0,RangeFile.BLOCK+7);
            return retry.incrementAndGet()<2?new ByteArrayInputStream(new byte[15]):valid.open(start);
        })){
            expect(reader.readAt(1,result,9,16384)==16384);
            try{reader.readAt(RangeFile.BLOCK,result,0,30);throw new AssertionError("partial overwrite");}
            catch(EOFException expected){}
            expect(reader.readAt(1,result,9,23)==23);
            for(int i=0;i<23;i++)expect(result[9+i]==reference[1+i]);
            expect(reader.readAt(RangeFile.BLOCK,result,0,30)==30);
            for(int i=0;i<30;i++)expect(result[i]==reference[RangeFile.BLOCK+i]);
            expect(!reader.published());
        }
        expect(!working.exists()&&!target.exists());
        // Simulate skipping while a range connection is still opening.
        // The response that races cancellation must still be closed once.
        ExecutorService worker=Executors.newSingleThreadExecutor();
        CountDownLatch opened=new CountDownLatch(1),proceed=new CountDownLatch(1);
        AtomicInteger closures=new AtomicInteger();
        try(RangeFile delayed=new RangeFile(working,target,reference.length,start->{
            opened.countDown();
            try{if(!proceed.await(3,TimeUnit.SECONDS))throw new IOException("late");}
            catch(InterruptedException ex){throw new InterruptedIOException();}
            return new ByteArrayInputStream(reference){
                public void close(){closures.incrementAndGet();}
            };
        })){
            Future<Boolean> read=worker.submit(()->{
                try{delayed.readAt(0,result,0,500);return false;}
                catch(InterruptedIOException expected){return true;}
            });
            expect(opened.await(3,TimeUnit.SECONDS));delayed.cancel();proceed.countDown();
            expect(read.get(4,TimeUnit.SECONDS)&&!delayed.published());
        }finally{worker.shutdownNow();}
        expect(closures.get()==1&&!working.exists()&&!target.exists());
        // The player receives the final bytes before disk publication.
        // A delayed callback after close cannot touch a successor file.
        ArrayDeque<RangeFile> completed=new ArrayDeque<>();
        try(RangeFile deferred=new RangeFile(working,target,reference.length,valid,completed::addLast)){
            expect(!deferred.publish());
            for(int i=0;i<reference.length;)i+=deferred.readAt(i,result,i,reference.length-i);
            expect(Arrays.equals(result,reference)&&!target.exists()&&completed.size()==1);
            expect(completed.removeFirst().publish()&&!deferred.publish());
        }
        expect(Arrays.equals(Files.readAllBytes(target.toPath()),reference));target.delete();
        try(RangeFile old=new RangeFile(working,target,reference.length,valid,completed::addLast)){
            for(int i=0;i<reference.length;)i+=old.readAt(i,result,i,reference.length-i);
        }
        Files.write(target.toPath(),new byte[]{9});
        expect(!completed.removeFirst().publish()&&Files.size(target.toPath())==1);
        target.delete();
        Files.delete(dir);
        System.out.println("PASS range cache: 8 KiB probe, interleaved index, end-index seek, sequential read, 199 random seeks, short response, cancellation, delayed publication and close");
    }
}
