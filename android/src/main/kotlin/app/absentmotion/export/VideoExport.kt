package app.absentmotion.export

import app.absentmotion.platform.PlatformFeatures
import app.absentmotion.platform.alias
import app.absentmotion.platform.hardware
import app.absentmotion.platform.intOr
import android.hardware.HardwareBuffer
import android.media.ImageWriter
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Process
import android.util.Log
import android.view.Surface
import app.absentmotion.R
import app.absentmotion.Tier
import app.absentmotion.engine.EngineThread
import app.absentmotion.i18n.UiText
import app.absentmotion.i18n.txt
import app.absentmotion.model.Scene
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

typealias AudioMix = (startUs: Long, endUs: Long) -> ShortArray

interface FloatMix {
    fun floats(startUs: Long, endUs: Long): FloatArray
}

object ExportDebug {
    @Volatile var forceBuffers = false
    @Volatile var fakeFreeBytes = -1L
    @Volatile var refuseHardware = false
    @Volatile var failPlayers = 0
}

private object SwapchainExports {
    private const val OPEN = "open"
    private val build = "${Build.FINGERPRINT}|${app.absentmotion.BuildConfig.VERSION_CODE}"

    private fun prefs(context: Context) = context.getSharedPreferences("export_check", Context.MODE_PRIVATE)

    fun crashed(context: Context?): Boolean {
        context ?: return false
        val record = prefs(context).getString(OPEN, null)?.split(':', limit = 2) ?: return false
        val pid = record[0].toIntOrNull() ?: return false
        if (record.getOrNull(1) != build || pid == Process.myPid()) return false
        if (Build.VERSION.SDK_INT < 30) return true
        val reason = runCatching { context.getSystemService(ActivityManager::class.java)?.getHistoricalProcessExitReasons(context.packageName, pid, 1)?.firstOrNull()?.reason }.getOrNull()
        return reason == null || reason == ApplicationExitInfo.REASON_CRASH_NATIVE
    }

    fun open(context: Context?, running: Boolean) {
        val prefs = context?.let(::prefs) ?: return
        prefs.edit().apply { if (running) putString(OPEN, "${Process.myPid()}:$build") else remove(OPEN) }.commit()
    }
}

object ExportAudio {
    const val SAMPLE_RATE = 44100
    const val CHANNELS = 2

    @Volatile var mixFor: ((Scene, Int) -> AudioMix?)? = null
}

private const val BASE_US = 1_000_000L

internal const val PrimingKey = "absentmotion-priming-frames"
private const val OpusLookaheadFrames = 312

internal suspend fun exportVideo(
    engine: EngineThread, scene: Scene, s: ExportSettings, out: FileDescriptor, audio: AudioMix?,
    hotAtStart: Boolean = false, pauseMs: () -> Long = { 0L }, note: (UiText) -> Unit = {}, looks: (FrameLooks) -> Unit = {}, sample: IntArray? = null, checkStorage: () -> Unit = ::ensureStorage, progress: (Float) -> Unit,
) {
    val (width, height) = exportSize(scene, s.shortSide, even = true)
    val frames = frameCount(scene, s.fps)
    EncoderTrouble.last = null
    holdingVideo({ engine.holdVideo(active = true) }, { engine.releaseVideo(active = true) }) {
        if (s.codec == Codec.ProRes) exportProRes(engine, scene, s, out, audio, width, height, frames, sample, pauseMs, checkStorage, progress)
        else if (s.clear) exportClearVp9(engine, scene, s, out, audio, width, height, frames, sample, pauseMs, checkStorage, progress)
        else encode(engine, scene, s, out, audio, width, height, frames, hotAtStart, pauseMs, note, looks, sample, checkStorage, progress)
    }
}

private suspend fun drawClear(
    engine: EngineThread, scene: Scene, s: ExportSettings, width: Int, height: Int, frames: Int, sample: IntArray?,
    pauseMs: () -> Long, checkStorage: () -> Unit, progress: (Float) -> Unit, take: (Int, ByteArray) -> Unit,
) = engine.exportSession(scene, s.smoothing, s.fps) {
    val count = sample?.size ?: frames
    for (i in 0 until count) {
        val k = sample?.get(i) ?: i
        currentCoroutineContext().ensureActive()
        val drawing = System.nanoTime()
        val rgba = still(frameTimeMs(scene, s.fps, k), width, height) ?: throw ExportError(txt(R.string.export_error_draw_frame, k.toString()))
        take(k, rgba)
        progress((i + 1f) / count)
        if (i % 30 == 0) checkStorage()
        exportThermalPauseMs(pauseMs(), System.nanoTime() - drawing).takeIf { it > 0 }?.let { delay(it) }
    }
}

private suspend fun exportProRes(
    engine: EngineThread, scene: Scene, s: ExportSettings, out: FileDescriptor, audio: AudioMix?, width: Int, height: Int, frames: Int,
    sample: IntArray?, pauseMs: () -> Long, checkStorage: () -> Unit, progress: (Float) -> Unit,
) {
    if (!PlatformFeatures.ffamp) throw ExportError(txt(R.string.export_support_no_encoder, s.codec.label))
    val picture = File.createTempFile("export", ".mov")
    try {
        val handle = app.absentmotion.ffamp.FfampNative.clearOpen(picture.path, width, height, s.fps)
        if (handle == 0L) throw ExportError(txt(R.string.export_error_cannot_encode, s.codec.label, "${width}x$height"))
        try {
            drawClear(engine, scene, s, width, height, frames, sample, pauseMs, checkStorage, { progress(it * MovDrawnShare) }) { k, rgba ->
                exportCheck(app.absentmotion.ffamp.FfampNative.clearFrame(handle, rgba)) { txt(R.string.export_error_draw_frame, k.toString()) }
            }
            app.absentmotion.ffamp.FfampNative.clearFinish(handle)?.let { throw ExportError(txt(R.string.library_text_value, it)) }
        } finally {
            app.absentmotion.ffamp.FfampNative.clearClose(handle)
        }
        writeMov(picture, audio, s, scene.exportMs * 1000L, out, checkStorage) { progress(MovDrawnShare + it * (1f - MovDrawnShare)) }
    } finally {
        picture.delete()
        (audio as? java.io.Closeable)?.close()
    }
    progress(1f)
}

