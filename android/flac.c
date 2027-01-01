#include <jni.h>
#include "../blood/flac_mp4.h"

static void put64(uint8_t *p,uint64_t v) {
    for (int i=7;i>=0;i--) { p[i]=(uint8_t)v; v>>=8; }
}

/* The Android extractor seeks in the logical FLAC stream, not the MP4.
 * Without a SEEKTABLE libFLAC may probe several distant HTTP ranges even
 * though moov already contains every frame's sample count and byte size.
 * Keep at most 4096 points. Never load a media frame to build the index.
 * On an absent/inconsistent time table, keep the original STREAMINFO. */
static uint8_t *seek_header(const BldFlacMap *map,BldAudioIndex index,uint32_t *length) {
    const uint8_t *info=map->head+8;
    if (!index.timescale || index.timescale!=(bld_be32(info+10)>>12)) return NULL;
    BldBox times=bld_child(index.table,"stts"),sz=bld_child(index.table,"stsz");
    uint32_t runs;
    if (!bld_table_count(times,8,&runs) || sz.len<12) return NULL;
    /* stsz entries and the complete byte span were checked by bld_flac_layout. */
    uint32_t fixed=bld_be32(sz.p+4),frames=bld_be32(sz.p+8);
    if (frames<2 || frames>262144) return NULL;
    uint32_t stride=(frames+4095)/4096;
    uint32_t bytes=18*((frames+stride-1)/stride);
    uint8_t *header=malloc(BLD_FLAC_HEAD+4+bytes);
    if (!header) return NULL;
    memcpy(header,map->head,BLD_FLAC_HEAD);
    header[4]=0; /* STREAMINFO is no longer the last metadata block. */
    uint8_t *p=header+BLD_FLAC_HEAD;
    *p++=0x83; *p++=(uint8_t)(bytes>>16); *p++=(uint8_t)(bytes>>8); *p++=(uint8_t)bytes;
    uint32_t i=0,lo=bld_be32(info)>>16,hi=bld_be32(info)&65535u;
    uint64_t total=bld_be64(info+10)&UINT64_C(0xfffffffff),sample=0,offset=0;
    for (uint32_t r=0;r<runs;r++) {
        uint32_t count=bld_be32(times.p+8+r*8),duration=bld_be32(times.p+12+r*8);
        if (!count || count>frames-i || !duration || duration>hi ||
            (duration<lo && (count!=1 || i!=frames-1))) goto bad;
        for (uint32_t j=0;j<count;j++,i++) {
            if (i%stride==0) {
                /* FLAC offsets exclude the metadata and any interleaved tracks. */
                put64(p,sample); put64(p+8,offset);
                p[16]=(uint8_t)(duration>>8); p[17]=(uint8_t)duration; p+=18;
            }
            sample+=duration;
            offset+=fixed?fixed:bld_be32(sz.p+12+i*4);
        }
    }
    if (i!=frames || (total && sample!=total)) goto bad;
    *length=BLD_FLAC_HEAD+4+bytes;
    return header;
bad:
    free(header);
    return NULL;
}

/* Store logical end and physical end of each run in a single long.
 * The decoder does a binary search without crossing JNI for each read. */
JNIEXPORT jlongArray JNICALL
Java_app_local_yandexmusicbld_FlacMp4_layout(JNIEnv *env,jclass cls,jbyteArray moov,
                                             jlong start,jlong end,jobjectArray header) {
    (void)cls;
    if (!moov || !header || start<8 || end<=start || end>INT32_MAX ||
        (*env)->GetArrayLength(env,header)!=1) return NULL;
    jsize n=(*env)->GetArrayLength(env,moov);
    if (n<8 || (uint32_t)n>BLD_MOOV_LIMIT) return NULL;
    jbyte *data=(*env)->GetByteArrayElements(env,moov,NULL);
    if (!data) return NULL;
    BldFlacMap map={0};
    BldAudioIndex index={0};
    int ok=bld_flac_layout(&map,(uint8_t*)data,n,(uint32_t)start,(uint32_t)end,&index);
    uint32_t length=BLD_FLAC_HEAD;
    uint8_t *seek=ok?seek_header(&map,index,&length):NULL;
    (*env)->ReleaseByteArrayElements(env,moov,data,JNI_ABORT);
    if (!ok) return NULL;
    jbyteArray prefix=(*env)->NewByteArray(env,(jsize)length);
    if (prefix) {
        (*env)->SetByteArrayRegion(env,prefix,0,(jsize)length,(const jbyte*)(seek?seek:map.head));
        if (!(*env)->ExceptionCheck(env)) (*env)->SetObjectArrayElement(env,header,0,prefix);
    }
    free(seek);
    jlongArray result=prefix && !(*env)->ExceptionCheck(env)?(*env)->NewLongArray(env,map.count):NULL;
    if (result) {
        uint64_t logical=length;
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
