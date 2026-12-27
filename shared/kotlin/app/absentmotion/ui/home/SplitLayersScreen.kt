package app.absentmotion.ui.home

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.ai.SPLIT_PART_TINTS
import app.absentmotion.ai.SplitEditSession
import app.absentmotion.ai.SplitLayers
import app.absentmotion.ai.SplitPreview
import app.absentmotion.ai.SplitResult
import app.absentmotion.export.formatBytes
import app.absentmotion.platform.LocalContext
import app.absentmotion.platform.PlatformFeatures
import app.absentmotion.platform.previewWheel
import app.absentmotion.platform.rememberMediaPicker
import app.absentmotion.tools.Compressed
import app.absentmotion.tools.PickedMedia
import app.absentmotion.tools.readPicked
import app.absentmotion.tools.saveToGallery
import app.absentmotion.ui.editor.ChromeIcons
import app.absentmotion.ui.editor.DrawingIcons
import app.absentmotion.ui.editor.panels.ThinSlider
import app.absentmotion.ui.editor.rightClick
import app.absentmotion.ui.editor.rightClickAt
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Motion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.exp
import kotlin.math.roundToInt

internal class SplitSource(val uri: String, val rotation: Int, val name: String, val layerId: Long? = null)

private sealed interface SplitStep {
    data object Ready : SplitStep
    data class Running(val percent: Int) : SplitStep
    data class Done(val result: SplitResult) : SplitStep
    data class Failed(val message: String) : SplitStep
}

private sealed interface SplitModelState {
    data object Ready : SplitModelState
    data object Missing : SplitModelState
    data class Getting(val percent: Int) : SplitModelState
    data class Failed(val message: String) : SplitModelState
}

