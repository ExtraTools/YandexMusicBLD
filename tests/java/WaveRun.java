package app.local.yandexmusicbld;

import android.app.Instrumentation;
import android.content.pm.PackageManager;
import android.net.TrafficStats;
import android.os.*;
import android.view.*;
import java.util.Locale;
import static app.local.yandexmusicbld.Core.*;

/** One uninterrupted 300-second run on the generated FLAC fixture. The app's
 * regular player, MediaDataSource, carousel and audio focus are all active.
 * Seconds refer to the guest monotonic clock, even on a software emulator. */
final class WaveRun {
    private final Instrumentation test;
    private final Main m;
    private final Object lock=new Object();
    private final HandlerThread worker=new HandlerThread("TestWaveFrames");
    private final Window.OnFrameMetricsAvailableListener listener=this::frame;
    private long frames,late,lost,frozen,worst,total,tap;
    private int changes,position;
    private boolean playing,waiting,error;
    private volatile boolean lostFocus;
    private final ViewTreeObserver.OnWindowFocusChangeListener monitor=focused->{if(!focused)lostFocus=true;};
    private Track previous;
    private String codec;
    WaveRun(Instrumentation test,Main m){this.test=test;this.m=m;}
    private static long now(){return SystemClock.elapsedRealtime();}
    private static int flag(boolean b){return b?1:0;}
    private void send(String line){
        Bundle data=new Bundle();data.putString("stream",line+"\n");test.sendStatus(1,data);
    }
    private void frame(Window window,FrameMetrics f,int dropped){
        if(f.getMetric(FrameMetrics.FIRST_DRAW_FRAME)>0)return;
        long duration=f.getMetric(FrameMetrics.TOTAL_DURATION);
        long deadline=Build.VERSION.SDK_INT>=31?f.getMetric(FrameMetrics.DEADLINE):0;
        synchronized(lock){
            frames++;lost+=dropped;total+=duration;worst=Math.max(worst,duration);
            if(duration>(deadline>0?deadline:16666667L))late++;
            if(duration>700000000L)frozen++;
        }
    }
    private void sample(){
        if(!m.hasWindowFocus()||!m.active||m.isChangingConfigurations()||m.isDestroyed())lostFocus=true;
        if(current()!=null&&current()!=previous){changes++;previous=current();}
        playing=Playback.playing();waiting=Playback.waiting();error=!Playback.error.isEmpty();
        position=Playback.elapsed();
        String type=Playback.actualFormat.toLowerCase(Locale.ROOT);
        codec=type.contains("flac")?"flac":type.contains("mp3")?"mp3":type.contains("aac")?"aac":type.isEmpty()?"none":"other";
    }
    private void row(int i){
        if(lostFocus)throw new AssertionError("Invalid run: wave window lost focus");
        int uid=android.os.Process.myUid();
        long t=now(),cpu=android.os.Process.getElapsedCpuTime();
        long rx=TrafficStats.getUidRxBytes(uid),tx=TrafficStats.getUidTxBytes(uid);
        String stats;
        synchronized(lock){stats=frames+","+late+","+lost+","+frozen+","+worst+","+total;}
        long pss=i%6==0?Debug.getPss():0;
        send("data,"+i+","+t+","+cpu+","+rx+","+tx+","+pss+","+changes+","+position+","+
            flag(playing)+","+flag(waiting)+","+flag(error)+","+codec+","+stats);
    }
    void run(boolean preload){
        if(m.checkSelfPermission("android.permission.INTERNET")==PackageManager.PERMISSION_GRANTED||
            !Fixtures.user.equals(Net.uid()))throw new AssertionError("Only run on synthetic media");
        worker.start();
        try{
            test.runOnMainSync(()->{
                prefs.edit().putString("quality","lossless").putString("preload",preload?"1":"0").putString("musicCache","1")
                    .putString("transitions","1").putString("motion","1").putString("eco","0").putString("wifi","0")
                    .putString("autonext","1").putString("shuffle","0").putString("repeat","0").putString("fade","0").putString("covers","1")
                    .putString("theme","dark").putString("amoled","0").putString("diagnostics","1")
                    .putString("saveLikes","0").putString("family","0").putString("station","").apply();
                Fixtures.measureWave=true;
                m.switchTab("home");
                m.getWindow().addOnFrameMetricsAvailableListener(listener,new Handler(worker.getLooper()));
                m.getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                previous=current();
            });
            send("preload="+flag(preload));
            SystemClock.sleep(2500);
            test.runOnMainSync(()->{
                m.getWindow().getDecorView().getViewTreeObserver().addOnWindowFocusChangeListener(monitor);
                sample();
            });row(-1);
            test.runOnMainSync(()->{tap=now();m.wave("");});
            do{
                test.runOnMainSync(this::sample);
                if(error)throw new AssertionError("Audio failed before start");
                if(playing&&!waiting&&position>0&&changes>0)break;
                if(now()-tap>50000)throw new AssertionError("Playback start timeout");
                SystemClock.sleep(80);
            }while(true);
            long start=now();
            send("tap_ms="+tap+" first_ms="+(start-tap)+" pos="+position);
            for(int i=0;i<=300;i++){
                long delay=start+i*1000L-now();
                if(delay>0)SystemClock.sleep(delay);
                test.runOnMainSync(this::sample);row(i);
            }
            send("complete window_ms="+(now()-start)+" changes="+changes+" fixture_bytes="+Fixtures.audioBytes.get());
            if(!playing||error||changes<2||frames==0)throw new AssertionError("Incomplete wave");
        }finally{
            test.runOnMainSync(()->{
                m.getWindow().removeOnFrameMetricsAvailableListener(listener);
                ViewTreeObserver tree=m.getWindow().getDecorView().getViewTreeObserver();
                if(tree.isAlive())tree.removeOnWindowFocusChangeListener(monitor);
                if(Playback.self!=null&&Playback.playing())Playback.self.pause();
                Fixtures.measureWave=false;
            });
            worker.quitSafely();
        }
    }
}
