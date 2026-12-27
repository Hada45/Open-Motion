package app.absentmotion.model

import kotlin.math.floor
import kotlin.math.abs
import kotlin.math.sign

internal data class SceneTime(val ms: Double, val rate: Double = 1.0)

private fun nearest(value: Double) = sign(value) * floor(abs(value) + 0.5)

internal val Layer.nestedCut: Int get() = (node["inTime"]?.toIntOrNull() ?: 0).coerceAtLeast(0)

private class NestedClock(private val layer: Layer, private val hostFps: Int) {
    private val scene = layer.nested!!
    private val method = scene.node["retime"] ?: "off"
    private val picks = layer.node.child("frame") != null
    val linear: Boolean get() = method == "off" && !picks
    private val speed = (layer.node.child("speedMap")?.valueAt(0f)?.toDoubleOrNull() ?: layer.node["speed"]?.toDoubleOrNull() ?: 1.0).let { if (it > 0 && it.isFinite()) it else 1.0 }
    private fun middle(length: Int, fps: Int) = floor((2 * floor(length.toDouble() * fps / 1000 + 1e-9) + 1) * 500 / fps)
    private val origin = layer.startTime - layer.nestedCut
    private val sceneEnd = middle(scene.totalTime.coerceAtLeast(0), scene.fps)
    private val layerEnd = middle(layer.node["retimeLength"]?.toIntOrNull()?.takeIf { it >= 0 } ?: (layer.endTime - origin), hostFps)
    private val intro = scene.retimeIn.toDouble().coerceIn(0.0, sceneEnd)
    private val outro = if (scene.retimeOut > 0) scene.retimeOut.toDouble().coerceIn(intro, sceneEnd) else sceneEnd
    private val outroStart = layerEnd - (sceneEnd - outro)
    private val room = outroStart - intro
    private val span = outro - intro

    fun hostTime(inner: Double): Double {
        if (method == "off") return origin + inner / speed
        if (picks || method == "blank" || inner < intro) return origin + inner
        if (inner >= outro && outro < sceneEnd) return origin + outroStart + (inner - outro)
        val into = inner - intro
        return origin + intro + when {
            method == "stretch" && room > 0 && span > 0 -> into * room / span
            method == "loop-stretch" && span > 0 && room > 0 -> into * (room / nearest(room / span).coerceAtLeast(1.0)) / span
            else -> into
        }
    }

    fun at(at: Double, quantize: Boolean, ahead: Boolean = false): SceneTime {
        if (picks) layer.pickedFrame(at, hostFps)?.let { return SceneTime(floor((2 * it + 1) * 500.0 / scene.fps), 0.0) }
        val stepped = if (quantize) layer.steppedMs(at) else at
        val local = (if (ahead) maxOf(stepped, minOf(stepped + 500.0 / hostFps - 1, layer.endTime - 1.0)) else stepped) - origin
        if (method == "off") return SceneTime(local * speed, speed)
        if (method == "blank") return if (local < sceneEnd) SceneTime(if (quantize) nearest(local) else local) else SceneTime(-1.0, 0.0)
        val mapped = when {
            local >= outroStart -> SceneTime(outro + local - outroStart)
            local < intro -> SceneTime(local)
            else -> {
                val into = local - intro
                when {
                    method == "stretch" && room > 0 -> SceneTime(intro + into * span / room, span / room)
                    method == "loop" -> SceneTime(intro + if (span > 0) into % span else 0.0, if (span > 0) 1.0 else 0.0)
                    method == "loop-stretch" && span > 0 && room > 0 -> {
                        val each = room / nearest(room / span).coerceAtLeast(1.0)
                        SceneTime(intro + into % each * span / each, span / each)
                    }
                    else -> SceneTime(intro + minOf(into, span), if (into < span) 1.0 else 0.0)
                }
            }
        }
        return if (quantize) mapped.copy(ms = nearest(mapped.ms)) else mapped
    }
}

