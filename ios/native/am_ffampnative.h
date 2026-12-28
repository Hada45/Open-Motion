#pragma once

#include <jni.h>

#ifdef __cplusplus
extern "C" {
#endif

jstring Java_app_absentmotion_media_FfampNative_probe(JNIEnv* e, jobject a1, jstring path);
jdoubleArray Java_app_absentmotion_media_FfampNative_packets(JNIEnv* e, jobject a1, jstring path, jint stream);
jlong Java_app_absentmotion_media_FfampNative_pcmOpen(JNIEnv* e, jobject a1, jstring path, jint rate, jint channels, jdouble seconds);
jint Java_app_absentmotion_media_FfampNative_pcmRead(JNIEnv* e, jobject a1, jlong h, jbyteArray out, jint count, jboolean whole);
void Java_app_absentmotion_media_FfampNative_pcmClose(JNIEnv* a0, jobject a1, jlong h);
jlong Java_app_absentmotion_media_FfampNative_framesOpen(JNIEnv* e, jobject a1, jstring path, jint width, jint height, jint layout, jboolean rotate, jboolean software);
jdoubleArray Java_app_absentmotion_media_FfampNative_framesInfo(JNIEnv* e, jobject a1, jlong h);
jint Java_app_absentmotion_media_FfampNative_framesIndexAt(JNIEnv* a0, jobject a1, jlong h, jdouble seconds);
jint Java_app_absentmotion_media_FfampNative_framesKeyNear(JNIEnv* a0, jobject a1, jlong h, jint index);
jdouble Java_app_absentmotion_media_FfampNative_framesSeconds(JNIEnv* a0, jobject a1, jlong h, jint index);
jboolean Java_app_absentmotion_media_FfampNative_framesRead(JNIEnv* e, jobject a1, jlong h, jint index, jbyteArray out);
void Java_app_absentmotion_media_FfampNative_framesClose(JNIEnv* a0, jobject a1, jlong h);
jstring Java_app_absentmotion_media_FfampNative_openProblem(JNIEnv* e, jobject a1, jstring path);
jboolean Java_app_absentmotion_media_FfampNative_divxDecoder(JNIEnv* a0, jobject a1);
void Java_app_absentmotion_media_FfampNative_disableSystemEncoder(JNIEnv* a0, jobject a1);
jstring Java_app_absentmotion_media_FfampNative_encoders(JNIEnv* e, jobject a1);
jboolean Java_app_absentmotion_media_FfampNative_encoderWorks(JNIEnv* e, jobject a1, jstring codec, jint width, jint height, jint fps, jint bitrate, jboolean software);
jlong Java_app_absentmotion_media_FfampNative_exportOpen(JNIEnv* e, jobject a1, jstring path, jstring codec, jint width, jint height, jint fps, jint bitrate, jint sound, jint soundBitrate, jint rate, jint channels, jstring pcmPath, jboolean software);
jlong Java_app_absentmotion_media_FfampNative_exportOpenHw(JNIEnv* e, jobject a1, jstring path, jstring codec, jint width, jint height, jint fps, jint bitrate, jint sound, jint soundBitrate, jint rate, jint channels, jstring pcmPath, jboolean software);
jboolean Java_app_absentmotion_media_FfampNative_opticalFlow(JNIEnv* a0, jobject a1);
jboolean Java_app_absentmotion_media_FfampNative_exportFrame(JNIEnv* e, jobject a1, jlong h, jbyteArray pixels);
jstring Java_app_absentmotion_media_FfampNative_exportFinish(JNIEnv* e, jobject a1, jlong h);
jstring Java_app_absentmotion_media_FfampNative_exportProblem(JNIEnv* e, jobject a1, jlong h);
void Java_app_absentmotion_media_FfampNative_exportStop(JNIEnv* a0, jobject a1, jlong h);
void Java_app_absentmotion_media_FfampNative_exportClose(JNIEnv* a0, jobject a1, jlong h);
jlong Java_app_absentmotion_media_FfampNative_soundOpen(JNIEnv* e, jobject a1, jstring path, jint format, jint rate, jint channels, jint bitrate);
jboolean Java_app_absentmotion_media_FfampNative_soundWrite(JNIEnv* e, jobject a1, jlong h, jbyteArray data, jint frames, jboolean floats);
jstring Java_app_absentmotion_media_FfampNative_soundFinish(JNIEnv* e, jobject a1, jlong h);
void Java_app_absentmotion_media_FfampNative_soundClose(JNIEnv* a0, jobject a1, jlong h);
jdoubleArray Java_app_absentmotion_media_FfampNative_times(JNIEnv* e, jobject a1, jstring path, jboolean decoded, jdouble from);
jstring Java_app_absentmotion_media_FfampNative_compress(JNIEnv* e, jobject a1, jstring input, jstring output, jlong startUs, jlong endUs, jint width, jint height, jint fps, jint bitrate, jint sound, jint soundBitrate, jboolean software, jboolean proxy, jobject progress);
jstring Java_app_absentmotion_media_FfampNative_trim(JNIEnv* e, jobject a1, jstring input, jstring output, jlong startUs, jlong endUs, jobject progress);
jstring Java_app_absentmotion_media_FfampNative_extractAudio(JNIEnv* e, jobject a1, jstring input, jstring output, jint how, jint bitrate, jint track, jlong startUs, jobject progress);
jdoubleArray Java_app_absentmotion_media_FfampNative_reverse(JNIEnv* e, jobject a1, jstring input, jstring output, jlong startUs, jlong endUs, jobject progress);
jdoubleArray Java_app_absentmotion_media_FfampNative_gifVideo(JNIEnv* e, jobject a1, jstring input, jstring colour, jstring matte, jobject progress);
jstring Java_app_absentmotion_media_FfampNative_join(JNIEnv* e, jobject a1, jobjectArray inputs, jstring output, jboolean copy, jint width, jint height, jint fps, jint bitrate, jint soundBitrate, jobject progress);
jstring Java_app_absentmotion_media_FfampNative_merge(JNIEnv* e, jobject a1, jstring video, jstring audio, jstring output);
jintArray Java_app_absentmotion_media_FfampNative_cover(JNIEnv* e, jobject a1, jstring path, jint maxSide);
jstring Java_app_absentmotion_media_FfampNative_stripAudio(JNIEnv* e, jobject a1, jstring input, jstring output);
jstring Java_app_absentmotion_media_FfampNative_rewrap(JNIEnv* e, jobject a1, jstring input, jstring output);
jintArray Java_app_absentmotion_media_FfampNative_framesSteady(JNIEnv* e, jobject a1, jlong h, jdouble start, jdouble fps, jdouble length);
jlong Java_app_absentmotion_media_FfampNative_sinkOpen(JNIEnv* e, jobject a1, jstring path, jint width, jint height, jint layout, jstring rate, jdouble start, jstring audioFrom, jdouble audioStart, jdouble audioLength, jdouble limit);
jboolean Java_app_absentmotion_media_FfampNative_sinkWrite(JNIEnv* e, jobject a1, jlong h, jbyteArray pixels);
jboolean Java_app_absentmotion_media_FfampNative_sinkFinish(JNIEnv* a0, jobject a1, jlong h);
void Java_app_absentmotion_media_FfampNative_sinkClose(JNIEnv* a0, jobject a1, jlong h);
jstring Java_app_absentmotion_media_FfampNative_speech(JNIEnv* e, jobject a1, jstring input, jstring output, jint rate, jdouble speed, jdouble pitch);
jstring Java_app_absentmotion_media_FfampNative_devices(JNIEnv* e, jobject a1);
jlong Java_app_absentmotion_media_FfampNative_cameraOpen(JNIEnv* e, jobject a1, jstring video, jstring audio, jstring record, jint maxWidth);
jintArray Java_app_absentmotion_media_FfampNative_cameraState(JNIEnv* e, jobject a1, jlong h);
jint Java_app_absentmotion_media_FfampNative_cameraCopy(JNIEnv* e, jobject a1, jlong h, jbyteArray out);
jbyteArray Java_app_absentmotion_media_FfampNative_cameraStill(JNIEnv* e, jobject a1, jlong h, jintArray size, jint waitMs);
jstring Java_app_absentmotion_media_FfampNative_cameraFailed(JNIEnv* e, jobject a1, jlong h);
jstring Java_app_absentmotion_media_FfampNative_cameraFinish(JNIEnv* e, jobject a1, jlong h);
void Java_app_absentmotion_media_FfampNative_cameraClose(JNIEnv* a0, jobject a1, jlong h);

#ifdef __cplusplus
}
#endif
