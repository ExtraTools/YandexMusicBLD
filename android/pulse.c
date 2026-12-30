#include <jni.h>
#include <stdint.h>
#include <string.h>
#include <math.h>

/* The analyser consumes the codec's read-only direct memory before the
 * output slot is released. Only six filter accumulators cross JNI. Never
 * retain the packet address, the player, or a reference to the application. */
static inline float sample(const uint8_t *p, int fp) {
    if (fp) {
        float v;
        memcpy(&v, p, sizeof(v));
        return v;
    }
    int16_t v;
    memcpy(&v, p, sizeof(v));
    return (float)v * (1.f / 32768.f);
}

JNIEXPORT jint JNICALL Java_app_local_yandexmusicbld_PulseSpectrum_filter(
        JNIEnv *env, jclass type, jobject packet, jint start, jint frames,
        jint channels, jint step, jboolean fp, jfloat bass, jfloat air, jfloatArray state) {
    (void)type;
    if (!packet || !state || start < 0 || frames <= 0 || frames > 65536 ||
            channels < 1 || channels > 32 || step < 1 || step > 32 ||
            (*env)->GetArrayLength(env, state) != 6) return 0;
    int bytes = fp ? sizeof(float) : sizeof(int16_t);
    int stride = channels * bytes;
    jlong end = (jlong)start + (jlong)frames * stride;
    if (end > (*env)->GetDirectBufferCapacity(env, packet)) return 0;
    const uint8_t *data = (*env)->GetDirectBufferAddress(env, packet);
    if (!data) return 0;
    jfloat v[6];
    (*env)->GetFloatArrayRegion(env, state, 0, 6, v);
    if ((*env)->ExceptionCheck(env)) return 0;
    float low = v[0], deep = v[1], presence = v[2];
    float sumLow = v[3], sumMiddle = v[4], sumHigh = v[5];
    int count = 0;
    for (int i = 0; i < frames; i += step) {
        const uint8_t *p = data + start + i * stride;
        float mono = sample(p, fp);
        /* Keep a little side signal for material mixed out of phase. */
        if (channels >= 2) mono = .62f * mono + .38f * sample(p + bytes, fp);
        if (fp && (!isfinite(mono) || mono < -8.f || mono > 8.f)) continue;
        low += bass * (mono - low);
        deep += bass * (low - deep);
        presence += air * (mono - presence);
        float mid = presence - deep, high = mono - presence;
        sumLow += deep * deep;
        sumMiddle += mid * mid;
        sumHigh += high * high;
        count++;
    }
    jfloat out[6] = {low, deep, presence, sumLow, sumMiddle, sumHigh};
    (*env)->SetFloatArrayRegion(env, state, 0, 6, out);
    return count;
}
