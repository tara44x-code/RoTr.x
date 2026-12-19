/*
 * RoTr.x ct-v1: our own reader for Cheat Engine .CT tables (no CE code).
 *
 * A .CT "Auto Assembler" script finds code with aobscanmodule(), jumps from
 * there to a new block (newmem:), changes game data, then runs the original
 * instructions. Our game code is AOT-compiled, so the jump cannot be written.
 * Instead each script's injection point becomes an AOT hook (hooks-v1) and,
 * when the game reaches it, the newmem block is INTERPRETED here on a copy of
 * the guest registers. Only its memory writes reach the game; the copy is
 * thrown away and the game then runs its own instruction unchanged, exactly as
 * after a CE script's "originalcode:".
 *
 * Supported: aobscanmodule (with ??), "name+N:" injection offsets, alloc/label/
 * registersymbol/dealloc, data cells (dq/dd/dw/db) as shared symbols, and an
 * x86-64 subset: mov/movzx/movsx/movsxd/lea, add/sub/and/or/xor/inc/dec/neg,
 * cmp/test + jcc/jmp, push/pop, ret, nop, movd/movq/movss/cvtdq2ps/cvtsi2ss/
 * cvttss2si/cvtss2si/addss/subss/mulss/divss/xorps. Anything else marks the
 * script "unsupported" (never runs). Every memory access is range-checked and
 * a run is capped at 4096 steps.
 */
#include <ctype.h>
#include <math.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdatomic.h>

#include "rotrx_ct.h"

#define CT_MAX_SCRIPTS 64
#define CT_MAX_LINES 256
#define CT_MAX_LABELS 64
#define CT_MAX_CELLS 64

typedef struct { char name[48]; int line; } ct_label;
typedef struct { char name[48]; uint64_t value; } ct_cell;   /* shared data symbols */

typedef struct {
    char name[128];
    char aob_name[48];
    uint8_t pat[128], msk[128]; int plen;
    int inj_off;                 /* name+N: */
    uint64_t pc;                 /* hook pc in the exe, 0 = not found */
    int nlines;
    char *lines[CT_MAX_LINES];   /* code from entry label to end of [ENABLE] */
    ct_label labels[CT_MAX_LABELS]; int nlabels;
    int entry;                   /* line index of the entry label */
    int supported;
    char why[96];
    atomic_int on;
    atomic_llong hits, writes, faults;
    /* ct-lock-v1: run only for one object (e.g. Lara in a godmode script) */
    int obj_reg;                 /* base register of the script's first memory operand, -1 none */
    atomic_int lock_state;       /* 0 off, 1 learning, 2 locked, 3 several objects seen */
    _Atomic uint64_t lock_val;
    uint64_t learn[8]; int nlearn; atomic_int learn_hits;
    /* ct-dmg-v1: damage multiplier for every OTHER object at a locked site
     * (ROTTR health layout: H=[obj+2A8], int hp at H+28, float at H+2C) */
    atomic_int dmg_on; _Atomic float dmg_mult; atomic_llong dmg_hits;
    /* ct-auto-v1: automatic Lara for godmode scripts: the object seen
     * earliest that is still being seen (enemies appear later) */
    int is_god;
    struct { uint64_t obj; uint64_t first, last; } seen[64];
    int nseen;
    uint64_t tick;
    _Atomic uint64_t auto_obj;
    atomic_flag seen_lock;
} ct_script;

#define DMG_SLOTS 1024
static _Atomic uint64_t g_dh[DMG_SLOTS];
static _Atomic int32_t g_dlast[DMG_SLOTS];

static ct_script g_ct[CT_MAX_SCRIPTS];
static int g_nct;
static ct_cell g_cells[CT_MAX_CELLS];
static int g_ncells;
static uint64_t g_cellmem[CT_MAX_CELLS];   /* storage the cells point at */

/* ------------------------------------------------------------ text utils */
static void trim(char *s)
{
    char *p = s;
    while (*p && isspace((unsigned char)*p)) p++;
    if (p != s) memmove(s, p, strlen(p) + 1);
    size_t n = strlen(s);
    while (n && isspace((unsigned char)s[n - 1])) s[--n] = 0;
}

static void lower(char *s) { for (; *s; s++) *s = (char)tolower((unsigned char)*s); }

static char *xml_unescape(const char *a, const char *b)
{
    size_t n = (size_t)(b - a);
    char *o = malloc(n + 1), *w = o;
    for (const char *p = a; p < b;) {
        if (*p == '&') {
            if (!strncmp(p, "&lt;", 4)) { *w++ = '<'; p += 4; continue; }
            if (!strncmp(p, "&gt;", 4)) { *w++ = '>'; p += 4; continue; }
            if (!strncmp(p, "&amp;", 5)) { *w++ = '&'; p += 5; continue; }
            if (!strncmp(p, "&quot;", 6)) { *w++ = '"'; p += 6; continue; }
            if (!strncmp(p, "&apos;", 6)) { *w++ = '\''; p += 6; continue; }
        }
        *w++ = *p++;
    }
    *w = 0;
    return o;
}

/* ------------------------------------------------------------ registers */
typedef struct { uint64_t r[16]; uint8_t x[16][16]; int zf, sf, cf, of; uint64_t stack[32]; int sp; } vm;

