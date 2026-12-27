package app.absentmotion.compat

import app.absentmotion.R
import app.absentmotion.i18n.UiText
import app.absentmotion.i18n.txt
import app.absentmotion.library.readUpTo
import app.absentmotion.model.Contour
import app.absentmotion.model.HoldEasing
import app.absentmotion.model.Knot
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Pt
import app.absentmotion.model.ShapeKey
import app.absentmotion.model.XmlNode
import app.absentmotion.model.formatColor
import app.absentmotion.model.withContent
import app.absentmotion.model.withContours
import app.absentmotion.model.withShapeKeys
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Base64
import java.util.Locale
import java.util.zip.ZipInputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import org.json.JSONArray
import org.json.JSONObject

enum class LottiePart(override val label: Int, override val imported: Boolean) : PartLabel {
    Layers(R.string.lt_part_layers, true),
    Precomps(R.string.lt_part_precomps, true),
    Images(R.string.lt_part_images, true),
    Texts(R.string.lt_part_texts, true),
    Markers(R.string.lt_part_markers, true),
    Expressions(R.string.lt_part_expressions, false),
    Effects(R.string.lt_part_effects, false),
    Masks(R.string.lt_part_masks, false),
    Mattes(R.string.lt_part_mattes, false),
    ShapeFeatures(R.string.lt_part_shape_features, false),
    Unsupported(R.string.lt_part_unsupported, false),
}

class LottieError(val text: UiText) : Exception(text.toString())

class LottieResult(
    val root: XmlNode,
    val media: List<MediaDeclaration>,
    val files: List<File>,
    val counts: Map<LottiePart, Int>,
    val width: Int,
    val height: Int,
)

fun isLottieHead(head: ByteArray, name: String?): Boolean {
    if (name?.endsWith(".lottie", ignoreCase = true) == true) return true
    val text = head.toString(Charsets.UTF_8).removePrefix("\uFEFF").trimStart()
    return text.startsWith("{") && "\"fr\"" in text && "\"ip\"" in text && "\"op\"" in text
}

private const val MaxLottieLayers = 5000
private const val MaxLottieDepth = 6
private const val MaxLottieVisits = 200_000
private const val MaxLottieImages = 128L shl 20

fun readLottieBytes(bytes: ByteArray, title: String, mediaDir: File): LottieResult {
    val images = HashMap<String, ByteArray>()
    var text: String? = null
    if (bytes.size > 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
        var total = 0L
        var count = 0
        val animations = LinkedHashMap<String, String>()
        try {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.isDirectory) continue
                    if (++count > 2000) throw LottieError(txt(R.string.lt_err_damaged))
                    val data = zip.readUpTo((MaxLottieImages - total + 1).coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                    total += data.size
                    if (total > MaxLottieImages) throw LottieError(txt(R.string.lt_err_too_big))
                    val name = entry.name.replace('\\', '/')
                    val leaf = name.substringAfterLast('/')
                    when {
                        name.endsWith(".json", true) && (name.startsWith("animations/") || name.startsWith("a/") || '/' !in name && leaf != "manifest.json") -> animations[name] = data.toString(Charsets.UTF_8)
                        !name.endsWith(".json", true) -> images[leaf] = data
                    }
                }
            }
        } catch (e: java.io.IOException) {
            throw LottieError(txt(R.string.lt_err_damaged))
        }
        text = animations.values.firstOrNull() ?: throw LottieError(txt(R.string.lt_err_damaged))
    } else text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
    if (!jsonDepthOk(text)) throw LottieError(txt(R.string.lt_err_damaged))
    val json = try { JSONObject(text) } catch (e: Exception) { throw LottieError(txt(R.string.lt_err_damaged)) }
    return try {
        LottieBuilder(json, title, mediaDir, images).build()
    } catch (e: LottieError) {
        throw e
    } catch (e: StackOverflowError) {
        throw LottieError(txt(R.string.lt_err_damaged))
    } catch (e: OutOfMemoryError) {
        throw LottieError(txt(R.string.crash_reason_memory))
    } catch (e: Exception) {
        throw LottieError(txt(R.string.lt_err_damaged))
    }
}

private class LKey(val t: Double, val v: DoubleArray, var ease: String?)

private class Prop(val keys: List<LKey>) {
    val animated: Boolean get() = keys.size > 1
    fun first(): DoubleArray = keys.first().v

    fun at(frame: Double): DoubleArray {
        if (keys.size == 1 || frame <= keys.first().t) return keys.first().v
        if (frame >= keys.last().t) return keys.last().v
        val i = keys.indexOfFirst { it.t > frame }
        val a = keys[i - 1]
        val b = keys[i]
        val u = (frame - a.t) / (b.t - a.t)
        val f = easeAt(b.ease, u)
        return DoubleArray(a.v.size) { k -> a.v[k] + ((b.v.getOrElse(k) { a.v[k] }) - a.v[k]) * f }
    }

    fun map(f: (DoubleArray) -> DoubleArray) = Prop(keys.map { LKey(it.t, f(it.v), it.ease) })
}

