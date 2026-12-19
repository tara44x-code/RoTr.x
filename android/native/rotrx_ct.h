/* RoTr.x ct-v1: own reader + runner for Cheat Engine .CT auto-assembler scripts (see rotrx_ct.c) */
#pragma once
#include <stddef.h>
#include <stdint.h>

int rotrx_ct_load(const char *path, uint64_t base, size_t size, uint64_t *pcs, int maxpcs);
void rotrx_ct_run(void *cpu, uint64_t pc);
int rotrx_ct_count(void);
const char *rotrx_ct_name(int i);
const char *rotrx_ct_why(int i);
void rotrx_ct_enable(int i, int on);
void rotrx_ct_status(int i, long long out[5]);
void rotrx_ct_lock(int i, int mode);
void rotrx_ct_damage(int i, int on, float mult);
void rotrx_ct_extra(int i, long long out[7]);
void rotrx_ct_auto(int i, unsigned long long out[2]);
