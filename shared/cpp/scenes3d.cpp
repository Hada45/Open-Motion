#include "scenes3d.h"

#include "include/core/SkCanvas.h"
#include "include/core/SkColorSpace.h"
#include "include/core/SkImage.h"
#include "include/core/SkPaint.h"
#include "include/core/SkPath.h"
#include "include/core/SkPicture.h"
#include "include/core/SkPictureRecorder.h"
#include "include/core/SkRRect.h"
#include "include/core/SkShader.h"
#include "include/core/SkSurface.h"
#include "include/core/SkVertices.h"
#include "include/effects/SkGradient.h"
#include "include/effects/SkRuntimeEffect.h"
#include <algorithm>
#include <array>
#include <cmath>
#include <map>
#include <mutex>
#include <numeric>
#include <string>
#include <utility>
#include <vector>

namespace am::scenes3d {
namespace {

constexpr float kPi = 3.14159265f, kDegree = kPi / 180;

using Colour = SkColor4f;

float Mix(float a, float b, float t) { return a + (b - a) * t; }
Colour Mix(const Colour& a, const Colour& b, float t) { return {Mix(a.fR, b.fR, t), Mix(a.fG, b.fG, t), Mix(a.fB, b.fB, t), Mix(a.fA, b.fA, t)}; }
Colour Times(const Colour& c, float k) { return {std::clamp(c.fR * k, 0.0f, 1.0f), std::clamp(c.fG * k, 0.0f, 1.0f), std::clamp(c.fB * k, 0.0f, 1.0f), c.fA}; }
Colour Grey(float v) { return {v, v, v, 1}; }
float Step(float a, float b, float x) {
    const float t = std::clamp((x - a) / (b - a), 0.0f, 1.0f);
    return t * t * (3 - 2 * t);
}
SkV3 Unit(const SkV3& v) {
    const float n = v.length();
    return n > 1e-9f ? v * (1 / n) : SkV3{0, 0, -1};
}
Colour Linear(const Colour& c) {
    const auto part = [](float v) { return std::pow(std::max(v, 0.0f), 2.2f); };
    return {part(c.fR), part(c.fG), part(c.fB), c.fA};
}
float Coded(float c) { return std::pow(std::clamp(c, 0.0f, 1.0f), 1 / 2.2f); }

struct Lens {
    SkM44 turn;
    SkV3 middle{0, 0, 0}, eye{0, 0, -1};
    float distance = 1, zoom = 1, pixel = 1;
    SkPoint centre{0, 0};
    SkMatrix placed;

    Lens(const Setting& value, const Stage& stage, const SkV3& middle, float size, float reach) : middle(middle), placed(stage.placed) {
        turn = stage.turn * SkM44::Rotate({0, 0, 1}, value("rotZ", 0, 0) * -kDegree) * SkM44::Rotate({1, 0, 0}, value("rotX", 0, 0) * -kDegree) *
               SkM44::Rotate({0, 1, 0}, value("rotY", 0, 0) * -kDegree);
        const float flat = 1 - std::clamp(value("perspective", 0, 0.5f), 0.0f, 1.0f);
        distance = std::max((2 + 40 * flat * flat * flat) * size, reach * 1.15f);
        zoom = std::clamp(value("scale", 0, 1), 0.01f, 100.0f);
        centre = {stage.box.centerX() + value("position", 0, 0), stage.box.centerY() + value("position", 1, 0)};
        pixel = std::max(stage.pixel * std::sqrt(std::fabs(placed.getScaleX() * placed.getScaleY() - placed.getSkewX() * placed.getSkewY())), 1e-3f);
        const SkV4 back = turn.transpose().map(0, 0, -distance, 0);
        eye = middle + SkV3{back.x, back.y, back.z};
    }
    SkV3 seen(const SkV3& p) const {
        const SkV4 q = turn.map(p.x - middle.x, p.y - middle.y, p.z - middle.z, 0);
        return {q.x, q.y, q.z + distance};
    }
    SkPoint project(const SkV3& p) const {
        const SkV3 q = seen(p);
        const float k = zoom * distance / std::max(q.z, distance * 0.02f);
        return {centre.fX + q.x * k, centre.fY + q.y * k};
    }
    SkMatrix plane(const SkV3& at, const SkV3& u, const SkV3& v) const {
        const SkV4 a = turn.map(u.x, u.y, u.z, 0), b = turn.map(v.x, v.y, v.z, 0);
        const SkV3 o = seen(at);
        const float k = zoom * distance;
        return placed * SkMatrix::MakeAll(k * a.x + centre.fX * a.z, k * b.x + centre.fX * b.z, k * o.x + centre.fX * o.z, k * a.y + centre.fY * a.z,
                                          k * b.y + centre.fY * b.z, k * o.y + centre.fY * o.z, a.z, b.z, o.z);
    }
    bool faces(const SkV3& at, const SkV3& normal) const { return normal.dot(eye - at) > 0; }
    SkV3 lamp(const Setting& value) const {
        const float a = value("light", 0, 135) * kDegree;
        const SkV4 l = turn.transpose().map(std::cos(a), -std::sin(a), -1.2f, 0);
        return Unit({l.x, l.y, l.z});
    }
    float across(const SkV3& a, const SkV3& b) const { return SkPoint::Distance(project(a), project(b)) * pixel; }
};

struct Dot {
    SkV3 at;
    SkPoint uv{0, 0};
    Colour colour{1, 1, 1, 1};
};

struct Grid {
    int across, down;
    std::vector<Dot> dots;

    Grid(int across, int down) : across(across), down(down), dots((size_t)across * down) {}
    int index(int i, int j) const { return j * across + i % across; }
    Dot& at(int i, int j) { return dots[(size_t)index(i, j)]; }
};

enum Border { kLeft = 1, kRight = 2, kTop = 4, kBottom = 8 };

struct Push {
    SkVector sum{0, 0};
    int count = 0;

