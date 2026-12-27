#pragma once

#include "include/core/SkImageFilter.h"
#include "include/core/SkMatrix.h"
#include "include/core/SkRect.h"
#include "include/core/SkRefCnt.h"
#include <functional>

namespace am::light {

extern const char* const kId;

using Setting = std::function<float(const char*, int, float)>;

struct Space {
    SkMatrix placed;
    SkRect box, area, seen, plane = SkRect::MakeEmpty();
    float seconds = 0;
};

bool Flickers(const Setting& value);
sk_sp<SkImageFilter> Filter(const Setting& value, const Space& space, sk_sp<SkImageFilter> input);

}
