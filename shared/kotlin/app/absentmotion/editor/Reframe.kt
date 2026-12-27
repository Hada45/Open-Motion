package app.absentmotion.editor

import android.content.Context
import androidx.annotation.StringRes
import app.absentmotion.R
import app.absentmotion.ai.displayTurn
import app.absentmotion.media.FaceDetector
import app.absentmotion.media.FaceSpot
import app.absentmotion.media.FrameReader
import app.absentmotion.media.RgbFrame
import app.absentmotion.media.faceFactor
import app.absentmotion.media.rgb
import app.absentmotion.model.Keyframe
import app.absentmotion.model.Layer
import app.absentmotion.model.Pt
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.formatFloats
import app.absentmotion.model.withKeyframes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal enum class ReframePace(@StringRes val label: Int, val seconds: Float, val still: Float) {
    Steady(R.string.reframe_steady, 1.4f, 0.26f), Normal(R.string.reframe_normal, 0.8f, 0.14f), Quick(R.string.reframe_quick, 0.35f, 0.05f)
}

internal val ReframeRatios = listOf(9 to 16, 4 to 5, 1 to 1, 16 to 9)

internal fun reframeSize(width: Int, height: Int, ratio: Pair<Int, Int>?): Pair<Int, Int> {
    val (a, b) = ratio ?: return width to height
    val short = min(width, height)
    val long = (short.toLong() * max(a, b) / min(a, b)).toInt() / 2 * 2
    return if (a <= b) short to long else long to short
}

internal const val INTEREST_GRID = 24
private const val SAMPLES_PER_SECOND = 5
private const val CUT = 0.42f

internal class ReframeSample(val pts: Long, val faces: List<FaceSpot>, val interest: FloatArray, val cut: Boolean)

internal class FrameGist(frame: RgbFrame) {
    val cells = FloatArray(INTEREST_GRID * INTEREST_GRID * 3)
    val detail = FloatArray(INTEREST_GRID * INTEREST_GRID)
    private val colors = FloatArray(64)

    init {
        val counts = FloatArray(INTEREST_GRID * INTEREST_GRID)
        for (y in 0 until frame.height) {
            val row = y * INTEREST_GRID / frame.height * INTEREST_GRID
            var before = -1
            for (x in 0 until frame.width) {
                val at = (y * frame.width + x) * 3
                val r = frame.pixels[at].toInt() and 255
                val g = frame.pixels[at + 1].toInt() and 255
                val b = frame.pixels[at + 2].toInt() and 255
                val cell = row + x * INTEREST_GRID / frame.width
                cells[cell * 3] += r.toFloat(); cells[cell * 3 + 1] += g.toFloat(); cells[cell * 3 + 2] += b.toFloat()
                counts[cell]++
                if (before >= 0) detail[cell] += abs(g - before).toFloat()
                before = g
                colors[(r shr 6) * 16 + (g shr 6) * 4 + (b shr 6)]++
            }
        }
        for (i in counts.indices) {
            val n = max(1f, counts[i])
            for (c in 0..2) cells[i * 3 + c] /= n
            detail[i] /= n
        }
        val all = colors.sum().coerceAtLeast(1f)
        for (i in colors.indices) colors[i] /= all
    }

    fun cutFrom(other: FrameGist): Boolean {
        var hist = 0f
        for (i in colors.indices) hist += abs(colors[i] - other.colors[i])
        var moved = 0f
        for (i in cells.indices) moved += abs(cells[i] - other.cells[i])
        return hist / 2 > CUT && moved / cells.size > 14f || moved / cells.size > 55f
    }

