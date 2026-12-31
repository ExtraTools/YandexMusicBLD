package app.local.yandexmusicbld;

import android.content.SharedPreferences;
import java.util.*;
import static app.local.yandexmusicbld.Core.*;

/** Resume a collection without carrying an account's queue into another one.
 * Local documents are device-wide, remote metadata stays inside its namespace. */
final class UserLibrary {
    private static volatile SharedPreferences favoritesFile;
    static String owner(){return Net.signed()?Net.uid():"device";}
    static void openFavorites(){
        favoritesFile=LargePreferences.split(prefs,app.getSharedPreferences("bld-favorites",0),true,owner());
    }
    static SharedPreferences favorites(){return favoritesFile!=null?favoritesFile:prefs;}
    private static final String[] RESUME={"origin","index","elapsed","session","station","wave","waveOptions","lessAi"};
    private static String key(String name,String owner){return "resume."+owner+"."+name;}
    private static void remember(String owner){
        SharedPreferences.Editor state=prefs.edit();
        for(String name:RESUME){
            String path=key(name,owner);
            if(name.equals("elapsed")&&Playback.self!=null&&on("resume"))
                state.putString(path,Integer.toString(Playback.elapsed()));
            else if(prefs.contains(name))state.putString(path,get(name));
            else state.remove(path);
        }
        state.apply();
        Store.write("queue."+owner,queue);
        Store.write("history."+owner,history);
    }
    /** Disk reads run on the sign-in worker. Applying the snapshot to the
     * views is contingent on the same account and auth generation. */
    static final class Snapshot {
        final String owner;
        final List<Track> songs=new ArrayList<>(),order=new ArrayList<>(),recent=new ArrayList<>();
        final Set<String> favorites=new LinkedHashSet<>();
        Snapshot(String uid){
            if(!Store.numeric(uid))throw new IllegalArgumentException();
            owner=uid;
            Set<String> remote=new HashSet<>();
            Store.read("library."+uid,songs);
            songs.removeIf(t->t.local()||!remote.add(t.id));
            for(String id:UserLibrary.favorites().getString("savedLikes."+uid,"").split(","))if(remote.contains(id))favorites.add(id);
            Store.read("history."+uid,recent);
            Store.read("queue."+uid,order);
        }
    }
    private static void restoreQueue(String owner,List<Track> pending){
        Playback.discardSeek();
        lineupRevision++;queue.clear();
        if(pending==null)Store.read("queue."+owner,queue);else queue.addAll(pending);
        if("device".equals(owner))queue.removeIf(track->!track.local());
        SharedPreferences.Editor state=prefs.edit();
        for(String name:RESUME){
            String path=key(name,owner);
            if(prefs.contains(path)&&(!queue.isEmpty()||"lessAi".equals(name)||"waveOptions".equals(name)))
                state.putString(name,get(path));
            else state.remove(name);
        }
        state.apply();
        index=number("index",-1);
        if(index<0||index>=queue.size())index=queue.isEmpty()?-1:0;
        Playback.actualFormat="";Playback.error="";
    }
    /** Prepare the ordered local and account copies in a single pass.
     * The owner checks the auth generation before publishing the result. */
    static final class Favorites {
        final String json,remote;
        Favorites(Collection<String> ids){
            StringBuilder all=new StringBuilder(ids.size()*12+2).append('[');
            StringBuilder cloud=new StringBuilder(ids.size()*10);
            for(String id:ids){
                if(all.length()>1)all.append(',');
                if(Store.trackKey(id)){
                    // Track keys contain only ASCII letters, numbers, - and _.
                    all.append('"').append(id).append('"');
                    if(cloud.length()!=0)cloud.append(',');
                    cloud.append(id);
                }else all.append(org.json.JSONObject.quote(id));
            }
            json=all.append(']').toString();remote=cloud.toString();
        }
        void save(){
            SharedPreferences.Editor state=favorites().edit().putString("likedOrder",json)
                .putString(LargePreferences.OWNER,owner()).remove("likes");
            if(Net.signed())state.putString(Store.userKey("savedLikes"),remote);
            state.apply();
        }
    }
    private static void rememberLikes(){
        if(!Net.signed())return;
        StringJoiner order=new StringJoiner(",");
        for(String id:likes)if(Store.trackKey(id))order.add(id);
        favorites().edit().putString(Store.userKey("savedLikes"),order.toString()).apply();
    }
    static void signedIn(Snapshot account){
        String owner=Net.uid();
        if(!owner.equals(account.owner))return;
        remember("device");
        library.removeIf(t->!t.local());library.forgetIndex();
        library.addAll(account.songs);
        likes.removeIf(id->!id.startsWith("content:")||library.lookup(id)==null);
        likes.addAll(account.favorites);
        persistLikes();
        if(!account.recent.isEmpty()){history.clear();history.addAll(account.recent);}
        else history.removeIf(t->!t.local());
        if(Playback.self==null)restoreQueue(owner,account.order);
        else Store.writeUser("queue",queue);
        FirstWave.invalidate();Transfers.initQueue();Artwork.invalidate();Offline.refresh();StreamCache.trimDuringScan();
    }
    private static List<Track> deviceHistory(){
        List<Track> recent=new ArrayList<>();Store.read("history.device",recent);
        recent.removeIf(t->!t.local());
        return recent;
    }
    static void signedOut(){
        if(!Net.signed())return;
        remember(Net.uid());rememberLikes();TreeCopies.disable();
        if(Playback.self!=null)Playback.self.endAccount();
        queue.clear();index=-1;results.clear();
        library.removeIf(t->!t.local());library.forgetIndex();likes.removeIf(id->!id.startsWith("content:"));
        history.clear();history.addAll(deviceHistory());
        prefs.edit().remove("uid").remove("login").remove("profileName").remove("profileIcon").remove("queue").remove("access").remove("refreshToken")
            .remove(StationSnapshot.KEY).apply();
        restoreQueue("device",null);persistLikes();
        FirstWave.invalidate();Transfers.initQueue();Artwork.invalidate();Offline.refresh();
    }
}
