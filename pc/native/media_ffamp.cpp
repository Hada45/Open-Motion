#include "video.h"
#include "ffamp_clock.h"
#include "absent/capture.h"
#include "absent/encoders.h"
#include "absent/tools.h"
#include "absent/probe.h"
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <cstdint>
#include <condition_variable>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>
#ifdef __GLIBC__
#include <malloc.h>
#endif

namespace absent {
FILE* openFile(const std::string& path, const char* mode);
void removeFile(const std::string& path);
int64_t fileBytes(const std::string& path);
}

namespace {

struct Pcm {
    std::unique_ptr<absent::PcmReader> reader;
    int64_t at = 0;
    std::vector<float> samples;
};

struct Frames {
    std::unique_ptr<absent::FrameReader> reader;
    std::vector<uint8_t> pixels;
};

template <class R, class F> R Guarded(R fallback, F&& work) {
    try {
        return work();
    } catch (...) {
        return fallback;
    }
}

struct Stepper {
    JNIEnv* env;
    jobject target;
    jmethodID step = nullptr;
    std::thread::id home = std::this_thread::get_id();
    std::atomic<bool> alive{true};

    Stepper(JNIEnv* e, jobject progress) : env(e), target(progress) {
        if (target) step = env->GetMethodID(env->GetObjectClass(target), "step", "(D)Z");
    }

    absent::Progress progress() {
        return [this](double done) {
            if (!step || std::this_thread::get_id() != home) return alive.load();
            if (env->ExceptionCheck()) return false;
            alive = env->CallBooleanMethod(target, step, (jdouble)done) == JNI_TRUE && !env->ExceptionCheck();
            return alive.load();
        };
    }
};

jstring Text(JNIEnv* e, const std::string& s) {
    if (e->ExceptionCheck()) return nullptr;
    std::u16string out;
    for (size_t at = 0; at < s.size();) {
        const unsigned char c = static_cast<unsigned char>(s[at]);
        const size_t n = c < 0x80 ? 1 : (c >> 5) == 6 ? 2 : (c >> 4) == 14 ? 3 : (c >> 3) == 30 ? 4 : 0;
        uint32_t code = 0xfffd;
        if (n && at + n <= s.size()) {
            code = n == 1 ? c : c & (0xff >> (n + 1));
            for (size_t i = 1; i < n; ++i) code = (code << 6) | (static_cast<unsigned char>(s[at + i]) & 0x3f);
            if (code > 0x10ffff) code = 0xfffd;
        }
        at += n ? n : 1;
        if (code < 0x10000) out += char16_t(code);
        else {
            out += char16_t(0xd800 + ((code - 0x10000) >> 10));
            out += char16_t(0xdc00 + ((code - 0x10000) & 0x3ff));
        }
    }
    return e->NewString(reinterpret_cast<const jchar*>(out.data()), (jsize)out.size());
}

jstring Told(JNIEnv* e, bool ok, const std::string& error) {
    if (ok) return nullptr;
    return Text(e, error.empty() ? "failed" : error);
}

uint32_t CodecOf(const std::string& name) {
    if (name == "h264") return absent::fourcc("avc1");
    if (name == "hevc") return absent::fourcc("hvc1");
    if (name == "av1") return absent::fourcc("av01");
    if (name == "vp9" || name == "vp9a") return absent::fourcc("vp09");
    if (name == "apv") return absent::fourcc("apv1");
    if (name == "prores") return absent::fourcc("ap4h");
    return 0;
}

bool Clear(const std::string& name) { return name == "vp9a" || name == "prores"; }

absent::EncodeSpec SpecOf(const std::string& codec, int width, int height, int fps, int bitrate, int gop) {
    absent::EncodeSpec spec;
    spec.width = width;
    spec.height = height;
    spec.timescale = (uint32_t)std::max(fps, 1);
    spec.fps = std::max(fps, 1);
    spec.bitrate = bitrate;
    spec.keyInterval = std::max(gop, 1);
    spec.codec = CodecOf(codec);
    spec.reorder = spec.codec != absent::fourcc("avc1");
    return spec;
}

bool SoftwareBackend(const char* name) {
    const std::string backend = name ? name : "";
    return backend == "ffamp-h264" || backend == "svt-av1" || backend == "libvpx" || backend == "openapv";
}

bool ListedSoftware(uint32_t codec) {
    for (const absent::EncoderInfo& info : absent::encoders()) if (info.kind == absent::Kind::Video && !info.hardware && info.codec == codec) return true;
    return false;
}

std::unique_ptr<absent::VideoEncoder> OpenNamed(const absent::EncodeSpec& spec) {
    auto encoder = absent::VideoEncoder::open(spec);
    if (encoder && SoftwareBackend(encoder->backend()) != spec.software && (spec.software || ListedSoftware(spec.codec))) return nullptr;
    return encoder;
}

struct Export {
    std::string path;
    std::unique_ptr<absent::VideoEncoder> encoder;
    std::unique_ptr<absent::AlphaEncoder> clear;
    std::unique_ptr<absent::Writer> writer;
    std::unique_ptr<absent::AacEncoder> aac;
    std::unique_ptr<absent::OpusEncoder> opus;
    FILE* sound = nullptr;
    int videoTrack = -1, audioTrack = -1;
    int fps = 30, rate = 48000, channels = 2, step = 1024;
    int tick = 1;
    int64_t frames = 0, soundFrames = 0, soundDone = 0, soundPackets = 0, frameBytes = 0;
    bool configured = false, done = false;
    std::atomic<bool> stopping{false};
    std::string error;
    std::vector<int16_t> pcm, mono;

