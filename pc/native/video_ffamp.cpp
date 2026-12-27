#include "video.h"
#include "drawing_watch.h"
#ifndef __APPLE__
#include "planes.h"
#endif
#include "absent/media.h"
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <condition_variable>
#include <cstdlib>
#include <cstring>
#include <map>
#include <memory>
#include <mutex>
#include <set>
#include <thread>
#include <vector>
#include "include/core/SkColorSpace.h"
#include "include/core/SkData.h"
#include "include/gpu/ganesh/GrDirectContext.h"
#include "include/gpu/ganesh/SkImageGanesh.h"
#include <new>
#ifdef __APPLE__
#include <TargetConditionals.h>
#endif

sk_sp<SkImage> FfampCopy(GrDirectContext* context, const absent::Frame& frame, bool alpha) {
    auto* pixels = new (std::nothrow) std::vector<uint8_t>;
    if (!pixels) return nullptr;
    bool copied = false;
    try {
        copied = absent::copyBGRA(frame, *pixels);
    } catch (...) {
    }
    if (!copied) {
        delete pixels;
        return nullptr;
    }
    const size_t rowBytes = (size_t)frame.width * 4;
    auto data = SkData::MakeWithProc(pixels->data(), pixels->size(), [](const void*, void* c) { delete static_cast<std::vector<uint8_t>*>(c); }, pixels);
    const auto info = SkImageInfo::Make(frame.width, frame.height, kBGRA_8888_SkColorType, alpha ? kUnpremul_SkAlphaType : kOpaque_SkAlphaType, SkColorSpace::MakeSRGB());
    auto image = SkImages::RasterFromData(info, std::move(data), rowBytes);
    if (image && context) {
        auto uploaded = SkImages::TextureFromImage(context, image.get());
        if (uploaded) image = uploaded;
    }
    return image;
}

#ifndef __APPLE__
sk_sp<SkImage> FfampImage(GrDirectContext* context, const absent::Frame& frame) {
    if (auto image = PlanesImage(context, frame)) return image;
    return FfampCopy(context, frame, true);
}
#endif

namespace {

constexpr int64_t kAhead = 3;
constexpr auto kIdle = std::chrono::milliseconds(250);
#if defined(__APPLE__) && TARGET_OS_IPHONE
constexpr size_t kLanes = 4;
constexpr size_t kKeptLanes = 1;
#else
constexpr size_t kLanes = 8;
constexpr size_t kKeptLanes = 3;
#endif
constexpr auto kForgotten = std::chrono::seconds(10);
constexpr int64_t kConvertedPixels = 2560 * 1600;
constexpr int kLiveWaitMs = 1000;
constexpr int64_t kMostStride = 60;
constexpr int64_t kNearStride = 8;
#if defined(__APPLE__) && TARGET_OS_IPHONE
std::atomic<bool> FewerFrames{true};
constexpr int kPreviewSide = 1920;
#else
std::atomic<bool> FewerFrames{false};
constexpr int kPreviewSide = 0;
#endif
std::atomic<int> WantedSide{kPreviewSide};

int64_t Ahead() { return FewerFrames ? 1 : kAhead; }

struct Buffers : std::enable_shared_from_this<Buffers> {
    std::mutex lock;
    std::vector<std::unique_ptr<std::vector<uint8_t>>> spare;

