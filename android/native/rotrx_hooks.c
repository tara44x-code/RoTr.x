/*
 * RoTr.x hooks-v1: FLiNG / Cheat Engine style cheats for an AOT build.
 *
 * A PC trainer patches x86 code; here the x86 code is compiled to ARM64 once
 * and locked, so patches cannot land. Instead the AOT compiler (jit/, see
 * `is_hook_pc`) emits a call to rotrx_hook() right before chosen guest
 * instructions, with the guest registers flushed to the SeCpu struct. The
 * callback does what the owner's CE table scripts do at the same spot, as a
 * plain data write, then the original instruction runs unchanged.
 *
 * Hook sites are found in the mapped exe by the table's byte patterns, so a
 * different game build just leaves that cheat "not found".
 *
 * Every cheat is off until the ⚡ panel turns it on; an off hook costs one
 * call and a flag test.
 */
#include <math.h>
#include <stdint.h>
#include <string.h>
#include <stdatomic.h>

#include "rotrx_hooks.h"
#include "rotrx_ct.h"
#include <stdlib.h>
#include <stdio.h>

extern int32_t w64_jit_set_hooks(const uint64_t *pcs, size_t n, void *cb);
extern void w64_jit_set_discover(int32_t on);
extern void w64_log_always(const char *fmt, ...);

typedef struct { const char *name; uint8_t pat[24]; uint8_t len; uint8_t at; } hk_site;

/* patterns from the owner's table "Rise of the Tomb Raider 1.0 build 0.0_64";
 * `at` = offset of the hooked instruction inside the pattern */
static const hk_site k_sites[HK_COUNT] = {
    [HK_GOD]    = { "god",    { 0x48, 0x8B, 0x81, 0xA8, 0x02, 0x00, 0x00, 0x66, 0x0F, 0x6E, 0x40, 0x28, 0x0F, 0x5B, 0xC0, 0x0F, 0x2F, 0xC1 }, 18, 0 },
    [HK_AMMO]   = { "ammo",   { 0x41, 0x0F, 0xB7, 0x40, 0x0C, 0xEB, 0x02, 0x33, 0xC0, 0x8B }, 10, 0 },
    [HK_ITEMS]  = { "items",  { 0x39, 0x48, 0x08, 0x74, 0x08, 0x48, 0x8B, 0x00, 0x48, 0x85, 0xC0, 0x75, 0xF3, 0x48, 0x85, 0xC0, 0x74, 0x05, 0x0F, 0xB7, 0x40, 0x0C, 0xC3 }, 23, 18 },
    [HK_SKILL]  = { "skill",  { 0x8B, 0x58, 0x44, 0x8B, 0x44, 0x24, 0x38, 0xC1, 0xE8, 0x06, 0xA8, 0x01 }, 12, 0 },
    [HK_RELOAD] = { "reload", { 0x8B, 0x8F, 0x88, 0x05, 0x00, 0x00, 0x0F, 0xB7, 0xC0, 0x89, 0x45, 0xE7 }, 12, 0 },
};

static uint64_t g_pc[HK_COUNT];
static atomic_int g_on[HK_COUNT];
static _Atomic float g_param[HK_COUNT];
static atomic_llong g_hits[HK_COUNT], g_writes[HK_COUNT];
static int g_found;

/* SeCpu starts with r[16] in x86 order: rax rcx rdx rbx rsp rbp rsi rdi r8..r15 */
#define R(cpu, i) (((uint64_t *)(cpu))[i])
enum { RAX = 0, RCX = 1, RBX = 3, RDI = 7, R8 = 8 };

static inline int ok_ptr(uint64_t p) { return p >= 0x10000 && p < 0x800000000000ull && !(p & 3); }

/* ---- discover-v1: health-store sites ----
 * In discovery mode every `mov [base+28h], r32` / `movd [base+28h], xmm` calls
 * us with a tagged argument. A store that LOWERS Lara's health (her component
 * is learned at the god site) is the game's damage write: it is remembered
 * (file + list) and from then on, before that store runs, the value register
 * is changed: Lara keeps her old health (god), other health components take
 * the loss x damage multiplier. Changing the source register is what makes the
 * game's own store write our value (state is reloaded after the hook). */
