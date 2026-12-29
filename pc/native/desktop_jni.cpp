#include <filesystem>
#include <fstream>
#include <jni.h>
#include <algorithm>
#include <array>
#include <cstring>
#include <deque>
#include <atomic>
#include <chrono>
#include <clocale>
#include <cmath>
#include <cstdlib>
#include <map>
#include <memory>
#include <mutex>
#include <set>
#include <string>
#include <vector>
#ifdef __GLIBC__
#include <malloc.h>
#endif
#include "effects.h"
#include "interpolation.h"
#include "scene.h"
#include "easing.h"
#include "textanim.h"
#include "gpu.h"
#include "gpu3d.h"
#include "drawing_watch.h"
#include "trails.h"
#include "drawing.h"
#include "text.h"
#include "preview.h"
#include "video.h"
#include "include/core/SkBitmap.h"
#include "include/core/SkCanvas.h"
#include "include/core/SkColorSpace.h"
#include "include/core/SkData.h"
#include "include/core/SkImage.h"
#include "include/core/SkImageGenerator.h"
#include "include/core/SkSurface.h"
#include "include/codec/SkCodec.h"
#include "include/core/SkPixmap.h"
#include "include/core/SkStream.h"
#include "include/encode/SkWebpEncoder.h"
#include "include/gpu/ganesh/SkImageGanesh.h"
#include "include/gpu/ganesh/SkSurfaceGanesh.h"
#include "include/gpu/ganesh/GrDirectContext.h"
#include "include/private/gpu/ganesh/GrTextureGenerator.h"
#include "src/gpu/ganesh/GrRecordingContextPriv.h"
#include "src/gpu/ganesh/SurfaceFillContext.h"
#ifdef __APPLE__
#include <TargetConditionals.h>
extern "C" void* objc_autoreleasePoolPush(void);
extern "C" void objc_autoreleasePoolPop(void*);
struct AutoReleaseScope {
    void* pool = objc_autoreleasePoolPush();
    ~AutoReleaseScope() { objc_autoreleasePoolPop(pool); }
};
#include <mach/mach.h>
#include <unistd.h>
#if TARGET_OS_IPHONE
#include <os/proc.h>
#endif
static size_t Ram() {
    static const size_t ram = [] {
#if TARGET_OS_SIMULATOR
        if (const char* mb = std::getenv("AM_RAM_MB")) return (size_t)std::atoll(mb) << 20;
#endif
        const long pages = sysconf(_SC_PHYS_PAGES), page = sysconf(_SC_PAGE_SIZE);
        return pages > 0 && page > 0 ? (size_t)pages * (size_t)page : size_t(0);
    }();
    return ram;
}
size_t AmMetalAllocated();
static size_t Footprint() {
    task_vm_info_data_t info{};
    mach_msg_type_number_t count = TASK_VM_INFO_COUNT;
    if (task_info(mach_task_self(), TASK_VM_INFO, (task_info_t)&info, &count) != KERN_SUCCESS) return SIZE_MAX;
    return std::max((size_t)info.phys_footprint, AmMetalAllocated());
}
static bool MemoryHeavy(size_t used) { return used > Ram() / 8; }
#if TARGET_OS_IPHONE
static bool LowRamMac() { return false; }
#else
static bool LowRamMac() { const size_t ram = Ram(); return ram > 0 && ram <= (size_t(8704) << 20); }
#endif
static bool MemoryTight(size_t used) {
#if TARGET_OS_IPHONE && !TARGET_OS_SIMULATOR
    return os_proc_available_memory() < (size_t(1) << 30);
#else
    return used > Ram() / 5 * 2;
#endif
}
static bool MemoryCritical(size_t used) {
#if TARGET_OS_IPHONE && !TARGET_OS_SIMULATOR
    return os_proc_available_memory() < (size_t(1) << 29);
#else
    return used > Ram() / 20 * 11;
#endif
}
#if TARGET_OS_IPHONE
static size_t PictureRoom(size_t) { return 0; }
#else
static size_t PictureRoom(size_t) { return LowRamMac() ? 0 : Ram() / 16; }
#endif
#else
struct AutoReleaseScope {};
static size_t PictureRoom(size_t budget) { return budget / 4; }
static size_t Footprint() { return 0; }
static bool MemoryHeavy(size_t) { return true; }
static bool LowRamMac() { return false; }
static bool MemoryTight(size_t) { return false; }
static bool MemoryCritical(size_t) { return false; }
#endif

struct DesktopMosh {
    am::MoshParams params;
    std::vector<int64_t> done;
    std::vector<int64_t> pts;
    sk_sp<SkImage> state, previous, motion;
};

static std::atomic<int> DesktopGpuState{-1};
static std::atomic<bool> SoftwareOnly{false};
static std::mutex GpuNameLock;
static thread_local std::array<float, 3> PreviewTimes{};
static std::string GpuName;

struct ExportRead {
    int width = 0, height = 0;
    std::unique_ptr<const SkImage::AsyncReadResult> pixels;
    bool done = false;
};

struct PreviewRead {
    std::unique_ptr<const SkImage::AsyncReadResult> pixels;
    int width = 0, height = 0;
    std::atomic<bool> done{false};
};
struct PictureShape {
    sk_sp<SkImage> mask;
    sk_sp<SkImage> part;
    SkIRect box = SkIRect::MakeEmpty();
    std::shared_ptr<SkBitmap> kept;
};

