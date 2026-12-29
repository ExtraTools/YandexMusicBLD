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
 * field function as RS. Software canvases use the first-frame gradients. */
final class WaveSurface extends View {
    private static final long ORIGIN=SystemClock.uptimeMillis();
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect visible=new Rect();
    private final boolean login,wide,motion,oled;
    private static long firstIdle;
    private long stillAt,origin;
    private boolean running;
    private int windowTop,windowHeight;
    void transport(){
        long now=SystemClock.uptimeMillis();
        boolean playing=Playback.playing();
        if(playing){firstIdle=0;if(!running)origin+=Math.max(0,now-stillAt);}
        else if(firstIdle==0||running)firstIdle=now;
        running=playing;
        stillAt=running?Long.MAX_VALUE:firstIdle+4000;
        invalidate();
    }
    private final int interval;
    private final float[] tones=new float[18];
    private final Runnable frame=this::invalidate;
    private final Shader orange=new RadialGradient(0,0,1,
        new int[]{0xffed743e,0xffa11b49,0x94450d32,0x00220917},new float[]{0,.24f/.7f,.46f/.7f,1},Shader.TileMode.CLAMP);
    private final Shader violet=new RadialGradient(0,0,1,
        new int[]{0xde7d31ec,0x6b681dd9,0x004f13ed},new float[]{0,.28f/.67f,1},Shader.TileMode.CLAMP);
    private Shader shade,header;
    private Renderer renderer;
    private boolean tried;
    private interface Renderer {void paint(Canvas canvas,Paint pen,int width,int height,float t);}
    WaveSurface(Context ctx,boolean login,boolean wide){
        super(ctx);this.login=login;this.wide=wide;
        oled=on("amoled");
        motion=!oled&&on("motion")&&(!on("eco")||on("saveMotion"));
        int fps=on("limit")?Math.max(15,Math.min(240,number("fps",30))):30;
        interval=Math.max(0,1000/fps-6);
        Track song=login?null:current();
        int hue=-1;
        if(song!=null&&!song.look(1).isEmpty())try{
            hue=Math.round(Float.parseFloat(song.look(1)));
        }catch(NumberFormatException ignored){}
        String[] shades=call("waveColors","hue",Math.max(0,hue),"known",hue>=0?1:0,
            "seed",song==null?0:song.id.hashCode()&0x7fffffff).split(" ");
        int[] values=new int[6];
        for(int i=0;i<6;i++)values[i]=Integer.parseInt(shades[i]);
        origin=ORIGIN;stillAt=Long.MAX_VALUE;transport();
        float[] hsv={0,1,1};
        for(int i=0;i<values.length;i++){
            hsv[0]=values[i];
            int c=Color.HSVToColor(hsv);
            tones[3*i]=Color.red(c)/255f;tones[3*i+1]=Color.green(c)/255f;tones[3*i+2]=Color.blue(c)/255f;
        }
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }
    static boolean testGpu(Context c){
        if(Build.VERSION.SDK_INT<33)return false;
        try{new Gpu(c,new float[18],-.225f);return true;}
        catch(Exception|LinkageError badShader){return false;}
    }
    // Keep references to RuntimeShader entirely in the API 33 class.
    @android.annotation.TargetApi(33)
    private static final class Gpu implements Renderer {
        private final RuntimeShader wave;
        private static String program;
        Gpu(Context ctx,float[] rgb,float offset)throws IOException{
            if(program==null){
                try(InputStream f=ctx.getAssets().open("wave.agsl");ByteArrayOutputStream text=new ByteArrayOutputStream()){
                    byte[] buf=new byte[4096];int r;while((r=f.read(buf))!=-1)text.write(buf,0,r);
                    program=new String(text.toByteArray(),StandardCharsets.UTF_8);
                }
            }
            wave=new RuntimeShader(program);
            for(int i=0;i<6;i++)wave.setFloatUniform("color"+i,rgb[3*i],rgb[3*i+1],rgb[3*i+2]);
            wave.setFloatUniform("vSceneOffsetY",offset);
        }
        private int w,h;
        @Override public void paint(Canvas canvas,Paint pen,int width,int height,float t){
            if(w!=width||h!=height){wave.setFloatUniform("vScreenSize",width,height);w=width;h=height;}
            wave.setFloatUniform("vTime",t);
            pen.setShader(wave);canvas.drawRect(0,0,width,height,pen);pen.setShader(null);
        }
    }
    @Override protected void onSizeChanged(int w,int h,int ow,int oh){
        if(h<=0)return;
        Main host=(Main)getContext();
        windowTop=host.root.getPaddingTop();
        windowHeight=Math.max(h,host.root.getHeight());
        if(login&&windowHeight==h)windowTop=0;
        h=windowHeight;
        shade=oled?new LinearGradient(0,0,0,h,new int[]{0xff000000,0x14000000,0x28000000,0xff000000},
            new float[]{0,.23f,.35f,.56f},Shader.TileMode.CLAMP)
            :new LinearGradient(0,0,0,h,new int[]{0xbd030105,0x16030105,0x54030105,0x00030105},
            new float[]{0,.22f,.52f,1f},Shader.TileMode.CLAMP);
        header=new LinearGradient(0,0,0,windowTop+dp(102),new int[]{0xbe040107,0xa6040107,0x00040107},new float[]{0,.54f,1},Shader.TileMode.CLAMP);
    }
    @Override protected void onDraw(Canvas c){
        int w=getWidth(),h=windowHeight;if(w<=0||h<=0)return;
        final int save=c.save();if(login)c.translate(0,-windowTop);
        long now=SystemClock.uptimeMillis();
        boolean enabled=motion&&ValueAnimator.areAnimatorsEnabled();
        boolean moving=enabled&&now<stillAt&&isShown()&&hasWindowFocus()&&getWindowVisibility()==VISIBLE&&getLocalVisibleRect(visible);
        float time=enabled?((Math.min(stillAt,now)-origin)%6283185L)*.0005f:0;
        c.drawColor(0xff030105);
        float center=wide?Math.min(dp(600),w*.52f)*.5f:w*.5f;
        if(login&&w>=dp(540)&&w>h){
            int rail=w>=dp(600)&&h>=dp(300)?dp(88):0;
            center=rail+Math.min(dp(600),(w-rail)*.52f)*.5f;
        }
        if(!tried&&Build.VERSION.SDK_INT>=33&&c.isHardwareAccelerated()){
            tried=true;
            try{renderer=new Gpu(getContext(),tones,login?-.11f:-.225f);}
            catch(Exception|LinkageError badShader){Journal.event("wave_fallback",1);}
        }
        boolean gpu=renderer!=null&&c.isHardwareAccelerated();
        if(gpu){
            c.save();c.translate(center-w*.5f,0);renderer.paint(c,p,w,h,time);c.restore();
        }else{
            float scale=Math.min(dp(1050),Math.max(dp(440),Math.min(h*1.15f,w*1.8f)));
            float y=h*(login?.39f:.26f);
            float drift=(float)Math.sin(time*.73),turn=(float)Math.cos(time*.58);
            drawGlow(c,orange,center-scale*(.04f-.042f*drift),y+scale*.035f*(turn-1),scale*.49497475f,scale*.43557778f);
            drawGlow(c,violet,center+scale*(.0896f+.038f*(turn-1)),y+scale*(.0075f-.042f*drift),scale*.3032074f,scale*.3553212f);
        }
        if(!gpu||oled){p.setShader(shade);c.drawRect(0,0,w,h,p);}
        if(!login){p.setShader(header);c.drawRect(0,0,w,windowTop+dp(102),p);}
        p.setShader(null);c.restoreToCount(save);
        if(moving){removeCallbacks(frame);postOnAnimationDelayed(frame,interval);}
    }
    private void drawGlow(Canvas c,Shader shader,float x,float y,float a,float b){
        c.save();c.translate(x,y);c.scale(a,b);p.setShader(shader);c.drawCircle(0,0,1,p);c.restore();p.setShader(null);
    }
    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);if(focus)invalidate();else removeCallbacks(frame);
    }
    @Override protected void onDetachedFromWindow(){removeCallbacks(frame);super.onDetachedFromWindow();}
}
