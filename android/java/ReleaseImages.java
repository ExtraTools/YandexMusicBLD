package app.local.yandexmusicbld;

import android.graphics.*;
import java.io.*;
import java.lang.ref.WeakReference;
import java.util.concurrent.ExecutorService;
import static app.local.yandexmusicbld.Core.app;

/** The news banner and release header share a single background. Load
 * the number sprites only for the update page. No activity owns the job. */
final class ReleaseImages {
    interface Target {void images(ReleaseImages value);}
    private static final ExecutorService worker=Workers.pool("release-art",1);
    private static volatile ReleaseImages shared;
    private static volatile int epoch;
    final Bitmap wave,logo,digits;
    final boolean numbers;

    private ReleaseImages(Bitmap background,boolean title){
        wave=background;numbers=title;
        if(!title){logo=digits=null;return;}
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inScaled=false;
        logo=BitmapFactory.decodeResource(app.getResources(),R.drawable.alpha,opts);
        if(logo!=null){logo.setHasMipMap(true);logo.prepareToDraw();}
        digits=matrixDigits();
    }
    static synchronized void trim(){epoch++;shared=null;}
    private static synchronized void remember(ReleaseImages value,int generation){
        if(epoch==generation)shared=value;
    }
    static void request(Target view,boolean title){
        ReleaseImages ready=shared;
        if(ready!=null&&(!title||ready.numbers)){view.images(ready);return;}
        int generation=epoch;
        WeakReference<Target> owner=new WeakReference<>(view);
        worker.execute(()->{
            if(owner.get()==null)return;
            ReleaseImages previous=shared;
            try{
                ReleaseImages result=previous!=null&&(!title||previous.numbers)?previous:
                    new ReleaseImages(previous==null?background():previous.wave,title);
                remember(result,generation);
                Net.ui.post(()->{
                    Target target=owner.get();if(target!=null)target.images(result);
                });
            }catch(RuntimeException|OutOfMemoryError unavailable){
                // The native text and gradient already provide a usable page.
                Journal.event("update_art_fallback",1);
            }
        });
    }
    private static Bitmap background(){
        try(InputStream stream=app.getAssets().open("update-wave.png")){
            Bitmap image=BitmapFactory.decodeStream(stream);
            if(image!=null)image.prepareToDraw();
            return image;
        }catch(IOException missing){return null;}
    }
    private static Bitmap matrixDigits(){
        // Only the first 128 columns contain the digits used by Android,
        // including both smaller sets. Avoid retaining the 384-column atlas.
        BitmapFactory.Options opts=new BitmapFactory.Options();
        opts.inScaled=false;opts.inMutable=true;
        Bitmap atlas;
        try(InputStream input=app.getAssets().open("update-digits.png")){
            BitmapRegionDecoder decoder=BitmapRegionDecoder.newInstance(input,false);
            if(decoder==null)return null;
            try{atlas=decoder.decodeRegion(new Rect(0,0,128,2332),opts);}
            finally{decoder.recycle();}
        }catch(IOException missing){return null;}
        if(atlas==null)return null;
        if(!atlas.isMutable()){
            // Some Android decoders ignore inMutable for a region.
            atlas=atlas.copy(Bitmap.Config.ARGB_8888,true);
            if(atlas==null)return null;
        }
        Bitmap tile=Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888);
        Paint ink=new Paint(Paint.ANTI_ALIAS_FLAG);
        ink.setColor(Color.WHITE);
        Canvas cell=new Canvas(tile);
        cell.drawColor(0x20ffffff);
        cell.drawCircle(4,4,3.55f,ink);
        ink.setShader(new BitmapShader(tile,Shader.TileMode.REPEAT,Shader.TileMode.REPEAT));
        ink.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        new Canvas(atlas).drawRect(0,0,128,1760,ink);
        atlas.setHasMipMap(true);atlas.prepareToDraw();
        return atlas;
    }
}
