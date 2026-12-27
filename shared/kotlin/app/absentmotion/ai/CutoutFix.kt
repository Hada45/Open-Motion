package app.absentmotion.ai

import androidx.annotation.StringRes
import app.absentmotion.R
import app.absentmotion.editor.Sim
import app.absentmotion.editor.simplifyKeys
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.finiteFloat
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.Inflater
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class FixSpan(@StringRes val title: Int) { Frame(R.string.cutout_fix_frame), Onward(R.string.cutout_fix_onward), Whole(R.string.cutout_fix_whole) }

internal fun Sim.inverse(): Sim {
    val d = a * a + b * b
    if (d < 1e-12) return Sim()
    return Sim(a / d, -b / d, -(a * tx + b * ty) / d, -(a * ty - b * tx) / d)
}

internal class FixTrack(val at: Long, val near: ByteArray? = null, val snap: Boolean = false, private val lean: Float = 0f) {
    var look: FixLook? = null
    var looked = !snap
    private class Step(val time: Long, val own: Sim, val beside: Sim, val ownUse: Float, val besideUse: Float)

    private val steps = ArrayDeque<Step>().apply { add(Step(at, Sim(), Sim(), 0f, 0f)) }
    private var path: List<Sim>? = null

    val first: Long get() = synchronized(steps) { steps.first().time }
    val last: Long get() = synchronized(steps) { steps.last().time }

    fun put(time: Long, own: Sim, beside: Sim = own, ownUse: Float = 0f, besideUse: Float = 0f) = synchronized(steps) {
        if (time > steps.last().time) steps.addLast(Step(time, own, beside, ownUse, besideUse))
        else if (time < steps.first().time) steps.addFirst(Step(time, own, beside, ownUse, besideUse))
        path = null
    }

    fun move(time: Long): Sim = at(time) { path ?: chosen().also { path = it } }

    fun own(time: Long): Sim = at(time) { steps.map { it.own } }

    fun beside(time: Long): Sim = at(time) { steps.map { it.beside } }

    private fun chosen(): List<Sim> {
        val middle = steps.indexOfFirst { it.time == at }
        val early = max(0, middle - SETTLED)..min(steps.lastIndex, middle + SETTLED)
        val better = early.sumOf { (steps[it].besideUse - steps[it].ownUse).toDouble() } / early.count()
        val start = better + lean > 0
        val open = abs(better) < ALIKE
        val out = steps.map { it.own }.toMutableList()
        for (way in intArrayOf(1, -1)) {
            var beside = start
            var harm = 0
            var i = middle
            while (i in steps.indices) {
                val s = steps[i]
                val mine = if (beside) s.besideUse else s.ownUse
                val other = if (beside) s.ownUse else s.besideUse
                harm = if (open && abs(i - middle) > SETTLED && mine < HARMFUL && other > USEFUL) harm + 1 else 0
                val again = if (harm == PATIENCE) PATIENCE else 1
                if (again > 1) { beside = !beside; harm = 0 }
                for (k in 0 until again) steps[i - way * k].let { out[i - way * k] = if (beside) it.beside else it.own }
                i += way
            }
        }
        return out
    }

    private inline fun at(time: Long, list: () -> List<Sim>): Sim = synchronized(steps) {
        val moves = list()
        val found = steps.binarySearchBy(time) { it.time }
        if (found >= 0) return moves[found]
        val next = -found - 1
        if (next == 0) return moves.first()
        if (next == steps.size) return moves.last()
        val u = (time - steps[next - 1].time).toDouble() / (steps[next].time - steps[next - 1].time)
        val p = moves[next - 1]
        val q = moves[next]
        Sim(p.a + (q.a - p.a) * u, p.b + (q.b - p.b) * u, p.tx + (q.tx - p.tx) * u, p.ty + (q.ty - p.ty) * u)
    }

