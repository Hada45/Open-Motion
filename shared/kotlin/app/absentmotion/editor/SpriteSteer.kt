package app.absentmotion.editor

import app.absentmotion.model.COLLIDER_EFFECT
import app.absentmotion.model.Keyframe
import app.absentmotion.model.Layer
import app.absentmotion.model.PropRef
import app.absentmotion.model.Scene
import app.absentmotion.model.SpriteSpeeds
import app.absentmotion.model.XmlNode
import app.absentmotion.model.effectProperty
import app.absentmotion.model.effects
import app.absentmotion.model.finiteFloat
import app.absentmotion.model.formatFloats
import app.absentmotion.model.keyframes
import app.absentmotion.model.valueAt
import app.absentmotion.model.withKeyframes
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val SteerRamp = 0.1f
internal const val SteerDeadZone = 0.2f

internal data class Steer(val x: Float, val y: Float, val vx: Float = 0f, val vy: Float = 0f)

internal data class SteerPoint(val frame: Int, val x: Float, val y: Float)

internal fun stickDirection(x: Float, y: Float): Pair<Float, Float> {
    if (hypot(x, y) < SteerDeadZone) return 0f to 0f
    val angle = (atan2(y, x) / (PI / 4)).roundToInt() * (PI / 4)
    return cos(angle).toFloat() to sin(angle).toFloat()
}

internal fun SpriteSpeeds.pick(run: Boolean, sprint: Boolean): Float = when {
    sprint -> this.sprint ?: this.run ?: walk
    run -> this.run ?: this.sprint ?: walk
    else -> walk
}

internal fun Steer.step(dx: Float, dy: Float, speed: Float, dt: Float, walls: List<FloatArray>, radius: Float): Steer {
    if (dt <= 0f) return this
    val length = hypot(dx, dy)
    val tx = if (length > 0f) dx / length * speed else 0f
    val ty = if (length > 0f) dy / length * speed else 0f
    val ex = tx - vx
    val ey = ty - vy
    val gap = hypot(ex, ey)
    val most = maxOf(speed, hypot(vx, vy)) / SteerRamp * dt
    val nvx = if (gap <= most) tx else vx + ex / gap * most
    val nvy = if (gap <= most) ty else vy + ey / gap * most
    val mx = nvx * dt
    val my = nvy * dt
    val parts = ceil(hypot(mx, my) / maxOf(1f, radius * 0.5f)).toInt().coerceIn(1, 64)
    var px = x
    var py = y
    repeat(parts) {
        px += mx / parts
        py += my / parts
        repeat(3) { for (wall in walls) pushOut(px, py, radius, wall).let { px = it.first; py = it.second } }
    }
    var ox = (px - x) / dt
    var oy = (py - y) / dt
    val moved = hypot(ox, oy)
    val wanted = hypot(nvx, nvy)
    if (moved > wanted && moved > 0f) { ox *= wanted / moved; oy *= wanted / moved }
    return Steer(px, py, ox, oy)
}

internal fun pushOut(px: Float, py: Float, radius: Float, wall: FloatArray): Pair<Float, Float> {
    val n = wall.size / 2
    if (n < 3) return px to py
    var best = Float.MAX_VALUE
    var cx = px
    var cy = py
    var side = 0
    var inside = true
    for (i in 0 until n) {
        val ax = wall[2 * i]
        val ay = wall[2 * i + 1]
        val ex = wall[2 * ((i + 1) % n)] - ax
        val ey = wall[2 * ((i + 1) % n) + 1] - ay
        val cross = ex * (py - ay) - ey * (px - ax)
        val s = if (cross > 0f) 1 else if (cross < 0f) -1 else 0
        if (s != 0) { if (side == 0) side = s else if (s != side) inside = false }
        val length2 = ex * ex + ey * ey
        val u = if (length2 > 0f) (((px - ax) * ex + (py - ay) * ey) / length2).coerceIn(0f, 1f) else 0f
        val qx = ax + ex * u
        val qy = ay + ey * u
        val d = hypot(px - qx, py - qy)
        if (d < best) { best = d; cx = qx; cy = qy }
    }
    if (side == 0 || (!inside && best >= radius)) return px to py
    if (best < 1e-4f) {
        val mx = (0 until n).sumOf { wall[2 * it].toDouble() }.toFloat() / n
        val my = (0 until n).sumOf { wall[2 * it + 1].toDouble() }.toFloat() / n
        val d = hypot(px - mx, py - my).takeIf { it > 0f } ?: return px to py - radius
        return px + (px - mx) / d * radius to py + (py - my) / d * radius
    }
    val way = if (inside) -1f else 1f
    return cx + (px - cx) / best * radius * way to cy + (py - cy) / best * radius * way
}

