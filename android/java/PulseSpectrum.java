package app.local.yandexmusicbld;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicLongArray;

/** A read-once filter bank. The sound itself never crosses into the UI.
 * Publish four envelopes in 40 ms bins indexed by media time. */
final class PulseSpectrum {
    static final int BIN=40;
    private static final int SLOTS=128;
    private final AtomicLongArray values=new AtomicLongArray(SLOTS);
    static { System.loadLibrary("gate"); }
    private final float[] sums=new float[6];
    private ByteBuffer staging;
    private static native int filter(ByteBuffer packet,int start,int frames,int channels,
        int step,boolean floats,float bass,float air,float[] state);
    private float reference=.022f,previous;
    private int count,bucket=-1,rate,step;
    private float bassCut,airCut;

    void clear(){
        for(int i=0;i<SLOTS;i++)values.set(i,0);
        java.util.Arrays.fill(sums,0);previous=0;
        reference=.022f;count=0;bucket=-1;
    }
    void pcm(ByteBuffer buffer,int start,int length,long presentationUs,int hz,int channels,boolean floats){
        if(hz<8000||hz>384000||channels<1||channels>32||length<=0||presentationUs<0)return;
        if(hz!=rate){
            rate=hz;step=Math.max(1,rate/18000);
            bassCut=(float)(1-Math.exp(-Math.PI*2*195*step/rate));
            airCut=(float)(1-Math.exp(-Math.PI*2*2900*step/rate));
        }
        int stride=channels*(floats?4:2);
        int frames=length/stride;
        if(start<0||length>buffer.limit()-start||frames==0)return;
        long binUs=BIN*1000L;
        // Split at bucket edges once per packet. The native filter reads
        // direct MediaCodec buffers in place. A heap buffer needs staging.
        boolean direct=buffer.isDirect();
        if(!direct&&staging==null)staging=ByteBuffer.allocateDirect(32768);
        int span=direct?Integer.MAX_VALUE:staging.capacity()/stride/step*step;
        int original=buffer.position(),i=0;
        try{
            while(i<frames){
                int index=(int)((presentationUs+i*1000000L/hz)/binUs);
                if(index!=bucket){
                    if(count>0)publish();
                    bucket=index;count=0;sums[3]=sums[4]=sums[5]=0;
                }
                long delta=(index+1L)*binUs-presentationUs;
                int n=(int)Math.min(span,Math.min(frames,(delta*hz+999999)/1000000)-i);
                if(n<=0)return;
                int offset=start+i*stride;
                if(!direct){
                    int limit=buffer.limit();
                    try{
                        buffer.position(offset);buffer.limit(offset+n*stride);
                        staging.clear();staging.put(buffer);
                    }finally{buffer.limit(limit);}
                }
                count+=filter(direct?buffer:staging,direct?offset:0,n,channels,step,floats,bassCut,airCut,sums);
                i+=((n+step-1)/step)*step;
            }
        }finally{if(!direct)buffer.position(original);}
    }
    private void publish(){
        float bass=(float)Math.sqrt(sums[3]/count);
        float mid=(float)Math.sqrt(sums[4]/count);
        float high=1.65f*(float)Math.sqrt(sums[5]/count);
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