@Composable
internal fun SplitLayersScreen(start: SplitSource?, onAdd: (suspend (SplitSource, List<Pair<String, File>>) -> Unit)?, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var source by remember { mutableStateOf(start) }
    var unreadable by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<PickedMedia?>(null) }
    var step by remember { mutableStateOf<SplitStep>(SplitStep.Ready) }
    var job by remember { mutableStateOf<Job?>(null) }
    var installJob by remember { mutableStateOf<Job?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var keep by remember { mutableStateOf(emptySet<Int>()) }
    var shown by remember { mutableStateOf<Int?>(null) }
    var adding by remember { mutableStateOf(false) }
    var editSession by remember { mutableStateOf<SplitEditSession?>(null) }
    var openingEdit by remember { mutableStateOf(false) }
    var committingEdit by remember { mutableStateOf(false) }
    var editAddMode by remember { mutableStateOf(true) }
    var editBrushSize by remember { mutableFloatStateOf(0.055f) }
    val done = step as? SplitStep.Done
    DisposableEffect(Unit) { onDispose { (step as? SplitStep.Done)?.result?.discard() } }
    fun startEdit(part: Int) {
        val current = step as? SplitStep.Done ?: return
        val from = source ?: return
        if (openingEdit || committingEdit || adding || job != null || part !in current.result.parts.indices) return
        openingEdit = true
        scope.launch {
            try {
                val opened = withContext(Dispatchers.Default) { SplitEditSession.open(current.result, from.rotation, part) }
                editAddMode = true
                editSession = opened
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Toast.makeText(context, e.message ?: e.javaClass.simpleName, Toast.LENGTH_LONG).show()
            } finally {
                openingEdit = false
            }
        }
    }
    val picker = rememberMediaPicker(imageOnly = true) { uri ->
        if (uri != null) scope.launch {
            val media = readPicked(context, uri)?.takeIf { !it.source.video }
            picked = media
            unreadable = media == null
            if (media != null) {
                (step as? SplitStep.Done)?.result?.discard()
                step = SplitStep.Ready
                source = SplitSource(media.uri.toString(), media.rotation, media.name)
            }
        }
    }
    val model = SplitLayers.model
    val revision = app.absentmotion.ai.AiModel.revision
    var modelState by remember(revision) {
        mutableStateOf<SplitModelState>(if (model.installed(context)) SplitModelState.Ready else SplitModelState.Missing)
    }
    val modelReady = modelState == SplitModelState.Ready
    fun installModel() {
        if (installJob != null) return
        modelState = SplitModelState.Getting(0)
        installJob = scope.launch {
            modelState = try {
                val bundled = withContext(Dispatchers.IO) {
                    app.absentmotion.ai.BundledModels.install(context, model) { p ->
                        val pct = (p * 100).toInt().coerceIn(0, 100)
                        scope.launch { if (installJob != null && modelState is SplitModelState.Getting) modelState = SplitModelState.Getting(pct) }
                    }
                }
                if (!bundled && !model.installed(context)) {
                    withContext(Dispatchers.IO) {
                        model.download(context) { p ->
                            val pct = (p * 100).toInt().coerceIn(0, 100)
                            scope.launch { if (installJob != null && modelState is SplitModelState.Getting) modelState = SplitModelState.Getting(pct) }
                        }
                    }
                }
                if (model.installed(context)) SplitModelState.Ready else SplitModelState.Missing
            } catch (e: CancellationException) {
                modelState = SplitModelState.Missing
                throw e
            } catch (e: Exception) {
                SplitModelState.Failed(e.message ?: context.getString(R.string.ai_model_download_failed))
            } finally {
                installJob = null
            }
        }
    }
    fun run(next: Int) {
        val from = source ?: return
        if (job != null || !modelReady) return
        (step as? SplitStep.Done)?.result?.discard()
        attempt = next
        step = SplitStep.Running(0)
        job = scope.launch {
            step = try {
                val result = SplitLayers.run(context, from.uri, next) { p -> withContext(Dispatchers.Main) { step = SplitStep.Running((p * 100).toInt()) } }
                keep = result.parts.indices.toSet()
                shown = null
                if (result.parts.size < 2) { result.discard(); SplitStep.Failed(context.getString(R.string.split_none)) } else SplitStep.Done(result)
            } catch (e: CancellationException) {
                step = SplitStep.Ready
                throw e
            } catch (e: Exception) {
                SplitStep.Failed(e.message ?: e.javaClass.simpleName)
            } finally {
                job = null
            }
        }
    }
    val running = step is SplitStep.Running
    val activeEdit = editSession
    val kept = done?.result?.parts?.filterIndexed { i, _ -> i in keep }.orEmpty()
    ToolSheet(
        stringResource(R.string.split_layers_title),
        { if (activeEdit != null) { if (!committingEdit) editSession = null } else if (installJob != null) installJob?.cancel() else if (running) job?.cancel() else if (!adding && !openingEdit) onClose() },
        scrollable = activeEdit == null,
        bottom = {
            Column(Modifier.fillMaxWidth().background(Am.Card).padding(16.dp)) {
                if (activeEdit != null) {
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        BigButton(stringResource(R.string.cancel), Modifier.weight(1f), primary = false, enabled = !committingEdit) { editSession = null }
                        BigButton(stringResource(R.string.done), Modifier.weight(1f), enabled = !committingEdit) {
                            committingEdit = true
                            scope.launch {
                                try {
                                    val updated = withContext(Dispatchers.Default) { activeEdit.commit() }
                                    step = SplitStep.Done(updated)
                                    editSession = null
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    Toast.makeText(context, e.message ?: e.javaClass.simpleName, Toast.LENGTH_LONG).show()
                                } finally {
                                    committingEdit = false
                                }
                            }
                        }
                    }
                } else when (val s = step) {
                    is SplitStep.Running -> {
                        Text(stringResource(R.string.split_running, s.percent), color = Am.Navy, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        LinearProgressIndicator(progress = { s.percent / 100f }, Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 12.dp).clip(RoundedCornerShape(4.dp)), color = Am.Accent, trackColor = Am.Navy.copy(alpha = 0.12f))
                        BigButton(stringResource(R.string.cancel), Modifier.fillMaxWidth(), primary = false) { job?.cancel() }
                    }
                    is SplitStep.Done -> Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        BigButton(stringResource(R.string.split_try_again), Modifier.weight(1f), primary = false, enabled = !adding && !openingEdit) { run(attempt + 1) }
                        BigButton(stringResource(if (onAdd != null) R.string.split_add_all else R.string.split_save_all, kept.size), Modifier.weight(1f), HomeIcons.Plus, enabled = kept.isNotEmpty() && !adding && !openingEdit) {
                            val from = source ?: return@BigButton
                            adding = true
                            scope.launch {
                                try {
                                    val files = kept.map { it.name to it.file }
                                    if (onAdd != null) onAdd(from, files)
                                    else {
                                        withContext(Dispatchers.IO) { files.forEach { (_, f) -> saveToGallery(context, Compressed(f, "image/png", false)) } }
                                        Toast.makeText(context, context.getString(R.string.compress_saved), Toast.LENGTH_SHORT).show()
                                    }
                                    if (onAdd != null) onClose()
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    Toast.makeText(context, e.message ?: e.javaClass.simpleName, Toast.LENGTH_LONG).show()
                                } finally {
                                    adding = false
                                }
                            }
                        }
                    }
                    else -> {
                        if (s is SplitStep.Failed) Text(s.message, Modifier.padding(bottom = 10.dp), color = Am.Accent, fontSize = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        BigButton(stringResource(R.string.start), Modifier.fillMaxWidth(), enabled = modelReady && source != null) { run(if (s is SplitStep.Failed) attempt + 1 else attempt) }
                    }
                }
            }
        },
    ) {
        if (activeEdit != null) {
            SplitPartEditor(
                session = activeEdit,
                addMode = editAddMode,
                brushSize = editBrushSize,
                onAddModeChange = { editAddMode = it },
                onBrushSizeChange = { editBrushSize = it },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.split_layers_about), color = Am.HomeDim, fontSize = 15.sp, lineHeight = 20.sp)
            Spacer(Modifier.height(12.dp))
            if (!modelReady) {
                SplitModelCard(modelState, model.bytes, ::installModel) { installJob?.cancel() }
                Spacer(Modifier.height(12.dp))
            }
            if (start == null) PickCard(picked, unreadable, modelReady && !running && !adding && !openingEdit, R.string.split_pick) { picker.launch() }
            val from = source
            val result = done?.result
            if (from != null && result != null) {
                SplitPartsView(
                    result = result,
                    rotation = from.rotation,
                    keep = keep,
                    shown = shown,
                    onKeep = { i -> keep = if (i in keep) keep - i else keep + i },
                    onSelect = { shown = it },
                    onEdit = if (!adding && !running && !openingEdit) ::startEdit else null,
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SplitModelCard(state: SplitModelState, bytes: Long, onGet: () -> Unit, onCancel: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Am.Card).padding(16.dp)) {
        Text(stringResource(R.string.ai_model_split), color = Am.Navy, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.ai_download_once, formatBytes(bytes)), color = Am.HomeDim, fontSize = 14.sp, lineHeight = 18.sp)
        Spacer(Modifier.height(12.dp))
        when (state) {
            is SplitModelState.Getting -> Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.downloader_engine_getting, state.percent), color = Am.Navy, fontSize = 15.sp, maxLines = 1)
                    Text(stringResource(R.string.cancel), Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onCancel).padding(horizontal = 8.dp, vertical = 4.dp), color = Am.Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                LinearProgressIndicator(
                    progress = { state.percent / 100f },
                    Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(4.dp)),
                    color = Am.Accent,
                    trackColor = Am.Navy.copy(alpha = 0.12f),
                )
            }
            else -> BigButton(stringResource(R.string.downloader_engine_get), Modifier.fillMaxWidth(), HomeIcons.Download, onClick = onGet)
        }
        if (state is SplitModelState.Failed) Text(state.message, Modifier.padding(top = 8.dp), color = Am.Accent, fontSize = 14.sp, lineHeight = 18.sp)
    }
}

