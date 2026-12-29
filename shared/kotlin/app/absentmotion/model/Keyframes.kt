package app.absentmotion.model

import androidx.annotation.StringRes
import app.absentmotion.R
import app.absentmotion.engine.NativeEngine
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

data class Keyframe(val t: Float, val v: String, val e: String? = null, val gen: String? = null, val extra: Map<String, String> = emptyMap())

private val KnownKeyAttributes = setOf("t", "v", "e", "gen")

data class PropRef(val kind: Kind, val name: String, val effectIndex: Int = -1) {
    enum class Kind { Transform, Child, Property, Effect }

    companion object {
        val Location = PropRef(Kind.Transform, "location")
        val LocationX = PropRef(Kind.Transform, "locationX")
        val LocationY = PropRef(Kind.Transform, "locationY")
        val LocationZ = PropRef(Kind.Transform, "locationZ")
        val Scale = PropRef(Kind.Transform, "scale")
        val Pivot = PropRef(Kind.Transform, "pivot")
        val Rotation = PropRef(Kind.Transform, "rotation")
        val Skew = PropRef(Kind.Transform, "skew")
        val Tilt = PropRef(Kind.Transform, "tilt")
        val TiltX = PropRef(Kind.Transform, "tiltX")
        val TiltY = PropRef(Kind.Transform, "tiltY")
        val Opacity = PropRef(Kind.Transform, "opacity")
        val FillColor = PropRef(Kind.Child, "fillColor")
        val LocationAxes = listOf(LocationX, LocationY, LocationZ)
        val TiltAxes = listOf(TiltX, TiltY)
        fun effect(index: Int, name: String) = PropRef(Kind.Effect, name, index)
        fun shape(name: String) = PropRef(Kind.Property, name)
    }
}

data class KeyScope(val ref: PropRef? = null, val effectIndex: Int = -1)

data class Easing(val type: String, val p: List<Float> = emptyList(), val prefixes: List<String> = emptyList()) {
    override fun toString(): String = (prefixes + type + p.map { it.toString() }).joinToString(" ")

    fun at(u: Float): Float {
        if (type == "cubicBezier" && p.size >= 4) {
            var x = if (u.isFinite()) u.toDouble() else if (u > 0f) 1.0 else 0.0
            val reversed = prefixes.count { it == "reverse" } % 2 == 1
            if (reversed) x = 1 - x
            var v = cubicBezier(p[0].toDouble(), p[1].toDouble(), p[2].toDouble(), p[3].toDouble(), x)
            if (!v.isFinite()) v = x
            if (reversed) v = 1 - v
            return v.coerceIn(-Float.MAX_VALUE.toDouble(), Float.MAX_VALUE.toDouble()).toFloat()
        }
        return NativeEngine.ease(toString(), u)
    }

    fun with(index: Int, value: Float) = copy(p = p.toMutableList().also { it[index] = value })

    val isLinear: Boolean get() = type == "linear" || (type == "cubicBezier" && p == listOf(0f, 0f, 1f, 1f))

    companion object {
        val Linear = Easing("linear")

        private val parsed = java.util.concurrent.ConcurrentHashMap<String, Easing>()

        fun parse(text: String?): Easing {
            if (text == null) return Linear
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return Linear
            parsed[trimmed]?.let { return it }
            val easing = parseText(trimmed)
            if (parsed.size > 512) parsed.clear()
            parsed[trimmed] = easing
            return easing
        }

        private fun parseText(text: String): Easing {
            val parts = text.splitWhitespace()
            val prefixes = parts.takeWhile { it == "local" || it == "reverse" }
            val type = parts.getOrNull(prefixes.size) ?: return Linear
            val count = when (type) {
                "linear" -> 0
                "cubicBezier", "elastic" -> 4
                "cyclic" -> (parts.size - prefixes.size - 1).let { n -> if (n >= 7) 7 else if (n >= 6) 6 else 5 }
                "random" -> if (parts.size - prefixes.size - 1 < 6) 3 else 6
                "bounce", "step", "elasticStep" -> 2
                else -> return Linear
            }
            val values = parts.drop(prefixes.size + 1).map { it.finiteFloat() ?: return Linear }
            if (values.size < count) return Linear
            return Easing(type, values.take(count), prefixes)
        }

        private fun String.splitWhitespace(): List<String> {
            val out = ArrayList<String>(8)
            var at = 0
            while (at < length) {
                while (at < length && this[at].isWhitespace()) at++
                val start = at
                while (at < length && !this[at].isWhitespace()) at++
                if (at > start) out += substring(start, at)
            }
            return out
        }
    }
}

