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
    private final Runnable bind=this::render;
    private boolean scheduled;
    private String[] rendered;
    private int[] children;
    private MediaRequest creditsRequest,similarRequest,trailerRequest;
    final RsPlayerCards cards;
    PlayerDetails(Main m){host=m;cards=new RsPlayerCards(m,this::schedule);}
    private void schedule(){
        if(!active()||scheduled)return;
        scheduled=true;box.postOnAnimation(bind);
    }
    void destroy(){
        cancelReads();
        detach();
    }
    private void cancelReads(){
        if(creditsRequest!=null){creditsRequest.cancel();creditsRequest=null;people="";}
        if(similarRequest!=null){similarRequest.cancel();similarRequest=null;similar="";}
        if(trailerRequest!=null){trailerRequest.cancel();trailerRequest=null;trailer=false;requestNumber++;}
    }
    void detach(){
        if(scheduled&&box!=null)box.removeCallbacks(bind);
        scheduled=false;rendered=null;children=null;
        if(epoch!=Net.epoch||source!=current()||on("offline")||!"player".equals(host.page))cancelReads();
        host.h.removeCallbacks(shown);
        if(box!=null)host.scroll.setOnScrollChangeListener(null);
        box=null;cards.detach();
        if(epoch!=Net.epoch||source!=current()){
            source=null;people=similar="";trailer=false;requestNumber++;
            persons=Collections.emptyList();songs=Collections.emptyList();
        }
    }
    // When the detail area has never entered the viewport nothing needs
    // to rebind after unlock. Re-arm the deferred visibility check in case
    // the Activity went to the background during the initial delay.
    boolean canResume(){
        return box==null||active()&&people.isEmpty()&&similar.isEmpty()&&!trailer;
    }
    void resume(){
        if(active()){
            host.h.removeCallbacks(shown);
            host.h.postDelayed(shown,280);
        }
    }
    void changeTrack(){
        if(box==null)return;
        LinearLayout previous=box;
        detach();
        host.body.removeView(previous);
        attach();
    }
    void attach(){
        source=current();epoch=Net.epoch;
        box=host.add((LinearLayout)host.scroll.getChildAt(0),host.col(),host.deck.bodyWidth(),W);
        ((LinearLayout.LayoutParams)box.getLayoutParams()).gravity=Gravity.CENTER_HORIZONTAL;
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
        cards.load();
        int e=epoch;Track track=source;
        for(String task:plan.split("\n")){
            boolean credits=task.equals("people");
            MediaRequest read=new MediaRequest();
            if(credits){people="pending";creditsRequest=read;}
            else{similar="pending";similarRequest=read;}
            Net.async(e,read,()->{
                try{
                    Net.guard();
                    if(credits){
                        List<Browse.Entry> data=CatalogActions.performers(track);
                        Net.ui.post(()->complete(e,track,true,read,data,null));
                    }else{
                        List<Track> data=Net.batch("similar",track.id,"").tracks;
                        data.removeIf(t->track.id.equals(t.id));
                        Net.ui.post(()->complete(e,track,false,read,null,data));
                    }
                }catch(Exception error){
                    if(read.cancelled())return;
                    Journal.operation("api_error",task,error instanceof Net.Status?((Net.Status)error).code:-1);
                    Net.ui.post(()->complete(e,track,credits,read,null,null));
                }
            });
        }
        render();
    }
    private void complete(int e,Track target,boolean info,MediaRequest read,List<Browse.Entry> entries,List<Track> tracks){
        if(read.cancelled()||e!=Net.epoch||target!=source||host.isDestroyed())return;
        if(info)creditsRequest=null;else similarRequest=null;
        if(info){people=entries==null?"failed":"ready";if(entries!=null)persons=entries;}
        else{similar=tracks==null?"failed":"ready";if(tracks!=null)songs=tracks;}
        schedule();
    }
    private boolean active(){
        return host.active&&"player".equals(host.page)&&box!=null&&source!=null&&source==current()&&epoch==Net.epoch;
    }
    private void action(String name,String hint,Runnable job){
        LinearLayout row=host.add(box,host.row(),F,W);host.inset(row,19,10);row.setMinimumHeight(dp(54));
        LinearLayout labels=host.add(row,host.col(),0,W,1);
        host.add(labels,host.txt(name,15,730,WHITE),F,W);
        if(!hint.isEmpty()){
            host.spacer(labels,4);host.add(labels,host.txt(hint,13,510,0x99ffffff),F,W);
        }
        host.add(row,new Art(host,"right",0x99ffffff,18),32,32);
        row.setOnClickListener(v->{if(active())job.run();});Gestures.protect(row);
    }
    private void song(int index){
        List<Track> playlist=songs;
        LinearLayout item=host.add(box,host.trackRow(playlist.get(index),null),F,W);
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
        MediaRequest read=trailerRequest=new MediaRequest();
        Net.async(e,read,()->{
            List<Track> sequence;
            try{
                sequence=Net.batch("albumTrailer",track.albumId,"").tracks;
            }catch(Exception ex){
                if(read.cancelled())return;
                Journal.operation("api_error","albumTrailer",ex instanceof Net.Status?((Net.Status)ex).code:-1);
                sequence=Collections.emptyList();
            }
            List<Track> chosen=sequence;
            Net.ui.post(()->{
                if(e!=Net.epoch||expected!=requestNumber||track!=source)return;
                trailerRequest=null;trailer=false;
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
        if(scheduled&&box!=null)box.removeCallbacks(bind);
        scheduled=false;
        if(!active())return;
        boolean listsChanged=cards.display(box,source);
        String rows=call("relatedRows","rs",1,"lists",cards.count(),"people",people,"similar",similar,"artists",persons.size(),"songs",songs.size(),"eco",get("eco"),
            "album",source.albumId,"inTrailer",trailer?1:0);
        // The three independent responses arrive in any order. Keep
        // the common prefix, including the native horizontal artist rail
        // with its focus, fling, loaded images and touch target intact.
        String[] plan=rows.split("\n");
        int first=0;
        if(rendered!=null)while(first<rendered.length&&first<plan.length
                &&plan[first].equals(rendered[first])
                &&!(listsChanged&&plan[first].startsWith("quickAdd\t")))first++;
        if(rendered!=null&&first==plan.length&&first==rendered.length)return;
        int keep=first==0?0:children[first-1];
        if(box.getChildCount()>keep)box.removeViews(keep,box.getChildCount()-keep);
        children=children==null?new int[plan.length]:Arrays.copyOf(children,plan.length);
        rendered=plan;
        for(int i=first;i<plan.length;i++){
            children[i]=box.getChildCount();
            String[] parts=plan[i].split("\t",-1);
            if(parts.length<2)continue;
            switch(parts[0]){
                case "cards":cards.people(persons);break;
                case "gap":host.spacer(box,Integer.parseInt(parts[1]));break;
                case "browseSimilar":cards.heading(parts[1],()->host.browse.related(source,songs));break;
                case "browseLists":cards.heading(parts[1],()->host.browse.choose(source));break;
                case "quickAdd":cards.quick(Integer.parseInt(parts[1]));break;
                case "request":action(parts[1],parts[2],()->request(true));break;
                case "wait":
                    TextView message=host.add(box,host.txt(parts[1],14,560,0x99ffffff),F,62);host.inset(message,19,8);break;
                case "track":song(Integer.parseInt(parts[1]));break;
                case "people":action(parts[1],"",()->host.browse.showCards(persons,parts[1]));break;
                case "trailer":action(parts[1],"",this::trailer);break;
                case "credits":action(parts[1],"",()->host.catalog.credits(source));break;
            }
            children[i]=box.getChildCount();
        }
        host.spacer(box,people.isEmpty()&&similar.isEmpty()?22:90);
    }
}
