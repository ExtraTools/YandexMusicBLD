package app.local.yandexmusicbld;

/** Deadlines are based on vsync. Keep fractional milliseconds between
 * frames, and discard missed deadlines instead of queueing catch-up draws. */
final class FramePacer {
    final long interval;
    private long next,lead,restAt;
    // Savings can keep motion enabled, but it never needs 120 Hz effects.
    static int target(int raw,int maximum,boolean economy){
        return Math.max(15,Math.min(economy?15:maximum,raw));
    }
    FramePacer(int fps){interval=1_000_000_000L/target(fps,240,false);reset(60);}
    private long refreshAt;
    boolean refreshDue(long uptimeMs){
        if(uptimeMs<refreshAt)return false;
        refreshAt=uptimeMs+2000;
        return true;
    }
    void display(float hz){
        // A variable-refresh display may drop to 60 Hz without a focus event.
        if(!Float.isFinite(hz)||hz<1)hz=60;
        lead=Math.min(interval/2,(long)(500_000_000/Math.max(30,hz)));
    }
    void reset(float hz){
        next=restAt=refreshAt=0;
        // Ask for the closest display tick. The draw timestamp may be
        // rounded down by Android to the previous whole millisecond.
        display(hz);
    }
    // Let the profile's envelopes settle for the same four seconds as the
    // wave. Never freeze a cold, resized or partially faded-in texture.
    boolean animate(long uptimeMs,boolean playing,boolean presented){
        if(playing)restAt=0;
        else if(restAt==0)restAt=uptimeMs+4000;
        if(restAt==0||uptimeMs<restAt||!presented)return true;
        next=0;
        return false;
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
