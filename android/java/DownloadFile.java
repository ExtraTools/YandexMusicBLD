package app.local.yandexmusicbld;

import java.io.*;
import java.net.HttpURLConnection;
import java.util.function.BooleanSupplier;
import java.util.regex.*;

/**
 * Account / track separation comes from the target path. No URL or user token
 * survives a transfer. Partial data can only be reused when the server proves
 * that the exact same representation, range and total size are still available.
 */
final class DownloadFile {
    private static final long LIMIT=1024L*1024*1024;
    private static final Pattern SLICE=Pattern.compile("bytes (\\d{1,10})-(\\d{1,10})/(\\d{1,10})");
    interface Open {HttpURLConnection fetch(long from)throws Exception;}
    interface Listener {void connected(HttpURLConnection c);}
    private final File target,part,info;
    DownloadFile(File target){
        this.target=target;this.part=new File(target+".part");this.info=new File(target+".meta");
    }
    void discard(){part.delete();info.delete();}
    private static String tag(HttpURLConnection c){
        String etag=c.getHeaderField("ETag");
        return etag!=null&&etag.length()>2&&etag.length()<320&&etag.startsWith("\"")&&etag.endsWith("\"")?etag:"";
    }
    private static long size(HttpURLConnection c,long at)throws IOException{
        int code=c.getResponseCode();
        long length=c.getContentLengthLong();
        if(code==200&&at==0)return length;
        String slice=c.getHeaderField("Content-Range");
        if(code!=206||slice==null)throw new IOException("unexpected range");
        Matcher m=SLICE.matcher(slice);
        if(!m.matches())throw new IOException("bad range");
        long start=Long.parseLong(m.group(1)),end=Long.parseLong(m.group(2)),total=Long.parseLong(m.group(3));
        if(start!=at||end+1!=total||total<=start||total>LIMIT||length>=0&&length!=total-at)throw new IOException("incomplete range");
        return total;
    }
    static void check(BooleanSupplier live)throws InterruptedIOException{
        if(!live.getAsBoolean()||Thread.currentThread().isInterrupted())throw new InterruptedIOException();
    }
    AudioHeader transfer(String quality,Open open,Listener events,BooleanSupplier live)throws Exception{
        return transfer(quality,open,events,live,header->true);
    }
    AudioHeader transfer(String quality,Open open,Listener events,BooleanSupplier live,java.util.function.Predicate<AudioHeader> accept)throws Exception{
        File folder=target.getParentFile();
        if(!folder.isDirectory()&&!folder.mkdirs())throw new IOException("directory");
        long total=-1;long offset=part.length();String expected="";
        if(offset>0&&info.length()>0&&info.length()<=1024){
            try(DataInputStream d=new DataInputStream(new FileInputStream(info))){
                if(quality.equals(d.readUTF())){
                    total=d.readLong();expected=d.readUTF();
                }
            }catch(IOException invalid){expected="";}
        }
        HttpURLConnection c=null;
        if(!expected.isEmpty()&&total>offset&&total<=LIMIT){
            check(live);
            try{
                c=open.fetch(offset);
                if(c.getResponseCode()!=206||!expected.equals(tag(c))||total!=size(c,offset)){
                    c.disconnect();c=null;
                }
            }catch(Exception invalid){
                if(c!=null)c.disconnect();
                c=null;check(live);
                // No append after an unusable range. Re-validate with a
                // normal request, including providers with no byte ranges.
            }
        }
        checkOrDisconnect(live,c);
        if(c==null){
            discard();offset=0;
            c=open.fetch(-1);
        }
        boolean resumable=false;
        try{
            events.connected(c);
            check(live);
            String mime=c.getContentType();
            if(mime!=null&&(mime.startsWith("text/")||mime.contains("json")))throw new IOException("content");
            total=size(c,offset);
            long limit=Math.min(LIMIT,folder.getUsableSpace()+offset-32000000L);
            if(total==0||limit<=0||total>limit)throw new IOException("size");
            String id=tag(c);
            if(total>0&&!id.isEmpty()){
                if(offset==0){
                    try(FileOutputStream stream=new FileOutputStream(info);DataOutputStream meta=new DataOutputStream(stream)){
                        meta.writeUTF(quality);meta.writeLong(total);meta.writeUTF(id);meta.flush();stream.getFD().sync();
                    }
                }
                resumable=true;
            }
            long bytes=offset;
            try(InputStream in=c.getInputStream();FileOutputStream out=new FileOutputStream(part,offset>0)){
                byte[] buffer=new byte[65536];int n;
                while((n=in.read(buffer))!=-1){
                    check(live);
                    bytes+=n;
                    if(bytes>limit||total>0&&bytes>total)throw new IOException("excess data");
                    out.write(buffer,0,n);
                }
                if(bytes==0||total>=0&&total!=bytes)throw new EOFException("short audio");
                out.getFD().sync();
            }
            check(live);
            resumable=false;
            AudioHeader header=AudioHeader.inspect(part);
            if(!accept.test(header))throw new IOException("unexpected audio profile");
            check(live);
            if(!part.renameTo(target))throw new IOException("publish");
            return header;
        }finally{
            if(!resumable||part.length()==0||part.length()>=total)discard();
            events.connected(null);c.disconnect();
        }
    }
    private static void checkOrDisconnect(BooleanSupplier live,HttpURLConnection c)throws InterruptedIOException{
        try{check(live);}catch(InterruptedIOException interrupted){if(c!=null)c.disconnect();throw interrupted;}
    }
}
