package app.absentmotion.editor

import app.absentmotion.i18n.UiText
import app.absentmotion.globalState

import app.absentmotion.R
import app.absentmotion.i18n.AppText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.absentmotion.model.Animations
import app.absentmotion.model.FASTEST_SPEED
import app.absentmotion.model.MotionRecord
import app.absentmotion.model.MotionSlot
import app.absentmotion.model.SLOWEST_SPEED
import app.absentmotion.model.TransitionKind
import app.absentmotion.model.VideoTiming
import app.absentmotion.model.finiteDouble
import app.absentmotion.model.motion
import app.absentmotion.model.retimedVideo
import app.absentmotion.model.canAnimate
import app.absentmotion.model.cutBetween
import app.absentmotion.model.withAnimation
import app.absentmotion.model.withEdgeMotions
import app.absentmotion.model.withTransition
import app.absentmotion.model.withoutMotionMarks
import app.absentmotion.model.addEffect
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.mediaUris
import app.absentmotion.model.XmlNode
import app.absentmotion.model.Keyframe
import app.absentmotion.model.PropRef
import app.absentmotion.model.Easing
import app.absentmotion.model.floats
import app.absentmotion.model.formatFloats
import app.absentmotion.model.isMask
import app.absentmotion.model.isKeyframed
import app.absentmotion.model.keyframes
import app.absentmotion.model.withKeyframes
import app.absentmotion.model.withBlend
import app.absentmotion.ai.trimmedClip
import app.absentmotion.ai.withClip
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.tan
import kotlin.math.sin
import app.absentmotion.model.remapped
import app.absentmotion.model.CameraOrbit
import app.absentmotion.model.cameraFov
import app.absentmotion.model.lookAt
import app.absentmotion.model.orbitPlace
import app.absentmotion.model.orbitTurns
import app.absentmotion.model.orbits
import app.absentmotion.model.withOrbit
import app.absentmotion.model.withOrbitTurns
import app.absentmotion.model.withSpot
import app.absentmotion.model.cameraZoomOf
import app.absentmotion.model.withCameraFrameScaled
import app.absentmotion.model.effectProperty
import app.absentmotion.model.effects
import app.absentmotion.model.finiteFloat
import app.absentmotion.model.valueAt

object MultiSelect {
    var active by globalState { mutableStateOf(false) }
    private var chosen by globalState { mutableStateOf(setOf<Long>()) }
    var revision = 0L
        private set
    var ids: Set<Long>
        get() = chosen
        set(value) { if (value != chosen) { chosen = value; revision++ } }

    fun toggle(id: Long) {
        ids = if (id in ids) ids - id else ids + id
    }

    fun clear() {
        active = false
        ids = emptySet()
    }
}

private fun EditorState.numbered(base: String): String {
    val used = scene.layers.mapNotNull { it.label.removePrefix("$base ").toIntOrNull().takeIf { _ -> it.label.startsWith("$base ") } }
    return "$base ${(used.maxOrNull() ?: 0) + 1}"
}

private fun EditorState.newLayerAttrs(label: String): LinkedHashMap<String, String> = linkedMapOf(
    "id" to "${Layer.newId()}", "label" to label,
    "startTime" to "${scene.frameStart(frame)}", "endTime" to "${scene.endTimeFor(frame, settings.defaultLayerDuration * 1000)}",
)

private fun EditorState.addAndSelect(node: XmlNode) {
    val layer = Layer(node)
    edit { it.add(layer) }
    selectedId = layer.id
    panel = EditorPanel.Tools
    addOpen = false
}

fun EditorState.addNull() = addAndSelect(
    XmlNode("nullobj", newLayerAttrs(numbered(AppText.get(R.string.model_layer_null))), listOf(
        XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to formatFloats(floatArrayOf(scene.width / 2f, scene.height / 2f, 0f))))))),
    ),
)

fun EditorState.addModel(uri: String, name: String) {
    fun value(name: String, v: Float) = XmlNode("property", mapOf("name" to name, "type" to "float", "value" to formatFloats(floatArrayOf(v))))
    addAndSelect(
        XmlNode("model", newLayerAttrs(name.substringBeforeLast('.').ifBlank { numbered(AppText.get(R.string.model_layer_model)) }) + ("src" to uri) + ("pose" to app.absentmotion.media.MODEL_SKIN_POSE) + ("look" to app.absentmotion.media.MODEL_REAL_LOOK), listOf(
            XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to formatFloats(floatArrayOf(scene.width / 2f, scene.height / 2f, 0f)))))),
            value("size", min(scene.width, scene.height) * 0.3f), value("lightAngle", 135f), value("ambient", 0.35f), value("intensity", 1f), value("spin", 0f),
        )),
    )
}

internal val Scene.cameraZoom: Float get() = max(width, height) / tan(Math.toRadians(30.0)).toFloat() / 2f

fun EditorState.addCamera() {
    if (inGroup) return
    cameraTip = !cameraMode && scene.layers.none { it.kind == "camera" }
    val zoom = scene.cameraZoom
    val attrs = newLayerAttrs(numbered(AppText.get(R.string.model_layer_camera)))
    if (scene.totalTime > 0) attrs["endTime"] = "${scene.totalTime}"
    attrs["type"] = "perspective"
    fun value(name: String, v: Float) = XmlNode(name, mapOf("value" to formatFloats(floatArrayOf(v))))
    addAndSelect(
        XmlNode("camera", attrs, listOf(
            XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to formatFloats(floatArrayOf(scene.width / 2f, scene.height / 2f, -zoom)))))),
            value("fov", 60f),
            XmlNode("focus-blur", mapOf("enabled" to "false"), listOf(value("strength", 0.5f), value("depth-of-field", zoom / 10), value("distance", zoom))),
            XmlNode("fog", mapOf("enabled" to "false"), listOf(XmlNode("color", mapOf("value" to "#ffffffff")), value("near-z", zoom), value("far-z", zoom * 2))),
        )),
    )
}

fun EditorState.addLight() {
    val attrs = newLayerAttrs(numbered(AppText.get(R.string.light_layer)))
    if (scene.totalTime > 0) attrs["endTime"] = "${scene.totalTime}"
    attrs["type"] = "directional"
    addAndSelect(XmlNode("light", attrs, listOf(
        XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to formatFloats(floatArrayOf(scene.width / 2f, scene.height / 2f, -scene.cameraZoom)))))),
        XmlNode("property", mapOf("name" to "color", "type" to "color", "value" to "#ffffffff")),
        XmlNode("property", mapOf("name" to "intensity", "type" to "float", "value" to "1")),
        XmlNode("property", mapOf("name" to "falloff", "type" to "float", "value" to "1")),
    )))
}

private fun Scene.groupNode(attrs: Map<String, String>, children: List<XmlNode>, totalTime: Int): XmlNode = XmlNode(
    "embedScene", attrs, listOf(
        XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to formatFloats(floatArrayOf(width / 2f, height / 2f, 0f)))))),
        XmlNode(
            "scene",
            linkedMapOf(
                "title" to "", "width" to "$width", "height" to "$height", "exportWidth" to "$width", "exportHeight" to "$height",
                "bgcolor" to "#00000000", "totalTime" to "$totalTime", "fps" to "$fps", "retime" to "off",
            ),
            children,
        ),
    ),
)

fun EditorState.addEmptyGroup() {
    val attrs = newLayerAttrs(numbered(AppText.get(R.string.model_layer_group)))
    addAndSelect(scene.groupNode(attrs, emptyList(), attrs.getValue("endTime").toInt() - attrs.getValue("startTime").toInt()))
}

fun EditorState.addAdjustmentLayer() {
    val attrs = newLayerAttrs(numbered(AppText.get(R.string.object_adjustment_layer)))
    attrs["s"] = ".rect"
    attrs["fillType"] = "color"
    attrs["adjustment"] = "true"
    val node = XmlNode("shape", attrs, listOf(
        XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to formatFloats(floatArrayOf(scene.width / 2f, scene.height / 2f, 0f)))))),
        XmlNode("fillColor", mapOf("value" to "#ffffffff")),
        XmlNode("property", mapOf("name" to "size", "type" to "vec2", "value" to formatFloats(floatArrayOf(scene.width / 2f, scene.height / 2f)))),
        XmlNode("effect", mapOf("id" to "absent.backdrop")),
    ))
    val layer = Layer(node)
    edit { it.add(layer) }
    selectedId = layer.id
    effectIndex = -1
    panel = EditorPanel.Effects
    addOpen = false
}

