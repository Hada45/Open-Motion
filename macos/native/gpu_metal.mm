#include "gpu.h"
#include "include/gpu/ganesh/GrDirectContext.h"
#include "include/gpu/ganesh/GrContextOptions.h"
#include "include/gpu/ganesh/mtl/GrMtlBackendContext.h"
#include "include/gpu/ganesh/mtl/GrMtlBackendSurface.h"
#include "include/gpu/ganesh/GrBackendSurface.h"
#include "include/gpu/ganesh/mtl/GrMtlDirectContext.h"
#import <Metal/Metal.h>
#import <Foundation/Foundation.h>
#include <TargetConditionals.h>

struct MetalGpu : DesktopGpu {
    sk_sp<GrDirectContext> gpu;
    id<MTLCommandQueue> queue = nil;
    GrDirectContext* context() override { return gpu.get(); }
};

static id<MTLDevice> MemDevice;
size_t AmMetalAllocated() { return MemDevice ? (size_t)MemDevice.currentAllocatedSize : 0; }
std::unique_ptr<DesktopGpu> CreateDesktopGpu() {
    id<MTLDevice> device = MTLCreateSystemDefaultDevice();
    id<MTLCommandQueue> queue = [device newCommandQueue];
    if (!device || !queue) return nullptr;
    MemDevice = device;
    GrMtlBackendContext backend;
    backend.fDevice.retain((__bridge GrMTLHandle)device);
    backend.fQueue.retain((__bridge GrMTLHandle)queue);
    auto result = std::make_unique<MetalGpu>();
    result->queue = queue;
    result->name = device.name ? device.name.UTF8String : "";
    GrContextOptions options;
    options.fRuntimeProgramCacheSize = 64;
    result->gpu = GrDirectContexts::MakeMetal(backend, options);
#if TARGET_OS_IPHONE
    const uint64_t ram = [NSProcessInfo processInfo].physicalMemory;
    if (ram <= (4ULL << 30)) {
        result->budget = 384ULL << 20;
    } else if (ram <= (6ULL << 30)) {
        result->budget = 640ULL << 20;
    } else {
        result->budget = 2048ULL << 20;
    }
#endif
    return result;
}

#ifdef AM_IOS
#include "include/core/SkColorSpace.h"
#include "include/core/SkSurface.h"
#include "include/gpu/ganesh/mtl/SkSurfaceMetal.h"
#import <QuartzCore/CAMetalLayer.h>
#import <QuartzCore/CATransaction.h>
#include <atomic>
#include <chrono>

static std::atomic<double> PresentedMs{0};
static std::atomic<double> PresentedAt{0};
double AmPresentedMs() { return PresentedMs.load(); }

static double NowMs() { return std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now().time_since_epoch()).count(); }

bool AmPresentLayer(DesktopGpu& gpu, void* target, int width, int height, const std::function<void(SkSurface*)>& draw) {
    auto& metal = static_cast<MetalGpu&>(gpu);
    CAMetalLayer* layer = (__bridge CAMetalLayer*)target;
    if (layer.device != MemDevice) layer.device = MemDevice;
    if (layer.drawableSize.width != width || layer.drawableSize.height != height) {
        [CATransaction begin];
        [CATransaction setDisableActions:YES];
        layer.drawableSize = CGSizeMake(width, height);
        [CATransaction commit];
        [CATransaction flush];
    }
    id<CAMetalDrawable> drawable = [layer nextDrawable];
    if (!drawable) return false;
    const double started = NowMs();
    GrMtlTextureInfo info;
    info.fTexture.retain((__bridge GrMTLHandle)drawable.texture);
    auto backend = GrBackendTextures::MakeMtl((int)drawable.texture.width, (int)drawable.texture.height, skgpu::Mipmapped::kNo, info);
    auto surface = SkSurfaces::WrapBackendTexture(metal.gpu.get(), backend, kTopLeft_GrSurfaceOrigin, 1, kBGRA_8888_SkColorType, SkColorSpace::MakeSRGB(), nullptr);
    if (!surface) return false;
    draw(surface.get());
    metal.gpu->flush(surface.get());
    metal.gpu->submit(GrSyncCpu::kNo);
    id<MTLCommandBuffer> commands = [metal.queue commandBuffer];
    [commands presentDrawable:drawable];
    [commands addCompletedHandler:^(id<MTLCommandBuffer>) {
        const double now = NowMs();
        PresentedMs = now - std::max(started, PresentedAt.exchange(now));
    }];
    [commands commit];
    return true;
}
#endif
