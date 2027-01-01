/* Included once by x11.c. Optional sd-bus client on the existing UI poll loop.
 * Keep the session bus strictly as a remote control. No URL, file, shell or
 * arbitrary UI action can be supplied through this interface. */
#include <dlfcn.h>
#include "pc_audio.h"

#define MP_ROOT "org.mpris.MediaPlayer2"
#define MP_PLAYER MP_ROOT ".Player"
#define MP_PROPS "org.freedesktop.DBus.Properties"
#define MP_PATH "/org/mpris/MediaPlayer2"
#define MP_NAME MP_ROOT ".yamusic_bld"

/* Opaque public sd-bus ABI, dynamically bound so other desktops still start. */
typedef struct sd_bus sd_bus;
typedef struct sd_bus_slot sd_bus_slot;
typedef struct sd_bus_message MpMessage;
typedef struct sd_bus_error MpError;
typedef int (*MpHandler)(MpMessage *,void *,MpError *);
#define MP_API(X) \
 X(int,open_user,(sd_bus **)) \
 X(sd_bus *,close_unref,(sd_bus *)) \
 X(int,request_name_async,(sd_bus *,sd_bus_slot **,const char *,uint64_t,MpHandler,void *)) \
 X(int,add_object,(sd_bus *,sd_bus_slot **,const char *,MpHandler,void *)) \
 X(int,process,(sd_bus *,MpMessage **)) \
 X(int,get_fd,(sd_bus *)) \
 X(int,get_events,(sd_bus *)) \
 X(int,get_timeout,(sd_bus *,uint64_t *)) \
 X(int,send,(sd_bus *,MpMessage *,uint64_t *)) \
 X(int,reply_method_return,(MpMessage *,const char *,...)) \
 X(int,reply_method_errorf,(MpMessage *,const char *,const char *,...)) \
 X(int,message_new_method_return,(MpMessage *,MpMessage **)) \
 X(int,message_new_signal,(sd_bus *,MpMessage **,const char *,const char *,const char *)) \
 X(MpMessage *,message_unref,(MpMessage *)) \
 X(const char *,message_get_interface,(MpMessage *)) \
 X(const char *,message_get_member,(MpMessage *)) \
 X(int,message_get_type,(MpMessage *,uint8_t *)) \
 X(int,message_has_signature,(MpMessage *,const char *)) \
 X(int,message_read,(MpMessage *,const char *,...)) \
 X(int,message_enter_container,(MpMessage *,char,const char *)) \
 X(int,message_append,(MpMessage *,const char *,...)) \
 X(int,message_open_container,(MpMessage *,char,const char *)) \
 X(int,message_close_container,(MpMessage *)) \
 X(int,emit_signal,(sd_bus *,const char *,const char *,const char *,const char *,...))

static struct {
#define MP_DECLARE(result,name,args) result (*name) args;
    MP_API(MP_DECLARE)
#undef MP_DECLARE
    void *lib;
    sd_bus *bus;
    int owned,broken,stopped,volume,changed,seeked,shuffle,loop;
    uint64_t serial;
    int64_t seek_us,last_length;
    const char *last_status;
    char title[1024],artist[1024],track[96];
} mp;

enum { MP_STATUS=1, MP_TRACK=2, MP_VOLUME=4, MP_ORDER=8 };
#define MP_ROOT_FIELDS(X) \
 X(CanQuit,b,0,read) X(CanRaise,b,0,read) X(HasTrackList,b,0,read) \
 X(Identity,s,0,read) X(DesktopEntry,s,0,read) \
 X(SupportedUriSchemes,as,0,read) X(SupportedMimeTypes,as,0,read)
#define MP_PLAYER_FIELDS(X) \
 X(PlaybackStatus,s,MP_STATUS,read) X(Metadata,a{sv},MP_TRACK,read) \
 X(LoopStatus,s,MP_ORDER,readwrite) X(Shuffle,b,MP_ORDER,readwrite) \
 X(Volume,d,MP_VOLUME,readwrite) X(Position,x,0,read) X(Rate,d,0,read) \
 X(MinimumRate,d,0,read) X(MaximumRate,d,0,read) \
 X(CanControl,b,0,read) X(CanPlay,b,0,read) X(CanPause,b,MP_STATUS,read) \
 X(CanSeek,b,MP_STATUS|MP_TRACK,read) X(CanGoNext,b,MP_TRACK,read) X(CanGoPrevious,b,MP_TRACK,read)
