#pragma once

#include <jni.h>

#ifdef __cplusplus
extern "C" {
#endif

jstring Java_app_absentmotion_ai_AiNative_nativeGpu(JNIEnv * env, jobject a1);
jint Java_app_absentmotion_ai_AiNative_nativeCpuCores(JNIEnv *, jobject a1);
jlong Java_app_absentmotion_ai_AiNative_nativeOpen(JNIEnv * env, jobject a1, jstring param, jstring bin, jstring blendBin, jfloat weight, jboolean useGpu);
jboolean Java_app_absentmotion_ai_AiNative_nativeOnGpu(JNIEnv *, jobject a1, jlong handle);
void Java_app_absentmotion_ai_AiNative_nativeCancel(JNIEnv *, jobject a1, jlong handle);
void Java_app_absentmotion_ai_AiNative_nativeClearCancel(JNIEnv *, jobject a1, jlong handle);
void Java_app_absentmotion_ai_AiNative_nativeClose(JNIEnv *, jobject a1, jlong handle);
jint Java_app_absentmotion_ai_AiNative_nativeInpaint(JNIEnv * env, jobject a1, jlong handle, jintArray pixels, jbyteArray mask, jint width, jint height, jintArray output);
jint Java_app_absentmotion_ai_AiNative_nativeUpscale(JNIEnv * env, jobject a1, jlong handle, jintArray input, jint width, jint height, jint netScale, jint outScale, jint tile, jint overlap, jintArray output);
jint Java_app_absentmotion_ai_AiNative_nativeInterpolate(JNIEnv * env, jobject a1, jlong handle, jintArray first, jintArray second, jint width, jint height, jfloat t, jint padding, jint maxPixels, jintArray output);
jint Java_app_absentmotion_ai_AiNative_nativeForward(JNIEnv * env, jobject a1, jlong handle, jfloatArray input, jintArray shapes, jfloatArray output, jintArray outShapes);
jlong Java_app_absentmotion_ai_AiNative_nativeOpenStrict(JNIEnv * env, jobject a1, jstring param, jstring bin, jboolean checked);

#ifdef __cplusplus
}
#endif
