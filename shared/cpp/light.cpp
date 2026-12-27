#include "light.h"

#include "include/core/SkPoint.h"
#include "include/core/SkM44.h"
#include "include/effects/SkImageFilters.h"
#include "include/effects/SkRuntimeEffect.h"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <string_view>
#include <vector>

namespace am::light {

const char* const kId = "absent.lightshadow";

namespace {

const char* const kReduce = R"(
uniform shader image;
uniform float scale;
half4 main(float2 p) {
    float2 c = p * scale;
    float o = 0.25 * scale;
    half a = image.eval(c + float2(-o, -o)).a + image.eval(c + float2(o, -o)).a + image.eval(c + float2(-o, o)).a + image.eval(c + float2(o, o)).a;
    return half4(0.0, 0.0, 0.0, a * 0.25);
}
)";

const char* const kColumns = R"(
uniform shader image;
uniform shader fine;
uniform float4 field;
uniform float lift;
bool there(float x, float y) { return image.eval(float2(x, y)).a > 0.5 && fine.eval(float2(x, y - lift)).a > 0.22; }
bool filled(float x, float y) { return there(x - 0.25 * field.z / 192.0, y) || there(x + 0.25 * field.z / 192.0, y); }
half4 main(float2 p) {
    float x = field.x + field.z * (floor(p.x * 0.5) + 0.5) / 192.0;
    float stride = field.w / 128.0;
    float hit = 0.0;
    float found = 0.0;
    for (int i = 0; i < 128; i++) {
        hit = field.y + field.w - (float(i) + 0.5) * stride;
        if (filled(x, hit)) {
            found = 1.0;
            break;
        }
    }
    if (found < 0.5) return half4(0.0, 0.0, 0.0, 1.0);
    float low = hit + stride;
    for (int i = 0; i < 5; i++) {
        float y = 0.5 * (hit + low);
        if (filled(x, y)) hit = y;
        else low = y;
    }
    float4 xs = x + float4(-0.375, -0.125, 0.125, 0.375) * field.z / 192.0;
    float y = hit - lift;
    float cover = 0.25 * float(image.eval(float2(xs.x, y)).a + image.eval(float2(xs.y, y)).a + image.eval(float2(xs.z, y)).a + image.eval(float2(xs.w, y)).a);
    float v = clamp((0.5 * (hit + low) - field.y) / field.w, 0.0, 1.0) * 255.0;
    return half4(half(floor(v) / 255.0), half(fract(v)), half(0.52 + 0.48 * cover * cover), 1.0);
}
)";

const char* const kLowest = R"(
uniform shader image;
uniform float4 field;
uniform float reach;
float2 column(int i) {
    float3 g = floor(float3(image.eval(float2(float(i) * 2.0 + 1.0, 1.0)).rgb) * 255.0 + 0.5);
    return float2(g.r + g.g / 255.0, max(g.b / 122.4 - 1.0833, 0.0));
}
half4 main(float2 p) {
    float best = -1.0;
    for (int i = 0; i < 192; i++) {
        float2 c = column(i);
        if (c.y > 0.0) best = max(best, c.x);
    }
    if (best < 0.0) return half4(0.0, 0.0, 0.0, 1.0);
    float sum = 0.0;
    float weight = 0.0;
    for (int i = 0; i < 192; i++) {
        float2 c = column(i);
        float w = c.y * exp((c.x - best) / 255.0 * field.w / reach);
        sum += w * (c.x - best);
        weight += w;
    }
    float v = clamp(best + sum / max(weight, 0.0001), 0.0, 255.0);
    return half4(half(floor(v) / 255.0), half(fract(v)), 1.0, 1.0);
}
)";

