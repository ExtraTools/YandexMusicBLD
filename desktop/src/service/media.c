#include "internal.h"
#include "flac_stream.h"

static const char *const audio_types[]={"flac","mp3"};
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
/* Each cache has one owner (the media or artwork worker). Read its v1
 * manifest once. Never walk the user's library, and never unlink an entry
 * that did not pass the generated basename + private file checks. */
#define MIB (1024u*1024u)
typedef struct { char name[84]; uint64_t bytes; } CachedFile;
typedef struct CacheIndex { CachedFile files[129]; unsigned count; int dirty; } CacheIndex;
static uint64_t cache_size(BldService *s,const char *name){
    BldText path={0};
    uint64_t bytes=0;
    if(!data_path(s->cache_dir,name,&path)){
        FILE *f=private_open(path.data);
        if(f){
            if(!fseek(f,0,SEEK_END)){long n=ftell(f);if(n>0)bytes=(uint64_t)n;}
            fclose(f);
        }
    }
    bld_free(&path);return bytes;
}
static unsigned cache_pos(const CacheIndex *idx,const char *name){
    unsigned i=0;
    while(i<idx->count&&!IS(name,idx->files[i].name))i++;
    return i;
}
static CacheIndex *cache_index(BldService *s,int art,const char *db){
    if(s->index[art])return s->index[art];
    CacheIndex *idx=calloc(1,sizeof *idx);
    if(!idx)return NULL;
    BldText old={0};
    if(!file_get(db,32768,&old)){
        for(char *p=old.data;p&&*p&&idx->count<COUNT(idx->files);){
            char *end=strchr(p,'\n');
            if(end)*end++=0;
            if(named(p,art)&&cache_pos(idx,p)==idx->count){
                uint64_t bytes=cache_size(s,p);
                if(bytes){
                    CachedFile *entry=&idx->files[idx->count++];
                    strcpy(entry->name,p);entry->bytes=bytes;
                }else idx->dirty=1;
            }else idx->dirty=1;
            p=end;
        }
    }
    bld_free(&old);s->index[art]=idx;return idx;
}
int bld_can_preload(const BldService *s){
    return s&&cache_available(s->cache_dir)>=160u*MIB;
}
static void trim_cache(BldService *s,CacheIndex *idx,int art){
    unsigned limit=art?128:10;
    uint64_t total=0,budget=art?48u*MIB:384u*MIB,free_bytes=cache_available(s->cache_dir);
    for(unsigned i=0;i<idx->count;i++)total+=idx->files[i].bytes;
    // Keep the new / just opened item even when disk space is tight.
    for(unsigned scan=idx->count;scan>1&&(idx->count>limit||total>budget||free_bytes<96u*MIB);){
        CachedFile *last=&idx->files[--scan];
        BldText path={0};
        int rc=data_path(s->cache_dir,last->name,&path);
        if(!rc)rc=remove_file(path.data);
        bld_free(&path);
        if(rc)continue; /* Windows can keep a playing stream locked. Try the next oldest. */
        total-=last->bytes;
        if(free_bytes!=UINT64_MAX)free_bytes+=last->bytes;
        idx->count--;idx->dirty=1;
        memmove(last,last+1,(idx->count-scan)*sizeof *last);
    }
}
static void remember_file(BldService *s,const char *name,int art,int replace){
    BldText db={0},list={0};
    if(!named(name,art)||data_path(s->cache_dir,art?"bld-covers-v1":"bld-audio-v1",&db))goto done;
    CacheIndex *idx=cache_index(s,art,db.data);
    if(!idx)goto done;
    unsigned pos=cache_pos(idx,name);
    if(!replace&&pos==0&&idx->count&&!idx->dirty)goto done;
    uint64_t bytes=pos<idx->count&&!replace?idx->files[pos].bytes:cache_size(s,name);
    if(!bytes||pos>=COUNT(idx->files))goto done;
    if(pos==idx->count)idx->count++;
    memmove(idx->files+1,idx->files,sizeof(CachedFile)*pos);
    strcpy(idx->files[0].name,name);idx->files[0].bytes=bytes;
    idx->dirty=1;
    trim_cache(s,idx,art);
    for(unsigned i=0;i<idx->count;i++)if(format(&list,"%s\n",idx->files[i].name))goto done;
    if(!file_put(db.data,list.data,list.len))idx->dirty=0;
done:
    bld_free(&list);bld_free(&db);
}
void bld_touch_audio(BldService *s,const char *path){
    if(!s||!path)return;
    const char *leaf=strrchr(path,'/');
    const char *back=strrchr(path,'\\');
    if(back&&(!leaf||back>leaf))leaf=back;
    if(!leaf||!named(leaf+1,0))return;
    BldText expected={0};
    if(!data_path(s->cache_dir,leaf+1,&expected)&&IS(expected.data,path))remember_file(s,leaf+1,0,0);
    bld_free(&expected);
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
            if(actual&&IS(ext,actual)){remember_file(s,name,art,0);return BLD_OK;}
        }
        bld_free(out);
    }
    return BLD_UNAVAILABLE;
}
static int download(BldService *s,const char *url,const char *hash,int art,BldText *out,const BldProgress *progress,int flac) {
    char random[33],name[96];
    BldText tmp={0};int rc,staged=0;
    FILE *f=NULL;
    FlacWriter writer={.progress=progress};
    uint64_t usable=cache_available(s->cache_dir);
    BldText manifest={0};
    rc=data_path(s->cache_dir,art?"bld-covers-v1":"bld-audio-v1",&manifest);
    if(rc)return rc;
    CacheIndex *idx=cache_index(s,art,manifest.data);
    bld_free(&manifest);
    if(!idx)return BLD_IO;
    if(idx->count==COUNT(idx->files)){
        trim_cache(s,idx,art);
        if(idx->count==COUNT(idx->files))return BLD_IO;
    }
    if(usable<=(art?96u:32u)*MIB)return BLD_IO;
    TRY(random_hex(random));
    snprintf(name,sizeof name,"bld-%s.part",random);
    TRY(data_path(s->cache_dir,name,&tmp));
    f=private_create(tmp.data);
    if(!f){rc=BLD_IO;goto done;}
    staged=1;
    HttpRequest req={.audience=art?IMAGE:AUDIO,.url=url,.max=art?MAX_ART:MAX_MEDIA,.sink=f,.progress=progress};
    if(usable-32u*MIB<req.max)req.max=(size_t)(usable-32u*MIB);
    if(flac){
        writer.file=f;
        req.filter=flac_receive;
        req.filter_state=&writer;
    }
    TRY(request(s,req,NULL));
    int closed=fclose(f);f=NULL;
    if(closed){rc=BLD_IO;goto done;}
    if(flac){
        if(writer.mode==F_TAIL)TRY(flac_tail(s,&writer,tmp.data));
        if(!flac_done(&writer)){rc=BLD_FORMAT;goto done;}
    }
    f=private_open(tmp.data);
    if(!f){rc=BLD_IO;goto done;}
    const char *ext=media_type(f,art);
    fclose(f);f=NULL;
    if(!ext||(!art&&!IS(ext,flac?"flac":"mp3"))){rc=BLD_FORMAT;goto done;}
    snprintf(name,sizeof name,"bld-%s-%s.%s",art?"cover":"audio",hash,ext);
    TRY(data_path(s->cache_dir,name,out));
    if(interrupted(s)){rc=BLD_CANCELLED;goto done;}
    TRY(commit_file(tmp.data,out->data));staged=0;
    remember_file(s,name,art,1);
done:
    free(writer.prefix);
    free(writer.map.spans);
    if(f)fclose(f);
    if(staged)(void)remove_file(tmp.data);
    if(progress)progress->finish(progress->user,rc==BLD_OK);
    if(rc)bld_free(out);
    bld_free(&tmp);
    return rc;
}
/* Only remove generated image entries inside this service's cache. */
void bld_discard_cover(BldService *s,const char *path){
    if(!s||!path)return;
    const char *leaf=strrchr(path,'/');
    const char *back=strrchr(path,'\\');
    if(back&&(!leaf||back>leaf))leaf=back;
    if(!leaf||!named(leaf+1,1))return;
    BldText expected={0};
    if(!data_path(s->cache_dir,leaf+1,&expected)&&IS(expected.data,path))(void)remove_file(path);
    bld_free(&expected);
}
int bld_cover(BldService *s,const char *link,BldText *out){
    int rc=start(s,out);
    if(rc||!out||!ascii_token(link,4096))return rc?rc:BLD_INVALID;
    BldText url={0};
    char hash[65];
    if(!strncmp(link,"http://",7))link+=7; /* always upgrade, still enforce host allowlist */
    if(!strncmp(link,"//",2)) link+=2;
    if(strncmp(link,"https://",8))TRY(add(&url,"https://"));
    const char *mark=strstr(link,"%%");
    if(mark){TRY(append(&url,link,(size_t)(mark-link)));TRY(add(&url,"400x400"));link=mark+2;}
    TRY(add(&url,link));
    if(!allowed_url(IMAGE,url.data)){rc=BLD_INVALID;goto done;}
    TRY(hash_hex(url.data,hash));
    rc=find_file(s,1,hash,out);
    if(rc==BLD_UNAVAILABLE)rc=download(s,url.data,hash,1,out,NULL,0);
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
    BldText key={0},order={0},stream={0},legacy={0};
    const BldField f[]={{"op","quality"},{"quality",quality}};
    TRY(bld_service_call(f,COUNT(f),&order));
    int offline=0;
    char *choice=order.data;
    rc=BLD_UNAVAILABLE;
    while(choice&&*choice){
        char *next=strchr(choice,',');
        if(next)*next++=0;
        erase(&stream);
        erase(&key);
        /* Fallback is cached at the tier that actually supplied it. Versions
         * through build 20 could leave an MP3 under the lossless key. Keep
         * that copy usable without suppressing a fresh FLAC lookup. */
        TRY(format(&key,"%s/%s/%s",scope,id,choice));
        TRY(hash_hex(key.data,hash));
        rc=find_file(s,0,hash,out);
        int lossless=IS(choice,"lossless");
        if(!rc && lossless && out->len>=4 && IS(out->data+out->len-4,".mp3")){
            legacy=*out;*out=(BldText){0};
        }else if(rc!=BLD_UNAVAILABLE)break;
        if(!lossless && legacy.data){*out=legacy;legacy=(BldText){0};rc=BLD_OK;break;}
        /* If the network dropped, only inspect the remaining cache keys. */
        if(offline){rc=offline;choice=next;continue;}
        const char *mp3=IS(choice,"high")?"save-high":IS(choice,"low")?"save-low":"save-normal";
        rc=resolve(s,progress,id,choice,&stream);
        if(!rc){
            char *v[3];
            if(split(stream.data,v,3)!=3)rc=BLD_UNAVAILABLE;
            else if(IS(v[0],"flac")||IS(v[0],"flac-mp4"))rc=download(s,v[2],hash,0,out,progress,1);
            else if(lossless)rc=BLD_UNAVAILABLE;
            else if(IS(v[0],"mp3"))rc=download(s,v[2],hash,0,out,progress,0);
            else if(IS(v[0],"aac")||IS(v[0],"he-aac")||IS(v[0],"aac-mp4")||IS(v[0],"he-aac-mp4")) {
                erase(&stream);
                rc=resolve(s,progress,id,mp3,&stream);
                if(!rc){
                    if(split(stream.data,v,3)!=3||!IS(v[0],"mp3"))rc=BLD_UNAVAILABLE;
                    else rc=download(s,v[2],hash,0,out,progress,0);
                }
            } else rc=BLD_UNAVAILABLE;
        }
        if((rc==BLD_NETWORK||rc==BLD_TIMEOUT)&&IS(quality,"lossless"))offline=rc;
        else if(rc!=BLD_FORMAT&&rc!=BLD_UNAVAILABLE) break;
        choice=next;
    }
done:
    if(legacy.data && (rc==BLD_NETWORK||rc==BLD_TIMEOUT||rc==BLD_UNAVAILABLE||rc==BLD_FORMAT)){
        *out=legacy;legacy=(BldText){0};rc=BLD_OK;
    }
    erase(&legacy);erase(&key);erase(&order);erase(&stream);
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
