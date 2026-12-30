package app.local.yandexmusicbld;

import java.util.*;
import java.io.*;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.*;

final class RangeTest {
    static void expect(boolean ok){if(!ok)throw new AssertionError();}
    private static void streaming(byte[] reference)throws Exception{
        AtomicInteger closes=new AtomicInteger();
        try(RangeFile reader=new RangeFile(reference.length,at->new ByteArrayInputStream(reference){
            @Override public void close(){
                closes.incrementAndGet();
                throw new IllegalStateException("HTTP response already closed");
            }
        })){
            expect(reader.readAt(0,new byte[5],0,5)==5);
            reader.cancel();
            reader.cancel();
        }
        expect(closes.get()==1);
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
    private static void follower(byte[] data,Path dir,boolean disk)throws Exception{
        AtomicInteger opens=new AtomicInteger();
        ExecutorService worker=Executors.newSingleThreadExecutor();
        RangeFile.Source source=at->{
            opens.incrementAndGet();
            return new ByteArrayInputStream(data,(int)at,data.length-(int)at);
        };
        File part=dir.resolve("follower.part").toFile(),dest=dir.resolve("follower.audio").toFile();
        try(RangeFile file=disk?new RangeFile(part,dest,data.length,source):new RangeFile(data.length,source)){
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
            expect(file.peek(2*frontier,copy,0,1)==-1);
            file.cancel();
            expect(file.follow(frontier*2L,copy,0,copy.length)==-1);
        }finally{worker.shutdownNow();}
        expect(!part.exists()&&!dest.exists());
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
    private static void handoff(Path dir)throws Exception{
        final int page=RangeFile.PREFIX,block=RangeFile.BLOCK,tail=3*block;
        byte[] source=new byte[tail+77],copy=new byte[source.length];
        new Random(582).nextBytes(source);
        source[0]='f';source[1]='L';source[2]='a';source[3]='C';
        File part=dir.resolve("prefix.part").toFile(),dest=dir.resolve("prefix.audio").toFile();
        for(boolean disk:new boolean[]{false,true}){
            for(int budget:new int[]{block,2*block})for(int at=page;at<=budget;at+=page){
                int wanted=at;
                AtomicInteger bytes=new AtomicInteger(),closes=new AtomicInteger();
                List<Long> starts=new ArrayList<>();
                // Include one interrupted response in each disk block.
                int cut=wanted==3*page||wanted==block+page?wanted-279:-1;
                RangeFile.Source wire=start->{
                    starts.add(start);
                    int end=start==0&&cut>0?cut:source.length;
                    return new ByteArrayInputStream(source,(int)start,end-(int)start){
                        public int read(byte[] b,int off,int n){
                            int len=super.read(b,off,Math.min(n,1793));
                            if(len>0)bytes.addAndGet(len);
                            return len;
                        }
                        public void close(){closes.incrementAndGet();}
                    };
                };
                try(RangeFile reader=disk?new RangeFile(part,dest,source.length,wire):new RangeFile(source.length,wire)){
                    expect(reader.warm(budget,()->bytes.get()>=wanted)==wanted);
                    expect(bytes.get()==wanted&&closes.get()==starts.size()&&!dest.exists());
                    expect(reader.audio!=null&&reader.audio.codec.equals("FLAC"));
                    expect(reader.peek(wanted-9,copy,0,19)==9&&reader.peek(wanted,copy,0,1)==-1);
                    expect(Arrays.equals(source,wanted-9,wanted,copy,0,9));
                    // An extractor may replace the scratch block with an
                    // index at EOF before coming back to the partial head.
                    expect(reader.readAt(source.length-1,copy,0,1)==1);
                    expect(reader.readAt(wanted-9,copy,0,9)==9);
                    expect(Arrays.equals(source,wanted-9,wanted,copy,0,9));
                    if(wanted%block!=0){
                        // The first decoder read beyond a partial handoff
                        // needs one page, even in the second disk block.
                        expect(reader.readAt(wanted-9,copy,0,512)==512);
                        expect(Arrays.equals(source,wanted-9,wanted+503,copy,0,512));
                        expect(bytes.get()==wanted+77+page&&reader.peek(wanted+page,copy,0,1)==-1);
                    }
                    Arrays.fill(copy,(byte)0);
                    for(int i=0;i<copy.length;)i+=reader.readAt(i,copy,i,Math.min(3901,copy.length-i));
                    expect(Arrays.equals(copy,source)&&reader.published()==disk);
                    expect(bytes.get()==source.length&&closes.get()==starts.size());
                    List<Long> expected=new ArrayList<>();expected.add(0L);
                    if(cut>0)expected.add((long)cut);
                    expected.add((long)tail);expected.add((long)wanted);
                    expect(starts.equals(expected));
                }
                if(disk)expect(Arrays.equals(Files.readAllBytes(dest.toPath()),source)&&dest.delete());
                expect(!part.exists());
            }
            // A whole short file can fit within a single speculative range.
            for(int size:new int[]{1,page-1,page,page+1,block-1,block,block+1}){
                RangeFile.Source wire=start->new ByteArrayInputStream(source,(int)start,size-(int)start);
                try(RangeFile reader=disk?new RangeFile(part,dest,size,wire):new RangeFile(size,wire)){
                    expect(reader.warm(2*block,()->false)==size&&reader.published()==disk);
                    expect(reader.peek(size-1,copy,0,1)==1&&copy[0]==source[size-1]);
                }
                if(disk)expect(dest.length()==size&&dest.delete());
            }
            AtomicInteger bytes=new AtomicInteger();
            RangeFile.Source wire=start->new ByteArrayInputStream(source){
                public int read(byte[] b,int off,int n){
                    int len=super.read(b,off,n);bytes.addAndGet(len);return len;
                }
            };
            try(RangeFile reader=disk?new RangeFile(part,dest,source.length,wire):new RangeFile(source.length,wire)){
                try{
                    reader.warm(2*block,()->{reader.cancel();return true;});
                    throw new AssertionError("handed off cancelled prefix");
                }catch(InterruptedIOException expected){expect(bytes.get()==page&&!reader.published());}
            }
            expect(!part.exists()&&!dest.exists());
        }
        System.out.println("PASS: RAM and disk prefetch stop every 8 KiB, preserve partial blocks across index seeks and never duplicate bytes");
    }
    private static final class Stalled implements RangeFile.Source {
        final byte[] audio;
        final int[] cuts;
        final List<Long> starts=new ArrayList<>();
        int bytes,closes;
        boolean stalled;
        IOException error=new java.net.SocketTimeoutException();
        Stalled(int size,int... cuts){
            audio=new byte[size];new Random(17).nextBytes(audio);this.cuts=cuts;
        }
        public InputStream open(long start){
            int cut=starts.size()<cuts.length?cuts[starts.size()]:-1;
            starts.add(start);
            return new FilterInputStream(new ByteArrayInputStream(audio,(int)start,audio.length-(int)start)){
                public int read(byte[] b,int at,int len)throws IOException{
                    if(bytes==cut){stalled=true;throw error;}
                    int got=super.read(b,at,cut<0?len:Math.min(len,cut-bytes));
                    if(got>0)bytes+=got;
                    return got;
                }
                public void close(){closes++;}
            };
        }
    }
    private static void timeoutHandoff(Path dir)throws Exception{
        int page=RangeFile.PREFIX,block=RangeFile.BLOCK;
        File part=dir.resolve("timeout.part").toFile(),dest=dir.resolve("timeout.audio").toFile();
        for(boolean disk:new boolean[]{false,true}){
            // The final page is shorter than 8 KiB. A partial read must
            // resume at its exact byte offset before handing off that page.
            int size=block+page+391;
            for(int cut:new int[]{0,page,page+809,block,block+page,size-1}){
                Stalled wire=new Stalled(size,cut);
                byte[] copy=new byte[size];
                try(RangeFile reader=disk?new RangeFile(part,dest,size,wire):new RangeFile(size,wire)){
                    int ready=Math.min(size,((cut+page-1)/page)*page);
                    try{
                        int n=reader.warm(2*block,()->wire.stalled);
                        expect(n>0&&n==ready);
                    }catch(java.net.SocketTimeoutException timeout){expect(cut==0&&timeout==wire.error);}
                    expect(wire.bytes==ready&&wire.closes==wire.starts.size());
                    expect(wire.starts.size()==(cut==ready?1:2));
                    expect(reader.peek(ready,copy,0,1)==-1&&reader.published()==(disk&&ready==size));
                    for(int i=0;i<size;)i+=reader.readAt(i,copy,i,Math.min(4096,size-i));
                    List<Long> expected=new ArrayList<>(Arrays.asList(0L,(long)cut));
                    if(cut!=ready&&ready<size)expected.add((long)ready);
                    expect(wire.starts.equals(expected)&&wire.bytes==size&&Arrays.equals(copy,wire.audio));
                }
                if(disk)expect(Arrays.equals(Files.readAllBytes(dest.toPath()),wire.audio)&&dest.delete());
            }
            // The exact-offset retry can itself stall. Only the unfinished
            // page may be repeated, even near the end of the second block.
            for(int at:new int[]{0,page,block,block+page,2*block-page}){
                int total=2*block+391;
                Stalled wire=new Stalled(total,at+809,at+page-1);
                byte[] copy=new byte[total];
                try(RangeFile reader=disk?new RangeFile(part,dest,total,wire):new RangeFile(total,wire)){
                    try{
                        int n=reader.warm(2*block,()->wire.stalled);
                        expect(n>0&&n==at);
                    }catch(java.net.SocketTimeoutException timeout){expect(at==0&&timeout==wire.error);}
                    expect(reader.peek(at,copy,0,1)==-1&&wire.closes==2);
                    for(int i=0;i<total;)i+=reader.readAt(i,copy,i,Math.min(4096,total-i));
                    expect(wire.starts.equals(Arrays.asList(0L,at+809L,(long)at)));
                    expect(wire.bytes==total+page-1&&Arrays.equals(copy,wire.audio));
                }
                if(disk)expect(Arrays.equals(Files.readAllBytes(dest.toPath()),wire.audio)&&dest.delete());
            }
            // A timeout without demand still retries. Other failures must
            // propagate after the ordinary retry, even if playback is waiting.
            Stalled quiet=new Stalled(size,page);
            try(RangeFile reader=disk?new RangeFile(part,dest,size,quiet):new RangeFile(size,quiet)){
                expect(reader.warm(block,()->false)==block&&quiet.starts.equals(Arrays.asList(0L,(long)page)));
            }
            Stalled playing=new Stalled(size,-1,page); // Timeout only on the decoder's request.
            try(RangeFile reader=disk?new RangeFile(part,dest,size,playing):new RangeFile(size,playing)){
                expect(reader.warm(block,()->true)==page);
                byte[] sample=new byte[1];
                expect(reader.readAt(page,sample,0,1)==1&&sample[0]==playing.audio[page]);
                expect(playing.starts.equals(Arrays.asList(0L,(long)page,(long)page)));
            }
            Stalled cancelled=new Stalled(size,page);
            try(RangeFile reader=disk?new RangeFile(part,dest,size,cancelled):new RangeFile(size,cancelled)){
                try{
                    reader.warm(block,()->{
                        if(cancelled.stalled)reader.cancel();
                        return cancelled.stalled;
                    });
                    throw new AssertionError("handed off after cancellation");
                }catch(InterruptedIOException expected){expect(cancelled.closes==1&&!reader.published());}
            }
            Stalled refused=new Stalled(size,page);
            refused.error=new IOException("refused");
            RangeFile.Source fail=at->{if(at>0)throw refused.error;return refused.open(at);};
            try(RangeFile reader=disk?new RangeFile(part,dest,size,fail):new RangeFile(size,fail)){
                try{reader.warm(block,()->refused.stalled);throw new AssertionError("ignored refusal");}
                catch(IOException expected){expect(expected==refused.error);}
            }
            expect(!part.exists()&&!dest.exists());
        }
        System.out.println("PASS: claimed timed-out prefixes retain complete pages and retry partial pages at the first unread byte");
    }
    public static void main(String[] args)throws Exception{
        lookAhead();
        byte[] reference=new byte[RangeFile.BLOCK*11+529];
        new Random(247).nextBytes(reference);
        streaming(reference);
        Path dir=Files.createTempDirectory("bld-cache-");
        follower(reference,dir,true);
        follower(reference,dir,false);
        System.out.println("PASS: analyser follows a pending disk or memory page without taking over playback");
        handoff(dir);
        timeoutHandoff(dir);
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
            expect(received.get()==2*RangeFile.PREFIX&&requests.get()==1);
            for(int at=2*RangeFile.PREFIX;at<RangeFile.BLOCK;at+=RangeFile.PREFIX){
                expect(probe.peek(at-3,result,0,10)==3&&probe.peek(at,result,0,1)==-1);
                expect(probe.readAt(at,result,0,1)==1&&result[0]==reference[at]);
                expect(received.get()==at+RangeFile.PREFIX&&requests.get()==1);
            }
            expect(probe.readAt(RangeFile.BLOCK,result,0,1)==1);
            expect(received.get()==2*RangeFile.BLOCK&&requests.get()==1);
        }
        expect(!working.exists()&&!target.exists());
        // A probe that stops early must not turn a jump to the adjacent
        // block into another request, or leave a hole in the saved file.
        received.set(0);requests.set(0);
        int shortSize=RangeFile.BLOCK+93;
        try(RangeFile jump=new RangeFile(working,target,shortSize,counted)){
            expect(jump.readAt(0,result,0,13333)==13333&&received.get()==2*RangeFile.PREFIX);
            expect(jump.readAt(shortSize-1,result,0,1)==1&&result[0]==reference[shortSize-1]);
            expect(jump.published()&&requests.get()==1&&received.get()==shortSize);
        }
        expect(Arrays.equals(Arrays.copyOf(reference,shortSize),Files.readAllBytes(target.toPath()))&&target.delete());
        // Alternating header and index probes must not reopen the header
        // for every additional page needed by the decoder.
        received.set(0);requests.set(0);
        try(RangeFile seek=new RangeFile(working,target,reference.length,counted)){
            expect(seek.readAt(0,result,0,13333)==13333&&received.get()==2*RangeFile.PREFIX);
            expect(seek.readAt(reference.length-1,result,0,1)==1);
            expect(seek.readAt(3*RangeFile.PREFIX,result,0,1)==1&&result[0]==reference[3*RangeFile.PREFIX]);
            expect(requests.get()==2&&received.get()==RangeFile.BLOCK+529);
        }
        // Neither the analyser nor the decoder may see the incomplete
        // extension after both the original response and retry cut out.
        int page=RangeFile.PREFIX;
        try(RangeFile failed=new RangeFile(working,target,reference.length,start->
                new ByteArrayInputStream(reference,(int)start,start==0?page+60:5))){
            expect(failed.readAt(0,result,0,12)==12);
            try{failed.readAt(page,result,0,12);throw new AssertionError("short extension");}
            catch(EOFException expected){}
            expect(failed.peek(page-9,result,0,12)==9&&failed.peek(page,result,0,1)==-1);
            expect(failed.readAt(0,result,0,page)==page&&Arrays.equals(result,0,page,reference,0,page));
            expect(!failed.published());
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