private fun openClearEncoder(s: ExportSettings, width: Int, height: Int, bitrate: Int, only: String?): MediaCodec {
    val flexible = MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
    val names = only?.let(::listOf) ?: MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        .filter { it.isEncoder && !it.alias && s.codec.mime in it.supportedTypes && runCatching { flexible in it.getCapabilitiesForType(s.codec.mime).colorFormats }.getOrDefault(false) }
        .sortedBy { it.hardware }.map { it.name }
    for (name in names) {
        val codec = try { MediaCodec.createByCodecName(name) } catch (e: Exception) { continue }
        try {
            codec.configure(MediaFormat.createVideoFormat(s.codec.mime, width, height).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, flexible)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_FRAME_RATE, s.fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            return codec
        } catch (e: Exception) {
            Log.w("AMExport", "$name refused a transparent ${width}x$height export", e)
            codec.release()
        }
    }
    throw ExportError(txt(R.string.export_error_cannot_encode, s.codec.label, "${width}x$height"))
}

internal fun clearPlanes(rgba: ByteArray, width: Int, height: Int, colour: ByteArray, matte: ByteArray) {
    val cw = (width + 1) / 2
    val ch = (height + 1) / 2
    val u = width * height
    val v = u + cw * ch
    for (y in 0 until height) for (x in 0 until width) {
        val i = (y * width + x) * 4
        val r = rgba[i].toInt() and 0xFF
        val g = rgba[i + 1].toInt() and 0xFF
        val b = rgba[i + 2].toInt() and 0xFF
        colour[y * width + x] = ((11966 * r + 40254 * g + 4064 * b + (16 shl 16) + 32768) shr 16).toByte()
        matte[y * width + x] = rgba[i + 3]
    }
    for (cy in 0 until ch) for (cx in 0 until cw) {
        var r = 0
        var g = 0
        var b = 0
        for (dy in 0..1) for (dx in 0..1) {
            val i = (minOf(2 * cy + dy, height - 1) * width + minOf(2 * cx + dx, width - 1)) * 4
            r += rgba[i].toInt() and 0xFF
            g += rgba[i + 1].toInt() and 0xFF
            b += rgba[i + 2].toInt() and 0xFF
        }
        colour[u + cy * cw + cx] = ((-6596 * r - 22188 * g + 28784 * b + (128 shl 18) + (1 shl 17)) shr 18).toByte()
        colour[v + cy * cw + cx] = ((28784 * r - 26145 * g - 2639 * b + (128 shl 18) + (1 shl 17)) shr 18).toByte()
    }
    matte.fill(128.toByte(), u, matte.size)
}

private fun fillImage(image: android.media.Image, planes: ByteArray, width: Int, height: Int) {
    val cw = (width + 1) / 2
    val ch = (height + 1) / 2
    val offsets = intArrayOf(0, width * height, width * height + cw * ch)
    for (p in 0..2) {
        val plane = image.planes[p]
        val w = if (p == 0) width else cw
        val h = if (p == 0) height else ch
        val buffer = plane.buffer
        for (y in 0 until h) {
            val row = y * plane.rowStride
            if (plane.pixelStride == 1) {
                buffer.position(row)
                buffer.put(planes, offsets[p] + y * w, w)
            } else for (x in 0 until w) buffer.put(row + x * plane.pixelStride, planes[offsets[p] + y * w + x])
        }
    }
}

