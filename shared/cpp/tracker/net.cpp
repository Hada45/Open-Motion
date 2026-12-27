#include "net.h"

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <condition_variable>
#include <cstddef>
#include <cstring>
#include <mutex>
#include <stdexcept>
#include <thread>
#include <vector>
#if defined(__aarch64__) && defined(__APPLE__)
#include <sys/sysctl.h>
#elif defined(__aarch64__) && defined(__linux__)
#include <asm/hwcap.h>
#include <sys/auxv.h>
#endif
#ifdef __ANDROID__
#include <cstdio>
#include <sched.h>
#endif

namespace motion {
namespace {

#define MOTION_INSIDE __attribute__((always_inline)) inline
typedef float Four __attribute__((vector_size(16)));
#if defined(__x86_64__)
#define MOTION_WIDE __attribute__((target("avx2,fma")))
typedef float Eight __attribute__((vector_size(32)));
#elif defined(__aarch64__) && (defined(__APPLE__) || defined(__linux__))
#define MOTION_HALF __attribute__((target("arch=armv8.2-a+fp16")))
typedef _Float16 Half;
typedef Half Halves __attribute__((vector_size(16)));
#endif

constexpr int panel = 16;
constexpr int find_looks = 3;
constexpr int most_looks = 9;

float half(std::uint16_t h) {
    const std::uint32_t sign = static_cast<std::uint32_t>(h & 0x8000u) << 16;
    std::uint32_t exponent = (h >> 10) & 31u;
    std::uint32_t mantissa = h & 1023u;
    std::uint32_t bits;
    if (exponent == 0) {
        if (mantissa == 0) {
            bits = sign;
        } else {
            exponent = 113;
            while ((mantissa & 1024u) == 0) {
                mantissa <<= 1;
                --exponent;
            }
            bits = sign | (exponent << 23) | ((mantissa & 1023u) << 13);
        }
    } else {
        bits = sign | ((exponent == 31 ? 255u : exponent + 112u) << 23) | (mantissa << 13);
    }
    float value;
    std::memcpy(&value, &bits, 4);
    return value;
}

struct Reader {
    const std::uint8_t* data;
    std::size_t size;
    std::size_t at = 0;

    std::int32_t whole() {
        if (at + 4 > size) throw std::invalid_argument("damaged tracking model");
        std::int32_t v;
        std::memcpy(&v, data + at, 4);
        at += 4;
        return v;
    }
    std::vector<float> rows(std::size_t count, std::size_t each) {
        if (at + count * (4 + each) > size) throw std::invalid_argument("damaged tracking model");
        std::vector<float> out(count * each);
        const std::uint8_t* values = data + at + 4 * count;
        for (std::size_t i = 0; i < count; ++i) {
            float scale;
            std::memcpy(&scale, data + at + 4 * i, 4);
            if (!std::isfinite(scale)) throw std::invalid_argument("damaged tracking model");
            for (std::size_t k = 0; k < each; ++k) out[i * each + k] = scale * static_cast<float>(static_cast<std::int8_t>(values[i * each + k]));
        }
        at += count * (4 + each);
        return out;
    }
    std::vector<float> floats(std::size_t count) {
        if (at + 2 * count > size) throw std::invalid_argument("damaged tracking model");
        std::vector<float> out(count);
        for (std::size_t i = 0; i < count; ++i) {
            std::uint16_t h;
            std::memcpy(&h, data + at + 2 * i, 2);
            out[i] = half(h);
        }
        at += 2 * count;
        return out;
    }
};

template <class T>
struct Pack {
    int in = 0;
    int out = 0;
    std::vector<T> weight;
    std::vector<T> bias;

    void set(int inputs, int outputs, const float* rows) {
        in = inputs;
        out = outputs;
        const int panels = (out + panel - 1) / panel;
        weight.assign(static_cast<std::size_t>(panels) * in * panel, T(0));
        for (int o = 0; o < out; ++o) {
            for (int i = 0; i < in; ++i) {
                weight[(static_cast<std::size_t>(o / panel) * in + i) * panel + o % panel] = static_cast<T>(rows[static_cast<std::size_t>(o) * in + i]);
            }
        }
        bias.assign(static_cast<std::size_t>(panels) * panel, T(0));
    }
    void shift(const std::vector<float>& b) {
        for (std::size_t i = 0; i < b.size(); ++i) bias[i] = static_cast<T>(b[i]);
    }
    void read(Reader& r, int inputs, int outputs) {
        const std::vector<float> rows = r.rows(outputs, inputs);
        set(inputs, outputs, rows.data());
        shift(r.floats(outputs));
    }
};

using Dense = Pack<float>;

template <class V, int Rows, class T>
MOTION_INSIDE void block(const T* a, std::ptrdiff_t stride, const T* w, const T* bias, int in, T* out) {
    constexpr int size = sizeof(V) / sizeof(T);
    constexpr int lanes = panel / size;
    V sum[Rows][lanes];
    for (int r = 0; r < Rows; ++r) std::memcpy(sum[r], bias, sizeof(T) * panel);
    for (int i = 0; i < in; ++i) {
        V x[lanes];
        std::memcpy(x, w, sizeof(T) * panel);
        w += panel;
        for (int r = 0; r < Rows; ++r) {
            const T s = a[r * stride + i];
            for (int k = 0; k < lanes; ++k) sum[r][k] += s * x[k];
        }
    }
    std::memcpy(out, sum, sizeof(sum));
}

template <class V, class T>
MOTION_INSIDE void times(const Pack<T>& d, const T* a, int rows, std::ptrdiff_t stride_a, T* c, std::ptrdiff_t stride_c) {
    constexpr int most = sizeof(T) == 2 ? 8 : 4;
    for (int p = 0; p * panel < d.out; ++p) {
        const T* w = d.weight.data() + static_cast<std::size_t>(p) * d.in * panel;
        const T* bias = d.bias.data() + p * panel;
        const int width = std::min(panel, d.out - p * panel);
        const bool full = width == panel;
        for (int r = 0; r < rows;) {
            T out[most * panel];
            const T* from = a + r * stride_a;
            int n = most;
            if (rows - r >= most) {
                block<V, most>(from, stride_a, w, bias, d.in, out);
            } else if (rows - r >= 2) {
                block<V, 2>(from, stride_a, w, bias, d.in, out);
                n = 2;
            } else {
                block<V, 1>(from, stride_a, w, bias, d.in, out);
                n = 1;
            }
            T* to = c + r * stride_c + p * panel;
            if (full) for (int i = 0; i < n; ++i) std::memcpy(to + i * stride_c, out + i * panel, sizeof(T) * panel);
            else for (int i = 0; i < n; ++i) std::copy_n(out + i * panel, width, to + i * stride_c);
            r += n;
        }
    }
}

template <class T>
struct Rows;
template <>
struct Rows<float> {
    static constexpr int count = 4;
    using Vector = Four;
    MOTION_INSIDE static void turn(Four* x) {
        const Four a = __builtin_shufflevector(x[0], x[1], 0, 4, 1, 5), b = __builtin_shufflevector(x[0], x[1], 2, 6, 3, 7);
        const Four c = __builtin_shufflevector(x[2], x[3], 0, 4, 1, 5), d = __builtin_shufflevector(x[2], x[3], 2, 6, 3, 7);
        x[0] = __builtin_shufflevector(a, c, 0, 1, 4, 5);
        x[1] = __builtin_shufflevector(a, c, 2, 3, 6, 7);
        x[2] = __builtin_shufflevector(b, d, 0, 1, 4, 5);
        x[3] = __builtin_shufflevector(b, d, 2, 3, 6, 7);
    }
};
#ifdef MOTION_HALF
template <>
struct Rows<Half> {
    static constexpr int count = 8;
    using Vector = Halves;
    MOTION_INSIDE static void turn(Halves* x) {
        Halves a[8];
        Halves b[8];
        for (int i = 0; i < 4; ++i) {
            a[2 * i] = __builtin_shufflevector(x[2 * i], x[2 * i + 1], 0, 8, 2, 10, 4, 12, 6, 14);
            a[2 * i + 1] = __builtin_shufflevector(x[2 * i], x[2 * i + 1], 1, 9, 3, 11, 5, 13, 7, 15);
        }
        for (int i = 0; i < 8; i += 4) {
            for (int k = 0; k < 2; ++k) {
                b[i + k] = __builtin_shufflevector(a[i + k], a[i + k + 2], 0, 1, 8, 9, 4, 5, 12, 13);
                b[i + k + 2] = __builtin_shufflevector(a[i + k], a[i + k + 2], 2, 3, 10, 11, 6, 7, 14, 15);
            }
        }
        for (int k = 0; k < 4; ++k) {
            x[k] = __builtin_shufflevector(b[k], b[k + 4], 0, 1, 2, 3, 8, 9, 10, 11);
            x[k + 4] = __builtin_shufflevector(b[k], b[k + 4], 4, 5, 6, 7, 12, 13, 14, 15);
        }
    }
};
#endif

template <class V, class T>
MOTION_INSIDE void packed_block(const T* a, const T* w, const T* bias, int in, T* out) {
    constexpr int size = sizeof(V) / sizeof(T);
    constexpr int lanes = panel / size;
    constexpr int rows = Rows<T>::count;
    V sum[rows][lanes];
    for (int r = 0; r < rows; ++r) std::memcpy(sum[r], bias, sizeof(T) * panel);
    for (int i = 0; i < in; ++i) {
        V x[lanes];
        std::memcpy(x, w, sizeof(T) * panel);
        w += panel;
#if defined(__aarch64__)
        typename Rows<T>::Vector s;
        std::memcpy(&s, a, sizeof(s));
#else
        const T* s = a;
#endif
        a += rows;
        for (int r = 0; r < rows; ++r) {
            for (int k = 0; k < lanes; ++k) sum[r][k] += s[r] * x[k];
        }
    }
    std::memcpy(out, sum, sizeof(sum));
}

template <class V, class T>
MOTION_INSIDE void many_times(const Pack<T>& d, const T* a, int rows, std::ptrdiff_t stride_a, T* c, std::ptrdiff_t stride_c, T* space) {
    using Vector = typename Rows<T>::Vector;
    constexpr int most = Rows<T>::count;
    for (int r = 0; r < rows; r += most) {
        const int n = std::min(most, rows - r);
        const T* from[most];
        for (int i = 0; i < most; ++i) from[i] = a + (r + std::min(i, n - 1)) * stride_a;
        int at = 0;
        for (; at + most <= d.in; at += most) {
            Vector x[most];
            for (int i = 0; i < most; ++i) std::memcpy(&x[i], from[i] + at, sizeof(Vector));
            Rows<T>::turn(x);
            std::memcpy(space + at * most, x, sizeof(x));
        }
        for (; at < d.in; ++at) {
            for (int i = 0; i < most; ++i) space[at * most + i] = from[i][at];
        }
        for (int p = 0; p * panel < d.out; ++p) {
            T out[most * panel];
            packed_block<V>(space, d.weight.data() + static_cast<std::size_t>(p) * d.in * panel, d.bias.data() + p * panel, d.in, out);
            const int width = std::min(panel, d.out - p * panel);
            T* to = c + r * stride_c + p * panel;
            if (width == panel) for (int i = 0; i < n; ++i) std::memcpy(to + i * stride_c, out + i * panel, sizeof(T) * panel);
            else for (int i = 0; i < n; ++i) std::copy_n(out + i * panel, width, to + i * stride_c);
        }
    }
}

template <class V>
MOTION_INSIDE float together(const float* a, const float* b, int n) {
    constexpr int size = sizeof(V) / sizeof(float);
    V sum[4] = {};
    int i = 0;
    for (; i + 4 * size <= n; i += 4 * size) {
        V x[4];
        V y[4];
        std::memcpy(x, a + i, sizeof(x));
        std::memcpy(y, b + i, sizeof(y));
        for (int k = 0; k < 4; ++k) sum[k] += x[k] * y[k];
    }
    float parts[size];
    sum[0] = (sum[0] + sum[1]) + (sum[2] + sum[3]);
    std::memcpy(parts, sum, sizeof(parts));
    float out = 0.0f;
    for (float p : parts) out += p;
    for (; i < n; ++i) out += a[i] * b[i];
    return out;
}

template <class T>
struct Grid {
    int w = 0;
    int h = 0;
    int c = 0;
    std::vector<T> v;

