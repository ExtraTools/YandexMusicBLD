package app.local.yandexmusicbld;

import android.content.Context;
import android.view.*;
import android.widget.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;

final class Gestures {
    private final int slop;
    private float x,y,peakX,peakY;
    private long start;
    private boolean multi,momentum;
    private GestureState state=GestureState.NONE;
    enum GestureState{NONE,DOWN}
    Gestures(Context c){slop=ViewConfiguration.get(c).getScaledTouchSlop();}
    void start(MotionEvent event,boolean fling){
        x=event.getRawX();y=event.getRawY();peakX=peakY=0;
        momentum=fling;multi=false;start=event.getEventTime();state=GestureState.DOWN;
    }
    void move(MotionEvent e){
        if(e.getPointerCount()>1)multi=true;
        peakX=Math.max(peakX,Math.abs(e.getRawX()-x));
        peakY=Math.max(peakY,Math.abs(e.getRawY()-y));
    }
    float drop(MotionEvent e){
        float d=e.getRawY()-y;
        return !multi&&d>slop&&d>peakX?d:0;
    }
    String end(MotionEvent e,String area){
        if(state==GestureState.NONE)return "ignore";
        state=GestureState.NONE;move(e);
        int scale=Math.max(1,dp(100));
        return call("contact","surface",area,"cancel",e.getActionMasked()==MotionEvent.ACTION_CANCEL?1:0,
            "multi",multi?1:0,"momentum",momentum?1:0,"slop",slop*100/scale,
            "left",e.getRawX()<x?1:0,"down",e.getRawY()>y?1:0,
            "dx",Math.round(peakX*100/scale),"dy",Math.round(peakY*100/scale),
            "end",1,"releaseX",Math.round(Math.abs(e.getRawX()-x)*100/scale),
            "releaseY",Math.round(Math.abs(e.getRawY()-y)*100/scale),
            "ms",Math.max(0,e.getEventTime()-start));
    }
    static void protect(View v){
        Gestures tap=new Gestures(v.getContext());
        v.setOnTouchListener((view,e)->{
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:tap.start(e,false);break;
                case MotionEvent.ACTION_CANCEL:tap.end(e,"wave");break;
                case MotionEvent.ACTION_UP:
                    if(!"tap".equals(tap.end(e,"wave"))){
                        MotionEvent cancel=MotionEvent.obtain(e);cancel.setAction(MotionEvent.ACTION_CANCEL);
                        try{view.onTouchEvent(cancel);}finally{cancel.recycle();}
                        return true;
                    }
                    break;
                default:tap.move(e);
            }
            return false;
        });
    }
    // Do not tear down the Android list while it is consuming a gesture.
    // Once idle, a single deferred refresh covers every missed player event.
    static final class PageScroll extends ScrollView {
        private boolean pressed,moving;
        private Runnable pending;
        private final Runnable idle=()->{
            moving=false;
            if(!pressed&&pending!=null){Runnable job=pending;pending=null;postOnAnimation(job);}
        };
        PageScroll(Context context){super(context);}
        boolean defer(Runnable action){
            if(!moving&&!pressed)return false;
            pending=action;return true;
        }
        @Override public boolean dispatchTouchEvent(MotionEvent e){
            int a=e.getActionMasked();
            if(a==MotionEvent.ACTION_DOWN)pressed=true;
            if(a==MotionEvent.ACTION_CANCEL||a==MotionEvent.ACTION_UP){
                pressed=false;removeCallbacks(idle);postDelayed(idle,100);
            }
            return super.dispatchTouchEvent(e);
        }
        @Override protected void onScrollChanged(int x,int y,int oldX,int oldY){
            super.onScrollChanged(x,y,oldX,oldY);
            if(y!=oldY){moving=true;removeCallbacks(idle);postDelayed(idle,110);}
        }
        @Override protected void onDetachedFromWindow(){pending=null;removeCallbacks(idle);super.onDetachedFromWindow();}
    }
    static final class Songs extends ListView {
        private boolean moving,busy,pressed,braking;
        private Runnable pending;
        boolean defer(Runnable action){
            if(!pressed&&!busy)return false;
            pending=action;return true;
        }
        void flush(){
            if(!pressed&&!busy&&pending!=null){Runnable action=pending;pending=null;postOnAnimation(action);}
        }
        @Override protected void onDetachedFromWindow(){pending=null;super.onDetachedFromWindow();}
        void scrolling(int state){
            busy=state!=OnScrollListener.SCROLL_STATE_IDLE;
            moving=state==OnScrollListener.SCROLL_STATE_FLING;
            flush();
        }
        private final Gestures touch;
        Songs(Context context){
            super(context);touch=new Gestures(context);
            setOnScrollListener(new OnScrollListener(){
                public void onScroll(AbsListView v,int start,int number,int total){}
                public void onScrollStateChanged(AbsListView v,int state){scrolling(state);}
            });
        }
        @Override public boolean dispatchTouchEvent(MotionEvent event){
            int a=event.getActionMasked();
            if(a==MotionEvent.ACTION_DOWN){
                braking=moving;pressed=true;touch.start(event,moving);
                if(braking){
                    super.dispatchTouchEvent(event);
                    MotionEvent stop=MotionEvent.obtain(event);stop.setAction(MotionEvent.ACTION_CANCEL);
                    try{super.dispatchTouchEvent(stop);}finally{stop.recycle();}
                    return true;
                }
            }else if(braking){
                touch.move(event);
                if(a==MotionEvent.ACTION_UP||a==MotionEvent.ACTION_CANCEL){
                    braking=false;pressed=false;touch.end(event,"row");flush();
                }else if(a==MotionEvent.ACTION_MOVE&&touch.peakY>touch.slop){
                    braking=false;
                    MotionEvent resume=MotionEvent.obtain(event);resume.setAction(MotionEvent.ACTION_DOWN);
                    try{super.dispatchTouchEvent(resume);}finally{resume.recycle();}
                }
                return true;
            }else if(a==MotionEvent.ACTION_UP){
                pressed=false;flush();
                if(!"tap".equals(touch.end(event,"row"))&&!canContinueFling(event)){
                    MotionEvent stop=MotionEvent.obtain(event);stop.setAction(MotionEvent.ACTION_CANCEL);
                    try{super.dispatchTouchEvent(stop);}finally{stop.recycle();}
                    return true;
                }
            }else if(a==MotionEvent.ACTION_CANCEL){pressed=false;touch.end(event,"row");flush();}
            else touch.move(event);
            return super.dispatchTouchEvent(event);
        }
        // ListView must still receive ACTION_UP at the end of a drag so it can fling.
        private boolean canContinueFling(MotionEvent e){
            return !touch.multi&&touch.peakY>touch.slop;
        }
    }
    static void animate(View area,String from,String to,boolean back){
        String[] parts=call("motion","blood",1,"from",from,"to",to,"systemAnimation",android.animation.ValueAnimator.areAnimatorsEnabled()?1:0,
            "transitions",get("transitions"),"eco",get("eco"),"return",back?1:0).split("\t");
        if(parts.length!=3)return;
        float offset=dp(Integer.parseInt(parts[2]));
        boolean up=parts[0].equals("rise"),down=parts[0].equals("return");
        if(up||down)area.setTranslationY(down?-offset:offset);
        else area.setTranslationX(parts[0].equals("back")?-offset:offset);
        area.setAlpha(.65f);
        area.animate().translationX(0).translationY(0).alpha(1)
            .setDuration(Integer.parseInt(parts[1])).setInterpolator(new android.view.animation.PathInterpolator(.22f,.72f,.24f,1)).start();
    }
}
