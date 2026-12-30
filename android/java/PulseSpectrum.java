package app.local.yandexmusicbld;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicLongArray;

/** A read-once filter bank. The sound itself never crosses into the UI.
 * Publish four envelopes in 40 ms bins indexed by media time. */
final class PulseSpectrum {
    static final int BIN=40;
    private static final int SLOTS=128;
    private final AtomicLongArray values=new AtomicLongArray(SLOTS);
    private float low1,low2,presence,energyBass,energyMiddle,energyTreble;
    private float reference=.022f,previous;
    private int count,bucket=-1,rate,step;
    private float bassCut,airCut;

    void clear(){
        for(int i=0;i<SLOTS;i++)values.set(i,0);
        low1=low2=presence=energyBass=energyMiddle=energyTreble=previous=0;
        reference=.022f;count=0;bucket=-1;
    }
    void pcm(ByteBuffer buffer,int start,int length,long presentationUs,int hz,int channels,boolean floats){
        if(hz<8000||hz>384000||channels<1||channels>32||length<=0||presentationUs<0)return;
        if(hz!=rate){
            rate=hz;step=Math.max(1,rate/18000);
            bassCut=(float)(1-Math.exp(-Math.PI*2*195*step/rate));
            airCut=(float)(1-Math.exp(-Math.PI*2*2900*step/rate));
        }
        buffer.order(ByteOrder.nativeOrder());
        int bytes=floats?4:2;
        int stride=channels*bytes;
        int frames=length/stride;
        for(int i=0;i<frames;i+=step){
            int offset=start+i*stride;
            float mono=floats?buffer.getFloat(offset):buffer.getShort(offset)*(1f/32768);
            if(channels>=2){
                float second=floats?buffer.getFloat(offset+bytes):buffer.getShort(offset+bytes)*(1f/32768);
                // Keep a little side signal for material mixed out of phase.
                mono=.62f*mono+.38f*second;
            }
            if(floats&&!Float.isFinite(mono))continue;
            int index=(int)((presentationUs+i*1000000L/rate)/(BIN*1000L));
            if(index!=bucket){
                if(count>0)publish();
                bucket=index;count=0;energyBass=energyMiddle=energyTreble=0;
            }
            low1+=bassCut*(mono-low1);
            low2+=bassCut*(low1-low2);
            presence+=airCut*(mono-presence);
            float mid=presence-low2;
            float treble=mono-presence;
            energyBass+=low2*low2;
            energyMiddle+=mid*mid;
            energyTreble+=treble*treble;
            count++;
        }
    }
    private void publish(){
        float bass=(float)Math.sqrt(energyBass/count);
        float mid=(float)Math.sqrt(energyMiddle/count);
        float high=1.65f*(float)Math.sqrt(energyTreble/count);
        float peak=Math.max(bass,Math.max(mid,high));
        // A slow fall keeps quiet masters responsive without turning noise
        // or digital silence into a permanent full-scale light.
        reference=Math.max(.0015f,Math.max(reference*.984f,peak));
        float gain=1f/reference;
        float attack=(peak-previous)*gain*1.6f;
        previous=.46f*previous+.54f*peak;
        long word=((long)(bucket+1)<<32)|((long)byteValue(bass*gain)<<24)|
            (byteValue(mid*gain)<<16)|(byteValue(high*gain)<<8)|byteValue(attack);
        values.set(bucket&(SLOTS-1),word);
    }
    private static int byteValue(float value){return Math.round(255*Math.max(0,Math.min(1,value)));}
    int at(int millis){
        if(millis<0)return 0;
        int target=millis/BIN;
        // A slightly delayed CPU decoder can catch up. Stale data after a
        // seek or track change never drives the current frame.
        for(int age=0;age<5&&target>=age;age++){
            int index=target-age;
            long pair=values.get(index&(SLOTS-1));
            if((pair>>>32)==index+1)return (int)pair;
        }
        return 0;
    }
}