    sk_sp<SkImage> wrap(const absent::Frame& frame) {
        std::unique_ptr<std::vector<uint8_t>> pixels;
        {
            std::lock_guard<std::mutex> hold(lock);
            if (!spare.empty()) {
                pixels = std::move(spare.back());
                spare.pop_back();
            }
        }
        if (!pixels) pixels = std::make_unique<std::vector<uint8_t>>();
        if (!absent::copyBGRA(frame, *pixels)) return nullptr;
        struct Back {
            std::weak_ptr<Buffers> home;
            std::unique_ptr<std::vector<uint8_t>> pixels;
        };
        auto* back = new Back{weak_from_this(), std::move(pixels)};
        auto data = SkData::MakeWithProc(back->pixels->data(), back->pixels->size(), [](const void*, void* c) {
            std::unique_ptr<Back> done(static_cast<Back*>(c));
            if (auto home = done->home.lock()) {
                std::lock_guard<std::mutex> hold(home->lock);
                if (home->spare.empty()) home->spare.push_back(std::move(done->pixels));
            }
        }, back);
        const auto info = SkImageInfo::Make(frame.width, frame.height, kBGRA_8888_SkColorType, kUnpremul_SkAlphaType, SkColorSpace::MakeSRGB());
        return SkImages::RasterFromData(info, std::move(data), (size_t)frame.width * 4);
    }
};

bool Hardware(const char* backend) {
    for (const char* name : {"videotoolbox", "mediafoundation-gpu", "d3d11va", "vaapi"}) if (std::strcmp(backend, name) == 0) return true;
    return false;
}

struct Lane {
    std::unique_ptr<absent::Reader> file;
    std::unique_ptr<absent::VideoDecoder> decoder;
    const absent::Track* track = nullptr;
    int64_t total = 0;
    int side = 0;
    std::mutex lock;
    std::condition_variable wake, ready;
    std::map<int64_t, absent::Frame> frames;
    std::map<int64_t, sk_sp<SkImage>> pictures;
    std::shared_ptr<Buffers> buffers = std::make_shared<Buffers>();
    std::set<int64_t> failed;
    int64_t want = -1, stride = 1, from = -1, target = -1, wantedBy = INT64_MIN, targetBy = INT64_MIN;
    bool quit = false, cut = false, dead = false;
    std::thread worker;
    int64_t at = -1, shownIndex = -1, owner = INT64_MIN;
    uint64_t used = 0;
    std::chrono::steady_clock::time_point usedAt, shownAt;
    bool warmed = false;
    sk_sp<SkImage> shown;

    void stop() {
        std::lock_guard<std::mutex> hold(lock);
        quit = true;
        if (decoder) decoder->interrupt(true);
        wake.notify_all();
    }

    ~Lane() {
        stop();
        if (worker.joinable()) worker.join();
    }

    bool start(const std::string& path) {
        try {
            auto opened = absent::Reader::open(path);
            const absent::Track* video = opened ? opened->first(absent::Kind::Video) : nullptr;
            if (!video) return false;
            const bool software = std::getenv("AM_VIDEO_SOFTWARE") || std::getenv("AM_VIDEO_AV1_REFUSE");
            auto made = absent::VideoDecoder::open(*opened, *video, nullptr, software, side);
            if (!made || !made->frames()) return false;
            std::lock_guard<std::mutex> hold(lock);
            file = std::move(opened);
            track = video;
            decoder = std::move(made);
            total = decoder->frames();
            return true;
        } catch (...) {
            return false;
        }
    }

    static std::unique_ptr<Lane> open(const std::string& path, bool later = false) {
        auto lane = std::make_unique<Lane>();
        lane->side = WantedSide.load();
        if (!later && !lane->start(path)) return nullptr;
        Lane* raw = lane.get();
        try {
            lane->worker = std::thread([raw, path, later] {
                if (!later || raw->start(path)) return raw->run();
                std::lock_guard<std::mutex> hold(raw->lock);
                raw->dead = true;
                raw->ready.notify_all();
            });
        } catch (...) {
            return nullptr;
        }
        return lane;
    }

    absent::Frame decode(int64_t index) {
        try {
            return decoder->frame((uint32_t)index);
        } catch (...) {
            return {};
        }
    }

    static bool Converted(const absent::Frame& frame) {
#ifdef __APPLE__
        return false;
#else
        return (int64_t)frame.width * frame.height <= kConvertedPixels && !PlanesFit(frame);
#endif
    }

