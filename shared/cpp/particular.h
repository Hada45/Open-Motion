#pragma once

#include "include/core/SkM44.h"
#include "include/core/SkPoint.h"
#include "include/core/SkRect.h"

#include <vector>

class SkCanvas;

namespace am {
struct Layer;
struct LayerEffect;
struct Scene;

namespace gpu3d {
struct Pass;
}

namespace particular {

enum ShapeKind {
    kCircle = 0,
    kSquare = 1,
    kRoundedSquare = 2,
    kTriangle = 3,
    kDiamond = 4,
    kStar = 5,
    kRing = 6,
    kLine = 7,
};

struct Settings {
    float rate = 60.0f;
    float preRollMs = 1000.0f;
    float posX = 0.0f, posY = 0.0f, posZ = 0.0f;
    float emitterRotX = 0.0f, emitterRotY = 0.0f, emitterRotZ = 0.0f;
    float emitterW = 0.0f, emitterH = 0.0f, emitterD = 0.0f;
    bool emitterSphere = false;

    float velocity = 320.0f, velocityRandom = 0.45f;
    float dirTilt = 0.0f, dirSpin = 0.0f, spread = 32.0f, outwards = 0.0f;

    float gravity = 260.0f, windX = 0.0f, windY = 0.0f, windZ = 0.0f;
    float drag = 0.0f, turbulence = 0.0f, turbSpeed = 1.0f;

    float lifeMs = 2000.0f, lifeRandom = 0.30f;
    float size = 26.0f, sizeRandom = 0.40f, sizeEnd = 0.20f;
    float opacity = 1.0f, fadeIn = 0.08f, fadeOut = 0.45f;
    float feather = 1.0f, glowRadius = 0.0f, glowIntensity = 0.0f;
    float stretch = 0.0f;
    float colorStart[3] = {1.0f, 1.0f, 1.0f};
    float colorEnd[3] = {1.0f, 1.0f, 1.0f};
    float colorRandom = 0.0f;

    int shape = kCircle;
    float shapeAspect = 1.0f, shapeRoundness = 0.25f;
    float starPoints = 5.0f, starInner = 0.45f;
    float ringThickness = 0.18f, lineThickness = 0.18f;
    float particleRotation = 0.0f, rotationRandom = 0.0f, rotationSpeed = 0.0f;

    bool addMode = true;
    bool showSource = false;
    float seed = 0.0f;
};

Settings ReadSettings(const LayerEffect& e, float t);
bool ShowSource(const LayerEffect& e, float t);
void Draw(SkCanvas* canvas, const Scene* scene, const std::vector<Layer>& siblings,
          const Layer& layer, const LayerEffect& e, double timeMs, float t,
          const SkRect& localBounds, float alpha);
void CollectGpu3d(const Scene* scene, const std::vector<Layer>& siblings,
                  const Layer& layer, const LayerEffect& e, double timeMs, float t,
                  const SkRect& localBounds, float alpha, const SkRect& clipBounds,
                  gpu3d::Pass* outPass, bool depthMix = true, float layerDepth = 0.0f, int order = 0);

}
}