const char* const kFeet = R"(
uniform shader image;
uniform shader lowest;
uniform float4 field;
uniform float2 reach;
uniform float4 lamp;
float height(half3 c) {
    float3 g = floor(float3(c) * 255.0 + 0.5);
    return g.b > 127.0 ? field.w * (g.r + g.g / 255.0) / 255.0 : -1e6;
}
float column(float i) { return i < 0.0 || i > 191.0 ? -1e6 : height(image.eval(float2(i * 2.0 + 1.0, 1.0)).rgb); }
float cover(float i) { return max(float(image.eval(float2(i * 2.0 + 1.0, 1.0)).b) / 0.48 - 1.0833, 0.001); }
half4 main(float2 p) {
    float level = height(lowest.eval(float2(4.0, 2.0)).rgb);
    if (level < 0.0) return half4(0.0, 0.0, 0.0, 1.0);
    float limit = level - reach.x;
    float own = floor(p.x * 0.5);
    float at = -1.0;
    for (int i = 0; i < 192; i++) {
        if (column(own - float(i)) > limit) {
            at = own - float(i);
            break;
        }
        if (column(own + float(i)) > limit) {
            at = own + float(i);
            break;
        }
    }
    if (at < 0.0) return half4(0.0, 0.0, 0.0, 1.0);
    float mean = 0.0;
    float nearest = at;
    float left = at;
    float right = at;
    for (int k = 0; k < 3; k++) {
        float last = column(at);
        for (int i = 0; i < 192; i++) {
            float before = column(at - 1.0);
            float after = column(at + 1.0);
            if (max(before, after) < last + 0.3 * reach.y) break;
            at += before > after ? -1.0 : 1.0;
            last = max(before, after);
        }
        left = at - 1.0;
        for (int i = 0; i < 192; i++) {
            float c = column(left);
            if (c < limit || abs(c - last) > reach.y) break;
            last = c;
            left -= 1.0;
        }
        float before = column(left) - last;
        last = column(at);
        right = at + 1.0;
        for (int i = 0; i < 192; i++) {
            float c = column(right);
            if (c < limit || abs(c - last) > reach.y) break;
            last = c;
            right += 1.0;
        }
        float after = column(right) - last;
        float2 first = float2(0.0);
        float2 second = float2(0.0);
        for (int i = 1; i < 192; i++) {
            float c = left + float(i);
            if (c >= right) break;
            float2 rise = float2(level - column(c), 1.0) * cover(c);
            first += rise * exp(lamp.w * (left - c));
            second += rise * exp(lamp.w * (c - right));
        }
        first.x /= first.y;
        second.x /= second.y;
        mean = lamp.y > 0.5 ? max(first.x, second.x) : mix(first.x, second.x, clamp((0.5 * (left + right) - lamp.x) / (right - left) + 0.5, 0.0, 1.0));
        if (right - left > lamp.z || max(before, after) < 0.0) break;
        at = before > after ? left : right;
    }
    float x = p.x * 0.5 - 0.5;
    nearest = clamp(nearest, left + 1.0, right - 1.0);
    float away = abs(x - nearest);
    float edge = column(nearest);
    float beside = clamp(nearest + (x > nearest ? 1.0 : -1.0), left + 1.0, right - 1.0);
    edge = mix(edge, column(beside), min(away, 1.0));
    float rise = clamp(mean / reach.x, 0.0, 1.0);
    float stands = 1.0 - smoothstep(0.7, 1.0, rise);
    away = max(away - 0.5, 0.0) * lamp.w * 3.0;
    return half4(half(rise * stands), half(stands * exp(-away * away)), half(clamp((level - edge) / reach.x, 0.0, 1.0)), 1.0);
}
)";

const char* const kSteps = R"(
uniform shader image;
uniform shader lowest;
uniform shader edges;
float cover(int i) { return max(float(edges.eval(float2(float(i) * 2.0 + 1.0, 1.0)).b) / 0.48 - 1.0833, 0.001); }
half4 main(float2 p) {
    if (p.x < 4.0) return lowest.eval(float2(4.0, 2.0));
    float sum = 0.0;
    float count = 0.0;
    float most = 0.0;
    for (int i = 0; i < 192; i++) {
        half4 c = image.eval(float2(float(i) * 2.0 + 1.0, 1.0));
        if (c.g < 0.9) continue;
        float w = cover(i);
        sum += w * float(c.r);
        count += w;
        most = max(most, float(c.r));
    }
    if (p.x < 8.0) return half4(half(sum / max(count, 0.001)), half(most), 0.0, 1.0);
    float4 steps = float4(0.0, 1.0, 2.0, 3.0) / 3.0 * most;
    for (int k = 0; k < 3; k++) {
        float4 total = float4(0.0);
        float4 many = float4(0.0);
        for (int i = 0; i < 192; i++) {
            half4 c = image.eval(float2(float(i) * 2.0 + 1.0, 1.0));
            if (c.g < 0.9) continue;
            float4 d = abs(steps - float(c.r));
            float4 mine = step(d, float4(min(min(d.x, d.y), min(d.z, d.w)) + 0.0001)) * cover(i);
            total += mine * float(c.r);
            many += mine;
        }
        steps = mix(float4(steps.x), total / max(many, float4(0.001)), step(float4(0.0005), many));
    }
    return p.x < 12.0 ? half4(half3(steps.xyz), 1.0) : half4(half(steps.w), 0.0, 0.0, 1.0);
}
)";

