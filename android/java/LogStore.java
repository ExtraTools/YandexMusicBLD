package app.local.yandexmusicbld;

import java.io.*;
import java.util.ArrayList;
import java.util.List;
import java.nio.charset.StandardCharsets;

// Single app-private ring. The budget is decimal MB and includes every line
// separator and byte of metadata. The last part can be recovered after a kill.
final class LogStore {
    static final int PARTS=10, MAX_ROW=1024;
    static final long PART_BYTES=10_000_000L;
    private final File path;
    private final long limit;
    private boolean checked;
    LogStore(File folder){this(folder,PART_BYTES);}
    LogStore(File folder,long limit){this.path=folder;this.limit=limit;}
    File part(int i){return new File(path,"events-"+i+".log");}
    private void recover(File f)throws IOException{
        if(!f.isFile()||f.length()==0)return;
        try(RandomAccessFile r=new RandomAccessFile(f,"rw")){
            long end=Math.min(limit,r.length());
            long start=Math.max(0,end-MAX_ROW);
            byte[] data=new byte[(int)(end-start)];
            r.seek(start);r.readFully(data);
            int i=data.length;
            while(i>0&&data[i-1]!='\n')i--;
            if(start+i<r.length())r.setLength(start+i);
        }
    }
    synchronized void append(String line)throws IOException{
        if(line.length()>Math.min(limit,MAX_ROW)||!line.endsWith("\n"))throw new IOException();
        File f=part(0);
        if(!checked){recover(f);checked=true;}
        byte[] raw=line.getBytes(StandardCharsets.US_ASCII);
        if(f.length()+raw.length>limit){
            File last=part(PARTS-1);
            if(last.exists()&&!last.delete())throw new IOException();
            for(int i=PARTS-2;i>=0;i--){
                File from=part(i);
                if(from.exists()&&!from.renameTo(part(i+1)))throw new IOException();
            }
        }
        try(FileOutputStream out=new FileOutputStream(f,true)){out.write(raw);}
        catch(IOException failure){checked=false;throw failure;}
    }
    synchronized long size(){
        long bytes=0;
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
    // Snapshot file descriptors and sizes before touching the destination.
    // A slow document provider must not block synchronous crash reporting.
    void export(OutputStream dest)throws IOException{
        List<FileInputStream> streams=new ArrayList<>(PARTS);
        long[] sizes=new long[PARTS];
        try{
            synchronized(this){
                for(int i=PARTS-1;i>=0;i--){
                    File f=part(i);
                    if(!f.isFile())continue;
                    sizes[streams.size()]=Math.min(f.length(),limit);
                    streams.add(new FileInputStream(f));
                }
            }
            byte[] b=new byte[32768];
            for(int i=0;i<streams.size();i++){
                long left=sizes[i];
                while(left>0){
                    int n=streams.get(i).read(b,0,(int)Math.min(left,b.length));
                    if(n<=0)throw new EOFException();
                    dest.write(b,0,n);left-=n;
                }
            }
            dest.flush();
        }finally{
            for(FileInputStream in:streams)try{in.close();}catch(IOException ignored){}
        }
    }
    synchronized boolean clear(){
        boolean ok=true;
        for(int i=0;i<PARTS;i++){
            File f=part(i);if(f.exists()&&!f.delete())ok=false;
        }
        checked=false;return ok;
    }
}
