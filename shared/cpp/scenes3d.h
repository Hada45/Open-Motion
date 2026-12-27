#pragma once

#include "include/core/SkM44.h"
#include "include/core/SkMatrix.h"
#include "include/core/SkRect.h"
#include <functional>
#include <string>

class SkCanvas;

namespace am::scenes3d {

using Setting = std::function<float(const char*, int, float)>;
using Painter = std::function<void(SkCanvas*)>;

struct Stage {
    SkMatrix placed;
    SkRect box;
    SkM44 turn;
    float pixel = 1;
};

struct Pages {
    int count = 1;
    bool same = true;
    std::function<SkRect(int)> box;
    std::function<void(SkCanvas*, int)> draw;
};

bool IsEffect(const std::string& id);
bool TurnsPages(const std::string& id);
void Draw(SkCanvas* canvas, SkCanvas* device, const std::string& id, const Setting& value, const Stage& stage, const Pages& pages);

}