static int reg_id(const char *s, int *size)
{
    static const char *r64[] = {"rax","rcx","rdx","rbx","rsp","rbp","rsi","rdi"};
    static const char *r32[] = {"eax","ecx","edx","ebx","esp","ebp","esi","edi"};
    static const char *r16[] = {"ax","cx","dx","bx","sp","bp","si","di"};
    static const char *r8[]  = {"al","cl","dl","bl","spl","bpl","sil","dil"};
    for (int i = 0; i < 8; i++) {
        if (!strcmp(s, r64[i])) { *size = 8; return i; }
        if (!strcmp(s, r32[i])) { *size = 4; return i; }
        if (!strcmp(s, r16[i])) { *size = 2; return i; }
        if (!strcmp(s, r8[i]))  { *size = 1; return i; }
    }
    if (s[0] == 'r' && isdigit((unsigned char)s[1])) {
        int n = atoi(s + 1);
        if (n < 8 || n > 15) return -1;
        const char *suf = s + 1; while (isdigit((unsigned char)*suf)) suf++;
        if (!*suf) *size = 8;
        else if (!strcmp(suf, "d")) *size = 4;
        else if (!strcmp(suf, "w")) *size = 2;
        else if (!strcmp(suf, "b") || !strcmp(suf, "l")) *size = 1;
        else return -1;
        return n;
    }
    return -1;
}

static int xmm_id(const char *s)
{
    if (strncmp(s, "xmm", 3) || !isdigit((unsigned char)s[3])) return -1;
    int n = atoi(s + 3);
    return n >= 0 && n < 16 ? n : -1;
}

static uint64_t rget(vm *v, int id, int sz)
{
    uint64_t x = v->r[id];
    return sz == 8 ? x : sz == 4 ? (uint32_t)x : sz == 2 ? (uint16_t)x : (uint8_t)x;
}

static void rset(vm *v, int id, int sz, uint64_t val)
{
    if (sz == 8 || sz == 4) v->r[id] = sz == 4 ? (uint32_t)val : val;   /* 32-bit writes zero-extend */
    else if (sz == 2) v->r[id] = (v->r[id] & ~0xFFFFull) | (uint16_t)val;
    else v->r[id] = (v->r[id] & ~0xFFull) | (uint8_t)val;
}

/* ------------------------------------------------------------ operands */
enum { OP_NONE, OP_REG, OP_XMM, OP_MEM, OP_IMM };
typedef struct { int kind, id, size; uint64_t addr; uint64_t imm; } opnd;

static ct_cell *cell_find(const char *n)
{
    for (int i = 0; i < g_ncells; i++) if (!strcmp(g_cells[i].name, n)) return &g_cells[i];
    return NULL;
}

static int parse_num(const char *s, uint64_t *out)
{
    if (!*s) return 0;
    if (!strncmp(s, "(float)", 7)) { float f = strtof(s + 7, NULL); uint32_t b; memcpy(&b, &f, 4); *out = b; return 1; }
    if (!strncmp(s, "(double)", 8)) { double d = strtod(s + 8, NULL); memcpy(out, &d, 8); return 1; }
    char *e;
    if (s[0] == '#') { *out = (uint64_t)strtoll(s + 1, &e, 10); return *e == 0; }
    if (s[0] == '-' && s[1] == '#') { *out = (uint64_t)(-strtoll(s + 2, &e, 10)); return *e == 0; }
    if (s[0] == '$') s++;
    if (!strncmp(s, "0x", 2)) s += 2;
    *out = strtoull(s, &e, 16);                       /* CE: plain numbers are hex */
    return *e == 0;
}

/* address expression inside [] : terms joined by + / - ; reg, reg*scale, number, symbol */
static int eval_addr(vm *v, const char *in, uint64_t *out)
{
    char buf[128]; snprintf(buf, sizeof buf, "%s", in);
    uint64_t acc = 0; int sign = 1; char *p = buf;
    while (*p) {
        while (*p == ' ') p++;
        if (*p == '+') { sign = 1; p++; continue; }
        if (*p == '-') { sign = -1; p++; continue; }
        char tok[64]; int n = 0;
        while (*p && *p != '+' && *p != '-' && n < 63) tok[n++] = *p++;
        tok[n] = 0; trim(tok);
        uint64_t val = 0; int sz;
        char *star = strchr(tok, '*');
        if (star) {
            *star = 0; char a[64], b[64];
            snprintf(a, sizeof a, "%s", tok); snprintf(b, sizeof b, "%s", star + 1); trim(a); trim(b);
            int id = reg_id(a, &sz); uint64_t sc;
            if (id < 0 || sz != 8 || !parse_num(b, &sc)) return 0;
            val = v->r[id] * sc;
        } else {
            int id = reg_id(tok, &sz);
            if (id >= 0) { if (sz != 8) return 0; val = v->r[id]; }
            else { ct_cell *c = cell_find(tok); if (c) val = c->value; else if (!parse_num(tok, &val)) return 0; }
        }
        acc += sign > 0 ? val : (uint64_t)(-(int64_t)val);
        sign = 1;
    }
    *out = acc;
    return 1;
}

