package app.absentmotion.ui.editor.panels

import app.absentmotion.ui.editor.deskVerticalScroll
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.cutBrushMask
import app.absentmotion.editor.maskBrush
import app.absentmotion.editor.switchBrushMask
import app.absentmotion.model.brushMaskOn
import app.absentmotion.model.hasBrushMask
import app.absentmotion.model.maskable
import app.absentmotion.model.Layer
import app.absentmotion.model.PropRef
import app.absentmotion.model.blend
import app.absentmotion.model.withBlend
import app.absentmotion.ui.editor.PanelIcons
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Motion
import app.absentmotion.ui.theme.animatedColor

internal class Mode(val id: String, @StringRes val name: Int)

internal val Categories: List<Pair<Int, List<Mode>>> = listOf(
    R.string.blend_cat_normal to listOf(Mode("normal", R.string.blend_normal)),
    R.string.blend_cat_darken to listOf(Mode("multiply", R.string.blend_multiply), Mode("darken", R.string.blend_darken), Mode("darker-color", R.string.blend_darker_color), Mode("color-burn", R.string.blend_color_burn), Mode("linear-burn", R.string.blend_linear_burn)),
    R.string.blend_cat_lighten to listOf(Mode("screen", R.string.blend_screen), Mode("lighten", R.string.blend_lighten), Mode("lighter-color", R.string.blend_lighter_color), Mode("color-dodge", R.string.blend_color_dodge), Mode("linear-dodge", R.string.blend_linear_dodge)),
    R.string.blend_cat_contrast to listOf(Mode("overlay", R.string.blend_overlay), Mode("soft-light", R.string.blend_soft_light), Mode("hard-light", R.string.blend_hard_light), Mode("soft-overlay", R.string.blend_soft_overlay), Mode("vivid-light", R.string.blend_vivid_light), Mode("linear-light", R.string.blend_linear_light), Mode("pin-light", R.string.blend_pin_light)),
    R.string.blend_cat_difference to listOf(Mode("diff", R.string.blend_difference), Mode("exclusion", R.string.blend_exclusion), Mode("subtract", R.string.blend_subtract), Mode("divide", R.string.blend_divide)),
    R.string.blend_cat_color to listOf(Mode("hue", R.string.blend_hue), Mode("saturation", R.string.blend_saturation), Mode("color", R.string.blend_color), Mode("luminance", R.string.blend_luminance)),
    R.string.blend_cat_mask to listOf(Mode("mask", R.string.blend_mask), Mode("exclude", R.string.blend_exclude), Mode("luma-mask", R.string.blend_luma_mask), Mode("luma-exclude", R.string.blend_luma_exclude)),
)

private val RowFill get() = Am.Button
private val ValueFill get() = Am.Well
private val SliderMint get() = Am.AccentLit
private val IconGrey get() = Am.Faint

internal val OpacityRef = PropRef.Opacity

