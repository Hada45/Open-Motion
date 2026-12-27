#include "interpolation.h"

#ifndef AM_DESKTOP
#include <android/log.h>
#endif

#include <algorithm>
#include <chrono>
#include <cstdlib>
#include <functional>
#include <string>
#include <vector>

#include "include/core/SkCanvas.h"
#include "include/core/SkColorSpace.h"
#include "include/core/SkM44.h"
#include "include/core/SkPaint.h"
#include "include/core/SkShader.h"
#include "include/core/SkSurface.h"
#include "include/effects/SkRuntimeEffect.h"
#include "include/gpu/graphite/Context.h"
#include "include/gpu/graphite/Recorder.h"
#include "include/gpu/graphite/Recording.h"
#include "include/gpu/graphite/Surface.h"
#include "include/gpu/ganesh/GrDirectContext.h"
#include "include/gpu/ganesh/SkSurfaceGanesh.h"

#ifdef AM_DESKTOP
#define LOGE(...) ((void)0)
#else
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "AMInterp", __VA_ARGS__)
#endif

namespace am {
namespace {

using Clock = std::chrono::steady_clock;

const char* const kGrey = R"(
uniform shader a;
uniform shader b;
uniform float d;
float ga(float2 q) { return dot(a.eval(q).rgb, half3(0.2126, 0.7152, 0.0722)); }
float gb(float2 q) { return dot(b.eval(q).rgb, half3(0.2126, 0.7152, 0.0722)); }
half4 main(float2 p) {
    float2 c = p * d;
    float o = d * 0.25;
    float x = ga(c + float2(-o, -o)) + ga(c + float2(o, -o)) + ga(c + float2(-o, o)) + ga(c + float2(o, o));
    float y = gb(c + float2(-o, -o)) + gb(c + float2(o, -o)) + gb(c + float2(-o, o)) + gb(c + float2(o, o));
    return half4(half(x * 0.25), half(y * 0.25), 0, 1);
}
)";

const char* const kDown = R"(
uniform shader src;
half4 main(float2 p) { return src.eval(p * 2); }
)";

const char* const kDerivatives = R"(
uniform shader pyramid;
uniform shader flow;
uniform float scale;
uniform float gain;
uniform float2 size;
float first(float2 q, float dir) { half2 v = pyramid.eval(q).rg; return mix(v.r, v.g, dir); }
float second(float2 q, float dir) { half2 v = pyramid.eval(q).rg; return mix(v.g, v.r, dir); }
half4 main(float2 c) {
    float dir = step(size.x, c.x);
    float2 p = float2(c.x - size.x * dir, c.y);
    float4 v = flow.eval(p * scale) * gain;
    float2 w = mix(v.xy, v.zw, dir);
    float2 q = p + w;
    float2 dx = float2(1, 0);
    float2 dy = float2(0, 1);
    float ix = 0.25 * (second(q + dx, dir) - second(q - dx, dir) + first(p + dx, dir) - first(p - dx, dir));
    float iy = 0.25 * (second(q + dy, dir) - second(q - dy, dir) + first(p + dy, dir) - first(p - dy, dir));
    float it = second(q, dir) - first(p, dir);
    float seen = step(0, q.x) * step(0, q.y) * step(q.x, size.x) * step(q.y, size.y);
    return half4(half3(ix, iy, it - ix * w.x - iy * w.y) * half(seen), 1);
}
)";

const char* const kJacobiHead = R"(
uniform shader flow;
uniform shader terms;
uniform float scale;
uniform float gain;
uniform float alpha2;
uniform float2 size;
float4 source(float2 q) { return flow.eval(q * scale) * gain; }
float4 relax(float2 q, float4 m) {
    float2 c = clamp(q, float2(0.5), size - float2(0.5));
    float3 f = terms.eval(c).rgb;
    float3 g = terms.eval(c + float2(size.x, 0)).rgb;
    float kf = (f.x * m.x + f.y * m.y + f.z) / (alpha2 + f.x * f.x + f.y * f.y);
    float kb = (g.x * m.z + g.y * m.w + g.z) / (alpha2 + g.x * g.x + g.y * g.y);
    return float4(m.xy - f.xy * kf, m.zw - g.xy * kb);
}
half4 main(float2 p) {
)";

const char* const kSharp = R"(
half4 sharpNAME(float2 x) {
    float2 c = floor(x - 0.5) + 0.5;
    float2 f = x - c;
    float2 w0 = f * (-0.5 + f * (1.0 - 0.5 * f));
    float2 w1 = 1.0 + f * f * (-2.5 + 1.5 * f);
    float2 w2 = f * (0.5 + f * (2.0 - 1.5 * f));
    float2 w3 = f * f * (-0.5 + 0.5 * f);
    float2 w12 = w1 + w2;
    float2 m = c + w2 / w12;
    float2 lo = c - 1.0;
    float2 hi = c + 2.0;
    float4 sum = float4(NAME.eval(m)) * w12.x * w12.y
        + float4(NAME.eval(float2(lo.x, m.y))) * w0.x * w12.y + float4(NAME.eval(float2(hi.x, m.y))) * w3.x * w12.y
        + float4(NAME.eval(float2(m.x, lo.y))) * w12.x * w0.y + float4(NAME.eval(float2(m.x, hi.y))) * w12.x * w3.y;
    float4 v = sum / (w12.x * w12.y + (w0.x + w3.x) * w12.y + w12.x * (w0.y + w3.y));
    float alpha = clamp(v.a, 0.0, 1.0);
    return half4(half3(clamp(v.rgb, float3(0.0), float3(alpha))), half(alpha));
}
)";

const char* const kWarpHead = R"(
uniform shader a;
uniform shader b;
uniform shader flow;
uniform float t;
uniform float d;
uniform float2 size;
)";

const char* const kWarp = R"(
float2 fwd(float2 x) { return flow.eval(x / d).rg * d; }
float2 bwd(float2 x) { return flow.eval(x / d).ba * d; }
float inside(float2 x) { return step(0, x.x) * step(0, x.y) * step(x.x, size.x) * step(x.y, size.y); }
half4 main(float2 p) {
    float2 pa = p - t * fwd(p);
    pa = p - t * fwd(pa);
    pa = p - t * fwd(pa);
    float2 pb = p - (1 - t) * bwd(p);
    pb = p - (1 - t) * bwd(pb);
    pb = p - (1 - t) * bwd(pb);
    float2 fa = fwd(pa);
    float2 gb = bwd(pb);
    float2 ga = bwd(pa + fa);
    float2 fb = fwd(pb + gb);
    float2 ra = pa + t * fa - p;
    float2 rb = pb + (1 - t) * gb - p;
    float la = dot(fa + ga, fa + ga) * inside(pa + fa) + dot(ra, ra);
    float lb = dot(gb + fb, gb + fb) * inside(pb + gb) + dot(rb, rb);
    float ka = 0.01 * (dot(fa, fa) + dot(ga, ga)) + 0.5 * d * d;
    float kb = 0.01 * (dot(gb, gb) + dot(fb, fb)) + 0.5 * d * d;
    float ca = (1 - smoothstep(ka, 4 * ka, la)) * inside(pa);
    float cb = (1 - smoothstep(kb, 4 * kb, lb)) * inside(pb);
    half4 blend = mix(a.eval(p), b.eval(p), half(t));
    float wa = max(1 - t, 0.01) * ca;
    float wb = max(t, 0.01) * cb;
    if (wa + wb <= 1e-5) { return blend; }
    float inv = 1 / (wa + wb);
    half4 warped = sharpa(pa) * half(wa * inv) + sharpb(pb) * half(wb * inv);
    return mix(blend, warped, half(max(ca, cb)));
}
)";

const char* const kBlend = R"(
uniform shader a;
uniform shader b;
uniform float t;
half4 main(float2 p) { return mix(a.eval(p), b.eval(p), half(t)); }
)";

