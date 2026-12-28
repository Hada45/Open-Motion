#include <android/hardware_buffer_jni.h>
#include <android/bitmap.h>
#include <android/native_window_jni.h>
#if defined(__aarch64__)
#include <asm/hwcap.h>
#endif
#include <jni.h>
#include <sys/auxv.h>
#include <vulkan/vulkan.h>

#include <algorithm>
#include <fstream>
#include <string>
#include <vector>

#include "easing.h"
#include "effects.h"
#include "engine.h"
#include "gl_yuv.h"
#include "scene.h"
#include "text.h"
#include "textanim.h"

#define JNI_FN(name) Java_app_absentmotion_engine_NativeEngine_##name

namespace {
am::Engine* engineOf(jlong handle) { return reinterpret_cast<am::Engine*>(handle); }
am::Target* targetOf(jlong handle) { return reinterpret_cast<am::Target*>(handle); }
am::InterpolationParams interpolationParams(JNIEnv* env, jfloatArray params) {
    jfloat p[7] = {4, 5, 6, 1, 0.15f, 4, 0};
    env->GetFloatArrayRegion(params, 0, std::min<jsize>(7, env->GetArrayLength(params)), p);
    return {(int)p[0], (int)p[1], (int)p[2], (int)p[3], p[4], (int)p[5], p[6] > 0};
}
}

extern "C" {

JNIEXPORT jlong JNICALL JNI_FN(nativeCreate)(JNIEnv* env, jclass, jint backend) {
    std::string error;
    auto engine = am::Engine::Make(static_cast<am::Backend>(backend), &error);
    if (!engine) {
        env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), error.c_str());
        return 0;
    }
    return reinterpret_cast<jlong>(engine.release());
}

JNIEXPORT void JNICALL JNI_FN(nativeSetPipelineDir)(JNIEnv* env, jclass, jstring dir) {
    const char* chars = env->GetStringUTFChars(dir, nullptr);
    am::SetPipelineDir(chars ? chars : "");
    if (chars) env->ReleaseStringUTFChars(dir, chars);
}

