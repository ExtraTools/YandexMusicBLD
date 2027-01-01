#ifndef BLD_INTERNAL_H
#define BLD_INTERNAL_H
#include "bld_service.h"
#include "bld_stream.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <stdatomic.h>
#include <time.h>
#include <ctype.h>
#include <errno.h>

#define MAX_BODY (4u * 1024u * 1024u)
#define MAX_KEY 8192u
#define MAX_MEDIA (256u * 1024u * 1024u)
#define MAX_ART (5u * 1024u * 1024u)
#define COUNT(x) (sizeof(x) / sizeof((x)[0]))
#define IS(a,b) (strcmp((a),(b))==0)
#define OPT(a) ((a)?(a):"")
#define TRY(f) do { rc=(f); if (rc) goto done; } while(0)

typedef struct {
    char access[MAX_KEY+1], refresh[MAX_KEY+1], uid[24], device[33];
    uint64_t expires;
} Session;

struct BldService {
    char *data_dir, *cache_dir;
    Session auth;
    atomic_uint cancel;
    unsigned current,job_cancel;
    int in_job;
    int status;
    void *platform;
    struct CacheIndex *index[2];
};
typedef enum { AUTH, MUSIC, AUDIO, IMAGE, LYRICS, PUBLIC, MIRROR, WATCH, REPORT } Audience;
typedef struct {
    Audience audience;
    const char *url;
    const char *token;
    const char *client;
    const char *device;
    const char *body;
    const unsigned char *upload;
    size_t upload_len;
    int json;
    size_t max;
    FILE *sink;
    const BldProgress *progress;
    int (*filter)(void *state,const void *bytes,size_t n);
    void *filter_state;
} HttpRequest;
typedef struct {
    BldText body, location;
    size_t received, allocated;
    int code;
} HttpResult;

void wipe(void *ptr,size_t n);
void erase(BldText *text);
int append(BldText *out,const void *data,size_t len);
int add(BldText *out,const char *s);
int format(BldText *out,const char *pattern,...);
int split(char *line,char **parts,size_t max);
int ascii_token(const char *text,size_t max);
int digits(const char *text,size_t max);
int checked_utf8(const unsigned char *p,size_t n);
int bld_raw(const void *src,size_t len,BldText *out);
int interrupted(const BldService *s);
int start(BldService *s,BldText *out);
int recv_bytes(const HttpRequest *req,HttpResult *res,const void *data,size_t len);
int allowed_url(Audience kind,const char *url);
int request(BldService *s,HttpRequest req,BldText *out);
int api(BldService *s,Session *auth,const char *op,const char *kind,const char *id,const char *q,BldText *raw);
int authenticate(BldService *s,Session *session,BldText *account);
int refresh_token(BldService *s);
int form_param(BldText *dst,const char *key,const char *value);
int project(BldService *s,const char *op,const char *kind,const char *id,const char *q,const char *projection,BldText *out);
int bld_lyrics(BldService *s,const char *id,const char *q,BldText *out);

extern const char svc_client_id[],svc_client_secret[],svc_client[],svc_mobile[],svc_sign[],svc_mirror[],svc_anchor[],svc_pin[];
int platform_init(BldService *s);
void platform_done(BldService *s);
void platform_cancel(BldService *s);
void platform_reset(BldService *s);
int platform_http(BldService *s,const HttpRequest *req,HttpResult *res);
int vault_write(BldService *s,const char *ref,const char *text);
int vault_read(BldService *s,const char *ref,BldText *text);
int vault_delete(BldService *s,const char *ref);
int random_bytes(uint8_t *dst,size_t n);
int digest_bytes(const char *key,const void *data,size_t n,uint8_t out[32]);
uint64_t clock_ms(void);
void sleep_ms(unsigned ms);
uint64_t cache_available(const char *dir);
FILE *private_create(const char *path);
FILE *private_open(const char *path);
int remove_file(const char *path);
int commit_file(const char *tmp,const char *final);
int data_path(const char *dir,const char *leaf,BldText *out);
int file_put(const char *path,const void *data,size_t n);
int file_get(const char *path,size_t max,BldText *out);
int hash_hex(const char *text,char out[65]);
int random_hex(char out[33]);
int store_save(BldService *s,const Session *session);
int store_load(BldService *s,Session *session);
int store_clear(BldService *s);
#endif
