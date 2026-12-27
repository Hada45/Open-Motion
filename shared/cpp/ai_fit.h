#pragma once

#include <algorithm>
#include <atomic>
#include <climits>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <initializer_list>
#include <string>
#include <vector>

#include "layer/batchnorm.h"
#include "layer/binaryop.h"
#include "layer/concat.h"
#include "layer/convolution.h"
#include "layer/convolutiondepthwise.h"
#include "layer/crop.h"
#include "layer/deconvolution.h"
#include "layer/eltwise.h"
#include "layer/gemm.h"
#include "layer/innerproduct.h"
#include "layer/interp.h"
#include "layer/layernorm.h"
#include "layer/matmul.h"
#include "layer/memorydata.h"
#include "layer/multiheadattention.h"
#include "layer/padding.h"
#include "layer/pixelshuffle.h"
#include "layer/pooling.h"
#include "layer/prelu.h"
#include "layer/reduction.h"
#include "layer/reshape.h"
#include "layer/slice.h"
#include "datareader.h"
#include "layer_type.h"
#include "net.h"

namespace aiforward {

struct Weights : ncnn::DataReader {
    explicit Weights(FILE *from) : file(from) {}
    ~Weights() override { if (file) fclose(file); }
    size_t read(void *buf, size_t size) const override {
        const size_t got = file ? fread(buf, 1, size, file) : 0;
        uint32_t tag = 0;
        if (size == sizeof tag && got == size) std::memcpy(&tag, buf, size);
        return tag == 0x000D4B38 ? 0 : got;
    }
    FILE *file;
};

inline bool sized(std::initializer_list<int> sizes) {
    int64_t all = 1;
    for (const int size : sizes) if (size < 0 || (size > 0 && (all *= size) > INT_MAX / 4)) return false;
    return true;
}

constexpr int64_t kMost = sizeof(size_t) < 8 ? INT_MAX / 16 : INT_MAX / 4;

inline bool holds(std::initializer_list<int64_t> sizes) {
    int64_t all = 1;
    for (const int64_t size : sizes) if (size < 1 || size > kMost || (all *= size) > kMost) return false;
    return true;
}

inline int64_t amount(const ncnn::Mat &m) { return int64_t(m.w) * m.h * m.d * m.c; }
inline int outer(const ncnn::Mat &m) { return m.dims == 1 ? m.w : m.dims == 2 ? m.h : m.c; }
inline int along(const ncnn::Mat &m, int axis) {
    const int sizes[] = {m.w, m.h, m.dims == 4 ? m.d : m.c, m.c};
    if (axis < 0) axis += m.dims;
    return axis < 0 || axis >= m.dims ? 0 : sizes[m.dims - 1 - axis];
}
inline bool alike(const ncnn::Mat &a, const ncnn::Mat &b) { return a.dims == b.dims && a.w == b.w && a.h == b.h && a.d == b.d && a.c == b.c; }

template <class Window>
bool covers(const Window &l, const ncnn::Mat &m, int64_t reachW, int64_t reachH, bool same, bool rest, int outputs) {
    if (m.dims != 3) return false;
    int64_t w = m.w, h = m.h;
    if (same) {
        const int64_t moreW = reachW + (w - 1) / l.stride_w * l.stride_w - w, moreH = reachH + (h - 1) / l.stride_h * l.stride_h - h;
        if ((moreW < 0 && moreH > 0) || (moreW > 0 && moreH < 0)) return false;
        w += std::max<int64_t>(moreW, 0);
        h += std::max<int64_t>(moreH, 0);
    } else {
        w += int64_t(l.pad_left) + l.pad_right;
        h += int64_t(l.pad_top) + l.pad_bottom;
        if (l.pad_left < 0 || l.pad_right < 0 || l.pad_top < 0 || l.pad_bottom < 0 || w < reachW || h < reachH) return false;
        if (rest && (w - reachW) % l.stride_w) w += l.stride_w - (w - reachW) % l.stride_w;
        if (rest && (h - reachH) % l.stride_h) h += l.stride_h - (h - reachH) % l.stride_h;
    }
    return holds({w, h, m.c}) && holds({(w - reachW) / l.stride_w + 1, (h - reachH) / l.stride_h + 1, outputs});
}

template <class Conv>
bool padsItself(const Conv &l) {
    return (l.pad_left == -233 || l.pad_left == -234) && l.pad_right == l.pad_left && l.pad_top == l.pad_left && l.pad_bottom == l.pad_left;
}

template <class Conv>
bool convolves(const Conv &l, const ncnn::Mat &m, int group) {
    const int64_t each = int64_t(l.kernel_w) * l.kernel_h * (l.num_output / group);
    return m.c % group == 0 && each * m.c == l.weight_data_size &&
           covers(l, m, int64_t(l.dilation_w) * (l.kernel_w - 1) + 1, int64_t(l.dilation_h) * (l.kernel_h - 1) + 1, padsItself(l), false, l.num_output);
}

struct Region : ncnn::Crop {
    using One = void (ncnn::Crop::*)(const ncnn::Mat &, int &, int &, int &, int &, int &, int &, int &, int &) const;
    using Two = void (ncnn::Crop::*)(const ncnn::Mat &, const ncnn::Mat &, int &, int &, int &, int &, int &, int &, int &, int &) const;
    static One one() { return &Region::resolve_crop_roi; }
    static Two two() { return &Region::resolve_crop_roi; }
};

inline bool crops(const ncnn::Crop &l, const std::vector<ncnn::Mat> &in) {
    if (!l.starts_expr.empty() || !l.ends_expr.empty() || !l.axes_expr.empty() || in.size() != (l.one_blob_only ? 1u : 2u)) return false;
    if (!l.one_blob_only && (l.woffset == -233 || in[1].dims != in[0].dims)) return false;
    int x = 0, y = 0, z = 0, q = 0, w = 1, h = 1, d = 1, c = 1;
    if (l.one_blob_only) (l.*Region::one())(in[0], x, y, z, q, w, h, d, c);
    else (l.*Region::two())(in[0], in[1], x, y, z, q, w, h, d, c);
    const auto inside = [](int from, int size, int whole) { return from >= 0 && size >= 1 && size <= whole && from <= whole - size; };
    const ncnn::Mat &m = in[0];
    return inside(x, w, m.w) && (m.dims < 2 || inside(y, h, m.h)) && (m.dims < 4 || inside(z, d, m.d)) && (m.dims < 3 || inside(q, c, m.c));
}

inline bool slices(const ncnn::Slice &l, const ncnn::Mat &m, int parts) {
    const int whole = m.dims == 1 ? m.w : along(m, l.axis);
    const int *sizes = l.slices, *marks = l.indices;
    if (whole <= 0 || parts < 1 || (marks ? l.indices.w != parts - 1 : l.slices.w != parts)) return false;
    int64_t at = 0;
    for (int i = 0; i < parts; i++) {
        const int64_t size = !marks ? (sizes[i] == -233 ? (whole - at) / (parts - i) : sizes[i])
                                    : i == parts - 1 ? whole - at : (marks[i] < 0 ? int64_t(whole) + marks[i] : marks[i]) - at;
        if (size < 1 || (at += size) > whole) return false;
    }
    return true;
}

inline bool listed(const std::string &text, const std::vector<ncnn::Mat> &in, std::vector<int64_t> &out) {
    for (size_t i = 0;;) {
        const size_t end = std::min(text.find(',', i), text.size()), size = end - i;
        const char *t = text.c_str() + i;
        if (size == 2 && t[0] >= '0' && t[0] <= '9' && (t[1] == 'w' || t[1] == 'h' || t[1] == 'd' || t[1] == 'c')) {
            const size_t at = t[0] - '0';
            if (at >= in.size()) return false;
            out.push_back(t[1] == 'w' ? in[at].w : t[1] == 'h' ? in[at].h : t[1] == 'd' ? in[at].d : in[at].c);
        } else {
            const size_t sign = size > 0 && t[0] == '-' ? 1 : 0;
            if (size <= sign || size > 9) return false;
            int64_t value = 0;
            for (size_t k = sign; k < size; k++) {
                if (t[k] < '0' || t[k] > '9') return false;
                value = value * 10 + t[k] - '0';
            }
            out.push_back(sign ? -value : value);
        }
        if (end == text.size()) return true;
        i = end + 1;
    }
}

inline bool reshapes(const ncnn::Reshape &l, const std::vector<ncnn::Mat> &in) {
    const ncnn::Mat &m = in[0];
    if (l.input_batch_axis != 233 || l.output_batch_axis != 233) return false;
    std::vector<int64_t> given{l.w, l.h, l.ndim > 3 ? l.d : l.c, l.c};
    if (l.shape_expr.empty()) {
        if (in.size() != 1) return false;
        given.resize(static_cast<size_t>(l.ndim));
    } else {
        given.clear();
        if (!listed(l.shape_expr, in, given) || given.size() != static_cast<size_t>(l.ndim)) return false;
    }
    const size_t n = given.size();
    int64_t size[] = {given[0], n > 1 ? given[1] : 1, n > 3 ? given[2] : 1, n > 2 ? given[n - 1] : 1};
    const int own[] = {m.w, m.h, m.d, m.c};
    int64_t known = 1;
    int open = -1;
    for (int i = 0; i < 4; i++) {
        if (size[i] == 0) size[i] = own[i];
        if (size[i] == -1 && open < 0) { open = i; continue; }
        if (size[i] < 1 || size[i] > INT_MAX || (known *= size[i]) > INT_MAX) return false;
    }
    if (open < 0 ? known != amount(m) : amount(m) % known != 0) return false;
    if (open >= 0) size[open] = amount(m) / known;
    return holds({size[0], size[1], size[2], size[3]});
}

inline bool spreads(ncnn::Mat a, ncnn::Mat b) {
    if (a.dims > b.dims) std::swap(a, b);
    if (a.dims < b.dims) {
        if (a.dims == 1) return a.w == 1 || a.w == outer(b) || a.w == b.w;
        for (int i = 0; i < a.dims; i++) if (along(a, i) != 1 && along(a, i) != along(b, i)) return false;
        return true;
    }
    for (int i = 0; i < a.dims; i++) if (along(a, i) != along(b, i) && along(a, i) != 1 && along(b, i) != 1) return false;
    return holds({std::max(a.w, b.w), std::max(a.h, b.h), std::max(a.d, b.d), std::max(a.c, b.c)});
}

inline bool fits(const ncnn::Layer *layer, const std::vector<ncnn::Mat> &in) {
    namespace T = ncnn::LayerType;
    for (const ncnn::Mat &m : in) if (m.dims < 1 || m.dims > 4 || !holds({m.w, m.h, m.d, m.c})) return false;
    const size_t n = in.size(), tops = layer->tops.size();
    const int type = layer->typeindex;
    if (type == T::Input || type == T::MemoryData) return n == 0 && tops == 1;
    if (n == 0 || tops == 0) return false;
    const ncnn::Mat &m = in[0];
    if (type == T::Split) return n == 1;
    if (type == T::Slice) return n == 1 && slices(*static_cast<const ncnn::Slice *>(layer), m, static_cast<int>(tops));
    if (tops != 1) return false;
    if (type == T::Concat) {
        const int axis = static_cast<const ncnn::Concat *>(layer)->axis, at = m.dims == 1 ? 0 : axis < 0 ? axis + m.dims : axis;
        if (at < 0 || at >= m.dims) return false;
        int64_t whole = 0;
        for (const ncnn::Mat &o : in) {
            if (o.dims != m.dims) return false;
            for (int i = 0; i < m.dims; i++) if (i != at && along(o, i) != along(m, i)) return false;
            whole += amount(o);
        }
        return whole <= kMost;
    }
    if (type == T::Eltwise) {
        const auto *l = static_cast<const ncnn::Eltwise *>(layer);
        for (const ncnn::Mat &o : in) if (!alike(o, m)) return false;
        return n >= 2 && (l->coeffs.w == 0 || l->coeffs.w == static_cast<int>(n));
    }
    if (type == T::BinaryOp) return static_cast<const ncnn::BinaryOp *>(layer)->with_scalar ? n == 1 : n == 2 && spreads(in[0], in[1]);
    if (type == T::Crop) return crops(*static_cast<const ncnn::Crop *>(layer), in);
    if (type == T::Reshape) return reshapes(*static_cast<const ncnn::Reshape *>(layer), in);
    if (type == T::MatMul) {
        if (n != 2) return false;
        if (m.dims == 1 && in[1].dims == 1) return m.w == in[1].w;
        if (m.dims < 2 || in[1].dims < 2 || (m.dims != in[1].dims && (m.dims == 4 || in[1].dims == 4))) return false;
        const bool turned = static_cast<const ncnn::MatMul *>(layer)->transB != 0;
        return m.w == (turned ? in[1].w : in[1].h) && (m.c == in[1].c || m.c == 1 || in[1].c == 1) && (m.d == in[1].d || m.d == 1 || in[1].d == 1) &&
               holds({turned ? in[1].h : in[1].w, m.h, std::max(m.d, in[1].d), std::max(m.c, in[1].c)});
    }
    if (type == T::MultiHeadAttention) {
        const auto *l = static_cast<const ncnn::MultiHeadAttention *>(layer);
        if (n > 3) return false;
        const ncnn::Mat &k = in[n > 1 ? 1 : 0], &v = in[n - 1];
        return m.dims == 2 && k.dims == 2 && v.dims == 2 && m.w == l->weight_data_size / l->embed_dim && k.w == l->kdim && v.w == l->vdim && k.h == v.h &&
               holds({k.h, m.h, l->num_heads}) && holds({l->embed_dim, m.h}) && holds({l->embed_dim, k.h});
    }
    if (layer->type == "rife.Warp") return n == 2 && m.dims == 3 && in[1].dims == 3 && m.w == in[1].w && m.h == in[1].h && in[1].c == 2;
    if (n != 1) return false;
    if (type == T::Convolution) return convolves(*static_cast<const ncnn::Convolution *>(layer), m, 1);
    if (type == T::ConvolutionDepthWise) {
        const auto *l = static_cast<const ncnn::ConvolutionDepthWise *>(layer);
        return convolves(*l, m, l->group);
    }
    if (type == T::Deconvolution) {
        const auto *l = static_cast<const ncnn::Deconvolution *>(layer);
        const int64_t w = (m.w - 1) * int64_t(l->stride_w) + l->dilation_w * int64_t(l->kernel_w - 1) + 1 + l->output_pad_right;
        const int64_t h = (m.h - 1) * int64_t(l->stride_h) + l->dilation_h * int64_t(l->kernel_h - 1) + 1 + l->output_pad_bottom;
        const bool cut = l->output_w > 0 && l->output_h > 0;
        const bool pads = l->pad_left >= 0 && l->pad_right >= 0 && l->pad_top >= 0 && l->pad_bottom >= 0 && w > int64_t(l->pad_left) + l->pad_right && h > int64_t(l->pad_top) + l->pad_bottom;
        return m.dims == 3 && int64_t(l->kernel_w) * l->kernel_h * l->num_output * m.c == l->weight_data_size &&
               l->output_pad_right >= 0 && l->output_pad_bottom >= 0 && holds({w, h, l->num_output}) &&
               (padsItself(*l) ? !cut || (w >= l->output_w && h >= l->output_h) : pads && !cut);
    }
    if (type == T::Pooling) {
        const auto *l = static_cast<const ncnn::Pooling *>(layer);
        if (l->global_pooling) return m.dims == 3;
        if (l->adaptive_pooling) {
            const int w = l->out_w == -233 ? m.w : l->out_w, h = l->out_h == -233 ? m.h : l->out_h;
            return m.dims == 3 && holds({w, h, m.c}) && holds({w, m.w + 1}) && holds({h, m.h + 1});
        }
        return covers(*l, m, l->kernel_w, l->kernel_h, l->pad_mode > 1, l->pad_mode == 0, m.c);
    }
    if (type == T::Padding) {
        const auto *l = static_cast<const ncnn::Padding *>(layer);
        const int sides[] = {l->left, l->right, l->top, l->bottom, l->front, l->behind};
        const int room[] = {m.w, m.w, m.h, m.h, m.dims == 4 ? m.d : m.c, m.dims == 4 ? m.d : m.c};
        for (int i = 0; i < 6 && i < m.dims * 2; i++) if (sides[i] < 0 || (l->type == 2 && sides[i] >= room[i])) return false;
        int64_t size[] = {m.w, m.h, m.dims == 4 ? m.d : m.c};
        for (int i = 0; i < 3 && i < m.dims; i++) size[i] += int64_t(sides[i * 2]) + sides[i * 2 + 1];
        return holds({size[0], size[1], size[2], m.dims == 4 ? m.c : 1}) && (l->per_channel_pad_data_size == 0 || (m.dims == 3 && l->per_channel_pad_data_size == size[2]));
    }
    if (type == T::Interp) {
        const auto *l = static_cast<const ncnn::Interp *>(layer);
        const bool set = l->output_width && l->output_height;
        const double w = set ? l->output_width : double(m.dims == 1 ? 1 : m.w) * l->width_scale, h = set ? l->output_height : double(m.dims == 1 ? 1 : m.h) * l->height_scale;
        return m.dims < 4 && l->resize_type > 0 && l->size_expr.empty() && !l->dynamic_target_size && w >= 1 && h >= 1 && w * h * (m.dims == 1 ? m.w : m.c) <= kMost;
    }
    if (type == T::PixelShuffle) {
        const int r = static_cast<const ncnn::PixelShuffle *>(layer)->upscale_factor;
        return m.dims == 3 && m.c % (r * r) == 0;
    }
    if (type == T::InnerProduct) {
        const auto *l = static_cast<const ncnn::InnerProduct *>(layer);
        const int inputs = l->weight_data_size / l->num_output;
        return amount(m) == inputs || (m.dims == 2 && m.w == inputs && holds({l->num_output, m.h}));
    }
    if (type == T::Gemm) {
        const auto *l = static_cast<const ncnn::Gemm *>(layer);
        return m.dims == 2 && m.w == l->constantK && holds({l->constantN, m.h});
    }
    if (type == T::PReLU) {
        const int slopes = static_cast<const ncnn::PReLU *>(layer)->num_slope;
        return slopes == 1 || slopes == outer(m);
    }
    if (type == T::BatchNorm) return static_cast<const ncnn::BatchNorm *>(layer)->channels == outer(m);
    if (type == T::LayerNorm) {
        const auto *l = static_cast<const ncnn::LayerNorm *>(layer);
        return m.dims < 4 && (l->affine_size == m.w || (m.dims == 3 && l->affine_size == m.w * m.h));
    }
    if (type == T::Reduction) {
        const auto *l = static_cast<const ncnn::Reduction *>(layer);
        const int *axes = l->axes;
        for (int i = 0; i < l->axes.w; i++) if (along(m, axes[i]) == 0) return false;
        return l->reduce_all || l->axes.w > 0;
    }
    return true;
}

template <class Conv>
bool plain(const ncnn::Layer *layer) {
    const auto *l = static_cast<const Conv *>(layer);
    return !l->dynamic_weight && l->activation_type < 5;
}

inline bool known(const ncnn::Layer *layer) {
    namespace T = ncnn::LayerType;
    switch (layer->typeindex) {
        case T::Input: case T::Split: case T::Concat: case T::Crop: case T::Pooling: case T::Interp: case T::PixelShuffle:
        case T::ReLU: case T::Sigmoid: case T::TanH: case T::Clip: case T::GELU: case T::UnaryOp: case T::Slice: case T::Eltwise: case T::BinaryOp:
        case T::Reshape: case T::Flatten: case T::Noop: case T::Permute: case T::Softmax: case T::MatMul: case T::ExpandDims:
        case T::Reduction: return true;
        case T::Padding: return static_cast<const ncnn::Padding *>(layer)->per_channel_pad_data_size >= 0;
        case T::PReLU: return static_cast<const ncnn::PReLU *>(layer)->num_slope > 0;
        case T::BatchNorm: return static_cast<const ncnn::BatchNorm *>(layer)->channels > 0;
        case T::LayerNorm: return static_cast<const ncnn::LayerNorm *>(layer)->affine_size > 0;
        case T::MemoryData: {
            const auto *l = static_cast<const ncnn::MemoryData *>(layer);
            return (l->load_type == 0 || l->load_type == 1) && sized({l->w, l->h, l->d, l->c});
        }
        case T::Convolution: return plain<ncnn::Convolution>(layer);
        case T::ConvolutionDepthWise: return plain<ncnn::ConvolutionDepthWise>(layer);
        case T::Deconvolution: return plain<ncnn::Deconvolution>(layer);
        case T::InnerProduct: return static_cast<const ncnn::InnerProduct *>(layer)->activation_type < 5;
        case T::MultiHeadAttention: {
            const auto *l = static_cast<const ncnn::MultiHeadAttention *>(layer);
            return !l->attn_mask && !l->kv_cache && !l->weight_block_quantize && sized({l->embed_dim, l->kdim}) && sized({l->embed_dim, l->vdim});
        }
        case T::Gemm: {
            const auto *l = static_cast<const ncnn::Gemm *>(layer);
            const int c = l->constant_broadcast_type_C;
            return l->constantA == 0 && l->constantB == 1 && l->constantC == 1 && l->transA == 0 && (l->transB == 0 || l->transB == 1) && (c == -1 || c == 0 || c == 4) &&
                   !l->output_N1M && !l->output_elempack && !l->output_elemtype && !l->output_transpose && !l->quantize_term && !l->weight_block_quantize && sized({l->constantN, l->constantK});
        }
        default: return layer->type == "rife.Warp";
    }
}

inline bool known(const ncnn::Net &net) {
    for (const ncnn::Layer *layer : net.layers()) if (!known(layer)) return false;
    return true;
}

inline int walk(const ncnn::Net &net, ncnn::Extractor &ex, const std::atomic<bool> &stop) {
    std::vector<bool> taken(net.blobs().size());
    for (const ncnn::Layer *layer : net.layers()) {
        if (stop) return 1;
        std::vector<ncnn::Mat> shapes(layer->bottoms.size());
        for (size_t i = 0; i < shapes.size(); i++) {
            const int blob = layer->bottoms[i];
            if (taken[blob] || net.blobs()[blob].producer < 0) return -3;
            taken[blob] = true;
            ncnn::Mat m;
            const int code = ex.extract(blob, m, 1);
            if (code != 0) return code;
            if (m.elemsize != size_t(m.elempack) * 4) return -3;
            shapes[i] = m.shape();
        }
        if (!fits(layer, shapes)) return -3;
    }
    return 0;
}

}