    void size(int width, int height, int channels) {
        w = width;
        h = height;
        c = channels;
        v.resize(static_cast<std::size_t>(w) * h * c);
    }
    T* at(int x, int y) { return v.data() + (static_cast<std::size_t>(y) * w + x) * c; }
    const T* at(int x, int y) const { return v.data() + (static_cast<std::size_t>(y) * w + x) * c; }
};

using Map = Grid<float>;

template <class T>
struct Scratch {
    std::vector<T> a;
    std::vector<T> b;
    std::vector<T> d;
    std::vector<T> rows;

    static T* take(std::vector<T>& v, std::size_t n) {
        if (v.size() < n) v.resize(n);
        return v.data();
    }
};

template <class T>
struct Conv {
    int in = 0;
    int out = 0;
    int stride = 1;
    Pack<T> plain;
    std::array<Pack<T>, 36> wave;
    std::vector<T> bias;

    void read(Reader& r, int inputs, int outputs, int step) {
        in = inputs;
        out = outputs;
        stride = step;
        const std::vector<float> w = r.rows(out, static_cast<std::size_t>(in) * 9);
        const std::vector<float> add = r.floats(out);
        if (stride != 1) {
            std::vector<float> rows(static_cast<std::size_t>(in) * 9 * out);
            for (int o = 0; o < out; ++o) {
                for (int i = 0; i < in; ++i) {
                    for (int k = 0; k < 9; ++k) rows[(static_cast<std::size_t>(o) * 9 + k) * in + i] = w[(static_cast<std::size_t>(o) * in + i) * 9 + k];
                }
            }
            plain.set(in * 9, out, rows.data());
            plain.shift(add);
            return;
        }
        bias.assign(add.begin(), add.end());
        static const double g[6][3] = {{0.25, 0, 0}, {-1.0 / 6, -1.0 / 6, -1.0 / 6}, {-1.0 / 6, 1.0 / 6, -1.0 / 6},
                                       {1.0 / 24, 1.0 / 12, 1.0 / 6}, {1.0 / 24, -1.0 / 12, 1.0 / 6}, {0, 0, 1}};
        std::vector<float> rows(static_cast<std::size_t>(in) * out);
        for (int f = 0; f < 36; ++f) {
            for (int o = 0; o < out; ++o) {
                for (int i = 0; i < in; ++i) {
                    const float* k = w.data() + (static_cast<std::size_t>(o) * in + i) * 9;
                    double sum = 0.0;
                    for (int y = 0; y < 3; ++y) {
                        for (int x = 0; x < 3; ++x) sum += g[f / 6][y] * g[f % 6][x] * k[3 * y + x];
                    }
                    rows[static_cast<std::size_t>(o) * in + i] = static_cast<float>(sum);
                }
            }
            wave[f].set(in, out, rows.data());
        }
    }
};

template <class V, class T>
MOTION_INSIDE void half_size(const Conv<T>& m, const Grid<T>& x, Grid<T>& y, Scratch<T>& s, bool relu) {
    const int in = m.in, out = m.out;
    y.size((x.w + 1) / 2, (x.h + 1) / 2, out);
    T* rows = Scratch<T>::take(s.a, static_cast<std::size_t>(y.w) * 9 * in);
    T* space = Scratch<T>::take(s.rows, static_cast<std::size_t>(9) * in * Rows<T>::count);
    for (int j = 0; j < y.h; ++j) {
        for (int i = 0; i < y.w; ++i) {
            T* to = rows + static_cast<std::size_t>(i) * 9 * in;
            for (int k = 0; k < 9; ++k, to += in) {
                const int px = 2 * i + k % 3 - 1;
                const int py = 2 * j + k / 3 - 1;
                if (px < 0 || py < 0 || px >= x.w || py >= x.h) std::memset(to, 0, sizeof(T) * in);
                else std::memcpy(to, x.at(px, py), sizeof(T) * in);
            }
        }
        T* line = y.at(0, j);
        many_times<V>(m.plain, rows, y.w, 9 * in, line, out, space);
        if (relu) for (int i = 0; i < y.w * out; ++i) line[i] = line[i] > T(0) ? line[i] : T(0);
    }
}

template <class X, class T>
MOTION_INSIDE void get(X& x, const T* p) { std::memcpy(&x, p, sizeof(X)); }
template <class X, class T>
MOTION_INSIDE void put(T* p, const X& x) { std::memcpy(p, &x, sizeof(X)); }

template <class X, class T>
MOTION_INSIDE void into_wave(const T* const* p, T* const* o, int at) {
    constexpr T four = 4, five = 5, two = 2;
    X a, b, d, e, f, g;
    get(a, p[0] + at);
    get(b, p[1] + at);
    get(d, p[2] + at);
    get(e, p[3] + at);
    get(f, p[4] + at);
    get(g, p[5] + at);
    const X k = f - four * d, l = e - four * b, m = f - d, n = two * (e - b);
    put(o[0] + at, X(four * a - five * d + f));
    put(o[1] + at, X(k + l));
    put(o[2] + at, X(k - l));
    put(o[3] + at, X(m + n));
    put(o[4] + at, X(m - n));
    put(o[5] + at, X(four * b - five * e + g));
}

template <class X, class T>
MOTION_INSIDE void out_of_wave(const T* const* p, T* const* o, int at) {
    constexpr T four = 4, two = 2, eight = 8;
    X z, p1, p2, p3, p4, p5;
    get(z, p[0] + at);
    get(p1, p[1] + at);
    get(p2, p[2] + at);
    get(p3, p[3] + at);
    get(p4, p[4] + at);
    get(p5, p[5] + at);
    const X a = p1 + p2, b = p1 - p2, d = p3 + p4, e = p3 - p4;
    put(o[0] + at, X(z + a + d));
    put(o[1] + at, X(b + two * e));
    put(o[2] + at, X(a + four * d));
    put(o[3] + at, X(b + eight * e + p5));
}

template <class V, class T>
MOTION_INSIDE void add_bias(const T* bias, Grid<T>& y, bool relu) {
    constexpr int size = sizeof(V) / sizeof(T);
    T* p = y.v.data();
    for (int i = 0; i < y.w * y.h; ++i, p += y.c) {
        int c = 0;
        for (; c + size <= y.c; c += size) {
            V x, b;
            get(x, p + c);
            get(b, bias + c);
            x += b;
            if (relu) x = x > 0 ? x : V{};
            put(p + c, x);
        }
        for (; c < y.c; ++c) {
            const T x = p[c] + bias[c];
            p[c] = relu && !(x > T(0)) ? T(0) : x;
        }
    }
}

template <class V, class T>
MOTION_INSIDE void same_size(const Conv<T>& m, const Grid<T>& x, Grid<T>& y, Scratch<T>& s, bool relu) {
    const int in = m.in, out = m.out;
    y.size(x.w, x.h, out);
    const int across = (x.w + 3) / 4;
    const int down = (x.h + 3) / 4;
    const int tiles = across * down;
    constexpr int batch = 16;
    constexpr int size = sizeof(V) / sizeof(T);
    static const std::array<T, 512> nothing{};
    T* before = Scratch<T>::take(s.a, static_cast<std::size_t>(36) * batch * in);
    T* after = Scratch<T>::take(s.b, static_cast<std::size_t>(36) * batch * out);
    T* work = Scratch<T>::take(s.d, static_cast<std::size_t>(72) * std::max(in, out));
    T* space = Scratch<T>::take(s.rows, static_cast<std::size_t>(in) * Rows<T>::count);
    for (int first = 0; first < tiles; first += batch) {
        const int n = std::min(batch, tiles - first);
        for (int t = 0; t < n; ++t) {
            const int ox = (first + t) % across * 4 - 1;
            const int oy = (first + t) / across * 4 - 1;
            for (int r = 0; r < 6; ++r) {
                const T* p[6];
                for (int q = 0; q < 6; ++q) p[q] = oy + r < 0 || oy + r >= x.h || ox + q < 0 || ox + q >= x.w ? nothing.data() : x.at(ox + q, oy + r);
                T* o[6];
                for (int q = 0; q < 6; ++q) o[q] = work + (static_cast<std::size_t>(r) * 6 + q) * in;
                int c = 0;
                for (; c + size <= in; c += size) into_wave<V>(p, o, c);
                for (; c < in; ++c) into_wave<T>(p, o, c);
            }
            for (int q = 0; q < 6; ++q) {
                const T* p[6];
                for (int r = 0; r < 6; ++r) p[r] = work + (static_cast<std::size_t>(r) * 6 + q) * in;
                T* o[6];
                for (int r = 0; r < 6; ++r) o[r] = before + (static_cast<std::size_t>(r * 6 + q) * batch + t) * in;
                int c = 0;
                for (; c + size <= in; c += size) into_wave<V>(p, o, c);
                for (; c < in; ++c) into_wave<T>(p, o, c);
            }
        }
        for (int f = 0; f < 36; ++f) many_times<V>(m.wave[f], before + static_cast<std::size_t>(f) * batch * in, n, in, after + static_cast<std::size_t>(f) * batch * out, out, space);
        for (int t = 0; t < n; ++t) {
            const int ox = (first + t) % across * 4;
            const int oy = (first + t) / across * 4;
            for (int r = 0; r < 6; ++r) {
                const T* p[6];
                for (int q = 0; q < 6; ++q) p[q] = after + (static_cast<std::size_t>(r * 6 + q) * batch + t) * out;
                T* o[4];
                for (int q = 0; q < 4; ++q) o[q] = work + (static_cast<std::size_t>(r) * 4 + q) * out;
                int c = 0;
                for (; c + size <= out; c += size) out_of_wave<V>(p, o, c);
                for (; c < out; ++c) out_of_wave<T>(p, o, c);
            }
            T spare[512];
            for (int q = 0; q < 4; ++q) {
                if (ox + q >= x.w) break;
                const T* p[6];
                for (int r = 0; r < 6; ++r) p[r] = work + (static_cast<std::size_t>(r) * 4 + q) * out;
                T* o[4];
                for (int r = 0; r < 4; ++r) o[r] = oy + r < x.h ? y.at(ox + q, oy + r) : spare;
                int c = 0;
                for (; c + size <= out; c += size) out_of_wave<V>(p, o, c);
                for (; c < out; ++c) out_of_wave<T>(p, o, c);
            }
        }
    }    add_bias<V>(m.bias.data(), y, relu);
}

template <class V, class T>
MOTION_INSIDE void convolve(const Conv<T>& m, const Grid<T>& x, Grid<T>& y, Scratch<T>& s, bool relu) {
    if (m.stride == 1) same_size<V>(m, x, y, s, relu);
    else half_size<V>(m, x, y, s, relu);
}

struct Kernels {
    void (*times)(const Dense&, const float*, int, std::ptrdiff_t, float*, std::ptrdiff_t);
    float (*dot)(const float*, const float*, int);
    void (*convolve)(const Conv<float>&, const Map&, Map&, Scratch<float>&, bool);
};

void plain_times(const Dense& d, const float* a, int rows, std::ptrdiff_t stride_a, float* c, std::ptrdiff_t stride_c) { times<Four>(d, a, rows, stride_a, c, stride_c); }
float plain_dot(const float* a, const float* b, int n) { return together<Four>(a, b, n); }
void plain_convolve(const Conv<float>& m, const Map& x, Map& y, Scratch<float>& s, bool relu) { convolve<Four>(m, x, y, s, relu); }

#ifdef MOTION_WIDE
MOTION_WIDE void wide_times(const Dense& d, const float* a, int rows, std::ptrdiff_t stride_a, float* c, std::ptrdiff_t stride_c) { times<Eight>(d, a, rows, stride_a, c, stride_c); }
MOTION_WIDE float wide_dot(const float* a, const float* b, int n) { return together<Eight>(a, b, n); }
MOTION_WIDE void wide_convolve(const Conv<float>& m, const Map& x, Map& y, Scratch<float>& s, bool relu) { convolve<Eight>(m, x, y, s, relu); }
#endif

bool better_chip() {
#if defined(__x86_64__)
    return __builtin_cpu_supports("avx2") && __builtin_cpu_supports("fma");
#elif defined(__aarch64__) && defined(__APPLE__)
    int has = 0;
    std::size_t size = sizeof(has);
    return sysctlbyname("hw.optional.arm.FEAT_FP16", &has, &size, nullptr, 0) == 0 && has != 0;
#elif defined(__aarch64__) && defined(__linux__)
    const unsigned long need = HWCAP_FPHP | HWCAP_ASIMDHP;
    return (getauxval(AT_HWCAP) & need) == need;
#else
    return false;
#endif
}

const Kernels& kernels() {
#ifdef MOTION_WIDE
    static const Kernels best = better_chip() ? Kernels{wide_times, wide_dot, wide_convolve} : Kernels{plain_times, plain_dot, plain_convolve};
#else
    static const Kernels best{plain_times, plain_dot, plain_convolve};
#endif
    return best;
}

void multiply(const Dense& d, const float* a, int rows, int stride_a, float* c, int stride_c) { kernels().times(d, a, rows, stride_a, c, stride_c); }

struct Norm {
    std::vector<float> scale;
    std::vector<float> shift;

