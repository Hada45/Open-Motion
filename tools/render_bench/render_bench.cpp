#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <sstream>
#include <string>
#include <vector>

#include "effects.h"
#include "scene.h"
#include "include/core/SkCanvas.h"
#include "include/core/SkColorSpace.h"
#include "include/core/SkData.h"
#include "include/core/SkImage.h"
#include "include/core/SkPaint.h"
#include "include/core/SkSurface.h"
#include "include/gpu/ganesh/GrDirectContext.h"
#include "include/gpu/ganesh/SkSurfaceGanesh.h"
sk_sp<GrDirectContext> BenchMetalContext();

namespace {

std::string ReadFile(const char* path) {
    std::ifstream in(path, std::ios::binary);
    std::stringstream s;
    s << in.rdbuf();
    return s.str();
}

sk_sp<SkImage> FilePicture() {
    const char* path = std::getenv("RENDER_BENCH_PICTURE");
    const char* width = std::getenv("RENDER_BENCH_PICTURE_WIDTH");
    const char* height = std::getenv("RENDER_BENCH_PICTURE_HEIGHT");
    if (!path || !width || !height) return nullptr;
    const int w = std::atoi(width), h = std::atoi(height);
    const std::string bytes = ReadFile(path);
    if (w <= 0 || h <= 0 || bytes.size() != (size_t)w * h * 4) return nullptr;
    return SkImages::RasterFromData(SkImageInfo::Make(w, h, kRGBA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB()),
                                    SkData::MakeWithCopy(bytes.data(), bytes.size()), (size_t)w * 4);
}

sk_sp<SkImage> SyntheticPicture() {
    if (sk_sp<SkImage> given = FilePicture()) return given;
    auto surface = SkSurfaces::Raster(SkImageInfo::MakeN32Premul(512, 384));
    SkCanvas* c = surface->getCanvas();
    SkPaint band;
    for (int y = 0; y < 384; y += 8) {
        band.setColor(SkColorSetARGB(255, 32 + y / 2, 64 + (y * 3) % 160, 192 - y / 3));
        c->drawRect(SkRect::MakeXYWH(0, (float)y, 512, 8), band);
    }
    SkPaint dot;
    dot.setAntiAlias(true);
    for (int i = 0; i < 24; i++) {
        dot.setColor(SkColorSetARGB(255, (i * 53) & 255, (i * 97) & 255, (i * 31) & 255));
        c->drawCircle(30.0f + (i % 6) * 90, 40.0f + (i / 6) * 95, 12.0f + (i % 5) * 6, dot);
    }
    return surface->makeImageSnapshot();
}

void SyntheticModel() {
    auto model = std::make_shared<am::Model>();
    model->positions = {-0.5f,-0.5f,-0.5f, 0.5f,-0.5f,-0.5f, 0.5f,0.5f,-0.5f, -0.5f,0.5f,-0.5f,
                        -0.5f,-0.5f,0.5f, 0.5f,-0.5f,0.5f, 0.5f,0.5f,0.5f, -0.5f,0.5f,0.5f};
    model->normals = model->positions;
    model->uvs.resize(16);
    model->colors.assign(8, 0xffffffff);
    model->triangles = {0,2,1, 0,3,2, 4,5,6, 4,6,7, 0,1,5, 0,5,4, 3,7,6, 3,6,2, 0,4,7, 0,7,3, 1,2,6, 1,6,5};
    model->slots.assign(12, -1);
    model->twoSided = true;
    const auto real = [](const am::Model& plain, float metal, float rough) {
        auto copy = std::make_shared<am::Model>(plain);
        copy->parts.assign(copy->triangles.size() / 3, 0);
        copy->surfaces.resize(1);
        copy->surfaces[0].metal = metal;
        copy->surfaces[0].rough = rough;
        return copy;
    };
    am::SetModel("real:synthetic", real(*model, 0, 0.6f));
    am::SetModel("synthetic", std::move(model));
    auto sphere = std::make_shared<am::Model>();
    const int rings = 9, segments = 10;
    for (int r = 0; r <= rings; r++) for (int k = 0; k <= segments; k++) {
        const float a = 3.14159265f * r / rings, b = 6.2831853f * k / segments;
        const float x = std::sin(a) * std::cos(b), y = std::cos(a), z = std::sin(a) * std::sin(b);
        sphere->positions.insert(sphere->positions.end(), {x * 0.5f, y * 0.5f, z * 0.5f});
        sphere->normals.insert(sphere->normals.end(), {x, y, z});
        sphere->uvs.insert(sphere->uvs.end(), {(float)k / segments, (float)r / rings});
        sphere->colors.push_back(0xff80c0ff);
    }
    for (int r = 0; r < rings; r++) for (int k = 0; k < segments; k++) {
        const int a = r * (segments + 1) + k, b = a + segments + 1;
        if (r > 0) sphere->triangles.insert(sphere->triangles.end(), {a, a + 1, b});
        if (r + 1 < rings) sphere->triangles.insert(sphere->triangles.end(), {a + 1, b + 1, b});
    }
    sphere->slots.assign(sphere->triangles.size() / 3, -1);
    am::SetModel("real:sphere", real(*sphere, 0, 0.6f));
    am::SetModel("real:metal", real(*sphere, 1, 0.2f));
    am::SetModel("sphere", std::move(sphere));
}

}

template <class Effects, class Runtime>
void newer(Effects& fx, Runtime& runtime) {
    if constexpr (requires { fx.overhang; }) fx.overhang = [&](const am::Layer& l, double timeMs) { return runtime.overhang(l, timeMs); };
    if constexpr (requires { fx.glow; }) fx.glow = [&](const am::Layer& l, double timeMs) { return runtime.glow(l, timeMs); };
}

