/*
 * RoTr.x trainer-v1: in-process memory scanner + freezer for the guest game.
 *
 * The guest (ROTTR.exe, AOT-compiled) runs inside this process, so its heap is
 * ordinary process memory: private anonymous mappings plus the "w64heap" memfd
 * arena. Guest x86 code is precompiled and locked, so code patches do nothing;
 * every cheat here is a DATA write.
 *
 * Scans (per slot, like Cheat Engine):
 *   exact int32 / float       first + next
 *   unknown float             snapshot to disk, then decreased / increased /
 *                             unchanged / changed against the previous values
 * Lock: the remaining addresses are written every 100 ms (freeze) with a
 * per-address target value.
 * Report: regions, locked addresses, 256 bytes around each, and level-1 pointer
 * candidates inside the exe image (stable pointers we can ship as auto cheats).
 *
 * All reads go through process_vm_readv (a page that vanished returns an error
 * instead of SIGSEGV); pages that are not resident (mincore) are skipped, so a
 * scan never faults in the reserved-but-unused parts of the arena.
 */
#define _GNU_SOURCE
#include <errno.h>
#include <math.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/uio.h>
#include <time.h>
#include <unistd.h>

#include "rotrx_trainer.h"

#define TR_SLOTS 8
#define TR_CHUNK (1u << 20)
#define TR_MAX_LOCK 512
#define TR_MAX_REGIONS 8192

typedef struct { uint64_t start, end; char name[64]; } tr_region;
typedef struct { uint64_t addr; uint32_t val; uint32_t pad; } tr_rec;

typedef struct {
    int type;               /* TR_INT32 / TR_FLOAT */
    int have;               /* 0 none, 1 candidates file, 2 snapshot file */
    int64_t count;
    char path[600];         /* candidates (tr_rec) */
    /* lock */
    int nlock;
    uint64_t lock_addr[TR_MAX_LOCK];
    uint32_t lock_val[TR_MAX_LOCK];
    uint8_t lock_size[TR_MAX_LOCK];   /* trainer-v3: 2 (word) or 4 bytes */
    int64_t lock_writes;
    int lock_fail;
} tr_slot;

static char g_dir[512] = "/data/local/tmp";
static tr_slot g_slot[TR_SLOTS];
static pthread_mutex_t g_mu = PTHREAD_MUTEX_INITIALIZER;
static pthread_t g_freeze_thr;
static int g_freeze_started;
static uint64_t g_exe_lo, g_exe_hi;

static tr_region g_reg[TR_MAX_REGIONS];
static int g_nreg;

/* ------------------------------------------------------------ memory io */
static int rd(uint64_t addr, void *dst, size_t n)
{
    struct iovec l = { dst, n }, r = { (void *)(uintptr_t)addr, n };
    return process_vm_readv(getpid(), &l, 1, &r, 1, 0) == (ssize_t)n ? 0 : -1;
}

static int wr(uint64_t addr, const void *src, size_t n)
{
    struct iovec l = { (void *)src, n }, r = { (void *)(uintptr_t)addr, n };
    return process_vm_writev(getpid(), &l, 1, &r, 1, 0) == (ssize_t)n ? 0 : -1;
}

/* ------------------------------------------------------------ regions */
static int region_wanted(const char *perm, const char *name, uint64_t len)
{
    if (perm[0] != 'r' || perm[1] != 'w') return 0;
    if (len < 4096) return 0;
    if (!name[0]) return perm[3] == 'p';                    /* plain anonymous */
    if (strstr(name, "memfd:w64heap")) return 1;            /* guest arena */
    if (!strncmp(name, "[anon:", 6)) {
        if (strstr(name, "dalvik") || strstr(name, "stack") || strstr(name, "art") ||
            strstr(name, "thread signal") || strstr(name, "bionic")) return 0;
        return perm[3] == 'p';                              /* scudo / libc_malloc / named anon */
    }
    if (!strcmp(name, "[heap]")) return 1;
    return 0;                                               /* files, stacks, gpu, ashmem */
}

int tr_regions_refresh(void)
{
    FILE *f = fopen("/proc/self/maps", "r");
    if (!f) return -1;
    char line[1024];
    g_nreg = 0;
    while (fgets(line, sizeof line, f) && g_nreg < TR_MAX_REGIONS) {
        unsigned long long s, e, off; char perm[8] = "", dev[16]; unsigned long ino; int pos = 0;
        if (sscanf(line, "%llx-%llx %7s %llx %15s %lu %n", &s, &e, perm, &off, dev, &ino, &pos) < 6) continue;
        char *name = pos ? line + pos : line + strlen(line);
        size_t nl = strlen(name);
        while (nl && (name[nl - 1] == '\n' || name[nl - 1] == ' ')) name[--nl] = 0;
        /* the guest exe image: remember its range for pointer scans */
        if (strstr(name, "ROTTR") || strstr(name, "rottr.exe")) {
            if (!g_exe_lo || s < g_exe_lo) g_exe_lo = s;
            if (e > g_exe_hi) g_exe_hi = e;
        }
        if (!region_wanted(perm, name, e - s)) continue;
        tr_region *r = &g_reg[g_nreg++];
        r->start = s; r->end = e;
        snprintf(r->name, sizeof r->name, "%s", name[0] ? name : "anon");
    }
    fclose(f);
    return g_nreg;
}

void tr_set_exe_range(uint64_t lo, uint64_t hi) { g_exe_lo = lo; g_exe_hi = hi; }

