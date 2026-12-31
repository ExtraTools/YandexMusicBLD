package app.local.yandexmusicbld;

import android.os.Handler;
import java.util.ArrayDeque;

final class Journal {
    static Handler clock;
    static boolean on;
    static int sourceCost;
    static final ArrayDeque<String> rows=new ArrayDeque<>();
    static boolean enabled(){return on;}
    static long now(){return clock.now;}
    static long elapsed(long at){return Math.max(0,now()-at);}
    static void event(String tag,long value,TraceLine info){operation(tag,"",value,info);}
    static void operation(String tag,String kind,long value,TraceLine info){
        if(!on)return;
        String row=tag+(kind.isEmpty()?"":" "+kind)+" "+value+info.fields();
        if(!TraceLine.ROW.matcher(row).matches())throw new AssertionError("Invalid trace: "+row);
        rows.add(row);
        if(tag.equals("play_source"))clock.now+=sourceCost;
    }
}

final class Core {
    static Object listener;
}

final class Deck {
    final int flow=PlayTiming.flow();
    boolean ready=true,local,reusedPrefix;
    int pos,readMs,reads;
    int position(){reads++;Journal.clock.now+=readMs;return pos;}
}

final class Playback {
    static boolean active,buffering;
    static boolean playing(){return active;}
    static boolean waiting(){return buffering;}
}

public final class PlayTimingTest {
    private final Handler h=new Handler();
    private final PlayTiming timing=new PlayTiming(h,new java.util.concurrent.atomic.AtomicInteger());
    private final Deck deck=new Deck();

    private PlayTimingTest(){
        Journal.clock=h;
        Journal.on=Playback.active=true;
        Journal.sourceCost=0;
        Playback.buffering=false;
    }
    private static void check(boolean ok,String message){
        if(!ok)throw new AssertionError(message);
    }
    // Consume every event in order. Additional numeric fields may be added freely.
    private static void expect(String head,String... fields){
        String row=Journal.rows.poll();
        check(row!=null&&(row+" ").startsWith(head+" "),"Expected "+head+", got "+row);
        for(String field:fields)check((row+" ").contains(" "+field+" "),"Missing "+field+" in "+row);
    }
    private static void expectOnTime(String head,String... fields){
        String row=Journal.rows.peek();
        expect(head,fields);
        check(!row.contains("poll_late_ms=")&&!row.contains("probe_gap_ms="),"Unexpected poll delay in "+row);
    }
    private static void quiet(){check(Journal.rows.isEmpty(),"Unexpected events "+Journal.rows);}
    private void idle(){
        quiet();
        check(!timing.pending()&&h.queued()==0,"Leaked measurement or callback");
    }
    private void start(){
        timing.request("next",h.now);
        timing.started(deck,0);
        expect("play_request next 1","dispatch_ms=0");
        expect("play_source next 0","flow="+deck.flow,"warm=1");
        expect("play_start_ms next 0","attempt=1","position=0");
    }
    private void move(){
        start();
        deck.pos=32;
        h.tick(32);
        expect("play_move_ms next 32","position=32");
        check(!timing.pending()&&h.queued()==1,"Expected only the playback monitor");
    }

