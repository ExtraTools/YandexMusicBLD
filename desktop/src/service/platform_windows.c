#ifdef _WIN32
#define WIN32_LEAN_AND_MEAN
#define NOMINMAX
#include "internal.h"
#define SECURITY_WIN32
#include <winsock2.h>
#include <ws2tcpip.h>
#include <windows.h>
#include <security.h>
#include <schannel.h>
#include <wincrypt.h>
#include <bcrypt.h>
#include <winhttp.h>
#include <dpapi.h>
#include <shellapi.h>
#include <io.h>
#include <fcntl.h>
#include <sys/stat.h>
#include <wchar.h>

static wchar_t *wide(const char *text) {
    if(!text)return NULL;
    int n=MultiByteToWideChar(CP_UTF8,MB_ERR_INVALID_CHARS,text,-1,NULL,0);
    if(n<=0) return NULL;
    wchar_t *p=calloc((size_t)n,sizeof *p);
    if(!p) return NULL;
    if(!MultiByteToWideChar(CP_UTF8,MB_ERR_INVALID_CHARS,text,-1,p,n)){free(p);return NULL;}
    return p;
}
uint64_t cache_available(const char *dir){
    wchar_t *path=wide(dir);
    ULARGE_INTEGER available;
    int ok=path&&GetDiskFreeSpaceExW(path,&available,NULL,NULL);
    free(path);
    return ok?available.QuadPart:UINT64_MAX;
}
int random_bytes(uint8_t *dst,size_t n) {
    if(n>UINT32_MAX)return BLD_LIMIT;
    return BCryptGenRandom(NULL,dst,(ULONG)n,BCRYPT_USE_SYSTEM_PREFERRED_RNG)==0?BLD_OK:BLD_STORAGE;
}
int digest_bytes(const char *key,const void *data,size_t n,uint8_t out[32]) {
    BCRYPT_ALG_HANDLE alg=NULL;
    if(n>UINT32_MAX) return BLD_LIMIT;
    if(BCryptOpenAlgorithmProvider(&alg,BCRYPT_SHA256_ALGORITHM,NULL,key?BCRYPT_ALG_HANDLE_HMAC_FLAG:0)!=0)return BLD_RUNTIME;
    NTSTATUS st=BCryptHash(alg,(PUCHAR)key,key?(ULONG)strlen(key):0,(PUCHAR)data,(ULONG)n,out,32);
    BCryptCloseAlgorithmProvider(alg,0);
    return st==0?BLD_OK:BLD_RUNTIME;
}
uint64_t clock_ms(void){return GetTickCount64();}
void sleep_ms(unsigned ms){Sleep(ms);}
FILE *private_create(const char *path) {
    wchar_t *name=wide(path);
    if(!name)return NULL;
    int fd=_wopen(name,_O_WRONLY|_O_BINARY|_O_CREAT|_O_EXCL|_O_NOINHERIT,_S_IREAD|_S_IWRITE);
    free(name);
    if(fd<0) return NULL;
    FILE *f=_fdopen(fd,"wb");
    if(!f)_close(fd);
    return f;
}
FILE *private_open(const char *path) {
    wchar_t *name=wide(path);
    if(!name)return NULL;
    DWORD attr=GetFileAttributesW(name);
    if(attr!=INVALID_FILE_ATTRIBUTES && (attr&(FILE_ATTRIBUTE_REPARSE_POINT|FILE_ATTRIBUTE_DIRECTORY))) {
        free(name);errno=EACCES;return NULL;
    }
    FILE *f=_wfopen(name,L"rb");
    free(name);return f;
}
int remove_file(const char *path) {
    wchar_t *name=wide(path);
    if(!name)return BLD_INVALID;
    int ok=DeleteFileW(name)||GetLastError()==ERROR_FILE_NOT_FOUND;
    free(name);return ok?BLD_OK:BLD_IO;
}
int commit_file(const char *tmp,const char *path) {
    wchar_t *a=wide(tmp),*b=wide(path);
    int ok=a&&b&&MoveFileExW(a,b,MOVEFILE_REPLACE_EXISTING|MOVEFILE_WRITE_THROUGH);
    free(a);free(b);return ok?BLD_OK:BLD_IO;
}
int bld_open_device(void) {
    INT_PTR rc=(INT_PTR)ShellExecuteW(NULL,L"open",L"https://ya.ru/device",NULL,NULL,SW_SHOWNORMAL);
    return rc>32?BLD_OK:BLD_UNAVAILABLE;
}
int platform_init(BldService *s){(void)s;return BLD_OK;}
void platform_done(BldService *s){(void)s;}
void platform_reset(BldService *s){(void)s;}
void platform_cancel(BldService *s){(void)s;}