    fun text(): String? = synchronized(steps) {
        if (steps.size < 2) return null
        val span = (steps.last().time - steps.first().time).toFloat()
        val values = chosen().map { floatArrayOf(it.a.toFloat(), it.b.toFloat(), it.tx.toFloat(), it.ty.toFloat()) }
        simplifyKeys(FloatArray(steps.size) { (steps[it].time - steps.first().time) / span }, values, 0.0004f)
            .joinToString(" ") { i -> "${steps[i].time}" + values[i].joinToString("") { String.format(Locale.US, ",%.5f", it) } }
    }

    companion object {
        private const val SETTLED = 12
        private const val PATIENCE = 5
        private const val ALIKE = 0.15
        private const val HARMFUL = -0.3f
        private const val USEFUL = 0.5f

        fun lean(add: Boolean): Float = if (add) -0.12f else 0.2f

        fun parse(at: Long, text: String?, snap: Boolean): FixTrack = FixTrack(at, snap = snap).also { track ->
            val steps = text.orEmpty().split(' ').mapNotNull { step ->
                val parts = step.split(',').takeIf { it.size == 5 } ?: return@mapNotNull null
                val v = (1..4).map { parts[it].finiteFloat()?.toDouble() ?: return@mapNotNull null }
                (parts[0].toLongOrNull() ?: return@mapNotNull null) to Sim(v[0], v[1], v[2], v[3])
            }.sortedBy { it.first }
            steps.filter { it.first > at }.forEach { track.put(it.first, it.second) }
            steps.filter { it.first < at }.asReversed().forEach { track.put(it.first, it.second) }
        }
    }
}

internal class FixPiece(
    val add: Boolean, val area: FixArea, val cover: ByteArray, val track: FixTrack, val from: Long = Long.MIN_VALUE, val until: Long = Long.MAX_VALUE,
) {
    fun activeAt(time: Long): Boolean = time >= from && time < until

    fun within(from: Long, until: Long): FixPiece? = if (from >= until) null else FixPiece(add, area, cover, track, from, until)

    fun covered(cover: ByteArray): FixPiece = FixPiece(add, area, cover, track, from, until)

    fun learn(picture: IntArray, base: ByteArray, width: Int, height: Int) {
        track.looked = true
        val solid = cover.count { (it.toInt() and 255) > 128 }
        if (solid < 24) return
        val size = sqrt(solid.toFloat())
        val ring = area.grown((size * 0.35f).toInt() + 4, width, height)
        val step = max(1, (sqrt(ring.w.toFloat() * ring.h) / 150).toInt())
        val mine = FixPalette()
        val others = FixPalette()
        for (y in ring.y0..ring.y1 step step) for (x in ring.x0..ring.x1 step step) {
            val i = y * width + x
            val c = if (x in area.x0..area.x1 && y in area.y0..area.y1) cover[(y - area.y0) * area.w + x - area.x0].toInt() and 255 else 0
            val a = base[i].toInt() and 255
            if (c > 200) mine.add(picture[i]) else if (c == 0 && if (add) a < 32 else a > 223) others.add(picture[i])
        }
        if (!mine.empty && !others.empty) track.look = FixLook(mine, others, (size * 0.14f / width).coerceIn(0.004f, 0.03f))
    }

    private fun reachAt(time: Long, width: Int): Int = track.look?.let { (it.reach * width * min(1f, abs(time - track.at) / SETTLED_US)).roundToInt() } ?: 0

    fun areaAt(time: Long, width: Int, height: Int): FixArea = movedArea(track.move(time), width, height).grown(reachAt(time, width), width, height)

    fun seenAt(time: Long, width: Int, height: Int, picture: IntArray?, window: FixArea, near: ByteArray? = null): FixPiece {
        if (time == track.at) return this
        val box = areaAt(time, width, height)
        if (box.empty) return FixPiece(add, box, ByteArray(0), FixTrack(time), from, until)
        val m = fromFrame(track.move(time), width, height)
        val seen = ByteArray(box.w * box.h) {
            val x = box.x0 + it % box.w + 0.5f
            val y = box.y0 + it / box.w + 0.5f
            sampled(cover, area.w, area.h, m[0] * x + m[1] * y + m[2] - area.x0, m[3] * x + m[4] * y + m[5] - area.y0).toByte()
        }
        val look = track.look
        val reach = reachAt(time, width)
        if (look != null && reach > 0 && picture != null) look.outline(seen, IntArray(seen.size) { picture[(box.y0 + it / box.w - window.y0) * window.w + box.x0 + it % box.w - window.x0] }, box.w, box.h, reach)
        return FixPiece(add, box, seen, FixTrack(time, near, track.snap, FixTrack.lean(add)).also { it.look = look; it.looked = true }, from, until)
    }

    fun movedArea(move: Sim, width: Int, height: Int): FixArea {
        var x0 = Double.MAX_VALUE
        var y0 = Double.MAX_VALUE
        var x1 = -Double.MAX_VALUE
        var y1 = -Double.MAX_VALUE
        for (k in 0 until 4) {
            val x = (if (k and 1 == 0) area.x0 else area.x1 + 1).toDouble() / width
            val y = (if (k and 2 == 0) area.y0 else area.y1 + 1).toDouble() / width
            val px = (move.a * x - move.b * y + move.tx) * width
            val py = (move.b * x + move.a * y + move.ty) * width
            x0 = min(x0, px)
            x1 = max(x1, px)
            y0 = min(y0, py)
            y1 = max(y1, py)
        }
        return FixArea(
            floor(x0 - 1).coerceIn(0.0, width.toDouble()).toInt(), floor(y0 - 1).coerceIn(0.0, height.toDouble()).toInt(),
            ceil(x1 + 1).coerceIn(-1.0, width - 1.0).toInt(), ceil(y1 + 1).coerceIn(-1.0, height - 1.0).toInt(),
        )
    }

    private companion object { const val SETTLED_US = 200_000f }
}

