package app.absentmotion.ui.editor.panels

import app.absentmotion.audio.soundUri
import app.absentmotion.editor.fitCollider
import app.absentmotion.model.shownName
import app.absentmotion.ui.editor.deskSp
import app.absentmotion.globalState
import app.absentmotion.ui.adaptive.deskLayout
import app.absentmotion.ui.editor.deskVerticalScroll
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.Dp
import app.absentmotion.ui.editor.effects.EffectIcons
import kotlinx.coroutines.flow.first
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.ai.isWholePicture
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.FaceState
import app.absentmotion.editor.faceState
import app.absentmotion.editor.pickFace
import app.absentmotion.editor.StabState
import app.absentmotion.editor.analyzeShake
import app.absentmotion.editor.stabLevel
import app.absentmotion.editor.stabState
import app.absentmotion.editor.withStabSource
import app.absentmotion.editor.FullColor
import app.absentmotion.editor.KeypadField
import app.absentmotion.editor.KeypadRequest
import app.absentmotion.effects.EffectDefinition
import app.absentmotion.effects.EffectParam
import app.absentmotion.effects.PalettePreset
import app.absentmotion.effects.Palettes
import app.absentmotion.model.*
import app.absentmotion.platform.readAtMost
import app.absentmotion.platform.rememberDocumentPicker
import app.absentmotion.ui.editor.pickBlipSound
import app.absentmotion.ui.editor.DropOrRise
import app.absentmotion.ui.editor.LocalRail
import app.absentmotion.ui.editor.MenuPopup
import app.absentmotion.ui.editor.MenuRow
import app.absentmotion.ui.editor.MotionSheet
import app.absentmotion.ui.editor.PanelIcons
import app.absentmotion.ui.editor.Tile
import app.absentmotion.ui.editor.TileGrid
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Presence
import app.absentmotion.ui.theme.withUiFont
import kotlin.math.*
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.absentmotion.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun EffectSettings(state: EditorState, layer: Layer, instance: XmlNode, definition: EffectDefinition,
                            active: EffectParam?, select: (EffectParam?) -> Unit, scroll: ScrollState? = null,
                            effectIndex: Int = state.effectIndex) {
    val index = effectIndex
    val enabled = definition.available
    val turn = effectTurn(definition, index)
    if (turn != null && enabled && state.effectIndex == index) TurnHook(state, turn)
    val hint = when {
        definition.key == "book3d" && layer.bookPages < 2 -> R.string.book3d_hint
        definition.key == "lightshadow" && layer.isWholePicture -> R.string.lightshadow_hint
        else -> null
    }
    if (hint != null)
        Text(stringResource(hint), Modifier.padding(horizontal = 10.dp, vertical = 4.dp), color = Am.Caption, fontSize = 12.sp, lineHeight = 15.sp)
    val moves = definition.movesLayer
    if (!moves && !(definition.native && definition.category == "repeat") && state.scene.hasChildren(layer)) {
        val rail = LocalRail.current
        Row(Modifier.fillMaxWidth().height(if (rail) 46.dp else 38.dp).padding(horizontal = if (rail) 12.dp else 8.dp).alpha(if (enabled) 1f else 0.35f), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.apply_to_children), Modifier.weight(1f), color = Am.OnDark, fontSize = if (rail) 15.sp else 14.sp)
            PanelSwitch(instance.appliesToChildren) { on ->
                if (enabled && state.effectIndex == index) state.editSelected { it.withEffect(index) { node -> node.applyingToChildren(on) } }
            }
        }
    }
    if (definition.key == "facetrack" || definition.key == "objecttrack") FaceTrackRow(state, layer, instance, enabled, objects = definition.key == "objecttrack", effectIndex = index)
    if (definition.key == "stabilizer") StabilizerRow(state, layer, instance, enabled, effectIndex = index)
    if (definition.key == "spritecontroller") Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
        app.absentmotion.ui.home.AccentPill(stringResource(R.string.sprite_open_controller), Modifier.fillMaxWidth(), enabled) { state.playing = false; state.panel = app.absentmotion.editor.EditorPanel.SpriteController }
    }
    val mix = definition.mixesPieces(instance, layer.t)
    if (mix && !deskLayout) MixPiecesRow(state, layer, enabled)
    fun raw(param: EffectParam): String =
        instance.effectProperty(param.id)?.valueAt(layer.t) ?: param.missingDefault
    fun set(param: EffectParam, text: String, gesture: Boolean = false) {
        if (!state.effectIsCurrent(layer.id, index, instance["id"])) return
        select(param)
        state.setEffectValue(index, param, text, gesture)
    }
    if (definition.key == "splittone") HotColorWheel(state, layer, instance, definition, enabled, active, select, effectIndex = index)
    val visible = definition.params.filter { definition.shown(it, instance, layer.t) }
    val shown = visible.filter { p -> !p.header && (p.section == null || EffectSections.isOpen(definition.key, p.section)) }
    val cut = rowCut(scroll, "${layer.id}:$index:${definition.id}", shown.count { it.tall })
    CompositionLocalProvider(LocalRowCut provides cut) {
        val drawn = mutableSetOf<String>()
        visible.forEach { param ->
            val section = param.section
            if (section == null) {
                key(param.id) { EffectRow(state, layer, instance, definition, param, raw(param), enabled, active, select, ::set, effectIndex = index) }
                return@forEach
            }
            if (!drawn.add(section)) return@forEach
            val members = visible.filter { it.section == section }
            val toggle = members.firstOrNull { it.header }
            val open = EffectSections.isOpen(definition.key, section)
            key("section:$section") {
                SectionBar(toggle?.label ?: sectionTitle(section), open, toggle?.let { raw(it) == "true" }, enabled, { on -> toggle?.let { set(it, on.toString()) } }) {
                    EffectSections.toggle(definition.key, section)
                    if (open && active?.section == section) select(null)
                }
            }
            if (open) members.filterNot { it.header }.forEach { member ->
                key(member.id) { EffectRow(state, layer, instance, definition, member, raw(member), enabled, active, select, ::set, effectIndex = index) }
            }
        }
    }
    if (mix && deskLayout) MixPiecesRow(state, layer, enabled)
}

@Composable
private fun EffectRow(state: EditorState, layer: Layer, instance: XmlNode, definition: EffectDefinition, param: EffectParam, raw: String, enabled: Boolean,
                      active: EffectParam?, select: (EffectParam?) -> Unit, set: (EffectParam, String, Boolean) -> Unit, effectIndex: Int) {
    val keyed = instance.effectProperty(param.id)?.isKeyframed == true
    val rail = LocalRail.current
    when (param.kind) {
        "switch" -> Row(Modifier.fillMaxWidth().height(if (rail) 46.dp else 38.dp).padding(horizontal = if (rail) 12.dp else 8.dp).alpha(if (enabled) 1f else 0.35f), verticalAlignment = Alignment.CenterVertically) {
            Text(param.label, Modifier.weight(1f), color = Am.OnDark, fontSize = if (rail) 15.sp else 14.sp)
            val fits = definition.key == "collider2d" && param.id == "fit"
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            PanelSwitch(raw == "true") { on ->
                if (enabled && fits && on) { select(param); scope.launch { state.fitCollider(context, layer.id, effectIndex) } }
                else if (enabled) set(param, on.toString(), false)
            }
        }
        "wheel" -> EffectWheel(state, param, raw, enabled, active == param, keyed, { select(param) }) { text, gesture -> set(param, text, gesture) }
        "color" -> key(layer.id, effectIndex, param.id) { EffectColor(state, layer.id, effectIndex, definition.category == "key", param, raw, enabled, active == param, keyed, { select(param) }) { text, gesture -> set(param, text, gesture) } }
        "choice" -> if (definition.key == "textblips" && param.id == "voice") BlipVoice(state, param, raw, instance["src"] != null, enabled, effectIndex = effectIndex) { set(param, it, false) }
            else EffectChoice(param, raw, enabled, definition.key) { set(param, it, false) }
        "text" -> if (param.id == "audioSource") AudioSourceRow(state, param, raw, enabled) { set(param, it, false) }
            else if (definition.key == "textphysics" && param.id == "colliderLayer") TextPhysicsColliderRow(state, layer, param, raw, enabled) { set(param, it, false) }
            else if (param.palette) EffectPalette(param, raw, enabled, "${layer.id}:$effectIndex") { set(param, it, false) }
            else EffectText(param, raw, enabled, state::endGesture) { set(param, it, true) }
        else -> {
            val bounded = definition.bounded(param, (layer.endTime - layer.startTime) / 1000f) { p ->
                (instance.effectProperty(p.id)?.valueAt(layer.t) ?: p.missingDefault).finiteFloat() ?: 0f
            }
            val within = if (bounded === param) raw else formatFloats(floatArrayOf((raw.finiteFloat() ?: 0f).coerceIn(bounded.min, bounded.max)))
            EffectNumbers(state, bounded, within, enabled, active == param, { select(param) }, keyed) { text, gesture -> set(param, text, gesture) }
        }
    }
}

