package app.local.yandexmusicbld;

import android.graphics.*;
import java.io.*;
import java.lang.ref.WeakReference;
import java.util.concurrent.ExecutorService;
import static app.local.yandexmusicbld.Core.app;

/** Native title sprites and the separate news cover are loaded off the UI
 * thread. No job owns an Activity. A trim invalidates even in-flight work. */
final class ReleaseImages {
    interface Target {void images(ReleaseImages value);}
    static final ReleaseImages UNAVAILABLE=new ReleaseImages(null,null,null,0);
    private static final ExecutorService worker=Workers.pool("release-art",1);
    private static volatile ReleaseImages art,news;
    private static volatile int epoch;
    final Bitmap wave,logo;
    final Bitmap[] digits;
    private final long mask;

    private ReleaseImages(Bitmap background,Bitmap mark,Bitmap[] tiles,long bits){
        wave=background;logo=mark;digits=tiles;mask=bits;
    }
    static synchronized void trim(){epoch++;news=art=null;}
    private static synchronized void remember(ReleaseImages value,int generation){
        if(epoch!=generation)return;
        if(value.mask==0)news=value;else art=value;
    }
    static void requestNews(Target view){request(view,0);}
    static Bitmap cachedSilk(){
        ReleaseImages ready=art;
        return ready==null?null:ready.wave;
    }
    private static final Target WARM=ignored->{};
    static void warm(){
        String target=Updates.ready()?Updates.verifiedVersion:Updates.next==null?Updates.version:Updates.next.version;
        long bits=ReleaseDigits.bits(Updates.titleTiles(ReleaseDigits.titleNumber(target),true));
        if(bits!=0)request(WARM,bits);
    }
    static ReleaseImages cached(long bits){
        ReleaseImages ready=bits==0?news:art;
        return ready!=null&&(ready.mask&bits)==bits?ready:null;
    }
    static void request(Target view,long bits){
        ReleaseImages ready=cached(bits);
        if(ready!=null){view.images(ready);return;}
        int generation=epoch;
        boolean warming=view==WARM;
        WeakReference<Target> owner=new WeakReference<>(view);
        worker.execute(()->{
            if(owner.get()==null||(warming&&epoch!=generation))return;
            ReleaseImages previous=bits==0?news:art;
            try{
                ReleaseImages result=previous!=null&&(previous.mask&bits)==bits?previous:
                    bits==0?newsCover():chrome(previous,bits);
                remember(result,generation);
                if(!warming)Net.ui.post(()->{Target target=owner.get();if(target!=null)target.images(result);});
            }catch(IOException|RuntimeException|OutOfMemoryError unavailable){
                Journal.event("update_art_fallback",1);
                if(!warming&&bits!=0)Net.ui.post(()->{
                    Target target=owner.get();
                    if(target!=null)target.images(UNAVAILABLE);
                });
            }
        });
    }
    private static ReleaseImages newsCover()throws IOException{
        return new ReleaseImages(background("update-wave.png"),null,null,0);
    }
    private static Bitmap background(String name)throws IOException{
        // The fixed filaments are pre-rendered. Only the light sweep moves.
        try(InputStream stream=app.getAssets().open(name)){
            Bitmap cover=BitmapFactory.decodeStream(stream);
            if(cover==null)throw new IOException();
            cover.prepareToDraw();
            return cover;
        }
    }

    // Each mobile glyph has a 384 px high transparent canvas. Decode one
    // copy of each actual (digit, material) pair, not every palette and
    // numeral. The cap bounds retained images across unrelated checks.
    private static ReleaseImages chrome(ReleaseImages previous,long bits)throws IOException{
        long retained=previous==null?0:previous.mask;
        if(Long.bitCount(bits|retained)>16)retained&=bits;
        Bitmap[] tiles=new Bitmap[ReleaseDigits.DOT+1];
        long mask=bits|retained;
        for(long rest=mask;rest!=0;rest&=rest-1){
            int d=Long.numberOfTrailingZeros(rest);
            Bitmap found=previous==null?null:previous.digits[d];
            tiles[d]=found!=null?found:load(ReleaseDigits.path(d));
        }
        Bitmap mark=previous==null?load("update/yellow/alpha-star.webp"):previous.logo;
        return new ReleaseImages(previous==null?background("update-silk.png"):previous.wave,mark,tiles,mask);
    }
    private static Bitmap load(String path)throws IOException{
        try(InputStream input=app.getAssets().open(path)){
            Bitmap image=BitmapFactory.decodeStream(input);
            if(image==null||image.getHeight()!=384)throw new IOException();
            image.setHasMipMap(true);
            image.prepareToDraw();
            return image;
        }
    }
}
