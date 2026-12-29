package app.absentmotion.editor

import app.absentmotion.model.finiteFloat
import app.absentmotion.globalState
import app.absentmotion.library.keptUris
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.absentmotion.R
import app.absentmotion.i18n.AppText
import app.absentmotion.platform.Color
import kotlin.math.roundToInt
import app.absentmotion.model.Scene
import app.absentmotion.audio.mutes
import app.absentmotion.model.copyLayers
import app.absentmotion.model.isMask
import app.absentmotion.model.CameraFov
import app.absentmotion.model.withSplit
import app.absentmotion.model.pinnedPath
import app.absentmotion.model.withPinnedClock
import app.absentmotion.model.trimEndAt
import app.absentmotion.model.trimStartAt
import app.absentmotion.model.SpeedRef
import app.absentmotion.model.FrameRef
import app.absentmotion.model.VideoTiming
import app.absentmotion.model.atVideoTime
import app.absentmotion.model.withSpeedKeyframeToggled
import app.absentmotion.model.Easing
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.tracksTimeline
import app.absentmotion.model.frameAfterClip
import app.absentmotion.model.KeyScope
import app.absentmotion.model.Layer
import app.absentmotion.model.withEffectAdded
import app.absentmotion.model.PropRef
import app.absentmotion.model.mediaUris
import app.absentmotion.model.withEffect
import app.absentmotion.model.effectTargets
import app.absentmotion.model.withEffectsPasted
import app.absentmotion.model.withEffectProperty
import app.absentmotion.model.keyframes
import app.absentmotion.model.stretchAt
import app.absentmotion.model.ShapeDef
import app.absentmotion.model.XmlNode
import app.absentmotion.model.formatColor
import app.absentmotion.model.formatFloats
import kotlin.random.Random

fun EditorState.addShape(def: ShapeDef) {
    val scene = scene
    val durationSec = settings.defaultLayerDuration
    val title = AppText.get(def.title)
    val number = (scene.layers.mapNotNull { it.label.removePrefix("$title ").toIntOrNull().takeIf { _ -> it.label.startsWith("$title ") } }.maxOrNull() ?: 0) + 1
    fun randomColor() = formatColor(Color.HSVToColor(floatArrayOf(Random.nextFloat() * 360f, 0.3f + Random.nextFloat() * 0.5f, 0.55f + Random.nextFloat() * 0.45f)))
    val id = Layer.newId()
    val attrs = linkedMapOf(
        "id" to "$id", "label" to "$title $number",
        "startTime" to "${scene.frameStart(frame)}", "endTime" to "${scene.endTimeFor(frame, durationSec * 1000)}",
        "fillType" to def.fillType, "mediaFillMode" to "fill",
    )
    if (def.id.isNotEmpty()) attrs["s"] = def.id
    if (def.outline.isNotEmpty()) attrs["outlineShape"] = def.outline
    val node = XmlNode(
        "shape",
        attrs,
        listOf(
            XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to formatFloats(floatArrayOf(scene.width / 2f, scene.height / 2f, 0f)))))),
            XmlNode("fillColor", mapOf("value" to randomColor())),
        ) + def.children.map { if (it.name == "path-stroke") it.withChild("color", XmlNode("color", mapOf("value" to randomColor()))) else it },
    )
    edit { it.add(Layer(node)) }
    selectedId = id
    panel = EditorPanel.Tools
}

fun EditorState.stepBack(): Boolean {
    when {
        quickEffectsOpen -> quickEffectsOpen = false
        easingOpen -> easingOpen = false
        valueCurveOpen -> valueCurveOpen = false
        drawing is PointMode -> leaveDrawing()
        MultiSelect.active -> MultiSelect.clear()
        selectedId == null -> if (inGroup) exitGroup() else return false
        panel == EditorPanel.Effects && effectIndex >= 0 -> effectIndex = -1
        panel == EditorPanel.SpriteController -> panel = EditorPanel.Effects
        panel != EditorPanel.Tools -> {
            if (panel == EditorPanel.Crop && cropPage == 1) discardUntouchedAddedCrop()
            panel = EditorPanel.Tools
        }
        else -> selectedId = null
    }
    return true
}

