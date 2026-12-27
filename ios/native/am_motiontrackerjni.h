#pragma once

#include <jni.h>

#ifdef __cplusplus
extern "C" {
#endif

jlong Java_app_absentmotion_media_MotionTracker_nativeCreate(JNIEnv* env, jclass a1, jdoubleArray points, jint patchRadius, jint searchRadius, jbyteArray model);
jboolean Java_app_absentmotion_media_MotionTracker_nativeTrack(JNIEnv* env, jclass a1, jlong value, jbyteArray luma, jint width, jint height, jdoubleArray out);
void Java_app_absentmotion_media_MotionTracker_nativeRelease(JNIEnv* a0, jclass a1, jlong value);

#ifdef __cplusplus
}
#endif
