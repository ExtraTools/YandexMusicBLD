#ifndef _WIN32
#define _POSIX_C_SOURCE 200809L
#include "internal.h"
#include <sys/stat.h>
#include <sys/statvfs.h>
#include <sys/wait.h>
#include <sys/random.h>
#include <unistd.h>
#include <fcntl.h>
#include <pthread.h>
#include <spawn.h>
#include <dlfcn.h>
#include <strings.h>
#include <openssl/hmac.h>
#include <openssl/evp.h>
#include <curl/curl.h>

uint64_t cache_available(const char *dir){
    struct statvfs v;
    if(statvfs(dir,&v)!=0||!v.f_frsize||v.f_bavail>UINT64_MAX/v.f_frsize)return UINT64_MAX;
    return (uint64_t)v.f_frsize*v.f_bavail;
}
int random_bytes(uint8_t *dst,size_t n) {
    while(n) {
        ssize_t got=getrandom(dst,n,0);
        if(got<0 && errno==EINTR) continue;
        if(got<1) return BLD_STORAGE;
        dst+=got;n-=(size_t)got;
    }
    return BLD_OK;
}
int digest_bytes(const char *key,const void *data,size_t n,uint8_t out[32]) {
    unsigned len=0;
    int ok=key ? HMAC(EVP_sha256(),key,(int)strlen(key),data,n,out,&len)!=NULL
               : EVP_Digest(data,n,out,&len,EVP_sha256(),NULL)==1;
    return ok&&len==32 ? BLD_OK:BLD_RUNTIME;
}
uint64_t clock_ms(void) {
    struct timespec t;
    clock_gettime(CLOCK_MONOTONIC,&t);
    return (uint64_t)t.tv_sec*1000u+(uint64_t)t.tv_nsec/1000000u;
}
void sleep_ms(unsigned ms) {
    struct timespec t={ms/1000,(long)(ms%1000)*1000000L};
    while(nanosleep(&t,&t)<0 && errno==EINTR){}
}
static FILE *to_file(int fd,const char *mode) {
    if(fd<0) return NULL;
    struct stat st;
    if(fstat(fd,&st)!=0||!S_ISREG(st.st_mode)||st.st_uid!=geteuid()||(st.st_mode&077)!=0){
        close(fd);errno=EACCES;return NULL;
    }
    FILE *f=fdopen(fd,mode);
    if(!f) close(fd);
    return f;
}
FILE *private_create(const char *p) {
    return to_file(open(p,O_CREAT|O_EXCL|O_WRONLY|O_NOFOLLOW|O_CLOEXEC,0600),"wb");
}
FILE *private_open(const char *p) {
    return to_file(open(p,O_RDONLY|O_NOFOLLOW|O_CLOEXEC|O_NONBLOCK),"rb");
}
int remove_file(const char *p){return !unlink(p)||errno==ENOENT?0:BLD_IO;}
int commit_file(const char *a,const char *b){return rename(a,b)?BLD_IO:BLD_OK;}

extern char **environ;
static void *reap(void *arg) {
    pid_t pid=(pid_t)(intptr_t)arg;
    while(waitpid(pid,NULL,0)<0&&errno==EINTR){}
    return NULL;
}
int bld_open_device(void) {
    char *args[]={"xdg-open","https://ya.ru/device",NULL};
    pid_t pid;
    if(posix_spawn(&pid,"/usr/bin/xdg-open",NULL,NULL,args,environ)!=0) return BLD_UNAVAILABLE;
    pthread_t thread;
    if(!pthread_create(&thread,NULL,reap,(void *)(intptr_t)pid)) pthread_detach(thread);
    return BLD_OK;
}

/* Runtime loading lets the local library run on minimal desktops. A missing
 * Secret Service is an error for account operations, never a plaintext fallback. */
typedef struct {
    void *lib,*schema,*cancel;
    void *(*secret_schema_new)(const char*,int,...);
    void (*secret_schema_unref)(void*);
    int (*secret_password_store_sync)(const void*,const char*,const char*,const char*,void*,void**,...);
    char *(*secret_password_lookup_sync)(const void*,void*,void**,...);
    int (*secret_password_clear_sync)(const void*,void*,void**,...);
    void (*secret_password_free)(char*);
    void *(*g_cancellable_new)(void);
    void (*g_cancellable_cancel)(void*);
    void (*g_cancellable_reset)(void*);
    void (*g_object_unref)(void*);
    void (*g_error_free)(void*);
} Vault;
static pthread_once_t curl_once=PTHREAD_ONCE_INIT;
static int curl_error;
static void setup_curl(void){curl_error=curl_global_init(CURL_GLOBAL_DEFAULT)!=CURLE_OK;}

