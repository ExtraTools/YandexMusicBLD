package app.local.yandexmusicbld;
import static app.local.yandexmusicbld.PrefetchNetwork.*;
final class PrefetchNetworkTest{
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args){
        int block=RangeFile.BLOCK;
        for(int i=0;i<32;i++){
            boolean internet=(i&1)!=0,wifi=(i&2)!=0,free=(i&4)!=0,only=(i&8)!=0,eco=(i&16)!=0;
            int current=of(internet,wifi,free);
            check(physical(current)==(!internet?0:wifi?2:1));
            check(allowed(current,only)==(internet&&(wifi||!only)));
            check(metered(current)==(internet&&(!wifi||!free)));
            for(int requested:new int[]{0,block,block*2,block*3}){
                int outside=(!internet||only&&!wifi)?0:(wifi&&free&&!eco?2:1)*block;
                check(prefix(current,only,eco,requested)==Math.min(requested,outside));
            }
        }
        check(prefix(METERED_WIFI,true,false,2*block)==block);
        check(prefix(WIFI,false,false,block)==block);
        System.out.println("PASS: physical Wi-Fi policy and prefix budget, 128 cases");
    }
}
