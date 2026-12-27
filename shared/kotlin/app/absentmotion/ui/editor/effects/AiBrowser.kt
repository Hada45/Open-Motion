package app.absentmotion.ui.editor.effects

import app.absentmotion.i18n.text
import app.absentmotion.ui.AppDialog
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.ai.AiAction
import app.absentmotion.ai.AiDevice
import app.absentmotion.ai.AiEnhance
import app.absentmotion.ai.AiSmooth
import app.absentmotion.ai.AiTools
import app.absentmotion.ai.CutoutQuality
import app.absentmotion.Feature
import app.absentmotion.Risk
import app.absentmotion.Tier
import app.absentmotion.ai.AiNative
import app.absentmotion.ui.RiskDialog
import app.absentmotion.ui.export.ExportIcons
import app.absentmotion.ai.AiVerdict
import app.absentmotion.ai.EnhanceMode
import app.absentmotion.ai.aiEstimate
import app.absentmotion.export.formatBytes
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import app.absentmotion.ai.AiKind
import app.absentmotion.ai.MAX_SMOOTH_FRAMES
import app.absentmotion.ai.aiMarks
import app.absentmotion.ai.smoothPlan
import app.absentmotion.export.FrameInterpolation
import app.absentmotion.export.MotionBlur
import app.absentmotion.export.SmoothLevel
import app.absentmotion.ui.export.SmoothingHelp
import androidx.compose.material3.Icon
import app.absentmotion.ai.LONG_MATTE_SECONDS
import app.absentmotion.ai.MAX_MATTE_SECONDS
import app.absentmotion.ai.MatteSides
import app.absentmotion.ai.NoiseSource
import app.absentmotion.ai.matteBytes
import app.absentmotion.ai.matteSeconds
import app.absentmotion.ai.matteSize
import app.absentmotion.ai.smoothSource
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import kotlin.math.roundToInt
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import app.absentmotion.ai.BestCutout
import app.absentmotion.ai.CutoutChoice
import app.absentmotion.ai.MAX_TAPS
import app.absentmotion.ai.MatteEdge
import app.absentmotion.ai.backgroundMark
import app.absentmotion.ai.Tap
import app.absentmotion.ai.frameToView
import app.absentmotion.ai.viewToFrame
import app.absentmotion.library.openableUri
import app.absentmotion.media.decodePicture
import app.absentmotion.platform.scaledFrame
import app.absentmotion.ui.editor.panels.EdgeSlider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.TilePress
import app.absentmotion.ui.theme.pressScale
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import app.absentmotion.R
import app.absentmotion.ui.HoldName
import app.absentmotion.ui.home.DialogPill

@Composable
internal fun AiBackdrop(modifier: Modifier, action: AiAction? = null) {
    Canvas(modifier) { drawAiBackdrop(action) }
}

