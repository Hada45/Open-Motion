#include <algorithm>
#include <array>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <functional>
#include <iterator>
#include <map>
#include <mutex>
#include <type_traits>

#include "include/core/SkCanvas.h"
#include "include/core/SkColorFilter.h"
#include "include/core/SkColorSpace.h"
#include "include/core/SkSurface.h"
#include "include/effects/SkRuntimeEffect.h"
#include "include/core/SkImage.h"
#include "include/core/SkPaint.h"
#include "include/core/SkShader.h"
#include "include/core/SkVertices.h"
#include "depth.h"
#include "scene.h"

namespace am {
namespace {

constexpr float kRadians = 3.14159265f / 180;
constexpr float kNear = 1;

std::map<std::string, std::shared_ptr<const Model>>& Models() {
    thread_local std::map<std::string, std::shared_ptr<const Model>> models;
    return models;
}

struct Face {
    float depth;
    int index;
    bool back;
    int clipped;
};

struct ClipVertex {
    SkV4 clip;
    SkV3 normal, world;
    SkV2 uv;
    uint32_t color;
};

struct ClipTri {
    ClipVertex v[3];
    int slot, part;
};

SkM44 Spin(const Layer& l, double timeMs) {
    const float seconds = (float)((l.steppedMs(timeMs) - l.startTime) / 1000);
    return SkM44::Rotate({0, 1, 0}, -l.value("spin", 0, l.localTime(timeMs), 0) * seconds * kRadians);
}

bool AnimMoves(const Anim& a) {
    return a.keys.size() >= 2 || a.hasLead;
}

bool LayerMoves(const Layer& l) {
    const Layer* cur = l.sight.layer ? l.sight.layer : &l;
    for (int depth = 0; cur && depth < 16; depth++) {
        if (AnimMoves(cur->location) || AnimMoves(cur->rotation) || AnimMoves(cur->tilt) || AnimMoves(cur->pivot)) return true;
        for (const Property& p : cur->props) {
            if (p.name == "spin" && (AnimMoves(p.anim) || p.anim.get(0, 0, 0) != 0)) return true;
        }
        if (cur->parent == 0 || !l.sight.layers) break;
        const Layer* next = nullptr;
        for (const Layer& other : *l.sight.layers) if (other.id == cur->parent) { next = &other; break; }
        cur = next;
    }
    return false;
}

SkM44 LayerFrame(const Layer& l, double timeMs, float baseSize, const SkV3& origin, const SkM44& norm, const SkM44& invNorm) {
    Placement p;
    if (l.sight.layers && l.sight.layer) p = EffectivePlacement(*l.sight.layers, *l.sight.layer, timeMs);
    const float inv = baseSize > 1e-4f ? 0.35f / baseSize : 0.35f;
    const SkM44 pose = SkM44::Translate((p.location.fX - origin.x) * inv, (p.location.fY - origin.y) * inv, (p.z - origin.z) * inv) *
                       SkM44::Rotate({0, 0, 1}, p.rotation * kRadians) * p.tilt * SkM44::Scale(p.scale.fX < 0 ? -1 : 1, p.scale.fY < 0 ? -1 : 1, 1) *
                       Spin(l, timeMs);
    return invNorm * pose * norm;
}

uint32_t LerpColor(uint32_t a, uint32_t b, float t) {
    auto ch = [&](int shift) {
        const float ca = (float)((a >> shift) & 0xff), cb = (float)((b >> shift) & 0xff);
        return (uint32_t)std::clamp((int)std::lround(ca + (cb - ca) * t), 0, 255) << shift;
    };
    return ch(24) | ch(16) | ch(8) | ch(0);
}

ClipVertex LerpVertex(const ClipVertex& a, const ClipVertex& b, float t) {
    ClipVertex out;
    out.clip = {a.clip.x + (b.clip.x - a.clip.x) * t, a.clip.y + (b.clip.y - a.clip.y) * t,
                a.clip.z + (b.clip.z - a.clip.z) * t, a.clip.w + (b.clip.w - a.clip.w) * t};
    out.normal = {a.normal.x + (b.normal.x - a.normal.x) * t, a.normal.y + (b.normal.y - a.normal.y) * t,
                  a.normal.z + (b.normal.z - a.normal.z) * t};
    out.world = {a.world.x + (b.world.x - a.world.x) * t, a.world.y + (b.world.y - a.world.y) * t,
                 a.world.z + (b.world.z - a.world.z) * t};
    out.uv = {a.uv.x + (b.uv.x - a.uv.x) * t, a.uv.y + (b.uv.y - a.uv.y) * t};
    out.color = LerpColor(a.color, b.color, t);
    return out;
}

constexpr float kOnPlane = 1e-5f, kSmall = 0.02f, kCoarse = 0.05f;
constexpr size_t kLeaf = 512, kCandidates = 24, kSample = 48, kPosedFaces = 16384;
constexpr float kBend = 0.75f;
constexpr int kPieces = 16;
constexpr size_t kMostPieces = 1 << 21;

using Plane = std::array<float, 4>;

struct Node {
    Plane plane;
    int first, count, front, back;
};

struct Tree {
    Model mesh;
    std::vector<Node> nodes;
    std::vector<int> faces, uncut;
};

std::shared_ptr<const Tree> Build(const Model& source, const float* positions, const float* normals, float small = kSmall) {
    auto tree = std::make_shared<Tree>();
    Model& m = tree->mesh;
    const size_t count = source.positions.size() / 3, faces = source.triangles.size() / 3;
    m.positions.assign(positions, positions + count * 3);
    m.normals.assign(normals, normals + count * 3);
    m.uvs = source.uvs;
    m.colors = source.colors;
    m.twoSided = source.twoSided;
    auto at = [&](int v) { return SkV3{m.positions[v * 3], m.positions[v * 3 + 1], m.positions[v * 3 + 2]}; };
    std::vector<Plane> planes;
    std::vector<int> all;
    for (size_t t = 0; t < faces; t++) {
        const int* c = &source.triangles[t * 3];
        double corner[3][3], n[3];
        for (int i = 0; i < 3; i++) for (int j = 0; j < 3; j++) corner[i][j] = m.positions[c[i] * 3 + j];
        const double u[3] = {corner[1][0] - corner[0][0], corner[1][1] - corner[0][1], corner[1][2] - corner[0][2]};
        const double w[3] = {corner[2][0] - corner[0][0], corner[2][1] - corner[0][1], corner[2][2] - corner[0][2]};
        n[0] = u[1] * w[2] - u[2] * w[1];
        n[1] = u[2] * w[0] - u[0] * w[2];
        n[2] = u[0] * w[1] - u[1] * w[0];
        const double length = std::sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]);
        if (!(length > 1e-6 * std::sqrt((u[0] * u[0] + u[1] * u[1] + u[2] * u[2]) * (w[0] * w[0] + w[1] * w[1] + w[2] * w[2]))) || !std::isfinite(length)) continue;
        all.push_back((int)planes.size());
        planes.push_back({(float)(n[0] / length), (float)(n[1] / length), (float)(n[2] / length),
                          (float)(-(n[0] * corner[0][0] + n[1] * corner[0][1] + n[2] * corner[0][2]) / length)});
        m.triangles.insert(m.triangles.end(), c, c + 3);
        m.slots.push_back(source.slots[t]);
        tree->uncut.push_back((int)tree->uncut.size());
        if (!source.parts.empty()) m.parts.push_back(source.parts[t]);
    }
    const size_t limit = all.size() * 6 + 65536;
    size_t budget = all.size() * 1024 + 1048576;
    auto large = [&](int t, float small) {
        for (int e = 0; e < 3; e++) {
            const SkV3 edge = at(m.triangles[t * 3 + e]) - at(m.triangles[t * 3 + (e + 1) % 3]);
            if (edge.lengthSquared() > small * small) return true;
        }
        return false;
    };
    auto side = [&](int t, const Plane& p, float d[3]) {
        budget -= budget > 0;
        int front = 0, back = 0;
        for (int i = 0; i < 3; i++) {
            const int v = m.triangles[t * 3 + i];
            d[i] = p[0] * m.positions[v * 3] + p[1] * m.positions[v * 3 + 1] + p[2] * m.positions[v * 3 + 2] + p[3];
            if (d[i] > kOnPlane) front++;
            else if (d[i] < -kOnPlane) back++;
            else d[i] = 0;
        }
        return front && back ? 2 : front ? 1 : back ? -1 : 0;
    };
    auto cut = [&](int a, int b, float da, float db) {
        if (a > b) {
            std::swap(a, b);
            std::swap(da, db);
        }
        const float f = da / (da - db);
        for (int i = 0; i < 3; i++) m.positions.push_back(m.positions[a * 3 + i] + (m.positions[b * 3 + i] - m.positions[a * 3 + i]) * f);
        for (int i = 0; i < 3; i++) m.normals.push_back(m.normals[a * 3 + i] + (m.normals[b * 3 + i] - m.normals[a * 3 + i]) * f);
        for (int i = 0; i < 2; i++) m.uvs.push_back(m.uvs[a * 2 + i] + (m.uvs[b * 2 + i] - m.uvs[a * 2 + i]) * f);
        m.colors.push_back(LerpColor(m.colors[a], m.colors[b], f));
        return (int)m.colors.size() - 1;
    };
    auto split = [&](int t, const float d[3], std::vector<int>& front, std::vector<int>& back) {
        const int c[3] = {m.triangles[t * 3], m.triangles[t * 3 + 1], m.triangles[t * 3 + 2]};
        int sides[2][4], n[2] = {0, 0};
        for (int e = 0; e < 3; e++) {
            const int f = (e + 1) % 3;
            if (d[e] >= 0) sides[0][n[0]++] = c[e];
            if (d[e] <= 0) sides[1][n[1]++] = c[e];
            if ((d[e] > 0 && d[f] < 0) || (d[e] < 0 && d[f] > 0)) {
                const int v = cut(c[e], c[f], d[e], d[f]);
                sides[0][n[0]++] = v;
                sides[1][n[1]++] = v;
            }
        }
        for (int s = 0; s < 2; s++) {
            for (int j = 1; j + 1 < n[s]; j++) {
                (s ? back : front).push_back((int)planes.size());
                const Plane copy = planes[t];
                planes.push_back(copy);
                m.triangles.insert(m.triangles.end(), {sides[s][0], sides[s][j], sides[s][j + 1]});
                m.slots.push_back(m.slots[t]);
                tree->uncut.push_back(tree->uncut[t]);
                if (!m.parts.empty()) m.parts.push_back(m.parts[t]);
            }
        }
    };
    std::vector<float> keys;
    auto choose = [&](const std::vector<int>& tris, bool axes) {
        const size_t k = tris.size();
        const size_t made = std::min(kCandidates, k);
        size_t best = 0;
        long bestScore = -1, sampled = 0, least = 0;
        for (size_t c = 0; c < made && made > 1 && budget; c++) {
            const Plane& p = planes[tris[k * c / made]];
            long front = 0, back = 0, splits = 0;
            float d[3];
            for (size_t i = 0; i < k; i += std::max<size_t>(1, k / kSample)) {
                const int s = side(tris[i], p, d);
                front += s == 1;
                back += s == -1;
                splits += s == 2;
            }
            const long score = splits * 8 + std::labs(front - back);
            if (bestScore < 0 || score < bestScore) {
                bestScore = score;
                best = c;
                sampled = front + back + splits;
                least = std::min(front, back) + splits;
            }
        }
        if (k > 1 && (!budget || (axes && k > kLeaf && least * 16 < sampled))) {
            SkV3 lo{INFINITY, INFINITY, INFINITY}, hi{-INFINITY, -INFINITY, -INFINITY};
            for (int t : tris) {
                const SkV3 c = at(m.triangles[t * 3]) + at(m.triangles[t * 3 + 1]) + at(m.triangles[t * 3 + 2]);
                lo = {std::min(lo.x, c.x), std::min(lo.y, c.y), std::min(lo.z, c.z)};
                hi = {std::max(hi.x, c.x), std::max(hi.y, c.y), std::max(hi.z, c.z)};
            }
            const SkV3 extent = hi - lo;
            const int axis = extent.x >= extent.y && extent.x >= extent.z ? 0 : extent.y >= extent.z ? 1 : 2;
            keys.clear();
            for (int t : tris) keys.push_back(at(m.triangles[t * 3]).ptr()[axis] + at(m.triangles[t * 3 + 1]).ptr()[axis] + at(m.triangles[t * 3 + 2]).ptr()[axis]);
            std::nth_element(keys.begin(), keys.begin() + k / 2, keys.end());
            Plane p{0, 0, 0, -keys[k / 2] / 3};
            p[axis] = 1;
            return std::pair{p, -1};
        }
        return std::pair{planes[tris[k * best / made]], tris[k * best / made]};
    };
    struct Work {
        int parent;
        bool front, axes;
        std::vector<int> tris;
    };
    std::vector<Work> work;
    if (!all.empty()) work.push_back({-1, false, true, std::move(all)});
    while (!work.empty()) {
        Work w = std::move(work.back());
        work.pop_back();
        const int index = (int)tree->nodes.size();
        if (w.parent >= 0) (w.front ? tree->nodes[w.parent].front : tree->nodes[w.parent].back) = index;
        const auto [plane, splitter] = choose(w.tris, w.axes);
        Node node{plane, (int)tree->faces.size(), 0, -1, -1};
        std::vector<int> front, back;
        float d[3];
        for (int t : w.tris) {
            const int s = t == splitter ? 0 : side(t, plane, d);
            if (s == 0) tree->faces.push_back(t);
            else if (s == 1) front.push_back(t);
            else if (s == -1) back.push_back(t);
            else if (budget && m.triangles.size() / 3 < limit && large(t, splitter < 0 || m.triangles.size() / 3 > limit / 2 ? kCoarse : small)) split(t, d, front, back);
            else (d[0] + d[1] + d[2] > 0 ? front : back).push_back(t);
        }
        const size_t k = w.tris.size();
        if (!budget && std::max(front.size(), back.size()) == k) {
            for (std::vector<int>* same : {&front, &back}) {
                tree->faces.insert(tree->faces.end(), same->begin(), same->end());
                same->clear();
            }
        }
        node.count = (int)tree->faces.size() - node.first;
        tree->nodes.push_back(node);
        if (!back.empty()) work.push_back({index, false, w.axes && back.size() < k, std::move(back)});
        if (!front.empty()) work.push_back({index, true, w.axes && front.size() < k, std::move(front)});
    }
    return tree;
}