fun EditorState.openTransformTab(tab: Int): Boolean {
    val layer = selectedLayer ?: return false
    if (layer.kind == "audio") return false
    if (layer.kind == "camera" && tab > 2 && !(tab == 3 && scene.depthOrder)) return false
    easingOpen = false
    valueCurveOpen = false
    volumeOpen = false
    transformTab = tab.coerceIn(0, 5)
    panel = EditorPanel.MoveTransform
    revealCount++
    return true
}

fun EditorState.deselectLayer() {
    endGesture()
    selectedId = null
    panel = EditorPanel.Tools
    effectIndex = -1
    quickEffectsOpen = false
    volumeOpen = false
    easingOpen = false
    valueCurveOpen = false
    beatMarkersOpen = false
    beatLinkOpen = false
    reframeOpen = false
    midiMarkersOpen = false
    keypad = null
    keyTarget = null
    cropAspect = null
    cropPage = 0
    realCropBox = app.absentmotion.model.CropBox()
    cropAddedScene = null
}

private val SHARED_PANELS = setOf(EditorPanel.MoveTransform, EditorPanel.Blending, EditorPanel.Effects, EditorPanel.BorderShadow)

fun EditorState.switchLayer(id: Long) {
    val before = selectedId?.let { scene.layer(it)?.kind }
    if (selectedId == id) return
    selectedId = id
    val now = scene.layer(id)?.kind
    val keep = now != null && panel != EditorPanel.Tools && panel != EditorPanel.EditText &&
        (now == before || (panel in SHARED_PANELS && now != "audio" && before != "audio"))
    if (!keep) panel = EditorPanel.Tools
    effectIndex = -1
    keyTarget = null
    cropAspect = null
    cropPage = 0
    realCropBox = app.absentmotion.model.CropBox()
    cropAddedScene = null
}

fun EditorState.clearSelection() {
    MultiSelect.clear()
    deselectLayer()
}

fun EditorState.selectAll() {
    deselectLayer()
    MultiSelect.ids = scene.layers.filterNot { it.locked }.map { it.id }.toSet()
    MultiSelect.active = MultiSelect.ids.isNotEmpty()
}

fun EditorState.deleteSelected() {
    val id = selectedId ?: return
    edit { it.unparentChildrenOf(setOf(id), sampleMs).remove(id) }
    deselectLayer()
}

fun EditorState.duplicateSelected() {
    val layer = selected ?: return
    val copy = copyLayers(listOf(scene.pinnedPath(layer)), preserveOutsideParents = true, newId = scene.freeLayerIds()).single().withLabel(AppText.get(R.string.edit_layer_copy_name, layer.label))
    edit { it.addAbove(copy, layer.id) }
    selectedId = copy.id
}

fun EditorState.toggleHidden(id: Long) = edit { it.update(id) { layer -> layer.withHidden(!layer.hidden) } }

fun EditorState.soloActive(id: Long): Boolean {
    val own = scene.layers
    return soloBefore?.keys?.any { key -> own.any { it.id == key } } == true && own.isNotEmpty() && own.all { it.hidden != (it.id == id) }
}

fun EditorState.toggleSolo(id: Long) {
    val all = soloBefore.orEmpty()
    val ids = scene.layers.map { it.id }.toSet()
    if (id !in ids) return
    val before = all.filterKeys { it in ids }
    if (before.isNotEmpty() && soloActive(id)) {
        soloBefore = (all - ids).ifEmpty { null }
        edit { it.updateAll(ids) { layer -> layer.withHidden(before[layer.id] ?: false) } }
    } else {
        if (before.isEmpty() || scene.layers.none { soloActive(it.id) }) soloBefore = all - ids + scene.layers.associate { it.id to it.hidden }
        edit { it.updateAll(ids) { layer -> layer.withHidden(layer.id != id) } }
    }
}

fun EditorState.setLock(id: Long, lock: String?) = edit { it.update(id) { layer -> layer.withLock(lock) } }

