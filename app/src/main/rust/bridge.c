#include <jni.h>
#include <stddef.h>
extern float quiet_frame(jshort *, size_t, float);
extern void quiet_frame_adaptive(jshort *, size_t, jfloat *, size_t, jint);
JNIEXPORT jfloat JNICALL Java_app_meedow_stt_audio_QuietInput_process(
        JNIEnv *env, jclass cls, jshortArray array, jfloat gain) {
    jsize n = (*env)->GetArrayLength(env, array);
    if (n <= 0) return gain;
    jshort *pcm = (*env)->GetShortArrayElements(env, array, NULL);
    if (!pcm) return gain;
    float next = quiet_frame(pcm, (size_t)n, gain);
    (*env)->ReleaseShortArrayElements(env, array, pcm, 0);
    return next;
}
JNIEXPORT void JNICALL Java_app_meedow_stt_audio_QuietInput_processAdaptive(
        JNIEnv *env, jclass cls, jshortArray array, jfloatArray stateArray, jboolean whisperMode) {
    if (!array || !stateArray) return;
    jsize n = (*env)->GetArrayLength(env, array);
    jsize stateLen = (*env)->GetArrayLength(env, stateArray);
    if (n <= 0 || stateLen <= 0) return;
    jshort *pcm = (*env)->GetShortArrayElements(env, array, NULL);
    if (!pcm) return;
    jfloat *state = (*env)->GetFloatArrayElements(env, stateArray, NULL);
    if (!state) {
        (*env)->ReleaseShortArrayElements(env, array, pcm, JNI_ABORT);
        return;
    }
    quiet_frame_adaptive(pcm, (size_t)n, state, (size_t)stateLen, whisperMode ? 1 : 0);
    (*env)->ReleaseFloatArrayElements(env, stateArray, state, 0);
    (*env)->ReleaseShortArrayElements(env, array, pcm, 0);
}
