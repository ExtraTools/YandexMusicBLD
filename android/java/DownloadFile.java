package app.local.yandexmusicbld;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.ProtocolException;
import java.util.function.BooleanSupplier;
import java.util.regex.*;
import java.util.Arrays;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/**
 * Account / track separation comes from the target path. No URL or user token
 * survives a transfer. Partial data can only be reused when the server proves
 * that the exact same representation, range and total size are still available.
 */
final class DownloadFile {
    private static final long LIMIT=1024L*1024*1024;
    private static final Pattern SLICE=Pattern.compile("bytes (\\d{1,10})-(\\d{1,10})/(\\d{1,10})");
    // Only the adapter's explicit 416 warrants a fresh request after
    // fetch() throws. In particular, never turn throttling into a full GET.
    static final class RangeUnavailable extends IOException {}
    interface Open {HttpURLConnection fetch(long from)throws Exception;}
    interface Listener {void connected(HttpURLConnection c);}
    private final File target,part,info;
    // A strong ETag is scoped to one resource. Keep a fixed-size
    // fingerprint of the final response URL, never its signed text.
    private static byte[] resource(String address){
        try{return MessageDigest.getInstance("SHA-256").digest(address.getBytes(StandardCharsets.UTF_8));}
        catch(NoSuchAlgorithmException unavailable){throw new AssertionError(unavailable);}
    }
    static final class Receipt {
        private final String tag;
        private final byte[] fingerprint;
        Receipt(String etag,String address){tag=etag;fingerprint=resource(address);}
        boolean matches(String etag,String address){
            return strong(tag)&&tag.equals(etag)&&Arrays.equals(fingerprint,resource(address));
        }
    }
    private Receipt completed;
    Receipt completed(){return completed;}
    DownloadFile(File target){
        this.target=target;this.part=new File(target+".part");this.info=new File(target+".meta");
    }
    void discard(){part.delete();info.delete();}
    private static String tag(HttpURLConnection c){
        String etag=c.getHeaderField("ETag");
        return strong(etag)?etag:"";
    }
    private static boolean strong(String value){
        if(value==null||value.length()<3||value.length()>=320||
                value.charAt(0)!='"'||value.charAt(value.length()-1)!='"')return false;
        for(int i=1;i<value.length()-1;i++){
            char ch=value.charAt(i);
            if(ch<=32||ch=='"'||ch==127||ch>255)return false;
        }
        return true;
    }
    private static long size(HttpURLConnection c,int code,long at)throws ProtocolException{
        long length=c.getContentLengthLong();
        String slice=c.getHeaderField("Content-Range");
        boolean full=code==200&&at==0;
        if(full&&slice==null)return length;
        if((code!=206&&!full)||slice==null)throw new ProtocolException("unexpected range");
        Matcher m=SLICE.matcher(slice);
        if(!m.matches())throw new ProtocolException("bad range");
        long start=Long.parseLong(m.group(1)),end=Long.parseLong(m.group(2)),total=Long.parseLong(m.group(3));
        if(start!=at||end+1!=total||total<=start||total>LIMIT||length>=0&&length!=total-at)throw new ProtocolException("incomplete range");
        return total;
    }
    static void check(BooleanSupplier live)throws InterruptedIOException{
        if(!live.getAsBoolean()||Thread.currentThread().isInterrupted())throw new InterruptedIOException();
    }
    AudioHeader transfer(String quality,Open open,Listener events,BooleanSupplier live)throws Exception{
        return transfer(quality,open,events,live,header->true);
    }
    AudioHeader transfer(String quality,Open open,Listener events,BooleanSupplier live,java.util.function.Predicate<AudioHeader> accept)throws Exception{
        completed=null;
        File folder=target.getParentFile();
        if(!folder.isDirectory()&&!folder.mkdirs())throw new IOException("directory");
        long total=-1;long offset=part.length();String expected="";
        byte[] previous=null;
        if(offset>0&&info.length()>0&&info.length()<=1024){
            try(DataInputStream d=new DataInputStream(new FileInputStream(info))){
                if(quality.equals(d.readUTF())){
                    total=d.readLong();expected=d.readUTF();
                    // Legacy or truncated sidecars cannot prove the identity
                    // of an old prefix. Start at zero and retain it on error.
                    previous=new byte[32];d.readFully(previous);
                }
            }catch(IOException invalid){expected="";}
        }
        HttpURLConnection c=null;
        long previousTime=part.lastModified();
        if(strong(expected)&&total>offset&&total<=LIMIT){
            check(live);
            try{c=open.fetch(offset);}
            catch(RangeUnavailable unsupported){/* Reopen from zero, once. */}
            if(c!=null){
                boolean keep=false;
                try{
                    check(live);
                    int code=c.getResponseCode();
                    if(code==200){
                        // This server ignored Range and already supplied a
                        // full response. Use that body, but never append it.
                        offset=0;keep=true;
                    }else if(code==206){
                        try{keep=expected.equals(tag(c))&&total==size(c,code,offset)
                            &&Arrays.equals(previous,resource(c.getURL().toExternalForm()));}
                        catch(ProtocolException mismatch){/* Unusable fragment. */}
                    }else if(code!=416)throw new IOException("HTTP "+code);
                }finally{
                    if(!keep){disconnect(c);c=null;}
                }
            }
        }
        if(c==null){
            check(live);
            offset=0;
            c=open.fetch(-1);
        }
        boolean writing=false,resumable=false;
        try{
            events.connected(c);
            check(live);
            String mime=c.getContentType();
            if(mime!=null&&(mime.startsWith("text/")||mime.contains("json")))throw new IOException("content");
            // A nonzero offset already passed the exact range, length and
            // validator checks above. Parse each response's headers once.
            if(offset==0)total=size(c,c.getResponseCode(),0);
            long limit=Math.min(LIMIT,folder.getUsableSpace()+part.length()-32000000L);
            if(total==0||limit<=0||total>limit)throw new IOException("size");
            String id=offset==0?tag(c):expected;
            Receipt receipt=id.isEmpty()?null:new Receipt(id,c.getURL().toExternalForm());
            check(live);
            // Preserve a verified partial file through failed opens, rejected
            // headers, cancellation and even a timeout before the first byte.
            try(InputStream in=c.getInputStream()){
                byte[] buffer=new byte[65536];
                int n=in.read(buffer);
                check(live);
                if(n<=0)throw new EOFException("short audio");
                if(offset+n>limit||total>0&&offset+n>total)throw new IOException("excess data");
                if(offset>0&&(part.length()!=offset||part.lastModified()!=previousTime)){
                    discard();
                    throw new IOException("changed partial file");
                }
                // Truncate BEFORE changing the validator. A crash must not
                // associate a previous song fragment with a new response.
                try(FileOutputStream out=new FileOutputStream(part,offset>0)){
                    writing=true;
                    if(offset==0){
                        if(info.exists()&&!info.delete())throw new IOException("sidecar");
                        if(total>0&&!id.isEmpty()){
                            try(FileOutputStream stream=new FileOutputStream(info);DataOutputStream meta=new DataOutputStream(stream)){
                                meta.writeUTF(quality);meta.writeLong(total);meta.writeUTF(id);
                                meta.write(receipt.fingerprint);meta.flush();stream.getFD().sync();
                            }
                        }
                    }
                    resumable=total>0&&!id.isEmpty();
                    long bytes=offset;
                    do{
                        check(live);
                        bytes+=n;
                        if(bytes>limit||total>0&&bytes>total)throw new IOException("excess data");
                        out.write(buffer,0,n);
                    }while((n=in.read(buffer))>0);
                    if(n==0||total>=0&&total!=bytes)throw new EOFException("short audio");
                    if(out.getChannel().size()!=bytes)throw new IOException("changed partial file");
                    out.getFD().sync();
                }
            }
            check(live);
            resumable=false;
            AudioHeader header=AudioHeader.inspect(part);
            if(!accept.test(header))throw new IOException("unexpected audio profile");
            check(live);
            if(!part.renameTo(target))throw new IOException("publish");
            completed=receipt;
            return header;
        }finally{
            if(writing&&(!resumable||part.length()==0||part.length()>=total))discard();
            try{events.connected(null);}finally{disconnect(c);}
        }
    }
    private static void disconnect(HttpURLConnection c){
        // A concurrent cancellation can already have closed this response.
        try{c.disconnect();}catch(RuntimeException ignored){}
    }
}
