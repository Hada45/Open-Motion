#pragma once

#include <jni.h>

#ifdef __cplusplus
extern "C" {
#endif

jlong Java_app_absentmotion_pc_engine_DesktopNative_create(JNIEnv* a0, jobject a1);
jint Java_app_absentmotion_pc_engine_DesktopNative_gpuState(JNIEnv* a0, jobject a1);
void Java_app_absentmotion_pc_engine_DesktopNative_useSoftware(JNIEnv* a0, jobject a1, jboolean on);
jboolean Java_app_absentmotion_pc_engine_DesktopNative_gpuLost(JNIEnv* a0, jobject a1, jlong h);
void Java_app_absentmotion_pc_engine_DesktopNative_trim(JNIEnv* a0, jobject a1, jlong h);
void Java_app_absentmotion_pc_engine_DesktopNative_release(JNIEnv* e, jobject o, jlong h);
jlong Java_app_absentmotion_pc_engine_DesktopNative_gpuBytes(JNIEnv* a0, jobject a1, jlong h);
jstring Java_app_absentmotion_pc_engine_DesktopNative_gpuName(JNIEnv* e, jobject a1);
void Java_app_absentmotion_pc_engine_DesktopNative_destroy(JNIEnv* a0, jobject a1, jlong h);
void Java_app_absentmotion_pc_engine_DesktopNative_setAudio(JNIEnv* env, jobject a1, jlong h, jlong source, jbyteArray bytes);
void Java_app_absentmotion_pc_engine_DesktopNative_effectPicture(JNIEnv* e, jobject a1, jstring name, jbyteArray png);
jstring Java_app_absentmotion_pc_engine_DesktopNative_loadEffect(JNIEnv* e, jobject a1, jlong h, jstring xml);
jstring Java_app_absentmotion_pc_engine_DesktopNative_setScene(JNIEnv* e, jobject a1, jlong h, jstring xml, jboolean keepHeld);
jstring Java_app_absentmotion_pc_engine_DesktopNative_setSceneFile(JNIEnv* e, jobject a1, jlong h, jstring path, jboolean keepHeld);
jboolean Java_app_absentmotion_pc_engine_DesktopNative_setPicture(JNIEnv* e, jobject a1, jlong h, jstring uri, jstring path, jboolean raw);
jboolean Java_app_absentmotion_pc_engine_DesktopNative_setFrame(JNIEnv* e, jobject a1, jlong h, jstring uri, jint w, jint height, jbyteArray bytes);
void Java_app_absentmotion_pc_engine_DesktopNative_clearLayerFrames(JNIEnv* a0, jobject a1, jlong h);
jboolean Java_app_absentmotion_pc_engine_DesktopNative_hasLayerFrame(JNIEnv* e, jobject a1, jlong h, jstring uri, jlong layer);
void Java_app_absentmotion_pc_engine_DesktopNative_forgetHeld(JNIEnv* a0, jobject a1, jlong h);
void Java_app_absentmotion_pc_engine_DesktopNative_dropVideo(JNIEnv* e, jobject a1, jlong h, jstring uri);
jboolean Java_app_absentmotion_pc_engine_DesktopNative_setLayerFrame(JNIEnv* e, jobject a1, jlong h, jstring uri, jlong layer, jint w, jint height, jbyteArray data);
jboolean Java_app_absentmotion_pc_engine_DesktopNative_interpolate(JNIEnv* e, jobject a1, jlong h, jstring uri, jlong layer, jint w, jint height, jbyteArray first, jbyteArray second, jbyteArray before, jbyteArray after, jbyteArray made, jfloat t, jint mode, jfloat blur, jfloatArray parameters);
jlongArray Java_app_absentmotion_pc_engine_DesktopNative_videoTrail(JNIEnv* e, jobject a1, jlong h, jstring uri, jlong layer, jlong shown, jlongArray tags, jfloat step);
jboolean Java_app_absentmotion_pc_engine_DesktopNative_videoTrailKeep(JNIEnv* e, jobject a1, jlong h, jstring uri, jlong layer, jlong tag);
void Java_app_absentmotion_pc_engine_DesktopNative_trailBudget(JNIEnv* a0, jobject a1, jlong h, jint layerMb, jint totalMb);
jint Java_app_absentmotion_pc_engine_DesktopNative_moshStart(JNIEnv* e, jobject a1, jlong h, jstring uri, jlong layer, jlongArray stamps, jfloatArray values);
jboolean Java_app_absentmotion_pc_engine_DesktopNative_moshFrame(JNIEnv* e, jobject a1, jlong h, jstring uri, jlong layer, jint step, jint w, jint height, jbyteArray data);
jboolean Java_app_absentmotion_pc_engine_DesktopNative_render(JNIEnv* e, jobject a1, jlong h, jdouble time, jint w, jint height, jobject buffer);
jboolean Java_app_absentmotion_pc_engine_DesktopNative_samePreview(JNIEnv* e, jobject a1, jlong h, jdouble time, jlong layer, jint w, jint height, jfloat scale, jfloat dx, jfloat dy, jint background, jlong selectedId, jint handles, jboolean pixels, jint pixelDivisor, jfloat gridSpacing, jint solo, jlongArray soloIds, jfloatArray guides, jfloat refPx);
jboolean Java_app_absentmotion_pc_engine_DesktopNative_renderPreview(JNIEnv* e, jobject a1, jlong h, jdouble time, jint w, jint height, jlong address, jlong rowBytes, jfloat scale, jfloat dx, jfloat dy, jint background, jlong selectedId, jint handles, jboolean pixels, jint pixelDivisor, jfloat gridSpacing, jint solo, jlongArray soloIds, jfloatArray guides, jfloat refPx);
jboolean Java_app_absentmotion_pc_engine_DesktopNative_previewReady(JNIEnv* a0, jobject a1, jlong h);
jboolean Java_app_absentmotion_pc_engine_DesktopNative_takePreview(JNIEnv* a0, jobject a1, jlong h, jlong address, jint w, jint height, jlong rowBytes);
jfloatArray Java_app_absentmotion_pc_engine_DesktopNative_previewTimes(JNIEnv* e, jobject a1);
jboolean Java_app_absentmotion_pc_engine_DesktopNative_presentPreview(JNIEnv* e, jobject a1, jlong h, jdouble time, jlong layer, jint w, jint height, jfloat scale, jfloat dx, jfloat dy, jint background, jlong selectedId, jint handles, jboolean pixels, jint pixelDivisor, jfloat gridSpacing, jint solo, jlongArray soloIds, jfloatArray guides, jfloat refPx);
jdouble Java_app_absentmotion_pc_engine_DesktopNative_presentedMs(JNIEnv* a0, jobject a1);
jbyteArray Java_app_absentmotion_pc_engine_DesktopNative_still(JNIEnv* e, jobject a1, jlong h, jdouble time, jint w, jint height, jboolean accurate);
jboolean Java_app_absentmotion_pc_engine_DesktopNative_stillInto(JNIEnv* e, jobject a1, jlong h, jdouble time, jint w, jint height, jbyteArray out);
jint Java_app_absentmotion_pc_engine_DesktopNative_exportFrame(JNIEnv* e, jobject a1, jlong h, jdouble time, jint w, jint height, jbyteArray out);
void Java_app_absentmotion_pc_engine_DesktopNative_watchDrawing(JNIEnv* e, jobject a1, jstring file);
jlong Java_app_absentmotion_pc_engine_DesktopNative_worked(JNIEnv* a0, jobject a1);
jint Java_app_absentmotion_pc_engine_DesktopNative_exportFlush(JNIEnv* e, jobject a1, jlong h, jbyteArray out);
jboolean Java_app_absentmotion_pc_engine_DesktopNative_setPixels(JNIEnv* e, jobject a1, jlong h, jstring uri, jint w, jint height, jintArray argb);
jboolean Java_app_absentmotion_pc_engine_DesktopNative_setModel(JNIEnv* e, jobject a1, jstring uri, jfloatArray positions, jfloatArray normals, jfloatArray uvs, jintArray colors, jintArray triangles, jintArray slots, jboolean twoSided, jintArray parts, jintArray skinInts, jfloatArray skinFloats, jfloatArray surfaces);
void Java_app_absentmotion_pc_engine_DesktopNative_dropPicture(JNIEnv* e, jobject a1, jlong h, jstring uri);
void Java_app_absentmotion_pc_engine_DesktopNative_setCameraView(JNIEnv* a0, jobject a1, jlong h, jboolean on);
void Java_app_absentmotion_pc_engine_DesktopNative_setSpaceView(JNIEnv* a0, jobject a1, jlong h, jboolean on, jfloat yaw, jfloat pitch, jfloat distance, jfloat panX, jfloat panY, jfloat panZ);
void Java_app_absentmotion_pc_engine_DesktopNative_setAccurateBlur(JNIEnv* a0, jobject a1, jlong h, jboolean on);
void Java_app_absentmotion_pc_engine_DesktopNative_setPlaying(JNIEnv* a0, jobject a1, jlong h, jboolean on);
void Java_app_absentmotion_pc_engine_DesktopNative_setMoving(JNIEnv* a0, jobject a1, jlong h, jboolean on);
void Java_app_absentmotion_pc_engine_DesktopNative_stopPreview(JNIEnv* a0, jobject a1);
jfloatArray Java_app_absentmotion_pc_engine_DesktopNative_propertyNumbers(JNIEnv* e, jobject a1, jlong h, jlong id, jint effect, jstring name, jdouble t);
jfloatArray Java_app_absentmotion_pc_engine_DesktopNative_layerMatrix(JNIEnv* e, jobject a1, jlong h, jlong id, jdouble t);
jfloatArray Java_app_absentmotion_pc_engine_DesktopNative_layerBounds(JNIEnv* e, jobject a1, jlong h, jlong id, jdouble t);
jfloatArray Java_app_absentmotion_pc_engine_DesktopNative_modelJoints(JNIEnv* e, jobject a1, jlong h, jlong id, jdouble t);
jfloatArray Java_app_absentmotion_pc_engine_DesktopNative_textGlyphs(JNIEnv* e, jobject a1, jlong h, jlong id, jdouble t);
jboolean Java_app_absentmotion_pc_engine_DesktopNative_setTextGlyphs(JNIEnv* e, jobject a1, jlong h, jlong id, jfloatArray values);
jstring Java_app_absentmotion_pc_engine_DesktopNative_layerOutline(JNIEnv* e, jobject a1, jlong h, jlong id, jdouble t);
jbyteArray Java_app_absentmotion_pc_engine_DesktopNative_shapeIcon(JNIEnv* e, jobject a1, jlong h, jstring xml, jint size, jint color);
jlong Java_app_absentmotion_pc_engine_DesktopNative_hitTest(JNIEnv* a0, jobject a1, jlong h, jfloat x, jfloat y, jdouble t);
jfloatArray Java_app_absentmotion_pc_engine_DesktopNative_layerQuad(JNIEnv* e, jobject a1, jlong h, jlong id, jdouble t);
jstring Java_app_absentmotion_pc_engine_DesktopNative_shapeOutline(JNIEnv* e, jobject a1, jstring scene, jfloat t, jboolean rounded);
jboolean Java_app_absentmotion_pc_engine_DesktopNative_fontOpens(JNIEnv* e, jobject a1, jbyteArray data, jint faces);
jfloat Java_app_absentmotion_pc_engine_DesktopNative_ease(JNIEnv* e, jobject a1, jstring easing, jfloat u);
jfloatArray Java_app_absentmotion_pc_engine_DesktopNative_blipTimes(JNIEnv* e, jobject a1, jstring text, jfloat speed, jfloat pause, jint every);
jbyteArray Java_app_absentmotion_pc_engine_DesktopNative_encodeWebp(JNIEnv* e, jobject a1, jbyteArray rgba, jint w, jint h, jint quality, jboolean lossless);
void Java_app_absentmotion_pc_engine_DesktopNative_exportPriority(JNIEnv* a0, jobject a1, jboolean low);
void Java_app_absentmotion_pc_engine_DesktopNative_lowerThread(JNIEnv* a0, jobject a1);
jlong Java_app_absentmotion_pc_engine_DesktopNative_ffampVideoOpen(JNIEnv* e, jobject a1, jstring path);
jdoubleArray Java_app_absentmotion_pc_engine_DesktopNative_ffampVideoInfo(JNIEnv* e, jobject a1, jlong v);
jint Java_app_absentmotion_pc_engine_DesktopNative_ffampVideoFrame(JNIEnv* e, jobject a1, jlong h, jlong v, jstring uri, jlong timeUs, jboolean exact);
jint Java_app_absentmotion_pc_engine_DesktopNative_ffampVideoFrameLayer(JNIEnv* e, jobject a1, jlong h, jlong v, jstring uri, jlong layer, jlong timeUs, jint waitMs);
void Java_app_absentmotion_pc_engine_DesktopNative_ffampVideoClose(JNIEnv* a0, jobject a1, jlong v);
jboolean Java_app_absentmotion_pc_engine_DesktopNative_ffampVideoFlat(JNIEnv* a0, jobject a1, jlong v, jlong layer);
jint Java_app_absentmotion_pc_engine_DesktopNative_ffampVideoRest(JNIEnv* a0, jobject a1, jlong v);
void Java_app_absentmotion_pc_engine_DesktopNative_ffampFullFrames(JNIEnv* a0, jobject a1, jboolean on);
void Java_app_absentmotion_pc_engine_DesktopNative_ffampFewerFrames(JNIEnv* a0, jobject a1, jboolean on);
jfloatArray Java_app_absentmotion_pc_engine_DesktopNative_detectFaces(JNIEnv * env, jobject a1, jintArray pixels, jint width, jint height);
jbyteArray Java_app_absentmotion_pc_engine_DesktopNative_subjectLabels(JNIEnv * env, jobject a1, jintArray pixels, jint width, jint height);

#ifdef __cplusplus
}
#endif