const char* const kSoft = R"(
uniform shader p;
uniform shader a;
uniform shader b;
uniform shader n;
uniform float4 w;
half4 main(float2 q) { return p.eval(q) * half(w.x) + a.eval(q) * half(w.y) + b.eval(q) * half(w.z) + n.eval(q) * half(w.w); }
)";

const char* const kMotionBlur = R"(
uniform shader image;
uniform shader flow;
uniform float t;
uniform float k;
uniform float d;
uniform float2 size;
half4 main(float2 p) {
    float4 f = float4(flow.eval(p / d));
    float2 v = mix(f.rg, -f.ba, t) * d * k;
    float4 sum = float4(0);
    for (int i = 0; i < 16; i++) {
        float s = (float(i) + 0.5) / 16.0 - 0.5;
        sum += float4(image.eval(clamp(p + v * s, float2(0.5), size - float2(0.5))));
    }
    return half4(sum / 16.0);
}
)";

const char* const kMoshMotion = R"(
uniform shader flow;
uniform shader prior;
uniform float intensity;
uniform float bloom;
uniform float glitch;
uniform float cell;
uniform float salt;
float hash(float2 p) { return fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453); }
half4 main(float2 p) {
    float2 id = floor(p / cell);
    float2 c = (id + 0.5) * cell;
    float2 m = float2(flow.eval(c).ba) * intensity + float2(prior.eval(c).rg) * bloom;
    float h = hash(id + salt);
    if (h < glitch * 0.15) { m += (float2(hash(id + salt + 17.0), hash(id + salt + 41.0)) - 0.5) * cell * 6.0; }
    return half4(half2(m), 0, 1);
}
)";

const char* const kMoshImage = R"(
uniform shader state;
uniform shader frame;
uniform shader motion;
uniform float d;
uniform float decay;
half4 main(float2 p) {
    float2 m = floor(float2(motion.eval(p / d).rg) * d + 0.5);
    return mix(state.eval(p + m), frame.eval(p), half(decay));
}
)";

constexpr int kFused[] = {1, 2, 4};

std::string Name(int step, int x, int y) {
    auto number = [](int v) { return v < 0 ? "m" + std::to_string(-v) : std::to_string(v); };
    return "v" + std::to_string(step) + "_" + number(x) + "_" + number(y);
}

std::string Named(std::string source, const std::string& name) {
    for (size_t at = source.find("NAME"); at != std::string::npos; at = source.find("NAME", at)) source.replace(at, 4, name);
    return source;
}

std::string WarpSource() { return std::string(kWarpHead) + Named(kSharp, "a") + Named(kSharp, "b") + kWarp; }

std::string JacobiSource(int steps) {
    std::string s = kJacobiHead;
    for (int step = 0; step <= steps; step++) {
        const int reach = steps - step;
        for (int y = -reach; y <= reach; y++) {
            for (int x = -reach; x <= reach; x++) {
                const int distance = std::abs(x) + std::abs(y);
                if (distance > reach || (reach - distance) % 2) continue;
                const std::string at = "p + float2(" + std::to_string(x) + ", " + std::to_string(y) + ")";
                s += "    float4 " + Name(step, x, y) + " = ";
                if (step == 0) {
                    s += "source(" + at + ");\n";
                } else {
                    s += "relax(" + at + ", 0.25 * (" + Name(step - 1, x + 1, y) + " + " + Name(step - 1, x - 1, y) + " + " +
                         Name(step - 1, x, y + 1) + " + " + Name(step - 1, x, y - 1) + "));\n";
                }
            }
        }
    }
    return s + "    return half4(" + Name(steps, 0, 0) + ");\n}\n";
}

struct Effects {
    sk_sp<SkRuntimeEffect> grey, down, derivatives, warp, blend;
    sk_sp<SkRuntimeEffect> jacobi[3];
    bool ok() const { return grey && down && derivatives && warp && blend && jacobi[0] && jacobi[1] && jacobi[2]; }
};

sk_sp<SkRuntimeEffect> Compile(const std::string& sksl) {
    auto result = SkRuntimeEffect::MakeForShader(SkString(sksl.c_str()));
    if (!result.effect) LOGE("%s", result.errorText.c_str());
    return result.effect;
}

const Effects& Shaders() {
    static const Effects effects{Compile(kGrey), Compile(kDown), Compile(kDerivatives), Compile(WarpSource()), Compile(kBlend),
                                 {Compile(JacobiSource(kFused[0])), Compile(JacobiSource(kFused[1])), Compile(JacobiSource(kFused[2]))}};
    return effects;
}

const char* const kLook = R"(
uniform shader a;
uniform shader b;
uniform float d;
float2 fa(float2 q) { float3 c = a.eval(q).rgb; return float2(dot(c, float3(0.2126, 0.7152, 0.0722)), 0.5 * (c.r - c.b)); }
float2 fb(float2 q) { float3 c = b.eval(q).rgb; return float2(dot(c, float3(0.2126, 0.7152, 0.0722)), 0.5 * (c.r - c.b)); }
half4 main(float2 p) {
    float2 c = p * d;
    float o = d * 0.25;
    float2 x = fa(c + float2(-o, -o)) + fa(c + float2(o, -o)) + fa(c + float2(-o, o)) + fa(c + float2(o, o));
    float2 y = fb(c + float2(-o, -o)) + fb(c + float2(o, -o)) + fb(c + float2(-o, o)) + fb(c + float2(o, o));
    return half4(0.25 * float4(x.x, y.x, x.y, y.y));
}
)";

const char* const kPair = R"(
uniform shader grey;
uniform float2 size;
float2 one(float2 q, float dir) { float4 v = float4(grey.eval(q)); return mix(v.rb, v.ga, dir); }
float2 two(float2 q, float dir) { float4 v = float4(grey.eval(q)); return mix(v.ga, v.rb, dir); }
float apart(float2 x, float2 y) { float2 d = abs(x - y); return d.x + d.y; }
float inside(float2 q) { return step(0, q.x) * step(0, q.y) * step(q.x, size.x) * step(q.y, size.y); }
)";

const char* const kHeld = R"(
uniform shader state;
uniform float2 from;
uniform float scale;
uniform float gain;
float4 whole(float2 q, float dir) {
    float2 c = clamp(q * scale, float2(0.5), from - float2(0.5));
    return float4(state.eval(float2(c.x + from.x * dir, c.y))) * float4(gain, gain, 1, 1);
}
float2 held(float2 q, float dir) { return whole(q, dir).xy; }
)";

const char* const kAround = R"(
float2 around(float i) {
    float j = i < 4.5 ? i - 1 : i;
    float row = floor((j + 0.5) / 3);
    return i < 0.5 ? float2(0) : float2(j - 3 * row - 1, row - 1);
}
)";

const char* const kSearch = R"(
uniform float tight;
uniform float cap;
uniform float calm;
half4 main(float2 c) {
    float dir = step(size.x, c.x);
    float2 p = float2(c.x - size.x * dir, c.y);
    float2 r[9];
    float w[9];
    float2 d[9];
    float g[9];
    float total = 0;
    float rich = 0;
    for (int i = 0; i < 9; i++) {
        r[i] = one(p + around(float(i)), dir);
        w[i] = exp(-tight * apart(r[i], r[0])) * 0.9 + 0.1;
        g[i] = min(apart(r[i], r[0]), 0.15);
        rich = max(rich, g[i]);
        total += w[i];
    }
    float2 best = float2(0);
    float low = 1e6;
    for (int y = -7; y <= 7; y++) {
        for (int x = -7; x <= 7; x++) {
            float2 v = float2(float(x), float(y));
            float2 light = float2(0);
            float2 middle = two(p + v, dir);
            float shape = 0;
            for (int i = 0; i < 9; i++) {
                float2 u = two(p + v + around(float(i)), dir);
                d[i] = r[i] - u;
                light += w[i] * d[i];
                shape += abs(min(apart(u, middle), 0.15) - g[i]);
            }
            light = clamp(light / total, float2(-0.1), float2(0.1));
            float e = 0;
            for (int i = 0; i < 9; i++) { e += w[i] * min(apart(d[i], light), cap); }
            e = e / total + 0.13 * shape + calm * length(v) + (1 - inside(p + v)) * cap * 0.5;
            if (e < low) { low = e; best = v; }
        }
    }
    return half4(float4(best, low, rich < 0.02 ? 2 : 0));
}
)";