fun EditorState.toggleLock(id: Long) {
    val layer = scene.layer(id) ?: return
    setLock(id, if (layer.node["lock"] == null) "all" else null)
}

fun EditorState.trimStart() {
    val trimmed = selected?.let { scene.trimStartAt(it, frame) } ?: return
    editSelected { trimmed }
}

fun EditorState.trimEnd() {
    val trimmed = selected?.let { scene.trimEndAt(it, frame) } ?: return
    editSelected { trimmed }
}

fun EditorState.trimChosen(start: Boolean) {
    val next = scene.withTrims(chosenLayers.map { it.id }, frame, sampleMs, start) ?: return
    edit { next }
}

internal fun Scene.withTrims(ids: List<Long>, frame: Int, sampleMs: Int, start: Boolean): Scene? {
    var changed = false
    val next = ids.fold(this) { acc, id ->
        val layer = acc.layerAt(id, sampleMs) ?: return@fold acc
        val trimmed = (if (start) acc.trimStartAt(layer, frame) else acc.trimEndAt(layer, frame)) ?: return@fold acc
        changed = true
        acc.update(id, sampleMs) { trimmed }
    }
    return next.takeIf { changed }
}

fun EditorState.split() {
    val before = scene
    val next = before.withSplits(chosenLayers.map { it.id }, frame, sampleMs) ?: return
    edit { next }
    if (scene.node === before.node) return
    MultiSelect.clear()
    deselectLayer()
}

internal fun Scene.withSplits(ids: List<Long>, frame: Int, sampleMs: Int): Scene? {
    var split = false
    val next = ids.fold(this) { acc, id ->
        val layer = acc.layerAt(id, sampleMs) ?: return@fold acc
        acc.withSplit(acc.pinnedPath(layer).withPinnedClock(), frame, Layer.newId())?.also { split = true } ?: acc
    }
    return next.takeIf { split }
}

internal fun Scene.navigationStops(layer: Layer?, scope: KeyScope? = null, marks: Boolean = true): List<Int> {
    val times = if (layer == null) listOf(0, totalTime) else listOf(layer.startTime, layer.endTime) + layer.keyframeTimes(scope).filter { it in layer.startTime..layer.endTime }
    return (times + if (marks) bookmarks else emptyList()).map { frameAt(it).coerceIn(0, maxOf(lastFrame, 0)) }.distinct().sorted()
}

private fun EditorState.stops(): List<Int> = scene.navigationStops(selected, keyScope)

fun EditorState.skipBack() {
    val from = playheadFrame
    frame = stops().lastOrNull { it < frame } ?: frame
    jumpedFrom(from)
}

fun EditorState.skipToStart() {
    val from = playheadFrame
    frame = 0
    jumpedFrom(from)
}

fun EditorState.skipToEnd() {
    val from = playheadFrame
    parkAtEnd()
    jumpedFrom(from)
}

fun EditorState.skipForward() {
    val from = playheadFrame
    val next = stops().firstOrNull { it > frame }
    if (next == null || next >= scene.lastFrame) parkAtEnd() else frame = next
    jumpedFrom(from)
}

fun EditorState.jumpAlong(layer: Layer, later: Boolean) {
    playing = false
    val from = playheadFrame
    val stops = scene.navigationStops(layer, keyScope.takeIf { layer.id == selectedId }, marks = false)
    frame = (if (later) stops.firstOrNull { it > frame } else stops.lastOrNull { it < frame }) ?: return
    jumpedFrom(from)
}

fun EditorState.resetTransform(tabs: List<Int>) {
    if (tabs == listOf(5)) return resetPivot()
    editSelected { scene.resetTransform(it, sampleMs, tabs) }
}

internal fun Layer.resetValue(ref: PropRef, value: String): Layer {
    val base = when (ref) {
        PropRef.Location -> PropRef.LocationAxes.fold(this) { acc, r -> acc.removeTransform(r.name) }
        PropRef.Tilt -> PropRef.TiltAxes.fold(this) { acc, r -> acc.removeTransform(r.name) }
        else -> this
    }
    val element = base.element(ref) ?: XmlNode(ref.name)
    return base.withElement(ref, element.copy(children = element.children.filterNot { it.name == "kf" }).with("value", value))
}

