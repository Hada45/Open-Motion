package app.absentmotion.export

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import app.absentmotion.R
import app.absentmotion.media.MediaEngine
import app.absentmotion.i18n.UiText
import app.absentmotion.i18n.txt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

class FrameLooks(val middleUs: Long, val first: FloatArray, val middle: FloatArray, val more: List<Pair<Long, FloatArray>> = emptyList())

data class Expectation(val video: Boolean, val audio: Boolean, val durationUs: Long, val frameUs: Long, val looks: FrameLooks? = null)

data class ProbedTrack(val mime: String, val durationUs: Long)

data class Verification(
    val problems: List<UiText>,
    val durationUs: Long,
    val firstFrame: Boolean?,
    val lastFrame: Boolean?,
    val ms: Long,
    val middleFrame: Boolean? = null,
    val firstLooks: Boolean? = null,
    val unchecked: Boolean = false,
) {
    val ok: Boolean get() = problems.isEmpty()
}

internal const val AudioOverhangUs = 100_000L

internal const val LookCells = 8

internal fun lookSize(width: Int, height: Int): Pair<Int, Int> {
    val scale = minOf(1f, 1080f / maxOf(width, height, 1))
    return maxOf(1, (width * scale).toInt()) to maxOf(1, (height * scale).toInt())
}
internal const val LookSide = 32

internal fun lookDistance(a: FloatArray, b: FloatArray): Float = a.indices.sumOf { abs(a[it] - b[it]).toDouble() }.toFloat() / a.size.coerceAtLeast(1)

internal fun flatLook(look: FloatArray): Boolean = (look.maxOrNull() ?: 0f) - (look.minOrNull() ?: 0f) <= 0.02f

internal fun lostPicture(drawn: FloatArray, seen: FloatArray): Boolean = flatLook(seen) && (drawn.maxOrNull() ?: 0f) - (drawn.minOrNull() ?: 0f) >= 0.06f

internal fun firstLooksRight(drawn: FrameLooks, decodedFirst: FloatArray): Boolean = lookDistance(drawn.first, decodedFirst) <= 0.2f && !lostPicture(drawn.first, decodedFirst)

internal fun middleLooksRight(drawn: FrameLooks, decodedFirst: FloatArray, decodedMiddle: FloatArray): Boolean {
    if (lookDistance(drawn.middle, decodedMiddle) > 0.2f) return false
    if (flatLook(decodedFirst) && lostPicture(drawn.middle, decodedMiddle)) return false
    return !(lookDistance(decodedFirst, decodedMiddle) < 0.01f && lookDistance(drawn.first, drawn.middle) > 0.06f)
}

internal fun flatPixels(rgba: ByteArray, width: Int, height: Int): Boolean {
    var low = 255
    var high = 0
    for (j in 0 until 32) for (i in 0 until 32) {
        val at = ((height * (2 * j + 1) / 64) * width + width * (2 * i + 1) / 64) * 4
        val green = rgba[at + 1].toInt() and 255
        low = minOf(low, green)
        high = maxOf(high, green)
        if (high - low > 5) return false
    }
    return true
}

internal fun lookFrames(frames: Int, fps: Int): Set<Int> = setOf(fps / 2, fps * 3 / 2, frames / 4, frames * 3 / 4).filterTo(LinkedHashSet()) { it in 1 until frames && it != frames / 2 }

internal fun rgbaLook(rgba: ByteArray, width: Int, height: Int, premultiplied: Boolean = false): FloatArray {
    val sums = FloatArray(LookCells * LookCells)
    val counts = IntArray(LookCells * LookCells)
    for (y in 0 until height) for (x in 0 until width) {
        val i = (y * width + x) * 4
        val a = if (premultiplied) 1f else (rgba[i + 3].toInt() and 255) / 255f
        val luma = (0.2126f * (rgba[i].toInt() and 255) + 0.7152f * (rgba[i + 1].toInt() and 255) + 0.0722f * (rgba[i + 2].toInt() and 255)) / 255f * a
        val cell = y * LookCells / height * LookCells + x * LookCells / width
        sums[cell] += luma
        counts[cell]++
    }
    return FloatArray(sums.size) { sums[it] / counts[it].coerceAtLeast(1) }
}