const char* const kShade = R"(
uniform shader sharp;
uniform shader fine;
uniform shader soft;
uniform shader middle;
uniform shader wide;
uniform shader feet;
uniform shader steps;
uniform float2 scale;
uniform float4 lamp;
uniform float4 room;
uniform float4 look;
uniform float4 spreads;
uniform float3 texels;
uniform float4 field;
uniform float4 level;
uniform float4 contact;
float solid(float2 at, float spread) {
    float2 q = at / scale.x;
    float v = spread * spread;
    if (v < spreads.y) {
        float b = float(fine.eval(q).a);
        if (v >= spreads.x) return mix(b, float(soft.eval(at / texels.x).a), (v - spreads.x) / (spreads.y - spreads.x));
        float a = 0.25 * float(sharp.eval(q + 0.5).a + sharp.eval(q - 0.5).a + sharp.eval(q + float2(0.5, -0.5)).a + sharp.eval(q + float2(-0.5, 0.5)).a);
        return mix(a, b, v / spreads.x);
    }
    float m = float(middle.eval(at / texels.y).a);
    if (v < spreads.z) return mix(float(soft.eval(at / texels.x).a), m, (v - spreads.y) / (spreads.z - spreads.y));
    return mix(m, float(wide.eval(at / texels.z).a), min((v - spreads.z) / (spreads.w - spreads.z), 1.0));
}
float3 foot(float x) { return float3(feet.eval(float2(clamp((x - field.x) / field.z, 0.0, 1.0) * 384.0, 1.0)).rgb); }
float deep(float rise) { return room.y * (1.0 / max(1.0 - rise / room.z, 0.02) - 1.0); }
float dark(float2 at, float2 spot, float3 base, float rise, float lean, float mine) {
    float along = lamp.z + spot.y + lean * base.y;
    float t = (spot.y - deep(rise)) / (abs(along) < 0.001 ? 0.001 : along);
    if (t < -0.01 || t > 0.99) return 0.0;
    float up = max(t, 0.0) * base.y;
    if (mine >= 0.0 && up > base.z * 1.05) return 0.0;
    if (mine < 0.0 && up < base.z * 0.95) return 0.0;
    float p = 1.0 / (1.0 + (deep(rise) + lean * up) / room.y);
    float x = spot.x + t * (lamp.x - spot.x);
    float2 q = float2(room.x + (x - room.x) * p, base.x - room.z * (1.0 - p) - up * p);
    float edge = 2.0 * lamp.w * t + scale.x;
    if (q.x < field.x - edge || q.x > field.x + field.z + edge || q.y < field.y - edge) return 0.0;
    if (mine >= 0.0 && abs(foot(q.x).x * level.z - rise) > mine) return 0.0;
    float start = clamp((base.x - rise - at.y) * sign(lamp.z) / level.w + 0.5, 0.0, 1.0);
    if (start <= 0.0) return 0.0;
    float2 gone = spot - float2(lamp.x, -lamp.z);
    float2 root = float2(x, deep(rise)) - float2(lamp.x, -lamp.z);
    float rest = 1.0 - t * t * dot(gone, gone) / (room.w * room.w);
    if (rest <= 0.0) return 0.0;
    float h2 = base.y * base.y;
    float fade = pow(min((h2 + dot(root, root)) / (h2 + dot(gone, gone)), 1.0), look.y) * rest * rest;
    return solid(q - float2(0.0, contact.w), lamp.w * max(t, 0.0) * p) * start * fade;
}
half4 main(float2 p) {
    float2 at = p * scale.y;
    float3 base = float3(level.x, 0.0, 0.0);
    float mean = 0.0;
    float most = 0.0;
    if (level.y < 0.5) {
        float3 g = floor(float3(steps.eval(float2(2.0, 2.0)).rgb) * 255.0 + 0.5);
        if (g.b < 127.0) return half4(0.0);
        base.x = field.y + field.w * (g.r + g.g / 255.0) / 255.0;
        float2 m = float2(steps.eval(float2(6.0, 2.0)).rg) * level.z;
        mean = m.x;
        most = m.y;
    }
    base.y = max((base.x - lamp.y) * look.z, look.w);
    float left = max(1.0 - (base.x - at.y) / room.z, 0.02);
    float2 spot = float2(room.x + (at.x - room.x) / left, room.y * (1.0 / left - 1.0));
    float shadow = 0.0;
    if (most < 0.015 * contact.z) {
        shadow = dark(at, spot, base, mean, 0.0, -1.0);
    } else {
        base.z = 0.16 * contact.z;
        shadow = dark(at, spot, base, mean, 0.0, -1.0);
        float4 rises = float4(float3(steps.eval(float2(10.0, 2.0)).rgb), float(steps.eval(float2(14.0, 2.0)).r)) * level.z;
        float mine = max(0.5 * most / 3.0, 2.0);
        for (int i = 0; i < 4; i++) {
            shadow = max(shadow, dark(at, spot, base, rises.x, (deep(mean) - deep(rises.x)) / base.z, mine));
            rises = rises.yzwx;
        }
    }
    float3 under = level.y > 0.5 ? float3(0.0, 1.0, 0.0) : foot(at.x);
    float dy = (at.y - base.x + under.z * level.z) / contact.y;
    float touch = contact.x * under.y * smoothstep(0.0, 0.8, float(soft.eval(float2(at.x, base.x - under.z * level.z - 0.01 * contact.z) / texels.x).a)) * exp(-dy * dy);
    return half4(0.0, 0.0, 0.0, half(1.0 - (1.0 - look.x * shadow) * (1.0 - touch)));
}
)";