internal fun sampled(cover: ByteArray, w: Int, h: Int, x: Float, y: Float): Int {
    val fx = x - 0.5f
    val fy = y - 0.5f
    val x0 = floor(fx).toInt()
    val y0 = floor(fy).toInt()
    if (x0 < -1 || y0 < -1 || x0 >= w || y0 >= h) return 0
    val u = fx - x0
    val v = fy - y0
    fun at(px: Int, py: Int) = if (px < 0 || py < 0 || px >= w || py >= h) 0 else cover[py * w + px].toInt() and 255
    val top = at(x0, y0) * (1 - u) + at(x0 + 1, y0) * u
    val low = at(x0, y0 + 1) * (1 - u) + at(x0 + 1, y0 + 1) * u
    return (top * (1 - v) + low * v + 0.5f).toInt()
}

internal class FixPlanes(val width: Int, val height: Int) {
    val add = ByteArray(width * height)
    val del = ByteArray(width * height)

    fun clear(a: FixArea) {
        for (y in a.y0..a.y1) {
            add.fill(0, y * width + a.x0, y * width + a.x1 + 1)
            del.fill(0, y * width + a.x0, y * width + a.x1 + 1)
        }
    }

    fun lay(piece: FixPiece, window: FixArea = piece.area) {
        val plane = if (piece.add) add else del
        val a = piece.area
        for (y in max(window.y0, a.y0)..min(window.y1, a.y1)) for (x in max(window.x0, a.x0)..min(window.x1, a.x1)) {
            val v = piece.cover[(y - a.y0) * a.w + x - a.x0].toInt() and 255
            if (v == 0) continue
            val i = y * width + x
            val old = plane[i].toInt() and 255
            plane[i] = (old + v - (old * v + 127) / 255).toByte()
        }
    }
}

internal fun fixed(base: Int, add: Int, del: Int): Int {
    val gone = min(del, 255 - add)
    return (base * (255 - add - gone) + 255 * add + 127) / 255
}

internal class FixFrame(val time: Long, val picture: IntArray, val base: ByteArray, val cut: IntArray? = null)

