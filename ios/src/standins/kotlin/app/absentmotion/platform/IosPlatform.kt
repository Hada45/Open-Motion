package app.absentmotion.platform

import app.absentmotion.ios.fromSwift
import app.absentmotion.R
import platform.Foundation.writeToFile
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import java.io.ByteArrayOutputStream
import java.io.InputStream

typealias Context = android.content.Context
typealias Uri = android.net.Uri
typealias Bitmap = android.graphics.Bitmap
typealias BitmapFactory = android.graphics.BitmapFactory
typealias Color = android.graphics.Color
typealias Matrix = android.graphics.Matrix
typealias Log = android.util.Log
typealias LruCache<K, V> = android.util.LruCache<K, V>
typealias SystemClock = android.os.SystemClock
typealias ContentResolver = android.content.ContentResolver
typealias Toast = android.widget.Toast

object ViewConfiguration {
    fun get(context: Context) = this
    val scaledTouchSlop = 8
    val scaledDoubleTapSlop = 50
    fun getLongPressTimeout() = 500
    fun getDoubleTapTimeout() = 300
    fun getTapTimeout() = 100
}

fun Bitmap.asImageBitmap(): ImageBitmap = ImageBitmap(this)

private val astralReference = Regex("&#(?:[xX]([0-9A-Fa-f]{1,8})|([0-9]{1,8}));")

fun decodeAstralReferences(xml: String): String {
    if (!xml.contains("&#")) return xml
    return astralReference.replace(xml) { m ->
        val code = m.groupValues[1].takeIf { it.isNotEmpty() }?.toIntOrNull(16) ?: m.groupValues[2].toIntOrNull()
        if (code != null && code in 0x10000..0x10FFFF) Character.toChars(code).concatToString() else m.value
    }
}

fun xmlParser(): org.xmlpull.v1.XmlPullParser = org.xmlpull.v1.SimpleXmlParser().apply {
    runCatching { setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_NAMESPACES, true) }
    runCatching { setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_DOCDECL, false) }
}

fun versionName(context: Context): String = app.absentmotion.ios.IosInfo.version

@Throws(Exception::class)
suspend fun slotPicture(context: Context, uri: String, video: Boolean): ImageBitmap? =
    fromSwift(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            val parsed = Uri.parse(uri)
            val file = parsed.toFile()
            if (video) {
                val retriever = android.media.MediaMetadataRetriever()
                try {
                    if (file != null) retriever.setDataSource(file.path) else retriever.setDataSource(context, parsed)
                    retriever.getScaledFrameAtTime(0, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 288, 288)?.asImageBitmap()
                } finally {
                    retriever.release()
                }
            } else {
                sampledBitmap(288) { context.contentResolver.openInputStream(parsed) }?.asImageBitmap()
            }
        }.getOrNull()
    }

@kotlin.native.ObjCName("JavaActivityResultContracts") object ActivityResultContracts {
    fun OpenDocument() = androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    fun OpenMultipleDocuments() = androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()
}

fun android.media.MediaFormat.intOr(key: String, default: Int): Int = if (containsKey(key)) getInteger(key) else default
fun android.media.MediaFormat.numberOf(key: String): Number? = getNumber(key)
val android.media.MediaCodecInfo.hardware: Boolean get() = false
val android.media.MediaCodecInfo.alias: Boolean get() = false
val android.content.pm.PackageInfo.versionCodeLong: Long get() = versionCode.toLong()
fun android.media.MediaMetadataRetriever.scaledFrame(timeUs: Long, option: Int, width: Int, height: Int): Bitmap? = getScaledFrameAtTime(timeUs, option, width, height)

fun android.media.MediaMetadataRetriever.tileFrame(timeUs: Long, nearUs: Long, width: Int, height: Int, keys: app.absentmotion.media.KeyTimes): Bitmap? = tileAt(timeUs, nearUs, width, height)
fun webpFormat(lossless: Boolean) = if (lossless) android.graphics.Bitmap.CompressFormat.WEBP_LOSSLESS else android.graphics.Bitmap.CompressFormat.WEBP_LOSSY

