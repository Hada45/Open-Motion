package app.absentmotion.ui.editor

import app.absentmotion.ui.editor.panels.textScale
import androidx.compose.ui.unit.em
import app.absentmotion.editor.openEasing
import app.absentmotion.ui.theme.pressShape
import app.absentmotion.ui.adaptive.deskLayout
import app.absentmotion.ui.tutorial.tutorialTarget
import app.absentmotion.ui.tutorial.tutorialGuard
import app.absentmotion.model.finiteFloat
import app.absentmotion.platform.BackHandler
import androidx.annotation.StringRes
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.rememberPagerState
import app.absentmotion.editor.KeyTarget
import app.absentmotion.editor.keyframedRefs
import app.absentmotion.editor.toggleKeyframe
import app.absentmotion.editor.beatLinks
import app.absentmotion.audio.gain
import app.absentmotion.model.PropRef
import app.absentmotion.model.contours
import app.absentmotion.model.ShapeCatalog
import app.absentmotion.model.isShapeTemplate
import app.absentmotion.ui.editor.panels.SpeedPanel
import app.absentmotion.model.formatColor
import app.absentmotion.ui.editor.panels.EasingPanel
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import app.absentmotion.editor.isEditableGroup
import app.absentmotion.editor.toggleCollapseTransform
import app.absentmotion.editor.picksFrames
import app.absentmotion.model.FrameRef
import app.absentmotion.model.formatFloats
import app.absentmotion.model.orbitPlace
import app.absentmotion.model.orbits
import app.absentmotion.model.shownFrame
import app.absentmotion.model.speedable
import app.absentmotion.model.atVideoTime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.rememberCoroutineScope
import app.absentmotion.ai.AiAction
import app.absentmotion.ai.reverseMark
import app.absentmotion.ui.editor.effects.AiProgressDialog
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.KeypadRequest
import app.absentmotion.editor.editDrawing
import app.absentmotion.editor.paintOnLayer
import app.absentmotion.model.paintable
import app.absentmotion.editor.requestPoints
import app.absentmotion.editor.canCrop
import android.widget.Toast
import kotlinx.coroutines.launch
import app.absentmotion.editor.screenshotFrame
import app.absentmotion.editor.canScreenshot
import app.absentmotion.editor.openCrop
import app.absentmotion.editor.moveClipEdges
import app.absentmotion.editor.split
import app.absentmotion.editor.stepBack
import app.absentmotion.editor.trimEnd
import app.absentmotion.editor.trimStart
import app.absentmotion.ui.editor.panels.BlendingPanel
import app.absentmotion.ui.editor.panels.BorderShadowPanel
import app.absentmotion.ui.editor.panels.CameraPanel
import app.absentmotion.ui.editor.panels.LightPanel
import app.absentmotion.ui.editor.panels.BorderShadowTabs
import app.absentmotion.ui.editor.panels.OpacityRef
import app.absentmotion.ui.editor.panels.borderShadowTarget
import app.absentmotion.ui.editor.panels.ColorFillPanel
import app.absentmotion.ui.editor.panels.EditShapePanel
import app.absentmotion.ui.editor.panels.ModelPanel
import app.absentmotion.ui.editor.panels.MoveTransformPanel
import app.absentmotion.ui.editor.panels.PanelDark
import app.absentmotion.ui.editor.panels.keypadChar
import app.absentmotion.ui.editor.panels.keypadOutside
import app.absentmotion.ui.editor.panels.keypadRange
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import app.absentmotion.ui.editor.panels.PanelGreen
import app.absentmotion.ui.editor.panels.PanelIcon
import app.absentmotion.ai.cutoutEdge
import app.absentmotion.ui.editor.panels.PanelShape
import app.absentmotion.ui.editor.panels.dimmed
import app.absentmotion.ui.editor.panels.formatPlain
import app.absentmotion.ui.editor.panels.px
import app.absentmotion.ui.editor.panels.MovePadGroup
import app.absentmotion.ui.editor.panels.MovePadState
import app.absentmotion.ui.editor.panels.Turn
import app.absentmotion.ui.editor.panels.movePadKeyTarget
import app.absentmotion.ui.editor.panels.turnFor
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.animatedColor
import app.absentmotion.ui.theme.Presence
import app.absentmotion.ui.theme.Swap
import app.absentmotion.ui.theme.TilePress
import app.absentmotion.ui.theme.fadeBackground
import app.absentmotion.ui.theme.pressScale
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.LocalIndication
import androidx.compose.ui.res.stringResource
import app.absentmotion.R
import app.absentmotion.ui.HoldName

