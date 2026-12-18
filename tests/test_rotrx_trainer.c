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
    CHECK(r && strstr(r, "trainer-v1 report") && strstr(r, "[1] health"));
    printf("report bytes: %zu\n", strlen(r));
    free(r);

    tr_unlock(0);
    *ammo = 3;
    sleep_ms(250);
    CHECK(*ammo == 3);
    tr_reset(0); tr_reset(1);
    printf("PASS rotrx trainer-v1\n");
    return 0;
}