internal fun DrawScope.drawAiBackdrop(action: AiAction?) {
    drawRect(Brush.linearGradient(listOf(Color(0xFF7862A8), Color(0xFF467B8B), Color(0xFF509C95))))
    for ((x, y, radius) in listOf(Triple(0.16f, 0.25f, 4f), Triple(0.83f, 0.32f, 3f), Triple(0.71f, 0.78f, 2f))) {
        val cx = size.width * x; val cy = size.height * y; val r = radius.dp.toPx()
        drawPath(Path().apply {
            moveTo(cx, cy - r); quadraticTo(cx, cy, cx + r, cy)
            quadraticTo(cx, cy, cx, cy + r); quadraticTo(cx, cy, cx - r, cy)
            quadraticTo(cx, cy, cx, cy - r); close()
        }, Color.White.copy(alpha = 0.65f))
    }
    val cx = size.width / 2; val cy = size.height / 2
    val unit = minOf(size.width, size.height)
    when (action) {
        AiAction.Background -> {
            drawCircle(Color.White.copy(alpha = 0.85f), unit * 0.1f, Offset(cx, cy - unit * 0.12f))
            drawPath(Path().apply {
                moveTo(cx - unit * 0.22f, cy + unit * 0.22f)
                cubicTo(cx - unit * 0.22f, cy - unit * 0.05f, cx + unit * 0.22f, cy - unit * 0.05f, cx + unit * 0.22f, cy + unit * 0.22f)
                close()
            }, Color.White.copy(alpha = 0.85f))
        }
        AiAction.Noise -> {
            for (i in -4..4) {
                val h = unit * (if (i % 2 == 0) 0.13f else 0.23f)
                val x = cx + i * unit * 0.06f
                drawLine(Color.White.copy(alpha = 0.85f), Offset(x, cy - h), Offset(x, cy + h), unit * 0.022f, StrokeCap.Round)
            }
        }
        AiAction.Video -> drawPath(Path().apply {
            moveTo(cx - unit * 0.12f, cy - unit * 0.2f)
            lineTo(cx + unit * 0.2f, cy); lineTo(cx - unit * 0.12f, cy + unit * 0.2f); close()
        }, Color.White.copy(alpha = 0.85f))
        AiAction.Enhance -> {
            val stroke = androidx.compose.ui.graphics.drawscope.Stroke(unit * 0.025f)
            drawRect(Color.White.copy(alpha = 0.85f), Offset(cx - unit * 0.22f, cy - unit * 0.02f), androidx.compose.ui.geometry.Size(unit * 0.2f, unit * 0.2f))
            drawRect(Color.White.copy(alpha = 0.85f), Offset(cx - unit * 0.22f, cy - unit * 0.22f), androidx.compose.ui.geometry.Size(unit * 0.44f, unit * 0.44f), style = stroke)
            drawLine(Color.White.copy(alpha = 0.85f), Offset(cx + unit * 0.02f, cy - unit * 0.02f), Offset(cx + unit * 0.15f, cy - unit * 0.15f), unit * 0.025f, StrokeCap.Round)
        }
        AiAction.Remove -> {
            drawCircle(Color.White.copy(alpha = 0.35f), unit * 0.1f, Offset(cx, cy - unit * 0.12f))
            drawPath(Path().apply {
                moveTo(cx - unit * 0.22f, cy + unit * 0.22f)
                cubicTo(cx - unit * 0.22f, cy - unit * 0.05f, cx + unit * 0.22f, cy - unit * 0.05f, cx + unit * 0.22f, cy + unit * 0.22f)
                close()
            }, Color.White.copy(alpha = 0.35f))
            drawLine(Color.White.copy(alpha = 0.85f), Offset(cx - unit * 0.26f, cy + unit * 0.26f), Offset(cx + unit * 0.26f, cy - unit * 0.26f), unit * 0.05f, StrokeCap.Round)
        }
        AiAction.Split -> {
            val stroke = androidx.compose.ui.graphics.drawscope.Stroke(unit * 0.025f)
            for (i in 0..2) {
                val shift = (i - 1) * unit * 0.09f
                drawRoundRect(Color.White.copy(alpha = 0.35f + i * 0.25f), Offset(cx - unit * 0.18f + shift, cy - unit * 0.18f - shift),
                    androidx.compose.ui.geometry.Size(unit * 0.3f, unit * 0.3f), androidx.compose.ui.geometry.CornerRadius(unit * 0.04f), style = if (i == 2) androidx.compose.ui.graphics.drawscope.Fill else stroke)
            }
        }
        AiAction.Smooth -> {
            val stroke = androidx.compose.ui.graphics.drawscope.Stroke(unit * 0.032f)
            drawCircle(Color.White.copy(alpha = 0.28f), unit * 0.17f, Offset(cx - unit * 0.12f, cy), style = stroke)
            drawCircle(Color.White.copy(alpha = 0.52f), unit * 0.18f, Offset(cx - unit * 0.04f, cy), style = stroke)
            drawCircle(Color.White.copy(alpha = 0.9f), unit * 0.2f, Offset(cx + unit * 0.05f, cy), style = stroke)
            drawPath(Path().apply {
                moveTo(cx, cy - unit * 0.09f)
                lineTo(cx + unit * 0.14f, cy)
                lineTo(cx, cy + unit * 0.09f)
                close()
            }, Color.White.copy(alpha = 0.9f))
        }
        AiAction.Stems -> for (row in 0..1) for (i in -4..4) {
            val h = unit * (if ((i + row) % 2 == 0) 0.05f else 0.1f)
            val x = cx + i * unit * 0.06f
            val y = cy + (row * 2 - 1) * unit * 0.14f
            drawLine(Color.White.copy(alpha = if (row == 0) 0.9f else 0.45f), Offset(x, y - h), Offset(x, y + h), unit * 0.022f, StrokeCap.Round)
        }
        AiAction.Depth -> for (i in 0..3) drawCircle(Color.White.copy(alpha = 0.18f + i * 0.2f), unit * (0.25f - i * 0.06f), Offset(cx, cy + unit * 0.03f * i))
        AiAction.Reverse, AiAction.Fix, null -> Unit
    }
}

