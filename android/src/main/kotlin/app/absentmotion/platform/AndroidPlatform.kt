package app.absentmotion.platform

import android.content.ContentUris
import android.media.MediaMetadataRetriever
import android.os.Build
import android.provider.MediaStore
import android.util.Size
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import app.absentmotion.R
import app.absentmotion.audio.SoundCoverSource
import app.absentmotion.export.exportCheck
import app.absentmotion.i18n.txt

import androidx.compose.ui.graphics.asImageBitmap as androidImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import kotlin.math.roundToInt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.setValue
import androidx.compose.ui.composed
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import app.absentmotion.library.openableUri
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

typealias Context = android.content.Context
typealias Uri = android.net.Uri
typealias Bitmap = android.graphics.Bitmap
typealias BitmapFactory = android.graphics.BitmapFactory
typealias Color = android.graphics.Color
typealias Matrix = android.graphics.Matrix
typealias Log = android.util.Log
typealias LruCache<K, V> = android.util.LruCache<K, V>
typealias SystemClock = android.os.SystemClock
typealias ViewConfiguration = android.view.ViewConfiguration
val LocalContext get() = androidx.compose.ui.platform.LocalContext
fun Bitmap.asImageBitmap() = this.androidImageBitmap()

fun xmlParser() = android.util.Xml.newPullParser().apply { runCatching { setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_DOCDECL, false) } }
@androidx.compose.runtime.Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) = androidx.activity.compose.BackHandler(enabled, onBack)
object ActivityResultContracts {
    fun OpenDocument() = androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    fun OpenMultipleDocuments() = androidx.activity.result.contract.ActivityResultContracts.OpenMultipleDocuments()
}
@androidx.compose.runtime.Composable
fun <I, O> rememberLauncherForActivityResult(contract: androidx.activity.result.contract.ActivityResultContract<I, O>, onResult: (O) -> Unit) =
    androidx.activity.compose.rememberLauncherForActivityResult(contract, onResult)
fun versionName(context: Context): String =
    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
@androidx.compose.runtime.Composable
fun appVersion(): String {
    val context = LocalContext.current
    return androidx.compose.runtime.remember { versionName(context) }
}
@androidx.compose.runtime.Composable
fun SceneSurface(engine: app.absentmotion.engine.EngineThread, divisor: Int, size: androidx.compose.ui.unit.IntSize, modifier: androidx.compose.ui.Modifier, stillKey: Any? = null, onView: (Any) -> Unit = {}) {
    var surfaceView by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<android.view.SurfaceView?>(null) }
    val createdAt = androidx.compose.runtime.remember { engine.requested.value.first }
    androidx.compose.foundation.layout.Box(modifier) {
        androidx.compose.ui.viewinterop.AndroidView(modifier = if (Build.VERSION.SDK_INT < 33) androidx.compose.ui.Modifier.fillMaxSize().clipToBounds() else androidx.compose.ui.Modifier.fillMaxSize(), factory = { context ->
            android.view.SurfaceView(context).apply {
                surfaceView = this
                onView(this)
                engine.attach(this)
                holder.addCallback(object : android.view.SurfaceHolder.Callback {
                    override fun surfaceCreated(holder: android.view.SurfaceHolder) {}
                    override fun surfaceChanged(holder: android.view.SurfaceHolder, format: Int, width: Int, height: Int) = engine.attach(this@apply, holder.surface, width)
                    override fun surfaceDestroyed(holder: android.view.SurfaceHolder) = engine.detach(holder.surface)
                })
            }
        }, onRelease = { engine.forget(it) }, update = { view ->
            if (divisor > 1 && size.width > 0) view.holder.setFixedSize((size.width / divisor).coerceAtLeast(1), (size.height / divisor).coerceAtLeast(1))
            else view.holder.setSizeFromLayout()
        })
        val presented by engine.presented.collectAsState()
        val mine = surfaceView?.holder?.surface
        SceneStillCapture(engine, surfaceView, mine, presented, stillKey)
        SceneStillOverlay(engine, mine, presented, divisor, stillKey, createdAt)
        val hasStill = engine.still?.let { stillKey != null && it.owner == stillKey } == true
        SceneLoadingOverlay(waiting = !hasStill && (mine == null || presented !== mine), key = stillKey)
    }
}

@androidx.compose.runtime.Composable
private fun SceneStillCapture(
    engine: app.absentmotion.engine.EngineThread,
    surfaceView: android.view.SurfaceView?,
    mine: android.view.Surface?,
    presented: android.view.Surface?,
    stillKey: Any?,
) {
    androidx.compose.runtime.LaunchedEffect(engine, surfaceView, mine, presented === mine, stillKey) {
        val view = surfaceView ?: return@LaunchedEffect
        if (stillKey == null || mine == null || presented !== mine) return@LaunchedEffect
        var done: Any? = null
        while (true) {
            val seen = engine.rendered.first { it !== done }
            kotlinx.coroutines.delay(250)
            if (engine.rendered.value !== seen) continue
            shownStill(engine, view, stillKey)?.let { engine.still = it }
            done = seen
        }
    }
}

private suspend fun shownStill(engine: app.absentmotion.engine.EngineThread, view: android.view.SurfaceView, owner: Any): app.absentmotion.engine.EngineThread.Still? {
    val shot = engine.shownView ?: return null
    val frame = view.holder.surfaceFrame
    if (frame.width() <= 0 || frame.height() <= 0 || !view.holder.surface.isValid) return null
    val bitmap = android.graphics.Bitmap.createBitmap(frame.width(), frame.height(), android.graphics.Bitmap.Config.ARGB_8888)
    val copied = kotlinx.coroutines.suspendCancellableCoroutine { done ->
        runCatching { android.view.PixelCopy.request(view, bitmap, { if (done.isActive) done.resumeWith(Result.success(it == android.view.PixelCopy.SUCCESS)) }, android.os.Handler(android.os.Looper.getMainLooper())) }
            .onFailure { if (done.isActive) done.resumeWith(Result.success(false)) }
    }
    return if (copied) app.absentmotion.engine.EngineThread.Still(bitmap, shot, owner) else null
}

@androidx.compose.runtime.Composable
private fun SceneStillOverlay(
    engine: app.absentmotion.engine.EngineThread,
    mine: android.view.Surface?,
    presented: android.view.Surface?,
    divisor: Int,
    stillKey: Any?,
    createdAt: Long,
) {
    val still = engine.still?.takeIf { stillKey != null && it.owner == stillKey && presented !== mine } ?: return
    val requested by engine.requested.collectAsState()
    val next = requested.second.takeIf { requested.first > createdAt } ?: still.view
    val image = androidx.compose.runtime.remember(still) { still.bitmap.asImageBitmap() }
    val background = app.absentmotion.ui.theme.Am.PreviewBg
    androidx.compose.foundation.Canvas(androidx.compose.ui.Modifier.fillMaxSize()) {
        val k = next.scale / still.view.scale
        val f = if (divisor > 1) divisor.toFloat() else 1f
        drawRect(background)
        drawImage(image,
            dstOffset = androidx.compose.ui.unit.IntOffset(((next.dx - still.view.dx * k) * f).roundToInt(), ((next.dy - still.view.dy * k) * f).roundToInt()),
            dstSize = androidx.compose.ui.unit.IntSize((image.width * k * f).roundToInt().coerceAtLeast(1), (image.height * k * f).roundToInt().coerceAtLeast(1)),
            filterQuality = androidx.compose.ui.graphics.FilterQuality.Low)
    }
}

