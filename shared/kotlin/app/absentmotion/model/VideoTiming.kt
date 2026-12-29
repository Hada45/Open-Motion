package app.absentmotion.model

import androidx.annotation.StringRes
import app.absentmotion.R
import app.absentmotion.engine.NativeEngine
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt
import kotlin.math.roundToInt
import kotlin.math.roundToLong

val SpeedRef = PropRef(PropRef.Kind.Child, "speedMap")
val RemapRef = PropRef(PropRef.Kind.Child, "timeRemap")

val Layer.remapped: Boolean get() = node.child("timeRemap") != null

val Layer.playsBackward: Boolean get() {
    if (!remapped || endTime <= startTime) return false
    val timing = videoTiming
    val span = (endTime - startTime).toDouble()
    return (1..200).any { timing.mediaMs(span * it / 200) < timing.mediaMs(span * (it - 1) / 200) - 1.0 }
}

fun XmlNode.reversedInTime(): XmlNode {
    val keys = children.filter { it.name == "kf" && it["t"]?.toFloatOrNull() != null }.sortedBy { it["t"]!!.toFloat() }
    if (keys.size < 2) return this
    val flipped = keys.indices.map { j ->
        val source = keys[keys.lastIndex - j]
        val curve = if (j == 0) null else keys[keys.lastIndex - j + 1]["e"]?.let { Easing.parse(it).reversed()?.toString() ?: it }
        source.with("t", String.format(java.util.Locale.US, "%.6f", 1f - source["t"]!!.toFloat())).with("e", curve)
    }
    return copy(children = children.filter { it.name != "kf" } + flipped)
}

enum class RemapPreset(@StringRes val label: Int, val shape: List<Float>) {
    Normal(R.string.remap_preset_normal, listOf(0f, 1f)),
    Reverse(R.string.remap_preset_reverse, listOf(1f, 0f)),
    Scrub(R.string.remap_preset_scrub, listOf(0f, 4 / 7f, 2 / 7f, 5 / 7f, 1f)),
}

fun RemapPreset.keys(end: Float): List<Keyframe> = shape.mapIndexed { i, v -> Keyframe(i / shape.lastIndex.toFloat(), formatNumber(v * end)) }

fun List<Keyframe>.remapMoved(index: Int, t: Float, seconds: Float): List<Keyframe> {
    if (index !in indices) return this
    val x = if (index == 0 || index == lastIndex) this[index].t else {
        val lo = this[index - 1].t + CURVE_GAP
        val hi = this[index + 1].t - CURVE_GAP
        if (lo <= hi) t.coerceIn(lo, hi) else this[index].t
    }
    return toMutableList().also { it[index] = it[index].copy(t = x, v = formatNumber(seconds)) }
}

private const val MIN_SPEED = 0.00001
const val SLOWEST_SPEED = 0.05f
const val FASTEST_SPEED = 100f

class VideoTiming(layer: Layer) {
    private data class Point(val media: Double, val speed: Double, val item: Double)
    private val origin = layer.mediaFill?.inTime?.toDouble() ?: layer.node["inTime"]?.finiteDouble() ?: 0.0
    private val points: List<Point>
    private val remap = layer.node.child("timeRemap")
    private val span = (layer.endTime - layer.startTime).toDouble().coerceAtLeast(1.0)

    private fun remapped(localMs: Double): Double? =
        remap?.let { (it.valueAt((localMs / span).toFloat())?.toDoubleOrNull()?.takeIf(Double::isFinite) ?: 0.0) * 1000 }

    init {
        val map = layer.node.child("speedMap")
        val keys = map?.keyframes.orEmpty().distinctBy { it.t }.filter { it.v.toDoubleOrNull()?.isFinite() == true }
        val samples = mutableListOf<Pair<Double, Double>>()
        if (keys.isEmpty()) {
            samples += 0.0 to ((map?.get("value")?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: layer.node["speed"]?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 1.0).coerceIn(SLOWEST_SPEED.toDouble(), FASTEST_SPEED.toDouble()))
        } else {
            samples += keys.first().t.toDouble() / 1_000_000 to keys.first().v.toDouble().coerceIn(MIN_SPEED, FASTEST_SPEED.toDouble())
            for ((a, b) in keys.zipWithNext()) {
                val easing = Easing.parse(b.e)
                val count = if (easing.isLinear) 1 else ceil((b.t - a.t) / 50_000_000.0).toInt().coerceIn(1, 250)
                val eased = if (easing.isLinear) null else NativeEngine.ease(easing.toString(), FloatArray(count) { (it + 1).toFloat() / count })
                for (i in 1..count) {
                    val u = i.toFloat() / count
                    val value = a.v.toDouble() + (b.v.toDouble() - a.v.toDouble()) * (eased?.get(i - 1) ?: u)
                    samples += (a.t + (b.t - a.t) * u).toDouble() / 1_000_000 to value.coerceIn(MIN_SPEED, FASTEST_SPEED.toDouble())
                }
            }
        }
        var item = 0.0
        points = samples.mapIndexed { i, (media, speed) ->
            if (i > 0) item += 2 * (media - samples[i - 1].first) / (speed + samples[i - 1].second)
            Point(media, speed, item)
        }
    }