@Composable
internal fun AiTile(action: AiAction, layer: Layer?, tools: AiTools) {
    val reason = action.unavailable(layer)
    Column(Modifier.width(100.dp).padding(5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val press = remember { MutableInteractionSource() }
        Column(Modifier.pressScale(press, TilePress).alpha(if (reason == null) 1f else 0.35f)
            .clickable(press, LocalIndication.current, enabled = reason == null && tools.running == null) { tools.apply(action) }, horizontalAlignment = Alignment.CenterHorizontally) {
            Box {
                AiBackdrop(Modifier.size(93.dp).clip(RoundedCornerShape(5.dp)), action)
                if (action == AiAction.Enhance && !Tier.has(Feature.AiEnhance)) Icon(ExportIcons.Warning, null, Modifier.align(Alignment.TopEnd).padding(5.dp).size(16.dp), tint = Am.Warning)
            }
            Text(stringResource(action.title), Modifier.fillMaxWidth().height(26.dp).padding(top = 4.dp), color = Am.OnDark, fontSize = 8.sp,
                lineHeight = 9.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 2)
        }
        Text(reason?.text() ?: "", Modifier.fillMaxWidth().height(16.dp), color = Am.OnDark.copy(alpha = 0.7f), fontSize = 8.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 1)
    }
}

private const val PICK_SIDE = 640

internal suspend fun pickFrame(context: Context, uri: String, timeUs: Long): ImageBitmap? = withContext(Dispatchers.IO) {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(context, Uri.parse(openableUri(uri)))
        retriever.scaledFrame(timeUs, MediaMetadataRetriever.OPTION_CLOSEST, PICK_SIDE, PICK_SIDE)?.asImageBitmap()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}

internal suspend fun pickPicture(context: Context, uri: String, turn: Int): ImageBitmap? = withContext(Dispatchers.IO) {
    val picture = runCatching { decodePicture(context.contentResolver, Uri.parse(openableUri(uri)), PICK_SIDE) }.getOrNull() ?: return@withContext null
    if (Math.floorMod(turn, 360) == 0) return@withContext picture.asImageBitmap()
    runCatching {
        Bitmap.createBitmap(picture, 0, 0, picture.width, picture.height, Matrix().apply { postRotate(turn.toFloat()) }, true)
            .also { if (it !== picture) picture.recycle() }.asImageBitmap()
    }.getOrElse { picture.asImageBitmap() }
}

internal fun fitted(picture: ImageBitmap, width: Float, height: Float): Rect {
    val scale = minOf(width / picture.width, height / picture.height)
    val w = picture.width * scale
    val h = picture.height * scale
    return Rect((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
}

@Composable
private fun SubjectPicker(picture: ImageBitmap?, turn: Int, taps: List<Tap>, hint: String, onTaps: (List<Tap>) -> Unit) {
    val latest by rememberUpdatedState(taps)
    Box(Modifier.padding(top = 12.dp).fillMaxWidth().height(180.dp).clip(RoundedCornerShape(6.dp)).background(Am.PanelInset), Alignment.Center) {
        if (picture == null) Text(stringResource(R.string.about_loading), color = Am.Caption, fontSize = 12.sp)
        else Canvas(Modifier.fillMaxSize().pointerInput(picture, turn) {
            detectTapGestures { at ->
                val box = fitted(picture, size.width.toFloat(), size.height.toFloat())
                if (!box.contains(at)) return@detectTapGestures
                val near = latest.indexOfFirst { (u, v) ->
                    val (x, y) = frameToView(u, v, turn)
                    (Offset(box.left + x * box.width, box.top + y * box.height) - at).getDistance() < 24.dp.toPx()
                }
                onTaps(if (near >= 0) latest.filterIndexed { i, _ -> i != near }
                    else (latest + viewToFrame((at.x - box.left) / box.width, (at.y - box.top) / box.height, turn)).takeLast(MAX_TAPS))
            }
        }) {
            val box = fitted(picture, size.width, size.height)
            drawImage(picture, dstOffset = IntOffset(box.left.roundToInt(), box.top.roundToInt()),
                dstSize = IntSize(box.width.roundToInt().coerceAtLeast(1), box.height.roundToInt().coerceAtLeast(1)))
            for ((u, v) in taps) {
                val (x, y) = frameToView(u, v, turn)
                val at = Offset(box.left + x * box.width, box.top + y * box.height)
                drawCircle(Color.Black.copy(alpha = 0.55f), 10.5.dp.toPx(), at)
                drawCircle(Am.Accent, 9.dp.toPx(), at)
                drawCircle(Color.White, 3.dp.toPx(), at)
            }
        }
        val all = taps.isEmpty()
        Box(Modifier.align(Alignment.TopStart).padding(6.dp).height(30.dp).clip(RoundedCornerShape(15.dp)).background(if (all) Am.Accent else Color.Black.copy(alpha = 0.6f))
            .clickable { onTaps(emptyList()) }.padding(horizontal = 12.dp), Alignment.Center) {
            Text(stringResource(R.string.subject_keep_all), color = if (all) Am.OnAccent else Color.White, fontSize = 13.sp, maxLines = 1)
        }
    }
    Text(if (taps.isEmpty()) hint else stringResource(R.string.subject_chosen), Modifier.padding(top = 6.dp).fillMaxWidth().height(48.dp),
        color = Am.Caption, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 3)
}

@Composable
internal fun AiVideoDialog(tools: AiTools, scene: Scene) {
    val layer = tools.videoSetup ?: return
    val media = layer.mediaFill?.uri?.let(scene::media)
    val context = LocalContext.current
    val frame by produceState<ImageBitmap?>(null, layer.mediaFill?.uri, layer.mediaFill?.inTime) {
        value = layer.mediaFill?.let { pickFrame(context, it.uri, it.inTime * 1000L) }
    }
    val seconds = media?.let(layer::matteSeconds) ?: 0.0
    val frames = (seconds * (media?.fps ?: 30f)).roundToInt()
    val size = media?.let { matteSize(it.width, it.height, tools.videoSide) }
    val tooLong = seconds > MAX_MATTE_SECONDS
    val sizeNames = listOf(R.string.aibrowser_size_small, R.string.aibrowser_size_medium, R.string.aibrowser_size_large)
    AppDialog(onDismissRequest = { tools.videoSetup = null },
        title = { Text(stringResource(AiAction.Video.title), color = Am.OnDark) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.every_frame_of_this_clip_is),
                    color = Am.OnDark, fontSize = 14.sp)
                Row(Modifier.padding(top = 14.dp).fillMaxWidth().height(36.dp).clip(RoundedCornerShape(6.dp)).background(Am.PanelInset)) {
                    for ((side, name) in MatteSides.zip(sizeNames)) {
                        val on = side == tools.videoSide
                        Box(Modifier.weight(1f).padding(2.dp).heightIn(min = 32.dp).clip(RoundedCornerShape(5.dp)).background(if (on) Am.FieldHi else Color.Transparent)
                            .clickable { tools.videoSide = side }, Alignment.Center) {
                            Text(stringResource(R.string.aibrowser_size_option, stringResource(name), side.toString()), color = if (on) Am.Accent else Am.OnDark, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
                SubjectPicker(frame, media?.orientation ?: 0, tools.subject, stringResource(R.string.subject_hint_video)) { tools.subject = it }
                Text(
                    when {
                        tooLong -> pluralStringResource(R.plurals.aibrowser_too_long, MAX_MATTE_SECONDS / 60, (MAX_MATTE_SECONDS / 60).toString())
                        size == null -> stringResource(R.string.aibrowser_no_size)
                        else -> pluralStringResource(
                            if (seconds > LONG_MATTE_SECONDS) R.plurals.aibrowser_estimate_long else R.plurals.aibrowser_estimate, frames,
                            frames.toString(), size.first.toString(), size.second.toString(), (matteBytes(seconds, size.first, size.second) / 1_000_000 + 1).toString(),
                        )
                    },
                    Modifier.padding(top = 12.dp).height(54.dp), color = if (tooLong) Am.Warning else Am.Caption, fontSize = 12.sp, lineHeight = 17.sp,
                )
            }
        },
        confirmButton = {
            DialogPill(stringResource(R.string.start), enabled = !tooLong && size != null) { tools.apply(AiAction.Video, confirmed = true) }
        },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, editor = true) { tools.videoSetup = null } },
        containerColor = Am.Field)
}

@Composable
private fun missingBytes(model: app.absentmotion.ai.AiModel): Long =
    if (app.absentmotion.ai.AiModel.revision >= 0 && model.installed(LocalContext.current)) 0L else model.bytes

@Composable
internal fun AiStemsDialog(tools: AiTools) {
    if (tools.stemsSetup == null) return
    val missing = missingBytes(app.absentmotion.ai.AiModel.SoundSplit)
    AppDialog(onDismissRequest = { tools.stemsSetup = null },
        title = { Text(stringResource(AiAction.Stems.title), color = Am.OnDark) },
        text = {
            Column {
                Text(stringResource(R.string.split_sound_about), color = Am.OnDark, fontSize = 14.sp)
                if (missing > 0) Text(stringResource(R.string.ai_download_once, formatBytes(missing)), Modifier.padding(top = 8.dp), color = Am.Caption, fontSize = 12.sp, lineHeight = 17.sp)
            }
        },
        confirmButton = { DialogPill(stringResource(if (missing > 0) R.string.ai_download_and_start else R.string.start)) { tools.apply(AiAction.Stems, confirmed = true) } },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, editor = true) { tools.stemsSetup = null } },
        containerColor = Am.Field)
}

