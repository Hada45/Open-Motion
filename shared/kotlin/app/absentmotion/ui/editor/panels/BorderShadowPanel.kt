package app.absentmotion.ui.editor.panels

import androidx.compose.foundation.interaction.MutableInteractionSource
import app.absentmotion.ui.theme.pressShape
import app.absentmotion.ui.editor.deskSp
import app.absentmotion.ui.editor.deskVerticalScroll
import app.absentmotion.model.path
import app.absentmotion.model.finiteFloat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.rotate
import app.absentmotion.ui.theme.Motion
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.KeyTarget
import app.absentmotion.effects.EffectParam
import app.absentmotion.model.Layer
import app.absentmotion.model.PropRef
import app.absentmotion.model.StyleColors
import app.absentmotion.model.borders
import app.absentmotion.model.formatNumber
import app.absentmotion.model.parseColor
import app.absentmotion.model.shadow
import app.absentmotion.model.stroke
import app.absentmotion.model.valueAt
import app.absentmotion.model.withBorderAdded
import app.absentmotion.model.withBorderDirection
import app.absentmotion.model.withBorderMoved
import app.absentmotion.model.withBorderRemoved
import app.absentmotion.model.withShadowEnabled
import app.absentmotion.model.withStrokeAttr
import app.absentmotion.model.withStrokeEnabled
import app.absentmotion.ui.editor.ChromeIcons
import app.absentmotion.ui.editor.LocalRail
import app.absentmotion.ui.editor.PanelIcons
import app.absentmotion.ui.editor.rememberReorder
import app.absentmotion.ui.editor.reorderGrip
import app.absentmotion.ui.editor.reorderLift
import app.absentmotion.ui.editor.reorderSlot
import app.absentmotion.ui.theme.Am
import androidx.compose.runtime.key
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import app.absentmotion.R
import app.absentmotion.ui.HoldName

private var tab by mutableIntStateOf(0)
private var colourEditing by mutableStateOf<PropRef?>(null)
private var colourDefault = StyleColors.Black
private var openBorder by mutableIntStateOf(-1)
private var strokeField by mutableIntStateOf(0)
private var borderField by mutableIntStateOf(0)
private var shadowField by mutableIntStateOf(0)
private var endPicker by mutableIntStateOf(-1)

private fun resetBorderShadow() {
    tab = 0
    colourEditing = null
    colourDefault = StyleColors.Black
    openBorder = -1
    strokeField = 0
    borderField = 0
    shadowField = 0
    endPicker = -1
}

@Composable
internal fun BorderShadowLifetime(owner: Any, layerId: Long, panel: app.absentmotion.editor.EditorPanel) {
    DisposableEffect(owner, layerId, panel) {
        resetBorderShadow()
        onDispose { resetBorderShadow() }
    }
}

internal val StrokeSize = child("path-stroke/size")
internal val StrokeColour = child("path-stroke/color")
internal val ShadowColour = child("shadow/color")
internal val ShadowRefs = listOf(ShadowColour, child("shadow/size"), child("shadow/opacity"), child("shadow/offset"))
private val ShadowTargets = listOf(KeyTarget(ShadowColour, "#ff000000", "color"), KeyTarget(ShadowRefs[1], "4.000000"),
    KeyTarget(ShadowRefs[2], "1.000000"), KeyTarget(ShadowRefs[3], "3.000000,3.000000", "vec2"))

internal fun spinner(id: String, label: String, step: String, max: String? = null, type: String? = null, default: String = "0") =
    EffectParam(id, label, "float", default, 0f, max?.toFloat() ?: Float.MAX_VALUE, step.toFloat(), percent = type == "percent")
@Composable
private fun sizeParam(default: String) = spinner("Size", stringResource(R.string.panel_size), "1", default = default)
@Composable
private fun alphaParam(max: String = "1") = spinner("Alpha", stringResource(R.string.panel_alpha), "0.01", max, "percent", "1")
@Composable
private fun positionParam() = positionParamOf(stringResource(R.string.panel_position))

internal fun positionParamOf(label: String) = EffectParam("Position", label, "point", "3,3", step = 1f)

