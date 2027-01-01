/* Four-lane baseline and optional AVX2 variant of the same analytic field.
 * A local strip of normals defines the curved silhouette. Empty strips never
 * enter the lighting or LED stages. Clang 19, x86-64, no fast-math rounding. */
#include <immintrin.h>
typedef float V __attribute__((ext_vector_type(LANES)));
typedef int I __attribute__((ext_vector_type(LANES)));
typedef struct {
    V x, y, h, dx, dy;
} VF;
typedef struct {
    V r, g, b;
} Color;
#define INLINE static inline __attribute__((always_inline))
INLINE V root(V x) {
#if LANES == 8
    return _mm256_sqrt_ps(x);
#else
    return _mm_sqrt_ps(x);
#endif
}
INLINE int none(I all) { return !__builtin_reduce_or(all); }
INLINE V vabs(V x) { return __builtin_elementwise_abs(x); }
INLINE V vmax(V x, V y) { return __builtin_elementwise_max(x, y); }
INLINE V vmin(V x, V y) { return __builtin_elementwise_min(x, y); }
INLINE V sat(V x) { return vmin(vmax(x, 0.f), 1.f); }
INLINE V mask(I cond, V a, V b) { return cond ? a : b; }
INLINE V sq(V x) { return x * x; }
INLINE V curve(V a, V b, V x) {
    V v = sat((x - a) / (b - a));
    return v * v * (3.f - 2.f * v);
}
INLINE V lerp(V a, V b, V x) { return a + (b - a) * x; }
INLINE V bell(V x) {
    x = 1.f + 0.125f * vmin(120.f, x);
    return 1.f / sq(sq(sq(x)));
}
INLINE V bump(V x, V w) { return 1.f / (1.f + sq(x / w)); }
INLINE V cycle(V a) { return a - ((a + 12582912.f) - 12582912.f); }
INLINE V sinp(V a) {
    V x = cycle(a * 0.15915494309f), y = 16.f * x * (.5f - vabs(x));
    return y * (.775f + .225f * vabs(y));
}
INLINE void rot(V *x, V *y, V a) {
    V s = sinp(a), c = sinp(a + 1.57079633f);
    V old = *x;
    *x = old * c - *y * s;
    *y = old * s + *y * c;
}
INLINE VF field(const Scene *s, V x, V y) {
    V u = x / 1.28f, v = y;
    V radius = root(u * u + v * v), edge = curve(.1f, .42f, radius), side = curve(.114f, .51f, vabs(u));
    V t = s->t, core = s->core;
    v += (.078f * sq(vmin(0, x) / 1.11f) + .109f * curve(.17f, .72f, x)) *
         (1.f - .94f * curve(.09f, .33f, vabs(v)));
    V wave = sinp(u * 8.6f - t * 1.48f + (1.f - curve(-.16f, .16f, u)) * .89f);
    v += side *
         (.011f * sinp(t * .85f + u * 5) + .046f * wave * s->low + .025f * s->hit * sinp(10 * u - .92f * t));
    V turn = .013f * core + .015f * s->low * sinp(1.17f * t) * edge;
    turn += (.139f + .014f * core + .016f * s->mid) * bell(sq((radius - .22f) / .205f)) *
            sinp(8.f * v + 4.f * u - .08f * core);
    turn += .014f * sinp(7.f * u + 2.6f * v + t * .17f + 1.57079633f);
    turn -= .026f * sinp(15.f * u - 7.f * v + .16f * core) * bell(sq((radius - .25f) / .15f));
    rot(&u, &v, turn * (1.f - .96f * curve(.29f, .64f, -u)));
    v -= (.003f + .004f * s->low) * bell(sq((u - .031f) / .157f) + sq(v / .286f)) *
         sinp(12.f * u - t * .21182f + 1.57079633f);
    u += edge * (.012f * s->air + .016f * s->hit) * sinp(v * 14.f + t * .91f);
    VF f = {u, v, .012f - u * u - v * v, -2 * u, -2 * v};
    const V k = .0133f;
    for (int i = 0; i < 11; ++i) {
        const float *a = s->ray + 4 * i;
        V along = u * a[0] + v * a[1], across = v * a[0] - u * a[1], back = vmin(along, 0);
        V cost = across * across + back * back;
        if (none(cost + f.h <= k + sq(a[3])))
            continue;
        V d = root(along * along + .015f), inv = 1.f / d, r = d - .015f * inv;
        V taper = 1.f / (1.f + 1.25f * r), w = a[3] * (1.f - r * a[2]) * taper;
        V h = w * vabs(w) - cost;
        if (none(f.h - h < k))
            continue;
        V slope = -2.f * vabs(w) * a[3] * (a[2] + 1.25f) * sq(taper) * along * inv * (1.f + .015f * sq(inv)) -
                  2.f * back;
        V dx = slope * a[0] + 2 * across * a[1], dy = slope * a[1] - 2 * across * a[0];

        V phase = sat(1.f - vabs(h - f.h) / k), weight = .5f * sq(phase),
          amount = mask(h > f.h, 1.f - weight, weight);
        f.h = vmax(h, f.h) + phase * k * weight / 3.f;
        f.dx = lerp(f.dx, dx, amount);
        f.dy = lerp(f.dy, dy, amount);
    }
    return f;
}
INLINE VF between_fields(VF a, VF b, V t, V step, int vertical) {
    V curvature = vertical ? b.dy - a.dy : a.dx - b.dx;
    return (VF){lerp(a.x, b.x, t), lerp(a.y, b.y, t),
                lerp(a.h, b.h, t) + .5f * step * t * (1.f - t) * curvature, lerp(a.dx, b.dx, t),
                lerp(a.dy, b.dy, t)};
}
INLINE Color blend3(Color a, Color b, V t) {
    return (Color){lerp(a.r, b.r, t), lerp(a.g, b.g, t), lerp(a.b, b.b, t)};
}
INLINE Color lit(V x, V y, V z, V t, V radial) {
    V a = y + .12f * x + .16f * z + .07f * sinp(x * 5.f + t);
    V b = x - .24f * y + .25f * z, c = z - .38f * x + .32f * y;
    V g = .013f + .020f * (1.f + sinp(a * 7.f + .7f)) * curve(-.4f, .75f, z);
    g += .94f * bell(sq((a - .49f) / .166f)) + .45f * bump(a - .44f, .035f) +
         .79f * bump(b + .56f, .109f) * curve(-.98f, .2f, z);
    g += .44f * bump(a + .76f, .084f) + .66f * bump(a + .6f, .022f) + .71f * bump(b - .84f, .034f) +
         .41f * bump(c + .27f, .037f);
    g += .09f * bump(b - .13f, .2f) * curve(-.3f, .6f, a);
    g = g * (.38f + .62f * curve(-.85f, -.22f, z)) + .28f * bump(z + .83f, .036f);
    Color m = blend3((Color){.64f, .622f, .81f}, (Color){.99f, .97f, 1.11f}, curve(.0f, .9f, g));
    V base = g * (.76f + .182f * curve(.27f, .78f, g));
    V gold = bump(a + .39f, .030f) * curve(-.3f, .5f, x) +
             bump(b + .87f, .030f) * (1.f - curve(-.55f, .12f, y)) + bump(c + .63f, .02f) * .54f;
    gold += bump(x + .8f * y + .315f, .031f) * curve(.032f, .19f, radial) * .33f;
    V graze = bump(z + .63f + .17f * x, .06f), violet = bump(b + .42f, .043f);
    return (Color){m.r * base + gold + .39f * graze + .08f * violet,
                   m.g * base + gold * .86f + .38f * graze + .02f * violet,
                   m.b * base + .55f * graze + .10f * violet};
}
INLINE I shade(const Scene *s, VF q) {
    V x = q.x, y = q.y, t = s->t, arm = vabs(x);
    V dh = vmax(.0000001f, root(sq(q.dx) + sq(q.dy)) / s->vh);
    if (none(q.h >= -.78f * dh))
        return (I)0;
    V z = 2.f * root(vmax(q.h, 0)) + .000001f;
    V k = 1.f / root(sq(q.dx) + sq(q.dy) + sq(z));
    V nx = -q.dx * k, ny = -q.dy * k, nz = z * k;
    V rx = 2 * nz * nx, ry = 2 * nz * ny, rz = 2 * nz * nz - 1;
    V side = curve(.114f, .51f, arm), flow = .18f + .82f * side;
    rot(&rx, &ry, .193f + flow * s->spin[0]);
    rot(&ry, &rz, .4f + flow * s->spin[1]);
    rot(&rx, &rz, .07f + flow * s->spin[2]);
    Color metal = lit(rx, ry, rz, t * .28f, root(x * x + y * y));
    V rim = (1 - nz) * sq(1 - nz) * .72f;
    V foil = 1.f - curve(.15f, .43f, arm), base = 1.169f - .20f * foil;
    metal.r = metal.r * base + .72f * rim;
    metal.g = metal.g * base + .76f * rim;
    metal.b = metal.b * base + .98f * rim;
    const V ray[] = {mask(x < 0, s->ray[24], s->ray[0]), mask(x < 0, s->ray[25], s->ray[1]),
                     mask(x < 0, s->ray[26], s->ray[2]), mask(x < 0, s->ray[27], s->ray[3])};
    V run = x * ray[0] + y * ray[1], ss = run * run / root(run * run + .015f);
    V reach = ray[3] * vmax(.001f, 1.f - ss * ray[2]) / (1.f + 1.25f * ss);
    V width = lerp(.014f + .119f * bell(17.3f * x * x), vmax(.001f, reach * (.495f + .10f * s->mid)),
                   curve(.1f, .51f, arm));
    V a = y - x * ray[1] / ray[0];
    if (!none(vabs(a) < 2.f * width)) {
        V u = x * 1.28f + .021f * nx + .007f * sinp(8.f * y + 3.f * x);
        V wave = sinp(8.6f * x - t * 1.48f + (1.f - curve(-.16f, .16f, x)) * .89f);
        V v = a / width + .043f * ny -
              (.291f * sinp(11.8f * u + .036f) + .023f + .039f * sinp(13.f * u - t * .238f) +
               .18f * side * wave * s->low + .025f * s->mid);
        V wrap = curve(.03f, .169f, width);
        V roll = .24f * sinp(u * 12.3f + t * .238f + 1.1f * v) + .61f * v * v - .63f * v +
                 wrap * (3.41f * v + 1.92f * u - 1.10f) * v;
        V ux = cycle(u * (66.f + 1.9f * sinp(v * .7f)) - t * .263f + roll + .19f * v);
        V uy = cycle(v * 7.95f + .51f * sinp(t * .238f + u * 8.6f) + .91f * nx + .55f * ny +
                     wrap * .82f * sinp(u * 8.6f + v * .61f + 1.5707963f));
        V distance = root(ux * ux + uy * uy), shift = sinp(t * .238f + v * .32f + .17f * s->low);
        Color hue = blend3((Color){.124f, .15f, .98f}, (Color){.005f, .68f, 1.f},
                           curve(-.39f, -.07f, u + .024f * shift));
        hue = blend3(hue, (Color){.29f, .085f, 1.f}, curve(-.063f, .15f, u - .061f * v + .037f * shift));
        hue = blend3(hue, (Color){.86f, .114f, 1.f}, curve(.117f, .29f, u - .042f * v + .024f * shift));
        V light = bump(v - .767f, .083f), halo = bump(v - .68f, .257f) * bell(sq(u / .393f));
        V delta = vmax(.042f, vmin(.225f, (32.f + 2.18f / width) / s->vh));
        V radius = .165f + .014f * s->air + (.007f + .041f * side) * s->hit;
        V pt = 1.f - curve(radius - delta, radius + delta, distance);
        V density = curve(.16f, .91f, 6.6f / (width * s->vh));
        V glow = lerp(.004f + .057f * bump(distance, .191f) + pt * 1.25f, .154f, density);
        V ripple = sq(sq(.5f + .5f * sinp(16.5f * arm - t * 3.1f + .64f * v + 1.5707963f)));
        V spark = sq(sq(sq(.5f + .5f * sinp(21 * u - 3.1f * t + .74f * v)))) *
                  (.043f + .386f * s->air + .4f * s->hit);
        V intensity = glow + 1.31f * light + .16f * halo + spark * (.009f + .25f * pt) +
                      s->hit * side * ripple * (pt * .85f + .28f);
        V white = .38f * light * light + .27f * light * pt;
        Color led = {.001f + hue.r * intensity + white * .5f, .002f + hue.g * intensity + white * .91f,
                     .013f + hue.b * intensity + white};
        metal = blend3(metal, led,
                       (1.f - curve(.74f, 1.18f, vabs(v))) * (1.f - .055f * curve(.62f, 1.2f, metal.r)));
    }
    V d = q.h / dh;
    metal = blend3(metal, (Color){.69f + .192f * metal.r, .66f + .192f * metal.g, .80f + .192f * metal.b},
                   .86f * (1.f - curve(.03f, 1.61f, d)));
    I r = __builtin_convertvector(sat(metal.r) * 255.f + .5f, I);
    I g = __builtin_convertvector(sat(metal.g) * 255.f + .5f, I);
    I b = __builtin_convertvector(sat(metal.b) * 255.f + .5f, I);
    I alpha = __builtin_convertvector(curve(-.78f, .78f, d) * 255.f + .5f, I);
    return (alpha << 24) | (r << 16) | (g << 8) | b;
}

