/* CPU material for Blood's 11 rays. Based on android/assets/pulse.frag.
 * We sample the implicit surface and its derivative on a coarse grid,
 * reconstruct the silhouette with curvature and shade visible pixels only.
 * The resting frame is reusable. No photographic surface or warped video. */
#include "common.h"
#include "metal_scene.h"
#define KERNEL draw_stripes
#define LANES 4
#include "metal_kernel.h"
static inline float round_phase(float a) { return a - ((a + 12582912.f) - 12582912.f); }
static inline float sin_phase(float a) {
    float x = round_phase(a * 0.15915494309f), y = 16.f * x * (.5f - fabsf(x));
    return y * (.775f + .225f * fabsf(y));
}
static uint32_t *frame;
static int fw, fh;
static float last_t = -1.f;
#ifdef _WIN32
#include <intrin.h>
static int supports_avx2(void) {
    int info[4];
    __cpuid(info, 0);
    if (info[0] < 7)
        return 0;
    __cpuid(info, 1);
    if ((info[2] & (3 << 27)) != (3 << 27) || (_xgetbv(0) & 6) != 6)
        return 0;
    __cpuidex(info, 7, 0);
    return (info[1] & (1 << 5)) != 0;
}
#else
static int supports_avx2(void) { return __builtin_cpu_supports("avx2"); }
#endif
static int use_avx(void) {
    static int supported = -1;
    if (supported < 0)
        supported = supports_avx2();
    return supported;
}
static int compute(const Scene *s, int w, int h) {
    if (w != fw || h != fh) {
        free(frame);
        frame = calloc((size_t)w * h, 4);
    } else
        memset(frame, 0, (size_t)w * h * 4);
    if (!frame) {
        fw = fh = 0;
        return 0;
    }
    fw = w;
    fh = h;
    return use_avx() ? metal_avx2(s, w, h, frame) : KERNEL(s, w, h, frame);
}
void pc_metal(int32_t x, int32_t y, int32_t w, int32_t h, float time, const float *sound, size_t n,
              const float *rays, size_t nr) {
    if (n != 4 || nr != 44 || w <= 0 || h <= 0)
        return;
    int dw = px(w), dh = px(h), ox = px(x), oy = px(y);
    if (dw <= 1 || dh <= 1)
        return;
    int x0 = ox, y0 = oy, x1 = ox + dw, y1 = oy + dh;
    pc_motion(x, y, w, h);
    if (!render_crop(&x0, &y0, &x1, &y1))
        return;
    int width = lo(dw, 880), height = hi(1, dh * width / dw);
    if (height > 1024)
        return;
    if (!frame || last_t != time || fw != width || fh != height) {
        Scene s = {.t = time,
                   .low = sound[0],
                   .mid = sound[1],
                   .air = sound[2],
                   .hit = sound[3],
                   .core = sin_phase(time * .238f),
                   .vh = height * .901f};
        memcpy(s.ray, rays, sizeof s.ray);
        s.spin[0] = .13f * sin_phase(.48f * time) + s.air * .1f + s.hit * .17f;
        s.spin[1] = .16f * sin_phase(.82f * time + 1.5707963f) + .18f * s.mid;
        s.spin[2] = .26f * sin_phase(.52f * time) + s.low * .2f;
        if (!compute(&s, width, height))
            return;
        last_t = time;
    }
    int fade = hi(1, lo(px(38), (y1 - y0) / 6));
    for (int j = y0 - oy; j < y1 - oy; ++j) {
        // Attenuate jets as they leave the banner instead of cutting them off.
        int rim = lo(oy + j - y0, y1 - 1 - (oy + j));
        int opacity = rim >= fade ? 256 : rim * 256 / fade;
        const uint32_t *row = frame + (size_t)(j * fh / dh) * fw;
        uint32_t *out = pixels + (size_t)(j + oy) * px_w;
        for (int i = x0 - ox; i < x1 - ox; ++i) {
            uint32_t rgba = row[dw == fw ? i : i * fw / dw];
            int a = (int)(rgba >> 24) * opacity >> 8;
            if (a)
                out[ox + i] = a == 255 ? (rgba & 0xffffff) : mix_color(out[ox + i], rgba, a);
        }
    }
}