    private fun itemAt(media: Double): Double {
        val first = points.first(); val last = points.last()
        if (!media.isFinite()) return if (media > 0.0) last.item else first.item
        if (media <= first.media) return first.item + (media - first.media) / first.speed
        if (media >= last.media) return last.item + (media - last.media) / last.speed
        val next = points.indexOfFirst { it.media > media }
        if (next <= 0) return last.item
        val a = points[next - 1]; val b = points[next]
        val acceleration = (b.speed - a.speed) / (b.item - a.item)
        val distance = media - a.media
        val time = if (abs(acceleration) < 1e-12) distance / a.speed
            else 2 * distance / (sqrt(a.speed * a.speed + 2 * acceleration * distance) + a.speed)
        return a.item + time
    }

    private fun mediaAt(item: Double): Double {
        val first = points.first(); val last = points.last()
        if (!item.isFinite()) return if (item > 0.0) last.media else first.media
        if (item <= first.item) return first.media + (item - first.item) * first.speed
        if (item >= last.item) return last.media + (item - last.item) * last.speed
        val next = points.indexOfFirst { it.item > item }
        if (next <= 0) return last.media
        val a = points[next - 1]; val b = points[next]
        val elapsed = item - a.item
        return a.media + a.speed * elapsed + (b.speed - a.speed) * elapsed * elapsed / (2 * (b.item - a.item))
    }

    fun mediaMs(localMs: Double): Double = remapped(localMs) ?: mediaAt(itemAt(origin) + localMs)
    fun localMs(mediaMs: Double): Double {
        if (remap == null) return itemAt(mediaMs) - itemAt(origin)
        return (0..400).map { span * it / 400 }.minBy { abs(remapped(it)!! - mediaMs) }
    }
    fun speed(localMs: Double): Float {
        if (remap != null) {
            val at = localMs.coerceIn(1.0, maxOf(1.0, span - 1))
            return (abs(remapped(at + 1)!! - remapped(at - 1)!!) / 2).toFloat()
        }
        val item = itemAt(origin) + localMs
        if (!item.isFinite()) return if (item > 0.0) points.last().speed.toFloat() else points.first().speed.toFloat()
        if (item <= points.first().item) return points.first().speed.toFloat()
        if (item >= points.last().item) return points.last().speed.toFloat()
        val next = points.indexOfFirst { it.item > item }
        if (next <= 0) return points.last().speed.toFloat()
        val a = points[next - 1]; val b = points[next]
        return (a.speed + (b.speed - a.speed) * (item - a.item) / (b.item - a.item)).toFloat()
    }
}

private class NodeKey(val node: XmlNode) {
    override fun equals(other: Any?) = other is NodeKey && other.node === node
    override fun hashCode() = System.identityHashCode(node)
}

private val timings = object : LinkedHashMap<NodeKey, VideoTiming>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<NodeKey, VideoTiming>) = size > 64
}

val Layer.videoTiming: VideoTiming
    get() = NodeKey(node).let { key -> synchronized(timings) { timings[key] } ?: VideoTiming(this).also { made -> synchronized(timings) { timings[key] = made } } }

fun Layer.steppedMs(timeMs: Double): Double {
    val effect = effects.firstOrNull { it["id"] == "absent.timequant" && it["hidden"] != "true" } ?: return timeMs
    if (endTime <= startTime) return timeMs
    val fps = effect.effectProperty("fps")?.valueAt(((timeMs - startTime) / (endTime - startTime)).toFloat())?.finiteFloat() ?: 8f
    if (!(fps > 0f)) return timeMs
    if ((effect.effectProperty("style")?.valueAt(0f)?.finiteFloat() ?: 0f) > 0.5f)
        return startTime + (maxOf(kotlin.math.ceil((timeMs - startTime) * fps / 1000 - 1e-6) - 1, 0.0) + 0.5) * 1000 / fps
    return startTime + kotlin.math.floor((timeMs - startTime) * fps / 1000 + 1e-4) * 1000 / fps
}

fun Layer.videoTimeUs(timeMs: Int, scene: Scene, timing: VideoTiming = videoTiming): Long {
    val fill = mediaFill ?: return 0
    val frame = scene.frameAt(timeMs)
    if (scene.fromAlight) return (bounded(fill, timing.mediaMs(steppedMs(frame * 1000.0 / scene.fps) - startTime)) * 1000 + 0.5).toLong()
    return (bounded(fill, timing.mediaMs(steppedMs(scene.frameTime(frame).toDouble()) - startTime)) * 1000).toLong() - 500
}