    ~Export() {
        if (sound) fclose(sound);
        writer.reset();
        if (!done && !path.empty()) absent::removeFile(path);
    }

    bool fail(const std::string& text) {
        if (error.empty()) error = text;
        return false;
    }

    bool drain() {
        absent::Packet packet;
        if (clear) {
            while (clear->take(packet)) {
                if (!writer->writeAlpha(videoTrack, packet.data.data(), packet.data.size(), packet.alpha, packet.pts, packet.dts, packet.duration ? packet.duration : 1, packet.sync))
                    return fail("writing the video failed");
                configured = true;
            }
            return true;
        }
        while (encoder->take(packet)) {
            if (!configured) {
                writer->configure(videoTrack, encoder->configType(), encoder->config());
                configured = true;
            }
            if (!writer->write(videoTrack, packet.data.data(), packet.data.size(), packet.pts, packet.dts, packet.duration ? packet.duration : 1, packet.sync))
                return fail("writing the video failed");
        }
        return true;
    }

    bool feed(int64_t until, bool last) {
        if (!sound) return true;
        bool written = true;
        const absent::AudioSink sink = [this, &written](const uint8_t* data, size_t size) {
            if (!writer->write(audioTrack, data, size, soundPackets * step, soundPackets * step, (uint32_t)step, true)) written = false;
            ++soundPackets;
        };
        while (soundDone < until) {
            const size_t want = (size_t)std::min<int64_t>(until - soundDone, rate);
            pcm.resize(want * 2);
            const size_t got = fread(pcm.data(), 4, want, sound);
            if (!got) break;
            const int16_t* samples = pcm.data();
            if (channels == 1) {
                mono.resize(got);
                for (size_t i = 0; i < got; ++i) mono[i] = (int16_t)((pcm[2 * i] + pcm[2 * i + 1]) / 2);
                samples = mono.data();
            }
            if (!opus && !aac) {
                if (!writer->write(audioTrack, reinterpret_cast<const uint8_t*>(samples), got * channels * 2, soundDone, soundDone, (uint32_t)got, true)) return fail("writing the sound failed");
            } else if (!(opus ? opus->encode(samples, got, sink) : aac->encode(samples, got, sink))) return fail("the audio encoder failed");
            if (!written) return fail("writing the sound failed");
            soundDone += (int64_t)got;
        }
        if (last && (opus || aac) && !(opus ? opus->finish(sink) : aac->finish(sink))) return fail("the audio encoder failed");
        if (!written) return fail("writing the sound failed");
        return true;
    }

    bool frame(const uint8_t* pixels) {
        if (stopping.load(std::memory_order_acquire)) return false;
        if (!(clear ? clear->encodeRGBA(pixels, true, frames * tick, tick) : encoder->encodeBGRA(pixels, frames * tick, tick, true))) return fail("the video encoder refused a frame");
        ++frames;
        if (!feed(std::min(soundFrames, frames * rate / fps), false)) return false;
        return drain();
    }

    bool finish() {
        if (!(clear ? clear->finish() : encoder->finish())) return fail("the video encoder failed");
        if (!drain()) return false;
        if (frames > 0 && !configured) return fail("the video encoder gave no pictures");
        if (!feed(soundFrames, true)) return false;
        std::string problem;
        if (!writer->finish(&problem)) return fail(problem);
        done = true;
        return true;
    }
};

struct Sound {
    std::unique_ptr<absent::AudioFileWriter> writer;
    std::string path;
    int channels = 2;
    bool done = false;
    std::vector<float> samples;

    ~Sound() {
        writer.reset();
        if (!done && !path.empty()) absent::removeFile(path);
    }
};

struct Sink {
    std::unique_ptr<absent::FrameWriter> writer;
    std::string path;
    std::vector<uint8_t> pixels;
    bool done = false;

    ~Sink() {
        writer.reset();
        if (!done && !path.empty()) absent::removeFile(path);
    }
};

struct Camera {
    std::unique_ptr<absent::CaptureSession> session;
    std::mutex lock;
    std::vector<uint8_t> pixels;
    int width = 0, height = 0;
    int serial = 0;
    std::mutex stillLock;
    std::condition_variable stillReady;
    std::atomic<bool> wantStill{false};
    std::vector<uint8_t> still;
    int stillWidth = 0, stillHeight = 0;

    ~Camera() { session.reset(); }
};

Pcm* pcm(jlong h) { return reinterpret_cast<Pcm*>(h); }
Frames* frames(jlong h) { return reinterpret_cast<Frames*>(h); }

}

