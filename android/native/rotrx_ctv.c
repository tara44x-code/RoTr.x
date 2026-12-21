/* RoTr.x ctv-v1: CT.ENGINE value entries in-process. See rotrx_ctv.h.
 *
 * Memory is only touched through process_vm_readv/writev on our own pid:
 * a bad pointer in a chain returns EFAULT instead of crashing the game.
 * The guest is identity-mapped, so CT addresses are host addresses. */
#define _GNU_SOURCE
#include "rotrx_ctv.h"
#include <ctype.h>
#include <errno.h>
#include <math.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/uio.h>
#include <time.h>
#include <unistd.h>

#define CTV_MAX 512
#define CTV_OFFS 16

typedef struct {
    char desc[96];
    int type, depth, custom, hex;
    char addr[160];
    char offs[CTV_OFFS][24];
    int noffs;
    char *raw;              /* scripts: original <CheatEntry> text, for export */
    int frozen;
    double fval;
    int has_orig;
    unsigned char orig[8];
    uint64_t orig_addr;
} ctv_entry;

static ctv_entry g_e[CTV_MAX];
static int g_n;
static uint64_t g_mod_lo, g_mod_hi;
static char g_mod_name[64] = "rottr.exe";
static pthread_mutex_t g_mu = PTHREAD_MUTEX_INITIALIZER;
static pthread_t g_thr;
static int g_thr_on;

/* ------------------------------------------------------------ memory */
int ctv_safe_read(uint64_t addr, void *dst, int n)
{
    if (!addr || n <= 0) return 0;
    struct iovec l = { dst, (size_t)n }, r = { (void *)(uintptr_t)addr, (size_t)n };
    return process_vm_readv(getpid(), &l, 1, &r, 1, 0) == n;
}
int ctv_safe_write(uint64_t addr, const void *src, int n)
{
    if (!addr || n <= 0) return 0;
    struct iovec l = { (void *)src, (size_t)n }, r = { (void *)(uintptr_t)addr, (size_t)n };
    if (process_vm_writev(getpid(), &l, 1, &r, 1, 0) == n) return 1;
    /* Some kernels refuse vm_writev to self; the page is readable (checked)
     * and guest data is RW, so a plain store is safe after a good read. */
    unsigned char probe[8];
    if (n <= 8 && ctv_safe_read(addr, probe, n)) { memcpy((void *)(uintptr_t)addr, src, (size_t)n); return 1; }
    return 0;
}

static int tsize(int t)
{
    switch (t) { case CTV_BYTE: return 1; case CTV_2: return 2; case CTV_4: return 4;
                 case CTV_8: return 8; case CTV_FLOAT: return 4; case CTV_DOUBLE: return 8; }
    return 0;
}
static double decode(int t, const unsigned char *b)
{
    switch (t) {
    case CTV_BYTE: return b[0];
    case CTV_2: { int16_t v; memcpy(&v, b, 2); return v; }
    case CTV_4: { int32_t v; memcpy(&v, b, 4); return v; }
    case CTV_8: { int64_t v; memcpy(&v, b, 8); return (double)v; }
    case CTV_FLOAT: { float v; memcpy(&v, b, 4); return v; }
    case CTV_DOUBLE: { double v; memcpy(&v, b, 8); return v; }
    }
    return 0;
}
static void encode(int t, double d, unsigned char *b)
{
    switch (t) {
    case CTV_BYTE: b[0] = (unsigned char)(long long)llround(d); break;
    case CTV_2: { int16_t v = (int16_t)llround(d); memcpy(b, &v, 2); break; }
    case CTV_4: { int32_t v = (int32_t)llround(d); memcpy(b, &v, 4); break; }
    case CTV_8: { int64_t v = (int64_t)llround(d); memcpy(b, &v, 8); break; }
    case CTV_FLOAT: { float v = (float)d; memcpy(b, &v, 4); break; }
    case CTV_DOUBLE: memcpy(b, &d, 8); break;
    }
}

/* ------------------------------------------------------------ address expressions
 * hex numbers, module names (game.exe / "game.exe"), + and -, [expr] pointer read. */
