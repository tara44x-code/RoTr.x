/* RoTr.x trainer-v1: in-process memory scanner + freezer (see rotrx_trainer.c). */
#pragma once
#include <stdint.h>

enum { TR_INT32 = 0, TR_FLOAT = 1, TR_INT16 = 2 };
enum { TR_CMP_EXACT = 0, TR_CMP_DECREASED = 1, TR_CMP_INCREASED = 2, TR_CMP_UNCHANGED = 3, TR_CMP_CHANGED = 4 };
enum { TR_LOCK_VALUE = 0, TR_LOCK_KEEP = 1, TR_LOCK_CURRENT = 2 };

void tr_init(const char *dir);
int tr_regions_refresh(void);
void tr_set_exe_range(uint64_t lo, uint64_t hi);
int64_t tr_first_exact(int slot, int type, double value);
int64_t tr_snapshot(int slot);
int64_t tr_next(int slot, int cmp, double value);
int64_t tr_count(int slot);
int tr_results(int slot, uint64_t *addr, double *val, int max);
int tr_lock(int slot, int mode, double value);
int tr_lock_addr(int slot, int type, uint64_t addr, double value);
void tr_unlock(int slot);
void tr_status(int slot, int64_t out[3]);
void tr_reset(int slot);
char *tr_report(const char *const *names);
int tr_struct_probe(void);
int tr_actors_scan(int *nplayers);
int tr_god(int on);
int tr_damage(int on, float mult);
void tr_hp_status(int64_t out[8]);
int tr_items_walk(int slot, int value);