    SkVector by(float length) const {
        const float n = sum.dot(sum);
        if (count == 0 || !(n > 1e-6f)) return {0, 0};
        SkVector v = sum * (count / n);
        const float far = v.length();
        if (far > 2) v.scale(2 / far);
        return v * length;
    }
};

bool Flat(const SkPoint& a, const SkPoint& b, const SkPoint& c, float pixel) {
    const float longest = std::max({SkPoint::Distance(a, b), SkPoint::Distance(b, c), SkPoint::Distance(c, a)});
    return !(std::fabs(SkPoint::CrossProduct(b - a, c - a)) * pixel > 0.002f * longest);
}

void Lay(SkCanvas* canvas, const Lens& lens, const Grid& g, int soft, int lap = 0, const sk_sp<SkShader>& shader = nullptr, float side = 1) {
    const int columns = g.across - 1, rows = g.down - 1;
    if (columns < 1 || rows < 1) return;
    std::vector<SkPoint> at(g.dots.size());
    for (size_t i = 0; i < at.size(); i++) {
        at[i] = lens.project(g.dots[i].at);
        if (!at[i].isFinite()) return;
    }
    std::vector<char> shown((size_t)columns * rows);
    bool any = false;
    for (int j = 0; j < rows; j++) for (int i = 0; i < columns; i++) {
        const SkV3 &a = g.dots[g.index(i, j)].at, &b = g.dots[g.index(i + 1, j)].at, &c = g.dots[g.index(i + 1, j + 1)].at, &d = g.dots[g.index(i, j + 1)].at;
        const SkV3 out = (d - b).cross(c - a);
        const bool seen = side * out.dot(lens.eye - (a + b + c + d) * 0.25f) > 0;
        shown[(size_t)j * columns + i] = seen;
        any = any || seen;
    }
    if (!any) return;
    struct Rim { int from, to; SkVector out; };
    std::vector<Push> fade(at.size()), grow(at.size());
    std::vector<Rim> edges, turns;
    const auto visible = [&](int i, int j) { return shown[(size_t)j * columns + i] != 0; };
    for (int j = 0; j < rows; j++) for (int i = 0; i < columns; i++) {
        if (!visible(i, j)) continue;
        const int c[4] = {g.index(i, j), g.index(i + 1, j), g.index(i + 1, j + 1), g.index(i, j + 1)};
        const SkPoint inside = (at[c[0]] + at[c[1]] + at[c[2]] + at[c[3]]) * 0.25f;
        const auto edge = [&](int from, int to, bool border, int side, bool next) {
            const bool ends = border && !(soft & side);
            if (border ? ends && !(lap & side) : next) return;
            SkVector along = at[to] - at[from];
            if (!along.normalize()) return;
            SkVector away = {along.fY, -along.fX};
            if (away.dot(inside - at[from]) > 0) away = -away;
            for (const int v : {from, to}) {
                Push& p = ends ? grow[v] : fade[v];
                p.sum += away;
                p.count++;
            }
            if (!ends) edges.push_back({from, to, away});
            if (!border) turns.push_back({from, to, away});
        };
        const bool first = i == 0, last = i == columns - 1;
        edge(c[0], c[3], first, kLeft, first || visible(i - 1, j));
        edge(c[1], c[2], last, kRight, last || visible(i + 1, j));
        edge(c[0], c[1], j == 0, kTop, j == 0 || visible(i, j - 1));
        edge(c[3], c[2], j == rows - 1, kBottom, j == rows - 1 || visible(i, j + 1));
    }
    const float half = 0.5f / lens.pixel;
    std::vector<SkPoint> inner(at.size()), outer(at.size());
    for (size_t i = 0; i < at.size(); i++) {
        SkPoint base = at[i] + grow[i].by(2 * half);
        if (!fade[i].count) for (const Rim& e : turns) {
            const SkVector along = at[e.to] - at[e.from], here = base - at[e.from];
            const float past = here.dot(e.out) + half, place = here.dot(along);
            if (past > 0 && past < 3 * half && place >= 0 && place <= along.dot(along)) base -= e.out * past;
        }
        inner[i] = base - fade[i].by(half);
        outer[i] = base + fade[i].by(half);
    }
    std::vector<SkColor> tint(at.size());
    for (size_t i = 0; i < at.size(); i++) tint[i] = g.dots[i].colour.toSkColor();
    std::vector<SkPoint> places, marks;
    std::vector<SkColor> colours;
    const size_t most = ((size_t)columns * rows + edges.size()) * 6;
    places.reserve(most);
    marks.reserve(most);
    colours.reserve(most);
    const auto put = [&](int i, const SkPoint& p, bool shows) {
        places.push_back(lens.placed.mapPoint(p));
        colours.push_back(shows ? tint[(size_t)i] : SkColorSetA(tint[(size_t)i], 0));
        marks.push_back(g.dots[(size_t)i].uv);
    };
    for (int j = 0; j < rows; j++) for (int i = 0; i < columns; i++) {
        if (!visible(i, j)) continue;
        const int a = g.index(i, j), b = g.index(i + 1, j), c = g.index(i + 1, j + 1), d = g.index(i, j + 1);
        if (!Flat(inner[a], inner[b], inner[c], lens.pixel)) for (const int v : {a, b, c}) put(v, inner[v], true);
        if (!Flat(inner[a], inner[c], inner[d], lens.pixel)) for (const int v : {a, c, d}) put(v, inner[v], true);
    }
    for (const auto& [a, b, out] : edges) {
        put(a, inner[a], true);
        put(b, inner[b], true);
        put(b, outer[b], false);
        put(a, inner[a], true);
        put(b, outer[b], false);
        put(a, outer[a], false);
    }
    SkPaint paint;
    paint.setColor(SK_ColorWHITE);
    paint.setShader(shader);
    canvas->drawVertices(SkVertices::MakeCopy(SkVertices::kTriangles_VertexMode, (int)places.size(), places.data(), shader ? marks.data() : nullptr, colours.data()), SkBlendMode::kModulate, paint);
}

std::vector<size_t> Hull(const std::vector<SkPoint>& at) {
    std::vector<size_t> order(at.size()), hull;
    std::iota(order.begin(), order.end(), (size_t)0);
    std::sort(order.begin(), order.end(), [&](size_t a, size_t b) { return at[a].fX != at[b].fX ? at[a].fX < at[b].fX : at[a].fY < at[b].fY; });
    for (int way = 0; way < 2; way++) {
        const size_t base = hull.size();
        for (const size_t i : order) {
            while (hull.size() >= base + 2 && SkPoint::CrossProduct(at[hull.back()] - at[hull[hull.size() - 2]], at[i] - at[hull.back()]) <= 0) hull.pop_back();
            hull.push_back(i);
        }
        hull.pop_back();
        std::reverse(order.begin(), order.end());
    }
    return hull;
}

void LayBody(SkCanvas* canvas, const Lens& lens, const Grid& g, std::vector<SkPoint> at) {
    const std::vector<size_t> hull = Hull(at);
    const size_t sides = hull.size();
    if (sides < 3) return;
    const float half = 0.5f / lens.pixel;
    std::vector<SkPoint> from(sides);
    std::vector<SkVector> in(sides), corner(sides);
    for (size_t i = 0; i < sides; i++) {
        from[i] = at[hull[i]];
        const SkVector along = at[hull[(i + 1) % sides]] - from[i];
        in[i] = SkVector{-along.fY, along.fX} * (1 / std::max(along.length(), 1e-9f));
    }
    for (size_t i = 0; i < sides; i++) {
        const SkVector both = in[i] + in[(i + sides - 1) % sides];
        corner[i] = both * (half * 2 / std::max(both.dot(both), 1.0f));
    }
    std::vector<std::array<int, 4>> cells;
    std::vector<char> used(at.size());
    for (int j = 0; j < g.down - 1; j++) for (int i = 0; i < g.across; i++) {
        const std::array<int, 4> c = {g.index(i, j), g.index(i + 1, j), g.index(i + 1, j + 1), g.index(i, j + 1)};
        const SkV3 &p = g.dots[(size_t)c[0]].at, &q = g.dots[(size_t)c[1]].at, &r = g.dots[(size_t)c[2]].at, &t = g.dots[(size_t)c[3]].at;
        if ((t - q).cross(r - p).dot(lens.eye - (p + q + r + t) * 0.25f) <= 0) continue;
        cells.push_back(c);
        for (const int v : c) used[(size_t)v] = 1;
    }
    for (size_t k = 0; k < at.size(); k++) {
        SkPoint& p = at[k];
        for (int pass = 0; used[k] && pass < 2; pass++) {
            used[k] = 0;
            for (size_t i = 0; i < sides; i++) {
                const float inside = in[i].dot(p - from[i]);
                if (inside >= half) continue;
                p += in[i] * (half - inside);
                used[k] = 1;
            }
        }
    }
    std::vector<SkColor> tint(at.size());
    for (size_t i = 0; i < at.size(); i++) tint[i] = g.dots[i].colour.toSkColor();
    std::vector<SkPoint> places;
    std::vector<SkColor> colours;
    places.reserve(sides * 12 + at.size() * 6);
    colours.reserve(places.capacity());
    const auto put = [&](const SkPoint& p, SkColor c) {
        places.push_back(lens.placed.mapPoint(p));
        colours.push_back(c);
    };
    for (size_t i = 0; i < sides; i++) {
        const size_t k = (i + 1) % sides;
        const SkColor a = tint[hull[i]], b = tint[hull[k]];
        const float steps[4] = {-1, 1, 1, 3};
        for (int s = 0; s < 4; s += 2) {
            const SkPoint p[4] = {from[i] + corner[i] * steps[s], from[k] + corner[k] * steps[s], from[k] + corner[k] * steps[s + 1], from[i] + corner[i] * steps[s + 1]};
            for (const int v : {0, 1, 2, 0, 2, 3}) put(p[v], SkColorSetA(v == 0 || v == 3 ? a : b, s == 0 && v < 2 ? 0 : 255));
        }
    }
    for (const std::array<int, 4>& c : cells) {
        for (const auto& [u, v, w] : {std::array<int, 3>{c[0], c[1], c[2]}, std::array<int, 3>{c[0], c[2], c[3]}}) {
            if (Flat(at[(size_t)u], at[(size_t)v], at[(size_t)w], lens.pixel)) continue;
            for (const int k : {u, v, w}) put(at[(size_t)k], tint[(size_t)k]);
        }
    }
    SkPaint paint;
    paint.setColor(SK_ColorWHITE);
    canvas->drawVertices(SkVertices::MakeCopy(SkVertices::kTriangles_VertexMode, (int)places.size(), places.data(), nullptr, colours.data()), SkBlendMode::kModulate, paint);
}

struct Print {
    sk_sp<SkShader> shader;
    float width = 1, height = 1;
};

float Sharpness(float shown, float length) { return std::clamp(Mix(1.4f, 1.1f, Step(1000, 2500, shown)) * shown / length, 0.01f, 4096 / length); }

Print Develop(SkCanvas* device, float width, float height, const Painter& paint) {
    const float most = std::max(width, height), fit = most > 4096 ? 4096 / most : 1;
    const int w = std::max(8, (int)std::ceil(width * fit)), h = std::max(8, (int)std::ceil(height * fit));
    const auto fill = [&](SkCanvas* c) {
        c->scale(w / width, h / height);
        paint(c);
    };
    const SkSamplingOptions linear(SkFilterMode::kLinear);
    if (const sk_sp<SkSurface> surface = device->makeSurface(SkImageInfo::Make(w, h, kN32_SkColorType, kPremul_SkAlphaType, device->imageInfo().refColorSpace()))) {
        surface->getCanvas()->clear(SK_ColorTRANSPARENT);
        fill(surface->getCanvas());
        if (const sk_sp<SkImage> image = !device->recordingContext() && device->recorder() ? surface->makeTemporaryImage() : surface->makeImageSnapshot())
            return {image->makeShader(SkTileMode::kClamp, SkTileMode::kClamp, linear), (float)w, (float)h};
    }
    const SkRect tile = SkRect::MakeIWH(w, h);
    SkPictureRecorder recorder;
    fill(recorder.beginRecording(tile));
    return {recorder.finishRecordingAsPicture()->makeShader(SkTileMode::kClamp, SkTileMode::kClamp, SkFilterMode::kLinear, nullptr, &tile), (float)w, (float)h};
}

SkMatrix Fitted(const SkRect& from, const SkRect& to, int fit) {
    float x = to.width() / std::max(from.width(), 1e-3f), y = to.height() / std::max(from.height(), 1e-3f);
    if (fit < 2) x = y = fit == 0 ? std::max(x, y) : std::min(x, y);
    return SkMatrix::Translate(to.centerX(), to.centerY()).preScale(x, y).preTranslate(-from.centerX(), -from.centerY());
}

struct Studio {
    SkV3 eye, key;
    float size = 1, turned = 0, power = 1;