private fun XmlNode.keyTime(): Float? = (this["t"]?.toFloatOrNull() ?: 0f).takeIf { it.isFinite() }

val XmlNode.keyframes: List<Keyframe>
    get() = keyCache ?: children.filter { it.name == "kf" }.mapNotNull { n ->
        n.keyTime()?.let { Keyframe(it, n["v"] ?: "", n["e"], n["gen"], n.attrs - KnownKeyAttributes) }
    }.sortedBy { it.t }.also { keyCache = it }

val XmlNode.isKeyframed: Boolean get() = children.any { it.name == "kf" && it.keyTime() != null }

fun XmlNode.withKeyframes(keys: List<Keyframe>): XmlNode = copy(
    attrs = attrs - "value",
    children = children.filterNot { it.name == "kf" } + keys.sortedBy { it.t }.map { k ->
        val attrs = linkedMapOf("t" to String.format(Locale.US, "%.6f", k.t), "v" to k.v)
        if (k.e != null) attrs["e"] = k.e
        if (k.gen != null) attrs["gen"] = k.gen
        attrs.putAll(k.extra)
        XmlNode("kf", attrs)
    },
)

fun XmlNode.valueAt(time: Float): String? = valueAt(time, 1f, 0L)

fun XmlNode.valueAt(time: Float, durationSec: Float, seed: Long = 0L): String? {
    val base = baseValueAt(time) ?: return null
    val expr = this["expr"]?.trim()
    if (expr.isNullOrEmpty() || !time.isFinite()) return base
    return Expressions.evalVector(expr, base, time, durationSec, seed, keyframes) { nt, comp ->
        val raw = baseValueAt(nt) ?: return@evalVector 0f
        raw.split(',').getOrNull(comp)?.trim()?.toFloatOrNull() ?: 0f
    }
}

private fun XmlNode.baseValueAt(time: Float): String? {
    val keys = keyframes
    if (keys.isEmpty()) return this["value"]
    if (!time.isFinite()) return if (time > 0f) keys.last().v else keys.first().v
    val t = loopTime(time, keys.first().t, keys.last().t)
    if (!t.isFinite() || t <= keys.first().t) return keys.first().v
    if (t >= keys.last().t) return keys.last().v
    val next = keys.indexOfFirst { it.t > t }
    if (next <= 0) return keys.last().v
    val a = keys[next - 1]
    val b = keys[next]
    val u = (t - a.t) / (b.t - a.t)
    val easing = b.e
    if (easing == HoldEasing) return a.v
    val factor = if (easing.isNullOrEmpty()) u else {
        val parsed = Easing.parse(easing)
        if (parsed.type == "cubicBezier") parsed.at(u) else NativeEngine.ease(easing, u)
    }
    return blend(a.v, b.v, factor)
}

fun XmlNode.keySegment(time: Float): Int {
    val keys = keyframes
    if (keys.isEmpty() || !time.isFinite()) return 0
    val t = loopTime(time, keys.first().t, keys.last().t)
    return keys.count { it.t <= t }
}

