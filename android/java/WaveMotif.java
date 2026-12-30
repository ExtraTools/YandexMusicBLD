package app.local.yandexmusicbld;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/** Free-standing marks for mixes that have no usable artwork. Four outlines
 * with four different rhythms cover the full 16-station response. */
final class WaveMotif extends Drawable {
    static final int COUNT=16;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.DITHER_FLAG);
    private final Path shape=new Path();
    private final Shader sheen;
    WaveMotif(int variant,int tint){
        int rays=3+variant%4;
        Path blade=new Path();
        blade.moveTo(-6,0);
        switch(variant/4){
            case 0:
                blade.cubicTo(-7,-25,-29,-41,7,-46);
                blade.quadTo(24,-20,6,0);break;
            case 1:
                blade.lineTo(-14,-37);blade.lineTo(13,-46);
                blade.lineTo(6,-14);blade.lineTo(17,-13);blade.lineTo(6,0);break;
            case 2:
                blade.cubicTo(-5,-33,1,-45,27,-37);
                blade.quadTo(8,-25,8,0);break;
            default:
                blade.quadTo(-1,-18,0,-46);blade.lineTo(19,-26);
                blade.lineTo(9,0);
        }
        blade.close();
        Matrix turn=new Matrix();
        for(int i=0;i<rays;i++){
            turn.setRotate(i*360f/rays-10);
            shape.addPath(blade,turn);
        }
        int shine=Color.rgb((Color.red(tint)+255)/2,(Color.green(tint)+255)/2,(Color.blue(tint)+255)/2);
        sheen=new LinearGradient(-22,-45,22,45,new int[]{shine,tint,shine,tint},
            new float[]{0,.39f,.68f,1},Shader.TileMode.CLAMP);
    }
    @Override public void draw(Canvas c){
        Rect r=getBounds();
        int save=c.save();
        c.translate(r.exactCenterX(),r.exactCenterY());
        float scale=Math.min(r.width(),r.height())/100f;
        c.scale(scale,scale);
        paint.setShader(sheen);
        c.drawPath(shape,paint);
        c.restoreToCount(save);
    }
    @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
    @Override public void setAlpha(int alpha){paint.setAlpha(alpha);invalidateSelf();}
    @Override public void setColorFilter(ColorFilter filter){paint.setColorFilter(filter);invalidateSelf();}
}