private suspend fun exportClearVp9(
    engine: EngineThread, scene: Scene, s: ExportSettings, out: FileDescriptor, audio: AudioMix?, width: Int, height: Int, frames: Int,
    sample: IntArray?, pauseMs: () -> Long, checkStorage: () -> Unit, progress: (Float) -> Unit,
) {
    val bitrate = videoBitrate(width, height, s)
    val colour = openClearEncoder(s, width, height, bitrate, null)
    val matte = try { openClearEncoder(s, width, height, maxOf(bitrate / 2, 100_000), colour.name) } catch (t: Throwable) { colour.release(); throw t }
    val stop = AtomicBoolean()
    val failure = AtomicReference<Throwable>()
    fun fail(t: Throwable) { failure.compareAndSet(null, t); stop.set(true) }
    val sink = MatroskaSink(out, s.fps, webm = true)
    val mux = Mux(sink, if (audio != null) 2 else 1, MuxBudgetBytes, stop::get, ::fail)
    val workers = ArrayList<Thread>()
    var audioEncoder: MediaCodec? = null
    fun worker(name: String, body: () -> Unit) { workers += thread(name = "am-export-$name") { try { body() } catch (t: Throwable) { fail(t) } } }
    val pending = ArrayDeque<Pair<ByteArray, MediaCodec.BufferInfo>>()
    val mattes = HashMap<Long, ByteArray>()
    var track = -1
    var colourDone = false
    var matteDone = false
    fun take(codec: MediaCodec, isColour: Boolean, waitUs: Long): Boolean {
        val info = MediaCodec.BufferInfo()
        val index = codec.dequeueOutputBuffer(info, waitUs)
        if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED && isColour) track = mux.addTrack(codec.outputFormat.apply { setInteger(AlphaKey, 1) })
        if (index < 0) return false
        if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
            val bytes = ByteArray(info.size)
            codec.getOutputBuffer(index)!!.duplicate().apply { position(info.offset); limit(info.offset + info.size) }.get(bytes)
            if (isColour) pending.addLast(bytes to MediaCodec.BufferInfo().also { it.set(0, info.size, info.presentationTimeUs, info.flags) })
            else mattes[info.presentationTimeUs] = bytes
        }
        codec.releaseOutputBuffer(index, false)
        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { if (isColour) colourDone = true else matteDone = true }
        return true
    }
    fun flushPairs() {
        while (pending.isNotEmpty()) {
            val (bytes, info) = pending.first()
            val alpha = mattes.remove(info.presentationTimeUs) ?: if (matteDone) ByteArray(0) else return
            pending.removeFirst()
            if (alpha.isNotEmpty()) sink.alphas[info.presentationTimeUs] = alpha
            mux.write(track, java.nio.ByteBuffer.wrap(bytes), info)
        }
    }
    fun queue(codec: MediaCodec, planes: ByteArray?, ptsUs: Long, k: Int) {
        while (true) {
            failure.get()?.let { throw it }
            val index = codec.dequeueInputBuffer(10_000)
            if (index < 0) {
                while (take(colour, true, 0) || take(matte, false, 0)) continue
                flushPairs()
                continue
            }
            if (planes == null) {
                codec.queueInputBuffer(index, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                return
            }
            if (k % s.fps == 0) codec.setParameters(android.os.Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
            fillImage(codec.getInputImage(index) ?: throw ExportError(txt(R.string.export_error_draw_frame, k.toString())), planes, width, height)
            codec.queueInputBuffer(index, 0, planes.size, ptsUs, 0)
            return
        }
    }
    try {
        if (audio != null) {
            val sound = s.audio
            val coder = createAudioEncoder(sound).also { audioEncoder = it }
            val delay = EncoderDelay(OpusLookaheadFrames, settled = true)
            val totalUs = scene.exportMs * 1000L
            worker("audio-out") { drain(coder, mux, stop, 0, null, totalUs, rate = sound.effectiveRate, zeroStart = true) }
            worker("audio-in") { feedAudio(coder, audio, totalUs, stop, delay, sound.effectiveRate, sound.channels) }
        }
        val size = width * height + 2 * ((width + 1) / 2) * ((height + 1) / 2)
        val colourPlanes = ByteArray(size)
        val mattePlanes = ByteArray(size)
        drawClear(engine, scene, s, width, height, frames, sample, pauseMs, checkStorage, { progress(it * 0.98f) }) { k, rgba ->
            clearPlanes(rgba, width, height, colourPlanes, mattePlanes)
            val ptsUs = k * 1_000_000L / s.fps
            queue(colour, colourPlanes, ptsUs, k)
            queue(matte, mattePlanes, ptsUs, k)
            while (take(colour, true, 0) || take(matte, false, 0)) continue
            flushPairs()
        }
        val endUs = frames * 1_000_000L / s.fps
        queue(colour, null, endUs, frames)
        queue(matte, null, endUs, frames)
        val deadline = System.nanoTime() + FRAME_WAIT_MS * 1_000_000L
        while (!(colourDone && matteDone)) {
            failure.get()?.let { throw it }
            if (System.nanoTime() > deadline) throw ExportError(txt(R.string.export_error_stalled, (FRAME_WAIT_MS / 1000).toString()), ExportStalled())
            take(colour, true, 10_000)
            take(matte, false, 10_000)
            flushPairs()
        }
        flushPairs()
        if (track >= 0) mux.end(track)
        val joinJob = currentCoroutineContext().job
        runInterruptible(Dispatchers.IO) {
            while (workers.any { it.isAlive }) {
                joinJob.ensureActive()
                failure.get()?.let { throw it }
                workers.firstOrNull { it.isAlive }?.join(250)
            }
        }
        failure.get()?.let { throw it }
        mux.finish()
    } finally {
        withContext(NonCancellable + Dispatchers.IO) {
            stop.set(true)
            if (!joinBounded(workers, 1_500L)) {
                audioEncoder?.let { runCatching { it.stop() } }
                joinBounded(workers, 1_000L)
            }
            for (codec in listOf(colour, matte)) { runCatching { codec.stop() }; codec.release() }
            audioEncoder?.let { runCatching { it.stop() }; it.release() }
            mux.release()
            (audio as? java.io.Closeable)?.close()
        }
    }
    progress(1f)
}


internal suspend fun <T> holdingVideo(hold: () -> Job?, release: () -> Job?, block: suspend () -> T): T {
    val held = hold()
    try {
        held?.join()
        return block()
    } finally {
        withContext(NonCancellable) { release()?.join() }
    }
}

private val HighRefused: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

internal object EncoderTrouble {
    val bad: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    @Volatile var last: String? = null
    @Volatile var copying = false

    fun blameLast() { last?.let { bad += it } }
}

internal fun openVideoEncoder(s: ExportSettings, width: Int, height: Int, hot: Boolean, note: (UiText) -> Unit = {}, bitrate: Int? = null): MediaCodec =
    openVideoEncoder(s, width, height, hot, note, bitrate, pad540p = false).codec

private data class OpenedEncoder(val codec: MediaCodec, val width: Int, val height: Int)

private fun MediaCodecInfo.encodeSize(mime: String, width: Int, height: Int, pad540p: Boolean): Pair<Int, Int>? {
    val caps = getCapabilitiesForType(mime).videoCapabilities ?: return null
    if (caps.isSizeSupported(width, height)) return width to height
    if (!pad540p || mime != Codec.H264.mime || minOf(width, height) != 540) return null
    val (w, h) = alignedAvc540p(width, height, caps.widthAlignment, caps.heightAlignment)
    return (w to h).takeIf { caps.isSizeSupported(w, h) }
}

internal fun <T> encoderOrder(candidates: List<T>, bad: (T) -> Boolean, hardware: (T) -> Boolean, exact: (T) -> Boolean): List<T> =
    candidates.sortedWith(compareBy<T> { bad(it) }.thenByDescending { hardware(it) }.thenByDescending { exact(it) })

private fun openVideoEncoder(
    s: ExportSettings, width: Int, height: Int, hot: Boolean, note: (UiText) -> Unit, bitrate: Int? = null, pad540p: Boolean,
): OpenedEncoder {
    val mime = s.codec.mime
    val all = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { it.isEncoder && !it.alias && mime in it.supportedTypes }
    val requested = width to height
    val infos = encoderOrder(all.mapNotNull { info -> info.encodeSize(mime, width, height, pad540p)?.let { info to it } }
        .ifEmpty { all.map { it to requested } }, { it.first.name in EncoderTrouble.bad }, { it.first.hardware }, { it.second == requested })
    if (infos.isEmpty()) throw ExportError(txt(R.string.export_error_cannot_encode, s.codec.label, "${width}x$height"))
    var last: Throwable? = null
    for ((info, size) in infos) {
        val (w, h) = size
        if (ExportDebug.refuseHardware && info.hardware) continue
        val caps = info.getCapabilitiesForType(mime)
        val rated = runCatching { caps.videoCapabilities!!.getSupportedFrameRatesFor(w, h).upper }.getOrDefault(0.0)
        val key = "${info.name} ${w}x$h ${s.fps}"
        val fps = if (bitrate == null) s.fps else ratedFps(s.fps, rated)
        val high = mime == MediaFormat.MIMETYPE_VIDEO_AVC && key !in HighRefused && caps.profileLevels.any { it.profile == MediaCodecInfo.CodecProfileLevel.AVCProfileHigh }
        val bitrates = caps.videoCapabilities?.bitrateRange ?: continue
        val rate = encoderBitrate(bitrate ?: videoBitrate(width, height, s), bitrates.lower..bitrates.upper)
        val mode = bitrateMode(bitrate == null && s.bitrate > 0) { caps.encoderCapabilities?.isBitrateModeSupported(it) == true }
        val codec = try { MediaCodec.createByCodecName(info.name) } catch (e: Exception) {
            last = e
            Log.w("AMExport", "cannot create ${info.name}", e)
            continue
        }
        var highFailed = false
        for (bestEffort in listOf(true, false)) for (profile in if (high) listOf(true, false) else listOf(false)) for (picked in listOf(mode, null).distinct()) {
            try {
                codec.configure(encoderFormat(info, s, fps, w, h, profile, bestEffort, hot, rate, picked), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                Log.i("AMExport", "encoding with ${info.name}${if (profile) " (High)" else ""}${if (bestEffort) " at best effort" else ""} at $rate bps, mode ${picked ?: "default"}; rated for ${rated.toInt()} fps at ${w}x$h")
                if (highFailed && !profile) HighRefused += key
                if (!info.hardware && infos.any { it.first.hardware }) note(txt(R.string.export_note_software))
                EncoderTrouble.last = info.name
                return OpenedEncoder(codec, w, h)
            } catch (e: Exception) {
                last = e
                if (profile) highFailed = true
                Log.w("AMExport", "${info.name} refused ${w}x$h at ${s.fps} fps${if (profile) " (High)" else ""}${if (bestEffort) " at best effort" else ""}", e)
                runCatching { codec.reset() }
            }
        }
        codec.release()
    }
    throw ExportError(txt(R.string.export_error_encoder_busy), last)
}

internal fun ratedFps(wanted: Int, rated: Double): Int = if (rated < 1) wanted else minOf(wanted, rated.toInt())

internal fun encoderBitrate(wanted: Int, range: IntRange): Int = if (range.last <= 0) wanted else wanted.coerceIn(range.first.coerceAtLeast(1), range.last)

internal fun bitrateMode(exact: Boolean, supported: (Int) -> Boolean): Int? = when {
    exact && supported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR) -> MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
    supported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR) -> MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
    supported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR) -> MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
    else -> null
}