#ifndef BLD_TEST
static int vault_path(BldService *s,const char *ref,BldText *out) {
    return format(out,"%s\\blood-%s.dpapi",s->data_dir,ref);
}
static DATA_BLOB entropy(const char *ref) {
    DATA_BLOB b={(DWORD)strlen(ref),(BYTE*)ref};
    return b;
}
int vault_write(BldService *s,const char *ref,const char *text) {
    int rc;
    DATA_BLOB in={(DWORD)strlen(text),(BYTE*)text},out={0},salt=entropy(ref);
    BldText path={0};
    TRY(vault_path(s,ref,&path));
    if(!CryptProtectData(&in,L"BLD", &salt,NULL,NULL,CRYPTPROTECT_UI_FORBIDDEN,&out)) {rc=BLD_STORAGE;goto done;}
    rc=file_put(path.data,out.pbData,out.cbData);
done:
    if(out.pbData)LocalFree(out.pbData);
    bld_free(&path);return rc;
}
int vault_read(BldService *s,const char *ref,BldText *result) {
    int rc;
    BldText path={0},data={0};
    DATA_BLOB in={0},out={0},salt=entropy(ref);
    TRY(vault_path(s,ref,&path));
    if(file_get(path.data,65536,&data)){rc=BLD_STORAGE;goto done;}
    in.pbData=(BYTE*)data.data;in.cbData=(DWORD)data.len;
    if(!CryptUnprotectData(&in,NULL,&salt,NULL,NULL,CRYPTPROTECT_UI_FORBIDDEN,&out)){rc=BLD_STORAGE;goto done;}
    rc=append(result,out.pbData,out.cbData);
done:
    if(out.pbData){SecureZeroMemory(out.pbData,out.cbData);LocalFree(out.pbData);}
    bld_free(&path);erase(&data);return rc;
}
int vault_delete(BldService *s,const char *ref){
    BldText p={0};
    int rc=vault_path(s,ref,&p);
    if(!rc)rc=remove_file(p.data);
    bld_free(&p);return rc;
}

/* A paired VPS uses a self-signed end certificate. Keep this transport
 * separate from WinHTTP. Authenticate the leaf before sending any HTTP
 * bytes, never borrow a proxy, auth session, client certificate or cookie
 * jar. Only two fixed public resources on the embedded origin are supported. */
#pragma comment(lib,"secur32.lib")
#pragma comment(lib,"ws2_32.lib")
typedef struct {
    BldService *service;
    SOCKET fd;
    uint64_t deadline;
    CredHandle cred;
    CtxtHandle ctx;
    DWORD used;
    unsigned char wire[65536],plain[65536];
    char header[16384];
    size_t written,expected;
} MirrorTLS;

