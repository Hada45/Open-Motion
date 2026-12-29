package app.absentmotion.ui.editor

import app.absentmotion.desk.wheel
import app.absentmotion.ui.home.timelineBack
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import app.absentmotion.ui.AppDialog
import kotlinx.coroutines.flow.collectLatest
import app.absentmotion.media.videoUris
import app.absentmotion.ui.adaptive.deskLayout
import app.absentmotion.platform.Log
import app.absentmotion.platform.BackHandler
import app.absentmotion.audio.soundUri
import app.absentmotion.ai.AiKind
import app.absentmotion.ai.aiMarks
import app.absentmotion.ai.matteSeconds
import app.absentmotion.ai.processFromMs
import app.absentmotion.ai.smoothSource
import app.absentmotion.ai.withSlowmo
import app.absentmotion.editor.addSplitParts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.clip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.key
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import app.absentmotion.editor.canTrack
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.MultiSelect
import app.absentmotion.editor.stepBack
import app.absentmotion.editor.ungroupQuestion
import app.absentmotion.editor.ungroupSelected
import app.absentmotion.ui.editor.panels.FullColorPicker
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.FadeOver
import app.absentmotion.ui.theme.Motion
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import app.absentmotion.ui.theme.Presence
import app.absentmotion.ui.theme.Swap
import app.absentmotion.ui.theme.enterFade
import app.absentmotion.ui.theme.presence
import app.absentmotion.editor.FullColor
import androidx.compose.runtime.remember
import app.absentmotion.model.mediaUris
import androidx.compose.ui.res.stringResource
import app.absentmotion.R
import app.absentmotion.ui.tutorial.tutorialGuard
import app.absentmotion.ui.tutorial.tutorialTarget
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.focus.onFocusChanged
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import app.absentmotion.ui.home.DialogPill

internal val LocalEditorScope = staticCompositionLocalOf<CoroutineScope> { error("outside the editor") }

@Composable
fun EditorScreen(state: EditorState, onExit: () -> Unit) {
    val scope = rememberCoroutineScope()
    EditorSession(state, scope)
    CompositionLocalProvider(LocalEditorScope provides scope, LocalDeskEditor provides deskLayout) {
        Box(Modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    app.absentmotion.editor.PreviewCache.interaction()
                    if (event.type == androidx.compose.ui.input.pointer.PointerEventType.Scroll && deskLayout && app.absentmotion.desk.DeskShortcuts.wheel(state, event, onExit)) event.changes.forEach { it.consume() }
                }
            }
        }) {
            EditorBody(state, onExit)
            if (!state.lookOnly) {
                ToolTicks(state)
                StylePasteHost(state)
            }
            state.enhanceCompare?.let { images ->
                app.absentmotion.ui.editor.panels.NativeOverlayLayer {
                    app.absentmotion.ui.home.ToolSheet(stringResource(R.string.ai_compare), { state.enhanceCompare = null }, bottom = {
                        app.absentmotion.ui.home.BigButton(stringResource(R.string.action_close), Modifier.fillMaxWidth().padding(16.dp)) { state.enhanceCompare = null }
                    }) {
                        app.absentmotion.ui.editor.effects.EnhanceCompare(images, Modifier.padding(vertical = 16.dp))
                    }
                }
            }
            val color = remember { arrayOfNulls<FullColor>(1) }.also { if (state.fullColor != null) it[0] = state.fullColor }[0]
            Presence(state.fullColor != null) { color?.let { app.absentmotion.ui.editor.panels.NativeOverlayLayer { PhoneScreen(onDismiss = { state.endGesture(); state.fullColor = null }, title = stringResource(R.string.color), onConfirm = { state.endGesture(); state.fullColor = null }) { Box(Modifier.fillMaxSize().presence(rise = 16.dp)) { FullColorPicker(state, it) } } } } }
            if (state.cameraOpen) app.absentmotion.ui.editor.panels.NativeOverlayLayer { EditorCamera(state, scope) }
            if (state.captionsOpen) app.absentmotion.ui.editor.panels.NativeOverlayLayer { CaptionsSheet(state) { state.captionsOpen = false } }
            if (state.recordOpen) app.absentmotion.ui.editor.panels.NativeOverlayLayer { RecordSheet(state, { state.recordOpen = false }) }
            if (deskLayout) SourcePickBar(state, Modifier.align(Alignment.BottomCenter).padding(16.dp).widthIn(max = 560.dp).fillMaxWidth().clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp)))
        }
    }
}

