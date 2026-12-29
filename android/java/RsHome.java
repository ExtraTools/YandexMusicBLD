package app.local.yandexmusicbld;

import android.graphics.*;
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
    private final Track song;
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
            "wide",m.viewport(false)>=540&&m.viewport(false)>m.viewport(true)?1:0).split("\t");
        h=Integer.parseInt(parts[0]);left=Integer.parseInt(parts[1]);col=Integer.parseInt(parts[2]);
        edge=Integer.parseInt(parts[3]);art=Integer.parseInt(parts[4]);size=Integer.parseInt(parts[5]);track=Integer.parseInt(parts[6]);
        int name=Integer.parseInt(parts[7]),height=Integer.parseInt(parts[8]),wheelX=Integer.parseInt(parts[11]);
        boolean wide=wheelX>0;
        m.header.setVisibility(View.GONE);
        m.scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        stage=m.add(m.body,new FrameLayout(m),F,h);
        String header=started?"Моя волна":"Музыка BLD";
        boolean bell=m.news.available()&&on("announcements");
        int room=Math.max(100,col-(bell&&!wide?200:116));
        TextView top=label(header,started?22:32,800,ACCENT,room,44,left+(col-room)/2,4,started?16:19);
        if(started){
            android.graphics.Typeface headline=RsResources.type(900,true);
            if(headline!=null)top.setTypeface(headline);
            top.setLetterSpacing(0);
        }
        top.setContentDescription("Меню Моей волны");
        top.setOnClickListener(v->ChoiceSheet.showRows(m,"Моя волна",
            call("waveMenu","signed",Net.signed()?1:0,"offline",get("offline"),"history",history.size()),"",m::act));
        profileButton();
        if(bell)RsNews.home(m,stage,w);
        m.layer(stage,m.icon("search","search","Поиск",WHITE,24),48,48,0,w-52,2);
        if(height>=24){
            boolean headline=!started||song.artist.isEmpty();
            String text=headline?"Моя волна":song.artist;
            float fs=Math.min(headline?62:56,Math.min(height*.9f,col/(headline?6.4f:4.7f)));
            TextView title=label(text,fs,900,WHITE,col-(headline?0:32),height,left+(headline?0:16),name,19);
            title.setLetterSpacing(0);
            if(RsResources.type(900,true)==null){
                title.getPaint().setFakeBoldText(true);
                title.setTextScaleX(1.09f);
            }
            TextPaint measure=new TextPaint(title.getPaint());
            measure.setTextSize(dp(56));
            float preferred=measure.measureText(text)/m.getResources().getDisplayMetrics().density;
            int shadeW=Math.round(Math.min(col*1.64f,headline?610:Math.max(232,preferred*1.72f)));
            int shadeH=headline?192:Math.max(108,Math.min(192,height*3));
            TitleShade shade=m.layer(stage,new TitleShade(m),shadeW,shadeH,0,left+(col-shadeW)/2,
                name+(headline?32:height/2)-shadeH/2);
            // The contrast shade belongs behind the header and its actions,
            // especially in a short landscape window where the two overlap.
            stage.removeView(shade);stage.addView(shade,0);
            if(!headline&&online&&!song.artistId.isEmpty())m.hit(title,"currentArtist","Исполнитель · "+text);
            else if(online)m.hit(title,"tuner","Настроить Мою волну");
            int ph=track-148;
            if(!headline&&ph>=size*2&&Artwork.visible()&&!song.look(3).isEmpty()){
                int pw=Math.min(col-48,Math.round(ph*1.12f));
                ImageView portrait=m.layer(stage,new ImageView(m){
                    @Override public void setImageBitmap(Bitmap bmp){
                        super.setImageBitmap(bmp);if(bmp==null)return;
                        FrameLayout.LayoutParams slot=(FrameLayout.LayoutParams)title.getLayoutParams();
                        slot.topMargin=dp(66);title.setLayoutParams(slot);
                        FrameLayout.LayoutParams glow=(FrameLayout.LayoutParams)shade.getLayoutParams();
                        glow.topMargin=dp(66+(height-shadeH)/2);shade.setLayoutParams(glow);
                        setVisibility(VISIBLE);
                    }
                },pw,ph,0,left+(col-pw)/2,136);
                portrait.setVisibility(View.INVISIBLE);
                Artwork.card(portrait,song.look(3).replace("%%","orig"),Math.min(800,dp(ph)),false);
                portrait.setScaleType(ImageView.ScaleType.FIT_CENTER);portrait.setBackground(null);
                if(online&&!song.artistId.isEmpty())m.hit(portrait,"currentArtist","Исполнитель · "+text);
            }
        }
        int cx=left+(col-size)/2;
        if(started){
            if(Artwork.visible()&&art>=88){
                FrameLayout mount=m.layer(stage,new FrameLayout(m),size,size,0,cx,art);
                ImageView image=m.layer(mount,new CoverView(m),F,F,0,0,0);
                m.artwork(image,song,Math.min(450,dp(size*1.35f)));
                image.setBackground(rounded(0x2611101a,dp(Math.min(22,size/4))));image.setClipToOutline(true);
                mount.setForeground(panel(0,Math.min(22,size/4),0x24ffffff));
                songGesture(mount,"Открыть плеер. "+song.title);
            }
        }else play(cx,art,size);
        if(song!=null||!online||FirstWave.loading()||!Playback.error.isEmpty())now(song!=null?song.title:
            online?FirstWave.loading()?"Загрузка…":"Волна не загрузилась\nПовторить":caption);
        if("yes".equals(parts[10])&&song!=null)quality();
        int y=Integer.parseInt(parts[12]),railH=Integer.parseInt(parts[13]);
        if(online)m.wheel.rs(stage,wheelX,y,w-wheelX,railH);
        else localCards(wheelX,y,w-wheelX,railH);
    }
    private TextView label(String name,float size,int weight,int color,int width,int height,int x,int y,int min){
        TextView title=m.layer(stage,m.one(name,size,weight,color),width,height,0,x,y);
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
        FrameLayout profile=m.layer(stage,new FrameLayout(m),48,48,0,4,2);
        String pic=online?get("profileIcon"):"";
        if(!pic.isEmpty()&&Artwork.visible()){
            CoverView face=m.layer(profile,new CoverView(m),32,32,Gravity.CENTER,0,0);
            Artwork.card(face,"avatars.yandex.net/get-yapic/"+pic+"/islands-200",dp(64),true);
        }else m.layer(profile,new Art(m,"profile",0xe6ffffff,24),F,F,0,0,0);
        boolean fresh=Updates.next!=null||Updates.ready();
        if(fresh)m.layer(profile,new View(m),10,10,0,30,8).setBackground(rounded(ACCENT,dp(5)));
        m.hit(profile,"profile",fresh?"Профиль. Доступно обновление":"Профиль");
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
        FrameLayout surface=m.layer(stage,new FrameLayout(m),width,56,0,x,track);
        surface.setBackground(panel(0xce24202b,28,0x18ffffff));surface.setClipToOutline(true);
        if(song==null){
            boolean waiting=online&&FirstWave.loading();
            TextView word=m.layer(surface,m.txt(caption,15,600,WHITE),F,48,Gravity.CENTER,0,0);
            m.inset(word,16,0);word.setGravity(Gravity.CENTER);word.setMaxLines(2);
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
        int margin=started?10:56;
        TrackName text=m.layer(surface,new TrackName(m,17,800,WHITE,true),Math.max(1,width-2*margin),F,0,margin,0);
        text.artworkBadge(!started).song(song,song.title);
        if(started){
            m.hit(surface,"player","Открыть плеер. "+song.title);
            new RsStrip(m,surface,text,song);
            m.strip=m.layer(surface,new SeekStrip(m),Math.max(1,width-36),3,0,18,52);
            m.strip.setBackground(rounded(0x20ffffff,dp(1.5f)));
            m.strip.set(Playback.elapsed(),Playback.duration());
            Art heart=m.layer(stage,m.heart(true),56,56,0,left+col-edge-56,track);
            heart.setBackground(panel(0xce24202b,28,0x18ffffff));heart.setClipToOutline(true);
        }else{
            View area=m.layer(surface,new View(m),Math.max(1,width-56),56,0,0,0);
            if(preview){
                area.setContentDescription("Открыть плеер. "+song.title);
                area.setOnClickListener(v->FirstWave.open(m,song));Gestures.protect(area);
                boolean liked=likes.contains(song.id);
                Art heart=m.layer(surface,new Art(m,liked?"liked":"like",liked?ACCENT:0xccffffff,24),56,56,0,width-56,0);
                heart.setContentDescription(liked?"Убрать из лайков":"Мне нравится");
                heart.setOnClickListener(v->{if(song==FirstWave.preview())Reactions.toggle(song,false);});
            }else{
                songGesture(area,"Открыть плеер. "+song.title);
                m.layer(surface,m.heart(true),56,56,0,width-56,0);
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
    private void quality(){
        String fmt=signal(song);if(fmt.isEmpty())return;
        TextView text=m.one(fmt,13,600,0xdcffffff);
        int width=Math.min(Math.min(col,184),(int)Math.ceil(text.getPaint().measureText(fmt)/m.getResources().getDisplayMetrics().density)+58);
        FrameLayout tap=m.layer(stage,new FrameLayout(m),Math.min(col,184),48,0,left+Math.max(0,(col-184)/2),track+58);
        LinearLayout row=m.layer(tap,m.row(),width,30,Gravity.CENTER,0,0);
        row.setGravity(Gravity.CENTER);row.setBackground(panel(0x9914111b,15,0x19ffffff));
        m.inset(row,12,0);
        m.add(row,new SignalMark(m,ACCENT),14,14);
        m.spacer(row,6);m.add(row,text,0,26,1);m.spacer(row,6);
        text.setAutoSizeTextTypeUniformWithConfiguration(11,13,1,TypedValue.COMPLEX_UNIT_DIP);
        m.add(row,new Art(m,"right",0xaaffffff,9),6,10);
        m.hit(tap,"signalInfo","Качество звука · "+fmt);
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