internal fun EditorState.effectIsCurrent(layerId: Long, index: Int, id: String?): Boolean =
    selectedId == layerId && effectIndex == index && selected?.effects?.getOrNull(index)?.get("id") == id

internal fun EditorState.setEffectValue(index: Int, param: EffectParam, text: String, gesture: Boolean) {
    editSelected(if (gesture) "effect-$index-${param.id}" else null) { current ->
        current.withEffect(index) { it.withEffectProperty(param.id, param.type, text, current.t, current.snap) }
    }
}

internal fun wheelText(hue: Float, amount: Float, bias: Float): String =
    formatFloats(floatArrayOf(((hue % 360f) + 360f) % 360f, amount.coerceIn(0f, 1f), bias.coerceIn(-1f, 1f)))

internal fun hotPairs(definition: EffectDefinition): List<Pair<EffectParam, EffectParam>> =
    listOf("shadowHue" to "shadowAmount", "highlightHue" to "highlightAmount").mapNotNull { (h, a) ->
        val hue = definition.params.find { it.id == h } ?: return@mapNotNull null
        definition.params.find { it.id == a }?.let { hue to it }
    }

internal fun EditorState.setHotWheel(index: Int, hp: EffectParam, ap: EffectParam, angle: Float, amount: Float, before: Float) {
    val turn = ((angle % 360f) + 360f) % 360f
    val hue = listOf(turn - 720f, turn - 360f, turn, turn + 360f).filter { it in hp.min..hp.max }.minByOrNull { abs(it - before) } ?: turn
    editSelected("effect-$index-${hp.id}") { current ->
        current.withEffect(index) {
            it.withEffectProperty(hp.id, hp.type, formatFloats(floatArrayOf(round(hue))), current.t, current.snap)
                .withEffectProperty(ap.id, ap.type, formatFloats(floatArrayOf(round(amount.coerceIn(ap.min, ap.max) * 100f) / 100f)), current.t, current.snap)
        }
    }
}

internal val EffectDefinition.movesLayer: Boolean get() = if (isAdded) addedMoves else key in MovesTheLayer

internal fun EffectDefinition.mixesPieces(instance: XmlNode, t: Float): Boolean =
    key in PieceEffects && (key != "particles" || instance.effectProperty("depth")?.valueAt(t) == "true")

private val MovesTheLayer = setOf("autoshake", "echo", "facetrack", "movealongpath", "objecttrack", "offset", "oscillate", "parenthelper", "pulseopacity", "pulsesize",
    "randomdisplace", "randomjitter", "rastertransform", "scaleassist", "shutterblur", "spin", "stabilizer", "stretchaxis", "swing", "textphysics", "timequant", "spritecontroller", "collider2d")

private val EffectParam.tall: Boolean get() = kind == "float" || kind == "angle" || kind == "point"

internal object EffectSections {
    private val open = globalState { androidx.compose.runtime.mutableStateMapOf<String, Boolean>() }

    fun isOpen(effect: String, section: String?): Boolean = section == null || open["$effect/$section"] == true

    fun toggle(effect: String, section: String) { open["$effect/$section"] = !isOpen(effect, section) }
}

internal val LocalRowCut = androidx.compose.runtime.compositionLocalOf { 0.dp }

private val MaxRowCut = 8.dp

@Composable
private fun rowCut(scroll: ScrollState?, owner: String, tall: Int): Dp {
    var cut by remember(owner) { mutableStateOf(0.dp) }
    if (scroll == null) return 0.dp
    val density = LocalDensity.current
    val viewport = scroll.viewportSize
    val rows by rememberUpdatedState(tall)
    LaunchedEffect(owner, viewport) {
        if (viewport <= 0) return@LaunchedEffect
        val applied = with(density) { (cut * rows).toPx() }
        val natural = snapshotFlow { scroll.maxValue }.first { it != Int.MAX_VALUE } + applied
        val each = if (rows > 0 && natural > 0f) with(density) { ceil(natural / rows).toDp() } else 0.dp
        cut = if (each <= MaxRowCut) each else 0.dp
    }
    return cut
}

@Composable
private fun sectionTitle(key: String): String = when (key) {
    "range" -> stringResource(R.string.effect_section_range)
    "transform" -> stringResource(R.string.effect_section_transform)
    "visual" -> stringResource(R.string.effect_section_visual)
    "easing" -> stringResource(R.string.effect_section_easing)
    "light" -> stringResource(R.string.effect_section_light)
    "texture" -> stringResource(R.string.effect_section_texture)
    "sidefront" -> stringResource(R.string.effect_section_side_front)
    "sidetop" -> stringResource(R.string.effect_section_side_top)
    "sideleft" -> stringResource(R.string.effect_section_side_left)
    "sideright" -> stringResource(R.string.effect_section_side_right)
    "sideback" -> stringResource(R.string.effect_section_side_back)
    "sidebottom" -> stringResource(R.string.effect_section_side_bottom)
    "roughness" -> stringResource(R.string.effect_section_roughness)
    "palette" -> stringResource(R.string.effect_section_palette)
    "back" -> stringResource(R.string.effect_section_back)
    "colorblend" -> stringResource(R.string.effect_section_colorblend)
    "randomization" -> stringResource(R.string.effect_section_randomization)
    "advanced" -> stringResource(R.string.shape_param_advanced)
    "emitter" -> stringResource(R.string.effect_section_emitter)
    "velocity" -> stringResource(R.string.effect_section_velocity)
    "physics" -> stringResource(R.string.effect_section_physics)
    "particle" -> stringResource(R.string.effect_section_particle)
    "shape" -> stringResource(R.string.effect_section_shape)
    "render" -> stringResource(R.string.effect_section_render)
    else -> key
}

@Composable
internal fun SectionBar(title: String, open: Boolean, on: Boolean?, enabled: Boolean, onSwitch: (Boolean) -> Unit, onToggle: () -> Unit) {
    val rail = LocalRail.current
    Column(Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.35f)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0x40000000)))
        Row(Modifier.fillMaxWidth().height(if (rail) 44.dp else 37.dp).background(Color(0x1F000000))
            .semantics { if (open) collapse { onToggle(); true } else expand { onToggle(); true } }
            .clickable(role = Role.Button, onClick = onToggle).padding(horizontal = if (rail) 12.dp else 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (open) EffectIcons.Expanded else EffectIcons.Expand, null, Modifier.size(if (rail) 20.dp else 18.dp), tint = Am.OnDark)
            Text(title, Modifier.weight(1f).padding(start = 8.dp), color = Am.OnDark, fontSize = if (rail) 15.sp else 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (on != null) PanelSwitch(on) { if (enabled) onSwitch(it) }
        }
    }
}