val Layer.loopStart: Int?
    get() {
        if (node["loop"] != "true") return null
        val start = node["inTime"]?.toIntOrNull() ?: 0
        return node["loopIn"]?.toIntOrNull()?.takeIf { it in 0..start } ?: start
    }

private fun Layer.bounded(fill: MediaFill, mapped: Double): Double {
    if (remapped) return mapped.coerceAtLeast(0.0)
    val from = loopStart ?: return mapped.coerceIn(fill.inTime.toDouble(), fill.outTime.toDouble().coerceAtLeast(fill.inTime.toDouble()))
    val span = (fill.outTime.toDouble() - from).coerceAtLeast(1.0)
    return from + ((mapped - from) % span + span) % span
}

fun exportFrameMs(timeMs: Int, fps: Int): Double = ((((timeMs + 1L) * fps + 999) / 1000) - 1) * 1000.0 / fps

internal fun Layer.localMs(timeMs: Double, scene: Scene): Double {
    val first = scene.frameAt(startTime)
    return timeMs - if (scene.frameStart(first) == startTime) first * 1000.0 / scene.fps else startTime.toDouble()
}

fun Layer.needsFrameInterpolation(timeMs: Double, scene: Scene, stamps: LongArray, fps: Int): Boolean =
    pairAround(timeMs, scene, stamps)?.let { needs(it, timeMs, scene, fps) } == true

fun Layer.exportFrame(timeMs: Double, scene: Scene, stamps: LongArray, fps: Int, playbackRate: Double = 1.0): FramePair? {
    val around = pairAround(timeMs, scene, stamps) ?: return null
    return when {
        needs(around, timeMs, scene, fps, playbackRate) -> around.pair
        fps == scene.fps && playbackRate == 1.0 -> null
        else -> FramePair(around.pair.a, around.pair.a, 0f)
    }
}

internal fun Layer.needs(around: Around, timeMs: Double, scene: Scene, fps: Int, playbackRate: Double = 1.0): Boolean =
    around.gap > 0 && videoTiming.speed(localMs(timeMs, scene)) * playbackRate * 1e6 / around.gap < fps * 0.99

data class FramePair(val a: Long, val b: Long, val t: Float)

internal class Around(val pair: FramePair, val gap: Long)

private const val PAIR_SNAP = 0.005

fun Layer.framePair(timeMs: Double, scene: Scene, stamps: LongArray): FramePair =
    pairAround(timeMs, scene, stamps)?.pair ?: stamps.firstOrNull()?.let { FramePair(it, it, 0f) } ?: FramePair(0L, 0L, 0f)

internal fun Layer.pairAround(timeMs: Double, scene: Scene, stamps: LongArray): Around? {
    val fill = mediaFill ?: return null
    if (stamps.isEmpty()) return null
    val loop = node["loop"] == "true"
    val first = (loopStart ?: fill.inTime) * 1000.0 - 500
    val last = fill.outTime * 1000.0 - 500
    val mapped = videoTiming.mediaMs(localMs(steppedMs(timeMs), scene))
    val us = if (!loop && mapped >= fill.outTime) last else bounded(fill, mapped) * 1000
    val i = stamps.atOrBefore(us)
    val gap = if (i + 1 < stamps.size) stamps[i + 1] - stamps[i] else if (i > 0) stamps[i] - stamps[i - 1] else 0
    fun held(at: Long) = Around(FramePair(at, at, 0f), gap)
    val a = stamps[i]
    val b = stamps.getOrNull(i + 1)
    if (a > last) return held(stamps[stamps.atOrBefore(last)])
    if (b == null || b > last) return held(a)
    if (a < first) return held(b)
    val t = ((us - a) / (b - a)).coerceIn(0.0, 1.0)
    return when {
        t < PAIR_SNAP -> held(a)
        t > 1 - PAIR_SNAP -> held(b)
        else -> Around(FramePair(a, b, t.toFloat()), gap)
    }
}

private fun LongArray.atOrBefore(us: Double): Int {
    val found = binarySearch(kotlin.math.floor(us).toLong())
    return if (found >= 0) found else (-found - 2).coerceAtLeast(0)
}

