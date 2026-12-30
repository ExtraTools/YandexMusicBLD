package app.local.yandexmusicbld;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.AbsListView;
import android.widget.ScrollView;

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
    private int amount(boolean up){
        int distance;
        if(host instanceof AbsListView){
            AbsListView rows=(AbsListView)host;
            int last=rows.getChildCount()-1;
            if(last<0)return 0;
            if(up){
                if(rows.getFirstVisiblePosition()>0)return alpha;
                distance=rows.getListPaddingTop()-rows.getChildAt(0).getTop();
            }else{
                if(rows.getLastVisiblePosition()<rows.getCount()-1)return alpha;
                distance=rows.getChildAt(last).getBottom()+rows.getListPaddingBottom()-rows.getHeight();
            }
        }else if(up)distance=host.getScrollY();
        else if(host instanceof ScrollView){
            ScrollView page=(ScrollView)host;
            if(page.getChildCount()==0)return 0;
            distance=page.getChildAt(0).getBottom()+page.getPaddingBottom()-page.getHeight()-page.getScrollY();
        }else return alpha;
        // Ease the last few pixels in both directions. Dropping an opaque
        // shadow on the very last frame makes the bottom row flash.
        float t=Math.max(0f,Math.min(1f,distance*1.6f/depth));
        return Math.round(alpha*t*t*(3-2*t));
    }
    @Override public void draw(Canvas canvas){
        if(top!=null&&host.canScrollVertically(-1))edge(canvas,top,true,amount(true));
        if(host.canScrollVertically(1))edge(canvas,bottom,false,amount(false));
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
