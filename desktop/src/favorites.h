/* Local likes are independent of settings and cloud account data. A tap
 * appends one complete UTF-8 line. Blood occasionally compacts the file.
 * The file is private to this local profile, never part of a diagnostic. */
#define STAR_LIMIT (16u*1024u*1024u)
static char stars_path[PATH_CAP];
static size_t stars_size;
static int stars_blocked;
static void load_stars(void){
    if(!join_name(stars_path,sizeof stars_path,data_dir,"favorites-v1.tsv"))goto bad;
    errno=0;
    size_t n=0;
    char *raw=(char*)read_limit(stars_path,STAR_LIMIT,&n);
    if(!raw){
        if(errno==ENOENT)return;
        goto bad;
    }
    if(n<5||memcmp(raw,"BLD1\n",5)||memchr(raw,0,n)){free(raw);goto bad;}
    /* A killed writer can leave one incomplete append. Never turn its
     * prefix into a different filename when the next record arrives. */
    if(raw[n-1]!='\n'){
        while(n&&raw[n-1]!='\n')--n;
        if(!n||!atomic_private(stars_path,raw,n)){free(raw);goto bad;}
        raw[n]=0;
    }
    stars_size=n;
    post_event("savedStars",raw);return;
bad:
    stars_blocked=1;
    host_event("starsError",NULL);
}
static int write_stars(const char *data,size_t len,int append){
    if(stars_blocked||!*stars_path||len>STAR_LIMIT||len<4||data[len-1]!='\n')return 0;
    if(!append){
        if(len<5||memcmp(data,"BLD1\n",5)||!atomic_private(stars_path,data,len))return 0;
        stars_size=len;return 1;
    }
    if(stars_size<5||len>PATH_CAP+3||len>STAR_LIMIT-stars_size||
       (data[0]!='+'&&data[0]!='-')||data[1]!='\t'||memchr(data+2,'\n',len-3))return 0;
    int ok=0;
#ifdef _WIN32
    wchar_t *path=wide(stars_path);
    if(!path)return 0;
    HANDLE h=CreateFileW(path,FILE_APPEND_DATA|GENERIC_READ,FILE_SHARE_READ,NULL,OPEN_EXISTING,
        FILE_FLAG_OPEN_REPARSE_POINT,NULL);
    free(path);
    if(h==INVALID_HANDLE_VALUE)return 0;
    BY_HANDLE_FILE_INFORMATION info;
    DWORD count=0;
    if(GetFileInformationByHandle(h,&info)&&!(info.dwFileAttributes&FILE_ATTRIBUTE_REPARSE_POINT)
        &&info.nNumberOfLinks==1&&!info.nFileSizeHigh&&info.nFileSizeLow==stars_size)
        ok=WriteFile(h,data,(DWORD)len,&count,NULL)&&count==len;
    if(!CloseHandle(h))ok=0;
#else
    int fd=open(stars_path,O_WRONLY|O_APPEND|O_CLOEXEC|O_NOFOLLOW|O_NONBLOCK);
    if(fd<0)return 0;
    struct stat info;
    if(!fstat(fd,&info)&&S_ISREG(info.st_mode)&&info.st_nlink==1&&info.st_size==(off_t)stars_size){
        ssize_t wrote;
        do{wrote=write(fd,data,len);}while(wrote<0&&errno==EINTR);
        ok=wrote==(ssize_t)len;
    }
    if(close(fd))ok=0;
#endif
    if(ok)stars_size+=len;
    else stars_blocked=1;
    return ok;
}