fun Layer.trimmedTo(start: Int, end: Int, mediaMs: Int = Int.MAX_VALUE, childMediaMs: ((Layer) -> Int)? = null): Layer {
    val oldStart = startTime
    val oldEnd = endTime
    val oldCut = nestedCut
    val fill = mediaFill
    val timing = if ((fill?.video == true || kind == "audio") && !remapped) VideoTiming(this) else null
    var from = start
    var to = end
    if (timing != null) {
        if (start < startTime) from = maxOf(start, startTime + minOf(0, timing.localMs(0.0).roundToInt()))
        if (end > endTime && mediaMs != Int.MAX_VALUE && node["loop"] != "true") to =minOf(end, maxOf(endTime, startTime + timing.localMs(mediaMs.toDouble()).roundToInt()))
    }
    var trimmed = withTimes(from, to)
    if (nested != null && from != startTime) {
        val cut = (oldCut + from - oldStart).coerceAtLeast(0)
        trimmed = trimmed.copy(node = trimmed.node.with("inTime", cut.takeIf { it > 0 }?.toString()))
    }
    if (timing != null) {
        val loopEnd = node["outTime"]?.toIntOrNull()
        val window = loopStart?.takeIf { loopEnd != null }
        if (from != startTime) {
            val media = timing.mediaMs((from - startTime).toDouble()).roundToInt()
            trimmed = trimmed.copy(node = if (window == null || loopEnd == null) trimmed.node.with("inTime", "${media.coerceAtLeast(0)}")
                else trimmed.node.with("inTime", "${window + Math.floorMod(media - window, (loopEnd - window).coerceAtLeast(1))}").with("loopIn", "$window"))
        }
        if (to != endTime && node["loop"] != "true") trimmed = trimmed.copy(node = trimmed.node.with("outTime", "${timing.mediaMs((to - startTime).toDouble()).roundToInt().coerceAtMost(mediaMs)}"))
    }
    return trimmed.extendedNested(oldStart, oldEnd, oldCut, childMediaMs)
}

private fun Layer.extendedNested(oldStart: Int, oldEnd: Int, oldCut: Int, childMediaMs: ((Layer) -> Int)?): Layer {
    val inner = nested ?: return this
    if (kind != "embedScene" || link != null || startTime >= oldStart && endTime <= oldEnd) return this
    if (node.children.any { it.name == "ai" && it["type"] == "video" }) return this
    if (node.child("frame") != null || remapped) return this
    val method = inner.retime
    if (method != "off" && !(method == "freeze" && inner.retimeIn == 0 && inner.retimeOut == 0)) return this
    val speed = if (method == "off") (node.child("speedMap")?.valueAt(0f)?.toDoubleOrNull() ?: node["speed"]?.toDoubleOrNull())?.takeIf { it > 0 && it.isFinite() } ?: 1.0 else 1.0
    val frameMs = (1000 / inner.fps.coerceAtLeast(1)).coerceAtLeast(1)
    var children = inner.node.children
    var total = inner.totalTime
    val leftExtraHost = if (startTime < oldStart) (oldStart - startTime - oldCut).coerceAtLeast(0) else 0
    if (leftExtraHost > 0) {
        val shift = (leftExtraHost * speed).roundToInt()
        if (shift > 0) {
            total += shift
            children = children.map { child ->
                if (child.name !in Scene.LAYER_TAGS) child
                else {
                    val item = Layer(child)
                    val shifted = item.movedTo(item.startTime + shift)
                    if (item.startTime <= frameMs && !item.timingLocked) {
                        shifted.trimmedTo(0, shifted.endTime, childMediaMs?.invoke(shifted) ?: Int.MAX_VALUE, childMediaMs).node
                    } else shifted.node
                }
            }
        }
    }
    val innerScene = Scene(inner.node.with("totalTime", "$total").copy(children = children))
    val neededEnd = ((nestedCut + endTime - startTime) * speed).roundToInt()
    val oldInnerEnd = maxOf(innerScene.totalTime, innerScene.layers.maxOfOrNull { it.endTime } ?: 0)
    if (neededEnd > oldInnerEnd) {
        children = children.map { child ->
            if (child.name !in Scene.LAYER_TAGS) child
            else {
                val item = Layer(child)
                if (item.endTime >= oldInnerEnd - frameMs && !item.timingLocked) {
                    item.trimmedTo(item.startTime, neededEnd, childMediaMs?.invoke(item) ?: Int.MAX_VALUE, childMediaMs).node
                } else child
            }
        }
        val boundaryFreeze = method == "freeze" && neededEnd > 0 && innerScene.frameStart(innerScene.frameAt(neededEnd)) == neededEnd
        total = maxOf(total, if (boundaryFreeze) neededEnd - 1 else neededEnd)
    }
    var nextNode = if (children !== inner.node.children || total != inner.totalTime) {
        node.withChild("scene", inner.node.with("totalTime", "$total").copy(children = children))
    } else node
    val pinned = nextNode["retimeLength"]?.toIntOrNull()
    if (pinned != null && pinned < nestedCut + endTime - startTime) nextNode = nextNode.with("retimeLength", null)
    return if (nextNode === node) this else copy(node = nextNode)
}

fun Layer.trimHitsSourceLimit(start: Boolean, wanted: Int, mediaMs: Int = Int.MAX_VALUE): Boolean =
    if (start) wanted < startTime && trimmedTo(wanted, endTime, mediaMs).startTime > wanted
    else wanted > endTime && trimmedTo(startTime, wanted, mediaMs).endTime < wanted

fun Scene.trimStartAt(layer: Layer, frame: Int): Layer? =
    frameStart(frame).takeIf { it > layer.startTime && showsAnyFrame(it, layer.endTime) }?.let { withEdgeMotions(layer, layer.trimmedTo(it, layer.endTime)) }

