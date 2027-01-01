#include "internal.h"

#define RELEASES "https://api.github.com/repos/ExtraTools/YandexMusicBLD/releases?per_page=50"
#define NEWS "https://raw.githubusercontent.com/ExtraTools/YandexMusicBLD/main/announcement-v2.json"
#define API "https://api.music.yandex.net"
#define WATCH_PATH "/v1/updates/watch/"

static int zone(const char *host,const char *suffix) {
    size_t n=strlen(host),m=strlen(suffix);
    return n>=m && (n==m||host[n-m-1]=='.') && IS(host+n-m,suffix);
}
int allowed_url(Audience kind,const char *url) {
    if(!ascii_token(url,16384)||strncmp(url,"https://",8)||strpbrk(url,"#\\\"")) return 0;
    if(kind==REPORT){
        size_t n=strlen(svc_mirror);
        return n && *svc_anchor && *svc_pin && !strncmp(url,svc_mirror,n) && IS(url+n,"/v1/diagnostics");
    }
    if(kind==WATCH){
        size_t n=strlen(svc_mirror);
        if(!n||!*svc_anchor||strncmp(url,svc_mirror,n)||strncmp(url+n,WATCH_PATH,sizeof WATCH_PATH-1))return 0;
        const char *hex=url+n+sizeof WATCH_PATH-1;
        return strlen(hex)==64 && strspn(hex,"0123456789abcdef")==64;
    }
    if(kind==MIRROR){
        size_t n=strlen(svc_mirror);
        return n && !strncmp(url,svc_mirror,n) && (IS(url+n,"/v1/updates/releases.json") ||
            IS(url+n,"/v1/updates/announcement-v2.json"));
    }
    if(kind==PUBLIC) return IS(url,RELEASES)||IS(url,NEWS);
    if(kind==AUTH) return IS(url,"https://oauth.yandex.ru/device/code")||
        IS(url,"https://oauth.yandex.ru/token")||IS(url,"https://oauth.yandex.ru/revoke_token");
    const char *path=strchr(url+8,'/');
    if(!path || path==url+8 || path-url-8>253) return 0;
    char host[254]={0};
    for(size_t i=0;i<(size_t)(path-url-8);++i) {
        char c=url[i+8];
        if(!(c>='a'&&c<='z') && !(c>='0'&&c<='9') && c!='-' && c!='.') return 0;
        host[i]=c;
    }
    if(host[0]=='.'||strstr(host,".."))return 0;
    if(kind==MUSIC) return IS(host,"api.music.yandex.net") && path[1]!='/' &&
        !strstr(path,"/../") && !strstr(path,"://");
    if(kind==IMAGE) return IS(host,"avatars.mds.yandex.net") || IS(host,"avatars.yandex.net")
        || IS(host,"avatars.mds.yandex.ru") || IS(host,"avatars.yandex.ru");
    if(kind!=AUDIO && kind!=LYRICS)return 0;
    return zone(host,"storage.yandex.net") || zone(host,"storage.mds.yandex.net") ||
        zone(host,"strm.yandex.ru") || zone(host,"strm.yandex.net") ||
        zone(host,"music.yandex.net") || zone(host,"music.yandex.ru") ||
        zone(host,"yandexmusic.net");
}

