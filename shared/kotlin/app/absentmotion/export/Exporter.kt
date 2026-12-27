package app.absentmotion.export

import kotlin.math.roundToInt
import app.absentmotion.R
import app.absentmotion.effects.AddedEffectBundleLimit
import app.absentmotion.effects.AddedEffectStore
import app.absentmotion.i18n.UiText
import app.absentmotion.i18n.txt
import app.absentmotion.platform.Context
import app.absentmotion.platform.Bitmap
import app.absentmotion.platform.Uri
import app.absentmotion.engine.EngineThread
import app.absentmotion.library.CrashLogs
import app.absentmotion.library.ImportLimits
import app.absentmotion.library.Importer
import app.absentmotion.library.MediaAccess
import app.absentmotion.library.modelFolder
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.fontNames
import app.absentmotion.model.mapMediaUris
import app.absentmotion.model.mediaName
import app.absentmotion.model.storedMediaUris
import app.absentmotion.model.writeUtf8
import app.absentmotion.model.xmlBytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.nio.ByteBuffer
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ExportResult(val uris: List<Uri>, val mime: String, val where: String, val verification: Verification? = null)

data class CommunityDetails(val title: String, val description: String = "", val tags: List<String> = emptyList(), val creator: String = "", val thumbMs: Int = 0, val confirmed: Boolean = false,
                            val squareX: Float = 0.5f, val squareY: Float = 0.5f, val squareSize: Float = 1f, val guidelinesConfirmed: Boolean = false, val preset: Boolean = false)

const val CommunityLimitBytes = 20L shl 20

fun communitySizeText(bytes: Long): String =
    if (bytes > CommunityLimitBytes) String.format(java.util.Locale.ROOT, "%.1fMB", kotlin.math.ceil(bytes / 104857.6) / 10) else formatBytes(bytes)

internal fun CommunityDetails.problem(scene: Scene, access: MediaAccess, addedBytes: Long = 0L): UiText? = when {
    title.isBlank() -> txt(R.string.community_need_title)
    !confirmed -> txt(R.string.community_need_confirm)
    !guidelinesConfirmed -> txt(R.string.community_need_guidelines)
    scene.communityBytes(access) + addedBytes > CommunityLimitBytes ->
        txt(R.string.community_too_big, communitySizeText(scene.communityBytes(access) + addedBytes))
    else -> null
}

class Exporter(context: Context, private val engine: EngineThread, private val store: ExportStore, private val access: MediaAccess = MediaAccess.forApp(context), private val bundles: ExportStore? = null, private val stage: ExportStore? = null, private val videos: ExportStore? = null, private val sounds: ExportStore? = null) {
    private val context = context.applicationContext

