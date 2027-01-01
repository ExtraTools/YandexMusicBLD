#ifndef BLD_FLAC_STREAM_H
#define BLD_FLAC_STREAM_H
#include "../../../blood/flac_mp4.h"

/* Convert only the container. Front-indexed files go directly to the
 * regular private FLAC writer, so seek, early playback and cache hits all
 * use the same bytes. With a trailing moov we stage the input once. */
typedef struct {
    FILE *file;
    const BldProgress *progress;
    BldFlacMap map;
    uint8_t *prefix;
    uint32_t len, cap, scan, moov, moovSize, first, end, pos, span, written;
    enum { F_PROBE, F_RAW, F_FAST, F_TAIL } mode;
} FlacWriter;

static int flac_emit(FlacWriter *w,const uint8_t *p,size_t n) {
    if (!n) return BLD_OK;
    if (fwrite(p,1,n,w->file)!=n) return BLD_IO;
    w->written+=(uint32_t)n;
    if (w->progress && w->progress->append(w->progress->user,w->file,w->written)<0) return BLD_IO;
    return BLD_OK;
}

static int flac_payload(FlacWriter *w,const uint8_t *p,size_t n) {
    uint32_t stop=w->pos+(uint32_t)n;
    if (w->mode==F_RAW) return flac_emit(w,p,n);
    if (w->mode==F_TAIL) return fwrite(p,1,n,w->file)==n ? BLD_OK : BLD_IO;
    while (w->span<w->map.count) {
        BldSpan s=w->map.spans[w->span];
        if (s.offset>=stop) break;
        uint32_t begin=w->pos>s.offset ? w->pos : s.offset;
        uint32_t end=s.offset+s.size;
        const uint8_t *part=p+(begin-w->pos);
        size_t bytes=(end<stop ? end : stop)-begin;
        /* Reject a non-FLAC payload before presenting it to the decoder.
         * The sync word can straddle two HTTP callbacks. */
        if (begin==s.offset && part[0]!=255) return BLD_FORMAT;
        if (begin<=s.offset+1 && s.offset+1<stop && (part[s.offset+1-begin]&0xfe)!=0xf8) return BLD_FORMAT;
        int rc=flac_emit(w,part,bytes);
        if (rc) return rc;
        if (end>stop) break;
        w->span++;
    }
    w->pos=stop;
    return BLD_OK;
}

