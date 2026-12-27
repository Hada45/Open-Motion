package app.absentmotion.ai

import app.absentmotion.editor.Sim
import app.absentmotion.media.MotionFrame
import app.absentmotion.model.Pt
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

internal const val FOLLOW_SIDE = 480

internal class FixFollower(private val inside: (Float, Float) -> Float, private val box: FloatArray, start: Sim = Sim(), private val near: Float = NEAR) {
    private class Spot(val ox: Float, val oy: Float, val weight: Float, var x: Float, var y: Float)

    private var spots: List<Spot> = emptyList()
    private var last: MotionFrame? = null
    private var move = start
    private var drift = Pt(0f, 0f)
    private var age = 0
    private var anchor: MotionFrame? = null
    private var anchored = start
    var blind = false
        private set

    fun next(frame: MotionFrame): Sim {
        val before = last
        last = frame
        val unit = frame.width.toFloat()
        if (before == null) {
            spots = pick(frame, emptyList(), unit)
            blind = spots.size < LEAST
            anchor = frame
            anchored = move
            return move
        }
        val found = ArrayList<Spot>(spots.size)
        for (s in spots) {
            val to = frame.follow(before, s.x, s.y, drift.x, drift.y) ?: continue
            val back = before.follow(frame, to[0], to[1], s.x - to[0], s.y - to[1], 1) ?: continue
            if (hypot(back[0] - s.x, back[1] - s.y) > MAX_BACK) continue
            found += Spot(s.ox, s.oy, s.weight, to[0], to[1])
        }
        if (found.isEmpty()) {
            spots = pick(frame, emptyList(), unit)
            return move
        }
        val guess = shifted(found, unit)
        var fit = guess
        var kept: List<Spot> = found
        repeat(4) {
            val misses = kept.map { miss(it, fit, unit) }
            val limit = max(1.2f, 2.5f * misses.sorted()[misses.size / 2])
            val good = found.filter { miss(it, fit, unit) <= limit }
            if (good.isEmpty()) return@repeat
            kept = good
            fit = solved(good, shifted(good, unit), unit)
        }
        val held = anchor?.let { from -> kept.mapNotNull { recalled(it, from, frame, fit, unit) } }.orEmpty()
        if (held.size >= max(4, kept.size * 2 / 5)) {
            val misses = held.map { miss(it, fit, unit) }
            val limit = max(1f, 2.5f * misses.sorted()[misses.size / 2])
            val good = held.filterIndexed { i, _ -> misses[i] <= limit }
            fit = solved(good, shifted(good, unit), unit)
            kept = good
        } else {
            anchor = before
            anchored = move
        }
        val middle = middle()
        val was = move.map(middle)
        move = fit
        val now = move.map(middle)
        drift = Pt((now.x - was.x) * unit, (now.y - was.y) * unit)
        age++
        spots = if (kept.size < FEW || age % REFRESH == 0) kept + pick(frame, kept, unit) else kept
        return move
    }

    private fun recalled(s: Spot, from: MotionFrame, frame: MotionFrame, fit: Sim, unit: Float): Spot? {
        val o = Pt(s.ox, s.oy)
        val a = anchored.map(o)
        val g = fit.map(o)
        val to = frame.follow(from, a.x * unit, a.y * unit, (g.x - a.x) * unit, (g.y - a.y) * unit, 2) ?: return null
        if (hypot(to[0] - g.x * unit, to[1] - g.y * unit) > 2f) return null
        return Spot(s.ox, s.oy, s.weight, to[0], to[1])
    }

    private fun middle() = Pt((box[0] + box[2]) / 2, (box[1] + box[3]) / 2)

    private fun miss(s: Spot, m: Sim, unit: Float): Float {
        val p = m.map(Pt(s.ox, s.oy))
        return hypot(p.x * unit - s.x, p.y * unit - s.y)
    }

