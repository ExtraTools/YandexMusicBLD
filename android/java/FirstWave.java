package app.local.yandexmusicbld;

import android.os.SystemClock;
import java.lang.ref.WeakReference;
import java.util.concurrent.*;
import static app.local.yandexmusicbld.Core.*;

/** Shares an in-flight batch between launch and a tap. Preparations stay in
 * memory, expire and do not open audio, start a service or send play events. */
final class FirstWave {
    private static FirstWave slot;
    private static Link reservation;
    private final MediaRequest pending=new MediaRequest();
    private static long quietUntil;
    private final long revision=playRevision,created=SystemClock.elapsedRealtime();
    private final int epoch=Net.epoch;
    private final String seed,key;
    private volatile WeakReference<Main> requester;
    private boolean restarted,showLoading;
    private long playAt;
    private String title="";
    // The title travels with the accepted request, even when the visible rail
    // has already changed. In private mode retain it only in this process.
    private static String privateTitle="",privateSession="";
    private static int privateEpoch=-1;
    static String activeName(String fallback){
        if(on("private")&&privateEpoch==Net.epoch&&!privateTitle.isEmpty()&&privateSession.equals(get("session")))return privateTitle;
        String id=get("station");
        if(!id.isEmpty()&&"Моя волна".equals(fallback))
            return Wheel.name(id,"favorites".equals(id)||"user:favorite".equals(id)?"Любимые":fallback);
        return fallback;
    }
    private String origin(){
        boolean hidden=on("private");
        privateTitle=hidden?title:"";privateEpoch=epoch;privateSession=hidden?result.session:"";
        String label=hidden?"":title;
        if(!hidden&&label.isEmpty()&&!seed.isEmpty())label=Wheel.name(seed,"");
        return call("origin","radio",1,"station",seed,"heading",label);
    }
    private Net.Batch result;
    private Link file;
    private FirstWave(String seed,String key){this.seed=seed;this.key=key;}
    private static String keyOf(String seed){
        return String.join("\n",Net.uid(),seed,get("family"),get("lessAi"),prefs.contains("waveOptions")?get("waveOptions"):"-");
    }
    static void qualityChanged(){
        // A station request has no audio format. Keep an explicit Play
        // until its batch arrives and choose the format when resolving audio.
        if(slot!=null&&slot.requester!=null&&slot.result==null)return;
        invalidate();
    }
    static void cancelRequested(){
        // Pause, seek or a manual skip after starting a radio request
        // belongs to the listener. A later batch cannot undo that action.
        FirstWave v=slot;
        if(v==null||v.requester==null)return;
        slot=null;
        v.pending.cancel();
        if(v.file!=null)v.file.cancel();
        if(v.showLoading&&current()==null)update();
    }
    static void invalidate(){
        if(slot!=null){
            slot.pending.cancel();
            if(slot.file!=null)slot.file.cancel();
        }
        if(reservation!=null)reservation.cancel();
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
        return current()==null&&v!=null&&v.showLoading&&v.result==null&&v.seed.isEmpty()&&v.valid();
    }
    static boolean primed(){
        return slot!=null&&slot.result!=null&&slot.file!=null&&slot.file.task.isDone();
    }
    static void maybe(Main main){
        if(!main.active||!"home".equals(main.page)||current()!=null||!on("preload")||!Net.signed()||on("offline"))return;
        request(main,"",false);
    }
    static void request(Main host,String seed,boolean play){request(host,seed,play,"");}
    static void request(Main host,String seed,boolean play,String title){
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
            invalidate();
            slot=new FirstWave(seed,key);
            if(!play)quietUntil=now+120000;
        }
        boolean announce=false;
        if(play){
            String label=clean(title).trim();
            slot.title=label.length()>300?label.substring(0,label.offsetByCodePoints(0,Math.min(299,label.codePointCount(0,label.length()))))+"…":label;
            announce=slot.requester==null;
            if(announce)slot.playAt=now;
            slot.requester=new WeakReference<>(host);
            if(action.equals("start")){slot.launch();return;}
        }
        if(fresh)slot.fetch();
        // Fast results go directly to the song. Never rebuild the home screen
        // or launch a system toast in front of the first network request.
        if(announce)Net.ui.postDelayed(slot::showPending,320);
    }
    private void showPending(){
        if(result!=null||requester==null||!valid())return;
        Main host=requester.get();
        if(host==null||!host.active||host.isDestroyed())return;
        if(current()==null&&seed.isEmpty()&&"home".equals(host.page)){
            showLoading=true;
            if(!host.showPendingWave())update();
        }else host.toast("Настраиваем волну…");
    }
    // Keep service order within each group. A station may echo the last
    // played song or repeat keys in a batch. Do not lose a small station
    // merely because all its songs have appeared before.
    static void preferFresh(Net.Batch page,String history){
        if(page.tracks.size()<2)return;
        java.util.HashSet<String> recent=new java.util.HashSet<>(java.util.Arrays.asList(history.split(",")));
        String last=history.substring(history.lastIndexOf(',')+1);
        java.util.LinkedHashMap<String,Track> fresh=new java.util.LinkedHashMap<>(),past=new java.util.LinkedHashMap<>();
        Track previous=null;
        for(Track t:page.tracks){
            if(t.id.equals(last)){if(previous==null)previous=t;continue;}
            (recent.contains(t.id)?past:fresh).putIfAbsent(t.id,t);
        }
        page.tracks.clear();page.tracks.addAll(fresh.values());page.tracks.addAll(past.values());
        if(previous!=null)page.tracks.add(previous);
    }
    private void fetch(){
        Net.station(epoch,pending,()->{
            try{
                Net.guard();
                // The worker can outlive the Wi-Fi network that queued the
                // preview. A tap can join even while this decision is posted.
                if(requester==null&&on("wifi")&&Net.transport()!=2){
                    Net.ui.post(this::skippedPreview);
                    return;
                }
                Journal.operation("api_start","wave",0);
                Net.Batch ready=Net.batch("wave",seed,"");
                Journal.operation("api_success_ms","wave",(int)(SystemClock.elapsedRealtime()-created));
                Net.ui.post(()->complete(ready,ready.tracks.isEmpty()?"Нет треков для волны":""));
            }catch(Exception ex){
                Journal.operation("api_error","wave",ex instanceof Net.Status?((Net.Status)ex).code:-1);
                Net.ui.post(()->complete(null,Net.explain(ex)));
            }
        });
    }
    private void skippedPreview(){
        if(slot!=this)return;
        Main host=requester==null?null:requester.get();
        if(host==null||!host.active||host.isDestroyed()||epoch!=Net.epoch||revision!=playRevision||on("offline")||!Net.signed()){
            slot=null;quietUntil=0;return;
        }
        // The skipped worker can still be unwinding its MediaRequest.
        // Give the joined tap a fresh owner and preserve its original time.
        refresh(false);
    }
    private void refresh(boolean retried){
        slot=new FirstWave(seed,keyOf(seed));slot.requester=requester;slot.title=title;slot.restarted=retried;slot.playAt=playAt;
        slot.fetch();
        if(requester!=null)Net.ui.postDelayed(slot::showPending,320);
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
            refresh(true);
            return;
        }
        if(!"accept".equals(decision)){slot=null;return;}
        if(!error.isEmpty()){
            slot=null;
            if(seed.isEmpty()&&current()==null)update();
            if(owner!=null&&owner.active)owner.toast(error);
            return;
        }
        preferFresh(batch,current()==null?"":current().id);
        result=batch;
        if(requester!=null){launch();return;}
        if(!on("preload")||on("private")||on("eco")&&!on("savePrefetch")||on("wifi")&&Net.transport()!=2){
            slot=null;return;
        }
        Track first=batch.tracks.get(0);
        if(seed.isEmpty()&&current()==null)update();
        if(Offline.playable(first))return;
        file=new Link(first,get("quality"),true);
    }
    // A tap on the preview opens the cover in the paused player. Keep the
    // prefetched stream available to Play without starting a service here.
    static void open(Main screen,Track expected){
        FirstWave ready=slot;
        if(expected==null||expected!=preview()||ready==null||!screen.active)return;
        slot=null;
        reservation=ready.file;
        prefs.edit().putString("session",ready.result.session).putString("station",ready.seed).apply();
        selectQueue(ready.result.tracks,0,true,0,ready.origin(),true,false);
        screen.go("player");
    }
    private void launch(){
        if(!valid())return;
        Main host=requester.get();
        slot=null;
        if(host==null||!host.active||host.isDestroyed()){
            if(file!=null)file.cancel();
            return;
        }
        // An explicit Play can resolve the selected URL while Android
        // creates the foreground service. Never open audio during a preview.
        Track first=result.tracks.get(0);
        if(file==null&&!Offline.playable(first))file=new Link(first,get("quality"),false);
        reservation=file;
        prefs.edit().putString("session",result.session).putString("station",seed).apply();
        long issued=playAt>0?playAt:Journal.now();
        Journal.event("wave_start_ms",Journal.elapsed(issued),new TraceLine().n("prepared",created<issued?1:0));
        selectQueue(result.tracks,0,true,0,origin(),false,true,issued);
    }
    // Explicit non-radio selections can use the same head start while
    // Android creates a cold service. Do not fetch a speculative track or
    // duplicate an already warm decoder. Discard a superseded station too.
    static void selected(Track song){
        if(slot!=null&&slot.revision!=playRevision){
            slot.pending.cancel();
            if(slot.file!=null)slot.file.cancel();
            slot=null;
        }
        String quality=get("quality");
        boolean eligible=song!=null&&!song.local()&&!on("offline")&&Net.signed()
            &&(!on("family")||!song.explicit);
        if(reservation!=null){
            if(eligible&&reservation.matches(song,quality))return;
            reservation.cancel();reservation=null;
        }
        if(!eligible||Playback.self!=null||Offline.playable(song))return;
        reservation=new Link(song,quality,false);
    }
    // Selection and transfer of ownership happen on the main looper. A
    // pending link retains a single track, never its activity or full batch.
    static Link take(Track track,String quality){
        Link link=reservation;
        if(link==null)return null;
        reservation=null;
        if(link.matches(track,quality))return link;
        link.cancel();return null;
    }
    static final class Link {
        private final Track track;
        private final String quality;
        private final boolean speculative;
        private final int epoch=Net.epoch;
        private final long created=SystemClock.elapsedRealtime();
        private final MediaRequest request=new MediaRequest();
        private final FutureTask<Net.Stream> task;
        Link(Track song,String pref,boolean preview){
            track=song;quality=pref;speculative=preview;
            task=new FutureTask<>(()->{
                Net.guard();
                if(track.local()||Transfers.saved(track)||StreamCache.find(track)!=null)return null;
                // get() can still resolve once on explicit playback.
                if(speculative&&on("wifi")&&Net.transport()!=2)return null;
                return Net.source(track,quality);
            });
            Net.station(epoch,request,task);
        }
        boolean matches(Track song,String pref){
            return track==song&&epoch==Net.epoch&&quality.equals(pref)&&!task.isCancelled()
                &&SystemClock.elapsedRealtime()-created<120000&&(!speculative||on("preload"));
        }
        void cancel(){task.cancel(false);request.cancel();}
        Net.Stream get()throws Exception{
            // The station workers may both be busy. FutureTask also lets
            // the decoder claim queued work without starting a second GET.
            task.run();
            try{
                Net.Stream ready=task.get(30,TimeUnit.SECONDS);
                Net.guard();
                if(ready!=null){Journal.event("first_wave_ready",speculative?1:0);return ready;}
            }catch(ExecutionException e){
                if(!speculative||e.getCause() instanceof Net.Status){
                    if(e.getCause() instanceof Exception)throw (Exception)e.getCause();
                    throw e;
                }
            }catch(TimeoutException timeout){
                cancel();throw new java.net.SocketTimeoutException();
            }
            Net.guard();return Net.source(track,quality);
        }
    }
}
