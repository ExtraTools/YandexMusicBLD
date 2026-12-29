package app.local.yandexmusicbld;

import android.os.SystemClock;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import static app.local.yandexmusicbld.Core.*;

/** Shared session state for record headers and the expanded player. All
 * state changes happen on the UI thread, including network completions.
 * A playlist kind alone is not a unique identifier across accounts. */
final class RsFavorites {
    private static int epoch=-1;
    private static final Set<String> pending=new HashSet<>();
    private static final Map<String,Long> fetched=new HashMap<>();
    private static final Map<String,Set<String>> known=new HashMap<>();
    private static final Map<String,Boolean> edited=new HashMap<>();
    static void clear(){
        epoch=Net.epoch;pending.clear();known.clear();edited.clear();fetched.clear();
    }
    private static void guard(){
        if(epoch!=Net.epoch)clear();
    }
    private static String key(String type,String id,String owner){
        return type+"/"+(type.equals("list")?owner+"/":"")+id;
    }
    static boolean has(String type,String id,String owner){
        guard();
        String token=key(type,id,owner);
        Set<String> marked=known.get(type);
        return edited.getOrDefault(token,marked!=null&&marked.contains(token));
    }
    static boolean busy(String type,String id,String owner){
        guard();return pending.contains(key(type.equals("muted")?"artist":type,id,owner));
    }
    static void remember(String type,String id,String owner,boolean saved){
        guard();
        edited.put(key(type,id,owner),saved);
        if(saved&&type.equals("artist"))edited.put(key("muted",id,""),false);
        if(saved&&type.equals("muted"))edited.put(key("artist",id,""),false);
    }
    static void fromCollection(String kind,List<Browse.Entry> rows){
        String type;
        switch(kind){
            case "favoriteArtists":type="artist";break;
            case "favoriteAlbums":type="album";break;
            case "dislikedArtists":case "dislikes":type="muted";break;
            case "favoriteLists":case "playlists":type="list";break;
            default:return;
        }
        guard();
        Set<String> items=new HashSet<>();
        int tab=0;
        for(Browse.Entry e:rows){
            if(e.type.equals("@tab")){tab++;continue;}
            if(type.equals("album")&&tab>1)continue; // Presaved albums have their own tab.
            if(!Store.numeric(e.id))continue;
            if(type.equals("list")?!"sharedList".equals(e.type):
                !e.type.equals(type.equals("muted")?"artist":type))continue;
            items.add(key(type,e.id,e.scope));
        }
        // Legacy /playlists/list contains only the user's creations, not likes.
        if(kind.equals("playlists")&&tab==0&&items.isEmpty())return;
        known.put(type,items);fetched.put(type,SystemClock.elapsedRealtime());
    }
    static void refresh(String type){
        guard();
        if(!Net.signed()||on("offline")||on("eco"))return;
        long now=SystemClock.elapsedRealtime();
        Long last=fetched.get(type);
        if(last!=null&&now-last<300000)return;
        String lookup;
        switch(type){
            case "artist":lookup="favoriteArtists";break;
            case "muted":lookup="dislikedArtists";break;
            case "album":lookup="favoriteAlbums";break;
            case "list":lookup="favoriteLists";break;
            default:return;
        }
        int e=epoch;fetched.put(type,now);
        Net.async(e,()->{
            try{
                List<Browse.Entry> rows=Browse.read(lookup,"");
                Net.ui.post(()->{
                    if(e!=Net.epoch||epoch!=e)return;
                    fromCollection(lookup,rows);
                    updateTransport();
                });
            }catch(Exception failure){
                Journal.operation("api_error",lookup,failure instanceof Net.Status?((Net.Status)failure).code:-1);
                Net.ui.post(()->{
                    if(e==Net.epoch&&epoch==e&&fetched.getOrDefault(type,-1L)==now)
                        fetched.put(type,SystemClock.elapsedRealtime()-270000L);
                });
            }
        });
    }
    static void toggle(Main host,String type,String id,String owner){
        if(!host.active||host.browse.unavailable())return;
        guard();
        boolean add=!has(type,id,owner);
        String action=call("entityReaction","type",type,"id",id,"owner",owner,"add",add?1:0);
        if(action.isEmpty()){host.toast("Не удалось определить раздел коллекции");return;}
        String token=key(type.equals("muted")?"artist":type,id,owner);
        if(!pending.add(token))return;
        int e=epoch;
        // Don't overwrite previous state on failure or allow a double tap
        // to issue the same add/remove request twice.
        if(host.entityHero!=null)host.entityHero.refreshMarks();
        long begun=SystemClock.elapsedRealtime();
        Journal.operation("api_start",action,0);
        Net.async(e,()->{
            try{
                Net.api(action,id,type.equals("list")?owner:"");
                Journal.operation("api_success",action,0);
                Net.ui.post(()->{
                    if(e!=Net.epoch||epoch!=e)return;
                    pending.remove(token);remember(type,id,owner,add);
                    if(!host.isDestroyed()){
                        if(type.equals("artist")||type.equals("muted")&&add)host.details.cards.favoriteChanged(id,type.equals("artist")&&add);
                        if(type.equals("list"))host.details.cards.invalidateLists();
                        host.rsLibrary.invalidate(type);
                    }
                    updateTransport();
                });
            }catch(Exception failure){
                Journal.error("api_error",action,failure,begun);
                Net.ui.post(()->{
                    if(e!=Net.epoch||epoch!=e)return;
                    pending.remove(token);
                    if(host.active&&!host.isDestroyed())host.toast(Net.explain(failure));
                    updateTransport();
                });
            }
        });
    }
}
