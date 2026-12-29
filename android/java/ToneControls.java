package app.local.yandexmusicbld;
import android.app.*;
import android.content.SharedPreferences;
import android.media.audiofx.*;
import java.util.*;
import static app.local.yandexmusicbld.Core.*;

final class ToneControls {
    static final int[] hz={60,170,310,600,1000,3000,6000,12000,14000,16000};
    private static final String[] curves=call("presets").trim().split("\n"),names=new String[curves.length];
    static{for(int i=0;i<curves.length;i++)names[i]=curves[i].split("\t")[0];}
    static int preset(){return Math.max(0,Math.min(names.length-1,number("eqPreset",1)));}
    static String label(){return names[preset()];}
    static String[] labels(){return names.clone();}
    static void select(Main screen,int index){
        String[] gains=curves[index].split("\t")[1].split(",");
        SharedPreferences.Editor change=prefs.edit().putString("eqPreset",String.valueOf(index));
        if(index>0){
            if(index==1)change.putString("amp","100");
            for(int i=0;i<hz.length;i++)change.putString("eq."+i,gains[i]);
        }else if(prefs.contains("own.amp")){
            change.putString("amp",get("own.amp"));
            for(int i=0;i<hz.length;i++)change.putString("eq."+i,get("own.eq."+i));
        }
        change.apply();
        if(Playback.self!=null)Playback.self.applyFx();
        screen.changed();
    }
    static void pick(Main screen){
        StringBuilder rows=new StringBuilder();
        for(int i=0;i<names.length;i++)rows.append(i).append('\t').append(names[i]).append('\n');
        ChoiceSheet.showRows(screen,"Пресеты",rows.toString(),String.valueOf(preset()),id->select(screen,Integer.parseInt(id)));
    }
    static String level(int half){
        return (half>0?"+":half<0?"−":"")+(Math.abs(half)/2)+(half%2==0?"":",5")+" дБ";
    }
    static int half(int band){return Math.max(-24,Math.min(24,number("eq."+band,0)));}
    static int amp(){return Math.max(50,Math.min(150,number("amp",100)));}
    static void custom(int band,int value){
        // Keep the user's curve when auditioning factory presets.
        if(band<0)value=Math.max(50,Math.min(value,150));
        else value=Math.max(-24,Math.min(value,24));
        String key=band<0?"amp":"eq."+band;
        SharedPreferences.Editor change=prefs.edit().putString("eqPreset","0");
        if(preset()!=0||!prefs.contains("own.amp")){
            for(int i=0;i<hz.length;i++)change.putString("own.eq."+i,String.valueOf(half(i)));
            change.putString("own.amp",String.valueOf(amp()));
        }
        change.putString(key,String.valueOf(value)).putString("own."+key,String.valueOf(value)).apply();
        if(Playback.self!=null)Playback.self.applyFx();
    }

    private Equalizer basic;
    // Keep API 28 DSP symbols out of the class loaded on older devices.
    private static final class TenBand {
        private DynamicsProcessing processor;
        void apply(int session,float pre){
            DynamicsProcessing.Eq eq=new DynamicsProcessing.Eq(true,true,hz.length);
            for(int i=0;i<hz.length;i++){
                float edge=i==hz.length-1?20000f:(float)Math.sqrt((double)hz[i]*hz[i+1]);
                eq.setBand(i,new DynamicsProcessing.EqBand(true,edge,half(i)*.5f));
            }
            if(processor==null){
                DynamicsProcessing.Config config=new DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,2,true,hz.length,
                    false,0,false,0,false).setInputGainAllChannelsTo(pre).setPreEqAllChannelsTo(eq).build();
                processor=new DynamicsProcessing(0,session,config);
            }else{
                processor.setPreEqAllChannelsTo(eq);
                processor.setInputGainAllChannelsTo(pre);
            }
            if(processor.setEnabled(true)!=AudioEffect.SUCCESS)throw new IllegalStateException();
        }
        void close(){
            if(processor!=null){try{processor.release();}catch(RuntimeException ignored){}processor=null;}
        }
    }
    private TenBand processor;
    private boolean fallback;
    boolean apply(int session){
        // No DSP is allocated on the default playback path.
        if(!on("equalizer")){close();return true;}
        float pre=(float)(20*Math.log10(amp()/100d));
        if(android.os.Build.VERSION.SDK_INT>=28&&!fallback)try{
            if(processor==null)processor=new TenBand();
            processor.apply(session,pre);
            return true;
        }catch(RuntimeException refused){
            release();fallback=true;Journal.event("eq_adapted",1);
        }
        try{
            if(basic==null)basic=new Equalizer(0,session);
            short[] limits=basic.getBandLevelRange();int bands=basic.getNumberOfBands();
            if(bands<1)throw new IllegalStateException();
            for(short i=0;i<bands;i++){
                int level=Math.round(100*(pre+interpolate(basic.getCenterFreq(i)/1000f)));
                basic.setBandLevel(i,(short)Math.max(limits[0],Math.min(limits[1],level)));
            }
            if(basic.setEnabled(true)!=AudioEffect.SUCCESS)throw new IllegalStateException();
            return true;
        }catch(RuntimeException refused){close();return false;}
    }
    private static float interpolate(float frequency){
        if(frequency<=hz[0])return half(0)*.5f;
        for(int j=1;j<hz.length;j++){
            if(frequency>hz[j])continue;
            double f=Math.log(frequency/hz[j-1])/Math.log((double)hz[j]/hz[j-1]);
            return (float)((half(j-1)*(1-f)+half(j)*f)*.5);
        }
        return half(hz.length-1)*.5f;
    }
    private void release(){
        if(processor!=null){processor.close();processor=null;}
        if(basic!=null){try{basic.release();}catch(RuntimeException ignored){}basic=null;}
    }
    void close(){release();fallback=false;}
}