struct Cached {
    std::weak_ptr<const Model> model;
    std::vector<float> posed, turned, seen, seenTurned;
    std::shared_ptr<const Tree> tree;
    uint64_t used = 0;
};

std::map<std::pair<const Model*, int64_t>, Cached>& Trees() {
    thread_local std::map<std::pair<const Model*, int64_t>, Cached> trees;
    return trees;
}

uint64_t& TreeClock() {
    thread_local uint64_t clock = 0;
    return clock;
}

bool Eye(const SkM44& full, double eye[4]) {
    double r[3][4];
    for (int c = 0; c < 4; c++) {
        r[0][c] = full.rc(0, c);
        r[1][c] = full.rc(1, c);
        r[2][c] = full.rc(3, c);
    }
    auto minor = [&](int a, int b, int c) {
        return r[0][a] * (r[1][b] * r[2][c] - r[1][c] * r[2][b]) - r[0][b] * (r[1][a] * r[2][c] - r[1][c] * r[2][a]) +
               r[0][c] * (r[1][a] * r[2][b] - r[1][b] * r[2][a]);
    };
    eye[0] = minor(1, 2, 3);
    eye[1] = -minor(0, 2, 3);
    eye[2] = minor(0, 1, 3);
    eye[3] = -minor(0, 1, 2);
    const double reach = std::fabs(eye[0]) + std::fabs(eye[1]) + std::fabs(eye[2]);
    if (std::fabs(eye[3]) > reach * 1e-9) {
        for (int i = 0; i < 3; i++) eye[i] /= eye[3];
        eye[3] = 1;
    } else {
        const double toward = full.rc(2, 0) * eye[0] + full.rc(2, 1) * eye[1] + full.rc(2, 2) * eye[2];
        if (!(toward != 0)) return false;
        for (int i = 0; i < 3; i++) eye[i] *= toward > 0 ? -1 : 1;
        eye[3] = 0;
    }
    return std::isfinite(eye[0]) && std::isfinite(eye[1]) && std::isfinite(eye[2]);
}

void Arrange(const Tree& tree, const double eye[4], std::vector<int>* order) {
    order->reserve(tree.faces.size());
    std::vector<int> stack;
    if (!tree.nodes.empty()) stack.push_back(0);
    while (!stack.empty()) {
        const int at = stack.back();
        stack.pop_back();
        if (at < 0) {
            const Node& n = tree.nodes[~at];
            order->insert(order->end(), tree.faces.begin() + n.first, tree.faces.begin() + n.first + n.count);
            continue;
        }
        const Node& n = tree.nodes[at];
        const bool front = n.plane[0] * eye[0] + n.plane[1] * eye[1] + n.plane[2] * eye[2] + n.plane[3] * eye[3] > 0;
        const int nearer = front ? n.front : n.back, farther = front ? n.back : n.front;
        if (nearer >= 0) stack.push_back(nearer);
        if (n.count) stack.push_back(~at);
        if (farther >= 0) stack.push_back(farther);
    }
}

}

void SetModel(const std::string& uri, std::shared_ptr<const Model> model) {
    if (model) Models()[uri] = std::move(model);
    else Models().erase(uri);
    std::erase_if(Trees(), [](const auto& entry) { return entry.second.model.expired(); });
}

bool SetModelParts(Model* model, std::vector<int> parts, std::vector<int> ints, std::vector<float> floats) {
    const size_t faces = model->triangles.size() / 3, count = model->positions.size() / 3;
    if (parts.empty()) parts.assign(faces, -1);
    if (parts.size() != faces) return false;
    if (ints.empty() && floats.empty()) {
        model->parts = std::move(parts);
        return true;
    }
    if (ints.size() < 3) return false;
    const int bones = ints[0], joints = ints[1];
    if (bones <= 0 || joints <= 0 || bones > 65536 || joints > 65536 || (size_t)ints[2] != count) return false;
    const size_t b = (size_t)bones, j = (size_t)joints;
    if (ints.size() != 3 + 2 * b + j + 4 * count || floats.size() != 16 + 16 * b + 16 * j + 10 * count) return false;
    auto skin = std::make_shared<ModelSkin>();
    auto take = [](auto& from, size_t at, size_t n) { return std::vector<typename std::decay_t<decltype(from)>::value_type>(from.begin() + at, from.begin() + at + n); };
    skin->parents = take(ints, 3, b);
    skin->ids = take(ints, 3 + b, b);
    skin->jointBones = take(ints, 3 + 2 * b, j);
    skin->joints = take(ints, 3 + 2 * b + j, 4 * count);
    for (size_t i = 0; i < b; i++) if (skin->parents[i] < -1 || skin->parents[i] >= (int)i) return false;
    for (int bone : skin->jointBones) if (bone < 0 || bone >= bones) return false;
    for (int joint : skin->joints) if (joint < -1 || joint >= joints) return false;
    skin->normalise = SkM44::ColMajor(floats.data());
    skin->locals = take(floats, 16, 16 * b);
    skin->inverseBinds = take(floats, 16 + 16 * b, 16 * j);
    skin->bind = take(floats, 16 + 16 * b + 16 * j, 3 * count);
    skin->bindNormals = take(floats, 16 + 16 * b + 16 * j + 3 * count, 3 * count);
    skin->weights = take(floats, 16 + 16 * b + 16 * j + 6 * count, 4 * count);
    model->parts = std::move(parts);
    model->skin = std::move(skin);
    return true;
}

bool SetModelSurfaces(Model* model, const std::vector<float>& values) {
    constexpr size_t kValues = 14;
    if (values.size() % kValues || values.size() / kValues > 65536 || !std::all_of(values.begin(), values.end(), [](float v) { return std::isfinite(v); })) return false;
    model->surfaces.resize(values.size() / kValues);
    for (size_t i = 0; i < model->surfaces.size(); i++) {
        const float* v = &values[i * kValues];
        model->surfaces[i] = {v[0], v[1], {v[2], v[3], v[4]}, v[5], v[6], (int)v[7], v[8], (int)v[9], (int)v[10], (int)v[11], (int)v[12], v[13] > 0.5f};
    }
    return true;
}

namespace {

size_t BoneIndex(const ModelSkin& s, const std::string& name) {
    const size_t count = s.ids.size();
    if (name.size() < 8 || name.compare(0, 5, "bone.") != 0) return count;
    const size_t dot = name.size() - 2;
    if (name[dot] != '.' || name.back() < 'x' || name.back() > 'z') return count;
    char* end = nullptr;
    const long id = strtol(name.c_str() + 5, &end, 10);
    if (end != name.c_str() + dot) return count;
    return (size_t)(std::find(s.ids.begin(), s.ids.end(), (int)id) - s.ids.begin());
}

void SetTurn(SkV3& turn, char axis, float degrees) {
    (axis == 'x' ? turn.x : axis == 'y' ? turn.y : turn.z) = degrees;
}

SkM44 BoneLocal(const ModelSkin& s, size_t b, const SkV3& r) {
    SkM44 local = SkM44::ColMajor(&s.locals[b * 16]);
    if (r.x != 0 || r.y != 0 || r.z != 0)
        local = local * SkM44::Rotate({0, 0, 1}, r.z * kRadians) * SkM44::Rotate({0, 1, 0}, r.y * kRadians) * SkM44::Rotate({1, 0, 0}, r.x * kRadians);
    return local;
}

std::vector<SkM44> ExactBoneWorlds(const ModelSkin& s, const Layer& l, float t, bool* moved) {
    const size_t count = s.parents.size();
    std::vector<SkV3> turn(count, SkV3{0, 0, 0});
    bool posed = false;
    for (const Property& p : l.props) {
        const size_t bone = BoneIndex(s, p.name);
        if (bone == count) continue;
        const float degrees = p.anim.get(0, t, 0);
        if (!std::isfinite(degrees) || degrees == 0) continue;
        SetTurn(turn[bone], p.name.back(), degrees);
        posed = true;
        if (moved) *moved = true;
    }
    if (moved && !posed) return {};
    std::vector<SkM44> worlds(count);
    for (size_t b = 0; b < count; b++) {
        const SkM44 local = BoneLocal(s, b, turn[b]);
        worlds[b] = s.parents[b] >= 0 ? worlds[(size_t)s.parents[b]] * local : local;
    }
    return worlds;
}

constexpr int kSpringHz = 120;
constexpr float kSpringStep = 1.f / kSpringHz;
constexpr double kSpringStepsPerMs = kSpringHz / 1000.0;
constexpr int kMaxSpringSteps = 180 * kSpringHz;
using Matrix = std::array<float, 16>;

void NormalizeRotation(Matrix& m, const Matrix& target) {
    const auto column = [](const Matrix& a, int i) { return SkV3{a[i], a[i + 1], a[i + 2]}; };
    const SkV3 x = column(m, 0).normalize();
    const SkV3 y = (column(m, 4) - x * x.dot(column(m, 4))).normalize();
    const SkV3 z = x.cross(y);
    if (!(z.dot(z) > 0.5f)) return;
    const SkV3 tx = column(target, 0), ty = column(target, 4), tz = column(target, 8);
    const SkV3 axes[] = {x * tx.length(), y * ty.length(), z * std::copysign(tz.length(), tx.cross(ty).dot(tz))};
    for (int c = 0; c < 3; c++) {
        m[c * 4] = axes[c].x;
        m[c * 4 + 1] = axes[c].y;
        m[c * 4 + 2] = axes[c].z;
    }
}

struct BoneSpring {
    Matrix value{}, velocity{};

    SkM44 advance(const SkM44& targetWorld, const LiveBoneDynamics& settings) {
        Matrix target;
        targetWorld.getColMajor(target.data());
        for (int i : {0, 1, 2, 4, 5, 6, 8, 9, 10, 12, 13, 14}) {
            velocity[i] += (settings.stiffness * (target[i] - value[i]) - settings.damping * velocity[i]) * kSpringStep;
            value[i] += velocity[i] * kSpringStep;
        }
        if (value == target) return targetWorld;
        Matrix pose = value;
        NormalizeRotation(pose, target);
        return SkM44::ColMajor(pose.data());
    }
};

struct BoneTrack {
    size_t property, bone;
    char axis;
};

struct SpringState {
    std::weak_ptr<const LiveBoneDynamics> settings;
    std::weak_ptr<const ModelSkin> skin;
    int step = -1;
    int historyWidth = 0, historyLength = 0;
    double delaySteps = 0;
    bool layerMoves = false;
    float baseSize = 200;
    SkV3 origin{0, 0, 0};
    SkM44 invNorm;
    std::vector<BoneTrack> tracks;
    std::vector<int> springIndex, historyIndex;
    std::vector<BoneSpring> springs;
    std::vector<SkV3> turns;
    std::vector<SkM44> worlds, history;

    void bind(const Layer& l, const std::shared_ptr<const ModelSkin>& s) {
        settings = l.liveBones;
        skin = s;
        const size_t count = s->parents.size();
        std::vector<bool> keyed(count), animated(count);
        for (size_t i = 0; i < l.props.size(); i++) {
            const Property& p = l.props[i];
            const size_t bone = BoneIndex(*s, p.name);
            if (bone == count) continue;
            tracks.push_back({i, bone, p.name.back()});
            if (p.anim.keys.size() >= 2 || p.anim.hasLead) keyed[bone] = true;
        }
        layerMoves = LayerMoves(l) && s->normalise.invert(&invNorm);
        if (layerMoves) {
            baseSize = std::max(std::fabs(l.value("size", 0, 0, 200)), 1.0f);
            if (l.sight.layers && l.sight.layer) {
                const Placement p0 = EffectivePlacement(*l.sight.layers, *l.sight.layer, l.startTime);
                origin = {p0.location.fX, p0.location.fY, p0.z};
            }
        }
        delaySteps = l.liveBones->delayMs * kSpringStepsPerMs;
        springIndex.assign(count, -1);
        historyIndex.assign(count, -1);
        for (size_t b = 0; b < count; b++) {
            const int parent = s->parents[b];
            const bool movingParent = parent >= 0 && (animated[parent] || layerMoves);
            animated[b] = keyed[b] || movingParent;
            if (!movingParent || keyed[b]) continue;
            springIndex[b] = (int)springs.size();
            springs.emplace_back();
            if (delaySteps > 0 && historyIndex[parent] < 0) historyIndex[parent] = historyWidth++;
        }
        historyLength = (int)std::ceil(delaySteps) + 1;
        history.resize((size_t)historyLength * historyWidth);
        turns.resize(count);
        worlds.resize(count);
    }

    void sampleTurns(const Layer& l, float t) {
        std::fill(turns.begin(), turns.end(), SkV3{0, 0, 0});
        for (const auto& [property, bone, axis] : tracks) {
            const float degrees = l.props[property].anim.get(0, t, 0);
            if (std::isfinite(degrees) && degrees != 0) SetTurn(turns[bone], axis, degrees);
        }
    }

    SkM44& past(int tick, int bone) {
        return history[(size_t)(tick % historyLength) * historyWidth + historyIndex[bone]];
    }

    SkM44 delayedParent(int parent) {
        if (delaySteps == 0) return worlds[parent];
        const double at = std::max(0.0, step - delaySteps);
        const int before = (int)at;
        const float fraction = (float)(at - before);
        if (fraction == 0) return past(before, parent);
        Matrix a, b;
        past(before, parent).getColMajor(a.data());
        past(before + 1, parent).getColMajor(b.data());
        for (size_t i = 0; i < a.size(); i++) a[i] = std::lerp(a[i], b[i], fraction);
        return SkM44::ColMajor(a.data());
    }

