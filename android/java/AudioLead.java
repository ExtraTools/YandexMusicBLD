package app.local.yandexmusicbld;

import android.os.SystemClock;
import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import static app.local.yandexmusicbld.Core.*;

/**
 * One speculative prefix for the next queue item. There is no MediaPlayer,
 * independently running download or idle socket between this read and a
 * handoff. The decoder claims the same URL and verified ranges on demand.
 */
final class AudioLead {
    private final MediaRequest request=new MediaRequest();
    private final AtomicReference<StreamCache> staged=new AtomicReference<>();
    private final FutureTask<Net.Stream> task;
    private final long created=SystemClock.elapsedRealtime();
    private volatile boolean demanded;
    private volatile boolean cancelled;
    private boolean tried;
    // A queued lookup or a reconnect may outlive the Wi-Fi network that
    // scheduled it. Never enlarge a request that started on mobile data.
    static int allowedBudget(int planned){
        int network=Net.transport();
        if(network==2)return planned;
        return network==1&&!on("wifi")?RangeFile.BLOCK:0;
    }
    AudioLead(Track track,String quality,int epoch,int budget,int flow){
        task=new FutureTask<>(()->{
            Net.guard();
            if(on("offline")||!Net.signed()||Transfers.saved(track)||StreamCache.find(track)!=null)return null;
            if(!demanded&&on("wifi")&&Net.transport()!=2)return null;
            long begin=Journal.now();
            Net.Stream stream=Net.source(track,quality);
            long lookup=Journal.elapsed(begin);
            Net.guard();
            if(demanded||cancelled||on("offline")||Transfers.saved(track))return stream;
            int limit=allowedBudget(budget);
            if(limit==0)return stream;
            Journal.event("prefix_requested",limit,new TraceLine().n("flow",flow));
            try{
                StreamCache data=StreamCache.preview(track,stream,quality,limit);
                tried=true;
                if(data!=null){
                    data.flow=flow;
                    staged.set(data);
                    if(cancelled)throw new InterruptedIOException();
                    int bytes=data.warm(()->demanded||cancelled);
                    if(!cancelled)Journal.event("next_prefix",bytes,Journal.span(begin).n("limit",limit).n("lookup_ms",lookup).n("flow",flow));
                }else if(!cancelled){
                    Journal.event("prefix_miss",0,Journal.span(begin).n("limit",limit).n("lookup_ms",lookup).n("flow",flow));
                }
            }catch(IOException failure){
                discard();
                if(failure instanceof Net.Status){
                    if(((Net.Status)failure).code!=416)throw failure;
                    // Some CDNs reject only the resumed range. Let the
                    // platform use the resolved URL once, without retrying it.
                    tried=true;
                    if(!cancelled)Journal.event("prefix_miss",416,Journal.span(begin).n("flow",flow));
                    return stream;
                }
                // Keep the file lookup when opening or reading a speculative
                // range failed. Retry on demand without resolving a second URL.
                tried=false;
                if(!cancelled)Journal.event("prefix_miss",1,Journal.span(begin).n("flow",flow).error(failure));
            }
            return stream;
        });
        Net.station(epoch,request,task);
    }
    void demand(){demanded=true;}
    Net.Stream take()throws Exception{
        demand();
        // URLs are signed by the music service. Refresh a stale suggestion
        // after a long pause instead of handing an old link to the decoder.
        if(SystemClock.elapsedRealtime()-created>=300000){cancel();return null;}
        task.run();
        try{return task.get(30,TimeUnit.SECONDS);}
        catch(TimeoutException timeout){cancel();throw new java.net.SocketTimeoutException();}
        catch(ExecutionException error){
            discard();
            if(error.getCause() instanceof Net.Status)throw (Net.Status)error.getCause();
            Net.guard();return null;
        }
    }
    boolean hasPrefix(){return task.isDone()&&!cancelled&&staged.get()!=null;}
    boolean triedRange(){return tried;}
    StreamCache transfer(){return staged.getAndSet(null);}
    private void discard(){
        StreamCache data=transfer();
        if(data!=null)data.close();
    }
    void cancel(){
        cancelled=true;
        task.cancel(false);
        request.cancel();
        discard();
    }
}
