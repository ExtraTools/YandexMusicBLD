package app.local.yandexmusicbld;

import android.view.*;
import static app.local.yandexmusicbld.Art.dp;

/** A single handle gesture for every bottom sheet. Raw coordinates are
 * independent of the sheet moving under the finger. A second finger or
 * an interrupted tap can only return the sheet to its resting position. */
final class SheetPull implements View.OnTouchListener {
    private final View sheet;
    private final Runnable close;
    private final int threshold,slop;
    private float startX,startY,origin;
    private boolean moved,cancelled;
    SheetPull(View sheet,int distance,Runnable close){
        this.sheet=sheet;this.close=close;threshold=dp(distance);
        slop=ViewConfiguration.get(sheet.getContext()).getScaledTouchSlop();
    }
    @Override public boolean onTouch(View v,MotionEvent e){
        int action=e.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            sheet.animate().cancel();
            startX=e.getRawX();startY=e.getRawY();origin=sheet.getTranslationY();
            moved=cancelled=false;
            if(v.getParent()!=null)v.getParent().requestDisallowInterceptTouchEvent(true);
            return true;
        }
        float x=Math.abs(e.getRawX()-startX),y=e.getRawY()-startY;
        if(e.getPointerCount()!=1||action==MotionEvent.ACTION_CANCEL)cancelled=true;
        if(!moved&&Math.max(x,Math.abs(y))>slop){
            moved=true;if(x>Math.abs(y))cancelled=true;
        }
        float drag=Math.max(0,origin+y);
        if(action==MotionEvent.ACTION_MOVE&&!cancelled&&moved){
            sheet.setTranslationY(drag);
        }else if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){
            if(v.getParent()!=null)v.getParent().requestDisallowInterceptTouchEvent(false);
            if(!cancelled&&!moved&&v.hasOnClickListeners()){v.performClick();return true;}
            if(!cancelled&&moved&&y>0&&drag>=Math.min(threshold,sheet.getHeight()*.25f)){
                close.run();return true;
            }
            if(sheet.getTranslationY()==0)return true;
            if(RsStrip.effects())sheet.animate().translationY(0).setDuration(215).setInterpolator(RsMotion.MOVE).start();
            else sheet.setTranslationY(0);
        }
        return true;
    }
}
