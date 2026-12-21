#version 450
// fsr-mobile-v1: one-pass FSR 1 EASU for the Qualcomm proprietary driver.
//
// Why: on the owner's Adreno 830 the vendor driver crashes (SIGSEGV inside
// vulkan.adreno.so, same function every time) as soon as it compiles our
// FSR 1 shaders, fragment (fsr1) and compute (fsr1c) alike, while SGSR1 and
// Turnip are fine. Both of those use AMD's ffx_a.h/ffx_fsr1.h, whose GLSL
// path leans on bit-cast approximations (uintBitsToFloat/floatBitsToUint
// reciprocal and rsqrt tricks) and many AF1/AU1 helper layers.
//
// This file is a from-scratch rewrite of the published EASU algorithm
// (edge direction from the 4 nearest texels, anisotropic Lanczos-2
// approximation over 12 taps, deringing clamp; AMD FidelityFX FSR 1, MIT)
// in plain GLSL: ordinary 1.0/x and inversesqrt, texelFetch only, no
// textureGather, no textureSize, no ffx headers. A light contrast-limited
// sharpen is folded into the same pass, so there is no intermediate image
// and no second pipeline (that replaces RCAS).
//
// Push constants match SGSR1's layout: viewport = {1/srcW, 1/srcH, srcW,
// srcH}, misc = {dstW, dstH, sharpness, 0}.
layout(set = 0, binding = 0) uniform sampler2D uSrc;
layout(push_constant) uniform Push { vec4 viewport; vec4 misc; vec4 pad0; vec4 pad1; } pc;
layout(location = 0) out vec4 oColor;

ivec2 gSrcMax;

vec3 tap(ivec2 p) { return texelFetch(uSrc, clamp(p, ivec2(0), gSrcMax), 0).rgb; }
float luma(vec3 c) { return c.g + 0.5 * (c.r + c.b); }

// Direction and edge length contribution of one of the 4 nearest texels.
// a = up, b = left, c = centre, d = right, e = down; w = bilinear weight.
void edgeSet(inout vec2 dir, inout float len, float w,
             float a, float b, float c, float d, float e) {
    float dx = d - b;
    float lx = max(abs(d - c), abs(c - b));
    lx = lx > 0.0 ? clamp(abs(dx) / lx, 0.0, 1.0) : 0.0;
    float dy = e - a;
    float ly = max(abs(e - c), abs(c - a));
    ly = ly > 0.0 ? clamp(abs(dy) / ly, 0.0, 1.0) : 0.0;
    dir += vec2(dx, dy) * w;
    len += (lx * lx + ly * ly) * w;
}

void accum(inout vec3 aC, inout float aW, vec2 off, vec2 dir, vec2 len2,
           float lob, float clp, vec3 c) {
    vec2 v = vec2(dot(off, dir), dot(off, vec2(-dir.y, dir.x))) * len2;
    float d2 = min(dot(v, v), clp);
    float wB = 0.4 * d2 - 1.0;          // (2/5) d^2 - 1
    float wA = lob * d2 - 1.0;
    wB *= wB; wA *= wA;
    wB = 1.5625 * wB - 0.5625;          // (25/16) wB - (25/16 - 1)
    float w = wB * wA;
    aC += c * w; aW += w;
}

void main() {
    vec2 srcSize = pc.viewport.zw;
    vec2 dstSize = pc.misc.xy;
    gSrcMax = ivec2(srcSize) - 1;
    vec2 pp = (floor(gl_FragCoord.xy) + 0.5) * (srcSize / dstSize) - 0.5;
    vec2 fp = floor(pp);
    vec2 f = pp - fp;
    ivec2 o = ivec2(fp);

    //    b c
    //  e f g h
    //  i j k l
    //    n o
    vec3 cb = tap(o + ivec2(0, -1)), cc = tap(o + ivec2(1, -1));
    vec3 ce = tap(o + ivec2(-1, 0)), cf = tap(o), cg = tap(o + ivec2(1, 0)), ch = tap(o + ivec2(2, 0));
    vec3 ci = tap(o + ivec2(-1, 1)), cj = tap(o + ivec2(0, 1)), ck = tap(o + ivec2(1, 1)), cl = tap(o + ivec2(2, 1));
    vec3 cn = tap(o + ivec2(0, 2)), co = tap(o + ivec2(1, 2));
    float lb = luma(cb), lc = luma(cc), le = luma(ce), lf = luma(cf), lg = luma(cg), lh = luma(ch);
    float li = luma(ci), lj = luma(cj), lk = luma(ck), ll = luma(cl), ln = luma(cn), lo = luma(co);

    vec2 dir = vec2(0.0);
    float len = 0.0;
    edgeSet(dir, len, (1.0 - f.x) * (1.0 - f.y), lb, le, lf, lg, lj);
    edgeSet(dir, len, f.x * (1.0 - f.y),         lc, lf, lg, lh, lk);
    edgeSet(dir, len, (1.0 - f.x) * f.y,         lf, li, lj, lk, ln);
    edgeSet(dir, len, f.x * f.y,                 lg, lj, lk, ll, lo);

    float dd = dot(dir, dir);
    if (dd < 1.0 / 32768.0) dir = vec2(1.0, 0.0);
    else dir *= inversesqrt(dd);
    len = 0.5 * len; len *= len;
    float stretch = 1.0 / max(abs(dir.x), abs(dir.y));
    vec2 len2 = vec2(1.0 + (stretch - 1.0) * len, 1.0 - 0.5 * len);
    float lob = 0.5 + (0.21 - 0.5) * len;   // (1/4 - 0.04) at full edge
    float clp = 1.0 / lob;

    vec3 aC = vec3(0.0);
    float aW = 0.0;
    accum(aC, aW, vec2( 0.0, -1.0) - f, dir, len2, lob, clp, cb);
    accum(aC, aW, vec2( 1.0, -1.0) - f, dir, len2, lob, clp, cc);
    accum(aC, aW, vec2(-1.0,  1.0) - f, dir, len2, lob, clp, ci);
    accum(aC, aW, vec2( 0.0,  1.0) - f, dir, len2, lob, clp, cj);
    accum(aC, aW, vec2( 0.0,  0.0) - f, dir, len2, lob, clp, cf);
    accum(aC, aW, vec2(-1.0,  0.0) - f, dir, len2, lob, clp, ce);
    accum(aC, aW, vec2( 1.0,  1.0) - f, dir, len2, lob, clp, ck);
    accum(aC, aW, vec2( 2.0,  1.0) - f, dir, len2, lob, clp, cl);
    accum(aC, aW, vec2( 2.0,  0.0) - f, dir, len2, lob, clp, ch);
    accum(aC, aW, vec2( 1.0,  0.0) - f, dir, len2, lob, clp, cg);
    accum(aC, aW, vec2( 1.0,  2.0) - f, dir, len2, lob, clp, co);
    accum(aC, aW, vec2( 0.0,  2.0) - f, dir, len2, lob, clp, cn);

    vec3 mn = min(min(cf, cg), min(cj, ck));
    vec3 mx = max(max(cf, cg), max(cj, ck));
    vec3 c = aW > 0.0 ? aC / aW : cf;
    c = clamp(c, mn, mx);                    // EASU deringing

    // One-pass sharpen: push away from the bilinear value, never past the
    // local 2x2 range (no halos). misc.z is the strength (0 = off).
    vec3 bil = mix(mix(cf, cg, f.x), mix(cj, ck, f.x), f.y);
    c = clamp(c + pc.misc.z * (c - bil), mn, mx);
    oColor = vec4(c, 1.0);
}