private val CardBg get() = Am.Field
private val ButtonBg get() = Am.PanelInset

internal fun borderShadowTarget(layer: Layer): KeyTarget? {
    colourEditing?.let { return KeyTarget(it, String.format(java.util.Locale.US, "#%08x", colourDefault), "color") }
    return when (tab) {
        0 -> if (layer.stroke.let { it.present && it.enabled }) (if (strokeField == 1) KeyTarget(StrokeColour, "#ff000000", "color") else KeyTarget(StrokeSize, "4.000000")) else null
        1 -> layer.borders.getOrNull(openBorder)?.let { if (borderField == 0) KeyTarget(it.colorRef, "#ffffffff", "color") else KeyTarget(it.sizeRef, "6.000000") }
        else -> if (layer.shadow.let { it.present && it.enabled }) ShadowTargets[shadowField] else null
    }
}

@Composable
internal fun BorderShadowTabs(modifier: Modifier) {
    val usable = colourEditing == null
    Column(modifier.then(if (usable) Modifier else Modifier.dimmed())) {
        for (i in 0..2) {
            val press = remember { MutableInteractionSource() }
            Box(Modifier.weight(1f).fillMaxWidth().then(if (usable) Modifier.clickable(press, null) { tab = i; endPicker = -1 } else Modifier).padding(10.px, 11.px, 11.px, 11.px)) {
                Box(Modifier.fillMaxSize().pressShape(press, PanelShape).then(if (tab == i) Modifier.background(PanelDark) else Modifier), contentAlignment = Alignment.Center) {
                    PanelIcon(TabIcons[i], if (tab == i) Am.Accent else Am.OnDark, description = stringResource(TabNames[i]))
                }
                HoldName(stringResource(TabNames[i]))
            }
        }
    }
}

internal val TabIcons = listOf(PanelIcons.TabStroke, PanelIcons.TabBorder, PanelIcons.BorderShadow)
internal val TabNames = listOf(R.string.border_stroke, R.string.border, R.string.shadow_title)

@Composable
internal fun BorderShadowPanel(state: EditorState, layer: Layer, modifier: Modifier = Modifier) {
    val rail = LocalRail.current
    Box(modifier) {
        val editing = colourEditing?.takeIf { layer.node.path(it.name.substringBeforeLast('/')) != null }
        if (editing == null && colourEditing != null) SideEffect { colourEditing = null }
        if (editing != null) ColourEditor(state, layer, editing)
        else if (rail) Column(Modifier.fillMaxSize()) {
            RailBorderShadowTabs()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                when {
                    tab == 0 -> if (endPicker >= 0) EndPicker(state, layer) else StrokeTab(state, layer)
                    tab == 1 -> BorderTab(state, layer)
                    else -> ShadowTab(state, layer)
                }
            }
        } else Box(Modifier.width(744.px).fillMaxHeight()) {
            when {
                tab == 0 -> if (endPicker >= 0) EndPicker(state, layer) else StrokeTab(state, layer)
                tab == 1 -> BorderTab(state, layer)
                else -> ShadowTab(state, layer)
            }
        }
    }
}

@Composable
private fun RailBorderShadowTabs() {
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp).height(44.dp).clip(PanelShape).background(ButtonBg).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (i in 0..2) {
            val active = tab == i
            val name = stringResource(TabNames[i])
            Row(
                Modifier.weight(1f).fillMaxHeight().clip(PanelShape).background(if (active) PanelDark else Color.Transparent)
                    .clickable { tab = i; endPicker = -1 }.padding(horizontal = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PanelIcon(TabIcons[i], if (active) Am.Accent else Am.OnDark, size = 18.dp, description = name)
                Text(name, color = if (active) Am.Accent else Am.OnDark, fontSize = 14.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, softWrap = false)
            }
        }
    }
}

internal fun colourOf(layer: Layer, ref: PropRef, default: Int): Int = parseColor(layer.element(ref)?.valueAt(layer.t)) ?: default

private fun editColour(ref: PropRef, default: Int) {
    colourEditing = ref
    colourDefault = default
}

