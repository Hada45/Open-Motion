package app.absentmotion.ui.editor.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.KeyTarget
import app.absentmotion.editor.KeypadField
import app.absentmotion.editor.KeypadRequest
import app.absentmotion.editor.LayerPoints
import app.absentmotion.effects.EffectParam
import app.absentmotion.model.BoneJoint
import app.absentmotion.model.Layer
import app.absentmotion.model.MAX_JOINTS
import app.absentmotion.model.PropRef
import app.absentmotion.model.Pt
import app.absentmotion.model.XmlNode
import app.absentmotion.model.boneJoints
import app.absentmotion.model.effectProperty
import app.absentmotion.model.finiteFloat
import app.absentmotion.model.formatFloats
import app.absentmotion.model.posed
import app.absentmotion.model.pulled
import app.absentmotion.model.restFor
import app.absentmotion.model.restMoved
import app.absentmotion.model.valueAt
import app.absentmotion.model.withEffect
import app.absentmotion.model.withEffectProperty
import app.absentmotion.model.withFirstBones
import app.absentmotion.model.withJoint
import app.absentmotion.model.withoutJoint
import app.absentmotion.model.withoutPose
import app.absentmotion.ui.HoldName
import app.absentmotion.ui.editor.ChromeIcons
import app.absentmotion.ui.editor.DeskTip
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.launch

internal var bonesPulled by mutableIntStateOf(1)

internal fun EditorState.editBones(index: Int, key: Any? = null, change: (Layer, XmlNode) -> XmlNode) = editSelected(key) { l -> l.withEffect(index) { change(l, it) } }

internal fun EditorState.setJoint(index: Int, name: String, type: String, value: String, key: Any? = null) = editBones(index, key) { l, e -> e.withEffectProperty(name, type, value, l.t, l.snap) }

internal suspend fun EditorState.placeFirstBones(layer: Layer, index: Int) {
    val matrix = engine.layerMatrix(layer.id, sampleMs) ?: return
    val box = pivotFrame(matrix, engine.layerQuad(layer.id, sampleMs)).box ?: return
    editBones(index) { l, e -> if (e.boneJoints(l.t).isEmpty()) e.withFirstBones(box[0], box[1], box[2], box[3]) else e }
}

internal fun EditorState.resetJoint(index: Int, number: Int) =
    editBones(index) { l, e -> listOf(Triple("turn", "float", "0"), Triple("stretch", "float", "1"), Triple("move", "vec2", "0,0")).filter { e.effectProperty(it.first + number) != null }.fold(e) { next, (name, type, value) -> next.withEffectProperty(name + number, type, value, l.t, l.snap) } }

private fun text(p: Pt) = formatFloats(floatArrayOf(p.x, p.y))

internal fun bonesKeyTarget(index: Int, instance: XmlNode, layer: Layer, joint: Int?, field: String): KeyTarget? {
    val chosen = instance.boneJoints(layer.t).firstOrNull { it.number == joint } ?: return null
    val (name, fallback, type) = when {
        chosen.parent == null && field == "position" -> Triple("move$joint", "0,0", "vec2")
        field == "stretch" && chosen.parent != null -> Triple("stretch$joint", "1", "float")
        else -> Triple("turn$joint", "0", "float")
    }
    return KeyTarget(PropRef.effect(index, name), instance.effectProperty(name)?.valueAt(layer.t) ?: fallback, type)
}

