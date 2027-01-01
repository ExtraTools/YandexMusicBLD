#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
dest=${SLEEP_TIMER_TEST_DIR:-build/unit-sleep-timer}
mkdir -p "$dest"
source_file=android/java/Playback.java

# Exercise the service's actual scheduling methods with independent clocks.
# Android advances elapsedRealtime in deep sleep and freezes Handler uptime.
{
cat <<'JAVA'
final class Playback {
    static Playback self;
    static long sleepAt;
    static boolean sleepEnd;
    boolean wants,regain;
    int pauses;
    static void updateTransport(){}
    static final class Journal {static void event(String tag,int n){}}
    int replans,rechecks;
    void replan(){replans++;}
    void considerNext(){rechecks++;}
    void pause(){pauses++;wants=regain=false;front.pause();}
    static final class SystemClock {
        static long elapsed,up;
        static long elapsedRealtime(){return elapsed;}
    }
    static final class Handler {
        long due;
        Runnable task;
        void removeCallbacks(Runnable job){if(job==task)task=null;}
        void postDelayed(Runnable job,long ms){
            check(task==null&&ms>=0);
            task=job;due=SystemClock.up+ms;
        }
        void advance(long awake,long sleeping){
            SystemClock.elapsed+=awake+sleeping;
            SystemClock.up+=awake;
            if(task!=null&&SystemClock.up>=due){
                Runnable current=task;task=null;current.run();
            }
        }
    }
    final Handler h=new Handler();
    final Deck front=new Deck();
    static final class Media {
        int starts,pauses;
        void start(){starts++;}
        void pause(){check(pauses<starts);pauses++;}
    }
    static final class Deck {
        static final class Cache { void markStarted(){} }
        final Cache cache=new Cache();
        final Media media=new Media();
        boolean started;
        void resetClock(){}
JAVA
sed -n '/^    void start(){/,/^    }$/p
        /^    void pause(){/,/^    }$/p' android/java/Deck.java
cat <<'JAVA'
    }
JAVA
sed -n '/^    static void timer(int mins){/,/^    }$/p
        /^    private final Runnable alarm=/p
        /^    static void syncSleepTimer(){/,/^    AudioAttributes attrs()/{ /^    AudioAttributes attrs()/!p; }' "$source_file"
cat <<'JAVA'
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args){
        // A timer can be set on a restored queue before the service starts.
        Playback p=new Playback();
        timer(1);p.h.advance(0,61000);syncSleepTimer();check(sleepAt==0);
        timer(1);p.h.advance(0,61000);
        self=p;p.schedule();check(sleepAt==0&&p.h.task==null&&p.pauses==0);
        // Unlock while paused, then keep listening past the old due time.
        timer(10);p.h.advance(30000,900000);syncSleepTimer();
        check(sleepAt==0&&p.h.task==null);
        p.wants=true;p.h.advance(600000,0);check(p.pauses==0);
        // A lock-screen selection from pause does not depend on Activity resume.
        p.wants=false;timer(1);p.h.advance(1,60000);
        check(p.schedule(false)&&p.h.task==null&&sleepAt==0);
        // Non-expired timers retain the real remaining time, exactly once.
        timer(3);p.h.advance(10000,150000);
        check(p.schedule(false));p.wants=true;p.front.start();syncSleepTimer();
        p.h.advance(19999,0);check(p.wants);
        p.h.advance(1,0);check(!p.wants&&p.pauses==1&&sleepAt==0);
        // An existing session and an automatic focus gain respect expiry.
        timer(1);p.wants=true;p.front.start();p.h.advance(2000,60000);syncSleepTimer();
        check(!p.wants&&p.pauses==2&&p.h.task==null);
        timer(1);p.regain=true;p.h.advance(0,65000);
        check(!p.schedule(true)&&!p.regain&&p.pauses==3);
        // Switching to end-of-track or cancelling leaves no wall timer.
        int replans=p.replans,rechecks=p.rechecks;
        timer(2);check(p.rechecks==rechecks+1&&p.replans==replans);
        timer(-1);syncSleepTimer();p.h.advance(180000,0);
        check(p.replans==replans+1&&p.rechecks==rechecks+1);
        check(sleepEnd&&sleepAt==0&&p.h.task==null&&p.pauses==3);
        timer(1);timer(0);p.h.advance(60000,0);
        check(!sleepEnd&&p.h.task==null&&p.pauses==3);
        check(p.replans==replans+2&&p.rechecks==rechecks+2);
        // Expiry during preparation and repeated pauses must not send
        // pause() to Android until the new decoder actually starts.
        Playback opening=self=new Playback();
        opening.wants=true;timer(1);opening.h.advance(0,60000);
        check(!opening.schedule(true)&&!opening.wants&&opening.front.media.pauses==0);
        opening.front.start();opening.front.pause();opening.front.pause();
        check(opening.front.media.pauses==1&&p.front.media.pauses==2);
        System.out.println("Sleep timer OK");
    }
}
JAVA
} > "$dest/Playback.java"
javac --release 11 -d "$dest" "$dest/Playback.java"
java -cp "$dest" Playback