internal fun EditorState.setRow(ref: PropRef, text: String, gesture: Boolean) =
    editSelected(if (gesture) ref.name else null) { it.withValue(ref, text.split(',').joinToString(",") { v -> formatNumber(v.finiteFloat() ?: 0f) }) }

@Composable
private fun ColourEditor(state: EditorState, layer: Layer, ref: PropRef) {
    val argb = colourOf(layer, ref, colourDefault)
    if (LocalRail.current) {
        Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth().height(44.dp).clip(PanelShape).background(Am.Field).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(38.dp).clickable { colourEditing = null }, contentAlignment = Alignment.Center) {
                    PanelIcon(PanelIcons.Check, Am.Accent, description = stringResource(R.string.done))
                    HoldName(stringResource(R.string.done))
                }
                Text(stringResource(R.string.color), color = Am.OnDark, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
            }
            ColorPicker(state, layer, Modifier.fillMaxWidth().weight(1f), argb) { c, key -> state.setColour(ref, c, key) }
        }
        return
    }
    Box(Modifier.fillMaxSize()) {
        Row(Modifier.offset(28.px, 37.px).size(856.px, 83.px).clip(PanelShape).background(Am.Field), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(83.px).clickable { colourEditing = null }, contentAlignment = Alignment.Center) {
                PanelIcon(PanelIcons.Check, Am.Accent, description = stringResource(R.string.done))
                HoldName(stringResource(R.string.done))
            }
            Text(stringResource(R.string.color), color = Am.OnDark, fontSize = 15.sp, maxLines = 1, softWrap = false)
        }
        ColorPicker(state, layer, Modifier.offset(28.px, 162.px).size(856.px, 359.px), argb) { c, key -> state.setColour(ref, c, key) }
    }
}

@Composable
private fun TitleRow(title: String, on: Boolean, swatch: Int?, onSwatch: () -> Unit, onSwitch: (Boolean) -> Unit) {
    if (LocalRail.current) {
        Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (swatch != null) ColourSwatch(swatch, 30.dp, onClick = onSwatch)
            Text(title, Modifier.weight(1f), color = Am.OnDark, fontSize = 17.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
            PanelSwitch(on, Modifier, onSwitch)
        }
        return
    }
    Box(Modifier.fillMaxWidth().height(105.px)) {
        if (swatch != null) ColourSwatch(swatch, 69.px, Modifier.offset(36.px, 18.px), onClick = onSwatch)
        Text(title, Modifier.offset((if (swatch != null) 130 else 36).px, 22.px), color = Am.OnDark, fontSize = 16.sp, maxLines = 1, softWrap = false)
        PanelSwitch(on, Modifier.offset(575.px, 15.px), onSwitch)
    }
}