static int parse_op(vm *v, const char *in, opnd *o)
{
    char s[128]; snprintf(s, sizeof s, "%s", in); trim(s);
    memset(o, 0, sizeof *o);
    int size = 0;
    const char *kw[] = {"byte", "word", "dword", "qword", "xmmword", "float", "double"};
    const int ks[] = {1, 2, 4, 8, 16, 4, 8};
    for (int i = 0; i < 7; i++) {
        size_t l = strlen(kw[i]);
        if (!strncmp(s, kw[i], l) && (s[l] == ' ' || s[l] == '[')) {
            size = ks[i];
            memmove(s, s + l, strlen(s + l) + 1); trim(s);
            if (!strncmp(s, "ptr", 3)) { memmove(s, s + 3, strlen(s + 3) + 1); trim(s); }
            break;
        }
    }
    char *lb = strchr(s, '[');
    if (lb) {
        char *rb = strrchr(s, ']');
        if (!rb) return 0;
        *rb = 0;
        o->kind = OP_MEM; o->size = size;
        return v ? eval_addr(v, lb + 1, &o->addr) : 1;
    }
    int sz;
    int id = reg_id(s, &sz);
    if (id >= 0) { o->kind = OP_REG; o->id = id; o->size = sz; return 1; }
    id = xmm_id(s);
    if (id >= 0) { o->kind = OP_XMM; o->id = id; o->size = 16; return 1; }
    ct_cell *c = cell_find(s);
    if (c) { o->kind = OP_IMM; o->imm = c->value; o->size = 8; return 1; }
    if (parse_num(s, &o->imm)) { o->kind = OP_IMM; return 1; }
    /* dry run: a symbol another script defines later (registersymbol) */
    if (!v && isalpha((unsigned char)s[0])) { o->kind = OP_IMM; o->size = 8; return 1; }
    return 0;
}

/* ------------------------------------------------------------ memory */
static int ok_mem(uint64_t a, int n)
{
    return a >= 0x10000 && a + (uint64_t)n <= 0x800000000000ull;
}

static int mread(uint64_t a, int n, uint64_t *out)
{
    if (!ok_mem(a, n)) return 0;
    uint64_t v = 0; memcpy(&v, (void *)(uintptr_t)a, (size_t)n); *out = v; return 1;
}

static int mwrite(ct_script *S, uint64_t a, int n, uint64_t val)
{
    if (!ok_mem(a, n)) return 0;
    memcpy((void *)(uintptr_t)a, &val, (size_t)n);
    int own = a >= (uint64_t)(uintptr_t)&g_cellmem[0] && a < (uint64_t)(uintptr_t)&g_cellmem[CT_MAX_CELLS];
    if (!own) atomic_fetch_add_explicit(&S->writes, 1, memory_order_relaxed);
    return 1;
}

static int get_val(vm *v, opnd *o, int size, uint64_t *out)
{
    switch (o->kind) {
    case OP_REG: *out = rget(v, o->id, o->size); return 1;
    case OP_IMM: *out = o->imm; return 1;
    case OP_MEM: return mread(o->addr, size, out);
    case OP_XMM: memcpy(out, v->x[o->id], 8); return 1;
    }
    return 0;
}

static void set_flags(vm *v, uint64_t res, int size, int cf, int of)
{
    uint64_t mask = size == 8 ? ~0ull : ((1ull << (size * 8)) - 1);
    res &= mask;
    v->zf = res == 0;
    v->sf = (int)((res >> (size * 8 - 1)) & 1);
    v->cf = cf; v->of = of;
}

/* ------------------------------------------------------------ interpreter */
static int find_label(ct_script *S, const char *n)
{
    for (int i = 0; i < S->nlabels; i++) if (!strcmp(S->labels[i].name, n)) return S->labels[i].line;
    return -1;
}

static int is_stop_label(const char *n)
{
    return !strcmp(n, "originalcode") || !strcmp(n, "exit") || !strcmp(n, "returnhere") || !strcmp(n, "code");
}

