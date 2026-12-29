#include "particular.h"

#include "depth.h"
#include "gpu3d.h"
#include "scene.h"
#include "include/core/SkCanvas.h"
#include "include/core/SkColorSpace.h"
#include "include/core/SkData.h"
#include "include/core/SkImage.h"
#include "include/core/SkPaint.h"
#include "include/core/SkRSXform.h"
#include "include/core/SkShader.h"
#include "include/core/SkVertices.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <list>
#include <mutex>
#include <vector>

namespace am::particular {
namespace {

constexpr float kPi = 3.14159265358979323846f;
constexpr float kTau = 6.28318530717958647692f;
constexpr float kRad = kPi / 180.0f;
constexpr int kMaxPool = 2400;
constexpr int kSpriteTexSize = 128;

float ReadFloat(const LayerEffect& e, const char* name, float t, float fallback, int component = 0) {
    const Property* p = e.prop(name);
    if (!p) return fallback;
    const float v = p->anim.get(component, t, fallback);
    return std::isfinite(v) ? v : fallback;
}

float Fract(float x) { return x - std::floor(x); }

float Clamp01(float x) { return std::isfinite(x) ? std::clamp(x, 0.0f, 1.0f) : 0.0f; }

float SmoothStep(float e0, float e1, float x) {
    const float denom = e1 - e0;
    if (std::fabs(denom) < 1e-6f) return x >= e1 ? 1.0f : 0.0f;
    const float u = std::clamp((x - e0) / denom, 0.0f, 1.0f);
    return u * u * (3.0f - 2.0f * u);
}

struct Vec3 {
    float x = 0, y = 0, z = 0;
    Vec3 operator+(const Vec3& o) const { return {x + o.x, y + o.y, z + o.z}; }
    Vec3 operator-(const Vec3& o) const { return {x - o.x, y - o.y, z - o.z}; }
    Vec3 operator*(float s) const { return {x * s, y * s, z * s}; }
};

float Dot(const Vec3& a, const Vec3& b) { return a.x * b.x + a.y * b.y + a.z * b.z; }

Vec3 Cross(const Vec3& a, const Vec3& b) {
    return {a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x};
}

Vec3 Normalize(const Vec3& v) {
    const float len = std::sqrt(v.x * v.x + v.y * v.y + v.z * v.z);
    return len > 1e-6f ? Vec3{v.x / len, v.y / len, v.z / len} : Vec3{0, -1, 0};
}

Vec3 Hash3(double p) {
    auto fracD = [](double v) { return (float)(v - std::floor(v)); };
    float x = fracD(p * 0.1031);
    float y = fracD(p * 0.1030);
    float z = fracD(p * 0.0973);
    const float d = x * (y + 33.33f) + y * (z + 33.33f) + z * (x + 33.33f);
    x += d;
    y += d;
    z += d;
    return {Fract((x + y) * z), Fract((x + z) * y), Fract((y + z) * x)};
}

Vec3 HsvToRgb(float h, float s, float v) {
    auto k = [&](float o) {
        const float t = std::fabs(Fract(h + o / 3.0f) * 6.0f - 3.0f);
        return std::clamp(t - 1.0f, 0.0f, 1.0f);
    };
    return {
        v * (1.0f - s + s * k(3.0f)),
        v * (1.0f - s + s * k(2.0f)),
        v * (1.0f - s + s * k(1.0f)),
    };
}

Vec3 FlightOffset(float dt, const Vec3& dir, float speed, const Settings& s) {
    const float drag = std::max(0.0f, s.drag);
    const float damp = (drag * dt < 1e-3f) ? dt * (1.0f - 0.5f * drag * dt) : (1.0f - std::exp(-drag * dt)) / drag;
    return {
        dir.x * speed * damp + s.windX * dt,
        dir.y * speed * damp + s.windY * dt + 0.5f * s.gravity * dt * dt,
        dir.z * speed * damp + s.windZ * dt,
    };
}

Vec3 TurbulenceOffset(float clock, float kk, const Vec3& phase, double generation, float amp, float turbSpeed) {
    if (amp <= 0.0f) return {};
    const float w = turbSpeed * (float)(clock + generation * 3.7);
    const float ramp = std::min(kk * 2.0f, 1.0f);
    return Vec3{
        std::sin(w + phase.x) + 0.5f * std::sin(2.13f * w + phase.y),
        std::sin(1.17f * w + phase.y) + 0.5f * std::sin(2.31f * w + phase.z),
        std::sin(0.93f * w + phase.z) + 0.5f * std::sin(1.87f * w + phase.x),
    } * (amp * ramp);
}

float ShapeMask(float px, float py, int shape, float feather, float roundness, float starPoints, float starInner,
                float ringThickness, float lineThickness) {
    const float rLen = std::hypot(px, py);
    if (shape == kCircle) {
        const float core = std::clamp(1.0f - feather, 0.0f, 0.95f);
        return 1.0f - SmoothStep(core, 1.0f, rLen);
    }
    float sd = -1.0f;
    if (shape == kSquare) {
        sd = 1.0f - std::max(std::fabs(px), std::fabs(py));
    } else if (shape == kRoundedSquare) {
        const float r = std::clamp(roundness, 0.0f, 0.95f);
        const float b = 1.0f - r;
        const float qx = std::fabs(px) - b;
        const float qy = std::fabs(py) - b;
        const float ox = std::max(qx, 0.0f);
        const float oy = std::max(qy, 0.0f);
        const float dist = std::hypot(ox, oy) + std::min(std::max(qx, qy), 0.0f) - r;
        sd = -dist;
    } else if (shape == kTriangle) {
        sd = std::min(py + 1.0f, 1.0f - py - 2.0f * std::fabs(px)) * 0.5f;
    } else if (shape == kDiamond) {
        sd = (1.0f - std::fabs(px) - std::fabs(py)) * 0.70710678f;
    } else if (shape == kStar) {
        const float n = std::floor(std::clamp(starPoints, 3.0f, 12.0f) + 0.5f);
        const float a = std::atan2(py, px);
        const float spoke = std::fabs(std::cos(a * n * 0.5f));
        const float boundary = std::clamp(starInner, 0.05f, 0.95f) + (1.0f - std::clamp(starInner, 0.05f, 0.95f)) * std::pow(spoke, 6.0f);
        sd = boundary - rLen;
    } else if (shape == kRing) {
        const float halfT = std::clamp(ringThickness, 0.02f, 0.9f) * 0.5f;
        sd = halfT - std::fabs(rLen - 0.70f);
    } else {
        const float halfT = std::clamp(lineThickness, 0.02f, 1.0f);
        sd = std::min(1.0f - std::fabs(px), halfT - std::fabs(py));
    }
    const float soft = 0.003f + (0.28f - 0.003f) * std::clamp(feather, 0.0f, 1.0f);
    return SmoothStep(-soft, soft, sd);
}

struct MaskKey {
    int shape = 0;
    int featherQ = 0;
    int p1 = 0;
    int p2 = 0;
    bool operator==(const MaskKey& o) const {
        return shape == o.shape && featherQ == o.featherQ && p1 == o.p1 && p2 == o.p2;
    }
};

sk_sp<SkImage> ShapeSprite(int shape, float feather, float roundness, float starPoints, float starInner,
                           float ringThickness, float lineThickness) {
    const int qFeather = (int)std::lround(std::clamp(feather, 0.0f, 1.0f) * 40.0f);
    int qp1 = 0, qp2 = 0;
    if (shape == kRoundedSquare) qp1 = (int)std::lround(std::clamp(roundness, 0.0f, 0.95f) * 40.0f);
    else if (shape == kStar) {
        qp1 = (int)std::lround(std::clamp(starPoints, 3.0f, 12.0f));
        qp2 = (int)std::lround(std::clamp(starInner, 0.05f, 0.95f) * 40.0f);
    } else if (shape == kRing) qp1 = (int)std::lround(std::clamp(ringThickness, 0.02f, 0.9f) * 50.0f);
    else if (shape == kLine) qp1 = (int)std::lround(std::clamp(lineThickness, 0.02f, 1.0f) * 50.0f);

    const MaskKey key{shape, qFeather, qp1, qp2};

    static std::mutex lock;
    static std::list<std::pair<MaskKey, sk_sp<SkImage>>> cache;
    {
        std::lock_guard<std::mutex> guard(lock);
        for (auto it = cache.begin(); it != cache.end(); ++it) {
            if (it->first == key) {
                cache.splice(cache.begin(), cache, it);
                return it->second;
            }
        }
    }

    const float f = qFeather / 40.0f;
    const float r = shape == kRoundedSquare ? qp1 / 40.0f : roundness;
    const float sp = shape == kStar ? (float)qp1 : starPoints;
    const float si = shape == kStar ? qp2 / 40.0f : starInner;
    const float rt = shape == kRing ? qp1 / 50.0f : ringThickness;
    const float lt = shape == kLine ? qp1 / 50.0f : lineThickness;

    constexpr int N = kSpriteTexSize;
    sk_sp<SkData> data = SkData::MakeUninitialized((size_t)N * N * 4);
    uint8_t* dst = static_cast<uint8_t*>(data->writable_data());
    const float invHalf = 1.0f / ((N - 4) * 0.5f);
    const float center = (N - 1) * 0.5f;
    for (int y = 0; y < N; y++) {
        const float py = (y - center) * invHalf;
        for (int x = 0; x < N; x++) {
            const float px = (x - center) * invHalf;
            const float a = std::clamp(ShapeMask(px, py, shape, f, r, sp, si, rt, lt), 0.0f, 1.0f);
            const uint8_t b = (uint8_t)std::lround(a * 255.0f);
            const size_t idx = ((size_t)y * N + (size_t)x) * 4;
            dst[idx + 0] = b;
            dst[idx + 1] = b;
            dst[idx + 2] = b;
            dst[idx + 3] = b;
        }
    }
    const SkImageInfo info = SkImageInfo::MakeN32Premul(N, N, SkColorSpace::MakeSRGB());
    sk_sp<SkImage> img = SkImages::RasterFromData(info, data, (size_t)N * 4);
    if (img) {
        std::lock_guard<std::mutex> guard(lock);
        cache.emplace_front(key, img);
        if (cache.size() > 24) cache.pop_back();
    }
    return img;
}

struct RenderedParticle {
    float sx = 0, sy = 0, sz = 0;
    float radiusX = 0, radiusY = 0;
    float angle = 0;
    SkColor color = 0;
};

void EmitVertices(SkCanvas* canvas, const std::vector<RenderedParticle>& list, float scaleMul, float alphaMul,
                  const sk_sp<SkImage>& sprite, bool addMode, const Layer& layer) {
    if (!sprite || list.empty()) return;
    const float pad = 2.0f;
    if (depth::Pass* pass = depth::Active(); pass && pass->target == &layer) {
        if (!pass->flat.valid) {
            SeenWorld wv;
            if (SeenWorldView(layer, *layer.sight.layers, layer.sight.width, layer.sight.height, 0.0, &wv)) {
                pass->flat.focal = wv.focal;
                pass->flat.orthographic = wv.orthographic;
                pass->flat.valid = true;
            }
        }
        bool uniform = true;
        for (const RenderedParticle& p : list) {
            if (std::fabs(p.radiusX - p.radiusY) > 1e-3f * std::max(p.radiusX, p.radiusY)) {
                uniform = false;
                break;
            }
        }
        if (uniform) {
            SkPaint atlasPaint;
            atlasPaint.setBlendMode(addMode ? SkBlendMode::kPlus : SkBlendMode::kSrcOver);
            const int source = pass->add(canvas->getTotalMatrix(), addMode ? atlasPaint : pass->styled(atlasPaint));
            pass->sources[source].sprite = sprite;
            pass->sources[source].sampling = SkSamplingOptions(SkFilterMode::kLinear);
            const SkRect cell = SkRect::MakeLTRB(pad, pad, (float)kSpriteTexSize - pad, (float)kSpriteTexSize - pad);
            const float cellSize = cell.width();
            const float halfCell = cellSize * 0.5f;
            for (const RenderedParticle& p : list) {
                const float scale = (p.radiusX * 2.0f * scaleMul) / cellSize;
                const SkRSXform xform = SkRSXform::MakeFromRadians(scale, p.angle, p.sx, p.sy, halfCell, halfCell);
                const uint8_t a = (uint8_t)std::clamp((int)std::lround(SkColorGetA(p.color) * alphaMul), 0, 255);
                pass->sprite(source, xform, cell, SkColorSetA(p.color, a), p.sz);
            }
            return;
        }
    }

    const int n = (int)list.size();
    SkVertices::Builder builder(SkVertices::kTriangles_VertexMode, n * 6, 0,
                                SkVertices::kHasTexCoords_BuilderFlag | SkVertices::kHasColors_BuilderFlag);
    if (!builder.isValid()) return;
    SkPoint* pos = builder.positions();
    SkPoint* uv = builder.texCoords();
    SkColor* col = builder.colors();

    const float u0 = pad, u1 = (float)kSpriteTexSize - pad;
    const SkPoint quadUv[6] = {{u0, u0}, {u1, u0}, {u0, u1}, {u0, u1}, {u1, u0}, {u1, u1}};

    int k = 0;
    for (const RenderedParticle& p : list) {
        const float ca = std::cos(p.angle);
        const float sa = std::sin(p.angle);
        const float rx = p.radiusX * scaleMul;
        const float ry = p.radiusY * scaleMul;
        const float ux = ca * rx, uy = sa * rx;
        const float vx = -sa * ry, vy = ca * ry;

        const SkPoint corners[4] = {
            {p.sx - ux - vx, p.sy - uy - vy},
            {p.sx + ux - vx, p.sy + uy - vy},
            {p.sx - ux + vx, p.sy - uy + vy},
            {p.sx + ux + vx, p.sy + uy + vy},
        };
        const int order[6] = {0, 1, 2, 2, 1, 3};
        const uint8_t a = (uint8_t)std::clamp((int)std::lround(SkColorGetA(p.color) * alphaMul), 0, 255);
        const SkColor c = SkColorSetA(p.color, a);
        for (int i = 0; i < 6; i++) {
            pos[k] = corners[order[i]];
            uv[k] = quadUv[i];
            col[k] = c;
            k++;
        }
    }

    SkPaint paint;
    paint.setBlendMode(addMode ? SkBlendMode::kPlus : SkBlendMode::kSrcOver);
    paint.setShader(sprite->makeShader(SkTileMode::kClamp, SkTileMode::kClamp, SkSamplingOptions(SkFilterMode::kLinear)));
    if (depth::Pass* pass = depth::Active(); pass && pass->target == &layer) {
        const int source = pass->add(canvas->getTotalMatrix(), addMode ? paint : pass->styled(paint));
        pass->sources[source].sprite = sprite;
        for (int i = 0; i < n; i++) {
            const float d = list[(size_t)i].sz;
            const SkPoint t0[3] = {pos[i * 6 + 0], pos[i * 6 + 1], pos[i * 6 + 2]};
            const SkPoint u0Arr[3] = {uv[i * 6 + 0], uv[i * 6 + 1], uv[i * 6 + 2]};
            const SkColor c0Arr[3] = {col[i * 6 + 0], col[i * 6 + 1], col[i * 6 + 2]};
            pass->triangle(source, t0, u0Arr, c0Arr, d);
            const SkPoint t1[3] = {pos[i * 6 + 3], pos[i * 6 + 4], pos[i * 6 + 5]};
            const SkPoint u1Arr[3] = {uv[i * 6 + 3], uv[i * 6 + 4], uv[i * 6 + 5]};
            const SkColor c1Arr[3] = {col[i * 6 + 3], col[i * 6 + 4], col[i * 6 + 5]};
            pass->triangle(source, t1, u1Arr, c1Arr, d);
        }
        return;
    }
    canvas->drawVertices(builder.detach(), SkBlendMode::kModulate, paint);
}

}

Settings ReadSettings(const LayerEffect& e, float t) {
    Settings s;
    const auto f = [&](const char* name, float def, int i = 0) { return ReadFloat(e, name, t, def, i); };
    s.rate = std::max(0.0f, f("rate", 60.0f));
    s.preRollMs = std::max(0.0f, f("preRoll", 1000.0f));
    s.posX = f("posX", 0.0f);
    s.posY = f("posY", 0.0f);
    s.posZ = f("posZ", 0.0f);
    s.emitterRotX = f("emitterRotX", 0.0f);
    s.emitterRotY = f("emitterRotY", 0.0f);
    s.emitterRotZ = f("emitterRotZ", 0.0f);
    s.emitterW = std::max(0.0f, f("emitterW", 0.0f));
    s.emitterH = std::max(0.0f, f("emitterH", 0.0f));
    s.emitterD = std::max(0.0f, f("emitterD", 0.0f));
    s.emitterSphere = f("emitterSphere", 0.0f) >= 0.5f;

    s.velocity = std::max(0.0f, f("velocity", 320.0f));
    s.velocityRandom = Clamp01(f("velocityRandom", 0.45f));
    s.dirTilt = f("dirTilt", 0.0f);
    s.dirSpin = f("dirSpin", 0.0f);
    s.spread = std::clamp(f("spread", 32.0f), 0.0f, 180.0f);
    s.outwards = Clamp01(f("outwards", 0.0f));

    s.gravity = f("gravity", 260.0f);
    s.windX = f("windX", 0.0f);
    s.windY = f("windY", 0.0f);
    s.windZ = f("windZ", 0.0f);
    s.drag = std::max(0.0f, f("drag", 0.0f));
    s.turbulence = std::max(0.0f, f("turbulence", 0.0f));
    s.turbSpeed = std::max(0.0f, f("turbSpeed", 1.0f));

    s.lifeMs = std::max(1.0f, f("life", 2000.0f));
    s.lifeRandom = Clamp01(f("lifeRandom", 0.30f));
    s.size = std::max(0.0f, f("size", 26.0f));
    s.sizeRandom = Clamp01(f("sizeRandom", 0.40f));
    s.sizeEnd = std::max(0.0f, f("sizeEnd", 0.20f));
    s.opacity = Clamp01(f("opacity", 1.0f));
    s.fadeIn = Clamp01(f("fadeIn", 0.08f));
    s.fadeOut = Clamp01(f("fadeOut", 0.45f));
    s.feather = Clamp01(f("feather", 1.0f));
    s.glowRadius = std::clamp(f("glowRadius", 0.0f), 0.0f, 1.5f);
    s.glowIntensity = std::clamp(f("glowIntensity", 0.0f), 0.0f, 2.0f);
    s.stretch = std::clamp(f("stretch", 0.0f), 0.0f, 6.0f);

    for (int i = 0; i < 3; i++) {
        s.colorStart[i] = Clamp01(f("colorStart", 1.0f, i + 1));
        s.colorEnd[i] = Clamp01(f("colorEnd", 1.0f, i + 1));
    }
    s.colorRandom = Clamp01(f("colorRandom", 0.0f));

    s.shape = std::clamp((int)std::lround(f("shape", 0.0f)), 0, 7);
    s.shapeAspect = std::clamp(f("shapeAspect", 1.0f), 0.05f, 6.0f);
    s.shapeRoundness = Clamp01(f("shapeRoundness", 0.25f));
    s.starPoints = std::clamp(f("starPoints", 5.0f), 3.0f, 12.0f);
    s.starInner = std::clamp(f("starInner", 0.45f), 0.05f, 0.95f);
    s.ringThickness = std::clamp(f("ringThickness", 0.18f), 0.02f, 0.9f);
    s.lineThickness = std::clamp(f("lineThickness", 0.18f), 0.02f, 1.0f);
    s.particleRotation = f("particleRotation", 0.0f);
    s.rotationRandom = std::clamp(f("rotationRandom", 0.0f), 0.0f, 360.0f);
    s.rotationSpeed = f("rotationSpeed", 0.0f);

    s.addMode = f("addMode", 1.0f) >= 0.5f;
    s.showSource = f("showSource", 0.0f) >= 0.5f;
    s.seed = f("seed", 0.0f);
    return s;
}

bool ShowSource(const LayerEffect& e, float t) {
    return ReadFloat(e, "showSource", t, 0.0f) >= 0.5f;
}

namespace {

void BuildParticles(const Scene* scene, const std::vector<Layer>& siblings,
                    const Layer& layer, const Settings& s, double timeMs,
                    const SkRect& localBounds, float alpha, const SkRect& clip,
                    std::vector<RenderedParticle>* out) {
    out->clear();
    if (!(alpha > 0.001f)) return;
    const double layerTime = std::max(0.0, (layer.steppedMs(timeMs) - layer.startTime) / 1000.0);
    const double now = layerTime + (double)s.preRollMs * 0.001;
    if (s.rate <= 0.0f || s.opacity <= 0.001f || s.size <= 0.0f || now < 0.0) return;

    const float fallbackW = scene && scene->width > 0 ? (float)scene->width : 1080.0f;
    const float fallbackH = scene && scene->height > 0 ? (float)scene->height : 1080.0f;
    SeenWorld wv;
    if (!SeenWorldView(layer, siblings, (int)std::lround(fallbackW), (int)std::lround(fallbackH), timeMs, &wv)) return;
    const float compW = (float)wv.width;
    const float compH = (float)wv.height;
    const float unit = std::min(compW, compH) / 1080.0f;

    const SkPoint c = localBounds.isEmpty() ? SkPoint{0, 0} : localBounds.center();
    const SkV4 cOff = wv.worldRot.map((c.fX - wv.pivot.fX) * wv.scale.fX,
                                      (c.fY - wv.pivot.fY) * wv.scale.fY,
                                      0.0f, 0.0f);
    const Vec3 worldOrigin{wv.origin.x + cOff.x, wv.origin.y + cOff.y, wv.origin.z + cOff.z};

    const float lifeBaseSec = std::max(0.001f, s.lifeMs * 0.001f);
    const float maxLife = std::max(0.001f, lifeBaseSec * (1.0f + s.lifeRandom) * 1.05f);
    const double lattice = std::max(0.0001, std::min(1000.0, (double)kMaxPool / maxLife));
    const int pool = std::clamp((int)std::ceil(maxLife * lattice), 1, kMaxPool);
    const double effectiveRate = std::min((double)s.rate, lattice);
    const double cycle = std::max((double)pool / lattice, 1e-4);

    const SkM44 rotMat = wv.worldRot *
                         SkM44::Rotate({0, 0, 1}, -s.emitterRotZ * kRad) *
                         SkM44::Rotate({0, 1, 0}, s.emitterRotY * kRad) *
                         SkM44::Rotate({1, 0, 0}, s.emitterRotX * kRad);
    const Vec3 axisX = Normalize({rotMat.rc(0, 0), rotMat.rc(1, 0), rotMat.rc(2, 0)});
    const Vec3 axisY = Normalize({rotMat.rc(0, 1), rotMat.rc(1, 1), rotMat.rc(2, 1)});
    const Vec3 axisZ = Normalize({rotMat.rc(0, 2), rotMat.rc(1, 2), rotMat.rc(2, 2)});
    const auto emitterBasis = [&](const Vec3& v) -> Vec3 {
        return axisX * v.x + axisY * v.y + axisZ * v.z;
    };

    const Vec3 halfSize{s.emitterW * compW * 0.5f, s.emitterH * compH * 0.5f, s.emitterD * compH * 0.5f};
    const Vec3 emitterCenter{s.posX * compW, s.posY * compH, s.posZ * compH};

    const float tiltRad = s.dirTilt * kRad;
    const float spinRad = s.dirSpin * kRad;
    const Vec3 aim{std::sin(tiltRad) * std::sin(spinRad), -std::cos(tiltRad), std::sin(tiltRad) * std::cos(spinRad)};
    const float cosMax = std::cos(s.spread * kRad);
    const Vec3 pole = std::fabs(aim.y) > 0.99f ? Vec3{1.0f, 0.0f, 0.0f} : Vec3{0.0f, 1.0f, 0.0f};
    const Vec3 tAxis = Normalize(Cross(pole, aim));
    const Vec3 bAxis = Cross(aim, tAxis);

    Settings phys = s;
    phys.velocity *= unit;
    phys.gravity *= unit;
    phys.windX *= unit;
    phys.windY *= unit;
    phys.windZ *= unit;
    phys.turbulence *= unit;

    out->reserve((size_t)pool);

    const float emissionProb = (float)(effectiveRate / lattice);
    const bool checkClip = clip.isFinite() && !clip.isEmpty();

    for (int slot = 0; slot < pool; slot++) {
        const double since = now - (double)slot / lattice;
        if (since < 0.0) continue;
        const double generation = std::floor(since / cycle);
        const float age = (float)(since - generation * cycle);
        const double sid = (double)slot * 1.7 + generation * 91.7 + (double)s.seed * 13.31;

        const Vec3 r5 = Hash3(sid + 191.3);
        if (r5.x >= emissionProb) continue;

        const Vec3 r1 = Hash3(sid);
        const float life = std::max(1e-3f, lifeBaseSec * (1.0f + (r1.x - 0.5f) * 2.0f * s.lifeRandom));
        const float k = age / life;
        if (k > 1.0f || k < 0.0f) continue;

        const Vec3 r2 = Hash3(sid + 37.13);
        const Vec3 r3 = Hash3(sid + 71.77);
        const Vec3 r4 = Hash3(sid + 113.7);

        Vec3 uBox{r2.x * 2.0f - 1.0f, r2.y * 2.0f - 1.0f, r2.z * 2.0f - 1.0f};
        if (s.emitterSphere) {
            const float cz = r3.x * 2.0f - 1.0f;
            const float sr = std::sqrt(std::max(0.0f, 1.0f - cz * cz));
            const float ph = kTau * r3.y;
            const float rad = std::cbrt(std::max(r2.x, 1e-4f));
            uBox = {sr * std::cos(ph) * rad, sr * std::sin(ph) * rad, cz * rad};
        }
        const Vec3 offset{uBox.x * halfSize.x, uBox.y * halfSize.y, uBox.z * halfSize.z};

        const float cz2 = 1.0f + (cosMax - 1.0f) * r1.y;
        const float sz2 = std::sqrt(std::max(0.0f, 1.0f - cz2 * cz2));
        const float ph2 = kTau * r1.z;
        Vec3 dir = Normalize(tAxis * (sz2 * std::cos(ph2)) + bAxis * (sz2 * std::sin(ph2)) + aim * cz2);

        const float offLen = std::sqrt(Dot(offset, offset));
        if (s.outwards > 0.001f && offLen > 0.001f) {
            const Vec3 outDir{offset.x / offLen, offset.y / offLen, offset.z / offLen};
            dir = Normalize(dir * (1.0f - s.outwards) + outDir * s.outwards);
        }
        dir = Normalize(emitterBasis(dir));

        const float speed = phys.velocity * std::max(0.0f, 1.0f + (r4.x - 0.5f) * 2.0f * s.velocityRandom);
        const Vec3 phase = r3 * kTau;
        const Vec3 launchOffset = emitterBasis(emitterCenter + offset);
        const Vec3 p3 = launchOffset + FlightOffset(age, dir, speed, phys) +
                        TurbulenceOffset((float)now, k, phase, generation, phys.turbulence, s.turbSpeed);
        const Vec3 worldPos = worldOrigin + p3;
        const SkV4 eyePos = wv.eye.map(worldPos.x, worldPos.y, worldPos.z, 1.0f);
        if (!(eyePos.z >= 1.0f) || !std::isfinite(eyePos.z)) continue;

        const SkV4 proj = wv.lens.map(eyePos.x, eyePos.y, eyePos.z, 1.0f);
        if (!(proj.w > 1e-5f) || !std::isfinite(proj.w)) continue;
        const float sx = proj.x / proj.w;
        const float sy = proj.y / proj.w;
        if (!std::isfinite(sx) || !std::isfinite(sy)) continue;

        const float persp = wv.focal / (wv.orthographic ? wv.orthoDepth : eyePos.z);

        const float fadeInA = s.fadeIn <= 0.0f ? 1.0f : SmoothStep(0.0f, s.fadeIn, k);
        const float fadeOutA = s.fadeOut <= 0.0f ? 1.0f : 1.0f - SmoothStep(1.0f - s.fadeOut, 1.0f, k);
        const float pAlpha = s.opacity * alpha * fadeInA * fadeOutA;
        if (pAlpha <= 0.002f) continue;

        const float pSize = s.size * unit * std::max(0.05f, 1.0f + (r4.y - 0.5f) * 2.0f * s.sizeRandom) *
                            (1.0f + (s.sizeEnd - 1.0f) * k) * persp;
        if (!(pSize > 0.05f) || !std::isfinite(pSize)) continue;

        float radiusX = pSize * 0.5f * s.shapeAspect;
        float radiusY = pSize * 0.5f;
        float angle = (s.particleRotation + (r5.y - 0.5f) * 2.0f * s.rotationRandom + s.rotationSpeed * age) * kRad;

        if (s.stretch > 0.001f) {
            const Vec3 vel = dir * (speed * std::exp(-std::max(0.0f, s.drag) * age)) +
                             Vec3{phys.windX, phys.windY, phys.windZ} +
                             Vec3{0.0f, phys.gravity * age, 0.0f};
            const SkV4 ve = wv.eye.map(vel.x, vel.y, vel.z, 0.0f);
            const float vx = wv.orthographic ? (ve.x * persp) : persp * (ve.x - (eyePos.x / eyePos.z) * ve.z);
            const float vy = wv.orthographic ? (ve.y * persp) : persp * (ve.y - (eyePos.y / eyePos.z) * ve.z);
            const float vlen = std::hypot(vx, vy);
            if (vlen > 1e-3f) {
                const float stretchFactor = std::clamp(1.0f + s.stretch * vlen / std::max(phys.velocity, 1.0f),
                                                       1.0f, 1.0f + s.stretch * 6.0f);
                radiusY *= stretchFactor;
                angle += std::atan2(vy, vx) - kPi * 0.5f;
            }
        }

        const float maxR = std::max(radiusX, radiusY) * (1.0f + s.glowRadius) * 1.45f;
        if (checkClip && (sx + maxR < clip.left() || sx - maxR > clip.right() || sy + maxR < clip.top() || sy - maxR > clip.bottom())) {
            continue;
        }

        Vec3 rgb{
            s.colorStart[0] + (s.colorEnd[0] - s.colorStart[0]) * k,
            s.colorStart[1] + (s.colorEnd[1] - s.colorStart[1]) * k,
            s.colorStart[2] + (s.colorEnd[2] - s.colorStart[2]) * k,
        };
        if (s.colorRandom > 0.0f) {
            const Vec3 randRgb = HsvToRgb(r4.z, 0.85f, 1.0f);
            rgb = rgb * (1.0f - s.colorRandom) + randRgb * s.colorRandom;
        }

        RenderedParticle rp;
        rp.sx = sx;
        rp.sy = sy;
        rp.sz = eyePos.z;
        rp.radiusX = radiusX;
        rp.radiusY = radiusY;
        rp.angle = angle;
        rp.color = SkColorSetARGB((uint8_t)std::clamp((int)std::lround(pAlpha * 255.0f), 0, 255),
                                  (uint8_t)std::clamp((int)std::lround(rgb.x * 255.0f), 0, 255),
                                  (uint8_t)std::clamp((int)std::lround(rgb.y * 255.0f), 0, 255),
                                  (uint8_t)std::clamp((int)std::lround(rgb.z * 255.0f), 0, 255));
        out->push_back(rp);
    }
}

}

void Draw(SkCanvas* canvas, const Scene* scene, const std::vector<Layer>& siblings,
          const Layer& layer, const LayerEffect& e, double timeMs, float t,
          const SkRect& localBounds, float alpha) {
    if (!canvas || !(alpha > 0.001f)) return;
    const Settings s = ReadSettings(e, t);
    std::vector<RenderedParticle> list;
    BuildParticles(scene, siblings, layer, s, timeMs, localBounds, alpha, canvas->getLocalClipBounds(), &list);
    if (list.empty()) return;

    std::stable_sort(list.begin(), list.end(), [](const RenderedParticle& a, const RenderedParticle& b) {
        return a.sz > b.sz;
    });

    const bool hasGlow = s.glowRadius > 0.001f && s.glowIntensity > 0.001f;
    if (hasGlow) {
        sk_sp<SkImage> glowSprite = ShapeSprite(s.shape, 1.0f, s.shapeRoundness, s.starPoints, s.starInner, s.ringThickness, s.lineThickness);
        EmitVertices(canvas, list, 1.0f + s.glowRadius, std::min(1.0f, s.glowIntensity * 0.65f), glowSprite, s.addMode, layer);
    }

    sk_sp<SkImage> coreSprite = ShapeSprite(s.shape, s.feather, s.shapeRoundness, s.starPoints, s.starInner, s.ringThickness, s.lineThickness);
    EmitVertices(canvas, list, 1.0f, 1.0f, coreSprite, s.addMode, layer);
}

void CollectGpu3d(const Scene* scene, const std::vector<Layer>& siblings,
                  const Layer& layer, const LayerEffect& e, double timeMs, float t,
                  const SkRect& localBounds, float alpha, const SkRect& clipBounds,
                  gpu3d::Pass* outPass, bool depthMix, float layerDepth, int order) {
    if (!outPass || !(alpha > 0.001f)) return;
    const Settings s = ReadSettings(e, t);
    std::vector<RenderedParticle> list;
    BuildParticles(scene, siblings, layer, s, timeMs, localBounds, alpha, clipBounds, &list);
    if (list.empty()) return;

    std::vector<gpu3d::Particle> gpuList;
    gpuList.reserve(list.size());
    for (const RenderedParticle& rp : list) {
        gpuList.push_back({rp.sx, rp.sy, rp.sz, rp.radiusX, rp.radiusY, rp.angle, rp.color});
    }

    const bool hasGlow = s.glowRadius > 0.001f && s.glowIntensity > 0.001f;
    if (hasGlow) {
        gpu3d::ParticleBatch glow;
        glow.sprite = ShapeSprite(s.shape, 1.0f, s.shapeRoundness, s.starPoints, s.starInner, s.ringThickness, s.lineThickness);
        glow.particles = gpuList;
        glow.scaleMul = 1.0f + s.glowRadius;
        glow.alphaMul = std::min(1.0f, s.glowIntensity * 0.65f);
        glow.addMode = s.addMode;
        glow.depthMix = depthMix;
        glow.layerDepth = layerDepth;
        glow.order = order;
        outPass->particles.push_back(std::move(glow));
    }

    gpu3d::ParticleBatch core;
    core.sprite = ShapeSprite(s.shape, s.feather, s.shapeRoundness, s.starPoints, s.starInner, s.ringThickness, s.lineThickness);
    core.particles = std::move(gpuList);
    core.scaleMul = 1.0f;
    core.alphaMul = 1.0f;
    core.addMode = s.addMode;
    core.depthMix = depthMix;
    core.layerDepth = layerDepth;
    core.order = order;
    outPass->particles.push_back(std::move(core));
}

}
