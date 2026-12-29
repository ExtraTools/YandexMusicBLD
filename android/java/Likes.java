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
    private static void commit(Snapshot snapshot,Set<String> before,boolean full,boolean manual){
        List<Track> result=snapshot.tracks;
        LinkedHashSet<String> updated=new LinkedHashSet<>();
        for(String key:likes)if(key.startsWith("content:"))updated.add(key);
        LinkedHashSet<String> remote=new LinkedHashSet<>();
        // Keep a cached track if the detail endpoint omitted it. If even one
        // reference could not be decoded, the snapshot proves additions but
        // cannot prove removals. Concurrent taps are reconciled below.
        if(snapshot.missing==0)remote.addAll(snapshot.order);
        else{
            HashSet<String> resolved=new HashSet<>();
            for(Track t:result)resolved.add(t.id);
            for(String key:snapshot.order)if(resolved.contains(key)||library.lookup(key)!=null)remote.add(key);
        }
        if(snapshot.skipped>0)for(String id:before)if(Store.trackKey(id))remote.add(id);
        if(before.equals(likes)){
            updated.addAll(remote);
        }else{
            // Bound the size of the three CSV fields entering one native call.
            if(remote.size()+likes.size()+before.size()<60000){
                String rows=call("mergeLikes","before",cloudIds(before),"current",cloudIds(likes),"remote",cloudIds(remote));
                if(!rows.isEmpty())Collections.addAll(updated,rows.split(","));
            }else{
                Set<String> gone=new HashSet<>(before);gone.removeAll(likes);
                for(String id:likes)if(!before.contains(id))updated.add(id);
                for(String id:remote)if(!gone.contains(id))updated.add(id);
            }
        }
        boolean newOrder=!new ArrayList<>(updated).equals(new ArrayList<>(likes));
        if(newOrder){likes.clear();likes.addAll(updated);persistLikes();}
        if(!result.isEmpty()&&(full||newOrder||library.size()<updated.size())){
            Core.mergeCloud(result);
        }
        String now=String.valueOf(System.currentTimeMillis()/1000);
        put(Store.userKey("checkedLikes"),now);
        if(full&&snapshot.missing==0)put(Store.userKey("checkedModels"),now);
        if(Playback.self!=null&&newOrder)Playback.self.publish(false);
        update();
        if(manual&&listener!=null)hint(snapshot.skipped+snapshot.missing>0
            ?"Часть треков недоступна. Загружено "+result.size()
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
        Set<String> before=new LinkedHashSet<>(likes);
        List<Track> cached=full?Collections.emptyList():new ArrayList<>(library);
        active=e;
        if(manual&&listener!=null)hint("Обновляем лайки…");
        Journal.operation("api_start","likes",0);long begun=SystemClock.elapsedRealtime();
        update();
        Net.async(e,()->{
            try{
                Snapshot result=fetch(cached,full);
                Journal.operation("api_success_ms","likes",(int)Math.min(Integer.MAX_VALUE,SystemClock.elapsedRealtime()-begun));
                Net.ui.post(()->{
                    if(e!=Net.epoch)return;
                    active=-1;failedSession=-1;
                    if(!on("offline"))commit(result,before,full,manual);
                    else update();
                });
            }catch(Exception ex){
                Journal.error("api_error","likes",ex,begun);
                Net.ui.post(()->{
                    if(e!=Net.epoch)return;
                    active=-1;failedSession=e;retryAt=SystemClock.elapsedRealtime()+60000;
                    update();if(listener!=null&&manual)hint(Net.explain(ex));
                });
            }
        });
    }
}
