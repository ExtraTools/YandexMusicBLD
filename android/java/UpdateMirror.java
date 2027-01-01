package app.local.yandexmusicbld;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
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
        if(stopped.getAsBoolean())throw new InterruptedIOException();
        T first=null;
        if(mirror!=null){
            try{first=request.run(mirror);}
            catch(Exception unavailable){/* Network, TLS, incomplete body or validation failed. */}
            if(stopped.getAsBoolean())throw new InterruptedIOException();
            if(first!=null&&!crossCheck.test(first))return first;
        }
        try{return request.run(null);}
        catch(Exception unavailable){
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
    static <T> Feed<T> feed(HttpsURLConnection cn,int maximum,BooleanSupplier stopped,Parser<T> parser)throws Exception{
        try{
            status(cn);
            long length=cn.getContentLengthLong();
            byte[] data=BoundedBody.read(cn.getInputStream(),length,maximum,stopped);
            String raw=StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString();
            return new Feed<>(raw,parser.read(raw),cn.getLastModified());
        }finally{cn.disconnect();}
    }
}