    void read(Reader& r, int n) {
        scale = r.floats(n);
        shift = r.floats(n);
    }
    void run(const float* x, float* y) const {
        const int n = static_cast<int>(scale.size());
        float mean = 0.0f;
        for (int i = 0; i < n; ++i) mean += x[i];
        mean /= n;
        float spread = 0.0f;
        for (int i = 0; i < n; ++i) spread += (x[i] - mean) * (x[i] - mean);
        const float k = 1.0f / std::sqrt(spread / n + 1e-5f);
        for (int i = 0; i < n; ++i) y[i] = (x[i] - mean) * k * scale[i] + shift[i];
    }
};

void gelu(float* x, int n) {
    for (int i = 0; i < n; ++i) {
        const float v = x[i];
        x[i] = 0.5f * v * (1.0f + std::tanh(0.7978845608f * (v + 0.044715f * v * v * v)));
    }
}

float sigmoid(float v) { return 1.0f / (1.0f + std::exp(-v)); }

struct Layer {
    Norm before;
    Dense ask;
    Dense give;
    Norm middle;
    Dense wide;
    Dense narrow;
};

struct Shape {
    int zooms, rounds, size, layers, corr, hidden, radius, look_radius, look_step, memory, heads;
    std::array<int, 3> width;
    std::array<int, 3> blocks;
    int features, looks, find_width;
    std::array<int, most_looks - 1> gaps;
    int first_apart;

