package app.local.yandexmusicbld;

import android.app.Instrumentation;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Debug;
import android.os.StrictMode;
import android.os.SystemClock;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;
import static app.local.yandexmusicbld.Core.*;

/** Attribute StrictMode disk or network violations to call sites, not values,
 * URLs or arguments. This runs separately from the sustained measurements. */
final class UiCosts {
    private final Instrumentation test;
    private final Main host;
    private final Consumer<String> result;
    private final Map<String,Integer> counts=new TreeMap<>();
    private StrictMode.ThreadPolicy saved;
    private long cpu,start;
    UiCosts(Instrumentation test,Main host,Consumer<String> record){
        this.test=test;this.host=host;result=record;
    }
    private void runOnUi(Runnable r){
        AtomicReference<Throwable> error=new AtomicReference<>();
        test.runOnMainSync(()->{
            try{r.run();}catch(Throwable t){error.set(t);}
        });
        if(error.get()!=null)throw new AssertionError(error.get());
    }
    private void page(String id,Runnable action){
        runOnUi(()->{
            start=SystemClock.elapsedRealtime();
            cpu=Debug.threadCpuTimeNanos();
            action.run();
            cpu=Debug.threadCpuTimeNanos()-cpu;
        });
        long end=start+30000;
        AtomicBoolean drawn=new AtomicBoolean();
        do{
            runOnUi(()->drawn.set(id.equals(host.page)&&host.root.isShown()&&host.root.isLaidOut()
                &&!host.root.isLayoutRequested()&&host.body.getWidth()>0));
            if(drawn.get())break;
            SystemClock.sleep(70);
        }while(SystemClock.elapsedRealtime()<=end);
        if(!drawn.get())throw new AssertionError("Missing "+id);
        result.accept("ui-page="+id+" bind-cpu-us="+cpu/1000);
        SystemClock.sleep(320);
    }
    private void record(Throwable violation){
        String tag=violation.getClass().getSimpleName();
        int n=0;
        for(StackTraceElement where:violation.getStackTrace()){
            String name=where.getClassName();
            if(!name.startsWith("app.local.yandexmusicbld.")||name.endsWith("UiCosts")||name.contains("$$"))continue;
            tag+=" "+name.substring(name.lastIndexOf('.')+1)+"."+where.getMethodName();
            if(++n==2)break;
        }
        if(n>0)counts.put(tag,counts.getOrDefault(tag,0)+1);
    }
    @android.annotation.TargetApi(28)
    private void monitor(){
        saved=StrictMode.getThreadPolicy();
        StrictMode.setThreadPolicy(new StrictMode.ThreadPolicy.Builder()
            .detectDiskReads().detectDiskWrites().detectNetwork()
            .penaltyListener(Runnable::run,this::record).build());
    }
    void run(){
        if(host.checkSelfPermission("android.permission.INTERNET")==PackageManager.PERMISSION_GRANTED||
            !Fixtures.user.equals(Net.uid())||Build.VERSION.SDK_INT<28)throw new AssertionError("Isolated API 28+ only");
        runOnUi(()->{
            put("theme","dark");put("amoled","0");put("eco","0");put("motion","1");
            put("transitions","1");put("preload","0");put("profileIcon","");put("station","");
            queue.clear();queue.add(library.lookup("2"));index=0;
            monitor();
        });
        try{
            for(int i=0;i<2;i++){
                for(String route:new String[]{"likes","collection","home"})
                    page(route,()->host.switchTab(route));
                for(String route:new String[]{"profile","soundPrefs","quality","appearance","opt","storage","updates"})
                    page(route,()->host.go(route));
                page("home",()->host.switchTab("home"));
                page("player",()->host.go("player"));
                page("home",host::onBackPressed);
            }
        }finally{
            runOnUi(()->StrictMode.setThreadPolicy(saved));
        }
        result.accept("ui-io-distinct="+counts.size());
        for(Map.Entry<String,Integer> e:counts.entrySet())result.accept("ui-io="+e.getValue()+" "+e.getKey());
    }
}
