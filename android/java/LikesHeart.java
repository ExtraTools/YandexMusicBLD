package app.local.yandexmusicbld;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Draw the little lacquer heart and the larger cropped version from
 * one silhouette. No raster assets, continuous timers or network reads. */
final class LikesHeart extends View {
    private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.DITHER_FLAG);
    private final Path shape=new Path();
    private final boolean banner;
    private final Shader edge=new LinearGradient(0,0,85,75,
        new int[]{0xffff5460,0xff9b001c,0xff5d0011,0xffff5352},null,Shader.TileMode.CLAMP);
    private final Shader glass;
    private final Shader rim=new LinearGradient(2,0,100,60,new int[]{0xffffdfcd,0xffef3645,0xffff8c6e},null,Shader.TileMode.CLAMP);
    LikesHeart(Context c,boolean large){
        super(c);banner=large;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        shape.moveTo(50,96);
        shape.cubicTo(27,79,0,58,0,31);
        shape.cubicTo(0,5,26,-6,50,16);
        shape.cubicTo(74,-6,100,5,100,31);
        shape.cubicTo(100,58,73,79,50,96);
        shape.close();
        glass=new RadialGradient(75,19,85,
            large?new int[]{0xffa33524,0xff8e2116,0xff761114}:new int[]{0xffffd6b7,0xffff745f,0xffcb091f},
            new float[]{0,.58f,1},Shader.TileMode.CLAMP);
    }
    @Override protected void onDraw(Canvas c){
        float w=getWidth(),h=getHeight();
        float s=banner?Math.min(w/115f,h/72f):Math.min(w,h)/125f;
        c.translate(w*.5f,h*(banner?.76f:.50f));c.scale(s,s);
        c.rotate(banner?-10:-29);c.translate(-45,-51);
        p.setStyle(Paint.Style.FILL);p.setShader(edge);
        // The two silhouettes overlap. The front hides the entire middle,
        // so the bevel only needs its far edge, even on a large banner.
        c.save();c.translate(-13.16f,5.04f);c.drawPath(shape,p);c.restore();
        p.setShader(glass);c.drawPath(shape,p);
        p.setStyle(Paint.Style.STROKE);p.setStrokeWidth(1.7f);p.setShader(rim);p.setAlpha(banner?105:190);c.drawPath(shape,p);p.setAlpha(255);
    }
}