private fun XmlNode.loopTime(t: Float, start: Float, end: Float): Float {
    val mode = when (this["loop"]) { "repeat" -> 1; "pingpong" -> 2; else -> return t }
    val span = end - start
    if (span <= 1e-6f || t < start) return t
    val pause = (this["loopPause"]?.toFloatOrNull()?.takeIf { it.isFinite() } ?: 0f).coerceIn(0f, 0.95f)
    val cycle = if (mode == 2) 2 * span + pause else span + pause
    val phase = (t - start) % cycle
    return when {
        phase < span -> start + phase
        mode == 1 || phase < span + pause -> end
        phase < 2 * span + pause -> start + (2 * span + pause - phase)
        else -> start
    }
}

private fun bezierAt(a: Double, b: Double, s: Double): Double {
    val c1 = 3 * a
    val c2 = 3 * (b - a) - c1
    val c3 = 1 - c1 - c2
    return ((c3 * s + c2) * s + c1) * s
}

private fun bezierSlope(a: Double, b: Double, s: Double): Double {
    val c1 = 3 * a
    val c2 = 3 * (b - a) - c1
    val c3 = 1 - c1 - c2
    return (3 * c3 * s + 2 * c2) * s + c1
}

private fun cubicBezier(x1: Double, y1: Double, x2: Double, y2: Double, u: Double): Double {
    val cx1 = x1.coerceIn(0.0, 1.0)
    val cx2 = x2.coerceIn(0.0, 1.0)
    if (u <= 0) return u * (if (cx1 > 0) y1 / cx1 else if (y1 == 0.0 && cx2 > 0) y2 / cx2 else 0.0)
    if (u >= 1) return 1 + (u - 1) * (if (cx2 < 1) (y2 - 1) / (cx2 - 1) else if (y2 == 1.0 && cx1 < 1) (y1 - 1) / (cx1 - 1) else 0.0)
    var s = u
    var found = false
    for (i in 0 until 8) {
        val miss = bezierAt(cx1, cx2, s) - u
        if (abs(miss) < 1e-5) {
            found = s >= 0 && s <= 1
            break
        }
        val slope = bezierSlope(cx1, cx2, s)
        if (abs(slope) < 1e-6) break
        s -= miss / slope
    }
    if (!found) {
        var lo = 0.0
        var hi = 1.0
        for (i in 0 until 60) {
            s = (lo + hi) / 2
            if (bezierAt(cx1, cx2, s) < u) lo = s else hi = s
        }
    }
    return bezierAt(y1, y2, s)
}

private val XmlNode.linkedComponents: Set<Int>
    get() = children.filter { it.name == "valueLink" }.map { it["component"]?.toIntOrNull() ?: 0 }.toSet()

private fun XmlNode.fullyLinked(width: Int): Boolean = linkedComponents.let { it.isNotEmpty() && (width <= 1 || (0 until width).all(it::contains)) }

fun XmlNode.withValueAt(t: Float, value: String, snap: ClosedFloatingPointRange<Float>): XmlNode {
    val linked = linkedComponents
    if (linked.isNotEmpty()) {
        val parts = value.split(",")
        if (fullyLinked(parts.size)) return this
        val kept = (valueAt(t) ?: this["value"])?.split(",") ?: return this
        return copy(children = children.filterNot { it.name == "valueLink" }).withValueAt(t, parts.indices.joinToString(",") { i -> if (i in linked) kept.getOrElse(i) { parts[i] } else parts[i] }, snap)
            .let { it.copy(children = it.children + children.filter { c -> c.name == "valueLink" }) }
    }
    if (!isKeyframed) return with("value", value)
    val keys = keyframes
    if (keys.any { it.gen == "sprite" }) {
        val was = valueAt(t)?.split(",")?.map { it.trim().toFloatOrNull() }
        val now = value.split(",").map { it.trim().toFloatOrNull() }
        if (was != null && was.size == now.size && was.none { it == null } && now.none { it == null }) {
            val shift = now.indices.map { now[it]!! - was[it]!! }
            return withKeyframes(keys.map { key ->
                val v = key.v.split(",").map { it.trim().toFloatOrNull() }
                if (key.gen != "sprite" || v.size != shift.size || v.any { it == null }) key
                else key.copy(v = formatFloats(FloatArray(v.size) { v[it]!! + shift[it] }))
            })
        }
    }
    val here = keys.indexOfFirst { it.t in snap }
    return withKeyframes(if (here >= 0) keys.toMutableList().also { it[here] = it[here].copy(t = minOf(it[here].t, t), v = value) } else keys + Keyframe(t, value))
}

