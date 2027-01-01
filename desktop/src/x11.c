/* X11 and XWayland. All Xlib calls stay on the main thread.
 * A nonblocking pipe wakes poll() for audio, scanning and HTTPS results. */
#define _GNU_SOURCE
#include "common.h"
#include <X11/Xlib.h>
#include <X11/Xutil.h>
#include <X11/Xresource.h>
#include <X11/Xatom.h>
#include <X11/cursorfont.h>
#include <X11/XF86keysym.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <sys/file.h>
#include <sys/poll.h>
#include <unistd.h>
#include <time.h>
#include <fcntl.h>
#include <errno.h>
#include <locale.h>
#include <signal.h>
#include <stdint.h>
#include <spawn.h>
#include "mpris.h"
extern char **environ;

static Display *d;
static Window win,root;
static XImage *img;
static XIM im;
static XIC ctx;
static GC gc;
static int screen,density=96,pipes[2]={-1,-1},cur=-1,lock_fd=-1;
#include "xshm.h"
static Cursor cursors[3];
static Atom del,clip,utf8,targets,prop,wm_name,drop,enter,position,status,finished,selection,uri,move_action,show_app;
static Window source;
static int accept_uri;
static char *clip_text;
static pid_t pick_pid;
static int pick_pipe=-1;
static char picked[PATH_CAP];
static size_t picked_n;
static volatile sig_atomic_t quiting;
static void ask_quit(int sig){(void)sig;quiting=1;}
static Atom atom(const char *s){return XInternAtom(d,s,False);}
static int ignore_error(Display *dd,XErrorEvent *e){ (void)dd;(void)e; return 0; }
static int make_dir(const char *path){
    char buf[PATH_CAP];struct stat st;
    if(path[0]!='/'||strlen(path)>=sizeof buf)return 0;
    put_string(buf,sizeof buf,path);
    for(char *p=buf+1;*p;p++)if(*p=='/'){
        *p=0;if(mkdir(buf,0700)&&errno!=EEXIST)return 0;*p='/';
    }
    if(mkdir(buf,0700)&&errno!=EEXIST)return 0;
    return !lstat(buf,&st)&&S_ISDIR(st.st_mode)&&st.st_uid==getuid()&&chmod(buf,0700)==0;
}
static int appdir(char *dst,size_t cap,const char *env,const char *home,const char *fallback){
    const char *path=getenv(env);
    return join_name(dst,cap,path&&path[0]=='/'?path:home,
        path&&path[0]=='/'?"yamusic-bld":fallback)&&make_dir(dst);
}
int os_dirs(char *exe,char *data,char *cache,char *music,size_t cap){
    const char *home=getenv("HOME");
    if(!home||home[0]!='/'||cap<4)return 0;
    ssize_t n=readlink("/proc/self/exe",exe,cap-1);if(n<=0||(size_t)n>=cap-1)return 0;
    exe[n]=0;char *sep=strrchr(exe,'/');if(!sep)return 0;*sep=0;
    return appdir(data,cap,"XDG_DATA_HOME",home,".local/share/yamusic-bld")&&
           appdir(cache,cap,"XDG_CACHE_HOME",home,".cache/yamusic-bld")&&
           join_name(music,cap,home,"Music");
}
uint64_t os_ticks(void){
    struct timespec ts;clock_gettime(CLOCK_MONOTONIC,&ts);
    return (uint64_t)ts.tv_sec*1000u+ts.tv_nsec/1000000u;
}
static void client(Window to,Window for_win,Atom type,long a,long b,long c,long e,long f,long mask){
    XEvent msg={0};msg.xclient.type=ClientMessage;msg.xclient.window=for_win;
    msg.xclient.message_type=type;msg.xclient.format=32;
    long *l=msg.xclient.data.l;l[0]=a;l[1]=b;l[2]=c;l[3]=e;l[4]=f;
    XSendEvent(d,to,False,mask,&msg);
}
static int density_for_screen(void){
    const char *resources=XResourceManagerString(d);double value=96;
    if(resources){
        XrmInitialize();XrmDatabase db=XrmGetStringDatabase(resources);
        XrmValue out; char *type=NULL;
        if(db&&XrmGetResource(db,"Xft.dpi","Xft.Dpi",&type,&out)&&out.addr)value=strtod(out.addr,NULL);
        if(db)XrmDestroyDatabase(db);
    }
    if(!(value>=96&&value<=384))value=96;
    return hi(96,lo((int)(value+.5),lo(DisplayWidth(d,screen)*96/900,(DisplayHeight(d,screen)-45)*96/600)));
}
static void minsize(int w,int h){
    XSizeHints hints={0};hints.flags=PMinSize;
    hints.min_width=w*density/96;hints.min_height=h*density/96;
    XSetWMNormalHints(d,win,&hints);
}
static void title(const char *name){
    XChangeProperty(d,win,wm_name,utf8,8,PropModeReplace,(const unsigned char*)name,(int)strlen(name));
    XStoreName(d,win,name);
}
static int spawn_app(char *const av[],int pipeout){
    posix_spawn_file_actions_t actions;posix_spawn_file_actions_init(&actions);
    if(pipeout>=0)posix_spawn_file_actions_adddup2(&actions,pipeout,STDOUT_FILENO);
    pid_t pid=0;
    int err=posix_spawnp(&pid,av[0],&actions,NULL,av,environ);
    posix_spawn_file_actions_destroy(&actions);
    return err?0:pid;
}
static void folder_read(void){
    if(pick_pipe<0)return;
    for(;;){
        ssize_t n=read(pick_pipe,picked+picked_n,sizeof picked-picked_n-1);
        if(n<0&&(errno==EAGAIN||errno==EINTR))return;
        if(n<=0){
            close(pick_pipe);pick_pipe=-1;
            while(picked_n&&(picked[picked_n-1]=='\r'||picked[picked_n-1]=='\n'))--picked_n;
            picked[picked_n]=0;
            if(picked_n&&picked[0]=='/'&&!strchr(picked,'\n'))host_event("folder",picked);
            picked_n=0;return;
        }
        picked_n+=(size_t)n;
    }
}
static int folder(const char *start){
    if(pick_pipe>=0)return 1;
    int p[2];if(pipe2(p,O_CLOEXEC))return 0;
    char *av[]={"zenity","--file-selection","--directory","--title=Папка с музыкой",NULL};
    pick_pid=spawn_app(av,p[1]);
    if(!pick_pid){
        char *kv[]={"kdialog","--getexistingdirectory",(char*)start,NULL};
        pick_pid=spawn_app(kv,p[1]);
    }
    close(p[1]);if(!pick_pid){close(p[0]);return 0;}
    pick_pipe=p[0];fcntl(pick_pipe,F_SETFL,O_NONBLOCK);return 1;
}
static void present_window(void){
    XMapRaised(d,win);
    client(root,win,atom("_NET_ACTIVE_WINDOW"),1,CurrentTime,0,0,0,SubstructureNotifyMask|SubstructureRedirectMask);
    XFlush(d);
}
int os_create(void){
    setlocale(LC_CTYPE,"");XSetLocaleModifiers("");
    d=XOpenDisplay(NULL);if(!d){fprintf(stderr,"BLD needs X11 or XWayland\n");return -1;}
    XSetErrorHandler(ignore_error);
    screen=DefaultScreen(d);root=RootWindow(d,screen);
    Visual *v=DefaultVisual(d,screen);
    if(v->red_mask!=0xff0000||v->green_mask!=0xff00||v->blue_mask!=0xff)return -1;
    show_app=atom("_BLD_DESKTOP_SHOW");
    char lock_path[PATH_CAP];
    if(!join_name(lock_path,sizeof lock_path,data_dir,"instance.lock"))return -1;
    lock_fd=open(lock_path,O_RDWR|O_CREAT|O_CLOEXEC|O_NOFOLLOW,0600);
    if(lock_fd<0)return -1;
    if(flock(lock_fd,LOCK_EX|LOCK_NB)){
        Window owner=XGetSelectionOwner(d,show_app);
        if(owner)client(owner,owner,show_app,0,0,0,0,0,NoEventMask);
        XSync(d,False);return 0;
    }
    if(pipe2(pipes,O_NONBLOCK|O_CLOEXEC))return -1;
    signal(SIGTERM,ask_quit);signal(SIGINT,ask_quit);
    density=density_for_screen();
    int sw=DisplayWidth(d,screen),sh=DisplayHeight(d,screen);
    int w=lo(1280*density/96,hi(900,sw-64)),h=lo(800*density/96,hi(600,sh-85));
    win=XCreateSimpleWindow(d,root,hi(0,(sw-w)/2),hi(0,(sh-h)/2),w,h,0,0,0x0b0b0d);
    XSetSelectionOwner(d,show_app,win,CurrentTime);
    gc=XCreateGC(d,win,0,NULL);
    XClassHint app={"yamusic-bld","YandexMusicBLD"};XSetClassHint(d,win,&app);
    unsigned long pid=getpid(),proto=5;
    XChangeProperty(d,win,atom("_NET_WM_PID"),XA_CARDINAL,32,PropModeReplace,(unsigned char*)&pid,1);
    XChangeProperty(d,win,atom("XdndAware"),XA_ATOM,32,PropModeReplace,(unsigned char*)&proto,1);
    del=atom("WM_DELETE_WINDOW");XSetWMProtocols(d,win,&del,1);
    clip=atom("CLIPBOARD");utf8=atom("UTF8_STRING");targets=atom("TARGETS");prop=atom("_BLD_PASTE");wm_name=atom("_NET_WM_NAME");
    enter=atom("XdndEnter");drop=atom("XdndDrop");selection=atom("XdndSelection");uri=atom("text/uri-list");
    status=atom("XdndStatus");finished=atom("XdndFinished");position=atom("XdndPosition");move_action=atom("XdndActionCopy");
    XSelectInput(d,win,ExposureMask|KeyPressMask|StructureNotifyMask|ButtonPressMask|ButtonReleaseMask|PointerMotionMask|LeaveWindowMask|FocusChangeMask);
    im=XOpenIM(d,NULL,NULL,NULL);
    if(im)ctx=XCreateIC(im,XNInputStyle,XIMPreeditNothing|XIMStatusNothing,XNClientWindow,win,XNFocusWindow,win,NULL);
    cursors[0]=XCreateFontCursor(d,XC_left_ptr);cursors[1]=XCreateFontCursor(d,XC_hand2);cursors[2]=XCreateFontCursor(d,XC_xterm);
    minsize(900,600);title("Яндекс Музыка BLD");
    host_size(w,h,density);
    XMapRaised(d,win);XFlush(d);
    mp_init();
    return 1;
}
void os_cursor(int type){
    if(type==cur||!d||!win||type<0||type>2)return;
    cur=type;XDefineCursor(d,win,cursors[type]);
}
void os_present(const uint32_t *p,int width,int height,int x,int y,int w,int h){
    if(!d||!win||!p||!w||!h)return;
    if(shm.surface&&shm.present(d,win,gc,shm.surface->image,x,y,x,y,w,h,False)){
        shm.surface->submitted=1;
        XFlush(d);
        return;
    }
    if(!img||img->width!=width||img->height!=height){
        if(img){img->data=NULL;XDestroyImage(img);}
        img=XCreateImage(d,DefaultVisual(d,screen),DefaultDepth(d,screen),ZPixmap,0,NULL,width,height,32,width*4);
        if(!img)return;
    }
    img->data=(char*)p;
    XPutImage(d,win,gc,img,x,y,x,y,w,h);XFlush(d);
}
void os_wake(void){
    char c=0;if(pipes[1]>=0){ssize_t n=write(pipes[1],&c,1);(void)n;}
}
static int hexchar(unsigned char c){
    if(c>='0'&&c<='9')return c-'0';
    if(c>='a'&&c<='f')return c-'a'+10;
    if(c>='A'&&c<='F')return c-'A'+10;
    return -1;
}
static int accept_file(char *data){
    char *end=strpbrk(data,"\r\n");if(end)*end=0;
    if(strncmp(data,"file:///",8))return 0;
    char *src=data+7,*dst=data;
    while(*src){
        int c=(unsigned char)*src++;
        if(c=='%'){
            if(!src[0]||!src[1])return 0;
            int a=hexchar(src[0]),b=hexchar(src[1]);if(a<0||b<0)return 0;
            c=16*a+b;src+=2;
        }
        if(c<32||dst-data>=PATH_CAP-1)return 0;
        *dst++=(char)c;
    }
    *dst=0;host_event("drop",data);return 1;
}
static void key_down(XKeyEvent *key){
    KeySym sym=NoSymbol;
    Status s=0;char buf[256]={0};
    int n=ctx?Xutf8LookupString(ctx,key,buf,sizeof(buf)-1,&sym,&s):XLookupString(key,buf,sizeof(buf)-1,&sym,NULL);
    if(s==XBufferOverflow||n<0||n>=(int)sizeof(buf))return;
    if(sym==NoSymbol)sym=XLookupKeysym(key,0);
    buf[n]=0;
    const char *name=NULL;
    if(key->state&ControlMask){
        switch(XLookupKeysym(key,0)){
        case XK_l:name="ctrl+l";break;case XK_o:name="ctrl+o";break;
        case XK_v:name="ctrl+v";break;case XK_c:name="ctrl+c";break;
        case XK_a:name="ctrl+a";break;case XK_m:name="ctrl+m";break;
        case XK_comma:name="ctrl+,";break;case XK_f:name="ctrl+f";break;
        case XK_q:name="ctrl+q";break;case XK_Right:name="ctrl+right";break;
        case XK_Left:name="ctrl+left";break;
        }
    }else if(key->state&Mod1Mask){
        if(sym==XK_Left)name="alt+left";else if(sym==XK_Right)name="alt+right";else return;
    }else switch(sym){
        case XF86XK_AudioPause:host_event("pause",NULL);return;
        /* Linux maps most physical Play/Pause keys to XF86AudioPlay. */
        case XF86XK_AudioPlay:host_event("toggle",NULL);return;
        case XF86XK_AudioNext:host_event("next",NULL);return;
        case XF86XK_AudioPrev:host_event("prev",NULL);return;
        case XF86XK_AudioStop:mp.stopped=1;host_event("stop",NULL);return;
        case XK_Escape:name="esc";break;case XK_BackSpace:name="backspace";break;
        case XK_Return:case XK_KP_Enter:name="return";break;case XK_space:name="space";break;
        case XK_Left:name="left";break;case XK_Right:name="right";break;
        case XK_Up:name="up";break;case XK_Down:name="down";break;
        case XK_Tab:name="tab";break;case XK_ISO_Left_Tab:name="shift-tab";break;
        case XK_F11:name="f11";break;case XK_Home:name="home";break;
        case XK_End:name="end";break;case XK_Delete:name="delete";break;
        case XK_Page_Up:name="pageup";break;case XK_Page_Down:name="pagedown";break;
        default:{if(n>0&&((unsigned char)buf[0])>=32){host_event("text",buf);}return;}
    }
    if(name)host_event("key",name);
}
static void on_client(XClientMessageEvent *e){
    long *m=e->data.l;
    if(e->message_type==show_app){present_window();return;}
    if(e->message_type==enter){
        source=(Window)m[0];accept_uri=0;
        if(m[1]&1){
            Atom type=0;int format=0;unsigned long count=0,left=0;unsigned char *p=NULL;
            if(XGetWindowProperty(d,source,atom("XdndTypeList"),0,256,False,XA_ATOM,&type,&format,&count,&left,&p)==Success&&p&&format==32){
                for(unsigned long i=0;i<count;i++)if(((Atom*)p)[i]==uri)accept_uri=1;
            }
            if(p)XFree(p);
        }else for(int i=2;i<5;i++)if((Atom)m[i]==uri)accept_uri=1;
    }else if(e->message_type==position&&source&&(Window)m[0]==source){
        client(source,source,status,win,accept_uri,0,0,accept_uri?move_action:0,NoEventMask);
    }else if(e->message_type==drop&&source&&(Window)m[0]==source){
        if(accept_uri)XConvertSelection(d,selection,uri,prop,win,m[2]);
        else client(source,source,finished,win,0,0,0,0,NoEventMask);
    }else if((Atom)m[0]==del&&e->message_type==atom("WM_PROTOCOLS"))host_event("close",NULL);
}
static void on_selection(XSelectionEvent *s){
    int ok=0;
    if(s->property==prop){
        Atom type=0;int fmt=0;unsigned long count=0,left=0;unsigned char *p=NULL;
        if(XGetWindowProperty(d,win,prop,0,16384,True,AnyPropertyType,&type,&fmt,&count,&left,&p)==Success&&fmt==8&&!left&&p&&count){
            if(s->selection==selection&&type==uri&&accept_uri)ok=accept_file((char*)p);
            if(s->selection==clip&&type==utf8)host_event("paste",(char*)p);
        }
        if(p)XFree(p);
    }
    if(s->selection==selection&&source){
        client(source,source,finished,win,ok,ok?move_action:0,0,0,NoEventMask);
        source=0;accept_uri=0;
    }
}
static void on_req(XSelectionRequestEvent *s){
    XEvent out={0};out.xselection.type=SelectionNotify;out.xselection.display=d;
    out.xselection.requestor=s->requestor;out.xselection.selection=s->selection;
    out.xselection.time=s->time;out.xselection.target=s->target;
    Atom p=s->property?s->property:s->target;
    if(s->selection==clip&&clip_text){
        if(s->target==targets){
            Atom types[]={targets,utf8};
            XChangeProperty(d,s->requestor,p,XA_ATOM,32,PropModeReplace,(unsigned char*)types,2);
            out.xselection.property=p;
        }else if(s->target==utf8){
            XChangeProperty(d,s->requestor,p,utf8,8,PropModeReplace,(unsigned char*)clip_text,(int)strlen(clip_text));
            out.xselection.property=p;
        }
    }
    XSendEvent(d,s->requestor,False,NoEventMask,&out);
}
void os_pump(unsigned wait_ms){
    struct pollfd media=mp_poll(&wait_ms);
    if(!XPending(d)&&wait_ms&&!quiting){
        struct pollfd fds[]={{ConnectionNumber(d),POLLIN,0},{pipes[0],POLLIN,0},{pick_pipe,POLLIN|POLLHUP,0},media};
        int n=poll(fds,4,(int)wait_ms);
        if(n>0&&fds[1].revents){char buf[128];while(read(pipes[0],buf,sizeof buf)>0){}}
        if(n>0&&fds[2].revents)folder_read();
    }
    mp_pump();
    if(quiting){quiting=0;host_event("quit",NULL);}
    for(int count=0;count<128&&XPending(d);count++){
        XEvent e;XNextEvent(d,&e);if(XFilterEvent(&e,None))continue;
        switch(e.type){
        case ConfigureNotify:host_size(e.xconfigure.width,e.xconfigure.height,density);break;
        case Expose:if(!e.xexpose.count)host_paint();break;
        case FocusIn:if(ctx)XSetICFocus(ctx);break;
        case FocusOut:if(ctx)XUnsetICFocus(ctx);break;
        case MapNotify:host_hidden(0);break;
        case UnmapNotify:host_hidden(1);break;
        case MotionNotify:host_pointer(M_MOVE,e.xmotion.x,e.xmotion.y,0);break;
        case LeaveNotify:host_pointer(M_LEAVE,-1,-1,0);break;
        case ButtonPress:{
            unsigned b=e.xbutton.button;
            if(b==1||b==3||b==4||b==5)host_pointer(b==1?M_DOWN:b==3?M_RIGHT:M_SCROLL,e.xbutton.x,e.xbutton.y,b==4?-1:1);
            if(b==8||b==9)host_event("key",b==8?"alt+left":"alt+right");
            break;}
        case ButtonRelease:if(e.xbutton.button==1)host_pointer(M_UP,e.xbutton.x,e.xbutton.y,0);break;
        case ClientMessage:on_client(&e.xclient);break;
        case KeyPress:key_down(&e.xkey);break;
        case SelectionNotify:on_selection(&e.xselection);break;
        case SelectionRequest:on_req(&e.xselectionrequest);break;
        case SelectionClear:if(e.xselectionclear.selection==clip){free(clip_text);clip_text=NULL;}break;
        }
    }
    int status_code;pid_t done;
    while((done=waitpid(-1,&status_code,WNOHANG))>0){
        if(done==pick_pid)pick_pid=0;
    }
}
static void state(int how,const char *a,const char *b){
    client(root,win,atom("_NET_WM_STATE"),how,atom(a),b?atom(b):0,1,0,SubstructureNotifyMask|SubstructureRedirectMask);
    XFlush(d);
}
int os_command(const char *cmd,const char *s){
    if(mp_command(cmd,s))return 1;
    if(equal(cmd,"title"))title(s);
    else if(equal(cmd,"paste"))XConvertSelection(d,clip,utf8,prop,win,CurrentTime);
    else if(equal(cmd,"copy")){
        free(clip_text);clip_text=copy_string(s);XSetSelectionOwner(d,clip,win,CurrentTime);
    }else if(equal(cmd,"folder"))return folder(s);
    else if(equal(cmd,"open")||equal(cmd,"reveal")){
        char *av[]={"xdg-open",(char*)s,NULL};
        return (*s=='/'||!strncmp(s,"https://",8))&&spawn_app(av,-1)>0;
    }else if(equal(cmd,"restore"))present_window();
    else if(equal(cmd,"tray")||equal(cmd,"minimize"))XIconifyWindow(d,win,screen);
    else if(equal(cmd,"maximize"))state(2,"_NET_WM_STATE_MAXIMIZED_HORZ","_NET_WM_STATE_MAXIMIZED_VERT");
    else if(equal(cmd,"fullscreen"))state(1,"_NET_WM_STATE_FULLSCREEN",NULL);
    else if(equal(cmd,"windowed"))state(0,"_NET_WM_STATE_FULLSCREEN",NULL);
    else if(equal(cmd,"mini")||equal(cmd,"normal")){
        static int old_w,old_h;int mini=equal(cmd,"mini");
        if(mini){old_w=px_w;old_h=px_h;}
        state(0,"_NET_WM_STATE_FULLSCREEN",NULL);
        state(0,"_NET_WM_STATE_MAXIMIZED_HORZ","_NET_WM_STATE_MAXIMIZED_VERT");
        state(mini,"_NET_WM_STATE_ABOVE",NULL);
        minsize(mini?370:900,mini?108:600);
        XResizeWindow(d,win,mini?px(480):hi(old_w,px(900)),mini?px(120):hi(old_h,px(600)));
    }else return 0;
    XFlush(d);return 1;
}
void os_destroy(void){
    mp_done();
    shared_done();
    if(pick_pipe>=0)close(pick_pipe);
    if(pick_pid>0)kill(pick_pid,SIGTERM);
    if(img){img->data=NULL;XDestroyImage(img);}
    if(ctx)XDestroyIC(ctx);
    if(im)XCloseIM(im);
    if(gc)XFreeGC(d,gc);
    if(win)XDestroyWindow(d,win);
    if(d)XCloseDisplay(d);
    /* XShmQueryExtension installs a libXext close-display callback. Keep
     * that library mapped until XCloseDisplay finishes, even if the server
     * refused the first shared segment. */
    if(shm.lib){dlclose(shm.lib);shm.lib=NULL;}
    for(int i=0;i<2;i++)if(pipes[i]>=0)close(pipes[i]);
    if(lock_fd>=0)close(lock_fd);
    free(clip_text);
}