@Composable
fun LayerTools(state: EditorState, modifier: Modifier = Modifier, side: Boolean = false) {
    val still = state.selectedId?.let { state.scene.layer(it) }
    var properties by remember(state.selectedId) { mutableStateOf(false) }
    var moving by remember(state.selectedId) { mutableStateOf(false) }
    var captions by remember(state.selectedId) { mutableStateOf(false) }
    var controls by remember(state.selectedId) { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ai = remember(state, context, scope) { app.absentmotion.ai.AiTools(context.applicationContext, state, scope) }
    if (captions) CaptionsSheet(state, clipId = state.selectedId) { captions = false }
    androidx.compose.runtime.LaunchedEffect(state.selectedId) { state.loopOpen = false }
    if (state.loopOpen) still?.let { LoopSheet(state, it) { state.loopOpen = false } }
    if (properties) {
        ElementProperties(state, { properties = false }, modifier)
        return
    }
    Column(modifier.background(Am.Panel).deskVerticalScroll().padding(start = 62.px, top = 42.px, end = 62.px)) {
        Row(Modifier.fillMaxWidth().height(107.px)) {
            SmallTool(PanelIcons.Speed, stringResource(R.string.a11y_speed), Modifier.width(183.px), ToolShape, enabled = still?.speedable == true) { state.panel = EditorPanel.Speed }
            Spacer(Modifier.width(17.px))
            Row(Modifier.weight(1f).fillMaxHeight(), Arrangement.spacedBy(3.px)) {
                val clipStart = still?.startTime
                val clipEnd = still?.endTime
                val past by remember(state, clipEnd) { derivedStateOf { clipEnd != null && state.sampleMs > clipEnd } }
                val before by remember(state, clipStart) { derivedStateOf { clipStart != null && state.timeMs < clipStart } }
                if (past) SmallTool(PanelIcons.TrimRight, stringResource(R.string.a11y_extend_end), Modifier.weight(1f), ToolShape.copy(topEnd = Square, bottomEnd = Square)) {
                    state.moveClipEdges(true, true)
                }
                if (!past) SmallTool(PanelIcons.TrimLeft, stringResource(if (before) R.string.a11y_extend_start else R.string.a11y_trim_start), Modifier.weight(1f), ToolShape.copy(topEnd = Square, bottomEnd = Square)) {
                    if (before) state.moveClipEdges(false, true) else state.trimStart()
                }
                val middle = if (past || before) ToolShape.copy(topStart = Square, bottomStart = Square) else RoundedCornerShape(0.dp)
                SmallTool(if (past) ChromeIcons.SkipForward else if (before) ChromeIcons.SkipBack else PanelIcons.Split, stringResource(if (past || before) R.string.a11y_move_to_playhead else R.string.a11y_split), Modifier.weight(1f).tutorialTarget("tool_split"), middle) {
                    if (past || before) state.moveClipEdges(past, false) else state.split()
                }
                if (!before && !past) SmallTool(PanelIcons.TrimRight, stringResource(R.string.a11y_trim_end), Modifier.weight(1f), ToolShape.copy(topStart = Square, bottomStart = Square)) {
                    state.trimEnd()
                }
            }
            Spacer(Modifier.width(17.px))
            val sound = still?.let { it.kind == "audio" || it.mediaFill?.video == true } == true
            val silent by remember(state) { derivedStateOf { (state.selected?.gain ?: 1f) <= 0f } }
            val muted = !sound || silent
            SmallTool(if (muted) PanelIcons.AudioMuted else AudioIcons.Speaker, stringResource(R.string.volume_volume), Modifier.width(183.px).tutorialTarget("tool_volume"), ToolShape,
                enabled = sound, iconSize = if (muted) 24.dp else 32.dp) { state.volumeOpen = true }
        }
        Spacer(Modifier.height(28.px))
        val kind = still?.kind
        if (kind == "camera" && moving) state.selectedId?.let { CameraMovesSheet(state, it) { moving = false } }
        val editorScope = LocalEditorScope.current
        var shooting by remember { mutableStateOf(false) }
        val storage = app.absentmotion.platform.rememberStorageAccess()
        val outside = stringResource(R.string.screenshot_outside)
        val saved = stringResource(R.string.screenshot_saved)
        val failed = stringResource(R.string.screenshot_failed)
        val acts = TileActs({ properties = true }, { moving = true }, { captions = true }, { ai.apply(AiAction.Reverse) }) {
            fun shoot() {
                shooting = true
                editorScope.launch {
                    val done = try { state.screenshotFrame(context, editorScope) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { false } finally { shooting = false }
                    Toast.makeText(context, if (done) saved else failed, Toast.LENGTH_SHORT).show()
                }
            }
            if (!state.canScreenshot(state.selected)) Toast.makeText(context, outside, Toast.LENGTH_SHORT).show()
            else if (storage.ready { shoot() }) shoot()
        }
        val rows = toolRows(state, still, acts)
        val posable = kind == "model" && app.absentmotion.ui.editor.panels.rememberModelFacts(still)?.bones?.isNotEmpty() == true
        val more = moreTools(state, still, acts, posable, ai.running != null, shooting, rememberToolButtons(state, still))
        val controlsMenu: @Composable () -> Unit = {
            Presence(controls) { TransformControlsMenu(state) { basic -> controls = false; if (basic != null) state.panel = EditorPanel.MoveTransform } }
        }
        val hold = if (deskLayout) { { controls = true } } else null
        if (side) (rows.flatten() + more).let { tiles -> sideColumns(tiles.size, LocalSideHeight.current).let { TileRows(tiles.chunked(it), it, hold, controlsMenu) } }
        else if (more.isEmpty()) TileRows(rows, null, hold, controlsMenu)
        else key(state.selectedId) {
            val pages = listOf(rows) + more.chunked(4).chunked(rows.size)
            val pager = rememberPagerState(state.toolPage.takeIf { it.first == state.selectedId }?.second?.coerceIn(0, pages.lastIndex) ?: 0) { pages.size }
            androidx.compose.runtime.LaunchedEffect(pager) { androidx.compose.runtime.snapshotFlow { pager.currentPage }.collect { state.toolPage = state.selectedId to it } }
            val height = (rows.size * 160 + (rows.size - 1) * 17).px
            Box {
                HorizontalPager(pager, Modifier.fillMaxWidth().height(height), pageSpacing = 17.px, verticalAlignment = Alignment.Top,
                    flingBehavior = PagerDefaults.flingBehavior(pager, snapAnimationSpec = tween(ToolPageSnapMs, easing = FastOutSlowInEasing))) { page ->
                    Column { TileRows(pages[page], if (page == 0) null else 4, hold, controlsMenu) }
                }
                val at = { pager.currentPage + pager.currentPageOffsetFraction }
                Box(
                    Modifier.align(Alignment.TopStart).width(ToolPageEdge).height(height)
                        .graphicsLayer { alpha = at().coerceIn(0f, 1f) }
                        .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(ToolPageShade, Color.Transparent))),
                )
                Box(
                    Modifier.align(Alignment.TopEnd).width(ToolPageEdge).height(height)
                        .graphicsLayer { alpha = (pages.lastIndex - at()).coerceIn(0f, 1f) }
                        .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color.Transparent, ToolPageShade))),
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 14.px, bottom = 14.px), Arrangement.Center) {
                repeat(pages.size) { i ->
                    Box(Modifier.padding(horizontal = 4.dp).size(6.dp).clip(androidx.compose.foundation.shape.CircleShape).background(animatedColor(if (pager.currentPage == i) Am.OnDark else Am.OnDarkDim.copy(alpha = 0.4f))))
                }
            }
        }
    }
    AiProgressDialog(ai)
}

private val ToolPageEdge = 28.dp
private val ToolPageShade = Color.Black.copy(alpha = 0.15f)

internal fun railPanels(state: EditorState, layer: app.absentmotion.model.Layer?): List<Pair<Tool, EditorPanel>> = when {
    layer == null || app.absentmotion.editor.MultiSelect.active || state.drawing != null -> emptyList()
    else -> when (layer.kind) {
        "audio" -> emptyList()
        "camera" -> listOf(CameraOptions to EditorPanel.Camera, MoveTransform to EditorPanel.MoveTransform, Effects to EditorPanel.Effects)
        "model" -> listOf(ModelOptions to EditorPanel.Model, Blending to EditorPanel.Blending, MoveTransform to EditorPanel.MoveTransform, Effects to EditorPanel.Effects)
        "light" -> listOf(LightOptions to EditorPanel.Light, MoveTransform to EditorPanel.MoveTransform)
        "nullobj" -> listOf(MoveTransform to EditorPanel.MoveTransform, Effects to EditorPanel.Effects)
        else -> listOf(ColorFill to EditorPanel.ColorFill, BorderShadow to EditorPanel.BorderShadow, Blending to EditorPanel.Blending, MoveTransform to EditorPanel.MoveTransform, Effects to EditorPanel.Effects) + listOfNotNull(when {
            layer.kind == "text" -> EditText to EditorPanel.EditText
            layer.kind == "shape" && (layer.shape.isNotEmpty() || layer.isShapeTemplate) -> EditShape to EditorPanel.EditShape
            else -> null
        })
    }
}

@Composable
internal fun PanelRail(state: EditorState, modifier: Modifier) {
    val layer = state.selectedId?.let { state.scene.layer(it) }
    val panels = railPanels(state, layer)
    Column(modifier.background(Am.Button).verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(top = 4.dp)) {
        if (layer != null && !app.absentmotion.editor.MultiSelect.active && state.drawing == null) RailButton(ChromeIcons.More, stringResource(R.string.topbar_layer_menu), state.panel == EditorPanel.Tools) { state.volumeOpen = false; state.panel = EditorPanel.Tools }
        for ((tool, panel) in panels) RailButton(tool.icon, stringResource(tool.label), state.panel == panel) {
            if (panel == EditorPanel.Effects) state.effectIndex = -1
            state.volumeOpen = false
            state.panel = panel
        }
    }
}

