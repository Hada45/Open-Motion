package app.absentmotion.ui.editor

import androidx.compose.foundation.layout.widthIn
import app.absentmotion.ui.AppDialog
import app.absentmotion.ui.adaptive.deskLayout
import app.absentmotion.platform.Toast
import app.absentmotion.platform.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import app.absentmotion.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.applyPreset
import app.absentmotion.editor.canSavePreset
import app.absentmotion.editor.savePreset
import app.absentmotion.editor.applyPresetToLayers
import app.absentmotion.editor.MultiSelect
import app.absentmotion.engine.PreviewView
import app.absentmotion.library.PresetStore
import app.absentmotion.library.SavedPreset
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Presence
import app.absentmotion.ui.theme.withUiFont
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt
import androidx.compose.ui.res.stringResource
import app.absentmotion.R
import app.absentmotion.ui.HoldName
import app.absentmotion.ui.home.DialogPill

private val RowShape = RoundedCornerShape(12.dp)
private val Orange get() = Am.Accent
private val Grip get() = Am.Caption
private val Chip get() = Am.OnDark

internal suspend fun loadPresetList(store: PresetStore, context: android.content.Context): List<SavedPreset> =
    withContext(Dispatchers.IO) { store.list(runCatching { app.absentmotion.compat.EffectMigration.read(context) }.getOrNull()) }

internal fun presetShown(base: Layer, current: SavedPreset?): Layer = current?.layerFor(base.kind)?.let { applyPreset(base, it) } ?: base

internal fun presetScene(state: EditorState, shown: Layer): Scene {
    val node = state.scene.node
    val layer = shown.node.with("parent", null).with("clippingMask", null).with("hidden", null)
    return Scene(node.copy(children = node.children.filter { it.name !in Scene.LAYER_TAGS } + layer, attrs = node.attrs + ("totalTime" to "${shown.endTime}")))
}

internal fun presetView(shown: Layer, scene: Scene, box: IntSize, pos: Int): PreviewView? {
    if (box.width == 0) return null
    val fit = min(box.width.toFloat() / scene.width, box.height.toFloat() / scene.height)
    return PreviewView(shown.startTime + pos, fit, (box.width - scene.width * fit) / 2, (box.height - scene.height * fit) / 2, 0, -1)
}

