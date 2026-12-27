#ifdef __ANDROID__
#include <android/bitmap.h>
#endif
#include <jni.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <mutex>
#include <new>
#include <string>
#ifndef _WIN32
#include <pthread.h>
#endif
#include <vector>

#include "cpu.h"
#include "cutout.h"
#include "inpaint.h"
#include "datareader.h"
#if NCNN_VULKAN
#include "gpu.h"
#endif
#include "net.h"
#include "ai_forward.h"
#include "between.h"
#ifdef AM_DESKTOP
#include "rife_cpu.h"
#else
#include "rife_ops.h"
#endif

std::string DesktopString(JNIEnv* env, jstring s);

DEFINE_LAYER_CREATOR(Warp)

#ifdef __APPLE__
struct RifeMetal;
RifeMetal *RifeMetalOpen(const ncnn::Net &net, int flow, int mask);
bool RifeMetalRun(RifeMetal *r, const ncnn::Mat &in0, const ncnn::Mat &in1, const ncnn::Mat &in2, ncnn::Mat &flow, ncnn::Mat &mask);
void RifeMetalClose(RifeMetal *r);
#endif

namespace {

constexpr uint32_t Fp16Tag = 0x01306B47;

#if NCNN_VULKAN
std::once_flag gpuOnce;
int gpuIndex = -1;

int gpu() {
    std::call_once(gpuOnce, [] {
        if (ncnn::create_gpu_instance() != 0 || ncnn::get_gpu_count() <= 0) return;
        gpuIndex = ncnn::get_default_gpu_index();
    });
    return gpuIndex;
}

#endif

struct Model {
    ncnn::Net net;
    std::atomic<bool> cancel{false};
    bool vulkan = false;
    bool checked = false;
    int flow = -1;
    int mask = -1;
    between::Pair pair;
#ifdef __APPLE__
    RifeMetal *metal = nullptr;
#endif
#if NCNN_VULKAN
    ncnn::VkAllocator *blobVk = nullptr;
    ncnn::VkAllocator *stagingVk = nullptr;
#endif

    ~Model() {
#ifdef __APPLE__
        RifeMetalClose(metal);
#endif
        net.clear();
#if NCNN_VULKAN
        delete blobVk;
        delete stagingVk;
#endif
    }

    ncnn::Extractor extractor() {
        ncnn::Extractor ex = net.create_extractor();
#if NCNN_VULKAN
        if (blobVk) {
            ex.set_blob_vkallocator(blobVk);
            ex.set_workspace_vkallocator(blobVk);
            ex.set_staging_vkallocator(stagingVk);
        }
#endif
        return ex;
    }
};

Model *model(jlong handle) { return reinterpret_cast<Model *>(handle); }

#ifdef _WIN32
using ModelPath = std::wstring;
static FILE *openModel(const wchar_t *path) { return _wfopen(path, L"rb"); }
#else
using ModelPath = std::string;
static FILE *openModel(const char *path) { return fopen(path, "rb"); }
#endif

std::vector<unsigned char> readFile(const ModelPath::value_type *path) {
    std::vector<unsigned char> data;
    FILE *file = openModel(path);
    if (!file) return data;
    fseek(file, 0, SEEK_END);
    long size = ftell(file);
    fseek(file, 0, SEEK_SET);
    if (size > 0) {
        data.resize(static_cast<size_t>(size));
        if (fread(data.data(), 1, data.size(), file) != data.size()) data.clear();
    }
    fclose(file);
    return data;
}

class BlendReader : public ncnn::DataReader {
public:
    BlendReader(std::vector<unsigned char> a, std::vector<unsigned char> b, float weight) : a_(std::move(a)), b_(std::move(b)), weight_(weight) {}