    void advance(const ModelSkin& s, const Layer& l, int tick, float t, double stepMs) {
        step = tick;
        sampleTurns(l, t);
        const SkM44 frame = layerMoves ? LayerFrame(l, stepMs, baseSize, origin, s.normalise, invNorm) : SkM44();
        for (size_t b = 0; b < worlds.size(); b++) {
            const int parent = s.parents[b];
            const int spring = springIndex[b];
            const SkM44 local = BoneLocal(s, b, turns[b]);
            if (tick > 0 && spring >= 0) {
                worlds[b] = springs[spring].advance(delayedParent(parent) * local, *l.liveBones);
            } else {
                worlds[b] = parent >= 0 ? worlds[parent] * local : (layerMoves ? frame * local : local);
                if (spring >= 0) {
                    worlds[b].getColMajor(springs[spring].value.data());
                    springs[spring].velocity = {};
                }
            }
            if (historyIndex[b] >= 0) past(tick, (int)b) = worlds[b];
        }
    }
};

std::vector<SkM44> BoneWorlds(const std::shared_ptr<const ModelSkin>& skin, const Layer& l, float t, double timeMs, bool* moved) {
    const ModelSkin& s = *skin;
    if (!l.liveBones) return ExactBoneWorlds(s, l, t, moved);
    const double length = (double)l.endTime - l.startTime;
    const double stepped = l.steppedMs(timeMs);
    const double elapsed = stepped - l.startTime;
    const double tick = elapsed * kSpringStepsPerMs;
    if (!(length > 0 && tick >= 0 && tick <= kMaxSpringSteps)) return ExactBoneWorlds(s, l, t, moved);

    thread_local std::vector<SpringState> cache;
    std::erase_if(cache, [](const SpringState& c) { return c.settings.expired() || c.skin.expired(); });
    auto found = std::find_if(cache.begin(), cache.end(), [&](const SpringState& c) { return c.settings.lock() == l.liveBones && c.skin.lock() == skin; });
    if (found == cache.end()) {
        cache.emplace_back().bind(l, skin);
        found = std::prev(cache.end());
    }
    SpringState& state = *found;
    if (state.springs.empty()) return ExactBoneWorlds(s, l, t, moved);

    const int target = (int)tick;
    if (target < state.step) state.step = -1;
    for (int step = state.step + 1; step <= target; step++)
        state.advance(s, l, step, (float)(step / (kSpringStepsPerMs * length)), l.startTime + step / kSpringStepsPerMs);
    if (moved) *moved = true;
    std::vector<SkM44> pose = state.worlds;
    if (state.layerMoves) {
        SkM44 invFrame;
        if (LayerFrame(l, stepped, state.baseSize, state.origin, s.normalise, state.invNorm).invert(&invFrame)) {
            for (SkM44& w : pose) w = invFrame * w;
        }
    }
    state.sampleTurns(l, t);
    for (size_t b = 0; b < pose.size(); b++) {
        if (state.springIndex[b] >= 0) continue;
        const SkM44 local = BoneLocal(s, b, state.turns[b]);
        const int parent = s.parents[b];
        pose[b] = parent >= 0 ? pose[parent] * local : local;
    }
    if (state.layerMoves) {
        const float maxDrift = s.normalise.rc(0, 0) > 1e-6f ? 0.35f / s.normalise.rc(0, 0) : 0.35f;
        for (size_t b = 0; b < pose.size(); b++) {
            if (state.springIndex[b] < 0) continue;
            const int parent = s.parents[b];
            if (parent < 0) continue;
            const SkM44 attached = pose[parent] * BoneLocal(s, b, state.turns[b]);
            Matrix m, a;
            pose[b].getColMajor(m.data());
            attached.getColMajor(a.data());
            const SkV3 delta{m[12] - a[12], m[13] - a[13], m[14] - a[14]};
            const float dist = delta.length();
            if (dist > maxDrift) {
                const float k = maxDrift / dist;
                m[12] = a[12] + delta.x * k;
                m[13] = a[13] + delta.y * k;
                m[14] = a[14] + delta.z * k;
                pose[b] = SkM44::ColMajor(m.data());
            }
        }
    }
    return pose;
}

struct Shape {
    std::vector<float> posed, turned;
    const float* positions(const Model& m) const { return posed.empty() ? m.positions.data() : posed.data(); }
    const float* normals(const Model& m) const { return turned.empty() ? m.normals.data() : turned.data(); }
};

Shape Posed(const Model& m, const Layer& l, float t, double timeMs) {
    Shape shape;
    if (!m.skin) return shape;
    const ModelSkin& s = *m.skin;
    bool moved = false;
    const std::vector<SkM44> worlds = BoneWorlds(m.skin, l, t, timeMs, &moved);
    if (!moved) return shape;
    std::vector<std::array<float, 16>> joints(s.jointBones.size());
    for (size_t j = 0; j < joints.size(); j++)
        (s.normalise * worlds[(size_t)s.jointBones[j]] * SkM44::ColMajor(&s.inverseBinds[j * 16])).getColMajor(joints[j].data());
    shape.posed = m.positions;
    shape.turned = m.normals;
    const size_t count = m.positions.size() / 3;
    for (size_t v = 0; v < count; v++) {
        float k[16] = {};
        bool any = false;
        for (int i = 0; i < 4; i++) {
            const int joint = s.joints[v * 4 + i];
            const float w = s.weights[v * 4 + i];
            if (joint < 0 || !(w > 0)) continue;
            any = true;
            const float* from = joints[(size_t)joint].data();
            for (int e = 0; e < 16; e++) k[e] += from[e] * w;
        }
        if (!any) continue;
        const float* b = &s.bind[v * 3];
        const float* n = &s.bindNormals[v * 3];
        for (int r = 0; r < 3; r++) {
            shape.posed[v * 3 + r] = k[r] * b[0] + k[4 + r] * b[1] + k[8 + r] * b[2] + k[12 + r];
            shape.turned[v * 3 + r] = k[r] * n[0] + k[4 + r] * n[1] + k[8 + r] * n[2];
        }
    }
    return shape;
}

std::shared_ptr<const Tree> TreeOf(const std::shared_ptr<const Model>& model, const Layer& l, const Shape& shape) {
    auto& trees = Trees();
    const std::pair<const Model*, int64_t> key{model.get(), shape.posed.empty() ? -1 : l.id};
    if (trees.find(key) == trees.end() && trees.size() >= 32) {
        std::erase_if(trees, [](const auto& entry) { return entry.second.model.expired(); });
        if (trees.size() >= 32) {
            auto victim = trees.end();
            for (auto it = trees.begin(); it != trees.end(); ++it) {
                if (it->first.second != -1 && (victim == trees.end() || it->second.used < victim->second.used)) victim = it;
            }
            if (victim != trees.end()) trees.erase(victim);
        }
    }
    Cached& slot = trees[key];
    slot.used = ++TreeClock();
    if (slot.model.lock() != model) {
        slot = Cached();
        slot.model = model;
        slot.used = TreeClock();
        if (shape.posed.empty()) slot.tree = Build(*model, model->positions.data(), model->normals.data());
    }
    if (shape.posed.empty() || (slot.posed == shape.posed && slot.turned == shape.turned)) return slot.tree;
    if ((FastShutterBlur() || model->triangles.size() / 3 > kPosedFaces) && (slot.seen != shape.posed || slot.seenTurned != shape.turned)) {
        slot.seen = shape.posed;
        slot.seenTurned = shape.turned;
        return nullptr;
    }
    slot.posed = shape.posed;
    slot.turned = shape.turned;
    slot.tree = Build(*model, shape.positions(*model), shape.normals(*model), kCoarse);
    return slot.tree;
}

uint32_t Tinted(uint32_t c, uint32_t tint) {
    auto mix = [&](int shift) { return ((((c >> shift) & 0xff) * ((tint >> shift) & 0xff) + 127) / 255) << shift; };
    return mix(24) | mix(16) | mix(8) | mix(0);
}

SkM44 Body(const Layer& l, const Placement& p, double timeMs) {
    const float size = l.value("size", 0, l.localTime(timeMs), 200);
    const float sx = p.scale.fX, sy = p.scale.fY;
    return p.space * SkM44::Scale(sx, sy, std::sqrt(std::fabs(sx * sy))) * SkM44::Translate(-p.pivot.fX, -p.pivot.fY) * Spin(l, timeMs) *
           SkM44::Scale(size, size, size);
}

}

namespace {

constexpr char kCoverShader[] = R"(
    uniform shader image;
    uniform shader map;
    uniform shader dim;
    uniform float see;
    uniform float cutoff;
    uniform float painted;
    uniform float shaded;
    uniform float lift;
    half4 main(float2 p) {
        half4 c = image.eval(p);
        half4 seen = painted > 0.5 ? c : half4(map.eval(p).rgb, 1);
        if (shaded >= 0) seen.r = mix(1, dim.eval(p).r, shaded);
        if (lift != 1) seen.rg = saturate((seen.rg - 0.5) * lift + 0.5);
        if (see < 0.5) return half4(seen.rgb / max(seen.a, 0.001), 1);
        if (see < 1.5) return c.a >= cutoff ? half4(seen.rgb / max(seen.a, 0.001), 1) : half4(0);
        return painted > 0.5 ? c : c.a > 0.02 ? seen : half4(0);
    }
)";

constexpr char kSurfaceShader[] = R"(
    uniform shader base;
    uniform shader normal;
    uniform shader surface;
    uniform shader bump;
    uniform shader tangent;
    uniform shader glow;
    uniform shader place;
    uniform float3x3 ray;
    uniform float even;
    uniform float reach;
    uniform float count;
    uniform float bumped;
    uniform float3 keyFrom;
    uniform float3 key;
    uniform float3 sky;
    uniform float4 from[4];
    uniform float4 shine[4];

    float3 line(float3 c) { return pow(max(c, 0), float3(2.2)); }

    float box(float d, float edge, float soft) { return smoothstep(edge - soft, edge + soft, d); }

    float3 studio(float3 d, float r) {
        float up = -d.y;
        float soft = 0.06 + 0.9 * r;
        float room = mix(0.32, 0.86, smoothstep(-0.7 - r, 0.9 + r, up));
        room -= 0.16 * (1 - r) * (1 - smoothstep(0.0, 0.35, abs(up + 0.12)));
        float disc = box(dot(d, keyFrom), 0.86 - 0.25 * r, 0.05 + 0.5 * r) * mix(2.6, 0.55, sqrt(r));
        float side = box(dot(d, normalize(float3(0.92, -0.12, 0.12))), 0.88 - 0.25 * r, soft * 0.5) * mix(1.5, 0.3, sqrt(r));
        float rim = box(dot(d, normalize(float3(-0.55, -0.35, 0.8))), 0.9 - 0.25 * r, soft * 0.5) * mix(1.1, 0.25, sqrt(r));
        return float3(room + disc) + side * float3(0.92, 0.96, 1.05) + rim * float3(1.05, 1.0, 0.94);
    }

    float3 tint(float3 f0, float rough, float nv) {
        float4 r = rough * float4(-1, -0.0275, -0.572, 0.022) + float4(1, 0.0425, 1.04, -0.04);
        float a = min(r.x * r.x, exp2(-9.28 * nv)) * r.x + r.y;
        return f0 * (-1.04 * a + r.z) + (1.04 * a + r.w);
    }

    float3 lamp(float3 n, float3 v, float3 l, float nv, float rough, float3 f0, float3 dull) {
        float nl = dot(n, l);
        if (nl <= 0) return float3(0);
        float3 h = normalize(l + v);
        float nh = max(dot(n, h), 0), vh = max(dot(v, h), 0);
        float a = max(rough * rough, 0.004), a2 = a * a;
        float d = nh * nh * (a2 - 1) + 1;
        float shape = a2 / max(d * d, 1e-6);
        float k = a * 0.5;
        float hidden = 0.25 / max((nl * (1 - k) + k) * (nv * (1 - k) + k), 1e-4);
        float3 f = f0 + (1 - f0) * pow(1 - vh, 5);
        return (dull * (1 - f) + min(shape * hidden, 24) * f) * nl;
    }

    float3 fit(float3 c) {
        float x = min(c.r, min(c.g, c.b));
        float offset = x < 0.08 ? x - 6.25 * x * x : 0.04;
        c -= offset;
        float peak = max(c.r, max(c.g, c.b));
        const float start = 0.76;
        if (peak < start) return c;
        const float d = 1 - start;
        float top = 1 - d * d / (peak + d - start);
        c *= top / peak;
        float g = 1 - 1 / (0.15 * (peak - top) + 1);
        return mix(c, float3(top), g);
    }

    half4 main(float2 p) {
        float4 paint = base.eval(p);
        float4 turned = normal.eval(p);
        if (turned.a <= 0) return half4(paint);
        float3 v = even > 0.5 ? float3(0, 0, -1) : -normalize(ray * float3(p, 1));
        float3 n = normalize(turned.rgb / turned.a * 2 - 1);
        float4 rough4 = surface.eval(p);
        float3 s = rough4.a > 0 ? rough4.rgb / rough4.a : float3(1, 0.6, 0);
        if (bumped > 0.5) {
            float4 grain = bump.eval(p), along = tangent.eval(p);
            if (grain.a > 0 && along.a > 0) {
                float3 t = along.rgb / along.a * 2 - 1;
                float hand = length(t) < 0.75 ? -1 : 1;
                t = normalize(t - n * dot(n, t));
                float3 g = grain.rgb / grain.a * 2 - 1;
                n = normalize(t * g.x + cross(n, t) * hand * g.y + n * max(g.z, 0.05));
            }
        }
        float nv = dot(n, v);
        if (nv < 0.02) { n = normalize(n + v * (0.02 - nv)); nv = max(dot(n, v), 0.02); }
        float3 albedo = line(paint.a > 0 ? paint.rgb / paint.a : float3(0));
        float shade = s.r, rough = clamp(s.g, 0.045, 1), metal = s.b;
        float3 f0 = mix(float3(0.04), albedo, metal), dull = albedo * (1 - metal);
        float3 r = reflect(-v, n);
        float3 spread = tint(f0, rough, nv);
        float3 matte = dull * mix(0.26, 0.62, 0.5 - 0.5 * n.y) * sky * shade;
        float3 gloss = studio(r, rough) * spread * sky * mix(1, shade, 0.7);
        float3 lit = lamp(n, v, keyFrom, nv, rough, f0, dull) * key;
        float3 at = (place.eval(p).rgb * 2 - 1) * reach;
        for (int i = 0; i < 4; i++) {
            if (float(i) >= count) break;
            float3 l = from[i].xyz;
            float power = 1;
            if (from[i].w >= 0) {
                l -= at;
                float far = length(l) / 1000;
                l = normalize(l);
                power = 1 / (1 + from[i].w * far * far);
            }
            lit += lamp(n, v, l, nv, rough, f0, dull) * shine[i].rgb * power;
        }
        float3 light = matte * paint.a + gloss + lit * mix(paint.a, 1, 0.5) + line(glow.eval(p).rgb) * 4;
        float alpha = paint.a >= 0.999 ? 1 : clamp(max(paint.a, max(gloss.r + lit.r, max(gloss.g + lit.g, gloss.b + lit.b)) * 0.8), 0, 1);
        if (alpha <= 0) return half4(0);
        return half4(half3(pow(clamp(fit(light / alpha), 0, 1), float3(1 / 2.2)) * alpha), alpha);
    }
)";

