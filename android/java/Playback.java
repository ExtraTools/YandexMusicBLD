package app.local.yandexmusicbld;

import android.app.*;
import android.content.*;
import android.media.*;
import android.media.session.*;
import android.os.*;
import java.util.StringJoiner;
import static app.local.yandexmusicbld.Core.*;

public final class Playback extends Service {
    static Playback self;
    static String error="",actualFormat="";
    static long sleepAt;
    static boolean sleepEnd;
    static boolean playing(){return self!=null&&self.wants;}
    static int visualSpeed(){
        return playing()&&!waiting()&&self.front.track==current()?self.front.appliedSpeed:0;
    }
    static boolean waiting(){return self==null||!self.ready()||self.seeking||self.front.buffering;}
    static boolean opening(Track t){
        return self!=null&&self.front!=null&&self.front.track==t&&self.front.opening();
    }
    // The currently selected item can be visible without a running service
    // after process restoration. Keep explicit seeks in memory even if the
    // user opted out of saving progress across launches.
    private static Track stagedTrack;
    private static long stagedRevision;
    private static int stagedIndex,stagedPosition;
    private static boolean staged(){
        return stagedTrack!=null&&stagedTrack==current()&&stagedRevision==playRevision&&stagedIndex==index;
    }
    static void discardSeek(){stagedTrack=null;}
    static int elapsed(){
        if(staged())return stagedPosition;
        if(self!=null&&self.front!=null&&self.front.track==current())
            return self.seeking?self.front.lastPosition:self.front.position();
        return on("resume")?number("elapsed",0):0;
    }
    static int duration(){
        if(self!=null&&self.front!=null&&self.front.track==current())return self.front.length();
        return current()==null?0:current().ms;
    }
    static void seek(int to){
        FirstWave.cancelRequested();
        Deck d=self==null?null:self.front;
        String decision=call("seek","selected",current()==null?0:1,"target",Math.max(0,to),
            "duration",duration(),"stale",d!=null&&d.track!=current()?1:0,"bound",d==null?0:1,
            "ready",d!=null&&d.ready?1:0,"pendingRadio",self!=null&&self.waitingMore?1:0);
        if(decision.isEmpty())return;
        previewRevision=-1; // Scrubbing opts into the complete track.
        int target=Integer.parseInt(decision.substring(decision.indexOf('\t')+1));
        Journal.event("seek",target,new TraceLine().n("duration",duration()).n("ready",d!=null&&d.ready?1:0));
        if(decision.startsWith("remember\t")){
            stagedTrack=current();stagedRevision=playRevision;stagedIndex=index;stagedPosition=target;
            if(on("resume"))put("elapsed",String.valueOf(target));
            if(self==null)updateTransport();else self.progressChanged();
            return;
        }
        if(decision.startsWith("prepare\t")){
            self.front.startAt=self.front.lastPosition=target;
            if(on("resume"))put("elapsed",String.valueOf(target));
            self.progressChanged();return;
        }
        // The same song and queue still own any pending prefix or decoder.
        // Recompute the transition time after seek without fetching it again.
        self.h.removeCallbacks(self.prime);self.endOverlap();self.seeking=true;
        d.seekAt=Journal.now();
        try{
            self.front.media.seekTo(target,MediaPlayer.SEEK_CLOSEST_SYNC);
            self.front.lastPosition=target;
            // A paused decoder has no periodic checkpoint. Persist an
            // accepted scrub immediately, even if the process dies paused.
            if(on("resume"))put("elapsed",String.valueOf(target));
            if(self.listen!=null)self.listen.seek(target);
        }catch(IllegalStateException ex){self.seeking=false;d.seekAt=0;self.considerNext();Journal.error("seek_error",ex);}
        self.progressChanged();
    }
    static void timer(int mins){
        Journal.event("timer_minutes",mins);
        boolean atEnd=sleepEnd;
        sleepEnd=mins<0;
        sleepAt=mins<=0?0:SystemClock.elapsedRealtime()+mins*60000L;
        if(self!=null){
            self.schedule();
            if(atEnd!=sleepEnd)self.replan();
            else self.considerNext();
        }
        updateTransport();
    }
    private Deck front,next,tail;
    private long activeRevision;
    static Deck audible(){return visualSpeed()>0?self.front:null;}
    private WaveBatch continuation;
    // Android may reclaim a paused playback service while the track sheet is
    // open. Retain the last measurement only for this exact queue selection.
    // No URI, player, media bytes, login or Activity is kept alive.
    private static final class Measurement{
        final java.lang.ref.WeakReference<Track> owner;
        final int channels,bits,epoch;
        final long revision;
        final String label,medium;
        Measurement(Deck d){
            owner=new java.lang.ref.WeakReference<>(d.track);
            label=d.label;medium=d.medium;channels=d.channels;bits=d.bits;
            epoch=d.epoch;revision=playRevision;
        }
        boolean applies(Track t){
            return owner.get()==t&&current()==t&&revision==playRevision&&epoch==Net.epoch;
        }
    }
    private static Measurement measurement;
    static void remember(Deck d){measurement=d!=null&&d.measured?new Measurement(d):null;}
    static String formatFor(Track t){
        if(t==null)return "";
        if(self!=null&&self.front!=null&&self.front.track==t&&!actualFormat.isEmpty())return actualFormat;
        Measurement info=measurement;
        return info!=null&&info.applies(t)?info.label:t.format;
    }
    static String speedLabel(){
        int value=number("speed",100);
        int fraction=Math.abs(value%100);
        return (value<0?"-":"")+Math.abs(value/100)+","+(fraction<10?"0":"")+fraction+"×";
    }
    static String signal(Track t){return signal(t,false);}
    static String signal(Track t,boolean panel){return signal(t,panel?"signalCard":"signal");}
    static String signal(Track t,String layout){
        return signal(t,layout,self==null?null:self.front);
    }
    static String signal(Track t,String layout,Deck source){
        boolean selected=source!=null&&source.track==t&&source.epoch==Net.epoch;
        boolean actual=selected&&source.ready;
        boolean waiting=selected&&source.opening();
        boolean opening=waiting&&!source.pendingLabel.isEmpty();
        AudioHeader header=opening?source.pendingHeader:null;
        // An output restart temporarily detaches the decoder. Reuse an
        // observation only until that exact selection announces a new source.
        Measurement info=measurement;
        boolean retry=waiting&&source.routeAttempts>0&&!opening;
        boolean last=(source==null||retry)&&info!=null&&info.applies(t);
        boolean observed=last||actual&&source.measured||header!=null&&!header.codec.isEmpty()&&source.pendingLabel.startsWith(header.codec);
        int channels=actual?source.channels:header!=null?header.channels:last?info.channels:0;
        int bits=actual?source.bits:header!=null?header.bits:last?info.bits:0;
        return call(layout,"observed",observed?1:0,"actual",actual?1:0,
            "format",actual?source.label:opening?source.pendingLabel:last?info.label:t.format,"medium",actual||opening?source.medium:last?info.medium:t.local()?"document":"",
            "channels",channels,"bits",bits,"equalizer",get("equalizer"),"speed",get("speed"),
            "speedLabel",speedLabel());
    }
    private Listening listen;
    private MediaSession session;
    private final SessionQueue mediaQueue=new SessionQueue();
    MediaSession.Token controllerToken(){return session.getSessionToken();}
    private PendingIntent openPlayer;
    // These six actions belong to one service and contain no song data.
    // Rebuilding a card for artwork or play/pause needs no new Binder calls
    // to register their PendingIntents. A new service gets a fresh noticeId.
    private final PendingIntent[] controls=new PendingIntent[7];
    // SystemUI keys its media controls by notification id. Removing a card
    // can asynchronously stop a new session if it reuses that key.
    static final String SELECTION="selectionRevision";
    static final String FOREGROUND_START="foregroundStart";
    private static final String NOTICE="playbackNotice";
    private boolean foregroundDue;
    private int noticeId,previousNotice;
    private Track publishedTrack;
    private android.graphics.Bitmap publishedArt;
    private int publishedLength=-1,publishedIndex=-1,publishedCount=-1;
    private boolean publishedWants,publishedLiked,publishedOnline,foreground;
    private Track artworkFor;
    private android.graphics.Bitmap artwork;
    private boolean artworkEnabled;
    private void updateArtwork(Track t){
        boolean allowed=Artwork.visible();
        if(t==artworkFor&&artworkEnabled==allowed)return;
        artworkFor=t;artworkEnabled=allowed;artwork=null;
        if(!allowed)return;
        Artwork.obtain(t,207,bitmap->{
            if(released||!artworkEnabled||current()!=t||artworkFor!=t)return;
            artwork=bitmap;
            // A memory hit happens synchronously inside publish(). Let the
            // in-progress publication carry the image in that case.
            h.post(()->{if(!released&&artworkFor==t&&current()==t&&publishedArt!=artwork)publish(false);});
        });
    }
    private AudioFocusRequest focus;
    private AudioManager manager;
    private static final String FOCUS_ERROR="Звук занят другим приложением";
    private boolean focusHeld;
    private boolean wants,regain,seeking,waitingMore,duck,released,failedPrime;
    private int generation;
    private final Handler h=new Handler(Looper.getMainLooper());
    static final String ISSUED="issuedElapsed";
    private final PlayTiming timing=new PlayTiming(h);
    private final Runnable alarm=()->{sleepAt=0;pause();};
    private final Runnable prime=this::considerNext;
    // Keep an actual buffer underrun separate from a temporary network rule.
    // A user allowing mobile data, or Wi-Fi returning, can retry immediately.
    private android.net.ConnectivityManager.NetworkCallback prefetchObserver;
    private int lastNetwork=-1;
    private int prefetchNetwork(){
        if(prefetchObserver==null){
            android.net.ConnectivityManager cm=getSystemService(android.net.ConnectivityManager.class);
            if(cm!=null){
                prefetchObserver=new android.net.ConnectivityManager.NetworkCallback(){
                    private void update(){
                        if(released||prefetchObserver!=this)return;
                        int network=Net.prefetchTransport();
                        if(network==lastNetwork)return;
                        lastNetwork=network;
                        networkChanged(network);
                    }
                    @Override public void onAvailable(android.net.Network n){update();}
                    @Override public void onLost(android.net.Network n){update();}
                    @Override public void onCapabilitiesChanged(android.net.Network n,android.net.NetworkCapabilities c){
                        int cost=PrefetchNetwork.of(c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET),
                            c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI),
                            c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED));
                        // Most callbacks are signal-strength changes. Only
                        // recheck the active transport on a policy boundary.
                        if(cost!=lastNetwork)update();
                    }
                };
                try{cm.registerDefaultNetworkCallback(prefetchObserver,h);}
                catch(RuntimeException denied){prefetchObserver=null;}
            }
        }
        return lastNetwork=Net.prefetchTransport();
    }
    private static boolean allowedNetwork(int network){
        return PrefetchNetwork.allowed(network,on("wifi"));
    }
    void networkChanged(int network){
        if(released||waitingMore||!ready()||!on("preload")||on("offline"))return;
        if(!allowedNetwork(network)){
            // A completed prefix has closed its socket and owns no decoder.
            // Keep it through a temporary loss of Wi-Fi, but cancel pending
            // network work even if the download index changed in the meantime.
            if(next!=null&&!next.local&&!next.track.local()
                    &&(next.prefixOnly()?!next.hasPrefix():!Offline.localSource(next.track))){
                next.close();next=null;
            }
            if(continuation!=null&&continuation.refusal==null){
                continuation.request.cancel();continuation=null;
            }
        }
        // Never restart the playing source, discard a saved track, or
        // override a server refusal just because connectivity changed.
        considerNext();
    }
    private int prepareCost;
    private Deck pendingReplay;
    private final Runnable reopen=this::reopenPending;
    private void reopenPending(){
        Deck d=pendingReplay;
        if(d==null||released||!wants||front!=d||current()!=d.track)return;
        pendingReplay=null;h.removeCallbacks(reopen);
        d.open(null);
    }
    int lastOverlapMs;
    private long manualStart=-1;
    private final Runnable manualFade=new Runnable(){
        public void run(){
            if(front==null||tail==null||manualStart<0||lastOverlapMs<=0)return;
            double f=Math.min(1,(SystemClock.uptimeMillis()-manualStart)/(double)lastOverlapMs);
            float gain=duck?.25f:1f;
            front.volume((float)Math.sin(f*Math.PI*.5)*gain);
            tail.volume((float)Math.cos(f*Math.PI*.5)*gain);
            if(f<1)h.postDelayed(this,34);
        }
    };
    private long overlapAt;
    private final Runnable fadeComplete=this::finishOverlap;
    private long monitoredAt;
    private final Runnable checkpoint=new Runnable(){public void run(){
        if(ready()&&wants){
            // Settings can change mid-track. Keep the next check armed,
            // but skip the media clock query when nobody uses its result.
            boolean save=on("resume");
            if(save||listen!=null||Journal.enabled()){
                int pos=elapsed();
                if(save)put("elapsed",String.valueOf(pos));
                if(listen!=null)listen.interval(pos);
                if(Journal.elapsed(monitoredAt)>=60000){monitoredAt=Journal.now();Journal.resources("playback_position",pos);}
            }
            h.postDelayed(this,15000);
        }
    }};
    // The paused notification can be the first entry point into a fresh
    // process. Preserve command order while the queue is loading, without
    // making the main looper wait for disk or a large library.
    private final java.util.ArrayDeque<Runnable> deferred=new java.util.ArrayDeque<>();
    private final Runnable libraryReady=()->{
        if(released||self!=this)return;
        Journal.resources("player_start",queue.size());
        while(!deferred.isEmpty())deferred.removeFirst().run();
    };
    // Some USB/Bluetooth drivers remove a preferred route without sending
    // ACTION_AUDIO_BECOMING_NOISY. Keep the loudspeaker silent until Play.
    private final AudioDeviceCallback outputs=new AudioDeviceCallback(){
        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed){
            if(!released&&Devices.removed(removed))routeLost();
        }
    };
    private void routeLost(){
        Journal.event("preferred_output_lost",1);
        Devices.resetRoute();
        pause();route();
        error="Устройство отключено. Нажми воспроизведение для системного выхода";
        updateTransport();
    }
    private final BroadcastReceiver unplug=new BroadcastReceiver(){
        public void onReceive(Context c,Intent i){
            Journal.event("audio_unplug",1);
            if(!Startup.ready){deferred.clear();stopSelf();return;}
            pause();
        }
    };
    public IBinder onBind(Intent intent){return null;}
    boolean ready(){return front!=null&&front.ready;}
    int speed(){return Math.max(50,Math.min(200,number("speed",100)));}
    public void onCreate(){
        super.onCreate();boot(this);self=this;Startup.after(libraryReady);
        NotificationManager notifications=getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel("music","Плеер",NotificationManager.IMPORTANCE_LOW));
        previousNotice=number(NOTICE,0);
        noticeId=0x01000000|((previousNotice+1)&0x00ffffff);
        put(NOTICE,Integer.toString(noticeId));
        // A detached, paused card can outlive a killed process.
        if((previousNotice&0xff000000)==0x01000000)notifications.cancel(previousNotice);
        session=new MediaSession(this,"BLD");
        openPlayer=PendingIntent.getActivity(this,0,new Intent(this,Main.class).setAction("player"),PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
        session.setSessionActivity(openPlayer);
        session.setQueueTitle("Очередь");
        session.setCallback(new MediaSession.Callback(){
            public void onPlay(){resume();}
            public void onPause(){pause();}
            public void onSkipToNext(){step("next");}
            public void onSkipToPrevious(){step("prev");}
            public void onSeekTo(long p){seek((int)Math.max(0,Math.min(p,Integer.MAX_VALUE)));}
            public void onPlayFromMediaId(String mediaId,Bundle extras){
                // Only ids already issued by this session. No URI input.
                if(mediaId==null||mediaId.isEmpty()||mediaId.length()>19)return;
                try{
                    long id=Long.parseLong(mediaId);
                    if(id>0&&Long.toString(id).equals(mediaId))onSkipToQueueItem(id);
                }catch(NumberFormatException ignored){}
            }
            public void onSkipToQueueItem(long id){
                if(released)return;
                int target=mediaQueue.resolve(id);
                if(target<0)return;
                if(target==index){timing.request("restart",Journal.now());restartTrack();return;}
                timing.request("select",Journal.now());
                discardSeek();index=target;playRevision++;loadTrack(0);
            }
            public void onFastForward(){chapter("forward");}
            public void onRewind(){chapter("rewind");}
            public void onSetPlaybackSpeed(float value){
                if(released||!Float.isFinite(value)||value<.5f||value>2f)return;
                String picked=call("mediaCommand","action","speed","percent",Math.round(value*100));
                if(picked.isEmpty()||picked.equals(get("speed")))return;
                put("speed",picked);tempo();
            }
            public void onCustomAction(String verb,Bundle extras){
                if("bld.like".equals(verb)||"bld.hide".equals(verb))Reactions.toggle(current(),"bld.hide".equals(verb));
            }
            public void onStop(){
                if(released||self!=Playback.this)return;
                Journal.event("session_stop",wants?1:0);stopSelf();
            }
        });
        manager=getSystemService(AudioManager.class);
        manager.registerAudioDeviceCallback(outputs,h);
        focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs()).setOnAudioFocusChangeListener(this::focusChanged).build();
        registerReceiver(unplug,new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        schedule();
    }
    // A navigation prompt or a short call should not demote a playing
    // service. Android may forbid promoting it again with the screen off.
    // After a prolonged interruption leave it paused until an explicit play.
    private final Runnable finishInterruption=()->{
        if(!released&&regain&&!wants)pause();
    };
    void focusChanged(int change){
        if(released)return;
        Journal.event("audio_focus",change);
        if(change==AudioManager.AUDIOFOCUS_GAIN){
            // A transient interruption must not resume past a sleep deadline.
            if(regain&&sleepAt>0&&!schedule(true))return;
            // GAIN is already a grant. A second request here can be denied
            // by Android's background rules, especially after a long call.
            focusHeld=wants||regain;
            duck=false;gain();
            if(regain){timing.request("gain",Journal.now());resume();}
        }else if(change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK){
            duck=true;gain();
        }else if(change==AudioManager.AUDIOFOCUS_LOSS_TRANSIENT){
            focusHeld=false;
            if(wants)pause(false);
        }else pause();
    }
    private void abandonFocus(){
        focusHeld=false;
        manager.abandonAudioFocusRequest(focus);
    }
    void focusDenied(){
        // A temporary refusal does not invalidate the decoder or its URL.
        // Leave the prepared player, current position and cached bytes intact.
        timing.stop();
        focusHeld=regain=wants=false;
        h.removeCallbacks(checkpoint);h.removeCallbacks(prime);
        error=FOCUS_ERROR;
        signalRevision++;
        Journal.event("audio_focus_blocked",1,new TraceLine().n("retained",ready()?1:0));
        state();
    }
    static void syncSleepTimer(){
        if(sleepAt<=0)return;
        if(self!=null)self.schedule();
        else if(sleepAt<=SystemClock.elapsedRealtime())sleepAt=0;
    }
    void schedule(){schedule(wants||regain);}
    // Handler delays use uptime, which stops in deep sleep. Re-arm from
    // elapsed time on return and before playback, without waking the device.
    // An expired deadline stops an existing session, never a new Play from pause.
    private boolean schedule(boolean enforce){
        h.removeCallbacks(alarm);
        if(sleepAt<=0)return true;
        long remaining=sleepAt-SystemClock.elapsedRealtime();
        if(remaining>0)h.postDelayed(alarm,remaining);
        else if(enforce){alarm.run();return false;}
        else sleepAt=0;
        return true;
    }
    AudioAttributes attrs(){
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
    }
    private void chapter(String command){
        Track t=current();if(released||t==null)return;
        String pos=call("mediaCommand","action",command,"spoken",t.spoken()?1:0,"position",elapsed(),"duration",duration());
        if(!pos.isEmpty())seek(Integer.parseInt(pos));
    }
    private void gain(){
        // A software fade owns both gains, including the first resume and
        // any duck / focus changes. Never briefly set both decks to 100%.
        if(manualStart>=0&&tail!=null){
            h.removeCallbacks(manualFade);manualFade.run();return;
        }
        float value=duck?.25f:1f;
        if(front!=null)front.volume(value);
        if(tail!=null)tail.volume(value);
    }
    boolean route(){
        try{
            if(ready()&&!Devices.route(front.media))return false;
            if(tail!=null&&!Devices.route(tail.media))finishOverlap();
            return true;
        }catch(Exception ignored){return false;}
    }
    void applyFx(){
        if(front!=null&&!front.effects()){
            put("equalizer","0");error="Устройство не поддерживает эквалайзер";update();
        }
        if(tail!=null)tail.effects();
    }
    void tempo(){
        if(ready()&&wants){
            try{front.speed(speed());}
            catch(Exception e){Journal.error("speed_error",e);put("speed","100");error="Скорость недоступна на этом устройстве";}
        }
        replan();state();
    }
    PendingIntent command(String a,int n){
        PendingIntent cached=controls[n];
        if(cached!=null)return cached;
        Intent action=new Intent(this,Playback.class).setAction(a).putExtra(NOTICE,noticeId);
        return controls[n]=PendingIntent.getService(this,(noticeId<<3)|n,action,
            PendingIntent.FLAG_IMMUTABLE|PendingIntent.FLAG_UPDATE_CURRENT);
    }
    void state(){publish(true);}
    // No queue/content changes. The session position still needs to be exact.
    private void progressChanged(){publish(false);updateTransport();}
    void publish(boolean redraw){
        Track t=current();if(t==null||released||session==null)return;
        updateArtwork(t);
        boolean liked=likes.contains(t.id),online=Net.signed()&&!on("offline");
        int heart=liked?R.drawable.i_liked:R.drawable.i_like;
        String likeTitle=liked?"Убрать из лайков":"Мне нравится";
        long actions=PlaybackState.ACTION_PLAY|PlaybackState.ACTION_PAUSE|PlaybackState.ACTION_PLAY_PAUSE|PlaybackState.ACTION_SKIP_TO_NEXT|PlaybackState.ACTION_SKIP_TO_PREVIOUS|PlaybackState.ACTION_SEEK_TO|PlaybackState.ACTION_STOP;
        if(Build.VERSION.SDK_INT>=29)actions|=PlaybackState.ACTION_SET_PLAYBACK_SPEED;
        if(t.spoken())actions|=PlaybackState.ACTION_FAST_FORWARD|PlaybackState.ACTION_REWIND;
        actions|=PlaybackState.ACTION_SKIP_TO_QUEUE_ITEM|PlaybackState.ACTION_PLAY_FROM_MEDIA_ID;
        boolean sound=ready()&&front.track==t&&!front.buffering&&!seeking;
        PlaybackState.Builder state=new PlaybackState.Builder().setActions(actions)
            .setActiveQueueItemId(mediaQueue.publish(session))
            .setState(!wants?PlaybackState.STATE_PAUSED:sound?PlaybackState.STATE_PLAYING:PlaybackState.STATE_BUFFERING,elapsed(),wants&&sound?speed()/100f:0);
        if(online&&!t.local())state.addCustomAction("bld.hide","Не рекомендовать",R.drawable.i_dislike);
        if(online||t.local())state.addCustomAction("bld.like",likeTitle,heart);
        session.setPlaybackState(state.build());
        int length=Math.max(0,duration());
        boolean metadataChanged=publishedTrack!=t||publishedLength!=length||publishedArt!=artwork
                ||publishedIndex!=index||publishedCount!=queue.size();
        if(metadataChanged){
            MediaMetadata.Builder metadata=new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE,t.title).putString(MediaMetadata.METADATA_KEY_ARTIST,t.artist)
                .putLong(MediaMetadata.METADATA_KEY_TRACK_NUMBER,index+1L)
                .putLong(MediaMetadata.METADATA_KEY_NUM_TRACKS,queue.size())
                .putLong(MediaMetadata.METADATA_KEY_DURATION,length);
            if(artwork!=null)metadata.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART,artwork);
            session.setMetadata(metadata.build());
            if(publishedTrack==null)session.setActive(true);
            publishedTrack=t;publishedLength=length;publishedArt=artwork;
            publishedIndex=index;publishedCount=queue.size();
        }
        if(redraw)update();
        boolean keepForeground=wants||(regain&&foreground);
        if(!foregroundDue&&!metadataChanged&&publishedWants==wants&&publishedLiked==liked&&publishedOnline==online&&foreground==keepForeground)return;
        publishedWants=wants;publishedLiked=liked;publishedOnline=online;
        Notification.Builder builder=new Notification.Builder(this,"music").setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(t.title).setContentText(t.artist).setCategory(Notification.CATEGORY_TRANSPORT)
            .setContentIntent(openPlayer).setDeleteIntent(command("stop",4)).setOnlyAlertOnce(true).setOngoing(wants)
            .addAction(android.R.drawable.ic_media_previous,"Назад",command("prev",1))
            .addAction(wants?android.R.drawable.ic_media_pause:android.R.drawable.ic_media_play,wants?"Пауза":"Играть",command("toggle",2))
            .addAction(android.R.drawable.ic_media_next,"Дальше",command("next",3))
            .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0,1,2));
        if(t.local()||online)builder.addAction(heart,likeTitle,command("like",5));
        if(!t.local()&&online)builder.addAction(R.drawable.i_dislike,"Не рекомендовать",command("hide",6));
        if(artwork!=null)builder.setLargeIcon(artwork);
        Notification info=builder.build();
        if((keepForeground||foregroundDue)&&!foreground){
            // Even a rejected play (e.g. the last song is filtered) owes
            // Android a promotion. Use the actual card once, then detach it.
            if(!promote(info)||keepForeground)return;
        }
        if(!keepForeground&&foreground){
            stopForeground(STOP_FOREGROUND_DETACH);
            foreground=false;
        }
        try{getSystemService(NotificationManager.class).notify(noticeId,info);}
        catch(SecurityException|IllegalStateException denied){Journal.error("notice_failed",denied);}
    }
    private boolean promote(Notification info){
        foregroundDue=false;
        try{
            startForeground(noticeId,info);
            foreground=true;
            return true;
        }catch(IllegalStateException|SecurityException denied){
            Journal.error("foreground_failed",denied);
            if(ready())put("elapsed",on("resume")?String.valueOf(elapsed()):"0");
            failed("Android ограничил фоновый запуск. Нажми «Играть» в приложении");
            stopSelf();
            return false;
        }
    }
    // A cold request can lose its queue before delivery. Fulfil the start
    // before waiting for disk or stopping, without advertising a stale song.
    private boolean pendingNotice(){
        return promote(new Notification.Builder(this,"music").setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("Подготовка воспроизведения").setContentIntent(openPlayer)
            .setOnlyAlertOnce(true).setOngoing(true).build());
    }
    public int onStartCommand(Intent intent,int flags,int id){
        if(intent==null){stopSelfResult(id);return START_NOT_STICKY;}
        foregroundDue=!foreground&&intent.getBooleanExtra(FOREGROUND_START,false);
        if(!Startup.ready){
            if(foregroundDue&&!pendingNotice())return START_NOT_STICKY;
            deferred.addLast(()->dispatch(intent,id));
            return START_NOT_STICKY;
        }
        return dispatch(intent,id);
    }
    private int dispatch(Intent intent,int id){
        String a=intent.getAction();
        // Selections may be delivered together after a cold service start.
        // Old commands must not restart the most recently selected track.
        if(current()==null||intent.getLongExtra(SELECTION,playRevision)!=playRevision){
            if(foregroundDue&&!pendingNotice())return START_NOT_STICKY;
            if(current()==null||front==null&&!waitingMore)stopSelfResult(id);
            return START_NOT_STICKY;
        }
        int source=intent.getIntExtra(NOTICE,noticeId);
        // An explicit Play on the previous card may revive a killed process.
        // Once the new service has started, no old button may change it.
        boolean restore=source==previousNotice&&front==null&&!waitingMore&&"toggle".equals(a);
        previousNotice=0;
        if(source!=noticeId&&!restore){
            Journal.operation("media_stale",a,index);
            if(front==null&&!waitingMore)stopSelfResult(id);
            return START_NOT_STICKY;
        }
        long issued=intent.getLongExtra(ISSUED,0);
        Journal.operation("media_command",a,index,issued<=0?null:Journal.span(issued));
        switch(a==null?"":a){
            case "like":case "hide":Reactions.toggle(current(),"hide".equals(a));break;
            case "stop":stopSelf();break;
            case "start":timing.request("select",issued);loadTrack(number("elapsed",0));break;
            case "toggle":if(wants)pause(true,issued);else{timing.request("resume",issued);resume();}break;
            case "prev":case "next":case "dislike":step(a,issued);break;
            default:stopSelf();
        }
        return START_NOT_STICKY;
    }
    private int candidate(){
        if(index<0||index>=queue.size()||queue.size()<2)return -1;
        boolean wrap=!on("wave")&&("all".equals(get("repeat"))||get("origin").startsWith("local\t"));
        int pos=QueueOrder.playable(queue,index+1,1,wrap,on("family"),on("offline"));
        return pos==index?-1:pos;
    }
    private void endOverlap(){
        h.removeCallbacks(fadeComplete);h.removeCallbacks(manualFade);
        manualStart=-1;
        if(tail!=null){
            Journal.event("fade_ended_ms",Journal.elapsed(overlapAt),new TraceLine()
                .n("flow",front==null?0:front.flow).n("planned_ms",lastOverlapMs));
            tail.close();tail=null;
        }
        if(front!=null){front.unshape();front.volume(duck?.25f:1f);}
    }
    // Completion, loss of the old output, and a late error from the outgoing
    // decoder all leave the foreground song playing. Removing fadeComplete
    // removes the only pending callback that could arm the following song.
    // Explicit pause, cancellation and seek still use endOverlap() alone.
    private void finishOverlap(){
        if(tail==null)return;
        endOverlap();
        considerNext();
    }
    private final Runnable expireNext=()->{
        if(!wants&&next!=null){next.close();next=null;}
    };
    private void pauseTransition(){
        h.removeCallbacks(prime);h.removeCallbacks(expireNext);
        if(!waitingMore&&continuation!=null){continuation.request.cancel();continuation=null;}
        // Repeated short interruptions used to download the same prefix each
        // time. Keep completed work briefly, but stop live speculative I/O.
        if(next!=null){
            if(next.ready||next.hasPrefix())h.postDelayed(expireNext,45000);
            else{next.close();next=null;}
        }
        endOverlap();
    }
    private void cancelTransition(){
        h.removeCallbacks(prime);h.removeCallbacks(expireNext);
        if(!waitingMore&&continuation!=null){continuation.request.cancel();continuation=null;}
        if(next!=null){next.close();next=null;}
        endOverlap();
    }
    private final Runnable publishQueue=()->{if(!released&&current()!=null)publish(false);};
    private boolean unchangedSuccessor(){
        // A queue edit can move the selection and its successor together.
        // Validate the actual occurrence, including filtering and wrap, so
        // another copy of the same ID cannot inherit a pending decoder.
        if(next==null||!ready()||released||waitingMore||continuation!=null||previewing()
                ||front.track!=current()||activeRevision!=playRevision
                ||next.epoch!=Net.epoch||!next.quality.equals(get("quality")))return false;
        int pos=candidate();
        return pos>=0&&queue.get(pos)==next.track;
    }
    void editedQueue(){
        // Keep the existing prefix, decoder and alarm when editing the
        // rest of the queue. Download and preference changes have separate
        // invalidation paths, independent of the order of the songs.
        if(!unchangedSuccessor())replan();
        h.removeCallbacks(publishQueue);h.post(publishQueue);
    }
    void replan(){cancelTransition();failedPrime=false;considerNext();}
    // The alarm is armed only while decoding. Re-evaluate the position
    // after buffering, an audio focus change, a seek or a speed change.
    private void excerpt(boolean ended){
        if(!previewing()||front==null||front.track!=current())return;
        String decision=call("previewCue","position",elapsed(),"duration",duration(),"rate",speed(),
            "timer",sleepEnd?1:0,"ended",ended?1:0,"last",index+1>=queue.size()?1:0);
        if(decision.startsWith("wait\t")){
            h.postDelayed(prime,Long.parseLong(decision.substring(5)));
        }else if(decision.equals("next")){
            // Timed excerpts advance from prime(), without a skip intent.
            if(!ended)timing.request("auto",Journal.now());
            report("skip");index++;loadTrack(0);
        }else{
            sleepEnd=false;previewRevision=-1;pause();
        }
    }
    static void reconcileDownloads(java.util.Set<String> previouslySaved){
        Deck pending=self==null?null:self.next;
        if(pending!=null&&previouslySaved.contains(pending.track.id)&&!Offline.saved(pending.track))
            removedDownload(pending.track.id);
    }
    static void removedDownload(String id){
        Playback player=self;
        if(player==null||player.released)return;
        Deck pending=player.next;
        if(pending==null||pending.track.local()||!id.isEmpty()&&!pending.track.id.equals(id))return;
        // "local" also includes the temporary stream cache. Clearing saved
        // downloads must not discard that decoder or restart a pending URL.
        // An unresolved disk probe can still have seen the removed file.
        String source=pending.medium;
        if("offline".equals(source)||source.isEmpty()&&pending.opening()&&!pending.prefixOnly()){
            player.next=null;pending.close();player.considerNext();
        }
    }
    // Snapshot on the main looper. A queued download must not hold an old
    // decoder or keep its read window alive after a skip.
    static java.lang.ref.WeakReference<StreamCache> streaming(String id){
        Deck active=self==null?null:self.front;
        if(active==null||!active.ready||active.cache==null||active.local||active.track!=current()
                ||active.epoch!=Net.epoch||!active.track.id.equals(id))return null;
        return new java.lang.ref.WeakReference<>(active.cache);
    }
    static void downloaded(String id){
        Playback player=self;
        if(player==null||player.released)return;
        Deck active=player.front;
        if(active!=null&&active.track==current()&&active.epoch==Net.epoch&&player.activeRevision==playRevision
                &&!active.track.local()&&active.track.id.equals(id)&&active.redirectToDownload()){
            // A skip may have promoted a pending lookup before the file
            // arrived. Keep the command, pending seek, pause and focus state.
            Net.Stream fallback=active.directFallback;
            active.close();
            Deck saved=new Deck(player,active.track,active.startAt);
            saved.retried=active.retried;saved.routeAttempts=active.routeAttempts;
            saved.directFallback=fallback;
            player.front=saved;
            player.timing.attach(saved);
            saved.prime(true);
            return;
        }
        Deck pending=player.next;
        if(pending==null){
            int pos=player.candidate();
            if(pos>=0&&queue.get(pos).id.equals(id)){player.failedPrime=false;player.considerNext();}
            return;
        }
        if(!pending.track.id.equals(id)||pending.track.local()||"offline".equals(pending.medium))return;
        // A cached decoder is also local, but its quality may differ from
        // the completed download. Apply the same preference as a fresh open
        // without restarting the song the user is already hearing.
        player.next=null;
        pending.close();
        player.failedPrime=false;
        player.considerNext();
    }
    void prefetchBlocked(Deck deck){
        if(deck!=next||released)return;
        next=null;deck.close();
        // A policy change isn't a failed decoder. Recheck the current
        // transport in case Wi-Fi returned before this callback ran.
        considerNext();
    }
    private long prefetchAfter;
    @Override public void onTrimMemory(int level){
        super.onTrimMemory(level);
        limitReadAhead(level);
    }
    @Override public void onLowMemory(){
        super.onLowMemory();
        limitReadAhead(TRIM_MEMORY_COMPLETE);
    }
    private void limitReadAhead(int level){
        if(released)return;
        long until=PrefetchNetwork.coolDown(prefetchAfter,SystemClock.elapsedRealtime(),level);
        if(until==prefetchAfter)return;
        prefetchAfter=until;
        // Only speculative data can be released here. A promoted decoder
        // belongs to the transition and may already be audible.
        if(next!=null&&next.prefixOnly()){
            Deck pending=next;next=null;pending.close();
        }
        considerNext();
    }
    private void considerNext(){
        h.removeCallbacks(prime);
        if(!ready()||!wants||seeking||front.buffering||failedPrime||tail!=null)return;
        if(previewing()){excerpt(false);return;}
        if(front.track!=current())return;
        // Without either transition mode there is no need to scan a long
        // offline queue or ask the scheduler again after every resume.
        int fade=number("fade",0);
        if(fade==0&&!on("preload"))return;
        int now=elapsed(),length=duration();
        long left=Math.max(0L,sleepAt-SystemClock.elapsedRealtime());
        if(sleepAt>0&&speed()==100&&left<=length-now){
            if(next!=null||continuation!=null&&!waitingMore)cancelTransition();
            return;
        }
        int pos=candidate();
        // Enabling the explicit-content filter can leave hidden songs
        // after the last playable one. Keep them if the filter changes.
        boolean tailBatch=pos<0&&continuation==null&&mayWarmWave();
        if(pos<0&&!tailBatch)return;
        Track t=tailBatch?null:queue.get(pos);
        boolean saved=t!=null&&Offline.localSource(t);
        if(next!=null&&(next.track!=t||next.prefixOnly()&&(saved||!next.currentPrefix()))){next.close();next=null;}
        // A signed-out listener may still play local songs. Do not keep
        // scheduling a prefix that the next pass would immediately reject.
        if(!saved&&!Net.signed())return;
        boolean metered=PrefetchNetwork.metered(lastNetwork);
        String cmd=call("transition","playing",1,"autonext",get("autonext"),"repeat",get("repeat"),
            "position",now,"duration",length,"timed",sleepAt>0?1:0,"sleepLeft",left,
            "next",1,"nextLen",tailBatch?0:next!=null&&next.ready?next.length():t.ms,"episode",current().spoken()?1:0,
            "tailBatch",tailBatch?1:0,"nextEpisode",t!=null&&t.spoken()?1:0,"sleepEnd",sleepEnd?1:0,"speed",speed(),"eco",get("eco"),
            "savePrefetch",get("savePrefetch"),"preload",get("preload"),"fade",fade,
            "local",saved?1:0,"offline",get("offline"),"primed",next!=null&&next.ready?1:0,
            "early",next==null&&(saved||!front.holdPrefetch)&&SystemClock.elapsedRealtime()>=prefetchAfter?1:0,"prepareMs",prepareCost,
            "metered",metered?1:0,"prefixReady",next!=null&&next.hasPrefix()?1:0,
            "pending",next!=null&&!next.prefixOnly()?1:0);
        if("prefix".equals(cmd)){
            int network=prefetchNetwork();
            if(!allowedNetwork(network))return;
            next=new Deck(this,t,0);
            int budget=PrefetchNetwork.prefix(network,on("wifi"),on("eco"),2*RangeFile.BLOCK);
            next.prefetch(budget);
            // Re-evaluate only once to arm the full decoder deadline.
            considerNext();
        }else if("prime".equals(cmd)){
            if(!saved){
                int network=prefetchNetwork();
                if(!allowedNetwork(network)){
                    if(fade>0)Journal.event("fade_deferred",network,new TraceLine().n("flow",front.flow).n("wifi",on("wifi")?1:0));
                    if(next!=null&&!next.hasPrefix()){next.close();next=null;}
                    return;
                }
                // A short track can reach the decoder window before there
                // was a reason to query the network at all.
                if(!tailBatch&&!metered&&PrefetchNetwork.metered(network)){h.post(prime);return;}
            }
            if(fade>0)Journal.event("fade_prepare",length-now,new TraceLine().n("flow",front.flow)
                .n("local",saved?1:0).n("wave_page",tailBatch?1:0).n("requested_ms",fade*1000));
            if(tailBatch){
                continuation=new WaveBatch(false);
                continuation.fetch();
            }else if(next!=null)next.promote();
            else{next=new Deck(this,t,0);next.prime(saved);}
        }else if(cmd.startsWith("alarm\t")){
            h.postDelayed(prime,Math.max(45,Long.parseLong(cmd.substring(6))));
        }else if(cmd.startsWith("blend\t")&&next!=null&&next.ready){
            handOver(pos,Integer.parseInt(cmd.substring(6)));
        }
    }
    private void handOver(int to,int ms){
        Deck successor=next;
        if(successor==null||!successor.ready||successor.track!=queue.get(to)||activeRevision!=playRevision)return;
        // Establish the requested route before a single sample of an
        // overlap can reach the default output.
        if(Devices.override()){
            boolean ok;
            try{ok=Devices.route(successor.media);}catch(RuntimeException refused){ok=false;}
            if(!ok){routeLost();return;}
        }
        successor.claim();
        long handoff=Journal.now();
        if(ms>0||!timing.pending())timing.request("auto",handoff,handoff);
        timing.attach(successor);
        boolean manual=false;
        if(ms>0){
            successor.volume(duck?.25f:1f);
            try{
                successor.curve(ms,true);front.curve(ms,false);successor.start();
            }catch(RuntimeException unsupported){
                successor.unshape();front.unshape();
                try{
                    successor.volume(0);successor.start();manual=true;
                    Journal.event("fade_software",ms);
                }catch(RuntimeException refused){
                    successor.close();next=null;failedPrime=true;
                    timing.stop();
                    Journal.event("fade_unavailable",ms);return;
                }
            }
            // In an overlap the decoder has already started. Do not count
            // queue updates, effects and routing as start() time.
            timing.started(successor,successor.lastPosition);
        }
        report("finish");
        if(ms>0){tail=front;overlapAt=handoff;h.postDelayed(fadeComplete,ms+75);}
        else front.close();
        front=successor;next=null;failedPrime=false;seeking=false;
        index=to;rememberSelection(0);actualFormat=front.label;remember(front);
        manualStart=manual?SystemClock.uptimeMillis():-1;
        lastOverlapMs=ms;Journal.event("transition_ms",ms,new TraceLine().n("flow",front.flow)
            .n("requested_ms",number("fade",0)*1000).n("software",manual?1:0).n("local",front.local?1:0));
        applyFx();readyTrack();
    }
    void prepared(Deck deck){
        if(deck==next){considerNext();return;}
        if(deck!=front||released)return;
        actualFormat=deck.label;remember(deck);
        int cost=deck.startupMs();
        if(cost>0)prepareCost=prepareCost==0?cost:(prepareCost*2+cost)/3;
        applyFx();
        if(previewing()&&current()==deck.track&&deck.startAt==0&&!deck.retried)
            deck.startAt=Integer.parseInt(call("previewCue","duration",deck.length(),"action","start"));
        if(deck.startAt>0&&deck.startAt<deck.length()){
            seeking=true;deck.seekAt=Journal.now();
            try{deck.media.seekTo(deck.startAt,MediaPlayer.SEEK_CLOSEST_SYNC);}
            catch(IllegalStateException ex){
                seeking=false;deck.seekAt=0;deck.startAt=deck.lastPosition=0;
                Journal.error("seek_error",ex);
            }
        }else if(deck.startAt>0){
            // A replacement may be shorter than the saved position. Don't
            // measure from a past-the-end anchor when starting at zero.
            deck.seekAt=0;deck.startAt=deck.lastPosition=0;
        }
        readyTrack();
    }
    static int signalRevision;
    boolean ownsSignal(Deck deck){
        return !released&&deck!=null&&deck==front&&deck.ready&&deck.track==current();
    }
    void sourceKnown(Deck deck){
        // Publish only the source actually selected for the visible song.
        // Never announce a preloaded neighbour, previous account or preference.
        if(released||deck!=front||deck.track!=current()||activeRevision!=playRevision)return;
        actualFormat=deck.pendingLabel;
        deck.traceFormat(false);
        signalRevision++;
        updateTransport();
    }
    void signalChanged(Deck deck){
        if(!ownsSignal(deck))return;
        actualFormat=deck.label;remember(deck);deck.traceFormat(true);signalRevision++;updateTransport();
    }
    private void readyTrack(){
        if(current()==null||front.track!=current())return;
        if(Devices.override()&&!route()){routeLost();return;}
        // A queue item is not a library mutation. Persist recent plays in
        // the bounded history, and albums/likes only on explicit actions.
        signalRevision++;
        if(wants)resume();else progressChanged();
    }
    void complete(Deck deck){
        if(deck==tail){finishOverlap();return;}
        if(deck==front&&wants&&deck.track==current()&&activeRevision==playRevision)step("end");
    }
    void buffered(Deck deck){
        if(deck!=front)return;
        if(deck.buffering&&deck.ready&&elapsed()>1000){
            deck.holdPrefetch=true;
            // A completed prefix has already parked its HTTP response.
            if(next!=null&&next.prefixOnly()&&!next.hasPrefix()){next.close();next=null;}
        }
        if(listen!=null){
            if(deck.buffering)listen.buffering();else if(wants)listen.running(elapsed());
        }
        considerNext();progressChanged();
    }
    void seekDone(Deck deck){
        if(deck!=front)return;
        deck.resetClock();deck.seekRevision++;seeking=false;failedPrime=false;
        if(deck.seekAt>0){
            Journal.event("seek_ms",Journal.elapsed(deck.seekAt),new TraceLine().n("flow",deck.flow).n("position",deck.position()));
            deck.seekAt=0;
        }
        timing.seeked(deck);
        considerNext();progressChanged();
    }
    private void report(String reason){
        if(listen!=null){
            // A direct selection can replace the queue before the service
            // receives the start intent. Report the position of the old deck.
            int at=front!=null&&front.track!=current()?front.position():elapsed();
            listen.end(reason,at);listen=null;
        }
    }
    void step(String action){step(action,Journal.now());}
    private void step(String action,long issued){
        if(current()==null||released)return;
        long received=Journal.now();
        boolean end="end".equals(action);
        if(!end)FirstWave.cancelRequested();
        String kind=end?"auto":action;
        int position=elapsed();
        Journal.operation("queue_step",action,index,new TraceLine().n("size",queue.size()).n("position",position));
        if(previewing()){
            if(end||action.equals("next")||action.equals("prev"))timing.request(kind,issued,received);
            if(end||action.equals("next")){excerpt(true);return;}
            if(action.equals("prev")){index=Math.max(0,index-1);loadTrack(0);return;}
            previewRevision=-1;
        }
        if(end&&(sleepEnd||!on("autonext"))){sleepEnd=false;finishTrack();return;}
        String cmd=call("queue","count",queue.size(),"at",index,"action",action,"elapsed",position,"repeat",get("repeat"),
            "wave",get("wave"),
            "signed",Net.signed()?1:0,"offline",get("offline"),"local",current().local()?1:0,
            "episode",current().spoken()?1:0,"loopLocal",get("origin").startsWith("local\t")?1:0,"autowave",get("autowave"));
        if(cmd.equals("stop")){finishTrack();return;}
        if(cmd.equals("radio")||cmd.equals("more")){
            // Another Next joins the same pending page. Preserve the first
            // command's elapsed time and watchdog until its song starts.
            if(waitingMore)return;
            timing.request(kind,issued,received);
            report(end?"finish":"dislike".equals(action)?"dislike":"skip");
            if(cmd.equals("radio"))more(true);
            else if(Net.signed()&&!on("offline"))more();
            else finishTrack();
            return;
        }
        boolean prev="prev".equals(action);
        int selected=cmd.equals("restart")?index:QueueOrder.playable(queue,Integer.parseInt(cmd),prev?-1:1,
            !on("wave")&&("all".equals(get("repeat"))||!prev&&get("origin").startsWith("local\t")),on("family"),on("offline"));
        // A loop may contain a single playable item after filtering. Rewind
        // the existing decoder instead of making a second HTTP request and
        // counting a restart as a track switch.
        if(selected==index){
            timing.request("restart",issued,received);
            if(end)report("finish");
            restartTrack();
            return;
        }
        // The last playable song may precede a filtered tail of the wave.
        if(selected<0&&!prev&&waitingMore&&on("wave"))return;
        timing.request(kind,issued,received);
        if(selected<0){
            if(!prev&&on("wave")&&Net.signed()&&!on("offline")){
                report(end?"finish":"skip");more();
            }else finishTrack();
            return;
        }
        if(end&&next!=null&&next.ready&&selected==candidate()&&queue.get(selected)==next.track){
            handOver(selected,0);return;
        }
        report(end?"finish":"dislike".equals(action)?"dislike":"skip");
        index=selected;loadTrack(0);
    }
    /** One request can move from speculative to demanded without racing
     * two calls to the same station. Playback state belongs to this looper. */
    private final class WaveBatch {
        final MediaRequest request=new MediaRequest();
        final Track song=current();
        final long playback=playRevision,lineup=lineupRevision;
        final int owner=Net.epoch;
        final boolean freshWave;
        final String session,station,history;
        String refusal;
        WaveBatch(boolean fresh){
            freshWave=fresh;
            session=fresh?"":get("session");station=fresh?"":get("station");
            StringJoiner played=new StringJoiner(",");
            for(int i=Math.max(0,queue.size()-20);i<queue.size();i++)
                if(!queue.get(i).local())played.add(queue.get(i).id);
            history=played.toString();
        }
        boolean matches(){
            return !released&&owner==Net.epoch&&song==current()&&playback==playRevision&&
                lineup==lineupRevision&&!on("offline")&&(freshWave||session.equals(get("session")));
        }
        void fetch(){
            Net.station(owner,request,()->{
                try{
                    Net.Batch page=Net.continueWave(session,history,station);
                    FirstWave.preferFresh(page,history);
                    if(page.tracks.isEmpty())throw new java.io.IOException();
                    h.post(()->complete(page));
                }catch(Exception e){
                    String message=Net.explain(e);
                    boolean denied=e instanceof Net.Status;
                    h.post(()->{
                        if(continuation!=this)return;
                        if(waitingMore){continuation=null;failed(message);}
                        else{
                            // Keep playing the current track. Do not retry
                            // a server refusal at the boundary automatically.
                            failedPrime=true;
                            if(denied)refusal=message;else continuation=null;
                        }
                    });
                }
            });
        }
        void complete(Net.Batch page){
            if(continuation!=this)return;
            continuation=null;
            boolean requested=waitingMore;
            waitingMore=false;
            if(!matches()){
                if(requested&&song==current()&&owner==Net.epoch&&!released)
                    failed(on("offline")?"Включён офлайн-режим":"Очередь изменилась");
                return;
            }
            if(!requested&&(!wants||!mayWarmWave()||!allowedNetwork(Net.prefetchTransport())))return;
            if(freshWave){
                prefs.edit().putString("station","").putString("session",page.session).putString("wave","1")
                    .putString("origin",call("origin","radio",1)).apply();
                queue.clear();
            }else if(!page.session.isEmpty()&&!page.session.equals(session))put("session",page.session);
            if(queue.size()>120){
                // A long filtered tail may extend past the history window.
                int removed=requested?queue.size()-90:Math.min(index,queue.size()-90);
                queue.subList(0,removed).clear();
                index-=removed;
            }
            if(requested)index=queue.size();
            queue.addAll(page.tracks);
            // saveQueue also rearms the regular single-song preload alarm.
            // Appending never moves the playing index or sends a play event.
            saveQueue();
            if(!requested){
                Journal.event("wave_batch_ready",page.tracks.size());
                updateTransport();return;
            }
            put("elapsed","0");
            if(wants)loadTrack(0);else state();
        }
    }
    private boolean mayWarmWave(){
        return on("wave")&&on("preload")&&!on("private")&&!on("offline")&&Net.signed()
            &&!get("session").isEmpty();
    }
    void more(){more(false);}
    void more(boolean freshWave){
        if(waitingMore)return;
        if(!wants&&sleepAt>0)schedule(false);
        WaveBatch pending=!freshWave&&continuation!=null&&continuation.matches()?continuation:null;
        if(pending!=null)continuation=null;
        drop();wants=true;waitingMore=true;state();
        if(pending!=null){
            if(pending.refusal!=null){failed(pending.refusal);return;}
            continuation=pending;
            Journal.event("wave_batch_reused",1);
        }else{
            continuation=new WaveBatch(freshWave);
            continuation.fetch();
        }
    }
    void finishTrack(){
        report("finish");pause();seek(0);put("elapsed","0");
    }
    void drop(){report("skip");releaseTrack();}
    private void releaseTrack(){
        cancelTransition();generation++;waitingMore=false;failedPrime=false;seeking=false;
        pendingReplay=null;h.removeCallbacks(reopen);
        if(continuation!=null){continuation.request.cancel();continuation=null;}
        if(front!=null){front.close();front=null;}
        h.removeCallbacks(checkpoint);
    }
    private boolean skipExplicit(boolean play){
        int to=QueueOrder.playable(queue,index+1,1,!on("wave")&&"all".equals(get("repeat")),true,on("offline"));
        discardSeek();
        if(to>=0){index=to;playRevision++;}
        // A timed preview may already have advanced the queue. Persist that
        // selection even when the last excerpt is blocked and loading stops.
        rememberSelection(0);
        if(to<0){
            if(play&&on("wave")&&!on("offline")&&Net.signed())more();
            else failed("Нет доступных треков. Включено скрытие контента 18+");
            return false;
        }
        return true;
    }
    private void restartTrack(){
        // Previous / repeat takes precedence over a scrub made before the
        // service existed, and over the stored bookmark of an episode.
        discardSeek();
        Net.Stream fallback=null;
        if(front!=null&&front.track==current()&&activeRevision==playRevision&&!waitingMore){
            fallback=front.restartFallback();
            if(fallback==null){seek(0);resume();return;}
        }
        loadTrack(0,true,fallback);
    }
    // Persist the index and its own offset in one edit. An explicit queue
    // selection already did this in Core, and must not rewrite the prefs.
    private void rememberSelection(int from){
        String offset=on("resume")?Integer.toString(from):"0";
        String selected=Integer.toString(index);
        if(selected.equals(get("index"))&&offset.equals(get("elapsed")))return;
        prefs.edit().putString("index",selected).putString("elapsed",offset).apply();
    }
    void loadTrack(int from){loadTrack(from,false,null);}
    private void loadTrack(int from,boolean restart,Net.Stream fallback){
        if(!wants&&sleepAt>0)schedule(false);
        // A skip may arrive while the next decoder is still preparing.
        // Transfer ownership *before* drop() so the callback can finish on
        // the new front deck. Never adopt a stale account, format or seek.
        Deck prepared=null;
        if(next!=null&&next.track==current()&&next.epoch==Net.epoch&&next.quality.equals(get("quality"))
                &&from==0&&!staged()&&!previewing()&&!next.track.spoken()&&(!on("family")||!next.track.explicit)
                &&(!on("offline")||next.local||next.track.local())){
            prepared=next;next=null;
        }
        h.removeCallbacks(finishInterruption);
        // An explicit rewind that swaps a network deck for the saved file
        // is still the same listen. Do not send a skip or a new trackStarted.
        // On natural completion report("finish") already ended the listen.
        if(restart&&fallback!=null&&listen!=null&&listen.track==current()
                &&(!on("family")||!listen.track.explicit)){
            listen.buffering();listen.seek(0);releaseTrack();
        }else drop();
        wants=true;regain=false;error="";lastOverlapMs=0;
        Track t=current();if(t==null){stopSelf();return;}
        if(on("family")&&t.explicit){
            if(!skipExplicit(true))return;
            t=current();from=0;restart=false;
        }
        activeRevision=playRevision;
        if(staged()&&!restart)from=stagedPosition;
        else if(from==0&&t.spoken()&&on("resume")&&!on("private")){
            if(restart)put(Listening.positionKey(t),"0");
            else from=number(Listening.positionKey(t),0);
        }
        discardSeek();
        rememberSelection(from);
        measurement=null;actualFormat=t.format;signalRevision++;
        if(!timing.pending())timing.request("select",Journal.now());
        front=prepared!=null?prepared:new Deck(this,t,from);
        Journal.event("load_track",t.local()?0:1,new TraceLine().n("flow",front.flow));
        timing.attach(front);
        if(prepared!=null){
            front.claim();
            if(front.media==null)Artwork.audioStarting(front,t);
            Journal.event("reuse_next",front.ready?1:0);
            if(front.ready)prepared(front);else progressChanged();
        }else{
            Artwork.audioStarting(front,t);
            // Recheck the new download on the opening worker. The original
            // URL is a one-shot fallback if that copy vanished or is broken.
            if(restart&&fallback!=null){front.label=fallback.label;front.open(fallback.url);}
            else front.open(null);
            progressChanged();
        }
    }
    void decoderError(Deck deck,int what,int extra){
        if(deck.cache!=null&&deck.cache.refusal()!=null){deckError(deck,deck.cache.refusal().hint);return;}
        String policy=call("recover","front",!released&&deck==front?1:0,"same",current()==deck.track?1:0,"wanted",wants?1:0,
            "retried",deck.retried?1:0,"local",deck.local?1:0,"offline",get("offline"),"cached",deck.cache!=null?1:0,
            "what",what,"extra",extra,"routeAttempts",deck.routeAttempts);
        boolean routeLost=policy.equals("route")||policy.equals("routeWait");
        if(policy.equals("rebind")||routeLost){
            int at=deck.position();cancelTransition();deck.close();seeking=false;
            Deck replay=new Deck(this,deck.track,at);front=replay;replay.retried=true;
            timing.retry(replay);
            replay.routeAttempts=routeLost?deck.routeAttempts+1:0;
            int delay=policy.equals("routeWait")?9600:routeLost?2400:450;
            if(listen!=null)listen.buffering();
            if(on("resume"))put("elapsed",Integer.toString(at));
            // A pause during backoff keeps the position but does not bind or
            // fetch another source until the listener explicitly resumes.
            pendingReplay=replay;signalRevision++;h.removeCallbacks(reopen);h.postDelayed(reopen,delay);
            state();Journal.event("decoder_retry",what,new TraceLine().n("flow",deck.flow).n("next_flow",replay.flow).n("extra",extra)
                .n("attempt",Math.max(1,replay.routeAttempts)).n("delay_ms",delay).n("position",at));
            return;
        }
        // A corrupt download can fail asynchronously during prepareAsync.
        // Only a source error gets the still-unused direct stream attempt.
        if(deck.directFallback!=null&&what==MediaPlayer.MEDIA_ERROR_UNKNOWN&&extra!=-19&&extra!=-32){
            deckError(deck,"Не удалось воспроизвести трек");return;
        }
        if(policy.equals("fail")&&front==deck){
            failed((extra==-19||extra==-32)?"Нет доступа к аудиовыходу. Проверь устройство и нажми «Играть»":"Не удалось воспроизвести трек");
            return;
        }
        deckError(deck,"Не удалось воспроизвести трек");
    }
    void deckError(Deck deck,String reason){
        if(deck==tail){finishOverlap();return;}
        if(deck==next){next.close();next=null;failedPrime=true;return;}
        if(deck!=front||released)return;
        if(deck.cache!=null&&deck.cache.refusal()!=null){failed(deck.cache.refusal().hint);return;}
        Net.Stream fallback=deck.directFallback;
        String retry=fallback!=null?fallback.url:deck.cache!=null?deck.url:"";
        if(retry.startsWith("https://")&&!on("offline")&&wants&&deck.track==current()
                &&activeRevision==playRevision&&deck.epoch==Net.epoch){
            // The old decoder can no longer deliver its seek-complete
            // callback. A retry at zero won't issue a new seek.
            int at=deck.position();cancelTransition();deck.close();seeking=false;
            front=new Deck(this,deck.track,at);front.retried=true;front.label=fallback!=null?fallback.label:deck.label;
            timing.retry(front);front.open(retry,fallback!=null);
            if(listen!=null)listen.buffering();state();return;
        }
        failed(reason);
    }
    void failed(String reason){
        Journal.event("play_failed",1,new TraceLine().n("flow",front==null?0:front.flow)
            .n("ready",ready()?1:0).n("buffering",front!=null&&front.buffering?1:0).n("waiting_more",waitingMore?1:0));
        timing.stop();
        report("stop");drop();wants=regain=false;error=reason;signalRevision++;abandonFocus();state();
    }
    void resume(){
        h.removeCallbacks(finishInterruption);
        regain=false;
        if(released||current()==null)return;
        if(sleepAt>0&&!schedule(wants))return;
        if(!timing.pending()&&!wants)timing.request("resume",Journal.now());
        if(waitingMore){wants=true;state();return;}
        if(on("family")&&current().explicit){loadTrack(0);return;}
        if(front==null||front.track!=current()){loadTrack(on("resume")?number("elapsed",0):0);return;}
        wants=true;
        if(!ready()){
            // Resume can reuse a lookup that was still blocked at pause.
            // Bind now, before Prepared makes it look like a warm resume.
            timing.attach(front);
            reopenPending();progressChanged();return;
        }
        if(!focusHeld){
            // After a deliberate pause the service may be detached. Promote
            // it before asking for focus when resuming from lock-screen UI.
            if(!foreground){progressChanged();if(!wants)return;}
            if(manager.requestAudioFocus(focus)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED){focusDenied();return;}
            focusHeld=true;
        }
        // A denied resume remains paused. Its original 45 s deadline must
        // still release the next decoder, including after repeated retries.
        h.removeCallbacks(expireNext);
        if(FOCUS_ERROR.equals(error))error="";
        int before=front.lastPosition;
        // isPlaying() may lag an asynchronous pause, especially for a
        // network stream. A rapid focus gain must still enqueue start().
        // The only deck already started here is our overlapping successor.
        try{gain();if(tail==null)front.start();else front.resetClock();}
        catch(IllegalStateException e){Journal.error("media_start_error",e);failed("Не удалось запустить звук");return;}
        if(tail==null)timing.started(front,before);
        if(front.appliedSpeed!=speed()){
            try{front.speed(speed());}catch(Exception e){Journal.error("speed_error",e);put("speed","100");error="Скорость недоступна на этом устройстве";}
        }
        if(!on("private")){
            heard(current());
            if(!current().local()){
                if(listen==null)listen=new Listening(current(),front.local,duration());
                listen.running(elapsed());
            }
        }
        h.removeCallbacks(checkpoint);h.postDelayed(checkpoint,15000);progressChanged();
        if(!wants)return;
        Deck owner=front;
        Journal.event("playing",speed(),new TraceLine().n("flow",owner.flow).n("index",index).n("position",elapsed()).n("duration",duration())
            .n("fade_s",number("fade",0)).n("eco",on("eco")?1:0).n("save_prefetch",on("savePrefetch")?1:0)
            .n("preload",on("preload")?1:0).n("wifi",on("wifi")?1:0).n("autonext",on("autonext")?1:0));
        // This can synchronously hand over to the next track, or stop.
        considerNext();
        if(ownsSignal(owner))owner.completeSignal();
    }
    void pause(){pause(true,0);}
    void pause(boolean abandon){pause(abandon,0);}
    private void pause(boolean abandon,long issued){
        if(abandon)FirstWave.cancelRequested();
        long received=Journal.now(),begin=issued>0&&issued<=received?issued:received;
        h.removeCallbacks(finishInterruption);
        timing.stop();
        boolean started=wants;
        regain=!abandon&&started;
        if(regain)h.postDelayed(finishInterruption,120000);
        wants=false;duck=false;h.removeCallbacks(reopen);
        // Pausing an unopened or merely prepared decoder can invalidate it.
        // Silence the playing track before updating focus and notifications.
        if(started&&ready()){
            int flow=front.flow;
            try{
                long call=Journal.now();
                front.pause();
                long paused=Journal.now();
                int at=elapsed();
                if(Journal.enabled())Journal.event("pause_ms",paused-begin,new TraceLine()
                    .n("flow",flow).n("dispatch_ms",received-begin).n("command_ms",paused-call)
                    .n("abandon",abandon?1:0).n("index",index).n("position",at));
                if(listen!=null)listen.paused(at);
                put("elapsed",on("resume")?String.valueOf(at):"0");
            }catch(IllegalStateException ex){Journal.error("pause_error","pause",ex,begin,flow);drop();}
        }else if(Journal.enabled()){
            // A cancelled pending start has no decoder-pause latency.
            Journal.event("paused",abandon?1:0,new TraceLine().n("index",index).n("position",elapsed()));
        }
        pauseTransition();
        if(abandon)abandonFocus();
        h.removeCallbacks(checkpoint);progressChanged();
    }
    void option(String what){
        switch(what){
            case "diagnostics":if(!Journal.enabled())timing.stop();return;
            case "equalizer":applyFx();return;
            case "saveArt":case "covers":publish(false);return;
            case "private":if(on("private"))listen=null;break;
            case "wifi":case "musicCache":break;
            case "family":
                if(on("family")&&current()!=null&&current().explicit){
                    boolean play=wants;
                    timing.stop();drop();wants=regain=false;
                    if(!skipExplicit(play))return;
                    if(play)loadTrack(0);else{measurement=null;error="";state();}
                    return;
                }
                break;
            case "offline":
                if(on("offline")&&front!=null&&!front.local&&!front.track.local()){
                    // A completed copy in the index does not turn an open
                    // HTTP response into a local source. Stop it explicitly,
                    // including when it is paused, then bind only the file.
                    Track song=front.track;
                    int at=elapsed();
                    boolean saved=current()==song&&activeRevision==playRevision&&Offline.localSource(song);
                    report("stop");drop();put("elapsed",on("resume")?Integer.toString(at):"0");
                    if(saved){
                        front=new Deck(this,song,at);
                        if(wants)timing.retry(front);
                        measurement=null;actualFormat=song.format;signalRevision++;
                        Journal.event("stream_to_local",at,new TraceLine().n("flow",front.flow).n("playing",wants?1:0));
                        front.prime(true);
                    }else{
                        timing.stop();wants=regain=false;abandonFocus();
                    }
                    state();return;
                }
                if(on("offline")&&waitingMore){failed("Включён офлайн-режим");return;}
                publish(false);
                break;
            case "speed":tempo();return;
            case "fade":
                // In restricted mode the second decoder is reserved for
                // crossfade. Disabling it must also cancel a pending wave
                // request, or the leftover deck will still run at EOF.
                if(on("eco")&&!on("savePrefetch")&&number("fade",0)==0)break;
                if(on("preload")&&unchangedSuccessor()){considerNext();return;}
                break;
            case "autonext":case "shuffle":case "repeat":case "preload":case "eco":case "savePrefetch":case "quality":break;
            default:return;
        }
        replan();
    }
    void endAccount(){
        measurement=null;
        timing.stop();discardSeek();wants=regain=false;listen=null;
        drop();h.removeCallbacksAndMessages(null);stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }
    private void saveProgress(){
        if(!released&&ready()&&front.track==current()&&activeRevision==playRevision&&on("resume"))
            rememberSelection(Math.max(0,elapsed()));
    }
    @Override public void onTaskRemoved(Intent root){
        saveProgress();super.onTaskRemoved(root);
    }
    public void onDestroy(){
        saveProgress();
        manager.unregisterAudioDeviceCallback(outputs);
        Startup.remove(libraryReady);deferred.clear();
        if(prefetchObserver!=null){
            try{getSystemService(android.net.ConnectivityManager.class).unregisterNetworkCallback(prefetchObserver);}
            catch(RuntimeException ignored){}
            prefetchObserver=null;
        }
        Journal.event("session_end",wants?1:0);
        timing.stop();released=true;publishedTrack=null;publishedArt=null;artwork=null;artworkFor=null;sleepAt=0;sleepEnd=false;error="";actualFormat="";
        report("stop");h.removeCallbacksAndMessages(null);drop();abandonFocus();
        unregisterReceiver(unplug);session.setCallback(null);session.setActive(false);session.release();self=null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        getSystemService(NotificationManager.class).cancel(noticeId);super.onDestroy();update();
    }
}