const char* const kWall = R"(
uniform shader sharp;
uniform shader fine;
uniform shader soft;
uniform shader middle;
uniform shader wide;
uniform float2 scale;
uniform float4 lamp;
uniform float4 look;
uniform float4 spreads;
uniform float3 texels;
float solid(float2 at, float spread) {
    float2 q = at / scale.x;
    float v = spread * spread;
    if (v < spreads.y) {
        float b = float(fine.eval(q).a);
        if (v >= spreads.x) return mix(b, float(soft.eval(at / texels.x).a), (v - spreads.x) / (spreads.y - spreads.x));
        float a = 0.25 * float(sharp.eval(q + 0.5).a + sharp.eval(q - 0.5).a + sharp.eval(q + float2(0.5, -0.5)).a + sharp.eval(q + float2(-0.5, 0.5)).a);
        return mix(a, b, v / spreads.x);
    }
    float m = float(middle.eval(at / texels.y).a);
    if (v < spreads.z) return mix(float(soft.eval(at / texels.x).a), m, (v - spreads.y) / (spreads.z - spreads.y));
    return mix(m, float(wide.eval(at / texels.z).a), min((v - spreads.z) / (spreads.w - spreads.z), 1.0));
}
half4 main(float2 p) {
    return half4(0.0, 0.0, 0.0, half(solid(lamp.xy + (p * scale.y - lamp.xy) / look.z, lamp.w) * look.x));
}
)";