@Composable
internal fun RailButton(icon: ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    val tint = if (active) Am.Accent else Am.OnDark
    Column(Modifier.fillMaxWidth().height(58.dp + 21.dp * (textScale - 1f)).tutorialGuard().clickable(onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(6.5.dp))
        androidx.compose.material3.Icon(icon, null, Modifier.size(24.dp), tint = tint)
        Spacer(Modifier.height(5.dp))
        val scale = textScale
        Text(label, Modifier.fillMaxWidth().padding(horizontal = 2.dp), color = tint, fontSize = 9.sp, lineHeight = 10.5.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = if (scale > 1f && ' ' !in label) 1 else 2, softWrap = scale == 1f || ' ' in label,
            autoSize = app.absentmotion.ui.theme.WholeWords(6f / scale, 9f))
    }
}

internal fun sideColumns(count: Int, available: Dp): Int =
    (2..3).firstOrNull { columns -> SideToolsTop + SideToolsRow * ((count + columns - 1) / columns) <= available } ?: 4

private val SideToolsTop = 57.dp
private val SideToolsRow = 63.dp

@Composable
private fun TileRows(rows: List<List<Tile>>, columns: Int?, hold: (() -> Unit)?, holdMenu: @Composable () -> Unit) {
    rows.forEachIndexed { i, row ->
        if (i > 0) Spacer(Modifier.height(17.px))
        Row(Modifier.fillMaxWidth().height(if (deskLayout) 68.dp else 160.px), Arrangement.spacedBy(17.px)) {
            for (tile in row) ToolButton(tile.tool, Modifier.weight(1f).tutorialTarget(if (tile.tool === MoveTransform) "tool_transform" else if (tile.tool === Effects) "tool_effects" else null), tile.enabled, tile.active, hold.takeIf { tile.tool === MoveTransform }, holdMenu.takeIf { tile.tool === MoveTransform }, tile.onClick)
            if (columns != null) repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

private fun openEffectBrowser(state: EditorState, category: String) {
    state.playing = false
    state.effectCategory = category
    state.effectBrowserOpen = true
}

private fun openPresets(state: EditorState) {
    state.playing = false
    state.presetsOpen = true
}

private val ToolShape = RoundedCornerShape(4.dp)
private val Square = androidx.compose.foundation.shape.CornerSize(0.dp)
private val ToolLabel get() = Am.OnDarkDim

internal class Tool(@StringRes val label: Int, val icon: ImageVector, val iconY: Float, val text: String? = null)

internal class Tile(val tool: Tool, val enabled: Boolean = true, val active: Boolean = false, val onClick: () -> Unit)

internal class TileActs(val properties: () -> Unit, val cameraMoves: () -> Unit, val captions: () -> Unit, val reverse: () -> Unit, val screenshot: () -> Unit)

internal fun toolRows(state: EditorState, still: app.absentmotion.model.Layer?, acts: TileActs): List<List<Tile>> {
    val kind = still?.kind
    val drawn = still?.let { it.shape.isEmpty() && !it.isShapeTemplate } == true
    val presets = Tile(Presets) { openPresets(state) }
    val effects = Tile(Effects) { state.effectIndex = -1; state.panel = EditorPanel.Effects }
    val transform = Tile(MoveTransform) { state.panel = EditorPanel.MoveTransform }
    val blending = Tile(Blending) { state.panel = EditorPanel.Blending }
    return when (kind) {
        "audio" -> {
            val links = still.beatLinks
            listOf(
                listOf(
                    Tile(BeatMarkersTool) { state.playing = false; state.beatMarkersOpen = true },
                    Tile(BeatLinkTool, active = links.isNotEmpty()) { state.playing = false; state.beatLinkOpen = true },
                ),
                listOfNotNull(
                    presets,
                    Tile(Effects) { openEffectBrowser(state, "audio") },
                    if (app.absentmotion.platform.PlatformFeatures.ai) Tile(AiTools) { openEffectBrowser(state, "ai") } else null,
                ),
            )
        }
        "camera" -> listOf(
            listOf(Tile(CameraOptions) { state.panel = EditorPanel.Camera }, transform, effects),
            listOf(presets, Tile(CameraMoves) { state.playing = false; acts.cameraMoves() }),
        )
        "model" -> listOf(
            listOf(Tile(ModelOptions) { state.panel = EditorPanel.Model }, blending),
            listOf(transform, presets, effects),
        )
        "light" -> listOf(listOf(Tile(LightOptions) { state.panel = EditorPanel.Light }, transform))
        "nullobj" -> listOf(listOf(transform, presets, effects))
        else -> {
            val edit = when {
                kind == "text" -> Tile(EditText) { state.panel = EditorPanel.EditText }
                kind == "embedScene" -> if (still.cutoutEdge != null) Tile(CutoutEdge) { state.panel = EditorPanel.Edge }
                    else if (still.isEditableGroup == true) Tile(EditGroup) { state.selectedId?.let(state::enterGroup) }
                    else if (still.link != null) Tile(ElementPropsButton) { acts.properties() } else null
                kind == "drawing" -> Tile(EditDrawing) { state.editDrawing() }
                drawn -> Tile(EditPoints) { state.requestPoints(enter = true) }
                else -> Tile(EditShape) { state.panel = EditorPanel.EditShape }
            }
            listOf(
                listOfNotNull(Tile(ColorFill) { state.panel = EditorPanel.ColorFill }, Tile(BorderShadow) { state.panel = EditorPanel.BorderShadow }, blending,
                    if (still?.picksFrames == true) Tile(FramePick, active = still.element(FrameRef) != null) { state.panel = EditorPanel.Frame } else null),
                listOfNotNull(transform, edit, presets, effects),
            )
        }
    }
}

internal fun moreTools(state: EditorState, still: app.absentmotion.model.Layer?, acts: TileActs, posable: Boolean, reversing: Boolean, shooting: Boolean, own: List<ToolButtonUi>): List<Tile> {
    val kind = still?.kind
    val drawn = still?.let { it.shape.isEmpty() && !it.isShapeTemplate } == true
    val video = still?.mediaFill?.video == true
    return listOfNotNull(
        if (kind == "embedScene" && still.link != null && still.isEditableGroup) Tile(ElementPropsButton) { acts.properties() } else null,
        if (still?.isEditableGroup == true) Tile(CollapseTransformTool, active = still.collapseTransform) { state.toggleCollapseTransform(still.id) } else null,
        if (kind == "model") Tile(TexturesTool) { state.panel = EditorPanel.Textures } else null,
        if (kind == "model" && posable) Tile(PoseTool) { state.panel = EditorPanel.Pose } else null,
        if (kind == "shape" && still.isShapeTemplate == true) Tile(EditPoints) { state.requestPoints(enter = true) } else null,
        if (kind == "shape" && drawn && still.let(ShapeCatalog::paramsFor).orEmpty().isNotEmpty()) Tile(EditShape) { state.panel = EditorPanel.EditShape } else null,
        if (state.scene.depthOrder && kind in setOf("shape", "text", "drawing", "embedScene")) Tile(ThreeDLayer, active = still?.node?.get("threeD") == "true") {
            state.editSelected { it.copy(node = it.node.with("threeD", if (it.node["threeD"] == "true") null else "true")) }
        } else null,
        if (still?.canCrop == true) Tile(Crop) { state.openCrop() } else null,
        if (app.absentmotion.platform.PlatformFeatures.ai && still?.mediaFill != null) Tile(AiTools) { openEffectBrowser(state, "ai") } else null,
        if (app.absentmotion.platform.PlatformFeatures.ai && video) Tile(CaptionTools) { state.playing = false; acts.captions() } else null,
        if (app.absentmotion.platform.PlatformFeatures.ai && video) Tile(ReverseTool, enabled = !reversing, active = still.reverseMark != null) { state.playing = false; acts.reverse() } else null,
        if (video) Tile(BeatMarkersTool) { state.playing = false; state.beatMarkersOpen = true } else null,
        if (video) Tile(BeatLinkTool, active = still.beatLinks.isNotEmpty()) { state.playing = false; state.beatLinkOpen = true } else null,
        if (video) Tile(ScreenshotTool, enabled = !shooting) { state.playing = false; acts.screenshot() } else null,
        if (still?.paintable == true) Tile(DrawOnLayer) { state.paintOnLayer() } else null,
        if (still != null && still.keyframedRefs().isNotEmpty()) Tile(LoopTool) { state.loopOpen = true } else null,
    ) + own.map { button -> Tile(Tool(0, button.icon, 19.4f, button.label), enabled = !button.busy, onClick = button.press) } +
        listOfNotNull(if (kind == "text") Tile(AdjustText) { state.panel = EditorPanel.AdjustText } else null)
}

private val ColorFill = Tool(R.string.layer_tool_fill_color, PanelIcons.PaintBucket, 18.1f)
private val BorderShadow = Tool(R.string.layer_tool_frame_shadow, PanelIcons.BorderShadow, 18.1f)
private val Blending = Tool(R.string.layer_tool_opacity_blend, PanelIcons.Blending, 18.3f)
internal val MoveTransform = Tool(R.string.layer_tool_transform, PanelIcons.MoveTransform, 18.1f)
private val EditShape = Tool(R.string.layer_tool_shape_options, PanelIcons.EditShape, 16f)
private val EditText = Tool(R.string.layer_tool_edit_text, TextIcons.Edit, 16f)
private val AdjustText = Tool(R.string.adjust_text, TextIcons.Adjust, 18.1f)
private val ElementPropsButton = Tool(R.string.asset_properties, PanelIcons.EditShape, 16f)
private val EditPoints = Tool(R.string.layer_tool_edit_points, PanelIcons.EditShape, 16f)
private val EditDrawing = Tool(R.string.layer_tool_edit_drawing, PanelIcons.EditShape, 16f)
private val DrawOnLayer = Tool(R.string.layer_tool_draw_on_layer, ChromeIcons.Freehand, 19.4f)
private val CameraOptions = Tool(R.string.layer_tool_camera_options, PanelIcons.Camera, 19.4f)
private val CameraMoves = Tool(R.string.camera_moves, PanelIcons.Animate, 19.4f)
private val ModelOptions = Tool(R.string.layer_tool_model_options, PanelIcons.TabTilt, 19.4f)
private val LightOptions = Tool(R.string.light_options, PanelIcons.Brightness, 19.4f)
private val ThreeDLayer = Tool(R.string.three_d_layer, PanelIcons.TabTilt, 19.4f)
private val Presets = Tool(R.string.presets, PanelIcons.Star, 19.4f)
internal val Effects = Tool(R.string.layer_tool_effects, PanelIcons.Effects, 19.6f)
private val Crop = Tool(R.string.layer_tool_crop, PanelIcons.Crop, 18.1f)
private val CaptionTools = Tool(R.string.auto_captions, ChromeIcons.Captions, 19.4f)
private val AiTools = Tool(R.string.ai, PanelIcons.Bot, 19.4f)
private val BeatMarkersTool = Tool(R.string.beat_markers_title, AudioIcons.BeatMarker, 19.4f)
private val BeatLinkTool = Tool(R.string.beat_link, AudioIcons.Beat, 19.4f)
private val LoopTool = Tool(R.string.loop, PanelIcons.Animate, 19.4f)
private const val ToolPageSnapMs = 120
private val EditGroup = Tool(R.string.layer_tool_edit_group, SelectionIcons.EnterGroup, 18.1f)
private val CollapseTransformTool = Tool(R.string.layer_tool_collapse_transform, SelectionIcons.EnterGroup, 18.5f)
private val FramePick = Tool(R.string.layer_tool_frame, app.absentmotion.ui.home.HomeIcons.FrameRate, 18.1f)
private val CutoutEdge = Tool(R.string.cutout_edge, PanelIcons.TabBorder, 18.1f)
private val ReverseTool = Tool(R.string.speed_reverse, PanelIcons.Reverse, 19.4f)
private val ScreenshotTool = Tool(R.string.layer_tool_screenshot, PanelIcons.Screenshot, 19.4f)
private val TexturesTool = Tool(R.string.model_textures, PanelIcons.Textures, 19.4f)
private val PoseTool = Tool(R.string.model_pose, PanelIcons.Bone, 19.4f)

@Composable
private fun SmallTool(icon: ImageVector, description: String, modifier: Modifier, shape: RoundedCornerShape, enabled: Boolean = true, iconSize: Dp = 24.dp, onClick: () -> Unit = {}) {
    val press = remember { MutableInteractionSource() }
    val hovered = if (deskLayout) press.collectIsHoveredAsState().value else false
    Box(
        modifier.tutorialGuard().fillMaxHeight().pressScale(press, TilePress).then(if (enabled) Modifier else Modifier.dimmed()).clip(shape)
            .background(if (deskLayout && hovered) Am.Field else Am.Button)
            .then(if (deskLayout && enabled) Modifier.hoverable(press).pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .then(if (enabled) Modifier.clickable(press, LocalIndication.current, onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        PanelIcon(icon, Am.OnDark, size = iconSize, description = description)
        HoldName(description)
    }
}

@Composable
internal fun ToolButton(tool: Tool, modifier: Modifier, enabled: Boolean = true, active: Boolean = false, onLongClick: (() -> Unit)? = null, menu: (@Composable () -> Unit)? = null, onClick: () -> Unit = {}) {
    val press = remember { MutableInteractionSource() }
    val hovered = if (deskLayout) press.collectIsHoveredAsState().value else false
    Box(
        modifier.tutorialGuard().fillMaxHeight().pressScale(press, TilePress).then(if (enabled) Modifier else Modifier.dimmed()).clip(ToolShape)
            .background(if (deskLayout && hovered) Am.Field else Am.Button)
            .then(if (deskLayout && enabled) Modifier.hoverable(press).pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .then(if (deskLayout && onLongClick != null) Modifier.pointerInput(onLongClick) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Press && (event.buttons.isSecondaryPressed || mac && event.keyboardModifiers.isCtrlPressed)) { onLongClick(); event.changes.forEach { it.consume() } }
                    }
                }
            } else Modifier)
            .then(if (enabled) Modifier.combinedClickable(press, LocalIndication.current, onLongClick = onLongClick, onClick = onClick) else Modifier),
    ) {
        menu?.invoke()
        PanelIcon(tool.icon, if (active) Am.Accent else Am.OnDark, Modifier.align(Alignment.TopCenter).offset(y = (tool.iconY - 12f).dp))
        val scale = textScale
        Text(
            tool.text ?: stringResource(tool.label), Modifier.align(Alignment.TopCenter).offset(y = 32.dp).fillMaxWidth().height(if (deskLayout) 30.dp else if (scale > 1f) 26.dp else 24.dp).padding(horizontal = if (scale > 1f) 2.dp else 4.dp)
                .wrapContentHeight(Alignment.CenterVertically),
            color = ToolLabel, fontSize = if (deskLayout) 12.sp else androidx.compose.ui.unit.TextUnit.Unspecified,
            lineHeight = if (scale > 1f) 1.15.em else if (deskLayout) 14.sp else 11.5.sp, maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            autoSize = app.absentmotion.ui.theme.WholeWords(7f / scale, if (deskLayout) 12f else 10f),
        )
    }
}

@Composable
fun LayerPanel(state: EditorState, modifier: Modifier = Modifier) {
    val selected = state.selected ?: return
    val panel = state.panel
    app.absentmotion.ui.editor.panels.BorderShadowLifetime(state, selected.id, panel)
    val layer = selected
    if (panel == EditorPanel.Effects) {
        key(selected.id) { app.absentmotion.ui.editor.panels.EffectsPanel(state, modifier) }
        return
    }
    if (panel == EditorPanel.Crop) {
        app.absentmotion.ui.editor.panels.CropPanel(state, modifier)
        return
    }
    val move = panel == EditorPanel.MoveTransform
    val desk = deskLayout
    var fillMedia by remember(selected.id, panel) { mutableStateOf(false) }
    val basic = state.settings.basicTransform
    val canPivot = (!desk || basic) && selected.kind != "camera"
    val catalog by state.engine.effects.collectAsState()
    var movePad by remember(selected.id) { mutableStateOf(MovePadState()) }
    var menuOpen by remember { mutableStateOf(false) }
    val plan = panelPlan(state, selected, catalog, movePad, fillMedia, desk)
    val shown = plan.tab
    val turn = plan.turn
    val moveTurn = plan.moveTurn
    if (shown != state.transformTab) SideEffect { state.transformTab = shown }
    if (plan.movePad != movePad) SideEffect { movePad = plan.movePad }
    if (plan.named && !state.valueCurveOpen) SideEffect { if (state.keyTarget != plan.known) state.keyTarget = plan.known }
    if (state.easingOpen && !LocalRail.current) {
        EasingPanel(state, modifier)
        return
    }
    val target = if (plan.named) plan.known else state.keyTarget
    if (state.valueCurveOpen && !LocalRail.current) {
        app.absentmotion.ui.editor.panels.ValueCurvePanel(state, layer, state.keyTarget?.ref ?: target?.ref, modifier)
        return
    }
    val menuTab = plan.menuTab
    val menuTurn = plan.menuTurn
    val menuExtra: @Composable (close: () -> Unit) -> Unit = { close ->
        if (shown == 0 || shown == PIVOT_TAB) {
            MenuRow(stringResource(R.string.transform_own_axes), trailing = if (state.settings.moveOwnAxes) PanelIcons.Check else null, divider = false) { state.settings.moveOwnAxes = !state.settings.moveOwnAxes; close() }
            if (canPivot) MenuRow(stringResource(R.string.a11y_tab_pivot), trailing = if (shown == PIVOT_TAB) PanelIcons.Check else null, divider = false) { state.transformTab = if (shown == PIVOT_TAB) 0 else PIVOT_TAB; close() }
            MenuRow(stringResource(R.string.transform_enable_xyz_rotation), trailing = if (state.settings.moveXyzRotation) PanelIcons.Check else null, divider = true) {
                val next = !state.settings.moveXyzRotation
                state.settings.moveXyzRotation = next
                if (next && shown == PIVOT_TAB) state.transformTab = 0
                close()
            }
        }
        MenuRow(stringResource(R.string.curve_editor_title), divider = true) {
            state.easingOpen = false
            state.valueCurveOpen = true
            close()
        }
        MenuRow(stringResource(R.string.expr_button), enabled = target != null, divider = true) {
            if (target != null) state.expressionRef = target.ref
            close()
        }
        if (!desk && shown == ROTATE_TAB && (selected.kind != "camera" || state.scene.depthOrder)) {
            MenuRow(stringResource(R.string.transform_3d_rotation), enabled = !layer.hasTilt() && (turn?.effect ?: -1) < 0, trailing = if (state.settings.rotate3d || turn != null) PanelIcons.Check else null, divider = turn == null) { state.settings.rotate3d = !state.settings.rotate3d; close() }
            if (turn != null) MenuRow(stringResource(R.string.transform_free_rotate), trailing = if (state.settings.rotateFree) PanelIcons.Check else null, divider = true) { state.settings.rotateFree = !state.settings.rotateFree; close() }
        }
    }
    val buttons: @Composable (Modifier) -> Unit = { cell ->
        FrameButton(PanelIcons.Back, stringResource(R.string.topbar_back), cell.tutorialTarget(if (deskLayout) "back" else null)) { state.stepBack() }
        if (target == null) {
            FrameButton(PanelIcons.Keyframe, stringResource(R.string.a11y_add_keyframe), cell.dimmed(), enabled = false)
            FrameButton(PanelIcons.Easing, stringResource(R.string.a11y_easing), cell.dimmed(), enabled = false)
        } else {
            val onKeyframe = (if (target.ref == app.absentmotion.model.SpeedRef) layer.atVideoTime(state.sampleMs, state.scene.fps) else layer).onKeyframe(target.ref)
            RecordingKeyframeButton(state, cell.tutorialGuard().tutorialTarget("keyframe"), onClick = { state.toggleKeyframe() }) {
                val description = stringResource(if (onKeyframe) R.string.a11y_remove_keyframe else R.string.a11y_add_keyframe)
                PanelIcon(if (onKeyframe) PanelIcons.KeyframeRemove else PanelIcons.Keyframe, Am.OnDark, description = description)
                HoldName(description)
            }
            FrameButton(PanelIcons.Easing, stringResource(R.string.a11y_easing), cell.tutorialTarget("easing")) {
                val elsewhere = if (move && layer.keyframes(target.ref).size < 2) TransformTargets.indexOfFirst { layer.keyframes(it.ref).size >= 2 }.takeIf { it >= 0 }?.let { TransformTabNames[it] } else null
                state.openEasing(layer, target.ref, elsewhere)
            }
        }
        if (move) {
            Box(cell) {
                FrameButton(PanelIcons.More, stringResource(R.string.effects_more), Modifier.fillMaxSize()) { menuOpen = true }
                Presence(menuOpen) {
                    TransformMenu(state, menuTab, menuTurn, extra = menuExtra) { menuOpen = false }
                }
            }
        } else {
            Spacer(cell)
        }
    }
    val pad: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {
        if (panel == EditorPanel.BorderShadow && !LocalRail.current) BorderShadowTabs(Modifier.align(if (deskLayout) Alignment.TopEnd else Alignment.CenterEnd).width(168.px).then(if (deskLayout) Modifier.height(PanelHeight) else Modifier.fillMaxHeight()).background(Am.Panel))
        when (panel) {
            EditorPanel.MoveTransform -> Swap(shown, Modifier.fillMaxSize().tutorialTarget("pad"), rise = 0.dp) { MoveTransformPanel(state, layer, shown, turn, Modifier.fillMaxSize(), if (canPivot) { { state.transformTab = if (shown == PIVOT_TAB) 0 else PIVOT_TAB } } else null, moveTurn, movePad) { movePad = it } }
            EditorPanel.ColorFill -> ColorFillPanel(state, layer, fillMedia, { fillMedia = it }, Modifier.fillMaxSize())
            EditorPanel.EditShape -> EditShapePanel(state, layer, Modifier.fillMaxSize())
            EditorPanel.Speed -> SpeedPanel(state, layer, Modifier.fillMaxSize())
            EditorPanel.BorderShadow -> BorderShadowPanel(state, layer, Modifier.fillMaxSize())
            EditorPanel.Blending -> BlendingPanel(state, layer, Modifier.fillMaxSize())
            EditorPanel.Camera -> CameraPanel(state, layer, Modifier.fillMaxSize())
            EditorPanel.Model -> ModelPanel(state, layer, Modifier.fillMaxSize())
            EditorPanel.Light -> LightPanel(state, layer, Modifier.fillMaxSize())
            EditorPanel.Edge -> app.absentmotion.ui.editor.panels.EdgePanel(state, layer, Modifier.fillMaxSize())
            EditorPanel.Frame -> app.absentmotion.ui.editor.panels.FramePanel(state, layer, Modifier.fillMaxSize())
            EditorPanel.Textures -> app.absentmotion.ui.editor.panels.TexturesPanel(state, layer, Modifier.fillMaxSize())
            EditorPanel.Pose -> app.absentmotion.ui.editor.panels.PosePanel(state, layer, Modifier.fillMaxSize())
            EditorPanel.SpriteController -> app.absentmotion.ui.editor.panels.SpriteControllerPanel(state, layer, Modifier.fillMaxSize())
            EditorPanel.AdjustText -> app.absentmotion.ui.editor.panels.AdjustTextPanel(state, layer, Modifier.fillMaxSize())
            EditorPanel.Tools, EditorPanel.EditText, EditorPanel.Effects, EditorPanel.Crop -> {}
        }
        Box(Modifier.width(2.px).fillMaxHeight().background(PanelDark))
        if (move) Box(Modifier.align(Alignment.CenterEnd).width(2.px).fillMaxHeight().background(PanelDark))
    }
    val tabs: @Composable (Modifier) -> Unit = { cell ->
        val names = TransformTabNames
        val icons = listOf(PanelIcons.TabMove, PanelIcons.TabRotate, PanelIcons.TabSize, PanelIcons.TabTilt, PanelIcons.TabSkew, PanelIcons.TabPivot)
        transformTabs(state.settings.basicTransform, desk).forEach { i ->
            val pivotShown = i == 0 && canPivot && shown == PIVOT_TAB
            val icon = if (pivotShown) icons[PIVOT_TAB] else icons[i]
            val usable = transformTabUsable(state, selected, i)
            val activeTab = shown == i || pivotShown
            val tip = if (!deskLayout) "" else when (i) {
                0 -> if (pivotShown) deskShortcut(R.string.a11y_tab_pivot, deskKeys("PivotTool", "P")) else deskShortcut(R.string.edit_panel_transform, deskKeys("TransformTool", "T"))
                ROTATE_TAB -> deskShortcut(R.string.a11y_tab_rotate, deskKeys("RotateTool", "R"))
                SIZE_TAB -> deskShortcut(R.string.panel_size, deskKeys("SizeTool", "S"))
                TILT_TAB -> deskShortcut(R.string.a11y_tab_tilt, deskKeys("TiltTool", "L"))
                SKEW_TAB -> deskShortcut(R.string.a11y_tab_skew, deskKeys("SkewTool", "G"))
                else -> deskShortcut(R.string.a11y_tab_pivot, deskKeys("PivotTool", "P"))
            }
            val press = remember { MutableInteractionSource() }
            Box(cell) { DeskTip(tip, Modifier.fillMaxSize()) { Box(
                Modifier.fillMaxSize().then(if (usable) Modifier.clickable(press, null, role = androidx.compose.ui.semantics.Role.Tab) { if (!pivotShown) state.transformTab = i } else Modifier.dimmed())
                    .semantics(mergeDescendants = true) { this.selected = activeTab }.padding(start = 10.px, end = 11.px, top = 5.px, bottom = 5.px),
            ) {
                Column(
                    Modifier.fillMaxSize().pressShape(press, PanelShape).fadeBackground(activeTab, PanelDark),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    val tint = if (activeTab) Am.Accent else Am.OnDark
                    PanelIcon(icon, tint, size = 17.dp)
                    Text(
                        stringResource(names[if (pivotShown) PIVOT_TAB else i]), Modifier.fillMaxWidth().padding(horizontal = 2.dp), color = animatedColor(tint), maxLines = 1, softWrap = false,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center, lineHeight = if (deskLayout) 14.sp else 9.sp,
                        fontSize = if (deskLayout) 12.sp else androidx.compose.ui.unit.TextUnit.Unspecified,
                        autoSize = if (deskLayout) app.absentmotion.ui.theme.WholeWords(7f / textScale, 12f) else androidx.compose.foundation.text.TextAutoSize.StepBased(6.sp, 9.sp, 0.5.sp),
                    )
                }
            } } }
        }
    }
    val sideHeight = LocalSideHeight.current
    val rail = LocalRail.current
    if (move && !desk && sideHeight != androidx.compose.ui.unit.Dp.Infinity) androidx.compose.foundation.layout.BoxWithConstraints(modifier.tutorialGuard(any = true).background(Am.Panel)) {
        val beside = maxWidth >= PhoneWidth + 200.dp
        val padWidth = PhoneWidth - 168.px * 2
        val scale = minOf(PhoneWidth / padWidth, (maxHeight - 98.dp - if (beside) 0.dp else 150.dp) / PanelHeight)
        if (scale >= 0.85f) {
            val summary: @Composable (Modifier) -> Unit = { app.absentmotion.ui.editor.panels.TransformSummary(state, layer, it) }
            val control: @Composable () -> Unit = {
                Column(Modifier.width(PhoneWidth)) {
                    if (rail) {
                        Box(Modifier.fillMaxWidth().height(40.dp)) {
                            Box(Modifier.align(Alignment.CenterEnd).width(56.dp).fillMaxHeight()) {
                                FrameButton(PanelIcons.More, stringResource(R.string.effects_more), Modifier.fillMaxSize()) { menuOpen = true }
                                Presence(menuOpen) {
                                    TransformMenu(state, menuTab, menuTurn, extra = menuExtra) { menuOpen = false }
                                }
                            }
                        }
                    } else {
                        Row(Modifier.fillMaxWidth().height(46.dp)) { buttons(Modifier.weight(1f).fillMaxHeight()) }
                    }
                    Box(Modifier.fillMaxWidth().height(PanelHeight * scale).background(Am.PanelInset), Alignment.Center) {
                        val density = androidx.compose.ui.platform.LocalDensity.current
                        androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(density.density * scale, density.fontScale)) {
                            Box(Modifier.width(padWidth).height(PanelHeight).tutorialGuard(), content = pad)
                        }
                    }
                    Row(Modifier.fillMaxWidth().height(52.dp)) { tabs(Modifier.weight(1f).fillMaxHeight()) }
                }
            }
            if (beside) Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.Bottom) { summary(Modifier.weight(1f).fillMaxHeight()); control() }
            else Column(Modifier.fillMaxSize()) { summary(Modifier.weight(1f).fillMaxWidth()); control() }
            return@BoxWithConstraints
        }
        Row(Modifier.fillMaxWidth().height(PanelHeight)) {
            if (!rail) Column(Modifier.width(168.px).fillMaxHeight()) { buttons(Modifier.weight(1f).fillMaxWidth()) }
            Box(Modifier.weight(1f).fillMaxHeight().tutorialGuard().background(Am.PanelInset), content = pad)
            Column(Modifier.width(168.px).fillMaxHeight().tutorialGuard()) { tabs(Modifier.weight(1f).fillMaxWidth()) }
        }
        if (rail) Box(Modifier.align(Alignment.TopEnd).padding(top = PanelHeight).width(168.px).heightIn(max = 40.dp).fillMaxHeight()) {
            FrameButton(PanelIcons.More, stringResource(R.string.effects_more), Modifier.fillMaxSize()) { menuOpen = true }
            Presence(menuOpen) {
                TransformMenu(state, menuTab, menuTurn, extra = menuExtra) { menuOpen = false }
            }
        }
    } else if (rail && !desk) Column(modifier.tutorialGuard(any = true).background(Am.Panel)) {
        Box(Modifier.weight(1f).fillMaxWidth().tutorialGuard().background(if (move) Am.PanelInset else Am.Panel), content = pad)
        if (move) Row(Modifier.fillMaxWidth().height(52.dp).tutorialGuard(), verticalAlignment = Alignment.CenterVertically) {
            tabs(Modifier.weight(1f).fillMaxHeight())
            Box(Modifier.width(44.dp).fillMaxHeight()) {
                FrameButton(PanelIcons.More, stringResource(R.string.effects_more), Modifier.fillMaxSize()) { menuOpen = true }
                Presence(menuOpen) {
                    TransformMenu(state, menuTab, menuTurn, extra = menuExtra) { menuOpen = false }
                }
            }
        }
    } else Row(modifier.tutorialGuard(any = true).background(Am.Panel)) {
        Column(Modifier.width(168.px).heightIn(max = PanelHeight).fillMaxHeight()) { buttons(Modifier.weight(1f).fillMaxWidth()) }
        Box(Modifier.weight(1f).fillMaxHeight().tutorialGuard().background(if (move) Am.PanelInset else Am.Panel), content = pad)
        if (move) Column(Modifier.width(168.px).then(if (deskLayout) Modifier.height(PanelHeight) else Modifier.fillMaxHeight()).tutorialGuard()) { tabs(Modifier.weight(1f).fillMaxWidth()) }
    }
}

internal class PanelPlan(val tab: Int, val turn: Turn?, val moveTurn: Turn?, val movePad: MovePadState, val named: Boolean, val known: KeyTarget?, val menuTab: Int, val menuTurn: Turn?)

internal fun transformTabUsable(state: EditorState, layer: app.absentmotion.model.Layer, tab: Int) = tab <= SIZE_TAB || layer.kind != "camera" || (tab == TILT_TAB && state.scene.depthOrder)

internal fun panelPlan(state: EditorState, layer: app.absentmotion.model.Layer, catalog: app.absentmotion.effects.EffectCatalog, movePad: MovePadState, fillMedia: Boolean, desk: Boolean): PanelPlan {
    val panel = state.panel
    val move = panel == EditorPanel.MoveTransform
    val shown = state.transformTab.takeIf { transformTabUsable(state, layer, it) } ?: 0
    val canTilt = layer.kind != "camera" || state.scene.depthOrder
    val threeD = !desk && shown == ROTATE_TAB && (state.settings.rotate3d || layer.hasTilt()) && canTilt
    val turn = if (move) turnFor(layer, catalog, shown, threeD) else null
    val moveXyz = move && shown == 0 && state.settings.moveXyzRotation
    val moveTurn = if (moveXyz) (turnFor(layer, catalog, TILT_TAB, threeD = true) ?: Turn()) else null
    val pad = if (moveXyz && !canTilt && movePad.group == MovePadGroup.Rotation && (movePad.x || movePad.y)) MovePadState(MovePadGroup.Rotation, false, false, true) else movePad
    val named = panel != EditorPanel.EditShape && panel != EditorPanel.Speed && panel != EditorPanel.Camera && panel != EditorPanel.Model && panel != EditorPanel.Light && panel != EditorPanel.Pose && !(move && shown == ROTATE_TAB && turn != null)
    val known = if (!named) null else when {
        move && shown == 0 && layer.orbits && (moveTurn == null || movePad.group == MovePadGroup.Position) -> KeyTarget(app.absentmotion.model.CameraOrbit, formatFloats(layer.orbitPlace))
        moveXyz && moveTurn != null -> movePadKeyTarget(movePad, moveTurn)
        move -> if (layer.kind == "camera" && shown == SIZE_TAB) KeyTarget(app.absentmotion.model.CameraFov, "60.000000") else TransformTargets[shown]
        panel == EditorPanel.ColorFill && layer.fillType == "color" && !fillMedia -> KeyTarget(PropRef.FillColor, formatColor(layer.fillColor))
        panel == EditorPanel.BorderShadow -> borderShadowTarget(layer)
        panel == EditorPanel.Blending -> KeyTarget(OpacityRef, "1.000000")
        panel == EditorPanel.Frame && layer.picksFrames -> KeyTarget(FrameRef, formatFloats(floatArrayOf(layer.shownFrame(state.sampleMs.toDouble(), state.scene.fps).toFloat())))
        panel == EditorPanel.AdjustText -> state.textAxis
        panel == EditorPanel.SpriteController -> KeyTarget(app.absentmotion.model.SpriteStateRef, "0")
        else -> null
    }
    val turning = moveXyz && movePad.group == MovePadGroup.Rotation
    val byEffect = (moveTurn?.effect ?: -1) >= 0
    return PanelPlan(shown, turn, moveTurn, pad, named, known, if (turning) (if (byEffect || movePad.z) ROTATE_TAB else TILT_TAB) else shown, if (turning && byEffect) moveTurn else turn)
}

internal val TransformTabNames = listOf(R.string.a11y_tab_move, R.string.a11y_tab_rotate, R.string.panel_size, R.string.a11y_tab_tilt, R.string.a11y_tab_skew, R.string.a11y_tab_pivot)

internal val TransformTargets = listOf(
    KeyTarget(PropRef.Location, "0.000000,0.000000,0.000000"),
    KeyTarget(PropRef.Rotation, "0.000000"),
    KeyTarget(PropRef.Scale, "1.000000,1.000000"),
    KeyTarget(PropRef.Tilt, "0.000000,0.000000"),
    KeyTarget(PropRef.Skew, "0.000000,0.000000"),
    KeyTarget(PropRef.Pivot, "0.000000,0.000000,0.000000"),
)

internal fun transformTabs(basic: Boolean, desktop: Boolean = true) = if (basic || !desktop) listOf(0, ROTATE_TAB, SIZE_TAB, SKEW_TAB) else (0..PIVOT_TAB).toList()

internal fun app.absentmotion.model.Layer.hasTilt(): Boolean =
    tilt.any { kotlin.math.abs(it) > 1e-4f } ||
        element(PropRef.Tilt)?.children?.any { it.name == "kf" } == true ||
        PropRef.TiltAxes.any { element(it)?.children?.any { c -> c.name == "kf" } == true }

internal const val ROTATE_TAB = 1
internal const val SIZE_TAB = 2
internal const val TILT_TAB = 3
internal const val SKEW_TAB = 4
internal const val PIVOT_TAB = 5

@Composable
private fun FrameButton(icon: ImageVector, description: String, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit = {}) {
    Box(modifier.tutorialGuard().then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier), contentAlignment = Alignment.Center) {
        PanelIcon(icon, Am.OnDark, description = description)
        HoldName(description)
    }
}