int platform_init(BldService *s) {
    pthread_once(&curl_once,setup_curl);
    if(curl_error) return BLD_RUNTIME;
    Vault *v=calloc(1,sizeof *v);
    if(!v) return BLD_MEMORY;
    s->platform=v;
    v->lib=dlopen("libsecret-1.so.0",RTLD_NOW|RTLD_LOCAL|RTLD_NODELETE);
    if(!v->lib) return BLD_OK;
#define LOAD(f) do { *(void **)(&v->f)=dlsym(v->lib,#f); if(!v->f) return BLD_OK; }while(0)
    LOAD(secret_schema_new);LOAD(secret_schema_unref);LOAD(secret_password_store_sync);
    LOAD(secret_password_lookup_sync);LOAD(secret_password_clear_sync);LOAD(secret_password_free);
    LOAD(g_cancellable_new);LOAD(g_cancellable_cancel);LOAD(g_cancellable_reset);
    LOAD(g_object_unref);LOAD(g_error_free);
#undef LOAD
    v->cancel=v->g_cancellable_new();
    if(v->cancel) v->schema=v->secret_schema_new("io.github.ExtraTools.YandexMusicBLD.Blood",0,"session",0,NULL);
    return BLD_OK;
}
void platform_done(BldService *s) {
    Vault *v=s->platform;
    if(!v) return;
    if(v->schema) v->secret_schema_unref(v->schema);
    if(v->cancel) v->g_object_unref(v->cancel);
    if(v->lib) dlclose(v->lib);
    free(v);
}
void platform_cancel(BldService *s) {
    Vault *v=s->platform;
    if(v&&v->cancel)v->g_cancellable_cancel(v->cancel);
}
void platform_reset(BldService *s) {
    Vault *v=s->platform;
    if(v&&v->cancel)v->g_cancellable_reset(v->cancel);
}
#ifndef BLD_TEST
int vault_write(BldService *s,const char *ref,const char *text) {
    Vault *v=s->platform;
    if(!v->schema)return BLD_STORAGE;
    void *err=NULL;
    int ok=v->secret_password_store_sync(v->schema,"default","BLD · Яндекс Музыка",text,
            v->cancel,&err,"session",ref,NULL);
    if(err)v->g_error_free(err);
    return ok?BLD_OK:BLD_STORAGE;
}
int vault_read(BldService *s,const char *ref,BldText *out) {
    Vault *v=s->platform;
    if(!v->schema)return BLD_STORAGE;
    void *err=NULL;
    char *p=v->secret_password_lookup_sync(v->schema,v->cancel,&err,"session",ref,NULL);
    if(err)v->g_error_free(err);
    if(!p)return BLD_STORAGE;
    int rc=strlen(p)>2*MAX_KEY+128?BLD_STORAGE:add(out,p);
    v->secret_password_free(p);
    return rc;
}
int vault_delete(BldService *s,const char *ref) {
    Vault *v=s->platform;
    if(!v->schema)return BLD_STORAGE;
    void *err=NULL;
    int ok=v->secret_password_clear_sync(v->schema,v->cancel,&err,"session",ref,NULL);
    if(err)v->g_error_free(err);
    return ok?BLD_OK:BLD_STORAGE;
}