typedef struct { const char *s; size_t p; char err[96]; } ev;
static void ws(ev *e) { while (e->s[e->p] == ' ' || e->s[e->p] == '\t') e->p++; }
static int lower_eq(const char *a, size_t n, const char *b)
{
    if (strlen(b) != n) return 0;
    for (size_t i = 0; i < n; i++) if (tolower((unsigned char)a[i]) != tolower((unsigned char)b[i])) return 0;
    return 1;
}
static int sum(ev *e, uint64_t *out);
static int term(ev *e, uint64_t *out)
{
    ws(e);
    char c = e->s[e->p];
    if (c == '[') {
        e->p++;
        uint64_t a;
        if (!sum(e, &a)) return 0;
        ws(e);
        if (e->s[e->p] != ']') { snprintf(e->err, sizeof e->err, "missing ]"); return 0; }
        e->p++;
        uint64_t v = 0;
        if (!ctv_safe_read(a, &v, 8)) { snprintf(e->err, sizeof e->err, "pointer read failed"); return 0; }
        *out = v; return 1;
    }
    if (c == '(') {
        e->p++;
        if (!sum(e, out)) return 0;
        ws(e);
        if (e->s[e->p] != ')') { snprintf(e->err, sizeof e->err, "missing )"); return 0; }
        e->p++; return 1;
    }
    size_t b = e->p;
    if (c == '"') {
        size_t q = e->p + 1;
        while (e->s[q] && e->s[q] != '"') q++;
        if (!e->s[q]) { snprintf(e->err, sizeof e->err, "missing \""); return 0; }
        size_t n = q - (e->p + 1);
        const char *name = e->s + e->p + 1;
        e->p = q + 1;
        if (lower_eq(name, n, g_mod_name) && g_mod_lo) { *out = g_mod_lo; return 1; }
        snprintf(e->err, sizeof e->err, "unknown module %.*s", (int)(n > 40 ? 40 : n), name);
        return 0;
    }
    while (e->s[e->p] && (isalnum((unsigned char)e->s[e->p]) || strchr("_.$", e->s[e->p]))) e->p++;
    size_t n = e->p - b;
    if (!n) { snprintf(e->err, sizeof e->err, "empty term"); return 0; }
    const char *tok = e->s + b;
    if (n > 4 && lower_eq(tok + n - 4, 4, ".exe")) {
        if (lower_eq(tok, n, g_mod_name) && g_mod_lo) { *out = g_mod_lo; return 1; }
        snprintf(e->err, sizeof e->err, "unknown module %.*s", (int)(n > 40 ? 40 : n), tok);
        return 0;
    }
    if (n > 4 && lower_eq(tok + n - 4, 4, ".dll")) {
        snprintf(e->err, sizeof e->err, "module %.*s not available", (int)(n > 40 ? 40 : n), tok);
        return 0;
    }
    uint64_t v = 0;
    for (size_t i = 0; i < n; i++) {
        char h = tok[i];
        int d = isdigit((unsigned char)h) ? h - '0'
              : (h >= 'a' && h <= 'f') ? h - 'a' + 10 : (h >= 'A' && h <= 'F') ? h - 'A' + 10 : -1;
        if (d < 0) { snprintf(e->err, sizeof e->err, "unknown symbol %.*s", (int)(n > 40 ? 40 : n), tok); return 0; }
        v = v * 16 + (uint64_t)d;
    }
    *out = v; return 1;
}
static int sum(ev *e, uint64_t *out)
{
    uint64_t a;
    if (!term(e, &a)) return 0;
    for (;;) {
        ws(e);
        char c = e->s[e->p];
        if (c != '+' && c != '-') break;
        e->p++;
        uint64_t b;
        if (!term(e, &b)) return 0;
        a = c == '+' ? a + b : a - b;
    }
    *out = a; return 1;
}
int ctv_eval(const char *expr, uint64_t *out, char *err, int errlen)
{
    ev e = { expr, 0, "" };
    if (!sum(&e, out)) { if (err) snprintf(err, errlen, "%s", e.err); return 0; }
    ws(&e);
    if (e.s[e.p]) { if (err) snprintf(err, errlen, "unexpected text in address"); return 0; }
    return 1;
}
static int parse_off(const char *s, int64_t *o)
{
    while (*s == ' ') s++;
    int neg = 0;
    if (*s == '-') { neg = 1; s++; } else if (*s == '+') s++;
    if (!*s) return 0;
    uint64_t v = 0;
    for (; *s && *s != ' '; s++) {
        int d = isdigit((unsigned char)*s) ? *s - '0' : (*s >= 'a' && *s <= 'f') ? *s - 'a' + 10
              : (*s >= 'A' && *s <= 'F') ? *s - 'A' + 10 : -1;
        if (d < 0) return 0;
        v = v * 16 + (uint64_t)d;
    }
    *o = neg ? -(int64_t)v : (int64_t)v; return 1;
}
static int resolve(const ctv_entry *x, uint64_t *out, char *err, int errlen)
{
    if (!x->addr[0]) { snprintf(err, errlen, "no address"); return 0; }
    uint64_t a;
    if (!ctv_eval(x->addr, &a, err, errlen)) return 0;
    for (int i = x->noffs; i-- > 0;) {        /* CE: the offset nearest the base is LAST */
        uint64_t p = 0;
        if (!ctv_safe_read(a, &p, 8)) { snprintf(err, errlen, "pointer read failed"); return 0; }
        int64_t o;
        if (!parse_off(x->offs[i], &o)) { snprintf(err, errlen, "bad offset %s", x->offs[i]); return 0; }
        a = p + (uint64_t)o;
    }
    *out = a; return 1;
}