private fun easeAt(ease: String?, u: Double): Double {
    if (ease == null) return u
    if (ease == HoldEasing) return 0.0
    val p = ease.split(' ').drop(1).mapNotNull { it.toDoubleOrNull() }
    if (p.size < 4) return u
    var lo = 0.0
    var hi = 1.0
    fun x(s: Double) = 3 * (1 - s) * (1 - s) * s * p[0] + 3 * (1 - s) * s * s * p[2] + s * s * s
    fun y(s: Double) = 3 * (1 - s) * (1 - s) * s * p[1] + 3 * (1 - s) * s * s * p[3] + s * s * s
    repeat(32) { val mid = (lo + hi) / 2; if (x(mid) < u) lo = mid else hi = mid }
    return y((lo + hi) / 2)
}

private fun Prop.clip(lo: Double, hi: Double): Prop {
    if (!animated || keys.first().t >= lo && keys.last().t <= hi) return this
    val out = ArrayList<LKey>()
    if (keys.first().t < lo) out += LKey(lo, at(lo), null)
    out += keys.filter { it.t >= lo && it.t <= hi }
    if (keys.last().t > hi && (out.isEmpty() || out.last().t < hi)) out += LKey(hi, at(hi), keys.first { it.t > hi }.ease)
    return Prop(out)
}

private fun num(o: Any?): DoubleArray? = when (o) {
    is Number -> doubleArrayOf(o.toDouble())
    is JSONArray -> DoubleArray(o.length()) { o.optDouble(it, 0.0) }.takeIf { o.length() > 0 && (0 until o.length()).all { i -> o.opt(i) is Number } }
    else -> null
}

private fun first(o: Any?): Double = when (o) {
    is Number -> o.toDouble()
    is JSONArray -> o.optDouble(0, 0.0)
    else -> 0.0
}

private fun easeOf(kf: JSONObject): String? {
    if (kf.optInt("h", 0) == 1) return HoldEasing
    val o = kf.optJSONObject("o")
    val i = kf.optJSONObject("i")
    if (o == null || i == null) return null
    val p = doubleArrayOf(first(o.opt("x")).coerceIn(0.0, 1.0), first(o.opt("y")), first(i.opt("x")).coerceIn(0.0, 1.0), first(i.opt("y")))
    if (p[0] == 0.0 && p[1] == 0.0 && p[2] == 1.0 && p[3] == 1.0) return null
    return "cubicBezier " + p.joinToString(" ") { String.format(Locale.US, "%.4f", it) }
}

private class Clock(val fr: Double, val origin: Double, val offsetMs: Int) {
    fun ms(frame: Double): Int = floor((frame - origin) * 1000.0 / fr).toInt() - offsetMs
}

private class Win(val clock: Clock, val startMs: Int, val endMs: Int, val lo: Double, val hi: Double)

private fun fmt(v: DoubleArray) = v.joinToString(",") { String.format(Locale.US, "%.5f", if (it.isFinite()) it else 0.0) }

private class LottieBuilder(val doc: JSONObject, val title: String, val mediaDir: File, val packed: Map<String, ByteArray>) {
    val counts = LinkedHashMap<LottiePart, Int>()
    val mediaList = ArrayList<XmlNode>()
    val files = ArrayList<File>()
    val fr = doc.optDouble("fr", 30.0).takeIf { it in 1.0..1000.0 } ?: 30.0
    val fps = fr.roundToInt().coerceIn(1, 240)
    val assets = HashMap<String, JSONObject>()
    var made = 0
    var imageBytes = 0L
    val imageUris = HashMap<String, String>()
    val trail = HashSet<String>()

    fun count(p: LottiePart, n: Int = 1) { counts[p] = (counts[p] ?: 0) + n }

