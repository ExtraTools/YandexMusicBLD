/* Offline only. Count the actual heap allocations from platform_windows.c.
   The cancellation callback may release its buffers after a call returns. */
#include "internal.h"
static void *qa_calloc(size_t count,size_t size);
static void qa_free(void *ptr);
#define calloc qa_calloc
#define free qa_free
#include "platform_windows.c"
#undef calloc
#undef free
#include "transport.c"
#include <process.h>

static volatile long live;
static SRWLOCK lock=SRWLOCK_INIT;
static void *contexts[128];
static void *qa_calloc(size_t count,size_t size){
    void *ptr=calloc(count,size);
    if(!ptr||count!=1||size!=sizeof(HttpPending))return ptr;
    AcquireSRWLockExclusive(&lock);
    if((size_t)live>=COUNT(contexts))abort();
    contexts[live]=ptr;
    InterlockedIncrement(&live);
    ReleaseSRWLockExclusive(&lock);
    return ptr;
}
static void qa_free(void *ptr){
    AcquireSRWLockExclusive(&lock);
    for(long i=0;i<live;i++)if(contexts[i]==ptr){
        contexts[i]=contexts[live-1];
        InterlockedDecrement(&live);
        break;
    }
    ReleaseSRWLockExclusive(&lock);
    free(ptr);
}

/* No user profile, application credentials, API calls or disk payloads. */
const char svc_anchor[]="",svc_mirror[]="";
int start(BldService *s,BldText *out){
    if(!s||!out||out->data||out->len)return BLD_INVALID;
    s->current=atomic_load(&s->cancel);s->status=0;
    return BLD_OK;
}
const char svc_sign[]="",svc_mobile[]="",svc_client[]="";
int refresh_token(BldService *s){(void)s;return BLD_INVALID;}
uint64_t bld_dispatch(const uint8_t *a,size_t b,uint8_t *c,size_t d){(void)a;(void)b;(void)c;(void)d;return 0;}
uint64_t bld_catalog(const uint8_t *a,size_t b,const uint8_t *c,size_t d,uint8_t *e,size_t f){
    (void)a;(void)b;(void)c;(void)d;(void)e;(void)f;return 0;
}
int file_put(const char *p,const void *q,size_t n){(void)p;(void)q;(void)n;abort();}
int file_get(const char *p,size_t n,BldText *q){(void)p;(void)q;(void)n;abort();}
int hash_hex(const char *p,char out[65]){(void)p;(void)out;abort();}

