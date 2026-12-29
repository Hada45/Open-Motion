#include "scene.h"
#include "bones.h"
#include "expr.h"

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <set>
#include <string_view>
#include <unordered_map>

#include "include/core/SkCanvas.h"
#include "include/core/SkPaint.h"
#include "include/core/SkPathBuilder.h"
#include "include/gpu/ganesh/GrRecordingContext.h"
#if defined(SK_GRAPHITE)
#include "include/gpu/graphite/Recorder.h"
#endif
#include "include/pathops/SkPathOps.h"
#include "include/utils/SkParsePath.h"
#include "xml.h"
#include "text.h"
#include "drawing.h"
#include "numbers.h"

namespace am {

struct LinkContext {
    std::vector<Layer> layers;
    std::unordered_map<int64_t, size_t> ids;
};

namespace {
thread_local const LinkContext* gLinks = nullptr;
thread_local const Anim* gLinkStack[64];
thread_local int gLinkComponents[64];
thread_local int gLinkDepth = 0;
thread_local uint8_t gLinkSeen[256];
thread_local bool gLinkCycle = false;
thread_local int gLinkWork = 0;
thread_local int gLinkPlacement = 0;
thread_local int64_t gLinkPlacementOwner = 0;

bool PlacementLink(const Anim& anim) {
    if (gLinkPlacement == 0 || anim.linkRole == 18) return true;
    if (gLinkPlacement == 4) return anim.linkRole == 4 || anim.linkRole == 14;
    if (gLinkPlacement == 3) return anim.linkRole == 3 || anim.linkRole == 13;
    if (gLinkPlacement == 1 && anim.linkOwner == gLinkPlacementOwner) return anim.linkRole == 1 || anim.linkRole == 2 || anim.linkRole == 11;
    return true;
}

enum LinkSlot { kNoSlot, kLocation, kLocationX, kLocationY, kLocationZ, kScale, kRotation, kOpacity, kPivot, kTilt, kTiltX, kTiltY, kSkew, kEffectSlot };

int SlotOf(const std::string& kind, const std::string& property) {
    if (kind == "effect") return kEffectSlot;
    if (kind != "transform") return kNoSlot;
    static const std::pair<const char*, int> names[] = {
        {"location", kLocation}, {"locationX", kLocationX}, {"locationY", kLocationY}, {"locationZ", kLocationZ},
        {"scale", kScale}, {"rotation", kRotation}, {"opacity", kOpacity}, {"pivot", kPivot},
        {"tilt", kTilt}, {"tiltX", kTiltX}, {"tiltY", kTiltY}, {"skew", kSkew},
    };
    for (const auto& [name, slot] : names) if (property == name) return slot;
    return kNoSlot;
}

const Anim* LinkAnim(const Layer& l, const ValueLink& link) {
    switch (link.slot) {
        case kEffectSlot: {
            if (link.effect < 0 || link.effect >= (int)l.effects.size()) return nullptr;
            const Property* p = l.effects[link.effect].prop(link.property.c_str());
            return p ? &p->anim : nullptr;
        }
        case kLocation: return &l.location;
        case kLocationX: return &l.locationX;
        case kLocationY: return &l.locationY;
        case kLocationZ: return &l.locationZ;
        case kScale: return &l.scale;
        case kRotation: return &l.rotation;
        case kOpacity: return &l.opacity;
        case kPivot: return &l.pivot;
        case kTilt: return &l.tilt;
        case kTiltX: return &l.tiltX;
        case kTiltY: return &l.tiltY;
        case kSkew: return &l.skew;
        default: return nullptr;
    }
}

[[gnu::noinline]] bool LinkedValue(const Anim& anim, int component, float t, float* value) {
    const LinkContext* context = anim.linkContext ? anim.linkContext.get() : gLinks;
    if (!context || !std::isfinite(t)) return false;
    const ValueLink* link = nullptr;
    for (const auto& l : anim.links) if (l.component == component) { link = &l; break; }
    if (!link) return false;
    if (gLinkDepth >= 64) { gLinkCycle = true; return false; }
    if (gLinkDepth == 0) gLinkWork = 0;
    if (++gLinkWork > 16384) { gLinkCycle = true; return false; }
    uint8_t& seen = gLinkSeen[((uintptr_t)&anim >> 3 ^ (uintptr_t)&anim >> 11 ^ (uintptr_t)component) & 255];
    if (seen) for (int n = 0; n < gLinkDepth; n++) {
        if (gLinkStack[n] == &anim && gLinkComponents[n] == component) { gLinkCycle = true; return false; }
    }
    const auto found = context->ids.find(link->layer);
    if (found == context->ids.end()) return false;
    const Layer& source = context->layers[found->second];
    const Anim* from = LinkAnim(source, *link);
    if (!from && (link->slot != kEffectSlot || link->effect < 0 || link->effect >= (int)source.effects.size())) return false;
    const bool root = gLinkDepth == 0;
    if (root) gLinkCycle = false;
    const LinkContext* previous = gLinks;
    const int placement = gLinkPlacement;
    const int64_t placementOwner = gLinkPlacementOwner;
    gLinkPlacement = 0;
    gLinks = context;
    gLinkStack[gLinkDepth] = &anim;
    gLinkComponents[gLinkDepth++] = component;
    seen++;
    const double time = anim.linkStart + (double)t * (anim.linkEnd - anim.linkStart) - link->delay * 1000.0;
    const float at = source.localTime(time);
    const int slot = link->slot;
    const float fallback = slot == kScale || slot == kOpacity ? 1 : link->fallback;
    const bool moves = slot == kLocation || slot == kScale || slot == kRotation;
    const bool path = moves && FollowsPath(source);
    const bool placed = moves && (source.parent || path);
    float v = from && !placed ? from->get(link->sourceComponent, at, fallback) : fallback;
    if (moves) {
        Placement p{};
        if (placed) {
            gLinkPlacement = path ? 0 : slot == kLocation ? 1 : slot == kScale ? 3 : 4;
            gLinkPlacementOwner = source.id;
            p = EffectivePlacement(context->layers, source, time);
            gLinkPlacement = 0;
        } else {
            p.scale = {1, 1};
            if (slot == kLocation) {
                if (source.effect("absent.randomdisplace")) {
                    p.location = {source.location.get(0, at, 0), source.location.get(1, at, 0)};
                    p.z = source.location.get(2, at, 0);
                }
                if (link->sourceComponent == 2) p.z = v;
                else if (link->sourceComponent == 1) p.location.fY = v;
                else p.location.fX = v;
            } else if (slot == kScale) {
                p.scale = {v, v};
            } else p.rotation = v;
            ApplyMotion(source, time, &p);
        }
        if (slot == kLocation) v = link->sourceComponent == 2 ? p.z : (link->sourceComponent == 1 ? p.location.fY : p.location.fX);
        if (slot == kScale) v = link->sourceComponent == 1 ? p.scale.fY : p.scale.fX;
        if (slot == kRotation) v = -p.rotation;
    } else if (slot == kOpacity) {
        v *= MotionOpacity(source, time);
    }
    --gLinkDepth;
    seen--;
    gLinks = previous;
    gLinkPlacement = placement;
    gLinkPlacementOwner = placementOwner;
    *value = (v * link->multiply + link->add) * (anim.linkRole == 4 ? -1.0f : 1.0f);
    return !gLinkCycle && std::isfinite(*value);
}
}

thread_local int gExprDepth = 0;

float Anim::get(int i, float t, float fallback) const {
    const float base = baseGet(i, t, fallback);
    if (expr.empty() || gExprDepth >= 8 || !std::isfinite(t)) return base;
    ExprContext ctx;
    ctx.t = t;
    ctx.durationSec = (linkEnd > linkStart) ? std::max(0.001f, static_cast<float>(linkEnd - linkStart) / 1000.0f) : 1.0f;
    ctx.baseValue = base;
    ctx.component = i;
    ctx.seed = linkOwner;
    ctx.keyCount = static_cast<int>(keys.size());
    if (!keys.empty()) {
        ctx.firstKeyT = keys.front().t;
        ctx.lastKeyT = keys.back().t;
        if (keys.size() >= 2) {
            for (const Keyframe& k : keys) {
                if (k.t <= t) ctx.prevKeyT = k.t;
                else break;
            }
        }
    }
    ctx.sampleAt = [&](float nt) { return baseGet(i, nt, fallback); };
    gExprDepth++;
    float out = base;
    const bool ok = EvalExpression(expr, ctx, &out);
    gExprDepth--;
    return ok && std::isfinite(out) ? out : base;
}

float Anim::baseGet(int i, float t, float fallback) const {
    float linked;
    if (!links.empty() && PlacementLink(*this) && LinkedValue(*this, i, t, &linked)) return linked;
    auto at = [&](const std::vector<float>& v) { return i < (int)v.size() ? v[i] : fallback; };
    if (keys.empty()) return value.empty() ? fallback : at(value);
    if (!std::isfinite(t)) return at(keys.front().v);
    if (loopMode && keys.size() > 1) {
        const float start = keys.front().t;
        const float end = keys.back().t;
        const float span = end - start;
        if (span > 1e-6f && t >= start) {
            if (loopMode == 2) {
                const float cycle = 2 * span + loopPause;
                float phase = std::fmod(t - start, cycle);
                if (phase < 0) phase += cycle;
                if (phase < span) t = start + phase;
                else if (phase < span + loopPause) t = end;
                else if (phase < 2 * span + loopPause) t = start + (2 * span + loopPause - phase);
                else t = start;
            } else {
                const float cycle = span + loopPause;
                float phase = std::fmod(t - start, cycle);
                if (phase < 0) phase += cycle;
                t = phase < span ? start + phase : end;
            }
        }
    }
    if (hasLead && t < keys.front().t) {
        if (t <= lead.t) return at(lead.v);
        const float u = (t - lead.t) / (keys.front().t - lead.t);
        return at(lead.v) + (at(keys.front().v) - at(lead.v)) * u;
    }
    if (extend && keys.size() > 1 && ((t < keys.front().t && keys.front().t <= 0) || (t > keys.back().t && keys.back().t >= 1)) && ShutterAnyTime()) {
        const bool early = t < keys.front().t;
        const Keyframe& a = early ? keys[0] : keys[keys.size() - 2];
        const Keyframe& b = early ? keys[1] : keys.back();
        if (b.t > a.t && (b.easing.type == Easing::kLinear || b.easing.type == Easing::kCubicBezier)) {
            const float u = (t - a.t) / (b.t - a.t);
            return at(a.v) + (at(b.v) - at(a.v)) * (extend > 1 && early ? u * Ease(b.easing, 0.01f) / 0.01f : Ease(b.easing, u));
        }
    }
    if (t <= keys.front().t) return at(keys.front().v);
    if (t >= keys.back().t) return at(keys.back().v);
    auto next = std::upper_bound(keys.begin(), keys.end(), t,
                                 [](float time, const Keyframe& k) { return time < k.t; });
    const Keyframe& b = *next;
    const Keyframe& a = *(next - 1);
    const float u = Ease(b.easing, b.t > a.t ? (t - a.t) / (b.t - a.t) : 0.0f);
    return at(a.v) + (at(b.v) - at(a.v)) * u;
}

bool PropertyNumbers(const Layer& layer, int effect, const std::string& name, double timeMs, float values[3]) {
    ValueLink ref;
    ref.kind = effect < 0 ? "transform" : "effect";
    ref.effect = effect;
    ref.property = name;
    ref.slot = SlotOf(ref.kind, ref.property);
    const Anim* anim = LinkAnim(layer, ref);
    if (!anim) return false;
    const float t = layer.localTime(timeMs);
    for (int i = 0; i < 3; i++) values[i] = anim->get(i, t, name == "scale" || name == "opacity" ? 1 : 0);
    return true;
}

bool Anim::steady(float from, float to) const {
    if (!links.empty() || !expr.empty()) return false;
    if (loopMode && keys.size() > 1 && keys.back().t - keys.front().t > 1e-6f && to >= keys.front().t) return false;
    if (keys.empty()) return true;
    if (!std::isfinite(from) || !std::isfinite(to) || from > to) return false;
    const auto same = [](const std::vector<float>& a, const std::vector<float>& b) {
        return a.size() == b.size() && (a.empty() || std::memcmp(a.data(), b.data(), a.size() * sizeof(float)) == 0);
    };
    for (size_t k = 1; k < keys.size(); k++) {
        if (!(keys[k - 1].t <= keys[k].t)) return false;
    }
    size_t first = 0, last = keys.size() - 1;
    if (from > keys.front().t) {
        while (first + 1 < keys.size() && keys[first + 1].t <= from) first++;
    }
    if (to <= keys.front().t) last = 0;
    while (last > first && keys[last - 1].t > to) last--;
    for (size_t k = first + 1; k <= last; k++) {
        if (!same(keys[k].v, keys[first].v)) return false;
    }
    return !hasLead || from >= keys.front().t || same(lead.v, keys.front().v);
}

const Property* Layer::prop(const char* propName) const {
    for (const auto& p : props) {
        if (p.name == propName) return &p;
    }
    return nullptr;
}

const LayerEffect* Layer::effect(const char* id) const {
    for (const auto& e : effects) {
        if (!e.hidden && e.id == id) return &e;
    }
    return nullptr;
}

const Property* LayerEffect::prop(const char* propName) const {
    for (const auto& p : props) {
        if (p.name == propName) return &p;
    }
    return nullptr;
}

float LayerEffect::value(const char* propName, float t, float fallback) const {
    const Property* p = this->prop(propName);
    return p ? p->anim.get(0, t, fallback) : fallback;
}

float Layer::value(const char* propName, int i, float t, float fallback) const {
    const Property* p = this->prop(propName);
    return p ? p->anim.get(i, t, fallback) : fallback;
}

const Layer* Scene::layer(int64_t id) const {
    for (const auto& l : layers) {
        if (l.id == id) return &l;
    }
    return nullptr;
}

namespace {

std::vector<float> ParseValue(const char* s) {
    std::vector<float> out;
    if (!s) return out;
    if (!strcmp(s, "true") || !strcmp(s, "false")) return {*s == 't' ? 1.0f : 0.0f};
    if (*s == '#') {
        const uint32_t argb = (uint32_t)strtoul(s + 1, nullptr, 16);
        for (int shift = 24; shift >= 0; shift -= 8) out.push_back(((argb >> shift) & 0xff) / 255.0f);
        return out;
    }
    while (*s) {
        char* end = nullptr;
        const float f = strtof(s, &end);
        if (end == s) break;
        out.push_back(f);
        s = end;
        while (*s == ',' || *s == ' ') s++;
    }
    return out;
}

Anim ParseAnim(const XmlNode* node) {
    Anim a;
    if (!node) return a;
    a.value = ParseValue(node->attr("value"));
    for (const auto& c : node->children) {
        if (c->name != "valueLink" || a.links.size() >= 3) continue;
        ValueLink link;
        auto number = [&](const char* key, float fallback) {
            const char* text = c->attr(key);
            const float v = text ? strtof(text, nullptr) : fallback;
            return std::isfinite(v) ? v : fallback;
        };
        const char* id = c->attr("layer");
        link.layer = id ? strtoll(id, nullptr, 10) : 0;
        link.component = (int)std::clamp(number("component", 0), 0.0f, 2.0f);
        link.sourceComponent = (int)std::clamp(number("sourceComponent", 0), 0.0f, 2.0f);
        link.effect = (int)std::clamp(number("effect", -1), -1.0f, 10000.0f);
        link.kind = c->attr("kind") ? c->attr("kind") : "transform";
        link.property = c->attr("property") ? c->attr("property") : "";
        link.slot = SlotOf(link.kind, link.property);
        link.multiply = std::clamp(number("multiply", 1), -100000.0f, 100000.0f);
        link.add = std::clamp(number("add", 0), -1000000.0f, 1000000.0f);
        link.delay = std::clamp(number("delay", 0), -3600.0f, 3600.0f);
        link.fallback = number("fallback", 0);
        a.links.push_back(std::move(link));
    }
    const char* loop = node->attr("loop");
    if (loop && std::strcmp(loop, "pingpong") == 0) a.loopMode = 2;
    else if (loop && std::strcmp(loop, "repeat") == 0) a.loopMode = 1;
    const char* loopPause = node->attr("loopPause");
    if (loopPause) {
        const float value = strtof(loopPause, nullptr);
        if (std::isfinite(value)) a.loopPause = std::clamp(value, 0.0f, 0.95f);
    }
    const char* exprAttr = node->attr("expr");
    if (exprAttr && *exprAttr) a.expr = exprAttr;
    for (const auto& c : node->children) {
        if (c->name != "kf") continue;
        const char* t = c->attr("t");
        const float time = t ? strtof(t, nullptr) : 0.0f;
        if (std::isfinite(time)) a.keys.push_back({time, ParseValue(c->attr("v")), ParseEasing(c->attr("e"))});
    }
    std::stable_sort(a.keys.begin(), a.keys.end(), [](const Keyframe& x, const Keyframe& y) { return x.t < y.t; });
    return a;
}

PathKnot ParseKnot(const XmlNode& n) {
    PathKnot k;
    k.p = ParseAnim(n.child("p"));
    if (const XmlNode* in = n.child("in")) { k.in = ParseAnim(in); k.hasIn = true; }
    if (const XmlNode* out = n.child("out")) { k.out = ParseAnim(out); k.hasOut = true; }
    return k;
}

SkPath KnotsPath(const PathContour& c, float t) {
    SkPathBuilder b;
    const int n = (int)c.knots.size();
    if (n == 0) return b.detach();
    auto at = [&](const PathKnot& k) { return SkPoint{k.p.get(0, t, 0), k.p.get(1, t, 0)}; };
    b.moveTo(at(c.knots[0]));
    for (int i = 0; i + 1 < n + (c.closed ? 1 : 0); i++) {
        const PathKnot& a = c.knots[i];
        const PathKnot& next = c.knots[(i + 1) % n];
        const SkPoint pa = at(a), pb = at(next);
        if (!a.hasOut && !next.hasIn) {
            b.lineTo(pb);
        } else {
            const SkPoint c1 = a.hasOut ? SkPoint{pa.fX + a.out.get(0, t, 0), pa.fY + a.out.get(1, t, 0)} : pa;
            const SkPoint c2 = next.hasIn ? SkPoint{pb.fX + next.in.get(0, t, 0), pb.fY + next.in.get(1, t, 0)} : pb;
            b.cubicTo(c1, c2, pb);
        }
    }
    if (c.closed) b.close();
    return b.detach();
}

bool Keyed(const PathKnot& k) { return !k.p.keys.empty() || !k.in.keys.empty() || !k.out.keys.empty(); }

SkPath Combine(const std::vector<PathContour>& contours, float t, bool rebuild) {
    SkPath result;
    SkPathBuilder open;
    bool first = true;
    for (const PathContour& c : contours) {
        SkPath part = rebuild && !c.knots.empty() ? KnotsPath(c, t) : c.path;
        if (c.evenOdd) part.setFillType(SkPathFillType::kEvenOdd);
        if (contours.size() > 1 && !part.isLastContourClosed()) {
            open.addPath(part);
        } else if (first) {
            result = part;
            first = false;
        } else if (auto combined = Op(result, part, c.exclude ? kXOR_SkPathOp : kUnion_SkPathOp)) {
            result = *combined;
        }
    }
    if (open.isEmpty()) return result;
    SkPathBuilder all(result);
    all.addPath(open.detach());
    return all.detach();
}

void ParseOutline(const XmlNode& path, Layer* layer) {
    const char* rule = path.attr("fillRule");
    const bool evenOdd = rule && !strcmp(rule, "evenodd");
    auto add = [&](const XmlNode& n) {
        PathContour c;
        c.evenOdd = evenOdd;
        const char* d = n.attr("d");
        const char* closed = n.attr("closed");
        const char* exclude = n.attr("exclude");
        c.exclude = exclude && !strcmp(exclude, "true");
        c.closed = closed && !strcmp(closed, "true");
        bool knotted = false;
        for (const auto& k : n.children) {
            if (k->name != "knot") continue;
            knotted = true;
            c.knots.push_back(ParseKnot(*k));
            layer->keyedPoints |= Keyed(c.knots.back());
        }
        if (knotted) {
            c.path = KnotsPath(c, 0);
        } else if (d) {
            auto contour = SkParsePath::FromSVGString(d);
            if (!contour) return;
            c.path = *contour;
        } else {
            return;
        }
        if (evenOdd) c.path.setFillType(SkPathFillType::kEvenOdd);
        layer->contours.push_back(std::move(c));
    };
    add(path);
    for (const auto& c : path.children) {
        if (c->name == "contour") add(*c);
    }
    layer->outline = Combine(layer->contours, 0, false);
}

void LeadIn(Anim* location, float frame) {
    const auto& k = location->keys;
    if (k.size() < 2 || !(k[0].t > 0 && k[0].t < frame) || !(k[1].t > k[0].t)) return;
    const float back = 0.75f * k[0].t / (k[1].t - k[0].t);
    location->lead = {0.0f, k[0].v, k[0].easing};
    for (size_t i = 0; i < k[0].v.size() && i < k[1].v.size(); ++i) location->lead.v[i] -= back * (k[1].v[i] - k[0].v[i]);
    location->hasLead = true;
}

int IntAttr(const XmlNode& n, const char* key, int fallback) {
    const char* v = n.attr(key);
    return v ? (int)std::clamp(std::strtoll(v, nullptr, 10), (long long)INT32_MIN, (long long)INT32_MAX) : fallback;
}

int FpsAttr(const XmlNode& n) {
    const char* v = n.attr("fps");
    if (!v || !*v) return 30;
    char* end = nullptr;
    const long long fps = strtoll(v, &end, 10);
    return *end == 0 && fps > 0 && fps <= INT32_MAX ? (int)fps : 30;
}

std::string StrAttr(const XmlNode& n, const char* key) {
    const char* v = n.attr(key);
    return v ? v : "";
}

}

Anim ParseAnimNode(const XmlNode* node) {
    CNumbers();
    return ParseAnim(node);
}

namespace {

void LinkAnims(Layer& l, const std::function<void(Anim&)>& visit) {
    int role = 1;
    for (Anim* a : {&l.location, &l.pivot, &l.scale, &l.rotation, &l.skew, &l.opacity, &l.tilt}) {
        a->linkRole = role++;
        a->linkOwner = l.id;
        visit(*a);
    }
    for (Anim* a : {&l.locationX, &l.locationY, &l.locationZ, &l.tiltX, &l.tiltY}) {
        a->linkOwner = l.id;
        visit(*a);
    }
    for (auto& p : l.props) {
        p.anim.linkOwner = l.id;
        visit(p.anim);
    }
    for (auto& e : l.effects) for (auto& p : e.props) {
        p.anim.linkRole = e.id == "absent.spin" || e.id == "absent.swing" ? 14 : e.id == "absent.pulsesize" ? 13 : e.id == "absent.timequant" ? 18 : 11;
        p.anim.linkOwner = l.id;
        visit(p.anim);
    }
    l.steps.linkRole = 18;
    l.steps.linkOwner = l.id;
    visit(l.steps);
}

void BindLinks(std::vector<Layer>& layers) {
    bool linked = false;
    for (auto& l : layers) {
        if (l.children) BindLinks(*l.children);
        LinkAnims(l, [&](Anim& a) {
            a.linkStart = l.startTime;
            a.linkEnd = l.endTime;
            linked |= !a.links.empty();
        });
    }
    if (!linked) return;
    auto context = std::make_shared<LinkContext>();
    context->layers = layers;
    for (auto& l : context->layers) LinkAnims(l, [](Anim& a) { a.linkContext.reset(); });
    for (size_t i = 0; i < layers.size(); i++) context->ids.emplace(layers[i].id, i);
    for (auto& l : layers) LinkAnims(l, [&](Anim& a) { if (!a.links.empty()) a.linkContext = context; });
}

bool ParseLayer(const XmlNode& n, int fps, Layer* out);

void ParseCamera(const XmlNode& n, Camera* c) {
    c->orthographic = StrAttr(n, "type") == "orthographic";
    c->fov = ParseAnim(n.child("fov"));
    c->lookAt = strtoll(StrAttr(n, "lookAt").c_str(), nullptr, 10);
    for (const auto& k : n.children) {
        const bool on = StrAttr(*k, "enabled") != "false";
        if (k->name == "focus-blur") {
            c->focusBlur = on;
            c->focusStrength = ParseAnim(k->child("strength"));
            c->focusDepth = ParseAnim(k->child("depth-of-field"));
            c->focusDistance = ParseAnim(k->child("distance"));
        } else if (k->name == "fog") {
            c->fog = on;
            c->fogColor = ParseAnim(k->child("color"));
            c->fogNear = ParseAnim(k->child("near-z"));
            c->fogFar = ParseAnim(k->child("far-z"));
        } else if (k->name == "orbit") {
            c->orbit = on;
            c->orbitTurns = StrAttr(*k, "turn") == "true";
            c->orbitPlace = ParseAnim(k->child("place"));
        }
    }
}

int FrameOf(long long ms, int fps) { return (int)(((ms + 1) * fps + 999) / 1000 - 1); }

void ParseGroup(const XmlNode& scene, int fps, Layer* group) {
    group->innerWidth = std::clamp(IntAttr(scene, "width", 1080), 1, 8192);
    group->innerHeight = std::clamp(IntAttr(scene, "height", 1080), 1, 8192);
    const char* bg = scene.attr("bgcolor");
    group->innerBackground = bg && *bg == '#' ? (uint32_t)strtoul(bg + 1, nullptr, 16) : 0;
    Retiming& r = group->retiming;
    r.length = IntAttr(scene, "totalTime", 0);
    r.fps = FpsAttr(scene);
    r.method = scene.attr("retime") ? scene.attr("retime") : "off";
    r.in = IntAttr(scene, "retimeIn", 0);
    r.out = IntAttr(scene, "retimeOut", 0);
    r.hostFps = fps;
    group->fixedPrecompose = StrAttr(scene, "precompose") == "fixedResolution";
    const int innerFps = FpsAttr(scene);
    r.marks.clear();
    for (const auto& n : scene.children)
        if (n->name == "bookmark") r.marks.push_back(FrameOf(IntAttr(*n, "t", 0), std::max(1, innerFps)));
    thread_local int depth = 0;
    if (depth >= 64) return;
    struct Nest {
        Nest() { depth++; }
        ~Nest() { depth--; }
    } nest;
    group->children = std::make_shared<std::vector<Layer>>();
    for (const auto& n : scene.children) {
        Layer l;
        if (ParseLayer(*n, innerFps, &l)) group->children->push_back(std::move(l));
    }
}

std::string OutlineMark(const char* d) {
    uint32_t h = 2166136261u;
    for (const unsigned char* c = reinterpret_cast<const unsigned char*>(d); *c; c++) h = (h ^ *c) * 16777619u;
    char out[9];
    snprintf(out, sizeof out, "%08x", h);
    return out;
}

bool ParseLayer(const XmlNode& node, int fps, Layer* out) {
    const XmlNode* n = &node;
    if (n->name != "shape" && n->name != "text" && n->name != "embedScene" && n->name != "nullobj" && n->name != "drawing" && n->name != "camera" &&
        n->name != "model" && n->name != "light") return false;
    Layer& l = *out;
    l.kind = n->name;
    if (l.kind == "light") {
        l.lightType = StrAttr(*n, "type");
        l.castsShadows = StrAttr(*n, "shadows") == "true";
    }
    if (l.kind == "text") l.text = ParseText(*n);
    if (l.kind == "embedScene") {
        if (const XmlNode* inner = n->child("scene")) ParseGroup(*inner, fps, &l);
        const float fallbackSpeed = n->attr("speed") ? strtof(n->attr("speed"), nullptr) : 1;
        const float speed = ParseAnim(n->child("speedMap")).get(0, 0, fallbackSpeed);
        if (speed > 0 && std::isfinite(speed)) l.retiming.speed = speed;
        l.retiming.cut = std::max(0, IntAttr(*n, "inTime", 0));
        l.retiming.clock = IntAttr(*n, "retimeLength", -1);
        l.frame = ParseAnim(n->child("frame"));
    }
    const char* id = n->attr("id");
    l.id = id ? strtoll(id, nullptr, 10) : 0;
    const char* noise = n->attr("noiseId");
    l.noiseId = noise ? strtoll(noise, nullptr, 10) : 0;
    l.label = StrAttr(*n, "label");
    l.shape = StrAttr(*n, "s");
    l.outlineShape = StrAttr(*n, "outlineShape");
    l.fillType = StrAttr(*n, "fillType");
    l.mediaUri = StrAttr(*n, "fillImage");
    if (l.mediaUri.empty()) l.mediaUri = StrAttr(*n, "fillVideo");
    if (l.kind == "model") {
        l.mediaUri = std::string(StrAttr(*n, "look") == "real" ? "real:" : "") + (StrAttr(*n, "pose") == "skin" ? "skin:" : "") + StrAttr(*n, "src");
        std::string looks;
        for (const auto& c : n->children) {
            if (c->name != "material") continue;
            const char* index = c->attr("index");
            const char* picture = c->attr("picture");
            const char* tint = c->attr("tint");
            if (index && picture) looks += (looks.empty() ? "" : "\x1d") + std::string(index) + "\x1f" + picture;
            if (index && tint && *tint == '#') l.tints.emplace_back(atoi(index), (uint32_t)strtoul(tint + 1, nullptr, 16));
        }
        if (!looks.empty()) l.mediaUri += "\x1e" + looks;
    }
    l.video = l.fillType == "media" && StrAttr(*n, "fillImage").empty() && !l.mediaUri.empty();
    l.mediaFillMode = StrAttr(*n, "mediaFillMode");
    if (const auto crop = ParseValue(n->attr("mediaCrop")); crop.size() == 4) {
        const float left = std::clamp(crop[0], 0.0f, 0.999f);
        const float top = std::clamp(crop[1], 0.0f, 0.999f);
        const float right = std::clamp(crop[2], left + 0.001f, 1.0f);
        const float bottom = std::clamp(crop[3], top + 0.001f, 1.0f);
        if (std::isfinite(left) && std::isfinite(top) && std::isfinite(right) && std::isfinite(bottom)) {
            l.mediaCrop = {left, top, right, bottom};
        }
    }
    l.startTime = IntAttr(*n, "startTime", 0);
    l.endTime = std::max(l.startTime, IntAttr(*n, "endTime", 0));
    l.retiming.hostFps = fps;
    l.hidden = StrAttr(*n, "hidden") == "true";
    l.force3d = StrAttr(*n, "threeD") == "true";
    l.mixPieces = StrAttr(*n, "mixPieces") != "false";
    if (const XmlNode* t = n->child("transform")) {
        l.location = ParseAnim(t->child("location"));
        if (l.endTime > l.startTime) LeadIn(&l.location, 1000.0f / fps / (l.endTime - l.startTime));
        auto parseLocAxis = [&](const char* name, Anim* out, bool* flag) {
            if (const XmlNode* c = t->child(name)) {
                *flag = true;
                *out = ParseAnim(c);
                out->extend = true;
                if (l.endTime > l.startTime) LeadIn(out, 1000.0f / fps / (l.endTime - l.startTime));
            }
        };
        parseLocAxis("locationX", &l.locationX, &l.hasLocationX);
        parseLocAxis("locationY", &l.locationY, &l.hasLocationY);
        parseLocAxis("locationZ", &l.locationZ, &l.hasLocationZ);
        l.pivot = ParseAnim(t->child("pivot"));
        l.scale = ParseAnim(t->child("scale"));
        l.rotation = ParseAnim(t->child("rotation"));
        l.location.extend = l.scale.extend = l.rotation.extend = 1;
        l.tilt = ParseAnim(t->child("tilt"));
        if (const XmlNode* c = t->child("tiltX")) {
            l.hasTiltX = true;
            l.tiltX = ParseAnim(c);
        }
        if (const XmlNode* c = t->child("tiltY")) {
            l.hasTiltY = true;
            l.tiltY = ParseAnim(c);
        }
        l.skew = ParseAnim(t->child("skew"));
        l.opacity = ParseAnim(t->child("opacity"));
    }
    l.fillColor = ParseAnim(n->child("fillColor"));
    if (l.kind == "camera") ParseCamera(*n, &l.camera);
    if (const XmlNode* path = n->child("path")) {
        ParseOutline(*path, &l);
        const char* d = path->attr("d");
        l.outlineEdited = !l.outlineShape.empty() && (!d || StrAttr(*n, "outlineMark") != OutlineMark(d));
    }
    if (l.kind == "drawing") ParseStrokes(*n, &l);
    ParsePaint(*n, &l);
    if (const XmlNode* stroke = n->child("path-stroke")) {
        l.stroke.present = true;
        l.stroke.direction = StrAttr(*stroke, "direction");
        const char* endSize = stroke->attr("end-size");
        l.stroke.endSize = endSize ? strtof(endSize, nullptr) : 1.0f;
        l.stroke.color = ParseAnim(stroke->child("color"));
        l.stroke.size = ParseAnim(stroke->child("size"));
    }
    for (const auto& c : n->children) {
        if (c->name == "effect") {
            LayerEffect effect;
            effect.id = StrAttr(*c, "id");
            effect.hidden = StrAttr(*c, "hidden") == "true";
            effect.locallyApplied = StrAttr(*c, "locallyApplied") == "true";
            effect.toChildren = StrAttr(*c, "applyToChildren") == "true";
            for (const auto& p : c->children) if (p->name == "property") {
                std::string text = StrAttr(*p, "value");
                if (!p->attr("value")) {
                    const auto key = std::find_if(p->children.begin(), p->children.end(), [](const auto& k) { return k->name == "kf" && k->attr("v"); });
                    if (key != p->children.end()) text = (*key)->attr("v");
                }
                effect.props.push_back({StrAttr(*p, "name"), StrAttr(*p, "type"), ParseAnim(p.get()), std::move(text)});
            }
            for (const auto& p : c->children) if (p->name == "facepath") {
                Property path{"facepath", "path", {}, ""};
                const std::vector<float> v = ParseValue(p->attr("path"));
                for (size_t i = 0; i + 3 < v.size(); i += 4) {
                    if (std::isfinite(v[i]) && std::isfinite(v[i + 1]) && std::isfinite(v[i + 2]) && v[i + 3] > 0) path.anim.keys.push_back({v[i], {v[i + 1], v[i + 2], v[i + 3]}, Easing{}});
                }
                std::stable_sort(path.anim.keys.begin(), path.anim.keys.end(), [](const Keyframe& x, const Keyframe& y) { return x.t < y.t; });
                Property base{"facebase", "path", {}, ""};
                base.anim.value = {strtof(StrAttr(*p, "size").c_str(), nullptr), (float)IntAttr(*p, "w", 0), (float)IntAttr(*p, "h", 0)};
                effect.props.push_back(std::move(path));
                effect.props.push_back(std::move(base));
                break;
            }
            for (const auto& p : c->children) if (p->name == "stabpath") {
                Property path{"stabpath", "path", {}, ""};
                const std::vector<float> v = ParseValue(p->attr("path"));
                for (size_t i = 0; i + 3 < v.size(); i += 4) {
                    if (std::isfinite(v[i]) && std::isfinite(v[i + 1]) && std::isfinite(v[i + 2]) && std::isfinite(v[i + 3])) path.anim.keys.push_back({v[i], {v[i + 1], v[i + 2], v[i + 3]}, Easing{}});
                }
                std::stable_sort(path.anim.keys.begin(), path.anim.keys.end(), [](const Keyframe& x, const Keyframe& y) { return x.t < y.t; });
                Property zoom{"stabzoom", "path", {}, ""};
                zoom.anim.value = {strtof(StrAttr(*p, "zoom").c_str(), nullptr)};
                effect.props.push_back(std::move(path));
                effect.props.push_back(std::move(zoom));
                break;
            }
            if (effect.id == "absent.spritecontroller" && !effect.hidden && !l.sprite) {
                auto sc = std::make_shared<SpriteController>();
                const auto setting = [&](const char* name) -> const std::string* {
                    for (const Property& p : effect.props) if (p.name == name) return &p.text;
                    return nullptr;
                };
                const auto number = [&](const char* name, float fallback) {
                    const std::string* text = setting(name);
                    const float v = text ? strtof(text->c_str(), nullptr) : fallback;
                    return std::isfinite(v) ? v : fallback;
                };
                const long directions = std::lround(std::clamp(number("directions", 0), -8.0f, 8.0f));
                sc->mode = directions == 1 ? "auto2" : directions == 2 ? "manual" : "auto4";
                sc->idleMode = std::lround(std::clamp(number("stopped", 0), -8.0f, 8.0f)) == 1 ? "idle" : "lastDir";
                sc->threshold = std::max(0.0f, number("moveFrom", 20));
                const std::string* pixels = setting("pixelArt");
                sc->pixelArt = !pixels || *pixels != "false";
                for (const auto& s : c->children) {
                    if (s->name != "spriteState") continue;
                    SpriteState st;
                    st.id = StrAttr(*s, "id");
                    st.name = StrAttr(*s, "name");
                    st.trigger = StrAttr(*s, "trigger");
                    if (const char* f = s->attr("fps")) {
                        const float v = strtof(f, nullptr);
                        if (std::isfinite(v) && v > 0.0f) st.fps = std::clamp(v, 0.25f, 120.0f);
                    }
                    st.loop = StrAttr(*s, "loop") != "false";
                    st.flipX = StrAttr(*s, "flipX") == "true";
                    for (const auto& fr : s->children) {
                        if (fr->name != "spriteFrame") continue;
                        SpriteFrame frame;
                        frame.uri = StrAttr(*fr, "uri");
                        if (frame.uri.empty()) continue;
                        if (const auto crop = ParseValue(fr->attr("crop")); crop.size() == 4) {
                            const float left = std::clamp(crop[0], 0.0f, 0.999f);
                            const float top = std::clamp(crop[1], 0.0f, 0.999f);
                            const float right = std::clamp(crop[2], left + 0.001f, 1.0f);
                            const float bottom = std::clamp(crop[3], top + 0.001f, 1.0f);
                            if (std::isfinite(left) && std::isfinite(top) && std::isfinite(right) && std::isfinite(bottom)) {
                                frame.crop = {left, top, right, bottom};
                                frame.hasCrop = true;
                            }
                        }
                        st.frames.push_back(std::move(frame));
                    }
                    sc->states.push_back(std::move(st));
                }
                if (!sc->states.empty()) l.sprite = std::move(sc);
            }
            if (effect.id == bones::kId) effect.live = std::make_shared<const bool>(true);
            l.effects.push_back(std::move(effect));
        }
        if (c->name != "property") continue;
        l.props.push_back({StrAttr(*c, "name"), StrAttr(*c, "type"), ParseAnim(c.get())});
    }
    if (l.kind == "model" && l.value("model.dynamics", 0, 0, 0) > 0.5f) {
        const auto setting = [&](const char* name, float fallback, float low, float high) {
            const float value = l.value(name, 0, 0, fallback);
            return std::isfinite(value) ? std::clamp(value, low, high) : fallback;
        };
        l.liveBones = std::make_shared<const LiveBoneDynamics>(LiveBoneDynamics{
            setting("model.dynamics.stiffness", 80.f, 5.f, 300.f),
            setting("model.dynamics.damping", 8.f, 1.f, 40.f),
            setting("model.dynamics.delay", 80.f, 0.f, 500.f),
        });
    }
    ParseSteps(&l);
    ParseStyle(*n, &l);
    return true;
}

}

static void MarkAlight(std::vector<Layer>* layers) {
    for (Layer& l : *layers) {
        l.alight = true;
        l.follows = std::any_of(layers->begin(), layers->end(), [&](const Layer& o) { return !o.hidden && o.endTime + 1 == l.startTime; });
        for (Anim* anim : {&l.location, &l.scale, &l.rotation}) anim->extend = l.kind == "nullobj" ? 0 : 2;
        if (l.text) AlightText(*l.text, std::any_of(l.effects.begin(), l.effects.end(), [](const LayerEffect& e) { return !e.hidden && e.id == "absent.texttransform"; }));
        if (l.children) MarkAlight(l.children.get());
    }
}

static void ReadSceneChild(const XmlNode& node, Scene& scene) {
    if (node.name == "media") {
        scene.mediaOrientation[StrAttr(node, "uri")] = IntAttr(node, "orientation", 0);
    } else if (node.name == "bookmark") {
        scene.beats.push_back(IntAttr(node, "t", 0) / 1000.0);
    } else {
        Layer layer;
        if (ParseLayer(node, scene.fps, &layer)) scene.layers.push_back(std::move(layer));
    }
}

static bool SetSceneRoot(const XmlNode& root, Scene& scene, std::string* error) {
    if (root.name != "scene") {
        if (error) *error = "root element is <" + root.name + ">, expected <scene>";
        return false;
    }
    scene.width = IntAttr(root, "width", 0);
    scene.height = IntAttr(root, "height", 0);
    scene.fps = FpsAttr(root);
    scene.totalTime = IntAttr(root, "totalTime", 0);
    scene.depthOrder = StrAttr(root, "depthOrder") == "true";
    scene.pieceOrder = StrAttr(root, "depthSort") == "piece";
    const char* bg = root.attr("bgcolor");
    scene.bgColor = bg && *bg == '#' ? (uint32_t)strtoul(bg + 1, nullptr, 16) : 0;
    if (scene.width > 0 && scene.height > 0) return true;
    if (error) *error = "scene has no size";
    return false;
}

static bool FinishScene(const XmlNode& root, Scene&& next, Scene* scene) {
    if (StrAttr(root, "alightImport") == "true") {
        MarkAlight(&next.layers);
        for (Layer& l : next.layers) l.leads = true;
    }
    BindLinks(next.layers);
    std::sort(next.beats.begin(), next.beats.end());
    next.beats.erase(std::unique(next.beats.begin(), next.beats.end()), next.beats.end());
    *scene = std::move(next);
    return true;
}

bool ParseScene(const std::string& xml, Scene* scene, std::string* error) {
    CNumbers();
    const auto root = ParseXml(xml, error);
    Scene next;
    if (!root || !SetSceneRoot(*root, next, error)) return false;
    for (const auto& child : root->children) ReadSceneChild(*child, next);
    return FinishScene(*root, std::move(next), scene);
}

static uint64_t SpanKey(std::string_view span) {
    uint64_t h = 0x9E3779B97F4A7C15ull ^ span.size();
    size_t i = 0;
    for (; i + 8 <= span.size(); i += 8) {
        uint64_t word;
        memcpy(&word, span.data() + i, 8);
        h = (h ^ word) * 0xff51afd7ed558ccdull;
        h ^= h >> 32;
    }
    uint64_t tail = 0;
    memcpy(&tail, span.data() + i, span.size() - i);
    h = (h ^ tail) * 0xc4ceb9fe1a85ec53ull;
    return h ^ (h >> 29);
}

bool ParseScene(const std::string& xml, Scene* scene, std::string* error, SceneKeys* keys) {
    static constexpr std::string_view kProlog = "<?xml version='1.0' encoding='UTF-8' ?>\n<";
    const std::string_view text(xml);
    const auto whole = [&] {
        if (keys) keys->layers.clear();
        return ParseScene(xml, scene, error);
    };
    if (!keys || text.substr(0, kProlog.size()) != kProlog) return whole();
    const size_t nameStart = kProlog.size();
    const size_t headEnd = text.find('>', nameStart);
    if (headEnd == std::string_view::npos || headEnd + 1 >= text.size() || text[headEnd - 1] == '/' || text[headEnd + 1] != '\n') return whole();
    const size_t nameEnd = std::min(text.find_first_of(" >", nameStart), headEnd);
    const std::string close = "</" + std::string(text.substr(nameStart, nameEnd - nameStart)) + ">\n";
    if (text.size() < headEnd + 2 + close.size() || text.substr(text.size() - close.size()) != close) return whole();
    const size_t bodyStart = headEnd + 2, bodyEnd = text.size() - close.size();
    std::vector<size_t> starts;
    for (size_t at = bodyStart; at < bodyEnd;) {
        if (text.compare(at, 3, "  <") == 0 && at + 3 < bodyEnd && text[at + 3] != '/') starts.push_back(at);
        const size_t eol = text.find('\n', at);
        if (eol == std::string_view::npos || eol >= bodyEnd) break;
        at = eol + 1;
    }
    if (starts.empty() || starts.front() != bodyStart) return whole();
    CNumbers();
    const auto root = ParseXml(std::string(text.substr(0, headEnd + 1)) + close, error);
    Scene next;
    if (!root || !SetSceneRoot(*root, next, error)) return false;
    if (StrAttr(*root, "alightImport") == "true") return whole();
    std::unordered_map<uint64_t, std::vector<size_t>> old;
    if (keys->fps == next.fps && keys->layers.size() == scene->layers.size()) {
        for (size_t i = 0; i < keys->layers.size(); i++) old[keys->layers[i]].push_back(i);
    }
    std::vector<std::pair<bool, size_t>> order;
    std::vector<Layer> fresh;
    std::vector<uint64_t> made;
    for (size_t i = 0; i < starts.size(); i++) {
        const std::string_view span = text.substr(starts[i], (i + 1 < starts.size() ? starts[i + 1] : bodyEnd) - starts[i]);
        const uint64_t key = SpanKey(span);
        const auto found = old.find(key);
        if (found != old.end() && !found->second.empty()) {
            order.emplace_back(true, found->second.back());
            found->second.pop_back();
            made.push_back(key);
            continue;
        }
        const auto node = ParseXml(std::string(span), error);
        if (!node) {
            if (error) error->clear();
            return whole();
        }
        ReadSceneChild(*node, next);
        if (next.layers.empty()) continue;
        order.emplace_back(false, fresh.size());
        fresh.push_back(std::move(next.layers.back()));
        next.layers.pop_back();
        made.push_back(key);
    }
    next.layers.reserve(order.size());
    for (const auto& [kept, index] : order) next.layers.push_back(std::move(kept ? scene->layers[index] : fresh[index]));
    keys->layers = std::move(made);
    keys->fps = next.fps;
    return FinishScene(*root, std::move(next), scene);
}

bool ParseScene(std::istream& source, Scene* scene, std::string* error) {
    CNumbers();
    Scene next;
    bool headerRead = false;
    bool valid = false;
    const auto root = ParseXml(source, error, [&](const XmlNode& header, const XmlNode& child) {
        if (!headerRead) {
            headerRead = true;
            valid = SetSceneRoot(header, next, error);
        }
        if (valid) ReadSceneChild(child, next);
    });
    if (!root || !(headerRead ? valid : SetSceneRoot(*root, next, error))) return false;
    return FinishScene(*root, std::move(next), scene);
}

const Layer* ActiveCamera(const std::vector<Layer>& layers, double timeMs) {
    const Layer* active = nullptr;
    const Layer* lowest = nullptr;
    for (const Layer& layer : layers) {
        if (layer.kind != "camera" || layer.hidden) continue;
        if (!lowest) lowest = &layer;
        if (layer.activeAt(timeMs)) active = &layer;
    }
    return active ? active : lowest;
}

static double PickedTime(const Retiming& r, float frame) {
    const double fps = r.fps > 0 ? r.fps : 30;
    const double count = std::floor(std::max(0, r.length) * fps / 1000 + 1e-9) + 1;
    const double f = std::isfinite(frame) ? std::floor(frame + 1e-4) : 0;
    return std::floor((2 * (f - count * std::floor(f / count)) + 1) * 500 / fps);
}

static double LabelFrame(const Layer& group, double at) {
    const Retiming& r = group.retiming;
    const double length = std::max(1, group.endTime - group.startTime);
    const std::vector<float>* held = &group.frame.value;
    double since = group.startTime;
    for (const Keyframe& key : group.frame.keys) {
        const double ms = group.startTime + key.t * length;
        if (held != &group.frame.value && ms > at) break;
        held = &key.v;
        since = ms;
    }
    if (held->size() < 2 || !((*held)[1] > 0.5f) || !std::isfinite((*held)[0])) return -1;
    const double fps = r.fps > 0 ? r.fps : 30;
    const int count = (int)std::floor(std::max(0, r.length) * fps / 1000 + 1e-9) + 1;
    const int from = std::clamp((int)std::floor((*held)[0] + 1e-4), 0, count - 1);
    int end = count;
    for (int mark : r.marks)
        if (mark > from) end = std::min(end, mark);
    const int played = (int)std::floor(std::max(0.0, at - since) * fps / 1000 + 1e-3);
    return from + ((*held)[1] < 1.5f ? played % (end - from) : std::min(played, end - from - 1));
}

double NestedTime(const Layer& group, double timeMs) {
    if (!group.frame.empty()) {
        const int fps = std::max(1, group.retiming.hostFps);
        const long long ms = (long long)std::floor(group.steppedMs(timeMs));
        const double at = (4.0 * (((ms + 1) * fps + 999) / 1000 - 1) + 3) * 250 / fps;
        if (const double label = LabelFrame(group, at); label >= 0) return PickedTime(group.retiming, (float)label);
        const float t = group.endTime > group.startTime ? (float)((at - group.startTime) / (group.endTime - group.startTime)) : 0.0f;
        return PickedTime(group.retiming, group.frame.get(0, t, 0));
    }
    double at = group.steppedMs(timeMs);
    if (group.leads) at = std::max(at, std::min(at + 500.0 / std::max(1, group.retiming.hostFps) - 1, group.endTime - 1.0));
    return RetimedTime(group.retiming, group.startTime, group.endTime, at);
}

namespace {

double ToLastFrameMiddle(double length, double fps) {
    if (!(fps > 0)) fps = 30;
    const double lastFrame = std::floor(length * fps / 1000 + 1e-9);
    return std::floor((2 * lastFrame + 1) * 500 / fps);
}

}

double RetimedTime(const Retiming& r, int startTime, int endTime, double at) {
    const double origin = (double)startTime - r.cut;
    const double local = at - origin;
    if (r.method == "off") return local * r.speed;
    const double sceneEnd = ToLastFrameMiddle(std::max(0, r.length), r.fps);
    if (r.method == "blank") return local < sceneEnd ? std::round(local) : -1;
    const double layerEnd = ToLastFrameMiddle(r.clock >= 0 ? r.clock : endTime - origin, r.hostFps);
    const double in = std::clamp((double)r.in, 0.0, sceneEnd);
    const double out = r.out > 0 ? std::clamp((double)r.out, in, sceneEnd) : sceneEnd;
    const double outroStart = layerEnd - (sceneEnd - out);
    double t;
    if (local >= outroStart) {
        t = out + (local - outroStart);
    } else if (local < in) {
        t = local;
    } else {
        const double into = local - in, room = outroStart - in, middle = out - in;
        if (r.method == "stretch") {
            t = in + into * middle / room;
        } else if (r.method == "loop") {
            t = in + (middle > 0 ? std::fmod(into, middle) : 0);
        } else if (r.method == "loop-stretch" && middle > 0) {
            const double each = room / std::max(1.0, std::round(room / middle));
            t = in + std::fmod(into, each) * middle / each;
        } else {
            t = in + std::min(into, middle);
        }
    }
    return std::round(t);
}

SkPath OutlineAt(const Layer& layer, float t) {
    return layer.keyedPoints ? Combine(layer.contours, t, true) : layer.outline;
}

SkMatrix LayerMatrix(const Layer& l, float t) {
    SkMatrix m = SkMatrix::Translate(l.locationAxis(0, t), l.locationAxis(1, t));
    m.preRotate(l.rotation.get(0, t, 0));
    m.preSkew(tanf(l.skew.get(0, t, 0)), tanf(l.skew.get(1, t, 0)));
    m.preScale(l.scale.get(0, t, 1), l.scale.get(1, t, 1));
    m.preTranslate(-l.pivot.get(0, t, 0), -l.pivot.get(1, t, 0));
    return m;
}

SkRect MediaSourceRect(const Layer& layer, int width, int height) {
    const float l = std::clamp(layer.mediaCrop.left, 0.0f, 1.0f);
    const float t = std::clamp(layer.mediaCrop.top, 0.0f, 1.0f);
    const float r = std::clamp(layer.mediaCrop.right, l, 1.0f);
    const float b = std::clamp(layer.mediaCrop.bottom, t, 1.0f);
    return SkRect::MakeLTRB(l * width, t * height, r * width, b * height);
}

SkRect MediaRect(const Layer& layer, const SkRect& bounds, float width, float height) {
    if (layer.mediaFillMode == "stretch") return bounds;
    const float w0 = std::max(width, 1e-3f), h0 = std::max(height, 1e-3f);
    const float sx = bounds.width() / w0, sy = bounds.height() / h0;
    const float scale = layer.mediaFillMode == "fit" ? std::min(sx, sy) : std::max(sx, sy);
    const float w = w0 * scale, h = h0 * scale;
    return SkRect::MakeXYWH(bounds.centerX() - w / 2, bounds.centerY() - h / 2, w, h);
}

static bool Steadied(const Layer& layer, float t, const SkRect& dst, SkMatrix* m) {
    if (!(t >= 0)) return false;
    for (const LayerEffect& e : layer.effects) {
        if (e.hidden || e.id != "absent.stabilizer") continue;
        const Property* path = e.prop("stabpath");
        const Property* zoom = e.prop("stabzoom");
        if (!path || path->anim.keys.empty() || !zoom || zoom->anim.value.empty()) return false;
        const float z = std::clamp(zoom->anim.value[0], 1.0f, 4.0f);
        const float w = dst.width();
        m->setTranslate(dst.centerX(), dst.centerY());
        m->preScale(z, z);
        m->preTranslate(path->anim.get(0, t, 0) * w, path->anim.get(1, t, 0) * w);
        m->preRotate(path->anim.get(2, t, 0));
        m->preTranslate(-dst.centerX(), -dst.centerY());
        return m->isFinite();
    }
    return false;
}

static int FindSpriteStateByTrigger(const SpriteController& sc, const std::string& trigger) {
    for (size_t i = 0; i < sc.states.size(); i++) {
        if (sc.states[i].trigger == trigger && !sc.states[i].frames.empty()) return (int)i;
    }
    return -1;
}

static int FindSpriteStateForDir(const SpriteController& sc, const std::string& dir, bool* autoFlip) {
    *autoFlip = false;
    int idx = FindSpriteStateByTrigger(sc, dir);
    if (idx >= 0) return idx;
    if (dir == "left") {
        idx = FindSpriteStateByTrigger(sc, "right");
        if (idx >= 0) { *autoFlip = true; return idx; }
    } else if (dir == "right") {
        idx = FindSpriteStateByTrigger(sc, "left");
        if (idx >= 0) { *autoFlip = true; return idx; }
    }
    return -1;
}

static int FindFallbackSpriteState(const SpriteController& sc) {
    int idx = FindSpriteStateByTrigger(sc, "idle");
    if (idx >= 0) return idx;
    idx = FindSpriteStateByTrigger(sc, "down");
    if (idx >= 0) return idx;
    for (size_t i = 0; i < sc.states.size(); i++) {
        if (!sc.states[i].frames.empty()) return (int)i;
    }
    return -1;
}

static SkPoint SpritePosAt(const std::vector<Layer>* siblings, const Layer& layer, double ms) {
    const Layer* src = layer.placed && layer.sight.layer ? layer.sight.layer : &layer;
    const std::vector<Layer>* list = layer.placed && layer.sight.layers ? layer.sight.layers : siblings;
    if (list && !list->empty()) return EffectivePlacement(*list, *src, ms).location;
    const float u = src->localTime(ms);
    return {src->location.get(0, u, 0.0f), src->location.get(1, u, 0.0f)};
}

static SkVector SpriteVelocityAt(const std::vector<Layer>* siblings, const Layer& layer, double ms) {
    const double span = std::max(1.0, (double)(layer.endTime - layer.startTime));
    const double eps = std::min(4.0, span * 0.25);
    const double t0 = std::max((double)layer.startTime, ms - eps * 0.5);
    const double t1 = std::min((double)layer.endTime, ms + eps * 0.5);
    if (t1 - t0 < 0.1) return {0.0f, 0.0f};
    const SkPoint p0 = SpritePosAt(siblings, layer, t0);
    const SkPoint p1 = SpritePosAt(siblings, layer, t1);
    const double dt = (t1 - t0) / 1000.0;
    return {(float)((p1.fX - p0.fX) / dt), (float)((p1.fY - p0.fY) / dt)};
}

static std::string SpriteDirOf(SkVector v, const SpriteController& sc) {
    const float speed = std::hypot(v.fX, v.fY);
    if (!std::isfinite(speed) || speed < sc.threshold) return {};
    if (sc.mode == "auto2") {
        if (std::fabs(v.fY) > std::fabs(v.fX) * 1.25f) {
            if (v.fY < 0.0f && FindSpriteStateByTrigger(sc, "up") >= 0) return "up";
            if (v.fY > 0.0f && FindSpriteStateByTrigger(sc, "down") >= 0) return "down";
        }
        return v.fX < 0.0f ? "left" : "right";
    }
    if (std::fabs(v.fY) > std::fabs(v.fX) * 1.25f) return v.fY < 0.0f ? "up" : "down";
    return v.fX < 0.0f ? "left" : "right";
}

ResolvedSprite ResolveSprite(const std::vector<Layer>* siblings, const Layer& layer, double timeMs) {
    ResolvedSprite out;
    if (!layer.sprite || layer.sprite->states.empty()) return out;
    const SpriteController& sc = *layer.sprite;
    out.pixelArt = sc.pixelArt;
    int chosen = -1;
    bool autoFlip = false;
    bool holdFirst = false;
    double elapsedSec = 0.0;

    if (timeMs < 0.0) {
        chosen = FindFallbackSpriteState(sc);
        holdFirst = true;
    } else {
        int manual = 0;
        double manualStartMs = layer.startTime;
        if (const Property* p = layer.prop("spriteState")) {
            const float u = layer.localTime(timeMs);
            if (p->anim.keys.empty()) {
                const float mv = p->anim.get(0, u, 0.0f);
                manual = std::isfinite(mv) ? (int)std::lround(std::clamp(mv, -1000.0f, 1000.0f)) : 0;
                manualStartMs = layer.startTime;
            } else {
                const Keyframe* active = &p->anim.keys.front();
                for (const Keyframe& k : p->anim.keys) {
                    if (k.t <= u + 1e-5f) active = &k;
                    else break;
                }
                manual = active->v.empty() || !std::isfinite(active->v[0]) ? 0 : (int)std::lround(std::clamp(active->v[0], -1000.0f, 1000.0f));
                manualStartMs = layer.startTime + (double)active->t * (layer.endTime - layer.startTime);
            }
        }
        if (manual > 0 && manual <= (int)sc.states.size() && !sc.states[manual - 1].frames.empty()) {
            chosen = manual - 1;
            elapsedSec = std::max(0.0, (timeMs - manualStartMs) / 1000.0);
        } else if (sc.mode == "manual") {
            chosen = FindFallbackSpriteState(sc);
            elapsedSec = std::max(0.0, (timeMs - layer.startTime) / 1000.0);
        } else {
            const std::string curDir = SpriteDirOf(SpriteVelocityAt(siblings, layer, timeMs), sc);
            if (!curDir.empty()) {
                chosen = FindSpriteStateForDir(sc, curDir, &autoFlip);
                if (chosen < 0) chosen = FindFallbackSpriteState(sc);
                double runStart = layer.startTime;
                const double limit = std::max((double)layer.startTime, timeMs - 10000.0);
                double probe = timeMs - 40.0;
                bool foundEdge = false;
                while (probe >= limit) {
                    if (SpriteDirOf(SpriteVelocityAt(siblings, layer, probe), sc) != curDir) {
                        double lo = probe, hi = std::min(timeMs, probe + 40.0);
                        for (int b = 0; b < 6; b++) {
                            const double mid = (lo + hi) * 0.5;
                            if (SpriteDirOf(SpriteVelocityAt(siblings, layer, mid), sc) == curDir) hi = mid;
                            else lo = mid;
                        }
                        runStart = hi;
                        foundEdge = true;
                        break;
                    }
                    probe -= 40.0;
                }
                for (double coarse = limit - 400.0; !foundEdge && coarse >= layer.startTime; coarse -= 400.0) {
                    if (SpriteDirOf(SpriteVelocityAt(siblings, layer, coarse), sc) == curDir) continue;
                    double lo = coarse, hi = coarse + 400.0;
                    for (int b = 0; b < 9; b++) {
                        const double mid = (lo + hi) * 0.5;
                        if (SpriteDirOf(SpriteVelocityAt(siblings, layer, mid), sc) == curDir) hi = mid;
                        else lo = mid;
                    }
                    runStart = hi;
                    foundEdge = true;
                }
                if (!foundEdge) runStart = layer.startTime;
                elapsedSec = std::max(0.0, (timeMs - runStart) / 1000.0);
            } else {
                std::string lastDir;
                if (sc.idleMode == "lastDir") {
                    const double limit = std::max((double)layer.startTime, timeMs - 10000.0);
                    for (double probe = timeMs - 25.0; probe >= limit; probe -= 50.0) {
                        const std::string d = SpriteDirOf(SpriteVelocityAt(siblings, layer, probe), sc);
                        if (!d.empty()) { lastDir = d; break; }
                    }
                    if (lastDir.empty() && !layer.location.keys.empty() && layer.endTime > layer.startTime) {
                        const float curT = layer.localTime(timeMs);
                        for (int k = (int)layer.location.keys.size() - 1; k >= 1; k--) {
                            const float tA = layer.location.keys[k - 1].t;
                            const float tB = layer.location.keys[k].t;
                            if (tA >= curT) continue;
                            const double midMs = layer.startTime + (double)((tA + std::min(tB, curT)) * 0.5f) * (layer.endTime - layer.startTime);
                            const std::string d = SpriteDirOf(SpriteVelocityAt(siblings, layer, midMs), sc);
                            if (!d.empty()) { lastDir = d; break; }
                        }
                    }
                }
                if (!lastDir.empty()) {
                    const int dirIdle = FindSpriteStateByTrigger(sc, "idle_" + lastDir);
                    if (dirIdle >= 0) {
                        chosen = dirIdle;
                        elapsedSec = std::max(0.0, (timeMs - layer.startTime) / 1000.0);
                    } else {
                        chosen = FindSpriteStateForDir(sc, lastDir, &autoFlip);
                        holdFirst = true;
                    }
                }
                if (chosen < 0) {
                    chosen = FindFallbackSpriteState(sc);
                    if (chosen >= 0 && sc.states[chosen].trigger != "idle") holdFirst = true;
                    elapsedSec = std::max(0.0, (timeMs - layer.startTime) / 1000.0);
                }
            }
        }
    }

    if (chosen < 0 || chosen >= (int)sc.states.size() || sc.states[chosen].frames.empty()) return out;
    const SpriteState& st = sc.states[chosen];
    const int count = (int)st.frames.size();
    int frameIdx = 0;
    if (!holdFirst && count > 1) {
        const long long raw = (long long)std::floor(elapsedSec * (double)std::max(0.1f, st.fps));
        if (st.loop) frameIdx = (int)((raw % count + count) % count);
        else frameIdx = (int)std::clamp<long long>(raw, 0, count - 1);
    }
    const SpriteFrame& fr = st.frames[frameIdx];
    out.active = true;
    out.uri = fr.uri;
    out.crop = fr.crop;
    out.hasCrop = fr.hasCrop;
    out.flipX = st.flipX != autoFlip;
    out.stateIndex = chosen;
    out.frameIndex = frameIdx;
    return out;
}

static thread_local ShownMedia* gShownMedia = nullptr;

void SetShownMedia(ShownMedia* shown) { gShownMedia = shown; }

static thread_local float gShownScale = 1;

ShownScale::ShownScale(const SkMatrix& canvas) : before(gShownScale) {
    gShownScale *= canvas.hasPerspective() ? (float)INFINITY : std::max(1.0f, canvas.getMaxScale());
}
ShownScale::~ShownScale() { gShownScale = before; }

float LargestPicture(SkCanvas* canvas) {
    static thread_local float largest = 16384;
    if (const auto* context = canvas->recordingContext()) largest = (float)std::min(context->maxTextureSize(), context->maxRenderTargetSize());
#if defined(SK_GRAPHITE)
    else if (const auto* recorder = canvas->recorder()) largest = (float)recorder->maxTextureSize();
#endif
    return largest;
}

float LargestLayer(SkCanvas* canvas) { return LargestPicture(canvas) / gShownScale; }

void DrawMedia(SkCanvas* canvas, const Layer& layer, const SkPath& path, float opacity,
               const MediaPictures& pictures, float t, double timeMs) {
    const ResolvedSprite sprite = ResolveSprite(EffectSiblings(), layer, timeMs);
    const std::string& uri = sprite.active ? sprite.uri : layer.mediaUri;
    auto image = pictures(uri, layer.id);
    if (!image && sprite.active) image = pictures(layer.mediaUri, layer.id);
    if (!image) return;
    const SkRect bounds = path.getBounds();
    if (bounds.isEmpty()) return;
    SkRect src;
    if (sprite.active && sprite.hasCrop) {
        const float l = std::clamp(sprite.crop.left, 0.0f, 1.0f);
        const float tp = std::clamp(sprite.crop.top, 0.0f, 1.0f);
        const float r = std::clamp(sprite.crop.right, l, 1.0f);
        const float b = std::clamp(sprite.crop.bottom, tp, 1.0f);
        src = SkRect::MakeLTRB(l * image->width(), tp * image->height(), r * image->width(), b * image->height());
    } else if (sprite.active) {
        src = SkRect::MakeIWH(image->width(), image->height());
    } else {
        src = MediaSourceRect(layer, image->width(), image->height());
    }
    if (src.isEmpty()) return;
    const SkRect dst = MediaRect(layer, bounds, src.width(), src.height());
    SkMatrix steady;
    const bool steadied = Steadied(layer, t, dst, &steady);
    if (gShownMedia) {
        const SkMatrix matrix = canvas->getTotalMatrix();
        const float wide = matrix.hasPerspective() ? (float)INFINITY
            : gShownScale * matrix.getMaxScale() * (steadied ? steady.getMaxScale() : 1) * std::max(dst.width() / src.width(), dst.height() / src.height()) * image->width();
        float& widest = (*gShownMedia)[{uri, layer.id}];
        widest = std::max(widest, wide);
    }
    SkIRect box;
    if (auto part = PictureCut(uri, image.get(), &box)) {
        image = std::move(part);
        src.offset(-(float)box.left(), -(float)box.top());
    }
    const bool hard = (layer.alight && path.isRect(nullptr)) || (sprite.active && sprite.pixelArt);
    const SkSamplingOptions nearest(SkFilterMode::kNearest);
    SkPaint paint;
    paint.setAntiAlias(!hard);
    paint.setAlphaf(std::clamp(opacity, 0.0f, 1.0f));
    if (canvas->getTotalMatrix().hasPerspective()) {
        SkMatrix local = SkMatrix::RectToRect(src, dst);
        if (sprite.active && sprite.flipX) {
            SkMatrix flip = SkMatrix::Translate(dst.centerX(), 0.0f);
            flip.preScale(-1.0f, 1.0f);
            flip.preTranslate(-dst.centerX(), 0.0f);
            local.postConcat(flip);
        }
        if (steadied) local.postConcat(steady);
        const SkPath frame = SkPath::Rect(dst).makeTransform(steadied ? steady : SkMatrix::I());
        SkPath shape = path;
        if (!frame.conservativelyContainsRect(bounds) && !Op(path, frame, kIntersect_SkPathOp, &shape)) shape = path;
        paint.setShader(image->makeShader(SkTileMode::kClamp, SkTileMode::kClamp, sprite.active && sprite.pixelArt ? nearest : SkSamplingOptions(SkFilterMode::kLinear), &local));
        canvas->drawPath(shape, paint);
        return;
    }
    canvas->save();
    canvas->clipPath(path, !hard);
    if (steadied) canvas->concat(steady);
    if (sprite.active && sprite.flipX) {
        canvas->translate(dst.centerX(), 0.0f);
        canvas->scale(-1.0f, 1.0f);
        canvas->translate(-dst.centerX(), 0.0f);
    }
    const float density = canvas->getTotalMatrix().getMinScale() * dst.width() / std::max(src.width(), 1.0f);
    const bool minified = !layer.alight && density > 0 && density < 0.25f && (image->hasMipmaps() || !image->isTextureBacked());
    const SkSamplingOptions sampling = sprite.active && sprite.pixelArt
        ? nearest
        : (minified ? SkSamplingOptions(SkFilterMode::kLinear, SkMipmapMode::kLinear) : SkSamplingOptions(SkFilterMode::kLinear));
    canvas->drawImageRect(image, src, dst, sampling, &paint, SkCanvas::kStrict_SrcRectConstraint);
    canvas->restore();
}

static void ClipSceneToPixels(SkCanvas* canvas, float width, float height) {
    const SkRect area = SkRect::MakeWH(width, height);
    const SkMatrix matrix = canvas->getTotalMatrix();
    if (!matrix.isScaleTranslate()) {
        canvas->clipRect(area, true);
        return;
    }
    const SkIRect snapped = matrix.mapRect(area).round();
    if (snapped.isEmpty()) {
        canvas->clipRect(area, true);
        return;
    }
    canvas->resetMatrix();
    canvas->clipRect(SkRect::Make(snapped), false);
    canvas->setMatrix(matrix);
}

void DrawScene(SkCanvas* canvas, const Scene& scene, double timeMs, const MediaPictures& pictures,
               const LayerEffects* effects) {
    LargestLayer(canvas);
    canvas->save();
    ClipSceneToPixels(canvas, scene.width, scene.height);
    canvas->drawColor(scene.bgColor);
    SetLayerEffects(effects, &scene);
    DrawLayerList(canvas, scene, scene.layers, timeMs, pictures);
    SetLayerEffects(nullptr, nullptr);
    canvas->restore();
}

}