    fun interest(other: FrameGist?): FloatArray {
        val n = INTEREST_GRID * INTEREST_GRID
        val mean = FloatArray(3)
        for (i in 0 until n) for (c in 0..2) mean[c] += cells[i * 3 + c] / n
        val moved = FloatArray(n) { i -> if (other == null) 0f else (0..2).sumOf { c -> abs(cells[i * 3 + c] - other.cells[i * 3 + c]).toDouble() }.toFloat() }
        val usual = moved.sorted()[n / 2]
        val sharp = detail.sorted()[n / 2]
        return FloatArray(n) { i ->
            val odd = (0..2).sumOf { c -> abs(cells[i * 3 + c] - mean[c]).toDouble() }.toFloat()
            val x = (i % INTEREST_GRID + 0.5f) / INTEREST_GRID - 0.5f
            val y = (i / INTEREST_GRID + 0.5f) / INTEREST_GRID - 0.5f
            (3 * max(0f, moved[i] - usual * 1.5f - 3) + 0.25f * odd + 2 * max(0f, detail[i] - sharp)) * (1 - 0.9f * (x * x + y * y))
        }
    }
}

internal fun interestCentre(map: FloatArray, windowX: Float, windowY: Float): Pt {
    fun best(sums: FloatArray, share: Float): ClosedFloatingPointRange<Float> {
        val span = (share * INTEREST_GRID).coerceIn(1f, INTEREST_GRID.toFloat()).toInt()
        val totals = (0..INTEREST_GRID - span).map { from -> (from until from + span).sumOf { sums[it].toDouble() } }
        val top = totals.max()
        val even = (INTEREST_GRID - span) / 2f
        val from = totals.indices.filter { totals[it] >= top * 0.985 }.minByOrNull { abs(it - even) } ?: 0
        return from.toFloat()..(from + span).toFloat()
    }
    val rows = FloatArray(INTEREST_GRID); val columns = FloatArray(INTEREST_GRID)
    for (i in map.indices) { rows[i / INTEREST_GRID] += map[i]; columns[i % INTEREST_GRID] += map[i] }
    val across = best(columns, windowX)
    val down = best(rows, windowY)
    var x = 0f; var y = 0f; var weight = 0f
    for (i in map.indices) {
        val cx = i % INTEREST_GRID + 0.5f; val cy = i / INTEREST_GRID + 0.5f
        if (cx !in across || cy !in down) continue
        x += cx * map[i]; y += cy * map[i]; weight += map[i]
    }
    return if (weight <= 0f) Pt(0.5f, 0.5f) else Pt(x / weight / INTEREST_GRID, y / weight / INTEREST_GRID)
}

internal fun faceCentre(faces: List<FaceSpot>, last: Pt?, cropWidth: Float, cropHeight: Float): Pt? {
    val lead = faces.maxByOrNull { f -> f.size * (if (last != null && abs(f.x - last.x) < f.size * 1.5f && abs(f.y - last.y) < f.size * 2f) 1.6f else 1f) } ?: return null
    var left = lead.x - lead.size / 2; var right = lead.x + lead.size / 2; var top = lead.y - lead.size / 2; var bottom = lead.y + lead.size / 2
    for (f in faces.sortedByDescending { it.size }) {
        if (f === lead || f.size < lead.size * 0.5f) continue
        val l = min(left, f.x - f.size / 2); val r = max(right, f.x + f.size / 2); val t = min(top, f.y - f.size / 2); val b = max(bottom, f.y + f.size / 2)
        if (r - l > cropWidth * 0.92f || b - t > cropHeight * 0.92f) continue
        left = l; right = r; top = t; bottom = b
    }
    return Pt((left + right) / 2, (top + bottom) / 2 + lead.size * 0.5f)
}

internal suspend fun lookForSubjects(
    wanted: List<Long>, between: (Long, Long) -> Long?,
    read: suspend (List<Long>, suspend (Long, RgbFrame, List<FaceSpot>) -> Unit) -> Unit,
    progress: suspend (Float) -> Unit = {},
): List<ReframeSample> {
    val out = ArrayList<ReframeSample>(wanted.size)
    val cuts = ArrayList<Pair<Int, Pair<FrameGist, FrameGist>>>()
    var before: FrameGist? = null
    var done = 0
    for (batch in wanted.chunked(BATCH)) {
        read(batch) { pts, frame, faces ->
            val gist = FrameGist(frame)
            val cut = before?.let(gist::cutFrom) == true
            if (cut) cuts += out.size to (before!! to gist)
            out += ReframeSample(pts, faces, gist.interest(before.takeUnless { cut }), cut)
            before = gist
        }
        done += batch.size
        progress(done.toFloat() / wanted.size * 0.92f)
    }
    for ((n, entry) in cuts.withIndex()) {
        val (index, gists) = entry
        var low = out[index - 1].pts
        var high = out[index].pts
        while (true) {
            val middle = between(low, high) ?: break
            var late = true
            read(listOf(middle)) { _, frame, _ -> late = FrameGist(frame).cutFrom(gists.first) }
            if (late) high = middle else low = middle
        }
        if (high < out[index].pts) out[index] = ReframeSample(high, out[index].faces, out[index].interest, true)
        progress(0.92f + 0.08f * (n + 1) / cuts.size)
    }
    return out
}

