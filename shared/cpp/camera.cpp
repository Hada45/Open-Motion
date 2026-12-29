#include <algorithm>
#include <cmath>
#include <numeric>

#include "include/core/SkMatrix.h"
#include "particular.h"
#include "scene.h"
#include "scenes3d.h"

namespace am {
namespace {

constexpr const char* kFocusBlurId = "absent.blur";
constexpr const char* kFocusBlurStrength = "strength";
constexpr const char* kFogId = "absent.solid";
constexpr const char* kFogColor = "color";
constexpr const char* kFogAmount = "amount";
constexpr const char* kMotionBlurId = "absent.motionblur";
constexpr const char* kMotionBlurTune = "tune";
constexpr const char* kSmearId = "absent.smear";
constexpr const char* kSmearAngle = "angle";
constexpr const char* kSmearLength = "length";

constexpr float kDefaultFov = 60;
constexpr float kNearest = 1;
constexpr float kFocusBlurPerDepth = 0.1f;
constexpr float kGentleTurn = 5;

thread_local bool gCameraView = true;
thread_local SpaceView gSpaceView;

float FocalLength(int width, int height, float fov) {
    const float half = std::clamp(fov, 0.1f, 179.9f) * 0.5f * 3.14159265f / 180;
    return std::max(width, height) / (2 * tanf(half));
}

struct View {
    SkPoint eye, middle;
    float eyeZ = 0, rotation = 0, focal = 1;
    bool orthographic = false;
    SkM44 tilt;
};

View DefaultView(int width, int height) {
    View v;
    v.middle = v.eye = {width / 2.0f, height / 2.0f};
    v.focal = FocalLength(width, height, kDefaultFov);
    v.eyeZ = -v.focal;
    return v;
}

View LayerView(const std::vector<Layer>& layers, const Layer& camera, int width, int height, double timeMs, bool depthOrder = false) {
    const Placement p = EffectivePlacement(layers, camera, timeMs);
    View v;
    v.middle = {width / 2.0f, height / 2.0f};
    v.eye = p.location;
    v.eyeZ = p.z;
    v.rotation = p.rotation;
    if (depthOrder || LookTarget(layers, camera)) v.tilt = p.tilt.transpose();
    v.focal = FocalLength(width, height, camera.camera.fov.get(0, camera.localTime(timeMs), kDefaultFov));
    v.orthographic = camera.camera.orthographic;
    return v;
}

View OrbitView(int width, int height, const SpaceView& sv) {
    View v;
    v.middle = {width / 2.0f, height / 2.0f};
    v.focal = FocalLength(width, height, kDefaultFov);
    const float r = 3.14159265f / 180;
    const float yaw = sv.yaw * r;
    const float pitch = std::clamp(sv.pitch, -85.0f, 85.0f) * r;
    const float radius = std::clamp(sv.distance, 0.15f, 12.0f) * v.focal;
    const float fx = -cosf(pitch) * sinf(yaw);
    const float fy = sinf(pitch);
    const float fz = cosf(pitch) * cosf(yaw);
    const float tx = v.middle.fX + sv.panX;
    const float ty = v.middle.fY + sv.panY;
    const float tz = sv.panZ;
    v.eye = {tx - radius * fx, ty - radius * fy};
    v.eyeZ = tz - radius * fz;
    v.rotation = 0;
    const SkM44 camTilt = SkM44::Rotate({0, 1, 0}, -yaw) * SkM44::Rotate({1, 0, 0}, -pitch);
    v.tilt = camTilt.transpose();
    return v;
}

View SightView(const Sight& s, double timeMs) {
    if (s.lamp) {
        View v;
        v.eye = {s.lamp->eye.x, s.lamp->eye.y};
        v.eyeZ = s.lamp->eye.z;
        v.middle = {s.width / 2.0f, s.height / 2.0f};
        v.focal = s.lamp->focal;
        v.orthographic = s.lamp->orthographic;
        v.tilt = s.lamp->turn;
        return v;
    }
    if (s.orbit) return OrbitView(s.width, s.height, gSpaceView);
    return s.camera ? LayerView(*s.layers, *s.camera, s.width, s.height, timeMs, s.depthOrder) : DefaultView(s.width, s.height);
}

struct Seen {
    SkPoint location;
    SkVector scale;
    float rotation, depth;
    bool visible;
};

Seen Look(const View& v, const Placement& p) {
    Seen s;
    SkV4 point{p.location.x() - v.eye.x(), p.location.y() - v.eye.y(), p.z - v.eyeZ, 0};
    if (v.tilt != SkM44()) {
        const SkVector rotated = SkMatrix::RotateDeg(-v.rotation).mapVector({point.x, point.y});
        point = v.tilt.map(rotated.x(), rotated.y(), point.z, 0);
    }
    s.depth = point.z;
    s.visible = s.depth >= kNearest;
    const float k = v.focal / (v.orthographic ? std::max(-v.eyeZ, kNearest) : std::max(s.depth, kNearest));
    s.location = v.middle + (v.tilt == SkM44() ? SkMatrix::RotateDeg(-v.rotation).mapVector(SkVector{point.x, point.y} * k) : SkVector{point.x * k, point.y * k});
    s.scale = {p.scale.fX * k, p.scale.fY * k};
    s.rotation = p.rotation - v.rotation;
    return s;
}

SkM44 Lens(const View& v) {
    const float mx = v.middle.fX, my = v.middle.fY, f = v.focal, c = std::max(-v.eyeZ, kNearest);
    return v.orthographic ? SkM44(f, 0, 0, mx * c, 0, f, 0, my * c, 0, 0, 1, 0, 0, 0, 0, c)
                          : SkM44(f, 0, mx, 0, 0, f, my, 0, 0, 0, 1, 0, 0, 0, 1, 0);
}

SkM44 World(const Placement& p) {
    return SkM44::Translate(p.location.fX, p.location.fY, p.z) * SkM44::Rotate({0, 0, 1}, p.rotation * 3.14159265f / 180) * p.tilt;
}

SkM44 Space(const View& v, const Placement& p) {
    const float r = 3.14159265f / 180;
    const SkM44 world = World(p);
    const SkM44 eye = v.tilt * SkM44::Rotate({0, 0, 1}, -v.rotation * r) * SkM44::Translate(-v.eye.fX, -v.eye.fY, -v.eyeZ);
    return Lens(v) * eye * world;
}

bool Solid(const Layer& l, const Placement& p) { return p.tilt != SkM44() || l.kind == "model"; }

bool HasComponent(const Anim& a, size_t component) {
    const auto nonzero = [component](const std::vector<float>& v) { return component < v.size() && v[component] != 0; };
    if (nonzero(a.value) || (a.hasLead && nonzero(a.lead.v))) return true;
    return std::any_of(a.keys.begin(), a.keys.end(), [&](const Keyframe& k) { return nonzero(k.v); });
}

bool Deep(const Layer& l, double timeMs) {
    return std::any_of(l.effects.begin(), l.effects.end(), [&](const LayerEffect& e) {
        return !e.hidden && ((ParticleEffect(e.id) && e.value("depth", l.localTime(timeMs), 0) >= 0.5f) || ParticularEffect(e.id) || e.id == "absent.scatter3d" || e.id == "absent.fracture3d" || scenes3d::IsEffect(e.id));
    });
}

std::pair<float, float> Depths(const View& v, const Layer& l, const Placement& p, double timeMs) {
    std::pair<float, float> span{INFINITY, -INFINITY};
    if (l.kind == "model" || v.orthographic) return span;
    const float t = l.localTime(timeMs);
    SkRect box = ShapePath(l, t).getBounds();
    if (box.isEmpty() || !box.isFinite()) return span;
    const float room = std::max(box.width(), box.height()) / 2;
    box.outset(room, room);
    SkMatrix local;
    local.setSkew(tanf(l.skew.get(0, t, 0)), tanf(l.skew.get(1, t, 0)));
    local.preScale(p.scale.fX, p.scale.fY);
    local.preTranslate(-p.pivot.fX, -p.pivot.fY);
    SkPoint corners[4];
    box.toQuad(corners);
    local.mapPoints({corners, 4});
    const float r = 3.14159265f / 180;
    const SkM44 cam = v.tilt * SkM44::Rotate({0, 0, 1}, -v.rotation * r) * SkM44::Translate(-v.eye.fX, -v.eye.fY, -v.eyeZ) *
        SkM44::Translate(p.location.fX, p.location.fY, p.z) * SkM44::Rotate({0, 0, 1}, p.rotation * r) * p.tilt;
    for (const SkPoint& c : corners) {
        const float z = cam.map(c.fX, c.fY, 0, 1).z;
        span = {std::min(span.first, z), std::max(span.second, z)};
    }
    return span;
}

bool Spatial(const Layer& l, const Placement& p, double timeMs) {
    const bool zAnim = l.hasLocationZ ? HasComponent(l.locationZ, 0) : HasComponent(l.location, 2);
    const bool txAnim = l.hasTiltX ? HasComponent(l.tiltX, 0) : HasComponent(l.tilt, 0);
    const bool tyAnim = l.hasTiltY ? HasComponent(l.tiltY, 0) : HasComponent(l.tilt, 1);
    if (l.force3d || p.z != 0 || Solid(l, p) || zAnim || txAnim || tyAnim) return true;
    return Deep(l, timeMs);
}

bool Idle(const Layer& l, double timeMs) { return l.kind == "camera" || l.kind == "nullobj" || l.kind == "light" || !l.activeAt(timeMs); }

LayerEffect Effect(const char* id, std::vector<std::pair<const char*, std::vector<float>>> values) {
    LayerEffect e;
    e.id = id;
    for (auto& [name, value] : values) {
        Property p;
        p.name = name;
        p.type = value.size() == 4 ? "color" : "float";
        p.anim.value = std::move(value);
        e.props.push_back(std::move(p));
    }
    return e;
}

float MotionBlurTune(const Layer& camera, float t) {
    for (const LayerEffect& e : camera.effects) {
        if (e.hidden || e.id != kMotionBlurId) continue;
        for (const Property& p : e.props) {
            if (p.name == kMotionBlurTune) return std::clamp(p.anim.get(0, t, 1), 0.0f, 4.0f);
        }
        return 1;
    }
    return 0;
}

void AddCameraEffects(const Layer& camera, double timeMs, float depth, SkPoint before, SkPoint now, Layer* seen) {
    const Camera& c = camera.camera;
    const float t = camera.localTime(timeMs);
    if (c.focusBlur) {
        const float strength = c.focusStrength.get(0, t, 0.5f), band = c.focusDepth.get(0, t, 100) / 2;
        const float outside = std::fabs(depth - c.focusDistance.get(0, t, 500)) - band;
        const float radius = strength * outside * kFocusBlurPerDepth;
        if (radius > 0) seen->effects.push_back(Effect(kFocusBlurId, {{kFocusBlurStrength, {radius}}}));
    }
    if (c.fog) {
        const float nearZ = c.fogNear.get(0, t, 0), farZ = c.fogFar.get(0, t, 500);
        const float amount = farZ > nearZ ? std::clamp((depth - nearZ) / (farZ - nearZ), 0.0f, 1.0f) : depth >= nearZ ? 1 : 0;
        if (amount > 0) {
            std::vector<float> color = {c.fogColor.get(0, t, 1), c.fogColor.get(1, t, 1), c.fogColor.get(2, t, 1), c.fogColor.get(3, t, 1)};
            seen->effects.push_back(Effect(kFogId, {{kFogColor, color}, {kFogAmount, {amount}}}));
        }
    }
    if (const float tune = MotionBlurTune(camera, t); tune > 0) {
        const SkVector moved = now - before;
        const float length = moved.length() * tune;
        if (length > 0) {
            const float angle = atan2f(moved.fY, moved.fX) * 180 / 3.14159265f;
            seen->effects.push_back(Effect(kSmearId, {{kSmearAngle, {angle}}, {kSmearLength, {length}}}));
        }
    }
}

}

SkMatrix PlaneMatrix(const std::vector<Layer>& layers, const Layer& layer, int width, int height, double timeMs, bool depthOrder) {
    const bool orbit = gSpaceView.enabled;
    const Layer* camera = !orbit && gCameraView && !layer.ignoresCamera ? ActiveCamera(layers, timeMs) : nullptr;
    const View v = orbit ? OrbitView(width, height, gSpaceView) : camera ? LayerView(layers, *camera, width, height, timeMs, depthOrder) : DefaultView(width, height);
    const Placement p = EffectivePlacement(layers, layer, timeMs);
    if (v.tilt != SkM44()) {
        Placement plane{};
        plane.z = p.z;
        const SkM44 m = Space(v, plane);
        const float x = p.location.x(), y = p.location.y();
        const float u = m.rc(0, 0) * x + m.rc(0, 1) * y + m.rc(0, 3), w = m.rc(3, 0) * x + m.rc(3, 1) * y + m.rc(3, 3);
        const float s = m.rc(1, 0) * x + m.rc(1, 1) * y + m.rc(1, 3);
        if (w > 0) {
            const float a = (m.rc(0, 0) * w - u * m.rc(3, 0)) / (w * w), b = (m.rc(0, 1) * w - u * m.rc(3, 1)) / (w * w);
            const float c = (m.rc(1, 0) * w - s * m.rc(3, 0)) / (w * w), d = (m.rc(1, 1) * w - s * m.rc(3, 1)) / (w * w);
            const SkMatrix local = SkMatrix::MakeAll(a, b, u / w - a * x - b * y, c, d, s / w - c * x - d * y, 0, 0, 1);
            if (local.isFinite() && local.invert(nullptr)) return local;
        }
    }
    const float depth = p.z - v.eyeZ;
    const float k = v.focal / (v.orthographic ? std::max(-v.eyeZ, kNearest) : std::max(depth, kNearest));
    return SkMatrix::Translate(v.middle.fX, v.middle.fY).preRotate(-v.rotation).preScale(k, k).preTranslate(-v.eye.fX, -v.eye.fY);
}

void SetCameraView(bool on) { gCameraView = on; }

void SetSpaceView(const SpaceView& view) { gSpaceView = view; }

bool CameraViewOn() { return gCameraView; }

bool SpaceViewOn() { return gSpaceView.enabled; }

bool SpaceViewMatrices(int width, int height, SkM44* eye, SkM44* lens) {
    if (!gSpaceView.enabled || width <= 0 || height <= 0) return false;
    const View v = OrbitView(width, height, gSpaceView);
    if (eye) *eye = v.tilt * SkM44::Translate(-v.eye.fX, -v.eye.fY, -v.eyeZ);
    if (lens) *lens = Lens(v);
    return true;
}

LightSet SceneLights(const std::vector<Layer>& layers, double timeMs) {
    LightSet result;
    for (const Layer& layer : layers) {
        if (layer.kind != "light" || layer.lightType == "photo" || !layer.activeAt(timeMs)) continue;
        if (result.count == (int)result.lights.size()) break;
        const Placement p = EffectivePlacement(layers, layer, timeMs);
        const float t = layer.localTime(timeMs);
        const SkM44 turn = SkM44::Rotate({0, 0, 1}, p.rotation * 3.14159265f / 180) * p.tilt;
        const SkV4 d = turn.map(0, 0, -1, 0);
        Light& light = result.lights[result.count++];
        light.type = layer.lightType == "ambient" ? 0 : layer.lightType == "point" ? 2 : 1;
        light.position = {p.location.x(), p.location.y(), p.z};
        light.direction = {d.x, d.y, d.z};
        light.color = {std::clamp(layer.value("color", 1, t, 1), 0.0f, 1.0f), std::clamp(layer.value("color", 2, t, 1), 0.0f, 1.0f), std::clamp(layer.value("color", 3, t, 1), 0.0f, 1.0f)};
        light.intensity = std::clamp(layer.value("intensity", 0, t, 1), 0.0f, 4.0f);
        light.falloff = std::clamp(layer.value("falloff", 0, t, 0), 0.0f, 100.0f);
        light.strength = std::clamp(layer.value("shadowStrength", 0, t, 0.6f), 0.0f, 1.0f);
        light.softness = std::clamp(layer.value("shadowSoftness", 0, t, 20), 0.0f, 500.0f);
        light.shadow = layer.castsShadows && light.type != 0 && light.strength > 0 && light.intensity > 0;
    }
    return result;
}

bool PhotoLight(const std::vector<Layer>& layers, double timeMs, PhotoLamp* lamp) {
    const auto l = std::find_if(layers.begin(), layers.end(), [&](const Layer& l) { return l.kind == "light" && l.lightType == "photo" && !l.mediaUri.empty() && !l.video && l.activeAt(timeMs); });
    if (l == layers.end()) return false;
    const Placement p = EffectivePlacement(layers, *l, timeMs);
    const float t = l->localTime(timeMs), r = 3.14159265f / 180;
    lamp->uri = l->mediaUri;
    lamp->id = l->id;
    lamp->gain = std::clamp(l->value("intensity", 0, t, 1), 0.0f, 4.0f);
    lamp->turn = SkM44::Rotate({0, 0, 1}, p.rotation * r) * p.tilt * SkM44::Rotate({0, 1, 0}, l->value("photoTurn", 0, t, 0) * r);
    return true;
}

SkV3 Illuminate(const LightSet& lights, SkV3 normal, SkV3 position) {
    SkV3 sum{0, 0, 0};
    const float length = normal.length();
    if (length > 0) normal = normal * (1 / length);
    for (int i = 0; i < lights.count; i++) {
        const Light& l = lights.lights[i];
        float amount = l.intensity;
        if (l.type != 0) {
            SkV3 direction = l.direction;
            if (l.type == 2) {
                direction = {l.position.x - position.x, l.position.y - position.y, l.position.z - position.z};
                const float distance = direction.length();
                if (distance > 0) direction = direction * (1 / distance);
                const float scaled = distance / 1000;
                amount /= 1 + l.falloff * scaled * scaled;
            }
            amount *= std::max(0.0f, normal.dot(direction));
        }
        sum.x += amount * l.color.x;
        sum.y += amount * l.color.y;
        sum.z += amount * l.color.z;
    }
    return sum;
}

bool ThrowsShadow(const Sight& s, const Layer& l, double timeMs) {
    if (Idle(l, timeMs) || l.kind == "audio" || l.ignoresCamera) return false;
    return s.orbit || (s.camera && LookTarget(*s.layers, *s.camera)) || Spatial(l, EffectivePlacement(*s.layers, l, timeMs), timeMs);
}

bool TakesShadow(const Layer& l, double timeMs) {
    return l.sight.layers && l.sight.layer && l.kind != "model" && !Deep(l, timeMs) && !FacesForward(l) && ThrowsShadow(l.sight, *l.sight.layer, timeMs);
}

bool AimLamp(const Light& light, SkV3 middle, float room, Lamp* lamp) {
    const bool point = light.type == 2;
    SkV3 way = point ? middle - light.position : light.direction * -1;
    const float far = way.length();
    if (!(far > (point ? 1 : 0))) return false;
    way = way * (1 / far);
    const SkV3 down = std::fabs(way.y) < 0.99f ? SkV3{0, 1, 0} : SkV3{0, 0, 1}, across = down.cross(way).normalize(), along = way.cross(across);
    lamp->turn = SkM44(across.x, across.y, across.z, 0, along.x, along.y, along.z, 0, way.x, way.y, way.z, 0, 0, 0, 0, 1);
    lamp->orthographic = !point;
    lamp->eye = point ? light.position : middle - way * room;
    lamp->focal = point ? far : std::max(-lamp->eye.z, kNearest);
    lamp->share = 1 / lamp->focal;
    return true;
}

SkM44 LampMatrix(const Lamp& lamp, int width, int height) {
    Sight s;
    s.lamp = &lamp;
    s.width = width;
    s.height = height;
    const View v = SightView(s, 0);
    return Lens(v) * v.tilt * SkM44::Translate(-v.eye.fX, -v.eye.fY, -v.eyeZ);
}

Layer LitLayer(const Sight& s, const Layer& l, const Lamp& lamp) {
    Layer copy = l;
    copy.parent = 0;
    copy.placed = true;
    copy.projected = l.kind == "model" || !FacesForward(l);
    copy.sight = {s.layers, &l, nullptr, s.width, s.height, s.depthOrder};
    copy.sight.lamp = &lamp;
    return copy;
}

bool CastOnto(const Layer& receiver, const Layer& thrower, const Light& light, double timeMs, Cast* out) {
    const Sight& s = receiver.sight;
    if (&thrower == s.layer || thrower.id == receiver.id || !ThrowsShadow(s, thrower, timeMs)) return false;
    const Placement from = EffectivePlacement(*s.layers, thrower, timeMs), to = EffectivePlacement(*s.layers, *s.layer, timeMs);
    const View view = SightView(s, timeMs);
    const auto place = [](const SkM44& m, float x, float y, float w) { const SkV4 p = m.map(x, y, 0, w); return SkV3{p.x, p.y, p.z}; };
    const SkM44 ground = World(to), body = World(from);
    const SkV3 at = place(ground, 0, 0, 1), side{ground.rc(0, 2), ground.rc(1, 2), ground.rc(2, 2)};
    const bool point = light.type == 2;
    const float over = side.dot(point ? light.position - at : light.direction), high = std::fabs(over);
    const SkV3 up = over < 0 ? side * -1 : side;
    if (!(high > (point ? 1 : 1e-3f))) return false;
    const SkM44 seen = view.tilt * SkM44::Rotate({0, 0, 1}, -view.rotation * 3.14159265f / 180);
    const SkV3 eye = view.orthographic ? SkV3{-seen.rc(2, 0), -seen.rc(2, 1), -seen.rc(2, 2)} : SkV3{view.eye.fX, view.eye.fY, view.eyeZ} - at;
    if (!(up.dot(eye) > 0)) return false;

    const float t = thrower.localTime(timeMs);
    const bool model = thrower.kind == "model", facing = !model && FacesForward(thrower), deep = !model && (facing || Deep(thrower, timeMs));
    SkMatrix local;
    if (!model) local.setSkew(tanf(thrower.skew.get(0, t, 0)), tanf(thrower.skew.get(1, t, 0)));
    local.preScale(from.scale.fX, from.scale.fY);
    local.preTranslate(-from.pivot.fX, -from.pivot.fY);
    const SkRect box = model ? SkRect::MakeEmpty() : ShapePath(thrower, t).getBounds();
    if (!box.isFinite() || (!model && box.isEmpty())) return false;
    const float sx = std::fabs(from.scale.fX), sy = std::fabs(from.scale.fY);
    const float reach = model ? std::fabs(thrower.value("size", 0, t, 200)) * std::max({sx, sy, std::sqrt(sx * sy)}) : 0;
    const SkPoint centre = local.mapPoint(box.center());
    const SkV3 middle = place(body, centre.fX, centre.fY, 1);
    const float above = up.dot(middle - at), most = point ? high : INFINITY;
    constexpr float kApart = 0.5f;
    out->cut = false;
    out->edge.clear();
    const SkMatrix shown = Space(view, to).asM33();
    SkMatrix back;
    if (model || deep) {
        if (!(above + reach > kApart && above - reach < most - kApart)) return false;
    } else {
        const auto height = [&](SkPoint p) { p = local.mapPoint(p); return up.dot(place(body, p.fX, p.fY, 1) - at); };
        SkPoint corners[4];
        box.toQuad(corners);
        float low = INFINITY, top = -INFINITY;
        for (const SkPoint& c : corners) {
            low = std::min(low, height(c));
            top = std::max(top, height(c));
        }
        if (!(top > kApart && low < most - kApart)) return false;
        if (low < kApart || top > most - kApart) {
            const float room = std::max(box.width(), box.height());
            box.makeOutset(room, room).toQuad(corners);
            std::vector<SkPoint> ring(corners, corners + 4), kept;
            for (const auto& [sign, edge] : {std::pair<float, float>{1, kApart}, std::pair<float, float>{-1, kApart - most}}) {
                if (!std::isfinite(edge)) continue;
                kept.clear();
                for (size_t i = 0; i < ring.size(); i++) {
                    const SkPoint u = ring[i], w = ring[(i + 1) % ring.size()];
                    const float du = sign * height(u) - edge, dw = sign * height(w) - edge;
                    if (du >= 0) kept.push_back(u);
                    if ((du > 0 && dw < 0) || (du < 0 && dw > 0)) kept.push_back(u + (w - u) * (du / (du - dw)));
                }
                ring.swap(kept);
            }
            if (ring.size() < 3) return false;
            out->part = SkPath::Polygon({ring.data(), ring.size()}, true);
            out->cut = true;
            const SkV3 flat{body.rc(0, 2), body.rc(1, 2), body.rc(2, 2)}, origin = place(body, 0, 0, 1);
            const float lit = flat.dot(point ? light.position - origin : light.direction);
            if (low < kApart && std::fabs(lit) > 1e-3f && shown.invert(&back)) {
                const float l[3] = {flat.dot({ground.rc(0, 0), ground.rc(1, 0), ground.rc(2, 0)}), flat.dot({ground.rc(0, 1), ground.rc(1, 1), ground.rc(2, 1)}), flat.dot(at - origin)};
                const auto row = [&](int c) { return l[0] * back.get(c) + l[1] * back.get(3 + c) + l[2] * back.get(6 + c); };
                const float a = row(0), b = row(1), size = std::copysign(std::hypot(a, b), -lit);
                if (std::isfinite(1 / size)) out->edge.push_back({a / size, b / size, row(2) / size, true});
            }
        }
    }

    const SkV3 way = point ? (middle - light.position).normalize() : light.direction * -1;
    Lamp& lamp = out->lamp;
    if (!AimLamp(light, middle, reach + 8.0f * std::max(s.width, s.height), &lamp)) return false;
    lamp.floor = {up.x, up.y, up.z, -up.dot(at)};
    lamp.most = most;
    Layer& copy = out->layer;
    copy = LitLayer(s, thrower, lamp);
    const View lit = SightView(copy.sight, timeMs);
    if (!Space(lit, to).asM33().invert(&back)) return false;
    out->onto = SkMatrix::Concat(shown, back);
    SkV4 aim = Space(lit, from).map(centre.fX, centre.fY, 0, 1);
    lamp.share = 1 / aim.w;
    aim = aim * lamp.share;
    const float ahead = std::fabs(out->onto.getPerspX() * aim.x + out->onto.getPerspY() * aim.y + out->onto.get(SkMatrix::kMPersp2) * aim.w);
    if (!out->onto.isFinite() || !(ahead > 0)) return false;
    for (int i = 0; i < 9; i++) out->onto.set(i, out->onto.get(i) / (64 * ahead));
    out->area = SkRect::MakeEmpty();
    if (!model && !deep && std::all_of(thrower.effects.begin(), thrower.effects.end(), [](const LayerEffect& e) { return e.hidden; })) {
        SkMatrix full = SkMatrix::Concat(out->onto, SkMatrix::Concat(Space(lit, from).asM33(), local));
        for (int i = 0; i < 9; i++) full.set(i, full.get(i) * lamp.share);
        const float room = std::max(box.width(), box.height()) / 4;
        SkPoint corners[4];
        box.makeOutset(room, room).toQuad(corners);
        if (std::all_of(corners, corners + 4, [&](SkPoint p) { return full.mapPointToHomogeneous(p).fZ > 1.0f / 1024; })) out->area = full.mapRect(box.makeOutset(room, room));
    }
    const float lifted = std::max(above, 0.0f);
    const SkV3 hit = point ? light.position + (middle - light.position) * (high / std::max(high - lifted, high * 0.05f)) : middle + way * (lifted / high);
    const SkV4 on = ground.transpose().map(hit.x - at.x, hit.y - at.y, hit.z - at.z, 0);
    const SkPoint3 h = shown.mapPointToHomogeneous({on.x, on.y});
    SkPoint spot{on.x, on.y};
    const SkPoint screen = h.fZ > 0 ? SkPoint{h.fX / h.fZ, h.fY / h.fZ} : SkPoint{-1, -1};
    if (!SkRect::MakeIWH(s.width, s.height).contains(screen.fX, screen.fY) && shown.invert(&back)) {
        const SkPoint near{std::clamp(screen.fX, 0.0f, (float)s.width), std::clamp(screen.fY, 0.0f, (float)s.height)};
        const SkPoint3 b = back.mapPointToHomogeneous(near);
        if (b.fZ > 0) spot = {b.fX / b.fZ, b.fY / b.fZ};
    }
    const SkPoint3 q = shown.mapPointToHomogeneous(spot);
    if (q.fZ > 0) {
        const float x = q.fX / q.fZ, y = q.fY / q.fZ, z = q.fZ;
        out->soft = {std::hypot(shown.getScaleX() - x * shown.getPerspX(), shown.getSkewX() - x * shown.getPerspY()) / z,
                     std::hypot(shown.getSkewY() - y * shown.getPerspX(), shown.getScaleY() - y * shown.getPerspY()) / z};
    }
    return true;
}

CameraBody BodyOf(const Scene& scene, const Layer& camera, double timeMs) {
    const Placement p = EffectivePlacement(scene.layers, camera, timeMs);
    const float focal = FocalLength(scene.width, scene.height, camera.camera.fov.get(0, camera.localTime(timeMs), kDefaultFov));
    const float len = std::max(scene.width, scene.height) * 0.22f;
    const float aspect = scene.height > 0 ? (float)scene.width / scene.height : 1.0f;
    const float hw = std::clamp(scene.width * 0.5f * len / std::max(focal, 1.0f), len * 0.18f, len * 1.35f), hh = hw / std::max(aspect, 0.1f);
    const SkM44 turn = SkM44::Rotate({0, 0, 1}, p.rotation * 3.14159265f / 180) * (scene.depthOrder || LookTarget(scene.layers, camera) ? p.tilt : SkM44());
    const auto at = [&](float x, float y, float z) {
        const SkV4 d = turn.map(x, y, z, 0);
        return SkV3{p.location.fX + d.x, p.location.fY + d.y, p.z + d.z};
    };
    return {at(0, 0, 0), {at(-hw, -hh, len), at(hw, -hh, len), at(hw, hh, len), at(-hw, hh, len)},
            {at(-hw * 0.28f, -hh, len), at(0, -hh * 1.28f, len), at(hw * 0.28f, -hh, len)}, at(0, 0, len * 2.2f)};
}

bool CameraFrame(const std::vector<Layer>& layers, const Layer& camera, int width, int height, double timeMs, SkPoint corners[4], bool depthOrder) {
    if (width <= 0 || height <= 0) return false;
    const Placement p = EffectivePlacement(layers, camera, timeMs);
    const bool flat = camera.camera.orthographic;
    const float focal = FocalLength(width, height, camera.camera.fov.get(0, camera.localTime(timeMs), kDefaultFov));
    const float reach = (flat ? std::max(-p.z, kNearest) : 1) / focal;
    const SkM44 turn = SkM44::Rotate({0, 0, 1}, p.rotation * 3.14159265f / 180) * (depthOrder || LookTarget(layers, camera) ? p.tilt : SkM44());
    const float w = width * 0.5f * reach, h = height * 0.5f * reach;
    const SkPoint offsets[4] = {{-w, -h}, {w, -h}, {w, h}, {-w, h}};
    bool seen = true;
    for (int i = 0; seen && i < 4; i++) {
        const SkV4 side = turn.map(offsets[i].fX, offsets[i].fY, flat ? 0 : 1, 0);
        const SkV4 ray = flat ? turn.map(0, 0, 1, 0) : side;
        const SkV4 from = flat ? SkV4{p.location.fX + side.x, p.location.fY + side.y, p.z + side.z, 1} : SkV4{p.location.fX, p.location.fY, p.z, 1};
        const float t = -from.z / ray.z;
        seen = std::isfinite(t) && (flat || t > 0);
        if (seen) corners[i] = {from.x + t * ray.x, from.y + t * ray.y};
    }
    if (seen) return true;
    const float distance = flat ? std::max(-p.z, kNearest) : -p.z;
    if (!(distance > 0)) return false;
    const float side = distance / focal;
    SkRect::MakeLTRB(-width * 0.5f * side, -height * 0.5f * side, width * 0.5f * side, height * 0.5f * side).toQuad(corners);
    SkMatrix::Translate(p.location.fX, p.location.fY).preRotate(p.rotation).mapPoints({corners, 4});
    return true;
}

bool SeenPlacement(const Layer& l, double timeMs, Placement* out, bool flat) {
    const Sight& s = l.sight;
    if (!s.layers) return false;
    Placement p = EffectivePlacement(*s.layers, *s.layer, timeMs);
    if (l.kind != "camera") {
        const View v = SightView(s, timeMs);
        if (l.projected && !flat) {
            p.space = Space(v, p);
            p.turn = v.tilt * SkM44::Rotate({0, 0, 1}, (p.rotation - v.rotation) * 3.14159265f / 180) * p.tilt;
        } else {
            const Seen seen = Look(v, p);
            if (v.tilt != SkM44() && (s.orbit || (s.camera && LookTarget(*s.layers, *s.camera)) || Spatial(l, p, timeMs))) p.turn = v.tilt;
            p.location = seen.location;
            p.scale = seen.scale;
            p.rotation = seen.rotation;
            p.z = 0;
        }
    }
    *out = p;
    return true;
}

void SeenPieces(const Layer& l, double timeMs, SkPoint center, const SkM44& orientation, PieceView* view) {
    const Sight& s = l.sight;
    if (!s.layers || !s.layer || !(s.camera || s.orbit || s.lamp) || l.projected || l.kind == "camera") return;
    const View v = SightView(s, timeMs);
    const Placement p = EffectivePlacement(*s.layers, *s.layer, timeMs);
    const SkM44 turn = v.tilt * SkM44::Rotate({0, 0, 1}, -v.rotation * 3.14159265f / 180);
    const SkV4 anchor = turn.map(p.location.fX - v.eye.fX, p.location.fY - v.eye.fY, p.z - v.eyeZ, 0);
    const float k = v.focal / (v.orthographic ? std::max(-v.eyeZ, kNearest) : std::max(anchor.z, kNearest));
    view->unit = 1 / k;
    view->turn = turn.transpose();
    view->tilted = v.tilt != SkM44();
    if (!view->tilted) return;
    const SkPoint seen = Look(v, p).location;
    const SkV4 shift = orientation.map((center.fX - seen.fX) / k, (center.fY - seen.fY) / k, 0, 0);
    view->lens = Lens(v) * SkM44::Translate(anchor.x + shift.x, anchor.y + shift.y, anchor.z + shift.z) * SkM44::Scale(view->unit, view->unit, view->unit);
    view->eye = {(anchor.x + shift.x) * k, (anchor.y + shift.y) * k, (anchor.z + shift.z) * k};
    view->orthographic = v.orthographic;
    const float turned = std::clamp(std::acos(std::clamp(v.tilt.rc(2, 2), -1.0f, 1.0f)) * 180 / 3.14159265f / kGentleTurn, 0.0f, 1.0f);
    view->share = turned * turned * (3 - 2 * turned);
}

bool SeenFlat(const Layer& l, double timeMs, depth::Flat* out) {
    *out = depth::Flat();
    const Sight& s = l.sight;
    if (!s.layers || !s.layer) return false;
    const View v = SightView(s, timeMs);
    const Seen seen = Look(v, EffectivePlacement(*s.layers, *s.layer, timeMs));
    out->focal = v.focal;
    out->orthographic = v.orthographic;
    out->at = seen.location;
    out->q = out->nearness(seen.depth);
    out->valid = seen.location.isFinite() && std::isfinite(out->q);
    out->cost = std::any_of(l.effects.begin(), l.effects.end(), [](const LayerEffect& e) { return !e.hidden; }) ? 4 : 1;
    const auto eye = [&](const SkV4& c) { return SkV3{(c.x - v.middle.fX * c.w) / v.focal, (c.y - v.middle.fY * c.w) / v.focal, c.z}; };
    Placement p;
    const float t = l.localTime(timeMs);
    const bool hasParticularWithSource = std::any_of(l.effects.begin(), l.effects.end(), [&](const LayerEffect& e) {
        return !e.hidden && ParticularEffect(e.id) && particular::ShowSource(e, t);
    });
    if (!out->valid || HasRepeat(l) || (Deep(l, timeMs) && !hasParticularWithSource) || !SeenPlacement(l, timeMs, &p)) return out->valid;
    if (l.kind == "model") {
        const float sx = std::fabs(p.scale.fX), sy = std::fabs(p.scale.fY), size = std::fabs(l.value("size", 0, t, 200)) * std::max({sx, sy, std::sqrt(sx * sy)});
        const SkV4 middle = p.space.map(-p.pivot.fX * p.scale.fX, -p.pivot.fY * p.scale.fY, 0, 1);
        if (!l.projected || !(middle.w > 0) || !std::isfinite(size)) return true;
        out->at = {middle.x / middle.w, middle.y / middle.w};
        out->q = out->nearness(middle.z);
        const float near = v.orthographic ? middle.w : middle.w - size;
        out->reach = near > 0 ? v.focal * size / near : INFINITY;
        out->size = size;
        out->eye[0] = eye(middle);
        return out->valid = out->at.isFinite() && std::isfinite(out->q);
    }
    const SkRect box = ShapePath(l, t).getBounds();
    if (box.isEmpty() || !box.isFinite()) return true;
    SkMatrix local;
    local.setSkew(tanf(l.skew.get(0, t, 0)), tanf(l.skew.get(1, t, 0)));
    local.preScale(p.scale.fX, p.scale.fY);
    local.preTranslate(-p.pivot.fX, -p.pivot.fY);
    SkPoint corners[4];
    box.toQuad(corners);
    std::array<SkV4, 8> clip;
    int n = 0;
    if (l.projected) {
        const SkM44 full = p.space * SkM44(local);
        for (int i = 0; i < 4; i++) {
            const SkV4 u = full.map(corners[i].fX, corners[i].fY, 0, 1), w = full.map(corners[(i + 1) % 4].fX, corners[(i + 1) % 4].fY, 0, 1);
            const float du = u.z - kNearest, dw = w.z - kNearest;
            if (du >= 0) clip[n++] = u;
            if ((du > 0 && dw < 0) || (du < 0 && dw > 0)) clip[n++] = u + (w - u) * (du / (du - dw));
        }
    } else {
        const SkMatrix m = SkMatrix::Translate(p.location.fX, p.location.fY).preRotate(p.rotation).preConcat(local);
        for (const SkPoint& c : corners) {
            const SkPoint at = m.mapPoint(c);
            clip[n++] = {at.fX, at.fY, seen.depth, 1};
        }
    }
    double q[8];
    for (int i = 0; i < n; i++) {
        if (!(clip[i].w > 0)) return true;
        out->corners[i] = {clip[i].x / clip[i].w, clip[i].y / clip[i].w};
        out->eye[i] = eye(clip[i]);
        q[i] = out->nearness(clip[i].z);
        if (!out->corners[i].isFinite() || !std::isfinite(q[i])) return true;
    }
    int best = 0;
    double most = 0;
    for (int i = 1; i + 1 < n; i++) {
        const SkVector a = out->corners[i] - out->corners[0], b = out->corners[i + 1] - out->corners[0];
        const double area = std::fabs((double)a.fX * b.fY - (double)a.fY * b.fX);
        if (area > most) {
            most = area;
            best = i;
        }
    }
    if (!(most > 1)) return true;
    const SkPoint o = out->corners[0], a = out->corners[best], b = out->corners[best + 1];
    const double x1 = a.fX - o.fX, y1 = a.fY - o.fY, x2 = b.fX - o.fX, y2 = b.fY - o.fY, det = x1 * y2 - y1 * x2;
    const double e1 = q[best] - q[0], e2 = q[best + 1] - q[0];
    out->plane[0] = (e1 * y2 - y1 * e2) / det;
    out->plane[1] = (x1 * e2 - e1 * x2) / det;
    out->plane[2] = q[0] - out->plane[0] * o.fX - out->plane[1] * o.fY;
    out->count = n;
    return true;
}

void SplitSeen(std::vector<Layer>* seen, double timeMs) {
    std::vector<Layer>& list = *seen;
    static thread_local std::vector<size_t> groups, idle;
    static thread_local depth::Order order;
    std::vector<Layer> out;
    size_t copied = 0;
    const auto after = [&](size_t i) {
        size_t end = i + 1;
        while (end < list.size() && list[end].clippingMask) end++;
        return end;
    };
    for (size_t i = 0; i < list.size();) {
        const int run = list[i].sight.run;
        if (run == 0 || Idle(list[i], timeMs)) {
            i = after(i);
            continue;
        }
        groups.clear();
        idle.clear();
        size_t j = i;
        for (; j < list.size() && (list[j].sight.run == run || Idle(list[j], timeMs)); j = after(j)) (Idle(list[j], timeMs) ? idle : groups).push_back(j);
        const size_t start = i;
        i = j;
        if (groups.size() < 2) continue;
        depth::Begin();
        bool known = true;
        for (size_t g : groups) {
            depth::Flat flat;
            known = known && SeenFlat(list[g], timeMs, &flat);
            depth::AddPlane(flat);
        }
        if (!known || !depth::Solve(&order)) continue;
        if (out.empty()) out.reserve(list.size() + order.parts.size());
        for (; copied < start; copied++) out.push_back(std::move(list[copied]));
        for (size_t g : idle) {
            for (size_t k = g; k < after(g); k++) out.push_back(std::move(list[k]));
        }
        for (size_t p = 0; p < order.parts.size(); p++) {
            const depth::Part& part = order.parts[p];
            const size_t g = groups[part.shape];
            const bool last = std::none_of(order.parts.begin() + p + 1, order.parts.end(), [&](const depth::Part& o) { return o.shape == part.shape; });
            for (size_t k = g, end = after(g); k < end; k++) {
                if (last) out.push_back(std::move(list[k]));
                else out.push_back(list[k]);
                out.back().sight.cuts.assign(order.cuts.begin() + part.cut, order.cuts.begin() + part.cut + part.cuts);
            }
        }
        copied = j;
    }
    if (copied == 0) return;
    for (; copied < list.size(); copied++) out.push_back(std::move(list[copied]));
    list.swap(out);
}

float DepthPerPixel(const Layer& l, double timeMs) {
    const Sight& s = l.sight;
    if (!s.layers || !s.layer) return 0;
    const View v = SightView(s, timeMs);
    const float depth = Look(v, EffectivePlacement(*s.layers, *s.layer, timeMs)).depth;
    return (v.orthographic ? std::max(-v.eyeZ, kNearest) : std::max(depth, kNearest)) / v.focal;
}

bool SeenWorldView(const Layer& l, const std::vector<Layer>& siblings, int width, int height, double timeMs, SeenWorld* out) {
    if (!out) return false;
    const Sight& s = l.sight;
    const bool placed = l.placed && s.layers && s.layer;
    const int w = placed && s.width > 0 ? s.width : width;
    const int h = placed && s.height > 0 ? s.height : height;
    if (w <= 0 || h <= 0) return false;
    const View v = placed ? SightView(s, timeMs) : DefaultView(w, h);
    const Placement p = placed ? EffectivePlacement(*s.layers, *s.layer, timeMs)
                               : EffectivePlacement(siblings, l, timeMs);
    const float r = 3.14159265f / 180.0f;
    out->eye = SkM44::Rotate({0, 0, 1}, -v.rotation * r) * v.tilt * SkM44::Translate(-v.eye.fX, -v.eye.fY, -v.eyeZ);
    out->lens = Lens(v);
    out->worldRot = SkM44::Rotate({0, 0, 1}, p.rotation * r) * p.tilt;
    out->origin = {p.location.fX, p.location.fY, p.z};
    out->pivot = p.pivot;
    out->scale = p.scale;
    out->focal = v.focal;
    out->orthoDepth = std::max(-v.eyeZ, kNearest);
    out->width = w;
    out->height = h;
    out->orthographic = v.orthographic;
    return true;
}

bool SeeLayers(const std::vector<Layer>& layers, int width, int height, bool top, int fps, double timeMs, bool depthOrder, std::vector<Layer>* seen,
               bool pieces) {
    const bool orbit = top && gSpaceView.enabled;
    const Layer* camera = orbit ? nullptr : (top && gCameraView ? ActiveCamera(layers, timeMs) : nullptr);
    if (!camera && !orbit) {
        bool flat = true;
        for (const Layer& l : layers) {
            const Placement p = EffectivePlacement(layers, l, timeMs);
            flat = p.z == 0 && !Solid(l, p) && !(pieces && Spatial(l, p, timeMs));
            if (!flat) break;
        }
        if (flat) return false;
    }
    const double beforeMs = timeMs - 1000.0 / std::max(fps, 1);
    const View now = orbit ? OrbitView(width, height, gSpaceView) : camera ? LayerView(layers, *camera, width, height, timeMs, depthOrder) : DefaultView(width, height);
    const View before = camera ? LayerView(layers, *camera, width, height, beforeMs, depthOrder) : now;
    const bool smears = camera && MotionBlurTune(*camera, camera->localTime(timeMs)) > 0;
    const View flat = DefaultView(width, height);
    const bool aimed = camera && LookTarget(layers, *camera);
    const bool orderDepth = depthOrder || orbit;
    const bool hasParticularScene = orderDepth && std::any_of(layers.begin(), layers.end(), [&](const Layer& l) {
        return l.activeAt(timeMs) && std::any_of(l.effects.begin(), l.effects.end(), [](const LayerEffect& e) {
            return !e.hidden && ParticularEffect(e.id);
        });
    });

    std::vector<Layer> copies;
    std::vector<float> depth;
    std::vector<bool> dropped;
    static thread_local std::vector<bool> spatial;
    spatial.clear();
    copies.reserve(layers.size());
    for (const Layer& l : layers) {
        const Placement p = EffectivePlacement(layers, l, timeMs);
        Layer copy = l;
        copy.parent = 0;
        copy.placed = true;
        copy.sight = {&layers, &l, camera, width, height, orderDepth};
        float d = 0;
        bool drop = false;
        const Layer* eye = l.ignoresCamera ? nullptr : camera;
        copy.sight.camera = eye;
        copy.sight.orbit = orbit;
        if (l.kind != "camera") {
            const View& from = orbit || eye ? now : flat;
            const Seen s = Look(from, p);
            d = s.depth;
            const bool hasParticular = std::any_of(l.effects.begin(), l.effects.end(), [](const LayerEffect& e) {
                return !e.hidden && ParticularEffect(e.id);
            });
            copy.projected = orbit || Solid(l, p) || (eye && now.tilt != SkM44() && (aimed || hasParticularScene || Spatial(l, p, timeMs)));
            if (l.kind == "model") {
                const float sx = std::fabs(p.scale.fX), sy = std::fabs(p.scale.fY), sz = std::sqrt(sx * sy);
                const float reach = std::fabs(l.value("size", 0, l.localTime(timeMs), 200)) * std::max({sx, sy, sz}) + std::hypot(p.pivot.fX * sx, p.pivot.fY * sy);
                drop = !(d + reach >= kNearest);
            } else {
                const std::pair<float, float> span = copy.projected && !FacesForward(l) ? Depths(from, l, p, timeMs) : std::pair<float, float>{INFINITY, -INFINITY};
                copy.nearby = span.first < kNearest;
                copy.passed = copy.nearby && !s.visible;
                drop = !s.visible && !hasParticular && (SpreadsFromMiddle(l, l.localTime(timeMs)) || !(span.second >= kNearest));
            }
            if (camera && !eye) d = Look(now, p).depth;
            if (eye) {
                SkPoint was = s.location;
                if (smears && s.visible) {
                    const Seen earlier = Look(before, EffectivePlacement(layers, l, beforeMs));
                    if (earlier.visible) was = earlier.location;
                }
                AddCameraEffects(*camera, timeMs, d, was, s.location, &copy);
            }
        }
        copy.sight.depth = d;
        copies.push_back(std::move(copy));
        depth.push_back(d);
        dropped.push_back(drop);
        if (orderDepth) spatial.push_back(orbit || (eye && aimed) || hasParticularScene || Spatial(l, p, timeMs));
    }

    std::vector<size_t> starts;
    for (size_t i = 0; i < copies.size();) {
        starts.push_back(i);
        i = StackEnd(copies, i);
    }
    std::vector<size_t> order(starts.size());
    std::iota(order.begin(), order.end(), 0);
    const auto farther = [&](size_t a, size_t b) {
        const float da = depth[starts[a]], db = depth[starts[b]];
        if (std::isnan(da) || std::isnan(db)) return !std::isnan(da) && std::isnan(db);
        return da > db;
    };
    const auto mark = [&](size_t k, int run) {
        const size_t end = k + 1 < starts.size() ? starts[k + 1] : copies.size();
        for (size_t i = starts[k]; i < end; i++) copies[i].sight.run = run;
    };
    if (!orderDepth || (!camera && !orbit)) {
        std::stable_sort(order.begin(), order.end(), farther);
    } else {
        static thread_local std::vector<size_t> slots, sorted;
        slots.clear();
        sorted.clear();
        slots.reserve(starts.size());
        sorted.reserve(starts.size());
        const auto flush = [&] {
            sorted.clear();
            for (size_t slot : slots) sorted.push_back(order[slot]);
            std::sort(sorted.begin(), sorted.end(), [&](size_t a, size_t b) {
                const float da = depth[starts[a]], db = depth[starts[b]];
                const bool fa = std::isfinite(da), fb = std::isfinite(db);
                if (fa != fb) return fa;
                if (fa && da != db) return da > db;
                return a < b;
            });
            for (size_t i = 0; i < slots.size(); i++) order[slots[i]] = sorted[i];
            slots.clear();
        };
        for (size_t i = 0; i < starts.size(); i++) {
            const Layer& layer = layers[starts[i]];
            if (layer.kind == "camera" || layer.kind == "nullobj" || layer.kind == "light") continue;
            if (spatial[starts[i]]) slots.push_back(i);
            else flush();
        }
        flush();
    }
    if (orderDepth) {
        int run = 0;
        bool open = false;
        for (size_t k : order) {
            const Layer& layer = layers[starts[k]];
            if (layer.kind == "camera" || layer.kind == "nullobj" || layer.kind == "light") continue;
            if (!spatial[starts[k]]) {
                open = false;
                continue;
            }
            if (!open) run++;
            open = true;
            mark(k, run);
        }
    }
    seen->clear();
    for (size_t k : order) {
        const size_t first = starts[k], end = k + 1 < starts.size() ? starts[k + 1] : copies.size();
        if (dropped[first]) continue;
        if (end > first + 1 && IsTrackMatteMode(copies[first].trackMatte) && !copies[end - 1].clippingMask && dropped[end - 1]) {
            if (copies[first].trackMatte == "alpha" || copies[first].trackMatte == "luma") continue;
            copies[first].trackMatte.clear();
        }
        for (size_t i = first; i < end; i++) {
            if (!dropped[i]) seen->push_back(std::move(copies[i]));
        }
    }
    return true;
}

Layer Sighted(const std::vector<Layer>& layers, const Layer& l, int width, int height, double timeMs, bool depthOrder) {
    Layer copy = l;
    const bool orbit = gSpaceView.enabled;
    const Layer* camera = !orbit && gCameraView && !l.ignoresCamera ? ActiveCamera(layers, timeMs) : nullptr;
    const Placement p = EffectivePlacement(layers, l, timeMs);
    const View now = orbit ? OrbitView(width, height, gSpaceView) : (camera ? LayerView(layers, *camera, width, height, timeMs, depthOrder) : DefaultView(width, height));
    copy.parent = 0;
    copy.placed = true;
    copy.sight = {&layers, &l, camera, width, height, depthOrder || orbit};
    copy.sight.orbit = orbit;
    copy.projected = orbit || Solid(l, p) || (camera && now.tilt != SkM44() && (LookTarget(layers, *camera) || Spatial(l, p, timeMs)));
    copy.nearby = copy.projected && Depths(now, l, p, timeMs).first < kNearest;
    copy.passed = copy.nearby && !Look(now, p).visible;
    return copy;
}

}
