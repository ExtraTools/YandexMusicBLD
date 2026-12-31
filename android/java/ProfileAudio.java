package app.local.yandexmusicbld;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.net.Uri;
import android.os.Process;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.ExecutorService;

/**
 * A disposable, read-only analyser for the visible profile. Never touches
 * audio output, the microphone or an HTTP URL. Decoder ownership is confined
 * to one low-priority worker. Leaving the page never waits for the worker.
 */
final class ProfileAudio extends PulseMotion {
    private static final ExecutorService worker=Workers.pool("profile-pcm",1);
    private Session session;
    private Deck source;
    private long checked,lastRetry;
    private int retries,seekRevision;
    private final ProgressClock clock=new ProgressClock();

    void stop(){
        releaseSession();
        resetMotion();
    }
    private void releaseSession(){
        if(session!=null){session.stop();session=null;}
        source=null;checked=0;retries=0;
    }
    void advance(long now,float dt,SeekStrip strip){
        Deck playing=Playback.audible();
        // A short seek temporarily silences the same deck. Keep its
        // decoder and cached bins until the new position is confirmed.
        if(playing==null&&source!=null&&source.ready&&source.seekAt!=0&&Playback.playing()){
            apply(0,dt);
            return;
        }
        if(playing!=source){
            releaseSession();
            source=playing;
            if(playing!=null){seekRevision=playing.seekRevision;resetMotion();}
        }
        int levels=0;
        if(playing!=null){
            // Repeat-one may finish a seek entirely between display ticks.
            boolean seek=seekRevision!=playing.seekRevision;
            if(seek){
                seekRevision=playing.seekRevision;
                checked=0;retries=0;resetMotion();
            }
            int pos=strip==null?-1:strip.playhead(now);
            if(pos<0){
                if(checked==0||now-checked>245){
                    clock.sample(Playback.elapsed(),Playback.duration(),playing.appliedSpeed,now);
                    checked=now;
                }
                pos=clock.position(now);
            }
            // A GPU stall or a slow seek can outlive a decoder burst. Keep
            // the old bucket until the playhead moves, then resume at the
            // current media timestamp, never by starting the song over.
            if(session!=null)session.move(pos,seek);
            if(session==null||session.missedSeek()||session.idleAt>=0&&Math.abs(pos-session.idleAt)>110||
                    session.starved&&now-lastRetry>(retries<2?2300:15000)){
                if(session!=null){
                    session.stop();
                    if(session.starved&&!seek)retries++;
                }
                lastRetry=now;
                session=new Session(playing,pos);
                if(session.buffer!=null||session.file!=null)worker.execute(session);
            }
            levels=session.spectrum.at(pos);
            if(levels!=0)retries=0;
        }
        apply(levels,dt);
    }
    static final class Session implements Runnable {
        final PulseSpectrum spectrum=new PulseSpectrum();
        private final StreamCache buffer;
        private final String file;
        private final int epoch,duration;
        private volatile int requested,revision,finished=-1;
        private volatile boolean stopped;
        // While parked, refill in bursts rather than waking the codec for
        // every ~100 ms position update. Keep the latest playhead even when
        // no wake is needed. A seek or jump outside the window wakes at once.
        private long parkedAt=-1;
        private static final int REFILL=620,FULL=780,MAX_LEAD=1500;
        volatile boolean starved;
        volatile int idleAt=-1;
        Session(Deck source,int pos){
            buffer=source.cache;epoch=Net.epoch;duration=source.length();
            // Do not reopen arbitrary cloud document providers for visuals.
            // App downloads/cache and local MediaStore music are safe.
            String link=source.local?source.url:"";
            file=link.startsWith("file:")||link.startsWith("content://media/")?link:null;
            requested=pos;
        }
        void move(int pos,boolean seek){
            boolean missing=seek&&!spectrum.contains(pos);
            if(!missing&&Math.abs(pos-requested)<95)return;
            synchronized(this){
                requested=pos;
                if(missing)revision++;
                long lead=parkedAt-pos;
                if(parkedAt>=0&&(missing||lead<=REFILL||lead>=MAX_LEAD))notifyAll();
            }
        }
        // A seek can race the final output packet. Record which request
        // the worker actually decoded instead of relying on its liveness.
        boolean missedSeek(){return finished>=0&&finished!=revision;}
        synchronized void stop(){stopped=true;notifyAll();}
        private boolean alive(){return !stopped&&epoch==Net.epoch;}
        private synchronized boolean hasDemand(long decoded,int seen)throws InterruptedException{
            // Decode in small bursts a fraction of a second ahead. If the
            // screen stops requesting updates, give the codec back to Android.
            while(alive()&&seen==revision&&decoded-requested>FULL&&decoded-requested<MAX_LEAD){
                int before=requested;
                parkedAt=decoded;
                try{wait(1900);}finally{parkedAt=-1;}
                if(before==requested&&seen==revision){idleAt=before;return false;}
            }
            return alive();
        }
        @Override public void run(){
            if(!alive())return;
            // Below playback and the UI, above speculative graphics. Placing
            // this worker in the background cgroup throttled the analyser
            // below real time on a busy single core.
            Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT+4);
            try{
                analyse();
            }catch(InterruptedException stopped){
                Thread.currentThread().interrupt();
            }catch(IOException|RuntimeException|OutOfMemoryError unavailable){
                // Optional visualisation. Never pause, seek or retry the song.
                starved=buffer!=null&&alive();
            }
        }
        // Slow codecs sometimes take longer to seek than to play one
        // packet. Compensate only for measured lag, using the real media
        // timestamp for publication. Never show a future or stale sample.
        private int catchUp(int pos,long lag){
            if(lag<480||duration<=pos+380)return pos;
            int lead=(int)Math.min(1180,lag*3/4);
            return pos+Math.min(lead,duration-pos-330);
        }
        private void analyse()throws IOException,InterruptedException{
            int openingRevision=revision,started=requested;
            MediaExtractor reader=new MediaExtractor();
            MediaCodec codec=null;
            try{
                if(buffer!=null)reader.setDataSource(buffer.bufferedView());
                else if(file!=null)reader.setDataSource(Core.app,Uri.parse(file),null);
                else return;
                if(!alive())return;
                MediaFormat input=null;
                for(int i=0;i<reader.getTrackCount();i++){
                    MediaFormat track=reader.getTrackFormat(i);
                    String type=track.getString(MediaFormat.KEY_MIME);
                    if(type!=null&&type.startsWith("audio/")){
                        input=track;reader.selectTrack(i);break;
                    }
                }
                if(input==null){starved=buffer!=null;return;}
                int channels=input.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                int rate=input.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                if(channels<1||channels>8||rate>192000)return;
                String mime=input.getString(MediaFormat.KEY_MIME);
                input.setInteger(MediaFormat.KEY_PRIORITY,1);
                codec=MediaCodec.createDecoderByType(mime);
                codec.configure(input,null,null,0);
                if(!alive())return;
                int seen=revision,origin=requested;
                if(origin>150){
                    int target=seen==openingRevision?catchUp(origin,origin-started):origin;
                    reader.seekTo(target*1000L,MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                }
                codec.start();
                MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
                long decoded=origin,seekAt=origin;
                boolean end=false,floats=false;
                int empty=0;
                while(hasDemand(decoded,seen)){
                    int change=revision,at=requested;
                    // Some extractors report the previous sync point several
                    // packets before the requested time. Decode through that
                    // preroll instead of flushing back to the same point.
                    if(change!=seen||at<decoded-MAX_LEAD||at>decoded+960&&Math.abs(at-seekAt)>1200){
                        long behind=at-decoded;
                        int target=change==seen&&behind<4200?catchUp(at,behind):at;
                        reader.seekTo(target*1000L,MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
                        codec.flush();spectrum.clear();decoded=seekAt=at;end=false;empty=0;
                        seen=change;
                    }
                    if(!end){
                        int slot=codec.dequeueInputBuffer(3000);
                        if(slot>=0){
                            ByteBuffer packet=codec.getInputBuffer(slot);
                            if(packet==null)return;
                            packet.clear();
                            int n=reader.readSampleData(packet,0);
                            end=n<0;
                            codec.queueInputBuffer(slot,0,Math.max(0,n),end?0:reader.getSampleTime(),
                                end?MediaCodec.BUFFER_FLAG_END_OF_STREAM:0);
                            if(!end)reader.advance();
                        }
                    }
                    int index=codec.dequeueOutputBuffer(info,4000);
                    if(index==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                        MediaFormat f=codec.getOutputFormat();
                        rate=f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                        channels=f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                        int pcm=f.containsKey(MediaFormat.KEY_PCM_ENCODING)?
                            f.getInteger(MediaFormat.KEY_PCM_ENCODING):AudioFormat.ENCODING_PCM_16BIT;
                        floats=pcm==AudioFormat.ENCODING_PCM_FLOAT;
                        if(!floats&&pcm!=AudioFormat.ENCODING_PCM_16BIT)return;
                    }else if(index>=0){
                        empty=0;
                        ByteBuffer pcm=codec.getOutputBuffer(index);
                        if(pcm!=null&&info.size>0){
                            decoded=info.presentationTimeUs/1000L;
                            spectrum.pcm(pcm,info.offset,info.size,info.presentationTimeUs,rate,channels,floats);
                        }
                        codec.releaseOutputBuffer(index,false);
                        if((info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0){
                            finished=seen;
                            starved=buffer!=null&&(duration<=0||decoded+200<duration);
                            return;
                        }
                    }else if(++empty>220){idleAt=requested;return;}
                }
            }finally{
                try{if(codec!=null)codec.release();}
                finally{reader.release();}
            }
        }
    }
}
