package app.local.yandexmusicbld;

/** Presentation only. Keep the system seek control and persisted position on
 * real samples. Reuse those samples for intermediate draws, never for seeks. */
final class ProgressClock {
    private static final int HORIZON_MS=1100;
    private long at;
    private int base,limit,speed;

    void sample(int ms,int length,int rate,long uptime){
        at=uptime;
        base=Math.max(0,ms);limit=Math.max(0,length);
        speed=rate;
    }
    int position(long frame){
        long dt=Math.max(0,Math.min(frame-at,HORIZON_MS));
        return (int)Math.min(limit,base+dt*speed/100);
    }
    // A slowly advancing thumb rarely needs a new pixel every vsync.
    int redrawAfter(long frame,int pixels){
        if(speed<=0||pixels<=0||frame-at>=HORIZON_MS||position(frame)>=limit)return -1;
        return (int)Math.min(250,Math.max(33,50L*limit/(speed*(long)pixels)));
    }
    static int sampleAfter(int position,int length,int rate,int width,boolean precise,boolean animated,boolean eco){
        if(rate<=0||eco)return 980;
        if(precise){
            // Cross the next displayed whole second, allowing for rounding.
            int delta=1000-Math.max(0,position)%1000;
            return Math.max(100,Math.min(990,delta*100/rate+16));
        }
        if(animated)return 820;
        if(width<=0||length<=0)return 430;
        return (int)Math.max(180,Math.min(980,100L*length/(rate*(long)width)));
    }
}
