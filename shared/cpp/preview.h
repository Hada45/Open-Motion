#pragma once
#include "scene.h"
#include "engine.h"
namespace am {
void RenderPreview(SkCanvas* canvas, int width, int height, const Scene& scene, double timeMs,
    float scale, float dx, float dy, uint32_t background, int64_t selectedId, int handles,
    const PreviewOptions& view, bool camera, const MediaPictures& pictures, const LayerEffects& effects);

struct PreviewShot {
    int64_t target = 0;
    int width = 0, height = 0;
    float scale = 1, dx = 0, dy = 0;
    uint32_t background = 0;
    int64_t selected = 0;
    int handles = 0;
    PreviewOptions view;
    bool camera = true;
    bool operator==(const PreviewShot&) const = default;
};

class ShownPreview {
public:
    void forget() { fKnown = false; }
    MediaPictures watch(MediaPictures pictures);
    void drawn(PreviewShot shot, double timeMs);
    bool still(const PreviewShot& shot, const Scene& scene, double timeMs, const MediaPictures& pictures, const LayerEffects& effects) const;

private:
    struct Used {
        std::string uri;
        int64_t layer;
        uint32_t picture;
    };
    bool fKnown = false;
    PreviewShot fShot;
    double fTimeMs = 0;
    std::vector<Used> fUsed;
};
}
