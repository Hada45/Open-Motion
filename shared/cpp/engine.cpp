#include "text.h"
#include "engine.h"
#include "preview.h"
#include "effects.h"
#include "drawing.h"
#include "interpolation.h"
#include "gl_yuv.h"
#include "gpu3d.h"
#include "trails.h"

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <android/hardware_buffer.h>
#include <android/log.h>
#include <android/native_window.h>
#include <vulkan/vulkan.h>

#include <algorithm>
#include <chrono>
#include <cinttypes>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <functional>
#include <map>
#include <mutex>
#include <shared_mutex>
#include <string>
#include <thread>
#include <vector>
#include <unistd.h>

#include "include/android/SkImageAndroid.h"
#include "include/android/SkSurfaceAndroid.h"
#include "include/android/vk/AndroidVulkanMemoryAllocator.h"
#include "include/core/SkBitmap.h"
#include "include/core/SkCanvas.h"
#include "include/core/SkColorSpace.h"
#include "include/core/SkColorFilter.h"
#include "include/core/SkImage.h"
#include "include/core/SkPaint.h"
#include "include/core/SkPathBuilder.h"
#include "include/core/SkString.h"
#include "include/core/SkSurface.h"
#include "include/effects/SkImageFilters.h"
#include "include/effects/SkRuntimeEffect.h"
#include "include/gpu/MutableTextureState.h"
#include "include/gpu/ganesh/GrBackendSemaphore.h"
#include "include/gpu/ganesh/GrBackendSurface.h"
#include "include/gpu/ganesh/GrDirectContext.h"
#include "include/gpu/ganesh/SkImageGanesh.h"
#include "include/gpu/ganesh/SkSurfaceGanesh.h"
#include "include/gpu/ganesh/gl/GrGLBackendSurface.h"
#include "include/gpu/ganesh/gl/GrGLDirectContext.h"
#include "include/gpu/ganesh/gl/GrGLInterface.h"
#include "include/gpu/ganesh/gl/egl/GrGLMakeEGLInterface.h"
#include "include/gpu/ganesh/vk/GrVkBackendSemaphore.h"
#include "include/gpu/ganesh/vk/GrVkBackendSurface.h"
#include "include/gpu/ganesh/vk/GrVkDirectContext.h"
#include "include/gpu/ganesh/vk/GrVkTypes.h"
#include "include/gpu/graphite/BackendSemaphore.h"
#include "src/core/SkCanvasPriv.h"
#include "src/core/SkDevice.h"
#include "src/gpu/graphite/Device.h"
#include "src/gpu/graphite/RecorderPriv.h"
#include "src/gpu/graphite/TextureProxy.h"
#include "src/gpu/graphite/TextureProxyView.h"
#include "src/gpu/graphite/vk/VulkanGraphiteUtils.h"
#include "include/gpu/graphite/BackendTexture.h"
#include "include/gpu/graphite/Context.h"
#include "include/gpu/graphite/ContextOptions.h"
#include "include/gpu/graphite/PersistentPipelineStorage.h"
#include "include/core/SkData.h"
#include "include/core/SkString.h"
#include "include/gpu/graphite/GraphiteTypes.h"
#include "include/gpu/graphite/Image.h"
#include "include/gpu/graphite/ImageProvider.h"
#include "include/gpu/graphite/Recorder.h"
#include "include/gpu/graphite/Recording.h"
#include "include/gpu/graphite/Surface.h"
#include "include/gpu/graphite/vk/VulkanGraphiteContext.h"
#include "include/gpu/graphite/vk/VulkanGraphiteTypes.h"
#include "include/gpu/vk/VulkanBackendContext.h"
#include "include/gpu/vk/VulkanExtensions.h"
#include "include/gpu/vk/VulkanMutableTextureState.h"
#include "include/gpu/vk/VulkanPreferredFeatures.h"
#include "include/gpu/vk/VulkanTypes.h"
#include "scene.h"

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "AMEngine", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "AMEngine", __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, "AMEngine", __VA_ARGS__)

namespace am {

struct Target {
    ANativeWindow* window = nullptr;
    VkSurfaceKHR surface = VK_NULL_HANDLE;
    VkSwapchainKHR swapchain = VK_NULL_HANDLE;
    int width = 0, height = 0;
    std::vector<sk_sp<SkSurface>> surfaces;
    std::vector<VkSemaphore> renderDone;
    uint32_t nextPresentId = 1;
    std::vector<VkPastPresentationTimingGOOGLE> timings;
    bool encoder = false;
    EGLSurface eglSurface = EGL_NO_SURFACE;
};

namespace {

constexpr size_t kImportedPerMedia = 6;
constexpr size_t kMaxPipelineBytes = 32u << 20;

std::mutex gPipelineMutex;
std::string gPipelineDir;

std::string PipelineDir() {
    std::lock_guard<std::mutex> lock(gPipelineMutex);
    return gPipelineDir;
}

void WriteAtomically(const std::string& path, const void* head, size_t headSize, const void* body, size_t bodySize) {
    const std::string tmp = path + ".tmp" + std::to_string(std::hash<std::thread::id>{}(std::this_thread::get_id()));
    FILE* file = fopen(tmp.c_str(), "wb");
    if (!file) return;
    bool ok = (headSize == 0 || fwrite(head, 1, headSize, file) == headSize) && (bodySize == 0 || fwrite(body, 1, bodySize, file) == bodySize);
    ok = fclose(file) == 0 && ok;
    if (!ok || rename(tmp.c_str(), path.c_str()) != 0) remove(tmp.c_str());
}

class DiskPipelines final : public skgpu::graphite::PersistentPipelineStorage, public GrContextOptions::PersistentCache {
public:
    sk_sp<SkData> load() override {
        const std::string dir = PipelineDir();
        return dir.empty() ? nullptr : SkData::MakeFromFileName((dir + "/graphite.bin").c_str());
    }

    void store(const SkData& data) override {
        const std::string dir = PipelineDir();
        if (!dir.empty()) WriteAtomically(dir + "/graphite.bin", data.data(), data.size(), nullptr, 0);
    }

    sk_sp<SkData> load(const SkData& key) override {
        const std::string path = KeyPath(key);
        if (path.empty()) return nullptr;
        sk_sp<SkData> file = SkData::MakeFromFileName(path.c_str());
        const size_t head = sizeof(uint32_t) + key.size();
        if (!file || file->size() < head) return nullptr;
        uint32_t size = 0;
        memcpy(&size, file->data(), sizeof size);
        if (size != key.size() || memcmp(file->bytes() + sizeof size, key.data(), key.size()) != 0) return nullptr;
        return SkData::MakeSubset(file.get(), head, file->size() - head);
    }

    void store(const SkData& key, const SkData& data, const SkString&) override {
        const std::string path = KeyPath(key);
        if (path.empty()) return;
        std::vector<uint8_t> head(sizeof(uint32_t) + key.size());
        const uint32_t size = static_cast<uint32_t>(key.size());
        memcpy(head.data(), &size, sizeof size);
        memcpy(head.data() + sizeof size, key.data(), key.size());
        WriteAtomically(path, head.data(), head.size(), data.data(), data.size());
    }

    void store(const SkData& key, const SkData& data) override { this->store(key, data, SkString()); }

private:
    static std::string KeyPath(const SkData& key) {
        const std::string dir = PipelineDir();
        if (dir.empty()) return {};
        uint64_t hash = 1469598103934665603ull;
        for (size_t i = 0; i < key.size(); i++) { hash ^= key.bytes()[i]; hash *= 1099511628211ull; }
        char name[24];
        snprintf(name, sizeof name, "/p%016" PRIx64, hash);
        return dir + name;
    }
};

DiskPipelines gDiskPipelines;

int BufferId(const AHardwareBuffer* buffer, uint64_t* id) {
    if (__builtin_available(android 31, *)) return AHardwareBuffer_getId(buffer, id);
    *id = reinterpret_cast<uintptr_t>(buffer);
    return 0;
}

PFN_vkVoidFunction GetProc(const char* name, VkInstance instance, VkDevice device) {
    return device != VK_NULL_HANDLE ? vkGetDeviceProcAddr(device, name)
                                    : vkGetInstanceProcAddr(instance, name);
}

sk_sp<SkImage> AlphaMask(const SkPixmap& source) {
    const float scale = std::min(1.0f, 256.0f / std::max(source.width(), source.height()));
    SkBitmap bitmap;
    if (!bitmap.tryAllocPixels(SkImageInfo::MakeA8(std::max(1, (int)std::lround(source.width() * scale)),
                                                   std::max(1, (int)std::lround(source.height() * scale))))) return nullptr;
    if (!source.scalePixels(bitmap.pixmap(), SkSamplingOptions(SkFilterMode::kLinear))) return nullptr;
    bitmap.setImmutable();
    return bitmap.asImage();
}

}

struct VideoCopies {
    struct Slot { VkCommandBuffer commands = VK_NULL_HANDLE; VkFence fence = VK_NULL_HANDLE; };
    explicit VideoCopies(VkDevice device) : device(device) {}

