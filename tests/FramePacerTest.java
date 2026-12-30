package app.local.yandexmusicbld;

/** Simulates postOnAnimationDelayed on steady 60–144 Hz displays. */
public final class FramePacerTest {
    public static void main(String[] args){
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
        System.out.println("PASS "+checks+" display/rate combinations");
    }
}
