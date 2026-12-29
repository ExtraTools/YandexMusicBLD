package app.local.yandexmusicbld;

import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.view.*;
import android.widget.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;

/**
 * Incoming pages travel 16 dp, with the player rising from the lower edge.
 * Keep one underlay while the player is open, parked with drawing and
 * input disabled. A finger drag reveals the actual previous screen.
 * No bitmap capture, pixel read-back, or opacity layer on a full window.
 */
final class RsMotion {
    private FrameLayout stage;
    private LinearLayout old,underlay;
    private View animating;
    private int generation;
    private String[] plan;
    private int dragFrom;
    void attach(Main m){
        stage=new FrameLayout(m);stage.setBackgroundColor(Color.BLACK);
        stage.addView(m.root,new FrameLayout.LayoutParams(-1,-1));m.setContentView(stage);
    }
    void releaseUnderlay(){
        if(underlay==null)return;
        stage.removeView(underlay);
        underlay.removeAllViews();
        underlay=null;
    }
    void stop(){
        releaseUnderlay();
        generation++;
        if(animating!=null){
            animating.animate().cancel();animating.setTranslationY(0);animating.setTranslationX(0);
            animating=null;
        }
        if(old!=null){
            stage.removeView(old);old.removeAllViews();old=null;
        }
        plan=null;
    }
    void prepare(Main m,String from,String to,boolean back){
        if(to.equals(from))return;
        LinearLayout root=m.root;
        float offset=root.getTranslationY();
        boolean mid=animating!=null&&Math.abs(animating.getTranslationX())>=1;
        stop();root.setTranslationY(0);
        if(blood||!RsStrip.effects()||from.isEmpty()||root.getWidth()==0||root.getHeight()==0)return;
        String[] result=call("motion","from",from,"to",to,"systemAnimation",1,
                "transitions",1,"eco",0,"return",back?1:0).split("\t");
        if(result.length!=3)return;
        boolean rise="rise".equals(result[0]),drop="return".equals(result[0]);
        if(!rise&&!drop&&mid)return;
        plan=result;
        if(!rise&&!drop)return;
        dragFrom=Math.max(0,Math.round(offset));
        old=new LinearLayout(m){
            // Preserve each outgoing child at its original coordinates.
            // Main reuses the visible tracks array for the incoming screen.
            // Re-measuring a ListView here would rebind it to that new array.
            @Override protected void onMeasure(int w,int h){
                setMeasuredDimension(MeasureSpec.getSize(w),MeasureSpec.getSize(h));
            }
            @Override protected void onLayout(boolean changed,int left,int top,int right,int bottom){}
            @Override public boolean dispatchTouchEvent(MotionEvent e){return false;}
        };
        old.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        old.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        old.setClipToPadding(root.getClipToPadding());old.setClipChildren(root.getClipChildren());
        old.setPadding(root.getPaddingLeft(),root.getPaddingTop(),root.getPaddingRight(),root.getPaddingBottom());
        Drawable bg=root.getBackground();
        if(bg!=null&&bg.getConstantState()!=null)old.setBackground(bg.getConstantState().newDrawable().mutate());
        else old.setBackgroundColor(INK);
        while(root.getChildCount()>0){
            View child=root.getChildAt(0);root.removeViewAt(0);
            old.addView(child);
        }
        stage.addView(old,rise?0:stage.getChildCount(),new FrameLayout.LayoutParams(-1,-1));
    }
    void arrive(Main m,View area){
        if(plan==null)return;
        int ms=Integer.parseInt(plan[1]),step=dp(Integer.parseInt(plan[2]));
        boolean up="rise".equals(plan[0]),down="return".equals(plan[0]);
        View moving=up?m.root:down?old:area;
        if(moving==null){stop();return;}
        if(up||down)moving.setTranslationY(up?stage.getHeight():dragFrom);
        else moving.setTranslationX("back".equals(plan[0])?-step:step);
        animating=moving;
        int ticket=generation;
        plan=null;
        moving.animate().translationX(0).translationY(down?stage.getHeight():0)
            .setDuration(ms).setInterpolator(RsStrip.EASE)
            .withEndAction(()->{
                if(ticket!=generation)return;
                if(up&&old!=null){
                    underlay=old;old=null;
                    underlay.setVisibility(View.INVISIBLE);
                    animating=null;plan=null;
                }else stop();
            }).start();
    }
    void pull(View root,float down){
        if(!blood&&RsStrip.effects()&&animating==null){
            if(underlay!=null)underlay.setVisibility(down>0?View.VISIBLE:View.INVISIBLE);
            root.animate().cancel();root.setTranslationY(Math.min(root.getHeight(),Math.max(0,down)));
        }
    }
    void rebound(View root){
        if(root.getTranslationY()>0&&animating==null){
            int ticket=generation;
            root.animate().translationY(0).setDuration(280).setInterpolator(RsStrip.EASE)
                .withEndAction(()->{
                    if(ticket==generation&&underlay!=null)underlay.setVisibility(View.INVISIBLE);
                }).start();
        }
    }
}
