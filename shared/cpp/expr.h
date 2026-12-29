#pragma once

#include <algorithm>
#include <cctype>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <functional>
#include <string>
#include <vector>

namespace am {

struct ExprContext {
    float t = 0.0f;
    float durationSec = 1.0f;
    float baseValue = 0.0f;
    int component = 0;
    int64_t seed = 0;
    float firstKeyT = 0.0f;
    float lastKeyT = 0.0f;
    float prevKeyT = -1.0f;
    int keyCount = 0;
    std::function<float(float)> sampleAt;
};

namespace expr_detail {

constexpr double kPi = 3.14159265358979323846;

inline uint64_t SplitMix64(uint64_t x) {
    x += 0x9e3779b97f4a7c15ULL;
    x = (x ^ (x >> 30)) * 0xbf58476d1ce4e5b9ULL;
    x = (x ^ (x >> 27)) * 0x94d049bb133111ebULL;
    return x ^ (x >> 31);
}

inline double Hash1D(int64_t i, uint64_t seed) {
    const uint64_t h = SplitMix64(static_cast<uint64_t>(i) ^ seed);
    const double u = static_cast<double>(h >> 11) * (1.0 / 9007199254740992.0);
    return u * 2.0 - 1.0;
}

inline double Noise1D(double x, uint64_t seed) {
    if (!std::isfinite(x)) return 0.0;
    const double fl = std::floor(x);
    const int64_t i0 = static_cast<int64_t>(fl);
    const double f = x - fl;
    const double u = f * f * (3.0 - 2.0 * f);
    const double v0 = Hash1D(i0, seed);
    const double v1 = Hash1D(i0 + 1, seed);
    return v0 + (v1 - v0) * u;
}

struct Value {
    bool isString = false;
    double num = 0.0;
    std::string str;
};

class Parser {
public:
    Parser(const std::string& src, const ExprContext& ctx) : src_(src), ctx_(ctx) {}

    bool eval(float* out) {
        skipWs();
        if (pos_ >= src_.size()) return false;
        Value v;
        if (!parseAddSub(&v)) return false;
        skipWs();
        if (pos_ != src_.size() || v.isString || !std::isfinite(v.num)) return false;
        *out = static_cast<float>(std::clamp(v.num, -1e9, 1e9));
        return true;
    }

private:
    const std::string& src_;
    const ExprContext& ctx_;
    size_t pos_ = 0;
    int depth_ = 0;
    int steps_ = 0;

    bool tick() { return ++steps_ <= 256; }

    void skipWs() {
        while (pos_ < src_.size() && std::isspace(static_cast<unsigned char>(src_[pos_]))) pos_++;
    }

    bool match(char c) {
        skipWs();
        if (pos_ < src_.size() && src_[pos_] == c) {
            pos_++;
            return true;
        }
        return false;
    }

    double sample(float nt) const {
        if (!ctx_.sampleAt) return ctx_.baseValue;
        const float v = ctx_.sampleAt(nt);
        return std::isfinite(v) ? static_cast<double>(v) : static_cast<double>(ctx_.baseValue);
    }

    bool parseAddSub(Value* out) {
        if (!tick() || ++depth_ > 32) return false;
        if (!parseMulDiv(out)) { depth_--; return false; }
        while (tick()) {
            skipWs();
            if (pos_ >= src_.size()) break;
            const char op = src_[pos_];
            if (op != '+' && op != '-') break;
            pos_++;
            Value rhs;
            if (!parseMulDiv(&rhs) || out->isString || rhs.isString) { depth_--; return false; }
            out->num = (op == '+') ? (out->num + rhs.num) : (out->num - rhs.num);
        }
        depth_--;
        return true;
    }

