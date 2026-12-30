package app.local.yandexmusicbld;

import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;
import javax.net.ssl.HttpsURLConnection;

/** One explicitly confirmed report. Never uses the music API client, its
 * credentials or a URL supplied by an intent, a feed, or a server redirect. */
final class ReportUpload {
    interface Opener { HttpsURLConnection open(URL url)throws IOException; }
    interface Body { void writeTo(OutputStream out,BooleanSupplier cancelled)throws IOException; }

    private static final Pattern LABEL=Pattern.compile("[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?");
    static boolean validHost(String host){
        if(host==null||host.length()>253||host.isEmpty())return false;
        String[] parts=host.split("\\.",-1);
        if(parts.length<2)return false;
        for(String p:parts)if(!LABEL.matcher(p).matches())return false;
        String tld=parts[parts.length-1];
        return tld.length()>=2&&tld.matches(".*[A-Za-z].*");
    }
    // Exact network limit. The decoded UTF-8 export adds a summary, the
    // last crash and a header to the 100 MB retained diagnostic ring.
    static final int WIRE_BYTES=100_000_000;
    private static final int TEXT_BYTES=110_000_000;
    private static final int BUFFER=32*1024;
    private final String host,version;
    private final File cache;
    private final Opener opener;
    private final BooleanSupplier invalid;
    private final AtomicBoolean started=new AtomicBoolean();
    private volatile boolean cancelled;
    private volatile long lastProgress;
    private volatile ScheduledExecutorService timer;
    private volatile HttpsURLConnection connection;
    volatile String receipt="";
    volatile int status;
    volatile boolean timedOut,tooLarge,prepared;

    ReportUpload(String host,String version,File cache,Opener opener){
        this(host,version,cache,opener,()->false);
    }
    ReportUpload(String host,String version,File cache,Opener opener,BooleanSupplier invalid){
        this.host=host;this.version=version;this.cache=cache;this.opener=opener;this.invalid=invalid;
    }
    void cancel(){
        cancelled=true;
        ScheduledExecutorService watch=timer;
        HttpsURLConnection live=connection;
        // Network I/O including disconnect can block. Never do it on the UI.
        if(watch!=null&&live!=null)try{watch.execute(live::disconnect);}
        catch(RejectedExecutionException alreadyClosed){}
    }
    private boolean stopped(){return cancelled||timedOut||invalid.getAsBoolean();}
    private void check()throws IOException{
        if(stopped())throw new InterruptedIOException("cancelled");
    }
    private void limit(long n,long maximum)throws IOException{
        check();
        if(n>maximum){tooLarge=true;throw new IOException("report too large");}
    }
    private static final class FastGzip extends GZIPOutputStream {
        FastGzip(OutputStream stream)throws IOException{super(stream,BUFFER);def.setLevel(Deflater.BEST_SPEED);}
    }
    boolean send(Body body,IntConsumer progress)throws IOException{
        if(!started.compareAndSet(false,true)||stopped()||!validHost(host)||cache==null||!cache.isDirectory()||version==null||
                !version.matches("[0-9]+(?:\\.[0-9]+){2}(?:cbt[0-9]+)?")||version.length()>40)return false;
        // Unlink the empty cache file before writing. Its compressed contents
        // live only while this descriptor is open, including on process death.
        File temp=File.createTempFile("bld-report-",".tmp",cache);
        try(RandomAccessFile spool=new RandomAccessFile(temp,"rw")){
            if(!temp.delete())throw new IOException("private spool unavailable");
            OutputStream bytes=new OutputStream(){
                @Override public void write(int v)throws IOException{limit(spool.getFilePointer()+1,WIRE_BYTES);spool.write(v);}
                @Override public void write(byte[] b,int off,int len)throws IOException{
                    limit(spool.getFilePointer()+len,WIRE_BYTES);spool.write(b,off,len);
                }
            };
            try(FastGzip zip=new FastGzip(bytes)){
                OutputStream bounded=new OutputStream(){
                    long raw;
                    @Override public void write(int v)throws IOException{limit(++raw,TEXT_BYTES);zip.write(v);}
                    @Override public void write(byte[] b,int off,int len)throws IOException{
                        limit(raw+=len,TEXT_BYTES);zip.write(b,off,len);
                    }
                };
                body.writeTo(bounded,this::stopped);
            }
            check();
            prepared=true;
            spool.seek(0);
            return post(spool,(int)spool.length(),progress);
        }finally{
            if(temp.exists())temp.delete();
        }
    }
    private boolean post(RandomAccessFile spool,int length,IntConsumer progress)throws IOException{
        URL target=new URL("https",host,"/v1/diagnostics");
        HttpsURLConnection http=opener.open(target);
        // HttpsURLConnection lacks a write timeout. Abort a stuck socket if
        // neither the upload nor the acknowledgement makes progress.
        ScheduledExecutorService watch=Executors.newSingleThreadScheduledExecutor(r->{
            Thread t=new Thread(r,"bld-report-timeout");t.setDaemon(true);return t;
        });
        connection=http;timer=watch;
        try{
            check();
            http.setInstanceFollowRedirects(false);
            http.setUseCaches(false);
            http.setAllowUserInteraction(false);
            http.setConnectTimeout(12_000);http.setReadTimeout(25_000);
            http.setRequestMethod("POST");http.setDoOutput(true);
            http.setFixedLengthStreamingMode(length);
            http.setRequestProperty("Content-Type","application/gzip");
            http.setRequestProperty("Accept","text/plain");
            http.setRequestProperty("Accept-Encoding","identity");
            http.setRequestProperty("User-Agent","BLD-Diagnostics");
            http.setRequestProperty("X-BLD-Version",version);
            lastProgress=System.nanoTime();
            watch.scheduleWithFixedDelay(()->{
                if(invalid.getAsBoolean()){cancelled=true;http.disconnect();return;}
                if(System.nanoTime()-lastProgress>TimeUnit.SECONDS.toNanos(45)){
                    timedOut=true;http.disconnect();
                }
            },5,5,TimeUnit.SECONDS);
            int sent=0,previous=0;
            progress.accept(0);check();
            try(OutputStream out=http.getOutputStream()){
                byte[] chunk=new byte[BUFFER];
                while(sent<length){
                    check();
                    int n=spool.read(chunk,0,Math.min(length-sent,chunk.length));
                    if(n<1)throw new EOFException();
                    out.write(chunk,0,n);sent+=n;
                    lastProgress=System.nanoTime();
                    int percent=(int)(99L*sent/length);
                    if(percent>previous){previous=percent;progress.accept(percent);}
                }
            }
            check();
            status=http.getResponseCode();
            if(status!=201)return false;
            String type=http.getContentType();
            if(type==null||!"text/plain".equalsIgnoreCase(type.split(";",2)[0].trim()))return false;
            byte[] answer=new byte[18];
            int size=0;
            try(InputStream in=http.getInputStream()){
                while(size<answer.length){
                    check();int n=in.read(answer,size,answer.length-size);
                    if(n<0)break;
                    if(n==0)return false;
                    size+=n;
                }
            }
            check();
            if(size!=16&&(size!=17||answer[16]!='\n'))return false;
            String id=new String(answer,0,16,StandardCharsets.US_ASCII);
            if(!id.matches("[0-9a-f]{16}"))return false;
            receipt=id;
            progress.accept(100);
            return true;
        }finally{
            timer=null;connection=null;
            watch.shutdownNow();
            http.disconnect();
        }
    }
}