fun Scene.trimEndAt(layer: Layer, frame: Int): Layer? =
    frameEnd(frame).takeIf { it < layer.endTime && showsAnyFrame(layer.startTime, it) }?.let { withEdgeMotions(layer, layer.trimmedTo(layer.startTime, it)) }

fun Scene.canSplitAt(layer: Layer, frame: Int): Boolean {
    val cut = frameStart(frame)
    return cut > layer.startTime && showsAnyFrame(layer.startTime, cut - 1) && showsAnyFrame(cut, layer.endTime)
}

fun Scene.splitAt(layer: Layer, frame: Int, newId: Long): Pair<Layer, Layer>? {
    if (!canSplitAt(layer, frame)) return null
    val cut = frameStart(frame)
    val copied = layer.nested?.let { layer.copy(node = layer.node.withChild("scene", it.withCopiedLayerIds().node)) } ?: layer
    val second = copied.copy(node = copied.node.copy(children = copied.node.children.filterNot { it.name == "beatLink" }))
    return layer.trimmedTo(layer.startTime, cut - 1).withoutMotionMarks(MotionSlot.Out) to
        second.withId(newId).trimmedTo(cut, layer.endTime).withoutMotionMarks(MotionSlot.In)
}

fun Scene.withSplit(layer: Layer, frame: Int, newId: Long, nextId: () -> Long = Layer::newId): Scene? {
    val (first, second) = splitAt(layer, frame, newId) ?: return null
    val list = layers
    val index = list.indexOfFirst { it.id == layer.id }
    if (index < 0) return add(second)
    var end = index + 1
    if (!list.isMask(index)) while (end < list.size && list.isMask(end)) end++
    val cut = frameStart(frame)
    val lower = mutableListOf(first)
    val upper = mutableListOf(second)
    for (mask in list.subList(index + 1, end)) {
        val halves = splitAt(pinnedPath(mask).withPinnedClock(), frame, nextId())
        when {
            halves != null -> { lower += halves.first; upper += halves.second }
            mask.startTime >= cut || !showsAnyFrame(mask.startTime, cut - 1) -> upper += mask
            else -> lower += mask
        }
    }
    val split = withLayers(list.subList(0, index) + lower + upper + list.subList(end, list.size))
    val out = layer.motion(MotionSlot.Out)?.takeIf { it.transition } ?: return split
    return split.update(out.partner) { next ->
        next.motion(MotionSlot.In)?.takeIf { it.transition && it.partner == layer.id }
            ?.let { next.copy(node = next.node.with(MotionSlot.In.attr, it.copy(partner = newId).toString())) } ?: next
    }
}

fun Layer.retimedVideo(start: Int, wanted: Int): Layer {
    if (wanted <= start) return this
    val timing = VideoTiming(this)
    val length = endTime - startTime
    if (length <= 0) return copy(node = node.with("startTime", "$start").with("endTime", "$wanted"))
    val span = timing.mediaMs(length.toDouble()) - timing.mediaMs(0.0)
    val keyed = node.child("speedMap")?.takeIf { it.isKeyframed }
    val top = keyed?.keyframes?.mapNotNull { it.v.finiteFloat() }?.maxOrNull() ?: 0f
    val raw = span / (wanted - start)
    val end = when {
        keyed != null -> if (top * length / (wanted - start) > FASTEST_SPEED) start + ceil(top * length / FASTEST_SPEED).toInt() else wanted
        span <= 0.0 || raw in SLOWEST_SPEED.toDouble()..FASTEST_SPEED.toDouble() -> wanted
        else -> start + (span / raw.coerceIn(SLOWEST_SPEED.toDouble(), FASTEST_SPEED.toDouble())).roundToInt().coerceAtLeast(1)
    }
    val speed = (span / (end - start)).toFloat().coerceIn(SLOWEST_SPEED, FASTEST_SPEED)
    val k = length.toFloat() / (end - start)
    var n = node.with("startTime", "$start").with("endTime", "$end")
    n = if (keyed != null) n.withChild("speedMap", keyed.withKeyframes(keyed.keyframes.map { key ->
        key.v.finiteFloat()?.let { key.copy(v = (it * k).coerceAtLeast(MIN_SPEED.toFloat()).toString()) } ?: key
    })).with("speed", null)
        else n.withChild("speedMap", null).with("speed", speed.toString())
    return copy(node = n)
}

fun Layer.timeStretchedTo(end: Int): Layer {
    if (end <= startTime || end == endTime || endTime <= startTime) return this
    if (remapped) return copy(node = node.with("endTime", "$end"))
    var n = retimedVideo(startTime, end).node
    val k = ((n["endTime"]?.toIntOrNull() ?: end) - startTime).toDouble() / (endTime - startTime)
    if (nested != null) {
        n["inTime"]?.toIntOrNull()?.let { n = n.with("inTime", "${(it * k).roundToInt()}") }
        n["retimeLength"]?.toIntOrNull()?.let { n = n.with("retimeLength", "${(it * k).roundToInt()}") }
    }
    return copy(node = n)
}