/* Resident runs of [s,e): calls fn for every resident page run. */
typedef int (*run_fn)(uint64_t s, uint64_t e, void *ctx);
static int for_resident(uint64_t s, uint64_t e, run_fn fn, void *ctx)
{
    long ps = sysconf(_SC_PAGESIZE);
    static unsigned char vec[TR_CHUNK / 4096 + 1];
    for (uint64_t c = s; c < e; c += TR_CHUNK) {
        uint64_t ce = c + TR_CHUNK < e ? c + TR_CHUNK : e;
        size_t pages = (size_t)((ce - c + (uint64_t)ps - 1) / (uint64_t)ps);
        if (mincore((void *)(uintptr_t)c, ce - c, vec) != 0) continue;
        size_t i = 0;
        while (i < pages) {
            if (!(vec[i] & 1)) { i++; continue; }
            size_t j = i;
            while (j < pages && (vec[j] & 1)) j++;
            uint64_t rs = c + (uint64_t)i * (uint64_t)ps, re = c + (uint64_t)j * (uint64_t)ps;
            if (re > ce) re = ce;
            int r = fn(rs, re, ctx);
            if (r) return r;
            i = j;
        }
    }
    return 0;
}

/* ------------------------------------------------------------ helpers */
static int val_match(int type, uint32_t raw, double want)
{
    if (type == TR_INT16) return (uint16_t)raw == (uint16_t)llround(want);
    if (type == TR_INT32) return (int32_t)raw == (int32_t)llround(want);
    float f; memcpy(&f, &raw, 4);
    if (!isfinite(f)) return 0;
    double tol = fabs(want) * 0.001 + 0.0005;   /* shown numbers are rounded */
    if (fabs(want - floor(want)) < 1e-9) tol = 0.5;  /* integer typed: accept x.y within 0.5 */
    return fabs((double)f - want) <= tol;
}

static double as_double(int type, uint32_t raw)
{
    if (type == TR_INT16) return (double)(uint16_t)raw;
    if (type == TR_INT32) return (double)(int32_t)raw;
    float f; memcpy(&f, &raw, 4);
    return (double)f;
}

static void slot_path(int slot, int gen, char *out, size_t n)
{
    snprintf(out, n, "%s/rotrx_tr_%d_%d.bin", g_dir, slot, gen);
}

/* ------------------------------------------------------------ first exact */
typedef struct { FILE *out; int type; double want; int64_t n; uint8_t *buf; } exact_ctx;

static int exact_run(uint64_t s, uint64_t e, void *vctx)
{
    exact_ctx *x = vctx;
    for (uint64_t c = s; c < e; c += TR_CHUNK) {
        size_t n = (size_t)((e - c) < TR_CHUNK ? (e - c) : TR_CHUNK);
        if (rd(c, x->buf, n)) continue;
        size_t step = x->type == TR_INT16 ? 2 : 4;
        for (size_t i = 0; i + step <= n; i += step) {
            uint32_t v = 0; memcpy(&v, x->buf + i, step);
            if (!val_match(x->type, v, x->want)) continue;
            tr_rec r = { c + i, v, 0 };
            fwrite(&r, sizeof r, 1, x->out);
            x->n++;
        }
    }
    return 0;
}

int64_t tr_first_exact(int slot, int type, double value)
{
    if (slot < 0 || slot >= TR_SLOTS) return -1;
    pthread_mutex_lock(&g_mu);
    tr_slot *S = &g_slot[slot];
    tr_regions_refresh();
    char p[600]; slot_path(slot, 0, p, sizeof p);
    FILE *out = fopen(p, "wb");
    if (!out) { pthread_mutex_unlock(&g_mu); return -2; }
    exact_ctx x = { out, type, value, 0, malloc(TR_CHUNK) };
    for (int i = 0; i < g_nreg && x.buf; i++) for_resident(g_reg[i].start, g_reg[i].end, exact_run, &x);
    free(x.buf);
    fclose(out);
    S->type = type; S->have = 1; S->count = x.n;
    snprintf(S->path, sizeof S->path, "%s", p);
    pthread_mutex_unlock(&g_mu);
    return x.n;
}

/* ------------------------------------------------------------ snapshot */
typedef struct { FILE *out; int64_t bytes; uint8_t *buf; } snap_ctx;
typedef struct { uint64_t addr, len; } snap_hdr;

static int snap_run(uint64_t s, uint64_t e, void *vctx)
{
    snap_ctx *x = vctx;
    for (uint64_t c = s; c < e; c += TR_CHUNK) {
        size_t n = (size_t)((e - c) < TR_CHUNK ? (e - c) : TR_CHUNK);
        if (rd(c, x->buf, n)) continue;
        snap_hdr h = { c, n };
        fwrite(&h, sizeof h, 1, x->out);
        fwrite(x->buf, 1, n, x->out);
        x->bytes += (int64_t)n;
    }
    return 0;
}

int64_t tr_snapshot(int slot)
{
    if (slot < 0 || slot >= TR_SLOTS) return -1;
    pthread_mutex_lock(&g_mu);
    tr_slot *S = &g_slot[slot];
    tr_regions_refresh();
    char p[600]; slot_path(slot, 9, p, sizeof p);
    FILE *out = fopen(p, "wb");
    if (!out) { pthread_mutex_unlock(&g_mu); return -2; }
    setvbuf(out, NULL, _IOFBF, 1 << 20);
    snap_ctx x = { out, 0, malloc(TR_CHUNK) };
    for (int i = 0; i < g_nreg && x.buf; i++) for_resident(g_reg[i].start, g_reg[i].end, snap_run, &x);
    free(x.buf);
    fclose(out);
    S->type = TR_FLOAT; S->have = 2; S->count = x.bytes / 4;
    snprintf(S->path, sizeof S->path, "%s", p);
    pthread_mutex_unlock(&g_mu);
    return x.bytes;
}