fun XmlNode.keyframeAt(snap: ClosedFloatingPointRange<Float>): Int = keyframes.indexOfFirst { it.t in snap }

fun XmlNode.withKeyframeToggled(t: Float, snap: ClosedFloatingPointRange<Float>): XmlNode {
    if (fullyLinked((valueAt(t) ?: this["value"])?.split(",")?.size ?: 1)) return this
    val keys = keyframes
    val here = keyframeAt(snap)
    return when {
        here < 0 -> withKeyframes(keys + Keyframe(t, valueAt(t) ?: return this))
        keys.size == 1 -> copy(children = children.filterNot { it.name == "kf" }).with("value", keys[0].v)
        else -> withKeyframes(keys - keys[here])
    }
}

fun XmlNode.withoutKeyframes(t: Float): XmlNode {
    if (!isKeyframed) return this
    val value = valueAt(t) ?: return this
    return copy(children = children.filterNot { it.name == "kf" }).with("value", value)
}

fun List<Keyframe>.stretchAt(snap: ClosedFloatingPointRange<Float>): Int {
    val on = indexOfFirst { it.t in snap }
    if (on >= 0) return if (on > 0) on else if (size > 1) 1 else -1
    val next = indexOfFirst { it.t > snap.endInclusive }
    return if (next > 0 && this[next - 1].t < snap.start) next else -1
}

fun XmlNode.stretchAt(snap: ClosedFloatingPointRange<Float>): Int = keyframes.stretchAt(snap)

fun XmlNode.retimed(oldStart: Int, oldEnd: Int, newStart: Int, newEnd: Int): XmlNode {
    if (name == "speedMap" || name == "scene") return this
    if (name == "kf") {
        val t = this["t"]?.finiteFloat() ?: return this
        val ms = oldStart + t * (oldEnd - oldStart)
        return with("t", String.format(Locale.US, "%.6f", (ms - newStart) / (newEnd - newStart).coerceAtLeast(1)))
    }
    val paused = this["loopPause"]?.finiteFloat()?.let { pause ->
        with("loopPause", (pause * (oldEnd - oldStart) / (newEnd - newStart).coerceAtLeast(1)).coerceIn(0f, 0.95f).toString())
    } ?: this
    return if (children.isEmpty()) paused else paused.copy(children = children.map { it.retimed(oldStart, oldEnd, newStart, newEnd) })
}

private fun blend(a: String, b: String, u: Float): String {
    if (a.startsWith("#") && b.startsWith("#")) {
        val x = parseColor(a) ?: return a
        val y = parseColor(b) ?: return a
        var out = 0
        for (shift in intArrayOf(24, 16, 8, 0)) {
            val from = (x ushr shift) and 0xff
            val to = (y ushr shift) and 0xff
            out = out or ((from + (to - from) * u).roundToInt().coerceIn(0, 255) shl shift)
        }
        return formatColor(out)
    }
    val p = a.toBooleanStrictOrNull()
    val q = b.toBooleanStrictOrNull()
    if (p != null && q != null) {
        val from = if (p) 1f else 0f
        return (from + ((if (q) 1f else 0f) - from) * u >= 0.5f).toString()
    }
    val x = a.split(',').map { it.trim().finiteFloat() }
    val y = b.split(',').map { it.trim().finiteFloat() }
    if (x.size != y.size || x.any { it == null } || y.any { it == null }) return if (u < 1f) a else b
    return formatFloats(FloatArray(x.size) { x[it]!! + (y[it]!! - x[it]!!) * u })
}

data class EasingPreset(@StringRes val label: Int, val easing: Easing)

