/* Audio lifetime stays with the UI thread, not with a window or a page. */
#include "common.h"
#include "pc_audio.h"

static int last_state;
void audio_tick(void){
    int state=pc_audio_tick(os_ticks());
    static uint64_t previous_id;
    uint64_t current=pc_audio_signal(8);
    if(current&&current!=previous_id)debug_metric("pickup",0,0);
    previous_id=current;
    if(state!=last_state){
        last_state=state;
        if(state==PC_ENDED)host_event("ended",NULL);
        if(state==PC_ERROR){debug_metric("audio_error",0,6);host_event("audioError",NULL);}
        if(state==PC_PLAYING||state==PC_PAUSED)host_event("playerState",NULL);
    }
}
uint64_t audio_read(int id){
    if(id==0)return (uint64_t)pc_audio_state();
    if(id>=3)return pc_audio_signal((unsigned)id);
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
    }else if(equal(cmd,"queue")){
        char *end=NULL;
        uint64_t id=strtoull(s,&end,10);
        if(!id||*end!='\t')return 0;
        unsigned long ms=strtoul(end+1,&end,10);
        if(ms>5000||*end!='\t'||!end[1])return 0;
        ok=pc_audio_prepare_next(end+1,id,(unsigned)ms);
        debug_metric("decoder_next",os_ticks()-t,ok);
    }else if(equal(cmd,"outputs")){
        char data[16384],options[16408];
        int selected=pc_audio_outputs(data,sizeof data);
        snprintf(options,sizeof options,"%d\n%s",selected,data);
        host_event("deviceList",options);
    }else if(equal(cmd,"choose")){
        char *end=NULL;
        unsigned long output=strtoul(s,&end,10);
        if(!*s||*end||output>32)return 0;
        ok=pc_audio_choose((unsigned)output);
        debug_metric("output",os_ticks()-t,ok);
    }else if(equal(cmd,"unqueue"))pc_audio_cancel_next();
    else if(equal(cmd,"play")){
        ok=pc_audio_play();
        debug_metric("decoder_play",os_ticks()-t,ok);
    }else if(equal(cmd,"pause"))ok=pc_audio_pause();
    else if(equal(cmd,"seek")){ok=pc_audio_seek(strtoll(s,NULL,10));debug_metric("audio_seek",os_ticks()-t,ok);}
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