    float room(const SkV3& r, float soft) const {
        const float up = -r.y, around = std::atan2(r.x, -r.z) - turned;
        const auto panel = [&](float at, float wide, float bright) {
            const float turns = (around - at) / (2 * kPi), off = std::fabs(turns - std::round(turns)) * 2 * kPi;
            return bright * (1 - Step(wide - soft, wide + soft, off));
        };
        const float walls = panel(-0.95f, 0.34f, 1.25f) + panel(1.15f, 0.16f, 0.7f) + panel(2.5f, 0.5f, 0.55f);
        return Mix(0.07f, 0.34f, Step(-0.7f, 0.8f, up)) + walls * Step(-0.75f, 0.0f, up) * Mix(1, 0.55f, Step(0.3f, 1, up)) + 0.9f * Step(0.55f, 0.95f, up);
    }
    Colour metal(const Colour& base, const SkV3& at, const SkV3& normal, float soft) const {
        const SkV3 v = Unit(eye - at);
        const float facing = std::max(normal.dot(v), 0.3f);
        const SkV3 r = Unit(normal * (2 * normal.dot(v)) - v + at * (0.45f / size));
        const float light = room(r, soft) * power, grazing = (1 - facing) * (1 - facing), edge = grazing * grazing * (1 - facing) * 0.6f;
        const auto part = [&](float c) { return Coded(Mix(c, 1, edge) * light); };
        return {part(base.fR), part(base.fG), part(base.fB), 1};
    }
    Colour matte(const Colour& base, const SkV3& at, const SkV3& normal, float shine) const {
        const float light = (0.42f + 0.2f * -normal.y + 0.62f * std::max(normal.dot(key), 0.0f)) * power;
        const SkV3 half = Unit(key + Unit(eye - at));
        const float spot = shine * std::pow(std::max(normal.dot(half), 0.0f), 24.0f) * power;
        const auto part = [&](float c) { return Coded(c * light + spot); };
        return {part(base.fR), part(base.fG), part(base.fB), 1};
    }
};

struct Slab {
    SkV3 at, u, v;
    float a, b, corner, depth, round, roll;

    SkV3 front() const { return v.cross(u); }
};

using Finish = std::function<Colour(const SkV3&, const SkV3&)>;
using Plate = std::function<void(const SkMatrix&, const SkPath&)>;

void DrawSlab(SkCanvas* canvas, const Lens& lens, const Slab& s, const Finish& finish, const Plate& front, const Plate& back, const Colour* glass = nullptr) {
    struct Spot { SkPoint centre, normal; };
    struct Ring { float out, up, nOut, nUp; };
    const float corner = std::max(s.corner, s.round), a = s.a - corner, b = s.b - corner;
    const float dense = lens.zoom * lens.pixel;
    const int bend = std::clamp((int)(1.1f * std::sqrt(corner * dense)), 4, 24), side = std::clamp((int)(std::max(a, b) * dense / 40), 1, 6);
    std::vector<Spot> spots;
    const SkPoint corners[4] = {{a, b}, {a, -b}, {-a, -b}, {-a, b}};
    for (int k = 0; k < 4; k++) {
        const float from = 90.0f - 90 * k;
        for (int i = 0; i <= bend; i++) {
            const float angle = (from - 90.0f * i / bend) * kDegree;
            spots.push_back({corners[k], {std::cos(angle), std::sin(angle)}});
        }
        for (int i = 1; i < side; i++) spots.push_back({corners[k] + (corners[(k + 1) % 4] - corners[k]) * ((float)i / side), spots.back().normal});
    }
    const float lap = std::min(3 / lens.pixel, (corner - s.round) * 0.5f + std::min(a, b) * 0.2f), half = s.depth / 2;
    std::vector<Ring> rings = {{-lap, half, 0, 1}};
    const int curve = s.roll * dense < 5 ? 3 : 5;
    for (int end = 0; end < 2; end++) for (int i = 0; i <= curve; i++) {
        const float angle = (end ? -90.0f * i / curve : 90.0f - 90.0f * i / curve) * kDegree, c = std::cos(angle), w = std::sin(angle);
        const float nx = c / std::max(s.round, 1e-6f), ny = w / std::max(s.roll, 1e-6f), n = std::sqrt(nx * nx + ny * ny);
        rings.push_back({s.round * c, (end ? s.roll - half : half - s.roll) + s.roll * w, nx / n, ny / n});
    }
    rings.push_back({-lap, -half, 0, -1});
    const SkV3 n = s.front();
    Grid g((int)spots.size(), (int)rings.size());
    for (int j = 0; j < g.down; j++) for (int i = 0; i < g.across; i++) {
        const Ring& r = rings[(size_t)j];
        const Spot& p = spots[(size_t)i];
        const SkPoint flat = p.centre + p.normal * std::max(corner - s.round + r.out, 0.0f);
        const SkV3 normal = (s.u * p.normal.fX + s.v * p.normal.fY) * r.nOut + n * r.nUp;
        Dot& d = g.at(i, j);
        d.at = s.at + s.u * flat.fX + s.v * flat.fY + n * r.up;
        d.colour = finish(d.at, normal);
    }
    std::vector<SkPoint> at(g.dots.size());
    for (size_t i = 0; i < at.size(); i++) {
        at[i] = lens.project(g.dots[i].at);
        if (!at[i].isFinite()) return;
    }
    const bool ahead = lens.faces(s.at + n * half, n);
    if (ahead || lens.faces(s.at - n * half, -n)) {
        const int border = ahead ? 1 : g.down - 2;
        const SkV3 out = ahead ? n : -n, plate = s.at + out * half;
        const Colour face = ahead && glass ? *glass : finish(plate, out);
        const SkPoint middle = lens.project(plate);
        for (int i = 0; i < g.across; i++) {
            const auto seen = [&](int column, int row) { return at[(size_t)g.index(column, row)]; };
            const SkPoint edge = seen(i, border);
            SkVector away = seen(i + 1, border) - seen(i + g.across - 1, border);
            if (!away.normalize()) continue;
            away = {away.fY, -away.fX};
            if (away.dot(edge - middle) < 0) away = -away;
            float wide = 0;
            for (int j = 0; j < g.down; j++) wide = std::max(wide, away.dot(seen(i, j) - edge));
            const float shown = std::min(wide * lens.pixel, 1.0f);
            for (int j = 0; j < g.down; j++) g.at(i, j).colour = Mix(face, g.at(i, j).colour, shown);
        }
    }
    LayBody(canvas, lens, g, std::move(at));
    const SkRect face = SkRect::MakeLTRB(s.round - s.a, s.round - s.b, s.a - s.round, s.b - s.round);
    const SkPath outline = SkPath::RRect(SkRRect::MakeRectXY(face, corner - s.round, corner - s.round));
    const auto plate = [&](const SkV3& at, const SkV3& u, const SkV3& out, const Plate& draw) {
        if (!draw || !lens.faces(at, out)) return;
        const SkMatrix m = lens.plane(at, u, s.v);
        draw(m, outline.makeTransform(m));
    };
    plate(s.at + n * half, s.u, n, front);
    plate(s.at - n * half, -s.u, -n, back);
}

SkPaint Solid(const Colour& c) {
    SkPaint p;
    p.setAntiAlias(true);
    p.setColor4f(c);
    return p;
}

SkPaint Shaded(const SkPoint& from, const SkPoint& to, const Colour& a, const Colour& b, const SkMatrix& m) {
    const SkPoint ends[2] = {from, to};
    const Colour colours[2] = {a, b};
    SkPaint p;
    p.setAntiAlias(true);
    p.setDither(true);
    p.setShader(SkShaders::LinearGradient(ends, SkGradient(SkGradient::Colors(colours, SkTileMode::kClamp), {}), &m));
    return p;
}

constexpr char kFloor[] = R"(
uniform float4 rest[3];
uniform float4 look[3];
uniform float4 foot[2];
uniform float4 rise[2];
uniform float3 key;
uniform float spread;
uniform float dome;
uniform float lamp;
uniform float strength;
uniform float reach;

float ramp(float x, float w) { return 1.0 / (1.0 + exp(clamp(-1.7 * x / w, -40.0, 40.0))); }

float side(float3 a, float3 b) {
    float3 n = cross(a, b);
    float l = length(n);
    return l < 0.00001 ? 0.0 : acos(clamp(dot(a, b), -1.0, 1.0)) * n.y / l;
}

float hidden(float3 o, float z, float3 w, float3 up) {
    o.z = z;
    float3 a = normalize(o - w);
    float3 b = normalize(o + w);
    float3 c = normalize(o + w + up);
    float3 d = normalize(o - w + up);
    return min(abs(side(a, b) + side(b, c) + side(c, d) + side(d, a)) / 3.14159265, 1.0);
}

float band(float d, float y, float a, float b) {
    float r = inversesqrt(d * d + y * y);
    return d * r * atan((b - a) * r, 1.0 + a * b * r * r);
}

half4 main(float2 p) {
    float away = length(p) / reach;
    if (away > 1.0) return half4(0.0);
    float light = 1.0;
    for (int i = 0; i < RESTS; i++) {
        float2 d = abs(p - rest[i].xy) - rest[i].zw + look[i].z;
        light *= 1.0 - look[i].y * ramp(look[i].z - length(max(d, 0.0)) - min(max(d.x, d.y), 0.0), look[i].x);
    }
    for (int i = 0; i < WALLS; i++) {
        float3 from = foot[i].xyz - float3(p.x, 0.0, p.y);
        float3 up = rise[i].xyz;
        float gap = length(float3(max(abs(from.z) - rise[i].w, 0.0), 0.7 * max(abs(from.x) - foot[i].w, 0.0), 0.004 * reach + 0.6 * from.y));
        float covered;
        if (LEANS) {
            float3 w = float3(foot[i].w, 0.0, 0.0);
            float near = from.z < 0.0 ? -gap : gap;
            covered = mix(hidden(from, near, w, up), hidden(from, -near, w, up), 0.5 - 0.5 * smoothstep(0.0, gap, abs(from.z)));
        } else {
            covered = (band(gap, from.y, from.x - foot[i].w, from.x + foot[i].w) - band(gap, from.y + up.y, from.x - foot[i].w, from.x + foot[i].w)) / 3.14159265;
        }
        light *= 1.0 - dome * covered;
        float h = length(up);
        float3 tall = up / h;
        float3 n = cross(float3(1.0, 0.0, 0.0), tall);
        float facing = dot(key, n);
        float throws = smoothstep(0.02, 0.3, abs(facing));
        facing = facing < 0.0 ? min(facing, -0.03) : max(facing, 0.03);
        float t = dot(from, n) / facing;
        if (t > 0.0) {
            float3 q = key * t - from;
            float2 along = float2(key.x, dot(key, tall));
            float2 soft = spread * t * sqrt(1.0 + along * along / (facing * facing)) + 0.004 * reach;
            float2 at = float2(q.x, dot(q, tall)) / soft;
            float2 far = float2(foot[i].w, h) / soft;
            light *= 1.0 - lamp * throws * (ramp(at.x + far.x, 1.0) - ramp(at.x - far.x, 1.0)) * (ramp(at.y + (foot[i].y > 0.0 ? 0.0 : 0.02 * reach) / soft.y, 1.0) - ramp(at.y - far.y, 1.0));
        }
    }
    float fade = 1.0 - smoothstep(0.45, 1.0, away);
    float dark = (1.0 - light) * strength * fade * fade;
    float grain = fract(52.9829189 * fract(dot(floor(p / reach * 1500.0), float2(0.06711056, 0.00583715)))) - 0.5;
    return half4(0.0, 0.0, 0.0, half(clamp(dark + grain / 255.0 * step(0.002, dark), 0.0, 1.0)));
}
)";

struct Ground {
    int rests = 1;
    std::array<SkV4, 3> rest{};
    std::array<SkV4, 3> look{SkV4{1, 0, 0, 0}, SkV4{1, 0, 0, 0}, SkV4{1, 0, 0, 0}};
    std::array<SkV4, 2> foot{}, rise{};
    int walls = 0;
    SkV3 key{0, 1, 0};
    float spread = 0.3f, dome = 0.7f, lamp = 0.4f, strength = 1, reach = 1;
};

void DrawGround(SkCanvas* canvas, const Lens& lens, const Ground& g, const SkV3& at, const SkV3& x, const SkV3& z, const SkV3& up) {
    if (!(g.strength > 0) || !lens.faces(at, up)) return;
    static std::array<sk_sp<SkRuntimeEffect>, 24> made;
    static std::mutex lock;
    const bool leans = std::any_of(g.rise.begin(), g.rise.begin() + g.walls, [](const SkV4& r) { return r.z != 0; });
    sk_sp<SkRuntimeEffect> effect;
    {
        const std::lock_guard<std::mutex> hold(lock);
        sk_sp<SkRuntimeEffect>& kind = made[(size_t)(g.rests * 6 + g.walls * 2 + leans)];
        if (!kind) {
            std::string text = kFloor;
            const std::pair<const char*, std::string> parts[] = {{"RESTS", std::to_string(g.rests)}, {"WALLS", std::to_string(g.walls)}, {"LEANS", leans ? "true" : "false"}};
            for (const auto& [word, value] : parts) text.replace(text.find(word), 5, value);
            kind = SkRuntimeEffect::MakeForShader(SkString(text.c_str())).effect;
        }
        effect = kind;
    }
    if (!effect) return;
    SkRect room = SkRect::MakeLTRB(-g.reach, -g.reach, g.reach, g.reach);
    if (!g.walls) {
        SkRect near = SkRect::MakeEmpty();
        for (int i = 0; i < g.rests; i++) {
            const SkV4& r = g.rest[(size_t)i];
            const float soft = 4 * g.look[(size_t)i].x;
            near.join(SkRect::MakeLTRB(r.x - r.z - soft, r.y - r.w - soft, r.x + r.z + soft, r.y + r.w + soft));
        }
        if (!room.intersect(near)) return;
    }
    std::vector<SkV3> corners, kept;
    for (const SkPoint& c : {SkPoint{room.fLeft, room.fTop}, SkPoint{room.fRight, room.fTop}, SkPoint{room.fRight, room.fBottom}, SkPoint{room.fLeft, room.fBottom}}) corners.push_back(at + x * c.fX + z * c.fY);
    const float near = lens.distance * 0.05f;
    for (size_t i = 0; i < corners.size(); i++) {
        const SkV3 &p = corners[i], &q = corners[(i + 1) % corners.size()];
        const float a = lens.seen(p).z - near, b = lens.seen(q).z - near;
        if (a >= 0) kept.push_back(p);
        if ((a >= 0) != (b >= 0)) kept.push_back(p + (q - p) * (a / (a - b)));
    }
    if (kept.size() < 3) return;
    std::vector<SkPoint> outline;
    for (const SkV3& p : kept) outline.push_back(lens.placed.mapPoint(lens.project(p)));
    const SkMatrix m = lens.plane(at, x, z);
    SkRuntimeEffectBuilder b(effect);
    b.uniform("rest") = g.rest;
    b.uniform("look") = g.look;
    b.uniform("foot") = g.foot;
    b.uniform("rise") = g.rise;
    b.uniform("key") = Unit(g.key);
    b.uniform("spread") = g.spread;
    b.uniform("dome") = g.dome;
    b.uniform("lamp") = g.lamp;
    b.uniform("strength") = g.strength;
    b.uniform("reach") = g.reach;
    SkPaint paint;
    paint.setShader(b.makeShader(&m));
    if (paint.getShader()) canvas->drawPath(SkPath::Polygon(outline, true), paint);
}

constexpr char kGlass[] = R"(
uniform float2 size;
uniform float shift;
uniform float strength;
half4 main(float2 p) {
    float2 slant = float2(0.88, 0.47);
    float s = dot(p, slant) / dot(size, slant) - shift;
    float wide = 1.0 - smoothstep(-0.006, 0.006, s);
    float thin = smoothstep(0.07, 0.082, s) * (1.0 - smoothstep(0.17, 0.182, s));
    float a = strength * (wide * mix(0.1, 0.34, smoothstep(-1.3, 0.0, s)) + 0.2 * thin) * (0.75 - 0.45 * p.y / size.y);
    return half4(half(clamp(a, 0.0, 1.0)));
}
)";

