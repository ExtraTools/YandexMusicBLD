#include "internal.h"

static const char *const audio_types[]={"mp3","flac"};
static const char *const image_types[]={"jpg","png","webp"};
static const char *const *types(int art){return art?image_types:audio_types;}
static int type_count(int art){return art?(int)COUNT(image_types):(int)COUNT(audio_types);}

static const char *media_type(FILE *f,int art){
    unsigned char b[16];
    if(fread(b,1,sizeof b,f)<sizeof b)return NULL;
    if(art) {
        if(b[0]==255&&b[1]==216&&b[2]==255)return "jpg";
        if(!memcmp(b,"\x89PNG\r\n\x1a\n",8)&&!memcmp(b+12,"IHDR",4))return "png";
        if(!memcmp(b,"RIFF",4)&&!memcmp(b+8,"WEBP",4))return "webp";
        return NULL;
    }
    if(!memcmp(b,"fLaC",4))return "flac";
    if(!memcmp(b,"ID3",3)||(b[0]==255&&(b[1]&0xe0)==0xe0&&(b[1]&6)==2))return "mp3";
    return NULL;
}
static int named(const char *p,int art){
    const char *prefix=art?"bld-cover-":"bld-audio-";
    if(strncmp(p,prefix,10)||strspn(p+10,"0123456789abcdef")!=64||p[74]!='.')return 0;
    for(int i=0;i<type_count(art);i++)if(IS(p+75,types(art)[i]))return 1;
    return 0;
}
static void remember_file(BldService *s,const char *name,int art){
    BldText db={0},old={0},list={0};
    int left=art?128:10;
    if(data_path(s->cache_dir,art?"bld-covers-v1":"bld-audio-v1",&db))goto done;
    if(format(&list,"%s\n",name))goto done;
    left--;
    if(!file_get(db.data,32768,&old)){
        char *p=old.data;
        while(p&&*p){
            char *end=strchr(p,'\n');
            if(end)*end++=0;
            if(named(p,art)&&!IS(p,name)){
                if(left>0){
                    if(format(&list,"%s\n",p))goto done;
                    left--;
                } else {
                    BldText path={0};
                    if(!data_path(s->cache_dir,p,&path)) (void)remove_file(path.data);
                    bld_free(&path);
                }
            }
            p=end;
        }
    }
    (void)file_put(db.data,list.data,list.len);
done:
    bld_free(&old);bld_free(&list);bld_free(&db);
}
static int find_file(BldService *s,int art,const char *hash,BldText *out){
    for(int i=0;i<type_count(art);i++){
        const char *ext=types(art)[i];
        char name[96];
        snprintf(name,sizeof name,"bld-%s-%s.%s",art?"cover":"audio",hash,ext);
        int rc=data_path(s->cache_dir,name,out);
        if(rc)return rc;
        FILE *f=private_open(out->data);
        if(f) {
            const char *actual=media_type(f,art);
            fclose(f);
            if(actual&&IS(ext,actual)){remember_file(s,name,art);return BLD_OK;}
        }
        bld_free(out);
    }
    return BLD_UNAVAILABLE;
}
static int download(BldService *s,const char *url,const char *hash,int art,BldText *out,const BldProgress *progress) {
    char random[33],name[96];
    BldText tmp={0};int rc,staged=0;
    FILE *f=NULL;
    TRY(random_hex(random));
    snprintf(name,sizeof name,"bld-%s.part",random);
    TRY(data_path(s->cache_dir,name,&tmp));
    f=private_create(tmp.data);
    if(!f){rc=BLD_IO;goto done;}
    staged=1;
    HttpRequest req={.audience=art?IMAGE:AUDIO,.url=url,.max=art?MAX_ART:MAX_MEDIA,.sink=f,.progress=progress};
    TRY(request(s,req,NULL));
    int closed=fclose(f);f=NULL;
    if(closed){rc=BLD_IO;goto done;}
    f=private_open(tmp.data);
    if(!f){rc=BLD_IO;goto done;}
    const char *ext=media_type(f,art);
    fclose(f);f=NULL;
    if(!ext){rc=BLD_FORMAT;goto done;}
    snprintf(name,sizeof name,"bld-%s-%s.%s",art?"cover":"audio",hash,ext);
    TRY(data_path(s->cache_dir,name,out));
    if(interrupted(s)){rc=BLD_CANCELLED;goto done;}
    TRY(commit_file(tmp.data,out->data));staged=0;
    remember_file(s,name,art);
done:
    if(f)fclose(f);
    if(staged)(void)remove_file(tmp.data);
    if(progress)progress->finish(progress->user,rc==BLD_OK);
    if(rc)bld_free(out);
    bld_free(&tmp);
    return rc;
}
int bld_cover(BldService *s,const char *link,BldText *out){
    int rc=start(s,out);
    if(rc||!out||!ascii_token(link,4096))return rc?rc:BLD_INVALID;
    BldText url={0};
    char hash[65];
    if(!strncmp(link,"//",2)) link+=2;
    if(strncmp(link,"https://",8))TRY(add(&url,"https://"));
    const char *mark=strstr(link,"%%");
    if(mark){TRY(append(&url,link,(size_t)(mark-link)));TRY(add(&url,"400x400"));link=mark+2;}
    TRY(add(&url,link));
    if(!allowed_url(IMAGE,url.data)){rc=BLD_INVALID;goto done;}
    TRY(hash_hex(url.data,hash));
    rc=find_file(s,1,hash,out);
    if(rc==BLD_UNAVAILABLE)rc=download(s,url.data,hash,1,out,NULL);
done:
    bld_free(&url);return rc;
}