@Composable
internal fun AiDepthDialog(tools: AiTools) {
    if (tools.depthSetup == null) return
    val missing = missingBytes(app.absentmotion.ai.AiModel.Depth)
    AppDialog(onDismissRequest = { tools.depthSetup = null },
        title = { Text(stringResource(AiAction.Depth.title), color = Am.OnDark) },
        text = {
            Column {
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (look in app.absentmotion.ai.DepthLook.entries) AiChoice(look == tools.depthLook, stringResource(look.title), stringResource(look.hint)) { tools.depthLook = look }
                }
                if (missing > 0) Text(stringResource(R.string.ai_download_once, formatBytes(missing)), Modifier.padding(top = 8.dp), color = Am.Caption, fontSize = 12.sp, lineHeight = 17.sp)
            }
        },
        confirmButton = { DialogPill(stringResource(if (missing > 0) R.string.ai_download_and_start else R.string.start)) { tools.apply(AiAction.Depth, confirmed = true) } },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, editor = true) { tools.depthSetup = null } },
        containerColor = Am.Field)
}

@Composable
private fun AiChoice(on: Boolean, title: String, hint: String, pick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(if (on) Am.FieldHi else Am.PanelInset)
        .selectable(on, role = Role.RadioButton, onClick = pick).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(on, null, colors = RadioButtonDefaults.colors(selectedColor = Am.Accent, unselectedColor = Am.OnDark))
        Column(Modifier.padding(start = 10.dp)) {
            Text(title, color = if (on) Am.Accent else Am.OnDark, fontSize = 14.sp)
            Text(hint, color = Am.Caption, fontSize = 12.sp, lineHeight = 16.sp)
        }
    }
}