const char* const kLost = R"(
uniform shader state;
uniform float tight;
uniform float cap;
uniform float calm;
uniform float lost;
half4 main(float2 c) {
    float dir = step(size.x, c.x);
    float2 p = float2(c.x - size.x * dir, c.y);
    float4 me = float4(state.eval(c));
    if (me.z < lost) { return half4(me); }
    float2 r[9];
    float w[9];
    float g[9];
    float total = 0;
    for (int i = 0; i < 9; i++) {
        r[i] = one(p + around(float(i)), dir);
        w[i] = exp(-tight * apart(r[i], r[0])) * 0.9 + 0.1;
        g[i] = min(apart(r[i], r[0]), 0.15);
        total += w[i];
    }
    float2 best = me.xy;
    float low = me.z * 0.7;
    for (int y = -12; y <= 12; y++) {
        for (int x = -12; x <= 12; x++) {
            float2 v = float2(float(x), float(y));
            float e = min(apart(r[0], two(p + v, dir)), cap) + total * calm * length(v) + (1 - inside(p + v)) * total * cap;
            if (e < low * total) {
                float2 middle = two(p + v, dir);
                float shape = 0;
                for (int i = 1; i < 9; i++) {
                    float2 u = two(p + v + around(float(i)), dir);
                    e += w[i] * min(apart(r[i], u), cap);
                    shape += abs(min(apart(u, middle), 0.15) - g[i]);
                }
                e = e / total + 0.13 * shape;
                if (e < low) { low = e; best = v; }
            }
        }
    }
    return half4(float4(best, low, 0));
}
)";

const char* const kPick = R"(
uniform float tight;
uniform float cap;
uniform float bind;
uniform float reach;
uniform float loose;
float2 beside(float i) { return i < 0.5 ? float2(0) : i < 2.5 ? float2(i * 2 - 3, 0) : float2(0, i * 2 - 7); }
half4 main(float2 c) {
    float dir = step(size.x, c.x);
    float2 p = float2(c.x - size.x * dir, c.y);
    float2 r[5];
    float w[5];
    float2 d[5];
    float g[5];
    float h[5];
    float2 m[10];
    m[5] = float2(0);
    float total = 0;
    float spread = 0;
    float calm = 1;
    float rich = 0;
    float4 me = whole(p, dir);
    for (int i = 0; i < 5; i++) {
        float4 n = whole(p + reach * beside(float(i)), dir);
        m[i] = n.xy;
        spread = max(spread, length(m[i] - m[0]));
        float dull = step(1.5, n.w);
        h[i] = mix(1.0, 0.15, dull);
        calm = min(calm, n.w - 2 * dull);
    }
    if (scale == 1 && calm > 0.5 && spread < 0.05) { return half4(me); }
    for (int i = 0; i < 5; i++) {
        r[i] = one(p + beside(float(i)), dir);
        w[i] = exp(-tight * apart(r[i], r[0])) * 0.9 + 0.1;
        g[i] = min(apart(r[i], r[0]), 0.15);
        rich = max(rich, g[i]);
        total += w[i];
    }
    float2 best = m[0];
    float low = 1e6;
    float data = 0;
    float4 side = float4(0);
    for (int k = 0; k < 10; k++) {
        if (k == 0 || k > 5 || (low > 0.05 && (k == 5 || spread > 0.05))) {
            float2 v = k < 6 ? m[k] : best + beside(float(k - 5));
            float2 light = float2(0);
            float2 middle = float2(0);
            float shape = 0;
            float f = 0;
            for (int i = 1; i < 5; i++) { f += w[i] * h[i] * min(length(v - m[i]), loose); }
            for (int i = 0; i < 5; i++) {
                float2 u = two(p + v + beside(float(i)), dir);
                if (i == 0) { middle = u; }
                d[i] = r[i] - u;
                light += w[i] * d[i];
                shape += abs(min(apart(u, middle), 0.15) - g[i]);
            }
            light = clamp(light / total, float2(-0.1), float2(0.1));
            float e = 0;
            for (int i = 0; i < 5; i++) { e += w[i] * min(apart(d[i], light), cap); }
            e = e / total + 0.26 * shape + (1 - inside(p + v)) * cap * 0.5;
            f = e + bind * f;
            if (k == 6) {
                side.x = f;
            } else if (k == 7) {
                side.y = f;
            } else if (k == 8) {
                side.z = f;
            } else if (k == 9) {
                side.w = f;
            } else if (f < low) {
                low = f;
                data = e;
                best = v;
            }
        }
    }
    float2 less = side.xz;
    float2 more = side.yw;
    float2 jump = mix(float2(1), float2(-1), step(less, more));
    float2 glide = clamp(0.5 * (less - more) / max(max(less, more) - low, float2(1e-4)), float2(-0.5), float2(0.5));
    float2 go = mix(glide, jump, step(min(less, more), float2(low)));
    return half4(float4(best + go, data, step(max(abs(go.x), abs(go.y)), 0.1) * step(spread, 0.05) + (rich < 0.02 ? 2 : 0)));
}
)";

const char* const kCut = R"(
uniform shader state;
half4 main(float2 p) {
    float cost = 0;
    float2 sum = float2(0);
    float2 square = float2(0);
    float agree = 0;
    for (int y = 0; y < 12; y++) {
        for (int x = 0; x < 16; x++) {
            float2 q = floor((float2(float(x), float(y)) + 0.5) / float2(16, 12) * size) + 0.5;
            float2 v = float2(grey.eval(q).rg);
            sum += v;
            square += v * v;
            float2 there = float2(state.eval(q).xy);
            float2 back = float2(state.eval(q + float2(size.x, 0)).xy);
            float2 home = float2(state.eval(clamp(q + there, float2(0.5), size - 0.5) + float2(size.x, 0)).xy);
            float2 away = float2(state.eval(clamp(q + back, float2(0.5), size - 0.5)).xy);
            agree += step(length(there + home), 1.5) + step(length(back + away), 1.5);
            for (int i = 0; i < 9; i++) {
                float2 o = q + around(float(i));
                cost += min(apart(one(o, 0), two(o + there, 0)), 0.48) + min(apart(one(o, 1), two(o + back, 1)), 0.48);
            }
        }
    }
    sum /= 192;
    square = sqrt(max(square / 192 - sum * sum, float2(0)));
    cost /= 3456;
    float torn = cost / (square.x + square.y + 0.02);
    return half4(half(step(0.05, cost) * step(0.12 + 0.6 * agree / 384, torn)), 0, 0, 1);
}
)";

const char* const kTerms = R"(
half4 main(float2 c) {
    float dir = step(size.x, c.x);
    float2 p = float2(c.x - size.x * dir, c.y);
    float2 w = held(p, dir);
    float2 q = p + w;
    float2 dx = float2(1, 0);
    float2 dy = float2(0, 1);
    float lum = one(p, dir).x;
    float ix = 0.25 * (two(q + dx, dir).x - two(q - dx, dir).x + one(p + dx, dir).x - one(p - dx, dir).x);
    float iy = 0.25 * (two(q + dy, dir).x - two(q - dy, dir).x + one(p + dy, dir).x - one(p - dy, dir).x);
    float it = two(q, dir).x - lum;
    float trust = inside(q) / (1 + it * it * doubt);
    return half4(float4(float3(ix, iy, it - ix * w.x - iy * w.y) * trust, lum));
}
)";

