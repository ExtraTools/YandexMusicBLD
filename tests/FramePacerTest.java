package app.local.yandexmusicbld;

/** Simulates postOnAnimationDelayed on steady 60–144 Hz displays. */
public final class FramePacerTest {
    private static void profilePause(){
        FramePacer pacer=new FramePacer(30);
        for(int i=0;i<100;i++){
            long start=i*100000L;
            if(!pacer.animate(start,true,true))throw new AssertionError("resume");
            int drawn=0;
            for(int frame=0;frame<1800;frame++){
                long now=start+1000+frame*1000L/30;
                if(!pacer.animate(now,false,true))break;
                pacer.delayMillis(now*1000000,now*1000000);
                drawn++;
            }
            if(drawn!=120||pacer.animate(start+60000,false,true))throw new AssertionError("idle redraw");
            if(!pacer.animate(start+61000,false,false))throw new AssertionError("missing texture update");
            if(pacer.animate(start+62000,false,true))throw new AssertionError("resize restarted animation");
            if(!pacer.animate(start+63000,true,true))throw new AssertionError("playback did not wake");
            long now=(start+63000)*1000000;
            if(pacer.delayMillis(now,now)!=25)throw new AssertionError("stale frame deadline");
            if(!pacer.animate(start+64000,false,true)||!pacer.animate(start+65000,true,true))
                throw new AssertionError("short pause");
            if(!pacer.animate(start+66000,false,true)||!pacer.animate(start+69999,false,true))
                throw new AssertionError("premature freeze");
        }
    }
    public static void main(String[] args){
        profilePause();
        FramePacer adaptive=new FramePacer(30);
        if(FramePacer.target(120,240,true)!=15||FramePacer.target(120,30,false)!=30||
            FramePacer.target(0,240,false)!=15)throw new AssertionError("power limits");
        if(!adaptive.refreshDue(0)||adaptive.refreshDue(1999)||!adaptive.refreshDue(2000))
            throw new AssertionError("display sampling");
        adaptive.display(120);
        if(adaptive.delayMillis(0,0)!=29)throw new AssertionError("120 Hz");
        adaptive.display(Float.NaN);
        if(adaptive.delayMillis(33333333L,33333333L)!=25)throw new AssertionError("display recovery");
        int checks=0;
        for(int hz:new int[]{60,90,120,144})for(int fps:new int[]{15,30,45,60,90,120,144}){
            FramePacer pacer=new FramePacer(fps);
            pacer.reset(hz);
            long tick=Math.round(1_000_000_000d/hz);
            int count=0;
            long frame=0;
            while(frame<hz*10){
                long timestamp=frame*tick;
                long work=1_000_000+(count%3)*1_000_000L;
                long delay=pacer.delayMillis(timestamp/1_000_000*1_000_000,timestamp+work);
                if(delay<0||delay>67)throw new AssertionError("out of range");
                frame+=1+(work+delay*1_000_000)/tick;count++;
            }
            if(Math.abs(count-Math.min(hz,fps)*10)>2)
                throw new AssertionError(hz+" Hz / "+fps+" fps got "+count);
            long late=30_000_000_000L;
            if(pacer.delayMillis(late,late+90_000_000)!=0)throw new AssertionError("late frame delayed");
            if(pacer.delayMillis(late+100_000_000,late+101_000_000)>67)throw new AssertionError("lost phase");
            checks++;
        }
        System.out.println("PASS "+checks+" display/rate combinations, 100 pause/resize/resume cycles");
    }
}
