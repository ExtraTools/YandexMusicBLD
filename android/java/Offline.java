package app.local.yandexmusicbld;

import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static app.local.yandexmusicbld.Core.*;

// Only the index decides visibility. Playback rechecks individual files so the
// OS reclaiming cache space cannot leave the player using a stale path.
final class Offline {
    private static final ExecutorService io=Executors.newSingleThreadExecutor();
    private static final AtomicInteger generation=new AtomicInteger();
    private static final class Snapshot {
        String owner="";
        long audio,stream,art;
        final Set<String> saved=new HashSet<>(),cached=new HashSet<>();
        void scan(File folder,boolean permanent){
            File[] files=folder.listFiles();
            if(files==null)return;
            for(File f:files){
                String name=f.getName();
                if(!name.endsWith(permanent?".data":".audio"))continue;
                int end=name.indexOf(permanent?'.':'-');
                if(end<=0)continue;
                String id=name.substring(0,end);
                long bytes=f.length();
                if(!Store.numeric(id)||bytes<=0||!permanent&&!CacheFiles.fresh(f,System.currentTimeMillis()))continue;
                if(permanent){saved.add(id);audio+=bytes;}
                else{cached.add(id);stream+=bytes;}
            }
        }
        boolean same(Snapshot other){
            return owner.equals(other.owner)&&audio==other.audio&&stream==other.stream&&art==other.art&&
                saved.equals(other.saved)&&cached.equals(other.cached);
        }
    }
    private static volatile Snapshot latest=new Snapshot();
    // Marshal every mutation to the main looper. One download does not require
    // a scan of all covers, saved tracks and cache entries. If it overlaps a
    // full refresh, replay that delta before publishing the scan.
    private static final Map<String,Long> additions=new HashMap<>();
    static void completed(String user,String id,long bytes){
        if(!user.equals(Net.uid())||bytes<=0)return;
        if(!user.equals(latest.owner)){
            latest=new Snapshot();latest.owner=user;additions.clear();
        }
        additions.put(id,bytes);
        if(latest.saved.add(id))latest.audio+=bytes;
        update();
    }
    static void refresh(){
        if(android.os.Looper.myLooper()!=android.os.Looper.getMainLooper()){
            Net.ui.post(Offline::refresh);return;
        }
        String user=Net.uid();int ticket=generation.incrementAndGet();
        File download=Transfers.folder(),cache=StreamCache.folder(),covers=Artwork.folder();
        additions.clear();if(!latest.owner.equals(user)){latest=new Snapshot();latest.owner=user;}
        io.execute(()->{
            if(ticket!=generation.get())return;
            Snapshot next=new Snapshot();next.owner=user;
            if(!user.isEmpty()){
                next.scan(download,true);
                next.scan(cache,false);
            }
            next.art=Artwork.size(covers);
            Net.ui.post(()->{
                if(ticket!=generation.get()||!user.equals(Net.uid()))return;
                for(Map.Entry<String,Long> delta:additions.entrySet()){
                    if(next.saved.add(delta.getKey()))next.audio+=delta.getValue();
                }
                additions.clear();
                if(!latest.same(next)){latest=next;update();}
            });
        });
    }
    static boolean saved(Track t){return !t.local()&&latest.saved.contains(t.id);}
    static boolean playable(Track t){return t.local()||saved(t)||(on("musicCache")&&latest.cached.contains(t.id));}
    static long audio(){return latest.audio;}
    static long stream(){return latest.stream;}
    static long art(){return latest.art;}
}
