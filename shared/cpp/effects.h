#pragma once

#include "scene.h"
#include "include/core/SkMatrix.h"
#include "include/core/SkRect.h"
#include "include/effects/SkRuntimeEffect.h"
#include <array>
#include <cstdint>
#include <functional>
#include <map>
#include <memory>
#include <mutex>
#include <string>
#include <tuple>
#include <unordered_map>
#include <vector>

class SkImage;
class SkImageFilter;

namespace am {

struct Palette;

using Grab = std::function<bool(int, int, const std::function<void(SkCanvas*)>&, std::vector<uint8_t>*)>;
using Upload = std::function<sk_sp<SkImage>(const sk_sp<SkImage>&)>;

void SetEffectPicture(const std::string& name, const void* png, size_t size);

class EffectRuntime {
public:
    std::string load(const std::string& xml);
    void setAudio(int64_t source, std::vector<uint8_t> data);
    void audioTime(double ms);
    ~EffectRuntime();
    bool active(const Layer& layer) const;
    bool lifted(const Layer& layer) const;
    bool spills(const Layer& layer, double timeMs) const;
    bool wraps(const Layer& layer) const;
    bool behind(const Layer& layer) const;
    int glow(const Layer& layer, double timeMs) const;
    float reach(const Layer& layer, double timeMs) const;
    float overhang(const Layer& layer, double timeMs) const;
    bool steady(const Layer& layer, float from, float to) const;
    bool clocked(const Layer& layer, float t) const;
    bool grabs(const std::vector<Layer>& layers, double timeMs) const;
    int heavy(const std::vector<Layer>& layers, double timeMs, int enough) const;
    bool turnCorners(const Layer& layer, double timeMs, SkPoint corners[4]) const;
    bool draw(SkCanvas* canvas, const Scene& scene, const Layer& layer, double timeMs, const SkRect& area, const SkMatrix& placed,
              const std::function<void(SkCanvas*)>& source, const std::function<void(SkCanvas*)>& below, const Grab& grab = nullptr,
              const Upload& upload = nullptr, float sourceInset = 0, const std::function<void(SkCanvas*)>& over = nullptr) const;
    void forgetHeld(bool caches = false);

private:
    struct Held {
        double at = 0;
        SkMatrix matrix;
        SkIRect taken = SkIRect::MakeEmpty(), subset = SkIRect::MakeEmpty();
        sk_sp<SkImage> image;
    };
    struct Pass {
        std::string target, blur, when;
        sk_sp<SkRuntimeEffect> shader;
        float above = 0;
        int downsample = 1;
    };
    struct Definition {
        sk_sp<SkRuntimeEffect> shader;
        sk_sp<SkRuntimeEffect> sides;
        sk_sp<SkRuntimeEffect> colorFilter;
        bool ownColor = false;
        std::vector<Pass> passes;
        mutable std::map<std::string, sk_sp<SkImage>> images;
        std::string repeat, when;
        float above = 0;
        bool blurred = false;
        bool brightPass = false;
        bool plainBlur = false;
        bool wide = false;
        bool backdrop = false;
        bool below = false;
        bool extent = false;
        bool pointwise = false;
        bool shrinks = false;
        bool audio = false;
        bool timed = false;
        bool palette = false;
        bool matrix = false;
        bool glyphs = false;
        std::map<std::string, Anim> defaults;
        std::map<std::string, std::string> texts;
    };
    const Definition* find(const std::string& id) const;
    int liftAt(const Layer& layer) const;
    bool needs(const Layer& layer, bool Definition::*input) const;
    int method(const LayerEffect& e, const Definition* d, float t) const;
    std::shared_ptr<const Palette> palette(const LayerEffect& e, const Definition* d, float t) const;
    int diffusing(const Layer& layer, int lift, float t) const;
    sk_sp<SkImageFilter> chain(const Scene& scene, const Layer& layer, double timeMs, const SkRect& area, const SkRect& seen,
                               const SkRect& drawn, const SkMatrix& placed, sk_sp<SkImageFilter> content, sk_sp<SkImageFilter> below,
                               int before = -1, int from = -1, const SkRect* window = nullptr, float sourceInset = 0,
                               const std::vector<SkRect>* stepCrops = nullptr, const std::vector<float>* stepRadii = nullptr, float sourceScale = 1) const;
    sk_sp<SkImageFilter> staged(const Definition& d, const LayerEffect& e, float t, sk_sp<SkImageFilter> f, float radius, const SkRect& bounds,
                                const std::function<void(SkRuntimeShaderBuilder&, float)>& fill) const;
    bool reaches(const Layer& layer) const;
    bool takes(const Layer& layer, const LayerEffect& e, float t, const SkRect& area, const SkMatrix& placed, const Scene& scene, SkRect* from, float* radius = nullptr,
               bool* spreads = nullptr) const;
    bool captures(const Layer& layer) const;
    sk_sp<SkImage> held(SkCanvas* canvas, const Scene& scene, const Layer& layer, double timeMs, const SkRect& bounds, SkIRect* taken,
                        SkIRect* subset, SkMatrix* fromDevice) const;
    std::array<float, 36> audioAt(const LayerEffect& effect, float t) const;
    std::unordered_map<std::string, std::vector<uint8_t>> fAudio;
    double fAudioTime = 0;
    std::function<float(const LayerEffect&, float, int)> fAudioRead;
    std::unordered_map<std::string, Definition> fDefinitions;
    mutable std::mutex fHeldLock;
    mutable std::map<std::tuple<int64_t, int, int>, Held> fHeld;
};

}
