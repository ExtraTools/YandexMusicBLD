/* Shared data passed to an SSE2 or AVX2 kernel. */
#pragma once
typedef struct {
    float x, y, h, dx, dy;
} Field;
typedef struct {
    float t, low, mid, air, hit, core, vh, spin[3], ray[44];
} Scene;
int metal_avx2(const Scene *s, int w, int h, uint32_t *frame);
