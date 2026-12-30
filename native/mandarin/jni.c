#include <jni.h>
#include <stdint.h>
#include <stdlib.h>

extern int32_t e900_speak(const uint8_t *, size_t, const uint8_t *, size_t, int16_t *, size_t);

JNIEXPORT jshortArray JNICALL
Java_com_e900v22f_suite_Mandarin_render(JNIEnv *env, jclass cls, jobject model, jbyteArray text) {
    (void)cls;
    if (!model || !text) return NULL;
    const uint8_t *data = (*env)->GetDirectBufferAddress(env, model);
    jlong size = (*env)->GetDirectBufferCapacity(env, model);
    jsize n = (*env)->GetArrayLength(env, text);
    if (!data || ((uintptr_t)data & 3) || size != 3102528 || n < 1 || n > 384) return NULL;
    uint8_t bytes[384];
    (*env)->GetByteArrayRegion(env, text, 0, n, (jbyte *)bytes);
    if ((*env)->ExceptionCheck(env)) return NULL;
    const int capacity = 24000 * 31;
    int16_t *audio = malloc(capacity * sizeof(*audio));
    if (!audio) return NULL;
    int count = e900_speak(data, (size_t)size, bytes, (size_t)n, audio, capacity);
    jshortArray result = NULL;
    if (count > 0 && count <= capacity) {
        result = (*env)->NewShortArray(env, count);
        if (result) (*env)->SetShortArrayRegion(env, result, 0, count, audio);
    }
    free(audio);
    return result;
}
