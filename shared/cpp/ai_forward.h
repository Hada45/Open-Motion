#pragma once

#include <jni.h>

#include <cstdint>
#include <cstring>
#include <vector>

#include "ai_fit.h"
#include "net.h"

namespace aiforward {

inline ncnn::Mat make(int w, int h, int c) {
    if (c > 1 || c == -1) return ncnn::Mat(w, h, c == -1 ? 1 : c);
    if (h > 1) return ncnn::Mat(w, h);
    return ncnn::Mat(w);
}

template <class Model>
jint run(JNIEnv *env, Model *m, jfloatArray input, jintArray shapes, jfloatArray output, jintArray outShapes) {
    if (!m || !input || !shapes || !output || !outShapes) return -1;
    if (m->cancel) return 1;
    const std::vector<const char *> &inNames = m->net.input_names();
    const std::vector<const char *> &outNames = m->net.output_names();
    const jsize count = static_cast<jsize>(inNames.size());
    if (env->GetArrayLength(shapes) != count * 3 || env->GetArrayLength(outShapes) < static_cast<jsize>(outNames.size()) * 3) return -1;
    std::vector<jint> dims(static_cast<size_t>(count) * 3);
    env->GetIntArrayRegion(shapes, 0, count * 3, dims.data());
    std::vector<ncnn::Mat> mats(static_cast<size_t>(count));
    size_t at = 0;
    const size_t available = static_cast<size_t>(env->GetArrayLength(input));
    for (jsize i = 0; i < count; i++) {
        const int w = dims[i * 3], h = dims[i * 3 + 1], shape = dims[i * 3 + 2], c = shape == -1 ? 1 : shape;
        if (w <= 0 || h <= 0 || c <= 0) return -1;
        const size_t plane = static_cast<size_t>(w) * h;
        if (at + plane * c > available) return -1;
        ncnn::Mat mat = make(w, h, shape);
        if (mat.empty()) return -2;
        for (int k = 0; k < c; k++) env->GetFloatArrayRegion(input, static_cast<jsize>(at + plane * k), static_cast<jsize>(plane), mat.channel(k));
        at += plane * c;
        mats[static_cast<size_t>(i)] = mat;
    }
    std::vector<ncnn::Mat> outs(outNames.size());
    int code = 0;
    {
        ncnn::Extractor ex = m->extractor();
        for (jsize i = 0; i < count && code == 0; i++) code = ex.input(inNames[static_cast<size_t>(i)], mats[static_cast<size_t>(i)]);
        if (code == 0 && m->checked) code = walk(m->net, ex, m->cancel);
        for (size_t o = 0; o < outNames.size() && code == 0; o++) code = ex.extract(outNames[o], outs[o]);
    }
    if (m->cancel) return 1;
    if (code != 0) return -1;
    const size_t room = static_cast<size_t>(env->GetArrayLength(output));
    size_t need = 0;
    for (const ncnn::Mat &x : outs) {
        if (x.empty() || x.w <= 0) return -1;
        need += static_cast<size_t>(x.w) * (x.dims >= 2 ? x.h : 1) * (x.dims == 4 ? x.d : 1) * (x.dims >= 3 ? x.c : 1);
    }
    if (need > room) {
        const jint wanted = need > INT32_MAX ? INT32_MAX : static_cast<jint>(need);
        env->SetIntArrayRegion(outShapes, 0, 1, &wanted);
        return -2;
    }
    std::vector<jint> shape(outs.size() * 3);
    size_t put = 0;
    for (size_t o = 0; o < outs.size(); o++) {
        const ncnn::Mat &x = outs[o];
        if (x.empty() || x.w <= 0) return -1;
        const int w = x.w, c = x.dims >= 3 ? x.c : 1;
        const size_t plane = static_cast<size_t>(w) * (x.dims >= 2 ? x.h : 1) * (x.dims == 4 ? x.d : 1);
        if (put + plane * c > room) return -2;
        for (int k = 0; k < c; k++) env->SetFloatArrayRegion(output, static_cast<jsize>(put + plane * k), static_cast<jsize>(plane), x.channel(k));
        put += plane * c;
        shape[o * 3] = w;
        shape[o * 3 + 1] = static_cast<jint>(plane / static_cast<size_t>(w));
        shape[o * 3 + 2] = c;
    }
    env->SetIntArrayRegion(outShapes, 0, static_cast<jsize>(shape.size()), shape.data());
    return 0;
}

}