fun EditorState.groupLayers(ids: Set<Long>, blend: String? = null, anchor: Pair<Float, Float>? = null) {
    val id = Layer.newId()
    val label = numbered(AppText.get(R.string.model_layer_group))
    edit { s -> s.grouped(ids, blend, id, label, sampleMs).let { g -> anchor?.let { (x, y) -> g.withAnchorAt(id, x, y) } ?: g } }
    if (scene.layer(id) == null) return
    MultiSelect.clear()
    selectedId = id
    panel = EditorPanel.Tools
}

suspend fun EditorState.groupLayersCentred(ids: Set<Long>, blend: String? = null) {
    val before = scene
    val boxes = ids.mapNotNull { engine.layerBounds(it, sampleMs) }
    if (scene.node !== before.node) return
    val anchor = if (boxes.isEmpty()) null else ((boxes.minOf { it[0] } + boxes.maxOf { it[2] }) / 2f) to ((boxes.minOf { it[1] } + boxes.maxOf { it[3] }) / 2f)
    groupLayers(ids, blend, anchor)
}

suspend fun EditorState.groupAsFrames(ids: Set<Long>) {
    val visual = scene.layers.filter { it.id in ids && it.canAnimate }.map { it.id }.toSet()
    if (visual.isEmpty()) return
    val before = scene
    val boxes = visual.mapNotNull { engine.layerBounds(it, sampleMs) }
    if (scene.node !== before.node) return
    val id = Layer.newId()
    val label = numbered(AppText.get(R.string.model_layer_group))
    edit { s ->
        val group = s.grouped(visual, null, id, label, sampleMs)
        (if (boxes.isEmpty()) group else group.withAnchorAt(id, (boxes.minOf { it[0] } + boxes.maxOf { it[2] }) / 2f, (boxes.minOf { it[1] } + boxes.maxOf { it[3] }) / 2f)).withFramesOf(id)
    }
    if (scene.layer(id) == null) return
    MultiSelect.clear()
    selectedId = id
    panel = EditorPanel.Frame
}

internal fun Scene.withFramesOf(id: Long): Scene = update(id) { group ->
    val inner = group.nested ?: return@update group
    val list = inner.layers
    var slot = -1
    val slots = list.indices.associate { i -> list[i].id to (if (i > 0 && list.isMask(i)) slot.coerceAtLeast(0) else ++slot) }
    val timed = slots.entries.fold(inner) { scene, (layer, at) -> scene.update(layer) { it.copy(node = it.node.with("startTime", "${scene.frameStart(at)}").with("endTime", "${scene.frameEnd(at)}")) } }
    group.copy(node = group.node.withChild("scene", timed.node.with("totalTime", "${timed.frameEnd(slot)}")).withChild("frame", XmlNode("frame", mapOf("value" to "0"))))
}

internal fun Scene.withAnchorAt(id: Long, x: Float, y: Float): Scene = update(id) { group ->
    val inner = group.nested ?: return@update group
    group.withTransform("location", x, y, group.location[2]).withTransform("pivot", x - inner.width / 2f, y - inner.height / 2f)
}

internal fun Scene.grouped(ids: Set<Long>, blend: String?, id: Long, label: String, atMs: Int? = null): Scene {
    val list = layers
    val chosen = list.filter { it.id in ids && it.kind != "camera" }.map { it.id }.toSet()
    if (chosen.isEmpty()) return this
    fun baseOf(i: Int) = list[(i - 1 downTo 0).first { !list.isMask(it) }].id
    val visual = list.filter { it.id in chosen && it.canAnimate }
    val masked = if (blend != null && visual.size > 1) visual.last().id else null
    val inside = chosen + list.indices.filter { i -> list.isMask(i) && list[i].kind != "camera" && baseOf(i) in chosen && baseOf(i) != masked }.map { list[it].id }
    val stranded = list.indices.filter { i -> list[i].id in inside && list.isMask(i) && baseOf(i) !in inside }
        .map { list[it].id }.toSet()
    val flat = layers.filter { it.id in inside && it.node["parent"]?.toLongOrNull().let { p -> p != null && p !in inside } }
        .fold(unparentChildrenOf(inside, atMs)) { acc, layer -> acc.update(layer.id) { acc.rebased(it, null, atMs ?: it.startTime) ?: it } }
    val members = flat.layers.filter { it.id in inside }
    val start = members.minOf { it.startTime }
    val end = members.maxOf { it.endTime }
    val top = members.last().id
    val nested = members.map { layer ->
        val shifted = layer.movedTo(layer.startTime - start).let { if (it.id in stranded) it.copy(node = it.node.with("clippingMask", null)) else it }
        (if (blend != null && layer.id == masked) shifted.withBlend(blend) else shifted).node
    }
    val attrs = linkedMapOf("id" to "$id", "label" to label, "startTime" to "$start", "endTime" to "$end")
    if (top in stranded) attrs["clippingMask"] = "true"
    val group = groupNode(attrs, nested, end - start)
    return Scene(flat.node.copy(children = flat.node.children.mapNotNull { node ->
        val layerId = if (node.name in Scene.LAYER_TAGS) Layer(node).id else null
        when (layerId) {
            top -> group
            in inside -> null
            else -> if (node["lookAt"]?.toLongOrNull() in inside) node.with("lookAt", "$id") else node
        }
    }))
}

fun EditorState.toggleClippingMask() {
    val layer = selected ?: return
    val on = layer.node["clippingMask"] == "true"
    editSelected { it.copy(node = it.node.with("clippingMask", if (on) null else "true")) }
}

fun EditorState.toggleIgnoreCamera() {
    val layer = selected ?: return
    val on = layer.node["ignoreCamera"] == "true"
    editSelected { it.copy(node = it.node.with("ignoreCamera", if (on) null else "true")) }
}

val EditorState.canIgnoreCamera: Boolean get() = selectedId?.let { id -> scene.layers.any { it.kind == "camera" } && scene.layers.any { it.id == id && it.kind != "camera" && it.kind != "light" && it.kind != "audio" } } == true

val EditorState.canClip: Boolean get() = selectedId?.let { id -> scene.layers.indexOfFirst { it.id == id } > 0 } == true

val TrackMatteModes: List<String> = listOf("", "alpha", "alpha-inv", "luma", "luma-inv")

fun Scene.trackMatteOf(layer: Layer): Layer? {
    if (layer.kind in setOf("camera", "light", "nullobj", "audio") || layer.node["clippingMask"] == "true") return null
    val list = layers
    val idx = list.indexOfFirst { it.id == layer.id }
    if (idx < 0) return null
    var end = idx + 1
    while (end < list.size && list[end].node["clippingMask"] == "true") end++
    if (end >= list.size) return null
    val candidate = list[end]
    if (candidate.kind in setOf("camera", "light", "nullobj", "audio") || candidate.node["clippingMask"] == "true") return null
    return candidate
}

val EditorState.canTrackMatte: Boolean get() = selected?.let { scene.trackMatteOf(it) != null || it.trackMatte.isNotEmpty() } == true

fun EditorState.setTrackMatte(mode: String) {
    val layer = selected ?: return
    if (mode.isNotEmpty() && scene.trackMatteOf(layer) == null) return
    editSelected { it.withTrackMatte(mode) }
}

fun EditorState.toggleLayerShy(id: Long? = selectedId) {
    val targetId = id ?: return
    val targetIds = if (MultiSelect.active && MultiSelect.ids.size > 1 && targetId in MultiSelect.ids) MultiSelect.ids else setOf(targetId)
    val shouldShy = targetIds.any { lid -> scene.layer(lid)?.shy == false }
    edit { s ->
        var next = s
        for (lid in targetIds) {
            next = next.update(lid) { it.withShy(shouldShy) }
        }
        next
    }
}