static int cancel_on_check;
static unsigned delay=150;
static volatile long long cancelled_at;
int interrupted(const BldService *s){
    if(cancel_on_check && !--cancel_on_check)atomic_fetch_add((atomic_uint *)&s->cancel,1);
    return s->current!=atomic_load(&s->cancel);
}
static unsigned __stdcall cancel(void *arg){
    BldService *s=arg;
    Sleep(delay);InterlockedExchange64(&cancelled_at,clock_ms());atomic_fetch_add(&s->cancel,1);
    return 0;
}
static int run(int port,const wchar_t *path,int cancel_mode,int timeout,int expected,int n,int code){
    BldService s={0};
    int post=!wcscmp(path,L"/post");
    HttpRequest req={.audience=post?AUTH:AUDIO,.max=131072,.body=post?"test=yes":NULL};
    HttpResult res={0};
    HINTERNET session=WinHttpOpen(L"BLD offline QA",WINHTTP_ACCESS_TYPE_NO_PROXY,NULL,NULL,WINHTTP_FLAG_ASYNC);
    if(!session||!WinHttpSetTimeouts(session,5000,7000,8000,12000))return 1;
    HINTERNET conn=WinHttpConnect(session,L"127.0.0.1",port,0);
    HINTERNET request=WinHttpOpenRequest(conn,post?L"POST":L"GET",path,NULL,NULL,NULL,WINHTTP_FLAG_ESCAPE_DISABLE);
    DWORD disabled=WINHTTP_DISABLE_REDIRECTS|WINHTTP_DISABLE_COOKIES|WINHTTP_DISABLE_AUTHENTICATION;
    if(!request||!WinHttpSetOption(request,WINHTTP_OPTION_DISABLE_FEATURE,&disabled,sizeof disabled))return 1;
    HANDLE t=cancel_mode==1?(HANDLE)_beginthreadex(NULL,0,cancel,&s,0,NULL):NULL;
    uint64_t start=clock_ms();
    cancel_on_check=cancel_mode==2?2:0;
    int rc=exchange_http(&s,request,&req,&res,"X-Test: localhost\r\n",start+timeout);
    WinHttpCloseHandle(request);WinHttpCloseHandle(conn);WinHttpCloseHandle(session);
    int dt=clock_ms()-start;
    if(t){WaitForSingleObject(t,INFINITE);CloseHandle(t);}
    int ok=rc==expected && (wcscmp(path,L"/idle")|| (dt>11500 && dt<13000)) && (n<0||res.received==(size_t)n) && (!code||res.code==code)
        && (!cancel_mode||dt<900) && (timeout>500||dt<900)
        && (code!=302||(res.location.data&&!strcmp(res.location.data,"https://example.invalid/")));
    printf("%ls %s rc=%d http=%d bytes=%zu time=%d live=%ld after=%d\n",path,ok?"PASS":"FAIL",rc,res.code,res.received,dt,live,cancel_mode==1?(int)(start+dt-cancelled_at):-1);
    fflush(stdout);erase(&res.body);erase(&res.location);return !ok;
}
static int tls(int cancel_mode){
    BldService s={0};
    HttpRequest req={.audience=AUDIO,.url="https://127.0.0.1/secure",.max=4096};
    HttpResult res={0};
    HANDLE t=cancel_mode==1?(HANDLE)_beginthreadex(NULL,0,cancel,&s,0,NULL):NULL;
    uint64_t start=clock_ms();
    int rc=platform_http(&s,&req,&res);
    int dt=clock_ms()-start;
    if(t){WaitForSingleObject(t,INFINITE);CloseHandle(t);}
    int ok=!res.received && (cancel_mode?(rc==BLD_CANCELLED && dt<900):rc==BLD_NETWORK);
    printf("TLS %s rc=%d time=%d live=%ld\n",ok?"PASS":"FAIL",rc,dt,live);
    fflush(stdout);erase(&res.body);erase(&res.location);return !ok;
}
int main(int argc,char **argv){
    if(argc!=2)return 2;
    int port=atoi(argv[1]),failed=0;
    failed+=run(port,L"/ok",0,20000,BLD_OK,100000,200);
    failed+=run(port,L"/headers",1,20000,BLD_CANCELLED,0,0);
    failed+=run(port,L"/stall",1,20000,BLD_CANCELLED,-1,200);
    failed+=run(port,L"/post",1,20000,BLD_CANCELLED,0,0);
    failed+=run(port,L"/timeout",0,250,BLD_TIMEOUT,0,0);
    failed+=run(port,L"/redirect",0,20000,BLD_OK,0,302);
    failed+=run(port,L"/oversize",0,20000,BLD_LIMIT,0,200);
    failed+=run(port,L"/short",0,20000,BLD_NETWORK,-1,200);
    failed+=run(port,L"/trickle",0,20000,BLD_OK,100000,200);
    failed+=tls(1);
    failed+=tls(0);
    failed+=run(port,L"/before",2,20000,BLD_CANCELLED,0,0);
    for(int i=0;i<24;i++){
        delay=5+i%30;
        failed+=run(port,i%2?L"/stall":L"/headers",1,20000,BLD_CANCELLED,-1,0);
    }
    failed+=run(port,L"/ok",0,20000,BLD_OK,100000,200);
    failed+=run(port,L"/idle",0,3600000,BLD_TIMEOUT,-1,200);
    for(int i=0;i<100&&live;i++)Sleep(50);
    printf("failed=%d live=%ld\n",failed,live);
    return failed||live;
}
