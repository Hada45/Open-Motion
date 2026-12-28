package app.absentmotion.ui.editor

import app.absentmotion.ui.home.timelineBack
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.PopupPositionProvider
import app.absentmotion.R
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.EffectClipboard
import app.absentmotion.editor.MultiSelect
import app.absentmotion.editor.openEasing
import app.absentmotion.editor.keyLayer
import app.absentmotion.editor.split
import app.absentmotion.editor.trimEnd
import app.absentmotion.editor.trimStart
import app.absentmotion.editor.toggleKeyframe
import app.absentmotion.model.addEffect
import app.absentmotion.model.canSplitAt
import app.absentmotion.model.effects
import app.absentmotion.model.trimEndAt
import app.absentmotion.model.trimStartAt
import app.absentmotion.ui.HoldName
import app.absentmotion.ui.adaptive.deskLayout
import app.absentmotion.ui.editor.panels.CopyEffectsDialog
import app.absentmotion.ui.editor.panels.EasingPanel
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Presence
import app.absentmotion.ui.theme.enterFade
import app.absentmotion.ui.theme.presence
import app.absentmotion.ui.theme.scrimClose
import app.absentmotion.ui.theme.windowFadeIn
import app.absentmotion.ui.tutorial.tutorialGuard
import app.absentmotion.ui.tutorial.tutorialTarget

val LocalWide = compositionLocalOf { false }
val LocalTablet = compositionLocalOf { false }
internal val LocalRail = compositionLocalOf { false }
internal val LocalDeskEditor = compositionLocalOf { false }
internal val LocalSideHeight = compositionLocalOf { Dp.Infinity }

fun isTablet(smallestWidthDp: Int): Boolean = smallestWidthDp >= 600

fun wideEditor(smallestWidthDp: Int, widthDp: Int): Boolean = isTablet(smallestWidthDp) && widthDp >= 840

fun tabletEditor(smallestWidthDp: Int, widthDp: Int): Boolean = isTablet(smallestWidthDp) && widthDp >= 768

val PhoneWidth = 384.dp
val PhoneHeight = 832.dp

val PanelHeight = 200.dp

private val SideWidth = 340.dp

