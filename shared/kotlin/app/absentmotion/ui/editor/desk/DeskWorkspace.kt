package app.absentmotion.ui.editor

import app.absentmotion.ui.home.timelineBack
import app.absentmotion.desk.Shortcut
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import app.absentmotion.R
import kotlinx.coroutines.flow.drop
import app.absentmotion.editor.*
import app.absentmotion.model.shownName
import app.absentmotion.platform.Hint
import app.absentmotion.platform.LocalContext
import app.absentmotion.platform.resizeCursor
import app.absentmotion.ui.home.EmbedRequest
import app.absentmotion.ui.home.handCursor
import app.absentmotion.ui.home.hoverFill
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.PressIndication
import app.absentmotion.ui.theme.Presence
import app.absentmotion.ui.theme.Swap
import app.absentmotion.ui.tutorial.tutorialGuard
import app.absentmotion.ui.tutorial.tutorialTarget
import app.absentmotion.ui.tutorial.Tutorial

private const val RailWidth = 56
private const val MeterWidth = 28
private const val InspectorRail = 44
private const val DividerWidth = 7
private const val LibraryMin = 212f
private const val LibraryMax = 440f
private const val InspectorMin = 384f
private const val InspectorMax = 560f
private val MinPreview = 320.dp
private const val TimelineMinDp = 180f

internal object DeskDividerMath {
    fun limit(raw: Float, min: Float, max: Float): Float = raw.coerceIn(min, max.coerceAtLeast(min))
}

private class DividerDrag(val value: () -> Float, val min: () -> Float, val max: () -> Float, val grows: Int, val set: (Float) -> Unit)

@Composable
internal fun DeskWorkspace(state: EditorState, onExit: () -> Unit, library: AddLibrary) {
    val press = remember(Am.PressEditor) { PressIndication(Am.PressEditor, true) }
    CompositionLocalProvider(LocalIndication provides press) {
        DeskCursorHost(Modifier.fillMaxSize()) { DeskWorkspaceBody(state, onExit, library) }
    }
}

