/* Host test for RoTr.x hooks-v1: fake exe with the table's byte patterns, fake
 * guest objects, the callback driven like the AOT would drive it.
 *   cc -std=gnu11 -Iandroid/native tests/test_rotrx_hooks.c android/native/rotrx_hooks.c -lm */
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "rotrx_hooks.h"
#include <stdint.h>

#define CHECK(c) do { if (!(c)) { fprintf(stderr, "FAIL line %d: %s\n", __LINE__, #c); exit(1); } } while (0)

static void (*g_cb)(void *, uint64_t);
static uint64_t g_pcs[16]; static size_t g_n;
int32_t w64_jit_set_hooks(const uint64_t *pcs, size_t n, void *cb)
{
    g_n = n; memcpy(g_pcs, pcs, n * 8); g_cb = (void (*)(void *, uint64_t))cb;
    return (int32_t)n;
}
static int g_discover;
void w64_jit_set_discover(int32_t on) { g_discover = on; }
void w64_log_always(const char *fmt, ...) { va_list ap; va_start(ap, fmt); vprintf(fmt, ap); va_end(ap); printf("\n"); }

static uint8_t *place(uint8_t *img, size_t off, const uint8_t *p, size_t n) { memcpy(img + off, p, n); return img + off; }

int main(void)
{
    static uint8_t img[0x10000];
    memset(img, 0xCC, sizeof img);
    static const uint8_t god[] = { 0x48, 0x8B, 0x81, 0xA8, 0x02, 0x00, 0x00, 0x66, 0x0F, 0x6E, 0x40, 0x28, 0x0F, 0x5B, 0xC0, 0x0F, 0x2F, 0xC1 };
    static const uint8_t ammo[] = { 0x41, 0x0F, 0xB7, 0x40, 0x0C, 0xEB, 0x02, 0x33, 0xC0, 0x8B };
    static const uint8_t items[] = { 0x39, 0x48, 0x08, 0x74, 0x08, 0x48, 0x8B, 0x00, 0x48, 0x85, 0xC0, 0x75, 0xF3, 0x48, 0x85, 0xC0, 0x74, 0x05, 0x0F, 0xB7, 0x40, 0x0C, 0xC3 };
    static const uint8_t skill[] = { 0x8B, 0x58, 0x44, 0x8B, 0x44, 0x24, 0x38, 0xC1, 0xE8, 0x06, 0xA8, 0x01 };
    place(img, 0x1000, god, sizeof god);
    place(img, 0x2000, ammo, sizeof ammo);
    place(img, 0x3000, items, sizeof items);
    place(img, 0x4000, skill, sizeof skill);   /* reload pattern left out on purpose */
    uint64_t base = (uint64_t)(uintptr_t)img;
    remove("/tmp/rotrx_sites_test.txt");
    setenv("ROTRX_SITES_PATH", "/tmp/rotrx_sites_test.txt", 1);
    setenv("ROTRX_DISCOVER", "1", 1);
    rotrx_hooks_setup(base, sizeof img);
    CHECK(g_discover == 1);
    CHECK(g_cb && g_n == 4);
    int f = rotrx_hooks_found();
    CHECK((f & (1 << HK_GOD)) && (f & (1 << HK_AMMO)) && (f & (1 << HK_ITEMS)) && (f & (1 << HK_SKILL)) && !(f & (1 << HK_RELOAD)) && (f & (1 << HK_DAMAGE)));
    uint64_t pc_god = base + 0x1000, pc_ammo = base + 0x2000, pc_items = base + 0x3000 + 18, pc_skill = base + 0x4000;
    int has_items = 0;
    for (size_t i = 0; i < g_n; i++) has_items |= g_pcs[i] == pc_items;
    CHECK(has_items);

    uint64_t cpu[64]; memset(cpu, 0, sizeof cpu);
    static uint8_t lara[0x400], lhc[0x40], lx[0x40], en[0x400], ehc[0x40], ex[0x40];
    uint64_t q; int32_t v; float fl;
    q = (uint64_t)(uintptr_t)lhc; memcpy(lara + 0x2A8, &q, 8); v = 120; memcpy(lara + 0x2C4, &v, 4);
    q = (uint64_t)(uintptr_t)lx; memcpy(lhc + 8, &q, 8); v = 1; memcpy(lx + 0x20, &v, 4);
    v = 40; fl = 40.f; memcpy(lhc + 0x28, &v, 4); memcpy(lhc + 0x2C, &fl, 4);
    q = (uint64_t)(uintptr_t)ehc; memcpy(en + 0x2A8, &q, 8); v = 300; memcpy(en + 0x2C4, &v, 4);
    q = (uint64_t)(uintptr_t)ex; memcpy(ehc + 8, &q, 8); v = 0; memcpy(ex + 0x20, &v, 4);
    v = 300; fl = 300.f; memcpy(ehc + 0x28, &v, 4); memcpy(ehc + 0x2C, &fl, 4);

    /* off: nothing changes */
    cpu[1] = (uint64_t)(uintptr_t)lara; g_cb(cpu, pc_god);
    memcpy(&v, lhc + 0x28, 4); CHECK(v == 40);

    rotrx_hook_enable(HK_GOD, 1, 0);
    g_cb(cpu, pc_god);
    memcpy(&v, lhc + 0x28, 4); memcpy(&fl, lhc + 0x2C, 4);
    printf("god: lara hp=%d %g\n", v, fl);
    CHECK(v == 120 && fl == 120.f);
    cpu[1] = (uint64_t)(uintptr_t)en; g_cb(cpu, pc_god);
    memcpy(&v, ehc + 0x28, 4); CHECK(v == 300);            /* enemies are never healed */

    rotrx_hook_enable(HK_DAMAGE, 1, 5.0f);
    g_cb(cpu, pc_god);                                       /* first sight: remember 300 */
    v = 290; fl = 290.f; memcpy(ehc + 0x28, &v, 4); memcpy(ehc + 0x2C, &fl, 4);
    g_cb(cpu, pc_god);
    memcpy(&v, ehc + 0x28, 4); memcpy(&fl, ehc + 0x2C, 4);
    printf("damage x5: enemy hp=%d %g\n", v, fl);
    CHECK(v == 250 && fl == 250.f);
    g_cb(cpu, pc_god);                                       /* no new hit: unchanged */
    memcpy(&v, ehc + 0x28, 4); CHECK(v == 250);
    cpu[1] = (uint64_t)(uintptr_t)lara; v = 60; memcpy(lhc + 0x28, &v, 4);
    g_cb(cpu, pc_god);
    memcpy(&v, lhc + 0x28, 4); CHECK(v == 120);              /* player never takes x5 */

    static uint8_t mag[0x40], node[0x40], sk[0x80];
    uint16_t w = 12; memcpy(mag + 0x0C, &w, 2); cpu[8] = (uint64_t)(uintptr_t)mag;
    g_cb(cpu, pc_ammo); memcpy(&w, mag + 0x0C, 2); CHECK(w == 12);
    rotrx_hook_enable(HK_AMMO, 1, 0);
    g_cb(cpu, pc_ammo); memcpy(&w, mag + 0x0C, 2); printf("ammo=%u\n", w); CHECK(w == 999);
    w = 5; memcpy(node + 0x0C, &w, 2); cpu[0] = (uint64_t)(uintptr_t)node;
    rotrx_hook_enable(HK_ITEMS, 1, 0);
    g_cb(cpu, pc_items); memcpy(&w, node + 0x0C, 2); printf("item=%u\n", w); CHECK(w == 999);
    v = 2; memcpy(sk + 0x44, &v, 4); cpu[0] = (uint64_t)(uintptr_t)sk;
    rotrx_hook_enable(HK_SKILL, 1, 0);
    g_cb(cpu, pc_skill); memcpy(&v, sk + 0x44, 4); printf("skill=%d\n", v); CHECK(v == 99);

    /* ---- discover-v1: learn the damage store from Lara's hit ---- */
    {
        uint64_t store_pc = base + 0x6000;
        /* tag: mov [rbx+28h], esi  -> base=3 (rbx), src=6 (esi) */
        uint64_t tag = (1ull << 63) | (3ull << 56) | (6ull << 52) | store_pc;
        rotrx_hook_enable(HK_GOD, 1, 0);
        rotrx_hook_enable(HK_DAMAGE, 1, 5.0f);
        v = 120; memcpy(lhc + 0x28, &v, 4);
        cpu[1] = (uint64_t)(uintptr_t)lara; g_cb(cpu, pc_god);           /* god site learns Lara's component */
        uint64_t unrelated[8] = {0}; int32_t uv = 50; memcpy((uint8_t *)unrelated + 0x28, &uv, 4);
        cpu[3] = (uint64_t)(uintptr_t)unrelated; cpu[6] = 40; g_cb(cpu, tag);   /* other struct: ignored */
        CHECK(cpu[6] == 40);
        cpu[3] = (uint64_t)(uintptr_t)lhc; cpu[6] = 70;                  /* bear hit: 120 -> 70 */
        g_cb(cpu, tag);
        printf("discover: store value after hook=%llu (old 120)\n", (unsigned long long)cpu[6]);
        CHECK(cpu[6] == 120);                                              /* the hit never lands */
        static uint8_t ehc2[0x40], ex2[0x40];
        q = (uint64_t)(uintptr_t)ex2; memcpy(ehc2 + 8, &q, 8); v = 0; memcpy(ex2 + 0x20, &v, 4);
        v = 400; memcpy(ehc2 + 0x28, &v, 4);
        cpu[3] = (uint64_t)(uintptr_t)ehc2; cpu[6] = 380;                /* arrow: 400 -> 380 */
        g_cb(cpu, tag);
        printf("discover: enemy store value=%llu (x5 of 20 = 300)\n", (unsigned long long)cpu[6]);
        CHECK(cpu[6] == 300);
        char rep[1024]; rotrx_sites_report(rep, sizeof rep); printf("%s\n", rep);
        FILE *sf = fopen("/tmp/rotrx_sites_test.txt", "r");
        CHECK(sf != NULL);
        unsigned long long spc; int b, sr, x;
        CHECK(fscanf(sf, "%llx %d %d %d", &spc, &b, &sr, &x) == 4 && spc == store_pc && b == 3 && sr == 6 && x == 0);
        fclose(sf);
        /* next boot without discovery: the learned site is a plain hook */
        setenv("ROTRX_DISCOVER", "0", 1);
        rotrx_hooks_setup(base, sizeof img);
        CHECK(g_discover == 0);
        int has_site = 0;
        for (size_t i = 0; i < g_n; i++) has_site |= g_pcs[i] == store_pc;
        CHECK(has_site);
        cpu[3] = (uint64_t)(uintptr_t)lhc; cpu[6] = 10;
        g_cb(cpu, store_pc);
        CHECK(cpu[6] == 120);                                              /* still blocked via plain pc */
    }

    cpu[0] = 0; g_cb(cpu, pc_items);                         /* null object: no crash */
    g_cb(cpu, base + 0x5555);                                /* unknown pc: ignored */
    long long st[3]; rotrx_hook_status(HK_GOD, st);
    printf("god status found=%lld hits=%lld writes=%lld\n", st[0], st[1], st[2]);
    CHECK(st[0] == 1 && st[1] >= 5 && st[2] >= 2);
    printf("PASS rotrx hooks-v1\n");
    return 0;
}
