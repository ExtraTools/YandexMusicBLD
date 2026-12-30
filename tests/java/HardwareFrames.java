package app.local.yandexmusicbld;

import android.app.Instrumentation;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.BitmapDrawable;
import android.os.*;
import android.view.*;
import android.widget.ImageView;
import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import static app.local.yandexmusicbld.Core.*;

/** PixelCopy complements the deterministic software layout matrix. Copy
 * only the synthetic app's own window, including GPU-only drawing paths,
 * after each real navigation has settled. No display/screen permissions. */
final class HardwareFrames {
    private final Instrumentation test;
    private final Main host;
    private final Consumer<String> result;
    HardwareFrames(Instrumentation test,Main host,Consumer<String> record){
        this.test=test;this.host=host;result=record;
    }
    private void ui(Runnable action){
        AtomicReference<Throwable> failed=new AtomicReference<>();
        test.runOnMainSync(()->{
            try{action.run();}catch(Throwable ex){failed.set(ex);}
        });
        if(failed.get()!=null)throw new AssertionError(failed.get());
    }
    private void until(String name,BooleanSupplier condition){
        long deadline=SystemClock.elapsedRealtime()+45000;
        AtomicBoolean ok=new AtomicBoolean();
        do {
            ui(()->ok.set(condition.getAsBoolean()));
            if(ok.get())return;
            SystemClock.sleep(120);
        }while(SystemClock.elapsedRealtime()<deadline);
        throw new AssertionError(name+" on "+host.page);
    }
    private static boolean photo(View view,int width){
        if(view instanceof ImageView&&view.isShown()&&view.getWidth()>=width&&
                ((ImageView)view).getDrawable() instanceof BitmapDrawable)return true;
        if(view instanceof ViewGroup){
            ViewGroup group=(ViewGroup)view;
            for(int i=0;i<group.getChildCount();i++)if(photo(group.getChildAt(i),width))return true;
        }
        return false;
    }
    private int countSize(){
        ViewGroup action=host.root.findViewWithTag("entity-favorite");
        if(action==null)throw new AssertionError("missing favorite action");
        android.widget.TextView label=(android.widget.TextView)action.getChildAt(action.getChildCount()-1);
        if(!label.getText().toString().equals(host.browse.artist.likeCount))throw new AssertionError("artist count not bound");
        return Math.round(label.getTextSize());
    }
    private void copy(String name,String route)throws Exception{
        until(name,()->host.active&&host.page.equals(route)&&host.root.isHardwareAccelerated()&&host.root.hasWindowFocus()
            &&host.root.isLaidOut()&&!host.root.isLayoutRequested()&&host.root.getTranslationY()==0f&&
            ((ViewGroup)host.root.getParent()).getChildCount()==1);
        // Let asynchronous RenderThread and artwork fades commit, without
        // requiring the animated orb or wave to become idle.
        SystemClock.sleep(550);
        CountDownLatch done=new CountDownLatch(1);
        AtomicInteger status=new AtomicInteger(-1);
        AtomicReference<Bitmap> frame=new AtomicReference<>();
        ui(()->{
            Window w=host.getWindow();
            View decor=w.getDecorView();
            frame.set(Bitmap.createBitmap(decor.getWidth(),decor.getHeight(),Bitmap.Config.ARGB_8888));
            PixelCopy.request(w,frame.get(),code->{status.set(code);done.countDown();},host.h);
        });
        if(!done.await(40,TimeUnit.SECONDS)||status.get()!=PixelCopy.SUCCESS)
            throw new AssertionError("PixelCopy "+name+" "+status.get());
        Bitmap pixels=frame.get();
        try(FileOutputStream file=host.openFileOutput("qa-hw-"+name+".png",0)){
            int varied=0;
            for(int y=16;y<pixels.getHeight()-20;y+=13)for(int x=5;x<pixels.getWidth();x+=13){
                int c=pixels.getPixel(x,y);
                if(Color.alpha(c)>200&&Color.red(c)+Color.green(c)+Color.blue(c)>180)varied++;
            }
            if(varied<28||!pixels.compress(Bitmap.CompressFormat.PNG,100,file))
                throw new AssertionError("Empty frame "+name);
        }finally{pixels.recycle();}
        result.accept("hw-"+name);
    }
    // The album response intentionally lacks a cover. Its shelf card has a
    // valid one. Check every frame from the first layout up to PixelCopy.
    private void fromCard()throws Exception{
        Browse.Entry card=new Browse.Entry("album","205","","Чистый свет","Север",
            "avatars.yandex.net/get-music-content/99990/fixture-album/%%");
        AtomicReference<CoverView> thumbnail=new AtomicReference<>();
        ui(()->{
            CoverView v=host.add(host.body,new CoverView(host),64,64);
            thumbnail.set(v);card.bind(v,140);
        });
        until("shelf thumbnail",()->thumbnail.get().isAttachedToWindow()
            &&thumbnail.get().getDrawable() instanceof BitmapDrawable);
        AtomicInteger rendered=new AtomicInteger(),empty=new AtomicInteger();
        ViewTreeObserver.OnPreDrawListener watch=()->{
            if(host.browse.hasRecord()&&"205".equals(host.browse.entityId)){
                rendered.incrementAndGet();
                if(!photo(host.body,Art.dp(122)))empty.incrementAndGet();
            }
            return true;
        };
        try{
            ui(()->{
                host.body.removeView(thumbnail.get());
                host.getWindow().getDecorView().getViewTreeObserver().addOnPreDrawListener(watch);
                host.browse.openEntry(card);
            });
            until("album loaded",()->host.browse.hasRecord()&&host.visible.size()==2);
            copy("album","listing");
            if(rendered.get()==0||empty.get()!=0)
                throw new AssertionError("Empty album covers "+empty+"/"+rendered);
            result.accept("album-first-frame-to-detail="+rendered);
        }finally{
            ui(()->host.getWindow().getDecorView().getViewTreeObserver().removeOnPreDrawListener(watch));
        }
    }
    void run()throws Exception{
        if(host.checkSelfPermission("android.permission.INTERNET")==PackageManager.PERMISSION_GRANTED||
            !Fixtures.user.equals(Net.uid()))throw new AssertionError("Requires the synthetic app");
        Fixtures.artistImage=true;
        try{
            ui(()->{
                put("profileName","Артур");put("login","atlas");put("profileIcon","42/offline-avatar");
                put("covers","1");put("eco","0");put("amoled","0");put("theme","dark");
                put("motion","1");put("transitions","1");put("tabs","");put("preload","0");
                queue.clear();index=-1;host.switchTab("home");
            });
            copy("home","home");
            if(Build.VERSION.SDK_INT>=33){
                java.lang.reflect.Field field=WaveSurface.class.getDeclaredField("renderer");
                field.setAccessible(true);
                if(field.get(host.waveSurface)==null)throw new AssertionError("No RuntimeShader on the hardware canvas");
                result.accept("hardware-shader-active");
            }
            // Mimic several independent callbacks at startup. They must
            // not re-create the navigation, carousel or wave canvas.
            AtomicReference<View> first=new AtomicReference<>();
            AtomicBoolean synced=new AtomicBoolean();
            ui(()->{
                first.set(host.accountPhoto);
                updatePart(UI_RELEASES);updatePart(UI_LIKES_SYNC);updatePart(UI_RECOMMENDATIONS);
                updatePart(UI_LIKED);updatePart(UI_TRANSPORT);
                host.root.postOnAnimation(()->host.root.postOnAnimation(()->synced.set(true)));
            });
            until("background signals",synced::get);
            ui(()->{
                if(first.get()==null||host.accountPhoto!=first.get())throw new AssertionError("home replaced by background signals");
                put("profileIcon","");host.go("profile");
            });
            until("photo holder",()->host.accountPhoto!=null&&host.accountPhoto.isAttachedToWindow()&&
                host.accountPhoto.getVisibility()==View.INVISIBLE);
            AtomicReference<CoverView> pending=new AtomicReference<>();
            ui(()->{
                pending.set(host.accountPhoto);
                put("profileIcon","42/offline-avatar");
                updatePart(UI_AVATAR);updatePart(UI_LIKES_SYNC);updatePart(UI_RECOMMENDATIONS);
            });
            until("avatar bound",()->photo(host.body,Art.dp(56)));
            ui(()->{
                if(host.accountPhoto!=pending.get()||!host.accountPhoto.isShown())
                    throw new AssertionError("avatar response rebuilt profile");
            });
            result.accept("home-coalesced-and-profile-avatar-in-place");
            copy("profile","profile");
            ui(()->host.go("soundPrefs"));
            copy("sound","soundPrefs");
            ui(host::onBackPressed);
            copy("profile-return","profile");
            ui(()->{queue.add(library.lookup("2"));index=0;host.switchTab("likes");});
            copy("likes","likes");
            ui(()->host.listing("artist","105","Север"));
            until("artist image",()->host.browse.hasArtist()&&!host.browse.artist.likeCount.isEmpty()&&photo(host.body,Art.dp(220)));
            copy("artist","listing");
            AtomicInteger countPixels=new AtomicInteger();
            ui(()->countPixels.set(countSize()));
            fromCard();
            ui(host::onBackPressed);
            until("artist still bound",()->host.browse.hasArtist()&&photo(host.body,Art.dp(220)));
            copy("artist-return","listing");
            ui(()->{
                if(countPixels.get()!=countSize())throw new AssertionError("artist count changed size on return");
            });
            result.accept("artist-count-stable");
        }finally{Fixtures.artistImage=false;}
    }
}
