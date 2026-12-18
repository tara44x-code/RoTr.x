/* Host test for RoTr.x trainer-v1: a fake "game" heap in this process, then the
 * same scan flows the in-game panel uses. Build:
 *   cc -O2 -std=gnu11 -Iandroid/native tests/test_rotrx_trainer.c android/native/rotrx_trainer.c -lm -lpthread
 */
#define _GNU_SOURCE
#include <assert.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>
#include <sys/stat.h>
#include "rotrx_trainer.h"

#define CHECK(c) do { if (!(c)) { fprintf(stderr, "FAIL line %d: %s\n", __LINE__, #c); exit(1); } } while (0)

static void sleep_ms(int ms) { usleep(ms * 1000); }

int main(void)
{
    char dir[] = "/tmp/rotrx_tr_test";
    mkdir(dir, 0777);
    tr_init(dir);

    /* 8 MB anonymous "guest heap" with noise */
    size_t sz = 8u << 20;
    uint8_t *heap = mmap(NULL, sz, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    CHECK(heap != MAP_FAILED);
    srand(7);
    for (size_t i = 0; i < sz / 4; i++) ((uint32_t *)heap)[i] = (uint32_t)rand();
    /* plenty of decoys with the same numbers */
    for (int i = 0; i < 500; i++) ((int32_t *)heap)[1000 + i * 37] = 30;
    for (int i = 0; i < 500; i++) ((float *)heap)[300000 + i * 41] = 100.0f;

    /* the real values */
    int32_t *ammo = (int32_t *)(heap + 0x123450);
    float *health = (float *)(heap + 0x654320);
    *ammo = 30;
    *health = 100.0f;

    /* ---- ammo: exact int scans ---- */
    int64_t n = tr_first_exact(0, TR_INT32, 30);
    printf("ammo first: %lld\n", (long long)n);
    CHECK(n >= 501);
    *ammo = 29;
    n = tr_next(0, TR_CMP_EXACT, 29);
    printf("ammo next: %lld\n", (long long)n);
    CHECK(n >= 1);
    *ammo = 24;
    n = tr_next(0, TR_CMP_EXACT, 24);
    printf("ammo next2: %lld\n", (long long)n);
    CHECK(n == 1);
    uint64_t a[4]; double v[4];
    CHECK(tr_results(0, a, v, 4) == 1 && a[0] == (uint64_t)(uintptr_t)ammo && v[0] == 24);
    CHECK(tr_lock(0, TR_LOCK_VALUE, 999) == 1);
    sleep_ms(250);
    CHECK(*ammo == 999);
    *ammo = 5;               /* game spends ammo */
    sleep_ms(250);
    CHECK(*ammo == 999);     /* freeze restored it */
    int64_t st[3]; tr_status(0, st);
    printf("ammo lock: locked=%lld writes=%lld fail=%lld\n", (long long)st[0], (long long)st[1], (long long)st[2]);
    CHECK(st[0] == 1 && st[1] >= 2 && st[2] == 0);

    /* ---- health: unknown value, decreased / unchanged ---- */
    int64_t bytes = tr_snapshot(1);
    printf("snapshot bytes: %lld\n", (long long)bytes);
    CHECK(bytes >= (int64_t)sz);
    *health = 72.5f;                                     /* took damage */
    for (int i = 0; i < 2000; i++) ((float *)heap)[500000 + i] -= 1.0f; /* other floats that fell */
    n = tr_next(1, TR_CMP_DECREASED, 0);
    printf("health decreased: %lld\n", (long long)n);
    CHECK(n >= 1);
    for (int i = 0; i < 2000; i++) ((float *)heap)[500000 + i] += 3.0f; /* noise moves again */
    n = tr_next(1, TR_CMP_UNCHANGED, 0);
    printf("health unchanged: %lld\n", (long long)n);
    *health = 40.0f;
    n = tr_next(1, TR_CMP_DECREASED, 0);
    printf("health decreased2: %lld\n", (long long)n);
    CHECK(n >= 1 && n <= 64);
    int found = 0;
    uint64_t ha[64]; double hv[64];
    int k = tr_results(1, ha, hv, 64);
    for (int i = 0; i < k; i++) if (ha[i] == (uint64_t)(uintptr_t)health) found = 1;
    CHECK(found);
    *health = 100.0f;                                    /* regenerated */
    CHECK(tr_lock(1, TR_LOCK_CURRENT, 0) >= 1);
    *health = 10.0f;
    sleep_ms(250);
    printf("health after lock: %g\n", *health);
    CHECK(*health == 100.0f);

    /* ---- report ---- */
    const char *names[8] = { "ammo", "health" };
    char *r = tr_report(names);
    CHECK(r && strstr(r, "trainer report (v5)") && strstr(r, "[1] health"));
    printf("report bytes: %zu\n", strlen(r));
    free(r);

    /* ---- trainer-v3: structure cheats (CE-table layout) ---- */
    {
        uint8_t *exe = mmap(NULL, 1 << 16, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
        static const uint8_t god[] = { 0x48, 0x8B, 0x81, 0xA8, 0x02, 0x00, 0x00, 0x66, 0x0F, 0x6E, 0x40, 0x28, 0x0F, 0x5B, 0xC0 };
        memcpy(exe + 0x1234, god, sizeof god);
        tr_set_exe_range((uint64_t)(uintptr_t)exe, (uint64_t)(uintptr_t)exe + (1 << 16));
        CHECK(tr_struct_probe() == 1);
        uint8_t *P = heap + 0x700000, *H = heap + 0x710000, *X = heap + 0x720000;
        uint8_t *E = heap + 0x730000, *EH = heap + 0x740000, *EX = heap + 0x750000;
        uint64_t q; int32_t v; float f;
        q = (uint64_t)(uintptr_t)H; memcpy(P + 0x2A8, &q, 8); v = 100; memcpy(P + 0x2C4, &v, 4);
        q = (uint64_t)(uintptr_t)X; memcpy(H + 8, &q, 8); v = 1; memcpy(X + 0x20, &v, 4);
        v = 100; f = 100.f; memcpy(H + 0x28, &v, 4); memcpy(H + 0x2C, &f, 4);
        q = (uint64_t)(uintptr_t)EH; memcpy(E + 0x2A8, &q, 8); v = 200; memcpy(E + 0x2C4, &v, 4);
        q = (uint64_t)(uintptr_t)EX; memcpy(EH + 8, &q, 8); v = 0; memcpy(EX + 0x20, &v, 4);
        v = 200; f = 200.f; memcpy(EH + 0x28, &v, 4); memcpy(EH + 0x2C, &f, 4);
        int pl = 0;
        int na = tr_actors_scan(&pl);
        printf("actors=%d players=%d\n", na, pl);
        CHECK(pl >= 1 && na >= 2);
        CHECK(tr_god(1) >= 1);
        v = 35; f = 35.f; memcpy(H + 0x28, &v, 4); memcpy(H + 0x2C, &f, 4);   /* Lara hit */
        sleep_ms(200);
        memcpy(&v, H + 0x28, 4); memcpy(&f, H + 0x2C, 4);
        printf("god hp=%d %g\n", v, f);
        CHECK(v == 100 && f == 100.f);
        CHECK(tr_damage(1, 5.0f) >= 1);
        sleep_ms(120);
        v = 190; f = 190.f; memcpy(EH + 0x28, &v, 4); memcpy(EH + 0x2C, &f, 4); /* enemy loses 10 */
        sleep_ms(200);
        memcpy(&v, EH + 0x28, 4);
        printf("enemy hp after x5 damage=%d\n", v);
        CHECK(v == 150);
        int64_t hs[8]; tr_hp_status(hs);
        CHECK(hs[4] >= 1 && hs[5] >= 1);
        tr_god(0); tr_damage(0, 0);
        sleep_ms(150);

        /* items list: node {next, id, count:word} */
        uint8_t *n1 = heap + 0x760000, *n2 = heap + 0x760100, *n3 = heap + 0x760200;
        q = (uint64_t)(uintptr_t)n2; memcpy(n1, &q, 8); v = 11; memcpy(n1 + 8, &v, 4);
        q = (uint64_t)(uintptr_t)n3; memcpy(n2, &q, 8); v = 12; memcpy(n2 + 8, &v, 4);
        q = 0;                       memcpy(n3, &q, 8); v = 13; memcpy(n3 + 8, &v, 4);
        uint16_t w = 7; memcpy(n1 + 12, &w, 2); w = 3; memcpy(n2 + 12, &w, 2); w = 41; memcpy(n3 + 12, &w, 2);
        CHECK(tr_lock_addr(2, TR_INT32, (uint64_t)(uintptr_t)(n1 + 12), 0) == 1);
        tr_unlock(2);
        /* seed by a word scan like the panel does */
        int64_t c16 = tr_first_exact(3, TR_INT16, 7);
        printf("word scan 7: %lld\n", (long long)c16);
        CHECK(c16 >= 1);
        w = 6; memcpy(n1 + 12, &w, 2);
        c16 = tr_next(3, TR_CMP_EXACT, 6);
        printf("word next 6: %lld\n", (long long)c16);
        CHECK(c16 >= 1 && c16 <= 64);
        CHECK(tr_lock(3, TR_LOCK_VALUE, 999) >= 1);
        int added = tr_items_walk(3, 999);
        printf("items walk added=%d\n", added);
        sleep_ms(250);
        uint16_t a1, a2, a3; memcpy(&a1, n1 + 12, 2); memcpy(&a2, n2 + 12, 2); memcpy(&a3, n3 + 12, 2);
        printf("items now %u %u %u\n", a1, a2, a3);
        CHECK(a1 == 999 && a2 == 999 && a3 == 999);
        tr_unlock(3);
    }

    tr_unlock(0);
    *ammo = 3;
    sleep_ms(250);
    CHECK(*ammo == 3);
    tr_reset(0); tr_reset(1);
    printf("PASS rotrx trainer-v1\n");
    return 0;
}
