package app.local.yandexmusicbld;

import android.graphics.*;
import java.io.*;
import java.lang.ref.WeakReference;
import java.util.concurrent.ExecutorService;
import static app.local.yandexmusicbld.Core.app;

/** The initial frame and source are shared across rotations. No shader
 * reads the poster. It is also used when effects are disabled. */
final class PulseChrome {
    private static final ExecutorService worker=Workers.pool("profile-art",1);
    private static volatile PulseChrome ready;
    private static volatile int epoch;
    final Bitmap still;
    final String shader;
    private PulseChrome()throws IOException{
        still=decode("pulse-chrome.webp");
        try(InputStream in=app.getAssets().open("pulse.frag")){
            shader=new String(BoundedBody.read(in,-1,65536,null),java.nio.charset.StandardCharsets.UTF_8);
        }
    }
    private static Bitmap decode(String path)throws IOException{
        try(InputStream input=app.getAssets().open(path)){
            Bitmap result=BitmapFactory.decodeStream(input);
            if(result==null)throw new IOException("missing material");
            result.setDensity(Bitmap.DENSITY_NONE);
            result.setHasMipMap(true);
            result.prepareToDraw();
            return result;
        }
    }
    static synchronized void trim(){epoch++;ready=null;}
    private static synchronized void remember(PulseChrome image,int stamp){
        if(epoch==stamp)ready=image;
    }
    static PulseChrome current(){return ready;}
    static void request(ProfileBanner target){
        boolean warm=target==null;
        if(warm&&ready!=null)return;
        WeakReference<ProfileBanner> view=new WeakReference<>(target);
        int stamp=epoch;
        worker.execute(()->{
            if(!warm&&view.get()==null||epoch!=stamp&&warm)return;
            try{
                PulseChrome cached=ready;
                PulseChrome image=cached!=null?cached:new PulseChrome();
                remember(image,stamp);
                if(warm)return;
                Net.ui.post(()->{
                    ProfileBanner owner=view.get();
                    if(owner!=null)owner.loaded(image);
                });
            }catch(RuntimeException|IOException|OutOfMemoryError unavailable){
                Journal.event("profile_material_fallback",1);
            }
        });
    }
}