private val PieceEffects = setOf("scatter3d", "fracture3d", "particles", "particular")

@Composable
internal fun MixPiecesRow(state: EditorState, layer: Layer, enabled: Boolean = true) {
    if (state.inGroup) return
    val rail = LocalRail.current
    Row(Modifier.fillMaxWidth().height(if (rail) 46.dp else 38.dp).padding(horizontal = if (rail) 12.dp else 8.dp).alpha(if (enabled) 1f else 0.35f), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.mix_pieces), Modifier.weight(1f), color = Am.OnDark, fontSize = if (rail) 15.sp else 14.sp)
        PanelSwitch(state.scene.mixing(layer)) { on -> if (enabled) state.edit { it.withMixing(layer.id, on) } }
    }
}

@Composable
internal fun PropertyLabel(label: String, active: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val rail = LocalRail.current
    Box(modifier.clip(PanelShape).background(if (active) PanelDark else Am.FieldHi.copy(alpha = 0.3f)).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = if (rail) Alignment.CenterStart else Alignment.Center) {
        Text(label, Modifier.padding(horizontal = if (rail) 10.dp else 3.dp, vertical = 3.dp), color = if (active) Am.Accent else Am.OnDark,
            fontSize = if (rail) 14.sp else if (label.length <= 11) 12.sp else 10.sp,
            lineHeight = if (rail) 17.sp else 13.sp, textAlign = if (rail) TextAlign.Start else TextAlign.Center, maxLines = if (rail) 1 else 2,
            overflow = TextOverflow.Ellipsis, style = androidx.compose.ui.text.TextStyle(hyphens = androidx.compose.ui.text.style.Hyphens.Auto))
    }
}

internal fun Modifier.keyframeMark(keyed: Boolean?): Modifier = if (keyed == null) this else drawWithContent {
    drawContent()
    val r = 2.2.dp.toPx()
    val y = 2.5.dp.toPx() + r
    val color = if (keyed) Am.Accent else Am.Caption
    for (i in 0..1) {
        val x = 3.dp.toPx() + r + i * r * 1.35f
        drawPath(Path().apply { moveTo(x, y - r); lineTo(x + r, y); lineTo(x, y + r); lineTo(x - r, y); close() }, color)
    }
}

@Composable
internal fun EffectNumbers(state: EditorState, param: EffectParam, raw: String, enabled: Boolean, active: Boolean,
                          select: () -> Unit, keyframed: Boolean? = null, set: (String, Boolean) -> Unit) {
    val count = if (param.kind == "point") 2 else 1
    val parsed = raw.split(',').map { it.trim().finiteFloat() ?: 0f }
    fun stored(v: List<Float>) = v.joinToString(",")
    val values = List(count) { parsed.getOrElse(it) { 0f } }
    val defaults = param.default.split(',').map { it.trim().finiteFloat() }
    var component by remember(param.id, count) { mutableIntStateOf(0) }
    val latest by rememberUpdatedState(values)
    val percent = param.percent
    val factor = if (percent) 100f else 1f
    fun adjust(value: Float, gesture: Boolean) {
        val rounded = if (param.step > 0) round(value/param.step)*param.step else value
        val changed = latest.toMutableList().also { it[component] = rounded.coerceIn(param.min, param.max) }
        if (gesture && changed == latest) return
        set(stored(changed), gesture)
    }
    val decimals = param.step.toBigDecimal().stripTrailingZeros().scale().coerceAtLeast(0).let { if (percent) (it - 2).coerceAtLeast(0) else it }
    val unit = if (percent) "%" else if (param.kind == "angle") "\u00BA" else param.unit
    fun keypad(index: Int) {
        state.keypad = KeypadRequest(values.mapIndexed { i, v -> KeypadField(if (count == 1) param.label else listOf("X", "Y")[i], v * factor, unit, param.min * factor, param.max * factor) }, index) { next ->
            set(stored(next.map { v -> (v/factor).coerceIn(param.min, param.max) }), false)
        }
    }
    fun tap(index: Int) { component = index; select() }
    fun type(index: Int) { tap(index); keypad(index) }
    val scalarRuler = count == 1
    if (LocalRail.current) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp).alpha(if (enabled) 1f else 0.35f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(Modifier.fillMaxWidth().height(34.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PropertyLabel(param.label, active, enabled, Modifier.weight(1f).fillMaxHeight().keyframeMark(keyframed), select)
                if (scalarRuler) {
                    ValueBox(formatFixed(values[0] * factor, decimals) + unit, false, active, Modifier.widthIn(min = 68.dp).height(32.dp), 8f, enabled, { type(0) }) { type(0) }
                } else {
                    values.forEachIndexed { i, value ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(if (i == 0) "X" else "Y", color = if (i == component && active) Am.Accent else Am.Caption, fontSize = 12.sp)
                            ValueBox(formatFixed(value * factor, decimals), i == component, active && i == component, Modifier.widthIn(min = 58.dp).height(32.dp), 6f, enabled, { type(i) }) { type(i) }
                        }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(38.dp).clip(PanelShape).background(Color(0x22000000))) {
                val slider = param.slider
                if (scalarRuler && slider != null) {
                    key(param.id) {
                        EffectSlider(values[0], slider, defaults.getOrNull(0), enabled, select, { adjust(it, true) }, state::endGesture, Modifier.fillMaxSize())
                    }
                } else {
                    key(param.id, component) {
                        EffectRuler(values[if (scalarRuler) 0 else component], param.rulerStep, param.min, param.max, enabled,
                            select, { adjust(it, true) }, state::endGesture, Modifier.fillMaxSize(), defaults.getOrNull(if (scalarRuler) 0 else component), state.settings.vibration)
                    }
                }
            }
        }
        return
    }
    val label = Modifier.width(75.dp).height(45.dp).keyframeMark(keyframed)
    Row(Modifier.fillMaxWidth().height(57.dp - LocalRowCut.current)
        .then(if (scalarRuler) Modifier.padding(start = 3.dp) else Modifier.padding(3.dp))
        .alpha(if (enabled) 1f else 0.35f), verticalAlignment = Alignment.CenterVertically) {
        PropertyLabel(param.label, active, enabled, label, select)
        if (scalarRuler) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                val slider = param.slider
                key(param.id) {
                    if (slider != null) EffectSlider(values[0], slider, defaults.getOrNull(0), enabled, select, { adjust(it, true) }, state::endGesture,
                        Modifier.matchParentSize().padding(end = 60.dp))
                    else EffectRuler(values[0], param.rulerStep, param.min, param.max, enabled,
                        select, { adjust(it, true) }, state::endGesture,
                        Modifier.matchParentSize().padding(end = 60.dp, top = .5.dp, bottom = .5.dp), defaults.getOrNull(0), state.settings.vibration)
                }
                ValueBox(formatFixed(values[0] * factor, decimals) + unit, false, false,
                    Modifier.align(Alignment.CenterEnd).padding(end = 2.dp).width(56.dp).height(45.dp), 8f, enabled, { type(0) }) { type(0) }
            }
            return@Row
        }
        key(param.id, component) {
            EffectRuler(values[component], param.rulerStep, param.min, param.max, enabled,
                select, { adjust(it, true) }, state::endGesture, Modifier.weight(1f).fillMaxHeight(), defaults.getOrNull(component), state.settings.vibration)
        }
        Column(Modifier.padding(horizontal = 2.dp, vertical = 4.dp).fillMaxHeight(), Arrangement.spacedBy(2.dp)) {
            values.forEachIndexed { i, value ->
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (i == 0) "X:" else "Y:", Modifier.padding(end = 5.dp), color = Am.Caption, fontSize = deskSp(10f))
                    ValueBox(formatFixed(value * factor, decimals), i == component, active && i == component, Modifier.width(55.dp).fillMaxHeight(), 5.5f, enabled, { type(i) }) { type(i) }
                }
            }
        }
    }
}

