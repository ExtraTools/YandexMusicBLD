package app.local.yandexmusicbld;

import java.util.*;
import java.util.concurrent.ExecutorService;
import static app.local.yandexmusicbld.Core.*;

/** Owned by one search screen. Copy references once per library revision.
 * A worker sees a stable order even if a like, import or sign-out replaces
 * the live list. Only the main looper can publish the result. */
final class LibrarySearch {
    static final int ASYNC_AT=512;
    private static final ExecutorService worker=Workers.pool("library-search",1);
    static void schedule(Runnable work){worker.execute(work);}
    private List<Track> data;
    private long revision;
    private int owner;
    private List<Track> snapshot;
    private String[] complete;
    private List<Track> hits;
    private volatile String[] pending;

    boolean busy(){return pending!=null;}
    void clear(){
        pending=null;snapshot=null;data=null;
        complete=null;hits=null;
    }
    private boolean current(){
        return snapshot!=null&&owner==Net.epoch&&(data!=library||revision==library.revision());
    }
    // Extending "сев" to "север" or "сев свет" cannot add new matches.
    private boolean narrows(String[] request){
        if(complete==null)return false;
        outer:for(String old:complete){
            for(String term:request)if(term.contains(old))continue outer;
            return false;
        }
        return true;
    }
    List<Track> select(String[] terms,Runnable changed){
        return select(library,terms,changed);
    }
    // A sorted device snapshot is immutable once published. The shared
    // account library is mutable and must be copied at its current revision.
    List<Track> select(List<Track> items,String[] terms,Runnable changed){
        if(data!=items||!current()){
            clear();
            data=items;revision=library.revision();owner=Net.epoch;
            snapshot=items==library?new ArrayList<>(items):items;
        }
        if(Arrays.equals(terms,complete)){
            pending=null;
            return hits;
        }
        if(!Arrays.equals(terms,pending)){
            List<Track> input=narrows(terms)?hits:snapshot;
            pending=terms;
            worker.execute(()->{
                if(pending!=terms)return;
                List<Track> output=new ArrayList<>();
                for(int i=0;i<input.size();i++){
                    if((i&31)==0&&pending!=terms)return;
                    Track track=input.get(i);
                    if(track.matches(terms))output.add(track);
                }
                if(pending!=terms)return;
                Net.ui.post(()->{
                    if(pending!=terms)return;
                    pending=null;
                    if(owner!=Net.epoch){clear();return;}
                    if(current()){hits=output;complete=terms;}
                    // Re-evaluate the live queue, data set and download flags.
                    // A change during the scan starts a fresh snapshot here.
                    changed.run();
                });
            });
        }
        return Collections.emptyList();
    }
}