@Composable
internal fun EditorSession(state: EditorState, scope: CoroutineScope) {
    LaunchedEffect(state.playing) { state.engine.setPlaying(state.playing) }
    val startContext = LocalContext.current
    LaunchedEffect(state) { StartMedia.uri?.let { StartMedia.uri = null; state.addPicked(startContext, it, alwaysCopy = true) } }
    LaunchedEffect(state) {
        androidx.compose.runtime.snapshotFlow { state.project }.collectLatest { project ->
            app.absentmotion.media.VideoProxies.inUse(state, withContext(kotlinx.coroutines.Dispatchers.Default) { project.videoUris() })
        }
    }
    DisposableEffect(state) { state.copyScope = scope; onDispose { state.copyScope = null; app.absentmotion.media.VideoProxies.inUse(state, emptySet()); app.absentmotion.editor.MultiSelect.clear(); app.absentmotion.ui.editor.DeskDrop.clear() } }
}

@Composable
internal fun EditorUpkeep(state: EditorState) {
    LaunchedEffect(state) { app.absentmotion.media.ModelDetail.budget.drop(1).collect { state.engine.refreshMedia() } }
    LaunchedEffect(state.selectedId) {
        state.beatMarkersOpen = false
        state.beatLinkOpen = false
        state.reframeOpen = false
    }
    LaunchedEffect(state.panel, state.selectedId) {
        state.easingOpen = false
        state.valueCurveOpen = false
        state.expressionRef = null
        state.keypad = null
        if (state.panel == EditorPanel.Tools && state.drawing !is app.absentmotion.editor.PointMode) state.keyTarget = null
    }
}

@Composable
private fun EditorBody(state: EditorState, onExit: () -> Unit) {
    val wide = LocalWide.current
    BackHandler { if (state.previewPanelOpen) state.previewPanelOpen = false else if (!state.stepBack() && !app.absentmotion.platform.PlatformFeatures.desktop && !app.absentmotion.ui.adaptive.DeskLayout.escaping) onExit() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, state) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                state.playing = false
                state.engine.audio?.stop()
                state.endGesture()
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    if (deskLayout) return EditorMain(state, onExit)
    val screen = when {
        !wide && state.panel == EditorPanel.EditText && state.selectedId?.let { state.scene.layer(it) }?.kind == "text" -> "text"
        state.drawing != null && state.drawing !is app.absentmotion.editor.PointMode -> "drawing"
        else -> "editor"
    }
    FadeOver(screen, { app.absentmotion.platform.previewPicture(state) }) {
        when (it) {
            "text" -> TextEditor(state)
            "drawing" -> DrawingEditor(state)
            else -> EditorMain(state, onExit)
        }
    }
}