suspend fun previewPicture(state: app.absentmotion.editor.EditorState): app.absentmotion.ui.theme.OldPicture? {
    val engine = state.engine
    val from = state.previewArea
    val view = state.previewSurface as? android.view.SurfaceView
    val before = engine.presented.value
    val fresh = view?.takeIf { before != null && it.holder.surface === before }?.let { kotlinx.coroutines.withTimeoutOrNull(100) { shownStill(engine, it, state) } }
    val still = (fresh?.also { engine.still = it } ?: engine.lastStill)?.takeIf { it.owner == state && from.width > 0f } ?: return null
    val image = still.bitmap.asImageBitmap()
    val whole = state.spaceView != null
    val f = from.width / image.width
    return app.absentmotion.ui.theme.OldPicture({ state.previewArea }, { engine.presented.value.let { it != null && it !== before } }) { left, alpha ->
        val area = androidx.compose.ui.geometry.lerp(from, state.previewArea, 1f - left)
        val next = engine.requested.value.second ?: still.view
        val k = 1f + (next.scale / still.view.scale - 1f) * (1f - left)
        val x = area.left + (still.view.dx * (1f - k) + (next.dx - still.view.dx) * (1f - left)) * f
        val y = area.top + (still.view.dy * (1f - k) + (next.dy - still.view.dy) * (1f - left)) * f
        val at = androidx.compose.ui.geometry.Offset(x + still.view.dx * f * k, y + still.view.dy * f * k)
        val seen = if (whole) area else area.intersect(androidx.compose.ui.geometry.Rect(at, androidx.compose.ui.geometry.Size(state.scene.width * still.view.scale * f * k, state.scene.height * still.view.scale * f * k)))
        if (!seen.isEmpty) clipRect(seen.left, seen.top, seen.right, seen.bottom) {
            drawImage(image, dstOffset = androidx.compose.ui.unit.IntOffset(x.roundToInt(), y.roundToInt()),
                dstSize = androidx.compose.ui.unit.IntSize((image.width * f * k).roundToInt(), (image.height * f * k).roundToInt()), alpha = alpha, filterQuality = androidx.compose.ui.graphics.FilterQuality.Low)
        }
    }
}

typealias ContentResolver = android.content.ContentResolver
typealias Toast = android.widget.Toast

fun fontFamily(library: app.absentmotion.fonts.FontLibrary, name: String) = androidx.compose.ui.text.font.FontFamily(library.typeface(name))


fun androidx.compose.ui.graphics.drawscope.DrawScope.drawLiveStroke(path: DrawPath, filled: Boolean, color: Int, width: Float, opacity: Float, matrix: Matrix, eraser: Boolean, softness: Float = 0f) {
    drawIntoCanvas { canvas ->
        val c = canvas.nativeCanvas
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        paint.color = if (eraser) 0x66FFFFFF else color
        if (!eraser) paint.alpha = (paint.alpha * opacity).roundToInt().coerceIn(0, 255)
        if (!filled) {
            paint.style = android.graphics.Paint.Style.STROKE; paint.strokeWidth = width
            paint.strokeCap = android.graphics.Paint.Cap.ROUND; paint.strokeJoin = android.graphics.Paint.Join.ROUND
        }
        if (softness > 0f) paint.maskFilter = android.graphics.BlurMaskFilter(softness / 0.57735f, android.graphics.BlurMaskFilter.Blur.NORMAL)
        c.save(); c.concat(matrix); c.drawPath(path.path.asAndroidPath(), paint); c.restore()
    }
}

suspend fun slotPicture(context: Context, uri: String, video: Boolean): androidx.compose.ui.graphics.ImageBitmap? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    runCatching {
        if (video) {
            app.absentmotion.media.firstFrame(context, Uri.parse(openableUri(uri)), 288)
        } else {
            val resolver = context.contentResolver
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(Uri.parse(uri))?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit((maxOf(bounds.outWidth, bounds.outHeight) / 288).coerceAtLeast(1)) }
            resolver.openInputStream(Uri.parse(uri))?.use { BitmapFactory.decodeStream(it, null, options) }
        }?.asImageBitmap()
    }.getOrNull()
}

class MediaPicker(private val launchBlock: () -> Unit) { fun launch() = launchBlock() }
@androidx.compose.runtime.Composable
fun rememberVideosPicker(onResult: (List<Uri>) -> Unit): MediaPicker {
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickMultipleVisualMedia(), onResult)
    return MediaPicker { launcher.launch(androidx.activity.result.PickVisualMediaRequest(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.VideoOnly)) }
}
@androidx.compose.runtime.Composable
fun rememberMediaPicker(videoOnly: Boolean = false, imageOnly: Boolean = false, onResult: (Uri?) -> Unit): MediaPicker {
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia(), onResult)
    val wanted = when {
        videoOnly -> androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.VideoOnly
        imageOnly -> androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageOnly
        else -> androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia.ImageAndVideo
    }
    return MediaPicker { launcher.launch(androidx.activity.result.PickVisualMediaRequest(wanted)) }
}
class DocumentPicker(private val launchBlock: () -> Unit) { fun launch() = launchBlock() }
@androidx.compose.runtime.Composable
fun rememberDocumentPicker(onResult: (Uri?) -> Unit): DocumentPicker {
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument(), onResult)
    return DocumentPicker { launcher.launch(arrayOf("*/*")) }
}
fun wheel(onScroll: (delta: androidx.compose.ui.geometry.Offset, at: androidx.compose.ui.geometry.Offset, zoom: Boolean) -> Unit): androidx.compose.ui.Modifier =
    androidx.compose.ui.Modifier.composed {
        val latest by androidx.compose.runtime.rememberUpdatedState(onScroll)
        androidx.compose.ui.Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type != androidx.compose.ui.input.pointer.PointerEventType.Scroll) continue
                    val change = event.changes.firstOrNull()?.takeUnless { it.isConsumed } ?: continue
                    latest(change.scrollDelta, change.position, event.keyboardModifiers.isCtrlPressed)
                    change.consume()
                }
            }
        }
    }

