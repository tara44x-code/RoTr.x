/* RoTr.x trainer-v1 JNI bindings for RottrActivity (game process). */
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include "rotrx_trainer.h"

extern uint64_t w64_image_base, w64_image_size;

#define F(name) Java_com_rottr_android_RottrActivity_##name

/* trainer-v2: the exe is mapped after the trainer is created, so read its
 * range at every call instead of once at init (v1 reported 0x0-0x0). */
static void sync_exe(void)
{
    if (w64_image_base && w64_image_size) tr_set_exe_range(w64_image_base, w64_image_base + w64_image_size);
}

JNIEXPORT void JNICALL F(nativeTrInit)(JNIEnv *env, jclass c, jstring dir)
{
    const char *d = (*env)->GetStringUTFChars(env, dir, NULL);
    tr_init(d);
    (*env)->ReleaseStringUTFChars(env, dir, d);
    if (w64_image_base && w64_image_size) tr_set_exe_range(w64_image_base, w64_image_base + w64_image_size);
}
JNIEXPORT jlong JNICALL F(nativeTrFirstExact)(JNIEnv *e, jclass c, jint slot, jint type, jdouble v)
{
    if (w64_image_base && w64_image_size) tr_set_exe_range(w64_image_base, w64_image_base + w64_image_size);
    return tr_first_exact(slot, type, v);
}
JNIEXPORT jlong JNICALL F(nativeTrSnapshot)(JNIEnv *e, jclass c, jint slot) { sync_exe(); return tr_snapshot(slot); }
JNIEXPORT jlong JNICALL F(nativeTrNext)(JNIEnv *e, jclass c, jint slot, jint cmp, jdouble v) { sync_exe(); return tr_next(slot, cmp, v); }
JNIEXPORT jint JNICALL F(nativeTrLock)(JNIEnv *e, jclass c, jint slot, jint mode, jdouble v) { sync_exe(); return tr_lock(slot, mode, v); }
JNIEXPORT jint JNICALL F(nativeTrLockAddr)(JNIEnv *e, jclass c, jint slot, jint type, jlong a, jdouble v)
{ return tr_lock_addr(slot, type, (uint64_t)a, v); }
JNIEXPORT void JNICALL F(nativeTrUnlock)(JNIEnv *e, jclass c, jint slot) { tr_unlock(slot); }
JNIEXPORT void JNICALL F(nativeTrReset)(JNIEnv *e, jclass c, jint slot) { tr_reset(slot); }
JNIEXPORT jlongArray JNICALL F(nativeTrStatus)(JNIEnv *env, jclass c, jint slot)
{
    int64_t st[4];
    tr_status(slot, st);
    st[3] = tr_count(slot);
    jlongArray a = (*env)->NewLongArray(env, 4);
    jlong v[4] = { st[0], st[1], st[2], st[3] };
    (*env)->SetLongArrayRegion(env, a, 0, 4, v);
    return a;
}
JNIEXPORT jstring JNICALL F(nativeTrReport)(JNIEnv *env, jclass c, jobjectArray names)
{
    const char *nm[8] = { 0 };
    jstring js[8] = { 0 };
    int n = names ? (*env)->GetArrayLength(env, names) : 0;
    for (int i = 0; i < n && i < 8; i++) {
        js[i] = (jstring)(*env)->GetObjectArrayElement(env, names, i);
        if (js[i]) nm[i] = (*env)->GetStringUTFChars(env, js[i], NULL);
    }
    sync_exe();
    char *r = tr_report(nm);
    for (int i = 0; i < n && i < 8; i++) if (js[i]) (*env)->ReleaseStringUTFChars(env, js[i], nm[i]);
    jstring out = (*env)->NewStringUTF(env, r ? r : "");
    free(r);
    return out;
}