internal fun applyChosenPreset(state: EditorState, context: android.content.Context, current: SavedPreset, targets: Set<Long>) {
    val before = state.scene.node
    if (targets.isEmpty()) state.applyPreset(current) else state.edit { it.applyPresetToLayers(targets, current) }
    state.presetsOpen = false
    if (state.scene.node !== before) {
        val message = if (targets.isEmpty()) context.getString(R.string.preset_applied)
            else state.scene.layers.count { it.id in targets }.let { context.resources.getQuantityString(R.plurals.multi_applied_count, it, it.toString()) }
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
}

internal suspend fun savePresetReported(state: EditorState, store: PresetStore, context: android.content.Context): SavedPreset? = try {
    state.savePreset(store)
} catch (e: kotlinx.coroutines.CancellationException) {
    throw e
} catch (_: Exception) {
    Toast.makeText(context, context.getString(R.string.preset_save_failed), Toast.LENGTH_LONG).show()
    null
}

internal suspend fun renamePresetReported(store: PresetStore, context: android.content.Context, id: String, title: String) {
    if (!withContext(Dispatchers.IO) { runCatching { store.rename(id, title) }.isSuccess }) Toast.makeText(context, context.getString(R.string.preset_rename_failed), Toast.LENGTH_SHORT).show()
}

internal suspend fun deletePresetReported(store: PresetStore, context: android.content.Context, id: String): Boolean {
    val removed = withContext(Dispatchers.IO) { runCatching { store.delete(id) }.getOrDefault(false) }
    Toast.makeText(context, context.getString(if (removed) R.string.preset_deleted else R.string.preset_save_failed), Toast.LENGTH_SHORT).show()
    return removed
}

@Composable
fun PresetScreen(state: EditorState) {
    val context = LocalContext.current
    val store = remember { PresetStore(context) }
    val scope = rememberCoroutineScope()
    var rev by remember { mutableIntStateOf(0) }
    val loaded by produceState<List<SavedPreset>?>(null, rev) {
        value = loadPresetList(store, context)
    }
    val presets = loaded.orEmpty()
    var chosen by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<SavedPreset?>(null) }
    var deleting by remember { mutableStateOf<SavedPreset?>(null) }
    var menuFor by remember { mutableStateOf<String?>(null) }
    var savedNew by remember { mutableStateOf<SavedPreset?>(null) }
    var playing by remember { mutableStateOf(false) }
    var pos by remember { mutableIntStateOf(0) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val targets = remember { if (MultiSelect.active) MultiSelect.ids.toSet() else emptySet() }
    val base = remember { (if (targets.isNotEmpty()) targets.firstOrNull() else state.selectedId)?.let { state.scene.layer(it) } }
    BackHandler { state.presetsOpen = false }
    if (base == null) {
        SideEffect { state.presetsOpen = false }
        return
    }
    val current = presets.firstOrNull { it.id == chosen }
    val shown = remember(current) { presetShown(base, current) }
    val scene = remember(shown) { presetScene(state, shown) }
    val length = (shown.endTime - shown.startTime).coerceAtLeast(1)
    val fps = scene.fps
    fun timecode(ms: Int) = TimelineMath.timecode((ms.toLong() * fps / 1000.0).roundToInt(), fps)

    LaunchedEffect(scene) { state.engine.setScene(scene) }
    DisposableEffect(Unit) {
        onDispose {
            state.engine.setScene(state.scene)
            state.previewView?.let { state.engine.setView(it.copy(timeMs = state.timeMs)) }
        }
    }
    val fit = if (box.width == 0) 1f else min(box.width.toFloat() / scene.width, box.height.toFloat() / scene.height)
    LaunchedEffect(fit, pos, scene) {
        presetView(shown, scene, box, pos)?.let { state.engine.setView(it) }
    }
    LaunchedEffect(playing, chosen, length) {
        if (!playing) return@LaunchedEffect
        if (pos >= length) pos = 0
        val from = pos
        val start = withFrameNanos { it }
        while (true) {
            val next = from + ((withFrameNanos { it } - start) / 1_000_000).toInt()
            if (next >= length) { pos = length; playing = false; break }
            pos = next
        }
    }

    val applyChosen: () -> Unit = {
        if (current != null) applyChosenPreset(state, context, current, targets)
    }
    val desk = deskLayout
    val canSave = targets.isEmpty() && canSavePreset(base)
    val savePill: @Composable () -> Unit = {
        Row(
            Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(Am.Button).alpha(if (canSave) 1f else DimAlpha)
                .then(if (canSave) Modifier.clickable {
                    scope.launch {
                        savedNew = savePresetReported(state, store, context)
                        rev++
                    }
                } else Modifier).padding(start = 10.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(ChromeIcons.Plus, null, Modifier.size(18.dp), tint = Am.OnDark)
            Text(stringResource(R.string.menu_save_preset), Modifier.padding(start = 4.dp), color = Am.OnDark, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
    val load = app.absentmotion.ui.home.rememberPresetLoader { rev++ }
    val loadPill: @Composable () -> Unit = {
        Box(
            Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(Am.Button).clickable(onClick = load).padding(horizontal = 14.dp),
            Alignment.Center,
        ) { Text(stringResource(R.string.presets_load), color = Am.OnDark, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1) }
    }
    Column(Modifier.fillMaxSize().background(Am.TopBar).systemBarsPadding()) {
        if (desk) Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.try_a_preset), Modifier.weight(1f), color = Am.OnDark, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            Box(Modifier.padding(end = 8.dp)) { savePill() }
            Box(Modifier.padding(end = 8.dp)) { loadPill() }
            Box(
                Modifier.padding(end = 6.dp).height(32.dp).clip(RoundedCornerShape(8.dp)).background(if (current == null) Am.Field else Am.Accent)
                    .then(if (current == null) Modifier else Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(onClick = applyChosen)).padding(horizontal = 16.dp),
                Alignment.Center,
            ) { Text(stringResource(R.string.apply), color = if (current == null) Am.OnDarkDim else Am.OnAccent, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1) }
            DeskIcon(ChromeIcons.Close, deskShortcut(R.string.action_close, "Esc")) { state.presetsOpen = false }
        } else {
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).padding(start = 4.dp).clickable { state.presetsOpen = false }, Alignment.Center) {
                DeskTip(stringResource(R.string.preset_back)) { Icon(ChromeIcons.Back, stringResource(R.string.preset_back), Modifier.size(24.dp), tint = Am.OnDark) }
                HoldName(stringResource(R.string.preset_back))
            }
            Text(stringResource(R.string.try_a_preset), Modifier.weight(1f).padding(horizontal = 4.dp), color = Am.OnDark, fontWeight = FontWeight.Bold, maxLines = 1,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(12.sp, 22.sp))
            Box(
                Modifier.padding(start = 4.dp, end = 16.dp).height(38.dp).widthIn(min = 72.dp).clip(RoundedCornerShape(8.dp)).background(if (current == null) Am.Accent.copy(alpha = DimAlpha) else Am.Accent)
                    .then(if (current == null) Modifier else Modifier.clickable(onClick = applyChosen)).padding(horizontal = 16.dp),
                Alignment.Center,
            ) { Text(stringResource(R.string.apply), color = if (current == null) Am.OnAccent.copy(alpha = DimAlpha) else Am.OnAccent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) { savePill(); loadPill() }
        }
        val wide = app.absentmotion.ui.adaptive.LocalAdaptiveSpace.current?.wide == true
        val phonePreview = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp - 420).coerceIn(160, 352).dp
        val previewContent: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
        Box(
            Modifier.padding(horizontal = 16.dp).fillMaxWidth().then(if (desk || wide) Modifier.weight(1f) else Modifier.height(phonePreview)).clip(RowShape).background(Am.PreviewBg)
                .onSizeChanged { box = it }.clickable { playing = !playing },
        ) {
            app.absentmotion.platform.SceneSurface(state.engine, 1, box, Modifier.fillMaxSize())
            if (!playing) Box(Modifier.align(Alignment.Center).size(56.dp).clip(CircleShape).background(Color(0x66000000)), Alignment.Center) {
                Icon(ChromeIcons.Play, stringResource(R.string.preset_play), Modifier.size(32.dp), tint = Color.White)
                HoldName(stringResource(R.string.preset_play))
            }
        }
        Spacer(Modifier.height(16.dp))
        Scrubber(
            pos.toFloat() / length, timecode(pos), "00:00:00", timecode(length),
            Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(80.dp),
        ) { playing = false; pos = (it * length).roundToInt() }
        Spacer(Modifier.height(16.dp))
        }
        val listContent: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
        val presetList = rememberLazyListState()
        LazyColumn(Modifier.padding(horizontal = 16.dp).fillMaxWidth().then(if (wide) Modifier.fillMaxSize() else if (desk) Modifier.heightIn(min = 120.dp, max = 204.dp).deskScrollbar(presetList) else Modifier.weight(1f)), presetList) {
            if (loaded?.isEmpty() == true) item {
                Column(Modifier.fillMaxWidth().padding(top = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.no_presets_saved_yet), color = Am.OnDark, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Text(
                        stringResource(R.string.save_a_layer_s_settings_and), Modifier.padding(vertical = 12.dp),
                        color = Am.OnDarkDim, fontSize = 14.sp, textAlign = TextAlign.Center,
                    )
                }
            }
            items(presets, key = { it.id }) { preset ->
                Row(
                    Modifier.padding(bottom = 12.dp).fillMaxWidth().height(48.dp).clip(RowShape)
                        .background(if (preset.id == chosen) Am.Field else Am.Button)
                        .clickable { chosen = preset.id; pos = 0; playing = true },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        preset.title, Modifier.weight(1f).padding(start = 8.dp), color = Am.OnDark, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Box(Modifier.size(48.dp).clickable { menuFor = preset.id }, Alignment.Center) {
                        DeskTip(stringResource(R.string.preset_more)) { Icon(PanelIcons.More, stringResource(R.string.preset_more), Modifier.size(24.dp), tint = Am.OnDark) }
                HoldName(stringResource(R.string.preset_more))
                        Presence(menuFor == preset.id) {
                            MenuPopup(DropOrRise, { menuFor = null }) {
                                MenuRow(stringResource(R.string.rename)) { menuFor = null; renaming = preset }
                                MenuRow(stringResource(R.string.delete)) { menuFor = null; deleting = preset }
                            }
                        }
                    }
                }
            }
        }
        }
        if (wide) Row(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.weight(3f).fillMaxHeight(), content = previewContent)
            Column(Modifier.weight(2f).fillMaxHeight(), content = listContent)
        } else {
            previewContent()
            listContent()
        }
    }

    savedNew?.let { PresetSavedDialog(it, store) { savedNew = null; rev++ } }
    renaming?.let { preset ->
        RenamePresetDialog(preset.title, onDone = { title ->
            scope.launch {
                renamePresetReported(store, context, preset.id, title)
                rev++
            }
            renaming = null
        }, onDismiss = { renaming = null })
    }
    deleting?.let { preset ->
        AppDialog(
            onDismissRequest = { deleting = null }, title = { Text(stringResource(R.string.template_delete_preset)) },
            confirmButton = {
                DialogPill(stringResource(R.string.delete)) {
                    deleting = null
                    scope.launch {
                        val removed = deletePresetReported(store, context, preset.id)
                        rev++
                        if (removed && chosen == preset.id) { chosen = null; pos = pos.coerceAtMost((base.endTime - base.startTime).coerceAtLeast(1)) }
                    }
                }
            },
            dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, editor = true) { deleting = null } },
            containerColor = Am.Field, titleContentColor = Am.OnDark,
        )
    }
}