@Composable
private fun EffectWheel(state: EditorState, param: EffectParam, raw: String, enabled: Boolean, active: Boolean, keyed: Boolean,
                         select: () -> Unit, set: (String, Boolean) -> Unit) {
    fun parts(text: String) = text.split(',').map { it.trim().finiteFloat() ?: 0f }.let { v -> List(3) { v.getOrElse(it) { 0f } } }
    val values = parts(raw)
    val defaults = parts(param.default)
    val latest by rememberUpdatedState(values)
    fun store(hue: Float, amount: Float, bias: Float, gesture: Boolean) = set(wheelText(hue, amount, bias), gesture)
    fun keypad(index: Int) {
        select()
        state.keypad = KeypadRequest(listOf(KeypadField(param.label, values[0], "\u00BA", 0f, 360f), KeypadField(param.label, values[1] * 100f, "%", 0f, 100f),
            KeypadField(param.label, values[2] * 100f, "%", -100f, 100f)), index) { next -> store(next[0], next[1] / 100f, next[2] / 100f, false) }
    }
    val disc = if (deskLayout) 88.dp else 96.dp
    val half = with(LocalDensity.current) { disc.toPx() } / 2f
    Row(Modifier.fillMaxWidth().height(disc + 8.dp).padding(3.dp).alpha(if (enabled) 1f else 0.35f), verticalAlignment = Alignment.CenterVertically) {
        PropertyLabel(param.label, active, enabled, Modifier.width(75.dp).height(45.dp).keyframeMark(keyed), select)
        Box(Modifier.padding(horizontal = 6.dp).size(disc)) {
            Canvas(Modifier.fillMaxSize().semantics { contentDescription = param.label }) {
                val centre = Offset(size.width / 2f, size.height / 2f)
                val radius = size.minDimension / 2f
                val hues = List(13) { Color(app.absentmotion.platform.Color.HSVToColor(floatArrayOf(it * 30f % 360f, 1f, 1f))) }
                drawCircle(androidx.compose.ui.graphics.Brush.sweepGradient(hues, centre), radius, centre)
                drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(Color.White, Color.White.copy(alpha = 0f)), centre, radius), radius, centre)
                drawCircle(Color(0x66000000), radius, centre, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                val angle = Math.toRadians(values[0].toDouble())
                val dot = centre + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (values[1].coerceIn(0f, 1f) * radius)
                drawCircle(Color.Black, 7.dp.toPx(), dot)
                drawCircle(if (active) Am.Accent else Color.White, 5.5.dp.toPx(), dot)
            }
            if (enabled) RelativeDiscDrag(
                Modifier.fillMaxSize(),
                radius = half,
                current = { latest[0] to latest[1] },
                onEnd = state::endGesture,
            ) { nextHue, nextAmount ->
                select()
                store(nextHue, nextAmount, latest[2], true)
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.SpaceEvenly) {
            EffectSlider(values[2], -1f to 1f, defaults[2], enabled, select, { store(latest[0], latest[1], it, true) }, state::endGesture,
                Modifier.fillMaxWidth().height(36.dp))
            Row(Modifier.fillMaxWidth().height(30.dp), Arrangement.spacedBy(3.dp)) {
                ValueBox(formatFixed(values[0], 0) + "\u00BA", false, active, Modifier.weight(1f).fillMaxHeight(), 5.5f, enabled, select) { keypad(0) }
                ValueBox(formatFixed(values[1] * 100f, 0) + "%", false, active, Modifier.weight(1f).fillMaxHeight(), 5.5f, enabled, select) { keypad(1) }
                ValueBox(formatFixed(values[2] * 100f, 0) + "%", false, active, Modifier.weight(1f).fillMaxHeight(), 5.5f, enabled, select) { keypad(2) }
            }
        }
    }
}

