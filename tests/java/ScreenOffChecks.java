package app.local.yandexmusicbld;

import android.app.*;
import android.content.pm.ApplicationInfo;
import android.os.*;
import java.io.*;
import java.util.Arrays;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import static app.local.yandexmusicbld.Core.*;

/** Exercise Activity pause/resume independently of the foreground player.
 * The power keys are restricted to an unsecured, test-only emulator. */
final class ScreenOffChecks {
    private final Instrumentation test;
    private final Main host;
    private final Consumer<String> result;
    private UiAutomation shell;
    ScreenOffChecks(Instrumentation runner, Main activity, Consumer<String> record){
        test=runner;host=activity;result=record;
    }
    private static void require(boolean value,String what){if(!value)throw new AssertionError(what);}
    // Android 10 and 11 keep the last foregroundServiceType after
    // stopForeground(). RunningServiceInfo.foreground reports isForeground
    // itself. Android O+ still exposes the calling app's own services.
    @SuppressWarnings("deprecation")
    static boolean foreground(Playback service){
        ActivityManager manager=service.getSystemService(ActivityManager.class);
        for(ActivityManager.RunningServiceInfo info:manager.getRunningServices(Integer.MAX_VALUE)){
            if(info.pid==android.os.Process.myPid()&&
                    Playback.class.getName().equals(info.service.getClassName()))return info.foreground;
        }
        throw new AssertionError("Playback service is no longer running");
    }
    private void command(String cmd)throws IOException{
        try(InputStream in=new ParcelFileDescriptor.AutoCloseInputStream(shell.executeShellCommand(cmd))){
            while(in.read()!=-1){}
        }
    }
    private void until(String label,BooleanSupplier condition){
        long deadline=SystemClock.elapsedRealtime()+60000;
        AtomicBoolean ok=new AtomicBoolean();
        do {
            test.runOnMainSync(()->ok.set(condition.getAsBoolean()));
            if(ok.get())return;
            SystemClock.sleep(150);
        }while(SystemClock.elapsedRealtime()<deadline);
        throw new AssertionError("Timeout "+label);
    }
    private boolean positionReady(Playback service){
        return Playback.playing()&&!Playback.waiting()&&Playback.error.isEmpty()&&Playback.self==service;
    }
    private int position(){
        AtomicInteger p=new AtomicInteger(-1);
        test.runOnMainSync(()->{
            if(Playback.playing()&&!Playback.waiting()&&Playback.error.isEmpty())p.set(Playback.elapsed());
        });
        return p.get();
    }
    private PowerManager prepare(){
        PowerManager power=host.getSystemService(PowerManager.class);
        require(("ranchu".equals(Build.HARDWARE)||"goldfish".equals(Build.HARDWARE))&&
            (host.getApplicationInfo().flags&ApplicationInfo.FLAG_TEST_ONLY)!=0&&
            host.checkSelfPermission("android.permission.INTERNET")!=0&&Fixtures.user.equals(Net.uid())&&
            !host.getSystemService(KeyguardManager.class).isDeviceSecure()&&power.isInteractive(),
            "Use an isolated, awake AVD without a screen lock");
        shell=test.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES);
        return power;
    }
    void whileAsleep(Runnable exercise)throws Exception{
        PowerManager power=prepare();
        try{
            command("input keyevent KEYCODE_SLEEP");
            until("screen off",()->!power.isInteractive()&&!host.active);
            exercise.run();
            require(!power.isInteractive(),"screen woke during test");
        }finally{
            command("input keyevent KEYCODE_WAKEUP");
            command("wm dismiss-keyguard");
        }
        until("screen restored",()->power.isInteractive()&&host.active);
    }
    void run(boolean player)throws Exception{
        PowerManager power=prepare();
        String uri="content://app.local.yandexmusicbld.qa/flac";
        Track song=new Track(uri,"Тест сна","FLAC",uri,"","FLAC",45000);
        test.runOnMainSync(()->{
            put("preload","0");put("autonext","1");put("repeat","off");put("shuffle","0");
            put("motion","1");put("eco","0");put("transitions","1");
            host.switchTab("home");
            Core.select(Arrays.asList(song),0,false);
        });
        until("playing",()->Playback.playing()&&!Playback.waiting()&&Playback.elapsed()>0);
        Playback service=Playback.self;
        AtomicReference<android.view.View> rail=new AtomicReference<>();
        if(player){
            test.runOnMainSync(()->host.go("player"));
            until("full player",()->host.seek!=null&&host.seek.isLaidOut()&&!host.root.isLayoutRequested());
            SystemClock.sleep(900);
            test.runOnMainSync(()->rail.set(host.seek));
        }
        try{
            command("input keyevent KEYCODE_SLEEP");
            until("screen off",()->!power.isInteractive()&&!host.active);
            test.runOnMainSync(()->{
                service.focusChanged(android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
                service.focusChanged(android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
                require(!Playback.playing(),"lost focus but still playing");
                require(foreground(service),"lost foreground while interrupted");
                service.focusChanged(android.media.AudioManager.AUDIOFOCUS_GAIN);
            });
            until("background audio focus",()->positionReady(service));
            result.accept("background-transient-focus-resume");
            int begin=position();
            long start=SystemClock.elapsedRealtime(),cpu=android.os.Process.getElapsedCpuTime();
            SystemClock.sleep(15000);
            long spent=android.os.Process.getElapsedCpuTime()-cpu,wall=SystemClock.elapsedRealtime()-start;
            int end=position();
            result.accept("sleep-window-ms="+wall+" progress-ms="+(end-begin)+" cpu-ms="+spent);
            require(!power.isInteractive()&&begin>=0&&end-begin>5000,"no continuous background progress");
        }finally{
            command("input keyevent KEYCODE_WAKEUP");
            command("wm dismiss-keyguard");
        }
        until("screen restored",()->power.isInteractive()&&host.active&&host.root.isShown());
        require(Playback.self==service&&current()==song&&position()>0,"lost track on resume");
        if(player){
            until("player restored",()->host.seek!=null&&host.seek.getProgress()>0&&host.seek.isAttachedToWindow());
            test.runOnMainSync(()->require(rail.get()==host.seek,"unchanged player rebuilt after unlock"));
            result.accept("player-retained-after-unlock");
        }
        test.runOnMainSync(()->{
            service.focusChanged(android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
            service.pause();
            service.focusChanged(android.media.AudioManager.AUDIOFOCUS_GAIN);
            require(!Playback.playing(),"focus overrode explicit pause");
            require(!foreground(service),"foreground after explicit pause");
        });
        result.accept("background-resume");
    }
}
