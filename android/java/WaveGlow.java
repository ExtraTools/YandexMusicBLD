package app.local.yandexmusicbld;

import android.graphics.*;

/** Lightweight fallback for Canvas and pre-AGSL devices. A palette lives for
 * one track. Only the local transforms and opacity change between frames. */
final class WaveGlow {
    private final Shader body,edge,light;
    private static int tone(float[] colors,int slot,int alpha){
        int i=slot*3;
        return Color.argb(alpha,Math.round(colors[i]*235),Math.round(colors[i+1]*235),Math.round(colors[i+2]*235));
    }
    WaveGlow(float[] colors){
        body=new RadialGradient(0,0,1,
            new int[]{tone(colors,5,255),tone(colors,3,242),tone(colors,4,124),tone(colors,4,0)},
            new float[]{0,.37f,.61f,1},Shader.TileMode.CLAMP);
        edge=new RadialGradient(0,0,1,
            new int[]{tone(colors,0,226),tone(colors,1,145),tone(colors,1,0)},
            new float[]{0,.54f,1},Shader.TileMode.CLAMP);
        light=new RadialGradient(0,0,1,
            new int[]{tone(colors,2,245),tone(colors,5,212),tone(colors,0,36),tone(colors,0,0)},
            new float[]{0,.44f,.83f,1},Shader.TileMode.CLAMP);
    }
    private static void spot(Canvas c,Paint p,Shader color,float x,float y,float w,float h,float angle){
        int save=c.save();
        c.translate(x,y);c.rotate(angle);c.scale(w,h);
        p.setShader(color);c.drawCircle(0,0,1,p);
        c.restoreToCount(save);
    }
    void draw(Canvas c,Paint p,float cx,float cy,float radius,float shift,float turn,int alpha){
        if(alpha<=0)return;
        int save=c.save();
        c.translate(cx,cy);c.scale(radius,radius);
        p.setAlpha(alpha);
        spot(c,p,body,-.043f+.052f*shift,.026f*turn,.44f,.352f,18*turn);
        spot(c,p,edge,.077f+.063f*turn,-.034f-.058f*shift,.31f,.244f,-42*shift);
        spot(c,p,light,.053f*turn,.027f+.05f*shift,.264f,.149f+.024f*turn,33*shift-16);
        p.setShader(null);p.setAlpha(255);
        c.restoreToCount(save);
    }
}