@Composable
fun ValueKeypad(request: KeypadRequest, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val fields = request.fields
    if (fields.isEmpty()) return
    BackHandler(onBack = onClose)
    val anchor = remember(request) { app.absentmotion.ui.editor.panels.ValueBoxes.take(request) }
    if (anchor != null) return app.absentmotion.ui.editor.panels.InlineValue(request, anchor, onClose, modifier)
    var active by remember(request) { mutableIntStateOf(request.active.coerceIn(0, fields.lastIndex)) }
    val texts = remember(request) { mutableStateListOf<String>().apply { fields.forEach { add(formatPlain(it.value)) } } }
    var selected by remember(request) { mutableStateOf(true) }
    var ready by remember(request) { mutableStateOf(false) }
    val settle = androidx.compose.ui.platform.LocalViewConfiguration.current.doubleTapTimeoutMillis
    androidx.compose.runtime.LaunchedEffect(request) { kotlinx.coroutines.delay(settle); ready = true }

    fun type(c: Char) {
        val t = texts[active]
        texts[active] = when {
            selected -> if (c == '.') "0." else "$c"
            c == '.' -> if ('.' in t) t else if (t.isEmpty() || t == "-") t + "0." else "$t."
            t == "0" -> "$c"
            t == "-0" -> "-$c"
            t.length >= MAX_DIGITS -> t
            else -> t + c
        }
        selected = false
    }
    fun backspace() {
        texts[active] = if (selected) "" else texts[active].dropLast(1)
        selected = false
    }
    fun flipSign() {
        val t = texts[active]
        texts[active] = if (t.startsWith("-")) t.drop(1) else "-$t"
        selected = false
    }
    fun done() {
        request.onDone(app.absentmotion.ui.editor.panels.typedValues(fields, texts))
        onClose()
    }

    val silent = remember { MutableInteractionSource() }
    val keys = remember { androidx.compose.ui.focus.FocusRequester() }
    androidx.compose.runtime.LaunchedEffect(Unit) { runCatching { keys.requestFocus() } }
    app.absentmotion.ui.editor.panels.NativeOverlayLayer {
    Column(modifier.focusRequester(keys).focusable().onPreviewKeyEvent { event ->
        if (event.type != androidx.compose.ui.input.key.KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (event.key) {
            androidx.compose.ui.input.key.Key.Backspace -> backspace()
            androidx.compose.ui.input.key.Key.Enter, androidx.compose.ui.input.key.Key.NumPadEnter -> done()
            androidx.compose.ui.input.key.Key.Tab -> { active = (active + (if (event.isShiftPressed) fields.size - 1 else 1)) % fields.size; selected = true }
            else -> when (val c = keypadChar(event.utf16CodePoint.toChar())) {
                null -> return@onPreviewKeyEvent false
                '-' -> flipSign()
                else -> type(c)
            }
        }
        true
    }) {
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black.copy(alpha = 0.8f)).clickable(silent, null) { if (ready) onClose() })
        Column(Modifier.fillMaxWidth().height(247.dp).background(Am.TimelineBg).clickable(silent, null) {}.padding(horizontal = 6.dp)) {
            Spacer(Modifier.height(7.5.dp))
            Row(Modifier.height(40.dp), Arrangement.spacedBy(5.dp)) {
                fields.forEachIndexed { i, field ->
                    KeypadBox(
                        listOfNotNull(field.label.ifEmpty { null }, keypadRange(field.min, field.max, field.unit).takeIf { fields.size <= 2 }).joinToString("  "),
                        texts[i] + field.unit, KeypadLabels[i % KeypadLabels.size], i == active, selected,
                        Modifier.weight(1f), keypadOutside(texts[i], field.min, field.max),
                    ) {
                        active = i
                        selected = true
                    }
                }
            }
            Spacer(Modifier.height(12.8.dp))
            KeyGrid({ if (ready) type(it) }, { if (ready) backspace() }, { if (ready) flipSign() }, { if (ready) done() })
        }
    }
    }
}

