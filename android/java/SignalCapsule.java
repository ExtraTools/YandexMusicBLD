package app.local.yandexmusicbld;

import android.graphics.*;
import android.view.*;
import android.widget.*;
import android.util.TypedValue;
import android.view.accessibility.AccessibilityManager;
import java.util.ArrayList;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;

/** A non-modal overlay above the player. The preference selector remains
 * accessible from the player controls and settings, never from this label. */
final class SignalCapsule extends LinearLayout {
    private final Main host;
    private final Track song;
    private final String page;
    private final TextView first,second;
    private final Runnable timeout=()->dismiss(true);
    private boolean closing;
    private boolean opening;
    private String previous="";
    private final boolean inline;
    static void bind(Main host,View target,TextView value){
        // The player header survives a queue step. Resolve the current
        // selection at refresh and tap time. A home tile still owns its song.
        host.hit(target,"","Качество звука · "+value.getText());
        host.refreshSignal=()->refreshLabel(target,value,current());
        target.setOnClickListener(v->toggle(host,current(),null,host.root));
    }
    private static void refreshLabel(View target,TextView value,Track song){
        if(song==null||song!=current())return;
        String next=caption(song);
        if(!next.contentEquals(value.getText())){
            value.setText(next);
            target.setContentDescription("Качество звука · "+next);
        }
    }
    static void bindHome(Main host,FrameLayout slot,View target,TextView value,Track song){
        host.hit(target,"","Качество звука · "+value.getText());
        host.refreshSignal=()->refreshLabel(target,value,song);
        target.setOnClickListener(v->toggle(host,song,slot,host.root));
        // A metadata refresh can rebind the stage while the details are open.
        // Move the existing capsule into the new slot, preserving its timeout.
        SignalCapsule active=host.capsule;
        if(slot!=null&&active!=null&&active.inline&&!active.closing&&active.song==song){
            if(active.getParent() instanceof ViewGroup)((ViewGroup)active.getParent()).removeView(active);
            active.attachInline(slot);
        }
    }
    static String caption(Track song){
        if(song==null)return "О треке";
        String text=Playback.signal(song,"signalChip");
        // A restored queue or a preview can be paused indefinitely.
        // Only show a busy state while a decoder is actually opening.
        return "Определяем…".equals(text)&&!Playback.opening(song)?"О треке":text;
    }
    private SignalCapsule(Main m,Track track,boolean inline){
        super(m);host=m;song=track;page=m.page;this.inline=inline;
        setOrientation(HORIZONTAL);setGravity(Gravity.CENTER_VERTICAL);
        setPadding(dp(inline?15:9),0,dp(16),0);
        setBackground(panel(0xff141219,inline?22:30,0x28ffffff));setElevation(dp(inline?1:6));
        if(inline)m.add(this,new SignalMark(m,ACCENT,true),21,24);
        else if(Artwork.visible()){
            CoverView art=m.add(this,new CoverView(m),42,42);
            m.artwork(art,song,135);
            art.setBackground(rounded(0xff302425,dp(21)));art.setClipToOutline(true);
        }else m.add(this,new Art(m,"burst",ACCENT,26),42,42);
        m.spacer(this,12);
        LinearLayout info=m.add(this,m.col(),0,F,1);info.setGravity(Gravity.CENTER_VERTICAL);
        first=m.add(info,m.one("",15,800,WHITE),F,inline?20:23);
        second=m.add(info,m.one("",12,550,0xffc7c5cb),F,inline?17:19);
        first.setAutoSizeTextTypeUniformWithConfiguration(11,inline?14:15,1,TypedValue.COMPLEX_UNIT_DIP);
        second.setAutoSizeTextTypeUniformWithConfiguration(10,12,1,TypedValue.COMPLEX_UNIT_DIP);
        m.spacer(this,7);
        if(inline)m.add(this,new Art(m,"collapse",0xaaeeeeee,12),14,20);
        else m.add(this,new SignalMark(m,ACCENT,true),28,26);
        setOnClickListener(v->dismiss(true));setFocusable(true);
        setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        setTag("signal-capsule");
    }
    void refresh(){
        if(!host.active||!host.page.equals(page)||current()!=song){dismiss(false);return;}
        String spec=Playback.signal(song,"signalTile");
        boolean pending=Playback.opening(song);
        if(spec.equals(previous)&&pending==opening)return;
        previous=spec;opening=pending;
        String[] p=spec.split("\t",-1);
        if(p.length!=5)return;
        String codec=p[0].startsWith("save:")||p[0].startsWith("Формат пока")?"Аудио":p[0];
        String heading=codec+(p[1].isEmpty()?"":"  ·  "+p[1]);
        if(!p[4].isEmpty()&&!heading.contains(p[4]))heading+="  ·  "+p[4];
        ArrayList<String> details=new ArrayList<>();
        if(!p[3].isEmpty())details.add(p[3]);
        if(!p[2].isEmpty()&&(inline||p[3].isEmpty()||!p[3].contains("  ·  ")))details.add(p[2]);
        String sub=details.isEmpty()?song.title:String.join("  ·  ",details);
        if("Аудио".equals(codec)){
            heading=song.title;
            sub=opening?"Определяем качество…":song.artist.isEmpty()?"Качество появится при запуске":song.artist;
        }
        first.setText(heading);second.setText(sub);
        setContentDescription(heading+". "+sub+". Свернуть");
    }
    private void attachInline(FrameLayout slot){
        slot.getChildAt(0).setVisibility(INVISIBLE);
        slot.addView(this,new FrameLayout.LayoutParams(F,dp(44),Gravity.CENTER));
    }
    static void toggle(Main host,Track song,FrameLayout slot,View root){
        if(host.capsule!=null){host.capsule.dismiss(true);return;}
        if(song==null||song!=current()||!host.active||root==null||!root.isAttachedToWindow())return;
        host.capsule=new SignalCapsule(host,song,slot!=null);
        host.capsule.reveal(slot,root);
    }
    private void reveal(FrameLayout slot,View root){
        if(inline)attachInline(slot);
        else{
            if(!(root.getParent() instanceof FrameLayout)){host.capsule=null;return;}
            FrameLayout parent=(FrameLayout)root.getParent();
            int w=Math.min(dp(280),root.getWidth()-root.getPaddingLeft()-root.getPaddingRight()-dp(20));
            if(w<=0){host.capsule=null;return;}
            FrameLayout.LayoutParams params=new FrameLayout.LayoutParams(w,dp(60),Gravity.TOP|Gravity.CENTER_HORIZONTAL);
            params.topMargin=root.getPaddingTop()+Math.max(dp(48),host.header.getHeight())+dp(5);
            params.leftMargin=root.getPaddingLeft();params.rightMargin=root.getPaddingRight();
            parent.addView(this,params);
        }
        refresh();
        if(RsStrip.effects()){
            setAlpha(inline?.45f:0f);setScaleX(.95f);setScaleY(.95f);setTranslationY(inline?0:-dp(8));
            animate().alpha(1).scaleX(1).scaleY(1).translationY(0).setDuration(240).setInterpolator(RsStrip.EASE).start();
        }
        int delay=4400;
        AccessibilityManager a=host.getSystemService(AccessibilityManager.class);
        if(a!=null&&android.os.Build.VERSION.SDK_INT>=29)
            delay=a.getRecommendedTimeoutMillis(delay,AccessibilityManager.FLAG_CONTENT_TEXT|AccessibilityManager.FLAG_CONTENT_CONTROLS);
        postDelayed(timeout,delay);
    }
    void dismiss(boolean animate){
        removeCallbacks(timeout);
        if(animate&&closing)return;
        closing=true;animate().cancel();
        if(animate&&RsStrip.effects()&&isAttachedToWindow()){
            animate().alpha(0).scaleX(.96f).scaleY(.96f).translationY(inline?0:-dp(6)).setDuration(155)
                .setInterpolator(RsMotion.RETURN).withEndAction(this::detach).start();
        }else detach();
    }
    private void detach(){
        if(host.capsule==this)host.capsule=null;
        if(getParent() instanceof ViewGroup){
            ViewGroup group=(ViewGroup)getParent();
            group.removeView(this);
            if(inline&&group.getChildCount()>0)group.getChildAt(0).setVisibility(VISIBLE);
        }
    }
}
