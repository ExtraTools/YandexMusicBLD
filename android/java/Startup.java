package app.local.yandexmusicbld;

import android.os.SystemClock;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import static app.local.yandexmusicbld.Core.*;

/** Reads library files on one worker. The activity receives a complete
 * snapshot on the main looper, including the saved queue and its position. */
final class Startup {
    private static final ArrayList<Runnable> waiting=new ArrayList<>();
    private static FutureTask<Startup> task;
    static boolean ready;
    private static long started;
    private final IndexedLibrary songs=new IndexedLibrary();
    private final List<Updates.Release> releases;
    private final List<Track> recent=new ArrayList<>(),order=new ArrayList<>();
    private final LinkedHashSet<String> liked=new LinkedHashSet<>();
    private int pos=-1;
    private Startup(){
        UserLibrary.openFavorites();
        RsResources.read(Core.app);
        if(!RsResources.hasFonts())RsFonts.restore(Core.app);
        if(!Store.read("device",songs)){
            load(songs,"library");songs.removeIf(t->!t.local());Store.write("device",songs);
        }
        if(Net.signed()){
            ArrayList<Track> account=new ArrayList<>();
            Store.read(Store.userKey("library"),account);
            for(Track t:account)if(!t.local())songs.add(t);
        }
        if(!Store.read(Store.userKey("history"),recent))load(recent,"history");
        if(!Store.read(Store.userKey("queue"),order))load(order,"queue");
        pos=number("index",-1);
        android.content.SharedPreferences favorites=UserLibrary.favorites();
        String orderText=favorites.getString("likedOrder","");
        if(orderText.isEmpty())liked.addAll(favorites.getStringSet("likes",Collections.emptySet()));
        else try{
            JSONArray json=new JSONArray(orderText);
            for(int i=0;i<json.length();i++)liked.add(json.getString(i));
        }catch(JSONException missing){liked.addAll(favorites.getStringSet("likes",Collections.emptySet()));}
        if(!LargePreferences.belongs(favorites,UserLibrary.owner())){
            // A process death between changing account and saving its view
            // may leave another owner's order on disk. Local documents are
            // device-wide, but remote IDs must come from this account.
            liked.removeIf(id->!id.startsWith("content:")||songs.lookup(id)==null);
            if(Net.signed())for(String id:favorites.getString(Store.userKey("savedLikes"),"").split(","))
                if(Store.trackKey(id)&&songs.lookup(id)!=null)liked.add(id);
        }
        if(!Net.signed()){
            order.removeIf(t->!t.local());recent.removeIf(t->!t.local());
            liked.removeIf(id->!id.startsWith("content:"));
        }
        if(pos<0||pos>=order.size())pos=order.isEmpty()?-1:0;
        songs.prepareIndex();
        releases=Updates.readHistory();
    }
    static void start(){
        if(ready||task!=null)return;
        started=SystemClock.elapsedRealtime();
        task=new FutureTask<Startup>(Startup::new){
            @Override protected void done(){Net.ui.post(Startup::finish);}
        };
        Thread thread=new Thread(task,"BLD-library");
        thread.start();
    }
    static void after(Runnable callback){
        if(ready){callback.run();return;}
        waiting.add(callback);start();
    }
    static void remove(Runnable callback){waiting.remove(callback);}
    // Only FutureTask.done posts this callback. Service creation must never
    // wait on the library worker, even after Android reclaims the process.
    private static void finish(){
        if(ready||task==null||!task.isDone())return;
        try{
            Startup loaded=task.get();
            library.adopt(loaded.songs);history.addAll(loaded.recent);
            queue.addAll(loaded.order);index=loaded.pos;
            // FutureTask has finished. Use its ordered set directly instead
            // of rehashing every restored ID in front of the first frame.
            if(likes.isEmpty())likes=loaded.liked;
            else likes.addAll(loaded.liked);
            Updates.acceptHistory(loaded.releases);
            Journal.event("library_ms",(int)(SystemClock.elapsedRealtime()-started));
        }catch(Exception failure){
            Journal.event("library_error",1);
        }
        task=null;ready=true;
        // A service may be the first entry point. Share its initial inventory
        // with the Activity and only repeat it if trimming actually evicts data.
        if(Net.signed()){Transfers.initQueue();Offline.foreground();StreamCache.trimDuringScan();}
        ArrayList<Runnable> todo=new ArrayList<>(waiting);waiting.clear();
        for(Runnable action:todo)action.run();
    }
}