private fun imageLook(image: java.awt.image.BufferedImage): FloatArray {
    val argb = image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
    val rgba = ByteArray(argb.size * 4)
    for (i in argb.indices) {
        rgba[i * 4] = (argb[i] shr 16).toByte(); rgba[i * 4 + 1] = (argb[i] shr 8).toByte(); rgba[i * 4 + 2] = argb[i].toByte(); rgba[i * 4 + 3] = -1
    }
    return rgbaLook(rgba, image.width, image.height)
}

internal fun decodedLooks(file: File, looks: FrameLooks): Pair<Boolean?, Boolean?> {
    val first = runCatching { MediaEngine.current.still(file, 0, LookSide) }.getOrNull()?.let(::imageLook) ?: return null to null
    val middle = runCatching { MediaEngine.current.still(file, looks.middleUs / 1000, LookSide) }.getOrNull()?.let(::imageLook)
    val right = middle?.let { middleLooksRight(looks, first, it) }
    val lost = right != false && looks.more.any { (us, drawn) -> runCatching { MediaEngine.current.still(file, us / 1000, LookSide) }.getOrNull()?.let { lostPicture(drawn, imageLook(it)) } == true }
    return firstLooksRight(looks, first) to if (lost) false else right
}

internal fun judge(tracks: List<ProbedTrack>, expect: Expectation, firstFrame: Boolean?, lastFrame: Boolean?, middleFrame: Boolean? = null, firstLooks: Boolean? = null): List<UiText> {
    val problems = ArrayList<UiText>()
    val video = tracks.filter { it.mime.startsWith("video/") }
    val audio = tracks.filter { it.mime.startsWith("audio/") }
    if (tracks.isEmpty()) return listOf(txt(R.string.export_verify_empty))
    if (expect.video && video.isEmpty()) problems += txt(R.string.export_verify_no_video)
    if (expect.audio && audio.isEmpty()) problems += txt(R.string.export_verify_no_audio)
    val slack = expect.frameUs + 1_000
    fun lasts(durationUs: Long) = txt(R.string.export_verify_duration, "%.3f".format(java.util.Locale.ROOT, durationUs / 1e6), "%.3f".format(java.util.Locale.ROOT, expect.durationUs / 1e6))
    fun check(of: List<ProbedTrack>, below: Long, above: Long) {
        val duration = of.maxOfOrNull { it.durationUs }?.takeIf { it > 0 } ?: return
        val over = duration - expect.durationUs
        if (over < -below || over > above) problems += lasts(duration)
    }
    val longest = tracks.maxOf { it.durationUs }
    if (longest <= 0) problems += lasts(longest)
    else {
        if (expect.video) check(video, slack, slack + if (expect.audio) AudioOverhangUs else 0)
        if (expect.audio) check(audio, if (expect.video) slack + AudioOverhangUs else slack, slack + AudioOverhangUs)
    }
    if (expect.video && video.isNotEmpty()) {
        if (firstFrame == false) problems += txt(R.string.export_verify_first_frame)
        else if (firstLooks == false) problems += txt(R.string.export_verify_first_look)
        if (middleFrame == false) problems += txt(R.string.export_verify_middle_frame)
        if (lastFrame == false) problems += txt(R.string.export_verify_last_frame)
    }
    return problems
}

private fun seconds(text: String?): Long? = text?.trim()?.toDoubleOrNull()?.let { (it * 1e6).toLong() }

private fun clock(text: String?): Long? = text?.split(':')?.takeIf { it.size == 3 }?.let { (h, m, s) ->
    val sec = s.toDoubleOrNull() ?: return null
    ((h.toLongOrNull() ?: return null) * 3600 + (m.toLongOrNull() ?: return null) * 60) * 1_000_000 + (sec * 1e6).toLong()
}

private fun times(file: File, entry: String, from: String): List<Long> = MediaEngine.current.frameTimes(file, entry == "frame", from)