/* trainer-v3: structure cheats */
JNIEXPORT jint JNICALL F(nativeTrGod)(JNIEnv *e, jclass c, jint on) { sync_exe(); return tr_god(on); }
JNIEXPORT jint JNICALL F(nativeTrDamage)(JNIEnv *e, jclass c, jint on, jfloat m) { sync_exe(); return tr_damage(on, m); }
JNIEXPORT jint JNICALL F(nativeTrItemsWalk)(JNIEnv *e, jclass c, jint slot, jint v) { return tr_items_walk(slot, v); }
JNIEXPORT jlongArray JNICALL F(nativeTrHpStatus)(JNIEnv *env, jclass c)
{
    int64_t st[8];
    tr_hp_status(st);
    jlongArray a = (*env)->NewLongArray(env, 8);
    jlong v[8];
    for (int i = 0; i < 8; i++) v[i] = st[i];
    (*env)->SetLongArrayRegion(env, a, 0, 8, v);
    return a;
}

/* hooks-v1 / speed-v1 */
#include "rotrx_hooks.h"
extern volatile float w64_time_scale;
JNIEXPORT void JNICALL F(nativeHookEnable)(JNIEnv *e, jclass c, jint id, jint on, jfloat p) { rotrx_hook_enable(id, on, p); }
JNIEXPORT jint JNICALL F(nativeHooksFound)(JNIEnv *e, jclass c) { return rotrx_hooks_found(); }
JNIEXPORT jlongArray JNICALL F(nativeHookStatus)(JNIEnv *env, jclass c, jint id)
{
    long long st[3];
    rotrx_hook_status(id, st);
    jlongArray a = (*env)->NewLongArray(env, 3);
    jlong v[3] = { st[0], st[1], st[2] };
    (*env)->SetLongArrayRegion(env, a, 0, 3, v);
    return a;
}
JNIEXPORT jstring JNICALL F(nativeSitesReport)(JNIEnv *env, jclass c)
{
    static char buf[4096];
    rotrx_sites_report(buf, sizeof buf);
    return (*env)->NewStringUTF(env, buf);
}
JNIEXPORT void JNICALL F(nativeSetTimeScale)(JNIEnv *e, jclass c, jfloat s)
{
    if (s < 0.1f) s = 0.1f;
    if (s > 4.0f) s = 4.0f;
    w64_time_scale = s;
}

/* ct-v1 */
#include "rotrx_ct.h"
JNIEXPORT jint JNICALL F(nativeCtCount)(JNIEnv *e, jclass c) { return rotrx_ct_count(); }
JNIEXPORT jstring JNICALL F(nativeCtName)(JNIEnv *env, jclass c, jint i) { return (*env)->NewStringUTF(env, rotrx_ct_name(i)); }
JNIEXPORT jstring JNICALL F(nativeCtWhy)(JNIEnv *env, jclass c, jint i) { return (*env)->NewStringUTF(env, rotrx_ct_why(i)); }
JNIEXPORT void JNICALL F(nativeCtEnable)(JNIEnv *e, jclass c, jint i, jint on) { rotrx_ct_enable(i, on); }
JNIEXPORT jlongArray JNICALL F(nativeCtStatus)(JNIEnv *env, jclass c, jint i)
{
    long long st[5];
    rotrx_ct_status(i, st);
    jlongArray a = (*env)->NewLongArray(env, 5);
    jlong v[5] = { st[0], st[1], st[2], st[3], st[4] };
    (*env)->SetLongArrayRegion(env, a, 0, 5, v);
    return a;
}
/* ct-lock-v1 / ct-dmg-v1 */
JNIEXPORT void JNICALL F(nativeCtLock)(JNIEnv *e, jclass c, jint i, jint mode) { rotrx_ct_lock(i, mode); }
JNIEXPORT void JNICALL F(nativeCtDamage)(JNIEnv *e, jclass c, jint i, jint on, jfloat m) { rotrx_ct_damage(i, on, m); }
JNIEXPORT jlongArray JNICALL F(nativeCtExtra)(JNIEnv *env, jclass c, jint i)
{
    long long st[7];
    rotrx_ct_extra(i, st);
    jlongArray a = (*env)->NewLongArray(env, 7);
    jlong v[7] = { st[0], st[1], st[2], st[3], st[4], st[5], st[6] };
    (*env)->SetLongArrayRegion(env, a, 0, 7, v);
    return a;
}