    int token_size() const { return zooms * corr * (first_apart ? 2 : 1) + 54; }
};

struct Eyes {
    virtual ~Eyes() = default;
    virtual void read(Reader& r, const Shape& s) = 0;
    virtual void desks(int count) = 0;
    virtual const Map& look(const Map& picture, int desk) = 0;
};

template <class T>
struct EyesOf : Eyes {
    struct Desk {
        std::array<Grid<T>, 6> maps;
        Scratch<T> scratch;
        Map done;
    };
    std::array<int, 3> blocks{};
    std::vector<Conv<T>> convs;
    Pack<T> up;
    Pack<T> last;
    std::vector<Desk> places;

    void read(Reader& r, const Shape& s) override {
        blocks = s.blocks;
        int channels = 1;
        for (int i = 0; i < 3; ++i) {
            convs.emplace_back();
            convs.back().read(r, channels, s.width[i], 2);
            channels = s.width[i];
            for (int k = 0; k < 2 * s.blocks[i]; ++k) {
                convs.emplace_back();
                convs.back().read(r, channels, channels, 1);
            }
        }
        up.read(r, s.width[2], s.width[1]);
        convs.emplace_back();
        convs.back().read(r, s.width[1], s.width[1], 1);
        last.read(r, s.width[1], s.features);
    }
    void desks(int count) override { places.resize(count); }

    template <class V, class F>
    MOTION_INSIDE const Map& see(const Map& picture, int desk) {
        Desk& d = places[desk];
        Grid<T>& start = d.maps[5];
        start.size(picture.w, picture.h, 1);
        for (std::size_t i = 0; i < start.v.size(); ++i) start.v[i] = static_cast<T>(picture.v[i]);
        const Grid<T>* x = &start;
        std::size_t layer = 0;
        Grid<T>& quarter = d.maps[4];
        for (int stage = 0; stage < 3; ++stage) {
            Grid<T>* y = stage == 1 ? &quarter : &d.maps[stage / 2];
            convolve<V>(convs[layer++], *x, *y, d.scratch, true);
            for (int b = 0; b < blocks[stage]; ++b) {
                convolve<V>(convs[layer++], *y, d.maps[2], d.scratch, true);
                convolve<V>(convs[layer++], d.maps[2], d.maps[3], d.scratch, false);
                T* to = y->v.data();
                const T* add = d.maps[3].v.data();
                for (std::size_t i = 0; i < y->v.size(); ++i) {
                    const T sum = to[i] + add[i];
                    to[i] = sum > T(0) ? sum : T(0);
                }
            }
            x = y;
        }
        Grid<T>& small = d.maps[2];
        small.size(x->w, x->h, up.out);
        times<V>(up, x->v.data(), x->w * x->h, x->c, small.v.data(), small.c);
        for (int j = 0; j < quarter.h; ++j) {
            const float fy = (j + 0.5f) * 0.5f - 0.5f;
            const int y0 = std::max(0, static_cast<int>(std::floor(fy)));
            const int y1 = std::min(small.h - 1, static_cast<int>(std::floor(fy)) + 1);
            const float b = fy - std::floor(fy);
            for (int i = 0; i < quarter.w; ++i) {
                const float fx = (i + 0.5f) * 0.5f - 0.5f;
                const int x0 = std::max(0, static_cast<int>(std::floor(fx)));
                const int x1 = std::min(small.w - 1, static_cast<int>(std::floor(fx)) + 1);
                const float a = fx - std::floor(fx);
                const T *p = small.at(x0, y0), *q = small.at(x1, y0), *r = small.at(x0, y1), *s = small.at(x1, y1);
                const T wp = static_cast<T>((1 - a) * (1 - b)), wq = static_cast<T>(a * (1 - b)), wr = static_cast<T>((1 - a) * b), ws = static_cast<T>(a * b);
                T* o = quarter.at(i, j);
                for (int k = 0; k < quarter.c; ++k) o[k] += wp * p[k] + wq * q[k] + wr * r[k] + ws * s[k];
            }
        }
        Grid<T>& smooth = d.maps[3];
        convolve<V>(convs[layer], quarter, smooth, d.scratch, true);
        small.size(smooth.w, smooth.h, last.out);
        times<V>(last, smooth.v.data(), smooth.w * smooth.h, smooth.c, small.v.data(), small.c);
        d.done.size(small.w, small.h, small.c);
        for (int i = 0; i < small.w * small.h; ++i) {
            const T* from = small.v.data() + static_cast<std::size_t>(i) * small.c;
            float* p = d.done.v.data() + static_cast<std::size_t>(i) * small.c;
            for (int k = 0; k < small.c; ++k) p[k] = static_cast<float>(from[k]);
            const float scale = 1.0f / std::max(1e-4f, std::sqrt(together<F>(p, p, small.c)));
            for (int k = 0; k < small.c; ++k) p[k] *= scale;
        }
        return d.done;
    }
};

struct PlainEyes final : EyesOf<float> {
    const Map& look(const Map& picture, int desk) override { return see<Four, Four>(picture, desk); }
};
#ifdef MOTION_WIDE
struct BetterEyes final : EyesOf<float> {
    MOTION_WIDE const Map& look(const Map& picture, int desk) override { return see<Eight, Eight>(picture, desk); }
};
#elif defined(MOTION_HALF)
struct BetterEyes final : EyesOf<Half> {
    MOTION_HALF const Map& look(const Map& picture, int desk) override { return see<Halves, Four>(picture, desk); }
};
#else
using BetterEyes = PlainEyes;
#endif

struct Model {
    Shape s;
    std::unique_ptr<Eyes> eyes;
    Dense corr_in;
    Dense corr_out;
    Dense age;
    Dense vote;
    Dense token;
    std::vector<Layer> layers;
    Norm out_norm;
    Dense out;
    Dense find_in;
    std::vector<Conv<float>> find;