@Composable
private fun ColourRow(argb: Int, active: Boolean, select: () -> Unit, open: () -> Unit) {
    val rail = LocalRail.current
    Row(Modifier.fillMaxWidth().height(if (rail) 46.dp else 38.dp).padding(horizontal = if (rail) 10.dp else 3.dp, vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        PropertyLabel(stringResource(R.string.color), active, true, Modifier.width(if (rail) 96.dp else 75.dp).fillMaxHeight(), select)
        Spacer(Modifier.weight(1f))
        Text("${(argb shr 16) and 255} ${(argb shr 8) and 255} ${argb and 255}", Modifier.clickable { select(); open() },
            color = Am.Caption, fontSize = if (rail) 13.sp else deskSp(9f), maxLines = 1, softWrap = false)
        ColourSwatch(argb, if (rail) 28.dp else 69.px, Modifier.padding(start = 10.dp, end = if (rail) 2.dp else 29.px)) { select(); open() }
    }
}

@Composable
private fun StrokeTab(state: EditorState, layer: Layer) {
    val s = layer.stroke
    val on = s.present && s.enabled
    if (LocalRail.current) {
        Column(Modifier.fillMaxSize().deskVerticalScroll().padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TitleRow(stringResource(R.string.border_stroke), on, s.color, { strokeField = 1; if (on) editColour(StrokeColour, StyleColors.Black) }) {
                state.editSelected { l -> l.withStrokeEnabled(it) }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp).then(if (on) Modifier else Modifier.dimmed()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.fillMaxWidth().clip(PanelShape).background(CardBg).padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically) {
                        PropertyLabel(stringResource(R.string.panel_size), strokeField == 0, on, Modifier.weight(1f).fillMaxHeight()) { strokeField = 0 }
                        Spacer(Modifier.width(8.dp))
                        ValueBox(formatFixed(s.width, 1), false, strokeField == 0, Modifier.widthIn(min = 68.dp).height(32.dp), 8f, on, { strokeField = 0 }) {
                            strokeField = 0
                            state.askNumber("", s.width, "", 0f, 10000f) { v -> state.setRow(StrokeSize, "${v.coerceAtLeast(0f)}", false) }
                        }
                    }
                    EffectRuler(s.width, 0.1f, 0f, 10000f, on, { strokeField = 0 }, { state.setRow(StrokeSize, "$it", true) }, state::endGesture,
                        Modifier.fillMaxWidth().height(40.dp), default = 4f, vibrate = state.settings.vibration)
                }
                val caps = listOf("butt", "round", "square")
                val joins = listOf("bevel", "round", "miter")
                Row(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Choices(CapNames, app.absentmotion.model.strokeCapIndex(s.cap), Modifier.weight(1f).fillMaxHeight(), on, { state.editSelected { l -> l.withStrokeAttr("cap", caps[it]) } }) { i, lit -> capGlyph(i, lit) }
                    Choices(JoinNames, joins.indexOf(s.join).coerceAtLeast(0), Modifier.weight(1f).fillMaxHeight(), on, { state.editSelected { l -> l.withStrokeAttr("join", joins[it]) } }) { i, lit -> joinGlyph(i, lit) }
                }
                Row(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (end in 0..1) {
                        Box(
                            Modifier.weight(1f).fillMaxHeight().clip(PanelShape).background(ButtonBg)
                                .then(if (on) Modifier.clickable { endPicker = end } else Modifier),
                            contentAlignment = Alignment.Center,
                        ) {
                            val style = if (end == 0) s.start else s.end
                            val name = stringResource(if (end == 0) R.string.border_stroke_start else R.string.border_stroke_end)
                            if (style == "none") Text(name, color = Am.OnDark, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false)
                            else { EndGlyph(style, Am.OnDark, 38.dp); HoldName(name) }
                        }
                    }
                }
            }
        }
        return
    }
    Box(Modifier.fillMaxSize()) {
        TitleRow(stringResource(R.string.border_stroke), on, s.color, { strokeField = 1; if (on) editColour(StrokeColour, StyleColors.Black) }) {
            state.editSelected { l -> l.withStrokeEnabled(it) }
        }
        Box(Modifier.at(0, 119, 721, 160)) {
            EffectRuler(s.width, 0.1f, 0f, 10000f, on, { strokeField = 0 }, { state.setRow(StrokeSize, "$it", true) }, state::endGesture,
                Modifier.fillMaxSize().padding(end = 165.px), default = 4f, vibrate = state.settings.vibration)
            ValueBox(formatFixed(s.width, 1), false, strokeField == 0, Modifier.align(Alignment.CenterEnd).size(155.px, 127.px), 8f, on, { strokeField = 0 }) {
                strokeField = 0
                state.askNumber("", s.width, "", 0f, 10000f) { v -> state.setRow(StrokeSize, "${v.coerceAtLeast(0f)}", false) }
            }
        }
        val caps = listOf("butt", "round", "square")
        val joins = listOf("bevel", "round", "miter")
        Choices(CapNames, app.absentmotion.model.strokeCapIndex(s.cap), Modifier.at(23, 302, 338, 84), on, { state.editSelected { l -> l.withStrokeAttr("cap", caps[it]) } }) { i, lit -> capGlyph(i, lit) }
        Choices(JoinNames, joins.indexOf(s.join).coerceAtLeast(0), Modifier.at(383, 302, 338, 84), on, { state.editSelected { l -> l.withStrokeAttr("join", joins[it]) } }) { i, lit -> joinGlyph(i, lit) }
        for (end in 0..1) {
            Box(
                Modifier.at(if (end == 0) 23 else 383, 409, 338, 84).clip(PanelShape).background(ButtonBg)
                    .then(if (on) Modifier.clickable { endPicker = end } else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) { drawEndCorner(end) }
                val style = if (end == 0) s.start else s.end
                val name = stringResource(if (end == 0) R.string.border_stroke_start else R.string.border_stroke_end)
                if (style == "none") Text(name, color = Am.OnDark, fontSize = 16.sp, maxLines = 1, softWrap = false)
                else { EndGlyph(style, Am.OnDark, 40.dp); HoldName(name) }
            }
        }
    }
}

