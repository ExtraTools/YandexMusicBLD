/* Audio lifetime stays with the UI thread, not with a window or a page. */
#include "common.h"
#include "pc_audio.h"

static int last_state;
void audio_tick(void){
    int state=pc_audio_tick(os_ticks());
    if(state!=last_state){
        last_state=state;
        if(state==PC_ENDED)host_event("ended",NULL);
        if(state==PC_ERROR)host_event("audioError",NULL);
        if(state==PC_PLAYING||state==PC_PAUSED)host_event("playerState",NULL);
    }
}
uint64_t audio_read(int id){
    if(id==0)return (uint64_t)pc_audio_state();
    int64_t n=id==1?pc_audio_position():pc_audio_duration();
    return n>0?(uint64_t)n:0;
}
int audio_command(const char *cmd,const char *s){
    uint64_t t=os_ticks();
    int ok=1;
    if(equal(cmd,"open")){
        last_state=PC_CLOSED;
        ok=pc_audio_open(s);
        debug_metric("decoder_open",os_ticks()-t,ok);
    }else if(equal(cmd,"feed")){
        last_state=PC_CLOSED;
        ok=worker_play_early(s);
        debug_metric("decoder_feed",os_ticks()-t,ok);
    }else if(equal(cmd,"play")){
        ok=pc_audio_play();
        debug_metric("decoder_play",os_ticks()-t,ok);
    }else if(equal(cmd,"pause"))ok=pc_audio_pause();
    else if(equal(cmd,"seek"))ok=pc_audio_seek(strtoll(s,NULL,10));
    else if(equal(cmd,"volume"))pc_audio_volume(between(atoi(s),0,100));
    else if(equal(cmd,"close")){pc_audio_close();last_state=PC_CLOSED;}
    else if(equal(cmd,"eq"))pc_audio_eq(s,100);
    else return 0;
#ifdef __linux__
    if(ok&&equal(cmd,"volume"))os_command("mediaVolume",s);
    if(ok&&equal(cmd,"seek"))os_command("mediaSeek",s);
#endif
    return ok;
}
void media_levels(float *levels){pc_audio_levels(levels);}
void pc_levels(float *dst,size_t n){if(n==4)pc_audio_levels(dst);}