private fun encoderFormat(info: MediaCodecInfo, s: ExportSettings, fps: Int, width: Int, height: Int,
                          profile: Boolean, bestEffort: Boolean, hot: Boolean, bitrate: Int, mode: Int?) = MediaFormat.createVideoFormat(s.codec.mime, width, height).apply {
    setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
    setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
    if (mode != null) setInteger(MediaFormat.KEY_BITRATE_MODE, mode)
    setInteger(MediaFormat.KEY_FRAME_RATE, fps)
    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
    setInteger(MediaFormat.KEY_COLOR_STANDARD, if (fixedBt601(info)) MediaFormat.COLOR_STANDARD_BT601_NTSC else MediaFormat.COLOR_STANDARD_BT709)
    setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED)
    setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO)
    if (profile) setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
    if (bestEffort) setInteger(MediaFormat.KEY_PRIORITY, 1)
    if (hot) setInteger(MediaFormat.KEY_OPERATING_RATE, s.fps)
}

private fun hardwareEncodes(mime: String, width: Int, height: Int): Boolean = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any {
    it.isEncoder && !it.alias && it.hardware && mime in it.supportedTypes && it.encodeSize(mime, width, height, pad540p = true) != null
}

internal fun turnsForEncoder(s: ExportSettings, width: Int, height: Int): Boolean = Tier.compatible && width < height &&
    turnsToLandscape(width, height, s.container, hardwareEncodes(s.codec.mime, width, height), hardwareEncodes(s.codec.mime, height, width), true)