internal fun Scene.reframed(id: Long, samples: List<ReframeSample>, pts: List<Long>, frames: List<Int>, frameWidth: Int, frameHeight: Int, ratio: Pair<Int, Int>?, zoom: Float, pace: ReframePace): Scene {
    val (newWidth, newHeight) = reframeSize(width, height, ratio)
    val canvas = if (newWidth == width && newHeight == height) this else resizedAroundCentre(newWidth, newHeight)
    val layer = canvas.layer(id) ?: return this
    if (frames.isEmpty() || samples.isEmpty()) return this
    val plain = layer.withoutMoves(frameStart(frames.first()), fps)
    val still = canvas.update(id) { plain }
    val toScene = still.videoToScene(plain, frames.first(), frameWidth, frameHeight) ?: return this
    val origin = still.place(plain, frameStart(frames.first()))
    val corners = listOf(Pt(0f, 0f), Pt(frameWidth.toFloat(), 0f), Pt(0f, frameHeight.toFloat()), Pt(frameWidth.toFloat(), frameHeight.toFloat())).map(toScene::map)
    val left = corners.minOf { it.x }; val right = corners.maxOf { it.x }; val top = corners.minOf { it.y }; val bottom = corners.maxOf { it.y }
    if (right - left < 1f || bottom - top < 1f) return this
    val k = max(newWidth / (right - left), newHeight / (bottom - top)) * zoom.coerceIn(1f, 3f)
    val inverse = toScene.inverse() ?: return this
    val cropWidth = (abs(inverse.a) * newWidth + abs(inverse.c) * newHeight).toFloat() / k
    val cropHeight = (abs(inverse.b) * newWidth + abs(inverse.d) * newHeight).toFloat() / k

    var last: Pt? = null
    val targets = samples.map { s ->
        if (s.cut) last = null
        val face = faceCentre(s.faces, last, cropWidth, cropHeight)
        if (face != null) last = face
        face
    }
    val shots = ArrayList<IntRange>()
    var start = 0
    for (i in 1..samples.size) if (i == samples.size || samples[i].cut) { shots += start until i; start = i }
    val centres = arrayOfNulls<Pt>(samples.size)
    for (shot in shots) {
        val seen = shot.filter { targets[it] != null }
        for (i in shot) centres[i] = if (seen.size * 5 >= shot.count()) {
            val next = seen.firstOrNull { it >= i }
            val previous = seen.lastOrNull { it <= i }
            when {
                next == null -> targets[previous!!]
                previous == null || previous == next -> targets[next]
                else -> {
                    val u = (samples[i].pts - samples[previous].pts).toFloat() / (samples[next].pts - samples[previous].pts).coerceAtLeast(1)
                    Pt(targets[previous]!!.x + (targets[next]!!.x - targets[previous]!!.x) * u, targets[previous]!!.y + (targets[next]!!.y - targets[previous]!!.y) * u)
                }
            }
        } else interestCentre(samples[i].interest, cropWidth / frameWidth, cropHeight / frameHeight).let { Pt(it.x * frameWidth, it.y * frameHeight) }
    }
    val times = samples.map { it.pts }
    val shotOf = IntArray(samples.size).also { for ((n, shot) in shots.withIndex()) for (i in shot) it[i] = n }
    fun sampleAt(p: Long): Int = times.binarySearch(p).let { if (it >= 0) it else -it - 2 }.coerceIn(0, samples.lastIndex)
    val raw = pts.map { p ->
        val i = sampleAt(p)
        val a = centres[i]!!
        val b = centres.getOrNull(i + 1)?.takeIf { shotOf[i + 1] == shotOf[i] }
        val u = if (b == null) 0f else ((p - times[i]).toFloat() / (times[i + 1] - times[i]).coerceAtLeast(1)).coerceIn(0f, 1f)
        val at = toScene.map(if (b == null) a else Pt(a.x + (b.x - a.x) * u, a.y + (b.y - a.y) * u))
        floatArrayOf(shift(at.x, origin.x, k, left, right, newWidth), shift(at.y, origin.y, k, top, bottom, newHeight))
    }
    val keys = ArrayList<Pair<Int, FloatArray>>()
    var from = 0
    for (i in 1..frames.size) {
        if (i < frames.size && shotOf[sampleAt(pts[i])] == shotOf[sampleAt(pts[i - 1])] && abs(pts[i] - pts[i - 1]) < 1_000_000L) continue
        val part = raw.subList(from, i)
        val path = steadied(part, pace, fps, floatArrayOf(newWidth.toFloat(), newHeight.toFloat()))
        val at = FloatArray(path.size) { it.toFloat() }
        for (j in simplifyKeys(at, path, max(newWidth, newHeight) * 0.002f)) keys += from + j to path[j]
        from = i
    }
    val parent = still.chain(plain).getOrNull(1)
    val length = (layer.endTime - layer.startTime).coerceAtLeast(1)
    val placed = keys.mapNotNull { (i, move) ->
        val ms = frameStart(frames[i])
        val world = origin.copy(x = origin.x + move[0], y = origin.y + move[1], sx = origin.sx * k, sy = origin.sy * k)
        (if (parent == null) world else decompose(world, still.place(parent, ms), plain.pull(ms, fps)))?.let { (ms - layer.startTime).toFloat() / length to it }
    }
    if (placed.isEmpty()) return this
    val transform = plain.node.child("transform") ?: XmlNode("transform")
    val distinct = placed.map { formatFloats(it.second.part("location")) }.distinct().size == 1
    val location = (transform.child("location") ?: XmlNode("location")).let { n ->
        if (distinct) n.with("value", formatFloats(placed.first().second.part("location")))
        else n.withKeyframes(placed.map { (t, p) -> Keyframe(t.coerceIn(0f, 1f), formatFloats(p.part("location"))) })
    }
    val scale = (transform.child("scale") ?: XmlNode("scale")).with("value", formatFloats(placed.first().second.part("scale")))
    return still.update(id) { l -> l.copy(node = l.node.withChild("transform", transform.withChild("location", location).withChild("scale", scale))) }
}

