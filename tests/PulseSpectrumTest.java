package app.local.yandexmusicbld;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class PulseSpectrumTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static int sample(int hz,int note,int channels,boolean floats,boolean direct){
        PulseSpectrum spectrum=new PulseSpectrum();
        int bytes=floats?4:2;
        int skip=12,total=hz*channels*bytes;
        ByteBuffer data=(direct?ByteBuffer.allocateDirect(skip+total):ByteBuffer.allocate(skip+total))
            .order(ByteOrder.nativeOrder());
        data.position(skip);
        for(int i=0;i<hz;i++){
            float v=(float)Math.sin(2*Math.PI*note*i/hz)*.12f;
            for(int j=0;j<channels;j++){
                if(floats)data.putFloat(v);else data.putShort((short)(32767*v));
            }
        }
        for(int begin=0;begin<hz;begin+=1237){
            int n=Math.min(1237,hz-begin);
            spectrum.pcm(data,skip+begin*channels*bytes,n*channels*bytes,10000000L+1000000L*begin/hz,hz,channels,floats);
        }
        check(data.position()==skip+total&&data.limit()==skip+total);
        check(spectrum.at(300)==0&&spectrum.at(11500)==0);
        int result=spectrum.at(10500);
        check(spectrum.contains(10500)&&!spectrum.contains(300)&&!spectrum.contains(11500));
        check(note==0?spectrum.at(10020)==0:(spectrum.at(10020)&255)>0);
        spectrum.clear();check(!spectrum.contains(10500)&&spectrum.at(10500)==0);
        return result;
    }
    private static int sample(int hz,int note,int channels,boolean floats){
        int direct=sample(hz,note,channels,floats,true);
        check(sample(hz,note,channels,floats,false)==direct);
        return direct;
    }
    public static void main(String[] args){
        for(int hz:new int[]{44100,48000,96000,192000})for(int channels:new int[]{1,2})for(boolean floats:new boolean[]{false,true}){
            int low=sample(hz,54,channels,floats),middle=sample(hz,930,channels,floats),high=sample(hz,7300,channels,floats);
            check((low>>>24)>225&&((low>>>8)&255)<60);
            check(((middle>>>16)&255)>225&&(middle>>>24)<55);
            check(((high>>>8)&255)>225&&(high>>>24)<40);
            // Taking only the first sample of each group would fold these
            // tones into 50 Hz or miss a whole number of cycles as silence.
            int tone=hz==192000?19200:hz==96000?19150:hz/2-50;
            int treble=sample(hz,tone,channels,floats);
            check(((treble>>>8)&255)>225&&(treble>>>24)<20&&((treble>>>16)&255)<40);
            check(sample(hz,0,channels,floats)==0);
        }
        PulseSpectrum bands=new PulseSpectrum();
        ByteBuffer direct=ByteBuffer.allocateDirect(24000).order(ByteOrder.nativeOrder());
        while(direct.hasRemaining())direct.putFloat(Float.NaN);
        bands.pcm(direct,-1,24000,0,44100,1,true);
        bands.pcm(direct,1,24000,0,44100,1,true);
        bands.pcm(direct,0,24000,0,44100,1,true);
        check(bands.at(0)==0&&bands.at(40)==0);
        System.out.println("PASS: 160 direct/heap PCM inputs, 3 bands, alias rejection, attacks, silence, invalid offsets, seeks and resets");
    }
}
