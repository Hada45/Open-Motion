#pragma once

#include <memory>
#include <string>
#include "include/core/SkRefCnt.h"
class GrDirectContext;
struct DesktopGpu {
    virtual ~DesktopGpu() = default;
    virtual GrDirectContext* context() = 0;
    virtual void save(bool) {}
    std::string name;
    size_t budget = 0;
};
std::unique_ptr<DesktopGpu> CreateDesktopGpu();
std::unique_ptr<DesktopGpu> CreateVulkanGpu();
#ifdef AM_IOS
#include <functional>
class SkSurface;
bool AmPresentLayer(DesktopGpu& gpu, void* layer, int width, int height, const std::function<void(SkSurface*)>& draw);
double AmPresentedMs();
#endif
