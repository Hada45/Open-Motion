package app.absentmotion.export

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.util.Log
import app.absentmotion.R
import app.absentmotion.engine.EngineThread
import app.absentmotion.i18n.UiText
import app.absentmotion.i18n.txt
import app.absentmotion.media.MediaEngine
import app.absentmotion.media.MediaSink
import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopNative
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileDescriptor
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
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
    @Volatile var emptyPlain = false
    val lostReads = AtomicInteger()
    val lostDraws = AtomicInteger()
    val lostStills = AtomicInteger()
    val lostVideo = AtomicInteger()
    val stuckVideo = AtomicInteger()
    val processorDraws = AtomicInteger()
}

object ExportAudio {
    const val SAMPLE_RATE = 44100
    const val CHANNELS = 2

    @Volatile var mixFor: ((Scene, Int) -> AudioMix?)? = null
}

internal const val PrimingKey = "absentmotion-priming-frames"

private const val FrameBuffers = 4
private const val WriterGraceMs = 5_000L

internal fun frameBufferCount(width: Int, height: Int): Int {
    val cap = if (app.absentmotion.platform.PlatformFeatures.desktop) 192L shl 20 else 48L shl 20
    val minBuffers = if (app.absentmotion.platform.PlatformFeatures.desktop) 2 else 1
    return (cap / (width.toLong() * height * 4)).toInt().coerceIn(minBuffers, FrameBuffers)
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

internal object ExportPriority {
    private var running = 0

    @Synchronized fun enter() { if (running++ == 0) DesktopNative.exportPriority(true) }

    @Synchronized fun leave() { if (--running == 0) DesktopNative.exportPriority(false) }

    fun <T> lowered(block: () -> T): T {
        if (app.absentmotion.desk.DeskOs.windows) return block()
        var made: Result<T>? = null
        thread(name = "am-export-open") { DesktopNative.lowerThread(); made = runCatching(block) }.join()
        return made!!.getOrThrow()
    }
}

internal object EncoderTrouble {
    val bad: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val badScoped = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private const val EXPIRE_MS = 10L * 60_000L
    @Volatile var last: String? = null
    @Volatile var copying = false

    private fun key(name: String, codec: Codec, width: Int, height: Int): String {
        val bucket = maxOf(width, height) / 720
        return "$name|${codec.name}|$bucket"
    }

    fun blameLast() { last?.let { bad += it } }

    fun isBad(name: String, codec: Codec, width: Int, height: Int): Boolean {
        if (name in bad) return true
        val k = key(name, codec, width, height)
        val at = badScoped[k] ?: return false
        if (System.currentTimeMillis() - at > EXPIRE_MS) {
            badScoped.remove(k, at)
            return false
        }
        return true
    }

    fun blame(name: String, codec: Codec, width: Int, height: Int) {
        badScoped[key(name, codec, width, height)] = System.currentTimeMillis()
    }
}

internal suspend fun pickEncoder(names: List<String>, hardware: (String) -> Boolean, works: (String, Boolean) -> Boolean, wait: suspend () -> Unit): String? {
    val first = names.firstOrNull { works(it, false) } ?: return null
    val skipped = names.takeWhile { it != first }.filter(hardware)
    if (hardware(first) || skipped.isEmpty()) return first
    wait()
    return skipped.firstOrNull { works(it, true) } ?: first
}

internal object DeskEncoders {
    private const val HardwareSide = 4096
    private const val SoftwareSide = 8192

    val available: Set<String> by lazy { MediaEngine.current.encoders() }

    fun hardware(name: String): Boolean = when {
        name.startsWith("lib") || name.endsWith("_ffamp") -> false
        name == "aac_mf" -> false
        name.endsWith("_mf") -> true
        else -> name !in setOf("aac", "opus", "flac")
    }

    fun video(codec: Codec): List<String> = when (codec) {
        Codec.H264 -> listOf("h264_videotoolbox", "h264_nvenc", "h264_qsv", "h264_amf", "h264_vaapi", "h264_mf", "h264_ffamp")
        Codec.Hevc -> listOf("hevc_videotoolbox", "hevc_nvenc", "hevc_qsv", "hevc_amf", "hevc_vaapi", "hevc_mf")
        Codec.Av1 -> listOf("av1_nvenc", "av1_qsv", "av1_amf", "av1_vaapi", "libsvtav1", "libaom-av1")
        Codec.Vp9 -> listOf("vp9_qsv", "libvpx-vp9")
        Codec.Apv -> listOf("liboapv")
        Codec.ProRes -> listOf("prores_ffamp")
    }.filter { it in available }

    fun audio(codec: AudioCodec, kbps: Int = 0): List<String> = when (codec) {
        AudioCodec.Aac -> listOfNotNull("aac_at", "aac_mf".takeIf { kbps in 1..192 }, "aac")
        AudioCodec.Opus -> listOf("libopus", "opus")
        AudioCodec.Pcm -> return listOf("pcm_s16le")
    }.filter { it in available }

    private val channelBits = mapOf("libopus" to 256_000, "opus" to 255_000, "aac_at" to 256_000, "aac" to 264_600)

    fun side(name: String): Int = if (hardware(name)) HardwareSide else SoftwareSide

    fun videoCaps(names: (Codec) -> List<String>): List<EncoderCaps> = Codec.entries.flatMap { codec ->
        names(codec).map { name ->
            val side = side(name)
            EncoderCaps(name, codec.mime, hardware(name), 2..side, 2..side, 2, 2, listOf(SizePoint(side, side, 240.0)), 10_000..800_000_000)
        }
    }

    private val working = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val refusedAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private const val RetryRefusedMs = 30_000L
    internal const val HardwareRetryMs = 600L

    fun works(name: String, s: ExportSettings, width: Int, height: Int, fresh: Boolean = false): Boolean {
        if (name == "av1_amf" && (width % 64 != 0 || height % 16 != 0)) return false
        val key = "$name ${width}x$height ${s.fps} ${s.codec} ${videoBitrate(width, height, s)}"
        working[key]?.let { return it }
        val now = System.nanoTime()
        refusedAt[key]?.let { if (!fresh && now - it < RetryRefusedMs * 1_000_000L) return false }
        val ok = MediaEngine.current.encoderWorks(name, s, width, height)
        if (ok || !hardware(name)) { working[key] = ok; refusedAt.remove(key) } else refusedAt[key] = now
        return ok
    }

    suspend fun pick(names: List<String>, s: ExportSettings, width: Int, height: Int): String? =
        pickEncoder(names, ::hardware, { name, fresh -> works(name, s, width, height, fresh) }) { kotlinx.coroutines.delay(HardwareRetryMs) }

    private val seeded = AtomicBoolean()

    fun seedReport(context: Context) {
        val prefs = context.getSharedPreferences("export_device", Context.MODE_PRIVATE)
        if (prefs.getString("report", null) != null && !seeded.compareAndSet(false, true)) return
        runCatching {
            val caps = DeviceCapabilities.of(context)
            val old = runCatching { prefs.getString("report", null)?.let { DeviceReport.fromJson(JSONObject(it)) } }.getOrNull()
            val video = videoCaps(::video)
            val sound = AudioCodec.entries.flatMap { codec -> audio(codec, 192).map { EncoderCaps(it, codec.mime, false, maxChannels = 2, channelBits = channelBits[it] ?: 0) } } +
                listOf("audio/flac", "audio/flac-24").filter { "flac" in available }.map { EncoderCaps("flac", it, false, maxChannels = 2) }
            val report = DeviceReport(caps.key, video + sound, old?.takeIf { it.key == caps.key }?.probe, android.os.Build.VERSION.SDK_INT)
            prefs.edit().putString("report", report.toJson().toString()).apply()
        }.onFailure { Log.w("AMExport", "cannot list the encoders", it) }
    }
}

internal fun copyInto(file: File, out: FileDescriptor) {
    val size = file.length()
    try {
        FileInputStream(file).channel.use { input ->
            val target = FileOutputStream(out).channel
            var done = 0L
            while (done < size) {
                val moved = input.transferTo(done, size - done, target)
                if (moved <= 0L) throw java.io.IOException("copy stalled")
                done += moved
            }
            target.force(false)
        }
    } catch (e: java.io.IOException) {
        if (isStorageFailure(e)) throw StorageFullException(cause = e, fileBytes = size)
        throw e
    }
}

internal suspend fun <T> beating(progress: (Float) -> Unit, at: Float, everyMs: Long = 1000, work: suspend () -> T): T = coroutineScope {
    val beat = launch { while (true) { delay(everyMs); progress(at) } }
    try { work() } finally { beat.cancel() }
}

internal fun tempExportSpace(temp: File): ExportSpace = temp.absoluteFile.parentFile.let {
    exportSpaceAt(it, app.absentmotion.platform.homeShort(it.path))
}

internal fun exportTemp(ext: String, dir: File? = null): File =
    (dir?.takeIf { it.isDirectory && it.canWrite() } ?: File(android.content.Desk.context.cacheDir, "export").also { it.mkdirs() }).resolve(".part-${System.nanoTime()}.$ext")

internal suspend fun writePcm(mix: AudioMix, totalUs: Long, rate: Int, file: File, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
    val totalFrames = totalUs * rate / 1_000_000
    val space = tempExportSpace(file)
    if (space.availableBytes?.let { it < totalFrames * 4 + MinFreeBytes } == true) throw StorageFullException(space)
    file.outputStream().buffered(1 shl 16).use { out ->
        var frame = 0L
        while (frame < totalFrames) {
            currentCoroutineContext().ensureActive()
            val next = minOf(totalFrames, frame + rate / 2)
            val pcm = mix(frame * 1_000_000 / rate, next * 1_000_000 / rate)
            val wanted = ((next - frame) * 2).toInt()
            val bytes = ByteBuffer.allocate(wanted * 2).order(ByteOrder.LITTLE_ENDIAN)
            bytes.asShortBuffer().put(pcm, 0, minOf(pcm.size, wanted))
            out.write(bytes.array())
            frame = next
            progress(frame.toFloat() / totalFrames)
        }
    }
}

internal suspend fun exportVideo(
    engine: EngineThread, scene: Scene, s: ExportSettings, out: FileDescriptor, audio: AudioMix?,
    hotAtStart: Boolean = false, pauseMs: () -> Long = { 0L }, note: (UiText) -> Unit = {}, looks: (FrameLooks) -> Unit = {}, sample: IntArray? = null, checkStorage: () -> Unit = {}, writeStallMs: Long = StallMs, progress: (Float) -> Unit,
) {
    val (width, height) = exportSize(scene, s.shortSide, even = true)
    val frames = frameCount(scene, s.fps)
    EncoderTrouble.last = null
    val names = DeskEncoders.video(s.codec).filter { !EncoderTrouble.isBad(it, s.codec, width, height) && !((ExportDebug.refuseHardware || s.clear) && DeskEncoders.hardware(it)) }.toMutableList()
    val result = exportTemp(s.container.ext, exportDestinationDir(out))
    checkStorage()
    val log = exportTemp("log")
    val pcm = audio?.let { exportTemp("pcm") }
    var sink: MediaSink? = null
    ExportPriority.enter()
    try {
        var firstEncoder: String? = withContext(Dispatchers.IO) { DeskEncoders.pick(names, s, width, height) }
            ?: throw ExportError(txt(R.string.desk_export_no_encoder, s.codec.label, "${width}x$height"))
        val mixed = if (pcm != null) 0.05f else 0f
        if (audio != null && pcm != null) writePcm(audio, scene.exportMs * 1000L, s.audio.effectiveRate, pcm) { progress(it * mixed) }
        var trouble: Throwable? = null
        var readBack = true
        while (true) {
            val encoder = firstEncoder ?: withContext(Dispatchers.IO) { DeskEncoders.pick(names, s, width, height) }
                ?: throw trouble ?: ExportError(txt(R.string.desk_export_no_encoder, s.codec.label, "${width}x$height"))
            firstEncoder = null
            names.subList(0, names.indexOf(encoder) + 1).clear()
            if (!DeskEncoders.hardware(encoder) && DeskEncoders.video(s.codec).any(DeskEncoders::hardware)) note(txt(R.string.desk_export_note_software))
            EncoderTrouble.last = encoder
            Log.i("AMExport", "encoding ${width}x$height at ${s.fps} fps with $encoder")
            val running = ExportPriority.lowered { MediaEngine.current.videoExport(encoder, s, width, height, pcm, result, log) }.also { sink = it }
            val buffers = frameBufferCount(width, height)
            val queue = ArrayBlockingQueue<ByteArray>(buffers)
            val free = ArrayBlockingQueue<ByteArray>(buffers)
            val end = ByteArray(0)
            val failure = AtomicReference<Throwable>()
            val written = AtomicInteger()
            val writing = java.util.concurrent.atomic.AtomicLong(0L)
            val wasPaused = AtomicBoolean()
            fun stuck(): Boolean {
                if (app.absentmotion.platform.exportGpuPaused()) {
                    wasPaused.set(true)
                    return false
                }
                if (wasPaused.compareAndSet(true, false) && writing.get() != 0L) {
                    writing.set(System.nanoTime())
                    return false
                }
                val since = writing.get()
                if (since == 0L || System.nanoTime() - since < writeStallMs * 1_000_000L) return false
                Log.w("AMExport", "$encoder took over ${writeStallMs / 1000} s to accept frame ${written.get()}")
                failure.compareAndSet(null, ExportStalled(abandoned = true))
                return true
            }
            fun <T : Any> waitFor(step: () -> T?): T? {
                while (failure.get() == null && !stuck()) step()?.let { return it }
                return null
            }
            val writer = thread(isDaemon = true, name = "am-export-write") {
                try {
                    DesktopNative.lowerThread()
                    val stdin = running.output
                    while (true) {
                        val pixels = queue.take()
                        if (pixels === end) break
                        while (app.absentmotion.platform.exportGpuPaused() && failure.get() == null) Thread.sleep(100)
                        app.absentmotion.platform.withAutoReleasePool {
                            writing.set(System.nanoTime())
                            stdin.write(pixels)
                            writing.set(0L)
                        }
                        free.offer(pixels)
                        written.incrementAndGet()
                    }
                    writing.set(System.nanoTime())
                    stdin.flush()
                    writing.set(0L)
                } catch (t: Throwable) {
                    failure.compareAndSet(null, t)
                    queue.clear()
                }
            }
            var drawnFirst: FloatArray? = null
            var drawnLooks: FrameLooks? = null
            var misread = false
            var flatFrames = 0
            val looksAt = lookFrames(frames, s.fps)
            val more = ArrayList<Pair<Long, FloatArray>>()
            val ok = try {
                try {
                    repeat(buffers) { free.add(ByteArray(width * height * 4)) }
                    if (!app.absentmotion.platform.PlatformFeatures.desktop) engine.trimMemory()
                    engine.exportSession(scene, s.smoothing, s.fps) {
                        suspend fun buffer() = runInterruptible(Dispatchers.IO) { waitFor { free.poll(50, java.util.concurrent.TimeUnit.MILLISECONDS) } }
                        suspend fun send(pixels: ByteArray) { runInterruptible(Dispatchers.IO) { waitFor { pixels.takeIf { queue.offer(it, 50, java.util.concurrent.TimeUnit.MILLISECONDS) } } } }
                        suspend fun waitGpu() {
                            while (app.absentmotion.platform.exportGpuPaused()) {
                                currentCoroutineContext().ensureActive()
                                delay(100)
                            }
                        }
                        try {
                            val count = sample?.size ?: frames
                            for (i in 0 until count) {
                                val k = sample?.get(i) ?: i
                                currentCoroutineContext().ensureActive()
                                waitGpu()
                                failure.get()?.let { throw ExportError(txt(R.string.library_text_value, running.problem()), it) }
                                val pixels = buffer() ?: continue
                                waitGpu()
                                val drawing = System.nanoTime()
                                val at = frameTimeMs(scene, s.fps, k)
                                val got = if (readBack) frameInto(at, width, height, pixels) else if (stillInto(at, width, height, pixels)) 1 else -1
                                if (got == 1 && readBack && sample == null && !s.clear) (if (k == 1) drawnFirst else if (k == frames / 2 + 1) drawnLooks?.middle else null)?.let { drawn ->
                                    val read = rgbaLook(pixels, width, height, premultiplied = true)
                                    if (lostPicture(drawn, read)) {
                                        misread = true
                                        throw IllegalStateException("frame ${k - 1} read back from the graphics card does not match the drawn frame").also { failure.compareAndSet(null, it) }
                                    }
                                }
                                if (got == 1 && readBack && sample == null && !s.clear && k > 0 && flatPixels(pixels, width, height) && (++flatFrames <= 20 || flatFrames % 30 == 0)) {
                                    val (w, h) = lookSize(width, height)
                                    val drawn = still(frameTimeMs(scene, s.fps, k - 1), w, h)?.let { rgbaLook(it, w, h) }
                                    if (drawn != null && lostPicture(drawn, rgbaLook(pixels, width, height, premultiplied = true))) {
                                        misread = true
                                        throw IllegalStateException("frame ${k - 1} came back empty from the graphics card").also { failure.compareAndSet(null, it) }
                                    }
                                }
                                when (got) {
                                    1 -> send(pixels)
                                    0 -> free.offer(pixels)
                                    else -> throw ExportError(txt(R.string.export_error_draw_frame, k.toString()))
                                }
                                val frameNs = System.nanoTime() - drawing
                                val (lookWidth, lookHeight) = lookSize(width, height)
                                if (sample == null && !s.clear && (k == 0 || k == frames / 2 || k in looksAt)) still(frameTimeMs(scene, s.fps, k), lookWidth, lookHeight)?.let { rgba ->
                                    val seen = rgbaLook(rgba, lookWidth, lookHeight)
                                    if (k in looksAt) more += k * 1_000_000L / s.fps to seen
                                    if (k == 0) drawnFirst = seen
                                    if (k == frames / 2) drawnFirst?.let { drawnLooks = FrameLooks(k * 1_000_000L / s.fps, it, seen) }
                                }
                                progress(mixed + (i + 1f) / count * (0.98f - mixed))
                                if (i % 30 == 0) tempExportSpace(result).requireStorage()
                                exportThermalPauseMs(pauseMs(), frameNs).takeIf { it > 0 }?.let { delay(it) }
                            }
                            if (readBack) buffer()?.let { pixels ->
                                waitGpu()
                                if (lastFrameInto(pixels) != 1) throw ExportError(txt(R.string.export_error_draw_frame, (frames - 1).toString()))
                                send(pixels)
                            }
                        } finally {
                            lastFrameInto(null)
                        }
                    }
                    runInterruptible(Dispatchers.IO) { waitFor { Unit.takeIf { queue.offer(end, 50, java.util.concurrent.TimeUnit.MILLISECONDS) } } }
                    runInterruptible(Dispatchers.IO) { waitFor { writer.join(50); Unit.takeIf { !writer.isAlive } } }
                } finally {
                    if (writer.isAlive) { running.close(); queue.clear(); queue.offer(end); writer.join(WriterGraceMs) }
                }
                beating(progress, 0.98f) { runInterruptible(Dispatchers.IO) { running.finish() } }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException || failure.get() == null) throw t
                false
            }
            val problem = failure.get()?.let { ExportError(txt(R.string.library_text_value, running.problem()), it) }
                ?: if (!ok) ExportError(txt(R.string.library_text_value, running.problem())) else null
            if (misread && !writer.isAlive) {
                Log.w("AMExport", "frames read back from the graphics card are wrong, exporting again with direct reads", problem)
                running.close()
                File(result.path + ".part").delete()
                result.delete()
                readBack = false
                firstEncoder = encoder
                note(txt(R.string.export_note_retry))
                continue
            }
            if (problem != null) storageFailure(problem) { tempExportSpace(result) }?.let { throw it }
            if (problem != null && failure.get() is ExportStalled && names.any { !DeskEncoders.hardware(it) } && DeskEncoders.hardware(encoder) && !writer.isAlive) {
                Log.w("AMExport", "$encoder stopped taking frames, exporting again with the software encoder", problem)
                running.close()
                File(result.path + ".part").delete()
                result.delete()
                EncoderTrouble.blame(encoder, s.codec, width, height)
                names.retainAll { !DeskEncoders.hardware(it) }
                note(txt(R.string.export_note_retry))
                trouble = problem
                continue
            }
            if (problem != null && written.get() <= buffers && names.isNotEmpty() && !writer.isAlive) {
                Log.w("AMExport", "$encoder failed at start, trying the next encoder", problem)
                running.close()
                EncoderTrouble.blame(encoder, s.codec, width, height)
                note(txt(R.string.export_note_retry))
                trouble = problem
                continue
            }
            if (problem != null) throw problem
            Log.i("AMExport", "${written.get()} frames written by $encoder")
            running.close()
            val looked = drawnLooks?.let { FrameLooks(it.middleUs, it.first, it.middle, more) }?.also(looks)?.let { withContext(Dispatchers.IO) { decodedLooks(result, it) } }
            if (looked != null && (looked.first == false || looked.second == false) && readBack) {
                Log.w("AMExport", "$encoder wrote pictures that do not look like the drawn frames, exporting again with direct reads")
                result.delete()
                readBack = false
                firstEncoder = encoder
                note(txt(R.string.export_note_retry))
                continue
            }
            if (looked != null && (looked.first == false || looked.second == false) && names.isNotEmpty()) {
                Log.w("AMExport", "$encoder wrote pictures that do not look like the drawn frames, trying the next encoder")
                result.delete()
                EncoderTrouble.blame(encoder, s.codec, width, height)
                note(txt(R.string.export_note_retry))
                continue
            }
            if (looked != null && (looked.first == false || looked.second == false)) {
                result.delete()
                throw trouble ?: ExportError(txt(if (looked.first == false) R.string.export_verify_first_look else R.string.export_verify_middle_frame))
            }
            break
        }
        beating(progress, 0.99f) { withContext(Dispatchers.IO) { if (!adoptExport(out, result)) copyInto(result, out) } }
    } finally {
        withContext(NonCancellable + Dispatchers.IO) {
            ExportPriority.leave()
            sink?.close()
            result.delete(); File(result.path + ".part").delete(); log.delete(); pcm?.delete()
            (audio as? java.io.Closeable)?.close()
        }
    }
    progress(1f)
}