int recv_bytes(const HttpRequest *r,HttpResult *out,const void *data,size_t n) {
    if(n>r->max-out->received)return BLD_LIMIT;
    out->received+=n;
    if(out->code!=200 && !(r->audience==REPORT&&out->code==201) && !(r->audience==AUTH&&out->code==400))return BLD_OK;
    if(r->sink){
        if(r->audience==AUDIO && r->filter)return r->filter(r->filter_state,data,n);
        if(fwrite(data,1,n,r->sink)!=n)return BLD_IO;
        if(n&&r->audience==AUDIO&&r->progress&&
           r->progress->append(r->progress->user,r->sink,out->received)<0)return BLD_IO;
        return BLD_OK;
    }
    size_t total=out->body.len+n+1;
    if(total>out->allocated) {
        size_t cap=out->allocated?out->allocated:8192;
        while(cap<total)cap*=2;
        if(cap>r->max+1)cap=r->max+1;
        char *buf=realloc(out->body.data,cap);
        if(!buf)return BLD_MEMORY;
        out->body.data=buf;out->allocated=cap;
    }
    memcpy(out->body.data+out->body.len,data,n);
    out->body.len+=n;out->body.data[out->body.len]=0;
    return BLD_OK;
}
int request(BldService *s,HttpRequest req,BldText *out) {
    if(!req.max || (req.audience!=MUSIC && (req.token||req.client||req.device)) ||
       (req.audience!=MUSIC && req.audience!=AUTH && req.body) ||
       (req.audience==MUSIC && (!ascii_token(req.token,MAX_KEY)||!req.client))) return BLD_INVALID;
    if(req.audience==REPORT){
        if(!req.upload||req.upload_len<18||req.upload_len>100000000||req.max!=16||
           req.progress||req.sink||req.filter||req.json)return BLD_INVALID;
    }else if(req.upload||req.upload_len)return BLD_INVALID;
    if(req.audience==WATCH&&(req.sink||req.progress||req.json))return BLD_INVALID;
    int rc=BLD_HTTP;
    BldText next={0};
    for(int redirects=0;redirects<4;redirects++) {
        if(interrupted(s)){rc=BLD_CANCELLED;break;}
        if(!allowed_url(req.audience,req.url)){rc=BLD_INVALID;break;}
        HttpResult res={0};
        s->status=0;
        rc=platform_http(s,&req,&res);
        s->status=res.code;
        if(interrupted(s))rc=BLD_CANCELLED;
        if(!rc && res.code>=300 && res.code<400 && res.location.len &&
           (req.audience==AUDIO||req.audience==IMAGE||req.audience==LYRICS)) {
            erase(&res.body);erase(&next);next=res.location;
            req.url=next.data;
            rc=BLD_HTTP;continue;
        }
        if(!rc) {
            if((req.audience==REPORT?res.code==201:res.code==200) || (req.audience==WATCH&&res.code==204&&!res.received) ||
                (req.audience==AUTH&&res.code==400) ||
                (req.audience==MUSIC&&(res.code==201||res.code==204))) {
                if(out){ *out=res.body;res.body=(BldText){0}; }
            } else if(res.code==401&&req.audience==MUSIC)rc=BLD_AUTH_REQUIRED;
            else if(res.code==403)rc=BLD_DENIED;
            else if(res.code==429)rc=BLD_RATE_LIMIT;
            else if(res.code==404||res.code==406||res.code==415||res.code==422)rc=BLD_UNAVAILABLE;
            else rc=BLD_HTTP;
        }
        erase(&res.body);erase(&res.location);
        break;
    }
    erase(&next);return rc;
}
int bld_report(BldService *s,const unsigned char *gzip,size_t length,BldText *out){
    int rc=start(s,out);
    if(rc||!out||!gzip||length<18||gzip[0]!=31||gzip[1]!=139||gzip[2]!=8)return rc?rc:BLD_INVALID;
    if(length>100000000)return BLD_LIMIT;
    if(!*svc_mirror||!*svc_anchor||!*svc_pin)return BLD_UNAVAILABLE;
    BldText url={0};
    TRY(format(&url,"%s/v1/diagnostics",svc_mirror));
    HttpRequest req={.audience=REPORT,.url=url.data,.max=16,.upload=gzip,.upload_len=length};
    TRY(request(s,req,out));
    if(out->len!=16||strspn(out->data,"0123456789abcdef")!=16){erase(out);rc=BLD_FORMAT;}
done:
    erase(&url);return rc;
}
int bld_public(BldService *s,const char *kind,BldText *out) {
    int rc=start(s,out);
    if(rc||!kind||!out)return rc?rc:BLD_INVALID;
    const char *url=IS(kind,"updates")?RELEASES:IS(kind,"news")?NEWS:NULL;
    if(!url)return BLD_INVALID;
    HttpRequest req={.audience=PUBLIC,.url=url,.max=IS(kind,"news")?1550000:MAX_BODY};
    rc=request(s,req,out);
    if(!rc&&(!out->len || !checked_utf8((const unsigned char*)out->data,out->len))){
        bld_free(out);return BLD_FORMAT;
    }
    return rc;
}