/* returns 1 ok, 0 = unsupported / fault (dry: parse-only check) */
static int exec_line(ct_script *S, vm *v, const char *line, int *pc, int dry)
{
    char ins[160]; snprintf(ins, sizeof ins, "%s", line);
    char *sp = ins; while (*sp && !isspace((unsigned char)*sp)) sp++;
    char mn[24] = {0}; snprintf(mn, sizeof mn, "%.*s", (int)(sp - ins), ins);
    char *args = sp; while (*args && isspace((unsigned char)*args)) args++;
    char a0[96] = {0}, a1[96] = {0};
    {
        int depth = 0; char *c = args, *split = NULL;
        for (; *c; c++) { if (*c == '[') depth++; else if (*c == ']') depth--; else if (*c == ',' && !depth) { split = c; break; } }
        if (split) { snprintf(a0, sizeof a0, "%.*s", (int)(split - args), args); snprintf(a1, sizeof a1, "%s", split + 1); }
        else snprintf(a0, sizeof a0, "%s", args);
        trim(a0); trim(a1);
    }
    opnd o0, o1;
    vm *pv = dry ? NULL : v;

#define P0() do { if (!parse_op(pv, a0, &o0)) return 0; } while (0)
#define P1() do { if (!parse_op(pv, a1, &o1)) return 0; } while (0)
#define SZ(o, other) ((o).size ? (o).size : ((other).size && (other).kind != OP_IMM ? (other).size : 4))

    if (!strcmp(mn, "nop")) return 1;
    if (!strcmp(mn, "ret")) { *pc = -1; return 1; }
    if (mn[0] == 'j') {
        char t[64]; snprintf(t, sizeof t, "%s", a0); trim(t);
        if (!strncmp(t, "short ", 6)) { memmove(t, t + 6, strlen(t + 6) + 1); trim(t); }
        int tgt = find_label(S, t);
        int known = tgt >= 0 || is_stop_label(t);
        int take;
        if (!strcmp(mn, "jmp")) take = 1;
        else if (!strcmp(mn, "je") || !strcmp(mn, "jz")) take = v ? v->zf : 0;
        else if (!strcmp(mn, "jne") || !strcmp(mn, "jnz")) take = v ? !v->zf : 0;
        else if (!strcmp(mn, "jg")) take = v ? (!v->zf && v->sf == v->of) : 0;
        else if (!strcmp(mn, "jge")) take = v ? v->sf == v->of : 0;
        else if (!strcmp(mn, "jl")) take = v ? v->sf != v->of : 0;
        else if (!strcmp(mn, "jle")) take = v ? (v->zf || v->sf != v->of) : 0;
        else if (!strcmp(mn, "ja")) take = v ? (!v->cf && !v->zf) : 0;
        else if (!strcmp(mn, "jae") || !strcmp(mn, "jnb") || !strcmp(mn, "jnc")) take = v ? !v->cf : 0;
        else if (!strcmp(mn, "jb") || !strcmp(mn, "jc")) take = v ? v->cf : 0;
        else if (!strcmp(mn, "jbe")) take = v ? (v->cf || v->zf) : 0;
        else if (!strcmp(mn, "js")) take = v ? v->sf : 0;
        else if (!strcmp(mn, "jns")) take = v ? !v->sf : 0;
        else return 0;
        if (!known) return 0;
        if (dry) return 1;
        if (take) *pc = tgt >= 0 && !is_stop_label(t) ? tgt : -1;
        return 1;
    }
    if (!strcmp(mn, "push")) {
        if (dry) { P0(); return 1; }
        P0(); uint64_t x; if (!get_val(v, &o0, 8, &x) || v->sp >= 32) return 0;
        v->stack[v->sp++] = x; return 1;
    }
    if (!strcmp(mn, "pop")) {
        P0(); if (dry) return o0.kind == OP_REG;
        if (o0.kind != OP_REG || v->sp <= 0) return 0;
        rset(v, o0.id, 8, v->stack[--v->sp]); return 1;
    }
    if (!strcmp(mn, "inc") || !strcmp(mn, "dec") || !strcmp(mn, "neg") || !strcmp(mn, "not")) {
        P0(); if (dry) return o0.kind == OP_REG || o0.kind == OP_MEM;
        int sz = o0.size ? o0.size : 4; uint64_t x;
        if (!get_val(v, &o0, sz, &x)) return 0;
        uint64_t r = !strcmp(mn, "inc") ? x + 1 : !strcmp(mn, "dec") ? x - 1 : !strcmp(mn, "neg") ? (uint64_t)(-(int64_t)x) : ~x;
        set_flags(v, r, sz, v->cf, 0);
        if (o0.kind == OP_REG) rset(v, o0.id, sz, r); else if (!mwrite(S, o0.addr, sz, r)) return 0;
        return 1;
    }
    /* two-operand integer ops */
    if (!strcmp(mn, "mov") || !strcmp(mn, "movzx") || !strcmp(mn, "movsx") || !strcmp(mn, "movsxd") ||
        !strcmp(mn, "lea") || !strcmp(mn, "add") || !strcmp(mn, "sub") || !strcmp(mn, "and") ||
        !strcmp(mn, "or") || !strcmp(mn, "xor") || !strcmp(mn, "cmp") || !strcmp(mn, "test")) {
        P0(); P1();
        if (dry) return (o0.kind == OP_REG || o0.kind == OP_MEM) && o1.kind != OP_NONE && o1.kind != OP_XMM &&
                        !(o0.kind == OP_MEM && o1.kind == OP_MEM);
        int dsz = SZ(o0, o1);
        uint64_t src;
        if (!strcmp(mn, "lea")) { if (o1.kind != OP_MEM) return 0; src = o1.addr; }
        else if (!strcmp(mn, "movzx") || !strcmp(mn, "movsx") || !strcmp(mn, "movsxd")) {
            int ssz = o1.size ? o1.size : (!strcmp(mn, "movsxd") ? 4 : 1);
            if (!get_val(v, &o1, ssz, &src)) return 0;
            if (strcmp(mn, "movzx")) {
                int sh = 64 - ssz * 8;
                src = (uint64_t)(((int64_t)(src << sh)) >> sh);
            }
        } else if (!get_val(v, &o1, dsz, &src)) return 0;
        if (o1.kind == OP_IMM && dsz == 8 && strcmp(mn, "mov")) src = (uint64_t)(int64_t)(int32_t)src; /* imm32 sign-extends */
        uint64_t dst = 0;
        if (strcmp(mn, "mov") && strncmp(mn, "movs", 4) && strcmp(mn, "movzx") && strcmp(mn, "lea"))
            if (!get_val(v, &o0, dsz, &dst)) return 0;
        uint64_t res = src; int write = 1;
        uint64_t mask = dsz == 8 ? ~0ull : ((1ull << (dsz * 8)) - 1);
        if (!strcmp(mn, "add")) { res = dst + src; set_flags(v, res, dsz, (res & mask) < (dst & mask), 0); }
        else if (!strcmp(mn, "sub") || !strcmp(mn, "cmp")) {
            res = dst - src;
            int64_t sd = dsz == 8 ? (int64_t)dst : dsz == 4 ? (int32_t)dst : dsz == 2 ? (int16_t)dst : (int8_t)dst;
            int64_t ss = dsz == 8 ? (int64_t)src : dsz == 4 ? (int32_t)src : dsz == 2 ? (int16_t)src : (int8_t)src;
            int64_t sr = sd - ss;
            int64_t lo = dsz == 8 ? INT64_MIN : -(1ll << (dsz * 8 - 1)), hi = dsz == 8 ? INT64_MAX : (1ll << (dsz * 8 - 1)) - 1;
            set_flags(v, res, dsz, (dst & mask) < (src & mask), dsz == 8 ? (((sd ^ ss) & (sd ^ (int64_t)res)) < 0) : (sr < lo || sr > hi));
            if (!strcmp(mn, "cmp")) write = 0;
        }
        else if (!strcmp(mn, "and") || !strcmp(mn, "test")) { res = dst & src; set_flags(v, res, dsz, 0, 0); if (!strcmp(mn, "test")) write = 0; }
        else if (!strcmp(mn, "or")) { res = dst | src; set_flags(v, res, dsz, 0, 0); }
        else if (!strcmp(mn, "xor")) { res = dst ^ src; set_flags(v, res, dsz, 0, 0); }
        if (!write) return 1;
        if (o0.kind == OP_REG) rset(v, o0.id, dsz, res);
        else if (!mwrite(S, o0.addr, dsz, res)) return 0;
        return 1;
    }
    /* SSE scalar subset */
    if (!strcmp(mn, "movd") || !strcmp(mn, "movq") || !strcmp(mn, "movss") || !strcmp(mn, "movsd") ||
        !strcmp(mn, "cvtdq2ps") || !strcmp(mn, "cvtsi2ss") || !strcmp(mn, "cvttss2si") || !strcmp(mn, "cvtss2si") ||
        !strcmp(mn, "addss") || !strcmp(mn, "subss") || !strcmp(mn, "mulss") || !strcmp(mn, "divss") || !strcmp(mn, "xorps")) {
        P0(); P1();
        if (dry) return o0.kind != OP_NONE && o1.kind != OP_NONE && o0.kind != OP_IMM;
        int w = (!strcmp(mn, "movq") || !strcmp(mn, "movsd")) ? 8 : 4;
        if (!strcmp(mn, "movd") || !strcmp(mn, "movq") || !strcmp(mn, "movss") || !strcmp(mn, "movsd")) {
            uint64_t x = 0;
            if (o1.kind == OP_XMM) memcpy(&x, v->x[o1.id], (size_t)w);
            else if (!get_val(v, &o1, w, &x)) return 0;
            if (o0.kind == OP_XMM) {
                if (o1.kind != OP_XMM || !strcmp(mn, "movd") || !strcmp(mn, "movq")) memset(v->x[o0.id], 0, 16);
                memcpy(v->x[o0.id], &x, (size_t)w);
            } else if (o0.kind == OP_REG) rset(v, o0.id, w, x);
            else if (!mwrite(S, o0.addr, w, x)) return 0;
            return 1;
        }
        if (o0.kind != OP_XMM && strcmp(mn, "cvttss2si") && strcmp(mn, "cvtss2si")) return 0;
        uint64_t x = 0;
        if (o1.kind == OP_XMM) memcpy(&x, v->x[o1.id], 8); else if (!get_val(v, &o1, 4, &x)) return 0;
        float a, b, r;
        if (!strcmp(mn, "cvtdq2ps")) { r = (float)(int32_t)x; memcpy(v->x[o0.id], &r, 4); return 1; }
        if (!strcmp(mn, "cvtsi2ss")) { r = (float)(int64_t)(o1.size == 8 ? x : (uint64_t)(int64_t)(int32_t)x); memcpy(v->x[o0.id], &r, 4); return 1; }
        if (!strcmp(mn, "cvttss2si") || !strcmp(mn, "cvtss2si")) {
            uint32_t bits = (uint32_t)x; memcpy(&a, &bits, 4);
            int64_t iv = !strcmp(mn, "cvttss2si") ? (int64_t)a : (int64_t)lrintf(a);
            if (o0.kind != OP_REG) return 0;
            rset(v, o0.id, o0.size, (uint64_t)iv); return 1;
        }
        if (!strcmp(mn, "xorps")) { for (int i = 0; i < 16; i++) v->x[o0.id][i] ^= o1.kind == OP_XMM ? v->x[o1.id][i] : 0; return 1; }
        memcpy(&a, v->x[o0.id], 4); { uint32_t bits = (uint32_t)x; memcpy(&b, &bits, 4); }
        r = !strcmp(mn, "addss") ? a + b : !strcmp(mn, "subss") ? a - b : !strcmp(mn, "mulss") ? a * b : a / b;
        memcpy(v->x[o0.id], &r, 4);
        return 1;
    }
    return 0;
#undef P0
#undef P1
#undef SZ
}