static int mirror_peer(PCCERT_CONTEXT leaf,const char *host) {
    BYTE der[16384],addr[16],usage[2]={0};
    DWORD size=sizeof der;
    if(!leaf || !CryptStringToBinaryA(svc_anchor,0,CRYPT_STRING_BASE64HEADER,der,&size,NULL,NULL) ||
       leaf->cbCertEncoded!=size || memcmp(der,leaf->pbCertEncoded,size))return 0;
    CERT_INFO *info=leaf->pCertInfo;
    if(CertVerifyTimeValidity(NULL,info) ||
       !CertCompareCertificateName(X509_ASN_ENCODING,&info->Issuer,&info->Subject) ||
       !CryptVerifyCertificateSignatureEx(0,X509_ASN_ENCODING,CRYPT_VERIFY_CERT_SIGN_SUBJECT_CERT,
           (void*)leaf,CRYPT_VERIFY_CERT_SIGN_ISSUER_CERT,(void*)leaf,0,NULL) ||
       !CertGetIntendedKeyUsage(X509_ASN_ENCODING,info,usage,sizeof usage) ||
       !(usage[0]&CERT_DIGITAL_SIGNATURE_KEY_USAGE) || (usage[0]&CERT_KEY_CERT_SIGN_KEY_USAGE))return 0;
    const char *ids[]={szOID_BASIC_CONSTRAINTS2,szOID_ENHANCED_KEY_USAGE,szOID_SUBJECT_ALT_NAME2};
    const char *types[]={X509_BASIC_CONSTRAINTS2,X509_ENHANCED_KEY_USAGE,X509_ALTERNATE_NAME};
    void *decoded[3]={0};
    DWORD n=0;
    int valid=0;
    for(int i=0;i<3;i++){
        CERT_EXTENSION *e=CertFindExtension(ids[i],info->cExtension,info->rgExtension);
        if(!e || !CryptDecodeObjectEx(X509_ASN_ENCODING,types[i],e->Value.pbData,e->Value.cbData,
            CRYPT_DECODE_ALLOC_FLAG,NULL,&decoded[i],&n))goto done;
    }
    if(((CERT_BASIC_CONSTRAINTS2_INFO*)decoded[0])->fCA)goto done;
    CERT_ENHKEY_USAGE *eku=decoded[1];
    int server=0;
    for(DWORD i=0;i<eku->cUsageIdentifier;i++)
        if(IS(eku->rgpszUsageIdentifier[i],szOID_PKIX_KP_SERVER_AUTH))server=1;
    if(!server)goto done;
    int bytes=InetPtonA(AF_INET,host,addr)==1?4:InetPtonA(AF_INET6,host,addr)==1?16:0;
    CERT_ALT_NAME_INFO *sans=decoded[2];
    for(DWORD i=0;i<sans->cAltEntry;i++){
        CERT_ALT_NAME_ENTRY *san=&sans->rgAltEntry[i];
        if(bytes && san->dwAltNameChoice==CERT_ALT_NAME_IP_ADDRESS &&
           san->IPAddress.cbData==(DWORD)bytes && !memcmp(san->IPAddress.pbData,addr,bytes))valid=1;
        if(!bytes && san->dwAltNameChoice==CERT_ALT_NAME_DNS_NAME){
            wchar_t name[254];
            if(MultiByteToWideChar(CP_UTF8,MB_ERR_INVALID_CHARS,host,-1,name,COUNT(name)) &&
               CompareStringOrdinal(name,-1,san->pwszDNSName,-1,TRUE)==CSTR_EQUAL)valid=1;
        }
    }
done:
    for(int i=0;i<3;i++)if(decoded[i])LocalFree(decoded[i]);
    return valid;
}
static int mirror_wait(MirrorTLS *t,int writing){
    while(!interrupted(t->service)&&clock_ms()<t->deadline){
        fd_set fds,errors;FD_ZERO(&fds);FD_SET(t->fd,&fds);errors=fds;
        struct timeval tv={0,150000};
        int n=select(0,writing?NULL:&fds,writing?&fds:NULL,&errors,&tv);
        if(n)return n>0 && FD_ISSET(t->fd,&fds) && !FD_ISSET(t->fd,&errors);
    }
    return 0;
}
static int mirror_connect(MirrorTLS *t,const char *host,const char *port){
    struct addrinfo hints={0},*list=NULL;
    hints.ai_family=AF_UNSPEC;hints.ai_socktype=SOCK_STREAM;hints.ai_protocol=IPPROTO_TCP;
    if(getaddrinfo(host,port,&hints,&list)!=0)return 0;
    for(struct addrinfo *p=list;p && !interrupted(t->service) && clock_ms()<t->deadline;p=p->ai_next){
        t->fd=socket(p->ai_family,p->ai_socktype,p->ai_protocol);
        if(t->fd==INVALID_SOCKET)continue;
        u_long on=1;
        if(ioctlsocket(t->fd,FIONBIO,&on)==0){
            int r=connect(t->fd,p->ai_addr,(int)p->ai_addrlen);
            if(!r||(WSAGetLastError()==WSAEWOULDBLOCK && mirror_wait(t,1)))break;
        }
        closesocket(t->fd);t->fd=INVALID_SOCKET;
    }
    freeaddrinfo(list);
    return t->fd!=INVALID_SOCKET;
}
static int mirror_send(MirrorTLS *t,const void *data,DWORD size){
    const char *p=data;
    while(size){
        if(!mirror_wait(t,1))return 0;
        int n=send(t->fd,p,(int)size,0);
        if(n<=0)return 0;
        p+=n;size-=(DWORD)n;
    }
    return 1;
}
static int mirror_read(MirrorTLS *t){
    if(t->used>=sizeof t->wire||!mirror_wait(t,0))return 0;
    int n=recv(t->fd,(char*)t->wire+t->used,(int)(sizeof t->wire-t->used),0);
    if(n<=0)return 0;
    t->used+=(DWORD)n;
    return 1;
}
static void mirror_keep(MirrorTLS *t,SecBuffer *extra){
    DWORD n=extra->BufferType==SECBUFFER_EXTRA?extra->cbBuffer:0;
    if(n)memmove(t->wire,t->wire+t->used-n,n);
    t->used=n;
}
static int mirror_handshake(MirrorTLS *t,const char *host){
    SCHANNEL_CRED creds={0};
    creds.dwVersion=SCHANNEL_CRED_VERSION;
    creds.grbitEnabledProtocols=SP_PROT_TLS1_2_CLIENT;
    creds.dwFlags=SCH_CRED_MANUAL_CRED_VALIDATION|SCH_CRED_NO_DEFAULT_CREDS|SCH_USE_STRONG_CRYPTO;
    TimeStamp expiry;
    if(AcquireCredentialsHandleA(NULL,UNISP_NAME_A,SECPKG_CRED_OUTBOUND,NULL,&creds,NULL,NULL,&t->cred,&expiry)!=SEC_E_OK)return 0;
    DWORD flags=ISC_REQ_MANUAL_CRED_VALIDATION|ISC_REQ_ALLOCATE_MEMORY|ISC_REQ_STREAM|
        ISC_REQ_CONFIDENTIALITY|ISC_REQ_SEQUENCE_DETECT|ISC_REQ_REPLAY_DETECT,attrs=0;
    for(int first=1;;first=0){
        SecBuffer in[2]={{t->used,SECBUFFER_TOKEN,t->wire},{0,SECBUFFER_EMPTY,NULL}};
        SecBuffer token={0,SECBUFFER_TOKEN,NULL};
        SecBufferDesc input={SECBUFFER_VERSION,2,in},output={SECBUFFER_VERSION,1,&token};
        SECURITY_STATUS rc=InitializeSecurityContextA(&t->cred,first?NULL:&t->ctx,(char*)host,
            flags,0,SECURITY_NATIVE_DREP,first?NULL:&input,0,&t->ctx,&output,&attrs,&expiry);
        int ok=rc==SEC_E_OK || rc==SEC_I_CONTINUE_NEEDED || rc==SEC_E_INCOMPLETE_MESSAGE;
        if(ok && token.cbBuffer)ok=mirror_send(t,token.pvBuffer,token.cbBuffer);
        if(token.pvBuffer)FreeContextBuffer(token.pvBuffer);
        if(!ok||interrupted(t->service)||clock_ms()>=t->deadline)return 0;
        if(rc!=SEC_E_INCOMPLETE_MESSAGE)mirror_keep(t,&in[1]);
        if(rc==SEC_E_OK)break;
        if((!t->used||rc==SEC_E_INCOMPLETE_MESSAGE)&&!mirror_read(t))return 0;
    }
    PCCERT_CONTEXT remote=NULL;
    if(QueryContextAttributesA(&t->ctx,SECPKG_ATTR_REMOTE_CERT_CONTEXT,&remote)!=SEC_E_OK||!remote)return 0;
    int verified=mirror_peer(remote,host);
    CertFreeCertificateContext(remote);
    return verified;
}
static int mirror_records(MirrorTLS *t,const SecPkgContext_StreamSizes *sz,const unsigned char *data,size_t length){
    size_t cap=sizeof t->plain-sz->cbHeader-sz->cbTrailer;
    if(cap>sz->cbMaximumMessage)cap=sz->cbMaximumMessage;
    if(!cap)return 0;
    while(length){
        ULONG n=(ULONG)(length<cap?length:cap);
        memcpy(t->plain+sz->cbHeader,data,n);
        SecBuffer fields[4]={{sz->cbHeader,SECBUFFER_STREAM_HEADER,t->plain},
            {n,SECBUFFER_DATA,t->plain+sz->cbHeader},
            {sz->cbTrailer,SECBUFFER_STREAM_TRAILER,t->plain+sz->cbHeader+n},{0,SECBUFFER_EMPTY,NULL}};
        SecBufferDesc message={SECBUFFER_VERSION,4,fields};
        if(EncryptMessage(&t->ctx,0,&message,0)!=SEC_E_OK)return 0;
        for(int i=0;i<3;i++)if(!mirror_send(t,fields[i].pvBuffer,fields[i].cbBuffer))return 0;
        data+=n;length-=n;
    }
    return 1;
}
static int mirror_request(MirrorTLS *t,const HttpRequest *req){
    SecPkgContext_StreamSizes sizes;
    if(QueryContextAttributesA(&t->ctx,SECPKG_ATTR_STREAM_SIZES,&sizes)!=SEC_E_OK||
       sizes.cbHeader>16384 || sizes.cbTrailer>16384)return 0;
    char headers[1024];
    const char *path=req->url+strlen(svc_mirror);
    int post=req->audience==REPORT;
    int n=post?snprintf(headers,sizeof headers,
        "POST %s HTTP/1.1\r\nHost: %s\r\nContent-Type: application/gzip\r\nX-BLD-Version: 0.2.1.1-windows-22\r\n"
        "Content-Length: %lu\r\nAccept-Encoding: identity\r\nConnection: close\r\n\r\n",path,svc_mirror+8,(unsigned long)req->upload_len):
        snprintf(headers,sizeof headers,"GET %s HTTP/1.1\r\nHost: %s\r\nAccept-Encoding: identity\r\nConnection: close\r\n\r\n",path,svc_mirror+8);
    if(n<=0||(size_t)n>=sizeof headers||!mirror_records(t,&sizes,(const unsigned char*)headers,(size_t)n))return 0;
    return !post||mirror_records(t,&sizes,req->upload,req->upload_len);
}
/* Paired HTTPS only. Require a known Content-Length. No redirects,
 * compression, authentication challenges or transfer coding. */
