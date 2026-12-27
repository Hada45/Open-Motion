package app.absentmotion.ai

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import app.absentmotion.R
import app.absentmotion.editor.Sim
import app.absentmotion.i18n.AppText
import app.absentmotion.library.openableUri
import app.absentmotion.media.FrameReader
import app.absentmotion.media.LumaFrame
import app.absentmotion.media.MotionFrame
import app.absentmotion.media.Yuv
import app.absentmotion.media.decodePicture
import app.absentmotion.media.luma
import app.absentmotion.media.ptsAt
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.layerTracks
import app.absentmotion.model.videoTimeUs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val VIDEO_SIDE = 1280
private const val FOLLOW_BATCH = 16
private const val FORWARD_BATCH = 64

internal fun fixSide(ramBytes: Long): Int = if (ramBytes in 1..3_300_000_000L) 1280 else if (ramBytes in 1..5_800_000_000L) 1600 else 2048

internal fun plainAlpha(code: Int): Int = (((code / 255f - 0.5f) * 6f + 0.5f).coerceIn(0f, 1f) * 255f + 0.5f).toInt()

internal class FixWork private constructor(
    private val context: Context, val target: FixTarget, val session: FixSession, private val turn: Int, private val video: FixVideo?, val range: IntRange, start: Int,
) : Closeable {
    val still: Boolean get() = video == null
    var index = start
        private set
    val count: Int get() = range.last - range.first + 1
    val timeUs: Long get() = session.frame.time

    fun next(): Long = video?.times?.getOrNull(index + 1) ?: Long.MAX_VALUE

    suspend fun go(to: Int, progress: suspend (Float) -> Unit = {}) {
        val source = video ?: return
        val at = to.coerceIn(range)
        val time = source.times[at]
        val frame = withContext(Dispatchers.Default) {
            source.follow(session.pieces, time, time, at, progress)
            source.frame(at)
        }
        index = at
        session.show(frame)
    }

    suspend fun write(report: AiProgress): AiMedia = if (video == null) writePicture(report) else video.write(context, session.pieces, report)

    private suspend fun writePicture(report: AiProgress): AiMedia {
        val file = aiFile(context, "png")
        var cut: Bitmap? = null
        var photo: Bitmap? = null
        var success = false
        try {
            report(0.05f, AppText.get(R.string.cutout_fix_saving))
            cut = opened(context, target.uri, Int.MAX_VALUE / 4).let { if (it.isMutable && it.config == Bitmap.Config.ARGB_8888) it else checkNotNull(it.copy(Bitmap.Config.ARGB_8888, true)) { AppText.get(R.string.ai_cannot_decode_image) }.also { _ -> it.recycle() } }
            coroutineContext.ensureActive()
            report(0.25f, AppText.get(R.string.cutout_fix_saving))
            photo = opened(context, checkNotNull(target.holder.backgroundMark?.original), max(cut.width, cut.height)).fitted(cut.width, cut.height)
            coroutineContext.ensureActive()
            report(0.45f, AppText.get(R.string.cutout_fix_saving))
            cut.setHasAlpha(true)
            session.mixInto(cut, photo, turn)
            photo.recycle()
            coroutineContext.ensureActive()
            report(0.6f, AppText.get(R.string.cutout_fix_saving))
            file.outputStream().use { check(cut.compress(Bitmap.CompressFormat.PNG, 100, it)) { AppText.get(R.string.ai_cannot_save_image) } }
            return aiMedia(context, file, "image/png", mapOf("width" to "${cut.width}", "height" to "${cut.height}", "orientation" to "$turn")).also { success = true }
        } finally {
            cut?.recycle()
            photo?.recycle()
            if (!success) file.delete()
        }
    }

    override fun close() { video?.close() }

    companion object {
        suspend fun open(context: Context, scene: Scene, target: FixTarget, timeMs: Int): FixWork {
            var opened: FixWork? = null
            try {
                return withContext(Dispatchers.IO) { (if (target.source == null) picture(context, scene, target) else video(context, scene, target, target.source, timeMs)).also { opened = it } }
            } catch (e: CancellationException) {
                opened?.close()
                throw e
            }
        }

        private fun picture(context: Context, scene: Scene, target: FixTarget): FixWork {
            val mark = checkNotNull(target.holder.backgroundMark)
            val original = checkNotNull(mark.original)
            val turn = (scene.media(original) ?: mark.media)?.orientation ?: 0
            val before = target.mark?.fixes()
            val side = before?.let { max(it.width, it.height) } ?: fixSide(aiRam(context))
            val cut = opened(context, target.uri, side).turned(turn)
            val width = before?.width ?: cut.width
            val height = before?.height ?: cut.height
            val pixels = cut.pixels(width, height)
            val photo = opened(context, original, side).turned(turn).pixels(width, height)
            val frame = FixFrame(0L, photo, ByteArray(pixels.size) { (pixels[it] ushr 24).toByte() }, pixels)
            return FixWork(context, target, FixSession(width, height, true, frame, before?.pieces.orEmpty(), keptBytes(context)), turn, null, 0..0, 0)
        }

        private suspend fun video(context: Context, scene: Scene, target: FixTarget, source: Layer, timeMs: Int): FixWork {
            val uri = source.mediaFill!!.uri
            val turn = scene.media(uri)?.orientation ?: 0
            val before = target.mark?.fixes()
            val video = try { FixVideo(context, uri, target.uri, target.cut.codedMatte, turn) } catch (e: Exception) { throw IllegalStateException(AppText.get(R.string.cutout_fix_no_original), e) }
            try {
                video.open(before?.let { it.width to it.height })
                val (first, last, now) = video.shown(scene, target, timeMs)
                val pieces = before?.pieces.orEmpty()
                video.follow(pieces, video.times[now], video.times[now])
                return FixWork(context, target, FixSession(video.width, video.height, false, video.frame(now), pieces, keptBytes(context)), turn, video, first..last, now)
            } catch (e: Throwable) {
                video.close()
                throw e
            }
        }

        private fun keptBytes(context: Context): Long = (if (fixSide(aiRam(context)) > 1280) 40L else 16L) shl 20

        private fun opened(context: Context, uri: String, side: Int): Bitmap =
            checkNotNull(decodePicture(context.contentResolver, Uri.parse(openableUri(uri)), side, keepOutOfMemory = true)) { AppText.get(R.string.cutout_fix_no_original) }

        private fun Bitmap.fitted(width: Int, height: Int): Bitmap =
            if (this.width == width && this.height == height) this else Bitmap.createScaledBitmap(this, width, height, true).also { if (it !== this) recycle() }

        private fun Bitmap.pixels(width: Int, height: Int): IntArray = fitted(width, height).let { b -> IntArray(width * height).also { b.getPixels(it, 0, width, 0, 0, width, height); b.recycle() } }
    }
}