/* ------------------------------------------------------------ table parsing */
static int is_label_line(const char *l, char *name, size_t n)
{
    size_t len = strlen(l);
    if (!len || l[len - 1] != ':' || strchr(l, ' ')) return 0;
    snprintf(name, n, "%.*s", (int)(len - 1), l);
    return 1;
}

static void parse_script(ct_script *S, const char *script)
{
    S->supported = 0;
    const char *en = strstr(script, "[ENABLE]");
    const char *dis = strstr(script, "[DISABLE]");
    if (!en) { snprintf(S->why, sizeof S->why, "no [ENABLE]"); return; }
    const char *end = dis && dis > en ? dis : script + strlen(script);
    char *body = strndup(en + 8, (size_t)(end - en - 8));
    char entry[48] = "", inj[48] = "";
    char *save = NULL;
    for (char *ln = strtok_r(body, "\n", &save); ln; ln = strtok_r(NULL, "\n", &save)) {
        char *cm = strstr(ln, "//"); if (cm) *cm = 0;
        char l[200]; snprintf(l, sizeof l, "%s", ln); trim(l);
        if (!l[0] || l[0] == '{' ) continue;
        char low[200]; snprintf(low, sizeof low, "%s", l); lower(low);
        if (!strncmp(low, "aobscanmodule(", 14) || !strncmp(low, "aobscan(", 8)) {
            char *a = strchr(l, '(') + 1, *z = strrchr(l, ')');
            if (!z) continue;
            *z = 0;
            char *c1 = strchr(a, ','); if (!c1) continue; *c1 = 0;
            snprintf(S->aob_name, sizeof S->aob_name, "%s", a); trim(S->aob_name); lower(S->aob_name);
            char *bytes = c1 + 1;
            if (!strncmp(low, "aobscanmodule(", 14)) { char *c2 = strchr(bytes, ','); if (!c2) continue; bytes = c2 + 1; }
            S->plen = 0;
            for (char *t = bytes; *t && S->plen < 128;) {
                while (*t == ' ') t++;
                if (!*t) break;
                if (t[0] == '?' ) { S->pat[S->plen] = 0; S->msk[S->plen++] = 0; t++; if (*t == '?') t++; continue; }
                char hx[3] = { t[0], t[1], 0 };
                S->pat[S->plen] = (uint8_t)strtoul(hx, NULL, 16); S->msk[S->plen++] = 1;
                t += 2;
            }
            continue;
        }
        if (!strncmp(low, "alloc(", 6) || !strncmp(low, "globalalloc(", 12)) {
            char *a = strchr(l, '(') + 1; char *c = strpbrk(a, ",)");
            if (c && !entry[0]) { snprintf(entry, sizeof entry, "%.*s", (int)(c - a), a); trim(entry); lower(entry); }
            continue;
        }
        if (!strncmp(low, "label(", 6) || !strncmp(low, "registersymbol(", 15) || !strncmp(low, "unregistersymbol(", 17) ||
            !strncmp(low, "dealloc(", 8) || !strncmp(low, "define(", 7) || !strncmp(low, "assert(", 7)) continue;
        /* injection point "aobname:" or "aobname+N:" ends the program */
        char nm[64];
        if (is_label_line(low, nm, sizeof nm) && S->aob_name[0] && !strncmp(nm, S->aob_name, strlen(S->aob_name)) &&
            (nm[strlen(S->aob_name)] == 0 || nm[strlen(S->aob_name)] == '+')) {
            S->inj_off = nm[strlen(S->aob_name)] == '+' ? (int)strtol(nm + strlen(S->aob_name) + 1, NULL, 16) : 0;
            snprintf(inj, sizeof inj, "%s", nm);
            break;
        }
        if (S->nlines < CT_MAX_LINES) S->lines[S->nlines++] = strdup(low);
    }
    free(body);
    if (!S->plen) { snprintf(S->why, sizeof S->why, "no aobscan"); return; }
    if (!inj[0]) { snprintf(S->why, sizeof S->why, "no injection label"); return; }
    /* labels + data cells */
    S->entry = -1;
    for (int i = 0; i < S->nlines; i++) {
        char nm[64];
        if (!is_label_line(S->lines[i], nm, sizeof nm)) continue;
        if (S->nlabels < CT_MAX_LABELS) { snprintf(S->labels[S->nlabels].name, 48, "%s", nm); S->labels[S->nlabels++].line = i; }
        if (!strcmp(nm, entry)) S->entry = i;
        if (i + 1 < S->nlines && (!strncmp(S->lines[i + 1], "dq ", 3) || !strncmp(S->lines[i + 1], "dd ", 3) ||
                                  !strncmp(S->lines[i + 1], "dw ", 3) || !strncmp(S->lines[i + 1], "db ", 3))) {
            if (!cell_find(nm) && g_ncells < CT_MAX_CELLS) {
                uint64_t init = 0; parse_num(S->lines[i + 1] + 3, &init);
                g_cellmem[g_ncells] = init;
                snprintf(g_cells[g_ncells].name, 48, "%s", nm);
                g_cells[g_ncells].value = (uint64_t)(uintptr_t)&g_cellmem[g_ncells];
                g_ncells++;
            }
        }
    }
    if (S->entry < 0) { snprintf(S->why, sizeof S->why, "no entry label %s", entry); return; }
    /* dry run: every executable line from the entry must be understood */
    for (int i = S->entry + 1; i < S->nlines; i++) {
        const char *l = S->lines[i];
        char nm[64];
        if (is_label_line(l, nm, sizeof nm)) { if (is_stop_label(nm)) break; continue; }
        if (!strncmp(l, "dq ", 3) || !strncmp(l, "dd ", 3) || !strncmp(l, "dw ", 3) || !strncmp(l, "db ", 3)) continue;
        int pc = i;
        if (!exec_line(S, NULL, l, &pc, 1)) { snprintf(S->why, sizeof S->why, "unsupported: %.70s", l); return; }
    }
    S->supported = 1;
    /* ct-lock-v1: object register = base of the first [reg+...] operand */
    {
        char lname[128]; snprintf(lname, sizeof lname, "%s", S->name); lower(lname);
        S->is_god = strstr(lname, "god") || strstr(lname, "health") || strstr(lname, "inf hp"); /* ct-auto-v1 */
    }
    S->obj_reg = -1;
    for (int i = S->entry + 1; i < S->nlines && S->obj_reg < 0; i++) {
        const char *lb = strchr(S->lines[i], '[');
        if (!lb) continue;
        char r[8] = {0}; int k = 0;
        for (const char *c = lb + 1; *c && isalnum((unsigned char)*c) && k < 7; c++) r[k++] = *c;
        int sz; int id = reg_id(r, &sz);
        if (id >= 0 && sz == 8) S->obj_reg = id;
    }
}