@Composable
private fun EditorMain(state: EditorState, onExit: () -> Unit) {
    val wide = LocalWide.current
    PointSession(state)
    val addLibrary = rememberAddLibrary(state.settings.demoMode)
    Playback(state)
    EditorUpkeep(state)
    if (state.easingHint) AppDialog(
        onDismissRequest = { state.easingHint = false }, title = { Text(stringResource(if (state.easingBetween) R.string.easing_between_title else R.string.add_keyframes_first)) },
        text = { Text(state.easingElsewhere?.let { stringResource(R.string.easing_keys_elsewhere, stringResource(it)) } ?: stringResource(if (state.easingBetween) R.string.easing_between_text else R.string.easing_needs_at_least_two_keyframes)) },
        confirmButton = { DialogPill(stringResource(R.string.ok)) { state.easingHint = false } },
        containerColor = Am.Field, titleContentColor = Am.OnDark, textContentColor = Am.OnDark,
    )
    if (state.ungroupAsk) AppDialog(
        onDismissRequest = { state.ungroupAsk = false },
        text = { Text(stringResource(state.scene.ungroupQuestion(state.selectedId)), color = Am.OnDark) },
        confirmButton = { DialogPill(stringResource(R.string.layer_tool_ungroup)) { state.ungroupAsk = false; state.ungroupSelected() } },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, editor = true) { state.ungroupAsk = false } },
        containerColor = Am.Field,
    )
    state.pointsAsk?.let { go ->
        AppDialog(
            onDismissRequest = { state.pointsAsk = null },
            text = { Text(stringResource(R.string.shape_points_lose_animation), color = Am.OnDark) },
            confirmButton = { DialogPill(stringResource(R.string.action_continue)) { state.pointsAsk = null; go() } },
            dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, editor = true) { state.pointsAsk = null } },
            containerColor = Am.Field,
        )
    }
    MissingMediaCheck(state)
    Box(Modifier.fillMaxSize()) {
        if (deskLayout) {
            if (app.absentmotion.platform.PlatformFeatures.desktop) DeskWorkspace(state, onExit, addLibrary)
            else Column(Modifier.fillMaxSize().background(Am.TopBar).windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.safeDrawing)) {
                androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    DeskTopBar(state, onExit, app.absentmotion.desk.LocalDeskMenu.current)
                }
                Box(Modifier.fillMaxWidth().weight(1f)) { DeskWorkspace(state, onExit, addLibrary) }
            }
        } else {
            if (wide) WideEditorBody(state, onExit, addLibrary) else PhoneEditorBody(state, onExit, addLibrary)
            SlideOver(state.effectBrowserOpen) { PhoneScreen(onDismiss = { state.effectBrowserOpen = false }, fillWidth = if (!deskLayout && app.absentmotion.ui.adaptive.adaptiveWindowIsWide()) 0.dp else if (wide && LocalConfiguration.current.screenWidthDp >= 900) Dp.Infinity else 720.dp) { app.absentmotion.ui.editor.effects.EffectBrowser(state) } }
            SlideOver(state.presetsOpen) { PhoneScreen { PresetScreen(state) } }
            SlideOver(state.mediaBrowserOpen) { MediaBrowser(state, addLibrary) }
            SlideOver(state.toolOpen != 0 || state.userTool != null) { PhoneScreen(fillWidth = 720.dp) { EditorTools(state, LocalEditorScope.current) } }
            UserToolPanel(state)
            SplitHost(state)
            SmoothSlowmoHost(state)
            SlideOver(state.cutoutFix != null) { CutoutFixHost(state) }
            if (state.quickEffectsOpen) app.absentmotion.ui.editor.panels.NativeOverlayLayer { app.absentmotion.ui.editor.effects.QuickEffectsPalette(state) { state.quickEffectsOpen = false } }
        }
        if (state.beatMarkersOpen) state.selectedLayer?.takeIf { it.soundUri != null }?.let { BeatMarkerSheet(state, it) { state.beatMarkersOpen = false } }
        if (state.reframeOpen) state.selectedLayer?.takeIf { it.canTrack }?.let { ReframeSheet(state, it) { state.reframeOpen = false } }
        if (state.midiMarkersOpen) MidiMarkersDialog(state) { state.midiMarkersOpen = false }
        state.soundTrackPick?.let { SoundTracksDialog(it) }
        if (state.beatLinkOpen) state.selectedLayer?.takeIf { it.soundUri != null }?.let { BeatLinkSheet(state, it) { state.beatLinkOpen = false } }
        state.expressionRef?.let { exprRef ->
            state.selected?.let { exprLayer ->
                app.absentmotion.ui.editor.panels.ExpressionEditorSheet(state, exprLayer, exprRef) {
                    state.expressionRef = null
                }
            }
        }
        LiveEditorLink(state)
    }
}