private const val MAX_DIGITS = 12
private val KeypadLabels get() = listOf(PanelGreen, Am.OnDark, Am.Cool)
private val KeyShape = RoundedCornerShape(4.dp)

@Composable
private fun KeypadBox(label: String, text: String, labelColor: Color, active: Boolean, selected: Boolean, modifier: Modifier, outside: Boolean, onClick: () -> Unit) {
    Box(
        modifier.fillMaxHeight().clip(KeyShape).background(if (active) PanelDark else Am.PanelInset)
            .then(if (active) Modifier.border(1.dp, PanelGreen, KeyShape) else Modifier)
            .clickable(onClick = onClick),
    ) {
        Text(label, Modifier.padding(start = 5.dp, top = 5.dp), color = labelColor, fontSize = 10.5.sp, maxLines = 1, softWrap = false)
        Text(
            text,
            Modifier.align(Alignment.BottomEnd).padding(end = 7.dp, bottom = 1.dp)
                .then(if (active && selected) Modifier.background(Am.CoolDeep) else Modifier),
            color = if (outside) Am.Gold else Am.OnDark, fontSize = 17.5.sp, maxLines = 1, softWrap = false,
        )
    }
}

@Composable
private fun KeyGrid(onDigit: (Char) -> Unit, onBackspace: () -> Unit, onSign: () -> Unit, onDone: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().height(174.2.dp)) {
        val gap = 5.dp
        val w = (maxWidth - gap * 3) / 4
        val h = 39.8.dp
        fun at(col: Int, row: Int, rows: Int = 1) = Modifier.offset((w + gap) * col, (h + gap) * row).size(w, h * rows + gap * (rows - 1))

        val digits = listOf("789", "456", "123")
        digits.forEachIndexed { row, chars ->
            chars.forEachIndexed { col, c -> KeyCap(at(col, row), DigitKey, { onDigit(c) }) { KeyText(c.toString()) } }
        }
        KeyCap(at(0, 3), SymbolKey, onSign) { KeyText("\u00B1") }
        KeyCap(at(1, 3), DigitKey, { onDigit('0') }) { KeyText("0") }
        KeyCap(at(2, 3), SymbolKey, { onDigit('.') }) { KeyText(".") }
        KeyCap(at(3, 0), SymbolKey, onBackspace) { PanelIcon(PanelIcons.Backspace, Am.OnDark, description = stringResource(R.string.a11y_backspace)); HoldName(stringResource(R.string.a11y_backspace)) }
        KeyCap(at(3, 1, 3), TickKey, onDone) { PanelIcon(PanelIcons.Check, Am.OnDark, size = 30.dp, description = stringResource(R.string.done)); HoldName(stringResource(R.string.done)) }
    }
}

private val DigitKey get() = Am.KeyDigit
private val SymbolKey get() = Am.KeySymbol
private val TickKey get() = Am.Well

@Composable
private fun KeyCap(modifier: Modifier, color: Color, onClick: () -> Unit, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    Box(modifier.shadow(2.dp, KeyShape).clip(KeyShape).background(color).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        content()
    }
}

@Composable
private fun KeyText(text: String) {
    Text(text, color = Am.OnDark, fontSize = 21.5.sp, maxLines = 1, softWrap = false)
}
