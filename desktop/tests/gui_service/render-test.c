/* A byte-for-byte render check for local assets and fallback fonts. */
#include <assert.h>
#include "render.c"
int px_w=860,px_h=590,px_dpi=96;
uint32_t *pixels;
static const char *root;
const char *host_base(void){return root;}
void os_present(const uint32_t *p,int w,int h,int x,int y,int dx,int dy){
    (void)p;(void)w;(void)h;(void)x;(void)y;(void)dx;(void)dy;
}
unsigned char *read_limit(const char *path,size_t max,size_t *len){
    FILE *f=fopen(path,"rb");if(!f)return NULL;
    assert(!fseek(f,0,SEEK_END));
    long n=ftell(f);assert(n>0&&(size_t)n<=max);
    rewind(f);
    unsigned char *b=malloc((size_t)n);
    assert(b&&fread(b,1,(size_t)n,f)==(size_t)n);fclose(f);*len=(size_t)n;
    return b;
}
static size_t scan_line(int y){
    size_t lit=0;
    for(int row=y-30;row<y+30;row++)for(int x=0;x<px_w;x++)if(pixels[px_w*row+x])lit++;
    return lit;
}
int main(int argc,char **argv){
    assert(argc==4);
    root=argv[1];
    pixels=calloc(px_w*px_h,sizeof *pixels);assert(pixels);
    render_init();render_start(0);render_clip(0,0,px_w,px_h);
    const char *names[]={"漫长的告白 · feat. 初音未来","星の歌  夜に駆ける","서울의 밤 — 새벽",
        "أغنية المساء","שיר קטן","संगीत और धुन","Καλημέρα — Україна","Moon · 音乐 · Мелодия", "💫 音楽 ✨"};
    int bad=0;
    for(int i=0;i<9;i++){
        int y=i*63+40;
        const unsigned char *p=(const unsigned char*)names[i];
        int w=pc_text(p,strlen(names[i]),12,y,828,31,1,0xffdb14,0);
        int hinted=pc_text(p,strlen(names[i]),12,y,828,31,1,0xffdb14,-1);
        size_t lit=scan_line(y);
        printf("run=%d width=%d pixels=%zu\n",i,w,lit);
        if(hinted!=w||w<10||w>828||lit<100)bad=1;
    }
    Glyph a={0},b={0};
    assert(bitmap_letter(&a,24,0x4e2d)&&bitmap_letter(&b,24,0x56fd));
    assert(a.w==b.w&&a.h==b.h&&memcmp(a.mask,b.mask,a.w*a.h));
    free(a.mask);free(b.mask);
    FILE *f=fopen(argv[2],"wb");assert(f);
    fprintf(f,"P6\n%d %d\n255\n",px_w,px_h);
    for(int k=0;k<px_w*px_h;k++){
        uint32_t c=pixels[k];
        fputc((c>>16)&255,f);fputc((c>>8)&255,f);fputc(c&255,f);
    }
    fclose(f);
    size_t len=0;unsigned char *image=read_limit(argv[3],5000000,&len);assert(image);
    assert(!cover_tile(image,8,104));
    for(int side=104;side<545;side+=220){
        unsigned char *rgba=cover_tile(image,len,side);
        assert(rgba&&rgba[3]!=0);free(rgba);
    }
    free(image);render_close();free(pixels);
    return bad;
}
