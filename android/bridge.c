#include <jni.h>
#include <stdlib.h>
#include "bld.h"
static void fail(JNIEnv *e,const char *s) {
    (*e)->ThrowNew(e,(*e)->FindClass(e,"java/lang/IllegalStateException"),s);
}
#define MAX_MESSAGE (4u * 1024u * 1024u)
static jbyteArray convert(JNIEnv *e,jbyteArray req,const uint8_t *kind,size_t kind_len) {
    jsize n=(*e)->GetArrayLength(e,req);
    if((size_t)n>MAX_MESSAGE){fail(e,"Input too large");return NULL;}
    jbyte *src=(*e)->GetByteArrayElements(e,req,NULL);
    if(!src) return NULL;
    jbyteArray answer=NULL;
    // Most catalog projections are much smaller than the source. Reserving
    // input size here avoids parsing a large album twice after an 8 KiB miss.
    size_t cap=kind && n>8192 ? (size_t)n : 8192;
    uint8_t *buf=NULL;
    if(blood_thread_enter()!=0){fail(e,"Blood thread registration");goto end;}
    for(int attempt=0;attempt<2;attempt++){
        buf=malloc(cap);
        if(!buf){fail(e,"Out of memory");break;}
        uint64_t len=kind?bld_catalog(kind,kind_len,(const uint8_t*)src,n,buf,cap)
                         :bld_dispatch((const uint8_t*)src,n,buf,cap);
        if(blood_last_trap_code()){fail(e,"Blood exception");break;}
        if(len>MAX_MESSAGE){fail(e,"Output too large");break;}
        if(len>cap){
            if(attempt){fail(e,"Unstable output size");break;}
            free(buf);buf=NULL;cap=len;continue;
        }
        answer=(*e)->NewByteArray(e,(jsize)len);
        if(answer && len) (*e)->SetByteArrayRegion(e,answer,0,(jsize)len,(jbyte*)buf);
        break;
    }
    blood_thread_leave();
end:
    free(buf);
    (*e)->ReleaseByteArrayElements(e,req,src,JNI_ABORT);
    return answer;
}

JNIEXPORT jbyteArray JNICALL Java_app_local_yandexmusicbld_Core_dispatch(JNIEnv *e,jclass cls,jbyteArray req) {
    return convert(e,req,NULL,0);
}

JNIEXPORT jbyteArray JNICALL Java_app_local_yandexmusicbld_Core_catalog(JNIEnv *e,jclass cls,jbyteArray key,jbyteArray req) {
    jsize n=(*e)->GetArrayLength(e,key);
    uint8_t kind[64];
    if(n<=0 || (size_t)n>sizeof(kind)){fail(e,"Invalid catalog type");return NULL;}
    (*e)->GetByteArrayRegion(e,key,0,n,(jbyte*)kind);
    if((*e)->ExceptionCheck(e)) return NULL;
    return convert(e,req,kind,n);
}

// The array is freshly allocated and private to this operation. Write indices
// into the caller's buffer, then release it before the VM receives the result.
JNIEXPORT jlongArray JNICALL Java_app_local_yandexmusicbld_Core_order(JNIEnv *e,jclass cls,jint count,jint first,jlong seed) {
    if(count<0 || count>150000 || first<0 || first>count){fail(e,"Invalid queue size");return NULL;}
    jlongArray a=(*e)->NewLongArray(e,count);
    if(!a || count==0)return a;
    jlong *slots=(*e)->GetLongArrayElements(e,a,NULL);
    if(!slots)return NULL;
    int success=0;
    if(blood_thread_enter()==0){
        uint64_t n=bld_order((uint64_t)seed,(uint64_t)first,(uint64_t *)slots,(size_t)count);
        success=n==(uint64_t)count&&!blood_last_trap_code();
        blood_thread_leave();
    }
    (*e)->ReleaseLongArrayElements(e,a,slots,success?0:JNI_ABORT);
    if(!success){fail(e,"Playback order");return NULL;}
    return a;
}