INLINE V lanes_pair(float a, float b) {
#if LANES == 8
    return (V){a, a, a, a, b, b, b, b};
#else
    (void)b;
    return (V)a;
#endif
}
INLINE VF pack(Field a, Field b) {
    return (VF){lanes_pair(a.x, b.x), lanes_pair(a.y, b.y), lanes_pair(a.h, b.h), lanes_pair(a.dx, b.dx),
                lanes_pair(a.dy, b.dy)};
}
int KERNEL(const Scene *s, int w, int h, uint32_t *frame) {
#if LANES == 8
    V lanes = {0.f, 1.f, 2.f, 3.f, 4.f, 5.f, 6.f, 7.f};
#else
    V lanes = {0.f, 1.f, 2.f, 3.f};
#endif
    const int cell = 4;
    int sx = (w + LANES - 1) / LANES * (LANES / 4) + 3, sy = (h + cell - 1) / cell + 3;
    Field *g = malloc(sizeof(Field) * ((size_t)sx * sy + LANES));
    if (!g)
        return 0;
    float step = cell / s->vh, half = .5f / step;
    for (int y = 0; y < sy; y++)
        for (int x = 0; x < sx; x += LANES) {
            VF val = field(s, (((float)(x - 1) + lanes) * (float)cell - w * .625f + .5f) / s->vh,
                           (h * .414f - (y - 1) * cell - .5f) / s->vh);
            for (int i = 0; i < LANES; i++) {
                g[y * sx + x + i] = (Field){val.x[i], val.y[i], val.h[i], val.dx[i], val.dy[i]};
            }
        }
    for (int y = 1; y < sy - 1; y++)
        for (int x = 1; x < sx - 1; x++) {
            Field *p = g + y * sx + x;
            if (p->h < -.003f)
                continue;
            float dx = half * ((p[1].x - p[-1].x) * p->dx + (p[1].y - p[-1].y) * p->dy);
            p->dy = half * ((p[-sx].x - p[sx].x) * p->dx + (p[-sx].y - p[sx].y) * p->dy);
            p->dx = dx;
        }
    float inv = 1.f / cell, outside = -.84f * step * step;
    // Eight lanes cover a pair of neighbouring four-pixel cells.
    const V local = lanes_pair(0.f, -4.f) + lanes;
    for (int gy = 0; gy < h; gy += cell)
        for (int gx = 0; gx < w; gx += LANES) {
            Field *p = g + (gy / cell + 1) * sx + gx / cell + 1;
            if (p->h < outside && p[1].h < outside && p[sx].h < outside && p[sx + 1].h < outside &&
                (LANES == 4 || (p[2].h < outside && p[sx + 2].h < outside)))
                continue;
            int n = lo(LANES, w - gx);
            for (int y = 0; y < lo(cell, h - gy); y++) {
                VF a = between_fields(pack(p[0], p[1]), pack(p[sx], p[sx + 1]), y * inv, step, 1);
                VF b = between_fields(pack(p[1], p[2]), pack(p[sx + 1], p[sx + 2]), y * inv, step, 1);
                uint32_t *dst = frame + (size_t)(gy + y) * w + gx;
                I row = shade(s, between_fields(a, b, local * inv, step, 0));
                if (n == LANES)
                    memcpy(dst, &row, sizeof row);
                else
                    memcpy(dst, &row, (size_t)n * 4);
            }
        }
    free(g);
    return 1;
}
