#include "internal.h"

static char *copy_dir(const char *s){
    if(!s||!*s||strlen(s)>32000)return NULL;
#ifdef _WIN32
    if(!isalpha((unsigned char)s[0])||s[1]!=':'||(s[2]!='/'&&s[2]!='\\'))return NULL;
#else
    if(s[0]!='/')return NULL;
#endif
    size_t n=strlen(s)+1;
    char *result=malloc(n);
    if(result)memcpy(result,s,n);
    return result;
}
BldService *bld_create(const BldOptions *options){
    if(!options)return NULL;
    BldService *s=calloc(1,sizeof *s);
    if(!s)return NULL;
    atomic_init(&s->cancel,0);
    s->data_dir=copy_dir(options->data_dir);
    s->cache_dir=copy_dir(options->cache_dir);
    if(!s->data_dir||!s->cache_dir||platform_init(s)){bld_destroy(s);return NULL;}
    return s;
}
void bld_destroy(BldService *s){
    if(!s)return;
    free(s->index[0]);free(s->index[1]);
    platform_done(s);free(s->data_dir);free(s->cache_dir);wipe(s,sizeof *s);free(s);
}
void bld_cancel(BldService *s){
    if(s){atomic_fetch_add(&s->cancel,1);platform_cancel(s);}
}
void bld_job_begin(BldService *s){
    if(s){s->job_cancel=atomic_load(&s->cancel);s->in_job=1;}
}
void bld_job_end(BldService *s){if(s)s->in_job=0;}
int interrupted(const BldService *s){return s->current!=atomic_load(&s->cancel);}
int start(BldService *s,BldText *out){
    if(!s || (out&&(out->data||out->len)))return BLD_INVALID;
    s->current=s->in_job?s->job_cancel:atomic_load(&s->cancel);
    s->status=0;platform_reset(s);
    return interrupted(s)?BLD_CANCELLED:BLD_OK;
}
int bld_http_status(const BldService *s){return s?s->status:0;}
const char *bld_message(int status) {
    static const char *const msg[]={
        "Готово","Запрос отменён","Войди через Яндекс ID","Сервис вернул ошибку",
        "Защищённое хранилище недоступно","Некорректный запрос","Неподдерживаемый ответ",
        "Превышен допустимый размер","Недостаточно памяти","Время ожидания истекло",
        "Доступ отклонён","Сейчас недоступно","Не удалось записать или прочитать файл",
        "Ошибка ядра Blood","Не удалось установить защищённое соединение","Слишком много запросов. Попробуй позже"
    };
    return status>=0&&(size_t)status<COUNT(msg)?msg[status]:"Ошибка";
}

#define OAUTH "https://oauth.yandex.ru"
static int oauth(BldService *s,const char *url,const BldField *fields,size_t count,
                 const char *projection,BldText *out){
    BldText form={0},raw={0};int rc;
    for(size_t i=0;i<count;i++)TRY(form_param(&form,fields[i].key,fields[i].value));
    HttpRequest req={.audience=AUTH,.url=url,.body=form.data,.max=262144};
    TRY(request(s,req,&raw));
    if(projection) {
        if(!raw.len){rc=BLD_FORMAT;goto done;}
        TRY(bld_service_catalog(projection,raw.data,raw.len,out));
        if(s->status!=200 && strncmp(out->data,"error\t",6))rc=BLD_FORMAT;
    }
done:
    erase(&raw);erase(&form);return rc;
}
static int read_keys(Session *target,char *response){
    char *v[4];
    int n=split(response,v,4);
    if(n==2&&IS(v[0],"error"))return IS(v[1],"invalid_grant")?BLD_AUTH_REQUIRED:BLD_DENIED;
    if(n!=4||!IS(v[0],"token")||!ascii_token(v[1],MAX_KEY)||
       (*v[2]&&!ascii_token(v[2],MAX_KEY))||!digits(v[3],20))return BLD_FORMAT;
    wipe(target->access,sizeof target->access);strcpy(target->access,v[1]);
    if(*v[2]){wipe(target->refresh,sizeof target->refresh);strcpy(target->refresh,v[2]);}
    uint64_t ttl=strtoull(v[3],NULL,10),now=(uint64_t)time(NULL);
    target->expires=ttl&&ttl<UINT64_MAX-now?now+ttl:0;
    return BLD_OK;
}
int authenticate(BldService *s,Session *session,BldText *account){
    BldText raw={0};
    int rc;
    TRY(api(s,session,"pc.read","account","","",&raw));
    if(!raw.len){rc=BLD_FORMAT;goto done;}
    TRY(bld_service_catalog("account",raw.data,raw.len,account));
    const char *tab=strchr(account->data,'\t');
    if(!tab||tab-account->data<1||tab-account->data>22){rc=BLD_FORMAT;goto done;}
    char uid[24]={0};
    memcpy(uid,account->data,(size_t)(tab-account->data));
    if(!digits(uid,22)||(*session->uid&&!IS(uid,session->uid))){rc=BLD_DENIED;goto done;}
    strcpy(session->uid,uid);
done:
    erase(&raw);
    if(interrupted(s))rc=BLD_CANCELLED;
    if(rc)erase(account);
    return rc;
}
static int renew(BldService *s,const Session *previous,BldText *account){
    if(!*previous->refresh)return BLD_AUTH_REQUIRED;
    Session next=*previous;
    BldText token={0};
    int rc;
    BldField f[]={{"grant_type","refresh_token"},{"refresh_token",next.refresh},
        {"client_id",svc_client_id},{"client_secret",svc_client_secret}};
    TRY(oauth(s,OAUTH "/token",f,COUNT(f),"pc.token",&token));
    TRY(read_keys(&next,token.data));
    TRY(authenticate(s,&next,account));
    TRY(store_save(s,&next));
    s->auth=next;
done:
    if(rc)erase(account);
    wipe(&next,sizeof next);erase(&token);return rc;
}
int refresh_token(BldService *s){
    BldText account={0};
    int rc=renew(s,&s->auth,&account);
    erase(&account);
    return rc;
}

