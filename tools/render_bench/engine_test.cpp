#include <sys/resource.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <random>
#include <sstream>
#include <string>
#include <vector>

#include "drawing.h"
#include "effects.h"
#include "scene.h"
#include "include/core/SkCanvas.h"
#include "include/core/SkData.h"
#include "include/core/SkPictureRecorder.h"
#include "include/core/SkPixmap.h"
#include "include/core/SkSurface.h"
#include "include/encode/SkPngEncoder.h"
#include "include/gpu/ganesh/GrDirectContext.h"
#include "include/gpu/ganesh/mock/GrMockTypes.h"
#include "include/utils/SkNoDrawCanvas.h"
#include "src/core/SkBase64.h"
#include "include/gpu/ganesh/SkSurfaceGanesh.h"
sk_sp<GrDirectContext> BenchMetalContext();

namespace {

int failures = 0;

void Expect(bool ok, const char* what) {
    if (!ok) {
        std::fprintf(stderr, "FAIL %s\n", what);
        failures++;
    }
}

double PeakMegabytes() {
    rusage usage{};
    getrusage(RUSAGE_SELF, &usage);
#ifdef __APPLE__
    return usage.ru_maxrss / 1048576.0;
#else
    return usage.ru_maxrss / 1024.0;
#endif
}

std::string Base64(const void* data, size_t size) {
    std::string out(SkBase64::EncodedSize(size), '\0');
    SkBase64::Encode(data, size, out.data());
    return out;
}

std::string Png(int width, int height) {
    std::vector<uint8_t> grey((size_t)width * height, 0);
    const SkPixmap pixels(SkImageInfo::Make(width, height, kGray_8_SkColorType, kOpaque_SkAlphaType), grey.data(), (size_t)width);
    const sk_sp<SkData> png = SkPngEncoder::Encode(pixels, {});
    return png ? Base64(png->data(), png->size()) : std::string();
}

std::string HeaderOnlyPng(uint32_t side) {
    std::vector<uint8_t> out = {0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
    const auto big = [](std::vector<uint8_t>* to, uint32_t v) {
        for (int shift = 24; shift >= 0; shift -= 8) to->push_back((uint8_t)(v >> shift));
    };
    const auto chunk = [&](const char* type, const std::vector<uint8_t>& data) {
        big(&out, (uint32_t)data.size());
        std::vector<uint8_t> body(type, type + 4);
        body.insert(body.end(), data.begin(), data.end());
        uint32_t crc = 0xffffffffu;
        for (uint8_t b : body) {
            crc ^= b;
            for (int k = 0; k < 8; k++) crc = (crc >> 1) ^ (0xedb88320u & (0u - (crc & 1)));
        }
        out.insert(out.end(), body.begin(), body.end());
        big(&out, ~crc);
    };
    std::vector<uint8_t> header;
    big(&header, side);
    big(&header, side);
    header.insert(header.end(), {8, 6, 0, 0, 0});
    chunk("IHDR", header);
    chunk("IDAT", {0x78, 0x01, 0x01, 0x00, 0x00, 0xff, 0xff, 0x00, 0x00, 0x00, 0x01});
    chunk("IEND", {});
    return Base64(out.data(), out.size());
}

std::string AddedEffect(const std::string& png) {
    return "<effect id=\"user.fx1\" sksl=\"uniform shader image; uniform shader big; half4 main(float2 p) { return image.eval(p) * big.eval(p).a; }\">"
           "<image name=\"big\" png=\"" + png + "\"/></effect>";
}

void AddedEffectImages() {
    am::EffectRuntime runtime;
    Expect(runtime.load(AddedEffect(Png(64, 64))) == "ok", "added effect: a small image loads");
    const std::string huge = AddedEffect(HeaderOnlyPng(8192));
    const double before = PeakMegabytes();
    Expect(runtime.load(huge) == "shader error: bad image big", "added effect: an image over 1024 px is refused");
    Expect(PeakMegabytes() - before < 100, "added effect: an image over 1024 px is refused before it is decoded");
}

double OldSum(const am::Anim& a, const am::Layer& l, double seconds, float fallback) {
    const double span = std::round((l.endTime - l.startTime) * 0.12) / 120;
    double sum = 0;
    const long n = std::lround(seconds * 120);
    for (long k = 0; k <= n; k++) sum += a.get(0, (float)(k / 120.0 / span), fallback) / 120;
    for (long k = n + 1; k < 0; k++) sum -= a.get(0, (float)(k / 120.0 / span), fallback) / 120;
    return sum;
}

am::Layer Spinning(int lengthMs, const am::Anim& rpm) {
    am::Layer l;
    l.id = 7;
    l.kind = "shape";
    l.startTime = 0;
    l.endTime = lengthMs;
    am::LayerEffect spin;
    spin.id = "absent.spin";
    am::Property style;
    style.name = "style";
    style.anim.value = {1};
    am::Property speed;
    speed.name = "rpm";
    speed.anim = rpm;
    spin.props = {style, speed};
    l.effects.push_back(spin);
    return l;
}

float Turned(const am::Layer& l, double timeMs) {
    am::Placement p{};
    am::ApplyMotion(l, timeMs, &p);
    return p.rotation;
}

void SpinSums() {
    std::mt19937 rng(5);
    std::uniform_real_distribution<float> unit(-0.2f, 1.2f);
    const am::Easing::Type types[] = {am::Easing::kLinear, am::Easing::kCubicBezier, am::Easing::kBounce, am::Easing::kElastic, am::Easing::kStep};
    const int lengths[] = {100, 1000, 7000, 60000, 600000};
    int worst = 0;
    for (int trial = 0; trial < 600; trial++) {
        am::Anim rpm;
        const int n = 1 + (int)(rng() % 6);
        std::vector<float> times;
        for (int k = 0; k < n; k++) times.push_back(rng() % 5 == 0 && k ? times.back() : unit(rng));
        std::sort(times.begin(), times.end());
        if (rng() % 3 == 0) std::reverse(times.begin(), times.end());
        for (float t : times) {
            am::Keyframe key{t, {(float)(rng() % 400) - 100}, {}};
            key.easing.type = types[rng() % 5];
            if (key.easing.type == am::Easing::kCubicBezier) key.easing.p[0] = 0.42f, key.easing.p[2] = 0.58f, key.easing.p[3] = 1;
            rpm.keys.push_back(key);
        }
        const int length = lengths[rng() % 5];
        const am::Layer l = Spinning(length, rpm);
        for (int s = 0; s < 8; s++) {
            const double at = std::uniform_real_distribution<double>(0, length * 1.1)(rng);
            const double expected = std::fmod(6 * OldSum(rpm, l, std::max(0.0, (l.steppedMs(at) - l.startTime) / 1000.0), 60), 360.0);
            const double off = std::fabs(std::remainder((double)Turned(l, at) - (float)expected, 360.0));
            if (off > 1e-3) worst++;
        }
    }
    Expect(worst == 0, "spin style 1: keyed RPM sums match the per-sample sum");
    am::Anim rpm;
    rpm.keys = {{0, {10}, {}}, {0.01f, {200}, {}}};
    const am::Layer l = Spinning(600000, rpm);
    const auto start = std::chrono::steady_clock::now();
    float sink = 0;
    for (int i = 0; i < 2000; i++) sink += Turned(l, 590000 + i);
    const double ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - start).count();
    Expect(std::isfinite(sink) && ms < 400, "spin style 1: the cost does not grow with the clip length");
}

const char* kSoftGroup =
    "<scene width=\"1080\" height=\"1920\" fps=\"30\" totalTime=\"2000\">"
    "<embedScene id=\"1\" startTime=\"0\" endTime=\"2000\"><transform><location value=\"540,960,0\"/><scale value=\"4,4\"/></transform>"
    "<scene width=\"270\" height=\"480\" fps=\"30\" totalTime=\"2000\" precompose=\"fixedResolution\">"
    "<shape id=\"2\" startTime=\"0\" endTime=\"2000\" fillType=\"color\" s=\".circle\"><transform><location value=\"135,240,0\"/></transform>"
    "<fillColor value=\"#ffffffff\"/><property name=\"size\" type=\"vec2\" value=\"151,151\"/></shape>"
    "</scene></embedScene></scene>";

std::vector<uint8_t> Render(const am::Scene& scene, bool recorded, int width, int height) {
    const SkImageInfo info = SkImageInfo::MakeN32Premul(width, height);
    sk_sp<SkSurface> surface = SkSurfaces::Raster(info);
    const am::MediaPictures none = [](const std::string&, int64_t) { return sk_sp<SkImage>(); };
    const auto draw = [&](SkCanvas* c) {
        c->scale((float)width / scene.width, (float)height / scene.height);
        am::DrawScene(c, scene, 500, none);
    };
    surface->getCanvas()->clear(SK_ColorBLACK);
    if (recorded) {
        SkPictureRecorder recorder;
        draw(recorder.beginRecording(SkRect::MakeIWH(width, height)));
        surface->getCanvas()->drawPicture(recorder.finishRecordingAsPicture());
    } else {
        draw(surface->getCanvas());
    }
    std::vector<uint8_t> pixels(info.computeMinByteSize());
    surface->readPixels(info, pixels.data(), info.minRowBytes(), 0, 0);
    return pixels;
}

int MostApart(const std::vector<uint8_t>& a, const std::vector<uint8_t>& b) {
    int most = 0;
    for (size_t i = 0; i < a.size() && i < b.size(); i++) most = std::max(most, std::abs((int)a[i] - (int)b[i]));
    return a.size() == b.size() ? most : 255;
}

void FixedGroups() {
    am::Scene scene;
    std::string error;
    Expect(am::ParseScene(kSoftGroup, &scene, &error), "fixed group: scene parses");
    const std::vector<uint8_t> direct = Render(scene, false, 1080, 1920), recorded = Render(scene, true, 1080, 1920);
    Expect(MostApart(direct, recorded) <= 2, "fixed group: drawn through a picture recorder it keeps its fixed resolution");
    std::string big = kSoftGroup;
    const auto swap = [&](const std::string& from, const std::string& to) { big.replace(big.find(from), from.size(), to); };
    swap("width=\"270\" height=\"480\"", "width=\"8192\" height=\"8192\"");
    swap("value=\"135,240,0\"", "value=\"4096,4096,0\"");
    swap("value=\"151,151\"", "value=\"4600,4600\"");
    swap("<scale value=\"4,4\"/>", "<scale value=\"0.1,0.1\"/>");
    Expect(am::ParseScene(big, &scene, &error), "fixed group: large scene parses");
    const double before = PeakMegabytes();
    const std::vector<uint8_t> fixedLook = Render(scene, false, 540, 960);
    Expect(PeakMegabytes() - before < 160, "fixed group: an 8192 px group draws through a smaller surface");
    big = kSoftGroup;
    swap("width=\"270\" height=\"480\"", "width=\"4096\" height=\"4096\"");
    swap("value=\"135,240,0\"", "value=\"2048,2048,0\"");
    swap("value=\"151,151\"", "value=\"2300,2300\"");
    swap("<scale value=\"4,4\"/>", "<scale value=\"0.2,0.2\"/>");
    Expect(am::ParseScene(big, &scene, &error), "fixed group: half-size scene parses");
    Expect(MostApart(fixedLook, Render(scene, false, 540, 960)) <= 2, "fixed group: an 8192 px group looks like the same group made at 4096 px");
}

std::function<void(SkCanvas*)> kept;
sk_sp<SkImage> photo;

std::vector<uint8_t> Part(const std::string& xml, int left, int top, int width, int height, const std::string& effect = "", int* splitGlow = nullptr, SkCanvas* on = nullptr) {
    am::Scene scene;
    am::EffectRuntime runtime;
    std::string error;
    Expect(am::ParseScene(xml, &scene, &error), "part of a picture: scene parses");
    std::istringstream loads(effect);
    for (std::string one; std::getline(loads, one);) Expect(runtime.load(one) == "ok", "part of a picture: effect loads");
    const SkImageInfo info = SkImageInfo::Make(width, height, kRGBA_8888_SkColorType, kPremul_SkAlphaType);
    std::vector<uint8_t> rgba((size_t)info.computeMinByteSize());
    auto surface = SkSurfaces::Raster(info);
    surface->getCanvas()->translate((float)-left, (float)-top);
    am::LayerEffects effects;
    effects.active = [&](const am::Layer& l) { return runtime.active(l); };
    effects.lifted = effects.wraps = [](const am::Layer&) { return false; };
    effects.behind = [&](const am::Layer& l) { return runtime.behind(l); };
    if (splitGlow) effects.glow = [&](const am::Layer& l, double t) { *splitGlow = runtime.glow(l, t); return *splitGlow; };
    effects.spills = [&](const am::Layer& l, double t) { return runtime.spills(l, t); };
    effects.reach = [&](const am::Layer& l, double t) { return runtime.reach(l, t); };
    effects.clocked = [&](const am::Layer& l, float t) { return runtime.clocked(l, t); };
    effects.draw = [&](SkCanvas* c, const am::Scene& s, const am::Layer& l, double time, const SkRect& area, const SkMatrix& placed,
                       const std::function<void(SkCanvas*)>& source, const std::function<void(SkCanvas*)>& below, const std::function<void(SkCanvas*)>& over) {
        return runtime.draw(c, s, l, time, area, placed, source, below, nullptr, nullptr, 0, over);
    };
#ifdef RENDER_BENCH_KEEP
    effects.keep = kept;
    effects.overhang = [&](const am::Layer& l, double t) { return runtime.overhang(l, t); };
#endif
    am::DrawScene(on ? on : surface->getCanvas(), scene, 500, [](const std::string&, int64_t) { return photo; }, &effects);
    surface->readPixels(info, rgba.data(), info.minRowBytes(), 0, 0);
    return rgba;
}

void BlurAtTheEdge() {
    const auto draw = [](int pad) {
        const auto number = [](int v) { return std::to_string(v); };
        return Part("<scene width=\"" + number(480 + 2 * pad) + "\" height=\"" + number(270 + 2 * pad) + "\"><shape id=\"1\" startTime=\"0\" endTime=\"1000\" fillType=\"color\" s=\".rect\">"
                    "<transform><location value=\"" + number(10 + pad) + "," + number(200 + pad) + ",0\"/></transform><fillColor value=\"#ffff4020\"/><property name=\"size\" type=\"vec2\" value=\"160,90\"/>"
                    "<effect id=\"absent.gaussianblur\"><property name=\"strength\" type=\"float\" value=\"0.2\"/></effect></shape></scene>", pad, pad, 480, 270);
    };
    Expect(MostApart(draw(0), draw(150)) <= 3, "blur at the edge: a layer hanging over the picture's edge does not fade there");
}

void PartOfAGroup() {
    const auto draw = [](int left, int width) {
        return Part("<scene width=\"700\" height=\"200\"><embedScene id=\"1\" startTime=\"0\" endTime=\"1000\"><transform><location value=\"350,100,0\"/></transform>"
                    "<scene width=\"700\" height=\"200\"><shape id=\"2\" startTime=\"0\" endTime=\"1000\" fillType=\"color\" s=\".circle\"><transform><location value=\"60,100,0\"/></transform>"
                    "<fillColor value=\"#ffff4020\"/><property name=\"size\" type=\"vec2\" value=\"60,60\"/><effect id=\"absent.quickshake\"/></shape></scene></embedScene></scene>", left, 0, width, 200,
                    "<effect id=\"absent.quickshake\" sksl=\"uniform shader image; uniform float2 size; half4 main(float2 p) { float2 q = mod(p, 2.0 * size); return image.eval(min(q, 2.0 * size - q)); }\"/>");
    };
    const std::vector<uint8_t> whole = draw(0, 700), part = draw(500, 120);
    int apart = 0, drawn = 0;
    for (int y = 0; y < 200; y++) {
        for (int x = 0; x < 480; x++) {
            apart = std::max(apart, std::abs((int)whole[((size_t)y * 700 + 500) * 4 + x] - (int)part[(size_t)y * 480 + x]));
            drawn = std::max(drawn, (int)part[(size_t)y * 480 + x]);
        }
    }
    Expect(drawn > 250 && apart <= 2, "part of a group: mirrored copies far from their layer stay when only they are in view");
}

void EdgesOfTiles() {
    const std::vector<uint8_t> drawn = Part(
        "<scene width=\"200\" height=\"120\"><shape id=\"1\" startTime=\"0\" endTime=\"1000\" fillType=\"color\" s=\".rect\"><transform><location value=\"170,20,0\"/></transform><fillColor value=\"#ffffffff\"/>"
        "<property name=\"size\" type=\"vec2\" value=\"80,60\"/><effect id=\"absent.tiles\"/><effect id=\"absent.edgeglow\"><property name=\"style\" type=\"float\" value=\"1\"/>"
        "<property name=\"hardEdges\" type=\"float\" value=\"0.5\"/></effect></shape></scene>", 0, 0, 200, 120,
        "<effect id=\"absent.tiles\" sksl=\"uniform shader image; uniform float2 size; half4 main(float2 p) { return image.eval(clamp(mod(p, size), float2(0.5), size - 0.5)); }\"/>\n"
        "<effect id=\"absent.edgeglow\" sksl=\"uniform shader image; half4 main(float2 p) { return half4(abs(image.eval(p + 7.0).aaa - image.eval(p - 7.0).aaa), 1.0); }\"/>");
    int most = 0;
    for (size_t i = 0; i < drawn.size(); i += 4) most = std::max(most, (int)drawn[i]);
    Expect(drawn.size() == 200 * 120 * 4 && drawn[3] == 255 && most <= 2, "edges of tiles: hard edges find no edge where the picture ends");
}

void WideGlowsAfterTiles() {
    const auto beside = [](const std::string& settings, const std::string& after) {
        return (int)Part("<scene width=\"400\" height=\"120\"><shape id=\"1\" startTime=\"0\" endTime=\"1000\" fillType=\"color\" s=\".rect\"><transform><location value=\"200,60,0\"/></transform><fillColor value=\"#ffffffff\"/>"
                         "<property name=\"size\" type=\"vec2\" value=\"400,120\"/><effect id=\"absent.tiles\"/><effect id=\"absent.edgeglow\">" + settings + "</effect>" + after + "</shape></scene>", 0, 0, 400, 120,
                         "<effect id=\"absent.tiles\" sksl=\"uniform shader image; half4 main(float2 p) { return half4(1) + 0.0 * image.eval(p + 1.0); }\"/>\n"
                         "<effect id=\"absent.edgeglow\" sksl=\"uniform shader image; half4 main(float2 p) { return half4(image.eval(p + float2(300.0, 0.0)).aaa, 1.0); }\"/>\n"
                         "<effect id=\"absent.bulge\" sksl=\"uniform shader image; half4 main(float2 p) { return image.eval(p); }\"/>")[(60 * 400 + 200) * 4];
    };
    const std::string wide = "<property name=\"blur\" type=\"float\" value=\"30\"/>", inverted = "<property name=\"invert\" type=\"bool\" value=\"true\"/>", bulge = "<effect id=\"absent.bulge\"/>";
    Expect(beside(wide, "") < 5 && beside(wide, bulge) > 250, "wide glows after Tiles: with a Bulge behind it the glow reads the whole picture as in 5.7");
    Expect(beside("", bulge) < 5 && beside(inverted, "") > 250, "wide glows after Tiles: an inverted glow reads the whole picture as in 5.7");
}

void WallsTheCameraPasses() {
    struct Noted : SkNoDrawCanvas {
        float most = 0;
        Noted() : SkNoDrawCanvas(640, 360) {}
        SaveLayerStrategy getSaveLayerStrategy(const SaveLayerRec& rec) override {
            if (rec.fBounds) most = std::max(most, rec.fBounds->width() * rec.fBounds->height());
            return SkNoDrawCanvas::getSaveLayerStrategy(rec);
        }
    } noted;
    const auto draw = [&](const std::string& effect, SkCanvas* on) {
        return Part("<scene width=\"640\" height=\"360\"><camera id=\"9\" startTime=\"0\" endTime=\"1000\" type=\"perspective\"><transform><location value=\"320,180,40\"/></transform><fov value=\"60\"/></camera>"
                    "<shape id=\"1\" startTime=\"0\" endTime=\"1000\" fillType=\"color\" s=\".rect\"><transform><location value=\"324,180,30\"/><tilt value=\"0,90\"/></transform><fillColor value=\"#ffffffff\"/>"
                    "<property name=\"size\" type=\"vec2\" value=\"60,15\"/>" + effect + "</shape></scene>", 0, 0, 640, 360,
                    "<effect id=\"absent.twirl\" sksl=\"uniform shader image; half4 main(float2 p) { return image.eval(p); }\"/>", nullptr, on);
    };
    const std::string twirl = "<effect id=\"absent.twirl\"/>";
    const std::vector<uint8_t> plain = draw("", nullptr), twirled = draw(twirl, nullptr);
    int shown = 0, apart = 0;
    for (size_t i = 0; i < plain.size(); i += 4) {
        shown += plain[i] > 128;
        apart += std::abs((int)plain[i] - (int)twirled[i]) > 128;
    }
    Expect(shown > 50000 && apart < 1000, "a wall the camera passes: with an effect its visible part stays");
    draw(twirl, &noted);
    std::printf("wall the camera passes: shown %d, apart %d, picture for its effect %.1f million points\n", shown, apart, noted.most / 1e6f);
    Expect(noted.most > 0 && noted.most < 20e6f, "a wall the camera passes: its effect works on a picture of limited size");
}

void BordersOfGroups() {
    struct Noted : SkNoDrawCanvas {
        int passes = 0, most = 0;
        Noted() : SkNoDrawCanvas(1280, 720) {}
        SaveLayerStrategy getSaveLayerStrategy(const SaveLayerRec& rec) override {
            const SkIRect area = getDeviceClipBounds();
            passes += rec.fBackdrop != nullptr;
            if (rec.fBackdrop) most = std::max(most, area.width() * area.height());
            return SkNoDrawCanvas::getSaveLayerStrategy(rec);
        }
    };
    const auto draw = [](int from, SkCanvas* on) {
        Part("<scene width=\"1280\" height=\"720\"><embedScene id=\"1\" startTime=\"0\" endTime=\"1000\"><transform><location value=\"640,360,0\"/></transform><scene width=\"1280\" height=\"720\">"
             "<text id=\"2\" startTime=\"" + std::to_string(from) + "\" endTime=\"1000\" fillType=\"color\" size=\"60\" align=\"center\" wrapWidth=\"400\"><transform><location value=\"640,360,0\"/></transform><fillColor value=\"#ffffffff\"/><content>Text</content></text>"
             "<shape id=\"3\" startTime=\"0\" endTime=\"1000\" fillType=\"color\" s=\".rect\"><transform><location value=\"640,360,0\"/><opacity value=\"0\"/></transform><fillColor value=\"#ffffffff\"/><property name=\"size\" type=\"vec2\" value=\"1280,720\"/></shape>"
             "</scene><border direction=\"centered\"><color value=\"#ff0000ff\"/><size value=\"4\"/></border><border direction=\"outside\"><color value=\"#ffff0000\"/><size value=\"6\"/></border></embedScene></scene>", 0, 0, 1280, 720, "", nullptr, on);
    };
    Noted text, nothing;
    draw(0, &text);
    draw(600, &nothing);
    std::printf("borders of a group: %d passes over at most %d of %d pixels, %d when nothing shows\n", text.passes, text.most, 1280 * 720, nothing.passes);
    Expect(text.passes == 2 && text.most < 1280 * 720 / 6, "borders of a group: only where the group shows something");
    Expect(nothing.passes == 0, "borders of a group: none when it shows nothing");
}

void TiltedGroupsOnASmallerChip() {
    struct Chip : SkNoDrawCanvas {
        sk_sp<GrDirectContext> context;
        float widest = 0;
        explicit Chip(int most) : SkNoDrawCanvas(3840, 2160) {
            GrMockOptions options;
            options.fMaxTextureSize = options.fMaxRenderTargetSize = most;
            context = GrDirectContext::MakeMock(&options);
        }
        GrRecordingContext* recordingContext() const override { return context.get(); }
        SaveLayerStrategy getSaveLayerStrategy(const SaveLayerRec& rec) override {
            if (rec.fBounds && rec.fPaint && rec.fPaint->getImageFilter()) widest = std::max({widest, rec.fBounds->width(), rec.fBounds->height()});
            return SkNoDrawCanvas::getSaveLayerStrategy(rec);
        }
    };
    const auto draw = [](int width, int height, const std::string& away, const std::string& fov, const std::string& tilt, const std::string& effect, SkCanvas* on) {
        const std::string w = std::to_string(width), h = std::to_string(height), middle = std::to_string(width / 2) + "," + std::to_string(height / 2);
        return Part("<scene width=\"" + w + "\" height=\"" + h + "\"><camera id=\"9\" startTime=\"0\" endTime=\"1000\" type=\"perspective\"><transform><location value=\"" + middle + "," + away + "\"/></transform><fov value=\"" + fov + "\"/></camera>"
                    "<embedScene id=\"1\" startTime=\"0\" endTime=\"1000\"><transform><location value=\"" + middle + ",0\"/><tilt value=\"0," + tilt + "\"/></transform><scene width=\"" + w + "\" height=\"" + h + "\">"
                    "<shape id=\"2\" startTime=\"0\" endTime=\"1000\" fillType=\"color\" s=\".rect\"><transform><location value=\"" + middle + ",0\"/><rotation value=\"3\"/></transform><fillColor value=\"#ffffffff\"/>"
                    "<property name=\"size\" type=\"vec2\" value=\"30000,40\"/></shape></scene><effect id=\"absent." + effect + "\"/></embedScene></scene>", 0, 0, width, height,
                    "<effect id=\"absent." + effect + "\" sksl=\"uniform shader image; half4 main(float2 p) { return image.eval(p + float2(1.0, 0.0)); }\"/>", nullptr, on);
    };
    Chip phone(8192);
    draw(3840, 2160, "-10889", "20", "60", "glitch", &phone);
    Chip small(2048), large(16384);
    const auto near = [&](Chip& chip) {
        am::LargestPicture(&chip);
        return draw(1600, 900, "-1386", "60", "40", "twirl", nullptr);
    };
    const std::vector<uint8_t> limited = near(small), whole = near(large);
    int apart = 0, shown = 0;
    for (int y = 0; y < 900; y++) {
        for (int x = 700; x < 900; x++) {
            shown += whole[((size_t)y * 1600 + x) * 4] > 128;
            apart = std::max(apart, std::abs((int)whole[((size_t)y * 1600 + x) * 4] - (int)limited[((size_t)y * 1600 + x) * 4]));
        }
    }
    std::printf("tilted group on a smaller chip: picture for its effect %.0f px wide, shown %d, apart %d\n", phone.widest, shown, apart);
    Expect(phone.widest >= 3840 && phone.widest <= 8192, "a tilted group on a smaller chip: an effect without another scale shows it");
    Expect(shown > 4000 && apart <= 10, "a tilted group on a smaller chip: with an effect it stays as sharp");
}

void LayersInASteepGroup() {
    const auto shown = [](const std::string& tilt, const std::string& place, const std::string& more, const std::string& fill = "color", const std::string& colour = "#ffff0000") {
        const std::vector<uint8_t> drawn = Part("<scene width=\"400\" height=\"400\"><embedScene id=\"1\" startTime=\"0\" endTime=\"1000\"><transform><location value=\"200,200,0\"/><tilt value=\"" + tilt + "\"/></transform><scene width=\"400\" height=\"400\">"
            "<shape id=\"2\" startTime=\"0\" endTime=\"1000\" fillType=\"color\" s=\".rect\"><transform><location value=\"140,200,0\"/></transform><fillColor value=\"#ff00ff00\"/><property name=\"size\" type=\"vec2\" value=\"200,300\"/></shape>"
            "<shape id=\"3\" startTime=\"0\" endTime=\"1000\" fillType=\"" + fill + "\" fillImage=\"photo\" s=\".rect\"><transform>" + place + "</transform><fillColor value=\"" + colour + "\"/><property name=\"size\" type=\"vec2\" value=\"200,200\"/>" + more + "</shape>"
            "</scene></embedScene></scene>", 0, 0, 400, 400, "<effect id=\"absent.displacementmap\" sksl=\"uniform shader image; uniform shader backdrop; half4 main(float2 p) { return half4(backdrop.eval(p + 9.0).g, 0.0, 0.0, 1.0) * image.eval(p).a; }\"/>");
        int red = 0;
        for (size_t i = 0; i < drawn.size(); i += 4) red += drawn[i] > 200 && drawn[i + 1] < 60;
        return red;
    };
    const std::string still = "<location value=\"200,200,0\"/>", turning = still + "<rotation><kf t=\"0\" v=\"0\"/><kf t=\"1\" v=\"180\"/></rotation>";
    const auto square = SkSurfaces::Raster(SkImageInfo::MakeN32Premul(100, 100));
    square->getCanvas()->clear(SK_ColorRED);
    photo = square->makeImageSnapshot();
    for (const std::string tilt : {"-40,-40", "-60,-60", "55,65"}) {
        const int plain = shown(tilt, still, ""), turned = shown(tilt, turning, "");
        Expect(plain > 500 && turned > 500, "steep group: its layers show");
        am::SetFastShutterBlur(true);
        const int moving = shown(tilt, turning, "<effect id=\"absent.motionblur\"/>");
        am::SetFastShutterBlur(false);
        const int bordered = shown(tilt, still, "<border direction=\"outside\"><color value=\"#ffff0000\"/><size value=\"8\"/></border>", "media"), behind = shown(tilt, still, "<effect id=\"absent.displacementmap\"/>", "color", "#ff0000ff");
        std::printf("steep group %s: plain %d, border %d, finds what is behind %d, turned %d, motion blur while playing %d\n", tilt.c_str(), plain, bordered, behind, turned, moving);
        Expect(moving > 0.7 * turned && moving < 1.3 * turned, "steep group: a layer with motion blur stays while playing");
        Expect(bordered > plain && bordered < 1.5 * plain, "steep group: a photo with a border stays");
        Expect(behind > 0.4 * plain, "steep group: an effect finds what is behind the layer");
    }
    photo = nullptr;
}

void GlowOfAMovingLayer() {
    for (int mode = 0; mode < 3; mode++) {
        const std::string xml = "<scene width=\"300\" height=\"200\" fps=\"30\" bgcolor=\"#ff206080\"><shape id=\"1\" startTime=\"0\" endTime=\"1000\" fillType=\"color\" s=\".rect\"><transform>"
                                "<location value=\"230,100,0\"/></transform><fillColor value=\"#80f0e040\"/><property name=\"size\" type=\"vec2\" value=\"140,120\"/></shape>"
                                "<shape id=\"2\" startTime=\"0\" endTime=\"1000\" fillType=\"color\" s=\".circle\"><transform><location><kf t=\"0.4\" v=\"60,60,0\"/><kf t=\"0.6\" v=\"240,150,0\"/></location></transform>"
                                "<fillColor value=\"#ff30a0ff\"/><property name=\"size\" type=\"vec2\" value=\"60,60\"/><effect id=\"absent.motionblur\"/><effect id=\"absent.glow\">"
                                "<property name=\"radius\" type=\"float\" value=\"100\"/><property name=\"blendMode\" type=\"int\" value=\"" + std::to_string(mode) + "\"/></effect></shape></scene>";
        const std::string glow = "<effect id=\"absent.glow\" sksl=\"uniform shader image; uniform shader backdrop; half4 main(float2 p) { return image.eval(p); }\"/>";
        int split = 0;
        const std::vector<uint8_t> parts = Part(xml, 0, 0, 300, 200, glow, &split), steps = Part(xml, 0, 0, 300, 200, glow);
        Expect(split == mode + 1, "glow of a moving layer: it is drawn in two blurred parts");
        int wrong = 0;
        for (size_t i = 0; i < parts.size(); i++) wrong += std::abs((int)parts[i] - (int)steps[i]) > 6;
        Expect(MostApart(parts, steps) <= 30 && wrong < 600, "glow of a moving layer: the two blurred parts look like its steps");
    }
}

void GlassOfAMovingLayer() {
    int drawn = 0;
    const std::function<void()> count = [&] { drawn++; };
    const auto draw = [&](const std::string& place, const std::string& blur) {
        return Part("<scene width=\"300\" height=\"200\" fps=\"30\" bgcolor=\"#ff206080\"><shape id=\"1\" startTime=\"0\" endTime=\"1000\" fillType=\"color\" s=\".rect\"><transform>"
                    "<location value=\"200,100,0\"/></transform><fillColor value=\"#fff0e040\"/><property name=\"size\" type=\"vec2\" value=\"60,120\"/></shape>"
                    "<shape id=\"2\" startTime=\"0\" endTime=\"1000\" fillType=\"color\" s=\".circle\"><transform>" + place + "</transform><fillColor value=\"#ffffffff\"/>"
                    "<property name=\"size\" type=\"vec2\" value=\"90,90\"/><effect id=\"user.glass\"/>" + blur + "</shape></scene>", 0, 0, 300, 200,
                    "<effect id=\"user.glass\" sksl=\"uniform shader image; uniform shader backdrop; half4 main(float2 p) { return half4(half3(1) - backdrop.eval(p).rgb, 1) * image.eval(p).a; }\"/>");
    };
    am::SetLayerBreak(&count);
    const std::vector<uint8_t> blurred = draw("<location><kf t=\"0.47\" v=\"60,60,0\"/><kf t=\"0.53\" v=\"240,150,0\"/></location>", "<effect id=\"absent.motionblur\"/>");
    am::SetLayerBreak(nullptr);
    std::vector<float> exact(blurred.size());
    for (int i = 0; i < 128; i++) {
        const float u = 0.5f + ((i + 0.5f) / 128 - 0.5f) / 1.8f;
        const std::vector<uint8_t> still = draw("<location value=\"" + std::to_string(60 + 180 * u) + "," + std::to_string(60 + 90 * u) + ",0\"/>", "");
        for (size_t k = 0; k < still.size(); k++) exact[k] += still[k] / 128.0f;
    }
    int wrong = 0;
    float most = 0;
    for (size_t k = 0; k < exact.size(); k++) {
        const float apart = std::fabs(exact[k] - blurred[k]);
        most = std::max(most, apart);
        wrong += apart > 8;
    }
    std::printf("moving glass: %d steps, highest %.0f, over 8 in %d\n", drawn, most, wrong);
    Expect(drawn <= 18, "moving glass: a few smeared steps instead of one for every pixel of the way");
    Expect(most <= 45 && wrong < 2500, "moving glass: the smeared steps look like the average of the whole way");
}

#ifdef RENDER_BENCH_KEEP
void GroupInCuts() {
    const sk_sp<GrDirectContext> chip = BenchMetalContext();
    if (!chip) return;
    const auto shape = [](int id, const std::string& at, const std::string& colour, const std::string& effect) {
        return "<shape id=\"" + std::to_string(id) + "\" startTime=\"0\" endTime=\"1000\" fillType=\"color\" s=\".circle\"><transform><location value=\"" + at + ",0\"/></transform><fillColor value=\"" + colour + "\"/>"
               "<property name=\"size\" type=\"vec2\" value=\"70,70\"/>" + (effect.empty() ? "" : "<effect id=\"user." + effect + "\"/>") + "</shape>";
    };
    const std::string inside = shape(2, "60,60", "#ffff8000", "") + shape(3, "140,120", "#ff2040ff", "") + shape(4, "80,90", "#ffffffff", "glass") + shape(5, "120,60", "#ff20ff40", "") +
                               shape(6, "120,130", "#ffffffff", "glass") + shape(7, "50,150", "#ffff20ff", "dim") + shape(8, "100,100", "#ffffffff", "glass");
    const std::string xml = "<scene width=\"200\" height=\"200\" bgcolor=\"#ff806040\"><embedScene id=\"1\" startTime=\"0\" endTime=\"1000\"><transform><location value=\"100,100,0\"/></transform><scene width=\"200\" height=\"200\">" +
                            inside + "</scene></embedScene></scene>";
    const std::string loads = "<effect id=\"user.glass\" sksl=\"uniform shader image; uniform shader backdrop; half4 main(float2 p) { return backdrop.eval(p + 11.0).gbra * image.eval(p).a; }\"/>\n"
                              "<effect id=\"user.dim\" sksl=\"uniform shader image; half4 main(float2 p) { return image.eval(p) * 0.7; }\"/>";
    const SkImageInfo info = SkImageInfo::Make(200, 200, kRGBA_8888_SkColorType, kPremul_SkAlphaType);
    int cuts = 0;
    const auto draw = [&](bool cut) {
        const sk_sp<SkSurface> surface = SkSurfaces::RenderTarget(chip.get(), skgpu::Budgeted::kNo, info);
        const std::function<void()> each = [&] { cuts++; chip->flushAndSubmit(GrSyncCpu::kYes); };
        if (cut) am::SetLayerBreak(&each);
        Part(xml, 0, 0, 200, 200, loads, nullptr, surface->getCanvas());
        am::SetLayerBreak(nullptr);
        chip->flushAndSubmit(surface.get(), GrSyncCpu::kYes);
        std::vector<uint8_t> rgba((size_t)info.computeMinByteSize());
        surface->readPixels(info, rgba.data(), info.minRowBytes(), 0, 0);
        return rgba;
    };
    const std::vector<uint8_t> whole = draw(false), parts = draw(true);
    std::printf("group in cuts: %d cuts, most apart %d, %d empty values\n", cuts, MostApart(whole, parts), (int)std::count(whole.begin(), whole.end(), 0));
    Expect(cuts >= 4 && std::count(whole.begin(), whole.end(), 0) < 200 * 200 * 3 && MostApart(whole, parts) <= 1, "group in cuts: looks like the group drawn in one piece");
}

void RasterTransformOfAMovingLayer() {
    const auto draw = [](const std::string& scale, const std::string& blur) {
        return Part("<scene width=\"200\" height=\"200\" fps=\"30\" bgcolor=\"#ff206080\"><shape id=\"1\" startTime=\"0\" endTime=\"1000\" fillType=\"color\" s=\".rect\"><transform><location value=\"100,100,0\"/></transform>"
                    "<fillColor value=\"#fff0e040\"/><property name=\"size\" type=\"vec2\" value=\"60,40\"/><effect id=\"absent.rastertransform\"><property name=\"scale\" type=\"float\"" + scale + "</property></effect>" + blur + "</shape></scene>",
                    0, 0, 200, 200, "<effect id=\"absent.rastertransform\" sksl=\"uniform shader image; uniform float2 size; uniform float scale; half4 main(float2 p) { return image.eval(size * 0.5 + (p - size * 0.5) / scale); }\"/>");
    };
    const std::string growing = "><kf t=\"0.45\" v=\"0.6\"/><kf t=\"0.55\" v=\"1.4\"/>", blur = "<effect id=\"absent.motionblur\"/>";
    std::vector<float> exact(200 * 200 * 4);
    for (int i = 0; i < 64; i++) {
        const std::vector<uint8_t> still = draw(" value=\"" + std::to_string(1 + ((i + 0.5f) / 64 - 0.5f) / 30 * 8) + "\">", "");
        for (size_t k = 0; k < still.size(); k++) exact[k] += still[k] / 64.0f;
    }
    const std::vector<uint8_t> sharp = draw(growing, ""), steady = draw(" value=\"1\">", ""), steadyBlur = draw(" value=\"1\">", blur);
    const auto apart = [&](const std::vector<uint8_t>& drawn) {
        double sum = 0;
        for (size_t k = 0; k < exact.size(); k++) sum += std::fabs(exact[k] - drawn[k]);
        return sum / exact.size();
    };
    am::SetFastShutterBlur(true);
    const double playing = apart(draw(growing, blur));
    am::SetFastShutterBlur(false);
    const double without = apart(sharp), full = apart(draw(growing, blur));
    std::printf("raster transform with motion blur: %.2f from the exact blur, %.2f while playing, %.2f without blur\n", full, playing, without);
    Expect(full < without / 4 && playing < without / 2, "raster transform: motion blur follows its keyframes");
    Expect(MostApart(steady, steadyBlur) == 0, "raster transform without keyframes: motion blur changes nothing");
}

void TilesOfAMovingLayer() {
    am::SetFastShutterBlur(true);
    const std::vector<uint8_t> drawn = Part(
        "<scene width=\"300\" height=\"200\"><shape id=\"1\" startTime=\"0\" endTime=\"1000\" fillType=\"color\" s=\".rect\"><transform><location><kf t=\"0\" v=\"0,100,0\"/><kf t=\"1\" v=\"300,100,0\"/></location>"
        "<rotation><kf t=\"0\" v=\"0\"/><kf t=\"1\" v=\"300\"/></rotation></transform><fillColor value=\"#ffffffff\"/><property name=\"size\" type=\"vec2\" value=\"80,60\"/><effect id=\"absent.tiles\"/><effect id=\"absent.motionblur\"/></shape></scene>",
        0, 0, 300, 200, "<effect id=\"absent.tiles\" sksl=\"uniform shader image; uniform float2 size; half4 main(float2 p) { return image.eval(clamp(mod(p, size), size * 0.5, size * 0.5)); }\"/>");
    am::SetFastShutterBlur(false);
    int least = 255;
    for (size_t i = 0; i < drawn.size(); i++) least = std::min(least, (int)drawn[i]);
    std::printf("tiles of a moving layer while playing: darkest %d\n", least);
    Expect(least >= 253, "tiles of a moving layer: no dark line at the edge of the picture while playing");
}

void GlassInAGroup() {
    std::string order;
    const std::function<void()> step = [&] { order += "step "; };
    const auto shape = [](int id, const std::string& effect) {
        return "<shape id=\"" + std::to_string(id) + "\" startTime=\"0\" endTime=\"1000\" fillType=\"color\" s=\".circle\"><transform><location value=\"100,100,0\"/></transform>"
               "<fillColor value=\"#ffffffff\"/><property name=\"size\" type=\"vec2\" value=\"90,90\"/>" + effect + "</shape>";
    };
    kept = [&](SkCanvas*) { order += "keep "; };
    const auto draw = [&] {
        order.clear();
        Part("<scene width=\"200\" height=\"200\"><embedScene id=\"1\" startTime=\"0\" endTime=\"1000\"><transform><location value=\"100,100,0\"/></transform><scene width=\"200\" height=\"200\">" +
             shape(2, "") + shape(3, "<effect id=\"user.glass\"/>") + shape(4, "<effect id=\"user.glass\"/>") + "</scene></embedScene></scene>", 0, 0, 200, 200,
             "<effect id=\"user.glass\" sksl=\"uniform shader image; uniform shader backdrop; half4 main(float2 p) { return backdrop.eval(p) * image.eval(p).a; }\"/>");
        return order;
    };
    am::SetLayerBreak(&step);
    Expect(draw() == "keep step keep step ", "glass in a group: an export drawn in steps keeps the group's picture before a layer reads it");
    am::SetBreakEvery(true);
    const std::string every = draw();
    am::SetBreakEvery(false);
    Expect(every == "step keep step keep step step ", "iPhone and computers: an export pauses after every layer, also after plain ones");
    am::SetLayerBreak(nullptr);
    am::SetPreviewSettle(&step);
    Expect(draw() == "keep keep ", "glass in a group: the preview at rest keeps it too");
    am::SetPreviewSettle(nullptr);
    Expect(draw().empty(), "glass in a group: nothing to keep when the picture is drawn in one go");
    kept = nullptr;
}
#endif

void ShakesOnTheProcessor() {
    const auto steps = [](const std::string& keys) {
        int drawn = 0;
        const std::function<void()> count = [&] { drawn++; };
        am::SetLayerBreak(&count);
        Part("<scene width=\"640\" height=\"360\" fps=\"30\" totalTime=\"1000\"><shape id=\"1\" startTime=\"0\" endTime=\"1000\" fillType=\"color\" s=\".rect\"><transform><location>" + keys +
             "</location></transform><fillColor value=\"#ffff4020\"/><property name=\"size\" type=\"vec2\" value=\"60,40\"/><effect id=\"user.light\"/><effect id=\"absent.motionblur\"/></shape></scene>",
             0, 0, 640, 360, "<effect id=\"user.light\" sksl=\"uniform shader image; half4 main(float2 p) { return image.eval(p).bgra; }\"/>");
        am::SetLayerBreak(nullptr);
        return drawn;
    };
    const int even = steps("<kf t=\"0\" v=\"100,180,0\"/><kf t=\"1\" v=\"700,180,0\"/>");
    const int shake = steps("<kf t=\"0.485\" v=\"100,60,0\"/><kf t=\"0.495\" v=\"500,300,0\"/><kf t=\"0.505\" v=\"100,300,0\"/><kf t=\"0.515\" v=\"500,60,0\"/>");
    std::printf("moving layer on the processor: even %d, shake %d\n", even, shake);
    Expect(even <= 3, "shake: an even move is drawn once and smeared");
    Expect(shake >= 8, "shake: a hard shake is drawn in steps on the processor, the smear takes longer there");
}

void HugeNumbers() {
    am::Scene scene;
    std::string error;
    Expect(am::ParseScene("<scene width=\"100\" height=\"100\"><shape id=\"1\" startTime=\"-9999999999\" endTime=\"9999999999\" s=\".circle\"/></scene>",
                          &scene, &error) && scene.layers.size() == 1, "numbers: scene parses");
    Expect(scene.layers.size() == 1 && scene.layers[0].startTime == INT32_MIN && scene.layers[0].endTime == INT32_MAX,
           "numbers: integers past the int range are clamped, not wrapped");
}

SkColor At(const std::vector<uint8_t>& rgba, int width, int x, int y) {
    const uint8_t* p = &rgba[((size_t)y * width + x) * 4];
    return SK_R32_SHIFT == 0 ? SkColorSetARGB(p[3], p[0], p[1], p[2]) : SkColorSetARGB(p[3], p[2], p[1], p[0]);
}

bool Near(SkColor c, int r, int g, int b) {
    return std::abs((int)SkColorGetR(c) - r) < 12 && std::abs((int)SkColorGetG(c) - g) < 12 && std::abs((int)SkColorGetB(c) - b) < 12;
}

void ShadowsOfLights() {
    auto quad = std::make_shared<am::Model>();
    quad->positions = {-0.5f, -0.5f, 0, 0.5f, -0.5f, 0, 0.5f, 0.5f, 0, -0.5f, 0.5f, 0};
    quad->normals = {0, 0, -1, 0, 0, -1, 0, 0, -1, 0, 0, -1};
    quad->uvs.resize(8);
    quad->colors.assign(4, 0xffffffff);
    quad->triangles = {0, 2, 1, 0, 3, 2};
    quad->slots = {-1, -1};
    quad->twoSided = true;
    auto real = std::make_shared<am::Model>(*quad);
    real->parts = {0, 0};
    real->surfaces.resize(1);
    am::SetModel("quad", quad);
    am::SetModel("real:quad", real);
    const auto card = [](int id, const char* shape, const char* at, const char* half, const char* turn = "0,0") {
        return "<shape id=\"" + std::to_string(id) + "\" startTime=\"0\" endTime=\"1000\" fillType=\"color\" threeD=\"true\" s=\"" + shape + "\"><transform><location value=\"" + at + "\"/><tilt value=\"" + turn +
               "\"/></transform><fillColor value=\"#ffffffff\"/><property name=\"size\" type=\"vec2\" value=\"" + half + "\"/></shape>";
    };
    const auto model = [](const char* at, const char* size, const char* look = "") {
        return std::string("<model id=\"7\" startTime=\"0\" endTime=\"1000\" src=\"quad\" ") + look + "><transform><location value=\"" + at + "\"/></transform><property name=\"size\" type=\"float\" value=\"" + size + "\"/></model>";
    };
    const auto light = [](const char* more, const char* place = "<location value=\"200,200,-346\"/><tilt value=\"0,-45\"/>") {
        return std::string("<light id=\"9\" startTime=\"0\" endTime=\"1000\" ") + more + "><transform>" + place +
               "</transform><property name=\"shadowStrength\" type=\"float\" value=\"0.5\"/><property name=\"shadowSoftness\" type=\"float\" value=\"0\"/></light>";
    };
    const auto draw = [](const std::string& layers) { return Part("<scene width=\"400\" height=\"400\" depthOrder=\"true\">" + layers + "</scene>", 0, 0, 400, 400); };
    const auto level = [](const std::vector<uint8_t>& p, int x, int y) { return (int)SkColorGetR(At(p, 400, x, y)); };
    const std::string wall = card(1, ".rect", "200,200,0", "190,190"), disc = card(2, ".circle", "150,200,-40", "30,30");
    const char* const on = "type=\"directional\" shadows=\"true\"";

    am::Scene parsed;
    std::string error;
    Expect(am::ParseScene("<scene width=\"9\" height=\"9\">" + light("type=\"point\"") + light("type=\"ambient\" shadows=\"true\"") + light(on) + "</scene>", &parsed, &error), "shadows: lights parse");
    const am::LightSet set = am::SceneLights(parsed.layers, 0);
    Expect(set.count == 3 && !set.lights[0].shadow && !set.lights[1].shadow && set.lights[2].shadow, "shadows: only a directional or point light with the switch on throws them");

    const std::vector<uint8_t> none = draw(wall + disc), off = draw(wall + disc + light("type=\"directional\"")), dark = draw(wall + disc + light(on));
    Expect(none == off, "shadows: a light without the switch changes nothing");
    Expect(level(dark, 200, 200) > 120 && level(dark, 200, 200) < 136, "shadows: the wall is darker by the strength behind the disc");
    Expect(level(dark, 226, 200) == 255 && level(dark, 217, 173) == 255, "shadows: the shadow has the outline of the disc and lies where the light throws it");
    Expect(level(dark, 145, 200) == 255, "shadows: the disc itself stays bright");
    const std::vector<uint8_t> slim = draw(card(1, ".rect", "200,200,0", "190,12") + disc + light(on));
    Expect(level(slim, 200, 205) < 136 && SkColorGetA(At(slim, 400, 200, 218)) == 0, "shadows: the shadow is cut to the layer it falls on");
    const std::vector<uint8_t> behind = draw(wall + card(2, ".circle", "150,200,40", "30,30") + light(on));
    Expect(level(behind, 200, 200) == 255 && level(behind, 150, 200) == 255, "shadows: a layer behind the wall throws none on it");
    const std::vector<uint8_t> floor = draw(card(1, ".rect", "200,300,0", "190,150", "90,0") + card(2, ".rect", "200,270,0", "40,30") + light(on, "<tilt value=\"45,180\"/>"));
    Expect(level(floor, 200, 309) < 136 && level(floor, 200, 330) == 255 && level(floor, 260, 309) == 255, "shadows: a standing card throws its shadow onto the floor, away from the light");

    const std::vector<uint8_t> near = draw(wall + card(2, ".rect", "200,200,-40", "30,30") + light("type=\"point\" shadows=\"true\"", "<location value=\"200,200,-200\"/>"));
    Expect(level(near, 235, 200) < 136 && level(near, 240, 200) == 255, "shadows: a point light makes the shadow larger than the layer");

    const std::vector<uint8_t> thrown = draw(wall + model("150,200,-40", "60") + light(on));
    Expect(level(thrown, 200, 200) < 136 && level(thrown, 217, 173) < 136 && level(thrown, 226, 200) == 255, "shadows: a 3D model throws its own outline");
    for (const char* look : {"", "look=\"real\""}) {
        const std::vector<uint8_t> plain = draw(model("200,200,0", "160", look) + disc + light("type=\"directional\"")), shaded = draw(model("200,200,0", "160", look) + disc + light(on));
        Expect(level(shaded, 200, 200) < level(plain, 200, 200) * 0.9f, "shadows: a disc throws a shadow onto a 3D model");
        Expect(std::abs(level(shaded, 240, 200) - level(plain, 240, 200)) <= 2, "shadows: the model stays bright beside the shadow");
    }
}

void LightFromAPhoto() {
    auto surface = SkSurfaces::Raster(SkImageInfo::MakeN32Premul(256, 128));
    surface->getCanvas()->clear(SK_ColorRED);
    SkPaint right;
    right.setColor(SK_ColorBLUE);
    surface->getCanvas()->drawRect(SkRect::MakeXYWH(128, 0, 128, 128), right);
    const sk_sp<SkImage> picture = surface->makeImageSnapshot();
    const auto draw = [&](const char* look, const std::string& light) {
        am::Scene scene;
        std::string error;
        Expect(am::ParseScene("<scene width=\"200\" height=\"200\" depthOrder=\"true\"><model id=\"7\" startTime=\"0\" endTime=\"1000\" src=\"quad\" " + std::string(look) +
                              "><transform><location value=\"100,100,0\"/></transform><property name=\"size\" type=\"float\" value=\"100\"/></model>" + light + "</scene>", &scene, &error), "photo light: scene parses");
        const SkImageInfo info = SkImageInfo::Make(200, 200, kRGBA_8888_SkColorType, kPremul_SkAlphaType);
        std::vector<uint8_t> rgba((size_t)info.computeMinByteSize());
        auto to = SkSurfaces::Raster(info);
        am::DrawScene(to->getCanvas(), scene, 500, [&](const std::string& uri, int64_t) { return uri == "room" ? picture : nullptr; });
        to->readPixels(info, rgba.data(), info.minRowBytes(), 0, 0);
        return rgba;
    };
    const auto photo = [](const char* turn, const char* more = "fillType=\"media\" fillImage=\"room\"") {
        return "<light id=\"9\" startTime=\"0\" endTime=\"1000\" type=\"photo\" " + std::string(more) + "><property name=\"photoTurn\" type=\"float\" value=\"" + turn + "\"/></light>";
    };
    for (const char* look : {"", "look=\"real\""}) {
        const SkColor blue = At(draw(look, photo("90")), 200, 100, 100), red = At(draw(look, photo("-90")), 200, 100, 100);
        Expect(SkColorGetB(blue) > SkColorGetR(blue) + 60 && SkColorGetR(red) > SkColorGetB(red) + 60, "photo light: a model takes the color of the side it faces, and turning the photo changes it");
        Expect(draw(look, photo("0", "")) == draw(look, ""), "photo light: without a photo nothing changes");
        Expect(draw(look, photo("0", "fillType=\"media\" fillImage=\"gone\"")) == draw(look, ""), "photo light: a missing photo changes nothing");
    }
}

std::string Boxed(const std::string& inside, const std::string& transform = "") {
    return "<scene width=\"200\" height=\"200\" fps=\"30\" totalTime=\"1000\"><shape id=\"1\" startTime=\"0\" endTime=\"1000\" fillType=\"color\" s=\".rect\">"
           "<transform><location value=\"100,100,0\"/>" + transform + "</transform><fillColor value=\"#ff0000ff\"/><property name=\"size\" type=\"vec2\" value=\"50,50\"/>" +
           inside + "</shape></scene>";
}

void PaintOnLayers() {
    am::Scene scene;
    std::string error;
    const std::string paint = "<paint><stroke color=\"#ffff0000\" width=\"10.0\" type=\"pen\" points=\"-80.00,-20.00,1.00;80.00,-20.00,1.00\"/>"
                              "<stroke color=\"#ffffffff\" width=\"16.0\" type=\"eraser\" points=\"20.00,-80.00,1.00;20.00,80.00,1.00\"/></paint>";
    Expect(am::ParseScene(Boxed(paint), &scene, &error) && scene.layers.size() == 1 && scene.layers[0].paint.size() == 2, "paint: strokes parse into the layer");
    const std::vector<uint8_t> direct = Render(scene, false, 200, 200);
    Expect(Near(At(direct, 200, 100, 80), 255, 0, 0), "paint: the pen stroke draws over the layer");
    Expect(Near(At(direct, 200, 100, 120), 0, 0, 255), "paint: the layer shows where nothing was painted");
    Expect(Near(At(direct, 200, 120, 120), 0, 0, 0), "paint: the eraser removes the layer's own pixels");
    Expect(Near(At(direct, 200, 30, 80), 0, 0, 0), "paint: strokes stay inside the layer's box");
    Expect(MostApart(direct, Render(scene, true, 200, 200)) <= 2, "paint: a picture recorder draws the same");
    Expect(am::ParseScene(Boxed(paint, "<opacity value=\"0.5\"/>"), &scene, &error), "paint: faded scene parses");
    Expect(Near(At(Render(scene, false, 200, 200), 200, 100, 80), 128, 0, 0), "paint: opacity fades the layer and its paint as one picture");
}

std::string Brushed(const std::string& look) {
    std::string points;
    for (int x = -80; x <= 80; x += 8) points += std::to_string(x) + ".00,0.00,1.00;";
    return "<scene width=\"200\" height=\"200\" fps=\"30\" totalTime=\"1000\"><drawing id=\"1\" startTime=\"0\" endTime=\"1000\" fillType=\"none\">"
           "<transform><location value=\"100,100,0\"/></transform><stroke color=\"#ffffffff\" width=\"30.0\" type=\"brush\" points=\"" + points + "\" " + look + "/></drawing></scene>";
}

void BrushLooks() {
    am::Scene scene;
    std::string error;
    Expect(am::ParseScene(Brushed("hardness=\"0.00\" brush=\"soft\" minSize=\"0.600\" spacing=\"0.080\" flow=\"0.300\" fade=\"0.600\""), &scene, &error) &&
           scene.layers.size() == 1 && scene.layers[0].strokes.size() == 1 && scene.layers[0].strokes[0].brushed, "brushes: a soft stroke parses");
    const std::vector<uint8_t> soft = Render(scene, false, 200, 200);
    const int middle = SkColorGetR(At(soft, 200, 100, 100)), edge = SkColorGetR(At(soft, 200, 100, 112));
    Expect(middle > 150 && edge < middle - 60, "brushes: soft dabs are strong in the middle and fade to the edge");
    Expect(MostApart(soft, Render(scene, true, 200, 200)) <= 2, "brushes: stamped dabs draw the same through a picture recorder");
    Expect(am::ParseScene(Brushed("hardness=\"0.80\" brush=\"pencil\" minSize=\"0.700\" spacing=\"0.080\" flow=\"0.600\" fade=\"0.700\" grain=\"0.600\" grainSize=\"1.200\""), &scene, &error),
           "brushes: a pencil stroke parses");
    const std::vector<uint8_t> pencil = Render(scene, false, 200, 200);
    int low = 255, high = 0;
    for (int x = 40; x <= 160; x++) {
        const int v = SkColorGetR(At(pencil, 200, x, 100));
        low = std::min(low, v);
        high = std::max(high, v);
    }
    Expect(high > 200 && high - low > 60, "brushes: pencil grain breaks up the stroke");
    Expect(am::ParseScene(Brushed(""), &scene, &error), "brushes: a classic stroke parses");
    const std::vector<uint8_t> classic = Render(scene, false, 200, 200);
    Expect(am::ParseScene(Brushed("brush=\"hard\" minSize=\"1.000\""), &scene, &error), "brushes: a hard stroke parses");
    Expect(MostApart(classic, Render(scene, false, 200, 200)) == 0, "brushes: a hard brush at full pressure is the classic brush");
}

void BrushMasks() {
    am::Scene scene;
    std::string error;
    const std::string strokes = "<stroke color=\"#ffffffff\" width=\"20.0\" type=\"pen\" points=\"-80.00,0.00,1.00;80.00,0.00,1.00\"/>"
                                "<stroke color=\"#ffffffff\" width=\"10.0\" type=\"eraser\" points=\"0.00,-80.00,1.00;0.00,80.00,1.00\"/>";
    Expect(am::ParseScene(Boxed("<brushMask>" + strokes + "</brushMask>"), &scene, &error) && scene.layers.size() == 1 &&
           scene.layers[0].brushMask.strokes.size() == 2 && am::BrushMasked(scene.layers[0]), "mask: strokes parse into the layer");
    const std::vector<uint8_t> masked = Render(scene, false, 200, 200);
    Expect(Near(At(masked, 200, 75, 100), 0, 0, 0), "mask: the brush hides the layer");
    Expect(Near(At(masked, 200, 100, 100), 0, 0, 255), "mask: the restore brush brings it back");
    Expect(Near(At(masked, 200, 75, 75), 0, 0, 255), "mask: the rest of the layer stays");
    Expect(MostApart(masked, Render(scene, true, 200, 200)) <= 2, "mask: a picture recorder draws the same");
    Expect(am::TopLayerAt(scene, 500, 75, 100, [](const std::string&, int64_t) { return sk_sp<SkImage>(); }) == 0, "mask: a hidden part is not picked");
    Expect(am::ParseScene(Boxed("<brushMask invert=\"true\">" + strokes + "</brushMask>"), &scene, &error), "mask: inverted scene parses");
    const std::vector<uint8_t> cut = Render(scene, false, 200, 200);
    Expect(Near(At(cut, 200, 75, 100), 0, 0, 255) && Near(At(cut, 200, 75, 75), 0, 0, 0), "mask: inverted keeps only the painted part");
    Expect(am::ParseScene(Boxed("<brushMask on=\"false\">" + strokes + "</brushMask>"), &scene, &error) && !am::BrushMasked(scene.layers[0]), "mask: switched off");
    Expect(Near(At(Render(scene, false, 200, 200), 200, 75, 100), 0, 0, 255), "mask: switched off shows the whole layer");
}

void SpriteControllers() {
    auto solid = [](uint8_t r, uint8_t g, uint8_t b) -> sk_sp<SkImage> {
        SkImageInfo info = SkImageInfo::Make(4, 4, kRGBA_8888_SkColorType, kPremul_SkAlphaType);
        std::vector<uint8_t> px(4 * 4 * 4);
        for (size_t i = 0; i < px.size(); i += 4) { px[i] = r; px[i + 1] = g; px[i + 2] = b; px[i + 3] = 255; }
        return SkImages::RasterFromData(info, SkData::MakeWithCopy(px.data(), px.size()), 16);
    };
    auto split = []() -> sk_sp<SkImage> {
        SkImageInfo info = SkImageInfo::Make(4, 4, kRGBA_8888_SkColorType, kPremul_SkAlphaType);
        std::vector<uint8_t> px(4 * 4 * 4, 255);
        for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++) {
            const size_t i = (size_t)(y * 4 + x) * 4;
            px[i] = x < 2 ? 255 : 0;
            px[i + 1] = 0;
            px[i + 2] = x < 2 ? 0 : 255;
            px[i + 3] = 255;
        }
        return SkImages::RasterFromData(info, SkData::MakeWithCopy(px.data(), px.size()), 16);
    };
    std::map<std::string, sk_sp<SkImage>> bank = {
        {"idle", solid(255, 255, 255)},
        {"r0", solid(255, 0, 0)},
        {"r1", solid(255, 160, 0)},
        {"l0", solid(0, 0, 255)},
        {"l1", solid(0, 200, 255)},
        {"u0", solid(0, 255, 0)},
        {"sheet", split()},
    };
    am::MediaPictures pics = [&](const std::string& uri, int64_t) -> sk_sp<SkImage> {
        auto it = bank.find(uri);
        return it == bank.end() ? nullptr : it->second;
    };
    const std::string xml =
        "<scene width=\"200\" height=\"200\" fps=\"30\" totalTime=\"4000\" bgcolor=\"#ff000000\">"
        "<shape id=\"1\" s=\".rect\" startTime=\"0\" endTime=\"4000\" fillType=\"media\" fillImage=\"idle\">"
        "<transform><location>"
        "<kf t=\"0.0\" v=\"40,100,0\"/>"
        "<kf t=\"0.25\" v=\"160,100,0\"/>"
        "<kf t=\"0.50\" v=\"160,100,0\"/>"
        "<kf t=\"0.75\" v=\"40,100,0\"/>"
        "<kf t=\"1.0\" v=\"40,40,0\"/>"
        "</location></transform>"
        "<property name=\"size\" type=\"vec2\" value=\"20,20\"/>"
        "<property name=\"spriteState\" type=\"float\"><kf t=\"0.0\" v=\"0\"/><kf t=\"0.9\" v=\"1\"/></property>"
        "<effect id=\"absent.spritecontroller\" hidden=\"false\"><property name=\"moveFrom\" type=\"float\" value=\"15\"/>"
        "<spriteState id=\"idle\" name=\"Idle\" trigger=\"idle\" fps=\"4\" loop=\"true\"><spriteFrame uri=\"idle\"/></spriteState>"
        "<spriteState id=\"right\" name=\"Right\" trigger=\"right\" fps=\"4\" loop=\"true\"><spriteFrame uri=\"r0\"/><spriteFrame uri=\"r1\"/></spriteState>"
        "<spriteState id=\"left\" name=\"Left\" trigger=\"left\" fps=\"4\" loop=\"true\"><spriteFrame uri=\"l0\"/><spriteFrame uri=\"l1\"/></spriteState>"
        "<spriteState id=\"up\" name=\"Up\" trigger=\"up\" fps=\"4\" loop=\"true\"><spriteFrame uri=\"u0\"/></spriteState>"
        "</effect></shape></scene>";
    am::Scene scene;
    std::string error;
    Expect(am::ParseScene(xml, &scene, &error) && scene.layers.size() == 1 && scene.layers[0].sprite, "sprite: parses controller");
    auto drawAt = [&](double ms) {
        std::vector<uint8_t> rgba(200 * 200 * 4);
        SkImageInfo info = SkImageInfo::Make(200, 200, kRGBA_8888_SkColorType, kPremul_SkAlphaType);
        sk_sp<SkSurface> s = SkSurfaces::Raster(info);
        s->getCanvas()->clear(SK_ColorBLACK);
        am::DrawScene(s->getCanvas(), scene, ms, pics);
        s->readPixels(info, rgba.data(), 200 * 4, 0, 0);
        return rgba;
    };
    const auto r0 = drawAt(100);
    Expect(Near(At(r0, 200, 52, 100), 255, 0, 0), "sprite: moving right frame 0 draws r0");
    const auto r1 = drawAt(350);
    Expect(Near(At(r1, 200, 82, 100), 255, 160, 0), "sprite: moving right frame 1 draws r1");
    const auto stopR = drawAt(1500);
    Expect(Near(At(stopR, 200, 160, 100), 255, 0, 0), "sprite: stopping holds last direction frame 0");
    const auto l0 = drawAt(2100);
    Expect(Near(At(l0, 200, 148, 100), 0, 0, 255), "sprite: moving left frame 0 draws l0");
    const auto l1 = drawAt(2350);
    Expect(Near(At(l1, 200, 118, 100), 0, 200, 255), "sprite: moving left frame 1 draws l1");
    const auto u0 = drawAt(3200);
    Expect(Near(At(u0, 200, 40, 88), 0, 255, 0), "sprite: moving up draws u0");
    const auto manual = drawAt(3800);
    Expect(Near(At(manual, 200, 40, 52), 255, 255, 255), "sprite: manual keyframe overrides auto movement");