@Composable
private fun DeskWorkspaceBody(state: EditorState, onExit: () -> Unit, library: AddLibrary) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("desk-workspace", android.content.Context.MODE_PRIVATE) }
    var libraryWidth by remember { mutableFloatStateOf(prefs.getFloat("libraryWidth", 300f).coerceIn(LibraryMin, LibraryMax)) }
    var inspectorWidth by remember { mutableFloatStateOf(prefs.getFloat("inspectorWidth", 400f).coerceIn(InspectorMin, InspectorMax)) }
    var timelineFraction by remember { mutableFloatStateOf(prefs.getFloat("timelineFraction", .34f).coerceIn(.1f, .6f)) }
    var libraryOpen by remember { mutableStateOf(prefs.getBoolean("libraryOpen", true)) }
    var inspectorOpen by remember { mutableStateOf(prefs.getBoolean("inspectorOpen", true)) }
    var soloLibrary by remember { mutableStateOf(false) }
    var soloInspector by remember { mutableStateOf(false) }
    var spacious by remember { mutableStateOf(true) }
    var libraryTab by remember { mutableIntStateOf(0) }
    var settings by DeskGear::open
    DisposableEffect(Unit) { onDispose { DeskGear.open = false } }
    var previewBounds by remember { mutableStateOf(Rect.Zero) }
    var rootOrigin by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    LaunchedEffect(libraryWidth, inspectorWidth, timelineFraction, libraryOpen, inspectorOpen) {
        kotlinx.coroutines.delay(300)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            prefs.edit().putFloat("libraryWidth", libraryWidth).putFloat("inspectorWidth", inspectorWidth).putFloat("timelineFraction", timelineFraction).putBoolean("libraryOpen", libraryOpen).putBoolean("inspectorOpen", inspectorOpen).apply()
        }
    }
    LaunchedEffect(state.selectedId, MultiSelect.active, state.drawing) { if (state.selectedId != null || MultiSelect.active || state.drawing is PointMode) { soloInspector = true; soloLibrary = false } }
    LaunchedEffect(state.addOpen) { if (state.addOpen) state.addOpen = false }
    LaunchedEffect(state) { snapshotFlow { state.revealCount }.drop(1).collect { if (spacious) inspectorOpen = true else { soloInspector = true; soloLibrary = false } } }
    val tour = Tutorial.running && state.projectId == state.settings.tutorialProject
    val tourUsesLibrary = tour && state.settings.tutorialStep in listOf("picture", "text", "sound")
    val modal = settings || state.exportOpen || state.effectBrowserOpen || state.quickEffectsOpen || state.historyOpen || state.cameraOpen || state.tutorialAnimation != null ||
        state.presetsOpen || state.toolOpen != 0 || state.userTool != null || state.pointsAsk != null || state.easingHint || state.ungroupAsk ||
        (state.drawing != null && state.drawing !is PointMode) || state.fullColor != null || state.keypad != null || EmbedRequest.templateId != null
    LaunchedEffect(modal) { if (!modal) focusRequester.requestFocus() }
    val togglePanel: (Boolean) -> Unit = remember {
        { library ->
            if (library) { if (spacious) libraryOpen = !libraryOpen else { soloLibrary = !soloLibrary; if (soloLibrary) soloInspector = false } }
            else { if (spacious) inspectorOpen = !inspectorOpen else { soloInspector = !soloInspector; if (soloInspector) soloLibrary = false } }
        }
    }
    DisposableEffect(togglePanel) {
        app.absentmotion.ui.editor.DeskDrop.panelKey = togglePanel
        onDispose { if (app.absentmotion.ui.editor.DeskDrop.panelKey === togglePanel) app.absentmotion.ui.editor.DeskDrop.panelKey = null }
    }
    SizedBox(Modifier.fillMaxSize().onGloballyPositioned { rootOrigin = it.positionInWindow() }.background(Am.TopBar).onPreviewKeyEvent {
        val library = if (it.type == KeyEventType.KeyDown && !modal && app.absentmotion.ui.home.DeskModals.open == 0 && !app.absentmotion.platform.textFieldFocused()) app.absentmotion.ui.editor.DeskDrop.panelChord(it) else null
        if (library != null) togglePanel(library)
        library != null
    }.focusRequester(focusRequester).focusable()) { maxWidth, maxHeight ->
        val both = (maxWidth - RailWidth.dp - MeterWidth.dp - 2 * DividerWidth.dp - MinPreview).value >= LibraryMin + InspectorMin
        SideEffect { spacious = both }
        val libraryShown = if (both) libraryOpen else soloLibrary && (!tour || tourUsesLibrary)
        val inspectorShown = if (tour) both || !libraryShown else if (both) inspectorOpen else soloInspector
        val room = (maxWidth - RailWidth.dp - MeterWidth.dp - 2 * DividerWidth.dp - MinPreview - (if (inspectorShown) 0.dp else InspectorRail.dp)).value.coerceAtLeast(0f)
        val inspectorNow = if (inspectorShown) (if (libraryShown) inspectorWidth.coerceAtMost((room - LibraryMin).coerceAtLeast(0f)) else inspectorWidth.coerceAtMost(room)).coerceIn(minOf(InspectorMin, room), room.coerceAtLeast(0f)) else 0f
        val libraryNow = if (libraryShown) libraryWidth.coerceAtMost((room - inspectorNow).coerceAtLeast(0f)).coerceIn(minOf(LibraryMin, (room - inspectorNow).coerceAtLeast(0f)), (room - inspectorNow).coerceAtLeast(0f)) else 0f
        val closeLibrary = { if (both) libraryOpen = false else soloLibrary = false }
        val closeInspector = { if (both) inspectorOpen = false else soloInspector = false }
        val timelineHeight = (maxHeight * timelineFraction).coerceIn(180.dp, (maxHeight * .6f).coerceAtLeast(180.dp))
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().weight(1f)) {
                DeskLibraryRail(libraryTab, libraryShown, Modifier.width(RailWidth.dp).fillMaxHeight().stillLayer(state)) { index ->
                    val next = !(libraryShown && libraryTab == index)
                    libraryTab = index
                    if (both) libraryOpen = next else { soloLibrary = next; if (next) soloInspector = false }
                }
                DeskMasterMeter(state, DeskRailHeight, Modifier.width(MeterWidth.dp).fillMaxHeight())
                if (libraryShown) {
                    DeskLibrary(state, library, libraryTab, Modifier.width(libraryNow.dp).fillMaxHeight().stillLayer(state), closeLibrary)
                    DeskDivider(true, DividerDrag({ libraryNow }, { LibraryMin }, { minOf(LibraryMax, room - inspectorNow) }, 1) { libraryWidth = it })
                } else DeskDivider(true, null)
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Box(Modifier.fillMaxWidth().weight(1f).tutorialTarget("preview").onGloballyPositioned { val p = it.positionInWindow(); previewBounds = Rect(p, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat())) }
                        .drawWithContent { drawContent(); if (DeskDrop.outside && previewBounds.contains(DeskDrop.at)) dropOutline() }) {
                        Preview(state, Modifier.fillMaxSize())
                        (state.drawing as? PointMode)?.let { PointOverlay(state, it, Modifier.fillMaxSize()) }
                        Presence(state.previewPanelOpen) { PreviewModePanel(state, Modifier.align(Alignment.CenterEnd)) }
                        HistoryNotes(state, Modifier.align(Alignment.BottomCenter))
                    }
                    DeskTransport(state, Modifier.fillMaxWidth().height(40.dp).tutorialTarget("playbar").tutorialGuard(any = true))
                }
                if (inspectorShown) {
                    DeskDivider(true, DividerDrag({ inspectorNow }, { InspectorMin }, { minOf(InspectorMax, room - libraryNow) }, -1) { inspectorWidth = it })
                    DeskInspector(state, library, Modifier.width(inspectorNow.dp).fillMaxHeight().stillLayer(state), closeInspector)
                } else {
                    DeskDivider(true, null)
                    DeskInspectorRail { if (both) inspectorOpen = true else { soloInspector = true; soloLibrary = false } }
                }
            }
            DeskDivider(false, DividerDrag({ timelineHeight.value }, { TimelineMinDp }, { maxHeight.value * .6f }, -1) { timelineFraction = (it / maxHeight.value).coerceIn(.1f, .6f) })
            Timeline(state, Modifier.fillMaxWidth().height(timelineHeight).then(if (state.settings.timelinePicture) Modifier.timelineBack(state.settings) else Modifier).stillLayer(state, movesInPlayback = true).tutorialTarget("timeline"))
        }
        app.absentmotion.platform.BackHandler(!both && state.drawing !is PointMode && (soloLibrary || soloInspector)) { if (soloInspector) soloInspector = false else soloLibrary = false }
        DeskDropGhost { rootOrigin }
        if (settings) DeskProject(state) { settings = false }
        if (state.effectBrowserOpen) DeskDialog(null, onDismiss = { state.effectBrowserOpen = false }) { app.absentmotion.ui.editor.effects.EffectBrowser(state) }
        if (state.quickEffectsOpen) app.absentmotion.ui.editor.effects.QuickEffectsPalette(state) { state.quickEffectsOpen = false }
        state.tutorialAnimation?.let { id ->
            val close = { state.tutorialAnimation = null }
            DeskDialog(stringResource(R.string.animation_title), width = 740.dp, height = 448.dp, onDismiss = close) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    AnimationChoices(state, setOf(id), close)
                }
            }
        }
        if (state.toolOpen != 0 || state.userTool != null) DeskDialog(null, onDismiss = { state.toolOpen = 0; state.userTool = null }) { app.absentmotion.ui.editor.EditorTools(state, app.absentmotion.ui.editor.LocalEditorScope.current) }
        app.absentmotion.ui.editor.UserToolPanel(state)
        app.absentmotion.ui.editor.SplitHost(state)
        app.absentmotion.ui.editor.SmoothSlowmoHost(state)
        if (state.cutoutFix != null) PhoneScreen(Dp.Infinity, onDismiss = { app.absentmotion.ui.editor.FixKeys.owner?.leave() ?: run { state.cutoutFix = null }; focus.clearFocus() }) { app.absentmotion.ui.editor.CutoutFixHost(state) }
        if (state.presetsOpen) DeskDialog(null, onDismiss = { state.presetsOpen = false }) { PresetScreen(state) }
        if (state.drawing != null && state.drawing !is PointMode) PhoneScreen(Dp.Infinity, onDismiss = { state.stepBack(); focus.clearFocus() }) { DrawingEditor(state) }
        DeskTemplateEmbed(state)
    }
    DisposableEffect(previewBounds) {
        DeskPreviewBounds.bounds = previewBounds
        onDispose { DeskPreviewBounds.bounds = Rect.Zero }
    }
}