static uint64_t aob(const uint8_t *img, size_t size, const ct_script *S)
{
    for (size_t i = 0; i + (size_t)S->plen <= size; i++) {
        int k = 0;
        while (k < S->plen && (!S->msk[k] || img[i + (size_t)k] == S->pat[k])) k++;
        if (k == S->plen) return (uint64_t)i;
    }
    return UINT64_MAX;
}

int rotrx_ct_load(const char *path, uint64_t base, size_t size, uint64_t *pcs, int maxpcs)
{
    g_nct = 0; g_ncells = 0;
    FILE *f = fopen(path, "rb");
    if (!f) return 0;
    fseek(f, 0, SEEK_END); long n = ftell(f); fseek(f, 0, SEEK_SET);
    if (n <= 0 || n > (8 << 20)) { fclose(f); return 0; }
    char *x = malloc((size_t)n + 1);
    if (fread(x, 1, (size_t)n, f) != (size_t)n) { fclose(f); free(x); return 0; }
    x[n] = 0; fclose(f);
    int npc = 0;
    const char *p = x;
    while ((p = strstr(p, "<CheatEntry>")) && g_nct < CT_MAX_SCRIPTS) {
        const char *next = strstr(p + 12, "<CheatEntry>");
        const char *as = strstr(p, "<AssemblerScript>");
        if (!as || (next && as > next)) { p += 12; continue; }
        const char *ae = strstr(as, "</AssemblerScript>");
        if (!ae) break;
        ct_script *S = &g_ct[g_nct];
        memset(S, 0, sizeof *S);
        const char *d = strstr(p, "<Description>"), *de = d ? strstr(d, "</Description>") : NULL;
        if (d && de && d < as) {
            char *nm = xml_unescape(d + 13, de);
            if (nm[0] == '"') memmove(nm, nm + 1, strlen(nm));
            size_t l = strlen(nm); if (l && nm[l - 1] == '"') nm[l - 1] = 0;
            snprintf(S->name, sizeof S->name, "%s", nm); free(nm);
        } else snprintf(S->name, sizeof S->name, "script %d", g_nct + 1);
        char *script = xml_unescape(as + 17, ae);
        parse_script(S, script);
        free(script);
        if (S->plen && base) {
            uint64_t off = aob((const uint8_t *)(uintptr_t)base, size, S);
            if (off != UINT64_MAX) {
                S->pc = base + off + (uint64_t)S->inj_off;
                if (S->supported && npc < maxpcs) pcs[npc++] = S->pc;
            } else if (S->supported) { S->supported = 0; snprintf(S->why, sizeof S->why, "bytes not found in this game build"); }
        }
        g_nct++;
        p = ae;
    }
    free(x);
    return npc;
}