#define JNI(name) Java_app_absentmotion_media_FfampNative_##name
extern "C" {

JNIEXPORT jstring JNICALL JNI(probe)(JNIEnv* e, jobject, jstring path) {
    const std::string file = DesktopString(e, path);
    const std::string json = Guarded(std::string(), [&] { return absent::probeJson(file, false); });
    return json.empty() ? nullptr : Text(e, json);
}

JNIEXPORT jdoubleArray JNICALL JNI(packets)(JNIEnv* e, jobject, jstring path, jint stream) {
    const std::string file = DesktopString(e, path);
    std::vector<double> values;
    const bool read = Guarded(false, [&] {
        auto reader = absent::Reader::open(file);
        if (!reader || stream < 0 || (size_t)stream >= reader->tracks().size()) return false;
        const absent::Track& t = reader->tracks()[(size_t)stream];
        if (!t.timescale) return true;
        values.reserve(t.samples.size() * 3);
        for (const absent::Sample& s : t.samples) {
            values.push_back(OnFileClock(t, s.pts));
            values.push_back((double)s.size);
            values.push_back(s.sync ? 1.0 : 0.0);
        }
        return true;
    });
    if (!read) return nullptr;
    auto result = e->NewDoubleArray((jsize)values.size());
    if (result) e->SetDoubleArrayRegion(result, 0, (jsize)values.size(), values.data());
    return result;
}

JNIEXPORT jlong JNICALL JNI(pcmOpen)(JNIEnv* e, jobject, jstring path, jint rate, jint channels, jdouble seconds) {
    const std::string file = DesktopString(e, path);
    return Guarded<jlong>(0, [&]() -> jlong {
        auto made = std::make_unique<Pcm>();
        made->reader = absent::PcmReader::open(file, rate, channels);
        if (!made->reader) return 0;
        const absent::Reader& source = made->reader->file();
        const absent::Track* track = source.first(absent::Kind::Audio);
        if (!track || !track->timescale) return 0;
        const double lead = TrackStart(*track) - FileStart(source);
        made->at = (int64_t)std::llround(seconds * double(rate)) - (int64_t)std::llround(lead * double(rate));
        return reinterpret_cast<jlong>(made.release());
    });
}

JNIEXPORT jint JNICALL JNI(pcmRead)(JNIEnv* e, jobject, jlong h, jbyteArray out, jint count, jboolean whole) {
    Pcm& p = *pcm(h);
    const int channels = p.reader->channels();
    const int64_t left = p.reader->length() - p.at;
    if (left <= 0 || count <= 0) return 0;
    const size_t got = (size_t)std::min<int64_t>(count, left);
    p.samples.resize(got * (size_t)channels);
    if (!Guarded(false, [&] { return p.reader->read(p.at, got, p.samples.data()); })) return -1;
    p.at += (int64_t)got;
    const double peak = p.reader->mixPeak();
    const float gain = peak > 1 ? float(1 / peak) : 1.0f;
    if (whole == JNI_TRUE) {
        std::vector<int16_t> shorts(p.samples.size());
        for (size_t i = 0; i < shorts.size(); ++i) shorts[i] = (int16_t)std::clamp(std::lrintf(p.samples[i] * gain * 32768.0f), -32768L, 32767L);
        e->SetByteArrayRegion(out, 0, (jsize)(shorts.size() * 2), reinterpret_cast<const jbyte*>(shorts.data()));
    } else {
        if (gain != 1.0f) for (float& v : p.samples) v *= gain;
        e->SetByteArrayRegion(out, 0, (jsize)(p.samples.size() * 4), reinterpret_cast<const jbyte*>(p.samples.data()));
    }
    return (jint)got;
}

JNIEXPORT void JNICALL JNI(pcmClose)(JNIEnv*, jobject, jlong h) { delete pcm(h); }

JNIEXPORT jlong JNICALL JNI(framesOpen)(JNIEnv* e, jobject, jstring path, jint width, jint height, jint layout, jboolean rotate, jboolean software) {
    const std::string file = DesktopString(e, path);
    return Guarded<jlong>(0, [&]() -> jlong {
        absent::FrameReaderSpec spec;
        spec.width = width;
        spec.height = height;
        spec.layout = layout == 1 ? absent::PixelLayout::Rgb24 : layout == 2 ? absent::PixelLayout::I420 : layout == 3 ? absent::PixelLayout::Bgra : absent::PixelLayout::Rgba;
        spec.rotate = rotate == JNI_TRUE;
        spec.software = software == JNI_TRUE;
        auto made = std::make_unique<Frames>();
        made->reader = absent::FrameReader::open(file, spec);
        return made->reader ? reinterpret_cast<jlong>(made.release()) : 0;
    });
}

JNIEXPORT jdoubleArray JNICALL JNI(framesInfo)(JNIEnv* e, jobject, jlong h) {
    const absent::FrameReader& r = *frames(h)->reader;
    const double values[8] = {(double)r.width(), (double)r.height(), (double)r.sourceWidth(), (double)r.sourceHeight(), (double)r.rotation(), (double)r.frames(), r.rate(), r.length()};
    auto result = e->NewDoubleArray(8);
    if (result) e->SetDoubleArrayRegion(result, 0, 8, values);
    return result;
}

JNIEXPORT jint JNICALL JNI(framesIndexAt)(JNIEnv*, jobject, jlong h, jdouble seconds) { return (jint)frames(h)->reader->indexAt(seconds); }

JNIEXPORT jint JNICALL JNI(framesKeyNear)(JNIEnv*, jobject, jlong h, jint index) { return (jint)frames(h)->reader->keyNear((uint32_t)index); }

JNIEXPORT jdouble JNICALL JNI(framesSeconds)(JNIEnv*, jobject, jlong h, jint index) { return frames(h)->reader->seconds((uint32_t)index); }

JNIEXPORT jboolean JNICALL JNI(framesRead)(JNIEnv* e, jobject, jlong h, jint index, jbyteArray out) {
    Frames& f = *frames(h);
    if (index < 0 || (uint32_t)index >= f.reader->frames() || (size_t)e->GetArrayLength(out) < f.reader->frameBytes()) return JNI_FALSE;
    if (!Guarded(false, [&] { return f.reader->read((uint32_t)index, f.pixels); }) || f.pixels.size() != f.reader->frameBytes()) return JNI_FALSE;
    e->SetByteArrayRegion(out, 0, (jsize)f.pixels.size(), reinterpret_cast<const jbyte*>(f.pixels.data()));
    return JNI_TRUE;
}

JNIEXPORT void JNICALL JNI(framesClose)(JNIEnv*, jobject, jlong h) { delete frames(h); }

JNIEXPORT jstring JNICALL JNI(openProblem)(JNIEnv* e, jobject, jstring path) {
    const std::string file = DesktopString(e, path);
    std::string error;
    Guarded(false, [&] {
        auto reader = absent::Reader::open(file, &error);
        if (!reader) return false;
        const absent::Track* track = reader->first(absent::Kind::Video);
        if (track) absent::VideoDecoder::open(*reader, *track, &error);
        const absent::Track* sound = reader->first(absent::Kind::Audio);
        if (sound && error.empty()) absent::AudioDecoder::open(*reader, *sound, &error);
        return true;
    });
    return error.empty() ? nullptr : Text(e, error);
}

JNIEXPORT jboolean JNICALL JNI(divxDecoder)(JNIEnv*, jobject) {
    return JNI_TRUE;
}

JNIEXPORT void JNICALL JNI(disableSystemEncoder)(JNIEnv*, jobject) {
#ifdef __linux__
    setenv("FFAMP_NO_SYSTEM_ENCODER", "1", 1);
#endif
}

JNIEXPORT jstring JNICALL JNI(encoders)(JNIEnv* e, jobject) {
    std::string text;
    for (const absent::EncoderInfo& info : absent::encoders()) text += info.name + "\n";
    return Text(e, text);
}

JNIEXPORT jboolean JNICALL JNI(encoderWorks)(JNIEnv* e, jobject, jstring codec, jint width, jint height, jint fps, jint bitrate, jboolean software) {
    absent::EncodeSpec spec = SpecOf(DesktopString(e, codec), width, height, fps, bitrate, fps);
    spec.software = software == JNI_TRUE;
    const bool clear = Clear(DesktopString(e, codec));
    return spec.codec && Guarded(false, [&] {
        if (clear) return absent::AlphaEncoder::open(spec) != nullptr;
        if (!OpenNamed(spec)) return false;
        return absent::encoderWorks(spec);
    }) ? JNI_TRUE : JNI_FALSE;
}

static jlong exportOpened(JNIEnv* e, jstring path, jstring codec, jint width, jint height, jint fps, jint bitrate, jint sound, jint soundBitrate, jint rate, jint channels, jstring pcmPath, jboolean software, bool interpolate);

JNIEXPORT jlong JNICALL JNI(exportOpen)(JNIEnv* e, jobject, jstring path, jstring codec, jint width, jint height, jint fps, jint bitrate, jint sound, jint soundBitrate, jint rate, jint channels, jstring pcmPath, jboolean software) {
    return exportOpened(e, path, codec, width, height, fps, bitrate, sound, soundBitrate, rate, channels, pcmPath, software, false);
}

JNIEXPORT jlong JNICALL JNI(exportOpenHw)(JNIEnv* e, jobject, jstring path, jstring codec, jint width, jint height, jint fps, jint bitrate, jint sound, jint soundBitrate, jint rate, jint channels, jstring pcmPath, jboolean software) {
    return exportOpened(e, path, codec, width, height, fps, bitrate, sound, soundBitrate, rate, channels, pcmPath, software, true);
}

JNIEXPORT jboolean JNICALL JNI(opticalFlow)(JNIEnv*, jobject) {
    return absent::opticalFlowAvailable() ? JNI_TRUE : JNI_FALSE;
}

static jlong exportOpened(JNIEnv* e, jstring path, jstring codec, jint width, jint height, jint fps, jint bitrate, jint sound, jint soundBitrate, jint rate, jint channels, jstring pcmPath, jboolean software, bool interpolate) {
    const std::string file = DesktopString(e, path), name = DesktopString(e, codec), samples = pcmPath ? DesktopString(e, pcmPath) : std::string();
    return Guarded<jlong>(0, [&]() -> jlong {
        auto made = std::make_unique<Export>();
        Export& x = *made;
        x.fps = std::max(fps, 1);
        x.frameBytes = (int64_t)width * height * 4;
        absent::EncodeSpec spec = SpecOf(name, width, height, fps, bitrate, fps);
        spec.bgra = true;
        spec.software = software == JNI_TRUE;
        spec.interpolate = interpolate;
        if (interpolate) {
            spec.fps = x.fps * 2;
            spec.keyInterval = spec.fps;
            spec.bitrate = (int)std::min<int64_t>((int64_t)spec.bitrate * 2, INT32_MAX);
            spec.timescale = uint32_t(x.fps) * 2;
            x.tick = 2;
        }
        if (!spec.codec) return 0;
        if (Clear(name)) x.clear = absent::AlphaEncoder::open(spec);
        else x.encoder = OpenNamed(spec);
        if (!x.encoder && !x.clear) return 0;
        x.writer = absent::Writer::open(file);
        if (!x.writer) return 0;
        x.path = file;
        absent::TrackSpec picture;
        picture.kind = absent::Kind::Video;
        picture.codec = spec.codec;
        picture.timescale = spec.timescale;
        picture.width = width;
        picture.height = height;
        picture.color.known = true;
        picture.alpha = x.clear != nullptr;
        x.videoTrack = x.writer->add(picture);
        if (sound && !samples.empty()) {
            x.rate = rate;
            x.channels = channels == 1 ? 1 : 2;
            x.sound = absent::openFile(samples, "rb");
            if (!x.sound) return 0;
            x.soundFrames = absent::fileBytes(samples) / 4;
            absent::TrackSpec track;
            track.kind = absent::Kind::Audio;
            track.timescale = (uint32_t)rate;
            track.sampleRate = rate;
            track.channels = x.channels;
            track.length = x.soundFrames;
            if (sound == 3) {
                track.codec = absent::fourcc("lpcm");
                track.bits = 16;
            } else if (sound == 2) {
                if (rate != 48000) return 0;
                x.opus = absent::OpusEncoder::open(x.channels, soundBitrate);
                if (!x.opus) return 0;
                x.step = 960;
                track.codec = absent::fourcc("Opus");
                track.configType = absent::fourcc("OpHd");
                track.config = x.opus->config();
                track.skip = x.opus->priming();
            } else {
                x.aac = absent::AacEncoder::open(rate, x.channels, soundBitrate);
                if (!x.aac) return 0;
                track.codec = absent::fourcc("mp4a");
                track.configType = absent::fourcc("esds");
                track.config = x.aac->config();
                track.skip = x.aac->priming();
            }
            x.audioTrack = x.writer->add(track);
        }
        return reinterpret_cast<jlong>(made.release());
    });
}

JNIEXPORT jboolean JNICALL JNI(exportFrame)(JNIEnv* e, jobject, jlong h, jbyteArray pixels) {
    Export& x = *reinterpret_cast<Export*>(h);
    if (x.stopping.load(std::memory_order_acquire) || e->GetArrayLength(pixels) < x.frameBytes) return JNI_FALSE;
    jbyte* raw = e->GetByteArrayElements(pixels, nullptr);
    if (!raw) return JNI_FALSE;
    const bool ok = Guarded(false, [&] { return x.frame(reinterpret_cast<const uint8_t*>(raw)); });
    e->ReleaseByteArrayElements(pixels, raw, JNI_ABORT);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL JNI(exportFinish)(JNIEnv* e, jobject, jlong h) {
    Export& x = *reinterpret_cast<Export*>(h);
    return Told(e, Guarded(false, [&] { return x.finish(); }), x.error);
}

JNIEXPORT jstring JNICALL JNI(exportProblem)(JNIEnv* e, jobject, jlong h) { return Text(e, reinterpret_cast<Export*>(h)->error); }

JNIEXPORT void JNICALL JNI(exportStop)(JNIEnv*, jobject, jlong h) {
    Export& x = *reinterpret_cast<Export*>(h);
    x.stopping.store(true, std::memory_order_release);
    if (x.encoder) x.encoder->stop();
}

JNIEXPORT void JNICALL JNI(exportClose)(JNIEnv*, jobject, jlong h) {
    delete reinterpret_cast<Export*>(h);
#ifdef __GLIBC__
    malloc_trim(0);
#endif
}

JNIEXPORT jlong JNICALL JNI(soundOpen)(JNIEnv* e, jobject, jstring path, jint format, jint rate, jint channels, jint bitrate) {
    const std::string file = DesktopString(e, path);
    return Guarded<jlong>(0, [&]() -> jlong {
        static const absent::AudioFormat formats[] = {absent::AudioFormat::Wav16, absent::AudioFormat::Wav24, absent::AudioFormat::Flac, absent::AudioFormat::Aac, absent::AudioFormat::Opus, absent::AudioFormat::Mp3, absent::AudioFormat::Flac24};
        if (format < 0 || format > 6) return 0;
        auto made = std::make_unique<Sound>();
        made->channels = channels == 1 ? 1 : 2;
        made->writer = absent::AudioFileWriter::open(file, formats[format], rate, made->channels, bitrate);
        if (!made->writer) return 0;
        made->path = file;
        return reinterpret_cast<jlong>(made.release());
    });
}

JNIEXPORT jboolean JNICALL JNI(soundWrite)(JNIEnv* e, jobject, jlong h, jbyteArray data, jint frames, jboolean floats) {
    Sound& s = *reinterpret_cast<Sound*>(h);
    if (frames < 0 || e->GetArrayLength(data) < (int64_t)frames * (floats == JNI_TRUE ? 8 : 4)) return JNI_FALSE;
    jbyte* bytes = e->GetByteArrayElements(data, nullptr);
    if (!bytes) return JNI_FALSE;
    const size_t count = (size_t)frames;
    s.samples.resize(count * (size_t)s.channels);
    for (size_t i = 0; i < count; ++i) {
        float left, right;
        if (floats == JNI_TRUE) {
            memcpy(&left, bytes + i * 8, 4);
            memcpy(&right, bytes + i * 8 + 4, 4);
        } else {
            int16_t pair[2];
            memcpy(pair, bytes + i * 4, 4);
            left = pair[0] / 32768.0f;
            right = pair[1] / 32768.0f;
        }
        if (s.channels == 1) s.samples[i] = (left + right) * 0.5f;
        else {
            s.samples[2 * i] = left;
            s.samples[2 * i + 1] = right;
        }
    }
    e->ReleaseByteArrayElements(data, bytes, JNI_ABORT);
    return Guarded(false, [&] { return s.writer->write(s.samples.data(), count); }) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL JNI(soundFinish)(JNIEnv* e, jobject, jlong h) {
    Sound& s = *reinterpret_cast<Sound*>(h);
    std::string error;
    s.done = Guarded(false, [&] { return s.writer->finish(&error); });
    return Told(e, s.done, error);
}

JNIEXPORT void JNICALL JNI(soundClose)(JNIEnv*, jobject, jlong h) { delete reinterpret_cast<Sound*>(h); }

JNIEXPORT jdoubleArray JNICALL JNI(times)(JNIEnv* e, jobject, jstring path, jboolean decoded, jdouble from) {
    const std::string file = DesktopString(e, path);
    std::vector<double> values;
    const bool read = Guarded(false, [&] {
        auto reader = absent::Reader::open(file);
        if (!reader) return false;
        const absent::Track* track = reader->first(absent::Kind::Video);
        if (!track || track->order.empty()) return true;
        const bool firstOnly = from < 0;
        const double start = std::max(from, 0.0) + FileStart(*reader);
        uint32_t key = track->syncs.empty() ? 0 : track->syncs[0];
        for (uint32_t index : track->syncs) if (index < track->samples.size() && OnFileClock(*track, track->samples[index].pts) <= start + 1e-9) key = index;
        if (decoded != JNI_TRUE) {
            for (uint32_t n = key; n < track->samples.size(); ++n) values.push_back(OnFileClock(*track, track->samples[n].pts));
            return true;
        }
        auto decoder = absent::VideoDecoder::open(*reader, *track);
        if (!decoder) return true;
        uint32_t first = 0;
        if (!firstOnly) while (first < track->order.size() && track->order[first] != key) ++first;
        const uint32_t end = firstOnly ? std::min<uint32_t>(1, decoder->frames()) : decoder->frames();
        for (uint32_t n = first; n < end; ++n) {
            if (!decoder->frame(n)) break;
            values.push_back(OnFileClock(*track, decoder->pts(n)));
        }
        return true;
    });
    if (!read) return nullptr;
    auto result = e->NewDoubleArray((jsize)values.size());
    if (result) e->SetDoubleArrayRegion(result, 0, (jsize)values.size(), values.data());
    return result;
}

JNIEXPORT jstring JNICALL JNI(compress)(JNIEnv* e, jobject, jstring input, jstring output, jlong startUs, jlong endUs, jint width, jint height, jint fps, jint bitrate, jint sound, jint soundBitrate, jboolean software, jboolean proxy, jobject progress) {
    absent::CompressJob job;
    job.input = DesktopString(e, input);
    job.output = DesktopString(e, output);
    job.startUs = startUs;
    job.endUs = endUs;
    job.width = width;
    job.height = height;
    job.fpsNumerator = fps;
    job.bitrate = bitrate;
    job.sound = sound == 0 ? absent::SoundChoice::None : sound == 1 ? absent::SoundChoice::Copy : absent::SoundChoice::Aac;
    job.audioBitrate = soundBitrate;
    job.software = software == JNI_TRUE;
    if (proxy == JNI_TRUE) {
        job.keySeconds = 0.25;
        job.reorder = false;
        job.quiet = true;
    }
    Stepper stepper(e, progress);
    std::string error;
    return Told(e, Guarded(false, [&] { return absent::compress(job, stepper.progress(), &error); }), error);
}

JNIEXPORT jstring JNICALL JNI(trim)(JNIEnv* e, jobject, jstring input, jstring output, jlong startUs, jlong endUs, jobject progress) {
    const std::string in = DesktopString(e, input), out = DesktopString(e, output);
    Stepper stepper(e, progress);
    std::string error;
    return Told(e, Guarded(false, [&] { return absent::trimCopy(in, out, startUs, endUs, stepper.progress(), &error); }), error);
}

JNIEXPORT jstring JNICALL JNI(extractAudio)(JNIEnv* e, jobject, jstring input, jstring output, jint how, jint bitrate, jint track, jlong startUs, jobject progress) {
    const std::string in = DesktopString(e, input), out = DesktopString(e, output);
    const absent::SoundChoice choice = how == 1 ? absent::SoundChoice::Copy : how == 3 ? absent::SoundChoice::Mp3 : absent::SoundChoice::Aac;
    Stepper stepper(e, progress);
    std::string error;
    return Told(e, Guarded(false, [&] { return absent::extractAudio(in, out, choice, bitrate, stepper.progress(), &error, track, startUs); }), error);
}

JNIEXPORT jdoubleArray JNICALL JNI(reverse)(JNIEnv* e, jobject, jstring input, jstring output, jlong startUs, jlong endUs, jobject progress) {
    absent::ReverseJob job;
    job.input = DesktopString(e, input);
    job.output = DesktopString(e, output);
    job.startUs = startUs;
    job.endUs = endUs;
    Stepper stepper(e, progress);
    absent::ReverseResult made;
    if (!Guarded(false, [&] { return absent::reverse(job, stepper.progress(), &made); })) return nullptr;
    const double values[4] = {(double)made.width, (double)made.height, (double)made.frames, (double)made.durationUs};
    auto result = e->NewDoubleArray(4);
    if (result) e->SetDoubleArrayRegion(result, 0, 4, values);
    return result;
}

JNIEXPORT jdoubleArray JNICALL JNI(gifVideo)(JNIEnv* e, jobject, jstring input, jstring colour, jstring matte, jobject progress) {
    const std::string in = DesktopString(e, input), one = DesktopString(e, colour), two = DesktopString(e, matte);
    Stepper stepper(e, progress);
    absent::GifInfo info;
    if (!Guarded(false, [&] { return absent::gifToVideo(in, one, two, &info, stepper.progress()); })) return nullptr;
    const double values[6] = {(double)info.videoWidth, (double)info.videoHeight, (double)info.fps, (double)info.durationMs, info.transparent ? 1.0 : 0.0, (double)info.delaysMs.size()};
    auto result = e->NewDoubleArray(6);
    if (result) e->SetDoubleArrayRegion(result, 0, 6, values);
    return result;
}

JNIEXPORT jstring JNICALL JNI(join)(JNIEnv* e, jobject, jobjectArray inputs, jstring output, jboolean copy, jint width, jint height, jint fps, jint bitrate, jint soundBitrate, jobject progress) {
    absent::JoinJob job;
    for (jsize i = 0, n = e->GetArrayLength(inputs); i < n; ++i) {
        jstring item = (jstring)e->GetObjectArrayElement(inputs, i);
        job.inputs.push_back(DesktopString(e, item));
        e->DeleteLocalRef(item);
    }
    job.output = DesktopString(e, output);
    job.copy = copy == JNI_TRUE;
    job.width = width;
    job.height = height;
    job.fps = fps;
    job.bitrate = bitrate;
    job.audioBitrate = soundBitrate;
    Stepper stepper(e, progress);
    std::string error;
    return Told(e, Guarded(false, [&] { return absent::joinClips(job, stepper.progress(), &error); }), error);
}

JNIEXPORT jstring JNICALL JNI(merge)(JNIEnv* e, jobject, jstring video, jstring audio, jstring output) {
    const std::string one = DesktopString(e, video), two = DesktopString(e, audio), out = DesktopString(e, output);
    std::string error;
    return Told(e, Guarded(false, [&] { return absent::merge(one, two, out, nullptr, &error); }), error);
}

JNIEXPORT jintArray JNICALL JNI(cover)(JNIEnv* e, jobject, jstring path, jint maxSide) {
    const std::string file = DesktopString(e, path);
    std::vector<uint8_t> pixels;
    int width = 0, height = 0;
    if (!Guarded(false, [&] { return absent::coverArt(file, maxSide, absent::PixelLayout::Bgra, pixels, width, height); }) || width <= 0 || height <= 0) return nullptr;
    const jsize count = (jsize)((size_t)width * (size_t)height);
    auto result = e->NewIntArray(count + 2);
    if (!result) return nullptr;
    const jint size[2] = {width, height};
    e->SetIntArrayRegion(result, 0, 2, size);
    e->SetIntArrayRegion(result, 2, count, reinterpret_cast<const jint*>(pixels.data()));
    return result;
}

JNIEXPORT jstring JNICALL JNI(stripAudio)(JNIEnv* e, jobject, jstring input, jstring output) {
    const std::string in = DesktopString(e, input), out = DesktopString(e, output);
    std::string error;
    return Told(e, Guarded(false, [&] { return absent::stripAudio(in, out, nullptr, &error); }), error);
}

JNIEXPORT jstring JNICALL JNI(rewrap)(JNIEnv* e, jobject, jstring input, jstring output) {
    const std::string in = DesktopString(e, input), out = DesktopString(e, output);
    std::string error;
    return Told(e, Guarded(false, [&] { return absent::rewrap(in, out, nullptr, &error); }), error);
}

JNIEXPORT jintArray JNICALL JNI(framesSteady)(JNIEnv* e, jobject, jlong h, jdouble start, jdouble fps, jdouble length) {
    const std::vector<uint32_t> picked = Guarded(std::vector<uint32_t>(), [&] { return frames(h)->reader->steady(start, fps, length, -1); });
    auto result = e->NewIntArray((jsize)picked.size());
    if (result) e->SetIntArrayRegion(result, 0, (jsize)picked.size(), reinterpret_cast<const jint*>(picked.data()));
    return result;
}

JNIEXPORT jlong JNICALL JNI(sinkOpen)(JNIEnv* e, jobject, jstring path, jint width, jint height, jint layout, jstring rate, jdouble start, jstring audioFrom, jdouble audioStart, jdouble audioLength, jdouble limit) {
    const std::string file = DesktopString(e, path), fps = DesktopString(e, rate), sound = audioFrom ? DesktopString(e, audioFrom) : std::string();
    return Guarded<jlong>(0, [&]() -> jlong {
        absent::FrameWriterSpec spec;
        spec.width = width;
        spec.height = height;
        spec.layout = layout == 1 ? absent::PixelLayout::Rgb24 : layout == 4 ? absent::PixelLayout::Gray : absent::PixelLayout::Rgba;
        if (!absent::frameRateFrom(fps, spec.rateTop, spec.rateBottom)) return 0;
        spec.start = start;
        spec.audioFrom = sound;
        spec.audioStart = audioStart;
        spec.audioLength = audioLength;
        spec.limit = limit;
        auto made = std::make_unique<Sink>();
        made->writer = absent::FrameWriter::open(file, spec);
        if (!made->writer) return 0;
        made->path = file;
        return reinterpret_cast<jlong>(made.release());
    });
}

JNIEXPORT jboolean JNICALL JNI(sinkWrite)(JNIEnv* e, jobject, jlong h, jbyteArray pixels) {
    Sink& s = *reinterpret_cast<Sink*>(h);
    if ((size_t)e->GetArrayLength(pixels) < s.writer->frameBytes()) return JNI_FALSE;
    s.pixels.resize(s.writer->frameBytes());
    e->GetByteArrayRegion(pixels, 0, (jsize)s.pixels.size(), reinterpret_cast<jbyte*>(s.pixels.data()));
    const bool ok = Guarded(false, [&] { return s.writer->write(s.pixels.data()); });
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL JNI(sinkFinish)(JNIEnv*, jobject, jlong h) {
    Sink& s = *reinterpret_cast<Sink*>(h);
    s.done = Guarded(false, [&] { return s.writer->finish(); });
    return s.done ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL JNI(sinkClose)(JNIEnv*, jobject, jlong h) { delete reinterpret_cast<Sink*>(h); }

JNIEXPORT jstring JNICALL JNI(speech)(JNIEnv* e, jobject, jstring input, jstring output, jint rate, jdouble speed, jdouble pitch) {
    const std::string in = DesktopString(e, input), out = DesktopString(e, output);
    FILE* existing = absent::openFile(out, "rb");
    const bool existed = existing != nullptr;
    if (existing) fclose(existing);
    std::string error;
    const bool ok = Guarded(false, [&] { return absent::convertSpeech(in, out, rate, speed, pitch, &error); });
    if (!ok && !existed) absent::removeFile(out);
    return Told(e, ok, error);
}

JNIEXPORT jstring JNICALL JNI(devices)(JNIEnv* e, jobject) {
    std::string text;
    Guarded(false, [&] {
        for (const absent::CaptureDevice& device : absent::captureDevices()) text += std::string(device.video ? "video" : "audio") + "\t" + device.id + "\t" + device.name + "\n";
        return true;
    });
    return Text(e, text);
}

JNIEXPORT jlong JNICALL JNI(cameraOpen)(JNIEnv* e, jobject, jstring video, jstring audio, jstring record, jint maxWidth) {
    const std::string picture = DesktopString(e, video), sound = audio ? DesktopString(e, audio) : std::string(), file = record ? DesktopString(e, record) : std::string();
    return Guarded<jlong>(0, [&]() -> jlong {
        auto made = std::make_unique<Camera>();
        Camera* raw = made.get();
        absent::CaptureSpec spec;
        spec.video = picture;
        spec.audio = sound;
        spec.record = file;
        spec.ask = true;
        spec.preview = [raw](const uint8_t* bgra, int width, int height, double) {
            std::lock_guard<std::mutex> hold(raw->lock);
            raw->pixels.assign(bgra, bgra + (size_t)width * (size_t)height * 4);
            raw->width = width;
            raw->height = height;
            ++raw->serial;
        };
        spec.stillWanted = [raw] { return raw->wantStill.load(); };
        spec.still = [raw](const uint8_t* bgra, int width, int height, double) {
            std::lock_guard<std::mutex> hold(raw->stillLock);
            raw->still.assign(bgra, bgra + (size_t)width * (size_t)height * 4);
            raw->stillWidth = width;
            raw->stillHeight = height;
            raw->wantStill = false;
            raw->stillReady.notify_all();
        };
        (void)maxWidth;
        made->session = absent::CaptureSession::open(spec);
        return made->session ? reinterpret_cast<jlong>(made.release()) : 0;
    });
}

JNIEXPORT jintArray JNICALL JNI(cameraState)(JNIEnv* e, jobject, jlong h) {
    Camera& c = *reinterpret_cast<Camera*>(h);
    std::lock_guard<std::mutex> hold(c.lock);
    const jint values[3] = {c.width, c.height, c.serial};
    auto result = e->NewIntArray(3);
    if (result) e->SetIntArrayRegion(result, 0, 3, values);
    return result;
}

JNIEXPORT jint JNICALL JNI(cameraCopy)(JNIEnv* e, jobject, jlong h, jbyteArray out) {
    Camera& c = *reinterpret_cast<Camera*>(h);
    std::lock_guard<std::mutex> hold(c.lock);
    if (c.pixels.empty() || (size_t)e->GetArrayLength(out) != c.pixels.size()) return -1;
    e->SetByteArrayRegion(out, 0, (jsize)c.pixels.size(), reinterpret_cast<const jbyte*>(c.pixels.data()));
    return c.serial;
}

JNIEXPORT jbyteArray JNICALL JNI(cameraStill)(JNIEnv* e, jobject, jlong h, jintArray size, jint waitMs) {
    Camera& c = *reinterpret_cast<Camera*>(h);
    std::unique_lock<std::mutex> hold(c.stillLock);
    c.still.clear();
    c.wantStill = true;
    const bool got = c.stillReady.wait_for(hold, std::chrono::milliseconds(waitMs), [&] { return !c.still.empty(); });
    c.wantStill = false;
    if (!got) return nullptr;
    jbyteArray out = e->NewByteArray((jsize)c.still.size());
    if (out) e->SetByteArrayRegion(out, 0, (jsize)c.still.size(), reinterpret_cast<const jbyte*>(c.still.data()));
    const jint shape[2] = {c.stillWidth, c.stillHeight};
    e->SetIntArrayRegion(size, 0, 2, shape);
    std::vector<uint8_t>().swap(c.still);
    return out;
}

JNIEXPORT jstring JNICALL JNI(cameraFailed)(JNIEnv* e, jobject, jlong h) {
    std::string error;
    return reinterpret_cast<Camera*>(h)->session->failed(&error) ? Text(e, error.empty() ? "failed" : error) : nullptr;
}

JNIEXPORT jstring JNICALL JNI(cameraFinish)(JNIEnv* e, jobject, jlong h) {
    Camera& c = *reinterpret_cast<Camera*>(h);
    std::string error;
    return Told(e, Guarded(false, [&] { return c.session->finish(&error); }), error);
}

JNIEXPORT void JNICALL JNI(cameraClose)(JNIEnv*, jobject, jlong h) { delete reinterpret_cast<Camera*>(h); }

}