int bld_media_scope(const BldService *s,char scope[65]){
    scope[0]=0;
    if(!s||!*s->auth.access||!*s->auth.uid)return BLD_AUTH_REQUIRED;
    return hash_hex(s->auth.uid,scope);
}
int bld_resolve_audio(BldService *s,const char *id,const char *quality,BldText *out){
    int rc=start(s,out);
    if(rc)return rc;
    if(!out||!ascii_token(id,64)||!ascii_token(quality,32))return BLD_INVALID;
    if(!*s->auth.access||!*s->auth.uid)return BLD_AUTH_REQUIRED;
    return project(s,"request","stream",id,quality,"stream",out);
}
static int resolve(BldService *s,const BldProgress *p,const char *id,const char *quality,BldText *out){
    if(interrupted(s))return BLD_CANCELLED;
    int rc=p&&p->resolve?p->resolve(p->user,id,quality,out):project(s,"request","stream",id,quality,"stream",out);
    return interrupted(s)?BLD_CANCELLED:rc;
}
int bld_cache(BldService *s,const char *id,const char *quality,BldText *out){
    return bld_cache_progress(s,id,quality,out,NULL);
}
int bld_cache_progress(BldService *s,const char *id,const char *quality,BldText *out,
                       const BldProgress *progress){
    if(progress&&(!progress->append||!progress->finish))return BLD_INVALID;
    int rc=start(s,out);
    if(rc||!out||!ascii_token(id,64))return rc?rc:BLD_INVALID;
    if(!quality||!*quality||IS(quality,"auto"))quality="high";
    if(!IS(quality,"low")&&!IS(quality,"normal")&&!IS(quality,"high")&&!IS(quality,"lossless"))return BLD_INVALID;
    char local[65],hash[65]={0};
    const char *scope=NULL;
    if(progress&&progress->resolve){
        scope=progress->scope;
        if(!scope||strlen(scope)!=64)return BLD_AUTH_REQUIRED;
    }else{
        rc=bld_media_scope(s,local);
        if(rc)return rc;
        scope=local;
    }
    BldText key={0},order={0},stream={0};
    TRY(format(&key,"%s/%s/%s",scope,id,quality));
    TRY(hash_hex(key.data,hash));
    rc=find_file(s,0,hash,out);
    if(rc!=BLD_UNAVAILABLE)goto done;
    const BldField f[]={{"op","quality"},{"quality",quality}};
    TRY(bld_service_call(f,COUNT(f),&order));
    char *choice=order.data;
    rc=BLD_UNAVAILABLE;
    while(choice&&*choice){
        char *next=strchr(choice,',');
        if(next)*next++=0;
        erase(&stream);
        const char *mp3=IS(choice,"high")?"save-high":IS(choice,"low")?"save-low":"save-normal";
        rc=resolve(s,progress,id,choice,&stream);
        if(!rc){
            char *v[3];
            if(split(stream.data,v,3)!=3)rc=BLD_UNAVAILABLE;
            else if(IS(v[0],"mp3")||IS(v[0],"flac"))rc=download(s,v[2],hash,0,out,progress);
            else if(IS(v[0],"aac")||IS(v[0],"he-aac")||IS(v[0],"aac-mp4")||IS(v[0],"he-aac-mp4")) {
                erase(&stream);
                rc=resolve(s,progress,id,mp3,&stream);
                if(!rc){
                    if(split(stream.data,v,3)!=3||!IS(v[0],"mp3"))rc=BLD_UNAVAILABLE;
                    else rc=download(s,v[2],hash,0,out,progress);
                }
            } else rc=BLD_UNAVAILABLE;
        }
        if(rc!=BLD_FORMAT&&rc!=BLD_UNAVAILABLE) break;
        choice=next;
    }
done:
    erase(&key);erase(&order);erase(&stream);
    return rc;
}
int bld_lyrics(BldService *s,const char *id,const char *q,BldText *out) {
    BldText url={0};int rc;
    if(*q&&!IS(q,"TEXT")&&!IS(q,"LRC"))return BLD_INVALID;
    TRY(project(s,"pc.read","lyrics",id,IS(q,"LRC")?"LRC":"TEXT","pc.lyrics",&url));
    if(!url.len){rc=BLD_UNAVAILABLE;goto done;}
    HttpRequest req={.audience=LYRICS,.url=url.data,.max=1024u*1024u};
    TRY(request(s,req,out));
    if(!out->len||!checked_utf8((const unsigned char*)out->data,out->len)){
        erase(out);rc=BLD_FORMAT;
    }
done:
    erase(&url);return rc;
}
