package app.local.yandexmusicbld;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import static app.local.yandexmusicbld.Core.*;

/** Alpha mark and matrix numerals over the RS update wave. */
final class RsUpdateHero extends Art implements ReleaseImages.Target {
    private Bitmap digits,wave,logo;
    private long readyAt;
    private float artAlpha=1f;
    boolean loaded(){return digits!=null&&wave!=null&&logo!=null;}
    @Override public void images(ReleaseImages value){
        digits=value.digits;wave=value.wave;logo=value.logo;
        if(isLaidOut()&&isShown()&&RsStrip.effects())readyAt=SystemClock.uptimeMillis();
        invalidate();
    }
    private static final int CREAM=0xfffffaec,GOLD=0xffffe700,MINT=0xff64f5ac;
    private static final ColorFilter GOLD_INK=new PorterDuffColorFilter(GOLD,PorterDuff.Mode.SRC_IN);
    private static final ColorFilter MINT_INK=new PorterDuffColorFilter(MINT,PorterDuff.Mode.SRC_IN);
    // Keep the reflections and shadows of the original metal mark.
    private static final ColorFilter GOLD_METAL=new ColorMatrixColorFilter(new float[]{
        1,0,0,0,0, .86f,.14f,0,0,0, .03f,.97f,0,0,0, 0,0,0,1,0});
    private static final ColorFilter MINT_METAL=new ColorMatrixColorFilter(new float[]{
        .34f,.66f,0,0,0, 1,0,0,0,0, .61f,.39f,0,0,0, 0,0,0,1,0});
    private final Paint brush=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG|Paint.DITHER_FLAG);
    private final Rect src=new Rect();
    private final RectF dst=new RectF();
    private final Path sign=new Path();
    private final Runnable redraw=this::invalidate;
    private static final int[] MASK={0xaa000000,0x20000000,0x00000000,0x04000000,0x86000000,0xfa000000,0xff000000};
    private static final float[] STOPS={0,.20f,.43f,.60f,.78f,.98f,1};
    private final Shader mask=new LinearGradient(0,0,0,1,MASK,STOPS,Shader.TileMode.CLAMP);
    // Ease into the paper background without a thin grey seam below
    // the status pill. The version itself stays on the dark image.
    private final Shader morning=new LinearGradient(0,0,0,1,
        new int[]{0x00fff2f5,0x0dfce6f3,0x3bf7e5ef,0x90fff0f8,0xe6fffbff,0xffffffff},
        new float[]{.66f,.73f,.80f,.875f,.955f,1},Shader.TileMode.CLAMP);
    private final Shader red=glow(0x4dff5425,0xff4d1f),pink=glow(0x6bff2b96,0xff1a8b),dark=glow(0xad190619,0x100113),spark=glow(0x75ff9026,0xff9026);
    private final boolean moving,oled;
    private final int delay;
    private int scroll,highlight,top;
    void topInset(int pixels){top=pixels;}
    private static Shader glow(int color,int edge){return new RadialGradient(0,0,1,color,edge,Shader.TileMode.CLAMP);}
    RsUpdateHero(Context c){
        super(c,"updateArt",0,0);
        ReleaseImages.request(this,true);
        oled=on("amoled");moving=RsStrip.animationsAllowed()&&on("motion");
        delay=on("limit")?Math.max(0,1000/Math.max(15,number("fps",30))-7):0;
        brush.setTypeface(type(650));
    }
    @Override void badge(String target,String hint,boolean upgrade){
        super.badge(target,hint,upgrade);
        highlight=version.lastIndexOf('.')+1;
    }
    void position(int y){if(scroll!=y){scroll=y;invalidate();}}
    private static float unit(float x){return Math.max(0,Math.min(x,1));}
    private static float ramp(float x,float ms){return x*x*x*(1-x/(2*ms))/(ms*ms);}
    private void glyph(Canvas c,int digit,float size,float x,float y,float distance,boolean blur,boolean miniature){
        int columns=miniature?4:blur?2:1,base=miniature?2200:blur?1760:0;
        int sx=digit%columns*(128/columns),sy=base+digit/columns*(176/columns);
        src.set(sx,sy,sx+128/columns,sy+176/columns);
        float offset=y+size*distance*.94f;
        float radius=size*(1-.43f*distance*distance)*.5f;
        dst.set(x,offset-radius,x+size*.71f,offset+radius);
        brush.setAlpha(Math.round(255*artAlpha*(1-unit((Math.abs(distance)-.26f)/.61f))));
        c.drawBitmap(digits,src,dst,brush);brush.setAlpha(255);
    }
    private void drum(Canvas c,int lane,int target,float x,float y,float size,float t,float wait){
        lane=Math.min(2,lane);
        float period=lane==0?449:lane==1?314:414,brake=270+lane*48;
        float cycles=(lane==0?1:2)+(float)Math.ceil(wait/period);
        float pos=Math.max(0,t-30*lane),left=Math.max(0,cycles*period+(96+brake)/2-pos);
        float travel=pos<96?ramp(pos,96)*10/period:left<brake?cycles*10-ramp(left,brake)*10/period:(pos-48)*10/period;
        int digit=(target+10-(int)travel%10)%10;
        float shift=travel-(int)travel;
        boolean blur=pos>48&&left>brake*.46f;
        c.save();c.clipRect(x,y-size*.5f,x+.71f*size,y+size*.5f);
        boolean small=size<dp(38);
        glyph(c,digit,size,x,y,shift,blur,small);
        if(shift>.12f)glyph(c,(digit+9)%10,size,x,y,shift-1,blur,small);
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
        float amount=readyAt==0||!animate?1:unit((now-readyAt)/205f);
        artAlpha=amount*amount*(3-2*amount);
        long wait=Math.max(0,(Updates.checking?now:Updates.spinEnd)-check-220);
        long elapsed=now-check,tail=(wait+413)/414*414;
        boolean spin=animate&&check>0&&elapsed>=0&&elapsed-tail<1360;
        boolean intro=animate&&!spin&&now-start<780&&check==0;
        boolean looking=Updates.checking||spin&&elapsed-tail<=1150&&!Updates.failed;
        float phase=spin?unit(elapsed/(1360f+tail)):intro?unit((now-start)/780f):1;
        float glide=1-(1-phase)*(1-phase);
        float move=spin?(float)Math.sin(glide*2*Math.PI):(glide-1)*.75f;
        float collapse=unit((float)scroll/Math.max(1,expanded-dp(64))),shrink=collapse*collapse*(3-2*collapse);
        float h=top+expanded+(dp(64)-expanded)*collapse;
        c.save();c.clipRect(0,0,w,h);c.drawColor(Color.BLACK);
        if(wave!=null){
            float origin=-w*.21f*(.50f-.275f*move);
            brush.setAlpha(Math.round(255*artAlpha));
            dst.set(origin,0,origin+w*1.21f,h);c.drawBitmap(wave,null,dst,brush);brush.setAlpha(255);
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
        // Lay out inside the visible height, not the original view bounds.
        // The toolbar text ends at 44 dp. Keep the compact mark below it.
        float height=h-top;
        float footer=Math.min(dp(44),Math.max(0,height-dp(64)));
        float room=Math.max(1,height-dp(48)-footer);
        float cy=top+dp(44)+room*.5f;
        float mark=1.04f;
        float width=(version.length()-2)*.71f+2*.18f;
        float size=Math.max(1,Math.min(Math.min(dp(140),room),(w-dp(28))/(mark+width)));
        float x=(w-(mark+width)*size)*.5f;
        if(logo!=null){
            float edge=size*.95f;
            dst.set(x,cy-edge*.5f,x+edge,cy+edge*.5f);
            brush.setColorFilter(available?MINT_METAL:GOLD_METAL);
            brush.setAlpha(Math.round(255*artAlpha));
            c.drawBitmap(logo,null,dst,brush);
            brush.setColorFilter(null);brush.setAlpha(255);
        }
        if(logo==null||artAlpha<1){
            brush.setTextSize(size);brush.setColor(available?MINT:GOLD);
            brush.setAlpha(logo==null?255:Math.round(255*(1-artAlpha)));
            c.drawText("α",x+(mark*size-brush.measureText("α"))*.5f,cy-(brush.ascent()+brush.descent())*.5f,brush);
            brush.setAlpha(255);
        }
        x+=mark*size;
        {
            for(int i=0,lane=0;i<version.length();i++){
                char ch=version.charAt(i);
                if(ch=='.'){brush.setColor(CREAM);c.drawCircle(x+size*.09f,cy+.296f*size,size*.071f,brush);x+=size*.18f;continue;}
                if(digits==null||artAlpha<1){
                    brush.setTextSize(size*1.12f);
                    brush.setColor(i==highlight?(available?MINT:GOLD):CREAM);
                    brush.setAlpha(digits==null?255:Math.round(255*(1-artAlpha)));
                    float advance=brush.measureText(version,i,i+1);
                    c.drawText(version,i,i+1,x+(size*.71f-advance)*.5f,cy-(brush.ascent()+brush.descent())*.5f,brush);
                    brush.setAlpha(255);
                }
                if(digits!=null){
                    if(i==highlight)brush.setColorFilter(available?MINT_INK:GOLD_INK);
                    drum(c,lane++,ch-'0',x,cy,size,spin?elapsed:0,wait);
                }
                x+=size*.71f;
            }
            brush.setColorFilter(null);
        }
        float opacity=unit((height-dp(108))/dp(36));
        if(opacity>0){
            String label=looking?"Проверяем обновления…":status;
            boolean icon=!looking&&!Updates.failed&&!Updates.staging&&(available||Updates.checked);
            float line=h-dp(29);
            brush.setTextSize(expanded<dp(184)?dp(14):dp(16));
            float max=w-dp(icon?58:32),tw=brush.measureText(label);
            if(tw>max){brush.setTextSize(brush.getTextSize()*max/tw);tw=brush.measureText(label);}
            float left=(w-tw-(icon?dp(26):0))*.5f;
            if(light){
                // The paper-coloured edge passes directly behind this line.
                brush.setStyle(Paint.Style.FILL);brush.setColor(0xff17141e);
                brush.setAlpha(Math.round(225*opacity));
                c.drawRoundRect(left-dp(10),line-dp(15),w-left+dp(10),line+dp(15),dp(15),dp(15),brush);
            }
            if(icon){
                c.save();c.translate(left,line-dp(9));c.scale(dp(18)/20f,dp(18)/20f);
                brush.setColor(available?MINT:GOLD);brush.setAlpha(Math.round(255*opacity));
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
        if((spin||intro||artAlpha<1)&&hasWindowFocus()){removeCallbacks(redraw);postOnAnimationDelayed(redraw,delay);}
    }
    @Override public void onWindowFocusChanged(boolean focus){super.onWindowFocusChanged(focus);if(focus)invalidate();else removeCallbacks(redraw);}
    @Override protected void onDetachedFromWindow(){removeCallbacks(redraw);super.onDetachedFromWindow();}
}