fun previewWheel(onScroll: (delta: androidx.compose.ui.geometry.Offset, at: androidx.compose.ui.geometry.Offset, zoom: Boolean, alt: Boolean, shift: Boolean) -> Unit): androidx.compose.ui.Modifier =
    androidx.compose.ui.Modifier.composed {
        val latest by androidx.compose.runtime.rememberUpdatedState(onScroll)
        androidx.compose.ui.Modifier.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type != androidx.compose.ui.input.pointer.PointerEventType.Scroll) continue
                    val change = event.changes.firstOrNull()?.takeUnless { it.isConsumed } ?: continue
                    val keys = event.keyboardModifiers
                    latest(change.scrollDelta, change.position, keys.isCtrlPressed || keys.isMetaPressed, keys.isAltPressed, keys.isShiftPressed)
                    change.consume()
                }
            }
        }
    }

fun makeBitmap(width: Int, height: Int): Bitmap = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
fun recycleBitmap(bitmap: Bitmap) = bitmap.recycle()
fun exportPatience(): Int = 1
fun exportWork(): Long = runCatching { app.absentmotion.engine.NativeEngine.worked() }.getOrDefault(0L)
fun encodeRgba(pixels: ByteArray, width: Int, height: Int, settings: app.absentmotion.export.ExportSettings, reuse: Bitmap?, out: java.io.OutputStream) {
    val kind = settings.image
    val source = if (kind.alpha) pixels else app.absentmotion.export.ImageEncode.flatten(pixels, settings.background, pixels)
    if (kind == app.absentmotion.export.ImageKind.Bmp) return app.absentmotion.export.ImageEncode.bmp(source, width, height, out)
    val bitmap = reuse ?: makeBitmap(width, height)
    try {
        bitmap.isPremultiplied = false
        bitmap.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(source))
        val format = when (kind) {
            app.absentmotion.export.ImageKind.Jpeg -> android.graphics.Bitmap.CompressFormat.JPEG
            app.absentmotion.export.ImageKind.Webp, app.absentmotion.export.ImageKind.WebpLossless -> webpFormat(kind == app.absentmotion.export.ImageKind.WebpLossless)
            else -> android.graphics.Bitmap.CompressFormat.PNG
        }
        app.absentmotion.export.exportCheck(bitmap.compress(format, imageQuality(kind, settings.imageQuality, Build.VERSION.SDK_INT), out)) {
            app.absentmotion.i18n.txt(R.string.export_error_encode_image, app.absentmotion.i18n.txt(kind.label))
        }
    } finally {
        if (reuse == null) bitmap.recycle()
    }
}
@androidx.compose.runtime.Composable
fun ExportBars(dark: Boolean, running: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    val light = (if (dark) app.absentmotion.ui.theme.Am.DoneBg else app.absentmotion.ui.theme.Am.Card).luminance() > 0.5f
    val floating = !dark && app.absentmotion.ui.editor.isTablet(androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp)
    if (!floating) androidx.compose.runtime.DisposableEffect(light) {
        val activity = view.context as? androidx.activity.ComponentActivity
        val before = SystemBars.cover
        activity?.let { SystemBars.cover(it, light) }
        onDispose { activity?.let { SystemBars.cover(it, before) } }
    }
    androidx.compose.runtime.DisposableEffect(running) { view.keepScreenOn = running; onDispose { view.keepScreenOn = false } }
}
internal const val MAX_SHARED_PICTURES = 500
fun shareExport(context: Context, result: app.absentmotion.export.ExportResult) {
    val many = result.uris.size > 1
    val send = if (many) android.content.Intent(android.content.Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, ArrayList(result.uris))
        else android.content.Intent(android.content.Intent.ACTION_SEND).putExtra(android.content.Intent.EXTRA_STREAM, result.uris.first())
    send.setType(if (many) "image/*" else result.mime).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
    fun tooMany() = Toast.makeText(context, context.getString(R.string.export_share_too_many, result.where), Toast.LENGTH_LONG).show()
    if (many && result.uris.size > MAX_SHARED_PICTURES) return tooMany()
    try {
        context.startActivity(android.content.Intent.createChooser(send, null))
    } catch (e: RuntimeException) {
        if (!many) throw e
        android.util.Log.w("AMShare", "cannot share ${result.uris.size} pictures at once", e)
        tooMany()
    }
}
@androidx.compose.runtime.Composable
fun ExportMediaPreview(kind: app.absentmotion.export.ExportKind, uris: List<Uri>, large: Boolean = false, onTap: (() -> Unit)? = null, window: IntRange? = null) = app.absentmotion.ui.export.ExportMediaPreview(kind, uris, large, onTap, window)

fun effectsMessageOnHome() = false

private val exportJobs = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)

fun exportScope(own: kotlinx.coroutines.CoroutineScope): kotlinx.coroutines.CoroutineScope = exportJobs

fun exportEngine(engine: app.absentmotion.engine.EngineThread): app.absentmotion.engine.EngineThread = engine.also(app.absentmotion.export.ExportEngine::exporting)

fun exportDone(result: app.absentmotion.export.ExportResult) {}

fun exportGpuPaused(): Boolean = false

fun stagedExportDir(context: Context): java.io.File? = context.getExternalFilesDir(null)?.let { java.io.File(it, "export-staged") }

fun stagedExportUri(context: Context, file: java.io.File): Uri = androidx.core.content.FileProvider.getUriForFile(context, context.packageName + ".files", file)

suspend fun compressVideoOnDesktop(uri: String, job: app.absentmotion.tools.VideoJob, audio: Boolean, durationUs: Long, out: java.io.File, progress: (Float) -> Unit, startUs: Long = 0, endUs: Long = 0) = Unit

fun makeProxyOnDesktop(uri: String, out: java.io.File, width: Int, height: Int, bitrate: Int, durationUs: Long, cancelled: () -> Boolean, progress: (Float) -> Unit): Boolean = false

suspend fun extractAudioOnDesktop(uri: String, job: app.absentmotion.tools.AudioJob, durationUs: Long, out: java.io.File, progress: (Float) -> Unit) = Unit

internal suspend fun extractSoundTrack(context: Context, uri: String, job: app.absentmotion.tools.AudioJob, durationUs: Long, out: java.io.File, progress: (Float) -> Unit) {
    val late = job.copy && app.absentmotion.media.MediaBackend.rescue != null && app.absentmotion.ffamp.soundStartUs(context, uri, job.track) > app.absentmotion.tools.UNHEARD_US
    if (job.copy && !late) try {
        return app.absentmotion.tools.copyRange(context, uri, 0, Long.MAX_VALUE, false, 0, out, progress, durationUs, job.track)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        android.util.Log.w("AMAudio", "sound track ${job.track + 1} of $uri cannot be copied, it is encoded", e)
    }
    val lengthUs = app.absentmotion.audio.PcmDecoder(context, uri, job.track).use { sound ->
        val first = checkNotNull(sound.next()) { app.absentmotion.i18n.AppText.get(app.absentmotion.R.string.ai_no_samples_decoded) }
        if (sound.durationUs > 0) first.ptsUs + sound.durationUs else durationUs
    }
    app.absentmotion.tools.encodeSound(context, uri, lengthUs, job.kbps, out, job.mp3, open = { app.absentmotion.audio.PcmDecoder(context, it, job.track) }, progress = progress)
}

