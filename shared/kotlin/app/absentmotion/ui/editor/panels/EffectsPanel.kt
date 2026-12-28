package app.absentmotion.ui.editor.panels

import app.absentmotion.editor.openEasing
import app.absentmotion.ui.AppDialog
import app.absentmotion.ui.editor.deskVerticalScroll
import app.absentmotion.ui.adaptive.deskLayout
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.collectAsState
import app.absentmotion.ui.editor.DeskTip
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import app.absentmotion.ui.editor.DeskDrop
import app.absentmotion.platform.PlatformFeatures
import app.absentmotion.ui.editor.effects.Thumbnail
import app.absentmotion.ui.tutorial.tutorialGuard
import app.absentmotion.ui.tutorial.tutorialTarget

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.editor.*
import app.absentmotion.effects.AddedEffectPrefix
import app.absentmotion.effects.EffectDefinition
import app.absentmotion.effects.EffectParam
import app.absentmotion.effects.PresetFavouriteStore
import app.absentmotion.platform.LocalContext
import app.absentmotion.ui.editor.FavouriteStar
import app.absentmotion.model.*
import app.absentmotion.ui.editor.AboveLeft
import app.absentmotion.ui.editor.ChromeIcons
import app.absentmotion.ui.editor.DimAlpha
import app.absentmotion.ui.editor.DropOrRise
import app.absentmotion.ui.editor.LocalRail
import app.absentmotion.ui.editor.MenuPopup
import app.absentmotion.ui.editor.MenuRow
import app.absentmotion.ui.editor.PanelHeight
import app.absentmotion.ui.editor.PanelIcons
import app.absentmotion.ui.editor.RecordingKeyframeButton
import app.absentmotion.ui.editor.Reorder
import app.absentmotion.ui.editor.rememberReorder
import app.absentmotion.ui.export.ExportIcons
import app.absentmotion.ui.home.HelpScreen
import app.absentmotion.ui.editor.reorderGrip
import app.absentmotion.ui.editor.reorderLift
import app.absentmotion.ui.editor.reorderSlot
import app.absentmotion.ai.aiMarks
import app.absentmotion.ui.editor.effects.AiMarkRow
import app.absentmotion.ui.editor.effects.AiMarkRowGap
import app.absentmotion.ui.editor.effects.AiMarkRowHeight
import app.absentmotion.ui.editor.effects.EffectIcons
import app.absentmotion.ui.editor.effects.AddedEffectBadge
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Presence
import androidx.compose.ui.res.stringResource
import app.absentmotion.R
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import app.absentmotion.ui.editor.effects.EffectSwipe
import app.absentmotion.ui.editor.effects.effectSwipe
import app.absentmotion.ui.editor.rememberHaptic
import app.absentmotion.ui.theme.Motion
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import app.absentmotion.ui.HoldName
import app.absentmotion.ui.home.DialogPill