private fun fromStored(width: Int, height: Int, turn: Int, w: Int, h: Int): FloatArray = FixPiece(true, FixArea.Nothing, ByteArray(0), FixTrack(0L)).fromFrame(Sim(), width, height, turn, w, h)

internal fun mixed(cut: Int, photo: Int, add: Int, del: Int): Int {
    val gone = min(del, 255 - add)
    val kept = (cut ushr 24) * (255 - add - gone)
    val back = (photo ushr 24) * add
    val all = kept + back
    if (all <= 0) return photo and 0x00FFFFFF
    fun part(shift: Int) = (((cut shr shift) and 255) * kept.toLong() + ((photo shr shift) and 255) * back.toLong() + all / 2) / all
    return ((all + 127) / 255 shl 24) or (part(16).toInt() shl 16) or (part(8).toInt() shl 8) or part(0).toInt()
}

internal fun FixSession.mixInto(cut: Bitmap, photo: Bitmap, turn: Int) {
    val w = cut.width
    val h = cut.height
    val whole = FixPlanes(width, height)
    for (piece in flat()) whole.lay(piece)
    val m = fromStored(width, height, turn, w, h)
    val row = IntArray(w)
    val other = IntArray(w)
    for (y in 0 until h) {
        var read = false
        for (x in 0 until w) {
            val sx = m[0] * (x + 0.5f) + m[1] * (y + 0.5f) + m[2]
            val sy = m[3] * (x + 0.5f) + m[4] * (y + 0.5f) + m[5]
            val add = sampled(whole.add, width, height, sx, sy)
            val del = sampled(whole.del, width, height, sx, sy)
            if (add == 0 && del == 0) continue
            if (!read) {
                cut.getPixels(row, 0, w, 0, y, w, 1)
                photo.getPixels(other, 0, w, 0, y, w, 1)
                read = true
            }
            row[x] = mixed(row[x], other[x], add, del)
        }
        if (read) cut.setPixels(row, 0, w, 0, y, w, 1)
    }
}