object EasingCatalog {
    private val BEZIER = R.string.keyframe_easing_cubic_bezier
    val families: List<List<EasingPreset>> = listOf(
        listOf(
            EasingPreset(BEZIER, Easing.Linear),
            EasingPreset(BEZIER, Easing("cubicBezier", listOf(0.42f, 0f, 1f, 1f))),
            EasingPreset(BEZIER, Easing("cubicBezier", listOf(0f, 0f, 0.58f, 1f))),
            EasingPreset(BEZIER, Easing("cubicBezier", listOf(0.42f, 0f, 0.58f, 1f))),
        ),
        listOf(
            EasingPreset(R.string.keyframe_easing_bounce, Easing("bounce", listOf(0.3f, 0.8f))),
            EasingPreset(R.string.keyframe_easing_elastic, Easing("elastic", listOf(0.25f, 1f, 0.5f, 1f))),
            EasingPreset(R.string.keyframe_easing_cyclic, Easing("cyclic", listOf(0.2857143f, 0f, 0.5f, 0f, 0f))),
            EasingPreset(R.string.keyframe_easing_random, Easing("random", listOf(0.5f, 0.5f, 0.5f, 0.5f, 0.5f, 0f))),
        ),
        listOf(
            EasingPreset(R.string.keyframe_easing_steps, Easing("step", listOf(0.25f, 0f))),
            EasingPreset(R.string.keyframe_easing_elastic_steps, Easing("elasticStep", listOf(0.2f, 0.5f))),
        ),
    )

    fun familyOf(easing: Easing): Int = families.indexOfFirst { f -> f.any { it.easing.type == easing.type } }.coerceAtLeast(0)

    fun presetOf(easing: Easing): EasingPreset {
        val family = families[familyOf(easing)]
        val base = easing.copy(prefixes = emptyList())
        return family.firstOrNull { matches(it.easing, base) } ?: family.firstOrNull { it.easing.type == base.type } ?: family[0]
    }

    fun matches(a: Easing, b: Easing): Boolean = (a.isLinear && b.isLinear) ||
        (a.type == b.type && a.p.size == b.p.size && a.p.zip(b.p).all { (x, y) -> abs(x - y) <= 1e-6f })
}

class EasingHandle(
    val x: Float,
    val y: Float,
    val param: Boolean = false,
    val fromX: Float? = null,
    val fromY: Float? = null,
    val lineParam: Boolean = param,
    val lineAccent: Boolean = false,
    val dashed: Boolean = false,
    val allowOvershoot: Boolean = false,
    val dampingFactor: Float = 1f,
    val moved: (x: Float, y: Float) -> Easing,
)

private const val BEZIER_LOW = -2f
private const val BEZIER_HIGH = 3f

private const val SHORTEST = 0.02f

private fun Easing.param(i: Int, default: Float, lo: Float, hi: Float): Float =
    (p.getOrNull(i)?.takeIf { it.isFinite() } ?: default).coerceIn(lo, hi)

private fun legal(v: Float, lo: Float, hi: Float, keep: Float): Float = if (v.isNaN()) keep else v.coerceIn(lo, hi)

fun Easing.handles(): List<EasingHandle> {
    if (prefixes.count { it == "reverse" } % 2 == 1) {
        return copy(prefixes = emptyList()).handles().map { h ->
            EasingHandle(
                1 - h.x, 1 - h.y, h.param, h.fromX?.let { 1 - it }, h.fromY?.let { 1 - it }, h.lineParam, h.lineAccent,
                h.dashed, h.allowOvershoot, h.dampingFactor,
            ) { x, y -> h.moved(1 - x, 1 - y).copy(prefixes = prefixes) }
        }
    }
    return when (type) {
        "linear", "cubicBezier" -> bezierHandles()
        "bounce" -> bounceHandles()
        "elastic" -> elasticHandles()
        "cyclic" -> cyclicHandles()
        "random" -> randomHandles()
        "step" -> stepHandles()
        "elasticStep" -> elasticStepHandles()
        else -> emptyList()
    }
}