val FrameRef = PropRef(PropRef.Kind.Child, "frame")

const val HoldEasing = "step 1 0"

internal fun Layer.shownFrame(at: Double, hostFps: Int): Int {
    val inner = nested ?: return 0
    return pickedFrame(at, hostFps) ?: floor(nestedTime(at, hostFps).ms.coerceAtLeast(0.0) * inner.fps / 1000 + 1e-9).toInt().coerceIn(0, inner.frameCount - 1)
}

internal val Scene.frameCount: Int get() = (floor(totalTime.coerceAtLeast(0).toDouble() * fps / 1000 + 1e-9) + 1).toInt()

internal fun Layer.pickedFrame(at: Double, hostFps: Int): Int? {
    val picks = node.child("frame") ?: return null
    val scene = nested ?: return null
    val fps = hostFps.coerceAtLeast(1)
    val read = (4.0 * frameOfMs(floor(steppedMs(at)).toLong(), fps) + 3) * 250 / fps
    val t = if (endTime > startTime) ((read - startTime) / (endTime - startTime)).toFloat() else 0f
    picks.playedLabel(this, scene, read)?.let { return it }
    val frame = floor((picks.valueAt(t)?.substringBefore(',')?.finiteFloat() ?: 0f) + 1e-4).toInt()
    return Math.floorMod(frame, scene.frameCount)
}

internal enum class LabelPlay { Loop, Once }

internal class PickedLabel(val from: Int, val play: LabelPlay, val since: Double)

internal class FrameLabel(val name: String, val from: Int, val colour: String?)

internal val Scene.frameLabels: List<FrameLabel>
    get() = bookmarkMarks.filter { it.name.isNotBlank() }.map { FrameLabel(it.name, frameAt(it.t).coerceIn(0, frameCount - 1), it.colour) }.distinctBy { it.from }

internal fun Scene.labelEnd(from: Int): Int = minOf(frameCount, bookmarks.map { frameAt(it) }.filter { it > from }.minOrNull() ?: frameCount)

private fun XmlNode.labelAt(host: Layer, at: Double): PickedLabel? {
    val length = (host.endTime - host.startTime).coerceAtLeast(1)
    val keys = keyframes
    val key = keys.lastOrNull { host.startTime + it.t.toDouble() * length <= at } ?: keys.firstOrNull()
    val parts = (key?.v ?: this["value"] ?: return null).split(',')
    val mode = parts.getOrNull(1)?.finiteFloat() ?: return null
    if (mode <= 0.5f) return null
    val from = floor((parts[0].finiteFloat() ?: return null) + 1e-4).toInt()
    return PickedLabel(from, if (mode < 1.5f) LabelPlay.Loop else LabelPlay.Once, key?.let { host.startTime + it.t.toDouble() * length } ?: host.startTime.toDouble())
}

private fun XmlNode.playedLabel(host: Layer, scene: Scene, at: Double): Int? {
    val label = labelAt(host, at) ?: return null
    val from = label.from.coerceIn(0, scene.frameCount - 1)
    val length = scene.labelEnd(from) - from
    val played = floor((at - label.since).coerceAtLeast(0.0) * scene.fps / 1000 + 1e-3).toInt()
    return from + if (label.play == LabelPlay.Loop) played % length else minOf(played, length - 1)
}

internal fun Layer.pickedLabel(at: Double): PickedLabel? = node.child("frame")?.labelAt(this, at)

internal fun Layer.nestedTime(at: Double, hostFps: Int, quantize: Boolean = true): SceneTime =
    if (nested == null) SceneTime(at) else NestedClock(this, hostFps).at(at, quantize)

internal fun Layer.nestedHostTime(inner: Double, hostFps: Int): Double =
    if (nested == null) inner else NestedClock(this, hostFps).hostTime(inner)