static _Atomic uint64_t g_lara_h;
typedef struct { uint64_t pc; uint8_t base, src, xmm; atomic_llong hits, blocked, boosted; } hk_dsite;
#define MAX_DSITES 32
static hk_dsite g_ds[MAX_DSITES];
static atomic_int g_nds;
static atomic_llong g_watch_hits;
static char g_sites_path[512];

static hk_dsite *dsite_find(uint64_t pc)
{
    int n = atomic_load(&g_nds);
    for (int i = 0; i < n; i++) if (g_ds[i].pc == pc) return &g_ds[i];
    return NULL;
}

static hk_dsite *dsite_add(uint64_t pc, int base, int src, int xmm, int persist)
{
    hk_dsite *d = dsite_find(pc);
    if (d) return d;
    int n = atomic_load(&g_nds);
    if (n >= MAX_DSITES) return NULL;
    d = &g_ds[n];
    d->pc = pc; d->base = (uint8_t)base; d->src = (uint8_t)src; d->xmm = (uint8_t)xmm;
    atomic_store(&g_nds, n + 1);
    if (persist && g_sites_path[0]) {
        FILE *f = fopen(g_sites_path, "a");
        if (f) { fprintf(f, "%llx %d %d %d\n", (unsigned long long)pc, base, src, xmm); fclose(f); }
    }
    w64_log_always("[rotrx] discover-v1 health store site 0x%llx base=%d src=%d xmm=%d", (unsigned long long)pc, base, src, xmm);
    return d;
}

static uint32_t site_get(void *cpu, const hk_dsite *d)
{
    if (d->xmm) return *(uint32_t *)((uint8_t *)cpu + 152 + 16 * d->src);
    return (uint32_t)R(cpu, d->src);
}

static void site_set(void *cpu, const hk_dsite *d, int32_t v)
{
    if (d->xmm) { *(int32_t *)((uint8_t *)cpu + 152 + 16 * d->src) = v; return; }
    R(cpu, d->src) = (uint64_t)(uint32_t)v;   /* a 32-bit register write zero-extends */
}

static void site_apply(void *cpu, hk_dsite *d)
{
    uint64_t H = R(cpu, d->base);
    if (!ok_ptr(H)) return;
    atomic_fetch_add_explicit(&d->hits, 1, memory_order_relaxed);
    int32_t old = *(int32_t *)(uintptr_t)(H + 0x28);
    int32_t nv = (int32_t)site_get(cpu, d);
    if (nv >= old || old <= 0 || old > 1000000) return;
    uint64_t X = *(uint64_t *)(uintptr_t)(H + 8);            /* health component shape */
    if (!ok_ptr(X)) return;
    int lara = H == atomic_load_explicit(&g_lara_h, memory_order_relaxed) || *(int32_t *)(uintptr_t)(X + 0x20) != 0;
    if (lara) {
        if (atomic_load_explicit(&g_on[HK_GOD], memory_order_relaxed)) {
            site_set(cpu, d, old);                             /* the hit never lands */
            atomic_fetch_add(&d->blocked, 1);
            atomic_fetch_add(&g_writes[HK_GOD], 1);
        }
    } else if (atomic_load_explicit(&g_on[HK_DAMAGE], memory_order_relaxed)) {
        float m = atomic_load_explicit(&g_param[HK_DAMAGE], memory_order_relaxed);
        int32_t v = old - (int32_t)lroundf((float)(old - nv) * (m < 1.0f ? 1.0f : m));
        if (v < 0) v = 0;
        site_set(cpu, d, v);
        atomic_fetch_add(&d->boosted, 1);
        atomic_fetch_add(&g_writes[HK_DAMAGE], 1);
    }
}

