/* Independent lazy lanes for media, indexing, the account and public news.
 * Neither a song nor a long poll blocks search, likes or album covers.
 * Only the account thread owns credentials. No worker calls the UI. */
#include "common.h"
#include "bld_service.h"
#include "bld_stream.h"
#include "pc_audio.h"
#include <stdatomic.h>
#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <process.h>
static SRWLOCK gate=SRWLOCK_INIT;
static CONDITION_VARIABLE wake=CONDITION_VARIABLE_INIT;
#define LOCK() AcquireSRWLockExclusive(&gate)
#define UNLOCK() ReleaseSRWLockExclusive(&gate)
#define SIGNAL() WakeAllConditionVariable(&wake)
#define WAIT() SleepConditionVariableSRW(&wake,&gate,INFINITE,0)
typedef HANDLE Thread;
#define THREAD_RESULT unsigned __stdcall
#else
#include <pthread.h>
static pthread_mutex_t gate=PTHREAD_MUTEX_INITIALIZER;
static pthread_cond_t wake=PTHREAD_COND_INITIALIZER;
#define LOCK() pthread_mutex_lock(&gate)
#define UNLOCK() pthread_mutex_unlock(&gate)
#define SIGNAL() pthread_cond_broadcast(&wake)
#define WAIT() pthread_cond_wait(&wake,&gate)
typedef pthread_t Thread;
#define THREAD_RESULT void *
#endif
char *scan_music(const char *path,int *status);
void scan_cancel(void);
char *read_lrc(const char *path);
unsigned char *read_tile(const char *path,int cover,int side);

typedef struct Task {
    struct Task *next;
    char cmd[40];
    char *payload;
    int priority;
} Task;
typedef struct Answer {
    struct Answer *next;
    char name[64];
    char *text;
    unsigned char *tile;
    int side;
} Answer;
static struct Lane{
    Task *first;
    int pending,running,priority;
    char active[40];
    /* Identity of the in-flight prefetch, copied before process() splits
     * the payload. Only read/written under gate. */
    char prefetch[128];
    Thread thread;
} local,network,media,bulletins,artwork,diagnostics;
static Answer *results,*last;
static BldService *service,*transfer,*reader,*pictures,*reporter;
static int stopping;
/* Protected by gate. Distinguish a user cancellation from a transfer
 * displaced by higher-priority playback on the same media lane. */
static int save_yielded;
/* A single manual transfer can be in flight. The download panel samples
 * this counter on its own UI tick. No events or wakeups for each chunk. */
static _Atomic int save_kib;
int worker_save_progress(void){return atomic_load_explicit(&save_kib,memory_order_relaxed);}
/* Only the network worker owns committed_login. A cancel may arrive after
 * the vault write but before the matching UI event. Undo only that grant. */
