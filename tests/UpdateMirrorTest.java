package app.local.yandexmusicbld;

import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.concurrent.atomic.*;
import javax.net.ssl.*;

final class UpdateMirrorTest {
    static final String APK="files/v0.1.4-build19/YandexMusicBLD-0.1.4-arm64-v8a.apk";
    static final String PATCH="files/v0.1.4-build19/YandexMusicBLD-18-to-19.ympatch";
    static final String IP="93.184.216.34";
    static String pair;
    static int port;
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    static UpdateMirror make(String code,String fixture){
        return UpdateMirror.paired("",code,url->{
            check(url.getHost().equals(IP)&&url.getPort()==8443&&url.getProtocol().equals("https"));
            check(url.getQuery()==null&&url.getUserInfo()==null&&url.getPath().startsWith("/v1/updates/"));
            URL local=new URL("https","127.0.0.1",port,"/"+fixture+url.getPath());
            return (HttpsURLConnection)local.openConnection(Proxy.NO_PROXY);
        });
    }
    static String read(UpdateMirror mirror,boolean probe,boolean github)throws Exception{
        return UpdateMirror.prefer(mirror,()->false,site->{
            if(site==null){
                if(!github)throw new IOException();
                return "github";
            }
            return UpdateMirror.feed(site.open(UpdateMirror.RELEASES),128,()->false,s->{
                if(!s.equals("[1]"))throw new IOException();
                return "mirror";
            }).value;
        },unused->probe);
    }
    public static void main(String[] args)throws Exception{
        Path dir=Path.of(args[0]);port=Integer.parseInt(args[1]);
        pair="BLD1:"+IP+":"+Base64.getEncoder().encodeToString(Files.readAllBytes(dir.resolve("pair.der")));
        String other="BLD1:"+IP+":"+Base64.getEncoder().encodeToString(Files.readAllBytes(dir.resolve("other.der")));
        SSLSocketFactory before=HttpsURLConnection.getDefaultSSLSocketFactory();
        HostnameVerifier verifier=HttpsURLConnection.getDefaultHostnameVerifier();
        check(UpdateMirror.paired("reports.invalid","",url->{throw new AssertionError();})==null);
        check(UpdateMirror.paired("reports.invalid",pair,url->{throw new AssertionError();})==null);
        check(read(make("","ok"),false,true).equals("github"));
        check(read(make("broken","ok"),false,true).equals("github"));
        check(read(make(other,"forbidden"),false,true).equals("github"));
        UpdateMirror good=make(pair,"ok");
        check(read(good,false,true).equals("mirror"));
        check(read(good,true,true).equals("github"));
        check(read(good,true,false).equals("mirror"));
        for(String bad:new String[]{"partial","redirect","badjson","badutf","large","missing"})
            check(read(make(pair,bad),false,true).equals("github"));
        UpdateMirror.Feed<String> news=UpdateMirror.feed(good.open(UpdateMirror.NEWS),1024,()->false,s->s);
        check(news.raw.equals("{\"enabled\":false}")&&!news.stale(news.modified+86400000L));
        check(news.stale(news.modified+86400001L)&&news.stale(news.modified-1));
        for(String path:new String[]{"../diagnostics","files/../a.apk",APK+"?x","files/v1/script.exe","releases.json#x"}){
            try{good.open(path);throw new AssertionError();}catch(IOException expected){}
        }
        byte[] body=Files.readAllBytes(dir.resolve("sample"));
        String sha=UpdateMirror.hex(MessageDigest.getInstance("SHA-256").digest(body));
        File file=dir.resolve("download").toFile();
        for(String path:new String[]{APK,PATCH}){
            AtomicInteger bytes=new AtomicInteger();
            UpdateMirror.file(good.open(path),file,body.length,sha,()->{},bytes::set);
            check(bytes.get()==body.length&&java.util.Arrays.equals(body,Files.readAllBytes(file.toPath())));
        }
        for(String bad:new String[]{"badsha","partial","missing","extra"}){
            boolean fallback=UpdateMirror.prefer(make(pair,bad),()->false,mirror->{
                if(mirror==null)return true;
                UpdateMirror.file(mirror.open(APK),file,body.length,sha,()->{},x->{});
                return false;
            },unused->false);
            check(fallback);
        }
        AtomicBoolean stopped=new AtomicBoolean();
        try{
            UpdateMirror.prefer(good,stopped::get,mirror->{
                check(mirror!=null);
                UpdateMirror.file(mirror.open(APK),file,body.length,sha,()->{
                    if(stopped.get())throw new InterruptedIOException();
                },x->stopped.set(true));
                return true;
            },unused->false);
            throw new AssertionError();
        }catch(InterruptedIOException expected){check(stopped.get());}
        check(before==HttpsURLConnection.getDefaultSSLSocketFactory()&&verifier==HttpsURLConnection.getDefaultHostnameVerifier());
        System.out.println("PASS paired GET, pin, freshness, redirects, fallback, cancellation, bounded APK/patch size + SHA-256");
    }
}
