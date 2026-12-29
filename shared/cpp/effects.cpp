#include "effects.h"
#include "depth.h"

#include "particles.h"
#include "bones.h"
#include "light.h"
#include "pieces3d.h"
#include "scenes3d.h"
#include "text.h"
#include "textanim.h"
#include "warp.h"
#include "xml.h"
#include "include/core/SkBBHFactory.h"
#include "include/core/SkCanvas.h"
#include "include/core/SkColorFilter.h"
#include "include/core/SkColorSpace.h"
#include "include/core/SkData.h"
#include "include/core/SkFont.h"
#include "include/core/SkFontMetrics.h"
#include "include/core/SkImage.h"
#include "include/core/SkM44.h"
#include "include/core/SkPaint.h"
#include "include/core/SkPicture.h"
#include "include/core/SkPictureRecorder.h"
#include "include/core/SkSurface.h"
#include "include/gpu/ganesh/GrDirectContext.h"
#include "include/gpu/ganesh/SkSurfaceGanesh.h"
#if defined(SK_GRAPHITE)
#include "include/gpu/graphite/Surface.h"
#endif
#include "include/core/SkTypeface.h"
#include "include/effects/SkImageFilters.h"
#include "src/core/SkBase64.h"
#include "src/core/SkCanvasPriv.h"
#include "src/core/SkDevice.h"
#include "src/core/SkRuntimeEffectPriv.h"
#include "src/core/SkSpecialImage.h"
#include "src/sksl/analysis/SkSLProgramVisitor.h"
#include "src/sksl/ir/SkSLFunctionCall.h"
#include "src/sksl/ir/SkSLFunctionDeclaration.h"
#include "src/sksl/ir/SkSLFunctionDefinition.h"
#include "src/sksl/ir/SkSLProgram.h"

#include <regex>
#include <algorithm>
#include <array>
#include <cctype>
#include <climits>
#include <cmath>
#include <cstring>
#include <cstdlib>
#ifndef _WIN32
#include <unistd.h>
#endif
#include <future>
#include <memory>
#include <mutex>
#include <optional>
#include <string_view>
#include <utility>
#include <vector>

namespace am {
namespace {

const char* const kLift = "absent.backdrop";

const char* const kPuppet = "absent.puppet";

bool BuiltIn(const std::string& id) {
    return id == "absent.blur" || id == "absent.boxblur" || id == "absent.gaussianblur" || id == "absent.glow" || id == "absent.smear" || id == "absent.outline" || id == "absent.volumetricclouds" || id == "absent.pixelsort" || id == light::kId || id == kLift || id == kPuppet;
}

bool TilesLayer(const std::string& id) {
    return id == "absent.tiles" || id == "absent.tile" || id == "absent.tileshift" || id == "absent.tilerotate" || id == "absent.hexagontiling" ||
           id == "absent.hexagontileshift" || id == "absent.hexagontilerotate";
}

bool WrapsLayer(const std::string& id) { return TilesLayer(id) || id == "absent.mirror" || id == "absent.kaleidoscope" || id == "absent.offset"; }

bool CroppedBefore(const Layer& layer, float t, size_t before) {
    for (size_t k = 0; k < std::min(before, layer.effects.size()); k++) {
        const LayerEffect& e = layer.effects[k];
        if (!e.hidden && e.id == "absent.crop" && (e.value("left", t, 0) > 0 || e.value("top", t, 0) > 0 || e.value("right", t, 0) > 0 || e.value("bottom", t, 0) > 0)) return true;
    }
    return false;
}

constexpr float kGlowScanSmoothing = 0.0802f;
constexpr float kGlowScanSharp = 0.92f;
constexpr float kDarkGlowSpread = 0.14f;

bool KeepsEdges(const std::string& id) {
    return id == "absent.pixelate" || id == "absent.mosaic" || id == "absent.pixeltiles" || id == "absent.ascii" || id == "absent.halftone" ||
           id == "absent.tileshift" || id == "absent.tilerotate" || id == "absent.hexagontileshift" || id == "absent.hexagontilerotate";
}

bool OpaqueFullCover(const Layer& layer, float t, const SkMatrix& placed, const SkRect& at, const SkRect& bounds) {
    if (layer.kind != "shape" || layer.shape != ".rect" || layer.text || layer.projected || layer.outlineEdited || layer.keyedPoints) return false;
    if (layer.brushMask.on && !layer.brushMask.strokes.empty()) return false;
    if (!layer.strokes.empty() || !layer.paint.empty()) return false;
    if (!placed.isScaleTranslate()) return false;
    if (at.left() > bounds.left() - 1 || at.top() > bounds.top() - 1 || at.right() < bounds.right() + 1 || at.bottom() < bounds.bottom() + 1) return false;
    if (layer.fillType != "color" || layer.fillColor.get(0, t, 1) < 0.999f) return false;
    if (std::any_of(layer.borders.begin(), layer.borders.end(), [](const Edge& e) { return e.enabled; })) return false;
    for (const LayerEffect& e : layer.effects) {
        if (e.hidden) continue;
        if (RepeatEffect(e.id) || CopiesEffect(e.id) || e.id == "absent.crop" || ParticleEffect(e.id) || ParticularEffect(e.id) || DrawingEffect(e.id)) return false;
    }
    return true;
}

bool PreservesAlphaId(const std::string& id) {
    static const std::array<std::string_view, 20> kSafe = {
        "absent.exposure", "absent.colorize", "absent.highlightshadow", "absent.brightnesscontrast",
        "absent.huesaturation", "absent.saturationvibrance", "absent.temperature", "absent.coloradjust",
        "absent.colorbalance", "absent.colorwheels", "absent.channelmixer", "absent.splittone",
        "absent.duotone", "absent.fourcolor", "absent.levels", "absent.sharpen",
        "absent.unsharpmask", "absent.threshold", "absent.darkglow", "absent.glowscan"
    };
    return std::find(kSafe.begin(), kSafe.end(), id) != kSafe.end();
}

const float kWrapPixels = 4096;
thread_local float tZoom = 1;

float Limit(const SkMatrix& matrix, float pixels) {
    const float scale = matrix.hasPerspective() ? 1.0f : matrix.getMaxScale();
    return pixels / (std::isfinite(scale) && scale > 0 ? scale : 1.0f);
}

SkRect Budgeted(const SkRect& wanted, const SkRect& local, const SkMatrix& matrix, float pixels) {
    const float limit = Limit(matrix, pixels);
    if (wanted.width() <= limit && wanted.height() <= limit) return wanted;
    SkRect window = local.makeOutset(std::max(limit - local.width(), 0.0f) / 2, std::max(limit - local.height(), 0.0f) / 2);
    return window.intersect(wanted) ? window : SkRect::MakeEmpty();
}

static uint64_t DeviceMemory() {
#ifdef _WIN32
    return 0;
#else
    static const uint64_t bytes = [] {
        const long pages = sysconf(_SC_PHYS_PAGES), page = sysconf(_SC_PAGE_SIZE);
        return pages > 0 && page > 0 ? (uint64_t)pages * (uint64_t)page : uint64_t(0);
    }();
    return bytes;
#endif
}

}

bool SmallDevice() { return DeviceMemory() > 0 && DeviceMemory() < kSmallMemoryBytes; }
bool SmallMemory() { return SmallDevice() || MemoryTight(); }
static thread_local int64_t tWideLayer = -1;
int64_t SetWideLayer(int64_t id) { return std::exchange(tWideLayer, id); }
static thread_local GlowPart tGlowPart;
GlowPart SetGlowPart(GlowPart part) { return std::exchange(tGlowPart, part); }
const GlowPart& DrawnGlow() { return tGlowPart; }

namespace {

static int BlurSamples(const Layer& layer, double timeMs) {
    ShutterBlur blur;
    int samples = !layer.hidden && ShutterBlurOf(layer, timeMs, &blur) && !blur.fast ? blur.samples : 1;
    for (const Layer& child : layer.inner()) samples = std::max(samples, BlurSamples(child, timeMs));
    return samples;
}

sk_sp<SkImageFilter> BlankFilter() {
    static const sk_sp<SkShader> clear = SkShaders::Color(SK_ColorTRANSPARENT);
    return SkImageFilters::Shader(clear);
}

sk_sp<SkBlender> CopyBlender(bool punched) {
    const auto make = [](const char* sksl) {
        auto result = SkRuntimeEffect::MakeForBlender(SkString(sksl));
        return result.effect ? result.effect->makeBlender(nullptr) : nullptr;
    };
    thread_local sk_sp<SkBlender> refill = make("half4 main(half4 src, half4 dst) { return src + dst * (dst.a > 0 ? min(1.0, (1.0 - src.a) / dst.a) : 0.0); }");
    thread_local sk_sp<SkBlender> cover = make("half4 main(half4 src, half4 dst) { return src + dst * (dst.a > 0 ? clamp(1.0 - src.a / dst.a, 0.0, 1.0) : 1.0); }");
    return punched ? refill : cover;
}

const char* const kPuppetShader = R"(
uniform shader image;
uniform float3x3 toLocal;
uniform float3x3 fromLocal;
uniform float4 pins[32];
uniform float4 similar;
uniform float count;
uniform float power;
half4 main(float2 xy) {
    float3 h = toLocal * float3(xy, 1.0);
    if (abs(h.z) < 0.000001) return half4(0);
    float2 v = h.xy / h.z;
    float2 s = float2(similar.x * v.x - similar.y * v.y, similar.y * v.x + similar.x * v.y) + similar.zw;
    for (int i = 0; i < 32; i++) {
        if (float(i) >= count) break;
        float2 d = pins[i].xy - v;
        float r = dot(d, d);
        s += pins[i].zw * (power == 0.75 ? sqrt(r * sqrt(r)) : pow(r, power));
    }
    float3 o = fromLocal * float3(s, 1.0);
    if (abs(o.z) < 0.000001) return half4(0);
    return image.eval(o.xy / o.z);
}
)";

float Value(const LayerEffect& e, const std::map<std::string, Anim>* defaults, const std::string& name, int i, float t, float fallback);

bool OwnSides(const LayerEffect& e, const std::map<std::string, Anim>* defaults, float t) {
    const auto value = [&](const char* name) { return Value(e, defaults, name, 0, t, 0); };
    if (e.id == "absent.turbulentdisplace") return value("style") <= 0.5f || value("legacy") > 0.5f;
    for (const char* name : {"outset", "frontOutset", "topOutset", "leftOutset", "rightOutset", "backOutset", "bottomOutset"})
        if (value(name) != 0) return true;
    for (const char* name : {"frontSide", "leftSide", "rightSide", "backSide"})
        if (value(name) >= 0.5f) return true;
    const float ends = value("sideStyle") > 0.5f ? 0.0f : 1.0f;
    return std::fabs(value("topSide") - ends) >= 0.5f || std::fabs(value("bottomSide") - ends) >= 0.5f;
}

float RimWidth(const LayerEffect& e, const std::map<std::string, Anim>* defaults, float t, const SkRect& box, const SkMatrix& placed) {
    const auto value = [&](const char* name, float fallback) { return Value(e, defaults, name, 0, t, fallback); };
    const float side = std::min(box.width(), box.height()), depth = std::max(value("depth", 0.25f), 0.0f);
    return std::clamp(value("rounded", 0), 0.0f, 1.0f) * std::min(value("style", 0) > 0.5f ? depth / 0.3f * box.width() : depth * side / 2, side / 4) * placed.mapRadius(1);
}

float RimReach(float rim, const SkRect& box, const SkMatrix& placed) {
    return std::max(rim, 0.04f * std::min(box.width(), box.height()) * placed.mapRadius(1));
}

float BulgeShare(float amount, bool smooth) {
    constexpr int kParts = 32;
    const float a = smooth ? std::clamp(amount, -4.0f, 1.0f) : std::clamp(amount, -1.0f, 1.0f);
    if (smooth && 1 + 0.75f * a < 0) return INFINITY;
    float most = 0;
    for (int i = 0; i < kParts; i++) {
        const float u = (float)i / kParts, next = (float)(i + 1) / kParts, q = u * u;
        const float k = std::max(1 - a * (1 - u) * (1 - u), 0.0f);
        most = std::max(most, a < 0 ? smooth ? (1 - u) * (std::pow(next, 1 + 0.75f * a) - u) : std::pow(next, 1 + 0.77f * a * (1 - u)) - u
                                    : next * (smooth ? 0.75f * a * (1 - q * q * (3 - 2 * q)) : 1 - k * k * k * k));
    }
    return most;
}

float TwirlShare(float turn, bool squared) {
    constexpr int kParts = 32;
    float most = 0;
    for (int i = 0; i < kParts; i++) {
        const float t = 1 - (float)i / kParts;
        most = std::max(most, 2.0f * (i + 1) / kParts * std::sin(std::min(0.5f * turn * (squared ? t * t : t), 1.5707964f)));
    }
    return most;
}

bool EffectReach(const LayerEffect& e, const std::map<std::string, Anim>* defaults, float t, const SkRect& area, const Scene& scene, float* reachOut, bool* onScreen, bool* fills) {
    const auto value = [&](const char* name, float fallback) { return Value(e, defaults, name, 0, t, fallback); };
    const float screenW = (float)scene.width, screenH = (float)scene.height, screenSide = std::min(screenW, screenH), side = std::min(area.width(), area.height());
    if (e.id == "absent.exposure" || e.id == "absent.colorize" || e.id == "absent.highlightshadow" || e.id == "absent.brightnesscontrast" ||
        e.id == "absent.huesaturation" || e.id == "absent.saturationvibrance" || e.id == "absent.temperature" || e.id == "absent.coloradjust" ||
        e.id == "absent.colorbalance" || e.id == "absent.colorwheels" || e.id == "absent.channelmixer" || e.id == "absent.splittone" ||
        e.id == "absent.duotone" || e.id == "absent.fourcolor" || e.id == "absent.threshold" || e.id == "absent.flicker" || e.id == "absent.wipe") {
        *reachOut = 0;
        return true;
    }
    if (e.id == "absent.longshadow") {
        *reachOut = std::max(Value(e, defaults, "reach", 0, t, 300), 0.0f) + 2.0f;
        return true;
    }
    if (e.id == "absent.softglow") {
        const float sigma = (Value(e, defaults, "diffusion", 0, t, 0.1f) * 180.0f + 3.0f) / 3.0f;
        *reachOut = 4.5f * std::max(sigma, 0.0f) + 4.0f;
        return true;
    }
    if (e.id == "absent.feather") {
        *fills = true;
        *reachOut = 1.5f * std::max(Value(e, defaults, "strength", 0, t, 0.15f), 0.0f) * 283.333f + 4.0f;
        return true;
    }
    if (e.id == "absent.edgeglow") {
        *fills = Value(e, defaults, "invert", 0, t, 0) > 0.5f;
        const bool edgeLook = Value(e, defaults, "style", 0, t, 0) > 0.5f;
        const float sigma = edgeLook ? 40.0f * std::pow(std::max(Value(e, defaults, "strength", 0, t, 0.1f), 0.0f), 0.8f) * std::max({(float)scene.width, (float)scene.height, 1.0f}) / 1080.0f
                                     : std::max(Value(e, defaults, "blur", 0, t, 0), 0.0f) / 3.0f;
        const float extra = edgeLook ? std::max(Value(e, defaults, "smoothing", 0, t, 5), 0.0f) * 1.5f
                                     : std::max(Value(e, defaults, "spread", 0, t, 0), 0.0f);
        *onScreen = edgeLook;
        *reachOut = extra + 3.5f * std::max(sigma, 0.0f) + 12.0f;
        return true;
    }
    if (e.id == "absent.fractalwarp") {
        const bool scr = Value(e, defaults, "screenSpace", 0, t, 0) > 0.5f && Value(e, defaults, "screenSize", 0, t, 0) > 0.5f;
        const float unit = 0.4f * (scr ? (float)scene.height : area.height()) * std::max(Value(e, defaults, "scale", 0, t, 1), 0.01f);
        const float strength = std::fabs(Value(e, defaults, "strength", 0, t, 0.15f));
        const float intensity = std::max(Value(e, defaults, "intensity", 0, t, 1), 0.0f);
        *reachOut = strength * (0.75f + 0.25f * intensity) * unit + 2.0f;
        return true;
    }
    if (e.id == "absent.sharpen") {
        *reachOut = std::max(Value(e, defaults, "radius", 0, t, 1), 0.0f) + 2.0f;
        return true;
    }
    if (e.id == "absent.directionalblur") {
        const float length = std::max(Value(e, defaults, "blurLength", 0, t, 20), 0.0f);
        *reachOut = length * (Value(e, defaults, "spread", 0, t, 0) > 0.5f ? 0.5f : 1.0f) + 2.0f;
        return true;
    }
    if (e.id == "absent.pixelate") {
        if (Value(e, defaults, "screenSpace", 0, t, 0) > 0.5f) return false;
        const float stretch = std::max(std::fabs(Value(e, defaults, "stretch", 0, t, 1)), std::fabs(Value(e, defaults, "stretch", 1, t, 1)));
        *onScreen = Value(e, defaults, "edgeStyle", 0, t, 0) > 0.5f;
        *reachOut = std::max(Value(e, defaults, "blockSize", 0, t, 20), 1.0f) * stretch + 2.0f;
        return true;
    }
    if (e.id == "absent.unsharpmask") {
        const float sigma = std::max(Value(e, defaults, "blurRadius", 0, t, 0), 0.0f) * 62.5f * std::min(scene.width, scene.height) / 1080.0f;
        *reachOut = 3.5f * sigma + 4.0f;
        return true;
    }
    if (e.id == "absent.gaussianblur") {
        const float sigma = std::max(Value(e, defaults, "strength", 0, t, 0.15f) * Value(e, defaults, "scale", 0, t, 196.0f), 0.0f) / 3.0f;
        *reachOut = 3.5f * sigma + 4.0f;
        return true;
    }
    if (e.id == "absent.blur" || e.id == "absent.boxblur") {
        const float strength = std::max(e.id == "absent.blur" ? value("strength", 10) : value("strength", 0.15f) * value("scale", 329), 0.0f);
        const float shape = value("shape", 0), rounds = std::clamp(value("iterations", 3), 1.0f, 20.0f);
        const bool box = shape > 0.5f && shape < 1.5f, standard = value("style", 0) > 0.5f;
        *onScreen = box && standard;
        const float sigma = strength / 3 * (shape > 1.5f ? std::sqrt((170 + 445 / rounds) / 259) : 1);
        *reachOut = box ? (standard ? 0.4f * strength : sigma) + 3
                  : shape < 0.5f && standard ? strength + std::round(rounds) + 2
                                             : 3.5f * sigma + 4;
        return true;
    }
    if (e.id == "absent.wavewarp") {
        const bool standard = value("style", 0) > 0.5f, axes = value("axes", 0) > 0.5f;
        if (value("damping", 0) != 0) return false;
        *onScreen = standard || axes;
        const float a = value("angle", 0) * 0.01745329252f, b = a + value("warp", 90) * 0.01745329252f;
        const float unit = 0.01f * (standard ? 1080 : screenSide), along = std::fabs(value("magnitude", 4)), across = std::fabs(value("crossMagnitude", 0)) * unit;
        *reachOut = std::max(along * (axes ? 0.01f * screenW : unit) * std::fabs(std::cos(b)) + across * std::fabs(std::cos(a)),
                             along * (axes ? 0.01f * screenH : unit) * std::fabs(std::sin(b)) + across * std::fabs(std::sin(a))) + 2;
        return true;
    }
    if (e.id == "absent.circularripple") {
        *onScreen = value("style", 1) > 0.5f;
        *reachOut = 0.5f * std::fabs(value("strength", 0.03f)) * (value("reach", 0) > 0.5f ? screenSide : side) + 2;
        return true;
    }
    if (e.id == "absent.bulge") {
        *reachOut = BulgeShare(value("amount", -0.9f), value("curve", 0) > 0.5f) * std::max(value("radius", 0.3f) * (value("reach", 0) > 0.5f ? screenSide : side), 0.0f) + 2;
        return true;
    }
    if (e.id == "absent.rgbsplit") {
        *onScreen = value("style", 1) > 0.5f;
        const float a = value("angle", 0) * 0.01745329252f;
        *reachOut = std::fabs(value("strength", 0.15f)) / 8 * std::max(std::fabs(std::cos(a)) * area.width(), std::fabs(std::sin(a)) * area.height()) + 2;
        return true;
    }
    if (e.id == "absent.volumetricclouds" || e.id == "absent.pixelsort") {
        *reachOut = 0;
        return true;
    }
    if (e.id == "absent.vaporize") {
        const float drift = std::max(Value(e, defaults, "driftDistance", 0, t, 40), 0.0f);
        const float px = std::max(Value(e, defaults, "pixelSize", 0, t, 2), 1.0f);
        const float sp = std::max(Value(e, defaults, "speckSize", 0, t, 2), 1.0f);
        *reachOut = drift * 2.05f + px * sp * 3.0f + 8.0f;
        return true;
    }
    return false;
}

template <class Find> bool WholeGlow(const Layer& layer, size_t from, size_t end, float t, const Find& find) {
    static constexpr std::string_view kMeasured[] = {
        "absent.exposure", "absent.colorize", "absent.highlightshadow", "absent.brightnesscontrast", "absent.huesaturation", "absent.saturationvibrance", "absent.temperature",
        "absent.coloradjust", "absent.colorbalance", "absent.colorwheels", "absent.channelmixer", "absent.splittone", "absent.duotone", "absent.fourcolor", "absent.threshold",
        "absent.flicker", "absent.wipe", "absent.longshadow", "absent.softglow", "absent.edgeglow", "absent.fractalwarp", "absent.sharpen", "absent.directionalblur",
        "absent.pixelate", "absent.unsharpmask", "absent.gaussianblur", "absent.volumetricclouds", "absent.pixelsort", "absent.vaporize"};
    bool glows = false, whole = false;
    for (size_t k = from; k < end; k++) {
        const LayerEffect& e = layer.effects[k];
        const auto* d = find(e.id);
        if (e.hidden || e.id == kLift || (layer.video && e.id == "absent.datamosh") || (!BuiltIn(e.id) && !(d && d->shader))) continue;
        const auto on = [&](const char* name) { return Value(e, d ? &d->defaults : nullptr, name, 0, t, 0) > 0.5f; };
        const bool glow = e.id == "absent.edgeglow";
        glows = glows || (glow && !on("style") && Value(e, d ? &d->defaults : nullptr, "blur", 0, t, 0) > 12);
        whole = whole || std::find(std::begin(kMeasured), std::end(kMeasured), e.id) == std::end(kMeasured) || (glow && on("invert")) || (e.id == "absent.pixelate" && on("screenSpace"));
    }
    return glows && whole;
}

const float kZoomSide = 8192, kZoomPixels = 4096 * 4096;

const std::unordered_map<std::string_view, std::vector<std::string_view>>& ZoomSafe() {
    static const std::unordered_map<std::string_view, std::vector<std::string_view>> kSafe = {
        {"absent.advancedchromakey", {}}, {"absent.audioreact", {}}, {"absent.audiospectrum", {}}, {"absent.autoshake", {}}, {"absent.backdrop", {}}, {"absent.beatblur", {}}, {"absent.beatflash", {}},
        {"absent.beatpulse", {}}, {"absent.beatrgbsplit", {}}, {"absent.beatrotate", {}}, {"absent.beatshake", {}}, {"absent.beatzoom", {}},
        {"absent.bend", {}}, {"absent.blink", {}}, {"absent.blur", {"strength"}}, {"absent.boxblur", {"scale"}}, {"absent.brightnesscontrast", {}},
        {"absent.bulge", {}}, {"absent.bumpmap2", {}}, {"absent.channelmixer", {}}, {"absent.channelremap", {}}, {"absent.channelremaphsv", {}},
        {"absent.chromakey", {}}, {"absent.chromaticzoomblur", {}}, {"absent.circularripple", {}}, {"absent.clouds", {"offset", "parallax"}}, {"absent.collider2d", {}},
        {"absent.coloradjust", {}}, {"absent.colorbalance", {}}, {"absent.colorize", {}}, {"absent.colorwheels", {}},
        {"absent.contourgradient", {"blur", "offset"}}, {"absent.countupdown", {}}, {"absent.crop", {}}, {"absent.cube", {"position"}}, {"absent.curl", {}},
        {"absent.cylinder", {"position"}}, {"absent.difference", {}}, {"absent.directionalblur", {"blurLength"}}, {"absent.displacementmap", {"offset"}},
        {"absent.dots", {"offset"}}, {"absent.drawingprogress", {}}, {"absent.dropshadow", {"blur", "x", "y"}}, {"absent.duotone", {}},
        {"absent.ellipsoid", {"position"}}, {"absent.exposure", {}}, {"absent.facetrack", {}}, {"absent.fade", {}}, {"absent.feather", {"strength"}},
        {"absent.flicker", {}}, {"absent.flip", {}}, {"absent.fontweight", {}}, {"absent.fourcolor", {"point1", "point2", "point3", "point4"}},
        {"absent.fractalridges", {"offset", "parallax"}}, {"absent.fractalwarp", {"offset", "parallax"}}, {"absent.gaussianblur", {"scale"}}, {"absent.glow", {"radius"}},
        {"absent.gradientmap", {}}, {"absent.gradientoverlay", {"offset"}}, {"absent.grid", {"offset"}}, {"absent.gridrepeat", {}}, {"absent.hexagontilerotate", {"offset"}},
        {"absent.hexagontileshift", {"offset"}}, {"absent.hexagontiling", {"offset"}}, {"absent.highlightshadow", {}}, {"absent.hollowbox", {"position"}}, {"absent.hsl", {}},
        {"absent.huesaturation", {}}, {"absent.hueshift", {}}, {"absent.innerblur", {"blur"}}, {"absent.innerbulge", {}},
        {"absent.innerglow", {"blur"}}, {"absent.invert", {}}, {"absent.iridescence", {}}, {"absent.kaleidoscope", {}}, {"absent.lensblur", {}},
        {"absent.lensflare", {}}, {"absent.levels", {}}, {"absent.lightglow", {"blur"}}, {"absent.lightshadow", {}}, {"absent.linearrepeat", {}},
        {"absent.linearstreaks", {"reach"}}, {"absent.longshadow", {"reach"}}, {"absent.lumakey", {}}, {"absent.lumastamp", {}},
        {"absent.magnifybackground", {}}, {"absent.maskblur", {"strength"}}, {"absent.mattechoker", {"blur"}}, {"absent.mirror", {}},
        {"absent.mosaic", {"offset", "cellSize"}}, {"absent.movealongpath", {}}, {"absent.objecttrack", {}}, {"absent.offset", {"offset"}}, {"absent.oscillate", {}},
        {"absent.outline", {"radius", "rawRadius"}}, {"absent.pagecurl", {}}, {"absent.parenthelper", {}}, {"absent.particles", {}}, {"absent.particular", {}},
        {"absent.pixelate", {"blockSize", "offset"}}, {"absent.polar", {}}, {"absent.popcorn", {}}, {"absent.posterize", {}}, {"absent.pulseopacity", {}},
        {"absent.pulsesize", {}}, {"absent.radialblur", {}}, {"absent.radialrays", {}}, {"absent.radialrepeat", {}}, {"absent.radialshadow", {}},
        {"absent.radialwipe", {}}, {"absent.randomdisplace", {}}, {"absent.randomjitter", {}}, {"absent.rasterextrude", {"position"}},
        {"absent.rastertransform", {"offset"}}, {"absent.rays", {}}, {"absent.repeat", {}}, {"absent.repeatalongpath", {}}, {"absent.replacecolor", {}},
        {"absent.rgbsplit", {}}, {"absent.ribbon", {}}, {"absent.ring", {}}, {"absent.ripple", {"amplitude", "wavelength"}},
        {"absent.saturationvibrance", {}}, {"absent.scaleassist", {}}, {"absent.scatterfield", {}}, {"absent.scatterrepeat", {}},
        {"absent.sepia", {}}, {"absent.sharpen", {"radius"}}, {"absent.smear", {"length"}}, {"absent.smoothbevel", {"blur"}},
        {"absent.softglow", {"diffusion"}}, {"absent.solid", {}}, {"absent.solidmatte", {}}, {"absent.spectralmap", {}}, {"absent.spherize", {"position"}},
        {"absent.spillclean", {"blur"}}, {"absent.spin", {}}, {"absent.splittone", {}}, {"absent.spotcolor", {}}, {"absent.spritecontroller", {}},
        {"absent.squeeze", {}}, {"absent.stabilizer", {}}, {"absent.star", {}}, {"absent.streakstrips", {}},
        {"absent.stretch", {"span", "shift", "spread"}}, {"absent.stretchaxis", {}}, {"absent.stripes", {}}, {"absent.strokecolor", {}},
        {"absent.stroketaper", {}}, {"absent.swing", {}}, {"absent.temperature", {}}, {"absent.textblips", {}}, {"absent.textpath", {}},
        {"absent.textprogress", {}}, {"absent.textrandomizer", {}}, {"absent.textshake", {}}, {"absent.textspacing", {}},
        {"absent.texttransform", {}}, {"absent.threshold", {}}, {"absent.tile", {}}, {"absent.tilerotate", {"offset"}}, {"absent.tiles", {"tileOrigin"}},
        {"absent.timecode", {}}, {"absent.timequant", {}}, {"absent.tint", {}}, {"absent.tunnel", {"position"}}, {"absent.turbulence", {"offset", "parallax"}},
        {"absent.turbulentdisplace", {"offset", "parallax"}}, {"absent.twirl", {}}, {"absent.unsharpmask", {}}, {"absent.vignette", {}}, {"absent.voronoicells", {}},
        {"absent.box", {"position"}}, {"absent.cross", {"position"}}, {"absent.deepglow", {"blur"}}, {"absent.denoise", {"radius"}}, {"absent.differencematte", {}}, {"absent.directionalecho", {}}, {"absent.electricedges", {"blur", "maskScale"}},
        {"absent.fillbehind", {"blur", "fgOffset", "bgOffset"}}, {"absent.fisheye", {}}, {"absent.flagwave", {}}, {"absent.glass", {"blur", "refraction"}}, {"absent.heart", {"position"}}, {"absent.hexprism", {"position"}}, {"absent.lightning", {"width"}},
        {"absent.liquidglass", {"blur", "refraction", "frost"}}, {"absent.metaballs", {}}, {"absent.octahedron", {"position"}}, {"absent.polardisplacement", {"reach", "center"}}, {"absent.pyramid", {"position"}}, {"absent.quickshake", {}}, {"absent.reorient360", {}},
        {"absent.smoothedges", {"blur"}}, {"absent.spinblur", {}}, {"absent.starpolyhedron", {"position"}}, {"absent.starprism", {"position"}}, {"absent.torus", {"position"}}, {"absent.viewer360", {}}, {"absent.zoomstreaks", {}},
        {"absent.vortexblur", {}}, {"absent.warmglow", {"blur"}}, {"absent.warpblur", {"offset", "parallax"}}, {"absent.wavewarp", {}}, {"absent.wipe", {"feather"}},
    };
    return kSafe;
}

float ZoomParam(const std::string& id, const std::string& name) {
    if (tZoom == 1) return 1;
    const auto& safe = ZoomSafe();
    const auto it = safe.find(id);
    return it != safe.end() && std::find(it->second.begin(), it->second.end(), name) != it->second.end() ? tZoom : 1;
}

bool Zooms(const LayerEffect& e, float t, const std::map<std::string, Anim>* defaults) {
    struct Blocked { std::string_view id; const char* name; float above = 0.5f, missing = 0; };
    static const std::array<Blocked, 11> kBlocked = {{
        {"absent.wavewarp", "style"}, {"absent.outline", "style"}, {"absent.boxblur", "style"}, {"absent.hexagontiling", "mirror"},
        {"absent.softglow", "falloff"}, {"absent.contourgradient", "spread"}, {"absent.fourcolor", "style"},
        {"absent.lightglow", "style", 0.5f, 1}, {"absent.stretch", "relative"}, {"absent.fillbehind", "edgeStyle"}, {"absent.fillbehind", "scanStrength", 0.0f},
    }};
    return ZoomSafe().count(e.id) && std::none_of(kBlocked.begin(), kBlocked.end(), [&](const Blocked& b) { return e.id == b.id && Value(e, defaults, b.name, 0, t, b.missing) > b.above; });
}

bool ZoomsSharp(const Layer& layer, float t, bool small, const std::function<const std::map<std::string, Anim>*(const std::string&)>& defaults,
                const std::function<bool(const std::string&)>& also = nullptr) {
    bool any = false;
    for (const LayerEffect& e : layer.effects) {
        if (e.hidden || (small && (e.id == "absent.motionblur" || e.id == "absent.shutterblur"))) continue;
        if (!Zooms(e, t, defaults(e.id)) && !(also && also(e.id))) return false;
        any = true;
    }
    return any;
}

float PuppetNumber(const LayerEffect& e, const std::string& name, float t, float fallback, float low, float high) {
    const Property* p = e.prop(name.c_str());
    const float v = p ? p->anim.get(0, t, fallback) : fallback;
    return std::isfinite(v) ? std::clamp(v, low, high) : fallback;
}

std::vector<warp::Pin> PuppetPins(const LayerEffect& e, float t, double timeMs) {
    const bool sway = PuppetNumber(e, "sway", t, 0, 0, 1) >= 0.5f;
    const float amount = PuppetNumber(e, "swayAmount", t, 15, 0, 500);
    const float speed = PuppetNumber(e, "swaySpeed", t, 1, 0, 10);
    const float angle = PuppetNumber(e, "swayAngle", t, 0, -3600, 3600) * 0.01745329252f;
    const float seed = PuppetNumber(e, "swaySeed", t, 0, 0, 1000);
    const bool random = PuppetNumber(e, "swayDirection", t, 0, 0, 1) >= 0.5f;
    const bool selected = PuppetNumber(e, "swayPins", t, 0, 0, 1) >= 0.5f;
    std::vector<warp::Pin> pins;
    for (const Property& p : e.props) {
        if (p.name.size() < 4 || p.name.size() > 12 || p.name.compare(0, 3, "pin") != 0 || p.name[3] == '0' ||
            !std::all_of(p.name.begin() + 3, p.name.end(), [](char c) { return c >= '0' && c <= '9'; })) continue;
        const Property* r = e.prop(("rest" + p.name.substr(3)).c_str());
        if (!r) continue;
        warp::Pin pin{p.anim.get(0, t, NAN), p.anim.get(1, t, NAN), r->anim.get(0, t, NAN), r->anim.get(1, t, NAN)};
        if (!std::isfinite(pin.x) || !std::isfinite(pin.y) || !std::isfinite(pin.restX) || !std::isfinite(pin.restY)) continue;
        const std::string number = p.name.substr(3);
        pin.mode = (int)std::lround(PuppetNumber(e, "pinMode" + number, t, 0, 0, 2));
        pin.rotation = PuppetNumber(e, "pinRotation" + number, t, 0, -3600, 3600);
        pin.scale = PuppetNumber(e, "pinScale" + number, t, 1, 0.05f, 10);
        if (pin.mode == 2) { pin.x = pin.restX; pin.y = pin.restY; }
        if (pin.mode != 2 && sway && amount > 0 && (!selected || PuppetNumber(e, "swayPin" + number, t, 0, 0, 1) >= 0.5f)) {
            const unsigned id = (unsigned)std::strtoul(number.c_str(), nullptr, 10);
            const double phase = std::fmod((std::isfinite(timeMs) ? timeMs : 0.0) * 0.001 * speed, 100000.0) * 6.283185307179586 + id * 2.3999632297 + seed;
            const double direction = random ? id * 2.3999632297 + seed * 0.6180339887 : angle;
            const float d = amount * (float)std::sin(phase);
            pin.x += d * (float)std::cos(direction);
            pin.y += d * (float)std::sin(direction);
        }
        pins.push_back(pin);
        if ((int)pins.size() == warp::kMaxPins) break;
    }
    return pins;
}

bool Bent(const Layer& layer, float t, double timeMs) {
    return std::any_of(layer.effects.begin(), layer.effects.end(), [&](const LayerEffect& e) {
        if (e.hidden) return false;
        if (e.id == "absent.bend") return std::fabs(Value(e, nullptr, "amount", 0, t, 0)) > 1e-4f;
        if (e.id != kPuppet) return false;
        const std::vector<warp::Pin> pins = PuppetPins(e, t, timeMs);
        return !pins.empty() && (!warp::AtRest(pins) || std::any_of(pins.begin(), pins.end(), [](const warp::Pin& p) {
            return p.mode == 1 && (std::fabs(p.rotation) > 1e-4f || std::fabs(p.scale - 1) > 1e-4f);
        }));
    });
}

float PuppetReach(const warp::Bend& bend, const SkMatrix& fromLocal, const SkMatrix& toLocal, const SkRect& seen, const SkRect& inside,
                  float fallback) {
    constexpr int kSteps = 24;
    std::vector<SkPoint> moved((kSteps + 1) * (kSteps + 1)), source(moved.size());
    for (int j = 0; j <= kSteps; j++) {
        for (int i = 0; i <= kSteps; i++) {
            const SkPoint xy = {seen.left() + seen.width() * i / kSteps, seen.top() + seen.height() * j / kSteps};
            const SkPoint v = toLocal.mapPoint(xy);
            double sx, sy;
            warp::Source(bend, v.x(), v.y(), &sx, &sy);
            const SkPoint o = fromLocal.mapPoint({(float)sx, (float)sy});
            if (!o.isFinite()) return fallback;
            source[j * (kSteps + 1) + i] = o;
            moved[j * (kSteps + 1) + i] = o - xy;
        }
    }
    float spread = 0;
    for (int j = 0; j <= kSteps; j++) {
        for (int i = 0; i <= kSteps; i++) {
            const SkPoint d = moved[j * (kSteps + 1) + i];
            if (i < kSteps) spread = std::max(spread, (d - moved[j * (kSteps + 1) + i + 1]).length());
            if (j < kSteps) spread = std::max(spread, (d - moved[(j + 1) * (kSteps + 1) + i]).length());
        }
    }
    const SkRect near = inside.makeOutset(2 * spread, 2 * spread);
    float reach = 0;
    for (size_t k = 0; k < moved.size(); k++) {
        if (near.contains(source[k].x(), source[k].y())) reach = std::max(reach, moved[k].length());
    }
    return std::min(fallback, reach + 2 * spread + 2);
}

sk_sp<SkImage> OnGpu(const sk_sp<SkImage>& image);

const char* const kPuppetMeshShader = R"(
uniform shader image;
uniform shader mesh;
uniform float3x3 toLocal;
uniform float3x3 fromLocal;
uniform float4 bounds;
uniform float4 sourceBounds;
uniform float2 grid;
float2 readPoint(float2 at) {
    float3 rgb = floor(float3(mesh.eval(at + 0.5).rgb) * 255.0 + 0.5);
    float b = rgb.b;
    float2 v = float2(rgb.r * 16.0 + floor(b / 16.0), rgb.g * 16.0 + mod(b, 16.0)) / 4095.0;
    return sourceBounds.xy + v * sourceBounds.zw;
}
half4 main(float2 xy) {
    float3 h = toLocal * float3(xy, 1.0);
    if (abs(h.z) < 0.000001) return half4(0);
    float2 v = h.xy / h.z;
    float2 g = (v - bounds.xy) / bounds.zw * grid;
    if (g.x < 0.0 || g.y < 0.0 || g.x > grid.x || g.y > grid.y) return half4(0);
    float2 cell = min(floor(g), grid - 1.0), f = g - cell;
    float2 a = readPoint(cell), b, c;
    float2 src;
    if (f.x + f.y <= 1.0) {
        b = readPoint(cell + float2(1, 0));
        c = readPoint(cell + float2(0, 1));
        src = a + f.x * (b - a) + f.y * (c - a);
    } else {
        b = readPoint(cell + float2(1, 0));
        c = readPoint(cell + float2(0, 1));
        float2 d = readPoint(cell + float2(1, 1));
        src = d + (1.0 - f.y) * (b - d) + (1.0 - f.x) * (c - d);
    }
    float3 o = fromLocal * float3(src, 1.0);
    if (abs(o.z) < 0.000001) return half4(0);
    return image.eval(o.xy / o.z);
}
)";