constexpr char kAroundShader[] = R"(
    uniform shader around;
    uniform float3x3 toPhoto;
    uniform float gain;
    uniform float wide;

    float2 toward(float3 d) {
        d = toPhoto * d;
        return float2(atan(d.x, d.z) / 6.2831853 + 0.5, asin(clamp(d.y, -1, 1)) / 3.14159265 + 0.5);
    }

    float3 spot(float2 at, float2 from, float2 size) {
        float3 c = float3(around.eval(from + clamp(at * size, float2(0.5), size - 0.5)).rgb);
        return c * c * 8 * gain;
    }

    float3 mirrored(float3 d, float r) {
        float k = clamp(r * 5, 0, 5), low = min(floor(k), 4), part = exp2(-low);
        float2 at = toward(d), big = float2(wide, wide * 0.5);
        float3 near = low < 0.5 ? spot(at, float2(0), big) : spot(at, float2(wide * (1 - 2 * part), wide * 0.5), big * part);
        return mix(near, spot(at, float2(wide * (1 - part), wide * 0.5), big * part * 0.5), k - low);
    }

    half4 main(float2 p) {)";

constexpr char kPhotoShader[] = R"(
    uniform shader photo;
    uniform float2 size;
    uniform float2 to;
    uniform float whole;
    half4 main(float2 p) {
        float2 at = p / to;
        float side = at.x * 2 - 1;
        if (whole < 0.5) at.x = 0.5 + (abs(side) > 0.5 ? sign(side) * (1 - abs(side)) : side);
        float3 c = pow(max(float3(photo.eval(at * size).rgb), 0), float3(2.2));
        float bright = smoothstep(0.7, 1, max(c.r, max(c.g, c.b)));
        return half4(half3(sqrt(c * (1 + 5 * bright * bright) / 8)), 1);
    }
)";

constexpr char kWayShader[] = R"(
    uniform shader from;
    uniform float2 size;
    uniform float2 to;
    float3 way(float2 at) {
        float a = (at.x - 0.5) * 6.2831853, b = (at.y - 0.5) * 3.14159265;
        return float3(sin(a) * cos(b), sin(b), cos(a) * cos(b));
    }
    float3 look(float3 d) {
        float2 at = float2(atan(d.x, d.z) / 6.2831853 + 0.5, asin(clamp(d.y, -1, 1)) / 3.14159265 + 0.5) * size;
        float3 c = float3(from.eval(clamp(at, float2(0.5), size - 0.5)).rgb);
        return c * c;
    }
)";

constexpr char kSoftShader[] = R"(
    uniform float spread;
    half4 main(float2 p) {
        float3 n = way(p / to), u = normalize(cross(abs(n.y) < 0.9 ? float3(0, 1, 0) : float3(1, 0, 0), n)), v = cross(n, u), sum = look(n);
        float whole = 1;
        for (int i = 0; i < 32; i++) {
            float r = sqrt((float(i) + 0.5) / 32), a = float(i) * 2.399963, share = exp(-2 * r * r);
            sum += look(normalize(n + (u * cos(a) + v * sin(a)) * r * spread)) * share;
            whole += share;
        }
        return half4(half3(sqrt(sum / whole)), 1);
    }
)";

constexpr char kGatherShader[] = R"(
    half4 main(float2 p) {
        float3 n = way(p / to), sum = float3(0);
        float whole = 0;
        for (int j = 0; j < 16; j++) {
            for (int i = 0; i < 32; i++) {
                float2 at = float2((float(i) + 0.5) / 32, (float(j) + 0.5) / 16);
                float3 d = way(at);
                float share = max(dot(n, d), 0) * cos((at.y - 0.5) * 3.14159265);
                sum += look(d) * share;
                whole += share;
            }
        }
        return half4(half3(sqrt(sum / whole)), 1);
    }
)";

constexpr char kShareShader[] = R"(
    uniform shader lit;
    uniform shader faces;
    half4 main(float2 p) {
        half4 c = lit.eval(p);
        float share = 1 - pow(max(1 - c.a, 0), 1 / max(floor(faces.eval(p).a * 31.875 + 0.5), 1));
        return c.a > 0 ? c * (share / c.a) : c;
    }
)";

sk_sp<SkRuntimeEffect> Shader(const char* code) {
    auto [effect, error] = SkRuntimeEffect::MakeForShader(SkString(code));
    if (!effect) SkDebugf("model shader: %s\n", error.c_str());
    return effect;
}

const sk_sp<SkRuntimeEffect>& Surface(bool veiled, bool photo) {
    const auto build = [](bool veiled, bool photo) {
        std::string code(kSurfaceShader);
        const auto put = [&](const char* at, const char* with) { code.replace(code.find(at), std::strlen(at), with); };
        if (veiled) {
            put("half4 main(float2 p) {", "uniform shader veil0; uniform shader veil1; uniform shader veil2; uniform shader veil3; half4 main(float2 p) {"
                " float4 open = 1 - float4(veil0.eval(p).r, veil1.eval(p).r, veil2.eval(p).r, veil3.eval(p).r);");
            put("shine[i].rgb * power", "shine[i].rgb * power * open[i]");
        }
        if (photo) {
            put("half4 main(float2 p) {", kAroundShader);
            put("float3 lit = lamp(", "matte += dull * spot(toward(n), float2(0, wide * 0.75), float2(32, 16)) * shade; gloss += mirrored(r, rough) * spread * mix(1, shade, 0.7); float3 lit = lamp(");
        }
        return Shader(code.c_str());
    };
    static std::once_flag made[4];
    static sk_sp<SkRuntimeEffect> effects[4];
    const int k = (photo ? 2 : 0) + (veiled ? 1 : 0);
    std::call_once(made[k], [&] { effects[k] = build(veiled, photo); });
    return effects[k];
}

sk_sp<SkImage> Snapshot(SkCanvas* canvas, SkSurface* surface) {
    return !canvas->recordingContext() && canvas->recorder() ? surface->makeTemporaryImage() : surface->makeImageSnapshot();
}

U8CPU Unit(float x) { return (U8CPU)std::clamp((int)std::lround(x * 255), 0, 255); }

SkColor Packed(const SkV3& v) { return SkColorSetARGB(255, Unit(v.x * 0.5f + 0.5f), Unit(v.y * 0.5f + 0.5f), Unit(v.z * 0.5f + 0.5f)); }

float Coded(float linear) { return std::pow(std::max(linear, 0.0f), 1 / 2.2f); }

SkV3 Linear(const SkV3& c) { return {std::pow(c.x, 2.2f), std::pow(c.y, 2.2f), std::pow(c.z, 2.2f)}; }