@Composable
internal fun WideEditorBody(state: EditorState, onExit: () -> Unit, addLibrary: AddLibrary) {
    BoxWithConstraints(Modifier.fillMaxSize().background(Am.TopBar).systemBarsPadding().displayCutoutPadding()) {
        if (maxHeight > maxWidth) {
            val dock = ((maxHeight - 88.dp) * 0.3f).coerceIn(280.dp, 360.dp)
            RailEditorBody(state, onExit, addLibrary, (maxHeight - 88.dp - dock - 420.dp).coerceIn(200.dp, 320.dp), dock, maxHeight)
            return@BoxWithConstraints
        }
        if (railEditor(maxWidth, maxHeight)) {
            RailEditorBody(state, onExit, addLibrary, (maxHeight - 88.dp - 260.dp).coerceIn(140.dp, 320.dp), null, maxHeight)
            return@BoxWithConstraints
        }
        val timeline = (maxHeight - 88.dp - 260.dp).coerceIn(140.dp, 320.dp)
        val textEdit = state.panel == EditorPanel.EditText && state.selectedId?.let { state.scene.layer(it) }?.kind == "text"
        val textUi = remember { TextEditUi() }
        val side = textEdit || (state.selectedId != null && !state.addOpen && !MultiSelect.active)
        val reserve = if (side) SideWidth else 0.dp
        var below by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxSize().then(if (liftsForKeyboard(below) && !side) Modifier.imePadding() else Modifier)) {
            EditorTopBar(state, onExit, Modifier.fillMaxWidth().height(42.dp).stillLayer(state).enterFade().tutorialGuard(any = true))
            Box(Modifier.fillMaxWidth().weight(1f)) {
                Preview(state, Modifier.fillMaxSize().tutorialTarget("preview"), reserveEnd = reserve)
                (state.drawing as? app.absentmotion.editor.PointMode)?.let { PointOverlay(state, it, Modifier.fillMaxSize().padding(end = reserve), reserve) }
                MasterMeter(state, reserve)
                Box(Modifier.fillMaxSize().padding(end = reserve)) {
                    Presence(state.previewPanelOpen) { PreviewModePanel(state, Modifier.align(Alignment.CenterEnd).presence(slideX = 0.4f).tutorialGuard(any = true)) }
                    AnimateButton(state, Modifier.align(Alignment.BottomEnd))
                    if (state.settings.transitionInPreview) TransitionButton(state, Modifier.align(Alignment.BottomStart).padding(12.dp).tutorialTarget("transition"))
                    HistoryNotes(state, Modifier.align(Alignment.BottomCenter))
                }
                if (side) SidePanels(state, addLibrary, textEdit, textUi, Modifier.align(Alignment.CenterEnd).stillLayer(state))
            }
            Box(Modifier.fillMaxWidth().height(46.dp).background(Am.TimelineBg)) {
                PlayBar(state, Modifier.align(Alignment.Center).widthIn(max = 560.dp).fillMaxSize().stillLayer(state).tutorialTarget("playbar").tutorialGuard(any = true))
                if (!state.settings.transitionInPreview) TransitionButton(state, Modifier.align(Alignment.CenterEnd).padding(end = 12.dp).tutorialTarget("transition"), compact = true)
                LevelMeter(state, Modifier.align(Alignment.BottomStart).fillMaxWidth().height(0.75.dp))
            }
            Box(Modifier.onFocusChanged { below = it.hasFocus }.fillMaxWidth().height(timeline).timelineBack(state.settings).tutorialTarget("timeline")) {
                Timeline(state, Modifier.fillMaxSize().stillLayer(state, movesInPlayback = true))
                if (!side) LowerPanels(state, addLibrary, transitionHere = false)
            }
        }
        if (textEdit && textUi.browser) PhoneScreen(onDismiss = { textUi.browser = false }) { Box(Modifier.fillMaxSize().enterFade(rise = 12.dp)) { TextFontBrowser(state, textUi) } }
    }
}

internal fun railEditor(width: Dp, height: Dp): Boolean = width > height && width >= RailEditorWidth

private val RailEditorWidth = 840.dp
internal val LeftRailWidth = 55.dp

private object BesideLeftRail : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize) =
        IntOffset(
            (anchorBounds.right + 8).coerceIn(0, maxOf(0, windowSize.width - popupContentSize.width)),
            (anchorBounds.bottom - popupContentSize.height).coerceIn(0, maxOf(0, windowSize.height - popupContentSize.height)),
        )
}

@Composable
private fun RailKeyControls(state: EditorState) {
    val keyEnabled by remember(state) { derivedStateOf { state.keyLayer != null && state.keyTarget != null } }
    val onKeyframe by remember(state) { derivedStateOf { state.keyTarget?.let { state.keyLayer?.onKeyframe(it.ref) } == true } }
    RecordingKeyframeButton(
        state,
        Modifier.fillMaxWidth().height(40.dp).alpha(if (keyEnabled) 1f else 0.35f).tutorialTarget("keyframe"),
        enabled = keyEnabled,
        onClick = { state.toggleKeyframe() },
    ) {
        val description = stringResource(if (onKeyframe) R.string.a11y_remove_keyframe else R.string.a11y_add_keyframe)
        Icon(if (onKeyframe) PanelIcons.KeyframeRemove else PanelIcons.Keyframe, description, Modifier.size(22.dp), tint = if (onKeyframe) Am.Accent else Am.OnDark)
        HoldName(description)
    }
    val easingEnabled = keyEnabled || state.easingOpen || state.valueCurveOpen
    val easingDesc = stringResource(R.string.a11y_easing)
    Box(
        Modifier.fillMaxWidth().height(40.dp).alpha(if (easingEnabled) 1f else 0.35f).tutorialTarget("easing")
            .clickable(enabled = easingEnabled) {
                val layer = state.keyLayer
                val target = state.keyTarget
                if (state.easingOpen || state.valueCurveOpen) {
                    state.easingOpen = false
                    state.valueCurveOpen = false
                }
                else if (layer != null && target != null) state.openEasing(layer, target.ref)
                else state.hintEasing(0)
            },
        Alignment.Center,
    ) {
        Icon(PanelIcons.Easing, easingDesc, Modifier.size(22.dp), tint = if (state.easingOpen || state.valueCurveOpen) Am.Accent else Am.OnDark)
        HoldName(easingDesc)
    }
}