internal class FixSession(val width: Int, val height: Int, val still: Boolean, frame: FixFrame, start: List<FixPiece> = emptyList(), private val keptBytes: Long = 40L shl 20) {
    var frame = frame
        private set
    val planes = FixPlanes(width, height)
    private val live = ByteArray(width * height)
    private val laid = HashMap<FixPiece, FixPiece>()
    private var stroke: FixStroke? = null
    var pieces: List<FixPiece> = start
        private set
    private val before = ArrayList<List<FixPiece>>()
    private val after = ArrayList<List<FixPiece>>()
    val dirty = FixRows(height)
    private val whole = FixArea(0, 0, width - 1, height - 1)
    val canUndo: Boolean get() = before.isNotEmpty()
    val canRedo: Boolean get() = after.isNotEmpty()
    val loose: Boolean get() = pieces.any { it.activeAt(frame.time) && (frame.time < it.track.first || frame.time > it.track.last) }

    init { redraw(whole) }

    fun touchAll() = dirty.touch(whole)

    fun shown(i: Int): Int {
        val a = planes.add[i].toInt() and 255
        val d = planes.del[i].toInt() and 255
        val c = live[i].toInt() and 255
        val s = stroke
        val base = frame.base[i].toInt() and 255
        if (c == 0 || s == null) return if (a == 0 && d == 0) base else fixed(base, a, d)
        val add = a * (255 - c) / 255 + if (s.add) c else 0
        val del = d * (255 - c) / 255 + if (s.add) 0 else c
        return fixed(base, add, del)
    }

    fun brought(i: Int): Int {
        val a = planes.add[i].toInt() and 255
        val c = live[i].toInt() and 255
        val s = stroke ?: return a
        return a * (255 - c) / 255 + if (s.add) c else 0
    }

    fun begin(add: Boolean, soft: Float, cling: Boolean) {
        abort()
        stroke = FixStroke(width, height, frame.picture, ::shown, live, dirty, add, soft, cling)
    }

    fun leg(x0: Float, y0: Float, r0: Float, x1: Float, y1: Float, r1: Float) {
        stroke?.leg(x0, y0, r0, x1, y1, r1)
    }

    fun abort() {
        val s = stroke ?: return
        stroke = null
        wipe(s.area)
        dirty.touch(s.area)
    }

    private fun wipe(a: FixArea) { for (y in a.y0..a.y1) live.fill(0, y * width + a.x0, y * width + a.x1 + 1) }

    fun end(span: FixSpan, next: Long = Long.MAX_VALUE) {
        val s = stroke ?: return
        s.snap()
        val box = s.area
        val changed = if (box.empty) pieces else pieces.with(s, if (still) FixSpan.Whole else span, next)
        stroke = null
        wipe(box)
        if (changed !== pieces) {
            before += pieces
            after.clear()
            pieces = changed
            trim()
        }
        if (!box.empty) redraw(box)
    }

    fun undo(): Boolean = step(before, after)

    fun redo(): Boolean = step(after, before)

    private fun step(from: ArrayList<List<FixPiece>>, to: ArrayList<List<FixPiece>>): Boolean {
        abort()
        if (from.isEmpty()) return false
        to += pieces
        val next = from.removeAt(from.lastIndex)
        val box = if (still) changes(pieces, next) else whole
        pieces = next
        redraw(box)
        return true
    }

    private fun changes(a: List<FixPiece>, b: List<FixPiece>): FixArea {
        val inA = a.toSet()
        val inB = b.toSet()
        return (a.filter { it !in inB } + b.filter { it !in inA }).fold(FixArea.Nothing) { box, piece -> box.with(piece.area) }
    }

    fun clear() {
        abort()
        if (pieces.isEmpty()) return
        before += pieces
        after.clear()
        pieces = emptyList()
        redraw(whole)
    }

    fun show(next: FixFrame) {
        abort()
        frame = next
        laid.clear()
        redraw(whole)
    }

    private fun redraw(window: FixArea) {
        if (window.empty) return
        planes.clear(window)
        for (piece in pieces) if (piece.activeAt(frame.time)) planes.lay(seen(piece), window)
        dirty.touch(window)
    }

    private fun seen(piece: FixPiece): FixPiece = if (piece.track.at == frame.time) piece else laid.getOrPut(piece) { piece.seenAt(frame.time, width, height, frame.picture, whole, frame.base) }