const char* const kRelax = R"(
uniform shader state;
uniform shader terms;
uniform float2 size;
uniform float alpha2;
uniform float tight;
uniform float keep;
half4 main(float2 c) {
    float dir = step(size.x, c.x);
    float2 lo = float2(size.x * dir + 0.5, 0.5);
    float2 hi = float2(size.x * dir + size.x - 0.5, size.y - 0.5);
    float4 me = float4(state.eval(c));
    float4 f = float4(terms.eval(c));
    float2 sum = float2(0);
    float total = 0;
    for (int k = 0; k < 4; k++) {
        float2 q = clamp(c + (k < 2 ? float2(float(k) * 2 - 1, 0) : float2(0, float(k) * 2 - 5)), lo, hi);
        float2 v = float2(state.eval(q).xy);
        float w = exp(-tight * abs(float(terms.eval(q).a) - f.a)) / (1 + dot(v - me.xy, v - me.xy) * keep) + 1e-4;
        sum += w * v;
        total += w;
    }
    float2 m = sum / total;
    float k = (f.x * m.x + f.y * m.y + f.z) / (alpha2 + f.x * f.x + f.y * f.y);
    return half4(float4(m - f.xy * k, me.zw));
}
)";

const char* const kCheck = R"(
half4 main(float2 c) {
    float dir = step(size.x, c.x);
    float2 p = float2(c.x - size.x * dir, c.y);
    float2 v = held(p, dir);
    float2 q = p + v;
    float2 u = held(q, 1 - dir);
    float gap = dot(v + u, v + u);
    float room = 0.01 * (dot(v, v) + dot(u, u)) + slack;
    float seen = (1 - smoothstep(room, 4 * room, gap)) * inside(q) * (1 - smoothstep(fit, 3 * fit, apart(one(p, dir), two(q, dir))));
    float2 mine = one(p, dir);
    float change = 0;
    for (int i = 1; i < 9; i++) { change = max(change, apart(one(p + 2 * around(float(i)), dir), mine)); }
    return half4(float4(v, change < 0.02 ? -1 : step(0.5, seen), mine.x));
}
)";

const char* const kFill = R"(
uniform shader state;
uniform float reach;
uniform float tight;
half4 main(float2 c) {
    float4 me = float4(state.eval(c));
    if (me.z > 0.5) { return half4(me); }
    float dir = step(size.x, c.x);
    float2 p = float2(c.x - size.x * dir, c.y);
    float2 mine = one(p, dir);
    float3 sum = float3(0);
    float sure = 0;
    for (int i = 1; i < 9; i++) {
        float2 q = clamp(p + reach * around(float(i)), float2(0.5), size - 0.5);
        float4 n = float4(state.eval(float2(q.x + size.x * dir, q.y)));
        float w = exp(-tight * apart(one(q, dir), mine));
        sum += float3(n.xy, 1) * step(0.5, n.z) * w;
        sure += step(0.7, n.z) * w;
    }
    if (sum.z < 0.01) { return half4(me); }
    return half4(float4(sum.xy / sum.z, sure < 0.3 ? 0.6 : me.z < -0.5 ? 1 : 0.8, me.w));
}
)";

const char* const kPack = R"(
uniform shader state;
uniform shader cut;
uniform float2 size;
half4 main(float2 p) { return half4(half2(state.eval(p).xy), half2(state.eval(p + float2(size.x, 0)).xy)) * (1 - cut.eval(float2(0.5)).r); }
)";

const char* const kCells = R"(
uniform shader flow;
half4 main(float2 p) {
    float2 o = floor(p) * 4 + 0.5;
    float4 mean = float4(0);
    for (int y = 0; y < 4; y++) {
        for (int x = 0; x < 4; x++) { mean += float4(flow.eval(o + float2(float(x), float(y)))) / 16; }
    }
    float4 odd = mean;
    float2 far = float2(0);
    for (int y = 0; y < 4; y++) {
        for (int x = 0; x < 4; x++) {
            float4 v = float4(flow.eval(o + float2(float(x), float(y))));
            float2 d = float2(length(v.xy - mean.xy), length(v.zw - mean.zw));
            if (d.x > far.x) { far.x = d.x; odd.xy = v.xy; }
            if (d.y > far.y) { far.y = d.y; odd.zw = v.zw; }
        }
    }
    return half4(odd);
}
)";

const char* const kCover = R"(
uniform shader state;
uniform shader cells;
uniform shader flow;
half4 main(float2 p) {
    float2 o = floor(p) * 4 + 0.5;
    float3 sum = float3(0);
    for (int y = 0; y < 4; y++) {
        for (int x = 0; x < 4; x++) {
            for (int k = 0; k < 2; k++) {
                float dir = float(k);
                float2 q = min(o + float2(float(x), float(y)), size - 0.5);
                float3 back = float3(state.eval(q + float2(size.x * dir, 0)).xyz);
                float2 there = q + back.xy;
                if (back.z > 0.7 && back.z < 0.9 && inside(there) > 0.5) {
                    float3 front = float3(state.eval(there + float2(size.x * (1 - dir), 0)).xyz);
                    if (front.z > 0.9 && length(front.xy + back.xy) > 2 && apart(one(q, dir), two(there, dir)) > 0.1) { sum += float3(front.xy * (dir * 2 - 1), 1); }
                }
            }
        }
    }
    float2 here = float2(flow.eval(p * 4).rg);
    float far = 0;
    for (int y = -6; y <= 6; y++) {
        for (int x = -6; x <= 6; x++) {
            float4 c = float4(cells.eval(p + float2(float(x), float(y))));
            far = max(far, max(length(c.xy - here), length(c.zw + here)));
        }
    }
    return half4(float4(sum.xy / max(sum.z, 1), sum.z / 32, step(2, far)));
}
)";

const char* const kCarry = R"(
uniform shader cells;
uniform shader cover;
uniform shader flow;
uniform float2 size;
uniform float t;
half4 main(float2 p) {
    if (cover.eval(p).a < 0.5) { return half4(0); }
    float2 here = float2(flow.eval(p * 4).rg);
    float2 best = float2(0);
    float far = 2;
    for (int y = -6; y <= 6; y++) {
        for (int x = -6; x <= 6; x++) {
            float2 q = p + float2(float(x), float(y));
            float4 c = float4(cells.eval(q));
            float2 a = abs(q + t * c.xy / 4 - p);
            float2 b = abs(q + (1 - t) * c.zw / 4 - p);
            float held = step(0, q.x) * step(0, q.y) * step(q.x, size.x) * step(q.y, size.y);
            if (held * length(c.xy - here) > far && max(a.x, a.y) < 0.8) { far = length(c.xy - here); best = c.xy; }
            if (held * length(c.zw + here) > far && max(b.x, b.y) < 0.8) { far = length(c.zw + here); best = -c.zw; }
        }
    }
    if (far < 2.01) { return half4(0); }
    float near = 0.1 * far + 0.5;
    float mine = 0;
    float its = 0;
    for (int y = -6; y <= 6; y++) {
        for (int x = -6; x <= 6; x++) {
            float3 v = float3(cover.eval(p + float2(float(x), float(y))).xyz);
            mine += v.z * step(length(v.xy - here), near);
            its += v.z * step(length(v.xy - best), near);
        }
    }
    float known = step(0.5, max(mine, its)) * step(2 * min(mine, its), max(mine, its));
    return half4(float4(mine > its ? here : best, known, 1));
}
)";

