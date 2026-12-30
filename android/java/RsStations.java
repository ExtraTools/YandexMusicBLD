package app.local.yandexmusicbld;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.*;

import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;

/**
 * Mobile RS wheel. One continuous scrollable strip, one view per visible
 * position. Drag, accessibility scroll, rotary and fling use the native
 * HorizontalScrollView. Translating a slot never starts a second image load.
 */
final class RsStations extends HorizontalScrollView {
    interface Bind {void action(View view,String[] row,boolean fallback);}
    private final Main m;
    private final int step,extent,slotWidth,slotHeight,side;
    private final float density,curve;
    private final boolean effects;
    private final boolean wide,withArt;
    private final int images;
    private final android.graphics.Typeface face;
    private final Band band;
    private final Slot[] pool;
    private final Bind bind;
    private List<String[]> rows=Collections.emptyList();
    private Map<String,MusicMark.Choice> marks=Collections.emptyMap();
    MusicMark.Choice choice(String id){return marks.get(id);}
    private boolean fallback,placed,touch,waiting;
    private long lastMove;
    private StationLight[] lights;
    private float offset;
    private Strip strip;
    // A circular strip only works when two copies of a card cannot both
    // appear at the edges. Short responses use a single centred row, with
    // native scrolling for any overflow. All dimensions here are in pixels.
    static final class Strip {
        final int width,home,limit,active,step;
        final float shift;
        Strip(int count,int poolSize,int extent,int step,int tolerance){
            this.step=step;
            active=Math.min(count,poolSize);
            if((count-1)*step<extent-tolerance){
                home=0;limit=count;
                width=count*step<=extent+tolerance?extent:count*step;
                shift=(width-extent-(count-1)*step)*.5f;
            }else{
                home=200*count;limit=400*count;
                width=extent+(limit-1)*step;
                shift=0;
            }
        }
        int first(int scroll){
            return home==0?0:Math.round(scroll/(float)step-(active-1)*.5f);
        }
        float center(int ordinal){return ordinal*step+shift;}
        float position(int scroll){return (scroll-home*step-shift)/step;}
        int scroll(float offset){return home*step+Math.round(offset*step+shift);}
    }
    private Runnable pending,afterScroll;
    private boolean cacheDuringPlayback;
    // The cards over the animated field are usually static. Reuse just the
    // visible strip (never the long virtual band). Avoid re-rasterizing a
    // layer during drags and release it on pause or when the window hides.
    void playback(){
        WaveSurface wave=m.waveSurface;
        cacheDuringPlayback=effects&&isHardwareAccelerated()&&isShown()&&m.active&&
            getWindowVisibility()==VISIBLE&&wave!=null&&wave.drivesProgress()&&
            getWidth()>0&&getHeight()>0&&(long)getWidth()*getHeight()<=1_048_576L&&!on("eco")&&
            !m.getSystemService(android.app.ActivityManager.class).isLowRamDevice();
        boolean enable=cacheDuringPlayback&&!moving();
        int type=enable?LAYER_TYPE_HARDWARE:LAYER_TYPE_NONE;
        if(getLayerType()!=type)setLayerType(type,null);
        if(cacheDuringPlayback&&!enable)waitForRest();
    }
    private final Runnable settled=()->{
        if(touch)return;
        lastMove=0;
        if(cacheDuringPlayback)playback();
        if(pending!=null){Runnable job=pending;pending=null;job.run();}
        if(afterScroll!=null){Runnable job=afterScroll;afterScroll=null;job.run();}
    };
    RsStations(Main host,int w,int h,boolean landscape,float saved,Bind callback){
        super(host);
        m=host;bind=callback;wide=landscape;withArt=Artwork.visible();
        images=Artwork.generation();face=type(600);
        // Card geometry is a pure function of the scroll offset. Android's
        // animator scale mustn't change the resting positions in landscape.
        effects=RsStrip.effects();
        String[] parts=call("rsStations","width",w,"height",h,"wide",landscape?1:0,"animate",effects?1:0).split("\t");
        step=dp(Integer.parseInt(parts[0]));
        // A wide rail ends against the player. A neighbouring card which
        // overhangs its pitch would leave a bright sliver at the boundary.
        slotWidth=wide?step:step+dp(3);slotHeight=dp(h);
        extent=dp(w);density=getResources().getDisplayMetrics().density;
        curve=Integer.parseInt(parts[2])/150f;offset=saved;
        side=Math.max(32,Math.min(58,h-24-Math.round(38*getResources().getConfiguration().fontScale)));
        setHorizontalScrollBarEnabled(false);setOverScrollMode(OVER_SCROLL_NEVER);
        setHorizontalFadingEdgeEnabled(false);setSmoothScrollingEnabled(true);
        band=new Band();addView(band,new LayoutParams(F,F));
        pool=new Slot[Integer.parseInt(parts[1])];
    }
    // Main replaces the surrounding stage for a preview, a like and a
    // transport change. Keep the existing cover subscriptions and slots.
    boolean reusable(int w,int h,boolean landscape){
        return !isAttachedToWindow()&&extent==dp(w)&&slotHeight==dp(h)&&wide==landscape
            &&effects==RsStrip.effects()&&withArt==Artwork.visible()&&images==Artwork.generation()
            &&face==type(600);
    }
    private final class Band extends FrameLayout {
        Band(){super(m);}
        @Override protected void onMeasure(int ws,int hs){
            int longWidth=rows.isEmpty()?extent:strip.width;
            super.onMeasure(MeasureSpec.makeMeasureSpec(longWidth,MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(slotHeight,MeasureSpec.EXACTLY));
        }
    }
    // Reserve the exact footprint of the rail without inventing actions,
    // text, or album covers while the first response is in flight.
    void loading(){
        if(waiting)return;
        waiting=true;placed=false;fallback=false;pending=null;
        rows=Collections.emptyList();marks=Collections.emptyMap();
        animate().cancel();setAlpha(1f);band.setVisibility(INVISIBLE);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        int[] colors={0xff5257aa,0xffb5265f,0xff673992};
        lights=new StationLight[3];
        for(int i=0;i<3;i++){
            StationLight glow=lights[i]=new StationLight(getResources());
            glow.tint(colors[i]);glow.setAlpha(106);
            int x=(extent-slotWidth)/2+(i-1)*step;
            glow.setBounds(x,dp(i==1?10:21),x+slotWidth,slotHeight);
            glow.top(dp(side*.58f),0);
        }
        scrollTo(0,0);band.requestLayout();invalidate();
    }
    @Override protected void dispatchDraw(Canvas canvas){
        if(waiting){for(StationLight light:lights)light.draw(canvas);}
        else super.dispatchDraw(canvas);
    }
    private boolean moving(){
        return touch||lastMove!=0&&SystemClock.uptimeMillis()-lastMove<100;
    }
    private void waitForRest(){
        removeCallbacks(settled);
        if(!touch)postDelayed(settled,100);
    }
    boolean defer(Runnable action){
        if(!moving())return false;
        afterScroll=action;waitForRest();return true;
    }
    void bind(List<String[]> list,boolean standard){
        if(moving()){pending=()->bind(list,standard);waitForRest();return;}
        if(list.isEmpty()){loading();return;}
        if(!waiting&&fallback==standard&&Wheel.sameStations(rows,list))return;
        boolean reveal=waiting&&effects&&isShown()&&getWidth()>0;
        waiting=false;lights=null;
        band.setVisibility(VISIBLE);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
        if(reveal){
            setAlpha(0f);animate().alpha(1f).setDuration(210).setInterpolator(RsStrip.EASE).start();
        }
        if(!rows.isEmpty()&&!fallback&&!list.isEmpty()){
            int near=Math.round(position()),old=Math.floorMod(near,rows.size());
            String id=rows.get(old)[0];
            float fraction=position()-near;
            offset=1;
            for(int i=0;i<list.size();i++)if(Objects.equals(id,list.get(i)[0])){offset=i+fraction;break;}
        }else if(fallback)offset=1;
        rows=new ArrayList<>(list);fallback=standard;
        marks=standard?Collections.emptyMap():MusicMark.plan(rows);
        // DP rounding can add a few pixels to a row that fits exactly.
        strip=new Strip(rows.size(),pool.length,extent,step,dp(4));placed=false;
        for(int i=0;i<pool.length;i++){
            if(i>=strip.active){
                if(pool[i]!=null)pool[i].setVisibility(INVISIBLE);
                continue;
            }
            if(pool[i]==null){
                pool[i]=new Slot();
                band.addView(pool[i],new FrameLayout.LayoutParams(slotWidth,slotHeight));
            }else pool[i].item=null;
        }
        band.requestLayout();requestLayout();
    }
    float position(){return placed?strip.position(getScrollX()):offset;}
    int slots(){return pool.length;}
    @Override protected void onLayout(boolean changed,int left,int top,int right,int bottom){
        super.onLayout(changed,left,top,right,bottom);
        if(!placed&&!rows.isEmpty()){
            scrollTo(strip.scroll(offset%rows.size()),0);
            placed=true;
        }
        place();
        if(changed)playback();
    }
    @Override public void onWindowFocusChanged(boolean focus){
        super.onWindowFocusChanged(focus);
        playback();
    }
    @Override public void onVisibilityAggregated(boolean visible){
        super.onVisibilityAggregated(visible);
        playback();
    }
    @Override protected void onScrollChanged(int x,int y,int oldX,int oldY){
        super.onScrollChanged(x,y,oldX,oldY);
        if(placed){
            if(x!=oldX)lastMove=SystemClock.uptimeMillis();
            place();
        }
        if(cacheDuringPlayback&&x!=oldX&&getLayerType()!=LAYER_TYPE_NONE)setLayerType(LAYER_TYPE_NONE,null);
        if(pending!=null||afterScroll!=null||cacheDuringPlayback)waitForRest();
    }
    @Override public boolean dispatchTouchEvent(MotionEvent event){
        if(waiting)return false;
        int a=event.getActionMasked();
        if(a==MotionEvent.ACTION_DOWN){touch=true;removeCallbacks(settled);}
        boolean handled=super.dispatchTouchEvent(event);
        if(a==MotionEvent.ACTION_UP||a==MotionEvent.ACTION_CANCEL){
            touch=false;
            if(pending!=null||afterScroll!=null||cacheDuringPlayback)waitForRest();
        }
        return handled;
    }
    @Override protected void onDetachedFromWindow(){
        cacheDuringPlayback=false;
        if(getLayerType()!=LAYER_TYPE_NONE)setLayerType(LAYER_TYPE_NONE,null);
        removeCallbacks(settled);pending=afterScroll=null;touch=false;lastMove=0;
        animate().cancel();setAlpha(1f);super.onDetachedFromWindow();
    }
    private void place(){
        if(!placed||rows.isEmpty()||getWidth()<=0)return;
        int first=strip.first(getScrollX());
        for(int k=0;k<strip.active;k++){
            int ordinal=first+k;
            Slot slot=pool[Math.floorMod(ordinal,strip.active)];
            if(ordinal<0||ordinal>=strip.limit){slot.setVisibility(INVISIBLE);continue;}
            slot.setVisibility(VISIBLE);
            int i=ordinal%rows.size();String[] row=rows.get(i);
            if(row!=slot.item){
                if(Arrays.equals(row,slot.item))slot.item=row;
                else slot.fill(row);
            }
            float center=strip.center(ordinal);
            float d=Math.abs(center-getScrollX())/density;
            float proximity=effects?Math.max(0,1-d/148f):1;
            float top=rise(d);
            slot.setTranslationX((getWidth()-slotWidth)*.5f+center);
            slot.layoutDepth(proximity,top);
        }
    }
    private float rise(float distance){
        float arc=Math.min(distance,277);
        return 8+curve*(286.3f-(float)Math.sqrt(277.5f*277.5f-arc*arc));
    }

