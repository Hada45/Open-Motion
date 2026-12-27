package app.absentmotion.ui.editor

import app.absentmotion.ui.editor.panels.textScale
import androidx.compose.foundation.layout.heightIn
import android.widget.Toast
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import app.absentmotion.model.TransitionCategory
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.absentmotion.R
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.KeypadField
import app.absentmotion.editor.MultiSelect
import app.absentmotion.editor.animateLayers
import app.absentmotion.editor.transitionCuts
import app.absentmotion.i18n.UiText
import app.absentmotion.i18n.text
import app.absentmotion.model.Animations
import app.absentmotion.model.LOOP_MAX_MS
import app.absentmotion.model.LOOP_MIN_MS
import app.absentmotion.model.MOTION_MAX_MS
import app.absentmotion.model.MOTION_MIN_MS
import app.absentmotion.model.Motion
import app.absentmotion.model.MotionCategory
import app.absentmotion.model.MotionSlot
import app.absentmotion.model.TransitionKind
import app.absentmotion.model.canAnimate
import app.absentmotion.model.cutAt
import app.absentmotion.model.motion
import app.absentmotion.model.withTransition
import app.absentmotion.platform.sheetDialogProperties
import app.absentmotion.ui.HoldName
import app.absentmotion.ui.adaptive.LocalAdaptiveSpace
import app.absentmotion.ui.adaptive.deskLayout
import app.absentmotion.ui.editor.panels.ThinSlider
import app.absentmotion.ui.editor.panels.TypedValue
import app.absentmotion.ui.home.handCursor
import app.absentmotion.ui.home.hoverFill
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Presence
import app.absentmotion.ui.theme.TilePress
import app.absentmotion.ui.theme.animatedColor
import app.absentmotion.ui.theme.presence
import app.absentmotion.ui.theme.pressScale
import app.absentmotion.ui.theme.scrimClose
import app.absentmotion.ui.theme.windowFade
import app.absentmotion.ui.tutorial.tutorialGuard
import app.absentmotion.ui.tutorial.tutorialTarget
import java.util.Locale
import kotlin.math.roundToInt
import app.absentmotion.ui.theme.Motion as ThemeMotion

private val TileShape = RoundedCornerShape(12.dp)
private val ChipShape = RoundedCornerShape(15.dp)
private val DefaultGridHeight = 292.dp
private val CompactGridHeight = 236.dp
private val PreviewPanelWidth = 55.dp

private sealed class AnimationItem {
    data object None : AnimationItem()
    class InOut(val motion: Motion) : AnimationItem()
    class Loop(val id: String, val label: Int) : AnimationItem()
}

@Composable
internal fun TransitionButton(state: EditorState, modifier: Modifier, compact: Boolean = false, fromEnd: Boolean = false) {
    var open by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    val cut = if (state.playing || state.transitionButtonDismissed || state.selectedId != null || state.addOpen || MultiSelect.active) null else state.scene.cutAt(state.timeMs)
    if (cut != null) {
        var drag by remember { mutableFloatStateOf(0f) }
        val hide = stringResource(R.string.transition_hide)
        val press = remember { MutableInteractionSource() }
        val desk = deskLayout
        Box(modifier.size(if (desk) 36.dp else if (compact) 46.dp else 73.dp).tutorialGuard()
            .semantics { customActions = listOf(CustomAccessibilityAction(hide) { state.transitionButtonDismissed = true; true }) }
            .pointerInput(state) {
                detectHorizontalDragGestures(
                    onDragStart = { drag = 0f }, onDragCancel = { drag = 0f },
                    onDragEnd = { if ((if (fromEnd) drag else -drag) >= 24.dp.toPx()) state.transitionButtonDismissed = true; drag = 0f },
                ) { change, amount -> change.consume(); drag += amount }
            }
            .graphicsLayer { translationX = if (fromEnd) drag.coerceAtLeast(0f) else drag.coerceAtMost(0f) }
            .clickable(interactionSource = press, indication = null) { open = cut.first.id to cut.second.id }, contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(if (desk) 30.dp else if (compact) 38.dp else 47.dp).pressScale(press).shadow(if (desk) 0.dp else 4.dp, CircleShape).background(Am.Panel, CircleShape).border(if (desk) 1.2.dp else 1.8.dp, Am.OnDark, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(ChromeIcons.Transition, stringResource(R.string.transition_title), Modifier.size(if (desk) 16.dp else if (compact) 18.dp else 22.dp), tint = Am.OnDark)
            }
            HoldName(stringResource(R.string.transition_title))
        }
    }
    open?.let { (a, b) -> TransitionSheet(state, a, b) { open = null } }
}

