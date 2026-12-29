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
        final Set<String> cached=new HashSet<>();
        final Map<String,Long> saved=new HashMap<>();
        final Map<String,String> exports=new HashMap<>();
        void put(String id,long bytes){
            Long old=saved.put(id,bytes);
            audio+=bytes-(old==null?0:old);
        }
        void exports(){
            String prefix="mediaCopy."+owner+".";
            for(Map.Entry<String,?> entry:prefs.getAll().entrySet()){
                String key=entry.getKey();
                if(!key.startsWith(prefix)||!(entry.getValue() instanceof String))continue;
                int end=key.indexOf('.',prefix.length());
                if(end<=prefix.length())continue;
                String id=key.substring(prefix.length(),end),uri=(String)entry.getValue();
                if(Store.trackKey(id)&&uri.startsWith("content:"))exports.put(mediaKey(uri),id);
            }
        }
        void scan(File folder,boolean permanent){
            File[] files=folder.listFiles();
            if(files==null)return;
            for(File f:files){
                String name=f.getName();
                if(!name.endsWith(permanent?".data":".audio"))continue;
                int end=permanent?name.length()-5:name.lastIndexOf('-');
                if(end<=0)continue;
                String id=permanent?TrackKey.completed(name):name.substring(0,end);
                long bytes=f.length();
                if(!Store.trackKey(id)||bytes<=0||!permanent&&!CacheFiles.fresh(f,System.currentTimeMillis()))continue;
                if(permanent)put(id,bytes);
                else{cached.add(id);stream+=bytes;}
            }
        }
        boolean same(Snapshot other){
            return owner.equals(other.owner)&&audio==other.audio&&stream==other.stream&&art==other.art&&
                saved.equals(other.saved)&&cached.equals(other.cached)&&exports.equals(other.exports);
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
        latest.put(id,bytes);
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
                next.scan(download,true);next.exports();
                next.scan(cache,false);
            }
            next.art=Artwork.size(covers);
            Net.ui.post(()->{
                if(ticket!=generation.get()||!user.equals(Net.uid()))return;
                for(Map.Entry<String,Long> delta:additions.entrySet()){
                    next.put(delta.getKey(),delta.getValue());
                }
                additions.clear();
                if(!latest.same(next)){latest=next;update();}
            });
        });
    }
    // MediaStore inserts into the primary volume. Library queries use the
    // external aggregate. Both aliases represent the same MediaStore row.
    private static String mediaKey(String uri){
        String source="content://media/external_primary/audio/media/";
        return uri.startsWith(source)?"content://media/external/audio/media/"+uri.substring(source.length()):uri;
    }
    static boolean saved(Track t){return !t.local()&&latest.saved.containsKey(t.id);}
    static final class Totals {
        long bytes;
        int copies;
        boolean incomplete;
        String label(int count){
            return call("deviceSummary","visible",count,"bytes",bytes,"copies",copies,"incomplete",incomplete?1:0);
        }
    }
    // Merge only known exported copies. Two different recordings can have
    // identical titles, artists and durations. Prefer the internal download.
    static Totals deviceRows(ArrayList<Track> rows){
        Snapshot view=latest;
        Totals totals=new Totals();
        HashSet<String> ids=new HashSet<>(),files=new HashSet<>();
        for(Track t:rows)if(!t.local())ids.add(t.id);
        int keep=0;
        for(Track t:rows){
            long bytes;
            if(t.local()){
                String file=mediaKey(t.id);
                if(!files.add(file))continue;
                bytes=t.localBytes;
                String original=view.exports.get(file);
                if(original!=null&&!ids.add(original)){
                    totals.copies++;
                    if(bytes==0||bytes>Long.MAX_VALUE-totals.bytes)totals.incomplete=true;
                    else totals.bytes+=bytes;
                    continue;
                }
            }else bytes=view.saved.getOrDefault(t.id,0L);
            if(bytes==0||bytes>Long.MAX_VALUE-totals.bytes)totals.incomplete=true;
            else totals.bytes+=bytes;
            rows.set(keep++,t);
        }
        if(keep<rows.size())rows.subList(keep,rows.size()).clear();
        return totals;
    }
    static boolean playable(Track t){return t.local()||saved(t)||(on("musicCache")&&latest.cached.contains(t.id));}
    static long audio(){return latest.audio;}
    static long stream(){return latest.stream;}
    static long art(){return latest.art;}
}