JNIEXPORT jstring JNICALL JNI_FN(nativeVulkanDevice)(JNIEnv* env, jclass) {
    VkInstanceCreateInfo ici = {VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
    VkInstance instance = VK_NULL_HANDLE;
    if (vkCreateInstance(&ici, nullptr, &instance) != VK_SUCCESS) return nullptr;
    uint32_t n = 1;
    VkPhysicalDevice device = VK_NULL_HANDLE;
    const VkResult r = vkEnumeratePhysicalDevices(instance, &n, &device);
    std::string line;
    if ((r == VK_SUCCESS || r == VK_INCOMPLETE) && n > 0) {
        VkPhysicalDeviceProperties props;
        vkGetPhysicalDeviceProperties(device, &props);
        line = std::to_string(props.vendorID) + "\t" + props.deviceName;
    }
    vkDestroyInstance(instance, nullptr);
    return line.empty() ? nullptr : env->NewStringUTF(line.c_str());
}

JNIEXPORT jlong JNICALL JNI_FN(nativeWorked)(JNIEnv*, jclass) {
    return (jlong)am::LayerWork();
}

JNIEXPORT void JNICALL JNI_FN(nativeDestroy)(JNIEnv*, jclass, jlong engine) {
    delete engineOf(engine);
}

JNIEXPORT jstring JNICALL JNI_FN(nativeInfo)(JNIEnv* env, jclass, jlong engine) {
    return env->NewStringUTF(engineOf(engine)->info().c_str());
}

JNIEXPORT jboolean JNICALL JNI_FN(nativeFailed)(JNIEnv*, jclass, jlong engine) {
    return !engine || engineOf(engine)->failed();
}

JNIEXPORT jlong JNICALL JNI_FN(nativeAttach)(JNIEnv* env, jclass, jlong engine, jobject surface,
                                            jboolean forEncoder) {
    ANativeWindow* window = ANativeWindow_fromSurface(env, surface);
    if (!window) return 0;
    am::Target* target = engineOf(engine)->attach(window, forEncoder);
    ANativeWindow_release(window);
    return reinterpret_cast<jlong>(target);
}

JNIEXPORT void JNICALL JNI_FN(nativeDetach)(JNIEnv*, jclass, jlong engine, jlong target) {
    engineOf(engine)->detach(targetOf(target));
}

JNIEXPORT jstring JNICALL JNI_FN(nativeTiming)(JNIEnv* env, jclass, jlong engine, jlong target) {
    return env->NewStringUTF(engineOf(engine)->timing(targetOf(target)).c_str());
}

JNIEXPORT jstring JNICALL JNI_FN(nativeSetScene)(JNIEnv* env, jclass, jlong engine, jbyteArray xml, jboolean keepHeld) {
    std::string text((size_t)env->GetArrayLength(xml), '\0');
    env->GetByteArrayRegion(xml, 0, (jsize)text.size(), reinterpret_cast<jbyte*>(text.data()));
    std::string error;
    return engineOf(engine)->setScene(text, &error, keepHeld) ? nullptr : env->NewStringUTF(error.c_str());
}

JNIEXPORT jstring JNICALL JNI_FN(nativeSetSceneFile)(JNIEnv* env, jclass, jlong engine, jbyteArray path, jboolean keepHeld) {
    std::string filename((size_t)env->GetArrayLength(path), '\0');
    env->GetByteArrayRegion(path, 0, (jsize)filename.size(), reinterpret_cast<jbyte*>(filename.data()));
    if (env->ExceptionCheck()) return nullptr;
    std::ifstream source(filename, std::ios::binary);
    std::string error;
    return engineOf(engine)->setScene(source, &error, keepHeld) ? nullptr : env->NewStringUTF(error.c_str());
}

JNIEXPORT void JNICALL JNI_FN(nativeSetAudio)(JNIEnv* env, jclass, jlong h, jlong source, jbyteArray bytes) {
    const jsize n = env->GetArrayLength(bytes);
    if (n < 0 || n > 16 * 1024 * 1024 || n % 36) return;
    std::vector<uint8_t> data(n);
    if (n) env->GetByteArrayRegion(bytes, 0, n, reinterpret_cast<jbyte*>(data.data()));
    if (!env->ExceptionCheck()) engineOf(h)->setAudio(source, std::move(data));
}
JNIEXPORT void JNICALL JNI_FN(nativeEffectPicture)(JNIEnv* env, jclass, jbyteArray name, jbyteArray png) {
    std::string text((size_t)env->GetArrayLength(name), '\0');
    env->GetByteArrayRegion(name, 0, (jsize)text.size(), reinterpret_cast<jbyte*>(text.data()));
    const jsize size = env->GetArrayLength(png);
    if (void* bytes = env->GetPrimitiveArrayCritical(png, nullptr)) {
        am::SetEffectPicture(text, bytes, (size_t)size);
        env->ReleasePrimitiveArrayCritical(png, bytes, JNI_ABORT);
    }
}
JNIEXPORT jstring JNICALL JNI_FN(nativeLoadEffect)(JNIEnv* env, jclass, jlong engine, jbyteArray xml) {
    std::string text((size_t)env->GetArrayLength(xml), '\0');
    env->GetByteArrayRegion(xml, 0, (jsize)text.size(), reinterpret_cast<jbyte*>(text.data()));
    return env->NewStringUTF(engineOf(engine)->loadEffect(text).c_str());
}

JNIEXPORT void JNICALL JNI_FN(nativeForgetHeld)(JNIEnv*, jclass, jlong engine) {
    engineOf(engine)->forgetHeld();
}

JNIEXPORT jint JNICALL JNI_FN(nativeMaxPictureSize)(JNIEnv*, jclass, jlong engine) {
    return engineOf(engine)->maxPictureSize();
}

JNIEXPORT jboolean JNICALL JNI_FN(nativeSetPicture)(JNIEnv* env, jclass, jlong engine, jbyteArray uri,
                                                    jlong layerId, jobject bitmap, jobject hardwareBuffer,
                                                    jboolean opaque, jint standard, jint range, jint left, jint top, jint right, jint bottom) {
    std::string text((size_t)env->GetArrayLength(uri), '\0');
    env->GetByteArrayRegion(uri, 0, (jsize)text.size(), reinterpret_cast<jbyte*>(text.data()));
    if (!bitmap) {
        auto* buffer = hardwareBuffer ? AHardwareBuffer_fromHardwareBuffer(env, hardwareBuffer) : nullptr;
        return engineOf(engine)->setPicture(text, layerId, buffer, nullptr, 0, 0, 0, opaque, standard, range, {left, top, right, bottom});
    }
    AndroidBitmapInfo info;
    void* pixels = nullptr;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
        info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
        AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) return false;
    const bool ok = engineOf(engine)->setPicture(text, layerId, nullptr, pixels, info.width, info.height,
                                                info.stride, opaque);
    AndroidBitmap_unlockPixels(env, bitmap);
    return ok;
}