@Composable
private fun RailTimeTools(state: EditorState, room: Dp, modifier: Modifier) {
    if (room < 90.dp) return
    val length = remember(state.scene) { TimelineMath.timecode(state.scene.lastFrame + 1, state.scene.fps) }
    val layer = state.selectedLayer
    Row(modifier.width(room).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
        Text(length, Modifier.padding(start = 12.dp).width(78.dp), color = Am.OnDarkDim, fontSize = 13.sp, maxLines = 1)
        if (layer != null && !MultiSelect.active && state.drawing == null && room >= 216.dp) {
            val starts by remember(state, layer) { derivedStateOf { state.scene.trimStartAt(layer, state.frame) != null } }
            val splits by remember(state, layer) { derivedStateOf { state.scene.canSplitAt(layer, state.frame) } }
            val ends by remember(state, layer) { derivedStateOf { state.scene.trimEndAt(layer, state.frame) != null } }
            val cell = Modifier.width(42.dp).fillMaxHeight()
            BarButton(PanelIcons.TrimLeft, stringResource(R.string.a11y_trim_start), cell, starts) { state.trimStart() }
            BarButton(PanelIcons.Split, stringResource(R.string.timeline_split), cell, splits) { state.split() }
            BarButton(PanelIcons.TrimRight, stringResource(R.string.a11y_trim_end), cell, ends) { state.trimEnd() }
        }
    }
}