class MediaPicker(private val launchBlock: () -> Unit) { fun launch() = launchBlock() }

class DocumentPicker(private val launchBlock: () -> Unit) { fun launch() = launchBlock() }

fun makeBitmap(width: Int, height: Int): Bitmap = Bitmap.createBitmap(width, height)
fun recycleBitmap(bitmap: Bitmap) = bitmap.recycle()
fun exportPatience(): Int = 1
fun exportWork(): Long = runCatching { app.absentmotion.pc.engine.DesktopNative.worked() }.getOrDefault(0L)

fun encodeRgba(pixels: ByteArray, width: Int, height: Int, settings: app.absentmotion.export.ExportSettings, reuse: Bitmap?, out: java.io.OutputStream) {
    val kind = settings.image
    val source = if (kind.alpha) pixels else app.absentmotion.export.ImageEncode.flatten(pixels, settings.background, pixels)
    if (kind == app.absentmotion.export.ImageKind.Bmp) return app.absentmotion.export.ImageEncode.bmp(source, width, height, out)
    val webp = kind == app.absentmotion.export.ImageKind.Webp || kind == app.absentmotion.export.ImageKind.WebpLossless
    val data = if (webp) app.absentmotion.pc.engine.DesktopNative.encodeWebp(source, width, height, if (kind.lossy) settings.imageQuality else 100, !kind.lossy) else ByteArrayOutputStream().use { bytes ->
        val bitmap = Bitmap.createBitmap(width, height)
        bitmap.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(source))
        val format = if (kind == app.absentmotion.export.ImageKind.Jpeg) android.graphics.Bitmap.CompressFormat.JPEG else android.graphics.Bitmap.CompressFormat.PNG
        if (bitmap.compress(format, if (kind.lossy) settings.imageQuality else 100, bytes)) bytes.toByteArray() else null
    }
    app.absentmotion.export.exportCheck(data != null) {
        app.absentmotion.i18n.txt(app.absentmotion.R.string.export_error_encode_image, app.absentmotion.i18n.txt(kind.label))
    }
    out.write(data!!)
}

const val MAX_SHARED_PICTURES = 500

fun shareExport(context: Context, result: app.absentmotion.export.ExportResult) = app.absentmotion.ios.IosExports.share(result)

fun stagedExportDir(context: Context): java.io.File? = null

fun stagedExportUri(context: Context, file: java.io.File): Uri = Uri.fromFile(file)

fun effectsMessageOnHome() = false

fun exportScope(own: kotlinx.coroutines.CoroutineScope): kotlinx.coroutines.CoroutineScope = own.also { app.absentmotion.ios.IosHost.native?.exportStarted() }

fun exportEngine(engine: app.absentmotion.engine.EngineThread): app.absentmotion.engine.EngineThread = engine

fun exportDone(result: app.absentmotion.export.ExportResult) = app.absentmotion.ios.IosExports.toPhotos(result)

fun exportGpuPaused(): Boolean = app.absentmotion.ios.IosHost.native?.exportGpuPaused() == true

const val platformSdk: Int = Int.MAX_VALUE

object PlatformFeatures {
    const val stillLayers = false
    const val proxies = true
    const val autoProxies = false
    const val fileMedia = true
    const val desktop = false
    const val desktopAi = true
    const val ai = true
    val aiFaces = true
    val dragPastEdge = false
    const val timelineSideButtons = false
    const val camera = true
    const val tools = true
    const val physics = true
    const val userFiles = true
    const val linkFolders = true
    const val deviceSend = true
    val ffamp: Boolean = false
    const val opticalFlow = false
    const val exportFolders = true
    const val graphicsChoice = false
}

fun textFieldFocused(): Boolean = false

fun weakComputer(): Boolean = false

fun systemDark(context: Context): Boolean = app.absentmotion.ios.IosOs.systemDark()

fun dragPastEdgeNow(horizontal: Boolean = true, vertical: Boolean = true) = Unit

fun linkFolderLabel(): String = app.absentmotion.i18n.AppText.get(R.string.desk_link_folder)

