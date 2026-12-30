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
    private static final ExecutorService worker=Workers.pool("release-art",1);
    private static volatile ReleaseImages art,news;
    private static volatile int epoch;
    final Bitmap wave,logo;
    final Bitmap[] digits;
    private final int mask;

    private ReleaseImages(Bitmap background,Bitmap mark,Bitmap[] tiles,int bits){
        wave=background;logo=mark;digits=tiles;mask=bits;
    }
    static synchronized void trim(){epoch++;news=art=null;}
    private static synchronized void remember(ReleaseImages value,int generation){
        if(epoch!=generation)return;
        if(value.mask==0)news=value;else art=value;
    }
    static void request(Target view,boolean fullAtlas){
        request(view,fullAtlas?0x7ff:0);
    }
    static void request(Target view,String version){
        int bits=1<<10; // point
        for(int i=0;i<version.length();i++){
            int d=version.charAt(i)-'0';
            if(d>=0&&d<=9)bits|=1<<d;
            else if(version.charAt(i)!='.'){
                // Keep an unrecognised label readable without indexing
                // outside the atlas or substituting a made-up version.
                view.images(new ReleaseImages(null,null,null,0));return;
            }
        }
        request(view,bits);
    }
    private static void request(Target view,int bits){
        ReleaseImages ready=bits==0?news:art;
        if(ready!=null&&(ready.mask&bits)==bits){view.images(ready);return;}
        int generation=epoch;
        WeakReference<Target> owner=new WeakReference<>(view);
        worker.execute(()->{
            if(owner.get()==null)return;
            ReleaseImages previous=bits==0?news:art;
            try{
                ReleaseImages result=previous!=null&&(previous.mask&bits)==bits?previous:
                    bits==0?newsCover():chrome(previous,bits);
                remember(result,generation);
                Net.ui.post(()->{Target target=owner.get();if(target!=null)target.images(result);});
            }catch(IOException|RuntimeException|OutOfMemoryError unavailable){
                Journal.event("update_art_fallback",1);
                if(bits!=0)Net.ui.post(()->{
                    Target target=owner.get();
                    if(target!=null)target.images(new ReleaseImages(null,null,null,0));
                });
            }
        });
    }
    private static ReleaseImages newsCover()throws IOException{
        try(InputStream stream=app.getAssets().open("update-wave.png")){
            Bitmap cover=BitmapFactory.decodeStream(stream);
            if(cover==null)throw new IOException();
            cover.prepareToDraw();
            return new ReleaseImages(cover,null,null,0);
        }
    }

    // tools/release_studio.py renders a 4x4 atlas. Decode only the symbols
    // displayed by this release. A new version can reuse all shared symbols.
    private static ReleaseImages chrome(ReleaseImages previous,int bits)throws IOException{
        Bitmap[] tiles=previous==null?new Bitmap[11]:previous.digits.clone();
        Bitmap mark=previous==null?null:previous.logo;
        try(InputStream input=app.getAssets().open("update-chrome.webp")){
            BitmapRegionDecoder decoder=BitmapRegionDecoder.newInstance(input,false);
            if(decoder==null)throw new IOException();
            try{
                if(mark==null)mark=crop(decoder,12,8,6,514,305);
                for(int d=0;d<=10;d++){
                    if((bits&(1<<d))==0||tiles[d]!=null)continue;
                    tiles[d]=d==10?crop(decoder,d,95,121,165,191):
                        d==1?crop(decoder,d,56,12,196,300):crop(decoder,d,19,12,241,300);
                }
            }finally{decoder.recycle();}
        }
        return new ReleaseImages(previous==null?ReleaseSilk.render():previous.wave,mark,tiles,
            bits|(previous==null?0:previous.mask));
    }
    private static Bitmap crop(BitmapRegionDecoder decoder,int cell,int l,int t,int r,int b)throws IOException{
        int x=cell%4*260,y=cell/4*312;
        Bitmap image=decoder.decodeRegion(new Rect(x+l,y+t,x+r,y+b),null);
        if(image==null)throw new IOException();
        image.setHasMipMap(true);image.prepareToDraw();
        return image;
    }
}