sk_sp<SkImageFilter> PuppetMesh(const std::vector<warp::Pin>& pins, float falloff, int density, float expansion,
                               const SkRect& area, const SkRect& inside, float reach, const SkMatrix& placed, sk_sp<SkImageFilter> input) {
    static const sk_sp<SkRuntimeEffect> effect = SkRuntimeEffect::MakeForShader(SkString(kPuppetMeshShader)).effect;
    if (!effect) return input;
    const SkMatrix fromLocal = SkMatrix::Translate(-area.left(), -area.top()) * placed;
    SkMatrix toLocal;
    if (!fromLocal.invert(&toLocal)) return input;
    SkRect src = toLocal.mapRect(inside);
    if (!src.isFinite() || !std::isfinite(src.width()) || !std::isfinite(src.height()) || src.isEmpty()) return input;
    src.outset(expansion + 4, expansion + 4);
    SkRect bounds = src;
    float move = 0;
    for (const auto& p : pins) {
        bounds.fLeft = std::min(bounds.fLeft, p.x); bounds.fRight = std::max(bounds.fRight, p.x);
        bounds.fTop = std::min(bounds.fTop, p.y); bounds.fBottom = std::max(bounds.fBottom, p.y);
        if (p.mode == 1 && (std::fabs(p.rotation) > 1e-4f || std::fabs(p.scale - 1) > 1e-4f)) {
            const float angle = p.rotation * 0.01745329252f, c = std::cos(angle), s = std::sin(angle);
            for (float x : {src.left(), src.right()}) for (float y : {src.top(), src.bottom()}) {
                const float dx = (x - p.restX) * p.scale, dy = (y - p.restY) * p.scale;
                const float px = p.x + c * dx - s * dy, py = p.y + s * dx + c * dy;
                bounds.fLeft = std::min(bounds.fLeft, px); bounds.fRight = std::max(bounds.fRight, px);
                bounds.fTop = std::min(bounds.fTop, py); bounds.fBottom = std::max(bounds.fBottom, py);
            }
        }
        move = std::max(move, std::hypot(p.x - p.restX, p.y - p.restY));
    }
    bounds.outset(move + 4, move + 4);
    if (!bounds.isFinite() || !std::isfinite(bounds.width()) || !std::isfinite(bounds.height()) || bounds.width() <= 0 || bounds.height() <= 0) return input;
    const int longest = std::clamp(density, 8, 48);
    const int nx = std::clamp((int)std::ceil(longest * (bounds.width() / std::max(bounds.width(), bounds.height()))), 4, 48);
    const int ny = std::clamp((int)std::ceil(longest * (bounds.height() / std::max(bounds.width(), bounds.height()))), 4, 48);
    const auto angles = warp::MeshAngles(pins);
    std::array<uint8_t, 49 * 49 * 4> data{};
    float distance = 0;
    for (int j = 0; j <= ny; j++) for (int i = 0; i <= nx; i++) {
        const double x = bounds.left() + bounds.width() * ((double)i / nx), y = bounds.top() + bounds.height() * ((double)j / ny);
        double sx, sy;
        warp::MeshSource(pins, angles, falloff, x, y, &sx, &sy);
        if (!std::isfinite(sx) || !std::isfinite(sy)) return input;
        const SkPoint a = fromLocal.mapPoint({(float)x, (float)y}), b = fromLocal.mapPoint({(float)sx, (float)sy});
        if (!a.isFinite() || !b.isFinite()) return input;
        distance = std::max(distance, (a - b).length());
        const int u = (int)std::lround(std::clamp((sx - src.left()) / src.width(), 0.0, 1.0) * 4095);
        const int v = (int)std::lround(std::clamp((sy - src.top()) / src.height(), 0.0, 1.0) * 4095);
        const int at = (j * (nx + 1) + i) * 4;
        data[at] = u >> 4; data[at + 1] = v >> 4; data[at + 2] = ((u & 15) << 4) | (v & 15); data[at + 3] = 255;
    }
    const SkImageInfo info = SkImageInfo::Make(nx + 1, ny + 1, kRGBA_8888_SkColorType, kOpaque_SkAlphaType);
    const sk_sp<SkImage> map = OnGpu(SkImages::RasterFromData(info, SkData::MakeWithCopy(data.data(), (size_t)(nx + 1) * (ny + 1) * 4), (nx + 1) * 4));
    if (!map) return input;
    const auto columns = [](const SkMatrix& m) { return std::vector<float>{m[0], m[3], m[6], m[1], m[4], m[7], m[2], m[5], m[8]}; };
    SkRuntimeShaderBuilder b(effect);
    const auto to = columns(toLocal), from = columns(fromLocal);
    b.uniform("toLocal").set(to.data(), 9); b.uniform("fromLocal").set(from.data(), 9);
    b.uniform("bounds") = SkV4{bounds.left(), bounds.top(), bounds.width(), bounds.height()};
    b.uniform("sourceBounds") = SkV4{src.left(), src.top(), src.width(), src.height()};
    b.uniform("grid") = SkV2{(float)nx, (float)ny};
    b.child("mesh") = map->makeShader(SkSamplingOptions(SkFilterMode::kNearest));
    const SkPoint origin = fromLocal.mapPoint({bounds.left(), bounds.top()});
    const SkPoint step = fromLocal.mapPoint({bounds.left() + bounds.width() / nx, bounds.top() + bounds.height() / ny});
    const float pad = origin.isFinite() && step.isFinite() ? 2 * (step - origin).length() + 2 : reach;
    return SkImageFilters::RuntimeShader(b, std::min(reach, distance + pad), "image", SkImageFilters::Crop(inside, std::move(input)), true);
}

sk_sp<SkImageFilter> ExtentFilter(float width, float height, float degrees, sk_sp<SkImageFilter> input) {
    static const sk_sp<SkRuntimeEffect> reach = SkRuntimeEffect::MakeForShader(SkString(R"(
uniform shader image;
uniform float2 size;
uniform float2 dir;
half4 main(float2 p) {
    float lo = 1e9;
    float hi = -1e9;
    float2 cell = size / 48.0;
    for (int y = 0; y < 48; y++) {
        for (int x = 0; x < 48; x++) {
            float2 q = (float2(float(x), float(y)) + 0.5) * cell;
            if (image.eval(q).a > 0.02) {
                float s = dot(q, dir);
                lo = min(lo, s);
                hi = max(hi, s);
            }
        }
    }
    if (hi < lo) return half4(0.0, 0.0, 0.0, 1.0);
    float pad = 0.5 * (abs(dir.x) * cell.x + abs(dir.y) * cell.y);
    float span = max(length(size), 1.0);
    float v = clamp(((p.x < 16.0 ? lo - pad : hi + pad) + span) / (2.0 * span), 0.0, 1.0);
    return half4(half(floor(v * 255.0) / 255.0), half(fract(v * 255.0)), 1.0, 1.0);
}
)")).effect;
    if (!reach || !(width > 0) || !(height > 0)) return nullptr;
    SkRuntimeShaderBuilder b(reach);
    const float a = degrees * 3.14159265f / 180;
    b.uniform("size") = SkV2{width, height};
    b.uniform("dir") = SkV2{std::cos(a), std::sin(a)};
    return SkImageFilters::Crop(SkRect::MakeWH(32, 4), SkImageFilters::RuntimeShader(b, std::max(width, height) * 2, "image", std::move(input)));
}

sk_sp<SkImageFilter> PuppetFilter(const LayerEffect& e, const std::map<std::string, Anim>* defaults, float t, double timeMs, const SkRect& area,
                                  SkMatrix placed, const SkRect& seen, const SkRect& inside, float reach, sk_sp<SkImageFilter> input) {
    static const sk_sp<SkRuntimeEffect> effect = SkRuntimeEffect::MakeForShader(SkString(kPuppetShader)).effect;
    const std::vector<warp::Pin> pins = PuppetPins(e, t, timeMs);
    if (!effect || pins.empty()) return input;
    const bool special = std::any_of(pins.begin(), pins.end(), [](const warp::Pin& p) { return p.mode != 0; });
    const bool changed = !warp::AtRest(pins) || std::any_of(pins.begin(), pins.end(), [](const warp::Pin& p) {
        return p.mode == 1 && (std::fabs(p.rotation) > 1e-4f || std::fabs(p.scale - 1) > 1e-4f);
    });
    if (!changed) return input;
    if (e.owner && !EffectOwnerMatrix(e.owner, timeMs, &placed)) return input;
    const int density = (int)std::lround(PuppetNumber(e, "density", t, 0, 0, 48));
    const float expansion = PuppetNumber(e, "expansion", t, 0, 0, 500);
    if (density > 0 || expansion > 0 || special)
        return PuppetMesh(pins, Value(e, defaults, "falloff", 0, t, 1), density > 0 ? density : 24, expansion, area, inside, reach, placed, std::move(input));
    const warp::Bend bend = warp::Solve(pins, Value(e, defaults, "falloff", 0, t, 1));
    const SkMatrix fromLocal = SkMatrix::Translate(-area.left(), -area.top()) * placed;
    SkMatrix toLocal;
    if (!fromLocal.invert(&toLocal)) return input;
    const SkMatrix centered = fromLocal * SkMatrix::Translate((float)bend.centerX, (float)bend.centerY);
    SkMatrix toCentered;
    if (!centered.invert(&toCentered)) return input;
    const auto columns = [](const SkMatrix& m) { return std::vector<float>{m[0], m[3], m[6], m[1], m[4], m[7], m[2], m[5], m[8]}; };
    std::vector<float> packed(4 * warp::kMaxPins, 0.0f);
    for (size_t i = 0; i < bend.cx.size(); i++) {
        packed[4 * i] = (float)bend.x[i];
        packed[4 * i + 1] = (float)bend.y[i];
        packed[4 * i + 2] = (float)bend.cx[i];
        packed[4 * i + 3] = (float)bend.cy[i];
    }
    SkRuntimeShaderBuilder b(effect);
    const std::vector<float> to = columns(toCentered), from = columns(centered);
    b.uniform("toLocal").set(to.data(), 9);
    b.uniform("fromLocal").set(from.data(), 9);
    b.uniform("pins").set(packed.data(), (int)packed.size());
    b.uniform("similar") = SkV4{(float)bend.ar, (float)bend.ai, (float)bend.tx, (float)bend.ty};
    b.uniform("count") = (float)bend.cx.size();
    b.uniform("power") = (float)bend.power;
    return SkImageFilters::RuntimeShader(b, PuppetReach(bend, fromLocal, toLocal, seen, inside, reach), "image",
                                         SkImageFilters::Crop(inside, std::move(input)), true);
}

float Value(const LayerEffect& e, const std::map<std::string, Anim>* defaults, const std::string& name, int i, float t,
            float fallback) {
    if (defaults) {
        if (auto d = defaults->find(name); d != defaults->end()) fallback = d->second.get(i, t, fallback);
    }
    for (const Property& p : e.props) {
        if (p.name != name) continue;
        const float v = p.anim.get(i, t, fallback);
        return std::isfinite(v) ? v : fallback;
    }
    return fallback;
}

const int kGlowCells = 24;
const float kGlowReach = 0.345f;
const float kEdgeSpread = 0.042f;

const char* const kGlowRows = R"(
uniform shader image;
uniform float n;
half4 main(float2 p) {
    float best = n;
    for (int i = -24; i <= 24; i++) {
        float d = abs(float(i));
        if (d < best && image.eval(p + float2(float(i), 0.0)).a > 0.5) best = d;
    }
    return half4(half(best / n), 0.0, 0.0, 1.0);
}
)";

const char* const kGlowColumns = R"(
uniform shader image;
uniform float n;
half4 main(float2 p) {
    float best = n;
    for (int j = -24; j <= 24; j++) {
        float dy = abs(float(j));
        if (dy < best) {
            half4 s = image.eval(p + float2(0.0, float(j)));
            float h = (float(s.r) + 1.0 - float(s.a)) * n;
            best = min(best, sqrt(h * h + dy * dy));
        }
    }
    return half4(half(best / n), 0.0, 0.0, 1.0);
}
)";

const char* const kGlowMix = R"(
uniform shader image;
uniform shader field;
uniform shader backdrop;
uniform float reach;
uniform float shift;
uniform float grow;
uniform float soft;
uniform float amount;
uniform float mode;
uniform float imported;
uniform half4 tint;
half4 main(float2 p) {
    half4 src = image.eval(p);
    half4 f = field.eval(p);
    float r = float(f.r) + 1.0 - float(f.a);
    float d = max(r * reach - shift, 0.0);
    float g = r > 0.995 ? 0.0 : soft > 0.0 ? 1.0 - smoothstep(grow - soft, grow + soft, d) : (d <= grow ? 1.0 : 0.0);
    if (imported > 0.5 && grow + soft > 0.3 && src.a > 0.0) g = 1.0;
    half k = half(g * amount) * tint.a;
    half3 c = tint.rgb;
    if (mode > 0.5) {
        half4 b = backdrop.eval(p);
        half3 under = b.a > 0.0 ? b.rgb / b.a : half3(0.0);
        half3 mixed = mode < 1.5 ? under * c : under + c - under * c;
        c = mix(c, mixed, b.a);
    }
    return src + half4(c * k, k) * (1.0 - src.a);
}
)";

bool Pointwise(const std::string& sksl) {
    if (sksl.find("inout") != std::string::npos || sksl.find(" out ") != std::string::npos) return false;
    const size_t main = sksl.find("main(");
    if (main == std::string::npos) return false;
    size_t at = sksl.find_first_not_of(' ', main + 5);
    if (at == std::string::npos || (sksl.compare(at, 7, "float2 ") != 0 && sksl.compare(at, 6, "half2 ") != 0)) return false;
    at = sksl.find_first_not_of(' ', sksl.find(' ', at));
    const size_t end = sksl.find_first_of(" )", at);
    if (at == std::string::npos || end == std::string::npos) return false;
    const std::string p = sksl.substr(at, end - at);
    const auto word = [&](size_t i) { return i < sksl.size() && (std::isalnum((unsigned char)sksl[i]) || sksl[i] == '_'); };
    for (size_t i = sksl.find(p, end); i != std::string::npos; i = sksl.find(p, i + 1)) {
        if (word(i - 1) || word(i + p.size())) continue;
        size_t k = i + p.size();
        if (k < sksl.size() && sksl[k] == '.') while (word(++k)) {}
        k = sksl.find_first_not_of(' ', k);
        if (k == std::string::npos) break;
        if (sksl[k] == '=' && (k + 1 >= sksl.size() || sksl[k + 1] != '=')) return false;
        if (std::strchr("+-*/", sksl[k]) && k + 1 < sksl.size() && sksl[k + 1] == '=') return false;
        if ((sksl[k] == '+' || sksl[k] == '-') && k + 1 < sksl.size() && sksl[k + 1] == sksl[k]) return false;
    }
    bool sampled = false;
    for (size_t i = sksl.find(".eval("); i != std::string::npos; i = sksl.find(".eval(", i + 1)) {
        size_t name = i;
        while (name > 0 && word(name - 1)) name--;
        const std::string child = sksl.substr(name, i - name);
        if (child == "palette" || child == "thresholds" || child == "glyphs") continue;
        int depth = 0;
        size_t close = std::string::npos;
        for (size_t k = i + 5; k < sksl.size(); k++) {
            if (sksl[k] == '(') depth++;
            else if (sksl[k] == ')' && --depth == 0) { close = k; break; }
        }
        if (close == std::string::npos) return false;
        const size_t first = sksl.find_first_not_of(' ', i + 6), last = sksl.find_last_not_of(' ', close - 1);
        if (first > last || sksl.compare(first, last - first + 1, p) != 0 || last - first + 1 != p.size()) return false;
        sampled = true;
    }
    return sampled;
}

int Mentions(const std::string& sksl, const std::string& word) {
    const auto part = [&](size_t i) { return i < sksl.size() && (std::isalnum((unsigned char)sksl[i]) || sksl[i] == '_'); };
    int n = 0;
    for (size_t i = sksl.find(word); i != std::string::npos; i = sksl.find(word, i + 1)) {
        if (!part(i - 1) && !part(i + word.size())) n++;
    }
    return n;
}

std::string ColorFilterSksl(const std::string& sksl) {
    const size_t mainPos = sksl.find("main(");
    if (mainPos == std::string::npos) return {};
    size_t typePos = sksl.find_first_not_of(' ', mainPos + 5);
    if (typePos == std::string::npos || (sksl.compare(typePos, 7, "float2 ") != 0 && sksl.compare(typePos, 6, "half2 ") != 0)) return {};
    const size_t closeParen = sksl.find(')', typePos);
    if (closeParen == std::string::npos) return {};
    size_t paramPos = sksl.find_first_not_of(' ', sksl.find(' ', typePos));
    const size_t paramEnd = sksl.find_first_of(" )", paramPos);
    if (paramPos == std::string::npos || paramEnd == std::string::npos || paramEnd > closeParen) return {};
    const std::string p = sksl.substr(paramPos, paramEnd - paramPos);
    const auto word = [&](size_t i) { return i < sksl.size() && (std::isalnum((unsigned char)sksl[i]) || sksl[i] == '_'); };
    std::string out = sksl;
    int evalCount = 0;
    for (size_t pos = out.find("image.eval("); pos != std::string::npos;) {
        if (pos > 0 && word(pos - 1)) {
            pos = out.find("image.eval(", pos + 11);
            continue;
        }
        const size_t argStart = out.find_first_not_of(' ', pos + 11);
        const size_t close = out.find(')', pos + 11);
        if (argStart == std::string::npos || close == std::string::npos) return {};
        const size_t argEnd = out.find_last_not_of(' ', close - 1);
        if (argEnd < argStart || argEnd - argStart + 1 != p.size() || out.compare(argStart, p.size(), p) != 0) return {};
        out.replace(pos, close - pos + 1, "_amColorIn");
        evalCount++;
        pos = out.find("image.eval(", pos + 10);
    }
    if (evalCount == 0 || out.find(".eval(") != std::string::npos) return {};
    const size_t sig = out.find("main(");
    const size_t sigClose = out.find(')', sig + 5);
    if (sig == std::string::npos || sigClose == std::string::npos) return {};
    out.replace(sig, sigClose - sig + 1, "main(half4 _amColorIn)");
    if (Mentions(out, p) > 0) return {};
    const size_t imgDecl = out.find("uniform shader image;");
    if (imgDecl == std::string::npos) return {};
    out.erase(imgDecl, 21);
    return out;
}

std::string WithoutImported(std::string sksl) {
    for (size_t at; (at = sksl.find("if (imported > 0.5 &&")) != std::string::npos;) {
        size_t end = sksl.find('{', at);
        for (int depth = 0; end < sksl.size(); end++) {
            if (sksl[end] == '{') depth++;
            if (sksl[end] == '}' && --depth == 0) break;
        }
        if (end >= sksl.size()) return {};
        sksl.erase(at, end + 1 - at);
    }
    return sksl;
}

std::string Swapped(const std::string& text, const std::vector<std::string_view>& words, const std::string& with) {
    const auto letter = [](char c) { return std::isalnum((unsigned char)c) || c == '_'; };
    std::string out;
    size_t kept = 0;
    for (size_t at = text.find(words[0]); at != std::string::npos; at = text.find(words[0], at + 1)) {
        if (at < kept || (at > 0 && letter(text[at - 1]))) continue;
        size_t end = at;
        bool same = true;
        for (size_t k = 0; same && k < words.size(); k++) {
            const size_t before = end;
            while (k > 0 && end < text.size() && std::isspace((unsigned char)text[end])) end++;
            same = text.compare(end, words[k].size(), words[k]) == 0 && !(k > 0 && end == before && letter(text[end - 1]) && letter(words[k][0]));
            end += words[k].size();
        }
        if (!same || (letter(words.back().back()) && end < text.size() && letter(text[end]))) continue;
        out.append(text, kept, at - kept).append(with);
        kept = end;
    }
    return kept ? out.append(text, kept) : text;
}

sk_sp<SkRuntimeEffect> FreeNames(sk_sp<SkRuntimeEffect> effect, SkRuntimeEffect::Result (*make)(SkString)) {
    if (!effect) return effect;
    std::string text = effect->source();
    for (const char* taken : {"pos", "inColor", "destColor"}) {
        if (text.find(taken) == std::string::npos || effect->findUniform(taken) || effect->findChild(taken)) continue;
        text = Swapped(text, {taken}, "am_" + std::string(taken));
    }
    if (text == effect->source()) return effect;
    auto renamed = make(SkString(text.c_str()));
    return renamed.effect ? std::move(renamed.effect) : effect;
}

template <class Images>
sk_sp<SkRuntimeEffect> Shrinkable(const SkRuntimeEffect& effect, const Images& images) {
    std::string text = Swapped(effect.source(), {"main", "("}, "amMain(");
    for (const auto& child : effect.children()) {
        const std::string name(child.name);
        if (images.count(name)) continue;
        text = Swapped(text, {name, ".", "eval", "("}, "amAt_" + name + "(");
        text = Swapped(text, {"uniform", "shader", name, ";"}, "uniform shader " + name + ";\nhalf4 amAt_" + name + "(float2 p) { return " + name + ".eval(p * amZoom); }");
    }
    return SkRuntimeEffect::MakeForShader(SkString(("uniform float amZoom;\n" + text + "\nhalf4 main(float2 p) { return half4(amMain(p / amZoom)); }").c_str())).effect;
}

constexpr double kMostShaderSteps = 1 << 19;

class ShaderSteps : public SkSL::ProgramVisitor {
public:
    explicit ShaderSteps(const SkRuntimeEffect& effect) {
        for (const auto& element : SkRuntimeEffectPriv::Program(effect).fOwnedElements) {
            if (element->is<SkSL::FunctionDefinition>()) most = std::max(most, of(element->as<SkSL::FunctionDefinition>()));
        }
    }
    double most = 0;

protected:
    bool visitExpression(const SkSL::Expression& e) override {
        fCount += 1;
        const auto* called = e.is<SkSL::FunctionCall>() ? e.as<SkSL::FunctionCall>().function().definition() : nullptr;
        if (called) fCount += of(*called);
        return SkSL::ProgramVisitor::visitExpression(e);
    }

private:
    double of(const SkSL::FunctionDefinition& function) {
        if (auto known = fKnown.find(&function); known != fKnown.end()) return known->second;
        const double outside = std::exchange(fCount, 1);
        visitProgramElement(function);
        return fKnown[&function] = std::exchange(fCount, outside);
    }
    std::map<const SkSL::FunctionDefinition*, double> fKnown;
    double fCount = 0;
};

sk_sp<SkRuntimeEffect> Compiled(const char* sksl) {
    auto result = SkRuntimeEffect::MakeForShader(SkString(sksl));
    return result.effect;
}

constexpr int kRimSteps = 14;

const char* const kRimRows = R"(
uniform shader image;
uniform float reach;
uniform float pitch;
half4 main(float2 p) {
    float here = float(image.eval(p).a) - 0.5;
    float side = here > 0.0 ? 1.0 : -1.0;
    float best = reach;
    float l = here;
    float r = here;
    for (int i = 1; i <= STEPS; i++) {
        float x = pitch * float(i);
        if (x - pitch >= best) break;
        float a = float(image.eval(p - float2(x, 0.0)).a) - 0.5;
        float b = float(image.eval(p + float2(x, 0.0)).a) - 0.5;
        if (a * side <= 0.0 && l * side > 0.0) best = min(best, x - pitch * a / (a - l));
        if (b * side <= 0.0 && r * side > 0.0) best = min(best, x - pitch * b / (b - r));
        l = a;
        r = b;
    }
    return half4(half3(clamp((side * best / reach + 1.0) * 1.5 - float3(0.0, 1.0, 2.0), 0.0, 1.0)), 1.0);
}
)";

const char* const kRimColumns = R"(
uniform shader image;
uniform shader rows;
uniform float reach;
uniform float pitch;
float row(float2 p) {
    float3 s = float3(rows.eval(p).rgb);
    return abs((s.x + s.y + s.z) / 1.5 - 1.0) * reach;
}
float gap(float2 a, float2 b) {
    float2 v = b - a;
    return length(a + v * clamp(-dot(a, v) / max(dot(v, v), 0.000001), 0.0, 1.0));
}
half4 main(float2 p) {
    float here = float(image.eval(p).a) - 0.5;
    float side = here > 0.0 ? 1.0 : -1.0;
    float best = row(p);
    float2 above = float2(best, 0.0);
    float2 below = above;
    float u = here;
    float d = here;
    for (int i = 1; i <= STEPS; i++) {
        float y = pitch * float(i);
        if (y - pitch >= best) break;
        float a = float(image.eval(p - float2(0.0, y)).a) - 0.5;
        float b = float(image.eval(p + float2(0.0, y)).a) - 0.5;
        if (u * side > 0.0) {
            float2 next = a * side > 0.0 ? float2(row(p - float2(0.0, y)), y) : float2(0.0, y - pitch * a / (a - u));
            best = min(best, gap(above, next));
            above = next;
        }
        if (d * side > 0.0) {
            float2 next = b * side > 0.0 ? float2(row(p + float2(0.0, y)), y) : float2(0.0, y - pitch * b / (b - d));
            best = min(best, gap(below, next));
            below = next;
        }
        u = u * side > 0.0 ? a : u;
        d = d * side > 0.0 ? b : d;
    }
    return half4(half3(clamp((side * best / reach + 1.0) * 1.5 - float3(0.0, 1.0, 2.0), 0.0, 1.0)), 1.0);
}
)";

sk_sp<SkImageFilter> RimField(sk_sp<SkImageFilter> input, float reach, float pixel) {
    const auto made = [](std::string code) { return Compiled(code.replace(code.find("STEPS"), 5, std::to_string(kRimSteps)).c_str()); };
    static const sk_sp<SkRuntimeEffect> rows = made(kRimRows), columns = made(kRimColumns);
    if (!rows || !columns) return input;
    const float fit = std::min(kRimSteps / std::max(reach * pixel, 0.001f), 1.0f);
    const SkSamplingOptions linear(SkFilterMode::kLinear);
    const auto sized = [&](sk_sp<SkImageFilter> f, float by) { return fit < 1 ? SkImageFilters::MatrixTransform(SkMatrix::Scale(by, by), linear, std::move(f)) : f; };
    const auto run = [&](const sk_sp<SkRuntimeEffect>& effect, std::vector<std::string_view> names, std::vector<sk_sp<SkImageFilter>> inputs) {
        SkRuntimeShaderBuilder b(effect);
        b.uniform("reach") = reach * fit;
        b.uniform("pitch") = 1 / pixel;
        return SkImageFilters::RuntimeShader(b, reach * fit + 2 / pixel, names.data(), inputs.data(), (int)names.size());
    };
    const sk_sp<SkImageFilter> small = sized(fit < 1 ? SkImageFilters::Blur(0.5f / (fit * pixel), 0.5f / (fit * pixel), std::move(input)) : input, fit);
    return sized(run(columns, {"image", "rows"}, {small, run(rows, {"image"}, {small})}), 1 / fit);
}

const char* const kEdgeGlowEdges = R"(
uniform shader image;
uniform float dist;
uniform float gain;
uniform float flip;
float lum(float2 p) {
    half4 c = image.eval(p);
    return dot(float3(c.rgb), float3(0.2126, 0.7152, 0.0722));
}
half4 main(float2 p) {
    float s = dist;
    float a = lum(p + float2(-s, -s)), b = lum(p + float2(0.0, -s)), c = lum(p + float2(s, -s));
    float d = lum(p + float2(-s, 0.0)), f = lum(p + float2(s, 0.0));
    float g = lum(p + float2(-s, s)), h = lum(p + float2(0.0, s)), i = lum(p + float2(s, s));
    float gx = (c + 2.0 * f + i) - (a + 2.0 * d + g);
    float gy = (g + 2.0 * h + i) - (a + 2.0 * b + c);
    float w = clamp(gain * 0.25 * length(float2(gx, gy)), 0.0, 1.0);
    half4 src = image.eval(p);
    if (flip > 0.5) return half4(half3(half(1.0 - w) * src.a), src.a);
    return half4(src.rgb * half(w), src.a);
}
)";

sk_sp<SkImageFilter> EdgeGlowEdges(float dist, float threshold, bool invert, const SkRect& frame, sk_sp<SkImageFilter> input) {
    static const sk_sp<SkRuntimeEffect> edges = Compiled(kEdgeGlowEdges);
    if (!edges) return input;
    SkRuntimeShaderBuilder b(edges);
    b.uniform("dist") = std::max(dist, 0.0f);
    b.uniform("gain") = 7.0f / (0.5f + std::clamp(threshold, 0.0f, 0.5f));
    b.uniform("flip") = invert ? 1.0f : 0.0f;
    return SkImageFilters::RuntimeShader(b, std::max(dist, 0.0f) * 1.5f + 2, "image", SkImageFilters::Crop(frame, SkTileMode::kClamp, std::move(input)));
}

float GlowExtent(const std::function<float(const char*, int, float)>& v) {
    const float reach = std::max(v("radius", 0, 100), 0.0f) * kGlowReach;
    const float hard = std::clamp(v("hardness", 0, 0.5f), 0.0f, 1.0f);
    const float edge = std::min(reach / 4, 1.0f), grow = hard * reach - 0.5f * edge, soft = (1 - hard) * reach + edge;
    const float step = std::max(1.0f, (grow + soft + 1) / kGlowCells);
    return grow + soft + 1 + 2 * step + 4;
}

struct DistanceField {
    sk_sp<SkImageFilter> field;
    float reach;
    float grown;
    float step;
};

