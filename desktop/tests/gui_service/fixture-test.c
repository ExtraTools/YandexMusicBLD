#include "internal.h"
#include "bld_stream.h"
#define CHECK(e) do{if(!(e)){fprintf(stderr,"FAIL line %d: %s\n",__LINE__,#e);exit(1);}}while(0)
static int lookup_count;
static int unavailable(void *x,const char *id,const char *quality,BldText *out){
    (void)x;(void)id;(void)quality;(void)out;++lookup_count;
    return BLD_UNAVAILABLE;
}
static int no_progress(void *x,FILE *writer,uint64_t total){
    (void)x;(void)writer;(void)total;CHECK(0);return -1;
}
static void unexpected(void *x,int ok){(void)x;(void)ok;CHECK(0);}
static void code(void *arg,const char *value,unsigned ttl){(void)arg;CHECK(IS(value,"TEST-001")&&ttl>0);}
static void test(BldService *s,const char *k,const char *id,const char *q,const char *want){
    BldText rows={0};int rc=bld_fetch(s,k,id,q,&rows);
    if(rc||!rows.data||!strstr(rows.data,want)){
        fprintf(stderr,"unexpected fixture %s status %d length %zu\n",k,rc,rows.len);
        exit(2);
    }
    bld_free(&rows);
}
int main(int argc,char **argv){
    CHECK(argc==2);
    BldOptions opt={argv[1],argv[1]};
    BldService *s=bld_create(&opt);
    BldText text={0};
    CHECK(s);
    CHECK(bld_restore(s,&text)==BLD_AUTH_REQUIRED);
    CHECK(!bld_login(s,code,NULL,&text)&&strstr(text.data,"Тест BLD"));bld_free(&text);
    CHECK(!bld_restore(s,&text));bld_free(&text);
    test(s,"wave","","","@session\tfixture-session");
    test(s,"more","fixture-session","100,101","106\t");
    test(s,"likes","","","101\n");
    test(s,"likedTracks","0","","River Panel");
    CHECK(!bld_like(s,"102",1));test(s,"likes","","","102\n");
    CHECK(!bld_like(s,"102",0));
    test(s,"playlists","","","Вечерний маршрут");
    test(s,"playlist","400","","River Panel");
    test(s,"sharedList","402","77","River Panel");
    test(s,"artist","201","","River Panel");
    test(s,"album","301","","Signals 02");
    test(s,"search","0","ОРБИТА","Орбита 01");
    test(s,"findArtists","0","river","201\t");
    test(s,"findAlbums","0","river","301\t");
    test(s,"findLists","0","Вечер","400\t");
    test(s,"lyrics","101","LRC","Первая строка");
    CHECK(!bld_cache(s,"101","normal",&text)&&strstr(text.data,".mp3"));bld_free(&text);
    CHECK(!bld_cache(s,"100","lossless",&text)&&strstr(text.data,".flac"));bld_free(&text);
    // A media worker has no session. A cache hit for its active scope
    // must not require the account worker, even for a missing connection.
    BldService *media=bld_create(&opt);
    char scope[65]={0};
    CHECK(media&&bld_media_scope(media,scope)==BLD_AUTH_REQUIRED);
    const BldProgress observer={NULL,no_progress,unexpected,unavailable,scope};
    CHECK(bld_cache_progress(media,"101","normal",&text,&observer)==BLD_AUTH_REQUIRED);
    CHECK(bld_media_scope(s,scope)==BLD_OK);
    CHECK(!bld_cache_progress(media,"101","normal",&text,&observer)&&strstr(text.data,".mp3")&&!lookup_count);
    bld_free(&text);
    bld_job_begin(media);bld_cancel(media);
    CHECK(bld_cache_progress(media,"101","normal",&text,&observer)==BLD_CANCELLED&&!lookup_count);
    bld_job_end(media);
    scope[0]=scope[0]=='0'?'1':'0';
    CHECK(bld_cache_progress(media,"101","normal",&text,&observer)==BLD_UNAVAILABLE&&lookup_count>0);
    bld_destroy(media);
    CHECK(!bld_cover(s,"avatars.mds.yandex.net/get-music-content/2/%%",&text));bld_free(&text);
    CHECK(!bld_mirror(s,"news",&text)&&text.len);bld_free(&text);
    CHECK(!bld_public(s,"updates",&text)&&text.len);bld_free(&text);
    CHECK(!bld_logout(s)&&bld_restore(s,&text)==BLD_AUTH_REQUIRED);
    bld_destroy(s);puts("PASS GUI test-only provider and real Blood service ABI");
}
