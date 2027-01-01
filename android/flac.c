#include <jni.h>
#include "../blood/flac_mp4.h"

/* Store logical end and physical end of each run in a single long.
 * The decoder does a binary search without crossing JNI for each read. */
JNIEXPORT jlongArray JNICALL
Java_app_local_yandexmusicbld_FlacMp4_layout(JNIEnv *env,jclass cls,jbyteArray moov,
                                             jlong start,jlong end,jbyteArray header) {
    (void)cls;
    if (!moov || !header || start<8 || end<=start || end>INT32_MAX ||
        (*env)->GetArrayLength(env,header)!=BLD_FLAC_HEAD) return NULL;
    jsize n=(*env)->GetArrayLength(env,moov);
    if (n<8 || (uint32_t)n>BLD_MOOV_LIMIT) return NULL;
    jbyte *data=(*env)->GetByteArrayElements(env,moov,NULL);
    if (!data) return NULL;
    BldFlacMap map={0};
    int ok=bld_flac_layout(&map,(uint8_t*)data,n,(uint32_t)start,(uint32_t)end);
    (*env)->ReleaseByteArrayElements(env,moov,data,JNI_ABORT);
    if (!ok) return NULL;
    jlongArray result=(*env)->NewLongArray(env,map.count);
    if (result) {
        uint64_t logical=BLD_FLAC_HEAD;
        (*env)->SetByteArrayRegion(env,header,0,BLD_FLAC_HEAD,(const jbyte*)map.head);
        for (uint32_t i=0;i<map.count;) {
            jlong tmp[128];
            uint32_t count=map.count-i;
            if (count>128) count=128;
            for (uint32_t j=0;j<count;j++) {
                BldSpan span=map.spans[i+j];
                logical+=span.size;
                tmp[j]=(jlong)((logical<<32)|(span.offset+span.size));
            }
            if ((*env)->ExceptionCheck(env)) break;
            (*env)->SetLongArrayRegion(env,result,i,count,tmp);
            i+=count;
        }
    }
    free(map.spans);
    return result;
}