static int encoded(BldText *dst,const char *src){
    static const char hex[]="0123456789ABCDEF";
    size_t n=strlen(src);
    if(n>MAX_BODY/3)return BLD_LIMIT;
    char *buf=malloc(3*n+1);
    if(!buf)return BLD_MEMORY;
    size_t j=0;
    for(size_t i=0;i<n;i++){
        unsigned char c=(unsigned char)src[i];
        if((c>='0'&&c<='9')||(c>='A'&&c<='Z')||(c>='a'&&c<='z')||strchr("-_.~",c))
            buf[j++]=(char)c;
        else {buf[j++]='%';buf[j++]=hex[c>>4];buf[j++]=hex[c&15];}
    }
    int rc=append(dst,buf,j);wipe(buf,j);free(buf);return rc;
}
int form_param(BldText *dst,const char *key,const char *value){
    int rc;
    if(dst->len)TRY(add(dst,"&"));
    TRY(encoded(dst,key));TRY(add(dst,"="));TRY(encoded(dst,value));
done:
    return rc;
}
/* Standard client request authentication for raw playback and lyrics. */
static int sign_param(BldText *params,const char *message,int padding){
    static const char alpha[]="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    uint8_t bytes[32];
    int rc=digest_bytes(svc_sign,message,strlen(message),bytes);
    if(rc)return rc;
    unsigned bits=0,left=0,j=0;
    char text[45];
    for(size_t i=0;i<32;i++){
        bits=(bits<<8)|bytes[i];left+=8;
        while(left>=6){left-=6;text[j++]=alpha[(bits>>left)&63];}
    }
    if(left)text[j++]=alpha[(bits<<(6-left))&63];
    if(padding)text[j++]='=';
    text[j]=0;rc=form_param(params,"sign",text);
    wipe(bytes,sizeof bytes);wipe(text,sizeof text);
    return rc;
}