@Composable
internal fun SplitHost(state: EditorState) {
    val id = state.splitLayer ?: return
    val context = LocalContext.current
    val layer = state.scene.layer(id)
    val fill = layer?.mediaFill?.takeIf { !it.video }
    if (layer == null || fill == null) {
        LaunchedEffect(id) { state.splitLayer = null }
        return
    }
    val rotation = state.scene.media(fill.uri)?.orientation ?: 0
    androidx.compose.runtime.key(id) {
        app.absentmotion.ui.home.SplitLayersScreen(
            app.absentmotion.ui.home.SplitSource(fill.uri, rotation, layer.label, id),
            onAdd = { source, files -> state.addSplitParts(context, source.layerId, source.name, source.rotation, files) },
        ) { state.splitLayer = null }
    }
}

@Composable
internal fun SmoothSlowmoHost(state: EditorState) {
    val id = state.smoothSlowmoLayer ?: return
    val layer = state.scene.layer(id)
    val previous = layer?.aiMarks?.firstOrNull { it.kind == AiKind.Smooth }
    val base = layer?.smoothSource(previous)
    val fill = base?.mediaFill?.takeIf { it.video }
    val media = fill?.uri?.let { previous?.media ?: state.scene.media(it) }
    if (layer == null || base == null || fill == null || media == null) {
        LaunchedEffect(id) { state.smoothSlowmoLayer = null }
        return
    }
    val fromMs = base.processFromMs
    val spanMs = (base.matteSeconds(media) * 1000.0).toInt().coerceAtLeast(100)
    androidx.compose.runtime.key(id) {
        app.absentmotion.ui.home.SmoothSlowmoScreen(
            start = app.absentmotion.ui.home.SlowmoSource(fill.uri, media, fromMs, spanMs, layer.label, id, state.scene.fps),
            engine = state.engine,
            onApply = { output, options ->
                val outMs = ((output.declaration.duration / 1000L).toInt()).coerceAtLeast(1)
                state.edit { scene ->
                    scene.update(id) { current ->
                        current.withSlowmo(output.declaration.uri, fill.uri, options, media, base, outMs)
                    }.withMedia(output.declaration)
                }
                state.panel = EditorPanel.Tools
            },
        ) { state.smoothSlowmoLayer = null }
    }
}

@Composable
internal fun CutoutFixHost(state: EditorState) {
    var shown by remember { androidx.compose.runtime.mutableStateOf(state.cutoutFix) }
    state.cutoutFix?.let { shown = it }
    shown?.let { id -> androidx.compose.runtime.key(id) { CutoutFixScreen(state, id) { state.cutoutFix = null } } }
}

@Composable
internal fun UserToolPanel(state: EditorState) {
    val key = state.userPanel ?: return
    val context = LocalContext.current
    val scope = LocalEditorScope.current
    val tools = app.absentmotion.ui.home.rememberUserTools()
    val tool = tools.firstOrNull { it.key == key }
    LaunchedEffect(tools, key) { if (tools.isNotEmpty() && tool == null) state.userPanel = null }
    androidx.compose.runtime.key(key) {
        app.absentmotion.ui.home.UserToolOpener(tool, remember(state) { state.toolProject(context) }, onAdd = { files ->
            scope.launch { state.oneStep { files.forEach { state.addToolResult(context, android.net.Uri.fromFile(it)) } } }
        }, panel = true) { state.userPanel = null }
    }
}