fun EditorState.toggleCollapseTransform(id: Long? = selectedId) {
    val target = (id ?: selectedId)?.let { scene.layer(it) }?.takeIf { it.isEditableGroup } ?: return
    val nextOn = !target.collapseTransform
    edit { it.update(target.id) { l -> l.withCollapseTransform(nextOn) } }
    hint(if (nextOn) R.string.collapse_transform_on else R.string.collapse_transform_off)
}

fun EditorState.toggleShyFilter() {
    shyActive = !shyActive
    hint(if (shyActive) R.string.timeline_shy_on else R.string.timeline_shy_off)
}

fun EditorState.toggleKeyframedFilter() {
    keyframedOnly = !keyframedOnly
    hint(if (keyframedOnly) R.string.timeline_keyframed_on else R.string.timeline_keyframed_off)
}

internal data class Place(val x: Float, val y: Float, val px: Float, val py: Float, val sx: Float, val sy: Float, val rot: Float, val z: Float = 0f) {
    fun part(name: String): FloatArray = when (name) {
        "location" -> floatArrayOf(x, y, z)
        "scale" -> floatArrayOf(sx, sy)
        else -> floatArrayOf(rot)
    }

    fun withPart(name: String, v: FloatArray): Place = when (name) {
        "location" -> copy(x = v[0], y = v[1], z = v[2])
        "scale" -> copy(sx = v[0], sy = v[1])
        else -> copy(rot = v[0])
    }
}

private val MOVED = listOf("location", "scale", "rotation")
private val PLACED = MOVED + "pivot" + "tilt"

private fun ownPlace(layer: Layer, timeMs: Int, fps: Int): Place {
    val at = layer.at(timeMs, fps)
    val loc = at.location
    val piv = at.pivot
    val scale = at.scale
    return Place(loc[0], loc[1], piv[0], piv[1], scale[0], scale[1], at.transform("rotation", 0f)[0], loc[2])
}

private val SAME = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)

private fun spin(axis: Int, degrees: Double): DoubleArray {
    val r = Math.toRadians(degrees)
    val c = cos(r)
    val s = sin(r)
    return when (axis) {
        0 -> doubleArrayOf(1.0, 0.0, 0.0, 0.0, c, -s, 0.0, s, c)
        1 -> doubleArrayOf(c, 0.0, s, 0.0, 1.0, 0.0, -s, 0.0, c)
        else -> doubleArrayOf(c, -s, 0.0, s, c, 0.0, 0.0, 0.0, 1.0)
    }
}

private fun mul(a: DoubleArray, b: DoubleArray) = DoubleArray(9) { i -> (0..2).sumOf { k -> a[i / 3 * 3 + k] * b[k * 3 + i % 3] } }

private fun DoubleArray.on(x: Double, y: Double, z: Double) = DoubleArray(3) { i -> this[3 * i] * x + this[3 * i + 1] * y + this[3 * i + 2] * z }

private fun DoubleArray.inverse() = DoubleArray(9) { this[it % 3 * 3 + it / 3] }

private fun turnOf(rot: Float, tilt: FloatArray) = mul(spin(2, rot.toDouble()), mul(spin(1, -tilt[1].toDouble()), spin(0, -tilt[0].toDouble())))

private class Pose(val place: Place, val turn: DoubleArray)

internal class ParentPull(private val scale: Int, private val scaleWeight: Float, private val rotate: Int, private val rotateWeight: Float) {
    private fun pulled(mode: Int, weight: Float, neutral: Float, parent: Float) = when (mode) { 1 -> neutral; 2 -> neutral + (parent - neutral) * weight; else -> parent }
    fun scale(parent: Float) = pulled(scale, scaleWeight, 1f, parent)
    fun rotation(parent: Float) = pulled(rotate, rotateWeight, 0f, parent)
}

internal fun Layer.pull(timeMs: Int, fps: Int): ParentPull? {
    val helper = effects.firstOrNull { it["id"] == "absent.parenthelper" && it["hidden"] != "true" } ?: return null
    val t = at(timeMs, fps).t
    fun value(name: String, fallback: Float) = helper.effectProperty(name)?.valueAt(t)?.finiteFloat() ?: fallback
    return ParentPull(value("scaleMode", 0f).roundToInt(), value("scaleWeight", 1f), value("rotateMode", 0f).roundToInt(), value("rotateWeight", 1f))
}

private fun lifted(p: Place, q: Pose?, pull: ParentPull? = null): Place {
    val o = q?.place ?: return p
    val v = q.turn.on((p.x * o.sx).toDouble(), (p.y * o.sy).toDouble(), p.z.toDouble())
    return Place((o.x + v[0]).toFloat(), (o.y + v[1]).toFloat(), p.px, p.py, p.sx * (pull?.scale(o.sx) ?: o.sx), p.sy * (pull?.scale(o.sy) ?: o.sy),
        p.rot + (pull?.rotation(o.rot) ?: o.rot), (o.z + v[2]).toFloat())
}

private fun lowered(w: Place, q: Pose?, pull: ParentPull? = null): Place? {
    val o = q?.place ?: return w
    val fx = pull?.scale(o.sx) ?: o.sx
    val fy = pull?.scale(o.sy) ?: o.sy
    if (o.sx == 0f || o.sy == 0f || fx == 0f || fy == 0f) return null
    val v = q.turn.inverse().on((w.x - o.x).toDouble(), (w.y - o.y).toDouble(), (w.z - o.z).toDouble())
    return Place((v[0] / o.sx).toFloat(), (v[1] / o.sy).toFloat(), w.px, w.py, w.sx / fx, w.sy / fy, w.rot - (pull?.rotation(o.rot) ?: o.rot), v[2].toFloat())
}

internal fun compose(p: Place, q: Place?, pull: ParentPull? = null): Place = lifted(p, q?.let { Pose(it, spin(2, it.rot.toDouble())) }, pull)

internal fun decompose(w: Place, q: Place, pull: ParentPull? = null): Place? = lowered(w, Pose(q, spin(2, q.rot.toDouble())), pull)

private fun euler(m: DoubleArray, near: Float): Pair<Float, FloatArray> {
    val locked = abs(m[6]) > 1 - 1e-9
    val b = asin((-m[6]).coerceIn(-1.0, 1.0))
    val a = Math.toDegrees(if (locked) atan2(-m[1], m[4]) else atan2(m[3], m[0]))
    val c = if (locked) 0.0 else atan2(m[7], m[8])
    return (a + 360 * Math.round((near - a) / 360)).toFloat() to floatArrayOf((-Math.toDegrees(c)).toFloat(), (-Math.toDegrees(b)).toFloat())
}

private fun nearestTurn(m: DoubleArray, tilt: FloatArray, rotation: Float): FloatArray {
    val (turn, lean) = euler(m, rotation)
    fun near(value: Float, to: Float) = value + 360f * ((to - value) / 360f).roundToInt()
    val from = floatArrayOf(tilt[0], tilt[1], rotation)
    return listOf(floatArrayOf(lean[0], lean[1], turn), floatArrayOf(lean[0] + 180f, 180f - lean[1], turn + 180f))
        .map { way -> FloatArray(3) { near(way[it], from[it]) } }.minBy { way -> (0..2).sumOf { abs(way[it] - from[it]).toDouble() } }
}

internal fun Scene.axesOf(layer: Layer, timeMs: Int): List<FloatArray> = pose(layer, timeMs).turn.let { m -> List(3) { i -> FloatArray(3) { m[3 * it + i].toFloat() } } }

internal fun Scene.turnedInSpace(layer: Layer, timeMs: Int, axis: Int, degrees: Float): Layer {
    if (layer.lookAt != null) return layer
    val now = pose(layer, timeMs)
    val own = turnOf(ownPlace(layer, timeMs, fps).rot, layer.at(timeMs, fps).tilt)
    val parent = mul(now.turn, own.inverse())
    val next = mul(parent.inverse(), mul(spin(axis, degrees.toDouble()), now.turn))
    val (x, y, z) = nearestTurn(next, layer.at(timeMs, fps).tilt, ownPlace(layer, timeMs, fps).rot)
    return layer.withTilt(x, y).withTransform("rotation", z)
}