internal fun Scene.resetTransform(layer: Layer, timeMs: Int, tabs: List<Int>): Layer =
    tabs.sortedDescending().fold(layer) { l, tab ->
        when (tab) {
            0 -> centred(l, timeMs).let { moved -> moved.resetValue(PropRef.Location, formatFloats(moved.location)) }
            1 -> l.resetValue(PropRef.Rotation, formatFloats(floatArrayOf(0f)))
            2 -> if (l.kind == "camera") l.resetValue(CameraFov, formatFloats(floatArrayOf(60f))) else l.resetValue(PropRef.Scale, formatFloats(floatArrayOf(1f, 1f)))
            3 -> l.resetValue(PropRef.Tilt, formatFloats(floatArrayOf(0f, 0f)))
            4 -> l.resetValue(PropRef.Skew, formatFloats(floatArrayOf(0f, 0f)))
            else -> if (l.kind == "camera" || l.element(PropRef.Pivot) == null) l else l.resetValue(PropRef.Pivot, formatFloats(floatArrayOf(0f, 0f, 0f)))
        }
    }

fun EditorState.toggleKeyframe() {
    val target = keyTarget ?: return
    editKeyValue { layer ->
        val missing = layer.element(target.ref) == null
        val present = when {
            !missing -> layer
            target.ref.kind == PropRef.Kind.Property -> layer.withProp(target.ref.name, target.type, target.default)
            target.ref.kind == PropRef.Kind.Effect ->
                layer.withEffect(target.ref.effectIndex) { it.withEffectProperty(target.ref.name, target.type, target.default, layer.t, layer.snap) }
            else -> layer
        }
        if (target.ref == SpeedRef) present.withSpeedKeyframeToggled(sampleMs, scene.fps)
        else present.withKeyframeToggled(target.ref, target.default).let { if (target.ref == FrameRef) it.withFrameHold() else it }
    }
}

val EditorState.hasKeyframes: Boolean get() = keyTarget?.let { target -> keyLayer?.keyframes(target.ref)?.isNotEmpty() } == true

fun EditorState.deleteAllKeyframes() {
    val target = keyTarget ?: return
    editKeyValue { it.withoutKeyframes(target.ref) }
}

val EditorState.easing: Easing? get() = keyTarget?.let { keyLayer?.easing(it.ref) }

fun EditorState.setEasing(easing: Easing, key: Any? = null) {
    val ref = keyTarget?.ref ?: return
    val curve = compatibleCurve(ref, easing) ?: return
    editKeyValue(key) { it.withEasing(ref, curve) }
}

fun EditorState.openEasing(layer: Layer, ref: PropRef, elsewhere: Int? = null) {
    valueCurveOpen = false
    val current = keyLayer?.takeIf { it.id == layer.id && (keyTarget?.ref == SpeedRef) == (ref == SpeedRef) }
        ?: if (ref == SpeedRef) layer.atVideoTime(sampleMs, scene.fps) else layer.at(sampleMs, scene.fps, drawn = true)
    if (current.easing(ref) != null) { easingOpen = true; return }
    val middle = current.nearestStretchMiddle(ref)
    if (middle == null || ref == SpeedRef) { hintEasing(current.keyframes(ref).size, elsewhere); return }
    frame = scene.frameAt(current.timeOf(middle))
    easingOpen = true
}

fun EditorState.gotoStretch(direction: Int) {
    val target = stretchFrame(direction) ?: return
    frame = target
}

fun EditorState.hasStretch(direction: Int): Boolean = stretchFrame(direction) != null