@Composable
internal fun BlendingPanel(state: EditorState, layer: Layer, modifier: Modifier = Modifier) {
    val opacity = layer.opacity
    val blend = layer.blend
    val expanded = remember { mutableStateOf(setOf(Categories.firstOrNull { c -> c.second.any { it.id == blend } }?.first ?: R.string.blend_cat_normal)) }
    var lastExpanded by remember { mutableStateOf<Int?>(null) }
    val scroll = rememberScrollState()
    val cardBottoms = remember { mutableStateMapOf<Int, Float>() }
    val bottomMarginPx = with(androidx.compose.ui.platform.LocalDensity.current) { 16.px.toPx() }
    LaunchedEffect(lastExpanded, expanded.value) {
        val target = lastExpanded ?: return@LaunchedEffect
        if (target !in expanded.value) return@LaunchedEffect
        withFrameNanos {}
        withFrameNanos {}
        val cardBottom = cardBottoms[target] ?: return@LaunchedEffect
        val viewport = scroll.viewportSize
        if (viewport > 0 && cardBottom > scroll.value + viewport) {
            scroll.animateScrollTo((cardBottom - viewport + bottomMarginPx).toInt().coerceIn(0, scroll.maxValue))
        }
    }
    Box(modifier) {
        PanelIcon(PanelIcons.Opacity, IconGrey, Modifier.offset(19.px, 43.px), size = 56.px)
        OpacitySlider(state, opacity, Modifier.offset(122.px, 14.px).size(560.px, 113.px))
        Box(
            Modifier.offset(734.px, 14.px).size(158.px, 113.px).clip(PanelShape).background(ValueFill)
                .typeOnDoubleTap { state.askNumber("", opacity * 100, "%", 0f, 100f) { v -> state.setNumber(OpacityRef, (v / 100f).coerceIn(0f, 1f)) } },
            contentAlignment = Alignment.Center,
        ) { Text("${Math.round(opacity * 100)}%", color = Am.OnDark, fontSize = 15.5.sp, maxLines = 1, softWrap = false) }
        Column(
            Modifier.padding(top = 145.px).fillMaxSize().deskVerticalScroll(scroll).padding(start = 18.px, end = 18.px, bottom = 18.px),
            verticalArrangement = Arrangement.spacedBy(18.px),
        ) {
            Categories.forEach { (name, modes) ->
                val open = name in expanded.value
                val current = modes.firstOrNull { it.id == blend }
                Column(Modifier.fillMaxWidth().onGloballyPositioned { coords -> cardBottoms[name] = coords.boundsInParent().bottom }) {
                    Row(
                        Modifier.fillMaxWidth().height(104.px).clip(PanelShape).background(RowFill)
                            .clickable {
                                if (modes.size == 1) state.editSelected { it.withBlend(modes[0].id) }
                                else if (open) expanded.value -= name
                                else {
                                    expanded.value += name
                                    lastExpanded = name
                                }
                            },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.width(if (modes.size > 1) 101.px else 26.px), contentAlignment = Alignment.Center) {
                            if (modes.size > 1) Chevron(open)
                        }
                        Text(stringResource(name), Modifier.weight(1f), color = Am.OnDark, fontSize = 15.sp, maxLines = 1, softWrap = false)
                        AnimatedVisibility(
                            current != null && (!open || modes.size == 1),
                            enter = expandHorizontally(Motion.enter()) + fadeIn(Motion.enter()),
                            exit = shrinkHorizontally(Motion.exit()) + fadeOut(Motion.exit()),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                current?.let { c ->
                                    Text(stringResource(c.name), color = Am.Accent, fontSize = 15.sp, maxLines = 1, softWrap = false)
                                    Tick()
                                }
                            }
                        }
                    }
                    AnimatedVisibility(
                        open && modes.size > 1,
                        enter = expandVertically(Motion.enter()) + fadeIn(Motion.enter()),
                        exit = shrinkVertically(Motion.exit()) + fadeOut(Motion.exit()),
                    ) {
                        Column(Modifier.padding(top = 18.px), verticalArrangement = Arrangement.spacedBy(18.px)) {
                            modes.forEach { mode ->
                                val selected = mode.id == blend
                                Row(
                                    Modifier.fillMaxWidth().height(104.px).clip(PanelShape).background(Am.Field).clickable { state.editSelected { it.withBlend(mode.id) } },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(stringResource(mode.name), Modifier.padding(start = 101.px).weight(1f), color = animatedColor(if (selected) Am.Accent else Am.OnDark), fontSize = 15.sp, maxLines = 1, softWrap = false)
                                    AnimatedVisibility(
                                        selected,
                                        enter = expandHorizontally(Motion.enter()) + fadeIn(Motion.enter()),
                                        exit = shrinkHorizontally(Motion.exit()) + fadeOut(Motion.exit()),
                                    ) { Tick() }
                                }
                            }
                        }
                    }
                }
            }
            if (layer.maskable) MaskBrushRows(state, layer)
        }
    }
}