@Composable
internal fun EffectsPanel(state: EditorState, modifier: Modifier) {
    val layer = state.selected ?: return
    val catalog by state.engine.effects.collectAsState()
    val index = state.effectIndex
    val instance = layer.effects.getOrNull(index)
    val definition = instance?.let { catalog.find(it["id"] ?: "") }
    LaunchedEffect(instance == null) { if (instance == null && index >= 0) state.effectIndex = -1 }
    var active by remember(layer.id, index, definition?.id) { mutableStateOf(if (definition != null) definition.firstEditable(instance, layer.t) else null) }
    LaunchedEffect(definition) { active = definition?.params?.firstOrNull { it.id == active?.id } }
    var menu by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    var pin by remember(layer.id, index) { mutableStateOf<String?>(null) }
    var adding by remember(layer.id, index) { mutableStateOf(false) }
    var pinField by remember(layer.id, index) { mutableStateOf("position") }
    val mode = effectMode(instance, definition)
    val usable = mode.usable
    val puppet = mode.puppet
    val rigged = mode.rigged
    val joint = pin?.toIntOrNull()
    val pathText = mode.pathText
    val target = effectKeyTarget(layer, index, instance, definition, mode, active, pin, pinField)
    val point = active?.takeIf { it.kind == "point" && usable && !pathText }
    val adjust = remember(layer.id, index, point?.id, point?.label) { pointAdjustOf(state, index, definition, active, mode) }
    val full = rememberPinsFull()
    fun chooseJoint(to: Int?) { pin = to?.toString(); pinField = "position"; if (to != null) active = null }
    val points = when {
        puppet && instance != null -> puppetPoints(state, layer, index, instance, pin, adding, { pin = it; pinField = "position"; if (it != null) active = null }, full)
        rigged && instance != null -> bonesPoints(state, layer, index, instance, joint, adding, ::chooseJoint, full)
        pathText && instance != null && definition != null -> textPathPoints(state, layer, index, instance, definition, active) { active = it; pin = null }
        else -> null
    }
    SideEffect { state.keyTarget = target; state.pointAdjust = adjust; state.layerPoints = points }
    DisposableEffect(Unit) { onDispose { state.pointAdjust = null; state.layerPoints = null } }
    if (state.easingOpen && !LocalRail.current) { EasingPanel(state, modifier); return }
    if (choosing) {
        CopyEffectsDialog(layer.effects.map { catalog.find(it["id"] ?: "")?.name ?: it["id"]?.substringAfterLast('.') ?: "" }, { choosing = false }) { ticked ->
            EffectClipboard.copy(layer.effects, ticked)
            choosing = false
        }
    }
    val listScroll = remember(layer.id) { ScrollState(0) }
    val listDensity = LocalDensity.current
    val rail = LocalRail.current
    LaunchedEffect(layer.id, index) {
        if (index < 0) return@LaunchedEffect
        val top = (if (rail) 8.dp + 56.dp * index else 6.5.dp + 43.5.dp * index) + (AiMarkRowHeight + AiMarkRowGap) * layer.aiMarks.size
        val at = with(listDensity) { top.roundToPx() }
        if (at < listScroll.value) listScroll.scrollTo(at)
    }
    if (LocalRail.current) {
        val marks = layer.aiMarks
        val effects = layer.effects
        val reorder = rememberReorder(state, listScroll, top = 8.dp + (AiMarkRowHeight + AiMarkRowGap) * marks.size, pitch = 56.dp)
        Column(modifier.background(Am.Panel).deskVerticalScroll(listScroll)) {
            for (mark in marks) AiMarkRow(state, mark)
            key(reorder.generation) {
                effects.forEachIndexed { i, effect ->
                    val expanded = i == index
                    val itemDef = if (expanded) definition else catalog.find(effect["id"] ?: "")
                    EffectAccordionItem(state, reorder, i, effects.size, effect, itemDef, expanded, rail = true, move = { from, to -> state.reorderEffect(layer.id, effects.size, from, to) }) {
                        if (expanded && rigged) BonesSection(state, layer, i, effect, joint, pinField, { pinField = it; active = null }, adding, ::chooseJoint) { adding = it }
                        if (itemDef != null) EffectSettings(state, layer, effect, itemDef, if (expanded) active else null, { active = it; pin = null }, scroll = null, effectIndex = i)
                        else Text(effect["id"] ?: "", Modifier.padding(12.dp).dimmed(), color = Am.OnDark, fontSize = 14.sp)
                        if (expanded && puppet) PuppetSection(state, layer, i, effect, pin, pinField, { pinField = it }, adding, { pin = it; pinField = "position"; if (it != null) active = null }) { adding = it }
                        if (expanded && pathText) TextPathHint(state, layer, effect)
                    }
                }
            }
            Box(Modifier.padding(horizontal = 10.dp, vertical = 10.dp).fillMaxWidth().height(46.dp).clip(RoundedCornerShape(8.dp)).background(Am.Button)
                .tutorialTarget("effect_add".takeIf { deskLayout && instance == null }).tutorialGuard().clickable { state.playing = false; state.effectBrowserOpen = true }, contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(EffectIcons.Add, null, Modifier.size(20.dp), tint = Am.OnDark)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.add_effect), color = Am.OnDark, fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
                }
            }
        }
        return
    }
    Row(modifier.background(Am.Panel)) {
        Column(Modifier.width(168.px).heightIn(max = PanelHeight).fillMaxHeight()) {
            EffectFrameButton(PanelIcons.Back, stringResource(R.string.topbar_back), Modifier.weight(1f).tutorialTarget("back".takeIf { deskLayout })) { state.stepBack() }
            val onKeyframe = target != null && layer.onKeyframe(target.ref)
            RecordingKeyframeButton(state, Modifier.weight(1f).fillMaxWidth(), target != null, { state.toggleKeyframe() }) {
                val description = stringResource(if (onKeyframe) R.string.a11y_remove_keyframe else R.string.a11y_add_keyframe)
                Icon(if (onKeyframe) PanelIcons.KeyframeRemove else PanelIcons.Keyframe, description, Modifier.size(24.dp), tint = Am.OnDark)
                HoldName(description)
            }
            EffectFrameButton(PanelIcons.Easing, stringResource(R.string.a11y_easing), Modifier.weight(1f), target != null) { if (target != null) state.openEasing(layer, target.ref) else state.hintEasing(0) }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                EffectFrameButton(PanelIcons.More, stringResource(R.string.effects_more), Modifier.fillMaxSize(), instance == null) { menu = true }
                Presence(menu) {
                    MenuPopup(AboveLeft, { menu = false }, TransformOrigin(0f, 1f)) {
                        MenuRow(stringResource(R.string.effects_remove_all), enabled = layer.effects.isNotEmpty()) {
                            state.effectIndex = -1
                            state.editSelected { it.withoutEffects() }
                            menu = false
                        }
                        MenuRow(stringResource(R.string.effects_copy_effects), enabled = layer.effects.isNotEmpty(), divider = true) { choosing = true; menu = false }
                        MenuRow(stringResource(if (EffectClipboard.effects.size == 1) R.string.effects_paste_effect else R.string.effects_paste_effects), enabled = EffectClipboard.effects.isNotEmpty(), divider = true) {
                            state.pasteEffectsOnChosen()
                            menu = false
                        }
                    }
                }
            }
        }
        val marks = layer.aiMarks
        val reorder = rememberReorder(state, listScroll, top = 6.5.dp + (AiMarkRowHeight + AiMarkRowGap) * marks.size)
        val id = layer.id
        val effects = layer.effects
        Column(Modifier.weight(1f).fillMaxHeight().deskVerticalScroll(listScroll)) {
            for (mark in marks) AiMarkRow(state, mark)
            key(reorder.generation) {
                effects.forEachIndexed { i, effect ->
                    val expanded = i == index
                    val itemDef = if (expanded) definition else catalog.find(effect["id"] ?: "")
                    EffectAccordionItem(state, reorder, i, effects.size, effect, itemDef, expanded, rail = false, move = { from, to -> state.reorderEffect(id, effects.size, from, to) }) {
                        if (expanded && rigged) BonesSection(state, layer, i, effect, joint, pinField, { pinField = it; active = null }, adding, ::chooseJoint) { adding = it }
                        if (itemDef != null) EffectSettings(state, layer, effect, itemDef, if (expanded) active else null, { active = it; pin = null }, scroll = null, effectIndex = i)
                        else Text(effect["id"] ?: "", Modifier.padding(12.dp).dimmed(), color = Am.OnDark, fontSize = 12.sp)
                        if (expanded && puppet) PuppetSection(state, layer, i, effect, pin, pinField, { pinField = it }, adding, { pin = it; pinField = "position"; if (it != null) active = null }) { adding = it }
                        if (expanded && pathText) TextPathHint(state, layer, effect)
                    }
                }
            }
            Box(Modifier.padding(6.5.dp).fillMaxWidth().height(37.dp).clip(RowShape).background(Am.Button)
                .tutorialTarget("effect_add".takeIf { deskLayout && instance == null }).tutorialGuard().clickable { state.playing = false; state.effectBrowserOpen = true }, contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(EffectIcons.Add, null, Modifier.size(18.dp), tint = Am.OnDark)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.add_effect), color = Am.OnDark, fontSize = 14.sp)
                }
            }
        }
    }
}