    const std::string mirrorXml =
        "<scene width=\"100\" height=\"100\" fps=\"30\" totalTime=\"1000\" bgcolor=\"#ff000000\">"
        "<shape id=\"1\" s=\".rect\" startTime=\"0\" endTime=\"1000\" fillType=\"media\" fillImage=\"sheet\">"
        "<transform><location><kf t=\"0.0\" v=\"80,50,0\"/><kf t=\"1.0\" v=\"20,50,0\"/></location></transform>"
        "<property name=\"size\" type=\"vec2\" value=\"20,20\"/>"
        "<effect id=\"absent.spritecontroller\" hidden=\"false\"><property name=\"directions\" type=\"float\" value=\"1\"/><property name=\"moveFrom\" type=\"float\" value=\"10\"/>"
        "<spriteState id=\"right\" name=\"Right\" trigger=\"right\" fps=\"4\" loop=\"true\"><spriteFrame uri=\"sheet\"/></spriteState>"
        "</effect></shape></scene>";
    am::Scene mirrorScene;
    Expect(am::ParseScene(mirrorXml, &mirrorScene, &error), "sprite: mirror scene parses");
    std::vector<uint8_t> mrgba(100 * 100 * 4);
    SkImageInfo minfo = SkImageInfo::Make(100, 100, kRGBA_8888_SkColorType, kPremul_SkAlphaType);
    sk_sp<SkSurface> ms = SkSurfaces::Raster(minfo);
    ms->getCanvas()->clear(SK_ColorBLACK);
    am::DrawScene(ms->getCanvas(), mirrorScene, 500, pics);
    ms->readPixels(minfo, mrgba.data(), 100 * 4, 0, 0);
    Expect(Near(At(mrgba, 100, 42, 50), 0, 0, 255) && Near(At(mrgba, 100, 58, 50), 255, 0, 0), "sprite: auto-mirrors right sprite when moving left");
}

