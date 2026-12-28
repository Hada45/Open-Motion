#pragma once

#include <cstdint>
#include <memory>
#include <string>
#include <iosfwd>
#include <vector>

struct ANativeWindow;
struct AHardwareBuffer;

namespace am {

enum class Backend : int { kGraphite = 0, kGanesh = 1, kGaneshGL = 2 };

struct SnapGuide {
    bool vertical;
    float at;
    bool wide;
    bool operator==(const SnapGuide&) const = default;
};

struct PreviewOptions {
    bool pixels = false;
    int pixelDivisor = 1;
    float gridSpacing = 0;
    int solo = 0;
    std::vector<int64_t> ids;
    std::vector<SnapGuide> guides;
    float refPx = 0;
    int madeFor = 0;
    bool operator==(const PreviewOptions&) const = default;
};

constexpr int kSamePicture = 100;

struct Target;
struct VideoCopy;
void FinishVideoCopy(VideoCopy* copy);

struct FrameCrop {
    int left = 0, top = 0, right = 0, bottom = 0;
};

struct InterpolationParams {
    int divisor = 4, levels = 5, iterations = 6, warps = 1;
    float alpha = 0.15f;
    int fuse = 4;
    bool slow = false;
    bool operator==(const InterpolationParams&) const = default;
};

enum class SmoothMode { Off = 0, Blend = 1, Flow = 2, Ai = 3 };

struct SmoothRequest {
    int64_t before = 0, a = 0, b = 0, after = 0;
    float t = 0;
    SmoothMode mode = SmoothMode::Off;
    bool soft = false;
    float blur = 0;
    const void* pixels = nullptr;
    int width = 0, height = 0;
    size_t rowBytes = 0;
};

struct MoshParams {
    float intensity = 1, block = 16, decay = 0.05f, glitch = 0.1f, bloom = 0.3f, source = 0;
    InterpolationParams flow;
    bool operator==(const MoshParams&) const = default;
};

void SetPipelineDir(const std::string& dir);
int MemoryState();
int GraphicsMegabytes();

class Engine {
public:
    static std::unique_ptr<Engine> Make(Backend backend, std::string* error);
    virtual ~Engine() = default;

    virtual std::string info() const = 0;
    virtual bool failed() const = 0;

    virtual Target* attach(ANativeWindow* window, bool forEncoder) = 0;
    virtual void detach(Target* target) = 0;

    virtual std::string timing(Target* target) = 0;

    virtual bool setScene(const std::string& xml, std::string* error, bool keepHeld = false) = 0;
    virtual bool setScene(std::istream& source, std::string* error, bool keepHeld = false) = 0;

    virtual void setAudio(int64_t source, std::vector<uint8_t> data) = 0;
    virtual std::string loadEffect(const std::string& xml) = 0;

    virtual void forgetHeld() = 0;

    virtual int maxPictureSize() const = 0;
    virtual bool setPicture(const std::string& uri, int64_t layerId, AHardwareBuffer* buffer,
                            const void* pixels, int width, int height, size_t rowBytes, bool opaque, int colorStandard = 0, int colorRange = 0, const FrameCrop& crop = {},
                            VideoCopy** later = nullptr, bool* small = nullptr) = 0;
    virtual bool setVideoFrame(const std::string& uri, int64_t layerId, int64_t pts, AHardwareBuffer* buffer, int colorStandard = 0, int colorRange = 0, const FrameCrop& crop = {}) = 0;
    virtual bool interpolateVideo(const std::string& uri, int64_t layerId, const SmoothRequest& request, const InterpolationParams& params) = 0;
    virtual int moshStart(const std::string& uri, int64_t layerId, const std::vector<int64_t>& pts, const MoshParams& params) = 0;
    virtual bool moshFrame(const std::string& uri, int64_t layerId, int step, AHardwareBuffer* buffer, int colorStandard, int colorRange,
                           const FrameCrop& crop) = 0;
    virtual std::vector<int64_t> videoTrail(const std::string& uri, int64_t layerId, int64_t shown, const std::vector<int64_t>& tags, float step) = 0;
    virtual void setTrailBudget(int layerMb) = 0;
    virtual bool videoTrailFrame(const std::string& uri, int64_t layerId, int64_t tag, AHardwareBuffer* buffer, int colorStandard, int colorRange,
                                 const FrameCrop& crop) = 0;

    virtual int renderScene(Target* target, double timeMs, float scale, float dx, float dy,
                            uint32_t background, int64_t selectedId, int handles, const PreviewOptions& view) = 0;

    virtual void setCameraView(bool on) = 0;

    virtual void setSpaceView(bool on, float yaw, float pitch, float distance, float panX, float panY, float panZ) = 0;

    virtual void setAccurateBlur(bool on) = 0;
    virtual void setMoving(bool on) = 0;

    virtual int renderFrame(Target* target, double timeMs, uint32_t background, int64_t presentTimeNs) = 0;

    virtual int renderBuffer(AHardwareBuffer* buffer, double timeMs, uint32_t background) = 0;

    virtual void releaseBuffers() = 0;
    virtual void trim() = 0;

    virtual bool layerQuad(int64_t layerId, double timeMs, float xy[8]) = 0;

    virtual bool propertyNumbers(int64_t layerId, int effect, const std::string& name, double timeMs, float values[3]) = 0;

    virtual bool layerMatrix(int64_t layerId, double timeMs, float m[18]) = 0;

    virtual bool layerBounds(int64_t layerId, double timeMs, float ltrb[4]) = 0;

    virtual std::vector<float> modelJoints(int64_t layerId, double timeMs) = 0;

    virtual int64_t hitTest(float x, float y, double timeMs) = 0;

    virtual bool still(double timeMs, int width, int height, std::vector<uint8_t>* rgba) = 0;

    virtual bool previewStill(double timeMs, int width, int height, bool accurateBlur, std::vector<uint8_t>* rgba) = 0;

    virtual bool shapeIcon(const std::string& xml, int size, uint32_t color, std::vector<uint8_t>* rgba) = 0;

    virtual bool layerOutline(int64_t layerId, double timeMs, std::string* svg) = 0;

    virtual std::vector<float> textGlyphs(int64_t layerId, double timeMs) = 0;

    virtual bool setTextGlyphs(int64_t layerId, const std::vector<float>& values) = 0;
};

}
