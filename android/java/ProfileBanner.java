package app.local.yandexmusicbld;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.ViewTreeObserver;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import android.graphics.drawable.GradientDrawable;
import java.lang.ref.WeakReference;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** Profile artwork is a single fixed scene. Camera and layout scale with
 * the safe insets while avatar, controls and name stay native and static. */
final class ProfileBanner extends FrameLayout {
    private static WeakReference<ProfileBanner> attached=new WeakReference<>(null);
    static void transport(Main host){
        ProfileBanner banner=attached.get();
        if(banner!=null&&banner.host==host&&Playback.playing())banner.wake();
    }
    private static Bitmap wordmark;
    private static Bitmap brand(Main m){
        if(wordmark==null){
            BitmapFactory.Options options=new BitmapFactory.Options();
            options.inSampleSize=m.getResources().getDisplayMetrics().density>3f?2:4;
            options.inScaled=false;
            wordmark=BitmapFactory.decodeResource(m.getResources(),R.drawable.bld_logo,options);
            if(wordmark!=null)wordmark.setHasMipMap(true);
        }
        return wordmark;
    }
    /** The supplied Sun 06 image reserves the first 384 of 1080 pixels for
     * the chrome mark. Keep that portion untouched when tinting the type. */
    private static final class Edition extends View {
        private final Bitmap mark;
        private final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);
        private final RectF bounds=new RectF();
        private final ColorFilter letters;
        Edition(Main m){
            super(m);
            mark=brand(m);
            letters=light?new PorterDuffColorFilter(PAPER,PorterDuff.Mode.SRC_IN):null;
        }
        @Override protected void onDraw(Canvas canvas){
            if(mark==null)return;
            bounds.set(0,0,getWidth(),getHeight());
            if(letters==null){
                canvas.drawBitmap(mark,null,bounds,paint);return;
            }
            int split=Math.round(getWidth()*384f/1080f);
            canvas.save();canvas.clipRect(0,0,split,getHeight());
            canvas.drawBitmap(mark,null,bounds,paint);canvas.restore();
            canvas.save();canvas.clipRect(split,0,getWidth(),getHeight());
            paint.setColorFilter(letters);
            canvas.drawBitmap(mark,null,bounds,paint);
            paint.setColorFilter(null);canvas.restore();
        }
    }
    private final Paint wash=new Paint(Paint.DITHER_FLAG);
    private final Paint scene=new Paint(Paint.FILTER_BITMAP_FLAG|Paint.DITHER_FLAG);
    private final Paint contrast=new Paint(Paint.DITHER_FLAG);
    private final PulseSurface surface;
    private final RectF target=new RectF();
    private static final int COLUMNS=96;
    private float[] posterMesh;
    private final ProfileAudio spectrum=new ProfileAudio();
    private final Rect visible=new Rect();
    private final FramePacer pacer=new FramePacer(FramePacer.target(on("limit")?number("fps",30):30,30,on("eco")));
    private final ViewTreeObserver.OnScrollChangedListener scroll=this::scrollChanged;
    private final Choreographer scheduler=Choreographer.getInstance();
    private final Choreographer.FrameCallback frame=this::drawNext;
    private final Main host;
    private final int inset;
    private boolean scheduled,emptyFrame,resting;
    private long revealed,previous;
    private float phase;
    private PulseChrome artwork;
    private ProfileBanner(Main m,int top){
        super(m);host=m;inset=top;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setBackgroundColor(BANNER);
        setWillNotDraw(false);
        if(allowEffects()){
            surface=new PulseSurface(m,this);
            addView(surface,new LayoutParams(F,F));
        }else surface=null;
        artwork=PulseChrome.current();
        if(artwork==null)PulseChrome.request(this);
    }
    void loaded(PulseChrome image){
        artwork=image;
        // Let the page transition reveal an already loaded poster. Starting a
        // second fade from the canvas would hide it for the first few frames.
        if(emptyFrame&&isAttachedToWindow()&&RsStrip.effects())revealed=SystemClock.uptimeMillis();
        invalidate();wake();
    }
    @Override protected void onAttachedToWindow(){
        super.onAttachedToWindow();
        if(surface==null)return;
        attached=new WeakReference<>(this);
        if(getDisplay()!=null)pacer.reset(getDisplay().getRefreshRate());
        getViewTreeObserver().addOnScrollChangedListener(scroll);wake();
    }
    @Override protected void onDetachedFromWindow(){
        if(attached.get()==this)attached.clear();
        if(surface!=null)getViewTreeObserver().removeOnScrollChangedListener(scroll);
        stopFrame();super.onDetachedFromWindow();
    }
    private void stopFrame(){
        if(scheduled)scheduler.removeFrameCallback(frame);
        scheduled=resting=false;previous=0;spectrum.stop();
        if(surface!=null)surface.suspend();
    }
    private boolean sceneVisible(){
        return getLocalVisibleRect(visible)&&visible.bottom>target.top&&visible.top<target.bottom;
    }
    private void scrollChanged(){
        if(scheduled)return;
        if(sceneVisible()){
            if(!resting)wake();
        }else if(resting)stopFrame();
    }
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(focused)wake();else stopFrame();
    }
    @Override public void onVisibilityAggregated(boolean shown){
        super.onVisibilityAggregated(shown);
        if(shown)wake();else stopFrame();
    }
    @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
        super.onSizeChanged(w,h,oldW,oldH);
        if(w<=0||h<=0)return;
        posterMesh=projectPoster(posterMesh,target.width(),target.top,target.bottom);
        // The studio highlights end behind the text, not on top of it.
        int base=INK&0xffffff;
        // A shared transparent poster and the live surface meet exactly
        // the same background, including the letterbox on a wide device.
        int top=BANNER&0xffffff;
        float edge=Math.max(0,target.top);
        float feather=Math.min(.09f,dp(12)/Math.max(1f,h-edge));
        wash.setShader(new LinearGradient(0,edge,0,h,
            new int[]{BANNER,top|0x48000000,top|0x0b000000,top,base|0x09000000,
                base|0x26000000,base|0x64000000,INK},
            new float[]{0,feather,.17f,.38f,.46f,.64f,.85f,1},Shader.TileMode.CLAMP));
        Shader text=new RadialGradient(0,0,1,new int[]{INK,base|0xee000000,base|0x18000000,base},
            new float[]{0,.42f,.89f,1},Shader.TileMode.CLAMP);
        Matrix matrix=new Matrix();
        matrix.setScale(w*.59f,(h-inset)*.39f);
        matrix.postTranslate(w*.36f,h-dp(h-inset<dp(180)?40:52));
        text.setLocalMatrix(matrix);contrast.setShader(text);
    }
    // pulse.frag maps the wide surface back into the 16:9 source. Invert
    // its tail/(1+k*tail) for the poster so the crown stays stationary
    // when the first GL frame fades in. Only the distant left jet grows.
    private static float[] projectPoster(float[] mesh,float width,float top,float bottom){
        final float aspect=1.777778f,pivot=.87f;
        float height=bottom-top;
        // Subtracting the fractional top inset can lose a fraction of a
        // pixel even for a native 16:9 target. Keep its direct bitmap path.
        if(height+.001f>=width*9/16f)return null;
        int stride=2*(COLUMNS+1);
        if(mesh==null)mesh=new float[2*stride];
        float k=1/(aspect-pivot)-1/(width/height-pivot);
        for(int i=0;i<=COLUMNS;i++){
            float distance=(COLUMNS-i)*aspect/COLUMNS;
            float tail=distance-pivot;
            if(tail>0)distance=pivot+tail/(1-tail*k);
            int j=i*2;
            mesh[j]=mesh[j+stride]=i==0?0:width-distance*height;
            mesh[j+1]=top;mesh[j+stride+1]=bottom;
        }
        return mesh;
    }
    private static boolean allowEffects(){
        return on("motion")&&RsStrip.animationsAllowed();
    }
    void wake(){
        if(surface==null||scheduled||!isAttachedToWindow())return;
        scheduled=true;scheduler.postFrameCallback(frame);
    }
    private void drawNext(long vsync){
        scheduled=false;
        if(!host.active||!"profile".equals(host.page)||!hasWindowFocus()||!isShown()
                ||getWindowVisibility()!=VISIBLE||!sceneVisible()||!allowEffects()
                ||!surface.available()||artwork==null){stopFrame();return;}
        long now=SystemClock.uptimeMillis();
        boolean playing=Playback.playing();
        if(!pacer.animate(now,playing,!playing&&surface.canRest())){
            // Keep the last full-size frame and phase, with no polling timer.
            // Playback notifications wake us. Hiding still releases EGL.
            resting=true;previous=0;spectrum.stop();
            return;
        }
        resting=false;
        float dt=previous==0?0:Math.min(.10f,(now-previous)*.001f);
        previous=now;
        surface.resume();
        // The visibility gate already respects the explicit "keep animation"
        // exception. In power saving only reduce the render resolution.
        spectrum.advance(now,dt,host.strip);
        phase+=dt*spectrum.speed();
        surface.submit(artwork.shader,phase,spectrum);
        scheduled=true;
        if(pacer.refreshDue(now)&&getDisplay()!=null)pacer.display(getDisplay().getRefreshRate());
        scheduler.postFrameCallbackDelayed(frame,pacer.delayMillis(vsync,System.nanoTime()));
    }
    @Override protected void onMeasure(int ws,int hs){
        super.onMeasure(ws,hs);
        int width=getMeasuredWidth(),height=getMeasuredHeight();
        float extent=Math.max(1,Math.min((height-inset)*1.12f,width*9/16f));
        float y=inset+(height-inset-extent)*.47f;
        target.set(0,y,width,y+extent);
        if(surface!=null){
            // TextureView's own buffer is bounded separately from native text.
            // Keep the 16:9 composition independent of the handset density.
            int rw=Math.max(1,Math.min(width,on("eco")?560:960));
            int rh=Math.max(1,Math.round(rw*extent/Math.max(1,width)));
            surface.measure(MeasureSpec.makeMeasureSpec(rw,MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(rh,MeasureSpec.EXACTLY));
        }
    }
    @Override protected void onLayout(boolean changed,int l,int t,int r,int b){
        if(surface==null)return;
        int w=surface.getMeasuredWidth(),h=surface.getMeasuredHeight();
        surface.layout(0,0,w,h);
        surface.setTranslationY(target.top);
        surface.setScaleX(target.width()/w);
        surface.setScaleY(target.height()/h);
        wake();
    }
    @Override protected void onDraw(Canvas canvas){
        if(artwork==null){
            artwork=PulseChrome.current();
            if(artwork==null){emptyFrame=true;return;}
        }
        if(surface!=null&&canvas.isHardwareAccelerated()&&surface.presented())return;
        float fade=revealed==0?1:Math.min(1,(SystemClock.uptimeMillis()-revealed)/185f);
        scene.setAlpha(Math.round(255*fade*fade*(3-2*fade)));
        if(posterMesh==null)canvas.drawBitmap(artwork.still,null,target,scene);
        else canvas.drawBitmapMesh(artwork.still,COLUMNS,1,posterMesh,0,null,0,scene);
        if(fade<1)postInvalidateOnAnimation();
    }
    @Override protected void dispatchDraw(Canvas canvas){
        if(canvas.isHardwareAccelerated())super.dispatchDraw(canvas);
        canvas.drawRect(0,0,getWidth(),getHeight(),wash);
        canvas.drawRect(0,0,getWidth(),getHeight(),contrast);
    }
    private static void tool(Main m,LinearLayout row,String glyph,String action,String caption){
        FrameLayout tap=m.add(row,new FrameLayout(m),48,48);
        Art icon=m.layer(tap,new Art(m,glyph,light?PAPER:WHITE,22),42,42,Gravity.CENTER,0,0);
        icon.setBackground(panel(light?0xeff4f4f7:0x9b262434,21,light?0x23141419:0x44ffffff));
        icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        m.hit(tap,action,caption);
    }
    static void protectStatusBar(Main m,FrameLayout stack,int top){
        // Keep system icons legible when the controls scroll away.
        // Match the system icon polarity selected by the current palette.
        View shade=m.layer(stack,new View(m),F,1,Gravity.TOP,0,0);
        shade.getLayoutParams().height=top+dp(10);
        int rgb=(light?BANNER:INK)&0xffffff;
        GradientDrawable edge=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{rgb|0xfa000000,rgb|0xe9000000,rgb});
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
        m.layer(surface,new ProfileBanner(m,top),F,F,0,0,0);
        LinearLayout tools=m.layer(surface,m.row(),F,wide?54:62,Gravity.TOP,0,0);
        ((FrameLayout.LayoutParams)tools.getLayoutParams()).topMargin=top;
        tools.setPadding(dp(gutter-10),0,dp(gutter-5),0);
        m.add(tools,m.icon("back","back","Назад",light?PAPER:WHITE,21),44,48);
        Edition edition=m.add(tools,new Edition(m),108,38);
        edition.setContentDescription("BLD");
        m.add(tools,new View(m),0,1,1);
        tool(m,tools,"menu",member?"account":"login",member?"Выйти из аккаунта":"Войти через Яндекс");

        String who=get("profileName").trim(),login=get("login").trim();
        if(who.isEmpty())who=login;
        if(who.isEmpty())who="Яндекс Музыка";
        if(login.isEmpty()||login.equals(who))login="Яндекс ID";
        boolean compact=wide||m.contentWidth()<340;
        int diameter=wide?70:compact?76:92,inside=diameter-(member?10:6);
        LinearLayout info=m.layer(surface,m.row(),F,wide?78:98,Gravity.BOTTOM,0,0);
        info.setPadding(dp(gutter),0,dp(gutter),dp(4));
        FrameLayout ring=m.add(info,new FrameLayout(m),diameter,diameter);
        if(member){
            // A decorative frame around the avatar only. The profile action
            // remains available on the full name and photo row.
            GradientDrawable spectrum=new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{0xffff694b,0xffff387d,0xffdb39ac,0xff9a47f6,0xff427bff});
            spectrum.setShape(GradientDrawable.OVAL);
            ring.setBackground(spectrum);
            m.layer(ring,new View(m),inside+4,inside+4,Gravity.CENTER,0,0)
                .setBackground(rounded(0xff0a090e,dp(diameter)));
        }else ring.setBackground(rounded(INK,dp(diameter)));
        Art guest=m.layer(ring,new Art(m,"profile",0xffecedf3,inside/2),inside,inside,Gravity.CENTER,0,0);
        guest.setBackground(rounded(0xff353443,dp(inside)));
        Profile.avatar(m,ring,inside);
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