    bool parseMulDiv(Value* out) {
        if (!tick() || ++depth_ > 32) return false;
        if (!parseUnary(out)) { depth_--; return false; }
        while (tick()) {
            skipWs();
            if (pos_ >= src_.size()) break;
            const char op = src_[pos_];
            if (op != '*' && op != '/' && op != '%') break;
            pos_++;
            Value rhs;
            if (!parseUnary(&rhs) || out->isString || rhs.isString) { depth_--; return false; }
            if (op == '*') out->num *= rhs.num;
            else if (op == '/') out->num = (std::fabs(rhs.num) < 1e-9) ? 0.0 : (out->num / rhs.num);
            else out->num = (std::fabs(rhs.num) < 1e-9) ? 0.0 : std::fmod(out->num, rhs.num);
        }
        depth_--;
        return true;
    }

    bool parseUnary(Value* out) {
        if (!tick() || ++depth_ > 32) return false;
        if (match('+')) {
            const bool ok = parseUnary(out) && !out->isString;
            depth_--;
            return ok;
        }
        if (match('-')) {
            const bool ok = parseUnary(out) && !out->isString;
            if (ok) out->num = -out->num;
            depth_--;
            return ok;
        }
        const bool ok = parsePrimary(out);
        depth_--;
        return ok;
    }

    bool parsePrimary(Value* out) {
        if (!tick()) return false;
        skipWs();
        if (pos_ >= src_.size()) return false;
        const char ch = src_[pos_];
        if (ch == '(') {
            pos_++;
            if (!parseAddSub(out)) return false;
            return match(')');
        }
        if (ch == '"' || ch == '\'') {
            const char q = src_[pos_++];
            std::string s;
            while (pos_ < src_.size() && src_[pos_] != q) s.push_back(src_[pos_++]);
            if (pos_ >= src_.size()) return false;
            pos_++;
            out->isString = true;
            out->str = std::move(s);
            return true;
        }
        if (std::isdigit(static_cast<unsigned char>(ch)) || ch == '.') {
            const size_t start = pos_;
            bool dot = false;
            while (pos_ < src_.size()) {
                const char c = src_[pos_];
                if (std::isdigit(static_cast<unsigned char>(c))) pos_++;
                else if (c == '.' && !dot) { dot = true; pos_++; }
                else break;
            }
            if (pos_ == start) return false;
            const std::string token = src_.substr(start, pos_ - start);
            char* endPtr = nullptr;
            const double val = std::strtod(token.c_str(), &endPtr);
            if (!endPtr || endPtr != token.c_str() + token.size() || !std::isfinite(val)) return false;
            out->isString = false;
            out->num = val;
            return true;
        }
        if (std::isalpha(static_cast<unsigned char>(ch)) || ch == '_') {
            const size_t start = pos_;
            while (pos_ < src_.size() && (std::isalnum(static_cast<unsigned char>(src_[pos_])) || src_[pos_] == '_')) pos_++;
            const std::string name = src_.substr(start, pos_ - start);
            if (match('(')) {
                std::vector<Value> args;
                skipWs();
                if (!match(')')) {
                    while (tick()) {
                        Value arg;
                        if (!parseAddSub(&arg)) return false;
                        args.push_back(std::move(arg));
                        if (match(')')) break;
                        if (!match(',')) return false;
                    }
                }
                return call(name, args, out);
            }
            out->isString = false;
            const double dur = std::max(0.001, static_cast<double>(ctx_.durationSec));
            if (name == "value") out->num = ctx_.baseValue;
            else if (name == "time") out->num = ctx_.t * dur;
            else if (name == "t") out->num = ctx_.t;
            else if (name == "duration") out->num = dur;
            else if (name == "index") out->num = static_cast<double>(ctx_.seed & 0xFFFF);
            else if (name == "pi" || name == "PI") out->num = kPi;
            else return false;
            return true;
        }
        return false;
    }

    static bool numArg(const std::vector<Value>& args, size_t idx, double fallback, double* out) {
        if (idx >= args.size()) { *out = fallback; return true; }
        if (args[idx].isString || !std::isfinite(args[idx].num)) return false;
        *out = args[idx].num;
        return true;
    }

