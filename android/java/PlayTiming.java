package app.local.yandexmusicbld;

import android.os.Handler;
import java.util.concurrent.atomic.AtomicInteger;

/** One measurement per user command or automatic handoff, on the service
 * looper. A flow identifies one decoder, never a track or an account.
 * MEDIA_PREPARED, start() and movement of the media clock are distinct. */
final class PlayTiming implements Runnable {
    private static final AtomicInteger flows=new AtomicInteger();
    static int flow(){return flows.incrementAndGet();}
    private static final AtomicInteger processAttempts=new AtomicInteger();
    private final AtomicInteger attempts;
    private final Handler h;
    private long begin=-1,command,started,lastAt,stallAt;
    private long probeAt,pollDue;
    private int attempt,anchor,lastPosition;
    private Deck deck;
    private String kind;
    private boolean warm;
    private final Runnable watchdog=new Runnable(){
        public void run(){
            if(!pending())return;
            if(!Journal.enabled()||!Playback.playing()){stop();return;}
            long waiting=Journal.elapsed(begin);
            Journal.operation("play_stalled",kind,waiting,details().n("start",started>0?1:0)
                .n("ready",deck!=null&&deck.ready?1:0));
            if(waiting<30000)h.postDelayed(this,waiting<10000?7500:20000);
        }
    };
    PlayTiming(Handler handler){this(handler,processAttempts);}
    PlayTiming(Handler handler,AtomicInteger sequence){h=handler;attempts=sequence;}
    boolean pending(){return begin>=0;}
    void request(String cause,long issued){request(cause,issued,Journal.now());}
    void request(String cause,long issued,long received){
        stop();
        if(!Journal.enabled())return;
        kind=cause;attempt=attempts.incrementAndGet();
        command=received;
        begin=issued>0&&issued<=command?issued:command;
        Journal.operation("play_request",kind,attempt,new TraceLine().n("dispatch_ms",command-begin));
        h.postDelayed(watchdog,3500);
    }
    void stop(){
        h.removeCallbacks(this);h.removeCallbacks(watchdog);
        if(pending())Journal.operation("play_interrupted",kind,Journal.elapsed(begin),details());
        if(stallAt!=0)Journal.event("stall_interrupted",Journal.elapsed(stallAt),details());
        begin=-1;deck=null;stallAt=0;started=0;warm=false;
    }
    private TraceLine details(){
        // The service and Main share a looper. Sample the active UI at the
        // time of this event, independently of display power or lock state.
        return new TraceLine().n("attempt",attempt).n("flow",deck==null?0:deck.flow)
            .n("ui",Core.listener==null?0:1)
            .n("warm",warm?1:0).n("local",deck!=null&&deck.local?1:0)
            .n("prefix",deck!=null&&deck.reusedPrefix?1:0);
    }
    void retry(Deck d){
        if(!pending())request("retry",Journal.now());
        h.removeCallbacks(this);started=0;
        attach(d);
    }
    void attach(Deck d){
        if(pending()&&deck!=d)attach(d,Journal.now(),false);
    }
    private void attach(Deck d,long at,boolean atStart){
        deck=d;warm=d.ready;
        TraceLine info=details();
        if(atStart)info.n("at_start",1);
        Journal.operation("play_source",kind,at-begin,info);
    }
    void started(Deck d,int position){
        if(!pending())return;
        // On resume the service may already own the decoder. Capture the
        // return from start() and arm the first poll before writing either
        // event, so the journal cannot inflate the platform start time.
        long returned=Journal.now();
        if(!Journal.enabled()){stop();return;}
        started=returned;anchor=position;
        h.removeCallbacks(this);
        schedulePoll(started,32);
        if(deck!=d)attach(d,started,true);
        Journal.operation("play_start_ms",kind,started-begin,details().n("dispatch_ms",command-begin).n("position",anchor));
    }
    private void schedulePoll(long previous,long interval){
        probeAt=previous;
        pollDue=Journal.now()+interval;
        h.postDelayed(this,interval);
    }
    void seeked(Deck d){
        if(deck!=d)return;
        anchor=lastPosition=d.position();
        lastAt=Journal.now();stallAt=0;
    }
    @Override public void run(){
        if(deck==null||!deck.ready||!Playback.playing()||!Journal.enabled()){stop();return;}
        // Reading the platform clock can itself block on the media service.
        // Count that time as part of the observed latency, and expose its cost.
        boolean waiting=Playback.waiting();
        long read=Journal.now();
        int pos=waiting?lastPosition:deck.position();
        long now=Journal.now();
        if(pending()){
            if(!waiting){
                if(pos>anchor+1){
                    long delay=now-begin;
                    TraceLine info=details().n("start_ms",started-begin).n("after_start_ms",now-started)
                        .n("dispatch_ms",command-begin).n("position",pos).n("position_read_ms",now-read);
                    // A busy service looper or sleep can postpone the check
                    // even if the decoder has already started. Distinguish
                    // that gap from a blocking position read. Neither gives
                    // an exact audio start time, so preserve the upper bound.
                    if(read>pollDue)info.n("poll_late_ms",read-pollDue).n("probe_gap_ms",read-probeAt);
                    Journal.operation("play_move_ms",kind,delay,info);
                    if(delay>=1200||delay>=500&&warm)Journal.operation("play_slow",kind,delay,info);
                    h.removeCallbacks(watchdog);
                    begin=-1;lastAt=now;lastPosition=pos;
                }
            }
            if(pending()){
                long t=now-started;
                schedulePoll(now,t<240?32:t<1200?96:t<20000?360:2500);return;
            }
        }else if(!waiting){
            if(stallAt!=0){
                if(pos>lastPosition){
                    Journal.event("clock_resumed",now-stallAt,details().n("position",pos).n("position_read_ms",now-read));
                    stallAt=0;
                }
            }else if(pos>=lastPosition&&pos-lastPosition<100&&now-lastAt>=1900){
                stallAt=lastAt;
                Journal.event("clock_stalled",now-lastAt,details().n("position",pos).n("position_read_ms",now-read));
            }
            lastAt=now;lastPosition=pos;
        }else if(stallAt==0){
            // BUFFERING_START has its own measurement. Don't charge it twice.
            lastAt=now;
        }
        // No wake lock or per-frame polling. While playing, detect rare
        // pauses not accompanied by Android's BUFFERING_START callback.
        h.postDelayed(this,2500);
    }
}
