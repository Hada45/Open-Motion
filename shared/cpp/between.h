#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <vector>

#include "net.h"

namespace between {

typedef float Four __attribute__((vector_size(16)));

inline Four colours(uint32_t argb) {
    return Four{static_cast<float>((argb >> 16) & 0xFF), static_cast<float>((argb >> 8) & 0xFF), static_cast<float>(argb & 0xFF), 0.f};
}

inline uint32_t whole(float v) { return static_cast<uint32_t>(std::clamp(static_cast<int>(std::lround(v)), 0, 255)); }

struct Column {
    int left, right;
    float share;
};

inline Column column(int at, int size, int count) {
    const float x = std::clamp((at + 0.5f) * (static_cast<float>(count) / size) - 0.5f, 0.f, static_cast<float>(count - 1));
    const int left = static_cast<int>(x);
    return {left, std::min(left + 1, count - 1), x - left};
}

inline Four picture(const uint32_t *argb, int w, int h, float x, float y) {
    const int x0 = static_cast<int>(std::floor(x)), y0 = static_cast<int>(std::floor(y));
    const float a = x - x0, b = y - y0;
    const int left = std::clamp(x0, 0, w - 1), right = std::clamp(x0 + 1, 0, w - 1);
    const uint32_t *upper = argb + static_cast<size_t>(std::clamp(y0, 0, h - 1)) * w;
    const uint32_t *lower = argb + static_cast<size_t>(std::clamp(y0 + 1, 0, h - 1)) * w;
    const Four top = colours(upper[left]) * (1 - a) + colours(upper[right]) * a;
    const Four bottom = colours(lower[left]) * (1 - a) + colours(lower[right]) * a;
    return (top * (1 - b) + bottom * b) * (1 / 255.f);
}

inline void rows(const ncnn::Mat &flow, const ncnn::Mat &mask, int nw, int nh, const uint32_t *first, const uint32_t *second, uint32_t *out,
                 int width, int height, float t, int from, int to) {
    const float sx = static_cast<float>(width) / nw, sy = static_cast<float>(height) / nh;
    std::vector<Column> columns(width);
    for (int x = 0; x < width; x++) columns[x] = column(x, width, nw);
    const ncnn::Mat planes[5] = {flow.channel(0), flow.channel(1), flow.channel(2), flow.channel(3), mask.channel(0)};
    for (int y = from; y < to; y++) {
        const Column line = column(y, height, nh);
        const float *upper[5], *lower[5];
        for (int c = 0; c < 5; c++) {
            upper[c] = planes[c].row(line.left);
            lower[c] = planes[c].row(line.right);
        }
        for (int x = 0; x < width; x++) {
            const Column &at = columns[x];
            const auto read = [&](int c) {
                return (upper[c][at.left] * (1 - at.share) + upper[c][at.right] * at.share) * (1 - line.share) +
                       (lower[c][at.left] * (1 - at.share) + lower[c][at.right] * at.share) * line.share;
            };
            const float share = read(4);
            const Four a = picture(first, width, height, x + read(0) * sx, y + read(1) * sy);
            const Four b = picture(second, width, height, x + read(2) * sx, y + read(3) * sy);
            const Four mixed = (a * share + b * (1 - share)) * 255.f;
            const size_t i = static_cast<size_t>(y) * width + x;
            const float alpha = static_cast<float>(first[i] >> 24) * (1 - t) + static_cast<float>(second[i] >> 24) * t;
            out[i] = whole(alpha) << 24 | whole(mixed[0]) << 16 | whole(mixed[1]) << 8 | whole(mixed[2]);
        }
    }
}

inline bool finite(const ncnn::Mat &plane, int w, int h) {
    constexpr uint32_t Huge = 0x7F800000u;
    uint32_t bad = 0;
    for (int y = 0; y < h; y++) {
        const float *row = plane.row(y);
        for (int x = 0; x < w; x++) {
            uint32_t bits;
            std::memcpy(&bits, row + x, sizeof bits);
            bad |= (bits & Huge) == Huge;
        }
    }
    return bad == 0;
}

struct Picture {
    ncnn::Mat pixels, input, seen;

    bool is(const uint32_t *argb, size_t count, int w, int h) const {
        return !pixels.empty() && !input.empty() && static_cast<size_t>(pixels.w) == count && input.w == w && input.h == h &&
               std::memcmp(pixels.data, argb, count * sizeof(uint32_t)) == 0;
    }
};

struct Pair {
    Picture held[2];
    int heads[2] = {-1, -1};

    void open(const ncnn::Net &net) {
        const auto &blobs = net.blobs();
        std::vector<int> needs(blobs.size());
        for (const ncnn::Layer *layer : net.layers()) {
            int from = 0;
            for (int bottom : layer->bottoms) from |= needs[bottom];
            for (int top : layer->tops) {
                if (layer->type == "Input") from = blobs[top].name == "in0" ? 1 : blobs[top].name == "in1" ? 2 : 4;
                needs[top] = from;
            }
            if ((layer->type == "Convolution" || layer->type == "Deconvolution") && (from == 1 || from == 2)) heads[from - 1] = layer->tops[0];
        }
        if (heads[0] < 0 || heads[1] < 0) heads[0] = heads[1] = -1;
    }

    template <class Shrink>
    bool hold(const uint32_t *first, const uint32_t *second, int width, int height, int w, int h, const Shrink &shrink) {
        const size_t count = static_cast<size_t>(width) * height;
        const uint32_t *wanted[2] = {first, second};
        if (held[1].is(first, count, w, h) && !held[0].is(first, count, w, h)) std::swap(held[0], held[1]);
        for (int k = 0; k < 2; k++) {
            if (held[k].is(wanted[k], count, w, h)) continue;
            held[k] = Picture();
            held[k].input.create(w, h, 3);
            if (held[k].input.empty()) return false;
            held[k].input.fill(0.f);
            shrink(held[k].input, wanted[k]);
            held[k].pixels.create(static_cast<int>(count));
            if (!held[k].pixels.empty()) std::memcpy(held[k].pixels.data, wanted[k], count * sizeof(uint32_t));
        }
        return true;
    }

    bool run(ncnn::Extractor &ex, const ncnn::Mat &step, bool keep, int flowBlob, int maskBlob, ncnn::Mat &flow, ncnn::Mat &mask) {
        if (ex.input("in0", held[0].input) != 0 || ex.input("in1", held[1].input) != 0 || ex.input("in2", step) != 0) return false;
        for (int k = 0; k < 2 && keep && heads[k] >= 0; k++) {
            if (held[k].seen.empty() ? ex.extract(heads[k], held[k].seen, 1) != 0 : ex.input(heads[k], held[k].seen) != 0) return false;
        }
        return ex.extract(maskBlob, mask) == 0 && ex.extract(flowBlob, flow) == 0;
    }
};

}