    private fun trim() {
        fun used(): Long {
            val seen = java.util.IdentityHashMap<ByteArray, Boolean>()
            for (list in before + listOf(pieces)) for (piece in list) {
                seen[piece.cover] = true
                piece.track.near?.let { seen[it] = true }
            }
            return seen.keys.sumOf { it.size.toLong() }
        }
        while (before.isNotEmpty() && (before.size > MAX_STEPS || used() > keptBytes)) before.removeAt(0)
        if (still && before.isEmpty() && (pieces.size > MAX_STEPS || used() > keptBytes)) pieces = flat()
    }

    fun flat(): List<FixPiece> {
        if (!still || pieces.size < 2) return pieces
        val all = FixPlanes(width, height)
        for (piece in pieces) all.lay(piece)
        return listOf(true, false).mapNotNull { add -> all.piece(add) }
    }

    private fun FixPlanes.piece(add: Boolean): FixPiece? {
        val plane = if (add) this.add else del
        val box = filled(plane)
        return if (box.empty) null else FixPiece(add, box, cropped(plane, box), FixTrack(0L))
    }

    private fun filled(plane: ByteArray): FixArea {
        var x0 = width
        var y0 = height
        var x1 = -1
        var y1 = -1
        for (y in 0 until height) for (x in 0 until width) if (plane[y * width + x].toInt() != 0) {
            if (x < x0) x0 = x
            if (x > x1) x1 = x
            if (y < y0) y0 = y
            if (y > y1) y1 = y
        }
        return if (x1 < 0) FixArea.Nothing else FixArea(x0, y0, x1, y1)
    }

    private fun cropped(plane: ByteArray, a: FixArea) = ByteArray(a.w * a.h) { plane[(a.y0 + it / a.w) * width + a.x0 + it % a.w] }

    private fun List<FixPiece>.with(stroke: FixStroke, span: FixSpan, next: Long): List<FixPiece> {
        val add = stroke.add
        val box = stroke.area
        val time = frame.time
        val from = if (span == FixSpan.Whole) Long.MIN_VALUE else time
        val until = if (span == FixSpan.Frame) next else Long.MAX_VALUE
        val out = ArrayList<FixPiece>(size + 1)
        var cut = false
        for (piece in this) {
            val left = if (piece.add != add && piece.activeAt(time)) seen(piece).less(time, box) else null
            if (left == null) { out += piece; continue }
            cut = true
            val start = max(piece.from, from)
            val stop = min(piece.until, until)
            val same = piece.track.at == time
            piece.within(piece.from, start)?.let(out::add)
            if (!same) (piece.less(time, box) ?: piece).within(start, time)?.let(out::add)
            left.within(if (same) start else time, stop)?.let(out::add)
            piece.within(stop, piece.until)?.let(out::add)
        }
        val mine = ByteArray(box.w * box.h)
        var effect = 0L
        var total = 0L
        for (y in 0 until box.h) for (x in 0 until box.w) {
            val i = (box.y0 + y) * width + box.x0 + x
            val c = live[i].toInt() and 255
            if (c == 0) continue
            val base = frame.base[i].toInt() and 255
            val wrong = if (add) 255 - base else base
            val undone = (if (add) planes.del[i].toInt() else planes.add[i].toInt()) and 255
            val v = c * (255 - undone * (255 - wrong) / 255) / 255
            mine[y * box.w + x] = v.toByte()
            effect += (v * wrong / 255).toLong()
            total += c
        }
        if (total == 0L) return this
        if (cut && effect * 50 < total) return out
        val touching = if (still) null else out.firstOrNull { it.add == add && it.track.at == time && it.from == from && it.until == until && it.area.touches(box) }
        if (touching == null) return out.apply { add(made(add, box, mine, stroke.cling, from, until)) }
        val joint = touching.area.with(box)
        val both = ByteArray(joint.w * joint.h)
        fun lay(a: FixArea, v: ByteArray) {
            for (y in 0 until a.h) for (x in 0 until a.w) {
                val i = (a.y0 - joint.y0 + y) * joint.w + a.x0 - joint.x0 + x
                val old = both[i].toInt() and 255
                val new = v[y * a.w + x].toInt() and 255
                both[i] = (old + new - (old * new + 127) / 255).toByte()
            }
        }
        lay(touching.area, touching.cover)
        lay(box, mine)
        return out.map { if (it === touching) made(add, joint, both, stroke.cling, from, until) else it }
    }

