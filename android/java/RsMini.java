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
    // Only the dock has a single narrow line. Keep the complete explanation
    // on the player screen and in the touch target's accessible description.
    private static void fitError(TextView detail,String reason,int width){
        Paint paint=detail.getPaint();
        int room=dp(width)-1;
        if(paint.measureText(reason)<=room)return;
        String brief;
        if(reason.startsWith("Нет подключения"))brief="Нет связи";
        else if(reason.startsWith("Сервис долго"))brief="Нет ответа";
        else if(reason.startsWith("Сессия истекла"))brief="Войди снова";
        else if(reason.startsWith("Слишком много запросов"))brief="Попробуй позже";
        else if(reason.startsWith("Включён офлайн"))brief="Офлайн";
        else if(reason.startsWith("Звук занят"))brief="Звук занят";
        else if(reason.startsWith("Нет доступа к аудиовыходу"))brief="Проверь выход звука";
        else if(reason.startsWith("Не удалось воспроизвести"))brief="Ошибка трека";
        else{
            int dot=reason.indexOf(". ");
            brief=dot>0?reason.substring(0,dot):"Ошибка плеера";
        }
        if(paint.measureText(brief)>room)brief=paint.measureText("Ошибка")<=room?"Ошибка":"Сбой";
        detail.setText(brief);
    }
    static FrameLayout build(Main m,int width,boolean player){
        return build(m,width,player,null);
    }
    // Only the small phone dock can be shared across pages. A header or a
    // lyrics overlay has callbacks tied to the screen that created it.
    static final class Dock extends LinearLayout {
        final Main host;
        final Overlay controls=new Overlay();
        private int span,owner;
        private Track song;
        private String palette,failure;
        private boolean saved,art;
        private Typeface font;

        Dock(Main main){
            super(main);host=main;
            setGravity(Gravity.CENTER_HORIZONTAL|Gravity.BOTTOM);
            setPadding(0,0,0,dp(6));
        }
        void bind(int width){
            Track now=current();
            boolean cover=Artwork.visible()&&width>=250;
            boolean local=now.local()||Offline.saved(now);
            String error=Playback.playing()?"":Playback.error;
            if(song==now&&span==width&&owner==Net.epoch&&palette.equals(Art.paletteKey())&&
                error.equals(failure)&&cover==art&&local==saved&&font==type(700)&&!host.changingSong){
                controls.button.transport(Playback.playing());
                controls.signal();
                controls.strip.animationPolicy();
                // Its thumbnail can have completed while the view was detached.
                if(controls.cover!=null)host.artwork(controls.cover,now,144);
                return;
            }
            removeAllViews();
            song=now;span=width;owner=Net.epoch;palette=Art.paletteKey();failure=error;
            saved=local;art=cover;font=type(700);controls.cover=null;
            host.add(this,build(host,width,false,null,controls),width,64);
        }
        void retire(){
            if(getParent()!=null||isAttachedToWindow()||host.isFinishing()||owner!=Net.epoch||song==null||song!=current())return;
            // Do not carry a partially dragged or faded title into the next page.
            controls.slide.animate().cancel();
            controls.slide.setTranslationX(0);controls.slide.setAlpha(1f);
            cancelPendingInputEvents();setPressed(false);jumpDrawablesToCurrentState();
            host.stash(this);
        }
    }
    static String codec(String format){
        int sep=format.indexOf(" · ");
        String tag=sep<0?format:format.substring(0,sep);
        switch(tag){
            case "FLAC":case "ALAC":case "MP3":case "AAC":case "WAV":
            case "OGG":case "Opus":case "OPUS":case "M4A":case "PCM":return tag;
            default:return "";
        }
    }
    static final class Overlay {
        Art button;
        SeekStrip strip;
        CoverView cover;
        View slide;
        TextView badge,artist;
        View target;
        String description;
        int lineWidth,revision;
        Track owner;
        void signal(){
            if(owner==null||owner!=current()||Playback.signalRevision==revision)return;
            revision=Playback.signalRevision;
            String value=codec(Playback.formatFor(owner));
            target.setContentDescription(value.isEmpty()?description:description+". "+value);
            if(badge==null||value.contentEquals(badge.getText()))return;
            badge.setText(value);
            badge.setVisibility(value.isEmpty()?View.GONE:View.VISIBLE);
            if(artist==null)return; // badge is on the cover, artist width is unchanged
            ViewGroup.LayoutParams lp=artist.getLayoutParams();
            lp.width=dp(lineWidth-(value.isEmpty()?0:43));
            artist.setLayoutParams(lp);
        }
        void sync(){
            signal();
            if(button!=null)button.transport(Playback.playing());
            if(strip!=null)strip.set(Playback.elapsed(),Playback.duration(),Playback.visualSpeed());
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
        int start=cover?66:16,ink=player?WHITE:PAPER,mark=player?ACCENT:MARK;
        panel.setBackground(background(t,cover,player));panel.setClipToOutline(true);
        FrameLayout tap=m.layer(panel,new FrameLayout(m),width-actions,64,0,0,0);
        tap.setClipChildren(true);
        FrameLayout slide=m.layer(tap,new FrameLayout(m),width-actions-4,64,0,0,0);
        if(controls!=null)controls.slide=slide;
        if(cover){
            CoverView sleeve=m.layer(slide,new CoverView(m),46,46,0,8,8);
            if(controls!=null)controls.cover=sleeve;
            m.artwork(sleeve,t,144);sleeve.setBackground(rounded(0x10ffffff,dp(13)));sleeve.setClipToOutline(true);
        }
        boolean failed=!Playback.error.isEmpty()&&!Playback.playing();
        boolean saved=Offline.saved(t)||t.local();
        String byline=failed?Playback.error:t.artist;
        int text=Math.max(1,width-actions-4-start);
        int name=Math.min(31,m.lineBox(26)),artist=Math.min(27,m.lineBox(22));
        int bottom=32+(name-26)/2;
        m.layer(slide,m.one(t.title,16,700,ink),text,name,0,start,
            byline.isEmpty()&&!saved?(64-name)/2:bottom-name+1);
        if(saved)m.layer(slide,new Art(m,"check",mark,15),15,15,0,start,bottom+(artist-15)/2);
        int secondary=failed?(player?ERROR_ON_DARK:DANGER):(ink&0xffffff)|0xc2000000;
        int lineWidth=Math.max(1,text-(saved?18:0));
        TextView detail=m.layer(slide,m.one(byline,14,500,secondary),
            lineWidth,artist,0,start+(saved?18:0),bottom);
        if(failed)fitError(detail,byline,lineWidth);
        String description=byline.isEmpty()?t.title:t.title+", "+byline;
        if(!player)m.hit(tap,"player","Открыть плеер. "+description);
        else{
            tap.setContentDescription("Вернуться к плееру. "+description);
            tap.setOnClickListener(v->{if(reveal!=null)reveal.run();else if(m.scroll!=null)m.scroll.smoothScrollTo(0,0);});
        }
        if(controls!=null){
            controls.badge=null;controls.artist=null;
            controls.owner=failed?null:t;
            controls.target=tap;
            controls.description=tap.getContentDescription()==null?description:tap.getContentDescription().toString();
            controls.revision=Playback.signalRevision-1;
            // Keep the title and favorite/play targets at full width. Only
            // shorten the artist when a real decoder label is available.
            boolean onCover=cover&&(byline.isEmpty()||lineWidth<106);
            if(!failed&&(onCover||!byline.isEmpty()&&lineWidth>=82)){
                TextView badge=m.layer(slide,m.one("",10,800,onCover?0xffffffff:mark),38,17,0,
                    onCover?13:start+text-38,onCover?36:bottom+(artist-17)/2);
                badge.setAutoSizeTextTypeUniformWithConfiguration(8,10,1,android.util.TypedValue.COMPLEX_UNIT_DIP);
                badge.setGravity(Gravity.CENTER);
                badge.setBackground(rounded(onCover?0xe5101015:(mark&0xffffff)|0x1d000000,dp(5)));
                badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                badge.setVisibility(View.GONE);
                controls.badge=badge;controls.lineWidth=lineWidth;
                if(!onCover)controls.artist=detail;
            }
            controls.signal();
        }
        if(m.changingSong)RsMotion.reveal(slide,dp(8),0);
        new RsStrip(m,tap,slide,t);
        if(actions==104){
            Art heart=m.heart(player);
            m.layer(panel,heart,48,48,0,width-104,7);
        }
        String glyph=Playback.playing()?"pause":"play",label=Playback.playing()?"Пауза":"Играть";
        Art button=m.layer(panel,controls==null?m.icon(glyph,"play",label,ON_ACCENT,24):
            m.hit(new Art(m,glyph,ON_ACCENT,24),"play",label),48,48,0,width-56,7);
        button.setBackground(new InsetDrawable(primaryFill(dp(20)),dp(4)));
        SeekStrip strip=m.layer(panel,new SeekStrip(m),F,6,Gravity.BOTTOM,0,0);
        strip.mini(mark,ink);
        strip.set(Playback.elapsed(),Playback.duration(),Playback.visualSpeed());
        if(controls==null)m.strip=strip;
        else{controls.button=button;controls.strip=strip;}
        return panel;
    }
}
