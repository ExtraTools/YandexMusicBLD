package app.local.yandexmusicbld;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.cert.Certificate;
import java.util.*;
import java.util.zip.GZIPInputStream;
import javax.net.ssl.HttpsURLConnection;

/** Transport contract, with synthetic bytes and no DNS or network access. */
final class ReportUploadTest {
    private static final String HOST="reports.invalid",VERSION="1.2.3cbt9",ID="0123456789abcdef";
    private static final byte[] payload=new byte[256*1024+57];
    private static final ReportUpload.Body body=(out,cancelled)->out.write(payload);
    private static File cache;

    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static void clean(){
        String[] files=cache.list();
        check(files!=null&&files.length==0,"report left in cache");
    }

    private static final class Exchange extends HttpsURLConnection implements ReportUpload.Opener {
        int opens,code=201,percent=-1;
        boolean timeout,cancelAtEof;
        volatile boolean disconnected;
        String type="text/plain",reply=ID;
        Runnable firstWrite;
        boolean revoked;
        final ByteArrayOutputStream wire=new ByteArrayOutputStream();
        OutputStream sink=wire;
        long sent;
        final ReportUpload upload;

        Exchange()throws IOException{
            super(new URL("https://"+HOST+"/v1/diagnostics"));
            upload=new ReportUpload(HOST,VERSION,cache,this,()->revoked);
            check(upload.receipt.isEmpty()&&upload.status==0,"dirty initial state");
        }
        public HttpsURLConnection open(URL target){
            clean();
            check(++opens==1,"unexpected retry");
            check(target.toExternalForm().equals(url.toExternalForm()),"unexpected endpoint");
            return this;
        }
        public void disconnect(){disconnected=true;}
        public void connect(){}
        public boolean usingProxy(){return false;}
        public String getCipherSuite(){return "test";}
        public Certificate[] getLocalCertificates(){return null;}
        public Certificate[] getServerCertificates(){return null;}
        public int getResponseCode()throws IOException{
            if(timeout)throw new SocketTimeoutException();
            return code;
        }
        public String getHeaderField(String name){
            if("Content-Type".equalsIgnoreCase(name))return type;
            if("Location".equalsIgnoreCase(name)&&code/100==3)return "https://other.invalid/";
            return null;
        }
        public long getContentLengthLong(){return reply.getBytes(StandardCharsets.UTF_8).length;}
        public InputStream getInputStream(){
            return new ByteArrayInputStream(reply.getBytes(StandardCharsets.UTF_8)){
                public int read(byte[] b,int at,int len){
                    int n=super.read(b,at,Math.min(3,len));
                    if(n<0&&cancelAtEof)upload.cancel();
                    return n;
                }
            };
        }
        public OutputStream getOutputStream(){
            return new OutputStream(){
                public void write(int b)throws IOException{sink.write(b);sent++;written();}
                public void write(byte[] b,int at,int len)throws IOException{sink.write(b,at,len);sent+=len;written();}
                private void written(){
                    Runnable callback=firstWrite;
                    firstWrite=null;
                    if(callback!=null)callback.run();
                }
            };
        }
        void progress(int value){
            check(value>percent&&value<=100&&(percent!=-1||value==0),"invalid progress");
            if(value==100)check(percent==99&&ID.equals(upload.receipt)&&upload.status==201,"premature completion");
            percent=value;
        }
        long fixedLength(){return fixedContentLengthLong>=0?fixedContentLengthLong:fixedContentLength;}
        void reject(ReportUpload.Body source)throws IOException{
            try{check(!upload.send(source,this::progress),"failed upload accepted");}
            catch(IOException expected){}
            check(percent<100&&upload.receipt.isEmpty(),"receipt exposed after failure");
            check(opens==0||disconnected,"connection leaked after failure");
            clean();
        }
        void success(String response)throws IOException{
            reply=response;
            check(upload.send(body,this::progress),"valid upload rejected");
            check(upload.status==201&&ID.equals(upload.receipt)&&opens==1,"wrong receipt or status");
            check(percent==100&&disconnected,"unfinished exchange");
            check(!upload.send(body,this::progress)&&opens==1,"reused a confirmed upload");
            check(getDoOutput()&&"POST".equals(getRequestMethod())&&!getInstanceFollowRedirects(),"unsafe POST");
            check(!getUseCaches()&&getConnectTimeout()>0&&getReadTimeout()>0,"cache or timeout not configured");
            check(!getAllowUserInteraction()&&"BLD-Diagnostics".equals(getRequestProperty("User-Agent")),"unexpected client identity");
            check("application/gzip".equals(getRequestProperty("Content-Type")),"wrong content type");
            check(VERSION.equals(getRequestProperty("X-BLD-Version")),"wrong version");
            Set<String> allowed=Set.of("content-type","x-bld-version","accept","accept-encoding",
                "user-agent","connection","cache-control","content-length");
            for(String key:getRequestProperties().keySet())
                check(allowed.contains(key.toLowerCase(Locale.ROOT)),"unexpected report header");
            check(fixedLength()==wire.size()&&upload.wireBytes==wire.size()&&chunkLength<0,"expected compressed fixed length");
            try(GZIPInputStream gzip=new GZIPInputStream(new ByteArrayInputStream(wire.toByteArray()))){
                check(Arrays.equals(payload,gzip.readAllBytes()),"payload changed");
            }
            clean();
        }
    }
    private static void hosts()throws Exception{
        String label="a".repeat(63),longest=(label+".").repeat(3)+"b".repeat(61);
        for(String good:new String[]{HOST,"a.co","V2.Reports.EXAMPLE","xn--d1acufc.xn--p1ai","test-1.a2.org",longest})
            check(ReportUpload.validHost(good),"valid hostname rejected");
        for(String bad:new String[]{null,"","localhost",".invalid","bad..invalid","bad.invalid.","user@bad.invalid",
                "https://bad.invalid","bad.invalid:443","bad.invalid/path","bad.invalid?q","bad.invalid#x",
                "bad.invalid\\dir","bad.invalid\r\n"," bad.invalid","bad.invalid ","bad_name.invalid","-a.invalid",
                "a-.invalid","127.0.0.1","bad.123","[::1]","пример.рф",label+"x.invalid",longest+"x"})
            check(!ReportUpload.validHost(bad),"invalid hostname accepted");
        Exchange e=new Exchange();
        try{
            ReportUpload invalid=new ReportUpload("user@bad.invalid",VERSION,cache,e);
            check(!invalid.send(body,p->{}),"invalid destination accepted");
        }catch(IllegalArgumentException|IOException expected){}
        check(e.opens==0,"invalid destination opened");
        ReportUpload badVersion=new ReportUpload(HOST,VERSION+"\r\nInjected: value",cache,e);
        check(!badVersion.send(body,p->{})&&e.opens==0,"invalid version submitted");
        clean();
    }
    private static void failures()throws Exception{
        for(int code:new int[]{200,204,301,302,307,308,400,413,429,500,503}){
            Exchange e=new Exchange();e.code=code;e.reject(body);
            check(e.opens==1&&e.upload.status==code&&!e.getInstanceFollowRedirects(),"HTTP error mishandled");
        }
        for(String reply:new String[]{"",ID.substring(1),ID+"0",ID.toUpperCase(Locale.ROOT),"g"+ID.substring(1),
                " "+ID,ID+" ",ID+"\n\n",ID+"\nmore",ID+"x".repeat(8192)}){
            Exchange e=new Exchange();e.reply=reply;e.reject(body);
            check(e.upload.bodySent&&e.upload.status==201&&e.percent==99,"receipt validation skipped");
        }
        Exchange mime=new Exchange();mime.type="text/html";mime.reject(body);
        Exchange timeout=new Exchange();timeout.timeout=true;timeout.reject(body);
        check(timeout.opens==1&&timeout.upload.status==0,"timeout retried or status fabricated");
        Exchange failed=new Exchange();
        failed.reject((out,cancelled)->{out.write(payload,0,500);throw new IOException("source");});
        check(failed.opens==0,"sent incomplete gzip");
    }
    private static void cancellations()throws Exception{
        Exchange before=new Exchange();before.upload.cancel();before.upload.cancel();
        before.reject((out,cancelled)->{throw new AssertionError("cancelled source read");});
        check(before.opens==0&&!before.upload.bodySent,"opened after cancellation");
        Exchange packing=new Exchange();
        packing.reject((out,cancelled)->{
            out.write(payload,0,4096);
            packing.upload.cancel();
            check(cancelled.getAsBoolean(),"cancellation not visible to source");
        });
        check(packing.opens==0,"opened after interrupted compression");
        Exchange sending=new Exchange();
        sending.firstWrite=sending.upload::cancel;
        sending.reject(body);
        check(sending.sent>0&&sending.sent<sending.fixedLength(),"upload not interrupted");
        Exchange waiting=new Exchange();waiting.cancelAtEof=true;waiting.reject(body);
        Exchange revoked=new Exchange();
        revoked.firstWrite=()->revoked.revoked=true;
        revoked.reject(body);
        check(revoked.sent>0&&revoked.sent<revoked.fixedLength(),"upload continued after revocation");
    }
    private static void streaming()throws Exception{
        // A 48 MiB incompressible source and its gzip both exceed this JVM's
        // 32 MiB heap. Discard streamed bytes instead of buffering the test copy.
        Exchange large=new Exchange();
        large.sink=OutputStream.nullOutputStream();
        check(large.upload.send((out,cancelled)->{
            for(int i=0;i<192;i++)out.write(payload);
            clean();
        },large::progress),"streaming upload failed");
        check(large.sent>32L*1024*1024&&large.sent==large.fixedLength()&&large.percent==100,"large body truncated");
        clean();
        // Compressed transfer, decimal megabytes. Reject before opening
        // HTTPS even if the uncompressed size would satisfy the text cap.
        check(ReportUpload.WIRE_BYTES==100_000_000,"wrong wire limit");
        Exchange exceedsWire=new Exchange();
        exceedsWire.reject((out,cancelled)->{
            for(int i=0;i<390;i++)out.write(payload);
        });
        check(exceedsWire.upload.tooLarge&&exceedsWire.opens==0,"oversize wire body posted");
        // A full UTC journal can grow on export. Check the separate UTF-8
        // limit to the byte, with a gzip small enough to stay under the wire cap.
        ReportUpload.Body exactText=(out,cancelled)->{
            byte[] chunk=new byte[64*1024];
            for(int left=116_000_000;left>0;left-=chunk.length)
                out.write(chunk,0,Math.min(left,chunk.length));
        };
        Exchange exact=new Exchange();
        check(exact.upload.send(exactText,exact::progress),"exact text limit rejected");
        check(exact.sent==exact.fixedLength()&&exact.sent<ReportUpload.WIRE_BYTES,"unexpected gzip size");
        clean();
        Exchange oversized=new Exchange();
        oversized.reject((out,cancelled)->{
            exactText.writeTo(out,cancelled);
            out.write(0);
        });
        check(oversized.upload.tooLarge&&oversized.opens==0,"oversized report submitted");
    }
    public static void main(String[] args)throws Exception{
        cache=Files.createTempDirectory("report-cache-").toFile();
        new Random(927).nextBytes(payload);
        hosts();new Exchange().success(ID);new Exchange().success(ID+"\n");
        failures();streaming();cancellations();
        Files.delete(cache.toPath());
        System.out.println("PASS report upload: hosts, fixed-length gzip, headers, receipts, failures, cancellation and cleanup");
    }
}
