package app.local.yandexmusicbld;

import android.media.MediaDataSource;
import android.media.MediaPlayer;
import java.io.*;
import java.util.function.Consumer;
import static app.local.yandexmusicbld.Core.*;

/** Android's actual extractor and decoder against the QA APK only. */
final class FlacChecks {
    private static void codecCheck(){
        if(!"FLAC".equals(RsMini.codec("FLAC · 96 кГц"))||!"MP3".equals(RsMini.codec("MP3 · 192 кбит/с"))||
            !RsMini.codec("save:lossless").isEmpty()||!RsMini.codec("Формат пока неизвестен").isEmpty())
            throw new AssertionError("dock must show a codec, not the next quality setting");
    }
    private static void check(boolean ok,String step){if(!ok)throw new AssertionError(step);}
    private static void play(MediaPlayer player)throws Exception{
        player.setVolume(0,0);
        player.prepare();
        check(Math.abs(player.getDuration()-12000)<100,"duration "+player.getDuration());
        player.start();
        long started=android.os.SystemClock.elapsedRealtime();
        while(player.getCurrentPosition()<150&&android.os.SystemClock.elapsedRealtime()-started<30000)
            Thread.sleep(100);
        check(player.getCurrentPosition()>=150,"audio clock "+player.getCurrentPosition()+" playing="+player.isPlaying());
        player.seekTo(5000,MediaPlayer.SEEK_CLOSEST);
        started=android.os.SystemClock.elapsedRealtime();
        while(player.getCurrentPosition()<4500&&android.os.SystemClock.elapsedRealtime()-started<30000)
            Thread.sleep(100);
        check(player.getCurrentPosition()>=4500,"seek");
        player.stop();
    }
    static void run(Consumer<String> note)throws Exception{
        codecCheck();note.accept("dock-source-label");
        check(Fixtures.user.equals(Net.uid())&&app.checkSelfPermission("android.permission.INTERNET")!=0,"QA only");
        for(int bits:new int[]{16,24})test(bits,step->note.accept(step+"-"+bits));
    }
    private static void test(int bits,Consumer<String> note)throws Exception{
        Track t=new Track("589621","Тест","BLD","ym:589621","","",12000);
        File target=StreamCache.file(t,"lossless");
        check(target.getParentFile().isDirectory()||target.getParentFile().mkdirs(),"cache");
        Fixtures.ramFormat="flac-mp4-"+bits;
        try{
            try(InputStream input=app.getAssets().open("test.mp3");OutputStream output=new FileOutputStream(target)){
                byte[] b=new byte[8192];int n;while((n=input.read(b))>0)output.write(b,0,n);
            }
            check(StreamCache.find(t)==null,"online ignored legacy MP3");
            put("offline","1");
            check(target.equals(StreamCache.find(t)),"offline preserved MP3");
            put("offline","0");
            note.accept("lossless-legacy-cache");
            Net.Stream stream=Net.source(t,"lossless");
            check("FLAC".equals(stream.label)&&"lossless".equals(stream.tier),"resolver");
            try(StreamCache cache=StreamCache.playback(t,stream,"lossless")){
                check(cache!=null&&cache.persistent(),"stream");
                MediaDataSource audio=cache.decoder();
                check(audio instanceof FlacMp4,"FLAC mapping");
                check(((FlacMp4)audio).seekPoints()>0,"FLAC frame seek index");
                AudioHeader first=cache.audio();
                check(first!=null&&"FLAC".equals(first.codec)&&first.hz>0&&first.bits==bits&&first.channels>0,"signal before playback");
                note.accept("early-signal-"+bits);
                MediaPlayer player=new MediaPlayer();
                try{player.setDataSource(audio);play(player);}
                finally{player.release();}
                note.accept("flac-mp4-stream-seek");
            }
            // Read to EOF independently of platform prefetch/seek strategy.
            try(StreamCache cache=StreamCache.playback(t,stream,"lossless")){
                MediaDataSource audio=cache.decoder();
                byte[] chunk=new byte[9913];
                long pos=0;
                for(int n;(n=audio.readAt(pos,chunk,0,chunk.length))>0;)pos+=n;
                check(pos==audio.getSize()&&pos>65536,"mapped EOF");
                long began=android.os.SystemClock.elapsedRealtime();
                while(!cache.published()&&android.os.SystemClock.elapsedRealtime()-began<15000)Thread.sleep(100);
                check(cache.published(),"cache commit");
            }
            check(target.equals(StreamCache.find(t))&&"FLAC".equals(AudioHeader.inspect(target).codec),"warm cache");
            put("offline","1");
            check(target.equals(StreamCache.find(t)),"offline cache hit");
            MediaPlayer cached=new MediaPlayer();
            try{
                try(RandomAccessFile file=new RandomAccessFile(target,"r")){
                    file.seek(7);
                    AudioHeader local=FlacFile.inspect(file.getFD(),0,file.length());
                    check(local!=null&&local.bits==bits&&local.hz>0&&file.getFilePointer()==7,"descriptor signal and offset");
                    check(FlacFile.bind(cached,file.getFD(),0,file.length()),"cached file");
                }
                play(cached);
            }finally{cached.release();}
            note.accept("flac-mp4-offline-cache-seek");
        }finally{
            put("offline","0");
            Fixtures.ramFormat="";
            target.delete();StreamCache.forget(target);
        }
    }
}
