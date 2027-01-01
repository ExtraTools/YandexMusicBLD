/* Filesystem traversal never runs in the window loop. Skip symlinks,
 * reparse points, pipes, control-bearing names and excessive recursion. */
#include "common.h"
#include "pc_audio.h"
#include <stdatomic.h>
#include <ctype.h>
#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#define strcasecmp _stricmp
#else
#include <dirent.h>
#include <sys/stat.h>
#include <strings.h>
#endif

typedef struct {
    char **items;
    size_t count,capacity,bytes;
    int limited;
    int id;
} Paths;
static atomic_int scan_id;
void scan_cancel(void){atomic_fetch_add(&scan_id,1);}
static int accepts(const char *s){
    const char *ext=strrchr(s,'.');
    return ext&&(!strcasecmp(ext,".mp3")||!strcasecmp(ext,".flac")||!strcasecmp(ext,".wav")||!strcasecmp(ext,".ogg")||!strcasecmp(ext,".oga"));
}
static int safe(const char *s){
    for(const unsigned char *p=(const unsigned char*)s;*p;++p)if(*p<32||*p==127)return 0;
    return s[0]!=0;
}
static void remember(Paths *listing,const char *name){
    if(!accepts(name)||!safe(name))return;
    if(listing->count>=50000||listing->bytes+strlen(name)>12*1024*1024){listing->limited=1;return;}
    if(listing->capacity<=listing->count){
        size_t n=listing->capacity*2+128;
        void *mem=realloc(listing->items,n*sizeof *listing->items);
        if(!mem){listing->limited=1;return;}
        listing->items=mem;listing->capacity=n;
    }
    char *copy=copy_string(name);
    if(copy){listing->bytes+=strlen(name)+1;listing->items[listing->count++]=copy;}
}
static char *combined(const char *directory,const char *file){
    size_t cap=strlen(directory)+strlen(file)+2;if(cap>PATH_CAP)return NULL;
    char *result=malloc(cap);
    if(result)join_name(result,cap,directory,file);
    return result;
}
static int collect(Paths *list,const char *path,int depth){
    if(depth>32||list->limited||list->id!=atomic_load(&scan_id))return 0;
#ifdef _WIN32
    int n=MultiByteToWideChar(CP_UTF8,MB_ERR_INVALID_CHARS,path,-1,NULL,0);if(n<2||n+3>PATH_CAP)return 0;
    wchar_t *dir=calloc((size_t)n+3,sizeof *dir);if(!dir)return 0;
    MultiByteToWideChar(CP_UTF8,MB_ERR_INVALID_CHARS,path,-1,dir,n);
    for(wchar_t *c=dir;*c;c++)if(*c==L'/')*c=L'\\';
    DWORD attrs=GetFileAttributesW(dir);
    if(attrs==INVALID_FILE_ATTRIBUTES||(attrs&FILE_ATTRIBUTE_REPARSE_POINT)){free(dir);return 0;}
    if(!(attrs&FILE_ATTRIBUTE_DIRECTORY)){free(dir);remember(list,path);return 1;}
    dir[n-1]=L'\\';dir[n]=L'*';
    WIN32_FIND_DATAW data;
    HANDLE h=FindFirstFileW(dir,&data);free(dir);
    if(h==INVALID_HANDLE_VALUE)return GetLastError()==ERROR_FILE_NOT_FOUND;
    do{
        if(list->limited||list->id!=atomic_load(&scan_id))break;
        if(data.cFileName[0]=='.'||(data.dwFileAttributes&(FILE_ATTRIBUTE_REPARSE_POINT|FILE_ATTRIBUTE_HIDDEN|FILE_ATTRIBUTE_SYSTEM)))continue;
        char leaf[1200];if(!WideCharToMultiByte(CP_UTF8,WC_ERR_INVALID_CHARS,data.cFileName,-1,leaf,sizeof leaf,NULL,NULL))continue;
        char *child=combined(path,leaf);if(!child)continue;
        if(data.dwFileAttributes&FILE_ATTRIBUTE_DIRECTORY)collect(list,child,depth+1);
        else remember(list,child);
        free(child);
    }while(FindNextFileW(h,&data));
    FindClose(h);
#else
    struct stat s;
    if(lstat(path,&s))return 0;
    if(S_ISREG(s.st_mode)){remember(list,path);return 1;}
    if(!S_ISDIR(s.st_mode))return 0;
    DIR *d=opendir(path);if(!d)return 0;
    struct dirent *entry;
    while(!list->limited&&list->id==atomic_load(&scan_id)&&(entry=readdir(d))!=NULL){
        if(entry->d_name[0]=='.'||!safe(entry->d_name))continue;
        char *child=combined(path,entry->d_name);if(!child)continue;
        if(!lstat(child,&s)){
            if(S_ISDIR(s.st_mode))collect(list,child,depth+1);
            else if(S_ISREG(s.st_mode))remember(list,child);
        }
        free(child);
    }
    closedir(d);
#endif
    return 1;
}
static int path_cmp(const void *pa,const void *pb){
    const char *a=*(const char *const*)pa,*b=*(const char *const*)pb;
    int result=strcasecmp(a,b);
    return result?result:strcmp(a,b);
}
static const char *leaf_for(const char *path){
    const char *part=path;
    for(const char *p=path;*p;p++)if(*p=='/'||*p=='\\')part=p+1;
    return part;
}
static void plain(char *text){
    for(unsigned char *p=(unsigned char*)text;*p;++p)if(*p<32||*p==127)*p=' ';
}
char *scan_music(const char *path,int *status){
    *status=12;
    if(!safe(path))return NULL;
    Paths list={0};list.id=atomic_load(&scan_id);
    if(!collect(&list,path,0))return NULL;
    if(list.count>1)qsort(list.items,list.count,sizeof(char*),path_cmp);
    size_t cap=65536,used=0;
    char *out=malloc(cap);if(out)out[0]=0;
    int cancelled=0;
    for(size_t i=0;i<list.count&&out;i++){
        if(list.id!=atomic_load(&scan_id)){cancelled=1;break;}
        const char *s=list.items[i];
        char artist[640]={0},name[640]={0};
        int64_t ms=pc_audio_probe(s,name,sizeof name,artist,sizeof artist,NULL,0,NULL);
        if(ms<0)continue;
        if(!name[0]){
            put_string(name,sizeof name,leaf_for(s));
            char *ext=strrchr(name,'.');if(ext)*ext=0;
            char *sep=strstr(name," - ");
            if(sep&&!artist[0]){
                *sep=0;put_string(artist,sizeof artist,name);
                memmove(name,sep+3,strlen(sep+3)+1);
            }
        }
        plain(name);plain(artist);
        if(!name[0])put_string(name,sizeof name,"Без названия");
        size_t need=used+strlen(s)+strlen(name)+strlen(artist)+48;
        if(need>24*1024*1024){list.limited=1;break;}
        if(need>=cap){
            cap=need+need/2;char *dst=realloc(out,cap);if(!dst){free(out);out=NULL;break;}out=dst;
        }
        int n=snprintf(out+used,cap-used,"%s\t%s\t%s\t%lld\n",s,name,artist,(long long)ms);
        if(n<0||(size_t)n>=cap-used){free(out);out=NULL;break;}used+=(size_t)n;
    }
    for(size_t i=0;i<list.count;i++)free(list.items[i]);
    free(list.items);
    *status=cancelled?1:!out?8:list.limited?7:0;
    return out;
}
unsigned char *read_tile(const char *path,int cover,int side){
    unsigned char *img=NULL;
    if(cover){
        size_t n;unsigned char *b=read_limit(path,MAX_COVER,&n);
        if(b){img=cover_tile(b,n,side);free(b);}
    }else{
        unsigned char *b=malloc(MAX_COVER);if(!b)return NULL;
        int n=0;pc_audio_probe(path,NULL,0,NULL,0,b,MAX_COVER,&n);
        if(n>0)img=cover_tile(b,(size_t)n,side);
        free(b);
        if(!img){
            size_t prefix=(size_t)(leaf_for(path)-path);
            if(prefix>0&&prefix<PATH_CAP-32){
                char *s=copy_bytes(path,strlen(path));
                if(s){s[prefix-1]=0;
                    const char *names[]={"cover.jpg","folder.jpg","cover.png","Folder.jpg","Cover.jpg","front.jpg",
                        "cover.webp","folder.webp","cover.jpeg","folder.png","Folder.png","front.png","Cover.png"};
                    for(size_t i=0;i<sizeof names/sizeof *names&&!img;i++){
                        char *p=combined(s,names[i]);
                        if(p){img=read_tile(p,1,side);free(p);}
                    }
                    free(s);
                }
            }
        }
    }
    return img;
}
char *read_lrc(const char *path){
    if(!safe(path)||!accepts(path)||strlen(path)>PATH_CAP-8)return NULL;
    char *s=malloc(strlen(path)+6);if(!s)return NULL;
    strcpy(s,path);strcpy(strrchr(s,'.'),".lrc");
    size_t n=0;char *text=(char*)read_limit(s,512*1024,&n);
    free(s);return text;
}