    bool call(const std::string& name, const std::vector<Value>& args, Value* out) {
        out->isString = false;
        const double dur = std::max(0.001, static_cast<double>(ctx_.durationSec));
        const double timeSec = ctx_.t * dur;

        if (name == "wiggle") {
            double freq = 1.0, amp = 0.0, octRaw = 1.0;
            if (args.size() < 2 || !numArg(args, 0, 1.0, &freq) || !numArg(args, 1, 0.0, &amp) || !numArg(args, 2, 1.0, &octRaw)) return false;
            const int octaves = std::clamp(static_cast<int>(std::lround(octRaw)), 1, 4);
            double sum = 0.0, f = freq, a = amp;
            const uint64_t baseSeed = static_cast<uint64_t>(ctx_.seed) ^ (static_cast<uint64_t>(ctx_.component) * 0x9e3779b97f4a7c15ULL);
            for (int k = 0; k < octaves; k++) {
                sum += Noise1D(timeSec * f, baseSeed ^ (static_cast<uint64_t>(k) * 0x85ebca6bULL)) * a;
                f *= 2.0;
                a *= 0.5;
            }
            out->num = ctx_.baseValue + sum;
            return true;
        }
        if (name == "loopOut") {
            std::string mode = "cycle";
            if (!args.empty()) {
                if (!args[0].isString) return false;
                mode = args[0].str;
                std::transform(mode.begin(), mode.end(), mode.begin(), [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
            }
            if (mode != "cycle" && mode != "pingpong" && mode != "offset" && mode != "continue") return false;
            if (ctx_.keyCount < 2 || ctx_.t <= ctx_.lastKeyT) {
                out->num = ctx_.baseValue;
                return true;
            }
            const double first = ctx_.firstKeyT;
            const double last = ctx_.lastKeyT;
            const double span = std::max(last - first, 1e-5);
            if (mode == "cycle") {
                double phase = std::fmod(ctx_.t - first, span);
                if (phase < 0) phase += span;
                out->num = sample(static_cast<float>(first + phase));
            } else if (mode == "pingpong") {
                const double cycle = 2.0 * span;
                double phase = std::fmod(ctx_.t - first, cycle);
                if (phase < 0) phase += cycle;
                out->num = (phase <= span) ? sample(static_cast<float>(first + phase))
                                           : sample(static_cast<float>(last - (phase - span)));
            } else if (mode == "offset") {
                const double cycles = std::floor((ctx_.t - first) / span);
                const double phase = (ctx_.t - first) - cycles * span;
                const double delta = sample(static_cast<float>(last)) - sample(static_cast<float>(first));
                out->num = sample(static_cast<float>(first + phase)) + cycles * delta;
            } else {
                const double eps = std::min(0.005, span * 0.1);
                const double vLast = sample(static_cast<float>(last));
                const double slope = (vLast - sample(static_cast<float>(last - eps))) / eps;
                out->num = vLast + slope * (ctx_.t - last);
            }
            return true;
        }
        if (name == "bounce") {
            double amp = 0.08, freq = 3.0, decay = 5.0;
            if (!numArg(args, 0, 0.08, &amp) || !numArg(args, 1, 3.0, &freq) || !numArg(args, 2, 5.0, &decay)) return false;
            if (ctx_.keyCount < 2 || ctx_.prevKeyT <= ctx_.firstKeyT) {
                out->num = ctx_.baseValue;
                return true;
            }
            const double dtSec = (ctx_.t - ctx_.prevKeyT) * dur;
            if (dtSec <= 0.0 || dtSec >= 5.0) {
                out->num = ctx_.baseValue;
                return true;
            }
            const double span = std::max(static_cast<double>(ctx_.lastKeyT - ctx_.firstKeyT), 1e-5);
            const double eps = std::min(0.005, span * 0.1);
            const double vAt = sample(ctx_.prevKeyT);
            const double vBefore = sample(static_cast<float>(ctx_.prevKeyT - eps));
            const double vel = std::clamp((vAt - vBefore) / (eps * dur), -50000.0, 50000.0);
            const double safeDecay = std::max(0.05, decay);
            out->num = ctx_.baseValue + vel * (std::sin(freq * dtSec * 2.0 * kPi) / std::exp(safeDecay * dtSec)) * amp;
            return true;
        }
        if (name == "delay") {
            double sec = 0.0;
            if (args.size() != 1 || !numArg(args, 0, 0.0, &sec)) return false;
            out->num = sample(static_cast<float>(ctx_.t - sec / dur));
            return true;
        }
        if (name == "valueAtTime") {
            double ts = 0.0;
            if (args.size() != 1 || !numArg(args, 0, 0.0, &ts)) return false;
            out->num = sample(static_cast<float>(ts / dur));
            return true;
        }
        double a = 0.0, b = 0.0, c = 0.0;
        if (name == "sin" && args.size() == 1 && numArg(args, 0, 0, &a)) { out->num = std::sin(a); return true; }
        if (name == "cos" && args.size() == 1 && numArg(args, 0, 0, &a)) { out->num = std::cos(a); return true; }
        if (name == "tan" && args.size() == 1 && numArg(args, 0, 0, &a)) { out->num = std::tan(a); return true; }
        if (name == "abs" && args.size() == 1 && numArg(args, 0, 0, &a)) { out->num = std::fabs(a); return true; }
        if (name == "sqrt" && args.size() == 1 && numArg(args, 0, 0, &a)) { out->num = std::sqrt(std::max(0.0, a)); return true; }
        if (name == "floor" && args.size() == 1 && numArg(args, 0, 0, &a)) { out->num = std::floor(a); return true; }
        if (name == "ceil" && args.size() == 1 && numArg(args, 0, 0, &a)) { out->num = std::ceil(a); return true; }
        if (name == "round" && args.size() == 1 && numArg(args, 0, 0, &a)) { out->num = std::round(a); return true; }
        if (name == "min" && args.size() == 2 && numArg(args, 0, 0, &a) && numArg(args, 1, 0, &b)) { out->num = std::min(a, b); return true; }
        if (name == "max" && args.size() == 2 && numArg(args, 0, 0, &a) && numArg(args, 1, 0, &b)) { out->num = std::max(a, b); return true; }
        if (name == "pow" && args.size() == 2 && numArg(args, 0, 0, &a) && numArg(args, 1, 0, &b)) { out->num = std::pow(a, b); return std::isfinite(out->num); }
        if (name == "mod" && args.size() == 2 && numArg(args, 0, 0, &a) && numArg(args, 1, 0, &b)) { out->num = (std::fabs(b) < 1e-9) ? 0.0 : std::fmod(a, b); return true; }
        if (name == "clamp" && args.size() == 3 && numArg(args, 0, 0, &a) && numArg(args, 1, 0, &b) && numArg(args, 2, 0, &c)) {
            const double lo = std::min(b, c), hi = std::max(b, c);
            out->num = std::clamp(a, lo, hi);
            return true;
        }
        if (name == "smoothstep" && args.size() == 3 && numArg(args, 0, 0, &a) && numArg(args, 1, 0, &b) && numArg(args, 2, 0, &c)) {
            const double denom = b - a;
            if (std::fabs(denom) < 1e-9) { out->num = (c >= b) ? 1.0 : 0.0; return true; }
            const double x = std::clamp((c - a) / denom, 0.0, 1.0);
            out->num = x * x * (3.0 - 2.0 * x);
            return true;
        }
        if (name == "linear" && args.size() == 5) {
            double tMin = 0, tMax = 1, vMin = 0, vMax = 1;
            if (!numArg(args, 0, 0, &a) || !numArg(args, 1, 0, &tMin) || !numArg(args, 2, 1, &tMax) || !numArg(args, 3, 0, &vMin) || !numArg(args, 4, 1, &vMax)) return false;
            const double denom = tMax - tMin;
            const double u = (std::fabs(denom) < 1e-9) ? 0.0 : std::clamp((a - tMin) / denom, 0.0, 1.0);
            out->num = vMin + (vMax - vMin) * u;
            return true;
        }
        return false;
    }
};

} // namespace expr_detail

inline bool EvalExpression(const std::string& expr, const ExprContext& ctx, float* out) {
    if (expr.empty() || expr.size() > 512) return false;
    expr_detail::Parser parser(expr, ctx);
    return parser.eval(out);
}

} // namespace am