@Composable
internal fun AiNoiseDialog(tools: AiTools) {
    if (tools.noiseSetup == null) return
    val context = LocalContext.current
    val missing = if (app.absentmotion.ai.AiModel.revision >= 0 && app.absentmotion.ai.AiModel.Noise.installed(context)) 0L else app.absentmotion.ai.AiModel.Noise.bytes
    AppDialog(onDismissRequest = { tools.noiseSetup = null },
        title = { Text(stringResource(AiAction.Noise.title), color = Am.OnDark) },
        text = {
            Column {
                Text(stringResource(R.string.ai_noise_question), color = Am.OnDark, fontSize = 14.sp)
                Column(Modifier.padding(top = 12.dp).selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (source in NoiseSource.entries) AiChoice(source == tools.noiseSource, stringResource(source.title), stringResource(source.hint)) { tools.noiseSource = source }
                }
                Box(Modifier.padding(top = 8.dp)) {
                    EdgeSlider(stringResource(R.string.audio_param_amount), tools.noiseAmount, 0..100) { tools.noiseAmount = it }
                }
                Row(Modifier.padding(top = 4.dp).fillMaxWidth().height(44.dp).clip(RoundedCornerShape(6.dp)).background(Am.PanelInset).padding(3.dp).selectableGroup()) {
                    for ((fast, label) in listOf(false to R.string.ai_noise_quality, true to R.string.ai_noise_fast)) {
                        val on = tools.noiseFast == fast
                        Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(5.dp)).background(if (on) Am.FieldHi else Color.Transparent)
                            .selectable(on, role = Role.RadioButton) { tools.noiseFast = fast }, contentAlignment = Alignment.Center) {
                            Text(stringResource(label), color = if (on) Am.Accent else Am.OnDark, fontSize = 14.sp, maxLines = 1)
                        }
                    }
                }
                if (missing > 0) Text(stringResource(R.string.ai_download_once, formatBytes(missing)), color = Am.Caption, fontSize = 12.sp, lineHeight = 17.sp)
            }
        },
        confirmButton = { DialogPill(stringResource(if (missing > 0) R.string.ai_download_and_start else R.string.start)) { tools.apply(AiAction.Noise, confirmed = true) } },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, editor = true) { tools.noiseSetup = null } },
        containerColor = Am.Field)
}

@Composable
internal fun AiCutoutDialog(tools: AiTools, scene: Scene) {
    val layer = tools.cutoutSetup ?: return
    val context = LocalContext.current
    val bestInstalled = app.absentmotion.ai.AiModel.revision.let { app.absentmotion.ai.AiModel.Cutout.installed(context) }
    val size = formatBytes(app.absentmotion.ai.AiModel.Cutout.bytes)
    val mark = layer.backgroundMark
    val source = mark?.original ?: layer.node["fillImage"]
    val turn = (source?.let(scene::media) ?: mark?.media)?.orientation ?: 0
    val picture by produceState<ImageBitmap?>(null, source, turn) { value = source?.let { pickPicture(context, it, turn) } }
    LaunchedEffect(layer.id, bestInstalled) {
        tools.cutoutQuality = if (bestInstalled) CutoutQuality.Best else CutoutQuality.Standard
    }
    AppDialog(onDismissRequest = { tools.cutoutSetup = null },
        title = { Text(stringResource(R.string.ai_remove_background), color = Am.OnDark) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SubjectPicker(picture, turn, tools.subject, stringResource(R.string.subject_hint_photo)) { tools.subject = it }
                if (BestCutout.offered) CutoutQualityChoice(tools, size, bestInstalled)
                if (mark != null) DialogPill(stringResource(R.string.cutout_fix), Modifier.padding(top = 10.dp).fillMaxWidth(), primary = false, editor = true) { tools.fixCutout(layer.id) }
            }
        },
        confirmButton = {
            val needDownload = tools.cutoutQuality == CutoutQuality.Best && !bestInstalled
            DialogPill(stringResource(if (needDownload) R.string.ai_download_and_start else R.string.start)) { tools.apply(AiAction.Background, confirmed = true) }
        },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, editor = true) { tools.cutoutSetup = null } },
        containerColor = Am.Field)
}

@Composable
private fun CutoutQualityChoice(tools: AiTools, size: String, bestInstalled: Boolean) {
    val risk = Tier.risk(Feature.BestCutout)
    val downloaded = if (bestInstalled) CutoutQuality.Best else CutoutQuality.Standard
    val secondary = if (downloaded == CutoutQuality.Best) CutoutQuality.Standard else CutoutQuality.Best
    val selected = tools.cutoutQuality
    var showSecondary by remember(downloaded) { mutableStateOf(false) }
    val primary = if (selected == secondary) secondary else downloaded
    val other = if (primary == downloaded) secondary else downloaded
    Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Am.FieldHi)
                .clickable { tools.cutoutQuality = primary }.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(true, null, colors = RadioButtonDefaults.colors(selectedColor = Am.Accent, unselectedColor = Am.OnDark))
            if (risk != null && primary == CutoutQuality.Best) Icon(ExportIcons.Warning, null, Modifier.padding(start = 6.dp).size(16.dp), tint = Am.Warning)
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(stringResource(primary.title), color = Am.Accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(stringResource(primary.hint, size), color = Am.Caption, fontSize = 12.sp, lineHeight = 16.sp, maxLines = 2)
            }
        }
        Row(
            Modifier.clip(RoundedCornerShape(10.dp)).background(Am.PanelInset)
                .clickable {
                    if (!showSecondary) showSecondary = true
                    else tools.ask(risk.takeIf { other == CutoutQuality.Best }) { tools.cutoutQuality = other }
                }
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(other.title) + if (other == CutoutQuality.Best && !bestInstalled) " ($size)" else "",
                color = Am.Caption, fontSize = 12.sp,
            )
        }
        if (showSecondary) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Am.PanelInset)
                    .selectable(selected == other, role = Role.RadioButton) {
                        tools.ask(risk.takeIf { other == CutoutQuality.Best }) { tools.cutoutQuality = other }
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected == other, null, colors = RadioButtonDefaults.colors(selectedColor = Am.Accent, unselectedColor = Am.OnDark))
                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                    Text(stringResource(other.title), color = Am.OnDark, fontSize = 13.sp)
                    Text(stringResource(other.hint, size), color = Am.Caption, fontSize = 11.sp, lineHeight = 15.sp, maxLines = 2)
                }
            }
        }
    }
}