static int execute(BldService *s,Session *auth,char *plan,BldText *out){
    char *v[80];
    int n=split(plan,v,COUNT(v));
    if(n<2 || v[1][0]!='/' || v[1][1]=='/' || strpbrk(v[1],"\r\n"))return BLD_INVALID;
    int rc=BLD_OK;
    BldText url={0},params={0},device={0},header={0};
    int json=IS(v[0],"JSON"),post=IS(v[0],"POST");
    int file=IS(v[0],"FILE"),signed_url=file||IS(v[0],"LYRICS");
    if(!json&&!post&&!signed_url&&!IS(v[0],"GET"))return BLD_INVALID;
    if(signed_url&&(n<3||(file?!IS(v[1],"/get-file-info"):!strstr(v[1],"/lyrics"))))return BLD_INVALID;
    TRY(format(&url,"%s%s",API,v[1]));
    if(json) {
        if(n!=3){rc=BLD_INVALID;goto done;}
    } else {
        int begin=signed_url?3:2;
        if((n-begin)%2){rc=BLD_INVALID;goto done;}
        for(int i=begin;i<n;i+=2)TRY(form_param(&params,v[i],v[i+1]));
        if(signed_url)TRY(sign_param(&params,v[2],!file));
        if(!post&&params.len)TRY(format(&url,"%c%s",strchr(v[1],'?')?'&':'?',params.data));
    }
    const BldField fields[]={{"op","headers"},{"path",v[1]},{"method",json||post?"POST":"GET"}};
    TRY(bld_service_call(fields,COUNT(fields),&header));
    int mobile=IS(header.data,"mobile");
    if(mobile){
        char hash[65];const char *id=auth->device;
        TRY(hash_hex(id,hash));
#ifdef _WIN32
        const char *os="Windows";
#else
        const char *os="Linux";
#endif
        TRY(format(&device,"manufacturer=; model=; uuid=%.8s-%.4s-%.4s-%.4s-%.12s; os=%s; os_version=; device_id=%s; clid=0",
            id,id+8,id+12,id+16,id+20,os,hash));
    }
    HttpRequest req={.audience=MUSIC,.url=url.data,.token=auth->access,
        .client=mobile?svc_mobile:svc_client,.device=device.data,.body=json?v[2]:post?params.data:NULL,
        .json=json,.max=MAX_BODY};
    rc=request(s,req,out);
done:
    erase(&header);erase(&device);erase(&params);erase(&url);
    return rc;
}
int api(BldService *s,Session *auth,const char *op,const char *kind,const char *id,const char *q,BldText *raw){
    if(!*auth->access)return BLD_AUTH_REQUIRED;
    int rc;
    BldText plan={0};
    char ts[32];
    snprintf(ts,sizeof ts,"%llu",(unsigned long long)time(NULL));
    const BldField f[]={{"op",op},{"kind",kind},{"uid",auth->uid},{"id",id},{"q",q},{"ts",ts}};
    TRY(bld_service_call(f,COUNT(f),&plan));
    if(!plan.len){rc=BLD_INVALID;goto done;}
    rc=execute(s,auth,plan.data,raw);
    if(rc==BLD_AUTH_REQUIRED&&auth==&s->auth&&auth->refresh[0]&&!interrupted(s)){
        TRY(refresh_token(s));
        erase(&plan);TRY(bld_service_call(f,COUNT(f),&plan));
        rc=execute(s,auth,plan.data,raw);
    }
done:
    erase(&plan);
    return rc;
}
int project(BldService *s,const char *op,const char *kind,const char *id,const char *q,
            const char *projection,BldText *out) {
    int rc;BldText raw={0};
    TRY(api(s,&s->auth,op,kind,id,q,&raw));
    if(interrupted(s)){rc=BLD_CANCELLED;goto done;}
    if(!raw.len){rc=BLD_FORMAT;goto done;}
    rc=bld_service_catalog(projection,raw.data,raw.len,out);
done:
    erase(&raw);return rc;
}

int bld_watch(BldService *s,const char *previous,BldText *out) {
    int rc=start(s,out);
    if(rc||!out||!previous||strlen(previous)>1550000)return rc?rc:BLD_INVALID;
    if(!*svc_mirror||!*svc_anchor)return BLD_UNAVAILABLE;
    char hex[65];
    memset(hex,'0',64);hex[64]=0;
    if(*previous&&(rc=hash_hex(previous,hex)))return rc;
    BldText url={0};
    TRY(format(&url,"%s" WATCH_PATH "%s",svc_mirror,hex));
    HttpRequest req={.audience=WATCH,.url=url.data,.max=1550000};
    TRY(request(s,req,out));
    if(s->status==204){
        if(!*previous)rc=BLD_FORMAT;
    }else if(!out->len||!checked_utf8((const unsigned char*)out->data,out->len)){
        bld_free(out);rc=BLD_FORMAT;
    }
done:
    bld_free(&url);
    return rc;
}
int bld_mirror(BldService *s,const char *kind,BldText *out) {
    int rc=start(s,out);
    if(rc||!kind||!out)return rc?rc:BLD_INVALID;
    if(!IS(kind,"updates")&&!IS(kind,"news"))return BLD_INVALID;
    if(!*svc_mirror)return BLD_UNAVAILABLE;
    BldText url={0};
    TRY(format(&url,"%s/v1/updates/%s",svc_mirror,IS(kind,"updates")?"releases.json":"announcement-v2.json"));
    HttpRequest req={.audience=MIRROR,.url=url.data,.max=IS(kind,"news")?1550000:MAX_BODY};
    TRY(request(s,req,out));
    if(!out->len||!checked_utf8((const unsigned char*)out->data,out->len)){
        bld_free(out);rc=BLD_FORMAT;
    }
done:
    bld_free(&url);
    return rc;
}