const char* const kPlace = R"(
uniform shader grey;
uniform shader flow;
uniform shader cut;
uniform shader carry;
uniform float2 size;
uniform float t;
uniform float hidden;
uniform float plain;
uniform float prize;
uniform float tight;
float2 fwd(float2 x) { return float2(flow.eval(x).rg); }
float2 bwd(float2 x) { return -float2(flow.eval(x).ba); }
float inside(float2 q) { return step(0, q.x) * step(0, q.y) * step(q.x, size.x) * step(q.y, size.y); }
float2 fa(float2 q) { return float2(grey.eval(q).rb); }
float2 fb(float2 q) { return float2(grey.eval(q).ga); }
float apart(float2 x, float2 y) { float2 d = abs(x - y); return d.x + d.y; }
float close(float2 d, float room) { return 1 - smoothstep(room, 4 * room, dot(d, d)); }
void judge(float2 p, float2 v, float gift, inout float4 best, inout float low) {
    float2 a = p - t * v;
    float2 b = p + (1 - t) * v;
    float2 fv = fwd(a);
    float2 bv = bwd(b);
    float room = 0.01 * dot(v, v) + 0.5;
    float ia = inside(a);
    float ib = inside(b);
    float ka = close(fv - v, room) * ia;
    float kb = close(bv - v, room) * ib;
    float ta = mix(1.0, close(bwd(a + fv) - fv, 0.01 * dot(fv, fv) + 0.5), ia);
    float tb = mix(1.0, close(fwd(b - bv) - bv, 0.01 * dot(bv, bv) + 0.5), ib);
    float2 a0 = fa(a);
    float2 b0 = fb(b);
    float e = apart(a0, b0);
    float total = 1;
    for (int k = 0; k < 4; k++) {
        float2 o = float2(k == 0 || k == 2 ? -1 : 1, k < 2 ? -1 : 1);
        float2 x = fa(a + o);
        float2 y = fb(b + o);
        float w = exp(-tight * (apart(x, a0) + apart(y, b0))) * 0.9 + 0.1;
        e += w * apart(x, y);
        total += w;
    }
    e /= total;
    float known = ka * kb * min(e, 2 * hidden) + (1 - ka) * (1 - kb) * (e + 2 * hidden);
    float cost = known + ka * (1 - kb) * mix(hidden, prize, tb) + kb * (1 - ka) * mix(hidden, prize, ta) - gift * step(0.8, ka * kb) * step(e, 0.06);
    if (cost < low) {
        low = cost;
        cost = known + ka * (1 - kb) * mix(hidden, plain, tb) + kb * (1 - ka) * mix(hidden, plain, ta);
        float wa = (1 - t) * (ka + 0.001);
        float wb = t * (kb + 0.001);
        best = float4(v, wb / (wa + wb), cost);
    }
}
half4 main(float2 p) {
    if (cut.eval(float2(0.5)).r > 0.5) { return half4(0, 0, t < 0.5 ? -1 : 2, 0); }
    float low = 1e6;
    float4 best = float4(0);
    float4 front = float4(carry.eval(p / 4));
    for (int k = 0; k < 6; k++) {
        if (low < 0.02 && k > 3) { break; }
        if (k > 2 || front.z > 0.5) {
            float2 v = k < 3 ? front.xy : float2(0);
            if (k == 1) { v = fwd(p - t * v); }
            if (k == 2) { v = bwd(p + (1 - t) * v); }
            if (k == 4) {
                v = fwd(p - t * fwd(p));
                v = fwd(p - t * v);
            }
            if (k == 5) {
                v = bwd(p + (1 - t) * bwd(p));
                v = bwd(p + (1 - t) * v);
            }
            judge(p, v, k < 3 ? 0.064 : 0, best, low);
        }
    }
    return half4(best);
}
)";

const char* const kHeal = R"(
uniform shader place;
uniform float reach;
uniform float sure;
uniform float lost;
uniform float t;
uniform float lean;
half4 main(float2 p) {
    float4 me = float4(place.eval(p));
    float mine = 1 - smoothstep(sure, lost, me.w);
    if (mine > 0.99) { return half4(me); }
    float4 sum = me * 0.05;
    float total = 0.05;
    float side = me.z * 0.05;
    float sides = 0.05;
    for (int i = 1; i < 9; i++) {
        float4 n = float4(place.eval(p + reach * around(float(i))));
        float w = 1 - smoothstep(sure, lost, n.w) + 0.02;
        sum += n * w;
        total += w;
        w *= 1 + lean * abs(n.z - t);
        side += n.z * w;
        sides += w;
    }
    sum /= total;
    sum.z = side / sides;
    return half4(mix(sum, me, mine));
}
)";

const char* const kEdge = R"(
uniform shader place;
uniform float d;
half4 main(float2 p) {
    float4 me = float4(place.eval(p));
    float2 far = float2(0);
    for (int i = 1; i < 9; i++) {
        float4 n = float4(place.eval(p + around(float(i))));
        far = max(far, float2(length(n.xy - me.xy) * d, abs(n.z - me.z)));
    }
    return half4(float4(me.xyz, far.x > 4 || far.y > 0.2 ? 1 : 0));
}
)";

const char* const kCompose = R"(
uniform shader cells;
uniform shader place;
uniform float t;
uniform float d;
uniform float tight;
uniform float veil;
uniform float alike;
float lean(float z, float gap) { return abs(z - 0.5) > 1 ? step(0.5, z) : mix(t, clamp(z, 0.0, 1.0), smoothstep(alike, 3 * alike, gap)); }
half4 main(float2 p) {
    float2 g = p / d;
    float2 c = floor(g) + 0.5;
    if (cells.eval(c).a > 0.5) {
        float2 f = g - c;
        float2 near = 0.75 - f * f;
        float2 less = 0.5 * (0.5 - f) * (0.5 - f);
        float2 more = 0.5 * (0.5 + f) * (0.5 + f);
        float total = 0;
        float4 made = float4(0);
        for (int y = -1; y <= 1; y++) {
            for (int x = -1; x <= 1; x++) {
                float4 s = float4(cells.eval(c + float2(float(x), float(y))));
                float2 v = s.xy * d;
                half4 ca = a.eval(p - t * v);
                half4 cb = b.eval(p + (1 - t) * v);
                float3 e = abs(float3(ca.rgb) - float3(cb.rgb));
                float gap = e.r + e.g + e.b;
                float both = clamp(1 - abs(s.z - t) / max(max(t, 1 - t), 0.01), 0.0, 1.0);
                float share = (x < 0 ? less.x : x > 0 ? more.x : near.x) * (y < 0 ? less.y : y > 0 ? more.y : near.y);
                share *= exp(-tight * mix(veil, gap, both)) + 1e-4;
                made += float4(mix(ca, cb, half(lean(s.z, gap)))) * share;
                total += share;
            }
        }
        return half4(made / total);
    }
    float4 sum = float4(place.eval(g));
    float2 v = sum.xy * d;
    float2 pa = p - t * v;
    float2 pb = p + (1 - t) * v;
    half4 ca;
    half4 cb;
    if (dot(v, v) < 0.0025) {
        ca = a.eval(p);
        cb = b.eval(p);
    } else {
        ca = sharpa(pa);
        cb = sharpb(pb);
    }
    float3 gap = abs(float3(ca.rgb) - float3(cb.rgb));
    return mix(ca, cb, half(lean(sum.z, gap.r + gap.g + gap.b)));
}
)";

struct MotionEffects {
    sk_sp<SkRuntimeEffect> look, search, lost, pick, cut, terms, relax, check, fill, pack, cells, cover, carry, place, heal, edge, compose;
    bool ok() const { return look && search && lost && pick && cut && terms && relax && check && fill && pack && cells && cover && carry && place && heal && edge && compose; }
};

const MotionEffects& MotionShaders() {
    static const MotionEffects effects = [] {
        const std::string pair = kPair, held = kHeld, around = kAround;
        MotionEffects m;
        m.look = Compile(kLook);
        m.search = Compile(pair + around + kSearch);
        m.lost = Compile(pair + around + kLost);
        m.pick = Compile(pair + held + around + kPick);
        m.cut = Compile(pair + around + kCut);
        m.terms = Compile(pair + held + "uniform float doubt;\n" + kTerms);
        m.relax = Compile(kRelax);
        m.check = Compile(pair + held + around + "uniform float slack;\nuniform float fit;\n" + kCheck);
        m.fill = Compile(pair + around + kFill);
        m.pack = Compile(kPack);
        m.cells = Compile(kCells);
        m.cover = Compile(pair + kCover);
        m.carry = Compile(kCarry);
        m.place = Compile(kPlace);
        m.heal = Compile(around + kHeal);
        m.edge = Compile(around + kEdge);
        m.compose = Compile("uniform shader a;\nuniform shader b;\n" + Named(kSharp, "a") + Named(kSharp, "b") + kCompose);
        return m;
    }();
    return effects;
}