@Composable
private fun HotColorWheel(state: EditorState, layer: Layer, instance: XmlNode, definition: EffectDefinition, enabled: Boolean,
                          active: EffectParam?, select: (EffectParam?) -> Unit, effectIndex: Int = state.effectIndex) {
    val pairs = hotPairs(definition)
    if (pairs.size < 2) return
    val index = effectIndex
    fun value(p: EffectParam) = (instance.effectProperty(p.id)?.valueAt(layer.t) ?: p.missingDefault).finiteFloat() ?: 0f
    var picked by remember(layer.id, index) { mutableIntStateOf(0) }
    pairs.indexOfFirst { active == it.first || active == it.second }.takeIf { it >= 0 && it != picked }?.let { picked = it }
    val values = pairs.map { (h, a) -> value(h) to value(a) }
    val latest by rememberUpdatedState(values)
    val chosen by rememberUpdatedState(picked)
    fun store(angle: Float, amount: Float) {
        if (state.selectedId != layer.id || state.effectIndex != index || state.selected?.effects?.getOrNull(index)?.get("id") != instance["id"]) return
        val (hp, ap) = pairs[chosen]
        select(hp)
        state.setHotWheel(index, hp, ap, angle, amount, latest[chosen].first)
    }
    val names = listOf(stringResource(R.string.hot_color_shadows), stringResource(R.string.hot_color_highlights))
    val rail = LocalRail.current
    val disc = if (rail) 112.dp else 104.dp
    val half = with(LocalDensity.current) { disc.toPx() } / 2f
    Row(Modifier.fillMaxWidth().height(disc + 12.dp).padding(horizontal = if (rail) 10.dp else 3.dp, vertical = 6.dp).alpha(if (enabled) 1f else 0.35f),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(if (rail) 112.dp else 96.dp).fillMaxHeight(), Arrangement.spacedBy(4.dp)) {
            pairs.forEachIndexed { i, (hp, ap) ->
                val on = i == picked
                val keyed = instance.effectProperty(hp.id)?.isKeyframed == true || instance.effectProperty(ap.id)?.isKeyframed == true
                Row(Modifier.weight(1f).fillMaxWidth().keyframeMark(keyed).clip(PanelShape).background(if (on) PanelDark else Am.FieldHi.copy(alpha = 0.3f))
                    .clickable(enabled = enabled) { picked = i; select(hp) }.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(12.dp).clip(androidx.compose.foundation.shape.CircleShape)
                        .background(Color(app.absentmotion.platform.Color.HSVToColor(floatArrayOf(((values[i].first % 360f) + 360f) % 360f, values[i].second.coerceIn(0f, 1f), 1f)))))
                    Column(Modifier.padding(start = 6.dp)) {
                        Text(names[i], color = if (on) Am.Accent else Am.OnDark, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(formatFixed(values[i].first, 0) + "\u00BA  " + formatFixed(values[i].second * 100f, 0) + "%", color = Am.Caption, fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
            Box(Modifier.size(disc)) {
                val (hue, amount) = values[picked]
                Canvas(Modifier.fillMaxSize().semantics { contentDescription = names[picked] }) {
                    val centre = Offset(size.width / 2f, size.height / 2f)
                    val radius = size.minDimension / 2f
                    val hues = List(13) { Color(app.absentmotion.platform.Color.HSVToColor(floatArrayOf(it * 30f % 360f, 1f, 1f))) }
                    drawCircle(androidx.compose.ui.graphics.Brush.sweepGradient(hues, centre), radius, centre)
                    drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(Color.White, Color.White.copy(alpha = 0f)), centre, radius), radius, centre)
                    drawCircle(Color(0x66000000), radius, centre, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                    val angle = Math.toRadians(hue.toDouble())
                    val dot = centre + Offset(cos(angle).toFloat(), sin(angle).toFloat()) * (amount.coerceIn(0f, 1f) * radius)
                    drawLine(Color.Black, centre, dot, 1.5.dp.toPx())
                    drawCircle(Color.Black, 7.dp.toPx(), dot)
                    drawCircle(Am.Accent, 5.5.dp.toPx(), dot)
                }
                if (enabled) RelativeDiscDrag(
                    Modifier.fillMaxSize(),
                    radius = half,
                    current = { latest[chosen] },
                    onEnd = state::endGesture,
                ) { nextHue, nextAmount ->
                    store(nextHue, nextAmount)
                }
            }
        }
    }
}

@Composable
private fun EffectSlider(value: Float, range: Pair<Float, Float>, default: Float?, enabled: Boolean,
                         onStart: () -> Unit, onValue: (Float) -> Unit, onEnd: () -> Unit, modifier: Modifier) {
    val (low, high) = range
    val current by rememberUpdatedState(value)
    val start by rememberUpdatedState(onStart)
    val change by rememberUpdatedState(onValue)
    val end by rememberUpdatedState(onEnd)
    val inset = 12.dp
    Canvas(modifier
        .semantics {
            progressBarRangeInfo = ProgressBarRangeInfo(value.coerceIn(low, high), low..high)
            if (enabled) setProgress { v -> start(); change(v.coerceIn(low, high)); end(); true }
        }
        .then(if (enabled) app.absentmotion.platform.dragPastEdge(vertical = false) else Modifier)
        .pointerInput(enabled, low, high) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val from = current.coerceIn(low, high)
                val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { c, _ -> c.consume() } ?: return@awaitEachGesture
                val track = (size.width - 2 * inset.toPx()).coerceAtLeast(1f)
                fun at(x: Float) = (from + (x - down.position.x) / track * (high - low)).coerceIn(low, high)
                start()
                change(at(drag.position.x))
                horizontalDrag(drag.id) { c -> c.consume(); change(at(c.position.x)) }
                end()
            }
        }
        .pointerInput(enabled, default) {
            if (!enabled || default == null) return@pointerInput
            detectTapGestures(onDoubleTap = { start(); change(default.coerceIn(low, high)); end() })
        }
    ) {
        val left = inset.toPx()
        val width = (size.width - 2 * left).coerceAtLeast(1f)
        fun x(v: Float) = left + (v.coerceIn(low, high) - low) / (high - low) * width
        val y = size.height / 2f
        val line = if (enabled) Am.OnDarkDim else Am.Inactive
        drawLine(line, Offset(left, y), Offset(left + width, y), 2.dp.toPx(), StrokeCap.Round)
        drawLine(if (enabled) Am.Accent else Am.Inactive, Offset(x(0f), y), Offset(x(value), y), 3.dp.toPx(), StrokeCap.Round)
        if (default != null) {
            val d = x(default)
            for (side in listOf(-1f, 1f)) for (k in 0..1) {
                val from = y + side * (10.dp.toPx() + k * 4.dp.toPx())
                drawLine(line, Offset(d, from), Offset(d, from + side * 2.5.dp.toPx()), 1.dp.toPx())
            }
        }
        drawCircle(if (enabled) Am.OnDark else Am.Inactive, 8.dp.toPx(), Offset(x(value), y))
    }
}