@Composable
internal fun AiEnhanceDialog(tools: AiTools, scene: Scene, onQuickSharpen: () -> Unit) {
    val layer = tools.enhanceSetup ?: return
    val context = LocalContext.current
    val media = layer.mediaFill?.uri?.let(scene::media)
    val options = tools.enhance
    val image = layer.mediaFill?.video == false
    val fits = media != null && if (image) app.absentmotion.ai.imageFits(media.width, media.height, options) else options.mode.fits(media.width, media.height)
    val seconds = if (image) 0.0 else media?.let(layer::matteSeconds) ?: 0.0
    val tooLong = !image && seconds > MAX_MATTE_SECONDS
    var help by remember { mutableStateOf<EnhanceMode?>(null) }
    var estimate by remember { mutableStateOf<String?>(null) }
    var cannot by remember { mutableStateOf(false) }
    val missing = options.models.filterNot { it.installed(context) }.sumOf { it.bytes }
    LaunchedEffect(options, layer, media) {
        estimate = null
        cannot = false
        if (media == null || !options.usesAi || !fits) return@LaunchedEffect
        val phone = AiDevice.phone(context)
        val gmac = (if (image) 1.0 else seconds * (media.fps ?: 30f)) * options.gmacPerFrame(media.width, media.height)
        aiEstimate(phone, gmac, AiDevice.measured(options.model, phone.usesGpu)).let { estimate = if (image) app.absentmotion.ai.imageEstimateText(it) else it.text; cannot = it.verdict == AiVerdict.Cannot }
        AiDevice.benchmark(context, options.model)?.let { rate -> aiEstimate(phone, gmac, rate).let { estimate = if (image) app.absentmotion.ai.imageEstimateText(it) else it.text; cannot = it.verdict == AiVerdict.Cannot } }
    }
    AppDialog(onDismissRequest = { tools.enhanceSetup = null },
        title = { Text(stringResource(R.string.ai_enhance), color = Am.OnDark) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Pills(listOf(false, true), options.cartoon, true, { stringResource(if (it) R.string.ai_enhance_anime else R.string.ai_enhance_realistic) }) { tools.enhance = options.copy(cartoon = it) }
                Text(stringResource(if (options.cartoon) R.string.ai_enhance_anime_hint else R.string.ai_enhance_realistic_hint), Modifier.padding(top = 4.dp, bottom = 8.dp).heightIn(min = (40f * androidx.compose.ui.platform.LocalDensity.current.fontScale).dp), color = Am.Caption, fontSize = 12.sp, lineHeight = 16.sp)
                if (image && app.absentmotion.platform.PlatformFeatures.desktop) {
                    Text(stringResource(R.string.ai_enhance_quality), color = Am.OnDark, fontSize = 14.sp)
                    Pills(listOf(false, true), options.max, true, { stringResource(if (it) R.string.ai_enhance_max else R.string.ai_enhance_standard) }) { tools.enhance = options.copy(max = it) }
                    Spacer(Modifier.height(8.dp))
                }
                Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (mode in EnhanceMode.entries.filter { it != EnhanceMode.Faces || app.absentmotion.platform.PlatformFeatures.aiFaces }) {
                        val on = mode == options.mode
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(if (on) Am.FieldHi else Am.PanelInset)
                            .selectable(on, role = Role.RadioButton) { tools.enhance = options.copy(mode = mode) }.padding(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(on, null, colors = RadioButtonDefaults.colors(selectedColor = Am.Accent, unselectedColor = Am.OnDark))
                                Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                    Text(stringResource(mode.title), color = if (on) Am.Accent else Am.OnDark, fontSize = 14.sp)
                                    Text(stringResource(if (image) mode.imageHint else mode.hint), color = Am.Caption, fontSize = 12.sp, lineHeight = 16.sp)
                                }
                                Box(Modifier.size(32.dp).clip(CircleShape).clickable { help = if (help == mode) null else mode }, Alignment.Center) {
                                    Box(Modifier.size(20.dp).border(1.5.dp, Am.OnDark, CircleShape), Alignment.Center) {
                                        Text("?", color = Am.OnDark, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                            if (help == mode) Text(stringResource(if (image) mode.imageHelp else mode.help), Modifier.padding(top = 6.dp), color = Am.OnDark, fontSize = 12.sp, lineHeight = 17.sp)
                        }
                    }
                }
                if (!image) Box(Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    if (options.mode == EnhanceMode.Sharpen) EnhanceSwitch(stringResource(R.string.ai_enhance_quick), options.quick) { tools.enhance = options.copy(quick = it) }
                }
                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    if (options.usesAi && !options.cartoon && !options.max) EnhanceSwitch(stringResource(R.string.ai_enhance_grain), options.grain) { tools.enhance = options.copy(grain = it) }
                }
                val note = when {
                    !options.usesAi -> stringResource(R.string.ai_enhance_quick_note)
                    media == null -> stringResource(R.string.aibrowser_no_size)
                    tooLong -> pluralStringResource(R.plurals.aibrowser_too_long, MAX_MATTE_SECONDS / 60, (MAX_MATTE_SECONDS / 60).toString())
                    !fits -> if (image) AiEnhance.imageCapText(options) else AiEnhance.capText(options.mode)
                    else -> listOfNotNull(estimate ?: stringResource(if (image) R.string.ai_checking_device else R.string.ai_checking_phone),
                        if (missing > 0) stringResource(R.string.ai_download_once, formatBytes(missing)) else null).joinToString("\n")
                }
                Row(Modifier.padding(top = 12.dp).heightIn(min = 40.dp)) {
                    if (options.usesAi && fits && !tooLong && cannot) Icon(ExportIcons.Warning, null, Modifier.padding(end = 6.dp).size(16.dp), tint = Am.Warning)
                    Text(note, color = if (!fits || tooLong || cannot) Am.Warning else Am.Caption, fontSize = 12.sp, lineHeight = 17.sp)
                }
            }
        },
        confirmButton = {
            DialogPill(
                stringResource(if (options.usesAi && missing > 0) R.string.ai_download_and_start else R.string.start),
                enabled = !options.usesAi || (fits && !tooLong && (!cannot || AiNative.loaded)),
            ) {
                if (options.usesAi) tools.apply(AiAction.Enhance, confirmed = true, struggles = cannot) else { tools.enhanceSetup = null; onQuickSharpen() }
            }
        },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, editor = true) { tools.enhanceSetup = null } },
        containerColor = Am.Field)
}