private fun Scene.parentOf(layer: Layer): Layer? =
    layer.node["parent"]?.toLongOrNull()?.takeIf { it != layer.id }?.let { id -> layers.firstOrNull { it.id == id } }

internal fun Scene.lookTarget(camera: Layer): Layer? = camera.lookAt?.takeIf { it != camera.id }?.let(::layer)

internal fun Scene.lookTargets(camera: Layer): List<Layer> = layers.filter { l -> l.kind != "camera" && l.kind != "audio" && chain(l).none { it.id == camera.id } }

private fun Scene.aimedPose(camera: Layer, timeMs: Int, depth: Int): Pose? {
    val target = lookTarget(camera)?.takeIf { depth < 16 } ?: return null
    val to = place(target, timeMs, depth + 1)
    val here = camera.at(timeMs, fps)
    val tilt = here.tilt
    val own = ownPlace(camera, timeMs, fps)
    val (at, aim) = if (here.orbits) {
        val turn = if (here.orbitTurns) summedTurn(target, timeMs) else FloatArray(3)
        val (angle, height, far) = here.orbitPlace
        val side = Math.toRadians((angle + turn[1]).toDouble())
        val up = Math.toRadians((height + turn[0]).toDouble())
        own.copy(
            x = (to.x + far * cos(up) * sin(side)).toFloat(), y = (to.y - far * sin(up)).toFloat(), z = (to.z - far * cos(up) * cos(side)).toFloat(),
            rot = own.rot + turn[2],
        ) to floatArrayOf(height + turn[0], angle + turn[1])
    } else {
        val at = parentOf(camera)?.let { lifted(own, pose(it, timeMs, depth + 1), camera.pull(timeMs, fps)) } ?: own
        val (x, y, z) = listOf(to.x - at.x, to.y - at.y, to.z - at.z).map { it.toDouble() }
        val across = kotlin.math.hypot(x, z)
        at to if (kotlin.math.hypot(across, y) > 1e-4) floatArrayOf(Math.toDegrees(atan2(y, across)).toFloat(), Math.toDegrees(atan2(-x, z)).toFloat()) else FloatArray(2)
    }
    return Pose(at, mul(turnOf(0f, floatArrayOf(aim[0] + tilt[0], aim[1] + tilt[1])), spin(2, at.rot.toDouble())))
}

private fun Scene.summedTurn(layer: Layer, timeMs: Int): FloatArray = chain(layer).map { it.at(timeMs, fps) }.let { up ->
    floatArrayOf(up.map { it.tilt[0] }.sum(), up.map { it.tilt[1] }.sum(), up.map { it.transform("rotation", 0f)[0] }.sum())
}

fun Scene.withOrbitFromHere(id: Long, timeMs: Int): Scene {
    val camera = layer(id) ?: return this
    val target = lookTarget(camera) ?: return this
    if (camera.keyframes(CameraOrbit).isNotEmpty()) return update(id) { it.withOrbit(true) }
    val (angle, height, far) = orbitSpot(camera, target, place(camera, timeMs).let { floatArrayOf(it.x, it.y, it.z) }, timeMs)
    return update(id) { it.withOrbit(true).withSpot(angle, height, far) }
}

private fun Scene.orbitSpot(camera: Layer, target: Layer, at: FloatArray, timeMs: Int): FloatArray {
    val to = place(target, timeMs)
    val turn = if (camera.orbitTurns) summedTurn(target, timeMs) else FloatArray(3)
    val (x, y, z) = listOf(at[0] - to.x, at[1] - to.y, at[2] - to.z).map { it.toDouble() }
    val across = kotlin.math.hypot(x, z)
    val height = Math.toDegrees(atan2(-y, across)).toFloat() - turn[0]
    val angle = if (across > 1e-4) Math.toDegrees(atan2(x, -z)).toFloat() - turn[1] else 0f
    return floatArrayOf(angle, height, kotlin.math.hypot(across, y).toFloat())
}

fun Scene.withOrbitTurning(id: Long, on: Boolean, timeMs: Int): Scene {
    val camera = layer(id) ?: return this
    val target = lookTarget(camera)
    val place = camera.element(CameraOrbit)
    if (target == null || place == null || on == camera.orbitTurns) return update(id) { it.withOrbitTurns(on) }
    val turn = summedTurn(target, timeMs).map { if (on) -it else it }
    val next = camera.withOrbitTurns(on).withElement(CameraOrbit, place.movedBy(floatArrayOf(turn[1], turn[0], 0f)))
    return update(id) { next.copy(node = next.node.shifted("rotation", floatArrayOf(turn[2]))) }
}

internal fun Scene.steered(layer: Layer, from: FloatArray, dx: Float, dy: Float, dz: Float, ownAxes: Boolean): FloatArray = when {
    layer.orbits -> floatArrayOf(from[0] + dx * ORBIT_PER_DP, from[1] - dy * ORBIT_PER_DP, from[2] * kotlin.math.exp(-dz * 0.004f))
    ownAxes -> {
        val tilt = if (layer.kind != "camera" || depthOrder) layer.tilt else FloatArray(2)
        val step = turnOf(layer.transform("rotation", 0f)[0], tilt).on(dx.toDouble(), dy.toDouble(), dz.toDouble())
        FloatArray(3) { from[it] + step[it].toFloat() }
    }
    else -> floatArrayOf(from[0] + dx, from[1] + dy, from[2] + dz)
}

private const val ORBIT_PER_DP = 0.5f

internal fun Scene.place(layer: Layer, timeMs: Int, depth: Int = 0): Place {
    aimedPose(layer, timeMs, depth)?.let { return it.place }
    val parent = parentOf(layer)?.takeIf { depth < 16 } ?: return ownPlace(layer, timeMs, fps)
    if (parent.lookAt != null) return lifted(ownPlace(layer, timeMs, fps), pose(parent, timeMs, depth + 1), layer.pull(timeMs, fps))
    return compose(ownPlace(layer, timeMs, fps), place(parent, timeMs, depth + 1), layer.pull(timeMs, fps))
}

private fun Scene.pose(layer: Layer, timeMs: Int, depth: Int = 0): Pose {
    aimedPose(layer, timeMs, depth)?.let { return it }
    val own = ownPlace(layer, timeMs, fps)
    val turn = turnOf(own.rot, layer.at(timeMs, fps).tilt)
    val parent = parentOf(layer)?.takeIf { depth < 16 }?.let { pose(it, timeMs, depth + 1) } ?: return Pose(own, turn)
    val pull = layer.pull(timeMs, fps)
    return Pose(lifted(own, parent, pull), mul(parent.pulled(pull), turn))
}

private fun Pose.pulled(pull: ParentPull?) = if (pull == null) turn else mul(spin(2, (pull.rotation(place.rot) - place.rot).toDouble()), turn)

internal fun Scene.screenStepToOwn(layer: Layer, timeMs: Int): (Float, Float) -> Pair<Float, Float> {
    if (parentOf(layer) == null) return { x, y -> x to y }
    val base = place(layer, timeMs)
    val ux = place(layer.copy(node = layer.node.shifted("location", floatArrayOf(1f, 0f))), timeMs)
    val uy = place(layer.copy(node = layer.node.shifted("location", floatArrayOf(0f, 1f))), timeMs)
    val a = ux.x - base.x
    val c = ux.y - base.y
    val b = uy.x - base.x
    val d = uy.y - base.y
    val det = a * d - b * c
    if (!det.isFinite() || kotlin.math.abs(det) < 1e-6f) return { x, y -> x to y }
    return { x, y -> (d * x - b * y) / det to (a * y - c * x) / det }
}

internal fun Scene.chain(layer: Layer?): List<Layer> = generateSequence(layer) { parentOf(it) }.take(17).toList()

internal fun Layer.moves(): Boolean = PLACED.any { node.child("transform")?.child(it)?.isKeyframed == true }