/* ------------------------------------------------------------ next scans */
static int cmp_ok(int type, int cmp, uint32_t oldv, uint32_t nowv, double want)
{
    if (cmp == TR_CMP_EXACT) return val_match(type, nowv, want);
    if (type == TR_FLOAT) {
        float o, n; memcpy(&o, &oldv, 4); memcpy(&n, &nowv, 4);
        if (!isfinite(o) || !isfinite(n)) return 0;
        /* health-like: plausible magnitude only, ignores denormal noise and huge counters */
        if (fabsf(n) > 1.0e6f || fabsf(o) > 1.0e6f) return 0;
        switch (cmp) {
        case TR_CMP_DECREASED: return n < o - 1e-6f && o > 0.0f;
        case TR_CMP_INCREASED: return n > o + 1e-6f;
        case TR_CMP_UNCHANGED: return oldv == nowv && fabsf(n) > 1e-4f;
        case TR_CMP_CHANGED:   return oldv != nowv;
        }
        return 0;
    }
    int32_t o = (int32_t)oldv, n = (int32_t)nowv;
    if (type == TR_INT16) { o = (uint16_t)oldv; n = (uint16_t)nowv; }
    switch (cmp) {
    case TR_CMP_DECREASED: return n < o;
    case TR_CMP_INCREASED: return n > o;
    case TR_CMP_UNCHANGED: return n == o;
    case TR_CMP_CHANGED:   return n != o;
    }
    return 0;
}

int64_t tr_next(int slot, int cmp, double value)
{
    if (slot < 0 || slot >= TR_SLOTS) return -1;
    pthread_mutex_lock(&g_mu);
    tr_slot *S = &g_slot[slot];
    if (!S->have) { pthread_mutex_unlock(&g_mu); return -3; }
    char np[600]; slot_path(slot, S->have == 1 && strstr(S->path, "_0.bin") ? 1 : 0, np, sizeof np);
    FILE *in = fopen(S->path, "rb"), *out = fopen(np, "wb");
    if (!in || !out) { if (in) fclose(in); if (out) fclose(out); pthread_mutex_unlock(&g_mu); return -2; }
    setvbuf(in, NULL, _IOFBF, 1 << 20);
    setvbuf(out, NULL, _IOFBF, 1 << 20);
    int64_t n = 0;
    uint8_t *now = malloc(TR_CHUNK), *old = malloc(TR_CHUNK);
    if (S->have == 2) {
        /* snapshot -> first candidate list */
        snap_hdr h;
        while (now && old && fread(&h, sizeof h, 1, in) == 1) {
            if (h.len > TR_CHUNK || fread(old, 1, (size_t)h.len, in) != h.len) break;
            if (rd(h.addr, now, (size_t)h.len)) continue;
            for (size_t i = 0; i + 4 <= h.len; i += 4) {
                uint32_t o, v; memcpy(&o, old + i, 4); memcpy(&v, now + i, 4);
                if (!cmp_ok(S->type, cmp, o, v, value)) continue;
                tr_rec r = { h.addr + i, v, 0 };
                fwrite(&r, sizeof r, 1, out);
                n++;
            }
        }
    } else {
        tr_rec r;
        size_t vs = S->type == TR_INT16 ? 2 : 4;
        while (fread(&r, sizeof r, 1, in) == 1) {
            uint32_t v = 0;
            if (rd(r.addr, &v, vs)) continue;
            if (!cmp_ok(S->type, cmp, r.val, v, value)) continue;
            tr_rec o = { r.addr, v, 0 };
            fwrite(&o, sizeof o, 1, out);
            n++;
        }
    }
    free(now); free(old);
    fclose(in); fclose(out);
    if (S->have == 2) unlink(S->path);
    else unlink(S->path);
    snprintf(S->path, sizeof S->path, "%s", np);
    S->have = 1; S->count = n;
    pthread_mutex_unlock(&g_mu);
    return n;
}

int64_t tr_count(int slot) { return (slot >= 0 && slot < TR_SLOTS) ? g_slot[slot].count : -1; }

int tr_results(int slot, uint64_t *addr, double *val, int max)
{
    if (slot < 0 || slot >= TR_SLOTS || g_slot[slot].have != 1) return 0;
    pthread_mutex_lock(&g_mu);
    FILE *in = fopen(g_slot[slot].path, "rb");
    int n = 0;
    tr_rec r;
    while (in && n < max && fread(&r, sizeof r, 1, in) == 1) {
        uint32_t v = r.val;
        if (g_slot[slot].type == TR_INT16) { uint16_t w; if (!rd(r.addr, &w, 2)) v = w; }
        else rd(r.addr, &v, 4);
        addr[n] = r.addr;
        val[n] = as_double(g_slot[slot].type, v);
        n++;
    }
    if (in) fclose(in);
    pthread_mutex_unlock(&g_mu);
    return n;
}

