package app.local.yandexmusicbld;

import android.app.Instrumentation;
import android.os.*;
import android.view.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import static app.local.yandexmusicbld.Core.*;

/** Same offline sequence for both APKs. Measure Android monotonic time from
 * a command on the main looper to the first pre-draw of the correct page,
 * or to a positive position reported by the selected decoder. */
final class PerformanceChecks {
    private final Instrumentation test;
    private final Main m;
    private final Consumer<String> result;
    private final HandlerThread frames=new HandlerThread("TestFrames");
    private final ArrayList<Long> frameTimes=new ArrayList<>();
    private int drops;
    private final Window.OnFrameMetricsAvailableListener listener=(window,record,missed)->{
        synchronized(frameTimes){
            frameTimes.add(record.getMetric(FrameMetrics.TOTAL_DURATION));drops+=missed;
        }
    };
    PerformanceChecks(Instrumentation runner,Main activity,Consumer<String> record){
        test=runner;m=activity;result=record;
    }
    private static long now(){return SystemClock.elapsedRealtime();}
    private void ui(Runnable block){
        AtomicReference<Throwable> error=new AtomicReference<>();
        test.runOnMainSync(()->{try{block.run();}catch(Throwable t){error.set(t);}});
        if(error.get()!=null)throw new AssertionError(error.get());
    }
    private void waitUntil(String name,BooleanSupplier condition){
        long limit=now()+30000;
        AtomicBoolean ready=new AtomicBoolean();
        do{
            ui(()->ready.set(condition.getAsBoolean()));
            if(ready.get())return;
            SystemClock.sleep(24);
        }while(now()<limit);
        throw new AssertionError("Timeout "+name+" on "+m.page);
    }
    private void report(String event,long[] values){
        Arrays.sort(values);
        result.accept("bench-"+event+"-ms="+Arrays.toString(values)+" median="+values[values.length/2]);
    }
    private long firstFrame(String target,Runnable command){
        AtomicLong start=new AtomicLong(),latency=new AtomicLong(-1);
        ui(()->{
            View root=m.getWindow().getDecorView();
            root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener(){
                public boolean onPreDraw(){
                    // A restored ListView may not measure its offscreen header
                    // (m.body). Check the visible viewport for the active page.
                    View viewport=m.list==null?m.scroll:m.list;
                    if(target.equals(m.page)&&viewport!=null&&viewport.isShown()
                            &&viewport.getWidth()>0&&viewport.getHeight()>0){
                        latency.set(now()-start.get());
                        root.getViewTreeObserver().removeOnPreDrawListener(this);
                    }
                    return true;
                }
            });
            start.set(now());command.run();
        });
        waitUntil("pre-draw of "+target,()->latency.get()>=0);
        SystemClock.sleep(450);
        return latency.get();
    }
    private long play(Track t,Runnable command){
        AtomicLong start=new AtomicLong();
        ui(()->{start.set(now());command.run();});
        waitUntil("player",()->current()==t&&Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
        return now()-start.get();
    }
    private void captureFrames(){
        synchronized(frameTimes){
            if(frameTimes.isEmpty())throw new AssertionError("Missing frames");
            Collections.sort(frameTimes);
            int p95=(int)Math.ceil(frameTimes.size()*.95)-1;
            result.accept("bench-frames="+frameTimes.size()+" p95_us="+frameTimes.get(p95)/1000+" dropped="+drops);
            frameTimes.clear();drops=0;
        }
    }
    void run(){
        if(m.checkSelfPermission("android.permission.INTERNET")==0||!Fixtures.user.equals(Net.uid()))
            throw new AssertionError("Use only the isolated fixture APK");
        frames.start();
        try{
            ui(()->{
                put("quality","lossless");put("motion","0");put("transitions","1");put("preload","0");
                put("shuffle","0");put("repeat","0");put("fade","0");put("theme","dark");put("amoled","0");
                put("covers","1");put("tabs","");put("private","0");put("diagnostics","1");put("saveLikes","0");
                m.switchTab("likes");
                m.getWindow().addOnFrameMetricsAvailableListener(listener,new Handler(frames.getLooper()));
            });
            waitUntil("likes",()->m.active&&m.root.getHeight()>0&&m.visible.size()==6&&!m.root.isLayoutRequested());
            long[] album=new long[3],enter=new long[3],back=new long[3];
            for(int i=0;i<album.length;i++){
                album[i]=firstFrame("listing",()->m.listing("album","205","Чистый свет"));
                firstFrame("likes",m::onBackPressed);
                enter[i]=firstFrame("profile",()->m.go("profile"));
                firstFrame("soundPrefs",()->m.go("soundPrefs"));
                back[i]=firstFrame("profile",m::onBackPressed);
                firstFrame("likes",m::onBackPressed);
            }
            report("album",album);report("profile",enter);report("back",back);captureFrames();
            String uri="content://app.local.yandexmusicbld.qa/";
            Track a=new Track(uri+"flac","Круг","Тест",uri+"flac","","FLAC",45000);
            Track b=new Track(uri+"mp3","Спектр","Тест",uri+"mp3","","MP3",45000);
            List<Track> pair=Arrays.asList(a,b);
            long[] local=new long[3],skip=new long[3];
            for(int i=0;i<local.length;i++){
                local[i]=play(a,()->Core.select(pair,0,false));
                SystemClock.sleep(600);
                skip[i]=play(b,()->m.act("next"));
                SystemClock.sleep(600);
            }
            report("local-flac",local);report("next-mp3",skip);
            captureFrames();
            ui(()->{
                if(Playback.playing())Playback.self.pause();
                m.switchTab("home");
            });
            result.accept("bench-pss-kib="+Debug.getPss());
        }finally{
            ui(()->m.getWindow().removeOnFrameMetricsAvailableListener(listener));
            frames.quitSafely();
        }
    }
}
