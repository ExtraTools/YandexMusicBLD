package app.local.yandexmusicbld;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.ViewTreeObserver;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.io.File;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** The default glow follows the avatar, including on wide screens.
 * A photo chosen on this device can replace it. */
final class ProfileBanner extends ImageView {
    private static WeakReference<Bitmap> cached=new WeakReference<>(null);
    private static final ArrayList<WeakReference<ProfileBanner>> attached=new ArrayList<>();
    private static int generation;
    private static boolean loading,custom;
    private android.animation.ValueAnimator transition;
    private final Paint fadingPhoto=new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Matrix oldMatrix=new Matrix();
    private Bitmap oldPhoto;
    private boolean drawOrb,behindPhoto;
    private final Paint wash=new Paint(Paint.DITHER_FLAG);
    private final Paint glow=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.DITHER_FLAG);
    private final Shader halo=radial(0xbafb001f,0x6bb90021,0x39a3001f,0x00860014);
    private final Shader core=radial(0xffff1331,0xffff0422,0xf6d70016,0x00ad0018);
    private final Shader cherry=radial(0xfffc0059,0xdcf50046,0x89ec0024,0x00d50022);
    private final Shader ember=radial(0xffff8048,0xeaff4327,0x96ff271c,0x00ff0d10);
    private final Shader shadow=radial(0xef7c0016,0xc0ad0018,0x87b0000f,0x00bc000e);
    private final Shader rim=new RadialGradient(0,0,1,
        new int[]{0x00ff6045,0x00ff5439,0x91ff7c54,0x00ff1f28},
        new float[]{0,.73f,.84f,1},Shader.TileMode.CLAMP);
    private final Rect visible=new Rect();
    private final FramePacer pacer=new FramePacer(on("limit")?Math.max(15,Math.min(30,number("fps",30))):30);
    private final ViewTreeObserver.OnScrollChangedListener scroll=()->{
        if(!this.scheduled&&getDrawable()==null&&getLocalVisibleRect(visible))invalidate();
    };
    private final Runnable frame=()->{scheduled=false;invalidate();};
    private boolean scheduled;
    private final int inset;

    private ProfileBanner(Context c,int gutter){
        super(c);
        inset=dp(gutter);
        setScaleType(ScaleType.CENTER_CROP);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setBackgroundColor(0xff030103);
    }
    static void restored(boolean exists){if(generation==0)custom=exists;}
    static boolean hasPhoto(){return custom;}
    // Publish a replacement only after its file was written successfully.
    // Preserve the settings list, scroll position and avatar on this frame.
    static void replace(Bitmap bitmap){
        generation++;loading=false;custom=bitmap!=null;
        publish(bitmap);
    }
    private static void publish(Bitmap bitmap){
        cached=new WeakReference<>(bitmap);
        for(WeakReference<ProfileBanner> ref:attached){
            ProfileBanner banner=ref.get();
            if(banner!=null&&banner.isAttachedToWindow())banner.display(bitmap,true);
        }
    }
    private static Bitmap read(){
        BitmapFactory.Options options=new BitmapFactory.Options();
        options.inScaled=false;
        try{
            File custom=new File(app.getFilesDir(),"profile-banner.jpg");
            return custom.isFile()?BitmapFactory.decodeFile(custom.getAbsolutePath(),options):null;
        }catch(RuntimeException|OutOfMemoryError unavailable){return null;}
    }
    @Override protected void onAttachedToWindow(){
        super.onAttachedToWindow();
        getViewTreeObserver().addOnScrollChangedListener(scroll);
        attached.add(new WeakReference<>(this));
        if(!custom){display(null,false);return;}
        Bitmap image=cached.get();
        if(image!=null){display(image,false);return;}
        // Avoid flashing the red orb before the user's own image arrives.
        drawOrb=false;
        if(loading)return;
        loading=true;
        final int request=generation;
        Main.worker.execute(()->{
            Bitmap result=read();
            boolean missing=result==null&&!new File(app.getFilesDir(),"profile-banner.jpg").exists();
            Net.ui.post(()->{
                if(request!=generation)return;
                loading=false;if(missing)custom=false;
                publish(result);
            });
        });
    }
    private void stopTransition(){
        if(transition!=null){
            transition.removeAllUpdateListeners();transition.cancel();transition=null;
        }
        behindPhoto=false;oldPhoto=null;setImageAlpha(255);
    }
    private void display(Bitmap image,boolean smooth){
        stopTransition();stopFrame();
        boolean blend=smooth&&getWidth()>0&&isShown()&&RsStrip.effects();
        if(blend&&getDrawable() instanceof android.graphics.drawable.BitmapDrawable){
            oldPhoto=((android.graphics.drawable.BitmapDrawable)getDrawable()).getBitmap();
            oldMatrix.set(getImageMatrix());
        }
        behindPhoto=blend&&drawOrb;
        drawOrb=image==null;
        if(image==null)setImageDrawable(null);
        else setImageBitmap(image);
        if(blend&&(oldPhoto!=null||image!=null)){
            if(image!=null)setImageAlpha(0);
            fadingPhoto.setAlpha(255);
            transition=android.animation.ValueAnimator.ofFloat(0,1);
            transition.setDuration(235);transition.setInterpolator(RsMotion.MOVE);
            transition.addUpdateListener(a->{
                float progress=a.getAnimatedFraction();
                if(getDrawable()!=null)setImageAlpha(Math.round(255*progress));
                else fadingPhoto.setAlpha(Math.round(255*(1-progress)));
                if(progress>=1){transition=null;oldPhoto=null;behindPhoto=false;}
                invalidate();
            });
            transition.start();
        }
        invalidate();
    }
    @Override protected void onDetachedFromWindow(){
        getViewTreeObserver().removeOnScrollChangedListener(scroll);
        stopFrame();stopTransition();
        attached.removeIf(ref->ref.get()==null||ref.get()==this);
        super.onDetachedFromWindow();
    }
    private static Shader radial(int center,int middle,int edge,int clear){
        return new RadialGradient(0,0,1,new int[]{center,middle,edge,clear},
            new float[]{0,.45f,.72f,1},Shader.TileMode.CLAMP);
    }
    private void stopFrame(){
        if(scheduled)removeCallbacks(frame);
        scheduled=false;
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(focused)invalidate();else stopFrame();
    }
    @Override public void onVisibilityAggregated(boolean shown){
        super.onVisibilityAggregated(shown);
        if(shown)invalidate();else stopFrame();
    }
    private void lobe(Canvas c,Shader shader,float x,float y,float a,float b,float tilt){
        int saved=c.save();
        c.translate(x,y);c.rotate(tilt);c.scale(a,b);
        glow.setShader(shader);c.drawCircle(0,0,1,glow);
        c.restoreToCount(saved);
    }
    private void orb(Canvas c){
        // Keep the silhouette round. Only the red currents and their rim
        // travel around the core. No per-frame bitmaps or shader allocations.
        boolean animate=on("motion")&&RsStrip.animationsAllowed();
        float t=animate?(SystemClock.uptimeMillis()%24000L)*(float)(2*Math.PI/24000):0;
        float a=(float)Math.sin(2*t),b=(float)Math.cos(3*t),d=(float)Math.sin(3*t);
        float radius=getHeight()*.405f;
        int saved=c.save();
        c.translate(inset+radius*(.90f+.07f*a),getHeight()*(.446f+.024f*b));
        c.scale(radius,radius);
        lobe(c,halo,0,0,1.52f,1.47f,0);
        lobe(c,core,0,0,1+.03f*d,1-.028f*a,0);
        c.rotate(t*57.29578f);
        lobe(c,cherry,.30f+.13f*d,-.37f,.71f,.64f+.12f*b,24*a);
        lobe(c,shadow,.38f,.34f+.12f*a,.59f,.51f,-26*b);
        lobe(c,rim,-.085f,.06f,.93f+.07f*a,.87f+.08f*b,31*d);
        lobe(c,ember,-.32f+.14f*b,.06f+.25f*d,.56f+.09f*a,.76f,30+22*b);
        c.restoreToCount(saved);
        if(animate&&"profile".equals(((Main)getContext()).page)&&hasWindowFocus()&&isShown()&&getWindowVisibility()==VISIBLE&&getLocalVisibleRect(visible)){
            if(!scheduled){
                scheduled=true;
                postOnAnimationDelayed(frame,pacer.delayMillis(getDrawingTime()*1_000_000L,System.nanoTime()));
            }
        }else stopFrame();
    }
    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
        super.onSizeChanged(w,h,oldW,oldH);
        if(w<=0||h<=0)return;
        int base=INK&0xffffff;
        wash.setShader(new LinearGradient(0,0,0,h,
            new int[]{0xab05040b,0x6505040b,0x0905040b,base|0x24000000,base|0xc4000000,INK},
            new float[]{0,.12f,.34f,.48f,.74f,.97f},Shader.TileMode.CLAMP));
    }
    @Override protected void onDraw(Canvas canvas){
        if(drawOrb||behindPhoto)orb(canvas);
        else stopFrame();
        if(oldPhoto!=null)canvas.drawBitmap(oldPhoto,oldMatrix,fadingPhoto);
        if(getDrawable()!=null)super.onDraw(canvas);
        canvas.drawRect(0,0,getWidth(),getHeight(),wash);
    }
    private static void tool(Main m,LinearLayout row,String glyph,String action,String caption){
        FrameLayout tap=m.add(row,new FrameLayout(m),48,48);
        Art icon=m.layer(tap,new Art(m,glyph,WHITE,22),42,42,Gravity.CENTER,0,0);
        icon.setBackground(panel(0x9b262434,21,0x44ffffff));
        icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        m.hit(tap,action,caption);
    }
    static void protectStatusBar(Main m,FrameLayout stack,int top){
        // Keep white system icons legible when pale content scrolls behind
        // them. This stationary scrim does not intercept gestures or taps.
        View shade=m.layer(stack,new View(m),F,1,Gravity.TOP,0,0);
        shade.getLayoutParams().height=top+dp(10);
        android.graphics.drawable.GradientDrawable edge=new android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{0xec030103,0xd8030103,0x00030103});
        shade.setBackground(edge);
        shade.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        shade.setAlpha(.12f);
        int range=dp(92);
        m.scroll.setOnScrollChangeListener((v,x,y,px,py)->{
            float t=Math.max(0,Math.min(1,(float)y/range));
            shade.setAlpha(.12f+.88f*t*t*(3-2*t));
        });
    }
    static void bind(Main m,FrameLayout surface,int top,boolean wide){
        boolean member=Net.signed();
        int gutter=16+Math.max(0,(m.contentWidth()-680)/2);
        m.layer(surface,new ProfileBanner(m,gutter),F,F,0,0,0);
        LinearLayout tools=m.layer(surface,m.row(),F,wide?54:62,Gravity.TOP,0,0);
        ((FrameLayout.LayoutParams)tools.getLayoutParams()).topMargin=top;
        tools.setPadding(dp(gutter-10),0,dp(gutter-5),0);
        m.add(tools,m.icon("back","back","Назад",WHITE,21),44,48);
        m.add(tools,new Art(m,"nav_wave",0xffffeb00,26),26,28);
        m.spacer(tools,6);
        TextView edition=m.add(tools,m.one("BLD",20,800,WHITE),0,36,1);
        edition.setTextSize(TypedValue.COMPLEX_UNIT_DIP,20);
        edition.setTextScaleX(1.02f);edition.getPaint().setTextSkewX(-.15f);
        edition.setLetterSpacing(-.04f);edition.setShadowLayer(dp(4),0,dp(1),0x80000000);
        tool(m,tools,"profile_camera","chooseBanner","Изменить баннер");
        tool(m,tools,"menu",member?"account":"login",member?"Выйти из аккаунта":"Войти через Яндекс");

        String who=get("profileName").trim(),login=get("login").trim();
        if(who.isEmpty())who=login;
        if(who.isEmpty())who="Яндекс Музыка";
        if(login.isEmpty()||login.equals(who))login="Яндекс ID";
        boolean compact=wide||m.contentWidth()<340;
        int diameter=wide?70:compact?76:92,inside=diameter-6;
        LinearLayout info=m.layer(surface,m.row(),F,wide?78:98,Gravity.BOTTOM,0,0);
        info.setPadding(dp(gutter),0,dp(gutter),dp(4));
        FrameLayout ring=m.add(info,new FrameLayout(m),diameter,diameter);
        ring.setBackground(rounded(INK,dp(diameter)));
        Art guest=m.layer(ring,new Art(m,"profile",0xffecedf3,inside/2),inside,inside,Gravity.CENTER,0,0);
        guest.setBackground(rounded(0xff353443,dp(inside)));
        Profile.avatar(m,ring,inside);
        if(member){
            FrameLayout camera=m.layer(ring,new FrameLayout(m),29,29,Gravity.BOTTOM|Gravity.END,0,0);
            camera.setBackground(rounded(INK,dp(16)));
            Art edit=m.layer(camera,new Art(m,"profile_camera",0xff111115,15),25,25,Gravity.CENTER,0,0);
            edit.setBackground(rounded(WHITE,dp(14)));
        }
        ring.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        m.spacer(info,compact?11:14);
        LinearLayout words=m.add(info,m.col(),0,W,1);
        TextView name=m.add(words,m.one(member?who:"Войти",34,820,PAPER),F,wide?40:45);
        name.setAutoSizeTextTypeUniformWithConfiguration(17,compact?30:36,1,TypedValue.COMPLEX_UNIT_DIP);
        name.setLetterSpacing(-.043f);
        TextView handle=m.add(words,m.one(member?login:"Моя волна и лайки",14,540,light?0xff393844:0xffe1e0e6),F,24);
        handle.setAutoSizeTextTypeUniformWithConfiguration(12,15,1,TypedValue.COMPLEX_UNIT_DIP);
        if(!light){
            name.setShadowLayer(dp(6),0,dp(1),0xaa000000);
            handle.setShadowLayer(dp(3),0,dp(1),0xbb000000);
        }
        m.hit(info,member?"site:account":"login",member?"Яндекс ID · "+who+" · Изменить имя и фото":"Войти через Яндекс");
    }
}
