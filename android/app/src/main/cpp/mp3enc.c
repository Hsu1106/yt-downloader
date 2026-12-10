/* 把 PCM（16 位）編碼成 MP3：給 Kotlin 的 Mp3Encoder 用（LAME 3.99.5，LGPL）。 */
#include <jni.h>
#include <stdint.h>
#include "lame.h"

JNIEXPORT jlong JNICALL
Java_com_videodl_app_Mp3Encoder_nativeInit(JNIEnv *env, jclass cls, jint rate, jint channels, jint kbps) {
    lame_t l = lame_init();
    if (!l) return 0;
    lame_set_in_samplerate(l, rate);
    lame_set_num_channels(l, channels);
    lame_set_brate(l, kbps);
    lame_set_mode(l, channels == 1 ? MONO : JOINT_STEREO);
    lame_set_quality(l, 5);
    if (lame_init_params(l) < 0) {
        lame_close(l);
        return 0;
    }
    return (jlong) (intptr_t) l;
}

/* pcm：交錯排列的樣本（雙聲道 LRLR…），frames：每個聲道的樣本數。回傳寫進 out 的位元組數（< 0 = 出錯） */
JNIEXPORT jint JNICALL
Java_com_videodl_app_Mp3Encoder_nativeEncode(JNIEnv *env, jclass cls, jlong h, jshortArray pcm, jint frames,
                                            jbyteArray out) {
    lame_t l = (lame_t) (intptr_t) h;
    jshort *in = (*env)->GetShortArrayElements(env, pcm, NULL);
    jbyte *o = (*env)->GetByteArrayElements(env, out, NULL);
    jsize cap = (*env)->GetArrayLength(env, out);
    int n;
    if (lame_get_num_channels(l) == 1)
        n = lame_encode_buffer(l, in, in, frames, (unsigned char *) o, cap);
    else
        n = lame_encode_buffer_interleaved(l, in, frames, (unsigned char *) o, cap);
    (*env)->ReleaseShortArrayElements(env, pcm, in, JNI_ABORT);
    (*env)->ReleaseByteArrayElements(env, out, o, 0);
    return n;
}

JNIEXPORT jint JNICALL
Java_com_videodl_app_Mp3Encoder_nativeFlush(JNIEnv *env, jclass cls, jlong h, jbyteArray out) {
    lame_t l = (lame_t) (intptr_t) h;
    jbyte *o = (*env)->GetByteArrayElements(env, out, NULL);
    jsize cap = (*env)->GetArrayLength(env, out);
    int n = lame_encode_flush(l, (unsigned char *) o, cap);
    (*env)->ReleaseByteArrayElements(env, out, o, 0);
    return n;
}

JNIEXPORT void JNICALL
Java_com_videodl_app_Mp3Encoder_nativeClose(JNIEnv *env, jclass cls, jlong h) {
    lame_close((lame_t) (intptr_t) h);
}