private suspend fun encode(
    engine: EngineThread, scene: Scene, s: ExportSettings, out: FileDescriptor, audio: AudioMix?, width: Int, height: Int, frames: Int,
    hotAtStart: Boolean, pauseMs: () -> Long, note: (UiText) -> Unit, looks: (FrameLooks) -> Unit, sample: IntArray?, checkStorage: () -> Unit, progress: (Float) -> Unit,
) {
    val pcm = audio != null && s.audio.codec == AudioCodec.Pcm
    if (pcm && !PlatformFeatures.ffamp) throw ExportError(txt(R.string.export_support_no_encoder, s.audio.codec.label))
    val turn = turnsForEncoder(s, width, height)
    val displayWidth = if (turn) height else width
    val displayHeight = if (turn) width else height
    val (encoder, codedWidth, codedHeight) = openVideoEncoder(s, displayWidth, displayHeight, hotAtStart, note, pad540p = true)
    val crop = (displayWidth to displayHeight).takeIf { displayWidth != codedWidth || displayHeight != codedHeight }
    if (turn) Log.i("AMExport", "encoding ${width}x$height as ${height}x$width turned a quarter, shown upright by the file's rotation")
    val stop = AtomicBoolean()
    val failure = AtomicReference<Throwable>()
    fun fail(t: Throwable) { failure.compareAndSet(null, t); stop.set(true) }
    val picture = try {
        if (ffampWritesMov(s, audio != null, PlatformFeatures.ffamp)) File.createTempFile("export", ".mp4") else null
    } catch (t: Throwable) {
        encoder.release()
        throw t
    }
    val pictureFile = try {
        picture?.takeIf { sample == null }?.let { scratch ->
            val needed = movScratchBytes(scene, s, width, height, pcm)
            val space = exportSpaceAt(scratch.absoluteFile.parentFile!!)
            if (space.availableBytes?.let { it < needed + MinFreeBytes } == true) throw StorageFullException(space, fileBytes = needed)
        }
        picture?.let { RandomAccessFile(it, "rw") }
    } catch (t: Throwable) {
        picture?.delete()
        encoder.release()
        throw t
    }
    val drawnShare = if (picture != null) MovDrawnShare else 0.98f
    val mux = try { Mux(openSink(if (picture != null) Container.Mp4 else s.container, pictureFile?.fd ?: out, s.fps, fixedBt601(encoder.codecInfo), if (turn) 90 else 0), if (audio != null && !pcm) 2 else 1, MuxBudgetBytes, stop::get, ::fail) }
        catch (t: Throwable) { encoder.release(); pictureFile?.close(); picture?.delete(); throw t }
    val videoDone = AtomicBoolean()
    val workers = ArrayList<Thread>()
    var surface: Surface? = null
    var audioEncoder: MediaCodec? = null
    val spent = LongArray(3)
    fun worker(name: String, body: () -> Unit) { workers += thread(name = "am-export-$name") { try { body() } catch (t: Throwable) { fail(t) } } }
    try {
        val input = encoder.createInputSurface().also { surface = it }
        encoder.start()
        worker("video") { drain(encoder, mux, videoDone, BASE_US, videoCrop = crop) }
        if (audio != null && !pcm) {
            val sound = s.audio
            val coder = createAudioEncoder(sound).also { audioEncoder = it }
            val aac = sound.codec == AudioCodec.Aac
            val delay = EncoderDelay(if (aac) aacDelayFrames(null) else OpusLookaheadFrames, settled = !aac)
            val totalUs = scene.exportMs * 1000L
            worker("audio-out") { drain(coder, mux, stop, 0, delay.takeIf { aac }, totalUs, rate = sound.effectiveRate, zeroStart = !aac) }
            worker("audio-in") { feedAudio(coder, audio, totalUs, stop, delay, sound.effectiveRate, sound.channels) }
        }
        engine.exportSession(scene, s.smoothing, s.fps) {
            var firstLook: FloatArray? = null
            suspend fun look(k: Int) {
                val (lookWidth, lookHeight) = lookSize(width, height)
                val rgba = runCatching { still(frameTimeMs(scene, s.fps, k), lookWidth, lookHeight) }.getOrNull() ?: return
                val seen = rgbaLook(rgba, lookWidth, lookHeight)
                if (k == 0) firstLook = seen
                if (k == frames / 2) firstLook?.let { looks(FrameLooks(k * 1_000_000L / s.fps, it, seen)) }
            }
            suspend fun eachFrame(flush: suspend () -> Unit = {}, draw: suspend (k: Int, presentNs: Long) -> Unit) {
                val started = System.nanoTime()
                val count = sample?.size ?: frames
                for (i in 0 until count) {
                    val k = sample?.get(i) ?: i
                    currentCoroutineContext().ensureActive()
                    failure.get()?.let { throw it }
                    val drawing = System.nanoTime()
                    draw(k, (BASE_US + i * 1_000_000L / s.fps) * 1000)
                    val frameNs = System.nanoTime() - drawing
                    spent[0] += frameNs
                    if (sample == null && (k == 0 || k == frames / 2)) look(k)
                    progress((i + 1f) / count * drawnShare)
                    if (i % 30 == 0) checkStorage()
                    exportThermalPauseMs(pauseMs(), frameNs).takeIf { it > 0 }?.let { delay(it) }
                }
                flush()
                encoder.signalEndOfInputStream()
                spent[2] = System.nanoTime() - started
                fun perFrame(ns: Long) = "%.1f".format(java.util.Locale.ROOT, ns / 1e6 / count.coerceAtLeast(1))
                Log.i("AMExport", "$count frames in ${spent[2] / 1_000_000} ms; per frame: ${perFrame(spent[2])} ms, drawing ${perFrame(spent[0] - spent[1])} ms, waiting for copies ${perFrame(spent[1])} ms")
            }
            val copies = turn || crop != null || ExportDebug.forceBuffers || EncoderTrouble.copying || (Build.VERSION.SDK_INT < 33 && !openGl()) || !stampsPresentTime() || SwapchainExports.crashed(engine.appContext)
            var fellBack = false
            val target = if (copies) 0L else try { attach(input) } catch (e: IllegalStateException) {
                if (e is kotlinx.coroutines.CancellationException || e is ExportError) throw e
                Log.w("AMExport", "cannot draw straight into the encoder, copying through buffers", e)
                fellBack = true
                0L
            }
            val buffers = copies || fellBack
            fun <T> settingUp(make: () -> T): T = try { make() } catch (e: Exception) {
                if (!fellBack || e is kotlinx.coroutines.CancellationException) throw e
                throw ExportError(txt(R.string.export_error_codec_busy), e)
            }
            Log.i("AMExport", "rendering ${sample?.size ?: frames} frames at ${width}x$height through ${if (buffers) "encoder buffers" else "the swapchain"}")
            if (buffers && !turn && crop == null && Build.VERSION.SDK_INT >= 33) {
                val writer = settingUp { ImageWriter.Builder(input).setMaxImages(3).setHardwareBufferFormat(HardwareBuffer.RGBA_8888)
                    .setUsage(HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE).build() }
                val writerClosed = AtomicBoolean()
                val abandoned = AtomicBoolean()
                fun closeWriter() { if (writerClosed.compareAndSet(false, true)) runCatching { writer.close() } }
                val dequeuer = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "am-export-dequeue").apply { isDaemon = true } }
                var pending: java.util.concurrent.Future<android.media.Image>? = null
                try {
                    eachFrame { k, presentNs ->
                        val future = dequeuer.submit<android.media.Image> {
                            val image = writer.dequeueInputImage()
                            if (abandoned.get()) {
                                runCatching { image.close() }
                                closeWriter()
                                throw java.util.concurrent.CancellationException()
                            }
                            image
                        }
                        pending = future
                        val image = try {
                            if (future.isDone) future.get()
                            else runInterruptible { future.get(FRAME_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS) }
                        } catch (e: java.util.concurrent.TimeoutException) {
                            future.cancel(true)
                            throw ExportError(txt(R.string.export_error_stalled, (FRAME_WAIT_MS / 1000).toString()), ExportStalled())
                        } catch (e: java.util.concurrent.ExecutionException) {
                            throw e.cause ?: e
                        } finally {
                            if (future.isDone) pending = null
                        }
                        try {
                            val drawn = image.hardwareBuffer?.use { renderInto(it, frameTimeMs(scene, s.fps, k)) } ?: false
                            exportCheck(drawn) { txt(R.string.export_error_draw_frame, k.toString()) }
                            image.timestamp = presentNs
                            writer.queueInputImage(image)
                        } catch (t: Throwable) {
                            image.close()
                            throw t
                        }
                    }
                } catch (t: Throwable) {
                    if (pending != null && !pending!!.isDone) {
                        runCatching { encoder.stop() }
                        surface?.let { surface = null; it.release() }
                    }
                    throw t
                } finally {
                    releaseBuffers()
                    if (pending != null && !pending!!.isDone) {
                        runCatching { encoder.stop() }
                        surface?.let { surface = null; it.release() }
                    }
                    abandoned.set(true)
                    pending?.let { runCatching { it.get(1_500L, java.util.concurrent.TimeUnit.MILLISECONDS).close() } }
                    dequeuer.shutdownNow()
                    if (runCatching { dequeuer.awaitTermination(500L, java.util.concurrent.TimeUnit.MILLISECONDS) }.getOrDefault(false)) {
                        closeWriter()
                    }
                }
            } else if (buffers) {
                val feed = settingUp { EncoderFeed(input, width, height, turn, codedWidth - displayWidth, codedHeight - displayHeight) }
                fun checkFeed(ok: Boolean, frameIndex: Int) {
                    if (ok) return
                    if (feed.timedOut) throw ExportError(txt(R.string.export_error_stalled, (FRAME_WAIT_MS / 1000).toString()), ExportStalled())
                    throw ExportError(txt(R.string.export_error_draw_frame, frameIndex.toString()))
                }
                try {
                    eachFrame({ checkFeed(feed.flush().also { spent[1] = feed.waitedNs }, frames - 1) }) { k, presentNs ->
                        checkFeed(feed.ready().also { spent[1] = feed.waitedNs }, k - 2)
                        exportCheck(renderInto(feed.next, frameTimeMs(scene, s.fps, k))) { txt(R.string.export_error_draw_frame, k.toString()) }
                        feed.send(presentNs)
                    }
                } catch (t: Throwable) {
                    runCatching { encoder.stop() }
                    surface?.let { surface = null; it.release() }
                    throw t
                } finally {
                    feed.close()
                    releaseBuffers()
                }
            } else {
                SwapchainExports.open(engine.appContext, true)
                try {
                    eachFrame { k, presentNs -> exportCheck(render(target, frameTimeMs(scene, s.fps, k), presentNs)) { txt(R.string.export_error_draw_frame, k.toString()) } }
                } finally {
                    detach(target)
                    SwapchainExports.open(engine.appContext, false)
                }
            }
        }
        val joinJob = currentCoroutineContext().job
        runInterruptible(Dispatchers.IO) {
            while (workers.any { it.isAlive }) {
                joinJob.ensureActive()
                failure.get()?.let { throw it }
                workers.firstOrNull { it.isAlive }?.join(250)
            }
        }
        failure.get()?.let { throw it }
        mux.finish()
        if (picture != null) writeMov(picture, audio.takeIf { pcm }, s, scene.exportMs * 1000L, out, checkStorage) { progress(MovDrawnShare + it * (1f - MovDrawnShare)) }
        else if (s.container == Container.Mov) markQuickTime(out)
    } finally {
        withContext(NonCancellable + Dispatchers.IO) {
            stop.set(true)
            videoDone.set(true)
            val joined = if (!joinBounded(workers, 1_500L)) {
                runCatching { encoder.stop() }
                audioEncoder?.let { runCatching { it.stop() } }
                joinBounded(workers, 1_000L)
            } else {
                true
            }
            if (joined) {
                runCatching { encoder.stop() }; encoder.release(); surface?.let { surface = null; it.release() }
                audioEncoder?.let { runCatching { it.stop() }; it.release() }
                mux.release()
                pictureFile?.close()
                picture?.delete()
                (audio as? java.io.Closeable)?.close()
            } else {
                val leftSurface = surface.also { surface = null }
                thread(isDaemon = true, name = "am-export-reap") {
                    workers.forEach { runCatching { it.join() } }
                    runCatching { encoder.stop() }; runCatching { encoder.release() }; runCatching { leftSurface?.release() }
                    audioEncoder?.let { runCatching { it.stop() }; runCatching { it.release() } }
                    mux.release()
                    runCatching { pictureFile?.close() }
                    runCatching { picture?.delete() }
                    runCatching { (audio as? java.io.Closeable)?.close() }
                }
            }
        }
    }
    progress(1f)
}

