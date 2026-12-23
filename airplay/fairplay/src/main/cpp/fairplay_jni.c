/* AirReceiver's JNI bridge. Every length and table index from the network is checked here. */
#include <jni.h>
#include <stdint.h>
#include "fairplay.h"

#define FN(name) JNIEXPORT JNICALL Java_com_airplaytv_airplay_fairplay_NativeFairPlay_##name
#define MODES 4

static int read_exact(JNIEnv *env, jbyteArray in, unsigned char *out, jsize size) {
    if (!in || (*env)->GetArrayLength(env, in) != size) return 0;
    (*env)->GetByteArrayRegion(env, in, 0, size, (jbyte *) out);
    return !(*env)->ExceptionCheck(env);
}

static jbyteArray to_java(JNIEnv *env, const unsigned char *data, jsize size) {
    jbyteArray out = (*env)->NewByteArray(env, size);
    if (out) (*env)->SetByteArrayRegion(env, out, 0, size, (const jbyte *) data);
    return out;
}

jlong FN(create)(JNIEnv *env, jobject self) { return (jlong) (intptr_t) fairplay_init(NULL); }

void FN(destroy)(JNIEnv *env, jobject self, jlong h) {
    if (h) fairplay_destroy((fairplay_t *) (intptr_t) h);
}

jbyteArray FN(setup)(JNIEnv *env, jobject self, jlong h, jbyteArray request) {
    unsigned char req[16], res[142];
    if (!h || !read_exact(env, request, req, sizeof req) || req[14] >= MODES) return NULL;
    return fairplay_setup((fairplay_t *) (intptr_t) h, req, res) ? NULL : to_java(env, res, sizeof res);
}

jbyteArray FN(handshake)(JNIEnv *env, jobject self, jlong h, jbyteArray request) {
    unsigned char req[164], res[32];
    if (!h || !read_exact(env, request, req, sizeof req) || req[12] >= MODES) return NULL;
    return fairplay_handshake((fairplay_t *) (intptr_t) h, req, res) ? NULL : to_java(env, res, sizeof res);
}

jbyteArray FN(decrypt)(JNIEnv *env, jobject self, jlong h, jbyteArray wrapped) {
    unsigned char in[72], key[16];
    if (!h || !read_exact(env, wrapped, in, sizeof in)) return NULL;
    return fairplay_decrypt((fairplay_t *) (intptr_t) h, in, key) ? NULL : to_java(env, key, sizeof key);
}
