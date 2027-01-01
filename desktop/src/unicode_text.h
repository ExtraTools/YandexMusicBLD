/* Included by render.c. Cache *shaped runs*, not code points, for text that
 * needs bidi, combining marks, emoji, or characters absent from Manrope.
 * These are UI-thread resources. No font files supplied by tracks are parsed. */
#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include <windows.h>
/* Prefer fonts actually installed on the machine. GDI can silently map a
 * missing family to a Latin-only font, so verify all printable BMP glyphs
 * in one call before accepting a face. */
static const WCHAR *native_family(const WCHAR *w,int n,const WCHAR **alternative){
    *alternative=L"DejaVu Sans";
    for(int i=0;i<n;++i){
        WCHAR c=w[i];
        if(c>=0x3040&&c<=0x30ff){*alternative=L"Noto Sans CJK JP";return L"Yu Gothic UI";}
        if(c>=0xac00&&c<=0xd7af){*alternative=L"Noto Sans CJK KR";return L"Malgun Gothic";}
        if(c>=0x0e00&&c<0x0e80){*alternative=L"Noto Sans Thai";return L"Leelawadee UI";}
        if(c>=0x0900&&c<0x0980){*alternative=L"Noto Sans Devanagari";return L"Nirmala UI";}
        if(c>=0x0600&&c<=0x08ff)return L"Segoe UI";
        if(c>=0xd800&&c<=0xdbff)return L"Segoe UI Emoji";
    }
    for(int i=0;i<n;++i)if(w[i]>=0x3400&&w[i]<=0x9fff){
        *alternative=L"Noto Sans CJK SC";return L"Microsoft YaHei UI";
    }
    return L"Segoe UI";
}
static int covers_run(HDC dc,const WCHAR *text,int n,WORD *indices){
    if(GetGlyphIndicesW(dc,text,n,indices,GGI_MARK_NONEXISTING_GLYPHS)==GDI_ERROR)return 0;
    for(int i=0;i<n;i++){
        WCHAR c=text[i];
        if(c<32||(c>=0xd800&&c<=0xdfff)||(c>=0xfe00&&c<=0xfe0f)||
           (c>=0x200b&&c<=0x200f)||(c>=0x202a&&c<=0x202e))continue;
        if(!indices[i]||indices[i]==0xffff)return 0;
    }
    return 1;
}
static unsigned char *native_mask(const char *text,int n,int s,int bold,int width,int *w,int *h){
    WCHAR *wide=malloc(((size_t)n+1)*sizeof *wide);
    if(!wide)return NULL;
    int count=MultiByteToWideChar(CP_UTF8,MB_ERR_INVALID_CHARS,text,n,wide,n);
    if(!count){free(wide);return NULL;}
    wide[count]=0;
    HDC dc=CreateCompatibleDC(NULL);
    HFONT font=NULL;
    HGDIOBJ prev=NULL,prevbmp=NULL;
    HBITMAP bmp=NULL;
    unsigned char *mask=NULL;
    WORD *indices=malloc(sizeof *indices*(size_t)count);
    if(!dc||!indices)goto done;
    const WCHAR *alt=NULL,*primary=native_family(wide,count,&alt);
    const WCHAR *families[]={primary,alt,L"Tahoma",L"Arial Unicode MS"};
    for(size_t i=0;i<sizeof families/sizeof *families;i++){
        font=CreateFontW(-s,0,0,0,bold?FW_BOLD:FW_NORMAL,0,0,0,DEFAULT_CHARSET,
            OUT_DEFAULT_PRECIS,CLIP_DEFAULT_PRECIS,ANTIALIASED_QUALITY,DEFAULT_PITCH,families[i]);
        if(!font)continue;
        prev=SelectObject(dc,font);
        if(prev&&covers_run(dc,wide,count,indices))break;
        if(prev)SelectObject(dc,prev);
        DeleteObject(font);font=NULL;prev=NULL;
    }
    if(!prev)goto done;
    UINT flags=DT_SINGLELINE|DT_NOPREFIX|DT_NOCLIP;
    RECT rect={0};
    if(!DrawTextW(dc,wide,count,&rect,flags|DT_CALCRECT))goto done;
    *w=lo(width,hi(1,rect.right));*h=between(rect.bottom,1,3*s);
    if((size_t)(*w) * (*h)>1024*1024)goto done;
    BITMAPINFO info={0};
    info.bmiHeader.biSize=sizeof(BITMAPINFOHEADER);
    info.bmiHeader.biWidth=*w;info.bmiHeader.biHeight=-*h;
    info.bmiHeader.biPlanes=1;info.bmiHeader.biBitCount=32;
    void *bits=NULL;
    bmp=CreateDIBSection(dc,&info,DIB_RGB_COLORS,&bits,NULL,0);
    if(!bmp||!bits)goto done;
    prevbmp=SelectObject(dc,bmp);
    if(!prevbmp)goto done;
    size_t area=(size_t)(*w) * (*h);
    memset(bits,0,area*4);SetTextColor(dc,RGB(255,255,255));SetBkMode(dc,TRANSPARENT);
    rect.right=*w;rect.bottom=*h;
    if(!DrawTextW(dc,wide,count,&rect,DT_SINGLELINE|DT_NOPREFIX|DT_END_ELLIPSIS|DT_VCENTER))goto done;
    GdiFlush();
    mask=malloc(area);
    if(mask)for(size_t i=0;i<area;i++)mask[i]=((unsigned char*)bits)[i*4+1];
done:
    if(prevbmp)SelectObject(dc,prevbmp);
    if(bmp)DeleteObject(bmp);
    if(prev)SelectObject(dc,prev);
    if(font)DeleteObject(font);
    if(dc)DeleteDC(dc);
    free(indices);free(wide);return mask;
}
#else
#include <dlfcn.h>
/* Stable C ABI. Lazy loading keeps normal rendering independent of a
 * particular desktop stack, including minimal portable installations. */