int main(int argc, char** argv) {
    if (argc < 7) {
        std::fprintf(stderr, "usage: render_bench effects.txt scene.xml scale runs outdir|- frameMs...\n");
        return 2;
    }
    am::EffectRuntime runtime;
    {
        std::ifstream lines(argv[1]);
        std::string line;
        while (std::getline(lines, line)) {
            if (line.empty()) continue;
            const std::string status = runtime.load(line);
            if (status != "ok") std::fprintf(stderr, "effect: %s\n", status.substr(0, status.find('\n')).c_str());
        }
    }
    am::Scene scene;
    SyntheticModel();
    std::string error;
    if (!am::ParseScene(ReadFile(argv[2]), &scene, &error)) {
        std::fprintf(stderr, "scene: %s\n", error.c_str());
        return 1;
    }
    char* end = nullptr;
    const float scale = std::strtof(argv[3], &end);
    if (!end || *end != '\0' || !std::isfinite(scale) || scale <= 0.0f) {
        std::fprintf(stderr, "scale: %s\n", argv[3]);
        return 1;
    }
    const int runs = std::atoi(argv[4]);
    const std::string out = argv[5];
    std::vector<double> frames;
    for (int i = 6; i < argc; i++) frames.push_back(std::strtod(argv[i], nullptr));
    const double dw = std::floor((double)scene.width * scale + 0.5), dh = std::floor((double)scene.height * scale + 0.5);
    if (!std::isfinite(dw) || !std::isfinite(dh) || dw < 1 || dh < 1 || dw > 16384 || dh > 16384) {
        std::fprintf(stderr, "size: %.0fx%.0f\n", dw, dh);
        return 1;
    }
    const int width = (int)dw, height = (int)dh;
    const SkImageInfo info = SkImageInfo::Make(width, height, kRGBA_8888_SkColorType, kPremul_SkAlphaType, SkColorSpace::MakeSRGB());
    sk_sp<GrDirectContext> gpu = std::getenv("AM_GPU") ? BenchMetalContext() : nullptr;
    sk_sp<SkSurface> surface = gpu ? SkSurfaces::RenderTarget(gpu.get(), skgpu::Budgeted::kNo, info) : SkSurfaces::Raster(info);
    if (!surface || info.computeMinByteSize() == 0) {
        std::fprintf(stderr, "surface: %dx%d\n", width, height);
        return 1;
    }
    const sk_sp<SkImage> picture = SyntheticPicture();
    const am::MediaPictures pictures = [&](const std::string&, int64_t) { return picture; };
    am::LayerEffects fx;
    fx.active = [&](const am::Layer& l) { return runtime.active(l); };
    fx.lifted = [&](const am::Layer& l) { return runtime.lifted(l); };
    fx.behind = [&](const am::Layer& l) { return runtime.behind(l); };
    fx.draw = [&](SkCanvas* canvas, const am::Scene& s, const am::Layer& l, double time, const SkRect& area, const SkMatrix& placed,
                  const std::function<void(SkCanvas*)>& source, const std::function<void(SkCanvas*)>& below, const std::function<void(SkCanvas*)>& over) {
        return runtime.draw(canvas, s, l, time, area, placed, source, below, nullptr, nullptr, 0, over);
    };
#ifdef RENDER_BENCH_STEADY
    fx.steady = [&](const am::Layer& l, float from, float to) { return runtime.steady(l, from, to); };
#endif
    fx.spills = [&](const am::Layer& l, double t) { return runtime.spills(l, t); };
    fx.reach = [&](const am::Layer& l, double t) { return runtime.reach(l, t); };
    fx.wraps = [&](const am::Layer& l) { return runtime.wraps(l); };
    newer(fx, runtime);
    fx.turn = [&](const am::Layer& l, double t, SkPoint* corners) { return runtime.turnCorners(l, t, corners); };
#ifdef RENDER_BENCH_CLOCKED
    fx.clocked = [&](const am::Layer& l, float t) { return runtime.clocked(l, t); };
#endif
    long breaks = 0;
    const std::function<void()> each = [&] { breaks++; };
    am::SetCameraView(true);
    am::SetFastShutterBlur(std::getenv("AM_FAST") != nullptr);
#ifdef RENDER_BENCH_SMALL
    am::SetSmallEffects(std::getenv("AM_FAST") != nullptr);
#endif
    std::vector<uint8_t> pixels((size_t)width * height * 4);
    for (int run = 0; run <= runs; run++) {
        std::printf("{\"run\":%d,\"ms\":[", run);
        breaks = 0;
        for (size_t f = 0; f < frames.size(); f++) {
            SkCanvas* canvas = surface->getCanvas();
            const auto start = std::chrono::steady_clock::now();
            canvas->save();
            canvas->clear(SK_ColorTRANSPARENT);
            canvas->scale((float)width / scene.width, (float)height / scene.height);
            am::SetLayerBreak(&each);
            am::DrawScene(canvas, scene, frames[f], pictures, &fx);
            am::SetLayerBreak(nullptr);
            canvas->restore();
            if (gpu) gpu->flushAndSubmit(surface.get(), GrSyncCpu::kYes);
            surface->readPixels(info, pixels.data(), (size_t)width * 4, 0, 0);
            const double ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - start).count();
            std::printf("%s%.3f", f ? "," : "", ms);
            if (run == runs && out != "-") {
                std::ofstream o(out + "/frame" + std::to_string(f) + ".rgba", std::ios::binary);
                o.write((const char*)pixels.data(), (std::streamsize)pixels.size());
            }
        }
        std::printf("],\"breaks\":%ld,\"width\":%d,\"height\":%d}\n", breaks, width, height);
        std::fflush(stdout);
    }
    return 0;
}
