package app.absentmotion.ui.editor.effects

import android.graphics.Bitmap
import app.absentmotion.ui.AppDialog
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke as Line
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.ai.AiAction
import app.absentmotion.ai.AiDevice
import app.absentmotion.ai.AiModel
import app.absentmotion.ai.AiNative
import app.absentmotion.ai.AiTools
import app.absentmotion.ai.AiVerdict
import app.absentmotion.ai.BackgroundRemoval
import app.absentmotion.ai.MAX_MATTE_SECONDS
import app.absentmotion.ai.MAX_REMOVE_GROW
import app.absentmotion.ai.MAX_TAPS
import app.absentmotion.ai.RemoveQuality
import app.absentmotion.ai.RemoveSelection
import app.absentmotion.ai.Stroke
import app.absentmotion.ai.Tap
import app.absentmotion.ai.aiEstimate
import app.absentmotion.ai.aiRam
import app.absentmotion.ai.frameToView
import app.absentmotion.ai.imageEstimateText
import app.absentmotion.ai.matteSeconds
import app.absentmotion.ai.selectionAlpha
import app.absentmotion.ai.strongSide
import app.absentmotion.ai.viewToFrame
import app.absentmotion.export.formatBytes
import app.absentmotion.model.Scene
import app.absentmotion.ui.export.ExportIcons
import app.absentmotion.ui.editor.panels.EdgeSlider
import app.absentmotion.ui.home.DialogPill
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val BRUSH = 0.05f

private fun RemoveSelection.inView(turn: Int): RemoveSelection = copy(
    taps = taps.map { (u, v) -> frameToView(u, v, turn) },
    strokes = strokes.map { s -> Stroke(s.points.map { (u, v) -> frameToView(u, v, turn) }, s.size) },
)