internal val CapNames = listOf(R.string.stroke_cap_butt, R.string.stroke_cap_round, R.string.stroke_cap_square)
internal val JoinNames = listOf(R.string.stroke_join_bevel, R.string.stroke_join_round, R.string.stroke_join_miter)

@Composable
private fun Choices(names: List<Int>, selected: Int, modifier: Modifier, enabled: Boolean, onPick: (Int) -> Unit, glyph: DrawScope.(Int, Boolean) -> Unit) {
    Row(modifier.clip(PanelShape).background(ButtonBg), Arrangement.spacedBy(3.px)) {
        names.forEachIndexed { i, id ->
            val name = stringResource(id)
            Box(
                Modifier.weight(1f).fillMaxHeight().clip(PanelShape).background(if (i == selected) CardBg else ButtonBg).buttonLabel(name)
                    .then(if (enabled) Modifier.clickable { onPick(i) } else Modifier),
            ) {
                Canvas(Modifier.matchParentSize()) { glyph(i, i == selected) }
                HoldName(name)
            }
        }
    }
}

internal fun endName(style: String) = when (style) {
    "arrow" -> R.string.stroke_end_arrow
    "t-line" -> R.string.stroke_end_t_line
    "square" -> R.string.stroke_end_square
    "square-filled" -> R.string.stroke_end_square_filled
    "diamond" -> R.string.stroke_end_diamond
    "diamond-filled" -> R.string.stroke_end_diamond_filled
    "arrow-hollow" -> R.string.stroke_end_arrow_hollow
    "arrow-filled" -> R.string.stroke_end_arrow_filled
    "circle-hollow" -> R.string.stroke_end_circle_hollow
    "circle-filled" -> R.string.stroke_end_circle_filled
    "teardrop-hollow" -> R.string.stroke_end_teardrop_hollow
    "teardrop-filled" -> R.string.stroke_end_teardrop_filled
    else -> R.string.none
}

private val GlyphFill get() = Am.OnDark
private val GlyphEdge get() = Am.Caption
private val GlyphLine get() = Am.Faint
private val GlyphLit get() = Am.Accent

internal fun DrawScope.drawEndCorner(end: Int) {
    val u = 1.px.toPx()
    val x = if (end == 0) size.width - 8 * u else 8 * u
    val dx = if (end == 0) -10 * u else 10 * u
    drawPath(Path().apply { moveTo(x, 8 * u); lineTo(x + dx, 8 * u); lineTo(x, 18 * u); close() }, Am.Caption)
}

internal fun DrawScope.drawGrip() {
    val u = 1.px.toPx()
    for (i in -1..1) drawLine(Am.Inactive, Offset(size.width / 2 - 22 * u, size.height / 2 + i * 9 * u), Offset(size.width / 2 + 22 * u, size.height / 2 + i * 9 * u), 2.5f * u)
}