    Model(const std::uint8_t* data, std::size_t size) {
        Reader r{data, size};
        if (r.whole() != 0x54504d41 || r.whole() != 5) throw std::invalid_argument("not a tracking model");
        int n[29];
        for (int& v : n) v = r.whole();
        s = {n[0], n[1], n[2], n[3], n[4], n[5], n[6], n[7], n[8], n[9], n[10], {n[11], n[12], n[13]}, {n[14], n[15], n[16]}, n[17], n[18], n[19], {n[20], n[21], n[22], n[23], n[24], n[25], n[26], n[27]}, n[28]};
        const bool sane = s.zooms >= 2 && s.zooms <= 6 && s.rounds >= 1 && s.rounds <= 8 && s.size > 0 && s.size <= 1024 && s.layers >= 0 && s.layers <= 8 &&
            s.corr > 0 && s.corr <= 512 && s.hidden > 0 && s.hidden <= 1024 && s.radius > 0 && s.radius <= 6 && s.look_radius >= 0 && s.look_radius <= 3 && s.look_step > 0 && s.look_step <= 8 &&
            s.memory > 0 && s.memory <= 256 && s.heads > 0 && s.size % s.heads == 0 && s.features > 0 && s.features <= 256 && s.looks >= 3 && s.looks <= most_looks && s.find_width > 0 && s.find_width <= 256 && (s.first_apart == 0 || s.first_apart == 1);
        if (!sane) throw std::invalid_argument("damaged tracking model");
        for (int i = 0; i < 3; ++i) if (s.width[i] < 1 || s.width[i] > 512 || s.blocks[i] < 0 || s.blocks[i] > 16) throw std::invalid_argument("damaged tracking model");
        for (int i = 0; i + 1 < most_looks; ++i) if (s.gaps[i] < 0 || s.gaps[i] > 96 || (i == 0 && s.gaps[i] != 0)) throw std::invalid_argument("damaged tracking model");
        if (better_chip()) eyes = std::make_unique<BetterEyes>();
        else eyes = std::make_unique<PlainEyes>();
        eyes->read(r, s);
        const int window = (2 * s.radius + 1) * (2 * s.radius + 1);
        const int look = (2 * s.look_radius + 1) * (2 * s.look_radius + 1);
        corr_in.read(r, window * look, s.hidden);
        corr_out.read(r, s.hidden, s.corr);
        age.read(r, 2, s.zooms * s.corr);
        vote.read(r, s.zooms * s.corr, 1);
        token.read(r, s.token_size(), s.size);
        layers.resize(s.layers);
        for (Layer& l : layers) {
            l.before.read(r, s.size);
            l.ask.read(r, s.size, 3 * s.size);
            l.give.read(r, s.size, s.size);
            l.middle.read(r, s.size);
            l.wide.read(r, s.size, 3 * s.size);
            l.narrow.read(r, 3 * s.size, s.size);
        }
        out_norm.read(r, s.size);
        out.read(r, s.size, 4);
        find_in.read(r, look * find_looks * 2, s.find_width);
        for (int i = 0; i < 3; ++i) {
            find.emplace_back();
            find.back().read(r, s.find_width, i < 2 ? s.find_width : 1, 1);
        }
        if (r.at != size) throw std::invalid_argument("damaged tracking model");
    }
};

struct Cores {
    int count = 0;
#ifdef __ANDROID__
    cpu_set_t fast;
    bool uneven = false;

    Cores() {
        std::array<long, 32> speed{};
        long low = 0, high = 0;
        for (int i = 0; i < static_cast<int>(speed.size()); ++i) {
            char path[80];
            std::snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu%d/cpufreq/cpuinfo_max_freq", i);
            std::FILE* file = std::fopen(path, "r");
            if (file == nullptr) continue;
            if (std::fscanf(file, "%ld", &speed[i]) != 1) speed[i] = 0;
            std::fclose(file);
            if (speed[i] <= 0) continue;
            low = low == 0 ? speed[i] : std::min(low, speed[i]);
            high = std::max(high, speed[i]);
        }
        CPU_ZERO(&fast);
        for (int i = 0; i < static_cast<int>(speed.size()); ++i) {
            if (speed[i] <= 0 || speed[i] * 2 < low + high) continue;
            CPU_SET(i, &fast);
            ++count;
        }
        uneven = high > low && count > 1;
        if (!uneven) count = static_cast<int>(std::thread::hardware_concurrency());
    }
#else
    Cores() : count(static_cast<int>(std::thread::hardware_concurrency())) {}
#endif
};

const Cores& cores() {
    static const Cores all;
    return all;
}

struct OnFastCores {
#ifdef __ANDROID__
    cpu_set_t before;
    bool moved = false;

    OnFastCores() {
        if (!cores().uneven || sched_getaffinity(0, sizeof(before), &before) != 0) return;
        moved = sched_setaffinity(0, sizeof(cores().fast), &cores().fast) == 0;
    }
    ~OnFastCores() {
        if (moved) sched_setaffinity(0, sizeof(before), &before);
    }
    OnFastCores(const OnFastCores&) = delete;
    OnFastCores& operator=(const OnFastCores&) = delete;
#else
    OnFastCores() {}
#endif
};

class Crew {
public:
    explicit Crew(int helpers) {
        for (int i = 0; i < helpers; ++i) threads_.emplace_back([this, i] { wait(i + 1); });
    }
    ~Crew() {
        {
            std::lock_guard<std::mutex> lock(mutex_);
            stop_ = true;
        }
        start_.notify_all();
        for (std::thread& t : threads_) t.join();
    }
    int size() const { return static_cast<int>(threads_.size()) + 1; }

    void run(int count, void (*job)(void*, int, int), void* context) {
        if (threads_.empty() || count < 2) {
            for (int i = 0; i < count; ++i) job(context, i, 0);
            return;
        }
        {
            std::lock_guard<std::mutex> lock(mutex_);
            job_ = job;
            context_ = context;
            count_ = count;
            next_ = 0;
            busy_ = static_cast<int>(threads_.size());
            ++round_;
        }
        start_.notify_all();
        work(0);
        std::unique_lock<std::mutex> lock(mutex_);
        done_.wait(lock, [this] { return busy_ == 0; });
    }

private:
    void work(int worker) {
        for (int i = next_++; i < count_; i = next_++) job_(context_, i, worker);
    }
    void wait(int worker) {
        const OnFastCores here;
        unsigned seen = 0;
        while (true) {
            {
                std::unique_lock<std::mutex> lock(mutex_);
                start_.wait(lock, [&] { return stop_ || round_ != seen; });
                if (stop_) return;
                seen = round_;
            }
            work(worker);
            std::lock_guard<std::mutex> lock(mutex_);
            if (--busy_ == 0) done_.notify_one();
        }
    }

    std::mutex mutex_;
    std::condition_variable start_;
    std::condition_variable done_;
    std::vector<std::thread> threads_;
    void (*job_)(void*, int, int) = nullptr;
    void* context_ = nullptr;
    std::atomic<int> next_{0};
    int count_ = 0;
    int busy_ = 0;
    unsigned round_ = 0;
    bool stop_ = false;
};

int helpers() {
    return std::clamp(cores().count, 1, 4) - 1;
}

struct View {
    Map map;
    int left = 0;
    int top = 0;
};

void sample(const View& view, float x, float y, float* out) {
    const Map& m = view.map;
    x -= view.left;
    y -= view.top;
    const float fx = std::floor(x), fy = std::floor(y);
    std::memset(out, 0, sizeof(float) * m.c);
    if (!(fx >= -1.0f && fy >= -1.0f && fx < m.w && fy < m.h)) return;
    const int ix = static_cast<int>(fx), iy = static_cast<int>(fy);
    const float a = x - fx, b = y - fy;
    for (int k = 0; k < 4; ++k) {
        const int px = ix + (k & 1), py = iy + (k >> 1);
        if (px < 0 || py < 0 || px >= m.w || py >= m.h) continue;
        const float w = ((k & 1) ? a : 1 - a) * ((k >> 1) ? b : 1 - b);
        const float* p = m.at(px, py);
        for (int c = 0; c < m.c; ++c) out[c] += w * p[c];
    }
}

float cell(float x, int zoom) { return ((x + 0.5f) / static_cast<float>(1 << zoom) - 0.5f) / 4.0f; }

constexpr int fresh = 10;
constexpr int old = 8;
constexpr int kept = fresh + old;
constexpr int rare = 6;
constexpr float seek_below = 0.5f;
constexpr float share_needed = 0.3f;
constexpr float far_needed = 24.0f;
constexpr float good_enough = 0.6f;
constexpr float hint_enough = 0.25f;
constexpr float hint_reach = 48.0f;
constexpr int try_again = 3;
constexpr float same_place = 8.0f;

struct Track {
    std::vector<float> first;
    std::array<std::vector<float>, kept> ring;
    std::array<int, kept> frame;
    std::vector<float> keys;
    std::vector<float> values;
    std::vector<NetPoint> before;
    std::vector<View> views;
    int memory_count = 0;
    int memory_at = 0;
    NetPoint now;
    NetPoint found;
    std::vector<float> spare_keys;
    std::vector<float> spare_values;
    std::vector<NetPoint> spare_before;
    struct Miss {
        float x = 0.0f;
        float y = 0.0f;
        int frame = -1;
    };
    std::array<Miss, 9> misses;
};

}

struct Net::State {
    Model model;
    std::vector<Track> tracks;
    std::vector<View> whole;
    std::vector<Map> pictures;
    Crew crew{helpers()};
    std::vector<Map> crops{static_cast<std::size_t>(crew.size())};
    Scratch<float> scratch;
    int time = 0;
    int fine_width = 0;
    int fine_height = 0;
    std::vector<float> window, matches, hidden, corr, token, layer;
    std::vector<NetPoint> guesses;
    Map votes, seen, seen2;

