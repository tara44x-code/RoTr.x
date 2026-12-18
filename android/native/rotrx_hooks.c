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

extern int32_t w64_jit_set_hooks(const uint64_t *pcs, size_t n, void *cb);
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
    uint64_t pcs[HK_COUNT + 64];
    size_t n = 0;
    g_found = 0;
    for (int i = 0; i < HK_COUNT; i++) {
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

void rotrx_hook_status(int id, long long out[3])
{
    out[0] = out[1] = out[2] = 0;
    if (id < 0 || id >= HK_COUNT) return;
    out[0] = (g_found >> id) & 1;
    out[1] = atomic_load(&g_hits[id == HK_DAMAGE ? HK_GOD : id]);
    out[2] = atomic_load(&g_writes[id]);
}