    suspend fun export(kind: ExportKind, scene: Scene, s: ExportSettings, frame: Int, name: String, note: (UiText) -> Unit = {}, community: CommunityDetails? = null, includeAddedEffects: Boolean = true, progress: (Float) -> Unit): ExportResult {
        val saved = ArrayList<Uri>()
        try {
            CrashLogs.note("export ${kind.name.lowercase()}: ${s.shortSide}p, ${s.fps} fps, ${s.codec} ${s.container}, quality ${s.quality}, bitrate ${s.bitrate}, smoothing ${s.interpolation} ${s.interpolationLevel}, blur ${s.motionBlur}, image ${s.image}")
            return CrashLogs.during("exporting ${kind.name.lowercase()}") { withContext(Dispatchers.Default) {
                when (kind) {
                    ExportKind.Video -> s.fixedFormat(app.absentmotion.platform.platformSdk).let { f ->
                        formatProblem(f, false, app.absentmotion.platform.platformSdk)?.let { throw ExportError(it) }
                        var started = android.os.SystemClock.elapsedRealtime()
                        var paused = 0L
                        var mix: AudioMix? = null
                        var looks: FrameLooks? = null
                        val written = retryingEncoder(note) {
                            started = android.os.SystemClock.elapsedRealtime()
                            paused = 0L
                            progress(0f)
                            mix = ExportAudio.mixFor?.invoke(scene, f.audio.effectiveRate)
                            closingUnlessAbandoned(mix) {
                                if (f.audio.even) (mix as? app.absentmotion.audio.OfflineMix)?.evenLoudness(scene.exportMs * 1000L)
                                direct(saved, name, f.container.ext, f.container.mime, "Movies/$AppFolder", targetFor(kind)) { fd, checkStorage ->
                                    watched { alive ->
                                        cool { thermal ->
                                            exportVideo(engine, if (f.clear) Scene(scene.node.with("bgcolor", "#00000000")) else scene, f, fd, mix, thermal.hot, { thermal.pauseMs().also { paused += it } }, note, { looks = it }, checkStorage = checkStorage) { alive(); progress(it) }
                                        }
                                    }
                                }
                            }
                        }
                        note(txt(R.string.export_note_checking))
                        written.verified(kind, scene, f, mix != null, looks).unreadable(mix, scene).also {
                            val (w, h) = exportSize(scene, f.shortSide, even = true)
                            val ms = android.os.SystemClock.elapsedRealtime() - started - paused
                            ExportTimes(context).record(ExportRecord(f.codec, w, h, f.fps, frameCount(scene, f.fps), ms.coerceAtLeast(1), f.interpolation))
                        }
                    }
                    ExportKind.Audio -> {
                        val mix = ExportAudio.mixFor?.invoke(scene, audioRate(s)) ?: throw ExportError(txt(R.string.export_error_no_sound))
                        closingUnlessAbandoned(mix) {
                            if (s.audio.even) (mix as? app.absentmotion.audio.OfflineMix)?.evenLoudness(scene.exportMs * 1000L)
                            direct(saved, name, s.audioFormat.ext, s.audioFormat.mime, "Music/$AppFolder", targetFor(kind)) { fd, checkStorage ->
                                watched { alive -> exportAudio(s, scene.exportMs * 1000L, mix, fd, checkStorage) { alive(); progress(it) } }
                            }.verified(kind, scene, s, true).unreadable(mix, scene)
                        }
                    }
                    ExportKind.Gif -> {
                        exportSize(scene, s.shortSide, even = false).let { (w, h) -> checkPicture(w, h) }
                        direct(saved, name, "gif", "image/gif", "Pictures/$AppFolder", targetFor(kind)) { fd, checkStorage ->
                            watched { alive -> cool { gif(scene, s, fdStream(fd), it::pauseMs, checkStorage) { p -> alive(); progress(p) } } }
                        }.verified(kind, scene, s, false)
                    }
                    ExportKind.Frame, ExportKind.FrameAs -> {
                        val shape = if (kind == ExportKind.Frame) s.copy(image = ImageKind.Png) else s
                        imageProblem(shape.image, android.os.Build.VERSION.SDK_INT)?.let { throw ExportError(it) }
                        checkPicture(scene.width, scene.height)
                        val pixels = engine.exportSession(scene) { still(scene.frameStart(frame), scene.width, scene.height) } ?: throw ExportError(txt(R.string.export_error_draw_still))
                        save(saved, null, "$name.${shape.image.ext}", shape.image.mime, targetFor(kind)) { encode(pixels, scene.width, scene.height, shape, null, it) }
                        ExportResult(saved, shape.image.mime, store.location("Pictures/$AppFolder")).verified(kind, scene, shape, false)
                    }
                    ExportKind.Xml -> {
                        save(saved, null, "$name.xml", "text/xml") { it.writeUtf8(scene.withoutHome()::writeXml) }
                        ExportResult(saved, "text/xml", store.location("Documents/$AppFolder"))
                    }
                    ExportKind.Package -> {
                        val effects = if (includeAddedEffects) withContext(Dispatchers.IO) {
                            val added = AddedEffectStore(context.filesDir)
                            checkAddedEffectBundleSize(added.bundleBytes(scene))
                            added.bundled(scene)
                        } else emptyMap()
                        val shared = community?.let { communityPart(scene, it, effects.values.sumOf { bytes -> bytes.size.toLong() }) }
                        direct(saved, name, "absproj", "application/octet-stream", "Documents/$AppFolder", targetFor(kind)) { fd, checkStorage ->
                            watched { alive -> pack(scene, fdStream(fd), shared, effects) { checkStorage(); alive(); progress(it) } }
                        }
                    }
                    ExportKind.Sequence -> watched { alive -> sequence(saved, scene, s, name) { alive(); progress(it) } }
                }
            } }
        } catch (t: Throwable) {
            val error = storageFailure(t) { storage(kind, s) }
            withContext(NonCancellable + Dispatchers.IO) { synchronized(saved) { saved.toList() }.forEach { runCatching { targetFor(kind).delete(it) } } }
            throw error ?: plainCodecError(t)
        }
    }