private val RowShape = RoundedCornerShape(5.dp)

internal fun EffectDefinition.firstEditable(instance: XmlNode, t: Float): EffectParam? {
    val open = params.filter { it.kind != "text" && shown(it, instance, t) && EffectSections.isOpen(key, it.section) }
    return open.firstOrNull { instance.effectProperty(it.id)?.isKeyframed == true }
        ?: open.firstOrNull { it.kind != "color" && it.kind != "switch" && it.kind != "choice" }
}

internal class EffectMode(val usable: Boolean, val puppet: Boolean, val rigged: Boolean, val pathText: Boolean)

internal fun effectMode(instance: XmlNode?, definition: EffectDefinition?): EffectMode {
    if (instance == null || definition == null || !definition.available) return EffectMode(false, false, false, false)
    val live = instance["hidden"] != "true"
    return EffectMode(true, definition.id == PUPPET_ID && live, definition.id == BONES_ID && live, definition.id == TEXT_PATH_ID)
}

internal fun effectKeyTarget(layer: Layer, index: Int, instance: XmlNode?, definition: EffectDefinition?, mode: EffectMode, active: EffectParam?, pin: String?, pinField: String): KeyTarget? {
    if (instance == null) return null
    val pinTarget = if (mode.puppet) pin?.let { name ->
        val number = name.removePrefix("pin")
        val prop = when (pinField) { "rotation" -> "pinRotation$number"; "scale" -> "pinScale$number"; else -> name }
        val fallback = when (pinField) { "rotation" -> "0"; "scale" -> "1"; else -> "0,0" }
        KeyTarget(PropRef.effect(index, prop), instance.effectProperty(prop)?.valueAt(layer.t) ?: fallback, if (pinField == "position") "vec2" else "float")
    } else if (mode.rigged) bonesKeyTarget(index, instance, layer, pin?.toIntOrNull(), pinField) else null
    return pinTarget ?: active?.takeIf { mode.usable && it.kind != "text" && definition?.shown(it, instance, layer.t) == true }?.let { KeyTarget(PropRef.effect(index, it.id), it.missingDefault, it.type) }
}