    void run() {
        std::unique_lock<std::mutex> hold(lock);
        while (!quit) {
            int64_t next = -1;
            bool convert = false;
            const int64_t step = std::max<int64_t>(1, stride);
            const int64_t ahead = step > kNearStride ? 1 : Ahead();
            if (want >= 0) {
                const int64_t end = std::min(want + ahead * step, total - 1);
                for (int64_t i = want; i <= end && next < 0; i += step) {
                    const auto found = frames.find(i);
                    if (found == frames.end() && !failed.count(i)) next = i, convert = i <= want + step;
                    else if (found != frames.end() && i <= want + step && !pictures.count(i) && !failed.count(i) && Converted(found->second)) next = i, convert = true;
                }
            }
            if (next < 0) {
                wake.wait(hold);
                continue;
            }
            absent::Frame frame;
            const auto found = frames.find(next);
            const bool decoded = found != frames.end();
            if (decoded) frame = found->second;
            else target = next, targetBy = wantedBy;
            hold.unlock();
            if (!decoded) {
                const uint64_t fed = decoder->fed();
                frame = decode(next);
                DesktopWorked(int64_t(decoder->fed() - fed) + 1);
            }
            sk_sp<SkImage> picture;
            try {
                picture = frame && convert && Converted(frame) ? buffers->wrap(frame) : nullptr;
            } catch (...) {
                picture = nullptr;
            }
            hold.lock();
            target = -1;
            if (cut) {
                cut = false;
                if (quit) break;
                decoder->interrupt(false);
                if (!frame) continue;
            }
            try {
                if (!frame) failed.insert(next);
                else {
                    frames[next] = frame;
                    if (picture) pictures[next] = std::move(picture);
                    else if (convert && Converted(frame)) failed.insert(next);
                }
            } catch (...) {
                frames.clear();
                pictures.clear();
            }
            const int64_t reach = want + ahead * std::max(step, std::max<int64_t>(1, stride));
            const auto below = frames.lower_bound(want);
            const int64_t kept = below == frames.begin() ? -1 : std::prev(below)->first;
            std::erase_if(frames, [&](const auto& e) { return (e.first < want && e.first != kept) || e.first > reach; });
            std::erase_if(pictures, [&](const auto& e) { return (e.first < want && e.first != kept) || e.first > want + std::max<int64_t>(1, stride); });
            std::erase_if(failed, [&](int64_t i) { return i < want || i > reach; });
            ready.notify_all();
        }
    }

    int show(jlong desktop, const std::string& uri, int64_t index, int waitMs, int64_t layer) {
        if (GrDirectContext* context = DesktopContext(desktop); shown && !shown->isValid(context ? context->asRecorder() : nullptr)) {
            shown.reset();
            shownIndex = -1;
        }
        absent::Frame pick;
        sk_sp<SkImage> picture;
        bool have = false, gone = false;
        int64_t nearest = -1;
        {
            std::unique_lock<std::mutex> hold(lock);
            if (from < 0 || want < 0 || index < want || index - want > kMostStride) from = index;
            if (want >= 0 && index > want && index - want <= kMostStride) stride = index - want;
            else if (want >= 0 && index != want) stride = 1;
            want = index;
            wantedBy = layer;
            if (target >= 0 && !cut && (targetBy == layer || waitMs < 0) && std::abs(index - target) > kMostStride) {
                cut = true;
                decoder->interrupt(true);
            }
            wake.notify_one();
            if (waitMs < 0) {
                at = index;
                return frames.count(index) ? 1 : 0;
            }
            ready.wait_for(hold, std::chrono::milliseconds(std::max(waitMs, 0)), [&] {
                const auto found = frames.find(index);
                return dead || failed.count(index) || pictures.count(index) || (found != frames.end() && !Converted(found->second));
            });
            auto found = frames.find(index);
            if (found != frames.end()) {
                have = true;
                if (shownIndex != index || !shown) {
                    pick = found->second;
                    if (auto converted = pictures.find(index); converted != pictures.end()) picture = converted->second;
                }
            } else {
                gone = failed.count(index) != 0;
                if (waitMs < kLiveWaitMs) {
                    auto newest = frames.upper_bound(index);
                    const bool current = shown && shownIndex >= from && shownIndex <= index;
                    if (newest != frames.begin() && (--newest)->first >= from && newest->first != shownIndex && (!current || newest->first > shownIndex)) {
                        pick = newest->second;
                        nearest = newest->first;
                        if (auto converted = pictures.find(nearest); converted != pictures.end()) picture = converted->second;
                    }
                }
            }
        }
        if (pick) {
            GrDirectContext* context = DesktopContext(desktop);
            DrawingStep step("handing over a video picture");
            sk_sp<SkImage> made;
#ifndef __APPLE__
            made = PlanesImage(context, pick);
#endif
            if (!made) made = picture && context ? SkImages::TextureFromImage(context, picture.get()) : picture;
            if (!made) made = FfampImage(context, pick);
            if (made) {
                shown = std::move(made);
                shownIndex = nearest >= 0 ? nearest : index;
            } else if (nearest < 0) gone = true;
        }
        at = index;
        if (shown) { if (layer) DesktopInstallLayer(desktop, uri, layer, shown); else DesktopInstall(desktop, uri, shown); }
        if (have && shownIndex == index) return 1;
        return gone ? -1 : 0;
    }
};

void Retire(std::unique_ptr<Lane> lane) {
    if (!lane) return;
    lane->shown.reset();
    lane->stop();
    std::thread([dead = std::move(lane)]() mutable { dead.reset(); }).detach();
}

struct Video {
    std::string path;
    std::vector<std::unique_ptr<Lane>> lanes;
    std::vector<int64_t> times;
    uint64_t turns = 0;
    double info[7] = {};
    std::chrono::steady_clock::time_point batch, lastBatch;
    bool shownSinceWarm = true;
    size_t limit = kLanes;
    std::chrono::steady_clock::time_point limitedAt;