static void watch(void *cpu, uint64_t tag)
{
    atomic_fetch_add_explicit(&g_watch_hits, 1, memory_order_relaxed);
    uint64_t pc = tag & ((1ull << 48) - 1);
    int base = (int)((tag >> 56) & 15), src = (int)((tag >> 52) & 15), xmm = (int)((tag >> 62) & 1);
    hk_dsite *d = dsite_find(pc);
    if (!d) {
        uint64_t lh = atomic_load_explicit(&g_lara_h, memory_order_relaxed);
        if (!lh || R(cpu, base) != lh) return;
        hk_dsite probe = { .pc = pc, .base = (uint8_t)base, .src = (uint8_t)src, .xmm = (uint8_t)xmm };
        int32_t old = *(int32_t *)(uintptr_t)(lh + 0x28), nv = (int32_t)site_get(cpu, &probe);
        if (!(nv < old && old > 0)) return;                    /* only a health LOSS identifies the site */
        d = dsite_add(pc, base, src, xmm, 1);
        if (!d) return;
    }
    site_apply(cpu, d);
}

/* damage: last seen hp per enemy health component (lock-free, races are harmless) */
#define DMG_SLOTS 2048
static _Atomic uint64_t g_dmg_h[DMG_SLOTS];
static _Atomic int32_t g_dmg_last[DMG_SLOTS];

static void hook_god(void *cpu)
{
    uint64_t P = R(cpu, RCX);
    if (!ok_ptr(P)) return;
    uint64_t H = *(uint64_t *)(uintptr_t)(P + 0x2A8);
    if (!ok_ptr(H)) return;
    uint64_t X = *(uint64_t *)(uintptr_t)(H + 8);
    int32_t flag = ok_ptr(X) ? *(int32_t *)(uintptr_t)(X + 0x20) : 0;
    int32_t *hp = (int32_t *)(uintptr_t)(H + 0x28);
    float *hpf = (float *)(uintptr_t)(H + 0x2C);
    if (flag != 0) atomic_store_explicit(&g_lara_h, H, memory_order_relaxed);  /* discover-v1 */
    if (flag != 0) {
        /* player: exactly the table's godmode (hp = max, float mirror) */
        if (atomic_load_explicit(&g_on[HK_GOD], memory_order_relaxed)) {
            int32_t mx = *(int32_t *)(uintptr_t)(P + 0x2C4);
            if (mx > 0 && *hp < mx) { *hp = mx; *hpf = (float)mx; atomic_fetch_add(&g_writes[HK_GOD], 1); }
        }
        return;
    }
    /* enemy: scale every hp drop by the damage multiplier */
    if (!atomic_load_explicit(&g_on[HK_DAMAGE], memory_order_relaxed)) return;
    atomic_fetch_add(&g_hits[HK_DAMAGE], 1);
    uint32_t slot = (uint32_t)((H >> 4) * 0x9E3779B1u) % DMG_SLOTS;
    for (int probe = 0; probe < 8; probe++, slot = (slot + 1) % DMG_SLOTS) {
        uint64_t cur = atomic_load_explicit(&g_dmg_h[slot], memory_order_relaxed);
        if (cur == H) break;
        if (cur == 0) { atomic_store(&g_dmg_h[slot], H); atomic_store(&g_dmg_last[slot], *hp); return; }
        if (probe == 7) return;
    }
    int32_t last = atomic_load_explicit(&g_dmg_last[slot], memory_order_relaxed);
    int32_t now = *hp;
    if (now < last && now > 0) {
        float m = atomic_load_explicit(&g_param[HK_DAMAGE], memory_order_relaxed);
        int32_t nv = last - (int32_t)lroundf((float)(last - now) * (m < 1.0f ? 1.0f : m));
        if (nv < 0) nv = 0;
        *hp = nv; *hpf = (float)nv;
        atomic_fetch_add(&g_writes[HK_DAMAGE], 1);
        now = nv;
    }
    atomic_store_explicit(&g_dmg_last[slot], now, memory_order_relaxed);
}

