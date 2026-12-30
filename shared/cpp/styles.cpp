#include <atomic>
#include "platform_log.h"

#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <map>
#include <mutex>
#include <set>
#include <string>
#include <string_view>
#include <unordered_map>

#include "include/core/SkBBHFactory.h"
#include "include/core/SkBlender.h"
#include "include/core/SkBlurTypes.h"
#include "include/core/SkCanvas.h"
#include "include/core/SkColorFilter.h"
#include "include/core/SkColorSpace.h"
#include "include/core/SkImage.h"
#include "include/core/SkMaskFilter.h"
#include "include/core/SkPaint.h"
#include "include/core/SkRRect.h"
#include "include/core/SkRSXform.h"
#include "include/core/SkPathBuilder.h"
#include "include/core/SkPathMeasure.h"
#include "include/core/SkM44.h"
#include "include/core/SkPathUtils.h"
#include "include/core/SkPicture.h"
#include "include/core/SkPictureRecorder.h"
#include "include/core/SkSurface.h"
#include "include/effects/SkGradient.h"
#include "include/effects/SkImageFilters.h"
#include "include/effects/SkRuntimeEffect.h"
#include "src/core/SkCanvasPriv.h"
#include "src/core/SkDevice.h"
#include "src/core/SkMatrixPriv.h"
#include "src/core/SkSpecialImage.h"
#include "include/pathops/SkPathOps.h"
#include "depth.h"
#include "drawing.h"
#include "gpu3d.h"
#include "particles.h"
#include "particular.h"
#include "pieces3d.h"
#include "scene.h"
#include "scenes3d.h"
#include "text.h"