internal class FixVideo(context: Context, private val source: String, private val matte: String, private val coded: Boolean, private val turn: Int) : Closeable {
    private val pictures = FrameReader(context, source)
    private val mattes = try { FrameReader(context, matte) } catch (e: Exception) { pictures.close(); throw e }
    private val lock = Mutex()
    val times: LongArray = matteTimes(mattes.timestamps)
    private val gap = if (times.size > 1) (times.last() - times.first()) / (times.size - 1) else 33_333L
    var width = 0
        private set
    var height = 0
        private set
    private var matteWidth = 0
    private var matteHeight = 0
    private var factor = 1
    private var smallWidth = 0
    private var smallHeight = 0

    private class Seen(val motion: MotionFrame, val colours: IntArray?, val base: ByteArray?)

    private class Runner(val own: FixFollower, val beside: FixFollower, var at: Long)

    private val runners = HashMap<Pair<FixTrack, Boolean>, Runner>()
    private var prepared: FixFrame? = null

    private fun sourceAt(time: Long) = pictures.timestamps.ptsAt(time + gap / 4)

    suspend fun open(size: Pair<Int, Int>?) = lock.withLock {
        var w = 0
        var h = 0
        pictures.read(listOf(sourceAt(times.first()))) { _, yuv ->
            w = yuv.width
            h = yuv.height
            factor = max(1, ceil(max(w, h) / FOLLOW_SIDE.toDouble()).toInt())
            yuv.luma(factor).turned(turn).let { smallWidth = it.width; smallHeight = it.height }
        }
        check(w > 0 && h > 0) { AppText.get(R.string.cutout_fix_no_original) }
        if (turn % 180 != 0) { val t = w; w = h; h = t }
        val k = min(1.0, VIDEO_SIDE.toDouble() / max(w, h))
        width = size?.first ?: (w * k).roundToInt().coerceAtLeast(1)
        height = size?.second ?: (h * k).roundToInt().coerceAtLeast(1)
    }

    fun shown(scene: Scene, target: FixTarget, timeMs: Int): Triple<Int, Int, Int> {
        val track = scene.layerTracks().firstOrNull { it.layer.id == target.cut.id && it.parents.any { (p, _) -> p.id == target.holder.id } }
            ?: return Triple(0, times.lastIndex, 0)
        fun at(ms: Int): Int? = track.timeAt(ms.toDouble(), false)?.let { near(track.layer.videoTimeUs(it.ms.toInt(), track.scene)) }
        val from = target.holder.startTime
        val to = max(from, target.holder.endTime)
        val seen = (0..SAMPLES).mapNotNull { at(from + ((to - from).toLong() * it / SAMPLES).toInt()) }
        val now = at(timeMs.coerceIn(from, to)) ?: 0
        val first = min(seen.minOrNull() ?: 0, now)
        return Triple(first, max(seen.maxOrNull() ?: times.lastIndex, now), now)
    }

    private fun near(time: Long): Int {
        val found = times.binarySearch(time)
        return (if (found >= 0) found else -found - 2).coerceIn(0, times.lastIndex)
    }