fun libraryFolderName(uri: android.net.Uri): String? = app.absentmotion.ios.IosFolders.folderOf(uri)?.let { java.io.File(it).name }

fun removeFromLibrary(uri: android.net.Uri, unlinkFolder: Boolean) { if (unlinkFolder) app.absentmotion.ios.IosFolders.folderOf(uri)?.let(app.absentmotion.ios.IosFolders::unlink) }

fun linkMediaFolder() = app.absentmotion.ios.IosFolders.link()

fun libraryFilePath(uri: android.net.Uri): String = uri.toFile()?.path.orEmpty()

fun libraryFolders(): List<String> = app.absentmotion.ios.IosFolders.folders()

fun pinnedLibraryFolders(): Set<String> = emptySet()

fun pinLibraryFolder(path: String, pin: Boolean) = Unit

fun unlinkLibraryFolder(path: String) = app.absentmotion.ios.IosFolders.unlink(path)

fun revealLibraryFolder(path: String) {}

fun revealFolderLabel(): String = app.absentmotion.ios.IosOs.revealLabel

const val CAPTION_MODEL_NAME = "ggml-small-q8_0.bin"
const val CAPTION_MODEL_BYTES = 264_464_607L
fun loadCaptionLibrary() {}
fun captionCpuLevel(cpuinfo: String): Int = 0

fun touchPressure(pressure: Float): Float = if (pressure.isNaN() || pressure <= 0f) 1f else pressure.coerceIn(0f, 1f)

fun readPreviewPixel(surface: Any?, x: Float, y: Float, complete: (Int?) -> Unit) {
    val engine = surface as? app.absentmotion.engine.EngineThread
    engine?.readPixel(x, y, complete) ?: complete(null)
}

fun backupSaved(uri: Uri, name: String) = app.absentmotion.i18n.txt(app.absentmotion.R.string.backup_saved_in_app, "AbsentMotion/Exports/$name")

fun captionDownloadDescription(context: Context, name: String, bytes: Long) =
    context.getString(app.absentmotion.R.string.platform_caption_download, name, app.absentmotion.export.formatBytes(bytes))

class Speech(private val context: Context) {
    val noVoices: Int get() = app.absentmotion.R.string.voice_none_offline
    private val native get() = app.absentmotion.ios.IosHost.native
    suspend fun voices(): List<app.absentmotion.ui.editor.SpeechVoice> = native?.speechVoices().orEmpty().mapNotNull { row ->
        row.split('\t').takeIf { it.size >= 3 }?.let { app.absentmotion.ui.editor.SpeechVoice(it[0], it[1], it[2]) }
    }
    fun preview(text: String, voice: app.absentmotion.ui.editor.SpeechVoice, rate: Float, pitch: Float) { native?.speak(text, voice.id, rate, pitch) }
    suspend fun toFile(text: String, voice: app.absentmotion.ui.editor.SpeechVoice, rate: Float, pitch: Float): Uri {
        val file = app.absentmotion.ai.aiFile(context, "wav")
        val done = kotlinx.coroutines.CompletableDeferred<Boolean>()
        native?.speechToFile(text, voice.id, rate, pitch, file.path) { ok -> done.complete(ok) } ?: done.complete(false)
        if (!done.await() || !file.isFile || file.length() == 0L) throw java.io.IOException("Text to Speech made no sound")
        return Uri.fromFile(file)
    }
    fun close() { native?.stopSpeaking() }
    companion object { val MAX_CHARS = 4000 }
}