sk_sp<SkShader> Sample(const sk_sp<SkImage>& image, SkFilterMode filter = SkFilterMode::kLinear) {
    return image->makeShader(SkTileMode::kClamp, SkTileMode::kClamp, SkSamplingOptions(filter));
}

double Since(Clock::time_point start) { return std::chrono::duration<double, std::milli>(Clock::now() - start).count(); }

class Gpu {
public:
    explicit Gpu(const GpuContext& context) : fContext(context) {}

    sk_sp<SkSurface> field(int w, int h) {
        return this->surface(SkImageInfo::Make(w, h, kRGBA_F16_SkColorType, kPremul_SkAlphaType, nullptr));
    }

    sk_sp<SkSurface> picture(int w, int h) {
        return this->surface(SkImageInfo::Make(w, h, kRGBA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB()));
    }

    sk_sp<SkImage> draw(const sk_sp<SkSurface>& target, const SkRuntimeShaderBuilder& builder) {
        if (!target || fFailed) { fFailed = true; return nullptr; }
        SkPaint paint;
        paint.setShader(builder.makeShader());
        paint.setBlendMode(SkBlendMode::kSrc);
        target->getCanvas()->drawPaint(paint);
        fPasses++;
        return this->image(target);
    }

    sk_sp<SkImage> image(const sk_sp<SkSurface>& target) const {
#ifdef AM_DESKTOP
        return target->makeImageSnapshot();
#else
        return fContext.ganesh ? target->makeImageSnapshot() : SkSurfaces::AsImage(target);
#endif
    }

    bool submit(bool wait = true) {
        if (fFailed) return false;
        if (fContext.ganesh) {
            fContext.ganesh->flushAndSubmit(wait ? GrSyncCpu::kYes : GrSyncCpu::kNo);
            fFailed = fContext.ganesh->abandoned();
            return !fFailed;
        }
#ifdef AM_DESKTOP
        return true;
#else
        auto recording = fContext.recorder->snap();
        if (!recording || !fContext.graphite->insertRecording({recording.get()}) ||
            !fContext.graphite->submit(wait ? skgpu::graphite::SyncToCpu::kYes : skgpu::graphite::SyncToCpu::kNo)) {
            fFailed = true;
        }
        return !fFailed;
#endif
    }

    bool failed() const { return fFailed; }
    int passes() const { return fPasses; }

private:
    sk_sp<SkSurface> surface(const SkImageInfo& info) {
#ifdef AM_DESKTOP
        return fContext.ganesh ? SkSurfaces::RenderTarget(fContext.ganesh, skgpu::Budgeted::kYes, info) : SkSurfaces::Raster(info);
#else
        return fContext.ganesh ? SkSurfaces::RenderTarget(fContext.ganesh, skgpu::Budgeted::kYes, info)
                               : SkSurfaces::RenderTarget(fContext.recorder, info);
#endif
    }

    GpuContext fContext;
    bool fFailed = false;
    int fPasses = 0;
};

std::vector<sk_sp<SkImage>> Pyramid(Gpu& gpu, const Effects& fx, const sk_sp<SkImage>& a, const sk_sp<SkImage>& b,
                                    int divisor, int levels) {
    int w = (a->width() + divisor - 1) / divisor, h = (a->height() + divisor - 1) / divisor;
    SkRuntimeShaderBuilder grey(fx.grey);
    grey.child("a") = Sample(a);
    grey.child("b") = Sample(b);
    grey.uniform("d") = (float)divisor;
    std::vector<sk_sp<SkImage>> pyramid{gpu.draw(gpu.field(w, h), grey)};
    while ((int)pyramid.size() < levels && std::min(w, h) >= 32 && pyramid.back()) {
        w = (w + 1) / 2;
        h = (h + 1) / 2;
        SkRuntimeShaderBuilder down(fx.down);
        down.child("src") = Sample(pyramid.back());
        pyramid.push_back(gpu.draw(gpu.field(w, h), down));
    }
    return pyramid;
}

int FusedIndex(int remaining, int most) {
    for (int i = 2; i > 0; i--) {
        if (kFused[i] <= std::min(remaining, most)) return i;
    }
    return 0;
}

}

sk_sp<SkImage> EstimateFlow(const GpuContext& context, const sk_sp<SkImage>& a,
                            const sk_sp<SkImage>& b, const InterpolationParams& params, FlowStats* stats) {
    const Effects& fx = Shaders();
    if (!fx.ok() || !a || !b) return nullptr;
    if (context.ganesh) context.ganesh->flushAndSubmit(GrSyncCpu::kYes);
#ifndef AM_DESKTOP
    else context.graphite->submit(skgpu::graphite::SyncToCpu::kYes);
#endif
    const auto start = Clock::now();
    Gpu gpu(context);
    const auto pyramid = Pyramid(gpu, fx, a, b, std::max(params.divisor, 1), std::max(params.levels, 1));
    sk_sp<SkImage> flow;
    for (int level = (int)pyramid.size() - 1; level >= 0 && !gpu.failed() && pyramid[level]; level--) {
        const sk_sp<SkImage>& grey = pyramid[level];
        const int w = grey->width(), h = grey->height();
        const SkV2 size{(float)w, (float)h};
        sk_sp<SkSurface> terms = gpu.field(2 * w, h), ping = gpu.field(w, h), pong = gpu.field(w, h);
        float scale = flow ? 0.5f : 1.0f, gain = flow ? 2.0f : 0.0f;
        sk_sp<SkImage> current = flow ? flow : grey;
        const int iterations = std::clamp(params.iterations << level, 1, 64);
        for (int warp = 0; warp < std::max(params.warps, 1) && current; warp++) {
            SkRuntimeShaderBuilder d(fx.derivatives);
            d.child("pyramid") = Sample(grey);
            d.child("flow") = Sample(current);
            d.uniform("scale") = scale;
            d.uniform("gain") = gain;
            d.uniform("size") = size;
            const sk_sp<SkImage> derivatives = gpu.draw(terms, d);
            for (int done = 0; done < iterations && derivatives && current;) {
                const int fused = FusedIndex(iterations - done, params.fuse);
                SkRuntimeShaderBuilder j(fx.jacobi[fused]);
                j.child("flow") = Sample(current, scale == 1.0f ? SkFilterMode::kNearest : SkFilterMode::kLinear);
                j.child("terms") = Sample(derivatives, SkFilterMode::kNearest);
                j.uniform("scale") = scale;
                j.uniform("gain") = gain;
                j.uniform("alpha2") = params.alpha * params.alpha;
                j.uniform("size") = size;
                current = gpu.draw(ping, j);
                std::swap(ping, pong);
                scale = 1.0f;
                gain = 1.0f;
                done += kFused[fused];
            }
        }
        flow = current;
    }
    const bool ok = gpu.submit() && flow;
    if (stats) *stats = {gpu.passes(), (int)pyramid.size(), Since(start)};
    if (!ok) LOGE("flow estimation failed");
    return ok ? flow : nullptr;
}

sk_sp<SkImage> SynthesizeFrame(const GpuContext& context, const sk_sp<SkImage>& a,
                               const sk_sp<SkImage>& b, const sk_sp<SkImage>& flow, float t, int divisor, double* ms,
                               const sk_sp<SkImage>& before, const sk_sp<SkImage>& after) {
    static const sk_sp<SkRuntimeEffect> soft = Compile(kSoft);
    const Effects& fx = Shaders();
    if (!fx.ok() || !a || !b) return nullptr;
    const bool four = !flow && before && after;
    if (four && !soft) return nullptr;
    const auto start = Clock::now();
    Gpu gpu(context);
    SkRuntimeShaderBuilder builder(four ? soft : flow ? fx.warp : fx.blend);
    builder.child("a") = Sample(a);
    builder.child("b") = Sample(b);
    if (four) {
        const float u = 1 - t;
        builder.child("p") = Sample(before);
        builder.child("n") = Sample(after);
        builder.uniform("w") = SkV4{u * u * u / 6, (3 * t * t * t - 6 * t * t + 4) / 6, (-3 * t * t * t + 3 * t * t + 3 * t + 1) / 6, t * t * t / 6};
    } else {
        builder.uniform("t") = t;
    }
    if (flow) {
        builder.child("flow") = Sample(flow);
        builder.uniform("d") = (float)std::max(divisor, 1);
        builder.uniform("size") = SkV2{(float)a->width(), (float)a->height()};
    }
    sk_sp<SkImage> out = gpu.draw(gpu.picture(a->width(), a->height()), builder);
    if (!gpu.submit() || !out) {
        LOGE("frame synthesis failed");
        return nullptr;
    }
    if (ms) *ms = Since(start);
    return out;
}