int bld_restore(BldService *s,BldText *account){
    int rc=start(s,account);
    if(rc||!account)return rc?rc:BLD_INVALID;
    Session next={0};
    TRY(store_load(s,&next));
    if(next.expires && next.expires<=(uint64_t)time(NULL)+120 && *next.refresh){
        rc=renew(s,&next,account);
    }else{
        rc=authenticate(s,&next,account);
        if(rc==BLD_AUTH_REQUIRED&&*next.refresh)rc=renew(s,&next,account);
        else if(!rc)s->auth=next;
    }
done:
    if(rc)wipe(&s->auth,sizeof s->auth);
    wipe(&next,sizeof next);
    return rc;
}

static int poll_wait(BldService *s,uint64_t limit,unsigned interval){
    uint64_t end=clock_ms()+1000u*(uint64_t)interval;
    for(;;){
        if(interrupted(s))return BLD_CANCELLED;
        uint64_t now=clock_ms();
        if(now>=limit)return BLD_TIMEOUT;
        if(now>=end)return BLD_OK;
        uint64_t left=(end<limit?end:limit)-now;
        sleep_ms(left>100?100:(unsigned)left);
    }
}
int bld_login(BldService *s,BldCode show,void *user,BldText *account){
    int rc=start(s,account);
    if(rc||!show||!account||*s->auth.access)return rc?rc:BLD_INVALID;
    Session next={0};BldText device={0},token={0},decision={0};
    TRY(random_hex(next.device));
#ifdef _WIN32
    const char *name="YandexMusicBLD (Windows)";
#else
    const char *name="YandexMusicBLD (Linux)";
#endif
    const BldField request_code[]={{"client_id",svc_client_id},{"device_id",next.device},
        {"device_name",name},{"scope","music:content music:read music:write"}};
    TRY(oauth(s,OAUTH "/device/code",request_code,COUNT(request_code),"pc.device",&device));
    char *parts[5];
    if(split(device.data,parts,5)!=5||!IS(parts[0],"device")||!ascii_token(parts[1],64)||
       !ascii_token(parts[2],4096)||!digits(parts[3],2)||!digits(parts[4],4)){rc=BLD_FORMAT;goto done;}
    unsigned interval=(unsigned)atoi(parts[3]),lifetime=(unsigned)atoi(parts[4]);
    uint64_t start_ms=clock_ms(),limit=start_ms+1000u*(uint64_t)lifetime;
    if(interrupted(s)){rc=BLD_CANCELLED;goto done;}
    show(user,parts[1],lifetime);
    const BldField poll[]={{"grant_type","device_code"},{"code",parts[2]},
        {"client_id",svc_client_id},{"client_secret",svc_client_secret}};
    for(;;){
        TRY(poll_wait(s,limit,interval));
        erase(&token);erase(&decision);
        rc=oauth(s,OAUTH "/token",poll,COUNT(poll),"pc.token",&token);
        const char *status="retry";
        if(interrupted(s)){rc=BLD_CANCELLED;goto done;}
        if(!rc) {
            if(!strncmp(token.data,"token\t",6))status="ok";
            else if(!strncmp(token.data,"error\t",6))status=token.data+6;
            else {rc=BLD_FORMAT;goto done;}
        } else if(rc!=BLD_NETWORK&&rc!=BLD_TIMEOUT&&rc!=BLD_RATE_LIMIT)goto done;
        char elapsed[24],delay[12];
        snprintf(elapsed,sizeof elapsed,"%llu",(unsigned long long)((clock_ms()-start_ms)/1000));
        snprintf(delay,sizeof delay,"%u",interval);
        const BldField f[]={{"op","auth"},{"lifetime",parts[4]},{"interval",delay},
            {"status",status},{"elapsed",elapsed}};
        TRY(bld_service_call(f,COUNT(f),&decision));
        if(IS(decision.data,"account"))break;
        if(IS(decision.data,"expired")){rc=BLD_TIMEOUT;goto done;}
        if(IS(decision.data,"denied")){rc=BLD_DENIED;goto done;}
        if(!digits(decision.data,2)){rc=BLD_FORMAT;goto done;}
        interval=(unsigned)atoi(decision.data);
    }
    TRY(read_keys(&next,token.data));
    TRY(authenticate(s,&next,account));
    if(interrupted(s)){rc=BLD_CANCELLED;goto done;}
    TRY(store_save(s,&next));
    s->auth=next;
done:
    if(rc)erase(account);
    wipe(&next,sizeof next);erase(&device);erase(&decision);erase(&token);
    return rc;
}
int bld_forget_local(BldService *s){
    int rc=start(s,NULL);
    if(rc)return rc;
    wipe(&s->auth,sizeof s->auth);
    return store_clear(s);
}
int bld_logout(BldService *s){
    int rc=start(s,NULL);
    if(rc)return rc;
    Session old=s->auth;
    wipe(&s->auth,sizeof s->auth);
    rc=store_clear(s);
    if(*old.access&&!interrupted(s)){
        const BldField f[]={{"access_token",old.access},{"client_id",svc_client_id},{"client_secret",svc_client_secret}};
        (void)oauth(s,OAUTH "/revoke_token",f,COUNT(f),NULL,NULL);
    }
    wipe(&old,sizeof old);
    return rc;
}
int bld_like(BldService *s,const char *id,int add_like){
    int rc=start(s,NULL);
    if(rc || !id || (add_like!=0&&add_like!=1))return rc?rc:BLD_INVALID;
    BldText raw={0};
    rc=api(s,&s->auth,"request",add_like?"like":"unlike",id,"",&raw);
    erase(&raw);return rc;
}
static int liked_page(BldService *s,const char *page,BldText *out){
    BldText ids={0},batch={0};
    int rc;
    if(!*page)page="0";
    if(!digits(page,6))return BLD_INVALID;
    TRY(project(s,"pc.read","likes","","","likes",&ids));
    char *skipped=strstr(ids.data,"@skipped");
    if(skipped)*skipped=0;
    size_t n=strlen(ids.data);
    while(n&&ids.data[n-1]=='\n')ids.data[--n]=0;
    if(!n){rc=add(out,"");goto done;}
    for(size_t i=0;i<n;++i)if(ids.data[i]=='\n')ids.data[i]=',';
    const BldField f[]={{"op","pc.ids"},{"ids",ids.data},{"page",page}};
    TRY(bld_service_call(f,COUNT(f),&batch));
    if(!batch.len){rc=add(out,"");goto done;}
    rc=project(s,"pc.read","tracks",batch.data,"","tracks",out);
done:
    bld_free(&ids);bld_free(&batch);return rc;
}
int bld_fetch(BldService *s,const char *kind,const char *id,const char *q,BldText *out){
    int rc=start(s,out);
    if(rc||!kind||!out)return rc?rc:BLD_INVALID;
    if(!*s->auth.access)return BLD_AUTH_REQUIRED;
    id=OPT(id);q=OPT(q);
    if(IS(kind,"account"))return authenticate(s,&s->auth,out);
    if(IS(kind,"likedTracks"))return liked_page(s,id,out);
    if(IS(kind,"lyrics"))return bld_lyrics(s,id,q,out);
    const char *projection=IS(kind,"more")?"wave":kind;
    return project(s,"pc.read",kind,id,q,projection,out);
}