    // A cold cover decode reveals the image over its own station colour.
    // Memory-cache hits are drawn immediately, including while flinging.
    private final class StationCover extends MusicMark.Remote {
        StationCover(){super(m);}
        @Override public void setImageBitmap(Bitmap bitmap){
            boolean reveal=effects&&getDrawable()!=null&&isShown()&&getWidth()>0&&!moving();
            super.setImageBitmap(bitmap);
            animate().cancel();
            if(reveal&&getDrawable() instanceof android.graphics.drawable.BitmapDrawable){
                setAlpha(.86f);animate().alpha(1).setDuration(145).setInterpolator(RsMotion.MOVE).start();
            }
            else setAlpha(1f);
        }
    }

    private final class Slot extends FrameLayout {
        final StationLight light=new StationLight(getResources());
        final FrameLayout glass;
        final StationCover art;
        final TextView label,note;
        final int textArea,noteHeight;
        final boolean roomForNote;
        final float labelPixels;
        boolean caption;
        String[] item;
        Art glyph;
        Slot(){
            super(m);
            setClipChildren(false);setBackground(light);
            glass=m.layer(this,new FrameLayout(m),side,side,Gravity.CENTER_HORIZONTAL,0,8);
            art=m.layer(glass,new StationCover(),F,F,0,0,0);
            int pitch=Math.round(step/density);
            textArea=Math.max(58,pitch-(pitch<104?4:9));
            note=m.layer(this,m.one("",12,500,0xccffffff),textArea,18,Gravity.CENTER_HORIZONTAL,0,0);
            note.setGravity(Gravity.CENTER_HORIZONTAL|Gravity.TOP);
            noteHeight=Math.max(18,Math.round(note.getLineHeight()/density)+2);
            note.getLayoutParams().height=dp(noteHeight);
            float maxText=Math.max(12,Math.min(15,textArea/8.1f));
            label=m.layer(this,m.txt("",maxText,600,WHITE),textArea,1,Gravity.CENTER_HORIZONTAL,0,0);
            // Reserve for both neighbours, not just for the current centre.
            // Changing the note visibility during a drag moved titles by a line.
            labelPixels=label.getTextSize();
            int line=Math.max(1,label.getLineHeight());
            float worst=rise(Math.min(extent*.5f,step*1.35f)/density);
            int gap=slotHeight-dp(worst+side+18);
            roomForNote=gap>=dp(noteHeight)+2*line;
            int lines=Math.max(1,Math.min(textArea<117?3:2,(gap-(roomForNote?dp(noteHeight):0))/line));
            label.getLayoutParams().height=line*lines+dp(3);
            label.setMaxLines(lines);label.setEllipsize(TextUtils.TruncateAt.END);
            if(textArea<117){
                label.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_BALANCED);
                label.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NORMAL);
            }
            label.setGravity(Gravity.CENTER_HORIZONTAL|Gravity.TOP);
            label.setIncludeFontPadding(false);
            label.setPivotY(0);note.setPivotY(0);
            setFocusable(true);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        }
        void fill(String[] row){
            item=row;
            MusicMark.Choice choice=marks.get(row[0]);
            int mark=choice==null?0:choice.mark;
            boolean shake=mark==R.drawable.mark_shuffle;
            light.tint(choice!=null?choice.color:StationLight.palette(Color.parseColor(row[4])));
            light.setAlpha(shake?0:255);
            label.setTextColor(shake?ACCENT:WHITE);
            // ImageView.setAlpha(int) uses 0..255, unlike View.setAlpha(float).
            art.animate().cancel();art.setAlpha(1f);
            if(glyph!=null){glass.removeView(glyph);glyph=null;}
            if(choice!=null){
                art.setVisibility(VISIBLE);
                art.bind(row,choice,withArt);
            }else{
                art.setTag(null);art.setImageDrawable(null);art.setVisibility(GONE);
                String icon="heart".equals(row[5])?"liked":"fresh".equals(row[5])?"burst":"settings";
                glyph=m.layer(glass,new Art(m,icon,ACCENT,Math.round(side*.72f)),F,F,0,0,0);
            }
            caption=roomForNote&&!row[2].isEmpty();
            note.setVisibility(caption?VISIBLE:INVISIBLE);
            note.setText(row[2]);
            if(textArea<117)fitWord(row[1]);
            label.setText(row[1]);
            setOnLongClickListener(null);setLongClickable(false);
            bind.action(this,row,fallback);
        }
        // Measure once when a slot is rebound, never during the scroll
        // transform. A long word should not split to fill a two-letter line.
        private void fitWord(String title){
            float longest=0;
            for(int start=0,end;start<title.length();start=end+1){
                end=title.indexOf(' ',start);
                if(end<0)end=title.length();
                longest=Math.max(longest,label.getPaint().measureText(title,start,end));
            }
            float desired=labelPixels;
            if(longest>0)desired=Math.min(desired,(dp(textArea)-1)*label.getTextSize()/longest);
            desired=Math.max(labelPixels*.88f,desired);
            if(Math.abs(desired-label.getTextSize())>.01f)
                label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,desired);
        }
        void layoutDepth(float proximity,float y){
            setTranslationY(y*density);
            light.top((side*.5f+21-6*proximity)*density,y*density);
            float scale=.87f+.13f*proximity;
            glass.setScaleX(scale);glass.setScaleY(scale);
            float labelsY=13+(1+scale)*side*.5f;
            note.setScaleX(scale);note.setScaleY(scale);note.setTranslationY(labelsY*density);
            float t=Math.max(12,textArea/8.1f);
            float size=Math.min(14+proximity,t)/Math.min(15,t);
            label.setScaleX(size);label.setScaleY(size);
            label.setTranslationY((labelsY+(caption?noteHeight:0))*density);
        }
    }
}