sk_sp<SkImage> MotionBlur(const GpuContext& context, const sk_sp<SkImage>& image,
                          const sk_sp<SkImage>& flow, float t, float length, int divisor) {
    static const sk_sp<SkRuntimeEffect> blur = Compile(kMotionBlur);
    if (!blur || !image || !flow) return nullptr;
    Gpu gpu(context);
    SkRuntimeShaderBuilder builder(blur);
    builder.child("image") = Sample(image);
    builder.child("flow") = Sample(flow);
    builder.uniform("t") = t;
    builder.uniform("k") = length;
    builder.uniform("d") = (float)std::max(divisor, 1);
    builder.uniform("size") = SkV2{(float)image->width(), (float)image->height()};
    sk_sp<SkImage> out = gpu.draw(gpu.picture(image->width(), image->height()), builder);
    if (!gpu.submit() || !out) {
        LOGE("motion blur failed");
        return nullptr;
    }
    return out;
}

sk_sp<SkImage> MoshStep(const GpuContext& context, const sk_sp<SkImage>& state,
                        const sk_sp<SkImage>& prior, const sk_sp<SkImage>& frame, const sk_sp<SkImage>& flow, const MoshParams& params,
                        float salt, sk_sp<SkImage>* motion) {
    static const sk_sp<SkRuntimeEffect> moshMotion = Compile(kMoshMotion), moshImage = Compile(kMoshImage);
    if (!moshMotion || !moshImage || !state || !frame) return nullptr;
    const int divisor = std::max(params.flow.divisor, 1);
    const int fw = flow ? flow->width() : (frame->width() + divisor - 1) / divisor;
    const int fh = flow ? flow->height() : (frame->height() + divisor - 1) / divisor;
    const sk_sp<SkShader> none = SkShaders::Color(SK_ColorTRANSPARENT);
    Gpu gpu(context);
    SkRuntimeShaderBuilder field(moshMotion);
    field.child("flow") = flow ? Sample(flow) : none;
    field.child("prior") = prior ? Sample(prior, SkFilterMode::kNearest) : none;
    field.uniform("intensity") = params.intensity;
    field.uniform("bloom") = params.bloom;
    field.uniform("glitch") = params.glitch;
    field.uniform("cell") = std::max(params.block / divisor, 1.0f);
    field.uniform("salt") = salt;
    sk_sp<SkImage> moved = gpu.draw(gpu.field(fw, fh), field);
    SkRuntimeShaderBuilder image(moshImage);
    image.child("state") = Sample(state);
    image.child("frame") = Sample(frame);
    image.child("motion") = moved ? Sample(moved, params.block >= 2 * divisor ? SkFilterMode::kNearest : SkFilterMode::kLinear) : none;
    image.uniform("d") = (float)divisor;
    image.uniform("decay") = std::clamp(params.decay, 0.0f, 1.0f);
    sk_sp<SkImage> out = gpu.draw(gpu.picture(state->width(), state->height()), image);
    if (!gpu.submit() || !out || !moved) {
        LOGE("datamosh step failed");
        return nullptr;
    }
    *motion = moved;
    return out;
}

bool FindMotion(const GpuContext& context, const sk_sp<SkImage>& a, const sk_sp<SkImage>& b, Motion* motion, FlowStats* stats) {
    const MotionEffects& fx = MotionShaders();
    if (!fx.ok() || !Shaders().ok() || !a || !b) return false;
    const auto start = Clock::now();
    Gpu gpu(context);
    const int low = std::min(a->width(), a->height());
    const int divisor = low >= 1300 ? (low + 135) / 270 : low >= 1000 ? 4 : low >= 700 ? 3 : low >= 200 ? 2 : 1;
    int w = (a->width() + divisor - 1) / divisor, h = (a->height() + divisor - 1) / divisor;
    SkRuntimeShaderBuilder look(fx.look);
    look.child("a") = Sample(a);
    look.child("b") = Sample(b);
    look.uniform("d") = (float)divisor;
    std::vector<sk_sp<SkImage>> pyramid{gpu.draw(gpu.field(w, h), look)};
    while (std::max(w, h) > 70 && std::min(w, h) >= 8 && pyramid.back()) {
        w = (w + 1) / 2;
        h = (h + 1) / 2;
        SkRuntimeShaderBuilder down(Shaders().down);
        down.child("src") = Sample(pyramid.back());
        pyramid.push_back(gpu.draw(gpu.field(w, h), down));
    }
    const float tight = 7.5f, cap = 0.48f;
    sk_sp<SkImage> state, cut;
    SkV2 from{};
    const auto step = [&](const sk_sp<SkRuntimeEffect>& effect, const std::function<void(SkRuntimeShaderBuilder&)>& set) {
        SkRuntimeShaderBuilder s(effect);
        s.uniform("size") = SkV2{(float)w, (float)h};
        set(s);
        if (state) s.child("state") = Sample(state, effect == fx.check ? SkFilterMode::kLinear : SkFilterMode::kNearest);
        state = gpu.draw(gpu.field(2 * w, h), s);
    };
    for (int level = (int)pyramid.size() - 1; level >= 0 && !gpu.failed(); level--) {
        w = pyramid[level]->width();
        h = pyramid[level]->height();
        bool fresh = false;
        if (!state) {
            step(fx.search, [&](SkRuntimeShaderBuilder& s) {
                s.child("grey") = Sample(pyramid[level]);
                s.uniform("tight") = tight;
                s.uniform("cap") = cap;
                s.uniform("calm") = 0.0032f;
            });
            fresh = true;
        }
        const int rounds = level == 0 ? 1 : 5;
        for (int round = 0; round < rounds && state; round++) {
            const bool grow = round == 0 && !fresh;
            step(fx.pick, [&](SkRuntimeShaderBuilder& s) {
                s.child("grey") = Sample(pyramid[level]);
                s.uniform("from") = grow ? from : SkV2{(float)w, (float)h};
                s.uniform("scale") = grow ? 0.5f : 1.0f;
                s.uniform("gain") = grow ? 2.0f : 1.0f;
                s.uniform("tight") = tight;
                s.uniform("cap") = cap;
                s.uniform("bind") = 0.01f;
                s.uniform("loose") = 2.0f;
                s.uniform("reach") = grow ? 2.0f : round % 2 ? 1.0f : 3.0f;
            });
            if (round == 1 && level >= 1 && level + 2 <= (int)pyramid.size() && state) step(fx.lost, [&](SkRuntimeShaderBuilder& s) {
                s.child("grey") = Sample(pyramid[level]);
                s.uniform("tight") = tight;
                s.uniform("cap") = cap;
                s.uniform("calm") = 0.0032f;
                s.uniform("lost") = 0.192f;
            });
        }
        from = {(float)w, (float)h};
        if (fresh && state) {
            SkRuntimeShaderBuilder s(fx.cut);
            s.child("grey") = Sample(pyramid[level], SkFilterMode::kNearest);
            s.child("state") = Sample(state, SkFilterMode::kNearest);
            s.uniform("size") = from;
            cut = gpu.draw(gpu.field(1, 1), s);
        }
    }
    const auto same = [&](SkRuntimeShaderBuilder& s) {
        s.child("grey") = Sample(pyramid[0]);
        s.uniform("from") = from;
        s.uniform("scale") = 1.0f;
        s.uniform("gain") = 1.0f;
    };
    if (state) {
        const sk_sp<SkImage> found = state;
        step(fx.terms, [&](SkRuntimeShaderBuilder& s) {
            same(s);
            s.uniform("doubt") = 100.0f;
        });
        const sk_sp<SkImage> terms = state;
        state = found;
        for (int k = 0; k < 6 && terms && state; k++) step(fx.relax, [&](SkRuntimeShaderBuilder& s) {
            s.child("terms") = Sample(terms, SkFilterMode::kNearest);
            s.uniform("alpha2") = 0.01f;
            s.uniform("tight") = 12.0f;
            s.uniform("keep") = 0.625f;
        });
    }
    if (state) step(fx.check, [&](SkRuntimeShaderBuilder& s) {
        same(s);
        s.uniform("slack") = 0.5f;
        s.uniform("fit") = 0.128f;
    });
    for (int k = 0; k < 6 && state; k++) step(fx.fill, [&](SkRuntimeShaderBuilder& s) {
        s.child("grey") = Sample(pyramid[0], SkFilterMode::kNearest);
        s.uniform("reach") = (float)(1 << k);
        s.uniform("tight") = 12.0f;
    });
    if (!state || !cut) return false;
    SkRuntimeShaderBuilder pack(fx.pack);
    pack.child("state") = Sample(state, SkFilterMode::kNearest);
    pack.child("cut") = Sample(cut, SkFilterMode::kNearest);
    pack.uniform("size") = from;
    motion->flow = gpu.draw(gpu.field(w, h), pack);
    motion->look = pyramid[0];
    motion->cut = cut;
    motion->divisor = divisor;
    if (motion->flow) {
        SkRuntimeShaderBuilder cells(fx.cells);
        cells.child("flow") = Sample(motion->flow, SkFilterMode::kNearest);
        motion->cells = gpu.draw(gpu.field((w + 3) / 4, (h + 3) / 4), cells);
        SkRuntimeShaderBuilder cover(fx.cover);
        cover.child("grey") = Sample(pyramid[0]);
        cover.child("state") = Sample(state, SkFilterMode::kNearest);
        cover.child("cells") = Sample(motion->cells, SkFilterMode::kNearest);
        cover.child("flow") = Sample(motion->flow, SkFilterMode::kNearest);
        cover.uniform("size") = from;
        motion->cover = gpu.draw(gpu.field((w + 3) / 4, (h + 3) / 4), cover);
    }
    const bool ok = gpu.submit(false) && motion->cells && motion->cover;
    if (stats) *stats = {gpu.passes(), (int)pyramid.size(), Since(start)};
    if (!ok) LOGE("motion search failed");
    return ok;
}

