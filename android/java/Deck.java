package app.local.yandexmusicbld;

import android.media.*;
import android.net.Uri;
import android.os.CancellationSignal;
import java.io.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import static app.local.yandexmusicbld.Core.*;

// Source binding and closing may block on a document provider or a socket.
// A player only joins the main-thread state machine after binding succeeded.
final class Deck {
    private static final ExecutorService opening=Workers.pool("open",2);
    // A provider can ignore cancellation or present offline files backed by
    // cloud storage. Never block network/downloaded tracks behind its IPC.
    private static final ExecutorService documents=Workers.pool("document",2);
    // A long account sync must not keep the current title waiting for
    // optional audio details. This one worker retires when it is idle.
    private static final ExecutorService signals=Workers.pool("signal",1);
    private static final ExecutorService closing=Workers.pool("close",1);
    private volatile CancellationSignal documentRequest;
    final Track track;
    final int flow=PlayTiming.flow();
    boolean reusedPrefix;
    long seekAt;
    final int epoch=Net.epoch;
    final String quality=get("quality");
    private final String owner=Net.uid();
    final Playback service;
    private volatile boolean closed;
    boolean opening(){return !closed&&!ready;}
    // A completed download may arrive before the lookup, during HTTP
    // headers, or while opening a cached copy. Only the main looper can
    // replace a deck, and never after Prepared has published it as ready.
    private final AtomicBoolean resolving=new AtomicBoolean();
    boolean redirectToDownload(){
        return opening()&&("cache".equals(medium)||!localOnly&&!local&&!directOnly&&
            (resolving.compareAndSet(true,false)||"stream".equals(medium)));
    }
    // A download can finish while this deck keeps playing from RAM. Use
    // it at the next explicit rewind, unless this deck already has every
    // byte on disk or is the direct fallback from a broken saved copy.
    Net.Stream restartFallback(){
        if(!ready||local||directOnly||epoch!=Net.epoch||!"stream".equals(medium)
                ||cache!=null&&(cache.published()||cache.usingDownload())||!url.startsWith("https://")||!Offline.saved(track)
                ||!quality.equals(get("quality"))||!owner.equals(Net.uid())||!Net.signed()
                ||Transfers.removing(owner,track))return null;
        return new Net.Stream(url,label,"");
    }
    private volatile MediaRequest openingRequest;
    private FirstWave.Link link;
    private AudioLead lead;
    private boolean prefixOnly;
    private volatile boolean localOnly;
    private volatile boolean speculative;
    void prime(boolean saved){
        speculative=!saved;
        localOnly=saved;
        open(null);
    }
    void claim(){
        speculative=false;
        localOnly=false;
        promote();
    }
    // The URL lookup can outlive Wi-Fi. The network callback is queued on
    // the main looper and may not have cancelled this decoder yet.
    private boolean deferForWifi(Net.Stream resolved,String direct){
        if(!speculative||!on("wifi")||Net.transport()==2)return false;
        Net.ui.post(()->{
            if(closed)return;
            if(speculative)service.prefetchBlocked(this);
            // Next won the race. Keep the resolved link and any parked
            // prefix, but still prefer a download that just completed.
            else open(direct,false,resolved);
        });
        return true;
    }
    private void lostLocalSource(){
        Net.ui.post(()->{
            if(closed)return;
            // A skip may have claimed this decoder while the disk was
            // checked. Only an explicit demand can now turn into a stream.
            if(!localOnly)open(null);
            else service.deckError(this,"Файл уже недоступен");
        });
    }
    boolean prefixOnly(){return prefixOnly;}
    boolean currentPrefix(){
        return !closed&&epoch==Net.epoch&&quality.equals(get("quality"))&&owner.equals(Net.uid())
            &&Net.signed()&&on("preload")&&!on("offline");
    }
    boolean hasPrefix(){return prefixOnly&&media==null&&lead!=null&&lead.hasPrefix()&&currentPrefix();}
    void prefetch(int budget){
        speculative=true;
        prefixOnly=true;
        lead=new AudioLead(track,quality,epoch,budget,flow);
    }
    void promote(){
        if(!prefixOnly||closed)return;
        prefixOnly=false;
        lead.demand();
        open(null);
    }
    int startupMs(){
        if(local||lead!=null)return 0;
        return (int)Math.min(25000,Journal.elapsed(openedAt));
    }
    MediaPlayer media;
    StreamCache cache;
    // The extractor can synchronously ask for bytes in setDataSource,
    // before bind() has published the player to the main looper.
    private volatile StreamCache openingStream;
    boolean ready,local,buffering,holdPrefetch;
    private boolean started;
    int startAt,lastPosition,knownDuration,seekRevision;
    boolean retried;
    // A stream retry may discover a new download. Keep its original URL
    // only until that file prepares, so a broken file costs no new lookup.
    volatile Net.Stream directFallback;
    private volatile boolean directOnly;
    int routeAttempts;
    String label="",url="";
    String pendingLabel="";
    // This immutable header and its label are published together on the UI
    // thread. Do not read the worker's metadata until the player is bound.
    AudioHeader pendingHeader;
    private void announce(String chosen,AudioHeader header){
        if(chosen==null||chosen.isEmpty()||chosen.startsWith("save:")||chosen.startsWith("Формат пока"))return;
        Net.ui.post(()->{
            if(closed||ready||epoch!=Net.epoch)return;
            if(pendingHeader==header&&chosen.equals(pendingLabel))return;
            pendingLabel=chosen;pendingHeader=header;
            service.sourceKnown(this);
        });
    }
    volatile String medium="";
    int channels,bits;
    private AudioHeader metadata;
    private long sizeBytes;
    boolean measured;
    private long openedAt,bufferAt;
    private long queuedMs,sourceMs,bindMs,publishMs,prepareAt;
    private VolumeShaper fade;
    private ToneControls tones;

