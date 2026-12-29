#pragma once

#include "include/core/SkColor.h"
#include "include/core/SkImage.h"
#include "include/core/SkM44.h"
#include "include/core/SkRect.h"

#include <cstdint>
#include <vector>

class SkCanvas;

namespace am::gpu3d {

struct Camera {
    SkM44 eye = SkM44();
    float focal = 1.0f;
    float orthoDepth = 1.0f;
    int width = 0, height = 0;
    bool orthographic = false;
};

struct Plane {
    SkV3 corners[4];  // TL, TR, BR, BL in world space
    float opacity = 1.0f;
    float centerDepth = 0.0f;
    int blend = 0;       // 0 = Normal, 1 = Add fast, 2 = Screen fast, 3..26 = shader blend modes matching styles.cpp kShaderModes
    int blendFlags = 0;  // bit 0 = premul, bit 1 = below, bit 2 = straightDodge, bit 3 = straightBurn
    float blendAgain = 1.0f;
    bool depthMix = true;
    int order = 0;
    int texW = 0, texH = 0;
    uint64_t cacheKey = 0;
    sk_sp<SkImage> glImage;       // zero-copy Ganesh GL texture source (Android GL)
    std::vector<uint8_t> pixels;  // premul RGBA8 source for offscreen GL (Vulkan/Windows/Raster)
};

struct Particle {
    float sx = 0, sy = 0, ez = 0;
    float radiusX = 0, radiusY = 0;
    float angle = 0;
    SkColor color = 0;
};

struct ParticleBatch {
    sk_sp<SkImage> sprite;
    std::vector<Particle> particles;
    float scaleMul = 1.0f;
    float alphaMul = 1.0f;
    bool addMode = true;
    bool depthMix = true;
    float layerDepth = 0.0f;
    int order = 0;
};

struct Pass {
    Camera camera;
    bool depthOrdered = true;
    std::vector<Plane> planes;
    std::vector<ParticleBatch> particles;
};

bool IsEnabled();
void SetEnabled(bool on);
bool Available(SkCanvas* canvas);
bool WantsDirectGl(SkCanvas* canvas);
int MaxTextureSize(SkCanvas* canvas);
uint64_t SceneVersion();
void InvalidateCache();
void Trim();
bool HasCachedPlane(SkCanvas* canvas, uint64_t key);
bool Render(SkCanvas* canvas, const Pass& pass);

}  // namespace am::gpu3d