/* ------------------------------------------------------------ XML */
static const char *find_close(const char *p, const char *open, const char *close)
{   /* p points just after <open>; return the matching </close> */
    int depth = 1;
    size_t lo = strlen(open), lc = strlen(close);
    while (*p) {
        const char *a = strstr(p, open), *b = strstr(p, close);
        if (!b) return NULL;
        if (a && a < b) { depth++; p = a + lo; }
        else { if (--depth == 0) return b; p = b + lc; }
    }
    return NULL;
}
static void child_text(const char *s, const char *e, const char *tag, char *out, int n)
{   /* first <tag>..</tag> in [s,e), skipping nested CheatEntries */
    out[0] = 0;
    char o[48], c[48];
    snprintf(o, sizeof o, "<%s>", tag); snprintf(c, sizeof c, "</%s>", tag);
    const char *kids = strstr(s, "<CheatEntries>");
    const char *lim = kids && kids < e ? kids : e;
    const char *a = strstr(s, o);
    if (!a || a >= lim) return;
    a += strlen(o);
    const char *b = strstr(a, c);
    if (!b || b > e) return;
    int len = (int)(b - a);
    if (len >= n) len = n - 1;
    /* trim + unescape a few entities */
    while (len > 0 && isspace((unsigned char)*a)) { a++; len--; }
    while (len > 0 && isspace((unsigned char)a[len - 1])) len--;
    int j = 0;
    for (int i = 0; i < len && j < n - 1; i++) {
        if (!strncmp(a + i, "&quot;", 6)) { out[j++] = '"'; i += 5; }
        else if (!strncmp(a + i, "&amp;", 5)) { out[j++] = '&'; i += 4; }
        else if (!strncmp(a + i, "&lt;", 4)) { out[j++] = '<'; i += 3; }
        else if (!strncmp(a + i, "&gt;", 4)) { out[j++] = '>'; i += 3; }
        else out[j++] = a[i];
    }
    out[j] = 0;
}
static int type_of(const char *t, int group)
{
    if (group) return CTV_GROUP;
    if (!strcmp(t, "Byte")) return CTV_BYTE;
    if (!strcmp(t, "2 Bytes")) return CTV_2;
    if (!strcmp(t, "4 Bytes")) return CTV_4;
    if (!strcmp(t, "8 Bytes")) return CTV_8;
    if (!strcmp(t, "Float")) return CTV_FLOAT;
    if (!strcmp(t, "Double")) return CTV_DOUBLE;
    if (!strcmp(t, "Auto Assembler Script")) return CTV_SCRIPT;
    return CTV_OTHER;
}
static void read_entries(const char *s, const char *e, int depth)
{
    const char *p = s;
    while (g_n < CTV_MAX) {
        const char *a = strstr(p, "<CheatEntry>");
        if (!a || a >= e) break;
        const char *body = a + 12;
        const char *end = find_close(body, "<CheatEntry>", "</CheatEntry>");
        if (!end || end > e) break;
        ctv_entry *x = &g_e[g_n];
        memset(x, 0, sizeof *x);
        char t[64], gh[8];
        child_text(body, end, "Description", x->desc, sizeof x->desc);
        size_t dl = strlen(x->desc);   /* CE writes "Name" with quotes */
        if (dl >= 2 && x->desc[0] == '"' && x->desc[dl - 1] == '"') { memmove(x->desc, x->desc + 1, dl - 2); x->desc[dl - 2] = 0; }
        child_text(body, end, "VariableType", t, sizeof t);
        child_text(body, end, "GroupHeader", gh, sizeof gh);
        child_text(body, end, "Address", x->addr, sizeof x->addr);
        char hx[8]; child_text(body, end, "ShowAsHex", hx, sizeof hx); x->hex = hx[0] == '1';
        const char *kids = strstr(body, "<CheatEntries>");
        int has_kids = kids && kids < end;
        x->type = type_of(t, gh[0] == '1' || (!t[0] && has_kids));
        x->depth = depth;
        const char *os = strstr(body, "<Offsets>");
        const char *lim = has_kids ? kids : end;
        if (os && os < lim) {
            const char *oe = strstr(os, "</Offsets>");
            const char *q = os;
            while (oe && x->noffs < CTV_OFFS) {
                const char *o1 = strstr(q, "<Offset>");
                if (!o1 || o1 > oe) break;
                o1 += 8;
                const char *o2 = strstr(o1, "</Offset>");
                if (!o2 || o2 > oe) break;
                int len = (int)(o2 - o1); if (len > 23) len = 23;
                memcpy(x->offs[x->noffs], o1, (size_t)len); x->offs[x->noffs][len] = 0;
                x->noffs++; q = o2;
            }
        }
        if (x->type == CTV_SCRIPT) {
            size_t len = (size_t)(end + 13 - a);
            x->raw = malloc(len + 1);
            if (x->raw) { memcpy(x->raw, a, len); x->raw[len] = 0; }
        }
        if (!x->desc[0]) snprintf(x->desc, sizeof x->desc, "%s", x->addr[0] ? x->addr : "(no name)");
        g_n++;
        if (has_kids) {
            const char *ke = find_close(kids + 14, "<CheatEntries>", "</CheatEntries>");
            if (ke && ke < end) read_entries(kids + 14, ke, depth + 1);
        }
        p = end + 13;
    }
}

