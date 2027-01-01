package app.local.yandexmusicbld;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.BiPredicate;
import java.util.function.IntConsumer;
import java.security.MessageDigest;
import javax.net.ssl.HttpsURLConnection;

/** One read-only route, from the public certificate embedded at build time.
 * Parsing and validation happen inside each attempt, before it can win. */
final class UpdateMirror {
    static final String RELEASES="releases.json",NEWS="announcement-v2.json";
    private final ReportUpload.Endpoint target;
    private final ReportUpload.Opener opener;
    private UpdateMirror(ReportUpload.Endpoint target,ReportUpload.Opener opener){
        this.target=target;this.opener=opener;
    }
    static UpdateMirror paired(String host,String pair,ReportUpload.Opener opener){
        if(pair==null||pair.isEmpty())return null;
        ReportUpload.Endpoint site=ReportUpload.Endpoint.parse(host,pair);
        return site==null?null:new UpdateMirror(site,opener);
    }
    interface Attempt<T>{ T run(UpdateMirror mirror)throws Exception; }
    interface Parser<T>{ T read(String raw)throws Exception; }
    static final class Feed<T>{
        final String raw;
        final T value;
        final long modified;
        Feed(String raw,T value,long modified){this.raw=raw;this.value=value;this.modified=modified;}
        boolean stale(long now){return modified<=0||modified>now||now-modified>86400000L;}
    }
    /** null means the existing GitHub transport. A second opinion is useful
     * only for an otherwise valid catalog. A failed second opinion cannot
     * invalidate the first one. */
    static <T> T prefer(UpdateMirror mirror,BooleanSupplier stopped,Attempt<T> request,
                        Predicate<T> crossCheck)throws Exception{
        return prefer(mirror,stopped,request,crossCheck,(primary,secondary)->false);
    }
    static <T> T prefer(UpdateMirror mirror,BooleanSupplier stopped,Attempt<T> request,
                        Predicate<T> crossCheck,BiPredicate<T,T> keepPrimary)throws Exception{
        if(stopped.getAsBoolean())throw new InterruptedIOException();
        T first=null;
        if(mirror!=null){
            try{first=request.run(mirror);}
            catch(Exception unavailable){/* Network, TLS, incomplete body or validation failed. */}
            if(stopped.getAsBoolean())throw new InterruptedIOException();
            if(first!=null&&!crossCheck.test(first))return first;
        }
        try{
            T alternate=request.run(null);
            if(stopped.getAsBoolean())throw new InterruptedIOException();
            return first!=null&&(alternate==null||keepPrimary.test(first,alternate))?first:alternate;
        }catch(Exception unavailable){
            if(first==null||stopped.getAsBoolean())throw unavailable;
            return first;
        }
    }
    HttpsURLConnection open(String path)throws Exception{return target.publicUpdate(path,opener);}
    static void status(HttpsURLConnection cn)throws IOException{
        if(cn.getResponseCode()!=200)throw new IOException("Missing response");
        String encoding=cn.getContentEncoding();
        if(encoding!=null&&!"identity".equalsIgnoreCase(encoding))throw new IOException("Unexpected encoding");
    }
    // Android JSONObject coerces strings and accepts trailing content. The
    // Blood release cursor also stops at the closing bracket. Check the
    // complete envelope before either parser can replace a known-good feed.
    static void document(String text,char root)throws IOException{
        Json j=new Json(text);
        if(j.peek()!=root)throw new IOException();
        j.value(0);
        if(j.peek()!=-1)throw new IOException();
    }
    private static final class Json {
        final String text;
        int pos;
        Json(String text){this.text=text;}
        int next(){return pos<text.length()?text.charAt(pos):-1;}
        int peek(){
            int c;
            while((c=next())==' '||c=='\t'||c=='\r'||c=='\n')pos++;
            return c;
        }
        boolean take(char c){if(next()!=c)return false;pos++;return true;}
        void string()throws IOException{
            if(!take('"'))throw new IOException();
            while(!take('"')){
                if(next()<32)throw new IOException();
                if(!take('\\')){pos++;continue;}
                if(take('u')){
                    for(int i=0;i<4;i++){
                        if(next()<0||next()>127||Character.digit((char)next(),16)<0)throw new IOException();
                        pos++;
                    }
                }else if("\"\\/bfnrt".indexOf(next())>=0)pos++;
                else throw new IOException();
            }
        }
        void digits()throws IOException{
            int start=pos;
            while(next()>='0'&&next()<='9')pos++;
            if(start==pos)throw new IOException();
        }
        void value(int depth)throws IOException{
            if(depth>48)throw new IOException();
            int type=peek();
            if(type=='"'){string();return;}
            if(type=='{'||type=='['){
                pos++;char end=type=='{'?'}':']';
                if(peek()==end){pos++;return;}
                do{
                    if(type=='{'){
                        peek();string();peek();
                        if(!take(':'))throw new IOException();
                    }
                    value(depth+1);
                    if(peek()==end){pos++;return;}
                }while(take(','));
                throw new IOException();
            }
            if(text.startsWith("true",pos)||text.startsWith("null",pos)){pos+=4;return;}
            if(text.startsWith("false",pos)){pos+=5;return;}
            take('-');
            if(!take('0'))digits();
            if(take('.'))digits();
            if(take('e')||take('E')){if(!take('+'))take('-');digits();}
        }
    }
    interface Guard {void check()throws IOException;}
    static String hex(byte[] bytes){
        String digits="0123456789abcdef";
        StringBuilder out=new StringBuilder(bytes.length*2);
        for(byte b:bytes)out.append(digits.charAt((b&255)>>>4)).append(digits.charAt(b&15));
        return out.toString();
    }
    static void file(HttpsURLConnection cn,File destination,int size,String sha,Guard guard,IntConsumer progress)throws Exception{
        try{
            guard.check();status(cn);
            long declared=cn.getContentLengthLong();
            if(size<=0||size>UpdatePatch.MAX_APK||sha.length()!=64||declared>=0&&declared!=size)
                throw new IOException("Invalid download size");
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            try(InputStream in=cn.getInputStream();FileOutputStream stream=new FileOutputStream(destination)){
                int bytes=0,n;byte[] b=new byte[65536];
                while((n=in.read(b))!=-1){
                    guard.check();
                    if(n==0||n>size-bytes)throw new IOException("Invalid chunk");
                    stream.write(b,0,n);digest.update(b,0,n);bytes+=n;progress.accept(bytes);
                }
                if(bytes!=size||!sha.equals(hex(digest.digest())))throw new IOException("integrity");
                stream.getFD().sync();
            }
        }finally{cn.disconnect();}
    }
    static final int NEWS_LIMIT=1_550_000;
    static final String UNKNOWN="0000000000000000000000000000000000000000000000000000000000000000";
    // A strict UTF-8 decode is reversible. Never digest JSONObject.toString():
    // order, escapes, spaces and the server's final newline all matter.
    static String revision(String raw)throws Exception{
        return hex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
    }
    static final class WatchFailure extends IOException {
        final int code;
        final long retry;
        WatchFailure(int code,long retry){this.code=code;this.retry=retry;}
    }
    static final class Watch {
        private volatile boolean stopped;
        private volatile HttpsURLConnection connection;