    size_t read(void *buf, size_t size) const override {
        if (at_ + size > a_.size() || a_.size() != b_.size()) return 0;
        const unsigned char *x = a_.data() + at_;
        const unsigned char *y = b_.data() + at_;
        at_ += size;
        auto *out = static_cast<unsigned char *>(buf);
        bool half = halfNext_;
        halfNext_ = false;
        if (std::memcmp(x, y, size) == 0) {
            std::memcpy(out, x, size);
            if (size == 4) {
                uint32_t tag;
                std::memcpy(&tag, x, 4);
                halfNext_ = tag == Fp16Tag;
            }
            return size;
        }
        if (half) {
            for (size_t i = 0; i + 1 < size; i += 2) {
                uint16_t p, q;
                std::memcpy(&p, x + i, 2);
                std::memcpy(&q, y + i, 2);
                uint16_t v = ncnn::float32_to_float16(ncnn::float16_to_float32(p) * weight_ + ncnn::float16_to_float32(q) * (1 - weight_));
                std::memcpy(out + i, &v, 2);
            }
            if (size % 2) out[size - 1] = x[size - 1];
            return size;
        }
        for (size_t i = 0; i + 3 < size; i += 4) {
            float p, q;
            std::memcpy(&p, x + i, 4);
            std::memcpy(&q, y + i, 4);
            float v = p * weight_ + q * (1 - weight_);
            std::memcpy(out + i, &v, 4);
        }
        for (size_t i = size / 4 * 4; i < size; i++) out[i] = x[i];
        return size;
    }

private:
    std::vector<unsigned char> a_;
    std::vector<unsigned char> b_;
    float weight_;
    mutable size_t at_ = 0;
    mutable bool halfNext_ = false;
};

ModelPath text(JNIEnv *env, jstring value) {
    if (!value) return {};
#ifdef _WIN32
    const jchar *chars = env->GetStringChars(value, nullptr);
    ModelPath out;
    if (chars) {
        out.assign(reinterpret_cast<const wchar_t *>(chars), env->GetStringLength(value));
        env->ReleaseStringChars(value, chars);
    }
    return out;
#else
    return DesktopString(env, value);
#endif
}

inline float channel(uint32_t argb, int shift) { return static_cast<float>((argb >> shift) & 0xFF) * (1 / 255.f); }

inline uint32_t byte(float v) {
    int i = static_cast<int>(std::lround(v * 255.f));
    return static_cast<uint32_t>(std::clamp(i, 0, 255));
}

struct Pixels {
    JNIEnv *env;
    jintArray array;
    uint32_t *data;
    Pixels(JNIEnv *e, jintArray a) : env(e), array(a), data(a ? static_cast<uint32_t *>(e->GetPrimitiveArrayCritical(a, nullptr)) : nullptr) {}
    ~Pixels() { if (data) env->ReleasePrimitiveArrayCritical(array, data, 0); }
};

void fillRgb(ncnn::Mat &mat, const uint32_t *argb, int stride, int x0, int y0, int w, int h, int width, int height) {
    for (int c = 0; c < 3; c++) {
        float *out = mat.channel(c);
        int shift = 16 - 8 * c;
        for (int y = 0; y < h; y++) {
            int sy = std::clamp(y0 + y, 0, height - 1);
            const uint32_t *row = argb + static_cast<size_t>(sy) * stride;
            for (int x = 0; x < w; x++) *out++ = channel(row[std::clamp(x0 + x, 0, width - 1)], shift);
        }
    }
}


void boxDown(ncnn::Mat &mat, const uint32_t *argb, int w, int h, int nw, int nh) {
    std::vector<int> xs(nw + 1), ys(nh + 1);
    for (int i = 0; i <= nw; i++) xs[i] = static_cast<int>(static_cast<int64_t>(i) * w / nw);
    for (int i = 0; i <= nh; i++) ys[i] = static_cast<int>(static_cast<int64_t>(i) * h / nh);
    for (int y = 0; y < nh; y++) {
        int y0 = ys[y], y1 = std::max(ys[y + 1], y0 + 1);
        float *r = mat.channel(0).row(y), *g = mat.channel(1).row(y), *bl = mat.channel(2).row(y);
        for (int x = 0; x < nw; x++) {
            int x0 = xs[x], x1 = std::max(xs[x + 1], x0 + 1);
            uint64_t sr = 0, sg = 0, sb = 0;
            for (int sy = y0; sy < y1; sy++) {
                const uint32_t *row = argb + static_cast<size_t>(sy) * w;
                for (int sx = x0; sx < x1; sx++) {
                    uint32_t p = row[sx];
                    sr += (p >> 16) & 0xFF;
                    sg += (p >> 8) & 0xFF;
                    sb += p & 0xFF;
                }
            }
            float k = 1.f / (255.f * static_cast<float>((x1 - x0) * (y1 - y0)));
            r[x] = sr * k;
            g[x] = sg * k;
            bl[x] = sb * k;
        }
    }
}

bool findFlowMask(const ncnn::Net &net, int &flow, int &mask) {
    const auto &layers = net.layers();
    const auto &blobs = net.blobs();
    int warp = -1, sigmoid = -1;
    for (size_t i = 0; i < layers.size(); i++) {
        if (layers[i]->type == "rife.Warp") warp = static_cast<int>(i);
        if (layers[i]->type == "Sigmoid") sigmoid = static_cast<int>(i);
    }
    if (warp < 0 || sigmoid < 0 || layers[warp]->bottoms.size() < 2) return false;
    int crop = blobs[layers[warp]->bottoms[1]].producer;
    if (crop < 0 || layers[crop]->type != "Crop") return false;
    int blob = layers[crop]->bottoms[0];
    int split = blobs[blob].producer;
    if (split >= 0 && layers[split]->type == "Split") blob = layers[split]->bottoms[0];
    flow = blob;
    mask = layers[sigmoid]->tops[0];
    return true;
}

}

