#include <string.h>
#include <stdlib.h>
#include <stdio.h>
#include <pthread.h>
#include <assert.h>
#include "bld.h"
static void check(const char *q,const char *prefix){
    uint8_t out[8192];
    uint64_t len=bld_dispatch((const uint8_t *)q,strlen(q),out,sizeof(out));
    if(blood_last_trap_code())fprintf(stderr,"%s\n",blood_last_trap_msg());
    assert(!blood_last_trap_code() && len<sizeof(out));
    out[len]='\0';
    if(strncmp((char*)out,prefix,strlen(prefix))!=0){fprintf(stderr,"unexpected output: %s vs %s\n",out,prefix);assert(0);}
}
static void *run(void *arg) {
    for(int i=0;i<8;i++){
        assert(!blood_thread_enter());
        check("op\tui\npage\thome\n","rsHome\tВыбрать музыку");
        check("op\tui\npage\thome\ntheme\tblood\n","head\tМузыка");
        check("op\tui\npage\thome\nsigned\t1\ntitle\tСевер\n","rsHome\tСевер");
        check("op\tentityLayout\nkind\talbum\nimage\t1\nwidth\t390\nheight\t818\n","532\t238\t96\t96\t16");
        check("op\tpreviewCue\naction\tstart\nduration\t180000\n","59400");
        check("op\tui\npage\tplayer\nwidth\t390\nheight\t818\nbars\t24\n","playerHead\tСейчас играет\t\nrsPlayer\t0\t390\t21\t21\t77\t348\t0\t425");
        check("op\tui\npage\tplayer\ntitle\tМузыка\n","playerHead\tСейчас играет");
        check("op\tui\npage\tplayer\ntheme\tblood\nwidth\t760\nheight\t360\noriginName\tАльбом\n","playerHead\tАльбом\t\nplayerBody\tsplit\t276\t1");
        check("op\tissues\n1700000000000 crash 1\n1700000000001 action play 0\n","1700000000000 crash 1\n");
        check("op\tbackgroundRelease\nchecks\t1\nchecked\t1\navailable\t1\nwifi\t1\nautoStage\t1\n","prepare");
        check("op\torigin\npage\tlisting\nkind\talbum\nid\t21\nheading\tСон\n","album\t21\t\tСон");
        check("op\tui\npage\tupdates\n","head\tОбновления");
        check("op\tqueue\nat\t0\ncount\t2\naction\tnext\n","1");
        check("op\tdecode\nkind\twave\njson\t{\"result\":{\"sequence\":[{\"track\":{\"id\":2,\"title\":\"Track\"}}],\"radioSessionId\":\"x\"}}\n","@session\tx\n2\tTrack");
        check("op\tdecode\nkind\tsearch\njson\t{\"result\":{\"tracks\":{\"results\":[{\"title\":\"ABC\",\"id\":\"99\",\"artists\":[{\"name\":\"Test\"}]}]}}}\n","99\tABC\tTest");
        check("op\tdecode\nkind\tblock\njson\t{\"result\":{\"items\":[{\"type\":\"chart_album_item\",\"data\":{\"chart\":{\"position\":1},\"album\":{\"id\":208,\"title\":\"Голоса\"}}}]}}\n","album\t208\t\tГолоса\t\n");
        check("op\tdecode\nkind\tstream\njson\t{\"result\":{\"downloadInfo\":{\"urls\":[\"https://example.org/a\"],\"codec\":\"flac\"}}}\n","flac\t0\thttps://");
        blood_thread_leave();
    }
    return NULL;
}
static void catalog(void){
    assert(!blood_thread_enter());
    const size_t limit=350000;
    char *req=malloc(limit);assert(req);
    int n=snprintf(req,limit,"op\tdecode\nkind\ttracks\njson\t{\"result\":[");
    for(int i=1;i<=950;i++){
        n+=snprintf(req+n,limit-n,"%s{\"id\":%d,\"durationMs\":277000,\"artists\":[{\"name\":\"BLD\"}],\"title\":\"Музыка 🎶\"}",i==1?"":",",i);
        assert(n<limit-10);
    }
    n+=snprintf(req+n,limit-n,"]}\n");
    uint8_t tiny[64];memset(tiny,0xa5,sizeof(tiny));
    uint64_t len=bld_dispatch((uint8_t*)req,n,tiny,sizeof(tiny));
    assert(!blood_last_trap_code()&&len>8192&&len<limit);
    for(int i=0;i<64;i++)assert(tiny[i]==0xa5);
    uint8_t *full=calloc(len+1,1);assert(full);
    assert(bld_dispatch((uint8_t*)req,n,full,len)==len);
    assert(!blood_last_trap_code()&&strstr((char*)full,"950\tМузыка 🎶\tBLD\t\t277000"));
    int lines=0;for(int i=0;i<len;i++)if(full[i]==10)lines++;
    assert(lines==950);
    // BLD's Android network path now borrows document bytes. Verify the
    // projection is byte-for-byte identical to the line protocol and that
    // the too-small-buffer contract never writes a partial list.
    uint8_t *raw=(uint8_t*)strchr(req,'{');assert(raw);
    size_t bytes=n-(raw-(uint8_t*)req);
    const uint8_t *kind=(const uint8_t*)"tracks";
    assert(bld_catalog(kind,6,raw,bytes,tiny,sizeof(tiny))==len);
    assert(!blood_last_trap_code());
    for(int i=0;i<64;i++)assert(tiny[i]==0xa5);
    uint8_t *out=malloc(bytes);assert(out);
    assert(bld_catalog(kind,6,raw,bytes,out,bytes)==len);
    assert(!blood_last_trap_code()&&!memcmp(full,out,len));
    const char *nice="{\n\t\"result\": [{\"id\":99,\n\"title\":\"Я\\tДа\"}]\n}\n";
    uint64_t projection=bld_catalog(kind,6,(const uint8_t*)nice,strlen(nice),out,bytes);
    assert(projection>0 && projection<bytes && !blood_last_trap_code());
    out[projection]=0;assert(strstr((char*)out,"99\tЯ Да\t"));
    assert(bld_catalog(kind,6,raw,bytes-4,out,bytes)==strlen("!malformed"));
    assert(!memcmp(out,"!malformed",strlen("!malformed")));
    assert(!blood_last_trap_code());
    puts("PASS raw catalog, exact projection, whitespace, truncated input");
    free(out);free(full);free(req);
    check("op\tdevice\naction\tserver\nhost\txy.ynison.music.yandex.ru:443\n","ok");
    check("op\ttransition\nplaying\t1\nautonext\t1\nspeed\t100\nnext\t1\nfade\t6\nduration\t132000\nposition\t126000\nlocal\t1\nprimed\t1\n","blend\t6000");
    check("op\tdecode\nkind\taccount\njson\t{]","!malformed");
    blood_thread_leave();
    printf("PASS %d Unicode songs, %llu bytes, exact-sized output and playback plans\n",lines,(unsigned long long)len);
}
static void playlist_order(void) {
    // All lengths up to 100 and a full 150k catalog, including values
    // above UINT32_MAX as input seeds. No repeated or missing positions.
    assert(!blood_thread_enter());
    uint64_t *slots=malloc(150000*sizeof(uint64_t));
    unsigned char *seen=malloc(150000);
    assert(slots&&seen);
    for(size_t count=1;count<=100||count==150000;count=count==100?150000:count+1){
        for(int pass=0;pass<4;pass++){
            size_t first=pass==0?0:pass==1?count-1:pass==2?count/2:count;
            uint64_t seed=pass==0?UINT64_MAX:72350107ULL*count+pass;
            assert(bld_order(seed,first,slots,count)==count);
            assert(!blood_last_trap_code());
            if(first<count)assert(slots[0]==first);
            memset(seen,0,count);
            for(size_t i=0;i<count;i++){
                assert(slots[i]<count&&!seen[slots[i]]);
                seen[slots[i]]=1;
            }
        }
    }
    assert(!bld_order(0,11,slots,10));
    assert(!bld_order(0,0,slots,150001));
    blood_thread_leave();free(slots);free(seen);
    puts("PASS 404 playlist orders, up to 150000 slots");
}
int main(void){
    playlist_order();
    catalog();
    pthread_t a,b;assert(!pthread_create(&a,NULL,run,NULL));assert(!pthread_create(&b,NULL,run,NULL));
    run(NULL);pthread_join(a,NULL);pthread_join(b,NULL);
    puts("PASS 384 Blood FFI calls on 3 threads");
}