@Composable
private fun DeskDropGhost(origin: () -> Offset) {
    if (DeskDrop.item == null) return
    Box(Modifier.offset {
        val at = DeskDrop.at
        if (at.isSpecified) IntOffset((at.x - origin().x).toInt() + 12, (at.y - origin().y).toInt() + 12) else IntOffset(-1000, -1000)
    }.size(56.dp).alpha(.7f).clip(RoundedCornerShape(8.dp)).background(Am.Field), Alignment.Center) {
        DeskGhost.picture?.invoke()
    }
}

internal object DeskPreviewBounds { var bounds = Rect.Zero }

@Composable
private fun DeskDivider(horizontal: Boolean, drag: DividerDrag?) {
    val density = LocalDensity.current
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    var dragged by remember { mutableStateOf(false) }
    val latest by rememberUpdatedState(drag)
    val box = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val base = if (horizontal) Modifier.width(7.dp).fillMaxHeight() else Modifier.height(7.dp).fillMaxWidth()
    val interactive = if (drag == null) Modifier else Modifier.testTag("divider-$horizontal-${drag.grows}").hoverable(source).resizeCursor(horizontal).onGloballyPositioned { box[0] = it }.pointerInput(horizontal) {
        fun along(at: Offset): Float = box[0]?.localToRoot(at)?.let { if (horizontal) it.x else it.y } ?: 0f
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val first = latest ?: return@awaitEachGesture
            val origin = along(down.position)
            val start = first.value()
            val lo = first.min()
            val hi = first.max().coerceAtLeast(lo)
            dragged = true
            drag(down.id) { change ->
                change.consume()
                val d = latest ?: return@drag
                val raw = start + d.grows * (along(change.position) - origin) / density.density
                d.set(DeskDividerMath.limit(raw, lo, hi))
            }
            dragged = false
        }
    }
    Box(base.background(Am.TopBar).then(interactive), Alignment.Center) {
        val line = Modifier.background(if (drag != null && (hovered || dragged)) Am.Accent else Am.Line)
        Box(if (horizontal) line.width(if (hovered) 2.dp else 1.dp).fillMaxHeight() else line.height(if (hovered) 2.dp else 1.dp).fillMaxWidth())
    }
}