const char* const kLight = R"(
uniform shader image;
uniform shader soft;
uniform shader shade;
uniform shader steps;
uniform float2 scale;
uniform float4 lamp;
uniform float4 room;
uniform float4 field;
uniform float4 level;
uniform float3 color;
uniform float3 deep;
uniform float3 ambient;
uniform float3 tint;
uniform float4 glow;
uniform float4 body;
uniform float4 edge;
uniform float4 veil;
uniform float4 plane;
uniform float4 cut;
float3 enc(float3 v) { return sqrt(max(v, 0.0)); }
float solid(float2 at) { return float(soft.eval(at / scale.x).a); }
float3 missing(float3 inside) { return 1.0 + exp(-inside * (1.5976 + 0.0706 * inside * inside)); }
half4 main(float2 p) {
    float4 src = float4(image.eval(p));
    float2 d = lamp.xy - p;
    float r2 = dot(d, d);
    float q = r2 * lamp.w;
    float rest = max(1.0 - q, 0.0);
    rest *= rest;
    float2 past = max(abs(p - plane.xy) * plane.zw - 1.0, 0.0);
    float held = 1.0 - smoothstep(0.0, 1.0, max(past.x, past.y));
    float light = held * glow.x * rest * rest / (1.0 + pow(q * glow.y, glow.z));
    float3 g = light * (mix(deep, color, light / (light + 0.15)) + (1.0 - color) * (0.5 * light / (light + 6.0)));
    float strong = max(g.r, max(g.g, g.b));
    float shadow = held * float(shade.eval(p / scale.y).a);
    float3 back = g * (1.0 - glow.w * shadow);
    if (room.w > 0.0) {
        float base = level.x;
        if (level.y < 0.5) {
            float3 k = floor(float3(steps.eval(float2(2.0, 2.0)).rgb) * 255.0 + 0.5);
            base = field.y + field.w * (k.r + k.g / 255.0) / 255.0;
        }
        float left = max(1.0 - (base - p.y) / room.z, 0.02);
        float2 spot = float2(room.x + (p.x - room.x) / left - lamp.x, room.y * (1.0 / left - 1.0) + lamp.z);
        float h = max(base - lamp.y, level.z);
        float gone = dot(spot, spot);
        float lit = h * h / (h * h + gone);
        gone = max(1.0 - gone * edge.y, 0.0);
        back += mix(deep, color, 0.5) * (held * room.w * lit * sqrt(lit) * gone * gone * (1.0 - min(shadow * level.w, 1.0)));
    }
    if (src.a <= 0.0 && shadow <= 0.0 && max(back.r, max(back.g, back.b)) <= 0.0) return half4(0.0);
    float3 lit = float3(0.0);
    if (src.a > 0.0) {
        float3 c = src.rgb / src.a;
        c *= c;
        float e = edge.x;
        float3 ax = float3(p.x - e, p.x, p.x + e);
        float3 ay = float3(p.y - e, p.y, p.y + e);
        float3 cx = missing((ax - cut.x) / e) * missing((cut.z - ax) / e);
        float3 cy = missing((ay - cut.y) / e) * missing((cut.w - ay) / e);
        float middle = min(solid(p) * cx.y * cy.y, 1.0);
        float2 slope = float2(min(solid(float2(ax.x, p.y)) * cx.x * cy.y, 1.0) - min(solid(float2(ax.z, p.y)) * cx.z * cy.y, 1.0),
                              min(solid(float2(p.x, ay.x)) * cx.y * cy.x, 1.0) - min(solid(float2(p.x, ay.z)) * cx.y * cy.z, 1.0));
        float3 n = normalize(float3(slope * edge.w, 1.0));
        float power = 1.0 / (1.0 + (r2 + lamp.z * lamp.z) * edge.z);
        float3 l = normalize(float3(d, lamp.z * 0.5));
        float2 to = d / sqrt(r2 + 1.0);
        float side = dot(n.xy, to);
        float facing = max((dot(n, l) + 0.25) / 1.25, 0.0);
        float rim = clamp(dot(slope, to) * 1.5, 0.0, 1.0) * exp(-max(middle - 0.45, 0.0) * 18.0);
        float inner = clamp((0.8 - middle) / 0.4, 0.0, 1.0);
        lit = c * (ambient * (1.0 - veil.z * max(-side, 0.0)) + color * (power * (body.x * facing + body.w * max(side, 0.0) * max(side, 0.0))));
        lit += color * (0.3 + 0.7 * c) * (body.y * power * rim);
        lit += g * (body.z * inner * inner / max(strong / 3.0, 1.0));
        float3 over = max(lit - 0.7, 0.0) / 0.3;
        lit = min(lit, 0.7) + 0.3 * (1.0 - exp(-over));
        lit = enc(lit) * src.a;
    }
    float3 s = enc(1.0 - exp(-back));
    float sa = max(s.r, max(s.g, s.b));
    float4 under = float4(tint * (shadow * min(0.15 + 3.0 * sa, 1.0)), shadow);
    float4 o;
    if (veil.x > 0.5) {
        o = float4(s, sa) + under * (1.0 - sa);
        o = float4(lit, src.a) + o * (1.0 - src.a);
        float3 v = enc(1.0 - exp(-g * (veil.y / sqrt(1.0 + strong * strong)))) * src.a;
        o.rgb += v * (1.0 - o.rgb);
    } else {
        o = float4(lit, src.a) + under * (1.0 - src.a);
        float3 front = mix(back, g * (veil.y + (1.0 - veil.y) * light / (light + 3.0)), src.a);
        s = enc(1.0 - exp(-front));
        sa = max(s.r, max(s.g, s.b));
        o = float4(s, sa) + o * (1.0 - sa);
    }
    float noise = (fract(52.9829189 * fract(dot(p, float2(0.06711056, 0.00583715)))) - 0.5) / 255.0;
    o.a = clamp(o.a + noise, 0.0, 1.0);
    o.rgb = clamp(o.rgb + noise, float3(0.0), float3(o.a));
    return half4(o);
}
)";

sk_sp<SkRuntimeEffect> Compiled(const char* sksl) { return SkRuntimeEffect::MakeForShader(SkString(sksl)).effect; }

float Hash(int64_t n, float seed) {
    uint64_t x = (uint64_t)n * 0x9e3779b97f4a7c15ull ^ ((uint64_t)std::llround(seed * 1000.0) + 1) * 0xbf58476d1ce4e5b9ull;
    x = (x ^ (x >> 30)) * 0xbf58476d1ce4e5b9ull;
    x = (x ^ (x >> 27)) * 0x94d049bb133111ebull;
    x ^= x >> 31;
    return (float)(x >> 40) / 16777215.0f;
}

float Noise(double t, float seed) {
    const double n = std::floor(t);
    const float f = (float)(t - n), k = f * f * (3 - 2 * f);
    return Hash((int64_t)n, seed) * (1 - k) + Hash((int64_t)n + 1, seed) * k;
}

struct Flame {
    float power = 1, x = 0, y = 0;
};

Flame Flicker(int style, float amount, double t, float seed) {
    Flame f;
    if (style == 1) {
        f.power = 1 + 2.2f * amount * (0.5f * Noise(7 * t, seed) + 0.3f * Noise(13 * t, seed + 11) + 0.2f * Noise(23 * t, seed + 23) - 0.55f);
        f.x = amount * (Noise(5 * t, seed + 37) - 0.5f);
        f.y = amount * (Noise(6 * t, seed + 41) - 0.5f);
    } else {
        const bool loose = Noise((style == 2 ? 0.9 : 0.8) * t, seed) > (style == 2 ? 0.6f : 0.55f);
        const float often = style == 2 ? (loose ? 0.35f : 0.03f) : (loose ? 0.5f : 0.0f);
        if (Hash((int64_t)std::floor((style == 2 ? 12 : 30) * t + 0.37), seed + 5) < often) f.power = 1 - (style == 2 ? 1.3f : 1.6f) * amount;
    }
    f.power = std::max(f.power, 0.03f);
    return f;
}

