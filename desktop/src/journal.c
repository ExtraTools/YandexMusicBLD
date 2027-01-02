/* Desktop diagnostics only. No raw strings enter the ring or the upload.
 * Disk data is parsed as numbers from a fixed vocabulary before display. */
#include "common.h"
#include <time.h>
#include <zlib.h>
#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
static SRWLOCK journal_gate=SRWLOCK_INIT;
#define ENTER() AcquireSRWLockExclusive(&journal_gate)
#define LEAVE() ReleaseSRWLockExclusive(&journal_gate)
#define SYSTEM_LABEL "Windows"
#else
#include <pthread.h>
static pthread_mutex_t journal_gate=PTHREAD_MUTEX_INITIALIZER;
#define ENTER() pthread_mutex_lock(&journal_gate)
#define LEAVE() pthread_mutex_unlock(&journal_gate)
#define SYSTEM_LABEL "Linux"
#endif

enum { CAPACITY=2048, PAGE_ROWS=7, MAX_TIME=86400000 };
typedef struct { uint32_t at,elapsed;uint16_t kind,code; } Entry;
typedef struct { uint32_t magic,count;Entry entries[CAPACITY]; } Snapshot;
#define MAGIC 0x31444c42u
static struct {const char *name,*title;int boolean;} const tags[]={
    {"first_frame","Первый кадр",1},{"library_scan","Поиск музыки на диске",0},
    {"decoder_open","Открытие файла",1},{"decoder_feed","Буфер потока",1},
    {"decoder_play","Воспроизведение",1},{"artwork","Обложка",1},
    {"restore","Восстановление входа",0},{"login","Вход",0},{"logout","Выход",0},
    {"fetch","Каталог",0},{"favorites","Моя коллекция",0},{"words","Текст песни",0},
    {"like","Избранное",0},{"news","Новости",0},{"updates","Обновления",0},
    {"watch","Ожидание новости",0},{"stream","Получение трека",0},
    {"preload","Предзагрузка",0},{"extend","Моя волна",0},{"continue","Продолжение очереди",0},
    {"audio_seek","Перемотка",1},{"audio_error","Ошибка звука",0},
    {"cache_hit","Трек из кэша",0},{"codec_flac","Аудио · FLAC",0},{"codec_mp3","Аудио · MP3",0},
    {"newsGit","Новости с GitHub",0},{"updatesGit","Обновления с GitHub",0},
    {"report","Отправка отчёта",0},{"start","Запуск BLD",0},{"exit","Закрытие BLD",0},
    /* Append only. Numeric indices are part of the v1 disk format. */
    {"save_track","Сохранение трека",0},{"decoder_next","Подготовка перехода",1},
    {"output","Смена аудиовыхода",1},{"pickup","Переход к треку",0},
    {"mirror_fallback","Резерв обновлений",0},{"news_fallback","Резерв новостей",0}
};
#define N_TAGS (sizeof tags/sizeof tags[0])
static Entry events[CAPACITY];
static unsigned head,count;
static uint64_t changes,checkpoint,last_check;
static int measure,consent,busy;
static Snapshot frozen;
static unsigned failures,filtered,issue_at[CAPACITY];
static char storage[PATH_CAP];

