package app.local.yandexmusicbld;

import android.animation.ValueAnimator;
import android.graphics.*;
import android.os.Build;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;

/** The RS discrete 15 Hz scale. The last notch is the exact display maximum
 * (for instance 144). Drafts affect the readout, cancellation restores it. */
final class RateControl extends SeekBar {
    private final Main host;
    private final TextView label;
    private final int high,margin;
    private final String[] ticks;
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    private boolean dragging,cancel,initial=true;
    private int before;
    private float drawn;
    private ValueAnimator motion;
    static int effective(int raw,int high){return raw>=high?high:Math.max(15,raw/15*15);}
    static void apply(Main m){
        // A refresh hint may be ignored by the compositor. The app also
        // paces its continuously animated surfaces itself, on every API.
        boolean limited=on("limit");
        int rate=limited?effective(number("fps",30),RsPreferences.refresh(m)):0;
        Window window=m.getWindow();
        WindowManager.LayoutParams p=window.getAttributes();
        if(p.preferredRefreshRate!=rate){
            p.preferredRefreshRate=rate;
            window.setAttributes(p);
        }
        if(Build.VERSION.SDK_INT>=35){
            m.root.setRequestedFrameRate(rate);
        }
    }
    RateControl(Main m,TextView target,int high,int current,int pad,boolean enabled){
        super(m);host=m;label=target;this.high=high;margin=dp(pad+10);
        setBackground(null);setThumb(null);setProgressDrawable(null);setSplitTrack(false);
        setPadding(margin,0,margin,0);setMax((high+14)/15-1);
        setEnabled(enabled);setAlpha(enabled?1:.6f);
        setContentDescription("Частота кадров интерфейса");
        ticks=new String[getMax()+1];
        for(int i=0;i<ticks.length;i++)ticks[i]=Integer.toString(rate(i));
        setKeyProgressIncrement(1);setProgress((current+14)/15-1);drawn=getProgress();
        pen.setTextSize(dp(12));pen.setTextAlign(Paint.Align.CENTER);
        if(Build.VERSION.SDK_INT>=30)setStateDescription(enabled?current+" FPS":"Авто");
        setOnSeekBarChangeListener(new OnSeekBarChangeListener(){
            public void onProgressChanged(SeekBar s,int i,boolean user){
                label.setText(rate(i)+" FPS");
                if(Build.VERSION.SDK_INT>=30)setStateDescription(rate(i)+" FPS");
                slide(i);
                if(!dragging&&!initial&&!cancel)commit(i);
            }
            public void onStartTrackingTouch(SeekBar s){dragging=true;invalidate();}
            public void onStopTrackingTouch(SeekBar s){
                dragging=false;
                if(cancel)setProgress(before);else commit(getProgress());
                invalidate();
            }
        });
        initial=false;
    }
    private int rate(int i){return Math.min(high,15*(i+1));}
    private void commit(int index){
        if(!isEnabled()||rate(index)==number("fps",30))return;
        put("fps",Integer.toString(rate(index)));apply(host);
        Journal.operation("preference","fps",rate(index));
    }
    @Override public boolean onTouchEvent(MotionEvent event){
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){before=getProgress();cancel=false;}
        if(action==MotionEvent.ACTION_CANCEL)cancel=true;
        boolean handled=super.onTouchEvent(event);
        if(cancel){dragging=false;setProgress(before);cancel=false;}
        return handled;
    }
    private void slide(int index){
        if(motion!=null)motion.cancel();
        if(dragging||!RsStrip.effects()){drawn=index;invalidate();return;}
        motion=ValueAnimator.ofFloat(drawn,index);motion.setDuration(140);motion.setInterpolator(RsStrip.EASE);
        motion.addUpdateListener(a->{drawn=(float)a.getAnimatedValue();invalidate();});motion.start();
    }
    @Override protected void onDetachedFromWindow(){
        if(motion!=null)motion.cancel();
        super.onDetachedFromWindow();
    }
    @Override protected synchronized void onDraw(Canvas c){
        float travel=Math.max(1,getWidth()-margin*2),step=travel/Math.max(1,getMax());
        float y=dp(23),r=dp(3),x=margin+step*drawn;
        boolean all=step>=dp(40),active=isEnabled();
        pen.setColor((PAPER&0xffffff)|0x26000000);
        c.drawRoundRect(margin,y-r,margin+travel,y+r,r,r,pen);
        pen.setColor(active?ACCENT:DIM);c.drawRoundRect(margin,y-r,x,y+r,r,r,pen);
        for(int i=0;i<=getMax();i++){
            float pos=margin+i*step;
            if(getMax()<=28){
                pen.setColor(active&&i<=getProgress()?0x63000000:(DIM&0xffffff)|0xcc000000);
                c.drawCircle(pos,y,dp(2),pen);
            }
            if(all||i==0||i==getMax()||i==getProgress()&&pos-margin>=dp(36)&&margin+travel-pos>=dp(36)){
                pen.setColor(active&&i==getProgress()?MARK:DIM);
                pen.setTypeface(type(i==getProgress()?750:550));
                c.drawText(ticks[i],pos,dp(50)-(pen.ascent()+pen.descent())*.5f,pen);
            }
        }
        pen.setColor(active?ACCENT:DIM);c.drawCircle(x,y,dp(dragging?12:10),pen);
        pen.setColor(active?0xff19191c:PANEL);c.drawCircle(x,y,dp(3),pen);
    }
}