    private fun made(add: Boolean, area: FixArea, cover: ByteArray, cling: Boolean, from: Long, until: Long): FixPiece {
        val followed = !still && until == Long.MAX_VALUE
        val track = if (followed) FixTrack(frame.time, frame.base, cling, FixTrack.lean(add)) else FixTrack(frame.time)
        return FixPiece(add, area, cover, track, from, until).also { if (track.snap) it.learn(frame.picture, frame.base, width, height) }
    }

    private fun FixPiece.less(time: Long, stroke: FixArea): FixPiece? {
        val here = time == track.at
        val move = track.move(time)
        var left: ByteArray? = null
        for (y in (if (here) max(area.y0, stroke.y0) else area.y0)..(if (here) min(area.y1, stroke.y1) else area.y1)) for (x in (if (here) max(area.x0, stroke.x0) else area.x0)..(if (here) min(area.x1, stroke.x1) else area.x1)) {
            val k = (y - area.y0) * area.w + x - area.x0
            val v = cover[k].toInt() and 255
            if (v == 0) continue
            val c = if (here) live[y * width + x].toInt() and 255 else {
                val u = (x + 0.5) / width
                val w = (y + 0.5) / width
                sampled(live, width, height, ((move.a * u - move.b * w + move.tx) * width).toFloat(), ((move.b * u + move.a * w + move.ty) * width).toFloat())
            }
            if (c != 0) (left ?: cover.copyOf().also { left = it })[k] = (v * (255 - c) / 255).toByte()
        }
        return left?.let(::covered)
    }

    private companion object {
        const val MAX_STEPS = 60
    }
}

internal fun FixPiece.fromFrame(move: Sim, width: Int, height: Int, turn: Int = 0, targetWidth: Int = width, targetHeight: Int = height): FloatArray {
    val back = move.inverse()
    fun source(x: Double, y: Double): DoubleArray {
        val (u, v) = frameToView((x / targetWidth).toFloat(), (y / targetHeight).toFloat(), turn)
        val px = u.toDouble()
        val py = v.toDouble() * height / width
        return doubleArrayOf((back.a * px - back.b * py + back.tx) * width, (back.b * px + back.a * py + back.ty) * width)
    }
    val o = source(0.0, 0.0)
    val x = source(targetWidth.toDouble(), 0.0)
    val y = source(0.0, targetHeight.toDouble())
    return floatArrayOf(
        ((x[0] - o[0]) / targetWidth).toFloat(), ((y[0] - o[0]) / targetHeight).toFloat(), o[0].toFloat(),
        ((x[1] - o[1]) / targetWidth).toFloat(), ((y[1] - o[1]) / targetHeight).toFloat(), o[1].toFloat(),
    )
}

private const val PATCH = "patch"

internal class FixMark(val original: String, val width: Int, val height: Int, val pieces: List<FixPiece>)

internal val Layer.fixMark: AiMark? get() = aiMarks.firstOrNull { it.kind == AiKind.Fix && it.original != null && it.result == node[it.attribute ?: return@firstOrNull false] }

internal fun AiMark.fixes(): FixMark? {
    val width = node["w"]?.toIntOrNull()?.takeIf { it in 1..MAX_FIX_SIDE } ?: return null
    val height = node["h"]?.toIntOrNull()?.takeIf { it in 1..MAX_FIX_SIDE } ?: return null
    return FixMark(original ?: return null, width, height, node.children.filter { it.name == PATCH }.mapNotNull { patch ->
        val (x, y, w, h) = listOf("x", "y", "w", "h").map { patch[it]?.toIntOrNull() ?: return@mapNotNull null }
        if (x < 0 || y < 0 || w <= 0 || h <= 0 || x + w > width || y + h > height) return@mapNotNull null
        val cover = unpacked(patch["cover"], w * h) ?: return@mapNotNull null
        val at = patch["at"]?.toLongOrNull() ?: 0L
        FixPiece(patch["add"] == "true", FixArea(x, y, x + w - 1, y + h - 1), cover, FixTrack.parse(at, patch["path"], patch["snap"] == "true"),
            patch["from"]?.toLongOrNull() ?: Long.MIN_VALUE, patch["until"]?.toLongOrNull() ?: Long.MAX_VALUE)
    })
}

