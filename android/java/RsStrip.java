package app.local.yandexmusicbld;

import android.animation.ValueAnimator;
import android.view.*;
import android.view.animation.PathInterpolator;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;

/** The words and sleeve move with the finger. Transport buttons and the
 * progress line stay fixed, and a cancelled Android gesture cannot play. */
final class RsStrip implements View.OnTouchListener {
    static final PathInterpolator EASE=new PathInterpolator(0,0,.58f,1);
    private final Main host;
    private final View card;
    private final Track before;
    private final Gestures guard;
    private float downX,downY;
    private boolean horizontal,blocked;
    static boolean animationsAllowed(){
        return (!on("eco")||on("saveMotion"))&&ValueAnimator.areAnimatorsEnabled();
    }
    static boolean effects(){
        return on("transitions")&&animationsAllowed();
    }
    RsStrip(Main m,View target,View moving,Track song){
        host=m;card=moving;before=song;guard=new Gestures(m);
        target.setOnTouchListener(this);
    }
    @Override public boolean onTouch(View view,MotionEvent event){
        int kind=event.getActionMasked();
        if(kind==MotionEvent.ACTION_DOWN){
            guard.start(event,false);
            downX=event.getRawX();downY=event.getRawY();
            blocked=horizontal=false;
            card.animate().cancel();card.setTranslationX(0);
            view.setPressed(true);
            return true;
        }
        float dx=event.getRawX()-downX,dy=event.getRawY()-downY;
        float ax=Math.abs(dx),ay=Math.abs(dy);
        if(event.getPointerCount()>1)blocked=true;
        if(!horizontal&&!blocked&&Math.max(ax,ay)>ViewConfiguration.get(host).getScaledTouchSlop()){
            horizontal=ax>ay;blocked=!horizontal;
            if(horizontal)view.getParent().requestDisallowInterceptTouchEvent(true);
            view.setPressed(false);
        }
        if(kind==MotionEvent.ACTION_CANCEL||kind==MotionEvent.ACTION_UP){
            view.setPressed(false);
            if(horizontal)view.getParent().requestDisallowInterceptTouchEvent(false);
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
        if(horizontal&&!blocked)card.setTranslationX(dx);
        return true;
    }
}
