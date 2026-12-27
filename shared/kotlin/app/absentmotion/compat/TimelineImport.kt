package app.absentmotion.compat

import app.absentmotion.R
import app.absentmotion.i18n.UiText
import app.absentmotion.i18n.txt
import app.absentmotion.library.onNetwork
import app.absentmotion.model.Layer
import app.absentmotion.model.XmlNode
import app.absentmotion.model.withContent
import java.io.File
import java.net.URLDecoder
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

interface PartLabel {
    val label: Int
    val imported: Boolean
}

fun partSections(counts: Map<out PartLabel, Int>): List<Pair<UiText, List<UiText>>> {
    val parts = counts.filterValues { it > 0 }.entries
    return listOf(true, false).map { kept ->
        txt(if (kept) R.string.import_report_imported else R.string.import_report_skipped) to
            parts.filter { it.key.imported == kept }.map { txt(it.key.label, it.value.toString()) }
    }.filter { it.second.isNotEmpty() }
}

fun jsonDepthOk(text: String, limit: Int = 200): Boolean {
    var depth = 0
    var quoted = false
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (quoted) {
            if (c == '\\') i++ else if (c == '"') quoted = false
        } else if (c == '"') quoted = true
        else if (c == '[' || c == '{') { if (++depth > limit) return false }
        else if (c == ']' || c == '}') depth--
        i++
    }
    return true
}

enum class TimelinePart(override val label: Int, override val imported: Boolean) : PartLabel {
    Video(R.string.tl_part_video, true),
    Audio(R.string.tl_part_audio, true),
    Titles(R.string.tl_part_titles, true),
    Dissolves(R.string.tl_part_dissolves, true),
    Speeds(R.string.tl_part_speeds, true),
    Markers(R.string.tl_part_markers, true),
    Effects(R.string.tl_part_effects, false),
    Compound(R.string.tl_part_compound, false),
    Generators(R.string.tl_part_generators, false),
    Ramps(R.string.tl_part_ramps, false),
    Transitions(R.string.tl_part_transitions, false),
    OverLimit(R.string.tl_part_limit, false),
}

class TimelineError(val text: UiText) : Exception(text.toString())

class TimelineResult(val root: XmlNode, val counts: Map<TimelinePart, Int>)

enum class TimelineKind { Fcpxml, Edl, Otio, Resolve }

