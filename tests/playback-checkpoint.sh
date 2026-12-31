#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
dest=${CHECKPOINT_TEST_DIR:-build/unit-playback-checkpoint}
mkdir -p "$dest"

# Run the service's checkpoint on the same virtual looper as PlayTiming.
{
cat <<'JAVA'
import android.os.Handler;
final class Playback {
    static final Handler h=new Handler();
    boolean wants=true,prepared=true,save;
    int reads,saved;
    boolean ready(){return prepared;}
    boolean on(String key){return save;}
    int elapsed(){reads++;return (int)h.now;}
    void put(String key,String value){saved=Integer.parseInt(value);}
    static final class Listening {
        int last;
        void interval(int pos){last=pos;}
    }
    Listening listen;
    static final class Journal {
        static boolean diagnostics;
        static int last;
        static boolean enabled(){return diagnostics;}
        static long now(){return h.now;}
        static long elapsed(long at){return now()-at;}
        static void resources(String tag,int pos){if(enabled())last=pos;}
    }
JAVA
sed -n '/^    private long monitoredAt;/,/^    }};/p' android/java/Playback.java
cat <<'JAVA'
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args){
        Playback p=new Playback();
        h.postDelayed(p.checkpoint,15000);
        h.tick(1200000);
        check(p.reads==0&&h.queued()==1);
        p.save=true;h.tick(15000);
        check(p.reads==1&&p.saved==h.now);
        p.save=false;p.listen=new Listening();h.tick(15000);
        check(p.reads==2&&p.listen.last==h.now&&p.saved==h.now-15000);
        p.listen=null;Journal.diagnostics=true;h.tick(45000);
        check(Journal.last==h.now);
        Journal.diagnostics=false;
        int before=p.reads;h.tick(1200000);
        check(before==p.reads&&h.queued()==1);
        p.save=true;p.listen=new Listening();Journal.diagnostics=true;h.tick(15000);
        check(p.reads==before+1&&p.saved==h.now&&p.listen.last==h.now&&Journal.last==h.now);
        p.wants=false;h.tick(15000);
        check(p.reads==before+1&&h.queued()==0);
        p.wants=true;p.prepared=false;p.checkpoint.run();
        check(p.reads==before+1&&h.queued()==0);
        System.out.println("Playback checkpoint OK");
    }
}
JAVA
} > "$dest/Playback.java"
javac --release 11 -d "$dest" tests/clock/Handler.java "$dest/Playback.java"
java -cp "$dest" Playback