JNIEXPORT jlong JNICALL JNI_FN(nativeSetVideoPicture)(JNIEnv* env, jclass, jlong engine, jbyteArray uri, jlong layerId, jobject hardwareBuffer,
                                                      jint standard, jint range, jint left, jint top, jint right, jint bottom, jboolean shrink) {
    std::string text((size_t)env->GetArrayLength(uri), '\0');
    env->GetByteArrayRegion(uri, 0, (jsize)text.size(), reinterpret_cast<jbyte*>(text.data()));
    am::VideoCopy* later = nullptr;
    bool small = false;
    const bool ok = engineOf(engine)->setPicture(text, layerId, AHardwareBuffer_fromHardwareBuffer(env, hardwareBuffer), nullptr, 0, 0, 0, true,
                                                standard, range, {left, top, right, bottom}, &later, shrink ? &small : nullptr);
    return ok || later ? reinterpret_cast<jlong>(later) | small : -1;
}

JNIEXPORT void JNICALL JNI_FN(nativeFinishVideoCopy)(JNIEnv*, jclass, jlong copy) {
    am::FinishVideoCopy(reinterpret_cast<am::VideoCopy*>(copy));
}

JNIEXPORT jboolean JNICALL JNI_FN(nativeSetVideoFrame)(JNIEnv* env, jclass, jlong engine, jbyteArray uri, jlong layerId,
                                                       jlong pts, jobject hardwareBuffer, jint standard, jint range, jint left, jint top, jint right, jint bottom) {
    std::string text((size_t)env->GetArrayLength(uri), '\0');
    env->GetByteArrayRegion(uri, 0, (jsize)text.size(), reinterpret_cast<jbyte*>(text.data()));
    return engineOf(engine)->setVideoFrame(text, layerId, pts, AHardwareBuffer_fromHardwareBuffer(env, hardwareBuffer), standard, range, {left, top, right, bottom});
}