static void hook_builtin(void *cpu, uint64_t pc);
static void hook_cb(void *cpu, uint64_t pc)
{
    if (pc >> 63) { watch(cpu, pc); return; }               /* discover-v1 tagged store */
    hk_dsite *d = dsite_find(pc);
    if (d) site_apply(cpu, d);                                /* a learned damage site */
    hook_builtin(cpu, pc);
    rotrx_ct_run(cpu, pc);          /* ct-v1: scripts from the imported .CT table */
}

static void hook_builtin(void *cpu, uint64_t pc)
{
    for (int i = 0; i < HK_COUNT; i++) {
        if (g_pc[i] != pc || !g_pc[i]) continue;
        atomic_fetch_add_explicit(&g_hits[i], 1, memory_order_relaxed);
        switch (i) {
        case HK_GOD:
            hook_god(cpu);
            break;
        case HK_AMMO:   /* movzx eax,word ptr [r8+0C] */
            if (atomic_load_explicit(&g_on[HK_AMMO], memory_order_relaxed) && ok_ptr(R(cpu, R8))) {
                uint16_t *c = (uint16_t *)(uintptr_t)(R(cpu, R8) + 0x0C);
                if (*c != 999) { *c = 999; atomic_fetch_add(&g_writes[i], 1); }
            }
            break;
        case HK_ITEMS:  /* movzx eax,word ptr [rax+0C], rax = found item node */
            if (atomic_load_explicit(&g_on[HK_ITEMS], memory_order_relaxed) && ok_ptr(R(cpu, RAX))) {
                uint16_t *c = (uint16_t *)(uintptr_t)(R(cpu, RAX) + 0x0C);
                if (*c != 999) { *c = 999; atomic_fetch_add(&g_writes[i], 1); }
            }
            break;
        case HK_SKILL:  /* mov ebx,[rax+44] */
            if (atomic_load_explicit(&g_on[HK_SKILL], memory_order_relaxed) && ok_ptr(R(cpu, RAX))) {
                int32_t *c = (int32_t *)(uintptr_t)(R(cpu, RAX) + 0x44);
                if (*c < 99) { *c = 99; atomic_fetch_add(&g_writes[i], 1); }
            }
            break;
        case HK_RELOAD: /* mov ecx,[rdi+588] = magazine */
            if (atomic_load_explicit(&g_on[HK_RELOAD], memory_order_relaxed) && ok_ptr(R(cpu, RDI))) {
                int32_t *c = (int32_t *)(uintptr_t)(R(cpu, RDI) + 0x588);
                if (*c >= 0 && *c < 99) { *c = 99; atomic_fetch_add(&g_writes[i], 1); }
            }
            break;
        }
        return;
    }
}

static uint64_t find(const uint8_t *img, size_t size, const hk_site *s, int *nmatch)
{
    uint64_t first = 0;
    *nmatch = 0;
    if (size < s->len) return 0;
    for (size_t i = 0; i + s->len <= size; i++) {
        if (img[i] != s->pat[0] || memcmp(img + i, s->pat, s->len) != 0) continue;
        if (!first) first = (uint64_t)i;
        (*nmatch)++;
    }
    return *nmatch ? first + s->at : 0;
}