    State(const std::uint8_t* data, std::size_t size, int points) : model(data, size), tracks(points) {
        const Shape& s = model.s;
        const std::size_t look = static_cast<std::size_t>(s.zooms) * look_count() * s.features;
        for (Track& t : tracks) {
            t.first.resize(look);
            for (std::vector<float>& r : t.ring) r.resize(look);
            t.keys.resize(static_cast<std::size_t>(s.rounds) * s.layers * s.memory * s.size);
            t.values.resize(t.keys.size());
            t.before.resize(s.rounds);
            t.spare_keys.resize(static_cast<std::size_t>(s.rounds) * s.layers * s.size);
            t.spare_values.resize(t.spare_keys.size());
            t.spare_before.resize(s.rounds);
            t.views.resize(s.zooms);
            t.frame.fill(-1);
        }
        model.eyes->desks(crew.size());
        whole.resize(s.zooms);
        wishes.reserve(static_cast<std::size_t>(s.zooms) * (points + 1));
        pictures.resize(s.zooms);
        window.resize(static_cast<std::size_t>(s.zooms) * window_count() * s.features);
        matches.resize(static_cast<std::size_t>(s.looks) * s.zooms * window_count() * look_count());
        hidden.resize(static_cast<std::size_t>(s.looks) * s.zooms * s.hidden);
        corr.resize(static_cast<std::size_t>(s.looks) * s.zooms * s.corr);
        token.resize(static_cast<std::size_t>(s.token_size()) + 8 * static_cast<std::size_t>(s.size));
        layer.resize(static_cast<std::size_t>(8) * s.size);
        guesses.resize(points);
    }

    int coarse() const { return model.s.zooms - 2; }
    int look_count() const { return (2 * model.s.look_radius + 1) * (2 * model.s.look_radius + 1); }
    int window_count() const { return (2 * model.s.radius + 1) * (2 * model.s.radius + 1); }

    const View& view(const Track& t, int zoom) const { return zoom < crop_zooms ? t.views[zoom] : whole[zoom]; }

    void remember(const Track& t, NetPoint p, std::vector<float>& out) const {
        const Shape& s = model.s;
        float* o = out.data();
        for (int z = 0; z < s.zooms; ++z) {
            const float cx = cell(p.x, z), cy = cell(p.y, z);
            for (int j = -s.look_radius; j <= s.look_radius; ++j) {
                for (int i = -s.look_radius; i <= s.look_radius; ++i, o += s.features) sample(view(t, z), cx + i * s.look_step, cy + j * s.look_step, o);
            }
        }
    }

    void see(const float* picture, int width, int height) {
        const Shape& s = model.s;
        fine_width = width;
        fine_height = height;
        pictures[0].size(width, height, 1);
        std::copy(picture, picture + static_cast<std::size_t>(width) * height, pictures[0].v.begin());
        for (int z = 1; z < s.zooms; ++z) {
            const Map& a = pictures[z - 1];
            Map& b = pictures[z];
            b.size(a.w / 2, a.h / 2, 1);
            for (int y = 0; y < b.h; ++y) {
                for (int x = 0; x < b.w; ++x) *b.at(x, y) = 0.25f * (*a.at(2 * x, 2 * y) + *a.at(2 * x + 1, 2 * y) + *a.at(2 * x, 2 * y + 1) + *a.at(2 * x + 1, 2 * y + 1));
            }
        }
    }

    int crop_zooms = model.s.zooms - (tracks.size() == 1 ? 1 : 2);
    int seen_whole = -1;
    int crop_size = 96;

    struct Wish {
        int track = -1;
        int zoom = 0;
        NetPoint at;
    };
    std::vector<Wish> wishes;

    static void job(void* context, int task, int worker) { static_cast<State*>(context)->draw(static_cast<State*>(context)->wishes[task], worker); }

    void draw(const Wish& wish, int worker) {
        Map& crop = crops[worker];
        const int z = wish.zoom;
        const Map& full = pictures[z];
        if (wish.track < 0) {
            whole[z].map = model.eyes->look(full, worker);
            return;
        }
        View& view = tracks[wish.track].views[z];
        const int w = std::min(crop_size, full.w), h = std::min(crop_size, full.h);
        const float zoom = static_cast<float>(1 << z);
        const float px = (wish.at.x + 0.5f) / zoom - 0.5f, py = (wish.at.y + 0.5f) / zoom - 0.5f;
        const int x0 = std::clamp(static_cast<int>(std::floor((px - w / 2) / 8.0f + 0.5f)) * 8, 0, full.w - w);
        const int y0 = std::clamp(static_cast<int>(std::floor((py - h / 2) / 8.0f + 0.5f)) * 8, 0, full.h - h);
        crop.size(w, h, 1);
        for (int y = 0; y < h; ++y) std::copy(full.at(x0, y0 + y), full.at(x0, y0 + y) + w, crop.at(0, y));
        view.map = model.eyes->look(crop, worker);
        view.left = x0 / 4;
        view.top = y0 / 4;
    }

    bool covers(const View& view, int zoom, NetPoint at) const {
        constexpr float margin = 7.0f;
        const float x = cell(at.x, zoom), y = cell(at.y, zoom);
        const float right = static_cast<float>(view.left + view.map.w - 1), bottom = static_cast<float>(view.top + view.map.h - 1);
        const float last_x = static_cast<float>(pictures[zoom].w / 4 - 1), last_y = static_cast<float>(pictures[zoom].h / 4 - 1);
        return (view.left == 0 || x - margin >= view.left) && (view.top == 0 || y - margin >= view.top) &&
            (right >= last_x || x + margin <= right) && (bottom >= last_y || y + margin <= bottom);
    }

    void follow(Track& t, NetPoint at) {
        wishes.clear();
        const int index = static_cast<int>(&t - tracks.data());
        for (int z = 0; z < crop_zooms; ++z) if (!covers(t.views[z], z, at)) wishes.push_back({index, z, at});
        if (!wishes.empty()) crew.run(static_cast<int>(wishes.size()), job, this);
    }

    float (*dot)(const float*, const float*, int) = kernels().dot;

    void token_of(const Track& t, const float* const* looks, const float (*meta)[2], NetPoint x, NetPoint start, NetPoint previous, const float* logits) {
        const Shape& s = model.s;
        const int windows = window_count(), marks = look_count();
        float* w = window.data();
        for (int z = 0; z < s.zooms; ++z) {
            const float cx = cell(x.x, z), cy = cell(x.y, z);
            for (int j = -s.radius; j <= s.radius; ++j) {
                for (int i = -s.radius; i <= s.radius; ++i, w += s.features) sample(view(t, z), cx + i, cy + j, w);
            }
        }
        for (int m = 0; m < s.looks; ++m) {
            for (int z = 0; z < s.zooms; ++z) {
                const float* a = window.data() + static_cast<std::size_t>(z) * windows * s.features;
                const float* b = looks[m] + static_cast<std::size_t>(z) * marks * s.features;
                float* o = matches.data() + (static_cast<std::size_t>(m) * s.zooms + z) * windows * marks;
                for (int i = 0; i < windows; ++i) {
                    for (int k = 0; k < marks; ++k) {
                        const float* p = a + static_cast<std::size_t>(i) * s.features;
                        const float* q = b + static_cast<std::size_t>(k) * s.features;
                        *o++ = dot(p, q, s.features);
                    }
                }
            }
        }
        const int rows = s.looks * s.zooms;
        multiply(model.corr_in, matches.data(), rows, windows * marks, hidden.data(), s.hidden);
        gelu(hidden.data(), rows * s.hidden);
        multiply(model.corr_out, hidden.data(), rows, s.hidden, corr.data(), s.corr);
        const int wide = s.zooms * s.corr;
        float votes_[most_looks];
        float top = -1e30f;
        for (int m = 0; m < s.looks; ++m) {
            float* c = corr.data() + static_cast<std::size_t>(m) * wide;
            float* extra = layer.data();
            if (static_cast<int>(layer.size()) < wide) layer.resize(wide), extra = layer.data();
            multiply(model.age, meta[m], 1, 2, extra, wide);
            for (int i = 0; i < wide; ++i) c[i] += extra[i];
            multiply(model.vote, c, 1, wide, votes_ + m, 1);
            top = std::max(top, votes_[m]);
        }
        float sum = 0.0f;
        for (int m = 0; m < s.looks; ++m) sum += votes_[m] = std::exp(votes_[m] - top);
        float* o = token.data();
        for (int i = 0; i < wide; ++i) {
            float v = 0.0f;
            for (int m = 0; m < s.looks; ++m) v += votes_[m] / sum * corr[static_cast<std::size_t>(m) * wide + i];
            o[i] = v;
        }
        o += wide;
        if (s.first_apart) {
            std::copy(corr.begin(), corr.begin() + wide, o);
            o += wide;
        }
        const float moves[2][2] = {{(x.x - previous.x) / 16.0f, (x.y - previous.y) / 16.0f}, {(x.x - start.x) / 16.0f, (x.y - start.y) / 16.0f}};
        for (const auto& d : moves) {
            o[0] = d[0];
            o[1] = d[1];
            for (int a = 0; a < 2; ++a) {
                for (int f = 0; f < 6; ++f) {
                    const float e = d[a] * static_cast<float>(1 << f) / 8.0f;
                    o[2 + a * 6 + f] = std::sin(e);
                    o[14 + a * 6 + f] = std::cos(e);
                }
            }
            o += 26;
        }
        o[0] = logits[0];
        o[1] = logits[1];
    }