DistanceField DistanceTo(sk_sp<SkImageFilter> input, float limit) {
    static const sk_sp<SkRuntimeEffect> rows = Compiled(kGlowRows), columns = Compiled(kGlowColumns);
    if (!rows || !columns) return {nullptr, 0, 0, 1};
    const float step = std::max(1.0f, (limit + 1) / kGlowCells), cells = (limit + 1) / step;
    const SkSamplingOptions linear(SkFilterMode::kLinear);
    sk_sp<SkImageFilter> mask = input;
    float grown = 0;
    if (step > 1) {
        grown = std::ceil(step / 2);
        mask = SkImageFilters::MatrixTransform(SkMatrix::Scale(1 / step, 1 / step), linear, SkImageFilters::Dilate(grown, grown, input));
    }
    SkRuntimeShaderBuilder across(rows);
    across.uniform("n") = cells;
    SkRuntimeShaderBuilder down(columns);
    down.uniform("n") = cells;
    sk_sp<SkImageFilter> field = SkImageFilters::RuntimeShader(down, cells + 1, "image",
                                                               SkImageFilters::RuntimeShader(across, cells + 1, "image", mask));
    if (step > 1) field = SkImageFilters::MatrixTransform(SkMatrix::Scale(step, step), linear, field);
    return {field, cells * step, grown, step};
}

const int kOutlineCells = 128;

const char* const kOutlineRows = R"(
uniform shader image;
uniform float n;
half4 main(float2 p) {
    float best = n;
    for (int i = -128; i <= 128; i++) {
        float d = abs(float(i));
        if (d > n) continue;
        if (d < best && image.eval(p + float2(float(i), 0.0)).a > 0.5) best = d;
    }
    return half4(half(best / n), 0.0, 0.0, 1.0);
}
)";

const char* const kOutlineColumns = R"(
uniform shader image;
uniform float n;
half4 main(float2 p) {
    float best = n * n;
    for (int i = -128; i <= 128; i++) {
        float y = float(i);
        if (abs(y) > n) continue;
        float r = float(image.eval(p + float2(0.0, y)).r) * n;
        best = min(best, r * r + y * y);
    }
    return half4(half(min(sqrt(best) / n, 1.0)), 0.0, 0.0, 1.0);
}
)";

DistanceField DistanceToOutline(sk_sp<SkImageFilter> input, float limit) {
    static const sk_sp<SkRuntimeEffect> rows = Compiled(kOutlineRows), columns = Compiled(kOutlineColumns);
    if (!rows || !columns) return {nullptr, 0, 0, 1};
    const float step = std::max(1.0f, (limit + 1) / kOutlineCells), cells = (limit + 1) / step;
    const SkSamplingOptions linear(SkFilterMode::kLinear);
    sk_sp<SkImageFilter> mask = input;
    float grown = 0;
    if (step > 1) {
        grown = std::ceil(step / 2);
        mask = SkImageFilters::MatrixTransform(SkMatrix::Scale(1 / step, 1 / step), linear, SkImageFilters::Dilate(grown, grown, input));
    }
    SkRuntimeShaderBuilder across(rows);
    across.uniform("n") = cells;
    SkRuntimeShaderBuilder down(columns);
    down.uniform("n") = cells;
    sk_sp<SkImageFilter> field = SkImageFilters::RuntimeShader(down, cells + 1, "image",
                                                               SkImageFilters::RuntimeShader(across, cells + 1, "image", mask));
    if (step > 1) field = SkImageFilters::MatrixTransform(SkMatrix::Scale(step, step), linear, field);
    return {field, cells * step, grown, step};
}

const char* const kOutlineMix = R"(
uniform shader image;
uniform shader outside;
uniform shader inside;
uniform float reachOut;
uniform float shiftOut;
uniform float reachIn;
uniform float shiftIn;
uniform float width;
uniform float widthIn;
uniform float halfWidth;
uniform float bands;
uniform half4 tint;
float dist(half4 f, float reach, float shift) { return (float(f.r) + 1.0 - float(f.a)) * reach - shift; }
half4 main(float2 p) {
    half4 src = image.eval(p);
    float o = dist(outside.eval(p), reachOut, shiftOut);
    if (bands > 0.5) {
        float h = halfWidth;
        if (src.a >= 0.5) {
            float i = dist(inside.eval(p), reachIn, shiftIn);
            half4 c = mix(src, half4(0.0, 0.0, 1.0, 1.0), half(clamp(widthIn - i + 0.5, 0.0, 1.0)));
            return mix(c, half4(0.0, 1.0, 0.0, 1.0), half(clamp(h - i + 0.5, 0.0, 1.0)));
        }
        half4 c = half4(1.0, 0.0, 0.0, 1.0) * half(clamp(width - o + 0.5, 0.0, 1.0));
        return mix(c, half4(0.0, 1.0, 0.0, 1.0), half(clamp(h - o + 0.5, 0.0, 1.0)));
    }
    half k = o < width ? tint.a : 0.0;
    return src + half4(tint.rgb * k, k) * (1.0 - src.a);
}
)";

sk_sp<SkImageFilter> OutlineFilter(const std::function<float(const char*, int, float)>& v, sk_sp<SkImageFilter> input, const SkRect& frame) {
    static const sk_sp<SkRuntimeEffect> mix = Compiled(kOutlineMix);
    const float widthParam = std::clamp(v("radius", 0, 5), 0.0f, 400.0f * tZoom);
    const int style = (int)std::lround(std::clamp(v("style", 0, 0), 0.0f, 2.0f));
    const float raw = v("rawRadius", 0, -1.0f);
    const SkColor4f tint = {std::clamp(v("color", 1, 0), 0.0f, 1.0f), std::clamp(v("color", 2, 0), 0.0f, 1.0f),
                            std::clamp(v("color", 3, 0), 0.0f, 1.0f), std::clamp(v("color", 0, 1), 0.0f, 1.0f)};
    if (style == 2 && raw >= 0.0f && raw < 0.001f) {
        return SkImageFilters::Shader(SkShaders::Color(SkColorSetARGB(255, 0, 255, 0)));
    }
    float width = widthParam;
    float widthIn = widthParam;
    float halfWidth = widthParam * 0.5f;
    if (style == 2 && raw >= 0.0f) {
        if (raw <= 2.0f) return input;
        width = std::max(raw - 1.26f, 0.0f);
        widthIn = std::max(raw - 1.26f, 0.0f);
        halfWidth = std::max(0.5f * raw - 0.76f, 0.0f);
    }
    if (!mix || !(width > 0)) return input;
    if (style == 1) {
        const float across = 2 * std::floor((width + 1) / 2) - 1, down = 2 * std::floor(width / 2);
        sk_sp<SkImageFilter> grown = SkImageFilters::Offset(1, 0, across > 0 || down > 0 ? SkImageFilters::Dilate(std::max(across, 0.0f), down, input) : input);
        return SkImageFilters::ColorFilter(SkColorFilters::Blend(tint, nullptr, SkBlendMode::kSrcIn), std::move(grown));
    }
    const DistanceField away = style == 2 ? DistanceToOutline(input, width + 1) : DistanceTo(input, width + 1);
    const float flip[20] = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, 1};
    sk_sp<SkImageFilter> insideSrc = style == 2 ? SkImageFilters::ColorFilter(SkColorFilters::Matrix(flip), SkImageFilters::Crop(frame, SkTileMode::kClamp, input)) : input;
    const DistanceField within = style == 2 ? DistanceToOutline(std::move(insideSrc), widthIn + 1) : away;
    if (!away.field || !within.field) return input;
    SkRuntimeShaderBuilder b(mix);
    b.uniform("reachOut") = away.reach;
    b.uniform("shiftOut") = 0.5f * away.step - away.grown;
    b.uniform("reachIn") = within.reach;
    b.uniform("shiftIn") = 0.5f * within.step - within.grown;
    b.uniform("width") = width;
    b.uniform("widthIn") = widthIn;
    b.uniform("halfWidth") = halfWidth;
    b.uniform("bands") = style == 2 ? 1.0f : 0.0f;
    b.uniform("tint") = SkV4{tint.fR, tint.fG, tint.fB, tint.fA};
    std::string_view names[] = {"image", "outside", "inside"};
    sk_sp<SkImageFilter> inputs[] = {input, away.field, within.field};
    return SkImageFilters::RuntimeShader(b, 0, names, inputs, 3);
}

sk_sp<SkImageFilter> GlowFilter(const std::function<float(const char*, int, float)>& v, sk_sp<SkImageFilter> input, bool behind, const GlowPart* part, bool first) {
    static const sk_sp<SkRuntimeEffect> rows = Compiled(kGlowRows), columns = Compiled(kGlowColumns), mix = Compiled(kGlowMix);
    const float reach = std::max(v("radius", 0, 100), 0.0f) * kGlowReach;
    const float amount = std::clamp(v("alpha", 0, 0.75f), 0.0f, 1.0f);
    const float hard = std::clamp(v("hardness", 0, 0.5f), 0.0f, 1.0f);
    const float a = std::clamp(v("color", 0, 1), 0.0f, 1.0f), blend = std::clamp(std::round(v("blendMode", 0, 2)), 0.0f, 2.0f);
    if (part && part->cover && first) {
        const float white[20] = {0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 1, 0};
        input = SkImageFilters::ColorFilter(SkColorFilters::Matrix(white), std::move(input));
    }
    if (!rows || !columns || !mix || !(reach > 0) || !(amount * a > 0)) return input;
    const float edge = std::min(reach / 4, 1.0f), grow = hard * reach - 0.5f * edge, soft = (1 - hard) * reach + edge;
    const DistanceField away = DistanceTo(input, grow + soft);
    if (!away.field) return input;
    SkRuntimeShaderBuilder b(mix);
    b.uniform("reach") = away.reach;
    b.uniform("shift") = (v("spread", 0, 0) > 0.5f ? -0.05f : 0.5f) - away.grown;
    b.uniform("imported") = v("spread", 0, 0);
    b.uniform("grow") = grow;
    b.uniform("soft") = soft;
    b.uniform("amount") = amount;
    b.uniform("mode") = behind ? blend : 0.0f;
    const auto tint = [&](int i, float fallback) {
        const float c = std::clamp(v("color", i, fallback), 0.0f, 1.0f);
        return !part || blend > 1.5f ? c : blend < 0.5f ? (part->cover ? 1 : c) : part->cover ? 1 - c : 0;
    };
    b.uniform("tint") = SkV4{tint(1, 1), tint(2, 1), tint(3, 0.667f), a};
    std::string_view names[] = {"image", "field", "backdrop"};
    sk_sp<SkImageFilter> inputs[] = {input, away.field, behind ? nullptr : BlankFilter()};
    return SkImageFilters::RuntimeShader(b, 0, names, inputs, 3);
}

SkM44 Orientation(const Layer& layer, double timeMs) {
    Placement p;
    if (!layer.sight.layers || !SeenPlacement(layer, timeMs, &p)) return SkM44();
    const SkM44 camera = layer.projected ? SkM44() : p.turn;
    if (p.tilt == SkM44()) return camera;
    const float r = p.rotation * 3.14159265f / 180;
    const SkM44 own = SkM44::Rotate({0, 0, 1}, r) * p.tilt * SkM44::Rotate({0, 0, 1}, -r);
    return camera == SkM44() ? own : camera * own;
}

SkM44 OwnOrientation(const Layer& layer, double timeMs) {
    const SkM44 turn = Orientation(layer, timeMs);
    const int flips = layer.sight.layer ? layer.sight.layer->copy.flips : 0;
    const SkM44 flip = SkM44::Scale(flips & 1 ? -1 : 1, flips & 2 ? -1 : 1, 1);
    return flips & 3 ? flip * turn * flip : turn;
}

SkM44 Columns3(float a, float b, float c, float d, float e, float f, float g, float h, float i) {
    return SkM44(a, d, g, 0, b, e, h, 0, c, f, i, 0, 0, 0, 0, 1);
}

SkM44 TurnOf(float x, float y, float z) {
    const float k = 3.14159265f / 180;
    const float cx = std::cos(x * k), sx = std::sin(x * k), cy = std::cos(y * k), sy = std::sin(y * k), cz = std::cos(z * k), sz = std::sin(z * k);
    return Columns3(cz, -sz, 0, sz, cz, 0, 0, 0, 1) * Columns3(cy, 0, sy, 0, 1, 0, -sy, 0, cy) * Columns3(1, 0, 0, 0, cx, -sx, 0, sx, cx);
}

SkM44 SpinOf(float degrees) {
    const float a = degrees * 3.14159265f / 180;
    return Columns3(std::cos(a), -std::sin(a), 0, std::sin(a), std::cos(a), 0, 0, 0, 1);
}

std::vector<float> columns3(const SkM44& m) {
    return {m.rc(0, 0), m.rc(1, 0), m.rc(2, 0), m.rc(0, 1), m.rc(1, 1), m.rc(2, 1), m.rc(0, 2), m.rc(1, 2), m.rc(2, 2)};
}

sk_sp<SkImageFilter> BoxPass(sk_sp<SkImageFilter> input, float reach, SkV2 dir, SkV2 shift) {
    static const sk_sp<SkRuntimeEffect> effect = SkRuntimeEffect::MakeForShader(SkString(R"(
uniform shader image;
uniform float2 dir;
uniform float2 shift;
uniform float reach;
half4 main(float2 p) {
    float n = floor(reach);
    float f = reach - n;
    float2 c = p + shift;
    float4 sum = float4(0.0);
    float total = 0.0;
    for (int i = 1; i <= 129; i++) {
        float k = float(i);
        if (k > n + 1.0) break;
        float w = k <= n ? 1.0 : f;
        float2 o = dir * (k - 0.5);
        sum += w * (float4(image.eval(c + o)) + float4(image.eval(c - o)));
        total += 2.0 * w;
    }
    return half4(total > 0.0 ? sum / total : float4(image.eval(p)));
}
)")).effect;
    if (!effect) return input;
    if (reach > 128) {
        const float m = std::ceil(reach / 128);
        const SkSamplingOptions linear(SkFilterMode::kLinear);
        return SkImageFilters::MatrixTransform(SkMatrix::Scale(m, m), linear,
            BoxPass(SkImageFilters::MatrixTransform(SkMatrix::Scale(1 / m, 1 / m), linear, std::move(input)), reach / m, dir, {shift.x / m, shift.y / m}));
    }
    SkRuntimeShaderBuilder b(effect);
    b.uniform("dir") = dir;
    b.uniform("shift") = shift;
    b.uniform("reach") = reach;
    return SkImageFilters::RuntimeShader(b, reach + 1, "image", std::move(input));
}

sk_sp<SkImageFilter> TapPass(sk_sp<SkImageFilter> input, float count, float first, float spacing, SkV2 dir, const SkRect& screen) {
    static const sk_sp<SkRuntimeEffect> effect = SkRuntimeEffect::MakeForShader(SkString(R"(
uniform shader image;
uniform float2 dir;
uniform float count;
uniform float first;
uniform float spacing;
uniform float4 screen;
half4 main(float2 p) {
    float2 lo = screen.xy + 0.5;
    float2 hi = screen.zw - 0.5;
    float4 sum = float4(0.0);
    for (int i = 0; i < 1024; i++) {
        float k = float(i);
        if (k >= count) break;
        sum += float4(image.eval(clamp(p + dir * (first + k * spacing), lo, hi)));
    }
    return half4(sum / max(count, 1.0));
}
)")).effect;
    if (!effect) return input;
    SkRuntimeShaderBuilder b(effect);
    b.uniform("dir") = dir;
    b.uniform("count") = count;
    b.uniform("first") = first;
    b.uniform("spacing") = spacing;
    b.uniform("screen") = SkV4{screen.left(), screen.top(), screen.right(), screen.bottom()};
    return SkImageFilters::RuntimeShader(b, std::abs(first) + count * spacing + 1, "image", std::move(input));
}

sk_sp<SkImageFilter> DeepGlowLight(sk_sp<SkImageFilter> input, float threshold, float knee) {
    static const sk_sp<SkRuntimeEffect> effect = SkRuntimeEffect::MakeForShader(SkString(R"(
uniform shader image;
uniform float threshold;
uniform float knee;
half4 main(float2 p) {
    float4 c = float4(image.eval(p));
    if (c.a <= 0.0) return half4(0.0);
    float3 s = clamp(c.rgb / c.a, 0.0, 1.0);
    float l = dot(s, float3(0.2126, 0.7152, 0.0722));
    float k = max(knee, 0.0001);
    float x = clamp(l - threshold + k, 0.0, 2.0 * k);
    float w = clamp(max(x * x / (4.0 * k), l - threshold) / max(l, 0.0001), 0.0, 1.0);
    return half4(half3(sqrt(s * s * (s * 0.2 + 0.8) * w) * c.a), half(c.a));
})")).effect;
    if (!effect) return input;
    SkRuntimeShaderBuilder b(effect);
    b.uniform("threshold") = threshold;
    b.uniform("knee") = knee;
    return SkImageFilters::RuntimeShader(b, 0.0f, "image", std::move(input));
}

sk_sp<SkImageFilter> FeatherAlpha(sk_sp<SkImageFilter> input, float radius, float iterations, const SkRect& screen) {
    static const float lit[20] = {0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0};
    static const float inward[20] = {0, 0, 0, 2, -1, 0, 0, 0, 2, -1, 0, 0, 0, 2, -1, 0, 0, 0, 2, -1};
    static const float spread[5] = {1.0f, 1.35f, 1.3f, 1.45f, 1.45f};
    static const float settle[5] = {1.0f, 0.65f, 0.85f, 0.85f, 0.8f};
    const float steps = std::max(iterations, 1.0f);
    const int n = std::clamp((int)std::lround(steps), 1, 10);
    const int row = std::min(n, 5) - 1;
    const float r = std::max(radius, 0.0f) / n;
    const auto box = [](sk_sp<SkImageFilter> in, float reach) {
        reach = std::min(reach, 128.0f * tZoom);
        return reach > 0 ? BoxPass(BoxPass(std::move(in), reach, {1, 0}, {0, 0}), reach, {0, 1}, {0, 0}) : in;
    };
    sk_sp<SkImageFilter> a = SkImageFilters::Crop(screen, SkTileMode::kClamp, SkImageFilters::ColorFilter(SkColorFilters::Matrix(lit), std::move(input)));
    for (int k = 1; k < n; k++) a = SkImageFilters::ColorFilter(SkColorFilters::Matrix(inward), box(std::move(a), spread[row] * r));
    return box(std::move(a), settle[row] * r);
}

const char* const kVolumetricClouds = R"(
uniform float2 size;
uniform float time;
uniform float coverage;
uniform float density;
uniform float height;
uniform float thickness;
uniform float scale;
uniform float2 wind;
uniform float evolution;
uniform float3 camPos;
uniform float2 camAngles;
uniform float3 sunDir;
uniform half4 sunColor;
uniform half4 lightColor;
uniform half4 shadowColor;
uniform half4 skyTop;
uniform half4 skyHorizon;
uniform float sky;
uniform float seed;
uniform float quality;

float hash31(float3 p) {
    p = fract(p * float3(0.1031, 0.1030, 0.0973));
    p += dot(p, p.yxz + 33.33);
    return fract((p.x + p.y) * p.z);
}

float vnoise3(float3 p) {
    float3 i = floor(p);
    float3 f = fract(p);
    float3 u = f * f * (3.0 - 2.0 * f);
    float a = mix(hash31(i), hash31(i + float3(1.0, 0.0, 0.0)), u.x);
    float b = mix(hash31(i + float3(0.0, 1.0, 0.0)), hash31(i + float3(1.0, 1.0, 0.0)), u.x);
    float c = mix(hash31(i + float3(0.0, 0.0, 1.0)), hash31(i + float3(1.0, 0.0, 1.0)), u.x);
    float d = mix(hash31(i + float3(0.0, 1.0, 1.0)), hash31(i + float3(1.0, 1.0, 1.0)), u.x);
    return mix(mix(a, b, u.y), mix(c, d, u.y), u.z);
}

float baseCloud(float3 at, float3 ro, float hMin, float hThick, float invScale, float3 drift, float thr) {
    float2 rel = at.xz - ro.xz;
    float droop = dot(rel, rel) * 0.0012;
    float h = clamp((at.y + droop - hMin) / hThick, 0.0, 1.0);
    float profile = smoothstep(0.0, 0.15, h) * smoothstep(1.0, 0.22, h);
    if (profile <= 0.001) return 0.0;
    float3 q = (at + drift) * (0.68 * invScale);
    float n0 = vnoise3(q);
    float n1 = vnoise3(q * 2.13 + float3(13.7, 7.3, 19.1));
    float raw = clamp((n0 * 0.62 + n1 * 0.38 - 0.25) / 0.50, 0.0, 1.0);
    float shaped = raw * (0.32 + 0.68 * profile);
    float d = clamp((shaped - thr * (0.44 + 0.56 * h)) / max(1.0 - thr * 0.72, 0.16), 0.0, 1.0);
    return d * profile;
}

float sampleCloud(float3 at, float3 ro, float hMin, float hThick, float invScale, float3 drift, float thr, float octaves) {
    float d = baseCloud(at, ro, hMin, hThick, invScale, drift, thr);
    if (d <= 0.0 || octaves < 2.5) return d;
    float3 q = (at + drift) * (0.68 * invScale);
    float detail = vnoise3(q * 4.21 + float3(29.3, 11.9, 5.7));
    float w = 0.30;
    if (octaves > 3.5) {
        detail = detail * 0.64 + vnoise3(q * 8.37 + float3(41.1, 23.7, 37.3)) * 0.36;
        w = 0.36;
    }
    if (octaves > 4.5) {
        detail = detail * 0.78 + vnoise3(q * 16.7 + float3(7.9, 53.3, 17.7)) * 0.22;
        w = 0.40;
    }
    float erode = clamp((detail - 0.24) / 0.52, 0.0, 1.0);
    d -= (1.0 - erode) * w * (0.35 + 0.65 * (1.0 - d));
    return max(d, 0.0);
}

half4 main(float2 p) {
    float2 sz = max(size, float2(1.0));
    float2 uv = (p / sz) * 2.0 - 1.0;
    uv.x *= sz.x / sz.y;
    float3 rd = normalize(float3(uv.x, -uv.y, 1.45));
    float cy = cos(camAngles.x), sy = sin(camAngles.x);
    float cx = cos(camAngles.y), sx = sin(camAngles.y);
    rd = float3(rd.x, rd.y * cx + rd.z * sx, -rd.y * sx + rd.z * cx);
    rd = float3(rd.x * cy + rd.z * sy, rd.y, -rd.x * sy + rd.z * cy);
    float3 ro = float3(camPos.x * 0.02, 0.15 + camPos.y * 0.01, camPos.z * 0.02);

    float up = clamp(rd.y, 0.0, 1.0);
    float3 skyCol = mix(float3(skyHorizon.rgb), float3(skyTop.rgb), pow(up, 0.52));
    if (rd.y < 0.0) {
        skyCol = mix(float3(skyHorizon.rgb), float3(skyHorizon.rgb) * 0.72, clamp(-rd.y * 2.2, 0.0, 1.0));
    }
    float cosT = dot(rd, sunDir);
    float sunDot = max(cosT, 0.0);
    float sunDisc = smoothstep(0.9978, 0.9994, cosT);
    skyCol += float3(sunColor.rgb) * (pow(sunDot, 12.0) * 0.18 + pow(sunDot, 140.0) * 0.48 + sunDisc * 1.15);

    float hMin = max(height, 0.15);
    float hThick = max(thickness, 0.15);
    float hMax = hMin + hThick;
    float tCap = 22.0;
    float t0 = 1.0;
    float t1 = 0.0;
    bool inSlab = ro.y >= hMin && ro.y <= hMax;
    if (abs(rd.y) > 0.02) {
        float ta = (hMin - ro.y) / rd.y;
        float tb = (hMax - ro.y) / rd.y;
        t0 = max(min(ta, tb), 0.0);
        t1 = min(max(ta, tb), tCap);
        t1 = min(t1, t0 + 9.5);
    } else if (inSlab) {
        t0 = 0.0;
        t1 = 9.5;
    }

    int maxSteps = quality < 0.5 ? 8 : (quality < 1.5 ? 12 : (quality < 2.5 ? 20 : 32));
    float octaves = quality < 0.5 ? 2.0 : (quality < 1.5 ? 3.0 : (quality < 2.5 ? 4.0 : 5.0));
    int sunTaps = quality < 0.5 ? 0 : (quality < 2.5 ? 1 : 2);

    float3 accum = float3(0.0);
    float trans = 1.0;
    float horFade = inSlab ? 1.0 : smoothstep(0.025, 0.15, abs(rd.y));
    if (t1 > t0 + 0.001 && horFade > 0.001 && coverage > 0.001 && density > 0.001) {
        float invScale = 1.0 / max(scale, 0.05);
        float3 drift = float3(-wind.x * time + seed * 17.31, evolution * 0.35 + seed * 9.17, -wind.y * time + seed * 29.43);
        float cov = clamp(coverage, 0.0, 1.0);
        float thr = mix(0.84, 0.14, cov);
        float gStep = 1.08;
        float span = t1 - t0;
        float dt = span * (gStep - 1.0) / max(pow(gStep, float(maxSteps)) - 1.0, 0.0001);
        float ign = fract(52.9829189 * fract(dot(p, float2(0.06711056, 0.00583715))));
        float t = t0 + dt * ign;
        float g = 0.6;
        float hg = (1.0 - g * g) / (4.0 * 3.14159265 * pow(max(1.0 + g * g - 2.0 * g * cosT, 0.08), 1.5));
        float phase = mix(0.45, clamp(hg * 1.40, 0.0, 2.2), 0.60);
        for (int i = 0; i < 32; i++) {
            if (i >= maxSteps || t >= t1 || trans < 0.05) break;
            float3 at = ro + rd * t;
            float edgeFade = smoothstep(tCap, tCap * 0.35, t) * horFade;
            float dens = sampleCloud(at, ro, hMin, hThick, invScale, drift, thr, octaves) * edgeFade;
            if (dens > 0.002) {
                float2 rel = at.xz - ro.xz;
                float h = clamp((at.y + dot(rel, rel) * 0.0012 - hMin) / hThick, 0.0, 1.0);
                float sunAtten = mix(0.28, 0.98, h);
                if (sunTaps >= 1) {
                    float sd1 = baseCloud(at + sunDir * (hThick * 0.25), ro, hMin, hThick, invScale, drift, thr);
                    float od = sd1 * density * hThick * 0.70;
                    if (sunTaps >= 2) {
                        float sd2 = baseCloud(at + sunDir * (hThick * 0.60), ro, hMin, hThick, invScale, drift, thr);
                        od = (sd1 * 0.42 + sd2 * 0.58) * density * hThick * 0.92;
                    }
                    float beer = max(exp(-od * 1.65), 0.26 * exp(-od * 0.35));
                    float powder = 1.0 - exp(-dens * density * 3.4);
                    sunAtten = beer * mix(1.0, powder * 1.70, 0.45);
                }
                float3 amb = mix(float3(shadowColor.rgb), mix(float3(lightColor.rgb), float3(skyTop.rgb), 0.25), 0.18 + 0.68 * h);
                float3 direct = float3(lightColor.rgb) * mix(float3(1.0), float3(sunColor.rgb), 0.42) * (sunAtten * phase * 1.55);
                float3 stepCol = amb * (0.54 + 0.30 * (1.0 - sunAtten)) + direct;
                if (sky > 0.5) {
                    float distFade = exp(-max(t - 5.0, 0.0) * 0.06);
                    stepCol = mix(float3(skyHorizon.rgb), stepCol, distFade);
                }
                float stepTrans = exp(-dens * density * dt * 2.15);
                accum += trans * (1.0 - stepTrans) * stepCol;
                trans *= stepTrans;
            }
            t += dt;
            dt *= gStep;
        }
    }
    if (sky > 0.5) {
        float3 col = clamp(accum + trans * skyCol, 0.0, 1.0);
        return half4(half3(col), 1.0);
    }
    float ca = clamp(1.0 - trans, 0.0, 1.0);
    float3 col = clamp(accum, 0.0, ca);
    return half4(half3(col), half(ca));
}
)";

const char* const kVolumetricComposite = R"(
uniform shader image;
uniform shader clouds;
uniform float sky;
half4 main(float2 p) {
    half4 src = image.eval(p);
    if (src.a <= 0.0001) return half4(0.0);
    half4 cl = clouds.eval(p);
    if (sky > 0.5) return half4(cl.rgb * src.a, src.a);
    return half4(cl.rgb * src.a + src.rgb * (1.0 - cl.a), src.a);
}
)";

sk_sp<SkImageFilter> VolumetricCloudsFilter(const std::function<float(const char*, int, float)>& v, float seconds, const SkRect& area,
                                            const SkRect& bounds, sk_sp<SkImageFilter> input) {
    static const sk_sp<SkRuntimeEffect> cloudsEffect = Compiled(kVolumetricClouds);
    static const sk_sp<SkRuntimeEffect> mixEffect = Compiled(kVolumetricComposite);
    if (!cloudsEffect || !mixEffect) return input;
    const int res = std::clamp((int)std::lround(v("resolution", 0, 1)), 0, 2);
    const float down = res == 2 ? 4.0f : res == 1 ? 2.0f : 1.0f;
    const float s = 1.0f / down;
    const float w = std::max(area.width(), 1.0f), h = std::max(area.height(), 1.0f);
    const float az = v("sunAngle", 0, 30) * 0.01745329252f;
    const float el = std::clamp(v("sunElevation", 0, 28), 2.0f, 85.0f) * 0.01745329252f;
    const float cel = std::cos(el);
    const float skyOn = v("sky", 0, 1) > 0.5f ? 1.0f : 0.0f;
    SkRuntimeShaderBuilder cb(cloudsEffect);
    cb.uniform("size") = SkV2{std::max(w * s, 1.0f), std::max(h * s, 1.0f)};
    cb.uniform("time") = seconds;
    cb.uniform("coverage") = std::clamp(v("coverage", 0, 0.55f), 0.0f, 1.0f);
    cb.uniform("density") = std::clamp(v("density", 0, 1.2f), 0.0f, 4.0f);
    cb.uniform("height") = std::clamp(v("height", 0, 1.2f), 0.3f, 6.0f);
    cb.uniform("thickness") = std::clamp(v("thickness", 0, 1.6f), 0.2f, 5.0f);
    cb.uniform("scale") = std::clamp(v("scale", 0, 1.0f), 0.1f, 10.0f);
    cb.uniform("wind") = SkV2{v("wind", 0, 0.25f), v("wind", 1, 0.08f)};
    cb.uniform("evolution") = v("evolution", 0, 0.0f);
    cb.uniform("camPos") = SkV3{v("camera", 0, 0.0f), v("camera", 1, 0.0f), v("cameraZ", 0, 0.0f)};
    cb.uniform("camAngles") = SkV2{v("cameraYaw", 0, 0.0f) * 0.01745329252f, std::clamp(v("cameraTilt", 0, 30.0f), -80.0f, 80.0f) * 0.01745329252f};
    cb.uniform("sunDir") = SkV3{std::sin(az) * cel, std::sin(el), std::cos(az) * cel};
    cb.uniform("sunColor") = SkV4{std::clamp(v("sunColor", 1, 1.0f), 0.0f, 1.0f), std::clamp(v("sunColor", 2, 0.953f), 0.0f, 1.0f),
                                  std::clamp(v("sunColor", 3, 0.839f), 0.0f, 1.0f), std::clamp(v("sunColor", 0, 1.0f), 0.0f, 1.0f)};
    cb.uniform("lightColor") = SkV4{std::clamp(v("lightColor", 1, 1.0f), 0.0f, 1.0f), std::clamp(v("lightColor", 2, 1.0f), 0.0f, 1.0f),
                                    std::clamp(v("lightColor", 3, 1.0f), 0.0f, 1.0f), std::clamp(v("lightColor", 0, 1.0f), 0.0f, 1.0f)};
    cb.uniform("shadowColor") = SkV4{std::clamp(v("shadowColor", 1, 0.333f), 0.0f, 1.0f), std::clamp(v("shadowColor", 2, 0.420f), 0.0f, 1.0f),
                                     std::clamp(v("shadowColor", 3, 0.549f), 0.0f, 1.0f), std::clamp(v("shadowColor", 0, 1.0f), 0.0f, 1.0f)};
    cb.uniform("skyTop") = SkV4{std::clamp(v("skyTop", 1, 0.141f), 0.0f, 1.0f), std::clamp(v("skyTop", 2, 0.341f), 0.0f, 1.0f),
                                std::clamp(v("skyTop", 3, 0.651f), 0.0f, 1.0f), std::clamp(v("skyTop", 0, 1.0f), 0.0f, 1.0f)};
    cb.uniform("skyHorizon") = SkV4{std::clamp(v("skyHorizon", 1, 0.659f), 0.0f, 1.0f), std::clamp(v("skyHorizon", 2, 0.804f), 0.0f, 1.0f),
                                    std::clamp(v("skyHorizon", 3, 0.941f), 0.0f, 1.0f), std::clamp(v("skyHorizon", 0, 1.0f), 0.0f, 1.0f)};
    cb.uniform("sky") = skyOn;
    cb.uniform("seed") = v("seed", 0, 0.0f);
    cb.uniform("quality") = std::clamp(std::round(v("quality", 0, 1.0f)), 0.0f, 3.0f);
    sk_sp<SkShader> cloudShader = cb.makeShader();
    if (!cloudShader) return input;
    SkRect fullRect = bounds;
    if (!fullRect.isFinite() || fullRect.isEmpty()) fullRect = SkRect::MakeWH(w, h);
    sk_sp<SkImageFilter> cloudFilter;
    if (down > 1.0f) {
        const SkRect lowRect = SkRect::MakeLTRB(std::floor(fullRect.left() * s) - 1.0f, std::floor(fullRect.top() * s) - 1.0f,
                                                std::ceil(fullRect.right() * s) + 1.0f, std::ceil(fullRect.bottom() * s) + 1.0f);
        const SkSamplingOptions linear(SkFilterMode::kLinear);
        cloudFilter = SkImageFilters::MatrixTransform(
            SkMatrix::Scale(down, down), linear,
            SkImageFilters::Crop(lowRect, SkTileMode::kClamp, SkImageFilters::Shader(std::move(cloudShader))));
    } else {
        cloudFilter = SkImageFilters::Crop(fullRect, SkTileMode::kClamp, SkImageFilters::Shader(std::move(cloudShader)));
    }
    SkRuntimeShaderBuilder mb(mixEffect);
    mb.uniform("sky") = skyOn;
    std::string_view names[] = {"image", "clouds"};
    sk_sp<SkImageFilter> inputs[] = {std::move(input), std::move(cloudFilter)};
    return SkImageFilters::RuntimeShader(mb, 0.0f, names, inputs, 2);
}

sk_sp<SkImageFilter> BuiltInFilter(const std::string& id, const std::function<float(const char*, int, float)>& v,
                                   sk_sp<SkImageFilter> input, const SkRect& screen) {
    if (id == "absent.boxblur" || id == "absent.gaussianblur") {
        const float k = v("scale", 0, id == "absent.boxblur" ? 329 : 196);
        return BuiltInFilter("absent.blur", [&](const char* name, int i, float d) {
            return strcmp(name, "strength") ? v(name, i, d) : v(name, i, 0.15f) * k;
        }, std::move(input), screen);
    }
    if (id == "absent.blur") {
        float sigma = std::max(v("strength", 0, 10), 0.0f) / 3;
        const float shape = v("shape", 0, 0), iterations = std::clamp(v("iterations", 0, 3), 1.0f, 20.0f);
        if (shape > 0.5f && shape < 1.5f && v("style", 0, 0) > 0.5f) {
            const float n = std::clamp(std::floor(std::max(v("strength", 0, 10), 0.0f) / 3.75f + 0.001f), 1.0f, 500.0f);
            return TapPass(TapPass(input, 2 * n, -0.84375f * n, 0.84375f, {1, 0}, screen), 2 * n, 1.5f - 1.5f * n, 1.5f, {0, 1}, screen);
        }
        if (shape > 1.5f) {
            constexpr float baseVariance = 170, passVariance = 445, referencePasses = 5;
            sigma *= std::sqrt((baseVariance + passVariance / iterations) / (baseVariance + passVariance / referencePasses));
        }
        if (shape < 0.5f && v("style", 0, 0) > 0.5f) {
            const int passes = (int)std::lround(iterations);
            const float reach = std::min(std::max(v("strength", 0, 10), 0.0f) / passes, 128.0f * tZoom);
            if (!(reach > 0)) return input;
            for (int i = 0; i < passes; i++) input = BoxPass(BoxPass(input, reach, {1, 0}, {-0.5f * tZoom, 0}), reach, {0, 1}, {0, -0.5f * tZoom});
            return input;
        }
        if (shape > 0.5f && (shape < 1.5f || iterations <= 1.0f)) {
            const float reach = std::min(shape > 1.5f ? sigma * std::sqrt(3.0f) : sigma, 128.0f * tZoom);
            return reach > 0 ? BoxPass(BoxPass(input, reach, {1, 0}, {-0.5f * tZoom, 0}), reach, {0, 1}, {0, 0.5f * tZoom}) : input;
        }
        return sigma > 0 ? SkImageFilters::Blur(sigma, sigma, SkTileMode::kDecal, input) : input;
    }
    const float length = std::max(v("length", 0, 40), 0.0f), angle = v("angle", 0, 0);
    if (!(length > 0) || !std::isfinite(angle)) return input;
    const SkSamplingOptions linear(SkFilterMode::kLinear);
    auto turned = SkImageFilters::MatrixTransform(SkMatrix::RotateDeg(-angle), linear, input);
    auto blurred = SkImageFilters::Blur(length * 0.3f, 0, SkTileMode::kDecal, turned);
    return SkImageFilters::MatrixTransform(SkMatrix::RotateDeg(angle), linear, blurred);
}

const int kDiffuse = 12, kMethods = 23, kExact = 4, kMaxColors = 512;

thread_local Upload tUpload;
thread_local float tPixel = 1, tOuter = 0, tEffectScale = 1, tZoomNext = 0;
thread_local SkRect tVisible = SkRect::MakeEmpty();
thread_local bool tNearFrame = false;
thread_local bool tDeep = false;

sk_sp<SkImage> OnGpu(const sk_sp<SkImage>& image) {
    return image && tUpload ? tUpload(image) : image;
}

sk_sp<SkImage> Rgba(int w, int h, const void* pixels, SkAlphaType alpha, sk_sp<SkColorSpace> space = nullptr) {
    const SkImageInfo info = SkImageInfo::Make(w, h, kRGBA_8888_SkColorType, alpha, std::move(space));
    return SkImages::RasterFromData(info, SkData::MakeWithCopy(pixels, (size_t)w * h * 4), (size_t)w * 4);
}

sk_sp<SkImage> Owned(std::vector<uint8_t>&& pixels, int w, int h) {
    auto* held = new std::vector<uint8_t>(std::move(pixels));
    sk_sp<SkData> data = SkData::MakeWithProc(held->data(), held->size(), [](const void*, void* context) { delete static_cast<std::vector<uint8_t>*>(context); }, held);
    const SkImageInfo info = SkImageInfo::Make(w, h, kRGBA_8888_SkColorType, kUnpremul_SkAlphaType, SkColorSpace::MakeSRGB());
    return SkImages::RasterFromData(info, std::move(data), (size_t)w * 4);
}

int Gap(uint32_t c, int r, int g, int b) {
    const int dr = (int)(c >> 16 & 255) - r, dg = (int)(c >> 8 & 255) - g, db = (int)(c & 255) - b;
    return dr * dr + dg * dg + db * db;
}

uint32_t Closest(const std::vector<uint32_t>& colors, int r, int g, int b, uint32_t* second = nullptr) {
    int best = INT_MAX, next = INT_MAX;
    uint32_t out = 0, after = 0;
    for (uint32_t c : colors) {
        const int d = Gap(c, r, g, b);
        if (d < best) next = best, after = out, best = d, out = c;
        else if (d < next) next = d, after = c;
    }
    if (second) *second = next == INT_MAX ? out : after;
    return out;
}

}