private fun XmlNode.withMoved(name: String, element: XmlNode): XmlNode =
    withChild("transform", (child("transform") ?: XmlNode("transform")).withChild(name, element))

private fun XmlNode.movedBy(by: FloatArray): XmlNode {
    fun moved(text: String?) = formatFloats(floats(text, FloatArray(by.size)).copyOf(by.size).also { v -> for (i in by.indices) v[i] += by[i] })
    return if (isKeyframed) withKeyframes(keyframes.map { it.copy(v = moved(it.v)) }) else with("value", moved(this["value"]))
}

private fun XmlNode.shifted(name: String, by: FloatArray): XmlNode {
    if (name == "tilt" && PropRef.TiltAxes.any { child("transform")?.child(it.name) != null }) {
        return PropRef.TiltAxes.foldIndexed(this) { i, acc, ref ->
            val el = acc.child("transform")?.child(ref.name) ?: XmlNode(ref.name, linkedMapOf("value" to "0.000000"))
            val d = by.getOrElse(i) { 0f }
            if (d == 0f && acc.child("transform")?.child(ref.name) == null) acc else acc.withMoved(ref.name, el.movedBy(floatArrayOf(d)))
        }
    }
    return withMoved(name, (child("transform")?.child(name) ?: XmlNode(name)).movedBy(by))
}

private fun Layer.withCombinedLocation(): Layer {
    if (!hasSplitLocation) return this
    val transform = node.child("transform")
    val axisNodes = PropRef.LocationAxes.mapNotNull { transform?.child(it.name) }
    val times = axisNodes.flatMap { it.keyframes }.map { it.t }.sorted().distinct()
    val merged = if (times.isEmpty()) {
        XmlNode("location", linkedMapOf("value" to formatFloats(location)))
    } else {
        XmlNode("location").withKeyframes(times.map { kt ->
            val sampled = copy(t = kt)
            val ease = axisNodes.firstNotNullOfOrNull { n -> n.keyframes.firstOrNull { abs(it.t - kt) <= 1e-5f }?.e }
            Keyframe(kt, formatFloats(sampled.location), ease)
        })
    }
    val cleared = PropRef.LocationAxes.fold(this) { acc, r -> acc.removeTransform(r.name) }
    return cleared.copy(node = cleared.node.withMoved("location", merged))
}

private fun Layer.converted(own: Place, convert: (Place) -> Place?): Layer? {
    val prepared = withCombinedLocation()
    val transform = prepared.node.child("transform")
    var out = prepared.node
    for (name in MOVED) {
        val element = transform?.child(name) ?: XmlNode(name)
        val keys = element.keyframes
        out = out.withMoved(name, if (keys.isEmpty()) {
            element.copy(children = element.children.filterNot { it.name == "kf" }).with("value", formatFloats((convert(own) ?: return null).part(name)))
        } else {
            val defaults = own.part(name).let { d -> if (name == "scale") floatArrayOf(1f, 1f) else FloatArray(d.size) }
            element.withKeyframes(keys.map { k -> k.copy(v = formatFloats((convert(own.withPart(name, floats(k.v, defaults))) ?: return null).part(name))) })
        })
    }
    return copy(node = out)
}

internal fun Layer.rebaked(changing: Boolean, outerTimes: List<Int>, fps: Int, convert: (Place, Int) -> Place?): Layer? {
    val transform = node.child("transform")
    fun element(name: String) = transform?.child(name) ?: XmlNode(name)
    fun plain(name: String, v: FloatArray) = element(name).copy(children = element(name).children.filterNot { it.name == "kf" }).with("value", formatFloats(v))
    var out = node
    if (!changing && transform?.child("pivot")?.isKeyframed != true) return converted(ownPlace(this, startTime, fps)) { convert(it, startTime) }
    val length = (endTime - startTime).coerceAtLeast(1)
    val marks = (listOf(startTime, endTime) + keyframeTimes() + outerTimes).filter { it in startTime..endTime }.toSortedSet().toList()
    val frames = generateSequence(((startTime.toLong() * fps) / 1000).toInt()) { it + 1 }
        .map { ((2L * it + 1) * 500 / fps).toInt() }.dropWhile { it < startTime }.takeWhile { it <= endTime }.toList()
    val samples = HashMap<Int, Place>()
    for (ms in marks) samples[ms] = convert(ownPlace(this, ms, fps), ms) ?: return null
    val keys = MOVED.associateWith { name -> element(name).keyframes.associateBy { timeOf(it.t) } }
    fun curve(name: String, a: Int, b: Int): Boolean? {
        val own = keys.getValue(name)
        val before = own.keys.filter { it <= a }.maxOrNull() ?: return null
        val after = own.keys.filter { it >= b }.minOrNull() ?: return null
        if (Easing.parse(own.getValue(after).e).isLinear) return null
        return before == a && after == b
    }
    val probes = listOf(Place(0f, 0f, 0f, 0f, 1f, 1f, 0f), Place(97f, -53f, 11f, 7f, 1.7f, 0.6f, 33f, 5f))
    val pivotMoves = transform?.child("pivot")?.isKeyframed == true
    val calm = marks.zipWithNext().associateWith { (a, b) ->
        !pivotMoves && probes.all { p -> convert(p, a)?.let { ref -> (frames.filter { it > a && it < b } + b).all { convert(p, it) == ref } } == true }
    }
    for ((segment, quiet) in calm) {
        val (a, b) = segment
        if (quiet && MOVED.none { curve(it, a, b) == false }) continue
        for (ms in frames) if (ms > a && ms < b && ms !in samples) samples[ms] = convert(ownPlace(this, ms, fps), ms) ?: return null
    }
    for (name in MOVED) {
        fun v(ms: Int) = samples.getValue(ms).part(name)
        val own = keys.getValue(name)
        val kept = marks.toMutableList()
        val eased = HashSet<Int>()
        for ((segment, quiet) in calm) {
            val (a, b) = segment
            val clean = curve(name, a, b)
            if (quiet && clean != false) {
                if (clean == true) eased += b
                continue
            }
            val inside = frames.filter { it > a && it < b }
            val bent = inside.any { ms ->
                val u = (ms - a).toFloat() / (b - a)
                v(ms).indices.any { i -> abs(v(ms)[i] - (v(a)[i] + (v(b)[i] - v(a)[i]) * u)) > 1e-3f * max(1f, abs(v(ms)[i])) }
            }
            if (bent) kept += inside
        }
        val first = v(startTime)
        out = out.withMoved(name, if (kept.all { v(it).contentEquals(first) }) plain(name, first)
            else element(name).withKeyframes(kept.sorted().map { ms ->
                val source = own[ms]
                Keyframe((ms - startTime).toFloat() / length, formatFloats(v(ms)), source?.e?.takeIf { ms in eased }, source?.gen, source?.extra.orEmpty())
            }))
    }
    return copy(node = out)
}

internal fun Scene.rebased(layer: Layer, parentId: Long?, atMs: Int = layer.startTime): Layer? {
    val base = Layer(layer.node)
    val ms = atMs.coerceIn(base.startTime, base.endTime)
    val from = parentOf(base)?.let { pose(it, ms) }
    val to = parentId?.let { id -> layers.firstOrNull { it.id == id } }?.let { pose(it, ms) }
    val own = ownPlace(base, ms, fps)
    val tilt = base.at(ms, fps).tilt
    val pull = base.pull(ms, fps)
    val world = lowered(lifted(own, from, pull), to, pull) ?: return null
    val turn = mul((to?.pulled(pull) ?: SAME).inverse(), from?.pulled(pull) ?: SAME)
    val flat = abs(turn[2]) + abs(turn[5]) + abs(turn[6]) + abs(turn[7]) < 1e-9
    val (rot, tilted) = if (flat) world.rot to tilt else euler(mul(turn, turnOf(own.rot, tilt)), world.rot)
    val moved = base.converted(own) { p -> lowered(lifted(p, from, pull), to, pull)?.copy(rot = p.rot + rot - own.rot) } ?: return null
    val node = if (tilted.contentEquals(tilt)) moved.node else moved.node.shifted("tilt", floatArrayOf(tilted[0] - tilt[0], tilted[1] - tilt[1]))
    return Layer(node.with("parent", parentId?.toString()))
}