static int mirror_headers(MirrorTLS *t,size_t max,Audience audience){
    int watch=audience==WATCH,report=audience==REPORT;
    if(strncmp(t->header,"HTTP/1.1 ",9)&&strncmp(t->header,"HTTP/1.0 ",9))return 0;
    const char *status=t->header+9;
    if(watch&&!strncmp(status,"404 ",4))return 404;
    if((watch||report)&&!strncmp(status,"429 ",4))return 429;
    int empty=watch&&!strncmp(status,"204 ",4);
    if(!empty&&strncmp(status,report?"201 ":"200 ",4))return 0;
    int length=0,json=0;
    char *start=strstr(t->header,"\r\n")+2;
    while(*start!='\r'){
        char *end=strstr(start,"\r\n");if(!end)return 0;
        *end=0;
        char *value=strchr(start,':');
        if(!value||value==start)return 0;
        *value++=0;
        for(char *p=start;*p;p++)if(*p<33||*p>126)return 0;
        while(*value==' '||*value=='\t')value++;
        if(!_stricmp(start,"Content-Length")){
            if(length++||!*value)return 0;
            for(;*value;value++){
                if(*value<'0'||*value>'9')return 0;
                t->expected=t->expected*10+(size_t)(*value-'0');
                if(t->expected>max)return 0;
            }
            if(empty!=(t->expected==0))return 0;
        }else if(watch&&!empty&&!_stricmp(start,"Content-Type")){
            if(json++||_strnicmp(value,"application/json",16)||(value[16]&&value[16]!=';'))return 0;
        }else if(!_stricmp(start,"Transfer-Encoding")||
            (!_stricmp(start,"Content-Encoding")&&_stricmp(value,"identity")))return 0;
        start=end+2;
    }
    if(empty)return 204;
    return t->expected&&(!watch||json)?(report?201:200):0;
}
static int mirror_response(MirrorTLS *t,const HttpRequest *req,HttpResult *res){
    while(!interrupted(t->service)&&clock_ms()<t->deadline){
        if(!t->used&&!mirror_read(t))return BLD_NETWORK;
        SecBuffer in[4]={{t->used,SECBUFFER_DATA,t->wire}};
        SecBufferDesc message={SECBUFFER_VERSION,4,in};
        SECURITY_STATUS status=DecryptMessage(&t->ctx,&message,0,NULL);
        if(status==SEC_E_INCOMPLETE_MESSAGE){
            if(!mirror_read(t))return BLD_NETWORK;
            continue;
        }
        if(status!=SEC_E_OK)return BLD_NETWORK; /* includes renegotiation */
        SecBuffer extra={0};
        for(int i=0;i<4;i++){
            if(in[i].BufferType==SECBUFFER_EXTRA)extra=in[i];
            if(in[i].BufferType!=SECBUFFER_DATA)continue;
            const char *data=in[i].pvBuffer;
            DWORD length=in[i].cbBuffer;
            while(length && !t->expected){
                if(!*data||t->written==sizeof t->header-1)return BLD_HTTP;
                t->header[t->written++]=*data++;length--;
                if(t->written>=4&&!memcmp(t->header+t->written-4,"\r\n\r\n",4)){
                    res->code=mirror_headers(t,req->max,req->audience);
                    if(!res->code)return BLD_HTTP;
                    if(res->code!=200&&res->code!=201)return res->code==204&&length?BLD_HTTP:BLD_OK;
                }
            }
            if(length){
                if(length>t->expected-res->received)return BLD_HTTP;
                int rc=recv_bytes(req,res,data,length);
                if(rc)return rc;
            }
        }
        if(t->expected&&res->received==t->expected)return BLD_OK;
        mirror_keep(t,&extra);
    }
    return BLD_TIMEOUT;
}
static int paired_http(BldService *s,const HttpRequest *req,HttpResult *res){
    if((req->audience!=MIRROR&&req->audience!=WATCH&&req->audience!=REPORT)||!allowed_url(req->audience,req->url)||req->body||req->token||
       req->device||req->client||req->sink||req->json||!req->max||req->max>MAX_BODY||
       !*svc_anchor||strncmp(svc_mirror,"https://",8))return BLD_INVALID;
    const char *start=svc_mirror+8,*end=start,*port="443";
    if(*start=='['){
        end=strchr(++start,']');if(!end)return BLD_INVALID;
    }else end=start+strcspn(start,":");
    if(end<=start || end-start>253)return BLD_INVALID;
    char host[254]={0};memcpy(host,start,(size_t)(end-start));
    if(*end==']')end++;
    if(*end==':'){port=end+1;if(!digits(port,5)||!atoi(port)||atoi(port)>65535)return BLD_INVALID;}
    else if(*end)return BLD_INVALID;
    for(const char *p=host;*p;++p)if(!isalnum((unsigned char)*p)&&!strchr(".-:",*p))return BLD_INVALID;
    WSADATA wsa;
    if(WSAStartup(MAKEWORD(2,2),&wsa))return BLD_NETWORK;
    int rc=BLD_NETWORK;
    MirrorTLS *t=calloc(1,sizeof *t);
    if(!t){WSACleanup();return BLD_MEMORY;}
    t->fd=INVALID_SOCKET;t->service=s;t->deadline=clock_ms()+4500;
    SecInvalidateHandle(&t->cred);SecInvalidateHandle(&t->ctx);
    if(mirror_connect(t,host,port)&&mirror_handshake(t,host)){
        t->deadline=clock_ms()+(req->audience==WATCH?32000:req->audience==REPORT?30000:6500);
        if(mirror_request(t,req))rc=mirror_response(t,req,res);
    }
    if(interrupted(s))rc=BLD_CANCELLED;
    else if(rc && clock_ms()>=t->deadline)rc=BLD_TIMEOUT;
    if(SecIsValidHandle(&t->ctx))DeleteSecurityContext(&t->ctx);
    if(SecIsValidHandle(&t->cred))FreeCredentialsHandle(&t->cred);
    if(t->fd!=INVALID_SOCKET)closesocket(t->fd);
    wipe(t,sizeof *t);free(t);WSACleanup();
    return rc;
}