@Composable
private fun EnhanceSwitch(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.padding(top = 8.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = Am.OnDark, fontSize = 14.sp)
        app.absentmotion.ui.editor.panels.ThinSwitch(on, onChange = onChange)
    }
}

@Composable
internal fun AiProgressDialog(tools: AiTools) {
    RiskDialog(tools.risk, Am.OnDark, Am.Warning, Am.Field) { tools.risk = null; it?.proceed?.invoke() }
    if (tools.message.isEmpty()) return
    val action = tools.running
    app.absentmotion.ui.theme.ThemeFade.Hold(action != null)
    var reporting by remember { mutableStateOf(false) }
    if (reporting) app.absentmotion.ui.home.ReportDialog(tools.message) { reporting = false }
    AppDialog(onDismissRequest = { if (action == null) tools.dismiss() },
        properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = action == null),
        title = { Text((action ?: tools.last)?.let { stringResource(if (it == AiAction.Smooth) R.string.smooth_clip else it.title) } ?: stringResource(R.string.ai), color = Am.OnDark) },
        text = {
            Column(if (action != null) Modifier.keepScreenOn() else Modifier) {
                Text(tools.message, color = Am.OnDark, fontSize = 14.sp)
                if (action == null && tools.retry != null) DialogPill(stringResource(R.string.report_button), Modifier.padding(top = 12.dp), primary = false, editor = true) { reporting = true }
                if (action != null) {
                    Spacer(Modifier.height(16.dp))
                    LinearProgressIndicator(progress = { tools.progress }, Modifier.fillMaxWidth(), color = Am.Accent)
                }
            }
        },
        confirmButton = {
            DialogPill(stringResource(if (action != null) R.string.cancel else if (tools.retry != null) R.string.aibrowser_retry else R.string.ok), primary = action == null, editor = true) {
                if (action != null) tools.cancel() else tools.retry?.let(tools::apply) ?: tools.dismiss()
            }
        },
        dismissButton = { if (action == null && tools.retry != null) DialogPill(stringResource(R.string.cancel), primary = false, editor = true, onClick = tools::dismiss) },
        containerColor = Am.Field)
}