    private fun shifted(list: List<Spot>, unit: Float): Sim {
        val dx = list.map { it.x / unit - move.map(Pt(it.ox, it.oy)).x }.sorted()[list.size / 2]
        val dy = list.map { it.y / unit - move.map(Pt(it.ox, it.oy)).y }.sorted()[list.size / 2]
        return move.copy(tx = move.tx + dx, ty = move.ty + dy)
    }

    private fun solved(list: List<Spot>, held: Sim, unit: Float): Sim {
        val from = ArrayList<DoubleArray>(list.size + 4)
        for (s in list) from += doubleArrayOf(s.ox.toDouble(), s.oy.toDouble(), (s.x / unit).toDouble(), (s.y / unit).toDouble(), s.weight.toDouble())
        for (k in 0 until 4) {
            val p = Pt(if (k and 1 == 0) box[0] else box[2], if (k and 2 == 0) box[1] else box[3])
            val q = held.map(p)
            from += doubleArrayOf(p.x.toDouble(), p.y.toDouble(), q.x.toDouble(), q.y.toDouble(), HOLD)
        }
        var total = 0.0
        val c = DoubleArray(4)
        for (v in from) { total += v[4]; for (k in 0 until 4) c[k] += v[4] * v[k] }
        for (k in 0 until 4) c[k] /= total
        var dot = 0.0
        var cross = 0.0
        var span = 0.0
        for (v in from) {
            val px = v[0] - c[0]
            val py = v[1] - c[1]
            val qx = v[2] - c[2]
            val qy = v[3] - c[3]
            dot += v[4] * (px * qx + py * qy)
            cross += v[4] * (px * qy - py * qx)
            span += v[4] * (px * px + py * py)
        }
        if (span < 1e-12) return held
        val a = dot / span
        val b = cross / span
        return Sim(a, b, c[2] - (a * c[0] - b * c[1]), c[3] - (b * c[0] + a * c[1]))
    }

    private fun pick(frame: MotionFrame, taken: List<Spot>, unit: Float): List<Spot> {
        val plane = frame.levels[0]
        val w = plane.w
        val h = plane.h
        val corners = listOf(Pt(box[0], box[1]), Pt(box[2], box[1]), Pt(box[0], box[3]), Pt(box[2], box[3])).map(move::map)
        val reach = near * unit
        val x0 = max(EDGE, (corners.minOf { it.x } * unit - reach).toInt())
        val x1 = min(w - 1 - EDGE, (corners.maxOf { it.x } * unit + reach).toInt())
        val y0 = max(EDGE, (corners.minOf { it.y } * unit - reach).toInt())
        val y1 = min(h - 1 - EDGE, (corners.maxOf { it.y } * unit + reach).toInt())
        if (x1 <= x0 || y1 <= y0) return emptyList()
        val cell = max(5, sqrt((x1 - x0).toFloat() * (y1 - y0) / MOST).toInt())
        val back = move.inverse()
        val out = ArrayList<Spot>()
        for (cy in y0..y1 step cell) for (cx in x0..x1 step cell) {
            if (taken.any { abs(it.x - cx - cell / 2f) < cell * 0.7f && abs(it.y - cy - cell / 2f) < cell * 0.7f }) continue
            var best = MIN_CORNER
            var bx = -1
            var by = -1
            var weight = 0f
            for (y in cy until min(cy + cell, y1 + 1) step 2) for (x in cx until min(cx + cell, x1 + 1) step 2) {
                val strength = corner(plane.v, w, x, y)
                if (strength <= best) continue
                val o = back.map(Pt(x / unit, y / unit))
                val much = inside(o.x, o.y)
                if (much <= 0f) continue
                best = strength
                bx = x
                by = y
                weight = much
            }
            if (bx < 0) continue
            val o = back.map(Pt(bx / unit, by / unit))
            out += Spot(o.x, o.y, weight, bx.toFloat(), by.toFloat())
        }
        return out
    }

