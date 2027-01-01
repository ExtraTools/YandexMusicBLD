/* Compile with diagnostics.sh in a separate loopback-only network namespace. */
#include "common.h"
#include "internal.h"
#include <assert.h>
#include <pthread.h>
static char endpoint[512],anchor[8193],pin[128];
#define svc_mirror endpoint
#define svc_anchor anchor
#define svc_pin pin
#include "transport.c"
#include "platform_linux.c"
static char *sent;
int worker_command(const char *cmd,const char *value){
    assert(!sent&&IS(cmd,"submitReport"));sent=copy_string(value);return 1;
}
uint64_t os_ticks(void){return 1;}
int os_command(const char *cmd,const char *value){
    assert(IS(cmd,"reveal")&&IS(value,data_dir));return 1;
}
static void *emit_synthetic(void *arg){
    (void)arg;
    for(int i=0;i<1300;i++){
        debug_metric("stream",(uint64_t)i,0);
        debug_metric("artwork",(uint64_t)i,1);
    }
    return NULL;
}
static void metrics(void){
    strcpy(data_dir,".");
    journal_start();
    pthread_t workers[3];
    for(int i=0;i<3;i++)assert(!pthread_create(&workers[i],NULL,emit_synthetic,NULL));
    for(int i=0;i<3;i++)assert(!pthread_join(workers[i],NULL));
    debug_metric("output",120,0);
    debug_metric("save_track",5,BLD_CANCELLED);
    debug_metric("watch",140,BLD_TIMEOUT);
    debug_metric("decoder_next",13,1);
    debug_metric("codec_flac",321,0);
    debug_metric("/private/never-include-fixture-user-orpheus",1,1);
    debug_metric("stream",30,1567);
    journal_save();
    assert(!journal_action("submit",""));
    assert(journal_action("capture",""));
    assert(journal_action("filter","issues")&&!journal_action("page","1"));
    assert(journal_action("filter","all"));
    assert(journal_action("page","292")&&!journal_action("page","293"));
    assert(journal_action("confirm",""));
    assert(journal_action("cancel","")&&!journal_action("submit",""));
    assert(journal_action("confirm",""));
    assert(journal_action("capture","")&&!journal_action("submit",""));
    assert(journal_action("export",""));
    assert(!sent);
    debug_metric("audio_error",1000,6); /* occurred after the snapshot */
    assert(journal_action("confirm","")&&journal_action("submit",""));
    assert(!journal_action("confirm","")&&!journal_action("submit",""));
    journal_finished();
    assert(!journal_action("submit",""));
    assert(sent&&!strstr(sent,"orpheus")&&!strstr(sent,"1567")&&strstr(sent,"FLAC"));
    size_t size=0;
    unsigned char *zip=journal_gzip(sent,&size);
    assert(zip&&size>18&&size<strlen(sent));
    assert(atomic_private("diagnostics.gz",zip,size));
    free(zip);free(sent);
}
int main(int argc,char **argv){
    if(argc==1){metrics();return 0;}
    if(argc==2){strcpy(data_dir,".");journal_start();assert(journal_action("capture","")&&journal_action("export",""));return 0;}
    assert(argc==4);
    size_t n,len;
    unsigned char *pem=read_limit("cert.pem",8192,&n),*zip=read_limit("diagnostics.gz",512*1024,&len);
    assert(pem&&zip);
    strcpy(endpoint,argv[1]);strcpy(anchor,(char*)pem);strcpy(pin,argv[2]);
    assert(!allowed_url(REPORT,"https://localhost/v1/diagnostics"));
    assert(!allowed_url(REPORT,"https://github.com/ExtraTools/YandexMusicBLD"));
    char url[600];
    snprintf(url,sizeof url,"%s/v1/diagnostics",endpoint);
    assert(allowed_url(REPORT,url)&&!allowed_url(MIRROR,url)&&!allowed_url(WATCH,url));
    BldService svc={0};BldText out={0};
    atomic_init(&svc.cancel,0);
    assert(!platform_init(&svc));
    HttpRequest req={.url=url,.audience=REPORT,.upload=zip,.upload_len=len,.max=16,.token="FORBIDDEN"};
    assert(request(&svc,req,&out)==BLD_INVALID);
    req.token=NULL;req.audience=MIRROR;
    assert(request(&svc,req,&out)==BLD_INVALID);
    assert(bld_report(&svc,zip,100000001,&out)==BLD_LIMIT);
    int rc=bld_report(&svc,zip,len,&out);
    printf("%d %s\n",rc,OPT(out.data));
    assert(rc==atoi(argv[3])&&(rc?!out.len:out.len==16));
    platform_done(&svc);bld_free(&out);free(pem);free(zip);
    return 0;
}