internal fun pointAdjustOf(state: EditorState, index: Int, definition: EffectDefinition?, active: EffectParam?, mode: EffectMode): PointAdjust? {
    val point = active?.takeIf { it.kind == "point" && mode.usable && !mode.pathText } ?: return null
    return PointAdjust(point.label, definition?.key == "facetrack" || definition?.key == "objecttrack") { dx, dy, width, height ->
        state.editSelected("effect-$index-${point.id}") { current ->
            val old = (current.effects.getOrNull(index)?.effectProperty(point.id)?.valueAt(current.t) ?: point.missingDefault).split(',').map { it.trim().finiteFloat() ?: 0f }
            val whole = current.nested?.takeIf { definition?.key == "lightshadow" }
            val x = (old.getOrElse(0) { 0f } + if (point.pixels) dx else dx / (whole?.width?.toFloat() ?: width)).coerceIn(point.min, point.max)
            val y = (old.getOrElse(1) { 0f } + if (point.pixels) dy else dy / (whole?.height?.toFloat() ?: height)).coerceIn(point.min, point.max)
            current.withEffect(index) { it.withEffectProperty(point.id, point.type, formatFloats(floatArrayOf(x, y)), current.t, current.snap) }
        }
    }
}

internal fun EditorState.reorderEffect(layerId: Long, count: Int, from: Int, to: Int) {
    if (from !in 0 until count || to !in 0 until count) return
    val sel = effectIndex
    val next = when {
        sel == from -> to
        from < sel && sel <= to -> sel - 1
        to <= sel && sel < from -> sel + 1
        else -> sel
    }
    edit { it.update(layerId, sampleMs) { l -> l.moveEffect(from, to) } }
    if (next != sel) effectIndex = next
}

@Composable
internal fun CopyEffectsDialog(names: List<String>, onDismiss: () -> Unit, onCopy: (Set<Int>) -> Unit) {
    var ticked by remember { mutableStateOf(names.indices.toSet()) }
    AppDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.effects_copy_effects)) },
        text = {
            Column(Modifier.heightIn(max = 280.dp).deskVerticalScroll()) {
                names.forEachIndexed { i, name ->
                    val on = i in ticked
                    Row(Modifier.fillMaxWidth().height(44.dp).toggleable(on, role = Role.Checkbox) { ticked = if (on) ticked - i else ticked + i }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(on, null, colors = CheckboxDefaults.colors(checkedColor = Am.Accent, uncheckedColor = Am.OnDark, checkmarkColor = Am.OnAccent))
                        Text(name, Modifier.padding(start = 8.dp), color = Am.OnDark, fontSize = 15.sp, maxLines = 1)
                    }
                }
            }
        },
        confirmButton = {
            DialogPill(stringResource(R.string.effects_copy_confirm), enabled = ticked.isNotEmpty()) { onCopy(ticked) }
        },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, editor = true, onClick = onDismiss) },
        containerColor = Am.Field, titleContentColor = Am.OnDark, textContentColor = Am.OnDark,
    )
}