    ~Video() {
        for (auto& lane : lanes) lane->stop();
    }

    bool drop() {
        const size_t before = lanes.size();
        std::erase_if(lanes, [](const auto& lane) {
            std::lock_guard<std::mutex> hold(lane->lock);
            return lane->dead;
        });
        if (lanes.size() == before) return false;
        limit = std::max<size_t>(1, lanes.size());
        limitedAt = std::chrono::steady_clock::now();
        return true;
    }

    Lane* route(int64_t index, int64_t layer, bool warm = false) {
        const auto now = std::chrono::steady_clock::now();
        const int side = WantedSide.load();
        if (now - limitedAt > kForgotten) limit = kLanes;
        for (auto it = lanes.begin(); it != lanes.end();) {
            if ((*it)->side != side) { Retire(std::move(*it)); it = lanes.erase(it); }
            else ++it;
        }
        if (warm && shownSinceWarm) {
            lastBatch = batch;
            batch = now;
            shownSinceWarm = false;
        }
        const auto busy = [&](const Lane& lane) { return warm && lane.owner != layer && lane.at >= 0 && now - lane.usedAt < kIdle && (lane.warmed || lane.shownAt > lastBatch); };
        Lane* best = nullptr;
        int64_t gap = INT64_MAX;
        for (auto& lane : lanes) {
            if (busy(*lane)) continue;
            const int64_t d = index - lane->at;
            const int64_t score = lane->owner == layer ? -1 : d;
            if (lane->at >= 0 && d >= 0 && d <= 60 && score < gap) gap = score, best = lane.get();
        }
        for (auto& lane : lanes) if (!best && lane->owner == layer) best = lane.get();
        for (auto& lane : lanes) if (!best && lane->at < 0) best = lane.get();
        const size_t most = std::min<size_t>(limit, FewerFrames ? 2 : kLanes);
        const auto crowded = [&] { return !warm && lanes.size() < most && std::all_of(lanes.begin(), lanes.end(), [&](const auto& lane) { return lane->used + lanes.size() > turns; }); };
        if (!best && (lanes.size() < std::min<size_t>(3, most) || crowded())) {
            if (auto made = Lane::open(path, true)) best = lanes.emplace_back(std::move(made)).get();
        }
        if (!best) {
            for (auto& lane : lanes) if (!busy(*lane) && (!best || lane->used < best->used)) best = lane.get();
            if (!best) return nullptr;
        }
        best->used = ++turns;
        best->usedAt = now;
        best->warmed = warm;
        if (!warm) {
            best->shownAt = now;
            shownSinceWarm = true;
        }
        if (best->owner != layer) {
            const bool continuous = best->at >= 0 && index >= best->at && index - best->at <= 60;
            best->owner = layer;
            if (!continuous) best->from = -1;
            if (best->shownIndex != index) {
                best->shown.reset();
                best->shownIndex = -1;
            }
        }
        while (lanes.size() > kKeptLanes) {
            auto stale = std::min_element(lanes.begin(), lanes.end(), [](const auto& a, const auto& b) { return a->usedAt < b->usedAt; });
            if (stale->get() == best || now - (*stale)->usedAt <= kForgotten) break;
            Retire(std::move(*stale));
            lanes.erase(stale);
        }
        for (auto& lane : lanes) {
            if (lane.get() == best || now - lane->usedAt < kIdle) continue;
            std::lock_guard<std::mutex> hold(lane->lock);
            lane->pictures.clear();
        }
        return best;
    }

