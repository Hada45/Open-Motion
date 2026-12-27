#pragma once

#include "include/core/SkMatrix.h"
#include "include/core/SkPoint.h"
#include "include/core/SkRect.h"
#include "include/core/SkRefCnt.h"
#include <cstdint>
#include <vector>

class SkCanvas;
class SkPicture;

namespace am { struct Layer; struct LayerEffect; }

namespace am::bones {

extern const char* const kId;
constexpr int kMaxJoints = 32;
constexpr int kMaskCell = 4;

struct Bone {
    SkPoint from, to, at;
    float angle = 0, stretch = 1;
    int order = 0;
    float span = 0;
    bool anchor = false;
};

struct Grid {
    int across = 1, down = 1;
    float cell = 1;
};

bool Swings(const LayerEffect& effect, float t);
std::vector<Bone> Pose(const LayerEffect& effect, const Layer& layer, const std::vector<Layer>& layers, const Layer& placed, double timeMs);
bool Moved(const std::vector<Bone>& bones);
Grid GridFor(const SkRect& area, int detail);
void Draw(SkCanvas* canvas, const std::vector<Bone>& bones, const SkMatrix& placed, const SkRect& area, const Grid& grid,
          const std::vector<uint8_t>& mask, float softness, float reach, const sk_sp<SkPicture>& picture);

}
