// SPDX-License-Identifier: LGPL-2.1-or-later
#include <jni.h>
#include <stdint.h>

extern void e900_reset(void);
extern int32_t e900_decode(const uint8_t (*frame)[40], int16_t (*pcm)[320]);

JNIEXPORT void JNICALL
Java_com_e900v22f_suite_RemoteDecoder_reset(JNIEnv *env, jclass klass) {
    (void)env;
    (void)klass;
    e900_reset();
}

JNIEXPORT jint JNICALL
Java_com_e900v22f_suite_RemoteDecoder_decode(JNIEnv *env, jclass klass, jbyteArray data, jshortArray output) {
    (void)klass;
    if (!data || !output || (*env)->GetArrayLength(env, data) != 40 || (*env)->GetArrayLength(env, output) != 320)
        return -1;
    uint8_t frame[40];
    int16_t pcm[320];
    (*env)->GetByteArrayRegion(env, data, 0, 40, (jbyte *)frame);
    if ((*env)->ExceptionCheck(env)) return -1;
    int32_t status = e900_decode(&frame, &pcm);
    if (status >= 0) (*env)->SetShortArrayRegion(env, output, 0, 320, pcm);
    return status;
}
