package app.local.yandexmusicbld;

/** Deadlines are based on vsync. Keep fractional milliseconds between
 * frames, and discard missed deadlines instead of queueing catch-up draws. */
final class FramePacer {
    final long interval;
    private long next,lead;
    FramePacer(int fps){interval=1_000_000_000L/fps;reset(60);}
    void reset(float hz){
        next=0;
        // Ask for the closest display tick. The draw timestamp may be
        // rounded down by Android to the previous whole millisecond.
        lead=Math.min(interval/2,(long)(500_000_000/Math.max(30,hz)));
    }
    long delayMillis(long vsync,long now){
        // The outstanding callback has already consumed one deadline, even
        // if Android picked the earlier of two equidistant display ticks.
        if(next==0)next=vsync;
        else if(vsync-next>=interval)next+=(vsync-next)/interval*interval;
        next+=interval;
        return Math.max(0,(next-now-lead)/1_000_000L);
    }
}