@Composable
private fun RailEditorBody(state: EditorState, onExit: () -> Unit, addLibrary: AddLibrary, timeline: Dp, dock: Dp?, availableHeight: Dp) {
    val textEdit = state.panel == EditorPanel.EditText && state.selectedId?.let { state.scene.layer(it) }?.kind == "text"
    val textUi = remember { TextEditUi() }
    val layer = state.selectedId?.let { state.scene.layer(it) }
    val layerSide = state.sourcePick != null || textEdit || state.drawing is app.absentmotion.editor.PointMode || MultiSelect.active || (state.selectedId != null && !state.addOpen)
    var timelineOverrideDp by remember(dock) { mutableStateOf<Dp?>(null) }
    var railMenuOpen by remember(state.selectedId) { mutableStateOf(false) }
    var copyingEffects by remember { mutableStateOf(false) }
    val minTimeline = 136.dp
    val maxTimeline = (availableHeight - (dock ?: 0.dp) - 160.dp).coerceAtLeast(minTimeline)
    val actualTimeline = (timelineOverrideDp ?: timeline).coerceIn(minTimeline, maxTimeline)
    val density = LocalDensity.current
    SideEffect { if (state.previewPanelOpen) state.previewPanelOpen = false }
    if (copyingEffects && layer != null) {
        val catalog by state.engine.effects.collectAsState()
        CopyEffectsDialog(
            layer.effects.map { catalog.find(it["id"] ?: "")?.name ?: it["id"]?.substringAfterLast('.') ?: "" },
            { copyingEffects = false },
        ) { ticked ->
            EffectClipboard.copy(layer.effects, ticked)
            copyingEffects = false
        }
    }
    CompositionLocalProvider(LocalRail provides true) {
        Box(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxSize().padding(end = if (dock == null) SideWidth + SideRailWidth else SideRailWidth)) {
                Column(Modifier.width(LeftRailWidth).fillMaxHeight().stillLayer(state).background(Am.TopBar).tutorialGuard(any = true)) {
                    BarButton(ChromeIcons.Exit, stringResource(R.string.topbar_exit_to_project_list), Modifier.fillMaxWidth().height(42.dp)) { onExit() }
                    PreviewModePanel(state, Modifier.weight(1f))
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Am.PanelInset))
                    BarButton(ChromeIcons.Undo, stringResource(R.string.play_undo), Modifier.fillMaxWidth().height(38.dp).tutorialTarget("undo"), enabled = state.canUndo) { state.undo() }
                    BarButton(ChromeIcons.Redo, stringResource(R.string.play_redo), Modifier.fillMaxWidth().height(38.dp).tutorialTarget("redo"), enabled = state.canRedo) { state.redo() }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Am.PanelInset))
                    RailKeyControls(state)
                    val moreDesc = stringResource(R.string.effects_more)
                    Box(
                        Modifier.fillMaxWidth().height(40.dp).alpha(if (layer != null) 1f else 0.35f)
                            .clickable(enabled = layer != null) { railMenuOpen = true },
                        Alignment.Center,
                    ) {
                        Icon(PanelIcons.More, moreDesc, Modifier.size(22.dp), tint = Am.OnDark)
                        HoldName(moreDesc)
                        Presence(railMenuOpen && layer != null) {
                            if (state.panel == EditorPanel.Effects) {
                                MenuPopup(BesideLeftRail, { railMenuOpen = false }, TransformOrigin(0f, 1f)) {
                                    MenuRow(stringResource(R.string.effects_copy_effects), enabled = layer?.effects?.isNotEmpty() == true) { copyingEffects = true; railMenuOpen = false }
                                    MenuRow(stringResource(if (EffectClipboard.effects.size == 1) R.string.effects_paste_effect else R.string.effects_paste_effects), enabled = EffectClipboard.effects.isNotEmpty(), divider = true) {
                                        state.editSelected { EffectClipboard.effects.fold(it) { next, effect -> next.addEffect(effect) } }
                                        railMenuOpen = false
                                    }
                                }
                            } else {
                                LayerMenu(state, BesideLeftRail) { railMenuOpen = false }
                            }
                        }
                    }
                }
                Column(Modifier.weight(1f).fillMaxHeight().padding(bottom = dock ?: 0.dp)) {
                    EditorTopBar(state, onExit, Modifier.fillMaxWidth().height(42.dp).stillLayer(state).enterFade().tutorialGuard(any = true), BarPlace.Project)
                    Box(Modifier.fillMaxWidth().weight(1f)) {
                        Preview(state, Modifier.fillMaxSize().tutorialTarget("preview"))
                        (state.drawing as? app.absentmotion.editor.PointMode)?.let { PointOverlay(state, it, Modifier.fillMaxSize()) }
                        if (dock == null) MasterMeter(state, 0.dp)
                        AnimateButton(state, Modifier.align(Alignment.BottomEnd))
                        if (state.settings.transitionInPreview) TransitionButton(state, Modifier.align(Alignment.BottomStart).padding(12.dp).tutorialTarget("transition"))
                        HistoryNotes(state, Modifier.align(Alignment.BottomCenter))
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth().height(46.dp).background(Am.TimelineBg)) {
                        RailTimeTools(state, (maxWidth - 360.dp) / 2, Modifier.align(Alignment.CenterStart).stillLayer(state))
                        PlayBar(state, Modifier.align(Alignment.Center).widthIn(max = 360.dp).fillMaxSize().stillLayer(state).tutorialTarget("playbar").tutorialGuard(any = true), transportOnly = true)
                        if (!state.settings.transitionInPreview) TransitionButton(state, Modifier.align(Alignment.CenterEnd).padding(end = 44.dp).tutorialTarget("transition"), compact = true)
                        Box(
                            Modifier.align(Alignment.CenterEnd).width(40.dp).fillMaxHeight()
                                .testTag("divider-rail")
                                .pointerInput(dock, availableHeight, timeline) {
                                    var raw = 0.dp
                                    detectVerticalDragGestures(onDragStart = { raw = (timelineOverrideDp ?: timeline).coerceIn(minTimeline, maxTimeline) }) { change, dragAmount ->
                                        change.consume()
                                        raw -= with(density) { dragAmount.toDp() }
                                        timelineOverrideDp = raw.coerceIn(minTimeline, maxTimeline)
                                    }
                                },
                            Alignment.Center,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Box(Modifier.width(18.dp).height(2.dp).clip(RoundedCornerShape(1.dp)).background(Am.OnDarkDim.copy(alpha = 0.7f)))
                                Box(Modifier.width(18.dp).height(2.dp).clip(RoundedCornerShape(1.dp)).background(Am.OnDarkDim.copy(alpha = 0.7f)))
                            }
                        }
                        LevelMeter(state, Modifier.align(Alignment.BottomStart).fillMaxWidth().height(0.75.dp))
                    }
                    Box(Modifier.fillMaxWidth().height(actualTimeline).timelineBack(state.settings).tutorialTarget("timeline")) {
                        Timeline(state, Modifier.fillMaxSize().stillLayer(state, movesInPlayback = true))
                    }
                }
            }
            if (!layerSide) AddPopup(state, library = addLibrary) { content, rail -> SideFrame(state, dock, "add", content, rail) }
            else SideFrame(state, dock, "side_panel", {
                Column(Modifier.fillMaxSize()) {
                    EditorTopBar(state, onExit, Modifier.fillMaxWidth().height(42.dp).tutorialGuard(any = true), BarPlace.Layer)
                    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                        CompositionLocalProvider(LocalSideHeight provides maxHeight) {
                            if (textEdit) TextEditor(state, textUi, embedded = true)
                            else LowerPanels(state, addLibrary, top = true)
                        }
                    }
                }
            }) { PanelRail(state, Modifier.fillMaxSize()) }
            val curveOpen = state.easingOpen || state.valueCurveOpen
            AnimatedVisibility(
                visible = curveOpen,
                enter = fadeIn(tween(140)),
                exit = fadeOut(tween(130)),
            ) {
                Box(
                    Modifier.fillMaxSize()
                        .padding(end = if (dock == null) SideWidth + SideRailWidth else SideRailWidth)
                        .background(Color.Black.copy(alpha = 0.22f))
                        .pointerInput(Unit) { detectTapGestures { state.easingOpen = false; state.valueCurveOpen = false } },
                )
            }
            AnimatedVisibility(
                visible = curveOpen,
                modifier = Modifier.align(Alignment.BottomStart).padding(start = LeftRailWidth + 12.dp, bottom = 16.dp),
                enter = scaleIn(
                    animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
                    initialScale = 0.22f,
                    transformOrigin = TransformOrigin(0f, 0.78f),
                ) + fadeIn(tween(140)),
                exit = scaleOut(
                    animationSpec = tween(160),
                    targetScale = 0.18f,
                    transformOrigin = TransformOrigin(0f, 0.78f),
                ) + fadeOut(tween(130)),
            ) {
                val bubbleShape = RoundedCornerShape(22.dp)
                Box(
                    Modifier.widthIn(max = 440.dp).width(420.dp).height(256.dp)
                        .shadow(20.dp, bubbleShape).clip(bubbleShape).border(1.dp, Am.FieldHi, bubbleShape).background(Am.Field)
                        .pointerInput(Unit) { detectTapGestures { } },
                ) {
                    if (state.valueCurveOpen) {
                        state.selected?.let { sel ->
                            app.absentmotion.ui.editor.panels.ValueCurvePanel(state, sel, state.keyTarget?.ref, Modifier.fillMaxSize())
                        }
                    } else {
                        EasingPanel(state, Modifier.fillMaxSize())
                    }
                }
            }
        }
    }
    if (textEdit && textUi.browser) PhoneScreen(onDismiss = { textUi.browser = false }) { Box(Modifier.fillMaxSize().enterFade(rise = 12.dp)) { TextFontBrowser(state, textUi) } }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.SideFrame(state: EditorState, dock: Dp?, target: String, content: @Composable () -> Unit, rail: @Composable () -> Unit) {
    val solid = Modifier.background(Am.Panel).pointerInput(Unit) {}
    val place = if (dock == null) Modifier.align(Alignment.CenterEnd).padding(end = SideRailWidth).width(SideWidth).fillMaxHeight()
        else Modifier.align(Alignment.BottomStart).imePadding().padding(start = LeftRailWidth, end = SideRailWidth).fillMaxWidth().height(dock)
    Box(place.stillLayer(state).then(solid).tutorialTarget(target)) { content() }
    Box(Modifier.align(Alignment.CenterEnd).width(SideRailWidth).fillMaxHeight().stillLayer(state).then(solid).tutorialTarget(target.takeIf { it == "add" })) { rail() }
}