private fun Easing.bezierHandles(): List<EasingHandle> {
    val (x1, y1, x2, y2) = if (type == "linear") listOf(0.25f, 0.25f, 0.75f, 0.75f) else listOf(
        param(0, 0f, 0f, 1f), param(1, 0f, BEZIER_LOW, BEZIER_HIGH), param(2, 1f, 0f, 1f), param(3, 1f, BEZIER_LOW, BEZIER_HIGH),
    )
    fun curve(a: Float, b: Float, c: Float, d: Float) = Easing("cubicBezier", listOf(a, b, c, d), prefixes)
    return listOf(
        EasingHandle(x1, y1, fromX = 0f, fromY = 0f) { x, y ->
            curve(legal(x, 0f, 1f, x1), legal(y, BEZIER_LOW, BEZIER_HIGH, y1), x2, y2)
        },
        EasingHandle(x2, y2, fromX = 1f, fromY = 1f) { x, y ->
            curve(x1, y1, legal(x, 0f, 1f, x2), legal(y, BEZIER_LOW, BEZIER_HIGH, y2))
        },
    )
}

private fun Easing.bounceHandles(): List<EasingHandle> {
    val length = param(0, 0.3f, SHORTEST, 1f)
    val bounciness = param(1, 0.8f, 0f, 1f)
    return listOf(
        EasingHandle(length * (1 + bounciness) / 2, 1 - bounciness, param = true, dampingFactor = 0.85f) { x, y ->
            val b = legal(1 - y, 0f, 1f, bounciness)
            copy(p = listOf(legal(2 * x / (1 + b), SHORTEST, 1f, length), b))
        },
    )
}

private fun Easing.elasticHandles(): List<EasingHandle> {
    val half = param(0, 0.25f, SHORTEST, 1 - SHORTEST)
    val unused = p.getOrNull(1)?.takeIf { it.isFinite() } ?: 1f
    val decay = param(2, 0.5f, 0f, 1f)
    val strength = param(3, 1f, 0f, 1f)
    fun curve(a: Float = half, c: Float = decay, d: Float = strength) = copy(p = listOf(a, unused, c, d))
    val dip = min(1f, 2 * half)
    val dipValue = 1 - strength * abs(1 - dip).pow(1 + 15 * decay * decay)
    return listOf(
        EasingHandle(0f, 1 + strength, param = true, fromX = 1f, fromY = 1 + strength, allowOvershoot = true) { _, y ->
            curve(d = legal(y - 1, 0f, 1f, strength))
        },
        EasingHandle(dip, decay, param = true, fromX = dip, fromY = dipValue) { x, y ->
            curve(a = if (x == dip) half else legal(x / 2, SHORTEST, 1 - SHORTEST, half), c = legal(y, 0f, 1f, decay))
        },
    )
}

private fun Easing.cyclicHandles(): List<EasingHandle> {
    val period = param(0, 0.2857143f, SHORTEST, 1f)
    val sharpness = param(1, 0f, 0f, 1f)
    val crest = param(2, 0.5f, SHORTEST, 1 - SHORTEST)
    val floor = param(3, 0f, 0f, 1f)
    val unused = p.getOrNull(4)?.takeIf { it.isFinite() } ?: 0f
    val pause = p.getOrNull(5)?.takeIf { it.isFinite() }?.coerceIn(0f, 0.9f)
    val alt = p.getOrNull(6)?.takeIf { it.isFinite() }
    fun curve(a: Float = period, b: Float = sharpness, c: Float = crest, d: Float = floor) =
        copy(p = when {
            alt != null && alt >= 0.5f -> listOf(a, b, c, d, unused, pause ?: 0f, 1f)
            pause != null && pause > 0f -> listOf(a, b, c, d, unused, pause)
            else -> listOf(a, b, c, d, unused)
        })
    val top = crest * period
    return listOf(
        EasingHandle(sharpness * period, 1.5f, fromX = top, fromY = 1f) { x, _ -> curve(b = legal(x / period, 0f, 1f, sharpness)) },
        EasingHandle(top, 1f, param = true) { x, _ -> curve(c = legal(x / period, SHORTEST, 1 - SHORTEST, crest)) },
        EasingHandle(period, 0f, param = true) { x, _ -> curve(a = legal(x, SHORTEST, 1f, period)) },
        EasingHandle(1f, floor, fromX = 0f, fromY = 0f) { _, y -> curve(d = legal(y, 0f, 1f, floor)) },
    )
}

