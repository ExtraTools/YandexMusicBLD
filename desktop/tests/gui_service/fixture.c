/* Developer-only backend. Staged outside of src and linked instead of production
 * HTTP and vault adapters. All input is synthetic and requests remain local. */
#if !defined(BLD_TEST) || !defined(BLD_GUI_FIXTURE) || defined(_WIN32)
#error This backend is only for the isolated Linux GUI test
#endif
#include "internal.h"
#include "catalogue_fixtures.h"

const char svc_client_id[]="fixture",svc_client_secret[]="fixture",
           svc_client[]="fixture",svc_mobile[]="fixture",svc_sign[]="fixture",
           svc_mirror[]="https://updates.invalid",svc_anchor[]="fixture-only",svc_pin[]="fixture-only";
static unsigned likes=(1u<<0)|(1u<<1)|(1u<<4)|(1u<<7);
static char saved_ref[33],saved_text[256];
static int mode(const char *v){return IS(OPT(getenv("BLD_GUI_MODE")),v);}
int vault_write(BldService *s,const char *ref,const char *text){
    (void)s;
    if(mode("locked")||strlen(ref)!=32||strlen(text)>=sizeof saved_text||
       !strstr(text,"\tfixture-access\tfixture-renew\t"))return BLD_STORAGE;
    strcpy(saved_ref,ref);
    strcpy(saved_text,text);
    return BLD_OK;
}
int vault_read(BldService *s,const char *ref,BldText *out){
    (void)s;
    if(mode("locked"))return BLD_STORAGE;
    if(IS(saved_ref,ref))return add(out,saved_text);
    if(IS(ref,"11111111111111111111111111111111"))return add(out,
        "1\t77\t11111111111111111111111111111111\tfixture-access\tfixture-renew\t4102444800");
    return BLD_AUTH_REQUIRED;
}
int vault_delete(BldService *s,const char *ref){
    (void)s;
    if(IS(saved_ref,ref)){memset(saved_ref,0,sizeof saved_ref);memset(saved_text,0,sizeof saved_text);}
    return 0;
}
static void trace(const char *op){
    if(getenv("BLD_GUI_TRACE"))fprintf(stderr,"fixture: %s\n",op);
}
static int asset(BldService *s,const HttpRequest *r,HttpResult *out,const char *fmt,int i){
    const char *path=getenv("BLD_GUI_FILES");
    char name[96],full[4096];
    if(!path||*path!='/'||i<0||i>11)return BLD_INVALID;
    int a=snprintf(name,sizeof name,fmt,i);
    int b=snprintf(full,sizeof full,"%s/%s",path,name);
    if(a<0||a>=(int)sizeof name||b<0||b>=(int)sizeof full)return BLD_INVALID;
    trace(name);
    static int held;
    if(r->audience==AUDIO && i==2 && (mode("save-queue")||(mode("save-retry")&&!held))){
        held=1;
        /* Hold the first save until the UI cancels it. Reordering the
         * remaining two items must never touch this request. */
        // A visible, valid prefix must never be published as a full download.
        unsigned char prefix[8192];
        FILE *begin=fopen(full,"rb");
        if(!begin)return BLD_IO;
        size_t used=fread(prefix,1,sizeof prefix,begin);
        fclose(begin);
        if(used!=sizeof prefix||recv_bytes(r,out,prefix,used)!=0)return BLD_IO;
        trace("save-running");
        for(int j=0;j<800&&!interrupted(s);j++)sleep_ms(50);
        if(interrupted(s)){trace("save-stopped");return BLD_CANCELLED;}
        return BLD_TIMEOUT;
    }
    FILE *f=fopen(full,"rb");
    if(!f)return BLD_UNAVAILABLE;
    int rc=0;
    unsigned char buf[16384];
    for(;;){
        if(interrupted(s)){rc=BLD_CANCELLED;break;}
        size_t n=fread(buf,1,sizeof buf,f);
        if(!n){if(ferror(f))rc=BLD_IO;break;}
        if(r->audience==AUDIO && i==0 && mode("slow")){
            sleep_ms(135);
            if(interrupted(s)){rc=BLD_CANCELLED;break;}
        }
        rc=recv_bytes(r,out,buf,n);
        if(rc)break;
    }
    if(r->audience==AUDIO && mode("slow")){
        trace(rc==BLD_CANCELLED?"stream-cancelled":rc?"stream-error":"stream-done");
    }
    fclose(f);
    return rc;
}
static int index_of(const char *text,const char *prefix,int first){
    const char *at=strstr(text,prefix);
    if(!at)return -1;
    at+=strlen(prefix);
    if(!isdigit((unsigned char)*at))return -1;
    long id=strtol(at,NULL,10);
    if(id<first||id>=first+12)return -1;
    return (int)id-first;
}
static int from_hex(char c){return c>='0'&&c<='9'?c-'0':tolower((unsigned char)c)-'a'+10;}
static void query(const char *url,char *dst,size_t cap){
    const char *p=strstr(url,"text=");
    size_t i=0;
    if(p)for(p+=5;*p&&*p!='&'&&i+1<cap;p++){
        unsigned char c=(unsigned char)*p;
        if(*p=='%'&&isxdigit((unsigned char)p[1])&&isxdigit((unsigned char)p[2])){
            c=(unsigned char)(from_hex(p[1])*16+from_hex(p[2]));p+=2;
        }
        dst[i++]=(char)(c<128?tolower(c):c);
    }
    dst[i]=0;
    for(size_t j=0;j+1<i;j++){
        unsigned char b=(unsigned char)dst[j+1];
        if((unsigned char)dst[j]!=0xd0)continue;
        if(b>=0x90&&b<=0x9f)dst[j+1]=(char)(b+32);
        if(b>=0xa0&&b<=0xaf){dst[j]=(char)0xd1;dst[j+1]=(char)(b-32);}
        if(b==0x81){dst[j]=(char)0xd1;dst[j+1]=(char)0x91;}
    }
}
#define DATA(value) do {const char *v=(value);return recv_bytes(r,out,v,strlen(v));}while(0)
#define FILE_DATA(fmt,i) return asset(s,r,out,fmt,i)
#define ADD(value) do {if((rc=add(&body,value)))goto done;}while(0)
static int list_response(const HttpRequest *r,HttpResult *out,int op){
    BldText body={0};
    int rc=0,first=1;
    ADD("{\"result\":");
    if(op==0){
        ADD("{\"library\":{\"tracks\":[");
        for(unsigned i=0;i<12;i++)if(likes&(1u<<i)){
            if(!first){ADD(",");}
            if((rc=format(&body,"{\"id\":%u}",100+i)))goto done;
            first=0;
        }
        ADD("]}}");
    }else if(op==1){
        ADD("[");
        for(unsigned i=0;i<12;i++){
            char id[8];snprintf(id,sizeof id,"%u",100+i);
            if(!strstr(OPT(r->body),id))continue;
            if(!first){ADD(",");}
            ADD(fixture_tracks[i]);first=0;
        }
        ADD("]");
    }else{
        const char *const *sets[]={fixture_tracks,fixture_artists,fixture_albums,fixture_lists};
        const char *const names[]={"tracks","artists","albums","playlists"};
        char filter[1800]={0};query(r->url,filter,sizeof filter);
        ADD("{");
        for(size_t j=0;j<4;j++){
            if(j)ADD(",");
            if((rc=format(&body,"\"%s\":{\"results\":[",names[j])))goto done;
            first=1;
            for(int i=0;i<(j==3?3:12);i++){
                if(!mode("all")&&!strstr(j==3?fixture_list_names[i]:fixture_index_rows[i],filter))continue;
                if(!first)ADD(",");
                ADD(sets[j][i]);first=0;
            }
            ADD("]}");
        }
        ADD("}");
    }
    ADD("}");rc=recv_bytes(r,out,body.data,body.len);
done:
    bld_free(&body);return rc;
}
static int watch_fixture(BldService *s,const HttpRequest *r,HttpResult *out){
    if(!mode("watch")){out->code=404;return BLD_OK;}
    const char *path=getenv("BLD_GUI_FILES");
    const char *known=strrchr(r->url,'/')+1;
    if(!path||*path!='/')return BLD_INVALID;
    char file[4096],hex[65];
    if(snprintf(file,sizeof file,"%s/news.json",path)>=(int)sizeof file)return BLD_INVALID;
    trace("watch-start");
    uint64_t limit=clock_ms()+22000;
    while(!interrupted(s)){
        BldText raw={0};
        if(file_get(file,r->max,&raw))return BLD_IO;
        int rc=hash_hex(raw.data,hex);
        if(!rc&&!IS(hex,known)){
            trace("watch-changed");
            out->code=200;
            rc=recv_bytes(r,out,raw.data,raw.len);
            bld_free(&raw);
            return rc;
        }
        bld_free(&raw);
        if(rc)return rc;
        if(clock_ms()>=limit){trace("watch-unchanged");out->code=204;return BLD_OK;}
        sleep_ms(50);
    }
    trace("watch-cancelled");
    return BLD_CANCELLED;
}
int platform_http(BldService *s,const HttpRequest *r,HttpResult *out){
    const char *url=r->url;
    if(interrupted(s))return BLD_CANCELLED;
    if(!allowed_url(r->audience,url))return BLD_INVALID;
    if(r->audience!=MUSIC && (r->token||r->client||r->device))return BLD_INVALID;
    if(r->audience==REPORT){
        if(!r->upload||r->upload_len<18||r->upload[0]!=31||r->upload[1]!=139||r->body)return BLD_INVALID;
        trace("report");
        if(mode("offline"))return BLD_NETWORK;
        out->code=201;return recv_bytes(r,out,"0011223344556677",16);
    }
    out->code=200;
    if(r->audience==WATCH)return watch_fixture(s,r,out);
    if(r->audience==PUBLIC||r->audience==MIRROR){
        trace(r->audience==MIRROR?"mirror":"github");
        if(mode("offline") || (r->audience==MIRROR&&mode("fallback")))return BLD_NETWORK;
        if(mode("broken"))DATA("{");
        if(mode("stale") && r->audience==MIRROR && !strstr(url,"announcement")){
            trace("mirror-current");
            DATA("[{\"tag_name\":\"v0.2.0.2-build20\",\"draft\":false,\"prerelease\":false,"
                 "\"assets\":[{\"name\":\"YandexMusicBLD-0.2.0.2-Linux-x86_64.tar.gz\",\"size\":1000000}]}]");
        }
        if(r->audience==MIRROR&&mode("malformed"))DATA("{");
        if(strstr(url,"announcement"))FILE_DATA("news.json",0);
        FILE_DATA("updates.json",0);
    }
    if(r->audience==AUTH){
        if(strstr(url,"/device/code")){
            trace("device");
            DATA("{\"user_code\":\"TEST-001\",\"device_code\":\"fixture-only\",\"interval\":2,\"expires_in\":180}");
        }
        if(strstr(url,"revoke_token")){trace("logout");DATA("{\"status\":\"ok\"}");}
        trace("poll");
        if(mode("pending")){out->code=400;DATA("{\"error\":\"authorization_pending\"}");}
        if(mode("deny")){out->code=400;DATA("{\"error\":\"access_denied\"}");}
        DATA("{\"access_token\":\"fixture-access\",\"refresh_token\":\"fixture-renew\",\"expires_in\":90000}");
    }
    if(r->audience==AUDIO){
        int i=index_of(url,"/sound-",0);
        if(mode("unavailable"))return BLD_UNAVAILABLE;
        FILE_DATA(i==0?"sound-%d.flac":"sound-%d.mp3",i);
    }
    if(r->audience==IMAGE){
        int i=index_of(url,"/get-music-content/",1);
        FILE_DATA("cover-%d.png",i<0?1:i);
    }
    if(r->audience==LYRICS){
        trace("LRC");
        DATA("[00:00.00]Тестовая синхронизация\n[00:04.00]Первая строка\n[00:10.00]Вторая строка\n[00:18.00]Третья строка\n");
    }
    if(r->audience!=MUSIC||!r->token||!IS(r->token,"fixture-access"))return BLD_DENIED;
    if(strstr(url,"/account/status")){
        trace("profile");
        DATA("{\"result\":{\"account\":{\"uid\":77,\"login\":\"local-test\",\"displayName\":\"Тест BLD\",\"defaultAvatarId\":\"12345/fixture\"}}}");
    }
    if(mode("rate-limit")){out->code=429;return 0;}
    if(strstr(url,"/get-file-info?")){
        if(mode("slow")){
            if(strstr(url,"quality=nq"))trace("quality-normal");
            if(strstr(url,"quality=hq"))trace("quality-high");
            if(strstr(url,"quality=lq"))trace("quality-low");
            if(strstr(url,"quality=lossless"))trace("quality-lossless");
        }
        FILE_DATA("stream-%d.json",index_of(url,"trackId=",100));
    }
    if(strstr(url,"/rotor/session/")){
        int more=!strstr(url,"/session/new");
        FILE_DATA("wave-%d.json",more);
    }
    if(strstr(url,"/likes/tracks/")){
        int i=index_of(OPT(r->body),"track-ids=",100);
        if(i<0)return BLD_INVALID;
        if(strstr(url,"remove")){trace("unlike");likes&=~(1u<<i);}
        else{trace("like");likes|=1u<<i;}
        DATA("{\"result\":\"ok\"}");
    }
    if(strstr(url,"/likes/tracks")){trace("likes");return list_response(r,out,0);}
    if(strstr(url,"/likes/albums/"))FILE_DATA("albums.json",0);
    if(strstr(url,"/likes/artists/"))FILE_DATA("artists.json",0);
    if(strstr(url,"/playlists/list")||strstr(url,"/likes/playlists"))FILE_DATA("playlists.json",0);
    if(strstr(url,"/playlists/"))FILE_DATA("list-%d.json",index_of(url,"/playlists/",400));
    if(strstr(url,"/albums/"))FILE_DATA("album-%d.json",index_of(url,"/albums/",300));
    if(strstr(url,"/artists/"))FILE_DATA("artist-%d.json",index_of(url,"/artists/",200));
    if(strstr(url,"/search?")){trace("search");return list_response(r,out,2);}
    if(strstr(url,"/similar"))FILE_DATA("similar.json",0);
    if(strstr(url,"/lyrics")){
        trace("lyrics");
        DATA("{\"result\":{\"downloadUrl\":\"https://storage.mds.yandex.net/gui/words\"}}");
    }
    if(strstr(url,"/tracks")&&r->body){trace("tracks");return list_response(r,out,1);}
    trace("unsupported");
    return BLD_UNAVAILABLE;
}
