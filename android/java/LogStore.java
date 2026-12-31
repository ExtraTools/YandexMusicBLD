package app.local.yandexmusicbld;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.function.BooleanSupplier;

// Single app-private ring. The budget is decimal MB and includes every line
// separator and byte of metadata. The last part can be recovered after a kill.
final class LogStore implements Closeable {
    static final int PARTS=10, MAX_ROW=1024;
    static final long PART_BYTES=10_000_000L;
    private final File path,active;
    private final long limit;
    private final File lastFailure,staging;
    // The app owns one store and serializes changes on its monitor. Only
    // while this unbuffered descriptor is open are the byte counts valid.
    private FileOutputStream writer;
    private long written,reserved;
    LogStore(File folder){this(folder,PART_BYTES);}
    LogStore(File folder,long limit){
        this.path=folder;this.limit=limit;
        active=new File(folder,"events-0.log");
        lastFailure=new File(folder,"failure.last");
        staging=new File(folder,"failure.new");
    }
    File part(int i){return i==0?active:new File(path,"events-"+i+".log");}
    private long completeEnd(RandomAccessFile r)throws IOException{
        long end=Math.min(limit,r.length());
        long start=Math.max(0,end-MAX_ROW);
        byte[] data=new byte[(int)(end-start)];
        r.seek(start);r.readFully(data);
        int i=data.length;
        while(i>0&&data[i-1]!='\n')i--;
        return start+i;
    }
    private long recover()throws IOException{
        if(!active.isFile()||active.length()==0)return 0;
        try(RandomAccessFile r=new RandomAccessFile(active,"rw")){
            long end=completeEnd(r);
            if(end<r.length())r.setLength(end);
            return end;
        }
    }
    @Override public synchronized void close()throws IOException{
        FileOutputStream out=writer;
        writer=null;
        if(out!=null)out.close();
    }
    private void rotate()throws IOException{
        close();
        File last=part(PARTS-1);
        if(last.exists()&&!last.delete())throw new IOException();
        for(int i=PARTS-2;i>=0;i--){
            File from=part(i);
            if(from.exists()&&!from.renameTo(part(i+1)))throw new IOException();
        }
        written=0;
    }
    synchronized void append(String line)throws IOException{
        if(line.length()>Math.min(limit,MAX_ROW)||!line.endsWith("\n"))throw new IOException();
        byte[] raw=line.getBytes(StandardCharsets.US_ASCII);
        if(writer==null){
            written=recover();
            reserved=lastFailure.length();
        }
        if(written+raw.length>limit-reserved)rotate();
        if(writer==null)writer=new FileOutputStream(active,true);
        try{
            writer.write(raw);
            written+=raw.length;
        }catch(IOException|RuntimeException|Error failure){
            // A short write may have left an incomplete row. The next
            // snapshot or append must recheck the file before trusting it.
            try{close();}catch(IOException ignored){}
            throw failure;
        }
    }
    // One fsynced record survives queue overload, a torn last line or a
    // rotation. Never hold this lock while exporting to another process.
    synchronized void pin(String line)throws IOException{
        if(!LogEvent.failure(line)||line.length()>Math.min(limit,MAX_ROW))throw new IOException();
        byte[] raw=line.getBytes(StandardCharsets.US_ASCII);
        try(FileOutputStream out=new FileOutputStream(staging)){
            out.write(raw);
            out.getFD().sync();
        }catch(IOException problem){staging.delete();throw problem;}
        if(!staging.renameTo(lastFailure)){staging.delete();throw new IOException();}
        reserved=raw.length;
        if((writer==null?active.length():written)+reserved>limit){
            File old=part(PARTS-1);
            if(old.exists()&&size()>limit*PARTS)old.delete();
        }
    }
    synchronized String pinned(){
        for(File f:new File[]{staging,lastFailure}){
            int len=(int)Math.min(MAX_ROW+1,f.length());
            if(len==0||len>MAX_ROW)continue;
            try(DataInputStream in=new DataInputStream(new FileInputStream(f))){
                byte[] data=new byte[len];in.readFully(data);
                String line=new String(data,StandardCharsets.US_ASCII);
                if(LogEvent.failure(line))return line;
            }catch(IOException ignored){}
        }
        return "";
    }
    // One-time migration on the worker. Search newest first, with one extra
    // row of overlap so a chunk boundary cannot hide a crash. Never hold the
    // writer lock during the scan or allocate a String for every event.
    String recoverFailure()throws IOException{
        String saved=pinned();
        if(!saved.isEmpty())return saved;
        String line=findFailure();
        synchronized(this){
            // A synchronous crash may have arrived while we scanned.
            saved=pinned();
            if(!saved.isEmpty())return saved;
            if(!line.isEmpty())pin(line);
            return line;
        }
    }
    private String findFailure()throws IOException{
        final int chunk=64*1024;
        byte[] data=new byte[chunk+MAX_ROW];
        String exit="";
        for(int i=0;i<PARTS;i++){
            File file=part(i);
            if(!file.isFile())continue;
            try(RandomAccessFile r=new RandomAccessFile(file,"r")){
                for(long end=Math.min(limit,r.length());end>0;end-=chunk){
                    long offset=Math.max(0,end-data.length);
                    int len=(int)(end-offset);
                    r.seek(offset);r.readFully(data,0,len);
                    for(int j=len-1;j>=Math.max(0,len-chunk);j--){
                        if(data[j]!='\n')continue;
                        int before=j-1;
                        while(before>=0&&data[before]!='\n')before--;
                        int start=before+1,size=j-before;
                        j=start;
                        if(size<22||size>MAX_ROW||before<0&&offset>0)continue;
                        if(data[start+15]!='r'||data[start+14]!='c'&&data[start+14]!='p')continue;
                        String row=new String(data,start,size,StandardCharsets.US_ASCII);
                        if(!LogEvent.failure(row))continue;
                        // Older builds recorded Android's generic Java exit
                        // at restart, after the more useful exception itself.
                        if(exit.isEmpty()){
                            if(!row.startsWith(" process_exit_error 4 ",13))return row;
                            exit=row;
                        }else if(LogEvent.javaMatch(row,LogEvent.failureTime(exit),4))return row;
                    }
                }
            }
        }
        return exit;
    }
    synchronized long size(){
        long bytes=lastFailure.length();
        for(int i=0;i<PARTS;i++)bytes+=part(i).length();
        return bytes;
    }
    synchronized String tail(int i,int bytes)throws IOException{
        File f=part(i);if(!f.isFile())return "";
        try(RandomAccessFile r=new RandomAccessFile(f,"r")){
            int len=(int)Math.min(r.length(),bytes);
            byte[] data=new byte[len];long start=r.length()-len;
            r.seek(start);r.readFully(data);
            int offset=0;
            if(start>0){r.seek(start-1);if(r.read()!='\n')while(offset<data.length&&data[offset++]!='\n'){}}
            return new String(data,offset,len-offset,StandardCharsets.US_ASCII);
        }
    }
    // Capture on the journal worker before handing off to the export thread.
    // Open descriptors survive a rotation or unlink, and the saved lengths
    // exclude later appends. No provider work or bulk reads under this lock.
    synchronized Snapshot snapshot()throws IOException{
        Snapshot data=new Snapshot(pinned());
        boolean complete=false;
        try{
            for(int i=PARTS-1;i>=0;i--){
                File f=part(i);
                if(!f.isFile())continue;
                // Before recovery, a later append could truncate and reuse
                // the torn tail while the snapshot is still being read.
                if(i==0&&writer==null){
                    try(RandomAccessFile r=new RandomAccessFile(f,"r")){
                        data.sizes[data.count]=completeEnd(r);
                    }
                }else data.sizes[data.count]=Math.min(f.length(),limit);
                data.streams[data.count]=new FileInputStream(f);
                data.count++;
            }
            complete=true;
            return data;
        }finally{if(!complete)data.close();}
    }
    static final class Snapshot implements Closeable {
        final String pinned;
        private final FileInputStream[] streams=new FileInputStream[PARTS];
        private final long[] sizes=new long[PARTS];
        private int count;
        private Snapshot(String pinned){this.pinned=pinned;}
        private static void check(BooleanSupplier cancelled)throws InterruptedIOException{
            if(Thread.currentThread().isInterrupted()||cancelled.getAsBoolean())throw new InterruptedIOException();
        }
        // All destinations receive the same filtered TXT. A network write
        // failure or cancellation stops the scan without draining the ring.
        void writeReport(OutputStream dest,BooleanSupplier cancelled)throws IOException{
            check(cancelled);
            LogExport report=new LogExport(dest,pinned);
            export(report,cancelled);
            check(cancelled);
            report.finish();
            check(cancelled);
        }
        void export(OutputStream dest)throws IOException{export(dest,()->false);}
        private void export(OutputStream dest,BooleanSupplier cancelled)throws IOException{
            byte[] b=new byte[32768];
            for(int i=0;i<count;i++){
                long left=sizes[i];
                while(left>0){
                    check(cancelled);
                    int n=streams[i].read(b,0,(int)Math.min(left,b.length));
                    if(n<=0)throw new EOFException();
                    dest.write(b,0,n);left-=n;
                }
            }
            dest.flush();
        }
        @Override public void close(){
            for(int i=0;i<count;i++)try{streams[i].close();}catch(IOException ignored){}
            count=0;
        }
    }
    void export(OutputStream dest)throws IOException{
        try(Snapshot view=snapshot()){view.export(dest);}
    }
    synchronized boolean clear(){
        boolean ok=true;
        try{close();}catch(IOException e){ok=false;}
        for(int i=0;i<PARTS;i++){
            File f=part(i);if(f.exists()&&!f.delete())ok=false;
        }
        for(File f:new File[]{lastFailure,staging})if(f.exists()&&!f.delete())ok=false;
        return ok;
    }
}
