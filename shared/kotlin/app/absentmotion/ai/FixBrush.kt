package app.absentmotion.ai

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

internal class FixArea(val x0: Int, val y0: Int, val x1: Int, val y1: Int) {
    val w: Int get() = x1 - x0 + 1
    val h: Int get() = y1 - y0 + 1
    val empty: Boolean get() = x1 < x0 || y1 < y0

    fun with(o: FixArea): FixArea = if (empty) o else if (o.empty) this else FixArea(min(x0, o.x0), min(y0, o.y0), max(x1, o.x1), max(y1, o.y1))

    fun grown(by: Int, width: Int, height: Int): FixArea = if (empty) this else FixArea(max(0, x0 - by), max(0, y0 - by), min(width - 1, x1 + by), min(height - 1, y1 + by))

    fun touches(o: FixArea): Boolean = !empty && !o.empty && x0 <= o.x1 && o.x0 <= x1 && y0 <= o.y1 && o.y0 <= y1

    companion object {
        val Nothing = FixArea(0, 0, -1, -1)
    }
}

internal class FixRows(height: Int) {
    val from = IntArray(height) { Int.MAX_VALUE }
    val to = IntArray(height) { -1 }
    var y0 = Int.MAX_VALUE
        private set
    var y1 = -1
        private set

    fun touch(y: Int, x0: Int, x1: Int) {
        if (x0 < from[y]) from[y] = x0
        if (x1 > to[y]) to[y] = x1
        if (y < y0) y0 = y
        if (y > y1) y1 = y
    }

    fun touch(a: FixArea) { if (!a.empty) for (y in a.y0..a.y1) touch(y, a.x0, a.x1) }

    fun clear() {
        for (y in y0..y1) { from[y] = Int.MAX_VALUE; to[y] = -1 }
        y0 = Int.MAX_VALUE
        y1 = -1
    }
}

private const val BINS = 16
private const val SURE = 0.3f
private const val FLOOR = 0.004f

internal class FixPalette {
    private val bins = FloatArray(BINS * BINS * BINS)
    private var total = 0f

    fun add(argb: Int, weight: Float = 1f) {
        spread(argb) { i, w -> bins[i] += w * weight }
        total += weight
    }

    fun share(argb: Int): Float {
        if (total <= 0f) return 0f
        var sum = 0f
        spread(argb) { i, w -> sum += bins[i] * w }
        return sum / total
    }

    val empty: Boolean get() = total <= 0f

    private inline fun spread(argb: Int, use: (Int, Float) -> Unit) {
        val r = ((argb shr 16) and 255) * (BINS - 1) / 255f
        val g = ((argb shr 8) and 255) * (BINS - 1) / 255f
        val b = (argb and 255) * (BINS - 1) / 255f
        val r0 = min(r.toInt(), BINS - 2)
        val g0 = min(g.toInt(), BINS - 2)
        val b0 = min(b.toInt(), BINS - 2)
        val fr = r - r0
        val fg = g - g0
        val fb = b - b0
        for (k in 0 until 8) {
            val i = ((r0 + (k and 1)) * BINS + g0 + (k shr 1 and 1)) * BINS + b0 + (k shr 2)
            val w = (if (k and 1 == 0) 1 - fr else fr) * (if (k and 2 == 0) 1 - fg else fg) * (if (k and 4 == 0) 1 - fb else fb)
            use(i, w)
        }
    }
}

private fun odds(mine: FixPalette, others: FixPalette, argb: Int): Float {
    val a = mine.share(argb)
    val b = others.share(argb)
    return (a + FLOOR) / (a + b + 2 * FLOOR)
}

private fun light(argb: Int) = (((argb shr 16) and 255) * 0.299f + ((argb shr 8) and 255) * 0.587f + (argb and 255) * 0.114f) / 255f

private fun eased(v: Float, low: Float, high: Float): Float = ((v - low) / (high - low)).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }

private fun coarse(w: Int, h: Int, most: Float) = max(1, ceil(sqrt(w.toFloat() * h / most)).toInt())

internal class FixGuide(guide: FloatArray, likely: FloatArray, val w: Int, val h: Int, val f: Int, r: Int) {
    val slopes: FloatArray
    val shifts: FloatArray

    init {
        val meanI = boxed(guide, w, h, r)
        val meanP = boxed(likely, w, h, r)
        val slope = boxed(FloatArray(w * h) { guide[it] * likely[it] }, w, h, r)
        val square = boxed(FloatArray(w * h) { guide[it] * guide[it] }, w, h, r)
        for (i in slope.indices) slope[i] = (slope[i] - meanI[i] * meanP[i]) / (square[i] - meanI[i] * meanI[i] + 0.0008f)
        slopes = boxed(slope, w, h, r)
        shifts = boxed(FloatArray(w * h) { meanP[it] - slope[it] * meanI[it] }, w, h, r)
    }