    Deck(Playback service,Track track,int from){
        this.service=service;this.track=track;this.startAt=lastPosition=Math.max(0,from);
        link=FirstWave.take(track,quality);
    }
    void open(String retry){
        open(retry,false);
    }
    void open(String retry,boolean directOnly){
        open(retry,directOnly,null);
    }
    private void open(String retry,boolean directOnly,Net.Stream resolved){
        this.directOnly=directOnly;
        if(retry!=null&&!directOnly)directFallback=new Net.Stream(retry,label,"");
        openedAt=Journal.now();
        Runnable openSource=()->{
            MediaPlayer p=null;StreamCache data=null;
            try{
                if(closed)return;
                long begin=Journal.now();
                queuedMs=Math.max(0,begin-openedAt);
                String source=retry,fmt=track.format;
                boolean saved=false;
                if(source==null){
                    // Resolve by account and track ID even if the wave supplied a new
                    // Track object and the UI has not indexed the download yet.
                    resolving.set(true);
                    String download=Transfers.source(track);
                    boolean downloaded=download!=null;
                    File file=downloaded?null:StreamCache.find(track);
                    // A promotion between the two probes can make both miss.
                    if(!downloaded&&file==null&&on("musicCache")){download=Transfers.source(track);downloaded=download!=null;}
                    String cmd=call("source","local",track.local()?1:0,"signed",Net.signed()?1:0,
                        "offline",get("offline"),"saved",downloaded?1:0,"cached",file!=null?1:0);
                    medium=cmd;
                    if(!"stream".equals(cmd)&&!resolving.compareAndSet(true,false))return;
                    if(localOnly&&"stream".equals(cmd)){lostLocalSource();return;}
                    if(lead!=null&&!"stream".equals(cmd))lead.cancel();
                    Journal.operation("audio_source",cmd,startAt,new TraceLine().n("flow",flow).n("ms",Journal.elapsed(begin)));
                    switch(cmd){
                        case "document":source=track.source;saved=true;break;
                        case "offline":
                            source=download;
                            fmt="";saved=true;break;
                        case "cache":
                            if(file==null)throw new IOException();
                            file.setLastModified(System.currentTimeMillis());
                            source=Uri.fromFile(file).toString();fmt=StreamCache.label(file);saved=true;break;
                        case "stream":
                            if(closed||epoch!=Net.epoch||on("offline"))throw new InterruptedIOException();
                            if(deferForWifi(null,null))return;
                            long began=Journal.now();
                            Net.Stream src=lead==null?null:lead.take();
                            boolean reused=src!=null;
                            if(!reused)src=resolved;
                            File fallback=null;
                            if(src==null){
                                try{src=link==null?Net.source(track,quality):link.get();}
                                catch(Exception unavailable){
                                    if(closed||epoch!=Net.epoch||!resolving.get())return;
                                    fallback=StreamCache.networkCopy(track,owner,unavailable);
                                    if(fallback==null)throw unavailable;
                                }
                            }
                            if(!resolving.compareAndSet(true,false))return;
                            if(closed||epoch!=Net.epoch)return;
                            if(fallback!=null){
                                Journal.event("audio_cache_recovery",Journal.elapsed(began),new TraceLine().n("flow",flow));
                            }else{
                                if(resolved==null)Journal.event("stream_resolved_ms",Journal.elapsed(began),new TraceLine().n("flow",flow).n("lead",reused?1:0));
                                fallback=StreamCache.fallback(track,quality,src);
                            }
                            if(fallback!=null){
                                if(lead!=null)lead.cancel();
                                fallback.setLastModified(System.currentTimeMillis());
                                medium="cache";source=Uri.fromFile(fallback).toString();
                                fmt=StreamCache.label(fallback);saved=true;break;
                            }
                            source=src.url;fmt=src.label;
                            if(closed||epoch!=Net.epoch||on("offline"))throw new InterruptedIOException();
                            url=source;label=fmt;
                            if(deferForWifi(src,null))return;
                            announce(fmt,null);
                            long openingCache=Journal.now();
                            if(reused)data=lead.transfer();
                            if(data!=null){
                                reusedPrefix=true;
                                Journal.event("prefix_reused",1,new TraceLine().n("flow",flow));
                            }
                            else if(!reused||!lead.triedRange())data=StreamCache.playback(track,src,quality);
                            openingStream=data;
                            if(data!=null){
                                data.flow=flow;
                                Journal.event("stream_open_ms",Journal.elapsed(openingCache),new TraceLine().n("flow",flow)
                                    .n("length",data.getSize()).n("prefix",reusedPrefix?1:0));
                            }else{
                                Journal.event("stream_direct",Journal.elapsed(openingCache),new TraceLine().n("flow",flow).n("retry",0));
                            }
                            break;
                        case "login":throw new Net.Status(401);
                        default:reject("Трек не скачан. Проверь офлайн-режим");return;
                    }
                }else{
                    // Publish the in-flight stream before the disk probe:
                    // a completion racing the probe can still redirect it.
                    medium="stream";reusedPrefix=false;
                    String download=directOnly?null:Transfers.source(track);
                    if(download!=null){
                        source=download;
                        medium="offline";fmt="";saved=true;
                        Journal.operation("audio_source",medium,startAt,new TraceLine().n("flow",flow).n("ms",Journal.elapsed(begin)));
                    }else{
                        directFallback=null;
                        fmt=label;
                        Journal.event("stream_direct",Journal.elapsed(begin),new TraceLine().n("flow",flow).n("retry",1));
                    }
                }
                if(closed||!track.local()&&(epoch!=Net.epoch||!saved&&on("offline")))throw new InterruptedIOException();
                if(!saved&&data==null&&deferForWifi(null,source))return;
                sourceMs=Journal.elapsed(begin);
                long bindStart=Journal.now();
                p=new MediaPlayer();p.setAudioAttributes(service.attrs());
                p.setWakeMode(app,android.os.PowerManager.PARTIAL_WAKE_LOCK);
                if(source.startsWith("file:")){
                    RandomAccessFile input=null;
                    try{input=new RandomAccessFile(new File(Uri.parse(source).getPath()),"r");}
                    catch(FileNotFoundException missing){
                        if((!"cache".equals(medium)&&!"offline".equals(medium))||closed||epoch!=Net.epoch)throw missing;
                        // Promotion may have crossed both private and public storage.
                        source=Transfers.source(track);
                        if(source==null)throw missing;
                        medium="offline";fmt="";
                        if(source.startsWith("file:")){
                            try{input=new RandomAccessFile(new File(Uri.parse(source).getPath()),"r");}
                            catch(FileNotFoundException moved){
                                source=Transfers.source(track);
                                if(source==null||!source.startsWith("content:"))throw moved;
                            }
                        }
                    }
                    if(input!=null)try(RandomAccessFile opened=input){
                        sizeBytes=opened.length();
                        try{metadata=AudioHeader.inspect(opened);}catch(IOException ignored){}
                        if(metadata!=null)announce(metadata.describe(fmt),metadata);
                        if(metadata==null||!"FLAC".equals(metadata.codec)||!"m4a".equals(metadata.suffix)
                                ||!FlacFile.bind(p,opened.getFD(),0,sizeBytes))p.setDataSource(opened.getFD());
                    }
                }
                if("offline".equals(medium)&&metadata==null)fmt=DownloadStore.label(Net.uid(),track.id);
                if(source.startsWith("content:")){
                    CancellationSignal request=new CancellationSignal();
                    documentRequest=request;
                    long documentAt=Journal.now();
                    try{
                        if(closed)throw new InterruptedIOException();
                        try(android.content.res.AssetFileDescriptor fd=app.getContentResolver().openAssetFileDescriptor(Uri.parse(source),"r",request)){
                            if(closed)throw new InterruptedIOException();
                            if(fd==null)throw new IOException();
                            sizeBytes=fd.getLength();
                            Journal.event("document_open_ms",Journal.elapsed(documentAt),new TraceLine().n("flow",flow));
                            metadata=FlacFile.inspect(fd.getFileDescriptor(),fd.getStartOffset(),sizeBytes);
                            if(metadata!=null)fmt=metadata.describe(fmt);
                            announce(fmt,metadata);
                            if(!fmt.startsWith("FLAC")||!FlacFile.bind(p,fd.getFileDescriptor(),fd.getStartOffset(),sizeBytes))
                                p.setDataSource(fd);
                        }
                    }finally{documentRequest=null;}
                }
                else if(data!=null){
                    sizeBytes=data.getSize();
                    MediaDataSource decoder=data.decoder();
                    AudioHeader header=data.audio();
                    if(header!=null)announce(header.describe(fmt),header);
                    p.setDataSource(decoder);
                }
                else if(!source.startsWith("file:"))p.setDataSource(Net.url(source).toString());
                MediaPlayer handle=p;StreamCache stream=data;String result=fmt,path=source;boolean fileSource=saved;
                bindMs=Journal.elapsed(bindStart);
                if(!saved&&data==null)Journal.event("stream_open_ms",bindMs,new TraceLine().n("flow",flow).n("direct",1).n("prefix",0));
                if(closed||!track.local()&&(epoch!=Net.epoch||!saved&&on("offline")))throw new InterruptedIOException();
                // Decoding may begin while the notification, queue and
                // cover are being published. Playback still starts on the
                // main looper only after focus and selection are verified.
                PendingEvents events=new PendingEvents();
                prepare(handle,events);
                publishMs=Journal.now();
                Net.ui.post(()->bind(handle,stream,result,path,fileSource,events));
                p=null;data=null;
            }catch(Exception e){
                if(!closed)Journal.error("audio_open_error",medium,data!=null&&data.refusal()!=null?data.refusal():e,openedAt,flow);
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
        if(track.local())documents.execute(openSource);
        else{
            // A claimed lookup can restart while the first worker unwinds.
            // Its finally block must not detach the new worker's socket.
            MediaRequest request=new MediaRequest();
            openingRequest=request;
            opening.execute(()->Net.run(epoch,()->request.run(openSource)));
        }
    }
    private void reject(String why){Net.ui.post(()->{if(!closed)service.deckError(this,why);});}
    void completed(MediaPlayer player){
        if(closed||player!=media)return;
        // Previous may have restarted this same player while its old
        // completion waited on the looper. The rewind owns it until
        // SeekComplete. Do not advance or lose the pending pause.
        if(seekAt>0&&lastPosition==0)return;
        started=false;service.complete(this);
    }
    // Deck creation runs on our non-looper executor. MediaPlayer delivers
    // callbacks on Android's main looper. A very fast local source can
    // report Prepared before the worker hands over ownership. Queue only
    // those early callbacks, in order, and ignore them after a skip.
    private void prepare(MediaPlayer handle,PendingEvents events) throws IOException {
        handle.setOnPreparedListener(p->events.deliver(()->prepared(p)));
        handle.setOnCompletionListener(p->events.deliver(()->completed(p)));
        handle.setOnErrorListener((p,what,extra)->{
            events.deliver(()->{
                if(closed||p!=media)return;
                started=ready=false;
                Journal.event("media_error",extra,Journal.span(openedAt).n("flow",flow).n("what",what).n("position",lastPosition));
                service.decoderError(this,what,extra);
            });
            return true;
        });
        handle.setOnInfoListener((p,what,extra)->{
            if(what==MediaPlayer.MEDIA_INFO_BUFFERING_START||what==MediaPlayer.MEDIA_INFO_BUFFERING_END){
                events.deliver(()->{
                    if(closed||p!=media)return;
                    buffering=what==MediaPlayer.MEDIA_INFO_BUFFERING_START;
                    if(buffering){bufferAt=Journal.now();Journal.event("buffer_start",lastPosition,new TraceLine().n("flow",flow));}
                    else if(bufferAt>0){
                        TraceLine info=Journal.span(bufferAt).n("flow",flow);
                        Journal.event("buffer_end",lastPosition,info);
                        if(Journal.elapsed(bufferAt)>750)Journal.event("buffer_slow",Journal.elapsed(bufferAt),info);
                        bufferAt=0;
                    }
                    service.buffered(this);
                });
            }
            return false;
        });
        handle.setOnSeekCompleteListener(p->events.deliver(()->{
            if(!closed&&p==media)service.seekDone(this);
        }));
        prepareAt=Journal.now();
        handle.prepareAsync();
    }
    private void bind(MediaPlayer handle,StreamCache stream,String result,String source,boolean cached,PendingEvents events){
        Artwork.audioOpened(this);
        if(closed){events.discard();dispose(handle,stream);return;}
        if(link!=null){link.cancel();link=null;}
        publishMs=Journal.elapsed(publishMs);
        media=handle;appliedSpeed=100;appliedVolume=-1;cache=stream;openingStream=null;label=result;url=source;local=cached;
        if(!track.local()&&(epoch!=Net.epoch||!cached&&on("offline"))){
            events.discard();service.deckError(this,"Подключение изменилось");return;
        }
        events.attach();
    }
    private void prepared(MediaPlayer p){
        if(closed||p!=media)return;
        directFallback=null;
        ready=true;
        long prepareMs=Journal.elapsed(prepareAt);
        try{knownDuration=p.getDuration();}catch(IllegalStateException ignored){}
        identify();
        averageBitrate();
        Journal.operation("audio_ready",medium,knownDuration,Journal.span(openedAt).n("flow",flow)
            .n("queue_ms",queuedMs).n("source_ms",sourceMs).n("bind_ms",bindMs)
            .n("dispatch_ms",publishMs).n("prepare_ms",prepareMs)
            .n("hz",metadata==null?0:metadata.hz).n("channels",channels).n("bits",bits)
            .n("measured",measured?1:0).n("cache",cache!=null&&cache.persistent()?1:0)
            .n("memory_stream",cache!=null&&!cache.persistent()?1:0));
        service.prepared(this);
        if(service.ownsSignal(this))traceFormat(true);
    }
    private String loggedCodec="";
    void traceFormat(boolean ready){
        if(!Journal.enabled())return;
        String fmt=ready?label:pendingLabel;
        int split=fmt.indexOf(" · ");
        String codec=split<0?fmt:fmt.substring(0,split);
        if(!codec.isEmpty()&&loggedCodec.equals(codec))return;
        loggedCodec=codec;
        AudioHeader early=ready?null:pendingHeader;
        Journal.audioFormat(fmt,Journal.elapsed(openedAt),flow,early==null?bits:early.bits,early==null?channels:early.channels,ready);
    }
    private void averageBitrate(){
        // File size includes container overhead. Label it as an estimate.
        int duration=length();
        if(sizeBytes>0&&duration>0&&!label.isEmpty()&&!label.contains("кбит/с")){
            long average=Math.round(8.0*sizeBytes/duration);
            if(average>0&&average<=50000)label+=" · ≈ "+average+" кбит/с";
        }
    }
    private void applyHeader(AudioHeader header){
        metadata=header;
        label=header.describe(label);
        if(header.channels>0)channels=header.channels;
        if(header.bits>0)bits=header.bits;
        measured|=!header.codec.isEmpty()&&label.startsWith(header.codec);
    }
    private MediaRequest signalRequest;
    void completeSignal(){
        if(signalRequest!=null||closed||!ready||local||!"stream".equals(medium)||!url.startsWith("https://"))return;
        if(label.contains("кГц")&&channels>0&&(!label.startsWith("FLAC")||bits>0))return;
        if(on("offline")||epoch!=Net.epoch)return;
        // The player has already started. Do not query speculative next tracks.
        signalRequest=new MediaRequest();
        final String link=url;
        final StreamCache buffered=cache;
        MediaRequest request=signalRequest;
        signals.execute(()->Net.run(epoch,()->request.run(()->{
            try{
                SignalProbe probe=new SignalProbe(link,buffered,()->!closed&&Net.epoch==epoch);
                AudioHeader data=probe.read();
                Net.ui.post(()->{
                    if(closed||!ready||epoch!=Net.epoch||on("offline")||!service.ownsSignal(this))return;
                    if(data.hz>0||data.bits>0||data.channels>0)applyHeader(data);
                    if(sizeBytes<=0)sizeBytes=probe.size;
                    averageBitrate();
                    Journal.operation("audio_header",medium,data.hz,new TraceLine().n("bits",bits).n("channels",channels)
                        .n("flow",flow).n("buffered",buffered!=null?1:0));
                    service.signalChanged(this);
                });
            }catch(Exception unavailable){
                // Optional detail. Failure must not pause or replace the stream.
                if(!closed&&Net.epoch==epoch)Journal.event("audio_header_miss",0);
            }
        })));
    }
    private void identify(){
        if(cache!=null)metadata=cache.audio();
        if(metadata!=null)applyHeader(metadata);
        // A decoded header plus a known rate already contains every field
        // used below. Avoid a synchronous trip to the media service before
        // start(). Keep the platform fallback for incomplete containers.
        if(metadata!=null&&metadata.hz>0&&channels>0&&measured&&label.contains("кбит/с"))return;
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
                if(!label.isEmpty()&&!label.contains("кбит/с")&&media.containsKey(MediaFormat.KEY_BIT_RATE)){
                    int rate=media.getInteger(MediaFormat.KEY_BIT_RATE);
                    if(rate>=1000&&rate<=50000000)label+=" · "+Math.round(rate/1000f)+" кбит/с";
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
    private long positionAt=-1;
    void resetClock(){positionAt=-1;}
    void start(){
        media.start();
        if(cache!=null)cache.markStarted();
        started=true;resetClock();
    }
    void pause(){
        // A sleep deadline can expire after Prepared, before the first
        // start. Pausing an unstarted decoder puts it in the error state.
        if(started)media.pause();
        started=false;resetClock();
    }
    int position(){
        if(!ready)return lastPosition;
        // Transport, notification, journal and session routinely ask in
        // the same frame. Share one sample, never across a seek/pause.
        long now=android.os.SystemClock.uptimeMillis();
        if(positionAt<0||now-positionAt>=24){
            try{
                int ms=media.getCurrentPosition();
                // A slow Binder round-trip can exceed the entire sampling
                // window. Share the result from when it actually arrived.
                if(ms>=0){lastPosition=ms;positionAt=android.os.SystemClock.uptimeMillis();}
            }catch(IllegalStateException ignored){}
        }
        return lastPosition;
    }
    // Focus, resume, seek and overlap cleanup often request the same gain.
    // Remember only calls that reached this player. The volume shaper
    // multiplies that gain independently during a crossfade.
    private float appliedVolume=-1;
    void volume(float gain){
        if(!ready||appliedVolume==gain)return;
        try{media.setVolume(gain,gain);appliedVolume=gain;}catch(IllegalStateException ignored){}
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
        if(bufferAt>0)Journal.event("buffer_interrupted",Journal.elapsed(bufferAt),new TraceLine().n("flow",flow));
        Artwork.audioOpened(this);
        MediaRequest binding=openingRequest;
        if(binding!=null)binding.cancel();
        CancellationSignal request=documentRequest;
        if(request!=null)closing.execute(()->{
            try{request.cancel();}catch(RuntimeException ignored){}
        });
        StreamCache pending=openingStream;
        if(pending!=null)pending.close();
        if(signalRequest!=null)signalRequest.cancel();
        if(link!=null)link.cancel();
        if(lead!=null)lead.cancel();
        // Unplayed preloads and paused/completed decks are silent. Only
        // silence a started deck here, before asynchronous release. An
        // isPlaying() round trip can race an earlier start or buffering.
        if(ready&&started){
            volume(0f);
            try{pause();}catch(IllegalStateException ignored){}
        }
        unshape();releaseEffects();ready=false;
        dispose(media,cache);media=null;cache=null;
    }
}