struct DesktopPair {
    sk_sp<SkImage> a, b, flow;
    am::Motion motion;
    am::InterpolationParams params;
    bool used = false;
};
struct Desktop {
    am::Scene scene;
    am::SceneKeys sceneKeys;
    am::EffectRuntime runtime;
    std::map<std::string, sk_sp<SkImage>> pictures;
    std::map<std::string, PictureShape> masks;
    size_t keptBudget = size_t(LowRamMac() ? 64 : 256) << 20;
    size_t cacheLimit = 0, cacheRoof = 0, drawnBytes = 0;
    std::set<const SkImage*> drawn;
    std::map<std::pair<std::string, int64_t>, sk_sp<SkImage>> layerPictures;
    std::map<std::pair<std::string, int64_t>, DesktopMosh> mosh;
    std::map<std::pair<std::string, int64_t>, DesktopPair> pairs;
    int slowWorks = -1;
    am::Trails trails;
    std::unique_ptr<DesktopGpu> gpu;
    bool cameraView = true;
    am::SpaceView spaceView;
    bool accurateBlur = true;
    bool playing = false, moving = false, small = false;
    std::vector<uint8_t> frameBytes;
    std::shared_ptr<ExportRead> exportPending;
    sk_sp<SkSurface> exportSurface;
    sk_sp<SkSurface> previewSurface;
    std::deque<std::shared_ptr<PreviewRead>> previewReads;
    am::ShownPreview shown;
    bool follows() const { return playing && !accurateBlur && !spaceView.enabled && !lost(); }
    int exportFrames = 0;
    Desktop() : gpu(std::getenv("AM_SOFTWARE_RENDER") || SoftwareOnly.load() ? nullptr : CreateDesktopGpu()) {
        if (gpu) { std::lock_guard<std::mutex> lock(GpuNameLock); GpuName = gpu->name; }
        DesktopGpuState = gpu && gpu->context() ? 1 : 0;
        if (gpu && gpu->context()) {
#ifdef AM_IOS
            const size_t minCache = size_t(64) << 20;
            keptBudget = minCache;
#else
            const size_t minCache = size_t(128) << 20;
#endif
#ifdef AM_IOS
            const size_t most = std::clamp(Ram() / 24, size_t(96) << 20, size_t(512) << 20);
#else
            const size_t most = LowRamMac() ? size_t(256) << 20 : size_t(512) << 20;
#endif
            cacheLimit = std::clamp(gpu->budget ? gpu->budget / 4 : most, minCache, most);
            cacheRoof = std::max(cacheLimit, std::min(PictureRoom(gpu->budget), size_t(1) << 30));
            gpu->context()->setResourceCacheLimit(cacheLimit);
        }
        trails.layerBudget = size_t(LowRamMac() ? 64 : 128) << 20;
        trails.budget = size_t(LowRamMac() ? 192 : 384) << 20;
#ifdef AM_IOS
        trails.budget = std::clamp(Ram() / 32, size_t(96) << 20, trails.budget);
        trails.layerBudget = trails.budget / 3;
#endif
        if (gpu && gpu->budget) {
            trails.budget = std::min(trails.budget, gpu->budget / 4);
            trails.layerBudget = std::min(trails.layerBudget, trails.budget / 3);
        }
    }
    ~Desktop() { previewReads.clear(); exportPending.reset(); exportSurface.reset(); previewSurface.reset(); trails.clear(); mosh.clear(); pairs.clear(); layerPictures.clear(); masks.clear(); pictures.clear(); am::gpu3d::Trim(); }
    am::MediaPictures maskLookup() {
        return [this](const std::string& uri, int64_t) -> sk_sp<SkImage> {
            auto it = masks.find(uri);
            return it == masks.end() ? nullptr : it->second.mask;
        };
    }
    void fitCache() {
        if (gpu && gpu->context()) gpu->context()->setResourceCacheLimit(drawnBytes > cacheRoof ? cacheLimit : std::max(cacheLimit, drawnBytes));
        drawn.clear();
        drawnBytes = size_t(128) << 20;
    }
    am::MediaPictures media() {
        return [this](const std::string& uri, int64_t layer) -> sk_sp<SkImage> {
            auto found = layerPictures.find({uri, layer});
            if (found != layerPictures.end()) return found->second;
            auto it = pictures.find(uri);
            if (it == pictures.end()) return nullptr;
            if (drawn.insert(it->second.get()).second) {
                const auto shape = masks.find(uri);
                const SkISize size = moving && shape != masks.end() && shape->second.part ? shape->second.box.size() : it->second->dimensions();
                drawnBytes += (size_t)size.width() * size.height() * 16 / 3;
            }
            return it->second;
        };
    }
    am::LayerEffects effects(double time) {
        runtime.audioTime(time);
        am::LayerEffects fx;
        fx.active = [this](const am::Layer& l) { return runtime.active(l); };
        fx.lifted = [this](const am::Layer& l) { return runtime.lifted(l); };
        fx.spills = [this](const am::Layer& l, double t) { return runtime.spills(l, t); };
        fx.behind = [this](const am::Layer& l) { return runtime.behind(l); };
        fx.reach = [this](const am::Layer& l, double t) { return runtime.reach(l, t); };
        fx.wraps = [this](const am::Layer& l) { return runtime.wraps(l); };
        fx.overhang = [this](const am::Layer& l, double timeMs) { return runtime.overhang(l, timeMs); };
        fx.glow = [this](const am::Layer& l, double timeMs) { return runtime.glow(l, timeMs); };
        fx.steady = [this](const am::Layer& l, float a, float b) { return runtime.steady(l, a, b); };
        fx.clocked = [this](const am::Layer& l, float t) { return runtime.clocked(l, t); };
        fx.turn = [this](const am::Layer& l, double t, SkPoint* c) { return runtime.turnCorners(l, t, c); };
        fx.cut = [this](const std::string& uri, const SkImage* whole, SkIRect* box) -> sk_sp<SkImage> {
            if (!moving) return nullptr;
            const auto shape = masks.find(uri);
            const auto picture = pictures.find(uri);
            if (shape == masks.end() || picture == pictures.end() || picture->second.get() != whole) return nullptr;
            *box = shape->second.box;
            return shape->second.part;
        };
        fx.past = [this](const std::string& uri, int64_t layer, int copy, float gain) { return trails.at(uri, layer, copy, gain); };
        fx.slice = [this](const std::string& uri, int64_t layer, int slice, int slices, bool whole) { return trails.slice(uri, layer, slice, slices, whole); };
        fx.draw = [this](SkCanvas* c, const am::Scene& s, const am::Layer& l, double t, const SkRect& r, const SkMatrix& m, const std::function<void(SkCanvas*)>& src, const std::function<void(SkCanvas*)>& below, const std::function<void(SkCanvas*)>& over) {
            Drawing.layer = &l;
            return runtime.draw(c, s, l, t, r, m, src, below, [this](int w, int h, const std::function<void(SkCanvas*)>& paint, std::vector<uint8_t>* rgba) {
                return offscreen(w, h, false, paint, rgba);
            }, nullptr, 0, over);
        };
        fx.grabPremul = [this](int w, int h, const std::function<void(SkCanvas*)>& paint, std::vector<uint8_t>* rgba) {
            return offscreen(w, h, true, paint, rgba);
        };
        return fx;
    }
    sk_sp<SkSurface> surface(const SkImageInfo& info) {
        auto made = gpu && gpu->context() ? SkSurfaces::RenderTarget(gpu->context(), skgpu::Budgeted::kYes, info) : nullptr;
        return made ? made : SkSurfaces::Raster(info);
    }
    am::Trails::Shrink shrink() {
        return [this](const sk_sp<SkImage>& image, int width, int height) -> sk_sp<SkImage> {
            auto s = surface(SkImageInfo::Make(width, height, kRGBA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB()));
            if (!s) return nullptr;
            s->getCanvas()->clear(SK_ColorTRANSPARENT);
            s->getCanvas()->drawImageRect(image, SkRect::MakeIWH(width, height), SkSamplingOptions(SkCubicResampler::CatmullRom()));
            return s->makeImageSnapshot();
        };
    }
    bool take(JNIEnv* e, jbyteArray out) {
        const std::shared_ptr<ExportRead> read = std::move(exportPending);
        if (!read) return false;
        GrDirectContext* context = gpu ? gpu->context() : nullptr;
        if (!read->done && context) {
            context->submit(GrSyncCpu::kYes);
            context->checkAsyncWorkCompletion();
        }
        if (lost()) return false;
        const size_t row = (size_t)read->width * 4;
        if (!out || !read->pixels || read->pixels->count() != 1 || read->pixels->rowBytes(0) < row ||
            (int64_t)e->GetArrayLength(out) < (int64_t)row * read->height) return false;
        const auto* from = (const jbyte*)read->pixels->data(0);
        const size_t stride = read->pixels->rowBytes(0);
        if (stride == row) e->SetByteArrayRegion(out, 0, (jsize)(row * read->height), from);
        else for (int y = 0; y < read->height; ++y) e->SetByteArrayRegion(out, (jsize)(y * row), (jsize)row, from + y * stride);
        return true;
    }
    bool lost() const { return gpu && gpu->context() && gpu->context()->abandoned(); }
    bool offscreen(int width, int height, bool premultiplied, const std::function<void(SkCanvas*)>& paint, std::vector<uint8_t>* rgba) {
        if (width <= 0 || height <= 0 || lost()) return false;
        auto info = SkImageInfo::Make(width, height, kRGBA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
        auto s = surface(info);
        if (!s) return false;
        s->getCanvas()->clear(SK_ColorTRANSPARENT);
        paint(s->getCanvas());
        void* probe = std::malloc((size_t)width * height * 4);
        if (!probe) return false;
        std::free(probe);
        rgba->resize((size_t)width * height * 4);
        return s->readPixels(premultiplied ? info : info.makeAlphaType(kUnpremul_SkAlphaType), rgba->data(), (size_t)width * 4, 0, 0);
    }
};

static jbyteArray bytes(JNIEnv* e, const std::vector<uint8_t>& v) {
    auto r = e->NewByteArray((jsize)v.size());
    if (!r) return nullptr;
    e->SetByteArrayRegion(r, 0, (jsize)v.size(), (const jbyte*)v.data());
    return r;
}

static jfloatArray floats(JNIEnv* e, const float* v, int n) {
    auto r = e->NewFloatArray(n);
    if (!r) return nullptr;
    e->SetFloatArrayRegion(r, 0, n, v);
    return r;
}

static std::string str(JNIEnv* env, jstring s) {
    if (!s) return {};
    const jsize length = env->GetStringLength(s);
    const jchar* chars = env->GetStringChars(s, nullptr);
    if (!chars) return {};
    std::string result;
    result.reserve((size_t)length);
    for (jsize i = 0; i < length; i++) {
        uint32_t c = chars[i];
        if (c >= 0xd800 && c <= 0xdbff && i + 1 < length && chars[i + 1] >= 0xdc00 && chars[i + 1] <= 0xdfff)
            c = 0x10000 + ((c - 0xd800) << 10) + (chars[++i] - 0xdc00);
        else if (c >= 0xd800 && c <= 0xdfff) c = 0xfffd;
        if (c < 0x80) result.push_back((char)c);
        else if (c < 0x800) {
            result.push_back((char)(0xc0 | (c >> 6)));
            result.push_back((char)(0x80 | (c & 0x3f)));
        } else if (c < 0x10000) {
            result.push_back((char)(0xe0 | (c >> 12)));
            result.push_back((char)(0x80 | ((c >> 6) & 0x3f)));
            result.push_back((char)(0x80 | (c & 0x3f)));
        } else {
            result.push_back((char)(0xf0 | (c >> 18)));
            result.push_back((char)(0x80 | ((c >> 12) & 0x3f)));
            result.push_back((char)(0x80 | ((c >> 6) & 0x3f)));
            result.push_back((char)(0x80 | (c & 0x3f)));
        }
    }
    env->ReleaseStringChars(s, chars);
    return result;
}
static Desktop* ptr(jlong h) {
    Desktop* d = reinterpret_cast<Desktop*>(h);
    if (d && d->gpu) d->gpu->context();
    return d;
}
GrDirectContext* DesktopContext(jlong h) { return ptr(h)->gpu ? ptr(h)->gpu->context() : nullptr; }
bool DesktopPlaying(jlong h) { return reinterpret_cast<Desktop*>(h)->playing; }
static void FreeGraphics(jlong h) {
    GrDirectContext* context = DesktopContext(h);
    if (!context) return;
    context->flushAndSubmit(GrSyncCpu::kYes);
    context->freeGpuResources();
}
std::string DesktopString(JNIEnv* env, jstring s) { return str(env, s); }
void DesktopInstall(jlong h, const std::string& uri, sk_sp<SkImage> image) { ptr(h)->pictures[uri] = std::move(image); }
void DesktopInstallLayer(jlong h, const std::string& uri, int64_t layer, sk_sp<SkImage> image) { ptr(h)->layerPictures[{uri, layer}] = std::move(image); }
static std::atomic<int64_t> Worked{0};
void DesktopWorked(int64_t amount) { Worked.fetch_add(amount, std::memory_order_relaxed); }
static void DrawCounted(SkCanvas* c, Desktop* d, double time, const am::LayerEffects& fx) {
    GrDirectContext* context = d->gpu ? d->gpu->context() : nullptr;
    int breaks = 0;
    const std::function<void()> step = [context, &breaks] {
        DesktopWorked(1);
        if (!context || ++breaks % 4) return;
        const size_t used = Footprint();
        const bool tight = MemoryTight(used);
        am::SetMemoryTight(tight);
        if (tight || MemoryHeavy(used)) context->flushAndSubmit(GrSyncCpu::kYes);
        else if (breaks % 24 == 0) context->flushAndSubmit(GrSyncCpu::kNo);
    };
    if (context) {
        const size_t used = Footprint();
        am::SetMemoryTight(MemoryTight(used));
        if (MemoryCritical(used)) {
            context->flushAndSubmit(GrSyncCpu::kYes);
            context->purgeUnlockedResources(GrPurgeResourceOptions::kAllResources);
        }
    }
    am::SetBreakEvery(true);
    am::SetLayerBreak(&step);
    d->fitCache();
    am::DrawScene(c, d->scene, time, d->media(), &fx);
    am::SetLayerBreak(nullptr);
    DesktopWorked(1);
}
namespace {
class RawPicture : public SkImageGenerator {
public:
    RawPicture(std::unique_ptr<SkCodec> codec, bool mirror, bool raw) : SkImageGenerator(Info(*codec, raw)), fCodec(std::move(codec)), fMirror(mirror) {}

protected:
    bool onGetPixels(const SkImageInfo& info, void* pixels, size_t rowBytes, const Options&) override {
        const SkCodec::Result result = fCodec->getPixels(info, pixels, rowBytes);
        if (result != SkCodec::kSuccess && result != SkCodec::kIncompleteInput && result != SkCodec::kErrorInInput) return false;
        const size_t pixel = info.bytesPerPixel();
        if (!fMirror) return true;
        for (int y = 0; y < info.height(); ++y) {
            auto* row = (uint8_t*)pixels + (size_t)y * rowBytes;
            for (int a = 0, b = info.width() - 1; a < b; ++a, --b) std::swap_ranges(row + a * pixel, row + (a + 1) * pixel, row + b * pixel);
        }
        return true;
    }

private:
    static SkImageInfo Info(const SkCodec& codec, bool raw) {
        const SkImageInfo info = raw ? codec.getInfo().makeColorSpace(nullptr) : codec.getInfo();
        return info.alphaType() == kUnpremul_SkAlphaType ? info.makeAlphaType(kPremul_SkAlphaType) : info;
    }
    std::unique_ptr<SkCodec> fCodec;
    bool fMirror;
};

class CutPicture : public GrTextureGenerator {
public:
    CutPicture(sk_sp<SkImage> source, const SkIRect& area, const SkIRect& box, std::weak_ptr<SkBitmap> kept)
        : GrTextureGenerator(source->imageInfo().makeDimensions(area.size())), fSource(std::move(source)), fArea(area), fBox(box), fKept(std::move(kept)) {}

protected:
    bool onGetPixels(const SkImageInfo& info, void* pixels, size_t rowBytes, const Options&) override {
        const std::shared_ptr<SkBitmap> kept = fKept.lock();
        if (!kept) return fSource->readPixels(nullptr, info, pixels, rowBytes, fArea.left(), fArea.top(), SkImage::kDisallow_CachingHint);
        if (fArea != fBox) SkPixmap(info, pixels, rowBytes).erase(SK_ColorTRANSPARENT);
        auto* at = (uint8_t*)pixels + (size_t)(fBox.top() - fArea.top()) * rowBytes + (size_t)(fBox.left() - fArea.left()) * info.bytesPerPixel();
        return kept->readPixels(info.makeDimensions(fBox.size()), at, rowBytes, 0, 0);
    }
    GrSurfaceProxyView onGenerateTexture(GrRecordingContext* context, const SkImageInfo& info, skgpu::Mipmapped mips, GrImageTexGenPolicy) override {
        const std::shared_ptr<SkBitmap> kept = fKept.lock();
        GrDirectContext* direct = GrAsDirectContext(context);
        if (!kept || !direct || mips == skgpu::Mipmapped::kYes) return {};
        auto texture = context->priv().makeSFC(info, "CutPicture");
        if (!texture) return {};
        if (fArea != fBox) texture->clear(SK_PMColor4fTRANSPARENT);
        if (!texture->writePixels(direct, kept->pixmap(), {fBox.left() - fArea.left(), fBox.top() - fArea.top()})) return {};
        return texture->readSurfaceView();
    }

private:
    const sk_sp<SkImage> fSource;
    const SkIRect fArea, fBox;
    const std::weak_ptr<SkBitmap> fKept;
};

SkIRect UsedPart(const SkPixmap& pixels) {
    const int w = pixels.width(), h = pixels.height();
    if (pixels.info().bytesPerPixel() != 4 || (int64_t)w * h < 512 * 512) return SkIRect::MakeEmpty();
    int left = w, right = 0, top = h, bottom = 0;
    for (int y = 0; y < h; ++y) {
        const auto* row = (const uint32_t*)pixels.addr(0, y);
        int a = 0, b = w;
        while (a < w && !row[a]) ++a;
        if (a == w) continue;
        while (!row[b - 1]) --b;
        left = std::min(left, a);
        right = std::max(right, b);
        top = std::min(top, y);
        bottom = y + 1;
    }
    const SkIRect box = SkIRect::MakeLTRB(std::max(0, left - 16) & ~31, std::max(0, top - 16) & ~31, std::min(w, (right + 47) & ~31), std::min(h, (bottom + 47) & ~31));
    return right && (int64_t)box.width() * box.height() * 4 <= (int64_t)w * h * 3 ? box : SkIRect::MakeEmpty();
}

sk_sp<SkImage> PictureAsStored(sk_sp<SkData> data, bool raw) {
    auto codec = SkCodec::MakeFromData(data);
    const SkEncodedOrigin origin = codec ? codec->getOrigin() : kTopLeft_SkEncodedOrigin;
    if (origin == kTopLeft_SkEncodedOrigin && !(raw && codec)) return SkImages::DeferredFromEncodedData(data);
    const bool mirror = origin == kTopRight_SkEncodedOrigin || origin == kBottomLeft_SkEncodedOrigin ||
                        origin == kLeftTop_SkEncodedOrigin || origin == kRightBottom_SkEncodedOrigin;
    return SkImages::DeferredFromGenerator(std::make_unique<RawPicture>(std::move(codec), mirror, raw));
}
}

#define JNI(name) Java_app_absentmotion_pc_engine_DesktopNative_##name
extern "C" {
JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM*, void*) {
    setlocale(LC_NUMERIC, "C");
#ifdef __GLIBC__
    mallopt(M_MMAP_THRESHOLD, 1 << 20);
    mallopt(M_TRIM_THRESHOLD, 16 << 20);
#endif
    return JNI_VERSION_1_8;
}
JNIEXPORT jlong JNICALL JNI(create)(JNIEnv*, jobject) { return reinterpret_cast<jlong>(new Desktop()); }
JNIEXPORT jint JNICALL JNI(gpuState)(JNIEnv*, jobject) { return DesktopGpuState.load(); }
JNIEXPORT void JNICALL JNI(useSoftware)(JNIEnv*, jobject, jboolean on) { SoftwareOnly.store(on); }
JNIEXPORT jboolean JNICALL JNI(gpuLost)(JNIEnv*, jobject, jlong h) { return ptr(h)->lost(); }
JNIEXPORT void JNICALL JNI(trim)(JNIEnv*, jobject, jlong h) {
    AutoReleaseScope autoreleaseScope;
    Desktop* d = ptr(h);
    d->previewSurface.reset();
    if (!d->exportPending) d->exportSurface.reset();
    std::vector<uint8_t>().swap(d->frameBytes);
    d->runtime.forgetHeld(true);
    for (auto& [uri, shape] : d->masks) shape.kept.reset();
    am::gpu3d::Trim();
    FreeGraphics(h);
}
JNIEXPORT void JNICALL JNI(release)(JNIEnv* e, jobject o, jlong h) {
    Desktop* d = ptr(h);
    d->trails.clear();
    d->mosh.clear();
    d->pairs.clear();
    d->layerPictures.clear();
    d->masks.clear();
    JNI(trim)(e, o, h);
}
JNIEXPORT jlong JNICALL JNI(gpuBytes)(JNIEnv*, jobject, jlong h) {
    size_t bytes = 0;
    if (GrDirectContext* context = DesktopContext(h)) context->getResourceCacheUsage(nullptr, &bytes);
    return (jlong)bytes;
}
JNIEXPORT jstring JNICALL JNI(gpuName)(JNIEnv* e, jobject) {
    std::lock_guard<std::mutex> lock(GpuNameLock);
    return e->NewStringUTF(GpuName.c_str());
}
JNIEXPORT void JNICALL JNI(destroy)(JNIEnv*, jobject, jlong h) {
    AutoReleaseScope autoreleaseScope;
    ptr(h)->runtime.forgetHeld(true);
    delete ptr(h);
}
JNIEXPORT void JNICALL JNI(setAudio)(JNIEnv* env, jobject, jlong h, jlong source, jbyteArray bytes) {
    const jsize n = env->GetArrayLength(bytes);
    if (n < 0 || n > 16 * 1024 * 1024 || n % 36) return;
    std::vector<uint8_t> data(n);
    if (n) env->GetByteArrayRegion(bytes, 0, n, reinterpret_cast<jbyte*>(data.data()));
    ptr(h)->shown.forget();
    if (!env->ExceptionCheck()) ptr(h)->runtime.setAudio(source, std::move(data));
}
JNIEXPORT void JNICALL JNI(effectPicture)(JNIEnv* e, jobject, jstring name, jbyteArray png) {
    std::vector<uint8_t> data((size_t)e->GetArrayLength(png));
    if (!data.empty()) e->GetByteArrayRegion(png, 0, (jsize)data.size(), reinterpret_cast<jbyte*>(data.data()));
    am::SetEffectPicture(str(e, name), data.data(), data.size());
}
JNIEXPORT jstring JNICALL JNI(loadEffect)(JNIEnv* e, jobject, jlong h, jstring xml) {
    ptr(h)->shown.forget();
    return e->NewStringUTF(ptr(h)->runtime.load(str(e, xml)).c_str());
}
JNIEXPORT jstring JNICALL JNI(setScene)(JNIEnv* e, jobject, jlong h, jstring xml, jboolean keepHeld) {
    std::string error;
    ptr(h)->shown.forget();
    if (!am::ParseScene(str(e, xml), &ptr(h)->scene, &error, &ptr(h)->sceneKeys)) return e->NewStringUTF(error.c_str());
    if (!keepHeld) {
        ptr(h)->runtime.forgetHeld();
        ptr(h)->pairs.clear();
    }
    am::gpu3d::InvalidateCache();
    return nullptr;
}
JNIEXPORT jstring JNICALL JNI(setSceneFile)(JNIEnv* e, jobject, jlong h, jstring path, jboolean keepHeld) {
    const auto filename = str(e, path);
    if (e->ExceptionCheck()) return nullptr;
    std::ifstream source(std::filesystem::path(std::u8string(filename.begin(), filename.end())), std::ios::binary);
    am::Scene next;
    std::string error;
    if (!am::ParseScene(source, &next, &error)) return e->NewStringUTF(error.c_str());
    if (!keepHeld) {
        ptr(h)->runtime.forgetHeld();
        ptr(h)->pairs.clear();
    }
    ptr(h)->shown.forget();
    ptr(h)->scene = std::move(next);
    ptr(h)->sceneKeys.layers.clear();
    am::gpu3d::InvalidateCache();
    return nullptr;
}
JNIEXPORT jboolean JNICALL JNI(setPicture)(JNIEnv* e, jobject, jlong h, jstring uri, jstring path, jboolean raw) {
    const auto name = str(e, path);
    std::ifstream file(std::filesystem::path(std::u8string(name.begin(), name.end())), std::ios::binary | std::ios::ate);
    sk_sp<SkData> data;
    if (file) {
        const auto size = (size_t)file.tellg();
        file.seekg(0);
        data = SkData::MakeUninitialized(size);
        if (!file.read(static_cast<char*>(data->writable_data()), (std::streamsize)size)) data = nullptr;
    }
    auto image = data ? PictureAsStored(data, raw) : nullptr;
    if (!image) return false;
    auto* d = ptr(h);
    const auto key = str(e, uri);
    d->masks.erase(key);
    if (!image->isOpaque() && image->width() > 0 && image->height() > 0) {
        PictureShape shape;
        const auto solid = image->makeRasterImage(nullptr, SkImage::kAllow_CachingHint);
        const float scale = std::min(1.0f, 256.0f / std::max(image->width(), image->height()));
        auto surface = SkSurfaces::Raster(SkImageInfo::MakeA8(std::max(1, (int)std::lround(image->width() * scale)), std::max(1, (int)std::lround(image->height() * scale))));
        if (surface) {
            surface->getCanvas()->clear(SK_ColorTRANSPARENT);
            surface->getCanvas()->drawImageRect(solid ? solid : image, SkRect::MakeWH((float)surface->width(), (float)surface->height()), SkSamplingOptions(SkFilterMode::kLinear));
            shape.mask = surface->makeImageSnapshot();
        }
        SkPixmap pixels;
        if (solid && solid->peekPixels(&pixels) && !(shape.box = UsedPart(pixels)).isEmpty()) {
            const SkImageInfo info = pixels.info().makeDimensions(shape.box.size());
            size_t used = info.computeMinByteSize();
            for (const auto& [other, seen] : d->masks) if (seen.kept) used += seen.kept->computeByteSize();
            auto kept = std::make_shared<SkBitmap>();
            if (used <= d->keptBudget && kept->tryAllocPixels(info) && pixels.readPixels(kept->pixmap(), shape.box.left(), shape.box.top())) shape.kept = std::move(kept);
            shape.part = SkImages::DeferredFromGenerator(std::make_unique<CutPicture>(image, shape.box, shape.box, shape.kept));
            if (shape.kept) image = SkImages::DeferredFromGenerator(std::make_unique<CutPicture>(image, SkIRect::MakeSize(image->dimensions()), shape.box, shape.kept));
        }
        d->masks[key] = std::move(shape);
    }
    if (!d->pictures.count(key)) d->runtime.forgetHeld();
    d->pictures[key] = image;
    return true;
}
JNIEXPORT jboolean JNICALL JNI(setFrame)(JNIEnv* e, jobject, jlong h, jstring uri, jint w, jint height, jbyteArray bytes) {
    if (w <= 0 || height <= 0 || (int64_t)w * height * 4 != e->GetArrayLength(bytes)) return false;
    auto data = SkData::MakeUninitialized((size_t)w * height * 4);
    e->GetByteArrayRegion(bytes, 0, e->GetArrayLength(bytes), (jbyte*)data->writable_data());
    auto info = SkImageInfo::Make(w, height, kRGBA_8888_SkColorType, kUnpremul_SkAlphaType, SkColorSpace::MakeSRGB());
    Desktop* d = ptr(h);
    const auto key = str(e, uri);
    d->masks.erase(key);
    if (!d->pictures.count(key)) d->runtime.forgetHeld();
    d->pictures[key] = SkImages::RasterFromData(info, data, (size_t)w * 4);
    return true;
}
static sk_sp<SkImage> frameImage(JNIEnv* e, jint w, jint height, jbyteArray bytes) {
    if (!bytes || w <= 0 || height <= 0 || (int64_t)w * height * 4 != e->GetArrayLength(bytes)) return nullptr;
    auto data = SkData::MakeUninitialized((size_t)w * height * 4);
    e->GetByteArrayRegion(bytes, 0, e->GetArrayLength(bytes), (jbyte*)data->writable_data());
    auto info = SkImageInfo::Make(w, height, kRGBA_8888_SkColorType, kUnpremul_SkAlphaType, SkColorSpace::MakeSRGB());
    return SkImages::RasterFromData(info, data, (size_t)w * 4);
}
JNIEXPORT void JNICALL JNI(clearLayerFrames)(JNIEnv*, jobject, jlong h) {
    auto* d = ptr(h);
    d->layerPictures.clear();
    std::erase_if(d->pairs, [](const auto& item) { return !item.second.used; });
    for (auto& [key, pair] : d->pairs) pair.used = false;
}
JNIEXPORT jboolean JNICALL JNI(hasLayerFrame)(JNIEnv* e, jobject, jlong h, jstring uri, jlong layer) { return ptr(h)->layerPictures.count({str(e, uri), layer}) != 0; }
JNIEXPORT void JNICALL JNI(forgetHeld)(JNIEnv*, jobject, jlong h) { ptr(h)->runtime.forgetHeld(); }
JNIEXPORT void JNICALL JNI(dropVideo)(JNIEnv* e, jobject, jlong h, jstring uri) {
    auto* d = ptr(h);
    const auto key = str(e, uri);
    std::erase_if(d->mosh, [&](const auto& item) { return item.first.first == key; });
    std::erase_if(d->layerPictures, [&](const auto& item) { return item.first.first == key; });
    std::erase_if(d->pairs, [&](const auto& item) { return item.first.first == key; });
    d->trails.dropUri(key);
    d->masks.erase(key);
    d->pictures.erase(key);
}
JNIEXPORT jboolean JNICALL JNI(setLayerFrame)(JNIEnv* e, jobject, jlong h, jstring uri, jlong layer, jint w, jint height, jbyteArray data) {
    auto image = frameImage(e, w, height, data);
    if (!image) return false;
    ptr(h)->layerPictures[{str(e, uri), layer}] = std::move(image);
    return true;
}
JNIEXPORT jboolean JNICALL JNI(interpolate)(JNIEnv* e, jobject, jlong h, jstring uri, jlong layer, jint w, jint height,
                                           jbyteArray first, jbyteArray second, jbyteArray before, jbyteArray after, jbyteArray made,
                                           jfloat t, jint mode, jfloat blur, jfloatArray parameters) {
    AutoReleaseScope autoreleaseScope;
    auto* d = ptr(h);
    const auto key = std::make_pair(str(e, uri), (int64_t)layer);
    float p[8] = {4, 5, 6, 1, 0.15f, 4, 0, 0};
    if (parameters) e->GetFloatArrayRegion(parameters, 0, std::min<jsize>(8, e->GetArrayLength(parameters)), p);
    const am::InterpolationParams params{(int)p[0], (int)p[1], (int)p[2], (int)p[3], p[4], (int)p[5], p[6] > 0};
    const am::GpuContext context{nullptr, nullptr, DesktopContext(h)};
    DesktopPair& pair = d->pairs[key];
    if (!(p[7] > 0) || !pair.a || !pair.b || !(pair.params == params) || pair.a->width() != w || pair.a->height() != height) {
        const auto held = [&](jbyteArray pixels) {
            auto image = frameImage(e, w, height, pixels);
            auto texture = image && context.ganesh ? SkImages::TextureFromImage(context.ganesh, image.get()) : nullptr;
            return texture ? texture : image;
        };
        pair = {held(first), held(second)};
        pair.params = params;
    }
    pair.used = true;
    if (!pair.a || !pair.b) return false;
    const am::InterpolationParams usual = params.slow ? am::InterpolationParams{4, 5, 6, 2} : params;
    if ((mode == 2 || blur > 0) && !pair.flow) {
        am::FlowStats stats;
        if (params.slow && d->slowWorks < 0) {
            d->slowWorks = am::MotionWorks(context, [&](const sk_sp<SkImage>& image, std::vector<uint8_t>* rgba) {
                rgba->resize((size_t)image->width() * image->height() * 4);
                return image->readPixels(context.ganesh, image->imageInfo().makeColorType(kRGBA_8888_SkColorType), rgba->data(), (size_t)image->width() * 4, 0, 0);
            });
        }
        if (params.slow && d->slowWorks > 0 && am::FindMotion(context, pair.a, pair.b, &pair.motion, &stats)) pair.flow = pair.motion.flow;
        if (!pair.flow) {
            pair.motion = {};
            pair.flow = am::EstimateFlow(context, pair.a, pair.b, usual, &stats);
        }
        if (!pair.flow) return false;
    }
    const bool slow = pair.motion.flow != nullptr;
    double ms = 0;
    auto prior = before ? frameImage(e, w, height, before) : nullptr;
    auto next = after ? frameImage(e, w, height, after) : nullptr;
    auto image = mode == 0 ? pair.a : mode == 3 ? frameImage(e, w, height, made) : mode == 2 && slow ? am::MoveFrame(context, pair.a, pair.b, pair.motion, t, &ms) :
        am::SynthesizeFrame(context, pair.a, pair.b, mode == 2 ? pair.flow : nullptr, t, usual.divisor, &ms, prior, next);
    if (image && blur > 0) image = am::MotionBlur(context, image, pair.flow, t, blur, slow ? pair.motion.divisor : usual.divisor);
    if (!image) return false;
    d->layerPictures[key] = std::move(image);
    return true;
}
JNIEXPORT jlongArray JNICALL JNI(videoTrail)(JNIEnv* e, jobject, jlong h, jstring uri, jlong layer, jlong shown, jlongArray tags, jfloat step) {
    auto* d = ptr(h);
    const auto key = std::make_pair(str(e, uri), (int64_t)layer);
    std::vector<int64_t> wanted((size_t)e->GetArrayLength(tags));
    e->GetLongArrayRegion(tags, 0, (jsize)wanted.size(), reinterpret_cast<jlong*>(wanted.data()));
    const auto found = d->layerPictures.find(key);
    const std::vector<int64_t> missing = d->trails.plan(key, shown, wanted, step, found == d->layerPictures.end() ? nullptr : found->second, d->shrink());
    jlongArray out = e->NewLongArray((jsize)missing.size());
    if (out) e->SetLongArrayRegion(out, 0, (jsize)missing.size(), reinterpret_cast<const jlong*>(missing.data()));
    return out;
}
JNIEXPORT jboolean JNICALL JNI(videoTrailKeep)(JNIEnv* e, jobject, jlong h, jstring uri, jlong layer, jlong tag) {
    auto* d = ptr(h);
    const auto key = std::make_pair(str(e, uri), (int64_t)layer);
    const auto found = d->layerPictures.find(key);
    return found != d->layerPictures.end() && d->trails.keep(key, tag, found->second, d->shrink());
}
JNIEXPORT void JNICALL JNI(trailBudget)(JNIEnv*, jobject, jlong h, jint layerMb, jint totalMb) {
    ptr(h)->trails.layerBudget = size_t(layerMb) << 20;
    ptr(h)->trails.budget = size_t(totalMb) << 20;
}
JNIEXPORT jint JNICALL JNI(moshStart)(JNIEnv* e, jobject, jlong h, jstring uri, jlong layer, jlongArray stamps, jfloatArray values) {
    auto* d = ptr(h);
    if (!stamps || !values || e->GetArrayLength(values) < 5) return -1;
    const int count = e->GetArrayLength(stamps);
    if (count <= 0 || count > 61) return -1;
    std::vector<jlong> input((size_t)count);
    e->GetLongArrayRegion(stamps, 0, count, input.data());
    float p[5];
    e->GetFloatArrayRegion(values, 0, 5, p);
    am::MoshParams params{p[0], p[1], p[2], p[3], p[4]};
    const auto key = std::make_pair(str(e, uri), (int64_t)layer);
    auto& m = d->mosh[key];
    if (!(m.params == params) || m.done.size() > input.size() || !std::equal(m.done.begin(), m.done.end(), input.begin())) m = DesktopMosh{};
    m.params = params;
    m.pts.assign(input.begin(), input.end());
    if (m.done.size() == m.pts.size() && m.state) d->layerPictures[key] = m.state;
    return (int)m.done.size();
}
JNIEXPORT jboolean JNICALL JNI(moshFrame)(JNIEnv* e, jobject, jlong h, jstring uri, jlong layer, jint step, jint w, jint height, jbyteArray data) {
    AutoReleaseScope autoreleaseScope;
    auto* d = ptr(h);
    const auto key = std::make_pair(str(e, uri), (int64_t)layer);
    auto found = d->mosh.find(key);
    if (found == d->mosh.end()) return false;
    auto& m = found->second;
    if (step < 0 || (size_t)step != m.done.size() || (size_t)step >= m.pts.size()) return false;
    auto frame = frameImage(e, w, height, data);
    if (!frame) return false;
    if (step == 0) {
        m.state = m.previous = frame;
        m.motion = nullptr;
    } else {
        if (!m.previous || !m.state || frame->dimensions() != m.previous->dimensions()) return false;
        am::GpuContext context{nullptr, nullptr, DesktopContext(h)};
        sk_sp<SkImage> flow;
        if (m.pts[step] != m.pts[step - 1]) {
            am::FlowStats stats;
            flow = am::EstimateFlow(context, m.previous, frame, m.params.flow, &stats);
            if (!flow) return false;
        }
        sk_sp<SkImage> motion;
        const float salt = (float)(((uint64_t)layer * 131 + (uint64_t)step * 7919) % 997) + 0.5f;
        auto state = am::MoshStep(context, m.state, m.motion, frame, flow, m.params, salt, &motion);
        if (!state) return false;
        m.state = std::move(state);
        m.motion = std::move(motion);
        m.previous = std::move(frame);
    }
    m.done.push_back(m.pts[step]);
    if (m.done.size() == m.pts.size()) d->layerPictures[key] = m.state;
    return true;
}
JNIEXPORT jboolean JNICALL JNI(render)(JNIEnv* e, jobject, jlong h, jdouble time, jint w, jint height, jobject buffer) {
    AutoReleaseScope autoreleaseScope;
    Desktop* d = ptr(h);
    if (!d || w <= 0 || height <= 0 || d->scene.width <= 0 || d->scene.height <= 0 || e->GetDirectBufferCapacity(buffer) < (jlong)w * height * 4) return false;
    auto info = SkImageInfo::Make(w, height, kBGRA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
    auto surface = d->surface(info);
    if (!surface) return false;
    const am::LayerEffects fx = d->effects(time);
    auto canvas = surface->getCanvas();
    canvas->clear(SK_ColorTRANSPARENT);
    canvas->scale((float)w / d->scene.width, (float)height / d->scene.height);
    am::SetCameraView(d->cameraView);
    am::SetSpaceView({});
    am::SetFastShutterBlur(!d->accurateBlur);
    am::SetSweepBlur(d->gpu != nullptr);
    DrawCounted(canvas, d, time, fx);
    am::SetFastShutterBlur(false);
    return surface->readPixels(info, e->GetDirectBufferAddress(buffer), (size_t)w * 4, 0, 0);
}
static am::PreviewOptions PreviewOf(JNIEnv* e, jboolean pixels, jint pixelDivisor, jfloat gridSpacing, jint solo, jlongArray soloIds, jfloatArray guides, jfloat refPx) {
    am::PreviewOptions view;
    view.pixels = pixels;
    view.pixelDivisor = pixelDivisor;
    view.refPx = refPx;
    view.gridSpacing = gridSpacing;
    view.solo = solo;
    if (soloIds) {
        std::vector<jlong> ids((size_t)e->GetArrayLength(soloIds));
        e->GetLongArrayRegion(soloIds, 0, (jsize)ids.size(), ids.data());
        view.ids.assign(ids.begin(), ids.end());
    }
    std::vector<jfloat> g((size_t)e->GetArrayLength(guides));
    e->GetFloatArrayRegion(guides, 0, (jsize)g.size(), g.data());
    for (size_t i = 0; i + 2 < g.size(); i += 3) view.guides.push_back({g[i] != 0, g[i + 1], g[i + 2] != 0});
    return view;
}
static void DrawPreview(Desktop* d, SkSurface* surface, GrDirectContext* context, double time, const am::PreviewShot& shot) {
    const am::LayerEffects fx = d->effects(time);
    d->shown.forget();
    const std::function<void()> settle = [context] { if (context) context->flushAndSubmit(GrSyncCpu::kYes); };
    am::SetFastShutterBlur(!d->accurateBlur);
    am::SetSweepBlur(d->gpu != nullptr);
    am::SetPreviewSettle(d->accurateBlur ? &settle : nullptr);
    int breaks = 0;
    const std::function<void()> ease = [context, &breaks] {
        if (++breaks % 4) return;
        const size_t used = Footprint();
        if (MemoryTight(used)) context->flushAndSubmit(MemoryCritical(used) ? GrSyncCpu::kYes : GrSyncCpu::kNo);
    };
    am::SetBreakEvery(true);
    am::SetLayerBreak(context && !d->accurateBlur ? &ease : nullptr);
    {
        SkAutoCanvasRestore keep(surface->getCanvas(), true);
        am::SetSpaceView(d->spaceView);
        d->fitCache();
        d->moving = d->playing;
        am::SetSmallEffects(d->small);
        am::RenderPreview(surface->getCanvas(), surface->width(), surface->height(), d->scene, time, shot.scale, shot.dx, shot.dy, shot.background, shot.selected, shot.handles, shot.view, shot.camera,
                          d->follows() ? d->shown.watch(d->media()) : d->media(), fx);
        am::SetSmallEffects(false);
        d->moving = false;
        am::SetSpaceView({});
    }
    am::SetLayerBreak(nullptr);
    am::SetPreviewSettle(nullptr);
    am::SetFastShutterBlur(false);
    if (d->follows()) d->shown.drawn(shot, time);
}
JNIEXPORT jboolean JNICALL JNI(samePreview)(JNIEnv* e, jobject, jlong h, jdouble time, jlong layer, jint w, jint height,
        jfloat scale, jfloat dx, jfloat dy, jint background, jlong selectedId, jint handles, jboolean pixels, jint pixelDivisor,
        jfloat gridSpacing, jint solo, jlongArray soloIds, jfloatArray guides, jfloat refPx) {
    AutoReleaseScope autoreleaseScope;
    Desktop* d = ptr(h);
    if (!d || !d->follows()) return false;
    const am::PreviewShot shot{layer, w, height, scale, dx, dy, (uint32_t)background, selectedId, handles, PreviewOf(e, pixels, pixelDivisor, gridSpacing, solo, soloIds, guides, refPx), d->cameraView};
    return d->shown.still(shot, d->scene, time, d->media(), d->effects(time));
}
JNIEXPORT jboolean JNICALL JNI(renderPreview)(JNIEnv* e, jobject, jlong h, jdouble time, jint w, jint height, jlong address, jlong rowBytes,
        jfloat scale, jfloat dx, jfloat dy, jint background, jlong selectedId, jint handles, jboolean pixels, jint pixelDivisor,
        jfloat gridSpacing, jint solo, jlongArray soloIds, jfloatArray guides, jfloat refPx) {
    AutoReleaseScope autoreleaseScope;
    Desktop* d = ptr(h);
    const bool ahead = address == 0;
    if (!d || w <= 0 || height <= 0 || (!ahead && rowBytes < (jlong)w * 4)) return false;
    const am::PreviewShot shot{0, w, height, scale, dx, dy, (uint32_t)background, selectedId, handles, PreviewOf(e, pixels, pixelDivisor, gridSpacing, solo, soloIds, guides, refPx), d->cameraView};
    auto info = SkImageInfo::Make(w, height, kBGRA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
    const bool gpu = d->gpu && d->gpu->context() && !d->lost();
    if (ahead && !gpu) return false;
    if (!ahead) d->previewReads.clear();
    if (!gpu) d->previewSurface.reset();
    else if (!d->previewSurface || d->previewSurface->width() != w || d->previewSurface->height() != height) d->previewSurface = d->surface(info);
    auto surface = gpu ? d->previewSurface : SkSurfaces::WrapPixels(info, reinterpret_cast<void*>(address), (size_t)rowBytes);
    if (!surface) return false;
    const auto start = std::chrono::steady_clock::now();
    GrDirectContext* context = gpu ? d->gpu->context() : nullptr;
    DrawingStep step("recording the preview");
    Drawing.time = time;
    Drawing.width = w;
    Drawing.height = height;
    ++Drawing.pictures;
    if (context) context->getResourceCacheUsage(nullptr, &Drawing.cached);
    DrawPreview(d, surface.get(), context, time, shot);
    if (ahead) {
        auto read = std::make_shared<PreviewRead>();
        read->width = w;
        read->height = height;
        d->previewReads.push_back(read);
        surface->asyncRescaleAndReadPixels(info, SkIRect::MakeWH(w, height), SkImage::RescaleGamma::kSrc, SkImage::RescaleMode::kNearest,
            [](void* held, std::unique_ptr<const SkImage::AsyncReadResult> result) {
                const std::unique_ptr<std::shared_ptr<PreviewRead>> into(static_cast<std::shared_ptr<PreviewRead>*>(held));
                (*into)->pixels = std::move(result);
                (*into)->done = true;
            }, new std::shared_ptr<PreviewRead>(read));
        Drawing.step = "sending the preview to the graphics card";
        context->submit(GrSyncCpu::kNo);
        const auto sent = std::chrono::steady_clock::now();
        PreviewTimes = {std::chrono::duration<float, std::milli>(sent - start).count(), 0, 0};
        return true;
    }
    const auto drawn = std::chrono::steady_clock::now();
    Drawing.step = "drawing the preview on the graphics card";
    if (gpu) d->gpu->context()->flushAndSubmit(surface.get(), GrSyncCpu::kYes);
    const auto waited = std::chrono::steady_clock::now();
    Drawing.step = "reading the preview back";
    const bool ok = !gpu || surface->readPixels(info, reinterpret_cast<void*>(address), (size_t)rowBytes, 0, 0);
    const auto ms = [](auto a, auto b) { return std::chrono::duration<float, std::milli>(b - a).count(); };
    PreviewTimes = {ms(start, drawn), ms(drawn, waited), ms(waited, std::chrono::steady_clock::now())};
    if (!ok) d->shown.forget();
    return ok;
}
JNIEXPORT jboolean JNICALL JNI(previewReady)(JNIEnv*, jobject, jlong h) {
    AutoReleaseScope autoreleaseScope;
    Desktop* d = ptr(h);
    if (!d || d->previewReads.empty()) return true;
    const auto read = d->previewReads.front();
    if (GrDirectContext* context = !read->done && d->gpu ? d->gpu->context() : nullptr) context->checkAsyncWorkCompletion();
    return read->done || d->lost();
}
JNIEXPORT jboolean JNICALL JNI(takePreview)(JNIEnv*, jobject, jlong h, jlong address, jint w, jint height, jlong rowBytes) {
    Desktop* d = ptr(h);
    if (!d || d->previewReads.empty()) return false;
    const auto read = std::move(d->previewReads.front());
    d->previewReads.pop_front();
    const size_t row = (size_t)w * 4, from = read->done && read->pixels ? read->pixels->rowBytes(0) : 0;
    if (from < row || read->pixels->count() != 1 || read->width != w || read->height != height || address == 0 || rowBytes < (jlong)row) {
        d->shown.forget();
        return false;
    }
    for (int y = 0; y < height; ++y) std::memcpy(reinterpret_cast<uint8_t*>(address) + (size_t)y * (size_t)rowBytes, static_cast<const uint8_t*>(read->pixels->data(0)) + (size_t)y * from, row);
    return true;
}
JNIEXPORT jfloatArray JNICALL JNI(previewTimes)(JNIEnv* e, jobject) { return floats(e, PreviewTimes.data(), 3); }
#ifdef AM_IOS
JNIEXPORT jboolean JNICALL JNI(presentPreview)(JNIEnv* e, jobject, jlong h, jdouble time, jlong layer, jint w, jint height,
        jfloat scale, jfloat dx, jfloat dy, jint background, jlong selectedId, jint handles, jboolean pixels, jint pixelDivisor,
        jfloat gridSpacing, jint solo, jlongArray soloIds, jfloatArray guides, jfloat refPx) {
    AutoReleaseScope autoreleaseScope;
    Desktop* d = ptr(h);
    if (!d || w <= 0 || height <= 0 || layer == 0 || !d->gpu || !d->gpu->context() || d->lost()) return false;
    d->previewSurface.reset();
    const am::PreviewShot shot{layer, w, height, scale, dx, dy, (uint32_t)background, selectedId, handles, PreviewOf(e, pixels, pixelDivisor, gridSpacing, solo, soloIds, guides, refPx), d->cameraView};
    const bool shown = AmPresentLayer(*d->gpu, reinterpret_cast<void*>(layer), w, height, [&](SkSurface* surface) {
        DrawPreview(d, surface, d->gpu->context(), time, shot);
    });
    if (!shown) d->shown.forget();
    return shown;
}
JNIEXPORT jdouble JNICALL JNI(presentedMs)(JNIEnv*, jobject) { return AmPresentedMs(); }
#endif
JNIEXPORT jbyteArray JNICALL JNI(still)(JNIEnv* e, jobject, jlong h, jdouble time, jint w, jint height, jboolean accurate) {
    AutoReleaseScope autoreleaseScope;
    Desktop* d = ptr(h);
    if (d->scene.width <= 0) return nullptr;
    std::vector<uint8_t> rgba;
    am::SetCameraView(true);
    am::SetSpaceView({});
    const am::LayerEffects fx = d->effects(time);
    const bool ok = d->offscreen(w, height, false, [&](SkCanvas* c) {
        c->scale((float)w / d->scene.width, (float)height / d->scene.height);
        am::SetFastShutterBlur(accurate != JNI_TRUE);
        d->moving = accurate != JNI_TRUE;
        DrawCounted(c, d, time, fx);
        d->moving = false;
        am::SetFastShutterBlur(false);
    }, &rgba);
    return ok ? bytes(e, rgba) : nullptr;
}
JNIEXPORT jboolean JNICALL JNI(stillInto)(JNIEnv* e, jobject, jlong h, jdouble time, jint w, jint height, jbyteArray out) {
    AutoReleaseScope autoreleaseScope;
    Desktop* d = ptr(h);
    if (d->scene.width <= 0 || d->scene.height <= 0 || w <= 0 || height <= 0 || (int64_t)e->GetArrayLength(out) < (int64_t)w * height * 4) return false;
    am::SetCameraView(true);
    am::SetSpaceView({});
    const am::LayerEffects fx = d->effects(time);
    const bool ok = d->offscreen(w, height, true, [&](SkCanvas* c) {
        c->scale((float)w / d->scene.width, (float)height / d->scene.height);
        DrawCounted(c, d, time, fx);
    }, &d->frameBytes);
    if (ok) e->SetByteArrayRegion(out, 0, (jsize)d->frameBytes.size(), (const jbyte*)d->frameBytes.data());
    return ok;
}
JNIEXPORT jint JNICALL JNI(exportFrame)(JNIEnv* e, jobject, jlong h, jdouble time, jint w, jint height, jbyteArray out) {
    AutoReleaseScope autoreleaseScope;
    Desktop* d = ptr(h);
    if (d->scene.width <= 0 || d->scene.height <= 0 || w <= 0 || height <= 0) return -1;
    const auto info = SkImageInfo::Make(w, height, kRGBA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
    if (!d->exportSurface || d->exportSurface->width() != w || d->exportSurface->height() != height) d->exportSurface = d->surface(info);
    const sk_sp<SkSurface> surface = d->exportSurface;
    if (!surface) return -1;
    DrawingStep step("drawing an exported picture");
    Drawing.time = time;
    Drawing.width = w;
    Drawing.height = height;
    ++Drawing.pictures;
    {
        SkCanvas* c = surface->getCanvas();
        SkAutoCanvasRestore restore(c, true);
        c->clear(SK_ColorTRANSPARENT);
        c->scale((float)w / d->scene.width, (float)height / d->scene.height);
        am::SetCameraView(true);
        am::SetSpaceView({});
        const am::LayerEffects fx = d->effects(time);
        DrawCounted(c, d, time, fx);
    }
    const bool had = d->exportPending != nullptr;
    const bool took = had && d->take(e, out);
    auto read = std::make_shared<ExportRead>();
    read->width = w;
    read->height = height;
    d->exportPending = read;
    surface->asyncRescaleAndReadPixels(info, SkIRect::MakeWH(w, height), SkImage::RescaleGamma::kSrc, SkImage::RescaleMode::kNearest,
        [](void* context, std::unique_ptr<const SkImage::AsyncReadResult> pixels) {
            const std::unique_ptr<std::shared_ptr<ExportRead>> held(static_cast<std::shared_ptr<ExportRead>*>(context));
            (*held)->pixels = std::move(pixels);
            (*held)->done = true;
        }, new std::shared_ptr<ExportRead>(read));
    if (GrDirectContext* context = d->gpu ? d->gpu->context() : nullptr) {
        context->submit(GrSyncCpu::kNo);
#ifdef AM_IOS
        const int cadence = d->gpu->budget >= (1536ULL << 20) ? 30 : 12;
        const int age = d->gpu->budget >= (1536ULL << 20) ? 5 : 2;
        if (++d->exportFrames % cadence == 0) context->performDeferredCleanup(std::chrono::seconds(age));
#else
        if (++d->exportFrames % 30 == 0) context->performDeferredCleanup(std::chrono::seconds(5));
#endif
    }
    return !had ? 0 : took ? 1 : -1;
}
JNIEXPORT void JNICALL JNI(watchDrawing)(JNIEnv* e, jobject, jstring file) { WatchDrawing(str(e, file)); }
JNIEXPORT jlong JNICALL JNI(worked)(JNIEnv*, jobject) { return (jlong)Worked.load(std::memory_order_relaxed); }
JNIEXPORT jint JNICALL JNI(exportFlush)(JNIEnv* e, jobject, jlong h, jbyteArray out) {
    AutoReleaseScope autoreleaseScope;
    Desktop* d = ptr(h);
    const bool had = d->exportPending != nullptr;
    const bool took = had && d->take(e, out);
    d->exportPending.reset();
    d->exportSurface.reset();
    d->exportFrames = 0;
    FreeGraphics(h);
    return !had || !out ? 0 : took ? 1 : -1;
}
JNIEXPORT jboolean JNICALL JNI(setPixels)(JNIEnv* e, jobject, jlong h, jstring uri, jint w, jint height, jintArray argb) {
    if (w <= 0 || height <= 0 || (int64_t)w * height != e->GetArrayLength(argb)) return false;
    auto data = SkData::MakeUninitialized((size_t)w * height * 4);
    e->GetIntArrayRegion(argb, 0, w * height, (jint*)data->writable_data());
    auto info = SkImageInfo::Make(w, height, kBGRA_8888_SkColorType, kUnpremul_SkAlphaType, SkColorSpace::MakeSRGB());
    Desktop* d = ptr(h);
    const auto key = str(e, uri);
    if (!d->pictures.count(key)) d->runtime.forgetHeld();
    d->masks.erase(key);
    d->pictures[key] = SkImages::RasterFromData(info, data, (size_t)w * 4);
    return true;
}
JNIEXPORT jboolean JNICALL JNI(setModel)(JNIEnv* e, jobject, jstring uri, jfloatArray positions, jfloatArray normals,
                                       jfloatArray uvs, jintArray colors, jintArray triangles, jintArray slots, jboolean twoSided,
                                       jintArray parts, jintArray skinInts, jfloatArray skinFloats, jfloatArray surfaces) {
    const auto key = str(e, uri);
    if (!positions) { am::SetModel(key, nullptr); return true; }
    if (!normals || !uvs || !colors || !triangles || !slots) return false;
    auto floats = [&](jfloatArray a) {
        std::vector<float> v(a ? (size_t)e->GetArrayLength(a) : 0);
        if (a) e->GetFloatArrayRegion(a, 0, (jsize)v.size(), v.data());
        return v;
    };
    auto ints = [&](jintArray a) {
        std::vector<int> v(a ? (size_t)e->GetArrayLength(a) : 0);
        if (a) e->GetIntArrayRegion(a, 0, (jsize)v.size(), v.data());
        return v;
    };
    auto model = std::make_shared<am::Model>();
    model->positions = floats(positions);
    model->normals = floats(normals);
    model->uvs = floats(uvs);
    const auto argb = ints(colors);
    model->colors.assign(argb.begin(), argb.end());
    model->triangles = ints(triangles);
    model->slots = ints(slots);
    model->twoSided = twoSided;
    const size_t count = model->positions.size() / 3;
    const bool ok = model->positions.size() == count * 3 && model->normals.size() == count * 3 && model->uvs.size() == count * 2 &&
        model->colors.size() == count && model->triangles.size() % 3 == 0 && model->slots.size() == model->triangles.size() / 3 &&
        std::all_of(model->triangles.begin(), model->triangles.end(), [&](int i) { return i >= 0 && (size_t)i < count; }) &&
        am::SetModelParts(model.get(), ints(parts), ints(skinInts), floats(skinFloats)) && am::SetModelSurfaces(model.get(), floats(surfaces));
    if (ok) am::SetModel(key, std::move(model));
    return ok;
}
JNIEXPORT void JNICALL JNI(dropPicture)(JNIEnv* e, jobject, jlong h, jstring uri) {
    const auto key = str(e, uri);
    ptr(h)->pictures.erase(key);
    ptr(h)->masks.erase(key);
}
JNIEXPORT void JNICALL JNI(setCameraView)(JNIEnv*, jobject, jlong h, jboolean on) { ptr(h)->cameraView = on == JNI_TRUE; }
JNIEXPORT void JNICALL JNI(setSpaceView)(JNIEnv*, jobject, jlong h, jboolean on, jfloat yaw, jfloat pitch, jfloat distance, jfloat panX, jfloat panY, jfloat panZ) {
    ptr(h)->spaceView = {on == JNI_TRUE, yaw, pitch, distance, panX, panY, panZ};
}
JNIEXPORT void JNICALL JNI(setAccurateBlur)(JNIEnv*, jobject, jlong h, jboolean on) { ptr(h)->accurateBlur = on == JNI_TRUE; }
JNIEXPORT void JNICALL JNI(setPlaying)(JNIEnv*, jobject, jlong h, jboolean on) {
    Desktop* d = ptr(h);
    if (d->playing && on != JNI_TRUE && d->gpu) d->gpu->save(false);
    d->playing = on == JNI_TRUE;
}
JNIEXPORT void JNICALL JNI(setMoving)(JNIEnv*, jobject, jlong h, jboolean on) { ptr(h)->small = on == JNI_TRUE; }
JNIEXPORT void JNICALL JNI(stopPreview)(JNIEnv*, jobject) { am::StopPreview(); }
JNIEXPORT jfloatArray JNICALL JNI(propertyNumbers)(JNIEnv* e, jobject, jlong h, jlong id, jint effect, jstring name, jdouble t) {
    const am::SceneScope scope(ptr(h)->scene);
    const auto* layer = ptr(h)->scene.layer(id);
    float values[3];
    if (!layer || !am::PropertyNumbers(*layer, effect, str(e, name), t, values)) return nullptr;
    return floats(e, values, 3);
}
JNIEXPORT jfloatArray JNICALL JNI(layerMatrix)(JNIEnv* e, jobject, jlong h, jlong id, jdouble t) {
    Desktop* d = ptr(h);
    const am::SceneScope scope(d->scene);
    am::SetCameraView(d->cameraView);
    am::SetSpaceView(d->spaceView);
    const auto* layer = d->scene.layer(id);
    if (!layer) { am::SetSpaceView({}); return nullptr; }
    float m[18];
    am::WorldMatrix(d->scene, *layer, t).get9(m);
    am::PlaneMatrix(d->scene.layers, *layer, d->scene.width, d->scene.height, t, d->scene.depthOrder).get9(m + 9);
    am::SetSpaceView({});
    return floats(e, m, 18);
}
JNIEXPORT jfloatArray JNICALL JNI(layerBounds)(JNIEnv* e, jobject, jlong h, jlong id, jdouble t) {
    Desktop* d = ptr(h);
    const am::SceneScope scope(d->scene);
    am::SetCameraView(d->cameraView);
    am::SetSpaceView(d->spaceView);
    const auto* layer = d->scene.layer(id);
    if (!layer) { am::SetSpaceView({}); return nullptr; }
    const SkRect b = am::SeenBounds(d->scene, *layer, t);
    am::SetSpaceView({});
    if (b.isEmpty()) return nullptr;
    float v[4] = {b.left(), b.top(), b.right(), b.bottom()};
    return floats(e, v, 4);
}
JNIEXPORT jfloatArray JNICALL JNI(modelJoints)(JNIEnv* e, jobject, jlong h, jlong id, jdouble t) {
    Desktop* d = ptr(h);
    const am::SceneScope scope(d->scene);
    am::SetCameraView(d->cameraView);
    am::SetSpaceView(d->spaceView);
    const auto* layer = d->scene.layer(id);
    if (!layer || layer->kind != "model") { am::SetSpaceView({}); return nullptr; }
    const std::vector<float> xy = am::ModelJoints(d->scene.layers, *layer, d->scene.width, d->scene.height, t, d->scene.depthOrder);
    am::SetSpaceView({});
    return xy.empty() ? nullptr : floats(e, xy.data(), (int)xy.size());
}
static am::Layer* findMutableLayer(std::vector<am::Layer>& layers, int64_t id) {
    for (am::Layer& l : layers) {
        if (l.id == id) return &l;
        if (l.children) {
            if (am::Layer* found = findMutableLayer(*l.children, id)) return found;
        }
    }
    return nullptr;
}
JNIEXPORT jfloatArray JNICALL JNI(textGlyphs)(JNIEnv* e, jobject, jlong h, jlong id, jdouble t) {
    Desktop* d = ptr(h);
    const am::SceneScope scope(d->scene);
    const am::Layer* layer = findMutableLayer(d->scene.layers, id);
    if (!layer || !layer->text) return nullptr;
    const std::vector<float> boxes = am::TextGlyphBoxes(*layer, layer->localTime(t), d->scene.fps);
    return boxes.empty() ? nullptr : floats(e, boxes.data(), (int)boxes.size());
}
JNIEXPORT jboolean JNICALL JNI(setTextGlyphs)(JNIEnv* e, jobject, jlong h, jlong id, jfloatArray values) {
    Desktop* d = ptr(h);
    am::Layer* layer = findMutableLayer(d->scene.layers, id);
    if (!layer) return JNI_FALSE;
    std::vector<float> data;
    if (values) {
        const jsize n = e->GetArrayLength(values);
        if (n > 0) {
            data.resize((size_t)n);
            e->GetFloatArrayRegion(values, 0, n, data.data());
        }
    }
    layer->textGlyphs = std::move(data);
    d->shown.forget();
    return JNI_TRUE;
}
JNIEXPORT jstring JNICALL JNI(layerOutline)(JNIEnv* e, jobject, jlong h, jlong id, jdouble t) {
    Desktop* d = ptr(h);
    const am::SceneScope scope(d->scene);
    const auto* layer = d->scene.layer(id);
    if (!layer) return nullptr;
    const SkPath path = layer->text ? am::TextGlyphPath(*layer, layer->localTime(t), d->scene.fps) : am::ShapePath(*layer, layer->localTime(t));
    if (path.isEmpty()) return nullptr;
    return e->NewStringUTF(am::OutlineSvg(path).c_str());
}
JNIEXPORT jbyteArray JNICALL JNI(shapeIcon)(JNIEnv* e, jobject, jlong h, jstring xml, jint size, jint color) {
    AutoReleaseScope autoreleaseScope;
    Desktop* d = ptr(h);
    am::Scene scene;
    std::string error;
    if (!am::ParseScene(str(e, xml), &scene, &error) || scene.layers.empty()) return nullptr;
    scene.layers.front().effects.clear();
    const am::Layer& layer = scene.layers.front();
    std::vector<uint8_t> rgba;
    SkRect content;
    if (am::ContentIconBounds(layer, &content)) {
        if (content.isEmpty()) return nullptr;
        const bool drawn = d->offscreen(size, size, false, [&](SkCanvas* canvas) {
            const float scale = size * 0.9f / std::max(content.width(), content.height());
            canvas->translate(size / 2.0f, size / 2.0f);
            canvas->scale(scale, scale);
            canvas->translate(-content.centerX(), -content.centerY());
            am::DrawContentIcon(canvas, layer, d->media());
        }, &rgba);
        return drawn ? bytes(e, rgba) : nullptr;
    }
    const SkPath path = am::ShapePath(layer, 0);
    const SkPath stroke = am::StrokePath(layer, path, 0);
    SkMatrix orientation = SkMatrix::I();
    if (layer.fillType == "media") {
        auto info = d->scene.mediaOrientation.find(layer.mediaUri);
        if (info != d->scene.mediaOrientation.end()) orientation.setRotate(info->second);
    }
    SkRect bounds = layer.fillType == "none" ? stroke.getBounds() : path.getBounds();
    if (layer.fillType != "none" && !stroke.isEmpty()) bounds.join(stroke.getBounds());
    bounds = orientation.mapRect(bounds);
    if (bounds.isEmpty()) return nullptr;
    const bool ok = d->offscreen(size, size, false, [&](SkCanvas* canvas) {
        const float scale = size * 0.9f / std::max(bounds.width(), bounds.height());
        canvas->translate(size / 2.0f, size / 2.0f);
        canvas->scale(scale, scale);
        canvas->translate(-bounds.centerX(), -bounds.centerY());
        canvas->concat(orientation);
        SkPaint paint;
        paint.setAntiAlias(true);
        paint.setColor((SkColor)color);
        if (layer.fillType == "media" && !d->media()(layer.mediaUri, layer.id)) return;
        if (layer.fillType == "media") am::DrawMedia(canvas, layer, path, 1, d->media());
        else if (layer.text && layer.fillType != "none") am::DrawText(canvas, layer, 0, paint);
        else if (layer.fillType != "none") canvas->drawPath(path, paint);
        canvas->drawPath(stroke, paint);
    }, &rgba);
    return ok ? bytes(e, rgba) : nullptr;
}
JNIEXPORT jlong JNICALL JNI(hitTest)(JNIEnv*, jobject, jlong h, jfloat x, jfloat y, jdouble t) {
    Desktop* d = ptr(h);
    const am::SceneScope scope(d->scene);
    am::SetCameraView(d->cameraView);
    am::SetSpaceView(d->spaceView);
    const jlong hit = am::TopLayerAt(d->scene, t, x, y, d->maskLookup());
    am::SetSpaceView({});
    return hit;
}
JNIEXPORT jfloatArray JNICALL JNI(layerQuad)(JNIEnv* e, jobject, jlong h, jlong id, jdouble t) {
    Desktop* d = ptr(h);
    const am::SceneScope scope(d->scene);
    am::SetCameraView(d->cameraView);
    am::SetSpaceView(d->spaceView);
    const auto* layer = d->scene.layer(id);
    if (!layer || !layer->activeAt(t)) { am::SetSpaceView({}); return nullptr; }
    SkPoint p[4];
    am::LayerEffects fx;
    fx.turn = [d](const am::Layer& l, double time, SkPoint* c) { return d->runtime.turnCorners(l, time, c); };
    const bool ok = am::SelectionQuad(d->scene, *layer, t, p, &fx);
    am::SetSpaceView({});
    if (!ok) return nullptr;
    float values[8];
    for (int i = 0; i < 4; ++i) { values[2*i] = p[i].x(); values[2*i+1] = p[i].y(); }
    auto result = e->NewFloatArray(8);
    if (!result) return nullptr;
    e->SetFloatArrayRegion(result, 0, 8, values);
    return result;
}
JNIEXPORT jstring JNICALL JNI(shapeOutline)(JNIEnv* e, jobject, jstring scene, jfloat t, jboolean rounded) {
    std::string svg;
    if (!am::ShapeOutlineSvg(str(e, scene), t, rounded, &svg)) return nullptr;
    return e->NewStringUTF(svg.c_str());
}
JNIEXPORT jboolean JNICALL JNI(fontOpens)(JNIEnv* e, jobject, jbyteArray data, jint faces) {
    std::vector<jbyte> bytes((size_t)e->GetArrayLength(data));
    e->GetByteArrayRegion(data, 0, (jsize)bytes.size(), bytes.data());
    return am::FontOpens(bytes.data(), bytes.size(), faces);
}
JNIEXPORT jfloat JNICALL JNI(ease)(JNIEnv* e, jobject, jstring easing, jfloat u) { return am::Ease(am::ParseEasing(str(e, easing).c_str()), u); }
JNIEXPORT jfloatArray JNICALL JNI(blipTimes)(JNIEnv* e, jobject, jstring text, jfloat speed, jfloat pause, jint every) {
    auto times = am::textanim::BlipTimes(str(e, text), speed, pause, every);
    auto result = e->NewFloatArray((jsize)times.size());
    if (!result) return nullptr;
    e->SetFloatArrayRegion(result, 0, (jsize)times.size(), times.data());
    return result;
}
JNIEXPORT jbyteArray JNICALL JNI(encodeWebp)(JNIEnv* e, jobject, jbyteArray rgba, jint w, jint h, jint quality, jboolean lossless) {
    std::vector<uint8_t> px((size_t)e->GetArrayLength(rgba));
    if (w <= 0 || h <= 0 || px.size() < (size_t)w * h * 4) return nullptr;
    e->GetByteArrayRegion(rgba, 0, (jsize)px.size(), reinterpret_cast<jbyte*>(px.data()));
    SkPixmap pixmap(SkImageInfo::Make(w, h, kRGBA_8888_SkColorType, kUnpremul_SkAlphaType), px.data(), (size_t)w * 4);
    SkWebpEncoder::Options options;
    options.fCompression = lossless ? SkWebpEncoder::Compression::kLossless : SkWebpEncoder::Compression::kLossy;
    options.fQuality = (float)quality;
    SkDynamicMemoryWStream out;
    if (!SkWebpEncoder::Encode(&out, pixmap, options)) return nullptr;
    sk_sp<SkData> data = out.detachAsData();
    const uint8_t* start = data->bytes();
    return bytes(e, std::vector<uint8_t>(start, start + data->size()));
}
}