private const val MAX_FIX_SIDE = 8192

private fun FixPiece.node(texts: MutableMap<FixTrack, String?>): XmlNode = XmlNode(PATCH, linkedMapOf(
    "add" to "$add", "x" to "${area.x0}", "y" to "${area.y0}", "w" to "${area.w}", "h" to "${area.h}",
).apply {
    if (track.at != 0L) put("at", "${track.at}")
    if (track.snap) put("snap", "true")
    if (from != Long.MIN_VALUE) put("from", "$from")
    if (until != Long.MAX_VALUE) put("until", "$until")
    texts.getOrPut(track) { track.text() }?.let { put("path", it) }
    put("cover", packed(cover))
})

internal fun packed(bytes: ByteArray): String {
    val out = ByteArrayOutputStream()
    val deflater = Deflater(Deflater.BEST_COMPRESSION)
    try { DeflaterOutputStream(out, deflater).use { it.write(bytes) } } finally { deflater.end() }
    return Base64.getEncoder().encodeToString(out.toByteArray())
}

internal fun unpacked(text: String?, size: Int): ByteArray? = runCatching {
    val inflater = Inflater()
    try {
        inflater.setInput(Base64.getDecoder().decode(text ?: return null))
        val out = ByteArray(size)
        var done = 0
        while (done < size) {
            val n = inflater.inflate(out, done, size - done)
            if (n <= 0) return null
            done += n
        }
        out
    } finally { inflater.end() }
}.getOrNull()

internal fun List<FixPiece>.patches(): List<XmlNode> = HashMap<FixTrack, String?>().let { texts -> map { it.node(texts) } }

internal fun Layer.withFix(attribute: String, original: String, result: String, width: Int, height: Int, patches: List<XmlNode>, media: MediaDeclaration?): Layer {
    val mark = XmlNode(AI_TAG, linkedMapOf("type" to AiKind.Fix.xml, "attribute" to attribute, "original" to original, "result" to result, "w" to "$width", "h" to "$height"),
        listOfNotNull(media?.takeIf { it.uri == original }?.node) + patches)
    val plain = node.with(attribute, result)
    return copy(node = plain.copy(children = plain.children.filterNot { it.name == AI_TAG && it["type"] == AiKind.Fix.xml } + mark))
}

internal class FixTarget(val holder: Layer, val cut: Layer, val source: Layer?, val attribute: String) {
    val mark: AiMark? get() = cut.fixMark
    val uri: String get() = mark?.original ?: cut.node[attribute]!!
}

internal val Layer.fixTarget: FixTarget? get() {
    val inside = nested?.layers
    if (inside != null) {
        if (aiMarks.none { it.kind == AiKind.Video }) return null
        val source = inside.getOrNull(0)?.takeIf { it.mediaFill?.video == true } ?: return null
        val matte = inside.getOrNull(1)?.takeIf { it.keyedMatte && it.node["fillVideo"] != null } ?: return null
        return FixTarget(this, matte, source, "fillVideo")
    }
    if (mediaFill?.video != false || backgroundMark?.original == null || aiBuried(AiKind.Background)) return null
    return FixTarget(this, this, null, "fillImage")
}

internal fun Scene.fixing(target: FixTarget, media: MediaDeclaration?, change: (Layer) -> Layer): Scene =
    (media?.let(::withMedia) ?: this).update(target.holder.id) { holder ->
        if (target.source == null) return@update change(holder)
        val inner = holder.nested ?: return@update holder
        holder.copy(node = holder.node.withChild("scene", inner.update(target.cut.id, change = change).node.with("totalTime", inner.node["totalTime"])))
    }

internal fun Scene.withoutFix(target: FixTarget): Scene = fixing(target, target.mark?.media) { it.withoutAiMark(AiKind.Fix) }
