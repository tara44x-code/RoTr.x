/* RoTr.x ctv-v1: CT.ENGINE-style value entries inside the game process.
 * Ported from the owner's CT.ENGINE (tara44x-code/CT.ENGINE, cttable.cpp):
 * static / module+offset addresses, [ptr] expressions, pointer chains,
 * groups, Byte/2/4/8 bytes/Float/Double, freeze/edit, restore, export.
 * Separate from rotrx_ct.c (Auto Assembler scripts), which it never touches. */
#pragma once
#include <stdint.h>

enum { CTV_BYTE = 1, CTV_2 = 2, CTV_4 = 3, CTV_8 = 4, CTV_FLOAT = 5, CTV_DOUBLE = 6,
       CTV_GROUP = 7, CTV_SCRIPT = 8, CTV_OTHER = 9 };

void ctv_set_module(uint64_t lo, uint64_t hi, const char *name);  /* the game exe */
int ctv_load(const char *path);                 /* returns entry count, -1 on error */
int ctv_count(void);
const char *ctv_desc(int i);
int ctv_type(int i);
int ctv_depth(int i);
int ctv_custom(int i);
/* resolve + read: 1 ok (value in *out, address in *addr), 0 failed (why in err) */
int ctv_read(int i, double *out, uint64_t *addr, char *err, int errlen);
int ctv_write(int i, double v);                 /* one write, remembers the original */
int ctv_freeze(int i, int on, double v);        /* keep writing v every 100 ms */
int ctv_frozen(int i, double *v);
int ctv_restore_all(void);                      /* unfreeze all + write originals back */
int ctv_add(uint64_t addr, int type, const char *desc);  /* from the memory scanner */
int ctv_export(const char *path);               /* CE-compatible XML; returns entries written */
int ctv_safe_read(uint64_t addr, void *dst, int n);
int ctv_safe_write(uint64_t addr, const void *src, int n);
/* host tests: evaluate an address expression */
int ctv_eval(const char *expr, uint64_t *out, char *err, int errlen);
