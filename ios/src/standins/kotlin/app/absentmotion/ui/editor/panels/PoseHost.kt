package app.absentmotion.ui.editor.panels

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.KeyTarget
import app.absentmotion.effects.EffectParam
import app.absentmotion.ios.Logic
import app.absentmotion.media.ModelBone
import app.absentmotion.media.boneProperty
import app.absentmotion.model.Layer
import app.absentmotion.model.PropRef
import kotlinx.coroutines.flow.collectLatest

class PoseHost(val state: EditorState, val layerId: Long) {
    var bones by mutableStateOf(emptyList<ModelBone>())
    var chosen by mutableIntStateOf(chosenBone[layerId] ?: 0)
    var axis by mutableIntStateOf(chosenAxis[layerId] ?: 2)
    private var joints by mutableStateOf<FloatArray?>(null)

    private val logic = Logic {
        val layer = state.scene.layer(layerId)
        if (layer != null) {
            val list = rememberModelFacts(layer)?.bones.orEmpty()
            SideEffect {
                bones = list
                if (chosenBone.size > 256) chosenBone.clear()
                if (chosenAxis.size > 256) chosenAxis.clear()
                chosenBone[layerId] = chosen
                chosenAxis[layerId] = axis
                state.keyTarget = list.getOrNull(chosen)?.let { KeyTarget(PropRef.shape(boneProperty(it.node, axis)), "0") }
            }
            val revision by state.engine.mediaRevision.collectAsState()
            LaunchedEffect(layer.id, layer.node, revision) {
                snapshotFlow { state.timeMs.takeUnless { state.playing } to state.spaceView }.collectLatest { (timeMs, space) -> joints = timeMs?.let { state.engine.modelJoints(layer.id, it, space) } }
            }
            val points = jointPoints(joints, list, chosen) { chosen = it }
            SideEffect { state.layerPoints = points }
        }
        DisposableEffect(Unit) { onDispose { state.layerPoints = null } }
    }

    val boneNode: Int? get() = bones.getOrNull(chosen)?.node

    val keyRef: PropRef? get() = boneNode?.let { PropRef.shape(boneProperty(it, axis)) }

    fun id(a: Int): String? = boneNode?.let { boneProperty(it, a) }

    fun value(layer: Layer, a: Int): String = id(a)?.let { layer.propText(it) } ?: "0"

    fun param(a: Int, label: String): EffectParam? = id(a)?.let { EffectParam(it, label, "angle", "0", -3600f, 3600f, 1f) }

    fun set(a: Int, text: String, gesture: Boolean) {
        val id = id(a) ?: return
        axis = a
        state.editSelected(if (gesture) "model-$id" else null) { it.withProp(id, "float", text) }
    }

    fun start() { logic.start() }

    fun stop() { logic.stop() }
}
