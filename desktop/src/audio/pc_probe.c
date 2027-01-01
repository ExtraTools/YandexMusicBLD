#include "pc_audio.h"
#include "pc_local.h"

/* Bounded metadata reader. No audio decoding and no output device is opened.
 * Skip unwanted binary fields by offset, especially during catalog scans. */
typedef unsigned char Byte;
typedef struct {
    FILE *f;
    int64_t end;
    char *text[2];
    int cap[2];
    Byte *cover;
    int room, copied;
} Probe;
enum { TEXT_LIMIT = 16384, ART_LIMIT = 16*1024*1024, TAG_LIMIT = 24*1024*1024 };
static uint32_t be(const Byte *b) {
    return (uint32_t)b[0]<<24 | (uint32_t)b[1]<<16 | (uint32_t)b[2]<<8 | b[3];
}
static uint32_t le(const Byte *b) {
    return (uint32_t)b[3]<<24 | (uint32_t)b[2]<<16 | (uint32_t)b[1]<<8 | b[0];
}
static uint32_t syncsafe(const Byte *b) {
    if (be(b) & 0x80808080u) return UINT32_MAX;
    return (uint32_t)b[0]<<21 | (uint32_t)b[1]<<14 | (uint32_t)b[2]<<7 | b[3];
}
static int read_at(Probe *p, int64_t pos, void *dst, size_t n) {
    return pos >= 0 && pos <= p->end && (uint64_t)(p->end-pos) >= n &&
           !pc_seek(p->f, pos, SEEK_SET) && fread(dst,1,n,p->f) == n;
}
static int match(const Byte *s, size_t size, const char *key) {
    if (size != strlen(key)) return 0;
    for (size_t i = 0; i < size; ++i) {
        int c = s[i];
        if ((c >= 'a' && c <= 'z' ? c-32 : c) != key[i]) return 0;
    }
    return 1;
}
static int field(const Byte *s, size_t n) {
    return match(s,n,"TITLE") ? 0 : match(s,n,"ARTIST") ? 1 : -1;
}
static int want(Probe *p, int id) { return id >= 0 && p->cap[id] && !*p->text[id]; }
static int unit(const Byte *b, int big) { return big ? b[0]*256+b[1] : b[1]*256+b[0]; }
/* ID3 text encoding numbers. Reject malformed UTF-8 rather than forwarding
 * broken strings to Blood. Never truncate within a Unicode code point. */
