package app.absentmotion.ui.editor.panels

import app.absentmotion.ios.fromSwift
import android.widget.Toast
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.effects.EffectParam
import app.absentmotion.effects.Palettes
import app.absentmotion.ios.IosPick
import app.absentmotion.ios.Logic
import app.absentmotion.ios.picture
import app.absentmotion.ios.screenScope
import app.absentmotion.model.MAX_PINS
import app.absentmotion.model.XmlNode
import app.absentmotion.model.effects
import app.absentmotion.model.withoutEffect
import app.absentmotion.ui.editor.pickBlipSound
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.UIKit.UIImage

class EffectsView(first: EffectParam?) {
    var active by mutableStateOf(first)
    var pin by mutableStateOf<String?>(null)
    var adding by mutableStateOf(false)
    var pinField by mutableStateOf("position")
}

class EffectsHost(val state: EditorState) {
    private val context = android.content.Desk.context
    private val scope = screenScope()
    private val none = EffectsView(null)

    private val logic = Logic {
        val layer = state.selected
        val catalog by state.engine.effects.collectAsState()
        val index = state.effectIndex
        val instance = layer?.effects?.getOrNull(index)
        val definition = instance?.let { catalog.find(it["id"] ?: "") }
        LaunchedEffect(instance == null) { if (instance == null && index >= 0) state.effectIndex = -1 }
        val view = remember(layer?.id, index, definition?.id) { EffectsView(if (layer != null && instance != null && definition != null) definition.firstEditable(instance, layer.t) else null) }
        LaunchedEffect(definition) { view.active = definition?.params?.firstOrNull { it.id == view.active?.id } }
        val mode = effectMode(instance, definition)
        val active = view.active
        val point = active?.takeIf { it.kind == "point" && mode.usable && !mode.pathText }
        val adjust = remember(layer?.id, index, point?.id, point?.label) { pointAdjustOf(state, index, definition, active, mode) }
        val target = if (layer == null) null else effectKeyTarget(layer, index, instance, definition, mode, active, view.pin, view.pinField)
        val points = if (layer == null || instance == null) null else when {
            mode.puppet -> puppetPoints(state, layer, index, instance, view.pin, view.adding, ::choosePin, ::full)
            mode.rigged -> bonesPoints(state, layer, index, instance, view.pin?.toIntOrNull(), view.adding, ::chooseJoint, ::full)
            mode.pathText && definition != null -> textPathPoints(state, layer, index, instance, definition, active) { view.active = it; view.pin = null }
            else -> null
        }
        val turn = if (definition != null && instance != null) effectTurn(definition, index) else null
        if (turn != null && definition != null && definition.available) TurnHook(state, turn)
        SideEffect { state.keyTarget = target; state.pointAdjust = adjust; state.layerPoints = points }
        DisposableEffect(Unit) { onDispose { state.pointAdjust = null; state.layerPoints = null } }
        view
    }

    val view: EffectsView get() = logic.value ?: none

    fun start() { logic.start() }

    fun stop() {
        logic.stop()
        scope.cancel()
    }

    private fun full() = Toast.makeText(context, context.getString(R.string.puppet_pins_full, "$MAX_PINS"), Toast.LENGTH_SHORT).show()

    fun select(param: EffectParam?) {
        view.active = param
        view.pin = null
    }

    fun chooseJoint(to: Int?) {
        view.pin = to?.toString()
        view.pinField = "position"
        if (to != null) view.active = null
    }

    fun choosePin(name: String?) {
        view.pin = name
        view.pinField = "position"
        if (name != null) view.active = null
    }

    fun boneField(name: String) {
        view.pinField = name
        view.active = null
    }

    fun puppetField(name: String) { view.pinField = name }

    fun remove(node: XmlNode, from: Long, index: Int) {
        state.edit { it.withoutEffect(from, node, index) }
        state.effectIndex = -1
    }

    fun pickBlip(layerId: Long, index: Int) {
        IosPick.files(listOf("*/*"), false) { uris -> uris.firstOrNull()?.let { scope.launch { state.pickBlipSound(context, it, layerId, index) } } }
    }

    fun importPalette(done: (String?) -> Unit) {
        IosPick.files(listOf("*/*"), false) { uris ->
            val uri = uris.firstOrNull()
            if (uri != null) scope.launch { done(withContext(Dispatchers.IO) { readPalette(context, uri) }?.let { Palettes.format(it) }) }
        }
    }

    @Throws(Exception::class)
    suspend fun pictures(effect: String, param: String, count: Int): List<UIImage?>? =
        fromSwift(Dispatchers.IO) { choicePictures(context, effect, param, count) }?.map { it.picture() }

    @Throws(Exception::class)
    suspend fun thumbnail(path: String): UIImage? = fromSwift(Dispatchers.IO) {
        state.engine.effects.value.bytes(path)?.let { bytes -> runCatching { app.absentmotion.platform.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()?.picture() }.getOrNull() }
    }

    fun stabilizer(failed: String, cancelled: String) = StabilizerRun(state, scope, context, failed, cancelled)
}

fun numberParam(id: String, label: String, kind: String, default: String, min: Float, max: Float, step: Float, percent: Boolean) = EffectParam(id, label, kind, default, min, max, step, percent = percent)