@Composable
internal fun EditorTools(state: EditorState, scope: kotlinx.coroutines.CoroutineScope) {
    val context = LocalContext.current
    var shown by remember { mutableIntStateOf(state.toolOpen) }
    if (state.toolOpen != 0) shown = state.toolOpen
    var compressFrom by remember { mutableStateOf<android.net.Uri?>(null) }
    val close = { state.toolOpen = 0 }
    BackHandler(state.toolOpen != 0) { close() }
    val add: (List<android.net.Uri>) -> Unit = { uris ->
        state.toolOpen = 0
        state.addOpen = false
        scope.launch { if (uris.size == 1) state.addToolResult(context, uris[0]) else state.oneStep { uris.asReversed().forEach { state.addToolResult(context, it) } } }
    }
    val userKey = state.userTool
    val userTools = app.absentmotion.ui.home.rememberUserTools()
    androidx.compose.runtime.CompositionLocalProvider(app.absentmotion.ui.home.LocalAddToProject provides add) {
        Box(Modifier.fillMaxSize().background(Am.HomeBg)) {
            if (userKey != null) app.absentmotion.ui.home.UserToolOpener(userTools.firstOrNull { it.key == userKey }, remember(state) { state.toolProject(context) }, onAdd = { files ->
                state.userTool = null
                state.addOpen = false
                scope.launch { state.oneStep { files.forEach { state.addToolResult(context, android.net.Uri.fromFile(it)) } } }
            }) { state.userTool = null }
            else when (shown) {
                1 -> app.absentmotion.ui.home.CompressScreen(compressFrom) { close() }
                2 -> app.absentmotion.ui.home.DownloaderScreen(state.store, state.settings, {}, { uri -> compressFrom = uri; state.toolOpen = 1 }) { close() }
                3 -> app.absentmotion.ui.home.TrimScreen { close() }
                4 -> app.absentmotion.ui.home.ExtractAudioScreen { close() }
                5 -> app.absentmotion.ui.home.GifScreen { close() }
                6 -> app.absentmotion.ui.home.EnhanceImageScreen { close() }
                7 -> app.absentmotion.ui.home.SendScreen(state.store, state.projectId) { close() }
                8 -> app.absentmotion.ui.home.ConvertImageScreen { close() }
                9 -> app.absentmotion.ui.home.MergeScreen { close() }
                10 -> app.absentmotion.ui.home.SplitLayersScreen(null, onAdd = { source, files ->
                    state.addSplitParts(context, null, source.name, source.rotation, files)
                    state.addOpen = false
                }) { close() }
                11 -> app.absentmotion.ui.home.SmoothSlowmoScreen(engine = state.engine) { close() }
                12 -> app.absentmotion.ui.home.FrameGrabScreen(state) { close() }
            }
        }
    }
}


@Composable
private fun SlideOver(open: Boolean, content: @Composable () -> Unit) {
    androidx.compose.animation.AnimatedVisibility(
        open,
        enter = androidx.compose.animation.slideInHorizontally(tween(320, easing = Motion.EaseOut)) { it },
        exit = androidx.compose.animation.slideOutHorizontally(tween(260, easing = Motion.EaseIn)) { it },
    ) {
        app.absentmotion.ui.editor.panels.NativeOverlayLayer {
            Box(Modifier.fillMaxSize().pointerInput(Unit) {}) { content() }
        }
    }
}

