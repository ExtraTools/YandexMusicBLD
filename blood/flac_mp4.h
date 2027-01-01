#ifndef BLD_FLAC_MP4_H
#define BLD_FLAC_MP4_H

/* Lossless file-info variants on both platforms use the same ISO BMFF
 * sample tables. Build a small, read-only view of the FLAC frame ranges.
 * No decoder, decryption, media payload allocation or filesystem access. */
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#define BLD_MOOV_LIMIT (4u * 1024u * 1024u)
#define BLD_CHUNK_LIMIT 65536u
#define BLD_FLAC_HEAD 42u
typedef struct { const uint8_t *p; size_t len; } BldBox;
/* Optional borrowed tables. Valid only while the caller owns moov. */
typedef struct { BldBox table; uint32_t timescale; } BldAudioIndex;
typedef struct { uint32_t offset, size; } BldSpan;
typedef struct {
    uint8_t head[BLD_FLAC_HEAD]; /* marker + final STREAMINFO */
    BldSpan *spans;
    uint32_t count;
} BldFlacMap;

static uint32_t bld_be32(const uint8_t *p) {
    return ((uint32_t)p[0]<<24) | ((uint32_t)p[1]<<16) | ((uint32_t)p[2]<<8) | p[3];
}
static uint64_t bld_be64(const uint8_t *p) {
    return ((uint64_t)bld_be32(p)<<32) | bld_be32(p+4);
}
/* Consume a single complete box, including extended 64-bit sizes. */
static int bld_next_box(BldBox *list, BldBox *box) {
    if (list->len<8) return 0;
    uint64_t size=bld_be32(list->p);
    size_t header=8;
    if (size==1) {
        if (list->len<16) return 0;
        size=bld_be64(list->p+8);
        header=16;
    } else if (!size) size=list->len;
    if (size<header || size>list->len) return 0;
    box->p=list->p+header;
    box->len=(size_t)size-header;
    list->p+=(size_t)size;
    list->len-=(size_t)size;
    return 1;
}
static BldBox bld_child(BldBox list, const char tag[4]) {
    BldBox box;
    while (list.len>=8) {
        const uint8_t *type=list.p+4;
        if (!bld_next_box(&list,&box)) break;
        if (!memcmp(type,tag,4)) return box;
    }
    return (BldBox){0};
}
static BldBox bld_skip_box(BldBox box, size_t n) {
    if (box.len<n) return (BldBox){0};
    return (BldBox){box.p+n,box.len-n};
}

/* Only a clear, single-description audio track is supported. Exclude
 * auxiliary tracks, mixed descriptions and movie fragments. */
static BldBox bld_flac_table(BldBox moov, uint8_t *head, BldAudioIndex *index) {
    BldBox track;
    while (moov.len>=8) {
        const uint8_t *kind=moov.p+4;
        if (!bld_next_box(&moov,&track)) break;
        if (memcmp(kind,"trak",4)) continue;
        BldBox mdia=bld_child(track,"mdia"), handler=bld_child(mdia,"hdlr");
        if (handler.len<12 || memcmp(handler.p+8,"soun",4)) continue;
        BldBox stbl=bld_child(bld_child(mdia,"minf"),"stbl");
        BldBox stsd=bld_child(stbl,"stsd");
        if (stsd.len<8 || bld_be32(stsd.p+4)!=1) continue;
        BldBox desc=bld_child(bld_skip_box(stsd,8),"fLaC");
        BldBox fields=bld_skip_box(desc,28);
        if (bld_child(fields,"sinf").p) continue;
        BldBox dfla=bld_child(fields,"dfLa");
        /* dfLa FullBox + metadata header + exactly 34 STREAMINFO bytes. */
        if (dfla.len<42 || bld_be32(dfla.p) || (bld_be32(dfla.p+4)&0x7fffffffu)!=34) continue;
        const uint8_t *info=dfla.p+8;
        uint32_t rate=bld_be32(info+10)>>12;
        uint32_t depth=((bld_be32(info+10)>>4)&31)+1;
        if (!rate || depth<4 || (bld_be32(info)>>16)<16 ||
            (bld_be32(info)>>16)>(bld_be32(info)&65535u)) continue;
        memcpy(head,"fLaC",4);
        memcpy(head+4,dfla.p+4,38);
        head[4]=0x80;
        if (index) {
            BldBox mdhd=bld_child(mdia,"mdhd");
            index->table=stbl;
            index->timescale=0;
            if (mdhd.len>=16 && mdhd.p[0]==0) index->timescale=bld_be32(mdhd.p+12);
            if (mdhd.len>=24 && mdhd.p[0]==1) index->timescale=bld_be32(mdhd.p+20);
        }
        return stbl;
    }
    return (BldBox){0};
}

