package app.local.yandexmusicbld;

import java.io.IOException;
import java.net.Proxy;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.*;

/** Only the injected transport maps the public address to loopback. Nothing
 * changes HttpsURLConnection's hostname verifier or the system trust store. */
final class ReportPairTest {
    private static final String IP="93.184.216.34",PREFIX="BLD1:"+IP+":";
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static String code(Path root,String name)throws IOException{
        return PREFIX+Base64.getEncoder().encodeToString(Files.readAllBytes(root.resolve(name+".der")));
    }
    private static void send(Path root,String pair,int port,boolean expected)throws Exception{
        ReportUpload.Endpoint target=ReportUpload.Endpoint.parse("",pair);
        check(target!=null&&target.recipient().equals(pair.split(":")[1]+":8443"),"wrong confirmation address");
        AtomicInteger opens=new AtomicInteger();
        ReportUpload job=new ReportUpload(target,"0.1.1",root.toFile(),url->{
            check(port>0&&opens.incrementAndGet()==1,"unexpected connection");
            check(url.toExternalForm().equals("https://"+IP+":8443/v1/diagnostics"),"destination");
            return (HttpsURLConnection)new URL("https","127.0.0.1",port,url.getPath())
                .openConnection(Proxy.NO_PROXY);
        },()->false);
        boolean sent;
        try{
            sent=job.send((out,cancelled)->{
                check(port>0,"invalid certificate touched report");
                Files.copy(root.resolve("local.txt"),out);
            },progress->{});
        }catch(SSLException rejected){
            if(expected||port==0)throw rejected;
            sent=false;
        }
        check(sent==expected&&opens.get()==(port==0?0:1),"unexpected transport result");
        if(port==0)check(job.certificateError,"certificate validation skipped");
        if(expected)check(job.status==201&&job.receipt.matches("[0-9a-f]{16}"),"invalid receipt");
        else check(job.status==0&&job.receipt.isEmpty(),"untrusted HTTP response");
    }
    public static void main(String[] args)throws Exception{
        Path root=Path.of(args[0]);
        int port=Integer.parseInt(args[1]);
        SSLSocketFactory before=HttpsURLConnection.getDefaultSSLSocketFactory();
        HostnameVerifier verifier=HttpsURLConnection.getDefaultHostnameVerifier();
        String pair=code(root,"pair"),der=pair.substring(PREFIX.length());
        for(String ip:new String[]{"0.1.2.3","10.0.0.1","100.64.0.1","127.0.0.1","169.254.1.2",
                "172.16.0.1","172.31.255.255","192.0.0.9","192.0.2.1","192.88.99.1","192.168.1.1",
                "198.18.1.1","198.51.100.1","203.0.113.1","224.0.0.1","255.255.255.255",
                "093.184.216.34","256.1.1.1","1.2.3","[::1]","example.org",IP+":8443",IP+"/x",IP+" "})
            check(ReportUpload.Endpoint.parse("","BLD1:"+ip+":"+der)==null,"invalid IP accepted");
        for(String bad:new String[]{"",IP,pair+"\n","BLD2:"+IP+":"+der,PREFIX+"x",PREFIX+der+"!"})
            check(ReportUpload.Endpoint.parse("",bad)==null,"invalid pairing accepted");
        check(ReportUpload.Endpoint.parse("diagnostics.invalid",pair)==null,"ambiguous destination");
        check(ReportUpload.Endpoint.parse(IP,"")==null,"IP without pairing");
        for(String name:new String[]{"expired","dns","other-curve","trailing","not-self-signed"})
            send(root,code(root,name),0,false);
        send(root,pair.replace(IP,"93.184.216.35"),0,false);
        send(root,pair,Integer.parseInt(args[2]),false); // same key, different DER
        send(root,code(root,"public-only"),Integer.parseInt(args[3]),false); // missing loopback SAN
        send(root,pair,port,true);
        check(before==HttpsURLConnection.getDefaultSSLSocketFactory()&&
            verifier==HttpsURLConnection.getDefaultHostnameVerifier(),"changed global TLS settings");
    }
}