sk_sp<SkImage> MoveFrame(const GpuContext& context, const sk_sp<SkImage>& a, const sk_sp<SkImage>& b, const Motion& motion, float t, double* ms) {
    const MotionEffects& fx = MotionShaders();
    if (!fx.ok() || !a || !b || !motion.flow || !motion.look || !motion.cut || !motion.cells || !motion.cover) return nullptr;
    const auto start = Clock::now();
    Gpu gpu(context);
    const int w = motion.flow->width(), h = motion.flow->height();
    SkRuntimeShaderBuilder r(fx.carry);
    r.child("cells") = Sample(motion.cells, SkFilterMode::kNearest);
    r.child("cover") = Sample(motion.cover, SkFilterMode::kNearest);
    r.child("flow") = Sample(motion.flow, SkFilterMode::kNearest);
    r.uniform("size") = SkV2{(float)motion.cells->width(), (float)motion.cells->height()};
    r.uniform("t") = t;
    const sk_sp<SkImage> carry = gpu.draw(gpu.field(motion.cells->width(), motion.cells->height()), r);
    if (!carry) return nullptr;
    SkRuntimeShaderBuilder p(fx.place);
    p.child("carry") = Sample(carry, SkFilterMode::kNearest);
    p.child("grey") = Sample(motion.look);
    p.child("flow") = Sample(motion.flow);
    p.child("cut") = Sample(motion.cut, SkFilterMode::kNearest);
    p.uniform("size") = SkV2{(float)w, (float)h};
    p.uniform("t") = t;
    p.uniform("hidden") = 0.1f;
    p.uniform("plain") = 0.06f;
    p.uniform("prize") = 0.256f;
    p.uniform("tight") = 6.0f;
    sk_sp<SkImage> place = gpu.draw(gpu.field(w, h), p);
    for (int k = 0; k < 5 && place; k++) {
        SkRuntimeShaderBuilder s(fx.heal);
        s.child("place") = Sample(place, SkFilterMode::kNearest);
        s.uniform("reach") = (float)(1 << k);
        s.uniform("sure") = 0.036f;
        s.uniform("lost") = 0.07f;
        s.uniform("t") = t;
        s.uniform("lean") = 20.0f;
        place = gpu.draw(gpu.field(w, h), s);
    }
    if (!place) return nullptr;
    SkRuntimeShaderBuilder e(fx.edge);
    e.child("place") = Sample(place, SkFilterMode::kNearest);
    e.uniform("d") = (float)motion.divisor;
    const sk_sp<SkImage> cells = gpu.draw(gpu.field(w, h), e);
    if (!cells) return nullptr;
    SkRuntimeShaderBuilder c(fx.compose);
    c.child("a") = Sample(a);
    c.child("b") = Sample(b);
    c.child("cells") = Sample(cells, SkFilterMode::kNearest);
    c.child("place") = Sample(cells);
    c.uniform("t") = t;
    c.uniform("d") = (float)motion.divisor;
    c.uniform("tight") = 8.0f;
    c.uniform("veil") = 0.128f;
    c.uniform("alike") = 0.0625f;
    sk_sp<SkImage> out = gpu.draw(gpu.picture(a->width(), a->height()), c);
    if (!gpu.submit(false) || !out) {
        LOGE("moving a frame failed");
        return nullptr;
    }
    if (ms) *ms = Since(start);
    return out;
}

int MotionWorks(const GpuContext& context, const std::function<bool(const sk_sp<SkImage>&, std::vector<uint8_t>*)>& read) {
    if (!context.ganesh && !context.graphite) return 0;
    constexpr int Size = 160, Box = 40, Top = 60, Left = 40, Way = 24;
    const auto shot = [&](int left) -> sk_sp<SkImage> {
        Gpu gpu(context);
        const sk_sp<SkSurface> target = gpu.picture(Size, Size);
        if (!target) return nullptr;
        SkCanvas* canvas = target->getCanvas();
        SkPaint paint;
        for (int i = 0; i < 64; i++) {
            paint.setColor(SkColorSetRGB(20 + i * 7 % 30, 30 + i * 13 % 30, 50 + i * 5 % 30));
            canvas->drawRect(SkRect::MakeXYWH(i % 8 * 20, i / 8 * 20, 20, 20), paint);
        }
        for (int i = 0; i < 5; i++) {
            paint.setColor(i % 2 ? SkColorSetRGB(200, 200, 200) : SK_ColorWHITE);
            canvas->drawRect(SkRect::MakeXYWH(left + i * 8, Top, 8, Box), paint);
        }
        return gpu.image(target);
    };
    const sk_sp<SkImage> first = shot(Left), second = shot(Left + Way);
    Motion motion;
    if (!first || !second || !FindMotion(context, first, second, &motion, nullptr)) return -1;
    const sk_sp<SkImage> made = MoveFrame(context, first, second, motion, 0.5f, nullptr);
    std::vector<uint8_t> rgba;
    if (!made || !read(made, &rgba) || rgba.size() < Size * Size * 4) return -1;
    int wrong = 0;
    for (int y = Top + 6; y < Top + Box - 6; y++) {
        for (int x = 8; x < Size - 8; x++) {
            const int in = x - Left - Way / 2, light = rgba[(y * Size + x) * 4 + 1];
            wrong += in > 3 && in < Box - 4 ? light < 150 : (in < -4 || in > Box + 3) && light > 110;
        }
    }
    return wrong < 40;
}

}