@Composable
private fun EffectAccordionItem(
    state: EditorState,
    reorder: Reorder,
    index: Int,
    count: Int,
    effect: XmlNode,
    definition: EffectDefinition?,
    expanded: Boolean,
    rail: Boolean,
    move: (Int, Int) -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val visible = effect["hidden"] != "true"
    val scope = rememberCoroutineScope()
    val tick = rememberHaptic(state)
    val fling = EffectSwipe.FLING_DP * LocalDensity.current.density
    val toStart = if (LocalLayoutDirection.current == LayoutDirection.Rtl) 1 else -1
    var offset by remember { mutableFloatStateOf(0f) }
    var shrink by remember { mutableFloatStateOf(0f) }
    var deleting by remember { mutableStateOf(false) }
    var help by remember { mutableStateOf(false) }
    val back = remember { arrayOfNulls<Job>(1) }
    val open by remember { derivedStateOf { offset > 0f } }
    fun accept(way: Int): Boolean {
        if (way != toStart) return false
        back[0]?.cancel()
        return true
    }
    fun drag(dx: Float, width: Float) {
        val was = offset >= width * EffectSwipe.DELETE_SHARE
        offset = (offset + dx * toStart).coerceAtLeast(0f)
        if (!was && offset >= width * EffectSwipe.DELETE_SHARE) tick(HapticFeedbackType.GestureThresholdActivate)
    }
    fun release(velocity: Float?, width: Float) {
        if (velocity == null || !EffectSwipe.commits(offset, width, velocity * toStart, EffectSwipe.DELETE_SHARE, fling)) {
            back[0] = scope.launch { animate(offset, 0f, animationSpec = spring()) { v, _ -> offset = v } }
            return
        }
        deleting = true
        val target = effect
        val from = state.selectedId
        scope.launch {
            try {
                animate(offset, width, animationSpec = tween(Motion.FastMs, easing = Motion.EaseIn)) { v, _ -> offset = v }
                animate(0f, 1f, animationSpec = tween(Motion.FastMs, easing = Motion.EaseOut)) { v, _ -> shrink = v }
            } finally {
                if (from != null) state.edit { it.withoutEffect(from, target, index) }
            }
            state.effectIndex = -1
            offset = 0f
            shrink = 0f
            deleting = false
        }
    }
    val padH = if (rail) 10.dp else 6.5.dp
    val padTop = if (rail) 8.dp else 6.5.dp
    val headerHeight = if (rail) 48.dp else 37.dp
    val corner = if (rail) 8.dp else 5.dp
    val shape = if (rail) RoundedCornerShape(corner) else RowShape
    val iconSize = if (rail) 20.dp else 18.dp
    val nameSize = if (rail) 16.sp else 14.sp
    val nameWeight = if (rail) androidx.compose.ui.text.font.FontWeight.Medium else androidx.compose.ui.text.font.FontWeight.Normal
    val chevronStart = if (rail) 14.dp else 11.dp
    val nameStart = if (rail) 8.dp else 6.dp
    val trailingWidth = if (rail) 40.dp else 36.dp
    val name = definition?.name ?: effect["id"]?.substringAfterLast('.') ?: ""
    Box(
        Modifier.reorderSlot(reorder, index).graphicsLayer { clip = shrink > 0f }
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                layout(placeable.width, (placeable.height * (1f - shrink)).roundToInt()) { placeable.place(0, 0) }
            }
            .padding(start = padH, end = padH, top = padTop).fillMaxWidth()
            .graphicsLayer { this.shape = shape; clip = offset > 0f }
            .effectSwipe(!expanded && reorder.held < 0 && !deleting, ::accept, ::drag, ::release),
    ) {
        if (open) Box(Modifier.fillMaxWidth().height(headerHeight).background(DeleteRed), contentAlignment = Alignment.CenterEnd) {
            Icon(ChromeIcons.Trash, null, Modifier.padding(end = if (rail) 14.dp else 12.dp).size(22.dp), tint = Color.White)
        }
        Column(Modifier.fillMaxWidth().graphicsLayer { translationX = offset * toStart }.reorderLift(reorder, index, corner).clip(shape).background(Am.Field)) {
            Row(
                Modifier.fillMaxWidth().height(headerHeight).background(if (expanded) Am.CardHeader else Am.Field)
                    .deleteWhenHovered { if (!deleting) { state.editSelected { it.removeEffect(index) }; state.effectIndex = -1 } }
                    .clickable { state.effectIndex = if (expanded) -1 else index },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f).fillMaxHeight().alpha(if (definition?.available == true) 1f else 0.35f).padding(start = chevronStart),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(if (expanded) EffectIcons.Expanded else EffectIcons.Expand, null, Modifier.size(iconSize).alpha(if (expanded) 0.9f else if (rail) 0.45f else 0.3f), tint = Am.OnDark)
                    if (effect["id"]?.startsWith(AddedEffectPrefix) == true) AddedEffectBadge(Modifier.padding(start = 6.dp))
                    Box(Modifier.weight(1f).fillMaxHeight().padding(start = nameStart, end = 4.dp), contentAlignment = Alignment.CenterStart) {
                        Text(name, color = Am.OnDark, fontSize = nameSize, fontWeight = nameWeight, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
                if (expanded) {
                    EffectHeaderActions(state, index, effect, definition, shape, rail, expanded) { help = true }
                } else {
                    if (rail) {
                        Box(Modifier.width(trailingWidth).fillMaxHeight().clickable { state.editSelected { it.withEffect(index) { node -> node.with("hidden", if (visible) "true" else null) } } }, Alignment.Center) {
                            Icon(if (visible) EffectIcons.Eye else EffectIcons.EyeOff, stringResource(R.string.effects_visibility), Modifier.size(22.dp), tint = Am.OnDark)
                            HoldName(stringResource(R.string.effects_visibility))
                        }
                    } else {
                        DeskTip(stringResource(R.string.effects_visibility)) {
                            Box(Modifier.width(trailingWidth).fillMaxHeight().clickable { state.editSelected { it.withEffect(index) { node -> node.with("hidden", if (visible) "true" else null) } } }, Alignment.Center) {
                                Icon(if (visible) EffectIcons.Eye else EffectIcons.EyeOff, stringResource(R.string.effects_visibility), Modifier.width(trailingWidth), tint = Am.OnDark)
                                HoldName(stringResource(R.string.effects_visibility))
                            }
                        }
                    }
                    Box(Modifier.width(trailingWidth).fillMaxHeight().clickable { state.effectIndex = index }.reorderGrip(reorder, index, count, move), Alignment.Center) {
                        Icon(EffectIcons.Grip, stringResource(R.string.effects_reorder), Modifier.size(if (rail) 22.dp else 20.dp), tint = Am.OnDark)
                    }
                }
            }
            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(tween(200, easing = Motion.EaseOut)) + fadeIn(tween(150)),
                exit = shrinkVertically(tween(180, easing = Motion.EaseIn)) + fadeOut(tween(120)),
            ) {
                Column(
                    Modifier.fillMaxWidth()
                        .padding(bottom = if (rail) 6.dp else 0.dp)
                        .then(if (expanded && deskLayout) Modifier.tutorialTarget("effect_adjust") else Modifier)
                        .tutorialGuard(any = true),
                    content = content,
                )
            }
        }
    }
    if (help && definition != null) HelpScreen("effects/${definition.page}.html") { help = false }
}