sk_sp<SkImage> Surroundings(SkCanvas* canvas, const sk_sp<SkImage>& photo, int wide) {
    static const sk_sp<SkRuntimeEffect> first = Shader(kPhotoShader), soft = Shader((std::string(kWayShader) + kSoftShader).c_str()), gather = Shader((std::string(kWayShader) + kGatherShader).c_str());
    if (!first || !soft || !gather) return nullptr;
    const auto make = [&](int width, int height) {
        sk_sp<SkSurface> surface;
        for (const SkColorType type : {kRGBA_F16_SkColorType, kN32_SkColorType}) {
            const SkImageInfo info = SkImageInfo::Make(width, height, type, kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
            if (!surface) surface = canvas->makeSurface(info);
            if (!surface && !canvas->recordingContext() && !canvas->recorder()) surface = SkSurfaces::Raster(info);
        }
        return surface;
    };
    const auto develop = [&](SkRuntimeEffectBuilder& b, int width) -> sk_sp<SkImage> {
        const sk_sp<SkSurface> surface = make(width, width / 2);
        b.uniform("to") = SkV2{(float)width, width / 2.0f};
        SkPaint paint;
        paint.setShader(b.makeShader());
        paint.setBlendMode(SkBlendMode::kSrc);
        if (!surface || !paint.getShader()) return nullptr;
        surface->getCanvas()->drawPaint(paint);
        return Snapshot(canvas, surface.get());
    };
    const auto after = [&](const sk_sp<SkRuntimeEffect>& effect, const sk_sp<SkImage>& from, int width, float spread) {
        SkRuntimeEffectBuilder b(effect);
        b.child("from") = from->makeRawShader(SkTileMode::kClamp, SkTileMode::kClamp, SkSamplingOptions(SkFilterMode::kLinear));
        b.uniform("size") = SkV2{(float)from->width(), (float)from->height()};
        if (spread > 0) b.uniform("spread") = spread;
        return develop(b, width);
    };
    const sk_sp<SkSurface> all = make(wide, wide * 3 / 4 + 16);
    if (!all) return nullptr;
    all->getCanvas()->clear(SK_ColorBLACK);
    SkRuntimeEffectBuilder b(first);
    b.child("photo") = photo->makeShader(SkTileMode::kClamp, SkTileMode::kClamp, SkSamplingOptions(SkFilterMode::kLinear, SkMipmapMode::kLinear));
    b.uniform("size") = SkV2{(float)photo->width(), (float)photo->height()};
    b.uniform("whole") = std::fabs((float)photo->width() / photo->height() - 2) < 0.05f ? 1.0f : 0.0f;
    sk_sp<SkImage> level = develop(b, wide);
    constexpr float spreads[] = {0, 0.06f, 0.2f, 0.45f, 0.8f, 1.3f};
    for (int k = 0; level && k <= 5; k++) {
        if (k > 0) {
            level = after(soft, level, wide >> k, spreads[k]);
            if (!level) return nullptr;
        }
        all->getCanvas()->drawImage(level, k == 0 ? 0 : (float)(wide - (wide >> (k - 1))), k == 0 ? 0 : wide / 2.0f);
        if (k != 2) continue;
        const sk_sp<SkImage> dull = after(gather, level, 32, 0);
        if (!dull) return nullptr;
        all->getCanvas()->drawImage(dull, 0, wide * 0.75f);
    }
    return level ? Snapshot(canvas, all.get()) : nullptr;
}

struct Corner {
    SkPoint at;
    SkV2 uv;
    SkV3 normal, place;
    uint32_t color;
};

struct Triangle {
    Corner corners[3];
    SkImage* image;
    int part;
    bool back;
};

struct Studio {
    SkM44 turn, reach, place;
    SkMatrix ray;
    bool even = false;
    SkV3 keyFrom{0, 0, -1}, key{0, 0, 0}, sky{0, 0, 0};
    std::vector<Light> lights;
    std::vector<sk_sp<SkImage>> veils;
    sk_sp<SkImage> around;
    SkMatrix toPhoto;
    float gain = 0;
    std::function<uint32_t(int)> tint;
    std::function<SkImage*(int)> map;
};

struct Developed {
    sk_sp<SkImage> image, panes;
    std::vector<char> sheer;
};

Developed Develop(SkCanvas* canvas, const Model& model, const std::vector<Triangle>& triangles, const Studio& studio, float reach, const SkIRect& area, int fine, bool apart) {
    static const sk_sp<SkRuntimeEffect> cover = Shader(kCoverShader), sharing = Shader(kShareShader);
    const bool veiled = std::any_of(studio.veils.begin(), studio.veils.end(), [](const sk_sp<SkImage>& v) { return v != nullptr; });
    const sk_sp<SkRuntimeEffect>& lighting = Surface(veiled, studio.around != nullptr);
    if (!cover || !lighting || !sharing) return {};
    const auto make = [&](SkColorType type) {
        const SkImageInfo info = SkImageInfo::Make(area.width() * fine, area.height() * fine, type, kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
        sk_sp<SkSurface> surface = canvas->makeSurface(info);
        if (!surface && !canvas->recordingContext() && !canvas->recorder()) surface = SkSurfaces::Raster(info);
        if (surface) surface->getCanvas()->clear(SK_ColorTRANSPARENT);
        return surface;
    };
    ModelSurface plainSurface;
    if (model.surfaces.empty()) plainSurface.see = 2;
    const auto look = [&](int part) -> const ModelSurface& { return part >= 0 && (size_t)part < model.surfaces.size() ? model.surfaces[(size_t)part] : plainSurface; };
    const auto tile = [](SkImage* image) {
        return image->makeShader(SkTileMode::kRepeat, SkTileMode::kRepeat, SkSamplingOptions(SkFilterMode::kLinear, SkMipmapMode::kLinear), SkMatrix::Scale(1.0f / image->width(), 1.0f / image->height()));
    };
    Developed out;
    std::vector<char>& sheer = out.sheer;
    sheer.resize(model.surfaces.size());
    for (size_t i = 0; i < sheer.size(); i++) sheer[i] = studio.tint((int)i) >> 24 < 255;
    const auto glass = [&](const Triangle& tri) { return tri.part >= 0 && (size_t)tri.part < sheer.size() && sheer[(size_t)tri.part]; };
    for (const Triangle& tri : triangles) {
        if (tri.part >= 0 && (size_t)tri.part < sheer.size() && look(tri.part).see == 2 && !glass(tri))
            sheer[(size_t)tri.part] = (tri.corners[0].color & tri.corners[1].color & tri.corners[2].color) >> 24 < 255 || (tri.image && !tri.image->isOpaque());
    }
    const size_t panes = (size_t)std::count_if(triangles.begin(), triangles.end(), glass);
    const bool layered = panes > 0 && (apart || panes < triangles.size());
    enum Kind { kBase, kNormal, kSurface, kBump, kTangent, kGlow, kPlace, kFaces };
    const auto develop = [&](Kind kind, bool front) -> sk_sp<SkImage> {
        sk_sp<SkSurface> surface = kind == kNormal || kind == kPlace ? make(kRGBA_F16_SkColorType) : nullptr;
        if (!surface) surface = make(kN32_SkColorType);
        if (!surface) return nullptr;
        SkCanvas* to = surface->getCanvas();
        to->scale(fine, fine);
        to->translate(-area.left(), -area.top());
        for (size_t start = 0, end; start < triangles.size(); start = end) {
            const Triangle& first = triangles[start];
            for (end = start + 1; end < triangles.size() && triangles[end].part == first.part && triangles[end].image == first.image;) end++;
            if (layered && !front && glass(first)) continue;
            const ModelSurface& own = look(first.part);
            const int slot = kind == kSurface ? own.metalMap : kind == kBump ? own.bumpMap : kind == kGlow ? own.glowMap : -1;
            SkImage* const map = slot >= 0 ? studio.map(slot) : nullptr;
            SkImage* const dim = kind == kSurface && own.shadeMap >= 0 ? studio.map(own.shadeMap) : nullptr;
            SkVertices::Builder builder(SkVertices::kTriangles_VertexMode, (int)(end - start) * 3, 0, SkVertices::kHasColors_BuilderFlag | SkVertices::kHasTexCoords_BuilderFlag);
            if (!builder.isValid()) return nullptr;
            const uint32_t tint = studio.tint(first.part);
            int out = 0;
            for (size_t i = start; i < end; i++) {
                const Triangle& tri = triangles[i];
                const float side = tri.back ? -1.0f : 1.0f;
                SkColor flat = SK_ColorWHITE;
                if (kind == kSurface) flat = SkColorSetARGB(255, 255, Unit(own.plain ? 1 : own.rough), Unit(own.plain ? 0 : own.metal));
                else if (kind == kBump && !map) flat = SkColorSetARGB(255, 128, 128, 255);
                else if (kind == kFaces && glass(first)) flat = SkColorSetARGB(8, 255, 255, 255);
                else if (kind == kGlow && !own.plain) flat = SkColorSetARGB(255, Unit(Coded(own.glow[0] / 4)), Unit(Coded(own.glow[1] / 4)), Unit(Coded(own.glow[2] / 4)));
                else if (kind == kTangent) {
                    const Corner &a = tri.corners[0], &b = tri.corners[1], &c = tri.corners[2];
                    const SkV3 e1 = b.place - a.place, e2 = c.place - a.place;
                    const float u1 = b.uv.x - a.uv.x, v1 = b.uv.y - a.uv.y, u2 = c.uv.x - a.uv.x, v2 = c.uv.y - a.uv.y;
                    const float sign = u1 * v2 - u2 * v1 < 0 ? -1.0f : 1.0f;
                    const SkV4 t4 = studio.reach.map(sign * (e1.x * v2 - e2.x * v1), sign * (e1.y * v2 - e2.y * v1), sign * (e1.z * v2 - e2.z * v1), 0);
                    const SkV4 b4 = studio.reach.map(sign * (e1.x * u2 - e2.x * u1), sign * (e1.y * u2 - e2.y * u1), sign * (e1.z * u2 - e2.z * u1), 0);
                    const SkV4 n4 = studio.turn.map(a.normal.x * side, a.normal.y * side, a.normal.z * side, 0);
                    const SkV3 t = SkV3{t4.x, t4.y, t4.z}.normalize(), up{b4.x, b4.y, b4.z}, n{n4.x, n4.y, n4.z};
                    flat = Packed(t * (n.cross(t).dot(up) < 0 ? 0.5f : 1.0f));
                }
                for (const Corner& c : tri.corners) {
                    SkColor color = flat;
                    if (kind == kBase || (kind == kGlow && own.plain)) {
                        const uint32_t paint = tint == 0xffffffff ? c.color : Tinted(c.color, tint);
                        const float dark = kind == kGlow ? Coded(0.25f) : own.plain ? 0.0f : 1.0f;
                        const auto part = [&](int shift) { return (U8CPU)std::lround(((paint >> shift) & 0xff) * dark); };
                        color = SkColorSetARGB(own.see == 2 || (paint >> 24) != (c.color >> 24) ? paint >> 24 : 255, part(16), part(8), part(0));
                    } else if (kind == kNormal) {
                        const SkV4 n = studio.turn.map(c.normal.x * side, c.normal.y * side, c.normal.z * side, 0);
                        color = Packed(SkV3{n.x, n.y, n.z}.normalize());
                    } else if (kind == kPlace) {
                        const SkV4 at = studio.place.map(c.place.x, c.place.y, c.place.z, 1);
                        color = Packed({at.x, at.y, at.z});
                    }
                    builder.positions()[out] = c.at;
                    builder.texCoords()[out] = {c.uv.x, c.uv.y};
                    builder.colors()[out++] = color;
                }
            }
            SkPaint paint;
            if (front && !glass(first)) paint.setBlendMode(SkBlendMode::kDstOut);
            else if (kind == kFaces) paint.setBlendMode(SkBlendMode::kPlus);
            if (first.image || map || dim || kind == kSurface) {
                SkRuntimeEffectBuilder b(cover);
                const sk_sp<SkShader> white = SkShaders::Color(SK_ColorWHITE);
                SkImage* const seen = kind == kGlow && own.plain ? first.image : map;
                b.child("image") = first.image ? tile(first.image) : white;
                b.child("map") = seen ? tile(seen) : white;
                b.child("dim") = dim ? tile(dim) : white;
                b.uniform("see") = (float)own.see;
                b.uniform("cutoff") = own.cutoff;
                b.uniform("painted") = kind == kBase ? 1.0f : 0.0f;
                b.uniform("shaded") = kind == kSurface ? own.shade : -1.0f;
                b.uniform("lift") = kind == kBump ? own.bump : 1.0f;
                paint.setShader(b.makeShader());
            } else {
                paint.setColor(SK_ColorWHITE);
            }
            to->drawVertices(builder.detach(), SkBlendMode::kModulate, paint);
        }
        return Snapshot(canvas, surface.get());
    };
    const auto any = [&](auto test) { return std::any_of(model.surfaces.begin(), model.surfaces.end(), test); };
    const bool bumped = any([&](const ModelSurface& s) { return s.bumpMap >= 0 && studio.map(s.bumpMap); });
    const bool glowing = any([](const ModelSurface& s) { return s.plain || s.glow[0] + s.glow[1] + s.glow[2] > 0; });
    const bool near = std::any_of(studio.lights.begin(), studio.lights.end(), [](const Light& l) { return l.type == 2; });
    SkRuntimeEffectBuilder b(lighting);
    const sk_sp<SkShader> clear = SkShaders::Color(SK_ColorTRANSPARENT);
    const auto feed = [&](const char* name, Kind kind, bool on, bool front) {
        const sk_sp<SkImage> image = on ? develop(kind, front) : nullptr;
        b.child(name) = image ? image->makeRawShader(SkTileMode::kClamp, SkTileMode::kClamp, SkSamplingOptions()) : clear;
        return !on || image;
    };
    b.uniform("ray") = SkMatrix::Concat(studio.ray, SkMatrix::Translate(area.left(), area.top()).preScale(1.0f / fine, 1.0f / fine));
    b.uniform("even") = studio.even ? 1.0f : 0.0f;
    b.uniform("bumped") = bumped ? 1.0f : 0.0f;
    b.uniform("reach") = reach;
    b.uniform("keyFrom") = studio.keyFrom;
    b.uniform("key") = studio.key;
    b.uniform("sky") = studio.sky;
    std::array<SkV4, 4> from{}, shine{};
    int count = 0;
    for (const Light& l : studio.lights) {
        if (count == 4) break;
        const SkV3 at = l.type == 2 ? l.position : l.direction;
        from[(size_t)count] = {at.x, at.y, at.z, l.type == 2 ? l.falloff : -1.0f};
        shine[(size_t)count++] = {l.color.x * l.intensity, l.color.y * l.intensity, l.color.z * l.intensity, 0};
    }
    b.uniform("count") = (float)count;
    b.uniform("from") = from;
    b.uniform("shine") = shine;
    if (studio.around) {
        b.child("around") = studio.around->makeRawShader(SkTileMode::kClamp, SkTileMode::kClamp, SkSamplingOptions(SkFilterMode::kLinear));
        b.uniform("toPhoto") = studio.toPhoto;
        b.uniform("gain") = studio.gain;
        b.uniform("wide") = (float)studio.around->width();
    }
    for (size_t i = 0; veiled && i < 4; i++) {
        const sk_sp<SkImage> veil = i < studio.veils.size() ? studio.veils[i] : nullptr;
        b.child("veil" + std::to_string(i)) = veil ? veil->makeRawShader(SkTileMode::kClamp, SkTileMode::kClamp, SkSamplingOptions()) : clear;
    }
    sk_sp<SkSurface> surface = make(kN32_SkColorType);
    if (!surface) return {};
    for (const bool front : {false, true}) {
        if (front && !layered) break;
        if (!(feed("base", kBase, true, front) && feed("normal", kNormal, true, front) && feed("surface", kSurface, true, front) && feed("bump", kBump, bumped, front) &&
              feed("tangent", kTangent, bumped, front) && feed("glow", kGlow, glowing, front) && feed("place", kPlace, near, front))) return {};
        SkPaint paint;
        paint.setShader(b.makeShader());
        if (front && apart) {
            const sk_sp<SkImage> faces = develop(kFaces, true);
            if (!faces || !paint.getShader()) return {};
            SkRuntimeEffectBuilder share(sharing);
            share.child("lit") = paint.refShader();
            share.child("faces") = faces->makeRawShader(SkTileMode::kClamp, SkTileMode::kClamp, SkSamplingOptions());
            paint.setShader(share.makeShader());
            out.image = Snapshot(canvas, surface.get());
            surface = make(kN32_SkColorType);
        }
        if (!paint.getShader() || !surface) return {};
        surface->getCanvas()->drawPaint(paint);
    }
    (out.image ? out.panes : out.image) = Snapshot(canvas, surface.get());
    return out;
}

}

bool RealisticModel(const Layer& l) {
    auto found = l.kind == "model" ? Models().find(l.mediaUri) : Models().end();
    return found != Models().end() && !found->second->surfaces.empty();
}

size_t ModelFaces(const Layer& l) {
    auto found = Models().find(l.mediaUri);
    return found == Models().end() ? 0 : found->second->triangles.size() / 3;
}

static const Model* Corners(const Layer& l, double timeMs, std::vector<SkV4>* clip) {
    auto found = Models().find(l.mediaUri);
    Placement p;
    if (found == Models().end() || !l.projected || !SeenPlacement(l, timeMs, &p)) return nullptr;
    const Model& m = *found->second;
    const SkM44 body = Body(l, p, timeMs);
    const Shape shape = Posed(m, l, l.localTime(timeMs), timeMs);
    const float* positions = shape.positions(m);
    clip->resize(m.positions.size() / 3);
    for (size_t v = 0; v < clip->size(); v++) (*clip)[v] = body.map(positions[v * 3], positions[v * 3 + 1], positions[v * 3 + 2], 1);
    return &m;
}

bool ModelAt(const Layer& l, double timeMs, SkPoint at) {
    std::vector<SkV4> clip;
    const Model* m = Corners(l, timeMs, &clip);
    for (size_t k = 0; m && k + 2 < m->triangles.size(); k += 3) {
        SkPoint p[3];
        bool whole = true;
        for (int i = 0; i < 3; i++) {
            const SkV4& c = clip[(size_t)m->triangles[k + i]];
            whole = whole && c.w >= kNear;
            p[i] = {c.x / c.w, c.y / c.w};
        }
        if (whole && InTriangle(at, p[0], p[1], p[2])) return true;
    }
    return false;
}

SkRect ModelBounds(const Layer& l, double timeMs) {
    std::vector<SkV4> clip;
    const Model* model = Corners(l, timeMs, &clip);
    if (!model) return SkRect::MakeEmpty();
    const Model& m = *model;
    float left = INFINITY, top = INFINITY, right = -INFINITY, bottom = -INFINITY;
    auto include = [&](const SkV4& c) {
        if (!(c.w >= kNear)) return;
        const SkPoint at{c.x / c.w, c.y / c.w};
        if (!at.isFinite()) return;
        left = std::min(left, at.fX);
        top = std::min(top, at.fY);
        right = std::max(right, at.fX);
        bottom = std::max(bottom, at.fY);
    };
    for (const SkV4& c : clip) include(c);
    for (size_t k = 0; k + 2 < m.triangles.size(); k += 3) {
        const int idx[3] = {m.triangles[k], m.triangles[k + 1], m.triangles[k + 2]};
        for (int e = 0; e < 3; e++) {
            const SkV4& u = clip[idx[e]];
            const SkV4& w = clip[idx[(e + 1) % 3]];
            const bool ui = u.w >= kNear, wi = w.w >= kNear;
            if (ui == wi) continue;
            const float f = (kNear - u.w) / (w.w - u.w);
            include({u.x + (w.x - u.x) * f, u.y + (w.y - u.y) * f, u.z + (w.z - u.z) * f, kNear});
        }
    }
    return left <= right && top <= bottom ? SkRect::MakeLTRB(left - 1, top - 1, right + 1, bottom + 1) : SkRect::MakeEmpty();
}

std::vector<float> ModelJoints(const std::vector<Layer>& layers, const Layer& layer, int width, int height, double timeMs, bool depthOrder) {
    auto found = Models().find(layer.mediaUri);
    if (found == Models().end() || !found->second->skin) return {};
    const Layer l = Sighted(layers, layer, width, height, timeMs, depthOrder);
    Placement p;
    if (!l.projected || !SeenPlacement(l, timeMs, &p)) return {};
    const ModelSkin& s = *found->second->skin;
    const SkM44 body = Body(l, p, timeMs) * s.normalise;
    const std::vector<SkM44> worlds = BoneWorlds(found->second->skin, l, l.localTime(timeMs), timeMs, nullptr);
    std::vector<float> xy;
    xy.reserve(worlds.size() * 2);
    for (const SkM44& world : worlds) {
        const SkV4 c = (body * world).map(0, 0, 0, 1);
        const bool seen = c.w >= kNear;
        xy.push_back(seen ? c.x / c.w : NAN);
        xy.push_back(seen ? c.y / c.w : NAN);
    }
    return xy;
}

static SkM44 InWorld(const Layer& l, Placement p, double timeMs) {
    p.space = SkM44::Translate(p.location.fX, p.location.fY, p.z) * SkM44::Rotate({0, 0, 1}, p.rotation * kRadians) * p.tilt;
    return Body(l, p, timeMs);
}

static void DrawOutline(SkCanvas* canvas, const Layer& l, const Model& m, const Placement& p, double timeMs, float alpha, const MediaPictures& pictures) {
    const Lamp& lamp = *l.sight.lamp;
    const bool coded = lamp.span != 0;
    static const sk_sp<SkRuntimeEffect> depths = Shader("half4 main(float2 p) { return half4(half3(saturate(p.x)), 1); }");
    if (coded && !depths) return;
    const SkM44 full = canvas->getLocalToDevice() * Body(l, p, timeMs);
    const SkV4 floor = InWorld(l, p, timeMs).transpose().map(lamp.floor.x, lamp.floor.y, lamp.floor.z, lamp.floor.w);
    const Shape shape = Posed(m, l, l.localTime(timeMs), timeMs);
    const float* at = shape.positions(m);
    struct Corner { SkV4 clip; float high; SkV2 uv; float solid; };
    struct Piece { Corner corners[3]; int slot; float key; };
    std::vector<Corner> corners(m.positions.size() / 3);
    for (size_t v = 0; v < corners.size(); v++) {
        const float x = at[v * 3], y = at[v * 3 + 1], z = at[v * 3 + 2];
        corners[v] = {full.map(x, y, z, 1), floor.x * x + floor.y * y + floor.z * z + floor.w, {m.uvs[v * 2], m.uvs[v * 2 + 1]}, (m.colors[v] >> 24) / 255.0f};
    }
    const auto code = [&](const Corner& c) { return ((lamp.orthographic ? -c.clip.z / lamp.focal : lamp.focal / std::max(c.clip.z, kNear)) - lamp.from) * lamp.span; };
    std::map<int, sk_sp<SkImage>> images;
    const auto holes = [&](int slot) {
        const auto [found, fresh] = images.try_emplace(slot);
        if (fresh && slot >= 0) found->second = pictures(l.mediaUri + "#" + std::to_string(slot), 0);
        return found->second && !found->second->isOpaque();
    };
    std::vector<Piece> pieces;
    std::vector<Corner> ring, kept;
    const auto keep = [&](auto inside) {
        kept.clear();
        for (size_t i = 0; i < ring.size(); i++) {
            const Corner &u = ring[i], &w = ring[(i + 1) % ring.size()];
            const float du = inside(u), dw = inside(w);
            if (du >= 0) kept.push_back(u);
            if ((du > 0 && dw < 0) || (du < 0 && dw > 0)) {
                const float f = du / (du - dw);
                kept.push_back({u.clip + (w.clip - u.clip) * f, u.high + (w.high - u.high) * f, {u.uv.x + (w.uv.x - u.uv.x) * f, u.uv.y + (w.uv.y - u.uv.y) * f}, u.solid + (w.solid - u.solid) * f});
            }
        }
        ring.swap(kept);
    };
    for (size_t k = 0; k + 2 < m.triangles.size(); k += 3) {
        const int part = m.parts.empty() ? -1 : m.parts[k / 3];
        const auto tint = std::find_if(l.tints.rbegin(), l.tints.rend(), [&](const auto& t) { return part >= 0 && t.first == part; });
        const float solid = tint == l.tints.rend() ? 1 : (tint->second >> 24) / 255.0f;
        if (solid <= 0) continue;
        const bool sheer = part < 0 || (size_t)part >= m.surfaces.size() || m.surfaces[(size_t)part].see > 0;
        ring = {corners[(size_t)m.triangles[k]], corners[(size_t)m.triangles[k + 1]], corners[(size_t)m.triangles[k + 2]]};
        keep([](const Corner& c) { return c.high - 0.5f; });
        if (std::isfinite(lamp.most)) keep([&](const Corner& c) { return lamp.most - 0.5f - c.high; });
        keep([&](const Corner& c) { return c.clip.w * lamp.share - 1.0f / 4096; });
        if (ring.size() < 3) continue;
        for (Corner& c : ring) c.solid = sheer ? c.solid * solid : solid;
        const int slot = sheer && holes(m.slots[k / 3]) ? m.slots[k / 3] : -1;
        for (size_t i = 1; i + 1 < ring.size(); i++) pieces.push_back({{ring[0], ring[i], ring[i + 1]}, slot, coded ? code(ring[0]) + code(ring[i]) + code(ring[i + 1]) : (float)slot});
    }
    std::stable_sort(pieces.begin(), pieces.end(), [](const Piece& a, const Piece& b) { return a.key < b.key; });
    canvas->save();
    canvas->resetMatrix();
    for (size_t start = 0, end; start < pieces.size(); start = end) {
        for (end = start + 1; end < pieces.size() && pieces[end].slot == pieces[start].slot;) end++;
        SkImage* const image = pieces[start].slot >= 0 ? images[pieces[start].slot].get() : nullptr;
        SkVertices::Builder builder(SkVertices::kTriangles_VertexMode, (int)(end - start) * 3, 0,
                                    SkVertices::kHasColors_BuilderFlag | (image || coded ? SkVertices::kHasTexCoords_BuilderFlag : 0));
        if (!builder.isValid()) continue;
        for (size_t i = start, out = 0; i < end; i++) for (const Corner& c : pieces[i].corners) {
            const U8CPU grey = coded && image ? Unit(code(c)) : coded ? 255 : 0;
            builder.positions()[out] = {c.clip.x / c.clip.w, c.clip.y / c.clip.w};
            builder.colors()[out] = SkColorSetARGB(Unit(c.solid), grey, grey, grey);
            if (image) builder.texCoords()[out] = {c.uv.x * image->width(), c.uv.y * image->height()};
            else if (coded) builder.texCoords()[out] = {code(c), 0};
            out++;
        }
        SkPaint paint;
        paint.setColor4f({1, 1, 1, std::clamp(alpha, 0.0f, 1.0f)});
        if (image) {
            const float mask[20] = {0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0};
            paint.setShader(image->makeShader(SkTileMode::kRepeat, SkTileMode::kRepeat, SkSamplingOptions(SkFilterMode::kLinear))->makeWithColorFilter(SkColorFilters::Matrix(mask)));
        } else if (coded) {
            paint.setShader(depths->makeShader(nullptr, {}));
        }
        canvas->drawVertices(builder.detach(), SkBlendMode::kModulate, paint);
    }
    canvas->restore();
}

struct Spot {
    SkPoint at;
    SkV3 place, normal;
};

constexpr char kVeilShader[] = R"(
    uniform shader first;
    uniform shader second;
    uniform shader map;
    uniform float4x4 lamp;
    uniform float radius;
    uniform float taps;
    uniform float strength;
    half4 main(float2 p) {
        float4 a = first.eval(p);
        if (a.a <= 0) return half4(0);
        float2 b = second.eval(p).xy;
        float4 at = lamp * float4(float3(a.xy, b.x) / b.y * 2 - 1, 1);
        at.xyz /= at.w;
        float sum = 0, start = 6.283185 * fract(52.9829189 * fract(dot(floor(p), float2(0.06711056, 0.00583715))));
        for (int i = 0; i < 32; i++) {
            if (float(i) >= taps) break;
            float turn = start + float(i) * 2.399963;
            float4 m = map.eval(at.xy + radius * sqrt((float(i) + 0.5) / taps) * float2(cos(turn), sin(turn)));
            if (m.a > 0.01 && m.r > (at.z + 0.004) * m.a) sum += m.a;
        }
        return half4(sum / taps * strength);
    }
)";

