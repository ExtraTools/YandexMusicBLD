/* Shared OS, raster and worker boundary for the Blood frontend. */
#ifndef BLD_PC_COMMON_H
#define BLD_PC_COMMON_H
#include "os.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <math.h>
#include <limits.h>
#define PATH_CAP 32768
#define MAX_COVER (6*1024*1024)
extern char data_dir[PATH_CAP],cache_dir[PATH_CAP],music_dir[PATH_CAP];
extern int px_w,px_h,px_dpi;
extern uint32_t *pixels;
static inline int lo(int a,int b){return a<b?a:b;}
static inline int hi(int a,int b){return a>b?a:b;}
static inline int between(int x,int a,int b){return x<a?a:x>b?b:x;}
static inline int px(int v) {return (int)(((int64_t)v*px_dpi+(v<0?-48:48))/96);}
static inline int dp(int v) {return (int)(((int64_t)v*96+px_dpi/2)/px_dpi);}
static inline char *copy_bytes(const void *p,size_t n) {
    if(n>64u*1024u*1024u) return NULL;
    char *s=(char*)malloc(n+1); if(!s)return NULL;
    if(n)memcpy(s,p,n);
    s[n]=0;return s;
}
static inline char *copy_string(const char *s){return copy_bytes(s,strlen(s));}
static inline void put_string(char *d,size_t cap,const char *s) {
    if(!cap)return;
    size_t n=strlen(s);if(n>=cap)n=cap-1;
    memmove(d,s,n);d[n]=0;
}
static inline int equal(const char *a,const char *b){return strcmp(a,b)==0;}
static inline int join_name(char *d,size_t cap,const char *dir,const char *tail){
    size_t a=strlen(dir),b=strlen(tail);
    if(a+1+b>=cap)return 0;
    memmove(d,dir,a);d[a]='/';memcpy(d+a+1,tail,b+1);return 1;
}
FILE *utf_open(const char *name,const char *mode);
unsigned char *read_limit(const char *name,size_t max,size_t *len);
int atomic_private(const char *path, const void *buf, size_t size);
uint32_t mix_color(uint32_t a,uint32_t b,int k);
int render_crop(int *x0,int *y0,int *x1,int *y1);
void render_start(int animate);
void render_present(void);
void pc_motion(int32_t x,int32_t y,int32_t w,int32_t h);
void render_clip(int x,int y,int w,int h);
void render_init(void);
void render_close(void);
void render_chrome(int x,int y,int w,int h,float time,const float *sound,const float *rays);
unsigned char *cover_tile(const unsigned char *p,size_t n,int side);
void render_upload(const char *key,int width,int height,unsigned char *rgba);
void media_levels(float *levels);
void audio_tick(void);
uint64_t audio_read(int id);
int audio_command(const char *cmd,const char *value);
void worker_start(void);
void worker_collect(void);
int worker_save_progress(void);
int worker_command(const char *cmd,const char *value);
int worker_play_early(const char *id_and_duration);
void worker_shutdown(void);
void post_event(const char *action,char *value); /* UI thread, takes ownership */
void journal_start(void);
void journal_tick(void);
void journal_save(void);
void journal_finished(void);
int journal_action(const char *cmd,const char *value);
unsigned char *journal_gzip(const char *text,size_t *n);
void debug_metric(const char *tag,uint64_t ms,int result);
#endif
