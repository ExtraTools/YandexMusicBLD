#include "internal.h"

static void to_hex(const unsigned char *src,size_t n,char *dst) {
    static const char digits[]="0123456789abcdef";
    for(size_t i=0;i<n;++i){dst[2*i]=digits[src[i]>>4];dst[2*i+1]=digits[src[i]&15];}
    dst[2*n]=0;
}
int hash_hex(const char *text,char out[65]) {
    uint8_t bytes[32];
    int rc=digest_bytes(NULL,text,strlen(text),bytes);
    if(!rc) to_hex(bytes,sizeof bytes,out);
    wipe(bytes,sizeof bytes);
    return rc;
}
int random_hex(char out[33]) {
    uint8_t bytes[16];
    int rc=random_bytes(bytes,sizeof bytes);
    if(!rc) to_hex(bytes,sizeof bytes,out);
    wipe(bytes,sizeof bytes);
    return rc;
}
int data_path(const char *dir,const char *leaf,BldText *out) {
#ifdef _WIN32
    return format(out,"%s\\%s",dir,leaf);
#else
    return format(out,"%s/%s",dir,leaf);
#endif
}
int file_put(const char *path,const void *data,size_t n) {
    char random[33];
    int rc;
    BldText temp={0};
    TRY(random_hex(random));
    TRY(format(&temp,"%s.%s.tmp",path,random));
    FILE *f=private_create(temp.data);
    if(!f){rc=BLD_IO;goto done;}
    size_t written=fwrite(data,1,n,f);
    if(fclose(f)!=0 || written!=n) rc=BLD_IO;
    else rc=commit_file(temp.data,path);
    if(rc) remove_file(temp.data);
done:
    bld_free(&temp);
    return rc;
}
int file_get(const char *path,size_t max,BldText *out) {
    FILE *f=private_open(path);
    if(!f) return errno==ENOENT?BLD_AUTH_REQUIRED:BLD_IO;
    int rc=BLD_OK;
    char *data=malloc(max+1);
    if(!data) {fclose(f);return BLD_MEMORY;}
    size_t n=fread(data,1,max+1,f);
    if(n>max || !n || ferror(f)) rc=BLD_FORMAT;
    fclose(f);
    if(rc){wipe(data,max+1);free(data);}
    else {data[n]=0;out->data=data;out->len=n;}
    return rc;
}

#define SLOT "blood-session-v1.ref"
static int valid_ref(const char *p) {
    return p && strlen(p)==32 && strspn(p,"0123456789abcdef")==32;
}
static int current_ref(BldService *s,BldText *ref) {
    BldText name={0};
    int rc=data_path(s->data_dir,SLOT,&name);
    if(!rc) rc=file_get(name.data,32,ref);
    if(!rc && !valid_ref(ref->data)) rc=BLD_STORAGE;
    bld_free(&name);
    return rc;
}

/* Commit a random reference only after protected storage round-trips.
 * No token, account ID, or password is written to the plain marker. */
int store_save(BldService *s,const Session *in) {
    BldText old={0},text={0},check={0},path={0};
    char ref[33];
    int rc;
    int inserted=0;
    if(interrupted(s)) return BLD_CANCELLED;
    int old_status=current_ref(s,&old);
    TRY(random_hex(ref));
    TRY(format(&text,"1\t%s\t%s\t%s\t%s\t%llu",in->uid,in->device,in->access,in->refresh,
        (unsigned long long)in->expires));
    TRY(data_path(s->data_dir,SLOT,&path));
    TRY(vault_write(s,ref,text.data));
    inserted=1;
    TRY(vault_read(s,ref,&check));
    if(check.len!=text.len || memcmp(text.data,check.data,text.len)!=0){rc=BLD_STORAGE;goto done;}
    if(interrupted(s)){rc=BLD_CANCELLED;goto done;}
    TRY(file_put(path.data,ref,32));
    inserted=0;
    if(!old_status) (void)vault_delete(s,old.data);
done:
    if(inserted) (void)vault_delete(s,ref);
    bld_free(&old);bld_free(&path);erase(&text);erase(&check);
    if(rc && interrupted(s)) return BLD_CANCELLED;
    return rc==BLD_IO ? BLD_STORAGE : rc;
}
int store_load(BldService *s,Session *out) {
    BldText ref={0},text={0};char *v[6];int rc;
    TRY(current_ref(s,&ref));
    TRY(vault_read(s,ref.data,&text));
    if(!text.len || text.len!=strlen(text.data) || split(text.data,v,6)!=6 ||
       !IS(v[0],"1") || !digits(v[1],22) || !valid_ref(v[2]) ||
       !ascii_token(v[3],MAX_KEY) || (*v[4] && !ascii_token(v[4],MAX_KEY)) || !digits(v[5],20)) {
        rc=BLD_STORAGE;goto done;
    }
    strcpy(out->uid,v[1]);strcpy(out->device,v[2]);
    strcpy(out->access,v[3]);strcpy(out->refresh,v[4]);
    out->expires=strtoull(v[5],NULL,10);
done:
    bld_free(&ref);erase(&text);
    return interrupted(s)?BLD_CANCELLED:rc;
}
int store_clear(BldService *s) {
    BldText ref={0},path={0};
    int old=current_ref(s,&ref);
    int rc=data_path(s->data_dir,SLOT,&path);
    if(!rc) rc=remove_file(path.data);
    if(old==BLD_OK && vault_delete(s,ref.data)) rc=BLD_STORAGE;
    bld_free(&ref);bld_free(&path);
    return rc?BLD_STORAGE:BLD_OK;
}
