package app.local.yandexmusicbld;

import android.media.*;
import android.net.Uri;
import java.io.*;
import java.util.concurrent.*;
import static app.local.yandexmusicbld.Core.*;

// Source binding and closing may block on a document provider or a socket.
// A player only joins the main-thread state machine after binding succeeded.
final class Deck {
    private static final ExecutorService opening=Executors.newFixedThreadPool(2);
    private static final ExecutorService closing=Executors.newSingleThreadExecutor();
    final Track track;
    final int epoch=Net.epoch;
    final String quality=get("quality");
    final Playback service;
    private volatile boolean closed;
    MediaPlayer media;
    StreamCache cache;
    boolean ready,local,buffering;
    int startAt,lastPosition,knownDuration;
    boolean retried;
    int routeAttempts;
    String label="",url="",medium="";
    int channels,bits;
    private AudioHeader metadata;
    boolean measured;
    private long openedAt,bufferAt;
    private VolumeShaper fade;
    private ToneControls tones;

    Deck(Playback service,Track track,int from){
        this.service=service;this.track=track;this.startAt=lastPosition=Math.max(0,from);
    }
    void open(String retry){
        openedAt=Journal.now();
        Runnable openSource=()->{
            MediaPlayer p=null;StreamCache data=null;
            try{
                if(closed)return;
                String source=retry,fmt=track.format;
                boolean saved=false;
                if(source==null){
                    File file=StreamCache.find(track);
                    String cmd=call("source","local",track.local()?1:0,"signed",Net.signed()?1:0,
                        "offline",get("offline"),"saved",Transfers.saved(track)?1:0,"cached",file!=null?1:0);
                    medium=cmd;
                    Journal.operation("audio_source",cmd,startAt);
                    switch(cmd){
                        case "document":source=track.source;saved=true;break;
                        case "offline":
                            source=Uri.fromFile(Transfers.file(track)).toString();
                            fmt=DownloadStore.label(Net.uid(),track.id);saved=true;break;
                        case "cache":
                            if(file==null)throw new IOException();
                            file.setLastModified(System.currentTimeMillis());
                            source=Uri.fromFile(file).toString();fmt=StreamCache.label(file);saved=true;break;
                        case "stream":
                            if(closed||epoch!=Net.epoch||on("offline"))throw new InterruptedIOException();
                            Net.Stream src=FirstWave.source(track,quality);source=src.url;fmt=src.label;
                            if(closed||epoch!=Net.epoch||on("offline"))throw new InterruptedIOException();
                            url=source;label=fmt;
                            data=StreamCache.open(track,src,quality);
                            break;
                        case "login":throw new Net.Status(401);
                        default:reject("Трек не скачан. Проверь офлайн-режим");return;
                    }
                }else fmt=label;
                if(closed||!track.local()&&(epoch!=Net.epoch||!saved&&on("offline")))throw new InterruptedIOException();
                p=new MediaPlayer();p.setAudioAttributes(service.attrs());
                p.setWakeMode(app,android.os.PowerManager.PARTIAL_WAKE_LOCK);
                if(source.startsWith("content:")){
                    try(android.content.res.AssetFileDescriptor fd=app.getContentResolver().openAssetFileDescriptor(Uri.parse(source),"r")){
                        if(fd==null)throw new IOException();
                        p.setDataSource(fd);
                    }
                }else if(source.startsWith("file:")){
                    String path=Uri.parse(source).getPath();
                    try{metadata=AudioHeader.inspect(new File(path));}catch(IOException ignored){}
                    p.setDataSource(path);
                }
                else if(data!=null)p.setDataSource(data);
                else p.setDataSource(Net.url(source).toString());
                MediaPlayer handle=p;StreamCache stream=data;String result=fmt,path=source;boolean fileSource=saved;
                Net.ui.post(()->bind(handle,stream,result,path,fileSource));
                p=null;data=null;
            }catch(Exception e){
                if(!closed)Journal.error("audio_open_error",medium,data!=null&&data.refusal()!=null?data.refusal():e,openedAt);
                if(data!=null&&data.refusal()!=null){reject(data.refusal().hint);return;}
                if(data!=null&&retry==null&&!closed&&!on("offline")){
                    String again=url;
                    if(!again.isEmpty()){open(again);return;}
                }
                reject(track.local()?"Нет доступа к файлу. Добавь его снова":Net.explain(e));
            }finally{
                if(p!=null)p.release();if(data!=null)data.close();
            }
        };
        if(track.local())opening.execute(openSource);
        else opening.execute(()->Net.run(epoch,openSource));
    }
    private void reject(String why){Net.ui.post(()->{if(!closed)service.deckError(this,why);});}
    private void bind(MediaPlayer handle,StreamCache stream,String result,String source,boolean cached){
        if(closed){dispose(handle,stream);return;}
        media=handle;appliedSpeed=100;cache=stream;label=result;url=source;local=cached;
        if(!track.local()&&(epoch!=Net.epoch||!cached&&on("offline"))){service.deckError(this,"Подключение изменилось");return;}
        try{
            media.setOnPreparedListener(p->{
                if(closed||p!=media)return;
                ready=true;identify();
                try{knownDuration=p.getDuration();}catch(IllegalStateException ignored){}
                Journal.operation("audio_ready",medium,knownDuration,Journal.span(openedAt)
                    .n("hz",metadata==null?0:metadata.hz).n("channels",channels).n("bits",bits)
                    .n("measured",measured?1:0).n("cache",cache!=null?1:0));
                service.prepared(this);
            });
            media.setOnCompletionListener(p->{if(!closed&&p==media)service.complete(this);});
            media.setOnErrorListener((p,what,extra)->{
                if(!closed&&p==media){
                    ready=false;
                    Journal.event("media_error",extra,Journal.span(openedAt).n("what",what).n("position",lastPosition));service.decoderError(this,what,extra);
                }
                return true;
            });
            media.setOnInfoListener((p,what,extra)->{
                if(closed||p!=media)return false;
                if(what==MediaPlayer.MEDIA_INFO_BUFFERING_START||what==MediaPlayer.MEDIA_INFO_BUFFERING_END){
                    buffering=what==MediaPlayer.MEDIA_INFO_BUFFERING_START;
                    if(buffering){bufferAt=Journal.now();Journal.event("buffer_start",lastPosition);}
                    else if(bufferAt>0){Journal.event("buffer_end",lastPosition,Journal.span(bufferAt));bufferAt=0;}
                    service.buffered(this);
                }
                return false;
            });
            media.setOnSeekCompleteListener(p->{if(!closed&&p==media)service.seekDone(this);});
            media.prepareAsync();
        }catch(Exception e){Journal.error("audio_prepare_error",medium,e,openedAt);service.deckError(this,"Не удалось открыть аудио");}
    }
    private void identify(){
        if(cache!=null)metadata=cache.audio();
        if(metadata!=null){
            label=metadata.describe(label);channels=metadata.channels;bits=metadata.bits;
            measured=!metadata.codec.isEmpty()&&label.startsWith(metadata.codec);
        }
        try{
            for(MediaPlayer.TrackInfo info:media.getTrackInfo()){
                if(info.getTrackType()!=MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO)continue;
                MediaFormat media=info.getFormat();
                if(media==null)continue;
                if(channels==0&&media.containsKey(MediaFormat.KEY_CHANNEL_COUNT))channels=media.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                if(media.containsKey(MediaFormat.KEY_MIME)){
                    String mime=media.getString(MediaFormat.KEY_MIME);
                    if(mime!=null){
                        String detected=mime.replace("audio/","").replace("mp4a-latm","AAC").replace("mpeg","MP3").toUpperCase(java.util.Locale.ROOT);
                        if(label.isEmpty())label=detected;
                        if(!detected.isEmpty()&&label.startsWith(detected))measured=true;
                    }
                }
                if(media.containsKey(MediaFormat.KEY_SAMPLE_RATE)&&!label.contains("кГц")){
                    int hz=media.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    if(hz>0)label+=(label.isEmpty()?"":" · ")+(hz%1000==0?String.valueOf(hz/1000):String.valueOf(hz/1000f).replace('.',','))+" кГц";
                }
                break;
            }
        }catch(Exception ignored){}
    }
    boolean effects(){
        if(!ready||!on("equalizer")){releaseEffects();return true;}
        if(tones==null)tones=new ToneControls();
        return tones.apply(media.getAudioSessionId());
    }
    private void releaseEffects(){
        if(tones!=null){tones.close();tones=null;}
    }
    int length(){
        return knownDuration>0?knownDuration:track.ms;
    }
    int position(){
        if(ready)try{int ms=media.getCurrentPosition();if(ms>=0)lastPosition=ms;}catch(Exception ignored){}
        return lastPosition;
    }
    void volume(float gain){
        if(ready)try{media.setVolume(gain,gain);}catch(IllegalStateException ignored){}
    }
    int appliedSpeed=100;
    void speed(int percent){
        // Applying PlaybackParams while paused also starts playback. Defer until resume.
        if(!ready||appliedSpeed==percent)return;
        media.setPlaybackParams(media.getPlaybackParams().setSpeed(percent/100f).setPitch(1f));
        appliedSpeed=percent;
    }
    void curve(int ms,boolean in){
        unshape();
        int count=Math.min(17,VolumeShaper.Configuration.getMaximumCurvePoints());
        if(count<2)throw new UnsupportedOperationException();
        float[] time=new float[count],gain=new float[count];
        for(int i=0;i<count;i++){
            time[i]=i/(float)(count-1);
            gain[i]=(float)Math.sin((in?time[i]:1-time[i])*Math.PI/2);
        }
        VolumeShaper.Configuration shape=new VolumeShaper.Configuration.Builder().setDuration(ms).setCurve(time,gain)
            .setInterpolatorType(VolumeShaper.Configuration.INTERPOLATOR_TYPE_LINEAR).build();
        fade=media.createVolumeShaper(shape);fade.apply(VolumeShaper.Operation.PLAY);
    }
    void unshape(){if(fade!=null){try{fade.close();}catch(Exception ignored){}fade=null;}}
    private static void dispose(MediaPlayer p,StreamCache data){
        if(data!=null)data.close();
        if(p==null)return;
        closing.execute(()->{try{p.release();}catch(Exception ignored){}});
    }
    void close(){
        if(closed)return;
        closed=true;
        if(ready)try{media.setVolume(0,0);if(media.isPlaying())media.pause();}catch(Exception ignored){}
        unshape();releaseEffects();ready=false;
        dispose(media,cache);media=null;cache=null;
    }
}