suspend fun trimCopyOnDesktop(uri: String, startUs: Long, endUs: Long, out: java.io.File, progress: (Float) -> Unit) = Unit

suspend fun mergeOnDesktop(uris: List<String>, clips: List<app.absentmotion.tools.MergeFacts>, job: app.absentmotion.tools.MergeJob, out: java.io.File, progress: (Float) -> Unit) = Unit

val platformSdk: Int get() = android.os.Build.VERSION.SDK_INT

object PlatformFeatures {
    const val stillLayers = true
    const val proxies = true
    const val autoProxies = true
    const val fileMedia = false
    const val desktop = false
    const val desktopAi = false
    const val ai = true
    const val aiFaces = true
    const val dragPastEdge = false
    const val timelineSideButtons = false
    const val camera = true
    const val tools = true
    const val physics = true
    const val userFiles = false
    const val linkFolders = true
    const val deviceSend = true
    val ffamp = android.os.Process.is64Bit()
    const val opticalFlow = false
    const val exportFolders = true
    const val graphicsChoice = true
}

fun textFieldFocused(): Boolean = app.absentmotion.desk.DeskTyping.active > 0

private val weakMemory: Boolean by lazy {
    val totalMb = runCatching { java.io.File("/proc/meminfo").useLines { lines -> lines.first { it.startsWith("MemTotal:") }.filter(Char::isDigit).toLong() shr 10 } }.getOrDefault(0L)
    weakPhone(totalMb, Runtime.getRuntime().maxMemory() shr 20, "")
}

internal fun weakPhone(totalMb: Long, heapMb: Long, gpu: String): Boolean =
    totalMb in 1 until 5000 || heapMb < 500 || WeakGpu.containsMatchIn(gpu)

private val WeakGpu = Regex("""^(?:Mali-(?:G31|G51|G52|G57|G68|T\d+)\b|PowerVR|Adreno\s*(?:\(TM\)\s*)?(?:[345]\d\d|6[01]\d)\b)""")

fun weakComputer(): Boolean = weakMemory || weakPhone(0, Long.MAX_VALUE, app.absentmotion.library.CrashLogs.gpu)

fun systemDark(context: Context): Boolean =
    context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES

@androidx.compose.runtime.Composable
fun systemDarkLive(): Boolean = androidx.compose.foundation.isSystemInDarkTheme()

fun androidx.compose.ui.Modifier.resizeCursor(horizontal: Boolean = true): androidx.compose.ui.Modifier = this

fun dragPastEdgeNow(horizontal: Boolean = true, vertical: Boolean = true) {}

fun dragPastEdge(horizontal: Boolean = true, vertical: Boolean = true): androidx.compose.ui.Modifier = androidx.compose.ui.Modifier

@androidx.compose.runtime.Composable
fun Hint(text: String, content: @androidx.compose.runtime.Composable () -> Unit) = Hint(text, androidx.compose.ui.Modifier, content)

@androidx.compose.runtime.Composable
fun Hint(text: String, modifier: androidx.compose.ui.Modifier, content: @androidx.compose.runtime.Composable () -> Unit) {
    if (!app.absentmotion.ui.adaptive.deskLayout) return content()
    var at by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    var shown by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val hovering = at != null
    androidx.compose.runtime.LaunchedEffect(hovering) {
        shown = false
        if (hovering) { kotlinx.coroutines.delay(450); shown = true }
    }
    androidx.compose.foundation.layout.Box(modifier.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                val change = event.changes.firstOrNull() ?: continue
                when (event.type) {
                    androidx.compose.ui.input.pointer.PointerEventType.Enter, androidx.compose.ui.input.pointer.PointerEventType.Move ->
                        if (change.type == androidx.compose.ui.input.pointer.PointerType.Mouse && !change.pressed) { if (!shown) at = change.position } else at = null
                    androidx.compose.ui.input.pointer.PointerEventType.Exit, androidx.compose.ui.input.pointer.PointerEventType.Press -> at = null
                }
            }
        }
    }) {
        content()
        val spot = at
        if (shown && spot != null) {
            val below = with(androidx.compose.ui.platform.LocalDensity.current) { 16.dp.roundToPx() }
            androidx.compose.ui.window.Popup(offset = androidx.compose.ui.unit.IntOffset(spot.x.roundToInt(), spot.y.roundToInt() + below), properties = NameLabelWindow) {
                androidx.compose.material3.Text(text, color = app.absentmotion.ui.theme.Am.OnDark, fontSize = androidx.compose.ui.unit.TextUnit(12f, androidx.compose.ui.unit.TextUnitType.Sp),
                    modifier = androidx.compose.ui.Modifier.background(app.absentmotion.ui.theme.Am.Field, androidx.compose.foundation.shape.RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp))
            }
        }
    }
}

fun linkFolderLabel(): String = app.absentmotion.i18n.AppText.get(R.string.media_drive_add_folder)

val NameLabelWindow = androidx.compose.ui.window.PopupProperties(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)

fun libraryFolderName(uri: android.net.Uri): String? = LinkedMediaTrees.folderName(uri)

fun removeFromLibrary(uri: android.net.Uri, unlinkFolder: Boolean) {
    if (unlinkFolder) LinkedMediaTrees.unlinkFor(uri)
}

fun linkMediaFolder() = LinkedMediaTrees.openPicker()

fun libraryFilePath(uri: android.net.Uri): String = uri.path.orEmpty()

fun libraryFolders(): List<String> = emptyList()

fun pinnedLibraryFolders(): Set<String> = emptySet()

fun pinLibraryFolder(path: String, pin: Boolean) {}

fun unlinkLibraryFolder(path: String) {}

fun revealLibraryFolder(path: String) {}

fun revealFolderLabel(): String = ""

internal const val CAPTION_MODEL_NAME = "ggml-small-q8_0.bin"
internal const val CAPTION_MODEL_BYTES = 264_464_607L
internal fun loadCaptionLibrary() {
    val level = runCatching { app.absentmotion.engine.NativeEngine.captionCpuLevel() }
        .getOrElse { captionCpuLevel(runCatching { java.io.File("/proc/cpuinfo").readText() }.getOrDefault("")) }
    android.util.Log.i("AMCaptions", "caption library " + loadCaptionLibrary(level, System::loadLibrary))
}
internal fun loadCaptionLibrary(level: Int, load: (String) -> Unit): String {
    for (name in listOf("whisper_jni_i8", "whisper_jni_fast").takeLast(level.coerceIn(0, 2))) try { load(name); return name } catch (_: UnsatisfiedLinkError) {}
    load("whisper_jni")
    return "whisper_jni"
}
internal fun captionCpuLevel(cpuinfo: String): Int {
    val cores = cpuinfo.lineSequence().filter { it.startsWith("Features") }.map { it.substringAfter(':').trim().split(Regex("\\s+")).toSet() }.toList()
    if (cores.isEmpty() || !cores.all { it.containsAll(listOf("asimddp", "asimdhp", "fphp", "atomics", "asimdrdm", "crc32")) }) return 0
    return if (cores.all { "i8mm" in it }) 2 else 1
}
internal fun captionTextHeight(fonts: app.absentmotion.fonts.FontLibrary, text: String, font: String, size: Float, wrap: Int): Float {
    val paint = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = size * 3f; typeface = fonts.typeface(font) }
    return android.text.StaticLayout.Builder.obtain(text, 0, text.length, paint, wrap).setAlignment(android.text.Layout.Alignment.ALIGN_CENTER)
        .setIncludePad(true).setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_SIMPLE).build().height.toFloat()
}
internal fun fontPreviewStyle() = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false)

