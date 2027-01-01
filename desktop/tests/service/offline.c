#include <sys/stat.h>
#include <unistd.h>
#include "internal.h"

#define CHECK(x) do { if(!(x)){fprintf(stderr,"FAIL line %d: %s\n",__LINE__,#x); exit(2);} } while(0)
const char svc_client_id[]="test-client",svc_client_secret[]="test-client-param";
const char svc_client[]="fixture",svc_mobile[]="fixture-mobile",svc_sign[]="fixture-only";
const char svc_mirror[]="https://mirror.example.invalid:8443",svc_anchor[]="",svc_pin[]="";
static struct {char ref[33],text[20000];} vault[3];
static int locked,oauth_polls,denied,cancel_poll,auth_refresh,requests,bad_cdn,submits,media_gets,code_count,cover_gets;
static int rejected,wrong_user,require_refresh,playback=0;
int vault_write(BldService *s,const char *ref,const char *text){
    (void)s;
    if(locked)return BLD_STORAGE;
    for(int i=0;i<3;i++)if(!vault[i].ref[0]){
        CHECK(strlen(text)<sizeof vault[i].text);
        strcpy(vault[i].ref,ref);strcpy(vault[i].text,text);return 0;
    }
    return BLD_STORAGE;
}
int vault_read(BldService *s,const char *ref,BldText *out){
    (void)s;if(locked)return BLD_STORAGE;
    for(int i=0;i<3;i++)if(IS(ref,vault[i].ref))return add(out,vault[i].text);
    return BLD_STORAGE;
}
int vault_delete(BldService *s,const char *ref){
    (void)s;
    for(int i=0;i<3;i++)if(IS(ref,vault[i].ref)){memset(&vault[i],0,sizeof vault[i]);return 0;}
    return BLD_STORAGE;
}
static int fixture(const HttpRequest *r,HttpResult *out,const char *name) {
    FILE *f=fopen(name,"rb");
    CHECK(f);
    unsigned char buf[1024];size_t n;
    int rc=0;
    while((n=fread(buf,1,sizeof buf,f))>0&&!rc)rc=recv_bytes(r,out,buf,n);
    fclose(f);return rc;
}
#define TRACK "{\"id\":12,\"title\":\"Тон\",\"durationMs\":1000,\"artists\":[{\"id\":27,\"name\":\"Пример\"}],\"albums\":[{\"id\":31}]}"
#define RESULT(obj) "{\"result\":" obj "}"
#define JSON(text) do {const char *payload=(text);return recv_bytes(r,out,payload,strlen(payload));}while(0)
int platform_http(BldService *s,const HttpRequest *r,HttpResult *out) {
    requests++;
    CHECK(allowed_url(r->audience,r->url));
    out->code=200;
    if(r->audience!=MUSIC)CHECK(!r->client&&!r->token&&!r->device);
    if(r->audience==PUBLIC||r->audience==MIRROR){
        CHECK(!r->body);
        if(rejected){out->code=302;return add(&out->location,"https://wrong.invalid/file");}
        JSON(strstr(r->url,"announcement")?"{\"enabled\":false}":"[]");
    }
    if(r->audience==AUTH){
        CHECK(r->body);
        if(strstr(r->url,"device/code")) {
            CHECK(strstr(r->body,"device_id=")&&strstr(r->body,"scope=music%3Acontent"));
            JSON("{\"user_code\":\"ABC-001\",\"device_code\":\"offline-code\",\"interval\":2,\"expires_in\":180}");
        }
        if(strstr(r->url,"revoke_token"))JSON("{\"status\":\"ok\"}");
        if(strstr(r->body,"grant_type=refresh_token")){
            auth_refresh++;
            JSON("{\"access_token\":\"offline-new\",\"refresh_token\":\"offline-refresh-2\",\"expires_in\":7200}");
        }
        CHECK(strstr(r->body,"grant_type=device_code")&&strstr(r->body,"code=offline-code"));
        oauth_polls++;
        if(cancel_poll)bld_cancel(s);
        if(denied){out->code=400;JSON("{\"error\":\"access_denied\"}");}
        JSON("{\"access_token\":\"offline-access\",\"refresh_token\":\"offline-refresh\",\"expires_in\":7200}");
    }
    if(r->audience==AUDIO){
        media_gets++;
        if(playback>=4 && strstr(r->url,"tone.mp4")){
            if(playback==6)return fixture(r,out,"fixtures/short.mp4");
            if(playback==7){bld_cancel(s);return BLD_CANCELLED;}
            return fixture(r,out,playback==5?"fixtures/late.mp4":"fixtures/front.mp4");
        }
        if(bad_cdn==1){out->code=307;return add(&out->location,"https://yandex.net.wrong.invalid/track");}
        if(bad_cdn==2){int rc=fixture(r,out,"fixtures/tone.mp3");bld_cancel(s);return rc;}
        if(bad_cdn==5)JSON("XXXXftypisominvalidAudio");
        if(bad_cdn==3)JSON("<html>login required</html>");
        return fixture(r,out,playback==1?"fixtures/tone.flac":"fixtures/tone.mp3");
    }
    if(r->audience==IMAGE){
        cover_gets++;CHECK(strstr(r->url,"400x400"));
        if(bad_cdn==4)return recv_bytes(r,out,"x",r->max+1);
        return fixture(r,out,"fixtures/test.jpg");
    }
    if(r->audience==LYRICS)JSON("[00:00.10]Строка\n");
    CHECK(r->audience==MUSIC&&r->token&&r->client);
    if(require_refresh&&IS(r->token,"offline-access")){out->code=401;return BLD_OK;}
    if(strstr(r->url,"/account/status")) {
        if(wrong_user)JSON(RESULT("{\"account\":{\"uid\":88,\"login\":\"other\"}}"));
        JSON(RESULT("{\"account\":{\"uid\":77,\"login\":\"tester\",\"displayName\":\"Пример\"}}"));
    }
    if(strstr(r->url,"/search?")){
        CHECK(strstr(r->url,"text=%D0%A2%D0%BE%D0%BD%20%26%20%2B"));
        JSON(RESULT("{\"tracks\":{\"results\":[" TRACK "]}}"));
    }
    if(strstr(r->url,"/likes/tracks/")){
        CHECK(IS(r->body,"track-ids=12"));
        submits++;JSON(RESULT("\"ok\""));
    }
    if(strstr(r->url,"/users/77/likes/tracks"))JSON(RESULT("{\"library\":{\"tracks\":[{\"id\":12},{\"id\":34}]}}"));
    if(strstr(r->url,"/tracks/12/lyrics")){
        CHECK(strstr(r->url,"format=LRC")&&strstr(r->url,"&sign="));
        JSON(RESULT("{\"downloadUrl\":\"https://storage.mds.yandex.net/words\"}"));
    }
    if(strstr(r->url,"/tracks")){
        if(strstr(r->url,"/artists"))JSON(RESULT("{\"tracks\":[" TRACK "]}"));
        CHECK(IS(r->body,"track-ids=12%2C34"));
        JSON(RESULT("[" TRACK "]"));
    }
    if(strstr(r->url,"/albums/"))JSON(RESULT("{\"title\":\"Пластинка\",\"volumes\":[[" TRACK "]]}"));
    if(strstr(r->url,"/playlists/"))JSON(RESULT("{\"title\":\"Набор\",\"tracks\":[{\"track\":" TRACK "}]}"));
    if(strstr(r->url,"/rotor/session/")){
        CHECK(r->json&&strstr(r->body,"user:onyourwave"));
        JSON(RESULT("{\"radioSessionId\":\"test\",\"batchId\":\"seq\",\"sequence\":[{\"track\":" TRACK "}]}"));
    }
    if(strstr(r->url,"/landing/skeleton/main")){
        CHECK(r->device&&IS(r->client,svc_mobile));
        JSON(RESULT("{\"blocks\":[{\"type\":\"TRACKS\",\"data\":{\"title\":\"Главная\",\"uri\":\"/landing-blocks/fixture\"}}]}"));
    }
    if(strstr(r->url,"/get-file-info")){
        CHECK(strstr(r->url,"transports=raw")&&strstr(r->url,"sign="));
        if(playback==8)return BLD_NETWORK;
        if(playback>=4 && strstr(r->url,"quality=lossless")){
            CHECK(strstr(r->url,"flac-mp4"));
            JSON(RESULT("{\"downloadInfo\":{\"codec\":\"flac-mp4\",\"url\":\"https://storage.mds.yandex.net/tone.mp4\"}}"));
        }
        if(playback==1)JSON(RESULT("{\"downloadInfo\":{\"codec\":\"flac\",\"url\":\"https://storage.mds.yandex.net/tone.flac\"}}"));
        if(playback==3)JSON(RESULT("{\"downloadInfo\":{\"codec\":\"mp3\",\"transport\":\"encraw\",\"url\":\"https://storage.mds.yandex.net/tone.mp3\"}}"));
        if(playback==2)JSON(RESULT("{\"downloadInfo\":{\"codec\":\"mp3\",\"preview\":true,\"url\":\"https://storage.mds.yandex.net/tone.mp3\"}}"));
        if(strstr(r->url,"codecs=mp3%2C"))JSON(RESULT("{\"downloadInfo\":{\"codec\":\"aac\",\"url\":\"https://storage.mds.yandex.net/tone.aac\"}}"));
        CHECK(strstr(r->url,"codecs=mp3&"));
        JSON(RESULT("{\"downloadInfo\":{\"codec\":\"mp3\",\"url\":\"https://storage.mds.yandex.net/tone.mp3\"}}"));
    }
    CHECK(0);return BLD_HTTP;
}
static void code(void *state,const char *text,unsigned ttl){
    CHECK(IS(text,"ABC-001")&&ttl==180);
    code_count++;
    if(state)bld_cancel((BldService*)state);
}
static void expect(BldService *s,const char *kind,const char *id,const char *q,const char *value){
    BldText rows={0};
    int status=bld_fetch(s,kind,id,q,&rows);
    if(status||!rows.data||!strstr(rows.data,value)){
        fprintf(stderr,"unexpected fixture: %s => %d (%zu bytes)\n",kind,status,rows.len);
        exit(3);
    }
    bld_free(&rows);
}
static void legacy_mp3(BldService *s,const char *id){
    BldText key={0},name={0},path={0},mp3={0};
    char scope[65],hash[65];
    CHECK(!bld_media_scope(s,scope));
    CHECK(!format(&key,"%s/%s/lossless",scope,id));
    CHECK(!hash_hex(key.data,hash));
    CHECK(!format(&name,"bld-audio-%s.mp3",hash));
    CHECK(!data_path(s->cache_dir,name.data,&path));
    CHECK(!file_get("fixtures/tone.mp3",MAX_MEDIA,&mp3));
    CHECK(!file_put(path.data,mp3.data,mp3.len));
    bld_free(&mp3);bld_free(&path);bld_free(&key);bld_free(&name);
}
static void check_flac(const BldText *path,const char *dst){
    BldText data={0};
    CHECK(strstr(path->data,".flac"));
    CHECK(!file_get(path->data,MAX_MEDIA,&data)&&data.len>42&&!memcmp(data.data,"fLaC",4));
    CHECK(!file_put(dst,data.data,data.len));
    bld_free(&data);
}
static void generated_path(BldService *s,unsigned id,BldText *out){
    char name[96];
    snprintf(name,sizeof name,"bld-audio-%064x.flac",id);
    CHECK(!data_path(s->cache_dir,name,out));
}
static int present(BldService *s,unsigned id){
    BldText path={0};
    generated_path(s,id,&path);
    FILE *f=private_open(path.data);
    int ok=f!=NULL;
    if(f)fclose(f);
    bld_free(&path);return ok;
}
static void add_cached(BldService *s,unsigned id,long size){
    BldText path={0};generated_path(s,id,&path);
    FILE *f=private_create(path.data);
    CHECK(f&&size>=16&&fwrite("fLaC",1,4,f)==4);
    CHECK(!fseek(f,size-1,SEEK_SET)&&fputc(0,f)!=EOF&&!fclose(f));
    bld_touch_audio(s,path.data);bld_free(&path);
}
static void check_eviction(BldService *s){
    BldText manual={0},first={0},locked={0},db={0},list={0};
    CHECK(!data_path(s->cache_dir,"my-local-file.flac",&manual));
    CHECK(!file_put(manual.data,"keep",4));
    bld_touch_audio(s,manual.data);
    bld_discard_cover(s,manual.data);
    for(unsigned i=1;i<=10;i++)add_cached(s,i,512);
    generated_path(s,1,&first);
    bld_touch_audio(s,first.data);
    add_cached(s,11,512);
    CHECK(present(s,1)&&!present(s,2)&&present(s,11));
    /* A directory cannot be unlinked as a file, simulating a busy path. */
    generated_path(s,3,&locked);
    CHECK(!remove_file(locked.data)&&!mkdir(locked.data,0700));
    add_cached(s,12,512);
    CHECK(!present(s,4)&&present(s,5)&&present(s,1));
    CHECK(!rmdir(locked.data));
    add_cached(s,13,160L*1024*1024);
    add_cached(s,14,160L*1024*1024);
    add_cached(s,15,160L*1024*1024);
    CHECK(!present(s,13)&&present(s,14)&&present(s,15));
    CHECK(!data_path(s->cache_dir,"bld-audio-v1",&db));
    CHECK(!file_get(db.data,32768,&list));
    CHECK(!strstr(list.data,"my-local-file")&&!strstr(list.data,"00000d.flac"));
    CHECK(strstr(list.data,"00000e.flac")&&strstr(list.data,"00000f.flac"));
    bld_free(&list);
    CHECK(!file_get(manual.data,8,&list)&&IS(list.data,"keep"));
    bld_free(&manual);bld_free(&first);bld_free(&locked);bld_free(&db);bld_free(&list);
    puts("PASS warm hit promotes LRU, busy path skipped, count and byte caps, local file untouched");
}
int main(void){
    const char *path=getenv("BLD_TEST_DIR");CHECK(path);
    BldOptions opt={path,path};
    BldService *s=bld_create(&opt);
    BldText out={0};CHECK(s);
    CHECK(bld_restore(s,&out)==BLD_AUTH_REQUIRED);
    CHECK(bld_public(s,"updates",&out)==0&&IS(out.data,"[]"));bld_free(&out);
    CHECK(bld_public(s,"news",&out)==0);bld_free(&out);
    CHECK(bld_mirror(s,"news",&out)==0);bld_free(&out);
    rejected=1;
    CHECK(bld_public(s,"news",&out)==BLD_HTTP&&!out.data);
    CHECK(bld_mirror(s,"updates",&out)==BLD_HTTP&&!out.data);
    rejected=0;
    CHECK(!allowed_url(IMAGE,"https://avatars.mds.yandex.net:443/foo"));
    CHECK(!allowed_url(IMAGE,"https://avatars.mds.yandex.net.invalid/foo"));
    CHECK(!allowed_url(AUDIO,"https://storage.mds.yandex.net@invalid/track"));
    CHECK(!allowed_url(PUBLIC,"https://api.github.com/other"));
    CHECK(!allowed_url(MIRROR,"https://mirror.example.invalid:8443/v1/other"));
    CHECK(bld_watch(s,"",&out)==BLD_UNAVAILABLE&&!out.data);
    CHECK(bld_public(s,"http://outside/",&out)==BLD_INVALID);
    puts("PASS public API and mirror allowlists, no auth, no redirect");
    CHECK(bld_login(s,code,s,&out)==BLD_CANCELLED&&oauth_polls==0);
    cancel_poll=1;
    CHECK(bld_login(s,code,NULL,&out)==BLD_CANCELLED&&oauth_polls==1);
    cancel_poll=0;denied=1;
    CHECK(bld_login(s,code,NULL,&out)==BLD_DENIED);
    denied=0;locked=1;
    CHECK(bld_login(s,code,NULL,&out)==BLD_STORAGE&&!out.data);
    CHECK(!s->auth.access[0]);
    locked=0;
    CHECK(!bld_login(s,code,NULL,&out)&&strstr(out.data,"77\ttester")&&code_count==5);
    bld_free(&out);bld_destroy(s);
    s=bld_create(&opt);CHECK(s);
    locked=1;
    CHECK(bld_restore(s,&out)==BLD_STORAGE&&!s->auth.access[0]);
    locked=0;wrong_user=1;
    CHECK(bld_restore(s,&out)==BLD_DENIED&&!s->auth.access[0]);
    wrong_user=0;
    CHECK(bld_restore(s,&out)==BLD_OK);bld_free(&out);
    puts("PASS login/cancel during code and poll/denial/fail closed/restart/owner");
    int before=requests;
    CHECK(bld_fetch(s,"like","12","",&out)==BLD_INVALID);
    CHECK(bld_fetch(s,"search","","bad\nkind\tlike",&out)==BLD_INVALID);
    CHECK(bld_fetch(s,"block","https://wrong.invalid/","",&out)==BLD_INVALID);
    CHECK(submits==0&&before==requests);
    require_refresh=1;
    expect(s,"search","","Тон & +","Тон\tПример");
    CHECK(auth_refresh==1);
    expect(s,"wave","","","@session\ttest\n@batch\tseq\n12");
    expect(s,"likes","","","12\n34\n");
    expect(s,"likedTracks","0","","Тон");
    expect(s,"artist","27","","Тон");
    expect(s,"album","31","","@record\tПластинка");
    expect(s,"playlist","22","","Тон");
    expect(s,"skeleton","","","/landing-blocks/fixture");
    expect(s,"lyrics","12","LRC","[00:00.10]Строка");
    CHECK(!bld_like(s,"12",1)&&!bld_like(s,"12",0)&&submits==2);
    puts("PASS refresh/search/wave/collection/artist/album/playlist/feed/lyrics");
    CHECK(!bld_cache(s,"12","auto",&out)&&strstr(out.data,".mp3"));bld_free(&out);
    CHECK(!bld_cache(s,"12","auto",&out)&&media_gets==1);bld_free(&out);
    playback=1;
    CHECK(!bld_cache(s,"13","lossless",&out)&&strstr(out.data,".flac"));bld_free(&out);
    playback=2;CHECK(bld_cache(s,"14","normal",&out)==BLD_UNAVAILABLE&&media_gets==2);
    playback=3;CHECK(bld_cache(s,"15","normal",&out)==BLD_UNAVAILABLE&&media_gets==2);
    playback=0;bad_cdn=1;
    CHECK(bld_cache(s,"20","normal",&out)==BLD_INVALID&&!out.data);
    bad_cdn=2;CHECK(bld_cache(s,"21","normal",&out)==BLD_CANCELLED&&!out.data);
    bad_cdn=3;CHECK(bld_cache(s,"22","normal",&out)==BLD_FORMAT&&!out.data);
    bad_cdn=5;CHECK(bld_cache(s,"23","normal",&out)==BLD_FORMAT&&!out.data);
    bad_cdn=4;
    CHECK(bld_cover(s,"avatars.mds.yandex.net/get-test/1/%%",&out)==BLD_LIMIT&&!out.data);
    bad_cdn=0;
    CHECK(!bld_cover(s,"avatars.mds.yandex.net/get-test/1/%%",&out)&&strstr(out.data,".jpg"));bld_free(&out);
    CHECK(!bld_cover(s,"//avatars.mds.yandex.net/get-test/1/%%",&out)&&cover_gets==2);bld_free(&out);
    legacy_mp3(s,"24");playback=4;
    CHECK(!bld_cache(s,"24","lossless",&out));
    check_flac(&out,"front.flac");bld_free(&out);
    int prior=requests;
    CHECK(!bld_cache(s,"24","lossless",&out)&&strstr(out.data,".flac")&&requests==prior);
    bld_free(&out);
    playback=5;CHECK(!bld_cache(s,"25","lossless",&out));
    check_flac(&out,"late.flac");bld_free(&out);
    playback=6;CHECK(!bld_cache(s,"26","lossless",&out)&&strstr(out.data,".mp3"));bld_free(&out);
    playback=8;CHECK(!bld_cache(s,"26","lossless",&out)&&strstr(out.data,".mp3"));bld_free(&out);
    CHECK(bld_cache(s,"28","lossless",&out)==BLD_NETWORK&&!out.data);
    playback=4;CHECK(!bld_cache(s,"26","lossless",&out)&&strstr(out.data,".flac"));bld_free(&out);
    playback=7;CHECK(bld_cache(s,"27","lossless",&out)==BLD_CANCELLED&&!out.data);
    playback=4;CHECK(!bld_cache(s,"27","lossless",&out)&&strstr(out.data,".flac"));bld_free(&out);
    puts("PASS FLAC in MP4, old MP3 cache, warm offline hit, truncated audio, cancel and retry");
    check_eviction(s);
    CHECK(bld_logout(s)==0);
    CHECK(bld_restore(s,&out)==BLD_AUTH_REQUIRED&&!out.data);
    CHECK(bld_cache(s,"12","high",&out)==BLD_AUTH_REQUIRED&&!out.data);
    puts("PASS AAC -> MP3, FLAC, images, size caps, cancelled writes, no previews, logout");
    bld_destroy(s);
    return 0;
}