void DrawReflection(SkCanvas* canvas, const SkPath& path, const SkMatrix& m, float a, float b, float shift, float strength) {
    static const sk_sp<SkRuntimeEffect> effect = SkRuntimeEffect::MakeForShader(SkString(kGlass)).effect;
    if (!effect || !(strength > 0)) return;
    SkRuntimeEffectBuilder builder(effect);
    builder.uniform("size") = SkV2{a, b};
    builder.uniform("shift") = shift;
    builder.uniform("strength") = std::min(strength, 1.0f);
    SkPaint paint;
    paint.setAntiAlias(true);
    paint.setShader(builder.makeShader(&m));
    if (paint.getShader()) canvas->drawPath(path, paint);
}

struct Build {
    float ratio, border, chin, corner, depth, round, roll;
};

constexpr Build kPhone = {2.05f, 0.042f, 0, 0.155f, 0.105f, 0.02f, 0.046f};
constexpr Build kTablet = {1.42f, 0.055f, 0, 0.075f, 0.036f, 0.008f, 0.015f};
constexpr Build kMonitor = {16 / 9.0f, 0.016f, 0.02f, 0.02f, 0.045f, 0.004f, 0.01f};

Colour ColourOf(const Setting& value, const char* name, const Colour& fallback) {
    const auto part = [&](int i, float v) { return std::clamp(value(name, i, v), 0.0f, 1.0f); };
    return {part(1, fallback.fR), part(2, fallback.fG), part(3, fallback.fB), part(0, 1)};
}