static int bld_table_count(BldBox box, uint32_t stride, uint32_t *count) {
    if (box.len<8 || bld_be32(box.p)) return 0;
    *count=bld_be32(box.p+4);
    return *count && *count<=BLD_CHUNK_LIMIT && *count<=(box.len-8)/stride;
}

/* Input is the moov payload. File offsets in sample tables are absolute.
 * Every byte exposed to either player must lie in the declared mdat.
 * On success the caller owns map->spans. */
static int bld_flac_layout(BldFlacMap *map, const uint8_t *moov, size_t length,
                           uint32_t first, uint32_t end, BldAudioIndex *index) {
    if (!moov || length>BLD_MOOV_LIMIT || !first || first>=end) return 0;
    BldBox stbl=bld_flac_table((BldBox){moov,length},map->head,index);
    BldBox sz=bld_child(stbl,"stsz"), sc=bld_child(stbl,"stsc"), off=bld_child(stbl,"stco");
    uint32_t stride=4, chunks, runs;
    if (!off.p) { off=bld_child(stbl,"co64"); stride=8; }
    if (!bld_table_count(off,stride,&chunks) || !bld_table_count(sc,12,&runs) ||
        runs>chunks || sz.len<12 || bld_be32(sz.p)) return 0;
    uint32_t fixed=bld_be32(sz.p+4), samples=bld_be32(sz.p+8);
    if (!samples || samples>4000000 || (!fixed && samples>(sz.len-12)/4)) return 0;
    BldSpan *spans=calloc(chunks,sizeof *spans);
    if (!spans) return 0;
    uint32_t used=0, sample=0, next=first;
    for (uint32_t r=0;r<runs;r++) {
        const uint8_t *run=sc.p+8+r*12;
        uint32_t begin=bld_be32(run), per=bld_be32(run+4);
        uint32_t until=r+1<runs ? bld_be32(run+12) : chunks+1;
        if ((!r && begin!=1) || begin>=until || until>chunks+1 || !per || bld_be32(run+8)!=1) goto bad;
        for (uint32_t c=begin;c<until;c++) {
            const uint8_t *entry=off.p+8+(c-1)*stride;
            uint64_t pos=stride==8 ? bld_be64(entry) : bld_be32(entry);
            if (per>samples-sample || pos<next || pos>=end) goto bad;
            uint64_t bytes=(uint64_t)fixed*per;
            if (!fixed) for (uint32_t i=0;i<per;i++) {
                uint32_t n=bld_be32(sz.p+12+(sample+i)*4);
                if (!n) goto bad;
                bytes+=n;
            }
            if (bytes<2 || bytes>end-pos) goto bad;
            if (used && pos==next) spans[used-1].size+=(uint32_t)bytes;
            else spans[used++]=(BldSpan){(uint32_t)pos,(uint32_t)bytes};
            sample+=per;
            next=(uint32_t)(pos+bytes);
        }
    }
    if (sample!=samples || !used) goto bad;
    map->spans=spans;
    map->count=used;
    return 1;
bad:
    free(spans);
    return 0;
}
#endif
