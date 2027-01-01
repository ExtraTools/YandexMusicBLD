/* Blood owns model, event policy and layout. The host adapts raw pointers,
 * coalesces motion, and queues typed OS/worker replies as bounded UTF-8. */
#include "common.h"
#include <errno.h>
#include <time.h>
#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <wchar.h>
#else
#include <unistd.h>
#include <fcntl.h>
#include <sys/stat.h>
#endif

char data_dir[PATH_CAP],cache_dir[PATH_CAP],music_dir[PATH_CAP];
static char exe_dir[PATH_CAP],settings_path[PATH_CAP],queue_path[PATH_CAP];
int px_w,px_h,px_dpi;
uint32_t *pixels;
const char *host_base(void){return exe_dir;}

#ifdef _WIN32
static wchar_t *wide(const char *s){
    int n=MultiByteToWideChar(CP_UTF8,MB_ERR_INVALID_CHARS,s,-1,NULL,0);if(!n)return NULL;
    wchar_t *w=malloc((size_t)n*sizeof *w);
    if(w&&!MultiByteToWideChar(CP_UTF8,MB_ERR_INVALID_CHARS,s,-1,w,n)){free(w);return NULL;}
    return w;
}
#endif
FILE *utf_open(const char *path,const char *mode){
#ifdef _WIN32
    wchar_t *p=wide(path),*m=wide(mode);
    FILE *f=p&&m?_wfopen(p,m):NULL;free(p);free(m);return f;
#else
    return fopen(path,mode);
#endif
}
unsigned char *read_limit(const char *path,size_t max,size_t *len){
    *len=0;FILE *f=utf_open(path,"rb");if(!f)return NULL;
    if(fseek(f,0,SEEK_END)){fclose(f);return NULL;}
    long n=ftell(f);if(n<0||(size_t)n>max||fseek(f,0,SEEK_SET)){fclose(f);return NULL;}
    unsigned char *p=malloc((size_t)n+1);
    if(p){if(fread(p,1,(size_t)n,f)!=(size_t)n){free(p);p=NULL;}else{p[n]=0;*len=(size_t)n;}}
    fclose(f);return p;
}
int atomic_private(const char *path,const void *buf,size_t size){
    if(strlen(path)>PATH_CAP-10)return 0;
    char *tmp=malloc(strlen(path)+8);if(!tmp)return 0;
    sprintf(tmp,"%s.tmp",path);
#ifdef _WIN32
    wchar_t *from=wide(tmp),*to=wide(path);free(tmp);
    if(!from||!to){free(from);free(to);return 0;}
    FILE *f=_wfopen(from,L"wb");
    int ok=0;
    if(f){
        ok=fwrite(buf,1,size,f)==size;
        if(fclose(f))ok=0;
        if(ok)ok=MoveFileExW(from,to,MOVEFILE_REPLACE_EXISTING|MOVEFILE_WRITE_THROUGH)!=0;
        if(!ok)DeleteFileW(from);
    }
    free(from);free(to);return ok;
#else
    int fd=open(tmp,O_WRONLY|O_CREAT|O_TRUNC|O_NOFOLLOW|O_CLOEXEC,0600);
    if(fd<0){free(tmp);return 0;}
    size_t off=0;
    while(off<size){
        ssize_t n=write(fd,(const char*)buf+off,size-off);
        if(n<0&&errno==EINTR)continue;
        if(n<=0)break;
        off+=(size_t)n;
    }
    int ok=close(fd)==0&&off==size&&!rename(tmp,path);
    if(!ok)unlink(tmp);
    free(tmp);return ok;
#endif
}
#include "favorites.h"

