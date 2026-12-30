package app.local.yandexmusicbld;

import android.animation.*;
import android.graphics.Rect;
import android.os.Build;
import android.view.*;
import android.view.animation.PathInterpolator;
import android.widget.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;

/**
 * Keep the outgoing page attached until its last frame. Reparenting children
 * restarts image loads, focus and enter animations. The frozen page must not
 * remeasure ListViews against the incoming screen's shared track collection.
 * Only one old page is retained, and never a full-screen bitmap.
 */
final class RsMotion {
    static final PathInterpolator MOVE=new PathInterpolator(.20f,0f,.12f,1f);
    static final PathInterpolator RETURN=new PathInterpolator(.32f,0f,.22f,1f);
    static void reveal(View view,int x,int y){
        if(!RsStrip.effects())return;
        view.animate().cancel();view.setTranslationX(x);view.setTranslationY(y);
        view.setAlpha(.38f);
        view.animate().translationX(0).translationY(0).alpha(1f).setDuration(205).setInterpolator(MOVE).start();
    }
    // A cached collection section may both appear and disappear when its
    // request completes. Lay out once at final size and preserve the visible
    // row while scrolled. At the top, move only the following siblings.
    static void watchSection(LinearLayout body,View slot,Gestures.PageScroll scroll){
        slot.addOnLayoutChangeListener(new View.OnLayoutChangeListener(){
            private ValueAnimator animation;
            @Override public void onLayoutChange(View view,int l,int t,int r,int b,int ol,int ot,int or,int ob){
                int height=b-t,delta=height-(ob-ot);
                if(delta==0||r-l!=or-ol||!slot.isAttachedToWindow()||slot.getParent()!=body)return;
                int after=body.indexOfChild(slot)+1;
                if(after>=body.getChildCount())return;
                float residual=body.getChildAt(after).getTranslationY();
                if(animation!=null){
                    animation.cancel();
                    slot.setClipBounds(null);
                    for(int i=after;i<body.getChildCount();i++)body.getChildAt(i).setTranslationY(0);
                }
                int y=scroll.getScrollY();
                if(t>=scroll.getHeight()+y)return;
                // Keep the first visible section in place. If removal
                // reaches the top, only the part that no longer fits can
                // move. Ease that distance instead of jumping to zero.
                int target=y==0?0:Math.max(0,y+delta);
                if(target!=y)scroll.restore(target);
                if(!RsStrip.effects())return;
                int distance=delta-(target-y)-Math.round(residual);
                if(distance==0)return;
                Rect bounds=new Rect(0,0,r-l,0);
                animation=ValueAnimator.ofFloat(0,1);
                animation.setDuration(245);animation.setInterpolator(MOVE);
                animation.addUpdateListener(value->{
                    int offset=Math.round(distance*(1-value.getAnimatedFraction()));
                    bounds.bottom=Math.max(0,height-offset);
                    slot.setClipBounds(offset<=0?null:bounds);
                    for(int i=after;i<body.getChildCount();i++)body.getChildAt(i).setTranslationY(-offset);
                });
                animation.start();
            }
        });
    }
    private static final class Page extends LinearLayout {
        boolean frozen,painted;
        Page(Main m){super(m);setOrientation(VERTICAL);}
        @Override public void removeAllViews(){
            // Some Android releases dispatch onViewRemoved before clearing
            // the parent pointer. Hand over the controls only after removal.
            Navigation.PhoneBar tabs=null;
            RsMini.Dock mini=null;
            for(int i=getChildCount()-1;i>=0;i--){
                View child=getChildAt(i);
                if(child instanceof Navigation.PhoneBar)tabs=(Navigation.PhoneBar)child;
                else if(child instanceof RsMini.Dock)mini=(RsMini.Dock)child;
            }
            super.removeAllViews();
            if(tabs!=null)tabs.retire();
            if(mini!=null)mini.retire();
        }
        void freeze(){
            frozen=true;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
            cancelPendingInputEvents();
        }
        void thaw(){
            frozen=false;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            setDescendantFocusability(FOCUS_BEFORE_DESCENDANTS);
            setClipBounds(null);setAlpha(1f);setTranslationX(0);setTranslationY(0);
        }
        @Override protected void dispatchDraw(android.graphics.Canvas canvas){
            super.dispatchDraw(canvas);
            if(!frozen)painted=true;
        }
        @Override protected void onMeasure(int w,int h){
            if(!frozen)super.onMeasure(w,h);
            else setMeasuredDimension(getWidth(),getHeight());
        }
        @Override protected void onLayout(boolean change,int l,int t,int r,int b){
            if(!frozen)super.onLayout(change,l,t,r,b);
        }
        @Override public boolean dispatchTouchEvent(MotionEvent e){return !frozen&&super.dispatchTouchEvent(e);}
    }
    private FrameLayout stage;
    private Page page,old,underlay;
    private View area,previousArea;
    private ValueAnimator animation;
    private String direction="",from="";
    private float offset,start,amount,opacity,previousOffset;
    private int duration;
    private boolean ready;
    private float grab=-1;
    private boolean localPull;