bool TilesEffect(const std::string& id) { return TilesLayer(id); }

bool SpreadsFromMiddle(const Layer& layer, float t) {
    return std::any_of(layer.effects.begin(), layer.effects.end(), [&](const LayerEffect& e) {
        if (e.hidden || e.id == "absent.motionblur" || e.id == "absent.shutterblur") return false;
        return WrapsLayer(e.id) || e.id == "absent.videofeedback" || e.id == "absent.scatterfield" || e.id == "absent.repeatalongpath" || !Zooms(e, t, nullptr);
    });
}

Behind ShownBehind(const Layer& layer, float t) {
    const bool plain = (layer.text || layer.kind == "shape") && layer.fillType != "media", lifted = layer.effect(kLift);
    bool read = false, stays = true;
    for (const LayerEffect& e : layer.effects) {
        if (e.hidden || MotionEffect(e.id)) continue;
        if (!lifted && (e.id == bones::kId || scenes3d::IsEffect(e.id) || pieces3d::IsEffect(e.id))) return Behind::kMixed;
        const bool own = e.id == "absent.difference" || e.id == "absent.differencematte" || e.id == "absent.displacementmap" || (e.id == kLift && e.value("mix", t, 0) > 0);
        if (own || e.id == kLift || e.id == "absent.glass" || e.id == "absent.liquidglass" || e.id == "absent.ominoglass" || e.id == "absent.magnifybackground" || e.id == "absent.maskblur") {
            read = true;
            stays = stays && (plain || !own);
        } else if (e.id == "absent.glow" || e.id == "absent.polardisplacement" || (read && !PreservesAlphaId(e.id) && e.id != "absent.gaussianblur" && e.id != "absent.boxblur" && e.id != "absent.invert")) {
            stays = false;
        }
    }
    return stays ? Behind::kStays : Behind::kMoves;
}

struct Palette {
    std::vector<uint32_t> colors;
    float spread = 1;
    mutable std::once_flag built;
    mutable std::vector<uint32_t> table;
    mutable sk_sp<SkImage> lut;

    void build() const;
    sk_sp<SkImage> image() const {
        build();
        return lut;
    }
    uint32_t nearest(int r, int g, int b) const {
        if (colors.size() <= (size_t)kExact) return Closest(colors, r, g, b);
        build();
        const auto level = [](int v) { return (v * 31 + 127) / 255; };
        const size_t at = 2 * (size_t)((level(b) * 32 + level(g)) * 32 + level(r));
        return Gap(table[at], r, g, b) <= Gap(table[at + 1], r, g, b) ? table[at] : table[at + 1];
    }
};

void Palette::build() const {
    std::call_once(built, [this] {
        table.resize(2 * 32 * 32 * 32);
        std::vector<uint32_t> pixels(256 * 128);
        for (int b = 0; b < 32; b++) {
            for (int g = 0; g < 32; g++) {
                for (int r = 0; r < 32; r++) {
                    uint32_t second = 0;
                    const uint32_t c = Closest(colors, (r * 255 + 15) / 31, (g * 255 + 15) / 31, (b * 255 + 15) / 31, &second);
                    table[2 * ((b * 32 + g) * 32 + r)] = c;
                    table[2 * ((b * 32 + g) * 32 + r) + 1] = second;
                    pixels[(b / 8 * 32 + g) * 256 + b % 8 * 32 + r] = 0xff000000u | (c >> 16 & 0xff) | (c & 0xff00) | (c & 0xff) << 16;
                }
            }
        }
        lut = Rgba(256, 128, pixels.data(), kOpaque_SkAlphaType);
    });
}

namespace {

std::vector<uint32_t> ParseColors(const std::string& text) {
    std::vector<uint32_t> out;
    uint32_t v = 0;
    int digits = 0;
    const auto end = [&] {
        if (digits == 6 && out.size() < (size_t)kMaxColors && std::find(out.begin(), out.end(), v) == out.end()) out.push_back(v);
        v = 0, digits = 0;
    };
    for (char c : text) {
        const int h = c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : c >= 'A' && c <= 'F' ? c - 'A' + 10 : -1;
        if (h < 0) end();
        else if (++digits <= 6) v = v * 16 + (uint32_t)h;
    }
    end();
    return out;
}

std::shared_ptr<const Palette> MakePalette(std::vector<uint32_t> colors) {
    auto p = std::make_shared<Palette>();
    p->colors = std::move(colors);
    std::vector<int> gaps;
    for (size_t i = 0; i < p->colors.size(); i++) {
        int gap = 255;
        for (size_t j = 0; j < p->colors.size(); j++) {
            if (i == j) continue;
            const uint32_t a = p->colors[i], b = p->colors[j];
            gap = std::min(gap, std::max({std::abs((int)(a >> 16 & 255) - (int)(b >> 16 & 255)), std::abs((int)(a >> 8 & 255) - (int)(b >> 8 & 255)),
                                          std::abs((int)(a & 255) - (int)(b & 255))}));
        }
        gaps.push_back(gap);
    }
    std::nth_element(gaps.begin(), gaps.begin() + gaps.size() / 2, gaps.end());
    p->spread = std::clamp(gaps[gaps.size() / 2] / 255.0f, 1 / 255.0f, 1.0f);
    return p;
}

static std::mutex& PaletteLock() {
    static std::mutex lock;
    return lock;
}

static std::map<std::vector<uint32_t>, std::shared_ptr<const Palette>>& PaletteCache() {
    static std::map<std::vector<uint32_t>, std::shared_ptr<const Palette>> made;
    return made;
}

std::shared_ptr<const Palette> PaletteFor(std::vector<uint32_t> colors) {
    if (colors.empty()) colors = {0x000000, 0xffffff};
    std::lock_guard<std::mutex> hold(PaletteLock());
    auto& made = PaletteCache();
    if (auto found = made.find(colors); found != made.end()) return found->second;
    if (made.size() >= 24) made.clear();
    auto p = MakePalette(colors);
    made[std::move(colors)] = p;
    return p;
}

struct GlyphAtlas {
    sk_sp<SkImage> image;
    int count = 0, columns = 1;
    float width = 1, height = 1;
};

static std::mutex& AtlasLock() {
    static std::mutex lock;
    return lock;
}

static std::map<std::string, std::shared_ptr<const GlyphAtlas>>& AtlasCache() {
    static std::map<std::string, std::shared_ptr<const GlyphAtlas>> made;
    return made;
}

std::shared_ptr<const GlyphAtlas> AtlasFor(const std::string& characters, float cell) {
    static const int ladder[] = {4, 5, 6, 7, 8, 9, 10, 11, 12, 14, 16, 18, 20, 22, 24, 28, 32, 36, 40, 44, 48, 56, 64, 72, 80, 96, 112, 128};
    const int wanted = std::clamp((int)std::lround(std::isfinite(cell) ? cell : 12.0f), 4, 128);
    const int w = *std::lower_bound(std::begin(ladder), std::end(ladder), wanted), h = (int)std::lround(w * 1.6f);
    const std::string key = std::to_string(w) + "\n" + characters;
    {
        std::lock_guard<std::mutex> hold(AtlasLock());
        auto& made = AtlasCache();
        if (auto found = made.find(key); found != made.end()) return found->second;
    }
    std::vector<uint32_t> ramp;
    for (uint32_t c : textanim::CodePoints(characters)) {
        if (c >= 32 && c != 0x7F && ramp.size() < 256 && std::find(ramp.begin(), ramp.end(), c) == ramp.end()) ramp.push_back(c);
    }
    if (ramp.empty()) ramp = {' ', '.', ':', '-', '=', '+', '*', '#', '%', '@'};
    SkFont base(MonoFace('M'), 100);
    base.setEdging(SkFont::Edging::kAntiAlias);
    SkFontMetrics m;
    base.getMetrics(&m);
    const SkGlyphID em = base.unicharToGlyph('M');
    SkScalar advance = 0;
    base.getWidths({&em, 1}, {&advance, 1});
    base.setSize(98 * std::min(w / std::max(advance, 1.0f), h / std::max(m.fDescent - m.fAscent, 1.0f)));
    base.getMetrics(&m);
    const float baseline = (h - (m.fDescent - m.fAscent)) / 2 - m.fAscent;
    const auto draw = [&](SkCanvas* c, uint32_t ch, float x, float y) {
        SkFont font = base;
        font.setTypeface(MonoFace((int32_t)ch));
        const SkGlyphID g = font.unicharToGlyph((SkUnichar)ch);
        SkPaint paint;
        paint.setColor(SK_ColorWHITE);
        paint.setAntiAlias(true);
        c->save();
        c->translate(x, y);
        if (ch >= 0x2580 && ch <= 0x259F) {
            SkRect box;
            font.getBounds({&g, 1}, {&box, 1}, nullptr);
            if (!box.isEmpty()) c->concat(SkMatrix::RectToRect(box, SkRect::MakeIWH(w, h), SkMatrix::kFill_ScaleToFit));
            const SkPoint at = {0, 0};
            c->drawGlyphs({&g, 1}, {&at, 1}, {0, 0}, font, paint);
        } else {
            SkScalar a = 0;
            font.getWidths({&g, 1}, {&a, 1});
            const SkPoint at = {(w - a) / 2, baseline};
            c->drawGlyphs({&g, 1}, {&at, 1}, {0, 0}, font, paint);
        }
        c->restore();
    };
    std::vector<std::pair<double, uint32_t>> order;
    sk_sp<SkSurface> one = SkSurfaces::Raster(SkImageInfo::MakeA8(w, h));
    if (!one) return nullptr;
    SkPixmap pixels;
    for (uint32_t ch : ramp) {
        one->getCanvas()->clear(SK_ColorTRANSPARENT);
        draw(one->getCanvas(), ch, 0, 0);
        double sum = 0;
        if (one->peekPixels(&pixels)) {
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) sum += *pixels.addr8(x, y);
        }
        order.push_back({sum, ch});
    }
    std::stable_sort(order.begin(), order.end(), [](const auto& a, const auto& b) { return a.first < b.first; });
    for (uint32_t ch : {(uint32_t)'|', (uint32_t)'-', (uint32_t)'/', (uint32_t)'\\'}) order.push_back({0, ch});
    auto atlas = std::make_shared<GlyphAtlas>();
    atlas->count = (int)ramp.size();
    atlas->columns = std::min(16, (int)order.size());
    atlas->width = (float)w;
    atlas->height = (float)h;
    const int rows = ((int)order.size() + atlas->columns - 1) / atlas->columns;
    sk_sp<SkSurface> sheet = SkSurfaces::Raster(SkImageInfo::MakeN32Premul(atlas->columns * w, rows * h));
    if (!sheet) return nullptr;
    sheet->getCanvas()->clear(SK_ColorTRANSPARENT);
    for (size_t i = 0; i < order.size(); i++) draw(sheet->getCanvas(), order[i].second, (float)(i % atlas->columns * w), (float)(i / atlas->columns * h));
    atlas->image = sheet->makeImageSnapshot();
    std::lock_guard<std::mutex> hold(AtlasLock());
    auto& made = AtlasCache();
    if (made.size() >= 48) made.clear();
    made[key] = atlas;
    return atlas;
}

std::string Characters(const LayerEffect& e, const std::map<std::string, Anim>* defaults, const std::map<std::string, std::string>& texts, float t) {
    static const char* const sets[] = {
        " !\"#$%&'()*+,-./0123456789:;<=>?@ABCDEFGHIJKLMNOPQRSTUVWXYZ[\\]^_`abcdefghijklmnopqrstuvwxyz{|}~",
        " .:-=+*#%@", " \u2591\u2592\u2593\u2588", " 01"};
    const int set = std::clamp((int)std::lround(Value(e, defaults, "charset", 0, t, 0)), 0, 4);
    if (set < 4) return sets[set];
    const Property* p = e.prop("characters");
    const auto fallback = texts.find("characters");
    return p ? p->text : fallback == texts.end() ? std::string() : fallback->second;
}

int BayerRank(int x, int y, int n) {
    if (n == 1) return 0;
    const int h = n / 2, base[4] = {0, 2, 3, 1};
    return 4 * BayerRank(x % h, y % h, h) + base[(y / h) % 2 * 2 + (x / h) % 2];
}

std::vector<uint8_t> Ranked(int w, int h, const std::vector<float>& key) {
    std::vector<int> order(w * h);
    for (int i = 0; i < w * h; i++) order[i] = i;
    std::stable_sort(order.begin(), order.end(), [&](int a, int b) { return key[a] < key[b]; });
    std::vector<uint8_t> out(w * h);
    for (int r = 0; r < w * h; r++) out[order[r]] = (uint8_t)std::lround((r + 0.5f) / (w * h) * 255);
    return out;
}

sk_sp<SkImage> MatrixFor(int method) {
    static std::mutex lock;
    static std::array<sk_sp<SkImage>, kMethods> made;
    method = std::clamp(method, 0, kMethods - 1);
    std::lock_guard<std::mutex> hold(lock);
    if (made[method]) return made[method];
    int w = 1, h = 1;
    std::vector<float> key = {0};
    const auto grid = [&](int gw, int gh, const std::function<float(int, int)>& f) {
        w = gw, h = gh, key.assign(gw * gh, 0);
        for (int y = 0; y < gh; y++) for (int x = 0; x < gw; x++) key[y * gw + x] = f(x, y);
    };
    const int lines[4] = {2, 0, 1, 3}, spread[4] = {0, 2, 1, 3};
    switch (method) {
        case 3: grid(2, 2, [](int x, int y) { return (float)BayerRank(x, y, 2); }); break;
        case 4: grid(3, 3, [](int x, int y) { const int m[9] = {2, 6, 3, 5, 0, 8, 1, 7, 4}; return (float)m[y * 3 + x]; }); break;
        case 5: grid(4, 4, [](int x, int y) { return (float)BayerRank(x, y, 4); }); break;
        case 7: grid(4, 4, [](int x, int y) { return std::hypot(x - 1.5f, y - 1.5f) + std::atan2(y - 1.5f, x - 1.5f) * 0.001f; }); break;
        case 8: grid(8, 8, [](int x, int y) { return std::hypot(x - 3.5f, y - 3.5f) + std::atan2(y - 3.5f, x - 3.5f) * 0.001f; }); break;
        case 9: grid(4, 4, [&](int x, int y) { return (float)(lines[y] * 4 + spread[x]); }); break;
        case 10: grid(4, 4, [&](int x, int y) { return (float)(lines[x] * 4 + spread[y]); }); break;
        case 11: grid(4, 4, [&](int x, int y) { return (float)(lines[(x + y) % 4] * 4 + spread[x]); }); break;
        default: if (method >= 5) grid(8, 8, [](int x, int y) { return (float)BayerRank(x, y, 8); }); break;
    }
    const std::vector<uint8_t> ranks = method < 2 ? std::vector<uint8_t>{128} : method == 2 ? std::vector<uint8_t>{64, 191, 191, 64} : Ranked(w, h, key);
    if (method == 2) w = h = 2;
    std::vector<uint32_t> pixels(w * h);
    for (int i = 0; i < w * h; i++) pixels[i] = 0xff000000u | ranks[i] * 0x010101u;
    made[method] = Rgba(w, h, pixels.data(), kOpaque_SkAlphaType);
    return made[method];
}

struct Tap { int dx, dy, weight; };
struct Kernel { int divisor; std::vector<Tap> taps; };

const Kernel& KernelFor(int method) {
    static const std::vector<Kernel> kernels = {
        {16, {{1, 0, 7}, {-1, 1, 3}, {0, 1, 5}, {1, 1, 1}}},
        {8, {{1, 0, 3}, {0, 1, 3}, {1, 1, 2}}},
        {4, {{1, 0, 2}, {-1, 1, 1}, {0, 1, 1}}},
        {16, {{1, 0, 7}, {-2, 1, 1}, {-1, 1, 3}, {0, 1, 5}}},
        {16, {{1, 0, 8}, {-3, 1, 1}, {-2, 1, 1}, {-1, 1, 2}, {0, 1, 4}}},
        {48, {{1, 0, 7}, {2, 0, 5}, {-2, 1, 3}, {-1, 1, 5}, {0, 1, 7}, {1, 1, 5}, {2, 1, 3}, {-2, 2, 1}, {-1, 2, 3}, {0, 2, 5}, {1, 2, 3}, {2, 2, 1}}},
        {42, {{1, 0, 8}, {2, 0, 4}, {-2, 1, 2}, {-1, 1, 4}, {0, 1, 8}, {1, 1, 4}, {2, 1, 2}, {-2, 2, 1}, {-1, 2, 2}, {0, 2, 4}, {1, 2, 2}, {2, 2, 1}}},
        {32, {{1, 0, 8}, {2, 0, 4}, {-2, 1, 2}, {-1, 1, 4}, {0, 1, 8}, {1, 1, 4}, {2, 1, 2}}},
        {32, {{1, 0, 5}, {2, 0, 3}, {-2, 1, 2}, {-1, 1, 4}, {0, 1, 5}, {1, 1, 4}, {2, 1, 2}, {-1, 2, 2}, {0, 2, 3}, {1, 2, 2}}},
        {16, {{1, 0, 4}, {2, 0, 3}, {-2, 1, 1}, {-1, 1, 2}, {0, 1, 3}, {1, 1, 2}, {2, 1, 1}}},
        {8, {{1, 0, 1}, {2, 0, 1}, {-1, 1, 1}, {0, 1, 1}, {1, 1, 1}, {0, 2, 1}}},
    };
    return kernels[std::clamp(method - kDiffuse, 0, (int)kernels.size() - 1)];
}

uint16_t PixelSortKey(int r, int g, int b, int sortBy) {
    if (sortBy == 0) return (uint16_t)(((uint32_t)(54 * r + 183 * g + 19 * b) * 65535u + 32640u) / 65280u);
    if (sortBy == 3) return (uint16_t)(r * 257u);
    if (sortBy == 4) return (uint16_t)(g * 257u);
    if (sortBy == 5) return (uint16_t)(b * 257u);
    const int mx = std::max({r, g, b}), mn = std::min({r, g, b}), d = mx - mn;
    if (sortBy == 2) return mx == 0 ? 0 : (uint16_t)(((uint32_t)d * 65535u + (uint32_t)(mx / 2)) / (uint32_t)mx);
    if (d == 0) return 0;
    float h;
    if (mx == r) h = (float)(g - b) / d + (g < b ? 6.0f : 0.0f);
    else if (mx == g) h = (float)(b - r) / d + 2.0f;
    else h = (float)(r - g) / d + 4.0f;
    return (uint16_t)std::clamp((int)std::lround(h * (65535.0f / 6.0f)), 0, 65535);
}

float RowJitterHash(int line, float seed) {
    uint64_t x = (uint64_t)(uint32_t)line ^ ((uint64_t)(uint32_t)std::lround(seed * 1000.0f) * 0x9e3779b97f4a7c15ull);
    x += 0x9e3779b97f4a7c15ull;
    x = (x ^ (x >> 30)) * 0xbf58476d1ce4e5b9ull;
    x = (x ^ (x >> 27)) * 0x94d049bb133111ebull;
    x ^= x >> 31;
    return (float)((x >> 40) & 0xffffffu) / 16777215.0f - 0.5f;
}

void SortSpan(uint64_t* a, uint64_t* tmp, int n) {
    if (n <= 1) return;
    if (n <= 48) {
        for (int i = 1; i < n; i++) {
            const uint64_t v = a[i];
            const uint64_t k = v >> 32;
            int j = i - 1;
            while (j >= 0 && (a[j] >> 32) > k) {
                a[j + 1] = a[j];
                j--;
            }
            a[j + 1] = v;
        }
        return;
    }
    uint32_t c0[256] = {}, c1[256] = {};
    for (int i = 0; i < n; i++) {
        const uint32_t k = (uint32_t)(a[i] >> 32);
        c0[k & 255u]++;
        c1[(k >> 8) & 255u]++;
    }
    uint32_t s0 = 0, s1 = 0;
    for (int i = 0; i < 256; i++) {
        const uint32_t t0 = c0[i]; c0[i] = s0; s0 += t0;
        const uint32_t t1 = c1[i]; c1[i] = s1; s1 += t1;
    }
    for (int i = 0; i < n; i++) {
        const uint32_t k = (uint32_t)(a[i] >> 32);
        tmp[c0[k & 255u]++] = a[i];
    }
    for (int i = 0; i < n; i++) {
        const uint32_t k = (uint32_t)(tmp[i] >> 32);
        a[c1[(k >> 8) & 255u]++] = tmp[i];
    }
}

void PixelSort(std::vector<uint8_t>* rgba, int w, int h, bool vertical, int sortBy, bool descending, float lower, float upper,
               bool outside, int maxSpan, float jitter, float amount, bool showMask, float seed) {
    if (w <= 0 || h <= 0) return;
    if (!showMask && amount <= 0.0001f) return;
    const int lines = vertical ? w : h;
    const int len = vertical ? h : w;
    const int spanCap = std::clamp(maxSpan, 2, std::max(len, 2));
    const bool blend = !showMask && amount < 0.9999f;
    std::vector<uint32_t> linePx((size_t)len);
    std::vector<uint16_t> keys((size_t)len);
    std::vector<uint8_t> masked((size_t)len);
    std::vector<uint64_t> span((size_t)len), tmp((size_t)len);
    uint8_t* data = rgba->data();
    for (int l = 0; l < lines; l++) {
        const float j = jitter > 0.0f ? RowJitterHash(l, seed) * jitter : 0.0f;
        const float loF = std::clamp(lower + j, 0.0f, 1.0f);
        const float hiF = std::clamp(upper + j, 0.0f, 1.0f);
        const uint16_t kLo = (uint16_t)std::lround(std::min(loF, hiF) * 65535.0f);
        const uint16_t kHi = (uint16_t)std::lround(std::max(loF, hiF) * 65535.0f);
        for (int i = 0; i < len; i++) {
            const size_t off = (vertical ? (size_t)i * w + l : (size_t)l * w + i) * 4;
            uint32_t px;
            std::memcpy(&px, data + off, 4);
            linePx[i] = px;
            const int a = data[off + 3];
            if (a == 0) {
                keys[i] = 0;
                masked[i] = 0;
            } else {
                const uint16_t k = PixelSortKey(data[off], data[off + 1], data[off + 2], sortBy);
                keys[i] = k;
                const bool in = k >= kLo && k <= kHi;
                masked[i] = (outside ? !in : in) ? 1 : 0;
            }
        }
        if (showMask) {
            for (int i = 0; i < len; i++) {
                const size_t off = (vertical ? (size_t)i * w + l : (size_t)l * w + i) * 4;
                const uint8_t v = masked[i] ? 255 : 0;
                data[off] = v; data[off + 1] = v; data[off + 2] = v;
            }
            continue;
        }
        int i = 0;
        while (i < len) {
            if (!masked[i]) { i++; continue; }
            int end = i + 1;
            while (end < len && masked[end] && end - i < spanCap) end++;
            const int n = end - i;
            if (n > 1) {
                for (int m = 0; m < n; m++) {
                    const uint32_t k = descending ? (65535u - keys[i + m]) : keys[i + m];
                    span[m] = ((uint64_t)k << 32) | (uint64_t)linePx[i + m];
                }
                SortSpan(span.data(), tmp.data(), n);
                for (int m = 0; m < n; m++) {
                    const size_t off = (vertical ? (size_t)(i + m) * w + l : (size_t)l * w + (i + m)) * 4;
                    const uint32_t spx = (uint32_t)(span[m] & 0xffffffffu);
                    if (!blend) {
                        std::memcpy(data + off, &spx, 4);
                    } else {
                        uint8_t sb[4];
                        std::memcpy(sb, &spx, 4);
                        for (int c = 0; c < 4; c++) data[off + c] = (uint8_t)(data[off + c] + (sb[c] - data[off + c]) * amount + 0.5f);
                    }
                }
            }
            i = end;
        }
    }
}

void Diffuse(std::vector<uint8_t>* rgba, int w, int h, const Palette& palette, int method, float strength, float amount) {
    const Kernel& kernel = KernelFor(method);
    struct Share { int dx, dy; float k; };
    std::vector<Share> shares;
    for (const Tap& tap : kernel.taps) shares.push_back({tap.dx, tap.dy, strength * tap.weight / kernel.divisor});
    const bool whole = amount >= 1;
    std::vector<float> error((size_t)3 * w * 3, 0.0f);
    for (int y = 0; y < h; y++) {
        float* rows[3] = {&error[(size_t)(y % 3) * w * 3], &error[(size_t)((y + 1) % 3) * w * 3], &error[(size_t)((y + 2) % 3) * w * 3]};
        std::fill(rows[2], rows[2] + (size_t)w * 3, 0.0f);
        for (int x = 0; x < w; x++) {
            uint8_t* px = rgba->data() + ((size_t)y * w + x) * 4;
            if (px[3] == 0) continue;
            float v[3], e[3];
            for (int c = 0; c < 3; c++) v[c] = std::clamp(px[c] + rows[0][x * 3 + c], 0.0f, 255.0f);
            const uint32_t q = palette.nearest((int)(v[0] + 0.5f), (int)(v[1] + 0.5f), (int)(v[2] + 0.5f));
            const int out[3] = {(int)(q >> 16 & 255), (int)(q >> 8 & 255), (int)(q & 255)};
            for (int c = 0; c < 3; c++) {
                e[c] = v[c] - out[c];
                px[c] = whole ? (uint8_t)out[c] : (uint8_t)(px[c] + (out[c] - px[c]) * amount + 0.5f);
            }
            for (const Share& share : shares) {
                const int nx = x + share.dx;
                if (nx < 0 || nx >= w || y + share.dy >= h) continue;
                float* to = rows[share.dy] + nx * 3;
                to[0] += e[0] * share.k, to[1] += e[1] * share.k, to[2] += e[2] * share.k;
            }
        }
    }
}

}

EffectRuntime::~EffectRuntime() { SetAudioRead(nullptr); }

void EffectRuntime::audioTime(double ms) {
    fAudioTime = ms;
    if (!fAudioRead) fAudioRead = [this](const LayerEffect& e, float t, int band) { return audioAt(e, t)[band]; };
    SetAudioRead(&fAudioRead);
}

void EffectRuntime::setAudio(int64_t source, std::vector<uint8_t> data) {
    if (data.empty()) {
        fAudio.clear();
    } else {
        size_t total = data.size();
        for (const auto& track : fAudio) total += track.second.size();
        if (fAudio.size() >= 128 || total > 16 * 1024 * 1024 || data.size() % 36) return;
        fAudio[std::to_string(source)] = std::move(data);
    }
    forgetHeld();
}

std::array<float, 36> EffectRuntime::audioAt(const LayerEffect& e, float t) const {
    std::array<float, 36> values{};
    const auto* source = e.prop("audioSource");
    const auto found = fAudio.find(source && source->type == "string" && !source->text.empty() ? source->text : "0");
    if (found == fAudio.end() || !std::isfinite(fAudioTime) || fAudioTime < 0) return values;
    const auto& data = found->second;
    const int frames = (int)(data.size() / values.size());
    const double at = fAudioTime / 10;
    if (at >= frames) return values;
    const int frame = (int)at;
    const bool react = e.id == "absent.audioreact";
    const float smooth = e.id == "absent.audiospectrum" ? e.value("smoothing", t, 80) : 0;
    const auto ms = [](float value) { return std::isfinite(value) ? std::clamp(value, 0.f, 1000.f) : 0.f; };
    const float attack = ms(react ? e.value("attack", t, 15) : smooth * 0.25f);
    const float release = ms(react ? e.value("release", t, 150) : smooth);
    const float up = attack > 0 ? 1 - std::exp(-10 / attack) : 1;
    const float down = release > 0 ? 1 - std::exp(-10 / release) : 1;
    const int start = std::max(0, frame - (int)std::ceil(0.6f * std::max(attack, release)));
    for (int i = start; i <= std::min(frame + 1, frames - 1); ++i) {
        const float weight = i > frame ? (float)(at - frame) : 1.f;
        for (int j = 0; j < (react ? 4 : 36); ++j) {
            const float delta = data[i * 36 + j] / 255.f - values[j];
            values[j] += delta * (delta > 0 ? up : down) * weight;
        }
    }
    return values;
}

std::mutex gPictureLock;
std::map<std::string, sk_sp<SkData>> gPictures;

void SetEffectPicture(const std::string& name, const void* png, size_t size) {
    sk_sp<SkData> data = SkData::MakeWithCopy(png, size);
    std::lock_guard<std::mutex> lock(gPictureLock);
    gPictures[name] = std::move(data);
}

static sk_sp<SkData> EffectPicture(const char* name) {
    std::lock_guard<std::mutex> lock(gPictureLock);
    const auto found = gPictures.find(name);
    return found == gPictures.end() ? nullptr : found->second;
}

static sk_sp<SkData> FromBase64(const char* text) {
    size_t size = 0;
    if (SkBase64::Decode(text, std::strlen(text), nullptr, &size) != SkBase64::kNoError) return nullptr;
    sk_sp<SkData> data = SkData::MakeUninitialized(size);
    if (SkBase64::Decode(text, std::strlen(text), data->writable_data(), &size) != SkBase64::kNoError) return nullptr;
    return SkData::MakeSubset(data.get(), 0, size);
}

static void Unpack(std::map<std::string, sk_sp<SkImage>>& images) {
    std::vector<std::future<void>> work;
    for (auto& [name, image] : images) {
        if (!image->isLazyGenerated()) continue;
        work.push_back(std::async(std::launch::async, [&image = image] { if (sk_sp<SkImage> raster = image->makeRasterImage()) image = std::move(raster); }));
    }
}