internal class LayerTrack(val layer: Layer, val scene: Scene, val parents: List<Pair<Layer, Int>>, private val imported: Boolean = false) {
    private val clocks = parents.map { (parent, fps) -> NestedClock(parent, fps) }
    private val levels = parents.map { it.first } + layer
    private val starts = DoubleArray(levels.size) { levels[it].startTime.toDouble() }
    private val ends = DoubleArray(levels.size) { if (levels[it].hidden) Double.NEGATIVE_INFINITY else levels[it].endTime + 1.0 }
    val startMs: Int get() = parents.firstOrNull()?.first?.startTime ?: layer.startTime
    val endMs: Int get() = (parents.firstOrNull()?.first?.endTime ?: layer.endTime) + 1

    fun linearAudioWindow(): Pair<Double, Double>? {
        if (!clocks.all { it.linear }) return null
        var from = starts.last()
        var until = ends.last()
        for (i in clocks.indices.reversed()) {
            from = maxOf(starts[i], clocks[i].hostTime(from.coerceAtLeast(0.0)))
            until = minOf(ends[i], clocks[i].hostTime(until))
        }
        return from to until
    }

    fun timeAt(rootMs: Double, activeOnly: Boolean, quantize: Boolean = true): SceneTime? =
        mapped(rootMs, activeOnly, quantize) ?: if (imported && quantize && drawn(rootMs)) mapped(rootMs, false, true) else null

    private fun drawn(rootMs: Double): Boolean {
        var ms = rootMs
        for ((i, level) in levels.withIndex()) {
            val fps = if (i < parents.size) parents[i].second else scene.fps
            val shown = floor(floor(ms * fps / 1000 + 0.1) * 1000 / fps + 1e-6)
            if (level.hidden || shown < level.startTime - 1 || shown >= level.endTime) return false
            if (i < clocks.size) ms = clocks[i].at(ms, true, ahead = i == 0).ms
            if (ms < 0) return false
        }
        return true
    }

    private fun mapped(rootMs: Double, activeOnly: Boolean, quantize: Boolean): SceneTime? {
        var time = SceneTime(rootMs)
        for (i in parents.indices) {
            if (activeOnly && (time.ms < starts[i] || time.ms >= ends[i])) return null
            val next = clocks[i].at(time.ms, quantize)
            if (activeOnly && next.ms < 0) return null
            time = SceneTime(next.ms, time.rate * next.rate)
        }
        if (activeOnly && (time.ms < starts[parents.size] || time.ms >= ends[parents.size])) return null
        return time
    }
}

internal fun Scene.layerTracks(): List<LayerTrack> {
    val cache = node.sceneCache()
    return cache.tracks ?: buildLayerTracks().also { cache.tracks = it }
}

private fun Scene.buildLayerTracks(): List<LayerTrack> = buildList {
    val imported = node["alightImport"] == "true"
    fun walk(scene: Scene, parents: List<Pair<Layer, Int>>) {
        for (layer in scene.layers) {
            if (layer.hidden) continue
            val nested = layer.nested
            if (nested == null) add(LayerTrack(layer, scene, parents, imported)) else walk(nested, parents + (layer to scene.fps))
        }
    }
    walk(this@buildLayerTracks, emptyList())
}

internal fun Scene.fontNames(): List<String> {
    fun walk(scene: Scene): List<String> = scene.layers.flatMap { layer ->
        if (layer.kind == "text") listOf(layer.font) else layer.nested?.let(::walk).orEmpty()
    }
    return walk(this).distinct()
}

internal fun XmlNode.mapTimedLayers(fps: Int, timeMs: Double, change: (Layer, Int, Double) -> XmlNode): XmlNode = copy(children = children.map { node ->
    if (node.name !in Scene.LAYER_TAGS) node
    else {
        val layer = Layer(node)
        val nested = layer.nested
        if (nested == null) change(layer, fps, timeMs)
        else node.withChild("scene", nested.node.mapTimedLayers(nested.fps, layer.nestedTime(timeMs, fps).ms, change))
    }
})