void debug_metric(const char *tag,uint64_t ms,int result){
    unsigned i=0;
    while(i<N_TAGS&&!equal(tag,tags[i].name))i++;
    if(i==N_TAGS||result<0||result>(tags[i].boolean?1:15))return;
    if(measure)fprintf(stderr,"BLD %s %llu %d\n",tag,(unsigned long long)ms,result);
    Entry e={(uint32_t)time(NULL),(uint32_t)(ms>MAX_TIME?MAX_TIME:ms),(uint16_t)i,(uint16_t)result};
    ENTER();
    events[head]=e;head=(head+1)%CAPACITY;
    if(count<CAPACITY)count++;
    ++changes;
    LEAVE();
}
static int valid(const Entry *e){
    return e->kind<N_TAGS&&e->code<=(tags[e->kind].boolean?1:15)&&e->elapsed<=MAX_TIME&&e->at>=1577836800;
}
void journal_start(void){
    measure=getenv("BLD_MEASURE")!=NULL;
    last_check=os_ticks();
    if(join_name(storage,sizeof storage,data_dir,"events-v1.bin")){
        size_t n=0;
        Snapshot *s=(Snapshot*)read_limit(storage,sizeof *s,&n);
        if(s&&n>=8&&s->magic==MAGIC&&s->count<=CAPACITY&&n==8+sizeof(Entry)*s->count){
            for(unsigned i=0;i<s->count;i++)if(valid(&s->entries[i]))events[count++]=s->entries[i];
            head=count%CAPACITY;
        }
        free(s);
    }
    debug_metric("start",0,0);
}
static uint64_t snapshot(Snapshot *s){
    ENTER();
    s->magic=MAGIC;s->count=count;
    for(unsigned i=0;i<count;i++)s->entries[i]=events[(head+CAPACITY-count+i)%CAPACITY];
    uint64_t revision=changes;
    LEAVE();
    return revision;
}
void journal_save(void){
    if(!*storage)return;
    Snapshot s;
    uint64_t revision=snapshot(&s);
    if(atomic_private(storage,&s,8+sizeof(Entry)*s.count)){
        ENTER();checkpoint=revision;LEAVE();
    }
}
void journal_tick(void){
    uint64_t now=os_ticks();
    if(now-last_check<60000)return;
    last_check=now;
    ENTER();int pending=changes!=checkpoint;LEAVE();
    if(pending)(void)worker_command("saveEvents","");
}
static int row(char *line,size_t cap,const Entry *e,int compact){
    time_t ts=(time_t)e->at+10800;
    struct tm tm;
#ifdef _WIN32
    if(gmtime_s(&tm,&ts))return 0;
#else
    if(!gmtime_r(&ts,&tm))return 0;
#endif
    char stamp[32],code[32]="OK";
    if(!strftime(stamp,sizeof stamp,compact?"%H:%M:%S":"%Y-%m-%d %H:%M:%S",&tm))return 0;
    if(tags[e->kind].boolean){
        if(!e->code)strcpy(code,"сбой");
    }else if(e->code==1)strcpy(code,"отмена");
    else if(e->code)snprintf(code,sizeof code,"код %u",(unsigned)e->code);
    int n=snprintf(line,cap,compact?"%s\t%s\t%u мс\t%s":"%s    %s    ·    %u мс    ·    %s",stamp,tags[e->kind].title,(unsigned)e->elapsed,code);
    return n>0&&(size_t)n<cap?n:0;
}
static char *text_report(void){
    if(frozen.count==0)return NULL;
    size_t cap=256+192*frozen.count;
    char *text=malloc(cap);
    if(!text)return NULL;
    int n=snprintf(text,cap,"# YandexMusicBLD · Журнал событий · МСК (UTC+03:00)\n"
        "# BLD 0.2.1 FIX2 / 23 · " SYSTEM_LABEL " · %u\n",(unsigned)frozen.count);
    if(n<=0||(size_t)n>=cap){free(text);return NULL;}
    for(unsigned i=0;i<frozen.count;i++){
        int used=row(text+n,cap-(size_t)n,&frozen.entries[i],0);
        if(!used||(size_t)(n+used+1)>=cap){free(text);return NULL;}
        n+=used;text[n++]='\n';
    }
    text[n]=0;return text;
}
static int page(unsigned index){
    unsigned records=filtered?failures:frozen.count;
    unsigned pages=records?(records+PAGE_ROWS-1)/PAGE_ROWS:1;
    if(index>=pages||!frozen.count)return 0;
    char buf[192*PAGE_ROWS+64];
    int n=snprintf(buf,sizeof buf,"%u\t%u\t%u\t%u\t%u",index,pages,(unsigned)frozen.count,failures,filtered);
    for(unsigned i=index*PAGE_ROWS;i<records&&i<(index+1)*PAGE_ROWS;i++){
        buf[n++]='\n';
        unsigned at=filtered?issue_at[i]:frozen.count-i-1;
        int used=row(buf+n,sizeof buf-(size_t)n,&frozen.entries[at],1);
        if(!used)return 0;
        n+=used;
    }
    host_event("journalView",buf);return 1;
}
void journal_finished(void){busy=0;}
int journal_action(const char *cmd,const char *value){
    if(equal(cmd,"capture")){
        consent=0;snapshot(&frozen);
        failures=0;filtered=equal(value,"issues");
        for(unsigned i=frozen.count;i>0;i--){
            const Entry *e=&frozen.entries[i-1];
            /* A canceled lookup or a normal long-poll timeout is not a failure. */
            if(tags[e->kind].boolean?!e->code:e->code>1&&!(e->code==9&&equal(tags[e->kind].name,"watch")))
                issue_at[failures++]=i-1;
        }
        return page(0);
    }
    if(equal(cmd,"filter")){
        consent=0;filtered=equal(value,"issues");return page(0);
    }
    if(equal(cmd,"page"))return page((unsigned)strtoul(value,NULL,10));
    if(equal(cmd,"confirm"))return consent=!busy&&frozen.count>0;
    if(equal(cmd,"cancel")){consent=0;return 1;}
    if(equal(cmd,"stop"))return busy&&worker_command("cancelReport","");
    if(equal(cmd,"export")){
        char path[PATH_CAP];
        char *text=text_report();
        int ok=text&&join_name(path,sizeof path,data_dir,"BLD-diagnostics.txt")&&atomic_private(path,text,strlen(text));
        free(text);
        if(ok)os_command("reveal",data_dir);
        return ok;
    }
    if(!equal(cmd,"submit")||!consent||busy)return 0;
    consent=0;
    char *text=text_report();
    busy=text&&worker_command("submitReport",text);
    free(text);return busy;
}
/* Compression and TLS run on a worker, never in the render/audio loop. */
unsigned char *journal_gzip(const char *text,size_t *n){
    *n=0;
    size_t size=strlen(text);
    if(!size||size>512*1024)return NULL;
    z_stream z={0};
    if(deflateInit2(&z,Z_BEST_SPEED,Z_DEFLATED,15+16,8,Z_DEFAULT_STRATEGY)!=Z_OK)return NULL;
    uLong cap=deflateBound(&z,(uLong)size);
    unsigned char *p=malloc(cap);
    if(p){
        z.next_in=(Bytef*)text;z.avail_in=(uInt)size;
        z.next_out=p;z.avail_out=(uInt)cap;
        if(deflate(&z,Z_FINISH)==Z_STREAM_END)*n=z.total_out;
        else{free(p);p=NULL;}
    }
    deflateEnd(&z);return p;
}