@Composable
private fun PhoneEditorBody(state: EditorState, onExit: () -> Unit, addLibrary: AddLibrary) {
        var below by remember { mutableStateOf(false) }
        val lifts = liftsForKeyboard(below)
        val density = LocalDensity.current
        val keyboard = with(density) { (WindowInsets.ime.getBottom(density) - WindowInsets.navigationBars.getBottom(density)).coerceAtLeast(0).toDp() }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().background(Am.TopBar).systemBarsPadding().displayCutoutPadding().then(if (lifts) Modifier.imePadding() else Modifier)) {
            val available = maxHeight
            val shown = remember { state.bodyShown }
            SideEffect { state.bodyShown = true }
            val screen = LocalConfiguration.current
            val beside = besidePreview(maxWidth, available)
            val wanted = if (isTablet(screen.smallestScreenWidthDp)) maxOf(280, screen.screenHeightDp * 2 / 5).dp else if (beside) maxOf(280.dp, available) else 280.dp
            val lower = when {
                beside -> available
                lifts && keyboard > 0.dp -> minOf(lowerPanelHeight(available, wanted), if (state.addOpen) AddPopupHeight else (available - EditorBars - TypingPreview).coerceIn(TypingLower, PanelHeight))
                else -> maxOf(lowerPanelHeight(available, wanted), keyboard)
            }
            val scroll = androidx.compose.foundation.rememberScrollState()
            LaunchedEffect(scroll) { androidx.compose.runtime.snapshotFlow { scroll.maxValue }.collect { scroll.scrollTo(it) } }
            val top: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
                EditorTopBar(state, onExit, Modifier.fillMaxWidth().height(42.dp).stillLayer(state).enterFade(skip = shown).tutorialGuard(any = true))
                Box(Modifier.fillMaxWidth().weight(1f).tutorialTarget("preview")) {
                    Preview(state, Modifier.fillMaxSize())
                    (state.drawing as? app.absentmotion.editor.PointMode)?.let { PointOverlay(state, it, Modifier.fillMaxSize()) }
                    Presence(state.previewPanelOpen) { PreviewModePanel(state, Modifier.align(Alignment.CenterEnd).presence(slideX = 0.4f).tutorialGuard(any = true)) }
                    AnimateButton(state, Modifier.align(Alignment.BottomEnd))
                    if (state.settings.transitionInPreview) TransitionButton(state, Modifier.align(Alignment.BottomStart).padding(12.dp).tutorialTarget("transition"))
                    HistoryNotes(state, Modifier.align(Alignment.BottomCenter))
                }
                Box(Modifier.fillMaxWidth().height(46.dp).enterFade(skip = shown).tutorialTarget("playbar")) {
                    PlayBar(state, Modifier.fillMaxSize().stillLayer(state).tutorialGuard(any = true))
                    LevelMeter(state, Modifier.align(Alignment.BottomStart).fillMaxWidth().height(0.75.dp))
                }
            }
            val bottom: @Composable (Modifier) -> Unit = { modifier ->
                Box(modifier.onFocusChanged { below = it.hasFocus }.enterFade(skip = shown).timelineBack(state.settings).tutorialTarget("timeline").verticalScroll(scroll, enabled = lower < wanted)) {
                    Box(Modifier.fillMaxWidth().height(wanted)) {
                        Timeline(state, Modifier.fillMaxSize().stillLayer(state, movesInPlayback = true))
                        LowerPanels(state, addLibrary)
                    }
                }
            }
            if (beside) androidx.compose.foundation.layout.Row(Modifier.fillMaxSize()) {
                Column(Modifier.weight(1f).fillMaxHeight(), content = top)
                bottom(Modifier.weight(1f).height(lower))
            } else Column(Modifier.fillMaxSize()) {
                top()
                bottom(Modifier.fillMaxWidth().height(lower))
            }
        }
}

@Composable
internal fun liftsForKeyboard(below: Boolean): Boolean {
    var kept by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val ime = WindowInsets.ime
    LaunchedEffect(below) {
        if (!below && kept) kotlinx.coroutines.withTimeoutOrNull(500) { androidx.compose.runtime.snapshotFlow { ime.getBottom(density) }.first { it == 0 } }
        kept = below
    }
    return below || kept
}

internal fun besidePreview(width: Dp, height: Dp): Boolean = width >= 560.dp && height < 480.dp && width > height

internal fun lowerPanelHeight(available: Dp, wanted: Dp): Dp = minOf(wanted, maxOf(available - EditorBars - MinPreview, MinLower))

private val EditorBars = 88.dp
private val MinPreview = 120.dp
private val MinLower = 140.dp
private val TypingPreview = 200.dp
private val TypingLower = 110.dp

private val ListPanels = setOf(EditorPanel.Camera, EditorPanel.Light, EditorPanel.Model, EditorPanel.Pose, EditorPanel.Textures, EditorPanel.AdjustText, EditorPanel.Edge)

@Composable
internal fun EditorState.showsTools() = panel == EditorPanel.Tools || panel == EditorPanel.EditText && !LocalWide.current && !deskLayout

