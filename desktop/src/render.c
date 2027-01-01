/* Software composition on an OS-owned BGRX surface. Only our packaged
 * Manrope faces go through stb_truetype. Cover art is decoded separately. */
#include "common.h"
#include "src/webp/decode.h"
#define STB_TRUETYPE_IMPLEMENTATION
#define STBTT_STATIC
#include "stb_truetype.h"
#define STBI_ONLY_PNG
#define STBI_ONLY_JPEG
#define STBI_ONLY_BMP
#define STBI_NO_HDR
#define STBI_NO_LINEAR
#define STBI_NO_STDIO
#define STBI_MAX_DIMENSIONS 8192
#define STB_IMAGE_IMPLEMENTATION
#define STB_IMAGE_STATIC
#include "stb_image.h"
static int bound_x0,bound_y0,bound_x1,bound_y1;
int render_crop(int *x0,int *y0,int *x1,int *y1){
    *x0=hi(*x0,bound_x0); *x1=lo(*x1,bound_x1);
    *y0=hi(*y0,bound_y0); *y1=lo(*y1,bound_y1);
    return *x1>*x0&&*y1>*y0;
}
/* Animated controls register their stable footprints. Between input events
 * only these strips are composited. There is no second framebuffer, no
 * read-back and no hashing. Damage is recalculated on a full draw. */
enum { STRIP = 16, STRIPS = 16384/STRIP };
typedef struct {int left,right;} Strip;
static Strip strips[STRIPS];
static int partial,has_motion;
static inline int touch_span(int y,int *l,int *r){
    if(partial){
        const Strip *a=&strips[y/STRIP];
        *l=hi(*l,a->left);*r=lo(*r,a->right);
    }
    return *l<*r;
}
static inline int touch_area(int l,int t,int w,int h){
    if(!partial)return 1;
    int a=hi(t,bound_y0),b=lo(t+h,bound_y1);
    if(a>=b)return 0;
    for(int k=a/STRIP;k<=(b-1)/STRIP;k++)
        if(l<strips[k].right&&l+w>strips[k].left)return 1;
    return 0;
}
void render_start(int animate){
    partial=animate&&has_motion&&px_h<=STRIP*STRIPS;
    if(!partial){
        has_motion=0;
        for(int k=0;k*STRIP<px_h&&k<STRIPS;++k)strips[k]=(Strip){px_w,0};
    }
}
void pc_motion(int32_t x,int32_t y,int32_t w,int32_t h){
    if(partial||px_h>STRIP*STRIPS)return;
    int a=px(x)-1,b=px(y)-1,c=px(x+w)+1,d=px(y+h)+1;
    if(!render_crop(&a,&b,&c,&d))return;
    has_motion=1;
    for(int k=b/STRIP;k<=(d-1)/STRIP;++k){
        strips[k].left=lo(strips[k].left,a);
        strips[k].right=hi(strips[k].right,c);
    }
}
void render_present(void){
    if(!partial){os_present(pixels,px_w,px_h,0,0,px_w,px_h);return;}
    for(int k=0;k*STRIP<px_h;){
        int y=k*STRIP,l=strips[k].left,r=strips[k].right;
        do{++k;}while(k*STRIP<px_h&&l==strips[k].left&&r==strips[k].right);
        if(l<r)os_present(pixels,px_w,px_h,l,y,r-l,lo(px_h,k*STRIP)-y);
    }
}
void render_clip(int x,int y,int w,int h){
    bound_x0=between(x,0,px_w);bound_y0=between(y,0,px_h);
    bound_x1=between(x+w,0,px_w);bound_y1=between(y+h,0,px_h);
}
void pc_clip(int32_t x,int32_t y,int32_t w,int32_t h){
    render_clip(px(x),px(y),px(x+w)-px(x),px(y+h)-px(y));
}
static inline uint32_t mix(uint32_t a,uint32_t b,int k){
    uint32_t inv=(uint32_t)(256-k);
    return (((a&0xff00ff)*inv+(b&0xff00ff)*k)>>8&0xff00ff)
        |(((a&0xff00)*inv+(b&0xff00)*k)>>8&0xff00);
}
uint32_t mix_color(uint32_t a,uint32_t b,int k){return mix(a,b,between(k,0,256));}
static inline void span(uint32_t *p,int n,uint32_t color,int alpha){
    if(alpha>=255){for(int i=0;i<n;++i)p[i]=color;}
    else for(int i=0;i<n;++i)p[i]=mix(p[i],color,alpha);
}
static float inset(int w,int h,int radius,int dy){
    (void)w;
    int a=lo(dy,h-1-dy);
    if(a>=radius||radius<=0)return 0;
    float q=radius-(float)a-.5f;
    return radius-sqrtf(fmaxf((float)radius*radius-q*q,0.f));
}
void pc_box(int32_t x,int32_t y,int32_t w,int32_t h,int32_t r,uint32_t color,int32_t opacity){
    int l=px(x),t=px(y),right=px(x+w),bottom=px(y+h);
    int radius=lo(px(r),lo(right-l,bottom-t)/2),a=between(opacity,0,255);
    if(a==0||right<=bound_x0||l>=bound_x1||bottom<=bound_y0||t>=bound_y1)return;
    if(!touch_area(l,t,right-l,bottom-t))return;
    for(int j=hi(t,bound_y0);j<lo(bottom,bound_y1);++j){
        int x0=bound_x0,x1=bound_x1;
        if(!touch_span(j,&x0,&x1))continue;
        float cut=inset(right-l,bottom-t,radius,j-t);
        int start=l+(int)cut,last=right-(int)cut-1;
        uint32_t *row=pixels+(size_t)j*px_w;
        if(cut>0){
            int k=(int)((1.f+(int)cut-cut)*a+.5f);
            if(start>=x0&&start<x1)row[start]=mix(row[start],color,k);
            if(last>start&&last>=x0&&last<x1)row[last]=mix(row[last],color,k);
            ++start;--last;
        }
        start=hi(x0,start);last=lo(x1-1,last);
        if(start<=last)span(row+start,last-start+1,color,a);
    }
}
void pc_glow(int32_t x,int32_t y,int32_t w,int32_t h,uint32_t color,int32_t strength){
    int l=px(x),t=px(y),rw=px(w),rh=px(h);
    if(rw<=0||rh<=0||strength<=0||!touch_area(l,t,rw,rh))return;
    float sx=2.f/rw,sy=2.f/rh;
    for(int j=hi(bound_y0,t);j<lo(t+rh,bound_y1);++j){
        float dy=(j-t)*sy-1.f,base=1.f-dy*dy;
        uint32_t *p=pixels+(size_t)j*px_w;
        for(int i=hi(bound_x0,l);i<lo(bound_x1,l+rw);i++){
            float dx=(i-l)*sx-1.f,k=base-dx*dx;
            if(k>0)p[i]=mix(p[i],color,(int)(k*k*strength));
        }
    }
}

