package app.local.yandexmusicbld;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;

/** Shared RS WaveGlow for the account and liked tracks. The short entrance
 * animation terminates; a stationary page does not keep a frame timer. */
final class RsGlow extends View {
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.DITHER_FLAG);
    private final boolean reverse,oled,animate;
    private float phase;
    private ValueAnimator animator;
    private Shader foundation;
    private final Shader pink=new RadialGradient(0,0,1,
        new int[]{0xffff2e67,0xffea185b,0xacae104f,0x00870b76},
        new float[]{0,.17f,.29f,.55f},Shader.TileMode.CLAMP);
    private final Shader lilac=new RadialGradient(0,0,1,
        new int[]{0xffc5b2ff,0xff803cff,0xc2db1fe7,0x007112cd},
        new float[]{0,.09f,.19f,.38f},Shader.TileMode.CLAMP);
    private final Shader gold=new RadialGradient(0,0,1,
        new int[]{0xfffff7aa,0xffffe815,0xffff8b12,0x7dff4901,0x00fa4500},
        new float[]{0,.07f,.16f,.28f,.41f},Shader.TileMode.CLAMP);
    RsGlow(Context ctx,boolean flip){
        super(ctx);reverse=flip;oled=on("amoled");
        animate=!oled&&on("motion")&&(!on("eco")||on("saveMotion"))&&ValueAnimator.areAnimatorsEnabled();
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setDuplicateParentStateEnabled(true);
        phase=animate?0:1;
    }
    private void run(float target,int duration){
        if(!animate||!isAttachedToWindow())return;
        if(animator!=null)animator.cancel();
        if(target==phase)return;
        animator=ValueAnimator.ofFloat(phase,target);
        animator.setDuration(duration);animator.setInterpolator(new DecelerateInterpolator());
        animator.addUpdateListener(a->{phase=(float)a.getAnimatedValue();invalidate();});
        animator.start();
    }
    @Override protected void onAttachedToWindow(){super.onAttachedToWindow();run(1,1120);}
    @Override protected void onDetachedFromWindow(){if(animator!=null)animator.cancel();super.onDetachedFromWindow();}
    @Override protected void drawableStateChanged(){
        super.drawableStateChanged();boolean pressed=false;
        for(int attr:getDrawableState())if(attr==android.R.attr.state_pressed)pressed=true;
        run(pressed?0:1,pressed?140:1120);
    }
    @Override protected void onSizeChanged(int w,int h,int ow,int oh){
        if(w>0)foundation=new LinearGradient(0,0,w,0,
            new int[]{oled?0xff000000:0xff121118,0x880c0814,0x0011041e},new float[]{.16f,.56f,.81f},Shader.TileMode.CLAMP);
    }
    private void shine(Canvas c,Shader shade,float x,float y,float a,float b){
        c.save();c.translate(x,y);c.scale(a,b);p.setShader(shade);c.drawRect(-1,-1,1,1,p);c.restore();
    }
    @Override protected void onDraw(Canvas c){
        float w=getWidth(),h=getHeight();if(w<=0||h<=0)return;
        c.drawColor(oled?Color.BLACK:0xff121118);
        shine(c,pink,w*(.97f-phase*.11f),h*.65f,w*1.52f,h*1.21f);
        shine(c,lilac,w*(.72f+phase*.22f),h*(reverse?.13f:1.08f),w,w);
        shine(c,gold,w*(1.01f-phase*.21f),h*(reverse?.96f:.04f),w*.85f,w*.85f);
        p.setShader(foundation);c.drawRect(0,0,w,h,p);p.setShader(null);
        if(oled)c.drawColor(0x70000000);
    }
}
