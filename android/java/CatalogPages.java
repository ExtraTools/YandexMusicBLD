package app.local.yandexmusicbld;

import android.content.res.ColorStateList;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.BiConsumer;
import static app.local.yandexmusicbld.Art.*;
import static app.local.yandexmusicbld.Core.*;

/** Main-thread catalogue navigation. Short-lived album and artist snapshots
 * contain data only. Private playlists, search results and errors are never
 * cached here. A fast response does not mount a loading indicator. */
final class CatalogPages {
    private static final long TTL=120000;
    private static final class Snapshot {
        final long at=SystemClock.elapsedRealtime();
        final RecordCard record;
        final List<Track> songs;
        final ArtistPage.Data artist;
        Snapshot(Net.Batch page,ArtistPage.Data profile){
            record=page.record==null?null:new RecordCard(page.record);
            songs=new ArrayList<>(page.tracks);artist=profile;
        }
    }
    private final Main host;
    private final android.util.LruCache<String,Snapshot> pages=new android.util.LruCache<String,Snapshot>(384){
        @Override protected int sizeOf(String key,Snapshot value){return (value.artist==null?36:78)+value.songs.size();}
    };
    private int owner=-1;
    private MediaRequest operation;
    private String pending="";
    private volatile int generation;
    private ProgressBar bar;
    private final Runnable reveal=this::show;
    CatalogPages(Main m){host=m;}
    private void show(){
        if(pending.isEmpty()||!host.active||host.isFinishing()||host.isDestroyed()||bar!=null)return;
        FrameLayout parent=(FrameLayout)host.root.getParent();
        if(parent==null)return;
        bar=new ProgressBar(host,null,android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(true);
        bar.setIndeterminateTintList(ColorStateList.valueOf(MARK));
        bar.setContentDescription("Загрузка");
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(-1,dp(3),Gravity.TOP);
        lp.topMargin=host.root.getPaddingTop()+dp(54);
        lp.leftMargin=host.root.getPaddingLeft()+(host.sideNav()?dp(88):0);
        lp.rightMargin=host.root.getPaddingRight();
        parent.addView(bar,lp);
        if(RsStrip.effects()){
            bar.setAlpha(0f);bar.animate().alpha(1).setDuration(125).setInterpolator(RsStrip.EASE).start();
        }
    }
    void hide(){
        host.h.removeCallbacks(reveal);
        if(bar!=null){
            bar.animate().cancel();
            if(bar.getParent() instanceof ViewGroup)((ViewGroup)bar.getParent()).removeView(bar);
            bar=null;
        }
    }
    boolean cancel(){
        if(pending.isEmpty())return false;
        generation++;pending="";operation.cancel();operation=null;hide();return true;
    }
    void trim(){pages.evictAll();}
    private void ownership(){
        if(owner==Net.epoch)return;
        cancel();trim();owner=Net.epoch;
    }
    private <T> void request(String key,String kind,Main.Work<T> read,Consumer<T> finish){
        ownership();
        if(pending.equals(key))return;
        cancel();pending=key;
        String before=host.page;
        int ticket=++generation,epoch=Net.epoch;
        host.h.postDelayed(reveal,350);
        long began=SystemClock.elapsedRealtime();
        Journal.operation("api_start",kind,0);
        MediaRequest task=operation=new MediaRequest();
        Net.async(epoch,task,()->{
            if(ticket!=generation)return;
            T value;
            try{
                Net.guard();value=read.run();
                Journal.operation("api_success_ms",kind,(int)Math.min(2147483647L,SystemClock.elapsedRealtime()-began));
            }catch(Exception ex){
                if(task.cancelled())return;
                Journal.error("api_error",kind,ex,began);
                Net.ui.post(()->{if(accept(ticket,epoch,before))host.toast(Net.explain(ex));});
                return;
            }
            Net.ui.post(()->{if(accept(ticket,epoch,before))finish.accept(value);});
        });
    }
    private boolean accept(int ticket,int epoch,String before){
        if(ticket!=generation)return false;
        pending="";operation=null;hide();
        return epoch==Net.epoch&&!host.isDestroyed()&&!host.isFinishing()&&host.page.equals(before)&&!on("offline");
    }
    void shelf(String kind,String query,String tab,Consumer<List<Browse.Entry>> done){
        request("shelf\n"+kind+"\n"+tab+"\n"+query,kind,()->RsCatalog.load(kind,query),done);
    }
    void open(String kind,String id,String scope,String tab,boolean artist,String label,BiConsumer<Net.Batch,ArtistPage.Data> done){
        ownership();
        String key=(artist?"artistPage":kind)+"\n"+id+"\n"+scope+"\n"+get("family");
        boolean keep=artist||"album".equals(kind);
        Snapshot cached=keep?pages.get(key):null;
        if(cached!=null&&SystemClock.elapsedRealtime()-cached.at<TTL){
            cancel();
            Net.Batch page=new Net.Batch();
            page.tracks.addAll(cached.songs);
            if(cached.record!=null)page.record=new RecordCard(cached.record);
            // A warm artist page already owns its biography, photograph and
            // optional shelves. It holds a weak reference to the last view.
            if(cached.artist!=null)cached.artist.error="";
            done.accept(page,cached.artist);return;
        }
        request(key+"\n"+tab,kind,()->artist?Net.batch("artistPage",id,"0"):Net.batch(kind,id,scope),page->{
            ArtistPage.Data profile=artist?new ArtistPage.Data(id,label,page.tracks):null;
            if(keep&&!page.tracks.isEmpty()&&page.tracks.size()<=150&&(artist||page.record!=null))
                pages.put(key,new Snapshot(page,profile));
            done.accept(page,profile);
        });
    }
}