/* called from the hooks-v1 callback for every hooked pc */
static void ct_damage(ct_script *S, uint64_t obj)
{
    if (obj < 0x10000 || (obj & 7) || obj >= 0x800000000000ull) return;
    uint64_t H = *(uint64_t *)(uintptr_t)(obj + 0x2A8);
    if (H < 0x10000 || (H & 3) || H >= 0x800000000000ull) return;
    int32_t *hp = (int32_t *)(uintptr_t)(H + 0x28);
    float *hpf = (float *)(uintptr_t)(H + 0x2C);
    uint32_t slot = (uint32_t)((H >> 4) * 0x9E3779B1u) % DMG_SLOTS;
    for (int probe = 0; probe < 8; probe++, slot = (slot + 1) % DMG_SLOTS) {
        uint64_t cur = atomic_load_explicit(&g_dh[slot], memory_order_relaxed);
        if (cur == H) break;
        if (cur == 0) { atomic_store(&g_dh[slot], H); atomic_store(&g_dlast[slot], *hp); return; }
        if (probe == 7) return;
    }
    int32_t last = atomic_load_explicit(&g_dlast[slot], memory_order_relaxed), now = *hp;
    if (now < last && now > 0 && last <= 1000000) {
        float m = atomic_load_explicit(&S->dmg_mult, memory_order_relaxed);
        int32_t nv = last - (int32_t)lroundf((float)(last - now) * (m < 1.0f ? 1.0f : m));
        if (nv < 0) nv = 0;
        *hp = nv; *hpf = (float)nv;
        atomic_fetch_add(&S->dmg_hits, 1);
        now = nv;
    }
    atomic_store_explicit(&g_dlast[slot], now, memory_order_relaxed);
}