extern "C" JNIEXPORT jstring JNICALL
Java_app_absentmotion_ai_AiNative_nativeGpu(JNIEnv *env, jobject) {
#if NCNN_VULKAN
    int index = gpu();
    if (index < 0) return nullptr;
    const ncnn::GpuInfo &info = ncnn::get_gpu_info(index);
    char line[512];
    snprintf(line, sizeof line, "%u\t%d\t%d\t%d\t%d\t%s", info.api_version(), info.type(), info.support_fp16_storage() ? 1 : 0,
             info.support_fp16_arithmetic() ? 1 : 0, info.support_VK_KHR_push_descriptor() ? 1 : 0, info.device_name());
    return env->NewStringUTF(line);
#else
    return nullptr;
#endif
}

extern "C" JNIEXPORT jint JNICALL
Java_app_absentmotion_ai_AiNative_nativeCpuCores(JNIEnv *, jobject) {
    return std::max(1, ncnn::get_big_cpu_count());
}

extern "C" JNIEXPORT jboolean JNICALL
Java_app_absentmotion_ai_DeskAiNative_nativeCaptionCpu(JNIEnv *, jobject) {
#if defined(__x86_64__) || defined(_M_X64)
    return ncnn::cpu_support_x86_avx2() && ncnn::cpu_support_x86_f16c() ? JNI_TRUE : JNI_FALSE;
#else
    return JNI_TRUE;
#endif
}

