/* Synthetic files in the private directory owned by saved-library.sh.
 * Exercise the same native publication and append paths as the player. */
#include <assert.h>
#ifndef _WIN32
#include <dirent.h>
#endif
#ifdef NDEBUG
#error This test needs assertions
#endif
#include "host.c"
#include "bld_stream.h"
static BldService *transfer;
static unsigned stop_on,checks;
int interrupted(const BldService *s){(void)s;return stop_on && ++checks>=stop_on;}
uint64_t os_ticks(void){return 900013;}
#include "downloads.h"

static void no_partial(void){
#ifdef _WIN32
    WIN32_FIND_DATAW entry;
    HANDLE h=FindFirstFileW(L"Music\\BLD\\*.part",&entry);
    assert(h==INVALID_HANDLE_VALUE && GetLastError()==ERROR_FILE_NOT_FOUND);
#else
    DIR *d=opendir("Music/BLD");
    assert(d);
    struct dirent *e;
    while((e=readdir(d)))assert(!strstr(e->d_name,".part"));
    assert(!closedir(d));
#endif
}
static void check_exports(void){
    char name[240],path[PATH_CAP];
    assert(saved_name(name,"123","../声 / Песня <путь> \xe2\x80\xae",".flac"));
    assert(equal(name,"声 Песня путь [123].flac"));
    assert(saved_name(name,"123","CON.mp3",".mp3")&&equal(name,"_CON.mp3 [123].mp3"));
    assert(saved_name(name,"a_b-2","lpt9 .song",".flac")&&name[0]=='_');
    assert(saved_name(name,"2","...//?",".mp3")&&equal(name,"BLD [2].mp3"));
    assert(!saved_name(name,"../../invalid","song",".flac"));
    assert(!saved_name(name,"1","song",".exe"));
    assert(!saved_name(name,"1","\xed\xa0\x80",".flac"));
    assert(!saved_name(name,"1","\xf0\x9f",".flac"));
    char title[401]={0};
    for(size_t i=0;i<100;++i)memcpy(title+i*4,"🎼",4);
    assert(saved_name(name,"a",title,".flac"));
    assert(!strcmp(name+144," [a].flac"));
    put_string(music_dir,sizeof music_dir,"Music");
    assert(saved_folder(path,0)==BLD_UNAVAILABLE);
    assert(save_track_file(NULL,"1","?")==BLD_INVALID);
    assert(atomic_private("test.flac","",0));
    assert(save_track_file("test.flac","1","?")==BLD_IO);
    unsigned char data[165222];
    for(size_t i=0;i<sizeof data;i++)data[i]=(unsigned char)(i*11);
    assert(atomic_private("test.flac",data,sizeof data));
#ifdef _WIN32
    // Wine can copy the entire file without any progress notifications.
    // Test the callback on its own and then interrupt at the first opportunity
    // after creation of the temporary file, before it could be published.
    LARGE_INTEGER size={0};
    stop_on=2;
    assert(copy_saved_progress(size,size,size,size,1,0,NULL,NULL,NULL)==PROGRESS_CONTINUE);
    assert(copy_saved_progress(size,size,size,size,1,0,NULL,NULL,NULL)==PROGRESS_CANCEL);
    checks=0;
#else
    stop_on=3;  // After the first chunk in the Linux copy loop.
#endif
    assert(save_track_file("test.flac","1","夏")==BLD_CANCELLED);
    no_partial();
    stop_on=0;
    assert(save_track_file("test.flac","1","夏")==BLD_OK);
    assert(save_track_file("test.flac","1","夏")==SAVE_EXISTS);
    const char *song="Music/BLD/夏 [1].flac";
#ifndef _WIN32
    struct stat a,b;
    assert(!stat("test.flac",&a)&&!stat(song,&b));
    assert(a.st_ino!=b.st_ino && !(b.st_mode&077) && b.st_nlink==1);
#endif
    size_t n;
    unsigned char *p=read_limit(song,sizeof data,&n);
    assert(p&&n==sizeof data&&!memcmp(p,data,n));
    free(p);
    FILE *f=utf_open(song,"wb");
    assert(f&&fwrite("edit",1,4,f)==4&&!fclose(f));
    assert(save_track_file("test.flac","1","夏")==SAVE_EXISTS);
    p=read_limit("test.flac",sizeof data,&n);
    assert(p&&n==sizeof data&&!memcmp(p,data,n));
    free(p);
    p=read_limit(song,4,&n);
    assert(p&&n==4&&!memcmp(p,"edit",4));
    free(p);
    no_partial();
#ifndef _WIN32
    assert(!symlink("test.flac","source.flac"));
    assert(save_track_file("source.flac","2","星")==BLD_IO);
    no_partial();
    assert(!rename("Music/BLD","Music/Old")&&!symlink("Old","Music/BLD"));
    assert(save_track_file("test.flac","2","星")==BLD_IO);
    puts("PASS source and directory links rejected");
#endif
    puts("PASS export folder, UTF-8 filenames, exclusive copies, existing edits, interrupted writes");
}
static void check_favorites(void){
    put_string(data_dir,sizeof data_dir,".");
    load_stars();
    assert(!stars_blocked&&stars_size==0&&tail==head);
    assert(write_stars("BLD1\n",5,0));
    const char *line="+\t/Music/風.flac\n";
    for(unsigned i=0;i<12000;i++)assert(write_stars(line,strlen(line),1));
    size_t old=stars_size;
    assert(old==5+12000*strlen(line));
    assert(!write_stars("+\t/abc\nx\n",9,1));
    FILE *f=fopen(stars_path,"ab");
    assert(f&&fwrite("-\t/cut",1,6,f)==6&&!fclose(f));
    load_stars();
    assert(!stars_blocked&&stars_size==old&&tail-head==1);
    struct Message *m=&messages[head++];
    assert(equal(m->type,"savedStars")&&strlen(m->value)==old&&!strcmp(m->value+old-strlen(line),line));
    free(m->value);
    assert(write_stars("BLD1\n+\t/new.mp3\n",16,0));
    assert(write_stars("-\t/new.mp3\n",11,1));
    f=fopen(stars_path,"ab");
    assert(f&&fwrite("other\n",1,6,f)==6&&!fclose(f));
    assert(!write_stars(line,strlen(line),1)&&stars_blocked);
    assert(!write_stars("BLD1\n",5,0));
    size_t n;
    unsigned char *p=read_limit(stars_path,STAR_LIMIT,&n);
    assert(p&&n==33&&!strcmp((char*)p,"BLD1\n+\t/new.mp3\n-\t/new.mp3\nother\n"));
    free(p);
    puts("PASS favorites, append, interrupted tail recovery, compact, concurrent edit protection");
}
int main(void){
    check_exports();check_favorites();
    return 0;
}
