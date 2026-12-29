package app.local.yandexmusicbld;

import android.graphics.Rect;
import android.view.*;
import android.widget.*;
import java.util.*;
import static app.local.yandexmusicbld.Core.*;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Main.F;
import static app.local.yandexmusicbld.Main.W;

/** The area below the controls is loaded only after it becomes visible.
 * Rebinding the player neither starts a new fetch nor resets its scroll. */
final class PlayerDetails {
    private final Main host;
    private LinearLayout box;
    private final Rect visible=new Rect();
    private Track source;
    private int epoch;
    private boolean trailer;
    private long requestNumber;
    private String people="",similar="";
    private List<Browse.Entry> persons=Collections.emptyList();
    private List<Track> songs=Collections.emptyList();
    private final Runnable shown=()->request(false);
    final RsPlayerCards cards;
    PlayerDetails(Main m){host=m;cards=new RsPlayerCards(m,this::render);}
    void detach(){
        host.h.removeCallbacks(shown);
        if(box!=null)host.scroll.setOnScrollChangeListener(null);
        box=null;cards.detach();
        if(epoch!=Net.epoch||source!=current()){
            source=null;people=similar="";trailer=false;requestNumber++;
            persons=Collections.emptyList();songs=Collections.emptyList();
        }
    }
    void attach(){
        source=current();epoch=Net.epoch;
        box=host.add((LinearLayout)host.scroll.getChildAt(0),host.col(),blood?F:host.deck.bodyWidth(),W);
        if(!blood)((LinearLayout.LayoutParams)box.getLayoutParams()).gravity=Gravity.CENTER_HORIZONTAL;
        host.scroll.setOnScrollChangeListener((v,x,y,px,py)->{
            if(host.deck!=null)host.deck.scrolled(y);
            if(y<py&&host.words.onCover())host.words.sync();
            if(!people.isEmpty()&&!similar.isEmpty())return;
            host.h.removeCallbacks(shown);host.h.postDelayed(shown,125);
        });
        render();host.h.postDelayed(shown,280);
    }
    private void request(boolean tap){
        if(!active()||!tap&&(!people.isEmpty()&&!similar.isEmpty()))return;
        boolean inView=box.getLocalVisibleRect(visible)&&visible.height()>=dp(42);
        boolean expanded=host.scroll.getScrollY()>dp(4)||visible.height()>=box.getHeight();
        String plan=call("relatedRequest","signed",Net.signed()?1:0,"id",source.id,"offline",get("offline"),
            "visible",inView?1:0,"expanded",expanded?1:0,"tap",tap?1:0,"eco",get("eco"),"people",people,"similar",similar);
        if(plan.isEmpty())return;
        if(!blood)cards.load();
        int e=epoch;Track track=source;
        for(String task:plan.split("\n")){
            boolean credits=task.equals("people");
            if(credits)people="pending";else similar="pending";
            Net.async(e,()->{
                try{
                    Net.guard();
                    if(credits){
                        List<Browse.Entry> data=CatalogActions.performers(track);
                        Net.ui.post(()->complete(e,track,true,data,null));
                    }else{
                        List<Track> data=Net.batch("similar",track.id,"").tracks;
                        data.removeIf(t->track.id.equals(t.id));
                        Net.ui.post(()->complete(e,track,false,null,data));
                    }
                }catch(Exception error){
                    Journal.operation("api_error",task,error instanceof Net.Status?((Net.Status)error).code:-1);
                    Net.ui.post(()->complete(e,track,credits,null,null));
                }
            });
        }
        render();
    }
    private void complete(int e,Track target,boolean info,List<Browse.Entry> entries,List<Track> tracks){
        if(e!=Net.epoch||target!=source||host.isDestroyed())return;
        if(info){people=entries==null?"failed":"ready";if(entries!=null)persons=entries;}
        else{similar=tracks==null?"failed":"ready";if(tracks!=null)songs=tracks;}
        if(active())render();
    }
    private boolean active(){
        return host.active&&"player".equals(host.page)&&box!=null&&source!=null&&source==current()&&epoch==Net.epoch;
    }
    private void action(String name,String hint,Runnable job){
        LinearLayout row=host.add(box,host.row(),F,W);host.inset(row,19,10);row.setMinimumHeight(dp(54));
        LinearLayout labels=host.add(row,host.col(),0,W,1);
        host.add(labels,host.txt(name,15,730,blood?MARK:WHITE),F,W);
        if(!hint.isEmpty()){
            host.spacer(labels,4);host.add(labels,host.txt(hint,13,510,blood?DIM:0x99ffffff),F,W);
        }
        host.add(row,new Art(host,"right",blood?DIM:0x99ffffff,18),32,32);
        row.setOnClickListener(v->{if(active())job.run();});Gestures.protect(row);
    }
    private void card(Browse.Entry e){
        LinearLayout row=host.add(box,host.row(),F,68);host.inset(row,16,6);
        ImageView art=host.add(row,new CoverView(host),48,48);e.bind(art,144);
        host.spacer(row,12);LinearLayout text=host.add(row,host.col(),0,W,1);
        host.add(text,host.one(e.title,15,760,PAPER),F,23);
        host.add(text,host.one(e.type.equals("artist")?"Исполнитель":"Альбом",13,540,DIM),F,21);
        row.setOnClickListener(v->{if(active())host.browse.openEntry(e);});Gestures.protect(row);
        Art more=host.add(row,new Art(host,"menu",DIM,23),44,48);
        more.setContentDescription("Действия · "+e.title);
        more.setOnClickListener(v->{if(active())host.catalog.peopleMenu(e);});
    }
    private void song(int index){
        List<Track> playlist=songs;
        LinearLayout item=host.add(box,host.trackRow(playlist.get(index),null),F,Art.blood?66:76);
        item.setOnClickListener(v->{
            if(!active())return;
            String from=call("origin","page","listing","kind","similar","id",source.id,"heading","Похожие треки");
            host.positions.remove("player");host.scroll.scrollTo(0,0);
            select(playlist,index,false,0,from);
        });
        Gestures.protect(item);
    }
    void trailer(){
        if(trailer)return;
        if(!active()||!Store.numeric(source.albumId)||on("offline")){
            host.toast("Трейлер альбома недоступен");return;
        }
        int e=epoch;Track track=source;
        long expected=++requestNumber,revision=playRevision;
        trailer=true;render();
        Net.async(e,()->{
            List<Track> sequence;
            try{
                sequence=Net.batch("albumTrailer",track.albumId,"").tracks;
            }catch(Exception ex){
                Journal.operation("api_error","albumTrailer",ex instanceof Net.Status?((Net.Status)ex).code:-1);
                sequence=Collections.emptyList();
            }
            List<Track> chosen=sequence;
            Net.ui.post(()->{
                if(e!=Net.epoch||expected!=requestNumber||track!=source)return;
                trailer=false;
                if(!active())return;
                render();
                if(playRevision!=revision||on("offline"))return;
                if(chosen.isEmpty()){host.toast("Трейлер альбома недоступен");return;}
                String from=call("origin","page","listing","kind","album","id",track.albumId,"heading","Трейлер альбома");
                host.positions.remove("player");host.scroll.scrollTo(0,0);
                selectPreview(chosen,from);
            });
        });
    }
    private void render(){
        if(!active())return;
        if(!blood)cards.display(box,source);
        String rows=call("relatedRows","rs",blood?0:1,"lists",cards.count(),"people",people,"similar",similar,"artists",persons.size(),"songs",songs.size(),"eco",get("eco"),
            "album",source.albumId,"inTrailer",trailer?1:0);
        box.removeAllViews();
        for(String row:rows.split("\n")){
            String[] parts=row.split("\t",-1);
            if(parts.length<2)continue;
            switch(parts[0]){
                case "cards":cards.people(persons);break;
                case "gap":host.spacer(box,Integer.parseInt(parts[1]));break;
                case "browseSimilar":cards.heading(parts[1],()->host.browse.related(source,songs));break;
                case "browseLists":cards.heading(parts[1],()->host.browse.choose(source));break;
                case "quickAdd":cards.quick(Integer.parseInt(parts[1]));break;
                case "request":action(parts[1],parts[2],()->request(true));break;
                case "group":
                    TextView title=host.add(box,host.txt(parts[1],20,800,PAPER),F,W);
                    title.setPadding(dp(18),dp(18),dp(16),dp(9));break;
                case "wait":
                    TextView message=host.add(box,host.txt(parts[1],14,560,blood?DIM:0x99ffffff),F,62);host.inset(message,19,8);break;
                case "person":card(persons.get(Integer.parseInt(parts[1])));break;
                case "track":song(Integer.parseInt(parts[1]));break;
                case "people":action(parts[1],"",()->host.browse.showCards(persons,parts[1]));break;
                case "trailer":action(parts[1],"",this::trailer);break;
                case "credits":action(parts[1],"",()->host.catalog.credits(source));break;
                case "all":action(parts[1],"",()->host.browse.related(source,songs));break;
            }
        }
        host.spacer(box,blood||people.isEmpty()&&similar.isEmpty()?22:90);
    }
}