suspend fun verifyExport(context: Context, uri: Uri, expect: Expectation): Verification = withContext(Dispatchers.IO) {
    val start = SystemClock.elapsedRealtime()
    try {
        val file = uri.toFile() ?: throw java.io.FileNotFoundException(uri.toString())
        val json = JSONObject(MediaEngine.current.probe(file, "stream=codec_type,codec_name,duration:stream_tags=DURATION:format=duration"))
        val whole = seconds(json.optJSONObject("format")?.optString("duration")) ?: 0L
        val streams = json.optJSONArray("streams")
        val tracks = (0 until (streams?.length() ?: 0)).map { streams!!.getJSONObject(it) }.filter { it.optString("codec_type") in setOf("video", "audio") }.map { s ->
            ProbedTrack(s.optString("codec_type") + "/" + s.optString("codec_name"),
                seconds(s.optString("duration")) ?: clock(s.optJSONObject("tags")?.optString("DURATION")) ?: whole)
        }
        val video = tracks.any { it.mime.startsWith("video/") }
        val first = if (!video) null else times(file, "frame", "%+#1").isNotEmpty()
        val last = if (!video) null else {
            val from = "${maxOf(0.0, whole / 1e6 - 2.0)}%"
            val packets = times(file, "packet", from).maxOrNull()
            val frames = times(file, "frame", from).maxOrNull()
            if (packets == null) null else frames != null && packets - frames <= 1_000
        }
        val (firstLooks, middle) = expect.looks?.takeIf { video && first == true }?.let { decodedLooks(file, it) } ?: (null to null)
        Verification(judge(tracks, expect, first, last, middle, firstLooks), tracks.maxOfOrNull { it.durationUs } ?: 0, first, last, SystemClock.elapsedRealtime() - start,
            middle, firstLooks, unchecked = expect.video && video && first == null)
    } catch (e: Exception) {
        Verification(listOf(txt(R.string.export_verify_unreadable, e.message ?: e.javaClass.simpleName)), 0, null, null, SystemClock.elapsedRealtime() - start)
    }
}

internal fun expectationFor(kind: ExportKind, scene: app.absentmotion.model.Scene, s: ExportSettings, hasAudio: Boolean, looks: FrameLooks? = null): Expectation? = when (kind) {
    ExportKind.Video -> Expectation(true, hasAudio, frameCount(scene, s.fps) * 1_000_000L / s.fps, 1_000_000L / s.fps, looks)
    ExportKind.Audio -> Expectation(false, true, scene.exportMs * 1000L, 30_000)
    else -> null
}

data class PictureExpectation(val width: Int, val height: Int, val frames: Int = 1, val durationUs: Long = 0, val frameUs: Long = 0) {
    val animated: Boolean get() = durationUs > 0
}

internal fun pictureExpectationFor(kind: ExportKind, scene: app.absentmotion.model.Scene, s: ExportSettings): PictureExpectation? = when (kind) {
    ExportKind.Gif -> {
        val (width, height) = exportSize(scene, s.shortSide, even = false)
        val frames = frameCount(scene, s.fps)
        PictureExpectation(width, height, gifFrameCount(frames, s.fps), frames * 1_000_000L / s.fps, maxOf(20_000L, 1_000_000L / s.fps))
    }
    ExportKind.Frame, ExportKind.FrameAs -> PictureExpectation(scene.width, scene.height)
    else -> null
}

suspend fun verifyPicture(context: Context, uri: Uri, expect: PictureExpectation): Verification = withContext(Dispatchers.IO) {
    val start = SystemClock.elapsedRealtime()
    try {
        val file = uri.toFile()?.takeIf { it.isFile } ?: throw java.io.FileNotFoundException(uri.toString())
        val found = probePicture(file)
        val problems = ArrayList<UiText>()
        var durationUs = 0L
        if (found == null) problems += txt(R.string.export_verify_picture)
        else {
            if (found.width != expect.width || found.height != expect.height) problems += txt(R.string.export_verify_size, "${found.width}x${found.height}", "${expect.width}x${expect.height}")
            if (expect.animated) {
                durationUs = found.durationsMs.sumOf { it.toLong() } * 1000
                if (!found.complete) problems += txt(R.string.export_verify_picture)
                if (found.durationsMs.size != expect.frames) problems += txt(R.string.export_verify_frames, found.durationsMs.size.toString(), expect.frames.toString())
                if (abs(durationUs - expect.durationUs) > expect.frameUs + 10_000) {
                    problems += txt(R.string.export_verify_duration, "%.3f".format(java.util.Locale.ROOT, durationUs / 1e6), "%.3f".format(java.util.Locale.ROOT, expect.durationUs / 1e6))
                }
            }
        }
        Verification(problems, durationUs, found != null, null, SystemClock.elapsedRealtime() - start)
    } catch (e: Exception) {
        Verification(listOf(txt(R.string.export_verify_unreadable, e.message ?: e.javaClass.simpleName)), 0, null, null, SystemClock.elapsedRealtime() - start)
    } catch (e: OutOfMemoryError) {
        Verification(emptyList(), 0, null, null, SystemClock.elapsedRealtime() - start, unchecked = true)
    }
}