internal fun Scene.flattened(layer: Layer): Layer? {
    val old = parentOf(layer)
    val outer = chain(old)
    val base = Layer(layer.node)
    if (old == null) return base.copy(node = base.node.with("parent", null))
    fun lift(own: Place, ms: Int): Pair<Place, FloatArray> {
        val from = pose(old, ms)
        val pull = base.pull(ms, fps)
        val ownTilt = base.at(ms, fps).tilt
        val world = lifted(own, from, pull)
        val turn = from.pulled(pull)
        val flat = abs(turn[2]) + abs(turn[5]) + abs(turn[6]) + abs(turn[7]) < 1e-9
        val (rot, tilted) = if (flat) world.rot to ownTilt else euler(mul(turn, turnOf(own.rot, ownTilt)), world.rot)
        return world.copy(rot = rot) to tilted
    }
    val parentMoves = outer.any { it.moves() }
    val moved = base.rebaked(parentMoves, outer.flatMap { it.keyframeTimes() }, fps) { own, ms -> lift(own, ms).first } ?: return null
    val hasTilt = outer.any { it.at(it.startTime, fps).tilt.any { v -> v != 0f } || it.node.child("transform")?.child("tilt")?.isKeyframed == true }
    if (!hasTilt) return moved.copy(node = moved.node.with("parent", null))
    val transform = base.node.child("transform")
    val element = transform?.child("tilt") ?: XmlNode("tilt")
    fun plain(v: FloatArray) = element.copy(children = element.children.filterNot { it.name == "kf" }).with("value", formatFloats(v))
    val varying = parentMoves || transform?.child("pivot")?.isKeyframed == true || transform?.child("tilt")?.isKeyframed == true || transform?.child("rotation")?.isKeyframed == true
    val tiltNode = if (!varying) {
        plain(lift(ownPlace(base, base.startTime, fps), base.startTime).second)
    } else {
        val start = base.startTime
        val end = base.endTime
        val length = (end - start).coerceAtLeast(1)
        val marks = (listOf(start, end) + base.keyframeTimes() + outer.flatMap { it.keyframeTimes() }).filter { it in start..end }.toSortedSet().toList()
        val frames = generateSequence(((start.toLong() * fps) / 1000).toInt()) { it + 1 }
            .map { ((2L * it + 1) * 500 / fps).toInt() }.dropWhile { it < start }.takeWhile { it <= end }.toList()
        val samples = (marks + frames).toSortedSet().associateWith { ms -> lift(ownPlace(base, ms, fps), ms).second }
        val kept = marks.toMutableList()
        for ((a, b) in marks.zipWithNext()) {
            val inside = frames.filter { it > a && it < b }
            val bent = inside.any { ms ->
                val u = (ms - a).toFloat() / (b - a)
                val va = samples.getValue(a)
                val vb = samples.getValue(b)
                val vm = samples.getValue(ms)
                vm.indices.any { i -> abs(vm[i] - (va[i] + (vb[i] - va[i]) * u)) > 1e-3f * max(1f, abs(vm[i])) }
            }
            if (bent) kept += inside
        }
        val first = samples.getValue(start)
        if (kept.all { samples.getValue(it).contentEquals(first) }) plain(first)
        else element.withKeyframes(kept.sorted().map { ms -> Keyframe((ms - start).toFloat() / length, formatFloats(samples.getValue(ms))) })
    }
    return moved.copy(node = moved.node.withMoved("tilt", tiltNode).with("parent", null))
}

private fun Scene.localLocation(layer: Layer, timeMs: Int, change: (x: Float, y: Float) -> Pair<Float, Float>): Pair<Float, Float>? {
    val world = place(layer, timeMs)
    val (x, y) = change(world.x, world.y)
    val parent = chain(layer).getOrNull(1) ?: return x to y
    return decompose(world.copy(x = x, y = y), place(parent, timeMs))?.let { it.x to it.y }
}

internal fun Scene.withWorldLocation(layer: Layer, timeMs: Int, change: (x: Float, y: Float) -> Pair<Float, Float>): Layer {
    val (x, y) = localLocation(layer, timeMs, change) ?: return layer
    return layer.withTransform("location", x, y, layer.location[2])
}

internal fun Scene.standing(layer: Layer, timeMs: Int): FloatArray = pose(layer, timeMs).place.let { floatArrayOf(it.x, it.y, it.z) }

private fun Scene.ownStep(layer: Layer, timeMs: Int, by: FloatArray): FloatArray? {
    val up = chain(layer).getOrNull(1)?.let { pose(it, timeMs) } ?: return by
    if (up.place.sx == 0f || up.place.sy == 0f) return null
    val own = up.turn.inverse().on(by[0].toDouble(), by[1].toDouble(), by[2].toDouble())
    return floatArrayOf((own[0] / up.place.sx).toFloat(), (own[1] / up.place.sy).toFloat(), own[2].toFloat())
}

internal fun Scene.steppedInSpace(layer: Layer, timeMs: Int, by: FloatArray): Layer {
    val target = if (layer.orbits) lookTarget(layer) else null
    if (target != null) {
        val from = layer.orbitPlace
        val (angle, height) = orbitSpot(layer, target, standing(layer, timeMs).also { at -> for (i in 0..2) at[i] += by[i] }, timeMs)
        return layer.withSpot(angle + 360f * ((from[0] - angle) / 360f).roundToInt(), height, from[2])
    }
    val step = ownStep(layer, timeMs, by) ?: return layer
    val at = layer.location
    return layer.withTransform("location", at[0] + step[0], at[1] + step[1], at[2] + step[2])
}

internal fun Scene.slidOnItsPlane(layer: Layer, timeMs: Int, x: Float, y: Float): Layer =
    steppedInSpace(layer, timeMs, pose(layer, timeMs).turn.on(x.toDouble(), y.toDouble(), 0.0).let { v -> FloatArray(3) { v[it].toFloat() } })

internal fun Scene.viewedCamera(timeMs: Int): Layer? =
    layers.lastOrNull { it.kind == "camera" && it.activeAt(timeMs) } ?: layers.firstOrNull { it.kind == "camera" && !it.hidden }

internal fun Scene.cameraDragged(layer: Layer, timeMs: Int, dx: Float, dy: Float, zoom: Float, throughLens: Boolean): Layer {
    if (layer.orbits) {
        val turn = (if (throughLens) -180f else 180f) / max(width, height)
        val at = layer.at(timeMs, fps).orbitPlace
        return layer.withSpot(at[0] + dx * turn, at[1] - dy * turn, if (zoom > 0f) at[2] / zoom else at[2])
    }
    val (mx, my) = if (!throughLens) dx to dy else {
        val world = place(layer, timeMs)
        val reach = -max(-world.z, 1f) / cameraZoomOf(layer.at(timeMs, fps).cameraFov, max(width, height))
        val turn = Math.toRadians(world.rot.toDouble())
        ((dx * cos(turn) - dy * sin(turn)) * reach).toFloat() to ((dx * sin(turn) + dy * cos(turn)) * reach).toFloat()
    }
    val moved = if (mx != 0f || my != 0f) withWorldLocation(layer, timeMs) { x, y -> x + mx to y + my } else layer
    return if (zoom != 1f) moved.withCameraFrameScaled(if (throughLens) 1f / zoom else zoom) else moved
}

internal fun Scene.unparentChildrenOf(ids: Set<Long>, atMs: Int? = null): Scene =
    layers.filter { it.id !in ids && it.node["parent"]?.toLongOrNull() in ids }
        .fold(this) { acc, child -> acc.update(child.id) { acc.rebased(it, null, atMs ?: it.startTime) ?: it } }

fun EditorState.setParent(parentId: Long?) {
    val layer = selected ?: return
    if (parentId == layer.id) return
    val old = layer.node["parent"]?.toLongOrNull()
    if (old == parentId) return
    var walk = parentId
    var guard = 0
    while (walk != null && guard++ < 32) {
        if (walk == layer.id) return
        walk = scene.layer(walk)?.node?.get("parent")?.toLongOrNull()
    }
    val next = scene.rebased(layer, parentId, sampleMs) ?: return
    editSelected { next }
}

