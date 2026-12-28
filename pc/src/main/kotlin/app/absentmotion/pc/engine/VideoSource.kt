package app.absentmotion.pc.engine

import java.io.File

interface VideoSource : AutoCloseable {
    val info: VideoInfo
    fun frame(timeMs: Long): VideoFrame?
    fun frameExact(timeUs: Long): VideoFrame?
}

data class VideoInfo(val width: Int, val height: Int, val durationMs: Long, val fps: Double)

data class VideoFrame(val width: Int, val height: Int, val rgba: ByteArray)

class NativeVideoSource(file: File) : AutoCloseable {
    private var video = DesktopNative.ffampVideoOpen(file.absolutePath).also { require(it != 0L) { "native decoder cannot open ${file.name}" } }
    private val values = DesktopNative.ffampVideoInfo(video)
    val info = VideoInfo(values[0].toInt(), values[1].toInt(), values[2].toLong() / 1000, values[3])
    val orientation = values[4].toInt()
    val hasAudio = values[5] != 0.0
    val hardware = values[6] != 0.0

    fun show(handle: Long, uri: String, timeUs: Long, exact: Boolean): Int = if (video == 0L) -1 else DesktopNative.ffampVideoFrame(handle, video, uri, timeUs, exact)

    fun showLayer(handle: Long, uri: String, layer: Long, timeUs: Long, exact: Boolean, waitMs: Int = if (exact) 15000 else 30): Int =
        if (video == 0L) -1 else DesktopNative.ffampVideoFrameLayer(handle, video, uri, layer, timeUs, waitMs)

    fun flat(layer: Long): Boolean = video != 0L && DesktopNative.ffampVideoFlat(video, layer)

    fun rest(): Int = if (video == 0L) 0 else DesktopNative.ffampVideoRest(video)

    override fun close() {
        if (video != 0L) DesktopNative.ffampVideoClose(video)
        video = 0L
    }
}