@Composable
private fun Scrubber(progress: Float, now: String, start: String, end: String, modifier: Modifier, onSeek: (Float) -> Unit) {
    val seekCurrent by rememberUpdatedState(onSeek)
    val thumb = 10.dp
    var width by remember { mutableIntStateOf(0) }
    val larger = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
    Box(modifier.onSizeChanged { width = it.width }) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val room = (size.width - thumb.toPx()).coerceAtLeast(1f)
                    fun seek(x: Float) = seekCurrent(((x - thumb.toPx() / 2) / room).coerceIn(0f, 1f))
                    seek(down.position.x)
                    do {
                        val event = awaitPointerEvent()
                        event.changes.firstOrNull { it.id == down.id }?.let { seek(it.position.x); it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            },
        ) {
            val y = 40.dp.toPx()
            drawLine(Orange, Offset(0f, y), Offset(size.width, y), 6.dp.toPx(), StrokeCap.Round)
            val left = progress * (size.width - thumb.toPx())
            drawRoundRect(Grip, Offset(left, y - 15.5.dp.toPx()), Size(thumb.toPx(), 31.dp.toPx()), CornerRadius(5.dp.toPx()))
            for (i in 0..2) {
                val x = left + (2.2f + 2.8f * i).dp.toPx()
                drawLine(Am.TopBar, Offset(x, y - 8.dp.toPx()), Offset(x, y + 8.dp.toPx()), 1.dp.toPx())
            }
        }
        Box(
            Modifier.offset {
                val chip = (58.dp * larger).roundToPx()
                IntOffset((progress * (width - thumb.toPx()) + thumb.toPx() / 2 - chip / 2f).coerceIn(0f, (width - chip).toFloat().coerceAtLeast(0f)).roundToInt(), 4.dp.roundToPx())
            }.size(58.dp * larger, 16.dp * larger).clip(RoundedCornerShape(4.dp)).background(Chip),
            Alignment.Center,
        ) { Text(now, color = Am.TopBar, fontSize = 13.sp, maxLines = 1) }
        Text(start, Modifier.align(Alignment.BottomStart), color = Am.OnDarkDim, fontSize = 13.sp)
        Text(end, Modifier.align(Alignment.BottomEnd), color = Am.OnDarkDim, fontSize = 13.sp)
    }
}