/* ------------------------------------------------------------ lock / freeze */
static void *freeze_main(void *arg)
{
    (void)arg;
    for (;;) {
        struct timespec ts = { 0, 100 * 1000 * 1000 };
        nanosleep(&ts, NULL);
        pthread_mutex_lock(&g_mu);
        for (int s = 0; s < TR_SLOTS; s++) {
            tr_slot *S = &g_slot[s];
            for (int i = 0; i < S->nlock; i++) {
                uint32_t cur = 0;
                size_t sz = S->lock_size[i] ? S->lock_size[i] : 4;
                if (rd(S->lock_addr[i], &cur, sz)) { S->lock_fail++; continue; }
                if (memcmp(&cur, &S->lock_val[i], sz) != 0) {
                    if (wr(S->lock_addr[i], &S->lock_val[i], sz)) S->lock_fail++;
                    else S->lock_writes++;
                }
            }
        }
        pthread_mutex_unlock(&g_mu);
    }
    return NULL;
}

static void ensure_freeze(void)
{
    if (g_freeze_started) return;
    if (pthread_create(&g_freeze_thr, NULL, freeze_main, NULL) == 0) {
        pthread_detach(g_freeze_thr);
        g_freeze_started = 1;
    }
}

/* mode: TR_LOCK_VALUE = write `value`; TR_LOCK_KEEP = keep each address at
 * its value from the previous scan (e.g. full health before taking damage). */
int tr_lock(int slot, int mode, double value)
{
    if (slot < 0 || slot >= TR_SLOTS) return -1;
    pthread_mutex_lock(&g_mu);
    tr_slot *S = &g_slot[slot];
    if (S->have != 1 || S->count <= 0 || S->count > 64) { pthread_mutex_unlock(&g_mu); return -3; }
    FILE *in = fopen(S->path, "rb");
    S->nlock = 0; S->lock_writes = 0; S->lock_fail = 0;
    tr_rec r;
    while (in && S->nlock < TR_MAX_LOCK && fread(&r, sizeof r, 1, in) == 1) {
        uint32_t v = r.val;
        size_t vs = S->type == TR_INT16 ? 2 : 4;
        if (mode == TR_LOCK_CURRENT) { v = 0; rd(r.addr, &v, vs); }  /* e.g. full health right now */
        if (mode == TR_LOCK_VALUE) {
            if (S->type == TR_INT16) { uint16_t w = (uint16_t)llround(value); v = w; }
            else if (S->type == TR_INT32) { int32_t iv = (int32_t)llround(value); memcpy(&v, &iv, 4); }
            else { float fv = (float)value; memcpy(&v, &fv, 4); }
        }
        S->lock_addr[S->nlock] = r.addr;
        S->lock_val[S->nlock] = v;
        S->lock_size[S->nlock] = (uint8_t)vs;
        S->nlock++;
    }
    if (in) fclose(in);
    int n = S->nlock;
    pthread_mutex_unlock(&g_mu);
    if (n) ensure_freeze();
    return n;
}

/* Lock one known address (auto cheats from a saved report / pointer chain). */
int tr_lock_addr(int slot, int type, uint64_t addr, double value)
{
    if (slot < 0 || slot >= TR_SLOTS) return -1;
    uint32_t v;
    if (type == TR_INT32) { int32_t iv = (int32_t)llround(value); memcpy(&v, &iv, 4); }
    else { float fv = (float)value; memcpy(&v, &fv, 4); }
    pthread_mutex_lock(&g_mu);
    tr_slot *S = &g_slot[slot];
    S->type = type;
    S->nlock = 1; S->lock_addr[0] = addr; S->lock_val[0] = v; S->lock_size[0] = 4; S->lock_writes = 0; S->lock_fail = 0;
    pthread_mutex_unlock(&g_mu);
    ensure_freeze();
    return 1;
}

void tr_unlock(int slot)
{
    if (slot < 0 || slot >= TR_SLOTS) return;
    pthread_mutex_lock(&g_mu);
    g_slot[slot].nlock = 0;
    pthread_mutex_unlock(&g_mu);
}

/* {locked addresses, writes done, failed reads/writes} */
void tr_status(int slot, int64_t out[3])
{
    out[0] = out[1] = out[2] = 0;
    if (slot < 0 || slot >= TR_SLOTS) return;
    pthread_mutex_lock(&g_mu);
    out[0] = g_slot[slot].nlock; out[1] = g_slot[slot].lock_writes; out[2] = g_slot[slot].lock_fail;
    pthread_mutex_unlock(&g_mu);
}

void tr_reset(int slot)
{
    if (slot < 0 || slot >= TR_SLOTS) return;
    pthread_mutex_lock(&g_mu);
    tr_slot *S = &g_slot[slot];
    if (S->have) unlink(S->path);
    S->have = 0; S->count = 0; S->path[0] = 0;
    pthread_mutex_unlock(&g_mu);
}

void tr_init(const char *dir)
{
    if (dir && *dir) snprintf(g_dir, sizeof g_dir, "%s", dir);
    for (int s = 0; s < TR_SLOTS; s++) { char p[600]; for (int g = 0; g < 10; g++) { slot_path(s, g, p, sizeof p); unlink(p); } }
}

/* ------------------------------------------------------------ report */
typedef struct { char *buf; size_t cap, len; } sb;
static void sbf(sb *b, const char *fmt, ...)
{
    va_list ap; va_start(ap, fmt);
    va_list ap2; va_copy(ap2, ap);
    int need = vsnprintf(NULL, 0, fmt, ap2);
    va_end(ap2);
    if (need < 0) { va_end(ap); return; }
    if (b->len + (size_t)need + 1 > b->cap) {
        size_t nc = b->cap ? b->cap : 65536;
        while (nc < b->len + (size_t)need + 1) nc *= 2;
        char *nb = realloc(b->buf, nc);
        if (!nb) { va_end(ap); return; }
        b->buf = nb; b->cap = nc;
    }
    vsnprintf(b->buf + b->len, b->cap - b->len, fmt, ap);
    va_end(ap);
    b->len += (size_t)need;
}