fun InputStream.readAtMost(limit: Int): ByteArray {
    val out = ByteArrayOutputStream(minOf(limit, 8192))
    val buffer = ByteArray(8192)
    while (out.size() < limit) {
        val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}

fun InputStream.readInto(target: ByteArray, offset: Int, length: Int): Int {
    var done = 0
    while (done < length) {
        val n = read(target, offset + done, length - done)
        if (n < 0) break
        done += n
    }
    return done
}

fun InputStream.drain() {
    val buffer = ByteArray(8192)
    while (true) if (read(buffer) < 0) return
}

fun fitBitmap(full: Bitmap, width: Int, height: Int): Bitmap {
    val scale = minOf(width.toFloat() / full.width, height.toFloat() / full.height)
    if (scale >= 1f) return full
    return Bitmap.createScaledBitmap(full, maxOf(1, Math.round(full.width * scale)), maxOf(1, Math.round(full.height * scale)), true)
}

fun sampledBitmap(maxSide: Int, open: () -> InputStream?): Bitmap? {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / maxSide) }
    return open()?.use { BitmapFactory.decodeStream(it, null, options) }
}

@Composable
fun rememberStorageAccess(): StorageAccess = androidx.compose.runtime.remember { StorageAccess() }

class StorageAccess {
    fun ready(retry: () -> Unit): Boolean = true
    fun answered(allowed: Boolean) {}
}

fun deviceSounds(context: Context): List<app.absentmotion.audio.DeviceAudio> = app.absentmotion.ios.IosFolders.listSounds()

fun readSoundCover(context: Context, source: app.absentmotion.audio.SoundCoverSource, size: Int): Bitmap? =
    Uri.parse(source.uri).toFile()?.let { app.absentmotion.media.FfampEngine.cover(it, size) }?.let { Bitmap(it) }

fun revealDeskFile(uri: android.net.Uri) {}

fun loadNoiseLibrary() {}

suspend fun desktopReverse(context: android.content.Context, layer: app.absentmotion.model.Layer, media: app.absentmotion.model.MediaDeclaration, progress: app.absentmotion.ai.AiProgress): app.absentmotion.ai.ReversedClip = app.absentmotion.ai.desktopReverse(context, layer, media, progress)

suspend fun desktopVideoMatte(context: android.content.Context, layer: app.absentmotion.model.Layer, media: app.absentmotion.model.MediaDeclaration, side: Int, keep: List<app.absentmotion.ai.Tap>, progress: app.absentmotion.ai.AiProgress): app.absentmotion.ai.VideoMatte = app.absentmotion.ai.desktopVideoMatte(context, layer, media, side, keep, progress)

fun loadAiLibrary() {}

suspend fun desktopRewriteVideo(context: android.content.Context, job: app.absentmotion.ai.VideoJob, progress: app.absentmotion.ai.AiProgress, work: app.absentmotion.ai.FrameWork): app.absentmotion.ai.AiMedia = app.absentmotion.ai.desktopRewriteVideo(context, job, progress, work)

suspend fun desktopClipSmooth(context: android.content.Context, engine: app.absentmotion.engine.EngineThread, layer: app.absentmotion.model.Layer, media: app.absentmotion.model.MediaDeclaration, fps: Int, smoothing: app.absentmotion.export.Smoothing, progress: app.absentmotion.ai.AiProgress): app.absentmotion.ai.AiMedia = app.absentmotion.ai.desktopClipSmooth(context, layer, media, fps, smoothing, engine, progress)

suspend fun desktopSlowmo(context: android.content.Context, engine: app.absentmotion.engine.EngineThread?, uri: String, media: app.absentmotion.model.MediaDeclaration, fromMs: Int, spanMs: Int, options: app.absentmotion.ai.SlowmoOptions, upright: Boolean, progress: app.absentmotion.ai.AiProgress): app.absentmotion.ai.AiMedia = app.absentmotion.ai.desktopSlowmo(context, uri, media, fromMs, spanMs, options, upright, engine, progress)

fun desktopFaces(argb: IntArray, width: Int, height: Int, turn: Int): List<app.absentmotion.ai.FaceBox> = app.absentmotion.ai.desktopFaces(argb, width, height, turn)

fun systemSubjects(argb: IntArray, width: Int, height: Int, orientation: Int): ByteArray? = app.absentmotion.ai.macSubjects(argb, width, height, orientation)

fun desktopCutout(handle: Long, bitmap: android.graphics.Bitmap, size: Int): Int = app.absentmotion.ai.DeskAiNative.cutout(handle, bitmap, size)