private fun EditorState.stretchFrame(direction: Int): Int? {
    val ref = keyTarget?.ref ?: return null
    val layer = keyLayer ?: return null
    val keys = if (ref == app.absentmotion.model.PathRef) {
        layer.keyframes(ref)
    } else {
        val element = layer.splitRefsFor(ref)?.firstNotNullOfOrNull { r -> layer.element(r)?.takeIf { it.stretchAt(layer.snap) >= 0 } }
            ?: layer.effectiveElement(ref)
            ?: return null
        element.keyframes
    }
    val here = keys.stretchAt(layer.snap)
    val end = here + direction
    if (here < 0 || end < 1 || end > keys.lastIndex) return null
    val middle = (keys[end - 1].t + keys[end].t) / 2
    val time = if (ref == SpeedRef) layer.startTime + VideoTiming(layer).localMs(middle.toDouble() / 1_000_000).roundToInt() else layer.timeOf(middle)
    return scene.frameAt(time)
}

private var copiedCurve: Easing? = null

val EditorState.canPasteCurve: Boolean get() = keyTarget?.ref?.let { compatibleCurve(it, copiedCurve) } != null

fun EditorState.copyCurve() {
    copiedCurve = easing
}

fun EditorState.pasteCurve() {
    setEasing(copiedCurve ?: return)
}

fun EditorState.pasteCurveToAll() {
    val ref = keyTarget?.ref ?: return
    val curve = compatibleCurve(ref, copiedCurve) ?: return
    editKeyValue { it.withEasingEverywhere(ref, curve) }
}

internal fun Scene.centred(layer: Layer, timeMs: Int): Layer {
    val local = withWorldLocation(layer, timeMs) { _, _ -> width / 2f to height / 2f }.location
    return layer.withTransform("location", local[0], local[1], if (layer.kind == "camera") -cameraZoom else 0f)
}

fun EditorState.flip(horizontal: Boolean) = editSelected { it.flipped(horizontal) }

internal fun Layer.flipped(horizontal: Boolean): Layer = copy(node = node.mapTransform("scale") { v -> v[if (horizontal) 0 else 1] *= -1f })

object EffectClipboard {
    var effects by globalState { mutableStateOf<List<XmlNode>>(emptyList()) }
        private set

    fun copy(all: List<XmlNode>, ticked: Set<Int>) {
        val picked = all.filterIndexed { i, _ -> i in ticked }
        if (picked.isNotEmpty()) effects = picked
    }

    fun copyOne(effect: XmlNode) { effects = listOf(effect) }
}

fun EditorState.addEffectToChosen(ids: Set<Long>, skip: (Layer) -> Boolean = { false }, make: (Layer) -> XmlNode): Int {
    val targets = scene.effectTargets(ids).filterNot(skip)
    if (targets.isNotEmpty()) edit { s ->
        targets.fold(s) { acc, target ->
            val current = acc.layer(target.id) ?: return@fold acc
            acc.withEffectAdded(target.id, make(current))
        }
    }
    return targets.size
}

fun EditorState.removeAudioOfChosen(): Int {
    val ids = chosenLayers.filter { it.mediaFill?.video == true }.map { it.id }
    if (ids.isNotEmpty()) edit { s -> ids.fold(s) { acc, id -> acc.update(id) { it.copy(node = it.node.withChild("gain", XmlNode("gain", mapOf("value" to formatFloats(floatArrayOf(0f)))))) } } }
    return ids.size
}

private val Layer.hasSound: Boolean get() = kind == "audio" || mediaFill?.video == true

private val EditorState.chosenSounds: List<Layer> get() = chosenLayers.filter { it.hasSound && !it.locked }

private val Layer.muted: Boolean get() = element(app.absentmotion.audio.GainRef)?.mutes == true

val EditorState.chosenHasSound: Boolean get() = chosenSounds.isNotEmpty()

val EditorState.chosenMuted: Boolean get() = chosenSounds.let { list -> list.isNotEmpty() && list.all { it.muted } }

internal fun Layer.withMute(mute: Boolean): Layer {
    if (mute == muted) return this
    val old = node.child("gain")
    val gain = if (mute) XmlNode("gain", mapOf("value" to "0")).with("before", old?.with("before", null)?.toXml())
    else old?.get("before")?.let { runCatching { XmlNode.parse(it) }.getOrNull() }?.takeIf { it.name == "gain" } ?: XmlNode("gain", mapOf("value" to "1"))
    return copy(node = node.withChild("gain", gain))
}

