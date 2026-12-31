package app.local.yandexmusicbld;

import android.app.Dialog;
import android.graphics.*;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;
import static app.local.yandexmusicbld.Core.*;

/** Android owns the clock, drawing and accessibility. Blood maps rotation,
 * button presses, live state and the end-of-song option to a timer command. */
final class SleepPanel {
    private final Main host;
    final Dialog dialog;
    final Dial dial;
    private TextView plus,minus,confirm,runningTime;
    private final ScrollView rsScroll;
    private int rsRadius;
    private final Runnable tick=this::resume;
    private final boolean running;
    private boolean end;
    int minutes=30;
    private int previous;
    private String command="";
    private static long remaining(){
        if(Playback.sleepEnd)
            return (long)(Math.max(0,Playback.duration()-Playback.elapsed())/Math.max(.5f,number("speed",100)/100f));
        return Math.max(0,Playback.sleepAt-SystemClock.elapsedRealtime());
    }

    SleepPanel(Main main){
        host=main;end=Playback.sleepEnd;
        running=NowPlaying.timerActive();
        if(!running)minutes=Math.max(1,Math.min(240,number("timerChoice",30)));
        dialog=new Dialog(main){
            @Override public void onWindowFocusChanged(boolean focused){
                super.onWindowFocusChanged(focused);
                if(focused)SleepPanel.this.resume();else SleepPanel.this.pause();
            }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dial=new Dial();
        dialog.setOnDismissListener(d->{
            pause();
            if(host.sleep==this)host.sleep=null;
        });
        rsScroll=new ScrollView(main);rsScroll.setVerticalScrollBarEnabled(false);
        dialog.setContentView(rsScroll);
        Window window=dialog.getWindow();
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        window.setDimAmount(.60f);window.setGravity(Gravity.BOTTOM);
        standardLayout();
        RsPanel.motion(dialog.getWindow());standardSize();dialog.show();
    }
    // Playback owns the alarm. This timer only updates the visible digits.
    // Either window focus or Activity resume can arrive first on unlock.
    void pause(){host.h.removeCallbacks(tick);}
    private boolean watching(){
        return running&&host.active&&dialog.isShowing()&&dialog.getWindow().getDecorView().hasWindowFocus();
    }
    void resume(){if(watching())refresh("show",0);}
    boolean dismissIfExpired(){
        if(!running||NowPlaying.timerActive())return false;
        dialog.dismiss();return true;
    }
    private void apply(){
        if(command.equals("off"))return;
        if(command.equals("start"))put("timerChoice",String.valueOf(minutes));
        Playback.timer(command.equals("stop")?0:command.equals("end")?-1:minutes);
        dialog.dismiss();
    }
    private int rsWidth,rsHeight;
    private void standardSize(){
        dialog.getWindow().setLayout(dp(rsWidth),dp(Math.max(132,Math.min(rsHeight,host.viewport(true)-6))));
    }
    private void standardLayout(){
        final Main m=host;
        String[] parts=call("timerLayout","width",m.viewport(false),"height",m.viewport(true),
            "end",end?1:0,"running",running?1:0).split("\t");
        rsWidth=Integer.parseInt(parts[0]);rsHeight=Integer.parseInt(parts[1]);
        int cx=Integer.parseInt(parts[2]),cy=Integer.parseInt(parts[3]);
        rsRadius=Integer.parseInt(parts[4]);
        int side=Integer.parseInt(parts[5]),button=Integer.parseInt(parts[6]);
        boolean wide=side>16;int space=rsWidth-side-16;
        if(dial.getParent()!=null)((ViewGroup)dial.getParent()).removeView(dial);
        rsScroll.removeAllViews();
        FrameLayout root=new FrameLayout(m);rsScroll.addView(root,new ScrollView.LayoutParams(F,dp(rsHeight)));
        root.setMinimumHeight(dp(rsHeight));
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setColor(SHEET);int r=dp(28);bg.setCornerRadii(new float[]{r,r,r,r,0,0,0,0});
        root.setBackground(bg);
        FrameLayout handle=m.layer(root,new FrameLayout(m),F,wide?24:60,Gravity.TOP,0,0);
        View dot=m.layer(handle,new View(m),40,4,Gravity.CENTER_HORIZONTAL,0,8);
        dot.setBackground(rounded(Main.mix(SHEET,PAPER,.24f),dp(2)));
        handle.setContentDescription("Закрыть таймер");
        handle.setOnClickListener(v->dialog.dismiss());
        handle.setOnTouchListener(new SheetPull(root,120,dialog::dismiss));
        TextView heading=m.layer(root,m.one("Таймер сна",21,800,PAPER),space,36,0,side,wide?40:23);
        heading.setGravity(Gravity.CENTER);
        if(!running){
            LinearLayout row=m.layer(root,m.row(),space,48,0,side,wide?95:66);
            row.setContentDescription("До конца трека"+(end?". Включено":". Выключено"));
            row.setSelected(end);m.inset(row,4,0);
            m.add(row,m.one("До конца трека",16,500,PAPER),0,F,1);
            m.add(row,new RsPreferences.SwitchFace(m,end),42,26);
            row.setOnClickListener(v->{end=!end;standardLayout();standardSize();rsScroll.scrollTo(0,0);});
        }
        if(!end&&!running){
            int span=rsRadius+40;
            m.layer(root,dial,span*2,span*2,0,cx-span,cy-span);
        }else if(running){
            runningTime=m.layer(root,m.one("",46,800,MARK),space,62,0,side,90);
            runningTime.setGravity(Gravity.CENTER);
            m.layer(root,m.one(end?"До конца трека":"До остановки музыки",16,500,DIM),space,29,0,side,156)
                .setGravity(Gravity.CENTER);
        }else{
            Track playing=current();
            LinearLayout row=m.layer(root,m.row(),space,72,0,side,128);
            m.inset(row,12,0);row.setBackground(rounded(LINE,dp(18)));
            if(playing!=null){
                CoverView cover=m.add(row,new CoverView(m),48,48);m.artwork(cover,playing,dp(48));
                m.spacer(row,12);
                LinearLayout lines=m.add(row,m.col(),0,W,1);
                m.add(lines,m.one(playing.title,16,600,PAPER),F,24);
                m.add(lines,m.one(playing.artist,14,500,DIM),F,22);
            }else m.add(row,m.one("Нет выбранного трека",15,600,DIM),F,36);
        }
        LinearLayout steps=m.layer(root,m.row(),120,48,0,cx-60,cy+9);
        minus=step(steps,false);m.spacer(steps,8);plus=step(steps,true);
        steps.setVisibility(end||running?View.GONE:View.VISIBLE);
        confirm=m.layer(root,m.button("",""),space,52,0,side,button);
        confirm.setTextSize(17);confirm.setOnClickListener(v->apply());
        refresh("show",0);
    }
    private TextView step(LinearLayout row,boolean up){
        TextView control=host.add(row,host.button("",up?"+15":"−15"),0,48,1);
        control.setTextColor(PAPER);control.setTextSize(14);control.setTypeface(type(510));
        control.setBackground(new android.graphics.drawable.InsetDrawable(rounded(LINE,dp(20)),0,dp(4),0,dp(4)));
        control.setContentDescription(up?"Добавить 15 минут":"Убавить 15 минут");
        control.setOnClickListener(v->refresh(up?"up":"down",0));
        return control;
    }
    private void refresh(String cmd,int step){
        pause();
        long left=running?remaining():0;
        if(dismissIfExpired())return;
        String[] parts=call("sleepDial","minutes",minutes,"previous",previous,"cmd",cmd,
            "step",step,"running",running?1:0,"left",(left+999)/1000,"end",end?1:0).split("\t");
        minutes=Integer.parseInt(parts[0]);
        command=parts[4];confirm.setText(parts[3]);confirm.setContentDescription(parts[3]);
        enable(confirm,!command.equals("off"));enable(minus,!end&&minutes>0);enable(plus,!end&&minutes<240);
        dial.time=parts[1];
        if(runningTime!=null)runningTime.setText(parts[1]);
        dial.turn=minutes>0&&minutes%60==0?1f:(minutes%60)/60f;
        dial.setContentDescription(end?"До конца трека"+(running?" · "+parts[1]:""):
            running?"До остановки музыки · "+parts[1]:"Время до остановки в минутах");
        dial.invalidate();
        if(watching()){
            long delay=left==0||end&&!Playback.playing()?1000:Math.min(1000,Math.max(100,left%1000+15));
            host.h.postDelayed(tick,delay);
        }
    }
    private void enable(View v,boolean ok){v.setEnabled(ok);v.setAlpha(ok?1f:.38f);}

    final class Dial extends View {
        private final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF dial=new RectF();
        private String time="";
        private float turn;
        private boolean dragging;
        Dial(){super(host);setFocusable(true);}
        @Override protected void onSizeChanged(int w,int h,int oldW,int oldH){
            float r=dp(rsRadius)-dp(1.5f);
            dial.set(w*.5f-r,h*.5f-r,w*.5f+r,h*.5f+r);
        }
        @Override protected void onDraw(Canvas c){
            float x=getWidth()*.5f,y=getHeight()*.5f,r=dial.width()*.5f;
            p.setStyle(Paint.Style.STROKE);p.setStrokeCap(Paint.Cap.ROUND);p.setStrokeWidth(dp(3));
            p.setColor(Main.mix(SHEET,PAPER,minutes>=60?.30f:.10f));c.drawOval(dial,p);
            p.setColor(MARK);
            if(turn>0)c.drawArc(dial,-90,turn*360,false,p);
            p.setStyle(Paint.Style.FILL);c.save();c.rotate(turn*360,x,y);
            c.drawCircle(x,y-r,dp(9.5f),p);c.restore();
            p.setColor(DIM);p.setTextAlign(Paint.Align.CENTER);p.setTypeface(type(490));p.setTextSize(dp(17));
            float ring=r+dp(27.5f);
            for(int i=0;i<60;i+=5){
                double a=i*Math.PI/30.0;
                c.drawText(Integer.toString(i),x+ring*(float)Math.sin(a),
                    y-ring*(float)Math.cos(a)-(p.descent()+p.ascent())/2,p);
            }
            p.setColor(PAPER);p.setTypeface(type(720));p.setTextSize(Math.min(dp(40),r*.36f));
            float width=p.measureText(time);
            if(width>r*1.78f)p.setTextSize(p.getTextSize()*r*1.78f/width);
            c.drawText(time,x,y-dp(23)-(p.descent()+p.ascent())/2,p);
        }
        @Override public boolean onTouchEvent(MotionEvent e){
            if(running||end)return false;
            float dx=e.getX()-getWidth()/2f,dy=e.getY()-getHeight()/2f;
            int action=e.getActionMasked();
            if(action==MotionEvent.ACTION_DOWN){
                if(Math.abs(Math.hypot(dx,dy)-dial.width()/2f)>dp(42))return false;
                dragging=true;getParent().requestDisallowInterceptTouchEvent(true);
            }
            if(!dragging)return false;
            if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){
                dragging=false;getParent().requestDisallowInterceptTouchEvent(false);return true;
            }
            int value=(int)Math.round(Math.atan2(dx,-dy)*30/Math.PI+60)%60;
            if(action==MotionEvent.ACTION_MOVE&&previous==value)return true;
            int old=minutes;
            refresh(action==MotionEvent.ACTION_DOWN?"touch":"move",value);
            if(old!=minutes&&minutes%5==0)performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            if(old!=minutes||action==MotionEvent.ACTION_DOWN)previous=value;
            return true;
        }
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info){
            super.onInitializeAccessibilityNodeInfo(info);
            if(running||end)return;
            info.setClassName(SeekBar.class.getName());
            info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT,0,240,minutes));
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS);
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        }
        @Override public boolean performAccessibilityAction(int action,Bundle args){
            if(!running&&!end){
                int value=minutes;
                if(action==AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)value++;
                else if(action==AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)value--;
                else if(action==AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId()&&args!=null)
                    value=Math.round(args.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE));
                else return super.performAccessibilityAction(action,args);
                refresh("set",Math.max(0,value));return true;
            }
            return super.performAccessibilityAction(action,args);
        }
    }
}

