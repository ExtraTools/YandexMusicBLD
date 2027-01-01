/* Build-time rasterization of the original BLD vector icons. */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
typedef void Handle;
extern Handle *rsvg_handle_new_from_file(const char*,void*);
extern int rsvg_handle_render_document(Handle*, Handle*,const double*,void*);
extern void g_object_unref(Handle*);
extern Handle *cairo_image_surface_create(int,int,int);
extern Handle *cairo_create(Handle*);
extern int cairo_surface_write_to_png(Handle*,const char*);
extern void cairo_surface_destroy(Handle*);
extern void cairo_destroy(Handle*);
int main(int argc,char**argv){
    const double r[]={0,0,72,72};
    for(int i=1;i+1<argc;i+=2){
        Handle *svg=rsvg_handle_new_from_file(argv[i],NULL);
        if(!svg) {fprintf(stderr,"Bad icon %s\n",argv[i]); return 1;}
        Handle *im=cairo_image_surface_create(0,72,72);
        Handle *draw=cairo_create(im);
        if(!rsvg_handle_render_document(svg,draw,r,NULL)||cairo_surface_write_to_png(im,argv[i+1])) return 2;
        cairo_destroy(draw);cairo_surface_destroy(im);g_object_unref(svg);
    }
    return 0;
}