/* ------------------------------------------------------------ freeze thread */
static void *freeze_loop(void *arg)
{
    (void)arg;
    for (;;) {
        struct timespec ts = { 0, 100 * 1000 * 1000 };
        nanosleep(&ts, NULL);
        pthread_mutex_lock(&g_mu);
        for (int i = 0; i < g_n; i++) {
            ctv_entry *x = &g_e[i];
            if (!x->frozen) continue;
            uint64_t a; char err[64];
            if (!resolve(x, &a, err, sizeof err)) continue;   /* pointer not ready yet */
            unsigned char b[8];
            encode(x->type, x->fval, b);
            ctv_safe_write(a, b, tsize(x->type));
        }
        pthread_mutex_unlock(&g_mu);
    }
    return NULL;
}
static void ensure_thread(void)
{
    if (g_thr_on) return;
    if (pthread_create(&g_thr, NULL, freeze_loop, NULL) == 0) { pthread_detach(g_thr); g_thr_on = 1; }
}

/* ------------------------------------------------------------ API */
void ctv_set_module(uint64_t lo, uint64_t hi, const char *name)
{
    g_mod_lo = lo; g_mod_hi = hi;
    if (name && *name) snprintf(g_mod_name, sizeof g_mod_name, "%s", name);
}
int ctv_load(const char *path)
{
    FILE *f = fopen(path, "rb");
    if (!f) return -1;
    fseek(f, 0, SEEK_END); long n = ftell(f); fseek(f, 0, SEEK_SET);
    if (n <= 0 || n > (8 << 20)) { fclose(f); return -1; }
    char *buf = malloc((size_t)n + 1);
    if (!buf) { fclose(f); return -1; }
    size_t got = fread(buf, 1, (size_t)n, f); fclose(f); buf[got] = 0;
    pthread_mutex_lock(&g_mu);
    /* keep scanner-added entries across a reload */
    ctv_entry keep[64]; int nk = 0;
    for (int i = 0; i < g_n && nk < 64; i++) if (g_e[i].custom) keep[nk++] = g_e[i];
    for (int i = 0; i < g_n; i++) if (!g_e[i].custom) free(g_e[i].raw);
    g_n = 0;
    const char *ces = strstr(buf, "<CheatEntries>");
    if (ces) {
        const char *cee = find_close(ces + 14, "<CheatEntries>", "</CheatEntries>");
        if (cee) read_entries(ces + 14, cee, 0);
    }
    for (int i = 0; i < nk && g_n < CTV_MAX; i++) g_e[g_n++] = keep[i];
    int r = g_n;
    pthread_mutex_unlock(&g_mu);
    free(buf);
    return r;
}
int ctv_count(void) { return g_n; }
const char *ctv_desc(int i) { return i >= 0 && i < g_n ? g_e[i].desc : ""; }
int ctv_type(int i) { return i >= 0 && i < g_n ? g_e[i].type : 0; }
int ctv_depth(int i) { return i >= 0 && i < g_n ? g_e[i].depth : 0; }
int ctv_custom(int i) { return i >= 0 && i < g_n ? g_e[i].custom : 0; }