    suspend fun measureBytes(kind: ExportKind, scene: Scene, s: ExportSettings, frame: Int, community: CommunityDetails? = null, includeAddedEffects: Boolean = true): Long = withContext(Dispatchers.Default) {
        when (kind) {
            ExportKind.Xml -> scene.withoutHome().savedNode().xmlBytes()
            ExportKind.Frame, ExportKind.FrameAs -> {
                val shape = if (kind == ExportKind.Frame) s.copy(image = ImageKind.Png) else s
                checkPicture(scene.width, scene.height)
                val pixels = engine.exportSession(scene) { still(scene.frameStart(frame), scene.width, scene.height) } ?: error("Cannot draw the frame")
                ByteCounter().also { encode(pixels, scene.width, scene.height, shape, null, it) }.bytes
            }
            ExportKind.Audio -> measureAudioBytes(s, scene.exportMs * 1000L, { ExportAudio.mixFor?.invoke(scene, audioRate(s)) }, context.cacheDir)
            ExportKind.Package -> withContext(Dispatchers.IO) {
                val effects = if (includeAddedEffects) AddedEffectStore(context.filesDir).bundled(scene) else emptyMap()
                val shared = community?.let { communityPart(scene, it, effects.values.sumOf { bytes -> bytes.size.toLong() }) }
                var media = 0L
                ByteCounter().also { counter ->
                    writeProjectPackage(scene, counter, access, { uri -> streamLength(uri)?.let { media += it; java.io.ByteArrayInputStream(ByteArray(0)) } }, shared, effects) {}
                }.bytes + media
            }
            else -> error("${kind.name} is measured elsewhere")
        }
    }