    void think(Track& t, int round, float* h) {
        const Shape& s = model.s;
        const int d = s.size, per = d / s.heads;
        float* buffer = layer.data();
        if (layer.size() < static_cast<std::size_t>(8) * d) layer.resize(static_cast<std::size_t>(8) * d), buffer = layer.data();
        for (int l = 0; l < s.layers; ++l) {
            const Layer& a = model.layers[l];
            a.before.run(h, buffer);
            float* qkv = buffer + d;
            multiply(a.ask, buffer, 1, d, qkv, 3 * d);
            const std::size_t base = (static_cast<std::size_t>(round) * s.layers + l) * s.memory * d;
            std::copy(qkv + d, qkv + 2 * d, t.keys.begin() + base + static_cast<std::size_t>(t.memory_at) * d);
            std::copy(qkv + 2 * d, qkv + 3 * d, t.values.begin() + base + static_cast<std::size_t>(t.memory_at) * d);
            const int count = std::min(t.memory_count + 1, s.memory);
            float* mixed = buffer + 4 * d;
            std::fill(mixed, mixed + d, 0.0f);
            for (int head = 0; head < s.heads; ++head) {
                const float slope = std::ldexp(0.5f, -head);
                float weights[256];
                float best = -1e30f;
                for (int back = 0; back < count; ++back) {
                    const int slot = (t.memory_at - back + s.memory) % s.memory;
                    const float* key = t.keys.data() + base + static_cast<std::size_t>(slot) * d + head * per;
                    weights[back] = dot(qkv + head * per, key, per) / std::sqrt(static_cast<float>(per)) - back * slope;
                    best = std::max(best, weights[back]);
                }
                float total = 0.0f;
                for (int back = 0; back < count; ++back) total += weights[back] = std::exp(weights[back] - best);
                for (int back = 0; back < count; ++back) {
                    const int slot = (t.memory_at - back + s.memory) % s.memory;
                    const float* value = t.values.data() + base + static_cast<std::size_t>(slot) * d + head * per;
                    const float w = weights[back] / total;
                    for (int i = 0; i < per; ++i) mixed[head * per + i] += w * value[i];
                }
            }
            float* add = buffer + 5 * d;
            multiply(a.give, mixed, 1, d, add, d);
            for (int i = 0; i < d; ++i) h[i] += add[i];
            a.middle.run(h, buffer);
            multiply(a.wide, buffer, 1, d, buffer + d, 3 * d);
            gelu(buffer + d, 3 * d);
            multiply(a.narrow, buffer + d, 1, 3 * d, buffer + 4 * d, d);
            for (int i = 0; i < d; ++i) h[i] += buffer[4 * d + i];
        }
    }

    NetPoint walk(Track& t, NetPoint start, const float* const* looks, const float (*meta)[2], bool first) {
        const Shape& s = model.s;
        NetPoint x = start;
        float logits[2] = {0.0f, 0.0f};
        for (int k = 0; k < s.rounds; ++k) {
            const NetPoint previous = first ? x : t.before[k];
            t.spare_before[k] = x;
            follow(t, x);
            token_of(t, looks, meta, x, start, previous, logits);
            float* h = token.data() + s.token_size();
            multiply(model.token, token.data(), 1, model.token.in, h, s.size);
            think(t, k, h);
            float norm[1024];
            model.out_norm.run(h, norm);
            float d[panel];
            multiply(model.out, norm, 1, s.size, d, 4);
            x.x += d[0] * 8.0f;
            x.y += d[1] * 8.0f;
            logits[0] += d[2];
            logits[1] += d[3];
        }
        x.sure = sigmoid(logits[0]) * sigmoid(logits[1]);
        return x;
    }

    bool search(const float* const* looks, NetPoint& place) {
        const Shape& s = model.s;
        if (coarse() < crop_zooms && seen_whole != time) {
            wishes.assign(1, {-1, coarse(), {}});
            crew.run(1, job, this);
            seen_whole = time;
        }
        const int marks = look_count(), wide = 2 * find_looks * marks;
        const Map& near = whole[coarse()].map;
        const Map& wider = whole[coarse() + 1].map;
        votes.size(near.w, near.h, wide);
        seen.size(wider.w, wider.h, find_looks * marks);
        const auto compare = [&](const Map& m, int zoom, Map& out, int offset) {
            const int side = 2 * s.look_radius + 1;
            for (int y = 0; y < m.h; ++y) {
                for (int x = 0; x < m.w; ++x) {
                    float* o = out.at(x, y) + offset;
                    for (int l = 0; l < find_looks; ++l) {
                        const float* look = looks[l] + static_cast<std::size_t>(zoom) * marks * s.features;
                        for (int k = 0; k < marks; ++k, look += s.features) {
                            const int px = x + (k % side - s.look_radius) * s.look_step, py = y + (k / side - s.look_radius) * s.look_step;
                            *o++ = px >= 0 && py >= 0 && px < m.w && py < m.h ? dot(m.at(px, py), look, s.features) : 0.0f;
                        }
                    }
                }
            }
        };
        std::fill(votes.v.begin(), votes.v.end(), 0.0f);
        compare(near, coarse(), votes, 0);
        compare(wider, coarse() + 1, seen, 0);
        spread(seen, votes, find_looks * marks);
        Map& a = seen2;
        a.size(votes.w, votes.h, s.find_width);
        multiply(model.find_in, votes.v.data(), votes.w * votes.h, wide, a.v.data(), s.find_width);
        for (float& v : a.v) v = std::max(0.0f, v);
        kernels().convolve(model.find[0], a, votes, scratch, true);
        kernels().convolve(model.find[1], votes, a, scratch, true);
        kernels().convolve(model.find[2], a, votes, scratch, false);
        const int n = votes.w * votes.h;
        const float top = *std::max_element(votes.v.begin(), votes.v.begin() + n);
        const int best = static_cast<int>(std::max_element(votes.v.begin(), votes.v.begin() + n) - votes.v.begin());
        float total = 0.0f;
        for (int i = 0; i < n; ++i) total += std::exp(votes.v[i] - top);
        const int bx = best % votes.w, by = best / votes.w;
        float weight = 0.0f, cx = 0.0f, cy = 0.0f;
        for (int y = std::max(0, by - 1); y <= std::min(votes.h - 1, by + 1); ++y) {
            for (int x = std::max(0, bx - 1); x <= std::min(votes.w - 1, bx + 1); ++x) {
                const float w = std::exp(*votes.at(x, y) - top);
                weight += w;
                cx += w * x;
                cy += w * y;
            }
        }
        const float zoom = static_cast<float>(1 << coarse());
        place = {(cx / weight * 4.0f + 0.5f) * zoom - 0.5f, (cy / weight * 4.0f + 0.5f) * zoom - 0.5f, weight / total};
        return place.sure > share_needed;
    }

    static void spread(const Map& x, Map& y, int offset) {
        for (int j = 0; j < y.h; ++j) {
            const float fy = std::clamp((j + 0.5f) * x.h / y.h - 0.5f, 0.0f, x.h - 1.0f);
            const int y0 = static_cast<int>(fy), y1 = std::min(x.h - 1, y0 + 1);
            const float b = fy - y0;
            for (int i = 0; i < y.w; ++i) {
                const float fx = std::clamp((i + 0.5f) * x.w / y.w - 0.5f, 0.0f, x.w - 1.0f);
                const int x0 = static_cast<int>(fx), x1 = std::min(x.w - 1, x0 + 1);
                const float a = fx - x0;
                const float *p = x.at(x0, y0), *q = x.at(x1, y0), *r = x.at(x0, y1), *s = x.at(x1, y1);
                float* o = y.at(i, j) + offset;
                for (int c = 0; c < x.c; ++c) o[c] = (1 - b) * ((1 - a) * p[c] + a * q[c]) + b * ((1 - a) * r[c] + a * s[c]);
            }
        }
    }

