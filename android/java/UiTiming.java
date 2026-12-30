package app.local.yandexmusicbld;

import android.os.*;
import android.view.*;

/** One collector per visible Activity. Aggregate platform reports off the
 * main thread. In particular, never write an individual event per frame. */
final class UiTiming {
    private Frames frames;
    private Window window;
    private int revision;
    private long resumed;
    private boolean first;
    void start(Window next){
        if(!Journal.enabled()||frames!=null)return;
        long at=Journal.now();
        first=true;resumed=at;
        float rate=next.getWindowManager().getDefaultDisplay().getRefreshRate();
        long budget=!Float.isFinite(rate)||rate<20?16666667L:Math.round(1000000000d/rate);
        Frames created=new Frames(budget);
        try{
            next.addOnFrameMetricsAvailableListener(created,created.handler);
            window=next;frames=created;
        }catch(IllegalArgumentException|IllegalStateException unavailable){
            created.close();
            Journal.error("frame_unavailable",unavailable);
        }
    }
    void stop(){
        revision++;
        Frames prior=frames;
        if(prior==null)return;
        frames=null;
        try{window.removeOnFrameMetricsAvailableListener(prior);}
        catch(IllegalArgumentException|IllegalStateException ignored){}
        window=null;
        prior.close();
    }
    void screen(View root,long began,boolean back){
        if(!Journal.enabled())return;
        int check=++revision;
        String screen=Journal.currentScreen();
        long built=Journal.now();
        // Pre-draw runs after layout. The posted sample includes the cost of
        // submitting this frame, without forcing a sync with the GPU.
        root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener(){
            @Override public boolean onPreDraw(){
                ViewTreeObserver tree=root.getViewTreeObserver();
                if(tree.isAlive())tree.removeOnPreDrawListener(this);
                if(check!=revision)return true;
                long laidOut=Journal.now();
                root.post(()->{
                    if(check!=revision||!root.isAttachedToWindow()||!Journal.enabled())return;
                    long at=Journal.now();
                    TraceLine metrics=new TraceLine().n("build_ms",built-began).n("layout_ms",laidOut-built)
                        .n("post_ms",at-laidOut).n("back",back?1:0);
                    if(first){first=false;metrics.n("since_resume_ms",at-resumed);}
                    Journal.operation("screen_ready_ms",screen,at-began,metrics);
                    if(at-began>=250)Journal.operation("screen_slow",screen,at-began,metrics);
                });
                return true;
            }
        });
    }
    private static final class Frames implements Window.OnFrameMetricsAvailableListener {
        private final HandlerThread thread;
        final Handler handler;
        private final long budget;
        private long began=Journal.now(),max,sum,layout,draw,sync;
        private int count,late,delayed,frozen,skipped,first;
        private String page="";
        Frames(long budget){
            this.budget=budget;
            thread=new HandlerThread("bld-frames",android.os.Process.THREAD_PRIORITY_BACKGROUND);
            thread.start();
            handler=new Handler(thread.getLooper());
        }
        @Override public void onFrameMetricsAvailable(Window w,FrameMetrics data,int lostReports){
            long total=data.getMetric(FrameMetrics.TOTAL_DURATION);
            if(total<=0)return;
            String name=Journal.currentScreen();
            long now=Journal.now();
            if(!name.equals(page)||now-began>=15000){emit(now);page=name;}
            long due=Build.VERSION.SDK_INT>=31?data.getMetric(FrameMetrics.DEADLINE):budget;
            if(due<=0)due=budget;
            skipped+=lostReports;
            if(data.getMetric(FrameMetrics.FIRST_DRAW_FRAME)==1)first++;
            if(total>due)late++;
            if(total>=100000000L)delayed++;
            if(total>=700000000L)frozen++;
            if(total>max){
                max=total;
                layout=data.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION);
                draw=data.getMetric(FrameMetrics.DRAW_DURATION);
                sync=data.getMetric(FrameMetrics.SYNC_DURATION);
            }
            count++;sum+=total;
            if(total>=700000000L&&now-began>=3000)emit(now);
        }
        private void emit(long now){
            if(count>0){
                TraceLine report=new TraceLine().n("ms",now-began).n("avg_us",sum/count/1000).n("peak_ms",max/1000000)
                    .n("over_budget",late).n("over_100ms",delayed).n("over_700ms",frozen).n("lost",skipped)
                    .n("first",first).n("layout_us",layout/1000).n("draw_us",draw/1000).n("sync_us",sync/1000);
                Journal.operation(delayed>0||count>=10&&late*4>count?"frames_slow":"frames",page,count,report);
            }
            count=late=delayed=frozen=skipped=first=0;
            sum=max=0;began=now;
        }
        void close(){
            handler.post(()->{emit(Journal.now());thread.quitSafely();});
        }
    }
}