extern "C" JNIEXPORT jlong JNICALL
Java_app_absentmotion_ai_AiNative_nativeOpen(JNIEnv *env, jobject, jstring param, jstring bin, jstring blendBin, jfloat weight, jboolean useGpu) {
    auto *m = new (std::nothrow) Model;
    if (!m) return 0;
#if NCNN_VULKAN
    int index = useGpu ? gpu() : -1;
#endif
    ncnn::Option &opt = m->net.opt;
    opt.num_threads = std::clamp(ncnn::get_big_cpu_count(), 1, 8);
    opt.use_fp16_arithmetic = false;
    opt.use_local_pool_allocator = false;
#if NCNN_VULKAN
    opt.use_vulkan_compute = index >= 0;
    if (index >= 0) {
        const ncnn::GpuInfo &info = ncnn::get_gpu_info(index);
        opt.use_fp16_packed = info.support_fp16_storage();
        opt.use_fp16_storage = info.support_fp16_storage();
        m->net.set_vulkan_device(index);
        if (!m->net.vulkan_device()) {
            delete m;
            return 0;
        }
        m->blobVk = new (std::nothrow) ncnn::VkBlobAllocator(m->net.vulkan_device());
        m->stagingVk = new (std::nothrow) ncnn::VkStagingAllocator(m->net.vulkan_device());
        m->vulkan = true;
        if (!m->blobVk || !m->stagingVk) {
            delete m;
            return 0;
        }
    }
#endif
    m->net.register_custom_layer("rife.Warp", Warp_layer_creator);
    ModelPath paramPath = text(env, param);
    ModelPath binPath = text(env, bin);
    ModelPath otherPath = text(env, blendBin);
    if (paramPath.empty() || binPath.empty()) {
        delete m;
        return 0;
    }
    bool loaded = m->net.load_param(paramPath.c_str()) == 0;
#ifdef __APPLE__
    const bool rife = loaded && findFlowMask(m->net, m->flow, m->mask);
    if (rife) m->net.opt.lightmode = false;
#endif
    if (loaded && !otherPath.empty()) {
        std::vector<unsigned char> a = readFile(binPath.c_str());
        std::vector<unsigned char> b = readFile(otherPath.c_str());
        if (a.empty() || a.size() != b.size()) {
            loaded = false;
        } else {
            BlendReader reader(std::move(a), std::move(b), weight);
            loaded = m->net.load_model(reader) == 0;
        }
    } else if (loaded) {
        loaded = m->net.load_model(binPath.c_str()) == 0;
    }
    if (!loaded || m->net.input_names().empty() || m->net.output_names().empty()) {
        delete m;
        return 0;
    }
    if (findFlowMask(m->net, m->flow, m->mask)) m->pair.open(m->net);
#ifdef __APPLE__
    if (rife) {
        m->metal = RifeMetalOpen(m->net, m->flow, m->mask);
        m->net.opt.lightmode = true;
    }
#endif
    return reinterpret_cast<jlong>(m);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_app_absentmotion_ai_AiNative_nativeOnGpu(JNIEnv *, jobject, jlong handle) {
    Model *m = model(handle);
    return m && m->vulkan;
}

extern "C" JNIEXPORT void JNICALL
Java_app_absentmotion_ai_AiNative_nativeCancel(JNIEnv *, jobject, jlong handle) {
    if (Model *m = model(handle)) m->cancel = true;
}

extern "C" JNIEXPORT void JNICALL
Java_app_absentmotion_ai_AiNative_nativeClearCancel(JNIEnv *, jobject, jlong handle) {
    if (Model *m = model(handle)) m->cancel = false;
}

extern "C" JNIEXPORT void JNICALL
Java_app_absentmotion_ai_AiNative_nativeClose(JNIEnv *, jobject, jlong handle) {
    delete model(handle);
}

extern "C" JNIEXPORT jint JNICALL
Java_app_absentmotion_ai_AiNative_nativeInpaint(JNIEnv *env, jobject, jlong handle, jintArray pixels, jbyteArray mask, jint width, jint height, jintArray output) {
    Model *m = model(handle);
    const int64_t count = static_cast<int64_t>(width) * height;
    if (!m || width < 8 || height < 8 || env->GetArrayLength(pixels) < count || env->GetArrayLength(mask) < count || env->GetArrayLength(output) < count) return -1;
    if (m->cancel) return 1;
    std::vector<uint32_t> argb(static_cast<size_t>(count)), out(static_cast<size_t>(count));
    std::vector<int8_t> hole(static_cast<size_t>(count));
    env->GetIntArrayRegion(pixels, 0, static_cast<jsize>(count), reinterpret_cast<jint *>(argb.data()));
    env->GetByteArrayRegion(mask, 0, static_cast<jsize>(count), reinterpret_cast<jbyte *>(hole.data()));
    int code;
    {
        ncnn::Extractor ex = m->extractor();
        code = inpaint::run(ex, static_cast<int>(m->net.input_names().size()), argb.data(), hole.data(), width, height, out.data());
    }
#if NCNN_VULKAN
    if (m->blobVk) {
        m->blobVk->clear();
        m->stagingVk->clear();
    }
#endif
    if (code == 0 && m->cancel) code = 1;
    if (code == 0) env->SetIntArrayRegion(output, 0, static_cast<jsize>(count), reinterpret_cast<const jint *>(out.data()));
    return code;
}

extern "C" JNIEXPORT jint JNICALL
Java_app_absentmotion_ai_AiNative_nativeUpscale(JNIEnv *env, jobject, jlong handle, jintArray input, jint width, jint height, jint netScale,
                                                jint outScale, jint tile, jint overlap, jintArray output) {
    Model *m = model(handle);
    if (!m || !input || !output || width <= 0 || height <= 0 || netScale <= 0 || outScale <= 0 || netScale % outScale || tile <= 0 || overlap < 0 ||
        m->net.input_names().empty() || m->net.output_names().empty()) return -1;
    const int64_t outW = int64_t(width) * outScale, outH = int64_t(height) * outScale;
    if (outW > INT32_MAX || outH > INT32_MAX || env->GetArrayLength(input) < int64_t(width) * height || env->GetArrayLength(output) < outW * outH) return -1;
    const int factor = netScale / outScale;
    const int outWidth = width * outScale;
    const char *in = m->net.input_names()[0];
    const char *out = m->net.output_names()[0];
    for (int ty = 0; ty < height; ty += tile) {
        for (int tx = 0; tx < width; tx += tile) {
            if (m->cancel) return 1;
            int tw = std::min(tile, width - tx);
            int th = std::min(tile, height - ty);
            int pw = tw + 2 * overlap;
            int ph = th + 2 * overlap;
            ncnn::Mat src(pw, ph, 3);
            if (src.empty()) return -2;
            {
                Pixels pixels(env, input);
                if (!pixels.data) return -2;
                fillRgb(src, pixels.data, width, tx - overlap, ty - overlap, pw, ph, width, height);
            }
            ncnn::Mat result;
            {
                ncnn::Extractor ex = m->extractor();
                const int fit = ex.input(in, src) != 0 ? -3 : m->checked ? aiforward::walk(m->net, ex, m->cancel) : 0;
                if (fit == 1) return 1;
                if (fit != 0 || ex.extract(out, result) != 0) return -3;
            }
            if (result.w != pw * netScale || result.h != ph * netScale || result.c < 3) return -3;
            Pixels pixels(env, output);
            if (!pixels.data) return -2;
            const float area = 1.f / static_cast<float>(factor * factor);
            for (int y = 0; y < th * outScale; y++) {
                uint32_t *row = pixels.data + static_cast<size_t>(ty * outScale + y) * outWidth + tx * outScale;
                int sy = (overlap + 0) * netScale + y * factor;
                for (int x = 0; x < tw * outScale; x++) {
                    int sx = overlap * netScale + x * factor;
                    float rgb[3];
                    for (int c = 0; c < 3; c++) {
                        const ncnn::Mat plane = result.channel(c);
                        float sum = 0;
                        for (int dy = 0; dy < factor; dy++) {
                            const float *line = plane.row(sy + dy) + sx;
                            for (int dx = 0; dx < factor; dx++) sum += line[dx];
                        }
                        rgb[c] = sum * area;
                    }
                    row[x] = 0xFF000000u | (byte(rgb[0]) << 16) | (byte(rgb[1]) << 8) | byte(rgb[2]);
                }
            }
        }
    }
    return 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_app_absentmotion_ai_AiNative_nativeInterpolate(JNIEnv *env, jobject, jlong handle, jintArray first, jintArray second, jint width, jint height,
                                                    jfloat t, jint padding, jint maxPixels, jintArray output) {
    Model *m = model(handle);
    if (!m || !first || !second || !output || width <= 0 || height <= 0 || padding <= 0 || maxPixels <= 0 || m->flow < 0 || m->mask < 0) return -1;
    if (int64_t(width) * height > INT32_MAX) return -1;
    jsize count = width * height;
    if (env->GetArrayLength(first) < count || env->GetArrayLength(second) < count || env->GetArrayLength(output) < count) return -1;
    double k = std::min(1.0, std::sqrt(static_cast<double>(maxPixels) / (static_cast<double>(width) * height)));
    int nw = std::max(1, static_cast<int>(std::lround(width * k)));
    int nh = std::max(1, static_cast<int>(std::lround(height * k)));
    int pw = (nw + padding - 1) / padding * padding;
    int ph = (nh + padding - 1) / padding * padding;
    ncnn::Mat flow, mask;
    {
        ncnn::Mat step(pw, ph, 1);
        if (step.empty()) return -2;
        step.fill(t);
        {
            Pixels a(env, first), b(env, second);
            if (!a.data || !b.data || !m->pair.hold(a.data, b.data, width, height, pw, ph, [&](ncnn::Mat &input, const uint32_t *argb) { boxDown(input, argb, width, height, nw, nh); })) return -2;
        }
        if (m->cancel) return 1;
        bool done = false;
#ifdef __APPLE__
        done = RifeMetalRun(m->metal, m->pair.held[0].input, m->pair.held[1].input, step, flow, mask);
#endif
        if (!done) {
            ncnn::Extractor ex = m->extractor();
            if (!m->pair.run(ex, step, !m->vulkan, m->flow, m->mask, flow, mask)) return -3;
        }
    }
#if NCNN_VULKAN
    if (m->blobVk) {
        m->blobVk->clear();
        m->stagingVk->clear();
    }
#endif
    if (flow.w != pw || flow.h != ph || flow.c < 4 || mask.w != pw || mask.h != ph || mask.c < 1) return -3;
    for (int c = 0; c < 5; c++) {
        if (!between::finite(c < 4 ? flow.channel(c) : mask.channel(0), nw, nh)) return -3;
    }
    if (m->cancel) return 1;
    std::vector<uint32_t> spare[2], out(static_cast<size_t>(count));
    const uint32_t *source[2];
    for (int k = 0; k < 2; k++) {
        const ncnn::Mat &pixels = m->pair.held[k].pixels;
        if (pixels.empty()) {
            spare[k].resize(static_cast<size_t>(count));
            env->GetIntArrayRegion(k == 0 ? first : second, 0, count, reinterpret_cast<jint *>(spare[k].data()));
        }
        source[k] = pixels.empty() ? spare[k].data() : static_cast<const uint32_t *>(pixels.data);
    }
    const auto rows = [&](int from, int to) { between::rows(flow, mask, nw, nh, source[0], source[1], out.data(), width, height, t, from, to); };
    struct Band {
        const decltype(rows)* work;
        int from, to;
    };
    const int split = std::clamp(std::min(ncnn::get_big_cpu_count(), height / 16), 1, 8);
    std::vector<Band> bands;
    for (int k = 0; k < split; k++) bands.push_back({&rows, height * k / split, height * (k + 1) / split});
#ifdef _WIN32
    const auto run = [](void *band) -> void * {
        const Band *b = static_cast<const Band *>(band);
        (*b->work)(b->from, b->to);
        return nullptr;
    };
    std::vector<std::unique_ptr<ncnn::Thread>> workers;
    for (int k = 1; k < split; k++) workers.push_back(std::make_unique<ncnn::Thread>(static_cast<void *(*)(void *)>(run), &bands[k]));
    rows(bands[0].from, bands[0].to);
    for (const auto &worker : workers) worker->join();
#else
    std::vector<pthread_t> workers;
    for (int k = 1; k < split; k++) {
        pthread_t worker;
        const auto run = [](void* band) -> void* {
            const Band* b = static_cast<const Band*>(band);
            (*b->work)(b->from, b->to);
            return nullptr;
        };
        if (pthread_create(&worker, nullptr, run, &bands[k]) == 0) workers.push_back(worker);
        else rows(bands[k].from, bands[k].to);
    }
    rows(bands[0].from, bands[0].to);
    for (pthread_t worker : workers) pthread_join(worker, nullptr);
#endif
    env->SetIntArrayRegion(output, 0, count, reinterpret_cast<const jint *>(out.data()));
    return 0;
}

static int runCutout(Model *m, uint8_t *rgba, size_t stride, int width, int height, int size) {
    int code = 0;
    const cutout::Letterbox box = cutout::letterbox(width, height, size);
    float *alpha = static_cast<float *>(std::malloc(static_cast<size_t>(box.width) * box.height * sizeof(float)));
    if (!alpha) code = -2;
    if (code == 0) {
        ncnn::Mat result;
        {
            ncnn::Mat in(size, size, 3);
            if (in.empty()) code = -2;
            else if (in.cstep != static_cast<size_t>(size) * size) code = -1;
            if (code == 0 && !cutout::netInput(rgba, stride, width, height, size, box, static_cast<float *>(in.data))) code = -2;
            if (code == 0 && m->cancel) code = 1;
            if (code == 0) {
                ncnn::Extractor ex = m->extractor();
                if (ex.input(m->net.input_names()[0], in) != 0 || ex.extract(m->net.output_names()[0], result) != 0) code = -3;
            }
        }
#if NCNN_VULKAN
        if (m->blobVk) {
            m->blobVk->clear();
            m->stagingVk->clear();
        }
#endif
        if (code == 0 && (result.w != size || result.h != size || result.c < 1)) code = -3;
        if (code == 0) {
            const ncnn::Mat plane = result.channel(0);
            for (int y = 0; y < box.height; y++) std::memcpy(alpha + static_cast<size_t>(y) * box.width, plane.row(box.top + y) + box.left, sizeof(float) * box.width);
        }
    }
    if (code == 0 && m->cancel) code = 1;
    if (code == 0) cutout::clean(alpha, box.width, box.height);
    if (code == 0) code = cutout::refine(rgba, stride, width, height, alpha, box.width, box.height, m->cancel);
    std::free(alpha);
    return code;
}

#ifdef __ANDROID__
extern "C" JNIEXPORT jint JNICALL
Java_app_absentmotion_ai_AiNative_nativeCutout(JNIEnv *env, jobject, jlong handle, jobject bitmap, jint size) {
    Model *m = model(handle);
    AndroidBitmapInfo info;
    if (size < 32 || AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS || info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
        info.width < 1 || info.height < 1 || m->net.input_names().empty() || m->net.output_names().empty()) return -1;
    void *pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS || !pixels) return -2;
    auto *rgba = static_cast<uint8_t *>(pixels);
    cutout::unpremultiply(rgba, info.stride, static_cast<int>(info.width), static_cast<int>(info.height));
    int code = runCutout(m, rgba, info.stride, static_cast<int>(info.width), static_cast<int>(info.height), size);
    AndroidBitmap_unlockPixels(env, bitmap);
    return code;
}
#else
extern "C" JNIEXPORT jint JNICALL
Java_app_absentmotion_ai_DeskAiNative_nativeCutoutPixels(JNIEnv *env, jobject, jlong handle, jintArray pixels, jint width, jint height, jint size) {
    if (!pixels || size < 32 || width < 1 || height < 1 || int64_t(width) * height > env->GetArrayLength(pixels)) return -1;
    Model *m = model(handle);
    if (!m || m->net.input_names().empty() || m->net.output_names().empty()) return -1;
    std::vector<jint> argb(static_cast<size_t>(width) * height);
    env->GetIntArrayRegion(pixels, 0, static_cast<jsize>(argb.size()), argb.data());
    if (env->ExceptionCheck()) return -2;
    std::vector<uint8_t> rgba(argb.size() * 4);
    for (size_t i = 0; i < argb.size(); i++) {
        rgba[4 * i] = (argb[i] >> 16) & 255;
        rgba[4 * i + 1] = (argb[i] >> 8) & 255;
        rgba[4 * i + 2] = argb[i] & 255;
        rgba[4 * i + 3] = static_cast<uint32_t>(argb[i]) >> 24;
    }
    int code = runCutout(m, rgba.data(), static_cast<size_t>(width) * 4, width, height, size);
    if (code == 0) {
        for (size_t i = 0; i < argb.size(); i++) argb[i] = static_cast<jint>((uint32_t(rgba[4*i+3]) << 24) | (uint32_t(rgba[4*i]) << 16) | (uint32_t(rgba[4*i+1]) << 8) | rgba[4*i+2]);
        env->SetIntArrayRegion(pixels, 0, static_cast<jsize>(argb.size()), argb.data());
    }
    return code;
}
#endif

extern "C" JNIEXPORT jint JNICALL
Java_app_absentmotion_ai_AiNative_nativeForward(JNIEnv *env, jobject, jlong handle, jfloatArray input, jintArray shapes, jfloatArray output, jintArray outShapes) {
    Model *m = model(handle);
    jint result = aiforward::run(env, m, input, shapes, output, outShapes);
#if NCNN_VULKAN
    if (m && m->blobVk) {
        m->blobVk->clear();
        m->stagingVk->clear();
    }
#endif
    return result;
}

extern "C" JNIEXPORT jlong JNICALL
Java_app_absentmotion_ai_AiNative_nativeOpenStrict(JNIEnv *env, jobject, jstring param, jstring bin, jboolean checked) {
    auto *m = new (std::nothrow) Model;
    if (!m) return 0;
    ncnn::Option &opt = m->net.opt;
    opt.num_threads = std::clamp(ncnn::get_big_cpu_count(), 1, 8);
    opt.lightmode = true;
    opt.use_vulkan_compute = false;
    opt.use_fp16_storage = false;
    opt.use_fp16_packed = false;
    opt.use_fp16_arithmetic = false;
    opt.use_local_pool_allocator = false;
    m->net.register_custom_layer("rife.Warp", Warp_layer_creator);
    ModelPath paramPath = text(env, param);
    ModelPath binPath = text(env, bin);
    m->checked = checked;
    const auto weights = [&] {
        if (!checked) return m->net.load_model(binPath.c_str());
        return aiforward::known(m->net) ? m->net.load_model(aiforward::Weights(openModel(binPath.c_str()))) : -1;
    };
    if (paramPath.empty() || binPath.empty() ||
        m->net.load_param(paramPath.c_str()) != 0 || weights() != 0 || m->net.input_names().empty() || m->net.output_names().empty()) {
        delete m;
        return 0;
    }
    return reinterpret_cast<jlong>(m);
}
