#include "internal.h"
static char fixture_pin[]="fixture-certificate";
#define svc_pin fixture_pin
static char host_fixture[384],pem_fixture[16385];
#define svc_mirror host_fixture
#define svc_anchor pem_fixture
#include "platform_windows.c"
#include "transport.c"
#include "storage.c"
int interrupted(const BldService *s){return s->current!=atomic_load(&s->cancel);}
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
int main(void){
    BldService service={0};
    FILE *cases=fopen("cases.txt","r");if(!cases)return 2;
    char name[96],resource[40],pem[80];
    while(fscanf(cases,"%95s %383s %79s %39s",name,host_fixture,pem,resource)==4){
        FILE *f=fopen(pem,"rb");if(!f)return 3;
        size_t bytes=fread(pem_fixture,1,sizeof pem_fixture-1,f);fclose(f);pem_fixture[bytes]=0;
        BldText out={0};int rc;
        if(IS(resource,"report")){
            unsigned char payload[50000];
            for(unsigned i=0;i<sizeof payload;i++)payload[i]=(unsigned char)i;
            payload[0]=31;payload[1]=139;payload[2]=8;
            rc=bld_report(&service,payload,sizeof payload,&out);
        }else if(!strncmp(resource,"block",5)){
            char url[600];snprintf(url,sizeof url,"%s/v1/updates/releases.json%s",host_fixture,IS(resource,"blockpath")?"?unexpected":"");
            HttpRequest req={.audience=MIRROR,.url=url,.max=1024};
            if(IS(resource,"blocktoken"))req.token="test";
            if(IS(resource,"blockpost"))req.body="post";
            if(IS(resource,"blockpublic"))req.audience=PUBLIC;
            rc=request(&service,req,&out);
        }else if(!strncmp(resource,"watch",5)){
            rc=bld_watch(&service,IS(resource,"watch0")?"":"{\"enabled\":false}\n",&out);
        }else rc=bld_mirror(&service,resource,&out);
        printf("%s %d %d %zu\n",name,rc,service.status,out.len);fflush(stdout);
        bld_free(&out);
    }
    fclose(cases);
    return 0;
}