/* level-1 pointer candidates: qwords in the exe image that point into
 * [addr - 0x4000, addr]; base + offset is what an auto cheat can ship. */
static void ptr_scan(sb *b, uint64_t addr)
{
    if (!g_exe_lo || g_exe_hi <= g_exe_lo) { sbf(b, "    ptr: exe range unknown\n"); return; }
    uint8_t *buf = malloc(TR_CHUNK);
    int found = 0;
    for (uint64_t c = g_exe_lo; c < g_exe_hi && buf && found < 12; c += TR_CHUNK) {
        size_t n = (size_t)((g_exe_hi - c) < TR_CHUNK ? (g_exe_hi - c) : TR_CHUNK);
        if (rd(c, buf, n)) continue;
        for (size_t i = 0; i + 8 <= n && found < 12; i += 8) {
            uint64_t q; memcpy(&q, buf + i, 8);
            if (q <= addr && addr - q <= 0x4000) {
                sbf(b, "    ptr: exe+0x%llx -> 0x%llx +0x%llx\n",
                    (unsigned long long)(c + i - g_exe_lo), (unsigned long long)q, (unsigned long long)(addr - q));
                found++;
            }
        }
    }
    if (!found) sbf(b, "    ptr: no level-1 pointer in exe (needs level-2)\n");
    free(buf);
}

void tr_report_struct(char *out, size_t n);
char *tr_report(const char *const *names)
{
    sb b = { 0 };
    pthread_mutex_lock(&g_mu);
    tr_regions_refresh();
    uint64_t total = 0, arena = 0;
    for (int i = 0; i < g_nreg; i++) {
        total += g_reg[i].end - g_reg[i].start;
        if (strstr(g_reg[i].name, "w64heap")) arena += g_reg[i].end - g_reg[i].start;
    }
    sbf(&b, "RoTr.x trainer report (v5)\nexe 0x%llx-0x%llx regions=%d mapped=%llu MB arena=%llu MB\n",
        (unsigned long long)g_exe_lo, (unsigned long long)g_exe_hi, g_nreg,
        (unsigned long long)(total >> 20), (unsigned long long)(arena >> 20));
    pthread_mutex_unlock(&g_mu);
    { static char ln[4096]; tr_report_struct(ln, sizeof ln); sbf(&b, "%s\n", ln); }
    pthread_mutex_lock(&g_mu);
    for (int s = 0; s < TR_SLOTS; s++) {
        tr_slot *S = &g_slot[s];
        const char *nm = names && names[s] ? names[s] : "?";
        if (!S->have && !S->nlock) {          /* trainer-v2: say it was never scanned */
            if (names && names[s]) sbf(&b, "\n[%d] %s: no scan yet\n", s, nm);
            continue;
        }
        sbf(&b, "\n[%d] %s type=%s results=%lld locked=%d writes=%lld fail=%d\n", s, nm,
            S->type == TR_INT32 ? "int32" : S->type == TR_INT16 ? "int16" : "float", (long long)S->count, S->nlock,
            (long long)S->lock_writes, S->lock_fail);
        for (int i = 0; i < S->nlock; i++) {
            uint64_t a = S->lock_addr[i];
            uint32_t cur = 0; rd(a, &cur, S->lock_size[i] ? S->lock_size[i] : 4);
            sbf(&b, "  addr 0x%llx target=%g now=%g\n", (unsigned long long)a,
                as_double(S->type, S->lock_val[i]), as_double(S->type, cur));
            uint8_t blk[256];
            uint64_t base = (a & ~15ull) - 128;
            if (!rd(base, blk, sizeof blk)) {
                for (int row = 0; row < 16; row++) {
                    sbf(&b, "    %+05d:", (int)(base + (uint64_t)row * 16 - a));
                    for (int k = 0; k < 16; k++) sbf(&b, " %02x", blk[row * 16 + k]);
                    sbf(&b, "\n");
                }
            }
            if (i < 4) ptr_scan(&b, a);
        }
        if (!S->nlock && S->have == 1 && S->count > 0 && S->count <= 32) {
            uint64_t ad[32]; double vv[32];
            pthread_mutex_unlock(&g_mu);
            int n = tr_results(s, ad, vv, 32);
            pthread_mutex_lock(&g_mu);
            for (int i = 0; i < n; i++) sbf(&b, "  cand 0x%llx = %g\n", (unsigned long long)ad[i], vv[i]);
        }
    }
    pthread_mutex_unlock(&g_mu);
    if (!b.buf) return strdup("report: out of memory");
    return b.buf;
}

/* =====================================================================
 * trainer-v3: structure-aware cheats from the owner's CE table facts.
 *
 * The table hooks code (useless here: guest code is AOT-compiled), but its
 * scripts expose the data layout this build uses:
 *   godmode  48 8B 81 A8 02 00 00 66 0F 6E 40 28   mov rax,[rcx+2A8]; movd xmm0,[rax+28]
 *            -> owner P: [P+0x2A8] = health component H
 *               H+0x28 int32 health, H+0x2C float health, P+0x2C4 int32 max
 *               [[H+8]+0x20] != 0 marks the player (the script only heals then)
 *   ammo / items: word (int16) counts at node+0x0C, node = {next, id@8, count@C}
 *   skill points: int32 at obj+0x44
 * The AOB bytes are looked up in the mapped exe first; offsets are read
 * from the instructions found, so another build still works or says no.
 * ===================================================================== */

