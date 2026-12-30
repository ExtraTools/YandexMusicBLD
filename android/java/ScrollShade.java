package app.local.yandexmusicbld;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.AbsListView;

/** Feather the two moving edges without an offscreen layer. The header of
 * Likes changes colour as it folds. Tint the falloff to match it exactly. */
final class ScrollShade extends Drawable {
    private final View host;
    private final Paint bottom,top;
    private final int depth;
    private int alpha=255;
    ScrollShade(View view,int ink){this(view,ink,false);}
    ScrollShade(View view,int ink,boolean both){
        host=view;
        depth=Art.dp(both?19:15);
        bottom=falloff(ink);
        top=both?bottom:null;
    }
    ScrollShade(View view,int ink,int first){
        host=view;depth=Art.dp(28);
        bottom=falloff(ink);top=falloff(first);
    }
    private Paint falloff(int ink){
        Paint pen=new Paint(Paint.DITHER_FLAG);
        int rgb=ink&0xffffff;
        pen.setShader(new LinearGradient(0,0,0,depth,
            new int[]{rgb,rgb|0x29000000,rgb|0x9c000000,rgb|0xeb000000,ink},
            new float[]{0f,.26f,.58f,.86f,1f},Shader.TileMode.CLAMP));
        return pen;
    }
    void tint(int color){
        top.setColorFilter(new PorterDuffColorFilter(color,PorterDuff.Mode.SRC_IN));
        invalidateSelf();
    }
    private int amount(){
        int offset=host.getScrollY();
        if(host instanceof AbsListView){
            AbsListView rows=(AbsListView)host;
            if(rows.getFirstVisiblePosition()>0)return alpha;
            if(rows.getChildCount()>0)offset=rows.getPaddingTop()-rows.getChildAt(0).getTop();
        }
        return Math.round(alpha*Math.min(1,Math.max(0,offset*1.6f/depth)));
    }
    @Override public void draw(Canvas canvas){
        if(top!=null&&host.canScrollVertically(-1))edge(canvas,top,true,amount());
        if(host.canScrollVertically(1))edge(canvas,bottom,false,alpha);
    }
    private void edge(Canvas canvas,Paint pen,boolean up,int opacity){
        if(opacity==0)return;
        int save=canvas.save();
        canvas.translate(host.getScrollX(),host.getScrollY()+(up?depth:host.getHeight()-depth));
        if(up)canvas.scale(1,-1);
        pen.setAlpha(opacity);
        canvas.drawRect(0,0,host.getWidth(),depth,pen);
        canvas.restoreToCount(save);
    }
    @Override public void setAlpha(int value){alpha=value;invalidateSelf();}
    @Override public void setColorFilter(ColorFilter filter){
        bottom.setColorFilter(filter);
        if(top!=null&&top!=bottom)top.setColorFilter(filter);
        invalidateSelf();
    }
    @Override public int getOpacity(){return PixelFormat.TRANSLUCENT;}
}
