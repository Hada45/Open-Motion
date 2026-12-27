#include "bones.h"
#include "scene.h"

#include "include/core/SkCanvas.h"
#include "include/core/SkPaint.h"
#include "include/core/SkPicture.h"
#include "include/core/SkShader.h"
#include "include/core/SkVertices.h"
#include <algorithm>
#include <array>
#include <cmath>
#include <complex>
#include <limits>
#include <memory>
#include <queue>
#include <string>

namespace am::bones {

const char* const kId = "absent.bones";

namespace {

constexpr float kPi = 3.14159265358979f;
constexpr float kRadians = kPi / 180;
constexpr int kHz = 120;
constexpr double kStepMs = 1000.0 / kHz;
constexpr float kStep = 1.0f / kHz;
constexpr int kMaxSteps = 600 * kHz;
constexpr int kMarkEvery = 2 * kHz;

struct Joint {
    long number = 0;
    int parent = -1, order = 0;
    bool loose = false, leaf = true;
    SkPoint rest{0, 0};
    const Anim *turn = nullptr, *stretch = nullptr, *move = nullptr;
};

struct Posed {
    SkPoint at{0, 0};
    float angle = 0, stretch = 1;
};

float Wrapped(float angle) {
    return std::remainder(angle, 2 * kPi);
}

SkPoint Turned(SkPoint p, float angle) {
    const float c = std::cos(angle), s = std::sin(angle);
    return {p.fX * c - p.fY * s, p.fX * s + p.fY * c};
}

float Read(const Anim* a, int i, float t, float fallback) {
    const float v = a ? a->get(i, t, fallback) : fallback;
    return std::isfinite(v) ? v : fallback;
}

const Anim* Named(const LayerEffect& e, const char* name) {
    const Property* p = e.prop(name);
    return p ? &p->anim : nullptr;
}

long Number(const std::string& name, size_t from) {
    if (name.size() <= from || name.size() > from + 6 || name[from] == '0' ||
        !std::all_of(name.begin() + (long)from, name.end(), [](char c) { return c >= '0' && c <= '9'; })) return 0;
    return std::strtol(name.c_str() + from, nullptr, 10);
}

std::vector<Joint> Joints(const LayerEffect& e) {
    std::vector<Joint> found;
    for (const Property& p : e.props) {
        if (p.name.compare(0, 5, "joint") != 0 || (int)found.size() == kMaxJoints) continue;
        Joint j;
        j.number = Number(p.name, 5);
        j.rest = {Read(&p.anim, 0, 0, NAN), Read(&p.anim, 1, 0, NAN)};
        if (j.number > 0 && j.rest.isFinite()) found.push_back(j);
    }
    std::vector<long> parents(found.size(), 0);
    const auto indexOf = [&](long number) {
        return (int)(std::find_if(found.begin(), found.end(), [&](const Joint& j) { return j.number == number; }) - found.begin());
    };
    for (const Property& p : e.props) {
        const size_t digits = p.name.find_first_of("123456789");
        if (digits == std::string::npos || digits == 0) continue;
        const int at = indexOf(Number(p.name, digits));
        if (at == (int)found.size()) continue;
        const std::string kind = p.name.substr(0, digits);
        Joint& j = found[at];
        if (kind == "parent") parents[at] = std::lround(Read(&p.anim, 0, 0, 0));
        else if (kind == "turn") j.turn = &p.anim;
        else if (kind == "stretch") j.stretch = &p.anim;
        else if (kind == "move") j.move = &p.anim;
        else if (kind == "loose") j.loose = Read(&p.anim, 0, 0, 0) >= 0.5f;
        else if (kind == "order") j.order = std::clamp((int)std::lround(Read(&p.anim, 0, 0, 0)), -1, 1);
    }
    std::vector<Joint> sorted;
    std::vector<int> place(found.size(), -1);
    for (bool again = true; again;) {
        again = false;
        for (size_t i = 0; i < found.size(); i++) {
            if (place[i] >= 0) continue;
            const int up = indexOf(parents[i]);
            if (up != (int)found.size() && up != (int)i && place[up] < 0) continue;
            Joint j = found[i];
            if (up != (int)found.size() && up != (int)i) {
                j.parent = place[up];
                if (j.order == 0) j.order = sorted[j.parent].order;
                sorted[j.parent].leaf = false;
            }
            place[i] = (int)sorted.size();
            sorted.push_back(j);
            again = true;
        }
    }
    return sorted;
}

Posed Placed(const std::vector<Joint>& joints, const std::vector<Posed>& done, size_t i, float t, float lag) {
    const Joint& j = joints[i];
    Posed out;
    out.angle = (j.parent < 0 ? 0 : done[j.parent].angle) + Read(j.turn, 0, t, 0) * kRadians + lag;
    if (j.parent < 0) {
        out.at = j.rest + SkPoint{Read(j.move, 0, t, 0), Read(j.move, 1, t, 0)};
        return out;
    }
    out.stretch = std::clamp(Read(j.stretch, 0, t, 1), 0.01f, 20.0f);
    out.at = done[j.parent].at + Turned((j.rest - joints[j.parent].rest) * out.stretch, out.angle);
    return out;
}

struct Tip {
    SkPoint at{0, 0}, speed{0, 0}, pivot{0, 0};
    float lag = 0, before = 0;
};

struct Swing {
    std::weak_ptr<const bool> live;
    int step = -1;
    std::vector<Tip> tips;
    std::vector<std::vector<Tip>> marks;
};

SkMatrix InScene(const std::vector<Layer>& layers, const Layer& l, double timeMs) {
    const Placement p = EffectivePlacement(layers, l, timeMs);
    SkMatrix m = SkMatrix::Translate(p.location.fX, p.location.fY);
    m.preRotate(p.rotation);
    m.preScale(p.scale.fX, p.scale.fY);
    m.preTranslate(-p.pivot.fX, -p.pivot.fY);
    SkMatrix back;
    return m.isFinite() && m.invert(&back) ? m : SkMatrix::Translate(p.location.fX - p.pivot.fX, p.location.fY - p.pivot.fY);
}

struct Forces {
    const Anim *stiffness, *damping, *gravity, *drag, *wind, *limit;
};

void Advance(const std::vector<Joint>& joints, const Forces& forces, const Layer& layer, const std::vector<Layer>& layers, const Layer& placed,
             Swing* swing) {
    const int step = ++swing->step;
    const double ms = layer.startTime + step * kStepMs;
    const float t = layer.localTime(ms);
    const SkMatrix scene = InScene(layers, placed, ms);
    SkMatrix local;
    if (!scene.invert(&local)) return;
    const float stiffness = std::clamp(Read(forces.stiffness, 0, t, 120), 0.0f, 1000.0f), damping = std::clamp(Read(forces.damping, 0, t, 6), 0.0f, 60.0f);
    const float gravity = std::clamp(Read(forces.gravity, 0, t, 0), -1000.0f, 1000.0f), drag = std::clamp(Read(forces.drag, 0, t, 1), 0.0f, 60.0f);
    const float wind = std::clamp(Read(forces.wind, 0, t, 0), -1000.0f, 1000.0f), limit = std::clamp(Read(forces.limit, 0, t, 120), 0.0f, 180.0f) * kRadians;
    std::vector<Posed> pose(joints.size());
    for (size_t i = 0; i < joints.size(); i++) {
        const Joint& j = joints[i];
        pose[i] = Placed(joints, pose, i, t, 0);
        if (!j.loose || j.parent < 0) continue;
        Tip& tip = swing->tips[i];
        tip.before = tip.lag;
        const SkPoint start = pose[j.parent].at, reach = pose[i].at - start;
        const SkPoint pivot = scene.mapPoint(start), target = scene.mapPoint(pose[i].at);
        const float length = SkPoint::Distance(pivot, target);
        if (!(length > 1e-3f)) { tip.lag = 0; continue; }
        const SkPoint jump = pivot - tip.pivot;
        if (step == 0) {
            tip = {target, {0, 0}, pivot, 0, 0};
            continue;
        }
        const SkPoint from = tip.at;
        SkPoint pulled{0, 0};
        if (jump.length() > length * 0.5f) tip.at += jump;
        else pulled = jump * (float)kHz;
        const double seconds = step * (double)kStep;
        const float gust = 0.6f + 0.28f * (float)std::sin(seconds * 2.1 + i * 0.35) + 0.12f * (float)std::sin(seconds * 6.7 + i * 1.7);
        const SkPoint push = (target - tip.at) * stiffness - (tip.speed - pulled) * damping - tip.speed * drag + SkPoint{wind * gust * length, gravity * length};
        tip.speed += push * kStep;
        const SkPoint next = local.mapPoint(tip.at + tip.speed * kStep) - start;
        float lag = next.length() > 1e-4f ? Wrapped(std::atan2(next.fY, next.fX) - std::atan2(reach.fY, reach.fX)) : tip.lag;
        tip.lag = std::clamp(lag, -limit, limit);
        pose[i] = Placed(joints, pose, i, t, tip.lag);
        tip.at = scene.mapPoint(pose[i].at);
        tip.speed = pulled == SkPoint{0, 0} && jump.length() > length * 0.5f ? SkPoint{0, 0} : (tip.at - from) * (float)kHz;
        const SkPoint own = tip.speed - pulled;
        if (own.length() > length * 40) tip.speed = pulled + own * (length * 40 / own.length());
        tip.pivot = pivot;
    }
}

std::vector<float> Lags(const std::vector<Joint>& joints, const LayerEffect& e, const Layer& layer, const std::vector<Layer>& layers, const Layer& placed,
                        double timeMs) {
    std::vector<float> lags(joints.size(), 0.0f);
    const double tick = (layer.steppedMs(timeMs) - layer.startTime) / kStepMs;
    if (!(tick >= 0 && tick <= kMaxSteps)) return lags;
    const Forces forces{Named(e, "stiffness"), Named(e, "damping"), Named(e, "gravity"), Named(e, "drag"), Named(e, "wind"), Named(e, "limit")};
    thread_local std::vector<Swing> cache;
    Swing fresh;
    Swing* swing = &fresh;
    if (e.live) {
        std::erase_if(cache, [](const Swing& s) { return s.live.expired(); });
        auto found = std::find_if(cache.begin(), cache.end(), [&](const Swing& s) { return s.live.lock() == e.live; });
        if (found == cache.end()) {
            cache.emplace_back().live = e.live;
            found = std::prev(cache.end());
        }
        swing = &*found;
    }
    const int target = (int)std::ceil(tick - 1e-6);
    if (swing->tips.size() != joints.size()) { swing->tips.assign(joints.size(), {}); swing->marks.clear(); swing->step = -1; }
    if (target < swing->step) {
        const int mark = std::min(target / kMarkEvery, (int)swing->marks.size() - 1);
        if (mark < 0) { swing->step = -1; swing->tips.assign(joints.size(), {}); }
        else { swing->step = mark * kMarkEvery; swing->tips = swing->marks[mark]; }
    }
    while (swing->step < target) {
        Advance(joints, forces, layer, layers, placed, swing);
        if (swing->step % kMarkEvery == 0 && swing->step / kMarkEvery == (int)swing->marks.size()) swing->marks.push_back(swing->tips);
    }
    const float late = (float)std::clamp(target - tick, 0.0, 1.0);
    for (size_t i = 0; i < joints.size(); i++) lags[i] = swing->tips[i].lag + Wrapped(swing->tips[i].before - swing->tips[i].lag) * late;
    return lags;
}

struct Weights {
    uint64_t key = 0;
    std::vector<float> values;
    std::vector<uint8_t> shown;
};

uint64_t Mix(uint64_t key, const void* data, size_t size) {
    const uint8_t* bytes = (const uint8_t*)data;
    for (size_t i = 0; i < size; i++) key = (key ^ bytes[i]) * 1099511628211ull;
    return key;
}

float ToSegment(SkPoint p, SkPoint a, SkPoint b) {
    const SkPoint d = b - a;
    const float length = d.dot(d);
    return SkPoint::Distance(p, a + d * (length > 1e-6f ? std::clamp((p - a).dot(d) / length, 0.0f, 1.0f) : 0.0f));
}

const Weights& WeightsFor(const std::vector<Bone>& bones, const SkMatrix& placed, const SkRect& area, const Grid& grid, const std::vector<uint8_t>& mask,
                          float softness, float reach) {
    const int columns = grid.across + 3, rows = grid.down + 3;
    std::vector<uint8_t> solid((size_t)(columns - 1) * (rows - 1), 0);
    for (int y = 0; y < grid.down; y++) for (int x = 0; x < grid.across; x++) {
        uint8_t most = 0;
        for (int v = 0; v < kMaskCell; v++) for (int u = 0; u < kMaskCell; u++)
            most = std::max(most, mask[(((size_t)y * kMaskCell + v) * grid.across * kMaskCell + x * kMaskCell + u) * 4 + 3]);
        solid[(size_t)(y + 1) * (columns - 1) + x + 1] = most > 6;
    }
    std::vector<SkPoint> ends;
    for (const Bone& b : bones) { ends.push_back(placed.mapPoint(b.from)); ends.push_back(placed.mapPoint(b.to)); }
    uint64_t key = Mix(1469598103934665603ull, solid.data(), solid.size());
    key = Mix(key, ends.data(), ends.size() * sizeof(SkPoint));
    key = Mix(key, &area, sizeof(area));
    key = Mix(key, &grid, sizeof(grid));
    key = Mix(key, &softness, sizeof(softness));
    key = Mix(key, &reach, sizeof(reach));
    thread_local std::array<Weights, 4> cache;
    const auto known = std::find_if(cache.begin(), cache.end(), [&](const Weights& w) { return w.key == key && !w.values.empty(); });
    if (known != cache.end()) {
        std::rotate(cache.begin(), known, std::next(known));
        return cache.front();
    }
    std::rotate(cache.begin(), std::prev(cache.end()), cache.end());
    Weights& out = cache.front();
    out.key = key;
    const int count = columns * rows;
    const auto cellSolid = [&](int x, int y) { return x >= 0 && y >= 0 && x < columns - 1 && y < rows - 1 && solid[(size_t)y * (columns - 1) + x]; };
    out.shown.assign(solid.size(), 0);
    for (int y = 0; y < rows - 1; y++) for (int x = 0; x < columns - 1; x++)
        for (int v = -1; v <= 1; v++) for (int u = -1; u <= 1; u++) if (cellSolid(x + u, y + v)) out.shown[(size_t)y * (columns - 1) + x] = 1;
    const auto spot = [&](int i) { return SkPoint{area.left() + (i % columns - 1) * grid.cell, area.top() + (i / columns - 1) * grid.cell}; };
    std::vector<uint8_t> inside(count, 0);
    for (int i = 0; i < count; i++) {
        const int x = i % columns, y = i / columns;
        inside[i] = cellSolid(x, y) || cellSolid(x - 1, y) || cellSolid(x, y - 1) || cellSolid(x - 1, y - 1);
    }
    const float power = 4 - 2.4f * std::clamp(softness, 0.0f, 1.0f), floor = grid.cell * grid.cell * 0.04f;
    const size_t parts = bones.size() + 1;
    std::vector<float> widths;
    std::vector<int> anchors;
    for (size_t b = 0; b < bones.size(); b++) {
        widths.push_back((bones[b].span > 0 ? placed.mapRadius(bones[b].span) : std::min(area.width(), area.height()) * 0.25f) * 1.5f * std::clamp(reach, 0.05f, 20.0f));
        if (bones[b].anchor) anchors.push_back((int)b);
    }
    out.values.assign((size_t)count * parts, 0.0f);
    std::vector<float> straight(count), along(count);
    using Node = std::pair<float, int>;
    for (size_t b = 0; b < bones.size(); b++) {
        if (bones[b].anchor) continue;
        float nearest = std::numeric_limits<float>::max();
        for (int i = 0; i < count; i++) {
            straight[i] = ToSegment(spot(i), ends[b * 2], ends[b * 2 + 1]);
            along[i] = std::numeric_limits<float>::max();
            if (inside[i]) nearest = std::min(nearest, straight[i]);
        }
        std::priority_queue<Node, std::vector<Node>, std::greater<Node>> open;
        for (int i = 0; i < count; i++) if (inside[i] && straight[i] <= std::max(nearest, grid.cell * 0.75f) + 1e-3f) { along[i] = straight[i]; open.push({along[i], i}); }
        while (!open.empty()) {
            const auto [length, i] = open.top();
            open.pop();
            if (length > along[i]) continue;
            const int x = i % columns, y = i / columns;
            for (int v = -1; v <= 1; v++) for (int u = -1; u <= 1; u++) {
                if ((!u && !v) || x + u < 0 || y + v < 0 || x + u >= columns || y + v >= rows) continue;
                const bool passable = u && v ? cellSolid(x + std::min(u, 0), y + std::min(v, 0))
                                 : u ? cellSolid(x + std::min(u, 0), y) || cellSolid(x + std::min(u, 0), y - 1)
                                     : cellSolid(x, y + std::min(v, 0)) || cellSolid(x - 1, y + std::min(v, 0));
                if (!passable) continue;
                const int n = i + v * columns + u;
                const float next = length + grid.cell * (u && v ? 1.41421356f : 1.0f);
                if (next < along[n]) { along[n] = next; open.push({next, n}); }
            }
        }
        for (int i = 0; i < count; i++) {
            if (!inside[i]) continue;
            const float detour = along[i] == std::numeric_limits<float>::max() ? 8.0f : along[i] / std::max(straight[i], grid.cell);
            const float far = std::clamp((detour - 1.1f) / 0.4f, 0.0f, 1.0f), blend = far * far * (3 - 2 * far);
            const float d = straight[i] + (std::min(along[i], std::max(straight[i], grid.cell) * 8) - straight[i]) * blend;
            out.values[(size_t)i * parts + b] = 1 / std::pow(d * d + floor, power);
        }
    }
    for (int i = 0; i < count; i++) {
        if (!inside[i]) continue;
        float* w = &out.values[(size_t)i * parts];
        float sum = 0, wide = 0;
        for (size_t b = 0; b < bones.size(); b++) { sum += w[b]; wide += w[b] * widths[b]; }
        if (!(sum > 0) || !std::isfinite(wide)) { std::fill(w, w + parts, 0.0f); w[bones.size()] = 1; continue; }
        const float radius = wide / sum;
        int held = (int)bones.size();
        float close = std::numeric_limits<float>::max();
        for (int a : anchors) {
            const float d = SkPoint::Distance(spot(i), ends[(size_t)a * 2]) * 0.4f;
            w[a] = 1 / std::pow(d * d + floor, power);
            if (d < close) { close = d; held = a; }
        }
        const float d = std::min(close, radius);
        w[held] = 1 / std::pow(d * d + floor, power);
        for (int a : anchors) sum += w[a];
        if (anchors.empty()) sum += w[held];
        float kept = 0;
        for (size_t b = 0; b < parts; b++) kept += w[b] = std::max(0.0f, w[b] / sum - 0.02f);
        for (size_t b = 0; b < parts; b++) w[b] /= kept;
    }
    for (int i = 0; i < count; i++) {
        if (inside[i]) continue;
        float* w = &out.values[(size_t)i * parts];
        int used = 0;
        const int x = i % columns, y = i / columns;
        for (int v = -1; v <= 1; v++) for (int u = -1; u <= 1; u++) {
            if (x + u < 0 || y + v < 0 || x + u >= columns || y + v >= rows) continue;
            const int n = i + v * columns + u;
            if (!inside[n]) continue;
            for (size_t b = 0; b < parts; b++) w[b] += out.values[(size_t)n * parts + b];
            used++;
        }
        if (used) for (size_t b = 0; b < parts; b++) w[b] /= used;
        else w[bones.size()] = 1;
    }
    return out;
}

}

bool Swings(const LayerEffect& e, float t) {
    return Read(Named(e, "physics"), 0, t, 0) >= 0.5f;
}

std::vector<Bone> Pose(const LayerEffect& e, const Layer& layer, const std::vector<Layer>& layers, const Layer& placed, double timeMs) {
    std::vector<Joint> joints = Joints(e);
    if (joints.empty()) return {};
    const float t = layer.localTime(timeMs);
    const float physics = Read(Named(e, "physics"), 0, 0, 0);
    for (Joint& j : joints) j.loose = j.parent >= 0 && physics >= 0.5f && (j.loose || physics >= 1.5f);
    std::vector<float> lags;
    if (std::any_of(joints.begin(), joints.end(), [](const Joint& j) { return j.loose; })) lags = Lags(joints, e, layer, layers, placed, timeMs);
    std::vector<Posed> pose(joints.size());
    std::vector<float> turned(joints.size());
    std::vector<Bone> bones;
    std::vector<int> below(joints.size(), 0), only(joints.size(), -1);
    for (size_t i = 0; i < joints.size(); i++) if (joints[i].parent >= 0) { below[joints[i].parent]++; only[joints[i].parent] = (int)i; }
    const auto length = [&](int i) { return SkPoint::Distance(joints[i].rest, joints[joints[i].parent].rest); };
    const auto span = [&](int i) {
        float run = length(i);
        for (int up = joints[i].parent; joints[up].parent >= 0 && below[up] == 1; up = joints[up].parent) run += length(up);
        for (int down = i; below[down] == 1; down = only[down]) run += length(only[down]);
        return std::max(length(i), run / 2);
    };
    for (size_t i = 0; i < joints.size(); i++) {
        const Joint& j = joints[i];
        pose[i] = Placed(joints, pose, i, t, lags.empty() ? 0 : lags[i]);
        const float up = j.parent < 0 ? 0 : pose[j.parent].angle;
        turned[i] = (j.parent < 0 ? 0 : turned[j.parent]) + Wrapped(pose[i].angle - up);
        if (j.parent >= 0) bones.push_back({joints[j.parent].rest, j.rest, pose[j.parent].at, turned[i], pose[i].stretch, j.order, span((int)i)});
        else bones.push_back({j.rest, j.rest, pose[i].at, turned[i], 1, j.order, 0, !j.leaf});
    }
    return bones;
}

bool Moved(const std::vector<Bone>& bones) {
    return std::any_of(bones.begin(), bones.end(), [](const Bone& b) {
        return std::fabs(Wrapped(b.angle)) > 1e-5f || SkPoint::Distance(b.from, b.at) > 1e-3f || std::fabs(b.stretch - 1) > 1e-4f;
    });
}

Grid GridFor(const SkRect& area, int detail) {
    Grid g;
    g.cell = std::max(std::max(area.width(), area.height()) / (float)std::clamp(detail, 8, 96), 0.5f);
    g.across = std::max(1, (int)std::ceil(area.width() / g.cell - 1e-3f));
    g.down = std::max(1, (int)std::ceil(area.height() / g.cell - 1e-3f));
    return g;
}

void Draw(SkCanvas* canvas, const std::vector<Bone>& bones, const SkMatrix& placed, const SkRect& area, const Grid& grid, const std::vector<uint8_t>& mask,
          float softness, float reach, const sk_sp<SkPicture>& picture) {
    SkMatrix local;
    if (bones.empty() || !picture || !placed.invert(&local) || mask.size() != (size_t)grid.across * grid.down * kMaskCell * kMaskCell * 4) return;
    const Weights& weights = WeightsFor(bones, placed, area, grid, mask, softness, reach);
    const size_t parts = bones.size() + 1;
    using Complex = std::complex<float>;
    struct Turn { Complex half, shift; SkPoint along; float length, grow; };
    std::vector<Turn> turns;
    for (const Bone& b : bones) {
        const Complex half = std::polar(1.0f, b.angle / 2);
        const Complex moved = Complex(b.at.fX, b.at.fY) - half * half * Complex(b.from.fX, b.from.fY);
        SkPoint along = b.to - b.from;
        const float length = along.length();
        if (length > 1e-4f) along *= 1 / length;
        turns.push_back({half, moved / half, along, length, b.stretch - 1});
    }
    const int columns = grid.across + 3, rows = grid.down + 3, count = columns * rows;
    struct Cell { int order; int bone; int at; };
    std::vector<Cell> cells;
    std::vector<SkPoint> positions(count), texture(count);
    for (int i = 0; i < count; i++) {
        const SkPoint from = {area.left() + (i % columns - 1) * grid.cell, area.top() + (i / columns - 1) * grid.cell};
        const SkPoint rest = local.mapPoint(from);
        const float* w = &weights.values[(size_t)i * parts];
        Complex half = w[bones.size()], shift = 0;
        SkPoint grown = rest;
        for (size_t b = 0; b < bones.size(); b++) {
            if (w[b] < 1e-5f) continue;
            const Turn& turn = turns[b];
            half += w[b] * turn.half;
            shift += w[b] * turn.shift;
            if (turn.grow != 0) grown += turn.along * (w[b] * turn.grow * std::clamp((rest - bones[b].from).dot(turn.along), 0.0f, turn.length));
        }
        const float size = std::norm(half);
        const Complex to = size > 1e-8f ? half * (half * Complex(grown.fX, grown.fY) + shift) / size : Complex(rest.fX, rest.fY);
        texture[i] = from - SkPoint{area.left(), area.top()};
        positions[i] = placed.mapPoint({to.real(), to.imag()});
        if (!positions[i].isFinite()) positions[i] = from;
    }
    for (int y = 0; y < rows - 1; y++) for (int x = 0; x < columns - 1; x++) {
        const size_t cell = (size_t)y * (columns - 1) + x;
        if (!weights.shown[cell]) continue;
        const int at = y * columns + x;
        int most = -1;
        float best = -1;
        for (size_t b = 0; b < parts; b++) {
            float sum = 0;
            for (int corner : {at, at + 1, at + columns, at + columns + 1}) sum += weights.values[(size_t)corner * parts + b];
            if (sum > best) { best = sum; most = b == bones.size() ? -1 : (int)b; }
        }
        cells.push_back({most < 0 ? 0 : bones[most].order, most, at});
    }
    if (cells.empty()) return;
    std::stable_sort(cells.begin(), cells.end(), [](const Cell& a, const Cell& b) { return a.order != b.order ? a.order < b.order : a.bone < b.bone; });
    std::vector<uint16_t> indices;
    indices.reserve(cells.size() * 6);
    for (const Cell& c : cells) for (int corner : {c.at, c.at + 1, c.at + columns, c.at + 1, c.at + columns + 1, c.at + columns}) indices.push_back((uint16_t)corner);
    const sk_sp<SkVertices> mesh = SkVertices::MakeCopy(SkVertices::kTriangles_VertexMode, count, positions.data(), texture.data(), nullptr, (int)indices.size(), indices.data());
    SkPaint paint;
    paint.setShader(picture->makeShader(SkTileMode::kDecal, SkTileMode::kDecal, SkFilterMode::kLinear, nullptr, &area));
    canvas->drawVertices(mesh, SkBlendMode::kSrc, paint);
}

}
