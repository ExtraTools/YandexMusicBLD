package app.local.yandexmusicbld;

import java.io.*;
import java.util.Arrays;
import java.util.BitSet;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

// The extractor may seek to a trailing index before playing from the start.
// The disk mode promotes only complete responses. The streaming mode keeps
// a small rolling window and never opens a file.
final class RangeFile implements Closeable {
    interface Source {InputStream open(long position)throws IOException;}
    interface Completed {void accept(RangeFile file)throws IOException;}
    private final Completed completed;
    static final int BLOCK=65536;
    // Many extractors only need the signature to pick a decoder. Don't
    // wait for 64 KiB on a slow link or start a second request to probe it.
    static final int PREFIX=8192;
    // At most one unfinished disk block, from an initial probe or a
    // speculative read interrupted by Play. It can be the second block.
    // Keep it in scratch until a seek needs that buffer for another block.
    // Only the first headBytes have been verified, including after a retry.
    private byte[] head;
    private int headPage,headBytes;
    final File inProgress,complete;
    final long length;
    volatile AudioHeader audio;
    private final int count;
    private final Source source;
    private final RandomAccessFile storage;
    private final BitSet ready;
    private final Window window;
    // Android usually consumes a block in many small reads. Keep the last
    // complete block in the existing transfer buffer, including on disk hits.
    private final byte[] scratch=new byte[BLOCK];
    private int resident=-1;
    private long directEnd=-1;
    private final AtomicReference<InputStream> stream=new AtomicReference<>();
    private long position=-1;
    private volatile boolean cancelled;
    private volatile boolean published,closed;
    private int filled;