internal fun readPreviewPixel(surface: Any?, x: Float, y: Float, complete: (Int?) -> Unit) {
    val view = surface as? android.view.SurfaceView
    val frame = view?.holder?.surfaceFrame
    if (view == null || frame == null || frame.width() <= 0 || frame.height() <= 0) { complete(null); return }
    val px = (x * frame.width()).toInt().coerceIn(0, frame.width() - 1)
    val py = (y * frame.height()).toInt().coerceIn(0, frame.height() - 1)
    val pixel = android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
    runCatching {
        android.view.PixelCopy.request(view, android.graphics.Rect(px, py, px + 1, py + 1), pixel, { result ->
            complete(if (result == android.view.PixelCopy.SUCCESS) pixel.getPixel(0, 0) else null)
        }, android.os.Handler(android.os.Looper.getMainLooper()))
    }.onFailure { complete(null) }
}

internal fun backupSaved(uri: Uri, name: String) = app.absentmotion.i18n.txt(R.string.backup_saved, name)

internal fun captionDownloadDescription(context: Context, name: String, bytes: Long) =
    context.getString(R.string.platform_caption_download, name, app.absentmotion.export.formatBytes(bytes))

class Speech(context: Context) {
    private val context = context.applicationContext
    private val ready = kotlinx.coroutines.CompletableDeferred<Boolean>()
    private val tts = android.speech.tts.TextToSpeech(this.context) { ready.complete(it == android.speech.tts.TextToSpeech.SUCCESS) }
    private val pending = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.CompletableDeferred<Boolean>>()
    val noVoices = R.string.voice_none_offline

    init {
        tts.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { id?.let { pending.remove(it) }?.complete(true) }
            @Deprecated("Deprecated in Java") override fun onError(id: String?) { id?.let { pending.remove(it) }?.complete(false) }
            override fun onError(id: String?, code: Int) { id?.let { pending.remove(it) }?.complete(false) }
            override fun onStop(id: String?, interrupted: Boolean) { id?.let { pending.remove(it) }?.complete(false) }
        })
    }

    suspend fun voices(): List<app.absentmotion.ui.editor.SpeechVoice> {
        if (kotlinx.coroutines.withTimeoutOrNull(START_MS) { ready.await() } != true) return emptyList()
        val usable = tts.voices.orEmpty().filter {
            !it.isNetworkConnectionRequired && android.speech.tts.TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features
        }
        return usable.groupBy { it.locale.displayName }.flatMap { (language, list) ->
            list.sortedBy { it.name }.mapIndexed { i, v -> app.absentmotion.ui.editor.SpeechVoice(v.name, context.getString(R.string.platform_voice_name, (i + 1).toString()), language) }
        }
    }

    private fun use(voice: app.absentmotion.ui.editor.SpeechVoice, rate: Float, pitch: Float) {
        tts.voices?.firstOrNull { it.name == voice.id }?.let { tts.voice = it }
        tts.setSpeechRate(rate)
        tts.setPitch(pitch)
    }

    fun preview(text: String, voice: app.absentmotion.ui.editor.SpeechVoice, rate: Float, pitch: Float) {
        if (!ready.isCompleted || pending.isNotEmpty()) return
        use(voice, rate, pitch)
        tts.speak(text, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "preview")
    }

    suspend fun toFile(text: String, voice: app.absentmotion.ui.editor.SpeechVoice, rate: Float, pitch: Float): Uri {
        exportCheck(kotlinx.coroutines.withTimeoutOrNull(START_MS) { ready.await() } == true) { txt(R.string.platform_error_tts_unavailable) }
        val file = app.absentmotion.ai.aiFile(context, "wav")
        val id = java.util.UUID.randomUUID().toString()
        val done = kotlinx.coroutines.CompletableDeferred<Boolean>().also { pending[id] = it }
        try {
            tts.stop()
            use(voice, rate, pitch)
            exportCheck(tts.synthesizeToFile(text, null, file, id) == android.speech.tts.TextToSpeech.SUCCESS) { txt(R.string.platform_error_voice) }
            exportCheck(kotlinx.coroutines.withTimeoutOrNull(START_MS + 50L * text.length) { done.await() } == true && file.length() > 44) { txt(R.string.platform_error_voice) }
        } catch (e: Throwable) {
            pending.remove(id); tts.stop(); file.delete(); throw e
        }
        return androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }

    fun close() = tts.shutdown()

    companion object {
        val MAX_CHARS = android.speech.tts.TextToSpeech.getMaxSpeechInputLength()
        private const val START_MS = 60_000L
    }
}

@androidx.compose.runtime.Composable
fun DialogStatusBarIcons(darkIcons: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.SideEffect {
        val window = (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window ?: return@SideEffect
        androidx.core.view.WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = darkIcons
    }
}

fun sheetDialogProperties() = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)

