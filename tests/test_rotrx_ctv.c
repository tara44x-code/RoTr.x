/* ctv-v1 host test: CT.ENGINE value entries (static, module+offset, [ptr],
 * pointer chains, groups), write/freeze/restore, bad pointers, export. */
#include "rotrx_ctv.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#define CHECK(c) do { if (!(c)) { printf("FAIL %s:%d %s\n", __FILE__, __LINE__, #c); return 1; } } while (0)

static unsigned char mod[0x4000] __attribute__((aligned(16)));
static unsigned char heap1[256] __attribute__((aligned(16))), heap2[256] __attribute__((aligned(16)));

int main(void)
{
    uint64_t base = (uint64_t)(uintptr_t)mod;
    ctv_set_module(base, base + sizeof mod, "ROTTR.exe");
    /* chain: [ROTTR.exe+100] -> heap1 ; [heap1+10] -> heap2 ; money at heap2+24 */
    uint64_t h1 = (uint64_t)(uintptr_t)heap1, h2 = (uint64_t)(uintptr_t)heap2;
    memcpy(mod + 0x100, &h1, 8);
    memcpy(heap1 + 0x10, &h2, 8);
    int32_t money = 500; memcpy(heap2 + 0x24, &money, 4);
    float hp = 75.5f; memcpy(mod + 0x200, &hp, 4);
    int16_t ammo = 12; memcpy(heap1 + 0x40, &ammo, 2);
    char path[] = "/tmp/ctv_test.ct";
    FILE *f = fopen(path, "w");
    fprintf(f,
"<?xml version=\"1.0\"?>\n<CheatTable CheatEngineTableVersion=\"45\">\n  <CheatEntries>\n"
"    <CheatEntry><ID>0</ID><Description>\"Money\"</Description><VariableType>4 Bytes</VariableType>"
"<Address>\"ROTTR.exe\"+100</Address><Offsets><Offset>24</Offset><Offset>10</Offset></Offsets></CheatEntry>\n"
"    <CheatEntry><ID>1</ID><Description>\"Player\"</Description><GroupHeader>1</GroupHeader><CheatEntries>\n"
"      <CheatEntry><ID>2</ID><Description>\"Health\"</Description><VariableType>Float</VariableType><Address>ROTTR.exe+200</Address></CheatEntry>\n"
"      <CheatEntry><ID>3</ID><Description>\"Ammo\"</Description><VariableType>2 Bytes</VariableType><Address>[ROTTR.exe+100]+40</Address></CheatEntry>\n"
"    </CheatEntries></CheatEntry>\n"
"    <CheatEntry><ID>4</ID><Description>\"Godmode\"</Description><VariableType>Auto Assembler Script</VariableType><AssemblerScript>[ENABLE]\nnop\n[DISABLE]\n</AssemblerScript></CheatEntry>\n"
"    <CheatEntry><ID>5</ID><Description>\"Broken\"</Description><VariableType>4 Bytes</VariableType><Address>ROTTR.exe+300</Address><Offsets><Offset>8</Offset></Offsets></CheatEntry>\n"
"    <CheatEntry><ID>6</ID><Description>\"Dll\"</Description><VariableType>4 Bytes</VariableType><Address>steam_api64.dll+10</Address></CheatEntry>\n"
"  </CheatEntries>\n</CheatTable>\n");
    fclose(f);
    int n = ctv_load(path);
    printf("loaded %d\n", n);
    CHECK(n == 7);
    CHECK(!strcmp(ctv_desc(0), "Money") && ctv_type(0) == CTV_4 && ctv_depth(0) == 0);
    CHECK(ctv_type(1) == CTV_GROUP && ctv_type(2) == CTV_FLOAT && ctv_depth(2) == 1 && ctv_depth(3) == 1);
    CHECK(ctv_type(4) == CTV_SCRIPT && ctv_depth(5) == 0);
    double v; uint64_t a; char err[96];
    CHECK(ctv_read(0, &v, &a, err, sizeof err) && v == 500 && a == h2 + 0x24);
    CHECK(ctv_read(2, &v, &a, err, sizeof err) && v == 75.5);
    CHECK(ctv_read(3, &v, &a, err, sizeof err) && v == 12);
    /* broken pointer: [ROTTR.exe+300] is 0 -> 0+8 unreadable, no crash */
    CHECK(!ctv_read(5, &v, &a, err, sizeof err)); printf("broken: %s\n", err);
    CHECK(!ctv_read(6, &v, &a, err, sizeof err)); printf("dll: %s\n", err);
    /* write + restore */
    CHECK(ctv_write(0, 999999));
    memcpy(&money, heap2 + 0x24, 4); CHECK(money == 999999);
    /* freeze: game changes it, thread puts it back */
    CHECK(ctv_freeze(2, 1, 100.0));
    hp = 3.0f; memcpy(mod + 0x200, &hp, 4);
    usleep(300 * 1000);
    memcpy(&hp, mod + 0x200, 4); CHECK(hp == 100.0f);
    /* pointer moves (new save): freeze follows the chain */
    CHECK(ctv_freeze(0, 1, 7777));
    static unsigned char heap3[256] __attribute__((aligned(16)));
    uint64_t h3 = (uint64_t)(uintptr_t)heap3; memcpy(heap1 + 0x10, &h3, 8);
    usleep(300 * 1000);
    memcpy(&money, heap3 + 0x24, 4); CHECK(money == 7777);
    memcpy(heap1 + 0x10, &h2, 8);
    /* scanner add */
    int k = ctv_add(h1 + 0x40, CTV_2, "Ammo (scan)");
    CHECK(k == 7 && ctv_custom(k) && ctv_read(k, &v, &a, err, sizeof err) && v == 12);
    /* export + re-import */
    CHECK(ctv_export("/tmp/ctv_export.ct") >= 5);
    /* restore everything */
    int r = ctv_restore_all();
    printf("restored %d\n", r);
    memcpy(&hp, mod + 0x200, 4); CHECK(hp == 75.5f);
    usleep(250 * 1000);
    memcpy(&hp, mod + 0x200, 4); CHECK(hp == 75.5f);              /* thread stopped writing */
    n = ctv_load("/tmp/ctv_export.ct");
    printf("re-imported %d\n", n);
    CHECK(n >= 6);
    int found = 0;
    for (int i = 0; i < n; i++) if (!strcmp(ctv_desc(i), "Money") && ctv_read(i, &v, &a, err, sizeof err)) found = 1;
    CHECK(found);
    uint64_t e; CHECK(ctv_eval("[ROTTR.exe+100]+40-4", &e, err, sizeof err) && e == h1 + 0x3c);
    printf("PASS rotrx ctv-v1\n");
    return 0;
}