    inline fun each(width: Int, height: Int, use: (Int, Int, Float, Float) -> Unit) {
        for (y in 0 until height) {
            val fy = ((y + 0.5f) / f - 0.5f).coerceIn(0f, h - 1f)
            val y0 = fy.toInt()
            val row0 = y0 * w
            val row1 = min(y0 + 1, h - 1) * w
            val v = fy - y0
            for (x in 0 until width) {
                val fx = ((x + 0.5f) / f - 0.5f).coerceIn(0f, w - 1f)
                val x0 = fx.toInt()
                val x1 = min(x0 + 1, w - 1)
                val u = fx - x0
                use(x, y,
                    (slopes[row0 + x0] * (1 - u) + slopes[row0 + x1] * u) * (1 - v) + (slopes[row1 + x0] * (1 - u) + slopes[row1 + x1] * u) * v,
                    (shifts[row0 + x0] * (1 - u) + shifts[row0 + x1] * u) * (1 - v) + (shifts[row1 + x0] * (1 - u) + shifts[row1 + x1] * u) * v)
            }
        }
    }
}

internal class FixLook(private val mine: FixPalette, private val others: FixPalette, val reach: Float) {
    fun likely(argb: Int): Float = odds(mine, others, argb)

    fun outline(cover: ByteArray, picture: IntArray, w: Int, h: Int, reach: Int) {
        val f = coarse(w, h, MOST)
        val cw = (w + f - 1) / f
        val ch = (h + f - 1) / f
        val r = max(1, (reach + f / 2) / f)
        fun at(k: Int) = min(k / cw * f + f / 2, h - 1) * w + min(k % cw * f + f / 2, w - 1)
        val tracked = FloatArray(cw * ch) { (cover[at(it)].toInt() and 255) / 255f }
        val prior = boxed(boxed(tracked, cw, ch, r), cw, ch, max(1, r / 2))
        val now = FloatArray(cw * ch) {
            val b = prior[it]
            if (b < 0.02f) 0f else if (b > 0.98f) 1f else {
                val l = likely(picture[at(it)])
                val sure = eased(abs(2 * l - 1), 0.1f, 0.6f)
                tracked[it] * (1 - sure) + l * b / (l * b + (1 - l) * (1 - b)) * sure
            }
        }
        FixGuide(FloatArray(cw * ch) { light(picture[at(it)]) }, now, cw, ch, f, (r / 3).coerceIn(1, 4)).each(w, h) { x, y, a, b ->
            val i = y * w + x
            cover[i] = (255 * eased(a * light(picture[i]) + b, 0.3f, 0.7f) + 0.5f).toInt().toByte()
        }
    }

    private companion object { const val MOST = 60_000f }
}

