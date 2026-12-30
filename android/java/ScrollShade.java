package app.local.yandexmusicbld;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.View;

/** Feather the final few pixels against the stationary dock. Drawing a
 * small gradient avoids a saveLayer on the whole scrollable surface. */
final class ScrollShade extends Drawable {
    private final View host;
    private final Paint brush=new Paint(Paint.DITHER_FLAG);
    private final int depth;
    private final boolean both;
    ScrollShade(View view,int ink){this(view,ink,false);}
    ScrollShade(View view,int ink,boolean both){
        host=view;this.both=both;
        depth=Art.dp(both?19:15);
        int rgb=ink&0xffffff;
        brush.setShader(new LinearGradient(0,0,0,depth,
            new int[]{rgb,rgb|0x44000000,rgb|0xb0000000,ink},
            new float[]{0f,.40f,.76f,1f},Shader.TileMode.CLAMP));
    }
    @Override public void draw(Canvas canvas){
        // Keep both fades attached to the viewport, including overscroll.
        // Only draw edges where more content is actually available.
        if(both&&host.canScrollVertically(-1))edge(canvas,true);
        if(host.canScrollVertically(1))edge(canvas,false);
    }
    private void edge(Canvas canvas,boolean top){
        int save=canvas.save();
        canvas.translate(host.getScrollX(),host.getScrollY()+(top?depth:host.getHeight()-depth));
        if(top)canvas.scale(1,-1);
        canvas.drawRect(0,0,host.getWidth(),depth,brush);
        canvas.restoreToCount(save);
    }
    @Override public void setAlpha(int alpha){brush.setAlpha(alpha);invalidateSelf();}
    @Override public void setColorFilter(ColorFilter filter){brush.setColorFilter(filter);invalidateSelf();}
    @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
}
