package app.local.yandexmusicbld;

import android.app.*;
import android.content.*;
import android.net.*;
import android.os.*;
import java.util.*;
import java.io.*;
import java.util.concurrent.*;
import java.net.HttpURLConnection;
import static app.local.yandexmusicbld.Core.*;

// Both legacy private files and published MediaStore tracks are scoped to an account.
public final class Transfers extends Service {
    private static LinkedHashMap<String,Track> pending=new LinkedHashMap<>(),failed=new LinkedHashMap<>();
    private static final ArrayList<Runnable> waiting=new ArrayList<>();
    private static int ticket;
    static boolean loading,persistenceError;
    private static int total;
    private static String owner="";
    static Transfers self;
    static String status="";
    private static final ExecutorService worker=Workers.pool("download",1);
    private volatile int generation;
    private boolean running,inspecting;
    private int attempts,failureStreak;
    private boolean started;
    static int total(){return total;}
    static boolean paused(){return !owner.isEmpty()&&on("downloadPause."+owner);}
    private static void pauseState(boolean value){
        if(!owner.isEmpty())put("downloadPause."+owner,value?"1":"0");
    }
    private static void dismissPause(){
        app.getSystemService(NotificationManager.class).cancel(30);
    }
    // Keep a server cooldown across connectivity callbacks and pause/resume.
    private static long notBefore;
    private volatile HttpURLConnection active;
    private volatile MediaRequest opening;
    private static String clearing="";
    // Main-thread state. A removal queued behind a rename can already have
    // deleted the file and its format by the time the UI sees that rename.
    private static final Set<String> erasing=new HashSet<>();
    static void clearSaved(String account){
        if(!Net.signed()||!Net.uid().equals(account))return;
        if(self!=null||!clearing.isEmpty())return;
        clearing=account;
        int session=Net.epoch;
        // The same worker orders remove operations and final download renames.
        worker.execute(()->{
            int failed;
            try{
                failed=session==Net.epoch&&account.equals(Net.uid())?CacheFiles.clearDownloads(folder(account)):1;
                if(failed==0)failed=MusicFiles.clear(account);
                if(failed==0){
                    DownloadStore.forget(account,"");
                    // Remove legacy format hints only for this account.
                    String prefix="fmt."+account+".";
                    SharedPreferences.Editor cleanup=prefs.edit();
                    for(String key:prefs.getAll().keySet())if(key.startsWith(prefix))cleanup.remove(key);
                    cleanup.apply();
                }
            }catch(RuntimeException failure){failed=1;}
            int issues=failed;
            Net.ui.post(()->{
                clearing="";
                if(session==Net.epoch&&Net.uid().equals(account)){
                    if(issues>0)Journal.event("clear_download_error",issues);
                    if(listener!=null)android.widget.Toast.makeText(app,issues>0?
                        "Часть файлов не удалось удалить":"Скачанные треки удалены",
                        android.widget.Toast.LENGTH_SHORT).show();
                    if(issues==0)Offline.removed(account,"");
                    else{Offline.refresh();update();}
                }
                if(self!=null)self.pump();
            });
        });
    }
    private void cancelIO(){
        MediaRequest request=opening;
        if(request!=null)request.cancel();
        MediaRequest.disconnect(active);
    }
    static void policyChanged(){
        if(defer(Transfers::policyChanged))return;
        if(self!=null){self.pump();return;}
        if(!on("offline")&&!paused()&&Net.signed()&&on("held."+Net.uid())&&left()>0)order("resume");
    }
    static void discard(Track t){
        if(t.local()||!Store.trackKey(t.id))return;
        String account=Net.uid();
        worker.execute(()->new DownloadFile(file(t,account)).discard());
    }
    private final Handler h=new Handler(Looper.getMainLooper());
    private final Runnable resume=this::pump;
    private final ConnectivityManager.NetworkCallback network=new ConnectivityManager.NetworkCallback(){
        public void onAvailable(Network n){Journal.event("network_available",1);h.post(resume);}
        public void onLost(Network n){Journal.event("network_lost",1);h.post(resume);}
        public void onCapabilitiesChanged(Network n,NetworkCapabilities c){h.post(resume);}
    };
    public IBinder onBind(Intent intent){return null;}
    static File folder(String account){return new File(app.getFilesDir(),"audio-"+account);}
    static File folder(){return folder(Net.uid());}
    static File file(Track t){return file(t,Net.uid());}
    static File file(Track t,String account){
        if(!Store.trackKey(t.id))throw new IllegalArgumentException();
        return new File(folder(account),t.id+".data");
    }
    static void erase(Track track,String user){
        if(track.local()||!Store.trackKey(track.id)||user.isEmpty()||!user.equals(Net.uid()))return;
        int session=Net.epoch;
        String key=session+"."+user+"."+track.id;
        if(!erasing.add(key))return;
        worker.execute(()->{
            boolean deleted=false;
            try{
                if(session==Net.epoch&&user.equals(Net.uid())){
                    File saved=file(track,user);
                    deleted=(saved.delete()||!saved.exists())&&MusicFiles.erase(user,track.id);
                    if(deleted){
                        DownloadStore.forget(user,track.id);
                        prefs.edit().remove("fmt."+user+"."+track.id).apply();
                    }
                }
            }catch(RuntimeException failure){Journal.event("clear_download_error",1);}
            boolean removed=deleted;
            Net.ui.post(()->{
                erasing.remove(key);
                if(session!=Net.epoch||!user.equals(Net.uid()))return;
                if(removed)Offline.removed(user,track.id);else Offline.refresh();
                if(listener!=null)android.widget.Toast.makeText(app,
                    removed?"Загрузка удалена":"Не удалось удалить загрузку",android.widget.Toast.LENGTH_SHORT).show();
            });
        });
    }
    static String source(Track t){
        if(t.local()||!Net.signed())return null;
        String user=Net.uid();
        File privateFile=file(t,user);
        if(privateFile.length()>0)return android.net.Uri.fromFile(privateFile).toString();
        MusicFiles.Entry song=MusicFiles.find(user,t.id);
        return song==null?null:song.uri().toString();
    }
    static boolean saved(Track t){return source(t)!=null;}
    // Main looper only. The worker may already have unlinked the file
    // while the offline index still advertises it to a repeat command.
    static boolean removing(String user,Track t){
        return user.equals(clearing)||erasing.contains(Net.epoch+"."+user+"."+t.id);
    }
    // A committed file survives a pause or queue cancellation. Only consume
    // the original queue entry. A pending erase reconciles the index itself.
    private static boolean completed(Track t,String label,long bytes){
        boolean keep=!removing(owner,t);
        if(pending.get(t.id)==t){
            pending.remove(t.id);
            DownloadStore.finish(owner,t,keep?label:"existing");
            if(self==null&&pending.isEmpty()){
                pauseState(false);dismissPause();put("held."+owner,"0");
                status=failed.isEmpty()?"Загрузка завершена":"Не загружено · "+errors();
            }
        }
        if(keep)Offline.completed(owner,t.id,bytes);
        return keep;
    }
    static void initQueue(){
        String user=Net.uid();if(owner.equals(user))return;
        if(!owner.isEmpty())dismissPause();
        int expected=++ticket;
        pending=new LinkedHashMap<>();failed=new LinkedHashMap<>();waiting.clear();
        owner=user;total=0;notBefore=0;status="";persistenceError=false;loading=!user.isEmpty();
        if(!loading)return;
        Future<DownloadStore.State> saved=DownloadStore.read(user);
        Net.io.execute(()->{
            DownloadStore.State data=null;
            try{data=saved.get();}catch(Exception error){Journal.event("queue_read_error",1);}
            DownloadStore.State loaded=data;
            Net.ui.post(()->{
                if(expected!=ticket||!user.equals(Net.uid()))return;
                loading=false;
                if(loaded==null)persistenceError=true;
                else{pending=loaded.pending;failed=loaded.errors;total=loaded.total;}
                if(!pending.isEmpty()&&paused())status="На паузе";
                ArrayList<Runnable> todo=new ArrayList<>(waiting);waiting.clear();
                for(Runnable r:todo)if(expected==ticket)r.run();
                updateTransfers();
            });
        });
    }
    private static boolean defer(Runnable action){
        initQueue();if(!loading)return false;
        waiting.add(action);return true;
    }
    static int left(){initQueue();return pending.size();}
    static int errors(){initQueue();return failed.size();}
    static boolean pending(Track t){initQueue();return pending.containsKey(t.id);}
    private static Track first(){return pending.values().iterator().next();}
    static List<Track> queueSnapshot(boolean failures){
        initQueue();return new ArrayList<>((failures?failed:pending).values());
    }
    static boolean liveRow(Track row,boolean error){
        initQueue();
        return !loading&&owner.equals(Net.uid())&&(error?failed:pending).get(row.id)==row;
    }
    // Never abort a transfer in progress just to change the next item.
    static boolean prioritize(Track row){
        if(!liveRow(row,false)||pending.isEmpty())return false;
        Track head=first();
        if(row==head)return true;
        boolean keep=self!=null&&self.running;
        LinkedHashMap<String,Track> next=new LinkedHashMap<>(pending.size()+2);
        if(keep)next.put(head.id,head);
        next.put(row.id,row);next.putAll(pending);pending=next;
        DownloadStore.promote(owner,row.id,keep?head.id:"");
        Journal.event("download_priority",keep?1:0);
        updateTransfers();
        if(self!=null&&!keep)self.pump();
        return true;
    }
    static boolean remove(Track track,boolean failure){
        initQueue();
        Map<String,Track> from=failure?failed:pending;
        boolean active=!failure&&self!=null&&!pending.isEmpty()&&track.id.equals(first().id);
        if(from.remove(track.id)==null)return false;
        discard(track);
        if(pending.isEmpty()){pauseState(false);dismissPause();}
        if(active){self.generation++;self.cancelIO();self.running=false;self.attempts=0;}
        total=Math.max(pending.size()+failed.size(),total-1);
        DownloadStore.cancel(owner,track.id,total);
        if(self!=null)self.pump();
        updateTransfers();return true;
    }
    static boolean cacheMatches(String quality,AudioHeader header,String label){
        String rate="0";
        if(label!=null&&label.startsWith("MP3")){
            java.util.regex.Matcher m=java.util.regex.Pattern.compile("(?:^|\\s)([0-9]{1,4}) кбит/с").matcher(label);
            if(m.find())rate=m.group(1);
        }
        if("lossless".equals(quality)&&!"FLAC".equals(header.codec)&&!on("offline"))return false;
        return Net.accepts(quality,header.codec,rate);
    }
    static String preferredQuality(){
        return get("downloadQuality").isEmpty()?get("quality"):get("downloadQuality");
    }
    static void enqueue(List<Track> items){enqueue(items,preferredQuality());}
    static void enqueue(List<Track> items,String mode){enqueue(items,mode,"track");}
    static void enqueue(List<Track> items,String mode,String destination){
        if(!Net.signed())return;
        initQueue();
        if(loading){List<Track> snapshot=new ArrayList<>(items);waiting.add(()->enqueue(snapshot,mode,destination));return;}
        if(pending.isEmpty()){total=failed.size();pauseState(false);}
        if(pending.isEmpty()&&failed.isEmpty())status="";
        ArrayList<Track> added=new ArrayList<>(),records=new ArrayList<>();
        for(Track t:items){
            if(t.local()||!Store.trackKey(t.id)||pending.containsKey(t.id)||Offline.saved(t))continue;
            // Re-enqueuing the same snapshot must not revive its old callbacks.
            Track entry;
            if(t.format.startsWith("save:"))entry=t.atRank(t.queueRank);
            else{
                entry=new Track(t.id,t.title,t.artist,t.source,t.cover,"save:"+mode,t.ms,t.albumId,t.artistId,t.type,PublicAudio.shared()?"public:"+destination:destination,-1,t.explicit?1:0,t.style);
                added.add(t);
            }
            pending.put(entry.id,entry);records.add(entry);
            if(failed.remove(t.id)==null)total++;
        }
        // A newly discovered track can also change the library itself.
        if(!added.isEmpty()&&Core.mergeCloud(added))update();
        else if(!records.isEmpty())updateTransfers();
        Journal.operation("download_enqueue",mode,records.size(),new TraceLine()
            .n("requested",items.size()).n("left",pending.size()).n("errors",failed.size()).n("total",total));
        DownloadStore.append(owner,records,total);
        if(paused()){status="На паузе";updateTransfers();return;}
        if(pending.isEmpty()||on("offline")){
            if(!pending.isEmpty())put("held."+owner,"1");
            updateTransfers();return;
        }
        if(self==null)order("resume");else self.pump();
    }
    static void retry(){if(!defer(Transfers::retry))enqueue(new ArrayList<>(failed.values()));}
    static void order(String command){
        try{app.startForegroundService(new Intent(app,Transfers.class).setAction(command).putExtra("account",Net.uid()));}
        catch(IllegalStateException error){status="Нажми «Продолжить» в приложении";updateTransfers();}
    }
    public void onCreate(){
        super.onCreate();boot(this);initQueue();self=this;
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("offline","Загрузки",NotificationManager.IMPORTANCE_LOW));
        getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(network);
    }
    PendingIntent operation(String cmd,int code){
        return PendingIntent.getForegroundService(this,code,new Intent(this,Transfers.class).setAction(cmd).putExtra("account",owner),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
    }
    private void pausedNotice(){
        if(pending.isEmpty()||!Net.signed()||!owner.equals(Net.uid()))return;
        NotificationManager manager=getSystemService(NotificationManager.class);
        if(!manager.areNotificationsEnabled())return;
        try{
            Notification notice=new Notification.Builder(this,"offline").setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(call("saveStatus","total",total,"left",pending.size(),"errors",failed.size()))
                .setContentText(status).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(PendingIntent.getActivity(this,17,new Intent(this,Main.class).setAction("transfers"),PendingIntent.FLAG_IMMUTABLE))
                .addAction(android.R.drawable.ic_media_play,"Продолжить",operation("resume",20))
                .addAction(android.R.drawable.ic_delete,"Отменить",operation("stop",19)).build();
            manager.notify(30,notice);
        }catch(SecurityException denied){Journal.event("download_notice_blocked",1);}
    }
    private void report(String s){
        status=s;
        Notification n=new Notification.Builder(this,"offline").setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(call("saveStatus","total",total,"left",pending.size(),"errors",failed.size())).setContentText(s).setOngoing(true)
            .setProgress(total,total-pending.size(),false).setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(this,17,new Intent(this,Main.class).setAction("transfers"),PendingIntent.FLAG_IMMUTABLE))
            .addAction(android.R.drawable.ic_media_pause,"Пауза",operation("pause",18))
            .addAction(android.R.drawable.ic_delete,"Отменить",operation("stop",19)).build();
        startForeground(29,n);updateTransfers();
    }
    public int onStartCommand(Intent i,int flags,int id){
        report("Подготовка");
        String action=i==null?"pause":i.getAction();
        String requested=i==null?"":i.getStringExtra("account");
        if(requested==null||!requested.equals(Net.uid())){
            if(!started)finish("");
            return START_NOT_STICKY;
        }
        if(!defer(()->command(action)))command(action);
        return START_NOT_STICKY;
    }
    private void command(String action){
        if(self!=this)return;
        Journal.operation("download_command",action,pending.size(),new TraceLine().n("total",total).n("errors",failed.size()));
        started=true;dismissPause();
        pauseState("pause".equals(action)&&!pending.isEmpty());
        put("held."+owner,"0");
        if("stop".equals(action)){
            for(Track t:pending.values())discard(t);for(Track t:failed.values())discard(t);
            pending.clear();failed.clear();total=0;DownloadStore.cancel(owner,"",0);finish("");
        }
        else if("pause".equals(action)){finish("На паузе");pausedNotice();}
        else pump();
    }
    void pump(){pump(null,null,-1,0);}
    // The download worker reads the filesystem. Revalidate the queue head, account
    // and transport on the main thread after the read, including on Wi-Fi loss.
    private void pump(Track checked,File checkedFile,long available,long present){
        if(self==this&&!clearing.isEmpty()&&clearing.equals(owner)){report("Очистка скачанных треков…");return;}
        if(self!=this||loading||!started)return;
        boolean verified=checked!=null&&!pending.isEmpty()&&checked==first();
        int transport=Net.transport();
        String cmd=call("transfer","offline",get("offline"),"left",pending.size(),"signed",Net.signed()&&owner.equals(Net.uid())?1:0,
            "connected",transport>0?1:0,
            "wifi",transport==2?1:0,
            "wifiOnly",get("wifi"),"free",verified?Long.toString(available):"pending");
        if(running){
            if(cmd.equals("download")||cmd.equals("inspect"))return;
            generation++;running=false;cancelIO();
        }
        if(cmd.equals("inspect")){
            if(inspecting||pending.isEmpty())return;
            inspecting=true;
            String user=owner;
            int stamp=Net.epoch;
            Track head=first();
            worker.execute(()->{
                File f=file(head,user);
                long count=f.length(),space=app.getFilesDir().getUsableSpace();
                MusicFiles.Entry song=MusicFiles.find(user,head.id);
                if(song!=null)count=song.bytes;
                else if(count>0&&stamp==Net.epoch)PublicAudio.publish(head,f,user);
                long length=count;
                h.post(()->{
                    if(self!=this)return;
                    inspecting=false;
                    if(stamp==Net.epoch&&user.equals(owner))pump(head,f,space,length);
                    else pump();
                });
            });
            return;
        }
        Journal.operation("download_policy",cmd,pending.size(),new TraceLine()
            .n("wifi_only",on("wifi")?1:0).n("network",transport).n("offline",on("offline")?1:0));
        switch(cmd){
            case "pause":put("held."+owner,"1");finish("На паузе · включён офлайн-режим");return;
            case "complete": finish(failed.isEmpty()?"Загрузка завершена":"Не загружено · "+errors());return;
            case "wait":report("Ждём сеть");return;
            case "wifi":report("Ждём Wi-Fi");return;
            case "storage":finish("Недостаточно места");return;
            case "download":if(!verified){pump();return;}break;
            default:finish("Остановлено");return;
        }
        long wait=notBefore-SystemClock.elapsedRealtime();
        if(wait>60000){finish("На паузе · сервис попросил подождать");return;}
        if(wait>0){
            h.removeCallbacks(resume);h.postDelayed(resume,wait);
            report("Ожидаем повторного запроса");return;
        }
        notBefore=0;
        Track t=first();
        if(present>0){
            completed(t,"existing",present);
            attempts=0;failureStreak=0;h.post(resume);return;
        }
        report(t.title);
        int gen=++generation,e=Net.epoch,attempt=attempts;
        String user=owner;
        final File target=checkedFile;
        java.lang.ref.WeakReference<StreamCache> playing=Playback.streaming(t.id);
        long began=Journal.now();
        Journal.event("download_start",attempt+1,new TraceLine().n("left",pending.size()).n("total",total));
        running=true;
        worker.execute(()->Net.run(e,()->{
            DownloadFile transfer=new DownloadFile(target);
            String label="",policy="",reason="";long delay=0;
            try{
                if(!target.getParentFile().isDirectory()&&!target.getParentFile().mkdirs())throw new IOException();
                if(e!=Net.epoch||gen!=generation)throw new InterruptedIOException();
                String quality=t.format.startsWith("save:")?t.format.substring(5):get("quality");
                File hit=StreamCache.file(t,quality);
                if(on("musicCache")&&CacheFiles.fresh(hit,System.currentTimeMillis())){
                    String recorded=StreamCache.label(hit);
                    try{
                        AudioHeader fmt=AudioHeader.inspect(hit);
                        if(cacheMatches(quality,fmt,recorded)&&e==Net.epoch&&gen==generation&&hit.renameTo(target)){
                            label=fmt.describe(recorded);StreamCache.forget(hit);transfer.discard();
                            Journal.event("save_cache_hit",1);Offline.streamChanged();
                        }
                    }catch(IOException ignored){}
                }
                if(label.isEmpty()){
                    // The URL lookup and response headers can block before
                    // DownloadFile owns the body. Pause cancels either phase.
                    MediaRequest request=new MediaRequest();
                    opening=request;
                    try{
                        if(e!=Net.epoch||gen!=generation)throw new InterruptedIOException();
                        Net.Stream src=request.open(()->Net.source(t,quality,true));
                        if(e!=Net.epoch||gen!=generation)throw new InterruptedIOException();
                        AudioHeader header=transfer.transfer(quality+":"+src.label,from->{
                            try{return request.open(()->Net.range(src.url,from));}
                            catch(Net.Status rejected){
                                if(from>0&&rejected.code==416)throw new DownloadFile.RangeUnavailable();
                                throw rejected;
                            }
                        },cn->active=cn,()->e==Net.epoch&&gen==generation,
                            actual->Net.accepts(quality,actual.codec,src.rate));
                        label=header.describe(src.label);
                        StreamCache current=playing==null?null:playing.get();
                        if(current!=null&&e==Net.epoch&&gen==generation&&
                                current.useDownload(user,t,quality,src,transfer.completed(),target))
                            Journal.event("stream_using_download",1,new TraceLine().n("flow",current.flow));
                    }finally{opening=null;}
                }
             }catch(Exception error){
                if(e!=Net.epoch||gen!=generation){
                    // Pause, removal or a policy change cancelled this work.
                    if(e==Net.epoch)Journal.event("download_interrupted",Journal.elapsed(began),new TraceLine().n("attempt",attempt+1));
                    return;
                }
                Net.Status reply=error instanceof Net.Status?(Net.Status)error:null;
                int code=reply==null?0:reply.code;
                boolean transientIO=error instanceof EOFException||error instanceof java.net.SocketTimeoutException
                    ||error instanceof java.net.SocketException||error instanceof java.net.UnknownHostException;
                String kind=reply!=null?reply.disposition:transientIO?"retry":"single";
                delay=reply==null?0:reply.retryMs;
                policy=call("downloadRecovery","kind",kind,"attempt",attempt,"code",code,"ms",delay);
                reason=Net.explain(error);
                Journal.error("download_error","transfer",error,began);
            }
            String result=label,recovery=policy,hint=reason;long bytes=target.length(),requested=delay;
            if(!result.isEmpty()&&e==Net.epoch&&gen==generation)PublicAudio.publish(t,target,user);
            // finish() drops all service callbacks. Post disk results on the
            // same handler as erase/clear, in the single worker's FIFO order.
            Net.ui.post(()->{
                if(e!=Net.epoch||!user.equals(owner)||!user.equals(Net.uid()))return;
                boolean live=self==this&&gen==generation;
                if(live)running=false;
                if(result.isEmpty()){
                    if(!live)return;
                    if(requested>0)notBefore=SystemClock.elapsedRealtime()+requested;
                    if(recovery.equals("pause")){finish("На паузе · "+hint);return;}
                    if(Net.transport()==0){pump();return;}
                    if(recovery.startsWith("wait\t")){
                        long ms=Long.parseLong(recovery.substring(5));attempts++;
                        Journal.event("download_retry",attempts,new TraceLine().n("delay_ms",ms));
                        notBefore=SystemClock.elapsedRealtime()+ms;
                        report("Повторяем попытку · "+attempts+" из 2");
                        h.removeCallbacks(resume);h.postDelayed(resume,ms);return;
                    }
                    pending.remove(t.id);failed.put(t.id,t);
                    DownloadStore.finish(owner,t,result);
                    updateTransfers();
                }else{
                    boolean keep=completed(t,result,bytes);
                    if(!live){
                        if(self==this&&pending.isEmpty())pump();
                        return;
                    }
                    Journal.event("download_bytes",bytes,Journal.span(began).n("attempt",attempt+1)
                        .n("left",pending.size()).n("errors",failed.size()).n("total",total));
                    if(keep&&PublicAudio.legacyCopies())PublicAudio.automatic(t,target,owner);
                }
                attempts=0;
                String[] advance=call("saveAdvance","success",result.isEmpty()?0:1,"streak",failureStreak,"left",pending.size()).split("\t");
                failureStreak=Integer.parseInt(advance[0]);
                if("pause".equals(advance[1])){
                    pauseState(true);finish("После пяти ошибок загрузка приостановлена");pausedNotice();return;
                }
                pump();
            });
        }));
    }
    void finish(String s){
        Journal.event("download_finish",pending.size(),new TraceLine().n("total",total).n("errors",failed.size()));
        generation++;cancelIO();running=false;self=null;status=s;h.removeCallbacksAndMessages(null);stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();updateTransfers();
    }
    public void onTimeout(int start,int type){finish("На паузе");}
    public void onDestroy(){
        generation++;if(self==this){cancelIO();self=null;}
        getSystemService(ConnectivityManager.class).unregisterNetworkCallback(network);h.removeCallbacksAndMessages(null);super.onDestroy();
    }
}
