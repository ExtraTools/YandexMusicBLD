package app.local.yandexmusicbld;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import java.io.*;
import java.nio.charset.StandardCharsets;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;

/** Background of the mobile RS wave. On Android 13+ the GPU runs the same
 * field function as RS. Earlier versions use the same per-song colour
 * stations with a small set of moving, precomputed gradients. */
final class WaveSurface extends View {
    private static final long ORIGIN=SystemClock.uptimeMillis();
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect visible=new Rect();
    private final boolean login,wide,motion,oled;
    private static long firstIdle;
    private long stillAt,origin;
    private boolean running,started;
    private int windowTop,windowHeight;
    void transport(){
        long now=SystemClock.uptimeMillis();
        boolean playing=Playback.playing();
        boolean recolor=!login&&current()!=source;
        if(recolor)palette(current(),now);
        if(started&&playing==running&&!recolor){
            if(playing&&motion&&!scheduled&&hasWindowFocus()&&isShown())invalidate();
            return;
        }
        started=true;
        if(playing){firstIdle=0;if(!running)origin+=Math.max(0,now-stillAt);}
        else if(firstIdle==0||running)firstIdle=now;
        running=playing;
        stillAt=running?Long.MAX_VALUE:firstIdle+4000;
        invalidate();
    }
    boolean drivesProgress(){return !login&&running&&motion&&hasWindowFocus()&&ValueAnimator.areAnimatorsEnabled();}
    private final FramePacer pacer;
    private boolean scheduled;
    private Track source;
    private long blendAt;
    private final float[] tones=new float[18],from=new float[18],target=new float[18];
    private final Runnable frame=this::pulse;
    private void pulse(){
        scheduled=false;
        Main main=(Main)getContext();
        if(!main.active||!login&&main.waveSurface!=this)return;
        invalidate();
        if(main.waveSurface==this&&main.strip!=null)main.strip.pulse();
    }
    private WaveGlow glow,previous;
    private Shader shade,header,foot;
    private int fadeTop,headerBottom;
    private float center;
    private Renderer renderer;
    private boolean tried;
    private interface Renderer {
        void colors(float[] rgb);
        void paint(Canvas canvas,Paint pen,int width,int height,int viewport,float hiddenLeft,float t);
    }
    private static int fps(){return FramePacer.target(on("limit")?number("fps",30):30,240,on("eco"));}
    // Keep the compiled field and clock across likes, metadata and skips.
    // The next track only supplies six new colours.
    boolean reusable(Main host,boolean landscape){
        return !login&&!isAttachedToWindow()&&wide==landscape&&oled==on("amoled")
            &&motion==(!oled&&on("motion")&&(!on("eco")||on("saveMotion")))&&pacer.interval==1_000_000_000L/fps()
            &&windowTop==host.root.getPaddingTop()&&windowHeight==host.root.getHeight()
            &&(foot!=null)==(host.bottomTabs()>0);
    }
    WaveSurface(Context ctx,boolean login,boolean wide){
        super(ctx);this.login=login;this.wide=wide;
        oled=on("amoled");
        motion=!oled&&on("motion")&&(!on("eco")||on("saveMotion"));
        pacer=new FramePacer(fps());
        palette(login?null:current(),0);
        origin=ORIGIN;stillAt=Long.MAX_VALUE;transport();
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    private void palette(Track song,long now){
        source=song;
        int hue=-1;
        if(song!=null&&!song.look(1).isEmpty())try{
            hue=Math.round(Float.parseFloat(song.look(1)));
        }catch(NumberFormatException ignored){}
        String[] shades=call("waveColors","hue",Math.max(0,hue),"known",hue>=0?1:0,
            "seed",song==null?0:song.id.hashCode()&0x7fffffff).split(" ");
        int[] values=new int[6];
        for(int i=0;i<6;i++)values[i]=Integer.parseInt(shades[i]);
        float[] hsv={0,1,1};
        for(int i=0;i<values.length;i++){
            hsv[0]=values[i];
            int c=Color.HSVToColor(hsv);
            target[3*i]=Color.red(c)/255f;target[3*i+1]=Color.green(c)/255f;target[3*i+2]=Color.blue(c)/255f;
        }
        if(java.util.Arrays.equals(tones,target)&&blendAt==0)return;
        if(now>0&&motion&&RsStrip.effects()&&(renderer!=null||glow!=null)){
            if(glow!=null)previous=blendAt==0?glow:new WaveGlow(tones);
            System.arraycopy(tones,0,from,0,tones.length);blendAt=now;
        }else{
            previous=null;
            blendAt=0;System.arraycopy(target,0,tones,0,tones.length);
            if(renderer!=null)renderer.colors(tones);
        }
        // Lazy: a hardware-only device never allocates gradient shaders.
        glow=null;
    }
    static boolean testGpu(Context c){
        if(Build.VERSION.SDK_INT<33)return false;
        try{new Gpu(c,new float[18],-.225f);return true;}
        catch(Exception|LinkageError badShader){return false;}
    }
    // Keep references to RuntimeShader entirely in the API 33 class.
    @android.annotation.TargetApi(33)
    static final class Gpu implements Renderer {
        private final RuntimeShader wave;
        private static String program;
        private static final String[] NAMES={"color0","color1","color2","color3","color4","color5"};
        private RenderNode field,ground;
        private float drawnAt=Float.NaN;
        Gpu(Context ctx,float[] rgb,float offset)throws IOException{
            if(program==null){
                try(InputStream f=ctx.getAssets().open("wave.agsl");ByteArrayOutputStream text=new ByteArrayOutputStream()){
                    byte[] buf=new byte[4096];int r;while((r=f.read(buf))!=-1)text.write(buf,0,r);
                    program=new String(text.toByteArray(),StandardCharsets.UTF_8);
                }
            }
            wave=new RuntimeShader(program);
            colors(rgb);wave.setFloatUniform("vSceneOffsetY",offset);
        }
        @Override public void colors(float[] rgb){
            for(int i=0;i<6;i++)wave.setFloatUniform(NAMES[i],rgb[3*i],rgb[3*i+1],rgb[3*i+2]);
            drawnAt=Float.NaN;
        }
        private int w,h;
        private void prepare(int width,int height,float t){
            if(w!=width||h!=height){wave.setFloatUniform("vScreenSize",width,height);w=width;h=height;}
            wave.setFloatUniform("vTime",t);
            wave.setFloatUniform("vDrift",(float)Math.sin(t*.73f),(float)Math.cos(t*.58f));
        }
        private void record(Canvas canvas,Paint pen,int width,int bottom){
            pen.setShader(wave);canvas.drawRect(0,0,width,bottom,pen);pen.setShader(null);
        }
        private RenderNode paintBand(RenderNode node,Paint pen,int left,int top,int right,int bottom){
            if(node==null){
                node=new RenderNode(top==0?"Wave light":"Wave floor");
                node.setUseCompositingLayer(true,null);
            }
            if(node.getLeft()!=left||node.getTop()!=top||node.getRight()!=right||node.getBottom()!=bottom)
                node.setPosition(left,top,right,bottom);
            RecordingCanvas layer=node.beginRecording(right-left,bottom-top);
            try{
                if(left!=0||top!=0)layer.translate(-left,-top);
                record(layer,pen,right,bottom);
            }finally{node.endRecording();}
            return node;
        }
        @Override public void paint(Canvas canvas,Paint pen,int width,int height,int viewport,float hiddenLeft,float t){
            // Only the diffuse field is low-frequency. Bound its fragment
            // count on high-density phones; all UI stays at native resolution.
            float scale=Math.min(240f/Math.min(width,height),552f/Math.max(width,height));
            if(scale>=.90f){drawnAt=Float.NaN;prepare(width,height,t);record(canvas,pen,width,viewport);return;}
            int rw=Math.max(1,Math.round(width*scale)),rh=Math.max(1,Math.round(height*scale));
            // In landscape the field is moved towards the left pane. Skip
            // its offscreen columns and the rows hidden below the tabs.
            // Leave a texel for filtering. Shader coordinates stay unchanged.
            int left=Math.max(0,(int)Math.floor(hiddenLeft*rw/width)-1);
            int bottom=Math.min(rh,(int)Math.ceil(viewport*rh/(double)height)+1);
            // In wave.agsl the time-dependent spot is exactly zero at
            // uv.y <= .36. Cache those rows at the original resolution.
            // Overlap by two texels and clip between them so bilinear
            // sampling sees identical neighbours on either side.
            int floor=(rh*64+99)/100;
            boolean split=bottom-floor>=16;
            int moving=split?floor+2:bottom;
            boolean dirty=w!=rw||h!=rh||Float.isNaN(drawnAt);
            boolean lower=split&&(dirty||ground==null||!ground.hasDisplayList()
                ||ground.getLeft()!=left||ground.getBottom()!=bottom);
            boolean upper=dirty||t!=drawnAt||field==null||!field.hasDisplayList()
                ||field.getLeft()!=left||field.getBottom()!=moving;
            if(upper||lower){
                prepare(rw,rh,t);
                if(upper)field=paintBand(field,pen,left,0,rw,moving);
                if(lower)ground=paintBand(ground,pen,left,floor,rw,bottom);
                drawnAt=t;
            }
            if(!split)ground=null;
            int save=canvas.save();
            canvas.scale(width/(float)rw,height/(float)rh);
            if(split){
                canvas.drawRenderNode(ground);
                canvas.clipRect(0,0,rw,floor+1);
            }
            canvas.drawRenderNode(field);
            canvas.restoreToCount(save);
        }
    }
    @Override protected void onSizeChanged(int w,int h,int ow,int oh){
        if(h<=0)return;
        Main host=(Main)getContext();
        windowTop=host.root.getPaddingTop();
        windowHeight=Math.max(h,host.root.getHeight());
        // The shader paints in full-window coordinates. Blend the last part
        // of the actual viewport into the tab colour, underneath the tiles.
        // Never darken their text or sample the system navigation inset.
        fadeTop=Math.max(0,h-Math.min(dp(112),h/3));
        foot=!login&&host.bottomTabs()>0&&h>fadeTop?new LinearGradient(0,fadeTop,0,h,
            new int[]{0x00030105,0x25030105,0x8c030105,0xe6030105,0xff030105,0xff030105},
            new float[]{0,.25f,.56f,.82f,.975f,1},Shader.TileMode.CLAMP):null;
        if(login&&windowHeight==h)windowTop=0;
        h=windowHeight;
        shade=oled?new LinearGradient(0,0,0,h,new int[]{0xff000000,0x14000000,0x28000000,0xff000000},
            new float[]{0,.23f,.35f,.56f},Shader.TileMode.CLAMP)
            :new LinearGradient(0,0,0,h,new int[]{0xbd030105,0x16030105,0x54030105,0x00030105},
            new float[]{0,.22f,.52f,1f},Shader.TileMode.CLAMP);
        headerBottom=windowTop+dp(102);
        header=new LinearGradient(0,0,0,headerBottom,new int[]{0xbe040107,0xa6040107,0x00040107},new float[]{0,.54f,1},Shader.TileMode.CLAMP);
        center=wide?Math.min(dp(600),w*.52f)*.5f:w*.5f;
        if(login&&w>=dp(540)&&w>h){
            int rail=w>=dp(600)&&h>=dp(300)?dp(88):0;
            center=rail+Math.min(dp(600),(w-rail)*.52f)*.5f;
        }
    }
    @Override protected void onDraw(Canvas c){
        int w=getWidth(),h=windowHeight;if(w<=0||h<=0)return;
        final int save=c.save();if(login)c.translate(0,-windowTop);
        long now=SystemClock.uptimeMillis();
        boolean enabled=motion&&ValueAnimator.areAnimatorsEnabled();
        float amount=1f;
        if(blendAt!=0){
            float d=enabled?Math.min(1f,(now-blendAt)/420f):1f;
            amount=d*d*(3-2*d);
            for(int i=0;i<tones.length;i++)tones[i]=from[i]+(target[i]-from[i])*amount;
            if(renderer!=null)renderer.colors(tones);
            if(d>=1){blendAt=0;previous=null;}
        }
        Main main=(Main)getContext();
        boolean moving=enabled&&(now<stillAt||blendAt!=0)&&main.active&&(login||main.waveSurface==this)
            &&isShown()&&hasWindowFocus()
            &&getWindowVisibility()==VISIBLE&&getLocalVisibleRect(visible);
        float time=enabled?((Math.min(stillAt,now)-origin)%6283185L)*.0005f:0;
        if(!tried&&Build.VERSION.SDK_INT>=33&&c.isHardwareAccelerated()){
            tried=true;
            try{renderer=new Gpu(getContext(),tones,login?-.11f:-.225f);}
            catch(Exception|LinkageError badShader){Journal.event("wave_fallback",1);}
        }
        boolean gpu=renderer!=null&&c.isHardwareAccelerated();
        if(!gpu||center!=w*.5f)c.drawColor(0xff030105);
        if(gpu){
            float left=w*.5f-center;
            c.save();c.translate(-left,0);renderer.paint(c,p,w,h,login?h:getHeight(),left,time);c.restore();
        }else{
            float scale=Math.min(dp(1050),Math.max(dp(440),Math.min(h*1.15f,w*1.8f)));
            float y=h*(login?.39f:.26f);
            if(glow==null)glow=new WaveGlow(target);
            float drift=(float)Math.sin(time*.73),turn=(float)Math.cos(time*.58);
            if(previous!=null)previous.draw(c,p,center,y,scale,drift,turn,255);
            glow.draw(c,p,center,y,scale,drift,turn,previous==null?255:Math.round(255*amount));
        }
        if(!gpu||oled){p.setShader(shade);c.drawRect(0,0,w,h,p);}
        if(!login){p.setShader(header);c.drawRect(0,0,w,headerBottom,p);}
        if(foot!=null){p.setShader(foot);c.drawRect(0,fadeTop,w,getHeight(),p);}
        p.setShader(null);c.restoreToCount(save);
        if(moving&&!scheduled){
            // Advance from vsync, not from the end of a costly draw. Skip
            // missed frames instead of accumulating work after a busy frame.
            scheduled=true;
            if(pacer.refreshDue(now)&&getDisplay()!=null)pacer.display(getDisplay().getRefreshRate());
            postOnAnimationDelayed(frame,pacer.delayMillis(getDrawingTime()*1_000_000L,System.nanoTime()));
        }else if(!moving)cancelFrame();
    }
    private void cancelFrame(){
        if(scheduled)removeCallbacks(frame);
        scheduled=false;
    }
    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        if(focus){pacer.reset(getDisplay()==null?60:getDisplay().getRefreshRate());invalidate();}
        else cancelFrame();
    }
    @Override public void onVisibilityAggregated(boolean visible){
        super.onVisibilityAggregated(visible);
        if(visible){pacer.reset(getDisplay()==null?60:getDisplay().getRefreshRate());invalidate();}
        else cancelFrame();
    }
    @Override protected void onDetachedFromWindow(){cancelFrame();super.onDetachedFromWindow();}
}