internal fun turnsForEncoder(s: ExportSettings, width: Int, height: Int): Boolean = false

internal fun fixedBt601(info: MediaCodecInfo): Boolean = false

private fun noMediaCodec(): Nothing = throw ExportError(txt(R.string.export_error_encoder_busy), UnsupportedOperationException("MediaCodec is not available on this computer"))

internal fun openVideoEncoder(s: ExportSettings, width: Int, height: Int, hot: Boolean, note: (UiText) -> Unit = {}, bitrate: Int? = null): MediaCodec = noMediaCodec()

internal fun drain(codec: MediaCodec, mux: Mux, stop: AtomicBoolean, ptsShift: Long, audioDelay: EncoderDelay? = null, totalUs: Long = Long.MAX_VALUE,
                   trace: Boolean = false, rate: Int = ExportAudio.SAMPLE_RATE, zeroStart: Boolean = false): Unit = noMediaCodec()

internal fun feedAudio(codec: MediaCodec, mix: AudioMix, totalUs: Long, stop: AtomicBoolean, delay: EncoderDelay,
                       rate: Int = ExportAudio.SAMPLE_RATE, channels: Int = ExportAudio.CHANNELS, onFed: (Long) -> Unit = {}): Unit = noMediaCodec()

internal fun toChannels(stereo: ShortArray, channels: Int): ShortArray =
    if (channels != 1) stereo else ShortArray(stereo.size / 2) { ((stereo[2 * it] + stereo[2 * it + 1]) / 2).toShort() }

internal fun createAudioEncoder(a: AudioSettings): MediaCodec = noMediaCodec()

internal fun startEncoder(format: MediaFormat, label: String): MediaCodec = noMediaCodec()

internal fun exportAacForTest(file: File, totalUs: Long): Unit = noMediaCodec()
