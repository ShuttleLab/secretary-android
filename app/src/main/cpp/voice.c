#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include "tinyasr.h"

#define JNI(name) Java_org_shuttlelab_secretary_voice_TinyAsr_##name

// 句柄只由一个识别协程持有，释放会话后才能释放模型。
// EN: One recognition coroutine owns the handle. Its model must outlive the session.
typedef struct {
    tinyasr_models *models;
    tinyasr_session *session;
} Voice;

static void destroy(Voice *v) {
    if (!v) return;
    tinyasr_session_free(v->session);
    tinyasr_free(v->models);
    free(v);
}

JNIEXPORT jlong JNICALL JNI(open)(JNIEnv *env, jobject self, jstring asr, jstring vad, jboolean chinese) {
    Voice *v = calloc(1, sizeof(Voice));
    if (!v) return 0;
    const char *model = (*env)->GetStringUTFChars(env, asr, NULL);
    if (model) {
        const char *detector = (*env)->GetStringUTFChars(env, vad, NULL);
        if (detector) {
            v->models = tinyasr_load_file(model, detector, NULL, 0);
            (*env)->ReleaseStringUTFChars(env, vad, detector);
        }
        (*env)->ReleaseStringUTFChars(env, asr, model);
    }
    if (v->models) {
        v->session = tinyasr_session_new(v->models, chinese ? "zh-Hans" : "en", NULL, 4, 0, NULL, 0);
    }
    if (!v->session) {
        destroy(v);
        return 0;
    }
    return (jlong)(intptr_t)v;
}

// 返回标准 UTF-8 字节，避免 JNI 修改版 UTF-8 对生僻字的限制。空数组引用表示结束。
// EN: Return standard UTF-8 bytes, preserving supplementary characters. Null PCM finishes the stream.
JNIEXPORT jbyteArray JNICALL JNI(decode)(JNIEnv *env, jobject self, jlong handle, jshortArray audio) {
    Voice *v = (Voice *)(intptr_t)handle;
    const char *events;
    if (audio) {
        jshort samples[1600];
        float pcm[1600];
        jsize n = (*env)->GetArrayLength(env, audio);
        if (n > 1600) return NULL;
        (*env)->GetShortArrayRegion(env, audio, 0, n, samples);
        if ((*env)->ExceptionCheck(env)) return NULL;
        for (jsize i = 0; i < n; i++) pcm[i] = samples[i] / 32768.0f;
        events = tinyasr_session_push(v->session, pcm, n);
    } else {
        events = tinyasr_session_finish(v->session);
    }
    if (!events) return NULL;
    jsize size = (jsize)strlen(events);
    jbyteArray bytes = (*env)->NewByteArray(env, size);
    if (bytes) (*env)->SetByteArrayRegion(env, bytes, 0, size, (const jbyte *)events);
    return bytes;
}

JNIEXPORT void JNICALL JNI(close)(JNIEnv *env, jobject self, jlong handle) {
    destroy((Voice *)(intptr_t)handle);
}