static int flac_begin(FlacWriter *w,const uint8_t *moov) {
    if (!bld_flac_layout(&w->map,moov,w->moovSize,w->first,w->end,NULL)) return BLD_FORMAT;
    w->mode=F_FAST;
    return flac_emit(w,w->map.head,BLD_FLAC_HEAD);
}
static int flac_probe(FlacWriter *w) {
    if (w->len<8) return BLD_OK;
    if (!memcmp(w->prefix,"fLaC",4)) {
        if ((bld_be32(w->prefix+4)&0x7fffffffu)!=34) return BLD_FORMAT;
        w->mode=F_RAW;
        return BLD_OK;
    }
    if (memcmp(w->prefix+4,"ftyp",4)) return BLD_FORMAT;
    while (w->scan<=w->len-8) {
        const uint8_t *box=w->prefix+w->scan;
        uint64_t size=bld_be32(box);
        uint32_t header=8;
        if (size==1) {
            if (w->len-w->scan<16) break;
            size=bld_be64(box+8);
            header=16;
        }
        int data=!memcmp(box+4,"mdat",4);
        if (size>MAX_MEDIA-w->scan || (size<header && !(data && !size))) return BLD_FORMAT;
        if (data) {
            w->first=w->scan+header;
            w->end=size ? w->scan+(uint32_t)size : MAX_MEDIA;
            if (w->moov) return flac_begin(w,w->prefix+w->moov);
            if (!size) return BLD_FORMAT;
            w->mode=F_TAIL;
            return BLD_OK;
        }
        if (size>BLD_MOOV_LIMIT-w->scan) return BLD_FORMAT;
        if (size>w->len-w->scan) break;
        if (!memcmp(box+4,"moov",4)) {
            if (w->moov) return BLD_FORMAT;
            w->moov=w->scan+header;
            w->moovSize=(uint32_t)size-header;
        }
        w->scan+=(uint32_t)size;
    }
    return BLD_OK;
}
static int flac_receive(void *state,const void *bytes,size_t n) {
    FlacWriter *w=state;
    const uint8_t *p=bytes;
    while (w->mode==F_PROBE && n) {
        if (w->len==w->cap) {
            if (w->cap>=BLD_MOOV_LIMIT) return BLD_FORMAT;
            uint32_t cap=w->cap ? 2*w->cap : 16384;
            uint8_t *mem=realloc(w->prefix,cap);
            if (!mem) return BLD_MEMORY;
            w->prefix=mem;
            w->cap=cap;
        }
        size_t take=w->cap-w->len;
        if (take>n) take=n;
        memcpy(w->prefix+w->len,p,take);
        w->len+=(uint32_t)take;
        p+=take;
        n-=take;
        int rc=flac_probe(w);
        if (rc) return rc;
        if (w->mode!=F_PROBE) {
            rc=flac_payload(w,w->prefix,w->len);
            free(w->prefix);w->prefix=NULL;
            if (rc) return rc;
        }
    }
    return n ? flac_payload(w,p,n) : BLD_OK;
}
static int flac_tail_index(FlacWriter *w,FILE *src) {
    if (fseek(src,0,SEEK_END)) return BLD_IO;
    long len=ftell(src);
    if (len<0 || len>MAX_MEDIA) return BLD_IO;
    uint32_t pos=w->end;
    for (unsigned boxes=0;boxes<128 && pos+8<=(uint32_t)len;boxes++) {
        uint8_t tag[16];
        if (fseek(src,(long)pos,SEEK_SET) || fread(tag,1,8,src)!=8) return BLD_IO;
        uint64_t size=bld_be32(tag);
        unsigned skip=8;
        if (size==1) {
            if (fread(tag+8,1,8,src)!=8) return BLD_FORMAT;
            size=bld_be64(tag+8);
            skip=16;
        } else if (!size) size=(uint32_t)len-pos;
        if (size<skip || size>(uint32_t)len-pos) return BLD_FORMAT;
        if (!memcmp(tag+4,"moov",4)) {
            if (size<=skip || size>BLD_MOOV_LIMIT) return BLD_FORMAT;
            w->moovSize=(uint32_t)size-skip;
            uint8_t *meta=malloc(w->moovSize);
            if (!meta) return BLD_MEMORY;
            int rc=fread(meta,1,w->moovSize,src)==w->moovSize ? flac_begin(w,meta) : BLD_IO;
            free(meta);
            return rc;
        }
        pos+=(uint32_t)size;
    }
    return BLD_FORMAT;
}
/* The HTTP writer has closed. Keep both paths private, never replace
 * the completed cache entry until the entire new file has been verified. */
static int flac_tail(BldService *s,FlacWriter *w,const char *path) {
    BldText temp={0};
    int rc=format(&temp,"%s.flac.part",path);
    if (rc) return rc;
    FILE *src=private_open(path);
    FILE *dest=src ? private_create(temp.data) : NULL;
    if (!dest) rc=BLD_IO;
    else {
        w->file=dest;
        rc=flac_tail_index(w,src);
        if (!rc && fseek(src,(long)w->first,SEEK_SET)) rc=BLD_IO;
        w->pos=w->first;
        while (!rc && w->pos<w->end) {
            if (interrupted(s)) {rc=BLD_CANCELLED;break;}
            uint8_t buf[32768];
            size_t n=w->end-w->pos;
            if (n>sizeof buf) n=sizeof buf;
            if (fread(buf,1,n,src)!=n) {rc=BLD_IO;break;}
            rc=flac_payload(w,buf,n);
        }
        if (fclose(dest) && !rc) rc=BLD_IO;
    }
    if (src) fclose(src);
    if (!rc) rc=commit_file(temp.data,path);
    if (rc && dest) remove_file(temp.data);
    bld_free(&temp);
    return rc;
}
static int flac_done(const FlacWriter *w) {
    return w->written>BLD_FLAC_HEAD &&
           (w->mode==F_RAW || (w->mode==F_FAST && w->span==w->map.count &&
            (w->end==MAX_MEDIA || w->pos>=w->end)));
}
#endif