internal suspend fun removeOverlay(context: Context, shown: ImageBitmap, selection: RemoveSelection, turn: Int): ImageBitmap? = try {
    withContext(Dispatchers.Default) {
        val w = shown.width
        val h = shown.height
        val pixels = IntArray(w * h).also { shown.readPixels(it) }
        val marked = selection.inView(turn).let { if (BackgroundRemoval.missingBytes(context) > 0) it.copy(taps = emptyList()) else it }
        val alpha = selectionAlpha(context, pixels, w, h, 0, marked)
        Bitmap.createBitmap(IntArray(w * h) { ((alpha[it].toInt() and 0xFF) * 3 / 5 shl 24) or 0xFF3B30 }, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
    }
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

internal suspend fun removeEstimate(context: Context, quality: RemoveQuality, image: Boolean, seconds: Double, fps: Float?): Pair<String, Boolean> {
    val phone = AiDevice.phone(context)
    val side = strongSide(aiRam(context), app.absentmotion.platform.PlatformFeatures.desktop)
    val gmac = (if (image) 1.0 else seconds * (fps ?: 30f)) * quality.model.gmacPerMegapixel * side * side / 1e6
    val estimate = aiEstimate(phone.let { app.absentmotion.ai.AiPhone(it.runtime, it.gpu, it.ramBytes, it.speed, false) }, gmac, null)
    return (if (image) imageEstimateText(estimate) else estimate.text) to (estimate.verdict == AiVerdict.Cannot)
}

internal fun removeTapAt(selection: RemoveSelection, box: Rect, at: Offset, turn: Int, radius: Float): RemoveSelection {
    val point = removeFrameAt(box, at, turn) ?: return selection
    val near = selection.taps.indexOfFirst { (u, v) ->
        val (x, y) = frameToView(u, v, turn)
        (Offset(box.left + x * box.width, box.top + y * box.height) - at).getDistance() < radius
    }
    return selection.copy(taps = if (near >= 0) selection.taps.filterIndexed { i, _ -> i != near } else (selection.taps + point).takeLast(MAX_TAPS))
}

internal fun removeFrameAt(box: Rect, at: Offset, turn: Int): Tap? =
    if (!box.contains(at)) null else viewToFrame((at.x - box.left) / box.width, (at.y - box.top) / box.height, turn)

internal fun removeStroke(selection: RemoveSelection, points: List<Tap>): RemoveSelection = selection.copy(strokes = selection.strokes + Stroke(points, BRUSH))

internal fun removeViewPoint(box: Rect, u: Float, v: Float, turn: Int): Offset {
    val (x, y) = frameToView(u, v, turn)
    return Offset(box.left + x * box.width, box.top + y * box.height)
}

@Composable
internal fun AiRemoveDialog(tools: AiTools, scene: Scene) {
    val layer = tools.removeSetup ?: return
    val context = LocalContext.current
    val fill = layer.mediaFill ?: return
    val image = !fill.video
    val media = scene.media(fill.uri)
    val turn = media?.orientation ?: 0
    val picture by produceState<ImageBitmap?>(null, fill.uri, fill.inTime, turn) {
        value = if (image) pickPicture(context, fill.uri, turn) else pickFrame(context, fill.uri, fill.inTime * 1000L)
    }
    val selection = tools.removal
    val quality = RemoveQuality.Strong
    val scope = rememberCoroutineScope()
    val revision = AiModel.revision
    var installed by remember(revision) { mutableStateOf(AiModel.RemoveStrong.installed(context)) }
    var downloadProgress by remember { mutableFloatStateOf(0f) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }
    var downloadError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(layer.id) { tools.removeQuality = RemoveQuality.Strong }
    var brush by remember { mutableStateOf(false) }
    val overlay by produceState<ImageBitmap?>(null, picture, selection, installed) {
        val shown = picture ?: return@produceState
        value = if (!installed || selection.empty) null else removeOverlay(context, shown, selection, turn)
    }
    val seconds = if (image) 0.0 else media?.let(layer::matteSeconds) ?: 0.0
    val tooLong = !image && seconds > MAX_MATTE_SECONDS
    val missing = (if (AiModel.revision >= 0 && installed) 0L else AiModel.RemoveStrong.bytes) +
        (if (selection.taps.isEmpty()) 0L else BackgroundRemoval.missingBytes(context))
    var estimate by remember { mutableStateOf<String?>(null) }
    var cannot by remember { mutableStateOf(false) }
    LaunchedEffect(quality, layer, media, installed) {
        estimate = null
        cannot = false
        if (media == null) return@LaunchedEffect
        removeEstimate(context, quality, image, seconds, media.fps).let { (text, struggles) ->
            estimate = text
            cannot = struggles
        }
    }
    val downloadFailedText = stringResource(R.string.ai_model_download_failed)
    fun startDownload() {
        if (downloadJob != null) return
        downloadError = null
        downloadProgress = 0f
        downloadJob = scope.launch {
            try {
                AiModel.RemoveStrong.download(context) { fraction ->
                    scope.launch { downloadProgress = fraction.coerceIn(0f, 1f) }
                }
                installed = AiModel.RemoveStrong.installed(context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                downloadError = e.message ?: downloadFailedText
            } finally {
                downloadJob = null
            }
        }
    }
    val downloading = downloadJob != null
    AppDialog(onDismissRequest = { if (!downloading) tools.removeSetup = null },
        title = { Text(stringResource(AiAction.Remove.title), color = Am.OnDark) },
        text = {
            if (!installed) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Am.PanelInset).padding(14.dp)) {
                        Text(stringResource(R.string.ai_model_remove_strong), color = Am.OnDark, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.remove_strong_hint, formatBytes(AiModel.RemoveStrong.bytes)), Modifier.padding(top = 6.dp), color = Am.Caption, fontSize = 13.sp, lineHeight = 18.sp)
                        if (downloading) {
                            Text(stringResource(R.string.ai_downloading_model), Modifier.padding(top = 14.dp), color = Am.OnDark, fontSize = 13.sp)
                            LinearProgressIndicator(progress = { downloadProgress }, Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(4.dp)), color = Am.Accent)
                        }
                        downloadError?.let { err ->
                            Text(err, Modifier.padding(top = 10.dp), color = Am.Warning, fontSize = 12.sp, lineHeight = 16.sp)
                        }
                    }
                }
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Pills(listOf(false, true), brush, true, { stringResource(if (it) R.string.remove_brush else R.string.remove_tap) }) { brush = it }
                    RemovePicker(picture, overlay, turn, selection, brush) { tools.removal = it }
                    Text(stringResource(if (brush) R.string.remove_hint_brush else R.string.remove_hint_tap), Modifier.padding(top = 6.dp).fillMaxWidth().heightIn(min = 32.dp),
                        color = Am.Caption, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2)
                    EdgeSlider(stringResource(R.string.remove_grow), selection.grow, 0..MAX_REMOVE_GROW) { tools.removal = selection.copy(grow = it) }
                    val note = when {
                        media == null -> stringResource(R.string.aibrowser_no_size)
                        tooLong -> pluralStringResource(R.plurals.aibrowser_too_long, MAX_MATTE_SECONDS / 60, (MAX_MATTE_SECONDS / 60).toString())
                        else -> listOfNotNull(estimate ?: stringResource(if (image) R.string.ai_checking_device else R.string.ai_checking_phone),
                            if (missing > 0) stringResource(R.string.ai_download_once, formatBytes(missing)) else null).joinToString("\n")
                    }
                    Row(Modifier.padding(top = 12.dp).heightIn(min = 40.dp)) {
                        if (cannot && !tooLong) Icon(ExportIcons.Warning, null, Modifier.padding(end = 6.dp).size(16.dp), tint = Am.Warning)
                        Text(note, color = if (tooLong || cannot) Am.Warning else Am.Caption, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                }
            }
        },
        confirmButton = {
            if (!installed) {
                DialogPill(stringResource(if (downloading) R.string.ai_downloading_model else R.string.caption_download), enabled = !downloading) { startDownload() }
            } else {
                DialogPill(stringResource(R.string.start),
                    enabled = !selection.empty && media != null && !tooLong && (!cannot || AiNative.loaded)) {
                    tools.removeQuality = RemoveQuality.Strong
                    tools.apply(AiAction.Remove, confirmed = true, struggles = cannot)
                }
            }
        },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, editor = true) { if (downloading) downloadJob?.cancel() else tools.removeSetup = null } },
        containerColor = Am.Field)
}

