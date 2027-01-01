#include "internal.h"
#ifdef BLD_MONOLITHIC
extern uint64_t bld_dispatch(const uint8_t *,size_t,uint8_t *,size_t);
extern uint64_t bld_catalog(const uint8_t *,size_t,const uint8_t *,size_t,uint8_t *,size_t);
#else
#include "bld.h"
#endif
#include <stdarg.h>

void wipe(void *ptr,size_t n) {
    volatile unsigned char *p=ptr;
    while(n--) *p++=0;
}
void bld_free(BldText *v) {
    if(v){ free(v->data); v->data=NULL; v->len=0; }
}
void erase(BldText *v) {
    if(v && v->data) wipe(v->data,v->len);
    bld_free(v);
}
int append(BldText *v,const void *p,size_t n) {
    if(n>MAX_BODY || v->len>MAX_BODY-n) return BLD_LIMIT;
    char *q=realloc(v->data,v->len+n+1);
    if(!q) return BLD_MEMORY;
    if(n) memcpy(q+v->len,p,n);
    v->data=q; v->len+=n; q[v->len]=0;
    return BLD_OK;
}
int add(BldText *v,const char *s){return append(v,s,strlen(s));}
int format(BldText *v,const char *fmt,...) {
    va_list ap;
    va_start(ap,fmt);
    int n=vsnprintf(NULL,0,fmt,ap);
    va_end(ap);
    if(n<0 || (size_t)n>MAX_BODY-v->len) return BLD_LIMIT;
    char *p=realloc(v->data,v->len+(size_t)n+1);
    if(!p) return BLD_MEMORY;
    v->data=p;
    va_start(ap,fmt);
    int result=vsnprintf(p+v->len,(size_t)n+1,fmt,ap);
    va_end(ap);
    if(result!=n) return BLD_FORMAT;
    v->len+=(size_t)n;
    return BLD_OK;
}
int split(char *line,char **parts,size_t max) {
    size_t n=0;
    while(line) {
        if(n==max) return -1;
        parts[n++]=line;
        line=strchr(line,'\t');
        if(line) *line++=0;
    }
    return (int)n;
}
int ascii_token(const char *p,size_t max) {
    if(!p||!*p) return 0;
    for(;*p;++p) if(!max-- || (unsigned char)*p<33 || (unsigned char)*p>126) return 0;
    return 1;
}
int digits(const char *p,size_t max) {
    if(!p||!*p) return 0;
    for(;*p;++p) if(!max-- || *p<'0'||*p>'9') return 0;
    return 1;
}
/* Exclude NUL, overlong representations, UTF-16 surrogates and non-scalars. */
int checked_utf8(const unsigned char *p,size_t n) {
    while(n) {
        unsigned c=*p++; --n;
        if(!c) return 0;
        if(c<128) continue;
        if(c<194||c>244) return 0;
        unsigned rest=c<224 ? 1 : c<240 ? 2 : 3;
        if(n<rest || (c==224&&*p<160) || (c==237&&*p>159) ||
           (c==240&&*p<144) || (c==244&&*p>143)) return 0;
        n-=rest;
        while(rest--) if((*p++&192)!=128) return 0;
    }
    return 1;
}
static int bridge(const char *kind,const void *data,size_t len,BldText *out) {
    if(!out||out->data||!data||!len) return BLD_INVALID;
    if(len>MAX_BODY) return BLD_LIMIT;
    if(!checked_utf8(data,len)) return BLD_FORMAT;
    size_t cap=kind && len>8192?len:8192;
#ifndef BLD_MONOLITHIC
    if(blood_thread_enter()!=0) return BLD_RUNTIME;
#endif
    int rc=BLD_RUNTIME;
    for(int pass=0;pass<2;pass++) {
        char *buf=malloc(cap+1);
        if(!buf){rc=BLD_MEMORY;break;}
        uint64_t n=kind?bld_catalog((const uint8_t *)kind,strlen(kind),data,len,(uint8_t *)buf,cap)
                       :bld_dispatch(data,len,(uint8_t *)buf,cap);
#ifndef BLD_MONOLITHIC
        if(blood_last_trap_code()){free(buf);break;}
#endif
        if(n>MAX_BODY){free(buf);rc=BLD_LIMIT;break;}
        if(n>cap){free(buf);cap=(size_t)n;continue;}
        buf[n]=0;
        if(!checked_utf8((const unsigned char*)buf,(size_t)n)||IS(buf,"!malformed")){
            wipe(buf,(size_t)n);free(buf);rc=BLD_FORMAT;break;
        }
        out->data=buf;out->len=(size_t)n;rc=BLD_OK;break;
    }
#ifndef BLD_MONOLITHIC
    blood_thread_leave();
#endif
    return rc;
}
int bld_raw(const void *src,size_t len,BldText *out){return bridge(NULL,src,len,out);}
int bld_service_catalog(const char *kind,const void *data,size_t len,BldText *out) {
    if(!ascii_token(kind,64)) return BLD_INVALID;
    return bridge(kind,data,len,out);
}
int bld_service_call(const BldField *fields,size_t count,BldText *out) {
    if(!fields||!count||count>128||!out||out->data) return BLD_INVALID;
    BldText src={0};
    int rc=BLD_OK;
    for(size_t i=0;i<count;i++) {
        const char *k=fields[i].key,*v=OPT(fields[i].value);
        if(!ascii_token(k,64) || strpbrk(v,"\t\r\n")) {rc=BLD_INVALID;goto done;}
        for(size_t j=0;j<i;j++) if(IS(fields[j].key,k)){rc=BLD_INVALID;goto done;}
        TRY(format(&src,"%s\t%s\n",k,v));
    }
    rc=bld_raw(src.data,src.len,out);
done:
    erase(&src);return rc;
}
int bld_service_request(const char *k,const char *uid,const char *id,const char *q,const char *ts,BldText *out) {
    BldField f[]={{"op","request"},{"kind",k},{"uid",uid},{"id",id},{"q",q},{"ts",ts}};
    return bld_service_call(f,COUNT(f),out);
}