@Composable
internal fun AnimateButton(state: EditorState, modifier: Modifier) {
    var open by remember { mutableStateOf<Long?>(null) }
    val shown = state.selectedId?.let { state.scene.layer(it) }?.canAnimate == true && state.showsTools() && !state.addOpen && !state.volumeOpen && !MultiSelect.active
    val clear = animateDpAsState(if (state.previewPanelOpen) PreviewPanelWidth else 0.dp, ThemeMotion.enter(), label = "animate-clear")
    Presence(shown) {
        val press = remember { MutableInteractionSource() }
        Box(
            (if (deskLayout) modifier.presence(scaleFrom = 0.6f).size(30.dp) else modifier.offset { IntOffset(-clear.value.roundToPx(), 0) }.padding(12.dp).presence(scaleFrom = 0.6f).size(48.dp)).tutorialTarget("animate").tutorialGuard().pressScale(press)
                .shadow(if (deskLayout) 0.dp else 4.dp, CircleShape).background(Am.Panel, CircleShape).border(if (deskLayout) 1.2.dp else 1.8.dp, Am.Accent, CircleShape)
                .clickable(press, null) {
                    state.selectedId?.let {
                        state.playing = false
                        if (deskLayout && app.absentmotion.ui.tutorial.Tutorial.running && state.projectId == state.settings.tutorialProject) state.tutorialAnimation = it
                        else open = it
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(PanelIcons.Animate, stringResource(R.string.a11y_animate), Modifier.size(if (deskLayout) 18.dp else 24.dp), tint = Am.Accent)
            HoldName(stringResource(R.string.a11y_animate))
        }
    }
    open?.let { id ->
        if (app.absentmotion.ui.tutorial.Tutorial.running && state.projectId == state.settings.tutorialProject) LaunchedEffect(id) {
            snapshotFlow { state.scene.layer(id)?.let { layer -> MotionSlot.entries.map { layer.node[it.attr] } } }.drop(1).collect {
                delay(700)
                if (app.absentmotion.ui.tutorial.Tutorial.tour?.step?.id.let { it != "motion" && it != "shake" }) open = null
            }
        }
        AnimationSheet(state, id) { open = null }
    }
}

@Composable
internal fun TransitionSheet(state: EditorState, aId: Long, bId: Long, onClose: () -> Unit) =
    TransitionSheet(state, listOf(aId to bId), onClose)

@Composable
internal fun TransitionSheet(state: EditorState, cuts: List<Pair<Long, Long>>, onClose: () -> Unit) {
    val (aId, bId) = cuts.first()
    fun recordOf(cut: Pair<Long, Long>) = state.scene.layer(cut.second)?.motion(MotionSlot.In)?.takeIf { it.transition && it.partner == cut.first }
    val record = recordOf(aId to bId)
    val current = TransitionKind.of(record?.id)
    var ms by remember { mutableIntStateOf(record?.ms ?: 500) }
    var note by remember { mutableStateOf<UiText?>(null) }
    val clock = rememberClock()
    val pictures = rememberMotionPictures()
    val pairs = remember(pictures) {
        TransitionCategory.entries.associateWith { c -> c.pictures().let { (a, b) -> listOfNotNull(pictures[a], pictures[b]) } }
    }
    var category by remember { mutableStateOf<TransitionCategory?>(null) }
    val chipScroll = rememberScrollState()
    val gridState = rememberLazyGridState()
    LaunchedEffect(category) { gridState.scrollToItem(0) }
    fun apply(kind: TransitionKind?, key: Any? = null) {
        var told: UiText? = null
        state.edit(key) { s ->
            if (cuts.size == 1) s.withTransition(aId, bId, kind, ms).also { told = it.note }.scene
            else s.transitionCuts(cuts, kind, ms)
        }
        note = told
    }
    val clip = stringResource(R.string.transition_clip)
    val names = listOf(aId, bId).map { id -> state.scene.layer(id)?.label?.ifEmpty { null } ?: clip }
    MotionSheet(stringResource(R.string.transition_title), onClose) {
        Box(Modifier.fillMaxWidth().height(40.dp), contentAlignment = Alignment.CenterStart) {
            Text(
                if (cuts.size == 1) "${names[0]}  →  ${names[1]}" else pluralStringResource(R.plurals.multi_transition_count, cuts.size, cuts.size.toString()),
                color = Am.OnDarkDim,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        CategoryRow(chipScroll) {
            CategoryChip(stringResource(R.string.animation_category_all), category == null) { category = null }
            TransitionCategory.entries.forEach { cat -> CategoryChip(stringResource(cat.label), category == cat) { category = cat } }
        }
        Spacer(Modifier.height(4.dp))
        val kinds = remember(category) { listOf<TransitionKind?>(null) + TransitionKind.entries.filter { category == null || it.category == category } }
        TileGrid(kinds, state = gridState) { kind, modifier ->
            if (kind == null) Tile(stringResource(R.string.none), current == null, modifier, { apply(null) }, null)
            else Tile(stringResource(kind.label), kind == current, modifier, { apply(kind) }) { drawTransition(kind, clock.value, pairs[kind.category].orEmpty()) }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Am.Line))
        DurationLine(ms, MOTION_MIN_MS, MOTION_MAX_MS, { length ->
            ms = length
            if (cuts.size == 1) { if (current != null) apply(current, "transition-duration") }
            else {
                val kinds = cuts.mapNotNull { cut -> TransitionKind.of(recordOf(cut)?.id)?.let { cut to it } }
                state.edit("transition-duration") { s -> kinds.fold(s) { all, (cut, kind) -> all.transitionCuts(listOf(cut), kind, length) } }
            }
        }, state::endGesture)
        Text(note?.text().orEmpty(), Modifier.fillMaxWidth().heightIn(min = 36.dp * textScale), color = Warning, fontSize = 12.5.sp, lineHeight = 16.sp)
    }
}

@Composable
internal fun AnimationSheet(state: EditorState, id: Long, onClose: () -> Unit) =
    AnimationSheet(state, setOf(id), onClose)

@Composable
internal fun AnimationSheet(state: EditorState, ids: Set<Long>, onClose: () -> Unit) {
    if (ids.none { state.scene.layer(it)?.canAnimate == true }) return
    MotionSheet(stringResource(R.string.animation_title), onClose) {
        AnimationChoices(state, ids)
    }
}

@Composable
internal fun AnimationChoices(state: EditorState, ids: Set<Long>, onPick: (() -> Unit)? = null) {
    val context = LocalContext.current
    val id = ids.firstOrNull { state.scene.layer(it)?.canAnimate == true } ?: return
    var tab by remember { mutableIntStateOf(0) }
    var category by remember { mutableStateOf<MotionCategory?>(null) }
    val slot = MotionSlot.entries[tab]
    val layer = state.scene.layer(id)
    val record = layer?.motion(slot)
    val chosen = record?.takeUnless { it.transition }?.id
    val loop = slot == MotionSlot.Loop
    val activeCategory = if (loop) null else category
    var ms by remember(tab) { mutableIntStateOf(record?.takeUnless { it.transition }?.ms ?: if (loop) 1000 else 500) }
    val clock = rememberClock()
    val pictures = rememberMotionPictures()
    val chipScroll = rememberScrollState()
    val gridState = rememberLazyGridState()
    LaunchedEffect(tab, activeCategory) { gridState.scrollToItem(0) }
    LaunchedEffect(loop) { if (loop) chipScroll.scrollTo(0) }
    fun apply(motionId: String?, key: Any? = null) {
        val count = state.scene.layers.count { it.id in ids && it.canAnimate }
        state.edit(key) { it.animateLayers(ids, slot, motionId, ms) }
        if (ids.size > 1 && key == null) Toast.makeText(context, context.resources.getQuantityString(R.plurals.multi_applied_count, count, count.toString()), Toast.LENGTH_SHORT).show()
        if (motionId != null && key == null) onPick?.invoke()
    }
    Row(Modifier.fillMaxWidth().height(40.dp).tutorialTarget("animation_tabs".takeIf { onPick != null }), verticalAlignment = Alignment.CenterVertically) {
        Choices(listOf(stringResource(R.string.animation_in), stringResource(R.string.animation_out), stringResource(R.string.animation_loop)), tab) { tab = it }
    }
    CategoryRow(chipScroll) {
        CategoryChip(stringResource(R.string.animation_category_all), activeCategory == null) {
            if (!loop) category = null
        }
        if (!loop) MotionCategory.entries.forEach { cat ->
            Box(Modifier.tutorialTarget("animation_shake".takeIf { onPick != null && cat == MotionCategory.Shake })) {
                CategoryChip(stringResource(cat.label), category == cat) { category = cat }
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    val items: List<AnimationItem> = remember(loop, activeCategory) {
        if (loop) listOf(AnimationItem.None) + Animations.Loops.map { AnimationItem.Loop(it.first, it.second) }
        else listOf(AnimationItem.None) + (if (activeCategory == null) Animations.InOut else Animations.InOut.filter { it.category == activeCategory }).map { AnimationItem.InOut(it) }
    }
    TileGrid(
        items = items,
        modifier = Modifier.tutorialTarget("animation_choices".takeIf { onPick != null }),
        gridHeight = if (onPick != null) CompactGridHeight else DefaultGridHeight,
        state = gridState,
    ) { item, modifier ->
        when (item) {
            AnimationItem.None -> Tile(stringResource(R.string.none), record == null, modifier, { apply(null) }, null)
            is AnimationItem.InOut -> {
                val picture = pictures[item.motion.tilePicture()]
                Tile(stringResource(item.motion.label), item.motion.id == chosen, modifier, { apply(item.motion.id) }) {
                    drawAnimation(item.motion, slot == MotionSlot.In, clock.value, picture)
                }
            }
            is AnimationItem.Loop -> {
                val picture = pictures[loopPicture(item.id)]
                Tile(stringResource(item.label), item.id == chosen, modifier, { apply(item.id) }) {
                    drawLoop(item.id, clock.value, picture)
                }
            }
        }
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Am.Line))
    DurationLine(
        ms,
        if (loop) LOOP_MIN_MS else MOTION_MIN_MS,
        if (loop) LOOP_MAX_MS else MOTION_MAX_MS,
        { ms = it; if (chosen != null) apply(chosen, "animation-duration") },
        state::endGesture,
    )
    val note = if (record?.transition == true) stringResource(R.string.animation_replaces_transition) else ""
    Text(note, Modifier.fillMaxWidth().heightIn(min = 36.dp * textScale), color = Am.OnDarkDim, fontSize = 12.5.sp, lineHeight = 16.sp)
}

@Composable
private fun CategoryRow(scroll: ScrollState, content: @Composable RowScope.() -> Unit) = Box(Modifier.fillMaxWidth().height(38.dp)) {
    Row(
        Modifier.fillMaxSize().horizontalScroll(scroll).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
    val start by androidx.compose.animation.core.animateFloatAsState(if (scroll.canScrollBackward) 1f else 0f, ThemeMotion.fast(), label = "chipStart")
    val end by androidx.compose.animation.core.animateFloatAsState(if (scroll.canScrollForward) 1f else 0f, ThemeMotion.fast(), label = "chipEnd")
    val edge = listOf(Am.Panel, Am.Panel.copy(alpha = 0f))
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    Box(Modifier.align(Alignment.CenterStart).width(28.dp).fillMaxSize().graphicsLayer { alpha = start }.background(androidx.compose.ui.graphics.Brush.horizontalGradient(if (rtl) edge.reversed() else edge)))
    Box(Modifier.align(Alignment.CenterEnd).width(28.dp).fillMaxSize().graphicsLayer { alpha = end }.background(androidx.compose.ui.graphics.Brush.horizontalGradient(if (rtl) edge else edge.reversed())))
}

@Composable
private fun CategoryChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    val fg = animatedColor(if (selected) Am.OnDark else Am.OnDarkDim)
    Box(
        Modifier.height(32.dp)
            .pressScale(press, TilePress)
            .clip(ChipShape)
            .hoverFill(15.dp, Am.PressEditor)
            .handCursor()
            .semantics {
                this.selected = selected
                contentDescription = label
            }
            .clickable(interactionSource = press, indication = LocalIndication.current, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 8.dp),
        Alignment.Center,
    ) {
        Text(
            label,
            color = fg,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
internal fun MotionSheet(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    val fade = app.absentmotion.ui.theme.rememberWindowFade(onClose)
    Dialog(fade::close, sheetDialogProperties()) {
        PhoneScreen(onDismiss = fade::close, sheet = true) {
            Box(Modifier.fillMaxSize().windowFade(fade).scrimClose(fade::close).systemBarsPadding(), if (deskLayout) Alignment.Center else Alignment.BottomCenter) {
                Column(
                    Modifier.fillMaxWidth()
                        .clip(SheetShape)
                        .background(Am.Panel)
                        .then(if (deskLayout) Modifier.border(1.dp, Am.Line, SheetShape) else Modifier)
                        .clickable(interactionSource = null, indication = null) {}
                        .padding(horizontal = 16.dp),
                ) {
                    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(title, Modifier.weight(1f).semantics { heading() }, color = Am.OnDark, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        BarButton(ChromeIcons.Close, stringResource(R.string.action_close), Modifier.size(40.dp), onClick = fade::close)
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Am.Line))
                    Spacer(Modifier.height(4.dp))
                    content()
                }
            }
        }
    }
}

@Composable
internal fun <T> TileGrid(
    items: List<T>,
    modifier: Modifier = Modifier,
    gridHeight: Dp = DefaultGridHeight,
    state: LazyGridState = rememberLazyGridState(),
    tile: @Composable (T, Modifier) -> Unit,
) {
    val space = LocalAdaptiveSpace.current
    val columns = if (space?.wide == true) ((space.width - 24.dp) / 108.dp).toInt().coerceIn(4, 8)
    else if (deskLayout) 6 else 4
    LazyVerticalGrid(
        GridCells.Fixed(columns),
        modifier.fillMaxWidth().height(gridHeight).deskScrollbar(state),
        state = state,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(items.size) { tile(items[it], Modifier) }
    }
}

@Composable
internal fun Tile(label: String, chosen: Boolean, modifier: Modifier, onClick: () -> Unit, draw: (DrawScope.() -> Unit)?) {
    val press = remember { MutableInteractionSource() }
    val previewBorder = animatedColor(if (chosen) Am.Accent else Color.Transparent)
    val labelColor = animatedColor(if (chosen) Am.Accent else Am.OnDarkDim)
    val noneColor = Am.OnDarkDim
    Column(
        modifier
            .pressScale(press, TilePress)
            .handCursor()
            .semantics {
                selected = chosen
                contentDescription = label
            }
            .clickable(interactionSource = press, indication = null, role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f)
                .clip(TileShape)
                .background(Am.Well)
                .hoverFill(12.dp, Am.PressEditor)
                .border(2.dp, previewBorder, TileShape),
        ) {
            if (draw == null) Canvas(Modifier.fillMaxSize()) {
                val r = minOf(size.width, size.height) * 0.22f
                val stroke = 1.6.dp.toPx()
                val tint = noneColor.copy(alpha = 0.65f)
                drawCircle(tint, r, center, style = Stroke(stroke))
                val d = r * 0.707f
                drawLine(tint, Offset(center.x - d, center.y + d), Offset(center.x + d, center.y - d), stroke, StrokeCap.Round)
            } else Canvas(Modifier.fillMaxSize()) { draw() }
        }
        Spacer(Modifier.height(5.dp))
        Text(
            label,
            Modifier.fillMaxWidth().height(16.dp),
            color = labelColor,
            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Medium,
            lineHeight = 14.sp,
            maxLines = 1,
            textAlign = TextAlign.Center,
            autoSize = TextAutoSize.StepBased(6.5.sp, 12.sp),
        )
    }
}

@Composable
internal fun DurationLine(ms: Int, min: Int, max: Int, onChange: (Int) -> Unit, onDone: () -> Unit) {
    val label = stringResource(R.string.mediainfo_duration)
    Line(label) {
        ThinSlider(
            ms.toFloat(),
            { v -> ((v / 100f).roundToInt() * 100).coerceIn(min, max).takeIf { it != ms }?.let(onChange) },
            Modifier.width(180.dp),
            valueRange = min.toFloat()..max.toFloat(),
            onValueChangeFinished = onDone,
            inactive = Am.Field,
        )
        TypedValue(
            KeypadField(label, ms / 1000f, "s", min / 1000f, max / 1000f),
            Modifier.width(48.dp),
            onDone = { v ->
                ((v * 10).roundToInt() * 100).coerceIn(min, max).takeIf { it != ms }?.let(onChange)
                onDone()
            },
        ) {
            Text(
                String.format(Locale.US, "%.1f s", ms / 1000f),
                Modifier.fillMaxWidth(),
                color = Am.OnDark,
                fontSize = 14.sp,
                maxLines = 1,
                textAlign = TextAlign.End,
            )
        }
    }
}

@Composable
internal fun rememberClock(): State<Float> = rememberInfiniteTransition(label = "motion")
    .animateFloat(0f, 1f, infiniteRepeatable(tween(2000, easing = LinearEasing)), label = "clock")