@androidx.compose.runtime.Composable
fun InstantSheet() {
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.SideEffect { (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.run { setWindowAnimations(0); setDimAmount(0f) } }
}

@androidx.compose.runtime.Composable
fun ClearSheet(clear: Boolean) {
    val window = (androidx.compose.ui.platform.LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window ?: return
    val usual = androidx.compose.runtime.remember(window) { window.attributes.dimAmount }
    androidx.compose.runtime.SideEffect { window.setDimAmount(if (clear) usual * 0.2f else usual) }
}

internal fun imageQuality(kind: app.absentmotion.export.ImageKind, quality: Int, sdk: Int): Int = when {
    !kind.lossy -> 100
    kind == app.absentmotion.export.ImageKind.Webp && sdk == 29 -> quality.coerceAtMost(99)
    else -> quality
}

@Suppress("DEPRECATION")
internal fun webpFormat(lossless: Boolean) = when {
    Build.VERSION.SDK_INT < 30 -> android.graphics.Bitmap.CompressFormat.WEBP
    lossless -> android.graphics.Bitmap.CompressFormat.WEBP_LOSSLESS
    else -> android.graphics.Bitmap.CompressFormat.WEBP_LOSSY
}

private val effectStills = object : android.util.LruCache<String, android.graphics.drawable.BitmapDrawable>(8 shl 20) {
    override fun sizeOf(key: String, value: android.graphics.drawable.BitmapDrawable) = value.bitmap.allocationByteCount
}

@androidx.compose.runtime.Composable
fun EffectPicture(catalog: app.absentmotion.effects.EffectCatalog, path: String?, scale: androidx.compose.ui.layout.ContentScale) {
    val cached = androidx.compose.runtime.remember(path) { path?.let(effectStills::get) }
    val drawable by key(path) {
        androidx.compose.runtime.produceState<android.graphics.drawable.Drawable?>(null, catalog) {
            if (cached == null) value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { catalog.drawable(path) }
                ?.also { if (path != null && it is android.graphics.drawable.BitmapDrawable) effectStills.put(path, it) }
        }
    }
    val d = cached ?: drawable
    when {
        Build.VERSION.SDK_INT >= 28 && d is android.graphics.drawable.AnimatedImageDrawable -> MovingPicture(d, scale)
        d is android.graphics.drawable.BitmapDrawable -> androidx.compose.foundation.Image(d.bitmap.asImageBitmap(), null, androidx.compose.ui.Modifier.fillMaxSize(), contentScale = scale)
        else -> {}
    }
}

@androidx.annotation.RequiresApi(28)
@androidx.compose.runtime.Composable
private fun MovingPicture(picture: android.graphics.drawable.AnimatedImageDrawable, scale: androidx.compose.ui.layout.ContentScale) {
    var drawn by androidx.compose.runtime.remember(picture) { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.runtime.DisposableEffect(picture) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        picture.callback = object : android.graphics.drawable.Drawable.Callback {
            override fun invalidateDrawable(who: android.graphics.drawable.Drawable) { drawn++ }
            override fun scheduleDrawable(who: android.graphics.drawable.Drawable, what: Runnable, at: Long) { main.postAtTime(what, who, at) }
            override fun unscheduleDrawable(who: android.graphics.drawable.Drawable, what: Runnable) { main.removeCallbacks(what, who) }
        }
        picture.repeatCount = android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE
        picture.start()
        onDispose { picture.stop(); picture.callback = null }
    }
    val painter = androidx.compose.runtime.remember(picture) {
        picture.setBounds(0, 0, picture.intrinsicWidth, picture.intrinsicHeight)
        object : androidx.compose.ui.graphics.painter.Painter() {
            override val intrinsicSize = androidx.compose.ui.geometry.Size(picture.intrinsicWidth.toFloat(), picture.intrinsicHeight.toFloat())
            override fun androidx.compose.ui.graphics.drawscope.DrawScope.onDraw() {
                drawn
                val canvas = drawContext.canvas.nativeCanvas
                canvas.save()
                canvas.scale(size.width / picture.intrinsicWidth, size.height / picture.intrinsicHeight)
                picture.draw(canvas)
                canvas.restore()
            }
        }
    }
    androidx.compose.foundation.Image(painter, null, androidx.compose.ui.Modifier.fillMaxSize().clipToBounds(), contentScale = scale)
}

@androidx.compose.runtime.Composable
fun EffectMovie(catalog: app.absentmotion.effects.EffectCatalog, path: String, modifier: androidx.compose.ui.Modifier, onShown: () -> Unit) {
    val bytes by key(path) { androidx.compose.runtime.produceState<ByteArray?>(null, catalog) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { catalog.bytes(path) } } }
    val movie = bytes ?: return
    key(path) {
        androidx.compose.ui.viewinterop.AndroidView({ android.view.TextureView(it).apply { isOpaque = false; surfaceTextureListener = MovieLoop(this, movie, onShown) } }, modifier.clipToBounds())
    }
}

private class MovieLoop(private val view: android.view.TextureView, private val movie: ByteArray, private val onShown: () -> Unit) : android.view.TextureView.SurfaceTextureListener {
    private var play: kotlinx.coroutines.Job? = null
    private var shown = false
    private var begin = System.nanoTime() / 1000

    override fun onSurfaceTextureAvailable(texture: android.graphics.SurfaceTexture, width: Int, height: Int) {
        play = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            val surface = android.view.Surface(texture)
            try { loop(surface) } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e else android.util.Log.w("EffectMovie", e) } finally { surface.release(); texture.release() }
        }
    }

    override fun onSurfaceTextureSizeChanged(texture: android.graphics.SurfaceTexture, width: Int, height: Int) {}

    override fun onSurfaceTextureUpdated(texture: android.graphics.SurfaceTexture) { if (!shown) { shown = true; onShown() } }

    override fun onSurfaceTextureDestroyed(texture: android.graphics.SurfaceTexture): Boolean {
        play?.cancel()
        return play == null
    }

    private suspend fun loop(surface: android.view.Surface) {
        val extractor = android.media.MediaExtractor()
        var codec: android.media.MediaCodec? = null
        try {
            extractor.setDataSource(object : android.media.MediaDataSource() {
                override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                    if (position >= movie.size) return -1
                    val count = minOf(size.toLong(), movie.size - position).toInt()
                    movie.copyInto(buffer, offset, position.toInt(), position.toInt() + count)
                    return count
                }
                override fun getSize() = movie.size.toLong()
                override fun close() {}
            })
            val format = extractor.getTrackFormat(0)
            extractor.selectTrack(0)
            val decoder = MovieDecoders.firstNotNullOfOrNull { runCatching { android.media.MediaCodec.createByCodecName(it) }.getOrNull() } ?: android.media.MediaCodec.createDecoderByType("video/avc")
            codec = decoder
            decoder.configure(format, surface, null, 0)
            decoder.start()
            val length = format.getLong(android.media.MediaFormat.KEY_DURATION)
            val info = android.media.MediaCodec.BufferInfo()
            var turn = 0L
            while (true) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val input = decoder.dequeueInputBuffer(0)
                if (input >= 0) {
                    val buffer = decoder.getInputBuffer(input)!!
                    var size = extractor.readSampleData(buffer, 0)
                    if (size < 0) {
                        turn++
                        extractor.seekTo(0, android.media.MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                        size = extractor.readSampleData(buffer, 0)
                    }
                    check(size > 0)
                    decoder.queueInputBuffer(input, 0, size, turn * length + extractor.sampleTime, 0)
                    extractor.advance()
                }
                val output = decoder.dequeueOutputBuffer(info, 5_000)
                if (output < 0) continue
                while (view.windowVisibility != android.view.View.VISIBLE) kotlinx.coroutines.delay(200)
                val late = System.nanoTime() / 1000 - begin - info.presentationTimeUs
                if (late > 1_000_000) begin += late
                kotlinx.coroutines.delay(-late.coerceAtMost(0) / 1000)
                decoder.releaseOutputBuffer(output, late < 40_000 || late > 1_000_000)
            }
        } finally {
            codec?.release()
            extractor.release()
        }
    }
}

private val MovieDecoders = listOf("c2.android.avc.decoder", "OMX.google.h264.decoder")