    fun build(): LottieResult {
        val w = doc.optInt("w", 0)
        val h = doc.optInt("h", 0)
        if (w !in 1..16384 || h !in 1..16384) throw LottieError(txt(R.string.lt_err_damaged))
        val layers = doc.optJSONArray("layers") ?: throw LottieError(txt(R.string.lt_err_damaged))
        doc.optJSONArray("assets")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { o -> o.optString("id").takeIf { it.isNotEmpty() }?.let { id -> assets[id] = o } } }
        val ip = doc.optDouble("ip", 0.0)
        val op = doc.optDouble("op", ip + fr)
        if (!(op > ip) || (op - ip) / fr > 24 * 3600) throw LottieError(txt(R.string.lt_err_damaged))
        val clock = Clock(fr, ip, 0)
        mediaDir.mkdirs()
        try {
            val children = comp(layers, w, h, clock, op, 0)
            val marks = doc.optJSONArray("markers")?.let { m ->
                (0 until m.length()).mapNotNull { m.optJSONObject(it)?.takeIf { o -> o.has("tm") }?.let { o -> clock.ms(o.optDouble("tm")).takeIf { t -> t >= 0 } } }
            }.orEmpty().distinct().sorted()
            count(LottiePart.Markers, marks.size)
            val root = XmlNode(
                "scene",
                linkedMapOf(
                    "title" to title, "width" to "$w", "height" to "$h", "exportWidth" to "$w", "exportHeight" to "$h",
                    "fps" to "$fps", "bgcolor" to "#00000000", "totalTime" to "${max(0, clock.ms(op) - 1)}",
                ),
                mediaList + marks.map { XmlNode("bookmark", mapOf("t" to "$it")) } + children,
            )
            if (made == 0) throw LottieError(txt(R.string.lt_err_empty))
            return LottieResult(root, mediaList.map { MediaDeclaration(it) }, files, counts, w, h)
        } catch (t: Throwable) {
            files.forEach { it.delete() }
            throw t
        }
    }

    private var visited = 0

    fun comp(layers: JSONArray, w: Int, h: Int, clock: Clock, compOp: Double, depth: Int): List<XmlNode> {
        val ids = HashMap<Int, Long>()
        for (i in 0 until layers.length()) layers.optJSONObject(i)?.takeIf { it.has("ind") }?.let { ids[it.optInt("ind")] = Layer.newId() }
        val out = ArrayList<XmlNode>()
        for (i in layers.length() - 1 downTo 0) {
            val l = layers.optJSONObject(i) ?: continue
            if (made >= MaxLottieLayers) { count(LottiePart.Unsupported); break }
            layer(l, w, h, clock, compOp, depth, ids)?.let(out::add)
        }
        return out
    }

    fun layer(l: JSONObject, w: Int, h: Int, clock: Clock, compOp: Double, depth: Int, ids: Map<Int, Long>): XmlNode? {
        val ty = l.optInt("ty", -1)
        if (ty !in 0..5) { count(LottiePart.Unsupported); return null }
        val ip = l.optDouble("ip", 0.0)
        val op = l.optDouble("op", compOp)
        val st = l.optDouble("st", 0.0)
        val sr = l.optDouble("sr", 1.0).takeIf { it > 0.01 && it.isFinite() } ?: 1.0
        val start = max(0, clock.ms(ip))
        val end = clock.ms(op) - 1
        if (end <= start) return null
        if (l.optJSONArray("masksProperties")?.length()?.let { it > 0 } == true) count(LottiePart.Masks)
        if (l.optJSONArray("ef")?.length()?.let { it > 0 } == true) count(LottiePart.Effects)
        if (l.optInt("tt", 0) > 0 || l.has("tp")) count(LottiePart.Mattes)
        val id = ids[l.optInt("ind", Int.MIN_VALUE)] ?: Layer.newId()
        val attrs = linkedMapOf("id" to "$id", "label" to l.optString("nm"), "startTime" to "$start", "endTime" to "$end")
        if (l.optBoolean("hd", false) || l.optInt("td", 0) == 1) attrs["hidden"] = "true"
        ids[l.optInt("parent", Int.MIN_VALUE)]?.let { attrs["parent"] = "$it" }
        val win = Win(clock, start, end, ip, op)
        fun xf(cx: Double, cy: Double) = transform(l.optJSONObject("ks"), cx, cy, win)
        val node = when (ty) {
            3 -> XmlNode("nullobj", attrs, listOf(xf(0.0, 0.0)))
            1 -> {
                val sw = l.optDouble("sw", w.toDouble())
                val sh = l.optDouble("sh", h.toDouble())
                attrs["fillType"] = "color"
                attrs["s"] = ".rect"
                XmlNode("shape", attrs, listOf(xf(sw / 2, sh / 2), XmlNode("fillColor", mapOf("value" to hexColor(l.optString("sc"), 1.0))),
                    XmlNode("property", linkedMapOf("name" to "size", "type" to "vec2", "value" to fmt(doubleArrayOf(sw / 2, sh / 2))))))
            }
            2 -> {
                val asset = assets[l.optString("refId")]
                val uri = asset?.let { imageUri(it) }
                if (uri == null) { count(LottiePart.Unsupported); return null }
                val aw = asset.optDouble("w", 100.0)
                val ah = asset.optDouble("h", 100.0)
                attrs["fillType"] = "media"
                attrs["fillImage"] = uri
                attrs["mediaFillMode"] = "stretch"
                attrs["s"] = ".rect"
                count(LottiePart.Images)
                XmlNode("shape", attrs, listOf(xf(aw / 2, ah / 2), XmlNode("property", linkedMapOf("name" to "size", "type" to "vec2", "value" to fmt(doubleArrayOf(aw / 2, ah / 2))))))
            }
            0 -> {
                val asset = assets[l.optString("refId")]
                val inner = asset?.optJSONArray("layers")
                val pw = l.optInt("w", asset?.optInt("w", w) ?: w).coerceIn(1, 16384)
                val ph = l.optInt("h", asset?.optInt("h", h) ?: h).coerceIn(1, 16384)
                val refId = l.optString("refId")
                if (inner == null || depth >= MaxLottieDepth || (visited + inner.length()).also { visited = it } > MaxLottieVisits || !trail.add(refId)) { count(LottiePart.Unsupported); return null }
                try {
                    var innerOp = 0.0
                    for (i in 0 until inner.length()) innerOp = max(innerOp, inner.optJSONObject(i)?.optDouble("op", 0.0) ?: 0.0)
                    val kids = comp(inner, pw, ph, Clock(fr, 0.0, 0), innerOp, depth + 1)
                    count(LottiePart.Precomps)
                    val cut = frameMs(max(0.0, (ip - st) / sr))
                    if (cut > 0) attrs["inTime"] = "$cut"
                    if (abs(sr - 1.0) > 1e-6) attrs["speed"] = String.format(Locale.US, "%.6f", 1.0 / sr)
                    XmlNode("embedScene", attrs, listOf(xf(pw / 2.0, ph / 2.0), innerScene(pw, ph, frameMs(innerOp) - 1, kids)))
                } finally {
                    trail.remove(refId)
                }
            }
            4 -> {
                val inner = Clock(fr, clock.origin, clock.offsetMs + start)
                val iw = Win(inner, 0, end - start, ip, op)
                val kids = shapes(l.optJSONArray("shapes") ?: JSONArray(), iw, w, h).reversed()
                if (kids.isEmpty()) return null
                XmlNode("embedScene", attrs, listOf(xf(w / 2.0, h / 2.0), innerScene(w, h, end - start, kids)))
            }
            else -> {
                val doc = l.optJSONObject("t")?.optJSONObject("d")?.optJSONArray("k")?.optJSONObject(0)?.optJSONObject("s")
                val text = doc?.optString("t")?.replace('\r', '\n').orEmpty()
                if (doc == null || text.isEmpty()) { count(LottiePart.Unsupported); return null }
                val color = doc.optJSONArray("fc")?.let { c -> hexColor(c, 1.0) } ?: "#ff000000"
                attrs["fillType"] = "color"
                attrs["mediaFillMode"] = "fill"
                attrs["size"] = String.format(Locale.US, "%.6f", doc.optDouble("s", 24.0).coerceIn(1.0, 2000.0))
                attrs["font"] = "googlefonts?name=Roboto&weight=400"
                attrs["wrapWidth"] = "$w"
                attrs["align"] = when (doc.optInt("j", 0)) { 1 -> "right"; 2 -> "center"; else -> "left" }
                attrs["textMetrics"] = "pixel"
                count(LottiePart.Texts)
                val base = Layer(XmlNode("text", attrs)).withContent(text).node
                base.copy(children = listOf(xf(0.0, 0.0), XmlNode("fillColor", mapOf("value" to color))) + base.children.filter { it.name != "transform" })
            }
        }
        made++
        count(LottiePart.Layers)
        return node
    }

    fun frameMs(frames: Double): Int = floor(frames * 1000.0 / fr).toInt()

    fun innerScene(w: Int, h: Int, end: Int, kids: List<XmlNode>) = XmlNode(
        "scene",
        linkedMapOf("title" to "", "width" to "$w", "height" to "$h", "exportWidth" to "$w", "exportHeight" to "$h", "bgcolor" to "#00000000", "totalTime" to "${max(0, end)}", "fps" to "$fps", "retime" to "off"),
        kids,
    )

    fun hexColor(c: Any?, alpha: Double): String {
        if (c is String) return "#ff" + c.removePrefix("#").padEnd(6, '0').take(6).lowercase()
        val v = (c as? JSONArray)?.let { a -> DoubleArray(a.length()) { a.optDouble(it, 0.0) } } ?: return "#ff000000"
        return colorText(v, alpha)
    }

    fun colorText(v: DoubleArray, alpha: Double): String {
        fun b(x: Double) = (x.coerceIn(0.0, 1.0) * 255).roundToInt()
        val a = if (v.size > 3) v[3] * alpha else alpha
        return formatColor((b(a) shl 24) or (b(v[0]) shl 16) or (b(v.getOrElse(1) { 0.0 }) shl 8) or b(v.getOrElse(2) { 0.0 }))
    }

    fun imageUri(asset: JSONObject): String? {
        val p = asset.optString("p")
        val u = asset.optString("u")
        val key = asset.optString("id")
        imageUris[key]?.let { return it }
        var name = p.substringAfterLast('/')
        var bytes: ByteArray? = null
        if (p.startsWith("data:")) {
            val b64 = p.substringAfter("base64,", "")
            if (b64.length > 48 shl 20) return null
            bytes = runCatching { Base64.getMimeDecoder().decode(b64) }.getOrNull() ?: return null
            name = "lottie-image-${imageUris.size + 1}." + if (p.startsWith("data:image/jpeg") || p.startsWith("data:image/jpg")) "jpg" else if (p.startsWith("data:image/webp")) "webp" else "png"
        } else bytes = packed[name]
        val uri: String
        if (bytes != null) {
            imageBytes += bytes.size
            if (imageBytes > MaxLottieImages) throw LottieError(txt(R.string.lt_err_too_big))
            val file = File(mediaDir, name.replace(Regex("[^\\p{L}\\p{N} ._-]"), "_").take(100).ifBlank { "image.png" })
            val target = generateSequence(0) { it + 1 }.map { if (it == 0) file else File(mediaDir, "${file.nameWithoutExtension}-$it.${file.extension}") }.first { !it.exists() }
            target.writeBytes(bytes)
            files += target
            uri = target.toURI().toString()
        } else uri = "file:///" + (u + p).replace('\\', '/').trimStart('/')
        val type = when (name.substringAfterLast('.', "").lowercase()) { "jpg", "jpeg" -> "image/jpeg"; "webp" -> "image/webp"; "gif" -> "image/gif"; else -> "image/png" }
        val fields = linkedMapOf("uri" to uri, "filename" to name, "title" to name, "type" to type)
        asset.optInt("w", 0).takeIf { it > 0 }?.let { fields["width"] = "$it" }
        asset.optInt("h", 0).takeIf { it > 0 }?.let { fields["height"] = "$it" }
        if (bytes != null) fields["size"] = "${bytes.size}"
        mediaList += XmlNode("media", fields)
        imageUris[key] = uri
        return uri
    }

    fun prop(o: JSONObject?, name: String): Prop? = o?.optJSONObject(name)?.let { propOf(it) }

    fun propOf(o: JSONObject): Prop? {
        if (o.opt("x") is String) count(LottiePart.Expressions)
        val k = o.opt("k")
        if (k is JSONArray && k.length() > 0 && k.opt(0) is JSONObject && k.getJSONObject(0).has("t")) {
            val keys = ArrayList<LKey>()
            var pendingEnd: DoubleArray? = null
            var previous: DoubleArray? = null
            var before: JSONObject? = null
            for (i in 0 until min(k.length(), 20000)) {
                val kf = k.optJSONObject(i) ?: continue
                val v = num(kf.opt("s")) ?: pendingEnd ?: previous ?: continue
                keys += LKey(kf.optDouble("t", 0.0), v, before?.let(::easeOf))
                pendingEnd = num(kf.opt("e"))
                previous = v
                before = kf
            }
            return keys.takeIf { it.isNotEmpty() }?.let { Prop(if (it.size > 1 && it.zipWithNext().any { (a, b) -> b.t < a.t }) listOf(it.first()) else it) }
        }
        return num(k)?.let { Prop(listOf(LKey(0.0, it, null))) }
    }

    fun join(a: Prop, b: Prop): Prop {
        val times = (a.keys.map { it.t } + b.keys.map { it.t }).distinct().sorted()
        return Prop(times.map { t -> LKey(t, a.at(t) + b.at(t), (a.keys.firstOrNull { it.t == t } ?: b.keys.firstOrNull { it.t == t })?.ease) })
    }

    fun write(name: String, p: Prop, win: Win, text: (DoubleArray) -> String = ::fmt): XmlNode {
        val c = p.clip(win.lo, win.hi)
        if (!c.animated) return XmlNode(name, mapOf("value" to text(c.first())))
        val span = max(1, win.endMs - win.startMs).toDouble()
        return XmlNode(name, children = c.keys.map { k ->
            val attrs = linkedMapOf("t" to String.format(Locale.US, "%.6f", ((win.clock.ms(k.t) - win.startMs) / span).coerceIn(0.0, 1.0)), "v" to text(k.v))
            k.ease?.let { attrs["e"] = it }
            XmlNode("kf", attrs)
        })
    }

    fun transform(ks: JSONObject?, cx: Double, cy: Double, win: Win): XmlNode {
        val children = ArrayList<XmlNode>()
        val pObj = ks?.optJSONObject("p")
        val position = if (pObj?.optBoolean("s", false) == true) {
            val x = prop(pObj, "x")
            val y = prop(pObj, "y")
            if (x != null && y != null) join(x, y) else null
        } else prop(ks, "p")
        children += write("location", (position ?: Prop(listOf(LKey(0.0, doubleArrayOf(0.0, 0.0), null)))).map { doubleArrayOf(it[0], it.getOrElse(1) { 0.0 }, 0.0) }, win)
        (prop(ks, "a") ?: Prop(listOf(LKey(0.0, doubleArrayOf(0.0, 0.0), null)))).map { doubleArrayOf(it[0] - cx, it.getOrElse(1) { 0.0 } - cy, 0.0) }.takeIf { p -> p.keys.any { abs(it.v[0]) > 1e-6 || abs(it.v[1]) > 1e-6 } }?.let { children += write("pivot", it, win) }
        prop(ks, "s")?.map { v -> doubleArrayOf(v[0] / 100, v.getOrElse(1) { v[0] } / 100) }?.takeIf { p -> p.keys.any { abs(it.v[0] - 1) > 1e-6 || abs(it.v[1] - 1) > 1e-6 } }?.let { children += write("scale", it, win) }
        (prop(ks, "r") ?: prop(ks, "rz"))?.takeIf { p -> p.keys.any { abs(it.v[0]) > 1e-6 } }?.let { children += write("rotation", it, win) }
        prop(ks, "o")?.map { doubleArrayOf((it[0] / 100).coerceIn(0.0, 1.0)) }?.takeIf { p -> p.keys.any { abs(it.v[0] - 1) > 1e-6 } }?.let { children += write("opacity", it, win) }
        return XmlNode("transform", children = children)
    }

    class Geo(val frames: List<Double>, val at: (Double) -> List<Contour>)

    fun frames(vararg props: Prop?, win: Win): List<Double> =
        props.filterNotNull().flatMap { p -> p.clip(win.lo, win.hi).keys.map { it.t } }.distinct().sorted().let { if (it.size > 600) it.take(600) else it }.ifEmpty { listOf(win.lo) }

    fun kappa() = 0.5522847498

    fun geometry(item: JSONObject, win: Win): Geo? {
        val ks = item
        when (item.optString("ty")) {
            "rc" -> {
                val p = prop(ks, "p")
                val s = prop(ks, "s") ?: return null
                val r = prop(ks, "r")
                return Geo(frames(p, s, r, win = win)) { f ->
                    val c = p?.at(f) ?: doubleArrayOf(0.0, 0.0)
                    val sz = s.at(f)
                    val rr = min(r?.at(f)?.get(0) ?: 0.0, min(sz[0], sz[1]) / 2).coerceAtLeast(0.0)
                    rect(c[0], c[1], sz[0] / 2, sz[1] / 2, rr)
                }
            }
            "el" -> {
                val p = prop(ks, "p")
                val s = prop(ks, "s") ?: return null
                return Geo(frames(p, s, win = win)) { f ->
                    val c = p?.at(f) ?: doubleArrayOf(0.0, 0.0)
                    val sz = s.at(f)
                    val rx = sz[0] / 2
                    val ry = sz[1] / 2
                    val kx = rx * kappa()
                    val ky = ry * kappa()
                    fun k(x: Double, y: Double, ix: Double, iy: Double, ox: Double, oy: Double) = Knot(Pt((c[0] + x).toFloat(), (c[1] + y).toFloat()), Pt((c[0] + x + ix).toFloat(), (c[1] + y + iy).toFloat()), Pt((c[0] + x + ox).toFloat(), (c[1] + y + oy).toFloat()))
                    listOf(Contour(listOf(k(0.0, -ry, -kx, 0.0, kx, 0.0), k(rx, 0.0, 0.0, -ky, 0.0, ky), k(0.0, ry, kx, 0.0, -kx, 0.0), k(-rx, 0.0, 0.0, ky, 0.0, -ky)), true))
                }
            }
            "sr" -> {
                val p = prop(ks, "p")
                val pt = prop(ks, "pt") ?: return null
                val or = prop(ks, "or") ?: return null
                val ir = prop(ks, "ir")
                val rot = prop(ks, "r")
                val star = item.optInt("sy", 1) == 1
                return Geo(frames(p, pt, or, ir, rot, win = win)) { f ->
                    val c = p?.at(f) ?: doubleArrayOf(0.0, 0.0)
                    val n = pt.at(f)[0].roundToInt().coerceIn(3, 100)
                    val o = or.at(f)[0]
                    val i = ir?.at(f)?.get(0) ?: o / 2
                    val a0 = (rot?.at(f)?.get(0) ?: 0.0) * PI / 180 - PI / 2
                    val count = if (star) n * 2 else n
                    listOf(Contour(List(count) { k ->
                        val a = a0 + 2 * PI * k / count
                        val rad = if (star && k % 2 == 1) i else o
                        Knot(Pt((c[0] + rad * cos(a)).toFloat(), (c[1] + rad * sin(a)).toFloat()))
                    }, true))
                }
            }
            "sh" -> {
                val k = item.optJSONObject("ks") ?: return null
                val kk = k.opt("k")
                val keys = ArrayList<Pair<Double, JSONObject>>()
                val easing = ArrayList<String?>()
                if (kk is JSONArray && kk.length() > 0 && kk.opt(0) is JSONObject && kk.getJSONObject(0).has("t")) {
                    var before: JSONObject? = null
                    for (i in 0 until min(kk.length(), 2000)) {
                        val kf = kk.optJSONObject(i) ?: continue
                        val s = kf.opt("s")
                        val shape = (if (s is JSONArray) s.optJSONObject(0) else s as? JSONObject) ?: continue
                        keys += kf.optDouble("t") to shape
                        easing += before?.let(::easeOf)
                        before = kf
                    }
                } else if (kk is JSONObject) keys += 0.0 to kk
                if (keys.isEmpty()) return null
                val shapes = keys.map { (_, s) -> pathShape(s) }
                val times = keys.map { it.first }
                val sampled = if (keys.size == 1) listOf(win.lo) else (times + listOf(win.lo, win.hi)).filter { it >= win.lo && it <= win.hi }.distinct().sorted()
                return Geo(sampled) { f ->
                    if (keys.size == 1) shapes[0] else {
                        val i = times.indexOfLast { it <= f }.coerceAtLeast(0)
                        val j = min(i + 1, times.lastIndex)
                        val a = shapes[i]
                        val b = shapes[j]
                        if (i == j || a.size != b.size || a.indices.any { a[it].knots.size != b[it].knots.size }) a else {
                            val u = easeAt(easing.getOrNull(j), ((f - times[i]) / (times[j] - times[i])).coerceIn(0.0, 1.0)).toFloat()
                            a.indices.map { ci -> Contour(a[ci].knots.indices.map { ki -> lerp(a[ci].knots[ki], b[ci].knots[ki], u) }, a[ci].closed) }
                        }
                    }
                }
            }
        }
        return null
    }

    fun lerp(a: Knot, b: Knot, u: Float): Knot {
        fun l(x: Pt?, y: Pt?) = if (x == null || y == null) x ?: y else Pt(x.x + (y.x - x.x) * u, x.y + (y.y - x.y) * u)
        return Knot(l(a.p, b.p)!!, l(a.inHandle, b.inHandle), l(a.outHandle, b.outHandle))
    }

    fun pathShape(o: JSONObject): List<Contour> {
        val v = o.optJSONArray("v") ?: return emptyList()
        val i = o.optJSONArray("i")
        val out = o.optJSONArray("o")
        val n = min(v.length(), 20000)
        fun at(arr: JSONArray?, k: Int) = arr?.optJSONArray(k)?.let { Pt(it.optDouble(0, 0.0).toFloat(), it.optDouble(1, 0.0).toFloat()) }
        val knots = (0 until n).mapNotNull { k ->
            val p = at(v, k) ?: return@mapNotNull null
            val inn = at(i, k)?.takeIf { it.x != 0f || it.y != 0f }?.let { Pt(p.x + it.x, p.y + it.y) }
            val outt = at(out, k)?.takeIf { it.x != 0f || it.y != 0f }?.let { Pt(p.x + it.x, p.y + it.y) }
            Knot(p, inn, outt)
        }
        return if (knots.size < 2) emptyList() else listOf(Contour(knots, o.optBoolean("c", false)))
    }

    fun rect(cx: Double, cy: Double, hw: Double, hh: Double, r: Double): List<Contour> {
        fun pt(x: Double, y: Double) = Pt((cx + x).toFloat(), (cy + y).toFloat())
        if (r <= 0.0) return listOf(Contour(listOf(Knot(pt(-hw, -hh)), Knot(pt(hw, -hh)), Knot(pt(hw, hh)), Knot(pt(-hw, hh))), true))
        val c = r * kappa()
        fun kn(x: Double, y: Double, ix: Double, iy: Double, ox: Double, oy: Double) =
            Knot(pt(x, y), if (ix == 0.0 && iy == 0.0) null else pt(x + ix, y + iy), if (ox == 0.0 && oy == 0.0) null else pt(x + ox, y + oy))
        return listOf(Contour(listOf(
            kn(-hw + r, -hh, -c, 0.0, 0.0, 0.0), kn(hw - r, -hh, 0.0, 0.0, c, 0.0), kn(hw, -hh + r, 0.0, -c, 0.0, 0.0), kn(hw, hh - r, 0.0, 0.0, 0.0, c),
            kn(hw - r, hh, c, 0.0, 0.0, 0.0), kn(-hw + r, hh, 0.0, 0.0, -c, 0.0), kn(-hw, hh - r, 0.0, c, 0.0, 0.0), kn(-hw, -hh + r, 0.0, 0.0, 0.0, -c),
        ), true))
    }

    fun shapes(items: JSONArray, win: Win, w: Int, h: Int): List<XmlNode> {
        val out = ArrayList<XmlNode>()
        val geos = ArrayList<Geo>()
        for (item in (0 until items.length()).mapNotNull { items.optJSONObject(it) }) {
            if (item.optBoolean("hd", false)) continue
            when (item.optString("ty")) {
                "rc", "el", "sr", "sh" -> geometry(item, win)?.let { geos += it }
                "fl", "gf", "st", "gs" -> if (geos.isNotEmpty()) styled(item, geos.toList(), win, w, h)?.let { out += it }
                "gr" -> {
                    val inner = item.optJSONArray("it") ?: continue
                    val tr = (0 until inner.length()).mapNotNull { inner.optJSONObject(it) }.firstOrNull { it.optString("ty") == "tr" }
                    val kids = shapes(inner, win, w, h)
                    if (kids.isEmpty()) continue
                    if (tr == null || identity(tr)) out += kids else {
                        val attrs = linkedMapOf("id" to "${Layer.newId()}", "label" to item.optString("nm"), "startTime" to "${win.startMs}", "endTime" to "${win.endMs}")
                        out += XmlNode("embedScene", attrs, listOf(transform(tr, w / 2.0, h / 2.0, win), innerScene(w, h, win.endMs - win.startMs, kids.reversed())))
                        made++
                        count(LottiePart.Layers)
                    }
                }
                "tm", "rp", "rd", "mm", "pb", "op", "zz", "tw" -> count(LottiePart.ShapeFeatures)
            }
        }
        return out
    }

    fun identity(tr: JSONObject): Boolean {
        fun flat(name: String, value: Double) = prop(tr, name)?.let { p -> !p.animated && p.first().all { abs(it - value) < 1e-6 } } ?: true
        val p = tr.optJSONObject("p")
        val a = prop(tr, "a")
        val still = p == null || (p.optBoolean("s", false).not() && prop(tr, "p")?.let { !it.animated && it.first().all { v -> v == 0.0 } } != false)
        return still && (a == null || !a.animated && a.first().all { it == 0.0 }) && flat("r", 0.0) && flat("o", 100.0) &&
            (prop(tr, "s")?.let { !it.animated && it.first().all { v -> abs(v - 100) < 1e-6 } } ?: true)
    }

    fun styled(item: JSONObject, geos: List<Geo>, win: Win, w: Int, h: Int): XmlNode? {
        val frames = geos.flatMap { it.frames }.distinct().sorted().let { if (it.size > 600) it.take(600) else it }
        val first = geos.flatMap { it.at(frames.first()) }.filter { it.knots.isNotEmpty() }
        if (first.isEmpty()) return null
        val pts = first.flatMap { c -> c.knots.map { it.p } }
        val x0 = pts.minOf { it.x }
        val x1 = pts.maxOf { it.x }
        val y0 = pts.minOf { it.y }
        val y1 = pts.maxOf { it.y }
        val cx = (x0 + x1) / 2
        val cy = (y0 + y1) / 2
        fun shift(cs: List<Contour>) = cs.filter { it.knots.isNotEmpty() }.map { c ->
            fun m(p: Pt?) = p?.let { Pt(it.x - cx, it.y - cy) }
            Contour(c.knots.map { Knot(m(it.p)!!, m(it.inHandle), m(it.outHandle)) }, c.closed, c.exclude)
        }
        val ty = item.optString("ty")
        val id = Layer.newId()
        val attrs = linkedMapOf("id" to "$id", "label" to item.optString("nm"), "startTime" to "${win.startMs}", "endTime" to "${win.endMs}")
        val children = ArrayList<XmlNode>()
        val opacity = prop(item, "o")?.map { doubleArrayOf((it[0] / 100).coerceIn(0.0, 1.0)) }?.takeIf { p -> p.keys.any { abs(it.v[0] - 1) > 1e-6 } }
        children += XmlNode("transform", children = listOfNotNull(XmlNode("location", mapOf("value" to fmt(doubleArrayOf(cx.toDouble(), cy.toDouble(), 0.0)))), opacity?.let { write("opacity", it, win) }))
        val fill = ty == "fl" || ty == "gf"
        attrs["fillType"] = if (ty == "fl") "color" else if (ty == "gf") "gradient" else "none"
        when (ty) {
            "fl", "st" -> prop(item, "c")?.let { c ->
                val node = write(if (ty == "fl") "fillColor" else "color", c, win) { colorText(it, 1.0) }
                children += if (ty == "fl") node else XmlNode("path-stroke", linkedMapOf("cap" to when (item.optInt("lc", 2)) { 1 -> "butt"; 3 -> "square"; else -> "round" }, "join" to when (item.optInt("lj", 2)) { 1 -> "miter"; 3 -> "bevel"; else -> "round" }), listOf(node, write("size", prop(item, "w") ?: Prop(listOf(LKey(0.0, doubleArrayOf(1.0), null))), win)))
            }
            "gf", "gs" -> {
                val g = item.optJSONObject("g")
                val stops = g?.optJSONObject("k")?.optJSONArray("k")?.let { a -> DoubleArray(a.length()) { a.optDouble(it, 0.0) } }
                val n = g?.optInt("p", 0) ?: 0
                if (stops == null || n < 1 || stops.size < n * 4) return null
                val s = prop(item, "s")?.first() ?: doubleArrayOf(0.0, 0.0)
                val e = prop(item, "e")?.first() ?: doubleArrayOf(w.toDouble(), 0.0)
                val bw = max(x1 - x0, 1e-3f)
                val bh = max(y1 - y0, 1e-3f)
                fun frac(v: DoubleArray) = "${String.format(Locale.US, "%.5f", (v[0] - x0) / bw)},${String.format(Locale.US, "%.5f", (v[1] - y0) / bh)}"
                if (n > 2) count(LottiePart.ShapeFeatures)
                val clear = stops.size >= n * 4 + 2
                val startAlpha = if (clear) stops[n * 4 + 1].coerceIn(0.0, 1.0) else 1.0
                val endAlpha = if (clear) stops[stops.size - 1 - stops.size % 2].coerceIn(0.0, 1.0) else 1.0
                val grad = XmlNode("gradient", linkedMapOf(
                    "type" to if (item.optInt("t", 1) == 2) "radial" else "linear",
                    "startColor" to colorText(doubleArrayOf(stops[1], stops[2], stops[3]), startAlpha),
                    "endColor" to colorText(doubleArrayOf(stops[(n - 1) * 4 + 1], stops[(n - 1) * 4 + 2], stops[(n - 1) * 4 + 3]), endAlpha),
                    "start" to frac(s), "end" to frac(e),
                ))
                if (ty == "gf") children += grad else {
                    attrs["fillType"] = "none"
                    children += XmlNode("path-stroke", linkedMapOf("cap" to "round", "join" to "round"), listOf(XmlNode("color", mapOf("value" to grad["startColor"]!!)), write("size", prop(item, "w") ?: Prop(listOf(LKey(0.0, doubleArrayOf(1.0), null))), win)))
                }
            }
        }
        val multi = frames.size > 1
        val node = XmlNode("shape", attrs, children)
        var layer = Layer(node)
        val rule = if (fill && item.optInt("r", 1) == 2) "evenodd" else null
        if (multi) {
            val window = frames.filter { it >= win.lo && it <= win.hi }.ifEmpty { listOf(frames.first()) }
            val sets = window.map { f -> shift(geos.flatMap { it.at(f) }) }
            if (sets.all { it.size == sets[0].size && it.indices.all { i -> it[i].knots.size == sets[0][i].knots.size } } && sets.size > 1) {
                val span = max(1, win.endMs - win.startMs).toDouble()
                layer = layer.withShapeKeys(window.mapIndexed { i, f -> ShapeKey(((win.clock.ms(f) - win.startMs) / span).coerceIn(0.0, 1.0).toFloat(), sets[i], null) })
            } else layer = layer.withContours(shift(first))
        } else layer = layer.withContours(shift(first))
        var out = layer.node
        if (rule != null) out = out.copy(children = out.children.map { if (it.name == "path") it.with("fillRule", rule) else it })
        made++
        count(LottiePart.Layers)
        return out
    }

}

fun lottieLayerGroup(result: LottieResult, title: String, host: app.absentmotion.model.Scene, start: Int): Layer {
    val total = (result.root["totalTime"]?.toIntOrNull() ?: 0) + 1
    val scale = min(1.0, min(host.width.toDouble() / result.width, host.height.toDouble() / result.height))
    val transform = listOfNotNull(
        XmlNode("location", mapOf("value" to fmt(doubleArrayOf(host.width / 2.0, host.height / 2.0, 0.0)))),
        if (scale < 0.9999) XmlNode("scale", mapOf("value" to fmt(doubleArrayOf(scale, scale)))) else null,
    )
    val inner = XmlNode("scene", LinkedHashMap(result.root.attrs).also { it["title"] = ""; it["retime"] = "off" }, result.root.children.filter { it.name in app.absentmotion.model.Scene.LAYER_TAGS })
    return Layer(XmlNode("embedScene", linkedMapOf("id" to "${Layer.newId()}", "label" to title.ifBlank { "Lottie" }, "startTime" to "$start", "endTime" to "${start + total - 1}"), listOf(XmlNode("transform", children = transform), inner)))
}
