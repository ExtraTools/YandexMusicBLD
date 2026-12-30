package app.local.yandexmusicbld;

import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.text.TextPaint;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** Mobile RS wave. Blood calculates the anchors in safe, density independent
 * coordinates. The album, text and control slots never wait for the network. */
final class RsHome {
    private final Main m;
    private Track song;
    private final String origin=get("origin"),stationId=get("station");
    private final boolean showArt=Artwork.visible();
    private FrameLayout face,album,titleBox,signalSlot,signalTap;
    private TextView signalValue;
    private TrackName trackName;
    private float titleSize;
    private Art heart;
    private FrameLayout profile;
    private View updateDot;
    private CoverView cover;
    private boolean separatesHeader;
    private int nameTop,nameHeight;
    private final boolean playing,started,online,preview;
    private FrameLayout stage;
    private int w,h,col,left,edge,art,size,track;
    RsHome(Main host){
        m=host;playing=Playback.playing();
        online=Net.signed()&&!on("offline");
        Track selected=current();
        song=selected==null&&online?FirstWave.preview():selected;
        preview=selected==null&&song!=null;
        started=selected!=null&&(Playback.self!=null||Playback.elapsed()>0);
    }
    void render(String caption){
        w=m.contentWidth();
        String[] parts=call("rsWave","width",w,"height",m.viewport(true)-m.bottomTabs(),
            "current",started?1:0,"hideArt",Artwork.visible()?0:1,"safe",1,
            "top",Math.round(m.root.getPaddingTop()/m.getResources().getDisplayMetrics().density),
            "wide",m.wideWave()?1:0).split("\t");
        h=Integer.parseInt(parts[0]);left=Integer.parseInt(parts[1]);col=Integer.parseInt(parts[2]);
        edge=Integer.parseInt(parts[3]);art=Integer.parseInt(parts[4]);size=Integer.parseInt(parts[5]);track=Integer.parseInt(parts[6]);
        int name=Integer.parseInt(parts[7]),height=Integer.parseInt(parts[8]),wheelX=Integer.parseInt(parts[11]);
        m.header.setVisibility(View.GONE);
        m.scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        stage=m.add(m.body,new FrameLayout(m),F,h);
        face=m.layer(stage,new FrameLayout(m),F,F,0,0,0);
        boolean bell=m.news.available()&&on("announcements");
        int from=Math.max(left,58),to=Math.min(left+col,w-(bell?104:58));
        int room=Math.max(1,to-from);
        String station="";
        boolean fromQueue=false,reset=false;
        if(online&&song!=null&&!preview){
            String[] source=NowPlaying.origin();
            fromQueue=!on("wave")||!"wave".equals(source[0]);
            // A playlist retains its own source. Do not reuse the previous
            // station's icon or start radio just by opening the Home tab.
            if(fromQueue)station="Моя волна";
            else{
                reset=!get("waveOptions").isEmpty()||!stationId.isEmpty()&&!"user:onyourwave".equals(stationId)
                    ||!"Моя волна".equals(source[3])&&!source[3].isEmpty();
                if(started||reset)station=source[3].isEmpty()?"Моя волна":source[3];
            }
        }
        // On a wide screen the station fits over the carousel. Keep the
        // passive wordmark in the left column and reserve both hit areas.
        boolean compact=!station.isEmpty()&&(height<24?art<100:name<100&&name+height<130);
        int rightRoom=w-(bell?104:58)-wheelX-6;
        if(compact&&wheelX>0&&rightRoom>=112&&Integer.parseInt(parts[12])>=48){
            m.layer(stage,new WaveWordmark(m),room,48,0,from,2);
            stationBadge(station,wheelX+6,rightRoom,2,fromQueue,reset);
        }else if(compact)stationBadge(station,from,room,2,fromQueue,reset);
        else{
            m.layer(stage,new WaveWordmark(m),room,48,0,from,2);
            if(!station.isEmpty()){
                stationBadge(station,left+12,col-24,52,fromQueue,reset);
                if(name<100){height-=100-name;name=100;}
            }
        }
        profileButton();
        if(bell)RsNews.home(m,stage,w);
        m.layer(stage,m.icon("search","search","Поиск",WHITE,24),48,48,0,w-52,2);
        nameTop=name;nameHeight=height;
        separatesHeader=!station.isEmpty()&&!compact;
        bindArtist();
        int cx=left+(col-size)/2;
        if(started){
            if(Artwork.visible()&&art>=88){
                album=m.layer(stage,new FrameLayout(m),size,size,0,cx,art);
                cover=m.layer(album,new CoverView(m).detail(),F,F,0,0,0);
                album.setForeground(panel(0,Math.min(22,size/4),0x24ffffff));
                bindCover();
            }
        }else play(cx,art,size);
        if(song!=null||!online||FirstWave.loading()||!Playback.error.isEmpty())now(song!=null?song.title:
            online?FirstWave.loading()?"Загрузка…":"Волна не загрузилась\nПовторить":caption);
        if("yes".equals(parts[10])&&song!=null)quality();
        int y=Integer.parseInt(parts[12]),railH=Integer.parseInt(parts[13]);
        if(online)m.wheel.rs(stage,wheelX,y,w-wheelX,railH);
        else localCards(wheelX,y,w-wheelX,railH);
    }
    /** A skip within this queue never changes the safe area, navigation
     * tabs or station labels. Keep their live Views (including scroll and
     * touch state), and only rebind the artist, song and measured audio. */
    boolean changeTrack(Track next){
        if(!started||song==null||next==null||song==next||heart==null||m.strip==null||
                !stage.isAttachedToWindow()||titleBox.isPressed()||album!=null&&album.isPressed()||
                online!=(Net.signed()&&!on("offline"))||showArt!=Artwork.visible()||
                !origin.equals(get("origin"))||!stationId.equals(get("station")))return false;
        Track before=song;
        song=next;
        if(m.capsule!=null)m.capsule.dismiss(false);
        if(!before.artist.equals(song.artist)||!before.artistId.equals(song.artistId)||
                !before.look(3).equals(song.look(3)))bindArtist();
        if(album!=null)bindCover();
        titleBox.setContentDescription("Открыть плеер. "+song.title);
        trackName.animate().cancel();trackName.setTranslationX(0);trackName.setAlpha(1f);
        bindTitle();
        new RsStrip(m,titleBox,trackName,song);
        if(m.changingSong)RsMotion.reveal(trackName,dp(7),0);
        refreshHeart();
        if(signalSlot!=null){
            signalValue.setText(SignalCapsule.caption(song));
            SignalCapsule.bindHome(m,signalSlot,signalTap,signalValue,song);
        }
        return true;
    }
    boolean pending(){
        if(!online||song!=null||titleBox!=null||!stage.isAttachedToWindow())return false;
        now("Загрузка…");
        RsMotion.reveal(titleBox,0,dp(4));return true;
    }
    private void bindCover(){
        m.artwork(cover,song,Math.min(450,dp(size*1.35f)));
        cover.setBackground(rounded(0x2611101a,dp(Math.min(22,size/4))));cover.setClipToOutline(true);
        songGesture(album,"Открыть плеер. "+song.title);
    }
    private void bindTitle(){
        // A retained title can gain or lose badges even when the words match.
        // Start from the original font size, including the system font scale.
        trackName.song(song,song.title);
        if(trackName.getTextSize()!=titleSize)trackName.setTextSize(TypedValue.COMPLEX_UNIT_PX,titleSize);
        float space=trackName.getLayoutParams().width-trackName.getPaddingLeft()-trackName.getPaddingRight()-dp(1);
        float measured=trackName.getPaint().measureText(song.title);
        if(measured>space&&space>0){
            float fit=titleSize*space/measured;
            // Avoid shrinking long titles that would still be truncated.
            if(fit>=Math.max(dp(13),titleSize*.74f))trackName.setTextSize(TypedValue.COMPLEX_UNIT_PX,fit);
        }
    }
    private void bindArtist(){
        face.removeAllViews();
        int name=nameTop,height=nameHeight;
        if(height>=24){
            boolean headline=!started||song.artist.isEmpty();
            String text=headline?"Моя волна":song.artist;
            int portraitY=!separatesHeader?136:170;
            int ph=track-portraitY-12;
            boolean showPortrait=!headline&&ph>=size*2&&Artwork.visible()&&!song.look(3).isEmpty();
            if(showPortrait)name=portraitY-70;
            float fs=Math.min(headline?62:56,Math.min(height*.9f,col/(headline?6.4f:4.7f)));
            TextView title=label(text,fs,900,WHITE,col-(headline?0:32),height,left+(headline?0:16),name,19);
            title.setLetterSpacing(0);
            if(m.changingSong&&!headline)RsMotion.reveal(title,0,dp(7));
            if(RsResources.type(900,true)==null){
                title.getPaint().setFakeBoldText(true);
                title.setTextScaleX(1.09f);
            }
            TextPaint measure=new TextPaint(title.getPaint());
            measure.setTextSize(dp(56));
            float preferred=measure.measureText(text)/m.getResources().getDisplayMetrics().density;
            // Preserve a legible weight for collaborations. The additional
            // line expands upward into the free space, never displacing the
            // artwork or pushing the transport into the station selector.
            int ceiling=!separatesHeader?54:104;
            int extra=Math.min(54,name-ceiling);
            if(!headline&&!showPortrait&&extra>=28&&preferred*fs/56f>(col-32)*1.30f
                    &&text.indexOf(' ')>0){
                name-=extra;height+=extra;
                FrameLayout.LayoutParams slot=(FrameLayout.LayoutParams)title.getLayoutParams();
                slot.topMargin=dp(name);slot.height=dp(height);
                title.setSingleLine(false);
                title.setMaxLines(2);title.setHorizontallyScrolling(false);
                title.setBreakStrategy(android.text.Layout.BREAK_STRATEGY_BALANCED);
                title.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
                title.setEllipsize(android.text.TextUtils.TruncateAt.END);
                title.setLineSpacing(0f,.97f);
                title.setAutoSizeTextTypeUniformWithConfiguration(19,Math.min(54,height/2),1,TypedValue.COMPLEX_UNIT_DIP);
            }
            int shadeW=Math.round(Math.min(col*1.64f,headline?610:Math.max(232,preferred*1.72f)));
            int shadeH=headline?192:Math.max(108,Math.min(192,height*3));
            TitleShade shade=m.layer(face,new TitleShade(m),shadeW,shadeH,0,left+(col-shadeW)/2,
                name+(headline?32:height/2)-shadeH/2);
            // The contrast shade belongs behind the header and its actions,
            // especially in a short landscape window where the two overlap.
            face.removeView(shade);face.addView(shade,0);
            if(!headline&&online&&!song.artistId.isEmpty())m.hit(title,"currentArtist","Исполнитель · "+text);
            else if(online)m.hit(title,"tuner","Настроить Мою волну");
            if(showPortrait){
                int pw=Math.min(col-48,Math.round(ph*1.12f));
                ImageView portrait=m.layer(face,new ImageView(m){
                    @Override public void setImageBitmap(Bitmap bmp){
                        super.setImageBitmap(bmp);if(bmp==null)return;
                        if(getVisibility()!=VISIBLE&&isAttachedToWindow()&&getWindowVisibility()==VISIBLE&&RsStrip.effects()){
                            setAlpha(0f);animate().alpha(1f).setDuration(210).setInterpolator(RsStrip.EASE).start();
                        }
                        setVisibility(VISIBLE);
                    }
                },pw,ph,0,left+(col-pw)/2,portraitY);
                portrait.setVisibility(View.INVISIBLE);
                Artwork.card(portrait,song.look(3).replace("%%","orig"),Math.min(800,dp(ph)),false);
                portrait.setScaleType(ImageView.ScaleType.FIT_CENTER);portrait.setBackground(null);
                if(online&&!song.artistId.isEmpty())m.hit(portrait,"currentArtist","Исполнитель · "+text);
            }
        }
    }
    private TextView label(String name,float size,int weight,int color,int width,int height,int x,int y,int min){
        TextView title=m.layer(face,m.one(name,size,weight,color),width,height,0,x,y);
        if(size>32){android.graphics.Typeface font=RsResources.type(weight,true);if(font!=null)title.setTypeface(font);}
        title.setGravity(Gravity.CENTER);
        if(size>min)title.setAutoSizeTextTypeUniformWithConfiguration(min,Math.round(size),1,TypedValue.COMPLEX_UNIT_DIP);
        return title;
    }
    private void play(int x,int y,int side){
        String action=song==null&&!Net.signed()&&library.isEmpty()?"login":"play";
        Art button=m.layer(stage,m.icon(playing?"pause":"play",action,playing?"Пауза":"Играть",ON_ACCENT,
            side==56&&started?28:Math.max(23,Math.round(side*.46f))),side,side,0,x,y);
        button.setBackground(rounded(ACCENT,dp(side/2f)));button.setClipToOutline(true);
    }
    private void profileButton(){
        profile=m.layer(stage,new FrameLayout(m),48,48,0,4,2);
        m.layer(profile,new Art(m,"profile",0xe6ffffff,24),F,F,0,0,0);
        Profile.avatar(m,profile,32);
        m.hit(profile,"profile","Профиль");
        refreshUpdates();
    }
    void refreshUpdates(){
        if(profile==null)return;
        boolean fresh=Updates.next!=null||Updates.ready();
        if(fresh&&updateDot==null){
            updateDot=m.layer(profile,new View(m),10,10,0,30,8);
            updateDot.setBackground(rounded(ACCENT,dp(5)));
        }
        if(updateDot!=null)updateDot.setVisibility(fresh?View.VISIBLE:View.GONE);
        profile.setContentDescription(fresh?"Профиль. Доступно обновление":"Профиль");
    }
    void refreshHeart(){
        if(song==null||heart==null)return;
        boolean liked=likes.contains(song.id);
        heart.reaction(liked?"liked":"like",liked?ACCENT:preview?0xccffffff:WHITE);
        heart.setSelected(liked);
        heart.setContentDescription(liked?"Убрать из лайков":"Мне нравится");
    }
    // Same elliptical vignette as shared/ui/title_shade.slint. It softens
    // high-contrast wave frames without adding a black bar behind the name.
    private static final class TitleShade extends View {
        private final Paint fill=new Paint(Paint.ANTI_ALIAS_FLAG);
        TitleShade(Main m){
            super(m);
            fill.setShader(new RadialGradient(0,0,1,new int[]{0x800a0312,0x790a0312,0x4c0a0312,0x130a0312,0x000a0312},
                new float[]{0,.44f,.55f,.64f,.70f},Shader.TileMode.CLAMP));
        }
        @Override protected void onSizeChanged(int w,int h,int ow,int oh){
            Matrix matrix=new Matrix();matrix.setScale(w*.7071068f,h*.7071068f);
            matrix.postTranslate(w*.5f,h*.5f);fill.getShader().setLocalMatrix(matrix);
        }
        @Override protected void onDraw(Canvas c){c.drawRect(0,0,getWidth(),getHeight(),fill);}
    }
    private void now(String caption){
        int x=left+edge,width=col-2*edge;
        if(started){play(x,track,56);x+=62;width-=124;}
        FrameLayout surface=titleBox=m.layer(stage,new FrameLayout(m),width,56,0,x,track);
        surface.setBackground(rounded(0xd024202b,dp(28)));surface.setClipToOutline(true);
        if(song==null){
            boolean waiting=online&&FirstWave.loading();
            TextView word=m.layer(surface,m.txt(caption,15,600,WHITE),F,48,Gravity.CENTER,0,0);
            m.inset(word,16,0);word.setGravity(Gravity.CENTER);word.setMaxLines(2);
            // Both the reason and the retry action must fit in the fixed wave slot.
            if(!waiting)word.setAutoSizeTextTypeUniformWithConfiguration(dp(11),
                Math.max(dp(12),Math.round(word.getTextSize())),Math.max(1,dp(.5f)),TypedValue.COMPLEX_UNIT_PX);
            if(!waiting)m.hit(surface,online?"radio":!library.isEmpty()?"mix":"import",caption);
            return;
        }
        if(!started){
            if(Artwork.visible()){
                CoverView image=m.layer(surface,new CoverView(m),36,36,Gravity.LEFT|Gravity.CENTER_VERTICAL,10,0);
                m.artwork(image,song,130);
                image.setBackground(rounded(0x2611101a,dp(10)));image.setClipToOutline(true);
            }else m.layer(surface,new Art(m,"wave",ACCENT,24),56,56,0,0,0);
            if(song.local()||Offline.saved(song)){
                Art badge=m.layer(surface,new Art(m,"check",0xff151515,12),16,16,0,33,33);
                badge.setBackground(rounded(ACCENT,dp(8)));
            }
        }
        int margin=started?8:56;
        TrackName text=trackName=m.layer(surface,new TrackName(m,17,800,WHITE,true),Math.max(1,width-2*margin),F,0,margin,0);
        text.artworkBadge(!started);
        if(started){
            titleSize=text.getTextSize();
            bindTitle();
            m.hit(surface,"player","Открыть плеер. "+song.title);
            if(m.changingSong)RsMotion.reveal(text,dp(7),0);
            new RsStrip(m,surface,text,song);
            m.strip=m.layer(surface,new SeekStrip(m),F,8,Gravity.BOTTOM,0,0);
            m.strip.wave();
            m.strip.set(Playback.elapsed(),Playback.duration());
            heart=m.layer(stage,m.heart(true),56,56,0,left+col-edge-56,track);
            heart.setBackground(panel(0xce24202b,28,0x18ffffff));heart.setClipToOutline(true);
        }else{
            text.song(song,song.title);
            View area=m.layer(surface,new View(m),Math.max(1,width-56),56,0,0,0);
            if(preview){
                area.setContentDescription("Открыть плеер. "+song.title);
                area.setOnClickListener(v->FirstWave.open(m,song));Gestures.protect(area);
                boolean liked=likes.contains(song.id);
                heart=m.layer(surface,new Art(m,liked?"liked":"like",liked?ACCENT:0xccffffff,24),56,56,0,width-56,0);
                heart.setSelected(liked);
                heart.setContentDescription(liked?"Убрать из лайков":"Мне нравится");
                heart.setOnClickListener(v->{if(song==FirstWave.preview())Reactions.toggle(song,false);});
            }else{
                songGesture(area,"Открыть плеер. "+song.title);
                heart=m.layer(surface,m.heart(true),56,56,0,width-56,0);
            }
        }
    }
    private void songGesture(View view,String label){
        m.hit(view,"player",label);
        Gestures drag=new Gestures(m);
        view.setOnTouchListener((v,e)->{
            switch(e.getActionMasked()){
                case MotionEvent.ACTION_DOWN:drag.start(e,false);break;
                case MotionEvent.ACTION_CANCEL:drag.end(e,"art");break;
                case MotionEvent.ACTION_UP:
                    String action=drag.end(e,"art");
                    if(!action.equals("tap")){
                        v.setPressed(false);
                        if(song==current()&&(action.equals("prev")||action.equals("next")))m.act(action);
                        return true;
                    }
                    break;
                default:drag.move(e);
            }
            return false;
        });
    }
    static String signal(Track t){
        return call("signalCaption","format",Playback.formatFor(t));
    }
    private void stationBadge(String title,int start,int available,int y,boolean fromQueue,boolean reset){
        TextView name=m.one(title,14,700,WHITE);
        int end=reset?44:fromQueue?31:12;
        int target=(int)Math.ceil(name.getPaint().measureText(title)/m.getResources().getDisplayMetrics().density)+44+end;
        int span=Math.min(available,Math.min(354,Math.max(112,target)));
        LinearLayout row=m.layer(stage,m.row(),span,48,0,start+(available-span)/2,y);
        GradientDrawable glass=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xe52d202f,0xcd140f19,0xd4221626});
        glass.setCornerRadius(dp(18));glass.setStroke(Math.max(1,dp(.8f)),0x38ffffff);
        row.setBackground(new android.graphics.drawable.InsetDrawable(glass,0,dp(6.5f),0,dp(6.5f)));
        row.setPadding(dp(12),0,0,0);
        View symbol=reset?m.wheel.badge(title):new Art(m,"nav_wave",ACCENT,21);
        symbol.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        m.add(row,symbol,23,23);m.spacer(row,7);
        name.setGravity(Gravity.CENTER);
        name.setAutoSizeTextTypeUniformWithConfiguration(12,14,1,TypedValue.COMPLEX_UNIT_DIP);
        name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        m.add(row,name,0,29,1);
        if(fromQueue){
            Art play=m.add(row,new Art(m,"play",ACCENT,13),20,22);m.spacer(row,11);
            play.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            row.setContentDescription("Включить Мою волну");
            row.setOnClickListener(v->m.wave(""));
            return;
        }
        // The text and wordmark stay passive. Only the separate cross
        // changes the queue, through the same safe path as a station tile.
        row.setContentDescription("Текущая волна · "+title);
        row.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        if(reset){
            Art close=m.add(row,new Art(m,"clear",0xdfffffff,17),end,48);
            close.setContentDescription("Сбросить и включить Мою волну");
            close.setOnClickListener(v->m.resetWave());
        }else m.spacer(row,end);
    }
    private void quality(){
        String fmt=SignalCapsule.caption(song);
        int width=Math.min(col-16,310);
        FrameLayout slot=signalSlot=m.layer(stage,new FrameLayout(m),width,48,0,left+(col-width)/2,track+58);
        FrameLayout tap=signalTap=m.layer(slot,new FrameLayout(m),W,48,Gravity.CENTER,0,0);
        LinearLayout row=m.layer(tap,m.row(),W,30,Gravity.CENTER,0,0);
        row.setGravity(Gravity.CENTER);row.setBackground(panel(0xad14111b,15,0x20ffffff));
        m.inset(row,12,0);
        m.add(row,new SignalMark(m,ACCENT),14,14);
        m.spacer(row,6);
        TextView text=signalValue=m.add(row,m.one(fmt,13,650,0xf5ffffff),W,26);
        text.setMaxWidth(dp(Math.max(64,width-60)));
        text.setAutoSizeTextTypeUniformWithConfiguration(11,13,1,TypedValue.COMPLEX_UNIT_DIP);
        m.spacer(row,6);
        m.add(row,new Art(m,"right",0xaaffffff,9),6,10);
        SignalCapsule.bindHome(m,slot,tap,text,song);
    }
    private void localCards(int x,int y,int width,int height){
        String[] captions=Net.signed()?new String[]{"Скачанные","На устройстве","Коллекция"}:
            new String[]{"Войти в Яндекс","На устройстве","Коллекция"};
        String[] actions={Net.signed()?"downloads":"login",library.deviceCount()>0?"local":"import","collection"};
        String[] glyphs={Net.signed()?"download":"profile","music","collection"};
        int[] hues={0xff354b9d,0xffbd162c,0xff6224bd};
        for(int i=0;i<3;i++){
            int side=(i+1)*width/3-i*width/3;
            LinearLayout tile=m.layer(stage,Wheel.artTile(m,side,height,hues[i],captions[i],null,glyphs[i],false),
                side,height,0,x+i*width/3,y);
            m.hit(tile,actions[i],captions[i]);
            Gestures.protect(tile);
        }
    }
}