#define MP_PROPERTY(k,t,flag,mode) "<property name='" #k "' type='" #t "' access='" #mode "'/>"
#define MP_ARG(t) "<arg type='" t "' direction='in'/>"
#define MP_OUT(t) "<arg type='" t "' direction='out'/>"
#define MP_METHOD(k,s) "<method name='" #k "'>" s "</method>"
static const char mp_xml[] =
    "<node><interface name='org.freedesktop.DBus.Introspectable'>"
    MP_METHOD(Introspect,MP_OUT("s")) "</interface>"
    "<interface name='" MP_PROPS "'>"
    MP_METHOD(Get,MP_ARG("s") MP_ARG("s") MP_OUT("v"))
    MP_METHOD(GetAll,MP_ARG("s") MP_OUT("a{sv}"))
    MP_METHOD(Set,MP_ARG("s") MP_ARG("s") MP_ARG("v"))
    "<signal name='PropertiesChanged'>" MP_OUT("s") MP_OUT("a{sv}") MP_OUT("as") "</signal></interface>"
    "<interface name='" MP_ROOT "'>" MP_METHOD(Quit,"") MP_METHOD(Raise,"")
    MP_ROOT_FIELDS(MP_PROPERTY) "</interface><interface name='" MP_PLAYER "'>"
    MP_METHOD(Play,"") MP_METHOD(Pause,"") MP_METHOD(PlayPause,"") MP_METHOD(Stop,"")
    MP_METHOD(Next,"") MP_METHOD(Previous,"") MP_METHOD(Seek,MP_ARG("x"))
    MP_METHOD(SetPosition,MP_ARG("o") MP_ARG("x"))
    "<signal name='Seeked'>" MP_OUT("x") "</signal>"
    MP_PLAYER_FIELDS(MP_PROPERTY) "</interface></node>";

typedef struct { const char *key,*type; int changed; } MpField;
#define MP_FIELD(k,t,flag,mode) {#k,#t,flag},
static const MpField mp_root_fields[]={MP_ROOT_FIELDS(MP_FIELD){0}};
static const MpField mp_player_fields[]={MP_PLAYER_FIELDS(MP_FIELD){0}};

static int64_t mp_time(int field){
    uint64_t n=audio_read(field);
    return n<=INT64_MAX/1000 ? (int64_t)n*1000 : 0;
}
static const char *mp_status(void){
    int state=pc_audio_state();
    if(state==PC_PLAYING||state==PC_LOADING)return "Playing";
    if(state==PC_PAUSED && !(mp.stopped && !mp_time(1)))return "Paused";
    return "Stopped";
}
static int mp_seekable(void){
    int state=pc_audio_state();
    return mp.track[0] && mp_time(2)>0 && state!=PC_CLOSED && state!=PC_ERROR;
}
static void mp_text(char *dst,size_t cap,const char *s,size_t n){
    if(n>=cap){
        n=cap-1;
        while(n && ((unsigned char)s[n]&192)==128)--n;
    }
    memcpy(dst,s,n);
    dst[n]=0;
}
static void mp_set_track(const char *text){
    const char *split=strchr(text,'\t');
    mp.changed|=MP_TRACK|MP_STATUS;
    mp.seeked=mp.stopped=0;
    mp.track[0]=0;
    if(!split)return;
    mp_text(mp.title,sizeof mp.title,text,(size_t)(split-text));
    mp_text(mp.artist,sizeof mp.artist,split+1,strlen(split+1));
    snprintf(mp.track,sizeof mp.track,MP_PATH "/track/t%llu",(unsigned long long)++mp.serial);
}

