/* Private to jobs.c. A user-initiated save promotes only a completed
 * audio file returned by the account-scoped resolver. Never link the public
 * file directly to the cache: editing an export must not alter playback. */
#ifndef BLD_PC_DOWNLOADS_H
#define BLD_PC_DOWNLOADS_H
#ifndef _WIN32
#include <sys/stat.h>
#include <fcntl.h>
#include <unistd.h>
#include <errno.h>
#ifdef __linux__
#include <sys/syscall.h>
#endif
#endif

enum { SAVE_EXISTS=16, SAVE_YIELDED=17 };
static int saved_name(char name[240],const char *track,const char *label,const char *ext){
    if(!track||!label||!ext)return 0;
    size_t n=strlen(track);
    if(!n||n>64||strspn(track,"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789_-")!=n)return 0;
    if(!equal(ext,".flac")&&!equal(ext,".mp3"))return 0;
    size_t m=0;
    const unsigned char *p=(const unsigned char *)label;
    while(*p){
        size_t bytes=*p<128?1:*p<224?2:*p<240?3:4;
        if(m+bytes>146)break;
        if((*p>=128&&*p<194)||*p>244)return 0;
        for(size_t j=1;j<bytes;j++)if((p[j]&0xc0)!=0x80)return 0;
        if((*p==224&&p[1]<160)||(*p==237&&p[1]>=160)||(*p==240&&p[1]<144)||(*p==244&&p[1]>=144))return 0;
        if(bytes==3&&p[0]==0xe2&&((p[1]==0x80&&p[2]>=0xaa&&p[2]<=0xae)||
            (p[1]==0x81&&p[2]>=0xa6&&p[2]<=0xa9))){p+=bytes;continue;}
        if(bytes==1&&(*p<=32||*p==127||strchr("/\\:*?\"<>|",*p))){
            if(m&&name[m-1]!=' ')name[m++]=' ';
        }else if(m||*p!='.'){
            memcpy(name+m,p,bytes);m+=bytes;
        }
        p+=bytes;
    }
    while(m&&(name[m-1]==' '||name[m-1]=='.'))--m;
    if(!m){memcpy(name,"BLD",3);m=3;}
    /* Keep filenames portable even if the display name begins with e.g.
     * "Con." or "AUX.". DOS reserves these stems before an extension. */
    size_t dot=0;
    while(dot<m&&name[dot]!='.')++dot;
    if(dot<m){
        while(dot&&name[dot-1]==' ')--dot;
        if(dot==3||dot==4){
            char stem[5]={0};
            for(size_t i=0;i<dot;i++)stem[i]=name[i]>='a'&&name[i]<='z'?name[i]-32:name[i];
            if(equal(stem,"CON")||equal(stem,"AUX")||equal(stem,"NUL")||equal(stem,"PRN")||
               ((strncmp(stem,"COM",3)==0||strncmp(stem,"LPT",3)==0)&&stem[3]>='1'&&stem[3]<='9')){
                memmove(name+1,name,m);name[0]='_';++m;
            }
        }
    }
    int tail=snprintf(name+m,240-m," [%s]%s",track,ext);
    return tail>0 && (size_t)tail<240-m;
}
#ifdef _WIN32
static DWORD CALLBACK copy_saved_progress(LARGE_INTEGER total,LARGE_INTEGER copied,LARGE_INTEGER size,
    LARGE_INTEGER done,DWORD stream,DWORD reason,HANDLE src,HANDLE dest,LPVOID opaque){
    (void)total;(void)copied;(void)size;(void)done;(void)stream;(void)reason;(void)src;(void)dest;
    return interrupted((const BldService*)opaque)?PROGRESS_CANCEL:PROGRESS_CONTINUE;
}
static wchar_t *save_wide(const char *s){
    int n=MultiByteToWideChar(CP_UTF8,MB_ERR_INVALID_CHARS,s,-1,NULL,0);
    if(n<=0||n>PATH_CAP)return NULL;
    wchar_t *w=malloc((size_t)n*sizeof *w);
    if(!w||!MultiByteToWideChar(CP_UTF8,MB_ERR_INVALID_CHARS,s,-1,w,n)){free(w);return NULL;}
    for(wchar_t *a=w;*a;++a)if(*a=='/')*a='\\';
    return w;
}
static int save_dir(const char *path,int create){
    wchar_t *w=save_wide(path);if(!w)return BLD_IO;
    if(create)CreateDirectoryW(w,NULL);
    DWORD mask=GetFileAttributesW(w),err=GetLastError();free(w);
    if(mask==INVALID_FILE_ATTRIBUTES)return err==ERROR_PATH_NOT_FOUND||err==ERROR_FILE_NOT_FOUND?BLD_UNAVAILABLE:BLD_IO;
    return (mask&FILE_ATTRIBUTE_DIRECTORY)&&!(mask&FILE_ATTRIBUTE_REPARSE_POINT)?BLD_OK:BLD_IO;
}
#else
static int save_dir(const char *path,int create){
    if(create&&mkdir(path,0700)&&errno!=EEXIST)return BLD_IO;
    struct stat s;
    if(lstat(path,&s))return errno==ENOENT?BLD_UNAVAILABLE:BLD_IO;
    return S_ISDIR(s.st_mode)?BLD_OK:BLD_IO;
}
#endif
static int saved_folder(char *folder,int create){
    if(!*music_dir||!join_name(folder,PATH_CAP,music_dir,"BLD"))return BLD_IO;
    if(create&&save_dir(music_dir,1)!=BLD_OK)return BLD_IO;
    return save_dir(folder,create);
}
static int save_track_file(const char *source,const char *track,const char *label){
    const char *ext=source?strrchr(source,'.'):NULL;
    char name[240],folder[PATH_CAP];
    if(!ext||!saved_name(name,track,label,ext))return BLD_INVALID;
    if(interrupted(transfer))return BLD_CANCELLED;
    if(saved_folder(folder,1)!=BLD_OK)return BLD_IO;
    int result=BLD_IO;
#ifdef _WIN32
    char path[PATH_CAP],temp[PATH_CAP],tmp[88];
    snprintf(tmp,sizeof tmp,".bld-%lu-%llu.part",(unsigned long)GetCurrentProcessId(),(unsigned long long)os_ticks());
    if(!join_name(path,sizeof path,folder,name)||!join_name(temp,sizeof temp,folder,tmp))return BLD_IO;
    wchar_t *src=save_wide(source),*part=save_wide(temp),*dest=save_wide(path);
    if(src&&part&&dest){
        WIN32_FILE_ATTRIBUTE_DATA attr;
        if(GetFileAttributesW(dest)!=INVALID_FILE_ATTRIBUTES)result=SAVE_EXISTS;
        else if(GetFileAttributesExW(src,GetFileExInfoStandard,&attr)&&
                !(attr.dwFileAttributes&(FILE_ATTRIBUTE_REPARSE_POINT|FILE_ATTRIBUTE_DIRECTORY))&&
                (attr.nFileSizeHigh||attr.nFileSizeLow)&&
                CopyFileExW(src,part,copy_saved_progress,transfer,NULL,COPY_FILE_FAIL_IF_EXISTS)){
            if(interrupted(transfer))result=BLD_CANCELLED;
            else if(MoveFileExW(part,dest,MOVEFILE_WRITE_THROUGH))result=BLD_OK;
            else if(GetLastError()==ERROR_ALREADY_EXISTS||GetLastError()==ERROR_FILE_EXISTS)result=SAVE_EXISTS;
            if(result!=BLD_OK)DeleteFileW(part);
        }else if(interrupted(transfer))result=BLD_CANCELLED;
    }
    free(src);free(part);free(dest);
#else
    int dir=open(folder,O_RDONLY|O_DIRECTORY|O_NOFOLLOW|O_CLOEXEC);
    if(dir<0)return BLD_IO;
    struct stat info;
    if(!fstatat(dir,name,&info,AT_SYMLINK_NOFOLLOW)){close(dir);return SAVE_EXISTS;}
    int in=open(source,O_RDONLY|O_NOFOLLOW|O_CLOEXEC|O_NONBLOCK);
    if(in<0||fstat(in,&info)||!S_ISREG(info.st_mode)||info.st_size<=0){
        if(in>=0)close(in);
        close(dir);return BLD_IO;
    }
    char tmp[88];
    snprintf(tmp,sizeof tmp,".bld-%ld-%llu.part",(long)getpid(),(unsigned long long)os_ticks());
    int out=openat(dir,tmp,O_CREAT|O_WRONLY|O_EXCL|O_NOFOLLOW|O_CLOEXEC,0600);
    if(out>=0){
        unsigned char buffer[65536];
        off_t total=0;
        while(!interrupted(transfer)){
            ssize_t n=read(in,buffer,sizeof buffer);
            if(n<0&&errno==EINTR)continue;
            if(!n&&total==info.st_size){result=BLD_OK;break;}
            if(n<=0||n>info.st_size-total)break;
            ssize_t i=0;
            while(i<n){
                ssize_t k=write(out,buffer+i,(size_t)(n-i));
                if(k<0&&errno==EINTR)continue;
                if(k<=0)break;
                i+=k;
            }
            if(i!=n)break;
            total+=n;
        }
        if(result==BLD_OK&&fsync(out))result=BLD_IO;
        if(close(out))result=BLD_IO;
        if(interrupted(transfer))result=BLD_CANCELLED;
        if(result==BLD_OK&&linkat(dir,tmp,dir,name,0)){
#ifdef SYS_renameat2
            /* exFAT and FAT support exclusive rename but not hard links. */
            if((errno==EOPNOTSUPP||errno==EPERM||errno==ENOSYS)&&
               !syscall(SYS_renameat2,dir,tmp,dir,name,1u /* RENAME_NOREPLACE */))result=BLD_OK;
            else
#endif
            result=errno==EEXIST?SAVE_EXISTS:BLD_IO;
        }
        unlinkat(dir,tmp,0);
    }
    close(in);close(dir);
#endif
    return result;
}
#endif