internal fun bonesPoints(state: EditorState, layer: Layer, index: Int, instance: XmlNode, joint: Int?, editing: Boolean, onJoint: (Int?) -> Unit, onFull: () -> Unit): LayerPoints {
    val joints = instance.boneJoints(layer.t)
    val posed = joints.posed()
    val places = joints.withIndex().associate { it.value.number to it.index }
    return LayerPoints(joints.map { posed.getValue(it.number).at }, places[joint] ?: -1, lines = joints.mapNotNull { j -> j.parent?.let { places.getValue(it) to places.getValue(j.number) } },
        pick = { onJoint(joints[it].number) },
        tap = if (!editing) null else { at ->
            if (joints.size >= MAX_JOINTS) onFull()
            else {
                var made = joint
                state.editBones(index) { _, e -> e.withJoint(joints.restFor(joint.takeIf { it in places }, at), joint.takeIf { it in places }).also { made = it.second }.first }
                onJoint(made)
            }
        }) { i, to ->
        val chosen = joints.getOrNull(i) ?: return@LayerPoints
        val key = "bones-$index-${chosen.number}"
        when {
            editing -> state.editBones(index, key) { _, e -> e.copy(children = e.children.map { if (it["name"] == "joint${chosen.number}") it.with("value", text(joints.restMoved(chosen.number, to))) else it }) }
            chosen.parent == null -> state.setJoint(index, "move${chosen.number}", "vec2", text(to - chosen.rest), key)
            else -> state.editBones(index, key) { l, e -> joints.pulled(chosen.number, to, bonesPulled).entries.fold(e) { next, (n, turn) -> next.withEffectProperty("turn$n", "float", formatFloats(floatArrayOf(turn)), l.t, l.snap) } }
        }
    }
}