fun Layer.withVideoSpeedMap(map: XmlNode): Layer {
    val old = VideoTiming(this)
    var changed = copy(node = node.withChild("speedMap", map).with("speed", null))
    val timing = VideoTiming(changed)
    val duration = (timing.localMs(old.mediaMs((endTime - startTime + 1).toDouble())).coerceIn(2.0, maxOf(2.0, (Int.MAX_VALUE.toLong() - startTime).toDouble())).roundToInt() - 1).coerceAtLeast(1)
    fun adjust(n: XmlNode): XmlNode {
        if (n.name == "speedMap" || n.name == "scene") return n
        if (n.name == "kf") {
            val local = (n["t"]?.finiteDouble() ?: 0.0) * (endTime - startTime)
            return n.with("t", (timing.localMs(old.mediaMs(local)) / duration).toString())
        }
        return n.copy(children = n.children.map(::adjust))
    }
    changed = changed.copy(node = adjust(changed.node).with("endTime", "${startTime + duration}"))
    val keys = map.keyframes
    if (keys.isEmpty()) {
        val value = map["value"] ?: "1"
        changed = changed.copy(node = changed.node.copy(children = changed.node.children.filterNot { it.name == "speedMap" })
            .with("speed", value.takeUnless { it.toFloatOrNull() == 1f }))
    }
    return changed
}

fun Layer.atVideoTime(timeMs: Int, fps: Int): Layer {
    val timing = VideoTiming(this)
    val frame = frameOfMs(timeMs.toLong(), fps)
    fun ns(ms: Double) = (timing.mediaMs(ms - startTime) * 1_000_000).toFloat()
    return copy(t = ns(timeMs.toDouble()), snap = ns(frame * 1000 / fps - 0.5)..ns((frame + 1) * 1000 / fps - 0.5))
}

private fun Layer.speedKeyFrame(timing: VideoTiming, key: Keyframe, fps: Int): Long =
    frameOfMs((startTime + timing.localMs(key.t.toDouble() / 1_000_000)).roundToLong(), fps)

fun Layer.withSpeedKeyframeToggled(projectTime: Int, fps: Int): Layer {
    val local = (projectTime - startTime).toDouble()
    val timing = VideoTiming(this)
    val media = (timing.mediaMs(local) * 1_000_000).toFloat()
    val map = node.child("speedMap") ?: XmlNode("speedMap", mapOf("value" to (node["speed"] ?: "1")))
    val keys = map.keyframes
    val here = keys.indexOfFirst { speedKeyFrame(timing, it, fps) == frameOfMs(projectTime.toLong(), fps) }
    val changed = if (here >= 0) {
        if (keys.size == 1) map.copy(children = map.children.filterNot { it.name == "kf" }).with("value", keys[0].v)
        else map.withKeyframes(keys.filterIndexed { index, _ -> index != here })
    } else {
        val next = keys.indexOfFirst { it.t > media }
        val value = timing.speed(local).toString()
        val inserted = Keyframe(media, value)
        if (next > 0 && Easing.parse(keys[next].e).let { it.type == "cubicBezier" && !it.isLinear } && keys[next - 1].v.finiteFloat() != null && keys[next].v.finiteFloat() != null && keys[next].t > keys[next - 1].t) {
            val a = keys[next - 1]; val b = keys[next]
            val curve = Easing.parse(b.e)
            val split = splitSpeedBezier(curve, (media - a.t) / (b.t - a.t))
            val speed = a.v.toFloat() + (b.v.toFloat() - a.v.toFloat()) * curve.at((media - a.t) / (b.t - a.t))
            map.withKeyframes(keys.mapIndexed { i, key -> if (i == next) key.copy(e = split.second.toString()) else key } +
                inserted.copy(v = speed.coerceAtLeast(MIN_SPEED.toFloat()).toString(), e = split.first.toString()))
        } else map.withKeyframes(keys + inserted)
    }
    return copy(node = node.withChild("speedMap", changed))
}

private fun Layer.speedKeyIndex(timing: VideoTiming, projectTime: Int, fps: Int): Int =
    node.child("speedMap")?.keyframes.orEmpty().indexOfFirst { speedKeyFrame(timing, it, fps) == frameOfMs(projectTime.toLong(), fps) }

fun Layer.speedKeyMs(projectTime: Int, fps: Int): Double {
    val timing = videoTiming
    val here = speedKeyIndex(timing, projectTime, fps)
    return if (here >= 0) node.child("speedMap")!!.keyframes[here].t / 1e6 else timing.mediaMs((projectTime - startTime).toDouble())
}

