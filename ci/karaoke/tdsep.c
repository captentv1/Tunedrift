/*
 * Tunedrift "AI karaoke": a small JNI bridge to sherpa-onnx's C API (Spleeter, 2 stems: voice and music).
 * Built by the CI for each phone type and downloaded with the model the first time the feature is used.
 */
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include "c-api.h"

#define FN(name) Java_com_musicflow_play_audio_VoiceSplit_##name

JNIEXPORT jlong JNICALL FN(nCreate)(JNIEnv *env, jclass cls, jstring vocals, jstring music, jint threads) {
  const char *v = (*env)->GetStringUTFChars(env, vocals, NULL);
  const char *m = (*env)->GetStringUTFChars(env, music, NULL);
  SherpaOnnxOfflineSourceSeparationConfig c = {0};
  c.model.spleeter.vocals = v;
  c.model.spleeter.accompaniment = m;
  c.model.num_threads = threads;
  c.model.provider = "cpu";
  const SherpaOnnxOfflineSourceSeparation *ss = SherpaOnnxCreateOfflineSourceSeparation(&c);
  (*env)->ReleaseStringUTFChars(env, vocals, v);
  (*env)->ReleaseStringUTFChars(env, music, m);
  return (jlong)(intptr_t)ss;
}

JNIEXPORT jint JNICALL FN(nRate)(JNIEnv *env, jclass cls, jlong h) {
  return SherpaOnnxOfflineSourceSeparationGetOutputSampleRate((const SherpaOnnxOfflineSourceSeparation *)(intptr_t)h);
}

JNIEXPORT void JNICALL FN(nDestroy)(JNIEnv *env, jclass cls, jlong h) {
  if (h) SherpaOnnxDestroyOfflineSourceSeparation((const SherpaOnnxOfflineSourceSeparation *)(intptr_t)h);
}

/* left/right at `rate` Hz → [voice L, voice R, music L, music R] at the output rate, or null. */
JNIEXPORT jobjectArray JNICALL FN(nProcess)(JNIEnv *env, jclass cls, jlong h, jfloatArray left, jfloatArray right, jint rate) {
  const SherpaOnnxOfflineSourceSeparation *ss = (const SherpaOnnxOfflineSourceSeparation *)(intptr_t)h;
  if (!ss) return NULL;
  jsize n = (*env)->GetArrayLength(env, left);
  float *l = (*env)->GetFloatArrayElements(env, left, NULL);
  float *r = (*env)->GetFloatArrayElements(env, right, NULL);
  const float *ch[2] = {l, r};
  const SherpaOnnxSourceSeparationOutput *out = SherpaOnnxOfflineSourceSeparationProcess(ss, ch, 2, n, rate);
  (*env)->ReleaseFloatArrayElements(env, left, l, JNI_ABORT);
  (*env)->ReleaseFloatArrayElements(env, right, r, JNI_ABORT);
  if (!out) return NULL;
  jclass fa = (*env)->FindClass(env, "[F");
  jobjectArray res = (*env)->NewObjectArray(env, 4, fa, NULL);
  for (int s = 0; s < 2 && s < out->num_stems; s++) {
    const SherpaOnnxSourceSeparationStem *st = &out->stems[s];
    for (int c = 0; c < 2; c++) {
      const float *src = st->samples[st->num_channels > c ? c : 0];
      jfloatArray a = (*env)->NewFloatArray(env, st->n);
      if (!a) { SherpaOnnxDestroySourceSeparationOutput(out); return NULL; }
      (*env)->SetFloatArrayRegion(env, a, 0, st->n, src);
      (*env)->SetObjectArrayElement(env, res, s * 2 + c, a);
      (*env)->DeleteLocalRef(env, a);
    }
  }
  SherpaOnnxDestroySourceSeparationOutput(out);
  return res;
}