static int mp_command(const char *cmd,const char *s){
    if(equal(cmd,"media"))mp_set_track(s);
    else if(equal(cmd,"mediaOrder")){
        int loop=s[0]=='1'?1:s[0]=='2'?2:0;
        int shuffle=*s&&s[1]=='1';
        if(mp.loop!=loop||mp.shuffle!=shuffle){
            mp.loop=loop;mp.shuffle=shuffle;mp.changed|=MP_ORDER;
        }
    }
    else if(equal(cmd,"mediaVolume")){
        /* The host sends an integer percentage. Keep the X11 adapter usable
         * on glibc 2.34 too: atoi under _GNU_SOURCE can import C23 strtol. */
        int n=0;
        if(!*s)return 1;
        for(;*s;++s){
            if(*s<'0'||*s>'9')return 1;
            n=between(n*10+(*s-'0'),0,100);
        }
        if(n!=mp.volume){mp.volume=n;mp.changed|=MP_VOLUME;}
    }else if(equal(cmd,"mediaSeek")){
        mp.seeked=1;
        mp.seek_us=mp_time(1);
        if(mp.seek_us)mp.stopped=0;
    }else return 0;
    return 1;
}

#define MP_TRY(expr) do {int r_=(expr); if(r_<0)return r_;}while(0)
static int mp_value(MpMessage *m,const char *k,const char *type){
    MP_TRY(mp.message_open_container(m,'v',type));
    if(equal(k,"Metadata")){
        MP_TRY(mp.message_open_container(m,'a',"{sv}"));
        if(mp.track[0]){
            MP_TRY(mp.message_append(m,"{sv}","mpris:trackid","o",mp.track));
            MP_TRY(mp.message_append(m,"{sv}","mpris:length","x",mp_time(2)));
            MP_TRY(mp.message_append(m,"{sv}","xesam:title","s",mp.title));
            MP_TRY(mp.message_append(m,"{sv}","xesam:artist","as",1,mp.artist));
        }
        MP_TRY(mp.message_close_container(m));
    }else if(equal(type,"b")){
        int b=1;
        if(equal(k,"HasTrackList"))b=0;
        if(equal(k,"Shuffle"))b=mp.shuffle;
        if(equal(k,"CanSeek"))b=mp_seekable();
        if(equal(k,"CanGoNext")||equal(k,"CanGoPrevious")||equal(k,"CanPause"))b=mp.track[0]!=0;
        MP_TRY(mp.message_append(m,"b",b));
    }else if(equal(type,"s")){
        const char *s=equal(k,"Identity")?"Яндекс Музыка BLD":
            equal(k,"DesktopEntry")?"io.github.ExtraTools.YandexMusicBLD":
            equal(k,"LoopStatus")?(mp.loop==1?"Track":mp.loop==2?"Playlist":"None"):mp_status();
        MP_TRY(mp.message_append(m,"s",s));
    }else if(equal(type,"d")){
        MP_TRY(mp.message_append(m,"d",equal(k,"Volume")?mp.volume/100.0:1.0));
    }else if(equal(type,"x")){
        MP_TRY(mp.message_append(m,"x",mp_time(1)));
    }else{
        MP_TRY(mp.message_append(m,"as",0));
    }
    return mp.message_close_container(m);
}
static int mp_dict(MpMessage *m,const MpField *fields,int changes){
    MP_TRY(mp.message_open_container(m,'a',"{sv}"));
    for(const MpField *f=fields;f->key;f++){
        if(changes && !(changes&f->changed))continue;
        MP_TRY(mp.message_open_container(m,'e',"sv"));
        MP_TRY(mp.message_append(m,"s",f->key));
        MP_TRY(mp_value(m,f->key,f->type));
        MP_TRY(mp.message_close_container(m));
    }
    return mp.message_close_container(m);
}
static int mp_send(MpMessage *out,int status){
    if(status>=0)status=mp.send(mp.bus,out,NULL);
    mp.message_unref(out);
    return status<0?status:1;
}
static int mp_error(MpMessage *m,const char *name){
    return mp.reply_method_errorf(m,name,"%s",name);
}
#define MP_BAD(m) mp_error(m,"org.freedesktop.DBus.Error.InvalidArgs")
static int mp_event(MpMessage *m,const char *cmd,const char *value){
    host_event(cmd,value);
    return mp.reply_method_return(m,"");
}
static int mp_props(MpMessage *m,const char *method){
    int set=equal(method,"Set"),all=equal(method,"GetAll");
    if(!set&&!all&&!equal(method,"Get"))return 0;
    const char *iface,*key=NULL;
    if(mp.message_has_signature(m,set?"ssv":all?"s":"ss")<=0||mp.message_read(m,"s",&iface)<=0)return MP_BAD(m);
    const MpField *fields=equal(iface,MP_PLAYER)?mp_player_fields:equal(iface,MP_ROOT)?mp_root_fields:NULL;
    if(!fields)return mp_error(m,"org.freedesktop.DBus.Error.UnknownInterface");
    const MpField *f=fields;
    if(!all){
        if(mp.message_read(m,"s",&key)<=0)return MP_BAD(m);
        while(f->key && !equal(f->key,key))++f;
        if(!f->key)return mp_error(m,"org.freedesktop.DBus.Error.UnknownProperty");
    }
    if(set){
        if(equal(key,"LoopStatus")){
            const char *v=NULL;
            if(mp.message_enter_container(m,'v',"s")<=0||mp.message_read(m,"s",&v)<=0)return MP_BAD(m);
            if(equal(v,"Track"))return mp_event(m,"setRepeat","one");
            if(equal(v,"Playlist"))return mp_event(m,"setRepeat","all");
            if(equal(v,"None"))return mp_event(m,"setRepeat","off");
            return MP_BAD(m);
        }
        if(equal(key,"Shuffle")){
            int yes=0;
            if(mp.message_enter_container(m,'v',"b")<=0||mp.message_read(m,"b",&yes)<=0)return MP_BAD(m);
            return mp_event(m,"setShuffle",yes?"1":"0");
        }
        double vol;
        if(!equal(key,"Volume"))return mp_error(m,"org.freedesktop.DBus.Error.PropertyReadOnly");
        if(mp.message_enter_container(m,'v',"d")<=0||mp.message_read(m,"d",&vol)<=0||!isfinite(vol))
            return MP_BAD(m);
        int percent=vol<=0?0:vol>=1?100:(int)(vol*100+.5);
        char s[20];snprintf(s,sizeof s,"%d",percent*100);
        return mp_event(m,"volume",s);
    }
    MpMessage *reply=NULL;
    MP_TRY(mp.message_new_method_return(m,&reply));
    return mp_send(reply,all?mp_dict(reply,fields,0):mp_value(reply,f->key,f->type));
}
static int mp_seek(MpMessage *m,int relative){
    int64_t n,limit=mp_time(2);
    const char *id=NULL;
    if(mp.message_has_signature(m,relative?"x":"ox")<=0 ||
       (!relative && mp.message_read(m,"o",&id)<=0)||mp.message_read(m,"x",&n)<=0)return MP_BAD(m);
    if(!mp_seekable()||(!relative && (!equal(id,mp.track)||n<0||n>limit)))
        return mp.reply_method_return(m,"");
    if(relative){
        int64_t pos=mp_time(1);
        if(n>limit-pos)return mp_event(m,"next",NULL);
        n=n < -pos ? 0 : pos+n;
    }
    char s[32];snprintf(s,sizeof s,"%lld",(long long)(n/1000));
    return mp_event(m,"seekMs",s);
}
static int mp_call(MpMessage *m,void *data,MpError *error){
    (void)data;(void)error;
    uint8_t type;
    const char *iface=mp.message_get_interface(m),*method=mp.message_get_member(m);
    if(!mp.owned||!iface||!method||mp.message_get_type(m,&type)<0||type!=1)return 0;
    int empty=mp.message_has_signature(m,"")>0;
    if(equal(iface,"org.freedesktop.DBus.Introspectable")&&equal(method,"Introspect")&&empty)
        return mp.reply_method_return(m,"s",mp_xml);
    if(equal(iface,MP_PROPS))return mp_props(m,method);
    if(equal(iface,MP_ROOT)&&empty){
        if(equal(method,"Quit"))return mp_event(m,"quit",NULL);
        if(equal(method,"Raise")){
            os_command("restore","");
            return mp.reply_method_return(m,"");
        }
    }
    if(!equal(iface,MP_PLAYER))return 0;
    if(equal(method,"Seek"))return mp_seek(m,1);
    if(equal(method,"SetPosition"))return mp_seek(m,0);
    static const char *const mappings[][2]={{"Play","play"},{"Pause","pause"},{"PlayPause","toggle"},
                                             {"Stop","stop"},{"Next","next"},{"Previous","prev"}};
    for(size_t i=0;i<sizeof mappings/sizeof mappings[0];i++){
        if(!equal(method,mappings[i][0]))continue;
        if(!empty)return MP_BAD(m);
        if(equal(method,"Stop"))mp.stopped=1;
        return mp_event(m,mappings[i][1],NULL);
    }
    return 0;
}
static int mp_acquired(MpMessage *m,void *data,MpError *error){
    (void)data;(void)error;
    uint32_t reply;
    if(mp.message_read(m,"u",&reply)>0 && (reply==1||reply==4))mp.owned=1;
    else mp.broken=1;
    return 1;
}
static void mp_done(void){
    if(mp.bus)mp.close_unref(mp.bus);
    if(mp.lib)dlclose(mp.lib);
    memset(&mp,0,sizeof mp);
}
static void mp_init(void){
    const char *address=getenv("DBUS_SESSION_BUS_ADDRESS");
    if(address && (strncmp(address,"unix:",5)||strchr(address,';')))return;
    if(!address && !getenv("XDG_RUNTIME_DIR"))return;
    mp.lib=dlopen("libsystemd.so.0",RTLD_NOW|RTLD_LOCAL);
    if(!mp.lib)return;
#define MP_LOAD(result,name,args) if(!(*(void **)(&mp.name)=dlsym(mp.lib,"sd_bus_" #name)))goto fail;
    MP_API(MP_LOAD)
#undef MP_LOAD
    mp.volume=75;
    mp.changed=MP_VOLUME|MP_TRACK|MP_STATUS;
    if(mp.open_user(&mp.bus)<0 ||
       mp.add_object(mp.bus,NULL,MP_PATH,mp_call,NULL)<0 ||
       mp.request_name_async(mp.bus,NULL,MP_NAME,0,mp_acquired,NULL)<0)goto fail;
    return;
fail:
    mp_done();
}
static void mp_signal(void){
    const char *s=mp_status();
    if(!mp.last_status || !equal(mp.last_status,s)){
        if(equal(s,"Playing"))mp.stopped=0;
        mp.last_status=s;
        mp.changed|=MP_STATUS;
    }
    if(mp_time(2)!=mp.last_length){
        mp.last_length=mp_time(2);
        mp.changed|=MP_TRACK;
    }
    if(mp.changed){
        MpMessage *m=NULL;
        if(mp.message_new_signal(mp.bus,&m,MP_PATH,MP_PROPS,"PropertiesChanged")>=0){
            int rc=mp.message_append(m,"s",MP_PLAYER);
            if(rc>=0)rc=mp_dict(m,mp_player_fields,mp.changed);
            if(rc>=0)rc=mp.message_append(m,"as",0);
            mp_send(m,rc);
        }
        mp.changed=0;
    }
    if(mp.seeked){
        mp.emit_signal(mp.bus,MP_PATH,MP_PLAYER,"Seeked","x",mp.seek_us);
        mp.seeked=0;
    }
}
static struct pollfd mp_poll(unsigned *wait){
    struct pollfd p={-1,0,0};
    if(!mp.bus)return p;
    if(mp.owned)mp_signal();
    int fd=mp.get_fd(mp.bus),events=mp.get_events(mp.bus);
    uint64_t deadline;
    if(fd<0 || events<0 || mp.get_timeout(mp.bus,&deadline)<0){
        mp_done();
        return p;
    }
    if(deadline!=UINT64_MAX){
        uint64_t now=os_ticks(),due=deadline/1000;
        if(due<=now)*wait=0;
        else if(due-now<*wait)*wait=(unsigned)(due-now);
    }
    p.fd=fd;p.events=(short)events;
    return p;
}
static void mp_pump(void){
    if(!mp.bus)return;
    /* Bound bus work even if another local process sends many requests. */
    for(int i=0;i<16;++i){
        int rc=mp.process(mp.bus,NULL);
        if(rc<0||mp.broken){mp_done();break;}
        if(!rc)break;
    }
}