    private fun corner(v: FloatArray, w: Int, x: Int, y: Int): Float {
        var a = 0f
        var b = 0f
        var d = 0f
        for (j in -2..2) for (k in -2..2) {
            val i = (y + j) * w + x + k
            val gx = (v[i + 1] - v[i - 1]) * 0.5f
            val gy = (v[i + w] - v[i - w]) * 0.5f
            a += gx * gx
            b += gx * gy
            d += gy * gy
        }
        return (a + d) * 0.5f - sqrt(((a - d) * 0.5f) * ((a - d) * 0.5f) + b * b)
    }

    companion object {
        const val NEAR = 0.04f
        private const val EDGE = 4
        private const val MOST = 60
        private const val FEW = 14
        private const val LEAST = 6
        private const val REFRESH = 8
        private const val MAX_BACK = 1f
        private const val MIN_CORNER = 30f
        private const val HOLD = 0.6
    }
}

internal fun FixPiece.follower(width: Int, height: Int, start: Sim = Sim()): FixFollower {
    val near = FixFollower.NEAR * width
    return FixFollower({ u, v ->
        val x = u * width
        val y = v * width
        if (level(x, y) > 100) 1f else {
            val a = track.near.at(x, y, width, height)
            if (a >= 0 && (if (add) a > 200 else a < 55) && beside(x, y, near)) 0.3f else 0f
        }
    }, box(width), start)
}

internal fun FixPiece.neighbour(width: Int, height: Int, start: Sim = Sim()): FixFollower {
    val near = 2 * FixFollower.NEAR
    return FixFollower({ u, v ->
        val x = u * width
        val y = v * width
        if (track.near.at(x, y, width, height) > 200 && level(x, y) < 30 && beside(x, y, near * width)) 1f else 0f
    }, box(width), start, near)
}

internal fun FixPiece.use(move: Sim, width: Int, picture: IntArray, base: ByteArray, frame: MotionFrame): Float {
    val look = track.look ?: return 0f
    val step = max(1, sqrt(area.w.toFloat() * area.h / 400).toInt())
    var sum = 0f
    var count = 0
    for (y in area.y0..area.y1 step step) for (x in area.x0..area.x1 step step) {
        if ((cover[(y - area.y0) * area.w + x - area.x0].toInt() and 255) < 128) continue
        count++
        val p = move.map(Pt((x + 0.5f) / width, (y + 0.5f) / width))
        val px = (p.x * frame.width).toInt()
        val py = (p.y * frame.width).toInt()
        if (px !in 0 until frame.width || py !in 0 until frame.height) continue
        val i = py * frame.width + px
        val kept = (base[i].toInt() and 255) / 255f
        val l = look.likely(picture[i])
        sum += ln(l / (1 - l)).coerceIn(-3f, 3f) * if (add) 1 - kept else kept
    }
    return if (count == 0) 0f else sum / count
}

private fun FixPiece.box(width: Int) = floatArrayOf(area.x0.toFloat() / width, area.y0.toFloat() / width, (area.x1 + 1f) / width, (area.y1 + 1f) / width)

private fun FixPiece.level(x: Float, y: Float): Int = sampled(cover, area.w, area.h, x - area.x0, y - area.y0)

private fun FixPiece.beside(x: Float, y: Float, near: Float): Boolean = (0 until 8).any { k -> level(x + near * AROUND[2 * k], y + near * AROUND[2 * k + 1]) > 100 || level(x + near * AROUND[2 * k] / 2, y + near * AROUND[2 * k + 1] / 2) > 100 }

private fun ByteArray?.at(x: Float, y: Float, width: Int, height: Int): Int {
    val px = x.toInt()
    val py = y.toInt()
    return if (this == null || px !in 0 until width || py !in 0 until height) -1 else this[py * width + px].toInt() and 255
}

private val AROUND = floatArrayOf(1f, 0f, -1f, 0f, 0f, 1f, 0f, -1f, 0.7f, 0.7f, -0.7f, 0.7f, 0.7f, -0.7f, -0.7f, -0.7f)
