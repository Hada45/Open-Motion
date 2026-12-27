#include "video.h"
#include "absent/media.h"
#include "include/core/SkCanvas.h"
#include "include/core/SkColorSpace.h"
#include "include/core/SkPaint.h"
#include "include/core/SkSurface.h"
#include "include/core/SkYUVAInfo.h"
#include "include/effects/SkRuntimeEffect.h"
#include "include/gpu/ganesh/GrBackendSurface.h"
#include "include/gpu/ganesh/GrDirectContext.h"
#include "include/gpu/ganesh/GrYUVABackendTextures.h"
#include "include/gpu/ganesh/SkImageGanesh.h"
#include "include/gpu/ganesh/SkSurfaceGanesh.h"
#include "include/gpu/ganesh/mtl/GrMtlBackendSurface.h"
#include "include/gpu/ganesh/mtl/GrMtlTypes.h"
#import <CoreVideo/CoreVideo.h>
#import <Foundation/Foundation.h>
#import <Metal/Metal.h>
#import <objc/runtime.h>

namespace {

id<MTLDevice> Device() {
    static const id<MTLDevice> device = MTLCreateSystemDefaultDevice();
    return device;
}

id<MTLTexture> Plane(CVPixelBufferRef pixels, size_t plane, MTLPixelFormat format) {
    static const char lent = 0;
    MTLTextureDescriptor* shape = [MTLTextureDescriptor texture2DDescriptorWithPixelFormat:format width:CVPixelBufferGetWidthOfPlane(pixels, plane)
                                                                                    height:CVPixelBufferGetHeightOfPlane(pixels, plane) mipmapped:NO];
    shape.usage = MTLTextureUsageShaderRead;
    id<MTLTexture> texture = [Device() newTextureWithDescriptor:shape iosurface:CVPixelBufferGetIOSurface(pixels) plane:plane];
    if (texture) objc_setAssociatedObject(texture, &lent, (__bridge id)pixels, OBJC_ASSOCIATION_RETAIN);
    return texture;
}

bool Hdr(const absent::Frame& f) { return f.color.transfer == 16 || f.color.transfer == 18; }

SkYUVColorSpace Space(const absent::Frame& f) {
    const bool full = f.color.full;
    const int matrix = f.color.matrix;
    const bool deep = f.bits > 8;
    if (matrix == 9 || matrix == 10 || (Hdr(f) && matrix != 1 && matrix != 5 && matrix != 6)) {
        if (deep) return full ? kBT2020_16bit_Full_SkYUVColorSpace : kBT2020_16bit_Limited_SkYUVColorSpace;
        return full ? kBT2020_8bit_Full_SkYUVColorSpace : kBT2020_8bit_Limited_SkYUVColorSpace;
    }
    if (matrix == 1 || (matrix == 2 && f.height >= 720)) return full ? kRec709_Full_SkYUVColorSpace : kRec709_Limited_SkYUVColorSpace;
    return full ? kJPEG_Full_SkYUVColorSpace : kRec601_Limited_SkYUVColorSpace;
}

sk_sp<SkImage> Direct(GrDirectContext* context, const absent::Frame& frame) {
    @autoreleasepool {
        auto pixels = static_cast<CVPixelBufferRef>(frame.native.get());
        if (!pixels || !context || context->backend() != GrBackendApi::kMetal || !Device() || !CVPixelBufferGetIOSurface(pixels) || CVPixelBufferGetPlaneCount(pixels) != 2) return nullptr;
        const bool deep = frame.bits > 8;
        const int width = (int)CVPixelBufferGetWidth(pixels), height = (int)CVPixelBufferGetHeight(pixels);
        const int chromaWidth = (int)CVPixelBufferGetWidthOfPlane(pixels, 1), chromaHeight = (int)CVPixelBufferGetHeightOfPlane(pixels, 1);
        SkYUVAInfo::Subsampling subsampling;
        if (chromaWidth == width && chromaHeight == height) subsampling = SkYUVAInfo::Subsampling::k444;
        else if (chromaWidth == (width + 1) / 2 && chromaHeight == height) subsampling = SkYUVAInfo::Subsampling::k422;
        else if (chromaWidth == (width + 1) / 2 && chromaHeight == (height + 1) / 2) subsampling = SkYUVAInfo::Subsampling::k420;
        else return nullptr;
        GrBackendTexture textures[SkYUVAInfo::kMaxPlanes];
        for (int i = 0; i < 2; ++i) {
            id<MTLTexture> plane = Plane(pixels, i, i == 0 ? (deep ? MTLPixelFormatR16Unorm : MTLPixelFormatR8Unorm) : (deep ? MTLPixelFormatRG16Unorm : MTLPixelFormatRG8Unorm));
            if (!plane) return nullptr;
            GrMtlTextureInfo info;
            info.fTexture.retain((__bridge GrMTLHandle)plane);
            textures[i] = GrBackendTextures::MakeMtl((int)plane.width, (int)plane.height, skgpu::Mipmapped::kNo, info);
        }
        const SkYUVAInfo yuva({width, height}, SkYUVAInfo::PlaneConfig::kY_UV, subsampling, Space(frame));
        const GrYUVABackendTextures planes(yuva, textures, kTopLeft_GrSurfaceOrigin);
        return SkImages::TextureFromYUVATextures(context, planes, SkColorSpace::MakeSRGB());
    }
}

sk_sp<SkImage> Toned(GrDirectContext* context, const absent::Frame& frame) {
    static const sk_sp<SkRuntimeEffect> effect = SkRuntimeEffect::MakeForShader(SkString(R"(
        uniform shader video;
        uniform int hlg;
        float3 fromHlg(float3 n) { return mix((exp((n - 0.55991073) / 0.17883277) + 0.28466892) / 12.0, n * n / 3.0, step(n, float3(0.5))); }
        float3 fromPq(float3 n) {
            float3 p = pow(n, float3(1.0 / 78.84375));
            return pow(max(p - 0.8359375, float3(0.0)) / (18.8515625 - 18.6875 * p), float3(1.0 / 0.1593017578125)) * (10000.0 / 203.0);
        }
        half4 main(float2 at) {
            float3 n = saturate(float3(video.eval(at).rgb));
            float3 c = hlg != 0 ? fromHlg(n) : fromPq(n);
            if (hlg != 0) c *= 4.926 * pow(max(dot(c, float3(0.2627, 0.678, 0.0593)), 1e-6), 0.2);
            c = float3(dot(c, float3(1.6605, -0.5876, -0.0728)), dot(c, float3(-0.1246, 1.1329, -0.0083)), dot(c, float3(-0.0182, -0.1006, 1.1187)));
            float peak = max(max(c.r, c.g), max(c.b, 1e-6));
            float over = peak - 0.8;
            float knee = over <= 0.0 ? peak : 0.8 + 0.2 * over / (over + 0.2);
            c = saturate(c * (knee / peak));
            return half4(half3(mix(1.055 * pow(c, float3(1.0 / 2.4)) - 0.055, 12.92 * c, step(c, float3(0.0031308)))), 1.0);
        }
    )")).effect;
    if (!effect || !context) return nullptr;
    const auto image = Direct(context, frame);
    if (!image) return nullptr;
    const auto surface = SkSurfaces::RenderTarget(context, skgpu::Budgeted::kYes, SkImageInfo::Make(image->dimensions(), kBGRA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB()));
    if (!surface) return nullptr;
    SkRuntimeShaderBuilder builder(effect);
    builder.child("video") = image->makeShader(SkTileMode::kClamp, SkTileMode::kClamp, SkSamplingOptions(SkFilterMode::kLinear));
    builder.uniform("hlg") = frame.color.transfer == 18 ? 1 : 0;
    SkPaint paint;
    paint.setBlendMode(SkBlendMode::kSrc);
    paint.setShader(builder.makeShader());
    surface->getCanvas()->drawPaint(paint);
    return surface->makeImageSnapshot();
}

bool Alpha(const absent::Frame& frame) {
    if (!frame.native) return false;
    CFTypeRef veil = CVBufferCopyAttachment(static_cast<CVPixelBufferRef>(frame.native.get()), CFSTR("absent.alpha"), nullptr);
    if (veil) CFRelease(veil);
    return veil != nullptr;
}

}

sk_sp<SkImage> FfampImage(GrDirectContext* context, const absent::Frame& frame) {
    const bool alpha = Alpha(frame);
    if (!alpha) if (auto image = Hdr(frame) ? Toned(context, frame) : Direct(context, frame)) return image;
    return FfampCopy(context, frame, alpha);
}