internal object BorderShadowFields {
    var tab: Int get() = app.absentmotion.ui.editor.panels.tab; set(v) { app.absentmotion.ui.editor.panels.tab = v }
    var colourEditing: PropRef? get() = app.absentmotion.ui.editor.panels.colourEditing; set(v) { app.absentmotion.ui.editor.panels.colourEditing = v }
    var colourDefault: Int get() = app.absentmotion.ui.editor.panels.colourDefault; set(v) { app.absentmotion.ui.editor.panels.colourDefault = v }
    var openBorder: Int get() = app.absentmotion.ui.editor.panels.openBorder; set(v) { app.absentmotion.ui.editor.panels.openBorder = v }
    var strokeField: Int get() = app.absentmotion.ui.editor.panels.strokeField; set(v) { app.absentmotion.ui.editor.panels.strokeField = v }
    var borderField: Int get() = app.absentmotion.ui.editor.panels.borderField; set(v) { app.absentmotion.ui.editor.panels.borderField = v }
    var shadowField: Int get() = app.absentmotion.ui.editor.panels.shadowField; set(v) { app.absentmotion.ui.editor.panels.shadowField = v }
    var endPicker: Int get() = app.absentmotion.ui.editor.panels.endPicker; set(v) { app.absentmotion.ui.editor.panels.endPicker = v }
    fun reset() = resetBorderShadow()
}

private fun DrawScope.node(at: Offset, lit: Boolean, u: Float) {
    drawCircle(GlyphFill, 7.5f * u, at)
    drawCircle(if (lit) GlyphLit else GlyphEdge, 7.5f * u, at, style = Stroke(2 * u))
}

internal fun DrawScope.capGlyph(cap: Int, lit: Boolean) {
    val u = 1.px.toPx()
    val top = 20 * u; val bottom = 65 * u; val right = 98 * u; val h = (bottom - top) / 2
    val nodeX = (if (cap == 0) 34 else 46) * u
    val y = (top + bottom) / 2
    val left = nodeX - if (cap == 0) 0f else h
    val body = Path().apply {
        moveTo(right, top)
        if (cap == 1) { lineTo(nodeX, top); arcTo(androidx.compose.ui.geometry.Rect(left, top, nodeX + h, bottom), 270f, -180f, false); lineTo(right, bottom) }
        else { lineTo(left, top); lineTo(left, bottom); lineTo(right, bottom) }
    }
    drawPath(body, GlyphFill)
    drawPath(body, if (lit) GlyphLit else GlyphEdge, style = Stroke(3 * u))
    drawLine(if (lit) GlyphLit else GlyphLine, Offset(nodeX, y), Offset(right - 4 * u, y), 2 * u)
    node(Offset(nodeX, y), lit, u)
}

internal fun DrawScope.joinGlyph(join: Int, lit: Boolean) {
    val u = 1.px.toPx()
    val left = 26 * u; val top = 14 * u; val right = 82 * u; val bottom = size.height; val k = 26 * u
    val body = Path().apply {
        moveTo(left, bottom)
        when (join) {
            0 -> { lineTo(left, top + k); lineTo(left + k, top) }
            1 -> { lineTo(left, top + k); quadraticTo(left, top, left + k, top) }
            else -> lineTo(left, top)
        }
        lineTo(right, top)
    }
    drawPath(Path().apply { addPath(body); lineTo(right, bottom); close() }, GlyphFill)
    drawPath(body, if (lit) GlyphLit else GlyphEdge, style = Stroke(3 * u))
    val n = Offset(55 * u, 43.5f * u)
    val line = if (lit) GlyphLit else GlyphLine
    drawLine(line, n, Offset(right, n.y), 2 * u)
    drawLine(line, n, Offset(n.x, bottom), 2 * u)
    node(n, lit, u)
}

@Composable
private fun EndPicker(state: EditorState, layer: Layer) {
    val s = layer.stroke
    val which = endPicker
    val current = if (which == 0) s.start else s.end
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(32.dp).clickable { endPicker = -1 }, contentAlignment = Alignment.Center) { PanelIcon(PanelIcons.Back, Am.OnDark, description = stringResource(R.string.topbar_back)); HoldName(stringResource(R.string.topbar_back)) }
            Text(stringResource(if (which == 0) R.string.border_stroke_start else R.string.border_stroke_end), Modifier.padding(start = 8.dp).weight(1f), color = Am.OnDark, fontSize = 15.sp)
        }
        EffectNumbers(state, spinner("Size", stringResource(R.string.panel_size), "0.1", default = "1"), "${s.endSize}", true, true, {}) { text, gesture ->
            state.editSelected(if (gesture) "end-size" else null) { it.withStrokeAttr("end-size", formatNumber((text.finiteFloat() ?: 1f).coerceAtLeast(0f))) }
        }
        Row(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StrokeEnds.forEach { style ->
                val name = stringResource(endName(style))
                Box(
                    Modifier.size(52.dp, 50.dp).clip(PanelShape).background(if (style == current) CardBg else ButtonBg).then(if (style == "none") Modifier else Modifier.buttonLabel(name))
                        .clickable { state.editSelected { it.withStrokeAttr(if (which == 0) "start" else "end", style) } },
                    contentAlignment = Alignment.Center,
                ) {
                    if (style == "none") Text(name, color = if (style == current) Am.Accent else Am.OnDark, fontSize = deskSp(11f))
                    else { EndGlyph(style, if (style == current) Am.Accent else Am.OnDark); HoldName(name) }
                }
            }
        }
    }
}

