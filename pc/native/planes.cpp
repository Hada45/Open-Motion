#include "planes.h"
#include "shader_store.h"
#include "video.h"
#include "absent/media.h"
#include <algorithm>
#include <atomic>
#include <cstdlib>
#include <memory>
#include <mutex>
#include <utility>
#include <vector>
#include "include/core/SkCanvas.h"
#include "include/core/SkColorSpace.h"
#include "include/core/SkPaint.h"
#include "include/core/SkPixmap.h"
#include "include/core/SkSurface.h"
#include "include/effects/SkRuntimeEffect.h"
#include "include/gpu/ganesh/GrDirectContext.h"
#include "include/gpu/ganesh/SkImageGanesh.h"
#include "include/gpu/ganesh/SkSurfaceGanesh.h"

namespace {

constexpr int kSame = 2;
std::atomic<bool> Good[2];

const sk_sp<SkRuntimeEffect>& Effect() {
    static const sk_sp<SkRuntimeEffect> effect = SkRuntimeEffect::MakeForShader(SkString(R"(
        uniform shader luma;
        uniform shader first;
        uniform shader second;
        uniform float unit;
        uniform float2 lumaLevel;
        uniform float2 chromaLevel;
        uniform float2 chromaStep;
        uniform float3 weight;
        uniform int transfer;
        uniform int pairs;
        float3 fromHlg(float3 n) { return mix((exp((n - 0.55991073) / 0.17883277) + 0.28466892) / 12.0, n * n / 3.0, step(n, float3(0.5))); }
        float3 fromPq(float3 n) {
            float3 p = pow(n, float3(1.0 / 78.84375));
            return pow(max(p - 0.8359375, float3(0.0)) / (18.8515625 - 18.6875 * p), float3(1.0 / 0.1593017578125)) * (10000.0 / 203.0);
        }
        float2 chroma(float2 spot) { return floor((pairs != 0 ? float2(first.eval(spot).rg) : float2(first.eval(spot).a, second.eval(spot).a)) * unit + 0.5); }
        half4 main(float2 at) {
            float l = (floor(float(luma.eval(at).a) * unit + 0.5) - lumaLevel.x) * lumaLevel.y;
            float2 spot = floor(at);
            float2 near = floor(spot * chromaStep) + 0.5;
            float2 far = near + (1.0 - chromaStep) * 2.0 * (mod(spot, 2.0) * 2.0 - 1.0);
            float2 c = 0.75 * (0.75 * chroma(near) + 0.25 * chroma(float2(far.x, near.y))) + 0.25 * (0.75 * chroma(float2(near.x, far.y)) + 0.25 * chroma(far));
            c = (c - chromaLevel.x) * chromaLevel.y;
            float r = l + 2.0 * (1.0 - weight.r) * c.y;
            float b = l + 2.0 * (1.0 - weight.b) * c.x;
            float g = (l - weight.r * r - weight.b * b) / weight.g;
            float3 rgb = saturate(float3(r, g, b));
            if (transfer != 0) {
                float3 n = floor(floor(rgb * 65535.0 + 0.5) / 16.0) / 4095.0;
                float3 light = transfer == 18 ? fromHlg(n) : fromPq(n);
                if (transfer == 18) light *= 4.926 * pow(max(dot(light, float3(0.2627, 0.678, 0.0593)), 1e-6), 0.2);
                light = float3(dot(light, float3(1.6605, -0.5876, -0.0728)), dot(light, float3(-0.1246, 1.1329, -0.0083)), dot(light, float3(-0.0182, -0.1006, 1.1187)));
                float peak = max(max(light.r, light.g), max(light.b, 1e-6));
                float over = peak - 0.8;
                float knee = over <= 0.0 ? peak : 0.8 + 0.2 * over / (over + 0.2);
                light = floor(saturate(light * (knee / peak)) * 4095.0 + 0.5) / 4095.0;
                rgb = mix(1.055 * pow(light, float3(1.0 / 2.4)) - 0.055, 12.92 * light, step(light, float3(0.0031308)));
            }
            return half4(half3(rgb), 1.0);
        }
    )")).effect;
    return effect;
}

bool Suits(const absent::PlaneView& p) {
    if (p.alpha || !p.data[0] || !p.data[1] || (!p.interleaved && !p.data[2]) || p.width <= 0 || p.height <= 0) return false;
    if (p.bits != 8 && p.bits != 10) return false;
    if (p.color.known && p.color.matrix == 0) return false;
    return (p.chromaWidth == p.width || p.chromaWidth == (p.width + 1) / 2) && (p.chromaHeight == p.height || p.chromaHeight == (p.height + 1) / 2);
}

sk_sp<SkImage> Upload(GrDirectContext* context, const uint8_t* data, size_t stride, int width, int height, SkColorType type, const std::shared_ptr<void>& keep) {
    const SkPixmap pixels(SkImageInfo::Make(width, height, type, kPremul_SkAlphaType), data, stride);
    const auto image = SkImages::RasterFromPixmap(pixels, [](const void*, void* held) { delete static_cast<std::shared_ptr<void>*>(held); }, new std::shared_ptr<void>(keep));
    return image ? SkImages::TextureFromImage(context, image.get()) : nullptr;
}

sk_sp<SkSurface> Draw(GrDirectContext* context, const absent::PlaneView& p, const std::shared_ptr<void>& keep) {
    const auto& effect = Effect();
    if (!effect || !Suits(p) || std::max(p.width, p.height) > context->maxTextureSize()) return nullptr;
    const bool deep = p.bits > 8;
    const SkColorType single = deep ? kA16_unorm_SkColorType : kAlpha_8_SkColorType, pair = deep ? kR16G16_unorm_SkColorType : kR8G8_unorm_SkColorType;
    if (!context->colorTypeSupportedAsImage(single) || (p.interleaved && !context->colorTypeSupportedAsImage(pair))) return nullptr;
    const auto luma = Upload(context, p.data[0], p.stride[0], p.width, p.height, single, keep);
    const auto first = Upload(context, p.data[1], p.stride[1], p.chromaWidth, p.chromaHeight, p.interleaved ? pair : single, keep);
    const auto second = p.interleaved ? first : Upload(context, p.data[2], p.stride[2], p.chromaWidth, p.chromaHeight, single, keep);
    if (!luma || !first || !second) return nullptr;
    auto surface = SkSurfaces::RenderTarget(context, skgpu::Budgeted::kYes, SkImageInfo::Make(p.width, p.height, kRGBA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB()));
    if (!surface) return nullptr;
    const bool hdr = p.color.transfer == 16 || p.color.transfer == 18;
    int matrix = p.color.known ? p.color.matrix : 2;
    if (matrix != 1 && matrix != 5 && matrix != 6 && matrix != 9 && matrix != 10) matrix = hdr ? 9 : p.height >= 720 ? 1 : 6;
    const float kr = matrix == 1 ? 0.2126f : matrix >= 9 ? 0.2627f : 0.299f, kb = matrix == 1 ? 0.0722f : matrix >= 9 ? 0.0593f : 0.114f;
    const float unit = float(1 << (p.bits - 8)), top = float((1 << p.bits) - 1);
    const auto plane = [](const sk_sp<SkImage>& image) { return image->makeRawShader(SkTileMode::kClamp, SkTileMode::kClamp, SkSamplingOptions(SkFilterMode::kNearest)); };
    SkRuntimeShaderBuilder builder(effect);
    builder.child("luma") = plane(luma);
    builder.child("first") = plane(first);
    builder.child("second") = plane(second);
    builder.uniform("unit") = deep ? 65535.0f / float(1 << p.shift) : 255.0f;
    builder.uniform("lumaLevel") = SkV2{p.color.full ? 0.0f : 16 * unit, p.color.full ? 1 / top : 1 / (219 * unit)};
    builder.uniform("chromaLevel") = SkV2{128 * unit, p.color.full ? 1 / top : 1 / (224 * unit)};
    builder.uniform("chromaStep") = SkV2{p.chromaWidth == p.width ? 1.0f : 0.5f, p.chromaHeight == p.height ? 1.0f : 0.5f};
    builder.uniform("weight") = SkV3{kr, 1 - kr - kb, kb};
    builder.uniform("transfer") = hdr ? p.color.transfer : 0;
    builder.uniform("pairs") = p.interleaved ? 1 : 0;
    SkPaint paint;
    paint.setBlendMode(SkBlendMode::kSrc);
    paint.setShader(builder.makeShader());
    if (!paint.getShader()) return nullptr;
    surface->getCanvas()->drawPaint(paint);
    return surface;
}

bool Trusted(GrDirectContext* context, bool deep) {
    static std::mutex lock;
    static std::vector<std::pair<GrDirectContext::DirectContextID, bool>> known[2];
    std::lock_guard<std::mutex> hold(lock);
    const auto id = context->directContextID();
    auto entry = std::find_if(known[deep].begin(), known[deep].end(), [&](const auto& e) { return e.first == id; });
    if (entry == known[deep].end()) {
        const int most = std::getenv("AM_VIDEO_PLANES_OFF") ? -1 : PlanesDifference(context, deep);
        entry = known[deep].insert(entry, {id, most >= 0 && most <= kSame});
    }
    Good[deep] = entry->second;
    return entry->second;
}

}

int PlanesDifference(GrDirectContext* context, bool deep) {
    constexpr int kWidth = 62, kHeight = 50;
    int most = 0;
    for (const int transfer : {1, 16, 18}) for (const bool pairs : {false, true}) {
        absent::PlaneView p;
        p.width = kWidth;
        p.height = kHeight;
        p.chromaWidth = kWidth / 2;
        p.chromaHeight = transfer == 16 ? kHeight : kHeight / 2;
        p.bits = deep ? 10 : 8;
        p.shift = deep && pairs ? 6 : 0;
        p.interleaved = pairs;
        p.color.known = true;
        p.color.transfer = transfer;
        p.color.matrix = transfer == 1 ? 1 : 9;
        p.color.full = pairs;
        const size_t step = deep ? 2 : 1;
        const auto bytes = std::make_shared<std::vector<uint8_t>>((size_t)kWidth * kHeight * 3 * step);
        const auto put = [&](size_t at, int value) {
            if (deep) reinterpret_cast<uint16_t*>(bytes->data())[at] = uint16_t((value * 4 + int(at % 4)) << p.shift);
            else (*bytes)[at] = uint8_t(value);
        };
        const size_t luma = (size_t)kWidth * kHeight, chroma = (size_t)p.chromaWidth * p.chromaHeight;
        for (int y = 0; y < kHeight; ++y) for (int x = 0; x < kWidth; ++x) put((size_t)y * kWidth + x, 16 + (x * 219 / kWidth + y * 7) % 220);
        for (int y = 0; y < p.chromaHeight; ++y) for (int x = 0; x < p.chromaWidth; ++x) {
            const size_t at = (size_t)y * p.chromaWidth + x;
            const int u = 88 + (x * 3 + y) % 80, v = 88 + (y * 3 + x) % 80;
            put(luma + (pairs ? 2 * at : at), u);
            put(luma + (pairs ? 2 * at + 1 : chroma + at), v);
        }
        p.data[0] = bytes->data();
        p.data[1] = bytes->data() + luma * step;
        p.data[2] = pairs ? nullptr : bytes->data() + (luma + chroma) * step;
        p.stride[0] = kWidth * step;
        p.stride[1] = p.chromaWidth * step * (pairs ? 2 : 1);
        p.stride[2] = pairs ? 0 : p.stride[1];
        std::vector<uint8_t> wanted((size_t)kWidth * kHeight * 4), got(wanted.size());
        const auto surface = Draw(context, p, bytes);
        const auto info = SkImageInfo::Make(kWidth, kHeight, kBGRA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
        if (!surface || !absent::planesToBGRA(p, wanted.data(), kWidth * 4) || !surface->readPixels(info, got.data(), kWidth * 4, 0, 0)) return -1;
        for (size_t i = 0; i < got.size(); ++i) most = std::max(most, std::abs(int(got[i]) - int(wanted[i])));
    }
    return most;
}

bool PlanesFit(const absent::Frame& frame) { return Good[frame.bits > 8] && absent::viewPlanes(frame, Suits); }

sk_sp<SkImage> PlanesImage(GrDirectContext* context, const absent::Frame& frame) {
    if (!context || !frame) return nullptr;
    sk_sp<SkSurface> surface;
    absent::viewPlanes(frame, [&](const absent::PlaneView& p) {
        if (Suits(p) && Trusted(context, p.bits > 8)) surface = Draw(context, p, frame.native);
        return surface != nullptr;
    });
    return surface ? surface->makeImageSnapshot() : nullptr;
}

extern "C" JNIEXPORT jint JNICALL Java_app_absentmotion_pc_engine_DesktopNative_planesDifference(JNIEnv*, jobject, jlong h, jboolean deep) {
    GrDirectContext* context = DesktopContext(h);
    return context ? PlanesDifference(context, deep == JNI_TRUE) : 0;
}
extern "C" JNIEXPORT void JNICALL Java_app_absentmotion_pc_engine_DesktopNative_shaderFolder(JNIEnv* e, jobject, jstring folder, jstring version) {
    ShaderStore::folder(DesktopString(e, folder), DesktopString(e, version));
}
