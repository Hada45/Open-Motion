#include "drawing.h"
#include "numbers.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <map>
#include <mutex>
#include <strings.h>
#include <vector>

#include "include/core/SkBlurTypes.h"
#include "include/core/SkCanvas.h"
#include "include/core/SkColorFilter.h"
#include "include/core/SkData.h"
#include "include/core/SkImage.h"
#include "include/core/SkMaskFilter.h"
#include "include/core/SkPaint.h"
#include "include/core/SkPathBuilder.h"
#include "include/core/SkPathMeasure.h"
#include "include/core/SkPathUtils.h"
#include "include/core/SkRSXform.h"
#include "include/core/SkSurface.h"
#include "include/effects/SkGradient.h"
#include "include/effects/SkRuntimeEffect.h"
#include "src/core/SkBase64.h"

namespace am {
namespace {

enum Tool { kPen = 0, kBrush = 1, kFill = 2, kEraser = 3 };
constexpr float kAlightPenWidth = 0.888f, kAlightPenHardness = 0.88f, kAlightBrushWidth = 0.888f, kAlightBrushHardness = 0.9f;

SkPath StrokedOutline(const FreehandStroke& s) {
    SkPaint p;
    p.setStyle(SkPaint::kStroke_Style);
    p.setStrokeWidth(s.width);
    p.setStrokeCap(SkPaint::kRound_Cap);
    p.setStrokeJoin(SkPaint::kRound_Join);
    return skpathutils::FillPathWithPaint(s.geometry, p);
}

SkPath Band(const std::vector<SkPoint>& pts, const std::vector<float>& radius) {
    SkPathBuilder b;
    for (size_t i = 0; i < pts.size(); i++) b.addCircle(pts[i].fX, pts[i].fY, radius[i], SkPathDirection::kCW);
    for (size_t i = 0; i + 1 < pts.size(); i++) {
        const SkPoint a = pts[i], c = pts[i + 1];
        const float r0 = radius[i], r1 = radius[i + 1];
        const float d = SkPoint::Distance(a, c);
        if (d <= fabsf(r0 - r1) + 1e-4f) continue;
        const SkPoint u = {(c.fX - a.fX) / d, (c.fY - a.fY) / d};
        const SkPoint n = {-u.fY, u.fX};
        const float k = (r0 - r1) / d, h = sqrtf(std::max(0.0f, 1 - k * k));
        const SkPoint m1 = {k * u.fX + h * n.fX, k * u.fY + h * n.fY};
        const SkPoint m2 = {k * u.fX - h * n.fX, k * u.fY - h * n.fY};
        SkPoint q[4] = {{a.fX + r0 * m1.fX, a.fY + r0 * m1.fY}, {c.fX + r1 * m1.fX, c.fY + r1 * m1.fY},
                        {c.fX + r1 * m2.fX, c.fY + r1 * m2.fY}, {a.fX + r0 * m2.fX, a.fY + r0 * m2.fY}};
        float area = 0;
        for (int j = 0; j < 4; j++) area += q[j].fX * q[(j + 1) % 4].fY - q[(j + 1) % 4].fX * q[j].fY;
        if (area < 0) std::swap(q[0], q[3]), std::swap(q[1], q[2]);
        b.addPolygon({q, 4}, true);
    }
    return b.detach();
}

void BuildGeometry(FreehandStroke* s, const std::vector<SkPoint>& pts, const std::vector<float>& pressure) {
    if (pts.empty()) return;
    s->points = pts;
    const auto size = [&](float p) { return s->brushed ? s->minSize + (1 - s->minSize) * std::pow(std::min(p, 1.0f), s->curve) : p; };
    for (size_t i = 0; i < pts.size(); i++) s->radius.push_back(std::max(0.01f, (s->tool == kBrush ? size(pressure[i]) : 1.0f) * s->width / 2));
    if (s->brushed) for (float p : pressure) s->alpha.push_back(std::clamp(s->flow * (1 - s->fade * (1 - std::min(p, 1.0f))), 0.0f, 1.0f));
    switch (s->tool) {
        case kFill: {
            s->geometry = SkPath::Polygon({pts.data(), pts.size()}, true);
            s->filled = true;
            break;
        }
        case kBrush: {
            std::vector<float> radius(pts.size());
            for (size_t i = 0; i < pts.size(); i++) radius[i] = std::max(0.01f, size(pressure[i]) * s->width / 2);
            s->geometry = Band(pts, radius);
            s->filled = true;
            break;
        }
        default:
            if (pts.size() == 1) {
                s->geometry = SkPath::Circle(pts[0].fX, pts[0].fY, std::max(0.01f, s->width / 2));
                s->filled = true;
            } else {
                s->geometry = SkPath::Polygon({pts.data(), pts.size()}, false);
            }
    }
}

}

bool DrawingEffect(const std::string& id) { return id == "absent.drawingprogress" || id == "absent.stroketaper" || id == "absent.strokecolor"; }

const Anim* StrokeRecolor(const Layer& layer) {
    static const Anim fallback = [] { Anim a; a.value = {1, 45 / 255.0f, 30 / 255.0f, 246 / 255.0f}; return a; }();
    const LayerEffect* e = layer.effect("absent.strokecolor");
    if (!e) return nullptr;
    const Property* p = e->prop("color");
    return p ? &p->anim : &fallback;
}

static std::mutex& BrushImageLock() {
    static std::mutex lock;
    return lock;
}

static std::map<std::string, sk_sp<SkImage>>& BrushImageCache() {
    static std::map<std::string, sk_sp<SkImage>> made;
    return made;
}

void ClearBrushImages() {
    const std::lock_guard<std::mutex> hold(BrushImageLock());
    BrushImageCache().clear();
}

namespace {

sk_sp<SkImage> BrushImage(const char* key, const char* png) {
    const std::lock_guard<std::mutex> hold(BrushImageLock());
    auto& made = BrushImageCache();
    if (auto it = made.find(key); it != made.end()) return it->second;
    size_t size = 0;
    sk_sp<SkImage> image;
    if (SkBase64::Decode(png, std::strlen(png), nullptr, &size) == SkBase64::kNoError && size > 0) {
        sk_sp<SkData> data = SkData::MakeUninitialized(size);
        if (SkBase64::Decode(png, std::strlen(png), data->writable_data(), &size) == SkBase64::kNoError) {
            image = SkImages::DeferredFromEncodedData(SkData::MakeSubset(data.get(), 0, size));
            if (image && (image->width() > 1024 || image->height() > 1024)) image = nullptr;
            if (image) image = image->makeRasterImage();
            if (image) image = image->withDefaultMipmaps();
        }
    }
    if (made.size() > 64) made.clear();
    made[key] = image;
    return image;
}

void ParseStrokeList(const XmlNode& holder, bool alight, std::vector<FreehandStroke>* out) {
    std::map<std::string, sk_sp<SkImage>> images;
    for (const auto& n : holder.children) {
        if (n->name != "brushImage") continue;
        const char* key = n->attr("key");
        const char* png = n->attr("png");
        if (key && png && *key) images[key] = BrushImage(key, png);
    }
    const auto image = [&](const char* key) { auto it = key ? images.find(key) : images.end(); return it == images.end() ? nullptr : it->second; };
    for (const auto& n : holder.children) {
        if (n->name != "stroke") continue;
        FreehandStroke s;
        s.color[0] = 1; s.color[1] = 0; s.color[2] = 0; s.color[3] = 1;
        if (const char* c = n->attr("color"); c && *c == '#') {
            const uint32_t argb = (uint32_t)strtoul(c + 1, nullptr, 16);
            for (int i = 0; i < 4; i++) s.color[i] = ((argb >> (24 - 8 * i)) & 0xff) / 255.0f;
        }
        if (const char* w = n->attr("width")) s.width = strtof(w, nullptr);
        if (const char* h = n->attr("hardness")) {
            const float v = strtof(h, nullptr);
            if (std::isfinite(v)) s.hardness = std::clamp(v, 0.0f, 1.0f);
        }
        if (n->attr("brush")) {
            const auto number = [&](const char* name, float fallback, float lo, float hi) {
                const char* v = n->attr(name);
                const float f = v ? strtof(v, nullptr) : fallback;
                return std::isfinite(f) ? std::clamp(f, lo, hi) : fallback;
            };
            s.brushed = true;
            s.minSize = number("minSize", 0, 0, 1);
            s.curve = number("curve", 1, 0.1f, 5);
            s.spacing = number("spacing", 0, 0, 2);
            s.flow = number("flow", 1, 0, 1);
            s.fade = number("fade", 0, 0, 1);
            s.grain = number("grain", 0, 0, 1);
            s.grainSize = number("grainSize", 1, 0.05f, 1000);
            s.tip = image(n->attr("tip"));
            s.texture = image(n->attr("texture"));
            if (s.tip && s.spacing <= 0) s.spacing = 0.1f;
        }
        if (const char* type = n->attr("type")) {
            if (!strcasecmp(type, "brush")) s.tool = kBrush;
            else if (!strcasecmp(type, "fill")) s.tool = kFill;
            else if (!strcasecmp(type, "eraser")) s.tool = kEraser;
        }
        std::vector<SkPoint> pts;
        std::vector<float> pressure;
        const char* p = n->attr("points");
        while (p && *p) {
            float v[3];
            int count = 0;
            while (*p && *p != ';') {
                char* end = nullptr;
                const float f = strtof(p, &end);
                if (end == p) { p++; continue; }
                if (count < 3) v[count] = f;
                count++;
                p = end;
                if (*p == ',') p++;
            }
            if (*p == ';') p++;
            if (count >= 3 && std::isfinite(v[0]) && std::isfinite(v[1])) {
                pts.push_back({v[0], v[1]});
                pressure.push_back(std::isfinite(v[2]) ? std::max(0.0f, v[2]) : 1.0f);
            }
        }
        if (alight && (s.tool == kPen || s.tool == kBrush)) {
            s.width *= s.tool == kBrush ? kAlightBrushWidth : kAlightPenWidth;
            s.hardness = std::min(s.hardness, s.tool == kBrush ? kAlightBrushHardness : kAlightPenHardness);
        }
        BuildGeometry(&s, pts, pressure);
        if (const char* area = n->attr("fill"); s.tool == kEraser && area && !strcmp(area, "true") && pts.size() > 2) {
            s.geometry = SkPath::Polygon({pts.data(), pts.size()}, true);
            s.filled = true;
        }
        out->push_back(std::move(s));
    }
}

}

void ParseStrokes(const XmlNode& drawing, Layer* layer) {
    const char* look = drawing.attr("strokeLook");
    ParseStrokeList(drawing, look && !strcmp(look, "alight"), &layer->strokes);
}

void ParsePaint(const XmlNode& node, Layer* layer) {
    if (const XmlNode* paint = node.child("paint")) {
        ParseStrokeList(*paint, false, &layer->paint);
        const char* spill = paint->attr("spill");
        layer->paintSpill = spill && !strcmp(spill, "true");
    }
    if (const XmlNode* mask = node.child("brushMask")) {
        ParseStrokeList(*mask, false, &layer->brushMask.strokes);
        const char* on = mask->attr("on");
        const char* invert = mask->attr("invert");
        layer->brushMask.on = !(on && !strcmp(on, "false"));
        layer->brushMask.invert = invert && !strcmp(invert, "true");
    }
}

namespace {

float Softness(const FreehandStroke& s) { return (1 - s.hardness) * std::max(s.width, 0.0f) / 4; }

struct Reveal {
    float start = 0, end = 1, taperStart = 0, taperEnd = 1, squeeze = 0;
    bool tapered = false, drawingsOnly = false;
};

Reveal RevealOf(const Layer& layer, float t) {
    Reveal r;
    if (const LayerEffect* e = layer.effect("absent.drawingprogress")) {
        r.start = std::clamp(e->value("start", t, 0), 0.0f, 1.0f);
        r.end = std::clamp(e->value("end", t, 1), 0.0f, 1.0f);
    }
    if (const LayerEffect* e = layer.effect("absent.stroketaper")) {
        r.taperStart = std::clamp(e->value("start", t, 0), 0.0f, 1.0f);
        r.taperEnd = std::clamp(e->value("end", t, 1), 0.0f, 1.0f);
        r.squeeze = std::clamp(e->value("squeeze", t, 0), 0.0f, 100.0f);
        r.tapered = r.taperStart > 0 || r.taperEnd < 1;
        r.drawingsOnly = e->value("style", t, 0) >= 0.5f;
        if (r.drawingsOnly) r.tapered = r.taperStart < 1 || r.taperEnd < 1;
    }
    return r;
}

float Length(const FreehandStroke& s) {
    float length = 0;
    for (size_t i = 0; i + 1 < s.points.size(); i++) length += SkPoint::Distance(s.points[i], s.points[i + 1]);
    return length;
}

float Taper(const Reveal& r, float u) {
    if (r.drawingsOnly) return std::clamp(r.taperStart + (r.taperEnd - r.taperStart) * u, 0.0f, 1.0f);
    float f = 1;
    if (r.taperStart > 0 && u < r.taperStart) f = std::min(f, u / r.taperStart);
    if (r.taperEnd < 1 && u > r.taperEnd) f = std::min(f, (1 - u) / (1 - r.taperEnd));
    return std::pow(std::clamp(f, 0.0f, 1.0f), 1 + r.squeeze / 25);
}

void Slice(const FreehandStroke& s, float lo, float hi, float step, std::vector<SkPoint>* pts, std::vector<float>* radius,
           std::vector<float>* along, std::vector<float>* index) {
    const auto& p = s.points;
    if (p.size() == 1) {
        pts->push_back(p[0]);
        radius->push_back(s.radius[0]);
        along->push_back(0);
        index->push_back(0);
        return;
    }
    float a0 = 0;
    for (size_t i = 0; i + 1 < p.size(); i++) {
        const float d = SkPoint::Distance(p[i], p[i + 1]), a1 = a0 + d;
        const float from = std::max(lo, a0), to = std::min(hi, a1);
        if (to >= from && !(d <= 0 && !pts->empty())) {
            auto emit = [&](float a) {
                const float u = d > 0 ? (a - a0) / d : 0;
                pts->push_back(p[i] + (p[i + 1] - p[i]) * u);
                radius->push_back(s.radius[i] + (s.radius[i + 1] - s.radius[i]) * u);
                along->push_back(a);
                index->push_back(i + u);
            };
            if (pts->empty()) emit(from);
            const int pieces = step > 0 ? std::max(1, (int)std::ceil((to - from) / step)) : 1;
            for (int k = 1; k <= pieces; k++) emit(from + (to - from) * k / pieces);
        }
        a0 = a1;
    }
}

template <typename F> void EachPiece(const Layer& layer, float t, F&& draw) {
    const Reveal r = RevealOf(layer, t);
    float total = 0;
    std::vector<float> lengths;
    for (const FreehandStroke& s : layer.strokes) total += lengths.emplace_back(Length(s));
    const float start = r.start * total, end = r.end * total;
    float at = 0;
    for (size_t k = 0; k < layer.strokes.size(); k++) {
        const FreehandStroke& s = layer.strokes[k];
        const float length = lengths[k], lo = std::max(start - at, 0.0f), hi = std::min(end - at, length);
        const bool seen = length > 0 ? hi > lo : total > 0 ? at >= start && at <= end && end > start : r.end > r.start;
        at += length;
        if (s.geometry.isEmpty() || !seen) continue;
        const bool taper = r.tapered && (s.tool == kPen || s.tool == kBrush);
        if (!taper && lo <= 0 && hi >= length) {
            draw(s, s.geometry, s.filled, s.points, s.radius, s.alpha);
            continue;
        }
        std::vector<SkPoint> pts;
        std::vector<float> radius, along, index, alpha;
        Slice(s, lo, hi, taper ? std::max(length / 200, 1.5f) : 0, &pts, &radius, &along, &index);
        if (pts.empty()) continue;
        for (float k : index) {
            if (s.alpha.empty()) break;
            const size_t i = std::min((size_t)k, s.alpha.size() - 1), j = std::min(i + 1, s.alpha.size() - 1);
            alpha.push_back(s.alpha[i] + (s.alpha[j] - s.alpha[i]) * (k - i));
        }
        if (s.tool == kFill) {
            draw(s, SkPath::Polygon({pts.data(), pts.size()}, true), true, pts, radius, alpha);
        } else if (taper) {
            for (size_t i = 0; i < pts.size(); i++) radius[i] = std::max(0.01f, radius[i] * Taper(r, r.drawingsOnly ? index[i] / s.points.size() : length > 0 ? along[i] / length : 0));
            draw(s, Band(pts, radius), true, pts, radius, alpha);
        } else if (s.tool == kBrush) {
            draw(s, Band(pts, radius), true, pts, radius, alpha);
        } else if (pts.size() == 1) {
            draw(s, SkPath::Circle(pts[0].fX, pts[0].fY, std::max(0.01f, s.width / 2)), true, pts, radius, alpha);
        } else {
            draw(s, SkPath::Polygon({pts.data(), pts.size()}, false), false, pts, radius, alpha);
        }
    }
}

}

SkPath DrawingProgressPath(const Layer& layer, const SkPath& path, float t) {
    const LayerEffect* e = layer.effect("absent.drawingprogress");
    if (!e) return path;
    const float start = std::clamp(e->value("start", t, 0), 0.0f, 1.0f), end = std::clamp(e->value("end", t, 1), 0.0f, 1.0f);
    if (start <= 0 && end >= 1) return path;
    float total = 0;
    SkPathMeasure measure(path, false);
    do total += measure.getLength(); while (measure.nextContour());
    SkPathBuilder b;
    if (!(total > 0) || end <= start) return b.detach();
    SkPathMeasure pieces(path, false);
    float at = 0;
    do {
        const float length = pieces.getLength(), lo = std::max(start * total - at, 0.0f), hi = std::min(end * total - at, length);
        if (hi > lo) {
            pieces.getSegment(lo, hi, &b, true);
            if (lo <= 0 && hi >= length && pieces.isClosed()) b.close();
        }
        at += length;
    } while (pieces.nextContour());
    return b.detach();
}

SkPath TaperedStroke(const Layer& layer, const SkPath& path, float width, float t) {
    const Reveal r = RevealOf(layer, t);
    if (!r.tapered || r.drawingsOnly || !(width > 0)) return SkPath();
    SkPathBuilder out;
    SkPathMeasure contours(path, false);
    do {
        const float length = contours.getLength();
        if (!(length > 0)) continue;
        const int pieces = std::clamp((int)std::ceil(length / std::max(width / 4, 1.5f)), 8, 600);
        std::vector<SkPoint> pts;
        std::vector<float> radius;
        for (int i = 0; i <= pieces; i++) {
            const float u = (float)i / pieces;
            SkPoint p;
            if (!contours.getPosTan(u * length, &p, nullptr)) continue;
            pts.push_back(p);
            radius.push_back(std::max(0.01f, width / 2 * Taper(r, u)));
        }
        if (!pts.empty()) out.addPath(Band(pts, radius));
    } while (contours.nextContour());
    return out.detach();
}

namespace {

constexpr int kDabSide = 128;

sk_sp<SkImage> DabSprite(float hardness) {
    static std::mutex lock;
    static sk_sp<SkImage> made[21];
    const int k = std::clamp((int)std::lround(hardness * 20), 0, 20);
    const std::lock_guard<std::mutex> hold(lock);
    if (made[k]) return made[k];
    sk_sp<SkSurface> surface = SkSurfaces::Raster(SkImageInfo::MakeN32Premul(kDabSide, kDabSide));
    if (!surface) return nullptr;
    const float r = kDabSide / 2.0f, solid = std::min(k / 20.0f, 1 - 1.5f / r);
    std::vector<SkColor4f> colors;
    std::vector<float> at;
    for (int i = 0; i <= 24; i++) {
        const float u = solid + (1 - solid) * i / 24.0f, e = 1 - (float)i / 24;
        colors.push_back({1, 1, 1, e * e * (3 - 2 * e)});
        at.push_back(u);
    }
    colors.insert(colors.begin(), {1, 1, 1, 1});
    at.insert(at.begin(), 0);
    SkPaint paint;
    paint.setShader(SkShaders::RadialGradient({r, r}, r, SkGradient(SkGradient::Colors(colors, at, SkTileMode::kClamp), {})));
    surface->getCanvas()->clear(SK_ColorTRANSPARENT);
    surface->getCanvas()->drawPaint(paint);
    made[k] = surface->makeImageSnapshot()->withDefaultMipmaps();
    return made[k];
}

sk_sp<SkShader> Grain(float amount, float size, const sk_sp<SkImage>& texture) {
    if (texture) {
        static const sk_sp<SkRuntimeEffect> paper = SkRuntimeEffect::MakeForShader(SkString(R"(
uniform shader paper;
uniform float amount;
half4 main(float2 xy) {
    return half4(mix(1.0, paper.eval(xy).a, amount));
})")).effect;
        if (!paper) return nullptr;
        SkRuntimeEffectBuilder builder(paper);
        builder.uniform("amount") = std::clamp(amount, 0.0f, 1.0f);
        const SkMatrix scale = SkMatrix::Scale(std::max(size, 0.05f), std::max(size, 0.05f));
        builder.child("paper") = texture->makeShader(SkTileMode::kRepeat, SkTileMode::kRepeat, SkSamplingOptions(SkFilterMode::kLinear, SkMipmapMode::kLinear), &scale);
        return builder.makeShader();
    }
    static const sk_sp<SkRuntimeEffect> effect = SkRuntimeEffect::MakeForShader(SkString(R"(
uniform float size;
uniform float amount;
float hash(float2 p) {
    p = fract(p * float2(0.1031, 0.1030));
    p += dot(p, p.yx + 33.33);
    return fract((p.x + p.y) * p.x);
}
float noise(float2 p) {
    float2 i = floor(p);
    float2 f = fract(p);
    float2 u = f * f * (3.0 - 2.0 * f);
    return mix(mix(hash(i), hash(i + float2(1, 0)), u.x), mix(hash(i + float2(0, 1)), hash(i + float2(1, 1)), u.x), u.y);
}
half4 main(float2 xy) {
    float2 p = xy / size;
    float n = 0.65 * noise(p) + 0.35 * noise(p * 2.7 + 13.1);
    return half4(mix(1.0, smoothstep(0.3, 0.7, n), amount));
})")).effect;
    if (!effect) return nullptr;
    SkRuntimeEffectBuilder builder(effect);
    builder.uniform("size") = std::max(size, 0.05f);
    builder.uniform("amount") = std::clamp(amount, 0.0f, 1.0f);
    return builder.makeShader();
}

void Dabs(SkCanvas* canvas, const FreehandStroke& s, const std::vector<SkPoint>& pts, const std::vector<float>& radius, const std::vector<float>& alpha) {
    const sk_sp<SkImage> sprite = s.tip ? s.tip : DabSprite(s.hardness);
    if (!sprite || pts.empty() || radius.size() != pts.size()) return;
    std::vector<SkRSXform> xforms;
    std::vector<SkRect> cells;
    std::vector<SkColor> colors;
    const float w = sprite->width(), h = sprite->height(), half = std::max(w, h) / 2.0f;
    const auto dab = [&](SkPoint p, float r, float a) {
        const float scale = std::max(r, 0.05f) / half;
        xforms.push_back(SkRSXform::Make(scale, 0, p.fX - w / 2 * scale, p.fY - h / 2 * scale));
        cells.push_back(SkRect::MakeWH(w, h));
        colors.push_back(SkColorSetA(SK_ColorWHITE, (U8CPU)std::lround(std::clamp(a, 0.0f, 1.0f) * 255)));
    };
    const auto alphaAt = [&](size_t i) { return i < alpha.size() ? alpha[i] : 1.0f; };
    dab(pts[0], radius[0], alphaAt(0));
    float carry = 0;
    for (size_t i = 0; i + 1 < pts.size() && xforms.size() < 200000; i++) {
        const float d = SkPoint::Distance(pts[i], pts[i + 1]);
        float done = 0;
        while (d > 0 && xforms.size() < 200000) {
            const float u = done / d, r = radius[i] + (radius[i + 1] - radius[i]) * u;
            const float step = std::max(s.spacing * 2 * r, 0.25f);
            if (carry + d - done < step) {
                carry += d - done;
                break;
            }
            done += std::max(step - carry, 0.0f);
            carry = 0;
            const float v = done / d;
            dab(pts[i] + (pts[i + 1] - pts[i]) * v, radius[i] + (radius[i + 1] - radius[i]) * v, alphaAt(i) + (alphaAt(i + 1) - alphaAt(i)) * v);
        }
    }
    canvas->drawAtlas(sprite.get(), xforms, cells, colors, SkBlendMode::kModulate, SkSamplingOptions(SkFilterMode::kLinear, SkMipmapMode::kLinear), nullptr, nullptr);
}

void PaintStroke(SkCanvas* canvas, const FreehandStroke& s, const SkPath& geometry, bool filled, const float c[4], float opacity,
                 const std::vector<SkPoint>& pts, const std::vector<float>& radius, const std::vector<float>& alpha) {
    const bool brushed = s.brushed && (s.tool == kPen || s.tool == kBrush);
    const bool dabbed = brushed && (s.spacing > 0 || s.tip) && !pts.empty();
    const bool grained = brushed && s.grain > 0;
    SkPaint paint;
    paint.setAntiAlias(true);
    if (s.tool == kEraser) paint.setBlendMode(SkBlendMode::kClear);
    else paint.setColor4f({c[1], c[2], c[3], std::clamp(c[0] * opacity * (brushed && !dabbed && !grained ? s.flow : 1.0f), 0.0f, 1.0f)});
    if (!filled) {
        paint.setStyle(SkPaint::kStroke_Style);
        paint.setStrokeWidth(s.width);
        paint.setStrokeCap(SkPaint::kRound_Cap);
        paint.setStrokeJoin(SkPaint::kRound_Join);
    }
    if (const float soft = Softness(s); soft > 0 && !dabbed) paint.setMaskFilter(SkMaskFilter::MakeBlur(kNormal_SkBlurStyle, soft));
    if (!dabbed && !grained) {
        canvas->drawPath(geometry, paint);
        return;
    }
    SkRect box = geometry.getBounds();
    const float reach = Softness(s) * 3 + (filled ? 0 : s.width / 2) + 1;
    box.outset(reach, reach);
    SkPaint layer;
    layer.setAlphaf(std::clamp(c[0] * opacity * (dabbed ? 1.0f : s.flow), 0.0f, 1.0f));
    if (dabbed) layer.setColorFilter(SkColorFilters::Blend(SkColor4f{c[1], c[2], c[3], 1}, nullptr, SkBlendMode::kSrcIn));
    canvas->saveLayer(&box, &layer);
    if (dabbed) {
        Dabs(canvas, s, pts, radius, alpha);
    } else {
        paint.setAlphaf(1);
        canvas->drawPath(geometry, paint);
    }
    if (sk_sp<SkShader> grain = grained ? Grain(s.grain, s.grainSize, s.texture) : nullptr) {
        SkPaint keep;
        keep.setShader(std::move(grain));
        keep.setBlendMode(SkBlendMode::kDstIn);
        canvas->drawRect(box, keep);
    }
    canvas->restore();
}

}

void DrawDrawing(SkCanvas* canvas, const Layer& layer, float opacity, float t) {
    const Anim* recolor = StrokeRecolor(layer);
    bool erases = false;
    for (const FreehandStroke& s : layer.strokes) erases |= s.tool == kEraser;
    if (erases) canvas->saveLayer(nullptr, nullptr);
    EachPiece(layer, t, [&](const FreehandStroke& s, const SkPath& geometry, bool filled, const std::vector<SkPoint>& pts,
                            const std::vector<float>& radius, const std::vector<float>& alpha) {
        const float c[4] = {recolor ? recolor->get(0, t, 1) : s.color[0], recolor ? recolor->get(1, t, 1) : s.color[1],
                            recolor ? recolor->get(2, t, 1) : s.color[2], recolor ? recolor->get(3, t, 1) : s.color[3]};
        PaintStroke(canvas, s, geometry, filled, c, opacity, pts, radius, alpha);
    });
    if (erases) canvas->restore();
}

void DrawPaint(SkCanvas* canvas, const Layer& layer) {
    for (const FreehandStroke& s : layer.paint) {
        if (!s.geometry.isEmpty()) PaintStroke(canvas, s, s.geometry, s.filled, s.color, 1, s.points, s.radius, s.alpha);
    }
}

bool BrushMasked(const Layer& layer) { return layer.brushMask.on && (layer.brushMask.invert || !layer.brushMask.strokes.empty()); }

bool BrushMaskHides(const Layer& layer, SkPoint local) {
    bool covered = false;
    for (auto it = layer.brushMask.strokes.rbegin(); it != layer.brushMask.strokes.rend(); ++it) {
        if (it->geometry.isEmpty() || !(it->filled ? it->geometry : StrokedOutline(*it)).contains(local.fX, local.fY)) continue;
        covered = it->tool != kEraser && it->color[0] > 0;
        break;
    }
    return covered != layer.brushMask.invert;
}

void DrawBrushMask(SkCanvas* canvas, const Layer& layer) {
    SkPaint cut;
    cut.setBlendMode(layer.brushMask.invert ? SkBlendMode::kDstIn : SkBlendMode::kDstOut);
    canvas->saveLayer(nullptr, &cut);
    for (const FreehandStroke& s : layer.brushMask.strokes) {
        const float white[4] = {s.color[0], 1, 1, 1};
        if (!s.geometry.isEmpty()) PaintStroke(canvas, s, s.geometry, s.filled, white, 1, s.points, s.radius, s.alpha);
    }
    canvas->restore();
}

SkPath DrawingBounds(const Layer& layer) {
    SkRect all = SkRect::MakeEmpty();
    bool any = false;
    for (const FreehandStroke& s : layer.strokes) {
        if (s.tool == kEraser || s.geometry.isEmpty()) continue;
        SkRect r = s.geometry.getBounds();
        if (!s.filled) r.outset(s.width / 2, s.width / 2);
        r.outset(Softness(s) * 3, Softness(s) * 3);
        if (any) all.join(r); else all = r;
        any = true;
    }
    return any ? SkPath::Rect(all) : SkPath();
}

SkPath DrawingStrokes(const Layer& layer) {
    SkPathBuilder b;
    for (const FreehandStroke& s : layer.strokes) {
        if (s.tool != kEraser && s.points.size() > 1) b.addPolygon({s.points.data(), s.points.size()}, s.tool == kFill);
    }
    return b.detach();
}

bool DrawingContains(const Layer& layer, SkPoint local) {
    for (auto it = layer.strokes.rbegin(); it != layer.strokes.rend(); ++it) {
        if (it->geometry.isEmpty() || (it->tool != kEraser && it->color[0] <= 0)) continue;
        if ((it->filled ? it->geometry : StrokedOutline(*it)).contains(local.fX, local.fY)) return it->tool != kEraser;
    }
    return false;
}

std::vector<Piece> Pieces(const SkPath& path) {
    std::vector<Piece> out;
    auto quad = [&](SkPoint a, SkPoint q, SkPoint p) {
        out.push_back({SkPathVerb::kCubic, a + (q - a) * (2.0f / 3), p + (q - p) * (2.0f / 3), p});
    };
    SkPathIter it = path.iter();
    while (auto r = it.next()) {
        const auto& q = r->fPoints;
        switch (r->fVerb) {
            case SkPathVerb::kMove: out.push_back({SkPathVerb::kMove, {}, {}, q[0]}); break;
            case SkPathVerb::kLine: out.push_back({SkPathVerb::kLine, {}, {}, q[1]}); break;
            case SkPathVerb::kQuad: quad(q[0], q[1], q[2]); break;
            case SkPathVerb::kConic: {
                SkPoint qs[5];
                const int n = SkPath::ConvertConicToQuads(q[0], q[1], q[2], r->fConicWeight, qs, 1);
                for (int i = 0; i < n; i++) quad(qs[2 * i], qs[2 * i + 1], qs[2 * i + 2]);
                break;
            }
            case SkPathVerb::kCubic: out.push_back({SkPathVerb::kCubic, q[1], q[2], q[3]}); break;
            case SkPathVerb::kClose: out.push_back({SkPathVerb::kClose, {}, {}, {}}); break;
        }
    }
    return out;
}

namespace {

struct Knot {
    SkPoint p{}, in{}, out{};
    bool hasIn = false, hasOut = false;
};
struct Sub {
    std::vector<Knot> knots;
    bool closed = false;
};

std::vector<Sub> Knots(const SkPath& path) {
    std::vector<Sub> subs;
    Sub cur;
    auto finish = [&](bool closed) {
        auto& k = cur.knots;
        if (k.empty()) return;
        if (closed && k.size() > 2 && k.back().p == k.front().p && !k.back().hasOut) {
            const Knot last = k.back();
            k.pop_back();
            if (!k.front().hasIn && last.hasIn) {
                k.front().in = last.in;
                k.front().hasIn = true;
            }
        }
        cur.closed = closed;
        subs.push_back(std::move(cur));
        cur = Sub();
    };
    for (const Piece& s : Pieces(path)) {
        if (s.verb == SkPathVerb::kMove) finish(false);
        if (s.verb == SkPathVerb::kClose) { finish(true); continue; }
        Knot next;
        next.p = s.p;
        if (s.verb == SkPathVerb::kCubic && !cur.knots.empty()) {
            Knot& last = cur.knots.back();
            if (s.c1 != last.p) { last.out = s.c1; last.hasOut = true; }
            if (s.c2 != s.p) { next.in = s.c2; next.hasIn = true; }
        }
        cur.knots.push_back(next);
    }
    finish(false);
    return subs;
}

}

void DrawPointEdit(SkCanvas* canvas, const Layer& layer, const SkMatrix& toTarget, float px, int code, float t) {
    code -= kPointEdit;
    if (code & 8) return;
    const int selContour = (code >> 20) & 0x7f, selPoint = (code >> 4) & 0xffff, selHandle = code & 7;
    const SkColor accent = SkColorSetRGB(0xff, 0x8f, 0x66);
    SkPaint paint;
    paint.setAntiAlias(true);
    auto map = [&](SkPoint q) {
        const SkPoint3 h = toTarget.mapPointToHomogeneous(q);
        return h.fZ > 0 ? SkPoint{h.fX / h.fZ, h.fY / h.fZ} : SkPoint{NAN, NAN};
    };
    auto line = [&](SkPoint a, SkPoint b) {
        if (!a.isFinite() || !b.isFinite()) return;
        paint.setStyle(SkPaint::kStroke_Style);
        paint.setStrokeWidth(4.5f * px);
        paint.setColor(SK_ColorBLACK);
        canvas->drawLine(a, b, paint);
        paint.setStrokeWidth(2.2f * px);
        paint.setColor(SK_ColorWHITE);
        canvas->drawLine(a, b, paint);
        paint.setStyle(SkPaint::kFill_Style);
    };
    auto dot = [&](SkPoint at, float radius, SkColor fill) {
        if (!at.isFinite()) return;
        paint.setColor(SK_ColorBLACK);
        canvas->drawCircle(at, (radius + 3) * px, paint);
        paint.setColor(fill);
        canvas->drawCircle(at, radius * px, paint);
    };
    auto square = [&](SkPoint at, float half, SkColor fill) {
        if (!at.isFinite()) return;
        paint.setColor(SK_ColorBLACK);
        canvas->drawRect(SkRect::MakeXYWH(at.fX - (half + 2.5f) * px, at.fY - (half + 2.5f) * px, (half + 2.5f) * 2 * px, (half + 2.5f) * 2 * px), paint);
        paint.setColor(fill);
        canvas->drawRect(SkRect::MakeXYWH(at.fX - half * px, at.fY - half * px, half * 2 * px, half * 2 * px), paint);
    };
    paint.setStyle(SkPaint::kFill_Style);
    int contour = 0;
    for (const PathContour& c : layer.contours) {
        std::vector<Sub> subs;
        if (c.knots.empty()) {
            subs = Knots(c.path);
        } else {
            Sub sub;
            sub.closed = c.closed;
            for (const PathKnot& k : c.knots) {
                Knot knot;
                knot.p = {k.p.get(0, t, 0), k.p.get(1, t, 0)};
                if (k.hasIn) { knot.in = knot.p + SkPoint{k.in.get(0, t, 0), k.in.get(1, t, 0)}; knot.hasIn = true; }
                if (k.hasOut) { knot.out = knot.p + SkPoint{k.out.get(0, t, 0), k.out.get(1, t, 0)}; knot.hasOut = true; }
                sub.knots.push_back(knot);
            }
            subs.push_back(std::move(sub));
        }
        for (const Sub& sub : subs) {
            const int n = (int)sub.knots.size();
            for (int i = 0; i < n; i++) {
                const Knot& k = sub.knots[i];
                const bool chosen = contour == selContour && i == selPoint;
                const bool near = contour == selContour && n > 0 &&
                                  (abs(i - selPoint) <= 1 || (sub.closed && abs(i - selPoint) == n - 1));
                const SkPoint at = map(k.p);
                if (near) {
                    if (k.hasIn) {
                        const SkPoint h = map(k.in);
                        line(at, h);
                        square(h, 6.5f, chosen && selHandle == 0 ? accent : SK_ColorWHITE);
                    }
                    if (k.hasOut) {
                        const SkPoint h = map(k.out);
                        line(at, h);
                        square(h, 6.5f, chosen && selHandle == 2 ? accent : SK_ColorWHITE);
                    }
                }
                dot(at, chosen && selHandle == 1 ? 11.5f : 8.5f, chosen && selHandle == 1 ? accent : SK_ColorWHITE);
            }
            contour++;
        }
    }
}

std::string OutlineSvg(const SkPath& path) {
    CNumbers();
    auto num = [](float v) {
        char b[32];
        snprintf(b, sizeof b, "%.4f", v);
        std::string n = b;
        n.erase(n.find_last_not_of('0') + 1);
        if (n.back() == '.') n.pop_back();
        return n == "-0" ? std::string("0") : n;
    };
    auto pt = [&](SkPoint p) { return num(p.fX) + " " + num(p.fY); };
    std::string d;
    for (const Piece& s : Pieces(path)) {
        switch (s.verb) {
            case SkPathVerb::kMove: d += "M " + pt(s.p); break;
            case SkPathVerb::kCubic: d += "C " + pt(s.c1) + ", " + pt(s.c2) + ", " + pt(s.p); break;
            case SkPathVerb::kClose: d += "Z"; break;
            default: d += "L " + pt(s.p); break;
        }
    }
    return d;
}

}
