/* This file is part of jobs.c: the media lane serializes all writers.
 * The UI receives only the current playback serial, never a partial file
 * path. A reference can be claimed exactly once. Closing or skipping
 * invalidates that serial; a late network callback cannot restart a song. */
typedef struct {
    PcAudioFeed *feed;
    int disabled,looked,saving;
} Transfer;
static struct {
    PcAudioFeed *available;
    char request[49];
} box;

static void clear_early_locked(void){
    if(box.available)pc_audio_feed_release(box.available);
    box.available=NULL;
    box.request[0]=0;
}
static void early_id_locked(const char *payload){
    size_t n=strcspn(payload,"\t");
    if(n>0&&n<sizeof box.request&&strspn(payload,"0123456789")==n){
        memcpy(box.request,payload,n);
        box.request[n]=0;
    }
}
static int feed_append(void *user,FILE *writer,uint64_t total){
    Transfer *t=user;
    if(t->saving){
        atomic_store_explicit(&save_kib,(int)(total/1024u),memory_order_relaxed);
        return 0;
    }
    if(t->disabled)return 0;
    if(!t->feed){
        t->feed=pc_audio_feed_new(writer);
        if(!t->feed){t->disabled=1;return 0;}
    }
    int ready=pc_audio_feed_publish(t->feed,total);
    if(ready==1){
        char id[49]={0};
        LOCK();
        if(!stopping&&!box.available){
            pc_audio_feed_retain(t->feed);
            box.available=t->feed;
            put_string(id,sizeof id,box.request);
        }
        UNLOCK();
        if(*id)complete("streamReady",copy_string(id),NULL,0);
    }
    return ready;
}
static void feed_finish(void *user,int ok){
    Transfer *t=user;
    if(t->saving&&!ok)atomic_store(&save_kib,0);
    if(t->feed){
        pc_audio_feed_finish(t->feed,ok);
        LOCK();
        if(box.available==t->feed&&(!ok||!*box.request)){
            pc_audio_feed_release(box.available);
            box.available=NULL;
        }
        UNLOCK();
        pc_audio_feed_release(t->feed);
        t->feed=NULL;
    }
}
/* Open only on the UI thread, not in recv_bytes or a device callback. */
int worker_play_early(const char *data){
    const char *tab=strchr(data,'\t');
    if(!tab||tab==data||tab-data>=49)return 0;
    PcAudioFeed *feed=NULL;
    LOCK();
    if(strlen(box.request)==(size_t)(tab-data)&&!strncmp(data,box.request,tab-data)){
        feed=box.available;
        box.available=NULL;
    }
    UNLOCK();
    if(!feed)return 0;
    int64_t duration=strtoll(tab+1,NULL,10);
    int ok=pc_audio_open_feed(feed,duration>0&&duration<=86400000?duration:0);
    pc_audio_feed_release(feed);
    return ok;
}
