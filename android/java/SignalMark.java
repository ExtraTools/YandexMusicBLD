package app.local.yandexmusicbld;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** The five proportional bars in the format badge, not the radio tab icon. */
final class SignalMark extends View {
    private static final float[] HEIGHT={.26f,.62f,1,.48f,.76f};
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean dynamic;
    private PaintTick repaint;
    SignalMark(Context context,int tint){this(context,tint,false);}
    SignalMark(Context context,int tint,boolean pulse){super(context);dynamic=pulse&&Core.on("motion")&&RsStrip.animationsAllowed();paint.setColor(tint);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);}
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(dynamic&&focused)invalidate();else if(repaint!=null)repaint.cancel();
    }
    @Override protected void onDraw(Canvas canvas){
        float w=getWidth(),h=getHeight(),r=w*.06f;
        boolean active=dynamic&&hasWindowFocus()&&Playback.playing()&&isShown()&&getWindowVisibility()==VISIBLE;
        for(int i=0;i<HEIGHT.length;i++){
            float bar=HEIGHT[i];
            if(active)bar=.18f+bar*.43f+.37f*(float)(.5+.5*Math.sin(getDrawingTime()*.012+i*2.7));
            float x=i*w*.22f,y=(1-bar)*h*.5f;
            canvas.drawRoundRect(x,y,x+2*r,h-y,r,r,paint);
        }
        if(active){
            if(repaint==null)repaint=new PaintTick(this);
            repaint.request(65);
        }else if(repaint!=null)repaint.cancel();
    }
}