std::string EffectRuntime::load(const std::string& xml) {
    std::string error;
    auto root = ParseXml(xml, &error);
    if (!root || root->name != "effect" || !root->attr("id")) return "shader error: bad definition " + error;
    Definition d;
    for (const auto& c : root->children) {
        if (c->name != "param" || !c->attr("name")) continue;
        d.defaults[c->attr("name")] = ParseAnimNode(c.get());
        if (c->attr("value")) d.texts[c->attr("name")] = c->attr("value");
    }
    const std::string id = root->attr("id");
    const bool added = id.compare(0, 5, "user.") == 0;
    const char* remove = root->attr("remove");
    if (added && remove && std::string(remove) == "true") {
        fDefinitions.erase(id);
        NoteOrientedEffect(id, false);
        return "ok";
    }
    const char* sksl = root->attr("sksl");
    if (!sksl || !*sksl) {
        if (!BuiltIn(id) && !pieces3d::IsEffect(id) && !scenes3d::IsEffect(id) && id != bones::kId && !MotionEffect(id) && !RepeatEffect(id) && !CopiesEffect(id) && !TextEffect(id) && !DrawingEffect(id) && !ParticleEffect(id) && !ParticularEffect(id)) return "shader error: no shader and no built-in called " + id;
        d.backdrop = id == "absent.glow";
        d.timed = id == "absent.volumetricclouds";
        if (pieces3d::IsEffect(id) || scenes3d::IsEffect(id)) NoteOrientedEffect(id);
    } else {
        d.shrinks = added;
        const auto compile = [added, &d](const char* text, sk_sp<SkRuntimeEffect>* out) {
            auto result = SkRuntimeEffect::MakeForShader(SkString(text));
            if (!result.effect && std::strstr(text, "sample")) {
                static const std::regex oldSample(R"(\bsample\s{0,64}\(\s{0,64}([A-Za-z_]\w{0,63})\s{0,64},)");
                auto modern = SkRuntimeEffect::MakeForShader(SkString(std::regex_replace(std::string(text), oldSample, "$1.eval(").c_str()));
                if (modern.effect) result = std::move(modern);
            }
            if (added && result.effect && ShaderSteps(*result.effect).most > kMostShaderSteps) return std::string("shader error: the functions call each other too often");
            sk_sp<SkRuntimeEffect> small = d.shrinks && result.effect ? Shrinkable(*result.effect, d.images) : nullptr;
            d.shrinks = small != nullptr;
            *out = FreeNames(small ? std::move(small) : result.effect, [](SkString code) { return SkRuntimeEffect::MakeForShader(std::move(code)); });
            const std::string error = result.errorText.c_str();
            return result.effect ? std::string() : "shader error: " + error.substr(0, error.find('\n')) + "\n" + error;
        };
        std::vector<std::string> inputs = {"image", "backdrop"};
        const auto reads = [&](const SkRuntimeEffect& shader) {
            for (const auto& child : shader.children()) {
                const std::string name(child.name);
                if (child.type != SkRuntimeEffect::ChildType::kShader || (!d.images.count(name) && std::find(inputs.begin(), inputs.end(), name) == inputs.end())) return false;
            }
            return true;
        };
        const auto fresh = [&](const char* s) {
            return s && std::isalpha((unsigned char)*s) && std::strlen(s) <= 32 &&
                   std::all_of(s, s + std::strlen(s), [](char c) { return std::isalnum((unsigned char)c) || c == '_'; }) &&
                   !d.images.count(s) && std::find(inputs.begin(), inputs.end(), s) == inputs.end();
        };
        for (const auto& c : root->children) {
            if (c->name != "image") continue;
            const char* name = c->attr("name");
            const char* png = c->attr("png");
            const char* file = c->attr("file");
            if (!fresh(name) || (!png && !file) || d.images.size() >= 8) return "shader error: bad image";
            sk_sp<SkData> data = file ? EffectPicture(file) : FromBase64(png);
            sk_sp<SkImage> image = data ? SkImages::DeferredFromEncodedData(std::move(data)) : nullptr;
            if (image && !file && image->width() <= 1024 && image->height() <= 1024) image = image->makeRasterImage();
            if (!image || image->width() > 1024 || image->height() > 1024) return "shader error: bad image " + std::string(name);
            d.images[name] = std::move(image);
        }
        if (added) {
            for (const auto& c : root->children) {
                if (c->name != "pass") continue;
                Pass p;
                const char* target = c->attr("target");
                if (!fresh(target) || d.passes.size() >= 8) return "shader error: bad pass";
                p.target = target;
                if (const char* blur = c->attr("blur")) p.blur = blur;
                else if (const char* text = c->attr("sksl")) {
                    const std::string error = compile(text, &p.shader);
                    if (!p.shader) return error;
                    if (!reads(*p.shader)) return "shader error: pass " + p.target + " reads an unknown input";
                } else return "shader error: pass " + p.target + " has no shader";
                if (const char* down = c->attr("downsample")) p.downsample = std::clamp(std::atoi(down), 1, 8);
                if (const char* when = c->attr("when")) p.when = when;
                if (const char* above = c->attr("above")) p.above = std::strtof(above, nullptr);
                inputs.push_back(p.target);
                d.passes.push_back(std::move(p));
            }
            if (const char* repeat = root->attr("repeat")) d.repeat = repeat;
            if (const char* when = root->attr("when")) d.when = when;
            if (const char* above = root->attr("above")) d.above = std::strtof(above, nullptr);
        }
        sk_sp<SkRuntimeEffect> shader;
        const std::string error = compile(sksl, &shader);
        if (!shader) return error;
        if (!shader->findChild("image")) return "shader error: no 'uniform shader image'";
        if ((added || !d.images.empty()) && !reads(*shader)) return "shader error: unknown shader input";
        d.brightPass = shader->findChild("bright") != nullptr;
        d.plainBlur = shader->findChild("blurred") != nullptr;
        d.wide = shader->findChild("wide") != nullptr && shader->findChild("wider") != nullptr;
        d.blurred = d.brightPass || d.plainBlur;
        const auto anyPass = [&](const char* uniform, const char* child) {
            return std::any_of(d.passes.begin(), d.passes.end(), [&](const Pass& p) {
                return p.shader && ((uniform && p.shader->findUniform(uniform)) || (child && p.shader->findChild(child)));
            });
        };
        d.backdrop = shader->findChild("backdrop") != nullptr || anyPass(nullptr, "backdrop");
        d.below = shader->findChild("below") != nullptr;
        d.extent = shader->findChild("extent") != nullptr;
        d.pointwise = Pointwise(sksl) && d.passes.empty() && d.repeat.empty();
        for (const char* name : {"audioLevel", "audioBass", "audioMid", "audioTreble", "audioSpectrum"}) {
            if (!d.defaults.count(name) && (shader->findUniform(name) || anyPass(name, nullptr))) d.audio = true;
        }
        d.timed = d.audio || (shader->findUniform("time") && Mentions(sksl, "time") > 1) || anyPass("time", nullptr);
        for (const char* name : {"beat", "beatTime", "beatIndex", "cycles"}) {
            if (!d.defaults.count(name) && (shader->findUniform(name) || anyPass(name, nullptr))) d.timed = true;
        }
        const bool oriented = shader->findUniform("orient") != nullptr || anyPass("orient", nullptr);
        if (added || oriented) NoteOrientedEffect(id, oriented);
        d.palette = shader->findChild("palette") != nullptr;
        d.matrix = shader->findChild("thresholds") != nullptr;
        d.glyphs = shader->findChild("glyphs") != nullptr;
        d.shader = std::move(shader);
        if (const char* sides = added ? nullptr : root->attr("sides")) {
            const std::string wrong = compile(sides, &d.sides);
            if (!d.sides) return wrong;
        }
        if (d.pointwise && d.passes.empty() && d.repeat.empty() && d.images.empty() && d.when.empty() &&
            !d.backdrop && !d.below && !d.extent && !d.blurred && !d.palette && !d.matrix && !d.glyphs) {
            std::string cfSksl = ColorFilterSksl(sksl);
            if (cfSksl.empty()) {
                cfSksl = ColorFilterSksl(WithoutImported(sksl));
                d.ownColor = !cfSksl.empty();
            }
            if (!cfSksl.empty()) {
                auto cf = SkRuntimeEffect::MakeForColorFilter(SkString(cfSksl.c_str()));
                if (cf.effect) d.colorFilter = FreeNames(std::move(cf.effect), [](SkString code) { return SkRuntimeEffect::MakeForColorFilter(std::move(code)); });
            }
        }
    }
    fDefinitions[id] = std::move(d);
    return "ok";
}

const EffectRuntime::Definition* EffectRuntime::find(const std::string& id) const {
    auto d = fDefinitions.find(id);
    return d == fDefinitions.end() ? nullptr : &d->second;
}

int EffectRuntime::method(const LayerEffect& e, const Definition* d, float t) const {
    return std::clamp((int)std::lround(Value(e, &d->defaults, "pattern", 0, t, 0)), 0, kMethods - 1);
}

std::shared_ptr<const Palette> EffectRuntime::palette(const LayerEffect& e, const Definition* d, float t) const {
    std::vector<uint32_t> colors;
    if (d->defaults.count("source") && Value(e, &d->defaults, "source", 0, t, 0) < 0.5f) {
        const int n = std::clamp((int)std::lround(Value(e, &d->defaults, "colors", 0, t, 8)), 2, 8);
        for (int i = 1; i <= n; i++) {
            const std::string name = "color" + std::to_string(i);
            uint32_t c = 0;
            for (int k = 1; k <= 3; k++) c = c << 8 | (uint32_t)std::clamp((int)std::lround(Value(e, &d->defaults, name, k, t, 0) * 255), 0, 255);
            colors.push_back(c);
        }
    } else {
        const Property* p = e.prop("palette");
        const auto fallback = d->texts.find("palette");
        colors = ParseColors(p ? p->text : fallback == d->texts.end() ? std::string() : fallback->second);
    }
    return PaletteFor(std::move(colors));
}

bool SortShows(const LayerEffect& e, const std::map<std::string, Anim>* defaults, float t) {
    return Value(e, defaults, "amount", 0, t, 1) > 0.0001f || Value(e, defaults, "showMask", 0, t, 0) > 0.5f;
}

int EffectRuntime::diffusing(const Layer& layer, int lift, float t) const {
    for (size_t k = (size_t)(lift + 1); k < layer.effects.size(); k++) {
        const LayerEffect& e = layer.effects[k];
        if (e.hidden) continue;
        const Definition* d = find(e.id);
        if (e.id == "absent.pixelsort") {
            if (SortShows(e, d ? &d->defaults : nullptr, t)) return (int)k;
            continue;
        }
        if (d && d->shader && d->palette && d->matrix && method(e, d, t) >= kDiffuse) return (int)k;
    }
    return -1;
}

bool EffectRuntime::grabs(const std::vector<Layer>& layers, double timeMs) const {
    return std::any_of(layers.begin(), layers.end(), [&](const Layer& l) {
        if (!l.activeAt(timeMs)) return false;
        const float lt = l.localTime(timeMs);
        return std::any_of(l.effects.begin(), l.effects.end(), [&](const LayerEffect& e) {
            if (e.hidden) return false;
            const Definition* d = find(e.id);
            if (e.id == "absent.pixelsort") return SortShows(e, d ? &d->defaults : nullptr, lt);
            return pieces3d::IsEffect(e.id) || e.id == bones::kId || (d && d->shader && d->palette && d->matrix && method(e, d, lt) >= kDiffuse);
        }) || grabs(l.inner(), NestedTime(l, timeMs));
    });
}

int EffectRuntime::heavy(const std::vector<Layer>& layers, double timeMs, int enough) const {
    int found = 0;
    for (const Layer& l : layers) {
        if (found >= enough) break;
        if (!l.activeAt(timeMs)) continue;
        found += active(l) || !(l.blending.empty() || l.blending == "normal");
        if (!l.inner().empty()) found += heavy(l.inner(), NestedTime(l, timeMs), enough - found);
    }
    return found;
}

bool EffectRuntime::active(const Layer& layer) const {
    return std::any_of(layer.effects.begin(), layer.effects.end(), [&](const LayerEffect& e) {
        if (e.hidden) return false;
        const Definition* d = find(e.id);
        return BuiltIn(e.id) || pieces3d::IsEffect(e.id) || scenes3d::IsEffect(e.id) || e.id == bones::kId || (d && d->shader);
    });
}

int EffectRuntime::liftAt(const Layer& layer) const {
    int at = -1;
    for (size_t i = 0; i < layer.effects.size(); i++) {
        if (!layer.effects[i].hidden && layer.effects[i].id == kLift) at = (int)i;
    }
    return at;
}

bool EffectRuntime::lifted(const Layer& layer) const { return liftAt(layer) >= 0; }

bool EffectRuntime::wraps(const Layer& layer) const {
    return std::any_of(layer.effects.begin(), layer.effects.end(), [](const LayerEffect& e) { return !e.hidden && TilesLayer(e.id); });
}

bool EffectRuntime::spills(const Layer& layer, double timeMs) const {
    const int lift = liftAt(layer);
    if (lift < 0) return false;
    const LayerEffect& e = layer.effects[lift];
    const Definition* d = find(e.id);
    return Value(e, d ? &d->defaults : nullptr, "spill", 0, layer.localTime(timeMs), 0) > 0.5f;
}

bool EffectRuntime::needs(const Layer& layer, bool Definition::*input) const {
    return std::any_of(layer.effects.begin(), layer.effects.end(), [&](const LayerEffect& e) {
        const Definition* d = e.hidden ? nullptr : find(e.id);
        return d && (d->shader || BuiltIn(e.id)) && d->*input;
    });
}

bool EffectRuntime::behind(const Layer& layer) const {
    return std::any_of(layer.effects.begin(), layer.effects.end(), [&](const LayerEffect& e) {
        const Definition* d = e.hidden ? nullptr : find(e.id);
        if (!d || !(d->shader || BuiltIn(e.id)) || !d->backdrop) return false;
        if (e.id == "absent.displacementmap") {
            const Property* map = e.prop("map");
            if (map && map->anim.keys.empty() && map->anim.links.empty() && Value(e, &d->defaults, "map", 0, 0, 0) > 0.5f) return false;
        }
        return true;
    });
}

int EffectRuntime::glow(const Layer& layer, double timeMs) const {
    int mode = 0;
    for (const LayerEffect& e : layer.effects) {
        const Definition* d = e.hidden ? nullptr : find(e.id);
        if (e.hidden) continue;
        if (e.id == bones::kId || scenes3d::IsEffect(e.id) || pieces3d::IsEffect(e.id) || e.id == kLift) return 0;
        if (e.id != "absent.glow") {
            const bool draws = e.id == kPuppet || BuiltIn(e.id) || (d && d->shader);
            if (draws && (mode || (d && d->backdrop))) return 0;
            continue;
        }
        const int own = 1 + (int)std::clamp(std::round(Value(e, d ? &d->defaults : nullptr, "blendMode", 0, layer.localTime(timeMs), 2)), 0.0f, 2.0f);
        if (mode && own != mode) return 0;
        mode = own;
    }
    return mode;
}

void EffectRuntime::forgetHeld(bool caches) {
    {
        std::lock_guard<std::mutex> lock(fHeldLock);
        fHeld.clear();
    }
    if (!caches) return;
    {
        std::lock_guard<std::mutex> lock(PaletteLock());
        PaletteCache().clear();
    }
    {
        std::lock_guard<std::mutex> lock(AtlasLock());
        AtlasCache().clear();
    }
}

sk_sp<SkImage> EffectRuntime::held(SkCanvas* canvas, const Scene& scene, const Layer& layer, double timeMs, const SkRect& bounds, SkIRect* taken,
                                   SkIRect* subset, SkMatrix* fromDevice) const {
    const float rate = layer.stepRate(timeMs);
    if (!(rate > 0) || rate >= scene.fps) return nullptr;
    SkDevice* device = SkCanvasPriv::TopDevice(canvas);
    if (!device || !device->localToDevice().invert(fromDevice)) return nullptr;
    *taken = device->localToDevice().mapRect(bounds).roundOut();
    if (!taken->intersect(SkIRect::MakeWH(device->width(), device->height()))) return nullptr;
    const double at = layer.steppedMs(timeMs);
    std::lock_guard<std::mutex> lock(fHeldLock);
    if (fHeld.size() > 16) fHeld.clear();
    Held& kept = fHeld[{layer.id, device->width(), device->height()}];
    if (!kept.image || kept.at != at || kept.matrix != device->localToDevice() || kept.taken != *taken) {
        const sk_sp<SkSpecialImage> snap = device->snapSpecial(*taken, true);
        kept = {at, device->localToDevice(), *taken, snap ? snap->subset() : SkIRect::MakeEmpty(), snap ? snap->asImage() : nullptr};
    }
    *subset = kept.subset;
    return kept.image;
}

static float Past(const SkRect& r, const SkRect& screen) {
    return std::max({screen.left() - r.left(), screen.top() - r.top(), r.right() - screen.right(), r.bottom() - screen.bottom(), 0.0f});
}

bool EffectRuntime::takes(const Layer& layer, const LayerEffect& e, float t, const SkRect& area, const SkMatrix& placed, const Scene& scene, SkRect* from, float* radius,
                          bool* spreads) const {
    const Definition* d = find(e.id);
    const auto* defaults = d ? &d->defaults : nullptr;
    const auto value = [&](const char* name, int i, float fallback) { return Value(e, defaults, name, i, t, fallback); };
    const SkRect screen = SkRect::MakeWH(scene.width * tZoom, scene.height * tZoom);
    const float side = std::min(area.width(), area.height()), screenSide = std::min(screen.width(), screen.height());
    const auto upright = [&] {
        return placed.isScaleTranslate() && placed.getScaleX() > 0 && placed.getScaleY() > 0 &&
               std::none_of(layer.effects.begin(), layer.effects.end(), [](const LayerEffect& c) { return !c.hidden && c.id == "absent.crop"; });
    };
    const auto farthest = [&](float unitX, float unitY) {
        const float cx = area.left() + value("center", 0, 0.5f) * area.width(), cy = area.top() + value("center", 1, 0.5f) * area.height();
        return std::hypot(std::max(std::fabs(from->left() - cx), std::fabs(from->right() - cx)) / unitX, std::max(std::fabs(from->top() - cy), std::fabs(from->bottom() - cy)) / unitY);
    };
    const auto spun = [&](float turn) { return 2 * std::sin(std::min(0.5f * turn, 1.5707964f)); };
    const auto scaled = [&](float cx, float cy, float one, float two) {
        const auto by = [&](float k) {
            return SkRect::MakeLTRB(cx + (from->left() - cx) * k, cy + (from->top() - cy) * k, cx + (from->right() - cx) * k, cy + (from->bottom() - cy) * k).makeSorted();
        };
        SkRect all = by(one);
        all.joinPossiblyEmptyRect(by(two));
        *from = all;
    };
    const SkRect own = *from;
    const bool inside = area.makeOutset(1, 1).contains(own);
    float r = 2;
    bool onScreen = false, clipped = false, boxed = false, fills = false, near = false;
    if (e.id == "absent.rays") {
        const bool classic = value("style", 0, 1) < 0.5f;
        const float len = std::clamp(value("reach", 0, 0.15f), 0.0f, classic ? INFINITY : 1000.0f);
        const float f = classic ? len / (1 + len) : len / (len + 0.1f);
        float cx = value("center", 0, 0.5f), cy = value("center", 1, 0.5f);
        if (!classic) cx = std::clamp(cx, -8.0f, 9.0f), cy = std::clamp(cy, -8.0f, 9.0f);
        const SkPoint c = {area.left() + cx * area.width(), area.top() + cy * area.height()};
        if (!area.isFinite() || !c.isFinite() || !std::isfinite(f)) return false;
        from->join(SkRect::MakeLTRB(from->left() + (c.fX - from->left()) * f, from->top() + (c.fY - from->top()) * f,
                                    from->right() + (c.fX - from->right()) * f, from->bottom() + (c.fY - from->bottom()) * f));
        fills = true;
    } else if (e.id == "absent.glow") {
        r = GlowExtent([&](const char* name, int i, float fallback) { return value(name, i, fallback) * ZoomParam(e.id, name); });
        near = true;
    } else if (e.id == "absent.squeeze") {
        const float shape = value("shape", 0, 2), amount = value("amount", 0, 0), a = 0.5f * (shape > 1.5f ? std::clamp(amount, -2.0f, 2.0f) : shape > 0.5f ? std::fabs(amount) : amount);
        const bool turned = shape > 0.5f && shape < 1.5f && amount < 0;
        const SkPoint half = {area.width() / 2, area.height() / 2};
        SkRect p = SkRect::MakeLTRB((from->left() - area.centerX()) / half.fX, (from->top() - area.centerY()) / half.fY,
                                    (from->right() - area.centerX()) / half.fX, (from->bottom() - area.centerY()) / half.fY);
        if (turned) p = SkRect::MakeLTRB(p.top(), p.left(), p.bottom(), p.right());
        const auto shared = [](float* lo, float* hi, float from, float to, float base, float k, float least) {
            const float near = from <= 0 && to >= 0 ? 0 : std::min(from * from, to * to), far = std::max(from * from, to * to);
            const float one = std::max(base + k * near, least), two = std::max(base + k * far, least);
            *lo = std::min(*lo / one, *lo / two), *hi = std::max(*hi / one, *hi / two);
        };
        SkRect q = p;
        shared(&q.fLeft, &q.fRight, p.top(), p.bottom(), 1 - a, a, shape > 1.5f ? 0.000001f : 0.0001f);
        if (shape > 1.5f) shared(&q.fTop, &q.fBottom, p.left(), p.right(), 1 + a, -a, 0.000001f);
        else q.fTop /= 1 + 0.3f * std::fabs(amount), q.fBottom /= 1 + 0.3f * std::fabs(amount);
        if (turned) q = SkRect::MakeLTRB(q.top(), q.left(), q.bottom(), q.right());
        *from = SkRect::MakeLTRB(area.centerX() + q.left() * half.fX, area.centerY() + q.top() * half.fY,
                                 area.centerX() + q.right() * half.fX, area.centerY() + q.bottom() * half.fY);
        if (!from->isFinite()) return false;
        onScreen = shape > 1.5f;
        fills = true;
    } else if (e.id == "absent.stretchaxis") {
        const bool standard = value("style", 0, 0) > 0.5f;
        const float a = value("angle", 0, 0) * 0.01745329252f, c = std::cos(a), s = std::sin(a);
        const float grow = 1 / (standard ? std::max(value("scale", 0, 1), 0.000001f) : std::max(value("scale", 0, 1), 0.01f)) - 1;
        const SkMatrix unit = SkMatrix::Scale(standard ? 1 / area.width() : 1, standard ? 1 / area.height() : 1) * SkMatrix::Translate(-area.centerX(), -area.centerY());
        SkMatrix back;
        if (!unit.invert(&back)) return false;
        *from = standard && !upright() ? screen : (back * SkMatrix::MakeAll(1 + grow * c * c, grow * c * s, 0, grow * c * s, 1 + grow * s * s, 0, 0, 0, 1) * unit).mapRect(own);
        if (value("mask", 0, 0) > 0.5f) from->join(own);
        if (!from->isFinite()) return false;
        onScreen = standard;
        fills = true;
    } else if (e.id == "absent.flip") {
        *from = placed.mapRect(ShapePath(layer, t).getBounds());
        from->join(area);
        fills = true;
    } else if (e.id == "absent.quickshake") {
        const float k = std::fabs(value("intensity", 0, 50)) * 0.01f, off = k * 0.07f * side;
        r += off + spun(k * 0.03839725f) * (farthest(1, 1) + 1.42f * off);
        if (!inside) *from = area;
        boxed = fills = near = true;
    } else if (e.id == "absent.beatshake") {
        r += 1.1181f * std::fabs(value("strength", 0, 0.04f)) * side;
        near = true;
    } else if (e.id == "absent.beatrgbsplit") {
        r += std::fabs(value("strength", 0, 0.03f)) * side;
        near = true;
    } else if (e.id == "absent.beatglitch") {
        r += 0.162f * std::fabs(value("strength", 0, 0.5f)) * area.width();
        near = true;
    } else if (e.id == "absent.beatrotate") {
        const float turn = std::fabs(value("strength", 0, 6)) * 0.01745329252f, ratio = std::max(area.width(), area.height()) / std::max(side, 1.0f);
        const bool cover = value("cover", 0, 1) > 0.5f;
        const float fill = !cover ? 1 : turn < std::atan(ratio) ? std::cos(turn) + std::sin(turn) * ratio : std::hypot(1.0f, ratio);
        r += farthest(1, 1) * (spun(turn) + 1 - 1 / fill);
        boxed = cover && inside;
        fills = cover;
        near = true;
    } else if (e.id == "absent.beatzoom" || e.id == "absent.beatblur") {
        const float strength = value("strength", 0, 0.12f);
        scaled(area.centerX(), area.centerY(), 1, e.id == "absent.beatblur" ? 1 - strength : 1 / std::max(1 + strength, 0.05f));
        fills = true;
    } else if (e.id == "absent.fisheye") {
        const float cx = value("center", 0, 0.5f) * area.width(), cy = value("center", 1, 0.5f) * area.height(), a = std::clamp(value("amount", 0, 50), -100.0f, 100.0f) * 0.01f;
        const float reach = std::max(std::hypot(std::max(std::fabs(cx), std::fabs(area.width() - cx)), std::max(std::fabs(cy), std::fabs(area.height() - cy))), 1.0f);
        const float edge = std::min({cx, area.width() - cx, cy, area.height() - cy}) / reach, far = std::min(farthest(reach, reach), a < 0 ? std::sqrt((1 - 0.45f * a) / (-1.35f * a)) : INFINITY);
        const auto gain = [&](float v) { return 1 - 0.45f * a * (1 - v * v); };
        const float shrink = value("zoom", 0, 1) > 0.5f && a < 0 ? gain(edge) : 1;
        scaled(area.left() + cx, area.top() + cy, gain(0) / shrink, gain(far) / shrink);
        fills = true;
    } else if (e.id == "absent.ripple") {
        r += std::fabs(value("amplitude", 0, 20)) * tZoom;
        near = true;
    } else if (e.id == "absent.radialblur") {
        const float s = std::clamp(value("zoom", 0, 0.15f), 0.0f, 2.5f), span = 0.68f * s * std::max(screen.width(), screen.height());
        const bool standard = value("style", 0, 1) > 0.5f, adaptive = value("adaptive", 0, 1) > 0.5f;
        r += standard ? adaptive ? layer.alight && !upright() ? INFINITY : 0.5f * span * farthest(area.width(), area.height()) : 0.5f * span
                      : adaptive ? 0.4f * s * farthest(1, 1) : 2 * s * std::sqrt(area.width() * area.height());
        onScreen = near = true;
    } else if (e.id == "absent.spinblur" || e.id == "absent.lensblur") {
        const bool lens = e.id == "absent.lensblur", standard = value("style", 0, 1) > 0.5f, zooms = lens && value("blur", 0, 0) > 0.5f;
        float span = std::max(value("sweep", 0, lens ? 10 : 5), 0.0f) * 0.01745329252f;
        if (lens) {
            const float begin = value("radius", 0, 0.25f), end = begin + value("feather", 0, 0.25f) + 0.0001f;
            const float k = std::clamp((standard ? farthest(area.width() / 2, area.height() / 2) : farthest(side / 2, side / 2)) - begin, 0.0f, std::max(end - begin, 0.0f)) / std::max(end - begin, 0.0001f);
            span *= k * k * (3 - 2 * k);
        }
        r += farthest(1, 1) * (zooms ? 0.5f * span : spun(0.5f * span));
        onScreen = lens ? zooms : standard;
        near = true;
    } else if (e.id == "absent.twirl") {
        const bool onView = value("reach", 0, 0) > 0.5f, standard = value("edgeStyle", 0, 0) > 0.5f;
        const float strength = value("strength", 0, 0.1f), wound = strength + 0.5f - 2 * std::floor((strength + 0.5f) / 2);
        const float turn = std::fabs(standard && strength > 0 ? 0.5f - std::fabs(wound - 1) : strength) * (onView ? 50.265482f : 48.0f);
        r += TwirlShare(turn, onView) * std::max(value("radius", 0, 0.3f), 0.0f) * (onView ? screenSide : side);
        onScreen = standard;
        near = true;
    } else if (e.id == "absent.turbulentdisplace") {
        const float legacy = value("legacy", 0, 0), direction = value("direction", 0, 0), strength = std::fabs(value("strength", 0, 0.25f)), bias = value("bias", 0, 0);
        const bool standard = value("style", 0, 1) > 0.5f, single = legacy > 0.5f && legacy < 1.5f, layerWise = single && value("singleAxis", 0, 1) < 0.5f && direction < 3.5f;
        const bool placedUnits = legacy > 0.5f && standard, wide = !layerWise && value("screenSpace", 0, 0) > 0.5f, turned = !wide && (layerWise || placedUnits) && !upright();
        const float most = strength * std::max(std::fabs(bias - 0.5f), std::fabs(bias - 0.5f + 1.04f * (2 - std::exp2(1 - std::clamp(std::floor(value("octaves", 0, 6)), 0.0f, 9.0f)))));
        const SkRect& whole = wide ? screen : area;
        const float w = turned ? std::hypot(whole.width(), whole.height()) : whole.width(), h = turned ? w : whole.height();
        if (layerWise) {
            r += most * (direction > 2.5f ? 1.4143f : 1.0f) * std::max(w, h);
        } else if (!standard) {
            r += 1.6f * strength * (0.5f + 0.5f * std::fabs(bias)) * h;
        } else if (direction > 3.5f) {
            const float stretched = placedUnits && !wide ? placed.getMaxScale() / placed.getMinScale() : 1;
            const float unit = !placedUnits ? tZoom : wide ? h / 500 : placed.getMaxScale() * ShapePath(layer, t).getBounds().height() / 500, away = unit * std::hypot(value("offset", 0, 0), value("offset", 1, 0));
            r += spun(most) * stretched * (away + std::hypot(std::max(std::fabs(from->left() - whole.centerX()), std::fabs(from->right() - whole.centerX())),
                                                             std::max(std::fabs(from->top() - whole.centerY()), std::fabs(from->bottom() - whole.centerY()))));
        } else {
            r += most * (direction > 0.5f && direction < 1.5f ? w : direction > 1.5f && direction < 2.5f ? h : std::max(w, h)) * (turned ? 1.4143f : 1.0f);
        }
        onScreen = single && (layerWise || standard);
        clipped = !onScreen && standard;
        near = true;
    } else if (e.id == "absent.displacementmap") {
        if (value("map", 0, 0) <= 0.5f) return false;
        const float edges = value("edges", 0, 1);
        const bool relative = value("style", 0, 0) > 0.5f;
        onScreen = edges < 1.5f || edges > 2.5f;
        if (onScreen && (edges > 2.5f || (edges > 0.5f && !screen.contains(*from)))) r = INFINITY;
        else r += std::max(std::fabs(value("offset", 0, 0)) * (relative ? area.width() / 740 : tZoom), std::fabs(value("offset", 1, 0)) * (relative ? area.height() / 740 : tZoom));
        near = true;
    } else {
        r = 0;
        if (!EffectReach(e, defaults, t, SkMatrix::Scale(1 / tZoom, 1 / tZoom).mapRect(area), scene, &r, &onScreen, &fills)) {
            if (!(d && d->shader && d->pointwise && !d->blurred && !d->wide && !d->backdrop && !d->below)) return false;
            fills = true;
        }
        r *= tZoom;
        near = true;
    }
    if (near) {
        if (onScreen && from->intersects(screen)) r = std::min(r, std::max(screen.width(), screen.height()));
        if (!std::isfinite(r)) return false;
        if (radius) *radius = boxed && !inside ? INFINITY : onScreen && !screen.makeOutset(1, 1).contains(own) ? -r : r;
    }
    if (spreads && fills) *spreads = false;
    from->outset(r, r);
    if (!from->isFinite()) return false;
    if (boxed) from->intersect(area.makeOutset(2, 2));
    if (clipped) from->intersect(screen.makeOutset(2, 2));
    const auto held = [&](const SkRect& b) {
        return SkRect::MakeLTRB(std::clamp(b.left(), 0.0f, screen.right()), std::clamp(b.top(), 0.0f, screen.bottom()), std::clamp(b.right(), 0.0f, screen.right()), std::clamp(b.bottom(), 0.0f, screen.bottom()));
    };
    if (onScreen) *from = held(*from);
    if (onScreen && std::min(from->width(), from->height()) < 4) from->outset(2, 2);
    if (!screen.contains(own)) {
        const float past = e.id == "absent.edgeglow" ? Past(own, screen) : 0, deep = (near ? r : 2) + past;
        from->join(held(own).makeOutset(deep, deep));
        if (onScreen) from->join(own);
    }
    if (e.id == "absent.edgeglow" && value("hardEdges", 0, 0) > 0) {
        const float rim = 1.5f * std::max(value("smoothing", 0, 5), 0.0f) * ZoomParam(e.id, "smoothing") + std::max(value("spread", 0, 1.5f), 0.0f) * ZoomParam(e.id, "spread") / 3 + 2;
        from->join(own.makeOutset(rim, rim));
    }
    return true;
}

static bool LitInside(const Layer& group) {
    return group.kind == "embedScene" && std::any_of(group.inner().begin(), group.inner().end(), [](const Layer& c) {
        return LitInside(c) || std::any_of(c.effects.begin(), c.effects.end(), [](const LayerEffect& e) { return !e.hidden && e.id == light::kId; });
    });
}

float EffectRuntime::reach(const Layer& layer, double timeMs) const {
    if (LitInside(layer)) return INFINITY;
    const float t = layer.localTime(timeMs);
    float most = 0;
    for (const LayerEffect& e : layer.effects) {
        if (e.hidden || e.id == kLift || e.id == "absent.motionblur" || e.id == "absent.shutterblur" || MotionEffect(e.id)) continue;
        const Definition* d = find(e.id);
        if (e.id == "absent.glow") most += GlowExtent([&](const char* name, int i, float fallback) { return Value(e, d ? &d->defaults : nullptr, name, i, t, fallback) * ZoomParam(e.id, name); });
        else if (e.id == "absent.volumetricclouds" || e.id == "absent.pixelsort") continue;
        else if (e.id == "absent.vaporize") {
            const float drift = std::max(Value(e, d ? &d->defaults : nullptr, "driftDistance", 0, t, 40), 0.0f);
            const float px = std::max(Value(e, d ? &d->defaults : nullptr, "pixelSize", 0, t, 2), 1.0f);
            const float sp = std::max(Value(e, d ? &d->defaults : nullptr, "speckSize", 0, t, 2), 1.0f);
            most += drift * 2.05f + px * sp * 3.0f + 8.0f;
        } else if (!d || !d->shader || !d->pointwise || d->blurred || d->wide || e.id == "absent.lensflare" ||
                   (e.id == "absent.invert" && Value(e, &d->defaults, "invert_alpha", 0, t, 0) >= 0.5f)) return INFINITY;
    }
    return most;
}

bool EffectRuntime::reaches(const Layer& layer) const {
    return std::any_of(layer.effects.begin(), layer.effects.end(), [&](const LayerEffect& e) {
        if (e.hidden || e.id == kLift) return false;
        if (BuiltIn(e.id)) return true;
        const Definition* d = find(e.id);
        return d && d->shader && (!d->pointwise || d->blurred);
    });
}

bool EffectRuntime::captures(const Layer& layer) const {
    return std::any_of(layer.effects.begin(), layer.effects.end(), [&](const LayerEffect& e) {
        const Definition* d = e.hidden ? nullptr : find(e.id);
        return !e.hidden && (WrapsLayer(e.id) || (d && d->shader && d->shader->findUniform("orient")));
    });
}

float EffectRuntime::overhang(const Layer& layer, double timeMs) const {
    const auto has = [&](std::string_view id) { return std::any_of(layer.effects.begin(), layer.effects.end(), [&](const LayerEffect& e) { return !e.hidden && e.id == id; }); };
    if (has("absent.tiles")) return -INFINITY;
    if (has(light::kId) || Bent(layer, layer.localTime(timeMs), timeMs)) return INFINITY;
    return reaches(layer) && !captures(layer) && !behind(layer) ? 2 : 0;
}