private fun shift(at: Float, origin: Float, k: Float, low: Float, high: Float, size: Int): Float {
    val move = size / 2f - (origin + k * (at - origin))
    val from = size - (origin + k * (high - origin))
    val to = -(origin + k * (low - origin))
    return move.coerceIn(minOf(from, to), maxOf(from, to))
}

private const val MAX_LAG = 0.3f

internal fun steadied(path: List<FloatArray>, pace: ReframePace, fps: Int, size: FloatArray): List<FloatArray> {
    if (path.size < 2) return path
    val calm = FloatArray(2) { c ->
        val sorted = path.map { it[c] }.sorted()
        val low = sorted[(sorted.size * 0.05f).toInt()]
        val high = sorted[((sorted.size - 1) * 0.95f).toInt()]
        if (high - low <= size[c] * pace.still) sorted[sorted.size / 2] else Float.NaN
    }
    if (calm.none { it.isNaN() }) return path.map { calm.copyOf() }
    val mirrored = min(path.size - 1, (pace.seconds * fps * 3).toInt())
    fun edge(i: Int) = path[(if (i < 0) -i else if (i > path.lastIndex) 2 * path.lastIndex - i else i).coerceIn(0, path.lastIndex)]
    val padded = List(path.size + 2 * mirrored) { edge(it - mirrored) }
    val slow = smoothFace(padded, FloatArray(padded.size) { pace.seconds * fps })
    val near = slow.mapIndexed { i, p -> FloatArray(2) { c -> p[c].coerceIn(padded[i][c] - size[c] * MAX_LAG, padded[i][c] + size[c] * MAX_LAG) } }
    val smooth = smoothFace(near, FloatArray(near.size) { pace.seconds * fps / 4 }).subList(mirrored, mirrored + path.size)
    return smooth.map { p -> FloatArray(2) { c -> if (calm[c].isNaN()) p[c] else calm[c] } }
}

