#!/usr/bin/env bash
# Drive the actual job and Updates restore/open logic in a controlled JVM
# event loop. Replace Android, network work and release parsing with fakes.
set -euo pipefail
cd "$(dirname "$0")/.."
dest=$(mktemp -d "${TMPDIR:-/tmp}/bld-job.XXXXXXXX")
trap 'rm -r -- "$dest"' EXIT
{
cat <<'JAVA'
import java.util.*;

class JobParameters {
    final int id;
    JobParameters(int id){this.id=id;}
    int getJobId(){return id;}
}
class JobService {
    static boolean wifi=true,scheduled=true,foreground=true;
    static List<JobParameters> ended=new ArrayList<>();
    static boolean on(String key){
        if("checks".equals(key))return scheduled;
        if("checkOnOpen".equals(key))return foreground;
        return !"offline".equals(key);
    }
    static void boot(JobService job){}
    void jobFinished(JobParameters args,boolean retry){assert !retry;ended.add(args);}
    ConnectivityManager getSystemService(Class<ConnectivityManager> cls){return new ConnectivityManager();}
    public boolean onStartJob(JobParameters args){return false;}
    public boolean onStopJob(JobParameters args){return false;}
}
class ConnectivityManager {
    Object getActiveNetwork(){return this;}
    NetworkCapabilities getNetworkCapabilities(Object network){return new NetworkCapabilities();}
}
class NetworkCapabilities {
    static final int TRANSPORT_WIFI=1;
    boolean hasTransport(int transport){return JobService.wifi;}
}
JAVA
sed -n '/^public final class UpdateJob/,$p' android/java/UpdateJob.java
cat <<'JAVA'

class Updates extends JobService {
    static class Main { boolean active=true; }
    static final Main window=new Main();
    static final java.lang.ref.WeakReference<Main> host=new java.lang.ref.WeakReference<>(window);
    static class Release {}
    static List<Release> entries=new ArrayList<>();
    static class Net {
        static boolean reject;
        static Deque<Runnable> reads=new ArrayDeque<>(),callbacks=new ArrayDeque<>();
        static java.util.concurrent.Executor io=work->{
            if(reject)throw new java.util.concurrent.RejectedExecutionException();
            reads.add(work);
        };
        static Net ui=new Net();
        void post(Runnable work){callbacks.add(work);}
        static int transport(){return wifi?2:0;}
    }
    static void restorePrepared(){}
    static List<Release> readHistory(){return List.of(new Release());}
    static void acceptHistory(List<Release> rows){if(entries.isEmpty())entries.addAll(rows);}
    static String get(String key){return "";}
    static String call(Object... args){return wifi?"check":"skip";}
    static void notifyRelease(){notifications++;}
    static int cancellations;
    static boolean delayStage;
    static Runnable finishStage;
    static void cancel(){assert staging&&automaticStage;cancellations++;}
    static void background(Runnable after){
        backgrounds++;
        if(!delayStage){after.run();return;}
        staging=automaticStage=true;
        finishStage=()->{staging=automaticStage=false;after.run();};
    }
    static void updatePart(int part){}
    static final int UI_RELEASES=1;
    static String message;
    static boolean checking,checked,staging,automaticStage;
    static int automaticChecks,manualChecks,backgrounds,notifications;
    static Runnable finish;
    static boolean restoringIdle(){return restoringJob==null;}
JAVA
# Keep the scheduler and the guard at the start of check(). The network
# transport between them is covered separately by the mirror tests.
sed -n '
  /^    private static JobParameters restoringJob;/,/^    static void onOpen()/p
  /^    static void onOpen()/,/^    }$/ { /^    static void onOpen()/!p; }
  /^    static void check(boolean automatic,Runnable after)/,/^        put("lastCheck",/ { /^        put("lastCheck",/!p; }
' android/java/Updates.java
cat <<'JAVA'
        if(automatic)automaticChecks++;else manualChecks++;
        checking=true;
        finish=()->{checking=false;checked=true;if(after!=null)after.run();};
    }
}
class JobTest extends Updates {
    public static void main(String[] args){
        UpdateJob job=new UpdateJob();
        JobParameters a=new JobParameters(1),b=new JobParameters(2);
        assert job.onStartJob(a);
        Net.reads.remove().run();
        job.onStopJob(a);
        onOpen();assert automaticChecks==1;finish.run();
        assert notifications==1;
        assert job.onStartJob(b);
        job.onStopJob(a);Net.callbacks.remove().run();
        onOpen();assert automaticChecks==1&&ended.isEmpty();
        Net.reads.remove().run();
        // The Activity has loaded its library and calls onOpen before B's
        // main-thread callback. The job still owns the automatic check.
        entries.add(new Release());
        onOpen();assert automaticChecks==1;
        Net.callbacks.remove().run();
        onOpen();assert automaticChecks==2;
        finish.run();assert backgrounds==1&&ended.equals(List.of(b));

        JobParameters c=new JobParameters(3);entries.clear();
        assert job.onStartJob(c);
        check(false,null);assert manualChecks==1;finish.run();
        Net.reads.remove().run();Net.callbacks.remove().run();
        assert automaticChecks==2&&ended.equals(List.of(b,c));

        JobParameters d=new JobParameters(4);entries.clear();
        assert job.onStartJob(d);Net.reads.remove().run();
        wifi=false;Net.callbacks.remove().run();
        assert automaticChecks==2&&ended.equals(List.of(b,c,d));
        wifi=true;onOpen();assert automaticChecks==3;finish.run();

        JobParameters e=new JobParameters(5);entries.clear();
        Net.reject=true;assert !job.onStartJob(e);Net.reject=false;
        onOpen();assert automaticChecks==4;finish.run();
        entries.add(new Release());
        assert job.onStartJob(e);assert automaticChecks==5;finish.run();
        assert backgrounds==2&&ended.equals(List.of(b,c,d,e));
        // Android can unparcel a different instance for the stop callback.
        JobParameters f=new JobParameters(6);
        assert job.onStartJob(f);job.onStopJob(new JobParameters(6));finish.run();
        assert backgrounds==2&&ended.equals(List.of(b,c,d,e));

        // A stopped restore releases its reservation without scheduling any
        // check. A new run can reuse its ID while the old callback is queued.
        entries.clear();
        assert job.onStartJob(new JobParameters(7));
        Net.reads.remove().run();job.onStopJob(new JobParameters(7));
        assert restoringIdle()&&automaticChecks==6;
        JobParameters replacement=new JobParameters(7);
        assert job.onStartJob(replacement);
        job.onStopJob(new JobParameters(8));
        Net.callbacks.remove().run();
        assert !restoringIdle()&&entries.isEmpty()&&automaticChecks==6;
        Net.reads.remove().run();Net.callbacks.remove().run();
        assert restoringIdle()&&automaticChecks==7;
        delayStage=true;finish.run();
        job.onStopJob(new JobParameters(8));assert cancellations==0;
        job.onStopJob(new JobParameters(7));assert cancellations==1;
        job.onStopJob(new JobParameters(7));assert cancellations==1;
        finishStage.run();
        assert backgrounds==3&&ended.equals(List.of(b,c,d,e));

        // A manual APK import started while the job was reading history.
        entries.clear();
        assert job.onStartJob(new JobParameters(9));
        staging=true;automaticStage=false;
        job.onStopJob(new JobParameters(9));
        Net.reads.remove().run();Net.callbacks.remove().run();
        assert restoringIdle()&&staging&&cancellations==1&&automaticChecks==7;
        assert entries.isEmpty()&&ended.equals(List.of(b,c,d,e));
        staging=false;
        // The user opened the app while a scheduled cold restore was in
        // flight. The OS stopped the job before the callback could run.
        assert job.onStartJob(new JobParameters(10));
        Net.reads.remove().run();onOpen();onOpen();
        assert automaticChecks==7;
        job.onStopJob(new JobParameters(10));
        assert restoringIdle()&&automaticChecks==8&&checking;
        finish.run();
        Net.callbacks.remove().run();
        assert !checking&&automaticChecks==8&&entries.isEmpty();

        // No fallback after the Activity goes into the background or
        // when the user changes the per-open policy during the read.
        for(int id=11;id<=13;id++){
            assert job.onStartJob(new JobParameters(id));
            Net.reads.remove().run();onOpen();
            if(id==11)window.active=false;
            if(id==12)foreground=false;
            if(id==13)wifi=false;
            job.onStopJob(new JobParameters(id));
            window.active=foreground=wifi=true;
            Net.callbacks.remove().run();
            assert !checking&&restoringIdle()&&automaticChecks==8;
        }
        // Foreground checks can still be enabled after the periodic job
        // loses eligibility. A manual check supersedes both requests.
        JobParameters g=new JobParameters(14);
        assert job.onStartJob(g);Net.reads.remove().run();onOpen();
        scheduled=false;Net.callbacks.remove().run();
        assert automaticChecks==9&&checking&&ended.contains(g);
        finish.run();scheduled=true;entries.clear();
        assert job.onStartJob(new JobParameters(15));
        Net.reads.remove().run();onOpen();check(false,null);finish.run();
        Net.callbacks.remove().run();
        assert !checking&&automaticChecks==9&&manualChecks==2;
        assert job.onStartJob(new JobParameters(16));
        Net.reads.remove().run();job.onStopJob(new JobParameters(16));
        Net.callbacks.remove().run();
        assert !checking&&automaticChecks==9;
        assert Net.reads.isEmpty()&&Net.callbacks.isEmpty();
        System.out.println("PASS update job: cold/warm open, late callback, stop IDs, manual and automatic staging, Wi-Fi loss, rejection");
    }
}
JAVA
} > "$dest/UpdateJob.java"
javac --release 11 -encoding UTF-8 -d "$dest" "$dest/UpdateJob.java"
java -ea -cp "$dest" JobTest