    Slot take() {
        std::lock_guard hold(lock);
        if (!spare.empty()) {
            const Slot slot = spare.back();
            spare.pop_back();
            if (vkResetFences(device, 1, &slot.fence) == VK_SUCCESS) return slot;
        }
        Slot slot;
        const VkFenceCreateInfo info = {VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
        if (vkCreateFence(device, &info, nullptr, &slot.fence) != VK_SUCCESS) return {};
        fences.push_back(slot.fence);
        return slot;
    }

    void reached(uint64_t copy) {
        for (uint64_t seen = done; seen < copy && !done.compare_exchange_weak(seen, copy);) {}
    }

    void finish(const Slot& slot, uint64_t copy) {
        std::shared_lock use(alive);
        if (!device || vkWaitForFences(device, 1, &slot.fence, VK_TRUE, 2'000'000'000) != VK_SUCCESS) return;
        this->reached(copy);
        std::lock_guard hold(lock);
        spare.push_back(slot);
    }

    void end() {
        std::unique_lock use(alive);
        for (VkFence fence : fences) vkDestroyFence(device, fence, nullptr);
        device = VK_NULL_HANDLE;
    }

    std::atomic<uint64_t> done{0};

private:
    VkDevice device;
    std::shared_mutex alive;
    std::mutex lock;
    std::vector<Slot> spare;
    std::vector<VkFence> fences;
};

struct VideoCopy {
    std::function<void()> finish;
};

void FinishVideoCopy(VideoCopy* copy) {
    copy->finish();
    delete copy;
}

static VideoCopy* GlCopy(EGLDisplay display) {
    static const auto create = (PFNEGLCREATESYNCKHRPROC)eglGetProcAddress("eglCreateSyncKHR");
    static const auto wait = (PFNEGLCLIENTWAITSYNCKHRPROC)eglGetProcAddress("eglClientWaitSyncKHR");
    static const auto destroy = (PFNEGLDESTROYSYNCKHRPROC)eglGetProcAddress("eglDestroySyncKHR");
    const char* known = eglQueryString(display, EGL_EXTENSIONS);
    if (!create || !wait || !destroy || !known || !strstr(known, "EGL_KHR_fence_sync")) return nullptr;
    const EGLSyncKHR sync = create(display, EGL_SYNC_FENCE_KHR, nullptr);
    if (sync == EGL_NO_SYNC_KHR) return nullptr;
    glFlush();
    return new VideoCopy{[=] {
        wait(display, sync, 0, 2'000'000'000);
        destroy(display, sync);
    }};
}

namespace {

class EngineImpl final : public Engine {
public:
    explicit EngineImpl(Backend backend) : fBackend(backend) {}
    ~EngineImpl() override;

    bool init(std::string* error);

    std::string info() const override { return fInfo; }
    bool failed() const override { return fGpuFailed; }
    Target* attach(ANativeWindow* window, bool forEncoder) override;
    void detach(Target* target) override;
    std::string timing(Target* target) override;
    bool setScene(const std::string& xml, std::string* error, bool keepHeld) override {
        if (!keepHeld) fEffects.forgetHeld();
        if (!fMoving) fSweep = {};
        fShown.forget();
        gpu3d::InvalidateCache();
        return ParseScene(xml, &fScene, error, &fSceneKeys);
    }
    bool setScene(std::istream& source, std::string* error, bool keepHeld) override {
        if (!keepHeld) fEffects.forgetHeld();
        if (!fMoving) fSweep = {};
        fSceneKeys.layers.clear();
        fShown.forget();
        gpu3d::InvalidateCache();
        return ParseScene(source, &fScene, error);
    }
    void setAudio(int64_t source, std::vector<uint8_t> data) override {
        fShown.forget();
        fEffects.setAudio(source, std::move(data));
    }
    std::string loadEffect(const std::string& xml) override {
        fShown.forget();
        return fEffects.load(xml);
    }
    void forgetHeld() override { fEffects.forgetHeld(); }
    int maxPictureSize() const override { return fGraphite ? fGraphite->maxTextureSize() : fGanesh->maxTextureSize(); }
    bool setPicture(const std::string& uri, int64_t layerId, AHardwareBuffer* buffer,
                    const void* pixels, int width, int height, size_t rowBytes, bool opaque, int colorStandard, int colorRange, const FrameCrop& crop, VideoCopy** later, bool* small) override;
    bool setVideoFrame(const std::string& uri, int64_t layerId, int64_t pts, AHardwareBuffer* buffer, int colorStandard, int colorRange, const FrameCrop& crop) override;
    bool interpolateVideo(const std::string& uri, int64_t layerId, const SmoothRequest& request, const InterpolationParams& params) override;
    int moshStart(const std::string& uri, int64_t layerId, const std::vector<int64_t>& pts, const MoshParams& params) override;
    bool moshFrame(const std::string& uri, int64_t layerId, int step, AHardwareBuffer* buffer, int colorStandard, int colorRange,
                   const FrameCrop& crop) override;
    std::vector<int64_t> videoTrail(const std::string& uri, int64_t layerId, int64_t shown, const std::vector<int64_t>& tags, float step) override;
    void setTrailBudget(int layerMb) override { fTrails.layerBudget = size_t(layerMb) << 20; fTrails.budget = fTrails.layerBudget * 2; }
    bool videoTrailFrame(const std::string& uri, int64_t layerId, int64_t tag, AHardwareBuffer* buffer, int colorStandard, int colorRange,
                         const FrameCrop& crop) override;
    int renderScene(Target*, double timeMs, float scale, float dx, float dy, uint32_t background,
                    int64_t selectedId, int handles, const PreviewOptions& view) override;
    void setCameraView(bool on) override { fCameraView = on; }
    void setSpaceView(bool on, float yaw, float pitch, float distance, float panX, float panY, float panZ) override {
        fSpaceView = {on, yaw, pitch, distance, panX, panY, panZ};
    }
    void setAccurateBlur(bool on) override { fAccurateBlur = on; }
    void setMoving(bool on) override { fMoving = on; }
    int renderFrame(Target*, double timeMs, uint32_t background, int64_t presentTimeNs) override;
    int renderBuffer(AHardwareBuffer* buffer, double timeMs, uint32_t background) override;
    void releaseBuffers() override;
    void trim() override;
    void syncPipelines();
    void flushPartial(bool force = false);
    void watchMemory();
    uint64_t keptMemory() const { return (uint64_t)(this->heldMegabytes() * 1.34) << 20; }
    uint64_t graphicsMemory() const;
    uint64_t memoryRoom(uint64_t extra) const;
    bool crowded() const;
    int previewSplit(double timeMs);
    void steerSplit();
    void noteGraphics(uint64_t used);
    sk_sp<skgpu::VulkanMemoryAllocator> fMemory;
    uint64_t fTotalMemory = 0, fFreeMemory = 0, fNoted = 0;
    bool fMemoryless = false;
    int fSplit = 0, fCalm = 0;
    size_t fWaitingUploads = 0;
    bool fExporting = false;
    static constexpr int kStepsAhead = 3;
    void waitGpu(int left = 0);
    int fPartialFlushes = 0;
    std::shared_ptr<int> fUnfinished = std::make_shared<int>(0);
    std::deque<VideoCopy*> fSteps;
    void finishSteps(size_t left = 0);
    std::chrono::steady_clock::time_point fMemoryCheck, fMemoryRelief;
    bool layerQuad(int64_t layerId, double timeMs, float xy[8]) override;
    bool propertyNumbers(int64_t layerId, int effect, const std::string& name, double timeMs, float values[3]) override;
    bool layerMatrix(int64_t layerId, double timeMs, float m[18]) override;
    bool layerBounds(int64_t layerId, double timeMs, float ltrb[4]) override;
    std::vector<float> modelJoints(int64_t layerId, double timeMs) override;
    int64_t hitTest(float x, float y, double timeMs) override;
    bool still(double timeMs, int width, int height, std::vector<uint8_t>* rgba) override;
    bool previewStill(double timeMs, int width, int height, bool accurateBlur, std::vector<uint8_t>* rgba) override;
    bool shapeIcon(const std::string& xml, int size, uint32_t color, std::vector<uint8_t>* rgba) override;
    bool layerOutline(int64_t layerId, double timeMs, std::string* svg) override;
    std::vector<float> textGlyphs(int64_t layerId, double timeMs) override;
    bool setTextGlyphs(int64_t layerId, const std::vector<float>& values) override;

private:
    bool initVulkan(std::string* error);
    bool initGl(std::string* error);
    bool gl() const { return fBackend == Backend::kGaneshGL; }
    GpuContext gpuContext() const { return {fGraphite.get(), fRecorder.get(), fGanesh.get()}; }
    int glFrame(Target*, int64_t presentTimeNs, bool sync, const std::function<void(SkCanvas*)>& paint);
    sk_sp<SkSurface> wrapSwapchainImage(VkImage, VkFormat, VkImageUsageFlags, int w, int h);
    using MediaKey = std::pair<std::string, int64_t>;
    struct ImportedTexture;
    sk_sp<SkImage> importFrame(AHardwareBuffer*, bool opaque = true, int colorStandard = 0, int colorRange = 0, bool* rawYuv = nullptr,
                               const MediaKey* key = nullptr);
    skgpu::graphite::BackendTexture importTexture(AHardwareBuffer*, int colorStandard, bool* rawYuv);
    void forgetImported(const MediaKey& key);
    void releaseImported(const MediaKey& key, AHardwareBuffer* buffer);
    ImportedTexture* heldImport(const MediaKey& key, AHardwareBuffer* buffer);
    bool submitRelease(ImportedTexture& t, VkCommandBuffer commands, VkFence fence);
    VideoCopy* releaseLater(const MediaKey& key, AHardwareBuffer* buffer);
    sk_sp<SkImage> copyFrame(AHardwareBuffer*, bool opaque, int colorStandard, int colorRange, const FrameCrop& crop,
                             const MediaKey* key = nullptr, int maxSide = 0, VideoCopy** later = nullptr, int halvings = 0);
    int halvings(const MediaKey& key, AHardwareBuffer* buffer, const FrameCrop& crop) const;
    sk_sp<SkImage> picture(const std::string& uri, int64_t layerId) const;
    MediaPictures pictures() const {
        return [this](const std::string& uri, int64_t id) { return this->picture(uri, id); };
    }
    MediaPictures masks() const {
        return [this](const std::string& uri, int64_t id) {
            auto found = fMasks.find({uri, id});
            if (found == fMasks.end()) found = fMasks.find({uri, 0});
            return found == fMasks.end() ? nullptr : found->second;
        };
    }
    int frame(Target*, int64_t presentTimeNs, bool sync, const std::function<void(SkCanvas*)>& paint, double timeMs = 0);
    bool grab(int width, int height, const std::function<void(SkCanvas*)>& paint, std::vector<uint8_t>* rgba);
    bool grabPremul(int width, int height, const std::function<void(SkCanvas*)>& paint, std::vector<uint8_t>* rgba);
    bool readSurface(SkSurface* surface, const SkImageInfo& out, bool tidy, std::vector<uint8_t>* rgba);
    bool offscreen(int width, int height, bool premultiplied, const std::function<void(SkCanvas*)>& paint,
                   std::vector<uint8_t>* rgba);
    void collectTimings(Target*);
    void syncGpu();
    void deleteDeadTextures(skgpu::graphite::Recorder* cleanup = nullptr);
    int failGpu(Target* target);
    bool fGpuFailed = false;
    int fSlowWorks = -1;
    bool fNoGrab = false;
    bool fCameraView = true;
    SpaceView fSpaceView;
    bool fAccurateBlur = false, fMoving = false;
    ShownPreview fShown;
    SweepPace fSweep;
    std::vector<VkSemaphore> fFailedSemaphores;
    std::vector<VkSemaphore> fSpareSemaphores;

    EffectRuntime fEffects;
    LayerEffects layerEffects(double timeMs) {
        fEffects.audioTime(timeMs);
        LayerEffects fx;
        fx.active = [this](const Layer& layer) { return fEffects.active(layer); };
        fx.lifted = [this](const Layer& layer) { return fEffects.lifted(layer); };
        fx.spills = [this](const Layer& layer, double time) { return fEffects.spills(layer, time); };
        fx.behind = [this](const Layer& layer) { return fEffects.behind(layer); };
        fx.reach = [this](const Layer& layer, double time) { return fEffects.reach(layer, time); };
        fx.wraps = [this](const Layer& layer) { return fEffects.wraps(layer); };
        fx.overhang = [this](const Layer& layer, double timeMs) { return fEffects.overhang(layer, timeMs); };
        fx.glow = [this](const Layer& layer, double timeMs) { return fEffects.glow(layer, timeMs); };
        fx.steady = [this](const Layer& layer, float from, float to) { return fEffects.steady(layer, from, to); };
        fx.clocked = [this](const Layer& layer, float t) { return fEffects.clocked(layer, t); };
        fx.turn = [this](const Layer& layer, double time, SkPoint* corners) { return fEffects.turnCorners(layer, time, corners); };
        if (fGraphite) fx.keep = [](SkCanvas* canvas) {
            SkDevice* device = SkCanvasPriv::TopDevice(canvas);
            skgpu::graphite::Device* layer = canvas->recorder() && device ? device->asGraphiteDevice() : nullptr;
            if (layer) skgpu::graphite::TextureProxy::InstantiateIfNotLazy(canvas->recorder()->priv().resourceProvider(), layer->target().proxy());
        };
        if (++fDraws % kUploadIdle == 0) std::erase_if(fUploads, [&](const auto& kept) { return kept.second.seen + kUploadIdle < fDraws; });
        fx.upload = [this](const sk_sp<SkImage>& image, bool mipmapped) { return this->upload(image, mipmapped); };
        fx.past = [this](const std::string& uri, int64_t id, int copy, float gain) { return fTrails.at(uri, id, copy, gain); };
        fx.slice = [this](const std::string& uri, int64_t id, int slice, int slices, bool whole) { return fTrails.slice(uri, id, slice, slices, whole); };
        fx.draw = [this](SkCanvas* canvas, const Scene& scene, const Layer& layer, double time, const SkRect& area, const SkMatrix& placed,
                         const std::function<void(SkCanvas*)>& source, const std::function<void(SkCanvas*)>& below, const std::function<void(SkCanvas*)>& over) {
            return fEffects.draw(canvas, scene, layer, time, area, placed, source, below,
                                 [this](int w, int h, const std::function<void(SkCanvas*)>& paint, std::vector<uint8_t>* rgba) {
                                     return this->grab(w, h, paint, rgba);
                                 }, [this](const sk_sp<SkImage>& image) { return this->upload(image, false); }, 0, over);
        };
        fx.grabPremul = [this](int w, int h, const std::function<void(SkCanvas*)>& paint, std::vector<uint8_t>* rgba) {
            return this->grabPremul(w, h, paint, rgba);
        };
        return fx;
    }
    const Backend fBackend;
    std::string fInfo;

    VkInstance fInstance = VK_NULL_HANDLE;
    VkPhysicalDevice fPhysicalDevice = VK_NULL_HANDLE;
    VkDevice fDevice = VK_NULL_HANDLE;
    VkQueue fQueue = VK_NULL_HANDLE;
    uint32_t fQueueFamily = 0;
    uint32_t fApiVersion = 0;
    bool fDisplayTiming = false;
    bool fPassThroughColorSpace = false;
    PFN_vkGetPastPresentationTimingGOOGLE fGetPastPresentationTiming = nullptr;
    PFN_vkGetRefreshCycleDurationGOOGLE fGetRefreshCycleDuration = nullptr;

    EGLDisplay fDisplay = EGL_NO_DISPLAY;
    EGLConfig fConfig = nullptr;
    EGLContext fContext = EGL_NO_CONTEXT;
    EGLSurface fPbuffer = EGL_NO_SURFACE;
    EGLContext fPrevContext = EGL_NO_CONTEXT;
    EGLSurface fPrevDraw = EGL_NO_SURFACE, fPrevRead = EGL_NO_SURFACE;
    PFNEGLPRESENTATIONTIMEANDROIDPROC fPresentationTime = nullptr;
    GlYuv fYuv;

    skgpu::VulkanPreferredFeatures fSkiaFeatures;
    VkPhysicalDeviceFeatures2 fFeatures = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2};
    skgpu::VulkanExtensions fExtensions;

    std::unique_ptr<skgpu::graphite::Context> fGraphite;
    std::unique_ptr<skgpu::graphite::Recorder> fRecorder;
    struct DeadTexture { skgpu::graphite::BackendTexture texture; AHardwareBuffer* buffer; uint64_t copy = 0; };
    std::vector<DeadTexture> fDeadTextures;
    struct ImportedTexture {
        uint64_t id;
        int colorStandard;
        bool rawYuv;
        VkImageLayout layout;
        uint32_t queueFamily;
        DeadTexture held;
        skgpu::graphite::BackendTexture view;
        sk_sp<SkImage> image;
        SkAlphaType alpha = kUnknown_SkAlphaType;
        uint64_t used = 0;
    };
    std::map<MediaKey, std::vector<ImportedTexture>> fImported;
    VkCommandPool fReleasePool = VK_NULL_HANDLE;
    VkCommandBuffer fReleaseCommands = VK_NULL_HANDLE;
    std::shared_ptr<VideoCopies> fCopies;
    uint64_t fCopy = 0;
    sk_sp<GrDirectContext> fGanesh;

    std::vector<std::unique_ptr<Target>> fTargets;
    Scene fScene;
    SceneKeys fSceneKeys;
    std::map<std::pair<std::string, int64_t>, sk_sp<SkImage>> fPictures;
    ShownMedia fShownMedia;
    std::map<std::pair<std::string, int64_t>, sk_sp<SkImage>> fMasks;
    struct VideoFrames {
        std::map<int64_t, sk_sp<SkImage>> frames;
        std::map<std::pair<int64_t, int64_t>, sk_sp<SkImage>> flows;
        std::map<std::pair<int64_t, int64_t>, Motion> motions;
        InterpolationParams params;
    };
    double heldMegabytes() const;
    sk_sp<SkImage> flowFor(VideoFrames& video, int64_t a, int64_t b, const InterpolationParams& params);
    const Motion* motionFor(VideoFrames& video, int64_t a, int64_t b);
    bool slowWorks();
    std::map<std::pair<std::string, int64_t>, VideoFrames> fVideoFrames;
    struct Mosh {
        MoshParams params;
        std::vector<int64_t> pts, done;
        int step = -1;
        sk_sp<SkImage> state, motion, previous;
        std::map<int, std::pair<sk_sp<SkImage>, sk_sp<SkImage>>> marks;
    };
    std::map<std::pair<std::string, int64_t>, Mosh> fMosh;
    Trails fTrails;
    Trails::Shrink shrink();
    struct Uploaded {
        sk_sp<SkImage> image;
        uint64_t seen = 0;
    };
    static constexpr uint64_t kUploadIdle = 32;
    static constexpr uint64_t kEncoderWaitNs = 5'000'000'000ull;
    std::map<std::pair<uint32_t, bool>, Uploaded> fUploads;
    uint64_t fDraws = 0;
    sk_sp<SkImage> upload(const sk_sp<SkImage>& image, bool mipmapped);
    class Uploads final : public skgpu::graphite::ImageProvider {
    public:
        explicit Uploads(EngineImpl* engine) : fEngine(engine) {}
        sk_sp<SkImage> findOrCreate(skgpu::graphite::Recorder*, const SkImage* image, SkImage::RequiredProperties wanted) override {
            return fEngine->upload(sk_ref_sp(image), wanted.fMipmapped);
        }
    private:
        EngineImpl* fEngine;
    };
    std::map<uint64_t, sk_sp<SkSurface>> fBufferSurfaces;
    SkSurface* bufferSurface(AHardwareBuffer* buffer);
    bool fLoggedFrame = false;
};

bool EngineImpl::initVulkan(std::string* error) {
    auto fail = [&](const char* what, VkResult r) {
        *error = std::string(what) + " failed (" + std::to_string(r) + ")";
        LOGE("%s", error->c_str());
        return false;
    };

    uint32_t loaderVersion = VK_API_VERSION_1_0;
    if (auto enumerateVersion = (PFN_vkEnumerateInstanceVersion)vkGetInstanceProcAddr(VK_NULL_HANDLE, "vkEnumerateInstanceVersion")) enumerateVersion(&loaderVersion);
    fApiVersion = std::min(loaderVersion, (uint32_t)VK_API_VERSION_1_4);
    fApiVersion = VK_MAKE_API_VERSION(0, VK_API_VERSION_MAJOR(fApiVersion),
                                      VK_API_VERSION_MINOR(fApiVersion), 0);
    if (fApiVersion < VK_API_VERSION_1_1) return fail("Vulkan 1.1 check", VK_ERROR_INCOMPATIBLE_DRIVER);
    fSkiaFeatures.init(fApiVersion);

    uint32_t n = 0;
    vkEnumerateInstanceExtensionProperties(nullptr, &n, nullptr);
    std::vector<VkExtensionProperties> instanceProps(n);
    vkEnumerateInstanceExtensionProperties(nullptr, &n, instanceProps.data());
    std::vector<const char*> instanceExts = {VK_KHR_SURFACE_EXTENSION_NAME,
                                             VK_KHR_ANDROID_SURFACE_EXTENSION_NAME};
    for (const auto& p : instanceProps) {
        if (!strcmp(p.extensionName, VK_EXT_SWAPCHAIN_COLOR_SPACE_EXTENSION_NAME)) {
            instanceExts.push_back(VK_EXT_SWAPCHAIN_COLOR_SPACE_EXTENSION_NAME);
            fPassThroughColorSpace = true;
        }
    }
    fSkiaFeatures.addToInstanceExtensions(instanceProps.data(), instanceProps.size(), instanceExts);

    VkApplicationInfo app = {VK_STRUCTURE_TYPE_APPLICATION_INFO};
    app.pApplicationName = "AbsentMotion";
    app.pEngineName = "amengine";
    app.apiVersion = fApiVersion;
    VkInstanceCreateInfo ici = {VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
    ici.pApplicationInfo = &app;
    ici.enabledExtensionCount = (uint32_t)instanceExts.size();
    ici.ppEnabledExtensionNames = instanceExts.data();
    VkResult r = vkCreateInstance(&ici, nullptr, &fInstance);
    if (r != VK_SUCCESS) return fail("vkCreateInstance", r);

    n = 1;
    r = vkEnumeratePhysicalDevices(fInstance, &n, &fPhysicalDevice);
    if ((r != VK_SUCCESS && r != VK_INCOMPLETE) || n == 0) return fail("vkEnumeratePhysicalDevices", r);
    VkPhysicalDeviceProperties props;
    vkGetPhysicalDeviceProperties(fPhysicalDevice, &props);
    const uint32_t deviceVersion = VK_MAKE_API_VERSION(0, VK_API_VERSION_MAJOR(props.apiVersion),
                                                       VK_API_VERSION_MINOR(props.apiVersion), 0);
    if (deviceVersion < VK_API_VERSION_1_1) return fail("Vulkan 1.1 device check", VK_ERROR_INCOMPATIBLE_DRIVER);
    if (deviceVersion < fApiVersion) {
        fApiVersion = deviceVersion;
        fSkiaFeatures.init(fApiVersion);
    }

    vkGetPhysicalDeviceQueueFamilyProperties(fPhysicalDevice, &n, nullptr);
    std::vector<VkQueueFamilyProperties> families(n);
    vkGetPhysicalDeviceQueueFamilyProperties(fPhysicalDevice, &n, families.data());
    fQueueFamily = UINT32_MAX;
    for (uint32_t i = 0; i < n; i++) {
        if (families[i].queueFlags & VK_QUEUE_GRAPHICS_BIT) { fQueueFamily = i; break; }
    }
    if (fQueueFamily == UINT32_MAX) return fail("graphics queue lookup", VK_ERROR_FEATURE_NOT_PRESENT);

    vkEnumerateDeviceExtensionProperties(fPhysicalDevice, nullptr, &n, nullptr);
    std::vector<VkExtensionProperties> deviceProps(n);
    vkEnumerateDeviceExtensionProperties(fPhysicalDevice, nullptr, &n, deviceProps.data());
    std::vector<const char*> deviceExts;
    auto want = [&](const char* name) {
        for (const auto& p : deviceProps) {
            if (!strcmp(p.extensionName, name)) { deviceExts.push_back(name); return true; }
        }
        return false;
    };
    if (!want(VK_KHR_SWAPCHAIN_EXTENSION_NAME) ||
        !want(VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME) ||
        !want(VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME)) {
        return fail("required device extensions", VK_ERROR_EXTENSION_NOT_PRESENT);
    }
    fDisplayTiming = want(VK_GOOGLE_DISPLAY_TIMING_EXTENSION_NAME);

    fSkiaFeatures.addFeaturesToQuery(deviceProps.data(), deviceProps.size(), fFeatures);
    auto features2 = (PFN_vkGetPhysicalDeviceFeatures2)vkGetInstanceProcAddr(fInstance, "vkGetPhysicalDeviceFeatures2");
    if (!features2) return fail("vkGetPhysicalDeviceFeatures2 lookup", VK_ERROR_INCOMPATIBLE_DRIVER);
    features2(fPhysicalDevice, &fFeatures);
    fFeatures.features.robustBufferAccess = VK_FALSE;
    fSkiaFeatures.addFeaturesToEnable(deviceExts, fFeatures);
    for (auto* p = (VkBaseOutStructure*)&fFeatures; p->pNext;) {
        if (p->pNext->sType == 0) p->pNext = p->pNext->pNext; else p = p->pNext;
    }

    float priority = 1.0f;
    VkDeviceQueueCreateInfo qci = {VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO};
    qci.queueFamilyIndex = fQueueFamily;
    qci.queueCount = 1;
    qci.pQueuePriorities = &priority;
    VkDeviceCreateInfo dci = {VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO};
    dci.pNext = &fFeatures;
    dci.queueCreateInfoCount = 1;
    dci.pQueueCreateInfos = &qci;
    dci.enabledExtensionCount = (uint32_t)deviceExts.size();
    dci.ppEnabledExtensionNames = deviceExts.data();
    r = vkCreateDevice(fPhysicalDevice, &dci, nullptr, &fDevice);
    if (r != VK_SUCCESS) return fail("vkCreateDevice", r);
    vkGetDeviceQueue(fDevice, fQueueFamily, 0, &fQueue);
    if (fDisplayTiming) {
        fGetPastPresentationTiming = (PFN_vkGetPastPresentationTimingGOOGLE)vkGetDeviceProcAddr(
                fDevice, "vkGetPastPresentationTimingGOOGLE");
        fGetRefreshCycleDuration = (PFN_vkGetRefreshCycleDurationGOOGLE)vkGetDeviceProcAddr(
                fDevice, "vkGetRefreshCycleDurationGOOGLE");
        fDisplayTiming = fGetPastPresentationTiming && fGetRefreshCycleDuration;
    }

    fExtensions.init(GetProc, fInstance, fPhysicalDevice, (uint32_t)instanceExts.size(),
                     instanceExts.data(), (uint32_t)deviceExts.size(), deviceExts.data());

    std::string device = props.deviceName;
    std::replace_if(device.begin(), device.end(), [](char c) { return c == '"' || c == '\\' || (unsigned char)c < 0x20; }, ' ');
    char buf[512];
    snprintf(buf, sizeof(buf),
             "{\"backend\":\"%s\",\"device\":\"%s\",\"api\":\"%u.%u.%u\",\"driverVersion\":%u,"
             "\"displayTiming\":%s,\"deviceExtensions\":[",
             fBackend == Backend::kGraphite ? "graphite" : "ganesh", device.c_str(),
             VK_API_VERSION_MAJOR(props.apiVersion), VK_API_VERSION_MINOR(props.apiVersion),
             VK_API_VERSION_PATCH(props.apiVersion), props.driverVersion,
             fDisplayTiming ? "true" : "false");
    fInfo = buf;
    for (size_t i = 0; i < deviceExts.size(); i++) {
        fInfo += std::string(i ? ",\"" : "\"") + deviceExts[i] + "\"";
    }
    fInfo += "]}";
    return true;
}

static size_t LowRamGpuBudget() {
    const long pages = sysconf(_SC_PHYS_PAGES), page = sysconf(_SC_PAGE_SIZE);
    return pages > 0 && page > 0 && (uint64_t)pages * (uint64_t)page < kSmallMemoryBytes ? (size_t(128) << 20) : 0;
}

static std::string Printable(const char* text) {
    std::string out = text ? text : "unknown";
    std::replace_if(out.begin(), out.end(), [](char c) { return c == '"' || c == '\\' || (unsigned char)c < 0x20; }, ' ');
    return out;
}

bool EngineImpl::initGl(std::string* error) {
    auto fail = [&](const char* what) {
        char code[16];
        snprintf(code, sizeof(code), "0x%x", eglGetError());
        *error = std::string(what) + " failed (" + code + ")";
        LOGE("%s", error->c_str());
        return false;
    };
    fDisplay = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    if (fDisplay == EGL_NO_DISPLAY || !eglInitialize(fDisplay, nullptr, nullptr)) return fail("OpenGL eglInitialize");
    EGLint wanted[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR, EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
                       EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_STENCIL_SIZE, 8,
                       EGL_RECORDABLE_ANDROID, EGL_TRUE, EGL_NONE};
    EGLint count = 0;
    bool recordable = true;
    if (!eglChooseConfig(fDisplay, wanted, &fConfig, 1, &count) || count < 1) {
        wanted[14] = EGL_NONE;
        recordable = false;
        if (!eglChooseConfig(fDisplay, wanted, &fConfig, 1, &count) || count < 1) return fail("OpenGL ES 3 config");
    }
    const EGLint version[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    fContext = eglCreateContext(fDisplay, fConfig, EGL_NO_CONTEXT, version);
    if (fContext == EGL_NO_CONTEXT) return fail("OpenGL ES 3 context");
    const EGLint size[] = {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE};
    fPbuffer = eglCreatePbufferSurface(fDisplay, fConfig, size);
    if (fPbuffer == EGL_NO_SURFACE) return fail("OpenGL pbuffer");
    fPrevContext = eglGetCurrentContext();
    fPrevDraw = eglGetCurrentSurface(EGL_DRAW);
    fPrevRead = eglGetCurrentSurface(EGL_READ);
    if (!eglMakeCurrent(fDisplay, fPbuffer, fPbuffer, fContext)) return fail("OpenGL eglMakeCurrent");
    fPresentationTime = (PFNEGLPRESENTATIONTIMEANDROIDPROC)eglGetProcAddress("eglPresentationTimeANDROID");
    sk_sp<const GrGLInterface> gl = GrGLInterfaces::MakeEGL();
    if (!gl) { *error = "Ganesh OpenGL interface failed"; return false; }
    GrContextOptions glOptions;
    if (!PipelineDir().empty()) glOptions.fPersistentCache = &gDiskPipelines;
    fGanesh = GrDirectContexts::MakeGL(gl, glOptions);
    if (!fGanesh) { *error = "Ganesh OpenGL context creation failed"; return false; }
    if (const size_t budget = LowRamGpuBudget()) fGanesh->setResourceCacheLimit(budget);
    fInfo = std::string("{\"backend\":\"gl\",\"device\":\"") + Printable((const char*)glGetString(GL_RENDERER)) +
            "\",\"vendor\":\"" + Printable((const char*)glGetString(GL_VENDOR)) + "\",\"api\":\"" +
            Printable((const char*)glGetString(GL_VERSION)) + "\",\"displayTiming\":" + (fPresentationTime && recordable ? "true" : "false") +
            ",\"deviceExtensions\":[]}";
    LOGI("engine ready: %s", fInfo.c_str());
    return true;
}

bool EngineImpl::init(std::string* error) {
    if (this->gl()) return this->initGl(error);
    if (!this->initVulkan(error)) return false;

    skgpu::VulkanBackendContext bc;
    bc.fInstance = fInstance;
    bc.fPhysicalDevice = fPhysicalDevice;
    bc.fDevice = fDevice;
    bc.fQueue = fQueue;
    bc.fGraphicsQueueIndex = fQueueFamily;
    bc.fMaxAPIVersion = fApiVersion;
    bc.fVkExtensions = &fExtensions;
    bc.fDeviceFeatures2 = &fFeatures;
    bc.fGetProc = GetProc;
    std::vector<uint32_t> versions = {fApiVersion};
    if (fApiVersion > VK_API_VERSION_1_1) versions.push_back(VK_API_VERSION_1_1);
    bool ready = false;
    for (uint32_t version : versions) {
        bc.fMaxAPIVersion = version;
        bc.fMemoryAllocator = SkiaVMA::Make(bc, {});
        fMemory = bc.fMemoryAllocator;
        VkPhysicalDeviceMemoryProperties kinds;
        vkGetPhysicalDeviceMemoryProperties(fPhysicalDevice, &kinds);
        fMemoryless = std::any_of(kinds.memoryTypes, kinds.memoryTypes + kinds.memoryTypeCount, [](const VkMemoryType& t) { return t.propertyFlags & VK_MEMORY_PROPERTY_LAZILY_ALLOCATED_BIT; });
        if (!bc.fMemoryAllocator) {
            *error = "SkiaVMA::Make failed";
        } else if (fBackend == Backend::kGraphite) {
            skgpu::graphite::ContextOptions options;
            if (!PipelineDir().empty()) options.fPersistentPipelineStorage = &gDiskPipelines;
            if (!fMemoryless) options.fInternalMultisampleCount = skgpu::graphite::SampleCount::k1;
            fGraphite = skgpu::graphite::ContextFactory::MakeVulkan(bc, options);
            skgpu::graphite::RecorderOptions recorderOptions;
            if (const size_t budget = LowRamGpuBudget()) recorderOptions.fGpuBudgetInBytes = budget;
            recorderOptions.fImageProvider = sk_make_sp<Uploads>(this);
            if (fGraphite) fRecorder = fGraphite->makeRecorder(recorderOptions);
            ready = fRecorder != nullptr;
            if (!ready) {
                fRecorder.reset();
                fGraphite.reset();
                *error = "Graphite context creation failed";
            }
        } else {
            GrContextOptions vkOptions;
            if (!PipelineDir().empty()) vkOptions.fPersistentCache = &gDiskPipelines;
            fGanesh = GrDirectContexts::MakeVulkan(bc, vkOptions);
            ready = fGanesh != nullptr;
            if (ready) if (const size_t budget = LowRamGpuBudget()) fGanesh->setResourceCacheLimit(budget);
            if (!ready) *error = "Ganesh context creation failed";
        }
        if (ready) {
            if (version != fApiVersion) LOGW("engine runs at Vulkan 1.1: the driver's own %u.%u was refused", VK_API_VERSION_MAJOR(fApiVersion), VK_API_VERSION_MINOR(fApiVersion));
            break;
        }
        LOGE("%s at Vulkan %u.%u", error->c_str(), VK_API_VERSION_MAJOR(version), VK_API_VERSION_MINOR(version));
    }
    if (!ready) return false;

    LOGI("engine ready: %s", fInfo.c_str());
    return true;
}

EngineImpl::~EngineImpl() {
    this->finishSteps();
    while (!fTargets.empty()) this->detach(fTargets.back().get());
    fBufferSurfaces.clear();
    fUploads.clear();
    fPictures.clear();
    fVideoFrames.clear();
    fMosh.clear();
    fTrails.clear();
    fEffects.forgetHeld(true);
    while (!fImported.empty()) this->forgetImported(fImported.begin()->first);
    this->syncGpu();
    this->syncPipelines();
    if (fGraphite) {
        auto cleanup = fGraphite->makeRecorder();
        fRecorder.reset();
        this->syncGpu();
        fGraphite.reset();
        this->deleteDeadTextures(cleanup.get());
    }
    for (VkSemaphore sem : fFailedSemaphores) vkDestroySemaphore(fDevice, sem, nullptr);
    for (VkSemaphore sem : fSpareSemaphores) vkDestroySemaphore(fDevice, sem, nullptr);
    if (fGanesh) {
        this->syncGpu();
        if (fGpuFailed) fGanesh->abandonContext();
        fGanesh.reset();
    }
    if (fDevice) {
        vkDeviceWaitIdle(fDevice);
        if (fCopies) fCopies->end();
        if (fReleasePool) vkDestroyCommandPool(fDevice, fReleasePool, nullptr);
        vkDestroyDevice(fDevice, nullptr);
    }
    if (fInstance) vkDestroyInstance(fInstance, nullptr);
    if (fDisplay != EGL_NO_DISPLAY) {
        EGLContext back = eglGetCurrentContext();
        EGLSurface draw = eglGetCurrentSurface(EGL_DRAW), read = eglGetCurrentSurface(EGL_READ);
        if (back == fContext) back = fPrevContext, draw = fPrevDraw, read = fPrevRead;
        eglMakeCurrent(fDisplay, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (fPbuffer != EGL_NO_SURFACE) eglDestroySurface(fDisplay, fPbuffer);
        if (fContext != EGL_NO_CONTEXT) eglDestroyContext(fDisplay, fContext);
        if (back == EGL_NO_CONTEXT || !eglMakeCurrent(fDisplay, draw, read, back)) eglReleaseThread();
    }
}

void EngineImpl::deleteDeadTextures(skgpu::graphite::Recorder* cleanup) {
    const uint64_t done = fCopies && !cleanup ? fCopies->done.load() : UINT64_MAX;
    std::erase_if(fDeadTextures, [&](const DeadTexture& tex) {
        if (tex.copy > done) return false;
        if (cleanup) cleanup->deleteBackendTexture(tex.texture);
        else fGraphite->deleteBackendTexture(tex.texture);
        AHardwareBuffer_release(tex.buffer);
        return true;
    });
}

void EngineImpl::syncGpu() {
    if (fGraphite) {
        if (!fGpuFailed && !fGraphite->submit(skgpu::graphite::SyncToCpu::kYes)) fGpuFailed = true;
        if (fCopies && fCopies->done < fCopy && vkQueueWaitIdle(fQueue) == VK_SUCCESS) fCopies->reached(fCopy);
        this->deleteDeadTextures();
    } else if (fGanesh && !fGpuFailed) {
        fGanesh->flushAndSubmit(GrSyncCpu::kYes);
    }
}

sk_sp<SkSurface> EngineImpl::wrapSwapchainImage(VkImage image, VkFormat format,
                                                VkImageUsageFlags usage, int w, int h) {
    SkSurfaceProps props(0, kUnknown_SkPixelGeometry);
    if (fBackend == Backend::kGraphite) {
        skgpu::graphite::VulkanTextureInfo info;
        info.fFormat = format;
        info.fImageUsageFlags = usage;
        auto tex = skgpu::graphite::BackendTextures::MakeVulkan(
                {w, h}, info, VK_IMAGE_LAYOUT_UNDEFINED, fQueueFamily, image, skgpu::VulkanAlloc());
        return SkSurfaces::WrapBackendTexture(fRecorder.get(), tex, SkColorSpace::MakeSRGB(), &props);
    }
    GrVkImageInfo info;
    info.fImage = image;
    info.fFormat = format;
    info.fImageUsageFlags = usage;
    info.fLevelCount = 1;
    info.fCurrentQueueFamily = fQueueFamily;
    return SkSurfaces::WrapBackendRenderTarget(fGanesh.get(), GrBackendRenderTargets::MakeVk(w, h, info),
                                               kTopLeft_GrSurfaceOrigin,
                                               (format == VK_FORMAT_B8G8R8A8_UNORM || format == VK_FORMAT_B8G8R8A8_SRGB) ? kBGRA_8888_SkColorType : kRGBA_8888_SkColorType,
                                               SkColorSpace::MakeSRGB(), &props);
}

Target* EngineImpl::attach(ANativeWindow* window, bool forEncoder) {
    if (fGpuFailed) return nullptr;
    fShown.forget();
    auto t = std::make_unique<Target>();
    ANativeWindow_acquire(window);
    t->window = window;
    t->encoder = forEncoder;
    fTargets.push_back(std::move(t));
    Target* target = fTargets.back().get();
    auto fail = [&](const char* what, VkResult r) {
        LOGE("attach: %s failed (%d)", what, r);
        this->detach(target);
        return nullptr;
    };
    if (this->gl()) {
        const EGLint none[] = {EGL_NONE};
        if (!forEncoder) {
            ANativeWindow_setBuffersGeometry(window, 0, 0, 0);
            ANativeWindow_setBuffersGeometry(window, ANativeWindow_getWidth(window), ANativeWindow_getHeight(window), 0);
        }
        target->eglSurface = eglCreateWindowSurface(fDisplay, fConfig, window, none);
        if (target->eglSurface == EGL_NO_SURFACE) return fail("eglCreateWindowSurface", (VkResult)eglGetError());
        eglQuerySurface(fDisplay, target->eglSurface, EGL_WIDTH, &target->width);
        eglQuerySurface(fDisplay, target->eglSurface, EGL_HEIGHT, &target->height);
        LOGI("attached %dx%d with OpenGL%s", target->width, target->height, forEncoder ? " for the encoder" : "");
        return target;
    }

    VkAndroidSurfaceCreateInfoKHR sci = {VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR};
    sci.window = window;
    VkResult r = vkCreateAndroidSurfaceKHR(fInstance, &sci, nullptr, &target->surface);
    if (r != VK_SUCCESS) return fail("vkCreateAndroidSurfaceKHR", r);

    VkBool32 supported = VK_FALSE;
    vkGetPhysicalDeviceSurfaceSupportKHR(fPhysicalDevice, fQueueFamily, target->surface, &supported);
    VkSurfaceCapabilitiesKHR caps;
    r = vkGetPhysicalDeviceSurfaceCapabilitiesKHR(fPhysicalDevice, target->surface, &caps);
    if (r != VK_SUCCESS || !supported) return fail("surface capabilities", r);

    VkExtent2D extent = caps.currentExtent;
    if (extent.width == UINT32_MAX) {
        extent = {(uint32_t)ANativeWindow_getWidth(window), (uint32_t)ANativeWindow_getHeight(window)};
    }
    target->width = (int)extent.width;
    target->height = (int)extent.height;

    VkImageUsageFlags usage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT |
                              VK_IMAGE_USAGE_TRANSFER_DST_BIT;
    usage |= caps.supportedUsageFlags & (VK_IMAGE_USAGE_INPUT_ATTACHMENT_BIT | VK_IMAGE_USAGE_SAMPLED_BIT);

    uint32_t formatCount = 0;
    r = vkGetPhysicalDeviceSurfaceFormatsKHR(fPhysicalDevice, target->surface, &formatCount, nullptr);
    if (r != VK_SUCCESS || formatCount == 0) return fail("surface formats", r);
    std::vector<VkSurfaceFormatKHR> formats(formatCount);
    r = vkGetPhysicalDeviceSurfaceFormatsKHR(fPhysicalDevice, target->surface, &formatCount, formats.data());
    if (r != VK_SUCCESS || formats.empty()) return fail("surface formats", r);
    VkSurfaceFormatKHR chosen = formats[0];
    bool found = false;
    if (forEncoder && fPassThroughColorSpace) {
        for (const auto& f : formats) {
            if (f.format == VK_FORMAT_R8G8B8A8_UNORM && f.colorSpace == VK_COLOR_SPACE_PASS_THROUGH_EXT) {
                chosen = f;
                found = true;
                break;
            }
        }
    }
    if (!found) {
        for (const auto& f : formats) {
            if (f.format == VK_FORMAT_R8G8B8A8_UNORM && f.colorSpace == VK_COLOR_SPACE_SRGB_NONLINEAR_KHR) {
                chosen = f;
                found = true;
                break;
            }
        }
    }
    if (!found) {
        for (const auto& f : formats) {
            if (f.format == VK_FORMAT_B8G8R8A8_UNORM && f.colorSpace == VK_COLOR_SPACE_SRGB_NONLINEAR_KHR) {
                chosen = f;
                found = true;
                break;
            }
        }
    }
    VkFormat imageFormat = chosen.format;
    VkColorSpaceKHR colorSpace = chosen.colorSpace;

    VkSwapchainCreateInfoKHR ci = {VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR};
    ci.surface = target->surface;
    ci.minImageCount = std::max(caps.minImageCount + 1, 3u);
    if (caps.maxImageCount > 0) ci.minImageCount = std::min(ci.minImageCount, caps.maxImageCount);
    ci.imageFormat = imageFormat;
    ci.imageColorSpace = colorSpace;
    ci.imageExtent = extent;
    ci.imageArrayLayers = 1;
    ci.imageUsage = usage;
    ci.imageSharingMode = VK_SHARING_MODE_EXCLUSIVE;
    ci.preTransform = (caps.supportedTransforms & VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR)
                              ? VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR : caps.currentTransform;
    ci.compositeAlpha = (caps.supportedCompositeAlpha & VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR)
                                ? VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR : VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR;
    ci.presentMode = VK_PRESENT_MODE_FIFO_KHR;
    ci.clipped = VK_TRUE;
    r = vkCreateSwapchainKHR(fDevice, &ci, nullptr, &target->swapchain);
    if (r != VK_SUCCESS) return fail("vkCreateSwapchainKHR", r);

    uint32_t count = 0;
    vkGetSwapchainImagesKHR(fDevice, target->swapchain, &count, nullptr);
    std::vector<VkImage> images(count);
    vkGetSwapchainImagesKHR(fDevice, target->swapchain, &count, images.data());
    for (VkImage image : images) {
        VkSemaphoreCreateInfo semInfo = {VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
        VkSemaphore sem = VK_NULL_HANDLE;
        r = vkCreateSemaphore(fDevice, &semInfo, nullptr, &sem);
        if (r != VK_SUCCESS) return fail("vkCreateSemaphore", r);
        target->renderDone.push_back(sem);
        auto surface = this->wrapSwapchainImage(image, ci.imageFormat, usage, target->width, target->height);
        if (!surface) return fail("wrap swapchain image", VK_ERROR_INITIALIZATION_FAILED);
        target->surfaces.push_back(std::move(surface));
    }
    LOGI("attached %dx%d, %u images, transform 0x%x, color space %d", target->width, target->height,
         count, caps.currentTransform, colorSpace);
    return target;
}

void EngineImpl::detach(Target* target) {
    auto it = std::find_if(fTargets.begin(), fTargets.end(),
                           [&](const auto& t) { return t.get() == target; });
    if (it == fTargets.end()) return;
    fShown.forget();
    if (fRecorder && !fGpuFailed) {
        auto recording = fRecorder->snap();
        if (recording && !fGraphite->insertRecording({recording.get()})) fGpuFailed = true;
    }
    this->syncGpu();
    target->surfaces.clear();
    this->syncGpu();
    if (fDevice) vkDeviceWaitIdle(fDevice);
    if (target->eglSurface != EGL_NO_SURFACE) {
        eglMakeCurrent(fDisplay, fPbuffer, fPbuffer, fContext);
        eglDestroySurface(fDisplay, target->eglSurface);
    }
    for (VkSemaphore sem : target->renderDone) vkDestroySemaphore(fDevice, sem, nullptr);
    if (target->swapchain) vkDestroySwapchainKHR(fDevice, target->swapchain, nullptr);
    if (target->surface) vkDestroySurfaceKHR(fInstance, target->surface, nullptr);
    ANativeWindow_release(target->window);
    fTargets.erase(it);
    if (fTargets.empty() && fGraphite && !fGpuFailed) {
        if (fRecorder) fRecorder->freeGpuResources();
        fGraphite->freeGpuResources();
    } else if (fTargets.empty() && fGanesh && !fGpuFailed) {
        fGanesh->freeGpuResources();
    }
}

skgpu::graphite::BackendTexture EngineImpl::importTexture(AHardwareBuffer* buffer, int colorStandard, bool* rawYuv) {
    AHardwareBuffer_Desc desc;
    AHardwareBuffer_describe(buffer, &desc);
    auto tex = fRecorder->createBackendTexture(buffer, false,
                                               false,
                                               {(int)desc.width, (int)desc.height});
    if (!tex.isValid()) return tex;
    skgpu::graphite::VulkanTextureInfo textureInfo;
    if ((colorStandard == 1 || colorStandard == 2 || colorStandard == 4 || colorStandard == 6) && skgpu::graphite::TextureInfos::GetVulkanTextureInfo(tex.info(), &textureInfo) && textureInfo.fYcbcrConversionInfo.isValid()) {
        const auto& conversion = textureInfo.fYcbcrConversionInfo;
        const auto model = VK_SAMPLER_YCBCR_MODEL_CONVERSION_YCBCR_IDENTITY;
        const auto range = VK_SAMPLER_YCBCR_RANGE_ITU_FULL;
        VkAndroidHardwareBufferFormatPropertiesANDROID format{VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_FORMAT_PROPERTIES_ANDROID};
        VkAndroidHardwareBufferPropertiesANDROID properties{VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_PROPERTIES_ANDROID};
        properties.pNext = &format;
        const auto getProperties = reinterpret_cast<PFN_vkGetAndroidHardwareBufferPropertiesANDROID>(vkGetDeviceProcAddr(fDevice, "vkGetAndroidHardwareBufferPropertiesANDROID"));
        if (getProperties && getProperties(fDevice, buffer, &properties) == VK_SUCCESS) {
            if (conversion.hasExternalFormat()) {
                textureInfo.fYcbcrConversionInfo = skgpu::VulkanYcbcrConversionInfo(conversion.externalFormat(), model, range,
                    conversion.xChromaOffset(), conversion.yChromaOffset(), conversion.chromaFilter(), conversion.forceExplicitReconstruction(), conversion.components(), format.formatFeatures);
            } else {
                textureInfo.fYcbcrConversionInfo = skgpu::VulkanYcbcrConversionInfo(conversion.format(), model, range,
                    conversion.xChromaOffset(), conversion.yChromaOffset(), conversion.chromaFilter(), conversion.forceExplicitReconstruction(), conversion.components(), format.formatFeatures);
            }
            if (rawYuv) *rawYuv = true;
            const auto original = tex;
            tex = skgpu::graphite::BackendTextures::MakeVulkan(original.dimensions(), textureInfo,
                skgpu::graphite::BackendTextures::GetVkImageLayout(original), skgpu::graphite::BackendTextures::GetVkQueueFamilyIndex(original),
                skgpu::graphite::BackendTextures::GetVkImage(original), skgpu::graphite::BackendTextures::GetMemoryAlloc(original));
        }
    }
    return tex;
}

void EngineImpl::forgetImported(const MediaKey& key) {
    auto found = fImported.find(key);
    if (found == fImported.end()) return;
    auto held = std::move(found->second);
    fImported.erase(found);
    for (auto& imported : held) {
        imported.image.reset();
        imported.held.copy = fCopy;
        fDeadTextures.push_back(imported.held);
    }
}

EngineImpl::ImportedTexture* EngineImpl::heldImport(const MediaKey& key, AHardwareBuffer* buffer) {
    uint64_t id = 0;
    auto found = fImported.find(key);
    if (found == fImported.end() || BufferId(buffer, &id) != 0) return nullptr;
    for (auto& t : found->second)
        if (t.id == id && skgpu::graphite::BackendTextures::GetVkQueueFamilyIndex(t.view) == fQueueFamily) return &t;
    return nullptr;
}

bool EngineImpl::submitRelease(ImportedTexture& t, VkCommandBuffer commands, VkFence fence) {
    const VkImageLayout layout = skgpu::graphite::BackendTextures::GetVkImageLayout(t.view);
    const VkImageMemoryBarrier barrier = {VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER, nullptr, 0, 0, layout, layout, fQueueFamily,
                                          VK_QUEUE_FAMILY_FOREIGN_EXT, skgpu::graphite::BackendTextures::GetVkImage(t.view),
                                          {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1}};
    const VkCommandBufferBeginInfo begin = {VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO, nullptr, VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT, nullptr};
    VkSubmitInfo submit = {VK_STRUCTURE_TYPE_SUBMIT_INFO};
    submit.commandBufferCount = 1;
    submit.pCommandBuffers = &commands;
    if (vkBeginCommandBuffer(commands, &begin) != VK_SUCCESS) return false;
    vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, 0, 0, nullptr, 0, nullptr, 1, &barrier);
    if (vkEndCommandBuffer(commands) != VK_SUCCESS || vkQueueSubmit(fQueue, 1, &submit, fence) != VK_SUCCESS ||
        (!fence && vkQueueWaitIdle(fQueue) != VK_SUCCESS)) return false;
    t.layout = layout;
    t.queueFamily = VK_QUEUE_FAMILY_FOREIGN_EXT;
    skgpu::graphite::BackendTextures::SetMutableState(&t.view, skgpu::MutableTextureStates::MakeVulkan(layout, VK_QUEUE_FAMILY_FOREIGN_EXT));
    return true;
}

static VkCommandBuffer ReleaseCommands(VkDevice device, uint32_t family, VkCommandPool* pool) {
    const VkCommandPoolCreateInfo info = {VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO, nullptr, VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT, family};
    if (!*pool && vkCreateCommandPool(device, &info, nullptr, pool) != VK_SUCCESS) return VK_NULL_HANDLE;
    const VkCommandBufferAllocateInfo commands = {VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO, nullptr, *pool, VK_COMMAND_BUFFER_LEVEL_PRIMARY, 1};
    VkCommandBuffer made = VK_NULL_HANDLE;
    return vkAllocateCommandBuffers(device, &commands, &made) == VK_SUCCESS ? made : VK_NULL_HANDLE;
}

void EngineImpl::releaseImported(const MediaKey& key, AHardwareBuffer* buffer) {
    auto* t = this->heldImport(key, buffer);
    if (!t) return;
    if (!fReleaseCommands) fReleaseCommands = ReleaseCommands(fDevice, fQueueFamily, &fReleasePool);
    if (fReleaseCommands) this->submitRelease(*t, fReleaseCommands, VK_NULL_HANDLE);
}

VideoCopy* EngineImpl::releaseLater(const MediaKey& key, AHardwareBuffer* buffer) {
    auto* t = this->heldImport(key, buffer);
    if (!t) return nullptr;
    if (!fCopies) fCopies = std::make_shared<VideoCopies>(fDevice);
    auto slot = fCopies->take();
    if (!slot.commands) slot.commands = ReleaseCommands(fDevice, fQueueFamily, &fReleasePool);
    if (!slot.commands || !slot.fence || !this->submitRelease(*t, slot.commands, slot.fence)) return nullptr;
    return new VideoCopy{[home = fCopies, slot, copy = ++fCopy] { home->finish(slot, copy); }};
}

sk_sp<SkImage> EngineImpl::importFrame(AHardwareBuffer* buffer, bool opaque, int colorStandard, int colorRange, bool* rawYuv,
                                       const MediaKey* key) {
    if (!fLoggedFrame) {
        fLoggedFrame = true;
        AHardwareBuffer_Desc desc;
        AHardwareBuffer_describe(buffer, &desc);
        LOGI("first frame buffer: %ux%u format 0x%x usage 0x%" PRIx64, desc.width, desc.height,
             desc.format, desc.usage);
    }
    const SkAlphaType alpha = opaque ? kOpaque_SkAlphaType : kPremul_SkAlphaType;
    if (fBackend != Backend::kGraphite) {
        return SkImages::DeferredFromAHardwareBuffer(buffer, alpha, SkColorSpace::MakeSRGB());
    }
    uint64_t id = 0;
    if (key && BufferId(buffer, &id) == 0) {
        auto& cache = fImported[*key];
        uint64_t tick = 1;
        for (const auto& t : cache) tick = std::max(tick, t.used + 1);
        for (auto t = cache.begin(); t != cache.end();) {
            if (tick - t->used <= 2 * kImportedPerMedia) { ++t; continue; }
            t->image.reset();
            t->held.copy = fCopy;
            fDeadTextures.push_back(t->held);
            t = cache.erase(t);
        }
        auto hit = std::find_if(cache.begin(), cache.end(), [&](const ImportedTexture& t) {
            return t.id == id && t.colorStandard == colorStandard;
        });
        if (hit == cache.end()) {
            bool yuv = false;
            auto tex = this->importTexture(buffer, colorStandard, &yuv);
            if (!tex.isValid()) return nullptr;
            AHardwareBuffer_acquire(buffer);
            if (cache.size() >= kImportedPerMedia) {
                auto oldest = std::min_element(cache.begin(), cache.end(), [](const ImportedTexture& a, const ImportedTexture& b) {
                    return a.used < b.used;
                });
                oldest->image.reset();
                oldest->held.copy = fCopy;
                fDeadTextures.push_back(oldest->held);
                cache.erase(oldest);
            }
            cache.push_back({id, colorStandard, yuv, skgpu::graphite::BackendTextures::GetVkImageLayout(tex),
                             skgpu::graphite::BackendTextures::GetVkQueueFamilyIndex(tex), {tex, buffer}});
            hit = cache.end() - 1;
        }
        hit->used = tick;
        if (rawYuv) *rawYuv = hit->rawYuv;
        if (hit->image && hit->alpha == alpha) {
            gFrameDebug.hits++;
            gFrameDebug.layout = hit->layout;
            gFrameDebug.queue = (int)hit->queueFamily;
            skgpu::graphite::BackendTextures::SetMutableState(&hit->view, skgpu::MutableTextureStates::MakeVulkan(hit->layout, hit->queueFamily));
            return hit->image;
        }
        const auto& held = hit->held.texture;
        skgpu::graphite::VulkanTextureInfo info;
        if (!skgpu::graphite::TextureInfos::GetVulkanTextureInfo(held.info(), &info)) return nullptr;
        hit->view = skgpu::graphite::BackendTextures::MakeVulkan(held.dimensions(), info, hit->layout, hit->queueFamily,
            skgpu::graphite::BackendTextures::GetVkImage(held), skgpu::graphite::BackendTextures::GetMemoryAlloc(held));
        hit->image = SkImages::WrapTexture(fRecorder.get(), hit->view, alpha, SkColorSpace::MakeSRGB());
        hit->alpha = alpha;
        return hit->image;
    }
    auto tex = this->importTexture(buffer, colorStandard, rawYuv);
    if (!tex.isValid()) return nullptr;
    struct Release {
        EngineImpl* engine;
        skgpu::graphite::BackendTexture tex;
        AHardwareBuffer* buffer;
    };
    AHardwareBuffer_acquire(buffer);
    return SkImages::WrapTexture(
            fRecorder.get(), tex, alpha, SkColorSpace::MakeSRGB(),
            [](void* context) {
                auto* release = static_cast<Release*>(context);
                release->engine->fDeadTextures.push_back({release->tex, release->buffer});
                delete release;
            },
            new Release{this, tex, buffer});
}

sk_sp<SkImage> EngineImpl::picture(const std::string& uri, int64_t layerId) const {
    auto found = fPictures.find({uri, layerId});
    if (found == fPictures.end()) found = fPictures.find({uri, 0});
    return found == fPictures.end() ? nullptr : found->second;
}

sk_sp<SkImage> EngineImpl::copyFrame(AHardwareBuffer* buffer, bool opaque, int colorStandard, int colorRange, const FrameCrop& crop,
                                     const MediaKey* key, int maxSide, VideoCopy** later, int halvings) {
    bool rawYuv = false;
    sk_sp<SkImage> imported;
    if (this->gl())
        imported = fYuv.convert(fGanesh.get(), buffer, colorStandard, colorRange, opaque ? kOpaque_SkAlphaType : kPremul_SkAlphaType,
                                SkIRect::MakeLTRB(crop.left, crop.top, crop.right, crop.bottom), halvings);
    const bool converted = imported != nullptr;
    if (!imported) imported = this->importFrame(buffer, opaque, colorStandard, colorRange, &rawYuv, key);
    if (!imported) return nullptr;
    auto bounds = SkIRect::MakeWH(imported->width(), imported->height());
    if (!converted && crop.right > crop.left && crop.bottom > crop.top &&
        !bounds.intersect(SkIRect::MakeLTRB(crop.left, crop.top, crop.right, crop.bottom))) return nullptr;
    const float fit = maxSide > 0 ? std::min(1.0f, (float)maxSide / std::max(bounds.width(), bounds.height()))
                                  : converted ? 1.0f : 1.0f / (1 << halvings);
    if (converted && fit == 1) {
        if (!later || !(*later = GlCopy(fDisplay))) fGanesh->flushAndSubmit(GrSyncCpu::kYes);
        return imported;
    }
    const auto info = SkImageInfo::Make(std::max(1, (int)std::lround(bounds.width() * fit)), std::max(1, (int)std::lround(bounds.height() * fit)),
            kRGBA_8888_SkColorType, opaque ? kOpaque_SkAlphaType : kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
    auto surface = fGraphite ? SkSurfaces::RenderTarget(fRecorder.get(), info)
                            : SkSurfaces::RenderTarget(fGanesh.get(), skgpu::Budgeted::kNo, info);
    if (!surface) return nullptr;
    SkPaint paint;
    if (rawYuv) {
        const float kr = colorStandard == 1 ? 0.2126f : colorStandard == 6 ? 0.2627f : 0.299f;
        const float kb = colorStandard == 1 ? 0.0722f : colorStandard == 6 ? 0.0593f : 0.114f;
        const float kg = 1 - kr - kb;
        const bool limited = colorRange != 1;
        const float ys = limited ? 255.f / 219 : 1.f;
        const float cs = limited ? 255.f / 224 : 1.f;
        const float yo = limited ? -16.f / 219 : 0.f;
        const float ro = 2 * (1 - kr) * cs;
        const float bo = 2 * (1 - kb) * cs;
        const float gr = -2 * kr * (1 - kr) / kg * cs;
        const float gb = -2 * kb * (1 - kb) / kg * cs;
        const float matrix[20] = {ro, ys, 0, 0, yo, gr, ys, gb, 0, yo, 0, ys, bo, 0, yo, 0, 0, 0, 1, 0};
        paint.setColorFilter(SkColorFilters::Matrix(matrix));
    }
    if (fit < 1) {
        surface->getCanvas()->drawImageRect(imported, SkRect::Make(bounds), SkRect::MakeIWH(info.width(), info.height()),
                                            SkSamplingOptions(SkFilterMode::kLinear), &paint, SkCanvas::kStrict_SrcRectConstraint);
    } else {
        surface->getCanvas()->drawImage(imported, -bounds.left(), -bounds.top(), SkSamplingOptions(), &paint);
    }
    sk_sp<SkImage> image = fGraphite ? SkSurfaces::AsImage(surface) : surface->makeImageSnapshot();
    if (fGraphite) {
        const bool recorded = (bool)fGraphite->insertRecording({fRecorder->snap().get()});
        if (recorded && later && key && fGraphite->submit(skgpu::graphite::SyncToCpu::kNo) && (*later = this->releaseLater(*key, buffer))) {
            fGraphite->checkAsyncWorkCompletion();
            return image;
        }
        const bool ok = recorded && fGraphite->submit(skgpu::graphite::SyncToCpu::kYes);
        if (!ok) {
            LOGE("frame copy submit failed");
            image = nullptr;
            this->failGpu(nullptr);
        } else if (key) {
            this->releaseImported(*key, buffer);
        }
    } else {
        const bool fenced = later && this->gl();
        if (fenced) fGanesh->flushAndSubmit(surface.get(), GrSyncCpu::kNo);
        if (!fenced || !(*later = GlCopy(fDisplay))) fGanesh->flushAndSubmit(surface.get(), GrSyncCpu::kYes);
    }
    return image;
}

int EngineImpl::halvings(const MediaKey& key, AHardwareBuffer* buffer, const FrameCrop& crop) const {
    if (gFrameDebug.poison >> 5) return gFrameDebug.poison >> 5;
    const auto shown = fShownMedia.find(key);
    if (!fMoving || shown == fShownMedia.end() || fTrails.layers.count(key)) return 0;
    AHardwareBuffer_Desc desc;
    AHardwareBuffer_describe(buffer, &desc);
    const float need = shown->second / std::max(1, crop.right > crop.left ? crop.right - crop.left : (int)desc.width);
    return need <= 0.25f ? 2 : need <= 0.5f ? 1 : 0;
}

bool EngineImpl::setPicture(const std::string& uri, int64_t layerId, AHardwareBuffer* buffer,
                            const void* pixels, int width, int height, size_t rowBytes, bool opaque, int colorStandard, int colorRange, const FrameCrop& crop, VideoCopy** later, bool* small) {
    const auto key = std::make_pair(uri, layerId);
    if (!buffer && !pixels) { fPictures.erase(key); fMasks.erase(key); fVideoFrames.erase(key); fMosh.erase(key); fTrails.drop(key); this->forgetImported(key); return true; }
    sk_sp<SkImage> image, mask;
    if (buffer) {
        const int halvings = small ? this->halvings(key, buffer, crop) : 0;
        image = this->copyFrame(buffer, opaque, colorStandard, colorRange, crop, &key, 0, later, halvings);
        if (small) *small = halvings > 0;
    }
    else if (width > 0 && height > 0 && width <= maxPictureSize() && height <= maxPictureSize()) {
        const auto info = SkImageInfo::Make(width, height, kRGBA_8888_SkColorType,
                opaque ? kOpaque_SkAlphaType : kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
        const SkPixmap source(info, pixels, rowBytes);
        image = SkImages::RasterFromPixmapCopy(source);
        if (image && fRecorder) image = SkImages::TextureFromImage(fRecorder.get(), image.get(), {uri.find('#') == std::string::npos});
        else if (image && fGanesh && uri.find('#') == std::string::npos) {
            if (auto texture = SkImages::TextureFromImage(fGanesh.get(), image.get(), skgpu::Mipmapped::kYes, skgpu::Budgeted::kNo)) image = std::move(texture);
        }
        if (!opaque) mask = AlphaMask(source);
    }
    if (!image && buffer) return false;
    fVideoFrames.erase(key);
    fMasks.erase(key);
    if (!image) { fPictures.erase(key); return false; }
    if (!fPictures.count(key)) fEffects.forgetHeld();
    fPictures[key] = std::move(image);
    if (mask) fMasks[key] = std::move(mask);
    if (pixels && (fWaitingUploads += (size_t)width * height * 4) > 32u << 20) {
        fWaitingUploads = 0;
        this->flushPartial();
    }
    return true;
}

bool EngineImpl::setVideoFrame(const std::string& uri, int64_t layerId, int64_t pts, AHardwareBuffer* buffer, int colorStandard, int colorRange, const FrameCrop& crop) {
    const auto start = std::chrono::steady_clock::now();
    const auto key = std::make_pair(uri, layerId);
    AHardwareBuffer_Desc desc{};
    if (buffer) AHardwareBuffer_describe(buffer, &desc);
    auto image = buffer ? this->copyFrame(buffer, desc.format != AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM || !(desc.usage & AHARDWAREBUFFER_USAGE_CPU_WRITE_MASK), colorStandard, colorRange, crop, &key) : nullptr;
    if (!image) return false;
    __android_log_print(ANDROID_LOG_INFO, "AMInterp", "import pts=%" PRId64 " size=%dx%d ms=%.2f", pts, image->width(),
                        image->height(), std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - start).count());
    fVideoFrames[{uri, layerId}].frames[pts] = std::move(image);
    return true;
}

sk_sp<SkImage> EngineImpl::upload(const sk_sp<SkImage>& image, bool mipmapped) {
    if (!fRecorder || !image) return image;
    Uploaded& kept = fUploads[{image->uniqueID(), mipmapped}];
    const bool again = kept.seen != 0 && kept.seen != fDraws;
    kept.seen = fDraws;
    if (kept.image) return kept.image;
    sk_sp<SkImage> made = SkImages::TextureFromImage(fRecorder.get(), image.get(), {mipmapped});
    if (again) kept.image = made;
    return made;
}

Trails::Shrink EngineImpl::shrink() {
    return [this](const sk_sp<SkImage>& image, int width, int height) -> sk_sp<SkImage> {
        if (fGpuFailed) return nullptr;
        const auto info = SkImageInfo::Make(width, height, kRGBA_8888_SkColorType, image->isOpaque() ? kOpaque_SkAlphaType : kPremul_SkAlphaType,
                                            SkColorSpace::MakeSRGB());
        auto surface = fGraphite ? SkSurfaces::RenderTarget(fRecorder.get(), info)
                                : SkSurfaces::RenderTarget(fGanesh.get(), skgpu::Budgeted::kNo, info);
        if (!surface) return nullptr;
        if (!image->isOpaque()) surface->getCanvas()->clear(SK_ColorTRANSPARENT);
        surface->getCanvas()->drawImageRect(image, SkRect::MakeIWH(width, height), SkSamplingOptions(SkCubicResampler::CatmullRom()));
        return fGraphite ? SkSurfaces::AsImage(surface) : surface->makeImageSnapshot();
    };
}

std::vector<int64_t> EngineImpl::videoTrail(const std::string& uri, int64_t layerId, int64_t shown, const std::vector<int64_t>& tags, float step) {
    const auto found = fPictures.find({uri, layerId});
    return fTrails.plan({uri, layerId}, shown, tags, step, found == fPictures.end() ? nullptr : found->second, this->shrink());
}

bool EngineImpl::videoTrailFrame(const std::string& uri, int64_t layerId, int64_t tag, AHardwareBuffer* buffer, int colorStandard, int colorRange,
                                 const FrameCrop& crop) {
    const auto key = std::make_pair(uri, layerId);
    auto image = buffer && !fGpuFailed ? this->copyFrame(buffer, true, colorStandard, colorRange, crop, &key) : nullptr;
    return fTrails.keep(key, tag, image, this->shrink());
}

double EngineImpl::heldMegabytes() const {
    double bytes = 0;
    for (const auto& [key, video] : fVideoFrames) {
        for (const auto& [pts, image] : video.frames) bytes += 4.0 * image->width() * image->height();
        for (const auto& [pair, image] : video.flows) bytes += 8.0 * image->width() * image->height();
    }
    for (const auto& [key, image] : fPictures) bytes += 4.0 * image->width() * image->height();
    for (const auto& [key, mosh] : fMosh) {
        for (const auto& [step, mark] : mosh.marks) bytes += 4.0 * mark.first->width() * mark.first->height();
    }
    return bytes / (1 << 20);
}

sk_sp<SkImage> EngineImpl::flowFor(VideoFrames& video, int64_t a, int64_t b, const InterpolationParams& params) {
    if (!(video.params == params)) {
        video.flows.clear();
        video.params = params;
    }
    auto cached = video.flows.find({a, b});
    if (cached != video.flows.end()) return cached->second;
    FlowStats stats;
    auto flow = EstimateFlow(this->gpuContext(), video.frames[a], video.frames[b], params, &stats);
    if (!flow) return nullptr;
    video.flows[{a, b}] = flow;
    __android_log_print(ANDROID_LOG_INFO, "AMInterp",
                        "flow a=%" PRId64 " b=%" PRId64 " size=%dx%d field=%dx%d levels=%d fuse=%d passes=%d recordings=1 estimate=%.2f "
                        "held=%.1fMB cache=%.1fMB",
                        a, b, video.frames[a]->width(), video.frames[a]->height(), flow->width(), flow->height(), stats.levels,
                        params.fuse, stats.passes, stats.ms, this->heldMegabytes(), fRecorder ? fRecorder->currentBudgetedBytes() / 1048576.0 : 0.0);
    return flow;
}

const Motion* EngineImpl::motionFor(VideoFrames& video, int64_t a, int64_t b) {
    auto cached = video.motions.find({a, b});
    if (cached != video.motions.end()) return &cached->second;
    FlowStats stats;
    Motion motion;
    if (!FindMotion(this->gpuContext(), video.frames[a], video.frames[b], &motion, &stats)) return nullptr;
    __android_log_print(ANDROID_LOG_INFO, "AMInterp", "motion a=%" PRId64 " b=%" PRId64 " size=%dx%d field=%dx%d passes=%d ms=%.2f", a, b,
                        video.frames[a]->width(), video.frames[a]->height(), motion.flow->width(), motion.flow->height(), stats.passes, stats.ms);
    return &(video.motions[{a, b}] = std::move(motion));
}

bool EngineImpl::slowWorks() {
    if (fSlowWorks < 0) {
        const auto read = [this](const sk_sp<SkImage>& image, std::vector<uint8_t>* rgba) {
            return this->offscreen(image->width(), image->height(), true, [&](SkCanvas* canvas) { canvas->drawImage(image, 0, 0); }, rgba);
        };
        fSlowWorks = MotionWorks(this->gpuContext(), read);
        if (fSlowWorks > 0) LOGI("quick slow motion works on this device");
        else LOGE("quick slow motion does not work on this device, optical flow is used");
    }
    return fSlowWorks > 0;
}

bool EngineImpl::interpolateVideo(const std::string& uri, int64_t layerId, const SmoothRequest& r, const InterpolationParams& params) {
    const auto key = std::make_pair(uri, layerId);
    auto fail = [&](const char* why) {
        LOGE("interpolation failed: %s", why);
        if (fGraphite && fGraphite->isDeviceLost()) this->failGpu(nullptr);
        return false;
    };
    auto found = fVideoFrames.find(key);
    if (found == fVideoFrames.end()) return false;
    VideoFrames& video = found->second;
    auto frame = [&](int64_t pts) {
        auto it = video.frames.find(pts);
        return it == video.frames.end() ? nullptr : it->second;
    };
    const sk_sp<SkImage> first = frame(r.a), second = frame(r.b);
    if (!first || !second) return false;
    sk_sp<SkImage> image = first;
    const bool mix = r.mode != SmoothMode::Off && r.a != r.b && (r.t > 0 || r.soft);
    const bool flowMode = r.mode == SmoothMode::Flow;
    const bool flow = r.a != r.b && ((flowMode && r.t > 0) || r.blur > 0);
    if (mix || flow) {
        if ((!fGraphite && !fGanesh) || fGpuFailed) {
            LOGE("interpolation failed: GPU is unavailable");
            return false;
        }
        const Motion* motion = flow && params.slow && this->slowWorks() ? this->motionFor(video, r.a, r.b) : nullptr;
        const InterpolationParams usual = params.slow ? InterpolationParams{4, 5, 6, 2} : params;
        const sk_sp<SkImage> field = !flow ? nullptr : motion ? motion->flow : this->flowFor(video, r.a, r.b, usual);
        const int divisor = motion ? motion->divisor : usual.divisor;
        if (flow && !field) return fail("optical flow could not be estimated");
        if (mix) {
            double ms = 0;
            const sk_sp<SkImage> before = r.soft ? frame(r.before) : nullptr, after = r.soft ? frame(r.after) : nullptr;
            sk_sp<SkImage> mixed;
            if (r.mode == SmoothMode::Ai) {
                if (!r.pixels || r.width <= 0 || r.height <= 0) {
                    LOGE("interpolation failed: no AI frame was given");
                    return false;
                }
                const SkImageInfo info = SkImageInfo::Make(r.width, r.height, kRGBA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
                mixed = SkImages::RasterFromPixmapCopy(SkPixmap(info, r.pixels, r.rowBytes));
                if (mixed && fRecorder) mixed = SkImages::TextureFromImage(fRecorder.get(), mixed.get(), {});
            } else if (motion && flowMode) {
                mixed = MoveFrame(this->gpuContext(), first, second, *motion, r.t, &ms);
            } else {
                mixed = SynthesizeFrame(this->gpuContext(), first, second, flowMode ? field : nullptr, r.t, usual.divisor, &ms,
                                        r.soft ? (before ? before : first) : nullptr, r.soft ? (after ? after : second) : nullptr);
            }
            __android_log_print(ANDROID_LOG_INFO, "AMInterp", "frame a=%" PRId64 " b=%" PRId64 " t=%.4f mode=%s synthesis=%.2f",
                                r.a, r.b, r.t, r.mode == SmoothMode::Ai ? "ai" : flowMode ? "flow" : r.soft ? "soft" : "blend", ms);
            if (!mixed) return fail("frame synthesis returned no image");
            image = std::move(mixed);
        }
        if (r.blur > 0) {
            auto blurred = MotionBlur(this->gpuContext(), image, field, r.t, r.blur, divisor);
            if (!blurred) return fail("motion blur returned no image");
            image = std::move(blurred);
        }
    }
    std::erase_if(video.frames, [&](const auto& kept) {
        return kept.first != r.a && kept.first != r.b && kept.first != r.before && kept.first != r.after;
    });
    const auto gone = [&](const auto& pair) { return !video.frames.count(pair.first.first) || !video.frames.count(pair.first.second); };
    std::erase_if(video.flows, gone);
    std::erase_if(video.motions, gone);
    fPictures[key] = std::move(image);
    return true;
}

int EngineImpl::moshStart(const std::string& uri, int64_t layerId, const std::vector<int64_t>& pts, const MoshParams& params) {
    if ((!fGraphite && !fGanesh) || fGpuFailed || pts.empty()) return -1;
    const auto key = std::make_pair(uri, layerId);
    Mosh& m = fMosh[key];
    if (!(m.params == params)) m = Mosh{params};
    size_t common = 0;
    while (common < m.done.size() && common < pts.size() && m.done[common] == pts[common]) common++;
    std::erase_if(m.marks, [&](const auto& mark) { return mark.first >= (int)common; });
    m.done.resize(common);
    m.pts = pts;
    const int last = (int)pts.size() - 1;
    if (m.step >= 0 && m.step < (int)common && m.step <= last && m.previous) {
        if (m.step < last) return m.step + 1;
        fPictures[key] = m.state;
        return (int)pts.size();
    }
    auto mark = m.marks.upper_bound(std::min((int)common - 1, last));
    if (mark != m.marks.begin()) {
        --mark;
        m.step = mark->first;
        m.state = mark->second.first;
        m.motion = mark->second.second;
        m.previous = nullptr;
        m.done.resize(m.step + 1);
        return m.step;
    }
    m.marks.clear();
    m.done.clear();
    m.step = -1;
    m.state = m.motion = m.previous = nullptr;
    return 0;
}

bool EngineImpl::moshFrame(const std::string& uri, int64_t layerId, int step, AHardwareBuffer* buffer, int colorStandard, int colorRange,
                           const FrameCrop& crop) {
    constexpr int kMaxSide = 1920, kMarkEvery = 15;
    const auto key = std::make_pair(uri, layerId);
    auto found = fMosh.find(key);
    if (found == fMosh.end() || !buffer || step < 0 || step >= (int)found->second.pts.size() || fGpuFailed) return false;
    Mosh& m = found->second;
    const auto start = std::chrono::steady_clock::now();
    auto frame = this->copyFrame(buffer, true, colorStandard, colorRange, crop, &key, kMaxSide);
    if (!frame) return false;
    double flowMs = 0;
    if (step == 0) {
        m.state = m.previous = frame;
        m.motion = nullptr;
        m.step = 0;
        m.done = {m.pts[0]};
        m.marks.clear();
        m.marks[0] = {frame, nullptr};
    } else if (step > 0 && (!m.state || frame->dimensions() != m.state->dimensions())) {
        return false;
    } else if (step == m.step && !m.previous) {
        m.previous = frame;
    } else if (step == m.step + 1 && m.previous && m.state) {
        sk_sp<SkImage> flow;
        if (m.pts[step] != m.pts[step - 1] && frame->dimensions() == m.previous->dimensions()) {
            FlowStats stats;
            flow = EstimateFlow(this->gpuContext(), m.previous, frame, m.params.flow, &stats);
            if (!flow) return false;
            flowMs = stats.ms;
        }
        sk_sp<SkImage> motion;
        const float salt = (float)(((uint64_t)layerId * 131 + (uint64_t)step * 7919) % 997) + 0.5f;
        auto next = MoshStep(this->gpuContext(), m.state, m.motion, frame, flow, m.params, salt, &motion);
        if (!next) return false;
        m.state = next;
        m.motion = motion;
        m.previous = frame;
        m.step = step;
        m.done.push_back(m.pts[step]);
        if (step % kMarkEvery == 0) m.marks[step] = {next, motion};
    } else {
        return false;
    }
    if (step == (int)m.pts.size() - 1) fPictures[key] = m.state;
    __android_log_print(ANDROID_LOG_INFO, "AMMosh", "step %d/%d pts=%" PRId64 " size=%dx%d flow=%.2f total=%.2f held=%.1fMB", step,
                        (int)m.pts.size() - 1, m.pts[step], frame->width(), frame->height(), flowMs,
                        std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - start).count(), this->heldMegabytes());
    return true;
}

int EngineImpl::renderScene(Target* target, double timeMs, float scale, float dx, float dy,
                            uint32_t background, int64_t selectedId, int handles, const PreviewOptions& view) {
    const LayerEffects fx = this->layerEffects(timeMs);
    const bool follow = fMoving && !fAccurateBlur && !fSpaceView.enabled && !fGpuFailed &&
                        std::any_of(fTargets.begin(), fTargets.end(), [&](const auto& t) { return t.get() == target; });
    PreviewShot shot;
    if (follow) {
        shot = {(int64_t)reinterpret_cast<intptr_t>(target), target->width, target->height, scale, dx, dy, background, selectedId, handles, view, fCameraView};
        if (fShown.still(shot, fScene, timeMs, this->pictures(), fx)) {
            if (fGraphite) this->deleteDeadTextures();
            fDraws--;
            return kSamePicture;
        }
    }
    const MediaPictures pictures = follow ? fShown.watch(this->pictures()) : this->pictures();
    fShown.forget();
    fShownMedia.clear();
    SetSweepBlur(!fMoving || fSweep.on());
    const auto begun = std::chrono::steady_clock::now();
    const int result = this->frame(target, 0, false, [&](SkCanvas* canvas) {
        const std::function<void()> settle = [this] { this->flushPartial(true); };
        SetFastShutterBlur(!fAccurateBlur);
        SetPreviewSettle(fAccurateBlur ? &settle : nullptr);
        SetSpaceView(fSpaceView);
        SetSmallEffects(fMoving);
        SetShownMedia(follow ? &fShownMedia : nullptr);
        const float fix = view.madeFor > 0 && std::abs(target->width - view.madeFor) > 1 ? (float)target->width / view.madeFor : 1.0f;
        PreviewOptions fitted = view;
        fitted.refPx *= fix;
        RenderPreview(canvas, target->width, target->height, fScene, timeMs, scale * fix, dx * fix, dy * fix, background,
                      selectedId, handles, fitted, fCameraView, pictures, fx);
        SetShownMedia(nullptr);
        SetSmallEffects(false);
        SetSpaceView({});
        SetPreviewSettle(nullptr);
        SetFastShutterBlur(false);
    }, timeMs);
    if (fMoving && SweptBlur()) fSweep.drawn(std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - begun).count(), fScene.fps);
    SetSweepBlur(true);
    if (follow && result == VK_SUCCESS) fShown.drawn(std::move(shot), timeMs);
    return result;
}

int EngineImpl::renderFrame(Target* target, double timeMs, uint32_t background, int64_t presentTimeNs) {
    if (fScene.width <= 0 || fScene.height <= 0) return -1;
    SetCameraView(true);
    SetSpaceView({});
    return this->frame(target, presentTimeNs, false, [&](SkCanvas* canvas) {
        canvas->clear(background);
        canvas->scale((float)target->width / fScene.width, (float)target->height / fScene.height);
        const LayerEffects fx = this->layerEffects(timeMs);
        DrawScene(canvas, fScene, timeMs, this->pictures(), &fx);
    }, timeMs);
}

SkSurface* EngineImpl::bufferSurface(AHardwareBuffer* buffer) {
    uint64_t id = 0;
    if (!buffer || BufferId(buffer, &id) != 0) return nullptr;
    auto found = fBufferSurfaces.find(id);
    if (found != fBufferSurfaces.end()) return found->second.get();
    AHardwareBuffer_Desc desc;
    AHardwareBuffer_describe(buffer, &desc);
    if (!fGraphite) {
        SkSurfaceProps props(0, kUnknown_SkPixelGeometry);
        auto surface = SkSurfaces::WrapAndroidHardwareBuffer(fGanesh.get(), buffer, kTopLeft_GrSurfaceOrigin, SkColorSpace::MakeSRGB(), &props);
        if (!surface) {
            LOGE("encoder buffer %ux%u format 0x%x usage 0x%" PRIx64 " cannot be rendered to with Ganesh", desc.width, desc.height,
                 desc.format, desc.usage);
            return nullptr;
        }
        LOGI("encoder buffer %ux%u format 0x%x (Ganesh)", desc.width, desc.height, desc.format);
        return (fBufferSurfaces[id] = std::move(surface)).get();
    }
    auto tex = fRecorder->createBackendTexture(buffer, true, false, {(int)desc.width, (int)desc.height});
    if (!tex.isValid()) {
        LOGE("encoder buffer %ux%u format 0x%x usage 0x%" PRIx64 " cannot be rendered to", desc.width, desc.height,
             desc.format, desc.usage);
        return nullptr;
    }
    struct Release {
        EngineImpl* engine;
        skgpu::graphite::BackendTexture tex;
        AHardwareBuffer* buffer;
    };
    AHardwareBuffer_acquire(buffer);
    SkSurfaceProps props(0, kUnknown_SkPixelGeometry);
    auto surface = SkSurfaces::WrapBackendTexture(
            fRecorder.get(), tex, SkColorSpace::MakeSRGB(), &props,
            [](void* context) {
                auto* release = static_cast<Release*>(context);
                release->engine->fDeadTextures.push_back({release->tex, release->buffer});
                delete release;
            },
            new Release{this, tex, buffer});
    if (!surface) return nullptr;
    LOGI("encoder buffer %ux%u format 0x%x", desc.width, desc.height, desc.format);
    return (fBufferSurfaces[id] = std::move(surface)).get();
}

int EngineImpl::renderBuffer(AHardwareBuffer* buffer, double timeMs, uint32_t background) {
    if (fGpuFailed) return -1000;
    if (!fGraphite && !fGanesh) return -3;
    if (fScene.width <= 0 || fScene.height <= 0) return -1;
    fExporting = true;
    this->watchMemory();
    if (fGraphite) this->deleteDeadTextures();
    SkSurface* surface = this->bufferSurface(buffer);
    if (!surface) return -2;
    SetCameraView(true);
    SetSpaceView({});
    {
        SkCanvas* canvas = surface->getCanvas();
        SkAutoCanvasRestore restore(canvas, true);
        canvas->clear(background);
        canvas->scale((float)surface->width() / fScene.width, (float)surface->height() / fScene.height);
        const LayerEffects fx = this->layerEffects(timeMs);
        const std::function<void()> flush = [this] { this->flushPartial(); };
        SetLayerBreak(&flush);
        DrawScene(canvas, fScene, timeMs, this->pictures(), &fx);
        SetLayerBreak(nullptr);
    }
    if (fGpuFailed) return -1000;
    if (!fGraphite) {
        fGanesh->flushAndSubmit(surface, GrSyncCpu::kYes);
        return fGanesh->abandoned() ? this->failGpu(nullptr) : 0;
    }
    auto foreign = skgpu::MutableTextureStates::MakeVulkan(VK_IMAGE_LAYOUT_GENERAL, VK_QUEUE_FAMILY_FOREIGN_EXT);
    std::unique_ptr<skgpu::graphite::Recording> recording = fRecorder->snap();
    skgpu::graphite::InsertRecordingInfo info;
    info.fRecording = recording.get();
    info.fTargetSurface = surface;
    info.fTargetTextureState = &foreign;
    auto status = fGraphite->insertRecording(info);
    if (!status) {
        LOGE("buffer insertRecording failed: %s", status.message().c_str());
        recording.reset();
        return this->failGpu(nullptr);
    }
    if (!fGraphite->submit(skgpu::graphite::SyncToCpu::kNo)) {
        LOGE("buffer submit failed");
        recording.reset();
        return this->failGpu(nullptr);
    }
    this->waitGpu();
    return 0;
}

void EngineImpl::waitGpu(int left) {
    using Clock = std::chrono::steady_clock;
    const auto start = Clock::now();
    auto noted = start;
    auto pause = std::chrono::microseconds(50);
    const auto busy = [&] { return fGraphite->hasUnfinishedGpuWork() && (left == 0 || *fUnfinished > left); };
    while (busy()) {
        fGraphite->checkAsyncWorkCompletion();
        if (!busy()) break;
        const auto now = Clock::now();
        if (now - start > std::chrono::minutes(10)) {
            fGraphite->submit(skgpu::graphite::SyncToCpu::kYes);
            break;
        }
        if (now - noted > std::chrono::seconds(1)) {
            NoteWork();
            noted = now;
        }
        std::this_thread::sleep_for(pause);
        pause = std::min(pause * 2, std::chrono::microseconds(2000));
    }
    fGraphite->checkAsyncWorkCompletion();
}

void EngineImpl::releaseBuffers() {
    if (fBufferSurfaces.empty()) return;
    this->syncGpu();
    fBufferSurfaces.clear();
    this->syncGpu();
}

static uint64_t MeminfoBytes(const char* text, const char* key) {
    const char* at = strstr(text, key);
    return at ? strtoull(at + strlen(key), nullptr, 10) * 1024 : 0;
}

static std::atomic<int> gMemoryState{0}, gGraphicsMegabytes{0};

static uint64_t ResidentBytes() {
    unsigned long long size = 0, resident = 0;
    FILE* file = fopen("/proc/self/statm", "re");
    if (!file) return 0;
    const int read = fscanf(file, "%llu %llu", &size, &resident);
    fclose(file);
    return read == 2 ? (uint64_t)resident * (uint64_t)sysconf(_SC_PAGE_SIZE) : 0;
}

int EngineImpl::previewSplit(double timeMs) {
    if (fSplit) return fSplit;
    const int many = fTotalMemory > 0 && fTotalMemory < kSmallMemoryBytes ? 5 : 12;
    return fEffects.heavy(fScene.layers, timeMs, many) >= many ? (fMemoryless ? 4 : 2) : 0;
}

void EngineImpl::noteGraphics(uint64_t used) {
    if (std::max(used, fNoted) - std::min(used, fNoted) < 48ull << 20) return;
    fNoted = used;
    LOGI("graphics %" PRIu64 " MB, pictures %.0f MB, cut %d%s", used >> 20, this->heldMegabytes() * 1.34, fSplit, fExporting ? ", export" : "");
}

uint64_t EngineImpl::graphicsMemory() const {
    if (!fMemory) return 0;
    if (!fMemoryless) return fMemory->totalAllocatedAndUsedMemory().first;
    return (fRecorder ? fRecorder->currentBudgetedBytes() : 0) + (fGraphite ? fGraphite->currentBudgetedBytes() : 0) + this->keptMemory();
}

uint64_t EngineImpl::memoryRoom(uint64_t extra) const {
    constexpr uint64_t kStep = 64ull << 20;
    const uint64_t most = fExporting ? std::clamp<uint64_t>(fTotalMemory / 8, 6 * kStep, 24 * kStep) : std::clamp<uint64_t>(fTotalMemory / 12, 4 * kStep, 8 * kStep);
    return fFreeMemory ? std::clamp<uint64_t>((fFreeMemory + extra) / 2, 3 * kStep, most) : most;
}

bool EngineImpl::crowded() const {
    const uint64_t used = this->graphicsMemory(), kept = this->keptMemory(), extra = used > kept ? used - kept : 0;
    return extra > this->memoryRoom(extra);
}

void EngineImpl::steerSplit() {
    const uint64_t used = this->graphicsMemory(), kept = this->keptMemory();
    const uint64_t extra = used > kept ? used - kept : 0, room = this->memoryRoom(extra);
    this->noteGraphics(used);
    if (extra > room) {
        fSplit = fSplit ? std::max(1, fSplit / 2) : 4;
        fCalm = 0;
    } else if (fSplit && fSplit < 16 && extra < room / 4 * 3 && ++fCalm > 600) {
        fSplit *= 2;
        fCalm = 0;
    }
    const auto now = std::chrono::steady_clock::now();
    if (extra <= room && (!MemoryTight() || now - fMemoryRelief < std::chrono::milliseconds(500))) return;
    fMemoryRelief = now;
    this->waitGpu();
    fRecorder->performDeferredCleanup(std::chrono::milliseconds(0));
    fGraphite->performDeferredCleanup(std::chrono::milliseconds(0));
}

void EngineImpl::watchMemory() {
    const auto now = std::chrono::steady_clock::now();
    if (now - fMemoryCheck < std::chrono::milliseconds(100)) return;
    fMemoryCheck = now;
    char text[512] = {};
    FILE* file = fopen("/proc/meminfo", "re");
    if (!file) return;
    const size_t read = fread(text, 1, sizeof(text) - 1, file);
    fclose(file);
    text[read] = 0;
    const uint64_t total = MeminfoBytes(text, "MemTotal:"), free = MeminfoBytes(text, "MemAvailable:");
    if (total == 0 || free == 0) return;
    const uint64_t low = std::min<uint64_t>(total / 5, 1ull << 30), own = std::max(this->graphicsMemory(), ResidentBytes());
    const bool was = MemoryTight(), tight = free < low || own > total / 5 * 2 || (was && (free < low / 2 * 3 || own > total / 3));
    if (tight != was) LOGI("memory %s: %" PRIu64 " of %" PRIu64 " MB available, %" PRIu64 " MB in use here", tight ? "tight" : "fine", free >> 20, total >> 20, own >> 20);
    SetMemoryTight(tight);
    fTotalMemory = total;
    fFreeMemory = free;
    gGraphicsMegabytes = (int)(this->graphicsMemory() >> 20);
    gMemoryState = !tight ? 0 : free < low / 2 || own > total / 2 || (gMemoryState == 2 && free < low) ? 2 : 1;
    constexpr uint64_t kStep = 64ull << 20;
    size_t want = tight ? 4 * kStep : std::clamp(std::min(total / 12, free / 4) / kStep, uint64_t(4), uint64_t(16)) * kStep;
    if (total < kSmallMemoryBytes) {
        const size_t now = fRecorder ? fRecorder->maxBudgetedBytes() : fGanesh ? fGanesh->getResourceCacheLimit() : 0;
        const bool roomy = sizeof(void*) == 8 && !tight && (now >= 4 * kStep || free >= 1ull << 30);
        want = (roomy ? 4 : 2) * kStep;
    }
    if (!fExporting) want = (total < kSmallMemoryBytes ? 2 : 4) * kStep;
    if (fRecorder && fRecorder->maxBudgetedBytes() != want) fRecorder->setMaxBudgetedBytes(want);
    if (const size_t half = std::min<size_t>(want / 2, 4 * kStep); fGraphite && fGraphite->maxBudgetedBytes() != half) fGraphite->setMaxBudgetedBytes(half);
    if (fGanesh && fGanesh->getResourceCacheLimit() != want) fGanesh->setResourceCacheLimit(want);
}

void EngineImpl::finishSteps(size_t left) {
    for (; fSteps.size() > left; fSteps.pop_front()) FinishVideoCopy(fSteps.front());
}

void EngineImpl::flushPartial(bool force) {
    if (fGpuFailed) return;
    this->watchMemory();
    const bool tight = MemoryTight();
    const auto now = std::chrono::steady_clock::now();
    const bool relieve = tight && now - fMemoryRelief > std::chrono::milliseconds(500);
    if (relieve) fMemoryRelief = now;
    if (fGanesh) {
        VideoCopy* step = nullptr;
        if (!force && !tight && this->gl()) {
            fGanesh->flushAndSubmit(GrSyncCpu::kNo);
            step = GlCopy(fDisplay);
        }
        if (step) {
            fSteps.push_back(step);
            this->finishSteps(kStepsAhead);
        } else if (force || tight || ++fPartialFlushes % 4 == 0) {
            fGanesh->flushAndSubmit(GrSyncCpu::kYes);
            this->finishSteps();
        }
        if (relieve) fGanesh->purgeUnlockedResources(GrPurgeResourceOptions::kScratchResourcesOnly);
        return;
    }
    if (!fGraphite) return;
    const size_t budget = std::max<size_t>(fRecorder->maxBudgetedBytes(), 64u << 20);
    const size_t held = fRecorder->currentBudgetedBytes() - std::min(fRecorder->currentBudgetedBytes(), fRecorder->currentPurgeableBytes());
    const bool settle = force || relieve || held >= budget / 2;
    std::unique_ptr<skgpu::graphite::Recording> recording = fRecorder->snap();
    if (!recording) return;
    skgpu::graphite::InsertRecordingInfo info;
    info.fRecording = recording.get();
    info.fFinishedContext = new std::shared_ptr<int>(fUnfinished);
    info.fFinishedProc = [](skgpu::graphite::GpuFinishedContext context, skgpu::CallbackResult) {
        auto* count = static_cast<std::shared_ptr<int>*>(context);
        --**count;
        delete count;
    };
    ++*fUnfinished;
    if (!fGraphite->insertRecording(info) || !fGraphite->submit(skgpu::graphite::SyncToCpu::kNo)) {
        LOGE("partial submit failed");
        this->failGpu(nullptr);
        return;
    }
    this->noteGraphics(this->graphicsMemory());
    const bool full = this->crowded();
    this->waitGpu(settle || full ? 0 : kStepsAhead);
    if (relieve || full) {
        fRecorder->performDeferredCleanup(std::chrono::milliseconds(0));
        fGraphite->performDeferredCleanup(std::chrono::milliseconds(0));
    }
}

void EngineImpl::syncPipelines() {
    if (fGpuFailed || PipelineDir().empty()) return;
    if (fGraphite) fGraphite->syncPipelineData(kMaxPipelineBytes);
    else if (fGanesh) fGanesh->storeVkPipelineCacheData(kMaxPipelineBytes);
}

void EngineImpl::trim() {
    gpu3d::Trim();
    fTrails.clear();
    fEffects.forgetHeld(true);
    ClearBrushImages();
    fUploads.clear();
    for (auto& [key, video] : fVideoFrames) {
        video.flows.clear();
        video.motions.clear();
    }
    for (auto& [key, mosh] : fMosh) mosh.marks.clear();
    while (!fImported.empty()) this->forgetImported(fImported.begin()->first);
    this->syncPipelines();
    if (fGanesh && !fGpuFailed) {
        fGanesh->freeGpuResources();
        return;
    }
    if (!fGraphite || fGpuFailed) return;
    this->syncGpu();
    if (fRecorder) fRecorder->freeGpuResources();
    fGraphite->freeGpuResources();
}

bool EngineImpl::layerQuad(int64_t layerId, double timeMs, float xy[8]) {
    const SceneScope scope(fScene);
    SetCameraView(fCameraView);
    SetSpaceView(fSpaceView);
    const Layer* layer = fScene.layer(layerId);
    if (!layer || !layer->activeAt(timeMs)) { SetSpaceView({}); return false; }
    SkPoint corners[4];
    LayerEffects fx;
    fx.turn = [this](const Layer& l, double t, SkPoint* c) { return fEffects.turnCorners(l, t, c); };
    if (!SelectionQuad(fScene, *layer, timeMs, corners, &fx)) { SetSpaceView({}); return false; }
    SetSpaceView({});
    for (int i = 0; i < 4; i++) {
        xy[2 * i] = corners[i].fX;
        xy[2 * i + 1] = corners[i].fY;
    }
    return true;
}

bool EngineImpl::propertyNumbers(int64_t layerId, int effect, const std::string& name, double timeMs, float values[3]) {
    const SceneScope scope(fScene);
    const Layer* layer = fScene.layer(layerId);
    return layer && PropertyNumbers(*layer, effect, name, timeMs, values);
}

bool EngineImpl::layerMatrix(int64_t layerId, double timeMs, float m[18]) {
    const SceneScope scope(fScene);
    SetCameraView(fCameraView);
    SetSpaceView(fSpaceView);
    const Layer* layer = fScene.layer(layerId);
    if (!layer) { SetSpaceView({}); return false; }
    WorldMatrix(fScene, *layer, timeMs).get9(m);
    PlaneMatrix(fScene.layers, *layer, fScene.width, fScene.height, timeMs, fScene.depthOrder).get9(m + 9);
    SetSpaceView({});
    return true;
}

bool EngineImpl::layerBounds(int64_t layerId, double timeMs, float ltrb[4]) {
    const SceneScope scope(fScene);
    SetCameraView(fCameraView);
    SetSpaceView(fSpaceView);
    const Layer* layer = fScene.layer(layerId);
    if (!layer) { SetSpaceView({}); return false; }
    const SkRect bounds = SeenBounds(fScene, *layer, timeMs);
    SetSpaceView({});
    ltrb[0] = bounds.left(); ltrb[1] = bounds.top();
    ltrb[2] = bounds.right(); ltrb[3] = bounds.bottom();
    return !bounds.isEmpty();
}

std::vector<float> EngineImpl::modelJoints(int64_t layerId, double timeMs) {
    const SceneScope scope(fScene);
    SetCameraView(fCameraView);
    SetSpaceView(fSpaceView);
    const Layer* layer = fScene.layer(layerId);
    auto out = layer && layer->kind == "model" ? ModelJoints(fScene.layers, *layer, fScene.width, fScene.height, timeMs, fScene.depthOrder) : std::vector<float>{};
    SetSpaceView({});
    return out;
}

int64_t EngineImpl::hitTest(float x, float y, double timeMs) {
    const SceneScope scope(fScene);
    SetCameraView(fCameraView);
    SetSpaceView(fSpaceView);
    const int64_t hit = TopLayerAt(fScene, timeMs, x, y, this->masks());
    SetSpaceView({});
    return hit;
}

static Layer* FindMutableLayer(std::vector<Layer>& layers, int64_t id) {
    for (Layer& l : layers) {
        if (l.id == id) return &l;
        if (l.children) {
            if (Layer* found = FindMutableLayer(*l.children, id)) return found;
        }
    }
    return nullptr;
}

std::vector<float> EngineImpl::textGlyphs(int64_t layerId, double timeMs) {
    const SceneScope scope(fScene);
    const Layer* layer = FindMutableLayer(fScene.layers, layerId);
    return layer && layer->text ? TextGlyphBoxes(*layer, layer->localTime(timeMs), fScene.fps) : std::vector<float>{};
}

bool EngineImpl::setTextGlyphs(int64_t layerId, const std::vector<float>& values) {
    Layer* layer = FindMutableLayer(fScene.layers, layerId);
    if (!layer) return false;
    layer->textGlyphs = values;
    fShown.forget();
    return true;
}

bool EngineImpl::layerOutline(int64_t layerId, double timeMs, std::string* svg) {
    const SceneScope scope(fScene);
    const Layer* layer = fScene.layer(layerId);
    if (!layer) return false;
    const SkPath path = layer->text ? TextGlyphPath(*layer, layer->localTime(timeMs), fScene.fps) : ShapePath(*layer, layer->localTime(timeMs));
    if (path.isEmpty()) return false;
    *svg = OutlineSvg(path);
    return true;
}

bool EngineImpl::still(double timeMs, int width, int height, std::vector<uint8_t>* rgba) {
    if (fScene.width <= 0) return false;
    SetCameraView(true);
    SetSpaceView({});
    return this->offscreen(width, height, false, [&](SkCanvas* canvas) {
        canvas->scale((float)width / fScene.width, (float)height / fScene.height);
        const LayerEffects fx = this->layerEffects(timeMs);
        DrawScene(canvas, fScene, timeMs, this->pictures(), &fx);
    }, rgba);
}

bool EngineImpl::previewStill(double timeMs, int width, int height, bool accurateBlur, std::vector<uint8_t>* rgba) {
    if (fScene.width <= 0) return false;
    SetCameraView(true);
    SetSpaceView({});
    const bool made = this->offscreen(width, height, false, [&](SkCanvas* canvas) {
        canvas->scale((float)width / fScene.width, (float)height / fScene.height);
        const LayerEffects fx = this->layerEffects(timeMs);
        SetFastShutterBlur(!accurateBlur);
        DrawScene(canvas, fScene, timeMs, this->pictures(), &fx);
        SetFastShutterBlur(false);
    }, rgba);
    SetFastShutterBlur(false);
    return made;
}

bool EngineImpl::shapeIcon(const std::string& xml, int size, uint32_t color, std::vector<uint8_t>* rgba) {
    Scene scene;
    std::string error;
    if (!ParseScene(xml, &scene, &error) || scene.layers.empty()) return false;
    scene.layers.front().effects.clear();
    const Layer& layer = scene.layers.front();
    SkRect content;
    if (ContentIconBounds(layer, &content)) {
        if (content.isEmpty()) return false;
        return this->offscreen(size, size, true, [&](SkCanvas* canvas) {
            const float scale = size * 0.9f / std::max(content.width(), content.height());
            canvas->translate(size / 2.0f, size / 2.0f);
            canvas->scale(scale, scale);
            canvas->translate(-content.centerX(), -content.centerY());
            DrawContentIcon(canvas, layer, this->pictures());
        }, rgba);
    }
    const SkPath path = ShapePath(layer, 0);
    const SkPath stroke = StrokePath(layer, path, 0);
    SkMatrix orientation = SkMatrix::I();
    if (layer.fillType == "media") {
        auto info = scene.mediaOrientation.find(layer.mediaUri);
        if (info != scene.mediaOrientation.end()) orientation.setRotate(info->second);
    }
    SkRect bounds = layer.fillType == "none" ? stroke.getBounds() : path.getBounds();
    if (layer.fillType != "none" && !stroke.isEmpty()) bounds.join(stroke.getBounds());
    bounds = orientation.mapRect(bounds);
    if (bounds.isEmpty()) return false;
    return this->offscreen(size, size, true, [&](SkCanvas* canvas) {
        const float scale = size * 0.9f / std::max(bounds.width(), bounds.height());
        canvas->translate(size / 2.0f, size / 2.0f);
        canvas->scale(scale, scale);
        canvas->translate(-bounds.centerX(), -bounds.centerY());
        canvas->concat(orientation);
        SkPaint paint;
        paint.setAntiAlias(true);
        paint.setColor(color);
        if (layer.fillType == "media" && !this->picture(layer.mediaUri, layer.id)) return;
        if (layer.fillType == "media") DrawMedia(canvas, layer, path, 1, this->pictures());
        else if (layer.text && layer.fillType != "none") DrawText(canvas, layer, 0, paint);
        else if (layer.fillType != "none") canvas->drawPath(path, paint);
        canvas->drawPath(stroke, paint);
    }, rgba);
}

bool EngineImpl::offscreen(int width, int height, bool premultiplied,
                           const std::function<void(SkCanvas*)>& paint, std::vector<uint8_t>* rgba) {
    if (fGpuFailed || width <= 0 || height <= 0) return false;
    if (fGraphite) this->deleteDeadTextures();
    const SkImageInfo info = SkImageInfo::Make(width, height, kRGBA_8888_SkColorType, kPremul_SkAlphaType,
                                               SkColorSpace::MakeSRGB());
    const SkImageInfo out = premultiplied ? info : info.makeAlphaType(kUnpremul_SkAlphaType);
    sk_sp<SkSurface> surface = fGraphite ? SkSurfaces::RenderTarget(fRecorder.get(), info)
                                         : SkSurfaces::RenderTarget(fGanesh.get(), skgpu::Budgeted::kNo, info);
    if (!surface) return false;
    SkCanvas* canvas = surface->getCanvas();
    canvas->clear(SK_ColorTRANSPARENT);
    const std::function<void()> flush = [this] { this->flushPartial(); };
    SetLayerBreak(&flush);
    paint(canvas);
    SetLayerBreak(nullptr);
    return this->readSurface(surface.get(), out, true, rgba);
}

bool EngineImpl::grab(int width, int height, const std::function<void(SkCanvas*)>& paint, std::vector<uint8_t>* rgba) {
    if (fGpuFailed || fNoGrab || width <= 0 || height <= 0) return false;
    const SkImageInfo info = SkImageInfo::Make(width, height, kRGBA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
    sk_sp<SkSurface> surface = fGraphite ? SkSurfaces::RenderTarget(fRecorder.get(), info)
                                         : SkSurfaces::RenderTarget(fGanesh.get(), skgpu::Budgeted::kNo, info);
    if (!surface) return false;
    surface->getCanvas()->clear(SK_ColorTRANSPARENT);
    paint(surface->getCanvas());
    return this->readSurface(surface.get(), info.makeAlphaType(kUnpremul_SkAlphaType), false, rgba);
}

bool EngineImpl::grabPremul(int width, int height, const std::function<void(SkCanvas*)>& paint, std::vector<uint8_t>* rgba) {
    if (fGpuFailed || fNoGrab || width <= 0 || height <= 0) return false;
    const SkImageInfo info = SkImageInfo::Make(width, height, kRGBA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
    sk_sp<SkSurface> surface = fGraphite ? SkSurfaces::RenderTarget(fRecorder.get(), info)
                                         : SkSurfaces::RenderTarget(fGanesh.get(), skgpu::Budgeted::kYes, info);
    if (!surface) return false;
    surface->getCanvas()->clear(SK_ColorTRANSPARENT);
    paint(surface->getCanvas());
    return this->readSurface(surface.get(), info, false, rgba);
}

bool EngineImpl::readSurface(SkSurface* surface, const SkImageInfo& out, bool tidy, std::vector<uint8_t>* rgba) {
    if (fGpuFailed) return false;
    const int width = out.width(), height = out.height();
    const size_t bytes = (size_t)width * height * 4;
    void* probe = std::malloc(bytes);
    if (!probe) return false;
    std::free(probe);
    rgba->resize(bytes);
    if (fGanesh) return surface->readPixels(out, rgba->data(), (size_t)width * 4, 0, 0);

    auto recording = fRecorder->snap();
    auto status = fGraphite->insertRecording({recording.get()});
    if (!status) {
        LOGE("offscreen insertRecording failed: %s", status.message().c_str());
        recording.reset();
        this->failGpu(nullptr);
        return false;
    }
    struct Read {
        std::vector<uint8_t>* rgba;
        int width, height;
        bool done = false, ok = false;
    };
    auto read = std::make_shared<Read>(Read{rgba, width, height});
    fGraphite->asyncRescaleAndReadPixels(
            surface, out, SkIRect::MakeWH(width, height), SkImage::RescaleGamma::kSrc,
            SkImage::RescaleMode::kNearest,
            [](void* context, std::unique_ptr<const SkImage::AsyncReadResult> result) {
                std::unique_ptr<std::shared_ptr<Read>> holder(static_cast<std::shared_ptr<Read>*>(context));
                Read* r = holder->get();
                r->done = true;
                if (!result || !r->rgba || result->count() < 1 || !result->data(0)) return;
                const auto* src = static_cast<const uint8_t*>(result->data(0));
                for (int y = 0; y < r->height; y++) {
                    memcpy(r->rgba->data() + (size_t)y * r->width * 4, src + y * result->rowBytes(0), (size_t)r->width * 4);
                }
                r->ok = true;
            },
            new std::shared_ptr<Read>(read));
    if (!fGraphite->submit(skgpu::graphite::SyncToCpu::kYes)) {
        LOGE("offscreen submit failed");
        read->rgba = nullptr;
        recording.reset();
        this->failGpu(nullptr);
        return false;
    }
    if (tidy) this->deleteDeadTextures();
    fGraphite->checkAsyncWorkCompletion();
    read->rgba = nullptr;
    return read->done && read->ok;
}

int EngineImpl::failGpu(Target* target) {
    fGpuFailed = true;
    if (fDevice) vkDeviceWaitIdle(fDevice);
    if (target && target->swapchain) {
        target->surfaces.clear();
        vkDestroySwapchainKHR(fDevice, target->swapchain, nullptr);
        target->swapchain = VK_NULL_HANDLE;
    }
    return -1000;
}

int EngineImpl::frame(Target* target, int64_t presentTimeNs, bool sync,
                      const std::function<void(SkCanvas*)>& paint, double timeMs) {
    if (fGpuFailed || !target || std::none_of(fTargets.begin(), fTargets.end(),
            [&](const auto& t) { return t.get() == target; }) || (this->gl() ? target->eglSurface == EGL_NO_SURFACE : !target->swapchain)) return -1000;
    if (presentTimeNs > 0 && !(this->gl() ? fPresentationTime != nullptr : fDisplayTiming)) {
        LOGE("encoder timestamps require VK_GOOGLE_display_timing or eglPresentationTimeANDROID");
        return -1000;
    }
    fExporting = presentTimeNs > 0;
    this->watchMemory();
    if (this->gl()) return this->glFrame(target, presentTimeNs, sync, paint);
    if (fGraphite) this->deleteDeadTextures();

    VkSemaphore acquired = VK_NULL_HANDLE;
    VkResult r = VK_SUCCESS;
    if (fBackend == Backend::kGraphite && !fSpareSemaphores.empty()) {
        acquired = fSpareSemaphores.back();
        fSpareSemaphores.pop_back();
    } else {
        VkSemaphoreCreateInfo semInfo = {VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
        r = vkCreateSemaphore(fDevice, &semInfo, nullptr, &acquired);
        if (r != VK_SUCCESS) return r;
    }
    uint32_t index = 0;
    r = vkAcquireNextImageKHR(fDevice, target->swapchain, target->encoder ? kEncoderWaitNs : UINT64_MAX, acquired, VK_NULL_HANDLE, &index);
    if (r != VK_SUCCESS && r != VK_SUBOPTIMAL_KHR) {
        vkDestroySemaphore(fDevice, acquired, nullptr);
        LOGE("vkAcquireNextImageKHR failed (%d)", r);
        if (r != VK_ERROR_OUT_OF_DATE_KHR && r != VK_ERROR_SURFACE_LOST_KHR && r != VK_TIMEOUT && r != VK_NOT_READY) this->failGpu(target);
        return r;
    }

    SkSurface* surface = target->surfaces[index].get();
    VkSemaphore renderDone = target->renderDone[index];
    auto presentState = skgpu::MutableTextureStates::MakeVulkan(VK_IMAGE_LAYOUT_PRESENT_SRC_KHR, fQueueFamily);

    if (fBackend == Backend::kGraphite) {
        {
            SkAutoCanvasRestore restore(surface->getCanvas(), true);
            const bool hasParticular = std::any_of(fScene.layers.begin(), fScene.layers.end(), [&](const Layer& l) {
                return l.activeAt(timeMs) && std::any_of(l.effects.begin(), l.effects.end(), [](const LayerEffect& e) {
                    return !e.hidden && ParticularEffect(e.id);
                });
            });
            const bool has3dLayer = std::any_of(fScene.layers.begin(), fScene.layers.end(), [&](const Layer& l) {
                return l.activeAt(timeMs) && (l.kind == "camera" || l.kind == "model" || l.force3d);
            });
            const bool grabbing = fEffects.grabs(fScene.layers, timeMs) ||
                                  (gpu3d::IsEnabled() && (fSpaceView.enabled || hasParticular || (fScene.depthOrder && has3dLayer)));
            const int split = target->encoder || grabbing || fAccurateBlur ? 0 : this->previewSplit(timeMs);
            const bool needsBreak = target->encoder && std::any_of(fScene.layers.begin(), fScene.layers.end(), [&](const Layer& l) {
                return l.activeAt(timeMs) && (l.kind == "embedScene" || fEffects.active(l));
            });
            sk_sp<SkSurface> layer = needsBreak || grabbing || fAccurateBlur || split ? SkSurfaces::RenderTarget(fRecorder.get(), surface->imageInfo()) : nullptr;
            if (layer) {
                layer->getCanvas()->clear(SK_ColorTRANSPARENT);
                int pulses = 0;
                const std::function<void()> flush = [this, split, &pulses] { if (!split || ++pulses % split == 0) this->flushPartial(); };
                SetLayerBreak(&flush);
                paint(layer->getCanvas());
                SetLayerBreak(nullptr);
                SkPaint copy;
                copy.setBlendMode(SkBlendMode::kSrc);
                surface->getCanvas()->drawImage(SkSurfaces::AsImage(layer), 0, 0, SkSamplingOptions(), &copy);
            } else {
                fNoGrab = grabbing;
                paint(surface->getCanvas());
                fNoGrab = false;
            }
        }
        if (fGpuFailed) return this->failGpu(target);
        std::unique_ptr<skgpu::graphite::Recording> recording = fRecorder->snap();
        auto waitSem = skgpu::graphite::BackendSemaphores::MakeVulkan(acquired);
        auto signalSem = skgpu::graphite::BackendSemaphores::MakeVulkan(renderDone);
        struct Finish {
            EngineImpl* engine;
            VkDevice device;
            VkSemaphore semaphore;
        };
        skgpu::graphite::InsertRecordingInfo info;
        info.fRecording = recording.get();
        info.fTargetSurface = surface;
        info.fTargetTextureState = &presentState;
        info.fNumWaitSemaphores = 1;
        info.fWaitSemaphores = &waitSem;
        info.fNumSignalSemaphores = 1;
        info.fSignalSemaphores = &signalSem;
        info.fFinishedContext = new Finish{this, fDevice, acquired};
        info.fFinishedProc = [](skgpu::graphite::GpuFinishedContext context, skgpu::CallbackResult result) {
            auto* finish = static_cast<Finish*>(context);
            if (result == skgpu::CallbackResult::kSuccess) finish->engine->fSpareSemaphores.push_back(finish->semaphore);
            else finish->engine->fFailedSemaphores.push_back(finish->semaphore);
            delete finish;
        };
        auto status = fGraphite->insertRecording(info);
        if (!status) {
            LOGE("insertRecording failed: %s", status.message().c_str());
            recording.reset();
            return this->failGpu(target);
        }
        if (!fGraphite->submit(sync ? skgpu::graphite::SyncToCpu::kYes : skgpu::graphite::SyncToCpu::kNo)) {
            LOGE("Graphite submit failed");
            recording.reset();
            return this->failGpu(target);
        }
        fGraphite->checkAsyncWorkCompletion();
        if (!target->encoder) this->steerSplit();
    } else {
        GrBackendSemaphore waitSem = GrBackendSemaphores::MakeVk(acquired);
        surface->wait(1, &waitSem);
        {
            SkAutoCanvasRestore restore(surface->getCanvas(), true);
            paint(surface->getCanvas());
        }
        GrBackendSemaphore signalSem = GrBackendSemaphores::MakeVk(renderDone);
        GrFlushInfo info;
        info.fNumSemaphores = 1;
        info.fSignalSemaphores = &signalSem;
        if (fGanesh->flush(surface, info, &presentState) != GrSemaphoresSubmitted::kYes) {
            LOGE("Ganesh flush did not submit the present semaphore");
            return this->failGpu(target);
        }
        if (!fGanesh->submit(sync ? GrSyncCpu::kYes : GrSyncCpu::kNo)) return this->failGpu(target);
    }

    VkPresentTimeGOOGLE time = {target->nextPresentId++, presentTimeNs > 0 ? (uint64_t)presentTimeNs : 0};
    VkPresentTimesInfoGOOGLE times = {VK_STRUCTURE_TYPE_PRESENT_TIMES_INFO_GOOGLE, nullptr, 1, &time};
    VkPresentInfoKHR present = {VK_STRUCTURE_TYPE_PRESENT_INFO_KHR};
    present.pNext = fDisplayTiming ? &times : nullptr;
    present.waitSemaphoreCount = 1;
    present.pWaitSemaphores = &renderDone;
    present.swapchainCount = 1;
    present.pSwapchains = &target->swapchain;
    present.pImageIndices = &index;
    r = vkQueuePresentKHR(fQueue, &present);
    if (r != VK_SUCCESS && r != VK_SUBOPTIMAL_KHR) {
        LOGE("vkQueuePresentKHR failed (%d)", r);
        if (r != VK_ERROR_OUT_OF_DATE_KHR && r != VK_ERROR_SURFACE_LOST_KHR) this->failGpu(target);
        return r;
    }
    if (presentTimeNs <= 0 && target->nextPresentId % 4 == 0) this->collectTimings(target);
    return 0;
}

int EngineImpl::glFrame(Target* target, int64_t presentTimeNs, bool sync, const std::function<void(SkCanvas*)>& paint) {
    if (!eglMakeCurrent(fDisplay, target->eglSurface, target->eglSurface, fContext)) {
        LOGE("eglMakeCurrent on the window failed (0x%x)", eglGetError());
        eglMakeCurrent(fDisplay, fPbuffer, fPbuffer, fContext);
        return -2;
    }
    eglQuerySurface(fDisplay, target->eglSurface, EGL_WIDTH, &target->width);
    eglQuerySurface(fDisplay, target->eglSurface, EGL_HEIGHT, &target->height);
    fGanesh->resetContext(kRenderTarget_GrGLBackendState);
    GrGLFramebufferInfo framebuffer;
    framebuffer.fFBOID = 0;
    framebuffer.fFormat = GL_RGBA8;
    SkSurfaceProps props(0, kUnknown_SkPixelGeometry);
    sk_sp<SkSurface> surface = SkSurfaces::WrapBackendRenderTarget(
            fGanesh.get(), GrBackendRenderTargets::MakeGL(target->width, target->height, 0, 8, framebuffer),
            kBottomLeft_GrSurfaceOrigin, kRGBA_8888_SkColorType, SkColorSpace::MakeSRGB(), &props);
    if (!surface) {
        LOGE("the OpenGL window surface cannot be wrapped");
        eglMakeCurrent(fDisplay, fPbuffer, fPbuffer, fContext);
        return this->failGpu(target);
    }
    {
        SkAutoCanvasRestore restore(surface->getCanvas(), true);
        const std::function<void()> flush = [this] { this->flushPartial(); };
        if (target->encoder) SetLayerBreak(&flush);
        paint(surface->getCanvas());
        SetLayerBreak(nullptr);
    }
    fGanesh->flushAndSubmit(surface.get(), sync ? GrSyncCpu::kYes : GrSyncCpu::kNo);
    if (const auto now = std::chrono::steady_clock::now(); !target->encoder && MemoryTight() && now - fMemoryRelief > std::chrono::milliseconds(500)) {
        fMemoryRelief = now;
        fGanesh->purgeUnlockedResources(GrPurgeResourceOptions::kScratchResourcesOnly);
    }
    surface.reset();
    if (presentTimeNs > 0) fPresentationTime(fDisplay, target->eglSurface, presentTimeNs);
    const bool swapped = eglSwapBuffers(fDisplay, target->eglSurface);
    const EGLint swapError = swapped ? EGL_SUCCESS : eglGetError();
    eglMakeCurrent(fDisplay, fPbuffer, fPbuffer, fContext);
    if (fGanesh->abandoned()) return this->failGpu(target);
    if (!swapped) {
        LOGE("eglSwapBuffers failed (0x%x)", swapError);
        return swapError == EGL_CONTEXT_LOST ? this->failGpu(target) : -2;
    }
    return 0;
}

void EngineImpl::collectTimings(Target* target) {
    if (!fDisplayTiming) return;
    uint32_t n = 0;
    fGetPastPresentationTiming(fDevice, target->swapchain, &n, nullptr);
    if (!n) return;
    if (target->timings.size() > 32768) target->timings.erase(target->timings.begin(), target->timings.begin() + 16384);
    size_t old = target->timings.size();
    target->timings.resize(old + n);
    fGetPastPresentationTiming(fDevice, target->swapchain, &n, target->timings.data() + old);
    target->timings.resize(old + n);
}

std::string EngineImpl::timing(Target* target) {
    if (fGpuFailed || !target || std::none_of(fTargets.begin(), fTargets.end(),
            [&](const auto& existing) { return existing.get() == target; }) ||
            (fDisplayTiming && !target->swapchain)) return "{}";
    this->collectTimings(target);
    VkRefreshCycleDurationGOOGLE refresh = {0};
    if (fDisplayTiming) fGetRefreshCycleDuration(fDevice, target->swapchain, &refresh);

    auto& v = target->timings;
    std::sort(v.begin(), v.end(), [](const auto& a, const auto& b) { return a.presentID < b.presentID; });
    const size_t skip = std::min<size_t>(120, v.size() / 5);
    std::vector<uint64_t> gaps;
    for (size_t i = skip + 1; i < v.size(); i++) {
        if (v[i].presentID != v[i - 1].presentID + 1) continue;
        gaps.push_back(v[i].actualPresentTime - v[i - 1].actualPresentTime);
    }
    std::sort(gaps.begin(), gaps.end());
    uint64_t sum = 0;
    int missed = 0;
    const uint64_t median = gaps.empty() ? 0 : gaps[gaps.size() / 2];
    for (uint64_t d : gaps) {
        sum += d;
        if (d > median * 3 / 2) missed++;
    }
    char buf[256];
    snprintf(buf, sizeof(buf),
             "{\"refreshNs\":%" PRIu64 ",\"reported\":%zu,\"samples\":%zu,\"meanNs\":%" PRIu64
             ",\"minNs\":%" PRIu64 ",\"maxNs\":%" PRIu64 ",\"missed\":%d}",
             (uint64_t)refresh.refreshDuration, v.size(), gaps.size(), gaps.empty() ? 0 : sum / gaps.size(),
             gaps.empty() ? 0 : gaps.front(), gaps.empty() ? 0 : gaps.back(), missed);
    v.clear();
    return buf;
}

}

void SetPipelineDir(const std::string& dir) {
    std::lock_guard<std::mutex> lock(gPipelineMutex);
    gPipelineDir = dir;
}

int MemoryState() { return gMemoryState.load(std::memory_order_relaxed); }
int GraphicsMegabytes() { return gGraphicsMegabytes.load(std::memory_order_relaxed); }

std::unique_ptr<Engine> Engine::Make(Backend backend, std::string* error) {
    auto engine = std::make_unique<EngineImpl>(backend);
    if (!engine->init(error)) return nullptr;
    return engine;
}

}