static char committed_login[49],discard_login[49];
static void complete(const char *name,char *text,unsigned char *tile,int side){
    Answer *a=calloc(1,sizeof *a);
    if(!a){free(text);free(tile);return;}
    put_string(a->name,sizeof a->name,name);a->text=text;a->tile=tile;a->side=side;
    LOCK();
    if(last)last->next=a;else results=a;
    last=a;
    UNLOCK();
    os_wake();
}
#include "early.h"
#include "resolve.h"
#include "downloads.h"
static char *field(char **tail){
    if(!*tail)return "";
    char *start=*tail;*tail=strchr(start,'\t');
    if(*tail)*(*tail)++=0;
    return start;
}
static void code_callback(void *user,const char *code,unsigned lifetime){
    char buf[192];
    uint64_t deadline=os_ticks()+(uint64_t)lifetime*1000u;
    snprintf(buf,sizeof buf,"%.48s\t%.64s\t%llu",(char*)user,code,(unsigned long long)deadline);
    complete("authCode",copy_string(buf),NULL,0);
}
static void answer(const char *cmd,const char *id,int status,const char *data){
    char label[64];snprintf(label,sizeof label,"result.%s",cmd);
    if(!data)data="";
    size_t n=strlen(data);
    if(n>31u*1024u*1024u||strlen(id)>48){data="";status=BLD_LIMIT;n=0;}
    char *s=malloc(n+96);if(!s)return;
    snprintf(s,n+96,"%.48s\t%d\n%s",id,status,data);
    complete(label,s,NULL,0);
}
static void process(Task *task){
    uint64_t start=os_ticks();
    char *cmd=task->cmd,*rest=task->payload;
    if(equal(cmd,"saveEvents")){journal_save();return;}
    if(equal(cmd,"submitReport")){
        size_t length=0;
        unsigned char *archive=journal_gzip(rest,&length);
        BldText receipt={0};
        int status=archive&&reporter?bld_report(reporter,archive,length,&receipt):BLD_MEMORY;
        free(archive);
        debug_metric("report",os_ticks()-start,status);
        answer("report","0",status,receipt.data);
        bld_free(&receipt);return;
    }
    char *id=field(&rest);
    if(!rest)rest="";
    if(equal(cmd,"touch")){
        bld_touch_audio(transfer,id);
        debug_metric("cache_hit",0,0);
        if(strlen(id)>5)debug_metric(equal(id+strlen(id)-5,".flac")?"codec_flac":"codec_mp3",0,0);
        return;
    }
    if(equal(cmd,"scan")){
        int status=0;char *list=scan_music(rest,&status);
        answer(cmd,id,status,list);free(list);debug_metric("library_scan",os_ticks()-start,status);return;
    }
    if(equal(cmd,"saved")){
        char folder[PATH_CAP];
        int status=saved_folder(folder,0);
        char *list=status==BLD_OK?scan_music(folder,&status):NULL;
        answer(cmd,id,status==BLD_UNAVAILABLE?BLD_OK:status,list);
        free(list);return;
    }
    if(equal(cmd,"lrc")){
        char *text=read_lrc(rest);
        answer(cmd,id,text?0:BLD_UNAVAILABLE,text);free(text);return;
    }
    if(equal(cmd,"art")||equal(cmd,"cover")){
        char *sz=field(&rest);int side=equal(sz,"large")?544:equal(sz,"card")?240:104;
        unsigned char *tile=NULL;
        if(rest&&equal(cmd,"art"))tile=read_tile(rest,0,side);
        if(rest&&equal(cmd,"cover")&&pictures){
            for(int attempt=0;attempt<2&&!tile;++attempt){
                BldText path={0};
                int status=bld_cover(pictures,rest,&path);
                if(status==BLD_OK&&path.data){
                    tile=read_tile(path.data,1,side);
                    if(!tile)bld_discard_cover(pictures,path.data);
                }
                bld_free(&path);
                if(status!=BLD_OK)break;
            }
        }
        debug_metric("artwork",os_ticks()-start,tile!=NULL);
        complete("tile",copy_string(id),tile,side);
        return;
    }
    int status=BLD_UNAVAILABLE;
    BldText out={0};
    if(equal(cmd,"stream")||equal(cmd,"preload")||equal(cmd,"saveTrack")){
        char *track=field(&rest);
        char *quality=field(&rest);
        int save=equal(cmd,"saveTrack");
        Transfer t={.saving=save};
        if(save)atomic_store(&save_kib,0);
        char scope[65];
        LOCK();memcpy(scope,media_scope,sizeof scope);UNLOCK();
        const BldProgress progress={&t,feed_append,feed_finish,lookup_audio,scope};
        if(equal(cmd,"preload")&&!bld_can_preload(transfer))status=BLD_LIMIT;
        else if(transfer)status=bld_cache_progress(transfer,track,quality,&out,&progress);
        if(t.feed)feed_finish(&t,0);
        if(status==BLD_OK&&out.len>5){
            if(!t.looked)debug_metric("cache_hit",os_ticks()-start,0);
            debug_metric(equal(out.data+out.len-5,".flac")?"codec_flac":"codec_mp3",os_ticks()-start,0);
        }
        if(save){
            if(status==BLD_OK){
                atomic_store(&save_kib,-2);
                status=save_track_file(out.data,track,rest?rest:"");
            }
            bld_free(&out);
            if(status==BLD_CANCELLED){
                LOCK();
                if(save_yielded)status=SAVE_YIELDED;
                UNLOCK();
            }
            answer(cmd,id,status,"");
            debug_metric("save_track",os_ticks()-start,status);
            return;
        }
    }else if(equal(cmd,"watch")){
        if(reader)status=bld_watch(reader,rest,&out);
    }else if(equal(cmd,"news")||equal(cmd,"updates")){
        BldService *source=equal(cmd,"news")?reader:service;
        if(source){
            if(!equal(rest,"github"))status=bld_mirror(source,cmd,&out);
            if(status!=BLD_OK&&status!=BLD_CANCELLED){
                bld_free(&out);
                if(!equal(rest,"github"))debug_metric(equal(cmd,"updates")?"mirror_fallback":"news_fallback",os_ticks()-start,status);
                status=bld_public(source,cmd,&out);
                debug_metric(equal(cmd,"updates")?"updatesGit":"newsGit",os_ticks()-start,status);
                answer(equal(cmd,"updates")?"updatesGit":"newsGit",id,status,out.data);
                bld_free(&out);return;
            }
        }
    }else if(service){
        if(equal(cmd,"restore"))status=bld_restore(service,&out);
        else if(equal(cmd,"login")){
            status=bld_login(service,code_callback,id,&out);
            if(status==BLD_OK)put_string(committed_login,sizeof committed_login,id);
        }else if(equal(cmd,"logout")){
            committed_login[0]=0;
            status=bld_logout(service);
        }
        else if(equal(cmd,"favorites"))status=bld_fetch(service,"likes","","",&out);
        else if(equal(cmd,"fetch")||equal(cmd,"extend")||equal(cmd,"continue")){
            char *kind=field(&rest);char *entity=field(&rest);
            status=bld_fetch(service,kind,entity,rest?rest:"",&out);
        }else if(equal(cmd,"words")){
            char *track=field(&rest);
            status=bld_fetch(service,"lyrics",track,rest?rest:"LRC",&out);
        }else if(equal(cmd,"like")){
            char *track=field(&rest);
            status=bld_like(service,track,rest&&equal(rest,"1"));
        }
    }
    if(equal(cmd,"restore")||equal(cmd,"login"))remember_scope(status);
    answer(cmd,id,status,out.data);bld_free(&out);
    debug_metric(cmd,os_ticks()-start,status);
}
static THREAD_RESULT loop_worker(void *arg){
    struct Lane *lane=arg;
    BldService *session=NULL;
    if(lane!=&local){
        BldOptions opt={data_dir,cache_dir};
        session=bld_create(&opt);
        LOCK();
        if(lane==&network)service=session;
        else if(lane==&bulletins)reader=session;
        else if(lane==&artwork)pictures=session;
        else if(lane==&diagnostics)reporter=session;
        else transfer=session;
        UNLOCK();
    }
    for(;;){
        LOCK();
        while(!stopping&&!lane->first&&!(lane==&network&&(pending_lookup||*discard_login)))WAIT();
        if(stopping){UNLOCK();break;}
        if(lane==&network&&*discard_login){
            int remove=equal(committed_login,discard_login);
            discard_login[0]=0;
            if(remove){committed_login[0]=0;memset(media_scope,0,sizeof media_scope);}
            UNLOCK();
            if(remove&&session&&bld_forget_local(session)!=BLD_OK)
                answer("logout","0",BLD_STORAGE,"");
            continue;
        }
        if(lane==&network&&pending_lookup){
            serve_lookup_locked();
            UNLOCK();
            continue;
        }
        Task *job=lane->first;lane->first=job->next;--lane->pending;
        put_string(lane->active,sizeof lane->active,job->cmd);
        lane->prefetch[0]=0;
        if(lane==&media)save_yielded=0;
        if(equal(job->cmd,"stream")||equal(job->cmd,"preload")){
            clear_early_locked();
            if(equal(job->cmd,"stream"))early_id_locked(job->payload);
        }
        if(equal(job->cmd,"preload")){
            const char *key=strchr(job->payload,'\t');
            if(key&&strlen(key+1)<sizeof lane->prefetch)put_string(lane->prefetch,sizeof lane->prefetch,key+1);
        }
        bld_job_begin(session);
        lane->priority=job->priority;UNLOCK();
        process(job);
        LOCK();
        bld_job_end(session);
        lane->active[0]=0;lane->priority=0;UNLOCK();
        free(job->payload);free(job);
    }
    return 0;
}
static int start_lane(struct Lane *lane){
    if(lane->running)return 1;
#ifdef _WIN32
    lane->thread=(HANDLE)_beginthreadex(NULL,0,loop_worker,lane,0,NULL);
    if(!lane->thread)return 0;
#else
    if(pthread_create(&lane->thread,NULL,loop_worker,lane))return 0;
#endif
    lane->running=1;return 1;
}
static void purge(struct Lane *lane,const char *cmd){
    Task **p=&lane->first;
    while(*p){
        Task *t=*p;
        if(!cmd||equal(t->cmd,cmd)){
            *p=t->next;free(t->payload);free(t);--lane->pending;
        }else p=&t->next;
    }
}
int worker_command(const char *cmd,const char *value){
    if(equal(cmd,"cancelSave")){
        /* The UI hands us only the queue head. Cancelling a waiting save
         * must never interrupt the current track or a foreground lookup. */
        int queued=0;
        LOCK();
        if(equal(media.active,"saveTrack"))cancel_media_locked();
        for(Task *p=media.first;p;p=p->next)if(equal(p->cmd,"saveTrack"))queued=1;
        if(queued)purge(&media,"saveTrack");
        UNLOCK();
        if(queued)answer("saveTrack",value,BLD_CANCELLED,"");
        return 1;
    }
    if(equal(cmd,"cancelReport")){
        int queued=0;
        LOCK();
        if(reporter&&equal(diagnostics.active,"submitReport"))bld_cancel(reporter);
        for(Task *p=diagnostics.first;p;p=p->next)if(equal(p->cmd,"submitReport"))queued=1;
        if(queued)purge(&diagnostics,"submitReport");
        UNLOCK();
        if(queued)answer("report","0",BLD_CANCELLED,"");
        return 1;
    }
    if(equal(cmd,"cancelNews")){
        LOCK();
        if(reader)bld_cancel(reader);
        purge(&bulletins,NULL);
        UNLOCK();return 1;
    }
    if(equal(cmd,"device"))return bld_open_device()==BLD_OK;
    if(equal(cmd,"cancelPreload")){
        LOCK();
        /* An early feed promoted by a tap is already the current song. */
        if(equal(media.active,"preload")&&!*box.request)cancel_media_locked();
        purge(&media,"preload");
        UNLOCK();return 1;
    }
    if(equal(cmd,"cancelStream")){
        LOCK();
        if(equal(media.active,"stream")||(equal(media.active,"preload")&&*box.request))cancel_media_locked();
        clear_early_locked();
        purge(&media,"stream");
        UNLOCK();return 1;
    }
    if(equal(cmd,"cancel")){
        LOCK();
        if(service&&equal(network.active,"login"))bld_cancel(service);
        purge(&network,"login");
        if(!*discard_login&&*value&&strlen(value)<sizeof discard_login)
            put_string(discard_login,sizeof discard_login,value);
        SIGNAL();UNLOCK();return 1;
    }
    struct Lane *lane=equal(cmd,"scan")||equal(cmd,"saved")||equal(cmd,"art")||equal(cmd,"lrc")?&local:
        equal(cmd,"submitReport")||equal(cmd,"saveEvents")?&diagnostics:
        equal(cmd,"cover")?&artwork:
        equal(cmd,"news")||equal(cmd,"watch")?&bulletins:
        equal(cmd,"stream")||equal(cmd,"preload")||equal(cmd,"touch")||equal(cmd,"saveTrack")?&media:&network;
    if(strlen(cmd)>=sizeof lane->active||strlen(value)>(equal(cmd,"watch")?1550050u:equal(cmd,"submitReport")?524288u:262144u))return 0;
    Task *task=calloc(1,sizeof *task);if(!task)return 0;
    put_string(task->cmd,sizeof task->cmd,cmd);
    task->payload=copy_string(value);if(!task->payload){free(task);return 0;}
    task->priority=(equal(cmd,"cover")||equal(cmd,"art"))?1:
        equal(cmd,"news")?2:equal(cmd,"preload")?3:equal(cmd,"stream")?6:equal(cmd,"logout")?7:4;
    LOCK();
    /* Independent, credential-free image downloads. A playing tile and
     * full player go ahead of thumbnails left behind by a fast scroll. */
    if(lane==&artwork||equal(cmd,"art")){
        if(strstr(value,"\tplaying\t")||strstr(value,"\tlarge\t"))task->priority=3;
        for(Task *other=lane->first;other;other=other->next){
            if(equal(cmd,other->cmd)&&equal(value,other->payload)){
                UNLOCK();free(task->payload);free(task);return 1;
            }
        }
    }
    if(lane==&bulletins){
        /* Manual refresh supersedes a pending poll. A late reply carries
         * its original serial and cannot overwrite the user's new request. */
        if(reader&&lane->active[0])bld_cancel(reader);
        purge(lane,NULL);
    }
    if(equal(cmd,"saved"))purge(lane,"saved");
    if(equal(cmd,"scan")){scan_cancel();purge(lane,"scan");purge(lane,"art");}
    if(equal(cmd,"logout")){
        if(pictures)bld_cancel(pictures);
        /* Reports contain no account state. A confirmed submission must
         * still deliver its result so the view can leave the busy state. */
        purge(&artwork,NULL);
        memset(media_scope,0,sizeof media_scope);
        clear_early_locked();
        cancel_media_locked();
        purge(&media,NULL);
        if(service){bld_cancel(service);}purge(&network,NULL);
    }
    if(equal(cmd,"fetch")||equal(cmd,"extend")||equal(cmd,"continue")||equal(cmd,"stream")||equal(cmd,"preload")){
        purge(lane,cmd);
        if(equal(cmd,"stream"))purge(lane,"preload");
    }
    if(lane==&network&&service&&network.active[0]){
        if((task->priority>=3&&network.priority==1)||
           (equal(cmd,"fetch")&&equal(network.active,"fetch")))bld_cancel(service);
    }
    if(lane==&media){
        const char *key=strchr(value,'\t');
        int same=equal(media.active,"preload")&&media.prefetch[0]&&key&&equal(key+1,media.prefetch);
        /* A tap on an active preload promotes it. Keep a queued lookup for
         * its committed path. No second HTTP request is made on success. */
        if(equal(cmd,"stream")&&media.active[0]&&!same){
            if(equal(media.active,"saveTrack"))save_yielded=1;
            cancel_media_locked();
        }
        yield_background_locked(equal(cmd,"stream"));
    }
    if(stopping||(lane==&media&&!network.running)||lane->pending>=(task->priority>=4?128:72)||!start_lane(lane)){
        UNLOCK();free(task->payload);free(task);return 0;
    }
    if(equal(cmd,"stream")&&equal(lane->active,"preload")&&lane->prefetch[0]){
        const char *key=strchr(value,'\t');
        if(key&&equal(key+1,lane->prefetch)){
            early_id_locked(value);
            if(box.available&&*box.request)host_event("streamReady",box.request);
        }
    }
    if(equal(cmd,"saveTrack"))atomic_store(&save_kib,-1);
    Task **where=&lane->first;
    while(*where&&(*where)->priority>=task->priority)where=&(*where)->next;
    task->next=*where;*where=task;++lane->pending;SIGNAL();UNLOCK();return 1;
}
void worker_start(void){}
void worker_collect(void){
    LOCK();Answer *result=results;results=last=NULL;UNLOCK();
    while(result){
        Answer *a=result;result=a->next;
        if(equal(a->name,"result.report"))journal_finished();
        if(a->tile)render_upload(a->text,a->side,a->side,a->tile);
        if(equal(a->name,"tile")&&!a->tile)post_event("miss",a->text);
        else post_event(a->name,a->text);
        free(a);
    }
}
void worker_shutdown(void){
    LOCK();stopping=1;scan_cancel();
    int forget=equal(network.active,"logout");
    for(Task *t=network.first;t;t=t->next)if(equal(t->cmd,"logout"))forget=1;
    if(service)bld_cancel(service);
    if(reader)bld_cancel(reader);
    if(pictures)bld_cancel(pictures);
    if(reporter)bld_cancel(reporter);
    purge(&diagnostics,NULL);
    purge(&artwork,NULL);
    purge(&bulletins,NULL);
    cancel_media_locked();
    purge(&network,NULL);purge(&local,NULL);purge(&media,NULL);SIGNAL();UNLOCK();
    struct Lane *lanes[]={&local,&network,&media,&bulletins,&artwork,&diagnostics};
    for(size_t i=0;i<sizeof lanes/sizeof *lanes;++i){
        struct Lane *p=lanes[i];if(!p->running)continue;
#ifdef _WIN32
        WaitForSingleObject(p->thread,INFINITE);CloseHandle(p->thread);
#else
        pthread_join(p->thread,NULL);
#endif
    }
    clear_early_locked();
    /* Do not discard an explicitly requested sign-out if the user closed
     * the window in the same event batch. Never start a new HTTP request. */
    if(service&&(forget||(*discard_login&&equal(discard_login,committed_login))))(void)bld_forget_local(service);
    if(service)bld_destroy(service);
    if(transfer)bld_destroy(transfer);
    if(reader)bld_destroy(reader);
    if(pictures)bld_destroy(pictures);
    if(reporter)bld_destroy(reporter);
    worker_collect();
}