@Composable
private fun EffectHeaderActions(
    state: EditorState,
    index: Int,
    effect: XmlNode,
    definition: EffectDefinition?,
    shape: RoundedCornerShape,
    rail: Boolean,
    expanded: Boolean,
    onHelp: () -> Unit,
) {
    var menu by remember(expanded) { mutableStateOf(false) }
    var presets by remember(expanded) { mutableStateOf(false) }
    val actionWidth = if (rail) 36.dp else 34.dp
    Row(Modifier.fillMaxHeight().padding(end = if (rail) 6.dp else 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (definition != null && definition.presets.isNotEmpty()) Box {
            Text(stringResource(R.string.presets), Modifier.widthIn(max = 104.dp).clip(shape).background(Color(0x33000000)).clickable { presets = true }.padding(horizontal = 9.dp, vertical = if (rail) 5.dp else 4.dp),
                color = Am.OnDark, maxLines = 1, autoSize = androidx.compose.foundation.text.TextAutoSize.StepBased(9.sp, 13.sp, 0.5.sp))
            Presence(presets) {
                MenuPopup(DropOrRise, { presets = false }) {
                    val catalog by state.engine.effects.collectAsState()
                    val context = LocalContext.current
                    val presetFavourites = remember { PresetFavouriteStore.get(context) }
                    Column(Modifier.heightIn(max = 360.dp).deskVerticalScroll()) {
                        definition.presets.forEach { preset ->
                            Row(Modifier.fillMaxWidth().height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                                Row(Modifier.weight(1f).fillMaxHeight().clickable {
                                    state.editSelected { layer -> layer.withEffect(index) { old -> old.copy(children = definition.instance(preset, layer.endTime - layer.startTime, layer.bookPages).children) } }
                                    presets = false
                                }.padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Thumbnail(catalog, definition.thumbnail(preset), Modifier.size(40.dp).clip(RowShape))
                                    Text(preset.name, Modifier.weight(1f).padding(start = 12.dp), color = Am.OnDark, fontSize = 15.sp, maxLines = 1)
                                }
                                FavouriteStar(presetFavourites.contains(definition, preset), { presetFavourites.toggle(definition, preset) }, stringResource(R.string.effectbrowser_favorite_preset), Modifier.size(48.dp))
                            }
                        }
                    }
                }
            }
        }
        if (definition != null) Box(Modifier.width(actionWidth).fillMaxHeight().clickable(onClick = onHelp), contentAlignment = Alignment.Center) {
            DeskTip(stringResource(R.string.effect_help)) { Icon(ExportIcons.Help, stringResource(R.string.effect_help), Modifier.size(22.dp), tint = Am.OnDark) }
            HoldName(stringResource(R.string.effect_help))
        }
        Box(Modifier.width(actionWidth).fillMaxHeight().clickable { menu = true }, contentAlignment = Alignment.Center) {
            DeskTip(stringResource(R.string.effects_more)) { Icon(EffectIcons.MoreVert, stringResource(R.string.effects_more), Modifier.size(24.dp), tint = Am.OnDark) }
            HoldName(stringResource(R.string.effects_more))
            Presence(menu) {
                MenuPopup(DropOrRise, { menu = false }) {
                    MenuRow(stringResource(R.string.effects_effect_info), enabled = definition != null) {
                        definition?.let { state.effectDetail = it.id; state.playing = false; state.effectBrowserOpen = true }
                        menu = false
                    }
                    MenuRow(stringResource(R.string.effects_reset_defaults), enabled = definition != null) {
                        definition?.let { def -> state.editSelected { it.withEffect(index) { old -> old.copy(children = def.instance().children) } } }
                        menu = false
                    }
                    MenuRow(stringResource(R.string.effects_duplicate)) { state.editSelected { it.duplicateEffect(index) }; menu = false }
                    MenuRow(stringResource(R.string.effects_copy_effect)) { EffectClipboard.copyOne(effect); menu = false }
                    val settings = EffectClipboard.effects.singleOrNull()?.takeIf { it["id"] == effect["id"] }
                    MenuRow(stringResource(R.string.effects_paste_values), enabled = settings != null) {
                        settings?.let { from -> state.editSelected { it.withEffect(index) { old -> old.copy(children = from.children) } } }
                        menu = false
                    }
                }
            }
        }
        Box(Modifier.width(actionWidth).fillMaxHeight().clickable { state.editSelected { it.removeEffect(index) }; state.effectIndex = -1 }, contentAlignment = Alignment.Center) {
            DeskTip(stringResource(R.string.delete)) { Icon(ChromeIcons.Trash, stringResource(R.string.delete), Modifier.size(22.dp), tint = Am.OnDark) }
            HoldName(stringResource(R.string.delete))
        }
    }
}

private val DeleteRed = Color(0xFFD93A3A)

@Composable
private fun Modifier.deleteWhenHovered(remove: () -> Unit): Modifier {
    if (!deskLayout) return this
    val source = remember { MutableInteractionSource() }
    val hovered by source.collectIsHoveredAsState()
    val latest by rememberUpdatedState(remove)
    val hook = remember { { latest() } }
    DisposableEffect(hovered) {
        if (hovered) DeskDrop.removeHovered = hook
        onDispose { if (DeskDrop.removeHovered === hook) DeskDrop.removeHovered = null }
    }
    return hoverable(source)
}

@Composable
private fun EffectFrameButton(icon: ImageVector, description: String, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Box(modifier.fillMaxWidth().tutorialGuard().alpha(if (enabled) 1f else 0.35f).clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, description, Modifier.size(24.dp), tint = Am.OnDark)
        HoldName(description)
    }
}
