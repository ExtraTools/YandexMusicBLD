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
        for(String id:ids)if(Store.numeric(id))joined.add(id);
        return joined.toString();
    }
    private static List<Track> fetch(List<Track> cached,boolean full)throws Exception{
        String raw=Net.decode("likes",Net.bytes("likes","",""));
        LinkedHashSet<String> order=new LinkedHashSet<>();
        for(String key:raw.split("\n"))if(Store.numeric(key))order.add(key);
        if(order.isEmpty()&&!raw.isEmpty()||order.size()>150000)throw new IOException();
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
                for(Track t:Net.batch("tracks",group,"").tracks)if(order.contains(t.id))models.put(t.id,t);
            }
        }
        List<Track> result=new ArrayList<>(ids.size());
        for(String key:ids)if(models.containsKey(key))result.add(models.get(key));
        if(!order.isEmpty()&&result.isEmpty())throw new IOException();
        return result;
    }
    private static void commit(List<Track> result,Set<String> before,boolean full,boolean manual){
        LinkedHashSet<String> updated=new LinkedHashSet<>();
        for(String key:likes)if(key.startsWith("content:"))updated.add(key);
        LinkedHashSet<String> remote=new LinkedHashSet<>();
        for(Track t:result)remote.add(t.id);
        if(before.equals(likes)){
            updated.addAll(remote);
        }else{
            // Bound the size of the three CSV fields entering one native call.
            if(remote.size()<40000&&likes.size()<40000&&before.size()<40000){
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
        if(full)put(Store.userKey("checkedModels"),now);
        if(Playback.self!=null&&newOrder)Playback.self.publish(false);
        update();
        if(manual&&listener!=null)hint("Треков в лайках · "+likes.size());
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
                List<Track> result=fetch(cached,full);
                Journal.operation("api_success_ms","likes",(int)Math.min(Integer.MAX_VALUE,SystemClock.elapsedRealtime()-begun));
                Net.ui.post(()->{
                    if(e!=Net.epoch)return;
                    active=-1;failedSession=-1;
                    if(!on("offline"))commit(result,before,full,manual);
                    else update();
                });
            }catch(Exception ex){
                Journal.operation("api_error","likes",ex instanceof Net.Status?((Net.Status)ex).code:-1);
                Net.ui.post(()->{
                    if(e!=Net.epoch)return;
                    active=-1;failedSession=e;retryAt=SystemClock.elapsedRealtime()+60000;
                    update();if(listener!=null&&manual)hint(Net.explain(ex));
                });
            }
        });
    }
}