typedef struct {int x0,y0,x1,y1;char id[96];int cursor;} Hit;
static Hit hits[512],held;
static int nhit,mx=-1,my=-1,visible=1,dirty=1,dragging;
static char hover[96];
struct Message{char type[96];char *value;};
#define EVENT_COUNT 512
static struct Message messages[EVENT_COUNT];
static unsigned head,tail;
static uint64_t boot;
static int ready;
static int active_audio;
int host_playing(void){return active_audio;}
void post_event(const char *type,char *s){
    if(!type||!*type||strlen(type)>=96){free(s);return;}
    if(head!=tail){
        unsigned i=(tail-1)%EVENT_COUNT;
        if((equal(type,"resize")||equal(type,"seek")||equal(type,"volume"))&&equal(messages[i].type,type)){
            free(messages[i].value);messages[i].value=s;return;
        }
    }
    if(tail-head>=EVENT_COUNT){free(s);return;}
    struct Message *m=&messages[tail++%EVENT_COUNT];
    put_string(m->type,sizeof m->type,type);m->value=s;
}
void host_event(const char *kind,const char *s){post_event(kind,s?copy_string(s):NULL);}
void host_hidden(int hidden){
    if(visible!=!hidden){visible=!hidden;dirty=1;host_event(hidden?"hide":"show",NULL);}
}
void host_size(int w,int h,int dpi){
    if(w<=0||h<=0||w>16384||h>16384||(uint64_t)w*h>50331648)return;
    dpi=between(dpi,72,576);
    if(px_w==w&&px_h==h&&px_dpi==dpi)return;
#ifdef __linux__
    uint32_t *p=os_canvas(w,h,pixels);
    if(!p)return;
#else
    uint32_t *p=calloc((size_t)w*h,sizeof *p);if(!p)return;
    free(pixels);
#endif
    pixels=p;px_w=w;px_h=h;px_dpi=dpi;dirty=1;nhit=0;
    dragging=0;hover[0]=0;
    host_event("resize",NULL);
}
void host_paint(void){if(pixels&&visible)os_present(pixels,px_w,px_h,0,0,px_w,px_h);}
static Hit *hit_at(int x,int y){
    for(int i=nhit-1;i>=0;--i){
        Hit *h=&hits[i];
        if(x>=h->x0&&y>=h->y0&&x<h->x1&&y<h->y1)return h;
    }
    return NULL;
}
int host_drag(int x,int y){return x>=0&&y>=0&&y<px(42)&&!hit_at(x,y);}
static void sync_pointer(void){
    Hit *h=hit_at(mx,my);
    if(!h&&!hover[0])return;
    if(!h||!equal(hover,h->id)){
        put_string(hover,sizeof hover,h?h->id:"");dirty=1;
        os_cursor(h?(h->cursor==2?2:1):0);
    }
}
static void emit_ratio(const Hit *h,int x){
    int range=hi(1,h->x1-h->x0-(equal(h->id,"volume")?1:0));
    int position=between(x-h->x0,0,range);
    char text[24];snprintf(text,sizeof text,"%d",position*10000/range);
    host_event(h->id,text);
}
void host_pointer(enum Pointer kind,int x,int y,int dy){
    mx=x;my=y;
    Hit *h=hit_at(x,y);
    if(kind==M_SCROLL){
        int volume=h&&(equal(h->id,"volume")||equal(h->id,"mute")||equal(h->id,"volumeOpen"));
        host_event(volume?"volumeWheel":"scroll",dy<0?"-1":"1");
    }else if(kind==M_DOWN&&h){
        held=*h;dragging=1;dirty=1;
        if(held.cursor==3)emit_ratio(&held,x);
    }else if(kind==M_RIGHT&&h){
        host_event("context",h->id);
    }else if(kind==M_UP&&dragging){
        if(held.cursor==3)emit_ratio(&held,x);
        else if(h&&equal(h->id,held.id))host_event(h->id,NULL);
        dragging=0;dirty=1;
    }else if(kind==M_MOVE&&dragging&&held.cursor==3){
        emit_ratio(&held,x);
    }
    if(!dragging||held.cursor!=3)sync_pointer();
}
void pc_hit(const uint8_t *id,size_t size,int32_t x,int32_t y,int32_t w,int32_t h,int32_t cursor){
    if(!size||size>=96||nhit>=512||w<=0||h<=0)return;
    Hit *hit=&hits[nhit++];
    memcpy(hit->id,id,size);hit->id[size]=0;hit->cursor=cursor;
    hit->x0=px(x);hit->x1=px(x+w);hit->y0=px(y);hit->y1=px(y+h);
    if(!render_crop(&hit->x0,&hit->y0,&hit->x1,&hit->y1))--nhit;
}
uint64_t pc_hot(const uint8_t *id,size_t size){
    if(!size||size>=96)return 0;
    if(dragging&&strlen(held.id)==size&&!memcmp(held.id,id,size))return 2;
    return strlen(hover)==size&&!memcmp(hover,id,size);
}
int32_t pc_get(int32_t key){
    switch(key){
        case 0:return dp(px_w);
        case 1:return dp(px_h);
        case 2:return visible;
        case 3:return px_dpi;
        case 4:
#ifdef _WIN32
            return 1;
#else
            return 0;
#endif
        case 5:return dp(mx);
        case 6:return dp(my);
        case 7:return (int)(tail-head);
        case 8:return (int32_t)time(NULL);
        case 9:return worker_save_progress();
    }
    return 0;
}
uint64_t pc_clock(void){return os_ticks();}
uint64_t pc_open(void){
    boot=os_ticks();
    if(!os_dirs(exe_dir,data_dir,cache_dir,music_dir,PATH_CAP)||!join_name(settings_path,sizeof settings_path,data_dir,"desktop.ini"))return 0;
    if(os_create()!=1||!pixels){os_destroy();return 0;}
    journal_start();render_init();
    worker_start();ready=1;
    size_t n=0;char *v=(char*)read_limit(settings_path,1024*1024,&n);
    load_stars();
    post_event("restore",v);
    if(join_name(queue_path,sizeof queue_path,data_dir,"queue-v1.tsv")){
        char *q=(char *)read_limit(queue_path,1024*1024,&n);
        if(q&&n&&!memchr(q,0,n))post_event("savedQueue",q);
        else free(q);
    }
    host_event("music",music_dir);
    return 1;
}
void pc_close(void){
    if(ready){audio_command("close","");worker_shutdown();debug_metric("exit",os_ticks()-boot,0);journal_save();render_close();os_destroy();}
    while(head!=tail)free(messages[head++%EVENT_COUNT].value);
    free(pixels);pixels=NULL;
}
uint64_t pc_audio(uint64_t field){
    uint64_t v=audio_read((int)field);
    if(field==0)active_audio=v==1||v==5;
    return v;
}
uint64_t pc_command(const uint8_t *key,size_t nk,const uint8_t *data,size_t len){
    if(!nk||nk>=64||len>16u*1024u*1024u||memchr(key,0,nk)||memchr(data,0,len))return 0;
    char cmd[64];memcpy(cmd,key,nk);cmd[nk]=0;
    char *value=copy_bytes(data,len);if(!value)return 0;
    int r;
    if(equal(cmd,"persist"))r=len<=1024*1024&&atomic_private(settings_path,value,len);
    else if(equal(cmd,"stars")||equal(cmd,"star"))r=write_stars(value,len,equal(cmd,"star"));
    else if(equal(cmd,"resumeQueue"))r=*queue_path&&len<=1024*1024&&atomic_private(queue_path,value,len);
    else if(equal(cmd,"cacheNews")||equal(cmd,"newsCache")){
        char path[PATH_CAP];
        r=join_name(path,sizeof path,cache_dir,"announcements-v2.dat");
        if(r&&equal(cmd,"cacheNews"))r=len<=1550050&&atomic_private(path,value,len);
        else if(r){
            size_t n=0;
            char *raw=(char *)read_limit(path,1550050,&n);
            if(raw)post_event("cachedNews",raw);
        }
    }
    else if(!strncmp(cmd,"journal.",8))r=journal_action(cmd+8,value);
    else if(equal(cmd,"job.submitReport")||equal(cmd,"job.cancelReport")||equal(cmd,"job.saveEvents"))r=0;
    else if(!strncmp(cmd,"audio.",6))r=audio_command(cmd+6,value);
    else if(!strncmp(cmd,"job.",4))r=worker_command(cmd+4,value);
    else r=os_command(cmd,value);
    free(value);return r>0;
}
uint64_t pc_wait(uint64_t wait_ms){
    journal_tick();worker_collect();audio_tick();
    unsigned timeout=tail!=head||(dirty&&visible)?0:lo((int)wait_ms,1000);
    os_pump(timeout);worker_collect();audio_tick();
    if(head!=tail){
        struct Message *m=&messages[head%EVENT_COUNT];
        return strlen(m->type)+1+(m->value?strlen(m->value):0);
    }
    return 0;
}
uint64_t pc_next(uint8_t *buffer,size_t cap){
    if(head==tail)return 0;
    struct Message *m=&messages[head%EVENT_COUNT];size_t a=strlen(m->type),b=m->value?strlen(m->value):0;
    size_t n=a+b+1;
    if(n<=cap){
        memcpy(buffer,m->type,a);buffer[a]='\n';
        if(b)memcpy(buffer+a+1,m->value,b);
    }
    free(m->value);m->value=NULL;++head;return n;
}
int32_t pc_redraw(void){return dirty&&visible;}
void pc_begin(int32_t tick){
#ifdef __linux__
    os_reuse();
#endif
    render_start(tick&&!dirty);
    nhit=0;dirty=0;render_clip(0,0,px_w,px_h);
}
void pc_end(void){
    sync_pointer();if(pixels&&visible)render_present();
    static int painted=0;
    if(!painted){painted=1;debug_metric("first_frame",os_ticks()-boot,1);}
}
