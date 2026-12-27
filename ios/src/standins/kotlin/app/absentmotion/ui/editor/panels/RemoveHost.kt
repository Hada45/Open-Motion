package app.absentmotion.ui.editor.panels

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import app.absentmotion.R
import app.absentmotion.ai.AiAction
import app.absentmotion.ai.AiModel
import app.absentmotion.ai.AiNative
import app.absentmotion.ai.AiTools
import app.absentmotion.ai.BackgroundRemoval
import app.absentmotion.ai.MAX_MATTE_SECONDS
import app.absentmotion.ai.MAX_REMOVE_GROW
import app.absentmotion.ai.RemoveQuality
import app.absentmotion.ai.RemoveSelection
import app.absentmotion.ai.matteSeconds
import app.absentmotion.export.formatBytes
import app.absentmotion.ios.picture
import app.absentmotion.ios.screenScope
import app.absentmotion.model.Pt
import app.absentmotion.model.Scene
import app.absentmotion.ui.editor.effects.fitted
import app.absentmotion.ui.editor.effects.pickFrame
import app.absentmotion.ui.editor.effects.pickPicture
import app.absentmotion.ui.editor.effects.removeEstimate
import app.absentmotion.ui.editor.effects.removeFrameAt
import app.absentmotion.ui.editor.effects.removeOverlay
import app.absentmotion.ui.editor.effects.removeStroke
import app.absentmotion.ui.editor.effects.removeTapAt
import app.absentmotion.ui.editor.effects.removeViewPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import platform.UIKit.UIImage

class RemoveHost(private val tools: AiTools, private val scene: Scene) {
    private val context = android.content.Desk.context
    private val scope = screenScope()
    private val fill get() = tools.removeSetup?.mediaFill
    private val media get() = fill?.let { scene.media(it.uri) }
    private var bitmap: ImageBitmap? = null
    private var overlayJob: Job? = null
    private var downloadJob: Job? = null
    private var estimateJob: Job? = null
    val turn: Int get() = media?.orientation ?: 0
    val image: Boolean get() = fill?.video == false
    val hasMedia: Boolean get() = media != null
    val seconds: Double get() = if (image) 0.0 else media?.let { tools.removeSetup?.matteSeconds(it) } ?: 0.0
    val tooLong: Boolean get() = !image && seconds > MAX_MATTE_SECONDS
    val minutes: Int get() = MAX_MATTE_SECONDS / 60
    val maxGrow: Int get() = MAX_REMOVE_GROW
    var picture by mutableStateOf<UIImage?>(null)
        private set
    var overlay by mutableStateOf<UIImage?>(null)
        private set
    var installed by mutableStateOf(AiModel.RemoveStrong.installed(context))
        private set
    var downloading by mutableStateOf(false)
        private set
    var progress by mutableStateOf(0f)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    var estimate by mutableStateOf<String?>(null)
        private set
    var cannot by mutableStateOf(false)
        private set
    var selection by mutableStateOf(tools.removal)
        private set

    val modelSize: String get() = formatBytes(AiModel.RemoveStrong.bytes)
    val missing: Long get() = (if (installed) 0L else AiModel.RemoveStrong.bytes) + (if (selection.taps.isEmpty()) 0L else BackgroundRemoval.missingBytes(context))
    val missingText: String get() = formatBytes(missing)
    val empty: Boolean get() = selection.empty
    val grow: Int get() = selection.grow
    val canStart: Boolean get() = !selection.empty && media != null && !tooLong && (!cannot || AiNative.loaded)

    fun start() {
        tools.removeQuality = RemoveQuality.Strong
        val uri = fill?.uri ?: return
        scope.launch {
            val shown = if (image) pickPicture(context, uri, turn) else pickFrame(context, uri, (fill?.inTime ?: 0) * 1000L)
            bitmap = shown
            picture = shown?.picture()
            overlayNow()
        }
        estimateNow()
    }

    fun stop() {
        downloadJob?.cancel()
        scope.cancel()
    }

    private fun estimateNow() {
        estimateJob?.cancel()
        estimate = null
        cannot = false
        val found = media ?: return
        estimateJob = scope.launch {
            removeEstimate(context, RemoveQuality.Strong, image, seconds, found.fps).let { (text, struggles) ->
                estimate = text
                cannot = struggles
            }
        }
    }

    private fun overlayNow() {
        overlayJob?.cancel()
        val shown = bitmap
        if (shown == null || !installed || selection.empty) {
            overlay = null
            return
        }
        overlayJob = scope.launch { overlay = removeOverlay(context, shown, selection, turn)?.picture() }
    }

    private fun change(next: RemoveSelection) {
        tools.removal = next
        selection = next
        overlayNow()
    }

    fun clear() = change(RemoveSelection(grow = selection.grow))

    fun grow(value: Int) = change(selection.copy(grow = value))

    fun tap(x: Float, y: Float, width: Float, height: Float, radius: Float) {
        val shown = bitmap ?: return
        change(removeTapAt(selection, fitted(shown, width, height), Offset(x, y), turn, radius))
    }

    fun stroke(points: List<Pt>, width: Float, height: Float) {
        val shown = bitmap ?: return
        val box = fitted(shown, width, height)
        val frame = points.mapNotNull { removeFrameAt(box, Offset(it.x, it.y), turn) }
        if (frame.isNotEmpty()) change(removeStroke(selection, frame))
    }

    fun inside(x: Float, y: Float, width: Float, height: Float): Boolean = bitmap?.let { fitted(it, width, height).contains(Offset(x, y)) } == true

    fun box(width: Float, height: Float): List<Float>? = bitmap?.let { fitted(it, width, height) }?.let { listOf(it.left, it.top, it.width, it.height) }

    fun taps(width: Float, height: Float): List<Pt> {
        val shown = bitmap ?: return emptyList()
        val box = fitted(shown, width, height)
        return selection.taps.map { (u, v) -> removeViewPoint(box, u, v, turn).let { Pt(it.x, it.y) } }
    }

    fun download() {
        if (downloadJob != null) return
        failure = null
        progress = 0f
        downloading = true
        downloadJob = scope.launch {
            try {
                AiModel.RemoveStrong.download(context) { fraction -> scope.launch { progress = fraction.coerceIn(0f, 1f) } }
                installed = AiModel.RemoveStrong.installed(context)
                estimateNow()
                overlayNow()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failure = e.message ?: context.getString(R.string.ai_model_download_failed)
            } finally {
                downloading = false
                downloadJob = null
            }
        }
    }

    fun cancelDownload() { downloadJob?.cancel() }

    fun close() { tools.removeSetup = null }

    fun begin() {
        tools.removeQuality = RemoveQuality.Strong
        tools.apply(AiAction.Remove, confirmed = true, struggles = cannot)
    }
}