void Device(SkCanvas* canvas, SkCanvas* device, const std::string& id, const Setting& value, const Stage& stage, const Pages& pages) {
    const bool phone = id == "absent.phone3d", monitor = id == "absent.monitor3d";
    const Build& build = phone ? kPhone : monitor ? kMonitor : kTablet;
    const auto choice = [&](const char* name, int most) { return std::clamp((int)std::lround(value(name, 0, 0)), 0, most); };
    const SkRect picture = pages.box(0);
    if (picture.isEmpty()) return;
    const float wide = picture.width() / picture.height();
    const int direction = choice("direction", 2);
    const bool upright = direction == 0 ? wide < 1 || (wide == 1 && !monitor) : direction == 1;
    float ratio = std::clamp(value("ratio", 0, build.ratio), 1.0f, 4.0f);
    if (choice("shape", 1) == 0) ratio = std::clamp(upright ? 1 / wide : wide, 1.0f, 4.0f);
    const float border = build.border * std::clamp(value("border", 0, 1), 0.2f, 5.0f), inner = 1 - 2 * border;
    const float shortHalf = 0.5f, longHalf = inner * ratio / 2 + border;
    float a = upright ? shortHalf : longHalf, b = (upright ? longHalf : shortHalf) + build.chin / 2;
    const bool stand = monitor && value("stand", 0, 1) > 0.5f;
    const float gap = stand ? 0.17f : 0;
    const float unit = std::min(0.82f * stage.box.width() / (2 * a), 0.82f * stage.box.height() / (2 * b + gap));
    if (!(unit > 0) || !std::isfinite(unit)) return;
    a *= unit;
    b *= unit;
    const float depth = build.depth * unit, rim = border * unit, tall = 2 * b + gap * unit;
    const float lean = std::clamp(value("lean", 0, 0), -90.0f, 90.0f) * kDegree, rise = std::cos(lean), slide = std::sin(lean);
    const SkV3 down{0, rise, -slide}, right{1, 0, 0};
    const SkV3 at{0, stand ? b - tall : -(b * rise + depth / 2 * std::fabs(slide)), 0};
    const Slab body{at, right, down, a, b, build.corner * unit, depth, build.round * unit, build.roll * unit};
    const SkV3 out = body.front();
    const float size = std::max(a, tall / 2);
    const Lens lens(value, stage, stand ? SkV3{0, -tall / 2, 0} : at, size, std::hypot(a, tall / 2) + depth);

    const Colour tone = ColourOf(value, "color", {0.55f, 0.56f, 0.59f, 1});
    const SkV3 sight = lens.eye - lens.middle, key = lens.lamp(value);
    const Studio studio{lens.eye, key, size, std::atan2(sight.x, -sight.z) + (135 - value("light", 0, 135)) / 90 * 1.9f, std::clamp(value("brightness", 0, 1), 0.0f, 4.0f)};
    const Colour clear = Linear(tone), dusk = Linear(Mix(tone, {0.05f, 0.05f, 0.055f, 1}, 0.75f));
    const Finish metal = [&](const SkV3& p, const SkV3& n) { return studio.metal(clear, p - lens.middle, n, 0.22f); };
    const Finish dark = [&](const SkV3& p, const SkV3& n) { return studio.metal(dusk, p, n, 0.4f); };

    Ground ground;
    ground.strength = std::clamp(value("shadow", 0, 0.6f), 0.0f, 1.0f);
    ground.spread = 0.12f + 0.5f * std::clamp(value("softness", 0, 0.5f), 0.0f, 1.0f);
    ground.reach = size * 3;
    ground.key = {key.x, std::max(-key.y, 0.0f) + 0.55f, key.z};
    const float deep = depth / 2 * rise + b * std::fabs(slide);
    ground.walls = stand ? 2 : 1;
    ground.foot[0] = {0, stand ? gap * unit : depth / 2 * std::fabs(slide), -b * slide, a};
    ground.rise[0] = {0, 2 * b * rise, 2 * b * slide, depth / 2 * rise};
    if (!stand) {
        ground.rest[0] = {0, 0, a - depth * 0.2f, std::max(deep - depth * 0.2f, depth * 0.2f)};
        ground.look[0] = {depth * 0.22f, 0.55f, std::min({body.corner, ground.rest[0].z, ground.rest[0].w}), 0};
    }

    const float m = std::min(a, b * 1.35f);
    const Slab foot{{0, -0.009f * unit, 0.05f * unit}, right, {0, 0, -1}, 0.42f * m, 0.24f * m, 0.09f * m, 0.018f * unit, 0.006f * unit, 0.007f * unit};
    const Slab neck{{0, -(gap * unit + 0.5f * b) / 2, depth / 2 + 0.045f * unit}, right, {0, 1, 0}, 0.13f * m, (gap * unit + 0.5f * b) / 2, 0.012f * unit, 0.03f * unit, 0.006f * unit, 0.008f * unit};
    const Slab box{at + out * -(depth / 2 + 0.018f * unit), right, down, 0.62f * m, 0.5f * b, 0.05f * unit, 0.036f * unit, 0.014f * unit, 0.014f * unit};
    if (stand) {
        ground.rest[0] = {0, foot.at.z, foot.a * 0.98f, foot.b * 0.96f};
        ground.look[0] = {0.02f * unit, 0.6f, foot.corner, 0};
        ground.foot[1] = {0, 0, neck.at.z, neck.a};
        ground.rise[1] = {0, gap * unit, 0, neck.depth / 2};
    }
    DrawGround(canvas, lens, ground, {0, 0, 0}, right, {0, 0, 1}, {0, -1, 0});

    const auto plain = [&](const Slab& s, float shade) {
        const auto plate = [&](const SkV3& n) {
            return [&, n](const SkMatrix& to, const SkPath& path) {
                const SkV3 far = s.v * s.b;
                const Colour top = studio.metal(clear, s.at - far - lens.middle, n, 0.5f), low = studio.metal(clear, s.at + far - lens.middle, n, 0.5f);
                canvas->drawPath(path, Shaded({0, -s.b}, {0, s.b}, Times(top, shade), Times(low, shade), to));
            };
        };
        DrawSlab(canvas, lens, s, metal, plate(s.front()), plate(-s.front()));
    };
    const bool behind = !lens.faces(at, out);
    if (stand) {
        plain(foot, 1);
        if (!behind) plain(neck, 0.9f);
    }

    const SkV3 head = upright ? down * -1 : right * -1, hand = upright ? right : down * -1;
    const float shortSide = upright ? a : b, longSide = upright ? b : a;
    const auto buttons = [&](float side, const std::vector<std::pair<float, float>>& places) {
        if (monitor) return;
        const float thin = depth * (phone ? 0.17f : 0.26f), stick = (phone ? 0.011f : 0.007f) * unit;
        for (const auto& [middle, length] : places) {
            const SkV3 way = hand * side;
            DrawSlab(canvas, lens, {at + way * (shortSide - stick * 0.2f) + head * (middle * longSide), way.cross(head), head, thin, length * unit, thin, stick * 1.6f, thin * 0.35f, stick * 0.5f}, metal,
                     [&](const SkMatrix& to, const SkPath& path) { canvas->drawPath(path, Shaded({0, -length * unit}, {0, length * unit}, metal(at + way * shortSide, way), metal(at + way * shortSide + head * 0.01f, way), to)); }, nullptr);
        }
    };
    const std::vector<std::pair<float, float>> power = {{phone ? 0.34f : 0.72f, phone ? 0.085f : 0.04f}}, volume = {{phone ? 0.42f : 0.6f, 0.065f}, {phone ? 0.24f : 0.44f, 0.065f}};
    const bool rightSeen = lens.faces(at + hand * shortSide, hand), leftSeen = lens.faces(at - hand * shortSide, hand * -1.0f);
    if (!rightSeen) buttons(1, power);
    if (!leftSeen && phone) buttons(-1, volume);

    const auto front = [&](const SkMatrix& to, const SkPath& path) {
        canvas->drawPath(path, Shaded({-a, -b}, {a, b}, {0.115f, 0.118f, 0.13f, 1}, {0.03f, 0.03f, 0.034f, 1}, to));
        const SkRect screen = SkRect::MakeLTRB(rim - a, rim - b, a - rim, b - rim - build.chin * unit);
        const auto length = [&](float x0, float y0, float x1, float y1) { return SkPoint::Distance(to.mapPoint({x0, y0}), to.mapPoint({x1, y1})) * stage.pixel; };
        const float w = std::max(length(screen.fLeft, screen.fTop, screen.fRight, screen.fTop), length(screen.fLeft, screen.fBottom, screen.fRight, screen.fBottom));
        const float h = std::max(length(screen.fLeft, screen.fTop, screen.fLeft, screen.fBottom), length(screen.fRight, screen.fTop, screen.fRight, screen.fBottom));
        if (!std::isfinite(w) || !std::isfinite(h)) return;
        const float x = Sharpness(w, screen.width()), y = Sharpness(h, screen.height());
        const Colour off = ColourOf(value, "screenColor", {0, 0, 0, 1});
        const Print print = Develop(device, screen.width() * x, screen.height() * y, [&](SkCanvas* c) {
            c->clear(off);
            c->scale(x, y);
            c->concat(Fitted(picture, SkRect::MakeWH(screen.width(), screen.height()), choice("fit", 2)));
            pages.draw(c, 0);
        });
        const float curve = std::max(body.corner - rim, 0.004f * unit);
        const SkPath glass = SkPath::RRect(SkRRect::MakeRectXY(screen, curve, curve)).makeTransform(to);
        SkPaint lit;
        lit.setAntiAlias(true);
        lit.setShader(print.shader->makeWithLocalMatrix(to * SkMatrix::Translate(screen.fLeft, screen.fTop) * SkMatrix::Scale(screen.width() / print.width, screen.height() / print.height)));
        canvas->drawPath(glass, lit);
        if (!monitor && value("camera", 0, 1) > 0.5f) {
            const float hole = (phone ? 0.021f : 0.0075f) * unit, off = phone ? rim + 0.047f * unit : rim * 0.5f;
            const SkPoint spot = upright ? SkPoint{0, off - b} : SkPoint{off - a, 0};
            canvas->drawPath(SkPath::Circle(spot.fX, spot.fY, hole).makeTransform(to), Solid({0.012f, 0.012f, 0.016f, 1}));
            canvas->drawPath(SkPath::Circle(spot.fX, spot.fY, hole * 0.55f).makeTransform(to), Shaded(spot - SkPoint{hole, hole}, spot + SkPoint{hole, hole}, {0.16f, 0.2f, 0.32f, 1}, {0.02f, 0.02f, 0.05f, 1}, to));
        }
        const SkV3 way = Unit(lens.eye - at);
        DrawReflection(canvas, path, to, a, b, std::clamp(0.9f * way.dot(right) - 0.05f, -0.6f, 0.6f), std::clamp(value("reflection", 0, 0), 0.0f, 1.0f));
    };
    const auto back = [&](const SkMatrix& to, const SkPath& path) {
        const Colour high = studio.matte(clear, at - down * b, out * -1.0f, 0.1f), low = studio.matte(Linear(Times(tone, 0.72f)), at + down * b, out * -1.0f, 0.1f);
        canvas->drawPath(path, Shaded({-a, -b}, {a, b}, high, low, to));
    };
    if (stand && behind) {
        DrawSlab(canvas, lens, body, monitor ? dark : metal, front, back);
        plain(box, 0.8f);
        plain(neck, 0.9f);
        return;
    }
    const Colour glass = {0.07f, 0.072f, 0.08f, 1};
    DrawSlab(canvas, lens, body, monitor ? dark : metal, front, back, &glass);
    if (rightSeen) buttons(1, power);
    if (leftSeen && phone) buttons(-1, volume);
    if (behind && phone) {
        for (int i = 0; i < 2; i++) {
            const float ring = 0.105f * unit, thick = 0.03f * unit;
            const SkV3 place = at + head * (longSide - (0.21f + 0.25f * i) * unit) + hand * (shortSide - 0.21f * unit) - out * (depth / 2 + thick / 2);
            DrawSlab(canvas, lens, {place, hand, head * -1.0f, ring, ring, ring, thick, thick * 0.3f, thick * 0.3f}, metal, nullptr, [&](const SkMatrix& to, const SkPath& path) {
                canvas->drawPath(path, Solid(Times(tone, 0.5f)));
                canvas->drawPath(SkPath::Circle(0, 0, ring * 0.82f).makeTransform(to), Shaded({-ring, -ring}, {ring, ring}, {0.13f, 0.14f, 0.17f, 1}, {0.02f, 0.02f, 0.03f, 1}, to));
                canvas->drawPath(SkPath::Circle(0, 0, ring * 0.42f).makeTransform(to), Shaded({-ring, -ring}, {ring, ring}, {0.24f, 0.3f, 0.46f, 1}, {0.03f, 0.03f, 0.06f, 1}, to));
            });
        }
    }
}