static uint64_t aob_find(const uint8_t *pat, const uint8_t *mask, size_t n)
{
    if (!g_exe_lo || g_exe_hi <= g_exe_lo || !n) return 0;
    uint8_t *buf = malloc(TR_CHUNK + 64);
    uint64_t hit = 0;
    for (uint64_t c = g_exe_lo; c < g_exe_hi && buf && !hit; c += TR_CHUNK) {
        size_t len = (size_t)((g_exe_hi - c) < TR_CHUNK + 64 ? (g_exe_hi - c) : TR_CHUNK + 64);
        if (rd(c, buf, len)) continue;
        for (size_t i = 0; i + n <= len && i < TR_CHUNK; i++) {
            size_t k = 0;
            while (k < n && (!mask[k] || buf[i + k] == pat[k])) k++;
            if (k == n) { hit = c + i; break; }
        }
    }
    free(buf);
    return hit;
}

typedef struct { uint64_t p, h; int32_t max; int player; int32_t last; int writes, banned, confirmed; int64_t win_t; } tr_actor;
static struct {
    int32_t off_hc, off_hp, off_max, off_flagp, off_flag; /* 0x2A8 0x28 0x2C4 0x8 0x20 */
    int ready, aob_ok;
    tr_actor act[1024];
    int nact, nplayer;
    int dmg_on; float dmg_mult;
    int god_on;
    int64_t dmg_hits, god_writes, scans, banned;
    pthread_t thr; int thr_on;
} g_hp;

/* Read the godmode instruction pair from the exe to confirm the offsets. */
int tr_struct_probe(void)
{
    static const uint8_t pat[] = { 0x48, 0x8B, 0x81, 0, 0, 0, 0, 0x66, 0x0F, 0x6E, 0x40, 0, 0x0F, 0x5B, 0xC0 };
    static const uint8_t msk[] = { 1, 1, 1, 0, 0, 0, 0, 1, 1, 1, 1, 0, 1, 1, 1 };
    g_hp.off_hc = 0x2A8; g_hp.off_hp = 0x28; g_hp.off_max = 0x2C4; g_hp.off_flagp = 0x8; g_hp.off_flag = 0x20;
    uint64_t a = aob_find(pat, msk, sizeof pat);
    if (a) {
        uint8_t b[16];
        if (!rd(a, b, sizeof b)) {
            int32_t d; memcpy(&d, b + 3, 4);
            if (d == 0x2A8) { g_hp.off_hc = d; g_hp.off_hp = b[11]; g_hp.aob_ok = 1; }
            else g_hp.aob_ok = 2; /* same code shape, different offset: use what the exe says */
            if (g_hp.aob_ok == 2) { g_hp.off_hc = d; g_hp.off_hp = b[11]; }
        }
    } else g_hp.aob_ok = 0;
    g_hp.ready = 1;
    return g_hp.aob_ok;
}

static int addr_in_regions(uint64_t a)
{
    int lo = 0, hi = g_nreg - 1;
    while (lo <= hi) {
        int m = (lo + hi) / 2;
        if (a < g_reg[m].start) hi = m - 1;
        else if (a >= g_reg[m].end) lo = m + 1;
        else return 1;
    }
    return 0;
}

typedef struct { uint8_t *buf; int n; } hp_ctx;

static int hp_run(uint64_t s, uint64_t e, void *vctx)
{
    hp_ctx *x = vctx;
    size_t over = (size_t)(g_hp.off_max > g_hp.off_hc ? g_hp.off_max : g_hp.off_hc) + 8;
    for (uint64_t c = s; c < e; c += TR_CHUNK) {
        size_t n = (size_t)((e - c) < TR_CHUNK ? (e - c) : TR_CHUNK);
        size_t want = n + over;
        if (rd(c, x->buf, want)) { want = n; if (rd(c, x->buf, n)) continue; }
        for (size_t i = 0; i + over <= want; i += 8) {
            uint64_t h; int32_t mx;
            /* trainer-v5: static tables inside the exe image matched (owner's
             * rotrx.11 report: every hit was 0x141..., max 122) */
            if (c + i >= g_exe_lo && c + i < g_exe_hi) continue;
            memcpy(&mx, x->buf + i + g_hp.off_max, 4);
            if (mx < 10 || mx > 100000) continue;
            memcpy(&h, x->buf + i + g_hp.off_hc, 8);
            if ((h & 7) || h < 0x10000 || h > 0x7fffffffffffull) continue;
            if (!addr_in_regions(h)) continue;
            uint8_t hb[0x40];
            if (rd(h, hb, sizeof hb)) continue;
            int32_t hp; float hf; uint64_t fp;
            memcpy(&hp, hb + g_hp.off_hp, 4); memcpy(&hf, hb + g_hp.off_hp + 4, 4);
            memcpy(&fp, hb + g_hp.off_flagp, 8);
            /* trainer-v4: hp 0 (+ 0.0f) matched any zeroed memory and the
             * owner's run healed random data; demand a live, mirrored value */
            /* trainer-v5: the game reads only the int at +0x28 (movd/cvtdq2ps);
             * the float at +0x2C is what the CE script also writes, not a
             * guaranteed mirror, so only ask it to be a sane float. */
            if (hp <= 0 || hp > mx || !(hf >= 0.0f && hf <= (float)mx + 1.0f)) continue;
            if ((fp & 3) || fp < 0x10000 || fp > 0x7fffffffffffull) continue;
            int32_t flag;
            if (rd(fp + (uint64_t)g_hp.off_flag, &flag, 4)) continue;
            if (x->n < (int)(sizeof g_hp.act / sizeof *g_hp.act)) {
                tr_actor *A = &g_hp.act[x->n++];
                A->p = c + i; A->h = h; A->max = mx; A->player = flag != 0; A->last = hp;
            }
        }
    }
    return 0;
}

