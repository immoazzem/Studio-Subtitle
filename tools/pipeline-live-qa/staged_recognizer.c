// Isolated API 35 x86_64 instrumentation fixture, never part of an app source set.
// The real NativeAsr Kotlin loop, grouping, byte parser, progress and cue callbacks still run.
#include <jni.h>
#include <errno.h>
#include <limits.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#define F(name) Java_com_studiosubtitle_NativeAsr_##name
typedef struct { char path[PATH_MAX]; int group; } Fixture;

static void fail(JNIEnv *env, const char *s) {
    jclass error = (*env)->FindClass(env, "java/lang/IllegalStateException");
    if (error) (*env)->ThrowNew(env, error, s);
}

JNIEXPORT jlong JNICALL F(openVad)(JNIEnv *env, jobject self, jstring path) { return 1; }
JNIEXPORT void JNICALL F(closeVad)(JNIEnv *env, jobject self, jlong handle) {}
JNIEXPORT jfloatArray JNICALL F(detectWithSettings)(JNIEnv *env, jobject self, jlong handle,
        jfloatArray audio, jfloat threshold, jfloat speech, jfloat silence, jobject control) {
    (void)control; // This legacy cue-display fixture does not test detector computation.
    if ((*env)->GetArrayLength(env, audio) != 8 * 16000) {
        fail(env, "Expected the eight-second neutral QA checkpoint"); return NULL;
    }
    // Three isolated half-second regions. Production grouping adds its normal 100 ms padding.
#ifdef STUDIO_QA_CROSS_GROUP_PACKETS
    const jfloat spans[] = {1,1.5f, 2.1f,2.6f, 3.2f,3.7f, 4.3f,4.8f, 5.4f,5.9f, 6.5f,7};
#else
    const jfloat spans[] = {1, 1.5f, 3, 3.5f, 5, 5.5f};
#endif
    const jsize count = (jsize)(sizeof spans / sizeof spans[0]);
    jfloatArray out = (*env)->NewFloatArray(env, count);
    if (out) (*env)->SetFloatArrayRegion(env, out, 0, count, spans);
    return out;
}
JNIEXPORT jlong JNICALL F(openWhisper)(JNIEnv *env, jobject self, jstring path, jint threads) {
    Fixture *f = calloc(1, sizeof *f);
    if (!f) { fail(env, "No space for QA session"); return 0; }
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    if (!p) { free(f); return 0; }
    int n = snprintf(f->path, sizeof f->path, "%s", p);
    (*env)->ReleaseStringUTFChars(env, path, p);
    if (n < 0 || n >= (int)sizeof f->path) { free(f); fail(env, "QA path too long"); return 0; }
    return (jlong)(intptr_t)f;
}
JNIEXPORT void JNICALL F(closeWhisper)(JNIEnv *env, jobject self, jlong handle) { free((void *)(intptr_t)handle); }
JNIEXPORT jbyteArray JNICALL F(decode)(JNIEnv *env, jobject self, jlong handle, jfloatArray audio, jobject control) {
    (void)control; // Intentional opaque chunk in the separate boundary/late-response tests.
    Fixture *f = (Fixture *)(intptr_t)handle;
    int i = ++f->group;
#ifdef STUDIO_QA_CROSS_GROUP_PACKETS
    const int group_count = 6;
#else
    const int group_count = 3;
#endif
    if (i > group_count || (*env)->GetArrayLength(env, audio) != 11200) { fail(env, "Unexpected QA group"); return NULL; }
#ifndef STUDIO_QA_SPOKEN_PACKETS
    char gate[PATH_MAX + 16];
    snprintf(gate, sizeof gate, "%s.allow%d", f->path, i);
    // Release files are local to this synthetic model directory, created only by the test.
    // No sleeps are used by app code or to assume the UI has updated.
    for (int retry = 0; access(gate, F_OK) != 0; ++retry) {
        if (errno != ENOENT || retry >= 3000) { fail(env, "Timed out waiting for staged decoder release"); return NULL; }
        usleep(20000);
    }
#endif
#ifdef STUDIO_QA_SPOKEN_PACKETS
    // Generated from authentic-format neutral input records only. No expected subtitle data here.
    #include "crisp_packets.h"
#ifdef STUDIO_QA_CROSS_GROUP_PACKETS
    const unsigned char *data[] = {packet1,packet2,packet3,packet4,packet5,packet6};
    const jsize sizes[] = {sizeof packet1,sizeof packet2,sizeof packet3,sizeof packet4,sizeof packet5,sizeof packet6};
#else
    const unsigned char *data[] = {packet1, packet2, packet3};
    const jsize sizes[] = {sizeof packet1, sizeof packet2, sizeof packet3};
#endif
    const unsigned char *reply = data[i-1];
    jsize size = sizes[i-1];
#ifdef STUDIO_QA_NONVERBAL_PACKETS
    // Model access uses a verified fd lease, not the source descriptor directory. Select only
    // by the test WAV's own first PCM sample (0 or one 16-bit unit); no guessed filesystem path.
    jfloat marker = 0;
    (*env)->GetFloatArrayRegion(env, audio, 0, 1, &marker);
    if ((*env)->ExceptionCheck(env)) return NULL;
    if (marker != 0.0f && marker != 1.0f/32768.0f) { fail(env, "Unexpected neutral waveform"); return NULL; }
    if (marker != 0.0f) {
        const unsigned char *alternate[] = {only1,only2,only3,only4,only5,only6};
        const jsize lengths[] = {sizeof only1,sizeof only2,sizeof only3,sizeof only4,sizeof only5,sizeof only6};
        reply = alternate[i-1]; size = lengths[i-1];
    }
#endif
    jbyteArray out = (*env)->NewByteArray(env, size);
    if (out) (*env)->SetByteArrayRegion(env, out, 0, size, (const jbyte *)reply);
    return out;
#else
    static const char *lines[] = {"朝の光。", "窓が開いた。", "風が入る。"};
    // The x86_64 QA ABI is little-endian. One raw segment, 10..40 centiseconds, no token rows.
    int32_t count = 1, length = (int32_t)strlen(lines[i-1]), tokens = 0;
    int64_t start = 10, end = 40;
    jbyte bytes[128];
    memcpy(bytes, &count, 4); memcpy(bytes+4, &start, 8); memcpy(bytes+12, &end, 8);
    memcpy(bytes+20, &length, 4); memcpy(bytes+24, lines[i-1], length); memcpy(bytes+24+length, &tokens, 4);
    jbyteArray out = (*env)->NewByteArray(env, 28+length);
    if (out) (*env)->SetByteArrayRegion(env, out, 0, 28+length, bytes);
    return out;
#endif
}