typedef struct{unsigned char *data;stbtt_fontinfo face;} Font;
static Font fonts[3];
#define GLYPHS 4096
typedef struct {uint64_t key;int advance,x,y,w,h;unsigned char *mask;} Glyph;
#include "unicode_text.h"
static unsigned char *asset(const char *name,size_t *n);
static unsigned char *fallback;
static int tried_fallback;
/* An offline, 16-row bitmap per BMP code point for machines where language
 * packs aren't installed. Memory is allocated only after system fallback fails. */
static int bitmap_letter(Glyph *g,int size,int cp){
    if(cp<0||cp>65535)return 0;
    if(!tried_fallback){
        tried_fallback=1;
        size_t n=0;
        unsigned char *buf=asset("fallback.ufz",&n);
        if(buf){
            int bytes=65536*33;
            fallback=malloc(bytes);
            if(fallback&&stbi_zlib_decode_buffer((char*)fallback,bytes,(const char*)buf,(int)n)!=bytes){
                free(fallback);fallback=NULL;
            }
            free(buf);
        }
    }
    if(!fallback)return 0;
    const unsigned char *src=fallback+cp*33;
    int w=*src++;
    if(w!=8&&w!=16)return 0;
    g->h=size;g->w=(size*w+8)/16;g->y=-(size*85/100);g->advance=g->w*64;
    g->mask=malloc((size_t)g->h*g->w);
    if(!g->mask)return 0;
    for(int y=0;y<size;y++)for(int x=0;x<g->w;x++){
        int col=(2*x+1)*w/(2*g->w),row=(2*y+1)*16/(2*size);
        g->mask[y*g->w+x]=(src[row*(w/8)+col/8]&(128>>(col%8)))?255:0;
    }
    return 1;
}
static Glyph *glyphs[GLYPHS];
static int glyph_bytes;
static void clear_glyphs(void){
    for(int i=0;i<GLYPHS;i++)if(glyphs[i]){
        free(glyphs[i]->mask);free(glyphs[i]);glyphs[i]=NULL;
    }
    glyph_bytes=0;
}
static Glyph *letter(int face,int size,int cp){
    uint64_t key=((uint64_t)size<<23)|((uint64_t)face<<21)|(unsigned)cp;
    unsigned slot=((uint32_t)key*2654435761u)>>(32-12);
    int pass=0;
    while(glyphs[slot]){
        if(glyphs[slot]->key==key)return glyphs[slot];
        if(++pass>=40)break;
        slot=(slot+1)&(GLYPHS-1);
    }
    if(glyph_bytes>3*1024*1024)clear_glyphs();
    if(glyphs[slot]){
        glyph_bytes-=glyphs[slot]->w*glyphs[slot]->h;
        free(glyphs[slot]->mask);free(glyphs[slot]);
    }
    Glyph *g=glyphs[slot]=calloc(1,sizeof *g);if(!g)return NULL;
    g->key=key;
    stbtt_fontinfo *f=&fonts[face].face;
    float scale=stbtt_ScaleForMappingEmToPixels(f,(float)size);
    int index=stbtt_FindGlyphIndex(f,cp);
    if(!index&&bitmap_letter(g,size,cp)){
        glyph_bytes+=g->w*g->h;return g;
    }
    if(!index)index=stbtt_FindGlyphIndex(f,0x25a1);
    int adv;stbtt_GetGlyphHMetrics(f,index,&adv,NULL);
    g->advance=(int)(adv*scale*64.f+.5f);
    g->mask=stbtt_GetGlyphBitmap(f,scale,scale,index,&g->w,&g->h,&g->x,&g->y);
    glyph_bytes+=g->w*g->h;
    return g;
}
static int codepoint(const unsigned char **p,const unsigned char *end){
    int x=*(*p)++;if(x<128)return x;
    int n=x<194||x>244?0:x<224?1:x<240?2:3;
    int minimum=n==1?128:n==2?2048:65536;
    if(!n||end-*p<n)return 0xfffd;
    x&=0x7f>>(n+1);
    while(n--){
        if((**p&192)!=128)return 0xfffd;
        x=(x<<6)|(*(*p)++&63);
    }
    return x<minimum||x>0x10ffff||(x>=0xd800&&x<=0xdfff)?0xfffd:x;
}
static void draw_letter(Glyph *g,int left,int top,uint32_t ink){
    if(!g->mask)return;
    int l=left+g->x,t=top+g->y;
    for(int y=hi(0,bound_y0-t);y<lo(bound_y1-t,g->h);y++){
        int a=hi(bound_x0,l),b=lo(bound_x1,l+g->w);
        if(!touch_span(t+y,&a,&b))continue;
        a-=l;b-=l;
        const unsigned char *mask=g->mask+y*g->w;
        uint32_t *row=pixels+(size_t)(y+t)*px_w+(l+a);
        for(int x=a;x<b;x++){
            unsigned byte=mask[x];
            if(byte)row[x-a]=byte==255?ink:mix(row[x-a],ink,(int)byte);
        }
    }
}
/* Alignment: 0 left, 1 center, 2 right, -1 logical measurement only.
 * Ellipsize by code point, with glyphs cached independently from layout. */