void rotrx_hooks_setup(uint64_t base, size_t size)
{
    const uint8_t *img = (const uint8_t *)(uintptr_t)base;
    uint64_t pcs[HK_COUNT + 32 + 64];
    size_t n = 0;
    g_found = 0;
    /* ct-only-v1: owner's choice "CT table only": none of our own hooks,
     * learned sites or discovery are registered, only the imported table */
    const char *co = getenv("ROTRX_CT_ONLY");
    int ct_only = co && *co == '1';
    if (ct_only) w64_log_always("[rotrx] ct-only-v1: built-in hooks, learned sites and discovery are off");
    for (int i = 0; i < HK_COUNT && !ct_only; i++) {
        g_pc[i] = 0;
        if (!k_sites[i].len) continue;     /* HK_DAMAGE shares the god site */
        int nm = 0;
        uint64_t off = find(img, size, &k_sites[i], &nm);
        if (off) {
            g_pc[i] = base + off;
            pcs[n++] = g_pc[i];
            g_found |= 1 << i;
        }
        w64_log_always("[rotrx] hooks-v1 %s %s at 0x%llx (matches=%d)", k_sites[i].name,
                       off ? "found" : "NOT FOUND", (unsigned long long)g_pc[i], nm);
    }
    if (g_found & (1 << HK_GOD)) g_found |= 1 << HK_DAMAGE;
    /* discover-v1: learned damage sites from earlier sessions + discovery switch */
    const char *sp = getenv("ROTRX_SITES_PATH");
    if (sp && *sp && !ct_only) {
        snprintf(g_sites_path, sizeof g_sites_path, "%s", sp);
        FILE *f = fopen(sp, "r");
        unsigned long long spc; int b, sr, x;
        while (f && fscanf(f, "%llx %d %d %d", &spc, &b, &sr, &x) == 4 && n < HK_COUNT + 32) {
            if (spc < base || spc >= base + size || b < 0 || b > 15 || sr < 0 || sr > 15) continue;
            if (dsite_add(spc, b, sr, x, 0)) pcs[n++] = spc;
        }
        if (f) fclose(f);
        w64_log_always("[rotrx] discover-v1 loaded %d learned site(s)", atomic_load(&g_nds));
    }
    const char *dv = getenv("ROTRX_DISCOVER");
    int discover = dv && *dv == '1' && !ct_only;
    w64_jit_set_discover(discover);
    if (discover) w64_log_always("[rotrx] discover-v1 ON: stores to [reg+28h] are watched");

    /* ct-v1: the owner's imported table (path set by the game activity) */
    const char *ct = getenv("ROTRX_CT_PATH");
    if (ct && *ct) {
        int nc = rotrx_ct_load(ct, base, size, pcs + n, 64);
        n += (size_t)nc;
        w64_log_always("[rotrx] ct-v1 table %s: %d script(s), %d hookable", ct, rotrx_ct_count(), nc);
        for (int i = 0; i < rotrx_ct_count(); i++)
            w64_log_always("[rotrx] ct-v1 [%d] %s %s", i, rotrx_ct_name(i), rotrx_ct_why(i)[0] ? rotrx_ct_why(i) : "ok");
    }
    int set = w64_jit_set_hooks(pcs, n, (void *)hook_cb);
    w64_log_always("[rotrx] hooks-v1 registered %d hook(s), mask=0x%x", set, g_found);
}

void rotrx_hook_enable(int id, int on, float param)
{
    if (id < 0 || id >= HK_COUNT) return;
    atomic_store(&g_param[id], param);
    atomic_store(&g_on[id], on ? 1 : 0);
}

int rotrx_hooks_found(void) { return g_found; }

int rotrx_sites_report(char *out, size_t n)
{
    int k = snprintf(out, n, "discover-v1 watch=%lld lara=0x%llx sites=%d", (long long)atomic_load(&g_watch_hits),
                     (unsigned long long)atomic_load(&g_lara_h), atomic_load(&g_nds));
    for (int i = 0; i < atomic_load(&g_nds) && k > 0 && (size_t)k < n; i++)
        k += snprintf(out + k, n - (size_t)k, "\n  site 0x%llx base=%d src=%d xmm=%d hits=%lld blocked=%lld boosted=%lld",
                      (unsigned long long)g_ds[i].pc, g_ds[i].base, g_ds[i].src, g_ds[i].xmm,
                      (long long)atomic_load(&g_ds[i].hits), (long long)atomic_load(&g_ds[i].blocked),
                      (long long)atomic_load(&g_ds[i].boosted));
    return k;
}

void rotrx_hook_status(int id, long long out[3])
{
    out[0] = out[1] = out[2] = 0;
    if (id < 0 || id >= HK_COUNT) return;
    out[0] = (g_found >> id) & 1;
    out[1] = atomic_load(&g_hits[id == HK_DAMAGE ? HK_GOD : id]);
    out[2] = atomic_load(&g_writes[id]);
}