private const val RANDOM_FREQUENCY_SPAN = 0.8f
private const val RANDOM_MAGNITUDE_SPAN = 0.6f

private fun Easing.randomHandles(): List<EasingHandle> {
    val frequency = param(0, 0.5f, 0f, 1f)
    val magnitude = param(1, 0.5f, 0f, 1f)
    val seed = param(2, 0.5f, 0f, 1f)
    val attenuation = param(3, 0.5f, 0f, 1f)
    val warp = param(4, 0.5f, 0f, 1f)
    val tilt = param(5, 0f, 0f, 1f)
    fun curve(f: Float = frequency, m: Float = magnitude, s: Float = seed, att: Float = attenuation, w: Float = warp, t: Float = tilt) =
        copy(p = listOf(f, m, s, att, w, t))
    return listOf(
        EasingHandle(0f, seed, param = true, fromX = 0f, fromY = 1f, dashed = true) { _, y -> curve(s = legal(y, 0f, 1f, seed)) },
        EasingHandle(RANDOM_FREQUENCY_SPAN * (1 - frequency), 1f, param = true) { x, _ -> curve(f = legal(1 - x / RANDOM_FREQUENCY_SPAN, 0f, 1f, frequency)) },
        EasingHandle(warp, 1 - RANDOM_MAGNITUDE_SPAN * magnitude, param = true) { x, y ->
            curve(w = legal(x, 0f, 1f, warp), m = legal((1 - y) / RANDOM_MAGNITUDE_SPAN, 0f, 1f, magnitude))
        },
        EasingHandle(attenuation, 0f, param = true) { x, _ -> curve(att = legal(x, 0f, 1f, attenuation)) },
        EasingHandle(1f, 1 - tilt) { _, y -> curve(t = legal(1 - y, 0f, 1f, tilt)) },
    )
}

private fun Easing.stepHandles(): List<EasingHandle> {
    val length = param(0, 0.25f, SHORTEST, 1f)
    val smoothing = param(1, 0f, 0f, 1f)
    return listOf(
        EasingHandle(length, 0f, param = true) { x, _ -> copy(p = listOf(legal(x, SHORTEST, 1f, length), smoothing)) },
        EasingHandle(length + smoothing * (1 - length), 1f, fromX = length, fromY = length) { x, _ ->
            copy(p = listOf(length, legal((x - length) / (1 - length), 0f, 1f, smoothing)))
        },
    )
}

private fun Easing.elasticStepHandles(): List<EasingHandle> {
    val length = param(0, 0.2f, SHORTEST, 1f)
    val overshoot = param(1, 0.5f, 0f, 1f)
    return listOf(
        EasingHandle(length, 0f, param = true) { x, _ -> copy(p = listOf(legal(x, SHORTEST, 1f, length), overshoot)) },
        EasingHandle(1f, overshoot, fromX = min(1f, 2 * length), fromY = length) { _, y -> copy(p = listOf(length, legal(y, 0f, 1f, overshoot))) },
    )
}

fun Easing.reversed(): Easing? = when {
    isLinear -> null
    "reverse" in prefixes -> copy(prefixes = prefixes.toMutableList().apply { removeAt(lastIndexOf("reverse")) })
    type == "cubicBezier" -> {
        val q = List(4) { p.getOrNull(it) ?: if (it < 2) 0f else 1f }
        copy(p = listOf(1 - q[2], 1 - q[3], 1 - q[0], 1 - q[1])).takeUnless { EasingCatalog.matches(it, this) }
    }
    else -> copy(prefixes = prefixes + "reverse")
}