fun EditorState.muteChosen(mute: Boolean): Int {
    val ids = chosenSounds.map { it.id }
    if (ids.isNotEmpty()) edit { s -> ids.fold(s) { acc, id -> acc.update(id) { it.withMute(mute) } } }
    return ids.size
}

fun EditorState.pasteEffectsOnChosen(): Pair<Int, Int> {
    val ids = chosenLayers.map { it.id }.toSet()
    val targets = scene.effectTargets(ids).size
    val effects = EffectClipboard.effects
    if (targets > 0 && effects.isNotEmpty()) edit { it.withEffectsPasted(ids, effects) }
    return targets to ids.size - targets
}

private var copiedLayers: List<Layer> by mutableStateOf(emptyList())
private var copiedMedia: List<MediaDeclaration> = emptyList()
private var copiedFrame: Pair<Int, Int>? = null

val EditorState.canPaste: Boolean get() = copiedLayers.isNotEmpty()
val EditorState.pasteCount: Int get() = copiedLayers.size

internal fun clipboardUris(): Set<String> =
    (copiedLayers.map { it.node } + EffectClipboard.effects).flatMapTo(HashSet()) { it.keptUris() } +
        StyleClipboard.snapshot?.uris.orEmpty()

internal val copiedLayerForStyle: Layer? get() = StyleClipboard.snapshot?.layer

val EditorState.chosenLayers: List<Layer>
    get() = if (MultiSelect.active) scene.layers.filter { it.id in MultiSelect.ids }
    else listOfNotNull(selectedId?.let { scene.layer(it) })

fun EditorState.moveChosen(dx: Float, dy: Float): Boolean {
    val layers = chosenLayers.filter { it.kind != "audio" && !it.locked }
    if (layers.isEmpty()) return false
    val ms = sampleMs
    edit { scene -> layers.fold(scene) { acc, layer -> acc.update(layer.id, ms, drawn = true) { acc.withWorldLocation(it, ms) { x, y -> x + dx to y + dy } } } }
    return true
}

fun EditorState.copySelected() {
    val chosen = chosenLayers
    copiedLayers = scene.layersToCopy(chosen.map { it.id }.toSet())
    copiedMedia = scene.media
    copiedFrame = scene.width to scene.height
    val last = chosen.lastOrNull()
    if (last != null) StyleClipboard.capture(last, scene.media) else StyleClipboard.clear()
    app.absentmotion.platform.markLayerCopy()
}

internal fun Scene.layersToCopy(ids: Set<Long>): List<Layer> {
    val outsideParents = layers.filter { it.id in ids }.mapNotNull { it.node["parent"]?.toLongOrNull() }.filter { it !in ids }.toSet()
    val list = unparentChildrenOf(outsideParents).layers
    return list.indices.filter { list[it].id in ids }.map { i ->
        val layer = pinnedPath(list[i])
        val base = (i - 1 downTo 0).firstOrNull { !list.isMask(it) }
        if (layer.node["clippingMask"] == "true" && (base == null || list[base].id !in ids)) layer.copy(node = layer.node.with("clippingMask", null)) else layer
    }
}

fun EditorState.duplicateChosen() {
    if (!MultiSelect.active) return duplicateSelected()
    val copies = chosenLayers.zip(copyLayers(chosenLayers.map { scene.pinnedPath(it) }, preserveOutsideParents = true, newId = scene.freeLayerIds()))
        .associate { (source, copy) -> source.id to copy.withLabel(AppText.get(R.string.edit_layer_copy_name, source.label)) }
    if (copies.isEmpty()) return
    edit { it.withCopiesAbove(copies) }
    MultiSelect.clear()
    deselectLayer()
}

fun EditorState.deleteChosen() {
    val ids = chosenLayers.map { it.id }.toSet()
    if (ids.isEmpty()) return
    edit { s -> ids.fold(s.unparentChildrenOf(ids, sampleMs)) { acc, id -> acc.remove(id) } }
    MultiSelect.clear()
    deselectLayer()
}

