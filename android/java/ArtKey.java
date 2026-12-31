package app.local.yandexmusicbld;

import android.util.LruCache;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.regex.Pattern;
import static app.local.yandexmusicbld.Core.Track;

/** One object for each actual URL, irrespective of how many tracks, search
 * cards or notifications use it. A family is for a preview only: a 200 px
 * thumbnail must never satisfy a request for the full illustration. */
final class ArtKey {
    private static final Pattern RENDITION=Pattern.compile("/(?:%%|orig|[0-9]{2,4}x[0-9]{2,4})$");
    private static final LruCache<String,String> names=new LruCache<>(512);
    private static final char[] HEX="0123456789abcdef".toCharArray();
    private ArtKey(){}
    static String family(String url){
        int scheme=url.startsWith("https://")?8:url.startsWith("//")?2:0;
        int slash=url.lastIndexOf('/');
        int end=slash>=scheme&&RENDITION.matcher(url).region(slash,url.length()).matches()?slash:url.length();
        return url.substring(scheme,end);
    }
    static String disk(String url){
        String cached=names.get(url);
        if(cached!=null)return cached;
        try{
            byte[] digest=MessageDigest.getInstance("SHA-256").digest(url.getBytes(StandardCharsets.UTF_8));
            char[] hex=new char[24];
            for(int i=0;i<12;i++){
                hex[i*2]=HEX[(digest[i]>>4)&15];hex[i*2+1]=HEX[digest[i]&15];
            }
            String key="art-"+new String(hex);
            names.put(url,key);
            return key;
        }catch(NoSuchAlgorithmException missing){throw new AssertionError(missing);}
    }
    static String source(Track t){
        if(t.local())return "local:"+t.id+"#"+t.localBytes;
        if(t.cover.isEmpty())return "empty:"+t.id;
        return disk(t.cover);
    }
    static void trim(){names.evictAll();}
}