@Composable
private fun MaskBrushRows(state: EditorState, layer: Layer) {
    val masked = layer.hasBrushMask
    Row(Modifier.fillMaxWidth().height(104.px).clip(PanelShape).background(RowFill).clickable { state.maskBrush() }, verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.mask_brush), Modifier.padding(start = 26.px).weight(1f), color = Am.OnDark, fontSize = 15.sp, maxLines = 1, softWrap = false)
        if (masked) {
            val on = layer.brushMaskOn
            Box(Modifier.padding(end = 26.px).clip(PanelShape).background(if (on) Am.FieldHi else Am.Field).clickable { state.switchBrushMask(layer.id) }.padding(horizontal = 14.dp, vertical = 5.dp)) {
                Text(stringResource(if (on) R.string.audio_choice_on else R.string.audio_choice_off), color = if (on) Am.Accent else Am.OnDark, fontSize = 13.sp, maxLines = 1)
            }
        }
    }
    if (masked) Row(Modifier.fillMaxWidth().height(104.px).clip(PanelShape).background(RowFill).clickable { state.cutBrushMask(layer.id) }, verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.mask_cut_to_layer), Modifier.padding(start = 26.px).weight(1f), color = Am.OnDark, fontSize = 15.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun Tick() {
    PanelIcon(PanelIcons.CheckCircle, Am.Accent, Modifier.padding(start = 24.px, end = 40.px), size = 56.px)
}

@Composable
private fun Chevron(open: Boolean) {
    val turn by animateFloatAsState(if (open) 90f else 0f, Motion.fast(), label = "chevron")
    Canvas(Modifier.size(14.dp).rotate(turn)) { drawBlendChevron() }
}

internal fun DrawScope.drawBlendChevron() {
    val path = Path().apply {
        moveTo(size.width * 0.25f, size.height * 0.1f); lineTo(size.width * 0.25f, size.height * 0.9f); lineTo(size.width * 0.85f, size.height * 0.5f)
        close()
    }
    drawPath(path, Am.OnDarkDim)
}

@Composable
private fun OpacitySlider(state: EditorState, value: Float, modifier: Modifier) {
    val timing = remember { LongArray(2) }
    val context = androidx.compose.ui.platform.LocalContext.current
    Box(
        modifier.holdAndDoubleTap(timing) { state.setNumber(OpacityRef, 1f); state.endGesture() }.pointerInput(state) { opacityGestures(state, timing) { rulerTip(context) } },
    ) {
        Canvas(Modifier.fillMaxSize()) { drawOpacityTrack(value) }
    }
}

internal suspend fun PointerInputScope.opacityGestures(state: EditorState, timing: LongArray, ended: () -> Unit) {
    awaitEachGesture {
        val down = awaitFirstDown()
        val knob = 17.px.toPx()
        val track = (size.width - 2 * knob).coerceAtLeast(1f)
        fun set(v: Float) = state.setNumber(OpacityRef, v.coerceIn(0f, 1f), "opacity")
        fun at(x: Float) = (x - knob) / track
        down.consume()
        var fine: Boolean? = null
        var anchor = 0f
        var base = 0f
        drag(down.id) { change ->
            change.consume()
            if (fine == null && (change.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                fine = timing.heldBeforeMoving(change.uptimeMillis, viewConfiguration.longPressTimeoutMillis)
                anchor = change.position.x
                base = state.selected?.opacity ?: 1f
            }
            if (fine == true) set(base + (change.position.x - anchor) / track * FINE_FACTOR) else if (fine == false) set(at(change.position.x))
        }
        if (fine == null) set(at(down.position.x))
        state.endGesture()
        if (fine != null) ended()
    }
}

internal fun DrawScope.drawOpacityTrack(value: Float) {
    val y = size.height / 2
    val knob = 17.px.toPx()
    val x = knob + (size.width - 2 * knob) * value
    drawLine(Am.Well, Offset(knob, y), Offset(size.width - knob, y), 6.px.toPx(), StrokeCap.Round)
    drawLine(SliderMint, Offset(knob, y), Offset(x, y), 6.px.toPx(), StrokeCap.Round)
    drawCircle(SliderMint, knob, Offset(x, y))
}