struct Strip {
    std::vector<SkPoint> at;
    std::vector<float> angle;
};

SkPoint Swung(const SkPoint& p, const SkPoint& pivot, float angle) {
    const float c = std::cos(angle), s = std::sin(angle), x = p.fX - pivot.fX, y = p.fY - pivot.fY;
    return {pivot.fX + c * x - s * y, pivot.fY + s * x + c * y};
}

Strip Walk(SkPoint from, std::vector<float> angles, float length) {
    Strip s;
    const float step = length / angles.size();
    s.at.push_back(from);
    for (const float a : angles) {
        from += SkPoint{step * std::cos(a), step * std::sin(a)};
        s.at.push_back(from);
    }
    s.angle = std::move(angles);
    return s;
}

std::vector<float> Resting(SkPoint from, float top, float length, float bend, int steps) {
    std::vector<float> angles;
    const float step = length / steps;
    for (int i = 0; i < steps; i++) {
        const float k = 1 - std::clamp((from.fX + step * 0.4f) / bend, 0.0f, 1.0f), a = std::atan(3 * (top - from.fY) / bend * k * k);
        angles.push_back(a);
        from += SkPoint{step * std::cos(a), step * std::sin(a)};
    }
    return angles;
}

SkV3 Raised(const SkPoint& p, float y) { return {p.fX, y, -p.fY}; }

struct Sheen {
    SkV3 key;
    float shading = 1, shine = 0;

    float light(const SkPoint& at, float along, float side, const std::vector<const Strip*>& others) const {
        const SkPoint away = {std::cos(along), std::sin(along)}, normal = {-away.fY * side, away.fX * side};
        float low = -1, high = 1;
        if (away.fY > 1e-4f) low = std::max(low, -normal.fY);
        if (away.fY < -1e-4f) high = std::min(high, normal.fY);
        for (const Strip* s : others) for (size_t i = 1; i < s->at.size(); i += 2) {
            const SkPoint d = s->at[i] - at;
            const float far = d.length(), over = d.dot(normal);
            if (over > far * 0.01f && far > 0) low = std::max(low, d.dot(away) / far);
        }
        const float open = std::max(high - low, 0.0f) / 2;
        const SkPoint flat = {key.x, -key.z};
        const float sun = flat.dot(away) / std::max(flat.length(), 1e-6f), hit = std::max(normal.fX * key.x - normal.fY * key.z, 0.0f) * Step(low - 0.25f, low + 0.25f, sun);
        return (0.6f * (open + 0.42f * (1 - open)) + 0.52f * hit) / (0.6f + 0.52f * -key.z);
    }
    float at(float light) const { return Mix(1, std::clamp(light, 0.0f, 1.0f), shading); }
};

void DrawLeaf(SkCanvas* canvas, const Lens& lens, const Strip& s, float half, const std::function<const Print*(float)>& print, const Sheen& sheen, const std::vector<const Strip*>& others, bool loose) {
    const int steps = (int)s.angle.size();
    const SkPoint view = {lens.eye.x, -lens.eye.z};
    struct Run { int from, to; float side; };
    std::vector<Run> runs, order;
    const auto middle = [&](int i) { return (s.at[(size_t)i] + s.at[(size_t)i + 1]) * 0.5f; };
    const auto sideOf = [&](int i) {
        const SkVector to = view - middle(i);
        return -std::sin(s.angle[(size_t)i]) * to.fX + std::cos(s.angle[(size_t)i]) * to.fY >= 0 ? 1.0f : -1.0f;
    };
    for (int i = 0; i < steps; i++) {
        const float side = sideOf(i);
        if (!runs.empty() && runs.back().side == side) runs.back().to = i + 1;
        else runs.push_back({i, i + 1, side});
    }
    size_t before = 0;
    for (size_t k = 0; k < runs.size(); k++) {
        const bool nearer = k > 0 && SkPoint::Distance(view, middle(runs[k].from)) < SkPoint::Distance(view, middle(runs[k].from - 1));
        const size_t place = k == 0 ? 0 : before + (nearer ? 1 : 0);
        order.insert(order.begin() + (std::ptrdiff_t)place, runs[k]);
        before = place;
    }
    const int down = 9;
    for (const Run& r : order) {
        const Print* ink = print(r.side);
        if (!ink) continue;
        Grid g(r.to - r.from + 1, down);
        std::vector<float> spots((size_t)g.across);
        for (int i = 0; i < g.across; i++) {
            const int k = r.from + i;
            const float along = k == 0 ? s.angle[0] : k == steps ? s.angle.back() : (s.angle[(size_t)k - 1] + s.angle[(size_t)k]) / 2;
            const float across = (float)k / steps, crease = 1 - 0.4f * std::exp(-across / 0.018f);
            const float shade = sheen.at(sheen.light(s.at[(size_t)k], along, r.side, others) * crease);
            for (int j = 0; j < down; j++) {
                Dot& d = g.at(i, j);
                const float v = (float)j / (down - 1);
                d.at = Raised(s.at[(size_t)k], Mix(-half, half, v));
                d.uv = {(r.side > 0 ? across : 1 - across) * ink->width, v * ink->height};
                d.colour = Grey(shade);
            }
            spots[(size_t)i] = along;
        }
        const int ends = (r.from == 0 && !loose ? 0 : kLeft) | kRight;
        Lay(canvas, lens, g, kTop | kBottom | ends, r.from == 0 && !loose ? kLeft : 0, ink->shader, r.side);
        if (!(sheen.shine > 0)) continue;
        bool any = false;
        for (int i = 0; i < g.across; i++) for (int j = 0; j < down; j++) {
            Dot& d = g.at(i, j);
            const float a = spots[(size_t)i];
            const SkV3 normal = {-std::sin(a) * r.side, 0, -std::cos(a) * r.side}, half = Unit(sheen.key + Unit(lens.eye - d.at));
            const float spot = 0.65f * sheen.shine * std::pow(std::max(normal.dot(Unit({half.x, 0, half.z})), 0.0f), 130.0f) * d.colour.fR;
            any = any || spot > 0.004f;
            d.colour = {1, 1, 1, std::clamp(spot, 0.0f, 1.0f)};
        }
        if (any) Lay(canvas, lens, g, 0, 0, nullptr, r.side);
    }
}

