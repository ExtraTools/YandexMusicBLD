package app.local.yandexmusicbld;

import java.io.File;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static app.local.yandexmusicbld.Core.*;

// Only the index decides visibility. Playback rechecks individual files so the
// OS reclaiming cache space cannot leave the player using a stale path.
final class Offline {
    private static final ExecutorService io=Workers.pool("size",1);
    private static final AtomicInteger generation=new AtomicInteger(),streamGeneration=new AtomicInteger();
    private static final class Snapshot {
        String owner="";
        long audio,stream,art;
        final Set<String> cached=new HashSet<>(),formats=new HashSet<>();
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
            long now=System.currentTimeMillis();
            for(File f:files){
                String name=f.getName();
                if(!name.endsWith(permanent?".data":".audio"))continue;
                int end=permanent?name.length()-5:name.lastIndexOf('-');
                if(end<=0)continue;
                String id=permanent?TrackKey.completed(name):name.substring(0,end);
                long bytes=f.length();
                if(!Store.trackKey(id)||bytes<=0||!permanent&&!CacheFiles.fresh(f,now,bytes))continue;
                if(permanent)put(id,bytes);
                else{cached.add(id);formats.add(name);stream+=bytes;}
            }
        }
        boolean sameLibrary(Snapshot other){
            return owner.equals(other.owner)&&audio==other.audio&&saved.equals(other.saved)&&exports.equals(other.exports);
        }
        boolean sameStreams(Snapshot other){
            return stream==other.stream&&cached.equals(other.cached)&&formats.equals(other.formats);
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
        Playback.downloaded(id);
        update();
    }
    // No directory walk over permanent downloads, exported MediaStore rows
    // or the artwork cache just because another stream finished. Full scans
    // and stream-only scans run on a serial queue and publish in that order.
    static void streamChanged(){
        if(android.os.Looper.myLooper()!=android.os.Looper.getMainLooper()){
            Net.ui.post(Offline::streamChanged);return;
        }
        String user=Net.uid();
        if(!latest.owner.equals(user)){refresh();return;}
        int ticket=streamGeneration.incrementAndGet();
        io.execute(()->{
            if(ticket!=streamGeneration.get())return;
            Snapshot next=new Snapshot();
            if(!user.isEmpty())next.scan(StreamCache.folder(user),false);
            Net.ui.post(()->{
                if(ticket!=streamGeneration.get()||!user.equals(Net.uid())||!user.equals(latest.owner))return;
                if(latest.sameStreams(next))return;
                latest.cached.clear();latest.cached.addAll(next.cached);latest.stream=next.stream;
                latest.formats.clear();latest.formats.addAll(next.formats);
                updateSizes();
            });
        });
    }
    private static long lastScan=-1;
    static void foreground(){
        // One resume may follow another within the same permission flow.
        // Changes to downloads, account and storage always call refresh()
        // directly, independent of this short window.
        if(lastScan>=0&&android.os.SystemClock.elapsedRealtime()-lastScan<2000&&latest.owner.equals(Net.uid()))return;
        refresh();
    }
    static void refresh(){
        if(android.os.Looper.myLooper()!=android.os.Looper.getMainLooper()){
            Net.ui.post(Offline::refresh);return;
        }
        lastScan=android.os.SystemClock.elapsedRealtime();
        String user=Net.uid();int ticket=generation.incrementAndGet();
        streamGeneration.incrementAndGet();
        additions.clear();if(!latest.owner.equals(user)){latest=new Snapshot();latest.owner=user;}
        io.execute(()->{
            if(ticket!=generation.get())return;
            Snapshot next=new Snapshot();next.owner=user;
            if(!user.isEmpty()){
                next.scan(Transfers.folder(user),true);next.exports();
                MusicFiles.scan(user,entry->{
                    next.put(entry.track,entry.bytes);
                    next.exports.put(mediaKey(entry.uri().toString()),entry.track);
                });
                next.scan(StreamCache.folder(user),false);
            }
            next.art=Artwork.size(Artwork.folder());
            Net.ui.post(()->{
                if(ticket!=generation.get()||!user.equals(Net.uid()))return;
                for(Map.Entry<String,Long> delta:additions.entrySet()){
                    next.put(delta.getKey(),delta.getValue());
                }
                additions.clear();
                if(!latest.sameLibrary(next)){
                    Snapshot previous=latest;
                    latest=next;
                    // A partial bulk erase can remove a queued download
                    // even though another file could not be deleted.
                    if(!previous.saved.isEmpty())Playback.reconcileDownloads(previous.saved.keySet());
                    update();
                }
                else if(!latest.sameStreams(next)||latest.art!=next.art){latest=next;updateSizes();}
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
    // Offline can fall back to any complete format. A speculative decoder
    // while online must not silently switch a local plan to the network.
    static boolean localSource(Track t){
        if(t.local())return true;
        if(!latest.owner.equals(Net.uid()))return false;
        if(saved(t))return true;
        if(!on("musicCache")||!latest.cached.contains(t.id))return false;
        if(on("offline"))return true;
        String quality=get("quality");
        if(!"lossless".equals(quality)&&!"normal".equals(quality)&&!"high".equals(quality)&&!"low".equals(quality))quality="normal";
        return latest.formats.contains(t.id+"-"+quality+".audio");
    }
    static long bytes(Track t){return t.local()?0:latest.saved.getOrDefault(t.id,0L);}
    // The disk operation has succeeded. Publish the exact change before
    // starting the reconciliation scan, so ticks disappear immediately.
    static void removed(String owner,String id){
        if(!owner.equals(Net.uid()))return;
        // Playback may have opened a file before the first index scan for
        // this account. Still notify it and reconcile the current account.
        if(owner.equals(latest.owner)){
            if(id.isEmpty()){
                latest.saved.clear();latest.audio=0;
            }else{
                Long bytes=latest.saved.remove(id);
                if(bytes!=null)latest.audio-=bytes;
            }
        }
        refresh();
        Playback.removedDownload(id);update();
    }
    static long audio(){return latest.audio;}
    static long stream(){return latest.stream;}
    static long art(){return latest.art;}
}