static std::vector<sk_sp<SkImage>> VeilsOver(SkCanvas* canvas, const Layer& l, const Placement& p, const LightSet& lights, const std::vector<Spot>& spots, const SkM44& full,
                                             const SkIRect& area, int fine, double timeMs, const MediaPictures& pictures) {
    static const sk_sp<SkRuntimeEffect> veil = Shader(kVeilShader), pair = Shader("half4 main(float2 p) { return half4(p.x, p.y, 0, 1); }");
    std::vector<sk_sp<SkImage>> veils((size_t)lights.count);
    if (!veil || !pair || spots.empty()) return veils;
    const auto make = [&](int width, int height, SkColorType type) {
        const SkImageInfo info = SkImageInfo::Make(width, height, type, kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
        sk_sp<SkSurface> surface = canvas->makeSurface(info);
        if (!surface && !canvas->recordingContext() && !canvas->recorder()) surface = SkSurfaces::Raster(info);
        if (surface) surface->getCanvas()->clear(SK_ColorTRANSPARENT);
        return surface;
    };
    const SkM44 world = InWorld(l, p, timeMs);
    SkM44 inverse;
    if (!world.invert(&inverse)) return veils;
    const SkM44 upright = inverse.transpose();
    const SkV4 origin = world.map(0, 0, 0, 1);
    const SkV3 middle{origin.x, origin.y, origin.z};
    float reach = 0, nearest = INFINITY;
    std::vector<SkV3> places(spots.size()), normals(spots.size());
    std::vector<float> ahead(spots.size());
    for (size_t i = 0; i < spots.size(); i++) {
        const SkV4 at = world.map(spots[i].place.x, spots[i].place.y, spots[i].place.z, 1), n = upright.map(spots[i].normal.x, spots[i].normal.y, spots[i].normal.z, 0);
        places[i] = SkV3{at.x, at.y, at.z} - middle;
        const SkV3 normal{n.x, n.y, n.z};
        normals[i] = normal.length() > 0 ? normal * (1 / normal.length()) : SkV3{0, 0, 0};
        ahead[i] = full.map(spots[i].place.x, spots[i].place.y, spots[i].place.z, 1).w;
        reach = std::max(reach, places[i].length());
        nearest = std::min(nearest, ahead[i]);
    }
    if (!(reach > 0) || !(nearest > 0) || !std::isfinite(reach)) return veils;
    float softest = 0;
    for (int i = 0; i < lights.count; i++) if (lights.lights[(size_t)i].shadow) softest = std::max(softest, lights.lights[(size_t)i].softness);
    const bool quick = FastShutterBlur() || !(canvas->recordingContext() || canvas->recorder());
    const int side = SmallDevice() || quick ? 512 : 1024;
    const float lift = 4 * reach / side + 0.35f * std::min(softest, reach);
    const float within = reach;
    reach += lift;
    sk_sp<SkImage> prints[2];
    for (int k = 0; k < 2; k++) {
        const sk_sp<SkSurface> surface = make(area.width() * fine, area.height() * fine, kRGBA_F16_SkColorType);
        SkVertices::Builder builder(SkVertices::kTriangles_VertexMode, (int)spots.size(), 0, SkVertices::kHasTexCoords_BuilderFlag);
        if (!surface || !builder.isValid()) return veils;
        for (size_t i = 0; i < spots.size(); i++) {
            const SkV3 at = (places[i] + normals[i] * lift) * (0.5f / reach) + SkV3{0.5f, 0.5f, 0.5f};
            const float share = nearest / ahead[i];
            builder.positions()[i] = spots[i].at;
            builder.texCoords()[i] = k == 0 ? SkPoint{at.x * share, at.y * share} : SkPoint{at.z * share, share};
        }
        SkCanvas* const to = surface->getCanvas();
        to->scale((float)fine, (float)fine);
        to->translate(-area.left(), -area.top());
        SkPaint paint;
        paint.setShader(pair->makeShader(nullptr, {}));
        to->drawVertices(builder.detach(), SkBlendMode::kModulate, paint);
        prints[k] = Snapshot(canvas, surface.get());
    }
    for (int i = 0; i < lights.count; i++) {
        const Light& light = lights.lights[(size_t)i];
        Lamp lamp;
        if (!light.shadow || !AimLamp(light, middle, reach + 8.0f * std::max(l.sight.width, l.sight.height), &lamp)) continue;
        if (light.type == 2 && (light.position - middle).length() <= within) continue;
        const SkM44 lens = LampMatrix(lamp, l.sight.width, l.sight.height);
        float left = INFINITY, top = INFINITY, right = -INFINITY, bottom = -INFINITY, near = INFINITY, far = 0;
        for (const SkV3& place : places) {
            const SkV4 at = lens.map(place.x + middle.x, place.y + middle.y, place.z + middle.z, 1);
            left = std::min(left, at.x / at.w);
            top = std::min(top, at.y / at.w);
            right = std::max(right, at.x / at.w);
            bottom = std::max(bottom, at.y / at.w);
            near = std::min(near, at.z);
            far = std::max(far, at.z);
        }
        const float room = lift + light.softness + 1;
        const SkRect seen = SkRect::MakeLTRB(left - room, top - room, right + room, bottom + room);
        const float fit = side / std::max(seen.width(), seen.height());
        near = lamp.orthographic ? near - room : std::max(near - room, kNear);
        far += room;
        if (!seen.isFinite() || !(fit > 0) || !(far > near)) continue;
        lamp.from = lamp.orthographic ? -far / lamp.focal : lamp.focal / far;
        lamp.span = 1 / ((lamp.orthographic ? -near / lamp.focal : lamp.focal / near) - lamp.from);
        const sk_sp<SkSurface> map = make(std::max(1, (int)std::ceil(seen.width() * fit)), std::max(1, (int)std::ceil(seen.height() * fit)), kRGBA_F16_SkColorType);
        const sk_sp<SkSurface> out = make(area.width() * fine, area.height() * fine, kN32_SkColorType);
        if (!map || !out) continue;
        SkCanvas* const to = map->getCanvas();
        to->scale(fit, fit);
        to->translate(-seen.left(), -seen.top());
        DrawThrowers(to, l, lamp, timeMs, pictures);
        const SkM44 aim = lens * SkM44::Translate(middle.x, middle.y, middle.z) * SkM44::Scale(reach, reach, reach);
        const float c = lamp.orthographic ? 1 / lamp.focal : 1;
        const SkV4 deep = (lamp.orthographic ? aim.row(2) * (-c) : SkV4{0, 0, 0, lamp.focal}) - aim.row(3) * (lamp.from * c);
        SkRuntimeEffectBuilder b(veil);
        const SkSamplingOptions exact;
        b.child("first") = prints[0]->makeRawShader(SkTileMode::kClamp, SkTileMode::kClamp, exact);
        b.child("second") = prints[1]->makeRawShader(SkTileMode::kClamp, SkTileMode::kClamp, exact);
        b.child("map") = Snapshot(canvas, map.get())->makeRawShader(SkTileMode::kDecal, SkTileMode::kDecal, exact);
        b.uniform("lamp") = SkM44::Rows((aim.row(0) - aim.row(3) * seen.left()) * (fit * c), (aim.row(1) - aim.row(3) * seen.top()) * (fit * c), deep * lamp.span, aim.row(3) * c);
        b.uniform("radius") = std::max(light.softness * fit, 0.75f);
        b.uniform("taps") = light.softness * fit < 1 ? 4.0f : quick ? 12.0f : 32.0f;
        b.uniform("strength") = light.strength;
        SkPaint paint;
        paint.setShader(b.makeShader());
        if (!paint.getShader()) continue;
        out->getCanvas()->drawPaint(paint);
        veils[(size_t)i] = Snapshot(canvas, out.get());
    }
    return veils;
}

void DrawModel(SkCanvas* canvas, const Layer& l, double timeMs, float alpha, const MediaPictures& pictures) {
    auto found = Models().find(l.mediaUri);
    Placement p;
    if (found == Models().end() || !l.projected || !SeenPlacement(l, timeMs, &p)) return;
    const Model& source = *found->second;
    if (l.sight.lamp) return DrawOutline(canvas, l, source, p, timeMs, alpha, pictures);
    const float t = l.localTime(timeMs);
    const float size = l.value("size", 0, t, 200);
    const SkM44 spin = Spin(l, timeMs);
    const float sx = p.scale.fX, sy = p.scale.fY;
    const SkM44 full = canvas->getLocalToDevice() * Body(l, p, timeMs);
    const float sz = std::sqrt(std::fabs(sx * sy));
    const SkM44 unscale = SkM44::Scale(sx != 0 ? 1 / sx : 0, sy != 0 ? 1 / sy : 0, sz != 0 ? 1 / sz : 0);
    const SkM44 turn = p.turn * unscale * spin;
    const SkM44 worldTurn = SkM44::Rotate({0, 0, 1}, p.rotation * kRadians) * p.tilt * unscale * spin;
    const SkM44 worldPlace = SkM44::Rotate({0, 0, 1}, p.rotation * kRadians) * p.tilt * SkM44::Scale(sx, sy, sz) *
                             SkM44::Translate(-p.pivot.fX, -p.pivot.fY) * spin * SkM44::Scale(size, size, size);
    const LightSet lights = l.sight.layers ? SceneLights(*l.sight.layers, timeMs) : LightSet{};
    const SkM44 device = canvas->getLocalToDevice();
    const float deviceFlip = device.rc(0, 0) * device.rc(1, 1) - device.rc(0, 1) * device.rc(1, 0) < 0 ? -1.0f : 1.0f;
    const float mirror = (sx * sy * size < 0 ? -1.0f : 1.0f) * deviceFlip;
    const float angle = l.value("lightAngle", 0, t, 135) * kRadians;
    const SkV3 light = SkV3{std::cos(angle), -std::sin(angle), -1.2f}.normalize();
    const float ambient = l.value("ambient", 0, t, 0.35f), intensity = l.value("intensity", 0, t, 1);

    const Shape shape = Posed(source, l, t, timeMs);
    const std::shared_ptr<const Tree> tree = TreeOf(found->second, l, shape);
    const Model& m = tree ? tree->mesh : source;
    const float* vertexAt = tree ? m.positions.data() : shape.positions(source);
    const float* normalAt = tree ? m.normals.data() : shape.normals(source);
    std::map<int, uint32_t> tints;
    if (!l.tints.empty() && !m.parts.empty()) {
        for (const auto& [index, tint] : l.tints) if (index >= 0) tints[index] = tint;
    }
    const int count = (int)(m.positions.size() / 3);
    std::vector<SkV4> clip(count);
    for (int v = 0; v < count; v++) clip[v] = full.map(vertexAt[v * 3], vertexAt[v * 3 + 1], vertexAt[v * 3 + 2], 1);
    auto screen = [&](int v) { return SkPoint{clip[v].x / clip[v].w, clip[v].y / clip[v].w}; };
    auto makeClipVertex = [&](int v) {
        ClipVertex cv;
        cv.clip = clip[v];
        cv.normal = {normalAt[v * 3], normalAt[v * 3 + 1], normalAt[v * 3 + 2]};
        cv.world = {vertexAt[v * 3], vertexAt[v * 3 + 1], vertexAt[v * 3 + 2]};
        cv.uv = {m.uvs[v * 2], m.uvs[v * 2 + 1]};
        cv.color = m.colors[v];
        return cv;
    };

    std::vector<Face> faces;
    std::vector<ClipTri> clipped;
    faces.reserve(m.triangles.size() / 3);
    double eye[4];
    std::vector<int> order;
    const bool ordered = tree && Eye(full, eye);
    if (ordered) Arrange(*tree, eye, &order);
    else if (tree) order = tree->faces;
    std::map<int, sk_sp<SkImage>> images;
    auto slotImage = [&](int slot) {
        auto [at, fresh] = images.try_emplace(slot);
        if (fresh && slot >= 0) at->second = pictures(l.mediaUri + "#" + std::to_string(slot), 0);
        return at->second.get();
    };
    depth::Pass* const pass = depth::Active() && depth::Active()->target == &l ? depth::Active() : nullptr;
    if (ordered && !pass && alpha >= 1) {
        std::vector<int> backed;
        std::vector<bool> laid(tree->uncut.size());
        for (const int f : order) {
            const int whole = tree->uncut[(size_t)f];
            if (whole != f && !laid[(size_t)whole]) {
                laid[(size_t)whole] = true;
                const int* const c = &m.triangles[(size_t)whole * 3];
                const auto tint = m.parts.empty() ? tints.end() : tints.find(m.parts[(size_t)f]);
                const uint32_t colour = m.colors[c[0]] & m.colors[c[1]] & m.colors[c[2]] & (tint == tints.end() ? 0xffffffff : tint->second);
                const SkImage* const image = slotImage(m.slots[(size_t)f]);
                if (colour >> 24 == 255 && (!image || image->isOpaque())) backed.push_back(whole);
            }
            backed.push_back(f);
        }
        order = std::move(backed);
    }
    const int total = tree ? (int)order.size() : (int)m.triangles.size() / 3;
    auto pieces = [&](const ClipVertex& a, const ClipVertex& b, const ClipVertex& c) {
        const SkV4 at[3] = {a.clip, b.clip, c.clip};
        float bend = 0;
        for (int e = 0; e < 3; e++) {
            const SkV4 &u = at[e], &w = at[(e + 1) % 3];
            const float ratio = std::sqrt(std::max(u.w, w.w) / std::min(u.w, w.w));
            bend = std::max(bend, SkPoint::Distance({u.x / u.w, u.y / u.w}, {w.x / w.w, w.y / w.w}) * (ratio - 1) / (ratio + 1));
        }
        return std::isfinite(bend) && clipped.size() < kMostPieces ? std::clamp((int)std::ceil(std::sqrt(bend / kBend)), 1, kPieces) : 1;
    };
    auto add = [&](const ClipVertex& a, const ClipVertex& b, const ClipVertex& c, int index, bool back, int cuts) {
        const int slot = m.slots[index], part = m.parts.empty() ? -1 : m.parts[(size_t)index];
        auto point = [&](int row, int along) { return row ? LerpVertex(a, LerpVertex(b, c, (float)along / row), (float)row / cuts) : a; };
        auto put = [&](const ClipVertex& u, const ClipVertex& v, const ClipVertex& w) {
            const float depth = u.clip.z + v.clip.z + w.clip.z;
            if (!std::isfinite(depth)) return;
            faces.push_back({depth, index, back, (int)clipped.size()});
            clipped.push_back({{u, v, w}, slot, part});
        };
        const SkImage* const image = cuts > 1 ? slotImage(slot) : nullptr;
        const size_t under = faces.size();
        if (image && image->isOpaque() && (a.color & b.color & c.color) >> 24 == 255) put(a, b, c);
        const bool lined = faces.size() > under;
        for (int row = 0; row < cuts; row++) {
            for (int along = 0; along <= row; along++) {
                put(point(row, along), point(row + 1, along), point(row + 1, along + 1));
                if (along < row) put(point(row, along), point(row + 1, along + 1), point(row, along + 1));
            }
        }
        for (size_t n = under + 1; lined && n < faces.size(); n++) faces[under].depth = std::max(faces[under].depth, std::nextafter(faces[n].depth, HUGE_VALF));
    };
    for (int i = 0; i < total; i++) {
        const int k = (tree ? order[(size_t)i] : i) * 3;
        if (const auto tint = tints.empty() ? tints.end() : tints.find(m.parts[(size_t)k / 3]); tint != tints.end() && tint->second >> 24 == 0) continue;
        const int a = m.triangles[k], b = m.triangles[k + 1], c = m.triangles[k + 2];
        const bool ia = clip[a].w >= kNear, ib = clip[b].w >= kNear, ic = clip[c].w >= kNear;
        if (!ia && !ib && !ic) continue;
        if (ia && ib && ic) {
            const SkPoint pa = screen(a), pb = screen(b), pc = screen(c);
            if (!(pa.isFinite() && pb.isFinite() && pc.isFinite())) continue;
            const bool back = ((pb - pa).cross(pc - pa)) * mirror >= 0;
            if (back && !m.twoSided) continue;
            if (m.slots[k / 3] >= 0) {
                const ClipVertex va = makeClipVertex(a), vb = makeClipVertex(b), vc = makeClipVertex(c);
                if (const int cuts = pieces(va, vb, vc); cuts > 1) {
                    add(va, vb, vc, k / 3, back, cuts);
                    continue;
                }
            }
            const float depth = clip[a].z + clip[b].z + clip[c].z;
            if (std::isfinite(depth)) faces.push_back({depth, k / 3, back, -1});
            continue;
        }
        const ClipVertex in[3] = {makeClipVertex(a), makeClipVertex(b), makeClipVertex(c)};
        ClipVertex poly[4];
        int pn = 0;
        for (int e = 0; e < 3; e++) {
            const ClipVertex& u = in[e];
            const ClipVertex& w = in[(e + 1) % 3];
            const bool ui = u.clip.w >= kNear, wi = w.clip.w >= kNear;
            if (ui) poly[pn++] = u;
            if (ui != wi) {
                const float f = (kNear - u.clip.w) / (w.clip.w - u.clip.w);
                poly[pn] = LerpVertex(u, w, f);
                poly[pn++].clip.w = kNear;
            }
        }
        const int triIndex = k / 3;
        for (int t0 = 1; t0 + 1 < pn; t0++) {
            const ClipVertex& v0 = poly[0], &v1 = poly[t0], &v2 = poly[t0 + 1];
            const SkPoint p0{v0.clip.x / v0.clip.w, v0.clip.y / v0.clip.w};
            const SkPoint p1{v1.clip.x / v1.clip.w, v1.clip.y / v1.clip.w};
            const SkPoint p2{v2.clip.x / v2.clip.w, v2.clip.y / v2.clip.w};
            if (!(p0.isFinite() && p1.isFinite() && p2.isFinite())) continue;
            const bool back = ((p1 - p0).cross(p2 - p0)) * mirror >= 0;
            if (back && !m.twoSided) continue;
            add(v0, v1, v2, triIndex, back, m.slots[triIndex] >= 0 ? pieces(v0, v1, v2) : 1);
        }
    }
    if (!ordered) std::sort(faces.begin(), faces.end(), [](const Face& x, const Face& y) { return x.depth > y.depth; });

    auto imageOf = [&](const Face& f) { return slotImage(f.clipped >= 0 ? clipped[(size_t)f.clipped].slot : m.slots[f.index]); };
    int alone = -1;
    auto shade = [&](const SkV3& norm, const SkV3& pos, uint32_t baseColor, uint32_t tint, bool back) -> SkColor {
        const SkV4 n = turn.map(norm.x, norm.y, norm.z, 0);
        const float length = SkV3{n.x, n.y, n.z}.length();
        const float facing = length > 0 ? SkV3{n.x, n.y, n.z}.dot(light) / length * (back ? -1.0f : 1.0f) : 0.0f;
        const float k = std::clamp(ambient + intensity * std::max(facing, 0.0f), 0.0f, 4.0f);
        const uint32_t c = tint == 0xffffffff ? baseColor : Tinted(baseColor, tint);
        SkV3 illumination{k, k, k};
        if (lights.count) {
            const SkV4 wn = worldTurn.map(norm.x, norm.y, norm.z, 0);
            const SkV4 wp = worldPlace.map(pos.x, pos.y, pos.z, 1);
            const float side = back ? -1.0f : 1.0f;
            const SkV3 normal{wn.x * side, wn.y * side, wn.z * side}, place{wp.x + p.location.x(), wp.y + p.location.y(), wp.z + p.z};
            illumination = Illuminate(lights, normal, place);
            if (alone >= 0) {
                LightSet one;
                one.lights[0] = lights.lights[(size_t)alone];
                one.count = 1;
                const SkV3 own = Illuminate(one, normal, place), weight{0.3f, 0.59f, 0.11f};
                return SkColorSetARGB(Unit(own.dot(weight) / std::max(illumination.dot(weight), 1e-4f)), 0, 0, 0);
            }
        }
        auto lit = [&](int shift, float value) { return (U8CPU)std::min(255.0f, ((c >> shift) & 0xff) * std::clamp(value, 0.0f, 4.0f) + 0.5f); };
        return SkColorSetARGB(c >> 24, lit(16, illumination.x), lit(8, illumination.y), lit(0, illumination.z));
    };

    std::map<SkImage*, int> sources;
    const auto lay = [&](SkCanvas* canvas, depth::Pass* pass, float alpha) {
        for (size_t start = 0, end; start < faces.size(); start = end) {
            SkImage* const image = alone < 0 ? imageOf(faces[start]) : nullptr;
            for (end = start + 1; end < faces.size() && (alone >= 0 || imageOf(faces[end]) == image);) end++;
            SkVertices::Builder builder(SkVertices::kTriangles_VertexMode, (int)(end - start) * 3, 0,
                                        SkVertices::kHasColors_BuilderFlag | (image ? SkVertices::kHasTexCoords_BuilderFlag : 0));
            if (!builder.isValid()) continue;
            SkPoint* positions = builder.positions();
            SkPoint* uvs = builder.texCoords();
            SkColor* colors = builder.colors();
            int out = 0;
            for (auto f = faces.begin() + start; f != faces.begin() + end; ++f) {
                const int part = tints.empty() ? -1 : (f->clipped >= 0 ? clipped[(size_t)f->clipped].part : m.parts[(size_t)f->index]);
                const auto tintAt = part >= 0 ? tints.find(part) : tints.end();
                const uint32_t tint = tintAt != tints.end() ? tintAt->second : 0xffffffff;
                if (f->clipped >= 0) {
                    const ClipTri& ct = clipped[(size_t)f->clipped];
                    for (int i = 0; i < 3; i++, out++) {
                        const ClipVertex& cv = ct.v[i];
                        positions[out] = {cv.clip.x / cv.clip.w, cv.clip.y / cv.clip.w};
                        if (uvs) uvs[out] = {cv.uv.x * image->width(), cv.uv.y * image->height()};
                        colors[out] = shade(cv.normal, cv.world, cv.color, tint, f->back);
                    }
                } else {
                    for (int i = 0; i < 3; i++, out++) {
                        const int v = m.triangles[f->index * 3 + i];
                        positions[out] = screen(v);
                        if (uvs) uvs[out] = {m.uvs[v * 2] * image->width(), m.uvs[v * 2 + 1] * image->height()};
                        colors[out] = shade({normalAt[v * 3], normalAt[v * 3 + 1], normalAt[v * 3 + 2]},
                                            {vertexAt[v * 3], vertexAt[v * 3 + 1], vertexAt[v * 3 + 2]}, m.colors[v], tint, f->back);
                    }
                }
            }
            SkPaint paint;
            paint.setColor4f({1, 1, 1, std::clamp(alpha, 0.0f, 1.0f)});
            if (alone >= 0) paint.setBlendMode(SkBlendMode::kSrc);
            if (image) paint.setShader(image->makeShader(SkTileMode::kRepeat, SkTileMode::kRepeat, SkSamplingOptions(SkFilterMode::kLinear)));
            if (pass) {
                auto [at, fresh] = sources.try_emplace(image);
                if (fresh) at->second = pass->add(SkMatrix::I(), pass->styled(paint));
                for (size_t k = 0; k < end - start; k++) {
                    const Face& f = faces[start + k];
                    float depths[3];
                    if (f.clipped >= 0) {
                        const ClipTri& ct = clipped[(size_t)f.clipped];
                        depths[0] = ct.v[0].clip.z;
                        depths[1] = ct.v[1].clip.z;
                        depths[2] = ct.v[2].clip.z;
                    } else {
                        const int* corner = &m.triangles[f.index * 3];
                        depths[0] = clip[corner[0]].z;
                        depths[1] = clip[corner[1]].z;
                        depths[2] = clip[corner[2]].z;
                    }
                    pass->triangle(at->second, positions + k * 3, uvs ? uvs + k * 3 : nullptr, colors + k * 3, f.depth / 3, depths);
                }
                continue;
            }
            canvas->drawVertices(builder.detach(), SkBlendMode::kModulate, paint);
        }
    };
    PhotoLamp lamp;
    const sk_sp<SkImage> photo = l.sight.layers && PhotoLight(*l.sight.layers, timeMs, &lamp) ? pictures(lamp.uri, lamp.id) : nullptr;
    const bool real = !source.surfaces.empty() || photo, veiled = std::any_of(lights.lights.begin(), lights.lights.end(), [](const Light& o) { return o.shadow; });
    if ((real || veiled) && !faces.empty()) {
        std::vector<Triangle> triangles;
        triangles.reserve(faces.size());
        SkRect bounds = SkRect::MakeEmpty();
        for (const Face& f : faces) {
            Triangle& tri = triangles.emplace_back();
            tri.image = imageOf(f);
            tri.back = f.back;
            tri.part = f.clipped >= 0 ? clipped[(size_t)f.clipped].part : m.parts.empty() ? -1 : m.parts[(size_t)f.index];
            for (int i = 0; i < 3; i++) {
                const ClipVertex v = f.clipped >= 0 ? clipped[(size_t)f.clipped].v[i] : makeClipVertex(m.triangles[f.index * 3 + i]);
                tri.corners[i] = {{v.clip.x / v.clip.w, v.clip.y / v.clip.w}, v.uv, v.normal, v.world, v.color};
            }
            const SkPoint p[3] = {tri.corners[0].at, tri.corners[1].at, tri.corners[2].at};
            const SkRect own = SkRect::BoundsOrEmpty(p);
            bounds = triangles.size() == 1 ? own : SkRect::MakeLTRB(std::min(bounds.fLeft, own.fLeft), std::min(bounds.fTop, own.fTop), std::max(bounds.fRight, own.fRight), std::max(bounds.fBottom, own.fBottom));
        }
        SkIRect area = canvas->getDeviceClipBounds();
        if (!bounds.isFinite() || !bounds.intersect(SkRect::Make(area)) || !area.intersect(bounds.roundOut())) return;
        Studio studio;
        studio.turn = turn;
        studio.keyFrom = light;
        const SkM44 world = SkM44::Rotate({0, 0, 1}, p.rotation * kRadians) * p.tilt, eyeTurn = p.turn * world.transpose();
        float reach = 1;
        if (lights.count || photo) {
            SkV3 dim{0, 0, 0};
            for (int i = 0; i < lights.count; i++) {
                Light own = lights.lights[i];
                own.color = Linear(own.color);
                const float share = own.intensity * (own.type == 0 ? 1.0f : 0.15f);
                dim = {dim.x + own.color.x * share, dim.y + own.color.y * share, dim.z + own.color.z * share};
                if (own.type == 0) continue;
                const SkV4 d = eyeTurn.map(own.direction.x, own.direction.y, own.direction.z, 0);
                const SkV4 at = eyeTurn.map(own.position.x - p.location.x(), own.position.y - p.location.y(), own.position.z - p.z, 0);
                own.direction = {d.x, d.y, d.z};
                own.position = {at.x, at.y, at.z};
                studio.lights.push_back(own);
            }
            studio.sky = dim;
            for (const Triangle& tri : triangles) for (const Corner& c : tri.corners) {
                const SkV4 at = worldPlace.map(c.place.x, c.place.y, c.place.z, 1);
                reach = std::max({reach, std::fabs(at.x), std::fabs(at.y), std::fabs(at.z)});
            }
            reach *= 1.7321f;
        } else {
            const float room = ambient / 0.35f * 0.8f, lamp = intensity * 0.8f;
            studio.sky = {room, room, room};
            studio.key = {lamp, lamp, lamp};
        }
        studio.place = SkM44::Scale(1 / reach, 1 / reach, 1 / reach) * eyeTurn * worldPlace;
        studio.reach = p.turn * SkM44::Scale(sx, sy, sz) * spin;
        const SkM44 lens = device * p.space * p.turn.transpose();
        const SkMatrix seen = SkMatrix::MakeAll(lens.rc(0, 0), lens.rc(0, 1), lens.rc(0, 2), lens.rc(1, 0), lens.rc(1, 1), lens.rc(1, 2), lens.rc(3, 0), lens.rc(3, 1), lens.rc(3, 2));
        const float across = std::fabs(lens.rc(3, 0)) + std::fabs(lens.rc(3, 1)) + std::fabs(lens.rc(3, 2));
        studio.even = !(across > 1e-9f) || !seen.invert(&studio.ray);
        if (!studio.even) {
            SkMatrix ray = studio.ray;
            const float cx = bounds.centerX(), cy = bounds.centerY();
            if (ray.getPerspX() * cx + ray.getPerspY() * cy + ray.get(SkMatrix::kMPersp2) < 0) {
                for (int i = 0; i < 9; i++) ray.set(i, -ray.get(i));
                studio.ray = ray;
            }
        }
        studio.tint = [&](int part) {
            const auto at = tints.find(part);
            return part >= 0 && at != tints.end() ? at->second : 0xffffffff;
        };
        studio.map = slotImage;
        const float pixels = (float)area.width() * (float)area.height();
        SkCanvas* const target = Shifted::Target(canvas);
        const int fine = pixels <= (target->recordingContext() || target->recorder() ? SmallDevice() ? 5e5f : 2.1e6f : 3e5f) ? 2 : 1;
        if (photo) {
            const SkM44 back = lamp.turn.transpose() * eyeTurn.transpose();
            studio.around = Surroundings(target, photo, SmallDevice() || FastShutterBlur() || !(target->recordingContext() || target->recorder()) ? 512 : 1024);
            studio.toPhoto = SkMatrix::MakeAll(back.rc(0, 0), back.rc(0, 1), back.rc(0, 2), back.rc(1, 0), back.rc(1, 1), back.rc(1, 2), back.rc(2, 0), back.rc(2, 1), back.rc(2, 2));
            studio.gain = lamp.gain;
        }
        std::vector<sk_sp<SkImage>> veils;
        if (veiled) {
            std::vector<Spot> spots;
            spots.reserve(triangles.size() * 3);
            for (const Triangle& tri : triangles) for (const Corner& c : tri.corners) spots.push_back({c.at, c.place, c.normal * (tri.back ? -1.0f : 1.0f)});
            veils = VeilsOver(target, l, p, lights, spots, full, area, fine, timeMs, pictures);
            for (int i = 0; i < lights.count; i++) if (lights.lights[(size_t)i].type != 0) studio.veils.push_back(veils[(size_t)i]);
        }
        const auto plainly = [&] {
            Developed made;
            const SkImageInfo info = SkImageInfo::Make(area.width() * fine, area.height() * fine, kN32_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
            sk_sp<SkSurface> surface = target->makeSurface(info);
            if (!surface && !target->recordingContext() && !target->recorder()) surface = SkSurfaces::Raster(info);
            if (!surface) return made;
            SkCanvas* const to = surface->getCanvas();
            to->clear(SK_ColorTRANSPARENT);
            to->scale((float)fine, (float)fine);
            to->translate(-area.left(), -area.top());
            lay(to, nullptr, 1);
            for (alone = 0; alone < lights.count; alone++) {
                if (!veils[(size_t)alone]) continue;
                SkPaint over, keep;
                over.setBlendMode(SkBlendMode::kSrcATop);
                keep.setBlendMode(SkBlendMode::kDstIn);
                to->saveLayer(nullptr, &over);
                lay(to, nullptr, 1);
                to->drawImageRect(veils[(size_t)alone], SkRect::Make(area), SkSamplingOptions(), &keep);
                to->restore();
            }
            alone = -1;
            made.image = Snapshot(target, surface.get());
            return made;
        };
        if (const Developed made = real ? Develop(target, source, triangles, studio, reach, area, fine, pass != nullptr) : plainly(); made.image) {
            const SkSamplingOptions smooth(fine > 1 ? SkFilterMode::kLinear : SkFilterMode::kNearest);
            SkPaint paint;
            paint.setAlphaf(std::clamp(alpha, 0.0f, 1.0f));
            canvas->save();
            canvas->resetMatrix();
            if (pass) {
                const auto add = [&](const sk_sp<SkImage>& image) {
                    paint.setShader(image->makeShader(SkTileMode::kClamp, SkTileMode::kClamp, smooth, SkMatrix::Translate(area.left(), area.top()).preScale(1.0f / fine, 1.0f / fine)));
                    return pass->add(SkMatrix::I(), pass->styled(paint));
                };
                const int solid = add(made.image), panes = made.panes ? add(made.panes) : solid;
                const SkColor white[3] = {SK_ColorWHITE, SK_ColorWHITE, SK_ColorWHITE};
                for (size_t i = 0; i < faces.size(); i++) {
                    const Face& f = faces[i];
                    SkPoint at[3];
                    float depths[3];
                    for (int c = 0; c < 3; c++) {
                        at[c] = triangles[i].corners[c].at;
                        depths[c] = f.clipped >= 0 ? clipped[(size_t)f.clipped].v[c].clip.z : clip[(size_t)m.triangles[f.index * 3 + c]].z;
                    }
                    const int part = triangles[i].part;
                    pass->triangle(part >= 0 && (size_t)part < made.sheer.size() && made.sheer[(size_t)part] ? panes : solid, at, at, white, f.depth / 3, depths);
                }
            } else {
                canvas->drawImageRect(made.image, SkRect::Make(area), smooth, &paint);
            }
            canvas->restore();
            return;
        }
    }
    canvas->save();
    canvas->resetMatrix();
    lay(canvas, pass, alpha);
    canvas->restore();
}

}
