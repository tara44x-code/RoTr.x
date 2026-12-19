/* CI test for RoTr.x ct-v1 with our own fixture table:
 *   cc -std=gnu11 -Iandroid/native tests/test_rotrx_ct.c android/native/rotrx_ct.c -lm */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "rotrx_ct.h"
#define CHECK(c) do { if (!(c)) { fprintf(stderr, "FAIL line %d: %s\n", __LINE__, #c); exit(1); } } while (0)
static uint8_t img[0x8000];
int main(int argc, char **argv)
{
    const char *path = argc > 1 ? argv[1] : "tests/fixtures/rotrx_selftest.ct";
    memset(img, 0xCC, sizeof img);
    const uint8_t hp[] = { 0x48,0x8B,0x81,0xA8,0x02,0x00,0x00,0x66,0x0F,0x6E,0x40,0x28 };
    const uint8_t li[] = { 0x39,0x48,0x08,0x74,0x08,0x48,0x8B,0x00 };
    memcpy(img + 0x1000, hp, sizeof hp); memcpy(img + 0x2000, li, sizeof li);
    uint64_t base = (uint64_t)(uintptr_t)img, pcs[16];
    int n = rotrx_ct_load(path, base, sizeof img, pcs, 16);
    for (int i = 0; i < rotrx_ct_count(); i++) printf("  [%d] %s : %s\n", i, rotrx_ct_name(i), rotrx_ct_why(i)[0] ? rotrx_ct_why(i) : "ok");
    CHECK(rotrx_ct_count() == 3 && n == 2);
    CHECK(strstr(rotrx_ct_why(2), "unsupported") != NULL);
    int has_hp = 0, has_li = 0;
    for (int i = 0; i < n; i++) { has_hp |= pcs[i] == base + 0x1000; has_li |= pcs[i] == base + 0x2002; }
    CHECK(has_hp && has_li);                                   /* "t_list+2:" offset honoured */

    uint64_t cpu[80]; memset(cpu, 0, sizeof cpu);
    static uint8_t P[0x400], H[0x40], X[0x40];
    uint64_t q; int32_t v; float f;
    q = (uint64_t)(uintptr_t)H; memcpy(P + 0x2A8, &q, 8); v = 250; memcpy(P + 0x2C4, &v, 4);
    q = (uint64_t)(uintptr_t)X; memcpy(H + 8, &q, 8); v = 1; memcpy(X + 0x20, &v, 4);
    v = 10; memcpy(H + 0x28, &v, 4);
    cpu[1] = (uint64_t)(uintptr_t)P; cpu[2] = 0xABCD;
    rotrx_ct_run(cpu, base + 0x1000);                          /* off: nothing */
    memcpy(&v, H + 0x28, 4); CHECK(v == 10);
    rotrx_ct_enable(0, 1); rotrx_ct_enable(1, 1); rotrx_ct_enable(2, 1);
    rotrx_ct_run(cpu, base + 0x1000);
    memcpy(&v, H + 0x28, 4); memcpy(&f, H + 0x2C, 4);
    printf("hp=%d f=%g rdx=%llx rax=%llx\n", v, f, (unsigned long long)cpu[2], (unsigned long long)cpu[0]);
    CHECK(v == 250 && f == 250.f && cpu[2] == 0xABCD && cpu[0] == 0);   /* game registers untouched */

    /* ---- ct-lock-v1 + ct-dmg-v1: heal only Lara, x5 for everyone else ---- */
    {
        static uint8_t E[0x400], EH[0x40], EX[0x40];
        q = (uint64_t)(uintptr_t)EH; memcpy(E + 0x2A8, &q, 8); v = 300; memcpy(E + 0x2C4, &v, 4);
        q = (uint64_t)(uintptr_t)EX; memcpy(EH + 8, &q, 8); v = 1; memcpy(EX + 0x20, &v, 4);   /* bear: flagged too */
        v = 300; memcpy(EH + 0x28, &v, 4);
        long long ex[7]; rotrx_ct_extra(0, ex); CHECK(ex[0] == 1);      /* object register found (rcx) */
        rotrx_ct_lock(0, 1);
        cpu[1] = (uint64_t)(uintptr_t)P;
        for (int k = 0; k < 130; k++) rotrx_ct_run(cpu, base + 0x1000); /* only Lara around */
        rotrx_ct_extra(0, ex); printf("lock state=%lld seen=%lld\n", ex[1], ex[2]); CHECK(ex[1] == 2);
        rotrx_ct_damage(0, 1, 5.0f);
        cpu[1] = (uint64_t)(uintptr_t)E;
        v = 150; memcpy(EH + 0x28, &v, 4);                              /* bear hurt: must stay hurt */
        rotrx_ct_run(cpu, base + 0x1000);                                /* first sight: remember 150 */
        memcpy(&v, EH + 0x28, 4); CHECK(v == 150);
        v = 140; memcpy(EH + 0x28, &v, 4);                              /* arrow: -10 */
        rotrx_ct_run(cpu, base + 0x1000);
        memcpy(&v, EH + 0x28, 4); printf("bear hp=%d (150-50)\n", v); CHECK(v == 100);
        v = 5; memcpy(H + 0x28, &v, 4); cpu[1] = (uint64_t)(uintptr_t)P;
        rotrx_ct_run(cpu, base + 0x1000);
        memcpy(&v, H + 0x28, 4); CHECK(v == 250);                       /* Lara still healed */
        rotrx_ct_extra(0, ex); CHECK(ex[4] == 1);
        /* learning with two characters around fails safely */
        rotrx_ct_lock(0, 1);
        for (int k = 0; k < 130; k++) { cpu[1] = (uint64_t)(uintptr_t)(k & 1 ? E : P); rotrx_ct_run(cpu, base + 0x1000); }
        rotrx_ct_extra(0, ex); CHECK(ex[1] == 3);
        rotrx_ct_lock(0, 0); rotrx_ct_damage(0, 0, 0);

        /* ---- ct-auto-v1: no button, Lara (seen first, still around) is picked alone ---- */
        rotrx_ct_damage(0, 1, 5.0f);
        v = 200; memcpy(EH + 0x28, &v, 4);
        for (int k = 0; k < 40; k++) {                                   /* Lara and bear both active */
            cpu[1] = (uint64_t)(uintptr_t)(k & 1 ? E : P);
            if (k == 21) { v = 190; memcpy(EH + 0x28, &v, 4); }         /* arrow on the bear: -10 */
            if (k == 22) { v = 7; memcpy(H + 0x28, &v, 4); }            /* bear hits Lara */
            rotrx_ct_run(cpu, base + 0x1000);
        }
        rotrx_ct_extra(0, ex);
        memcpy(&v, EH + 0x28, 4); printf("auto=%lld seen=%lld bear hp=%d (200-50)\n", ex[5], ex[6], v);
        CHECK(ex[5] == 1 && v == 150);                                   /* bear not healed, x5 */
        memcpy(&v, H + 0x28, 4); CHECK(v == 250);                       /* Lara healed */
        rotrx_ct_damage(0, 0, 0);
    }

    static uint8_t n1[0x20], n2[0x20];
    q = (uint64_t)(uintptr_t)n2; memcpy(n1, &q, 8); v = 4; memcpy(n1 + 8, &v, 4);
    q = 0; memcpy(n2, &q, 8); v = 8; memcpy(n2 + 8, &v, 4);
    uint16_t w = 3; memcpy(n2 + 12, &w, 2); v = 0; memcpy(n2 + 16, &v, 4);
    cpu[0] = (uint64_t)(uintptr_t)n1; cpu[1] = 8;
    rotrx_ct_run(cpu, base + 0x2002);
    memcpy(&w, n2 + 12, 2); memcpy(&v, n2 + 16, 4);
    printf("list counter=%u inc=%d\n", w, v);
    CHECK(w == 500 && v == 1);
    cpu[1] = 99; rotrx_ct_run(cpu, base + 0x2002);             /* not in list: stops at exit */
    cpu[0] = 0; rotrx_ct_run(cpu, base + 0x2002);              /* null list: fault counted, no crash */
    long long st[5];
    rotrx_ct_status(0, st); CHECK(st[0] == 1 && st[2] >= 1);
    rotrx_ct_status(2, st); CHECK(st[0] == 0);
    printf("PASS rotrx ct-v1\n");
    return 0;
}