    private void delayedRead(){
        deck.ready=false;
        deck.reusedPrefix=true;
        timing.request("select",h.now-13);
        h.tick(27);
        timing.attach(deck);
        h.tick(50);
        deck.ready=true;
        timing.started(deck,0);
        expect("play_request select 1","dispatch_ms=13");
        expect("play_source select 40","warm=0","prefix=1","local=0");
        expect("play_start_ms select 90","warm=0","dispatch_ms=13");
        deck.pos=32;
        deck.readMs=2000;
        h.tick(32);
        expectOnTime("play_move_ms select 2122","start_ms=90","after_start_ms=2032","dispatch_ms=13",
            "position_read_ms=2000","position=32","attempt=1","flow="+deck.flow);
        expectOnTime("play_slow select 2122","position_read_ms=2000");
        timing.stop();
        idle();
    }
    private void lateProbe(){
        start();
        deck.pos=800;
        deck.readMs=41;
        h.now+=800; // The service looper is busy while the decoder plays.
        h.tick(0);
        expect("play_move_ms next 841","after_start_ms=841","poll_late_ms=768","probe_gap_ms=800","position_read_ms=41");
        expect("play_slow next 841","poll_late_ms=768","probe_gap_ms=800");
        check(deck.reads==1&&h.queued()==1,"A late poll must not trigger extra position reads");
        timing.stop();
        idle();

        deck.pos=deck.readMs=0;
        timing.request("select",h.now);
        timing.started(deck,0);
        expect("play_request select 2");
        expect("play_source select 0");
        expect("play_start_ms select 0");
        h.tick(256); // The next check now has a 96 ms interval.
        h.now+=147;
        deck.pos=20;
        h.tick(0);
        expect("play_move_ms select 403","poll_late_ms=51","probe_gap_ms=147","position_read_ms=0");
        timing.stop();
        idle();
    }
    private void superseded(){
        start();
        h.tick(10);
        timing.request("prev",h.now);
        Deck next=new Deck();
        next.local=true;
        h.tick(3499); // Past the old watchdog, just before the new one.
        expect("play_interrupted next 10","attempt=1","flow="+deck.flow);
        expect("play_request prev 2");
        quiet();
        check(deck.reads==0,"Polled a superseded decoder");
        timing.started(next,0);
        next.pos=32;
        h.tick(32);
        expect("play_source prev 3499","attempt=2","flow="+next.flow,"local=1");
        expect("play_start_ms prev 3499");
        expect("play_stalled prev 3500","start=1","ready=1");
        expect("play_move_ms prev 3531","attempt=2","flow="+next.flow);
        expect("play_slow prev 3531");
        check(h.queued()==1,"Stale watchdog");
        timing.stop();
        idle();
    }
    private void watchdog(){
        deck.ready=false;
        timing.request("auto",h.now);
        timing.attach(deck);
        h.tick(60000);
        expect("play_request auto 1");
        expect("play_source auto 0");
        for(int ms:new int[]{3500,11000,31000})
            expect("play_stalled auto "+ms,"start=0","ready=0");
        check(timing.pending()&&h.queued()==0,"Watchdog should be bounded");
        timing.stop();
        expect("play_interrupted auto 60000");
        idle();
    }
    private void cancellation(){
        start();
        h.tick(12);
        timing.stop();
        timing.stop();
        expect("play_interrupted next 12");
        idle();

        timing.request("resume",h.now);
        Playback.active=false; // Playback abandoned before preparation.
        h.tick(3500);
        expect("play_request resume 2");
        expect("play_interrupted resume 3500");
        idle();

        Playback.active=true;
        timing.request("select",h.now);
        expect("play_request select 3");
        Journal.on=false;
        h.tick(3500);
        idle();
        timing.request("resume",h.now);
        idle();
        Journal.on=true;
        timing.started(deck,0);
        idle();
    }
    private void disableDuringStart(){
        start();
        Journal.on=false;
        h.tick(32);
        check(deck.reads==0,"Polled after diagnostics were disabled");
        idle();

        Journal.on=true;
        timing.request("resume",h.now);
        expect("play_request resume 2");
        Journal.on=false;
        timing.started(deck,0);
        idle();
    }
    private void resumedDecoder(){
        // A paused decoder is already owned by the service. Timing first
        // learns of that decoder on return from MediaPlayer.start().
        timing.request("resume",h.now-4);
        h.tick(20);
        Journal.sourceCost=150;
        timing.started(deck,34000);
        expect("play_request resume 1","dispatch_ms=4");
        expect("play_source resume 24","at_start=1","flow="+deck.flow);
        expect("play_start_ms resume 24","position=34000","dispatch_ms=4");
        deck.pos=34150;
        h.tick(0);
        expect("play_move_ms resume 174","start_ms=24","after_start_ms=150","poll_late_ms=118","probe_gap_ms=150");
        check(deck.reads==1,"An overdue probe should run once");
        timing.stop();
        idle();
    }
    private void resumeDuringLookup(){
        deck.ready=false;
        timing.request("resume",h.now);
        timing.attach(deck);
        expect("play_request resume 1");
        expect("play_source resume 0","warm=0","flow="+deck.flow);
        h.tick(600);
        timing.attach(deck); // Repeated Play while the same lookup is pending.
        deck.ready=true;
        timing.started(deck,0);
        deck.pos=32;
        h.tick(32);
        expect("play_start_ms resume 600","warm=0","flow="+deck.flow);
        expect("play_move_ms resume 632","warm=0","attempt=1");
        quiet(); // 632 ms is slow only for an already prepared decoder.
        timing.stop();
        deck.ready=false;
        timing.request("gain",h.now);
        timing.attach(deck);
        h.tick(3500);
        expect("play_request gain 2");
        expect("play_source gain 0","warm=0");
        expect("play_stalled gain 3500","attempt=2","flow="+deck.flow,"ready=0","warm=0");
        timing.stop();
        expect("play_interrupted gain 3500","attempt=2","flow="+deck.flow);
        idle();
    }
    private void resumeAndSeek(){
        timing.request("resume",h.now-372);
        timing.started(deck,34000);
        expect("play_request resume 1");
        expect("play_source resume 372","warm=1");
        expect("play_start_ms resume 372","position=34000");
        Playback.buffering=true;
        deck.pos=38000;
        h.tick(64);
        check(deck.reads==0,"Read position while buffering");
        timing.seeked(deck);
        Playback.buffering=false;
        deck.pos++;
        h.tick(32);
        quiet(); // Neither a seek nor a 1 ms clock fluctuation counts as motion.
        deck.pos++;
        h.tick(32);
        expect("play_move_ms resume 500","position=38002","after_start_ms=128");
        expect("play_slow resume 500","warm=1");
        h.tick(2500);
        expect("clock_stalled 2500");
        deck.pos=4000;
        timing.seeked(deck);
        deck.pos+=2500;
        h.tick(2500);
        timing.stop();
        idle();
    }
    private void stalls(){
        move();
        Playback.buffering=true;
        h.tick(5000);
        check(deck.reads==1,"Polled during explicit buffering");
        Playback.buffering=false;
        deck.pos+=2500;
        h.tick(2500);
        quiet();
        deck.readMs=40;
        h.tick(2500);
        expect("clock_stalled 2540","position_read_ms=40","ui=0");
        Core.listener=new Object();
        Playback.buffering=true;
        h.tick(2500);
        quiet(); // Buffering alone is no evidence that the media clock resumed.
        Playback.buffering=false;
        deck.pos+=100;
        h.tick(2500);
        expect("clock_resumed 7580","position_read_ms=40","position=2632","ui=1");
        Core.listener=null;
        deck.readMs=0;
        h.tick(5000);
        expect("clock_stalled 2500","ui=0");
        timing.stop();
        expect("stall_interrupted 5000");
        idle();
    }
    private void retry(){
        start();
        h.tick(10);
        Deck other=new Deck();
        check(other.flow!=deck.flow,"Decoder identifier reused");
        other.ready=false;
        timing.retry(other);
        h.tick(3490);
        expect("play_source next 10","attempt=1","flow="+other.flow);
        expect("play_stalled next 3500","start=0","ready=0","flow="+other.flow);
        other.ready=true;
        timing.started(other,0);
        other.pos=32;
        h.tick(32);
        expect("play_start_ms next 3500");
        expectOnTime("play_move_ms next 3532","attempt=1","flow="+other.flow,"start_ms=3500");
        expect("play_slow next 3532");
        // A failure after motion starts a separate measurement.
        timing.retry(deck);
        expect("play_request retry 2");
        expect("play_source retry 0","attempt=2","flow="+deck.flow);
        timing.stop();
        expect("play_interrupted retry 0");
        idle();
    }

    private void recreate(){
        for(int i=1;i<=2;i++){
            PlayTiming service=new PlayTiming(h);
            service.request("auto",h.now,h.now);
            expect("play_request auto "+i,"dispatch_ms=0");
            service.stop();
            expect("play_interrupted auto 0","attempt="+i);
        }
        idle();
    }
    public static void main(String[] args){
        new PlayTimingTest().recreate();
        new PlayTimingTest().delayedRead();
        new PlayTimingTest().lateProbe();
        new PlayTimingTest().superseded();
        new PlayTimingTest().watchdog();
        new PlayTimingTest().cancellation();
        new PlayTimingTest().disableDuringStart();
        new PlayTimingTest().resumedDecoder();
        new PlayTimingTest().resumeDuringLookup();
        new PlayTimingTest().resumeAndSeek();
        new PlayTimingTest().stalls();
        new PlayTimingTest().retry();
        System.out.println("PASS PlayTiming: dispatch, late polls, position IPC, switches, watchdog, resume, seek, stalls, retry");
    }
}
