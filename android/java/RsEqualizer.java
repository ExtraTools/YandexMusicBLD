package app.local.yandexmusicbld;

import android.animation.ValueAnimator;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.ToneControls.*;

/** Ten independent RS faders. Draw them even when the audio effect is detached.
 * A drag is previewed locally. Commit once on release so ACTION_CANCEL, window
 * focus changes and additional pointers cannot overwrite a stored curve. */
final class RsEqualizer {
    private static final String[] TICKS={"60","170","310","600","1к","3к","6к","12к","14к","16к"};
    private final Main m;
    private final RsPreferences panel;
    private final boolean columns,compact,enabled;
    private final int span,plot,surface;
    private final String initial;
    private final Rail[] rails=new Rail[hz.length];
    private final int[] levels=new int[hz.length];
    private TextView caption,title,down,up;
    private HorizontalScrollView presets;
    private LinearLayout chips;
    private int selected;

    RsEqualizer(Main m,RsPreferences panel,String[] spec){
        this.m=m;this.panel=panel;
        columns=spec[1].equals("columns");compact=spec[1].equals("short");
        span=Integer.parseInt(spec[2]);plot=Integer.parseInt(spec[3]);initial=spec[4];
        surface=light?WHITE:on("amoled")?0xff101014:0xff0d0d10;
        enabled=on("equalizer");selected=m.activeBand;
        for(int i=0;i<hz.length;i++)levels[i]=half(i);
    }
    void render(){
        LinearLayout row=columns?m.add(m.body,m.row(),F,W):m.body;
        if(columns)row.setGravity(Gravity.TOP);
        LinearLayout options=columns?m.add(row,m.col(),span,W):row;
        m.spacer(options,8);
        LinearLayout toggle=m.add(options,m.row(),F,W);
        toggle.setMinimumHeight(dp(56));toggle.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)toggle.getLayoutParams();
        lp.setMargins(dp(16),0,dp(16),0);
        toggle.setBackground(rounded(surface,dp(18)));m.inset(toggle,16,0);
        title=m.add(toggle,m.txt(initial,16,500,PAPER),0,W,1);
        title.setPadding(0,dp(12),0,dp(12));
        title.setLetterSpacing(0);
        title.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        m.spacer(toggle,12);
        m.add(toggle,panel.toggle("toggle:equalizer",enabled),48,28);
        m.hit(toggle,"toggle:equalizer","Эквалайзер");
        RsPreferences.checked(toggle,enabled);
        m.spacer(options,10);
        LinearLayout choices=m.add(options,m.row(),F,48);
        presets=m.add(choices,new HorizontalScrollView(m),0,F,1);
        presets.setHorizontalScrollBarEnabled(false);
        chips=m.row();m.inset(chips,16,0);presets.addView(chips,new FrameLayout.LayoutParams(W,F));
        String[] names=labels();
        for(int i=0;i<names.length;i++){
            int id=i;
            if(i>0)m.spacer(chips,8);
            FrameLayout box=m.add(chips,new FrameLayout(m),W,48);
            TextView word=m.layer(box,m.one(names[i],15,600,PAPER),W,40,Gravity.CENTER,0,0);
            m.inset(word,14,0);word.setGravity(Gravity.CENTER);
            box.setContentDescription(names[i]);box.setOnClickListener(v->select(m,id));
            box.setForeground(new RippleDrawable(ColorStateList.valueOf(LINE),null,rounded(-1,dp(20))));
        }
        styleChips();
        presets.setOnScrollChangeListener((v,x,y,oldX,oldY)->{if(v.isAttachedToWindow())m.eqScroll=x;});
        int saved=m.eqScroll;
        Gestures.firstLayout(presets,()->{
            if(saved>=0){presets.scrollTo(saved,0);return;}
            // Narrow sidebars can cut through the selected preset. Centre
            // it on first entry only, keeping a deliberate scroll on return.
            View chosen=chips.getChildAt(2*preset());
            int width=presets.getWidth();
            if(chosen!=null&&chosen.getRight()>width-dp(12))
                presets.scrollTo(Math.max(0,(chosen.getLeft()+chosen.getRight()-width)/2),0);
        });
        if(compact)reset(choices,92);
        LinearLayout area=columns?m.add(row,m.col(),0,plot+104,1):m.add(row,m.col(),F,plot+104);
        lp=(LinearLayout.LayoutParams)area.getLayoutParams();
        lp.setMargins(columns?0:dp(12),dp(columns?4:12),dp(12),0);
        area.setBackground(rounded(surface,dp(22)));m.inset(area,8,0);
        m.spacer(area,12);
        LinearLayout top=m.add(area,m.row(),F,48);
        down=adjust(top,false);
        caption=m.add(top,m.one("",18,700,PAPER),0,F,1);
        caption.setGravity(Gravity.CENTER);
        caption.setAutoSizeTextTypeUniformWithConfiguration(9,18,1,TypedValue.COMPLEX_UNIT_DIP);
        caption.setContentDescription("Следующая частота");
        caption.setOnClickListener(v->choose((selected+1)%rails.length));
        caption.setOnLongClickListener(v->{preamp();return true;});
        up=adjust(top,true);
        m.spacer(area,12);
        FrameLayout plotBox=m.add(area,new FrameLayout(m),F,plot);
        View zero=m.layer(plotBox,new View(m),F,1,Gravity.CENTER_VERTICAL,0,0);
        zero.setBackgroundColor(LINE);
        LinearLayout controls=m.layer(plotBox,m.row(),F,F,0,0,0);
        controls.setTag("eq-plot");
        LinearLayout labels=m.add(area,m.row(),F,26);
        for(int i=0;i<hz.length;i++){
            TextView tick=m.add(labels,m.one(TICKS[i],m.contentWidth()<360?11:12,600,DIM),0,F,1);
            tick.setGravity(Gravity.CENTER);tick.setPadding(0,dp(1),0,0);
            rails[i]=m.add(controls,new Rail(i,tick),0,F,1);
        }
        choose(selected);
        if(!compact){m.spacer(options,10);reset(options,F);}
    }
    private void reset(LinearLayout parent,int width){
        String label=columns||compact?"Сбросить":"Вернуть ровный звук";
        TextView word=m.add(parent,m.one(label,16,760,MARK),width,compact?48:52);
        word.setGravity(Gravity.CENTER);
        word.setOnClickListener(v->{m.eqScroll=-1;select(m,1);});
    }
    private void styleChips(){
        int key=preset();
        if(title!=null&&enabled&&!compact)title.setText(label());
        for(int i=0;i<chips.getChildCount();i+=2){
            FrameLayout box=(FrameLayout)chips.getChildAt(i);
            boolean on=i/2==key;
            TextView v=(TextView)box.getChildAt(0);
            v.setBackground(rounded(on?ACCENT:surface,dp(20)));v.setTextColor(on?ON_ACCENT:PAPER);
            box.setSelected(on);
        }
    }
    private TextView adjust(LinearLayout row,boolean raise){
        TextView key=m.add(row,m.one(raise?"+":"−",24,600,PAPER),48,48);
        key.setGravity(Gravity.CENTER);key.setBackground(rounded(light?0xffe6e6e9:0xff222226,dp(24)));
        key.setForeground(new RippleDrawable(ColorStateList.valueOf(SELECTED),null,rounded(-1,dp(24))));
        key.setContentDescription((raise?"Увеличить":"Уменьшить")+" на 0,5 дБ");
        key.setOnClickListener(v->set(selected,levels[selected]+(raise?1:-1)));
        return key;
    }
    private void choose(int band){
        int old=selected;
        m.activeBand=selected=band;
        rails[old].refresh();rails[band].refresh();
        caption.setText(hz[band]+" Гц   "+level(levels[band]));
        caption.setTextColor(enabled?PAPER:DIM);
        down.setEnabled(enabled&&levels[band]>-24);up.setEnabled(enabled&&levels[band]<24);
        for(TextView key:new TextView[]{down,up})key.setTextColor(key.isEnabled()?PAPER:(DIM&0x00ffffff)|0x80000000);
    }
    private void set(int band,int value){
        if(!enabled)return;
        levels[band]=Math.max(-24,Math.min(24,value));choose(band);
        if(half(band)!=levels[band]){custom(band,levels[band]);styleChips();}
    }
    private void preamp(){
        RsPanel sheet=new RsPanel(m,"Предусиление","Закрыть");
        TextView t=m.add(sheet.content,m.one(amp()+" %",22,750,MARK),F,40);
        t.setGravity(Gravity.CENTER);
        SeekBar slider=m.add(sheet.content,new SeekBar(m),F,52);
        slider.setProgress(amp()-50);slider.setContentDescription("Предусиление");
        slider.setProgressTintList(ColorStateList.valueOf(MARK));slider.setThumbTintList(ColorStateList.valueOf(MARK));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
            public void onStartTrackingTouch(SeekBar s){}
            public void onStopTrackingTouch(SeekBar s){}
            public void onProgressChanged(SeekBar s,int n,boolean user){t.setText((n+50)+" %");}
        });
        TextView apply=m.add(sheet.content,m.one("Применить",16,750,ON_ACCENT),F,50);
        apply.setBackground(rounded(ACCENT,dp(25)));apply.setGravity(Gravity.CENTER);
        apply.setOnClickListener(v->{if(slider.getProgress()+50!=amp())custom(-1,slider.getProgress()+50);styleChips();sheet.dialog.dismiss();});
        sheet.present();
    }

    private final class Rail extends View {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        final int band;
        final TextView label;
        int finger=-1,before;
        float offset,radius=dp(9);
        ValueAnimator animation;
        Rail(int band,TextView label){
            super(m);this.band=band;this.label=label;
            setFocusable(true);setEnabled(enabled);
            setContentDescription(hz[band]+" Гц");setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        }
        void refresh(){
            label.setTextColor(enabled&&band==selected?MARK:DIM);
            invalidate();
        }
        float travel(){return Math.max(1,getHeight()-dp(28));}
        float handle(){return getHeight()*.5f-travel()*levels[band]/48f;}
        @Override public void onDraw(Canvas c){
            float x=getWidth()*.5f,mid=getHeight()*.5f,y=handle(),r=dp(2),limit=travel()*.5f;
            paint.setColor((PAPER&0x00ffffff)|0x21000000);
            c.drawRoundRect(x-r,mid-limit,x+r,mid+limit,r,r,paint);
            paint.setColor(enabled?MARK:DIM);
            c.drawRoundRect(x-r,Math.min(mid,y),x+r,Math.max(mid,y),r,r,paint);
            paint.setColor(!enabled?DIM:selected==band?MARK:PAPER);
            c.drawCircle(x,y,Math.min(radius,x),paint);
            if(selected==band&&enabled){paint.setColor(surface);c.drawCircle(x,y,dp(3),paint);}
        }
        private void pressed(boolean down){
            float target=dp(down?12:9);
            if(animation!=null)animation.cancel();
            if(!RsStrip.effects()){radius=target;invalidate();return;}
            animation=ValueAnimator.ofFloat(radius,target);
            animation.setDuration(125);animation.setInterpolator(RsStrip.EASE);
            animation.addUpdateListener(v->{radius=(float)v.getAnimatedValue();invalidate();});
            animation.start();
        }
        private void preview(float y){
            int next=Math.min(24,Math.max(-24,Math.round((getHeight()*.5f-y+offset)*48f/travel())));
            if(next!=levels[band]){levels[band]=next;choose(band);}
        }
        @Override public boolean onTouchEvent(MotionEvent e){
            if(!enabled)return false;
            int action=e.getActionMasked();
            if(action==MotionEvent.ACTION_DOWN){
                if(m.scrubbing||finger>=0)return false;
                finger=e.getPointerId(0);before=levels[band];
                float shift=e.getY()-handle();offset=Math.abs(shift)<=dp(14)?shift:0;
                m.scrubbing=true;choose(band);
                getParent().requestDisallowInterceptTouchEvent(true);
                pressed(true);preview(e.getY());return true;
            }
            if(finger<0)return false;
            int index=e.findPointerIndex(finger);
            boolean abort=index<0||action==MotionEvent.ACTION_CANCEL||action==MotionEvent.ACTION_POINTER_DOWN;
            if(!abort&&(action==MotionEvent.ACTION_MOVE||action==MotionEvent.ACTION_UP))preview(e.getY(index));
            if(abort||action==MotionEvent.ACTION_UP){
                finger=-1;pressed(false);getParent().requestDisallowInterceptTouchEvent(false);
                if(abort){levels[band]=before;choose(band);}
                else {set(band,levels[band]);performClick();}
                m.endScrub();
            }
            return true;
        }
        @Override protected void onDetachedFromWindow(){
            if(animation!=null){animation.cancel();animation=null;}
            if(finger>=0){finger=-1;m.scrubbing=false;levels[band]=before;}
            super.onDetachedFromWindow();
        }
        @Override public boolean performClick(){super.performClick();return true;}
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo a){
            super.onInitializeAccessibilityNodeInfo(a);a.setClassName("android.widget.SeekBar");
            a.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_FLOAT,-12,12,levels[band]*.5f));
            a.setSelected(selected==band);a.setScrollable(enabled);
            if(!enabled)return;
            if(levels[band]<24)a.addAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            if(levels[band]>-24)a.addAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
            a.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS);
        }
        @Override public boolean performAccessibilityAction(int action,Bundle args){
            if(enabled){
                if(action==AccessibilityNodeInfo.ACTION_SCROLL_FORWARD||action==AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD){
                    set(band,levels[band]+(action==AccessibilityNodeInfo.ACTION_SCROLL_FORWARD?1:-1));return true;
                }
                if(action==AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId()&&args!=null
                        &&args.containsKey(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE)){
                    float next=args.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE);
                    if(!Float.isFinite(next))return false;
                    set(band,Math.round(2*next));return true;
                }
            }
            return super.performAccessibilityAction(action,args);
        }
        @Override public boolean onKeyDown(int code,KeyEvent e){
            if(enabled&&(code==KeyEvent.KEYCODE_DPAD_UP||code==KeyEvent.KEYCODE_DPAD_DOWN)){
                set(band,levels[band]+(code==KeyEvent.KEYCODE_DPAD_UP?1:-1));return true;
            }
            return super.onKeyDown(code,e);
        }
    }
}