@Composable
internal fun RenamePresetDialog(title: String, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(title) }
    AppDialog(
        onDismissRequest = onDismiss, title = { Text(stringResource(R.string.rename_preset)) },
        text = {
            BasicTextField(
                text, { text = it }, Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(Am.Panel).padding(12.dp),
                textStyle = TextStyle(color = Am.OnDark, fontSize = 16.sp, textDirection = androidx.compose.ui.text.style.TextDirection.Content).withUiFont(), singleLine = true, cursorBrush = SolidColor(Am.Accent),
                decorationBox = { field -> Box { if (text.isEmpty()) Text(title, color = Am.OnDarkDim, fontSize = 16.sp); field() } },
            )
        },
        confirmButton = { DialogPill(stringResource(R.string.done)) { onDone(text.ifBlank { title }) } },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, editor = true, onClick = onDismiss) },
        containerColor = Am.Field, titleContentColor = Am.OnDark, textContentColor = Am.OnDark,
    )
}

@Composable
internal fun PresetSavedDialog(preset: SavedPreset, store: PresetStore, onDismiss: () -> Unit) {
    var renaming by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    if (renaming) {
        RenamePresetDialog(preset.title, onDone = { title ->
            scope.launch {
                renamePresetReported(store, context, preset.id, title)
                onDismiss()
            }
        }, onDismiss = onDismiss)
        return
    }
    AppDialog(
        onDismissRequest = onDismiss, title = { Text(stringResource(R.string.preset_stored)) },
        confirmButton = { DialogPill(stringResource(R.string.name_it)) { renaming = true } },
        dismissButton = { DialogPill(stringResource(R.string.action_close), primary = false, editor = true, onClick = onDismiss) },
        containerColor = Am.Field, titleContentColor = Am.OnDark,
    )
}