suspend fun desktopGifVideo(context: Context, uri: Uri): app.absentmotion.media.GifVideo? = app.absentmotion.media.convertDesktopGif(context, uri)


fun rawFrameImage(rgba: ByteArray, width: Int, height: Int): ImageBitmap =
    ImageBitmap(Bitmap.createBitmap(width, height).apply { copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(rgba)) })

fun playFrames(input: java.io.InputStream, width: Int, height: Int, show: (ImageBitmap) -> Boolean) {
    val bytes = ByteArray(width * height * 4)
    while (input.readNBytes(bytes, 0, bytes.size) == bytes.size) if (!show(rawFrameImage(bytes, width, height))) return
}

fun releaseFrameImage(image: ImageBitmap) = Unit

fun videoDownloader(): app.absentmotion.tools.VideoFetcher = app.absentmotion.tools.VideoDownloader

fun bundledPython(): app.absentmotion.tools.BundledPython? = app.absentmotion.tools.iosPython

fun bundleStore(context: android.content.Context, folder: String?): app.absentmotion.export.ExportStore? =
    folder?.let { app.absentmotion.export.BundleFolder(java.io.File(app.absentmotion.ios.IosExportFolders.path(it) ?: it)) }

fun folderLabel(context: android.content.Context, folder: String): String = homeShort(app.absentmotion.ios.IosExportFolders.path(folder) ?: folder)

fun homeShort(folder: String): String {
    val home = System.getProperty("user.home").orEmpty().ifEmpty { return folder }
    val path = runCatching { java.nio.file.Path.of(folder).normalize() }.getOrNull() ?: return folder
    val base = java.nio.file.Path.of(home).normalize()
    if (!path.startsWith(base)) return platform.Foundation.NSFileManager.defaultManager.displayNameAtPath(folder).let { if (it == "File Provider Storage") platform.UIKit.UIDevice.currentDevice.localizedModel else it }
    return if (path == base) "~" else "~/" + base.relativize(path).toString()
}

fun folderReachable(context: android.content.Context, folder: String): Boolean =
    app.absentmotion.ios.IosExportFolders.path(folder)?.let { java.io.File(it) }?.let { it.isDirectory && java.nio.file.Files.isWritable(it.toPath()) } == true

fun forgetFolder(context: android.content.Context, folder: String) = app.absentmotion.ios.IosExportFolders.forget(folder)

fun mediaTrouble(context: Context, uri: android.net.Uri): String? =
    uri.toFile()?.let { file -> runCatching { app.absentmotion.media.MediaEngine.current.trouble(file) }.getOrNull() }?.let { context.getString(it) }

fun systemFontFamily(file: java.io.File): String? = android.graphics.fonts.SystemFonts.familyOf(file)

fun engineOpensFont(bytes: ByteArray, faces: Int): Boolean = true

private var layerCopy = -1L

fun markLayerCopy() { layerCopy = platform.UIKit.UIPasteboard.generalPasteboard.changeCount }

fun layerCopyOnClipboard(context: Context?): Boolean = layerCopy == platform.UIKit.UIPasteboard.generalPasteboard.changeCount

fun canCopyPicture(): Boolean = false

fun copyPictureToClipboard(file: java.io.File): Boolean = false

suspend fun clipboardMedia(context: Context): app.absentmotion.ui.editor.Incoming? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
    val board = platform.UIKit.UIPasteboard.generalPasteboard
    if (board.numberOfItems == 0L) return@withContext null
    val original = pastedData(board, "com.compuserve.gif" to "gif", "public.jpeg" to "jpg", "public.png" to "png")
    val image = if (original == null) board.image else null
    val picked = original ?: image?.let { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { platform.UIKit.UIImagePNGRepresentation(it) } }?.let { it to "png" }
    if (picked != null) {
        val out = java.io.File(mediaInbox(context).apply { mkdirs() }, "pasted-${System.currentTimeMillis()}.${picked.second}")
        if (kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { picked.first.writeToFile(out.path, true) }) return@withContext app.absentmotion.ui.editor.Incoming(listOf(android.net.Uri.fromFile(out)))
    }
    app.absentmotion.ui.editor.Incoming(links = app.absentmotion.ui.editor.mediaLinks(null, board.URL?.absoluteString, board.string))
}