/* Full structure scan; fills g_hp.act. Returns actors found (player count in *np). */
int tr_actors_scan(int *np)
{
    if (!g_hp.ready) tr_struct_probe();
    tr_regions_refresh();
    /* trainer-v5: keep what we learned (confirmed Lara, banned junk) across rescans */
    static tr_actor prev[1024];
    int nprev = g_hp.nact;
    memcpy(prev, g_hp.act, sizeof(tr_actor) * (size_t)nprev);
    hp_ctx x = { malloc(TR_CHUNK + 0x400), 0 };
    for (int i = 0; i < g_nreg && x.buf; i++) for_resident(g_reg[i].start, g_reg[i].end, hp_run, &x);
    free(x.buf);
    /* the same component can be reached twice; keep one entry per H */
    int n = 0, pl = 0;
    for (int i = 0; i < x.n; i++) {
        int dup = 0;
        for (int j = 0; j < n && !dup; j++) dup = g_hp.act[j].h == g_hp.act[i].h;
        if (dup) continue;
        g_hp.act[n++] = g_hp.act[i];
        if (g_hp.act[i].player) pl++;
    }
    for (int i = 0; i < n; i++) {
        g_hp.act[i].confirmed = 0; g_hp.act[i].banned = 0; g_hp.act[i].writes = 0; g_hp.act[i].win_t = 0;
        for (int j = 0; j < nprev; j++) if (prev[j].h == g_hp.act[i].h) {
            g_hp.act[i].confirmed = prev[j].confirmed; g_hp.act[i].banned = prev[j].banned;
            break;
        }
    }
    g_hp.nact = n; g_hp.nplayer = pl; g_hp.scans++;
    if (np) *np = pl;
    return n;
}

static void hp_write(uint64_t h, int32_t v)
{
    float f = (float)v;
    wr(h + (uint64_t)g_hp.off_hp, &v, 4);
    wr(h + (uint64_t)g_hp.off_hp + 4, &f, 4);
}

static void *hp_main(void *arg)
{
    (void)arg;
    int ticks = 0;
    while (g_hp.god_on || g_hp.dmg_on) {
        struct timespec ts = { 0, 50 * 1000 * 1000 };
        nanosleep(&ts, NULL);
        pthread_mutex_lock(&g_mu);
        /* enemies spawn and die: rescan every ~12 s while damage is on, or
         * when god mode has lost its player */
        if ((g_hp.dmg_on && ++ticks >= 240) || (g_hp.god_on && g_hp.nplayer == 0 && ++ticks >= 60)) {
            ticks = 0;
            int pl; tr_actors_scan(&pl);
        }
        struct timespec now; clock_gettime(CLOCK_MONOTONIC, &now);
        int64_t now_ms = (int64_t)now.tv_sec * 1000 + now.tv_nsec / 1000000;
        /* trainer-v4 safety: more than 2 "players" means the match is not
         * Lara -> heal nobody; an actor whose value keeps dropping right
         * after our write is not health -> ban it. */
        int nconf = 0;
        for (int i = 0; i < g_hp.nact; i++) if (g_hp.act[i].confirmed && !g_hp.act[i].banned) nconf++;
        int god_ok = nconf >= 1 && nconf <= 2;
        for (int i = 0; i < g_hp.nact; i++) {
            tr_actor *A = &g_hp.act[i];
            if (A->banned) continue;
            int32_t hp; float hf;
            if (rd(A->h + (uint64_t)g_hp.off_hp, &hp, 4) || rd(A->h + (uint64_t)g_hp.off_hp + 4, &hf, 4)) { A->banned = 1; continue; }
            if (hp < 0 || hp > A->max || !(hf >= 0.0f && hf <= (float)A->max + 1.0f)) { A->banned = 1; continue; }
            if (now_ms - A->win_t > 3000) { A->win_t = now_ms; A->writes = 0; }
            if (A->player) {
                /* trainer-v5: a player candidate becomes Lara only after it
                 * takes a real hit (drop of 1..max) while god mode waits */
                if (!A->confirmed && g_hp.god_on && hp < A->last && A->last - hp <= A->max) {
                    A->confirmed = 1;
                    nconf++;
                    god_ok = nconf >= 1 && nconf <= 2;
                }
                if (g_hp.god_on && god_ok && A->confirmed && hp < A->max) {
                    if (++A->writes > 15) { A->banned = 1; g_hp.banned++; continue; }
                    hp_write(A->h, A->max); g_hp.god_writes++; hp = A->max;
                }
            } else if (g_hp.dmg_on && hp < A->last && hp > 0) {
                if (++A->writes > 30) { A->banned = 1; g_hp.banned++; continue; }
                int32_t lost = A->last - hp;
                int32_t nv = A->last - (int32_t)((float)lost * g_hp.dmg_mult);
                if (nv < 0) nv = 0;
                hp_write(A->h, nv);
                g_hp.dmg_hits++;
                hp = nv;
            }
            A->last = hp;
        }
        pthread_mutex_unlock(&g_mu);
    }
    g_hp.thr_on = 0;
    return NULL;
}

static void hp_thread(void)
{
    if (g_hp.thr_on) return;
    g_hp.thr_on = 1;
    if (pthread_create(&g_hp.thr, NULL, hp_main, NULL) == 0) pthread_detach(g_hp.thr);
    else g_hp.thr_on = 0;
}

