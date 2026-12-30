package app.local.yandexmusicbld;

import android.os.SystemClock;
import android.widget.Toast;
import java.io.IOException;
import java.util.*;
import static app.local.yandexmusicbld.Core.*;

/** Android I/O and lifetime for a Blood collection plan. No reference to
 * an Activity is held by the worker. Requests survive an orientation change. */
final class Likes {
    private static int active=-1;
    private static long retryAt;
    private static int failedSession=-1;
    static boolean updating(){return active==Net.epoch;}
    private static void hint(String s){Toast.makeText(app,s,Toast.LENGTH_SHORT).show();}
    private static String cloudIds(Collection<String> ids){
        StringJoiner joined=new StringJoiner(",");
        for(String id:ids)if(Store.trackKey(id))joined.add(id);
        return joined.toString();
    }
    static final class Snapshot {
        final LinkedHashSet<String> order=new LinkedHashSet<>();
        final List<Track> tracks=new ArrayList<>();
        int skipped,missing;
        boolean fetched;
    }
    static Snapshot references(byte[] body)throws IOException{
        Snapshot snapshot=new Snapshot();
        String raw;
        try{raw=Net.decode("likes",body);}
        catch(IOException|RuntimeException invalid){
            Journal.event("likes_parse_error",body.length);throw invalid;
        }
        for(String key:raw.split("\n")){
            if(Store.trackKey(key))snapshot.order.add(key);
            else if(key.startsWith("@skipped\t")&&snapshot.skipped==0){
                snapshot.skipped=Integer.parseInt(key.substring(9));
                if(snapshot.skipped<=0)throw new IOException();
            }else if(!key.isEmpty())throw new IOException();
        }
        if(snapshot.order.isEmpty()&&!raw.isEmpty()||snapshot.order.size()>150000)throw new IOException();
        Journal.event("likes_snapshot",snapshot.order.size(),new TraceLine().n("bytes",body.length).n("skipped",snapshot.skipped));
        return snapshot;
    }
    // Some catalog servers reject a whole mixed request when a private
    // upload is no longer available. Retry the ordinary IDs once and only
    // for a client-side catalog rejection. Never retry auth or rate limits.
    static List<Track> resolve(String group)throws Exception{
        try{return Net.batch("tracks",group,"").tracks;}
        catch(Net.Status bad){
            if(bad.code!=400&&bad.code!=404&&bad.code!=422)throw bad;
            StringJoiner plain=new StringJoiner(",");
            for(String key:group.split(","))if(Store.numeric(key))plain.add(key);
            if(plain.length()==group.length())throw bad;
            if(plain.length()==0)return Collections.emptyList();
            Net.guard();
            return Net.batch("tracks",plain.toString(),"").tracks;
        }
    }
    private static Snapshot fetch(List<Track> cached,boolean full)throws Exception{
        Snapshot snapshot=references(Net.bytes("likes","",""));
        LinkedHashSet<String> order=snapshot.order;
        Map<String,Track> models=new HashMap<>();
        if(!full)for(Track t:cached)if(order.contains(t.id))models.put(t.id,t);
        // Keep individual native messages small even for very large libraries.
        ArrayList<String> ids=new ArrayList<>(order);
        for(int start=0;start<ids.size();start+=4000){
            List<String> block=ids.subList(start,Math.min(ids.size(),start+4000));
            StringJoiner known=new StringJoiner(",");
            for(String key:block)if(models.containsKey(key))known.add(key);
            String batches=call("likesBatches","order",String.join(",",block),"known",known.toString());
            if(batches.isEmpty())continue;
            for(String group:batches.split("\n")){
                Net.guard();
                snapshot.fetched=true;
                for(Track t:resolve(group))if(order.contains(t.id))models.put(t.id,t);
            }
        }
        for(String key:ids){
            Track track=models.get(key);
            if(track!=null)snapshot.tracks.add(track);
            else snapshot.missing++;
        }
        if(snapshot.skipped+snapshot.missing>0)
            Journal.event("likes_partial",snapshot.skipped+snapshot.missing,new TraceLine()
                .n("resolved",snapshot.tracks.size()).n("skipped",snapshot.skipped).n("missing",snapshot.missing));
        if(!order.isEmpty()&&snapshot.tracks.isEmpty())throw new IOException();
        return snapshot;
    }
    private static boolean sameOrder(Collection<String> a,Collection<String> b){
        if(a.size()!=b.size())return false;
        Iterator<String> other=b.iterator();
        for(String id:a)if(!id.equals(other.next()))return false;
        return true;
    }
    // Captured on the main looper. No worker iterates the live library,
    // modifies preferences or retains an Activity. A second capture is
    // needed if the user likes a track or adds files while a GET is pending.
    private static final class State {
        final long revision=library.revision();
        final List<String> ids=Arrays.asList(likes.toArray(new String[0]));
        final List<Track> catalog=new ArrayList<>(library);
        boolean current(){return revision==library.revision()&&sameOrder(ids,likes);}
    }
    static final class Plan {
        final LinkedHashSet<String> order=new LinkedHashSet<>();
        final UserLibrary.Favorites saved;
        final IndexedLibrary songs;
        final List<Track> cloud;
        Plan(Snapshot snapshot,List<String> before,List<String> current,List<Track> cached,boolean full){
            for(String key:current)if(key.startsWith("content:"))order.add(key);
            Set<String> remote=snapshot.order;
            // Keep a cached track if the detail endpoint omitted it. If even
            // one reference is unknown, the response cannot prove removals.
            if(snapshot.missing>0){
                Set<String> known=new HashSet<>();
                for(Track t:snapshot.tracks)known.add(t.id);
                for(Track t:cached)known.add(t.id);
                remote=new LinkedHashSet<>();
                for(String key:snapshot.order)if(known.contains(key))remote.add(key);
            }
            if(snapshot.skipped>0){
                if(remote==snapshot.order)remote=new LinkedHashSet<>(remote);
                for(String id:before)if(Store.trackKey(id))remote.add(id);
            }
            // The first pass has one ordered snapshot. Only an edit during
            // sync needs membership checks. Build those indexes here on the
            // worker and preserve the original order when merging.
            Set<String> previous=before==current?null:new HashSet<>(before);
            if(previous==null||previous.size()==current.size()&&previous.containsAll(current))
                order.addAll(remote);
            else if(remote.size()+current.size()+before.size()<60000){
                String rows=call("mergeLikes","before",cloudIds(before),"current",cloudIds(current),"remote",cloudIds(remote));
                if(!rows.isEmpty())Collections.addAll(order,rows.split(","));
            }else{
                Set<String> present=new HashSet<>(current);
                for(String id:current)if(!previous.contains(id))order.add(id);
                for(String id:remote)if(!previous.contains(id)||present.contains(id))order.add(id);
            }
            saved=sameOrder(order,current)?null:new UserLibrary.Favorites(order);
            // Common path: the server returned the same IDs and every
            // model was already in memory. Do not copy or reindex tracks.
            if(snapshot.tracks.isEmpty()||!full&&!snapshot.fetched&&saved==null){
                songs=null;cloud=null;return;
            }
            Map<String,Track> combined=new LinkedHashMap<>();
            for(Track t:cached)combined.putIfAbsent(t.id,t);
            boolean changed=false;
            for(Track t:snapshot.tracks)if(!t.sameSong(combined.put(t.id,t)))changed=true;
            if(!changed){songs=null;cloud=null;return;}
            songs=new IndexedLibrary();songs.addAll(combined.values());songs.prepareIndex();
            cloud=new ArrayList<>(songs.size()-songs.deviceCount());
            for(Track t:songs)if(!t.local())cloud.add(t);
        }
    }
    private static void commit(Snapshot snapshot,Plan plan,boolean full,boolean manual){
        boolean newOrder=plan.saved!=null,newModels=plan.songs!=null;
        if(newOrder){
            likes=plan.order;
            plan.saved.save();
        }
        if(newModels){
            library.adopt(plan.songs);
            Store.writeSnapshot(Store.userKey("library"),plan.cloud);
        }
        String now=String.valueOf(System.currentTimeMillis()/1000);
        put(Store.userKey("checkedLikes"),now);
        if(full&&snapshot.missing==0)put(Store.userKey("checkedModels"),now);
        if(Playback.self!=null&&newOrder)Playback.self.publish(false);
        updatePart(newModels||newOrder?UI_LIKED:UI_LIKES_SYNC);
        if(manual&&listener!=null)hint(snapshot.skipped+snapshot.missing>0
            ?"Часть треков недоступна. Загружено "+snapshot.tracks.size()
            :"Треков в лайках · "+likes.size());
    }
    static void refresh(boolean manual){
        final int e=Net.epoch;
        if(!Net.signed()||on("offline"))return;
        if(updating()){if(manual)hint("Обновляем лайки…");return;}
        if(!manual&&e==failedSession&&SystemClock.elapsedRealtime()<retryAt)return;
        String plan=call("likesPolicy","manual",manual?1:0,"signed",1,"checked",get(Store.userKey("checkedLikes")),
            "details",get(Store.userKey("checkedModels")),"now",System.currentTimeMillis()/1000);
        if(plan.equals("skip"))return;
        boolean full=plan.equals("refresh");
        State initial=new State();
        active=e;
        if(manual&&listener!=null)hint("Обновляем лайки…");
        Journal.operation("api_start","likes",0);long begun=SystemClock.elapsedRealtime();
        prepare(e,initial.ids,initial,null,full,manual,begun);
    }
    private static void prepare(int e,List<String> before,State state,Snapshot fetched,
                                boolean full,boolean manual,long begun){
        Net.async(e,()->{
            try{
                Snapshot result=fetched!=null?fetched:fetch(state.catalog,full);
                if(fetched==null)Journal.operation("api_success_ms","likes",(int)Math.min(Integer.MAX_VALUE,SystemClock.elapsedRealtime()-begun));
                Plan plan=new Plan(result,before,state.ids,state.catalog,full);
                Net.ui.post(()->{
                    if(e!=Net.epoch)return;
                    if(!on("offline")&&!state.current()){
                        // Reuse the server response. Preserve intervening
                        // local actions without issuing another request.
                        prepare(e,before,new State(),result,full,manual,begun);
                        return;
                    }
                    active=-1;failedSession=-1;
                    if(!on("offline"))commit(result,plan,full,manual);
                    else updatePart(UI_LIKES_SYNC);
                });
            }catch(Exception ex){
                Journal.error("api_error","likes",ex,begun);
                Net.ui.post(()->{
                    if(e!=Net.epoch)return;
                    active=-1;failedSession=e;retryAt=SystemClock.elapsedRealtime()+60000;
                    updatePart(UI_LIKES_SYNC);if(listener!=null&&manual)hint(Net.explain(ex));
                });
            }
        });
    }
}