@Composable
internal fun LowerPanels(state: EditorState, addLibrary: AddLibrary, top: Boolean = false, transitionHere: Boolean = true) {
    val tools = state.showsTools()
    val curveOverlay = state.easingOpen || state.valueCurveOpen
    Swap(
        when {
            state.sourcePick != null -> "pick"
            state.drawing is app.absentmotion.editor.PointMode -> "points" to curveOverlay
            state.addOpen -> "add"
            MultiSelect.active -> "multi"
            state.selectedId == null -> "button"
            tools -> if (state.volumeOpen) "volume" to curveOverlay else "tools" to state.valueCurveOpen
            else -> Triple(state.panel, state.easingOpen, state.valueCurveOpen)
        },
        if (top) Modifier.fillMaxSize() else Modifier.fillMaxSize().stillLayer(state),
    ) {
        val rail = LocalRail.current
        val lower = Modifier.align(if (top) Alignment.TopCenter else Alignment.BottomCenter).fillMaxWidth().pointerInput(Unit) {}.tutorialGuard(any = true)
        val tall = (top && (rail || !curveOverlay) && (state.panel == EditorPanel.Blending || state.panel == EditorPanel.Effects || state.panel == EditorPanel.MoveTransform || (rail && (state.panel == EditorPanel.BorderShadow || state.panel in ListPanels)))) ||
            (state.panel == EditorPanel.SpriteController && !curveOverlay)
        val nativeScale = rail && (state.panel == EditorPanel.Effects || state.panel == EditorPanel.BorderShadow || state.panel == EditorPanel.Blending)
        when {
            state.sourcePick != null -> SourcePickBar(state, lower)
            state.valueCurveOpen && !rail && state.selected != null -> {
                app.absentmotion.ui.editor.panels.PhoneFit(lower.height(PanelHeight).tutorialTarget("panel")) {
                    state.selected?.let { sel ->
                        app.absentmotion.ui.editor.panels.ValueCurvePanel(state, sel, state.keyTarget?.ref, Modifier.fillMaxSize())
                    }
                }
            }
            state.drawing is app.absentmotion.editor.PointMode -> if (state.easingOpen && !rail) {
                app.absentmotion.ui.editor.panels.PhoneFit(lower.height(PanelHeight).tutorialTarget("panel")) {
                    app.absentmotion.ui.editor.panels.EasingPanel(state, Modifier.fillMaxSize())
                }
            } else {
                Box(lower.height(PanelHeight).background(Am.Panel).tutorialTarget("panel")) { (state.drawing as? app.absentmotion.editor.PointMode)?.let { PointPanel(state, it) } }
            }
            state.addOpen -> AddPopup(state, lower.height(AddPopupHeight).tutorialTarget("add_panel"), addLibrary)
            MultiSelect.active -> MultiBar(state, lower.height(48.dp))
            state.selectedId == null -> {
                if (transitionHere && !state.settings.transitionInPreview) TransitionButton(state, Modifier.align(Alignment.BottomEnd).padding(bottom = 58.dp).tutorialTarget("transition"), fromEnd = true)
                AddButton(state, Modifier.align(Alignment.BottomEnd).tutorialTarget("add"))
            }
            state.volumeOpen && tools -> key(state.selectedId) { app.absentmotion.ui.editor.panels.PhoneFit(lower.height(PanelHeight).tutorialTarget("panel")) { VolumePanel(state, Modifier.fillMaxSize()) } }
            tools -> LayerTools(state, (if (top) lower else lower.height(PanelHeight)).tutorialTarget("tools"), side = top)
            nativeScale -> LayerPanel(state, lower.fillMaxHeight().tutorialTarget("panel"))
            else -> app.absentmotion.ui.editor.panels.PhoneFit((if (tall) lower.fillMaxHeight() else lower.height(PanelHeight)).tutorialTarget("panel")) { LayerPanel(state, Modifier.fillMaxSize()) }
        }
    }
    Swap(state.keypad, Modifier.fillMaxSize(), rise = 0.dp) {
        state.keypad?.let { ValueKeypad(it, onClose = { state.keypad = null }, Modifier.fillMaxSize()) }
    }
}