fun EditorState.pasteLayer() {
    val copies = scene.pastedCopies(copiedLayers, copiedFrame, timeMs)
    if (copies.isEmpty()) return
    val wanted = copies.flatMap { it.node.mediaUris() }.toSet()
    val before = scene.layers.mapTo(HashSet()) { it.id }
    edit { s -> copies.fold(copiedMedia.filter { it.uri in wanted }.fold(s) { acc, media -> acc.withMedia(media) }) { acc, layer -> acc.add(layer) } }
    MultiSelect.clear()
    deselectLayer()
    val pasted = scene.layers.filter { it.id !in before && it.kind != "audio" }.mapTo(HashSet()) { it.id }
    if (pasted.isNotEmpty()) {
        MultiSelect.ids = pasted
        MultiSelect.active = true
    }
}

internal fun Scene.pastedCopies(layers: List<Layer>, from: Pair<Int, Int>?, timeMs: Int): List<Layer> {
    val copies = copyLayers(layers, timeMs, move = ::movedClip)
    val placed = copies.filter { it.node["parent"] == null && it.kind != "audio" }
    if (placed.isEmpty()) return copies
    val (w, h) = from?.takeIf { it.first > 0 && it.second > 0 } ?: (width to height)
    fun middle(values: List<Float>, size: Int) = values.map { it.coerceIn(0f, size.toFloat()) }.let { (it.min() + it.max()) / 2f }
    val x = middle(placed.map { it.location[0] }, w)
    val y = middle(placed.map { it.location[1] }, h)
    var dx = x * width / w - x
    var dy = y * height / h - y
    val cx = (placed.minOf { it.location[0] } + placed.maxOf { it.location[0] }) / 2f + dx
    val cy = (placed.minOf { it.location[1] } + placed.maxOf { it.location[1] }) / 2f + dy
    val visits = placed.any { layer -> layer.locationStops().any { (px, py) -> px + dx in 0f..width.toFloat() && py + dy in 0f..height.toFloat() } }
    if (!visits && (cx !in 0f..width.toFloat() || cy !in 0f..height.toFloat())) { dx += width / 2f - cx; dy += height / 2f - cy }
    if (dx == 0f && dy == 0f) return copies
    val ids = placed.mapTo(HashSet()) { it.id }
    return copies.map { if (it.id in ids) it.copy(node = it.node.mapTransform("location") { v -> v[0] += dx; v[1] += dy }) else it }
}

private fun Layer.locationStops(): List<Pair<Float, Float>> {
    val node = node.child("transform")?.child("location") ?: return emptyList()
    return node.children.filter { it.name == "kf" }.mapNotNull { kf ->
        val v = kf["v"]?.split(',').orEmpty().map { it.trim().toFloatOrNull() ?: 0f }
        if (v.size < 2) null else v[0] to v[1]
    }
}

fun EditorState.changeSettings(width: Int, height: Int, fps: Int, bgColor: Int) =
    edit { it.withSettings(width, height, fps, bgColor) }

fun EditorState.rename(title: String) = edit { it.withTitle(title) }

fun EditorState.renameLayer(id: Long, label: String) = edit { it.update(id) { layer -> layer.withLabel(label) } }

internal fun EditorState.landingFrame(sound: Boolean = false): Int = if (project.tracksTimeline) scene.frameAfterClip(frame, sound) else frame

fun EditorState.addImage(media: MediaDeclaration) {
    val at = landingFrame()
    val layer = scene.imageLayer(media, at, settings.defaultLayerDuration) ?: return
    edit { it.add(layer, listOf(media)) }
    if (at != frame) frame = at
    selectedId = layer.id
    panel = EditorPanel.Tools
    addOpen = false
}

fun EditorState.addSvg(layer: Layer) {
    edit { it.add(layer) }
    selectedId = layer.id
    panel = EditorPanel.Tools
    addOpen = false
}