private fun Layer.withoutMoves(timeMs: Int, fps: Int): Layer {
    val now = at(timeMs, fps)
    val transform = node.child("transform") ?: XmlNode("transform")
    val here = now.transform("location", 0f, 0f, 0f)
    val size = now.transform("scale", 1f, 1f)
    return copy(node = node.withChild("transform", transform.withChild("location", XmlNode("location").with("value", formatFloats(here))).withChild("scale", XmlNode("scale").with("value", formatFloats(size)))))
}

internal fun Scene.resizedAroundCentre(newWidth: Int, newHeight: Int): Scene {
    val dx = (newWidth - width) / 2f
    val dy = (newHeight - height) / 2f
    val sized = withSettings(newWidth, newHeight, fps, bgColor)
    return layers.filter { chain(it).size == 1 && it.node.child("transform")?.child("location") != null }.fold(sized) { scene, layer ->
        scene.update(layer.id) { l ->
            val transform = l.node.child("transform")!!
            fun moved(text: String?): String? = text?.split(',')?.map { it.toFloatOrNull() ?: 0f }?.let { v -> formatFloats(FloatArray(max(2, v.size)) { (v.getOrNull(it) ?: 0f) + if (it == 0) dx else if (it == 1) dy else 0f }) }
            val location = transform.child("location")!!.let { n ->
                (if (n["value"] != null) n.with("value", moved(n["value"])) else n).copy(children = n.children.map { if (it.name == "kf") it.with("v", moved(it["v"])) else it })
            }
            l.copy(node = l.node.withChild("transform", transform.withChild("location", location)))
        }
    }
}

internal class ReframePlan(val uri: String, val samples: List<ReframeSample>, val pts: List<Long>, val frames: List<Int>, val width: Int, val height: Int)

internal suspend fun reframePlan(context: Context, scene: Scene, layer: Layer, progress: (Float) -> Unit): ReframePlan? {
    val uri = layer.mediaFill?.takeIf { it.video }?.uri ?: return null
    val media = scene.media(uri)?.takeIf { it.width > 0 && it.height > 0 } ?: return null
    val frames = (scene.firstShownFrame(layer.startTime)..scene.lastShownFrame(layer.endTime)).toList()
    if (frames.isEmpty()) return null
    return withContext(Dispatchers.IO) {
        FrameReader(context, uri).use { reader ->
            FaceDetector.open(context).use { detector ->
                val turn = displayTurn(media.orientation)
                val pts = scene.framePts(layer, frames, reader.timestamps)
                val all = pts.distinct().sorted()
                val wanted = all.fold(ArrayList<Long>()) { kept, p -> kept.apply { if (isEmpty() || p - last() >= 1_000_000L / SAMPLES_PER_SECOND) add(p) } }
                val samples = lookForSubjects(wanted, { low, high ->
                    val a = all.binarySearch(low); val b = all.binarySearch(high)
                    if (a < 0 || b < 0 || b - a < 2) null else all[(a + b) / 2]
                }, { batch, deliver ->
                    reader.read(batch) { p, yuv -> deliver(p, yuv.rgb(faceFactor(yuv.width, yuv.height)), detector.faces(yuv, turn, media.width, media.height)) }
                }, { withContext(Dispatchers.Main) { progress(it) } })
                ReframePlan(uri, samples, pts, frames, media.width, media.height)
            }
        }
    }
}

internal fun EditorState.applyReframe(layerId: Long, plan: ReframePlan, ratio: Pair<Int, Int>?, zoom: Float, pace: ReframePace) = edit { s ->
    if (s.layer(layerId)?.mediaFill?.uri != plan.uri) s
    else s.reframed(layerId, plan.samples, plan.pts, plan.frames, plan.width, plan.height, ratio, zoom, pace)
}