    // With no previous screen (notification, process restore, memory trim)
    // the opaque player background must stay anchored. Move its children
    // instead, so even the first frame of a rebound has no uncovered strip.
    private View pulled(){return localPull&&area!=null?area:page;}
    float pullOffset(){return pulled().getTranslationY();}

    FrameLayout attach(Main m){
        stage=new FrameLayout(m);stage.setBackgroundColor(INK);
        m.root=page=new Page(m);page.setBackgroundColor(INK);
        stage.addView(page,new FrameLayout.LayoutParams(-1,-1));m.setContentView(stage);
        return stage;
    }
    private void discard(Page p){
        if(p==null)return;
        stage.removeView(p);
        p.removeAllViews();
    }
    void releaseUnderlay(){
        if(underlay==null)return;
        // Never uncover a strip of the window if Android asks for memory
        // midway through a gesture. The page can still be dismissed.
        if(grab>=0||"rebound".equals(direction)){
            cancel();grab=-1;
            page.setTranslationY(0);
            direction="";
        }
        discard(underlay);underlay=null;
    }
    private void cancel(){
        if(animation==null)return;
        animation.removeAllListeners();animation.removeAllUpdateListeners();
        animation.cancel();animation=null;
    }
    private void settle(boolean keepPull){
        if(area!=null){
            area.setTranslationX(0);
            if(localPull&&!keepPull)area.setTranslationY(0);
        }
        localPull=keepPull;page.setTranslationY(0);
        if("rise".equals(direction)&&old!=null){
            underlay=old;old=null;
        }
        if(underlay!=null)underlay.setVisibility(View.INVISIBLE);
        discard(old);old=null;
        previousArea=null;
        direction=from="";amount=0;ready=false;
    }
    void stop(){
        cancel();settle(false);releaseUnderlay();grab=-1;
    }
    private boolean sliding(){
        return direction.equals("forward")||direction.equals("back");
    }
    private void clipContent(Main m){
        if(area==null||area.getHeight()<=0||!(area.getParent() instanceof ViewGroup))return;
        // Only shared controls stay stationary. Clipping away a disappearing
        // dock exposes the bottom of the full player before the first frame.
        ViewGroup column=(ViewGroup)area.getParent();
        boolean rail=column!=page;
        int last=column.getChildCount()-1;
        View bar=column.getChildAt(last);
        boolean tabs=bar instanceof Navigation.PhoneBar;
        if(rail!=m.sideNav()||tabs!=(m.bottomTabs()>0))return;
        View mini=column.getChildAt(tabs?last-1:last);
        boolean commonMini=mini instanceof RsMini.Dock&&m.showMini();
        if(!rail&&!tabs&&!commonMini)return;
        int bottom=commonMini?mini.getTop():tabs?bar.getTop():column.getHeight();
        Rect r=new Rect(0,0,column.getWidth(),bottom);
        if(rail)page.offsetDescendantRectToMyCoords(column,r);
        r.top=0;page.setClipBounds(r);
    }
    /** Replace a palette without recreating the Activity or briefly showing
     * the launch background. Only the outgoing page fades, so the two
     * opaque surfaces never expose a black or white frame in between. */
    void palette(Main m){
        stop();
        stage.setBackgroundColor(INK);
        fade(m,"palette",230);
    }
    private void fade(Main m,String kind,int ms){
        if(animation!=null||ready||!RsStrip.effects()||!page.painted||!page.isLaidOut()||page.getHeight()==0)return;
        direction=kind;from=m.page;duration=ms;
        replace(m,false);
    }
    void resize(){
        if(!"mini".equals(direction))return;
        // The keyboard can finish closing after the first track arrives.
        // Hide the stale bar before drawing, detach only after layout.
        old.setAlpha(0f);
        ValueAnimator pending=animation;
        stage.post(()->{if(pending!=null&&pending==animation)stop();});
    }
    void prepare(Main m,String source,String target,boolean back,boolean change,boolean firstMini){
        if(!change){
            if(!RsStrip.effects())stop();
            // The list keeps its original scroll anchor. Measure the shorter
            // viewport once and reveal it together with the new controls.
            else if(firstMini)fade(m,"mini",180);
            return;
        }
        // Several taps can be delivered before the next traversal. An
        // explicitly sized but unpainted intermediate page must never
        // cover the last frame the listener actually saw.
        if(!page.painted&&old!=null&&old.painted){
            cancel();
            discard(page);
            m.root=page=old;old=null;
            page.thaw();area=previousArea;previousArea=null;
            source=from;
            direction=from="";amount=0;ready=false;
            if(source.equals(target)){stop();return;}
        }
        float y=pullOffset();
        float reopen="return".equals(direction)&&old!=null?old.getTranslationY():stage.getHeight();
        boolean reverse=sliding()&&target.equals(from)&&old!=null&&
            (!source.equals(target)||back!=direction.equals("back"));
        previousOffset=reverse?amount:0;
        float remaining=reverse?1f-old.getAlpha():1f;
        float reverseStart=reverse?old.getTranslationX():0;
        stop();
        if(!RsStrip.effects()||source.isEmpty()||!page.isLaidOut()||page.getHeight()==0)return;
        String[] result=call("motion","from",source,"to",target,"systemAnimation",1,
            "transitions",1,"eco",0,"return",back?1:0,"nested",source.equals(target)?1:0,"tabs",get("tabs")).split("\t");
        if(result.length!=3)return;
        direction=result[0];from=source;duration=Integer.parseInt(result[1]);
        boolean rise="rise".equals(direction);
        if(sliding()){
            if(remaining<.035f){direction=from="";return;}
            clipContent(m);
            int step=dp(Integer.parseInt(result[2]))*("back".equals(direction)?-1:1);
            start=reverse?reverseStart:step;
            offset=-step*.42f;opacity=remaining;
            duration=Math.round(duration*(.60f+.40f*remaining));
        }else{
            int h=Math.max(1,stage.getHeight());
            start=Math.max(0,Math.min(h,rise?reopen:y));
            offset=rise?0:h;
            duration=Math.round(duration*(.45f+.55f*Math.abs(offset-start)/h));
        }
        replace(m,rise);
    }
    private void replace(Main m,boolean rise){
        previousArea=area;old=page;old.freeze();
        m.root=page=new Page(m);
        page.setPadding(old.getPaddingLeft(),old.getPaddingTop(),old.getPaddingRight(),old.getPaddingBottom());
        if(Build.VERSION.SDK_INT>=35)page.setRequestedFrameRate(m.getWindow().getAttributes().preferredRefreshRate);
        stage.addView(page,stage.indexOfChild(old)+(rise?1:0),new FrameLayout.LayoutParams(-1,-1));
        // Width and height are also used by layout policy before the next
        // traversal. A new View would otherwise fall back to screen width.
        page.layout(old.getLeft(),old.getTop(),old.getRight(),old.getBottom());
        ready=true;
    }
    void arrive(View content){
        if(localPull&&area!=null)content.setTranslationY(area.getTranslationY());
        area=content;
        if(!ready){
            // A network result can replace the content during a transition.
            // Continue from the current frame instead of flashing the end.
            if(sliding())area.setTranslationX(amount);
            return;
        }
        ready=false;
        animate(direction.equals("return")?RETURN:MOVE);
    }
    private void frame(float t){
        if("palette".equals(direction)||"mini".equals(direction)){
            old.setAlpha(1f-t);
        }else if(sliding()){
            amount=start*(1f-t);
            area.setTranslationX(amount);
            old.setTranslationX(previousOffset+(offset-previousOffset)*t);
            old.setAlpha(opacity*(1f-t));
        }else{
            View moving="return".equals(direction)?old:pulled();
            moving.setTranslationY(start+(offset-start)*t);
        }
    }
    private void animate(PathInterpolator curve){
        frame(0);
        animation=ValueAnimator.ofFloat(0,1);
        animation.setDuration(duration);animation.setInterpolator(curve);
        animation.addUpdateListener(v->frame(v.getAnimatedFraction()));
        animation.addListener(new AnimatorListenerAdapter(){
            @Override public void onAnimationEnd(Animator a){
                if(a!=animation)return;
                animation=null;
                // A pull can begin while the queue is still fading out.
                // Finish its horizontal motion without dropping the finger.
                boolean keepPull=sliding()&&localPull;
                settle(keepPull);
                if(keepPull&&grab<0)rebound(page);
            }
        });
        animation.start();
    }
    void pull(View root,float down){
        if(!RsStrip.effects()||root!=page)return;
        if(grab<0){
            if(!sliding()){
                if("rise".equals(direction)){cancel();underlay=old;old=null;}
                else if("rebound".equals(direction))cancel();
                else if(animation!=null)return;
                direction="";
            }
            localPull=underlay==null;grab=pullOffset();
        }
        float y=Math.max(0,Math.min(root.getHeight(),grab+down));
        // A notification or a restored activity can open the player without
        // an underlying page. Keep feedback local to the top few dp until
        // Back has a real destination, rather than dragging an empty window.
        if(localPull){
            float limit=dp(36);
            float drag=Math.max(0,y-grab);
            y=grab+(limit-grab)*drag/(limit+drag);
        }
        if(underlay!=null)underlay.setVisibility(y>0?View.VISIBLE:View.INVISIBLE);
        pulled().setTranslationY(y);
    }
    void rebound(View root){
        grab=-1;
        if(root!=page||animation!=null)return;
        if(pullOffset()<=0||!RsStrip.effects()){settle(false);return;}
        start=pullOffset();offset=0;direction="rebound";
        duration=170+Math.min(110,Math.round(start*140/Math.max(1,root.getHeight())));
        animate(MOVE);
    }
}