private fun known(value: String?): String = value?.takeUnless { it == android.provider.MediaStore.UNKNOWN_STRING }.orEmpty()

internal fun deviceSounds(context: Context): List<app.absentmotion.audio.DeviceAudio> {
    val found = mutableListOf<app.absentmotion.audio.DeviceAudio>()
    val collection = android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    val place = if (Build.VERSION.SDK_INT >= 29) "relative_path" else "_data"
    try {
        context.contentResolver.query(collection, arrayOf("_id", "title", "_display_name", "duration", "date_added", "album", "artist", place, MediaStore.Audio.Media.ALBUM_ID),
            "duration > 0", null, "date_added DESC, _id DESC")?.use { c ->
            val albumArt = if (Build.VERSION.SDK_INT >= 29) MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI else Uri.parse("content://media/external/audio/albumart")
            while (c.moveToNext()) {
                val where = c.getString(7).orEmpty()
                found += app.absentmotion.audio.DeviceAudio(ContentUris.withAppendedId(collection, c.getLong(0)).toString(),
                    c.getString(1)?.takeIf { it.isNotBlank() } ?: c.getString(2) ?: "", c.getLong(3), c.getLong(4), c.getString(2) ?: "", known(c.getString(5)), known(c.getString(6)),
                    if (Build.VERSION.SDK_INT >= 29) where.trimEnd('/') else where.substringBeforeLast('/', ""),
                    albumArtUri = if (c.isNull(8)) null else ContentUris.withAppendedId(albumArt, c.getLong(8)).toString())
            }
        }
    } catch (_: Exception) { }
    val known = found.mapTo(HashSet()) { it.name to it.durationMs }
    val linked = LinkedMediaTrees.listSounds(context).filterNot { it.name to it.durationMs in known }
    return if (linked.isEmpty()) found else (found + linked).sortedByDescending { it.date }
}

internal fun readSoundCover(context: Context, source: SoundCoverSource, size: Int): Bitmap? {
    val uri = Uri.parse(source.uri)
    if (source.albumArt) {
        val resolver = context.contentResolver
        return try {
            if (Build.VERSION.SDK_INT >= 29) resolver.loadThumbnail(uri, Size(size, size), null)
            else sampledBitmap(size) { resolver.openInputStream(uri) }
        } catch (_: java.io.IOException) { null }
    }
    val retriever = MediaMetadataRetriever()
    val picture = try {
        retriever.setDataSource(context, uri)
        retriever.embeddedPicture
    } finally {
        retriever.release()
    }
    return picture?.let { sampledBitmap(size) { it.inputStream() } }
}

fun revealDeskFile(uri: android.net.Uri) {}

internal fun loadNoiseLibrary() { System.loadLibrary("amengine") }

internal suspend fun desktopReverse(context: android.content.Context, layer: app.absentmotion.model.Layer, media: app.absentmotion.model.MediaDeclaration, progress: app.absentmotion.ai.AiProgress): app.absentmotion.ai.ReversedClip = error("Desktop only")

internal suspend fun desktopVideoMatte(context: android.content.Context, layer: app.absentmotion.model.Layer, media: app.absentmotion.model.MediaDeclaration, side: Int, keep: List<app.absentmotion.ai.Tap>, progress: app.absentmotion.ai.AiProgress): app.absentmotion.ai.VideoMatte = error("Desktop only")

internal fun loadAiLibrary() { System.loadLibrary("absent_ai") }

internal suspend fun desktopRewriteVideo(context: android.content.Context, job: app.absentmotion.ai.VideoJob, progress: app.absentmotion.ai.AiProgress, work: app.absentmotion.ai.FrameWork): app.absentmotion.ai.AiMedia = error("Desktop only")

internal suspend fun desktopClipSmooth(context: android.content.Context, engine: app.absentmotion.engine.EngineThread, layer: app.absentmotion.model.Layer, media: app.absentmotion.model.MediaDeclaration, fps: Int, smoothing: app.absentmotion.export.Smoothing, progress: app.absentmotion.ai.AiProgress): app.absentmotion.ai.AiMedia = error("Desktop only")

internal suspend fun desktopSlowmo(context: android.content.Context, engine: app.absentmotion.engine.EngineThread?, uri: String, media: app.absentmotion.model.MediaDeclaration, fromMs: Int, spanMs: Int, options: app.absentmotion.ai.SlowmoOptions, upright: Boolean, progress: app.absentmotion.ai.AiProgress): app.absentmotion.ai.AiMedia = error("Desktop only")

internal fun desktopFaces(argb: IntArray, width: Int, height: Int, turn: Int): List<app.absentmotion.ai.FaceBox> = error("Desktop only")

internal fun systemSubjects(argb: IntArray, width: Int, height: Int, orientation: Int): ByteArray? = null

internal fun desktopCutout(handle: Long, bitmap: android.graphics.Bitmap, size: Int): Int = error("Desktop only")

internal suspend fun desktopGifVideo(context: Context, uri: Uri): app.absentmotion.media.GifVideo? = null

internal fun desktopFrameReader(context: Context, uri: String): app.absentmotion.media.DesktopFrameInput? =
    app.absentmotion.media.MediaBackend.ffamp(context, Uri.parse(openableUri(uri)), "video/")?.softFrames(context, uri)

fun rawFrameImage(rgba: ByteArray, width: Int, height: Int): androidx.compose.ui.graphics.ImageBitmap =
    android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888).apply { copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(premultiplied(rgba))) }.androidImageBitmap()

internal fun premultiplied(rgba: ByteArray): ByteArray {
    var i = 3
    while (i < rgba.size && rgba[i] == (-1).toByte()) i += 4
    if (i >= rgba.size) return rgba
    val out = rgba.copyOf()
    while (i < out.size) {
        val a = out[i].toInt() and 0xFF
        if (a != 255) for (c in i - 3 until i) out[c] = (((out[c].toInt() and 0xFF) * a + 127) / 255).toByte()
        i += 4
    }
    return out
}

fun releaseFrameImage(image: androidx.compose.ui.graphics.ImageBitmap) = Unit

fun videoDownloader(): app.absentmotion.tools.VideoFetcher = app.absentmotion.tools.VideoDownloader

fun bundledPython(): app.absentmotion.tools.BundledPython? = null

fun bundleStore(context: android.content.Context, folder: String?): app.absentmotion.export.ExportStore? =
    folder?.let { app.absentmotion.export.TreeExport(context, android.net.Uri.parse(it)) }

