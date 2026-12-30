package app.local.yandexmusicbld;

import java.util.*;
import static app.local.yandexmusicbld.Core.*;

// One authoritative state for the list, expanded player and system media
// controls. Network results are ignored when the account changes.
final class Reactions {
    private static final Set<String> inFlight=new HashSet<>();
    private static void likedFirst(String id){
        String[] old=likes.toArray(new String[0]);
        likes.clear();likes.add(id);Collections.addAll(likes,old);
    }
    private static void complete(boolean blocked){
        persistLikes();
        if(blocked)update();else updatePart(UI_LIKED);
        if(Playback.self!=null)Playback.self.publish(false);
    }
    private static void hint(String text){android.widget.Toast.makeText(app,text,android.widget.Toast.LENGTH_SHORT).show();}
    static void toggle(Track t,boolean block){
        if(t==null)return;
        String kind=block?"dislike":call("mode","action","like","isLiked",likes.contains(t.id)?1:0,"local",t.local()?1:0,"signed",Net.signed()?1:0);
        if(t.local()){
            if(block)return;
            if(!likes.remove(t.id))likedFirst(t.id);
            if(library.lookup(t.id)==null){Core.add(t);saveLibrary();}
            complete(false);return;
        }
        if(!Net.signed()||on("offline")){hint("Нет связи с коллекцией Яндекса");return;}
        final int e=Net.epoch;
        final String key=e+"."+t.id;
        if(!inFlight.add(key))return;
        Journal.operation("api_start",kind,0);
        Net.async(e,()->{
            try{
                Net.api(kind,t.id,"");
                Journal.operation("api_success",kind,0);
                Net.ui.post(()->{
                    inFlight.remove(key);
                    if(e!=Net.epoch)return;
                    if(block){
                        hint("Трек скрыт из рекомендаций");
                        if(current()!=null&&current().id.equals(t.id)&&Playback.self!=null)Playback.self.step("dislike");
                    }else if(kind.equals("like")){
                        likedFirst(t.id);Core.mergeCloud(Collections.singleton(t));
                        if(on("saveLikes"))Transfers.enqueue(Collections.singletonList(t),Transfers.preferredQuality(),"likes");
                    }else likes.remove(t.id);
                    complete(block);
                });
            }catch(Exception ex){
                Journal.operation("api_error",kind,ex instanceof Net.Status?((Net.Status)ex).code:-1);
                Net.ui.post(()->{inFlight.remove(key);if(e==Net.epoch)hint(Net.explain(ex));});
            }
        });
    }
    static void clear(){inFlight.clear();RsFavorites.clear();}
}