#define SHAPE_API(X) \
 X(void*,cairo_image_surface_create_for_data,(unsigned char*,int,int,int,int)) \
 X(void*,cairo_create,(void*)) X(void,cairo_destroy,(void*)) \
 X(void,cairo_surface_destroy,(void*)) X(void,cairo_surface_flush,(void*)) \
 X(void*,pango_cairo_create_layout,(void*)) X(void,pango_cairo_show_layout,(void*,void*)) \
 X(void*,pango_font_description_from_string,(const char*)) \
 X(void,pango_font_description_set_absolute_size,(void*,double)) \
 X(void,pango_layout_set_font_description,(void*,const void*)) \
 X(void,pango_font_description_free,(void*)) X(void,pango_layout_set_text,(void*,const char*,int)) \
 X(void,pango_layout_set_single_paragraph_mode,(void*,int)) X(void,pango_layout_set_width,(void*,int)) \
 X(void,pango_layout_set_ellipsize,(void*,int)) X(int,pango_layout_get_unknown_glyphs_count,(void*)) \
 X(void,pango_layout_get_pixel_size,(void*,int*,int*)) X(void,g_object_unref,(void*))
#define SHAPE_DECL(ret,name,args) static ret (*name)args;
SHAPE_API(SHAPE_DECL)
static int shape_ready(void){
    static int loaded;
    if(loaded)return loaded>0;
    loaded=-1;
    void *lib=dlopen("libpangocairo-1.0.so.0",RTLD_NOW|RTLD_LOCAL);
    if(!lib)return 0;
#define SHAPE_LOAD(ret,name,args) if(!(name=dlsym(lib,#name))){dlclose(lib);return 0;}
    SHAPE_API(SHAPE_LOAD)
    loaded=1;
    return 1;
}
#undef SHAPE_API
#undef SHAPE_DECL
#undef SHAPE_LOAD
static unsigned char *native_mask(const char *text,int n,int s,int bold,int width,int *w,int *h){
    if(!shape_ready())return NULL;
    int stride=(width+3)&~3;
    int height=3*s;
    if((size_t)stride*height>4*1024*1024)return NULL;
    unsigned char *bits=calloc((size_t)stride,height),*mask=NULL;
    if(!bits)return NULL;
    void *surface=cairo_image_surface_create_for_data(bits,2/*A8*/,width,height,stride);
    void *cr=cairo_create(surface);
    void *layout=pango_cairo_create_layout(cr);
    void *font=pango_font_description_from_string(bold?"Sans Bold":"Sans");
    if(layout&&font){
        pango_font_description_set_absolute_size(font,1024.0*s);
        pango_layout_set_font_description(layout,font);
        pango_layout_set_single_paragraph_mode(layout,1);
        pango_layout_set_text(layout,text,n);
        // Keep the natural extent of short runs. Pango aligns RTL text at
        // the far end of a constrained layout, outside the copied mask.
        pango_layout_get_pixel_size(layout,w,h);
        if(*w>width){
            pango_layout_set_width(layout,width*1024);
            pango_layout_set_ellipsize(layout,3/*END*/);
            pango_layout_get_pixel_size(layout,w,h);
        }
        *w=between(*w,1,width);*h=between(*h,1,height);
        if(!pango_layout_get_unknown_glyphs_count(layout)&&(size_t)(*w) * (*h)<=1024*1024){
            pango_cairo_show_layout(cr,layout);
            cairo_surface_flush(surface);
            mask=malloc((size_t)(*w) * (*h));
            if(mask)for(int y=0;y<*h;y++)memcpy(mask+y*(*w),bits+y*stride,*w);
        }
    }
    if(font)pango_font_description_free(font);
    if(layout)g_object_unref(layout);
    cairo_destroy(cr);cairo_surface_destroy(surface);free(bits);
    return mask;
}
#endif

typedef struct {char *text;int n,face,s,width;Glyph glyph;} Run;
static Run runs[128];
static size_t run_bytes;
static void forget_run(Run *r){
    run_bytes-=(size_t)r->glyph.w*r->glyph.h;
    free(r->text);free(r->glyph.mask);memset(r,0,sizeof *r);
}
static void reset_runs(void){
    for(size_t i=0;i<128;i++)forget_run(&runs[i]);
}
static Glyph *shaped(const unsigned char *p,size_t n,int face,int s,int width){
    if(n>8192||width>16384||width<1)return NULL;
    uint32_t hash=(unsigned)(face*13+s*701+width);
    for(size_t i=0;i<n;i++)hash=(hash^p[i])*16777619u;
    Run *r=&runs[(hash^(hash>>16))&127];
    if(r->text&&r->s==s&&r->face==face&&r->width==width&&r->n==(int)n&&!memcmp(r->text,p,n))
        return r->glyph.mask?&r->glyph:NULL;
    forget_run(r);
    int w=0,h=0;
    unsigned char *mask=native_mask((const char*)p,(int)n,s,face!=0,width,&w,&h);
    if(mask&&run_bytes+(size_t)w*h>3*1024*1024)reset_runs();
    r->text=copy_bytes(p,n);r->n=(int)n;r->s=s;r->face=face;r->width=width;
    if(!mask)return NULL;
    run_bytes+=(size_t)w*h;
    r->glyph=(Glyph){.w=w,.h=h,.mask=mask};
    return &r->glyph;
}
