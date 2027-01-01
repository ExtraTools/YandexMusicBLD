/* Isolate AVX instructions from the baseline executable. This entry point
 * is only reached after CPU and OS state-save capabilities are checked. */
#include "common.h"
#include "metal_scene.h"
#include <immintrin.h>
#define LANES 8
#define KERNEL metal_avx2
#pragma clang attribute push(__attribute__((target("avx2"))), apply_to = function)
#include "metal_kernel.h"
#pragma clang attribute pop
