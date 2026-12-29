package app.local.yandexmusicbld;

import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;

/** Same touch targets on the tab bar and when the full player's controls
 * have scrolled out of view. There is only one seek indicator at a time. */
final class RsMini {
    static int average(Track t){
        String tint=t.look(0);
        if(tint.length()==6)try{return Color.parseColor("#"+tint);}catch(IllegalArgumentException ignored){}
        return 0xff1f1f1f;
    }
    static GradientDrawable background(Track t,boolean art,boolean player){
        int base=player&&!on("amoled")?0xff1a1a1f:MINI;
        int rgb=average(t);
        int hi=Math.max(1,Math.max(Color.red(rgb),Math.max(Color.green(rgb),Color.blue(rgb))));
        int glow=on("amoled")||!art?base:Main.mix(base,rgb,player||!light?Math.min(.32f,44f/hi):.13f);
        GradientDrawable bg=new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,new int[]{glow,base,base});
        if(android.os.Build.VERSION.SDK_INT>=29)bg.setColors(new int[]{glow,base,base},new float[]{0,.88f,1});
        bg.setCornerRadius(dp(20));bg.setStroke(Math.max(1,dp(1)),player?0x1affffff:LINE);
        return bg;
    }
    static FrameLayout build(Main m,int width,boolean player){
        return build(m,width,player,null);
    }
    static final class Overlay {
        Art button;
        SeekStrip strip;
        boolean liked;
        void sync(){
            if(button!=null)button.transport(Playback.playing());
            if(strip!=null)strip.set(Playback.elapsed(),Playback.duration());
        }
    }
    static FrameLayout build(Main m,int width,boolean player,Runnable reveal){
        return build(m,width,player,reveal,null);
    }
    static FrameLayout build(Main m,int width,boolean player,Runnable reveal,Overlay controls){
        Track t=current();if(t==null)return null;
        FrameLayout panel=new FrameLayout(m);
        int actions=width>=240?104:56;
        boolean cover=Artwork.visible()&&width>=250;
        boolean silk=!player&&"testing".equals(m.page);
        int start=cover?66:16,ink=player||silk?WHITE:PAPER,mark=silk?SCARLET:player?ACCENT:MARK;
        panel.setBackground(silk?rounded(0xff251d23,dp(20)):background(t,cover,player));panel.setClipToOutline(true);
        FrameLayout tap=m.layer(panel,new FrameLayout(m),width-actions,64,0,0,0);
        tap.setClipChildren(true);
        FrameLayout slide=m.layer(tap,new FrameLayout(m),width-actions-4,64,0,0,0);
        if(cover){
            CoverView sleeve=m.layer(slide,new CoverView(m),46,46,0,8,8);
            m.artwork(sleeve,t,144);sleeve.setBackground(rounded(0x10ffffff,dp(13)));sleeve.setClipToOutline(true);
        }
        boolean failed=!Playback.error.isEmpty()&&!Playback.playing();
        boolean saved=Offline.saved(t)||t.local();
        String byline=failed?Playback.error:t.artist;
        int text=Math.max(1,width-actions-4-start);
        m.layer(slide,m.one(t.title,16,700,ink),text,26,0,start,byline.isEmpty()&&!saved?19:7);
        if(saved)m.layer(slide,new Art(m,"check",mark,15),15,15,0,start,35);
        m.layer(slide,m.one(byline,14,500,failed?DANGER:(ink&0xffffff)|0xc2000000),Math.max(1,text-(saved?18:0)),22,0,start+(saved?18:0),32);
        if(!player)m.hit(tap,"player","Открыть плеер. "+t.title+", "+t.artist);
        else{
            tap.setContentDescription("Вернуться к плееру. "+t.title);
            tap.setOnClickListener(v->{if(reveal!=null)reveal.run();else if(m.scroll!=null)m.scroll.smoothScrollTo(0,0);});
        }
        new RsStrip(m,tap,slide,t);
        if(actions==104){
            boolean liked=likes.contains(t.id);
            Art heart=silk?m.icon(liked?"liked":"like","like",liked?"Убрать из лайков":"Мне нравится",liked?SCARLET:WHITE,23):m.heart(player);
            m.layer(panel,heart,48,48,0,width-104,7);
        }
        String glyph=Playback.playing()?"pause":"play",label=Playback.playing()?"Пауза":"Играть";
        Art button=m.layer(panel,controls==null?m.icon(glyph,"play",label,silk?WHITE:ON_ACCENT,24):
            m.hit(new Art(m,glyph,ON_ACCENT,24),"play",label),48,48,0,width-56,7);
        button.setBackground(new InsetDrawable(silk?rounded(0x22ffffff,dp(20)):primaryFill(dp(20)),dp(4)));
        button.setOnTouchListener((v,e)->{
            if(RsStrip.effects())v.animate().scaleX(e.getActionMasked()==MotionEvent.ACTION_DOWN?.925f:1)
                .scaleY(e.getActionMasked()==MotionEvent.ACTION_DOWN?.925f:1).setInterpolator(RsStrip.EASE).setDuration(150).start();
            return false;
        });
        SeekStrip strip=m.layer(panel,new SeekStrip(m),Math.max(1,width-36),2,0,18,61);
        strip.setBackground(rounded((ink&0xffffff)|0x1affffff,dp(1)));strip.tint(mark);
        strip.set(Playback.elapsed(),Playback.duration());
        if(controls==null)m.strip=strip;
        else{controls.button=button;controls.strip=strip;controls.liked=likes.contains(t.id);}
        return panel;
    }
}