fun Layer.withSpeedAt(projectTime: Int, fps: Int, speed: Float): Layer {
    val map = node.child("speedMap")?.takeIf { it.isKeyframed } ?: return withNormalSpeed(speed)
    val keys = map.keyframes
    val here = speedKeyIndex(videoTiming, projectTime, fps)
    val key = keys.getOrNull(here)?.copy(v = speed.toString()) ?: Keyframe((speedKeyMs(projectTime, fps) * 1_000_000).toFloat(), speed.toString())
    return withVideoSpeedMap(map.withKeyframes(keys.filterIndexed { i, _ -> i != here } + key))
}

enum class SpeedRamp(@StringRes val label: Int, val points: List<Pair<Float, Float>>) {
    Montage(R.string.timing_ramp_montage, listOf(0f to 1f, 0.25f to 2.5f, 0.5f to 0.6f, 0.75f to 2.5f, 1f to 1f)),
    Hero(R.string.timing_ramp_hero, listOf(0f to 2.5f, 0.4f to 0.3f, 0.6f to 0.3f, 1f to 2.5f)),
    Bullet(R.string.timing_ramp_bullet, listOf(0f to 3f, 0.3f to 0.2f, 0.7f to 0.2f, 1f to 3f)),
    JumpCut(R.string.timing_ramp_jump_cut, listOf(0f to 1f, 0.4f to 1f, 0.5f to 4f, 0.6f to 1f, 1f to 1f)),
    FlashIn(R.string.timing_ramp_flash_in, listOf(0f to 4f, 0.4f to 1f, 1f to 1f)),
    FlashOut(R.string.timing_ramp_flash_out, listOf(0f to 1f, 0.6f to 1f, 1f to 4f)),
}

const val RAMP_EASE = "cubicBezier 0.42 0.0 0.58 1.0"

private const val HOLD_RAMP_NS = 250_000f
private const val HOLD_SPAN_NS = 500_000f

fun Layer.withFreezeFrame(projectTime: Int, holdMs: Int, fps: Int): Layer? {
    if (projectTime <= startTime || projectTime >= endTime || holdMs <= 0) return null
    val local = (projectTime - startTime).toDouble()
    val timing = VideoTiming(this)
    val near = node.child("speedMap")?.keyframes.orEmpty().firstOrNull { speedKeyFrame(timing, it, fps) == frameOfMs(projectTime.toLong(), fps) }
    val keyed = if (near != null) this else withSpeedKeyframeToggled(projectTime, fps)
    val map = keyed.node.child("speedMap") ?: return null
    val keys = map.keyframes
    val media = (timing.mediaMs(local) * 1_000_000).toFloat()
    val at = near ?: keys.minByOrNull { abs(it.t - media) } ?: return null
    val ramp = maxOf(HOLD_RAMP_NS, 2 * Math.ulp(at.t))
    val t1 = at.t + ramp
    val t2 = t1 + maxOf(HOLD_SPAN_NS, 2 * Math.ulp(t1))
    val t3 = t2 + maxOf(ramp, 2 * Math.ulp(t2))
    val s = (at.v.finiteDouble() ?: 1.0).coerceAtLeast(MIN_SPEED)
    val e1 = (t1 - at.t) / 1e6
    val d = (t2 - t1) / 1e6
    val e2 = (t3 - t2) / 1e6
    val r = holdMs + (e1 + d + e2) / s
    val b = r * s - 2 * (e1 + e2) - d
    val hold = ((-b + sqrt(b * b + 4 * r * d * s)) / (2 * r)).coerceAtLeast(MIN_SPEED)
    val text = String.format(java.util.Locale.US, "%.9f", hold)
    val kept = keys.filter { it.t <= at.t || it.t > t3 }
    return keyed.withVideoSpeedMap(map.withKeyframes(kept + Keyframe(t1, text) + Keyframe(t2, text) + Keyframe(t3, at.v)))
}

fun Layer.withKeyframesMoved(from: Int, to: Int, scene: Scene, scope: KeyScope? = null): Layer {
    val length = endTime - startTime
    val target = scene.frameStart(to).coerceIn(startTime, endTime)
    if (length <= 0 || scene.frameAt(target) == from) return this
    val timing = VideoTiming(this)
    val map = node.child("speedMap").takeIf { scope?.ref == SpeedRef }
    fun keyAt(frame: Int) = { t: Float -> scene.frameAt(timeOf(t)) == frame }
    val speedMoves = { t: Float -> scene.frameAt(startTime + timing.localMs(t / 1e6).roundToInt()) == from }
    if (map == null || map.keyframes.none { speedMoves(it.t) }) {
        if (scope?.ref == SpeedRef) return this
        return withScopedKeys(scope) { it.allKeysMoved((target - startTime).toFloat() / length, keyAt(from), keyAt(scene.frameAt(target))) }
    }
    fun shifted(media: Double) = VideoTiming(copy(node = node.withChild("speedMap", map.keysMoved((media * 1e6).toFloat(), speedMoves) { false })))
    var lo = timing.mediaMs(0.0)
    var hi = timing.mediaMs(length.toDouble())
    repeat(40) {
        val mid = (lo + hi) / 2
        if (shifted(mid).localMs(mid) < target - startTime) lo = mid else hi = mid
    }
    val media = (lo + hi) / 2
    val after = shifted(media)
    fun landing(media: Double) = scene.frameAt(startTime + after.localMs(media).roundToInt())
    val landed = landing(media)
    return withVideoSpeedMap(map.keysMoved((media * 1e6).toFloat(), speedMoves) { landing(it / 1e6) == landed })
}