bool EffectRuntime::steady(const Layer& layer, float from, float to) const {
    const auto still = [&](const Anim& a) { return a.steady(from, to); };
    return std::all_of(layer.effects.begin(), layer.effects.end(), [&](const LayerEffect& e) {
        if (e.hidden) return true;
        if (ParticularEffect(e.id)) return false;
        if (e.id == kPuppet) {
            const Property* sway = e.prop("sway");
            if (sway && (!still(sway->anim) || sway->anim.get(0, from, 0) >= 0.5f)) return false;
        }
        if (e.id == bones::kId && bones::Swings(e, from)) return false;
        const Definition* d = find(e.id);
        if (e.id == light::kId && light::Flickers([&](const char* name, int i, float fallback) { return Value(e, d ? &d->defaults : nullptr, name, i, from, fallback); })) return false;
        if (d && (d->timed || d->below)) return false;
        if (d && !std::all_of(d->defaults.begin(), d->defaults.end(), [&](const auto& k) { return still(k.second); })) return false;
        return std::all_of(e.props.begin(), e.props.end(), [&](const Property& p) { return still(p.anim); });
    });
}

bool EffectRuntime::clocked(const Layer& layer, float t) const {
    static const std::map<std::string, const char*> rates = {
        {"absent.filmgrain", "speed"}, {"absent.flagwave", "speed"}, {"absent.flicker", "speed"}, {"absent.metaballs", "speed"},
        {"absent.noisedisplace", "speed"}, {"absent.pixeltiles", "chaosSpeed"}, {"absent.quickshake", "speed"}, {"absent.ripple", "speed"},
        {"absent.scanlines", "roll_speed"}, {"absent.tunnel", "speed"}, {"absent.wavewarp", "speed"}};
    return std::any_of(layer.effects.begin(), layer.effects.end(), [&](const LayerEffect& e) {
        if (e.hidden) return false;
        if (e.id == bones::kId) return bones::Swings(e, t);
        if (e.id == kPuppet) return Value(e, nullptr, "sway", 0, t, 0) >= 0.5f;
        const Definition* d = find(e.id);
        if (!d || e.id == "absent.fade" || !(d->timed || d->below)) return false;
        const auto rate = rates.find(e.id);
        return d->below || rate == rates.end() || Value(e, &d->defaults, rate->second, 0, t, 1) != 0;
    });
}

bool EffectRuntime::turnCorners(const Layer& layer, double timeMs, SkPoint corners[4]) const {
    const LayerEffect* turned = nullptr;
    const Definition* d = nullptr;
    for (const LayerEffect& e : layer.effects) {
        if (e.hidden || (e.id != "absent.rasterextrude" && e.id != "absent.flip")) continue;
        if (const Definition* found = find(e.id)) {
            turned = &e;
            d = found;
        }
    }
    if (!turned) return false;
    SkRect area;
    area.setBounds({corners, 4});
    const float side = std::min(area.width(), area.height());
    if (!area.isFinite() || !(side > 0)) return false;
    const float t = layer.localTime(timeMs);
    const auto value = [&](const char* name, int i, float fallback) {
        const float v = Value(*turned, &d->defaults, name, i, t, fallback);
        return std::isfinite(v) ? v : fallback;
    };
    const bool card = turned->id == "absent.flip";
    const float hx = area.width() / side, hy = area.height() / side;
    const float depth = card ? 0.0f : value("depth", 0, 0.25f);
    const float reach = std::sqrt(hx * hx + hy * hy + depth * depth);
    const float dist = std::max(2.0f + 40.0f * std::pow(1.0f - std::clamp(value("perspective", 0, 0.5f), 0.0f, 1.0f), 3.0f), reach + 0.5f);
    const float unit = std::max(side * 0.5f * value("scale", 0, 1), 0.5f);
    const SkM44 turn = TurnOf(value("rotX", 0, 0), value("rotY", 0, 0), value("rotZ", 0, 0));
    const SkM44 m = Orientation(layer, timeMs) * (card ? SpinOf(value("axis", 0, 0)) * turn * SpinOf(-value("axis", 0, 0)) : turn);
    const SkPoint center = {area.centerX() + value("position", 0, 0), area.centerY() + value("position", 1, 0)};
    const SkV3 pv = card ? SkV3{value("pivot", 0, 0) / unit, value("pivot", 1, 0) / unit, value("pivotDepth", 0, 0)} : SkV3{0, 0, 0};
    const float travel = card && value("style", 0, 0) <= 0.5f ? value("depthTravel", 0, 0) * (1.0f - m.rc(2, 2)) : 0.0f;
    SkPoint out[4];
    for (int i = 0; i < 4; i++) {
        SkV4 w = m.map((corners[i].fX - area.centerX()) / (side * 0.5f) - pv.x, (corners[i].fY - area.centerY()) / (side * 0.5f) - pv.y, -depth - pv.z, 0);
        w.x += pv.x;
        w.y += pv.y;
        w.z += pv.z;
        const float z = w.z + dist + travel;
        if (!(z > 0.01f)) return false;
        out[i] = {center.fX + unit * dist * w.x / z, center.fY + unit * dist * w.y / z};
        if (!out[i].isFinite()) return false;
    }
    std::copy(out, out + 4, corners);
    return true;
}

sk_sp<SkImageFilter> EffectRuntime::staged(const Definition& d, const LayerEffect& e, float t, sk_sp<SkImageFilter> f, float radius,
                                           const SkRect& bounds, const std::function<void(SkRuntimeShaderBuilder&, float)>& fill) const {
    Unpack(d.images);
    const float shrink = d.shrinks ? tZoom : 1;
    const SkSamplingOptions linear(SkFilterMode::kLinear);
    const auto on = [&](const std::string& when, float above) { return when.empty() || Value(e, &d.defaults, when, 0, t, 0) > above; };
    const auto run = [&](const sk_sp<SkRuntimeEffect>& shader, const sk_sp<SkImageFilter>& input, const std::map<std::string, sk_sp<SkImageFilter>>& buffers,
                         int down) {
        const float s = 1.0f / down;
        const auto shrink = [&](sk_sp<SkImageFilter> x) { return down > 1 ? SkImageFilters::MatrixTransform(SkMatrix::Scale(s, s), linear, std::move(x)) : x; };
        SkRuntimeShaderBuilder b(shader);
        fill(b, s);
        std::vector<std::string_view> names;
        std::vector<sk_sp<SkImageFilter>> inputs;
        for (const SkRuntimeEffect::Child& child : shader->children()) {
            const std::string name(child.name);
            const auto picture = d.images.find(name);
            if (picture != d.images.end()) {
                sk_sp<SkImage> image = OnGpu(picture->second);
                if (!image) image = picture->second;
                if (!image || image->width() <= 0 || image->height() <= 0) continue;
                const SkMatrix unit = SkMatrix::Scale(1.0f / image->width(), 1.0f / image->height());
                b.child(child.name) = image->makeShader(SkTileMode::kRepeat, SkTileMode::kRepeat, linear, &unit);
                continue;
            }
            const auto buffer = buffers.find(name);
            names.push_back(child.name);
            inputs.push_back(shrink(name == "image" ? input : buffer != buffers.end() ? buffer->second : nullptr));
        }
        sk_sp<SkImageFilter> out = inputs.empty() ? SkImageFilters::Shader(b.makeShader())
                                                  : SkImageFilters::RuntimeShader(b, radius * s, names.data(), inputs.data(), (int)inputs.size());
        return down > 1 ? SkImageFilters::MatrixTransform(SkMatrix::Scale(down, down), linear, std::move(out)) : out;
    };
    const int rounds = d.repeat.empty() ? 1 : std::clamp((int)std::lround(Value(e, &d.defaults, d.repeat, 0, t, 1)), 1, 10);
    for (int round = 0; round < rounds; round++) {
        std::map<std::string, sk_sp<SkImageFilter>> buffers;
        for (const Pass& p : d.passes) {
            sk_sp<SkImageFilter> out = BlankFilter();
            if (on(p.when, p.above) && p.shader) out = SkImageFilters::Crop(bounds, run(p.shader, f, buffers, p.downsample));
            else if (on(p.when, p.above)) {
                char* end = nullptr;
                const float fixed = std::strtof(p.blur.c_str(), &end);
                const float strength = end && *end == 0 && end != p.blur.c_str() ? fixed : Value(e, &d.defaults, p.blur, 0, t, 0);
                out = BuiltInFilter("absent.gaussianblur", [&](const char* name, int, float fallback) { return std::strcmp(name, "strength") ? std::strcmp(name, "scale") ? fallback : fallback * shrink : strength; },
                                    f, bounds);
            }
            buffers[p.target] = std::move(out);
        }
        if (on(d.when, d.above)) f = SkImageFilters::Crop(bounds, run(d.shader, f, buffers, 1));
    }
    return f;
}

sk_sp<SkImageFilter> EffectRuntime::chain(const Scene& scene, const Layer& layer, double timeMs, const SkRect& area, const SkRect& seen,
                                          const SkRect& drawn, const SkMatrix& placed, sk_sp<SkImageFilter> content,
                                          sk_sp<SkImageFilter> below, int before, int from, const SkRect* window, float sourceInset,
                                          const std::vector<SkRect>* stepCrops, const std::vector<float>* stepRadii, float sourceScale) const {
    const float sceneW = scene.width * tZoom, sceneH = scene.height * tZoom;
    const auto Value = [](const LayerEffect& e, const std::map<std::string, Anim>* defaults, const std::string& name, int i, float t, float fallback) {
        const char* mode = e.id == "absent.displacementmap" ? "style" : name == "position" ? "alight" : nullptr;
        const bool relative = tZoom != 1 && ((mode && am::Value(e, defaults, mode, 0, t, 0) > 0.5f) ||
                                             (e.id == "absent.electricedges" && name == "blur" && am::Value(e, defaults, "strength", 0, t, 0) >= 0) ||
                                             (e.id == "absent.turbulentdisplace" && (name == "offset" || (name == "parallax" && am::Value(e, defaults, "screenSpace", 0, t, 0) < 0.5f)) && am::Value(e, defaults, "legacy", 0, t, 0) > 0.5f) ||
                                             (e.id == "absent.turbulence" && (name == "offset" || name == "parallax") && am::Value(e, defaults, "alight", 0, t, 0) > 0.5f && am::Value(e, defaults, "style", 0, t, 0) > 0.5f));
        return am::Value(e, defaults, name, i, t, fallback) * (relative ? 1 : ZoomParam(e.id, name));
    };
    const float t = layer.localTime(timeMs), seconds = (float)((layer.steppedMs(timeMs) - layer.startTime) / 1000.0);
    const float reach = tNearFrame ? std::max(seen.width(), seen.height()) : std::max({sceneW, sceneH, seen.width(), seen.height()});
    const SkRect copied = seen.makeOffset(-area.left(), -area.top());
    const SkRect bounds = before >= 0 && from <= 0 ? copied.makeOutset(reach, reach) : copied;
    const int lift = liftAt(layer);
    int firstLift = -1;
    for (size_t k = 0; k < layer.effects.size(); k++) {
        if (!layer.effects[k].hidden && layer.effects[k].id == kLift) { firstLift = (int)k; break; }
    }
    int lastWrap = -1;
    for (size_t k = 0; window && k < layer.effects.size(); k++) {
        if (!layer.effects[k].hidden && WrapsLayer(layer.effects[k].id)) lastWrap = (int)k;
    }
    const float wrapReach = window ? std::max({reach, area.width() - bounds.left(), bounds.right(), area.height() - bounds.top(), bounds.bottom()}) : reach;
    std::optional<SkRect> shape;
    size_t at = 0, shapeAt = 0;
    const auto own = [&]() -> const SkRect& {
        if (!shape || shapeAt != at) shape = CroppedBox(layer, t, at), shapeAt = at;
        return *shape;
    };
    const auto fromLayer = [&] { return SkMatrix::Translate(-area.left(), -area.top()) * placed * SkMatrix::Translate(own().left(), own().top()); };
    const auto columns = [](const SkMatrix& m) { return std::vector<float>{m[0], m[3], m[6], m[1], m[4], m[7], m[2], m[5], m[8]}; };
    const bool withBackdrop = content != nullptr && lift < 0 && behind(layer);
    sk_sp<SkImageFilter> f = std::move(content);
    bool any = false;
    SkRect backdropWindow = SkRect::MakeEmpty();
    const size_t end = before >= 0 ? std::min((size_t)before, layer.effects.size()) : layer.effects.size();
    sk_sp<SkColorFilter> colorChain;
    SkRect colorCrop = SkRect::MakeEmpty();
    const auto flushColor = [&] {
        if (!colorChain) return;
        f = SkImageFilters::Crop(colorCrop, SkImageFilters::ColorFilter(std::move(colorChain), std::move(f)));
        colorChain.reset();
        any = true;
    };
    const auto pointwiseAfter = [&](size_t from) {
        for (size_t j = from; j < end; j++) {
            const LayerEffect& next = layer.effects[j];
            if (next.hidden || next.id == kLift || (layer.video && next.id == "absent.datamosh")) continue;
            if (next.id == kPuppet || BuiltIn(next.id)) return false;
            const Definition* d = find(next.id);
            if (d && d->shader && (!d->pointwise || d->blurred)) return false;
        }
        return true;
    };
    bool wrapped = false, glowed = false;
    bool cropGroupTiles = false;
    const auto needed = [&](size_t from) {
        const SkRect most = bounds.makeOutset(reach, reach);
        if (WholeGlow(layer, from, end, t, [&](const std::string& id) { return find(id); })) return most;
        SkRect wanted = bounds.makeOffset(area.left(), area.top());
        for (size_t j = end; j-- > from;) {
            const LayerEffect& next = layer.effects[j];
            if (next.hidden || next.id == kLift || (layer.video && next.id == "absent.datamosh")) continue;
            const Definition* d = find(next.id);
            if (!BuiltIn(next.id) && !(d && d->shader)) continue;
            if (next.id == "absent.edgeglow" && Value(next, d ? &d->defaults : nullptr, "invert", 0, t, 0) > 0.5f) return most;
            if (!takes(layer, next, t, area, placed, scene, &wanted)) return most;
        }
        wanted.offset(-area.left(), -area.top());
        wanted.join(bounds);
        return wanted.intersect(most) ? wanted : most;
    };
    const auto kept = [&](size_t k) {
        if (stepCrops && k < stepCrops->size()) return (*stepCrops)[k];
        if (!backdropWindow.isEmpty()) {
            SkRect wide = needed(k + 1);
            return wide.intersect(backdropWindow) ? wide : backdropWindow;
        }
        if ((int)k < lastWrap) {
            if (!TilesLayer(layer.effects[k].id)) return *window;
            const SkRect copies = window->makeOutset(window->width(), window->height());
            SkRect around = Budgeted(copies, *window, SkMatrix::Scale(tPixel, tPixel), kWrapPixels), shown = bounds;
            if (shown.intersect(copies) && !around.contains(shown)) {
                shown.join(*window);
                around = Budgeted(copies, shown, SkMatrix::Scale(tPixel, tPixel), kWrapPixels);
            }
            return around.isEmpty() ? *window : around;
        }
        wrapped = wrapped || WrapsLayer(layer.effects[k].id);
        if (wrapped && !pointwiseAfter(k + 1)) {
            const SkRect wide = Budgeted(needed(k + 1), bounds, SkMatrix::Scale(tPixel, tPixel), kWrapPixels);
            if (!wide.isEmpty()) return wide;
        }
        return bounds;
    };
    const auto whole = [&](size_t k) {
        if (!backdropWindow.isEmpty()) return backdropWindow;
        const SkRect wide = pointwiseAfter(k + 1) ? bounds : Budgeted(bounds.makeOutset(reach, reach), bounds, SkMatrix::Scale(tPixel, tPixel), kWrapPixels);
        return wide.isEmpty() ? bounds : wide;
    };
    for (size_t k = from >= 0 ? (size_t)from : before >= 0 ? 0 : (size_t)(lift + 1); k < end; k++) {
        const LayerEffect& e = layer.effects[k];
        at = k;
        if (e.hidden || e.id == kLift || (layer.video && e.id == "absent.datamosh")) continue;
        const Definition* d = find(e.id);
        const auto* defaults = d ? &d->defaults : nullptr;
        if (e.id == kPuppet) {
            flushColor();
            f = PuppetFilter(e, defaults, t, timeMs, area, placed, bounds, f ? f->computeFastBounds(drawn) : drawn, reach, f);
            if (!f) continue;
        } else if (BuiltIn(e.id)) {
            flushColor();
            const auto value = [&](const char* name, int i, float fallback) { return Value(e, defaults, name, i, t, fallback); };
            if (e.id == "absent.glow") {
                const bool first = withBackdrop && !any;
                const float extent = GlowExtent(value);
                const SkRect lit = (first ? f->computeFastBounds(bounds) : bounds).makeOutset(extent, extent);
                f = GlowFilter(value, f, withBackdrop, layer.id == tGlowPart.layer ? &tGlowPart : nullptr, !glowed);
                glowed = true;
                if (first && !lit.contains(bounds) && pointwiseAfter(k + 1)) f = SkImageFilters::Crop(lit, f);
            } else if (e.id == "absent.outline") {
                f = OutlineFilter(value, f, WorldView() ? bounds : SkRect::MakeXYWH(-area.left(), -area.top(), sceneW, sceneH));
            } else if (e.id == "absent.volumetricclouds") {
                f = VolumetricCloudsFilter(value, seconds, area, kept(k), f);
            } else if (e.id == light::kId) {
                light::Space space;
                space.placed = SkMatrix::Translate(-area.left(), -area.top()) * placed;
                space.box = CroppedBox(layer, t, 0);
                space.area = SkRect::MakeWH(area.width(), area.height());
                space.seen = bounds;
                if (tDeep) space.plane = WorldView() ? bounds : SkRect::MakeXYWH(-area.left(), -area.top(), sceneW, sceneH);
                space.seconds = e.owner ? (float)((layer.steppedMs(timeMs) - e.ownerStart) / 1000.0) : seconds;
                f = light::Filter(value, space, f);
            } else if (e.id == "absent.pixelsort") {
            } else {
                f = BuiltInFilter(e.id, value, f, WorldView() ? bounds : SkRect::MakeXYWH(-area.left(), -area.top(), sceneW, sceneH));
            }
        } else if (d && d->shader) {
            const bool backdropTiles = firstLift >= 0 && (int)k > firstLift && e.id == "absent.tiles";
            const SkRect& shaderArea = backdropTiles ? seen : area;
            SkRect shown = e.id == "absent.tiles" && layer.kind == "embedScene" ? DrawnBounds(layer, timeMs, SkMatrix::I(), k) : SkRect::MakeEmpty();
            const bool pivoted = e.id == "absent.bend" && Value(e, defaults, "pivot", 0, t, 0) > 0.5f &&
                                 (!layer.pivot.keys.empty() || layer.pivot.get(0, t, 0) != 0 || layer.pivot.get(1, t, 0) != 0);
            if (pivoted && layer.kind == "embedScene") shown = WholeContent(layer);
            if (!shown.isEmpty() && !shown.intersect(ShapePath(layer, t).getBounds())) shown = SkRect::MakeEmpty();
            const SkRect& tiled = shown.isFinite() && !shown.isEmpty() ? shown : own();
            SkRect content = SkRect::MakeWH(shaderArea.width(), shaderArea.height());
            if (e.id == "absent.gradientoverlay" && layer.alight && layer.kind == "embedScene") {
                SkRect whole = WholeContent(layer);
                if (whole.intersect(ShapePath(layer, t).getBounds())) content = placed.mapRect(whole).makeOffset(-area.left(), -area.top());
            }
            const SkMatrix fromTile = SkMatrix::Translate(-area.left(), -area.top()) * placed * SkMatrix::Translate(tiled.left(), tiled.top());
            const float rim = e.id == "absent.rasterextrude" ? RimWidth(e, defaults, t, tiled, fromTile) : 0;
            SkRuntimeShaderBuilder b(d->sides && (e.id == "absent.rasterextrude" ? rim > 0 : OwnSides(e, defaults, t)) ? d->sides : d->shader);
            const std::shared_ptr<const Palette> colors = d->palette ? this->palette(e, d, t) : nullptr;
            if (colors) {
                static const uint32_t black = 0xff000000u;
                static const sk_sp<SkImage> blank = Rgba(1, 1, &black, kOpaque_SkAlphaType);
                if (sk_sp<SkImage> lut = OnGpu(colors->colors.size() > 16 ? colors->image() : blank)) b.child("palette") = lut->makeShader(SkSamplingOptions());
            }
            if (sk_sp<SkImage> tile = d->matrix ? OnGpu(MatrixFor(method(e, d, t))) : nullptr) {
                b.child("thresholds") = tile->makeShader(SkTileMode::kRepeat, SkTileMode::kRepeat, SkSamplingOptions());
            }
            float zoom = 1;
            if (d->glyphs) {
                const SkMatrix m = fromLayer();
                zoom = std::sqrt(std::fabs(m.getScaleX() * m.getScaleY() - m.getSkewX() * m.getSkewY()));
                if (!std::isfinite(zoom) || zoom < 0.01f) zoom = 1;
            }
            const std::shared_ptr<const GlyphAtlas> letters = d->glyphs ? AtlasFor(Characters(e, defaults, d->texts, t), Value(e, defaults, "cell", 0, t, 12) * zoom) : nullptr;
            if (sk_sp<SkImage> sheet = letters ? OnGpu(letters->image) : nullptr) b.child("glyphs") = sheet->makeShader(SkSamplingOptions(SkFilterMode::kLinear));
            std::optional<particles::Beat> beat;
            const auto beatNow = [&]() -> const particles::Beat& {
                if (!beat) beat = particles::LastBeat(scene.beats, timeMs / 1000.0, 1 << std::clamp((int)std::lround(Value(e, defaults, "beats", 0, t, 0)), 0, 2),
                                                      Value(e, defaults, "offset", 0, t, 0), Value(e, defaults, "bpm", 0, t, 120));
                return *beat;
            };
            const auto audio = d->audio ? audioAt(e, t) : std::array<float, 36>{};
            std::string uniformName;
            std::vector<float> uniformHeap;
            std::vector<int> uniformInts;
            const float shrink = d->shrinks ? tZoom : 1;
            const auto fillCommon = [&](auto& builder, float s) {
                const SkMatrix toShader = SkMatrix::Scale(s, s) * (backdropTiles ? SkMatrix::I() : fromTile);
                float small[16];
                int ismall[16];
                for (const SkRuntimeEffect::Uniform& u : builder.effect()->uniforms()) {
                    const std::string_view sv(u.name);
                    const int n = (int)(u.sizeInBytes() / 4);
                    float* v = n <= 16 ? small : (uniformHeap.assign(n, 0.0f), uniformHeap.data());
                    if (n <= 16) std::fill(small, small + n, 0.0f);
                    bool automatic = true;
                    if (defaults && !defaults->empty()) {
                        uniformName.assign(sv.data(), sv.size());
                        automatic = !defaults->count(uniformName);
                    }
                    auto put = [&](std::initializer_list<float> vals) {
                        int idx = 0;
                        for (float x : vals) if (idx < n) v[idx++] = x;
                    };
                    auto putVec = [&](const std::vector<float>& vals) {
                        const int m = std::min<int>(n, (int)vals.size());
                        for (int idx = 0; idx < m; idx++) v[idx] = vals[idx];
                    };
                    if (automatic && sv == "size") put({shaderArea.width() * s, shaderArea.height() * s});
                    else if (automatic && sv == "time") put({e.owner ? (float)((layer.steppedMs(timeMs) - e.ownerStart) / 1000.0) : seconds});
                    else if (automatic && sv == "layer") put({std::max(tiled.width(), 1.0f), std::max(tiled.height(), 1.0f)});
                    else if (automatic && sv == "anchor") put({layer.pivot.get(0, t, 0) - tiled.left(), layer.pivot.get(1, t, 0) - tiled.top(), pivoted ? 1.0f : 0.0f});
                    else if (automatic && sv == "cropped") put({!backdropTiles && layer.kind != "embedScene" && CroppedBefore(layer, t, at) ? 1.0f : 0.0f});
                    else if (automatic && sv == "fromLayer") putVec(columns(toShader));
                    else if (automatic && sv == "toLayer") {
                        SkMatrix inverse;
                        putVec(columns(!backdropTiles && toShader.invert(&inverse) ? inverse : SkMatrix::I()));
                    }
                    else if (automatic && sv == "content") put({content.left() * s, content.top() * s, content.right() * s, content.bottom() * s});
                    else if (automatic && sv == "rim") put({rim * s});
                    else if (automatic && sv == "rimReach") put({RimReach(rim, tiled, fromTile) * s});
                    else if (automatic && sv == "imported") put({layer.alight ? 1.0f : 0.0f});
                    else if (automatic && sv == "amZoom") put({shrink});
                    else if (automatic && sv == "enlarged") put({tEffectScale * s});
                    else if (automatic && sv == "duration") put({(float)((layer.endTime - layer.startTime) / 1000.0)});
                    else if (automatic && sv == "cycles") {
                        const double span = std::max((double)(layer.endTime - layer.startTime), 1.0);
                        double sum = 0;
                        for (int k = 0; k < 64; k++) sum += Value(e, defaults, "frequency", 0, (float)(seconds * (k + 0.5) / 64 * 1000.0 / span), 0);
                        put({(float)(sum * seconds / 64)});
                    }
                    else if (automatic && sv == "orient") putVec(columns3(OwnOrientation(layer, timeMs)));
                    else if (automatic && sv == "paletteSize") put({colors ? (float)colors->colors.size() : 0.0f});
                    else if (automatic && sv == "paletteSpread") put({colors ? colors->spread : 1.0f});
                    else if (automatic && sv == "swatches" && colors) {
                        for (size_t i = 0; i < colors->colors.size() && (int)(4 * i + 3) < n; i++) {
                            const uint32_t c = colors->colors[i];
                            v[4 * i] = (c >> 16 & 255) / 255.0f, v[4 * i + 1] = (c >> 8 & 255) / 255.0f, v[4 * i + 2] = (c & 255) / 255.0f, v[4 * i + 3] = 1;
                        }
                    }
                    else if (automatic && sv == "glyphCount") put({letters ? (float)letters->count : 1.0f});
                    else if (automatic && sv == "glyphColumns") put({letters ? (float)letters->columns : 1.0f});
                    else if (automatic && sv == "glyphCell") put({letters ? letters->width : 1.0f, letters ? letters->height : 1.0f});
                    else if (automatic && sv == "visible") {
                        const SkRect r = seen.makeOffset(-area.left(), -area.top());
                        put({r.left() * s, r.top() * s, r.right() * s, r.bottom() * s});
                    }
                    else if (automatic && sv == "pixel") put({e.id == "absent.hexgrid" ? tEffectScale : (tPixel > 0 ? tPixel : 1.0f) * shrink * ((int)k == from ? sourceScale : 1.0f)});
                    else if (automatic && sv == "sourceInset" && (e.id == "absent.box" || e.id == "absent.flip")) put({any ? 0.0f : sourceInset});
                    else if (automatic && sv == "screen") put({-area.left() * s, -area.top() * s, sceneW * s, sceneH * s});
                    else if (automatic && sv == "audioLevel") put({audio[0]});
                    else if (automatic && sv == "audioBass") put({audio[1]});
                    else if (automatic && sv == "audioMid") put({audio[2]});
                    else if (automatic && sv == "audioTreble") put({audio[3]});
                    else if (automatic && sv == "audioSpectrum") std::copy_n(audio.data() + 4, std::min(32, n), v);
                    else if (automatic && sv == "beat") put({particles::Envelope(beatNow().since, Value(e, defaults, "decay", 0, t, 0.4f))});
                    else if (automatic && sv == "beatTime") put({(float)beatNow().since});
                    else if (automatic && sv == "beatIndex") put({(float)beatNow().index});
                    else {
                        if (!(defaults && !defaults->empty())) uniformName.assign(sv.data(), sv.size());
                        if (u.isColor() && n == 4) {
                            put({Value(e, defaults, uniformName, 1, t, 0), Value(e, defaults, uniformName, 2, t, 0),
                                 Value(e, defaults, uniformName, 3, t, 0), Value(e, defaults, uniformName, 0, t, 1)});
                        } else {
                            const float paramScale = e.id == "absent.flip" && (sv == "position" || sv == "pivot") ? tEffectScale : 1;
                            for (int i = 0; i < n; i++) v[i] = Value(e, defaults, uniformName, i, t, 0) * paramScale;
                        }
                    }
                    if (u.type >= SkRuntimeEffect::Uniform::Type::kInt) {
                        int* ints = n <= 16 ? ismall : (uniformInts.resize(n), uniformInts.data());
                        for (int i = 0; i < n; i++) ints[i] = (int)v[i];
                        builder.uniform(u.name).set(ints, n);
                    } else {
                        builder.uniform(u.name).set(v, n);
                    }
                }
            };
            const auto fill = [&](SkRuntimeShaderBuilder& b, float s) { fillCommon(b, s / shrink); };
            if (!d->passes.empty() || !d->images.empty() || !d->repeat.empty() || !d->when.empty()) {
                flushColor();
                f = staged(*d, e, t, f, (int)k <= lastWrap ? wrapReach : reach, bounds, fill);
                f = SkImageFilters::Crop(kept(k), f);
                any = true;
                continue;
            }
            const bool cells = KeepsEdges(e.id) && area.width() > 2 && area.height() > 2;
            if (d->colorFilter && !(d->ownColor && layer.alight) && !cells && backdropWindow.isEmpty() && !backdropTiles && (int)k > lastWrap && e.id != "absent.tiles") {
                const SkRect nextCrop = kept(k);
                if (colorChain && colorCrop != nextCrop) flushColor();
                SkRuntimeColorFilterBuilder cfBuilder(d->colorFilter);
                fillCommon(cfBuilder, 1);
                if (sk_sp<SkColorFilter> cf = cfBuilder.makeColorFilter()) {
                    colorChain = colorChain ? SkColorFilters::Compose(std::move(cf), std::move(colorChain)) : std::move(cf);
                    colorCrop = nextCrop;
                    any = true;
                    continue;
                }
            }
            flushColor();
            fill(b, 1);
            SkRect box = SkRect::MakeWH(area.width(), area.height());
            if (cells && (any || (from > 0 && f))) {
                const SkRect grown = f->computeFastBounds(box);
                if (grown.width() > box.width() + 8 || grown.height() > box.height() + 8) box = grown;
            }
            const SkRect solid = box;
            if (cells && e.id == "absent.mosaic" && Value(e, defaults, "average", 0, t, 0) > 0.5f) {
                const float cs = Value(e, defaults, "cellSize", 0, t, -1);
                const float cell = cs >= 0.0f ? cs : area.height() / std::max(Value(e, defaults, "count", 0, t, 20), 1.0f);
                box.outset(std::min(1.5f * std::abs(Value(e, defaults, "stretch", 0, t, 1)) * cell, kWrapPixels),
                           std::min(1.5f * std::abs(Value(e, defaults, "stretch", 1, t, 1)) * cell, kWrapPixels));
            }
            if (cells && e.id == "absent.pixelate" && Value(e, defaults, "style", 0, t, 0) > 0.5f) {
                const float cell = std::max(Value(e, defaults, "blockSize", 0, t, 10), 0.0f) *
                                   std::max(std::abs(Value(e, defaults, "stretch", 0, t, 1)), std::abs(Value(e, defaults, "stretch", 1, t, 1)));
                box.outset(std::min(cell, kWrapPixels), std::min(cell, kWrapPixels));
            }
            if (cells && e.id == "absent.hexagontilerotate" && Value(e, defaults, "edgeStyle", 0, t, 0) > 0.5f) {
                const float unit = area.height() / (2.475f * std::max(Value(e, defaults, "count", 0, t, 10), 0.5f));
                box.outset(std::min(unit, kWrapPixels), std::min(unit, kWrapPixels));
            }
            std::vector<std::string_view> names = {"image"};
            if (backdropTiles && f) f = f->makeWithLocalMatrix(SkMatrix::Translate(-copied.left(), -copied.top()));
            const float edge = (e.id == "absent.pixelate" && Value(e, defaults, "style", 0, t, 0) > 0.5f) ||
                               (e.id == "absent.mosaic" && Value(e, defaults, "average", 0, t, 0) > 0.5f) ||
                               Value(e, defaults, "edgeStyle", 0, t, 0) > 0.5f ? 0.0f : 1.0f;
            std::vector<sk_sp<SkImageFilter>> inputs = {cells ? SkImageFilters::Crop(solid.makeInset(edge, edge), SkTileMode::kMirror, f) : f};
            if (e.id == "absent.tiles") {
                const float zoom = std::max(Value(e, defaults, "zoom", 0, t, 1), 0.005f);
                const float stride = Value(e, defaults, "sizing", 0, t, 0) > 0.5f ? 1 / zoom : zoom;
                const float sigma = std::min(0.4f * stride / std::max(tPixel, 0.0001f), 96.0f);
                if (stride > 3) inputs[0] = SkImageFilters::Blur(sigma, sigma, SkTileMode::kMirror, inputs[0]);
            }
            sk_sp<SkImageFilter> deepLight;
            std::array<sk_sp<SkImageFilter>, 2> glowSources;
            auto glowBlur = [&](float radius) -> sk_sp<SkImageFilter> {
                if (!deepLight || !(radius > 0)) return BlankFilter();
                const float pixels = radius * tPixel;
                if (pixels < 16) return SkImageFilters::Blur(radius, radius, SkTileMode::kDecal, deepLight);
                const bool quarter = pixels >= 96;
                const float factor = quarter ? 4.0f : 2.0f;
                auto& source = glowSources[quarter ? 1 : 0];
                const SkSamplingOptions linear(SkFilterMode::kLinear);
                if (!source) source = SkImageFilters::MatrixTransform(SkMatrix::Scale(1 / factor, 1 / factor), linear, deepLight);
                const float reduced = radius / factor;
                return SkImageFilters::MatrixTransform(SkMatrix::Scale(factor, factor), linear,
                    SkImageFilters::Blur(reduced, reduced, SkTileMode::kDecal, source));
            };
            if (d->blurred) {
                const float spread = e.id == "absent.electricedges" ? Value(e, defaults, "strength", 0, t, -1) : -1;
                const bool edgeLook = e.id == "absent.edgeglow" && Value(e, defaults, "style", 0, t, 0) > 0.5f;
                const bool scanLook = e.id == "absent.glowscan" && Value(e, defaults, "style", 0, t, 0) > 0.5f;
                const bool darkLook = e.id == "absent.darkglow" && Value(e, defaults, "style", 0, t, 0) > 0.5f;
                const bool deepLook = e.id == "absent.deepglow" && Value(e, defaults, "style", 0, t, 0) > 0.5f;
                const bool unsharp = e.id == "absent.unsharpmask" && (Value(e, defaults, "showMask", 0, t, 0) > 0.5f ||
                                     std::fabs(Value(e, defaults, "amount", 0, t, 0.5f)) > 0.0005f);
                const float unsharpSigma = unsharp ? std::max(Value(e, defaults, "blurRadius", 0, t, 0), 0.0f) * 62.5f * std::min(sceneW, sceneH) / 1080.0f : 0;
                const float blur = e.id == "absent.softglow" ? Value(e, defaults, "diffusion", 0, t, 0.1f) * 180 + 3
                                   : e.id == "absent.feather" ? Value(e, defaults, "strength", 0, t, 0.15f) * 283.333f
                                   : e.id == "absent.ominoglass" ? Value(e, defaults, "bevel", 0, t, 0.1f) * 100
                                   : scanLook ? 3 * std::max(Value(e, defaults, "smoothing", 0, t, 0.05f), 0.0f) * kGlowScanSmoothing * std::min(area.width(), area.height())
                                                              : Value(e, defaults, "blur", 0, t, 0);
                const float sigma = e.id == "absent.unsharpmask"
                                        ? unsharpSigma > 0.05f ? unsharpSigma : 0
                                    : spread >= 0 ? std::max(spread, 0.02f) * kEdgeSpread * std::hypot(sceneW, sceneH)
                                    : edgeLook    ? 40 * std::pow(std::max(Value(e, defaults, "strength", 0, t, 0.1f), 0.0f), 0.8f) * std::max({sceneW, sceneH, 1.0f}) / 1080.0f
                                    : scanLook && blur < 3 * kGlowScanSharp ? 0
                                                  : std::max(blur, 0.0f) / 3;
                const bool passLook = e.id == "absent.innerblur" && Value(e, defaults, "style", 0, t, 0) > 0.5f;
                auto blurOf = [&](sk_sp<SkImageFilter> source) {
                    if (passLook) {
                        const int passes = (int)std::lround(std::clamp(Value(e, defaults, "iterations", 0, t, 2), 1.0f, 20.0f));
                        const float reach = std::min(std::max(Value(e, defaults, "blur", 0, t, 0), 0.0f) / passes, 128.0f * tZoom);
                        if (!(reach > 0)) return source;
                        for (int i = 0; i < passes; i++) source = BoxPass(BoxPass(source, reach, {1, 0}, {-0.5f * tZoom, 0}), reach, {0, 1}, {0, -0.5f * tZoom});
                        return source;
                    }
                    return sigma > 0 ? SkImageFilters::Blur(sigma, sigma, SkTileMode::kDecal, source) : source;
                };
                if (d->brightPass) {
                    const float cut = Value(e, defaults, "threshold", 0, t, 0);
                    const float hard = e.id == "absent.lightglow" && Value(e, defaults, "style", 0, t, 0) > 0.5f ? 50.0f : 1.0f;
                    const float luma[5] = {0.2126f * hard, 0.7152f * hard, 0.0722f * hard, 0.0f, -cut * hard};
                    const float rows[20] = {luma[0], luma[1], luma[2], luma[3], luma[4], luma[0], luma[1], luma[2], luma[3], luma[4],
                                            luma[0], luma[1], luma[2], luma[3], luma[4], 0, 0, 0, 1, 0};
                    names.push_back("bright");
                    inputs.push_back(blurOf(SkImageFilters::ColorFilter(SkColorFilters::Matrix(rows), f)));
                }
                if (d->plainBlur) {
                    names.push_back("blurred");
                    if (e.id == "absent.mattechoker" && Value(e, defaults, "method", 0, t, 0) > 0.5f) {
                        const float radius = std::max(Value(e, defaults, "blur", 0, t, 0), 0.0f);
                        const float feather = 2 * radius * Value(e, defaults, "softness", 0, t, 0);
                        auto eroded = SkImageFilters::Erode(radius, radius, f);
                        inputs.push_back(feather > 0 ? SkImageFilters::Blur(feather, feather, SkTileMode::kDecal, eroded) : eroded);
                    } else if (edgeLook && Value(e, defaults, "hardEdges", 0, t, 0) >= 1) {
                        inputs.push_back(BlankFilter());
                    } else if (edgeLook) {
                        SkRect frame = SkRect::MakeXYWH(-area.left(), -area.top(), sceneW, sceneH);
                        const float edgeReach = std::max(Value(e, defaults, "smoothing", 0, t, 5), 0.0f) * 1.5f + 3 * sigma + 8;
                        SkRect visible = tVisible.makeOffset(-area.left(), -area.top()).makeOutset(edgeReach, edgeReach);
                        if (stepCrops && k < stepCrops->size()) {
                            SkRect tightVis = (*stepCrops)[k].makeOutset(edgeReach, edgeReach);
                            if (tightVis.isFinite() && !tightVis.isEmpty()) visible.intersect(tightVis);
                        }
                        if (visible.isFinite() && !visible.isEmpty() && !frame.intersect(visible)) frame = SkRect::MakeXYWH(visible.left(), visible.top(), 1, 1);
                        const sk_sp<SkImageFilter> lit = EdgeGlowEdges(Value(e, defaults, "smoothing", 0, t, 5), Value(e, defaults, "threshold", 0, t, 0.7f),
                                                                       Value(e, defaults, "invert", 0, t, 0) > 0.5f, frame, f);
                        inputs.push_back(blurOf(SkImageFilters::Arithmetic(0, 0.5f, 0.5f, 0, true, SkImageFilters::Crop(frame, SkTileMode::kClamp, lit),
                                                                           SkImageFilters::Crop(frame, SkTileMode::kMirror, lit))));
                    } else if (darkLook) {
                        const float k = 50.0f, cut = Value(e, defaults, "threshold", 0, t, 0.3f) * k;
                        const float rows[20] = {-0.2126f * k, -0.7152f * k, -0.0722f * k, 0, cut, -0.2126f * k, -0.7152f * k, -0.0722f * k, 0, cut,
                                                -0.2126f * k, -0.7152f * k, -0.0722f * k, 0, cut, 0, 0, 0, 1, 0};
                        SkMatrix down = SkMatrix::Scale(0.5f, 0.5f);
                        down.postTranslate(area.left() * 0.5f - std::floor(area.left() * 0.5f), area.top() * 0.5f - std::floor(area.top() * 0.5f));
                        auto dark = SkImageFilters::ColorFilter(SkColorFilters::Matrix(rows),
                                                                SkImageFilters::MatrixTransform(down, SkSamplingOptions(SkFilterMode::kLinear), f));
                        const float half = std::max(Value(e, defaults, "blur", 0, t, 0), 0.0f) * kDarkGlowSpread;
                        inputs.push_back(half > 0 ? SkImageFilters::Blur(half, half, SkTileMode::kDecal, dark) : dark);
                    } else if (spread >= 0 || ((e.id == "absent.fringeclean" || e.id == "absent.glass") && Value(e, defaults, "style", 0, t, 0) > 0.5f)) {
                        inputs.push_back(blurOf(SkImageFilters::Crop(SkRect::MakeXYWH(-area.left(), -area.top(), sceneW, sceneH), SkTileMode::kClamp, f)));
                    } else if (e.id == "absent.feather" && Value(e, defaults, "style", 0, t, 0) > 0.5f) {
                        inputs.push_back(FeatherAlpha(f, blur, Value(e, defaults, "iter", 0, t, 3),
                                                      SkRect::MakeXYWH(-area.left(), -area.top(), sceneW, sceneH)));
                    } else if (deepLook) {
                        deepLight = DeepGlowLight(f, Value(e, defaults, "threshold", 0, t, 0.5f), Value(e, defaults, "knee", 0, t, 0.3f));
                        const float core = std::max(Value(e, defaults, "blur", 0, t, 0), 0.0f) / 10;
                        inputs.push_back(core > 0 ? glowBlur(core) : deepLight);
                    } else inputs.push_back(blurOf(f));
                }
            }
            if (b.effect()->findChild("edges")) {
                names.push_back("edges");
                inputs.push_back(RimField(f, RimReach(rim, tiled, fromTile), std::max(tPixel, 0.0001f)));
            }
            if (d->wide) {
                const float sigma = std::max(Value(e, defaults, "blur", 0, t, 0), 0.0f) / 3;
                names.push_back("wide");
                inputs.push_back(glowBlur(sigma));
                names.push_back("wider");
                inputs.push_back(glowBlur(sigma * 3));
            }
            if (d->backdrop) {
                names.push_back("backdrop");
                const bool unusedBackdrop = e.id == "absent.displacementmap" && Value(e, defaults, "map", 0, t, 0) > 0.5f;
                inputs.push_back(unusedBackdrop ? BlankFilter() : nullptr);
            }
            if (d->below) {
                names.push_back("below");
                inputs.push_back(below ? below : BlankFilter());
            }
            if (d->extent) {
                sk_sp<SkImageFilter> reach = ExtentFilter(area.width(), area.height(), Value(e, defaults, "angle", 0, t, 0), f);
                names.push_back("extent");
                inputs.push_back(reach ? reach : BlankFilter());
            }
            const bool wholeBlur = e.id == "absent.edgeglow" && Value(e, defaults, "style", 0, t, 0) <= 0.5f;
            const float stepRadius = stepRadii && k < stepRadii->size() && !wholeBlur ? std::min((*stepRadii)[k], reach) : reach;
            const float radius = d->pointwise ? 0.0f : (int)k <= lastWrap ? wrapReach : WrapsLayer(e.id) ? reach + Past(whole(k), kept(k)) : stepRadius;
            if (layer.passed || (layer.projected && tZoom < 1)) {
                for (auto& input : inputs) if (input) input = SkImageFilters::Crop(bounds, input);
            }
            f = inputs.size() == 1 ? SkImageFilters::RuntimeShader(b, radius, "image", inputs[0])
                                   : SkImageFilters::RuntimeShader(b, radius, names.data(), inputs.data(), (int)inputs.size());
            if (backdropTiles && f) {
                f = f->makeWithLocalMatrix(SkMatrix::Translate(copied.left(), copied.top()));
                backdropWindow = Budgeted(bounds.makeOutset(reach, reach), bounds, SkMatrix::Scale(tPixel, tPixel), kWrapPixels);
            }
            if (cells) f = SkImageFilters::Crop(box, f);
            cropGroupTiles = cropGroupTiles || (e.id == "absent.tiles" && InsideGroup() && !layer.projected && layer.id != tWideLayer);
        } else {
            continue;
        }
        f = SkImageFilters::Crop(kept(k), f);
        any = true;
    }
    flushColor();
    if (cropGroupTiles && any) f = SkImageFilters::Crop(SkRect::MakeXYWH(-area.left(), -area.top(), sceneW, sceneH), f);
    if (!backdropWindow.isEmpty()) f = SkImageFilters::Crop(bounds, f);
    return any && f ? f->makeWithLocalMatrix(SkMatrix::Translate(area.left(), area.top())) : nullptr;
}