    struct Memory {
        const float* looks[most_looks];
        float meta[most_looks][2];
    };

    Memory recall(const Track& t) const {
        const Shape& s = model.s;
        Memory m;
        m.looks[0] = t.first.data();
        m.meta[0][0] = std::log1p(static_cast<float>(time)) / 3.0f;
        m.meta[0][1] = 1.0f;
        const int newest = *std::max_element(t.frame.begin(), t.frame.end());
        for (int l = 1; l < s.looks; ++l) {
            int slot = -1;
            for (int i = 0; i < kept; ++i) if (newest >= 0 && t.frame[i] >= 0 && t.frame[i] <= newest - s.gaps[l - 1] && (slot < 0 || t.frame[i] > t.frame[slot])) slot = i;
            m.looks[l] = slot < 0 ? t.first.data() : t.ring[slot].data();
            m.meta[l][0] = std::log1p(static_cast<float>(time - (slot < 0 ? 0 : t.frame[slot]))) / 3.0f;
            m.meta[l][1] = slot < 0 ? 1.0f : 0.0f;
        }
        return m;
    }

    bool better(Track& t, const Memory& m, NetPoint place, float enough, float reach) {
        const int rounds = model.s.rounds;
        keep_thoughts(t);
        std::copy_n(t.spare_before.begin(), rounds, seconds.begin());
        const NetPoint other = walk(t, place, m.looks, m.meta, false);
        if (other.sure > t.found.sure && other.sure > enough && std::hypot(other.x - place.x, other.y - place.y) < reach) {
            t.found = other;
            return true;
        }
        restore_thoughts(t);
        std::copy_n(seconds.begin(), rounds, t.spare_before.begin());
        return false;
    }

    void refine(Track& t, bool first) {
        const Shape& s = model.s;
        const Memory m = recall(t);
        t.found = walk(t, t.now, m.looks, m.meta, first);
        if (first || t.found.sure >= seek_below) return;
        const float* const sets[3][find_looks] = {{m.looks[0], m.looks[1], m.looks[2]}, {m.looks[0], m.looks[s.looks - 2], m.looks[s.looks - 1]}, {m.looks[0], m.looks[0], m.looks[0]}};
        NetPoint tried[4] = {t.found};
        int count = 1;
        for (const auto& set : sets) {
            NetPoint place;
            bool fresh_place = search(set, place);
            for (int i = 0; i < count; ++i) fresh_place = fresh_place && std::hypot(place.x - tried[i].x, place.y - tried[i].y) > far_needed;
            Track::Miss* oldest = &t.misses[0];
            for (Track::Miss& miss : t.misses) {
                if (miss.frame >= 0 && time - miss.frame < try_again && std::hypot(place.x - miss.x, place.y - miss.y) < same_place) fresh_place = false;
                if (miss.frame < oldest->frame) oldest = &miss;
            }
            if (!fresh_place) continue;
            tried[count++] = place;
            if (!better(t, m, place, good_enough, 1e9f)) *oldest = {place.x, place.y, time};
        }
    }

    void hint(int point, NetPoint place) {
        Track& t = tracks[point];
        if (time == 0 || t.found.sure >= seek_below) return;
        if (!better(t, recall(t), place, hint_enough, hint_reach)) return;
        t.found.sure = std::max(t.found.sure, seek_below);
        guesses[point] = t.found;
    }

    void settle(Track& t) {
        const Shape& s = model.s;
        std::copy(t.spare_before.begin(), t.spare_before.end(), t.before.begin());
        t.memory_at = (t.memory_at + 1) % s.memory;
        t.memory_count = std::min(t.memory_count + 1, s.memory);
    }

    std::array<NetPoint, 8> seconds{};

    void keep_thoughts(Track& t) const {
        const Shape& s = model.s;
        for (int k = 0; k < s.rounds * s.layers; ++k) {
            const std::size_t from = (static_cast<std::size_t>(k) * s.memory + t.memory_at) * s.size;
            std::copy_n(t.keys.begin() + from, s.size, t.spare_keys.begin() + static_cast<std::size_t>(k) * s.size);
            std::copy_n(t.values.begin() + from, s.size, t.spare_values.begin() + static_cast<std::size_t>(k) * s.size);
        }
    }
    void restore_thoughts(Track& t) const {
        const Shape& s = model.s;
        for (int k = 0; k < s.rounds * s.layers; ++k) {
            const std::size_t to = (static_cast<std::size_t>(k) * s.memory + t.memory_at) * s.size;
            std::copy_n(t.spare_keys.begin() + static_cast<std::size_t>(k) * s.size, s.size, t.keys.begin() + to);
            std::copy_n(t.spare_values.begin() + static_cast<std::size_t>(k) * s.size, s.size, t.values.begin() + to);
        }
    }

    int warm_width = 0;
    int warm_height = 0;

    void warm() {
        const float* looks[find_looks];
        for (const float*& l : looks) l = tracks[0].first.data();
        NetPoint place;
        search(looks, place);
        for (std::size_t i = 0; i < crops.size(); ++i) {
            crops[i].size(std::min(crop_size, pictures[0].w), std::min(crop_size, pictures[0].h), 1);
            model.eyes->look(crops[i], static_cast<int>(i));
            model.eyes->look(pictures[coarse()], static_cast<int>(i));
        }
        warm_width = fine_width;
        warm_height = fine_height;
    }

    const NetPoint* look(const float* picture, int width, int height, const NetPoint* start) {
        const OnFastCores here;
        const bool first = time == 0;
        if (first) for (std::size_t i = 0; i < tracks.size(); ++i) tracks[i].now = start[i];
        see(picture, width, height);
        wishes.clear();
        for (int z = crop_zooms; z < model.s.zooms; ++z) wishes.push_back({-1, z, {}});
        for (std::size_t i = 0; i < tracks.size(); ++i) for (int z = 0; z < crop_zooms; ++z) wishes.push_back({static_cast<int>(i), z, tracks[i].now});
        crew.run(static_cast<int>(wishes.size()), job, this);
        if (first) for (Track& t : tracks) remember(t, t.now, t.first);
        if (first && (warm_width != width || warm_height != height)) warm();
        for (std::size_t i = 0; i < tracks.size(); ++i) {
            Track& t = tracks[i];
            refine(t, first);
            if (first) t.found = {start[i].x, start[i].y, 1.0f};
            guesses[i] = t.found;
        }
        return guesses.data();
    }

    void keep(int point, NetPoint place, bool good) {
        Track& t = tracks[point];
        t.now.x = std::clamp(place.x, -24.0f, fine_width + 24.0f);
        t.now.y = std::clamp(place.y, -24.0f, fine_height + 24.0f);
        if (good && time > 0) {
            const std::size_t slot = std::min_element(t.frame.begin(), t.frame.begin() + fresh) - t.frame.begin();
            const int leaving = t.frame[slot];
            const int newest = *std::max_element(t.frame.begin() + fresh, t.frame.end());
            if (leaving >= 0 && leaving - newest >= rare) {
                const std::size_t place_ = std::min_element(t.frame.begin() + fresh, t.frame.end()) - t.frame.begin();
                std::swap(t.ring[place_], t.ring[slot]);
                t.frame[place_] = leaving;
            }
            follow(t, t.now);
            remember(t, t.now, t.ring[slot]);
            t.frame[slot] = time;
        }
    }

    void skip(int point, NetPoint place) noexcept {
        Track& t = tracks[point];
        t.now = place;
        for (NetPoint& p : t.before) p = place;
    }

    void next() noexcept {
        for (Track& t : tracks) settle(t);
        ++time;
    }

    void reset() noexcept {
        time = 0;
        for (Track& t : tracks) {
            t.frame.fill(-1);
            t.memory_count = 0;
            t.memory_at = 0;
            seen_whole = -1;
            t.misses.fill({});
        }
    }
};

Net::Net(const std::uint8_t* model, std::size_t size, int points) : state_(new State(model, size, points)) {}
Net::~Net() = default;
Net::Net(Net&&) noexcept = default;
Net& Net::operator=(Net&&) noexcept = default;
void Net::reset() noexcept { state_->reset(); }
const NetPoint* Net::look(const float* picture, int width, int height, const NetPoint* start) { return state_->look(picture, width, height, start); }
void Net::keep(int point, NetPoint place, bool good) { state_->keep(point, place, good); }
void Net::hint(int point, NetPoint place) { state_->hint(point, place); }
void Net::skip(int point, NetPoint place) noexcept { state_->skip(point, place); }
void Net::next() noexcept { state_->next(); }
bool Net::quick() noexcept { return better_chip(); }

}
