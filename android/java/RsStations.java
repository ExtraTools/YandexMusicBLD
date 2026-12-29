package app.local.yandexmusicbld;

import android.graphics.Color;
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
    private final int step,extent,slotWidth,slotHeight;
    private final float density,curve;
    private final boolean effects;
    private final Band band;
    private final Slot[] pool;
    private final Bind bind;
    private List<String[]> rows=Collections.emptyList();
    private boolean fallback,placed,touch;
    private float offset;
    private int home;
    private Runnable pending;
    private final Runnable settled=()->{
        if(!touch&&pending!=null){Runnable job=pending;pending=null;job.run();}
    };
    RsStations(Main host,int w,int h,boolean landscape,float saved,Bind callback){
        super(host);
        m=host;bind=callback;
        // Card geometry is a pure function of the scroll offset. Android's
        // animator scale mustn't change the resting positions in landscape.
        effects=on("transitions")&&!on("eco");
        String[] parts=call("rsStations","width",w,"height",h,"wide",landscape?1:0,"animate",effects?1:0).split("\t");
        step=dp(Integer.parseInt(parts[0]));slotWidth=step+dp(3);slotHeight=dp(h);
        extent=dp(w);density=getResources().getDisplayMetrics().density;
        curve=Integer.parseInt(parts[2])/150f;offset=saved;
        setHorizontalScrollBarEnabled(false);setOverScrollMode(OVER_SCROLL_NEVER);
        setHorizontalFadingEdgeEnabled(false);setSmoothScrollingEnabled(true);
        band=new Band();addView(band,new LayoutParams(F,F));
        pool=new Slot[Integer.parseInt(parts[1])];
        for(int i=0;i<pool.length;i++){
            Slot tile=pool[i]=new Slot();
            band.addView(tile,new FrameLayout.LayoutParams(slotWidth,slotHeight));
        }
    }
    private final class Band extends FrameLayout {
        Band(){super(m);}
        @Override protected void onMeasure(int ws,int hs){
            int longWidth=extent+(400*Math.max(1,rows.size())-1)*step;
            super.onMeasure(MeasureSpec.makeMeasureSpec(longWidth,MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(slotHeight,MeasureSpec.EXACTLY));
        }
    }
    void bind(List<String[]> list,boolean standard){
        if(touch){pending=()->bind(list,standard);return;}
        if(!rows.isEmpty()&&!fallback&&!list.isEmpty()){
            int near=Math.round(position()),old=Math.floorMod(near,rows.size());
            String id=rows.get(old)[0];
            float fraction=position()-near;
            offset=1;
            for(int i=0;i<list.size();i++)if(Objects.equals(id,list.get(i)[0])){offset=i+fraction;break;}
        }else if(fallback)offset=1;
        rows=new ArrayList<>(list);fallback=standard;
        home=200*rows.size();placed=false;
        for(Slot slot:pool)slot.item=null;
        band.requestLayout();requestLayout();
    }
    float position(){return placed?getScrollX()/(float)step-home:offset;}
    int slots(){return pool.length;}
    @Override protected void onLayout(boolean changed,int left,int top,int right,int bottom){
        super.onLayout(changed,left,top,right,bottom);
        if(!placed&&!rows.isEmpty()){
            placed=true;
            scrollTo(Math.round((home+offset%rows.size())*step),0);
        }
        place();
    }
    @Override protected void onScrollChanged(int x,int y,int oldX,int oldY){
        super.onScrollChanged(x,y,oldX,oldY);
        if(placed)place();
        if(pending!=null&&!touch){removeCallbacks(settled);postDelayed(settled,100);}
    }
    @Override public boolean dispatchTouchEvent(MotionEvent event){
        int a=event.getActionMasked();
        if(a==MotionEvent.ACTION_DOWN){touch=true;removeCallbacks(settled);}
        boolean handled=super.dispatchTouchEvent(event);
        if(a==MotionEvent.ACTION_UP||a==MotionEvent.ACTION_CANCEL){
            touch=false;if(pending!=null)postDelayed(settled,100);
        }
        return handled;
    }
    @Override protected void onDetachedFromWindow(){
        removeCallbacks(settled);pending=null;touch=false;super.onDetachedFromWindow();
    }
    private void place(){
        if(!placed||rows.isEmpty()||getWidth()<=0)return;
        int first=getScrollX()/step-(pool.length-1)/2;
        for(int k=0;k<pool.length;k++){
            int ordinal=first+k;
            Slot slot=pool[Math.floorMod(ordinal,pool.length)];
            if(ordinal<0||ordinal>=400*rows.size()){slot.setVisibility(INVISIBLE);continue;}
            slot.setVisibility(VISIBLE);
            int i=ordinal%rows.size();String[] row=rows.get(i);
            if(row!=slot.item)slot.fill(row);
            float d=Math.abs(ordinal*step-getScrollX())/density;
            float proximity=effects?Math.max(0,1-d/148f):1;
            float arc=Math.min(d,277);
            float top=8+curve*(286.3f-(float)Math.sqrt(277.5f*277.5f-arc*arc));
            slot.setTranslationX((getWidth()-slotWidth)*.5f+ordinal*step);
            slot.layoutDepth(proximity,top);
        }
    }

    private final class Slot extends FrameLayout {
        final StationLight light=new StationLight(getResources());
        final FrameLayout glass;
        final CoverView art;
        final TextView label,note;
        final int textArea;
        String[] item;
        Art glyph;
        Slot(){
            super(m);
            setClipChildren(false);setBackground(light);
            glass=m.layer(this,new FrameLayout(m),64,64,Gravity.CENTER_HORIZONTAL,0,8);
            art=m.layer(glass,new CoverView(m),F,F,0,0,0);
            textArea=Math.max(58,Math.round(slotWidth/density)-12);
            note=m.layer(this,m.one("",12,500,0xccffffff),textArea,18,Gravity.CENTER_HORIZONTAL,0,0);
            note.setGravity(Gravity.CENTER_HORIZONTAL|Gravity.TOP);
            float maxText=Math.max(12,Math.min(15,textArea/8.1f));
            label=m.layer(this,m.txt("",maxText,600,WHITE),textArea,textArea<117?57:39,Gravity.CENTER_HORIZONTAL,0,0);
            label.setMaxLines(textArea<117?3:2);label.setEllipsize(TextUtils.TruncateAt.END);
            label.setGravity(Gravity.CENTER_HORIZONTAL|Gravity.TOP);
            label.setIncludeFontPadding(false);
            label.setPivotY(0);note.setPivotY(0);
            setFocusable(true);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        }
        void fill(String[] row){
            item=row;
            int color=0xff4f6c9b;
            if(row[4].matches("#?[A-Fa-f0-9]{6}"))
                color=StationLight.palette(Color.parseColor(row[4].startsWith("#")?row[4]:"#"+row[4]));
            light.tint(color);
            boolean round="artist".equals(row[5]);
            int radius=round?32:14;
            glass.setBackground(rounded(0x14ffffff,dp(radius)));glass.setClipToOutline(true);
            glass.setForeground(panel(0,radius,0x56ffffff));
            if(glyph!=null){glass.removeView(glyph);glyph=null;}
            if(Artwork.visible()&&!fallback&&!row[3].isEmpty()){
                art.setVisibility(VISIBLE);
                Artwork.card(art,row[3],190,round);
                art.setBackground(rounded(0x14ffffff,dp(radius)));
            }else{
                art.setTag(null);art.setImageDrawable(null);art.setVisibility(GONE);
                String icon=!fallback?"burst":"heart".equals(row[5])?"liked":"all".equals(row[5])?"radio":"settings";
                glyph=m.layer(glass,new Art(m,icon,fallback?ACCENT:0xcbffffff,36),F,F,0,0,0);
            }
            note.setText(row[2]);label.setText(row[1]);
            setOnLongClickListener(null);setLongClickable(false);
            bind.action(this,row,fallback);
        }
        void layoutDepth(float proximity,float y){
            setTranslationY(y*density);
            light.top((51-8*proximity)*density,y*density);
            float scale=.85f+.15f*proximity;
            glass.setScaleX(scale);glass.setScaleY(scale);
            float labelsY=45+scale*32;
            boolean caption=!item[2].isEmpty()&&slotHeight/density-y-labelsY>=63;
            note.setVisibility(caption?VISIBLE:INVISIBLE);
            note.setScaleX(scale);note.setScaleY(scale);note.setTranslationY(labelsY*density);
            float t=Math.max(12,textArea/8.1f);
            float size=Math.min(14+proximity,t)/Math.min(15,t);
            label.setScaleX(size);label.setScaleY(size);
            label.setTranslationY((labelsY+(caption?18:0))*density);
        }
    }
}
