#version 450
#extension GL_GOOGLE_include_directive : enable
// upscale-v1: AMD FidelityFX FSR 1 EASU, FP32 (FSR_EASU_F), official
// ffx_a.h/ffx_fsr1.h vendored unmodified in gfx/upscale/ (MIT,
// GPUOpen-Effects/FidelityFX-FSR a21ffb8). Constants are the official
// FsrEasuCon() values computed on the CPU (fsr1_constants.cpp) and
// pushed; no textureSize, no half types, no float-controls modes.
#define A_GPU 1
#define A_GLSL 1
#include "ffx_a.h"
layout(set = 0, binding = 0) uniform sampler2D uSrc;
layout(push_constant) uniform Push { uvec4 con0; uvec4 con1; uvec4 con2; uvec4 con3; } pc;
layout(location = 0) out vec4 oColor;

#define FSR_EASU_F 1
// fsr-adreno-v2: no textureGather. The Adreno 830 driver crashed while
// setting up this pipeline (device log 2026-12-19, vulkan.adreno.so), and
// gather is the only thing EASU uses that SGSR1/RCAS do not. Same 2x2
// footprint and order as textureGather (i0j1, i1j1, i1j0, i0j0), built
// from texelFetch; the source size comes from the official con1 values
// (1/size), not textureSize (an Adreno trap, see regen_shaders.py).
AF4 easuGather(AF2 p, int ch) {
    AF2 sz = AF2(1.0 / uintBitsToFloat(pc.con1.x), 1.0 / uintBitsToFloat(pc.con1.y));
    ASU2 hi = ASU2(sz + 0.5) - 1;
    AF2 t = p * sz - 0.5;
    ASU2 b = ASU2(floor(t));
    ASU2 b0 = clamp(b, ASU2(0), hi), b1 = clamp(b + 1, ASU2(0), hi);
    AF4 s00 = texelFetch(uSrc, ASU2(b0.x, b0.y), 0);
    AF4 s10 = texelFetch(uSrc, ASU2(b1.x, b0.y), 0);
    AF4 s01 = texelFetch(uSrc, ASU2(b0.x, b1.y), 0);
    AF4 s11 = texelFetch(uSrc, ASU2(b1.x, b1.y), 0);
    return AF4(s01[ch], s11[ch], s10[ch], s00[ch]);
}
AF4 FsrEasuRF(AF2 p) { return easuGather(p, 0); }
AF4 FsrEasuGF(AF2 p) { return easuGather(p, 1); }
AF4 FsrEasuBF(AF2 p) { return easuGather(p, 2); }
#include "ffx_fsr1.h"
void main() {
    AF3 c;
    FsrEasuF(c, AU2(gl_FragCoord.xy), pc.con0, pc.con1, pc.con2, pc.con3);
    oColor = vec4(c, 1.0);
}