        // Some Android HTTP implementations wait for a socket lock on
        // disconnect. A cancelled wait must never block the UI thread.
        void cancel(java.util.concurrent.Executor closer){
            stopped=true;
            HttpsURLConnection cn=connection;
            if(cn!=null)closer.execute(()->{try{cn.disconnect();}catch(RuntimeException ignored){}});
        }
        private void guard()throws InterruptedIOException{
            if(stopped)throw new InterruptedIOException();
        }
        <T> Feed<T> read(UpdateMirror mirror,String previous,Parser<T> parser)throws Exception{
            guard();
            HttpsURLConnection cn=mirror.open("watch/"+previous);
            connection=cn;
            try{
                guard();
                int code=cn.getResponseCode();
                guard();
                if(code==204){
                    if(previous.equals(UNKNOWN)||cn.getContentLengthLong()>0)throw new IOException("Missing snapshot");
                    return null;
                }
                if(code!=200){
                    long retry=0;
                    if(code==429||code==503){
                        long seconds=cn.getHeaderFieldLong("Retry-After",-1);
                        if(seconds>=0)retry=Math.min(seconds,86400)*1000;
                        else retry=Math.min(86400000L,Math.max(0,cn.getHeaderFieldDate("Retry-After",0)-System.currentTimeMillis()));
                    }
                    throw new WatchFailure(code,retry);
                }
                String type=cn.getContentType();
                if(type==null||!"application/json".equalsIgnoreCase(type.split(";",2)[0].trim()))
                    throw new IOException("Expected news JSON");
                Feed<T> result=readFeed(cn,NEWS_LIMIT,()->stopped,parser);
                guard();
                return result;
            }finally{connection=null;cn.disconnect();}
        }
    }

    /** Keep a cooldown across pause/resume. A missing route is typical
     * during server rollout. Avoid retrying it on every focus change. */
    static final class WatchDelay {
        private long wait=5000;
        private long until,required;
        long remaining(long now){return Math.max(0,until-now);}
        void networkChanged(){until=required;}
        void success(long start,long now,boolean changed){
            wait=5000;required=0;
            // Rate-limit a misconfigured server returning an instant 204.
            until=changed?now+750:Math.max(now+200,start+22000);
        }
        void failure(long now,Exception exception){
            WatchFailure failure=exception instanceof WatchFailure?(WatchFailure)exception:null;
            if(failure!=null&&(failure.code==404||failure.code==405)){
                until=required=now+1200000;
                return;
            }
            long minimum=failure==null?0:failure.retry;
            until=now+Math.max(wait,minimum);
            required=failure!=null&&failure.code==429?until:now+minimum;
            wait=Math.min(wait*2,180000);
        }
    }
    private static <T> Feed<T> readFeed(HttpsURLConnection cn,int maximum,BooleanSupplier stopped,Parser<T> parser)throws Exception{
        status(cn);
        long length=cn.getContentLengthLong();
        byte[] data=BoundedBody.read(cn.getInputStream(),length,maximum,stopped);
        String raw=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
        return new Feed<>(raw,parser.read(raw),cn.getLastModified());
    }
    static <T> Feed<T> feed(HttpsURLConnection cn,int maximum,BooleanSupplier stopped,Parser<T> parser)throws Exception{
        try{return readFeed(cn,maximum,stopped,parser);}
        finally{cn.disconnect();}
    }
}