    suspend fun frame(index: Int): FixFrame = lock.withLock {
        val time = times[index]
        prepared?.takeIf { it.time == time }?.let { prepared = null; return@withLock it }
        var picture: IntArray? = null
        var base: ByteArray? = null
        pictures.read(listOf(sourceAt(time))) { _, yuv -> picture = yuv.upright(width, height, turn, pictures.colorStandard, pictures.fullRange) }
        mattes.read(listOf(time)) { _, yuv ->
            matteWidth = yuv.width
            matteHeight = yuv.height
            base = alphas(yuv, width, height)
        }
        FixFrame(time, checkNotNull(picture) { AppText.get(R.string.cutout_fix_no_original) }, checkNotNull(base) { AppText.get(R.string.cutout_fix_no_original) })
    }

    private fun alphas(yuv: Yuv, width: Int, height: Int): ByteArray {
        val codes = yuv.luma(1).pixels
        if (!mattes.fullRange) for (i in codes.indices) codes[i] = ((((codes[i].toInt() and 255) - 16) * 255 + 109) / 219).coerceIn(0, 255).toByte()
        val m = fromStored(yuv.width, yuv.height, (360 - turn) % 360, width, height)
        return ByteArray(width * height) {
            val x = it % width + 0.5f
            val y = it / width + 0.5f
            val code = held(codes, yuv.width, yuv.height, m[0] * x + m[1] * y + m[2], m[3] * x + m[4] * y + m[5])
            (if (coded) plainAlpha(code) else code).toByte()
        }
    }

    private fun next(piece: FixPiece, forward: Boolean): Long {
        val end = if (forward) piece.track.last else piece.track.first
        if (runners[piece.track to forward]?.at != end) return end
        return (if (forward) times.firstOrNull { it > end } else times.lastOrNull { it < end }) ?: end
    }

    suspend fun follow(pieces: List<FixPiece>, from: Long, to: Long, show: Int = -1, progress: suspend (Float) -> Unit = {}) {
        fun last(piece: FixPiece) = times.lastOrNull { it <= to && it < piece.until } ?: piece.track.last
        fun first(piece: FixPiece) = times.firstOrNull { it >= from && it >= piece.from } ?: piece.track.first
        val wanted = pieces.filter { it.until > from && it.from <= to }
        val later = wanted.filter { it.track.last < last(it) }
        val sooner = wanted.filter { it.track.first > first(it) }
        val ahead = if (later.isEmpty()) emptyList() else (later.minOf { next(it, true) }..later.maxOf(::last)).let { span -> times.filter { it in span } }
        val behind = if (sooner.isEmpty()) emptyList() else (sooner.minOf(::first)..sooner.maxOf { next(it, false) }).let { span -> times.filter { it in span } }.asReversed()
        val total = (ahead.size + behind.size).coerceAtLeast(1)
        var done = 0
        for ((steps, list, forward) in listOf(Triple(ahead, later, true), Triple(behind, sooner, false))) {
            for (batch in steps.chunked(if (forward) FORWARD_BATCH else FOLLOW_BATCH)) {
                val held = ArrayList<Pair<Long, Seen>>()
                each(batch, list.any { it.track.look != null }, times.getOrNull(show)?.takeIf { it in batch }) { time, frame ->
                    coroutineContext.ensureActive()
                    if (forward) for (piece in list) step(piece, time, frame, true) else held += time to frame
                    if (++done % 8 == 0) progress(done.toFloat() / total)
                }
                for ((time, frame) in held.asReversed()) for (piece in list) step(piece, time, frame, false)
            }
        }
        val tracks = pieces.mapTo(HashSet()) { it.track }
        runners.keys.removeAll { (track, forward) -> track !in tracks || if (forward) track.last >= times.last() else track.first <= times.first() }
        for ((at, list) in wanted.filterNot { it.track.looked }.groupBy { it.track.at }) {
            val painted = frame(near(at))
            for (piece in list) if (!piece.track.looked) piece.learn(painted.picture, painted.base, width, height)
        }
    }

