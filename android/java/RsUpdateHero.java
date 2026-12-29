package app.local.yandexmusicbld;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.View;
import java.io.*;
import static app.local.yandexmusicbld.Core.*;

/** Android drawing of shared/ui/update.slint. Reuses RS's digit atlas, its
 * blurred strip and the small solid digits used when the header collapses. */
final class RsUpdateHero extends Art {
    private static Bitmap digits,wave;
    private static final int CREAM=0xfffffaec,MINT=0xff64f5ac;
    private final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG|Paint.DITHER_FLAG);
    private final Rect src=new Rect();
    private final RectF dst=new RectF();
    private final Path sign=new Path();
    private final Runnable redraw=this::invalidate;
    private static final int[] MASK={0xaa000000,0x20000000,0x00000000,0x04000000,0x86000000,0xfa000000,0xff000000};
    private static final float[] STOPS={0,.20f,.43f,.60f,.78f,.98f,1};
    private final Shader mask=new LinearGradient(0,0,0,1,MASK,STOPS,Shader.TileMode.CLAMP);
    private final Shader morning=new LinearGradient(0,0,0,1,new int[]{0x00ffffff,0x29ffffff,0xffffffff},new float[]{.76f,.83f,1},Shader.TileMode.CLAMP);
    private final Shader red=glow(0x4dff5425,0xff4d1f),pink=glow(0x6bff2b96,0xff1a8b),dark=glow(0xad190619,0x100113),spark=glow(0x75ff9026,0xff9026);
    private final boolean moving,oled,introEnabled;
    private final int delay;
    private int scroll,highlight,top;
    void topInset(int pixels){top=pixels;}
    private static Shader glow(int color,int edge){return new RadialGradient(0,0,1,color,edge,Shader.TileMode.CLAMP);}
    RsUpdateHero(Context c){
        super(c,"updateArt",0,0);
        if(digits==null)digits=asset(c,"update-digits.png");
        if(wave==null)wave=asset(c,"update-wave.png");
        oled=on("amoled");moving=RsStrip.animationsAllowed();introEnabled=on("motion");
        delay=on("limit")?Math.max(0,1000/Math.max(15,number("fps",30))-7):0;
        brush.setTypeface(type(650));
    }
    static Bitmap asset(Context c,String key){
        try(InputStream stream=c.getAssets().open(key)){
            BitmapFactory.Options options=new BitmapFactory.Options();
            options.inScaled=false;return BitmapFactory.decodeStream(stream,null,options);
        }catch(IOException missing){return null;}
    }
    @Override void badge(String target,String hint,boolean upgrade){
        super.badge(target,hint,upgrade);
        highlight=version.lastIndexOf('.')+1;
    }
    void position(int y){if(scroll!=y){scroll=y;invalidate();}}
    private static float unit(float x){return Math.max(0,Math.min(x,1));}
    private static float ramp(float x,float ms){return x*x*x*(1-x/(2*ms))/(ms*ms);}
    private void glyph(Canvas c,int digit,int tone,float size,float x,float y,float distance,boolean blur,boolean miniature,float alpha){
        int columns=miniature?4:blur?2:1,base=miniature?2200:blur?1760:0;
        int sx=tone*128+digit%columns*(128/columns),sy=base+digit/columns*(176/columns);
        src.set(sx,sy,sx+128/columns,sy+176/columns);
        float offset=y+size*distance*.94f;
        float radius=size*(1-.43f*distance*distance)*.5f;
        dst.set(x,offset-radius,x+size*.71f,offset+radius);
        brush.setAlpha(Math.round(alpha*255*(1-unit((Math.abs(distance)-.26f)/.61f))));
        c.drawBitmap(digits,src,dst,brush);brush.setAlpha(255);
    }
    private void drum(Canvas c,int lane,int target,int tone,float x,float y,float size,float t,float wait,float fill){
        lane=Math.min(2,lane);
        float period=lane==0?449:lane==1?314:414,brake=270+lane*48;
        float cycles=(lane==0?1:2)+(float)Math.ceil(wait/period);
        float pos=Math.max(0,t-30*lane),left=Math.max(0,cycles*period+(96+brake)/2-pos);
        float travel=pos<96?ramp(pos,96)*10/period:left<brake?cycles*10-ramp(left,brake)*10/period:(pos-48)*10/period;
        int digit=(target+10-(int)travel%10)%10;
        float shift=travel-(int)travel;
        boolean blur=pos>48&&left>brake*.46f;
        c.save();c.clipRect(x,y-size*.5f,x+.71f*size,y+size*.5f);
        glyph(c,digit,tone,size,x,y,shift,blur,size<dp(30),1);
        if(tone>0&&fill>0)glyph(c,digit,tone,size,x,y,0,false,true,fill);
        if(shift>.12f)glyph(c,(digit+9)%10,tone,size,x,y,shift-1,blur,size<dp(30),1);
        c.restore();
    }
    private void shade(Canvas c,Shader shade,float x,float y,float a,float b,float opacity){
        c.save();c.translate(x,y);c.scale(a,b);
        brush.setShader(shade);brush.setAlpha(Math.round(255*opacity));c.drawRect(-1,-1,1,1,brush);
        brush.setShader(null);brush.setAlpha(255);c.restore();
    }
    @Override protected void onDraw(Canvas c){
        int w=getWidth(),expanded=getHeight()-top;if(w<1||expanded<1)return;
        long now=SystemClock.uptimeMillis();
        boolean animate=moving&&ValueAnimator.areAnimatorsEnabled()&&isShown()&&getWindowVisibility()==VISIBLE;
        long wait=Math.max(0,(Updates.checking?now:Updates.spinEnd)-check-220);
        long elapsed=now-check,tail=(wait+413)/414*414;
        boolean spin=animate&&check>0&&elapsed>=0&&elapsed-tail<1360;
        boolean intro=animate&&introEnabled&&!spin&&now-start<780&&check==0;
        boolean looking=Updates.checking||spin&&elapsed-tail<=1150&&!Updates.failed;
        float phase=spin?unit(elapsed/(1360f+tail)):intro?unit((now-start)/780f):1;
        float glide=1-(1-phase)*(1-phase);
        float move=spin?(float)Math.sin(glide*2*Math.PI):(glide-1)*.75f;
        float collapse=unit((float)scroll/Math.max(1,expanded-dp(64))),shrink=collapse*collapse*(3-2*collapse);
        float h=top+expanded+(dp(64)-expanded)*collapse;
        c.save();c.clipRect(0,0,w,h);c.drawColor(Color.BLACK);
        if(wave!=null){
            float origin=-w*.21f*(.50f-.275f*move);
            dst.set(origin,0,origin+w*1.21f,h);c.drawBitmap(wave,null,dst,brush);
        }
        shade(c,red,.05f*w,.32f*h,.49f*RsGlow.axis(w,.05f*w),.49f*RsGlow.axis(h,.32f*h),1);
        shade(c,pink,.94f*w,.28f*h,.5f*RsGlow.axis(w,.94f*w),.5f*RsGlow.axis(h,.28f*h),1);
        if(spin){
            float shine=(float)Math.sin(phase*Math.PI);
            shade(c,spark,w*(glide+.005f),h*(.465f+.18f*shine),w*.25668f,h*.31268f,shine);
        }
        shade(c,mask,0,0,w,h,1);
        shade(c,dark,w*.5f,h*.54f,.55f*RsGlow.axis(w,.5f*w),.55f*RsGlow.axis(h,.54f*h),1);
        c.drawARGB(Math.round(255*((oled?.17f:0)+shrink*.44f)),0,0,0);
        if(light)shade(c,morning,0,0,w,h,1);
        float large=Math.min(Math.min(dp(120),Math.max(dp(42),(expanded-dp(64))*.66f)),(w-dp(36))/Math.max(1.67f,version.length()*.71f-.46f));
        float size=large+(dp(16)-large)*shrink;
        float cy=top+(expanded*.493f+dp(6))*(1-shrink)+dp(46)*shrink;
        float width=0;
        for(int i=0;i<version.length();i++)width+=version.charAt(i)=='.'?.25f:.71f;
        float x=(w-width*size)*.5f;
        if(digits!=null){
            for(int i=0,lane=0;i<version.length();i++){
                char ch=version.charAt(i);
                if(ch=='.'){brush.setColor(CREAM);c.drawCircle(x+size*.125f,cy+.30f*size,size*.07f,brush);x+=size*.25f;continue;}
                drum(c,lane++,ch-'0',i<highlight?0:available?2:1,x,cy,size,spin?elapsed:0,wait,intro?1-glide:0);
                x+=size*.71f;
            }
        }else{
            brush.setColor(CREAM);brush.setTextSize(size*.84f);
            c.drawText(version,(w-brush.measureText(version))*.5f,cy-(brush.ascent()+brush.descent())*.5f,brush);
        }
        float opacity=1-unit(shrink*3.2f);
        if(opacity>0){
            String label=looking?"Проверяем обновления…":status;
            boolean icon=!looking&&!Updates.failed&&!Updates.staging&&(available||Updates.checked);
            float line=top+expanded*.793f-shrink*dp(130);
            brush.setTextSize(expanded<dp(184)?dp(14):dp(16));
            float max=w-dp(icon?58:32),tw=brush.measureText(label);
            if(tw>max){brush.setTextSize(brush.getTextSize()*max/tw);tw=brush.measureText(label);}
            float left=(w-tw-(icon?dp(26):0))*.5f;
            if(icon){
                c.save();c.translate(left,line-dp(9));c.scale(dp(18)/20f,dp(18)/20f);
                brush.setColor(available?MINT:ACCENT);brush.setAlpha(Math.round(255*opacity));
                brush.setStyle(Paint.Style.STROKE);brush.setStrokeCap(Paint.Cap.ROUND);
                brush.setStrokeJoin(Paint.Join.ROUND);brush.setStrokeWidth(2.6f);sign.rewind();
                if(available){sign.moveTo(10,2);sign.lineTo(10,13);sign.moveTo(4,8);sign.lineTo(10,14);sign.lineTo(16,8);
                    sign.moveTo(3,18);sign.lineTo(17,18);}
                else{sign.moveTo(3,10);sign.lineTo(8,15);sign.lineTo(17,5);}
                c.drawPath(sign,brush);brush.setStyle(Paint.Style.FILL);c.restore();left+=dp(26);
            }
            brush.setColor(Updates.failed?0xffffd8cf:looking?WHITE:available?0xffafffd0:Updates.checked?0xfffff4b8:WHITE);
            brush.setAlpha(Math.round(255*opacity));c.drawText(label,left,line-(brush.ascent()+brush.descent())*.5f,brush);brush.setAlpha(255);
        }
        c.restore();
        if((spin||intro)&&hasWindowFocus()){removeCallbacks(redraw);postOnAnimationDelayed(redraw,delay);}
    }
    @Override public void onWindowFocusChanged(boolean focus){super.onWindowFocusChanged(focus);if(focus)invalidate();else removeCallbacks(redraw);}
    @Override protected void onDetachedFromWindow(){removeCallbacks(redraw);super.onDetachedFromWindow();}
}