static void text_field(Probe *p, int id, const Byte *s, size_t n, int enc) {
    if (!want(p,id) || enc > 3) return;
    char *out = p->text[id];
    int left = p->cap[id];
    if (n > TEXT_LIMIT) n = TEXT_LIMIT;
    int big = enc == 2;
    if (enc == 1 && n >= 2 && (unit(s,0) == 0xfeff || unit(s,1) == 0xfeff)) {
        big = unit(s,1) == 0xfeff;
        s += 2; n -= 2;
    }
    while (n && left > 1) {
        int c;
        if (enc == 1 || enc == 2) {
            if (n < 2) break;
            c = unit(s,big);
            s += 2; n -= 2;
            if (c >= 0xd800 && c < 0xdc00 && n >= 2) {
                int lo = unit(s,big);
                if (lo < 0xdc00 || lo > 0xdfff) break;
                c = 0x10000 + (c-0xd800)*1024 + (lo-0xdc00);
                s += 2; n -= 2;
            }
        } else {
            c = *s++; n--;
            if (enc == 3 && c >= 128) {
                if (c < 194 || c > 244) break;
                size_t extra = c < 224 ? 1 : c < 240 ? 2 : 3;
                if (n < extra) break;
                c &= 63 >> extra;
                for (size_t j=0; j<extra; ++j) {
                    if ((*s & 192) != 128) goto done;
                    c = c*64 + (*s++ & 63);
                }
                n -= extra;
                if ((extra == 2 && c < 2048) || (extra == 3 && c < 65536)) break;
            }
        }
        if (!c || (c >= 0xd800 && c <= 0xdfff) || c > 0x10ffff) break;
        if (c == 0xfeff) continue;
        if (c < 32 || c == 127) c = ' ';
        if (c == ' ' && out == p->text[id]) continue;
        int len = c < 128 ? 1 : c < 2048 ? 2 : c < 65536 ? 3 : 4;
        if (len >= left) break;
        for (int i = len-1; i; --i) { out[i] = (char)(128 | (c & 63)); c >>= 6; }
        out[0] = (char)((len == 1 ? 0 : len == 2 ? 192 : len == 3 ? 224 : 240) | c);
        out += len;
        left -= len;
    }
done:
    while (out > p->text[id] && out[-1] == ' ') --out;
    *out = 0;
}
static void image(Probe *p, const Byte *b, size_t n) {
    if (p->copied || n < 8 || n > (size_t)p->room) return;
    if (memcmp(b,"\x89PNG\r\n\x1a\n",8) && memcmp(b,"\xff\xd8\xff",3)) return;
    memcpy(p->cover,b,n);
    p->copied = (int)n;
}
static void picture(Probe *p, const Byte *b, size_t n) {
    if (n < 32 || !p->room || p->copied) return;
    size_t i = 8 + (uint64_t)be(b+4);
    if (i > n-24) return;
    i += 4 + (uint64_t)be(b+i);
    if (i > n-20) return;
    i += 16;
    size_t size = be(b+i);
    if (size <= n-i-4) image(p,b+i+4,size);
}
static void base64_picture(Probe *p, const Byte *s, size_t n) {
    if (!p->room || p->copied || !n || n > TAG_LIMIT) return;
    Byte *b = malloc(n);
    if (!b) return;
    uint32_t bits = 0;
    size_t out = 0;
    int avail = 0;
    for (size_t i = 0; i < n; ++i) {
        int ch=s[i], x;
        if (ch >= 'A' && ch <= 'Z') x=ch-'A';
        else if (ch >= 'a' && ch <= 'z') x=26+ch-'a';
        else if (ch >= '0' && ch <= '9') x=52+ch-'0';
        else if (ch == '+') x=62;
        else if (ch == '/') x=63;
        else break;
        bits = bits*64 + x;
        avail += 6;
        if (avail >= 8) { avail -= 8; b[out++] = (Byte)(bits >> avail); }
    }
    picture(p,b,out);
    free(b);
}
static void comments(Probe *p, const Byte *s, size_t n) {
    if (n < 8 || le(s) > n-8) return;
    size_t i = 4+le(s);
    uint32_t count = le(s+i);
    i += 4;
    for (unsigned j=0; j<count && j<4096 && n-i>=4; ++j) {
        size_t len=le(s+i); i+=4;
        if (len > n-i) break;
        const Byte *key=s+i, *sep=memchr(key,'=',len);
        if (sep) {
            size_t k=(size_t)(sep-key);
            if (match(key,k,"METADATA_BLOCK_PICTURE")) base64_picture(p,sep+1,len-k-1);
            else text_field(p,field(key,k),sep+1,len-k-1,3);
        }
        i += len;
    }
}
static int64_t flac(Probe *p, int64_t pos) {
    Byte b[34];
    int64_t ms=-1;
    for (int j=0; j<1024 && read_at(p,pos,b,4); ++j) {
        int last=b[0]&128, type=b[0]&127;
        size_t len=be(b)&0xffffff;
        pos+=4;
        if ((int64_t)len > p->end-pos) return -1;
        if (!j) {
            if (type || len != 34 || !read_at(p,pos,b,34)) return -1;
            unsigned rate=be(b+10)>>12;
            uint64_t frames=((uint64_t)(b[13]&15)<<32)|be(b+14);
            if (!rate) return -1;
            ms=(int64_t)(1000*frames/rate);
            if (!p->room && !p->cap[0] && !p->cap[1]) break;
        } else if ((type==4 && (p->room || want(p,0) || want(p,1))) ||
                   (type==6 && p->room && !p->copied)) {
            size_t size=len;
            if (!p->room && size>65536) size=65536;
            Byte *data=malloc(size);
            if (data && read_at(p,pos,data,size)) {
                if (type==4) comments(p,data,size);
                else picture(p,data,size);
            }
            free(data);
        }
        if (last) break;
        pos+=len;
    }
    return ms;
}
static int64_t vorbis(Probe *p) {
    Byte b[282];
    if (!read_at(p,0,b,58) || b[26]!=1 || memcmp(b+28,"\1vorbis",7)) return -1;
    unsigned rate=le(b+40), serial=le(b+14);
    if (!rate) return -1;
    if (p->room || p->cap[0] || p->cap[1]) {
        size_t size=0, cap=p->room ? TAG_LIMIT : 65536;
        int64_t pos=28+b[27];
        Byte *packet=NULL;
        for (int k=0; k<512 && read_at(p,pos,b,27); ++k) {
            if (memcmp(b,"OggS",4) || le(b+14)!=serial || !read_at(p,pos+27,b+27,b[26])) break;
            pos+=27+b[26];
            size_t bytes=0;
            int done=0;
            for (int j=0; j<b[26]; ++j) {
                bytes+=b[27+j];
                if (b[27+j]<255) { done=1; break; }
            }
            if (!bytes) break;
            if (bytes>cap-size) bytes=cap-size;
            Byte *next=realloc(packet,size+bytes);
            if (!next) break;
            packet=next;
            if (!read_at(p,pos,packet+size,bytes)) break;
            size+=bytes;
            pos+=bytes;
            if (done || size==cap) break;
        }
        if (size>=7 && !memcmp(packet,"\3vorbis",7)) comments(p,packet+7,size-7);
        free(packet);
    }
    size_t n=p->end>65536 ? 65536 : (size_t)p->end;
    Byte *tail=malloc(n);
    int64_t ms=0;
    if (tail && read_at(p,p->end-n,tail,n)) {
        for (size_t i=n-27; ; --i) {
            const Byte *h=tail+i;
            if (!memcmp(h,"OggS",4) && le(h+14)==serial && !h[4]) {
                uint64_t frames=le(h+6) | ((uint64_t)le(h+10)<<32);
                if (frames && frames<=INT64_MAX/1000) { ms=(int64_t)(frames*1000/rate); break; }
            }
            if (!i) break;
        }
    }
    free(tail);
    return ms;
}
static void apic(Probe *p, const Byte *b, size_t n, int old) {
    if (n<6 || !p->room || p->copied) return;
    size_t i=4;
    if (!old) {
        const Byte *z=memchr(b+1,0,n-1);
        if (!z) return;
        i=(size_t)(z-b)+1;
    }
    ++i; /* picture type */
    if (b[0]==1 || b[0]==2) {
        while (i+1<n && (b[i] || b[i+1])) i+=2;
        i+=2;
    } else {
        while (i<n && b[i]) ++i;
        ++i;
    }
    if (i<n) image(p,b+i,n-i);
}
static int64_t id3(Probe *p) {
    Byte b[10];
    if (!read_at(p,0,b,10) || memcmp(b,"ID3",3)) return 0;
    int v=b[3], flags=b[5], old=v==2;
    int64_t end=10LL+syncsafe(b+6), pos=10;
    if (end>p->end || v<2 || v>4) return -1;
    if (!p->cap[0] && !p->cap[1] && !p->room) return end;
    if (flags&64) {
        if (old || !read_at(p,10,b,4)) return end;
        pos+=v==4 ? (int64_t)syncsafe(b) : (int64_t)be(b)+4;
    }
    const int header=old ? 6 : 10;
    for (int j=0; j<1024 && pos<=end-header && read_at(p,pos,b,header); ++j) {
        if (!b[0]) break;
        pos+=header;
        size_t n=old ? be(b+2)&0xffffff : v==4 ? syncsafe(b+4) : be(b+4);
        if (n>(uint64_t)(end-pos)) break;
        int id=!memcmp(b,old?"TT2":"TIT2",old?3:4) ? 0 :
               !memcmp(b,old?"TP1":"TPE1",old?3:4) ? 1 : -1;
        int art=p->room && !p->copied && !memcmp(b,old?"PIC":"APIC",old?3:4);
        if ((want(p,id) || art) && n && (old || !(b[9] & (v==4 ? 0x4c : 0xe0)))) {
            size_t len=n;
            if (id>=0 && len>TEXT_LIMIT) len=TEXT_LIMIT;
            if (len<=TAG_LIMIT) {
                Byte *s=malloc(len);
                if (s && read_at(p,pos,s,len)) {
                    if ((flags&128) || (v==4 && (b[9]&2))) {
                        size_t w=0;
                        for (size_t i=0; i<len; ++i) {
                            s[w++]=s[i];
                            if (s[i]==255 && i+1<len && !s[i+1]) ++i;
                        }
                        len=w;
                    }
                    size_t start=(v==4 && (b[9]&1)) ? 4 : 0;
                    if (len>start) {
                        if (art) apic(p,s+start,len-start,old);
                        else text_field(p,id,s+start+1,len-start-1,s[start]);
                    }
                }
                free(s);
            }
        }
        pos+=(int64_t)n;
        if (!want(p,0) && !want(p,1) && (!p->room || p->copied)) break;
    }
    return end + (v==4 && (flags&16) ? 10 : 0);
}
static int64_t mp3_end(Probe *p) {
    Byte b[256];
    int64_t end=p->end;
    if (read_at(p,end-128,b,3) && !memcmp(b,"TAG",3)) end-=128;
    if (!read_at(p,end-32,b,32) || memcmp(b,"APETAGEX",8)) return end;
    uint32_t size=le(b+12), count=le(b+16);
    if (size<32 || size>end || count>4096) return end;
    int64_t pos=end-size;
    for (uint32_t j=0; j<count && pos<=end-42 && (want(p,0) || want(p,1) || (p->room && !p->copied)); ++j) {
        size_t r=end-32-pos>256 ? 256 : (size_t)(end-32-pos);
        if (!read_at(p,pos,b,r)) break;
        const Byte *key=b+8, *sep=memchr(key,0,r-8);
        if (!sep) break;
        size_t len=(size_t)(sep-key), n=le(b);
        pos+=9+(int64_t)len;
        if (n>(uint64_t)(end-32-pos)) break;
        int id=field(key,len);
        int art=p->room && !p->copied && match(key,len,"COVER ART (FRONT)");
        if ((want(p,id) || art) && n && n<=TAG_LIMIT) {
            size_t read=art || n<TEXT_LIMIT ? n : TEXT_LIMIT;
            Byte *data=malloc(read);
            if (data && read_at(p,pos,data,read)) {
                if (art) {
                    const Byte *z=memchr(data,0,read);
                    if (z) image(p,z+1,read-1-(size_t)(z-data));
                } else text_field(p,id,data,read,3);
            }
            free(data);
        }
        pos+=(int64_t)n;
    }
    return end-size;
}
static int64_t mp3(Probe *p, int64_t start) {
    const unsigned rates[3]={44100,48000,32000};
    const int br[2][15]={{0,8,16,24,32,40,48,56,64,80,96,112,128,144,160},
                         {0,32,40,48,56,64,80,96,112,128,160,192,224,256,320}};
    int64_t end=mp3_end(p);
    if (end-start<4) return -1;
    Byte b[8192];
    size_t n=end-start>8192 ? 8192 : (size_t)(end-start);
    if (!read_at(p,start,b,n)) return -1;
    for (size_t i=0; i+4<=n; ++i) {
        const Byte *s=b+i;
        if (s[0]!=255 || (s[1]&0xe6)!=0xe2) continue;
        int ver=(s[1]>>3)&3, r=(s[2]>>2)&3, k=s[2]>>4;
        if (ver==1 || r==3 || !k || k==15) continue;
        int v1=ver==3, bitrate=br[v1][k];
        unsigned rate=rates[r] >> (v1 ? 0 : ver==2 ? 1 : 2);
        unsigned samples=v1 ? 1152 : 576;
        int mono=(s[3]>>6)==3;
        size_t x=4 + (v1 ? (mono?17:32) : (mono?9:17));
        if (n-i>=x+12 && (!memcmp(s+x,"Xing",4) || !memcmp(s+x,"Info",4)) && (s[x+7]&1))
        {
            int64_t total=(int64_t)be(s+x+8)*samples;
            unsigned flags=s[x+7];
            size_t tag=x+12+((flags&2)?4:0)+((flags&4)?100:0)+((flags&8)?4:0);
            if (n-i>=tag+24 && (!memcmp(s+tag,"LAME",4) || !memcmp(s+tag,"Lav",3))) {
                const Byte *t=s+tag+21;
                int padding=t[0]*16+(t[1]>>4)+(t[1]&15)*256+t[2];
                if (padding<total) total-=padding;
            }
            return total*1000/rate;
        }
        if (n-i>=54 && !memcmp(s+36,"VBRI",4)) return (int64_t)be(s+50)*samples*1000/rate;
        /* CBR estimate without traversing the audio stream. Check the next sync. */
        size_t next=(v1?144000:72000)*bitrate/rate + ((s[2]>>1)&1);
        if (n-i<next || (n-i>=next+3 && (s[next]!=255 || (s[next+1]&0xfe)!=(s[1]&0xfe) ||
                          (s[next+2]&12)!=(s[2]&12)))) continue;
        int64_t bytes=end-start-(int64_t)i;
        if (bytes>INT64_MAX/8) return 0;
        return bytes*8/bitrate;
    }
    return -1;
}
static int64_t wave(Probe *p) {
    Byte b[16];
    if (!read_at(p,8,b,4) || memcmp(b,"WAVE",4)) return -1;
    unsigned rate=0;
    int64_t pos=12;
    for (int j=0; j<1024 && read_at(p,pos,b,8); ++j) {
        uint32_t n=le(b+4);
        pos+=8;
        if (!memcmp(b,"fmt ",4) && n>=16 && read_at(p,pos,b,16)) rate=le(b+8);
        else if (!memcmp(b,"data",4) && n && rate) return (int64_t)n*1000/rate;
        else if (!memcmp(b,"LIST",4) && n>=4 && (want(p,0)||want(p,1)) &&
                 read_at(p,pos,b,4) && !memcmp(b,"INFO",4)) {
            int64_t at=pos+4, end=pos+n;
            for (int k=0; k<256 && at<=end-8 && read_at(p,at,b,8); ++k) {
                at+=8;
                uint32_t len=le(b+4);
                if (len>end-at) break;
                int id=!memcmp(b,"INAM",4)?0:!memcmp(b,"IART",4)?1:-1;
                if (want(p,id) && len && len<=TEXT_LIMIT) {
                    Byte *s=malloc(len);
                    if (s && read_at(p,at,s,len)) text_field(p,id,s,len,3);
                    free(s);
                }
                at+=(int64_t)len+(len&1);
            }
        }
        pos+=(int64_t)n+(n&1);
    }
    return -1;
}
int64_t pc_audio_probe(const char *utf8, char *title, int title_cap, char *artist, int artist_cap,
                       unsigned char *cover, int cover_cap, int *cover_size) {
    Probe p={0};
    if (title && title_cap>0) { *title=0; p.text[0]=title; p.cap[0]=title_cap; }
    if (artist && artist_cap>0) { *artist=0; p.text[1]=artist; p.cap[1]=artist_cap; }
    if (cover_size) *cover_size=0;
    if (cover && cover_cap>0) { p.cover=cover; p.room=cover_cap>ART_LIMIT ? ART_LIMIT : cover_cap; }
    p.f=pc_local_file(utf8);
    if (!p.f) return -1;
    Byte b[4];
    int64_t ms=-1;
    if (!pc_seek(p.f,0,SEEK_END) && (p.end=pc_tell(p.f))>=4) {
        int64_t start=id3(&p);
        if (read_at(&p,start,b,4)) {
            if (!memcmp(b,"fLaC",4)) ms=flac(&p,start+4);
            else if (!memcmp(b,"OggS",4)) ms=vorbis(&p);
            else if (!memcmp(b,"RIFF",4) || !memcmp(b,"RF64",4)) ms=wave(&p);
            else ms=mp3(&p,start);
        }
    }
    fclose(p.f);
    if (cover_size) *cover_size=p.copied;
    return ms;
}