    private fun step(piece: FixPiece, time: Long, frame: Seen, forward: Boolean) {
        val track = piece.track
        val end = if (forward) track.last else track.first
        if (if (forward) time < end else time > end) return
        if (if (forward) time >= piece.until else time < piece.from) return
        val runner = runners[track to forward]?.takeIf { it.at == end }
            ?: Runner(piece.follower(width, height, track.own(end)), piece.neighbour(width, height, track.beside(end)), if (forward) Long.MIN_VALUE else Long.MAX_VALUE).also { runners[track to forward] = it }
        if (time == end && runner.at == end) return
        val own = runner.own.next(frame.motion)
        val colours = frame.colours
        val base = frame.base
        val beside = if (colours == null || base == null || track.look == null) own else runner.beside.next(frame.motion).takeIf { !runner.beside.blind } ?: own
        runner.at = time
        if (time == end) return
        if (beside === own || colours == null || base == null) track.put(time, own)
        else track.put(time, own, beside, piece.use(own, width, colours, base, frame.motion), piece.use(beside, width, colours, base, frame.motion))
    }

    private suspend fun each(batch: List<Long>, colours: Boolean, show: Long?, use: suspend (Long, Seen) -> Unit) = lock.withLock {
        val bases = HashMap<Long, ByteArray>()
        var base: ByteArray? = null
        if (colours || show != null) mattes.read(if (colours) batch.sorted() else listOf(show!!)) { at, yuv ->
            if (colours) bases[at] = alphas(yuv, smallWidth, smallHeight)
            if (at == show) base = alphas(yuv, width, height)
            matteWidth = yuv.width
            matteHeight = yuv.height
        }
        var picture: IntArray? = null
        val sources = batch.sorted().groupBy(::sourceAt)
        pictures.read(sources.keys.sorted()) { at, yuv ->
            val motion = MotionFrame(yuv.luma(factor).turned(turn))
            val seen = if (colours) yuv.upright(smallWidth, smallHeight, turn, pictures.colorStandard, pictures.fullRange) else null
            if (show != null && at == sourceAt(show)) picture = yuv.upright(width, height, turn, pictures.colorStandard, pictures.fullRange)
            for (time in sources.getValue(at)) use(time, Seen(motion, seen, bases.remove(time)))
        }
        if (show != null) prepared = picture?.let { p -> base?.let { FixFrame(show, p, it) } }
    }

    suspend fun write(context: Context, pieces: List<FixPiece>, report: AiProgress): AiMedia {
        report(0f, AppText.get(R.string.cutout_fix_following))
        lock.withLock { ahead.clear() }
        withContext(Dispatchers.Default) { follow(pieces, times.first(), times.last()) { report(FOLLOW_SHARE * it, AppText.get(R.string.cutout_fix_following)) } }
        if (matteWidth == 0) frame(0)
        val gaps = (1 until times.size).map { times[it] - times[it - 1] }.sorted()
        val usual = gaps.getOrNull(gaps.size / 2) ?: gap
        val uneven = gaps.count { abs(it - usual) > usual / 5 } > gaps.size / 50
        val fps = (if (uneven) 2_000_000f / usual else 1_000_000f / gap).coerceIn(1f, 240f)
        val layer = Layer(XmlNode("shape", linkedMapOf("id" to "1", "startTime" to "0", "endTime" to "0", "fillType" to "media", "fillVideo" to matte, "inTime" to "${(times.first() + 999) / 1000}")))
        val media = MediaDeclaration(XmlNode("media", linkedMapOf("uri" to matte, "width" to "$matteWidth", "height" to "$matteHeight", "fps" to "$fps", "duration" to "${times.last() + gap}")))
        val share = if (pieces.any { it.track.at != it.track.last || it.track.at != it.track.first }) FOLLOW_SHARE else 0f
        val planes = FixPlanes(width, height)
        return rewriteVideo(context, VideoJob(layer, media), { f, _ -> report(share + (1 - share) * f, AppText.get(R.string.cutout_fix_saving)) }) { pts, argb, w, h, emit ->
            correct(argb, w, h, pieces, near(pts + gap / 4), planes)
            emit(pts, argb)
        }
    }

    private class Colours(val window: FixArea, val picture: IntArray)

    private val ahead = HashMap<Long, Colours>()