fun Scene.imageLayer(media: MediaDeclaration, frame: Int, seconds: Int): Layer? {
    if (media.width <= 0 || media.height <= 0) return null
    val scene = this
    val turned = media.orientation == 90 || media.orientation == 270
    val w = if (turned) media.height else media.width
    val h = if (turned) media.width else media.height
    val heightAtWidth = h.toLong() * scene.width / w
    val fitted = if (heightAtWidth <= scene.height) scene.width to heightAtWidth.toInt()
        else (w.toLong() * scene.height / h).toInt() to scene.height
    val raw = if (turned) fitted.second to fitted.first else fitted
    val id = Layer.newId()
    var layer = Layer(XmlNode("shape", linkedMapOf("id" to "$id", "label" to media.title,
        "startTime" to "${scene.frameStart(frame)}", "endTime" to "${scene.endTimeFor(frame, seconds * 1000)}",
        "fillType" to "media", "fillImage" to media.uri, "mediaFillMode" to "fill", "s" to ".rect")))
        .withTransform("location", scene.width / 2f, scene.height / 2f, 0f)
        .withProp("size", "vec2", raw.first / 2f, raw.second / 2f)
    if (media.orientation != 0) layer = layer.withTransform("rotation", media.orientation.toFloat())
    return layer
}

suspend fun EditorState.compositionArea(mode: String) {
    val layer = selected ?: return
    val document = scene
    val bounds = engine.layerBounds(layer.id, sampleMs) ?: return
    if (scene != document || selectedId != layer.id) return
    edit { it.fittedToCanvas(layer.id, bounds, mode, sampleMs) ?: it }
}

internal fun Scene.fittedToCanvas(id: Long, bounds: FloatArray, mode: String, timeMs: Int): Scene? {
    val layer = layer(id) ?: return null
    val boxWidth = bounds[2] - bounds[0]
    val boxHeight = bounds[3] - bounds[1]
    if (boxWidth <= 0f || boxHeight <= 0f) return null
    var sx = width / boxWidth
    var sy = height / boxHeight
    if (mode != "stretch") {
        val factor = if (mode == "fit") minOf(sx, sy) else maxOf(sx, sy)
        sx = factor; sy = factor
    }
    val world = place(layer, timeMs)
    val wx = width / 2f - (bounds[0] + bounds[2]) / 2f + (1 - sx) * ((bounds[0] + bounds[2]) / 2f - world.x)
    val wy = height / 2f - (bounds[1] + bounds[3]) / 2f + (1 - sy) * ((bounds[1] + bounds[3]) / 2f - world.y)
    val parent = chain(layer).getOrNull(1)?.let { place(it, timeMs) }
    fun local(w: Place) = if (parent == null) w else decompose(w, parent)
    val from = local(world) ?: return null
    val to = local(world.copy(x = world.x + wx, y = world.y + wy)) ?: return null
    val dx = to.x - from.x
    val dy = to.y - from.y
    return update(id) { current ->
        fun map(name: String, defaults: FloatArray, change: (FloatArray) -> Unit): XmlNode {
            val n = current.node.child("transform")?.child(name) ?: XmlNode(name)
            fun value(text: String?): String {
                val parts = text?.split(',')?.map { it.finiteFloat() } ?: emptyList()
                val v = FloatArray(maxOf(parts.size, defaults.size)) { parts.getOrNull(it) ?: defaults.getOrElse(it) { 0f } }
                change(v)
                return formatFloats(v)
            }
            val mapped = if (n["value"] != null) n.with("value", value(n["value"])) else n
            return if (n.children.any { child -> child.name == "kf" }) mapped.copy(children = n.children.map { child ->
                if (child.name == "kf") child.with("v", value(child["v"])) else child
            }) else n.with("value", value(n["value"]))
        }
        val transform = (current.node.child("transform") ?: XmlNode("transform"))
            .withChild("location", map("location", floatArrayOf(0f, 0f, 0f)) { v -> v[0] += dx; v[1] += dy })
            .withChild("scale", map("scale", floatArrayOf(1f, 1f)) { v -> v[0] *= sx; v[1] *= sy })
        current.copy(node = current.node.withChild("transform", transform))
    }
}

internal fun compatibleCurve(ref: PropRef, easing: Easing?): Easing? {
    if (easing == null) return null
    if (ref != SpeedRef) return easing
    if (easing.type !in setOf("linear", "cubicBezier")) return null
    return easing.copy(p = easing.p.map { it.coerceIn(0f, 1f) })
}
