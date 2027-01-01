package app.local.yandexmusicbld;

import java.io.File;
import java.nio.file.Files;
import java.util.concurrent.*;
import static app.local.yandexmusicbld.StreamPipelineTest.*;

/** Regression for an MP3 returned after a lossless request. */
final class StreamQualityTest {
    public static void main(String[] args)throws Exception{
        java.lang.reflect.Field field=StreamCache.class.getDeclaredField("cleanup");
        field.setAccessible(true);
        cleanup=(ExecutorService)field.get(null);
        try{
            Net.user="47";
            Core.put("quality","lossless");
            Net.track[0]=(byte)0xff;Net.track[1]=(byte)0xfb;Net.track[2]=(byte)0x90;Net.track[3]=0x64;
            Net.Stream lower=new Net.Stream();
            lower.label="MP3 · 128 кбит/с";lower.tier="high";
            File high=StreamCache.file(song,"high"),lossless=StreamCache.file(song,"lossless");
            try(StreamCache stream=StreamCache.playback(song,lower,"lossless")){readAll(stream);}
            barrier();
            check(!lossless.exists()&&high.isFile()&&StreamCache.find(song)==null);
            check(high.equals(StreamCache.fallback(song,"lossless",lower)));
            Exception dns=new java.net.UnknownHostException();
            check(high.equals(StreamCache.networkCopy(song,"47",dns)));
            check(high.equals(StreamCache.networkCopy(song,"47",new java.net.SocketTimeoutException())));
            check(high.equals(StreamCache.networkCopy(song,"47",new java.net.ConnectException())));
            check(StreamCache.networkCopy(song,"48",dns)==null);
            check(StreamCache.networkCopy(song,"47",new Net.Status(403))==null);
            check(StreamCache.networkCopy(song,"47",new Net.Status(451))==null);
            check(StreamCache.networkCopy(song,"47",new javax.net.ssl.SSLException("test"))==null);
            check(StreamCache.networkCopy(song,"47",new java.io.InterruptedIOException())==null);
            Core.cache=false;check(StreamCache.networkCopy(song,"47",dns)==null);Core.cache=true;
            check(high.setLastModified(1)&&StreamCache.networkCopy(song,"47",dns)==null);
            check(high.setLastModified(System.currentTimeMillis()));
            Net.Stream different=new Net.Stream();
            different.label="MP3 · 320 кбит/с";different.tier="high";
            check(StreamCache.fallback(song,"lossless",different)==null);
            Core.offline=true;
            check(high.equals(StreamCache.find(song)));
            Core.offline=false;
            Files.move(high.toPath(),lossless.toPath());
            Core.put("cached."+Net.user+"."+song.id+"-lossless",lower.label);
            check(StreamCache.find(song)==null);
            check(lossless.equals(StreamCache.fallback(song,"lossless",lower)));
            Net.Stream available=new Net.Stream();available.tier="lossless";
            check(StreamCache.fallback(song,"lossless",available)==null);
            check(lossless.delete());
            // A bad label alone cannot put MP3 bytes under the lossless key.
            try(StreamCache stream=StreamCache.playback(song,available,"lossless")){readAll(stream);}
            barrier();
            check(!lossless.exists()&&!high.exists());
            System.out.println("PASS: MP3 fallback stored separately, old entries retested online and valid offline");
        }finally{
            cleanup.shutdown();check(cleanup.awaitTermination(5,TimeUnit.SECONDS));
        }
    }
}