    private fun window(pieces: List<FixPiece>, time: Long): FixArea = pieces.fold(FixArea.Nothing) { all, piece -> if (piece.activeAt(time)) all.with(piece.areaAt(time, width, height)) else all }

    private suspend fun colours(pieces: List<FixPiece>, index: Int): Colours? = lock.withLock {
        ahead.remove(times[index])?.let { return@withLock it }
        ahead.clear()
        val wanted = LinkedHashMap<Long, FixArea>()
        var room = AHEAD_POINTS
        for (i in index until min(times.size, index + FORWARD_BATCH)) {
            val window = window(pieces, times[i])
            room -= window.w * window.h
            if (i > index && room < 0) break
            if (!window.empty) wanted[times[i]] = window
        }
        val sources = wanted.keys.groupBy(::sourceAt)
        pictures.read(sources.keys.sorted()) { at, yuv ->
            for (time in sources.getValue(at)) wanted.getValue(time).let { ahead[time] = Colours(it, yuv.upright(width, height, turn, pictures.colorStandard, pictures.fullRange, it)) }
        }
        ahead.remove(times[index])
    }

    private suspend fun correct(argb: IntArray, w: Int, h: Int, pieces: List<FixPiece>, index: Int, planes: FixPlanes) {
        val time = times[index]
        val window = window(pieces, time)
        val box = window.stored(width, height, w, h, turn)
        if (box.empty) return
        val active = pieces.filter { it.activeAt(time) }
        val seen = if (active.any { it.track.look != null && it.track.at != time }) colours(pieces, index) else null
        for (piece in active) planes.lay(piece.seenAt(time, width, height, seen?.picture, window))
        val m = fromStored(width, height, turn, w, h)
        val wide = if (coded) box.grown(EDGE_REACH * 2, w, h) else box
        val inner = if (coded) box.grown(EDGE_REACH, w, h) else box
        val alpha = ByteArray(wide.w * wide.h) {
            val x = wide.x0 + it % wide.w
            val y = wide.y0 + it / wide.w
            val sx = m[0] * (x + 0.5f) + m[1] * (y + 0.5f) + m[2]
            val sy = m[3] * (x + 0.5f) + m[4] * (y + 0.5f) + m[5]
            val code = argb[y * w + x] and 255
            fixed(if (coded) plainAlpha(code) else code, sampled(planes.add, width, height, sx, sy), sampled(planes.del, width, height, sx, sy)).toByte()
        }
        planes.clear(window)
        val out = if (coded) encodeMatte(alpha, wide.w, wide.h) else alpha
        for (y in inner.y0..inner.y1) for (x in inner.x0..inner.x1) {
            val v = out[(y - wide.y0) * wide.w + x - wide.x0].toInt() and 255
            argb[y * w + x] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
    }

    override fun close() {
        CoroutineScope(Dispatchers.IO).launch {
            lock.withLock {
                pictures.close()
                mattes.close()
            }
        }
    }

    private companion object {
        const val SAMPLES = 40
        const val EDGE_REACH = 9
        const val AHEAD_POINTS = 2_000_000
        const val FOLLOW_SHARE = 0.4f
    }
}

internal fun matteTimes(stamps: LongArray): LongArray {
    if (stamps.size < 3 || stamps[0] != 0L) return stamps
    val usual = (stamps.last() - stamps[1]) / (stamps.size - 2)
    return if (stamps[1] - stamps[0] > usual * 3 / 2) stamps.copyOfRange(1, stamps.size) else stamps
}

private fun FixArea.stored(width: Int, height: Int, w: Int, h: Int, turn: Int): FixArea {
    if (empty) return this
    val corners = listOf(x0 to y0, x1 + 1 to y0, x0 to y1 + 1, x1 + 1 to y1 + 1).map { (x, y) -> viewToFrame(x.toFloat() / width, y.toFloat() / height, turn) }
    return FixArea(
        (corners.minOf { it.first } * w - 1).toInt().coerceIn(0, w), (corners.minOf { it.second } * h - 1).toInt().coerceIn(0, h),
        (corners.maxOf { it.first } * w + 1).toInt().coerceIn(-1, w - 1), (corners.maxOf { it.second } * h + 1).toInt().coerceIn(-1, h - 1),
    )
}

internal fun held(v: ByteArray, w: Int, h: Int, x: Float, y: Float): Int {
    val fx = (x - 0.5f).coerceIn(0f, w - 1f)
    val fy = (y - 0.5f).coerceIn(0f, h - 1f)
    val x0 = fx.toInt()
    val y0 = fy.toInt()
    val x1 = min(x0 + 1, w - 1)
    val y1 = min(y0 + 1, h - 1)
    val u = fx - x0
    val t = fy - y0
    fun at(px: Int, py: Int) = v[py * w + px].toInt() and 255
    return ((at(x0, y0) * (1 - u) + at(x1, y0) * u) * (1 - t) + (at(x0, y1) * (1 - u) + at(x1, y1) * u) * t + 0.5f).toInt()
}

internal fun LumaFrame.turned(turn: Int): LumaFrame =
    if (turn % 360 == 0) this else if (turn % 180 == 0) LumaFrame(width, height, pixels.turned(width, height, turn)) else LumaFrame(height, width, pixels.turned(width, height, turn))

internal fun Yuv.upright(outWidth: Int, outHeight: Int, turn: Int, standard: Int, fullRange: Boolean, window: FixArea = FixArea(0, 0, outWidth - 1, outHeight - 1)): IntArray {
    val kr = if (standard == 1) 0.2126f else if (standard == 6) 0.2627f else 0.299f
    val kb = if (standard == 1) 0.0722f else if (standard == 6) 0.0593f else 0.114f
    val kg = 1 - kr - kb
    val ys = if (fullRange) 1f else 255f / 219
    val cs = if (fullRange) 1f else 255f / 224
    val yo = if (fullRange) 0f else 16f
    val out = IntArray(window.w * window.h)
    val o = viewToFrame(0f, 0f, turn)
    val h = viewToFrame(1f, 0f, turn)
    val v = viewToFrame(0f, 1f, turn)
    val ax = (h.first - o.first) * width / outWidth
    val ay = (h.second - o.second) * height / outWidth
    val bx = (v.first - o.first) * width / outHeight
    val by = (v.second - o.second) * height / outHeight
    val dx = (abs(ax) + abs(bx)) / 4
    val dy = (abs(ay) + abs(by)) / 4
    var at = 0
    for (j in window.y0..window.y1) for (i in window.x0..window.x1) {
        val sx = o.first * width + ax * (i + 0.5f) + bx * (j + 0.5f)
        val sy = o.second * height + ay * (i + 0.5f) + by * (j + 0.5f)
        val x0 = (sx - dx).toInt().coerceIn(0, width - 1) + left
        val x1 = (sx + dx).toInt().coerceIn(0, width - 1) + left
        val y0 = ((sy - dy).toInt().coerceIn(0, height - 1) + top) * yRow
        val y1 = ((sy + dy).toInt().coerceIn(0, height - 1) + top) * yRow
        val sum = (y.get(y0 + x0 * yPixel).toInt() and 255) + (y.get(y0 + x1 * yPixel).toInt() and 255) + (y.get(y1 + x0 * yPixel).toInt() and 255) + (y.get(y1 + x1 * yPixel).toInt() and 255)
        val c = (sy.toInt().coerceIn(0, height - 1) + top) / 2 * uvRow + (sx.toInt().coerceIn(0, width - 1) + left) / 2 * uvPixel
        val light = (sum / 4f - yo) * ys
        val cb = ((this.u.get(c).toInt() and 255) - 128) * cs
        val cr = ((this.v.get(c).toInt() and 255) - 128) * cs
        val r = (light + 2 * (1 - kr) * cr + 0.5f).toInt().coerceIn(0, 255)
        val b = (light + 2 * (1 - kb) * cb + 0.5f).toInt().coerceIn(0, 255)
        val g = (light - (2 * kr * (1 - kr) * cr + 2 * kb * (1 - kb) * cb) / kg + 0.5f).toInt().coerceIn(0, 255)
        out[at++] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
    return out
}
