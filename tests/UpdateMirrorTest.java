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
    private static void watch(UpdateMirror good,String other)throws Exception{
        String zero=UpdateMirror.UNKNOWN;
        String raw="{\"enabled\":true,\"items\":[{\"id\":\"fresh\",\"title\":\"Привет\"}]}\n";
        String known=UpdateMirror.revision(raw);
        check(zero.equals("0".repeat(64))&&known.matches("[a-f0-9]{64}"));
        check(!known.equals(UpdateMirror.revision(raw.trim())));
        HttpsURLConnection cn=good.open("watch/"+known);
        try{
            check(cn.getRequestMethod().equals("GET")&&cn.getReadTimeout()==32000&&cn.getConnectTimeout()==3500);
            check(!cn.getInstanceFollowRedirects()&&!cn.getUseCaches()&&cn.getRequestProperty("Accept-Encoding").equals("identity"));
        }finally{cn.disconnect();}
        UpdateMirror.Parser<Integer> parser=text->{UpdateMirror.document(text,'{');return text.length();};
        UpdateMirror.Feed<Integer> snapshot=new UpdateMirror.Watch().read(good,zero,parser);
        check(snapshot.raw.equals(raw)&&snapshot.value==raw.length());
        check(new UpdateMirror.Watch().read(good,known,s->{throw new AssertionError();})==null);
        for(String bad:new String[]{"partial","badutf","badjson","redirect","html","oversize","lost","encoded","wrong204","forbidden"}){
            try{
                new UpdateMirror.Watch().read(make(bad.equals("forbidden")?other:pair,bad),zero,parser);
                throw new AssertionError(bad);
            }catch(IOException expected){}
        }
        for(String bad:new String[]{"missing","limited","busy"}){
            try{
                new UpdateMirror.Watch().read(make(pair,bad),zero,parser);
                throw new AssertionError(bad);
            }catch(UpdateMirror.WatchFailure failure){
                check(failure.code==(bad.equals("missing")?404:bad.equals("limited")?429:503));
                UpdateMirror.WatchDelay retry=new UpdateMirror.WatchDelay();
                retry.failure(500,failure);retry.networkChanged();
                check(retry.remaining(1000)==(failure.code==404?1199500:36500));
            }
        }
        UpdateMirror.WatchDelay retry=new UpdateMirror.WatchDelay();
        retry.failure(1,new IOException());check(retry.remaining(1)==5000);
        retry.failure(5001,new IOException());check(retry.remaining(5001)==10000);
        for(int i=0;i<20;i++)retry.failure(9000,new IOException());
        check(retry.remaining(9000)==180000);
        retry.networkChanged();check(retry.remaining(9000)==0);
        retry.success(9000,9002,false);check(retry.remaining(9002)==21998);
        retry.success(10000,32000,false);check(retry.remaining(32000)==200);
        retry.success(40000,40001,true);check(retry.remaining(40001)==750);
        retry.failure(41000,new IOException());check(retry.remaining(41000)==5000);
        UpdateMirror.Watch wait=new UpdateMirror.Watch();
        wait.cancel(Runnable::run);
        try{wait.read(make(pair,"forbidden"),zero,parser);throw new AssertionError();}
        catch(InterruptedIOException expected){}

        // Leave the response body outstanding. A manual fetch must complete
        // independently. Cancelling the wait invalidates even a late 200.
        Path pending=Path.of("waiting");
        java.util.concurrent.ExecutorService jobs=java.util.concurrent.Executors.newFixedThreadPool(2);
        UpdateMirror.Watch active=new UpdateMirror.Watch();
        try{
            java.util.concurrent.Future<Boolean> done=jobs.submit(()->{
                try{active.read(make(pair,"waiting"),zero,parser);return false;}
                catch(IOException expected){return true;}
            });
            for(int i=0;i<300&&!Files.exists(pending);i++)Thread.sleep(10);
            check(Files.exists(pending)&&!done.isDone());
            check(read(good,false,true).equals("mirror"));
            active.cancel(jobs);
            Files.write(Path.of("release"),new byte[]{1});
            check(done.get(4,java.util.concurrent.TimeUnit.SECONDS));
        }finally{jobs.shutdownNow();}
        System.out.println("PASS canonical watch 200/204, strict MIME/size/pin, 404/429/503 cooldown, cancellation and parallel manual fetch");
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
        check(UpdateMirror.prefer(good,()->false,s->s==null?23:22,x->true,(a,b)->a>=b)==23);
        check(UpdateMirror.prefer(good,()->false,s->s==null?22:23,x->true,(a,b)->a>=b)==23);
        check(UpdateMirror.prefer(good,()->false,s->s==null?"git":"vps",x->true,(a,b)->true).equals("vps"));
        watch(good,other);
        check(read(good,false,true).equals("mirror"));
        check(read(good,true,true).equals("github"));
        check(read(good,true,false).equals("mirror"));
        for(String bad:new String[]{"partial","redirect","badjson","badutf","large","missing"})
            check(read(make(pair,bad),false,true).equals("github"));
        UpdateMirror.Feed<String> news=UpdateMirror.feed(good.open(UpdateMirror.NEWS),1024,()->false,s->s);
        check(news.raw.equals("{\"enabled\":false}")&&!news.stale(news.modified+86400000L));
        check(news.stale(news.modified+86400001L)&&news.stale(news.modified-1));
        for(String path:new String[]{"../diagnostics","files/../a.apk",APK+"?x","files/v1/script.exe","releases.json#x",
            "watch/","watch/0","watch/"+"a".repeat(63),"watch/"+"a".repeat(65),"watch/"+"A".repeat(64),
            "watch/"+UpdateMirror.UNKNOWN+"?token=0","watch/../"+UpdateMirror.UNKNOWN}){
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