@Composable
private fun SidePanels(state: EditorState, addLibrary: AddLibrary, textEdit: Boolean, textUi: TextEditUi, modifier: Modifier) {
    BoxWithConstraints(modifier.width(SideWidth).fillMaxHeight().background(Am.Panel).pointerInput(Unit) {}.tutorialTarget("side_panel")) {
        CompositionLocalProvider(LocalSideHeight provides maxHeight) {
            if (textEdit) TextEditor(state, textUi, embedded = true)
            else LowerPanels(state, addLibrary, top = true)
        }
    }
}

@Composable
fun PhoneScreen(fillWidth: Dp = 0.dp, onDismiss: () -> Unit = {}, title: String? = null, sheet: Boolean = false, onConfirm: (() -> Unit)? = null, plain: Boolean = false, clear: Boolean = false, content: @Composable () -> Unit) {
    if (deskLayout && (LocalDeskEditor.current || title != null)) {
        if (sheet) DeskSheetHost(onDismiss, clear, content)
        else DeskDialog(title, fillWidth.takeIf { it > 0.dp }, onDismiss, height = if (fillWidth == Dp.Infinity) Dp.Infinity else null, onConfirm = onConfirm, outside = fillWidth != Dp.Infinity, content = content)
        return
    }
    if (!LocalWide.current && !(LocalTablet.current && !plain)) {
        content()
        return
    }
    val dim = if (clear) 0.06f else 0.6f
    if (fillWidth > 0.dp) {
        Box(Modifier.fillMaxSize().windowFadeIn().background(Color.Black.copy(alpha = 0.6f)).scrimClose(onDismiss), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxHeight().widthIn(max = fillWidth).fillMaxWidth().pointerInput(Unit) { detectTapGestures { } }) { content() }
        }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight) app.absentmotion.ui.adaptive.AdaptiveWindow(1100.dp, 800.dp, onDismiss = onDismiss, dim = dim, content = content)
        else Box(Modifier.fillMaxSize().windowFadeIn().background(Color.Black.copy(alpha = dim)).scrimClose(onDismiss).systemBarsPadding().padding(24.dp), contentAlignment = Alignment.Center) {
            BoxWithConstraints(Modifier.sizeIn(maxWidth = PhoneWidth * 1.2f, maxHeight = PhoneHeight * 1.2f).pointerInput(Unit) { detectTapGestures { } }, contentAlignment = Alignment.Center) {
                val fit = minOf(maxWidth / PhoneWidth, maxHeight / PhoneHeight)
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density * fit, density.fontScale), LocalWide provides false) {
                    Box(Modifier.requiredSize(PhoneWidth, PhoneHeight).clip(RoundedCornerShape(12.dp))) { content() }
                }
            }
        }
    }
}
