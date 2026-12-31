package app.local.yandexmusicbld;

import android.view.*;
import android.widget.*;
import java.util.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Main.*;
import static app.local.yandexmusicbld.Art.*;

/** Native Android surface for the player plan emitted by now.blood. */
final class NowPlaying {
    final Main m;
    private boolean compact;
    boolean slim;
    NowPlaying(Main main){m=main;}
    static String[] origin(){
        String[] parts=get("origin").split("\t",-1);
        if(parts.length==4&&"wave".equals(parts[0])&&on("wave"))parts[3]=FirstWave.activeName(parts[3]);
        return parts.length==4?parts:new String[]{"queue","","","Сейчас играет"};
    }
    void choose(List<Track> tracks,int pos){
        if(pos<0||pos>=tracks.size())return;
        if(tracks==m.visible&&current()!=null&&current().id.equals(tracks.get(pos).id)
            &&(!"queue".equals(m.page)||pos==index)){
            m.act("play");return;
        }
        String source=call("origin","page",m.page,
            "listMode",m.likePreview()?"preview":"",
            "kind",m.browse.entity,"id",m.browse.entityId,"owner",m.browse.owner,
            "uid",m.browse.owner.isEmpty()?Net.uid():m.browse.owner,"heading",m.heading);
        select(tracks,pos,m.page.equals("queue")&&on("wave"),0,source);
    }
    void share(Track t){
        if(t!=null)m.share(t.artist+" — "+t.title+(t.local()?"":"\n"+call("share","kind","tracks","id",t.id,"album",t.albumId)),t.title);
    }
    void signal(){
        if(current()!=null&&m.signalPanel==null)m.signalPanel=new SignalPanel(m);
    }
    void header(String title,String fmt){
        LinearLayout row=m.header;
        int screen=m.getResources().getConfiguration().screenWidthDp;
        int side=screen<350?39:45;
        m.inset(row,3,0);
        m.add(row,m.icon("collapse","back","Свернуть плеер",PAPER,22),side,48);
        m.add(row,m.icon("share","shareTrack","Поделиться треком",PAPER,20),side,48);
        LinearLayout label=m.add(row,m.col(),0,F,1);label.setGravity(Gravity.CENTER);
        fmt=SignalCapsule.caption(current());
        TextView name=m.add(label,m.one(title,14,760,PAPER),F,23);name.setGravity(Gravity.CENTER);
        m.hit(name,"openSource","Открыть источник · "+title);
        TextView quality=m.add(label,m.one(fmt,12,780,MARK),F,21);quality.setGravity(Gravity.CENTER);
        quality.setAutoSizeTextTypeUniformWithConfiguration(9,12,1,android.util.TypedValue.COMPLEX_UNIT_SP);
        SignalCapsule.bind(m,quality,quality);
        m.add(row,m.icon("devices","devices","Устройства",PAPER,21),side,48);
        m.add(row,m.icon("queue","queue","Очередь",PAPER,22),side,48);
    }
    void layout(String[] plan){
        boolean split="split".equals(plan[1]);
        int size=Integer.parseInt(plan[2]);compact=!"0".equals(plan[3]);slim="2".equals(plan[3]);
        int percent=Integer.parseInt(plan[4]);
        if(slim)m.header.getLayoutParams().height=dp(48);
        LinearLayout container=m.body;
        if(split){
            LinearLayout halves=m.add(container,m.row(),F,W);halves.setGravity(Gravity.TOP);
            container=m.add(halves,m.col(),0,W,percent);
            m.body=m.add(halves,m.col(),0,W,100-percent);
        }
        FrameLayout art=m.add(container,new FrameLayout(m),F,size+(compact?10:18));
        ImageView image=m.layer(art,new CoverView(m),size,size,Gravity.CENTER,0,0);
        m.artwork(image,current(),Math.min(1100,dp(size)));m.albumArt=image;
        if(!current().albumId.isEmpty()&&!on("offline"))m.hit(image,"currentAlbum","Открыть альбом");
    }
    void info(String title,String artist){
        LinearLayout about=m.add(m.body,m.row(),F,W);m.inset(about,slim?13:19,slim?0:compact?3:6);
        LinearLayout info=m.add(about,m.col(),0,W,1);
        TextView song=m.add(info,new TrackName(m,slim?18:compact?20:23,800,PAPER,false).song(current(),title),F,slim?26:compact?29:34);
        m.hit(song,"menu","Действия · "+title);
        TextView by=m.add(info,m.one(artist,slim?14:16,570,DIM),F,slim?20:compact?23:27);
        if(!current().artistId.isEmpty()&&!on("offline"))m.hit(by,"currentArtist","Исполнитель · "+artist);
        m.add(about,m.icon("menu","menu","Ещё",PAPER,26),44,48);
    }
    static final String TIMER_LABEL="Таймер сна";
    static boolean timerActive(){
        return Playback.sleepEnd||Playback.sleepAt>0&&Playback.sleepAt>android.os.SystemClock.elapsedRealtime();
    }
    static String controlHint(String label,boolean active){return label+(active?", включено":"");}
    Art control(String action){
        String label,glyph=action;
        boolean active=false;
        switch(action){
            case "timer":label=TIMER_LABEL;active=timerActive();break;
            case "signalInfo":label="Качество звука";glyph="quality";break;
            case "lyricsOff":label="Текст песни недоступен";glyph="lyrics";break;
            case "dislikeOff":label="Недоступно без рекомендаций";glyph="dislike";break;
            case "quality":label="Качество звука";break;
            case "tempo":label="Скорость";glyph="speed";active=number("speed",100)!=100;break;
            case "equalizer":label="Эквалайзер";active=on("equalizer");break;
            case "lyrics":label="Текст песни";break;
            case "repeat":active="one".equals(get("repeat"))||"all".equals(get("repeat"));
                label="one".equals(get("repeat"))?"Повтор трека":"Повтор очереди";break;
            case "shuffle":label="Перемешать";active=on("shuffle");break;
            case "dislike":label="Больше не рекомендовать";break;
            default:throw new IllegalArgumentException("Unrecognized player control");
        }
        Art v=m.icon(glyph,action,controlHint(label,active),active?MARK:PAPER,22);
        if(action.endsWith("Off")){
            v.setEnabled(false);v.setClickable(false);v.setAlpha(.43f);
        }
        v.setSelected(active);return v;
    }
    void transport(String leading){
        LinearLayout l=m.add(m.body,m.row(),F,slim?64:compact?74:88);m.inset(l,slim?6:12,4);
        m.add(l,control(leading),0,F,1);
        m.add(l,m.icon("prev","prev","Предыдущий",PAPER,30),0,F,1);
        int size=slim?56:compact?62:72;
        Art center=m.add(l,m.icon(Playback.playing()?"pause":"play","play",Playback.playing()?"Пауза":"Играть",ON_ACCENT,37),size,size);
        center.setBackground(primaryFill(dp(39)));
        m.add(l,m.icon("next","next","Дальше",PAPER,30),0,F,1);
        m.add(l,m.heart(),0,F,1);
    }
    void extras(String[] plan){
        LinearLayout l=m.add(m.body,m.row(),F,slim?54:compact?57:66);m.inset(l,slim?6:12,slim?3:4);
        for(int i=1;i<plan.length;i++){
            String a=plan[i];
            FrameLayout box=m.add(l,new FrameLayout(m),0,F,1);
            Art v=m.layer(box,control(a),48,48,Gravity.CENTER,0,0);
            v.setBackground(rounded(v.isSelected()?SELECTED:PANEL,dp(16)));
            if(a.equals("repeat")&&get("repeat").equals("one"))m.layer(box,m.one("1",11,800,MARK),14,15,Gravity.CENTER,0,0).setGravity(Gravity.CENTER);
        }
        m.spacer(m.body,slim?4:8);
    }
}