JNIEXPORT jboolean JNICALL JNI_FN(nativeInterpolateVideo)(JNIEnv* env, jclass, jlong engine, jbyteArray uri, jlong layerId,
                                                          jlongArray frames, jfloat t, jint mode, jboolean soft, jfloat blur, jfloatArray params,
                                                          jobject made) {
    std::string text((size_t)env->GetArrayLength(uri), '\0');
    env->GetByteArrayRegion(uri, 0, (jsize)text.size(), reinterpret_cast<jbyte*>(text.data()));
    jlong f[4] = {0, 0, 0, 0};
    env->GetLongArrayRegion(frames, 0, std::min<jsize>(4, env->GetArrayLength(frames)), f);
    am::SmoothRequest request{f[0], f[1], f[2], f[3], t, static_cast<am::SmoothMode>(std::clamp<jint>(mode, 0, 3)), soft == JNI_TRUE, blur};
    AndroidBitmapInfo info;
    void* pixels = nullptr;
    if (made) {
        if (AndroidBitmap_getInfo(env, made, &info) != ANDROID_BITMAP_RESULT_SUCCESS || info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
            AndroidBitmap_lockPixels(env, made, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) return false;
        request.pixels = pixels;
        request.width = (int)info.width;
        request.height = (int)info.height;
        request.rowBytes = info.stride;
    }
    const bool ok = engineOf(engine)->interpolateVideo(text, layerId, request, interpolationParams(env, params));
    if (made) AndroidBitmap_unlockPixels(env, made);
    return ok;
}

JNIEXPORT jint JNICALL JNI_FN(nativeMoshStart)(JNIEnv* env, jclass, jlong engine, jbyteArray uri, jlong layerId, jlongArray pts,
                                                jfloatArray mosh, jfloatArray flow) {
    std::string text((size_t)env->GetArrayLength(uri), '\0');
    env->GetByteArrayRegion(uri, 0, (jsize)text.size(), reinterpret_cast<jbyte*>(text.data()));
    std::vector<int64_t> stamps((size_t)env->GetArrayLength(pts));
    env->GetLongArrayRegion(pts, 0, (jsize)stamps.size(), reinterpret_cast<jlong*>(stamps.data()));
    am::MoshParams params;
    jfloat p[6] = {params.intensity, params.block, params.decay, params.glitch, params.bloom, params.source};
    env->GetFloatArrayRegion(mosh, 0, std::min<jsize>(6, env->GetArrayLength(mosh)), p);
    params = {p[0], p[1], p[2], p[3], p[4], p[5], interpolationParams(env, flow)};
    return engineOf(engine)->moshStart(text, layerId, stamps, params);
}

JNIEXPORT jboolean JNICALL JNI_FN(nativeMoshFrame)(JNIEnv* env, jclass, jlong engine, jbyteArray uri, jlong layerId, jint step,
                                                   jobject hardwareBuffer, jint standard, jint range, jint left, jint top, jint right, jint bottom) {
    std::string text((size_t)env->GetArrayLength(uri), '\0');
    env->GetByteArrayRegion(uri, 0, (jsize)text.size(), reinterpret_cast<jbyte*>(text.data()));
    return engineOf(engine)->moshFrame(text, layerId, step, AHardwareBuffer_fromHardwareBuffer(env, hardwareBuffer), standard, range,
                                       {left, top, right, bottom});
}

JNIEXPORT void JNICALL JNI_FN(nativeSetTrailBudget)(JNIEnv*, jclass, jlong engine, jint layerMb) {
    engineOf(engine)->setTrailBudget(layerMb);
}

JNIEXPORT jlongArray JNICALL JNI_FN(nativeVideoTrail)(JNIEnv* env, jclass, jlong engine, jbyteArray uri, jlong layerId, jlong shown,
                                                      jlongArray tags, jfloat step) {
    std::string text((size_t)env->GetArrayLength(uri), '\0');
    env->GetByteArrayRegion(uri, 0, (jsize)text.size(), reinterpret_cast<jbyte*>(text.data()));
    std::vector<int64_t> wanted((size_t)env->GetArrayLength(tags));
    env->GetLongArrayRegion(tags, 0, (jsize)wanted.size(), reinterpret_cast<jlong*>(wanted.data()));
    const std::vector<int64_t> missing = engineOf(engine)->videoTrail(text, layerId, shown, wanted, step);
    jlongArray out = env->NewLongArray((jsize)missing.size());
    if (out) env->SetLongArrayRegion(out, 0, (jsize)missing.size(), reinterpret_cast<const jlong*>(missing.data()));
    return out;
}

JNIEXPORT jboolean JNICALL JNI_FN(nativeVideoTrailFrame)(JNIEnv* env, jclass, jlong engine, jbyteArray uri, jlong layerId, jlong tag,
                                                         jobject hardwareBuffer, jint standard, jint range, jint left, jint top, jint right, jint bottom) {
    std::string text((size_t)env->GetArrayLength(uri), '\0');
    env->GetByteArrayRegion(uri, 0, (jsize)text.size(), reinterpret_cast<jbyte*>(text.data()));
    return engineOf(engine)->videoTrailFrame(text, layerId, tag, AHardwareBuffer_fromHardwareBuffer(env, hardwareBuffer), standard, range,
                                             {left, top, right, bottom});
}

JNIEXPORT jint JNICALL JNI_FN(nativeRenderFrame)(JNIEnv*, jclass, jlong engine, jlong target, jdouble timeMs,
                                                 jint background, jlong presentTimeNs) {
    return engineOf(engine)->renderFrame(targetOf(target), timeMs, (uint32_t)background, presentTimeNs);
}

JNIEXPORT jint JNICALL JNI_FN(nativeRenderBuffer)(JNIEnv* env, jclass, jlong engine, jobject buffer, jdouble timeMs,
                                                  jint background) {
    return engineOf(engine)->renderBuffer(AHardwareBuffer_fromHardwareBuffer(env, buffer), timeMs, (uint32_t)background);
}

JNIEXPORT void JNICALL JNI_FN(nativeReleaseBuffers)(JNIEnv*, jclass, jlong engine) {
    engineOf(engine)->releaseBuffers();
}

JNIEXPORT void JNICALL JNI_FN(nativeTrim)(JNIEnv*, jclass, jlong engine) {
    engineOf(engine)->trim();
}

JNIEXPORT jint JNICALL JNI_FN(nativeRenderScene)(JNIEnv* env, jclass, jlong engine, jlong target, jdouble timeMs,
                                                 jfloat scale, jfloat dx, jfloat dy, jint background,
                                                 jlong selectedId, jint handles, jboolean pixels, jint pixelDivisor,
                                                 jfloat gridSpacing, jint solo, jlongArray soloIds,
                                                 jfloatArray guides, jfloat refPx, jint madeFor) {
    am::PreviewOptions view;
    view.madeFor = madeFor;
    view.pixels = pixels;
    view.pixelDivisor = pixelDivisor;
    view.refPx = refPx;
    view.gridSpacing = gridSpacing;
    view.solo = solo;
    if (soloIds) {
        std::vector<jlong> ids((size_t)env->GetArrayLength(soloIds));
        env->GetLongArrayRegion(soloIds, 0, (jsize)ids.size(), ids.data());
        view.ids.assign(ids.begin(), ids.end());
    }
    std::vector<jfloat> g((size_t)env->GetArrayLength(guides));
    env->GetFloatArrayRegion(guides, 0, (jsize)g.size(), g.data());
    for (size_t i = 0; i + 2 < g.size(); i += 3) view.guides.push_back({g[i] != 0, g[i + 1], g[i + 2] != 0});
    return engineOf(engine)->renderScene(targetOf(target), timeMs, scale, dx, dy, (uint32_t)background,
                                         selectedId, handles, view);
}

JNIEXPORT void JNICALL JNI_FN(nativeSetCameraView)(JNIEnv*, jclass, jlong engine, jboolean on) {
    engineOf(engine)->setCameraView(on);
}

JNIEXPORT void JNICALL JNI_FN(nativeSetSpaceView)(JNIEnv*, jclass, jlong engine, jboolean on, jfloat yaw, jfloat pitch,
                                                  jfloat distance, jfloat panX, jfloat panY, jfloat panZ) {
    engineOf(engine)->setSpaceView(on, yaw, pitch, distance, panX, panY, panZ);
}

JNIEXPORT void JNICALL JNI_FN(nativeStopPreview)(JNIEnv*, jclass) { am::StopPreview(); }

JNIEXPORT jint JNICALL JNI_FN(nativeMemoryState)(JNIEnv*, jclass) { return am::MemoryState(); }

JNIEXPORT jint JNICALL JNI_FN(nativeGraphicsMegabytes)(JNIEnv*, jclass) { return am::GraphicsMegabytes(); }

JNIEXPORT void JNICALL JNI_FN(nativeSetAccurateBlur)(JNIEnv*, jclass, jlong engine, jboolean on) {
    engineOf(engine)->setAccurateBlur(on);
}

JNIEXPORT void JNICALL JNI_FN(nativeSetMoving)(JNIEnv*, jclass, jlong engine, jboolean on) {
    engineOf(engine)->setMoving(on);
}

JNIEXPORT jint JNICALL JNI_FN(nativeCaptionCpuLevel)(JNIEnv*, jclass) {
#if defined(__aarch64__)
    const unsigned long need = HWCAP_ASIMDDP | HWCAP_ASIMDHP | HWCAP_FPHP | HWCAP_ATOMICS | HWCAP_ASIMDRDM | HWCAP_CRC32;
    if ((getauxval(AT_HWCAP) & need) != need) return 0;
    return (getauxval(AT_HWCAP2) & HWCAP2_I8MM) ? 2 : 1;
#elif defined(__x86_64__)
    return __builtin_cpu_supports("avx2") && __builtin_cpu_supports("fma") && __builtin_cpu_supports("f16c") ? 1 : 0;
#else
    return 0;
#endif
}

JNIEXPORT jintArray JNICALL JNI_FN(nativeFrameDebug)(JNIEnv* env, jclass, jint poison) {
    const jint seen[] = {gFrameDebug.sampler, gFrameDebug.divisor, gFrameDebug.hits, gFrameDebug.layout, gFrameDebug.queue};
    gFrameDebug = {poison};
    jintArray out = env->NewIntArray(5);
    if (out) env->SetIntArrayRegion(out, 0, 5, seen);
    return out;
}

JNIEXPORT jfloatArray JNICALL JNI_FN(nativeEase)(JNIEnv* env, jclass, jstring easing, jfloatArray us) {
    if (!easing) return nullptr;
    const char* text = env->GetStringUTFChars(easing, nullptr);
    if (!text) return nullptr;
    const am::Easing e = am::ParseEasing(text);
    env->ReleaseStringUTFChars(easing, text);
    const jsize n = env->GetArrayLength(us);
    std::vector<float> values((size_t)n);
    env->GetFloatArrayRegion(us, 0, n, values.data());
    for (float& v : values) v = am::Ease(e, v);
    jfloatArray out = env->NewFloatArray(n);
    if (out) env->SetFloatArrayRegion(out, 0, n, values.data());
    return out;
}

JNIEXPORT jstring JNICALL JNI_FN(nativeShapeOutline)(JNIEnv* env, jclass, jbyteArray scene, jfloat t, jboolean rounded) {
    const jsize n = env->GetArrayLength(scene);
    std::string xml((size_t)n, '\0');
    env->GetByteArrayRegion(scene, 0, n, reinterpret_cast<jbyte*>(xml.data()));
    std::string svg;
    if (!am::ShapeOutlineSvg(xml, t, rounded, &svg)) return nullptr;
    return env->NewStringUTF(svg.c_str());
}

JNIEXPORT jboolean JNICALL JNI_FN(nativeFontOpens)(JNIEnv* env, jclass, jbyteArray data, jint faces) {
    std::vector<jbyte> bytes((size_t)env->GetArrayLength(data));
    env->GetByteArrayRegion(data, 0, (jsize)bytes.size(), bytes.data());
    return am::FontOpens(bytes.data(), bytes.size(), faces);
}

JNIEXPORT jfloatArray JNICALL JNI_FN(nativeBlipTimes)(JNIEnv* env, jclass, jbyteArray text, jfloat speed, jfloat pause, jint every) {
    const jsize n = env->GetArrayLength(text);
    std::string utf8((size_t)n, '\0');
    env->GetByteArrayRegion(text, 0, n, reinterpret_cast<jbyte*>(utf8.data()));
    const std::vector<float> times = am::textanim::BlipTimes(utf8, speed, pause, every);
    jfloatArray out = env->NewFloatArray((jsize)times.size());
    if (out) env->SetFloatArrayRegion(out, 0, (jsize)times.size(), times.data());
    return out;
}

JNIEXPORT jfloatArray JNICALL JNI_FN(nativeLayerQuad)(JNIEnv* env, jclass, jlong engine, jlong layerId,
                                                      jdouble timeMs) {
    float xy[8];
    if (!engineOf(engine)->layerQuad(layerId, timeMs, xy)) return nullptr;
    jfloatArray out = env->NewFloatArray(8);
    if (!out) {
        env->ExceptionClear();
        return nullptr;
    }
    env->SetFloatArrayRegion(out, 0, 8, xy);
    return out;
}

JNIEXPORT jfloatArray JNICALL JNI_FN(nativePropertyNumbers)(JNIEnv* env, jclass, jlong engine, jlong layerId, jint effect, jstring name, jdouble timeMs) {
    const char* text = env->GetStringUTFChars(name, nullptr);
    if (!text) return nullptr;
    float values[3];
    const bool ok = engineOf(engine)->propertyNumbers(layerId, effect, text, timeMs, values);
    env->ReleaseStringUTFChars(name, text);
    if (!ok) return nullptr;
    jfloatArray out = env->NewFloatArray(3);
    if (!out) return nullptr;
    env->SetFloatArrayRegion(out, 0, 3, values);
    return out;
}

JNIEXPORT jfloatArray JNICALL JNI_FN(nativeLayerMatrix)(JNIEnv* env, jclass, jlong engine, jlong layerId, jdouble timeMs) {
    float m[18];
    if (!engineOf(engine)->layerMatrix(layerId, timeMs, m)) return nullptr;
    jfloatArray out = env->NewFloatArray(18);
    if (!out) {
        env->ExceptionClear();
        return nullptr;
    }
    env->SetFloatArrayRegion(out, 0, 18, m);
    return out;
}

JNIEXPORT jfloatArray JNICALL JNI_FN(nativeLayerBounds)(JNIEnv* env, jclass, jlong engine, jlong layerId, jdouble timeMs) {
    float bounds[4];
    if (!engineOf(engine)->layerBounds(layerId, timeMs, bounds)) return nullptr;
    jfloatArray out = env->NewFloatArray(4);
    if (!out) {
        env->ExceptionClear();
        return nullptr;
    }
    env->SetFloatArrayRegion(out, 0, 4, bounds);
    return out;
}

JNIEXPORT jfloatArray JNICALL JNI_FN(nativeModelJoints)(JNIEnv* env, jclass, jlong engine, jlong layerId, jdouble timeMs) {
    const std::vector<float> xy = engineOf(engine)->modelJoints(layerId, timeMs);
    if (xy.empty()) return nullptr;
    jfloatArray out = env->NewFloatArray((jsize)xy.size());
    if (!out) {
        env->ExceptionClear();
        return nullptr;
    }
    env->SetFloatArrayRegion(out, 0, (jsize)xy.size(), xy.data());
    return out;
}

JNIEXPORT jstring JNICALL JNI_FN(nativeLayerOutline)(JNIEnv* env, jclass, jlong engine, jlong layerId, jdouble timeMs) {
    std::string svg;
    if (!engineOf(engine)->layerOutline(layerId, timeMs, &svg)) return nullptr;
    return env->NewStringUTF(svg.c_str());
}

JNIEXPORT jfloatArray JNICALL JNI_FN(nativeTextGlyphs)(JNIEnv* env, jclass, jlong engine, jlong layerId, jdouble timeMs) {
    const std::vector<float> boxes = engineOf(engine)->textGlyphs(layerId, timeMs);
    if (boxes.empty()) return nullptr;
    jfloatArray out = env->NewFloatArray((jsize)boxes.size());
    if (!out) {
        env->ExceptionClear();
        return nullptr;
    }
    env->SetFloatArrayRegion(out, 0, (jsize)boxes.size(), boxes.data());
    return out;
}

JNIEXPORT jboolean JNICALL JNI_FN(nativeSetTextGlyphs)(JNIEnv* env, jclass, jlong engine, jlong layerId, jfloatArray values) {
    std::vector<float> data;
    if (values) {
        const jsize n = env->GetArrayLength(values);
        if (n > 0) {
            data.resize((size_t)n);
            env->GetFloatArrayRegion(values, 0, n, data.data());
        }
    }
    return engineOf(engine)->setTextGlyphs(layerId, data) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlong JNICALL JNI_FN(nativeHitTest)(JNIEnv*, jclass, jlong engine, jfloat x, jfloat y, jdouble timeMs) {
    return engineOf(engine)->hitTest(x, y, timeMs);
}

JNIEXPORT jbyteArray JNICALL JNI_FN(nativeStill)(JNIEnv* env, jclass, jlong engine, jdouble timeMs, jint width,
                                                 jint height) {
    std::vector<uint8_t> rgba;
    if (!engine || !engineOf(engine)->still(timeMs, width, height, &rgba)) return nullptr;
    jbyteArray out = env->NewByteArray((jsize)rgba.size());
    if (!out) {
        env->ExceptionClear();
        return nullptr;
    }
    env->SetByteArrayRegion(out, 0, (jsize)rgba.size(), reinterpret_cast<const jbyte*>(rgba.data()));
    return out;
}

JNIEXPORT jbyteArray JNICALL JNI_FN(nativePreviewStill)(JNIEnv* env, jclass, jlong engine, jdouble timeMs, jint width,
                                                 jint height, jboolean accurateBlur) {
    std::vector<uint8_t> rgba;
    if (!engineOf(engine)->previewStill(timeMs, width, height, accurateBlur == JNI_TRUE, &rgba)) return nullptr;
    jbyteArray out = env->NewByteArray((jsize)rgba.size());
    if (!out) {
        env->ExceptionClear();
        return nullptr;
    }
    env->SetByteArrayRegion(out, 0, (jsize)rgba.size(), reinterpret_cast<const jbyte*>(rgba.data()));
    return out;
}

JNIEXPORT jbyteArray JNICALL JNI_FN(nativeShapeIcon)(JNIEnv* env, jclass, jlong engine, jbyteArray xml, jint size,
                                                     jint color) {
    std::string text((size_t)env->GetArrayLength(xml), '\0');
    env->GetByteArrayRegion(xml, 0, (jsize)text.size(), reinterpret_cast<jbyte*>(text.data()));
    std::vector<uint8_t> rgba;
    if (!engineOf(engine)->shapeIcon(text, size, (uint32_t)color, &rgba)) return nullptr;
    jbyteArray out = env->NewByteArray((jsize)rgba.size());
    if (!out) {
        env->ExceptionClear();
        return nullptr;
    }
    env->SetByteArrayRegion(out, 0, (jsize)rgba.size(), reinterpret_cast<const jbyte*>(rgba.data()));
    return out;
}

JNIEXPORT jboolean JNICALL JNI_FN(nativeSetModel)(JNIEnv* env, jclass, jbyteArray uri, jfloatArray positions, jfloatArray normals,
                                                 jfloatArray uvs, jintArray colors, jintArray triangles, jintArray slots, jboolean twoSided,
                                                 jintArray parts, jintArray skinInts, jfloatArray skinFloats, jfloatArray surfaces) {
    std::string key((size_t)env->GetArrayLength(uri), '\0');
    env->GetByteArrayRegion(uri, 0, (jsize)key.size(), reinterpret_cast<jbyte*>(key.data()));
    if (!positions) {
        am::SetModel(key, nullptr);
        return true;
    }
    auto floats = [&](jfloatArray a) {
        std::vector<float> v(a ? (size_t)env->GetArrayLength(a) : 0);
        if (a) env->GetFloatArrayRegion(a, 0, (jsize)v.size(), v.data());
        return v;
    };
    auto ints = [&](jintArray a) {
        std::vector<int> v(a ? (size_t)env->GetArrayLength(a) : 0);
        if (a) env->GetIntArrayRegion(a, 0, (jsize)v.size(), v.data());
        return v;
    };
    auto model = std::make_shared<am::Model>();
    model->positions = floats(positions);
    model->normals = floats(normals);
    model->uvs = floats(uvs);
    const std::vector<int> argb = ints(colors);
    model->colors.assign(argb.begin(), argb.end());
    model->triangles = ints(triangles);
    model->slots = ints(slots);
    model->twoSided = twoSided;
    const size_t count = model->positions.size() / 3;
    const bool ok = model->positions.size() == count * 3 && model->normals.size() == count * 3 && model->uvs.size() == count * 2 &&
                    model->colors.size() == count && model->triangles.size() % 3 == 0 && model->slots.size() == model->triangles.size() / 3 &&
                    std::all_of(model->triangles.begin(), model->triangles.end(), [&](int i) { return i >= 0 && (size_t)i < count; }) &&
                    am::SetModelParts(model.get(), ints(parts), ints(skinInts), floats(skinFloats)) && am::SetModelSurfaces(model.get(), floats(surfaces));
    if (ok) am::SetModel(key, std::move(model));
    return ok;
}

}
