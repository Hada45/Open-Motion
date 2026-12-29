#include "scene.h"
#include "include/effects/SkRuntimeEffect.h"
#include "include/core/SkSamplingOptions.h"
#include "include/effects/SkImageFilters.h"

#include "include/core/SkPathMeasure.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <string_view>
#include <vector>

#include "include/core/SkColor.h"
#include "include/core/SkPathMeasure.h"

namespace am {
namespace {

constexpr double kTau = 6.283185307179586;

const char* const kMotionIds[] = {"absent.autoshake", "absent.randomdisplace", "absent.randomjitter", "absent.oscillate",
                                  "absent.swing", "absent.spin", "absent.pulsesize", "absent.pulseopacity",
                                  "absent.echo", "absent.timeslice", "absent.videofeedback", "absent.timequant", "absent.shutterblur", "absent.motionblur", "absent.movealongpath",
                                  "absent.scaleassist", "absent.parenthelper", "absent.facetrack", "absent.objecttrack", "absent.stabilizer",
                                  "absent.spritecontroller", "absent.collider2d", "absent.audioreact"};

thread_local const AudioRead* gAudioRead = nullptr;

thread_local bool gFastShutter = false;
thread_local bool gSmallEffects = false;
thread_local bool gShutterAnyTime = false;

const Anim* Find(const LayerEffect& e, const char* name) {
    for (const Property& p : e.props) {
        if (p.name == name) return &p.anim;
    }
    return nullptr;
}

float Param(const LayerEffect& e, const char* name, float t, float fallback, int i = 0) {
    const Anim* a = Find(e, name);
    return a ? a->get(i, t, fallback) : fallback;
}

float Heard(const LayerEffect& e, float t) {
    if (!gAudioRead) return 0;
    const float level = (*gAudioRead)(e, t, std::clamp((int)std::lround(Param(e, "band", t, 1)), 0, 3));
    const float quiet = std::clamp(Param(e, "threshold", t, 0.15f), 0.0f, 0.99f);
    return std::isfinite(level) ? std::clamp((level - quiet) / (1 - quiet), 0.0f, 1.0f) : 0;
}

double Integral(const LayerEffect& e, const char* name, const Layer& l, double seconds, float fallback) {
    const Anim* a = Find(e, name);
    if (!a) return fallback * seconds;
    const double length = (l.endTime - l.startTime) / 1000.0;
    if ((a->keys.empty() && a->links.empty()) || !(length > 0)) return a->get(0, 0, fallback) * seconds;
    auto f = [&](double s) { return (double)a->get(0, (float)(s / length), fallback); };
    std::vector<double> marks = {0, seconds};
    const double lo = std::min(0.0, seconds), hi = std::max(0.0, seconds);
    const auto mark = [&](double s) { if (s > lo && s < hi) marks.push_back(s); };
    for (size_t k = 0; k < a->keys.size(); k++) {
        const Keyframe& key = a->keys[k];
        mark(key.t * length);
        const double step = key.easing.p[0];
        if (k == 0 || key.easing.type != Easing::kStep || !(step > 0)) continue;
        const double from = a->keys[k - 1].t * length, span = key.t * length - from;
        const double rise = std::clamp((double)key.easing.p[1], 0.0, 1.0) * step;
        const bool reversed = key.easing.reversals & 1;
        for (int n = 1; n <= 256 && n * step - rise < 1; n++) {
            for (const double u : {n * step - rise, n * step}) {
                if (u > 0 && u < 1) mark(from + span * (reversed ? 1 - u : u));
            }
        }
    }
    std::sort(marks.begin(), marks.end());
    const double inside = length * 1e-6;
    double sum = 0;
    for (size_t i = 0; i + 1 < marks.size(); i++) {
        const double a0 = marks[i], b = marks[i + 1], h = (b - a0) / 8;
        if (!(h > 0)) continue;
        const double in = std::min(inside, h);
        double part = f(a0 + in) + f(b - in);
        for (int k = 1; k < 8; k++) part += (k % 2 ? 4 : 2) * f(a0 + k * h);
        sum += part * h / 3;
    }
    return seconds < 0 ? -sum : sum;
}

double Sum120(const LayerEffect& e, const char* name, const Layer& l, double seconds, float fallback) {
    const Anim* f = Find(e, name);
    const double span = std::round((l.endTime - l.startTime) * 0.12) / 120;
    if (!f || (f->keys.empty() && f->links.empty()) || !(span > 0)) return Integral(e, name, l, seconds, fallback);
    const long n = std::lround(seconds * 120);
    const long first = n >= 0 ? 0 : n, last = n >= 0 ? n : 0;
    const auto at = [&](long k) { return (float)(k / 120.0 / span); };
    const auto value = [&](long k) { return (double)(f->get(0, at(k), fallback) / 120); };
    long from = first, to = last + 1;
    double sum = 0;
    const float head = f->keys.empty() ? 0 : f->keys.front().t, tail = f->keys.empty() ? 0 : std::max(head, f->keys.back().t);
    if (f->links.empty() && !f->hasLead && f->loopMode == 0 && !f->keys.empty() && std::isfinite(head) && std::isfinite(tail) && first <= last) {
        const auto split = [&](long lo, long hi, auto past) {
            while (lo < hi) {
                const long mid = lo + (hi - lo) / 2;
                if (past(at(mid))) hi = mid;
                else lo = mid + 1;
            }
            return lo;
        };
        from = split(first, last + 1, [&](float t) { return t > head; });
        to = split(from, last + 1, [&](float t) { return t > head && t >= tail; });
        if (from > first) sum += value(first) * (double)(from - first);
        if (to <= last) sum += value(to) * (double)(last + 1 - to);
    }
    for (long k = from; k < to; k++) sum += value(k);
    return n >= 0 ? sum : -sum;
}

uint64_t Mix(uint64_t x) {
    x += 0x9e3779b97f4a7c15ull;
    x = (x ^ (x >> 30)) * 0xbf58476d1ce4e5b9ull;
    x = (x ^ (x >> 27)) * 0x94d049bb133111ebull;
    return x ^ (x >> 31);
}

uint64_t SeedOf(const Layer& l, const LayerEffect& e, float t, uint64_t channel) {
    const int64_t seed = std::llround((double)Param(e, "seed", t, 1) * 1000);
    return Mix(Mix((uint64_t)(l.noiseId ? l.noiseId : l.id)) ^ Mix((uint64_t)seed + 0x51ed27ull) ^ (channel * 0x632be59bd9b4e019ull));
}

double Unit(uint64_t seed, int64_t k) { return (Mix(seed ^ Mix((uint64_t)k)) >> 11) * (1.0 / 9007199254740992.0); }

double Noise(double x, double y, bool standard = false) { return std::clamp(SimplexNoise2(x, y, standard), -1.0, 1.0); }

double Plane(float seed, int channel) { return seed * 7.919 + channel * 101.37 + 0.5; }

double Wave(double cycles, float kind) {
    const double f = cycles - std::floor(cycles);
    if (kind >= 0.5f) return 1 - 4 * std::fabs(std::fmod(f + 0.25, 1.0) - 0.5);
    return std::sin(kTau * f);
}

double Simplex3(double x, double y, double z) {
    static const unsigned char kTable[256] = {
        151, 160, 137, 91, 90, 15, 131, 13, 201, 95, 96, 53, 194, 233, 7, 225,
        140, 36, 103, 30, 69, 142, 8, 99, 37, 240, 21, 10, 23, 190, 6, 148,
        247, 120, 234, 75, 0, 26, 197, 62, 94, 252, 219, 203, 117, 35, 11, 32,
        57, 177, 33, 88, 237, 149, 56, 87, 174, 20, 125, 136, 171, 168, 68, 175,
        74, 165, 71, 134, 139, 48, 27, 166, 77, 146, 158, 231, 83, 111, 229, 122,
        60, 211, 133, 230, 220, 105, 92, 41, 55, 46, 245, 40, 244, 102, 143, 54,
        65, 25, 63, 161, 1, 216, 80, 73, 209, 76, 132, 187, 208, 89, 18, 169,
        200, 196, 135, 130, 116, 188, 159, 86, 164, 100, 109, 198, 173, 186, 3, 64,
        52, 217, 226, 250, 124, 123, 5, 202, 38, 147, 118, 126, 255, 82, 85, 212,
        207, 206, 59, 227, 47, 16, 58, 17, 182, 189, 28, 42, 223, 183, 170, 213,
        119, 248, 152, 2, 44, 154, 163, 70, 221, 153, 101, 155, 167, 43, 172, 9,
        129, 22, 39, 253, 19, 98, 108, 110, 79, 113, 224, 232, 178, 185, 112, 104,
        218, 246, 97, 228, 251, 34, 242, 193, 238, 210, 144, 12, 191, 179, 162, 241,
        81, 51, 145, 235, 249, 14, 239, 107, 49, 192, 214, 31, 181, 199, 106, 157,
        184, 84, 204, 176, 115, 121, 50, 45, 127, 4, 150, 254, 138, 236, 205, 93,
        222, 114, 67, 29, 24, 72, 243, 141, 128, 195, 78, 66, 215, 61, 156, 180,
    };
    static const signed char kGrad[12][3] = {{1, 1, 0}, {-1, 1, 0}, {1, -1, 0}, {-1, -1, 0}, {1, 0, 1}, {-1, 0, 1},
                                             {1, 0, -1}, {-1, 0, -1}, {0, 1, 1}, {0, -1, 1}, {0, 1, -1}, {0, -1, -1}};
    if (!(std::fabs(x) < 1e9 && std::fabs(y) < 1e9 && std::fabs(z) < 1e9)) return 0;
    auto perm = [](int i) { return (int)kTable[i % 255]; };
    const double skew = (x + y + z) / 3;
    const double i = std::floor(x + skew), j = std::floor(y + skew), k = std::floor(z + skew);
    const double unskew = (i + j + k) / 6;
    const double x0 = x - (i - unskew), y0 = y - (j - unskew), z0 = z - (k - unskew);
    int o1[3], o2[3];
    if (x0 >= y0) {
        if (y0 >= z0) { o1[0] = 1; o1[1] = 0; o1[2] = 0; o2[0] = 1; o2[1] = 1; o2[2] = 0; }
        else if (x0 >= z0) { o1[0] = 1; o1[1] = 0; o1[2] = 0; o2[0] = 1; o2[1] = 0; o2[2] = 1; }
        else { o1[0] = 0; o1[1] = 0; o1[2] = 1; o2[0] = 1; o2[1] = 0; o2[2] = 1; }
    } else {
        if (y0 < z0) { o1[0] = 0; o1[1] = 0; o1[2] = 1; o2[0] = 0; o2[1] = 1; o2[2] = 1; }
        else if (x0 < z0) { o1[0] = 0; o1[1] = 1; o1[2] = 0; o2[0] = 0; o2[1] = 1; o2[2] = 1; }
        else { o1[0] = 0; o1[1] = 1; o1[2] = 0; o2[0] = 1; o2[1] = 1; o2[2] = 0; }
    }
    const int corner[4][3] = {{0, 0, 0}, {o1[0], o1[1], o1[2]}, {o2[0], o2[1], o2[2]}, {1, 1, 1}};
    const int ii = (int)i & 255, jj = (int)j & 255, kk = (int)k & 255;
    double sum = 0;
    for (int c = 0; c < 4; c++) {
        const int* o = corner[c];
        const double dx = x0 - o[0] + c / 6.0, dy = y0 - o[1] + c / 6.0, dz = z0 - o[2] + c / 6.0;
        double w = 0.6 - dx * dx - dy * dy - dz * dz;
        if (w <= 0) continue;
        const signed char* g = kGrad[perm(ii + o[0] + perm(jj + o[1] + perm(kk + o[2]))) % 12];
        w *= w;
        sum += w * w * (g[0] * dx + g[1] * dy + g[2] * dz);
    }
    return 32 * sum;
}

SkVector Displacement(const LayerEffect& e, float t, double drift, SkPoint at) {
    if (Param(e, "style", t, 0) < 0.5f) {
        const float scatter = Param(e, "scatter", t, 0.5f) / 100, m = Param(e, "magnitude", t, 50);
        const double x = Param(e, "evolution", t, 0) + drift + scatter * at.fX;
        const double y = Plane(Param(e, "seed", t, 0), 0) + scatter * at.fY;
        return {(float)(m * Noise(x, y)), (float)(m * Noise(x + 57.31, y + 23.17))};
    }
    const double scatter = Param(e, "scatter", t, 0.5f), m = Param(e, "magnitude", t, 50), seed = Param(e, "seed", t, 0);
    const double x = scatter * at.fX / 50, y = scatter * at.fY / 500, z = Param(e, "evolution", t, 0) + drift;
    return {(float)(m * Simplex3(x + seed * 54623.245, y, z + seed * 49235.3198)),
            (float)(m * Simplex3(x, y + seed * 8723.5647, z + seed * 19337.9404 - 211.671))};
}

SkVector Toward(float degrees, double distance) {
    const double a = degrees * kTau / 360;
    return {(float)(std::cos(a) * distance), (float)(std::sin(a) * distance)};
}

double Seconds(const Layer& l, double timeMs) {
    const double s = (l.steppedMs(timeMs) - l.startTime) / 1000.0;
    return gShutterAnyTime ? s : std::max(0.0, s);
}

const char* const kRepeatIds[] = {"absent.repeat", "absent.linearrepeat", "absent.radialrepeat", "absent.gridrepeat",
                                  "absent.repeatalongpath", "absent.scatterfield", "absent.scatterrepeat", "absent.popcorn"};

constexpr size_t kMaxCopies = 25000;

float ParamAt(const LayerEffect& e, const char* name, int i, float t, float fallback) {
    const Anim* a = Find(e, name);
    return a ? a->get(i, t, fallback) : fallback;
}

int CountOf(const LayerEffect& e, float t, float fallback, int most) {
    const float count = Param(e, "count", t, fallback);
    return std::isfinite(count) ? (int)std::lround(std::clamp(count, 0.0f, (float)most)) : 0;
}

SkColor4f ColourOf(const LayerEffect& e, const char* name, float t, SkColor4f fallback) {
    const Anim* a = Find(e, name);
    if (!a) return fallback;
    return {a->get(1, t, fallback.fR), a->get(2, t, fallback.fG), a->get(3, t, fallback.fB), a->get(0, t, fallback.fA)};
}

float Lerp(float a, float b, float u) { return a + (b - a) * u; }

struct Spot {
    SkPoint at = {0, 0};
    float turn = 0, size = 1, u = 0;
    bool grows = false;
    SkMatrix outer = SkMatrix::I();
};

float Eased(int easing, float x) {
    switch (easing) {
        case 1: return x * x;
        case 2: return 1 - (1 - x) * (1 - x);
        case 3: return x * x * (3 - 2 * x);
        default: return x;
    }
}

void Ranged(const Layer& l, const LayerEffect& e, float t, std::vector<Spot> spots, std::vector<RepeatCopy>* out) {
    const SkPoint shift = {ParamAt(e, "rangePosition", 0, t, 0), ParamAt(e, "rangePosition", 1, t, 0)};
    const float scale = std::max(Param(e, "rangeScale", t, 1), 0.0f), turn = Param(e, "rangeRotation", t, 0);
    const float opacity = std::clamp(Param(e, "rangeOpacity", t, 1), 0.0f, 1.0f);
    const SkColor4f fill = ColourOf(e, "fillColor", t, {1, 1, 1, 1});
    const float fillAmount = std::clamp(Param(e, "fillAmount", t, 0), 0.0f, 1.0f);
    const float offset = Param(e, "rangeOffset", t, 0);
    const float start = Param(e, "rangeStart", t, 0) + offset, end = Param(e, "rangeEnd", t, 1) + offset;
    const int easing = (int)std::lround(Param(e, "easing", t, 0));
    if (Param(e, "randomOrder", t, 0) >= 0.5f && spots.size() > 1) {
        const uint64_t seed = SeedOf(l, e, t, 9);
        std::vector<size_t> order(spots.size());
        for (size_t i = 0; i < order.size(); i++) order[i] = i;
        std::sort(order.begin(), order.end(), [&](size_t a, size_t b) { return Unit(seed, (int64_t)a) < Unit(seed, (int64_t)b); });
        for (size_t k = 0; k < order.size(); k++) spots[order[k]].u = (float)k / (order.size() - 1);
    }
    const float delay = std::clamp(Param(e, "copyDelay", t, 0), -60.0f, 60.0f);
    const float randomX = std::clamp(ParamAt(e, "randomPosition", 0, t, 0), 0.0f, 99999.0f);
    const float randomY = std::clamp(ParamAt(e, "randomPosition", 1, t, 0), 0.0f, 99999.0f);
    const float randomTurn = std::clamp(Param(e, "randomRotation", t, 0), 0.0f, 3600.0f);
    const float randomScale = std::clamp(Param(e, "randomScale", t, 0), 0.0f, 10.0f);
    const float randomAlpha = std::clamp(Param(e, "randomOpacity", t, 0), 0.0f, 1.0f);
    const uint64_t seed = SeedOf(l, e, t, 21);
    if ((delay != 0 || randomX != 0 || randomY != 0 || randomTurn != 0 || randomScale != 0 || randomAlpha != 0) && spots.size() > 256) spots.resize(256);
    const bool lastOnTop = Param(e, "style", t, 0) >= 0.5f;
    for (size_t at = 0; at < spots.size(); at++) {
        const int64_t index = lastOnTop ? (int64_t)at : (int64_t)(spots.size() - 1 - at);
        const Spot* s = &spots[(size_t)index];
        const float x = end - start > 1e-6f ? std::clamp((s->u - start) / (end - start), 0.0f, 1.0f) : (s->u >= start ? 1.0f : 0.0f);
        const float w = Eased(easing, x);
        RepeatCopy c;
        c.outer = s->outer;
        auto random = [&](int channel) { return (float)(Unit(seed, index * 5 + channel) * 2 - 1); };
        c.shiftMs = -delay * 1000.0 * index;
        const float grow = s->grows ? Lerp(1, scale, w) : 1.0f;
        c.local = SkMatrix::Translate(s->at.fX * grow + shift.fX * w + randomX * random(0), s->at.fY * grow + shift.fY * w + randomY * random(1));
        c.local.preRotate(s->turn + turn * w + randomTurn * random(2));
        const float k = s->size * Lerp(1, scale, w) * std::max(0.0f, 1 + randomScale * random(3));
        c.local.preScale(k, k);
        c.alpha = std::clamp(Lerp(1, opacity, w) + randomAlpha * random(4), 0.0f, 1.0f);
        c.tint = fill;
        c.tinted = fillAmount * w;
        out->push_back(c);
    }
}

float Along(int i, int n) { return n > 1 ? (float)i / (n - 1) : 0.5f; }

void Basic(const LayerEffect& e, float t, std::vector<RepeatCopy>* out) {
    const int n = CountOf(e, t, 10, 9999);
    SkMatrix each = SkMatrix::Translate(ParamAt(e, "offset", 0, t, 0), ParamAt(e, "offset", 1, t, 0));
    each.preRotate(Param(e, "angle", t, 0));
    const float scale = std::max(Param(e, "scale", t, 1), 0.0f);
    each.preScale(scale, scale);
    const float alpha = std::clamp(Param(e, "alpha", t, 1), 0.0f, 1.0f);
    const double step = std::max(Param(e, "time", t, 0), 0.0f) * 1000.0;
    std::vector<RepeatCopy> copies;
    copies.reserve(n);
    SkMatrix m = SkMatrix::I();
    for (int i = 0; i < n && m.isFinite(); i++) {
        RepeatCopy copy;
        copy.local = m;
        copy.shiftMs = -step * i;
        copy.alpha = n > 1 ? Lerp(1, alpha, (float)i / (n - 1)) : 1;
        copies.push_back(copy);
        m.preConcat(each);
    }
    if (Param(e, "style", t, 0) >= 0.5f) out->insert(out->end(), copies.begin(), copies.end());
    else out->insert(out->end(), copies.rbegin(), copies.rend());
}

void Linear(const LayerEffect& e, float t, std::vector<Spot>* spots) {
    const int n = CountOf(e, t, 5, 150);
    const SkPoint span = {ParamAt(e, "position", 0, t, 500), ParamAt(e, "position", 1, t, 0)};
    const bool alight = Param(e, "alight", t, 0) >= 0.5f;
    for (int i = 0; i < n; i++) {
        Spot s;
        s.u = Along(i, n);
        const float from = Param(e, "style", t, 0) >= 0.5f ? (n > 1 ? s.u : 0.0f) : s.u - 0.5f;
        s.at = {from * span.fX, from * span.fY};
        if (n == 1) s.u = 0;
        if (alight) s.u = (i + 1.5f) / (n + 1);
        spots->push_back(s);
    }
}

void Grid(const LayerEffect& e, float t, std::vector<Spot>* spots, int most) {
    const int n = CountOf(e, t, 5, most);
    const SkPoint span = {ParamAt(e, "position", 0, t, 500), ParamAt(e, "position", 1, t, 500)};
    const float stagger = Param(e, "stagger", t, 0);
    const int total = n * n;
    const bool corner = Param(e, "style", t, 0) >= 0.5f;
    const bool alight = Param(e, "alight", t, 0) >= 0.5f;
    for (int row = 0; row < n; row++) {
        for (int col = 0; col < n; col++) {
            Spot s;
            const float x = corner ? (float)col / n : Along(col, n) - 0.5f, y = corner ? (float)row / n : Along(row, n) - 0.5f;
            s.at = {x * span.fX + (row % 2 ? stagger : 0), y * span.fY};
            s.u = alight ? (row * n + col + 1.5f) / (total + 1) : total > 1 ? (float)(row * n + col) / (total - 1) : 0;
            spots->push_back(s);
        }
    }
}

void Radial(const LayerEffect& e, float t, std::vector<Spot>* spots) {
    const int n = CountOf(e, t, 8, 150);
    const float radius = Param(e, "radius", t, 300), orientation = Param(e, "orientation", t, 0);
    const float angle = Param(e, "angle", t, 0), sweep = Param(e, "sweep", t, 360);
    const float size = std::max(Param(e, "scale", t, 1), 0.0f);
    const bool round = std::fabs(sweep) >= 360 - 1e-3f;
    const bool alight = Param(e, "alight", t, 0) >= 0.5f;
    for (int i = 0; i < n; i++) {
        Spot s;
        const float a = alight ? angle + (360 - sweep) / 2 + sweep * i / n : angle + (n > 1 ? sweep * i / (round ? n : n - 1) : 0);
        const double r = a * kTau / 360;
        s.at = {(float)(std::sin(r) * radius), (float)(-std::cos(r) * radius)};
        s.turn = a + orientation + (Param(e, "style", t, 0) >= 0.5f ? 180.0f : 0.0f);
        s.size = size;
        s.u = alight ? (i + 1.5f) / (n + 1) : n > 1 ? (float)i / (n - 1) : 0;
        s.grows = alight;
        spots->push_back(s);
    }
}

void Scattered(const Layer& l, const LayerEffect& e, float t, std::vector<Spot>* spots) {
    const int n = CountOf(e, t, 20, 150);
    const float radius = std::max(Param(e, "radius", t, 300), 0.0f), evolution = Param(e, "evolution", t, 0);
    const uint64_t base = Mix(Mix((uint64_t)(l.noiseId ? l.noiseId : l.id)) ^ Mix((uint64_t)std::llround((double)Param(e, "scatterSeed", t, 0) * 1000) + 0x5ca7ull));
    for (int i = 0; i < n; i++) {
        Spot s;
        const double a = kTau * (Unit(base, i * 3) + evolution * (Unit(base, i * 3 + 1) * 2 - 1));
        const double r = radius * std::sqrt(Unit(base, i * 3 + 2));
        s.outer = SkMatrix::Translate((float)(std::cos(a) * r), (float)(std::sin(a) * r));
        s.u = n > 1 ? (float)i / (n - 1) : 0;
        spots->push_back(s);
    }
}

void Popcorn(const Layer& l, const LayerEffect& e, float t, double s, std::vector<RepeatCopy>* out) {
    const int n = CountOf(e, t, 12, 150);
    const double every = std::max((double)Param(e, "interval", t, 0.12f), 0.0);
    const double pop = std::max((double)Param(e, "popTime", t, 0.3f), 0.01);
    const double hold = std::max((double)Param(e, "hold", t, 0.6f), 0.0);
    const float bounce = std::clamp(Param(e, "bounce", t, 1), 0.0f, 4.0f) * 1.70158f;
    const SkPoint area = {std::max(ParamAt(e, "area", 0, t, 400), 0.0f), std::max(ParamAt(e, "area", 1, t, 300), 0.0f)};
    const float tilt = std::clamp(Param(e, "tilt", t, 25), 0.0f, 360.0f), spin = Param(e, "spin", t, 20);
    const float variance = std::clamp(Param(e, "sizeVariance", t, 0.3f), 0.0f, 1.0f);
    const bool loop = Param(e, "loop", t, 1) >= 0.5f;
    const double cycle = every * std::max(n - 1, 0) + pop + hold;
    const double round = loop && cycle > 0 ? std::floor(s / cycle) : 0;
    const double local = s - round * cycle;
    const uint64_t seed = SeedOf(l, e, t, 31) ^ Mix((uint64_t)(int64_t)round + 0x9091ull);
    for (int i = 0; i < n; i++) {
        const double x = (local - every * i) / pop;
        if (x <= 0) break;
        const float u = (float)std::min(x, 1.0), v = u - 1;
        const float grow = std::max(0.0f, 1 + (bounce + 1) * v * v * v + bounce * v * v);
        auto random = [&](int channel) { return (float)(Unit(seed, i * 7 + channel) * 2 - 1); };
        RepeatCopy c;
        c.local = SkMatrix::Translate(area.fX * random(0), area.fY * random(1));
        c.local.preRotate(tilt * random(2) + spin * (1 - u) * (random(3) < 0 ? -1 : 1));
        const float k = grow * std::max(0.05f, 1 + variance * random(4));
        c.local.preScale(k, k);
        out->push_back(c);
    }
}

void OnPath(const LayerEffect& e, float t, const RepeatSpace& space, std::vector<Spot>* spots) {
    const int n = CountOf(e, t, 25, 150);
    if (n == 0) return;
    float total = 0;
    int contours = 0;
    bool closed = false;
    SkPathMeasure measure(space.below, false);
    do {
        const float length = measure.getLength();
        if (!(length > 0)) continue;
        total += length;
        closed = ++contours == 1 && measure.isClosed();
    } while (measure.nextContour());
    if (!(total > 0)) {
        spots->push_back(Spot());
        return;
    }
    const float start = std::clamp(Param(e, "start", t, 0), 0.0f, 1.0f), end = std::clamp(Param(e, "end", t, 1), 0.0f, 1.0f);
    const float phase = Param(e, "phase", t, 0), span = end - start;
    const bool ends = Param(e, "style", t, 0) >= 0.5f;
    const float spacing = n > 1 ? span / (closed && span >= 1 - 1e-4f && !ends ? n : n - 1) : 0;
    const bool tangent = Param(e, "tangent", t, 0) >= 0.5f;
    std::vector<std::pair<float, float>> placed;
    for (int i = 0; i < n; i++) {
        float f = start + phase + spacing * i;
        if (!std::isfinite(f)) continue;
        if (closed) f -= std::floor(f);
        else if (f < -1e-4f || f > 1 + 1e-4f) continue;
        placed.push_back({std::clamp(f, 0.0f, 1.0f) * total, n > 1 ? (float)i / (n - 1) : 0});
    }
    std::vector<size_t> order(placed.size());
    for (size_t i = 0; i < order.size(); i++) order[i] = i;
    std::sort(order.begin(), order.end(), [&](size_t a, size_t b) { return placed[a].first < placed[b].first; });
    std::vector<Spot> found(placed.size());
    std::vector<bool> ok(placed.size());
    SkPathMeasure contour(space.below, false);
    float contourStart = 0, contourLength = contour.getLength();
    for (size_t k : order) {
        const float d = placed[k].first;
        while (contourStart + contourLength < d - 1e-3f && contour.nextContour()) {
            contourStart += contourLength;
            contourLength = contour.getLength();
        }
        SkPoint p;
        SkVector v;
        if (!contour.getPosTan(std::clamp(d - contourStart, 0.0f, contourLength), &p, &v)) continue;
        Spot s;
        s.u = placed[k].second;
        s.outer = SkMatrix::Translate(p.fX, p.fY);
        if (tangent) s.outer.preRotate(std::atan2(v.fY, v.fX) * 360 / (float)kTau + (ends ? -90.0f : 0.0f));
        s.outer.preTranslate(-space.anchor.fX, -space.anchor.fY);
        found[k] = s;
        ok[k] = true;
    }
    for (size_t k = 0; k < found.size(); k++) {
        if (ok[k]) spots->push_back(found[k]);
    }
}

SkColor4f Gradient3(const SkColor4f c[3], float u, bool hue) {
    u = std::clamp(u, 0.0f, 1.0f) * 2;
    const int i = std::min((int)u, 1);
    const float f = u - i;
    const SkColor4f a = c[i], b = c[i + 1];
    if (!hue) return {Lerp(a.fR, b.fR, f), Lerp(a.fG, b.fG, f), Lerp(a.fB, b.fB, f), 1};
    SkScalar ha[3], hb[3];
    SkColorToHSV(a.toSkColor(), ha);
    SkColorToHSV(b.toSkColor(), hb);
    float dh = hb[0] - ha[0];
    if (dh > 180) dh -= 360;
    if (dh < -180) dh += 360;
    SkScalar mixed[3] = {std::fmod(ha[0] + dh * f + 360, 360.0f), Lerp(ha[1], hb[1], f), Lerp(ha[2], hb[2], f)};
    return SkColor4f::FromColor(SkHSVToColor(mixed));
}

void Scatter(const Layer& l, const LayerEffect& e, float t, const RepeatSpace& space, std::vector<RepeatCopy>* out) {
    const float w = std::max(space.width, 1.0f), h = std::max(space.height, 1.0f), focal = std::max(w, h);
    const float cell = focal * 0.2f * std::clamp(Param(e, "scale", t, 1), 0.05f, 20.0f);
    const float density = std::clamp(Param(e, "density", t, 0.3f), 0.0f, 1.0f);
    const float nearZ = cell, farZ = std::max(std::clamp(Param(e, "amount", t, 15), 0.0f, 40.0f) * cell, nearZ + 1);
    const SkPoint shift = {ParamAt(e, "position", 0, t, 0), ParamAt(e, "position", 1, t, 0)};
    const float depth = Param(e, "z", t, 0), evolution = Param(e, "evolution", t, 0);
    const float slack = std::clamp(Param(e, "slack", t, 1), 0.0f, 1.0f), size = std::max(Param(e, "size", t, 0.5f), 0.0f);
    const float sizeVariance = std::clamp(Param(e, "sizeVariance", t, 0.5f), 0.0f, 1.0f);
    const float angle = Param(e, "angle", t, 0), angleVariance = std::clamp(Param(e, "angleVariance", t, 0), 0.0f, 1.0f);
    const float fade = std::clamp(Param(e, "fade", t, 1), 0.0f, 1.0f), alpha = std::clamp(Param(e, "alpha", t, 1), 0.0f, 1.0f);
    const SkBlendMode modes[] = {SkBlendMode::kSrcOver, SkBlendMode::kPlus, SkBlendMode::kScreen, SkBlendMode::kMultiply,
                                 SkBlendMode::kLighten, SkBlendMode::kDarken, SkBlendMode::kOverlay, SkBlendMode::kDifference};
    const SkBlendMode mode = modes[std::clamp((int)std::lround(Param(e, "blending", t, 0)), 0, 7)];
    const int coloring = (int)std::lround(Param(e, "coloring", t, 0));
    const SkColor4f colours[3] = {ColourOf(e, "color1", t, SkColor4f::FromColor(0xffff55aa)), ColourOf(e, "color2", t, SkColor4f::FromColor(0xff55aaff)),
                                  ColourOf(e, "color3", t, SkColor4f::FromColor(0xffffaa55))};
    const bool lockLuma = Param(e, "lockLuminance", t, 1) >= 0.5f, lockSaturation = Param(e, "lockSaturation", t, 0) >= 0.5f;
    const bool hue = Param(e, "interpolateHue", t, 0) >= 0.5f;
    const SkBlendMode tintMode = lockSaturation ? SkBlendMode::kHue : lockLuma ? SkBlendMode::kColor : SkBlendMode::kSrcIn;
    if (!(density > 0) || !(alpha > 0) || !(size > 0)) return;
    const uint64_t seed = SeedOf(l, e, t, 11);
    std::vector<std::pair<float, RepeatCopy>> found;
    size_t visited = 0;
    const auto room = [&] { return found.size() < kMaxCopies && visited < 1000000; };
    const int z0 = (int)std::floor((nearZ + depth) / cell) - 1, z1 = (int)std::ceil((farZ + depth) / cell) + 1;
    const float margin = std::min(cell + space.radius, cell * (1.5f + size * (1 + sizeVariance) * 0.5f));
    for (int iz = z0; iz <= z1 && room(); iz++) {
        const float reach = ((iz + 1.5f) * cell - depth) / focal;
        if (!(reach > 0)) continue;
        const float hx = w / 2 * reach + margin, hy = h / 2 * reach + margin;
        const int x0 = (int)std::floor((shift.fX - hx) / cell), x1 = (int)std::ceil((shift.fX + hx) / cell);
        const int y0 = (int)std::floor((shift.fY - hy) / cell), y1 = (int)std::ceil((shift.fY + hy) / cell);
        for (int iy = y0; iy <= y1 && room(); iy++) {
            for (int ix = x0; ix <= x1 && room(); ix++) {
                visited++;
                const uint64_t k = Mix(seed ^ Mix((uint64_t)(int64_t)ix * 0x9e37ull) ^ Mix((uint64_t)(int64_t)iy * 0x85ebull + 7) ^ Mix((uint64_t)(int64_t)iz * 0xc2b2ull + 13));
                if (Unit(k, 0) >= density) continue;
                auto jitter = [&](int channel) {
                    return slack * (float)(Unit(k, channel) - 0.5 + 0.35 * SimplexNoise2(evolution * 0.5 + Unit(k, channel + 10) * 97, channel * 3.7));
                };
                const float z = (iz + 0.5f + jitter(3)) * cell - depth;
                if (z <= nearZ || z >= farZ) continue;
                const float k3 = focal / z;
                const SkPoint world = {(ix + 0.5f + jitter(1)) * cell - shift.fX, (iy + 0.5f + jitter(2)) * cell - shift.fY};
                const SkPoint at = {w / 2 + world.fX * k3, h / 2 + world.fY * k3};
                const float scale = size * std::max(0.0f, 1 + sizeVariance * (float)(2 * Unit(k, 4) - 1)) * k3 * cell * 0.5f / std::max(space.radius, 1.0f);
                const float reachOut = space.radius * scale;
                if (!(scale > 0) || at.fX + reachOut < 0 || at.fX - reachOut > w || at.fY + reachOut < 0 || at.fY - reachOut > h) continue;
                const float depthU = (z - nearZ) / (farZ - nearZ);
                RepeatCopy c;
                c.outer = SkMatrix::Translate(at.fX, at.fY);
                c.outer.preRotate(angle + angleVariance * 180 * (float)(2 * Unit(k, 5) - 1));
                c.outer.preScale(scale, scale);
                c.outer.preTranslate(-space.anchor.fX, -space.anchor.fY);
                const float nearFade = std::clamp((z - nearZ) / cell, 0.0f, 1.0f);
                c.alpha = alpha * (1 - fade * depthU) * nearFade * nearFade * (3 - 2 * nearFade);
                if (!(c.alpha > 0.002f)) continue;
                c.mode = mode;
                if (coloring > 0) {
                    c.tint = Gradient3(colours, coloring == 1 ? (float)Unit(k, 6) : depthU, hue);
                    c.tinted = 1;
                    c.tintMode = tintMode;
                }
                found.push_back({z, c});
            }
        }
    }
    std::stable_sort(found.begin(), found.end(), [](const auto& a, const auto& b) { return a.first > b.first; });
    for (const auto& f : found) out->push_back(f.second);
}

void FaceTrack(const Layer& l, const LayerEffect& e, float t, Placement* p) {
    const Anim* path = Find(e, "facepath");
    const Anim* base = Find(e, "facebase");
    if (!path || path->keys.empty() || !base || base->value.size() < 3) return;
    const float size = base->value[0], width = base->value[1], height = base->value[2];
    const float now = path->get(2, t, size);
    const SkSize frame = ProjectSize();
    if (!(size > 0) || !(now > 0) || width < 1 || height < 1 || frame.isEmpty()) return;
    const SkRect bounds = ShapePath(l, t).getBounds();
    if (bounds.isEmpty()) return;
    const SkRect src = MediaSourceRect(l, (int)width, (int)height);
    const SkRect media = MediaRect(l, bounds, src.isEmpty() ? width : src.width(), src.isEmpty() ? height : src.height());
    const SkPoint face = {media.left() + path->get(0, t, 0.5f) * media.width(), media.top() + path->get(1, t, 0.5f) * media.height()};
    const float k = std::clamp(Param(e, "zoom", t, 1) * size / now, 0.01f, 100.0f);
    p->scale = {p->scale.fX * k, p->scale.fY * k};
    SkMatrix m = SkMatrix::RotateDeg(p->rotation);
    m.preSkew(tanf(l.skew.get(0, t, 0)), tanf(l.skew.get(1, t, 0)));
    m.preScale(p->scale.fX, p->scale.fY);
    const SkVector offset = m.mapVector(face.fX - p->pivot.fX, face.fY - p->pivot.fY);
    p->location = {Param(e, "position", t, 0.5f, 0) * frame.width() - offset.fX, Param(e, "position", t, 0.5f, 1) * frame.height() - offset.fY};
}

}

bool MotionEffect(const std::string& id) {
    return std::any_of(std::begin(kMotionIds), std::end(kMotionIds), [&](const char* m) { return id == m; });
}

void ApplyMotion(const Layer& l, double timeMs, Placement* p, size_t from) {
    if (l.placed) return;
    const float t = l.localTime(timeMs);
    const double s = Seconds(l, timeMs);
    bool repeated = false;
    for (size_t k = 0; k < l.effects.size(); k++) {
        const LayerEffect& e = l.effects[k];
        if (e.hidden || e.id.compare(0, 7, "absent.") != 0) continue;
        const std::string_view id = std::string_view(e.id).substr(7);
        if (RepeatEffect(e.id)) {
            repeated = true;
            continue;
        }
        if (k < from) continue;
        if (id == "autoshake" && Param(e, "alight", t, 0) > 0.5f) {
            const double frame = 1000.0 / std::max(ProjectFps(), 1), exact = std::round(timeMs / frame) * frame;
            const double now = std::floor(exact) == timeMs ? exact : timeMs;
            const double x = p->location.fX, y = p->location.fY, seed = Param(e, "seed", t, 0);
            const double z = Param(e, "evolution", t, 0) + Param(e, "frequency", t, 1) * (now / 1000 - 1);
            const float m = Param(e, "magnitude", t, 50), angle = Param(e, "angle", t, 45);
            const double along = Simplex3(x + seed * 54623.245, y, z + seed * 49235.3198);
            const double across = Simplex3(x, y + seed * 8723.5647, z + seed * 19337.9404 - 211.671);
            p->location += Toward(angle, m * along) + Toward(angle + 90, m * Param(e, "slack", t, 0.25f) * across);
        } else if (id == "autoshake") {
            const double x = Integral(e, "frequency", l, s, 2) + Param(e, "evolution", t, 0);
            const float seed = Param(e, "seed", t, 0), m = Param(e, "magnitude", t, 50), angle = Param(e, "angle", t, 45);
            const bool standard = Param(e, "pattern", t, 0) > 0.5f;
            const bool alight = Param(e, "style", t, 0) > 0.5f;
            const double along = alight ? Noise(x, seed) : standard ? Noise(x, seed, true) : Noise(x, Plane(seed, 0));
            const double across = alight ? Noise(x - 12.6135, seed - 56.9425) : standard ? Noise(x + 7.225, seed - 8.075, true) : Noise(x, Plane(seed, 1));
            const double depth = standard ? Noise(x + 3.61, seed + 5.27, true) : Noise(x, Plane(seed, 2));
            p->location += Toward(angle, m * along) + Toward(angle + 90, m * Param(e, "slack", t, 0.25f) * across);
            p->z += (float)(Param(e, "zshake", t, 0) * depth);
        } else if (id == "randomdisplace") {
            if (!repeated) p->location += Displacement(e, t, Integral(e, "speed", l, s, 1), p->location);
        } else if (id == "randomjitter") {
            const int64_t k = (int64_t)std::floor(Integral(e, "frequency", l, LatestMs(s * 1000) / 1000, 30));
            const uint64_t seed = Mix((uint64_t)std::llround((double)Param(e, "seed", t, 0) * 1000) + 0x51ed27ull);
            const float m = Param(e, "magnitude", t, 25), angle = Param(e, "angle", t, 45);
            const double along = ((k & 1) ? -1 : 1) * (0.35 + 0.65 * Unit(seed, k));
            p->location += Toward(angle, m * along) + Toward(angle + 90, m * Param(e, "slack", t, 0) * (2 * Unit(seed ^ 1, k) - 1));
            p->z += (float)(Param(e, "zjitter", t, 0) * (2 * Unit(seed ^ 2, k) - 1));
        } else if (id == "oscillate") {
            const double turns = Param(e, "alight", t, 0) > 0.5f ? Param(e, "frequency", t, 2) * s : Param(e, "style", t, 0) > 0.5f ? Sum120(e, "frequency", l, s, 2) : Integral(e, "frequency", l, s, 2);
            const double c = turns + Param(e, "phase", t, 0) / 2;
            const float kind = Param(e, "wave", t, 0), m = Param(e, "magnitude", t, 25), angle = Param(e, "angle", t, 45);
            const long direction = std::lround(Param(e, "direction", t, 0));
            if (direction == 1) p->z += (float)(m * Wave(c, kind));
            else if (direction == 2) p->location += Toward(angle, m * Wave(c + 0.25, kind)) + Toward(angle + 90, m * Wave(c, kind));
            else p->location += Toward(angle, m * Wave(c, kind));
        } else if (id == "swing") {
            const double cycles = Param(e, "style", t, 0) > 0.5f ? Param(e, "freq", t, 2) * s : Sum120(e, "freq", l, s, 2);
            const double w = Wave((cycles + Param(e, "phase", t, 0)) / 2, Param(e, "wave", t, 0));
            const float a1 = Param(e, "angle1", t, -30), a2 = Param(e, "angle2", t, 30);
            p->rotation += (float)((a1 + a2) / 2 + (a2 - a1) / 2 * w);
        } else if (id == "spin") {
            p->rotation += (float)std::fmod(6 * (Param(e, "style", t, 0) > 0.5f ? Sum120(e, "rpm", l, s, 60) : Integral(e, "rpm", l, s, 60)), 360.0);
        } else if (id == "pulsesize") {
            const float style = Param(e, "style", t, 0);
            const double c = style > 1.5f ? Sum120(e, "frequency", l, s, 2) : style > 0.5f ? Param(e, "frequency", t, 2) * s : Integral(e, "frequency", l, s, 2);
            const double w = Wave(c + Param(e, "phase", t, 0) / 2, Param(e, "wave", t, 0));
            const float lo = Param(e, "shrink", t, 0.9f), hi = Param(e, "grow", t, 1.1f);
            const float k = (float)std::max(0.0, (lo + hi) / 2 + (hi - lo) / 2 * w);
            p->scale = {p->scale.fX * k, p->scale.fY * k};
        } else if (id == "audioreact") {
            const float heard = Heard(e, t);
            const float k = std::max(0.0f, 1 + heard * Param(e, "scale", t, 0.25f)), shake = heard * Param(e, "shake", t, 0);
            p->scale = {p->scale.fX * k, p->scale.fY * k};
            p->rotation += heard * Param(e, "rotation", t, 0);
            p->location += {heard * Param(e, "move", t, 0, 0), heard * Param(e, "move", t, 0, 1)};
            if (shake != 0) p->location += {shake * (float)Noise(s * 14, 3.1f), shake * (float)Noise(s * 14, 47.7f)};
        } else if (id == "facetrack" || id == "objecttrack") {
            FaceTrack(l, e, t, p);
        } else if (id == "scaleassist") {
            const float s = Param(e, "scale", t, 1), damp = Param(e, "damp", t, 1);
            const long axis = std::lround(Param(e, "axis", t, 3));
            if (axis != 1) p->scale.fX *= s;
            if (axis == 1) p->scale.fY *= s;
            else if (axis == 2) p->scale.fY *= s * damp;
            else if (axis == 3) p->scale.fY *= 1 - damp * (s - 1);
        }
    }
}

namespace {

const LayerEffect* ParentHelper(const Layer& l) {
    for (const LayerEffect& e : l.effects) {
        if (!e.hidden && e.id == "absent.parenthelper") return &e;
    }
    return nullptr;
}

float Pulled(long mode, float weight, float neutral, float parent) {
    return mode == 1 ? neutral : mode == 2 ? neutral + (parent - neutral) * weight : parent;
}

}

void ParentTerms(const Layer& l, double timeMs, const Placement& parent, SkPoint* scale, float* rotation) {
    *scale = parent.scale;
    *rotation = parent.rotation;
    const LayerEffect* e = l.effects.empty() || l.placed ? nullptr : ParentHelper(l);
    if (!e) return;
    const float t = l.localTime(timeMs);
    const long scaleMode = std::lround(Param(*e, "scaleMode", t, 0)), rotateMode = std::lround(Param(*e, "rotateMode", t, 0));
    const float scaleWeight = Param(*e, "scaleWeight", t, 1), rotateWeight = Param(*e, "rotateWeight", t, 1);
    *scale = {Pulled(scaleMode, scaleWeight, 1, parent.scale.fX), Pulled(scaleMode, scaleWeight, 1, parent.scale.fY)};
    *rotation = Pulled(rotateMode, rotateWeight, 0, parent.rotation);
}

void ParentRoll(const Layer& l, double timeMs, Placement* own) {
    const LayerEffect* e = l.effects.empty() || l.placed ? nullptr : ParentHelper(l);
    if (!e) return;
    const float t = l.localTime(timeMs);
    const long axis = std::lround(Param(*e, "autoRotate", t, 0));
    if (axis != 1 && axis != 2) return;
    const SkRect box = ShapePath(l, t).getBounds();
    const float across = std::fabs(box.width() * own->scale.fX), along = std::fabs(box.height() * own->scale.fY);
    const bool narrow = across <= along;
    const float radius = std::min(across, along) / 2 + Param(*e, "radiusAdjust", t, 0) * std::fabs(narrow ? own->scale.fX : own->scale.fY);
    if (!std::isfinite(radius) || std::fabs(radius) < 1e-3f) return;
    const float roll = (axis == 1 ? own->location.fX : own->location.fY) / radius * 180 / (float)(kTau / 2);
    if (std::isfinite(roll)) own->rotation += roll;
}

float MotionOpacity(const Layer& l, double timeMs) {
    float opacity = 1;
    for (const LayerEffect& e : l.effects) {
        if (e.hidden || (e.id != "absent.pulseopacity" && e.id != "absent.audioreact")) continue;
        const float t = l.localTime(timeMs);
        if (e.id == "absent.audioreact") {
            opacity *= 1 - std::clamp(Param(e, "fade", t, 0), 0.0f, 1.0f) * (1 - Heard(e, t));
            continue;
        }
        const double w = Wave(Integral(e, "frequency", l, Seconds(l, timeMs), 2) + Param(e, "phase", t, 0) / 2, Param(e, "wave", t, 0));
        opacity *= std::max(0.0f, 1 - std::max(Param(e, "strength", t, 1), 0.0f) * (float)(0.5 - 0.5 * w));
    }
    return opacity;
}

bool FollowsPath(const Layer& l) {
    return !l.placed && std::any_of(l.effects.begin(), l.effects.end(), [](const LayerEffect& e) { return !e.hidden && e.id == "absent.movealongpath"; });
}

bool UsesLegacyPathCoordinates(const Layer& l, double timeMs) {
    for (const LayerEffect& e : l.effects) {
        if (!e.hidden && e.id == "absent.movealongpath") return Param(e, "legacyCoordinates", l.localTime(timeMs), 0) >= 0.5f;
    }
    return false;
}

SkPath PathFromTop(const Layer& l, double timeMs, const SkPath& path) {
    SkRect oval;
    for (const LayerEffect& e : l.effects) {
        if (e.hidden || e.id != "absent.movealongpath") continue;
        if (Param(e, "style", l.localTime(timeMs), 0) < 0.5f || !path.isOval(&oval)) return path;
        return SkPath::Oval(oval, SkPathDirection::kCW, 0);
    }
    return path;
}

void FollowPath(const Layer& l, double timeMs, const SkPath& path, Placement* p) {
    for (const LayerEffect& e : l.effects) {
        if (e.hidden || e.id != "absent.movealongpath") continue;
        const float t = l.localTime(timeMs);
        std::vector<double> lengths;
        double total = 0;
        SkPathMeasure measure(path, false);
        do {
            lengths.push_back(measure.getLength());
            total += lengths.back();
        } while (measure.nextContour());
        if (!(total > 0)) return;
        double at = std::clamp((double)Param(e, "progress", t, 0), 0.0, 1.0) * total;
        SkPathMeasure walk(path, false);
        for (size_t i = 0; i + 1 < lengths.size() && (at > lengths[i] || !(lengths[i] > 0)); i++) {
            at -= lengths[i];
            walk.nextContour();
        }
        SkPoint pos;
        SkVector tangent;
        if (!walk.getPosTan((SkScalar)at, &pos, &tangent)) return;
        SkVector out{tangent.fY, -tangent.fX};
        const bool facing = Param(e, "style", t, 0) >= 0.5f;
        if (walk.isClosed()) {
            if (!facing && path.contains(pos.fX + out.fX * 0.5f, pos.fY + out.fY * 0.5f)) out = -out;
        } else {
            const float length = walk.getLength();
            double area = 0;
            SkPoint first = pos, prev = pos;
            for (int k = 0; k <= 64; k++) {
                SkPoint q;
                if (!walk.getPosTan(length * k / 64, &q, nullptr)) continue;
                if (k == 0) first = q;
                else area += (double)prev.fX * q.fY - (double)q.fX * prev.fY;
                prev = q;
            }
            area += (double)prev.fX * first.fY - (double)first.fX * prev.fY;
            if (area < -1e-3 * length * length) out = -out;
        }
        const bool legacy = Param(e, "legacyCoordinates", t, 0) >= 0.5f;
        const float heading = (float)(std::atan2(tangent.fY, tangent.fX) * 360 / kTau);
        const float turn = Param(e, "orientation", t, 0) + (Param(e, "rotate", t, 1) >= 0.5f ? heading + (legacy || facing ? 180.0f : 0.0f) : 0.0f);
        const SkVector offset{Param(e, "offset", t, 0, 0), Param(e, "offset", t, 0, 1)};
        const SkVector shift = legacy || facing ? offset : SkMatrix::RotateDeg(turn).mapVector(offset.fX, offset.fY);
        Placement moved = *p;
        moved.location = pos + out * Param(e, "inset", t, 0) + shift;
        ApplyMotion(l, timeMs, &moved, (size_t)(&e - l.effects.data()) + 1);
        p->location = moved.location;
        p->rotation += turn;
        return;
    }
}

bool EchoOf(const Layer& l, double timeMs, Echo* echo) {
    for (const LayerEffect& e : l.effects) {
        if (e.hidden || e.id != "absent.echo") continue;
        const float t = l.localTime(timeMs);
        const float count = Param(e, "count", t, 1);
        echo->standard = Param(e, "style", t, 0) >= 0.5f;
        echo->count = std::clamp((int)(echo->standard ? std::lround(count) : std::floor(count + 1e-4f)), 0, 20);
        echo->seconds = std::clamp(Param(e, "seconds", t, 0.5f), -60.0f, 60.0f);
        echo->alpha = std::clamp(Param(e, "alpha", t, 1), 0.0f, 1.0f);
        echo->atop = Param(e, "mode", t, 1) < 0.5f;
        return echo->count > 0 && echo->seconds != 0;
    }
    return false;
}

bool TimeSliceOf(const Layer& l, double timeMs, TimeSlice* slice) {
    for (const LayerEffect& e : l.effects) {
        if (e.hidden || e.id != "absent.timeslice") continue;
        const float t = l.localTime(timeMs);
        slice->count = std::clamp((int)std::lround(Param(e, "slices", t, 12)), 1, 64);
        slice->direction = std::clamp((int)std::lround(Param(e, "direction", t, 0)), 0, 5);
        slice->frames = std::clamp(Param(e, "frames", t, -2), -30.0f, 30.0f);
        slice->angle = Param(e, "angle", t, 0);
        slice->offset = std::clamp(Param(e, "offset", t, 0), -300.0f, 300.0f);
        slice->feather = std::clamp(Param(e, "feather", t, 0), 0.0f, 1.0f);
        return slice->count > 1 && (slice->frames != 0 || slice->offset != 0);
    }
    return false;
}

bool ShutterBlurOf(const Layer& l, double timeMs, ShutterBlur* blur, size_t* next) {
    for (size_t k = next ? *next : 0; k < l.effects.size(); k++) {
        const LayerEffect& e = l.effects[k];
        if (e.hidden || (e.id != "absent.shutterblur" && e.id != "absent.motionblur")) continue;
        if (next) *next = k + 1;
        const float t = l.localTime(timeMs);
        blur->fast = gFastShutter;
        if (e.id == "absent.shutterblur") {
            blur->angle = std::clamp(Param(e, "shutter", t, 180), 0.0f, 360.0f);
            blur->samples = std::clamp((int)std::lround(Param(e, "samples", t, 8)), 2, 32);
            return blur->angle > 0;
        }
        const float tune = std::clamp(Param(e, "tune", t, 1), 0.0f, 4.0f);
        blur->angle = 360 * tune;
        blur->samples = std::clamp((int)std::lround(8 * tune), 8, 32);
        blur->adaptive = true;
        blur->anyTime = true;
        blur->position = Param(e, "position", t, 1) >= 0.5f;
        blur->scale = Param(e, "scale", t, 1) >= 0.5f;
        blur->rotation = Param(e, "rotation", t, 1) >= 0.5f;
        const bool on = tune > 0 && (blur->position || blur->scale || blur->rotation);
        if (on || !l.alight) return on;
    }
    return false;
}

void SetFastShutterBlur(bool fast) { gFastShutter = fast; }
bool FastShutterBlur() { return gFastShutter; }

void SetSmallEffects(bool on) { gSmallEffects = on; }
bool SmallEffects() { return gSmallEffects; }

void SetShutterAnyTime(bool on) { gShutterAnyTime = on; }

bool ShutterAnyTime() { return gShutterAnyTime; }

sk_sp<SkImageFilter> SmearFilter(SkVector moved, const SkRect& seen) {
    float length = moved.length();
    if (!(length >= 0.5f) || !std::isfinite(length)) return nullptr;
    length = std::min(length, std::max(seen.width(), seen.height()));
    const float angle = atan2f(moved.fY, moved.fX) * 180 / 3.14159265f;
    const SkSamplingOptions linear(SkFilterMode::kLinear);
    auto turned = SkImageFilters::MatrixTransform(SkMatrix::RotateDeg(-angle), linear, nullptr);
    auto blurred = SkImageFilters::Blur(length * 0.3f, 0, SkTileMode::kDecal, turned);
    return SkImageFilters::MatrixTransform(SkMatrix::RotateDeg(angle), linear, blurred);
}

thread_local bool gSweep = true, gSwept = false;
void SetSweepBlur(bool on) { gSweep = on; gSwept = false; }
bool SweptBlur() { return gSwept; }

sk_sp<SkImageFilter> SweepFilter(const SkMatrix& drawn, const SkMatrix& from, const SkMatrix& to, const SkRect& box, const SkRect& seen, float pixels) {
    return SweepFilter(drawn, from, to, box, seen, pixels, false, false);
}

sk_sp<SkImageFilter> SweepFilter(const SkMatrix& drawn, const SkMatrix& from, const SkMatrix& to, const SkRect& box, const SkRect& seen, float pixels, bool always, bool behind) {
    SkMatrix undoFrom, undoTo;
    if (!gSweep || drawn.hasPerspective() || from.hasPerspective() || to.hasPerspective() || !from.invert(&undoFrom) || !to.invert(&undoTo)) return nullptr;
    SkMatrix a = SkMatrix::Concat(drawn, undoFrom), b = SkMatrix::Concat(drawn, undoTo);
    const auto moved = [&](const SkRect& r) {
        SkPoint corners[4];
        r.toQuad(corners);
        float most = 0;
        for (const SkPoint& p : corners) most = std::max({most, (a.mapPoint(p) - p).length(), (b.mapPoint(p) - p).length()});
        return most;
    };
    float reach = std::min(moved(drawn.mapRect(box)), moved(seen));
    if (!(pixels > 0)) pixels = 1;
    if (!std::isfinite(reach) || reach < 0.5f || reach * pixels < 0.5f) {
        if (!always) return nullptr;
        a = b = SkMatrix::I();
        reach = 0;
    }
    static const sk_sp<SkRuntimeEffect> effect = [] {
        auto result = SkRuntimeEffect::MakeForShader(SkString(R"(
uniform shader image;
uniform float3 ax, ay, bx, by;
uniform float density, behind;
half4 main(float2 p) {
    float3 h = float3(p, 1);
    float2 a = float2(dot(ax, h), dot(ay, h)), b = float2(dot(bx, h), dot(by, h));
    float n = clamp(ceil(distance(a, b) * density), 1.0, 16.0);
    half4 sum = half4(0);
    for (int i = 0; i < 16; i++) {
        if (float(i) >= n) break;
        sum += min(image.eval(mix(a, b, (float(i) + 0.5) / n)), half4(1));
    }
    half4 own = behind > 0.5 ? min(image.eval(p), half4(1)) : half4(0);
    return own.a > 0.004 ? half4(own.rgb / own.a, 1) * (sum.a / half(n)) : sum / half(n);
}
)"));
        return result.effect;
    }();
    if (!effect) return nullptr;
    SkRuntimeEffectBuilder builder(effect);
    const auto row = [&](const char* name, const SkMatrix& m, int first) { builder.uniform(name) = SkV3{m.get(first), m.get(first + 1), m.get(first + 2)}; };
    row("ax", a, 0);
    row("ay", a, 3);
    row("bx", b, 0);
    row("by", b, 3);
    builder.uniform("density") = pixels / 2;
    builder.uniform("behind") = behind ? 1.0f : 0.0f;
    gSwept = true;
    return SkImageFilters::RuntimeShader(builder, reach, "image", nullptr);
}

static sk_sp<SkImageFilter> StepFilter(const std::vector<SkMatrix>& back, const SkPoint corners[4], float pixels, float taps, sk_sp<SkImageFilter> source) {
    const auto step = [&](size_t i, int k) { return back[i + 1].mapPoint(corners[k]) - back[i].mapPoint(corners[k]); };
    size_t longest = 0;
    float reach = 0;
    for (size_t i = 0; i + 1 < back.size(); i++) for (int k = 0; k < 4; k++) if (const float d = step(i, k).length(); d > reach) { reach = d; longest = i; }
    for (size_t i = 0; i + 1 < back.size(); i++) for (int k = 0; k < 4; k++) {
        const SkVector a = step(i, k), b = step(longest, k);
        if (std::min((a - b).length(), (a + b).length()) * pixels > 3) return nullptr;
    }
    SkMatrix along;
    if (!back[longest].invert(&along)) return nullptr;
    along.postConcat(back[longest + 1]);
    static const sk_sp<SkRuntimeEffect> effect = [] {
        auto result = SkRuntimeEffect::MakeForShader(SkString(R"(
uniform shader image;
uniform float3 x, y;
uniform float taps;
half4 main(float2 p) {
    float3 h = float3(p, 1);
    float2 v = float2(dot(x, h), dot(y, h)) - p;
    float4 sum = float4(0);
    for (int j = 0; j < 16; j++) {
        if (float(j) >= taps) break;
        sum += image.eval(p + v * ((float(j) + 0.5) / taps - 0.5));
    }
    return half4(sum / taps);
}
)"));
        return result.effect;
    }();
    if (!effect) return nullptr;
    SkRuntimeEffectBuilder builder(effect);
    builder.uniform("x") = SkV3{along.get(0), along.get(1), along.get(2)};
    builder.uniform("y") = SkV3{along.get(3), along.get(4), along.get(5)};
    builder.uniform("taps") = taps;
    return SkImageFilters::RuntimeShader(builder, reach, "image", std::move(source), true);
}

sk_sp<SkImageFilter> PathFilter(const std::vector<SkMatrix>& back, const std::vector<float>& share, const SkRect& seen, const SkRect* body, float pixels, float most, float reads, float largest, sk_sp<SkImageFilter> input) {
    constexpr int kSteps = 16, kTaps = 16;
    const int steps = (int)share.size();
    if (steps < 1 || steps > kSteps || (int)back.size() != steps + 1) return nullptr;
    SkPoint corners[4];
    seen.toQuad(corners);
    float reach = 0, length = 0;
    for (const SkPoint& p : corners) {
        float run = 0;
        for (size_t i = 0; i < back.size(); i++) {
            const SkPoint q = back[i].mapPoint(p);
            reach = std::max(reach, (q - p).length());
            if (i > 0) run += (q - back[i - 1].mapPoint(p)).length();
        }
        length = std::max(length, run);
    }
    if (!(pixels > 0)) pixels = 1;
    if (!std::isfinite(reach) || !std::isfinite(length)) return nullptr;
    SkRect needed = seen;
    for (const SkMatrix& m : back) needed.join(m.mapRect(seen));
    needed.outset(2, 2);
    if (body && !needed.intersect(*body)) return nullptr;
    if (needed.width() * needed.height() > most * seen.width() * seen.height()) return nullptr;
    if ((std::max(needed.width(), needed.height()) + 2 * length / steps) * pixels + 8 > largest) return nullptr;
    const float even = std::max(std::ceil(length * pixels / (2.0f * steps)), 1.0f);
    float taps[kSteps] = {};
    sk_sp<SkImageFilter> source = SkImageFilters::Crop(needed, std::move(input));
    sk_sp<SkImageFilter> fine = even > 2 ? StepFilter(back, corners, pixels, std::min(even, (float)kTaps), source) : nullptr;
    for (int i = 0; i < steps; i++) {
        float way = 0;
        if (!fine) for (const SkPoint& p : corners) way = std::max(way, (back[i + 1].mapPoint(p) - back[i].mapPoint(p)).length());
        taps[i] = std::clamp(std::ceil(way * pixels / 2), 1.0f, (float)kTaps);
    }
    float sum = fine ? std::min(even, (float)kTaps) : 0;
    for (float n : taps) sum += n;
    if (sum > reads) return nullptr;
    if (fine) source = std::move(fine);
    static const sk_sp<SkRuntimeEffect> effect = [] {
        auto result = SkRuntimeEffect::MakeForShader(SkString(R"(
uniform shader image;
uniform float3 x[17];
uniform float3 y[17];
uniform float taps[16];
uniform float weight[16];
uniform float steps;
half4 main(float2 p) {
    float3 h = float3(p, 1);
    float4 sum = float4(0);
    float2 a = float2(dot(x[0], h), dot(y[0], h));
    for (int i = 0; i < 16; i++) {
        if (float(i) >= steps) break;
        float2 b = float2(dot(x[i + 1], h), dot(y[i + 1], h));
        float n = taps[i];
        float2 v = (b - a) / n, q = a + 0.5 * v;
        float4 part = float4(0);
        for (int j = 0; j < 16; j++) {
            if (float(j) >= n) break;
            part += image.eval(q);
            q += v;
        }
        sum += part * weight[i];
        a = b;
    }
    return half4(sum);
}
)"));
        return result.effect;
    }();
    if (!effect) return nullptr;
    SkRuntimeEffectBuilder builder(effect);
    float x[3 * (kSteps + 1)] = {}, y[3 * (kSteps + 1)] = {}, weight[kSteps] = {};
    for (int i = 0; i <= kSteps; i++) {
        const SkMatrix& m = back[std::min(i, steps)];
        for (int k = 0; k < 3; k++) { x[3 * i + k] = m.get(k); y[3 * i + k] = m.get(3 + k); }
        if (i < steps) weight[i] = share[i] / (steps * taps[i]);
    }
    builder.uniform("x").set(x, 3 * (kSteps + 1));
    builder.uniform("y").set(y, 3 * (kSteps + 1));
    builder.uniform("taps").set(taps, kSteps);
    builder.uniform("weight").set(weight, kSteps);
    builder.uniform("steps") = (float)steps;
    return SkImageFilters::RuntimeShader(builder, reach, "image", std::move(source));
}

void SetAudioRead(const AudioRead* read) { gAudioRead = read; }

bool RepeatEffect(const std::string& id) {
    return std::any_of(std::begin(kRepeatIds), std::end(kRepeatIds), [&](const char* m) { return id == m; });
}

bool CopiesEffect(const std::string& id) { return id == "absent.copies3d"; }

bool HasRepeat(const Layer& l) {
    return std::any_of(l.effects.begin(), l.effects.end(), [](const LayerEffect& e) { return !e.hidden && RepeatEffect(e.id); });
}

bool RepeatsAlongPath(const Layer& l) {
    return std::any_of(l.effects.begin(), l.effects.end(), [](const LayerEffect& e) { return !e.hidden && e.id == "absent.repeatalongpath"; });
}

void RepeatCopies(const Layer& l, double timeMs, const RepeatSpace& space, std::vector<RepeatCopy>* copies) {
    const float t = l.localTime(timeMs);
    const double s = Seconds(l, timeMs);
    std::vector<RepeatCopy> result(1);
    bool repeated = false;
    size_t limit = kMaxCopies;
    for (const LayerEffect& e : l.effects) {
        if (e.hidden) continue;
        if (e.id == "absent.randomdisplace") {
            if (!repeated) continue;
            const double drift = Integral(e, "speed", l, s, 1);
            for (RepeatCopy& c : result) {
                const SkPoint at = (c.outer * space.layer * c.local).mapPoint(space.pivot);
                const SkVector d = Displacement(e, t, drift, at);
                c.outer.postTranslate(d.fX, d.fY);
            }
            continue;
        }
        if (!RepeatEffect(e.id)) continue;
        repeated = true;
        for (const char* key : {"copyDelay", "randomRotation", "randomScale", "randomOpacity"}) if (Param(e, key, t, 0) != 0) limit = 256;
        if (ParamAt(e, "randomPosition", 0, t, 0) != 0 || ParamAt(e, "randomPosition", 1, t, 0) != 0) limit = 256;
        const std::string_view id = std::string_view(e.id).substr(7);
        std::vector<RepeatCopy> made;
        std::vector<Spot> spots;
        if (id == "repeat") Basic(e, t, &made);
        else if (id == "popcorn") Popcorn(l, e, t, s, &made);
        else if (id == "scatterfield") Scatter(l, e, t, space, &made);
        else {
            if (id == "linearrepeat") Linear(e, t, &spots);
            else if (id == "gridrepeat") Grid(e, t, &spots, limit == 256 ? 16 : 150);
            else if (id == "radialrepeat") Radial(e, t, &spots);
            else if (id == "scatterrepeat") Scattered(l, e, t, &spots);
            else OnPath(e, t, space, &spots);
            Ranged(l, e, t, std::move(spots), &made);
        }
        std::vector<RepeatCopy> next;
        next.reserve(std::min(limit, made.size() * result.size()));
        for (const RepeatCopy& m : made) {
            if (next.size() >= limit) break;
            for (const RepeatCopy& r : result) {
                if (next.size() >= limit) break;
                RepeatCopy c = r;
                c.outer = m.outer * r.outer;
                c.local = m.local * r.local;
                if (!c.outer.isFinite() || !c.local.isFinite()) continue;
                c.shiftMs = r.shiftMs + m.shiftMs;
                c.alpha = r.alpha * m.alpha;
                if (m.tinted > r.tinted) {
                    c.tint = m.tint;
                    c.tinted = m.tinted;
                    c.tintMode = m.tintMode;
                }
                if (m.mode != SkBlendMode::kSrcOver) c.mode = m.mode;
                next.push_back(c);
            }
        }
        result = std::move(next);
    }
    *copies = std::move(result);
}

void ParseSteps(Layer* l) {
    for (const LayerEffect& e : l->effects) {
        if (e.hidden || e.id != "absent.timequant") continue;
        const Anim* fps = Find(e, "fps");
        l->steps = fps && !fps->empty() ? *fps : Anim{{8.0f}};
        const Anim* style = Find(e, "style");
        l->stepMiddle = style && !style->empty() && style->get(0, 0, 0) > 0.5f;
        return;
    }
}

}
