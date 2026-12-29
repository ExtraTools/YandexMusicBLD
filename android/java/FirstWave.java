package app.local.yandexmusicbld;

import android.os.SystemClock;
import java.lang.ref.WeakReference;
import java.util.concurrent.*;
import static app.local.yandexmusicbld.Core.*;

/** Shares an in-flight batch between launch and a tap. Preparations stay in
 * memory, expire and do not open audio, start a service or send play events. */
final class FirstWave {
    private static FirstWave slot;
    private static volatile FirstWave reservation;
    private static long quietUntil;
    private final long revision=playRevision,created=SystemClock.elapsedRealtime();
    private final int epoch=Net.epoch;
    private final String seed,key,quality=get("quality");
    private WeakReference<Main> requester;
    private boolean restarted;
    private Net.Batch result;
    private FutureTask<Net.Stream> file;
    private FirstWave(String seed,String key){this.seed=seed;this.key=key;}
    private static String keyOf(String seed){
        return String.join("\n",Net.uid(),seed,get("family"),get("lessAi"),prefs.contains("waveOptions")?get("waveOptions"):"-",get("quality"));
    }
    static void invalidate(){
        slot=null;reservation=null;quietUntil=0;
    }
    // The preview is UI state only. It must not publish a MediaSession,
    // take audio focus or become the current track before the user presses Play.
    static Track preview(){
        FirstWave v=slot;
        return current()==null&&v!=null&&v.valid()&&v.seed.isEmpty()&&on("preload")&&!on("private")
                &&v.result!=null&&!v.result.tracks.isEmpty()?v.result.tracks.get(0):null;
    }
    static boolean loading(){
        FirstWave v=slot;
        return current()==null&&v!=null&&v.valid()&&v.result==null&&v.seed.isEmpty();
    }
    static boolean primed(){
        return slot!=null&&slot.result!=null&&slot.file!=null&&slot.file.isDone();
    }
    static void maybe(Main main){
        if(!main.active||!"home".equals(main.page)||current()!=null||!on("preload")||!Net.signed()||on("offline"))return;
        request(main,"",false);
    }
    static void request(Main host,String seed,boolean play){
        String key=keyOf(seed);
        long now=SystemClock.elapsedRealtime();
        boolean same=slot!=null&&slot.epoch==Net.epoch&&slot.revision==playRevision&&slot.key.equals(key);
        String action=call("firstStation","signed",Net.signed()?1:0,"offline",get("offline"),"play",play?1:0,
            "custom",seed.isEmpty()?0:1,"preload",get("preload"),"private",get("private"),"eco",get("eco"),
            "savePrefetch",get("savePrefetch"),"age",slot==null?0:now-slot.created,"same",same?1:0,
            "current",current()==null?0:1,"ready",slot!=null&&slot.result!=null?1:0,
            "busy",slot!=null&&slot.requester!=null?1:0,"wifiOnly",get("wifi"),
            "wifi",!on("wifi")||Net.transport()==2?1:0,"cooldown",now<quietUntil?1:0);
        if("skip".equals(action))return;
        boolean fresh=action.equals("prepare")||action.equals("fetch");
        if(fresh){
            slot=new FirstWave(seed,key);reservation=null;
            if(!play)quietUntil=now+120000;
            if(seed.isEmpty()&&current()==null)update();
        }
        if(play){
            boolean repeated=slot.requester!=null;
            slot.requester=new WeakReference<>(host);
            if(action.equals("start")){slot.launch();return;}
            if(!repeated)host.toast("Настраиваем волну…");
        }
        if(fresh)slot.fetch();
    }
    private void fetch(){
        Journal.operation("api_start","wave",0);
        Net.async(epoch,()->{
            try{
                Net.guard();Net.Batch ready=Net.batch("wave",seed,"");
                Journal.operation("api_success_ms","wave",(int)(SystemClock.elapsedRealtime()-created));
                Net.ui.post(()->complete(ready,ready.tracks.isEmpty()?"Нет треков для волны":""));
            }catch(Exception ex){
                Journal.operation("api_error","wave",ex instanceof Net.Status?((Net.Status)ex).code:-1);
                Net.ui.post(()->complete(null,Net.explain(ex)));
            }
        });
    }
    private boolean valid(){
        return this==slot&&epoch==Net.epoch&&revision==playRevision&&!on("offline")&&key.equals(keyOf(seed));
    }
    private void complete(Net.Batch batch,String error){
        if(this!=slot)return;
        Main owner=requester==null?null:requester.get();
        String decision=call("waveResult","owner",epoch==Net.epoch?1:0,"offline",get("offline"),
            "sameQueue",revision==playRevision?1:0,"samePrefs",key.equals(keyOf(seed))?1:0,
            "pressed",requester!=null?1:0,"active",owner!=null&&owner.active&&!owner.isDestroyed()?1:0,
            "restarted",restarted?1:0);
        if("refresh".equals(decision)){
            slot=new FirstWave(seed,keyOf(seed));slot.requester=requester;slot.restarted=true;
            slot.fetch();return;
        }
        if(!"accept".equals(decision)){slot=null;return;}
        if(!error.isEmpty()){
            slot=null;
            if(seed.isEmpty()&&current()==null)update();
            if(owner!=null&&owner.active)owner.toast(error);
            return;
        }
        result=batch;
        if(requester!=null){launch();return;}
        if(!on("preload")||on("private")||on("eco")&&!on("savePrefetch")||on("wifi")&&Net.transport()!=2){
            slot=null;return;
        }
        Track first=batch.tracks.get(0);
        if(seed.isEmpty()&&current()==null)update();
        if(Offline.playable(first))return;
        file=new FutureTask<>(()->{Net.guard();return Net.source(first,quality);});
        Net.async(epoch,file);
    }
    // A tap on the preview opens the cover in the paused player. Keep the
    // prefetched stream available to Play without starting a service here.
    static void open(Main screen,Track expected){
        FirstWave ready=slot;
        if(expected==null||expected!=preview()||ready==null||!screen.active)return;
        slot=null;
        if(ready.file!=null)reservation=ready;
        prefs.edit().putString("session",ready.result.session).putString("station",ready.seed).apply();
        selectQueue(ready.result.tracks,0,true,0,call("origin","radio",1,"station",ready.seed),true,false);
        screen.go("player");
    }
    private void launch(){
        if(!valid())return;
        Main host=requester.get();
        slot=null;
        if(host==null||!host.active||host.isDestroyed())return;
        if(file!=null)reservation=this;
        prefs.edit().putString("session",result.session).putString("station",seed).apply();
        select(result.tracks,0,true,0,call("origin","radio",1,"station",seed));
    }
    // Deck calls this on its worker. Reserving by identity makes a stale
    // file URL unusable after an account, quality or selection change.
    static Net.Stream source(Track t,String quality)throws Exception{
        FirstWave slot=reservation;
        if(slot!=null&&slot.epoch==Net.epoch&&slot.result.tracks.get(0)==t&&slot.quality.equals(quality)
                &&SystemClock.elapsedRealtime()-slot.created<120000&&on("preload")){
            reservation=null;
            try{
                Net.Stream prepared=slot.file.get(20,TimeUnit.SECONDS);
                Net.guard();Journal.event("first_wave_ready",1);return prepared;
            }catch(ExecutionException|TimeoutException e){
                if(e.getCause() instanceof Net.Status)throw (Net.Status)e.getCause();
            }
        }
        return Net.source(t,quality);
    }
}
