/* RoTr.x ctv-v1 JNI (CT.ENGINE trainer mode) + scanner results. */
#include <jni.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include "rotrx_ctv.h"
#include "rotrx_trainer.h"

extern uint64_t w64_image_base, w64_image_size;
#define F(name) Java_com_rottr_android_RottrActivity_##name

static void sync_mod(void)
{
    if (w64_image_base && w64_image_size)
        ctv_set_module(w64_image_base, w64_image_base + w64_image_size, "ROTTR.exe");
}
static const char *js(JNIEnv *e, jstring s) { return s ? (*e)->GetStringUTFChars(e, s, NULL) : NULL; }
static void jr(JNIEnv *e, jstring s, const char *c) { if (s && c) (*e)->ReleaseStringUTFChars(e, s, c); }

JNIEXPORT jint JNICALL F(nativeCtvLoad)(JNIEnv *e, jclass c, jstring path)
{ sync_mod(); const char *p = js(e, path); int r = p ? ctv_load(p) : -1; jr(e, path, p); return r; }
JNIEXPORT jint JNICALL F(nativeCtvCount)(JNIEnv *e, jclass c) { return ctv_count(); }
JNIEXPORT jstring JNICALL F(nativeCtvDesc)(JNIEnv *e, jclass c, jint i) { return (*e)->NewStringUTF(e, ctv_desc(i)); }
JNIEXPORT jint JNICALL F(nativeCtvType)(JNIEnv *e, jclass c, jint i) { return ctv_type(i); }
JNIEXPORT jint JNICALL F(nativeCtvDepth)(JNIEnv *e, jclass c, jint i) { return ctv_depth(i); }
JNIEXPORT jint JNICALL F(nativeCtvCustom)(JNIEnv *e, jclass c, jint i) { return ctv_custom(i); }
/* "1 <value> <addr hex>" or "0 <why>" */
JNIEXPORT jstring JNICALL F(nativeCtvRead)(JNIEnv *e, jclass c, jint i)
{
    sync_mod();
    double v = 0; uint64_t a = 0; char err[96] = "", out[160];
    if (ctv_read(i, &v, &a, err, sizeof err)) snprintf(out, sizeof out, "1 %.17g %llX", v, (unsigned long long)a);
    else snprintf(out, sizeof out, "0 %s", err);
    return (*e)->NewStringUTF(e, out);
}
JNIEXPORT jboolean JNICALL F(nativeCtvWrite)(JNIEnv *e, jclass c, jint i, jdouble v) { sync_mod(); return ctv_write(i, v) ? JNI_TRUE : JNI_FALSE; }
JNIEXPORT jboolean JNICALL F(nativeCtvFreeze)(JNIEnv *e, jclass c, jint i, jboolean on, jdouble v)
{ sync_mod(); return ctv_freeze(i, on ? 1 : 0, v) ? JNI_TRUE : JNI_FALSE; }
JNIEXPORT jdoubleArray JNICALL F(nativeCtvFrozen)(JNIEnv *e, jclass c, jint i)
{
    double v = 0; int on = ctv_frozen(i, &v);
    jdoubleArray a = (*e)->NewDoubleArray(e, 2);
    jdouble d[2] = { on, v };
    (*e)->SetDoubleArrayRegion(e, a, 0, 2, d);
    return a;
}
JNIEXPORT jint JNICALL F(nativeCtvRestore)(JNIEnv *e, jclass c) { return ctv_restore_all(); }
JNIEXPORT jint JNICALL F(nativeCtvAdd)(JNIEnv *e, jclass c, jlong addr, jint type, jstring desc)
{ const char *d = js(e, desc); int r = ctv_add((uint64_t)addr, type, d); jr(e, desc, d); return r; }
JNIEXPORT jint JNICALL F(nativeCtvExport)(JNIEnv *e, jclass c, jstring path)
{ const char *p = js(e, path); int r = p ? ctv_export(p) : -1; jr(e, path, p); return r; }
/* scanner results: [addr0, val0, addr1, val1, ...] (addresses < 2^53, exact in double) */
JNIEXPORT jdoubleArray JNICALL F(nativeTrResults)(JNIEnv *e, jclass c, jint slot, jint max)
{
    if (max < 1) max = 1;
    if (max > 200) max = 200;
    uint64_t addr[200]; double val[200];
    int n = tr_results(slot, addr, val, max);
    jdoubleArray a = (*e)->NewDoubleArray(e, n * 2);
    jdouble d[400];
    for (int k = 0; k < n; k++) { d[2 * k] = (double)addr[k]; d[2 * k + 1] = val[k]; }
    (*e)->SetDoubleArrayRegion(e, a, 0, n * 2, d);
    return a;
}