private const val FRAME_WAIT_MS = 15_000L

internal fun ffampWritesMov(s: ExportSettings, hasAudio: Boolean, ffamp: Boolean): Boolean =
    ffamp && (hasAudio && s.audio.codec == AudioCodec.Pcm || s.container == Container.Mov)

internal const val MovDrawnShare = 0.9f
private const val CopyChunkBytes = 8L shl 20

internal fun movScratchBytes(scene: Scene, s: ExportSettings, width: Int, height: Int, pcm: Boolean): Long =
    2 * ((videoBitrate(width, height, s) / 8.0 * scene.exportMs / 1000.0).toLong() + audioTrackBytes(scene, s, pcm))

internal fun movStep(done: Double, sound: Boolean): Float = if (sound) 0.3f + 0.5f * done.toFloat() else 0.8f * done.toFloat()

private suspend fun writeMov(picture: File, pcm: AudioMix?, s: ExportSettings, totalUs: Long, out: FileDescriptor, checkStorage: () -> Unit, progress: (Float) -> Unit) {
    val aac = s.audio.codec == AudioCodec.Aac
    val sound = File.createTempFile("export", if (aac) ".m4a" else ".wav")
    val joined = File(sound.path.substringBeforeLast('.') + ".mov")
    val job = currentCoroutineContext().job
    try {
        if (pcm != null) RandomAccessFile(sound, "rw").use { exportAudio(s.copy(audioFormat = if (aac) AudioFormat.M4a else AudioFormat.Wav16), totalUs, pcm, it.fd, checkStorage) { done -> progress(0.3f * done) } }
        withContext(Dispatchers.IO) {
            val step = java.util.function.DoublePredicate { done -> progress(movStep(done, pcm != null)); job.isActive }
            val problem = if (pcm != null) app.absentmotion.ffamp.FfampNative.merge(picture.path, sound.path, joined.path, step)
                else app.absentmotion.ffamp.FfampNative.rewrap(picture.path, joined.path, step)
            job.ensureActive()
            problem?.let { throw ExportError(txt(R.string.library_text_value, it)) }
            RandomAccessFile(picture, "rw").use { it.setLength(0) }
            sound.delete()
            FileInputStream(joined).channel.use { input ->
                val target = FileOutputStream(out).channel
                val size = input.size()
                var done = 0L
                while (done < size) {
                    job.ensureActive()
                    checkStorage()
                    done += input.transferTo(done, minOf(CopyChunkBytes, size - done), target).also { if (it <= 0) throw java.io.IOException("copy stalled") }
                    progress(0.8f + 0.2f * done / size)
                }
            }
        }
    } finally {
        sound.delete()
        joined.delete()
    }
}

