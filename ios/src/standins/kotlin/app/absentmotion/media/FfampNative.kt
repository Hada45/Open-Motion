@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package app.absentmotion.media

import app.absentmotion.ios.*
import app.absentmotion.ios.engine.*

internal object FfampNative {
    fun probe(path: String): String? = jni { jniText(Java_app_absentmotion_media_FfampNative_probe(jniEnv, null, s(path))) }
    fun packets(path: String, stream: Int): DoubleArray? = jni { jniDoubles(Java_app_absentmotion_media_FfampNative_packets(jniEnv, null, s(path), stream)) }
    fun pcmOpen(path: String, rate: Int, channels: Int, seconds: Double): Long = jni { Java_app_absentmotion_media_FfampNative_pcmOpen(jniEnv, null, s(path), rate, channels, seconds) }
    fun pcmRead(handle: Long, out: ByteArray, frames: Int, whole: Boolean): Int = jni { Java_app_absentmotion_media_FfampNative_pcmRead(jniEnv, null, handle, b(out), frames, whole.jni()) }
    fun pcmClose(handle: Long): Unit = Java_app_absentmotion_media_FfampNative_pcmClose(jniEnv, null, handle)
    fun framesOpen(path: String, width: Int, height: Int, layout: Int, rotate: Boolean, software: Boolean): Long = jni { Java_app_absentmotion_media_FfampNative_framesOpen(jniEnv, null, s(path), width, height, layout, rotate.jni(), software.jni()) }
    fun framesInfo(handle: Long): DoubleArray = jniDoubles(Java_app_absentmotion_media_FfampNative_framesInfo(jniEnv, null, handle)) ?: DoubleArray(0)
    fun framesIndexAt(handle: Long, seconds: Double): Int = Java_app_absentmotion_media_FfampNative_framesIndexAt(jniEnv, null, handle, seconds)
    fun framesSeconds(handle: Long, index: Int): Double = Java_app_absentmotion_media_FfampNative_framesSeconds(jniEnv, null, handle, index)
    fun framesKeyNear(handle: Long, index: Int): Int = Java_app_absentmotion_media_FfampNative_framesKeyNear(jniEnv, null, handle, index)
    fun framesRead(handle: Long, index: Int, out: ByteArray): Boolean = jni { Java_app_absentmotion_media_FfampNative_framesRead(jniEnv, null, handle, index, b(out)).jni() }
    fun framesClose(handle: Long): Unit = Java_app_absentmotion_media_FfampNative_framesClose(jniEnv, null, handle)
    fun framesSteady(handle: Long, start: Double, fps: Double, length: Double): IntArray = jniInts(Java_app_absentmotion_media_FfampNative_framesSteady(jniEnv, null, handle, start, fps, length)) ?: IntArray(0)
    fun disableSystemEncoder(): Unit = Java_app_absentmotion_media_FfampNative_disableSystemEncoder(jniEnv, null)
    fun encoders(): String = jniText(Java_app_absentmotion_media_FfampNative_encoders(jniEnv, null)) ?: ""
    fun divxDecoder(): Boolean = Java_app_absentmotion_media_FfampNative_divxDecoder(jniEnv, null).jni()
    fun openProblem(path: String): String? = jni { jniText(Java_app_absentmotion_media_FfampNative_openProblem(jniEnv, null, s(path))) }
    fun encoderWorks(codec: String, width: Int, height: Int, fps: Int, bitrate: Int, software: Boolean): Boolean = jni { Java_app_absentmotion_media_FfampNative_encoderWorks(jniEnv, null, s(codec), width, height, fps, bitrate, software.jni()).jni() }
    fun exportOpen(path: String, codec: String, width: Int, height: Int, fps: Int, bitrate: Int, sound: Int, soundBitrate: Int, rate: Int, channels: Int, pcm: String?, software: Boolean): Long = jni { Java_app_absentmotion_media_FfampNative_exportOpen(jniEnv, null, s(path), s(codec), width, height, fps, bitrate, sound, soundBitrate, rate, channels, s(pcm), software.jni()) }
    fun exportOpenHw(path: String, codec: String, width: Int, height: Int, fps: Int, bitrate: Int, sound: Int, soundBitrate: Int, rate: Int, channels: Int, pcm: String?, software: Boolean): Long = jni { Java_app_absentmotion_media_FfampNative_exportOpenHw(jniEnv, null, s(path), s(codec), width, height, fps, bitrate, sound, soundBitrate, rate, channels, s(pcm), software.jni()) }
    fun opticalFlow(): Boolean = Java_app_absentmotion_media_FfampNative_opticalFlow(jniEnv, null).jni()
    fun exportFrame(handle: Long, pixels: ByteArray): Boolean = jni { Java_app_absentmotion_media_FfampNative_exportFrame(jniEnv, null, handle, b(pixels)).jni() }
    fun exportFinish(handle: Long): String? = jniText(Java_app_absentmotion_media_FfampNative_exportFinish(jniEnv, null, handle))
    fun exportProblem(handle: Long): String = jniText(Java_app_absentmotion_media_FfampNative_exportProblem(jniEnv, null, handle)) ?: ""
    fun exportStop(handle: Long): Unit = Java_app_absentmotion_media_FfampNative_exportStop(jniEnv, null, handle)
    fun exportClose(handle: Long): Unit = Java_app_absentmotion_media_FfampNative_exportClose(jniEnv, null, handle)
    fun soundOpen(path: String, format: Int, rate: Int, channels: Int, bitrate: Int): Long = jni { Java_app_absentmotion_media_FfampNative_soundOpen(jniEnv, null, s(path), format, rate, channels, bitrate) }
    fun soundWrite(handle: Long, data: ByteArray, frames: Int, floats: Boolean): Boolean = jni { Java_app_absentmotion_media_FfampNative_soundWrite(jniEnv, null, handle, b(data), frames, floats.jni()).jni() }
    fun soundFinish(handle: Long): String? = jniText(Java_app_absentmotion_media_FfampNative_soundFinish(jniEnv, null, handle))
    fun soundClose(handle: Long): Unit = Java_app_absentmotion_media_FfampNative_soundClose(jniEnv, null, handle)
    fun times(path: String, decoded: Boolean, from: Double): DoubleArray? = jni { jniDoubles(Java_app_absentmotion_media_FfampNative_times(jniEnv, null, s(path), decoded.jni(), from)) }
    fun compress(input: String, output: String, startUs: Long, endUs: Long, width: Int, height: Int, fps: Int, bitrate: Int, sound: Int, soundBitrate: Int, software: Boolean, proxy: Boolean, progress: FfampProgress): String? = jni { jniText(Java_app_absentmotion_media_FfampNative_compress(jniEnv, null, s(input), s(output), startUs, endUs, width, height, fps, bitrate, sound, soundBitrate, software.jni(), proxy.jni(), step(progress::step))) }
    fun trim(input: String, output: String, startUs: Long, endUs: Long, progress: FfampProgress): String? = jni { jniText(Java_app_absentmotion_media_FfampNative_trim(jniEnv, null, s(input), s(output), startUs, endUs, step(progress::step))) }
    fun extractAudio(input: String, output: String, how: Int, bitrate: Int, track: Int = -1, startUs: Long = 0, progress: FfampProgress): String? = jni { jniText(Java_app_absentmotion_media_FfampNative_extractAudio(jniEnv, null, s(input), s(output), how, bitrate, track, startUs, step(progress::step))) }
    fun reverse(input: String, output: String, startUs: Long, endUs: Long, progress: FfampProgress): DoubleArray? = jni { jniDoubles(Java_app_absentmotion_media_FfampNative_reverse(jniEnv, null, s(input), s(output), startUs, endUs, step(progress::step))) }
    fun gifVideo(input: String, colour: String, matte: String, progress: FfampProgress): DoubleArray? = jni { jniDoubles(Java_app_absentmotion_media_FfampNative_gifVideo(jniEnv, null, s(input), s(colour), s(matte), step(progress::step))) }
    fun join(inputs: Array<String>, output: String, copy: Boolean, width: Int, height: Int, fps: Int, bitrate: Int, soundBitrate: Int, progress: FfampProgress): String? = jni { jniText(Java_app_absentmotion_media_FfampNative_join(jniEnv, null, strings(inputs), s(output), copy.jni(), width, height, fps, bitrate, soundBitrate, step(progress::step))) }
    fun merge(video: String, audio: String, output: String): String? = jni { jniText(Java_app_absentmotion_media_FfampNative_merge(jniEnv, null, s(video), s(audio), s(output))) }
    fun cover(path: String, maxSide: Int): IntArray? = jni { jniInts(Java_app_absentmotion_media_FfampNative_cover(jniEnv, null, s(path), maxSide)) }
    fun stripAudio(input: String, output: String): String? = jni { jniText(Java_app_absentmotion_media_FfampNative_stripAudio(jniEnv, null, s(input), s(output))) }
    fun rewrap(input: String, output: String): String? = jni { jniText(Java_app_absentmotion_media_FfampNative_rewrap(jniEnv, null, s(input), s(output))) }
    fun sinkOpen(path: String, width: Int, height: Int, layout: Int, rate: String, start: Double, audioFrom: String?, audioStart: Double, audioLength: Double, limit: Double): Long = jni { Java_app_absentmotion_media_FfampNative_sinkOpen(jniEnv, null, s(path), width, height, layout, s(rate), start, s(audioFrom), audioStart, audioLength, limit) }
    fun sinkWrite(handle: Long, pixels: ByteArray): Boolean = jni { Java_app_absentmotion_media_FfampNative_sinkWrite(jniEnv, null, handle, b(pixels)).jni() }
    fun sinkFinish(handle: Long): Boolean = Java_app_absentmotion_media_FfampNative_sinkFinish(jniEnv, null, handle).jni()
    fun sinkClose(handle: Long): Unit = Java_app_absentmotion_media_FfampNative_sinkClose(jniEnv, null, handle)
    fun speech(input: String, output: String, rate: Int, speed: Double, pitch: Double): String? = jni { jniText(Java_app_absentmotion_media_FfampNative_speech(jniEnv, null, s(input), s(output), rate, speed, pitch)) }
    fun devices(): String = jniText(Java_app_absentmotion_media_FfampNative_devices(jniEnv, null)) ?: ""
    fun cameraOpen(video: String, audio: String?, record: String?, maxWidth: Int): Long = jni { Java_app_absentmotion_media_FfampNative_cameraOpen(jniEnv, null, s(video), s(audio), s(record), maxWidth) }
    fun cameraState(handle: Long): IntArray = jniInts(Java_app_absentmotion_media_FfampNative_cameraState(jniEnv, null, handle)) ?: IntArray(0)
    fun cameraCopy(handle: Long, out: ByteArray): Int = jni { Java_app_absentmotion_media_FfampNative_cameraCopy(jniEnv, null, handle, b(out)) }
    fun cameraStill(handle: Long, size: IntArray, waitMs: Int): ByteArray? = jni { jniBytes(Java_app_absentmotion_media_FfampNative_cameraStill(jniEnv, null, handle, i(size), waitMs)) }
    fun cameraFailed(handle: Long): String? = jniText(Java_app_absentmotion_media_FfampNative_cameraFailed(jniEnv, null, handle))
    fun cameraFinish(handle: Long): String? = jniText(Java_app_absentmotion_media_FfampNative_cameraFinish(jniEnv, null, handle))
    fun cameraClose(handle: Long): Unit = Java_app_absentmotion_media_FfampNative_cameraClose(jniEnv, null, handle)
}