    RangeFile(long bytes,Source source)throws IOException{
        this(bytes,source,0);
    }
    RangeFile(long bytes,Source source,int durationMs)throws IOException{
        if(bytes<=0||bytes>1073741824L)throw new IOException("size");
        length=bytes;this.source=source;
        inProgress=complete=null;storage=null;ready=null;completed=null;count=0;
        window=new Window(durationMs);
    }
    RangeFile(File temp,File target,long bytes,Source source)throws IOException{
        this(temp,target,bytes,source,RangeFile::publish);
    }
    RangeFile(File temp,File target,long bytes,Source source,Completed completed)throws IOException{
        this.completed=completed;window=null;
        if(bytes<=0||bytes>1073741824L)throw new IOException("size");
        this.source=source;this.inProgress=temp;this.complete=target;this.length=bytes;
        count=(int)((length+BLOCK-1)/BLOCK);ready=new BitSet(count);
        storage=new RandomAccessFile(temp,"rw");
        storage.setLength(0);
    }
    private void stopStream(){
        InputStream s=stream.getAndSet(null);
        // The socket may have been disconnected to interrupt a blocked
        // decoder. Android can signal an already closed response as a
        // state exception even when ownership was taken exactly once.
        if(s!=null)try{s.close();}catch(IOException|RuntimeException ignored){}
    }
    // Finish a bounded speculative HTTP response. Keep its verified blocks
    // and resume at the next missing byte when a decoder actually asks.
    synchronized void park(){stopStream();position=-1;}
    private static final class TimeoutHandoff extends InterruptedIOException {}
    // Set only while warm() owns this monitor. Playback retries stay independent.
    private BooleanSupplier warming;
    // Called once, before the decoder owns this source. During prefetch
    // check for a handoff after each 8 KiB, including in the second block.
    synchronized int warm(int limit,BooleanSupplier demanded)throws IOException{
        if(cancelled||closed)throw new InterruptedIOException();
        if(limit!=BLOCK&&limit!=2*BLOCK)throw new IllegalArgumentException("prefix");
        if(head!=null||filled!=0||window!=null&&window.headerMask!=0)throw new IOException("already read");
        int until=(int)Math.min(length,limit),at=0;
        warming=demanded;
        try{
            do{
                int n=Math.min(PREFIX,until-at);
                if(window!=null)window.load(at/PREFIX);
                else{
                    int within=at%BLOCK;
                    resident=-1;
                    receive(at,scratch,within,n);
                    if(within+n==BLOCK||at+n==length){
                        storeBlock(at/BLOCK,within+n);
                        resident=at/BLOCK;
                    }
                }
                at+=n;
            }while(at<until&&!demanded.getAsBoolean());
        }catch(TimeoutHandoff claimed){
            // Only completed pages count toward the handoff.
        }finally{warming=null;park();}
        if(cancelled)throw new InterruptedIOException();
        if(window==null&&at<length&&at%BLOCK!=0){
            headPage=at/BLOCK;
            head=scratch;headBytes=at%BLOCK;
            if(headPage==0)inspect(head,headBytes);
        }
        return at;
    }
    void signalCancel(){cancelled=true;}
    void cancel(){signalCancel();stopStream();}
    synchronized int readAt(long at,byte[] buffer,int offset,int size)throws IOException{
        if(cancelled||closed)throw new IOException("closed");
        if(offset<0||size<0||offset>buffer.length-size||at<0)throw new IOException("bounds");
        if(size==0)return 0;
        if(at>=length)return -1;
        int idx=(int)(at/BLOCK);
        int within=(int)(at%BLOCK);
        int n=(int)Math.min(Math.min((long)size,length-at),BLOCK-within);
        if(window!=null)return window.read((int)at,buffer,offset,n);
        if(head!=null&&idx==headPage&&within+n<=headBytes){
            System.arraycopy(head,within,buffer,offset,n);
            return n;
        }
        if(idx!=resident){
            // Index probes and one-off seeks into an already stored block
            // only need a handful of bytes. Keep the playing block hot.
            // Promote the probed block only on a second sequential read.
            if(ready.get(idx)&&(at!=directEnd||within==0)){
                directEnd=-1;
                storage.seek(at);
                storage.readFully(buffer,offset,n);
                directEnd=at+n;
                return n;
            }
            // A short read, retry or cancellation can overwrite half of
            // scratch. Never treat it as the previous block in that case.
            resident=-1;
            // Once playback has progressed beyond the signature, finish
            // this block before switching responses. Otherwise alternating
            // index and sample probes could reopen it on every return.
            if(head!=null&&idx!=headPage&&headBytes>PREFIX&&!ready.get(idx)
                    &&position==(long)headPage*BLOCK+headBytes)fill(headPage,BLOCK);
            if(head==scratch&&idx!=headPage)head=Arrays.copyOf(scratch,headBytes);
            if(!ready.get(idx))fill(idx,within+n);
            else{
                long start=(long)idx*BLOCK;
                storage.seek(start);
                storage.readFully(scratch,0,(int)Math.min(BLOCK,length-start));
            }
            if(ready.get(idx))resident=idx;
        }
        directEnd=-1;
        System.arraycopy(scratch,within,buffer,offset,n);
        return n;
    }
    // A read-only second consumer for the profile spectrum. Missing data is
    // a hole, not permission to load another range. Never reposition the
    // network stream, evict a page or change the player read-ahead state.
    synchronized int peek(long at,byte[] buffer,int offset,int size)throws IOException{
        if(offset<0||size<0||offset>buffer.length-size||at<0)throw new IOException("bounds");
        if(size==0)return 0;
        if(cancelled||closed||at>=length)return -1;
        int n=(int)Math.min(Math.min(size,length-at),BLOCK-at%BLOCK);
        if(window!=null)return window.peek((int)at,buffer,offset,n);
        int page=(int)(at/BLOCK),within=(int)(at%BLOCK);
        if(!ready.get(page)){
            if(head==null||page!=headPage||within>=headBytes)return -1;
            n=Math.min(n,headBytes-within);
            System.arraycopy(head,within,buffer,offset,n);
        }else if(page==resident)System.arraycopy(scratch,within,buffer,offset,n);
        else{
            storage.seek(at);
            storage.readFully(buffer,offset,n);
        }
        return n;
    }
    private boolean listening;
    // The extractor can run a fraction ahead of a newly opened player.
    // Wait only at the contiguous frontier, never on a historical hole
    // or an unfetched seek target. wait() releases the playback lock.
    synchronized int follow(long at,byte[] buf,int off,int size)throws IOException{
        int got=peek(at,buf,off,size);
        if(got>=0||at>=length||cancelled||closed||position!=at)return got;
        long expires=System.nanoTime()+420000000L;
        listening=true;
        try{
            while(!cancelled&&!closed&&at==position){
                long ns=expires-System.nanoTime();
                if(ns<=0)break;
                try{wait((ns+999999)/1000000);}
                catch(InterruptedException e){Thread.currentThread().interrupt();return -1;}
            }
        }finally{listening=false;}
        return peek(at,buf,off,size);
    }
    private final class Window {
        private static final int HEADER=BLOCK/PREFIX,INDEX=BLOCK/PREFIX;
        private final int slots;
        private final byte[][] pages;
        private final int[] tags;
        Window(int durationMs){
            // MediaPlayer reads several seconds ahead of the playhead.
            // Retain a time window instead of evicting lossless frames
            // faster than the visible spectrum can consume them. Allocate
            // each page on demand, never prefetch for an animation.
            long bytes=durationMs>0?length*9000L/durationMs:0;
            slots=(int)Math.max(48,Math.min(240,(bytes+PREFIX-1)/PREFIX+INDEX));
            pages=new byte[slots+2*INDEX][];
            tags=new int[pages.length];
        }
        // The player can seek to an MP4's moov atom before it reads any
        // samples. Do not lose that small trailing index to an unrelated
        // audio page after a seek. Pin only pages fetched by the player.
        private final int tail=Math.max(HEADER+INDEX,(int)((length+PREFIX-1)/PREFIX)-INDEX);
        private int slot(int page){
            if(page<HEADER+INDEX)return slots+page-HEADER;
            if(page>=tail)return slots+INDEX+(page-tail);
            return page%slots;
        }
        private int headerMask;
        // The last pages may have been read as an index before playback.
        // Once the response reaches that cached suffix it has no more
        // missing bytes to deliver, even though position is short of EOF.
        private void finishTail(){
            if(length-position>BLOCK)return;
            for(long pos=position;pos<length;pos+=PREFIX){
                int page=(int)(pos/PREFIX);
                if(page<HEADER?(headerMask&(1<<page))==0:tags[slot(page)]!=page)return;
            }
            stopStream();
        }
        int peek(int at,byte[] buffer,int offset,int size){
            int copied=0;
            while(copied<size){
                int pos=at+copied,page=pos/PREFIX,within=pos%PREFIX;
                int take=Math.min(size-copied,PREFIX-within);
                if(page<HEADER){
                    if((headerMask&(1<<page))==0)break;
                    System.arraycopy(scratch,pos,buffer,offset+copied,take);
                }else{
                    int slot=slot(page);
                    if(tags[slot]!=page)break;
                    System.arraycopy(pages[slot],within,buffer,offset+copied,take);
                }
                copied+=take;
            }
            return copied==0?-1:copied;
        }
        byte[] load(int page)throws IOException{
            int begin=page*PREFIX;
            int valid=(int)Math.min(PREFIX,length-begin);
            if(page<HEADER){
                int bit=1<<page;
                if((headerMask&bit)==0){
                    receive(begin,scratch,begin,valid);
                    headerMask|=bit;
                    finishTail();
                    int headerBytes=(int)Math.min(BLOCK,length);
                    int all=(1<<((headerBytes+PREFIX-1)/PREFIX))-1;
                    if(page==0||headerMask==all)inspect(scratch,headerMask==all?headerBytes:valid);
                }
                return scratch;
            }
            int slot=slot(page);
            if(tags[slot]!=page){
                if(pages[slot]==null)pages[slot]=new byte[PREFIX];
                // A failed partial transfer invalidates the old page.
                tags[slot]=0;
                receive(begin,pages[slot],0,valid);
                tags[slot]=page;
                finishTail();
            }
            return pages[slot];
        }
        int read(int at,byte[] buffer,int offset,int size)throws IOException{
            int copied=0;
            while(copied<size){
                int pos=at+copied,page=pos/PREFIX,within=pos%PREFIX;
                int take=Math.min(size-copied,PREFIX-within);
                System.arraycopy(load(page),page<HEADER?pos:within,buffer,offset+copied,take);
                copied+=take;
            }
            return copied;
        }
    }
    private void receive(long start,byte[] buffer,int offset,int wanted)throws IOException{
        int have=0;
        for(int attempt=0;;attempt++){
            if(cancelled)throw new InterruptedIOException();
            try{
                // A short transfer may have already filled most of this
                // block. Reopen at the first unread byte, preserving the
                // checked prefix rather than downloading it a second time.
                long resume=start+have;
                if(position!=resume||stream.get()==null){
                    stopStream();stream.set(source.open(resume));position=resume;
                }
                InputStream active=stream.get();
                if(active==null||cancelled)throw new InterruptedIOException();
                while(have<wanted){
                    int n=active.read(buffer,offset+have,wanted-have);
                    if(n<1)throw new EOFException("short response");
                    if(cancelled)throw new InterruptedIOException();
                    have+=n;position+=n;
                }
                if(listening)notifyAll();
                break;
            }catch(IOException error){
                stopStream();position=-1;
                // Play arrived during a stalled preview. Retry a partial
                // page once at the exact offset. On another timeout hand
                // off all complete pages and repeat only the unfinished one.
                if(!cancelled&&warming!=null&&(have==0||attempt>0)
                        &&error instanceof java.net.SocketTimeoutException&&warming.getAsBoolean()){
                    if(start==0)throw error;
                    throw new TimeoutHandoff();
                }
                if(attempt>0||cancelled)throw error;
            }
        }
    }
    private void fill(int idx,int end)throws IOException{
        long start=(long)idx*BLOCK;
        int wanted=(int)Math.min(BLOCK,length-start);
        int already=idx==headPage&&head!=null?headBytes:0;
        if(already!=0&&head!=scratch)System.arraycopy(head,0,scratch,0,already);
        // Keep the response open but unblock the first decoder reads in
        // 8 KiB steps. A partial warm handoff can also be in block two.
        // Subsequent playback still transfers and stores full blocks.
        int until=idx==0||already!=0?Math.min(wanted,((end+PREFIX-1)/PREFIX)*PREFIX):wanted;
        receive(start+already,scratch,already,until-already);
        if(until<wanted){
            head=scratch;headPage=idx;headBytes=until;
            if(idx==0&&already==0)inspect(scratch,until);
            return;
        }
        storeBlock(idx,wanted);
        if(already!=0)head=null;
    }
    private void inspect(byte[] bytes,int size){
        try{audio=AudioHeader.read(bytes,size);}catch(IOException ignored){}
    }
    private void storeBlock(int idx,int wanted)throws IOException{
        if(idx==0)inspect(scratch,wanted);
        storage.seek((long)idx*BLOCK);storage.write(scratch,0,wanted);ready.set(idx);
        if(++filled==count){
            stopStream();
            if(!cancelled)completed.accept(this);
        }
    }
    // Called at most once by the owner after every block has been
    // written. The owner serializes publication with close(). Readers
    // may still seek, so do not hold their monitor across the disk flush.
    boolean publish()throws IOException{
        if(storage==null||published||closed||filled!=count)return false;
        storage.getFD().sync();
        published=inProgress.renameTo(complete);
        return published;
    }
    boolean published(){return published;}
    @Override public synchronized void close()throws IOException{
        if(closed)return;
        closed=true;if(listening)notifyAll();stopStream();
        if(storage==null)return;
        try{storage.close();}finally{if(!published)inProgress.delete();}
    }
}