int32_t pc_text(const uint8_t *start,size_t n,int32_t x,int32_t center,int32_t width,
                int32_t size,int32_t face,uint32_t color,int32_t align){
    if(!n||width<1||size<1)return 0;
    face=between(face,0,2);if(!fonts[face].data)return 0;
    int s=between(px(size),6,384);
    if(align>=0&&!touch_area(px(x)-2,px(center)-s,px(width)+4,2*s))return 0;
    for(const unsigned char *q=start;q<start+n;){
        int cp=codepoint(&q,start+n);
        if(cp<128)continue;
        if((cp>=0x300&&cp<=0x36f)||(cp>=0x590&&cp<=0x1fff)||cp==0x200d||!stbtt_FindGlyphIndex(&fonts[face].face,cp)){
            Glyph *run=shaped(start,n,face,s,px(width));
            if(!run)break;
            if(align>=0){
                int space=px(width)-run->w;
                draw_letter(run,px(x)+(align==1?space/2:align==2?space:0),px(center)-run->h/2,color);
            }
            return dp(run->w);
        }
    }
    int gap=-(s*(face==2?17:face?8:4)+5)/10;
    int max=px(width)*64;
    const unsigned char *p=start,*end=start+n,*cut=end;
    int length=0,partial=0,ellipsis=0;
    Glyph *dots=letter(face,s,0x2026);
    int ell=dots?dots->advance:0;
    while(p<end){
        const unsigned char *prev=p;
        int cp=codepoint(&p,end);if(cp<32)cp=32;
        Glyph *g=letter(face,s,cp);if(!g)break;
        int adv=g->advance+gap+(cp==32?s*4:0);
        if(cut==end&&length+adv+ell>max){cut=prev;partial=length;}
        if(length+adv>max){
            ellipsis=1;length=partial+ell;
            break;
        }
        length+=adv;
    }
    if(align<0)return dp((length+32)/64);
    if(ellipsis)end=cut;
    int origin=px(x)*64+(align==1?(max-length)/2:align==2?max-length:0);
    int baseline=px(center)+(s*36+50)/100;
    int prev_x0=bound_x0,prev_x1=bound_x1;bound_x0=hi(bound_x0,px(x)-1);bound_x1=lo(bound_x1,px(x)+max/64+1);
    for(p=start;p<end;){
        int cp=codepoint(&p,end);if(cp<32)cp=32;
        Glyph *g=letter(face,s,cp);if(!g)break;
        draw_letter(g,(origin+32)/64,baseline,color);origin+=g->advance+gap+(cp==32?s*4:0);
    }
    if(ellipsis&&(dots=letter(face,s,0x2026)))draw_letter(dots,(origin+32)/64,baseline,color);
    bound_x0=prev_x0;bound_x1=prev_x1;
    return dp((length+32)/64);
}