internal fun fixedBt601(info: MediaCodecInfo): Boolean = Build.VERSION.SDK_INT <= 30 && !info.hardware

internal fun drain(codec: MediaCodec, mux: Mux, stop: AtomicBoolean, ptsShift: Long,
                  audioDelay: EncoderDelay? = null, totalUs: Long = Long.MAX_VALUE, trace: Boolean = false, rate: Int = ExportAudio.SAMPLE_RATE,
                  zeroStart: Boolean = false, videoCrop: Pair<Int, Int>? = null) {
    var shift = ptsShift
    var first = !zeroStart
    val audioTime = audioDelay?.let { AacTimestamps(rate = rate, negative = mux.negativeTimes) }
    val info = MediaCodec.BufferInfo()
    var track = -1
    while (!stop.get()) {
        val index = codec.dequeueOutputBuffer(info, 10_000)
        when {
            index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                val format = codec.outputFormat
                if (videoCrop != null) {
                    val (w, h) = videoCrop
                    val csd = format.getByteBuffer("csd-0")?.duplicate()
                    if (csd != null && csd.remaining() > 0) {
                        val bytes = ByteArray(csd.remaining()).also { csd.get(it) }
                        val patched = runCatching { cropAvcParameterSets(bytes, w, h) }.getOrNull()
                        if (patched != null) format.setByteBuffer("csd-0", ByteBuffer.wrap(patched))
                    }
                    format.setInteger(MediaFormat.KEY_WIDTH, w)
                    format.setInteger(MediaFormat.KEY_HEIGHT, h)
                }
                if (audioDelay != null) {
                    val frames = aacDelayFrames(format.intOr(MediaFormat.KEY_ENCODER_DELAY, -1))
                    audioDelay.found(frames)
                    audioTime?.delayFrames = frames
                    if (trace) android.util.Log.i("AMAac", "delay=$frames format=$format")
                    shift = frames * 1_000_000L / rate
                    format.setInteger(MediaFormat.KEY_ENCODER_DELAY, 0)
                    format.setInteger(PrimingKey, frames)
                }
                track = mux.addTrack(format)
            }
            index >= 0 -> {
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    if (!first) { first = true; shift = info.presentationTimeUs }
                    if (trace) android.util.Log.i("AMAac", "packet pts=${info.presentationTimeUs} shift=$shift size=${info.size}")
                    val timestamp = if (audioTime != null) audioTime.map(info.presentationTimeUs)
                        else (info.presentationTimeUs - shift).takeIf { it >= 0 }
                    if (timestamp != null && timestamp < totalUs) {
                        info.presentationTimeUs = timestamp
                        val output = codec.getOutputBuffer(index)!!
                        val cropped = if (videoCrop != null && info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0) {
                            val bytes = ByteArray(info.size)
                            output.duplicate().apply { position(info.offset); limit(info.offset + info.size) }.get(bytes)
                            runCatching { cropAvcParameterSets(bytes, videoCrop.first, videoCrop.second) }.getOrNull()
                        } else null
                        if (cropped != null) {
                            info.offset = 0
                            info.size = cropped.size
                        }
                        mux.write(track, cropped?.let(ByteBuffer::wrap) ?: output, info)
                    }
                }
                codec.releaseOutputBuffer(index, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                    if (track >= 0) mux.end(track)
                    return
                }
            }
        }
    }
}