static int redirect_location(HINTERNET request,HttpResult *out) {
    DWORD size=0;
    WinHttpQueryHeaders(request,WINHTTP_QUERY_LOCATION,NULL,NULL,&size,NULL);
    if(size<2||size>32770)return BLD_HTTP;
    wchar_t *value=calloc(1,size+sizeof(wchar_t));
    if(!value)return BLD_MEMORY;
    int rc=BLD_HTTP;
    if(WinHttpQueryHeaders(request,WINHTTP_QUERY_LOCATION,NULL,value,&size,NULL)){
        int length=WideCharToMultiByte(CP_UTF8,WC_ERR_INVALID_CHARS,value,-1,NULL,0,NULL,NULL);
        if(length>1&&length<16385){
            out->location.data=malloc((size_t)length);
            if(!out->location.data)rc=BLD_MEMORY;
            else if(WideCharToMultiByte(CP_UTF8,WC_ERR_INVALID_CHARS,value,-1,out->location.data,length,NULL,NULL)){
                out->location.len=(size_t)length-1;rc=BLD_OK;
            }
        }
    }
    free(value);return rc;
}
/* One request owner (the network worker) and at most one outstanding
 * operation. The callback never touches the service, UI, file or stack.
 * The request retains its buffers through HANDLE_CLOSING, which WinHTTP
 * documents as its final notification, even after CloseHandle returns. */