fun mediaInbox(context: Context): java.io.File = java.io.File(context.filesDir, "pasted")

fun addToLibrary(uris: List<android.net.Uri>) = Unit

suspend fun copyPictureToClipboard(context: Context, picture: java.io.File): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
    val image = platform.UIKit.UIImage.imageWithContentsOfFile(picture.path) ?: return@withContext false
    platform.UIKit.UIPasteboard.generalPasteboard.image = image
    true
}

fun clipboardPicture(context: android.content.Context): android.net.Uri? {
    val board = platform.UIKit.UIPasteboard.generalPasteboard
    if (!board.hasImages) return null
    val (data, kind) = pastedData(board, "public.jpeg" to "jpg", "public.png" to "png", "public.heic" to "heic", "com.compuserve.gif" to "gif")
        ?: board.image?.let { platform.UIKit.UIImagePNGRepresentation(it) }?.let { it to "png" } ?: return null
    val out = java.io.File(context.cacheDir, "clipboard-picture.$kind")
    return if (data.writeToFile(out.path, true)) android.net.Uri.fromFile(out) else null
}

private fun pastedData(board: platform.UIKit.UIPasteboard, vararg types: Pair<String, String>): Pair<platform.Foundation.NSData, String>? =
    types.firstNotNullOfOrNull { (type, kind) -> board.dataForPasteboardType(type)?.let { it to kind } }

fun takeQrPhoto(onPhoto: (android.net.Uri) -> Unit): Boolean {
    if (app.absentmotion.ios.IosHost.native == null) return false
    app.absentmotion.ios.IosPick.camera { file, _ -> if (file != null) onPhoto(android.net.Uri.fromFile(file)) }
    return true
}

fun encodeFrames(context: android.content.Context, out: java.io.File, width: Int, height: Int, fps: Float, count: Int, stopped: () -> Boolean, frame: (Int) -> IntArray): Boolean {
    val w = maxOf(2, width and 1.inv())
    val h = maxOf(2, height and 1.inv())
    val settings = app.absentmotion.export.ExportSettings(minOf(w, h), kotlin.math.round(fps).toInt().coerceIn(1, 120), app.absentmotion.export.Codec.H264)
    val encoder = app.absentmotion.export.DeskEncoders.video(app.absentmotion.export.Codec.H264).firstOrNull { app.absentmotion.export.DeskEncoders.works(it, settings, w, h) } ?: return false
    val log = java.io.File.createTempFile("encode", ".log")
    val sink = try {
        app.absentmotion.media.MediaEngine.current.videoExport(encoder, settings, w, h, null, out, log)
    } catch (t: Throwable) {
        log.delete()
        throw t
    }
    try {
        val bytes = ByteArray(w * h * 4)
        for (i in 0 until count) {
            if (stopped()) return false
            val argb = frame(i)
            for (y in 0 until h) for (x in 0 until w) {
                val c = argb[y * width + x]
                val at = (y * w + x) * 4
                bytes[at] = (c shr 16).toByte()
                bytes[at + 1] = (c shr 8).toByte()
                bytes[at + 2] = c.toByte()
                bytes[at + 3] = (c ushr 24).toByte()
            }
            sink.output.write(bytes)
        }
        return sink.finish()
    } finally {
        sink.close()
        log.delete()
    }
}

@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
fun <T> withAutoReleasePool(block: () -> T): T = kotlinx.cinterop.autoreleasepool { block() }

fun appVersion(): String = app.absentmotion.ios.IosInfo.version

@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
fun captionTextHeight(fonts: app.absentmotion.fonts.FontLibrary, text: String, font: String, size: Float, wrap: Int): Float =
    app.absentmotion.ios.IosHost.native?.textHeight(fonts.renderFile(font)?.path.orEmpty(), fonts.fontIndex(font), fonts.typeface(font).weight, text, size * 3f, wrap.coerceAtLeast(1)) ?: 0f
