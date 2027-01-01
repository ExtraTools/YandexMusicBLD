package app.local.yandexmusicbld;

/** Wi-Fi permission and cost are independent. Treat a billed hotspot like
 * mobile data for read-ahead, while respecting the Wi-Fi-only switch. */
final class PrefetchNetwork {
    static final int NONE=0,OTHER=1,WIFI=2,METERED_WIFI=3;
    private PrefetchNetwork(){}
    static int of(boolean internet,boolean wifi,boolean unmetered){
        if(!internet)return NONE;
        return wifi?(unmetered?WIFI:METERED_WIFI):OTHER;
    }
    static int physical(int link){return link==METERED_WIFI?WIFI:link;}
    static boolean metered(int link){return link==OTHER||link==METERED_WIFI;}
    static boolean allowed(int link,boolean wifiOnly){
        return physical(link)==WIFI||link==OTHER&&!wifiOnly;
    }
    // Android trim level 20 (the window was hidden) is not memory pressure.
    // Keep an absolute deadline: no polling and no idle wakeup to resume.
    static long coolDown(long previous,long now,int level){
        if(level<10||level==20)return previous;
        return Math.max(previous,now+(level>=15?120000L:60000L));
    }
    static int prefix(int link,boolean wifiOnly,boolean eco,int planned){
        if(!allowed(link,wifiOnly))return 0;
        int ceiling=link==WIFI&&!eco?2*RangeFile.BLOCK:RangeFile.BLOCK;
        return Math.max(0,Math.min(planned,ceiling));
    }
}