    int show(jlong desktop, const std::string& uri, int64_t t, int waitMs, int64_t layer) {
        auto it = std::upper_bound(times.begin(), times.end(), t);
        const int64_t index = it == times.begin() ? 0 : (it - times.begin()) - 1;
        for (;;) {
            Lane* lane = route(index, layer, waitMs < 0);
            if (!lane) return 0;
            const int found = lane->show(desktop, uri, index, waitMs, layer);
            if (!drop()) return found;
            if (lanes.empty()) return -1;
            if (waitMs < kLiveWaitMs) return found;
        }
    }
};

Video* Open(const std::string& path) {
    auto first = Lane::open(path);
    if (!first) return nullptr;
    auto v = std::make_unique<Video>();
    v->path = path;
    const absent::Track& t = *first->track;
    v->times.reserve((size_t)first->total);
    const int64_t origin = std::max(first->decoder->pts(0), t.mediaStart);
    for (int64_t i = 0; i < first->total; ++i) v->times.push_back((int64_t)std::llround((double)(first->decoder->pts((uint32_t)i) - origin) * 1e6 / t.timescale));
    const double rate = t.rate();
    const double values[7] = {(double)t.width, (double)t.height, t.seconds() * 1e6, rate > 0 ? rate : 30.0, (double)(((t.rotation % 360) + 360) % 360),
        first->file->first(absent::Kind::Audio) ? 1.0 : 0.0, Hardware(first->decoder->backend()) ? 1.0 : 0.0};
    std::copy(values, values + 7, v->info);
    v->lanes.push_back(std::move(first));
    return v.release();
}

Video* video(jlong v) { return reinterpret_cast<Video*>(v); }

}

#define JNI(name) Java_app_absentmotion_pc_engine_DesktopNative_##name
extern "C" {
JNIEXPORT jlong JNICALL JNI(ffampVideoOpen)(JNIEnv* e, jobject, jstring path) { return reinterpret_cast<jlong>(Open(DesktopString(e, path))); }
JNIEXPORT jdoubleArray JNICALL JNI(ffampVideoInfo)(JNIEnv* e, jobject, jlong v) {
    auto result = e->NewDoubleArray(7);
    if (!result) return nullptr;
    e->SetDoubleArrayRegion(result, 0, 7, video(v)->info);
    return result;
}
JNIEXPORT jint JNICALL JNI(ffampVideoFrame)(JNIEnv* e, jobject, jlong h, jlong v, jstring uri, jlong timeUs, jboolean exact) {
    return video(v)->show(h, DesktopString(e, uri), timeUs, exact == JNI_TRUE ? 15000 : 30, 0);
}
JNIEXPORT jint JNICALL JNI(ffampVideoFrameLayer)(JNIEnv* e, jobject, jlong h, jlong v, jstring uri, jlong layer, jlong timeUs, jint waitMs) {
    return video(v)->show(h, DesktopString(e, uri), timeUs, waitMs, layer);
}
JNIEXPORT void JNICALL JNI(ffampVideoClose)(JNIEnv*, jobject, jlong v) { delete video(v); }
JNIEXPORT jint JNICALL JNI(ffampVideoRest)(JNIEnv*, jobject, jlong v) {
    const jint rested = (jint)video(v)->lanes.size();
    for (auto& lane : video(v)->lanes) Retire(std::move(lane));
    video(v)->lanes.clear();
    return rested;
}
JNIEXPORT void JNICALL JNI(ffampFullFrames)(JNIEnv*, jobject, jboolean on) { WantedSide = on == JNI_TRUE ? 0 : kPreviewSide; }
JNIEXPORT void JNICALL JNI(ffampFewerFrames)(JNIEnv*, jobject, jboolean on) {
#if defined(__APPLE__) && TARGET_OS_IPHONE
    on = JNI_TRUE;
#endif
    FewerFrames = on == JNI_TRUE;
    absent::keepFewerVideoFrames(on == JNI_TRUE);
}
}