fun folderLabel(context: android.content.Context, folder: String): String {
    val tree = android.net.Uri.parse(folder)
    val id = runCatching { android.provider.DocumentsContract.getTreeDocumentId(tree) }.getOrNull() ?: return folder
    if (tree.authority == "com.android.externalstorage.documents") {
        val volume = id.substringBefore(':')
        val path = id.substringAfter(':', "").trim('/')
        val where = if (volume == "primary") null else runCatching {
            context.getSystemService(android.os.storage.StorageManager::class.java).storageVolumes.firstOrNull { it.uuid.equals(volume, true) }?.getDescription(context)
        }.getOrNull() ?: volume
        return listOfNotNull(where, path.ifEmpty { null }).joinToString(" › ").ifEmpty { "/" }
    }
    val name = runCatching {
        context.contentResolver.query(android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, id), arrayOf(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()
    val provider = runCatching { context.packageManager.resolveContentProvider(tree.authority.orEmpty(), 0)?.loadLabel(context.packageManager)?.toString() }.getOrNull()
    return listOfNotNull(provider, name).distinct().joinToString(" › ").ifEmpty { folder }
}

fun folderReachable(context: android.content.Context, folder: String): Boolean {
    val tree = android.net.Uri.parse(folder)
    if (context.contentResolver.persistedUriPermissions.none { it.uri == tree && it.isWritePermission }) return false
    return runCatching {
        val doc = android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, android.provider.DocumentsContract.getTreeDocumentId(tree))
        context.contentResolver.query(doc, arrayOf(android.provider.DocumentsContract.Document.COLUMN_FLAGS), null, null, null)
            ?.use { it.moveToFirst() && (it.getInt(0) and android.provider.DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE) != 0 }
    }.getOrNull() == true
}

private val android.content.UriPermission.modes: Int
    get() = (if (isReadPermission) android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or (if (isWritePermission) android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)

fun forgetFolder(context: android.content.Context, folder: String) {
    val tree = android.net.Uri.parse(folder)
    val kept = if (folder in LinkedMediaTrees.saved(context)) android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION else 0
    context.contentResolver.persistedUriPermissions.filter { it.uri == tree }.forEach {
        val flags = it.modes and kept.inv()
        if (flags != 0) runCatching { context.contentResolver.releasePersistableUriPermission(tree, flags) }
    }
}

fun keepFolderGrants(context: android.content.Context) {
    val resolver = context.contentResolver
    resolver.persistedUriPermissions.filter { android.provider.DocumentsContract.isTreeUri(it.uri) }.forEach {
        runCatching { resolver.takePersistableUriPermission(it.uri, it.modes) }
    }
}

@androidx.compose.runtime.Composable
fun rememberFolderPicker(start: String?, title: String, onPicked: (String) -> Unit): () -> Unit {
    val context = androidx.compose.ui.platform.LocalContext.current
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            if (context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }) onPicked(uri.toString())
        }
    }
    val initial = start?.let { runCatching { android.net.Uri.parse(it).let { tree -> android.provider.DocumentsContract.buildDocumentUriUsingTree(tree, android.provider.DocumentsContract.getTreeDocumentId(tree)) } }.getOrNull() }
        ?: android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents")
    return { runCatching { launcher.launch(initial) }.onFailure { runCatching { launcher.launch(null) } } }
}

fun mediaTrouble(context: android.content.Context, uri: android.net.Uri): String? {
    val format = runCatching {
        app.absentmotion.media.openDemuxer(context, uri, "video/").run {
            try { (0 until trackCount).map { getTrackFormat(it) }.firstOrNull { it.getString(android.media.MediaFormat.KEY_MIME)?.startsWith("video/") == true } } finally { release() }
        }
    }.getOrNull() ?: return null
    val decodable = runCatching { app.absentmotion.media.decoderNames(format, anySize = true).isNotEmpty() }.getOrDefault(true) ||
        runCatching { app.absentmotion.media.MediaBackend.rescue?.reads(context, uri, "video/") == true }.getOrDefault(false)
    return if (decodable) null else context.getString(R.string.media_error_no_decoder)
}

@Volatile private var layerCopiedAt = 0L

fun markLayerCopy() { layerCopiedAt = System.currentTimeMillis() }

fun canCopyPicture(): Boolean = false

fun copyPictureToClipboard(file: java.io.File): Boolean = false

fun layerCopyOnClipboard(context: Context?): Boolean {
    if (context == null) return false
    val copied = runCatching { context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClipDescription?.timestamp }.getOrNull() ?: return true
    return copied <= layerCopiedAt
}

internal fun clipIncoming(clip: android.content.ClipData?): app.absentmotion.ui.editor.Incoming? {
    if (clip == null || clip.itemCount == 0) return null
    val items = (0 until clip.itemCount).map { clip.getItemAt(it) }
    val files = items.mapNotNull { it.uri }.filter { it.scheme == "content" || it.scheme == "file" }
    if (files.isNotEmpty()) return app.absentmotion.ui.editor.Incoming(files)
    val links = items.flatMap { app.absentmotion.ui.editor.mediaLinks(it.htmlText, null, it.text?.toString()) }.distinct()
    return app.absentmotion.ui.editor.Incoming(links = links)
}

internal suspend fun clipboardMedia(context: Context): app.absentmotion.ui.editor.Incoming? =
    clipIncoming(runCatching { context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip }.getOrNull())

fun mediaInbox(context: Context): java.io.File = java.io.File(context.cacheDir, "pasted")

fun addToLibrary(uris: List<android.net.Uri>) = Unit

internal suspend fun copyPictureToClipboard(context: Context, picture: java.io.File): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
    val uri = runCatching {
        val folder = java.io.File(context.getExternalFilesDir(null) ?: return@withContext false, "clipboard").apply { mkdirs() }
        folder.listFiles()?.forEach { it.delete() }
        val kept = java.io.File(folder, "picture-${System.currentTimeMillis()}.${picture.extension.ifEmpty { "png" }}")
        picture.copyTo(kept, overwrite = true)
        androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", kept)
    }.getOrElse { return@withContext false }
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
        runCatching { context.getSystemService(android.content.ClipboardManager::class.java)!!.setPrimaryClip(android.content.ClipData.newUri(context.contentResolver, "AbsentMotion", uri)); true }.getOrDefault(false)
    }
}

fun takeQrPhoto(onPhoto: (android.net.Uri) -> Unit): Boolean = false

fun clipboardPicture(context: android.content.Context): android.net.Uri? = runCatching {
    val clip = context.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip ?: return null
    val images = clip.description.hasMimeType("image/*")
    (0 until clip.itemCount).firstNotNullOfOrNull { i ->
        clip.getItemAt(i).uri?.takeIf { images || context.contentResolver.getType(it)?.startsWith("image/") == true }
    }
}.getOrNull()

internal fun encodeFrames(context: android.content.Context, out: java.io.File, width: Int, height: Int, fps: Float, count: Int, stopped: () -> Boolean, frame: (Int) -> IntArray): Boolean {
    app.absentmotion.ai.FrameEncoder.open(context, out, width, height, fps, 0, null).use { encoder ->
        for (i in 0 until count) {
            if (stopped()) return false
            encoder.write((i * 1_000_000.0 / fps).toLong(), frame(i))
        }
        encoder.finish(0L)
    }
    return true
}
