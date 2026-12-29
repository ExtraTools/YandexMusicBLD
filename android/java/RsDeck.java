package app.local.yandexmusicbld;

import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.*;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** RS player surface. Size and placement are computed in design.blood.
 * Coordinates are relative to the safe viewport, not the physical display. */
final class RsDeck {
    private final Main m;
    private static final int HEADER=48,SECONDARY=0xd6ffffff;
    private FrameLayout stage;
    private int edge,left,width,cx,cy,cw,seek,mid,tools,play,inset,skip;
    private boolean snug,tiny;
    RsDeck(Main host){m=host;}
    private static int mix(int a,int b,float f){
        return Color.rgb(Math.round(Color.red(a)*f+Color.red(b)*(1-f)),
            Math.round(Color.green(a)*f+Color.green(b)*(1-f)),
            Math.round(Color.blue(a)*f+Color.blue(b)*(1-f)));
    }
    private void background(){
        if(on("amoled")){m.root.setBackgroundColor(Color.BLACK);return;}
        int avg=0xff1f1f1f;
        String tint=current().look(0);
        if(tint.length()==6)try{avg=Color.parseColor("#"+tint);}catch(IllegalArgumentException ignored){}
        float hi=Math.max(1,Math.max(Color.red(avg),Math.max(Color.green(avg),Color.blue(avg))));
        int color=mix(avg,0xff100e17,Math.min(.58f,84/hi));
        int bottom=mix(color,Color.BLACK,1/1.35f);
        GradientDrawable bg=new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{color,bottom,0xff101014});
        if(android.os.Build.VERSION.SDK_INT>=29)
            bg.setColors(new int[]{color,bottom,0xff101014},new float[]{0,.65f,1});
        m.root.setBackground(bg);
    }
    void header(String title,String fmt){
        background();
        LinearLayout row=m.header;
        row.getLayoutParams().height=dp(HEADER);
        m.inset(row,0,0);
        int side=Math.max(33,Math.min(48,(m.contentWidth()-122)/4));
        m.add(row,m.icon("collapse","back","Свернуть плеер",WHITE,22),side,48);
        m.add(row,m.icon("share","shareTrack","Поделиться треком",WHITE,20),side,48);
        LinearLayout label=m.add(row,m.col(),0,F,1);label.setGravity(Gravity.CENTER);
        TextView name=m.add(label,m.one(title,14,650,0xe6ffffff),F,19);name.setGravity(Gravity.CENTER);
        m.hit(name,"openSource","Открыть источник · "+title);
        if(!fmt.isEmpty()){
            LinearLayout signal=m.add(label,m.row(),F,18);signal.setGravity(Gravity.CENTER);
            m.add(signal,new Art(m,"wave",ACCENT,14),17,17);
            TextView detail=m.add(signal,m.one(fmt,13,800,ACCENT),W,18);
            detail.setMaxWidth(dp(Math.max(66,m.contentWidth()-side*4-18)));
            detail.setAutoSizeTextTypeUniformWithConfiguration(9,13,1,TypedValue.COMPLEX_UNIT_DIP);
            detail.setGravity(Gravity.CENTER);
            m.hit(signal,"signalInfo","Качество звука · "+fmt);
        }else{
            m.hit(label,"signalInfo","Качество звука");
        }
        m.add(row,m.icon("devices","devices","Устройства",WHITE,21),side,48);
        m.add(row,m.icon("queue","queue","Очередь",WHITE,22),side,48);
    }
    void layout(String[] plan){
        int[] v=new int[17];
        for(int i=1;i<v.length;i++)v[i]=Integer.parseInt(plan[i]);
        left=v[1];width=v[2];edge=v[3];cx=v[7];cy=v[8]-HEADER;cw=v[9];seek=v[10];mid=v[11];
        tools=v[12];play=v[13];inset=v[14];skip=v[15];
        snug=seek<96;tiny=seek<80;
        Track t=current();
        int art=v[6];
        int stageHeight=v[16]-HEADER;
        if(t.local()||!Net.signed()||on("offline"))stageHeight=Math.max(cy+tools+58,v[5]-HEADER+art+12);
        stage=m.add(m.body,new FrameLayout(m),F,stageHeight);
        if(Artwork.visible()){
            CoverView picture=m.layer(stage,new CoverView(m),art,art,0,v[4],v[5]-HEADER);
            m.artwork(picture,t,Math.min(1100,dp(art)));
            picture.setBackground(rounded(0x10ffffff,dp(Math.max(14,Math.min(26,art*.075f)))));
            picture.setClipToOutline(true);m.albumArt=picture;
        }else{
            Art glyph=m.layer(stage,new Art(m,"burst",ACCENT,Math.round(art*.36f)),art,art,0,v[4],v[5]-HEADER);
            glyph.setBackground(rounded(0x10ffffff,dp(Math.max(14,Math.min(26,art*.075f)))));m.albumArt=glyph;
        }
        if(!t.albumId.isEmpty()&&!on("offline"))m.hit(m.albumArt,"currentAlbum","Открыть альбом");
    }
    private <T extends View> T at(T child,int x,int y,int w,int h){
        return m.layer(stage,child,w,h,0,cx+x,cy+y);
    }
    void info(String title,String artist){
        Track t=current();boolean saved=!t.local()&&Offline.saved(t);
        int available=Math.max(64,cw-edge-57);
        int start=saved?22:0;
        if(saved)at(new Art(m,"check",ACCENT,18),edge,tiny?6:snug?14:20,18,18);
        TrackName song=at(new TrackName(m,tiny?18:cw<356?21:24,800,WHITE,false).song(t,title),
            edge+start,tiny?0:snug?6:11,available-start,tiny?30:36);
        song.setLetterSpacing(-.015f);
        if(!t.albumId.isEmpty()&&!on("offline"))m.hit(song,"currentAlbum","Альбом трека · "+title);
        else m.hit(song,"menu","Действия · "+title);
        int y=tiny?32:snug?44:52;
        LinearLayout line=at(m.row(),edge,y,available,tiny?23:28);
        if(Artwork.visible()&&!t.look(2).isEmpty()){
            int size=tiny?21:26;
            CoverView photo=m.add(line,new CoverView(m),size,size);
            Artwork.card(photo,t.look(2),dp(size*1.35f),true);
            m.spacer(line,8);
        }
        m.add(line,m.one(artist,tiny?14:16,550,SECONDARY),0,F,1);
        if(!t.artistId.isEmpty()&&!on("offline"))m.hit(line,"currentArtist","Исполнитель · "+artist);
        at(m.icon("menu","menu","Ещё",WHITE,23),cw-58,snug?16:24,48,48);
    }
    void timeline(){
        m.seek=at(new Rail(),edge-8,seek-7,cw-edge*2+16,34);
        int y=seek+(tiny?15:snug?18:22);
        m.left=at(m.one("",tiny?11:13,750,0xccffffff),edge,y,(cw-2*edge)/2,18);
        m.right=at(m.one("",tiny?11:13,550,0xbfffffff),cw/2,y,cw/2-edge,18);
        m.right.setGravity(Gravity.CENTER_VERTICAL|Gravity.END);
    }
    private final class Rail extends SeekBar{
        final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
        Rail(){
            super(m);
            setPadding(dp(8),0,dp(8),0);
            setBackground(null);setThumb(null);setProgressDrawable(null);
            setContentDescription("Позиция в треке");
        }
        @Override protected synchronized void onDraw(Canvas c){
            float x=getPaddingLeft(),w=Math.max(1,getWidth()-x-getPaddingRight());
            float p=x+w*getProgress()/Math.max(1,getMax()),y=getHeight()*.5f;
            float b=dp(isPressed()?9:5)*.5f;
            pen.setColor(0x38ffffff);c.drawRoundRect(x,y-b,x+w,y+b,b,b,pen);
            pen.setColor(ACCENT);c.drawRoundRect(x,y-b,p,y+b,b,b,pen);
            if(isPressed())pen.setColor(WHITE);
            c.drawCircle(p,y,dp(isPressed()?20:11)*.5f,pen);
        }
        @Override public synchronized void setProgress(int i){super.setProgress(i);invalidate();}
        @Override protected void drawableStateChanged(){super.drawableStateChanged();invalidate();}
    }
    private Art control(String action,boolean tool){
        Art v=m.now.control(action);int color=tool?(v.isSelected()?ON_ACCENT:0xdfffffff):WHITE;
        if(tool){
            String key=action.equals("signalInfo")?"quality":action.equals("lyricsOff")?"lyrics":
                action.equals("repeat")&&"one".equals(get("repeat"))?"repeat_one":action;
            android.graphics.drawable.Drawable path=RsResources.symbol("tool_"+key);
            if(path!=null)v.shape=path;
        }
        v.color=color;v.size=24;if(v.shape!=null)v.shape.setTint(color);
        return v;
    }
    void transport(String leading){
        int x=cw/2,y=mid-24,hit=Math.min(48,Math.max(39,skip*2-play));
        at(control(leading,false),inset,y,hit,48);
        at(m.icon("prev","prev","Предыдущий",WHITE,31),x-skip-hit/2,y,hit,48);
        Art center=at(m.icon(Playback.playing()?"pause":"play","play",Playback.playing()?"Пауза":"Играть",
            0xff0e0e10,play<60?28:34),x-play/2,mid-play/2,play,play);
        center.setBackground(rounded(ACCENT,dp(play/2)));center.setClipToOutline(true);
        at(m.icon("next","next","Дальше",WHITE,31),x+skip-hit/2,y,hit,48);
        Art heart=m.heart(true);heart.size=27;at(heart,cw-inset-hit,y,hit,48);
    }
    void extras(String[] plan){
        int count=plan.length-1,span=cw-inset*2,slot=Math.min(48,span/count);
        for(int i=0;i<count;i++){
            int x=inset+i*(span-slot)/Math.max(1,count-1);
            FrameLayout box=at(new FrameLayout(m),x,tools,slot,48);
            Art v=control(plan[i+1],true);
            int background=Math.min(42,slot-2);
            v.setBackground(new InsetDrawable(rounded(v.isSelected()?ACCENT:0x14ffffff,dp(15)),
                dp((slot-background)*.5f),dp((48-background)*.5f),dp((slot-background)*.5f),dp((48-background)*.5f)));
            m.layer(box,v,F,F,0,0,0);
        }
    }
    void station(String heading,String name){
        FrameLayout shelf=m.add(m.body,new FrameLayout(m),F,96);
        LinearLayout button=m.layer(shelf,m.row(),width-2*edge,72,0,left+edge,0);
        m.inset(button,12,0);
        GradientDrawable panel=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{0x24ffee6c,0x13ffffff,0x13ffffff});
        panel.setCornerRadius(dp(20));panel.setStroke(Math.max(1,dp(.65f)),0x12ffffff);
        button.setBackground(panel);
        Art icon=m.add(button,new Art(m,"burst",ON_ACCENT,27),44,44);
        icon.setBackground(rounded(ACCENT,dp(22)));
        m.spacer(button,12);LinearLayout text=m.add(button,m.col(),0,W,1);
        m.add(text,m.one(heading,13,600,0xbfffffff),F,20);
        m.add(text,m.one(name,18,800,WHITE),F,26);
        m.hit(button,"trackwave",heading);Gestures.protect(button);
    }
}