int ctv_read(int i, double *out, uint64_t *addr, char *err, int errlen)
{
    if (i < 0 || i >= g_n || !tsize(g_e[i].type)) { snprintf(err, errlen, "not a value"); return 0; }
    pthread_mutex_lock(&g_mu);
    uint64_t a; unsigned char b[8] = { 0 };
    int ok = resolve(&g_e[i], &a, err, errlen);
    if (ok && !ctv_safe_read(a, b, tsize(g_e[i].type))) { snprintf(err, errlen, "unreadable %llx", (unsigned long long)a); ok = 0; }
    if (ok) { *out = decode(g_e[i].type, b); if (addr) *addr = a; }
    pthread_mutex_unlock(&g_mu);
    return ok;
}
static int write_locked(ctv_entry *x, double v)
{
    uint64_t a; char err[64];
    if (!resolve(x, &a, err, sizeof err)) return 0;
    int n = tsize(x->type);
    if (!x->has_orig || x->orig_addr != a) {
        if (!ctv_safe_read(a, x->orig, n)) return 0;
        x->has_orig = 1; x->orig_addr = a;
    }
    unsigned char b[8];
    encode(x->type, v, b);
    return ctv_safe_write(a, b, n);
}
int ctv_write(int i, double v)
{
    if (i < 0 || i >= g_n || !tsize(g_e[i].type)) return 0;
    pthread_mutex_lock(&g_mu);
    int ok = write_locked(&g_e[i], v);
    if (ok && g_e[i].frozen) g_e[i].fval = v;
    pthread_mutex_unlock(&g_mu);
    return ok;
}
int ctv_freeze(int i, int on, double v)
{
    if (i < 0 || i >= g_n || !tsize(g_e[i].type)) return 0;
    pthread_mutex_lock(&g_mu);
    int ok = 1;
    if (on) { ok = write_locked(&g_e[i], v); g_e[i].fval = v; g_e[i].frozen = 1; }
    else g_e[i].frozen = 0;
    pthread_mutex_unlock(&g_mu);
    if (on) ensure_thread();
    return ok;
}
int ctv_frozen(int i, double *v)
{
    if (i < 0 || i >= g_n) return 0;
    if (v) *v = g_e[i].fval;
    return g_e[i].frozen;
}
int ctv_restore_all(void)
{
    int n = 0;
    pthread_mutex_lock(&g_mu);
    for (int i = 0; i < g_n; i++) {
        ctv_entry *x = &g_e[i];
        x->frozen = 0;
        if (x->has_orig && ctv_safe_write(x->orig_addr, x->orig, tsize(x->type))) n++;
        x->has_orig = 0;
    }
    pthread_mutex_unlock(&g_mu);
    return n;
}
int ctv_add(uint64_t addr, int type, const char *desc)
{
    if (!tsize(type)) return -1;
    pthread_mutex_lock(&g_mu);
    int r = -1;
    if (g_n < CTV_MAX) {
        ctv_entry *x = &g_e[g_n];
        memset(x, 0, sizeof *x);
        x->type = type; x->custom = 1;
        snprintf(x->addr, sizeof x->addr, "%llX", (unsigned long long)addr);
        snprintf(x->desc, sizeof x->desc, "%s", desc && *desc ? desc : x->addr);
        r = g_n++;
    }
    pthread_mutex_unlock(&g_mu);
    return r;
}
static void put_esc(FILE *f, const char *s)
{
    for (; *s; s++) {
        if (*s == '&') fputs("&amp;", f); else if (*s == '<') fputs("&lt;", f);
        else if (*s == '>') fputs("&gt;", f); else if (*s == '"') fputs("&quot;", f);
        else fputc(*s, f);
    }
}
static const char *type_name(int t)
{
    switch (t) { case CTV_BYTE: return "Byte"; case CTV_2: return "2 Bytes"; case CTV_4: return "4 Bytes";
                 case CTV_8: return "8 Bytes"; case CTV_FLOAT: return "Float"; case CTV_DOUBLE: return "Double"; }
    return "4 Bytes";
}
int ctv_export(const char *path)
{
    FILE *f = fopen(path, "wb");
    if (!f) return -1;
    fputs("<?xml version=\"1.0\" encoding=\"utf-8\"?>\r\n<CheatTable CheatEngineTableVersion=\"45\">\r\n  <CheatEntries>\r\n", f);
    int n = 0, id = 0;
    pthread_mutex_lock(&g_mu);
    for (int i = 0; i < g_n; i++) {
        ctv_entry *x = &g_e[i];
        if (x->type == CTV_SCRIPT && x->raw) { fputs("    ", f); fputs(x->raw, f); fputs("\r\n", f); n++; continue; }
        if (!tsize(x->type)) continue;   /* groups are flattened; values keep their own address */
        fprintf(f, "    <CheatEntry>\r\n      <ID>%d</ID>\r\n      <Description>\"", id++);
        put_esc(f, x->desc);
        fprintf(f, "\"</Description>\r\n");
        if (x->frozen) {
            char v[48];
            if (x->type == CTV_FLOAT || x->type == CTV_DOUBLE) snprintf(v, sizeof v, "%g", x->fval);
            else snprintf(v, sizeof v, "%lld", (long long)llround(x->fval));
            fprintf(f, "      <LastState Value=\"%s\" Activated=\"1\" RealAddress=\"%llX\"/>\r\n", v,
                    (unsigned long long)x->orig_addr);
        }
        if (x->hex) fputs("      <ShowAsHex>1</ShowAsHex>\r\n", f);
        fprintf(f, "      <VariableType>%s</VariableType>\r\n      <Address>", type_name(x->type));
        put_esc(f, x->addr);
        fputs("</Address>\r\n", f);
        if (x->noffs) {
            fputs("      <Offsets>\r\n", f);
            for (int k = 0; k < x->noffs; k++) fprintf(f, "        <Offset>%s</Offset>\r\n", x->offs[k]);
            fputs("      </Offsets>\r\n", f);
        }
        fputs("    </CheatEntry>\r\n", f);
        n++;
    }
    pthread_mutex_unlock(&g_mu);
    fputs("  </CheatEntries>\r\n</CheatTable>\r\n", f);
    fclose(f);
    return n;
}
