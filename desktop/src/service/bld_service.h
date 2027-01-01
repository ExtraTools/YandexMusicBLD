#ifndef BLD_SERVICE_H
#define BLD_SERVICE_H
#include <stddef.h>
#include <stdint.h>
#ifdef __cplusplus
extern "C" {
#endif

/* Blocking worker API. Every string is UTF-8. One caller at a time per service.
 * bld_cancel() alone is safe from another thread (including the UI thread).
 * Initialise each output to {0}; bld_free(&out) before reusing or discarding.
 * An OK response can contain zero rows. No token or audio URL crosses this API.
 */
typedef struct BldService BldService;
typedef struct { const char *data_dir; const char *cache_dir; } BldOptions;
typedef struct { char *data; size_t len; } BldText;
typedef struct { const char *key; const char *value; } BldField;
typedef void (*BldCode)(void *user, const char *code, unsigned lifetime_seconds);

enum BldStatus {
    BLD_OK=0, BLD_CANCELLED=1, BLD_AUTH_REQUIRED=2, BLD_HTTP=3,
    BLD_STORAGE=4, BLD_INVALID=5, BLD_FORMAT=6, BLD_LIMIT=7,
    BLD_MEMORY=8, BLD_TIMEOUT=9, BLD_DENIED=10, BLD_UNAVAILABLE=11,
    BLD_IO=12, BLD_RUNTIME=13, BLD_NETWORK=14, BLD_RATE_LIMIT=15
};

BldService *bld_create(const BldOptions *options);
void bld_destroy(BldService *service);
void bld_cancel(BldService *service);
/* Bind cancellation to the job at dequeue, covering the interval before
 * its first API call and any fallback requests within the same job. */
void bld_job_begin(BldService *service);
void bld_job_end(BldService *service);
void bld_free(BldText *out);
const char *bld_message(int status);
int bld_http_status(const BldService *service);

/* Login posts the user code on the worker thread. Copy it before returning.
 * The browser opens only through bld_open_device(), at a fixed URL, no query.
 * Both successful session calls return uid TAB login [TAB name TAB avatarId]. */
int bld_restore(BldService *s, BldText *account);
int bld_login(BldService *s, BldCode show, void *user, BldText *account);
int bld_open_device(void);
int bld_logout(BldService *s);
int bld_forget_local(BldService *s);

/* Empty id and q may be NULL. Only read operations listed in API.md.
 * Only bld_like mutates the user's music collection. */
int bld_fetch(BldService *s, const char *kind, const char *id, const char *q, BldText *rows);
int bld_like(BldService *s, const char *id, int add);
int bld_cache(BldService *s, const char *track_id, const char *quality, BldText *local_path);
void bld_discard_cover(BldService *s,const char *path);
int bld_cover(BldService *s, const char *link, BldText *local_path);
int bld_mirror(BldService *s, const char *kind, BldText *json);
/* previous is the last verified, unmodified feed, or "" on first contact.
 * A successful empty reply means no change. Never falls back to another origin. */
/* A caller-confirmed diagnostic archive. Strictly the paired receiver, no
 * account headers, no redirection and no fallback to another host. */
int bld_report(BldService *s,const unsigned char *gzip,size_t length,BldText *receipt);
int bld_watch(BldService *s, const char *previous, BldText *json);
int bld_public(BldService *s, const char *kind, BldText *json);

/* Offline ABI adapters. No transport, session or filesystem access. */
int bld_service_call(const BldField *fields, size_t count, BldText *out);
int bld_service_request(const char *kind, const char *uid, const char *id,
                        const char *q, const char *ts, BldText *out);
int bld_service_catalog(const char *kind, const void *json, size_t size, BldText *out);

#ifdef __cplusplus
}
#endif
#endif