@Composable
internal fun AiSmoothDialog(tools: AiTools, scene: Scene) {
    val layer = tools.smoothSetup ?: return
    var help by remember { mutableStateOf(false) }
    val previous = layer.aiMarks.firstOrNull { it.kind == AiKind.Smooth }
    val media = previous?.media ?: layer.mediaFill?.uri?.let(scene::media)
    val source = layer.smoothSource(previous)
    val s = tools.smoothing
    val plan = media?.let { smoothPlan(source, it, scene.fps, s) }
    val tooLong = plan != null && (plan.seconds > MAX_MATTE_SECONDS || plan.frames > MAX_SMOOTH_FRAMES)
    val ai = s.method == FrameInterpolation.Ai
    val estimate = if (ai && plan != null) app.absentmotion.ui.export.aiSmoothEstimate(
        AiSmooth.gmac(s.level, plan.frames.toDouble(), media.width, media.height), s.level) else null
    val cannot = estimate?.verdict == AiVerdict.Cannot
    val download = ai && !AiSmooth.installed(LocalContext.current, s.level)
    AppDialog(onDismissRequest = { tools.smoothSetup = null },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.smooth_clip), color = Am.OnDark)
                Box(Modifier.size(36.dp).clickable { help = true }, Alignment.Center) {
                    Icon(app.absentmotion.ui.export.ExportIcons.Help, stringResource(R.string.export_what_is, stringResource(R.string.smooth_clip)), Modifier.size(20.dp), tint = Am.Caption)
                    HoldName(stringResource(R.string.export_what_is, stringResource(R.string.smooth_clip)))
                }
            }
        },
        text = {
            Column {
                Text(stringResource(R.string.smooth_intro), color = Am.OnDark, fontSize = 14.sp)
                Text(stringResource(R.string.smooth_method), Modifier.padding(top = 12.dp), color = Am.Caption, fontSize = 12.sp)
                Pills(FrameInterpolation.entries, s.method, true, { stringResource(it.label) },
                    risk = { Tier.risk(Feature.AiSmooth).takeIf { _ -> it == FrameInterpolation.Ai } ?: Tier.risk(Feature.FlowHigh).takeIf { _ -> it == FrameInterpolation.Flow && s.level == SmoothLevel.High } },
                    ask = tools::ask) { tools.smoothing = s.copy(method = it) }
                Pills(SmoothLevel.entries, s.level, s.method != FrameInterpolation.Off, { stringResource(it.label) },
                    risk = { Tier.risk(Feature.FlowHigh).takeIf { _ -> s.method == FrameInterpolation.Flow && it == SmoothLevel.High } }, ask = tools::ask) { tools.smoothing = s.copy(level = it) }
                Text(stringResource(R.string.export_motion_blur), Modifier.padding(top = 12.dp), color = Am.Caption, fontSize = 12.sp)
                Pills(MotionBlur.entries, s.blur, true, { stringResource(it.label) }) { tools.smoothing = s.copy(blur = it) }
                Text(
                    when {
                        media == null -> stringResource(R.string.ai_video_missing)
                        plan != null && plan.seconds > MAX_MATTE_SECONDS -> stringResource(R.string.ai_clip_too_long, (MAX_MATTE_SECONDS / 60).toString())
                        tooLong -> stringResource(R.string.smooth_too_many_frames, MAX_SMOOTH_FRAMES.toString())
                        plan == null -> stringResource(R.string.smooth_nothing)
                        else -> pluralStringResource(R.plurals.smooth_estimate, plan.frames, plan.frames.toString(), plan.fps.toString(),
                            plan.width.toString(), plan.height.toString(), (plan.bytes / 1_000_000 + 1).toString())
                    },
                    Modifier.padding(top = 12.dp).height(54.dp), color = if (plan == null || tooLong) Am.Warning else Am.Caption, fontSize = 12.sp, lineHeight = 17.sp,
                )
                if (ai && plan != null && !tooLong) Row(Modifier.padding(top = 4.dp)) {
                    if (cannot) Icon(ExportIcons.Warning, null, Modifier.padding(end = 6.dp).size(16.dp), tint = Am.Warning)
                    Text(app.absentmotion.ui.export.aiSmoothNote(estimate, s.level, clip = true), color = if (cannot) Am.Warning else Am.Caption, fontSize = 12.sp, lineHeight = 17.sp)
                }
            }
        },
        confirmButton = {
            DialogPill(stringResource(if (download) R.string.ai_download_and_start else R.string.start), enabled = plan != null && !tooLong && (!cannot || AiNative.loaded)) {
                tools.apply(AiAction.Smooth, confirmed = true, struggles = cannot)
            }
        },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, editor = true) { tools.smoothSetup = null } },
        containerColor = Am.Field)
    if (help) AppDialog(onDismissRequest = { help = false },
        title = { Text(stringResource(R.string.export_interpolation), color = Am.OnDark) },
        text = { SmoothingHelp(Am.OnDark, Modifier.heightIn(max = 420.dp)) },
        confirmButton = { DialogPill(stringResource(R.string.ok)) { help = false } },
        containerColor = Am.Field)
}

@Composable
internal fun <T> Pills(options: List<T>, selected: T, enabled: Boolean, label: @Composable (T) -> String, risk: (T) -> Risk? = { null },
                      ask: (Risk?, () -> Unit) -> Unit = { _, go -> go() }, onPick: (T) -> Unit) {
    Row(Modifier.padding(top = 6.dp).fillMaxWidth().heightIn(min = 36.dp).alpha(if (enabled) 1f else 0.4f).clip(RoundedCornerShape(6.dp)).background(Am.PanelInset)) {
        for (option in options) {
            val on = option == selected
            Box(Modifier.weight(1f).padding(2.dp).heightIn(min = 32.dp).clip(RoundedCornerShape(5.dp)).background(if (on) Am.FieldHi else Color.Transparent)
                .clickable(enabled = enabled) { if (!on) ask(risk(option)) { onPick(option) } }, Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (risk(option) != null) Icon(ExportIcons.Warning, null, Modifier.padding(end = 3.dp).size(12.dp), tint = Am.Warning)
                    Text(label(option), color = if (on) Am.Accent else Am.OnDark, fontSize = 12.sp, lineHeight = 13.sp, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
        }
    }
}