typedef struct {
    volatile LONG refs;
    HANDLE completed;
    DWORD status,error,read;
    wchar_t *headers;
    char *body;
    size_t body_len;
    unsigned char chunk[32768];
} HttpPending;

static void pending_release(HttpPending *p){
    if(!p||InterlockedDecrement(&p->refs))return;
    if(p->completed)CloseHandle(p->completed);
    if(p->headers){wipe(p->headers,wcslen(p->headers)*sizeof *p->headers);free(p->headers);}
    if(p->body){wipe(p->body,p->body_len);free(p->body);}
    wipe(p,sizeof *p);free(p);
}
static void CALLBACK pending_callback(HINTERNET request,DWORD_PTR context,DWORD status,
                                      LPVOID info,DWORD size){
    (void)request;
    HttpPending *p=(HttpPending *)context;
    if(!p)return;
    if(status==WINHTTP_CALLBACK_STATUS_HANDLE_CLOSING){
        pending_release(p);
        return;
    }
    if(status!=WINHTTP_CALLBACK_STATUS_REQUEST_ERROR&&
       status!=WINHTTP_CALLBACK_STATUS_SENDREQUEST_COMPLETE&&
       status!=WINHTTP_CALLBACK_STATUS_HEADERS_AVAILABLE&&
       status!=WINHTTP_CALLBACK_STATUS_READ_COMPLETE)return;
    /* The worker can close the handle as soon as the event is signalled. */
    InterlockedIncrement(&p->refs);
    p->status=status;
    p->read=status==WINHTTP_CALLBACK_STATUS_READ_COMPLETE?size:0;
    p->error=status==WINHTTP_CALLBACK_STATUS_REQUEST_ERROR && info && size>=sizeof(WINHTTP_ASYNC_RESULT)
        ? ((WINHTTP_ASYNC_RESULT *)info)->dwError:0;
    SetEvent(p->completed);
    pending_release(p);
}
static int pending_error(DWORD error){
    return error==ERROR_WINHTTP_TIMEOUT?BLD_TIMEOUT:BLD_NETWORK;
}
static int pending_wait(BldService *s,HttpPending *p,DWORD expect,uint64_t limit){
    while(!interrupted(s)){
        uint64_t now=clock_ms();
        if(now>=limit)return BLD_TIMEOUT;
        DWORD wait=WaitForSingleObject(p->completed,(DWORD)(limit-now>40?40:limit-now));
        if(wait==WAIT_TIMEOUT)continue;
        if(wait!=WAIT_OBJECT_0)return BLD_NETWORK;
        if(interrupted(s))return BLD_CANCELLED;
        return p->status==expect?BLD_OK:pending_error(p->error);
    }
    return BLD_CANCELLED;
}
static uint64_t pending_limit(uint64_t deadline,int audio){
    uint64_t idle=clock_ms()+12000;
    return audio&&idle<deadline?idle:deadline;
}
/* request must belong to a WINHTTP_FLAG_ASYNC session. The caller closes
 * the handle, including on setup failure and interrupted operations. */