@Composable
private fun RemovePicker(picture: ImageBitmap?, overlay: ImageBitmap?, turn: Int, selection: RemoveSelection, brush: Boolean, onChange: (RemoveSelection) -> Unit) {
    val latest by rememberUpdatedState(selection)
    var drawing by remember { mutableStateOf<List<Tap>>(emptyList()) }
    Box(Modifier.padding(top = 10.dp).fillMaxWidth().height(240.dp).clip(RoundedCornerShape(6.dp)).background(Am.PanelInset), Alignment.Center) {
        if (picture == null) Text(stringResource(R.string.about_loading), color = Am.Caption, fontSize = 12.sp)
        else Canvas(Modifier.fillMaxSize().pointerInput(picture, turn, brush) {
            fun frame(at: Offset): Tap? = removeFrameAt(fitted(picture, size.width.toFloat(), size.height.toFloat()), at, turn)
            if (brush) detectDragGestures(
                onDragStart = { at -> drawing = listOfNotNull(frame(at)) },
                onDragEnd = {
                    if (drawing.isNotEmpty()) onChange(removeStroke(latest, drawing))
                    drawing = emptyList()
                },
                onDragCancel = { drawing = emptyList() },
            ) { change, _ -> frame(change.position)?.let { drawing = drawing + it } }
            else detectTapGestures { at ->
                onChange(removeTapAt(latest, fitted(picture, size.width.toFloat(), size.height.toFloat()), at, turn, 24.dp.toPx()))
            }
        }) {
            val box = fitted(picture, size.width, size.height)
            val offset = IntOffset(box.left.roundToInt(), box.top.roundToInt())
            val area = IntSize(box.width.roundToInt().coerceAtLeast(1), box.height.roundToInt().coerceAtLeast(1))
            drawImage(picture, dstOffset = offset, dstSize = area)
            overlay?.let { drawImage(it, dstOffset = offset, dstSize = area) }
            if (drawing.isNotEmpty()) {
                val path = Path()
                drawing.forEachIndexed { i, (u, v) ->
                    val (x, y) = frameToView(u, v, turn)
                    if (i == 0) path.moveTo(box.left + x * box.width, box.top + y * box.height) else path.lineTo(box.left + x * box.width, box.top + y * box.height)
                }
                drawPath(path, Color(0x99FF3B30), style = Line(BRUSH * minOf(box.width, box.height), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            for ((u, v) in selection.taps) {
                val (x, y) = frameToView(u, v, turn)
                val at = Offset(box.left + x * box.width, box.top + y * box.height)
                drawCircle(Color.Black.copy(alpha = 0.55f), 10.5.dp.toPx(), at)
                drawCircle(Am.Accent, 9.dp.toPx(), at)
                drawCircle(Color.White, 3.dp.toPx(), at)
            }
        }
        if (!selection.empty) Box(Modifier.align(Alignment.TopStart).padding(6.dp).height(30.dp).clip(RoundedCornerShape(15.dp)).background(Color.Black.copy(alpha = 0.6f))
            .clickable { onChange(RemoveSelection(grow = selection.grow)) }.padding(horizontal = 12.dp), Alignment.Center) {
            Text(stringResource(R.string.remove_clear), color = Color.White, fontSize = 13.sp, maxLines = 1)
        }
    }
}