internal fun Scene.colliderOutline(layer: Layer, effect: XmlNode, timeMs: Int): FloatArray {
    val t = layer.at(timeMs, fps).t
    fun number(name: String, fallback: Float) = effect.effectProperty(name)?.valueAt(t)?.finiteFloat() ?: fallback
    val w = number("width", 200f).coerceAtLeast(1f) / 2f
    val h = number("height", 200f).coerceAtLeast(1f) / 2f
    val local = effect.fittedOutline(layer.at(timeMs, fps), t) ?: when (number("shape", 0f).roundToInt()) {
        1 -> floatArrayOf(0f, -h, w, h, -w, h)
        2 -> FloatArray(64) { i -> val a = (i / 2) * 2 * PI / 32; if (i % 2 == 0) (cos(a) * w).toFloat() else (sin(a) * h).toFloat() }
        else -> floatArrayOf(-w, -h, w, -h, w, h, -w, h)
    }
    val p = place(layer, timeMs)
    val turn = Math.toRadians(p.rot.toDouble())
    val c = cos(turn).toFloat()
    val s = sin(turn).toFloat()
    return FloatArray(local.size) { i ->
        val j = i - i % 2
        val lx = (local[j] - p.px) * p.sx
        val ly = (local[j + 1] - p.py) * p.sy
        if (i % 2 == 0) p.x + lx * c - ly * s else p.y + lx * s + ly * c
    }
}

internal fun Layer.enabledColliders(): List<XmlNode> =
    effects.filter { it["id"] == COLLIDER_EFFECT && it["hidden"] != "true" }

internal fun Scene.colliders(timeMs: Int, skip: Long): List<FloatArray> = layers.filter { it.id != skip && it.activeAt(timeMs) }.flatMap { layer ->
    layer.enabledColliders().map { colliderOutline(layer, it, timeMs) }
}

internal const val SpriteKeyTag = "sprite"

internal fun Layer.withSteeredPath(points: List<SteerPoint>, scene: Scene, tolerance: Float, live: Boolean = false): Layer {
    val inside = points.filter { scene.frameTime(it.frame) in startTime..endTime }
    if (inside.size < 2) return this
    val z = at(scene.frameTime(inside.first().frame), scene.fps).location.getOrElse(2) { 0f }
    val samples = inside.map { p ->
        val at = at(scene.frameTime(p.frame), scene.fps)
        RecordedSample(p.frame, at.t, formatFloats(floatArrayOf(p.x, p.y, z)), at.snap.start, at.snap.endInclusive)
    }
    val element = element(PropRef.Location) ?: XmlNode("location")
    val old = element.keyframes
    val first = samples.first().start
    val last = samples.last().end
    val recorded = (if (tolerance < 0f) samples else simplifyRecording(samples, tolerance)).map { Keyframe(it.time, it.value, gen = SpriteKeyTag) }
    val after = if (live) emptyList() else carriedOn(old, last, samples.last(), element)
    return withElement(PropRef.Location, element.withKeyframes(old.filter { it.t < first } + recorded + after))
}

private fun floatsOf(value: String?): List<Float>? = value?.split(',')?.map { it.trim().finiteFloat() ?: return null }

private fun carriedOn(old: List<Keyframe>, last: Float, end: RecordedSample, element: XmlNode): List<Keyframe> {
    val after = old.filter { it.t > last }
    val crossing = old.lastOrNull { it.t <= last }?.gen == SpriteKeyTag && after.firstOrNull()?.gen == SpriteKeyTag
    if (!crossing) return after
    val was = floatsOf(element.valueAt(end.time)) ?: return after
    val now = floatsOf(end.value) ?: return after
    if (was.size < 2 || now.size < 2) return after
    val dx = now[0] - was[0]
    val dy = now[1] - was[1]
    val run = after.indexOfFirst { it.gen != SpriteKeyTag }.let { if (it < 0) after.size else it }
    return after.mapIndexed { i, key ->
        val v = floatsOf(key.v)
        if (i >= run || v == null || v.size < 2) key
        else key.copy(v = formatFloats(FloatArray(v.size) { c -> v[c] + if (c == 0) dx else if (c == 1) dy else 0f }))
    }
}
