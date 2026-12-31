package app.local.yandexmusicbld;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.*;
import android.widget.ImageView;

/** Keep the real thumbnail under an incoming, higher-resolution image.
 * Transitions are confined to detail art. A recycled list row never carries
 * an old song into a new binding, or runs an animator while scrolling. */
class CoverView extends ImageView {
    private Path mask;
    // Keep the row's background across rebinds. A custom hero background
    // replaces the panel outright, with no second drawable held by this view.
    private static final class Panel extends GradientDrawable {
        final int color,radius;
        Panel(int color,int radius){
            this.color=color;this.radius=radius;
            setColor(color);setCornerRadius(radius);
        }
    }
    void coverBackground(int color,int radius,boolean keepCustom){
        Drawable current=getBackground();
        if(current instanceof Panel){
            Panel panel=(Panel)current;
            if(panel.color==color&&panel.radius==radius)return;
        }else if(keepCustom)return;
        setBackground(new Panel(color,radius));
    }
    private boolean detail,restore;
    // A failed full-size request can leave a perfectly valid thumbnail on
    // screen. Keep that information on the view, even across a cache trim.
    boolean retryArtwork;
    private Runnable request;
    private final Runnable bind=()->{
        Runnable work=request;request=null;
        if(work!=null)work.run();
    };
    void schedule(Runnable work){
        if(request==null&&isAttachedToWindow())postOnAnimation(bind);
        request=work;restore=false;retryArtwork=false;
    }
    // A ListView can detach a fixed header until the user scrolls back
    // to it. Its adapter does not bind that same view a second time.
    void retryOnAttach(Runnable work){
        if(request==null){request=work;restore=true;}
    }
    void pendingImage(){setImageDrawable(null);}
    void cancelRequest(){
        retryArtwork=false;
        if(request!=null){removeCallbacks(bind);request=null;restore=false;}
    }
    private Bitmap thumbnail;
    private ValueAnimator reveal;
    private static final Paint FILTER=new Paint(Paint.FILTER_BITMAP_FLAG);
    CoverView(Context c){super(c);}
    CoverView detail(){detail=true;return this;}
    boolean detailArt(){return detail;}
    void resetBinding(){
        Artwork.recycled(getTag());
        finish();
        cancelRequest();
    }
    private void finish(){
        if(reveal!=null){reveal.cancel();reveal=null;setImageAlpha(255);}
        thumbnail=null;
    }
    void loaded(Bitmap bitmap){
        retryArtwork=false;
        if(getDrawable() instanceof BitmapDrawable&&((BitmapDrawable)getDrawable()).getBitmap()==bitmap)return;
        if(!detail||!isShown()||getWidth()<=0||!RsStrip.effects()){
            finish();
            setImageBitmap(bitmap);return;
        }
        Bitmap last=getDrawable() instanceof BitmapDrawable?((BitmapDrawable)getDrawable()).getBitmap():null;
        finish();
        if(last!=null&&!last.isRecycled()&&getScaleType()==ScaleType.CENTER_CROP)thumbnail=last;
        setImageBitmap(bitmap);
        setImageAlpha(0);
        reveal=ValueAnimator.ofFloat(0,1);
        reveal.setDuration(thumbnail==null?220:160);
        reveal.setInterpolator(RsMotion.MOVE);
        reveal.addUpdateListener(value->{
            float f=value.getAnimatedFraction();
            setImageAlpha(Math.round(255*f));
            if(f>=1f){thumbnail=null;reveal=null;}
        });
        reveal.start();
    }
    @Override protected void onAttachedToWindow(){
        super.onAttachedToWindow();
        // A result completed while detached can come straight from RAM
        // before this frame is drawn. Fresh row binds remain coalesced.
        if(restore){restore=false;bind.run();}
        else if(request!=null)postOnAnimation(bind);
    }
    @Override protected void onDetachedFromWindow(){
        // The home carousel and its covers can be reattached in the same
        // traversal. A pending binding belongs to the view, not its parent.
        if(request!=null)removeCallbacks(bind);
        Artwork.recycled(getTag());
        finish();super.onDetachedFromWindow();
    }
    @Override protected void onDraw(Canvas c){
        if(thumbnail!=null&&!thumbnail.isRecycled()){
            int w=thumbnail.getWidth(),h=thumbnail.getHeight();
            float factor=Math.max(getWidth()/(float)w,getHeight()/(float)h);
            int save=c.save();
            c.clipRect(0,0,getWidth(),getHeight());
            c.translate((getWidth()-w*factor)*.5f,(getHeight()-h*factor)*.5f);
            c.scale(factor,factor);c.drawBitmap(thumbnail,0,0,FILTER);c.restoreToCount(save);
        }
        super.onDraw(c);
    }
    // Android's outline clipping is hardware-only. Software captures and
    // older dashboards still need the same corner shape.
    @Override public void draw(Canvas canvas){
        if(canvas.isHardwareAccelerated()||!getClipToOutline()||!(getBackground() instanceof GradientDrawable)){
            super.draw(canvas);return;
        }
        float r=((GradientDrawable)getBackground()).getCornerRadius();
        if(r<=0){super.draw(canvas);return;}
        if(mask==null)mask=new Path();
        mask.rewind();mask.addRoundRect(0,0,getWidth(),getHeight(),r,r,Path.Direction.CW);
        int start=canvas.save();
        canvas.clipPath(mask);super.draw(canvas);canvas.restoreToCount(start);
    }
}
