#ifndef BLD_STREAM_H
#define BLD_STREAM_H
#include "bld_service.h"
#include <stdio.h>

int interrupted(const BldService *s);

/* Only the account thread is allowed to access the authenticated catalogue.
 * scope is an opaque cache namespace, not a credential. It is captured once
 * after sign-in so cache hits never queue behind an active network request. */
int bld_can_preload(const BldService *s);
void bld_touch_audio(BldService *s,const char *path);
int bld_media_scope(const BldService *s,char scope[65]);
typedef int (*BldResolve)(void *user,const char *id,const char *quality,BldText *out);
int bld_resolve_audio(BldService *s,const char *id,const char *quality,BldText *out);

/* Optional consumer of one cache transaction. Calls are serialized on the
 * media worker. Only bytes from successful, approved media responses reach
 * append(), never tokens, URLs or server paths. No consumer owns the writer.
 * finish() closes one attempt after commit or abort; retries start anew. */
typedef struct {
    void *user;
    int (*append)(void *user,FILE *writer,uint64_t total);
    void (*finish)(void *user,int committed);
    BldResolve resolve;
    const char *scope;
} BldProgress;
int bld_cache_progress(BldService *s,const char *id,const char *quality,
                       BldText *out,const BldProgress *progress);
#endif
