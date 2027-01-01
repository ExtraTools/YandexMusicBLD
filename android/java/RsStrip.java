package app.local.yandexmusicbld;

import android.animation.ValueAnimator;
import android.view.*;
import android.view.animation.PathInterpolator;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;

/** The words and sleeve move with the finger. Transport buttons and the
 * progress line stay fixed, and a cancelled Android gesture cannot play. */
final class RsStrip implements View.OnTouchListener {
    static final PathInterpolator EASE=RsMotion.MOVE;
    private final Main host;
    private final View card;
    private final Runnable hold;
    private final Track before;
    private final Gestures guard;
    private final int slop;
    private float downX,downY,origin;
    private boolean horizontal,blocked;
    static boolean animationsAllowed(){
        return (!on("eco")||on("saveMotion"))&&ValueAnimator.areAnimatorsEnabled();
    }
    static boolean effects(){
        return on("transitions")&&animationsAllowed();
    }
    RsStrip(Main m,View target,View moving,Track song){
        host=m;card=moving;before=song;guard=new Gestures(m);
        slop=ViewConfiguration.get(m).getScaledTouchSlop();
        target.setOnLongClickListener(v->{
            if(current()!=before||!host.active||!v.isShown()||!v.isAttachedToWindow())return false;
            host.now.signal();return true;
        });
        hold=()->{
            if(!blocked&&!horizontal&&target.isPressed()&&target.hasWindowFocus()&&target.performLongClick()){
                blocked=true;target.setPressed(false);
            }
        };
        target.setOnTouchListener(this);
    }
    @Override public boolean onTouch(View view,MotionEvent event){
        int kind=event.getActionMasked();
        if(kind==MotionEvent.ACTION_DOWN){
            guard.start(event,false);
            downX=event.getRawX();downY=event.getRawY();
            blocked=horizontal=false;
            card.animate().cancel();card.setAlpha(1f);origin=card.getTranslationX();
            view.setPressed(true);
            view.removeCallbacks(hold);
            view.postDelayed(hold,ViewConfiguration.getLongPressTimeout());
            return true;
        }
        float dx=event.getRawX()-downX,dy=event.getRawY()-downY;
        float ax=Math.abs(dx),ay=Math.abs(dy);
        if(event.getPointerCount()>1)blocked=true;
        if(blocked||kind==MotionEvent.ACTION_UP||kind==MotionEvent.ACTION_CANCEL||Math.max(ax,ay)>slop)
            view.removeCallbacks(hold);
        if(!horizontal&&!blocked&&Math.max(ax,ay)>slop){
            horizontal=ax>ay;blocked=!horizontal;
            if(horizontal&&view.getParent()!=null)view.getParent().requestDisallowInterceptTouchEvent(true);
            view.setPressed(false);
        }
        if(kind==MotionEvent.ACTION_CANCEL||kind==MotionEvent.ACTION_UP){
            view.setPressed(false);
            if(horizontal&&view.getParent()!=null)view.getParent().requestDisallowInterceptTouchEvent(false);
            String action=guard.end(event,"strip");
            if(card.getTranslationX()!=0){
                if(effects())card.animate().translationX(0).setDuration(200).setInterpolator(EASE).start();
                else card.setTranslationX(0);
            }
            if(blocked||kind==MotionEvent.ACTION_CANCEL||current()!=before)return true;
            if("tap".equals(action)&&!horizontal)view.performClick();
            else if(horizontal&&ax>dp(56)&&ax>ay&&("next".equals(action)||"prev".equals(action)))host.act(action);
            return true;
        }
        guard.move(event);
        if(horizontal&&!blocked){
            float room=Math.max(dp(48),card.getWidth()*.48f);
            // Invert the resistance curve when the user grabs a card that
            // is still springing back, so the first move is continuous.
            float distance=origin*room/Math.max(1f,room-Math.abs(origin))+dx;
            card.setTranslationX(distance/(1+Math.abs(distance)/room));
        }
        return true;
    }
}
