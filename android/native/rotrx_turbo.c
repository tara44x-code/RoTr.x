/*
 * RoTr.x turbo-v1: "Game Turbo" for the game process.
 *
 * Android's performance hint API (ADPF, NDK APerformanceHint, API 33+) lets a
 * game tell the scheduler how long each frame should take and how long it
 * really took; the system then raises CPU clocks for exactly those threads
 * instead of guessing. This is what Game Turbo / Game Booster style modes rely
 * on, without root.
 *
 * Once the game has drawn 300 frames, the busiest threads of this process
 * (by CPU time in /proc/self/task) join one hint session; every Present then
 * reports the real frame interval against the target of the FPS cap.
 * Loaded with dlsym so older Android versions just skip it.
 */
#include <dirent.h>
#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/types.h>
#include <time.h>
#include <unistd.h>

extern void w64_log_always(const char *fmt, ...);

typedef void *(*fn_get_manager)(void);
typedef void *(*fn_create_session)(void *mgr, const int32_t *tids, size_t n, int64_t target_ns);
typedef int (*fn_report)(void *session, int64_t actual_ns);
typedef int (*fn_update_target)(void *session, int64_t target_ns);

static void *g_session;
static fn_report g_report;
static fn_update_target g_update;
static int g_state;              /* 0 waiting, 1 running, -1 off/unavailable */
static unsigned long g_frames;
static uint64_t g_last_ns;
static int64_t g_target_ns;

static uint64_t now_ns(void)
{
    struct timespec ts; clock_gettime(CLOCK_MONOTONIC, &ts);
    return (uint64_t)ts.tv_sec * 1000000000ull + (uint64_t)ts.tv_nsec;
}

/* busiest threads by utime+stime */
static int top_threads(int32_t *out, int max)
{
    DIR *d = opendir("/proc/self/task");
    if (!d) return 0;
    struct { int32_t tid; unsigned long long t; } best[64];
    int nb = 0;
    struct dirent *e;
    while ((e = readdir(d))) {
        int tid = atoi(e->d_name);
        if (tid <= 0) continue;
        char p[64], buf[512];
        snprintf(p, sizeof p, "/proc/self/task/%d/stat", tid);
        FILE *f = fopen(p, "r");
        if (!f) continue;
        size_t r = fread(buf, 1, sizeof buf - 1, f);
        fclose(f);
        buf[r] = 0;
        char *q = strrchr(buf, ')');
        if (!q) continue;
        unsigned long long ut = 0, stt = 0;
        /* fields after ")": state(3) ... utime(14) stime(15) */
        int field = 2;
        for (char *s = q + 1; *s && field < 15; s++) {
            if (*s == ' ') {
                field++;
                if (field == 14) ut = strtoull(s + 1, NULL, 10);
                if (field == 15) stt = strtoull(s + 1, NULL, 10);
            }
        }
        if (nb < 64) { best[nb].tid = tid; best[nb].t = ut + stt; nb++; }
    }
    closedir(d);
    for (int i = 0; i < nb; i++)
        for (int j = i + 1; j < nb; j++)
            if (best[j].t > best[i].t) { __typeof__(best[0]) t = best[i]; best[i] = best[j]; best[j] = t; }
    int n = nb < max ? nb : max;
    for (int i = 0; i < n; i++) out[i] = best[i].tid;
    return n;
}

static void start_session(void)
{
    const char *on = getenv("ROTRX_TURBO");
    if (!on || *on != '1') { g_state = -1; return; }
    const char *fps = getenv("ROTRX_FPS_CAP");
    int cap = fps ? atoi(fps) : 60;
    if (cap < 30 || cap > 240) cap = 60;
    g_target_ns = 1000000000ll / cap;
    void *lib = dlopen("libandroid.so", RTLD_NOW);
    fn_get_manager gm = lib ? (fn_get_manager)dlsym(lib, "APerformanceHint_getManager") : NULL;
    fn_create_session cs = lib ? (fn_create_session)dlsym(lib, "APerformanceHint_createSession") : NULL;
    g_report = lib ? (fn_report)dlsym(lib, "APerformanceHint_reportActualWorkDuration") : NULL;
    g_update = lib ? (fn_update_target)dlsym(lib, "APerformanceHint_updateTargetWorkDuration") : NULL;
    if (!gm || !cs || !g_report) { g_state = -1; w64_log_always("[rotrx] turbo-v1 ADPF not available on this Android"); return; }
    void *mgr = gm();
    int32_t tids[6];
    int n = top_threads(tids, 6);
    g_session = mgr && n ? cs(mgr, tids, (size_t)n, g_target_ns) : NULL;
    if (!g_session) { g_state = -1; w64_log_always("[rotrx] turbo-v1 session refused (threads=%d)", n); return; }
    g_state = 1;
    w64_log_always("[rotrx] turbo-v1 ADPF session on: %d thread(s), target %d FPS", n, cap);
}

/* called once per Present from gfx/hp_d3d11.cpp */
void rotrx_turbo_frame(void)
{
    if (g_state < 0) return;
    uint64_t t = now_ns();
    uint64_t prev = g_last_ns;
    g_last_ns = t;
    if (++g_frames < 300) return;              /* let loading and shader warm-up pass */
    if (g_state == 0) { start_session(); return; }
    if (prev && t > prev) {
        int64_t dt = (int64_t)(t - prev);
        if (dt > 0 && dt < 1000000000ll) g_report(g_session, dt);
    }
}