void Book(SkCanvas* canvas, SkCanvas* device, const Setting& value, const Stage& stage, const Pages& pages) {
    const auto choice = [&](const char* name, int most) { return std::clamp((int)std::lround(value(name, 0, 0)), 0, most); };
    const auto on = [&](const char* name, float fallback) { return value(name, 0, fallback) > 0.5f; };
    const bool wide = on("spread", 0), closes = on("closes", 0), pictured = on("cover", 1), topFirst = choice("order", 1) == 1;
    const int fit = choice("fit", 2), first = pages.same || !pictured ? 0 : 1;
    int inner = std::max(pages.count - first, 0), last = -1;
    if (closes && !pages.same && !wide && inner > 1 && inner % 2 == 1) last = first + --inner;
    const int spreads = pages.same ? 12 : std::max(1, wide ? inner : (inner + 1) / 2);
    const auto layerOf = [&](int picture) { return topFirst ? pages.count - 1 - picture : picture; };
    const auto boxOf = [&](int picture) { return pages.box(layerOf(picture)); };

    float shape = std::clamp(value("ratio", 0, 0.75f), 0.2f, 4.0f);
    if (choice("shape", 1) == 0) {
        const SkRect like = boxOf(inner > 0 ? first : 0);
        if (!like.isEmpty()) shape = std::clamp(like.width() / like.height() / (wide ? 2 : 1), 0.45f, 1.6f);
    }
    const float board = 0.013f, over = 0.02f;
    const float unit = std::min(0.85f * stage.box.width() / (2 * (1 + over)), 0.72f * stage.box.height() / (1 / shape + 2 * over));
    if (!(unit > 0) || !std::isfinite(unit)) return;
    const float w = unit, h = unit / shape, half = h / 2, c = board * unit, o = over * unit;
    const float thick = std::clamp(value("thickness", 0, 0.08f), 0.0f, 0.6f) * unit;
    const float page = std::clamp(value("page", 0, 1), 0.0f, (float)(spreads + (closes ? 1 : 0)));
    const auto eased = [](float v) { return Mix(v, Step(0, 1, v), 0.65f); };
    const float opening = std::min(page, 1.0f), closing = std::clamp(page - spreads, 0.0f, 1.0f);
    const float leftLift = kPi * (1 - eased(opening)), rightLift = kPi * eased(closing);
    const float flat = Step(0, 1, eased(opening)) * (1 - Step(0, 1, eased(closing)));
    const float begin = 0.35f, each = std::min(0.05f, 0.59f / std::max(spreads - 1, 1));
    const float turned = begin + each * std::clamp(page - 1, 0.0f, (float)(spreads - 1));
    const float leftThick = thick * turned, rightThick = thick - leftThick;

    const SkPoint pivot = {0, thick / 2 + c};
    const auto place = [&](float side, const SkPoint& p) { return Swung({side * p.fX, p.fY}, pivot, side * (side > 0 ? rightLift : leftLift)); };
    const float shut = closing > 0 ? c + thick - leftThick : c + rightThick;
    const float valley = c + thick * (0.55f - 0.42f * 4 * turned * (1 - turned));
    const SkPoint gutter = {0, Mix(closing > 0 ? c + leftThick : shut, valley, flat)};
    const int steps = 30;
    const float bend = 0.36f * w;
    const auto rest = [&](float side, float top) {
        SkPoint from = Swung(gutter, pivot, -side * (side > 0 ? rightLift : leftLift));
        from.fX *= side;
        std::vector<float> angles = Resting(from, top, w, bend, steps);
        for (float& a : angles) a = side > 0 ? a + rightLift : kPi - a - leftLift;
        return Walk(gutter, std::move(angles), w);
    };
    const Strip right = rest(1, c + rightThick), left = rest(-1, c + leftThick);

    const int spread = std::clamp((int)std::floor(page), 1, spreads);
    const float turning = spread < spreads ? std::max(page - spread, 0.0f) : 0;
    Strip leaf;
    if (turning > 0) {
        const float lag = 0.75f * std::clamp(value("bend", 0, 0.5f), 0.0f, 1.0f);
        std::vector<float> angles;
        for (int i = 0; i < steps; i++) {
            const float along = (i + 0.5f) / steps, e = std::clamp(turning * (1 + lag) - lag * (1 - along), 0.0f, 1.0f);
            angles.push_back(Mix(right.angle[(size_t)i], left.angle[(size_t)i], eased(e)));
        }
        leaf = Walk(gutter, std::move(angles), w);
    }

    const float centre = (w + o) / 2 * (Step(0, 1, leftLift / kPi) - Step(0, 1, rightLift / kPi));
    const Lens lens(value, stage, {centre, 0, -thick / 2}, std::max(w + o, half), std::hypot(w + o, half) + thick);
    const SkV3 key = lens.lamp(value), high = Unit({key.x, key.y, std::min(key.z, 0.0f) - 0.45f});
    const float lx = high.x / -high.z, ly = high.y / -high.z;
    const Sheen sheen{high, std::clamp(value("shading", 0, 0.8f), 0.0f, 1.0f), std::clamp(value("shine", 0, 0), 0.0f, 1.0f)};
    const Colour cloth = ColourOf(value, "color", {0.17f, 0.24f, 0.34f, 1}), paper = ColourOf(value, "paper", {0.97f, 0.955f, 0.93f, 1});

    Ground ground;
    ground.rests = 3;
    ground.strength = std::clamp(value("shadow", 0, 0.6f), 0.0f, 1.0f);
    ground.reach = 2.4f * std::max(w, half);
    const float soft = 0.35f + 1.3f * std::clamp(value("softness", 0, 0.5f), 0.0f, 1.0f);
    const auto shadow = [&](int i, float side) {
        const SkPoint a = place(side, {0, 0}), b = place(side, {w + o, 0}), d = place(side, {w, thick + c});
        const float from = std::min({a.fX, b.fX, d.fX}), to = std::max({a.fX, b.fX, d.fX}), high = std::max((a.fY + b.fY) / 2 - thick, 0.0f), lift = high + thick * 0.45f;
        ground.rest[(size_t)i] = {(from + to) / 2 - lx * lift * 0.8f, -ly * lift * 0.8f, (to - from) / 2, half + o};
        ground.look[(size_t)i] = {soft * (0.014f * w + 0.16f * thick + 0.3f * high), 0.62f / (1 + 2.4f * high / w), 0, 0};
    };
    shadow(0, 1);
    shadow(1, -1);
    ground.rest[2] = {ground.rest[0].x * 0.5f + ground.rest[1].x * 0.5f, 0.03f * w, (std::fabs(ground.rest[0].x - ground.rest[1].x) + ground.rest[0].z + ground.rest[1].z) / 2, half + o};
    ground.look[2] = {soft * 0.13f * w, 0.3f, 0, 0};
    DrawGround(canvas, lens, ground, {0, 0, 0}, {1, 0, 0}, {0, 1, 0}, {0, 0, -1});

    const auto longest = [&](const SkV3& along, const std::vector<SkV3>& starts) {
        float most = 0;
        for (const SkV3& from : starts) most = std::max(most, lens.across(from, from + along));
        return most;
    };
    const float paperWide = std::max(longest({w, 0, 0}, {{0, -half, 0}, {0, half, 0}, {-w, -half, 0}, {-w, half, 0}}), longest({0, 0, -w}, {{0, -half, 0}, {0, half, 0}}));
    const float paperTall = longest({0, h, 0}, {{0, -half, 0}, {w, -half, 0}, {-w, -half, 0}});
    const float sharpX = Sharpness(paperWide, w), sharpY = Sharpness(paperTall, h);
    std::map<std::pair<int, int>, Print> prints;
    const auto printed = [&](int picture, int part) -> const Print* {
        auto [found, fresh] = prints.try_emplace({picture, part});
        if (fresh) {
            const float rim = std::clamp(value("margin", 0, 0), 0.0f, 0.45f) * std::min(w, h);
            const SkRect whole = part < 0 ? SkRect::MakeWH(w, h) : SkRect::MakeXYWH(-part * w, 0, 2 * w, h);
            found->second = Develop(device, w * sharpX, h * sharpY, [&](SkCanvas* to) {
                to->clear(paper);
                to->scale(sharpX, sharpY);
                const SkRect box = picture >= 0 ? boxOf(picture) : SkRect::MakeEmpty(), room = whole.makeInset(rim, rim);
                if (box.isEmpty() || room.isEmpty()) return;
                to->clipRect(room, true);
                to->concat(Fitted(box, room, fit));
                pages.draw(to, layerOf(picture));
            });
        }
        return &found->second;
    };
    const auto pageAt = [&](int at, bool isLeft) -> const Print* {
        if (pages.same) return printed(0, wide ? !isLeft : -1);
        const int picture = first + (wide ? at - 1 : 2 * (at - 1) + !isLeft);
        return printed(picture < first + inner ? picture : -1, wide && picture < first + inner ? !isLeft : -1);
    };

    const SkPoint view = {lens.eye.x - gutter.fX, -lens.eye.z - gutter.fY};
    const float looked = std::atan2(view.fY, view.fX);
    std::vector<std::pair<float, std::function<void()>>> parts;
    const auto add = [&](const SkPoint& middle, std::function<void()> draw) {
        const SkPoint d = middle - gutter;
        parts.emplace_back(std::fabs(std::remainder(std::atan2(d.fY, d.fX) - looked, 2 * kPi)), std::move(draw));
    };
    const SkV3 sight = Unit(lens.eye - lens.middle);
    const auto dull = [&](const Colour& base, const SkV3& normal) {
        const float light = 0.5f + 0.22f * normal.dot(sight) + 0.42f * std::max(normal.dot(key), 0.0f);
        return Times(base, std::pow(std::clamp(light, 0.0f, 1.0f), 0.8f));
    };
    const Finish edge = [&](const SkV3&, const SkV3& normal) { return dull(cloth, normal); };
    const float hinge = thick * 0.5f * flat;

    const auto cover = [&](float side, int picture) {
        const SkPoint a = place(side, {hinge, c / 2}), b = place(side, {hinge + w + o, c / 2}), at = (a + b) * 0.5f;
        SkVector along = b - a;
        along.normalize();
        const SkV3 u = SkV3{along.fX, 0, -along.fY} * -side;
        const Slab s{Raised(at, 0), u, {0, 1, 0}, (w + o) / 2, half + o, 0.008f * w, c, c * 0.25f, c * 0.3f};
        DrawSlab(canvas, lens, s, edge, [&, u](const SkMatrix& to, const SkPath& path) {
            const float light = dull({1, 1, 1, 1}, s.front()).fR;
            if (picture >= 0) {
                const Print print = Develop(device, 2 * s.a * sharpX, 2 * s.b * sharpY, [&](SkCanvas* target) {
                    target->clear(cloth);
                    target->scale(sharpX, sharpY);
                    const SkRect box = boxOf(picture);
                    if (box.isEmpty()) return;
                    target->concat(Fitted(box, SkRect::MakeWH(2 * s.a, 2 * s.b), fit));
                    pages.draw(target, layerOf(picture));
                });
                SkPaint paint;
                paint.setAntiAlias(true);
                paint.setShader(print.shader->makeWithLocalMatrix(to * SkMatrix::Translate(-s.a, -s.b) * SkMatrix::Scale(2 * s.a / print.width, 2 * s.b / print.height)));
                canvas->drawPath(path, paint);
                if (light < 0.999f) canvas->drawPath(path, Solid({0, 0, 0, 1 - light}));
            } else {
                canvas->drawPath(path, Shaded({-s.a, -s.b}, {s.a, s.b}, Times(cloth, light * 1.06f), Times(cloth, light * 0.9f), to));
            }
            const float near = side * -1 * -s.a, inward = side * -1;
            const float x0 = near + inward * 0.035f * w, x1 = near + inward * 0.065f * w;
            const SkPoint ends[2] = {{x0, 0}, {x1, 0}};
            const Colour shades[5] = {{0, 0, 0, 0}, {0, 0, 0, 0.34f}, {0, 0, 0, 0.1f}, {1, 1, 1, 0.16f}, {1, 1, 1, 0}};
            SkPaint groove;
            groove.setShader(SkShaders::LinearGradient(ends, SkGradient(SkGradient::Colors(shades, SkTileMode::kDecal), {}), &to));
            canvas->drawPath(SkPath::Rect(SkRect::MakeLTRB(std::min(x0, x1), -s.b + c * 0.25f, std::max(x0, x1), s.b - c * 0.25f)).makeTransform(to), groove);
        }, [&](const SkMatrix& to, const SkPath& path) { canvas->drawPath(path, Solid(dull(Mix(cloth, paper, 0.12f), s.front() * -1.0f))); });
    };

    const auto block = [&](float side, const Strip& top, float height, bool isLeft) {
        const float px = height * lens.pixel * lens.zoom;
        const int lines = std::clamp((int)(px / 3), 1, 26), rows = 2 * lines + 1;
        const auto layer = [&](int j, float light) { return Times(paper, light * (j % 2 ? 0.8f : 0.96f)); };
        if (height > 0.0005f * unit) {
            const SkPoint tip = top.at.back(), low = place(side, {w, c});
            const SkPoint drop = low - tip;
            const SkV3 out = Unit(SkV3{-drop.fY, 0, -drop.fX} * side);
            Grid g(3, rows);
            const float light = dull({1, 1, 1, 1}, out).fR;
            for (int j = 0; j < rows; j++) for (int i = 0; i < 3; i++) {
                Dot& d = g.at(i, j);
                d.at = Raised(tip + drop * ((float)j / (rows - 1)), half * (i - 1));
                d.colour = layer(j, light);
            }
            Lay(canvas, lens, g, kLeft | kRight | kTop | kBottom, 0, nullptr, side);
        }
        const float front = lens.eye.y > half ? 1 : lens.eye.y < -half ? -1 : 0;
        if (front != 0 && height > 0.0005f * unit) {
            const int columns = (int)top.at.size();
            Grid g(columns, rows);
            for (int i = 0; i < columns; i++) {
                const SkPoint low = place(side, {w * i / (columns - 1), c});
                const float light = dull({1, 1, 1, 1}, {0, front, 0}).fR * Mix(0.62f, 1, Step(0, 0.12f, (float)i / (columns - 1)));
                for (int j = 0; j < rows; j++) {
                    Dot& d = g.at(i, j);
                    d.at = Raised(top.at[(size_t)i] + (low - top.at[(size_t)i]) * ((float)j / (rows - 1)), half * front);
                    d.colour = layer(j, light);
                }
            }
            Lay(canvas, lens, g, kTop | kBottom | kRight, kLeft, nullptr, side * front);
        }
        if (std::max(leftLift, rightLift) > kPi * 0.997f) return;
        std::vector<const Strip*> others = {isLeft ? &right : &left};
        if (turning > 0) others.push_back(&leaf);
        DrawLeaf(canvas, lens, top, half, [&](float seen) -> const Print* { return seen == side ? pageAt(isLeft ? spread : turning > 0 ? spread + 1 : spread, isLeft) : nullptr; }, sheen, others, false);
    };

    const float tail = half + o - c * 0.2f;
    const float under = hinge + 0.009f * w * flat;
    const SkPoint backHinge = place(1, {under, 0}), frontHinge = place(-1, {under, 0});
    add(place(1, {w / 2, c / 2}), [&] { cover(1, last); });
    add(place(-1, {w / 2, c / 2}), [&] { cover(-1, pictured ? 0 : -1); });
    add((right.at[steps / 2] + place(1, {w / 2, c})) * 0.5f, [&] { block(1, right, rightThick, false); });
    add((left.at[steps / 2] + place(-1, {w / 2, c})) * 0.5f, [&] { block(-1, left, leftThick, true); });
    if (turning > 0) add(leaf.at[steps / 2], [&] {
        DrawLeaf(canvas, lens, leaf, half, [&](float seen) { return seen > 0 ? pageAt(spread, false) : pageAt(spread + 1, true); }, sheen, {&right, &left}, false);
    });
    const SkVector span = frontHinge - backHinge;
    const SkVector outward = {-span.fY, span.fX};
    add(backHinge + span * 0.5f + outward * 0.2f, [&] {
        const int arc = 24, rows = 9;
        const float bulge = 0.16f * (1 - flat);
        std::vector<SkPoint> outside, inside;
        std::vector<SkV3> normals;
        for (int i = 0; i <= arc; i++) {
            const float t = (float)i / arc;
            SkVector tangent = span + outward * (bulge * 4 * (1 - 2 * t));
            if (!tangent.normalize()) return;
            normals.push_back({-tangent.fY, 0, -tangent.fX});
            outside.push_back(backHinge + span * t + outward * (bulge * 4 * t * (1 - t)));
            inside.push_back(outside.back() - SkPoint{-tangent.fY, tangent.fX} * (c * 0.9f));
        }
        const float front = lens.eye.y > 0 ? 1 : -1;
        const auto sheet = [&](const std::vector<SkPoint>& line, float side) {
            Grid g(arc + 1, rows);
            for (int i = 0; i <= arc; i++) for (int j = 0; j < rows; j++) {
                Dot& d = g.at(i, j);
                d.at = Raised(line[(size_t)i], tail * (2.0f * j / (rows - 1) - 1));
                d.colour = dull(cloth, normals[(size_t)i] * side);
            }
            Lay(canvas, lens, g, kTop | kBottom, kLeft | kRight, nullptr, side);
        };
        sheet(inside, -1);
        if (flat < 0.999f && std::fabs(lens.eye.y) > half) {
            std::vector<SkPoint> hollow;
            for (const SkPoint& p : inside) hollow.push_back(lens.placed.mapPoint(lens.project(Raised(p, half * front))));
            hollow.push_back(lens.placed.mapPoint(lens.project(Raised(gutter, half * front))));
            canvas->drawPath(SkPath::Polygon(hollow, true), Solid(Times(paper, 0.3f)));
        }
        sheet(outside, 1);
        if (std::fabs(lens.eye.y) <= tail) return;
        Grid g(arc + 1, 2);
        for (int i = 0; i <= arc; i++) for (int j = 0; j < 2; j++) {
            Dot& d = g.at(i, j);
            d.at = Raised(j ? outside[(size_t)i] : inside[(size_t)i], tail * front);
            d.colour = dull(cloth, {0, front, 0});
        }
        Lay(canvas, lens, g, kTop | kBottom | kLeft | kRight, 0, nullptr, -front);
    });
    std::stable_sort(parts.begin(), parts.end(), [](const auto& a, const auto& b) { return a.first > b.first; });
    for (const auto& [far, draw] : parts) draw();
}

}

bool IsEffect(const std::string& id) { return id == "absent.book3d" || id == "absent.phone3d" || id == "absent.tablet3d" || id == "absent.monitor3d"; }

bool TurnsPages(const std::string& id) { return id == "absent.book3d"; }

void Draw(SkCanvas* canvas, SkCanvas* device, const std::string& id, const Setting& value, const Stage& stage, const Pages& pages) {
    if (stage.box.isEmpty() || !stage.box.isFinite() || pages.count < 1) return;
    if (TurnsPages(id)) Book(canvas, device, value, stage, pages);
    else Device(canvas, device, id, value, stage, pages);
}

}