internal fun Scene.parented(ids: Collection<Long>, parentId: Long?, atMs: Int? = null): Pair<Scene, Int> {
    var skipped = 0
    val chosen = ids.filter { it != parentId }.mapNotNull { layer(it) }.sortedBy { chain(it).size }
    val next = chosen.fold(this) { acc, picked ->
        val layer = acc.layer(picked.id) ?: return@fold acc
        if (layer.node["parent"]?.toLongOrNull() == parentId) return@fold acc
        if (parentId != null && acc.chain(acc.layer(parentId)).any { it.id == layer.id }) {
            skipped++
            return@fold acc
        }
        val moved = acc.rebased(layer, parentId, atMs ?: layer.startTime) ?: return@fold acc
        acc.update(layer.id) { moved }
    }
    return next to skipped
}

fun EditorState.setParentOfChosen(parentId: Long?): Int {
    val (next, skipped) = scene.parented(MultiSelect.ids, parentId, sampleMs)
    if (next.node !== scene.node) edit { next }
    return skipped
}

suspend fun EditorState.alignSelection(edge: Int) {
    val document = scene
    val at = sampleMs
    val layers = MultiSelect.ids.mapNotNull { scene.layer(it) }
    val bounds = layers.mapNotNull { l -> engine.layerBounds(l.id, at)?.let { l to it } }
    if (bounds.isEmpty() || scene.node !== document.node) return
    val horizontal = edge < 3
    val lo = if (bounds.size == 1) 0f else bounds.minOf { (_, b) -> if (horizontal) b[0] else b[1] }
    val hi = if (bounds.size == 1) (if (horizontal) scene.width else scene.height).toFloat() else bounds.maxOf { (_, b) -> if (horizontal) b[2] else b[3] }
    val moves = bounds.map { (l, b) ->
        val from = if (horizontal) b[0] else b[1]
        val to = if (horizontal) b[2] else b[3]
        l to when (edge % 3) { 0 -> lo - from; 1 -> (lo + hi) / 2 - (from + to) / 2; else -> hi - to }
    }
    edit { it.shiftedInWorld(moves, horizontal, at) }
}

internal fun Scene.shiftedInWorld(moves: List<Pair<Layer, Float>>, horizontal: Boolean, timeMs: Int): Scene =
    moves.sortedBy { (l, _) -> chain(l).size }.fold(this) { acc, (l, d) ->
        val w = place(layer(l.id) ?: return@fold acc, timeMs)
        acc.update(l.id, timeMs) { layer -> acc.withWorldLocation(layer, timeMs) { _, _ -> if (horizontal) w.x + d to w.y else w.x to w.y + d } }
    }

private val NotPlaced = setOf("camera", "light", "audio")

private fun Scene.leaders(ids: Set<Long>): List<Layer> = layers.filter { l -> l.id in ids && l.kind !in NotPlaced && chain(l).drop(1).none { it.id in ids } }

internal fun Scene.middleOf(ids: Set<Long>, timeMs: Int): FloatArray? =
    leaders(ids).map { standing(it, timeMs) }.takeIf { it.isNotEmpty() }?.let { all -> FloatArray(3) { i -> all.map { it[i] }.average().toFloat() } }

internal fun Scene.steppedTogether(ids: Set<Long>, timeMs: Int, about: FloatArray, factor: Float, by: FloatArray): Scene =
    updateAll(leaders(ids).mapTo(HashSet()) { it.id }, timeMs) { layer ->
        val at = standing(layer, timeMs)
        val step = ownStep(layer, timeMs, FloatArray(3) { (at[it] - about[it]) * (factor - 1f) + by[it] }) ?: FloatArray(3)
        val moved = layer.node.mapTransform("location") { v -> for (i in 0..2) v[i] += step[i] }
        layer.copy(node = if (factor == 1f) moved else moved.mapTransform("scale") { v -> v[0] *= factor; v[1] *= factor })
    }

internal fun Scene.movedTogether(ids: Set<Long>, timeMs: Int, aboutX: Float, aboutY: Float, factor: Float, dx: Float, dy: Float): Scene =
    updateAll(leaders(ids).mapTo(HashSet()) { it.id }, timeMs) { layer ->
        val from = layer.location
        val (toX, toY) = localLocation(layer, timeMs) { x, y -> aboutX + (x - aboutX) * factor + dx to aboutY + (y - aboutY) * factor + dy } ?: (from[0] to from[1])
        val moved = layer.copy(node = layer.node.mapTransform("location") { v -> v[0] += toX - from[0]; v[1] += toY - from[1] })
        if (factor == 1f) moved else moved.copy(node = moved.node.mapTransform("scale") { v -> v[0] *= factor; v[1] *= factor })
    }

suspend fun EditorState.distributeSelection(horizontal: Boolean) {
    val document = scene
    val at = sampleMs
    val items = MultiSelect.ids.mapNotNull { scene.layer(it) }.mapNotNull { l -> engine.layerBounds(l.id, at)?.let { l to it } }
        .sortedBy { (_, b) -> if (horizontal) b[0] else b[1] }
    if (items.size < 3 || scene.node !== document.node) return
    fun from(b: FloatArray) = if (horizontal) b[0] else b[1]
    fun to(b: FloatArray) = if (horizontal) b[2] else b[3]
    val gap = (to(items.last().second) - from(items.first().second) - items.sumOf { (to(it.second) - from(it.second)).toDouble() }.toFloat()) / (items.size - 1)
    var cursor = to(items.first().second) + gap
    val moves = items.drop(1).dropLast(1).map { (l, b) ->
        val d = cursor - from(b)
        cursor += to(b) - from(b) + gap
        l to d
    }
    edit { it.shiftedInWorld(moves, horizontal, at) }
}

fun EditorState.alignClipTimes(mode: Int) {
    val layers = chosenLayers.sortedBy { it.startTime }
    if (layers.size < 2 || mode == 1 && layers.size < 3) return
    val first = layers.first().startTime
    val last = layers.maxOf { it.endTime }
    val lastStart = layers.last().startTime
    val starts = layers.mapIndexed { index, layer ->
        layer.id to when (mode) {
            0 -> first
            2 -> last - (layer.endTime - layer.startTime)
            else -> first + (lastStart - first).toLong().times(index).div(layers.lastIndex).toInt()
        }
    }.toMap()
    edit { s -> layers.fold(s) { acc, layer -> acc.update(layer.id) { acc.movedClip(it, starts.getValue(layer.id), keepEnd = mode == 2) } } }
}

private class BlockMove(val scene: java.lang.ref.WeakReference<app.absentmotion.model.XmlNode>, val end: Boolean, val frame: Int, val selection: Long)

private var lastBlockMove: BlockMove? = null

fun EditorState.moveClipEdges(end: Boolean, extend: Boolean) {
    val ids = chosenLayers.map { it.id }
    val again = lastBlockMove?.let { it.scene.get() === scene.node && it.end == end && it.frame == frame && it.selection == MultiSelect.revision } == true
    lastBlockMove = null
    if (extend || ids.size < 2 || again) {
        edit { it.withClipEdgesAt(ids, frame, end, extend) }
        return
    }
    val block = scene.withBlockAt(ids, frame, end)
    val lined = scene.withClipEdgesAt(ids, frame, end, false)
    edit { block }
    if (block == lined) return
    lastBlockMove = BlockMove(java.lang.ref.WeakReference(scene.node), end, frame, MultiSelect.revision)
    hint(R.string.history_line_up_hint)
}

