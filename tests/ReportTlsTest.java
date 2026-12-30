package app.local.yandexmusicbld;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.KeyStore;
import java.security.cert.CertificateFactory;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.*;

/** Run only via report_tls.py. A self-contained, authenticated loopback TLS
 * endpoint receives synthetic rows from the production log writer. */
final class ReportTlsTest {
    public static void main(String[] args)throws Exception{
        Path root=Paths.get(args[0]);
        int port=Integer.parseInt(args[1]);
        KeyStore trust=KeyStore.getInstance(KeyStore.getDefaultType());
        trust.load(null,null);
        try(InputStream pem=Files.newInputStream(root.resolve("cert.pem"))){
            trust.setCertificateEntry("loopback",CertificateFactory.getInstance("X.509").generateCertificate(pem));
        }
        TrustManagerFactory factory=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        factory.init(trust);
        SSLContext ssl=SSLContext.getInstance("TLS");
        ssl.init(null,factory.getTrustManagers(),null);
        AtomicInteger connections=new AtomicInteger();
        ReportUpload upload=new ReportUpload("diagnostics.invalid","0.1.1cbt10p1",root.toFile(),target->{
            if(!target.toExternalForm().equals("https://diagnostics.invalid/v1/diagnostics")||
                connections.incrementAndGet()!=1)throw new AssertionError("unexpected destination");
            HttpsURLConnection http=(HttpsURLConnection)new URL("https","127.0.0.1",port,
                target.getPath()).openConnection(Proxy.NO_PROXY);
            http.setSSLSocketFactory(ssl.getSocketFactory());
            return http;
        });
        LogStore logs=new LogStore(root.toFile());
        for(int i=1;i<=1800;i++){
            long stamp=1700000000000L+i;
            logs.append(stamp+" play_move_ms next "+i+" flow="+i+" msk="+LogEvent.time(stamp)+"\n");
        }
        logs.append("1700000099999 invalid token=NEVER_EXPORT_ME\n");
        long before=logs.size();
        try(LogStore.Snapshot view=logs.snapshot();OutputStream txt=Files.newOutputStream(root.resolve("local.txt"))){
            view.writeReport(txt,()->false);
        }
        try(LogStore.Snapshot view=logs.snapshot()){
            if(!upload.send(view::writeReport,p->{}))throw new AssertionError("receiver status "+upload.status);
        }
        if(logs.size()!=before||connections.get()!=1)throw new AssertionError("modified history or retried");
        Files.writeString(root.resolve("receipt"),upload.receipt);
    }
}
