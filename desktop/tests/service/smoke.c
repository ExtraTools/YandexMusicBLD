#include "internal.h"
#ifdef _WIN32
#include <windows.h>
#else
#include <pthread.h>
#endif

static int check_worker(void) {
    for(int i=0;i<50;i++) {
        BldText rows={0};
        const char json[]="{\"result\":{\"tracks\":{\"results\":[{\"id\":12,\"title\":\"Тест\",\"artists\":[{\"name\":\"А\"}]}]}}}";
        int rc=bld_service_catalog("search",json,sizeof json-1,&rows);
        if(rc || !strstr(rows.data,"12\tТест\tА\t")) return 1;
        bld_free(&rows);
    }
    puts("PASS 50 projections on native worker");
    return 0;
}
#ifdef _WIN32
static DWORD WINAPI worker(LPVOID arg){(void)arg;return (DWORD)check_worker();}
#else
static void *worker(void *arg){(void)arg;return (void*)(intptr_t)check_worker();}
#endif
uint64_t host_native(void) {
    const char *path=getenv("BLD_TEST_DIR");
    if(!path)return 2;
    BldOptions opt={path,path};
    BldService *s=bld_create(&opt);
    if(!s)return 3;
    BldText out={0};
    if(bld_restore(s,&out)!=BLD_AUTH_REQUIRED)return 4;
    if(bld_fetch(s,"wave","","",&out)!=BLD_AUTH_REQUIRED)return 5;
    if(bld_public(s,"other",&out)!=BLD_INVALID || bld_cover(s,"https://localhost/a",&out)!=BLD_INVALID)return 6;
    if(bld_mirror(s,"news",&out)!=BLD_UNAVAILABLE)return 7;
    BldField f[]={{"op","pc.read"},{"kind","skeleton"},{"id","main"}};
    if(bld_service_call(f,COUNT(f),&out)||!strstr(out.data,"/landing/skeleton/main"))return 8;
    bld_free(&out);
    puts("PASS desktop Blood routes");
#ifdef _WIN32
    HANDLE thread=CreateThread(NULL,0,worker,NULL,0,NULL);
    if(!thread||WaitForSingleObject(thread,30000)!=WAIT_OBJECT_0)return 9;
    DWORD code=42;GetExitCodeThread(thread,&code);CloseHandle(thread);if(code)return 10;
#else
    pthread_t t;void *status=NULL;
    if(pthread_create(&t,NULL,worker,NULL)||pthread_join(t,&status)||status)return 11;
#endif
    const char *sample="offline-test-vault";
    char ref[33];
    if(random_hex(ref))return 12;
    int rc=vault_write(s,ref,sample);
#ifdef _WIN32
    if(rc || vault_read(s,ref,&out) || !IS(out.data,sample))return 13;
    bld_free(&out);
    if(vault_delete(s,ref))return 14;
    puts("PASS Windows private DPAPI round trip");
#else
    if(rc!=BLD_STORAGE)return 15;
    puts("PASS Linux without Secret Service fails closed");
#endif
    bld_destroy(s);
    puts("PASS monolithic Blood + native API");
    return 123;
}