@Composable
private fun RowScope.BoneChoice(label: String, on: Boolean, role: Role = Role.RadioButton, onClick: () -> Unit) {
    val press = if (role == Role.Switch) Modifier.toggleable(on, role = role) { onClick() } else Modifier.selectable(on, role = role, onClick = onClick)
    Box(Modifier.weight(1f).fillMaxHeight().padding(2.dp).clip(PanelShape).background(if (on) PanelDark else Am.Button).then(press), contentAlignment = Alignment.Center) {
        Text(label, Modifier.padding(horizontal = 4.dp), color = if (on) Am.Accent else Am.OnDark, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun BoneRow(label: String, content: @Composable RowScope.() -> Unit) = Row(Modifier.fillMaxWidth().height(44.dp).padding(horizontal = 5.dp), verticalAlignment = Alignment.CenterVertically) {
    Text(label, Modifier.width(75.dp), color = Am.OnDark, fontSize = 12.sp, maxLines = 2, lineHeight = 14.sp)
    content()
}

@Composable
internal fun BonesSection(state: EditorState, layer: Layer, index: Int, instance: XmlNode, joint: Int?, field: String, onField: (String) -> Unit, editing: Boolean, onJoint: (Int?) -> Unit, onEditing: (Boolean) -> Unit) {
    val joints = instance.boneJoints(layer.t)
    val scope = rememberCoroutineScope()
    Row(Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 5.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        BoneChoice(stringResource(R.string.bones_edit), editing, Role.Switch) { onEditing(!editing) }
        if (joints.isEmpty()) BoneChoice(stringResource(R.string.bones_first), false, Role.Button) {
            scope.launch { state.placeFirstBones(layer, index) }
        } else BoneChoice(stringResource(R.string.bones_reset), false, Role.Button) { state.editBones(index) { l, e -> e.withoutPose(l.t, l.snap) } }
    }
    if (!editing && joints.size > 2) BoneRow(stringResource(R.string.bones_drag)) {
        listOf(1 to R.string.bones_drag_one, 2 to R.string.bones_drag_two, MAX_JOINTS to R.string.bones_drag_all).forEach { (n, label) -> BoneChoice(stringResource(label), bonesPulled == n) { bonesPulled = n } }
    }
    if (editing || joints.isEmpty()) Text(stringResource(if (editing) R.string.bones_edit_hint else R.string.bones_hint), Modifier.padding(horizontal = 10.dp, vertical = 4.dp), color = Am.Caption, fontSize = 12.sp, lineHeight = 15.sp)
    val swings = instance.effectProperty("physics")?.valueAt(layer.t)?.finiteFloat() ?: 0f
    var bone = 0
    for (j in joints) {
        val label = if (j.parent == null) stringResource(R.string.bones_start) else stringResource(R.string.bones_name, "${++bone}")
        JointRow(state, layer, index, instance, j, label, j.number == joint, field, onField, onJoint)
        if (j.number != joint || j.parent == null) continue
        val stretch = EffectParam("stretch${j.number}", stringResource(R.string.bones_stretch), "float", "1", 0.01f, 20f, 0.01f, percent = true)
        EffectNumbers(state, stretch, instance.effectProperty(stretch.id)?.valueAt(layer.t) ?: stretch.default, true, field == "stretch", { onField("stretch") }) { value, gesture ->
            onField("stretch")
            state.setJoint(index, stretch.id, "float", value, if (gesture) "bones-$index-${stretch.id}" else null)
        }
        BoneRow(stringResource(R.string.bones_order)) {
            listOf(-1 to R.string.bones_order_behind, 0 to R.string.bones_order_normal, 1 to R.string.bones_order_front).forEach { (order, name) ->
                BoneChoice(stringResource(name), j.order == order) { state.setJoint(index, "order${j.number}", "float", "$order") }
            }
        }
        if (swings >= 0.5f && swings < 1.5f) BoneRow(stringResource(R.string.bones_swing)) {
            listOf(false to R.string.puppet_sway_off, true to R.string.puppet_sway_on).forEach { (on, name) -> BoneChoice(stringResource(name), j.loose == on) { state.setJoint(index, "loose${j.number}", "float", if (on) "1" else "0") } }
        }
    }
}

@Composable
private fun JointRow(state: EditorState, layer: Layer, index: Int, instance: XmlNode, j: BoneJoint, label: String, chosen: Boolean, field: String, onField: (String) -> Unit, onJoint: (Int?) -> Unit) {
    fun pick(name: String) { if (!chosen) onJoint(j.number); onField(name) }
    fun turnKeypad() {
        pick("turn")
        state.keypad = KeypadRequest(listOf(KeypadField(label, j.turn)), 0) { v -> state.setJoint(index, "turn${j.number}", "float", formatFloats(floatArrayOf(v[0]))) }
    }
    fun moveKeypad(which: Int) {
        pick("position")
        state.keypad = KeypadRequest(listOf(KeypadField("X", j.move.x), KeypadField("Y", j.move.y)), which) { v -> state.setJoint(index, "move${j.number}", "vec2", formatFloats(floatArrayOf(v[0], v[1]))) }
    }
    Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 3.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        PropertyLabel(label, chosen, true, Modifier.width(75.dp).fillMaxHeight()) { onJoint(if (chosen) null else j.number) }
        Spacer(Modifier.width(4.dp))
        if (j.parent == null) for (axis in 0..1) {
            ValueBox(formatFixed(if (axis == 0) j.move.x else j.move.y, 1), false, chosen && field == "position", Modifier.weight(1f).fillMaxHeight(), 5.5f, true, { pick("position") }) { moveKeypad(axis) }
            Spacer(Modifier.width(3.dp))
        }
        ValueBox("${formatFixed(j.turn, 1)}°", false, chosen && field != "stretch" && (j.parent != null || field == "turn"), Modifier.weight(1f).fillMaxHeight(), 5.5f, true, { pick("turn") }) { turnKeypad() }
        val reset = "$label, ${stringResource(R.string.bones_reset_one)}"
        Box(Modifier.size(48.dp).clickable { state.resetJoint(index, j.number) }, contentAlignment = Alignment.Center) {
            DeskTip(reset) { Icon(ChromeIcons.Undo, reset, Modifier.size(20.dp), tint = Am.OnDark) }
            HoldName(stringResource(R.string.audiofx_reset))
        }
        val delete = "$label, ${stringResource(R.string.bones_delete)}"
        Box(Modifier.size(48.dp).clickable {
            if (chosen) onJoint(j.parent)
            state.editBones(index) { _, e -> e.withoutJoint(j.number) }
        }, contentAlignment = Alignment.Center) {
            DeskTip(delete) { Icon(ChromeIcons.Trash, delete, Modifier.size(20.dp), tint = Am.OnDark) }
            HoldName(stringResource(R.string.bones_delete))
        }
    }
}