fun timelineKind(head: ByteArray, name: String?): TimelineKind? {
    when (name?.substringAfterLast('.', "")?.lowercase()) {
        "fcpxml" -> return TimelineKind.Fcpxml
        "edl" -> return TimelineKind.Edl
        "otio" -> return TimelineKind.Otio
        "drp", "drt" -> return TimelineKind.Resolve
    }
    val text = head.toString(Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
    return when {
        text.startsWith("<") && "<fcpxml" in text -> TimelineKind.Fcpxml
        text.startsWith("{") && "\"OTIO_SCHEMA\"" in text -> TimelineKind.Otio
        text.startsWith("TITLE:") || text.startsWith("FCM:") -> TimelineKind.Edl
        else -> null
    }
}

private const val MaxClips = 5000
private const val Video = 0
private const val Sound = 1
private const val Title = 2
private const val Still = 3

internal class TClip(
    val kind: Int,
    val row: Int,
    val name: String,
    val file: String?,
    var start: Double,
    var end: Double,
    var srcIn: Double,
    val speed: Double = 1.0,
    val text: String = "",
    val color: Int = -1,
    val size: Float = 0f,
) {
    val keys = ArrayList<Pair<Double, Float>>()
}

internal class Timeline(var width: Int = 1920, var height: Int = 1080, var fps: Double = 30.0) {
    val clips = ArrayList<TClip>()
    val marks = ArrayList<Double>()
    val counts = LinkedHashMap<TimelinePart, Int>()

    fun count(part: TimelinePart, n: Int = 1) { counts[part] = (counts[part] ?: 0) + n }

    fun add(clip: TClip): TClip? {
        if (clip.end <= clip.start) return null
        if (clips.size >= MaxClips) { count(TimelinePart.OverLimit); return null }
        clips += clip
        count(when (clip.kind) { Sound -> TimelinePart.Audio; Title -> TimelinePart.Titles; else -> TimelinePart.Video })
        if (abs(clip.speed - 1.0) > 0.001) count(TimelinePart.Speeds)
        return clip
    }

    fun dissolve(prev: TClip?, next: TClip?, start: Double, dur: Double) {
        if (dur <= 0 || prev == null && next == null) return
        val stop = start + dur
        prev?.let {
            it.end = max(it.end, stop)
            it.keys += start to 1f
            it.keys += stop to 0f
        }
        next?.let {
            val shift = max(0.0, min(it.start - start, if (it.kind == Title) it.start - start else it.srcIn / it.speed))
            it.start -= shift
            it.srcIn = max(0.0, it.srcIn - shift * it.speed)
            it.keys += it.start to 0f
            it.keys += stop to 1f
        }
        count(TimelinePart.Dissolves)
    }

    fun fps(): Int = fps.roundToInt().coerceIn(1, 240)
}

private fun extType(name: String): String? = when (name.substringAfterLast('.', "").lowercase()) {
    "mp4", "m4v", "mov", "mkv", "webm", "avi", "mxf", "mts", "m2ts", "wmv", "mpg", "mpeg", "3gp" -> "video/" + name.substringAfterLast('.').lowercase()
    "wav", "mp3", "aac", "m4a", "flac", "ogg", "aif", "aiff", "wma", "opus" -> "audio/" + name.substringAfterLast('.').lowercase()
    "png", "jpg", "jpeg", "webp", "gif", "bmp", "tif", "tiff", "heic" -> "image/" + name.substringAfterLast('.').lowercase()
    else -> null
}

private fun mediaUri(file: String): String {
    val local = File(file)
    return if (!onNetwork(local) && local.isAbsolute && local.isFile) local.toURI().toString() else "file:///" + file.replace('\\', '/').trimStart('/')
}

internal fun timelineScene(title: String, tl: Timeline): XmlNode {
    val fps = tl.fps()
    fun frame(ms: Double) = (ms * fps / 1000.0).roundToInt()
    fun startMs(f: Int) = floor(f * 1000.0 / fps).toInt()
    val media = LinkedHashMap<String, XmlNode>()
    val width = tl.width
    val height = tl.height
    val ordered = tl.clips.sortedWith(compareBy({ if (it.kind == Sound) 0 else 1 }, { it.row }, { it.start }))
    var last = 0
    val layers = ArrayList<XmlNode>()
    for (c in ordered) {
        val f0 = frame(c.start).coerceAtLeast(0)
        val f1 = frame(c.end).coerceAtLeast(f0 + 1)
        val start = startMs(f0)
        val end = startMs(f1) - 1
        last = max(last, end + 1)
        val span = (end - start).coerceAtLeast(1).toDouble()
        val attrs = linkedMapOf("id" to "${Layer.newId()}", "label" to c.name, "startTime" to "$start", "endTime" to "$end")
        val sourceMs = ((c.end - c.start) * c.speed).roundToInt()
        val inMs = c.srcIn.roundToInt().coerceAtLeast(0)
        var uri: String? = null
        if (c.kind != Title && c.file != null) {
            val u = mediaUri(c.file)
            uri = u
            media.getOrPut(u) {
                val leaf = c.file.substringAfterLast('/').substringAfterLast('\\')
                val fields = linkedMapOf("uri" to u, "filename" to leaf, "title" to leaf)
                extType(leaf)?.let { fields["type"] = it }
                XmlNode("media", fields)
            }
        }
        val opacity = c.keys.sortedBy { it.first }.takeIf { it.isNotEmpty() }?.let { keys ->
            XmlNode("opacity", children = keys.map { (t, v) ->
                XmlNode("kf", linkedMapOf("t" to "%.6f".format(java.util.Locale.US, ((t - start) / span).coerceIn(0.0, 1.0)), "v" to "%.6f".format(java.util.Locale.US, v)))
            })
        }
        val transform = XmlNode("transform", children = listOfNotNull(XmlNode("location", mapOf("value" to "${width / 2f},${height / 2f},0.0")), opacity))
        layers += when (c.kind) {
            Sound -> {
                attrs["src"] = uri ?: ""
                if (inMs > 0) attrs["inTime"] = "$inMs"
                attrs["outTime"] = "${inMs + sourceMs}"
                if (abs(c.speed - 1.0) > 0.001) attrs["speed"] = "${c.speed}"
                attrs["mediaFillMode"] = "fill"
                XmlNode("audio", attrs)
            }
            Title -> {
                attrs["fillType"] = "color"
                attrs["mediaFillMode"] = "fill"
                attrs["size"] = "%.6f".format(java.util.Locale.US, if (c.size > 0f) c.size else height / 12f)
                attrs["font"] = "googlefonts?name=Roboto&weight=400"
                attrs["wrapWidth"] = "${(width * 0.8f).roundToInt()}"
                attrs["align"] = "center"
                attrs["textMetrics"] = "pixel"
                val base = Layer(XmlNode("text", attrs)).withFill("color", if (c.color != -1) c.color else 0xFFFFFFFF.toInt()).withContent(c.text).node
                base.copy(children = listOf(transform) + base.children.filter { it.name != "transform" })
            }
            else -> {
                attrs["fillType"] = "media"
                if (c.kind == Still) attrs["fillImage"] = uri ?: "" else {
                    attrs["fillVideo"] = uri ?: ""
                    if (inMs > 0) attrs["inTime"] = "$inMs"
                    attrs["outTime"] = "${inMs + sourceMs}"
                    if (abs(c.speed - 1.0) > 0.001) attrs["speed"] = "${c.speed}"
                }
                attrs["mediaFillMode"] = "fit"
                attrs["s"] = ".rect"
                XmlNode("shape", attrs, listOf(transform, XmlNode("property", linkedMapOf("name" to "size", "type" to "vec2", "value" to "${width / 2f},${height / 2f}"))))
            }
        }
    }
    val marks = tl.marks.map { frame(it).coerceAtLeast(0) }.distinct().sorted().map { XmlNode("bookmark", mapOf("t" to "${startMs(it)}")) }
    return XmlNode(
        "scene",
        linkedMapOf(
            "title" to title, "width" to "$width", "height" to "$height", "exportWidth" to "$width", "exportHeight" to "$height",
            "fps" to "$fps", "bgcolor" to "#ff000000", "totalTime" to "${max(last - 1, 0)}",
        ),
        media.values.toList() + marks + layers,
    )
}

fun readTimeline(kind: TimelineKind, bytes: ByteArray, title: String): TimelineResult {
    val text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
    val tl = try {
        when (kind) {
            TimelineKind.Fcpxml -> readFcpxml(text)
            TimelineKind.Edl -> readEdl(text)
            TimelineKind.Otio -> readOtio(text)
            TimelineKind.Resolve -> throw TimelineError(txt(R.string.tl_err_resolve))
        }
    } catch (e: TimelineError) {
        throw e
    } catch (e: StackOverflowError) {
        throw TimelineError(txt(R.string.tl_err_damaged))
    } catch (e: Exception) {
        throw TimelineError(txt(R.string.tl_err_damaged))
    }
    if (tl.clips.isEmpty()) throw TimelineError(txt(R.string.tl_err_empty))
    return TimelineResult(timelineScene(title, tl), tl.counts)
}

private fun rational(text: String?): Double? {
    val t = text?.trim()?.removeSuffix("s")?.takeIf { it.isNotEmpty() } ?: return null
    val slash = t.indexOf('/')
    val v = if (slash < 0) t.toDoubleOrNull() else {
        val n = t.substring(0, slash).toDoubleOrNull()
        val d = t.substring(slash + 1).toDoubleOrNull()
        if (n == null || d == null || d == 0.0) null else n / d
    }
    return v?.takeIf { it.isFinite() }?.times(1000.0)
}

private fun XmlNode.kids(name: String) = children.filter { it.name == name }

private class Asset(val name: String, val src: String?, val start: Double, val duration: Double, val video: Boolean, val audio: Boolean)

private fun pathOf(src: String?): String? {
    val s = src?.takeIf { it.isNotBlank() } ?: return null
    val raw = if (s.startsWith("file:", ignoreCase = true)) s.removePrefix("file://").removePrefix("localhost") else s
    val decoded = runCatching { URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8") }.getOrDefault(raw)
    return if (Regex("^/[A-Za-z]:/").containsMatchIn(decoded)) decoded.substring(1) else decoded
}

private fun readFcpxml(text: String): Timeline {
    val root = XmlNode.parse(text, XmlNode.IMPORT_NODES)
    if (root.name != "fcpxml") throw TimelineError(txt(R.string.tl_err_damaged))
    val resources = root.child("resources")
    val formats = resources?.kids("format")?.associateBy { it["id"] }.orEmpty()
    val assets = HashMap<String?, Asset>()
    for (a in resources?.kids("asset").orEmpty()) {
        val src = a["src"] ?: a.child("media-rep")?.get("src")
        assets[a["id"]] = Asset(
            a["name"].orEmpty(), pathOf(src), rational(a["start"]) ?: 0.0, rational(a["duration"]) ?: 0.0,
            a["hasVideo"] != "0" && (a["hasVideo"] == "1" || a["hasAudio"] != "1"), a["hasAudio"] == "1",
        )
    }
    val sequence = findSequence(root) ?: throw TimelineError(txt(R.string.tl_err_empty))
    val tl = Timeline()
    val format = formats[sequence["format"]]
    format?.get("width")?.toIntOrNull()?.takeIf { it in 16..16384 }?.let { tl.width = it }
    format?.get("height")?.toIntOrNull()?.takeIf { it in 16..16384 }?.let { tl.height = it }
    rational(format?.get("frameDuration"))?.takeIf { it > 0 }?.let { tl.fps = 1000.0 / it }
    val origin = rational(sequence["tcStart"]) ?: 0.0
    val spine = sequence.child("spine") ?: throw TimelineError(txt(R.string.tl_err_empty))
    var budget = 100_000
    fun walk(parent: XmlNode, map: (Double) -> Double, parentRow: Int, connectedOnly: Boolean) {
        var previous: TClip? = null
        var pending: DoubleArray? = null
        for (c in parent.children) {
            if (--budget < 0) throw TimelineError(txt(R.string.tl_err_too_big))
            when (c.name) {
                "marker", "chapter-marker" -> {
                    rational(c["start"])?.let { tl.marks += map(it) }
                    tl.count(TimelinePart.Markers)
                    continue
                }
                "transition" -> {
                    val at = rational(c["offset"])?.let(map)
                    val dur = rational(c["duration"]) ?: 0.0
                    if (at != null && c["name"]?.contains("Dissolve", true) != false) pending = doubleArrayOf(at, dur) else tl.count(TimelinePart.Transitions)
                    continue
                }
            }
            if (c.name.startsWith("filter-") || c.name.startsWith("adjust-")) { tl.count(TimelinePart.Effects); continue }
            if (c.name !in setOf("asset-clip", "clip", "video", "audio", "title", "gap", "ref-clip", "mc-clip", "sync-clip", "audition")) continue
            if (connectedOnly && c.name != "gap" && c["lane"] == null) continue
            val offset = rational(c["offset"]) ?: continue
            val dur = rational(c["duration"]) ?: continue
            val at = map(offset)
            val start = rational(c["start"]) ?: 0.0
            val lane = c["lane"]?.toIntOrNull() ?: 0
            val row = if (lane == 0) parentRow else parentRow + lane
            val map2 = c.child("timeMap")
            val pts = map2?.kids("timept")?.mapNotNull { p -> rational(p["time"])?.let { t -> rational(p["value"])?.let { v -> t to v } } }.orEmpty()
            var clipSpeed = 1.0
            if (pts.size >= 2) {
                val span = pts.last().first - pts.first().first
                if (span > 0) clipSpeed = ((pts.last().second - pts.first().second) / span).takeIf { it > 0.01 } ?: 1.0
                if (pts.size > 2 && pts.zipWithNext().any { (a, b) -> abs((b.second - a.second) / (b.first - a.first).coerceAtLeast(1e-9) - clipSpeed) > 0.05 * clipSpeed }) tl.count(TimelinePart.Ramps)
            }
            val inner = { t: Double -> at + (t - start) / clipSpeed }
            val clip: TClip? = when (c.name) {
                "asset-clip", "clip", "video", "audio" -> {
                    val ref = c["ref"] ?: c.children.firstOrNull { it["ref"] != null }?.get("ref")
                    val asset = assets[ref]
                    val label = c["name"] ?: asset?.name.orEmpty()
                    when {
                        asset == null -> { tl.count(TimelinePart.Generators); null }
                        asset.src == null -> { tl.count(TimelinePart.Generators); null }
                        else -> {
                            val still = asset.duration <= 0.0 || extType(asset.src.substringAfterLast('/'))?.startsWith("image") == true
                            val kind = if (still) Still else if (c.name == "audio" || !asset.video && asset.audio) Sound else Video
                            val k = if (c.name == "clip") c.children.firstOrNull { it.name == "video" || it.name == "audio" } else c
                            val clipStart = rational(k?.get("start")) ?: start
                            tl.add(TClip(kind, if (kind == Sound) -1 - abs(lane) else row, label, asset.src, at, at + dur, if (still) 0.0 else clipStart - asset.start, clipSpeed))
                        }
                    }
                }
                "title" -> {
                    val lines = c.kids("text").map { t -> t.kids("text-style").joinToString("") { it.text } }.filter { it.isNotEmpty() }
                    val style = c.kids("text-style-def").firstOrNull()?.child("text-style")
                    val color = style?.get("fontColor")?.split(' ')?.mapNotNull { it.toFloatOrNull() }?.takeIf { it.size >= 3 }?.let { v ->
                        val a = (v.getOrElse(3) { 1f } * 255).roundToInt().coerceIn(0, 255)
                        (a shl 24) or ((v[0] * 255).roundToInt().coerceIn(0, 255) shl 16) or ((v[1] * 255).roundToInt().coerceIn(0, 255) shl 8) or (v[2] * 255).roundToInt().coerceIn(0, 255)
                    } ?: -1
                    tl.add(TClip(Title, row, c["name"].orEmpty(), null, at, at + dur, 0.0, 1.0, lines.joinToString("\n"), color, style?.get("fontSize")?.toFloatOrNull() ?: 0f))
                }
                "ref-clip", "mc-clip" -> { tl.count(TimelinePart.Compound); null }
                else -> null
            }
            pending?.let { p ->
                if (clip != null) {
                    tl.dissolve(previous, clip, p[0], p[1])
                    pending = null
                }
            }
            if (clip != null && c.name != "title") previous = clip
            if (c.name == "gap" || c.children.any { it.name in setOf("asset-clip", "clip", "video", "audio", "title", "marker", "gap", "sync-clip") }) walk(c, inner, row, c.name == "clip")
        }
    }
    walk(spine, { t -> t - origin }, 0, false)
    return tl
}

private fun findSequence(node: XmlNode): XmlNode? {
    if (node.name == "sequence" && node.child("spine") != null) return node
    for (c in node.children) if (c.name != "resources") findSequence(c)?.let { return it }
    return null
}

private val EdlLine = Regex("""^(\d{3,6})\s+(\S+)\s+(\S+)\s+(\S+)\s+(?:(\d+)\s+)?(\d\d[:;]\d\d[:;]\d\d[:;]\d\d)\s+(\d\d[:;]\d\d[:;]\d\d[:;]\d\d)\s+(\d\d[:;]\d\d[:;]\d\d[:;]\d\d)\s+(\d\d[:;]\d\d[:;]\d\d[:;]\d\d)""")

private fun readEdl(text: String): Timeline {
    class Ev(val reel: String, val track: String, val trans: String, val dur: Int?, val src: List<IntArray>, val rec: List<IntArray>, var name: String? = null, var file: String? = null)
    fun tc(s: String): IntArray = s.split(':', ';').map { it.toInt() }.toIntArray()
    val events = ArrayList<Ev>()
    val marks = ArrayList<IntArray>()
    var drop = false
    var maxFrame = 0
    for (raw in text.lineSequence()) {
        val line = raw.trim()
        if (line.length > 4000) continue
        if (line.startsWith("FCM:", true)) drop = line.contains("DROP", true) && !line.contains("NON", true)
        else if (line.startsWith("*")) {
            val body = line.removePrefix("*").trim()
            val e = events.lastOrNull()
            when {
                body.startsWith("FROM CLIP NAME:", true) -> e?.name = body.substringAfter(':').trim()
                body.startsWith("SOURCE FILE:", true) -> e?.file = body.substringAfter(':').trim()
                body.startsWith("LOC:", true) -> Regex("""(\d\d[:;]\d\d[:;]\d\d[:;]\d\d)""").find(body)?.let { marks += tc(it.value) }
            }
        } else {
            val m = EdlLine.find(line) ?: continue
            val g = m.groupValues
            val all = (6..9).map { tc(g[it]) }
            all.forEach { maxFrame = max(maxFrame, it[3]) }
            events += Ev(g[2], g[3], g[4], g[5].toIntOrNull(), all.subList(0, 2), all.subList(2, 4))
        }
    }
    if (events.size > 20_000) throw TimelineError(txt(R.string.tl_err_too_big))
    val tl = Timeline()
    val rate = when { drop -> 30.0; maxFrame >= 30 -> if (maxFrame >= 50) 60.0 else 50.0; maxFrame >= 25 -> 30.0; maxFrame == 24 -> 25.0; else -> 24.0 }
    tl.fps = rate
    val nominal = rate.roundToInt().toDouble()
    fun ms(t: IntArray): Double = ((t[0] * 3600.0 + t[1] * 60.0 + t[2]) * nominal + t[3]) * 1000.0 / rate
    val base = events.minOfOrNull { floor(ms(it.rec[0]) / 3_600_000.0) * 3_600_000.0 } ?: 0.0
    val busy = HashMap<String, ArrayList<DoubleArray>>()
    var previous: TClip? = null
    for (e in events) {
        val from = ms(e.rec[0]) - base
        val to = ms(e.rec[1]) - base
        if (to <= from) continue
        val audio = e.track.startsWith("A", true) || e.track.equals("B", true)
        val video = e.track.startsWith("V", true) || e.track.equals("B", true) || e.track.contains("/V", true)
        if (!audio && !video || e.reel.equals("BL", true)) { if (e.reel.equals("BL", true)) tl.count(TimelinePart.Generators); continue }
        val file = e.file ?: e.name ?: e.reel
        val srcIn = ms(e.src[0])
        val srcDur = ms(e.src[1]) - srcIn
        val speed = if (srcDur > 0 && abs(srcDur - (to - from)) > 1000.0 / rate * 1.5) srcDur / (to - from) else 1.0
        val kindKey = if (video) "v" else "a"
        val rows = busy.getOrPut(kindKey) { ArrayList() }
        var row = rows.indexOfFirst { r -> r[0] <= from + 0.5 }
        if (row < 0) { rows += doubleArrayOf(to); row = rows.size - 1 } else rows[row][0] = to
        val kind = if (!video) Sound else if (extType(file)?.startsWith("image") == true) Still else Video
        val clip = tl.add(TClip(kind, if (video) row else -1 - row, e.name ?: e.reel, file, from, to, max(0.0, srcIn), speed))
        if (e.trans.startsWith("D") && video) {
            val dur = (e.dur ?: 0) * 1000.0 / rate
            tl.dissolve(previous, clip, from, dur)
        } else if (e.trans.startsWith("W") || e.trans.startsWith("K")) tl.count(TimelinePart.Transitions)
        if (video && clip != null) previous = clip
    }
    for (m in marks) { tl.marks += ms(m) - base; tl.count(TimelinePart.Markers) }
    return tl
}

private fun JSONObject.time(name: String): Double? = optJSONObject(name)?.let { o ->
    val rate = o.optDouble("rate", 0.0)
    if (rate > 0 && o.has("value")) o.optDouble("value", 0.0) * 1000.0 / rate else null
}

private fun JSONObject.rate(name: String): Double? = optJSONObject(name)?.optDouble("rate", 0.0)?.takeIf { it > 0 }

private fun readOtio(text: String): Timeline {
    if (!jsonDepthOk(text)) throw TimelineError(txt(R.string.tl_err_damaged))
    val root = JSONObject(text)
    val tracks = (if (root.optString("OTIO_SCHEMA").startsWith("Timeline")) root.optJSONObject("tracks") else root) ?: throw TimelineError(txt(R.string.tl_err_damaged))
    val tl = Timeline()
    var haveRate = false
    var videoRow = 0
    var audioRow = 0
    var budget = 100_000
    fun track(t: JSONObject, video: Boolean, row: Int) {
        var cursor = 0.0
        var previous: TClip? = null
        var pending: DoubleArray? = null
        val kids = t.optJSONArray("children") ?: JSONArray()
        t.optJSONArray("markers")?.let { ms -> for (i in 0 until ms.length()) ms.optJSONObject(i)?.optJSONObject("marked_range")?.time("start_time")?.let { tl.marks += it; tl.count(TimelinePart.Markers) } }
        for (i in 0 until kids.length()) {
            if (--budget < 0) throw TimelineError(txt(R.string.tl_err_too_big))
            val c = kids.optJSONObject(i) ?: continue
            val schema = c.optString("OTIO_SCHEMA").substringBefore('.')
            val range = c.optJSONObject("source_range")
            when (schema) {
                "Gap" -> cursor += range?.time("duration") ?: 0.0
                "Transition" -> {
                    val inn = c.time("in_offset") ?: 0.0
                    val out = c.time("out_offset") ?: 0.0
                    if (c.optString("transition_type").let { it.contains("Dissolve", true) || it.isEmpty() || it == "Custom_Transition" }) pending = doubleArrayOf(cursor - inn, inn + out) else tl.count(TimelinePart.Transitions)
                }
                "Clip" -> {
                    val refs = c.optJSONObject("media_references")
                    val ref = refs?.optJSONObject(c.optString("active_media_reference_key", "DEFAULT_MEDIA")) ?: c.optJSONObject("media_reference")
                    val available = ref?.optJSONObject("available_range")
                    val dur = range?.time("duration") ?: available?.time("duration") ?: continue
                    if (!haveRate) { (range?.rate("duration") ?: available?.rate("duration"))?.let { tl.fps = it; haveRate = true } }
                    val offset = (range?.time("start_time") ?: 0.0) - (available?.time("start_time") ?: 0.0)
                    var speed = 1.0
                    val fx = c.optJSONArray("effects")
                    if (fx != null) for (k in 0 until fx.length()) {
                        val e = fx.optJSONObject(k) ?: continue
                        if (e.optString("OTIO_SCHEMA").startsWith("LinearTimeWarp")) speed = e.optDouble("time_scalar", 1.0).takeIf { it > 0.01 && it.isFinite() } ?: 1.0 else tl.count(TimelinePart.Effects)
                    }
                    val target = ref?.optString("target_url").orEmpty().ifEmpty { null }
                    val file = pathOf(target) ?: ref?.optString("name")?.takeIf { it.isNotEmpty() }
                    val len = dur / speed
                    val kind = if (!video || extType(file.orEmpty())?.startsWith("audio") == true) Sound else if (extType(file.orEmpty())?.startsWith("image") == true) Still else Video
                    val clip = if (file == null || ref?.optString("OTIO_SCHEMA")?.startsWith("Generator") == true) { tl.count(TimelinePart.Generators); null }
                    else tl.add(TClip(kind, if (video) row else -1 - row, c.optString("name").ifEmpty { file.substringAfterLast('/') }, file, cursor, cursor + len, max(0.0, offset), speed))
                    val markers = c.optJSONArray("markers")
                    if (markers != null) for (k in 0 until markers.length()) markers.optJSONObject(k)?.optJSONObject("marked_range")?.time("start_time")?.let { m ->
                        tl.marks += cursor + (m - (range?.time("start_time") ?: 0.0)) / speed
                        tl.count(TimelinePart.Markers)
                    }
                    pending?.let { p -> if (clip != null) { tl.dissolve(previous, clip, p[0], p[1]); pending = null } }
                    if (clip != null) previous = clip
                    cursor += len
                }
                "Track", "Stack", "Composition" -> tl.count(TimelinePart.Compound)
                else -> {}
            }
        }
    }
    val children = tracks.optJSONArray("children") ?: throw TimelineError(txt(R.string.tl_err_damaged))
    for (i in 0 until children.length()) {
        val t = children.optJSONObject(i) ?: continue
        if (!t.optString("OTIO_SCHEMA").startsWith("Track")) continue
        val audio = t.optString("kind").equals("Audio", true)
        track(t, !audio, if (audio) audioRow++ else videoRow++)
    }
    return tl
}
