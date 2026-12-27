#pragma once

#include "include/core/SkImage.h"

class GrDirectContext;
namespace absent { struct Frame; struct PlaneView; }

bool PlanesFit(const absent::Frame& frame);
sk_sp<SkImage> PlanesImage(GrDirectContext* context, const absent::Frame& frame);
int PlanesDifference(GrDirectContext* context, bool deep);