@Composable
internal fun ValueBox(text: String, chosen: Boolean, lit: Boolean, modifier: Modifier, endPadding: Float, enabled: Boolean, onSelect: () -> Unit = {}, onType: () -> Unit) {
    Box(modifier.clip(PanelShape).background(if (lit) PanelDark else Color(0x33000000)).typeOnDoubleTap(enabled, onSelect = onSelect, onType = onType), contentAlignment = Alignment.CenterEnd) {
        Text(text, Modifier.padding(start = 2.dp, end = endPadding.dp), color = if (chosen) PanelGreen else Am.OnDark, fontSize = 14.sp, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun BlipVoice(state: EditorState, param: EffectParam, raw: String, picked: Boolean, enabled: Boolean, effectIndex: Int, set: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val index = effectIndex
    val layerId = state.selectedId
    val picker = rememberDocumentPicker { uri -> if (uri != null && layerId != null) scope.launch { state.pickBlipSound(context, uri, layerId, index) } }
    val custom = app.absentmotion.audio.TextBlips.CUSTOM
    EffectChoice(param, raw, enabled, "textblips") { next ->
        val chosen = next.finiteFloat()?.roundToInt() == custom
        if (!chosen) set(next) else if (picked && raw.finiteFloat()?.roundToInt() != custom) set(next) else picker.launch()
    }
}

@Composable
private fun AudioSourceRow(state: EditorState, param: EffectParam, raw: String, enabled: Boolean, set: (String) -> Unit) {
    val sounds = remember(state.scene) { state.scene.layers.filter { it.soundUri != null } }
    LayerPickRow(sounds, stringResource(R.string.effect_audio_all), param, raw, enabled, set)
}

@Composable
private fun TextPhysicsColliderRow(state: EditorState, layer: Layer, param: EffectParam, raw: String, enabled: Boolean, set: (String) -> Unit) {
    val candidates = remember(state.scene, layer.id) {
        state.scene.layers.filter { it.id != layer.id && !it.hidden && it.kind in setOf("shape", "drawing", "text", "embedScene") }
    }
    LayerPickRow(candidates, stringResource(R.string.text_physics_collider_none), param, raw, enabled, set)
}

@Composable
private fun LayerPickRow(candidates: List<Layer>, none: String, param: EffectParam, raw: String, enabled: Boolean, set: (String) -> Unit) {
    val chosenId = raw.toLongOrNull()
    val chosenLabel = candidates.firstOrNull { it.id == chosenId }?.shownName() ?: none
    var open by remember(param.id) { mutableStateOf(false) }
    val rail = LocalRail.current
    Row(Modifier.fillMaxWidth().height(if (rail) 46.dp else 38.dp).padding(start = if (rail) 12.dp else 8.dp, end = if (rail) 10.dp else 2.dp).alpha(if (enabled) 1f else 0.35f), verticalAlignment = Alignment.CenterVertically) {
        Text(param.label, Modifier.width(if (rail) 96.dp else 70.dp).padding(end = 4.dp), color = Am.OnDark, maxLines = 2, lineHeight = if (rail) 16.sp else 13.sp,
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(9.sp, if (rail) 14.sp else 12.sp, 0.5.sp))
        Spacer(Modifier.width(4.dp))
        Box(Modifier.weight(1f).height(if (rail) 34.dp else 30.dp)) {
            Row(Modifier.fillMaxSize().clip(PanelShape).background(Color(0x33000000)).clickable(enabled = enabled, role = Role.DropdownList) { open = true }
                .padding(start = 10.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(chosenLabel, Modifier.weight(1f), color = Am.Accent, fontSize = if (rail) 15.sp else 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
                Icon(app.absentmotion.ui.editor.ChromeIcons.ChevronDown, null, Modifier.padding(start = 4.dp).size(16.dp), tint = Am.Accent)
            }
            Presence(open) {
                MenuPopup(DropOrRise, { open = false }) {
                    Column(Modifier.heightIn(max = 360.dp).deskVerticalScroll()) {
                        MenuRow(none) { set(""); open = false }
                        candidates.forEach { target ->
                            MenuRow(target.shownName()) { set(target.id.toString()); open = false }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EffectChoice(param: EffectParam, raw: String, enabled: Boolean, effect: String, set: (String) -> Unit) {
    val chosen = (raw.finiteFloat() ?: 0f).roundToInt().coerceIn(param.options.indices)
    var open by remember(param.id) { mutableStateOf(false) }
    val context = LocalContext.current
    val pictures by produceState<List<ImageBitmap>?>(null, effect, param.id) {
        value = withContext(Dispatchers.IO) { choicePictures(context, effect, param.id, param.options.size) }
    }
    val sheet = pictures != null
    fun pick(i: Int) = set(formatFloats(floatArrayOf(i.toFloat())))
    val rail = LocalRail.current
    Row(Modifier.fillMaxWidth().height(if (rail) 46.dp else 38.dp).padding(start = if (rail) 12.dp else 8.dp, end = if (rail) 10.dp else 2.dp).alpha(if (enabled) 1f else 0.35f), verticalAlignment = Alignment.CenterVertically) {
        Text(param.label, Modifier.width(if (rail) 96.dp else 70.dp).padding(end = 4.dp), color = Am.OnDark, maxLines = 2, lineHeight = if (rail) 16.sp else 13.sp,
            autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(9.sp, if (rail) 14.sp else 12.sp, 0.5.sp))
        Spacer(Modifier.width(4.dp))
        if (param.options.size <= 3) Row(Modifier.weight(1f).height(if (rail) 34.dp else 30.dp).clip(PanelShape).selectableGroup(), Arrangement.spacedBy(1.dp)) {
            param.options.forEachIndexed { i, option ->
                val on = i == chosen
                Box(Modifier.weight(1f).fillMaxHeight().background(Am.FieldHi.copy(alpha = if (on) 0.75f else 0.3f))
                    .selectable(on, enabled, Role.RadioButton) { if (!on) pick(i) }.padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
                    Text(option.uppercase(androidx.compose.ui.platform.LocalConfiguration.current.locales[0]), color = if (on) Am.Accent else Am.OnDark, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                        maxLines = 1, softWrap = false, textAlign = TextAlign.Center,
                        autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(9.sp, if (rail) 14.sp else 13.sp, 0.5.sp))
                }
            }
        } else Box(Modifier.weight(1f).height(if (rail) 34.dp else 30.dp)) {
            Row(Modifier.fillMaxSize().clip(PanelShape).background(Color(0x33000000)).clickable(enabled = enabled, role = Role.DropdownList) { open = true }
                .padding(start = 10.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(param.options[chosen], Modifier.weight(1f), color = Am.Accent, fontSize = if (rail) 15.sp else 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End)
                Icon(app.absentmotion.ui.editor.ChromeIcons.ChevronDown, null, Modifier.padding(start = 4.dp).size(16.dp), tint = Am.Accent)
            }
            if (!sheet) Presence(open) {
                MenuPopup(DropOrRise, { open = false }) {
                    Column(Modifier.heightIn(max = 360.dp).deskVerticalScroll()) {
                        param.options.forEachIndexed { i, option -> MenuRow(option) { pick(i); open = false } }
                    }
                }
            }
        }
    }
    if (sheet && open) MotionSheet(param.label, { open = false }) {
        TileGrid(param.options.indices.toList()) { i, modifier ->
            val picture = pictures?.getOrNull(i)
            Tile(param.options[i], i == chosen, modifier, { pick(i) }, picture?.let { p -> { drawCropped(p) } })
        }
        Spacer(Modifier.height(12.dp))
    }
}

internal fun choicePictures(context: Context, effect: String, param: String, count: Int): List<ImageBitmap>? = runCatching {
    List(count) { i -> context.assets.open("effects/thumb/$effect.$param.$i.webp").use { BitmapFactory.decodeStream(it)!!.asImageBitmap() } }
}.getOrNull()

private fun DrawScope.drawCropped(image: ImageBitmap) {
    val scale = maxOf(size.width / image.width, size.height / image.height)
    val w = (size.width / scale).roundToInt().coerceIn(1, image.width)
    val h = (size.height / scale).roundToInt().coerceIn(1, image.height)
    drawImage(image, IntOffset((image.width - w) / 2, (image.height - h) / 2), IntSize(w, h),
        dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.None)
}

@Composable
private fun EffectText(param: EffectParam, raw: String, enabled: Boolean, end: () -> Unit, set: (String) -> Unit) {
    var focused by remember { mutableStateOf(false) }
    DisposableEffect(Unit) { onDispose { if (focused) end() } }
    Row(Modifier.fillMaxWidth().height(38.dp).padding(horizontal = 8.dp).alpha(if (enabled) 1f else 0.35f), verticalAlignment = Alignment.CenterVertically) {
        Text(param.label, Modifier.padding(end = 12.dp), color = Am.OnDark, fontSize = 14.sp)
        BasicTextField(raw, { if (enabled) set(it.replace('\n', ' ').take(200)) }, Modifier.weight(1f)
            .onFocusChanged { if (focused && !it.isFocused) end(); focused = it.isFocused }.clip(PanelShape).background(Color(0x33000000))
            .padding(horizontal = 10.dp, vertical = 6.dp), enabled = enabled, singleLine = true,
            textStyle = TextStyle(color = Am.OnDark, fontSize = 14.sp, textDirection = androidx.compose.ui.text.style.TextDirection.Content).withUiFont(), cursorBrush = SolidColor(Am.Accent))
    }
}

internal const val MaxPaletteBytes = 16 shl 20
internal const val MaxPalettePictureBytes = 64 shl 20
private const val MaxPalettePixels = 2_000_000
private const val MaxSwatchRows = 12

@Composable
private fun EffectPalette(param: EffectParam, raw: String, enabled: Boolean, target: String, set: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = remember(raw) { Palettes.read(raw) }
    val preset = remember(raw) { Palettes.presetOf(raw) }
    var menu by remember(param.id) { mutableStateOf(false) }
    var asked by rememberSaveable(param.id) { mutableStateOf<String?>(null) }
    val current by rememberUpdatedState(target)
    val unreadable = stringResource(R.string.effect_palette_unreadable)
    val picker = rememberDocumentPicker { uri ->
        val from = asked
        asked = null
        if (uri != null) scope.launch {
            val picked = withContext(Dispatchers.IO) { readPalette(context, uri) }
            if (from != current) return@launch
            if (picked == null) Toast.makeText(context, unreadable, Toast.LENGTH_LONG).show()
            else set(Palettes.format(picked))
        }
    }
    Column(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 4.dp).alpha(if (enabled) 1f else 0.35f)) {
        Row(Modifier.fillMaxWidth().height(38.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(param.label, color = Am.OnDark, fontSize = 14.sp, maxLines = 1)
            Text(preset?.name ?: pluralStringResource(R.plurals.effect_palette_colors, colors.size, colors.size.toString()), Modifier.weight(1f).padding(horizontal = 8.dp),
                color = Am.OnDarkDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            PaletteButton(stringResource(R.string.effect_palette_import), enabled) { asked = target; picker.launch() }
            Spacer(Modifier.width(4.dp))
            Box {
                PaletteButton(stringResource(R.string.effect_palette_presets), enabled) { menu = true }
                Presence(menu) {
                    MenuPopup(DropOrRise, { menu = false }) {
                        Column(Modifier.heightIn(max = 320.dp).deskVerticalScroll()) {
                            Palettes.presets.forEach { p -> PalettePresetRow(p, p == preset) { set(Palettes.format(p.colors)); menu = false } }
                        }
                    }
                }
            }
        }
        PaletteSwatches(colors, Modifier.fillMaxWidth().height(36.dp))
    }
}

@Composable
private fun FaceTrackRow(state: EditorState, layer: Layer, instance: XmlNode, enabled: Boolean, objects: Boolean, effectIndex: Int) {
    val index = effectIndex
    val scene = state.scene
    val face = remember(layer.node, instance, scene.fps) { scene.faceState(layer, instance) }
    Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 8.dp).alpha(if (enabled) 1f else 0.35f), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(when (face) {
            FaceState.NotVideo -> if (objects) R.string.object_tracking_video_only else R.string.face_tracking_video_only
            FaceState.NoFace -> if (objects) R.string.object_tracking_none else R.string.face_tracking_none
            FaceState.Partial -> R.string.face_tracking_partial
            FaceState.Ready -> if (objects) R.string.object_tracking_ready else R.string.face_tracking_ready
        }), Modifier.weight(1f).padding(end = 8.dp), color = Am.Caption, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 2)
        PaletteButton(stringResource(if (face == FaceState.Partial) R.string.face_tracking_again else if (objects) R.string.object_tracking_pick else R.string.face_tracking_pick), enabled && face != FaceState.NotVideo) {
            state.pickFace(index, again = face == FaceState.Partial)
        }
    }
}

internal class StabilizerRun(private val state: EditorState, private val scope: kotlinx.coroutines.CoroutineScope, private val context: Context, private val failed: String, private val cancelled: String) {
    var job by mutableStateOf<kotlinx.coroutines.Job?>(null)
    var progress by mutableFloatStateOf(0f)
    var note by mutableStateOf<String?>(null)

    fun cancel() { job?.cancel() }

    fun analyze(layer: Layer, index: Int, instance: XmlNode) {
        if (job != null) return
        val document = state.scene
        val uri = layer.mediaFill?.uri
        val target = instance
        val targetPath = target.child("stabpath")
        val stabCount = layer.effects.count { it["id"] == app.absentmotion.editor.STABILIZER_EFFECT }
        val stabBefore = layer.effects.take(index).count { it["id"] == app.absentmotion.editor.STABILIZER_EFFECT }
        progress = 0f
        note = null
        job = scope.launch {
            try {
                val source = document.analyzeShake(context, layer.id) { withContext(Dispatchers.Main) { progress = it } }
                if (source == null) note = failed
                else state.edit { s ->
                    val currentLayer = s.layer(layer.id) ?: return@edit s
                    val currentEffect = currentLayer.effects.getOrNull(index)
                    val same = currentLayer.mediaFill?.uri == uri && currentEffect != null && (
                        currentEffect === target || (
                            currentEffect["id"] == app.absentmotion.editor.STABILIZER_EFFECT &&
                            currentEffect.child("stabpath") == targetPath &&
                            currentLayer.effects.count { it["id"] == app.absentmotion.editor.STABILIZER_EFFECT } == stabCount &&
                            currentLayer.effects.take(index).count { it["id"] == app.absentmotion.editor.STABILIZER_EFFECT } == stabBefore
                        )
                    )
                    if (!same) s else s.withStabSource(layer.id, index, source)
                }
            } catch (_: kotlinx.coroutines.CancellationException) {
                note = cancelled
            } catch (e: Exception) {
                note = app.absentmotion.i18n.failureText(failed, e)
            } finally {
                job = null
            }
        }
    }
}

@Composable
private fun StabilizerRow(state: EditorState, layer: Layer, instance: XmlNode, enabled: Boolean, effectIndex: Int) {
    val index = effectIndex
    val scene = state.scene
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val status = remember(layer.node, instance, scene.fps) { scene.stabState(layer, instance) }
    val failed = stringResource(R.string.track_motion_failed)
    val cancelled = stringResource(R.string.stabilizer_cancelled)
    val run = remember(layer.id, effectIndex) { StabilizerRun(state, scope, context, failed, cancelled) }
    DisposableEffect(layer.id, effectIndex) { onDispose { run.cancel() } }
    val wanted = stabLevel(instance) > 0 && (status == StabState.None || status == StabState.Partial)
    LaunchedEffect(layer.id, wanted) { if (wanted && enabled) run.analyze(layer, index, instance) }
    Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 8.dp).alpha(if (enabled) 1f else 0.35f), verticalAlignment = Alignment.CenterVertically) {
        if (run.job != null) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(stringResource(R.string.stabilizer_analyzing, (run.progress * 100).toInt().toString()), color = Am.Caption, fontSize = 12.sp, maxLines = 1)
                androidx.compose.material3.LinearProgressIndicator(progress = { run.progress }, Modifier.fillMaxWidth().padding(top = 6.dp), color = Am.Accent)
            }
            PaletteButton(stringResource(R.string.cancel), true) { run.cancel() }
        } else {
            Text(run.note ?: stringResource(when (status) {
                StabState.NotVideo -> R.string.stabilizer_video_only
                StabState.None -> R.string.stabilizer_none
                StabState.Partial -> R.string.stabilizer_partial
                StabState.Ready -> R.string.stabilizer_ready
            }), Modifier.weight(1f).padding(end = 8.dp), color = Am.Caption, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 2)
            PaletteButton(stringResource(R.string.stabilizer_analyze), enabled && status != StabState.NotVideo) { run.analyze(layer, index, instance) }
        }
    }
}

@Composable
private fun PaletteButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Text(text, Modifier.clip(PanelShape).background(Color(0x33000000)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
        color = Am.OnDark, fontSize = 13.sp, maxLines = 1)
}

@Composable
private fun PalettePresetRow(preset: PalettePreset, chosen: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().height(40.dp).clickable(onClick = onClick).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(preset.name, Modifier.weight(1f), color = if (chosen) Am.Accent else Am.OnDark, fontSize = 15.sp, maxLines = 1)
        PaletteStrip(preset.colors, Modifier.width(88.dp).height(14.dp).clip(PanelShape))
    }
}

@Composable
internal fun PaletteStrip(colors: List<Int>, modifier: Modifier) {
    Canvas(modifier) {
        colors.forEachIndexed { i, rgb ->
            val left = (size.width * i / colors.size).roundToInt()
            val right = (size.width * (i + 1) / colors.size).roundToInt()
            if (right > left) drawRect(Color(rgb or (0xFF shl 24)), Offset(left.toFloat(), 0f), Size((right - left).toFloat(), size.height))
        }
    }
}

internal fun swatchRows(count: Int, width: Float, height: Float): Int {
    var rows = 2
    while (rows < MaxSwatchRows && floor(width * rows / height).toInt() * rows < count) rows++
    return rows
}

@Composable
private fun PaletteSwatches(colors: List<Int>, modifier: Modifier) {
    Canvas(modifier.clip(PanelShape).background(Color(0x33000000)).padding(4.dp)) {
        val rows = swatchRows(colors.size, size.width, size.height)
        val cell = size.height / rows
        val columns = floor(size.width / cell).toInt().coerceAtLeast(1)
        val top = (rows - minOf(rows, (colors.size + columns - 1) / columns)) * cell / 2
        colors.take(columns * rows).forEachIndexed { i, rgb ->
            val left = (i % columns * cell).roundToInt()
            val up = (top + i / columns * cell).roundToInt()
            val right = ((i % columns + 1) * cell).roundToInt()
            val down = (top + (i / columns + 1) * cell).roundToInt()
            drawRect(Color(rgb or (0xFF shl 24)), Offset(left.toFloat(), up.toFloat()), Size((right - left).toFloat(), (down - up).toFloat()))
        }
    }
}

internal fun paletteSource(context: Context, uri: Uri, limit: Int = MaxPaletteBytes): Pair<String, ByteArray>? = runCatching {
    val resolver = context.contentResolver
    val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        ?: uri.lastPathSegment.orEmpty()
    resolver.openInputStream(uri)?.use { it.readAtMost(limit + 1) }?.takeIf { it.size <= limit }?.let { name to it }
}.getOrNull()

internal fun readPalette(context: Context, uri: Uri): List<Int>? = runCatching {
    paletteSource(context, uri)?.let { (name, bytes) -> Palettes.fromFile(name, bytes) ?: pictureColors(bytes) }
}.getOrNull()

internal fun pictureColors(bytes: ByteArray, limit: Int = Palettes.MAX_PICTURE_COLORS, reduced: Int = limit): List<Int>? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth.toLong() / sample * (bounds.outHeight / sample) > MaxPalettePixels) sample *= 2
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val (width, height) = bitmap.width to bitmap.height
    val pixels = IntArray(width * height)
    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
    bitmap.recycle()
    return (Palettes.fromStrip(pixels, width, height) ?: Palettes.fromPixels(pixels, limit, reduced)).takeIf { it.isNotEmpty() }
}

@Composable
private fun EffectColor(state: EditorState, layerId: Long, effectIndex: Int, keying: Boolean, param: EffectParam, raw: String, enabled: Boolean, active: Boolean, keyed: Boolean, select: () -> Unit, set: (String, Boolean) -> Unit) {
    val color = parseColor(raw) ?: 0xFFFFFFFF.toInt()
    var expanded by remember(param.id) { mutableStateOf(false) }
    var library by remember(param.id) { mutableStateOf(false) }
    val latestColor by rememberUpdatedState(color)
    val latestSet by rememberUpdatedState(set)
    val apply = remember { { rgb: Int -> latestSet(formatColor((latestColor and 0xFF000000.toInt()) or (rgb and 0xFFFFFF)), true) } }
    val picking = state.eyedropper === apply
    val stopPicking = { if (state.eyedropper === apply) state.eyedropper = null }
    DisposableEffect(state) { onDispose(stopPicking) }
    if (picking && (!active || state.playing)) LaunchedEffect(Unit) { stopPicking(); state.endGesture() }
    val catalog by state.engine.effects.collectAsState()
    val unaffected = remember(layerId, effectIndex, keying, catalog) { { scene: Scene -> scene.pickingFrom(layerId, effectIndex) { id -> keying && catalog.find(id)?.category == "key" } } }
    if (picking) DisposableEffect(unaffected) {
        state.previewChange = unaffected
        onDispose { if (state.previewChange === unaffected) state.previewChange = null }
    }
    if (library) PaletteSheet(color) { library = false }
    val picker = stringResource(R.string.a11y_full_color_picker)
    val eyedropper = stringResource(R.string.a11y_eyedropper)
    val rail = LocalRail.current
    Column {
        Row(Modifier.fillMaxWidth().height(if (rail) 46.dp else 38.dp).padding(horizontal = if (rail) 10.dp else 3.dp, vertical = 3.dp).alpha(if (enabled) 1f else 0.35f), verticalAlignment = Alignment.CenterVertically) {
            PropertyLabel(param.label, active, enabled, Modifier.width(if (rail) 96.dp else 75.dp).fillMaxHeight().keyframeMark(keyed), select)
            Box(Modifier.weight(1f).fillMaxHeight().padding(5.dp).clip(PanelShape).background(Color(color))
                .semantics { contentDescription = picker }.clickable(enabled = enabled, role = Role.Button) {
                    select()
                    stopPicking()
                    expanded = false
                    state.fullColor = FullColor(color, unaffected) { c, drag -> latestSet(formatColor(c), drag) }
                })
            Box(Modifier.size(if (rail) 36.dp else 32.dp).clickable(enabled = enabled, role = Role.Button) { select(); expanded = !expanded }, Alignment.Center) {
                Icon(PanelIcons.Palette, stringResource(R.string.palettes), Modifier.size(if (rail) 22.dp else 20.dp), tint = Am.OnDark)
            }
            var typing by remember(param.id) { mutableStateOf(false) }
            val keys = app.absentmotion.ui.adaptive.DeskLayout.keys
            val hexWidth = Modifier.width(if (rail) 88.dp else 82.dp)
            val hexSize = if (rail) 12.sp else deskSp(10f)
            if (typing) HexField(raw.uppercase(), color, androidx.compose.ui.text.TextStyle(color = Am.OnDark, fontSize = hexSize), hexWidth, { set(formatColor(it), false) }) { typing = false }
            else Text(raw.uppercase(), hexWidth.typeOnDoubleTap(enabled, onSelect = select) {
                select()
                if (keys) typing = true else state.keypad = KeypadRequest(listOf("R", "G", "B", "A").mapIndexed { i, label -> KeypadField(label, ((color ushr intArrayOf(16,8,0,24)[i]) and 255).toFloat(), "", 0f, 255f) }, 0) { next ->
                    var out = 0
                    next.forEachIndexed { i, value -> out = out or (value.roundToInt().coerceIn(0,255) shl intArrayOf(16,8,0,24)[i]) }
                    set(formatColor(out), false)
                }
            }, color = Am.OnDark, fontSize = hexSize, textAlign = TextAlign.Center)
        }
        val rose = remember(param.id) { mutableStateOf(false) }
        val side = remember(rose) { app.absentmotion.ui.editor.DropOrRiseSide(rose) }
        Presence(expanded) { MenuPopup(side, { expanded = false }) {
            val swatches = listOf(0xFF4444,0xF4B446,0xFAE965,0x1ED91E,0x17E1E1,0x3D4CF5,0xDD44DD,0xFFFFFF,0xBEBEBE,0x888888,0x444444,0x000000,0x5EB7D9,0x98C99C)
            @Composable fun Swatches(colours: List<Int>) = colours.chunked(7).forEach { row -> Row(Modifier.fillMaxWidth().height(32.dp).padding(3.dp), Arrangement.spacedBy(2.dp)) {
                row.forEach { rgb -> Box(Modifier.width(30.dp).fillMaxHeight().background(Color(rgb or 0xFF000000.toInt())).clickable(enabled = enabled) { stopPicking(); set(formatColor(rgb or 0xFF000000.toInt()), false); expanded = false }) }
            } }
            val palettes = rememberPaletteLibrary()
            val chip = @Composable { PaletteChip(palettes.chosen, Am.OnDark, Modifier.fillMaxWidth().height(36.dp).padding(3.dp)) { expanded = false; library = true } }
            val own = @Composable { Column(Modifier.heightIn(max = 160.dp).deskVerticalScroll()) { Swatches(palettes.swatches(state.settings.savedColours)) } }
            MenuRow(eyedropper, icon = PanelIcons.Eyedropper, trailing = PanelIcons.Check.takeIf { picking }) {
                expanded = false
                if (picking) { stopPicking(); state.endGesture() } else state.eyedropper = apply
            }
            if (rose.value) { own(); chip(); Swatches(swatches) } else { Swatches(swatches); chip(); own() }
        } }
    }
}

internal fun Scene.pickingFrom(layerId: Long, effectIndex: Int, hideBefore: (String) -> Boolean): Scene = update(layerId) { l ->
    l.effects.indices.filter { it >= effectIndex || hideBefore(l.effects[it]["id"] ?: "") }.fold(l) { acc, i -> acc.withEffect(i) { it.with("hidden", "true") } }
}