namespace am {
static bool ContentRect(const Layer& l, double timeMs, const SkMatrix& matrix, SkRect* out, bool drawn, bool cropped, size_t before, bool inked = false);
static float DrawnOutset(const Layer& l, float t);

thread_local const std::function<void()>* gBreak = nullptr;
thread_local const std::function<void()>* gSettle = nullptr;
thread_local bool gBreakEvery = false;
static std::atomic<int64_t> gWork{0};
static std::atomic<bool> gStopPreview{false};
static thread_local int64_t gTilted = 0;
static thread_local int gNearGroups = 0;

static void Pulse() {
    gWork.fetch_add(1, std::memory_order_relaxed);
    if (gBreak) (*gBreak)();
}

static bool Hurry() {
    if (!gSettle) return false;
    if (gStopPreview.load(std::memory_order_relaxed)) return true;
    (*gSettle)();
    return gStopPreview.load(std::memory_order_relaxed);
}

namespace {

std::string AttrOf(const XmlNode& n, const char* key) {
    const char* v = n.attr(key);
    return v ? v : "";
}

SkColor4f ColorAt(const Anim& a, float t, SkColor4f fallback, float alpha = 1) {
    if (a.empty()) return {fallback.fR, fallback.fG, fallback.fB, std::clamp(fallback.fA * alpha, 0.0f, 1.0f)};
    return {a.get(1, t, fallback.fR), a.get(2, t, fallback.fG), a.get(3, t, fallback.fB),
            std::clamp(a.get(0, t, fallback.fA) * alpha, 0.0f, 1.0f)};
}

const SkColor4f kWhite = {1, 1, 1, 1}, kBlack = {0, 0, 0, 1};
constexpr float kRadians = 3.14159265f / 180;

const char* kBlendHelpers = R"(
float luma(float3 c) { return dot(c, float3(0.299, 0.587, 0.114)); }
float hiOf(float3 c) { return max(c.r, max(c.g, c.b)); }
float loOf(float3 c) { return min(c.r, min(c.g, c.b)); }
float3 hueShape(float3 c) {
    float hi = hiOf(c), lo = loOf(c);
    return hi > lo ? (c - lo) / (hi - lo) : float3(1.0);
}
float hardChannel(float light, float base) {
    return light <= 0.5 ? base * 2.0 * light : 1.0 - (1.0 - base) * (2.0 - 2.0 * light);
}
)";

struct ShaderMode {
    const char* id;
    bool separable;
    const char* code;
};

const ShaderMode kShaderModes[] = {
    {"multiply", true, "return s * b;"},
    {"diff", true, "return abs(b - s);"},
    {"exclusion", true, "return s + b - 2.0 * s * b;"},
    {"lighten", true, "return max(s, b);"},
    {"darken", true, "return min(s, b);"},
    {"lighter-color", false, "return luma(s) > luma(b) ? s : b;"},
    {"darker-color", false, "return luma(s) < luma(b) ? s : b;"},
    {"color-burn", true, "return b >= 1.0 ? 1.0 : 1.0 - min(1.0, (1.0 - b) / max(s, 1e-6));"},
    {"linear-burn", true, "return s + b - 1.0;"},
    {"color-dodge", true, "return b <= 0.0 ? 0.0 : min(1.0, b / max(1.0 - s, 1e-6));"},
    {"linear-dodge", true, "return s + b;"},
    {"overlay", true, "return hardChannel(b, s);"},
    {"soft-light", true, "return 0.5 * (b + hardChannel(s, b));"},
    {"hard-light", true, "return hardChannel(s, b);"},
    {"soft-overlay", true, "return 0.5 * (b + hardChannel(b, s));"},
    {"vivid-light", true, "return s <= 0.5 ? (b >= 1.0 ? 1.0 : 1.0 - min(1.0, (1.0 - b) / max(2.0 * s, 1e-6))) : (b <= 0.0 ? 0.0 : min(1.0, b / max(2.0 - 2.0 * s, 1e-6)));"},
    {"linear-light", true, "return b + 2.0 * s - 1.0;"},
    {"pin-light", true, "return s <= 0.5 ? min(b, 2.0 * s) : max(b, 2.0 * s - 1.0);"},
    {"hue", false, "float hi = hiOf(b), lo = loOf(b); return lo + (hi - lo) * hueShape(s);"},
    {"saturation", false,
     "float hi = hiOf(s); float sat = hi > 0.0 ? (hi - loOf(s)) / hi : 0.0;"
     " return hiOf(b) * (1.0 - sat * (1.0 - hueShape(b)));"},
    {"color", false, "return s + (luma(b) - luma(s));"},
    {"luminance", false, "return b + (luma(s) - luma(b));"},
    {"subtract", true, "return b - s;"},
    {"divide", true, "return b / max(s, 1e-6);"},
};

sk_sp<SkRuntimeEffect> ShaderBlend(const std::string& id, bool premul, bool below = false) {
    thread_local std::map<std::string, sk_sp<SkRuntimeEffect>> cache;
    const std::string key = id + (below ? "/below" : premul ? "/premul" : "");
    if (auto hit = cache.find(key); hit != cache.end()) return hit->second;
    sk_sp<SkRuntimeEffect> effect;
    const bool straightDodge = !premul && (id == "color-dodge" || id == "linear-dodge");
    const bool straightBurn = !premul && (id == "color-burn" || id == "linear-burn");
    for (const ShaderMode& mode : kShaderModes) {
        if (id != mode.id) continue;
        std::string sksl = kBlendHelpers;
        if (mode.separable) {
            sksl += std::string("float mixChannel(float s, float b) { ") + mode.code + " }\n";
            sksl += "float3 mixColor(float3 s, float3 b) {\n"
                    "    return float3(mixChannel(s.r, b.r), mixChannel(s.g, b.g), mixChannel(s.b, b.b));\n}\n";
        } else {
            sksl += std::string("float3 mixColor(float3 s, float3 b) { ") + mode.code + " }\n";
        }
        sksl += premul ? "uniform half again;\n" : "";
        sksl += std::string(R"(
half4 main(half4 src, half4 dst) {
    float sa = float(src.a), da = float(dst.a);
    if (sa <= 0.0) return dst;
    float3 s = clamp()") + (straightDodge ? "float3(src.rgb)" : straightBurn ? "float3(1.0 - sa) + float3(src.rgb)" : premul ? "float3(src.rgb)" : "float3(src.rgb) / sa") + R"(, 0.0, 1.0);
    float3 b = da > 0.0 ? clamp(float3(dst.rgb) / da, 0.0, 1.0) : float3(0.0);
    float3 mixed = clamp(mixColor(s, b)" + (below ? " * sa" : "") + R"(), 0.0, 1.0);
    float w = sa)" + (premul ? " * float(again)" : "") + R"(;
    float v = )" + (below ? "float(again)" : "w") + R"(;
    float alpha = sa + da * (1.0 - sa);
    float3 rgb = )" + (straightDodge || straightBurn ? "(1.0 - da) * float3(src.rgb) + da * mixed;" : "(1.0 - da) * float3(src.rgb) + (1.0 - w) * float3(dst.rgb) + v * da * mixed;") + R"(
    return half4(half3(min(rgb, float3(alpha))), half(alpha));
})";
        auto result = SkRuntimeEffect::MakeForBlender(SkString(sksl.c_str()));
        if (result.effect) effect = result.effect;
        else __android_log_print(ANDROID_LOG_ERROR, "AMStyles", "blend %s: %s", id.c_str(), result.errorText.c_str());
        break;
    }
    cache[key] = effect;
    return effect;
}

sk_sp<SkBlender> ShaderBlender(const std::string& id) {
    thread_local std::map<std::string, sk_sp<SkBlender>> cache;
    if (auto hit = cache.find(id); hit != cache.end()) return hit->second;
    sk_sp<SkRuntimeEffect> effect = ShaderBlend(id, false);
    sk_sp<SkBlender> blender = effect ? effect->makeBlender(nullptr) : nullptr;
    cache[id] = blender;
    return blender;
}

static const std::string& CanonicalBlend(const std::string& id) {
    static const std::map<std::string, std::string> aliases = {{"difference", "diff"}, {"add", "linear-dodge"}, {"luminosity", "luminance"}};
    auto hit = aliases.find(id);
    return hit == aliases.end() ? id : hit->second;
}

static sk_sp<SkBlender> LumaBlender(bool inverted) {
    static sk_sp<SkRuntimeEffect> fxNormal = SkRuntimeEffect::MakeForBlender(SkString(
        "half4 main(half4 src, half4 dst) {"
        "  float m = clamp(dot(float3(src.rgb), float3(0.299, 0.587, 0.114)), 0.0, 1.0);"
        "  return dst * half(m);"
        "}"
    )).effect;
    static sk_sp<SkRuntimeEffect> fxInv = SkRuntimeEffect::MakeForBlender(SkString(
        "half4 main(half4 src, half4 dst) {"
        "  float m = clamp(dot(float3(src.rgb), float3(0.299, 0.587, 0.114)), 0.0, 1.0);"
        "  return dst * half(1.0 - m);"
        "}"
    )).effect;
    auto& fx = inverted ? fxInv : fxNormal;
    return fx ? fx->makeBlender(nullptr) : nullptr;
}

void SetBlend(SkPaint* paint, const Layer& l, float opacity) {
    const std::string& id = CanonicalBlend(l.blending);
    static const std::set<std::string> kSquaredOnImport = {"multiply", "lighten", "darken", "subtract"};
    const bool below = l.alight && !l.premulBlend && !kSquaredOnImport.count(id) && std::none_of(l.effects.begin(), l.effects.end(), [](const LayerEffect& e) { return !e.hidden; });
    if (id.empty() || id == "normal") return;
    if (id == "screen") paint->setBlendMode(SkBlendMode::kScreen);
    else if (id == "mask") paint->setBlendMode(SkBlendMode::kDstIn);
    else if (id == "exclude") paint->setBlendMode(SkBlendMode::kDstOut);
    else if (id == "luma-mask") { if (auto b = LumaBlender(false)) paint->setBlender(b); else paint->setBlendMode(SkBlendMode::kDstIn); }
    else if (id == "luma-exclude") { if (auto b = LumaBlender(true)) paint->setBlender(b); else paint->setBlendMode(SkBlendMode::kDstOut); }
    else if (id == "clipping-mask") paint->setBlendMode(SkBlendMode::kSrcATop);
    else if (sk_sp<SkRuntimeEffect> premul = l.premulBlend || below ? ShaderBlend(id, true, below) : nullptr) paint->setBlender(premul->makeBlender(SkData::MakeWithCopy(&opacity, sizeof opacity)));
    else if (auto blender = ShaderBlender(id)) paint->setBlender(blender);
}

float ShownOpacity(const Layer& l, double timeMs) {
    return std::clamp(l.opacity.get(0, l.localTime(timeMs), 1) * MotionOpacity(l, timeMs), 0.0f, 1.0f);
}

bool IsNormal(const std::string& id) { return id.empty() || id == "normal"; }

static bool ReadsBelow(const Layer& l) {
    static const std::set<std::string> kPlain = {"", "normal", "screen", "mask", "exclude", "clipping-mask"};
    return !kPlain.count(l.blending);
}

sk_sp<SkShader> GradientShader(const Gradient& g, const SkRect& bounds, float alpha) {
    static sk_sp<SkRuntimeEffect> effect = [] {
        auto result = SkRuntimeEffect::MakeForShader(SkString(R"(
uniform float4 c0;
uniform float4 c1;
uniform float2 p0;
uniform float2 p1;
uniform float4 box;
uniform float kind;
half4 main(float2 xy) {
    float2 st = (xy - box.xy) / box.zw;
    float f;
    if (kind < 0.5) {
        float2 b = p1 - p0;
        float u = clamp(dot(st - p0, b) / max(dot(b, b), 1.0e-9), 0.0, 1.0);
        f = smoothstep(0.0, 1.0, u);
    } else if (kind < 1.5) {
        f = smoothstep(0.0, 1.0, distance(st, p0) / max(distance(p1, p0), 1.0e-6));
    } else {
        float2 xy2 = st - p0;
        float2 zw = p1 - p0;
        float a = atan(xy2.x, xy2.y);
        float b = atan(zw.x, zw.y);
        f = mod((a - b) + 6.28, 6.28) / 6.28;
    }
    return half4(mix(c0, c1, f));
})"));
        if (!result.effect) __android_log_print(ANDROID_LOG_ERROR, "AMStyles", "gradient: %s", result.errorText.c_str());
        return result.effect;
    }();
    if (!effect) return nullptr;
    auto premul = [alpha](const float* c) {
        const float a = c[0] * alpha;
        return SkV4{c[1] * a, c[2] * a, c[3] * a, a};
    };
    SkRuntimeEffectBuilder builder(effect);
    builder.uniform("c0") = premul(g.startColor);
    builder.uniform("c1") = premul(g.endColor);
    builder.uniform("p0") = SkV2{g.start[0], g.start[1]};
    builder.uniform("p1") = SkV2{g.end[0], g.end[1]};
    builder.uniform("box") = SkV4{bounds.left(), bounds.top(), std::max(bounds.width(), 1.0e-6f), std::max(bounds.height(), 1.0e-6f)};
    builder.uniform("kind") = g.type == "radial" ? 1.0f : g.type == "sweep" ? 2.0f : 0.0f;
    return builder.makeShader();
}

struct Frozen {
    int64_t id = 0;
    double at = 0;
    bool position = true, scale = true, rotation = true;
};

thread_local const Frozen* gFrozen = nullptr;

SkM44 Tilted(float x, float y) { return SkM44::Rotate({0, 1, 0}, -y * kRadians) * SkM44::Rotate({1, 0, 0}, -x * kRadians); }

Placement OwnAt(const Layer& l, double timeMs) {
    if (Placement seen; SeenPlacement(l, timeMs, &seen)) return seen;
    const float t = l.localTime(timeMs);
    Placement p{{l.locationAxis(0, t), l.locationAxis(1, t)},
                {l.pivot.get(0, t, 0), l.pivot.get(1, t, 0)},
                {l.scale.get(0, t, 1), l.scale.get(1, t, 1)},
                l.rotation.get(0, t, 0),
                l.locationAxis(2, t)};
    const float tx = l.tiltAxis(0, t), ty = l.tiltAxis(1, t);
    if (tx != 0 || ty != 0) p.tilt = Tilted(tx, ty);
    ApplyMotion(l, timeMs, &p);
    return p;
}

Placement Own(const Layer& l, double timeMs) {
    Placement p = OwnAt(l, timeMs);
    if (gFrozen && gFrozen->id == l.id) {
        const Placement still = OwnAt(l, gFrozen->at);
        if (!gFrozen->position) {
            p.location = still.location;
            p.z = still.z;
        }
        if (!gFrozen->scale) p.scale = still.scale;
        if (!gFrozen->rotation) p.rotation = still.rotation;
    }
    return p;
}

SkM44 Turn(float degrees) { return SkM44::Rotate({0, 0, 1}, degrees * kRadians); }

constexpr int kMaxParentDepth = 16;

SkMatrix MatrixOf(const Placement& p, const Layer& l, float t, bool flat = false);
int Fps();

const Layer* PathSource(const std::vector<Layer>& siblings, const Layer& l) {
    if (l.pathLayer != 0) {
        for (const Layer& s : siblings) if (s.id == l.pathLayer && &s != &l) return &s;
    }
    for (size_t i = 1; i < siblings.size(); i++) {
        if (&siblings[i] == &l || siblings[i].id == l.id) return &siblings[i - 1];
    }
    return nullptr;
}

SkV3 SummedTurn(const std::vector<Layer>& siblings, const Layer& layer, double timeMs) {
    SkV3 sum{0, 0, 0};
    const Layer* l = &layer;
    for (int depth = 0; l && depth < kMaxParentDepth; depth++) {
        const float t = l->localTime(timeMs);
        sum = sum + SkV3{l->tilt.get(0, t, 0), l->tilt.get(1, t, 0), l->rotation.get(0, t, 0)};
        const auto up = std::find_if(siblings.begin(), siblings.end(), [&](const Layer& s) { return l->parent != 0 && s.id == l->parent && &s != l; });
        l = up == siblings.end() ? nullptr : &*up;
    }
    return sum;
}

void Aim(const std::vector<Layer>& siblings, const Layer& l, const Layer& target, const Placement& to, double timeMs, Placement* own) {
    const float t = l.localTime(timeMs);
    float x = l.tilt.get(0, t, 0), y = l.tilt.get(1, t, 0);
    if (l.camera.orbit) {
        const SkV3 turn = l.camera.orbitTurns ? SummedTurn(siblings, target, timeMs) : SkV3{0, 0, 0};
        const float angle = l.camera.orbitPlace.get(0, t, 0) + turn.y, height = l.camera.orbitPlace.get(1, t, 0) + turn.x;
        const float far = std::max(l.camera.orbitPlace.get(2, t, 1000), 1.0f), across = far * cosf(height * kRadians);
        const SkVector shaken = own->location - SkPoint{l.location.get(0, t, 0), l.location.get(1, t, 0)};
        own->location = to.location + shaken + SkVector{across * sinf(angle * kRadians), -far * sinf(height * kRadians)};
        own->z = to.z - across * cosf(angle * kRadians);
        own->rotation += turn.z;
        x += height;
        y += angle;
    } else {
        const SkVector ahead = to.location - own->location;
        const float deep = to.z - own->z, across = hypotf(ahead.fX, deep);
        if (hypotf(across, ahead.fY) > 1e-4f) {
            x += atan2f(ahead.fY, across) / kRadians;
            y += atan2f(-ahead.fX, deep) / kRadians;
        }
    }
    own->tilt = Turn(-own->rotation) * Tilted(x, y) * Turn(own->rotation);
}

float Setting(const LayerEffect& e, const char* name, float t, float fallback, int i = 0);

const LayerEffect* CopiesOn(const Layer& l) {
    const auto found = std::find_if(l.effects.begin(), l.effects.end(), [](const LayerEffect& e) { return !e.hidden && CopiesEffect(e.id); });
    return found == l.effects.end() ? nullptr : &*found;
}

bool Spreads(const Layer& l) {
    return !l.copy.on && !l.placed && l.blending != "mask" && l.kind != "camera" && l.kind != "nullobj" && l.kind != "light" && l.kind != "audio" && CopiesOn(l);
}

Placement Stepped(const Layer& l, double timeMs, Placement p) {
    const CopyPlace& c = l.copy;
    const LayerEffect* e = c.on && !l.placed ? CopiesOn(l) : nullptr;
    if (!e) return p;
    const float t = l.localTime(timeMs), n = (float)(c.x + c.y + c.z);
    const float mx = c.flips & 1 ? -1 : 1, my = c.flips & 2 ? -1 : 1, mz = c.flips & 4 ? -1 : 1;
    const SkV4 step = Turn(p.rotation) * p.tilt *
                      SkV4{mx * c.x * Setting(*e, "distanceX", t, 300) * p.scale.fX, my * c.y * Setting(*e, "distanceY", t, 300) * p.scale.fY,
                           mz * c.z * Setting(*e, "distanceZ", t, 300) * std::sqrt(std::fabs(p.scale.fX * p.scale.fY)), 0};
    p.location += {step.x, step.y};
    p.z += step.z;
    const float x = n * Setting(*e, "turnX", t, 0), y = n * Setting(*e, "turnY", t, 0), z = n * Setting(*e, "turnZ", t, 0);
    const bool solid = l.kind == "model" && mz < 0;
    if (x == 0 && y == 0 && p.tilt == SkM44() && !solid) p.rotation += mx * my * z;
    else {
        const SkM44 flip = SkM44::Scale(mx, my, mz);
        p.tilt = p.tilt * flip * Turn(z) * Tilted(x, y) * flip * (solid ? Tilted(0, 180) : SkM44());
    }
    p.scale = {p.scale.fX * (solid ? -mx : mx), p.scale.fY * my};
    return p;
}

Placement Effective(const std::vector<Layer>& siblings, const Layer& l, double timeMs, int depth, bool followPath = true) {
    Placement own = Own(l, timeMs);
    if (depth >= kMaxParentDepth) return own;
    const Layer* target = l.kind == "camera" ? LookTarget(siblings, l) : nullptr;
    const Layer* parent = nullptr;
    if (l.parent != 0 && !(target && l.camera.orbit)) {
        for (const Layer& s : siblings) {
            if (s.id == l.parent && &s != &l) { parent = &s; break; }
        }
    }
    Placement p{};
    if (parent) {
        p = Effective(siblings, *parent, timeMs, depth + 1);
        const SkV4 offset = Turn(p.rotation) * p.tilt * SkV4{own.location.fX * p.scale.fX, own.location.fY * p.scale.fY, own.z, 0};
        own.location = p.location + SkVector{offset.x, offset.y};
        SkPoint followScale;
        float followRotation;
        ParentTerms(l, timeMs, p, &followScale, &followRotation);
        own.scale = {own.scale.fX * followScale.fX, own.scale.fY * followScale.fY};
        if (p.tilt != SkM44()) own.tilt = Turn(-own.rotation) * p.tilt * Turn(own.rotation) * own.tilt;
        own.rotation += followRotation;
        own.z = p.z + offset.z;
        ParentRoll(l, timeMs, &own);
    }
    if (target) {
        Aim(siblings, l, *target, Effective(siblings, *target, timeMs, depth + 1), timeMs, &own);
        return own;
    }
    if (!followPath || !FollowsPath(l)) return Stepped(l, timeMs, own);
    const Layer* source = PathSource(siblings, l);
    if (!source) return Stepped(l, timeMs, own);
    const Layer& below = *source;
    const float t = below.localTime(timeMs);
    const SkPath path = below.text ? TextGlyphPath(below, t, Fps()) : Cropped(below, t, ShapePath(below, t));
    const bool legacy = UsesLegacyPathCoordinates(l, timeMs);
    const Placement guide = parent == &below && !legacy ? p : Effective(siblings, below, timeMs, depth + 1, !legacy);
    FollowPath(l, timeMs, PathFromTop(l, timeMs, path).makeTransform(MatrixOf(guide, below, t)), &own);
    return Stepped(l, timeMs, own);
}

SkMatrix MatrixOf(const Placement& p, const Layer& l, float t, bool flat) {
    const bool projected = l.projected && !flat;
    SkMatrix m = projected ? p.space.asM33() : SkMatrix::Translate(p.location.fX, p.location.fY);
    const float share = l.sight.lamp ? l.sight.lamp->share : l.nearby ? kNearPlane : 1;
    for (int i = 0; projected && share != 1 && i < 9; i++) m.set(i, m.get(i) * share);
    if (!projected) m.preRotate(p.rotation);
    m.preSkew(tanf(l.skew.get(0, t, 0)), tanf(l.skew.get(1, t, 0)));
    m.preScale(p.scale.fX, p.scale.fY);
    m.preTranslate(-p.pivot.fX, -p.pivot.fY);
    return m;
}

SkMatrix SiblingMatrix(const std::vector<Layer>& siblings, const Layer& l, double timeMs) {
    return MatrixOf(Effective(siblings, l, timeMs, 0), l, l.localTime(timeMs));
}

SkPaint StrokePaint(const Layer& l, float width, SkColor4f color) {
    SkPaint p;
    p.setAntiAlias(true);
    p.setColor4f(color);
    p.setStyle(SkPaint::kStroke_Style);
    p.setStrokeWidth(width);
    p.setStrokeMiter(12);
    const std::string& cap = l.stroke.cap;
    p.setStrokeCap(cap == "butt" ? SkPaint::kButt_Cap : cap == "square" ? SkPaint::kSquare_Cap : SkPaint::kRound_Cap);
    const std::string& join = l.stroke.join;
    p.setStrokeJoin(join == "miter" ? SkPaint::kMiter_Join : join == "round" ? SkPaint::kRound_Join : SkPaint::kBevel_Join);
    return p;
}

SkPath Union(const SkPath& a, const SkPath& b);

SkPath DrawStrokeEnd(SkCanvas* canvas, SkPaint paint, SkPoint p, SkVector d, float r, const std::string& style) {
    const SkVector v = {-d.fY, d.fX};
    auto at = [&](float along, float across) { return p + d * (along * r) + v * (across * r); };
    SkPathBuilder b;
    if (style == "arrow") {
        b.moveTo(at(-1, -1)).lineTo(at(1, 0)).lineTo(at(-1, 1));
    } else if (style == "t-line") {
        b.moveTo(at(0, -1)).lineTo(at(0, 1));
    } else if (style == "square" || style == "square-filled") {
        b.moveTo(at(1, 1)).lineTo(at(1, -1)).lineTo(at(-1, -1)).lineTo(at(-1, 1)).close();
    } else if (style == "diamond" || style == "diamond-filled") {
        b.moveTo(at(1, 0)).lineTo(at(0, -1)).lineTo(at(-1, 0)).lineTo(at(0, 1)).close();
    } else if (style == "arrow-hollow" || style == "arrow-filled") {
        b.moveTo(at(1, 0)).lineTo(at(-1, -1)).lineTo(at(-1, 1)).close();
    } else if (style == "circle-hollow" || style == "circle-filled") {
        b.addCircle(p.fX, p.fY, r);
    } else if (style == "teardrop-hollow" || style == "teardrop-filled") {
        const float facing = atan2f(d.fY, d.fX) * 180 / 3.14159265f;
        b.moveTo(at(2, 0));
        b.arcTo(SkRect::MakeLTRB(p.fX - r, p.fY - r, p.fX + r, p.fY + r), facing + 60, 240, false);
        b.close();
    } else {
        return {};
    }
    const bool filled = style.size() > 7 && style.compare(style.size() - 7, 7, "-filled") == 0;
    paint.setStyle(filled ? SkPaint::kFill_Style : SkPaint::kStroke_Style);
    const SkPath shape = b.detach();
    if (canvas) canvas->drawPath(shape, paint);
    return filled ? shape : skpathutils::FillPathWithPaint(shape, paint);
}

SkPath DrawStroke(SkCanvas* canvas, const Layer& l, const SkPath& path, float t, float alpha, bool outline = true) {
    const float width = l.stroke.size.get(0, t, 0);
    if (!(width > 0) || path.isEmpty()) return {};
    const Anim* recolor = StrokeRecolor(l);
    const SkColor4f color = ColorAt(recolor ? *recolor : l.stroke.color, t, kBlack, alpha);
    SkPaint paint = StrokePaint(l, width, color);
    const bool ends = (l.stroke.start != "none" || l.stroke.end != "none") && l.stroke.endSize > 0;
    const SkPath tapered = l.kind == "shape" && !l.text ? TaperedStroke(l, path, width, t) : SkPath();
    SkPath area = !outline ? SkPath() : tapered.isEmpty() ? skpathutils::FillPathWithPaint(path, paint) : tapered;
    const auto add = [&](const SkPath& end) { if (outline) area = Union(area, end); };
    const bool layered = canvas && ends && color.fA < 1;
    if (layered) {
        SkPaint opacity;
        opacity.setAlphaf(color.fA);
        const float room = width * std::max(l.stroke.endSize, 1.0f) * 3;
        canvas->saveLayer(path.getBounds().makeOutset(room, room), &opacity);
        paint.setAlphaf(1);
    }
    if (canvas && tapered.isEmpty()) canvas->drawPath(path, paint);
    if (canvas && !tapered.isEmpty()) {
        SkPaint fill = paint;
        fill.setStyle(SkPaint::kFill_Style);
        canvas->drawPath(tapered, fill);
    }
    if (ends) {
        const float r = width * l.stroke.endSize;
        SkPathMeasure contours(path, false);
        do {
            const float length = contours.getLength();
            SkPoint p;
            SkVector tangent;
            if (contours.isClosed() || !(length > 0)) continue;
            if (contours.getPosTan(0, &p, &tangent)) add(DrawStrokeEnd(canvas, paint, p, -tangent, r, l.stroke.start));
            if (contours.getPosTan(length, &p, &tangent)) add(DrawStrokeEnd(canvas, paint, p, tangent, r, l.stroke.end));
        } while (contours.nextContour());
    }
    if (layered) canvas->restore();
    return area;
}

bool ShapeKind(const Layer& l) { return l.kind == "shape"; }

bool PixelEdged(const Layer& l, const MediaPictures& pictures) {
    if (l.kind == "drawing") return true;
    if (!ShapeKind(l) || l.text || l.video || l.fillType != "media") return false;
    auto image = pictures(l.mediaUri, l.id);
    return image && !image->isOpaque();
}

bool ShaderBorder(const Layer& l, const Edge& e, float t, bool pixelEdged = false) {
    return e.enabled && e.size.get(0, t, e.direction == "centered" ? 4 : 6) > 0.003f &&
           !(ShapeKind(l) && !pixelEdged && e.direction == "centered");
}

bool ShadowOn(const Layer& l) { return !l.shadow.direction.empty() && l.shadow.enabled; }

SkPath Union(const SkPath& a, const SkPath& b) {
    if (a.isEmpty()) return b;
    if (b.isEmpty()) return a;
    auto both = Op(a, b, kUnion_SkPathOp);
    return both ? *both : a;
}

void DrawBorder(SkCanvas* canvas, const SkPath& region, const Edge& e, float t) {
    const bool centered = e.direction == "centered";
    const float size = e.size.get(0, t, centered ? 4 : 6);
    const float radius = std::max(size / 2, 0.0f);
    SkPaint paint;
    paint.setAntiAlias(true);
    paint.setColor4f(ColorAt(e.color, t, kWhite));
    paint.setStrokeWidth(2 * radius);
    paint.setStrokeJoin(SkPaint::kRound_Join);
    if (e.direction == "outside") {
        paint.setStyle(SkPaint::kStrokeAndFill_Style);
        paint.setBlendMode(SkBlendMode::kDstOver);
        canvas->drawPath(region, paint);
    } else if (centered) {
        paint.setStyle(SkPaint::kStroke_Style);
        canvas->drawPath(region, paint);
    } else {
        paint.setStyle(SkPaint::kStroke_Style);
        paint.setBlendMode(SkBlendMode::kSrcATop);
        canvas->save();
        canvas->clipPath(region, true);
        canvas->drawPath(region, paint);
        canvas->restore();
    }
}

sk_sp<SkImageFilter> Morph(sk_sp<SkImageFilter> f, float radius, float unit) {
    static const sk_sp<SkRuntimeEffect> effect = [] {
        auto result = SkRuntimeEffect::MakeForShader(SkString(R"(
uniform shader image;
uniform float2 stride;
uniform float count;
uniform float first;
half2 ends(float2 xy) {
    half4 c = image.eval(xy);
    return half2(first > 0.5 ? c.a : c.r, c.a);
}
half4 main(float2 xy) {
    half2 a = ends(xy);
    for (int i = 1; i <= 64; i++) {
        if (float(i) > count) break;
        half2 p = ends(xy + stride * float(i)), q = ends(xy - stride * float(i));
        a = half2(min(a.x, min(p.x, q.x)), max(a.y, max(p.y, q.y)));
    }
    return a.xxxy;
})"));
        if (!result.effect) __android_log_print(ANDROID_LOG_ERROR, "AMStyles", "morph: %s", result.errorText.c_str());
        return result.effect;
    }();
    if (!effect) return nullptr;
    const float reach = radius * 3.14159265f / 16;
    const int count = std::clamp((int)std::ceil(FastShutterBlur() ? std::min(reach * 2, reach / unit) : reach * 2), 1, 64);
    for (int k = 0; k < 8; k++) {
        const float angle = k * 3.14159265f / 8;
        SkRuntimeShaderBuilder b(effect);
        b.uniform("stride") = SkV2{cosf(angle) * reach / count, sinf(angle) * reach / count};
        b.uniform("count") = (float)count;
        b.uniform("first") = k == 0 ? 1.0f : 0.0f;
        f = SkImageFilters::RuntimeShader(b, reach, "image", f);
    }
    return f;
}

float PixelUnit(const SkCanvas* canvas) {
    const SkMatrix& ctm = canvas->getTotalMatrix();
    return 1 / std::max(std::sqrt(std::fabs(ctm.getScaleX() * ctm.getScaleY() - ctm.getSkewX() * ctm.getSkewY())), 1e-3f);
}

bool SeesHorizon(SkCanvas* canvas) {
    const SkDevice* device = SkCanvasPriv::TopDevice(canvas);
    SkMatrix back;
    if (!device->localToDevice().hasPerspective()) return false;
    if (!device->localToDevice().invert(&back)) return true;
    SkRect view = SkRect::Make(device->devClipBounds());
    SkCanvas* const target = Shifted::Target(canvas);
    if (target != canvas && !view.intersect(device->globalToDevice().asM33().mapRect(SkRect::Make(target->getDeviceClipBounds()).makeOffset(Shifted::Of(canvas))))) return false;
    SkPoint corners[4];
    view.toQuad(corners);
    if (std::any_of(corners, corners + 4, [&](SkPoint p) { return !(back.mapPointToHomogeneous(p).fZ > 0); })) return true;
    const SkRect plane = back.mapRect(view);
    const float scale = std::sqrt(SkMatrixPriv::DifferentialAreaScale(device->localToDevice(), back.mapPoint(view.center())));
    return !(std::max(plane.width(), plane.height()) * scale < 1.5f * std::max(2 * std::max(view.width(), view.height()), 2048.0f));
}

bool LevelAtHorizon(SkCanvas* canvas, SkPoint middle) {
    if (!SeesHorizon(canvas)) return false;
    const SkMatrix m = canvas->getTotalMatrix();
    const float far = m.mapPointToHomogeneous(middle).fZ;
    if (!(far > 0)) return false;
    const SkPoint at = m.mapPoint(middle);
    const float ax = (m.getScaleX() - at.fX * m.getPerspX()) / far, ay = (m.getSkewY() - at.fY * m.getPerspX()) / far;
    const float bx = (m.getSkewX() - at.fX * m.getPerspY()) / far, by = (m.getScaleY() - at.fY * m.getPerspY()) / far;
    canvas->setMatrix(SkMatrix::MakeAll(ax, bx, at.fX - ax * middle.fX - bx * middle.fY, ay, by, at.fY - ay * middle.fX - by * middle.fY, 0, 0, 1));
    return true;
}

sk_sp<SkImageFilter> EdgeFilter(sk_sp<SkImageFilter> image, const std::string& direction, float radius, SkColor4f colour, float unit) {
    static const sk_sp<SkRuntimeEffect> effect = [] {
        auto result = SkRuntimeEffect::MakeForShader(SkString(R"(
uniform shader image;
uniform shader ends;
layout(color) uniform half4 colour;
uniform float mode;
uniform float unit;
half4 main(float2 xy) {
    half4 c = image.eval(xy);
    half4 at = ends.eval(xy), most = at;
    for (int i = -1; i <= 1; i++) {
        for (int j = -1; j <= 1; j++) {
            float2 o = float2(float(i), float(j)) * 2.0 * unit;
            most = max(most, ends.eval(xy + o));
        }
    }
    float d = at.a, e = at.r, dm = most.a, em = most.r;
    float outer = clamp((d - 0.5 * dm) * 3.0 + 0.5 * dm, 0.0, dm);
    float inner = em > 0.0 ? clamp((e / em - 0.5) * 3.0 + 0.5, 0.0, 1.0) : 0.0;
    half4 paint = half4(colour.rgb * colour.a, colour.a);
    if (mode < 0.5) {
        half4 b = paint * half(1.0 - inner);
        return b * c.a + c * (1.0 - b.a);
    }
    if (mode < 1.5) return c + paint * half(outer) * (1.0 - c.a);
    half4 b = paint * half(outer * (1.0 - inner));
    return b + c * (1.0 - b.a);
})"));
        if (!result.effect) __android_log_print(ANDROID_LOG_ERROR, "AMStyles", "border: %s", result.errorText.c_str());
        return result.effect;
    }();
    if (!effect) return image;
    const bool outside = direction == "outside", centered = direction == "centered";
    SkRuntimeShaderBuilder b(effect);
    b.uniform("colour") = SkV4{colour.fR, colour.fG, colour.fB, colour.fA};
    b.uniform("mode") = outside ? 1.0f : centered ? 2.0f : 0.0f;
    b.uniform("unit") = unit;
    std::string_view names[] = {"image", "ends"};
    const sk_sp<SkImageFilter> inputs[] = {image, Morph(image, radius, unit)};
    return SkImageFilters::RuntimeShader(b, 3 * unit, names, inputs, 2);
}

float EdgeRadius(const Edge& e, float t) { return std::clamp(e.size.get(0, t, e.direction == "centered" ? 4 : 6) / 2, 0.0f, 400.0f); }

sk_sp<SkImageFilter> BorderFilter(const Layer& l, float t, bool pixelEdged, float unit, float scale) {
    sk_sp<SkImageFilter> result;
    for (const Edge& e : l.borders) {
        if (ShaderBorder(l, e, t, pixelEdged)) result = EdgeFilter(result, e.direction, EdgeRadius(e, t) * scale, ColorAt(e.color, t, kWhite), unit);
    }
    return result;
}

struct PixelSpace {
    SkCanvas* canvas;
    SkM44 before;
    SkVector shift;
    float scale = 1, unit;
    bool own = false;

    explicit PixelSpace(SkCanvas* c) : canvas(c), before(c->getLocalToDevice()), shift(Shifted::Of(c)), unit(PixelUnit(c)) {
        own = before.asM33().isSimilarity();
        if (!own) return;
        scale = 1 / unit;
        unit = 1;
        canvas->setMatrix(SkM44::Translate(shift.fX, shift.fY));
    }

    void leave() const { canvas->setMatrix(before); }
};

void DrawGroupBorders(SkCanvas* canvas, const Layer& l, float t, SkRect area, SkPoint middle, bool pixelEdged = false) {
    if (area.isEmpty()) return;
    SkPaint replace;
    replace.setBlendMode(SkBlendMode::kSrc);
    canvas->save();
    const PixelSpace space(canvas);
    if (space.own) area = space.before.asM33().mapRect(area).makeOffset(-space.shift);
    for (const Edge& e : l.borders) {
        if (!ShaderBorder(l, e, t, pixelEdged)) continue;
        const float radius = EdgeRadius(e, t) * space.scale, reach = radius * 1.6f + 4 * space.unit;
        area.outset(reach, reach);
        canvas->save();
        canvas->clipRect(SkRect::Make(area.roundOut()));
        const float unit = LevelAtHorizon(canvas, middle) ? PixelUnit(canvas) : space.unit;
        const sk_sp<SkImageFilter> edge = EdgeFilter(nullptr, e.direction, radius, ColorAt(e.color, t, kWhite), unit);
        canvas->saveLayer(SkCanvas::SaveLayerRec(nullptr, &replace, edge.get(), 0));
        canvas->restore();
        canvas->restore();
    }
    canvas->restore();
}

thread_local const LayerEffects* gEffects = nullptr;
thread_local const Scene* gScene = nullptr;
thread_local bool gWorld = false;
thread_local int gGroupDepth = 0;
thread_local const PageScope* gPage = nullptr;

int Fps() { return gScene ? gScene->fps : 30; }

bool CutsBelow(const Layer& l) { return l.clippingMask || l.blending == "mask" || l.blending == "exclude" || l.blending == "luma-mask" || l.blending == "luma-exclude" || l.blending == "clipping-mask"; }

thread_local const std::vector<Layer>* gEffectList = nullptr;

bool EffectsApply(const std::vector<Layer>& siblings, const Layer& l) {
    return gEffects && gScene && &siblings == gEffectList && gEffects->active(l);
}

bool SeesPrevious(const std::vector<Layer>& siblings, const Layer& l) {
    return EffectsApply(siblings, l) && (gEffects->lifted(l) || gEffects->behind(l));
}

bool EdgedByPixels(const std::vector<Layer>& siblings, const Layer& l, const MediaPictures& pictures) {
    return PixelEdged(l, pictures) ||
           (ShapeKind(l) && !l.text && l.fillType == "media" && EffectsApply(siblings, l) && !SeesPrevious(siblings, l));
}

struct Override {
    bool blend = false;
    SkBlendMode mode = SkBlendMode::kSrcOver;
    bool unitOpacity = false;
    bool echoed = false;
    bool feedback = false;
    bool shuttered = false;
    bool sliced = false;
    float alpha = 1;
};

void DrawOne(SkCanvas* canvas, const std::vector<Layer>& siblings, const Layer& l, double timeMs,
             const MediaPictures& pictures, const Override& ov);
void DrawList(SkCanvas* canvas, const std::vector<Layer>& layers, int width, int height, bool top, double timeMs,
              const MediaPictures& pictures, int64_t only = 0);
sk_sp<SkImage> Uploaded(const sk_sp<SkImage>& image, bool mipmapped);

double DrawnTime(const Layer& group, double timeMs) {
    return NestedTime(group, std::max((double)group.startTime, std::min(timeMs, (double)group.endTime)));
}

void DrawGroup(SkCanvas* canvas, const Layer& l, double timeMs, const MediaPictures& pictures) {
    canvas->translate(-l.innerWidth / 2.0f, -l.innerHeight / 2.0f);
    const int64_t only = gPage && gPage->group == l.id ? gPage->page : 0;
    const double inner = DrawnTime(l, timeMs);
    if (inner < 0) return;
    struct Context {
        const Scene* previous;
        const GlowPart part = SetGlowPart({});
        Scene scene;
        explicit Context(const Layer& group) : previous(gScene) {
            scene.width = group.innerWidth;
            scene.height = group.innerHeight;
            scene.fps = std::max(1, (int)group.retiming.fps);
            scene.depthOrder = previous && previous->depthOrder;
            scene.pieceOrder = previous && previous->pieceOrder;
            if (previous) {
                for (const double beat : previous->beats) {
                    const double inner = NestedTime(group, beat * 1000);
                    if (inner >= 0) scene.beats.push_back(inner / 1000);
                }
                std::sort(scene.beats.begin(), scene.beats.end());
                scene.beats.erase(std::unique(scene.beats.begin(), scene.beats.end()), scene.beats.end());
            }
            gScene = &scene;
            gGroupDepth++;
        }
        ~Context() { gScene = previous; gGroupDepth--; SetGlowPart(part); }
    } context(l);
    if (l.fixedPrecompose && !l.collapseTransform && l.innerWidth > 0 && l.innerHeight > 0) {
        const float fit = std::min(1.0f, 4096.0f / std::max(l.innerWidth, l.innerHeight));
        const SkISize size = {std::max(1, (int)std::lround(l.innerWidth * fit)), std::max(1, (int)std::lround(l.innerHeight * fit))};
        const auto paint = [&](SkCanvas* c) {
            if (fit < 1) c->scale((float)size.width() / l.innerWidth, (float)size.height() / l.innerHeight);
            c->drawColor((SkColor)l.innerBackground);
            DrawList(c, l.inner(), l.innerWidth, l.innerHeight, false, inner, pictures, only);
        };
        sk_sp<SkImage> image;
        if (auto surface = canvas->makeSurface(SkImageInfo::MakeN32Premul(size.width(), size.height()))) {
            paint(surface->getCanvas());
            image = surface->makeImageSnapshot();
        } else if (!canvas->recordingContext() && !canvas->recorder()) {
            SkPictureRecorder recorder;
            paint(recorder.beginRecording(SkRect::Make(size)));
            image = Uploaded(SkImages::DeferredFromPicture(recorder.finishRecordingAsPicture(), size, nullptr, nullptr, SkImages::BitDepth::kU8,
                                                           SkColorSpace::MakeSRGB()), false);
        }
        if (image) {
            if (fit < 1) canvas->drawImageRect(image, SkRect::MakeIWH(l.innerWidth, l.innerHeight), SkSamplingOptions(SkFilterMode::kLinear));
            else canvas->drawImage(image, 0, 0, SkSamplingOptions(SkFilterMode::kLinear));
            return;
        }
    }
    const bool framed = l.fixedPrecompose && !l.collapseTransform && l.innerWidth > 0 && l.innerHeight > 0;
    if (framed) {
        canvas->save();
        canvas->clipRect(SkRect::MakeIWH(l.innerWidth, l.innerHeight));
    }
    if (l.innerBackground >> 24) {
        SkPaint background;
        background.setColor((SkColor)l.innerBackground);
        canvas->drawRect(SkRect::MakeWH((float)l.innerWidth, (float)l.innerHeight), background);
    }
    DrawList(canvas, l.inner(), l.innerWidth, l.innerHeight, false, inner, pictures, only);
    if (framed) canvas->restore();
}

SkPaint FillPaint(SkColor4f color) {
    SkPaint p;
    p.setAntiAlias(true);
    p.setColor4f(color);
    return p;
}

struct LayerCopy {
    SkMatrix scene;
    double timeMs;
    RepeatCopy look;
    SkMatrix layer;
};

std::vector<LayerCopy> CopiesOf(const std::vector<Layer>& siblings, const Layer& l, double timeMs, int width, int height) {
    const float t = l.localTime(timeMs);
    const SkMatrix m = SiblingMatrix(siblings, l, timeMs);
    RepeatSpace space;
    space.pivot = {l.pivot.get(0, t, 0), l.pivot.get(1, t, 0)};
    space.layer = m;
    space.anchor = m.mapPoint(space.pivot);
    space.width = (float)width;
    space.height = (float)height;
    const SkRect box = ShapePath(l, t).makeTransform(m).getBounds();
    space.radius = std::max({std::fabs(box.left() - space.anchor.fX), std::fabs(box.right() - space.anchor.fX),
                             std::fabs(box.top() - space.anchor.fY), std::fabs(box.bottom() - space.anchor.fY)}) * 1.415f;
    if (RepeatsAlongPath(l)) {
        const Layer* below = PathSource(siblings, l);
        if (below && below->kind != "nullobj" && below->kind != "camera" && below->kind != "light") {
            const float tb = below->localTime(timeMs);
            space.below = (below->text ? TextGlyphPath(*below, tb, Fps()) : Cropped(*below, tb, ShapePath(*below, tb))).makeTransform(SiblingMatrix(siblings, *below, timeMs));
        }
    }
    std::vector<RepeatCopy> copies;
    RepeatCopies(l, timeMs, space, &copies);
    if (l.kind == "model" && std::any_of(copies.begin(), copies.end(), [](const RepeatCopy& c) { return c.shiftMs != 0; })) {
        constexpr size_t kModelFaceBudget = 1000000;
        const size_t keep = std::max<size_t>(1, kModelFaceBudget / std::max<size_t>(ModelFaces(l), 1));
        if (copies.size() > keep) copies.erase(copies.begin(), copies.end() - (std::ptrdiff_t)keep);
    }
    std::vector<LayerCopy> out;
    out.reserve(copies.size());
    double at = timeMs;
    SkMatrix matrix = m, inverse;
    bool invertible = m.invert(&inverse);
    for (const RepeatCopy& c : copies) {
        const double when = std::clamp(timeMs + c.shiftMs, (double)l.startTime, (double)l.endTime);
        if (when != at) {
            at = when;
            matrix = SiblingMatrix(siblings, l, when);
            invertible = matrix.invert(&inverse);
        }
        if (!invertible) continue;
        out.push_back({c.outer * matrix * c.local * inverse, when, c, matrix});
    }
    return out;
}

std::vector<std::pair<SkPath, float>> CopyOutlines(const Layer& l, const std::vector<LayerCopy>& copies,
                                                  const std::function<SkPath(float, const SkMatrix&)>& outline) {
    std::vector<std::pair<SkPath, float>> out;
    double shown = NAN;
    SkPath own;
    for (const LayerCopy& c : copies) {
        const float at = l.localTime(c.timeMs);
        if (c.timeMs != shown) own = outline(at, c.layer);
        shown = c.timeMs;
        out.emplace_back(own.makeTransform(c.scene), at);
    }
    return out;
}

bool Tilts(const Layer& l) { return l.projected && l.kind != "model"; }

SkPath BodyPath(const Layer& l, float t) { return ShapeKind(l) ? DrawingProgressPath(l, ShapePath(l, t), t) : ShapePath(l, t); }

SkPath EdgePath(const Layer& l, float t) { return Cropped(l, t, BodyPath(l, t)); }

SkPath StrokeGeometry(const Layer& l, const SkPath& body, float t) { return l.text ? TextGlyphPath(l, t, Fps()) : body; }

struct Drawn {
    bool fill = false;
    SkPath stroked;
};

Drawn DrawLayerBody(SkCanvas* canvas, const Layer& l, double timeMs, float t, const SkMatrix& m, const SkPath& path, float alpha,
                    const MediaPictures& pictures, bool outline) {
    Drawn drawn;
    if (l.kind == "model") {
        DrawModel(canvas, l, timeMs, alpha, pictures);
        return drawn;
    }
    const int saved = canvas->getSaveCount();
    const SkColor4f fill = ColorAt(l.fillColor, t, kWhite, alpha);
    const bool stroked = l.stroke.present && l.stroke.enabled, edged = stroked && (l.kind == "embedScene" || PixelEdged(l, pictures));
    if (edged) {
        const float width = l.stroke.size.get(0, t, 0);
        SkPaint edge;
        canvas->save();
        const PixelSpace space(canvas);
        const float unit = LevelAtHorizon(canvas, m.mapPoint(path.getBounds().center())) ? PixelUnit(canvas) : space.unit;
        if (width > 0) edge.setImageFilter(EdgeFilter(nullptr, "centered", width / 2 * space.scale, ColorAt(StrokeRecolor(l) ? *StrokeRecolor(l) : l.stroke.color, t, kBlack, alpha), unit));
        canvas->saveLayer(nullptr, &edge);
        space.leave();
    }
    canvas->save();
    canvas->concat(m);
    if (l.kind == "embedScene") {
        const bool tinted = l.fillType == "color";
        const bool covered = (l.fillType == "media" && !l.mediaUri.empty() && !l.video) || l.fillType == "gradient";
        if (tinted) {
            SkPaint tint;
            tint.setColorFilter(SkColorFilters::Blend(ColorAt(l.fillColor, t, kWhite), nullptr, SkBlendMode::kSrcATop));
            canvas->saveLayer(nullptr, &tint);
        }
        if (covered) {
            canvas->saveLayer(nullptr, nullptr);
            canvas->save();
        }
        gNearGroups += l.nearby;
        DrawGroup(canvas, l, timeMs, pictures);
        gNearGroups -= l.nearby;
        if (covered) {
            canvas->restore();
            const SkPath area = SkPath::Rect(SkRect::MakeXYWH(-l.innerWidth / 2.0f, -l.innerHeight / 2.0f, (float)l.innerWidth, (float)l.innerHeight));
            SkPaint atop;
            atop.setBlendMode(SkBlendMode::kSrcATop);
            canvas->saveLayer(nullptr, &atop);
            if (l.fillType == "media") {
                DrawMedia(canvas, l, area, 1.0f, pictures, t);
            } else {
                SkPaint paint;
                paint.setAntiAlias(true);
                paint.setShader(GradientShader(l.gradient, area.getBounds(), 1.0f));
                canvas->drawPath(area, paint);
            }
            canvas->restore();
            canvas->restore();
        }
        if (tinted) canvas->restore();
        canvas->restore();
        if (edged) canvas->restoreToCount(saved);
        return drawn;
    }
    if (l.kind == "drawing") {
        DrawDrawing(canvas, l, alpha, t);
    } else if (l.fillType == "color") {
        drawn.fill = fill.fA > 0;
        if (l.text) DrawText(canvas, l, t, FillPaint(fill), Fps());
        else canvas->drawPath(path, FillPaint(fill));
    } else if (l.fillType == "media" || l.fillType == "gradient") {
        drawn.fill = true;
        const LayerEffect* dp = l.text ? l.effect("absent.drawingprogress") : nullptr;
        const bool masked = l.text && (TextAnimated(l) || (dp && dp->value("style", t, 0) >= 0.5f));
        canvas->save();
        if (masked) {
            SkPaint inside;
            inside.setBlendMode(SkBlendMode::kSrcIn);
            canvas->saveLayer(nullptr, nullptr);
            DrawText(canvas, l, t, FillPaint(kWhite), Fps(), TextPart::kPlain);
            canvas->saveLayer(nullptr, &inside);
        } else if (l.text) {
            canvas->clipPath(TextGlyphPath(l), true);
        }
        if (l.fillType == "media") {
            DrawMedia(canvas, l, path, alpha, pictures, t, timeMs);
        } else {
            SkPaint paint;
            paint.setAntiAlias(true);
            paint.setShader(GradientShader(l.gradient, path.getBounds(), alpha));
            if (paint.getShader() && masked) canvas->drawPaint(paint);
            else if (paint.getShader()) canvas->drawPath(path, paint);
        }
        if (masked) {
            canvas->restore();
            canvas->restore();
        }
        canvas->restore();
        if (l.text) DrawText(canvas, l, t, FillPaint({1, 1, 1, std::clamp(alpha, 0.0f, 1.0f)}), Fps(), TextPart::kColor);
    }
    canvas->restore();
    if (edged) canvas->restoreToCount(saved);
    else if (stroked) drawn.stroked = DrawStroke(canvas, l, StrokeGeometry(l, path, t).makeTransform(m), t, alpha, outline);
    return drawn;
}

Drawn DrawBody(SkCanvas* canvas, const Layer& l, double timeMs, float t, const SkMatrix& m, const SkPath& path, float alpha,
               const MediaPictures& pictures, bool outline) {
    const bool masked = BrushMasked(l);
    if ((l.paint.empty() && !masked) || !(alpha > 0)) return DrawLayerBody(canvas, l, timeMs, t, m, path, alpha, pictures, outline);
    SkPaint whole;
    whole.setAlphaf(std::clamp(alpha, 0.0f, 1.0f));
    canvas->saveLayer(nullptr, &whole);
    const Drawn drawn = DrawLayerBody(canvas, l, timeMs, t, m, path, 1, pictures, outline);
    canvas->save();
    canvas->concat(m);
    if (!l.paint.empty()) {
        canvas->save();
        const SkRect box = path.getBounds();
        if (l.kind != "drawing" && !l.paintSpill && !box.isEmpty()) canvas->clipRect(box, true);
        DrawPaint(canvas, l);
        canvas->restore();
    }
    if (masked) DrawBrushMask(canvas, l);
    canvas->restore();
    canvas->restore();
    return drawn;
}

bool SelfOverlaps(const Layer& l) {
    return l.kind == "drawing" || l.kind == "embedScene" || l.kind == "model" || (l.stroke.present && l.stroke.enabled);
}

sk_sp<SkColorFilter> CopyTint(const RepeatCopy& look) {
    static const sk_sp<SkRuntimeEffect> effect = SkRuntimeEffect::MakeForColorFilter(SkString(R"(
layout(color) uniform half4 tint;
uniform float amount;
uniform float mode;
float lum(float3 c) { return dot(c, float3(0.3, 0.59, 0.11)); }
float3 withLum(float3 c, float l) {
    c += l - lum(c);
    float k = lum(c), n = min(min(c.r, c.g), c.b), x = max(max(c.r, c.g), c.b);
    if (n < 0) c = k + (c - k) * k / (k - n);
    if (x > 1) c = k + (c - k) * (1 - k) / (x - k);
    return c;
}
half4 main(half4 color) {
    float a = color.a;
    if (a <= 0) return half4(0);
    float3 u = float3(color.rgb) / a, s = float3(tint.rgb);
    float4 blended = float4(s * tint.a, tint.a);
    if (mode > 0.5) {
        if (mode > 1.5) {
            float n = min(min(s.r, s.g), s.b), x = max(max(s.r, s.g), s.b);
            s = x > n ? (s - n) * (max(max(u.r, u.g), u.b) - min(min(u.r, u.g), u.b)) / (x - n) : float3(0);
        }
        blended = float4(mix(u, withLum(s, lum(u)), float(tint.a)), 1);
    }
    return half4(mix(float4(u, 1), blended, amount) * a);
}
)")).effect;
    const bool known = look.tintMode == SkBlendMode::kSrcIn || look.tintMode == SkBlendMode::kColor || look.tintMode == SkBlendMode::kHue;
    if (!effect || !known) return SkColorFilters::Lerp(look.tinted, nullptr, SkColorFilters::Blend(look.tint, nullptr, look.tintMode));
    SkRuntimeColorFilterBuilder b(effect);
    b.uniform("tint") = SkV4{look.tint.fR, look.tint.fG, look.tint.fB, look.tint.fA};
    b.uniform("amount") = std::clamp(look.tinted, 0.0f, 1.0f);
    b.uniform("mode") = look.tintMode == SkBlendMode::kSrcIn ? 0.0f : look.tintMode == SkBlendMode::kColor ? 1.0f : 2.0f;
    return b.makeColorFilter();
}

void ReleaseLayers(SkCanvas* canvas) {
    const SkIRect seen = canvas->getDeviceClipBounds();
    if (seen.isEmpty()) return;
    SkPaint same;
    same.setBlendMode(SkBlendMode::kSrc);
    const SkRect pixel = SkRect::Make(SkIRect::MakeXYWH(seen.left(), seen.top(), 1, 1));
    canvas->save();
    canvas->resetMatrix();
    KeepLayer(canvas);
    canvas->saveLayer(SkCanvas::SaveLayerRec(&pixel, &same, SkCanvas::kInitWithPrevious_SaveLayerFlag));
    canvas->restore();
    canvas->restore();
}

const char* const kParticles = "absent.particles";
const char* const kParticular = "absent.particular";
const char* const kRaster = "absent.rastertransform";

bool Emits(const LayerEffect& e) { return !e.hidden && (e.id == kParticles || e.id == kParticular); }

float Setting(const LayerEffect& e, const char* name, float t, float fallback, int i) {
    const Property* p = e.prop(name);
    const float v = p ? p->anim.get(i, t, fallback) : fallback;
    return std::isfinite(v) ? v : fallback;
}

float Highest(const LayerEffect& e, const char* name, float fallback) {
    const Property* p = e.prop(name);
    if (!p) return fallback;
    const Anim& a = p->anim;
    if (a.keys.empty()) return !a.value.empty() && std::isfinite(a.value[0]) ? a.value[0] : fallback;
    float most = -1e30f;
    for (const Keyframe& k : a.keys) {
        if (!k.v.empty() && std::isfinite(k.v[0])) most = std::max(most, k.v[0]);
    }
    if (a.hasLead && !a.lead.v.empty() && std::isfinite(a.lead.v[0])) most = std::max(most, a.lead.v[0]);
    return most > -1e30f ? most : fallback;
}

particles::Settings ParticleSettings(const LayerEffect& e, float t) {
    particles::Settings s;
    const auto v = [&](const char* name, float fallback) { return Setting(e, name, t, fallback); };
    const auto pick = [&](const char* name, int most) { return std::clamp((int)std::lround(v(name, 0)), 0, most); };
    s.kind = pick("kind", 8);
    s.emission = pick("emission", 2);
    s.colouring = pick("colorMode", 2);
    s.beatEvery = 1 << pick("beats", 2);
    s.follow = pick("orientation", 1) == 1;
    s.prewarm = v("prewarm", 1) >= 0.5f;
    s.depth = v("depth", 0) >= 0.5f;
    s.zSpeed = v("zSpeed", 0);
    s.zSpread = v("zSpread", 0);
    s.perspective = v("perspective", 1);
    s.rate = v("rate", 40);
    s.count = v("count", 100);
    s.start = v("start", 0);
    s.every = v("every", 0);
    s.bpm = v("bpm", 120);
    s.lifetime = v("lifetime", 10);
    s.lifeVariation = v("lifeVariation", 0.2f);
    s.speed = v("speed", 30);
    s.speedVariation = v("speedVariation", 0.5f);
    s.direction = v("direction", 90);
    s.spread = v("spread", 40);
    s.gravity = v("gravity", 300);
    s.wind = v("wind", 0);
    s.drag = v("drag", 1.2f);
    s.swirl = v("swirl", 18);
    s.swirlSpeed = v("swirlSpeed", 0.25f);
    s.size = v("size", 1);
    s.sizeVariation = v("sizeVariation", 0.6f);
    s.endSize = v("endSize", 1);
    s.spin = v("spin", 0);
    s.spinVariation = v("spinVariation", 0.5f);
    s.randomRotation = v("randomRotation", 1);
    s.fadeIn = v("fadeIn", 0.05f);
    s.fadeOut = v("fadeOut", 0.15f);
    s.twinkle = v("twinkle", 0);
    s.colorVariation = v("colorVariation", 0);
    const float second[3] = {0x8f / 255.0f, 0xd3 / 255.0f, 1};
    for (int i = 0; i < 3; i++) {
        s.color[i] = Setting(e, "color", t, 1, i + 1);
        s.color2[i] = Setting(e, "color2", t, second[i], i + 1);
    }
    return s;
}

constexpr int kCell = 96, kSheetColumns = 4, kSheetRows = 3;
constexpr float kSpriteSize[] = {18, 36, 28, 44, 16, 34, 30, 30};

int SpriteCell(int kind, int frame) {
    static const int cells[] = {0, 1, 2, 6, 7, 8, 9, 10};
    return kind == particles::kConfetti ? 2 + std::clamp(frame, 0, 3) : cells[std::clamp(kind, 0, 7)];
}

SkRect CellRect(int cell) {
    return SkRect::MakeXYWH((float)(cell % kSheetColumns * kCell), (float)(cell / kSheetColumns * kCell), (float)kCell, (float)kCell);
}

sk_sp<SkShader> Fade(float radius, const std::vector<std::pair<float, float>>& stops) {
    std::vector<SkColor4f> colors;
    std::vector<float> at;
    for (const auto& [where, alpha] : stops) {
        at.push_back(where);
        colors.push_back({1, 1, 1, alpha});
    }
    return SkShaders::RadialGradient({0, 0}, radius, SkGradient(SkGradient::Colors(colors, at, SkTileMode::kClamp), {}));
}

sk_sp<SkImage> SpriteSheet() {
    static const sk_sp<SkImage> sheet = [] {
        SkPictureRecorder recorder;
        SkCanvas* c = recorder.beginRecording(SkRect::MakeWH((float)(kSheetColumns * kCell), (float)(kSheetRows * kCell)));
        const float r = kCell / 2.0f - 6;
        const auto cell = [&](int i, const std::function<void(SkPaint&)>& draw) {
            SkPaint paint;
            paint.setAntiAlias(true);
            paint.setColor(SK_ColorWHITE);
            c->save();
            c->translate((i % kSheetColumns + 0.5f) * kCell, (i / kSheetColumns + 0.5f) * kCell);
            draw(paint);
            c->restore();
        };
        cell(0, [&](SkPaint& p) {
            p.setShader(Fade(r, {{0, 1}, {0.35f, 0.92f}, {0.7f, 0.42f}, {1, 0}}));
            c->drawCircle(0, 0, r, p);
        });
        cell(1, [&](SkPaint& p) {
            const SkPoint ends[2] = {{-r, 0}, {r, 0}};
            const SkColor4f colors[] = {{1, 1, 1, 0}, {1, 1, 1, 0.5f}, {1, 1, 1, 1}};
            const float at[] = {0, 0.55f, 1};
            p.setShader(SkShaders::LinearGradient(ends, SkGradient(SkGradient::Colors(colors, at, SkTileMode::kClamp), {})));
            p.setMaskFilter(SkMaskFilter::MakeBlur(kNormal_SkBlurStyle, r * 0.05f));
            c->drawRRect(SkRRect::MakeRectXY(SkRect::MakeLTRB(-r, -r * 0.14f, r, r * 0.14f), r * 0.14f, r * 0.14f), p);
        });
        for (int f = 0; f < 4; f++) {
            cell(2 + f, [&](SkPaint& p) {
                const float wide[] = {1, 0.72f, 0.42f, 0.14f}, grey[] = {1, 0.86f, 0.74f, 0.62f};
                p.setColor4f({grey[f], grey[f], grey[f], 1});
                const float w = r * 0.72f * wide[f], h = r * 0.42f;
                c->drawRRect(SkRRect::MakeRectXY(SkRect::MakeLTRB(-w, -h, w, h), 3, 3), p);
            });
        }
        cell(6, [&](SkPaint& p) {
            p.setShader(Fade(r, {{0, 0.05f}, {0.6f, 0.1f}, {0.84f, 0.45f}, {0.93f, 0.95f}, {1, 0}}));
            c->drawCircle(0, 0, r, p);
            SkPaint shine;
            shine.setAntiAlias(true);
            shine.setColor4f({1, 1, 1, 0.9f});
            shine.setMaskFilter(SkMaskFilter::MakeBlur(kNormal_SkBlurStyle, r * 0.04f));
            c->save();
            c->translate(-r * 0.42f, -r * 0.42f);
            c->rotate(-45);
            c->drawOval(SkRect::MakeLTRB(-r * 0.22f, -r * 0.1f, r * 0.22f, r * 0.1f), shine);
            c->restore();
        });
        cell(7, [&](SkPaint& p) {
            p.setShader(Fade(r, {{0, 1}, {0.15f, 0.7f}, {0.45f, 0.2f}, {1, 0}}));
            c->drawCircle(0, 0, r, p);
        });
        cell(8, [&](SkPaint& p) {
            SkPathBuilder b;
            b.moveTo(0, r * 0.85f);
            b.cubicTo(-r * 0.2f, r * 0.62f, -r * 0.95f, r * 0.25f, -r * 0.95f, -r * 0.25f);
            b.cubicTo(-r * 0.95f, -r * 0.75f, -r * 0.3f, -r * 0.95f, 0, -r * 0.45f);
            b.cubicTo(r * 0.3f, -r * 0.95f, r * 0.95f, -r * 0.75f, r * 0.95f, -r * 0.25f);
            b.cubicTo(r * 0.95f, r * 0.25f, r * 0.2f, r * 0.62f, 0, r * 0.85f);
            b.close();
            c->drawPath(b.detach(), p);
        });
        cell(9, [&](SkPaint& p) {
            SkPathBuilder b;
            for (int i = 0; i < 10; i++) {
                const float a = (-90 + 36 * i) * kRadians, k = i % 2 ? r * 0.45f : r * 0.92f;
                if (i == 0) b.moveTo(std::cos(a) * k, std::sin(a) * k);
                else b.lineTo(std::cos(a) * k, std::sin(a) * k);
            }
            b.close();
            p.setStrokeJoin(SkPaint::kRound_Join);
            p.setStrokeWidth(r * 0.08f);
            p.setStyle(SkPaint::kStrokeAndFill_Style);
            c->drawPath(b.detach(), p);
        });
        cell(10, [&](SkPaint& p) {
            SkPathBuilder b;
            b.moveTo(0, r * 0.95f);
            b.cubicTo(r * 0.78f, r * 0.42f, r * 0.72f, -r * 0.55f, r * 0.3f, -r * 0.93f);
            b.lineTo(0, -r * 0.68f);
            b.lineTo(-r * 0.3f, -r * 0.93f);
            b.cubicTo(-r * 0.72f, -r * 0.55f, -r * 0.78f, r * 0.42f, 0, r * 0.95f);
            b.close();
            const SkPoint ends[2] = {{0, -r}, {0, r}};
            const SkColor4f colors[] = {{1, 1, 1, 1}, {0.8f, 0.8f, 0.8f, 1}};
            p.setShader(SkShaders::LinearGradient(ends, SkGradient(SkGradient::Colors(colors, SkTileMode::kClamp), {})));
            c->drawPath(b.detach(), p);
        });
        return SkImages::DeferredFromPicture(recorder.finishRecordingAsPicture(), {kSheetColumns * kCell, kSheetRows * kCell}, nullptr, nullptr,
                                             SkImages::BitDepth::kU8, SkColorSpace::MakeSRGB());
    }();
    return sheet;
}

sk_sp<SkImage> Uploaded(const sk_sp<SkImage>& image, bool mipmapped) {
    return image && gEffects && gEffects->upload ? gEffects->upload(image, mipmapped) : image;
}

struct Sprite {
    sk_sp<SkImage> image;
    SkPoint anchor = {0, 0};
    float scale = 1;
};

Sprite LayerSprite(SkCanvas* canvas, const Layer& l, double timeMs, float t, const SkMatrix& m, const SkPath& path, const MediaPictures& pictures,
                   float largest) {
    Sprite out;
    const SkRect box = path.getBounds();
    const SkPoint centre = m.mapPoint(box.center());
    const SkMatrix shape = SkMatrix::Translate(-centre.fX, -centre.fY) * m;
    const float room = l.stroke.present && l.stroke.enabled ? l.stroke.size.get(0, t, 0) * std::max(l.stroke.endSize, 1.0f) * 3 + 2 : 2;
    const SkRect drawn = shape.mapRect(box.makeOutset(room, room));
    if (drawn.isEmpty() || !drawn.isFinite()) return out;
    float scale = std::clamp(canvas->getTotalMatrix().getMaxScale(), 1.0f, 4.0f) * std::clamp(largest, 0.05f, 2.0f);
    const float side = std::max(drawn.width(), drawn.height()) * scale;
    if (side > 1024) scale *= 1024 / side;
    SkPictureRecorder recorder;
    const ShownScale onScreen(SkMatrix::Scale(scale, scale));
    DrawBody(recorder.beginRecording(drawn), l, timeMs, t, shape, path, 1, pictures, false);
    const SkMatrix place = SkMatrix::Translate(1, 1) * SkMatrix::Scale(scale, scale) * SkMatrix::Translate(-drawn.left(), -drawn.top());
    const SkISize size = {(int)std::ceil(drawn.width() * scale) + 2, (int)std::ceil(drawn.height() * scale) + 2};
    out.image = SkImages::DeferredFromPicture(recorder.finishRecordingAsPicture(), size, &place, nullptr, SkImages::BitDepth::kU8,
                                              SkColorSpace::MakeSRGB());
    out.anchor = place.mapPoint({0, 0});
    out.scale = scale;
    return out;
}

void DrawParticles(SkCanvas* canvas, const std::vector<Layer>& siblings, const Layer& l, const LayerEffect& e, double timeMs, float t,
                   const SkMatrix& m, const SkPath& path, float alpha, const MediaPictures& pictures) {
    const double length = std::max(1, l.endTime - l.startTime);
    particles::Field field;
    field.seed = particles::Mix(particles::Mix((uint64_t)(l.noiseId ? l.noiseId : l.id)) ^
                                particles::Mix((uint64_t)std::llround((double)Setting(e, "seed", t, 0) * 1000) + 0x51ed27ull));
    field.unit = gScene && gScene->width > 0 && gScene->height > 0 ? std::min(gScene->width, gScene->height) / 1080.0f : 1.0f;
    field.rateMost = Highest(e, "rate", 40);
    field.lifeMost = Highest(e, "lifetime", 10) * (1 + std::clamp(Highest(e, "lifeVariation", 0.2f), 0.0f, 1.0f));
    field.animated = std::any_of(e.props.begin(), e.props.end(), [](const Property& p) { return !p.anim.keys.empty(); });
    field.fps = Fps();
    field.origin = l.startTime / 1000.0;
    if (gScene) field.beats = gScene->beats;
    field.at = [&](double s) { return ParticleSettings(e, (float)(s * 1000 / length)); };
    const SkRect box = path.getBounds();
    const int emitter = std::clamp((int)std::lround(Setting(e, "emitter", t, 1)), 0, 3);
    const float reach = std::max(0.0f, Setting(e, "emitterSize", t, 1));
    const SkPoint centre = box.center() + SkVector{Setting(e, "position", t, 0, 0), Setting(e, "position", t, 0, 1)};
    std::vector<SkPoint> rim;
    if (emitter == particles::kOutline) {
        const SkPath outline = l.text ? TextGlyphPath(l, t, Fps()) : path;
        SkPathMeasure measure(outline, false);
        float total = 0;
        do total += measure.getLength();
        while (measure.nextContour());
        SkPathMeasure walk(outline, false);
        float done = 0, span = walk.getLength();
        for (int i = 0; i < 512 && total > 0; i++) {
            const float d = (i + 0.5f) * total / 512;
            while (done + span < d && walk.nextContour()) {
                done += span;
                span = walk.getLength();
            }
            SkPoint p;
            if (walk.getPosTan(std::clamp(d - done, 0.0f, span), &p, nullptr)) rim.push_back(p);
        }
    }
    const double step = std::max(1.0 / std::max(field.fps, 1.0), field.lifeMost / 240.0);
    const bool deep = Setting(e, "depth", t, 0) >= 0.5f;
    SkM44 turned;
    if (deep) {
        const Placement now = Effective(siblings, l, timeMs, 0);
        turned = Turn(now.rotation) * now.tilt * Turn(-now.rotation);
        for (int row = 0; row < 3; row++) for (int col = 0; col < 3; col++) field.orient[row * 3 + col] = turned.rc(row, col);
    }
    std::unordered_map<int64_t, SkMatrix> placed;
    const auto placedAt = [&](int64_t k) -> const SkMatrix& {
        auto found = placed.find(k);
        if (found == placed.end()) {
            const double at = l.startTime + k * step * 1000;
            Placement p = Effective(siblings, l, at, 0);
            if (deep && l.projected && Turn(p.rotation) * p.tilt * Turn(-p.rotation) != turned) p.space = p.space * p.tilt.transpose() * Turn(-p.rotation) * turned * Turn(p.rotation);
            found = placed.emplace(k, MatrixOf(p, l, l.localTime(at))).first;
        }
        return found->second;
    };
    field.emit = [&](double born, float u, float v, float direction, float* x, float* y) {
        SkPoint p = centre;
        if (emitter == particles::kArea) {
            p += SkVector{(u - 0.5f) * box.width() * reach, (v - 0.5f) * box.height() * reach};
        } else if (emitter == particles::kOutline && !rim.empty()) {
            p = rim[std::min(rim.size() - 1, (size_t)(u * rim.size()))];
        } else if (emitter == particles::kLine) {
            const float a = direction * kRadians;
            SkMatrix inverse;
            const bool turned = placedAt((int64_t)std::floor(born / step)).invert(&inverse);
            SkVector d = turned ? inverse.mapVector(std::cos(a), std::sin(a)) : SkVector{std::cos(a), std::sin(a)};
            if (!d.normalize()) d = {0, 1};
            const SkVector across = {-d.fY, d.fX};
            const float back = (std::fabs(d.fX) * box.width() + std::fabs(d.fY) * box.height()) / 2;
            const float half = (std::fabs(across.fX) * box.width() + std::fabs(across.fY) * box.height()) / 2 * reach;
            p += across * ((2 * u - 1) * half) - d * back;
        }
        const double at = born / step;
        const int64_t k = (int64_t)std::floor(at);
        const float w = (float)(at - k);
        const SkPoint a = placedAt(k).mapPoint(p), b = w > 0 ? placedAt(k + 1).mapPoint(p) : a;
        *x = a.fX + (b.fX - a.fX) * w;
        *y = a.fY + (b.fY - a.fY) * w;
    };
    std::vector<particles::Particle> list;
    particles::Simulate(field, std::max(0.0, (l.steppedMs(timeMs) - l.startTime) / 1000.0), &list);
    if (list.empty()) return;
    const particles::Settings look = ParticleSettings(e, t);
    const bool layered = look.kind == particles::kLayer;
    Sprite sprite;
    if (layered) {
        sprite = LayerSprite(canvas, l, timeMs, t, m, path, pictures,
                             Highest(e, "size", 1) * (1 + std::clamp(look.sizeVariation, 0.0f, 1.0f)) * std::max(1.0f, look.endSize));
        sprite.image = Uploaded(sprite.image, false);
    } else {
        sprite.image = Uploaded(SpriteSheet(), true);
        sprite.anchor = {kCell / 2.0f, kCell / 2.0f};
        sprite.scale = kCell / (kSpriteSize[std::clamp(look.kind, 0, 7)] * field.unit);
    }
    if (!sprite.image) return;
    const float tint = layered ? std::clamp(Setting(e, "tint", t, 0), 0.0f, 1.0f) : 1.0f;
    const SkRect whole = SkRect::MakeIWH(sprite.image->width(), sprite.image->height());
    const SkRect seen = canvas->getLocalClipBounds();
    std::vector<SkRSXform> xforms;
    std::vector<SkRect> cells;
    std::vector<SkColor> colors;
    std::vector<float> depths;
    xforms.reserve(list.size());
    cells.reserve(list.size());
    colors.reserve(list.size());
    SkRect cull = SkRect::MakeEmpty();
    for (const particles::Particle& p : list) {
        const SkRect cell = layered ? whole : CellRect(SpriteCell(look.kind, p.frame));
        const float scale = p.size / sprite.scale, r = scale * std::max(cell.width(), cell.height());
        const SkRect around = SkRect::MakeLTRB(p.x - r, p.y - r, p.x + r, p.y + r);
        if (!SkRect::Intersects(around, seen)) continue;
        cull.join(around);
        xforms.push_back(SkRSXform::MakeFromRadians(scale, p.angle, p.x, p.y, sprite.anchor.fX, sprite.anchor.fY));
        cells.push_back(cell);
        colors.push_back(SkColor4f{1 + (p.r - 1) * tint, 1 + (p.g - 1) * tint, 1 + (p.b - 1) * tint, std::clamp(p.alpha, 0.0f, 1.0f)}.toSkColor());
        depths.push_back(p.z);
    }
    if (xforms.empty()) return;
    const int blend = std::clamp((int)std::lround(Setting(e, "blend", t, 0)), 0, 2);
    SkPaint paint;
    paint.setAlphaf(std::clamp(alpha, 0.0f, 1.0f));
    paint.setBlendMode(blend == 1 ? SkBlendMode::kPlus : blend == 2 ? SkBlendMode::kScreen : SkBlendMode::kSrcOver);
    const SkSamplingOptions sampling = layered ? SkSamplingOptions(SkFilterMode::kLinear) : SkSamplingOptions(SkFilterMode::kLinear, SkMipmapMode::kLinear);
    if (depth::Pass* pass = depth::Active(); pass && pass->target == &l) {
        const int source = pass->add(canvas->getTotalMatrix(), blend == 0 ? pass->styled(paint) : paint);
        pass->sources[source].sprite = sprite.image;
        pass->sources[source].sampling = sampling;
        for (size_t i = 0; i < xforms.size(); i++) pass->sprite(source, xforms[i], cells[i], colors[i], pass->at(depths[i]));
        return;
    }
    canvas->drawAtlas(sprite.image.get(), xforms, cells, colors, SkBlendMode::kModulate, sampling, &cull, &paint);
}

bool Scatters(const Layer& group) {
    return std::any_of(group.inner().begin(), group.inner().end(), [](const Layer& c) {
        return c.kind == "camera" || c.kind == "model" || c.projected || !IsNormal(c.blending) || HasRepeat(c) || Spreads(c) || (c.text && TextAnimated(c)) ||
               std::any_of(c.effects.begin(), c.effects.end(), Emits) || (c.kind == "embedScene" && Scatters(c));
    });
}

bool Unseen(const Layer& l, double timeMs) {
    return l.kind != "camera" && (!l.activeAt(timeMs) || l.opacity.get(0, l.localTime(timeMs), 1) <= 0) &&
           std::none_of(l.effects.begin(), l.effects.end(), [](const LayerEffect& e) { return !e.hidden; });
}

bool StaysInside(const Layer& l, double timeMs) {
    if (l.kind == "camera" || l.kind == "model" || l.projected || ShadowOn(l) || !l.paint.empty()) return false;
    if (std::any_of(l.effects.begin(), l.effects.end(), [](const LayerEffect& e) { return !e.hidden; })) return false;
    if (l.stroke.present && l.stroke.enabled && (l.stroke.start != "none" || l.stroke.end != "none" || (l.stroke.join == "miter" && l.shape != ".rect"))) return false;
    if (l.kind != "embedScene" || l.fixedPrecompose) return true;
    const double inner = NestedTime(l, timeMs);
    return std::all_of(l.inner().begin(), l.inner().end(), [&](const Layer& c) {
        if (Unseen(c, inner)) return true;
        const Placement p = Effective(l.inner(), c, inner, 0);
        const bool edged = (c.stroke.present && c.stroke.enabled) || std::any_of(c.borders.begin(), c.borders.end(), [](const Edge& e) { return e.enabled; });
        return StaysInside(c, inner) && !(edged && c.kind == "embedScene") && p.z == 0 && p.tilt == SkM44();
    });
}

static void TiledArea(const Layer& l, double timeMs, const SkMatrix& m, SkRect* area) {
    if (l.kind != "embedScene" || !gEffects->wraps || !gEffects->wraps(l)) return;
    const auto tiles = std::find_if(l.effects.begin(), l.effects.end(), [](const LayerEffect& e) { return !e.hidden && TilesEffect(e.id); });
    const SkRect content = DrawnBounds(l, timeMs, m, (size_t)(tiles - l.effects.begin()));
    if (content.isFinite() && !content.isEmpty()) *area = content;
}

void DrawContent(SkCanvas* canvas, const std::vector<Layer>& siblings, const Layer& l, double timeMs, float alpha,
                 bool decorate, const MediaPictures& pictures, const std::vector<LayerCopy>* copies) {
    const float t = l.localTime(timeMs);
    const SkMatrix seen = SiblingMatrix(siblings, l, timeMs);
    SkMatrix m = seen;
    gTilted += Tilts(l) && seen.hasPerspective();
    const SkPath path = BodyPath(l, t);
    Drawn drawn;
    const SkPath scenePath = path.makeTransform(m);
    const bool effects = EffectsApply(siblings, l);
    const bool pixelEdged = decorate && EdgedByPixels(siblings, l, pictures);
    const bool bordered = decorate && std::any_of(l.borders.begin(), l.borders.end(), [&](const Edge& e) { return ShaderBorder(l, e, t, pixelEdged); });
    const bool early = pixelEdged && bordered && SeesPrevious(siblings, l) && !gEffects->lifted(l);
    const auto order = [&](const LayerEffect& e) { return std::clamp((int)std::lround(Setting(e, "layer", t, 0)), 0, 2); };
    const bool emits = std::any_of(l.effects.begin(), l.effects.end(), Emits);
    int lift = -1;
    if (emits && effects && gEffects->lifted(l)) {
        for (size_t i = 0; i < l.effects.size(); i++) {
            if (!l.effects[i].hidden && l.effects[i].id == "absent.backdrop") lift = (int)i;
        }
    }
    const bool alone = emits && std::any_of(l.effects.begin(), l.effects.end(), [&](const LayerEffect& e) {
        if (!Emits(e)) return false;
        return e.id == kParticular ? !particular::ShowSource(e, t) : order(e) == 2;
    });
    SkMatrix flat, projection, unproject;
    Placement facing;
    const bool onPlane = effects && l.projected && l.kind != "model" && !copies && !emits && !gEffects->lifted(l) && !gEffects->behind(l) &&
                         SeenPlacement(l, timeMs, &facing, true) && (flat = MatrixOf(facing, l, t, true)).invert(&unproject) &&
                         (projection = SkMatrix::Concat(seen, unproject)).invert(&unproject) && projection.isFinite();
    auto own = [&](SkCanvas* canvas) {
        if (!copies) {
            drawn = DrawBody(canvas, l, timeMs, t, m, path, alpha, pictures, bordered);
            return;
        }
        const float room = l.stroke.present && l.stroke.enabled ? l.stroke.size.get(0, t, 0) * std::max(l.stroke.endSize, 1.0f) * 3 + 2 : 2;
        const bool single = !l.text && l.kind != "drawing" && l.kind != "embedScene" && l.kind != "model" && l.fillType == "color" &&
                            !(l.stroke.present && l.stroke.enabled);
        const SkIRect seen = canvas->getDeviceClipBounds();
        const float frame = std::max(1.0f, (float)seen.width() * (float)seen.height());
        const bool plainText = l.text && !TextAnimated(l);
        float spent = 0;
        sk_sp<SkImage> sprite;
        SkRect area = l.kind == "model" ? ModelBounds(l, timeMs) : SkRect::MakeEmpty();
        const bool group = l.kind == "embedScene" && FastShutterBlur() && !m.hasPerspective() && !Scatters(l) &&
                           std::count_if(copies->begin(), copies->end(), [&](const LayerCopy& c) { return c.timeMs == timeMs; }) > 1;
        if (group) {
            area = DrawnBounds(l, timeMs, m);
            const float room = std::max(std::max(area.width(), area.height()) / 2, gScene ? std::max(gScene->width, gScene->height) / 4.0f : 0.0f);
            if (!area.isFinite()) area = SkRect::MakeEmpty();
            if (!area.isEmpty()) area.outset(room, room);
        }
        float k = 0;
        if (!area.isEmpty()) {
            for (const LayerCopy& c : *copies) {
                const float s = c.timeMs == timeMs ? SkMatrix::Concat(canvas->getTotalMatrix(), c.scene).getMaxScale() : 0;
                k = std::max(k, s > 0 ? s : c.timeMs == timeMs ? 1.0f : 0.0f);
            }
            k = std::min(k, 2048 / std::max(area.width(), area.height()));
            const SkImageInfo info = SkImageInfo::MakeN32Premul((int)std::ceil(area.width() * k) + 2, (int)std::ceil(area.height() * k) + 2);
            sk_sp<SkSurface> surface = k > 0 ? canvas->makeSurface(info) : nullptr;
            if (!surface && k > 0 && !group) surface = SkSurfaces::Raster(info);
            if (surface) {
                SkCanvas* s = surface->getCanvas();
                s->clear(SK_ColorTRANSPARENT);
                s->translate(1, 1);
                s->scale(k, k);
                s->translate(-area.left(), -area.top());
                if (group) drawn = DrawBody(s, l, timeMs, t, m, path, 1, pictures, false);
                else DrawModel(s, l, timeMs, 1, pictures);
                sprite = surface->makeImageSnapshot();
            }
        }
        for (const LayerCopy& c : *copies) {
            const bool now = c.timeMs == timeMs;
            if (sprite && now) {
                SkPaint paint;
                paint.setAlphaf(std::clamp(alpha * c.look.alpha, 0.0f, 1.0f));
                paint.setBlendMode(c.look.mode);
                if (c.look.tinted > 0) paint.setColorFilter(CopyTint(c.look));
                canvas->save();
                canvas->concat(c.scene);
                canvas->translate(area.left(), area.top());
                canvas->scale(1 / k, 1 / k);
                canvas->drawImage(sprite, -1, -1, SkSamplingOptions(SkFilterMode::kLinear), &paint);
                canvas->restore();
                continue;
            }
            const float tc = now ? t : l.localTime(c.timeMs);
            const SkMatrix& mc = c.layer;
            const SkPath pc = now ? path : BodyPath(l, tc);
            const bool tinted = c.look.tinted > 0;
            const bool styled = tinted || c.look.mode != SkBlendMode::kSrcOver;
            if (styled && single) {
                const SkColor4f fill = ColorAt(l.fillColor, tc, kWhite, alpha);
                SkPaint paint = FillPaint({fill.fR, fill.fG, fill.fB, fill.fA * c.look.alpha});
                paint.setBlendMode(c.look.mode);
                if (tinted) paint.setColorFilter(CopyTint(c.look));
                canvas->save();
                canvas->concat(c.scene);
                canvas->concat(mc);
                canvas->drawPath(pc, paint);
                canvas->restore();
                if (now) {
                    drawn = Drawn();
                    drawn.fill = fill.fA > 0;
                }
                continue;
            }
            const bool layered = styled || (c.look.alpha < 1 && SelfOverlaps(l));
            canvas->save();
            canvas->concat(c.scene);
            if (layered) {
                SkPaint paint;
                paint.setAlphaf(c.look.alpha);
                paint.setBlendMode(c.look.mode);
                if (tinted) paint.setColorFilter(CopyTint(c.look));
                SkRect bounds = SkRect::MakeEmpty();
                if (plainText) {
                    const float scale = canvas->getTotalMatrix().getMinScale(), edge = room + (scale > 0 ? 2 / scale : 2);
                    bounds = mc.mapRect(TextInkBounds(l)).makeOutset(edge, edge);
                } else if (!l.text && l.kind != "embedScene" && l.kind != "model") {
                    bounds = pc.makeTransform(mc).getBounds().makeOutset(room, room);
                }
                SkRect device = SkRect::Make(seen);
                if (!bounds.isEmpty() && !device.intersect(canvas->getTotalMatrix().mapRect(bounds))) device.setEmpty();
                spent += device.width() * device.height();
                canvas->saveLayer(bounds.isEmpty() ? nullptr : &bounds, &paint);
            }
            const Drawn d = DrawBody(canvas, l, c.timeMs, tc, mc, pc, layered ? alpha : alpha * c.look.alpha, pictures, false);
            if (layered) canvas->restore();
            canvas->restore();
            if (spent >= 8 * frame) {
                ReleaseLayers(canvas);
                spent = 0;
            }
            if (now) drawn = d;
        }
    };
    auto body = [&](SkCanvas* canvas) {
        gTilted += Tilts(l) && m.hasPerspective();
        if (!emits) return own(canvas);
        depth::Pass* const collector = depth::Active() && depth::Active()->target == &l ? depth::Active() : nullptr;
        const auto mine = [&](SkCanvas* canvas) {
            if (!collector) return own(canvas);
            SkPictureRecorder recorder;
            SkCanvas* c = recorder.beginRecording(SkRect::MakeLTRB(-1e6f, -1e6f, 1e6f, 1e6f));
            const Shifted shifted(c, {0, 0}, canvas);
            c->setMatrix(canvas->getLocalToDevice());
            own(c);
            collector->picture(recorder.finishRecordingAsPicture(), SkMatrix::I(), collector->depth);
        };
        const auto pass = [&](bool behind) {
            for (size_t i = 0; i < l.effects.size(); i++) {
                const LayerEffect& e = l.effects[i];
                if (!Emits(e) || (lift >= 0 && (int)i >= lift)) continue;
                const bool isBehind = e.id == kParticles && order(e) == 1;
                if (isBehind != behind) continue;
                if (e.id == kParticles) {
                    DrawParticles(canvas, siblings, l, e, timeMs, t, m, path, alpha, pictures);
                } else if (e.id == kParticular) {
                    particular::Draw(canvas, gScene, siblings, l, e, timeMs, t, path.getBounds(), alpha);
                }
            }
        };
        pass(true);
        if (!alone) mine(canvas);
        pass(false);
    };
    auto picture = [&](SkCanvas* canvas) {
        if (!early) return body(canvas);
        SkPaint edges;
        canvas->save();
        const PixelSpace space(canvas);
        edges.setImageFilter(BorderFilter(l, t, true, space.unit, space.scale));
        canvas->saveLayer(nullptr, &edges);
        space.leave();
        body(canvas);
        canvas->restore();
        canvas->restore();
    };
    std::function<void(SkCanvas*)> over;
    if (lift >= 0 && std::any_of(l.effects.begin() + lift, l.effects.end(), Emits)) over = [&](SkCanvas* canvas) {
        SkPaint beneath;
        beneath.setBlendMode(SkBlendMode::kDstOver);
        for (size_t i = (size_t)lift + 1; i < l.effects.size(); i++) {
            const LayerEffect& e = l.effects[i];
            if (!Emits(e)) continue;
            const bool behind = e.id == kParticles && order(e) == 1;
            if (behind) canvas->saveLayer(nullptr, &beneath);
            if (e.id == kParticles) {
                DrawParticles(canvas, siblings, l, e, timeMs, t, m, path, alpha, pictures);
            } else if (e.id == kParticular) {
                particular::Draw(canvas, gScene, siblings, l, e, timeMs, t, path.getBounds(), alpha);
            }
            if (behind) canvas->restore();
        }
    };
    const Layer* under = nullptr;
    if (effects && &l > siblings.data() && &l < siblings.data() + siblings.size()) under = &l - 1;
    std::function<void(SkCanvas*)> below;
    if (under) below = [&](SkCanvas* canvas) {
        Override plain;
        plain.unitOpacity = true;
        if (!onPlane) return DrawOne(canvas, siblings, *under, timeMs, pictures, plain);
        canvas->save();
        canvas->concat(unproject);
        DrawOne(canvas, siblings, *under, timeMs, pictures, plain);
        canvas->restore();
    };
    if (onPlane) {
        canvas->save();
        canvas->concat(projection);
        m = flat;
        gGroupDepth++;
    }
    SkRect effectArea = onPlane ? path.makeTransform(m).getBounds() : scenePath.getBounds();
    if (SkRect kept = effectArea; l.nearby && !onPlane && kept.intersect(SkRect::MakeLTRB(-16384, -16384, 16384, 16384))) effectArea = kept;
    SkMatrix effectMatrix = m;
    if (effects) TiledArea(l, timeMs, m, &effectArea);
    if (effects && l.kind == "model") {
        const SkRect body = ModelBounds(l, timeMs);
        if (body.isFinite() && !body.isEmpty() && !path.getBounds().isEmpty()) {
            effectArea = body;
            effectMatrix = SkMatrix::RectToRect(path.getBounds(), body);
        }
    }
    if (!effects || !gEffects->draw(canvas, *gScene, l, timeMs, effectArea, effectMatrix, picture, below, over)) picture(canvas);
    if (onPlane) {
        gGroupDepth--;
        canvas->restore();
        m = seen;
        drawn.stroked = drawn.stroked.makeTransform(projection);
    }
    if (effects && gEffects->lifted(l) && !(gEffects->spills && gEffects->spills(l, timeMs)) && !scenePath.isEmpty()) {
        SkPaint mask;
        mask.setAntiAlias(true);
        if (copies || pixelEdged) {
            SkPaint keep;
            keep.setBlendMode(SkBlendMode::kDstIn);
            canvas->saveLayer(nullptr, &keep);
            if (pixelEdged) body(canvas);
            else for (const auto& copy : CopyOutlines(l, *copies, [&](float at, const SkMatrix& placed) { return EdgePath(l, at).makeTransform(placed); }))
                canvas->drawPath(copy.first, mask);
            canvas->restore();
        } else {
            SkPath outside = Cropped(l, t, path).makeTransform(effectMatrix);
            outside.toggleInverseFillType();
            mask.setBlendMode(SkBlendMode::kClear);
            canvas->drawPath(outside, mask);
        }
    }
    if (!decorate) return;
    const auto drawnArea = [&] {
        const SkRect whole = SkRect::MakeLTRB(-1e6f, -1e6f, 1e6f, 1e6f);
        const double at = l.kind == "embedScene" ? std::max((double)l.startTime, std::min(timeMs, (double)l.endTime)) : timeMs;
        if (copies || m.hasPerspective() || !StaysInside(l, at)) return whole;
        SkRect area = SkRect::MakeEmpty();
        if (l.kind != "embedScene") area = DrawnBounds(l, at, SkMatrix::I());
        else if (!ContentRect(l, at, SkMatrix::I(), &area, true, true, SIZE_MAX, true)) return SkRect::MakeEmpty();
        const float edge = l.stroke.present && l.stroke.enabled ? l.stroke.size.get(0, t, 0) * std::max(l.stroke.endSize, 1.0f) : 0;
        float brush = 0;
        for (const FreehandStroke& s : l.strokes) brush = std::max(brush, s.width);
        area.outset(edge + brush, edge + brush);
        return area.isFinite() && !area.isEmpty() ? m.mapRect(area) : whole;
    };
    if (l.kind == "embedScene") return DrawGroupBorders(canvas, l, t, drawnArea(), m.mapPoint(path.getBounds().center()));
    if (!bordered) return;
    if (pixelEdged) {
        if (!early) DrawGroupBorders(canvas, l, t, drawnArea(), m.mapPoint(path.getBounds().center()), true);
        return;
    }
    const auto regionAt = [&](float at, const SkMatrix& placed, const SkPath& shape, Drawn d) {
        if (copies) {
            d.fill = l.fillType == "color" ? ColorAt(l.fillColor, at, kWhite, alpha).fA > 0 : l.fillType == "media" || l.fillType == "gradient";
            if (l.stroke.present && l.stroke.enabled) d.stroked = DrawStroke(nullptr, l, StrokeGeometry(l, shape, at).makeTransform(placed), at, alpha);
        }
        return Union(d.fill ? (l.text ? TextGlyphPath(l, at, Fps()) : shape).makeTransform(placed) : SkPath(), d.stroked);
    };
    const std::vector<std::pair<SkPath, float>> regions = copies
        ? CopyOutlines(l, *copies, [&](float at, const SkMatrix& placed) { return regionAt(at, placed, EdgePath(l, at), drawn); })
        : std::vector<std::pair<SkPath, float>>{{regionAt(t, m, Cropped(l, t, path), drawn), t}};
    const auto seeThrough = [&](float at) {
        const bool fill = l.fillType == "color" ? ColorAt(l.fillColor, at, kWhite, alpha).fA < 1
                        : l.fillType == "gradient" && std::min(l.gradient.startColor[0], l.gradient.endColor[0]) * alpha < 1;
        return fill || (l.stroke.present && l.stroke.enabled && ColorAt(l.stroke.color, at, kBlack, alpha).fA < 1);
    };
    const bool hollow = std::any_of(regions.begin(), regions.end(), [&](const auto& r) { return seeThrough(r.second); }) ||
                        (copies && std::any_of(copies->begin(), copies->end(), [](const LayerCopy& c) { return c.look.alpha < 1; }));
    SkPaint clear, seam, beneath;
    clear.setAntiAlias(true);
    clear.setBlendMode(SkBlendMode::kClear);
    seam.setStyle(SkPaint::kStroke_Style);
    seam.setStrokeJoin(SkPaint::kRound_Join);
    seam.setStrokeWidth((l.text ? 5 : 2) * PixelUnit(canvas));
    beneath.setBlendMode(SkBlendMode::kDstOver);
    std::vector<SkPath> seams;
    for (const Edge& e : l.borders) {
        SkRect band = SkRect::MakeEmpty();
        for (const auto& [region, at] : regions) {
            if (!ShaderBorder(l, e, at) || region.isEmpty()) continue;
            const float reach = e.size.get(0, at, 6) / 2 + 1;
            if (hollow && e.direction == "outside") band.join(region.getBounds().makeOutset(reach, reach));
            else DrawBorder(canvas, region, e, at);
        }
        if (band.isEmpty()) continue;
        if (seams.empty()) for (const auto& [region, at] : regions) seams.push_back(skpathutils::FillPathWithPaint(region, seam));
        canvas->saveLayer(&band, &beneath);
        for (const auto& [region, at] : regions) {
            if (ShaderBorder(l, e, at) && !region.isEmpty()) DrawBorder(canvas, region, e, at);
        }
        for (size_t i = 0; i < regions.size(); i++) {
            canvas->save();
            canvas->clipPath(seams[i], SkClipOp::kDifference, true);
            canvas->drawPath(regions[i].first, clear);
            canvas->restore();
        }
        canvas->restore();
    }
}

struct FrozenScope {
    const Frozen* saved;
    explicit FrozenScope(const Frozen* now) : saved(gFrozen) { gFrozen = now; }
    ~FrozenScope() { gFrozen = saved; }
};

struct RasterTurn {
    float scale, angle;
    SkVector offset;
};

enum class RasterMotion { kNone, kWhole, kSampled };

template <class Visit> bool AnyRasterAnim(const Layer& l, const Visit& visit) {
    return std::any_of(l.effects.begin(), l.effects.end(), [&](const LayerEffect& e) {
        return !e.hidden && e.id == kRaster && std::any_of(e.props.begin(), e.props.end(), [&](const Property& p) {
            return (p.name == "scale" || p.name == "angle" || p.name == "offset") && visit(p.anim);
        });
    });
}

RasterMotion RasterMotionOf(const std::vector<Layer>& siblings, const Layer& l) {
    if (!AnyRasterAnim(l, [](const Anim& a) { return !a.keys.empty() || !a.links.empty(); }) || !EffectsApply(siblings, l)) return RasterMotion::kNone;
    bool turned = false;
    for (const LayerEffect& e : l.effects) {
        if (e.hidden || e.id == "absent.motionblur" || e.id == "absent.shutterblur") continue;
        if (e.id != kRaster) {
            if (turned) return RasterMotion::kSampled;
            continue;
        }
        turned = true;
        for (const char* name : {"mask", "fill"}) if (const Property* p = e.prop(name); p && (!p->anim.keys.empty() || !p->anim.links.empty() || p->anim.get(0, 0, 0) != 0)) return RasterMotion::kSampled;
    }
    return RasterMotion::kWhole;
}

std::vector<RasterTurn> RasterTurns(const Layer& l, double timeMs) {
    std::vector<RasterTurn> turns;
    const float t = l.localTime(timeMs);
    const bool held = gFrozen && gFrozen->id == l.id;
    const float still = held ? l.localTime(gFrozen->at) : t;
    for (const LayerEffect& e : l.effects) {
        if (e.hidden || e.id != kRaster) continue;
        const float move = held && !gFrozen->position ? still : t;
        turns.push_back({std::max(Setting(e, "scale", held && !gFrozen->scale ? still : t, 1), 0.01f), Setting(e, "angle", held && !gFrozen->rotation ? still : t, 0),
                         {Setting(e, "offset", move, 0, 0), Setting(e, "offset", move, 0, 1)}});
    }
    return turns;
}

SkMatrix Rastered(const Layer& l, SkMatrix placed, const std::vector<RasterTurn>& turns, float t) {
    if (turns.empty() || placed.hasPerspective()) return placed;
    const SkPoint c = BodyPath(l, t).makeTransform(placed).getBounds().center();
    for (const RasterTurn& turn : turns) {
        placed.postTranslate(-c.fX, -c.fY);
        placed.postScale(turn.scale, turn.scale);
        placed.postRotate(turn.angle);
        placed.postTranslate(c.fX + turn.offset.fX, c.fY + turn.offset.fY);
    }
    return placed;
}

SkMatrix ShownMatrix(const std::vector<Layer>& siblings, const Layer& l, double timeMs) {
    const SkMatrix placed = SiblingMatrix(siblings, l, timeMs);
    const RasterMotion motion = RasterMotionOf(siblings, l);
    if (motion == RasterMotion::kNone || (motion == RasterMotion::kSampled && FastShutterBlur() && gEffects->wraps && gEffects->wraps(l))) return placed;
    return Rastered(l, placed, RasterTurns(l, timeMs), l.localTime(timeMs));
}

float Moved(const SkRect& box, const SkMatrix& from, const SkMatrix& to) {
    SkPoint points[5];
    box.toQuad(points);
    points[4] = box.center();
    float most = 0;
    for (const SkPoint& p : points) most = std::max(most, (to.mapPoint(p) - from.mapPoint(p)).length());
    return most;
}

float ContentMoved(const Layer& group, double a, double b, const SkMatrix& placed, int depth) {
    float most = 0;
    if (group.kind != "embedScene" || depth >= kMaxParentDepth) return most;
    const double ia = DrawnTime(group, a), ib = DrawnTime(group, b);
    if (ia < 0 || ib < 0) return most;
    const SkMatrix inside = SkMatrix::Concat(placed, SkMatrix::Translate(-group.innerWidth / 2.0f, -group.innerHeight / 2.0f));
    for (const Layer& c : group.inner()) {
        ShutterBlur own;
        if (c.kind == "nullobj" || c.kind == "camera" || c.kind == "light" || !(c.activeAt(ia) || c.activeAt(ib)) || ShutterBlurOf(c, ia, &own)) continue;
        const SkMatrix ca = SkMatrix::Concat(inside, SiblingMatrix(group.inner(), c, ia));
        most = std::max({most, Moved(ShapePath(c, c.localTime(ia)).getBounds(), ca, SkMatrix::Concat(inside, SiblingMatrix(group.inner(), c, ib))), ContentMoved(c, ia, ib, ca, depth + 1)});
    }
    return most;
}

float Reach(const std::vector<Layer>& siblings, const Layer& l, double timeMs, double open) {
    const SkMatrix from = ShownMatrix(siblings, l, timeMs - open / 2), to = ShownMatrix(siblings, l, timeMs + open / 2);
    const float most = std::max(Moved(ShapePath(l, l.localTime(timeMs)).getBounds(), from, to), ContentMoved(l, timeMs - open / 2, timeMs + open / 2, from, 0));
    return std::isfinite(most) ? most : 0;
}

bool Changing(const LayerEffect& e) {
    if (e.hidden) return false;
    if (e.id == "absent.shutterblur" || e.id == "absent.motionblur" || e.id == "absent.echo" || e.id == "absent.videofeedback") return false;
    return MotionEffect(e.id) || RepeatEffect(e.id) || TextEffect(e.id) || DrawingEffect(e.id) || e.id == kParticles || e.id == kParticular;
}

bool SteadyPlacement(const std::vector<Layer>& siblings, const Layer& l, double from, double to, int depth) {
    if (l.placed) {
        const Sight& s = l.sight;
        if (!s.layers || !s.layer || s.layer->placed) return false;
        if (s.camera && (!s.camera->camera.fov.steady(s.camera->localTime(from), s.camera->localTime(to)) ||
                         !SteadyPlacement(*s.layers, *s.camera, from, to, 0))) return false;
        return SteadyPlacement(*s.layers, *s.layer, from, to, 0);
    }
    if (!l.steps.empty() || std::any_of(l.effects.begin(), l.effects.end(), Changing)) return false;
    const float a = l.localTime(from), b = l.localTime(to);
    for (const Anim* anim : {&l.location, &l.pivot, &l.scale, &l.rotation, &l.tilt, &l.camera.orbitPlace}) {
        if (!anim->steady(a, b)) return false;
    }
    if (const LayerEffect* e = l.copy.on ? CopiesOn(l) : nullptr; e && !std::all_of(e->props.begin(), e->props.end(), [&](const Property& p) { return p.anim.steady(a, b); })) return false;
    if (const Layer* target = LookTarget(siblings, l); target && depth < kMaxParentDepth && !SteadyPlacement(siblings, *target, from, to, depth + 1)) return false;
    if (l.parent == 0 || depth >= kMaxParentDepth) return true;
    for (const Layer& s : siblings) {
        if (s.id == l.parent && &s != &l) return SteadyPlacement(siblings, s, from, to, depth + 1);
    }
    return true;
}

static bool StillGroup(const std::vector<Layer>& siblings, const Layer& l, double from, double to) {
    if (l.placed || std::any_of(l.effects.begin(), l.effects.end(), [](const LayerEffect& e) {
            return !e.hidden && MotionEffect(e.id) && e.id != "absent.motionblur" && e.id != "absent.shutterblur" && e.id != "absent.pulseopacity";
        })) return false;
    const float a = l.localTime(from), b = l.localTime(to);
    for (const Anim* anim : {&l.location, &l.pivot, &l.scale, &l.rotation, &l.tilt}) {
        if (!anim->steady(a, b)) return false;
    }
    if (l.parent == 0) return true;
    for (const Layer& s : siblings) {
        if (s.id == l.parent && &s != &l) return SteadyPlacement(siblings, s, from, to, 1);
    }
    return true;
}

bool Steady(const std::vector<Layer>& siblings, const Layer& l, double from, double to, bool group = false) {
    if (!group && ((l.kind != "shape" && l.kind != "text") || l.keyedPoints || TextAnimated(l) || l.sprite)) return false;
    if (!SteadyPlacement(siblings, l, from, to, 0)) return false;
    const float a = l.localTime(from), b = l.localTime(to);
    const auto still = [&](const Anim& x) { return x.steady(a, b); };
    const auto edge = [&](const Edge& e) { return still(e.color) && still(e.size) && still(e.opacity) && still(e.hardness) && still(e.offset); };
    const auto props = [&](const std::vector<Property>& list) {
        return std::all_of(list.begin(), list.end(), [&](const Property& p) { return still(p.anim); });
    };
    if (!still(l.skew) || !still(l.opacity) || !still(l.fillColor) || !still(l.stroke.color) || !still(l.stroke.size) ||
        !edge(l.shadow) || !std::all_of(l.borders.begin(), l.borders.end(), edge) || !props(l.props) ||
        !std::all_of(l.effects.begin(), l.effects.end(), [&](const LayerEffect& e) { return e.hidden || props(e.props); })) return false;
    return !gEffects || (gEffects->steady && gEffects->steady(l, a, b));
}

bool StillList(const std::vector<Layer>& layers, double from, double to, const LayerEffects& effects, int depth) {
    return std::all_of(layers.begin(), layers.end(), [&](const Layer& l) {
        const bool seen = l.activeAt(to);
        if (l.activeAt(from) != seen) return false;
        if (!seen || l.kind == "nullobj" || l.kind == "audio")
            return std::none_of(l.effects.begin(), l.effects.end(), [](const LayerEffect& e) { return e.toChildren && !e.hidden; }) ||
                   effects.steady(l, l.localTime(from), l.localTime(to));
        const bool group = l.kind == "embedScene";
        if (std::any_of(l.effects.begin(), l.effects.end(), [](const LayerEffect& e) { return !e.hidden && MotionEffect(e.id); }) ||
            !Steady(layers, l, from, to, group) || !effects.steady(l, l.localTime(from), l.localTime(to))) return false;
        if (!group) return true;
        const double first = DrawnTime(l, from), last = DrawnTime(l, to);
        return depth < kMaxParentDepth && (first < 0) == (last < 0) &&
               (last < 0 || StillList(l.inner(), std::min(first, last), std::max(first, last), effects, depth + 1));
    });
}

struct Recorded {
    sk_sp<SkPicture> picture;
    SkRect bounds = SkRect::MakeEmpty();
    bool bounded = false, tilted = false;
};

Recorded RecordInDevice(SkCanvas* canvas, const SkRect& area, bool tilted, const std::function<void(SkCanvas*)>& draw) {
    const auto take = [&](SkBBHFactory* sorted) {
        SkPictureRecorder recorder;
        SkCanvas* c = recorder.beginRecording(area, sorted);
        c->setMatrix(canvas->getLocalToDevice());
        const Shifted shifted(c, Shifted::Of(canvas), canvas);
        draw(c);
        return recorder.finishRecordingAsPicture();
    };
    const SkMatrix m = canvas->getTotalMatrix();
    const int64_t before = gTilted;
    SkRTreeFactory tight;
    Recorded out;
    out.tilted = tilted || m.hasPerspective();
    out.picture = take(out.tilted ? nullptr : &tight);
    if (!out.tilted && gTilted != before) {
        out.tilted = true;
        out.picture = take(nullptr);
    }
    SkMatrix inverse;
    out.bounded = !out.tilted && m.invert(&inverse);
    if (out.bounded) out.bounds = inverse.mapRect(out.picture->cullRect().makeOutset(2, 2));
    return out;
}

void PlayInDevice(SkCanvas* canvas, const SkPicture* picture) {
    canvas->save();
    canvas->resetMatrix();
    canvas->drawPicture(picture);
    canvas->restore();
}

static float Overhang(const Layer& l, float t) {
    return !l.text ? 0 : TextAnimated(l) ? INFINITY : TextOverhang(l, ShapePath(l, t).getBounds());
}

static float StrokeOverhang(const Layer& l, float t) {
    if (!l.stroke.present || !l.stroke.enabled) return 0;
    const bool ends = l.stroke.start != "none" || l.stroke.end != "none";
    return std::max(l.stroke.size.get(0, t, 0), 0.0f) * ((l.stroke.join == "miter" ? 6 : 1) + (ends ? 2 * std::max(l.stroke.endSize, 0.0f) : 0));
}

bool InheritEffects(const std::vector<Layer>& layers, std::vector<Layer>* out);

static float DrawnReach(const Layer& l, double timeMs, bool tilted = false) {
    const auto past = [](const LayerEffect& e) { return !e.hidden && (e.id == "absent.echo" || e.id == "absent.timeslice" || e.id == "absent.videofeedback"); };
    if (l.kind == "model" || ((l.projected || ShadowOn(l)) && !tilted) || HasRepeat(l) || Spreads(l) || (l.paintSpill && !l.paint.empty())) return INFINITY;
    const float t = l.localTime(timeMs);
    const float cast = ShadowOn(l) ? std::hypot(l.shadow.offset.get(0, t, 3), l.shadow.offset.get(1, t, 3)) + std::max(l.shadow.size.get(0, t, 4), 0.0f) * 1.5f : 0;
    float inside = 0;
    const double inner = l.kind == "embedScene" ? DrawnTime(l, timeMs) : -1;
    std::vector<Layer> passed;
    const std::vector<Layer>& layers = inner >= 0 && InheritEffects(l.inner(), &passed) ? passed : l.inner();
    if (inner >= 0) for (const Layer& c : layers) {
        ShutterBlur own;
        if (!c.activeAt(inner) || c.kind == "nullobj" || c.kind == "audio" || c.kind == "camera" || c.kind == "light") continue;
        const Placement p = Effective(layers, c, inner, 0);
        const float reach = p.z != 0 || p.tilt != SkM44() || ShutterBlurOf(c, inner, &own) || std::any_of(c.effects.begin(), c.effects.end(), past) ? INFINITY : DrawnReach(c, inner, tilted);
        if (reach > 0) inside = std::max(inside, reach * std::max(MatrixOf(p, c, c.localTime(inner)).getMaxScale(), 1.0f));
    }
    return (gEffects && gEffects->reach ? gEffects->reach(l, timeMs) : 0.0f) + Overhang(l, t) + StrokeOverhang(l, t) + (l.kind == "embedScene" ? DrawnOutset(l, t) : 0) + inside + cast;
}

static bool InFront(const SkMatrix& seen, const SkRect& area) {
    SkPoint corners[4];
    area.toQuad(corners);
    const float middle = seen.mapPointToHomogeneous(area.center()).fZ;
    return middle > 0 && std::all_of(corners, corners + 4, [&](SkPoint p) { return seen.mapPointToHomogeneous(p).fZ > middle / 20; });
}

static bool TiltedBounds(SkCanvas* canvas, const std::vector<Layer>& siblings, const Layer& l, double timeMs, SkRect* bounds) {
    const float t = l.localTime(timeMs);
    float reach = DrawnReach(l, timeMs, true) + DrawnOutset(l, t) + 2;
    const SkRect body = l.text && !TextAnimated(l) ? TextMarks(l) : DrawnBounds(l, timeMs, SkMatrix::I());
    if (body.isEmpty() || !body.isFinite()) return false;
    const SkMatrix placed = SiblingMatrix(siblings, l, timeMs);
    const auto around = [&](float room) { return placed.mapRect(body.makeOutset(room, room)).makeOutset(room, room); };
    const float ample = 2000 + 4 * std::max(body.width(), body.height());
    if (!std::isfinite(reach) && gNearGroups > 0) reach = ample;
    if (!std::isfinite(reach) && SeesHorizon(canvas)) {
        for (reach = ample; reach > 1 && !InFront(canvas->getTotalMatrix(), around(reach));) reach /= 2;
        if (!(reach > 1)) return false;
    }
    if (!std::isfinite(reach)) return false;
    *bounds = around(reach);
    return bounds->isFinite();
}

static bool MovesAsPicture(const Layer& l, double timeMs) {
    if (l.kind == "model" || l.projected || !gEffects || !gEffects->clocked) return false;
    if (l.kind != "embedScene" && (l.keyedPoints || TextAnimated(l) || !l.steps.empty())) return false;
    bool copied = false;
    for (const LayerEffect& e : l.effects) {
        if (e.hidden) continue;
        if (DrawingEffect(e.id) || e.id == kParticles || e.id == kParticular || (copied && MotionEffect(e.id) && e.id != "absent.motionblur")) return false;
        if (!RepeatEffect(e.id)) continue;
        const float t = l.localTime(timeMs);
        if (e.id == "absent.popcorn" || e.id == "absent.scatterfield" || e.id == "absent.repeatalongpath" || Setting(e, "time", t, 0) != 0 || Setting(e, "copyDelay", t, 0) != 0) return false;
        copied = true;
    }
    return !gEffects->clocked(l, l.localTime(timeMs));
}

static Placement Between(const Placement& a, const Placement& b, float u) {
    Placement p = a;
    p.location += (b.location - a.location) * u;
    p.pivot += (b.pivot - a.pivot) * u;
    p.scale += (b.scale - a.scale) * u;
    p.rotation += (b.rotation - a.rotation) * u;
    return p;
}

struct AnyTimeScope {
    bool was;
    explicit AnyTimeScope(bool on) : was(ShutterAnyTime()) { SetShutterAnyTime(on || was); }
    ~AnyTimeScope() { SetShutterAnyTime(was); }
};

struct Smear {
    Placement before;
    std::vector<RasterTurn> turns;
    int parts = 0;
    float tune = 0, soft = 0;
    std::vector<float> share;
};

static std::vector<float> Spread(const std::vector<float>& share, float from, float add) {
    constexpr int kBins = 240;
    const float total = from + add;
    std::vector<float> run(kBins + 1), out(from > 0 ? 16 : 8);
    for (int i = 0; i < kBins; i++) {
        const float u = ((i + 0.5f) / kBins - 0.5f) * total / std::max(from, 1e-6f) + 0.5f;
        run[i + 1] = run[i] + (from > 0 && u >= 0 && u < 1 ? share[std::min((int)(u * share.size()), (int)share.size() - 1)] : 0);
    }
    const auto upTo = [&](float at) { const float k = std::clamp(at, 0.0f, 1.0f) * kBins; const int i = std::min((int)k, kBins - 1); return run[i] + (run[i + 1] - run[i]) * (k - i); };
    float sum = 0;
    for (size_t i = 0; i < out.size(); i++) {
        const float at = (i + 0.5f) / out.size(), half = add / total / 2;
        out[i] = from > 0 ? upTo(at + half) - upTo(at - half) : 1;
        sum += out[i];
    }
    for (float& v : out) v *= out.size() / sum;
    return out;
}

static Placement PlacedBefore(const std::vector<Layer>& siblings, const Layer& l, double timeMs, double frame, int parts, std::vector<RasterTurn>* turns) {
    const AnyTimeScope anyTime(true);
    const Frozen frozen{l.id, timeMs, (parts & 1) != 0, (parts & 2) != 0, (parts & 4) != 0};
    FrozenScope scope(parts == 7 ? nullptr : &frozen);
    if (RasterMotionOf(siblings, l) == RasterMotion::kWhole) *turns = RasterTurns(l, timeMs - frame);
    return Effective(siblings, l, timeMs - frame, 0);
}

static std::vector<RasterTurn> TurnsBetween(const Layer& l, double timeMs, const std::vector<RasterTurn>& before, float u) {
    if (before.empty()) return {};
    std::vector<RasterTurn> turns = RasterTurns(l, timeMs);
    for (size_t i = 0; i < turns.size() && i < before.size(); i++) {
        turns[i].scale += (before[i].scale - turns[i].scale) * u;
        turns[i].angle += (before[i].angle - turns[i].angle) * u;
        turns[i].offset += (before[i].offset - turns[i].offset) * u;
        turns[i].scale = std::max(turns[i].scale, 0.01f);
    }
    return turns;
}

static std::vector<Smear> Smears(const std::vector<Layer>& siblings, const Layer& l, double timeMs, double frame, Placement* now) {
    std::vector<Smear> smears;
    if (!l.alight || l.kind == "model" || l.projected || SeesPrevious(siblings, l) || RasterMotionOf(siblings, l) == RasterMotion::kSampled) return smears;
    *now = Effective(siblings, l, timeMs, 0);
    ShutterBlur blur;
    for (size_t next = 0; ShutterBlurOf(l, timeMs, &blur, &next);) {
        if (!blur.adaptive) continue;
        const int parts = blur.position + 2 * blur.scale + 4 * blur.rotation;
        auto same = std::find_if(smears.begin(), smears.end(), [&](const Smear& s) { return s.parts == parts; });
        if (same == smears.end()) {
            Smear made;
            made.before = PlacedBefore(siblings, l, timeMs, frame, parts, &made.turns);
            made.parts = parts;
            same = smears.insert(smears.end(), std::move(made));
        }
        same->share = Spread(same->share, same->tune, blur.angle / 360);
        same->tune += blur.angle / 360;
        same->soft = std::hypot(same->soft, blur.angle / 360);
    }
    return smears;
}

struct Way {
    std::vector<SkMatrix> back;
    std::vector<float> share;
    SkRect body;
    float length;
};

static bool GroupFrame(const std::vector<Layer>& siblings, const Layer& l, double timeMs, const SkMatrix& drawn, const std::vector<Way>& ways, SkRect* seen) {
    const float around = InsideGroup() && !gWorld && EffectsApply(siblings, l) && gEffects->overhang ? gEffects->overhang(l, timeMs) : INFINITY;
    if (around == INFINITY) return false;
    SkRect frame = SkRect::MakeWH(gScene->width, gScene->height);
    if (around >= 0) {
        SkRect area = BodyPath(l, l.localTime(timeMs)).makeTransform(drawn).getBounds();
        TiledArea(l, timeMs, drawn, &area);
        area.outset(around, around);
        for (const Way& way : ways) {
            const SkRect still = area;
            for (const SkMatrix& m : way.back) if (SkMatrix there; m.invert(&there)) area.join(there.mapRect(still));
        }
        frame.join(area);
    }
    if (!seen->intersect(frame)) seen->setEmpty();
    return true;
}

static bool DrawSmeared(SkCanvas* canvas, const std::vector<Layer>& siblings, const Layer& l, double timeMs, const MediaPictures& pictures, const Override& sample, SkPaint composite,
                        const SkMatrix& drawn, const std::vector<Way>& ways, SkRect seen, bool bounded, float most, float reads = INFINITY) {
    const bool framed = GroupFrame(siblings, l, timeMs, drawn, ways, &seen);
    SkDevice* device = SkCanvasPriv::TopDevice(canvas);
    const SkM44 placed = canvas->getLocalToDevice();
    const SkMatrix view = device ? device->localToDevice() : placed.asM33();
    SkMatrix undo;
    if (seen.isEmpty() || view.hasPerspective() || !view.invert(&undo)) return false;
    SkRect area = view.mapRect(seen);
    if (device && !area.intersect(SkRect::Make(device->devClipBounds()))) return !framed;
    float later = 0;
    for (const Way& way : ways) later += way.length * view.getMaxScale();
    sk_sp<SkImageFilter> smear;
    for (const Way& way : ways) {
        if (std::any_of(way.back.begin(), way.back.end(), [](const SkMatrix& m) { return m.getMinScale() < 0.5f; })) return false;
        std::vector<SkMatrix> back;
        for (const SkMatrix& m : way.back) back.push_back(SkMatrix::Concat(view, SkMatrix::Concat(m, undo)));
        later = &way == &ways.back() ? 0 : later - way.length * view.getMaxScale();
        const SkRect wide = area.makeOutset(later, later), whole = view.mapRect(way.body);
        smear = PathFilter(back, way.share, wide, bounded ? &whole : nullptr, 1, most, reads, LargestLayer(canvas), std::move(smear));
        if (!smear) return false;
    }
    const int saved = canvas->save();
    if (framed && composite.asBlendMode() == SkBlendMode::kDstIn) {
        canvas->saveLayer(nullptr, &composite);
        composite = SkPaint();
    }
    if (framed || bounded) canvas->clipRect(seen, framed);
    composite.setImageFilter(std::move(smear));
    canvas->setMatrix(device ? device->deviceToGlobal() : SkM44());
    canvas->saveLayer(nullptr, &composite);
    canvas->setMatrix(placed);
    const int64_t wide = SetWideLayer(l.id);
    DrawOne(canvas, siblings, l, timeMs, pictures, sample);
    SetWideLayer(wide);
    canvas->restoreToCount(saved);
    Pulse();
    return true;
}

static void DrawStraight(SkCanvas* canvas, const std::vector<Layer>& siblings, const Layer& l, double timeMs, const MediaPictures& pictures,
                         const Override& sample, SkPaint composite, const Placement& now, const std::vector<Smear>& smears) {
    const float t = l.localTime(timeMs), pixels = canvas->getTotalMatrix().getMaxScale();
    const auto shownAt = [&](const Smear& s, float u) { return Rastered(l, MatrixOf(Between(now, s.before, u), l, t), TurnsBetween(l, timeMs, s.turns, u), t); };
    const SkMatrix drawn = shownAt(smears[0], 0);
    const SkRect seen = canvas->getLocalClipBounds();
    SkMatrix undo;
    SkRect body;
    const bool shown = drawn.invert(&undo);
    const float spread = shown ? DrawnReach(l, timeMs) : INFINITY;
    const bool bounded = composite.asBlendMode() != SkBlendMode::kDstIn && std::isfinite(spread) && ContentRect(l, timeMs, drawn, &body, true, false, SIZE_MAX);
    if (bounded) {
        const float grow = spread * std::max(drawn.getMaxScale(), 1.0f) + 4;
        body.outset(grow, grow);
    }
    for (float part = shown ? 1 : 0; part > 0.05f; part /= 2) {
        std::vector<Way> ways;
        SkRect limit = seen, swept = body;
        bool whole = true;
        for (const Smear& s : smears) {
            const int steps = (int)s.share.size();
            Way way{std::vector<SkMatrix>(steps + 1), s.share, swept, 0};
            for (int i = 0; i <= steps && whole; i++) {
                const SkMatrix m = shownAt(s, s.tune * part * ((float)i / steps - 0.5f));
                whole = m.invert(&way.back[i]);
                way.back[i].postConcat(drawn);
                if (bounded) swept.join(SkMatrix::Concat(m, undo).mapRect(way.body));
                if (i > 0) way.length += Moved(bounded ? way.body : seen, way.back[i - 1], way.back[i]);
            }
            if (way.length * pixels >= 0.25f) ways.push_back(std::move(way));
        }
        if (!whole) continue;
        if (ways.empty()) break;
        if (bounded && !limit.intersect(swept)) return;
        if (DrawSmeared(canvas, siblings, l, timeMs, pictures, sample, composite, drawn, ways, limit, bounded, 4.8f)) return;
    }
    if (!sample.blend) return DrawOne(canvas, siblings, l, timeMs, pictures, sample);
    canvas->saveLayer(nullptr, &composite);
    DrawOne(canvas, siblings, l, timeMs, pictures, sample);
    canvas->restore();
}

static sk_sp<SkBlender> CoverBlender(bool multiplied) {
    const auto make = [](const char* sksl) {
        auto result = SkRuntimeEffect::MakeForBlender(SkString(sksl));
        return result.effect ? result.effect->makeBlender(nullptr) : nullptr;
    };
    thread_local sk_sp<SkBlender> covers = make("half4 main(half4 src, half4 dst) { return dst * (1 - src); }");
    thread_local sk_sp<SkBlender> tints = make("half4 main(half4 src, half4 dst) { return dst * (1 - src) + (1 - dst.a) * half4(src.aaa - src.rgb, 0); }");
    return multiplied ? tints : covers;
}

static bool Costly(const std::vector<Layer>& siblings, const Layer& l) {
    return HasRepeat(l) || EffectsApply(siblings, l) || std::any_of(l.inner().begin(), l.inner().end(), [&](const Layer& c) { return Costly(l.inner(), c); });
}

static bool HasMediaPicture(const std::vector<Layer>& siblings, const Layer& l, double timeMs, const MediaPictures& pictures);

void DrawShuttered(SkCanvas* canvas, const std::vector<Layer>& siblings, const Layer& l, double timeMs,
                   const MediaPictures& pictures, const Override& ov, const ShutterBlur& shutter) {
    const double frame = 1000.0 / std::max(gScene ? gScene->fps : 30, 1), open = frame * shutter.angle / 360;
    Override sample = ov;
    sample.shuttered = true;
    const Frozen frozen{l.id, timeMs, shutter.position, shutter.scale, shutter.rotation};
    const bool restricted = !(shutter.position && shutter.scale && shutter.rotation);
    FrozenScope scope(restricted ? &frozen : gFrozen);
    SkPaint composite;
    SkRect body;
    bool held = false;
    const double lead = shutter.trailing ? 0 : open / 2;
    Placement now{};
    const std::vector<Smear> smears = Smears(siblings, l, timeMs, frame, &now);
    const bool straight = !smears.empty();
    if (shutter.fast) {
        const SkRect box = ShapePath(l, l.localTime(timeMs)).getBounds();
        int parts = 0;
        float soft = 0;
        for (const Smear& s : smears) parts |= s.parts, soft = std::max(soft, s.soft);
        std::vector<RasterTurn> turns = smears.size() == 1 ? smears[0].turns : std::vector<RasterTurn>();
        const Placement before = smears.size() == 1 ? smears[0].before : straight ? PlacedBefore(siblings, l, timeMs, frame, parts, &turns) : now;
        const auto shownAt = [&](float u) { return Rastered(l, MatrixOf(Between(now, before, u), l, l.localTime(timeMs)), TurnsBetween(l, timeMs, turns, u), l.localTime(timeMs)); };
        const SkMatrix from = straight ? shownAt(soft / 2) : ShownMatrix(siblings, l, timeMs + lead - open);
        const SkMatrix to = straight ? shownAt(-soft / 2) : ShownMatrix(siblings, l, timeMs + lead);
        const SkVector moved = to.mapPoint(box.center()) - from.mapPoint(box.center());
        SkPoint corners[4];
        box.toQuad(corners);
        float bend = 0;
        for (const SkPoint& p : corners) bend = std::max(bend, (to.mapPoint(p) - from.mapPoint(p) - moved).length());
        held = canvas->getTotalMatrix().hasPerspective() && TiltedBounds(canvas, siblings, l, timeMs, &body);
        const SkRect seen = held ? body : canvas->getLocalClipBounds();
        sk_sp<SkImageFilter> sweep = bend >= 1 ? SweepFilter(ShownMatrix(siblings, l, timeMs), from, to, box, seen, canvas->getTotalMatrix().getMaxScale()) : nullptr;
        if (sweep && held) sweep = SkImageFilters::Crop(body.makeOutset(moved.length() + bend, moved.length() + bend), std::move(sweep));
        sk_sp<SkImageFilter> smear = sweep ? nullptr : SmearFilter(moved, seen);
        composite.setImageFilter(sweep ? sweep : smear && shutter.trailing ? SkImageFilters::Offset(-moved.fX / 2, -moved.fY / 2, smear) : smear);
        if (!composite.getImageFilter()) return DrawOne(canvas, siblings, l, timeMs, pictures, sample);
    }
    const bool parted = DrawnGlow().layer == l.id;
    if (parted) {
        if (DrawnGlow().cover) composite.setBlender(CoverBlender(gEffects->glow(l, timeMs) == 2));
        else composite.setBlendMode(SkBlendMode::kPlus);
        sample.blend = true;
        sample.mode = SkBlendMode::kSrcOver;
    } else if (ov.blend || !IsNormal(l.blending)) {
        if (ov.blend) composite.setBlendMode(ov.mode);
        else SetBlend(&composite, l, ShownOpacity(l, timeMs));
        sample.blend = true;
        sample.mode = SkBlendMode::kSrcOver;
    }
    if (shutter.fast) {
        const bool tiled = !canvas->getTotalMatrix().hasPerspective() && EffectsApply(siblings, l) && gEffects->overhang && gEffects->overhang(l, timeMs) < 0;
        SkRect frame = canvas->getLocalClipBounds();
        const int saved = canvas->save();
        if (tiled && GroupFrame(siblings, l, timeMs, SiblingMatrix(siblings, l, timeMs), {}, &frame)) canvas->clipRect(frame, true);
        canvas->saveLayer(held ? &body : nullptr, &composite);
        const int64_t wide = tiled ? SetWideLayer(l.id) : 0;
        DrawOne(canvas, siblings, l, timeMs, pictures, sample);
        if (tiled) SetWideLayer(wide);
        canvas->restoreToCount(saved);
        return;
    }
    if (straight && !canvas->getTotalMatrix().hasPerspective()) return DrawStraight(canvas, siblings, l, timeMs, pictures, sample, composite, now, smears);
    const auto at = [&](double u) {
        const double when = timeMs + lead - open * (1 - u);
        return shutter.anyTime ? when : std::clamp(when, (double)l.startTime, (double)l.endTime);
    };
    const AnyTimeScope anyTimeScope(shutter.anyTime);
    const RasterMotion raster = RasterMotionOf(siblings, l);
    const bool turns = raster != RasterMotion::kNone && AnyRasterAnim(l, [&](const Anim& a) { return !a.steady(l.localTime(at(0)), l.localTime(at(1))); });
    const bool steady = turns ? false : (l.kind == "embedScene" || (!l.keyedPoints && !TextAnimated(l) && l.steps.empty())) && StillGroup(siblings, l, at(0), at(1))
                        ? true : Steady(siblings, l, at(0), at(1));
    const bool heavyPass = l.kind == "embedScene" || HasRepeat(l) || EffectsApply(siblings, l) || RealisticModel(l);
    int samples = shutter.adaptive && heavyPass ? std::min(shutter.samples, 8) : shutter.samples;
    bool far = false;
    if (shutter.adaptive && !steady) {
        const float reach = Reach(siblings, l, timeMs + lead - open / 2, open);
        far = reach > 3;
        samples = std::clamp((int)std::ceil(reach / 2), samples, heavyPass ? samples : 64);
    }
    const auto visibleAt = [&](double when) {
        if (!l.activeAt(when) && !shutter.anyTime) return false;
        const float u = l.localTime(when);
        const float opacity = std::clamp(ov.unitOpacity ? ov.alpha : l.opacity.get(0, u, 1) * MotionOpacity(l, when) * ov.alpha, 0.0f, 1.0f);
        return opacity > 0;
    };
    const SkPoint middle = ShapePath(l, l.localTime(timeMs)).getBounds().center();
    const auto gap = [&](int from, int to) {
        if (steady) return SkVector{0, 0};
        return ShownMatrix(siblings, l, at((double)to / samples)).mapPoint(middle) - ShownMatrix(siblings, l, at((double)from / samples)).mapPoint(middle);
    };
    if (SeesPrevious(siblings, l) && !parted) {
        SkDevice* device = SkCanvasPriv::TopDevice(canvas);
        SkMatrix fromDevice;
        Override own = ov;
        own.shuttered = true;
        if (steady || !device || !device->localToDevice().invert(&fromDevice)) return DrawOne(canvas, siblings, l, timeMs, pictures, own);
        const SkMatrix toDevice = device->localToDevice();
        SkIRect region = SkIRect::MakeWH(device->width(), device->height());
        const float reach = toDevice.hasPerspective() || l.blending == "mask" || (ov.blend && ov.mode == SkBlendMode::kSrc) ? INFINITY : DrawnReach(l, timeMs);
        if (std::isfinite(reach)) {
            SkRect swept = SkRect::MakeEmpty(), drawn;
            for (int i = 0; i <= samples; i++) {
                const SkMatrix placed = SiblingMatrix(siblings, l, at((double)i / samples));
                const float grow = reach * std::max(placed.getMaxScale(), 1.0f) + 2;
                if (ContentRect(l, at((double)i / samples), placed, &drawn, true, false, SIZE_MAX)) swept.join(drawn.makeOutset(grow, grow));
            }
            if (!region.intersect(toDevice.mapRect(swept).roundOut())) return;
        }
        const bool plain = !ov.blend && IsNormal(l.blending) && !l.projected && !ShadowOn(l) && std::none_of(l.borders.begin(), l.borders.end(), [](const Edge& e) { return e.enabled; });
        if (plain && gEffects->glow && gEffects->glow(l, timeMs)) {
            for (const bool cover : {true, false}) {
                const GlowPart outer = SetGlowPart({l.id, cover});
                DrawShuttered(canvas, siblings, l, timeMs, pictures, ov, shutter);
                SetGlowPart(outer);
            }
            return;
        }
        const sk_sp<SkSpecialImage> snap = device->snapSpecial(region, true);
        if (!snap) return DrawOne(canvas, siblings, l, timeMs, pictures, own);
        const sk_sp<SkImage> back = snap->asImage();
        SkRect body;
        const SkRect shown = ContentRect(l, timeMs, SiblingMatrix(siblings, l, timeMs), &body, true, false, SIZE_MAX) ? toDevice.mapRect(body) : SkRect::MakeEmpty();
        const float spacing = std::clamp(std::min(shown.width(), shown.height()) / 2, 1.0f, 2.0f) / std::max(toDevice.getMaxScale(), 1e-3f);
        const int64_t budget = std::max<int64_t>(samples, (int64_t)64 * 1920 * 1080 / std::max<int64_t>((int64_t)region.width() * region.height(), 1));
        int dense = (int)std::min<int64_t>(std::clamp((int)std::ceil(Reach(siblings, l, timeMs + lead - open / 2, open) / spacing), samples, 256), budget);
        const Behind behind = ShownBehind(l, l.localTime(timeMs));
        const bool alone = dense > 16 && raster != RasterMotion::kSampled && behind != Behind::kMixed && !toDevice.hasPerspective() && !(gEffects->spills && gEffects->spills(l, timeMs)) && HasMediaPicture(siblings, l, timeMs, pictures);
        const SkMatrix local = canvas->getTotalMatrix();
        canvas->save();
        SkRect frame = canvas->getLocalClipBounds();
        const bool framed = alone && !ShadowOn(l) && gEffects->overhang && gEffects->overhang(l, timeMs) < 0 && GroupFrame(siblings, l, timeMs, local, {}, &frame);
        if (framed) canvas->clipRect(frame, true);
        if (alone) {
            dense = 16;
            own.blend = true;
            own.mode = SkBlendMode::kSrc;
        }
        canvas->concat(fromDevice);
        canvas->clipRect(SkRect::Make(region));
        canvas->setMatrix(local);
        SkPaint replace;
        replace.setBlendMode(SkBlendMode::kSrc);
        canvas->saveLayer(SkCanvas::SaveLayerRec(nullptr, alone ? &composite : &replace, SkCanvas::kF16ColorType));
        const SkDevice* sum = SkCanvasPriv::TopDevice(canvas);
        const SkMatrix view = sum->localToDevice();
        const SkRect box = ShapePath(l, l.localTime(timeMs)).getBounds();
        SkRect inside = SkMatrix::Concat(view, fromDevice).mapRect(SkRect::Make(region));
        if (framed && view.rectStaysRect() && !inside.intersect(SkRect::Make(view.mapRect(frame).roundIn()))) dense = 0;
        SkPaint add;
        add.setBlendMode(SkBlendMode::kPlus);
        for (int i = 0; i < dense;) {
            double when = at((i + 0.5) / dense);
            int same = 1;
            while (i + same < dense && at((i + same + 0.5) / dense) == when) same++;
            if (Hurry()) {
                same = dense - i;
                when = at((i + 0.5 * same) / dense);
            }
            if (alone && !visibleAt(when)) { i += same; continue; }
            const float scale[20] = {1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, (float)same / dense, 0};
            if (!alone) add.setColorFilter(SkColorFilters::Matrix(scale));
            else {
                add.setAlphaf((float)same / dense);
                const auto placed = [&](double time) { return SkMatrix::Concat(view, ShownMatrix(siblings, l, time)); };
                sk_sp<SkImageFilter> smear = SweepFilter(placed(when), placed(at((double)i / dense)), placed(at((double)(i + same) / dense)), box, inside, 1, true, behind == Behind::kStays);
                add.setImageFilter(smear ? SkImageFilters::Compose(std::move(smear), SkImageFilters::Crop(inside, SkTileMode::kClamp, nullptr)) : nullptr);
                canvas->setMatrix(sum->deviceToGlobal());
            }
            const int saved = canvas->saveLayer(nullptr, &add);
            canvas->setMatrix(local);
            if (alone && ShadowOn(l)) canvas->saveLayer(nullptr, nullptr);
            canvas->save();
            canvas->concat(fromDevice);
            canvas->drawImageRect(back, SkRect::Make(snap->subset()), SkRect::Make(region), SkSamplingOptions(), nullptr, SkCanvas::kStrict_SrcRectConstraint);
            canvas->restore();
            DrawOne(canvas, siblings, l, when, pictures, own);
            canvas->restoreToCount(saved);
            Pulse();
            i += same;
        }
        canvas->restore();
        canvas->restore();
        return;
    }
    if (steady) {
        if (!visibleAt(at(0.5))) return;
        if (!ov.blend && IsNormal(l.blending)) return DrawOne(canvas, siblings, l, at(0.5), pictures, sample);
        canvas->saveLayer(nullptr, &composite);
        DrawOne(canvas, siblings, l, at(0.5), pictures, sample);
        canvas->restore();
        return;
    }
    bool anyVisible = false;
    for (int i = 0; i < samples; i++) {
        if (visibleAt(at((i + 0.5) / samples))) { anyVisible = true; break; }
    }
    if (!anyVisible) return;
    const bool chip = canvas->recordingContext() || canvas->recorder();
    if (shutter.adaptive && (chip ? heavyPass || far : Costly(siblings, l)) && raster != RasterMotion::kSampled && MovesAsPicture(l, timeMs) && !canvas->getTotalMatrix().hasPerspective()) {
        const auto opacityAt = [&](double when) {
            return visibleAt(when) ? std::clamp(ov.unitOpacity ? ov.alpha : l.opacity.get(0, l.localTime(when), 1) * MotionOpacity(l, when) * ov.alpha, 0.0f, 1.0f) : 0.0f;
        };
        const int steps = std::clamp(samples, 8, 16);
        std::vector<SkMatrix> path, back;
        std::vector<float> share;
        for (int i = 0; i <= steps; i++) path.push_back(ShownMatrix(siblings, l, at((double)i / steps)));
        for (int i = 0; i < steps; i++) share.push_back(opacityAt(at((i + 0.5) / steps)));
        const SkMatrix drawn = ShownMatrix(siblings, l, timeMs);
        const float spread = DrawnReach(l, timeMs);
        SkMatrix undo;
        SkRect seen = canvas->getLocalClipBounds(), body;
        const bool flat = drawn.invert(&undo) && !drawn.hasPerspective() && std::none_of(path.begin(), path.end(), [&](const SkMatrix& m) {
            SkMatrix from;
            if (m.hasPerspective() || !m.invert(&from)) return true;
            back.push_back(SkMatrix::Concat(drawn, from));
            return false;
        });
        const bool bounded = flat && composite.asBlendMode() != SkBlendMode::kDstIn && std::isfinite(spread) && ContentRect(l, timeMs, drawn, &body, true, false, SIZE_MAX);
        if (bounded) {
            const float grow = spread * std::max(drawn.getMaxScale(), 1.0f) + 4;
            body.outset(grow, grow);
            SkRect swept = SkRect::MakeEmpty();
            for (const SkMatrix& m : path) swept.join(SkMatrix::Concat(m, undo).mapRect(body));
            if (!seen.intersect(swept)) return;
        }
        Override whole = sample;
        whole.unitOpacity = true;
        whole.alpha = 1;
        if (flat && DrawSmeared(canvas, siblings, l, timeMs, pictures, whole, composite, drawn, {{back, share, body, 0}}, seen, bounded, 0.6f * samples, chip ? INFINITY : 3.0f * samples)) return;
    }
    if (turns && shutter.adaptive) samples = std::clamp((int)std::ceil(Reach(siblings, l, timeMs + lead - open / 2, open) / 2), samples, 24);
    if (heavyPass) {
        const SkMatrix toDevice = canvas->getTotalMatrix();
        const float effectReach = toDevice.hasPerspective() ? INFINITY : DrawnReach(l, timeMs);
        SkRect swept = SkRect::MakeEmpty();
        bool hasBounds = std::isfinite(effectReach);
        float maxMove = 0;
        if (hasBounds) {
            SkRect drawn;
            for (int i = 0; i < samples;) {
                const double when = at((i + 0.5) / samples);
                int same = 1;
                while (i + same < samples && at((i + same + 0.5) / samples) == when) same++;
                if (visibleAt(when)) {
                    const SkMatrix placed = SiblingMatrix(siblings, l, when);
                    const float move = gap(i, i + same).length();
                    maxMove = std::max(maxMove, move);
                    const float grow = effectReach * std::max(placed.getMaxScale(), 1.0f) + move + 4;
                    if (ContentRect(l, when, placed, &drawn, true, false, SIZE_MAX)) swept.join(drawn.makeOutset(grow, grow));
                    else { hasBounds = false; break; }
                }
                i += same;
            }
            if (hasBounds && swept.isEmpty()) return;
        }
        canvas->saveLayer(SkCanvas::SaveLayerRec(hasBounds ? &swept : nullptr, &composite, SkCanvas::kF16ColorType));
        SkPaint add;
        add.setBlendMode(SkBlendMode::kPlus);
        for (int i = 0; i < samples;) {
            double when = at((i + 0.5) / samples);
            int same = 1;
            while (i + same < samples && (steady || at((i + same + 0.5) / samples) == when)) same++;
            if (Hurry()) {
                same = samples - i;
                when = at((i + 0.5 * same) / samples);
            }
            if (!visibleAt(when)) { i += same; continue; }
            const float weight = (float)same / samples;
            const float scale[20] = {1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, weight, 0};
            const SkVector moved = gap(i, i + same);
            add.setColorFilter(SkColorFilters::Matrix(scale));
            add.setImageFilter(SmearFilter(moved, canvas->getLocalClipBounds()));
            SkRect box;
            const SkRect* limit = nullptr;
            if (hasBounds) {
                const SkMatrix placed = SiblingMatrix(siblings, l, when);
                if (ContentRect(l, when, placed, &box, true, false, SIZE_MAX)) {
                    const float grow = effectReach * std::max(placed.getMaxScale(), 1.0f) + moved.length() + 4;
                    box.outset(grow, grow);
                    limit = &box;
                }
            }
            canvas->saveLayer(limit, &add);
            DrawOne(canvas, siblings, l, when, pictures, sample);
            canvas->restore();
            Pulse();
            i += same;
        }
        canvas->restore();
        return;
    }
    const SkRect area = SkRect::MakeLTRB(-1e6f, -1e6f, 1e6f, 1e6f);
    struct Taken { Recorded r; float share; SkVector move; };
    std::vector<Taken> taken;
    SkRect all = SkRect::MakeEmpty();
    bool bounded = true, tilted = Tilts(l);
    for (int i = 0; i < samples;) {
        double when = at((i + 0.5) / samples);
        int same = 1;
        while (i + same < samples && (steady || at((i + same + 0.5) / samples) == when)) same++;
        if (Hurry()) {
            same = samples - i;
            when = at((i + 0.5 * same) / samples);
        }
        Recorded r = RecordInDevice(canvas, area, tilted, [&](SkCanvas* c) { DrawOne(c, siblings, l, when, pictures, sample); });
        tilted = r.tilted;
        if (tilted) r.bounded = TiltedBounds(canvas, siblings, l, when, &r.bounds);
        bounded = bounded && r.bounded;
        all.join(r.bounds);
        taken.push_back({std::move(r), (float)same / samples, gap(i, i + same)});
        i += same;
    }
    float longest = 0;
    for (const Taken& k : taken) longest = std::max(longest, k.move.length());
    const SkRect wide = all.makeOutset(longest, longest);
    canvas->saveLayer(SkCanvas::SaveLayerRec(bounded ? &wide : nullptr, &composite, SkCanvas::kF16ColorType));
    SkPaint add;
    add.setBlendMode(SkBlendMode::kPlus);
    for (const auto& [r, share, move] : taken) {
        const float scale[20] = {1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, share, 0};
        add.setColorFilter(SkColorFilters::Matrix(scale));
        add.setImageFilter(SmearFilter(move, canvas->getLocalClipBounds()));
        const SkRect spread = r.bounds.makeOutset(move.length(), move.length());
        canvas->saveLayer(bounded ? &spread : nullptr, &add);
        PlayInDevice(canvas, r.picture.get());
        canvas->restore();
        Pulse();
    }
    canvas->restore();
}

static SkVector LeadOffset(const Layer& l, double ms) {
    const std::vector<Keyframe>& k = l.location.keys;
    if (k.size() < 2 || k[0].t > 0 || !(k[1].t > k[0].t) || l.endTime <= l.startTime || !(ms < 0)) return {0, 0};
    const double per = ms / ((k[1].t - k[0].t) * (l.endTime - l.startTime));
    const auto step = [&](size_t i) { return i < k[0].v.size() && i < k[1].v.size() ? (float)((k[1].v[i] - k[0].v[i]) * per) : 0.0f; };
    return {step(0), step(1)};
}

static bool HasMediaPicture(const std::vector<Layer>& siblings, const Layer& l, double timeMs, const MediaPictures& pictures) {
    if (l.fillType != "media") return true;
    if (l.sprite) {
        const ResolvedSprite s = ResolveSprite(&siblings, l, timeMs);
        if (s.active && pictures(s.uri, l.id)) return true;
    }
    return pictures(l.mediaUri, l.id) != nullptr;
}

void DrawOne(SkCanvas* canvas, const std::vector<Layer>& siblings, const Layer& l, double timeMs,
             const MediaPictures& pictures, const Override& ov) {
    if ((!l.activeAt(timeMs) && !(ov.shuttered && ShutterAnyTime())) || l.kind == "nullobj" || l.kind == "camera" || l.kind == "light") return;
    if (!HasMediaPicture(siblings, l, timeMs, pictures)) return;
    TimeSlice slice;
    if (!ov.sliced && TimeSliceOf(l, timeMs, &slice)) {
        Override plain = ov;
        plain.sliced = true;
        const bool grouped = !ov.blend && !IsNormal(l.blending) && (slice.feather > 0 || !SeesPrevious(siblings, l));
        if (grouped) {
            SkPaint composite;
            SetBlend(&composite, l, ShownOpacity(l, timeMs));
            canvas->saveLayer(nullptr, &composite);
            plain.blend = true;
            plain.mode = SkBlendMode::kSrcOver;
        }
        const float t = l.localTime(timeMs);
        const bool trailed = l.fillType == "media" && l.video && gEffects && gEffects->slice && std::none_of(l.effects.begin(), l.effects.end(), [&](const LayerEffect& e) {
            return !e.hidden && e.id == "absent.videofeedback" && Setting(e, "trails", t, 0) >= 0.5f;
        });
        const float w = gScene ? (float)gScene->width : 0, h = gScene ? (float)gScene->height : 0;
        const int n = slice.count;
        const float far = 1e6f, radius = std::hypot(w, h) / 2;
        const auto edge = [&](int i, float size) { return i <= 0 ? -far : i >= n ? far : size * i / n; };
        const bool radial = slice.direction >= 4;
        const float turn = (slice.direction >= 2 && !radial ? 90.0f : 0.0f) + slice.angle;
        const float rad = turn * 3.14159265f / 180.0f, ax = std::cos(rad), ay = std::sin(rad);
        const float span = radial ? radius : std::abs(w * ax) + std::abs(h * ay);
        const bool rotated = !radial && slice.angle != 0;
        const bool soft = slice.feather > 0 && n > 1;
        SkPaint plus;
        plus.setBlendMode(SkBlendMode::kPlus);
        if (soft) canvas->saveLayer(nullptr, nullptr);
        for (int k = 0; k < n; k++) {
            const int i = slice.direction % 2 ? n - 1 - k : k;
            canvas->save();
            if (soft) {
                canvas->saveLayer(nullptr, &plus);
            } else if (rotated) {
                const float lo = i <= 0 ? -far : -span / 2 + span * i / n, hi = i >= n - 1 ? far : -span / 2 + span * (i + 1) / n;
                canvas->rotate(turn, w / 2, h / 2);
                canvas->clipRect(SkRect::MakeLTRB(w / 2 + lo, -far, w / 2 + hi, far));
                canvas->rotate(-turn, w / 2, h / 2);
            } else if (slice.direction < 2) {
                canvas->clipRect(SkRect::MakeLTRB(edge(i, w), -far, edge(i + 1, w), far));
            } else if (slice.direction < 4) {
                canvas->clipRect(SkRect::MakeLTRB(-far, edge(i, h), far, edge(i + 1, h)));
            } else {
                if (i > 0) canvas->clipPath(SkPath::Circle(w / 2, h / 2, radius * i / n), SkClipOp::kDifference);
                if (i < n - 1) canvas->clipPath(SkPath::Circle(w / 2, h / 2, radius * (i + 1) / n));
            }
            const double shift = slice.offset + (double)slice.frames * k;
            const double at = shift == 0 ? timeMs : std::clamp(timeMs + 1000.0 * shift / Fps(), (double)l.startTime, (double)l.endTime);
            if (shift != 0 && trailed) {
                const MediaPictures earlier = [&](const std::string& uri, int64_t id) {
                    sk_sp<SkImage> image = id == l.id && uri == l.mediaUri ? gEffects->slice(uri, id, k, n - 1, slice.offset != 0) : nullptr;
                    return image ? image : pictures(uri, id);
                };
                DrawOne(canvas, siblings, l, at, earlier, plain);
            } else {
                DrawOne(canvas, siblings, l, at, pictures, plain);
            }
            if (soft) {
                const float step = span / n, ramp = std::max(slice.feather * step, 1e-3f);
                const float lo = radial ? step * i : -span / 2 + step * i, hi = lo + step;
                std::vector<float> stops;
                std::vector<SkColor4f> colors;
                const auto add = [&](float at, SkColor4f c) { stops.push_back(at); colors.push_back(c); };
                const float a = i > 0 ? lo - ramp / 2 : lo - ramp, b = i < n - 1 ? hi + ramp / 2 : hi + ramp;
                const SkColor4f clear = {0, 0, 0, 0}, solid = {0, 0, 0, 1};
                if (i > 0) { add(a, clear); add(lo + ramp / 2, solid); } else add(a, solid);
                if (i < n - 1) { add(hi - ramp / 2, solid); add(b, clear); } else add(b, solid);
                const float first = stops.front(), length = std::max(stops.back() - first, 1e-3f);
                for (float& p : stops) p = std::clamp((p - first) / length, 0.0f, 1.0f);
                sk_sp<SkShader> mask;
                if (radial) {
                    const float outer = std::max(first + length, 1e-3f);
                    for (float& p : stops) p = std::clamp((first + p * length) / outer, 0.0f, 1.0f);
                    mask = SkShaders::RadialGradient({w / 2, h / 2}, outer, SkGradient(SkGradient::Colors(colors, stops, SkTileMode::kClamp), {}));
                } else {
                    const SkPoint pts[2] = {{w / 2 + ax * first, h / 2 + ay * first}, {w / 2 + ax * (first + length), h / 2 + ay * (first + length)}};
                    mask = SkShaders::LinearGradient(pts, SkGradient(SkGradient::Colors(colors, stops, SkTileMode::kClamp), {}));
                }
                SkPaint cut;
                cut.setShader(mask);
                cut.setBlendMode(SkBlendMode::kDstIn);
                canvas->drawPaint(cut);
                canvas->restore();
            }
            canvas->restore();
            Pulse();
        }
        if (soft) canvas->restore();
        if (grouped) canvas->restore();
        return;
    }
    if (!ov.feedback) for (const LayerEffect& e : l.effects) {
        if (e.hidden || e.id != "absent.videofeedback") continue;
        const float t = l.localTime(timeMs);
        const int count = std::clamp((int)std::lround(Setting(e, "copies", t, 24)), 1, 64);
        const float fade = std::clamp(Setting(e, "fade", t, 0.9f), 0.0f, 1.0f);
        const float hue = Setting(e, "hueShift", t, 0), delay = std::clamp(Setting(e, "delay", t, 0), 0.0f, 1.0f);
        const int blend = std::clamp((int)std::lround(Setting(e, "blend", t, 0)), 0, 2);
        const bool trails = Setting(e, "trails", t, 0) >= 0.5f;
        const double spacing = trails ? (delay > 0 ? 1000.0 * delay : 1000.0 / std::max(gScene ? gScene->fps : 30, 1)) : 1000.0 * delay;
        const SkMatrix placed = SiblingMatrix(siblings, l, timeMs);
        const auto stepAt = [&](double when) {
            const float u = l.localTime(when);
            const SkPoint middle = SiblingMatrix(siblings, l, when).mapPoint({Setting(e, "center", u, 0, 0), Setting(e, "center", u, 0, 1)});
            float sx = std::clamp(Setting(e, "zoom", u, 0.85f), 0.1f, 1.5f), sy = sx, turn = Setting(e, "rotation", u, 0);
            SkVector offset = {Setting(e, "offset", u, 0, 0), Setting(e, "offset", u, 0, 1)};
            if (Setting(e, "useLayerTransform", u, 1) >= 0.5f) {
                const Placement p = Effective(siblings, l, when, 0);
                sx *= p.scale.fX;
                sy *= p.scale.fY;
                turn += p.rotation;
                offset += p.location - SkPoint{gScene ? gScene->width / 2.0f : 0, gScene ? gScene->height / 2.0f : 0};
            }
            SkMatrix step = SkMatrix::Translate(middle.fX + offset.fX, middle.fY + offset.fY);
            step.preRotate(turn);
            step.preScale(sx, sy);
            step.preTranslate(-middle.fX, -middle.fY);
            return step;
        };
        const SkMatrix step = stepAt(timeMs);
        std::vector<SkMatrix> matrices;
        matrices.reserve(count);
        SkMatrix current = SkMatrix::I();
        float alpha = 1;
        const SkRect bounds = BodyPath(l, t).getBounds();
        const float extent = std::max(bounds.width(), bounds.height());
        SkRect reach = placed.mapRect(bounds);
        reach.outset(std::max(reach.width(), reach.height()) * 0.5f + 64, std::max(reach.width(), reach.height()) * 0.5f + 64);
        const float shrink = step.getMaxScale();
        for (int i = 1; i <= count; i++) {
            alpha *= fade;
            if (alpha < 1.0f / 255 || (shrink < 1 && extent * std::pow(shrink, i) < 1)) break;
            if (trails && timeMs - spacing * i < l.startTime) break;
            current = trails ? SkMatrix::Concat(current, stepAt(timeMs - spacing * (i - 1))) : SkMatrix::Concat(step, current);
            matrices.push_back(current);
        }
        Override plain = ov;
        plain.feedback = true;
        const bool grouped = !ov.blend && !IsNormal(l.blending) && !SeesPrevious(siblings, l);
        if (grouped) {
            SkPaint composite;
            SetBlend(&composite, l, ShownOpacity(l, timeMs));
            canvas->saveLayer(nullptr, &composite);
            plain.blend = true;
            plain.mode = SkBlendMode::kSrcOver;
        }
        const bool inward = shrink < 1;
        float gain = 1;
        if (const sk_sp<SkImage> shown = trails && l.fillType == "media" ? pictures(l.mediaUri, l.id) : nullptr) {
            const SkRect src = MediaSourceRect(l, shown->width(), shown->height());
            const float w = src.isEmpty() ? (float)shown->width() : src.width();
            const float h = src.isEmpty() ? (float)shown->height() : src.height();
            gain = SkMatrix::Concat(canvas->getTotalMatrix(), placed).getMaxScale() * std::max(bounds.width() / w, bounds.height() / h);
        }
        if (inward) DrawOne(canvas, siblings, l, timeMs, pictures, plain);
        const int n = (int)matrices.size();
        for (int k = 0; k < n; k++) {
            const int i = inward ? k + 1 : n - k;
            const float a = hue * i * kRadians, c = std::cos(a), s = std::sin(a) / std::sqrt(3.0f), q = (1 - c) / 3;
            const float colors[20] = {c+q, q-s, q+s, 0, 0, q+s, c+q, q-s, 0, 0, q-s, q+s, c+q, 0, 0, 0, 0, 0, 1, 0};
            SkPaint paint;
            paint.setAlphaf(std::pow(fade, i));
            if (hue != 0) paint.setColorFilter(SkColorFilters::Matrix(colors));
            paint.setBlendMode(blend == 1 ? SkBlendMode::kPlus : blend == 2 ? SkBlendMode::kScreen : SkBlendMode::kSrcOver);
            const SkRect area = matrices[i - 1].mapRect(reach);
            canvas->saveLayer(&area, &paint);
            canvas->concat(matrices[i - 1]);
            const double at = std::clamp(timeMs - spacing * i, (double)l.startTime, (double)l.endTime);
            if (trails && l.fillType == "media" && gEffects && gEffects->past) {
                const MediaPictures earlier = [&](const std::string& uri, int64_t id) {
                    sk_sp<SkImage> image = id == l.id && uri == l.mediaUri ? gEffects->past(uri, id, i, gain) : nullptr;
                    return image ? image : pictures(uri, id);
                };
                DrawOne(canvas, siblings, l, at, earlier, plain);
            } else {
                DrawOne(canvas, siblings, l, at, pictures, plain);
            }
            canvas->restore();
            Pulse();
        }
        if (!inward) DrawOne(canvas, siblings, l, timeMs, pictures, plain);
        if (grouped) canvas->restore();
        return;
    }
    Echo echo;
    if (!ov.echoed && EchoOf(l, timeMs, &echo)) {
        Override plain = ov;
        plain.echoed = true;
        const bool grouped = !ov.blend && !IsNormal(l.blending) && !SeesPrevious(siblings, l);
        if (grouped) {
            SkPaint composite;
            SetBlend(&composite, l, ShownOpacity(l, timeMs));
            canvas->saveLayer(nullptr, &composite);
            plain.blend = true;
            plain.mode = SkBlendMode::kSrcOver;
        }
        auto past = [&](int i) {
            Override faded = plain;
            faded.alpha = ov.alpha * (1 + (echo.alpha - 1) * i / echo.count);
            const double want = timeMs - 1000.0 * echo.seconds * i / echo.count;
            const double at = std::clamp(want, (double)l.startTime, (double)l.endTime);
            SkVector early = echo.standard && want < at ? LeadOffset(l, std::max(want, at - 2000.0 / Fps()) - at) : SkVector{0, 0};
            for (const Layer& s : siblings) {
                if (l.parent == 0 || s.id != l.parent || &s == &l || early.isZero()) continue;
                const Placement p = Effective(siblings, s, at, 1);
                const SkV4 o = Turn(p.rotation) * p.tilt * SkV4{early.fX * p.scale.fX, early.fY * p.scale.fY, 0, 0};
                early = {o.x, o.y};
                break;
            }
            canvas->save();
            canvas->translate(early.fX, early.fY);
            DrawOne(canvas, siblings, l, at, pictures, faded);
            canvas->restore();
            Pulse();
        };
        if (!echo.atop) for (int i = echo.count; i >= 1; i--) past(i);
        DrawOne(canvas, siblings, l, timeMs, pictures, plain);
        if (echo.atop) for (int i = 1; i <= echo.count; i++) past(i);
        if (grouped) canvas->restore();
        return;
    }
    ShutterBlur shutter;
    if (!ov.shuttered && ShutterBlurOf(l, timeMs, &shutter) && !(shutter.fast && SeesPrevious(siblings, l))) {
        DrawShuttered(canvas, siblings, l, timeMs, pictures, ov, shutter);
        return;
    }
    const float t = l.localTime(timeMs);
    const float opacity = std::clamp(ov.unitOpacity ? ov.alpha : l.opacity.get(0, t, 1) * MotionOpacity(l, timeMs) * ov.alpha, 0.0f, 1.0f);
    if (!(opacity > 0)) return;
    const bool group = l.kind == "embedScene";
    bool decorated = false;
    const bool pixelEdged = EdgedByPixels(siblings, l, pictures);
    for (const Edge& e : l.borders) decorated |= ShaderBorder(l, e, t, pixelEdged);
    const bool shadow = ShadowOn(l);
    decorated = decorated || shadow || EffectsApply(siblings, l);
    const bool blended = ov.blend || !IsNormal(l.blending);
    const bool centred = ShapeKind(l) && !pixelEdged && std::any_of(l.borders.begin(), l.borders.end(), [](const Edge& e) { return e.enabled && e.direction == "centered"; });
    const bool repeated = HasRepeat(l);
    const std::vector<LayerCopy> copies = repeated ? CopiesOf(siblings, l, timeMs, gScene ? gScene->width : 0, gScene ? gScene->height : 0) : std::vector<LayerCopy>();
    const bool overlaps = l.kind == "drawing" || l.kind == "model" || (l.stroke.present && l.stroke.enabled) || centred || repeated;
    auto centredBorders = [&](SkCanvas* canvas, float alpha) {
        if (!centred) return;
        const std::vector<std::pair<SkPath, float>> outlines = repeated
            ? CopyOutlines(l, copies, [&](float at, const SkMatrix& placed) { return Cropped(l, at, ShapePath(l, at)).makeTransform(placed); })
            : std::vector<std::pair<SkPath, float>>{{Cropped(l, t, ShapePath(l, t)).makeTransform(SiblingMatrix(siblings, l, timeMs)), t}};
        for (const Edge& e : l.borders) {
            if (!e.enabled || e.direction != "centered") continue;
            for (const auto& [outline, at] : outlines) {
                const float size = e.size.get(0, at, 4);
                if (!(size > 0)) continue;
                SkPaint paint = FillPaint(ColorAt(e.color, at, kWhite, alpha));
                paint.setStyle(SkPaint::kStroke_Style);
                paint.setStrokeWidth(size);
                paint.setStrokeCap(SkPaint::kRound_Cap);
                paint.setStrokeJoin(SkPaint::kBevel_Join);
                canvas->drawPath(outline, paint);
            }
        }
    };
    const bool spilled = EffectsApply(siblings, l) && gEffects->spills && gEffects->spills(l, timeMs);
    if (!group && !decorated && !blended && !spilled && (opacity >= 1 || !overlaps)) {
        DrawContent(canvas, siblings, l, timeMs, opacity, false, pictures, repeated ? &copies : nullptr);
        centredBorders(canvas, opacity);
    } else {
        SkPaint layerPaint;
        layerPaint.setAlphaf(opacity);
        if (ov.blend) layerPaint.setBlendMode(ov.mode);
        else if (spilled && !blended && opacity >= 1) layerPaint.setBlendMode(SkBlendMode::kSrc);
        else SetBlend(&layerPaint, l, opacity);
        if (shadow) {
            const Edge& s = l.shadow;
            const float sigma = std::max(s.size.get(0, t, 4), 0.0f) * 0.5f;
            const auto above = [](const std::vector<float>& v) { return !v.empty() && v[0] > 1; };
            const bool strong = above(s.opacity.value) || std::any_of(s.opacity.keys.begin(), s.opacity.keys.end(), [&](const Keyframe& k) { return above(k.v); });
            const float alpha = std::clamp(s.opacity.get(0, t, 1), 0.0f, strong ? 5.0f : 1.0f);
            const SkColor4f color = ColorAt(s.color, t, kBlack, std::min(alpha, 1.0f));
            if (alpha <= 1) {
                layerPaint.setImageFilter(SkImageFilters::DropShadow(s.offset.get(0, t, 3), s.offset.get(1, t, 3), sigma, sigma,
                                                                     color, nullptr, nullptr));
            } else {
                const float m[20] = {0, 0, 0, 0, color.fR, 0, 0, 0, 0, color.fG, 0, 0, 0, 0, color.fB, 0, 0, 0, color.fA * alpha, 0};
                auto dense = SkImageFilters::ColorFilter(SkColorFilters::Matrix(m), SkImageFilters::Blur(sigma, sigma, nullptr));
                layerPaint.setImageFilter(SkImageFilters::Merge(SkImageFilters::Offset(s.offset.get(0, t, 3), s.offset.get(1, t, 3), dense), nullptr));
            }
        }
        const bool sees = SeesPrevious(siblings, l) && DrawnGlow().layer != l.id;
        if (!group && !sees && !spilled && !repeated && !EffectsApply(siblings, l)) {
            const SkRect area = SkRect::MakeLTRB(-1e6f, -1e6f, 1e6f, 1e6f);
            Recorded r = RecordInDevice(canvas, area, Tilts(l), [&](SkCanvas* c) {
                DrawContent(c, siblings, l, timeMs, 1, decorated, pictures, repeated ? &copies : nullptr);
                centredBorders(c, 1);
            });
            if (r.tilted) r.bounded = TiltedBounds(canvas, siblings, l, timeMs, &r.bounds);
            canvas->saveLayer(r.bounded ? &r.bounds : nullptr, &layerPaint);
            PlayInDevice(canvas, r.picture.get());
            canvas->restore();
            return;
        }
        const bool hasBorder = std::any_of(l.borders.begin(), l.borders.end(), [](const Edge& e) { return e.enabled; });
        if (spilled && gEffects->lifted(l) && !group && !blended && opacity >= 1 && !shadow && !centred && !repeated && !l.projected && !hasBorder) {
            DrawContent(canvas, siblings, l, timeMs, 1, decorated, pictures, nullptr);
            return;
        }
        SkRect box;
        const bool held = !sees && canvas->getTotalMatrix().hasPerspective() && TiltedBounds(canvas, siblings, l, timeMs, &box);
        if (sees) KeepLayer(canvas);
        canvas->saveLayer(SkCanvas::SaveLayerRec(held ? &box : nullptr, &layerPaint, sees ? SkCanvas::kInitWithPrevious_SaveLayerFlag : 0));
        DrawContent(canvas, siblings, l, timeMs, 1, decorated, pictures, repeated ? &copies : nullptr);
        centredBorders(canvas, 1);
        canvas->restore();
    }
}

}

PageScope::PageScope(int64_t group, int64_t page) : group(group), page(page), outer(gPage) { gPage = this; }
PageScope::~PageScope() { gPage = outer; }

std::vector<int64_t> GroupPages(const Layer& group) {
    std::vector<int64_t> pages;
    for (const Layer& l : group.inner()) {
        if (!l.hidden && !CutsBelow(l) && l.kind != "camera" && l.kind != "light" && l.kind != "nullobj" && l.kind != "audio") pages.push_back(l.id);
    }
    return pages;
}

SkRect PageBounds(const Layer& group, int64_t page) {
    const std::vector<Layer>& all = group.inner();
    const auto own = std::find_if(all.begin(), all.end(), [&](const Layer& l) { return l.id == page; });
    if (own == all.end()) return SkRect::MakeEmpty();
    const double start = own->startTime;
    std::vector<Layer> storage;
    const std::vector<Layer>& list = SeeLayers(all, group.innerWidth, group.innerHeight, false, std::max(1, (int)group.retiming.fps), start, false, &storage) ? storage : all;
    const auto seen = std::find_if(list.begin(), list.end(), [&](const Layer& l) { return l.id == page; });
    SkRect box = seen == list.end() ? SkRect::MakeEmpty() : SelectionBounds(*seen, start, SiblingMatrix(list, *seen, start));
    if (!box.isFinite() || (group.fixedPrecompose && !box.intersect(SkRect::MakeWH((float)group.innerWidth, (float)group.innerHeight)))) return SkRect::MakeEmpty();
    return box;
}

static thread_local const Shifted* gShifted = nullptr;
Shifted::Shifted(const SkCanvas* canvas, SkVector by, SkCanvas* target) : canvas(canvas), by(by), target(target), outer(gShifted) { gShifted = this; }
Shifted::~Shifted() { gShifted = outer; }
SkVector Shifted::Of(const SkCanvas* canvas) {
    for (const Shifted* s = gShifted; s; s = s->outer) if (s->canvas == canvas) return s->by;
    return {0, 0};
}
SkCanvas* Shifted::Target(SkCanvas* canvas) {
    for (const Shifted* s = gShifted; s; s = s->outer) if (s->canvas == canvas) canvas = s->target;
    return canvas;
}

void SetLayerBreak(const std::function<void()>* each) { gBreak = each; }
void SetBreakEvery(bool every) { gBreakEvery = every; }
const std::function<void()>* LayerBreak() { return gBreak; }
void KeepLayer(SkCanvas* canvas) { if ((gBreak || gSettle) && gEffects && gEffects->keep) gEffects->keep(canvas); }
static std::atomic<bool> gTight{false};
void SetMemoryTight(bool tight) { gTight.store(tight, std::memory_order_relaxed); }
bool MemoryTight() { return gTight.load(std::memory_order_relaxed); }

void SetPreviewSettle(const std::function<void()>* settle) {
    gSettle = settle;
    gStopPreview.store(false, std::memory_order_relaxed);
}

void StopPreview() { gStopPreview.store(true, std::memory_order_relaxed); }

int64_t TiltedDraws() { return gTilted; }

int64_t LayerWork() { return gWork.load(std::memory_order_relaxed); }

void NoteWork() { gWork.fetch_add(1, std::memory_order_relaxed); }

bool ParticleEffect(const std::string& id) { return id == kParticles; }
bool ParticularEffect(const std::string& id) { return id == kParticular; }

void SetLayerEffects(const LayerEffects* effects, const Scene* scene, bool world) {
    gEffects = effects;
    gScene = scene;
    gWorld = world;
}

sk_sp<SkImage> PictureCut(const std::string& uri, const SkImage* whole, SkIRect* box) {
    return gEffects && gEffects->cut ? gEffects->cut(uri, whole, box) : nullptr;
}

bool WorldView() { return gWorld; }

bool InsideGroup() { return gGroupDepth > 0; }

bool EffectOwnerMatrix(int64_t owner, double timeMs, SkMatrix* matrix) {
    if (!gEffectList) return false;
    for (const Layer& l : *gEffectList) {
        if (l.id == owner) {
            *matrix = SiblingMatrix(*gEffectList, l, timeMs);
            return true;
        }
    }
    return false;
}

int ProjectFps() { return Fps(); }

SkSize ProjectSize() { return gScene ? SkSize::Make(gScene->width, gScene->height) : SkSize::MakeEmpty(); }

const std::vector<Layer>* EffectSiblings() { return gEffectList; }

SceneScope::SceneScope(const Scene& scene) : fPrevious(gScene) {
    if (!gScene) gScene = &scene;
}

SceneScope::~SceneScope() { gScene = fPrevious; }

static const std::vector<Layer>* ListWith(const std::vector<Layer>& layers, int64_t id, const Layer** found) {
    for (const Layer& l : layers) {
        if (l.id == id) {
            *found = &l;
            return &layers;
        }
    }
    for (const Layer& l : layers) {
        if (const std::vector<Layer>* inside = ListWith(l.inner(), id, found)) return inside;
    }
    return nullptr;
}

bool TextGuideBelow(const Layer& layer, float t, SkPath* path) {
    const Layer* self = nullptr;
    const std::vector<Layer>* list = nullptr;
    if (gEffectList) {
        for (const Layer& s : *gEffectList) {
            if (s.id == layer.id) self = &s;
        }
        if (self) list = gEffectList;
    }
    if (!list && gScene) list = ListWith(gScene->layers, layer.id, &self);
    if (!list || !self) return false;
    if (self->placed && self->sight.layers && self->sight.layer) {
        list = self->sight.layers;
        self = self->sight.layer;
    }
    const Layer* below = PathSource(*list, *self);
    if (!below || below == self || below->kind == "nullobj" || below->kind == "camera" || below->kind == "audio" || below->kind == "light") return false;
    const double timeMs = layer.startTime + (double)t * std::max(0, layer.endTime - layer.startTime);
    const float tb = below->localTime(timeMs);
    SkMatrix inverse;
    if (!SiblingMatrix(*list, *self, timeMs).invert(&inverse)) return false;
    const SkPath outline = below->text ? TextGlyphPath(*below, tb, Fps()) : below->kind == "drawing" ? DrawingStrokes(*below) : Cropped(*below, tb, ShapePath(*below, tb));
    *path = outline.makeTransform(SkMatrix::Concat(inverse, SiblingMatrix(*list, *below, timeMs)));
    return !path->isEmpty();
}

void ParseStyle(const XmlNode& n, Layer* l) {
    l->blending = AttrOf(n, "blending");
    l->premulBlend = AttrOf(n, "blendSource") == "premul";
    l->clippingMask = AttrOf(n, "clippingMask") == "true";
    l->trackMatte = AttrOf(n, "trackMatte");
    l->collapseTransform = AttrOf(n, "collapseTransform") == "true";
    l->ignoresCamera = AttrOf(n, "ignoreCamera") == "true";
    l->parent = strtoll(AttrOf(n, "parent").c_str(), nullptr, 10);
    l->pathLayer = strtoll(AttrOf(n, "pathLayer").c_str(), nullptr, 10);
    for (const auto& c : n.children) {
        if (c->name == "border" || c->name == "shadow") {
            Edge e;
            e.enabled = AttrOf(*c, "enabled") != "false";
            const std::string direction = AttrOf(*c, "direction");
            if (c->name == "border") {
                e.direction = direction.empty() ? "inside" : direction;
            } else if (direction.empty() || direction == "outside") {
                e.direction = "outside";
            } else {
                continue;
            }
            e.color = ParseAnimNode(c->child("color"));
            e.size = ParseAnimNode(c->child("size"));
            e.opacity = ParseAnimNode(c->child("opacity"));
            e.hardness = ParseAnimNode(c->child("hardness"));
            e.offset = ParseAnimNode(c->child("offset"));
            if (c->name == "border") l->borders.push_back(std::move(e));
            else l->shadow = std::move(e);
        } else if (c->name == "gradient") {
            Gradient& g = l->gradient;
            g.present = true;
            if (!AttrOf(*c, "type").empty()) g.type = AttrOf(*c, "type");
            auto colour = [&](const char* key, float* out) {
                const std::string v = AttrOf(*c, key);
                if (v.size() != 9 || v[0] != '#') return;
                const uint32_t argb = (uint32_t)strtoul(v.c_str() + 1, nullptr, 16);
                for (int i = 0; i < 4; i++) out[i] = ((argb >> (24 - 8 * i)) & 0xff) / 255.0f;
            };
            auto point = [&](const char* key, float* out) {
                const std::string v = AttrOf(*c, key);
                char* rest = nullptr;
                const float x = strtof(v.c_str(), &rest);
                if (rest == v.c_str() || *rest != ',') return;
                out[0] = x;
                out[1] = strtof(rest + 1, nullptr);
            };
            colour("startColor", g.startColor);
            colour("endColor", g.endColor);
            point("start", g.start);
            point("end", g.end);
        } else if (c->name == "path-stroke") {
            l->stroke.enabled = AttrOf(*c, "enabled") != "false";
            if (!AttrOf(*c, "cap").empty()) l->stroke.cap = AttrOf(*c, "cap");
            if (!AttrOf(*c, "join").empty()) l->stroke.join = AttrOf(*c, "join");
            if (!AttrOf(*c, "start").empty()) l->stroke.start = AttrOf(*c, "start");
            if (!AttrOf(*c, "end").empty()) l->stroke.end = AttrOf(*c, "end");
        }
    }
}

static bool ContainsOne(const std::vector<Layer>& siblings, const Layer& l, double timeMs, SkPoint p, const MediaPictures& masks);

static bool Contains(const std::vector<Layer>& siblings, const Layer& l, double timeMs, SkPoint p, int width, int height,
                     const MediaPictures& masks) {
    if (!l.activeAt(timeMs) || l.kind == "nullobj" || l.kind == "camera" || l.kind == "light") return false;
    if (!HasRepeat(l)) return ContainsOne(siblings, l, timeMs, p, masks);
    for (const LayerCopy& c : CopiesOf(siblings, l, timeMs, width, height)) {
        SkMatrix inverse;
        if (c.scene.invert(&inverse) && ContainsOne(siblings, l, c.timeMs, inverse.mapPoint(p), masks)) return true;
    }
    return false;
}

static bool CutoutContains(const Layer& l, float t, const SkPath& path, const SkImage& mask, SkPoint local, float scale) {
    SkPixmap pixels;
    const SkRect src = MediaSourceRect(l, mask.width(), mask.height());
    const SkRect dst = MediaRect(l, path.getBounds(), src.width(), src.height());
    if (dst.isEmpty() || src.isEmpty() || !mask.peekPixels(&pixels)) return path.contains(local.fX, local.fY);
    auto seen = [&](SkPoint q) {
        const int x = (int)std::floor(src.left() + (q.fX - dst.left()) / dst.width() * src.width());
        const int y = (int)std::floor(src.top() + (q.fY - dst.top()) / dst.height() * src.height());
        return x >= 0 && y >= 0 && x < pixels.width() && y < pixels.height() && path.contains(q.fX, q.fY) && pixels.getAlphaf(x, y) >= 0.5f;
    };
    if (seen(local)) return true;
    const float width = l.stroke.present && l.stroke.enabled ? l.stroke.size.get(0, t, 0) : 0;
    const float reach = width / 2 / std::max(scale, 1e-6f);
    for (int k = 0; reach > 0 && k < 16; k++) {
        const float angle = k * 3.14159265f / 4, r = k < 8 ? reach : reach / 2;
        if (seen({local.fX + r * cosf(angle), local.fY + r * sinf(angle)})) return true;
    }
    return false;
}

static bool CropFrame(const Layer& l, float t, SkRect* box, size_t before = SIZE_MAX) {
    const auto end = l.effects.begin() + (ptrdiff_t)std::min(before, l.effects.size());
    const bool on = std::any_of(l.effects.begin(), end, [&](const LayerEffect& e) {
        return !e.hidden && e.id == "absent.crop" && (e.value("left", t, 0) > 0 || e.value("top", t, 0) > 0 || e.value("right", t, 0) > 0 || e.value("bottom", t, 0) > 0);
    });
    if (on) *box = CroppedBox(l, t, before);
    return on;
}

static bool ContainsOne(const std::vector<Layer>& siblings, const Layer& l, double timeMs, SkPoint p, const MediaPictures& masks) {
    const SkMatrix matrix = SiblingMatrix(siblings, l, timeMs);
    SkMatrix inverse;
    if (SkRect cut; l.kind == "model" && !CropFrame(l, l.localTime(timeMs), &cut) && ModelAt(l, timeMs, p)) return true;
    if (!matrix.invert(&inverse)) return false;
    if (matrix.hasPerspective() && !(inverse.mapPointToHomogeneous(p).fZ > 0)) return false;
    const SkPoint local = inverse.mapPoint(p);
    SkRect crop;
    if (CropFrame(l, l.localTime(timeMs), &crop) && !crop.contains(local.fX, local.fY)) return false;
    if (BrushMasked(l) && BrushMaskHides(l, local)) return false;
    if (l.kind == "drawing") return DrawingContains(l, local);
    if (l.kind != "embedScene") {
        const float t = l.localTime(timeMs);
        const SkPath path = l.text ? TextHitPath(l, t) : ShapePath(l, t);
        const sk_sp<SkImage> mask = ShapeKind(l) && !l.text && !l.video && l.fillType == "media" ? masks(l.mediaUri, l.id) : nullptr;
        if (mask) return CutoutContains(l, t, path, *mask, local, std::sqrt(std::fabs(matrix.getScaleX() * matrix.getScaleY() - matrix.getSkewX() * matrix.getSkewY())));
        if (l.fillType != "none" && path.contains(local.fX, local.fY)) return true;
        if (!(l.stroke.present && l.stroke.enabled)) return false;
        return DrawStroke(nullptr, l, StrokeGeometry(l, path, t).makeTransform(matrix), t, 1).contains(p.fX, p.fY);
    }
    const SkPoint inner = {local.fX + l.innerWidth / 2.0f, local.fY + l.innerHeight / 2.0f};
    const double innerTime = NestedTime(l, timeMs);
    if (innerTime >= 0 && (l.innerBackground >> 24) != 0 && SkRect::MakeWH(l.innerWidth, l.innerHeight).contains(inner.fX, inner.fY)) return true;
    for (auto it = l.inner().rbegin(); innerTime >= 0 && it != l.inner().rend(); ++it) {
        if (Contains(l.inner(), *it, innerTime, inner, l.innerWidth, l.innerHeight, masks)) return true;
    }
    return false;
}

static float DrawnOutset(const Layer& l, float t) {
    float most = 0;
    for (const Edge& e : l.borders) {
        if (!e.enabled) continue;
        const float size = std::max(e.size.get(0, t, e.direction == "centered" ? 4 : 6), 0.0f);
        most = std::max(most, e.direction == "outside" ? size : e.direction == "centered" ? size / 2 : 0.0f);
    }
    if (l.stroke.present && l.stroke.enabled) most = std::max(most, std::max(l.stroke.size.get(0, t, 0), 0.0f) * std::max(l.stroke.endSize, 1.0f) / 2);
    return std::isfinite(most) ? most : 0;
}

static bool ContentRect(const Layer& l, double timeMs, const SkMatrix& matrix, SkRect* out, bool drawn = false, bool cropped = false, size_t before = SIZE_MAX, bool inked) {
    const float t = l.localTime(timeMs);
    const SkPath shape = ShapePath(l, t);
    if (shape.isEmpty()) return false;
    const SkRect frame = matrix.mapRect(shape.getBounds());
    SkRect crop;
    const bool cut = cropped && CropFrame(l, t, &crop, before);
    float grow = drawn ? DrawnOutset(l, t) * (inked ? 2 : 1) : 0;
    SkRect body = cut ? crop : shape.getBounds();
    if (inked && l.text) body.join(TextInkBounds(l));
    if (inked) for (const FreehandStroke& s : l.strokes) grow = std::max(grow, s.width);
    *out = matrix.mapRect(body.makeOutset(grow, grow));
    if (l.kind != "embedScene") return true;
    const double innerTime = NestedTime(l, timeMs);
    const bool backed = innerTime >= 0 && (l.innerBackground >> 24) != 0;
    if (inked ? l.fixedPrecompose : backed) return true;
    const SkMatrix origin = SkMatrix::Concat(matrix, SkMatrix::Translate(-l.innerWidth / 2.0f, -l.innerHeight / 2.0f));
    SkRect content = backed ? frame : SkRect::MakeEmpty();
    bool any = backed;
    SkRect child;
    for (const Layer& c : l.inner()) {
        if (innerTime < 0 || !c.activeAt(innerTime) || c.kind == "nullobj" || c.kind == "camera" || c.kind == "light") continue;
        if (inked && Unseen(c, innerTime)) continue;
        const bool tiled = drawn && gEffects && gEffects->wraps && gEffects->wraps(c);
        if (!ContentRect(c, innerTime, SkMatrix::Concat(origin, SiblingMatrix(l.inner(), c, innerTime)), &child, drawn, cropped && !tiled, SIZE_MAX, inked)) continue;
        if (tiled && !frame.contains(child) && !c.projected && DrawnOutset(c, c.localTime(innerTime)) == 0 && Effective(l.inner(), c, innerTime, 0).tilt == SkM44()) {
            const auto last = std::find_if(c.effects.rbegin(), c.effects.rend(), [](const LayerEffect& e) { return !e.hidden; });
            if (last != c.effects.rend() && last->id == "absent.tiles") child = frame;
        }
        if (c.blending == "mask") {
            if (any && !content.intersect(child)) any = false;
            continue;
        }
        if (c.blending == "exclude") continue;
        if (any) content.join(child);
        else content = child;
        any = true;
    }
    if (any && (!(cut || (drawn && l.fixedPrecompose)) || content.intersect(*out))) *out = content;
    return any || !inked;
}

static SkRect FrameBounds(const Layer& layer, double timeMs, const SkMatrix& matrix, bool cropped) {
    if (matrix.hasPerspective()) {
        SkPoint corners[4];
        FrameBounds(layer, timeMs, SkMatrix::I(), cropped).toQuad(corners);
        for (int i = 0; i < 4; i++) {
            const SkPoint3 h = matrix.mapPointToHomogeneous(corners[i]);
            if (!(h.fZ >= kNearPlane)) return SkRect::MakeEmpty();
            corners[i] = {h.fX / h.fZ, h.fY / h.fZ};
        }
        SkRect bounds;
        bounds.setBounds({corners, 4});
        return bounds.isFinite() ? bounds : SkRect::MakeEmpty();
    }
    if (layer.kind != "embedScene") {
        const float t = layer.localTime(timeMs);
        SkRect crop;
        return cropped && CropFrame(layer, t, &crop) ? matrix.mapRect(crop) : ShapePath(layer, t).makeTransform(matrix).getBounds();
    }
    SkRect bounds = SkRect::MakeEmpty();
    ContentRect(layer, timeMs, matrix, &bounds, false, cropped);
    return bounds;
}

SkRect SelectionBounds(const Layer& layer, double timeMs, const SkMatrix& matrix) { return FrameBounds(layer, timeMs, matrix, true); }

SkRect DrawnBounds(const Layer& layer, double timeMs, const SkMatrix& matrix, size_t before) {
    if (matrix.hasPerspective() || layer.kind != "embedScene") return FrameBounds(layer, timeMs, matrix, false);
    SkRect bounds = SkRect::MakeEmpty();
    ContentRect(layer, timeMs, matrix, &bounds, true, true, before);
    return bounds;
}

SkRect WholeContent(const Layer& layer) {
    if (layer.kind != "embedScene") return ShapePath(layer, 0).getBounds();
    SkRect all = SkRect::MakeEmpty();
    const SkMatrix origin = SkMatrix::Translate(-layer.innerWidth / 2.0f, -layer.innerHeight / 2.0f);
    for (const Layer& c : layer.inner()) {
        if (c.kind == "nullobj" || c.kind == "camera" || c.kind == "light" || c.kind == "audio") continue;
        const SkRect own = WholeContent(c);
        std::vector<double> times{(double)c.startTime};
        const auto add = [&](const Keyframe& k) { times.push_back(c.startTime + (double)k.t * (c.endTime - c.startTime)); };
        for (const Anim* a : {&c.location, &c.pivot, &c.scale, &c.rotation}) {
            for (size_t i = 0; i + 1 < a->keys.size(); i += std::max<size_t>(a->keys.size() / 16, 1)) add(a->keys[i]);
            if (!a->keys.empty()) add(a->keys.back());
        }
        for (double at : times) all.join(SkMatrix::Concat(origin, SiblingMatrix(layer.inner(), c, at)).mapRect(own));
    }
    return all;
}

bool ContentIconBounds(const Layer& layer, SkRect* bounds) {
    if (layer.kind == "drawing") *bounds = DrawingBounds(layer).getBounds();
    else if (layer.kind == "embedScene") *bounds = FrameBounds(layer, 0, SkMatrix::I(), false);
    else return false;
    return true;
}

void DrawContentIcon(SkCanvas* canvas, const Layer& layer, const MediaPictures& pictures) {
    canvas->saveLayer(nullptr, nullptr);
    if (layer.kind == "drawing") DrawDrawing(canvas, layer, 1, 0);
    else DrawGroup(canvas, layer, 0, pictures);
    canvas->restore();
}


static std::mutex gOrientedLock;
static std::set<std::string> gOrientedIds;

void NoteOrientedEffect(const std::string& id, bool oriented) {
    std::lock_guard<std::mutex> hold(gOrientedLock);
    if (oriented) gOrientedIds.insert(id);
    else gOrientedIds.erase(id);
}

bool FacesForward(const Layer& l) {
    std::lock_guard<std::mutex> hold(gOrientedLock);
    return std::any_of(l.effects.begin(), l.effects.end(), [](const LayerEffect& e) { return !e.hidden && gOrientedIds.count(e.id); });
}

static void FaceForward(std::vector<Layer>* seen) {
    for (Layer& l : *seen) l.projected = l.projected && !FacesForward(l);
}

static const std::vector<Layer>& SeenProject(const Scene& scene, const std::vector<Layer>& layers, double timeMs, std::vector<Layer>* storage) {
    if (!SeeLayers(layers, scene.width, scene.height, true, scene.fps, timeMs, scene.depthOrder, storage, scene.depthOrder && scene.pieceOrder)) return layers;
    FaceForward(storage);
    SplitSeen(storage, timeMs);
    return *storage;
}

static bool ProjectBody(const Scene& scene, const Layer& camera, double timeMs, SkPoint seen[5]) {
    SkM44 eye, lens;
    if (!camera.activeAt(timeMs) || !SpaceViewMatrices(scene.width, scene.height, &eye, &lens)) return false;
    const CameraBody body = BodyOf(scene, camera, timeMs);
    for (int i = 0; i < 5; i++) {
        const SkV3& at = i < 4 ? body.corners[i] : body.eye;
        const SkV4 c = (lens * eye).map(at.x, at.y, at.z, 1);
        if (!(c.w >= 1)) return false;
        seen[i] = {c.x / c.w, c.y / c.w};
    }
    return true;
}

SkRect SeenBounds(const Scene& scene, const Layer& layer, double timeMs) {
    if (SkPoint seen[5]; SpaceViewOn() && layer.kind == "camera") return ProjectBody(scene, layer, timeMs, seen) ? SkRect::BoundsOrEmpty(seen) : SkRect::MakeEmpty();
    if (SpaceViewOn() && layer.kind == "model") return ModelBounds(Sighted(scene.layers, layer, scene.width, scene.height, timeMs, scene.depthOrder), timeMs);
    return SelectionBounds(layer, timeMs, WorldMatrix(scene, layer, timeMs));
}

int64_t TopLayerAt(const Scene& scene, double timeMs, float x, float y, const MediaPictures& masks) {
    std::vector<Layer> spread, storage;
    const std::vector<Layer>& list = SeenProject(scene, SpreadCopies(scene.layers, timeMs, &spread) ? spread : scene.layers, timeMs, &storage);
    for (auto it = list.rbegin(); it != list.rend(); ++it) {
        if (depth::Inside(it->sight.cuts, {x, y}) && Contains(list, *it, timeMs, {x, y}, scene.width, scene.height, masks)) return it->id;
    }
    if (SpaceViewOn()) {
        for (auto it = scene.layers.rbegin(); it != scene.layers.rend(); ++it) {
            SkPoint p[5];
            if (it->kind != "camera" || !ProjectBody(scene, *it, timeMs, p)) continue;
            for (int i = 0; i < 4; i++) if (InTriangle({x, y}, p[4], p[i], p[(i + 1) % 4]) || (i < 2 && InTriangle({x, y}, p[0], p[i + 1], p[i + 2]))) return it->id;
        }
        return 0;
    }
    if (CameraViewOn()) return 0;
    for (auto it = scene.layers.rbegin(); it != scene.layers.rend(); ++it) {
        SkPoint frame[4];
        if (it->kind == "camera" && it->activeAt(timeMs) && CameraFrame(scene.layers, *it, scene.width, scene.height, timeMs, frame, scene.depthOrder) &&
            SkPath::Polygon({frame, 4}, true).contains(x, y)) return it->id;
    }
    return 0;
}

SkMatrix WorldMatrix(const Scene& scene, const Layer& layer, double timeMs) {
    std::vector<Layer> storage;
    const std::vector<Layer>& list = SeenProject(scene, scene.layers, timeMs, &storage);
    for (const Layer& l : list) if (l.id == layer.id) return SiblingMatrix(list, l, timeMs);
    return SiblingMatrix(scene.layers, layer, timeMs);
}

bool SelectionQuad(const Scene& scene, const Layer& layer, double timeMs, SkPoint corners[4], const LayerEffects* effects) {
    const float mark = std::min(scene.width, scene.height) * 0.1f;
    (layer.kind == "nullobj" ? SkRect::MakeLTRB(-mark, -mark, mark, mark) : SelectionBounds(layer, timeMs, SkMatrix::I())).toQuad(corners);
    std::vector<Layer> storage;
    const std::vector<Layer>& list = SeenProject(scene, scene.layers, timeMs, &storage);
    const auto seen = std::find_if(list.begin(), list.end(), [&](const Layer& l) { return l.id == layer.id; });
    const SkMatrix m = seen != list.end() ? SiblingMatrix(list, *seen, timeMs) : SiblingMatrix(scene.layers, layer, timeMs);
    if (!m.hasPerspective()) {
        m.mapPoints({corners, 4});
        if (effects && effects->turn) effects->turn(seen != list.end() ? *seen : layer, timeMs, corners);
        return true;
    }
    constexpr float kNear = kNearPlane;
    SkPoint3 h[4], out[4];
    bool placed[4] = {};
    for (int i = 0; i < 4; i++) h[i] = m.mapPointToHomogeneous(corners[i]);
    for (int i = 0; i < 4; i++) {
        if (h[i].fZ >= kNear) {
            out[i] = h[i];
            placed[i] = true;
            continue;
        }
        SkPoint3 sum{0, 0, 0};
        int n = 0;
        for (const int j : {(i + 3) % 4, (i + 1) % 4}) {
            if (h[j].fZ < kNear) continue;
            sum += h[i] + ((kNear - h[i].fZ) / (h[j].fZ - h[i].fZ)) * (h[j] - h[i]);
            n++;
        }
        if (n > 0) {
            out[i] = (1.0f / n) * sum;
            placed[i] = true;
        }
    }
    if (std::none_of(placed, placed + 4, [](bool b) { return b; })) return false;
    for (int i = 0; i < 4; i++) {
        if (!placed[i]) out[i] = 0.5f * (out[(i + 3) % 4] + out[(i + 1) % 4]);
        corners[i] = {out[i].fX / out[i].fZ, out[i].fY / out[i].fZ};
    }
    return std::all_of(corners, corners + 4, [](const SkPoint& c) { return c.isFinite(); });
}

const Layer* LookTarget(const std::vector<Layer>& siblings, const Layer& camera) {
    if (camera.camera.lookAt == 0) return nullptr;
    for (const Layer& s : siblings) if (s.id == camera.camera.lookAt && s.id != camera.id) return &s;
    return nullptr;
}

Placement EffectivePlacement(const std::vector<Layer>& siblings, const Layer& layer, double timeMs) {
    return Effective(siblings, layer, timeMs, 0);
}

bool SpreadCopies(const std::vector<Layer>& layers, double timeMs, std::vector<Layer>* out) {
    constexpr size_t kMostCopies = 256;
    if (std::none_of(layers.begin(), layers.end(), Spreads)) return false;
    out->clear();
    for (size_t i = 0; i < layers.size(); i++) {
        const Layer& l = layers[i];
        out->push_back(l);
        const LayerEffect* e = l.activeAt(timeMs) && Spreads(l) ? CopiesOn(l) : nullptr;
        if (!e) continue;
        out->back().copy.on = true;
        while (!l.clippingMask && i + 1 < layers.size() && layers[i + 1].clippingMask) out->push_back(layers[++i]);
        const float t = l.localTime(timeMs);
        const auto count = [&](const char* name, float fallback) { return std::clamp((int)std::lround(std::min(Setting(*e, name, t, fallback), 1000.0f)), 1, (int)kMostCopies); };
        const int across = count("countX", 3), down = count("countY", 1), deep = count("countZ", 3);
        const bool mirrored[3] = {Setting(*e, "mirrorX", t, 0) > 0.5f, Setting(*e, "mirrorY", t, 0) > 0.5f, Setting(*e, "mirrorZ", t, 0) > 0.5f};
        const bool aside[2] = {l.pivot.get(0, t, 0) != 0, l.pivot.get(1, t, 0) != 0};
        size_t made = 1;
        for (int z = 0; z < deep; z++) for (int y = 0; y < down; y++) for (int x = 0; x < across; x++) for (int flips = 0; flips < 8 && made < kMostCopies; flips++) {
            if (x + y + z + flips == 0) continue;
            if ((flips & 1 && !(mirrored[0] && (x || aside[0]))) || (flips & 2 && !(mirrored[1] && (y || aside[1]))) || (flips & 4 && !(mirrored[2] && z))) continue;
            out->push_back(l);
            out->back().copy = {x, y, z, flips, true};
            made++;
        }
    }
    return true;
}

bool StillPicture(const Scene& scene, double from, double to, int64_t selected, const LayerEffects& effects) {
    if (!(from <= to)) return false;
    const Layer* chosen = selected ? scene.layer(selected) : nullptr;
    return (!chosen || SteadyPlacement(scene.layers, *chosen, from, to, 0)) && StillList(scene.layers, from, to, effects, 0);
}

namespace {

bool Shared(const LayerEffect& e) { return e.toChildren && !e.hidden && !MotionEffect(e.id) && !RepeatEffect(e.id); }

bool InheritEffects(const std::vector<Layer>& layers, std::vector<Layer>* out) {
    if (std::none_of(layers.begin(), layers.end(), [](const Layer& l) { return std::any_of(l.effects.begin(), l.effects.end(), Shared); }))
        return false;
    *out = layers;
    for (Layer& l : *out) {
        int64_t up = l.parent;
        std::vector<int64_t> seen{l.id};
        for (int depth = 0; up != 0 && depth < kMaxParentDepth; depth++) {
            if (std::find(seen.begin(), seen.end(), up) != seen.end()) break;
            seen.push_back(up);
            auto parent = std::find_if(layers.begin(), layers.end(), [&](const Layer& p) { return p.id == up; });
            if (parent == layers.end()) break;
            const double from = parent->startTime, span = parent->endTime - parent->startTime, own = std::max(1, l.endTime - l.startTime);
            const auto retime = [&](float t) { return (float)((from + t * span - l.startTime) / own); };
            for (const LayerEffect& e : parent->effects) {
                if (!Shared(e)) continue;
                LayerEffect& copy = l.effects.emplace_back(e);
                copy.owner = parent->id;
                copy.ownerStart = parent->startTime;
                for (Property& p : copy.props) {
                    for (Keyframe& k : p.anim.keys) k.t = retime(k.t);
                    p.anim.lead.t = retime(p.anim.lead.t);
                    p.anim.loopPause = (float)(p.anim.loopPause * span / own);
                    p.anim.linkStart = l.startTime;
                    p.anim.linkEnd = l.startTime + (int)own;
                }
            }
            up = parent->parent;
        }
    }
    return true;
}

bool Mixable(const std::vector<Layer>& layers, const Layer& l, double timeMs) {
    if (!l.mixPieces) return false;
    Echo echo;
    ShutterBlur shutter;
    TimeSlice slice;
    if (EchoOf(l, timeMs, &echo) || ShutterBlurOf(l, timeMs, &shutter) || TimeSliceOf(l, timeMs, &slice)) return false;
    const bool effects = EffectsApply(layers, l);
    if (effects && (gEffects->lifted(l) || gEffects->behind(l))) return false;
    const float t = l.localTime(timeMs);
    int last = -1;
    bool emits = false, hasParticular = false, hasScenes3d = false, deep = false, tinted = false;
    for (size_t k = 0; k < l.effects.size(); k++) {
        const LayerEffect& e = l.effects[k];
        if (e.hidden) continue;
        if (e.id == "absent.videofeedback") return false;
        if (scenes3d::IsEffect(e.id)) hasScenes3d = true;
        if (pieces3d::IsEffect(e.id)) last = (int)k;
        if (Emits(e)) {
            emits = true;
            if (e.id == kParticular) {
                hasParticular = true;
                deep = true;
                tinted = tinted || Setting(e, "addMode", t, 1.0f) >= 0.5f;
            } else {
                deep = deep || Setting(e, "depth", t, 0) >= 0.5f;
                tinted = tinted || std::lround(Setting(e, "blend", t, 0)) != 0;
            }
        }
    }
    if (hasParticular && last < 0 && !hasScenes3d && !SeesPrevious(layers, l)) {
        return true;
    }
    if (l.kind == "embedScene" || ShadowOn(l) || HasRepeat(l)) return false;
    if (std::any_of(l.borders.begin(), l.borders.end(), [](const Edge& e) { return e.enabled; })) return false;
    if (effects && gEffects->spills && gEffects->spills(l, timeMs)) return false;
    if (last >= 0) {
        for (size_t k = (size_t)last + 1; k < l.effects.size(); k++) {
            const LayerEffect& e = l.effects[k];
            if (!e.hidden && !MotionEffect(e.id) && !TextEffect(e.id) && !DrawingEffect(e.id)) return false;
        }
        return !emits;
    }
    if (effects) return false;
    if (emits) return deep && (IsNormal(l.blending) || !tinted);
    return l.kind == "model";
}

struct Gpu3dBlendSpec {
    bool supported = false;
    int mode = 0;
    int flags = 0;
    float again = 1.0f;
};

Gpu3dBlendSpec BlendSpecForLayer(const Layer& l, double timeMs) {
    const std::string& id = CanonicalBlend(l.blending);
    if (id.empty() || id == "normal") return {true, 0, 0, 1.0f};
    if (id == "screen") return {true, 2, 0, 1.0f};
    if (id == "mask" || id == "exclude" || id == "luma-mask" || id == "luma-exclude" || id == "clipping-mask") return {false, 0, 0, 1.0f};
    static const std::set<std::string> kSquaredOnImport = {"multiply", "lighten", "darken", "subtract"};
    const bool below = l.alight && !l.premulBlend && !kSquaredOnImport.count(id) &&
                       std::none_of(l.effects.begin(), l.effects.end(), [](const LayerEffect& e) { return !e.hidden; });
    const bool premul = l.premulBlend || below;
    if (id == "linear-dodge" && !premul && !below) return {true, 1, 0, 1.0f};
    const size_t count = sizeof(kShaderModes) / sizeof(kShaderModes[0]);
    for (size_t i = 0; i < count; i++) {
        if (id == kShaderModes[i].id) {
            int flags = 0;
            if (premul) flags |= 1;
            if (below) flags |= 2;
            if (!premul && (id == "color-dodge" || id == "linear-dodge")) flags |= 4;
            if (!premul && (id == "color-burn" || id == "linear-burn")) flags |= 8;
            return {true, 3 + (int)i, flags, premul ? ShownOpacity(l, timeMs) : 1.0f};
        }
    }
    return {false, 0, 0, 1.0f};
}

bool CanGpu3dLayer(const std::vector<Layer>& layers, const Layer& l, double timeMs) {
    if (l.kind == "model") return false;
    if (IsTrackMatteMode(l.trackMatte)) return false;
    if (!l.placed || !l.sight.layers || !l.sight.layer) return false;
    Echo echo;
    ShutterBlur shutter;
    TimeSlice slice;
    if (EchoOf(l, timeMs, &echo) || ShutterBlurOf(l, timeMs, &shutter) || TimeSliceOf(l, timeMs, &slice)) return false;
    if (!BlendSpecForLayer(l, timeMs).supported) return false;
    if (SeesPrevious(layers, l)) return false;
    for (const LayerEffect& e : l.effects) {
        if (e.hidden) continue;
        if (scenes3d::IsEffect(e.id) || pieces3d::IsEffect(e.id) || e.id == kParticles || e.id == "absent.videofeedback") return false;
    }
    return true;
}

uint64_t MixHash64(uint64_t h, uint64_t x) {
    h ^= x + 0x9e3779b97f4a7c15ull + (h << 6) + (h >> 2);
    return h;
}

void Collect(SkCanvas* canvas, const std::vector<Layer>& layers, const Layer& l, double timeMs, const MediaPictures& pictures, depth::Pass* pass) {
    if (!l.activeAt(timeMs)) return;
    const float t = l.localTime(timeMs);
    const float opacity = std::clamp(l.opacity.get(0, t, 1) * MotionOpacity(l, timeMs), 0.0f, 1.0f);
    if (!(opacity > 0) || !HasMediaPicture(layers, l, timeMs, pictures)) return;
    pass->target = &l;
    pass->depth = l.sight.depth;
    pass->perPixel = DepthPerPixel(l, timeMs);
    pass->look = SkPaint();
    SetBlend(&pass->look, l, opacity);
    SeenFlat(l, timeMs, &pass->flat);
    {
        depth::Scope scope(pass);
        DrawContent(canvas, layers, l, timeMs, opacity, false, pictures, nullptr);
    }
    pass->target = nullptr;
}

struct Shade {
    float strength = 0, softness = 0;
    SkRect area = SkRect::MakeEmpty();
    std::deque<Cast> casts;
};

std::vector<Shade> ShadesOn(const std::vector<Layer>& layers, const LightSet& lights, const Layer& l, double timeMs) {
    std::vector<Shade> shades;
    if (!TakesShadow(l, timeMs) || SeesPrevious(layers, l)) return shades;
    float clear = 1, blur = 0;
    depth::Flat flat;
    SkRect area = SkRect::MakeEmpty();
    if (SeenFlat(l, timeMs, &flat) && flat.count >= 3) {
        area = SkRect::BoundsOrEmpty({flat.corners.data(), (size_t)flat.count});
        const float room = 2 + 0.1f * std::max(area.width(), area.height());
        area.outset(room, room);
    }
    for (size_t k = l.sight.layer->effects.size(); k < l.effects.size(); k++) {
        const LayerEffect& e = l.effects[k];
        if (e.id == "absent.solid") clear *= 1 - e.value("amount", 0, 0);
        else if (e.id == "absent.blur") blur += e.value("strength", 0, 0);
    }
    for (int i = 0; i < lights.count; i++) {
        const Light& light = lights.lights[(size_t)i];
        if (!light.shadow || !(clear > 0)) continue;
        Shade shade{light.strength * clear, light.softness + 2 * blur, area, {}};
        for (const Layer& thrower : *l.sight.layers) {
            if (CutsBelow(thrower)) continue;
            Cast& cast = shade.casts.emplace_back();
            if (!CastOnto(l, thrower, light, timeMs, &cast) ||
                (!area.isEmpty() && !cast.area.isEmpty() && !SkRect::Intersects(area, cast.area.makeOutset(2 * shade.softness * cast.soft.fX, 2 * shade.softness * cast.soft.fY)))) shade.casts.pop_back();
            else if (SeesPrevious(layers, cast.layer)) cast.layer.effects.clear();
        }
        if (!shade.casts.empty()) shades.push_back(std::move(shade));
    }
    return shades;
}

void DrawShades(SkCanvas* canvas, const std::vector<Layer>& layers, const std::vector<Shade>& shades, double timeMs, const MediaPictures& pictures) {
    for (const Shade& shade : shades) {
        const float black[20] = {0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, shade.strength, 0};
        SkPaint dark;
        dark.setBlendMode(SkBlendMode::kSrcATop);
        dark.setColorFilter(SkColorFilters::Matrix(black));
        canvas->save();
        if (!shade.area.isEmpty()) canvas->clipRect(shade.area);
        canvas->saveLayer(nullptr, &dark);
        const auto near = [](float x, float y) { return std::max(x, y) <= 1.25f * std::min(x, y); };
        std::vector<char> drawn(shade.casts.size());
        for (size_t i = 0; i < shade.casts.size(); i++) {
            if (drawn[i]) continue;
            const Cast& first = shade.casts[i];
            std::vector<const Cast*> together;
            SkRect area = SkRect::MakeEmpty();
            bool bounded = true, solid = false;
            for (size_t k = i; k < shade.casts.size(); k++) {
                const Cast& cast = shade.casts[k];
                if (drawn[k] || (k > i && (!first.edge.empty() || !cast.edge.empty() || !near(first.soft.fX, cast.soft.fX) || !near(first.soft.fY, cast.soft.fY)))) continue;
                drawn[k] = 1;
                together.push_back(&cast);
                bounded = bounded && !cast.area.isEmpty();
                area.join(cast.area);
                solid = solid || cast.layer.kind == "model";
            }
            const float least = solid ? 0.5f * PixelUnit(canvas) : 0, soft = shade.softness / 2;
            SkPaint blur;
            if (soft > 0 || least > 0) blur.setImageFilter(SkImageFilters::Blur(std::clamp(soft * first.soft.fX, least, 500.0f), std::clamp(soft * first.soft.fY, least, 500.0f), nullptr));
            canvas->save();
            if (!first.edge.empty()) depth::Clip(canvas, first.edge.data(), (int)first.edge.size());
            canvas->saveLayer(bounded ? &area : nullptr, &blur);
            for (const Cast* cast : together) {
                canvas->save();
                canvas->concat(cast->onto);
                if (cast->cut) {
                    const SkM44 before = canvas->getLocalToDevice();
                    canvas->concat(SiblingMatrix(layers, cast->layer, timeMs));
                    canvas->clipPath(cast->part, true);
                    canvas->setMatrix(before);
                }
                Override plain;
                plain.blend = !IsNormal(cast->layer.blending);
                plain.shuttered = true;
                DrawOne(canvas, layers, cast->layer, timeMs, pictures, plain);
                canvas->restore();
            }
            canvas->restore();
            canvas->restore();
            Pulse();
        }
        canvas->restore();
        canvas->restore();
    }
}

bool CanGpu3dStack(const std::vector<Layer>& layers, size_t i, size_t end, double timeMs,
                   bool shaded, const LightSet& lights) {
    const Layer& base = layers[i];
    if (!CanGpu3dLayer(layers, base, timeMs)) return false;
    if (shaded && !ShadesOn(layers, lights, base, timeMs).empty()) return false;
    if (end <= i + 1) return true;
    const Placement baseP = EffectivePlacement(*base.sight.layers, *base.sight.layer, timeMs);
    for (size_t k = i + 1; k < end; k++) {
        const Layer& child = layers[k];
        if (!child.activeAt(timeMs)) continue;
        if (!CanGpu3dLayer(layers, child, timeMs)) return false;
        if (std::any_of(child.effects.begin(), child.effects.end(), [](const LayerEffect& e) {
                return !e.hidden && ParticularEffect(e.id);
            })) return false;
        const Placement childP = EffectivePlacement(*child.sight.layers, *child.sight.layer, timeMs);
        if (std::fabs(childP.z - baseP.z) > 1e-3f) return false;
        if (childP.tilt != baseP.tilt && childP.tilt != SkM44()) return false;
    }
    return true;
}

Layer MakeFlatCopy(const Layer& src) {
    Layer flat = src;
    flat.parent = 0;
    flat.placed = false;
    flat.projected = false;
    flat.sight = Sight();
    flat.location = Anim();
    flat.locationX = Anim();
    flat.locationY = Anim();
    flat.locationZ = Anim();
    flat.hasLocationX = false;
    flat.hasLocationY = false;
    flat.hasLocationZ = false;
    flat.pivot = Anim();
    flat.rotation = Anim();
    flat.skew = Anim();
    flat.tilt = Anim();
    flat.tiltX = Anim();
    flat.tiltY = Anim();
    flat.hasTiltX = false;
    flat.hasTiltY = false;
    flat.scale = Anim();
    flat.scale.value = {1.0f, 1.0f};
    flat.opacity = Anim();
    flat.opacity.value = {1.0f};
    flat.blending.clear();
    flat.effects.erase(std::remove_if(flat.effects.begin(), flat.effects.end(), [](const LayerEffect& e) {
        return e.hidden || MotionEffect(e.id) || e.id == kParticles || e.id == kParticular;
    }), flat.effects.end());
    return flat;
}

bool DrawRunGpu3d(SkCanvas* canvas, const std::vector<Layer>& layers, size_t start, size_t runEnd, double timeMs,
                  const MediaPictures& pictures, bool shaded, const LightSet& lights, bool depthOrdered = true) {
    if (!gpu3d::Available(canvas)) return false;

    const auto after = [&](size_t i) { return StackEnd(layers, i); };

    int planeCount = 0;
    int particularLayerCount = 0;
    const Layer* firstVisual = nullptr;

    for (size_t i = start; i < runEnd;) {
        const Layer& l = layers[i];
        const size_t end = after(i);
        const bool idle = l.kind == "camera" || l.kind == "nullobj" || l.kind == "light";
        if (idle) {
            i = end;
            continue;
        }
        if (!l.activeAt(timeMs)) {
            i = end;
            continue;
        }
        if (!CanGpu3dStack(layers, i, end, timeMs, shaded, lights)) return false;
        const float t = l.localTime(timeMs);
        const float opacity = std::clamp(l.opacity.get(0, t, 1) * MotionOpacity(l, timeMs), 0.0f, 1.0f);
        if (!(opacity > 0.001f) || !HasMediaPicture(layers, l, timeMs, pictures)) {
            i = end;
            continue;
        }
        bool hasPart = false;
        bool partHidesSource = false;
        for (const LayerEffect& e : l.effects) {
            if (e.hidden) continue;
            if (e.id == kParticular) {
                hasPart = true;
                if (!particular::ShowSource(e, t)) partHidesSource = true;
            }
        }
        if (hasPart) particularLayerCount++;
        if (!partHidesSource) planeCount++;
        if (!firstVisual) firstVisual = &l;
        i = end;
    }

    const int activeVisual = planeCount + particularLayerCount;
    if (!firstVisual || activeVisual < 1) return false;

    SeenWorld camWv;
    if (!SeenWorldView(*firstVisual, layers, gScene ? gScene->width : 0, gScene ? gScene->height : 0, timeMs, &camWv)) {
        return false;
    }

    gpu3d::Pass pass;
    pass.depthOrdered = depthOrdered;
    pass.camera.eye = camWv.eye;
    pass.camera.focal = camWv.focal;
    pass.camera.orthoDepth = camWv.orthoDepth;
    pass.camera.width = camWv.width;
    pass.camera.height = camWv.height;
    pass.camera.orthographic = camWv.orthographic;

    const SkRect clipBounds = canvas->getLocalClipBounds();
    const float devScale = std::max(canvas->getTotalMatrix().getMaxScale(), 1.0f);
    const bool directGl = gpu3d::WantsDirectGl(canvas);
    const uint64_t sceneVer = gpu3d::SceneVersion();
    const int gpuMaxTex = gpu3d::MaxTextureSize(canvas);
    int layerOrder = 0;

    for (size_t i = start; i < runEnd;) {
        const Layer& l = layers[i];
        const size_t end = after(i);
        const bool idle = l.kind == "camera" || l.kind == "nullobj" || l.kind == "light";
        if (idle || !l.activeAt(timeMs)) {
            i = end;
            continue;
        }
        const float t = l.localTime(timeMs);
        const float opacity = std::clamp(l.opacity.get(0, t, 1) * MotionOpacity(l, timeMs), 0.0f, 1.0f);
        if (!(opacity > 0.001f) || !HasMediaPicture(layers, l, timeMs, pictures)) {
            i = end;
            continue;
        }

        const int curOrder = layerOrder++;
        const Placement wp = EffectivePlacement(*l.sight.layers, *l.sight.layer, timeMs);
        const float layerEyeDepth = pass.camera.eye.map(wp.location.fX, wp.location.fY, wp.z, 1.0f).z;
        const bool layerDepthMix = depthOrdered && l.mixPieces;

        const SkPath path = BodyPath(l, t);
        SkRect rawBox = path.getBounds();
        if (l.kind == "embedScene") {
            const SkRect precompBox = SkRect::MakeXYWH(-l.innerWidth * 0.5f, -l.innerHeight * 0.5f,
                                                       (float)l.innerWidth, (float)l.innerHeight);
            if (rawBox.isEmpty() || !rawBox.isFinite()) rawBox = precompBox;
            const SkRect drawn = DrawnBounds(l, timeMs, SkMatrix::I());
            if (!drawn.isEmpty() && drawn.isFinite()) rawBox.join(drawn);
        } else if (HasRepeat(l)) {
            const SkRect drawn = DrawnBounds(l, timeMs, SkMatrix::I());
            if (!drawn.isEmpty() && drawn.isFinite()) rawBox.join(drawn);
        }

        bool alone = false;
        for (const LayerEffect& e : l.effects) {
            if (e.hidden) continue;
            if (e.id == kParticular) {
                particular::CollectGpu3d(gScene, layers, l, e, timeMs, t, rawBox, opacity, clipBounds,
                                         &pass, layerDepthMix, layerEyeDepth, curOrder);
                if (!particular::ShowSource(e, t)) alone = true;
            }
        }
        if (alone) {
            i = end;
            continue;
        }
        if (rawBox.isEmpty() || !rawBox.isFinite()) {
            i = end;
            continue;
        }

        const bool effects = EffectsApply(layers, l);
        const bool wraps = effects && ((gEffects->wraps && gEffects->wraps(l)) ||
                                       std::any_of(l.effects.begin(), l.effects.end(), [](const LayerEffect& e) {
                                           return !e.hidden && (e.id == "absent.mirror" || e.id == "absent.kaleidoscope" || e.id == "absent.offset");
                                       }));
        float basePad = 2.0f;
        if (l.stroke.present && l.stroke.enabled) {
            basePad = std::max(basePad, l.stroke.size.get(0, t, 0) * std::max(l.stroke.endSize, 1.0f) * 3.0f + 2.0f);
        }
        for (const Edge& edge : l.borders) {
            if (edge.enabled) basePad = std::max(basePad, edge.size.get(0, t, 4) + 2.0f);
        }
        if (ShadowOn(l)) {
            basePad = std::max(basePad, std::max(l.shadow.size.get(0, t, 4), 0.0f) * 2.0f +
                                            std::fabs(l.shadow.offset.get(0, t, 3)) +
                                            std::fabs(l.shadow.offset.get(1, t, 3)) + 2.0f);
        }
        if (effects && !wraps && gEffects->reach) {
            basePad = std::max(basePad, gEffects->reach(l, timeMs));
        }
        basePad = std::min(basePad, std::max(rawBox.width(), rawBox.height()) * 1.5f + 512.0f);
        float padX = basePad;
        float padY = basePad;
        if (wraps) {
            const float sw = gScene && gScene->width > 0 ? (float)gScene->width : rawBox.width();
            const float sh = gScene && gScene->height > 0 ? (float)gScene->height : rawBox.height();
            const float diag = std::hypot(sw, sh);
            const float sx = std::max(std::fabs(wp.scale.fX), 0.25f);
            const float sy = std::max(std::fabs(wp.scale.fY), 0.25f);
            float tileOutW = 1.0f;
            float tileOutH = 1.0f;
            const float tileT = l.localTime(timeMs);
            for (const LayerEffect& e : l.effects) {
                if (!e.hidden && e.id == "absent.tiles") {
                    tileOutW = std::max(tileOutW, std::clamp(e.value("outWidth", tileT, 1.0f), 0.25f, 5.0f));
                    tileOutH = std::max(tileOutH, std::clamp(e.value("outHeight", tileT, 1.0f), 0.25f, 5.0f));
                }
            }
            float targetW = std::max(sw * 2.5f, diag * 1.4f) / sx;
            float targetH = std::max(sh * 2.5f, diag * 1.4f) / sy;
            float capW = std::max({sw, rawBox.width(), diag}) * 3.0f;
            float capH = std::max({sh, rawBox.height(), diag}) * 3.0f;
            if (tileOutW > 1.001f || tileOutH > 1.001f) {
                targetW = std::max(targetW, rawBox.width() * tileOutW);
                targetH = std::max(targetH, rawBox.height() * tileOutH);
                capW = std::max(capW, rawBox.width() * tileOutW * 1.15f);
                capH = std::max(capH, rawBox.height() * tileOutH * 1.15f);
            }
            const float wantW = std::clamp(targetW, rawBox.width(), capW);
            const float wantH = std::clamp(targetH, rawBox.height(), capH);
            padX = std::max(basePad, std::max(0.0f, (wantW - rawBox.width()) * 0.5f));
            padY = std::max(basePad, std::max(0.0f, (wantH - rawBox.height()) * 0.5f));
        }
        const SkRect padded = rawBox.makeOutset(padX, padY);
        if (padded.isEmpty() || !padded.isFinite()) {
            i = end;
            continue;
        }

        SkMatrix local;
        local.setSkew(tanf(l.skew.get(0, t, 0)), tanf(l.skew.get(1, t, 0)));
        local.preScale(wp.scale.fX, wp.scale.fY);
        local.preTranslate(-wp.pivot.fX, -wp.pivot.fY);

        SkPoint localCorners[4];
        padded.toQuad(localCorners);
        local.mapPoints({localCorners, 4});

        const float r = 3.14159265f / 180.0f;
        const SkM44 worldMat = SkM44::Translate(wp.location.fX, wp.location.fY, wp.z) *
                               SkM44::Rotate({0, 0, 1}, wp.rotation * r) * wp.tilt;

        gpu3d::Plane plane;
        for (int c = 0; c < 4; c++) {
            const SkV4 w4 = worldMat.map(localCorners[c].fX, localCorners[c].fY, 0.0f, 1.0f);
            plane.corners[c] = {w4.x, w4.y, w4.z};
        }
        const SkPoint centerPt = local.mapPoint(padded.center());
        const SkV4 wc = worldMat.map(centerPt.fX, centerPt.fY, 0.0f, 1.0f);
        const SkV4 ec = pass.camera.eye.map(wc.x, wc.y, wc.z, 1.0f);
        plane.centerDepth = ec.z;
        plane.opacity = opacity;
        const Gpu3dBlendSpec bspec = BlendSpecForLayer(l, timeMs);
        plane.blend = bspec.mode;
        plane.blendFlags = bspec.flags;
        plane.blendAgain = bspec.again;
        plane.depthMix = layerDepthMix;
        plane.order = curOrder;

        const float depthForScale = pass.camera.orthographic ? pass.camera.orthoDepth : std::max(ec.z, 1.0f);
        const float persp = pass.camera.focal / std::max(depthForScale, 1.0f);
        const float approxScreenW = std::fabs(padded.width() * wp.scale.fX) * persp * devScale;
        const float approxScreenH = std::fabs(padded.height() * wp.scale.fY) * persp * devScale;
        const float ratio = std::max(approxScreenW / std::max(padded.width(), 1.0f),
                                     approxScreenH / std::max(padded.height(), 1.0f));
        const int maxDim = wraps
            ? std::min(gpuMaxTex, (planeCount >= 6) ? 2048 : 3072)
            : std::min(gpuMaxTex, (planeCount >= 6) ? 1536 : 2048);
        const float capScale = std::min(std::max(ratio, 0.25f), (float)maxDim / std::max({padded.width(), padded.height(), 1.0f}));
        const int rawW = std::clamp((int)std::ceil(padded.width() * capScale), 2, maxDim);
        const int rawH = std::clamp((int)std::ceil(padded.height() * capScale), 2, maxDim);
        const int texW = directGl ? rawW : std::clamp(((rawW + 63) / 64) * 64, 64, maxDim);
        const int texH = directGl ? rawH : std::clamp(((rawH + 63) / 64) * 64, 64, maxDim);
        plane.texW = texW;
        plane.texH = texH;

        const bool hasBorder = std::any_of(l.borders.begin(), l.borders.end(), [](const Edge& e) { return e.enabled; });
        const bool hasMasks = end > i + 1;
        const bool isPrecomp = l.kind == "embedScene";
        const bool hasRepeat = HasRepeat(l);
        const bool simpleBody = !effects && !hasBorder && !ShadowOn(l) && !isPrecomp && !hasRepeat && !hasMasks &&
                                l.paint.empty() && !BrushMasked(l);
        const bool propAnim = std::any_of(l.props.begin(), l.props.end(), [](const Property& pr) {
            return !pr.anim.keys.empty() || pr.anim.hasLead;
        });
        const bool timeVarying = l.video || effects || hasBorder || ShadowOn(l) || isPrecomp || hasRepeat || hasMasks ||
                                 !l.paint.empty() || BrushMasked(l) || l.text || propAnim ||
                                 !l.fillColor.keys.empty() || !l.frame.keys.empty() ||
                                 (l.stroke.enabled && (!l.stroke.size.keys.empty() || !l.stroke.color.keys.empty() ||
                                                       l.stroke.size.hasLead || l.stroke.color.hasLead));
        const bool cacheable = !directGl && !timeVarying;

        uint64_t cacheKey = 0;
        if (cacheable) {
            cacheKey = MixHash64(0x517cc1b727220a95ull, sceneVer);
            cacheKey = MixHash64(cacheKey, (uint64_t)l.id);
            cacheKey = MixHash64(cacheKey, (uint64_t)texW);
            cacheKey = MixHash64(cacheKey, (uint64_t)texH);
            cacheKey = MixHash64(cacheKey, (uint64_t)std::llround(padded.left() * 100.0f));
            cacheKey = MixHash64(cacheKey, (uint64_t)std::llround(padded.top() * 100.0f));
            cacheKey = MixHash64(cacheKey, (uint64_t)std::llround(padded.width() * 100.0f));
            cacheKey = MixHash64(cacheKey, (uint64_t)std::llround(padded.height() * 100.0f));
            uint64_t mediaId = 0;
            if (l.fillType == "media") {
                if (auto pic = pictures(l.mediaUri, l.id)) mediaId = pic->uniqueID();
            }
            cacheKey = MixHash64(cacheKey, mediaId);
            if (cacheKey == 0) cacheKey = 1;
            plane.cacheKey = cacheKey;
            if (gpu3d::HasCachedPlane(canvas, cacheKey)) {
                if (EffectsApply(layers, l)) Pulse();
                pass.planes.push_back(std::move(plane));
                i = end;
                continue;
            }
        }

        const SkMatrix base2D = MatrixOf(wp, l, t, true);
        SkMatrix invBase2D;
        const bool invOk = base2D.invert(&invBase2D);

        auto drawFlat = [&](SkCanvas* c) {
            struct LocalWorldScope {
                bool prev;
                LocalWorldScope() : prev(gWorld) { gWorld = true; }
                ~LocalWorldScope() { gWorld = prev; }
            };
            c->save();
            c->scale((float)texW / padded.width(), (float)texH / padded.height());
            c->translate(-padded.left(), -padded.top());
            if (simpleBody) {
                DrawBody(c, l, timeMs, t, SkMatrix::I(), path, 1.0f, pictures, false);
            } else if (!hasMasks) {
                LocalWorldScope worldScope;
                std::vector<Layer> one{MakeFlatCopy(l)};
                const std::vector<Layer>* prevList = gEffectList;
                gEffectList = &one;
                DrawOne(c, one, one[0], timeMs, pictures, Override());
                gEffectList = prevList;
            } else {
                LocalWorldScope worldScope;
                c->saveLayer(nullptr, nullptr);
                {
                    std::vector<Layer> one{MakeFlatCopy(l)};
                    const std::vector<Layer>* prevList = gEffectList;
                    gEffectList = &one;
                    DrawOne(c, one, one[0], timeMs, pictures, Override());
                    gEffectList = prevList;
                }
                if (invOk) {
                    SkPaint atop;
                    atop.setBlendMode(SkBlendMode::kSrcATop);
                    Override clipped;
                    clipped.blend = true;
                    clipped.mode = SkBlendMode::kSrcATop;
                    for (size_t k = i + 1; k < end; k++) {
                        const Layer& child = layers[k];
                        if (!child.activeAt(timeMs)) continue;
                        const float ct = child.localTime(timeMs);
                        const Placement cp = EffectivePlacement(*child.sight.layers, *child.sight.layer, timeMs);
                        const SkMatrix childRel = SkMatrix::Concat(invBase2D, MatrixOf(cp, child, ct, true));
                        std::vector<Layer> oneChild{MakeFlatCopy(child)};
                        oneChild[0].opacity = child.opacity;
                        oneChild[0].blending = child.blending;
                        const std::vector<Layer>* prevList = gEffectList;
                        gEffectList = &oneChild;
                        if (IsNormal(child.blending)) {
                            c->save();
                            c->concat(childRel);
                            DrawOne(c, oneChild, oneChild[0], timeMs, pictures, clipped);
                            c->restore();
                        } else {
                            c->saveLayer(SkCanvas::SaveLayerRec(nullptr, &atop, SkCanvas::kInitWithPrevious_SaveLayerFlag));
                            c->concat(childRel);
                            DrawOne(c, oneChild, oneChild[0], timeMs, pictures, Override());
                            c->restore();
                        }
                        gEffectList = prevList;
                    }
                }
                c->restore();
            }
            c->restore();
        };

        if (directGl) {
            const SkImageInfo info = SkImageInfo::Make(texW, texH, kRGBA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
            sk_sp<SkSurface> surf = canvas->makeSurface(info);
            if (!surf) return false;
            surf->getCanvas()->clear(SK_ColorTRANSPARENT);
            drawFlat(surf->getCanvas());
            plane.glImage = surf->makeImageSnapshot();
            if (!plane.glImage) return false;
        } else if (gEffects && gEffects->grabPremul) {
            if (!gEffects->grabPremul(texW, texH, drawFlat, &plane.pixels)) return false;
        } else {
            const SkImageInfo info = SkImageInfo::Make(texW, texH, kRGBA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
            sk_sp<SkSurface> surf = SkSurfaces::Raster(info);
            if (!surf) return false;
            surf->getCanvas()->clear(SK_ColorTRANSPARENT);
            drawFlat(surf->getCanvas());
            plane.pixels.resize((size_t)texW * texH * 4);
            if (!surf->readPixels(info, plane.pixels.data(), (size_t)texW * 4, 0, 0)) return false;
        }

        if (EffectsApply(layers, l)) Pulse();
        pass.planes.push_back(std::move(plane));
        i = end;
    }

    return gpu3d::Render(canvas, pass);
}

namespace {

void RemapAnimLinks(Anim* a, const std::unordered_map<int64_t, int64_t>& idMap) {
    if (!a || a->links.empty()) return;
    for (ValueLink& link : a->links) {
        if (link.layer == 0) continue;
        auto it = idMap.find(link.layer);
        if (it != idMap.end()) link.layer = it->second;
    }
}

void RemapLayerLinks(Layer* l, const std::unordered_map<int64_t, int64_t>& idMap) {
    RemapAnimLinks(&l->location, idMap);
    RemapAnimLinks(&l->pivot, idMap);
    RemapAnimLinks(&l->scale, idMap);
    RemapAnimLinks(&l->rotation, idMap);
    RemapAnimLinks(&l->skew, idMap);
    RemapAnimLinks(&l->opacity, idMap);
    RemapAnimLinks(&l->fillColor, idMap);
    RemapAnimLinks(&l->tilt, idMap);
    RemapAnimLinks(&l->locationX, idMap);
    RemapAnimLinks(&l->locationY, idMap);
    RemapAnimLinks(&l->locationZ, idMap);
    RemapAnimLinks(&l->tiltX, idMap);
    RemapAnimLinks(&l->tiltY, idMap);
    RemapAnimLinks(&l->stroke.color, idMap);
    RemapAnimLinks(&l->stroke.size, idMap);
    for (Property& pr : l->props) RemapAnimLinks(&pr.anim, idMap);
    for (LayerEffect& ef : l->effects) {
        for (Property& pr : ef.props) RemapAnimLinks(&pr.anim, idMap);
    }
}

bool CanFlattenCollapsedGroup(const std::vector<Layer>& list, size_t idx, size_t end, double timeMs) {
    const Layer& l = list[idx];
    if (l.kind != "embedScene" || !l.collapseTransform || !l.activeAt(timeMs)) return false;
    if (end != idx + 1) return false;
    if (!IsNormal(l.blending) || l.clippingMask || IsTrackMatteMode(l.trackMatte)) return false;
    if (std::any_of(l.effects.begin(), l.effects.end(), [](const LayerEffect& e) { return !e.hidden; })) return false;
    if (std::any_of(l.borders.begin(), l.borders.end(), [](const Edge& e) { return e.enabled; })) return false;
    if (ShadowOn(l) || (l.stroke.present && l.stroke.enabled)) return false;
    if (!l.fillType.empty() && l.fillType != "none") return false;
    if (!l.skew.empty()) return false;
    return DrawnTime(l, timeMs) >= 0.0;
}

void ScaleAnimOpacity(Anim* a, float factor, float tChild) {
    if (!a || factor >= 0.9999f) return;
    if (a->keys.empty() && a->links.empty() && a->expr.empty()) {
        if (a->value.empty()) a->value = {factor};
        else a->value[0] *= factor;
    } else if (!a->keys.empty() && a->links.empty() && a->expr.empty()) {
        for (Keyframe& k : a->keys) {
            if (!k.v.empty()) k.v[0] *= factor;
        }
        if (a->hasLead && !a->lead.v.empty()) a->lead.v[0] *= factor;
    } else {
        const float cur = a->get(0, tChild, 1.0f);
        a->keys.clear();
        a->links.clear();
        a->expr.clear();
        a->hasLead = false;
        a->value = {cur * factor};
    }
}

void CollapseGroupsImpl(const std::vector<Layer>& list, double timeMs, int depth, int64_t* nextId, std::vector<Layer>* out) {
    if (depth >= 8) {
        out->insert(out->end(), list.begin(), list.end());
        return;
    }
    for (size_t i = 0; i < list.size();) {
        const size_t end = StackEnd(list, i);
        if (!CanFlattenCollapsedGroup(list, i, end, timeMs)) {
            out->insert(out->end(), list.begin() + (ptrdiff_t)i, list.begin() + (ptrdiff_t)end);
            i = end;
            continue;
        }
        const Layer& l = list[i];
        const float tG = l.localTime(timeMs);
        const float groupOpacity = std::clamp(l.opacity.get(0, tG, 1.0f) * MotionOpacity(l, timeMs), 0.0f, 1.0f);
        if (!(groupOpacity > 0.0f)) {
            i = end;
            continue;
        }
        const int64_t nullId = (*nextId)--;
        const int64_t originId = (*nextId)--;

        Layer gNull;
        gNull.id = nullId;
        gNull.kind = "nullobj";
        gNull.startTime = l.startTime;
        gNull.endTime = l.endTime;
        gNull.parent = l.parent;
        gNull.pathLayer = l.pathLayer;
        gNull.follows = l.follows;
        gNull.leads = l.leads;
        gNull.location = l.location;
        gNull.scale = l.scale;
        gNull.rotation = l.rotation;
        gNull.tilt = l.tilt;
        gNull.locationX = l.locationX;
        gNull.locationY = l.locationY;
        gNull.locationZ = l.locationZ;
        gNull.hasLocationX = l.hasLocationX;
        gNull.hasLocationY = l.hasLocationY;
        gNull.hasLocationZ = l.hasLocationZ;
        gNull.tiltX = l.tiltX;
        gNull.tiltY = l.tiltY;
        gNull.hasTiltX = l.hasTiltX;
        gNull.hasTiltY = l.hasTiltY;
        gNull.retiming = l.retiming;
        gNull.steps = l.steps;
        gNull.stepMiddle = l.stepMiddle;
        out->push_back(std::move(gNull));

        Layer gOrigin;
        gOrigin.id = originId;
        gOrigin.kind = "nullobj";
        gOrigin.parent = nullId;
        gOrigin.startTime = l.startTime;
        gOrigin.endTime = l.endTime;
        gOrigin.location.value = {
            -l.innerWidth / 2.0f - l.pivot.get(0, tG, 0.0f),
            -l.innerHeight / 2.0f - l.pivot.get(1, tG, 0.0f),
            0.0f
        };
        out->push_back(std::move(gOrigin));

        if ((l.innerBackground >> 24) != 0 && l.innerWidth > 0 && l.innerHeight > 0) {
            Layer bg;
            bg.id = (*nextId)--;
            bg.kind = "shape";
            bg.parent = originId;
            bg.startTime = l.startTime;
            bg.endTime = l.endTime;
            bg.shape = ".rect";
            bg.fillType = "color";
            bg.location.value = {l.innerWidth / 2.0f, l.innerHeight / 2.0f, 0.0f};
            Anim sz;
            sz.value = {l.innerWidth / 2.0f, l.innerHeight / 2.0f};
            bg.props.push_back(Property{"size", "vec2", std::move(sz), ""});
            const float bgA = ((l.innerBackground >> 24) & 0xff) / 255.0f;
            const float bgR = ((l.innerBackground >> 16) & 0xff) / 255.0f;
            const float bgG = ((l.innerBackground >> 8) & 0xff) / 255.0f;
            const float bgB = (l.innerBackground & 0xff) / 255.0f;
            bg.fillColor.value = {bgA, bgR, bgG, bgB};
            bg.opacity.value = {groupOpacity};
            bg.ignoresCamera = l.ignoresCamera;
            bg.mixPieces = l.mixPieces;
            bg.force3d = l.force3d;
            out->push_back(std::move(bg));
        }

        const double innerTime = DrawnTime(l, timeMs);
        const int timeShift = (int)std::llround(timeMs - innerTime);
        const std::vector<Layer>& inner = l.inner();
        std::unordered_map<int64_t, int64_t> idMap;
        idMap.reserve(inner.size());
        for (const Layer& c : inner) {
            idMap[c.id] = (*nextId)--;
        }

        std::vector<Layer> remapped;
        remapped.reserve(inner.size());
        for (const Layer& c : inner) {
            if (c.kind == "camera" || c.kind == "audio") continue;
            Layer child = c;
            child.id = idMap[c.id];
            auto pit = (c.parent != 0) ? idMap.find(c.parent) : idMap.end();
            child.parent = (pit != idMap.end()) ? pit->second : originId;
            auto pathIt = (c.pathLayer != 0) ? idMap.find(c.pathLayer) : idMap.end();
            child.pathLayer = (pathIt != idMap.end()) ? pathIt->second : 0;
            child.startTime += timeShift;
            child.endTime += timeShift;
            RemapLayerLinks(&child, idMap);
            if (groupOpacity < 0.9999f) {
                ScaleAnimOpacity(&child.opacity, groupOpacity, c.localTime(innerTime));
            }
            if (l.ignoresCamera) child.ignoresCamera = true;
            if (l.force3d) child.force3d = true;
            if (!l.mixPieces) child.mixPieces = false;
            remapped.push_back(std::move(child));
        }
        CollapseGroupsImpl(remapped, timeMs, depth + 1, nextId, out);
        i = end;
    }
}

bool CollapseGroups(const std::vector<Layer>& listed, double timeMs, int64_t only, std::vector<Layer>* out) {
    if (only != 0) return false;
    const bool any = std::any_of(listed.begin(), listed.end(), [](const Layer& l) {
        return l.kind == "embedScene" && l.collapseTransform;
    });
    if (!any) return false;
    int64_t nextId = -1000000LL;
    out->clear();
    CollapseGroupsImpl(listed, timeMs, 0, &nextId, out);
    return true;
}

}  // namespace

void DrawList(SkCanvas* canvas, const std::vector<Layer>& listed, int width, int height, bool top, double timeMs,
              const MediaPictures& pictures, int64_t only) {
    std::vector<Layer> collapsed, inherited, spread, storage;
    const std::vector<Layer>& flat = CollapseGroups(listed, timeMs, only, &collapsed) ? collapsed : listed;
    const std::vector<Layer>& whole = InheritEffects(flat, &inherited) ? inherited : flat;
    const std::vector<Layer>& source = SpreadCopies(whole, timeMs, &spread) ? spread : whole;
    const bool hasParticular = std::any_of(source.begin(), source.end(), [&](const Layer& l) {
        return l.activeAt(timeMs) && std::any_of(l.effects.begin(), l.effects.end(), [](const LayerEffect& e) {
            return !e.hidden && ParticularEffect(e.id);
        });
    });
    const bool effectiveDepthOrder = (gScene && gScene->depthOrder) || hasParticular;
    const bool orderDepth = (top && SpaceViewOn()) || effectiveDepthOrder;
    const bool pieces = (effectiveDepthOrder && ((gScene && gScene->pieceOrder) || hasParticular || gpu3d::IsEnabled())) ||
                        (orderDepth && (hasParticular || gpu3d::IsEnabled()));
    const bool seen = SeeLayers(source, width, height, top, gScene ? gScene->fps : 30, timeMs, effectiveDepthOrder, &storage, pieces);
    if (seen) FaceForward(&storage);
    if (seen && !pieces) SplitSeen(&storage, timeMs);
    const std::vector<Layer>& layers = seen ? storage : source;
    const std::vector<Layer>* const outer = gEffectList;
    gEffectList = &layers;
    LightSet lights;
    if (seen && std::any_of(source.begin(), source.end(), [](const Layer& l) { return l.castsShadows; })) lights = SceneLights(source, timeMs);
    const bool shaded = std::any_of(lights.lights.begin(), lights.lights.end(), [](const Light& l) { return l.shadow; });
    const auto drawStackOf = [&](size_t i, size_t end) {
        const Layer& base = layers[i];
        const bool hasMatte = IsTrackMatteMode(base.trackMatte) && end > i + 1 && !layers[end - 1].clippingMask;
        const size_t clipEnd = hasMatte ? end - 1 : end;
        const std::vector<Shade> shades = shaded ? ShadesOn(layers, lights, base, timeMs) : std::vector<Shade>();
        if (end == i + 1 && shades.empty()) {
            DrawOne(canvas, layers, base, timeMs, pictures, Override());
            if (base.activeAt(timeMs) && (gBreakEvery || EffectsApply(layers, base) || ReadsBelow(base))) Pulse();
            return;
        }
        if (!base.activeAt(timeMs)) return;
        if (hasMatte && base.hidden) return;
        const float t = base.localTime(timeMs);
        SkPaint stack;
        stack.setAlphaf(std::clamp(base.opacity.get(0, t, 1) * MotionOpacity(base, timeMs), 0.0f, 1.0f));
        SetBlend(&stack, base, ShownOpacity(base, timeMs));
        Echo echo;
        TimeSlice slice;
        const bool seeded = SeesPrevious(layers, base) && !EchoOf(base, timeMs, &echo) && !TimeSliceOf(base, timeMs, &slice) && !base.effect("absent.videofeedback") &&
                            HasMediaPicture(layers, base, timeMs, pictures);
        SkRect hold;
        const bool held = end == i + 1 && !seeded && TiltedBounds(canvas, layers, base, timeMs, &hold);
        if (seeded) KeepLayer(canvas);
        canvas->saveLayer(SkCanvas::SaveLayerRec(held ? &hold : nullptr, &stack, seeded ? SkCanvas::kInitWithPrevious_SaveLayerFlag : 0));
        Override plain;
        plain.blend = true;
        plain.unitOpacity = true;
        if (seeded) plain.mode = SkBlendMode::kSrc;
        DrawOne(canvas, layers, base, timeMs, pictures, plain);
        Override clipped;
        clipped.blend = true;
        clipped.mode = SkBlendMode::kSrcATop;
        SkPaint atop;
        atop.setBlendMode(SkBlendMode::kSrcATop);
        for (size_t k = i + 1; k < clipEnd; k++) {
            if (IsNormal(layers[k].blending)) {
                DrawOne(canvas, layers, layers[k], timeMs, pictures, clipped);
                continue;
            }
            KeepLayer(canvas);
            canvas->saveLayer(SkCanvas::SaveLayerRec(nullptr, &atop, SkCanvas::kInitWithPrevious_SaveLayerFlag));
            DrawOne(canvas, layers, layers[k], timeMs, pictures, Override());
            canvas->restore();
        }
        DrawShades(canvas, layers, shades, timeMs, pictures);
        if (hasMatte) {
            SkPaint mattePaint;
            const bool inv = base.trackMatte == "alpha-inv" || base.trackMatte == "luma-inv";
            if (base.trackMatte == "luma" || base.trackMatte == "luma-inv") {
                if (auto b = LumaBlender(inv)) mattePaint.setBlender(b);
                else mattePaint.setBlendMode(inv ? SkBlendMode::kDstOut : SkBlendMode::kDstIn);
            } else {
                mattePaint.setBlendMode(inv ? SkBlendMode::kDstOut : SkBlendMode::kDstIn);
            }
            Layer matteCopy = layers[end - 1];
            matteCopy.hidden = false;
            matteCopy.blending.clear();
            matteCopy.trackMatte.clear();
            canvas->saveLayer(nullptr, &mattePaint);
            DrawOne(canvas, layers, matteCopy, timeMs, pictures, Override());
            canvas->restore();
        }
        canvas->restore();
    };
    const auto drawStack = [&](size_t i, size_t end) {
        const std::vector<depth::Cut>& cuts = layers[i].sight.cuts;
        if (cuts.empty()) return drawStackOf(i, end);
        canvas->save();
        depth::Clip(canvas, cuts.data(), (int)cuts.size());
        drawStackOf(i, end);
        canvas->restore();
    };
    const auto after = [&](size_t i) { return StackEnd(layers, i); };
    const bool mixing = seen && pieces && !only;
    const auto isIdle = [](const Layer& l) {
        return l.kind == "camera" || l.kind == "nullobj" || l.kind == "light";
    };
    const auto drawSegmentedGpu3d = [&](size_t segRunStart, size_t segRunEnd, bool depthOrdered, bool* anyPriorVisual) {
        size_t segStart = segRunEnd;
        bool segHasVisual = false;
        bool segOrbit = false;
        const Layer* segCamera = nullptr;
        auto flushSeg = [&](size_t segEnd) {
            if (segStart >= segEnd) return;
            if (!DrawRunGpu3d(canvas, layers, segStart, segEnd, timeMs, pictures, shaded, lights, depthOrdered)) {
                for (size_t k = segStart; k < segEnd;) {
                    const size_t ke = after(k);
                    if (!isIdle(layers[k])) drawStack(k, ke);
                    k = ke;
                }
            }
            if (segHasVisual) *anyPriorVisual = true;
            segStart = segRunEnd;
            segHasVisual = false;
        };
        for (size_t j = segRunStart; j < segRunEnd;) {
            const Layer& l = layers[j];
            const size_t end = after(j);
            if (isIdle(l) || !l.activeAt(timeMs)) {
                j = end;
                continue;
            }
            const bool eligible = CanGpu3dStack(layers, j, end, timeMs, shaded, lights);
            const bool cameraMatches = (segStart >= segRunEnd) || (l.sight.orbit == segOrbit && l.sight.camera == segCamera);
            const Gpu3dBlendSpec bspec = BlendSpecForLayer(l, timeMs);
            const bool needsCanvasBackdrop = !*anyPriorVisual && !segHasVisual && bspec.mode >= 3;
            const float lt = l.localTime(timeMs);
            const float lAlpha = std::clamp(l.opacity.get(0, lt, 1) * MotionOpacity(l, timeMs), 0.0f, 1.0f);
            const bool visual = lAlpha > 0.001f && HasMediaPicture(layers, l, timeMs, pictures);
            if (eligible && cameraMatches && !needsCanvasBackdrop) {
                if (segStart >= segRunEnd) {
                    segStart = j;
                    segOrbit = l.sight.orbit;
                    segCamera = l.sight.camera;
                }
                if (visual) segHasVisual = true;
            } else {
                flushSeg(j);
                drawStack(j, end);
                if (visual) *anyPriorVisual = true;
            }
            j = end;
        }
        flushSeg(segRunEnd);
    };
    bool anyPriorVisual = false;
    bool chosen = false;
    if (seen && !only && !orderDepth) {
        if (gpu3d::Available(canvas)) {
            drawSegmentedGpu3d(0, layers.size(), false, &anyPriorVisual);
        } else {
            for (size_t i = 0; i < layers.size();) {
                const size_t end = after(i);
                drawStack(i, end);
                i = end;
            }
        }
        gEffectList = outer;
        return;
    }
    for (size_t i = 0; i < layers.size();) {
        chosen = layers[i].id == only || (chosen && CutsBelow(layers[i]));
        if (only && !chosen) {
            i = after(i);
            continue;
        }
        if (!mixing || layers[i].sight.run == 0) {
            const size_t end = after(i);
            if (!only && seen && gpu3d::Available(canvas) && !isIdle(layers[i]) && layers[i].activeAt(timeMs) &&
                CanGpu3dStack(layers, i, end, timeMs, shaded, lights) &&
                (anyPriorVisual || BlendSpecForLayer(layers[i], timeMs).mode < 3)) {
                drawSegmentedGpu3d(i, end, false, &anyPriorVisual);
            } else {
                drawStack(i, end);
                if (!isIdle(layers[i]) && layers[i].activeAt(timeMs)) anyPriorVisual = true;
            }
            i = end;
            continue;
        }
        const int run = layers[i].sight.run;
        size_t runEnd = i;
        for (size_t end; runEnd < layers.size(); runEnd = end) {
            const Layer& l = layers[runEnd];
            if (!isIdle(l) && l.sight.run != run) break;
            end = after(runEnd);
        }
        int activeVisualStacks = 0;
        bool hasLegacyMixable = false;
        for (size_t j = i; j < runEnd;) {
            const Layer& l = layers[j];
            const size_t end = after(j);
            if (!isIdle(l) && l.activeAt(timeMs)) {
                activeVisualStacks++;
                if (end == j + 1 && Mixable(layers, l, timeMs) && !CanGpu3dLayer(layers, l, timeMs)) {
                    hasLegacyMixable = true;
                }
            }
            j = end;
        }
        if (gpu3d::Available(canvas) && !(activeVisualStacks >= 2 && hasLegacyMixable)) {
            drawSegmentedGpu3d(i, runEnd, true, &anyPriorVisual);
            i = runEnd;
            continue;
        }
        depth::Pass pass;
        for (size_t end; i < runEnd; i = end) {
            const Layer& l = layers[i];
            if (!isIdle(l) && l.sight.run != run) break;
            end = after(i);
            if (isIdle(l)) continue;
            if (end == i + 1 && Mixable(layers, l, timeMs)) {
                Collect(canvas, layers, l, timeMs, pictures, &pass);
                if (EffectsApply(layers, l)) Pulse();
            } else {
                depth::Flat flat;
                SeenFlat(l, timeMs, &flat);
                pass.whole([&drawStack, i, end](SkCanvas*) { drawStack(i, end); }, l.sight.depth, flat);
            }
        }
        pass.draw(canvas);
        anyPriorVisual = true;
    }
    gEffectList = outer;
}

}

void DrawThrowers(SkCanvas* canvas, const Layer& model, const Lamp& lamp, double timeMs, const MediaPictures& pictures) {
    static const sk_sp<SkRuntimeEffect> effect = SkRuntimeEffect::MakeForShader(SkString("uniform float3 plane; half4 main(float2 p) { return half4(half3(saturate(dot(plane, float3(p, 1)))), 1); }")).effect;
    const Sight& s = model.sight;
    if (!effect || !s.layers) return;
    const std::vector<Layer>& siblings = gEffectList ? *gEffectList : *s.layers;
    struct Thrown {
        Layer layer;
        depth::Flat flat;
    };
    std::vector<Thrown> list;
    for (const Layer& l : *s.layers) {
        if (CutsBelow(l) || !ThrowsShadow(s, l, timeMs)) continue;
        Thrown one{LitLayer(s, l, lamp), {}};
        if (!SeenFlat(one.layer, timeMs, &one.flat)) continue;
        if (SeesPrevious(siblings, one.layer)) one.layer.effects.clear();
        list.push_back(std::move(one));
    }
    std::stable_sort(list.begin(), list.end(), [](const Thrown& a, const Thrown& b) { return a.flat.q < b.flat.q; });
    for (const Thrown& one : list) {
        Override plain;
        plain.blend = !IsNormal(one.layer.blending);
        plain.shuttered = true;
        if (one.layer.kind == "model") {
            DrawOne(canvas, siblings, one.layer, timeMs, pictures, plain);
            continue;
        }
        const bool sloped = one.flat.count >= 3;
        SkRuntimeShaderBuilder b(effect);
        b.uniform("plane") = SkV3{(float)(sloped ? one.flat.plane[0] : 0) * lamp.span, (float)(sloped ? one.flat.plane[1] : 0) * lamp.span,
                                  (float)((sloped ? one.flat.plane[2] : one.flat.q) - lamp.from) * lamp.span};
        SkPaint code;
        code.setShader(b.makeShader());
        code.setBlendMode(SkBlendMode::kSrcIn);
        canvas->saveLayer(SkCanvas::SaveLayerRec(nullptr, nullptr, SkCanvas::kF16ColorType));
        DrawOne(canvas, siblings, one.layer, timeMs, pictures, plain);
        canvas->drawPaint(code);
        canvas->restore();
    }
}

void DrawLayerList(SkCanvas* canvas, const Scene& scene, const std::vector<Layer>& layers, double timeMs, const MediaPictures& pictures) {
    DrawList(canvas, layers, scene.width, scene.height, true, timeMs, pictures);
}

}