internal val Directions = listOf("inside", "centered", "outside")
internal val DirectionLabels = listOf(R.string.border_inside, R.string.border_center, R.string.border_outside)

@Composable
private fun BorderTab(state: EditorState, layer: Layer) {
    val borders = layer.borders
    val scroll = rememberScrollState()
    val reorder = rememberReorder(state, scroll, top = 18.px, pitch = 122.px)
    val reorderLabel = stringResource(R.string.effects_reorder)
    Column(Modifier.fillMaxSize().deskVerticalScroll(scroll).padding(start = 18.px, end = 18.px, top = 18.px)) {
        val opened = openBorder.takeIf { it in borders.indices } ?: -1
        key(reorder.generation) {
            borders.forEach { b ->
                val isOpen = opened == b.index
                val shown = remember { MutableTransitionState(!isOpen) }.apply { targetState = opened < 0 || isOpen }
                AnimatedVisibility(shown, enter = expandVertically(Motion.enter()) + fadeIn(Motion.enter()), exit = shrinkVertically(Motion.exit()) + fadeOut(Motion.exit())) {
                    Column(
                        Modifier.padding(bottom = 18.px).reorderSlot(reorder, b.index).fillMaxWidth().reorderLift(reorder, b.index, 4.dp).clip(PanelShape).background(CardBg),
                    ) {
                        val turn by animateFloatAsState(if (isOpen) 90f else 0f, Motion.fast(), label = "border")
                        Row(Modifier.fillMaxWidth().height(104.px).background(animateColorAsState(if (isOpen) Am.CardHeader else CardBg, Motion.fast(), label = "header").value).clickable { openBorder = if (isOpen) -1 else b.index; borderField = 0 }, verticalAlignment = Alignment.CenterVertically) {
                            Canvas(Modifier.padding(start = 36.px).size(51.px).rotate(turn)) { triangle(down = false) }
                            Box(Modifier.weight(1f)) {
                                Crossfade(isOpen, animationSpec = Motion.fast(), label = "border") { expanded ->
                                    if (expanded) Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(stringResource(R.string.border), Modifier.padding(start = 30.px).weight(1f), color = Am.OnDark, fontSize = 16.sp, maxLines = 1)
                                        Box(Modifier.size(101.px).clickable { state.editSelected { it.withBorderRemoved(b.index) }; openBorder = -1 }, contentAlignment = Alignment.Center) {
                                            PanelIcon(ChromeIcons.Trash, Am.OnDark, size = 28.dp, description = stringResource(R.string.delete))
                                            HoldName(stringResource(R.string.delete))
                                        }
                                    } else Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(formatPlain(b.size) + "px", Modifier.padding(start = 28.px).width(78.px), color = Am.OnDark, maxLines = 1, softWrap = false, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(8.sp, 16.sp, 0.5.sp))
                                        ColourSwatch(b.color, 56.px, Modifier.padding(start = 28.px), round = true)
                                        Text(stringResource(DirectionLabels[Directions.indexOf(b.direction).coerceAtLeast(0)]), Modifier.padding(start = 28.px).weight(1f), color = Am.OnDark, fontSize = 16.sp, maxLines = 1, softWrap = false)
                                        Canvas(Modifier.size(84.px).semantics { contentDescription = reorderLabel }.reorderGrip(reorder, b.index, borders.size) { from, to ->
                                            state.editSelected { it.withBorderMoved(from, to) }
                                        }) { drawGrip() }
                                    }
                                }
                            }
                        }
                        Folding(isOpen) {
                            Column(Modifier.padding(bottom = 8.px)) {
                                Row(Modifier.padding(start = 8.px, end = 8.px, top = 15.px).fillMaxWidth().height(77.px), Arrangement.spacedBy(3.px)) {
                                    Directions.forEachIndexed { i, d ->
                                        val chosen = b.direction == d
                                        Box(Modifier.weight(1f).fillMaxHeight().background(if (chosen) Am.Chosen else Am.FieldHi)
                                            .clickable { state.editSelected { it.withBorderDirection(b.index, d) } }, contentAlignment = Alignment.Center) {
                                            Text(stringResource(DirectionLabels[i]).uppercase(), Modifier.padding(horizontal = 2.dp), color = if (chosen) Am.Accent else Am.OnDark, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(8.sp, 15.sp, 0.5.sp))
                                        }
                                    }
                                }
                                Spacer(Modifier.height(15.px))
                                ColourRow(b.color, borderField == 0, { borderField = 0 }) { editColour(b.colorRef, StyleColors.White) }
                                EffectNumbers(state, sizeParam(if (b.direction == "centered") "4" else "6"), "${b.size}", true, borderField == 1, { borderField = 1 }) { text, gesture -> state.setRow(b.sizeRef, text, gesture) }
                            }
                        }
                    }
                }
            }
        }
        Folding(opened < 0) {
            Row(
                Modifier.padding(bottom = 18.px).fillMaxWidth().height(104.px).clip(PanelShape).background(ButtonBg)
                    .clickable { state.editSelected { it.withBorderAdded() }; openBorder = borders.size; borderField = 0 },
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                PanelIcon(ChromeIcons.Plus, Am.OnDark, size = 16.dp)
                Text(stringResource(R.string.add_border), Modifier.padding(start = 18.px), color = Am.OnDark, fontSize = 16.sp, maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
private fun Folding(visible: Boolean, content: @Composable () -> Unit) =
    AnimatedVisibility(visible, enter = expandVertically(Motion.enter()) + fadeIn(Motion.enter()), exit = shrinkVertically(Motion.exit()) + fadeOut(Motion.exit())) { content() }

internal fun DrawScope.triangle(down: Boolean) {
    val w = size.width
    val p = if (down) Path().apply { moveTo(w * 0.15f, w * 0.3f); lineTo(w * 0.85f, w * 0.3f); lineTo(w * 0.5f, w * 0.75f); close() }
    else Path().apply { moveTo(w * 0.3f, w * 0.15f); lineTo(w * 0.75f, w * 0.5f); lineTo(w * 0.3f, w * 0.85f); close() }
    drawPath(p, Am.OnDark)
}

@Composable
private fun ShadowTab(state: EditorState, layer: Layer) {
    val s = layer.shadow
    val on = s.present && s.enabled
    Column(Modifier.fillMaxSize()) {
        TitleRow(stringResource(R.string.shadow_title), on, null, {}) { checked -> state.editSelected { it.withShadowEnabled(checked) } }
        Column(Modifier.fillMaxSize().deskVerticalScroll().then(if (on) Modifier else Modifier.dimmed())) {
            fun select(i: Int) = { shadowField = i }
            ColourRow(s.color, shadowField == 0, select(0)) { if (on) editColour(ShadowColour, StyleColors.Black) }
            EffectNumbers(state, sizeParam("4"), "${s.size}", on, shadowField == 1, select(1)) { text, g -> state.setRow(ShadowRefs[1], text, g) }
            EffectNumbers(state, alphaParam("5"), "${s.opacity}", on, shadowField == 2, select(2)) { text, g -> state.setRow(ShadowRefs[2], text, g) }
            EffectNumbers(state, positionParam(), "${s.x},${s.y}", on, shadowField == 3, select(3)) { text, g -> state.setRow(ShadowRefs[3], text, g) }
        }
    }
}