typedef struct {
    BldService *s;
    const HttpRequest *req;
    HttpResult *res;
    int error;
} Transfer;
static size_t headers(char *p,size_t size,size_t count,void *arg) {
    Transfer *t=arg;
    size_t n=size*count;
    if(n>=5&&!strncasecmp(p,"HTTP/",5)) {
        const char *q=memchr(p,' ',n);
        if(q && p+n-q>3) {
            t->res->code=(q[1]-'0')*100+(q[2]-'0')*10+q[3]-'0';
            bld_free(&t->res->location);
        }
    } else if(n>=9&&!strncasecmp(p,"Location:",9)) {
        size_t a=9,b=n;
        while(a<b && isspace((unsigned char)p[a])) a++;
        while(b>a && isspace((unsigned char)p[b-1])) b--;
        if(t->res->location.data || b-a>16384 || !checked_utf8((const unsigned char*)p+a,b-a)) return 0;
        if((t->error=append(&t->res->location,p+a,b-a)))return 0;
    }
    return n;
}
static size_t body(char *p,size_t size,size_t count,void *arg) {
    Transfer *t=arg;
    if(interrupted(t->s))return 0;
    t->error=recv_bytes(t->req,t->res,p,size*count);
    return t->error?0:size*count;
}
static int progress(void *arg,curl_off_t down,curl_off_t done,curl_off_t total,curl_off_t sent) {
    (void)down;(void)done;(void)total;(void)sent;
    return interrupted(arg);
}
int platform_http(BldService *s,const HttpRequest *req,HttpResult *res) {
    if(req->audience==WATCH&&(!*svc_pin||!allowed_url(WATCH,req->url)||req->body||
       req->token||req->client||req->device||req->sink||req->progress||req->json))return BLD_INVALID;
    int rc=BLD_NETWORK;
    CURL *h=curl_easy_init();
    if(!h)return BLD_MEMORY;
    Transfer transfer={s,req,res,0};
    struct curl_slist *list=NULL;
    BldText line={0};
#define OPTION(k,v) do { if(curl_easy_setopt(h,CURLOPT_##k,v)!=CURLE_OK) goto done; }while(0)
#define HEADER(prefix,value) do { \
    rc=format(&line,"%s%s",prefix,value);if(rc)goto done; \
    struct curl_slist *next=curl_slist_append(list,line.data);erase(&line);\
    if(!next){rc=BLD_MEMORY;goto done;}list=next;rc=BLD_NETWORK; \
}while(0)
    if(req->audience==MUSIC){
        HEADER("Authorization: OAuth ",req->token);
        HEADER("X-Yandex-Music-Client: ",req->client);
        if(req->device) HEADER("X-Yandex-Music-Device: ",req->device);
        HEADER("Accept-Language: ","ru");
    }
    if(req->audience==IMAGE)HEADER("Accept: ","image/jpeg, image/png");
    if(req->audience==REPORT){
        HEADER("Content-Type: ","application/gzip");
        HEADER("X-BLD-Version: ","0.2.1.2-linux-23");
        HEADER("Expect:","");
        OPTION(POSTFIELDSIZE_LARGE,(curl_off_t)req->upload_len);
        OPTION(POSTFIELDS,req->upload);
    }
    if(req->body) {
        HEADER("Content-Type: ",req->json?"application/json":"application/x-www-form-urlencoded");
        OPTION(POSTFIELDS,req->body);
        OPTION(POSTFIELDSIZE,(long)strlen(req->body));
    }
    OPTION(USERAGENT,"YandexMusicBLD/0.2.1.2");
    OPTION(HTTPHEADER,list);
    OPTION(URL,req->url);
    OPTION(NOSIGNAL,1L);
    OPTION(FOLLOWLOCATION,0L);
    OPTION(CONNECTTIMEOUT_MS,8000L);
    /* A long track on a metered link may legitimately take minutes.
     * Enforce a separate stall timeout and the existing 256 MiB cap. */
    if(req->audience==AUDIO){
        OPTION(TIMEOUT_MS,3600000L);
        OPTION(LOW_SPEED_LIMIT,256L);
        OPTION(LOW_SPEED_TIME,12L);
    }else if(req->audience==REPORT){
        OPTION(TIMEOUT_MS,30000L);
    }else if(req->audience==WATCH){
        OPTION(TIMEOUT_MS,32000L);
    }else{
        OPTION(TIMEOUT_MS,req->audience==MIRROR?6500L:20000L);
    }
    if((req->audience==MIRROR||req->audience==WATCH||req->audience==REPORT)&&*svc_anchor){
#if LIBCURL_VERSION_NUM >= 0x074D00
        struct curl_blob ca={(void*)svc_anchor,strlen(svc_anchor),CURL_BLOB_COPY};
        OPTION(CAINFO_BLOB,&ca);
        OPTION(PINNEDPUBLICKEY,svc_pin);
#else
        rc=BLD_UNAVAILABLE;goto done;
#endif
    }
    OPTION(SSL_VERIFYPEER,1L);
    OPTION(SSL_VERIFYHOST,2L);
    OPTION(NETRC,(long)CURL_NETRC_IGNORED);
    OPTION(MAXFILESIZE_LARGE,(curl_off_t)req->max);
    OPTION(WRITEFUNCTION,body); OPTION(WRITEDATA,&transfer);
    OPTION(HEADERFUNCTION,headers); OPTION(HEADERDATA,&transfer);
    OPTION(NOPROGRESS,0L); OPTION(XFERINFOFUNCTION,progress); OPTION(XFERINFODATA,s);
    CURLcode outcome=curl_easy_perform(h);
    if(transfer.error)rc=transfer.error;
    else if(outcome==CURLE_OPERATION_TIMEDOUT) rc=BLD_TIMEOUT;
    else if(outcome==CURLE_FILESIZE_EXCEEDED) rc=BLD_LIMIT;
    else if(outcome==CURLE_OK) {
        long code=0;
        if(curl_easy_getinfo(h,CURLINFO_RESPONSE_CODE,&code)==CURLE_OK) {
            res->code=(int)code;rc=BLD_OK;
            if(req->audience==WATCH&&code==200){
                char *type=NULL;
                curl_off_t size=0;
                if(curl_easy_getinfo(h,CURLINFO_CONTENT_TYPE,&type)!=CURLE_OK||!type||
                   strncasecmp(type,"application/json",16)||(type[16]&&type[16]!=';')||
                   curl_easy_getinfo(h,CURLINFO_CONTENT_LENGTH_DOWNLOAD_T,&size)!=CURLE_OK||
                   size<=0||(uint64_t)size!=res->received)rc=BLD_FORMAT;
            }
        }
    }
done:
    erase(&line);
    curl_easy_cleanup(h);
    for(struct curl_slist *l=list;l;l=l->next) wipe(l->data,strlen(l->data));
    curl_slist_free_all(list);
    return interrupted(s)?BLD_CANCELLED:rc;
#undef OPTION
#undef HEADER
}
#endif
#endif