internal class FixStroke(
    private val width: Int, private val height: Int, private val picture: IntArray, private val shown: (Int) -> Int,
    private val cover: ByteArray, private val changed: FixRows, val add: Boolean, private val soft: Float, val cling: Boolean,
) {
    private class Leg(val x0: Float, val y0: Float, val r0: Float, val x1: Float, val y1: Float, val r1: Float)

    private val legs = ArrayList<Leg>()
    private val mine = FixPalette()
    private val others = FixPalette()
    var area = FixArea.Nothing
        private set

    fun leg(x0: Float, y0: Float, r0: Float, x1: Float, y1: Float, r1: Float): FixArea {
        val leg = Leg(x0, y0, max(r0, 0.75f), x1, y1, max(r1, 0.75f))
        legs += leg
        val box = box(leg)
        if (box.empty) return box
        paint(leg, box)
        area = area.with(box)
        return box
    }

    private fun box(l: Leg) = FixArea(
        max(0, (min(l.x0 - l.r0, l.x1 - l.r1) - 1f).toInt()), max(0, (min(l.y0 - l.r0, l.y1 - l.r1) - 1f).toInt()),
        min(width - 1, ceil(max(l.x0 + l.r0, l.x1 + l.r1) + 1f).toInt()), min(height - 1, ceil(max(l.y0 + l.r0, l.y1 + l.r1) + 1f).toInt()),
    )

    private fun level(l: Leg, px: Float, py: Float): Float {
        val dx = l.x1 - l.x0
        val dy = l.y1 - l.y0
        val span = dx * dx + dy * dy
        val s = if (span <= 0f) 0f else (((px - l.x0) * dx + (py - l.y0) * dy) / span).coerceIn(0f, 1f)
        val ex = px - l.x0 - s * dx
        val ey = py - l.y0 - s * dy
        val r = l.r0 + (l.r1 - l.r0) * s
        val d2 = ex * ex + ey * ey
        if (d2 >= (r + 0.5f) * (r + 0.5f)) return 0f
        val band = max(1f, soft * r)
        val t = ((r + 0.5f - sqrt(d2)) / band).coerceIn(0f, 1f)
        return if (band <= 1.01f) t else t * t * (3 - 2 * t)
    }

    private fun paint(l: Leg, box: FixArea) {
        val dx = l.x1 - l.x0
        val dy = l.y1 - l.y0
        val span = dx * dx + dy * dy
        val least = min(l.r0, l.r1)
        val core = (least + 0.5f - max(1f, soft * max(l.r0, l.r1))).coerceAtLeast(0f).let { it * it }
        val far = (max(l.r0, l.r1) + 0.5f).let { it * it }
        for (y in box.y0..box.y1) {
            val row = y * width
            val py = y + 0.5f - l.y0
            var from = -1
            var to = -1
            for (x in box.x0..box.x1) {
                val i = row + x
                if (cover[i].toInt() == -1) continue
                val px = x + 0.5f - l.x0
                val s = if (span <= 0f) 0f else ((px * dx + py * dy) / span).coerceIn(0f, 1f)
                val ex = px - s * dx
                val ey = py - s * dy
                val d2 = ex * ex + ey * ey
                if (d2 >= far) continue
                val c = if (d2 <= core) 255 else (level(l, x + 0.5f, y + 0.5f) * 255f + 0.5f).toInt()
                if (c <= (cover[i].toInt() and 255)) continue
                cover[i] = c.toByte()
                if (from < 0) from = x
                to = x
            }
            if (from >= 0) changed.touch(y, from, to)
        }
    }

    private fun look() {
        val r = legs.maxOf { max(it.r0, it.r1) }
        val ring = area.grown((r * RING).toInt() + 1, width, height)
        val step = max(1, (sqrt(ring.w.toFloat() * ring.h) / 130).toInt())
        for (y in ring.y0..ring.y1 step step) for (x in ring.x0..ring.x1 step step) {
            val i = y * width + x
            if (cover[i].toInt() != 0) continue
            val a = shown(i)
            if (if (add) a < 32 else a > 223) others.add(picture[i])
        }
        for (l in legs) {
            val inner = Leg(l.x0, l.y0, l.r0 * SURE, l.x1, l.y1, l.r1 * SURE)
            val box = box(inner)
            for (y in box.y0..box.y1 step step) for (x in box.x0..box.x1 step step) if (level(inner, x + 0.5f, y + 0.5f) > 0.5f) mine.add(picture[y * width + x])
        }
    }

    fun snap() {
        if (!cling || area.empty) return
        look()
        if (mine.empty || others.empty) return
        val f = coarse(area.w, area.h, MOST)
        val w = (area.w + f - 1) / f
        val h = (area.h + f - 1) / f
        val likely = FloatArray(w * h)
        val guide = FloatArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val i = min(area.y0 + y * f + f / 2, area.y1) * width + min(area.x0 + x * f + f / 2, area.x1)
            guide[y * w + x] = light(picture[i])
            if (cover[i].toInt() != 0) likely[y * w + x] = odds(mine, others, picture[i])
        }
        for (l in legs) {
            val inner = Leg(l.x0, l.y0, l.r0 * SURE, l.x1, l.y1, l.r1 * SURE)
            val box = box(inner)
            for (y in max(0, (box.y0 - area.y0) / f)..min(h - 1, (box.y1 - area.y0) / f)) for (x in max(0, (box.x0 - area.x0) / f)..min(w - 1, (box.x1 - area.x0) / f)) {
                if (level(inner, area.x0 + (x + 0.5f) * f, area.y0 + (y + 0.5f) * f) > 0.5f) likely[y * w + x] = 1f
            }
        }
        val r = max(2, (legs.maxOf { max(it.r0, it.r1) } / 10 / f).toInt()).coerceAtMost(8)
        FixGuide(guide, likely, w, h, f, r).each(area.w, area.h) { x, y, a, b ->
            val i = (area.y0 + y) * width + area.x0 + x
            val c = cover[i].toInt() and 255
            if (c != 0) cover[i] = (c * eased(a * light(picture[i]) + b, 0.2f, 0.5f) + 0.5f).toInt().toByte()
        }
    }

    private companion object {
        const val RING = 1.4f
        const val MOST = 90_000f
    }
}

internal fun boxed(v: FloatArray, w: Int, h: Int, r: Int): FloatArray {
    val across = FloatArray(w * h)
    for (y in 0 until h) {
        val row = y * w
        var sum = 0f
        for (x in 0..min(r, w - 1)) sum += v[row + x]
        for (x in 0 until w) {
            across[row + x] = sum / (min(x + r, w - 1) - max(x - r, 0) + 1)
            if (x + r + 1 < w) sum += v[row + x + r + 1]
            if (x - r >= 0) sum -= v[row + x - r]
        }
    }
    val out = FloatArray(w * h)
    val sums = FloatArray(w)
    for (y in 0..min(r, h - 1)) for (x in 0 until w) sums[x] += across[y * w + x]
    for (y in 0 until h) {
        val n = min(y + r, h - 1) - max(y - r, 0) + 1
        for (x in 0 until w) out[y * w + x] = sums[x] / n
        if (y + r + 1 < h) for (x in 0 until w) sums[x] += across[(y + r + 1) * w + x]
        if (y - r >= 0) for (x in 0 until w) sums[x] -= across[(y - r) * w + x]
    }
    return out
}