@Composable
private fun Playback(state: EditorState) {
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(state.playing) {
        view.keepScreenOn = state.playing
        onDispose { view.keepScreenOn = false }
    }
    PlaybackLoop(state)
}

@Composable
internal fun PlaybackLoop(state: EditorState) {
    LaunchedEffect(state.countInRemaining) {
        if (state.countInRemaining > 0) { kotlinx.coroutines.delay(1000); state.countInStep() }
    }
    LaunchedEffect(state.playing) {
        if (!state.playing) return@LaunchedEffect
        if (state.frame >= state.scene.lastFrame) state.frame = 0
        val audio = state.engine.audio
        audio?.quality = state.settings.audioResampling
        try {
            var startFrame = state.frame
            var startMs = state.scene.frameStart(startFrame)
            var speed = state.settings.playbackSpeed
            var audible = audio?.play(startMs.toDouble(), speed / 4.0) == true
            var startNanos = withFrameNanos { it }
            var shown = startFrame
            var stepped = false
            var last = startNanos
            var tick = 0.0
            while (state.playing) {
                val now = withFrameNanos { it }
                tick = steadyTick(tick, (now - last).toDouble())
                last = now
                if (audible && audio?.interrupted == true) { state.playing = false; break }
                if (state.settings.playbackSpeed != speed) {
                    speed = state.settings.playbackSpeed
                    if (audible) audio?.changeSpeed(speed / 4.0) else { startFrame = state.frame; startNanos = now }
                }
                if (state.frame != shown) {
                    startFrame = state.frame
                    startMs = state.scene.frameStart(startFrame)
                    startNanos = now
                    audible = audio?.play(startMs.toDouble(), speed / 4.0) == true
                    shown = startFrame
                    stepped = false
                }
                val fps = state.scene.fps
                val position = startFrame + if (audible) {
                    val ms = audio?.positionMs() ?: startMs.toDouble()
                    (ms - startMs).coerceAtLeast(0.0) * fps / 1000.0 + 0.25
                } else {
                    previewFrameOffset(now - startNanos, fps, speed)
                }
                val frame = steadyFrame(position, shown, stepped, tick * fps * speed / 4e9)
                if (frame > state.scene.lastFrame) {
                    if (state.settings.loopingPlay && state.scene.lastFrame > 0) {
                        startFrame = 0
                        startMs = state.scene.frameStart(0)
                        startNanos = now
                        audible = audio?.play(startMs.toDouble(), speed / 4.0) == true
                        state.frame = 0
                    } else {
                        state.parkAtEnd()
                        state.playing = false
                    }
                } else {
                    state.frame = maxOf(frame, startFrame)
                }
                stepped = state.frame > shown
                shown = state.frame
                audio?.frameShown(shown, state.scene.frameStart(shown))
            }
        } finally {
            audio?.stop()
            withContext(NonCancellable) { state.engine.timing().takeUnless { "\"samples\":0," in it || it == "{}" }?.let { Log.i("AMPlay", it) } }
        }
    }
}

internal fun previewFrameOffset(elapsedNanos: Long, fps: Int, speed: Int): Double =
    (elapsedNanos.toDouble() * fps * speed / 4.0 + 250_000_000.0) / 1_000_000_000.0

private const val STEADY = 0.35

internal fun steadyTick(tick: Double, nanos: Double): Double = if (tick <= 0) nanos else tick + (minOf(nanos, 2 * tick) - tick) * 0.1

internal fun steadyFrame(position: Double, shown: Int, stepped: Boolean, perTick: Double): Int {
    val frame = position.toInt()
    return when {
        stepped && perTick in 0.75..1.3 && position >= shown + 1 - STEADY && position < shown + 2 + STEADY -> shown + 1
        frame == shown - 1 -> shown
        else -> frame
    }
}

