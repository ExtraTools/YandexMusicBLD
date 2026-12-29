package app.local.yandexmusicbld;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.widget.ImageView;

/** Android's outline clipping is hardware-only. The software renderer on
 * older dashboards and accessibility captures need the same corner shape. */
class CoverView extends ImageView {
    private final Path mask=new Path();
    CoverView(Context c){super(c);}
    @Override public void draw(Canvas canvas){
        if(canvas.isHardwareAccelerated()||!getClipToOutline()||!(getBackground() instanceof GradientDrawable)){
            super.draw(canvas);return;
        }
        float r=((GradientDrawable)getBackground()).getCornerRadius();
        if(r<=0){super.draw(canvas);return;}
        mask.rewind();mask.addRoundRect(0,0,getWidth(),getHeight(),r,r,Path.Direction.CW);
        int start=canvas.save();
        canvas.clipPath(mask);super.draw(canvas);canvas.restoreToCount(start);
    }
}