internal fun Scene.withoutGaps(): Scene? {
    val clusters = ArrayList<MutableList<Layer>>()
    var end = Int.MIN_VALUE
    for (layer in layers.sortedBy { it.startTime }) {
        if (clusters.isEmpty() || layer.startTime > end) { clusters += mutableListOf(layer); end = layer.endTime + 1 }
        else { clusters.last() += layer; end = maxOf(end, layer.endTime + 1) }
    }
    if (clusters.size < 2) return null
    var cursor = clusters[0].maxOf { it.endTime } + 1
    var next = this
    var moved = false
    for (cluster in clusters.drop(1)) {
        val delta = if (cluster.any { it.timingLocked }) 0 else cursor - cluster.minOf { it.startTime }
        if (delta != 0) { moved = true; for (layer in cluster) next = next.update(layer.id) { next.movedClip(it, it.startTime + delta) } }
        cursor = cluster.maxOf { it.endTime } + 1 + delta
    }
    return next.takeIf { moved }
}

internal fun Scene.inARow(ids: List<Long>): Scene {
    var cursor = ids.firstNotNullOfOrNull { layer(it) }?.startTime ?: return this
    return ids.fold(this) { acc, id ->
        val layer = acc.layer(id) ?: return@fold acc
        val next = if (layer.startTime == cursor) acc else acc.update(id) { acc.movedClip(it, cursor) }
        cursor = (next.layer(id) ?: layer).endTime + 1
        next
    }
}

fun EditorState.removeEmptyGaps(): Boolean {
    val closed = scene.withoutGaps() ?: return false
    edit { closed }
    return true
}

val EditorState.hasEmptyGaps: Boolean get() = scene.withoutGaps() != null

internal fun Scene.withBlockAt(ids: List<Long>, frame: Int, end: Boolean): Scene {
    val chosen = layers.filter { it.id in ids }
    if (chosen.isEmpty()) return this
    val shift = frameStart(frame) - if (end) chosen.maxOf { it.endTime } else chosen.minOf { it.startTime }
    return chosen.fold(this) { acc, layer -> acc.update(layer.id) { movedClip(layer, layer.startTime + shift, keepEnd = end) } }
}

internal fun Scene.withEndsAt(ids: List<Long>, frame: Int, sampleMs: Int): Scene =
    (withTrims(ids, frame, sampleMs, false) ?: this).withClipEdgesAt(ids, frame, end = true, extend = true)

internal fun Scene.endShifts(ids: List<Long>, frame: Int, sampleMs: Int): List<Int> {
    val ended = withEndsAt(ids, frame, sampleMs)
    return ids.mapNotNull { id -> layer(id)?.let { (ended.layer(id)?.endTime ?: it.endTime) - it.endTime } }
}

fun EditorState.endChosenAtPlayhead() {
    val ids = chosenLayers.map { it.id }
    edit { it.withEndsAt(ids, frame, sampleMs) }
}

internal fun Scene.withClipEdgesAt(ids: List<Long>, frame: Int, end: Boolean, extend: Boolean): Scene {
    val target = if (end && extend) frameEnd(frame) else frameStart(frame)
    return ids.fold(this) { acc, id ->
        val layer = acc.layer(id) ?: return@fold acc
        when {
            !extend -> acc.update(id) { movedClip(it, if (end) target - (it.endTime - it.startTime) else target, keepEnd = end) }
            end && target > layer.endTime && showsAnyFrame(layer.startTime, target) -> acc.withClip(id, acc.withEdgeMotions(layer, acc.trimmedClip(layer, layer.startTime, target)))
            !end && target < layer.startTime && showsAnyFrame(target, layer.endTime) -> acc.withClip(id, acc.withEdgeMotions(layer, acc.trimmedClip(layer, target, layer.endTime)))
            else -> acc
        }
    }
}

internal fun Scene.selectedCuts(ids: Set<Long>): List<Pair<Long, Long>> {
    val chosen = layers.filter { it.id in ids }.sortedWith(compareBy<Layer> { it.startTime }.thenBy { it.endTime }.thenBy { it.id })
    val near = (1000 / fps.coerceAtLeast(1)).coerceAtLeast(1)
    return chosen.zipWithNext().mapNotNull { (a, b) ->
        (a.id to b.id).takeIf { b.startTime.toLong() <= a.endTime.toLong() + near && cutBetween(a.id, b.id) != null }
    }
}

internal fun Scene.animateLayers(ids: Set<Long>, slot: MotionSlot, motionId: String?, ms: Int): Scene =
    layers.filter { it.id in ids && it.canAnimate }.fold(this) { scene, layer -> scene.withAnimation(layer.id, slot, motionId, ms) }

internal fun Scene.transitionCuts(cuts: List<Pair<Long, Long>>, kind: TransitionKind?, ms: Int): Scene =
    cuts.fold(this) { scene, (a, b) -> scene.withTransition(a, b, kind, ms).scene }

internal fun Scene.stretchedTiming(ids: Set<Long>, percent: Int): Scene {
    val chosen = layers.filter { it.id in ids && it.endTime > it.startTime }.sortedBy { it.startTime }
    if (chosen.isEmpty() || percent == 100) return this
    val k = percent / 100.0
    val anchor = chosen.first().startTime
    fun frameOf(ms: Int) = ((anchor + (ms - anchor) * k) * fps / 1000).roundToInt()
    fun scaled(v: Int) = (v * k).roundToInt()
    val frames = chosen.associateTo(HashMap()) { l -> frameOf(l.startTime).let { s -> l.id to (s to maxOf(frameOf(l.endTime + 1), s + 1)) } }
    for (a in chosen) {
        val b = a.motion(MotionSlot.Out)?.takeIf { it.transition }?.partner?.takeIf { it in frames && cutBetween(a.id, it) != null } ?: continue
        val (aStart, aEnd) = frames.getValue(a.id)
        val (bStart, bEnd) = frames.getValue(b)
        val start = maxOf(bStart, aStart + 1)
        frames[b] = start to maxOf(bEnd, aEnd + 1, start + 1)
    }
    return chosen.fold(this) { scene, chosenLayer -> scene.update(chosenLayer.id) { l ->
        val (s, e) = frames.getValue(l.id)
        val start = frameStart(s)
        var end = frameStart(e) - 1
        val media = (l.kind == "audio" || l.mediaFill?.video == true) && !l.remapped
        if (media && l.node.child("speedMap")?.isKeyframed != true) {
            val timing = VideoTiming(l)
            val span = timing.mediaMs((l.endTime - l.startTime).toDouble()) - timing.mediaMs(0.0)
            end = start + (end - start).toDouble().coerceIn(span / FASTEST_SPEED, span / SLOWEST_SPEED).roundToInt()
        }
        var n = if (media) l.retimedVideo(start, end).node else l.node.with("startTime", "$start").with("endTime", "$end")
        val method = l.nested?.retime
        val pinned = n["retimeLength"]?.toIntOrNull()
        if (method != null && pinned != null) n = n.with("retimeLength", "${scaled(pinned)}")
        if (method == "off" || method?.endsWith("stretch") == true || method != null && pinned != null) {
            n["inTime"]?.toIntOrNull()?.let { n = n.with("inTime", "${scaled(it)}") }
        }
        if (method == "off") {
            fun slower(v: String?) = v?.finiteDouble()?.let { formatFloats(floatArrayOf((it / k).toFloat())) } ?: v
            val map = n.child("speedMap")
            n = if (map == null) n.with("speed", slower(n["speed"] ?: "1"))
                else n.withChild("speedMap", map.with("value", slower(map["value"])).let { m -> m.copy(children = m.children.map { if (it.name == "kf") it.with("v", slower(it["v"])) else it }) })
        }
        for (slot in MotionSlot.entries) {
            val record = MotionRecord.parse(n[slot.attr]) ?: continue
            val ms = scaled(record.ms).coerceAtLeast(1)
            n = n.with(slot.attr, record.copy(ms = ms, extend = scaled(record.extend), shift = scaled(record.shift)).toString())
            val fx = if (slot == MotionSlot.Loop) Animations.loop(record.id, ms, height.toFloat()) else null
            if (fx != null) n = n.copy(children = n.children.map { c ->
                if (c.name != "effect" || c["gen"] != slot.xml) c else c.copy(children = c.children.map { p -> fx.fixed[p["name"]]?.let { p.with("value", it) } ?: p })
            })
        }
        l.copy(node = n)
    } }
}