SkV3 Linear(float r, float g, float b) { return {r * r, g * g, b * b}; }

sk_sp<SkImageFilter> Run(const SkRuntimeShaderBuilder& b, std::vector<std::string_view> names, const std::vector<sk_sp<SkImageFilter>>& inputs, float reach) {
    return SkImageFilters::RuntimeShader(b, reach, names.data(), inputs.data(), (int)inputs.size());
}

}

bool Flickers(const Setting& v) { return v("flicker", 0, 0) > 0.5f && v("flickerAmount", 0, 0.5f) > 0 && v("flickerSpeed", 0, 1) > 0; }

sk_sp<SkImageFilter> Filter(const Setting& v, const Space& space, sk_sp<SkImageFilter> input) {
    static const sk_sp<SkRuntimeEffect> reduce = Compiled(kReduce), columns = Compiled(kColumns), lowest = Compiled(kLowest), feet = Compiled(kFeet), steps = Compiled(kSteps), shade = Compiled(kShade), wall = Compiled(kWall),
                                        light = Compiled(kLight);
    const float width = space.area.width(), height = space.area.height();
    const float unit = std::max({height, 0.35f * width, 1.0f});
    if (!reduce || !columns || !lowest || !feet || !steps || !shade || !wall || !light || !std::isfinite(unit) || !space.seen.isFinite()) return input;
    const auto within = [&](const char* name, float fallback, float low, float high) { return std::clamp(v(name, 0, fallback), low, high); };
    const float reach = 4 * std::max({space.seen.width(), space.seen.height(), width, height});
    const float span = std::sqrt(std::max(std::fabs(space.placed.getScaleX() * space.placed.getScaleY() - space.placed.getSkewX() * space.placed.getSkewY()) *
                                          space.box.width() * space.box.height(), 1.0f));
    const bool behind = v("behind", 0, 0) > 0.5f;
    const int style = std::clamp((int)std::lround(v("flicker", 0, 0)), 0, 3);
    const Flame flame = Flickers(v) ? Flicker(style, within("flickerAmount", 0.5f, 0, 1), (double)space.seconds * within("flickerSpeed", 1, 0, 10), v("seed", 0, 0)) : Flame();
    const float size = within("glow", 1, 0, 10), radius = std::max(size * span, 1.0f);
    SkPoint at = space.placed.mapPoint({space.box.left() + v("light", 0, 0.15f) * space.box.width(), space.box.top() + v("light", 1, 0.12f) * space.box.height()});
    at.offset(flame.x * 0.03f * span, flame.y * 0.03f * span);
    const float bright = within("brightness", 1, 0, 10), power = bright * flame.power;
    const float distance = std::max(within("distance", 1, 0, 20), 0.2f) * unit, depth = behind ? -distance : distance;
    const SkV3 color = Linear(std::clamp(v("color", 1, 1), 0.0f, 1.0f), std::clamp(v("color", 2, 0.76f), 0.0f, 1.0f), std::clamp(v("color", 3, 0.48f), 0.0f, 1.0f));

    const float scale = std::max(span / 360.0f, 1.0f), half = std::max(span / 720.0f, 1.0f);
    const float margin = (input ? 0.35f : 0.08f) * unit;
    SkRect content = SkRect::MakeWH(width, height).makeOutset(margin, margin);
    if (!content.intersect(space.seen)) content = SkRect::MakeXYWH(0, 0, 1, 1);
    const auto shrunk = [](const SkRect& r, float by) { return SkRect::Make(SkRect::MakeLTRB(r.left() / by, r.top() / by, r.right() / by, r.bottom() / by).roundOut()); };
    const SkRect small = shrunk(content, scale);
    SkRuntimeShaderBuilder rb(reduce);
    rb.uniform("scale") = scale;
    input = SkImageFilters::Crop(space.seen, std::move(input));
    const sk_sp<SkImageFilter> sharp = SkImageFilters::Crop(small, scale > 1 ? SkImageFilters::RuntimeShader(rb, reach, "image", input) : input);
    struct Level {
        sk_sp<SkImageFilter> image;
        float texel, spread;
    };
    const auto blurred = [&](Level level, float sigma, float texel) {
        const float before = level.spread, finer = level.texel;
        if (texel > 1.5f * finer) {
            SkRuntimeShaderBuilder b(reduce);
            b.uniform("scale") = texel / finer;
            level.image = SkImageFilters::Crop(shrunk(content.makeOutset(3 * before, 3 * before), texel), SkImageFilters::RuntimeShader(b, reach, "image", level.image));
            level.texel = texel;
        }
        level.spread = sigma;
        const float s = std::sqrt(std::max(sigma * sigma - before * before - (level.texel * level.texel - finer * finer) / 4, 0.0f)) / level.texel, room = std::ceil(3 * sigma / level.texel) + 2;
        level.image = SkImageFilters::Crop(shrunk(content, level.texel).makeOutset(room, room), SkImageFilters::Blur(s, s, SkTileMode::kDecal, level.image));
        return level;
    };
    const float soft = 0.03f * unit, large = std::max(within("softness", 0.25f, 0, 1) * 0.2f * unit, 0.0f);
    const Level whole = {sharp, scale, 0}, softened = blurred(whole, soft, soft / 3.5f);

    const int fall = std::clamp((int)std::lround(v("shadow", 0, 0)), 0, 2);
    const float dark = within("opacity", 0.6f, 0, 1) * std::min((1 - std::exp(-2.5f * power)) / (1 - std::exp(-2.5f)), 1.1f);
    sk_sp<SkImageFilter> mask, stand = SkImageFilters::Empty(), rises = SkImageFilters::Empty();
    const bool manual = v("floor", 0, 0) > 0.5f;
    const float line = v("floorAt", 0, 1) * height;
    const float tolerance = 0.11f * unit, tilt = within("tilt", 0.35f, 0.02f, 2), camera = 3.5f * unit;
    const SkV4 field = {small.left() * scale, small.top() * scale, small.width() * scale, small.height() * scale};
    if (fall < 2 && dark > 0 && !(fall == 1 && behind)) {
        const float widest = std::max(large, soft * 1.01f), between = std::max(std::sqrt(soft * widest), soft * 1.005f);
        const float first = 0.3f * soft;
        const Level fine = blurred(whole, first, scale), wide = widest > soft * 1.02f ? blurred(softened, widest, widest / 3.5f) : softened,
                    middle = widest > soft * 3 ? blurred(softened, between, between / 3.5f) : wide;
        const SkV4 spreads = {first * first, soft * soft, widest > soft * 3 ? between * between : widest * widest * 0.999f, widest * widest};
        const SkV3 texels = {softened.texel, middle.texel, wide.texel};
        const float length = 4.0f * unit;
        SkRect shaded = space.seen;
        if (fall == 0) {
            const float aside = 0.1f * unit + large, left = at.fX < content.left() ? aside : length, right = at.fX > content.right() ? aside : length;
            const float low = manual ? std::max(line, content.bottom()) : content.bottom(), high = manual ? std::min(line, content.top()) : content.top();
            const SkRect around = SkRect::MakeLTRB(content.left() - left, high - unit, content.right() + right, behind ? space.seen.bottom() : low + aside);
            if (!shaded.intersect(around)) shaded = SkRect::MakeXYWH(0, 0, 1, 1);
        }
        const SkRect region = shrunk(shaded, half);
        if (fall == 1) {
            const float grow = (distance + within("wall", 0.4f, 0, 10) * unit) / distance;
            SkRuntimeShaderBuilder b(wall);
            b.uniform("scale") = SkV2{scale, half};
            b.uniform("lamp") = SkV4{at.fX, at.fY, depth, large * 2.0f * (1 - 1 / grow)};
            b.uniform("look") = SkV4{dark, 0, grow, 0};
            b.uniform("spreads") = spreads;
            b.uniform("texels") = texels;
            mask = SkImageFilters::Crop(region, Run(b, {"sharp", "fine", "soft", "middle", "wide"}, {sharp, fine.image, softened.image, middle.image, wide.image}, reach));
        } else {
            if (!manual) {
                SkRuntimeShaderBuilder cb(columns);
                cb.uniform("field") = SkV4{small.left(), small.top(), small.width(), small.height()};
                cb.uniform("lift") = first / scale;
                const sk_sp<SkImageFilter> edges = SkImageFilters::Crop(SkRect::MakeWH(384, 2), Run(cb, {"image", "fine"}, {sharp, fine.image}, reach));
                SkRuntimeShaderBuilder gb(lowest);
                gb.uniform("field") = field;
                gb.uniform("reach") = 0.012f * unit;
                const sk_sp<SkImageFilter> bottom = SkImageFilters::Crop(SkRect::MakeWH(8, 4), SkImageFilters::RuntimeShader(gb, reach, "image", edges));
                SkRuntimeShaderBuilder fb(feet);
                fb.uniform("field") = field;
                const float across = field.z / 192;
                fb.uniform("reach") = SkV2{tolerance, 0.8f * across + 0.004f * unit};
                fb.uniform("lamp") = SkV4{(at.fX - field.x) / across, behind ? 1.0f : 0.0f, 0.035f * unit / across + 1, std::min(across / (0.04f * unit), 1.0f)};
                stand = SkImageFilters::Crop(SkRect::MakeWH(384, 2), Run(fb, {"image", "lowest"}, {edges, bottom}, reach));
                rises = SkImageFilters::Crop(SkRect::MakeWH(16, 4), Run(SkRuntimeShaderBuilder(steps), {"image", "lowest", "edges"}, {stand, bottom, edges}, reach));
            }
            SkRuntimeShaderBuilder b(shade);
            b.uniform("scale") = SkV2{scale, half};
            b.uniform("lamp") = SkV4{at.fX, at.fY, depth, large};
            b.uniform("room") = SkV4{0.5f * width, camera, camera * tilt, length};
            b.uniform("look") = SkV4{dark, within("fade", 0.4f, 0, 1) * 2.0f, 1.6f, 0.2f * unit};
            b.uniform("spreads") = spreads;
            b.uniform("texels") = texels;
            b.uniform("field") = field;
            b.uniform("level") = SkV4{line, manual ? 1.0f : 0.0f, tolerance, 0.004f * unit};
            b.uniform("contact") = SkV4{std::min(dark, 1.0f), 0.012f * unit, unit, 0.004f * unit};
            mask = SkImageFilters::Crop(region, Run(b, {"sharp", "fine", "soft", "middle", "wide", "feet", "steps"}, {sharp, fine.image, softened.image, middle.image, wide.image, stand, rises}, reach));
        }
    }

    const float amount = within("subject", 0.6f, 0, 1), steady = 1 - std::exp(-2 * bright);
    const float dimmed = 1 - amount * steady * (behind ? 0.95f : 0.6f);
    const float cool = 0.15f * amount * steady;
    SkRuntimeShaderBuilder b(light);
    b.uniform("scale") = SkV2{softened.texel, half};
    b.uniform("lamp") = SkV4{at.fX, at.fY, depth, 1 / (radius * radius)};
    b.uniform("room") = SkV4{0.5f * width, camera, camera * tilt, fall == 0 && mask ? power * 0.15f : 0.0f};
    b.uniform("field") = field;
    b.uniform("level") = SkV4{line, manual ? 1.0f : 0.0f, 0.15f * unit, 1.5f};
    const float top = std::max({color.x, color.y, color.z, 0.001f}), rest = 0.16f;
    const auto deeper = [&](float c) { return c * (1 - 0.35f * (1 - c / top)); };
    b.uniform("color") = color;
    b.uniform("deep") = SkV3{deeper(color.x), deeper(color.y), deeper(color.z)};
    b.uniform("ambient") = SkV3{dimmed * (1 - cool * color.x), dimmed * (1 - cool * color.y), dimmed * (1 - cool * color.z)};
    b.uniform("tint") = SkV3{0.08f + rest * (1 - color.x / top), 0.06f + rest * (1 - color.y / top), 0.12f + rest * (1 - color.z / top)};
    const float bulb = 0.02f;
    b.uniform("glow") = SkV4{size > 0 ? power * 8.0f : 0.0f, 1 / (bulb * bulb), 0.8f, 0.7f};
    b.uniform("body") = SkV4{amount * power * (behind ? 0.0f : 2.6f), amount * power * (behind ? 7.0f : 2.2f),
                             amount * (behind ? 1.2f : 0.3f), amount * power * (behind ? 0.6f : 2.0f)};
    b.uniform("edge") = SkV4{std::max(soft, 1.0f), 1 / (16.0f * unit * unit), 1 / (span * span * 0.6f), 1.9f};
    b.uniform("veil") = SkV4{behind ? 1.0f : 0.0f, behind ? 0.08f : 0.28f, amount * steady * 0.7f, 0};
    b.uniform("plane") = space.plane.isEmpty() ? SkV4{0, 0, 0, 0} : SkV4{space.plane.centerX(), space.plane.centerY(), 2 / space.plane.width(), 2 / space.plane.height()};
    const SkRect& seen = space.seen;
    const auto ends = [](float own, float shown, float none) { return own - 2.5f < shown ? std::max(own, shown) : none; };
    b.uniform("cut") = SkV4{ends(0, seen.left(), -1e6f), ends(0, seen.top(), -1e6f), -ends(-width, -seen.right(), -1e6f), -ends(-height, -seen.bottom(), -1e6f)};
    return Run(b, {"image", "soft", "shade", "steps"}, {input, softened.image, mask ? mask : SkImageFilters::Empty(), rises}, reach);
}

}
