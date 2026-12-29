package app.local.yandexmusicbld;

import java.io.*;
import java.util.BitSet;

// A sparse read-through cache. A partial response is never promoted to an
// offline file. Android extractors may seek to an index at the end of an M4A
// before reading the rest of the track.
final class RangeFile implements Closeable {
    interface Source {InputStream open(long position)throws IOException;}
    static final int BLOCK=65536;
    final File inProgress,complete;
    final long length;
    volatile AudioHeader audio;
    private final int count;
    private final Source source;
    private final RandomAccessFile storage;
    private final BitSet ready;
    private final byte[] scratch=new byte[BLOCK];
    private volatile InputStream stream;
    private long position=-1;
    private volatile boolean cancelled;
    private boolean published,closed;
    private int filled;

    RangeFile(File temp,File target,long bytes,Source source)throws IOException{
        if(bytes<=0||bytes>1073741824L)throw new IOException("size");
        this.source=source;this.inProgress=temp;this.complete=target;this.length=bytes;
        count=(int)((length+BLOCK-1)/BLOCK);ready=new BitSet(count);
        storage=new RandomAccessFile(temp,"rw");
        storage.setLength(0);
    }
    private void stopStream(){
        InputStream s=stream;stream=null;
        if(s!=null)try{s.close();}catch(IOException ignored){}
    }
    void cancel(){cancelled=true;stopStream();}
    synchronized int readAt(long at,byte[] buffer,int offset,int size)throws IOException{
        if(cancelled||closed)throw new IOException("closed");
        if(offset<0||size<0||offset>buffer.length-size||at<0)throw new IOException("bounds");
        if(size==0)return 0;
        if(at>=length)return -1;
        int idx=(int)(at/BLOCK);
        if(!ready.get(idx))fill(idx);
        int n=(int)Math.min(Math.min((long)size,length-at),BLOCK-at%BLOCK);
        storage.seek(at);storage.readFully(buffer,offset,n);
        return n;
    }
    private void fill(int idx)throws IOException{
        long start=(long)idx*BLOCK;int wanted=(int)Math.min(BLOCK,length-start);
        for(int attempt=0;;attempt++){
            if(cancelled)throw new InterruptedIOException();
            try{
                if(position!=start||stream==null){
                    stopStream();stream=source.open(start);position=start;
                }
                InputStream active=stream;
                if(active==null||cancelled)throw new InterruptedIOException();
                int have=0;
                while(have<wanted){
                    int n=active.read(scratch,have,wanted-have);
                    if(n<1)throw new EOFException("short response");
                    if(cancelled)throw new InterruptedIOException();
                    have+=n;position+=n;
                }
                break;
            }catch(IOException error){
                stopStream();position=-1;
                if(attempt>0||cancelled)throw error;
            }
        }
        if(idx==0)try{audio=AudioHeader.read(scratch,wanted);}catch(IOException ignored){}
        storage.seek(start);storage.write(scratch,0,wanted);ready.set(idx);
        if(++filled==count){
            stopStream();
            storage.getFD().sync();
            if(!cancelled)published=inProgress.renameTo(complete);
        }
    }
    boolean published(){return published;}
    @Override public synchronized void close()throws IOException{
        if(closed)return;
        closed=true;stopStream();
        try{storage.close();}finally{if(!published)inProgress.delete();}
    }
}