typedef struct{
    int w,h;unsigned char *rgba;char *key;
    unsigned long long last;
    int permanent;
} Texture;
static Texture textures[192];
static unsigned long long frame;
static size_t texture_bytes;
static void discard(Texture *a){
    texture_bytes-=(size_t)a->w*a->h*4u;
    free(a->rgba);free(a->key);memset(a,0,sizeof *a);
}
static Texture *lookup(const char *key){
    for(size_t i=0;i<sizeof textures/sizeof *textures;i++)if(textures[i].key&&equal(key,textures[i].key)){
        textures[i].last=++frame;return &textures[i];
    }
    return NULL;
}
static Texture *cold(void){
    Texture *oldest=NULL;
    for(size_t i=0;i<sizeof textures/sizeof *textures;i++){
        Texture *t=&textures[i];if(!t->key)continue;
        if(!oldest||(t->permanent==oldest->permanent?t->last<oldest->last:t->permanent<oldest->permanent))oldest=t;
    }
    return oldest;
}
static Texture *store(const char *key,int w,int h,unsigned char *rgba,int permanent){
    if(!key||!key[0]||!rgba||w<=0||h<=0){free(rgba);return NULL;}
    Texture *slot=lookup(key);if(slot)discard(slot);
    while(texture_bytes+(size_t)w*h*4>12*1024*1024){
        Texture *old=cold();if(!old)break;discard(old);
    }
    for(size_t i=0;i<sizeof textures/sizeof *textures;i++)if(!textures[i].key){slot=&textures[i];break;}
    if(!slot){slot=cold();if(!slot){free(rgba);return NULL;}discard(slot);}
    slot->key=copy_string(key);if(!slot->key){free(rgba);return NULL;}
    slot->last=++frame;slot->rgba=rgba;slot->w=w;slot->h=h;slot->permanent=permanent;
    texture_bytes+=(size_t)w*h*4u;
    return slot;
}
void render_upload(const char *key,int w,int h,unsigned char *rgba){store(key,w,h,rgba,0);}
static unsigned char *asset(const char *name,size_t *n){
    char path[PATH_CAP];int len=snprintf(path,sizeof path,"%s/assets/%s",host_base(),name);
    if(len<0||len>=PATH_CAP)return NULL;
    return read_limit(path,8*1024*1024,n);
}
static Texture *builtin(const char *key){
    if(*key!='@'||strstr(key,"..")||strchr(key,'\\')||strlen(key)>88)return NULL;
    char name[128];snprintf(name,sizeof name,"%s.png",key+1);
    size_t n;unsigned char *p=asset(name,&n);if(!p)return NULL;
    int w,h,channels;
    unsigned char *rgba=stbi_load_from_memory(p,(int)n,&w,&h,&channels,4);
    free(p);
    return store(key,w,h,rgba,strncmp(key,"@icons/",7)==0?2:1);
}
/* Decode on the worker. Square, center-cropped, bounded thumbnail output.
 * Small tiles and full-view art have different cache keys. */