@Composable
private fun DeskInspectorRail(open: () -> Unit) {
    ShortcutMenuBox(Shortcut.Inspector) { Hint(deskShortcut(R.string.desk_inspector, deskKeys("Inspector", "${DeskMod}2"))) {
        Column(Modifier.width(InspectorRail.dp).fillMaxHeight().background(Am.Panel).hoverFill(0.dp, Am.Field).handCursor().clickable(onClick = open), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(PanelIcons.RgbSliders, stringResource(R.string.desk_inspector), Modifier.padding(top = 12.dp).size(24.dp), tint = Am.OnDark)
        }
    } }
}

internal object DeskGear { var open by mutableStateOf(false) }

@Composable
internal fun RowScope.DeskTopBar(state: EditorState, onExit: () -> Unit, menu: @Composable () -> Unit) {
    DeskIcon(ChromeIcons.Exit, stringResource(R.string.topbar_exit_to_project_list), action = onExit)
    menu()
    Row(Modifier.weight(1f).padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (state.inGroup) GroupCrumbs(state, 14.sp) { it() }
        else Text(state.project.title, Modifier.weight(1f, fill = false), color = Am.OnDark, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("${state.scene.width} × ${state.scene.height} · ${state.scene.fps} fps", Modifier.padding(start = 12.dp), color = Am.OnDarkDim, fontSize = 12.sp, maxLines = 1, softWrap = false)
    }
    Box(Modifier.tutorialTarget("undo")) { DeskIcon(ChromeIcons.Undo, deskShortcut(R.string.play_undo, deskKeys("Undo", "${DeskMod}Z")), state.canUndo, shortcut = Shortcut.Undo) { state.undo() } }
    Box(Modifier.tutorialTarget("redo")) { DeskIcon(ChromeIcons.Redo, deskShortcut(R.string.play_redo, deskKeys("Redo", DeskRedoKeys)), state.canRedo, shortcut = Shortcut.Redo) { state.redo() } }
    Box(Modifier.tutorialTarget("gear")) { DeskIcon(ChromeIcons.Gear, stringResource(R.string.topbar_project_settings)) { DeskGear.open = true } }
    ShortcutMenuBox(Shortcut.Export) { Hint(deskShortcut(R.string.desk_export, deskKeys("Export", "${DeskMod}E"))) {
        Box(Modifier.padding(start = 8.dp, end = 2.dp).height(32.dp).tutorialTarget("export").tutorialGuard().clip(RoundedCornerShape(8.dp)).background(Am.Accent).clickable { state.playing = false; state.exportOpen = true }.padding(horizontal = 16.dp), Alignment.Center) {
            Text(stringResource(if (state.inGroup) R.string.export_group else R.string.desk_export), color = Am.OnAccent, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    } }
}

private val Tabular: TextStyle @androidx.compose.runtime.Composable get() = TextStyle(fontFeatureSettings = "tnum", fontFamily = androidx.compose.material3.LocalTextStyle.current.fontFamily)

@Composable
private fun DeskTimecode(state: EditorState, total: Boolean) {
    Text(TimelineMath.timecode(state.playheadFrame, state.scene.fps), color = Am.OnDark, fontSize = 13.sp, style = Tabular, maxLines = 1, softWrap = false)
    if (total) Text(" / " + TimelineMath.timecode(state.scene.lastFrame + 1, state.scene.fps), color = Am.OnDarkDim, fontSize = 13.sp, style = Tabular, maxLines = 1, softWrap = false)
}

@Composable
private fun DeskTransport(state: EditorState, modifier: Modifier) {
    var muted by remember { mutableStateOf(false) }
    DisposableEffect(muted) {
        state.engine.audio?.muted = muted
        onDispose { state.engine.audio?.muted = false }
    }
    SizedBox(modifier.background(Am.TimelineBg)) { maxWidth, _ ->
        val mute = muted || maxWidth >= 412.dp
        val room = maxWidth - if (mute) 32.dp else 0.dp
        val steps = room >= 640.dp
        val total = room >= 520.dp
        val skips = room >= 440.dp
        val fit = room >= 400.dp
        val loop = room >= 380.dp
        val centre = 32.dp * (3 + (if (skips) 2 else 0) + (if (loop) 1 else 0))
        val tools = 32.dp * (if (mute) 5 else 4) + (if (fit) 48.dp else 0.dp) + (if (steps) 64.dp else 0.dp)
        val centred = (maxWidth - 16.dp - centre) / 2 >= tools
        Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) { DeskTimecode(state, total) }
            if (skips) DeskIcon(ChromeIcons.SkipBack, deskShortcut(R.string.play_skip_back, deskKeys("SkipBack", "↑")), size = 32.dp, shortcut = Shortcut.SkipBack, onLongClick = { state.playing = false; state.skipToStart() }) { state.playing = false; state.skipBack() }
            DeskIcon(DrawingIcons.Prev, deskShortcut(R.string.desk_previous_frame, deskKeys("PreviousFrame", "←")), size = 32.dp, shortcut = Shortcut.PreviousFrame) { state.playing = false; state.stepTo(state.playheadFrame - 1) }
            PlaybackControl(state, Modifier.size(32.dp).tutorialTarget("play"), desktop = true)
            DeskIcon(DrawingIcons.Next, deskShortcut(R.string.desk_next_frame, deskKeys("NextFrame", "→")), size = 32.dp, shortcut = Shortcut.NextFrame) { state.playing = false; state.stepTo(state.playheadFrame + 1) }
            if (skips) DeskIcon(ChromeIcons.SkipForward, deskShortcut(R.string.play_skip_forward, deskKeys("SkipForward", "↓")), size = 32.dp, shortcut = Shortcut.SkipForward, onLongClick = { state.playing = false; state.skipToEnd() }) { state.playing = false; state.skipForward() }
            if (loop) DeskIcon(ChromeIcons.PlayRepeat, stringResource(R.string.desk_loop), active = state.settings.loopingPlay, size = 32.dp) { state.settings.loopingPlay = !state.settings.loopingPlay }
            Row(if (centred) Modifier.weight(1f) else Modifier, Arrangement.End, Alignment.CenterVertically) {
                Box(Modifier.size(32.dp), Alignment.Center) { Hint(stringResource(R.string.a11y_animate)) { AnimateButton(state, Modifier) } }
                Box(Modifier.size(32.dp), Alignment.Center) { Hint(stringResource(R.string.transition_title)) { TransitionButton(state, Modifier.tutorialTarget("transition"), compact = true) } }
                if (steps) DeskIcon(ChromeIcons.Minus, stringResource(R.string.a11y_zoom_out), size = 32.dp) { state.zoomStep(false) }
                if (fit) Hint(stringResource(R.string.desk_fit)) {
                    Box(Modifier.height(32.dp).widthIn(min = 48.dp).clip(RoundedCornerShape(6.dp)).clickable { state.resetCanvasView() }.padding(horizontal = 6.dp), Alignment.Center) {
                        Text("${(state.canvasZoom * 100).toInt()}%", color = Am.OnDark, fontSize = 12.sp, style = Tabular, maxLines = 1)
                    }
                }
                if (steps) DeskIcon(ChromeIcons.Plus, stringResource(R.string.a11y_zoom_in), size = 32.dp) { state.zoomStep(true) }
                if (mute) DeskIcon(if (muted) PanelIcons.AudioMuted else AudioIcons.Speaker, stringResource(R.string.desk_mute), active = muted, size = 32.dp, iconSize = if (muted) DpSize(18.dp, 18.dp) else DpSize(24.dp, 24.dp)) { muted = !muted }
                var copyMenu by remember { mutableStateOf(false) }
                Box { DeskIcon(ChromeIcons.CopyPaste, stringResource(R.string.play_copy_paste), size = 32.dp) { copyMenu = true }; Presence(copyMenu) { CopyPasteMenu(state, below = true) { copyMenu = false } } }
                DeskIcon(if (state.previewPanelOpen) ChromeIcons.PreviewModeOpen else ChromeIcons.PreviewMode, stringResource(R.string.play_preview_mode), active = state.previewPanelOpen, size = 32.dp, iconSize = DpSize(20.dp, 30.dp)) { state.previewPanelOpen = !state.previewPanelOpen }
            }
        }
    }
}

@Composable
private fun DeskInspector(state: EditorState, library: AddLibrary, modifier: Modifier, close: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    var parentMenu by remember { mutableStateOf(false) }
    val textUi = remember { TextEditUi() }
    val layer = state.selectedId?.let { state.scene.layer(it) }
    Column(modifier.background(Am.Panel).tutorialTarget("inspector")) {
        Row(Modifier.fillMaxWidth().height(44.dp).padding(start = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            val volume = layer != null && !MultiSelect.active && state.volumeOpen && state.panel == EditorPanel.Tools
            if (state.selectedId != null && (state.panel == EditorPanel.EditText || volume)) Box(Modifier.tutorialTarget("back")) {
                DeskIcon(ChromeIcons.Back, stringResource(R.string.topbar_back)) {
                    if (!volume) state.stepBack()
                    else if (state.easingOpen) state.easingOpen = false
                    else if (state.valueCurveOpen) state.valueCurveOpen = false
                    else state.volumeOpen = false
                }
            }
            else if (layer != null && !MultiSelect.active) Icon(deskLayerIcon(layer), null, Modifier.padding(start = 4.dp).size(20.dp), tint = Am.OnDarkDim)
            if (layer != null && !MultiSelect.active) key(layer.id) { DeskNameField(layer.shownName(), Modifier.weight(1f).padding(horizontal = 2.dp), state, clearable = layer.label.isNotBlank()) { state.renameLayer(layer.id, it) } }
            else Text(
                if (MultiSelect.active) pluralStringResource(R.plurals.structure_layers_selected, MultiSelect.ids.size, MultiSelect.ids.size.toString()) else layer?.label ?: stringResource(R.string.desk_inspector),
                Modifier.weight(1f).padding(horizontal = 8.dp), color = Am.OnDark, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (state.selectedId != null && !MultiSelect.active) {
                Box { DeskParentButton { parentMenu = true }; Presence(parentMenu) { ParentMenu(state, below = true) { parentMenu = false } } }
                DeskIcon(ChromeIcons.Duplicate, deskShortcut(R.string.effects_duplicate, deskKeys("Duplicate", "${DeskMod}D")), shortcut = Shortcut.Duplicate) { state.duplicateSelected() }
                DeskIcon(ChromeIcons.Trash, deskShortcut(R.string.topbar_delete_layer, deskKeys("Delete", "Delete")), shortcut = Shortcut.Delete) { state.deleteSelected() }
                Box { DeskIcon(ChromeIcons.More, stringResource(R.string.topbar_layer_menu)) { menu = true }; if (menu) LayerMenu(state) { menu = false } }
            }
            DeskIcon(ChromeIcons.Close, deskShortcut(R.string.action_close, deskKeys("Inspector", "${DeskMod}2")), shortcut = Shortcut.Inspector, action = close)
        }
        when {
            MultiSelect.active -> DeskMulti(state, Modifier.weight(1f).fillMaxWidth())
            state.selectedId == null -> DeskProjectPanel(state, Modifier.weight(1f).fillMaxWidth())
            state.panel == EditorPanel.EditText && state.selectedLayer?.kind == "text" -> TextEditor(state, textUi, embedded = true)
            else -> DeskLayerArea(state, Modifier.weight(1f).fillMaxWidth())
        }
    }
    if (textUi.browser) androidx.compose.ui.window.Dialog({ textUi.browser = false }, androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = false, dismissOnClickOutside = false)) {
        DeskDialog(stringResource(R.string.show_all_fonts), onDismiss = { textUi.browser = false }) { TextFontBrowser(state, textUi) }
    }
}

@Composable
private fun DeskLayerArea(state: EditorState, modifier: Modifier) {
    Box(modifier.tutorialTarget(if (state.panel == EditorPanel.Tools) "tools" else "panel")) {
        val curveOverlay = state.easingOpen || state.valueCurveOpen
        Swap(
            when {
                state.drawing is PointMode -> "points" to curveOverlay
                state.volumeOpen && state.panel == EditorPanel.Tools -> "volume" to curveOverlay
                state.panel == EditorPanel.Tools -> "tools" to state.valueCurveOpen
                else -> Triple(state.panel, state.easingOpen, state.valueCurveOpen)
            },
            Modifier.fillMaxSize(),
        ) {
            when {
                state.valueCurveOpen && state.selected != null -> state.selected?.let { sel ->
                    app.absentmotion.ui.editor.panels.ValueCurvePanel(state, sel, state.keyTarget?.ref, Modifier.fillMaxSize())
                }
                state.drawing is PointMode -> (state.drawing as? PointMode)?.let { mode ->
                    Column(Modifier.fillMaxSize()) {
                        PointTopBar(state, mode, Modifier.fillMaxWidth().height(40.dp))
                        Box(Modifier.fillMaxWidth().weight(1f)) {
                            if (state.easingOpen) app.absentmotion.ui.editor.panels.EasingPanel(state, Modifier.fillMaxSize())
                            else PointPanel(state, mode)
                        }
                    }
                }
                state.volumeOpen && state.panel == EditorPanel.Tools -> key(state.selectedId) { VolumePanel(state, Modifier.fillMaxSize()) }
                state.panel == EditorPanel.Tools -> LayerTools(state, Modifier.fillMaxWidth().align(Alignment.TopCenter), side = true)
                else -> LayerPanel(state, Modifier.fillMaxSize())
            }
        }
        Swap(state.keypad, Modifier.fillMaxSize(), rise = 0.dp) {
            state.keypad?.let { ValueKeypad(it, onClose = { state.keypad = null }, Modifier.fillMaxSize()) }
        }
    }
}

internal fun finishDeskDrop(state: EditorState, at: Offset, add: () -> Unit) {
    val frame = DeskDrop.frameAt(at)
    if (frame != null) { state.frame = frame.coerceAtLeast(0); state.landNext(DeskDrop.slotAt(at), 1); add() }
    else if (DeskPreviewBounds.bounds.contains(at)) add()
}
