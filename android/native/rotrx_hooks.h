/* RoTr.x hooks-v1 (see rotrx_hooks.c) */
#pragma once
#include <stddef.h>
#include <stdint.h>

enum { HK_GOD = 0, HK_AMMO = 1, HK_ITEMS = 2, HK_SKILL = 3, HK_RELOAD = 4, HK_DAMAGE = 5, HK_COUNT = 6 };

void rotrx_hooks_setup(uint64_t base, size_t size);
void rotrx_hook_enable(int id, int on, float param);
int rotrx_hooks_found(void);
void rotrx_hook_status(int id, long long out[3]);
int rotrx_sites_report(char *out, size_t n);