void rotrx_ct_run(void *cpu, uint64_t pc)
{
    for (int i = 0; i < g_nct; i++) {
        ct_script *S = &g_ct[i];
        if (S->pc != pc || !S->supported) continue;
        /* ct-lock-v1 / ct-dmg-v1 */
        if (S->obj_reg >= 0) {
            uint64_t obj = ((uint64_t *)cpu)[S->obj_reg];
            int ls = atomic_load_explicit(&S->lock_state, memory_order_relaxed);
            if (S->is_god && ls != 1 && ls != 2) {
                /* ct-auto-v1: track objects; the oldest one still alive is Lara */
                while (atomic_flag_test_and_set_explicit(&S->seen_lock, memory_order_acquire)) { }
                uint64_t t = ++S->tick;
                int k, slot = -1;
                for (k = 0; k < S->nseen; k++) if (S->seen[k].obj == obj) { S->seen[k].last = t; break; }
                if (k == S->nseen) {
                    if (S->nseen < 64) slot = S->nseen++;
                    else { slot = 0; for (int j = 1; j < 64; j++) if (S->seen[j].last < S->seen[slot].last) slot = j; }
                    S->seen[slot].obj = obj; S->seen[slot].first = t; S->seen[slot].last = t;
                }
                uint64_t best = 0, bf = UINT64_MAX;
                for (int j = 0; j < S->nseen; j++)
                    if (t - S->seen[j].last < 2000 && S->seen[j].first < bf) { bf = S->seen[j].first; best = S->seen[j].obj; }
                atomic_store_explicit(&S->auto_obj, best, memory_order_relaxed);
                atomic_flag_clear_explicit(&S->seen_lock, memory_order_release);
                if (obj != best) {
                    if (atomic_load_explicit(&S->dmg_on, memory_order_relaxed)) ct_damage(S, obj);
                    continue;                             /* godmode: Lara only */
                }
            }
            if (ls == 1) {
                int seen = 0;
                for (int k = 0; k < S->nlearn; k++) seen |= S->learn[k] == obj;
                if (!seen && S->nlearn < 8) S->learn[S->nlearn++] = obj;
                if (atomic_fetch_add(&S->learn_hits, 1) + 1 >= 120) {
                    if (S->nlearn == 1) { atomic_store(&S->lock_val, S->learn[0]); atomic_store(&S->lock_state, 2); }
                    else atomic_store(&S->lock_state, 3);
                }
                continue;                                 /* nothing runs while learning */
            }
            if (ls == 2 && obj != atomic_load_explicit(&S->lock_val, memory_order_relaxed)) {
                if (atomic_load_explicit(&S->dmg_on, memory_order_relaxed)) ct_damage(S, obj);
                continue;                                 /* the script is for the locked object only */
            }
        }
        if (!atomic_load_explicit(&S->on, memory_order_relaxed)) continue;
        atomic_fetch_add_explicit(&S->hits, 1, memory_order_relaxed);
        vm v; memset(&v, 0, sizeof v);
        memcpy(v.r, cpu, sizeof v.r);
        memcpy(v.x, (uint8_t *)cpu + 16 * 8 + 3 * 8, sizeof v.x);   /* SeCpu: r[16], rip, flags, defined_flags, xmm[16] */
        int line = S->entry + 1, steps = 0;
        while (line >= 0 && line < S->nlines && steps++ < 4096) {
            const char *l = S->lines[line];
            char nm[64];
            if (is_label_line(l, nm, sizeof nm)) { if (is_stop_label(nm)) break; line++; continue; }
            if (!strncmp(l, "dq ", 3) || !strncmp(l, "dd ", 3) || !strncmp(l, "dw ", 3) || !strncmp(l, "db ", 3)) break;
            int next = line + 1;
            int pcv = next;
            if (!exec_line(S, &v, l, &pcv, 0)) { atomic_fetch_add(&S->faults, 1); break; }
            line = pcv;
        }
    }
}

int rotrx_ct_count(void) { return g_nct; }

/* ct-lock-v1: mode 1 = learn the single object seen now, 0 = clear */
void rotrx_ct_lock(int i, int mode)
{
    if (i < 0 || i >= g_nct) return;
    ct_script *S = &g_ct[i];
    S->nlearn = 0;
    atomic_store(&S->learn_hits, 0);
    atomic_store(&S->lock_val, 0);
    atomic_store(&S->lock_state, mode ? 1 : 0);
}

void rotrx_ct_damage(int i, int on, float mult)
{
    if (i < 0 || i >= g_nct) return;
    atomic_store(&g_ct[i].dmg_mult, mult);
    atomic_store(&g_ct[i].dmg_on, on ? 1 : 0);
}

/* {has object register, lock state, objects seen while learning, damage on, damage hits} */
void rotrx_ct_extra(int i, long long out[7])
{
    memset(out, 0, sizeof(long long) * 7);
    if (i < 0 || i >= g_nct) return;
    ct_script *S = &g_ct[i];
    out[0] = S->obj_reg >= 0; out[1] = atomic_load(&S->lock_state); out[2] = S->nlearn;
    out[3] = atomic_load(&S->dmg_on); out[4] = atomic_load(&S->dmg_hits);
    out[5] = S->is_god && atomic_load(&S->auto_obj) != 0; out[6] = S->nseen;
}

/* ct-auto-v1: {automatic Lara object, objects tracked} */
void rotrx_ct_auto(int i, unsigned long long out[2])
{
    out[0] = out[1] = 0;
    if (i < 0 || i >= g_nct) return;
    out[0] = atomic_load(&g_ct[i].auto_obj); out[1] = (unsigned long long)g_ct[i].nseen;
}
const char *rotrx_ct_name(int i) { return i >= 0 && i < g_nct ? g_ct[i].name : ""; }
const char *rotrx_ct_why(int i) { return i >= 0 && i < g_nct ? g_ct[i].why : ""; }
void rotrx_ct_enable(int i, int on) { if (i >= 0 && i < g_nct) atomic_store(&g_ct[i].on, on ? 1 : 0); }
/* {supported+found, on, hits, writes, faults} */
void rotrx_ct_status(int i, long long out[5])
{
    memset(out, 0, sizeof(long long) * 5);
    if (i < 0 || i >= g_nct) return;
    ct_script *S = &g_ct[i];
    out[0] = S->supported && S->pc; out[1] = atomic_load(&S->on); out[2] = atomic_load(&S->hits);
    out[3] = atomic_load(&S->writes); out[4] = atomic_load(&S->faults);
}