static int exchange_http(BldService *s,HINTERNET request,const HttpRequest *req,
                         HttpResult *res,const char *headers,uint64_t deadline){
    if(interrupted(s))return BLD_CANCELLED;
    int rc=BLD_NETWORK;
    int audio=req->audience==AUDIO;
    HttpPending *p=calloc(1,sizeof *p);
    if(!p)return BLD_MEMORY;
    p->refs=1;
    p->completed=CreateEventW(NULL,FALSE,FALSE,NULL);
    if(!p->completed)goto done;
    if(headers&&!(p->headers=wide(headers))){rc=BLD_FORMAT;goto done;}
    /* A cancelled POST may outlive the caller's payload. */
    if(req->body){
        p->body_len=strlen(req->body);
        if(p->body_len>UINT32_MAX){rc=BLD_LIMIT;goto done;}
        p->body=malloc(p->body_len+1);
        if(!p->body){rc=BLD_MEMORY;goto done;}
        memcpy(p->body,req->body,p->body_len+1);
    }
    DWORD_PTR context=(DWORD_PTR)p;
    if(!WinHttpSetOption(request,WINHTTP_OPTION_CONTEXT_VALUE,&context,sizeof context))goto done;
    DWORD flags=WINHTTP_CALLBACK_FLAG_HANDLES|WINHTTP_CALLBACK_FLAG_REQUEST_ERROR|
        WINHTTP_CALLBACK_FLAG_SENDREQUEST_COMPLETE|WINHTTP_CALLBACK_FLAG_HEADERS_AVAILABLE|
        WINHTTP_CALLBACK_FLAG_READ_COMPLETE;
    if(WinHttpSetStatusCallback(request,pending_callback,flags,0)==WINHTTP_INVALID_STATUS_CALLBACK)goto done;
    InterlockedIncrement(&p->refs);
    DWORD length=(DWORD)p->body_len;
    uint64_t limit=pending_limit(deadline,audio);
    if(interrupted(s)){rc=BLD_CANCELLED;goto done;}
    if(!WinHttpSendRequest(request,p->headers,p->headers?(DWORD)-1:0,p->body,length,length,context)){
        rc=pending_error(GetLastError());goto done;
    }
    TRY(pending_wait(s,p,WINHTTP_CALLBACK_STATUS_SENDREQUEST_COMPLETE,limit));
    if(!WinHttpReceiveResponse(request,NULL)){rc=pending_error(GetLastError());goto done;}
    TRY(pending_wait(s,p,WINHTTP_CALLBACK_STATUS_HEADERS_AVAILABLE,limit));
    DWORD status,size=sizeof status;
    if(!WinHttpQueryHeaders(request,WINHTTP_QUERY_STATUS_CODE|WINHTTP_QUERY_FLAG_NUMBER,NULL,&status,&size,NULL)){
        rc=pending_error(GetLastError());goto done;
    }
    res->code=(int)status;
    if(status>=300&&status<400){rc=redirect_location(request,res);goto done;}
    if(status>=400 && !(status==400&&req->audience==AUTH)){rc=BLD_OK;goto done;}
    DWORD expected=0;
    size=sizeof expected;
    int known=WinHttpQueryHeaders(request,WINHTTP_QUERY_CONTENT_LENGTH|WINHTTP_QUERY_FLAG_NUMBER,NULL,&expected,&size,NULL)!=0;
    if(known&&expected>req->max){rc=BLD_LIMIT;goto done;}
    while(!interrupted(s)){
        limit=pending_limit(deadline,audio);
        if(clock_ms()>=limit){rc=BLD_TIMEOUT;break;}
        if(!WinHttpReadData(request,p->chunk,sizeof p->chunk,NULL)){
            rc=pending_error(GetLastError());break;
        }
        TRY(pending_wait(s,p,WINHTTP_CALLBACK_STATUS_READ_COMPLETE,limit));
        DWORD n=p->read;
        if(n>sizeof p->chunk){rc=BLD_NETWORK;break;}
        if(!n){rc=known&&expected!=res->received?BLD_NETWORK:BLD_OK;break;}
        rc=recv_bytes(req,res,p->chunk,n);
        if(rc)break;
    }
done:
    pending_release(p);
    return interrupted(s)?BLD_CANCELLED:rc;
}

