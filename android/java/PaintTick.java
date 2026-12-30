package app.local.yandexmusicbld;

import android.view.View;

/** One scheduled draw per indicator. A layout, touch or progress event can
 * repaint the same view in between ticks. It must not start another timer. */
final class PaintTick implements Runnable,View.OnAttachStateChangeListener {
    private final View view;
    private boolean pending;

    PaintTick(View target){
        view=target;
        target.addOnAttachStateChangeListener(this);
    }
    void request(int ms){
        if(!pending&&view.isAttachedToWindow())
            pending=view.postDelayed(this,ms);
    }
    void cancel(){
        if(pending)view.removeCallbacks(this);
        pending=false;
    }
    @Override public void run(){
        pending=false;
        if(view.isShown()&&view.hasWindowFocus())view.invalidate();
    }
    @Override public void onViewAttachedToWindow(View v){}
    @Override public void onViewDetachedFromWindow(View v){cancel();}
}
