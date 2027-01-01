/* X11 local transport, optional at runtime. A shared segment is attached
 * read-only by the X server, then immediately marked for deletion. There
 * is one framebuffer per client, reused until the next ConfigureNotify. */
#include <X11/extensions/XShm.h>
#include <sys/ipc.h>
#include <sys/shm.h>
#include <dlfcn.h>

typedef struct {
    XImage *image;
    XShmSegmentInfo segment;
    int submitted;
} Surface;

static struct {
    void *lib;
    int checked,available,bad;
    Bool (*query)(Display *);
    XImage *(*create)(Display *,Visual *,unsigned int,int,char *,XShmSegmentInfo *,unsigned int,unsigned int);
    Bool (*attach)(Display *,XShmSegmentInfo *);
    Bool (*detach)(Display *,XShmSegmentInfo *);
    Bool (*present)(Display *,Drawable,GC,XImage *,int,int,int,int,unsigned int,unsigned int,Bool);
    Surface *surface;
} shm;

static int attach_failed(Display *display,XErrorEvent *ev){
    (void)display;(void)ev;shm.bad=1;return 0;
}
static int shared_available(void){
    if(shm.checked)return shm.available;
    shm.checked=1;
    const char *name=DisplayString(d);
    if(!name||(*name!=':'&&strncmp(name,"unix:",5))||getenv("BLD_NO_XSHM"))return 0;
    shm.lib=dlopen("libXext.so.6",RTLD_NOW|RTLD_LOCAL);
    if(!shm.lib)return 0;
    shm.query=dlsym(shm.lib,"XShmQueryExtension");
    shm.create=dlsym(shm.lib,"XShmCreateImage");
    shm.attach=dlsym(shm.lib,"XShmAttach");
    shm.detach=dlsym(shm.lib,"XShmDetach");
    shm.present=dlsym(shm.lib,"XShmPutImage");
    shm.available=shm.query&&shm.create&&shm.attach&&shm.detach&&shm.present&&shm.query(d);
    return shm.available;
}
static Surface *shared_new(int w,int h){
    if(!shared_available())return NULL;
    Surface *next=calloc(1,sizeof *next);
    if(!next)return NULL;
    next->image=shm.create(d,DefaultVisual(d,screen),DefaultDepth(d,screen),ZPixmap,NULL,&next->segment,w,h);
    if(!next->image||next->image->bits_per_pixel!=32||next->image->bytes_per_line!=w*4)goto bad;
    int id=shmget(IPC_PRIVATE,(size_t)w*h*4,IPC_CREAT|0600);
    if(id<0)goto bad;
    char *bytes=shmat(id,NULL,0);
    if(bytes==(void *)-1){shmctl(id,IPC_RMID,NULL);goto bad;}
    next->image->data=bytes;
    next->segment.shmid=id;next->segment.shmaddr=bytes;next->segment.readOnly=True;
    XSync(d,False);
    shm.bad=0;
    XErrorHandler before=XSetErrorHandler(attach_failed);
    int ok=shm.attach(d,&next->segment);
    XSync(d,False);
    XSetErrorHandler(before);
    shmctl(id,IPC_RMID,NULL);
    if(ok&&!shm.bad)return next;
    shmdt(bytes);
    shm.available=0;
bad:
    if(next->image){next->image->data=NULL;XDestroyImage(next->image);}
    free(next);
    return NULL;
}
static void shared_drop(void){
    Surface *old=shm.surface;
    if(!old)return;
    shm.detach(d,&old->segment);
    XSync(d,False);
    old->image->data=NULL;
    XDestroyImage(old->image);
    shmdt(old->segment.shmaddr);
    free(old);shm.surface=NULL;
}
uint32_t *os_canvas(int w,int h,uint32_t *prev){
    Surface *next=shared_new(w,h);
    uint32_t *buf=next?(uint32_t *)next->segment.shmaddr:calloc((size_t)w*h,4);
    if(!buf)return NULL;
    if(shm.surface)shared_drop();
    else free(prev);
    shm.surface=next;
    return buf;
}
void os_reuse(void){
    if(shm.surface&&shm.surface->submitted){
        XSync(d,False);
        shm.surface->submitted=0;
    }
}
static void shared_done(void){
    if(shm.surface){shared_drop();pixels=NULL;}
}
