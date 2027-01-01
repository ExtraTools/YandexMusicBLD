package app.local.yandexmusicbld;

import java.io.*;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;
import javax.net.ssl.*;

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
    /** The same immutable destination is shown in the prompt and used by
     * the worker. A malformed pairing never falls back to system trust. */
    static final class Endpoint {
        private static final int PORT=8443;
        private final String host;
        private final byte[] der;
        private Endpoint(String host,byte[] der){this.host=host;this.der=der;}
        String recipient(){return der==null?host:host+":"+PORT;}
        private URL url()throws IOException{
            return new URL("https",host,der==null?-1:PORT,"/v1/diagnostics");
        }
        static Endpoint parse(String host,String pair){
            if(host==null||pair==null)return null;
            if(pair.isEmpty())return validHost(host)?new Endpoint(host,null):null;
            if(!host.isEmpty()||pair.length()>8192||!pair.startsWith("BLD1:"))return null;
            int cut=pair.indexOf(':',5);
            if(cut<12||cut>20||cut==pair.length()-1)return null;
            String ip=pair.substring(5,cut),encoded=pair.substring(cut+1);
            if(!publicIPv4(ip))return null;
            try{
                byte[] der=Base64.getDecoder().decode(encoded);
                if(der.length<128||!Base64.getEncoder().encodeToString(der).equals(encoded))return null;
                return new Endpoint(ip,der);
            }catch(IllegalArgumentException invalid){return null;}
        }
        private static boolean publicIPv4(String ip){
            String[] parts=ip.split("\\.",-1);
            if(parts.length!=4)return false;
            int[] n=new int[4];
            for(int i=0;i<4;i++){
                String s=parts[i];
                if(s.isEmpty()||s.length()>3||s.length()>1&&s.charAt(0)=='0')return false;
                for(int j=0;j<s.length();j++){
                    char c=s.charAt(j);
                    if(c<'0'||c>'9')return false;
                    n[i]=n[i]*10+c-'0';
                }
                if(n[i]>255)return false;
            }
            int a=n[0],b=n[1],c=n[2];
            return a>0&&a<224&&a!=10&&a!=127&&
                !(a==100&&b>=64&&b<=127||a==169&&b==254||a==172&&b>=16&&b<=31||
                  a==192&&(b==168||b==0&&(c==0||c==2)||b==88&&c==99)||
                  a==198&&(b==18||b==19||b==51&&c==100)||a==203&&b==0&&c==113);
        }
        private X509Certificate certificate()throws GeneralSecurityException{
            ByteArrayInputStream in=new ByteArrayInputStream(der);
            X509Certificate cert=(X509Certificate)CertificateFactory.getInstance("X.509").generateCertificate(in);
            if(in.available()!=0||!Arrays.equals(der,cert.getEncoded())||
                    !cert.getIssuerX500Principal().equals(cert.getSubjectX500Principal())||
                    !(cert.getPublicKey() instanceof ECPublicKey))throw new CertificateException();
            cert.checkValidity();
            AlgorithmParameters parameters=AlgorithmParameters.getInstance("EC");
            parameters.init(new ECGenParameterSpec("secp256r1"));
            ECParameterSpec p=parameters.getParameterSpec(ECParameterSpec.class);
            ECParameterSpec actual=((ECPublicKey)cert.getPublicKey()).getParams();
            if(actual==null||!actual.getCurve().equals(p.getCurve())||!actual.getOrder().equals(p.getOrder())||
                    !actual.getGenerator().equals(p.getGenerator())||actual.getCofactor()!=p.getCofactor())
                throw new CertificateException();
            cert.verify(cert.getPublicKey());
            Collection<List<?>> names=cert.getSubjectAlternativeNames();
            if(names!=null)for(List<?> name:names)
                if(name.size()==2&&Integer.valueOf(7).equals(name.get(0))&&host.equals(name.get(1)))return cert;
            throw new CertificateException();
        }
        // A DNS-only diagnostics configuration never opts in to the update mirror.
        // Validate the same pinned certificate before opening any GET connection.
        HttpsURLConnection publicUpdate(String path,Opener opener)throws Exception{
            if(der==null||!(path.equals("releases.json")||path.equals("announcement-v2.json")||
                path.matches("watch/[0-9a-f]{64}")||
                path.matches("files/v[0-9][a-zA-Z0-9.]{0,22}-build[0-9]{1,9}/YandexMusicBLD-(?:[0-9][a-zA-Z0-9.]{0,22}-arm64-v8a[.]apk|[0-9]{1,9}-to-[0-9]{1,9}[.]ympatch)")))
                throw new IOException("Unsupported mirror file");
            SSLSocketFactory pin=pinnedSockets();
            HttpsURLConnection cn=opener.open(new URL("https",host,PORT,"/v1/updates/"+path));
            try{
                cn.setSSLSocketFactory(pin);
                cn.setInstanceFollowRedirects(false);
                cn.setUseCaches(false);
                cn.setRequestMethod("GET");
                cn.setConnectTimeout(3500);
                cn.setReadTimeout(path.startsWith("watch/")?32000:path.startsWith("files/")?12000:5000);
                cn.setRequestProperty("Accept-Encoding","identity");
                return cn;
            }catch(Exception e){cn.disconnect();throw e;}
        }
        private SSLSocketFactory pinnedSockets()throws GeneralSecurityException,IOException{
            X509Certificate cert=certificate();
            KeyStore store=KeyStore.getInstance(KeyStore.getDefaultType());
            store.load(null,null);
            store.setCertificateEntry("receiver",cert);
            TrustManagerFactory factory=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            factory.init(store);
            for(TrustManager manager:factory.getTrustManagers())if(manager instanceof X509TrustManager){
                X509TrustManager trust=(X509TrustManager)manager;
                // A trust anchor alone can also authorize a different leaf.
                // Check the exact certificate and its dates in the handshake,
                // before HttpsURLConnection writes any part of the POST.
                X509TrustManager pin=new X509TrustManager(){
                    public X509Certificate[] getAcceptedIssuers(){return trust.getAcceptedIssuers();}
                    public void checkClientTrusted(X509Certificate[] chain,String type)throws CertificateException{
                        throw new CertificateException();
                    }
                    public void checkServerTrusted(X509Certificate[] chain,String type)throws CertificateException{
                        if(chain==null||chain.length==0||!Arrays.equals(der,chain[0].getEncoded()))
                            throw new CertificateException();
                        chain[0].checkValidity();
                        trust.checkServerTrusted(chain,type);
                    }
                };
                SSLContext context=SSLContext.getInstance("TLS");
                context.init(null,new TrustManager[]{pin},null);
                return context.getSocketFactory();
            }
            throw new CertificateException();
        }
    }
    // The compressed body has a separate, exact network limit.
    static final int WIRE_BYTES=100_000_000;
    // Legacy UTC rows grow by up to 9 bytes per 60 or more when converted
    // to Moscow time. Allow that expansion plus the header, crash and summary.
    private static final int TEXT_BYTES=116_000_000;
    private static final int BUFFER=32*1024;
    private final Endpoint endpoint;
    private final String version;
    private final File cache;
    private final Opener opener;
    private final BooleanSupplier invalid;
    private final AtomicBoolean started=new AtomicBoolean();
    private volatile boolean cancelled;
    private volatile long lastProgress;
    private volatile ScheduledExecutorService timer;
    private volatile HttpsURLConnection connection;
    volatile String receipt="";
    volatile int status,wireBytes;
    volatile boolean timedOut,tooLarge,prepared,certificateError,bodySent;

    ReportUpload(String host,String version,File cache,Opener opener){
        this(host,version,cache,opener,()->false);
    }
    ReportUpload(String host,String version,File cache,Opener opener,BooleanSupplier invalid){
        this(Endpoint.parse(host,""),version,cache,opener,invalid);
    }
    ReportUpload(Endpoint endpoint,String version,File cache,Opener opener,BooleanSupplier invalid){
        this.endpoint=endpoint;this.version=version;this.cache=cache;this.opener=opener;this.invalid=invalid;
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
        if(!started.compareAndSet(false,true)||stopped()||endpoint==null||cache==null||!cache.isDirectory()||version==null||
                version.length()>40||!version.matches("[0-9]{1,4}(?:[.][0-9]{1,4}){2}(?:cbt[1-9][0-9]?(?:p[1-9][0-9]?)?|[Ff][Ii][Xx](?:[1-9][0-9]{0,2})?|(?:[.][0-9]{1,4})?(?:[A-Za-z](?:[1-9][0-9]{0,2})?)?)"))return false;
        SSLSocketFactory sockets=null;
        if(endpoint.der!=null){
            try{sockets=endpoint.pinnedSockets();}
            catch(GeneralSecurityException|IOException invalid){certificateError=true;return false;}
            check();
        }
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
            wireBytes=(int)spool.length();
            prepared=true;
            spool.seek(0);
            try{return post(spool,wireBytes,progress,sockets);}
            catch(SSLHandshakeException|SSLPeerUnverifiedException rejected){certificateError=true;return false;}
        }finally{
            if(temp.exists())temp.delete();
        }
    }
    private boolean post(RandomAccessFile spool,int length,IntConsumer progress,SSLSocketFactory sockets)throws IOException{
        HttpsURLConnection http=opener.open(endpoint.url());
        // HttpsURLConnection lacks a write timeout. Abort a stuck socket if
        // neither the upload nor the acknowledgement makes progress.
        ScheduledExecutorService watch=Executors.newSingleThreadScheduledExecutor(r->{
            Thread t=new Thread(r,"bld-report-timeout");t.setDaemon(true);return t;
        });
        connection=http;timer=watch;
        try{
            check();
            if(endpoint.der!=null)http.setSSLSocketFactory(sockets);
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
                    if(sent==length)bodySent=true;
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
