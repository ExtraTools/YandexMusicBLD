package app.local.yandexmusicbld;

import android.os.SystemClock;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.*;
import static app.local.yandexmusicbld.Core.*;

final class Listening {
    private static final ExecutorService serial=Executors.newSingleThreadExecutor();
    private static String announced="";
    final Track track;
    final String id=UUID.randomUUID().toString(),start=Instant.now().toString(),session=get("session"),station=get("station");
    final boolean wave=on("wave"),cached;
    final int epoch=Net.epoch;
    private boolean sent,paused,seeked,started;
    private long running=-1,accumulated;
    private int position,length;

    Listening(Track item,boolean saved,int duration){
        track=item;cached=saved;length=duration>0?duration:item.ms;
    }
    private long played(){
        long wall=accumulated+(running<0?0:Math.max(0,SystemClock.elapsedRealtime()-running));
        return length==0?wall:Math.min(length,wall);
    }
    void running(int pos){
        if(running<0)running=SystemClock.elapsedRealtime();
        position=pos;
        if(!started){
            started=true;
            if(wave&&!session.isEmpty()&&!announced.equals(session)){
                announced=session;submit("radioStarted","");
            }
            if(wave)submit("trackStarted","");
        }
    }
    void buffering(){
        accumulated=played();running=-1;
    }
    void paused(int pos){
        buffering();paused=true;position=pos;remember();
    }
    void seek(int pos){
        position=pos;seeked=true;remember();
    }
    void interval(int pos){
        position=pos;
        if(!sent&&played()>=30100){sent=true;submit("play","in_progress");}
        remember();
    }
    void end(String reason,int pos){
        if(!started)return;
        buffering();
        boolean finish="finish".equals(reason);
        position=finish&&length>0?length:Math.max(0,pos);
        if(wave&&!"stop".equals(reason))submit(finish?"trackFinished":reason,"");
        submit("play",reason);
        remember();
        if(track.spoken())submit("progress","");
        started=false;
    }
    private void remember(){
        if(epoch!=Net.epoch||!track.spoken()||on("private"))return;
        put(positionKey(track),Integer.toString(length>0&&position+2500>=length?0:Math.max(0,position)));
    }
    static String positionKey(Track t){return "bookmark."+Net.uid()+"."+t.id;}
    private void submit(String kind,String reason){
        if(track.local()||epoch!=Net.epoch||!Net.signed()||on("offline")||on("private"))return;
        long ms=played();int at=position;boolean pause=paused,seek=seeked;
        String time=Instant.now().toString();
        serial.execute(()->Net.run(epoch,()->{
            try{
                if(on("private")||on("offline"))return;
                String plan=call("listen","kind",kind,"signed",1,"id",track.id,"album",track.albumId,"reason",reason,
                    "time",time,"start",start,"playId",id,"pos",at,"played",ms,"length",length,"wave",wave?1:0,
                    "session",session,"station",station,"batch",track.batch,"paused",pause?1:0,"seek",seek?1:0,
                    "episode",track.spoken()?1:0,"cached",cached?1:0);
                if(!plan.isEmpty())Net.event(plan);
            }catch(Exception e){Journal.event("listening_error",e instanceof Net.Status?((Net.Status)e).code:-1);}
        }));
    }
}