private data class SplitDisplay(val part: Int?, val keep: Set<Int>?, val image: ImageBitmap)

@Composable
internal fun SplitPartsView(
    result: SplitResult,
    rotation: Int,
    keep: Set<Int>,
    shown: Int?,
    onKeep: (Int) -> Unit,
    onSelect: (Int?) -> Unit,
    onEdit: ((Int) -> Unit)? = null,
) {
    val preview by produceState(if (Math.floorMod(rotation, 360) == 0) result.preview else null, result, rotation) {
        value = if (result.preview != null && Math.floorMod(rotation, 360) == 0) result.preview
        else withContext(Dispatchers.Default) { (result.preview ?: SplitLayers.buildPreview(result)).turned(rotation) }
    }
    val active = preview
    if (active != null) {
        val currentShown by rememberUpdatedState(shown)
        val currentOnSelect by rememberUpdatedState(onSelect)
        val partCache = remember(active) {
            object : LinkedHashMap<Int, ImageBitmap>(6, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, ImageBitmap>?) = size > 4
            }
        }
        var overviewCache by remember(active) { mutableStateOf<Pair<Set<Int>, ImageBitmap>?>(null) }
        var displayed by remember(active) { mutableStateOf<SplitDisplay?>(null) }
        LaunchedEffect(active, shown, keep) {
            val sel = shown
            if (sel == null) {
                val keepSnapshot = keep.toSet()
                val cached = overviewCache?.takeIf { it.first == keepSnapshot }?.second
                val img = cached ?: withContext(Dispatchers.Default) {
                    val px = active.overviewPixels(keepSnapshot)
                    Bitmap.createBitmap(px, active.width, active.height, Bitmap.Config.ARGB_8888).asImageBitmap()
                }.also { overviewCache = keepSnapshot to it }
                displayed = SplitDisplay(null, keepSnapshot, img)
            } else {
                val cached = partCache[sel]
                val img = cached ?: withContext(Dispatchers.Default) {
                    val px = active.partPixels(sel)
                    Bitmap.createBitmap(px, active.width, active.height, Bitmap.Config.ARGB_8888).asImageBitmap()
                }.also { partCache[sel] = it }
                displayed = SplitDisplay(sel, null, img)
            }
        }
        val selectedPart = shown?.let { result.parts.getOrNull(it) }
        val allLabel = stringResource(R.string.split_show_all)
        Row(
            Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Crossfade(selectedPart?.name ?: allLabel, Modifier.weight(1f), animationSpec = tween(Motion.FastMs), label = "split-heading") { title ->
                Text(title, color = Am.Navy, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            if (selectedPart != null) {
                Text(
                    allLabel,
                    Modifier.clip(RoundedCornerShape(50))
                        .background(Am.Card)
                        .border(1.dp, Am.HomeLine, RoundedCornerShape(50))
                        .handCursor()
                        .clickable(role = Role.Button) { onSelect(null) }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    color = Am.Navy, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                )
            } else {
                Text(
                    stringResource(R.string.split_tap_part),
                    color = Am.HomeDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val ratio = active.width.toFloat() / active.height
            val width = minOf(maxWidth, 500.dp * ratio)
            val height = width / ratio
            val label = selectedPart?.name ?: allLabel
            var previewMenu by remember(active) { mutableStateOf<Pair<Int, IntOffset>?>(null) }
            var previewSize by remember { mutableStateOf(IntSize.Zero) }
            val currentOnEdit by rememberUpdatedState(onEdit)
            Box(
                Modifier.width(width).height(height)
                    .testTag("split-preview")
                    .onSizeChanged { previewSize = it }
                    .clip(RoundedCornerShape(12.dp))
                    .splitCheckerboard(8.dp, Am.homeIsLight)
                    .border(1.dp, Am.HomeLine, RoundedCornerShape(12.dp))
                    .handCursor()
                    .semantics { contentDescription = label }
                    .then(if (PlatformFeatures.desktop && onEdit != null) Modifier.rightClickAt { offset ->
                        if (previewSize.width > 0 && previewSize.height > 0) {
                            val picked = active.partAt(offset.x / previewSize.width, offset.y / previewSize.height)
                            if (picked != null && picked < result.parts.size) previewMenu = picked to IntOffset(offset.x.roundToInt(), offset.y.roundToInt())
                        }
                    } else Modifier)
                    .pointerInput(active) {
                        detectTapGestures(
                            onTap = { offset ->
                                val picked = active.partAt(offset.x / size.width, offset.y / size.height)
                                currentOnSelect(if (picked == null || picked == currentShown) null else picked)
                            },
                            onLongPress = if (!PlatformFeatures.desktop) { offset ->
                                val edit = currentOnEdit ?: return@detectTapGestures
                                val picked = active.partAt(offset.x / size.width, offset.y / size.height)
                                if (picked != null && picked < result.parts.size) previewMenu = picked to IntOffset(offset.x.roundToInt(), offset.y.roundToInt())
                            } else null,
                        )
                    },
            ) {
                Crossfade(displayed, animationSpec = tween(Motion.FastMs), label = "split-preview") { frame ->
                    if (frame != null) Image(frame.image, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                }
                val anchor = previewMenu?.second ?: IntOffset.Zero
                Box(Modifier.align(androidx.compose.ui.AbsoluteAlignment.TopLeft).absoluteOffset { anchor }.size(1.dp)) {
                    RefMenu(previewMenu != null, { previewMenu = null }, Am.Card, RoundedCornerShape(14.dp), Modifier.width(160.dp)) {
                        val editPart = previewMenu?.first
                        if (editPart != null && currentOnEdit != null) {
                            MenuRow(stringResource(R.string.history_edit), HomeIcons.Pencil, { previewMenu = null; currentOnEdit?.invoke(editPart) })
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
    val rowState = rememberLazyListState()
    val density = androidx.compose.ui.platform.LocalDensity.current
    LaunchedEffect(shown, result.parts.size) {
        val target = shown ?: return@LaunchedEffect
        if (target !in result.parts.indices) return@LaunchedEffect
        val itemPx = with(density) { 84.dp.roundToPx() }
        val viewport = rowState.layoutInfo.viewportSize.width
        val centerOffset = if (viewport > itemPx) -((viewport - itemPx) / 2) else 0
        rowState.animateScrollToItem(target + 1, centerOffset)
    }
    LazyRow(
        modifier = Modifier.testTag("split-parts-row"),
        state = rowState,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "all") {
            PartTile(stringResource(R.string.split_show_all), null, shown == null, null) { onSelect(null) }
        }
        itemsIndexed(result.parts, key = { i, _ -> i }) { i, part ->
            PartTile(part.name, part.thumb, shown == i, i in keep, onKeep = { onKeep(i) }, onEdit = onEdit?.let { { it(i) } }) { onSelect(if (shown == i) null else i) }
        }
    }
}

internal class SplitEditView(val session: SplitEditSession) {
    private val canvasBitmap = Bitmap.createBitmap(session.displayWidth, session.displayHeight, Bitmap.Config.ARGB_8888)
    var editTick by mutableIntStateOf(0)
    var image by mutableStateOf(run {
        canvasBitmap.setPixels(session.displayPixels, 0, session.displayWidth, 0, 0, session.displayWidth, session.displayHeight)
        canvasBitmap.asImageBitmap()
    })
        private set
    var zoom by mutableFloatStateOf(1f)
    var pan by mutableStateOf(Offset.Zero)
    var spaceHeld by mutableStateOf(false)
    var cursorPos by mutableStateOf<Offset?>(null)
    var panning by mutableStateOf(false)
    var addMode = true
    var brushSize = 0.055f

    fun refresh() {
        if (editTick > 0) {
            canvasBitmap.setPixels(session.displayPixels, 0, session.displayWidth, 0, 0, session.displayWidth, session.displayHeight)
            image = canvasBitmap.asImageBitmap()
        }
    }

    fun drawnRect(cw: Float, ch: Float): Rect {
        if (cw <= 0f || ch <= 0f) return Rect.Zero
        val fit = minOf(cw / session.displayWidth, ch / session.displayHeight)
        val dw = session.displayWidth * fit * zoom
        val dh = session.displayHeight * fit * zoom
        val left = cw * 0.5f + pan.x - dw * 0.5f
        val top = ch * 0.5f + pan.y - dh * 0.5f
        return Rect(left, top, left + dw, top + dh)
    }

    fun zoomAndPan(at: Offset, zoomChange: Float, panDelta: Offset, cw: Float, ch: Float) {
        if (cw <= 0f || ch <= 0f) return
        val fit = minOf(cw / session.displayWidth, ch / session.displayHeight)
        val baseW = session.displayWidth * fit
        val baseH = session.displayHeight * fit
        val nextZoom = (zoom * zoomChange).coerceIn(1f, 12f)
        val ratio = nextZoom / zoom
        val center = Offset(cw * 0.5f, ch * 0.5f)
        val rawPan = (pan - (at - center)) * ratio + (at - center) + panDelta
        val limitX = maxOf(0f, baseW * nextZoom * 0.5f) + cw * 0.15f
        val limitY = maxOf(0f, baseH * nextZoom * 0.5f) + ch * 0.15f
        zoom = nextZoom
        pan = if (nextZoom <= 1.001f) Offset.Zero else Offset(rawPan.x.coerceIn(-limitX, limitX), rawPan.y.coerceIn(-limitY, limitY))
    }
}

internal suspend fun PointerInputScope.splitEditGestures(view: SplitEditView) {
    val session = view.session
    awaitEachGesture {
        var first = awaitPointerEvent(PointerEventPass.Initial)
        while (first.type != PointerEventType.Press) {
            if (first.type == PointerEventType.Move) view.cursorPos = first.changes.firstOrNull()?.position
            else if (first.type == PointerEventType.Exit) view.cursorPos = null
            first = awaitPointerEvent(PointerEventPass.Initial)
        }
        val cw = size.width.toFloat()
        val ch = size.height.toFloat()
        var navigating = first.buttons.isTertiaryPressed || (view.spaceHeld && first.buttons.isPrimaryPressed) ||
            first.changes.count { it.pressed && it.type == PointerType.Touch } > 1
        view.panning = navigating
        var strokeActive = false
        var prevNorm: Pair<Float, Float>? = null
        var lastDrawMs = 0L
        fun toNorm(p: Offset): Pair<Float, Float>? {
            val r = view.drawnRect(cw, ch)
            if (r.width <= 0f || r.height <= 0f) return null
            return ((p.x - r.left) / r.width) to ((p.y - r.top) / r.height)
        }
        if (navigating) {
            first.changes.forEach { it.consume() }
        } else if (first.changes.isNotEmpty()) {
            val startPos = first.changes.first().position
            view.cursorPos = startPos
            val startNorm = toNorm(startPos)
            if (startNorm != null) {
                session.beginStroke()
                strokeActive = true
                prevNorm = startNorm
                session.paintSegment(startNorm.first, startNorm.second, startNorm.first, startNorm.second, view.brushSize, view.addMode)
                view.editTick++
                lastDrawMs = first.changes.first().uptimeMillis
            }
            first.changes.forEach { it.consume() }
        }
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val pressed = event.changes.filter { it.pressed }
            val wantNav = navigating || event.buttons.isTertiaryPressed ||
                pressed.count { it.type == PointerType.Touch } > 1
            if (wantNav && !navigating) {
                navigating = true
                view.panning = true
                if (strokeActive) {
                    session.abortStroke()
                    strokeActive = false
                    prevNorm = null
                    view.editTick++
                }
            }
            if (navigating) {
                val centroid = event.calculateCentroid(useCurrent = false)
                if (centroid.isSpecified) view.zoomAndPan(centroid, event.calculateZoom(), event.calculatePan(), cw, ch)
                event.changes.forEach { it.consume() }
            } else if (strokeActive) {
                val active = pressed.firstOrNull() ?: event.changes.firstOrNull()
                if (active != null && active.pressed) {
                    view.cursorPos = active.position
                    active.historical.forEach { h ->
                        val nextNorm = toNorm(h.position)
                        val prev = prevNorm
                        if (prev != null && nextNorm != null) {
                            session.paintSegment(prev.first, prev.second, nextNorm.first, nextNorm.second, view.brushSize, view.addMode)
                            prevNorm = nextNorm
                        }
                    }
                    val nextNorm = toNorm(active.position)
                    val prev = prevNorm
                    if (prev != null && nextNorm != null) {
                        session.paintSegment(prev.first, prev.second, nextNorm.first, nextNorm.second, view.brushSize, view.addMode)
                        prevNorm = nextNorm
                    }
                    if (active.uptimeMillis - lastDrawMs >= 20L) {
                        view.editTick++
                        lastDrawMs = active.uptimeMillis
                    }
                    active.consume()
                }
            }
        } while (pressed.isNotEmpty())
        view.panning = false
        if (strokeActive) {
            session.finishStroke()
            view.editTick++
        }
        if (!PlatformFeatures.desktop) view.cursorPos = null
    }
}

internal fun DrawScope.drawSplitEdit(view: SplitEditView) {
    val r = view.drawnRect(size.width, size.height)
    if (r.width >= 1f && r.height >= 1f) {
        drawImage(
            view.image,
            dstOffset = IntOffset(r.left.roundToInt(), r.top.roundToInt()),
            dstSize = IntSize(r.width.roundToInt().coerceAtLeast(1), r.height.roundToInt().coerceAtLeast(1)),
        )
        val at = view.cursorPos
        if (at != null && !view.panning) {
            val radius = view.brushSize * minOf(r.width, r.height) * 0.5f
            drawCircle(Color.Black.copy(alpha = 0.55f), radius = radius + 1.dp.toPx(), center = at, style = Stroke(2.dp.toPx()))
            drawCircle(Color.White.copy(alpha = 0.9f), radius = radius, center = at, style = Stroke(1.5.dp.toPx()))
        }
    }
}

@Composable
internal fun SplitPartEditor(
    session: SplitEditSession,
    addMode: Boolean,
    brushSize: Float,
    onAddModeChange: (Boolean) -> Unit,
    onBrushSizeChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val part = checkNotNull(session.result).parts[session.partIndex]
    val tint = Color(SPLIT_PART_TINTS[session.partIndex % SPLIT_PART_TINTS.size])
    val view = remember(session) { SplitEditView(session) }
    LaunchedEffect(session, view.editTick) { view.refresh() }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val focusRequester = remember { FocusRequester() }
    if (PlatformFeatures.desktop) LaunchedEffect(session) { runCatching { focusRequester.requestFocus() } }
    view.addMode = addMode
    view.brushSize = brushSize

    Column(
        modifier
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.key == Key.Spacebar) {
                    view.spaceHeld = event.type == KeyEventType.KeyDown
                    true
                } else false
            },
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).clip(CircleShape).background(tint))
            Spacer(Modifier.width(8.dp))
            Text(part.name, Modifier.weight(1f), color = Am.Navy, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            EditorIconButton(ChromeIcons.Undo, stringResource(R.string.draw_undo), session.canUndo) { if (session.undo()) view.editTick++ }
            Spacer(Modifier.width(4.dp))
            EditorIconButton(ChromeIcons.Redo, stringResource(R.string.draw_redo), session.canRedo) { if (session.redo()) view.editTick++ }
        }
        Box(
            Modifier.weight(1f).fillMaxWidth()
                .testTag("split-edit-canvas")
                .onSizeChanged { canvasSize = it }
                .clip(RoundedCornerShape(12.dp))
                .clipToBounds()
                .splitCheckerboard(8.dp, Am.homeIsLight)
                .border(1.dp, Am.HomeLine, RoundedCornerShape(12.dp))
                .then(if (PlatformFeatures.desktop) previewWheel { delta, at, _, _, _ ->
                    view.zoomAndPan(at, exp(-delta.y * 0.12f), Offset.Zero, canvasSize.width.toFloat(), canvasSize.height.toFloat())
                } else Modifier)
                .pointerInput(session) { splitEditGestures(view) },
        ) {
            Canvas(Modifier.fillMaxSize()) { drawSplitEdit(view) }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            EditorModePill(stringResource(R.string.palette_add), selected = addMode, modifier = Modifier.weight(1f)) { onAddModeChange(true) }
            EditorModePill(stringResource(R.string.draw_erase), selected = !addMode, modifier = Modifier.weight(1f)) { onAddModeChange(false) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(DrawingIcons.SizeDot, stringResource(R.string.panel_size), Modifier.size(20.dp), tint = Am.Navy)
            Spacer(Modifier.width(10.dp))
            ThinSlider(
                value = brushSize,
                onValueChange = onBrushSizeChange,
                modifier = Modifier.weight(1f),
                valueRange = 0.015f..0.16f,
                active = Am.Accent,
                inactive = Am.HomeLine,
                thumb = Am.Accent,
            )
        }
    }
}

@Composable
private fun EditorIconButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(38.dp).clip(RoundedCornerShape(10.dp)).background(Am.Card).border(1.dp, Am.HomeLine, RoundedCornerShape(10.dp))
            .alpha(if (enabled) 1f else 0.38f).handCursor().semantics { contentDescription = label }.clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = Am.Navy)
    }
}

@Composable
private fun EditorModePill(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(38.dp).clip(RoundedCornerShape(10.dp))
            .background(if (selected) Am.Accent else Am.Card)
            .border(1.dp, if (selected) Am.Accent else Am.HomeLine, RoundedCornerShape(10.dp))
            .handCursor().clickable(role = Role.RadioButton, onClick = onClick),
        Alignment.Center,
    ) {
        Text(label, color = if (selected) Am.OnAccent else Am.Navy, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

internal fun DrawScope.drawSplitChecker(c: Float, light: Boolean) {
    val dark = Path()
    for (row in 0 until (size.height / c).toInt() + 1) {
        for (col in 0 until (size.width / c).toInt() + 1) {
            if ((row + col) % 2 == 0) dark.addRect(Rect(col * c, row * c, (col + 1) * c, (row + 1) * c))
        }
    }
    val a = if (light) Color(0xFFE5E5E5) else Color(0xFF2B2E36)
    val b = if (light) Color(0xFFCCCCCC) else Color(0xFF20232A)
    drawRect(a)
    drawPath(dark, b)
}

private fun Modifier.splitCheckerboard(cell: Dp, light: Boolean): Modifier = drawBehind { drawSplitChecker(cell.toPx(), light) }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PartTile(name: String, thumb: android.graphics.Bitmap?, selected: Boolean, kept: Boolean?, onKeep: () -> Unit = {}, onEdit: (() -> Unit)? = null, onClick: () -> Unit) {
    val image = remember(thumb) { thumb?.asImageBitmap() }
    var menu by remember { mutableStateOf(false) }
    Column(Modifier.width(84.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(84.dp)) {
            Box(
                Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).background(Am.Card)
                    .border(if (selected) 2.dp else 1.dp, if (selected) Am.Accent else Am.HomeLine, RoundedCornerShape(12.dp))
                    .semantics { contentDescription = name; this.selected = selected }
                    .then(if (onEdit != null && PlatformFeatures.desktop) Modifier.rightClick { menu = true } else Modifier)
                    .combinedClickable(
                        role = Role.Button,
                        onLongClick = if (onEdit != null && !PlatformFeatures.desktop) { { menu = true } } else null,
                        onClick = onClick,
                    ),
                Alignment.Center,
            ) {
                if (image != null) Image(image, null, Modifier.padding(8.dp).heightIn(max = 68.dp), contentScale = ContentScale.Fit)
                else Icon(HomeIcons.Select, null, Modifier.size(28.dp), tint = Am.Navy)
            }
            if (onEdit != null) {
                RefMenu(menu, { menu = false }, Am.Card, RoundedCornerShape(14.dp), Modifier.width(160.dp)) {
                    MenuRow(stringResource(R.string.history_edit), HomeIcons.Pencil, { menu = false; onEdit() })
                }
            }
            if (kept != null) {
                val label = stringResource(R.string.split_keep, name)
                Box(
                    Modifier.align(Alignment.TopEnd).offset(x = 11.dp, y = (-11).dp).size(48.dp)
                        .toggleable(kept, role = Role.Checkbox) { onKeep() }
                        .semantics { contentDescription = label },
                    Alignment.Center,
                ) {
                    Box(
                        Modifier.size(26.dp).clip(CircleShape).background(if (kept) Am.Accent else Am.Card).border(1.5.dp, if (kept) Am.Accent else Am.HomeMid, CircleShape),
                        Alignment.Center,
                    ) {
                        if (kept) Icon(app.absentmotion.ui.editor.PanelIcons.Check, null, Modifier.size(16.dp), tint = Am.OnAccent)
                    }
                }
            }
        }
        Text(name, Modifier.padding(top = 4.dp).clearAndSetSemantics {}, color = Am.Navy, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