/* returns players found (0 = Lara not found), -1 when the exe code differs */
int tr_god(int on)
{
    pthread_mutex_lock(&g_mu);
    if (!on) { g_hp.god_on = 0; pthread_mutex_unlock(&g_mu); return 0; }
    int ok = tr_struct_probe();
    int pl = 0;
    tr_actors_scan(&pl);
    if (ok == 0) { pthread_mutex_unlock(&g_mu); return -1; }
    if (pl > 64) { pthread_mutex_unlock(&g_mu); return -2; }     /* trainer-v5: watch up to 64, heal only the one that gets hit */
    g_hp.god_on = 1;
    pthread_mutex_unlock(&g_mu);
    hp_thread();
    return pl;
}

int tr_damage(int on, float mult)
{
    pthread_mutex_lock(&g_mu);
    if (!on) { g_hp.dmg_on = 0; pthread_mutex_unlock(&g_mu); return 0; }
    int ok = tr_struct_probe();
    if (ok == 0) { pthread_mutex_unlock(&g_mu); return -1; }
    int pl = 0;
    int n = tr_actors_scan(&pl);
    if (n - pl > 200) { pthread_mutex_unlock(&g_mu); return -2; } /* trainer-v4: not a believable enemy list */
    g_hp.dmg_mult = mult < 1.5f ? 1.5f : mult;
    g_hp.dmg_on = 1;
    pthread_mutex_unlock(&g_mu);
    hp_thread();
    return n - pl;
}

/* {god on, dmg on, actors, players, god writes, damage hits, scans, aob} */
void tr_hp_status(int64_t out[8])
{
    pthread_mutex_lock(&g_mu);
    int conf = 0;
    for (int i = 0; i < g_hp.nact; i++) if (g_hp.act[i].confirmed && !g_hp.act[i].banned) conf++;
    out[0] = g_hp.god_on; out[1] = g_hp.dmg_on; out[2] = g_hp.nact; out[3] = conf ? conf : (g_hp.nplayer ? -g_hp.nplayer : 0);
    out[4] = g_hp.god_writes; out[5] = g_hp.dmg_hits; out[6] = g_hp.scans; out[7] = g_hp.aob_ok;
    pthread_mutex_unlock(&g_mu);
}

/* Items: after one count word is locked, walk its list (node = addr-0xC,
 * next at +0) and lock every plausible count to `value`. */
int tr_items_walk(int slot, int value)
{
    if (slot < 0 || slot >= TR_SLOTS) return -1;
    pthread_mutex_lock(&g_mu);
    tr_slot *S = &g_slot[slot];
    int base = S->nlock;
    uint64_t seeds[64]; int ns = 0;
    for (int i = 0; i < base && ns < 64; i++) seeds[ns++] = S->lock_addr[i];
    for (int si = 0; si < ns; si++) {
        uint64_t node = seeds[si] - 0x0C;
        for (int hop = 0; hop < 400 && S->nlock < TR_MAX_LOCK; hop++) {
            uint8_t nb[16];
            if (rd(node, nb, sizeof nb)) break;
            uint64_t next; uint16_t cnt; uint32_t id;
            memcpy(&next, nb, 8); memcpy(&id, nb + 8, 4); memcpy(&cnt, nb + 12, 2);
            uint64_t ca = node + 0x0C;
            int seen = 0;
            for (int k = 0; k < S->nlock && !seen; k++) seen = S->lock_addr[k] == ca;
            if (!seen && id != 0 && cnt <= 9999) {
                S->lock_addr[S->nlock] = ca;
                S->lock_val[S->nlock] = (uint16_t)value;
                S->lock_size[S->nlock] = 2;
                S->nlock++;
            }
            if (!next || (next & 7) || next == node) break;
            node = next;
        }
    }
    int added = S->nlock - base;
    pthread_mutex_unlock(&g_mu);
    if (S->nlock) ensure_freeze();
    return added;
}

void tr_report_struct(char *out, size_t n)
{
    int64_t st[8]; tr_hp_status(st);
    size_t used = 0;
    snprintf(out, n, "struct: aob=%s hc=+0x%x hp=+0x%x max=+0x%x actors=%lld players=%lld god=%lld/%lld dmg=%lld/%lld scans=%lld",
             st[7] == 1 ? "match" : st[7] == 2 ? "match-new-offset" : "NOT FOUND", g_hp.off_hc, g_hp.off_hp, g_hp.off_max,
             (long long)st[2], (long long)st[3], (long long)st[0], (long long)st[4], (long long)st[1], (long long)st[5],
             (long long)st[6]);
    used = strlen(out);
    pthread_mutex_lock(&g_mu);
    used += (size_t)snprintf(out + used, n > used ? n - used : 0, " banned=%lld", (long long)g_hp.banned);
    for (int i = 0; i < g_hp.nact && i < 16 && used + 120 < n; i++) {
        tr_actor *A = &g_hp.act[i];
        int32_t hp = -1; rd(A->h + (uint64_t)g_hp.off_hp, &hp, 4);
        used += (size_t)snprintf(out + used, n - used, "\n  actor P=0x%llx H=0x%llx hp=%d max=%d %s%s",
                                 (unsigned long long)A->p, (unsigned long long)A->h, hp, A->max,
                                 A->player ? (A->confirmed ? "LARA" : "player?") : "enemy", A->banned ? " banned" : "");
    }
    pthread_mutex_unlock(&g_mu);
}