int platform_http(BldService *s,const HttpRequest *req,HttpResult *res){
    if(req->audience==REPORT||req->audience==WATCH||(req->audience==MIRROR && *svc_anchor))return paired_http(s,req,res);
    int rc=BLD_NETWORK;
    BldText headers={0};
    wchar_t *url=wide(req->url);
    HINTERNET session=NULL,connect=NULL,request=NULL;
    uint64_t deadline=clock_ms()+(req->audience==AUDIO?3600000:20000);
    if(!url)return BLD_MEMORY;
    wchar_t *path=wcschr(url+8,L'/');
    if(!path)goto done;
    *path=0;
    session=WinHttpOpen(L"YandexMusicBLD/0.2.1.1",WINHTTP_ACCESS_TYPE_AUTOMATIC_PROXY,NULL,NULL,WINHTTP_FLAG_ASYNC);
    if(!session||!WinHttpSetTimeouts(session,5000,7000,8000,req->audience==AUDIO?12000:10000)) goto done;
    INTERNET_PORT port=INTERNET_DEFAULT_HTTPS_PORT;
    if(req->audience==MIRROR) {
        wchar_t *sep=wcschr(url+8,L':');
        if(sep){*sep=0;port=(INTERNET_PORT)wcstoul(sep+1,NULL,10);}
    }
    connect=WinHttpConnect(session,url+8,port,0);
    *path=L'/';
    if(!connect)goto done;
    request=WinHttpOpenRequest(connect,req->body?L"POST":L"GET",path,NULL,NULL,NULL,
        WINHTTP_FLAG_SECURE|WINHTTP_FLAG_ESCAPE_DISABLE);
    if(!request)goto done;
    DWORD disabled=WINHTTP_DISABLE_REDIRECTS|WINHTTP_DISABLE_COOKIES|WINHTTP_DISABLE_AUTHENTICATION;
    if(!WinHttpSetOption(request,WINHTTP_OPTION_DISABLE_FEATURE,&disabled,sizeof disabled)) goto done;
    if(req->audience==MUSIC) {
        TRY(format(&headers,"Authorization: OAuth %s\r\nX-Yandex-Music-Client: %s\r\nAccept-Language: ru\r\n",
            req->token,req->client));
        if(req->device) TRY(format(&headers,"X-Yandex-Music-Device: %s\r\n",req->device));
    }
    if(req->audience==IMAGE)TRY(add(&headers,"Accept: image/jpeg, image/png\r\n"));
    if(req->body) TRY(format(&headers,"Content-Type: %s\r\n",req->json?"application/json":"application/x-www-form-urlencoded"));
    rc=exchange_http(s,request,req,res,headers.len?headers.data:NULL,deadline);
done:
    if(request)WinHttpCloseHandle(request);
    if(connect)WinHttpCloseHandle(connect);
    if(session)WinHttpCloseHandle(session);
    wipe(url,wcslen(url)*sizeof *url);free(url);erase(&headers);
    return interrupted(s)?BLD_CANCELLED:rc;
}
#endif
#endif