bool EffectRuntime::draw(SkCanvas* canvas, const Scene& scene, const Layer& layer, double timeMs, const SkRect& area, const SkMatrix& placed,
                         const std::function<void(SkCanvas*)>& source, const std::function<void(SkCanvas*)>& below, const Grab& grab,
                         const Upload& upload, float sourceInset, const std::function<void(SkCanvas*)>& over) const {
    struct Keep {
        Upload upload = tUpload;
        float pixel = tPixel, scale = tEffectScale, zoom = tZoom;
        SkRect visible = tVisible;
        bool near = tNearFrame;
        bool deep = tDeep;
        ~Keep() { tUpload = std::move(upload); tPixel = pixel; tEffectScale = scale; tZoom = zoom; tVisible = visible; tNearFrame = near; tDeep = deep; }
    } keep;
    tUpload = upload;
    tZoom = tZoomNext > 0 ? tZoomNext : 1;
    tZoomNext = 0;
    tEffectScale = tZoom != 1 ? tZoom : tOuter > 0 ? tOuter : 1;
    tPixel = tOuter > 0 ? tOuter : canvas->getTotalMatrix().getMinScale();
    tOuter = 0;
    const float sceneW = scene.width * tZoom, sceneH = scene.height * tZoom;
    const float when = layer.localTime(timeMs);
    if (std::all_of(layer.effects.begin(), layer.effects.end(), [&](const LayerEffect& e) { return e.hidden || (e.id == "absent.crop" && !(e.value("feather", when, 0) > 0)); })) {
        const SkMatrix outside = canvas->getTotalMatrix();
        canvas->save();
        canvas->concat(placed);
        for (size_t k = 0; k < layer.effects.size(); k++) {
            const LayerEffect& e = layer.effects[k];
            const float radius = std::clamp(e.value("radius", when, 0), 0.0f, 1.0f);
            if (e.hidden || std::max({e.value("left", when, 0), e.value("top", when, 0), e.value("right", when, 0), e.value("bottom", when, 0), radius}) <= 0) continue;
            const SkRect box = CroppedBox(layer, when, k + 1);
            const float r = radius * std::min(box.width(), box.height()) / 2;
            canvas->clipPath(SkPath::RRect(box, r, r), true);
        }
        canvas->setMatrix(outside);
        source(canvas);
        canvas->restore();
        return true;
    }
    const SkMatrix device = canvas->getTotalMatrix();
    const float ds = device.getScaleX();
    const bool even = device.isScaleTranslate() && ds > 0 && std::abs(device.getScaleY() - ds) < 1e-4f * ds;
    bool sharp = even && ds < 0.999f;
    bool first = true, insetSource = false;
    for (const LayerEffect& e : layer.effects) {
        if (!sharp || e.hidden) continue;
        const Definition* d = find(e.id);
        const float lt = layer.localTime(timeMs);
        static const std::array<std::string_view, 5> kSharp = {"absent.hexgrid", "absent.hexagontilerotate", "absent.star", "absent.glowscan", "absent.cross"};
        const bool cube = d && layer.alight && e.id == "absent.box" && Value(e, &d->defaults, "faceStyle", 0, lt, 0) > 0.5f;
        const bool card = d && layer.alight && e.id == "absent.flip" && Value(e, &d->defaults, "style", 0, lt, 0) > 0.5f;
        if (first) insetSource = cube || card;
        first = false;
        sharp = d && (cube || card || (layer.alight && std::find(kSharp.begin(), kSharp.end(), e.id) != kSharp.end()) ||
                      (e.id == "absent.pagecurl" && Value(e, &d->defaults, "space", 0, lt, 0) > 0.5f) ||
                      (e.id == "absent.tunnel" && Value(e, &d->defaults, "style", 0, lt, 0) > 0.5f && Value(e, &d->defaults, "wrapStyle", 0, lt, 0) > 0.5f));
    }
    float z = ds;
    const auto shrinks = [&](const std::string& id) { const Definition* d = find(id); return d && d->shrinks; };
    const auto zooms = [&](bool small, const std::function<bool(const std::string&)>& also = nullptr) {
        return ZoomsSharp(layer, when, small, [&](const std::string& id) { const Definition* d = find(id); return d ? &d->defaults : nullptr; }, also);
    };
    const bool small = !sharp && even && ds < 0.8f && tZoom == 1 && SmallEffects() && !layer.projected && zooms(true, shrinks);
    sharp = sharp || small;
    SkRect frame = SkRect::MakeWH(sceneW, sceneH);
    if (InsideGroup() && area.isFinite()) frame.join(area);
    const auto wrapAt = std::find_if(layer.effects.begin(), layer.effects.end(), [](const LayerEffect& e) { return !e.hidden && WrapsLayer(e.id); });
    const bool lit = std::any_of(layer.effects.begin(), layer.effects.end(), [](const LayerEffect& e) { return !e.hidden && e.id == light::kId; });
    const bool deep = layer.projected || canvas->getTotalMatrix().hasPerspective();
    const float largest = std::min(LargestPicture(canvas), 16384.0f);
    if (lit ? deep : layer.projected && wrapAt != layer.effects.end()) {
        SkRect plane = canvas->getLocalClipBounds();
        if (plane.intersect(frame.makeOutset(frame.width() / 2, frame.height() / 2))) frame.join(plane);
    } else if (layer.projected && layer.kind == "embedScene") {
        SkRect content = DrawnBounds(layer, timeMs, placed);
        if (content.isFinite() && content.intersect(canvas->getLocalClipBounds()) && content.intersect(frame.makeOutset(frame.width(), frame.height()))) {
            const auto fit = [&](float from, float to, float* low, float* high) {
                const float before = std::max(from - *low, 0.0f), after = std::max(*high - to, 0.0f), room = std::max(largest - 8 - (to - from), 0.0f);
                const float part = before + after > room ? room / (before + after) : 1;
                *low = from - before * part;
                *high = to + after * part;
            };
            fit(frame.fLeft, frame.fRight, &content.fLeft, &content.fRight);
            fit(frame.fTop, frame.fBottom, &content.fTop, &content.fBottom);
            frame.join(content);
        }
    }
    const bool vast = !sharp && layer.projected && tZoom == 1 && !placed.hasPerspective() && wrapAt == layer.effects.end() &&
                      (layer.passed || std::max(frame.width(), frame.height()) > largest);
    const bool close = vast && zooms(true);
    bool plain = true;
    if (vast || (!sharp && even && ds > 1.001f && tZoom == 1 && !FastShutterBlur() && !InsideGroup() && !layer.projected && zooms(false))) {
        SkRect need = vast ? frame : area, shown = canvas->getLocalClipBounds(), wanted = shown, all = shown;
        if (vast && !shown.intersect(WorldView() ? shown : frame)) return true;
        bool known = true, inPlace = !layer.passed;
        for (auto it = layer.effects.rbegin(); known && it != layer.effects.rend(); ++it) {
            const LayerEffect& e = *it;
            if (e.hidden || e.id == kLift || e.id == "absent.motionblur" || e.id == "absent.shutterblur" || MotionEffect(e.id) || RepeatEffect(e.id) || CopiesEffect(e.id)) continue;
            const Definition* d = find(e.id);
            inPlace = inPlace && (!(d && d->shader) || d->pointwise);
            known = takes(layer, e, when, area, placed, scene, &wanted);
            all.join(wanted);
        }
        const auto pixels = [](const SkRect& r) { return r.width() * r.height(); };
        if (!known || need.intersect(all.makeOutset(2, 2))) {
            const bool chip = canvas->recordingContext() || canvas->recorder();
            const float longest = std::max({need.width(), need.height(), 1.0f});
            if (vast && !close && !inPlace && chip) return true;
            const float budget = close ? std::max(kZoomPixels / 4, 4 * sceneW * sceneH) : chip ? kZoomPixels : kZoomPixels / 4;
            const float side = close ? std::min(largest - 8, std::max(kZoomSide, 2 * std::max(sceneW, sceneH))) : kZoomSide;
            plain = vast && (!close || inPlace);
            z = plain ? 1 : std::min({close ? 1 : ds, side / longest, std::sqrt(budget / std::max(pixels(need), 1.0f))});
            sharp = close ? z < 1 : z > 1.001f;
        }
    }
    if (sharp) {
        const SkMatrix resized = SkMatrix::Scale(z, z);
        SkMatrix texture = resized;
        const float span = std::max(area.width(), area.height());
        const float inset = insetSource && layer.fillType == "media" && layer.shape == ".rect" && span > 2 ? 1 / span : 0;
        if (inset > 0) {
            const float scale = 1 - inset;
            texture.preScale(scale, scale, area.centerX(), area.centerY());
        }
        const auto up = [](const std::function<void(SkCanvas*)>& f, const SkMatrix& matrix) {
            return f ? std::function<void(SkCanvas*)>([matrix, &f](SkCanvas* c) {
                const float zoom = tZoom;
                tZoom = 1;
                c->save();
                c->concat(matrix);
                f(c);
                c->restore();
                tZoom = zoom;
            }) : f;
        };
        canvas->save();
        canvas->scale(1 / z, 1 / z);
        (z > 1 || small || close ? tZoomNext : tOuter) = z;
        const bool done = draw(canvas, scene, layer, timeMs, resized.mapRect(area), resized * placed, up(source, texture), up(below, resized),
                               grab, upload, inset, up(over, resized));
        canvas->restore();
        return done;
    }
    tVisible = canvas->getLocalClipBounds();
    tNearFrame = false;
    tDeep = deep;
    const bool wide = layer.id == tWideLayer && !(wrapAt != layer.effects.end() && Bent(layer, when, timeMs));
    if ((wide || (lit && !deep && InsideGroup())) && tVisible.isFinite()) frame.join(tVisible);
    const bool zoomed = tZoom > 1 || (layer.projected && (tZoom < 1 || !plain));
    if ((InsideGroup() || zoomed) && !WorldView() && (zoomed || !layer.projected) && tVisible.isFinite() && !tVisible.isEmpty()) {
        const float lt = layer.localTime(timeMs);
        SkRect need = tVisible, wanted = tVisible;
        bool known = true;
        for (auto it = layer.effects.rbegin(); known && it != layer.effects.rend(); ++it) {
            const LayerEffect& e = *it;
            if (e.hidden || e.id == kLift || e.id == "absent.motionblur" || e.id == "absent.shutterblur" || MotionEffect(e.id) || RepeatEffect(e.id) || CopiesEffect(e.id)) continue;
            known = takes(layer, e, lt, area, placed, scene, &wanted);
            need.join(wanted);
        }
        const float margin = std::max(tVisible.width(), tVisible.height());
        const auto pixels = [](const SkRect& r) { return r.width() * r.height(); };
        SkRect near = tVisible.makeOutset(margin, margin), tight = need.makeOutset(2, 2);
        if (known && (zoomed || pixels(tight) <= pixels(near))) near = tight.intersect(frame) ? tight : frame;
        else if (known) near.intersect(tight);
        if ((known || !zoomed) && near.isFinite() && pixels(frame) > pixels(near) && near.intersect(frame)) {
            frame = near;
            tNearFrame = true;
        }
    }
    const SkRect visibleHere = tVisible;
    const bool nearHere = tNearFrame;
    const auto chained = [&](auto&&... args) {
        tVisible = visibleHere;
        tNearFrame = nearHere;
        tDeep = deep;
        return this->chain(std::forward<decltype(args)>(args)...);
    };
    SkRect bounds = WorldView() ? canvas->getLocalClipBounds() : frame;
    if (WorldView() && deep && !bounds.intersect(frame.makeOutset(frame.width() / 2, frame.height() / 2))) bounds = frame;
    std::vector<int> lifts;
    for (size_t i = 0; i < layer.effects.size(); i++) {
        if (!layer.effects[i].hidden && layer.effects[i].id == kLift) lifts.push_back((int)i);
    }
    const int lift = lifts.empty() ? -1 : lifts.back();
    const float t = layer.localTime(timeMs);
    const SkRect at = area.isEmpty() ? bounds : area;
    const SkRect local = bounds.makeOffset(-at.left(), -at.top());
    auto record = [&](const std::function<void(SkCanvas*)>& draw, SkRect* bounded = nullptr, float outset = 0, const SkRect* cull = nullptr) {
        const ShownScale onScreen(device);
        const SkRect box = cull ? *cull : local.makeOutset(outset, outset);
        const auto take = [&](SkBBHFactory* sorted) {
            SkPictureRecorder recorder;
            SkCanvas* c = recorder.beginRecording(box, sorted);
            c->translate(-at.left(), -at.top());
            const Shifted shifted(c, {-at.left(), -at.top()}, canvas);
            draw(c);
            return recorder.finishRecordingAsPicture();
        };
        SkRTreeFactory tight;
        const int64_t tilted = TiltedDraws();
        sk_sp<SkPicture> picture = take(bounded ? &tight : nullptr);
        if (bounded && TiltedDraws() != tilted) picture = take(nullptr);
        SkRect drawn = bounded ? (picture->cullRect().isEmpty() ? SkRect::MakeEmpty() : picture->cullRect().makeOutset(2, 2)) : box;
        if (bounded && layer.kind == "embedScene" && !drawn.isEmpty()) drawn.join(SkRect::MakeWH(at.width(), at.height()));
        if (bounded) *bounded = drawn.isEmpty() ? SkRect::MakeEmpty() : drawn.makeOffset(at.left(), at.top());
        return SkImageFilters::Picture(std::move(picture), drawn);
    };
    const auto& siblings = layer.sight.layers ? *layer.sight.layers : EffectSiblings() ? *EffectSiblings() : scene.layers;
    const auto boned = [&](const LayerEffect& e) { return bones::Pose(e, layer, siblings, layer.sight.layer ? *layer.sight.layer : layer, timeMs); };
    const auto pieces = [&](const LayerEffect& e) {
        if (e.hidden || !(at.width() > 0 && at.height() > 0)) return false;
        if (e.id == bones::kId) return bones::Moved(boned(e));
        if (scenes3d::IsEffect(e.id)) return true;
        if (!pieces3d::IsEffect(e.id)) return false;
        if (e.id != "absent.fracture3d") return true;
        const Definition* d = find(e.id);
        return Value(e, d ? &d->defaults : nullptr, "progress", 0, t, 0) > 0 || Orientation(layer, timeMs) != SkM44();
    };
    if (lift < 0 && std::any_of(layer.effects.begin(), layer.effects.end(), pieces)) {
        std::function<void(SkCanvas*)> current = source;
        int from = 0, last = -1;
        depth::Pass* const pass = depth::Active() && depth::Active()->target == &layer ? depth::Active() : nullptr;
        for (int k = 0; k < (int)layer.effects.size(); k++) {
            if (pieces(layer.effects[k])) last = k;
        }
        for (int k = 0; k < (int)layer.effects.size(); k++) {
            const LayerEffect& e = layer.effects[k];
            if (!pieces(e)) continue;
            const Definition* d = find(e.id);
            float step = std::max(1.0f, std::max(at.width(), at.height()) / 2048.0f);
            if (e.id == "absent.scatter3d") {
                const int depth = std::clamp((int)std::round(Value(e, d ? &d->defaults : nullptr, "depth", 0, t, 1)), 1, 16);
                step = std::max({step, std::clamp(Value(e, d ? &d->defaults : nullptr, "spacing", 0, t, 24), 1.0f, 10000.0f),
                                 std::sqrt(at.width() * at.height() * depth / (20000 * 0.85f))});
                while ((int64_t)std::max(1, (int)std::ceil(at.width() / step)) * std::max(1, (int)std::ceil(at.height() / step)) * depth > 20000) step *= 1.05f;
            }
            const bool rigged = e.id == bones::kId;
            const bones::Grid grid = rigged ? bones::GridFor(at, (int)std::lround(Value(e, d ? &d->defaults : nullptr, "detail", 0, t, 48))) : bones::Grid{};
            const int width = rigged ? grid.across * bones::kMaskCell : std::max(1, (int)std::ceil(at.width() / step));
            const int height = rigged ? grid.down * bones::kMaskCell : std::max(1, (int)std::ceil(at.height() / step));
            sk_sp<SkImageFilter> before = chained(scene, layer, timeMs, at, bounds, local, placed, nullptr, nullptr, k, from);
            std::vector<uint8_t> pixels;
            const auto shown = [&](SkCanvas* c) {
                if (before) {
                    SkPaint p;
                    p.setImageFilter(before);
                    c->saveLayer(&bounds, &p);
                    current(c);
                    c->restore();
                } else current(c);
            };
            if (scenes3d::IsEffect(e.id)) {
                const std::vector<int64_t> pages = scenes3d::TurnsPages(e.id) ? GroupPages(layer) : std::vector<int64_t>();
                const bool book = pages.size() > 1 && from == 0;
                SkMatrix home;
                if (!placed.invert(&home)) return true;
                if (book) home.postTranslate(layer.innerWidth / 2.0f, layer.innerHeight / 2.0f);
                const SkRect own = CroppedBox(layer, t, k);
                const bool blends = std::any_of(layer.inner().begin(), layer.inner().end(), [](const Layer& c) { return !c.blending.empty() && c.blending != "normal"; });
                scenes3d::Pages sheets;
                sheets.count = book ? (int)pages.size() : 1;
                sheets.same = !book;
                sheets.box = [&](int i) { return book ? PageBounds(layer, pages[(size_t)i]) : own; };
                sheets.draw = [&](SkCanvas* c, int i) {
                    std::optional<PageScope> only;
                    if (book) only.emplace(layer.id, pages[(size_t)i]);
                    c->concat(home);
                    if (blends) c->saveLayer(nullptr, nullptr);
                    shown(c);
                    if (blends) c->restore();
                };
                const auto value = [&](const char* name, int i, float fallback) { return Value(e, d ? &d->defaults : nullptr, name, i, t, fallback); };
                const scenes3d::Stage stage{placed, own, OwnOrientation(layer, timeMs), tPixel};
                if (k == last && !pass && !chained(scene, layer, timeMs, at, bounds, local, placed, nullptr, nullptr, -1, k + 1)) {
                    scenes3d::Draw(canvas, canvas, e.id, value, stage, sheets);
                    return true;
                }
                SkPictureRecorder recorder;
                scenes3d::Draw(recorder.beginRecording(bounds), canvas, e.id, value, stage, sheets);
                const sk_sp<SkPicture> result = recorder.finishRecordingAsPicture();
                current = [result](SkCanvas* c) { c->drawPicture(result); };
                from = k + 1;
                continue;
            }
            const auto capture = [&](SkCanvas* c) {
                if (rigged) c->scale(bones::kMaskCell / grid.cell, bones::kMaskCell / grid.cell);
                else c->scale((float)width / at.width(), (float)height / at.height());
                c->translate(-at.left(), -at.top());
                shown(c);
            };
            bool ok = grab && grab(width, height, capture, &pixels);
            if (!grab) {
                const SkImageInfo info = SkImageInfo::Make(width, height, kRGBA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
                sk_sp<SkSurface> surface = SkSurfaces::Raster(info);
                if (surface) {
                    surface->getCanvas()->clear(SK_ColorTRANSPARENT);
                    capture(surface->getCanvas());
                    pixels.resize((size_t)width * height * 4);
                    ok = surface->readPixels(info.makeAlphaType(kUnpremul_SkAlphaType), pixels.data(), (size_t)width * 4, 0, 0);
                }
            }
            if (!ok || pixels.size() != (size_t)width * height * 4) return false;
            sk_sp<SkImage> image;
            if (e.id == "absent.fracture3d") {
                image = OnGpu(Rgba(width, height, pixels.data(), kUnpremul_SkAlphaType, SkColorSpace::MakeSRGB()));
                if (!image) return false;
            }
            const auto value = [&](const char* name, int i, float fallback) { return Value(e, d ? &d->defaults : nullptr, name, i, t, fallback); };
            if (rigged) {
                SkMatrix joints = placed;
                if (e.owner && !EffectOwnerMatrix(e.owner, timeMs, &joints)) return false;
                const ShownScale onScreen(device);
                SkPictureRecorder recorder;
                shown(recorder.beginRecording(at));
                const sk_sp<SkPicture> skin = recorder.finishRecordingAsPicture();
                bones::Draw(recorder.beginRecording(bounds), boned(e), joints, at, grid, pixels, value("softness", 0, 0.4f), value("reach", 0, 1.0f), skin);
                const sk_sp<SkPicture> result = recorder.finishRecordingAsPicture();
                current = [result](SkCanvas* c) { c->drawPicture(result); };
                from = k + 1;
                continue;
            }
            const bool handing = pass && k == last;
            SkPictureRecorder recorder;
            SkCanvas* out = handing ? canvas : recorder.beginRecording(bounds);
            const auto& sourceLayers = layer.sight.layers ? *layer.sight.layers : EffectSiblings() ? *EffectSiblings() : scene.layers;
            const Layer& original = layer.sight.layer ? *layer.sight.layer : layer;
            const Placement world = EffectivePlacement(sourceLayers, original, timeMs);
            const LightSet lights = SceneLights(sourceLayers, timeMs);
            const SkM44 orientation = Orientation(layer, timeMs);
            PieceView view;
            view.origin = {world.location.x(), world.location.y(), world.z};
            SeenPieces(layer, timeMs, at.center(), orientation, &view);
            const SkPoint anchor = placed.mapPoint(world.pivot);
            const SkV4 shift = orientation.map(at.centerX() - anchor.fX, at.centerY() - anchor.fY, 0, 0);
            view.shift = {shift.x, shift.y, shift.z};
            pieces3d::Draw(out, e.id, at, orientation, value, pixels, width, height, image.get(), lights, view, handing ? pass : nullptr);
            if (handing) return true;
            sk_sp<SkPicture> result = recorder.finishRecordingAsPicture();
            current = [result](SkCanvas* c) { c->drawPicture(result); };
            from = k + 1;
        }
        SkPictureRecorder recorder;
        SkCanvas* out = pass ? recorder.beginRecording(bounds) : canvas;
        SkPaint paint;
        paint.setImageFilter(chained(scene, layer, timeMs, at, bounds, local, placed, nullptr, nullptr, -1, from));
        out->saveLayer(&bounds, &paint);
        current(out);
        out->restore();
        if (pass) pass->picture(recorder.finishRecordingAsPicture(), canvas->getTotalMatrix(), pass->depth);
        return true;
    }
    const bool seesBehind = lift < 0 && layer.id != tGlowPart.layer && behind(layer), bent = lift < 0 && Bent(layer, t, timeMs);
    const float margin = bent ? std::max({sceneW, sceneH, bounds.width(), bounds.height()}) : 0;
    const bool capture = !bent && lift < 0 && captures(layer);
    SkRect window = capture ? Budgeted(SkRect::MakeWH(at.width(), at.height()), local, canvas->getTotalMatrix(), kWrapPixels) : SkRect::MakeEmpty();
    const auto orients = [&](const LayerEffect& e) {
        const Definition* d = e.hidden ? nullptr : find(e.id);
        return d && d->shader && d->shader->findUniform("orient");
    };
    if (capture && !window.isEmpty() && std::none_of(layer.effects.begin(), layer.effects.end(), [](const LayerEffect& e) { return !e.hidden && WrapsLayer(e.id); }) &&
        std::all_of(layer.effects.begin(), layer.effects.end(), [&](const LayerEffect& e) {
            if (!orients(e)) return true;
            if (e.id != "absent.flip") return false;
            const Definition* d = find(e.id);
            const auto v = [&](const char* name, int i, float fallback) { return Value(e, d ? &d->defaults : nullptr, name, i, t, fallback); };
            const float mode = v("texMode", 0, 0), anchor = v("texAnchor", 0, 0);
            const bool plainTiles = mode > 1.5f && v("texRepeatX", 0, 1) == 1 && v("texRepeatY", 0, 1) == 1 && v("texAngle", 0, 0) == 0 &&
                                    v("texOffset", 0, 0) == 0 && v("texOffset", 1, 0) == 0 && v("texCrop", 0, 1) == 1 && anchor == std::round(anchor);
            return (mode < 0.5f || plainTiles) && v("style", 0, 0) <= 0.5f && v("position", 0, 0) == 0 && v("position", 1, 0) == 0 &&
                   v("pivot", 0, 0) == 0 && v("pivot", 1, 0) == 0;
        })) {
        SkPoint corners[4], turned[4];
        at.toQuad(corners);
        std::copy(corners, corners + 4, turned);
        float pad = Limit(canvas->getTotalMatrix(), 16), after = 0;
        bool past = false;
        for (const LayerEffect& e : layer.effects) {
            if (e.hidden) continue;
            if (orients(e)) { past = true; continue; }
            float r = INFINITY;
            SkRect around = bounds;
            (past ? after : pad) += takes(layer, e, t, area, placed, scene, &around, &r) ? r : INFINITY;
        }
        const SkRect seenArea = bounds.makeOutset(after, after);
        SkMatrix toCard;
        const bool projected = std::isfinite(pad) && std::isfinite(after) && turnCorners(layer, timeMs, turned);
        const bool rest = projected && std::equal(corners, corners + 4, turned, [](SkPoint a, SkPoint b) { return SkPoint::Distance(a, b) < 0.01f; });
        SkRect needed = SkRect::MakeEmpty();
        if (projected && !rest && toCard.setPolyToPoly({corners, 4}, {turned, 4})) {
            std::vector<SkPoint> seen = {{seenArea.left(), seenArea.top()}, {seenArea.right(), seenArea.top()}, {seenArea.right(), seenArea.bottom()}, {seenArea.left(), seenArea.bottom()}};
            SkPoint c = {0, 0};
            for (const SkPoint& q : turned) c += q * 0.25f;
            for (int i = 0; i < 4 && !seen.empty(); i++) {
                const SkPoint a = turned[i], b = turned[(i + 1) % 4];
                const auto side = [&](SkPoint q) { return (b.fX - a.fX) * (q.fY - a.fY) - (b.fY - a.fY) * (q.fX - a.fX); };
                const float inside = side(c) >= 0 ? 1.0f : -1.0f;
                std::vector<SkPoint> kept;
                for (size_t k = 0; k < seen.size(); k++) {
                    const SkPoint p = seen[k], q = seen[(k + 1) % seen.size()];
                    const float sp = side(p) * inside, sq = side(q) * inside;
                    if (sp >= 0) kept.push_back(p);
                    if ((sp >= 0) != (sq >= 0)) kept.push_back(p + (q - p) * (sp / (sp - sq)));
                }
                seen = std::move(kept);
            }
            SkMatrix fromCard;
            if (seen.size() >= 3 && toCard.invert(&fromCard)) {
                std::vector<SkPoint> flat;
                for (const SkPoint& q : seen) {
                    const SkPoint3 h = fromCard.mapPointToHomogeneous(q);
                    if (!(h.fZ > 1e-6f)) { flat.clear(); break; }
                    flat.push_back({h.fX / h.fZ, h.fY / h.fZ});
                }
                if (flat.size() >= 3 && !needed.setBoundsCheck({flat.data(), flat.size()})) needed = SkRect::MakeEmpty();
                const auto flip = std::find_if(layer.effects.begin(), layer.effects.end(), [](const LayerEffect& e) { return !e.hidden && e.id == "absent.flip"; });
                if (!needed.isEmpty() && flip != layer.effects.end()) {
                    const Definition* d = find(flip->id);
                    const float back = Value(*flip, d ? &d->defaults : nullptr, "back", 0, t, 0);
                    if (back > 0.5f && back <= 1.5f) needed.join(SkRect::MakeLTRB(at.left() + at.right() - needed.right(), needed.top(), at.left() + at.right() - needed.left(), needed.bottom()));
                }
            }
        }
        if (rest || !needed.isEmpty()) {
            SkRect tight = rest ? local.makeOutset(after, after) : needed.makeOffset(-at.left(), -at.top());
            if (!rest) pad += 0.05f * std::max(tight.width(), tight.height());
            tight.outset(pad, pad);
            if (std::isfinite(pad) && tight.intersect(window)) window = tight;
        }
    }
    SkRect drawn = SkRect::MakeEmpty();
    const float around = bent ? margin : reaches(layer) ? std::max(bounds.width(), bounds.height()) / 4 : 0;
    const auto eager = [&](const std::function<void(SkCanvas*)>& draw, SkRect* bounded, const SkRect& cull) -> sk_sp<SkImageFilter> {
        const SkMatrix m = canvas->getTotalMatrix();
        const std::function<void()>* outer = LayerBreak();
        const bool recorded = canvas->recordingContext() == nullptr;
        if (!m.isScaleTranslate() || (recorded && (canvas->recorder() == nullptr || outer == nullptr))) return nullptr;
        SkMatrix full = m;
        full.preTranslate(at.left(), at.top());
        SkMatrix inverse;
        const SkIRect dev = full.mapRect(cull).roundOut();
        if (dev.isEmpty() || !full.invert(&inverse)) return nullptr;
        const bool graphite = recorded && (SmallMemory() || (double)dev.width() * dev.height() * 16 * BlurSamples(layer, timeMs) > DeviceMemory() / 10.0);
        if (recorded && !graphite) return nullptr;
        const auto roomy = [](int side) { const int step = side > 1024 ? 256 : 64; return (side + step - 1) / step * step; };
        const SkImageInfo info = canvas->imageInfo().makeWH(roomy(dev.width()), roomy(dev.height())).makeAlphaType(kPremul_SkAlphaType);
        sk_sp<SkSurface> surface = graphite ? canvas->makeSurface(info) : SkSurfaces::RenderTarget(canvas->recordingContext(), skgpu::Budgeted::kYes, info);
        if (!surface) return nullptr;
        SkCanvas* c = surface->getCanvas();
        GrDirectContext* direct = graphite ? nullptr : canvas->recordingContext()->asDirectContext();
        const std::function<void()> step = [&] {
            if (outer) (*outer)();
            if (direct) direct->flushAndSubmit(surface.get(), SmallMemory() ? GrSyncCpu::kYes : GrSyncCpu::kNo);
        };
        SetLayerBreak(&step);
        const bool longSide = dev.width() >= dev.height();
        const int side = longSide ? dev.width() : dev.height();
        const int strips = SmallMemory() && !graphite ? std::clamp((int)std::ceil((float)dev.width() * (float)dev.height() / 1.5e6f), 1, 16) : 1;
        for (int i = 0; i < strips; i++) {
            const int from = side * i / strips, to = side * (i + 1) / strips;
            c->save();
            c->clipIRect(longSide ? SkIRect::MakeLTRB(from, 0, to, dev.height()) : SkIRect::MakeLTRB(0, from, dev.width(), to));
            c->translate(-dev.left(), -dev.top());
            c->concat(m);
            c->clipRect(cull.makeOffset(at.left(), at.top()));
            draw(c);
            c->restore();
            if (i + 1 < strips) step();
        }
        SetLayerBreak(outer);
        if (!graphite) step();
        sk_sp<SkImage> image = graphite ? surface->makeTemporaryImage() : surface->makeImageSnapshot();
        if (!image) return nullptr;
        const SkRect dst = inverse.mapRect(SkRect::Make(dev));
        SkRect shown = dst;
        if (!shown.intersect(cull)) shown = SkRect::MakeEmpty();
        if (layer.kind == "embedScene") shown.join(SkRect::MakeWH(at.width(), at.height()));
        if (bounded) *bounded = shown.isEmpty() ? SkRect::MakeEmpty() : shown.makeOffset(at.left(), at.top());
        return SkImageFilters::Image(std::move(image), SkRect::MakeWH(dev.width(), dev.height()), dst, SkSamplingOptions(SkFilterMode::kLinear));
    };
    sk_sp<SkImageFilter> content = seesBehind && capture && !window.isEmpty() ? eager(source, &drawn, window) : nullptr;
    if (!content) content = seesBehind ? record(source, &drawn, around, window.isEmpty() ? nullptr : &window) : nullptr;
    sk_sp<SkImageFilter> under = below && needs(layer, &Definition::below) ? record(below) : nullptr;
    const LayerEffect* adjustment = lift >= 0 ? &layer.effects[lift] : nullptr;
    const Definition* adjustmentType = adjustment ? find(adjustment->id) : nullptr;
    const auto setting = [&](const char* name) {
        return adjustment ? Value(*adjustment, adjustmentType ? &adjustmentType->defaults : nullptr, name, 0, t, 0) : 0.0f;
    };
    const float own = std::clamp(setting("mix"), 0.0f, 1.0f);
    const bool masked = setting("mask") > 0.5f, spill = setting("spill") > 0.5f;
    const bool punch = masked && spill && !layer.blending.empty() && layer.blending != "normal";
    if (lifts.size() > 1) {
        SkIRect taken = SkIRect::MakeEmpty(), subset = SkIRect::MakeEmpty();
        SkMatrix fromDevice = SkMatrix::I();
        sk_sp<SkImage> still = held(canvas, scene, layer, timeMs, bounds, &taken, &subset, &fromDevice);
        if (!still) {
            SkDevice* device = SkCanvasPriv::TopDevice(canvas);
            if (device && device->localToDevice().invert(&fromDevice)) {
                taken = device->localToDevice().mapRect(bounds).roundOut();
                const sk_sp<SkSpecialImage> snap = taken.intersect(SkIRect::MakeWH(device->width(), device->height())) ? device->snapSpecial(taken, true) : nullptr;
                if (snap) {
                    subset = snap->subset();
                    still = snap->asImage();
                }
            }
        }
        sk_sp<SkImageFilter> bgLocal = BlankFilter();
        if (still) {
            SkPictureRecorder bgRec;
            SkCanvas* bgC = bgRec.beginRecording(local);
            bgC->translate(-at.left(), -at.top());
            bgC->concat(fromDevice);
            bgC->drawImageRect(still, SkRect::Make(subset), SkRect::Make(taken), SkSamplingOptions(), nullptr, SkCanvas::kStrict_SrcRectConstraint);
            bgLocal = SkImageFilters::Picture(bgRec.finishRecordingAsPicture(), local);
        }
        const float earlyMargin = std::max({sceneW, sceneH, bounds.width(), bounds.height()});
        sk_sp<SkImageFilter> cur = record(source, nullptr, earlyMargin);
        int segStart = 0;
        for (int idx : lifts) {
            if (idx > segStart) {
                if (sk_sp<SkImageFilter> seg = chained(scene, layer, timeMs, at, bounds, local, placed, cur, under, idx, segStart)) {
                    cur = seg->makeWithLocalMatrix(SkMatrix::Translate(-at.left(), -at.top()));
                }
            }
            const LayerEffect& le = layer.effects[idx];
            const Definition* ld = find(le.id);
            const auto lv = [&](const char* name) { return Value(le, ld ? &ld->defaults : nullptr, name, 0, t, 0); };
            const float ownJ = std::clamp(lv("mix"), 0.0f, 1.0f);
            const bool maskedJ = lv("mask") > 0.5f;
            sk_sp<SkImageFilter> next = bgLocal;
            if (ownJ > 0) {
                sk_sp<SkImageFilter> fg = cur;
                if (ownJ < 1.0f) {
                    const float m[20] = {1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, ownJ, 0};
                    fg = SkImageFilters::ColorFilter(SkColorFilters::Matrix(m), std::move(fg));
                }
                next = SkImageFilters::Blend(SkBlendMode::kSrcOver, std::move(next), std::move(fg));
            }
            if (maskedJ) next = SkImageFilters::Blend(SkBlendMode::kDstIn, std::move(next), cur);
            cur = SkImageFilters::Crop(local, std::move(next));
            segStart = idx + 1;
        }
        if (over) cur = SkImageFilters::Blend(SkBlendMode::kSrcOver, std::move(cur), record(over, nullptr, earlyMargin));
        sk_sp<SkImageFilter> result = chained(scene, layer, timeMs, at, bounds, local, placed, cur, under, -1, lifts.back() + 1);
        if (!result) result = cur->makeWithLocalMatrix(SkMatrix::Translate(at.left(), at.top()));
        if (punch) {
            canvas->save();
            canvas->clipRect(bounds);
            canvas->drawColor(SK_ColorTRANSPARENT, SkBlendMode::kSrc);
            canvas->restore();
        }
        SkPaint outPaint;
        outPaint.setImageFilter(std::move(result));
        if (masked && spill) outPaint.setBlender(CopyBlender(punch));
        else outPaint.setBlendMode(SkBlendMode::kSrc);
        canvas->saveLayer(&bounds, &outPaint);
        canvas->restore();
        return true;
    }
    sk_sp<SkImageFilter> early;
    if (lift > 0) {
        const float margin = std::max({sceneW, sceneH, bounds.width(), bounds.height()});
        const bool flipsOnly = std::all_of(layer.effects.begin(), layer.effects.begin() + lift, [](const LayerEffect& e) { return e.hidden || e.id == "absent.flip"; });
        SkRect earlyDrawn;
        early = chained(scene, layer, timeMs, at, bounds, local, placed, record(source, flipsOnly ? &earlyDrawn : nullptr, margin), nullptr, lift);
    }
    const auto shaped = [&](SkCanvas* c) {
        if (!early) return source(c);
        SkPaint p;
        p.setImageFilter(early);
        c->saveLayer(&bounds, &p);
        c->restore();
    };
    const auto hole = [&](SkCanvas* c) {
        c->save();
        c->clipRect(bounds);
        c->drawColor(SK_ColorTRANSPARENT, SkBlendMode::kSrc);
        c->restore();
    };
    const auto adjust = [&](SkCanvas* c) {
        if (own > 0) {
            c->saveLayerAlphaf(&bounds, own);
            shaped(c);
            c->restore();
        }
        if (masked) {
            SkPaint mask;
            mask.setBlendMode(SkBlendMode::kDstIn);
            c->saveLayer(&bounds, &mask);
            shaped(c);
            c->restore();
        }
    };
    if (!seesBehind && diffusing(layer, lift, t) >= 0) {
        sk_sp<SkImage> image;
        sk_sp<SkSpecialImage> backdrop;
        SkRect imageGrid = SkRect::MakeEmpty(), region = bounds;
        float imageAngle = 0;
        SkRect imageClip = SkRect::MakeEmpty();
        SkMatrix fromDevice;
        SkIRect taken = SkIRect::MakeEmpty();
        int done = lift;
        bool failed = false;
        const auto bare = [&](int from, int to) {
            for (int j = std::max(from, 0); j < to; j++) {
                const Definition* dx = layer.effects[j].hidden ? nullptr : find(layer.effects[j].id);
                if (dx && (dx->shader || BuiltIn(layer.effects[j].id))) return false;
            }
            return true;
        };
        const auto capturePixels = [&](int w, int h, const std::function<void(SkCanvas*)>& paintFn, std::vector<uint8_t>* outPixels) {
            if (grab) return grab(w, h, paintFn, outPixels);
            const SkImageInfo info = SkImageInfo::Make(w, h, kRGBA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
            sk_sp<SkSurface> surface = SkSurfaces::Raster(info);
            if (!surface) return false;
            surface->getCanvas()->clear(SK_ColorTRANSPARENT);
            paintFn(surface->getCanvas());
            outPixels->resize((size_t)w * h * 4);
            return surface->readPixels(info.makeAlphaType(kUnpremul_SkAlphaType), outPixels->data(), (size_t)w * 4, 0, 0);
        };
        const auto drawPrior = [&](SkCanvas* c, SkFilterMode filter) {
            if (!image) return;
            if (std::fabs(imageAngle) > 0.01f) {
                c->save();
                c->clipRect(imageClip);
                c->translate(imageClip.centerX(), imageClip.centerY());
                c->rotate(imageAngle);
                c->translate(-imageClip.centerX(), -imageClip.centerY());
                c->drawImageRect(image, imageGrid, SkSamplingOptions(filter));
                c->restore();
            } else {
                c->drawImageRect(image, imageGrid, SkSamplingOptions(filter));
            }
        };
        const int first = diffusing(layer, lift, t);
        if (first >= 0 && lift < 0 && bare(0, first)) {
            SkRect measured;
            record(source, &measured);
            if (!region.intersect(measured)) region.setEmpty();
        }
        for (int k = first; k >= 0 && !failed; k = diffusing(layer, done, t)) {
            if (image) region = bare(done + 1, k) ? (imageClip.isEmpty() ? imageGrid : imageClip) : bounds;
            const LayerEffect& e = layer.effects[k];
            const Definition* d = find(e.id);
            const auto* defaults = d ? &d->defaults : nullptr;
            const bool isSort = e.id == "absent.pixelsort";
            if (!isSort && !grab) break;
            float cell = 1.0f;
            float sortAngle = 0.0f;
            bool sortVert = false;
            bool sortDesc = false;
            if (isSort) {
                const float scale = tPixel > 0 ? tPixel : 1.0f;
                cell = 1.0f / scale;
                const float maxSide = SmallDevice() ? 1024.0f : 2048.0f;
                if (region.width() / cell > maxSide) cell = region.width() / maxSide;
                if (region.height() / cell > maxSide) cell = region.height() / maxSide;
                const int dir = std::clamp((int)std::lround(Value(e, defaults, "direction", 0, t, 0)), 0, 2);
                sortDesc = Value(e, defaults, "order", 0, t, 0) > 0.5f;
                if (dir == 1) {
                    sortVert = true;
                } else if (dir == 2) {
                    float a = std::fmod(Value(e, defaults, "angle", 0, t, 0), 360.0f);
                    if (a < -180.0f) a += 360.0f;
                    if (a > 180.0f) a -= 360.0f;
                    if (std::fabs(a) < 0.01f) {
                    } else if (std::fabs(std::fabs(a) - 180.0f) < 0.01f) {
                        sortDesc = !sortDesc;
                    } else if (std::fabs(a - 90.0f) < 0.01f) {
                        sortVert = true;
                    } else if (std::fabs(a + 90.0f) < 0.01f) {
                        sortVert = true;
                        sortDesc = !sortDesc;
                    } else {
                        sortAngle = a;
                    }
                }
            } else {
                cell = std::clamp(std::round(Value(e, defaults, "pixel", 0, t, 1)), 1.0f, 256.0f);
            }
            const float snapOriginX = isSort ? 0.0f : at.left();
            const float snapOriginY = isSort ? 0.0f : at.top();
            const auto snap = [&](float v, float origin, bool up) { return origin + (up ? std::ceil((v - origin) / cell) : std::floor((v - origin) / cell)) * cell; };
            SkRect grid = SkRect::MakeLTRB(snap(region.left(), snapOriginX, false), snap(region.top(), snapOriginY, false),
                                           snap(region.right(), snapOriginX, true), snap(region.bottom(), snapOriginY, true));
            const SkRect clipRect = grid;
            if (std::fabs(sortAngle) > 0.01f) {
                const float rad = sortAngle * 0.01745329252f, ca = std::fabs(std::cos(rad)), sa = std::fabs(std::sin(rad));
                const float rw = ca * grid.width() + sa * grid.height(), rh = sa * grid.width() + ca * grid.height();
                const float maxSide = SmallDevice() ? 1024.0f : 2048.0f;
                if (rw / cell > maxSide) cell = rw / maxSide;
                if (rh / cell > maxSide) cell = rh / maxSide;
                const float cx = grid.centerX(), cy = grid.centerY();
                grid = SkRect::MakeXYWH(cx - rw * 0.5f, cy - rh * 0.5f, rw, rh);
            }
            const int gw = std::max(1, (int)std::lround(grid.width() / cell)), gh = std::max(1, (int)std::lround(grid.height() / cell));
            if (lift >= 0 && !image) {
                SkDevice* device = SkCanvasPriv::TopDevice(canvas);
                if (device && device->localToDevice().invert(&fromDevice)) {
                    taken = device->localToDevice().mapRect(clipRect).roundOut();
                    if (taken.intersect(SkIRect::MakeWH(device->width(), device->height()))) backdrop = device->snapSpecial(taken, true);
                }
            }
            std::vector<uint8_t> pixels;
            failed = gw <= 0 || gh <= 0 || (int64_t)gw * gh > 4096 * 4096 || (lift >= 0 && !image && !backdrop);
            if (failed) break;
            sk_sp<SkImageFilter> before = chained(scene, layer, timeMs, at, bounds, local, placed, nullptr, under, k, done + 1);
            const bool read = capturePixels(gw, gh, [&](SkCanvas* c) {
                c->scale((float)gw / std::max(grid.width(), 1e-4f), (float)gh / std::max(grid.height(), 1e-4f));
                c->translate(-grid.left(), -grid.top());
                if (std::fabs(sortAngle) > 0.01f) {
                    c->translate(clipRect.centerX(), clipRect.centerY());
                    c->rotate(-sortAngle);
                    c->translate(-clipRect.centerX(), -clipRect.centerY());
                }
                SkPaint p;
                p.setImageFilter(before);
                c->saveLayer(&clipRect, &p);
                if (image) {
                    drawPrior(c, SkFilterMode::kLinear);
                } else if (lift < 0) {
                    source(c);
                } else {
                    c->save();
                    c->concat(fromDevice);
                    c->drawImageRect(backdrop->asImage(), SkRect::Make(backdrop->subset()), SkRect::Make(taken), SkSamplingOptions(SkFilterMode::kLinear),
                                     nullptr, SkCanvas::kStrict_SrcRectConstraint);
                    c->restore();
                    adjust(c);
                    if (over) over(c);
                }
                c->restore();
            }, &pixels);
            backdrop.reset();
            failed = !read || pixels.size() != (size_t)gw * gh * 4;
            if (failed) break;
            if (isSort) {
                const int sortBy = std::clamp((int)std::lround(Value(e, defaults, "sortBy", 0, t, 0)), 0, 5);
                const float lower = std::clamp(Value(e, defaults, "lower", 0, t, 0.25f), 0.0f, 1.0f);
                const float upper = std::clamp(Value(e, defaults, "upper", 0, t, 0.8f), 0.0f, 1.0f);
                const bool outside = Value(e, defaults, "maskMode", 0, t, 0) > 0.5f;
                const int maxSpan = std::max(2, (int)std::lround(Value(e, defaults, "maxSpan", 0, t, 256) / std::max(cell, 1e-4f)));
                const float jitter = std::clamp(Value(e, defaults, "jitter", 0, t, 0), 0.0f, 0.5f);
                const float amount = std::clamp(Value(e, defaults, "amount", 0, t, 1), 0.0f, 1.0f);
                const bool showMask = Value(e, defaults, "showMask", 0, t, 0) > 0.5f;
                const float seed = Value(e, defaults, "seed", 0, t, 0);
                PixelSort(&pixels, gw, gh, sortVert, sortBy, sortDesc, lower, upper, outside, maxSpan, jitter, amount, showMask, seed);
            } else {
                const float strength = Value(e, defaults, "dither", 0, t, 1);
                Diffuse(&pixels, gw, gh, *palette(e, d, t), method(e, d, t), std::isfinite(strength) ? std::clamp(strength, 0.0f, 8.0f) : 0.0f,
                        std::clamp(Value(e, defaults, "alpha", 0, t, 1), 0.0f, 1.0f));
            }
            image = OnGpu(Owned(std::move(pixels), gw, gh));
            imageGrid = grid;
            imageAngle = sortAngle;
            imageClip = clipRect;
            done = k;
            failed = !image;
        }
        if (image && !failed) {
            SkPaint paint;
            paint.setImageFilter(chained(scene, layer, timeMs, at, bounds, local, placed, nullptr, under, -1, done + 1));
            if (lift >= 0 && punch) hole(canvas);
            if (lift >= 0) paint.setBlendMode(SkBlendMode::kSrc);
            if (lift >= 0 && masked && spill) paint.setBlender(CopyBlender(punch));
            canvas->saveLayer(&bounds, &paint);
            drawPrior(canvas, std::fabs(imageAngle) > 0.01f ? SkFilterMode::kLinear : SkFilterMode::kNearest);
            canvas->restore();
            return true;
        }
    }
    SkRect inside = local, layerBounds = bounds;
    const int firstWrap = capture && !seesBehind && wrapAt != layer.effects.end() ? (int)(wrapAt - layer.effects.begin()) : -1;
    const float shrink = firstWrap >= 0 ? Limit(canvas->getTotalMatrix(), kWrapPixels) / std::max(at.width(), at.height()) : 1;
    const bool reduced = shrink > 0 && shrink < 1;
    sk_sp<SkImageFilter> captured = capture && !seesBehind && !window.isEmpty() && !reduced ? eager(source, nullptr, window) : nullptr;
    if (!captured) captured = capture && !seesBehind && !window.isEmpty() && !reduced ? record(source, nullptr, 0, &window) : nullptr;
    if (reduced) {
        const ShownScale onScreen(device);
        const SkRect whole = SkRect::MakeWH(at.width() * shrink, at.height() * shrink);
        SkPictureRecorder recorder;
        SkCanvas* c = recorder.beginRecording(whole);
        const Shifted shifted(c, {0, 0}, canvas);
        c->scale(shrink, shrink);
        c->translate(-at.left(), -at.top());
        const sk_sp<SkImageFilter> prepared = firstWrap > 0 ? chain(scene, layer, timeMs, at, at, SkRect::MakeWH(at.width(), at.height()), placed, nullptr, under, firstWrap, 0, nullptr, sourceInset) : nullptr;
        SkPaint p;
        p.setImageFilter(prepared);
        if (prepared) c->saveLayer(&at, &p);
        source(c);
        if (prepared) c->restore();
        captured = SkImageFilters::MatrixTransform(SkMatrix::Scale(1 / shrink, 1 / shrink), SkSamplingOptions(SkFilterMode::kLinear),
                                                   SkImageFilters::Picture(recorder.finishRecordingAsPicture(), whole));
    }
    if (bent) {
        SkRect measured = drawn;
        if (!seesBehind) record(source, &measured, margin);
        const float scale = canvas->getTotalMatrix().getMinScale(), pad = scale > 0 ? 4 / scale : 4;
        inside = measured.makeOffset(-at.left(), -at.top()).makeOutset(pad, pad);
        const float spread = InsideGroup() ? margin : 0;
        layerBounds.join(inside.makeOffset(at.left(), at.top()).makeOutset(spread, spread));
    }
    std::vector<SkRect> stepCrops;
    std::vector<float> stepRadii;
    if (lift < 0 && !capture && !bent && (!seesBehind || glow(layer, timeMs))) {
        const size_t count = layer.effects.size();
        const SkRect screen = SkRect::MakeWH(sceneW, sceneH);
        SkRect wanted = bounds, copied = visibleHere;
        if (copied.intersect(bounds.makeOutset(bounds.width() / 4, bounds.height() / 4))) wanted.join(copied);
        SkRect all = wanted;
        bool known = seesBehind || !WholeGlow(layer, 0, count, t, [&](const std::string& id) { return find(id); }), spreads = !layer.projected && !seesBehind;
        std::vector<SkRect> crops(count, bounds);
        std::vector<float> radii(count, INFINITY);
        for (size_t k = count; known && k-- > 0;) {
            const LayerEffect& e = layer.effects[k];
            if (e.hidden || e.id == kLift || (layer.video && e.id == "absent.datamosh")) continue;
            const Definition* d = find(e.id);
            if (!BuiltIn(e.id) && !(d && d->shader)) continue;
            crops[k] = wanted;
            known = takes(layer, e, t, at, placed, scene, &wanted, &radii[k], &spreads);
            all.join(wanted);
        }
        const float rim = behind(layer) ? 0 : 2;
        SkRect box = at.makeOutset(rim, rim);
        if (reaches(layer) && !(layer.projected && tZoom < 1) && box.intersect(bounds.makeOutset(bounds.width() / 4, bounds.height() / 4)) && (!known || box.intersect(all.makeOutset(2, 2)))) layerBounds.join(box);
        std::vector<float> reads = radii;
        for (size_t k = 0; k < count; k++) reads[k] = std::fabs(radii[k]) + (std::signbit(radii[k]) ? 2 * Past(crops[k], screen) : 0);
        if (known) stepRadii = reads;
        if (known && spreads) {
            SkRect cur = SkRect::MakeEmpty();
            const SkRect cull = layerBounds.makeOffset(-at.left(), -at.top());
            record(source, &cur, 0, &cull);
            if (cur.isFinite() && !cur.isEmpty()) {
                for (size_t k = 0; k < count; k++) {
                    const bool continues = std::signbit(radii[k]);
                    radii[k] = std::isfinite(radii[k]) ? std::fabs(radii[k]) : 0;
                    cur.outset(radii[k], radii[k]);
                    if (continues) {
                        const float edge = layer.effects[k].id == "absent.edgeglow" ? Past(crops[k], screen) : 0;
                        if (!screen.makeInset(edge, edge).contains(cur)) cur.join(crops[k]), radii[k] = reads[k];
                    }
                    crops[k].outset(2, 2);
                    if (!crops[k].intersect(cur) || !crops[k].intersect(layerBounds)) crops[k] = SkRect::MakeEmpty();
                    crops[k].offset(-at.left(), -at.top());
                }
                if (cur.intersect(layerBounds) && cur.width() * cur.height() < layerBounds.width() * layerBounds.height() * 0.7f) {
                    layerBounds = cur;
                    stepCrops = std::move(crops);
                    stepRadii = std::move(radii);
                }
            }
        }
    }
    sk_sp<SkImageFilter> filter = this->chain(scene, layer, timeMs, at, layerBounds, inside, placed, std::move(content), std::move(under), -1, reduced ? firstWrap : -1,
                                              capture && !window.isEmpty() ? &window : reduced ? &local : nullptr, sourceInset,
                                              stepCrops.empty() ? nullptr : &stepCrops, stepRadii.empty() ? nullptr : &stepRadii, reduced ? shrink : 1);
    if (!filter && lift < 0) return false;
    if (seesBehind) {
        float reach = 0;
        bool glowOnly = true;
        for (const LayerEffect& e : layer.effects) {
            const Definition* d = find(e.id);
            if (e.hidden || !(BuiltIn(e.id) || (d && d->shader))) continue;
            if (e.id != "absent.glow") { glowOnly = false; break; }
            reach += GlowExtent([&](const char* name, int i, float fallback) { return Value(e, d ? &d->defaults : nullptr, name, i, t, fallback) * ZoomParam(e.id, name); });
        }
        SkPaint replace;
        replace.setBlendMode(SkBlendMode::kSrc);
        canvas->save();
        if (glowOnly && !drawn.isEmpty()) {
            const SkRect region = drawn.makeOutset(reach, reach);
            canvas->save();
            canvas->clipRect(bounds);
            canvas->clipRect(region, SkClipOp::kDifference);
            canvas->drawColor(SK_ColorTRANSPARENT, SkBlendMode::kSrc);
            canvas->restore();
            canvas->clipRect(region);
        }
        SkDevice* device = canvas->getTotalMatrix().hasPerspective() ? SkCanvasPriv::TopDevice(canvas) : nullptr;
        SkMatrix fromDevice;
        const SkIRect taken = device ? device->devClipBounds() : SkIRect::MakeEmpty();
        const sk_sp<SkSpecialImage> back = !taken.isEmpty() && device->localToDevice().invert(&fromDevice) ? device->snapSpecial(taken, true) : nullptr;
        if (back) replace.setImageFilter(filter);
        canvas->saveLayer(SkCanvas::SaveLayerRec(&bounds, &replace, back ? nullptr : filter.get(), 0));
        if (back) {
            canvas->concat(fromDevice);
            canvas->drawImageRect(back->asImage(), SkRect::Make(back->subset()), SkRect::Make(taken), SkSamplingOptions(SkFilterMode::kLinear), nullptr, SkCanvas::kStrict_SrcRectConstraint);
        }
        canvas->restore();
        canvas->restore();
        return true;
    }
    SkPaint paint;
    paint.setImageFilter(captured ? SkImageFilters::Compose(std::move(filter), captured->makeWithLocalMatrix(SkMatrix::Translate(at.left(), at.top())))
                                  : std::move(filter));
    if (lift < 0) {
        const SkMatrix m = canvas->getTotalMatrix();
        SkMatrix back;
        if (!captured && canvas->imageInfo().colorType() == kUnknown_SkColorType && !m.hasPerspective() && m.invert(&back)) {
            SkPictureRecorder recorder;
            SkCanvas* c = recorder.beginRecording(m.mapRect(layerBounds));
            const Shifted shifted(c, {0, 0}, canvas);
            c->setMatrix(m);
            source(c);
            canvas->drawPicture(recorder.finishRecordingAsPicture(), &back, &paint);
            return true;
        }
        canvas->saveLayer(&layerBounds, &paint);
        if (!captured) {
            source(canvas);
        } else if (canvas->imageInfo().colorType() == kUnknown_SkColorType) {
            SkPaint clear;
            clear.setColor(SK_ColorTRANSPARENT);
            clear.setBlendMode(SkBlendMode::kSrc);
            canvas->drawRect(layerBounds, clear);
        }
        canvas->restore();
        return true;
    }
    paint.setBlendMode(SkBlendMode::kSrc);
    SkIRect taken, subset;
    SkMatrix fromDevice;
    sk_sp<SkImage> still = held(canvas, scene, layer, timeMs, bounds, &taken, &subset, &fromDevice);
    const bool fullCover = lift == 0 && !early && own <= 0 && OpaqueFullCover(layer, t, placed, at, bounds);
    if (fullCover && !still) {
        bool preservesAlpha = !masked || !spill || punch;
        if (!preservesAlpha) {
            preservesAlpha = true;
            for (size_t k = (size_t)(lift + 1); k < layer.effects.size(); k++) {
                const LayerEffect& e = layer.effects[k];
                if (e.hidden || e.id == kLift || (layer.video && e.id == "absent.datamosh")) continue;
                const Definition* d = find(e.id);
                if (!BuiltIn(e.id) && !(d && d->shader)) continue;
                if (PreservesAlphaId(e.id)) continue;
                if (e.id == "absent.channelremap" && std::lround(Value(e, d ? &d->defaults : nullptr, "a", 0, t, 3)) == 3) continue;
                preservesAlpha = false;
                break;
            }
        }
        if (preservesAlpha) {
            if (!paint.getImageFilter() && !over) return true;
            KeepLayer(canvas);
            canvas->saveLayer(SkCanvas::SaveLayerRec(&bounds, &paint, SkCanvas::kInitWithPrevious_SaveLayerFlag));
            if (over) over(canvas);
            canvas->restore();
            return true;
        }
    }
    if (!still && masked && spill) {
        SkDevice* device = SkCanvasPriv::TopDevice(canvas);
        if (device && device->localToDevice().invert(&fromDevice)) {
            taken = device->localToDevice().mapRect(bounds).roundOut();
            const sk_sp<SkSpecialImage> snap = taken.intersect(SkIRect::MakeWH(device->width(), device->height())) ? device->snapSpecial(taken, true) : nullptr;
            if (snap) {
                subset = snap->subset();
                still = snap->asImage();
            }
        }
    }
    if (still && punch) hole(canvas);
    if (still) {
        SkPaint refill;
        if (masked && spill) refill.setBlender(CopyBlender(punch));
        canvas->saveLayer(&bounds, &refill);
        canvas->save();
        canvas->concat(fromDevice);
        canvas->drawImageRect(still, SkRect::Make(subset), SkRect::Make(taken), SkSamplingOptions(), nullptr, SkCanvas::kStrict_SrcRectConstraint);
        canvas->restore();
    }
    KeepLayer(canvas);
    canvas->saveLayer(SkCanvas::SaveLayerRec(&bounds, &paint, SkCanvas::kInitWithPrevious_SaveLayerFlag));
    if (!fullCover) adjust(canvas);
    if (over) over(canvas);
    canvas->restore();
    if (still) canvas->restore();
    return true;
}

}
