package app.local.yandexmusicbld;

/** Time-domain response shared by the device and the offline render tests.
 * Fast attacks are layered over a slower envelope. A continuous bass line
 * leaves headroom for the next kick even on a heavily limited recording. */
class PulseMotion {
    float bass,mid,air,flash;
    private float floorLow,floorMid,floorHigh;

    final void resetMotion(){
        bass=mid=air=flash=floorLow=floorMid=floorHigh=0;
    }

    final void apply(int energy,float seconds){
        float low=(energy>>>24)*(1f/255);
        float body=((energy>>>16)&255)*(1f/255);
        float high=((energy>>>8)&255)*(1f/255);
        float hit=(energy&255)*(1f/255);
        float dt=Math.min(.14f,Math.max(0,seconds));
        float hold=1-(float)Math.exp(-dt/.245f);
        floorLow+=(low-floorLow)*hold;
        floorMid+=(body-floorMid)*hold;
        floorHigh+=(high-floorHigh)*hold;
        float punch=accent(low,floorLow,.64f,1.52f);
        float lift=accent(body,floorMid,.86f,1.16f);
        float hats=accent(high,floorHigh,1.13f,1.88f);
        bass=follow(bass,punch,dt,.014f,.094f);
        mid=follow(mid,lift,dt,.035f,.138f);
        air=follow(air,hats,dt,.012f,.070f);
        flash=follow(flash,hit,dt,.009f,.077f);
    }
    final float speed(){
        return .72f+1.81f*bass+1.66f*mid+1.15f*air+1.16f*flash;
    }
    private static float accent(float energy,float floor,float gain,float attack){
        return Math.min(1,Math.max(0,energy*gain+attack*(energy-floor)));
    }
    private static float follow(float value,float target,float dt,float attack,float release){
        float time=target>value?attack:release;
        return value+(target-value)*(1-(float)Math.exp(-dt/time));
    }
}