unsigned char *cover_tile(const unsigned char *p,size_t n,int side){
    int w,h,channels;
    if(!p||n<8||n>MAX_COVER||side<1||side>1024)return NULL;
    int webp=n>=12&&!memcmp(p,"RIFF",4)&&!memcmp(p+8,"WEBP",4);
    if(!(webp?WebPGetInfo(p,n,&w,&h):stbi_info_from_memory(p,(int)n,&w,&h,&channels))
        ||w<1||h<1||w>8192||h>8192||(uint64_t)w*h>12*1024*1024)return NULL;
    unsigned char *rgba;
    if(webp){
        size_t bytes=(size_t)w*h*4;
        rgba=malloc(bytes);
        if(rgba&&!WebPDecodeRGBAInto(p,n,rgba,bytes,w*4)){free(rgba);return NULL;}
    }else rgba=stbi_load_from_memory(p,(int)n,&w,&h,&channels,4);
    if(!rgba)return NULL;
    unsigned char *out=malloc((size_t)side*side*4);
    if(out){
        int size=lo(w,h),dx=(w-size)/2,dy=(h-size)/2;
        for(int y=0;y<side;y++)for(int x=0;x<side;x++){
            int u=dx+(2*x+1)*size/(2*side),v=dy+(2*y+1)*size/(2*side);
            memcpy(out+((size_t)y*side+x)*4,rgba+((size_t)v*w+u)*4,4);
        }
    }
    free(rgba);return out;
}
static uint32_t rgba_px(const unsigned char *a){return (a[0]<<16)|(a[1]<<8)|a[2];}
int32_t pc_image(const uint8_t *name,size_t n,int32_t x,int32_t y,int32_t w,int32_t h,
                 int32_t radius,uint32_t tint,int32_t opacity){
    if(!n||n>200||w<=0||h<=0)return 0;
    char key[201];memcpy(key,name,n);key[n]=0;
    Texture *a=lookup(key);if(!a)a=builtin(key);
    if(!a)return 0;
    int width=px(x+w)-px(x),height=px(y+h)-px(y),l=px(x),t=px(y);
    if(width<1||height<1||!touch_area(l,t,width,height))return 1;
    int r=between(px(radius),0,lo(width,height)/2),alpha=between(opacity,0,255);
    int sx=a->w*65536/width,sy=a->h*65536/height;
    int mask=tint<=0xffffff;
    for(int v=hi(t,bound_y0);v<lo(t+height,bound_y1);v++){
        int syi=between(sy*(v-t)+sy/2-32768,0,(a->h-1)*65536),iy=syi>>16,fy=(syi>>8)&255;
        const unsigned char *s=a->rgba+(size_t)iy*a->w*4,*s2=s+(iy+1<a->h?a->w*4:0);
        uint32_t *row=pixels+(size_t)v*px_w;
        float edges=inset(width,height,r,v-t);
        int start=l+(int)edges,finish=l+width-(int)edges;
        int a0=hi(start,bound_x0),a1=lo(finish,bound_x1);
        if(!touch_span(v,&a0,&a1))continue;
        for(int u=a0;u<a1;u++){
            int sxi=between(sx*(u-l)+sx/2-32768,0,(a->w-1)*65536),ix=sxi>>16,fx=(sxi>>8)&255;
            const unsigned char *p=s+4*ix,*q=s2+4*ix;
            int k=ix+1<a->w?4:0;
            int aa=p[3]*(256-fx)+p[k+3]*fx,ab=q[3]*(256-fx)+q[k+3]*fx;
            int m=((aa*(256-fy)+ab*fy+32768)>>16)*alpha/255;
            if(!m)continue;
            if(edges>0&&(u==start||u+1==finish))m=(int)(m*(1.f+(int)edges-edges));
            uint32_t rgb=tint;
            if(!mask)rgb=mix(mix(rgba_px(p),rgba_px(p+k),fx),mix(rgba_px(q),rgba_px(q+k),fx),fy);
            row[u]=m>=255?rgb:mix(row[u],rgb,m);
        }
    }
    return 1;
}
void render_init(void){
    const char *names[]={"Manrope-500.ttf","Manrope-700.ttf","Manrope-800.ttf"};
    for(int i=0;i<3;i++){
        size_t n=0;
        fonts[i].data=asset(names[i],&n);
        if(!fonts[i].data||n<1024||!stbtt_InitFont(&fonts[i].face,fonts[i].data,0)){
            free(fonts[i].data);fonts[i].data=NULL;
        }
    }
}
void render_close(void){
    reset_runs();free(fallback);fallback=NULL;tried_fallback=0;
    clear_glyphs();for(int i=0;i<3;i++)free(fonts[i].data);
    for(size_t i=0;i<sizeof textures/sizeof *textures;i++)discard(&textures[i]);
}