internal fun feedAudio(codec: MediaCodec, mix: AudioMix, totalUs: Long, stop: AtomicBoolean, delay: EncoderDelay,
                       rate: Int = ExportAudio.SAMPLE_RATE, channels: Int = ExportAudio.CHANNELS, onFed: (Long) -> Unit = {}) {
    val totalFrames = totalUs * rate / 1_000_000
    var fed = 0L
    fun queue(flags: Int, pcm: ShortArray, from: Int): Int {
        while (!stop.get()) {
            val index = codec.dequeueInputBuffer(10_000)
            if (index < 0) continue
            val buffer = codec.getInputBuffer(index)!!.apply { clear(); order(ByteOrder.LITTLE_ENDIAN) }
            val n = minOf(pcm.size - from, buffer.remaining() / 2) / channels * channels
            if (n > 0) buffer.asShortBuffer().put(pcm, from, n)
            codec.queueInputBuffer(index, 0, n * 2, fed * 1_000_000 / rate, flags)
            fed += n / channels
            onFed(fed)
            return n
        }
        return 0
    }
    fun feedAll() {
        while (fed < aacInputFrames(totalUs, delay.get(), rate) && !stop.get()) {
            val want = minOf(rate / 2L, aacInputFrames(totalUs, delay.get(), rate) - fed).toInt()
            val real = minOf(want.toLong(), (totalFrames - fed).coerceAtLeast(0)).toInt()
            val pcm = if (real == 0) ShortArray(want * channels)
                else toChannels(mix(fed * 1_000_000 / rate, (fed + real) * 1_000_000 / rate), channels).copyOf(want * channels)
            var offset = 0
            while (offset < pcm.size && !stop.get()) offset += queue(0, pcm, offset)
        }
    }
    feedAll()
    if (delay.await(stop)) feedAll()
    queue(MediaCodec.BUFFER_FLAG_END_OF_STREAM, ShortArray(0), 0)
}

internal fun toChannels(stereo: ShortArray, channels: Int): ShortArray =
    if (channels != 1) stereo else ShortArray(stereo.size / 2) { ((stereo[2 * it] + stereo[2 * it + 1]) / 2).toShort() }

internal fun createAudioEncoder(a: AudioSettings): MediaCodec =
    startEncoder(MediaFormat.createAudioFormat(a.codec.mime, a.effectiveRate, a.channels).apply {
        if (a.codec == AudioCodec.Aac) setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
        setInteger(MediaFormat.KEY_BIT_RATE, a.bitrateKbps * 1000)
    }, a.codec.label)

internal fun startEncoder(format: MediaFormat, label: String): MediaCodec {
    val mime = format.getString(MediaFormat.KEY_MIME)!!
    val names = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        .filter { it.isEncoder && !it.alias && it.supportedTypes.any { type -> type.equals(mime, ignoreCase = true) } }.map { it.name }
    if (names.isEmpty()) throw ExportError(txt(R.string.export_support_no_encoder, label))
    for (name in names) {
        val codec = try { MediaCodec.createByCodecName(name) } catch (e: Exception) { Log.w("AMExport", "cannot create $name", e); continue }
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            return codec
        } catch (e: Exception) {
            Log.w("AMExport", "$name refused $format", e)
            codec.release()
        }
    }
    throw ExportError(txt(R.string.export_error_audio_encoder, label))
}

internal fun exportAacForTest(file: File, totalUs: Long) {
    val stop = AtomicBoolean()
    val failure = AtomicReference<Throwable>()
    val delay = EncoderDelay(aacDelayFrames(null))
    val codec = createAudioEncoder(AudioSettings())
    val mux = try { Mux(MuxerSink(file.path), 1) { failure.compareAndSet(null, it); stop.set(true) } }
        catch (t: Throwable) { codec.stop(); codec.release(); throw t }
    val output = thread(name = "am-aac-check") {
        try { drain(codec, mux, stop, 0, delay, totalUs, true) }
        catch (t: Throwable) { failure.compareAndSet(null, t); stop.set(true) }
    }
    try {
        feedAudio(codec, { from, to ->
            val frames = ((to - from) * ExportAudio.SAMPLE_RATE / 1_000_000).toInt()
            ShortArray(frames * ExportAudio.CHANNELS) { index ->
                val t = from / 1e6 + index / ExportAudio.CHANNELS.toDouble() / ExportAudio.SAMPLE_RATE
                if (t < 0.01 || t >= totalUs / 1e6 - 0.01) (10000 * kotlin.math.sin(t * 2 * Math.PI * 440)).toInt().toShort() else 0
            }
        }, totalUs, stop, delay)
        output.join()
        failure.get()?.let { throw it }
        mux.finish()
    } finally {
        stop.set(true)
        output.join()
        runCatching { codec.stop() }
        codec.release()
        mux.release()
    }
}