    private fun streamLength(uri: String): Long? =
        runCatching { context.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r")?.use { it.length } }.getOrNull()?.takeIf { it >= 0 }

    private fun targetFor(kind: ExportKind): ExportStore = when (kind) {
        ExportKind.Package -> bundles ?: store
        ExportKind.Video, ExportKind.Gif -> stage ?: videos ?: store
        ExportKind.Audio -> sounds ?: store
        ExportKind.Frame, ExportKind.FrameAs -> stage ?: store
        else -> store
    }

    fun storage(kind: ExportKind, settings: ExportSettings): ExportSpace =
        targetFor(kind).storage(kind.outputMime(settings))

    private fun plainCodecError(t: Throwable): Throwable {
        if (t is ExportError || t is kotlinx.coroutines.CancellationException) return t
        if (generateSequence(t) { it.cause }.take(16).none(::codecFailed)) return t
        android.util.Log.w("AMExport", "a media codec failed", t)
        return ExportError(txt(R.string.export_error_codec_busy), t)
    }

    private suspend fun save(saved: MutableList<Uri>, folder: String?, name: String, mime: String, target: ExportStore = store, write: (java.io.OutputStream) -> Unit) =
        withContext(Dispatchers.IO) { saved.add(target.save(folder, name, mime, write)) }

    private suspend fun checkPicture(width: Int, height: Int) {
        val side = engine.maxPictureSize()
        exportCheck(width <= side && height <= side && stillFits(width, height)) { txt(R.string.export_error_too_large, "${width}x$height") }
    }

    private suspend fun direct(saved: MutableList<Uri>, name: String, ext: String, mime: String, where: String, target: ExportStore, make: suspend (java.io.FileDescriptor, () -> Unit) -> Unit): ExportResult {
        val (file, used) = withContext(NonCancellable + Dispatchers.IO) {
            savedIn(target, store) { destination ->
                try {
                    destination.open(null, "$name.$ext", mime)
                } catch (e: Exception) {
                    throw storageFailure(e) { destination.storage(mime) } ?: e
                }
            }
        }
        try {
            currentCoroutineContext().ensureActive()
            make(file.fd) { used.storage(mime).requireStorage() }
            withContext(Dispatchers.IO) { saved.add(file.publish()) }
        } catch (t: Throwable) {
            val error = storageFailure(t) { used.storage(mime) }
            if (!abandoned(t) || app.absentmotion.platform.PlatformFeatures.desktopAi) withContext(NonCancellable + Dispatchers.IO) { file.discard() }
            throw error ?: t
        }
        return ExportResult(saved, mime, used.location(where))
    }

    private suspend fun ExportResult.verified(kind: ExportKind, scene: Scene, s: ExportSettings, hasAudio: Boolean, looks: FrameLooks? = null): ExportResult {
        val check = expectationFor(kind, scene, s, hasAudio, looks)?.let { verifyExport(context, uris.first(), it) }
            ?: pictureExpectationFor(kind, scene, s)?.let { verifyPicture(context, uris.first(), it) }
        return if (check == null) this else ExportResult(uris, mime, where, check)
    }

    private fun ExportResult.unreadable(mix: AudioMix?, scene: Scene): ExportResult {
        val names = (mix as? app.absentmotion.audio.OfflineMix)?.unreadable?.toList().orEmpty().map { scene.mediaName(it) }
        if (names.isEmpty()) return this
        val checked = verification ?: Verification(emptyList(), 0, null, null, 0)
        return ExportResult(uris, mime, where, checked.copy(problems = checked.problems + txt(R.string.export_sound_unreadable, names.joinToString(", "))))
    }

    private suspend fun <T> cool(block: suspend (ThermalMonitor) -> T): T {
        val thermal = ThermalMonitor.of(context)
        thermal.start()
        try {
            android.util.Log.i("AMExport", "thermal ${thermal.refresh()} pause=${thermal.pauseMs()}")
            return block(thermal)
        } finally {
            thermal.stop()
        }
    }

    private suspend fun gif(scene: Scene, s: ExportSettings, out: OutputStream, pauseMs: () -> Long, checkStorage: () -> Unit, progress: (Float) -> Unit) {
        val (width, height) = exportSize(scene, s.shortSide, even = false)
        val frames = frameCount(scene, s.fps)
        val kept = gifFrameCount(frames, s.fps)
        val lanes = workLanes(width.toLong() * height * 6)
        val coders = java.util.concurrent.ConcurrentLinkedQueue<GifFrameCoder>()
        engine.exportSession(scene, s.smoothing, s.fps) {
            out.buffered().use { stream ->
                val writer = GifWriter(stream, width, height)
                coroutineScope {
                    val coding = ArrayDeque<Deferred<ByteArray>>()
                    var written = 0
                    for (k in 0 until frames) {
                        currentCoroutineContext().ensureActive()
                        val endTimeMs = gifEndMs(k, s.fps)
                        if (written > 0 && !writer.due(endTimeMs)) continue
                        val pixels = still(frameTimeMs(scene, s.fps, k), width, height) ?: throw ExportError(txt(R.string.export_error_draw_frame, k.toString()))
                        val delay = writer.delay(endTimeMs)
                        coding += async(Dispatchers.Default) {
                            val coder = coders.poll() ?: GifFrameCoder(width, height)
                            try { coder.encode(ImageEncode.flatten(pixels, s.background, pixels), delay) } finally { coders.offer(coder) }
                        }
                        written++
                        while (coding.size >= lanes) writer.write(coding.removeFirst().await())
                        progress((written - coding.size).toFloat() / kept)
                        if ((written - 1) % 30 == 0) checkStorage()
                        pauseMs().takeIf { it > 0 }?.let { kotlinx.coroutines.delay(it) }
                    }
                    while (coding.isNotEmpty()) {
                        writer.write(coding.removeFirst().await())
                        progress((written - coding.size).toFloat() / kept)
                    }
                }
                writer.finish()
            }
        }
    }

    private suspend fun sequence(saved: MutableList<Uri>, scene: Scene, s: ExportSettings, name: String, progress: (Float) -> Unit): ExportResult {
        val (width, height) = exportSize(scene, s.shortSide, even = false)
        val frames = frameCount(scene, s.fps)
        imageProblem(s.image, android.os.Build.VERSION.SDK_INT)?.let { throw ExportError(it) }
        checkPicture(width, height)
        val folder = withContext(Dispatchers.IO) { store.sequenceFolder(name, s.image.mime) }
        val lanes = workLanes(width.toLong() * height * 8)
        val bitmaps = java.util.concurrent.ConcurrentLinkedQueue<Bitmap>()
        val uris = arrayOfNulls<Uri>(frames)
        try {
            engine.exportSession(scene, s.smoothing, s.fps) {
                coroutineScope {
                    val saving = ArrayDeque<Deferred<Unit>>()
                    for (k in 0 until frames) {
                        currentCoroutineContext().ensureActive()
                        val pixels = still(frameTimeMs(scene, s.fps, k), width, height) ?: throw ExportError(txt(R.string.export_error_draw_frame, k.toString()))
                        saving += async(Dispatchers.IO) {
                            val bitmap = if (app.absentmotion.platform.PlatformFeatures.desktopAi) null else bitmaps.poll() ?: app.absentmotion.platform.makeBitmap(width, height)
                            try {
                                val uri = store.save(folder, sequenceFrameName(k, s.image.ext), s.image.mime) { encode(pixels, width, height, s, bitmap, it) }
                                uris[k] = uri
                                synchronized(saved) { saved += uri }
                            } finally {
                                bitmap?.let(bitmaps::offer)
                            }
                        }
                        while (saving.size >= lanes) saving.removeFirst().await()
                        progress((k + 1f - saving.size) / frames)
                        if (k % 30 == 0) store.storage(s.image.mime).requireStorage()
                    }
                    while (saving.isNotEmpty()) {
                        saving.removeFirst().await()
                        progress((frames - saving.size).toFloat() / frames)
                    }
                }
            }
        } finally {
            generateSequence { bitmaps.poll() }.forEach { app.absentmotion.platform.recycleBitmap(it) }
        }
        synchronized(saved) { saved.clear(); saved.addAll(uris.filterNotNull()) }
        return ExportResult(saved, s.image.mime, store.location("Pictures/$AppFolder/$folder"))
    }

    private suspend fun communityPart(scene: Scene, details: CommunityDetails, addedBytes: Long): CommunityPart {
        val bytes = scene.communityBytes(access) + addedBytes
        if (bytes > CommunityLimitBytes) throw ExportError(txt(R.string.community_too_big, communitySizeText(bytes)))
        val info = communityInfo(scene, details, app.absentmotion.ui.home.Updates.installed(context))
        if (details.preset) return CommunityPart(info, null)
        val square = details.square(scene.width, scene.height)
        val scale = minOf(CommunityThumbSide / square.side, CommunityRenderLimit / maxOf(scene.width, scene.height, 1).toFloat())
        val width = (scene.width * scale).roundToInt().coerceAtLeast(1)
        val height = (scene.height * scale).roundToInt().coerceAtLeast(1)
        val time = details.thumbMs.coerceIn(0, (scene.totalTime - 1).coerceAtLeast(0))
        val pixels = engine.exportSession(scene) { still(time, width, height) } ?: throw ExportError(txt(R.string.export_error_draw_still))
        val (cropped, side) = cropSquare(pixels, width, height, ThumbSquare(square.left * scale, square.top * scale, square.side * scale))
        val picture = java.io.ByteArrayOutputStream().also {
            app.absentmotion.platform.encodeRgba(cropped, side, side, ExportSettings(shortSide = side, fps = scene.fps, image = ImageKind.Webp, imageQuality = 85), null, it)
        }.toByteArray()
        return CommunityPart(info.put("thumbnail", CommunityThumbnail).put("thumbnailMs", time), picture)
    }

    private suspend fun pack(scene: Scene, out: OutputStream, community: CommunityPart?, effects: Map<String, ByteArray>, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        writeProjectPackage(scene, out, access, { uri -> runCatching { context.contentResolver.openInputStream(Uri.parse(uri)) }.getOrNull() }, community, effects, progress = progress)
    }

    private fun encode(pixels: ByteArray, width: Int, height: Int, settings: ExportSettings, reuse: Bitmap?, out: OutputStream) {
        val buffered = out.buffered(1 shl 16)
        app.absentmotion.platform.encodeRgba(pixels, width, height, settings, reuse, buffered)
        buffered.flush()
    }
}

internal const val StallMs = 60_000L
private const val CommunityThumbSide = 640f
private const val CommunityRenderLimit = 3072f
private const val StallGraceMs = 5_000L

internal class ExportStalled(val abandoned: Boolean = false) : Exception()

internal fun abandoned(t: Throwable): Boolean = generateSequence(t) { it.cause }.take(16).any { c -> (sequenceOf(c) + c.suppressed).any { it is ExportStalled && it.abandoned } }

internal inline fun <T> closingUnlessAbandoned(resource: Any?, block: () -> T): T {
    var keep = false
    try {
        return block()
    } catch (t: Throwable) {
        keep = abandoned(t)
        throw t
    } finally {
        if (!keep) (resource as? java.io.Closeable)?.close()
    }
}

internal fun workLanes(bytesEach: Long, cores: Int = Runtime.getRuntime().availableProcessors(), memory: Long = Runtime.getRuntime().maxMemory()): Int =
    minOf(cores - 1L, minOf(memory / 4, 96L shl 20) / bytesEach.coerceAtLeast(1)).toInt().coerceIn(1, 8)

internal suspend fun <T> retryingEncoder(note: (UiText) -> Unit, attempt: suspend () -> T): T = try {
    attempt()
} catch (t: Throwable) {
    if (!encoderTrouble(t)) throw t
    val blamed = EncoderTrouble.last
    EncoderTrouble.blameLast()
    runCatching { android.util.Log.w("AMExport", "the encoder failed, trying once more with another one", t) }
    note(txt(R.string.export_note_retry))
    EncoderTrouble.copying = true
    try {
        attempt()
    } catch (again: Throwable) {
        if (again is kotlinx.coroutines.CancellationException) throw again
        blamed?.let { EncoderTrouble.bad -= it }
        t.addSuppressed(again)
        throw t
    } finally {
        EncoderTrouble.copying = false
    }
}

internal fun encoderTrouble(t: Throwable): Boolean =
    generateSequence(t) { it.cause }.take(16).any { it is ExportStalled && !it.abandoned || codecFailed(it) }

internal fun codecFailed(t: Throwable): Boolean = t is android.media.MediaCodec.CodecException ||
    t.javaClass == IllegalStateException::class.java && t.stackTrace.firstOrNull()?.className == "android.media.MediaCodec"

internal suspend fun <T> watched(stallMs: Long = StallMs * app.absentmotion.platform.exportPatience(), block: suspend (alive: () -> Unit) -> T): T {
    val last = java.util.concurrent.atomic.AtomicLong(System.nanoTime() + 2 * stallMs * 1_000_000L)
    val alive: () -> Unit = { last.accumulateAndGet(System.nanoTime()) { a, b -> maxOf(a, b) } }
    val work = CoroutineScope(Dispatchers.Default).async { block(alive) }
    var worked = app.absentmotion.platform.exportWork()
    var wasPaused = false
    try {
        while (!work.isCompleted) {
            val wait = minOf(1_000L, stallMs)
            val before = System.nanoTime()
            withTimeoutOrNull(wait) { work.join() }
            if (System.nanoTime() - before > wait * 5_000_000L) alive()
            app.absentmotion.platform.exportWork().let { if (it != worked) { worked = it; alive() } }
            val paused = app.absentmotion.platform.exportGpuPaused()
            if (paused || wasPaused) alive()
            wasPaused = paused
            if (!work.isCompleted && System.nanoTime() - last.get() > stallMs * 1_000_000L) {
                work.cancel()
                val ended = withTimeoutOrNull(StallGraceMs) { work.join() } != null
                throw ExportError(txt(if (app.absentmotion.platform.PlatformFeatures.desktop) R.string.export_error_stalled_computer else R.string.export_error_stalled, (stallMs / 1000).toString()), ExportStalled(abandoned = !ended))
            }
        }
        return work.await()
    } catch (e: kotlinx.coroutines.CancellationException) {
        work.cancel()
        if (withContext(NonCancellable) { withTimeoutOrNull(StallGraceMs) { work.join() } } == null) e.addSuppressed(ExportStalled(abandoned = true))
        throw e
    } finally {
        work.cancel()
    }
}

internal fun Scene.withoutHome(): Scene {
    val home = System.getProperty("user.home")?.takeIf { app.absentmotion.platform.PlatformFeatures.desktop && it.length > 1 } ?: return this
    val own = Uri.fromFile(File(home)).toString().removePrefix("file://").trimEnd('/') + "/"
    return Scene(node.mapMediaUris { it.replace(own, "/~/", ignoreCase = true) })
}

internal fun Scene.communityBytes(access: MediaAccess): Long = packageBytes() + packedFonts(access).sumOf { it.length() } + savedNode().xmlBytes() + (128L shl 10)

private fun Scene.packedFonts(access: MediaAccess): Set<File> = fontNames().mapNotNull { access.importedFont(it) }.toSet()

internal fun Scene.packageBytes(): Long = node.storedMediaUris().sumOf { uri ->
    modelFolder(uri)?.listFiles { f -> f.isFile }?.sumOf { it.length() }
        ?: media(uri)?.size?.takeIf { it > 0 }
        ?: runCatching { File(URI(uri)).length() }.getOrDefault(0L)
}

private const val PACKAGE_MARGIN = 64L shl 20

internal class CommunityPart(val info: JSONObject, val thumbnail: ByteArray?)

internal fun communityInfo(scene: Scene, details: CommunityDetails, madeWith: String): JSONObject =
    JSONObject().put("title", details.title.trim()).put("description", details.description.trim())
        .put("tags", JSONArray(details.tags)).put("creator", details.creator.trim()).put("madeWith", madeWith)
        .put("width", scene.width).put("height", scene.height).put("fps", scene.fps).put("lengthMs", scene.totalTime)
        .put("effects", JSONArray(scene.node.effectIds().sorted())).put("licence", "CC BY 4.0")
        .apply { if (details.preset) put("kind", "preset") }

internal const val CommunityThumbnail = "community/thumb.webp"

private fun app.absentmotion.model.XmlNode.effectIds(): Set<String> {
    val out = HashSet<String>()
    val stack = ArrayDeque<app.absentmotion.model.XmlNode>()
    stack.addLast(this)
    while (stack.isNotEmpty()) {
        val node = stack.removeLast()
        if (node.name == "effect") node["id"]?.let(out::add)
        for (child in node.children) stack.addLast(child)
    }
    return out
}

internal suspend fun writeProjectPackage(scene: Scene, xml: String, out: OutputStream, access: MediaAccess, open: (String) -> InputStream?, progress: (Float) -> Unit) =
    writeProjectPackage(scene, xml, out, access, open, null, effects = emptyMap(), progress = progress)

internal suspend fun writeProjectPackage(
    scene: Scene, xml: String, out: OutputStream, access: MediaAccess, open: (String) -> InputStream?, community: CommunityPart?, effects: Map<String, ByteArray> = emptyMap(), progress: (Float) -> Unit,
) = writeProjectPackage(scene, out, access, open, community, effects, xml, progress)

internal suspend fun writeProjectPackage(
    scene: Scene, out: OutputStream, access: MediaAccess, open: (String) -> InputStream?, community: CommunityPart?, effects: Map<String, ByteArray> = emptyMap(), original: String? = null, progress: (Float) -> Unit,
) {
    val allowed = ImportLimits().unpacked - PACKAGE_MARGIN
    val effectBytes = effects.values.sumOf { it.size.toLong() }
    val fontBytes = scene.packedFonts(access).sumOf { it.length() }
    checkAddedEffectBundleSize(effectBytes)
    if (scene.packageBytes() + fontBytes + effectBytes > allowed) throw ExportError(txt(R.string.export_package_too_large, (allowed shr 20).toString()))
    val uris = scene.node.storedMediaUris().toList()
    val limit = ImportLimits().entries
    val entries = 2 + effects.size + scene.packedFonts(access).size +
        uris.sumOf { uri -> if (access.allows(uri)) modelFolder(uri)?.listFiles { f -> f.isFile }?.size ?: 1 else 0 }
    if (entries > limit) throw ExportError(txt(R.string.library_err_too_many_files, limit.toString()))
    val manifest = JSONObject().put("format", "absentmotion-package").put("version", 1)
        .put("title", scene.title).put("project", "project.xml")
    val media = JSONArray()
    val shared = uris.withIndex().associate { (i, uri) ->
        val folder = if (access.allows(uri)) modelFolder(uri) else null
        uri to when {
            folder != null -> "amproj:media/${i + 1}_model/${File(URI(uri)).canonicalFile.name}"
            access.allows(uri) -> "amproj:media/${i + 1}_${safeName(scene.mediaName(uri))}"
            uri.startsWith("file:", ignoreCase = true) -> scene.mediaName(uri)
            else -> uri
        }
    }
    val unchanged = shared.all { (old, new) -> old == new }
    val portable = if (unchanged) scene.savedNode() else Scene(scene.node.mapMediaUris {
        shared[it] ?: if (it.startsWith("file:", ignoreCase = true)) scene.mediaName(it) else it
    }).savedNode()
    val writeXml = { out: java.io.Writer ->
        if (unchanged && original != null) {
            for (offset in original.indices step 8192) out.write(original, offset, minOf(8192, original.length - offset))
        } else portable.writeXml(out)
    }
    val byteCount = app.absentmotion.model.XmlByteCount().also { it.writeUtf8(writeXml) }.bytes
    if (byteCount > Importer.OwnXml || scene.node.nodeCount() > XmlNode.PROJECT_NODES) throw ExportError(txt(R.string.library_err_project_too_large, (Importer.OwnXml shr 20).toString()))
    var remaining = allowed - byteCount - effectBytes - fontBytes
    ZipOutputStream(out.buffered()).use { zip ->
        zip.setLevel(0)
        zip.putNextEntry(ZipEntry("project.xml"))
        zip.writeUtf8(writeXml)
        zip.closeEntry()
        uris.forEachIndexed { i, uri ->
            currentCoroutineContext().ensureActive()
            val file = scene.mediaName(uri)
            val folder = if (access.allows(uri)) modelFolder(uri) else null
            val record = JSONObject().put("uri", shared.getValue(uri)).put("file", file)
            fun step(fraction: Float) = progress((i + fraction.coerceIn(0f, 1f)) / uris.size * 0.95f)
            if (folder != null) {
                val main = File(URI(uri)).canonicalFile
                val parts = folder.listFiles { f -> f.isFile }.orEmpty().sortedBy { it.name }
                val total = parts.sumOf { it.length() }.coerceAtLeast(1)
                var copied = 0L
                for (part in parts) {
                    zip.putNextEntry(ZipEntry("media/${i + 1}_model/${part.name}"))
                    val next = part.inputStream().use { it.copyChunks(zip, copied, remaining, allowed) { done -> step(done.toFloat() / total) } }
                    remaining -= next - copied
                    copied = next
                    zip.closeEntry()
                }
                record.put("entry", "media/${i + 1}_model/${main.name}")
                    .put("companions", JSONArray(parts.filter { it != main }.map { "media/${i + 1}_model/${it.name}" }))
            } else {
                val entry = "media/${i + 1}_${safeName(file)}"
                val input = if (access.allows(uri)) open(uri) else null
                if (input != null) {
                    zip.putNextEntry(ZipEntry(entry))
                    val total = scene.media(uri)?.size?.takeIf { it > 0 }
                    val written = input.use { it.copyChunks(zip, 0, remaining, allowed) { done -> step(if (total == null) 0f else done.toFloat() / total) } }
                    remaining -= written
                    zip.closeEntry()
                    record.put("entry", entry)
                }
            }
            media.put(record)
            progress((i + 1f) / uris.size * 0.95f)
        }
        val fonts = JSONArray()
        val packed = HashMap<File, String>()
        for (font in scene.fontNames()) {
            val file = access.importedFont(font) ?: continue
            val entry = packed.getOrPut(file) {
                "fonts/${packed.size + 1}_${safeName(file.name)}".also { entry ->
                    zip.putNextEntry(ZipEntry(entry)); file.inputStream().use { it.copyTo(zip) }; zip.closeEntry()
                }
            }
            fonts.put(JSONObject().put("font", font).put("entry", entry))
        }
        for ((entry, bytes) in effects) {
            currentCoroutineContext().ensureActive()
            zip.putNextEntry(ZipEntry(entry))
            zip.write(bytes)
            zip.closeEntry()
        }
        if (community != null) {
            community.thumbnail?.let { zip.putNextEntry(ZipEntry(CommunityThumbnail)); zip.write(it); zip.closeEntry() }
            manifest.put("community", community.info)
        }
        zip.putNextEntry(ZipEntry("manifest.json")); zip.write(manifest.put("media", media).put("fonts", fonts).toString(1).toByteArray()); zip.closeEntry()
    }
    progress(1f)
}

private fun checkAddedEffectBundleSize(bytes: Long) {
    if (bytes > AddedEffectBundleLimit) {
        throw ExportError(txt(R.string.export_package_too_large, (AddedEffectBundleLimit shr 20).toString()))
    }
}

private suspend fun InputStream.copyChunks(out: OutputStream, start: Long, limit: Long, allowed: Long, copied: (Long) -> Unit): Long {
    val buffer = ByteArray(1 shl 20)
    var done = start
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = read(buffer)
        if (count < 0) return done
        if (done - start + count > limit) throw ExportError(txt(R.string.export_package_too_large, (allowed shr 20).toString()))
        out.write(buffer, 0, count)
        done += count
        copied(done)
    }
}