private fun Layer.withScopedKeys(scope: KeyScope?, change: (XmlNode) -> XmlNode): Layer = when {
    scope == null -> copy(node = change(node))
    scope.ref != null -> {
        splitRefsFor(scope.ref)?.let { refs ->
            return refs.fold(this) { acc, r -> acc.element(r)?.let { acc.withElement(r, change(it)) } ?: acc }
        }
        val base = when {
            scope.ref in PropRef.LocationAxes && !hasSplitLocation -> splitLocation()
            scope.ref in PropRef.TiltAxes && !hasSplitTilt -> splitTilt()
            else -> this
        }
        base.element(scope.ref)?.let { base.withElement(scope.ref, change(it)) } ?: base
    }
    else -> withEffect(scope.effectIndex, change)
}

private val XmlNode.time: Float get() = this["t"]?.finiteFloat() ?: 0f

private fun XmlNode.keysMoved(to: Float, moving: (Float) -> Boolean, colliding: (Float) -> Boolean): XmlNode {
    val keys = children.filter { it.name == "kf" }
    val moved = keys.lastOrNull { moving(it.time) } ?: return this
    val kept = keys.filter { it !== moved && !colliding(it.time) } + moved.with("t", String.format(java.util.Locale.US, "%.6f", to))
    return copy(children = children.filterNot { it.name == "kf" } + kept.sortedBy { it.time })
}

private fun XmlNode.allKeysMoved(to: Float, moving: (Float) -> Boolean, colliding: (Float) -> Boolean): XmlNode = when {
    name == "speedMap" || name == "scene" || children.isEmpty() -> this
    else -> copy(children = children.map { it.allKeysMoved(to, moving, colliding) }).keysMoved(to, moving, colliding)
}

private fun splitSpeedBezier(curve: Easing, x: Float): Pair<Easing, Easing> {
    if (curve.type != "cubicBezier" || curve.p.size < 4) return Easing.Linear to Easing.Linear
    data class P(val x: Float, val y: Float)
    fun mix(a: P, b: P, t: Float) = P(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)
    val p0 = P(0f, 0f); val p1 = P(curve.p[0], curve.p[1]); val p2 = P(curve.p[2], curve.p[3]); val p3 = P(1f, 1f)
    var lo = 0f; var hi = 1f
    repeat(24) {
        val t = (lo + hi) / 2
        val u = 1 - t
        val at = 3 * u * u * t * p1.x + 3 * u * t * t * p2.x + t * t * t
        if (at < x) lo = t else hi = t
    }
    val t = (lo + hi) / 2
    val a = mix(p0, p1, t); val b = mix(p1, p2, t); val c = mix(p2, p3, t)
    val d = mix(a, b, t); val e = mix(b, c, t); val point = mix(d, e, t)
    fun unit(v: Float) = v.coerceIn(0f, 1f)
    val left = Easing("cubicBezier", listOf(unit(a.x / point.x), unit(a.y / point.y.coerceAtLeast(1e-6f)),
        unit(d.x / point.x), unit(d.y / point.y.coerceAtLeast(1e-6f))))
    val right = Easing("cubicBezier", listOf(unit((e.x - point.x) / (1 - point.x)), unit((e.y - point.y) / (1 - point.y).coerceAtLeast(1e-6f)),
        unit((c.x - point.x) / (1 - point.x)), unit((c.y - point.y) / (1 - point.y).coerceAtLeast(1e-6f))))
    return left to right
}

fun Layer.withSlowestSpeed(): Layer {
    if (kind != "audio" && mediaFill?.video != true) return this
    val map = node.child("speedMap")
    if (map?.isKeyframed == true) return this
    val raw = (map?.get("value") ?: node["speed"])?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0 } ?: return this
    if (raw >= SLOWEST_SPEED - 1e-6) return this
    val length = (endTime - startTime).toLong()
    val shorter = (length * raw / SLOWEST_SPEED).roundToLong().coerceIn(1L, length.coerceAtLeast(1L))
    var n = node.with("endTime", "${startTime + shorter}")
    n = if (map != null) n.withChild("speedMap", map.with("value", SLOWEST_SPEED.toString())) else n.with("speed", SLOWEST_SPEED.toString())
    return copy(node = n)
}

fun Scene.withSlowestSpeeds(): Scene = layers.fold(this) { scene, layer ->
    val fixed = layer.withSlowestSpeed()
    if (fixed === layer) scene else scene.update(layer.id) { fixed }
}