#ifdef RENDER_BENCH_SWEEP
void SweepPaces() {
    am::SweepPace pace;
    for (int i = 0; i < 300; i++) pace.drawn(i % 4 ? 9 : 25, 60);
    Expect(pace.on(), "zoom blur stays when only some pictures are late");
    for (int i = 0; i < 300; i++) pace.drawn(30, 30);
    Expect(pace.on(), "zoom blur stays at 30 fps when 30 ms are enough");
    for (int i = 0; i < 30; i++) pace.drawn(i % 4 ? 22 : 15, 60);
    Expect(!pace.on(), "zoom blur goes when most pictures are late");
    am::SweepPace broken;
    broken.drawn(5, 0);
    Expect(broken.on(), "zoom blur with no frame rate");
}
#endif

}

int main() {
#ifdef RENDER_BENCH_SWEEP
    SweepPaces();
#endif
    PaintOnLayers();
    BrushLooks();
    BrushMasks();
    FixedGroups();
    AddedEffectImages();
    WallsTheCameraPasses();
    BordersOfGroups();
    TiltedGroupsOnASmallerChip();
    SpinSums();
    BlurAtTheEdge();
    PartOfAGroup();
    EdgesOfTiles();
    WideGlowsAfterTiles();
    LayersInASteepGroup();
    GlowOfAMovingLayer();
    GlassOfAMovingLayer();
#ifdef RENDER_BENCH_KEEP
    GlassInAGroup();
    GroupInCuts();
    TilesOfAMovingLayer();
    RasterTransformOfAMovingLayer();
#endif
    ShakesOnTheProcessor();
    HugeNumbers();
    ShadowsOfLights();
    LightFromAPhoto();
    SpriteControllers();
    std::printf("engine_test: %d failures\n", failures);
    return failures ? 1 : 0;
}
