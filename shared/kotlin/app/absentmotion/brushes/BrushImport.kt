package app.absentmotion.brushes

import app.absentmotion.model.XmlNode
import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64
import java.util.zip.Inflater
import java.util.zip.ZipInputStream
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class BrushProblem { NotBrush, Unsupported, NoTip, Damaged, TooLarge, Duplicate, Unreadable, Empty }

class BrushImportError(val problem: BrushProblem) : Exception(problem.name)

class BrushImport(val brushes: List<CustomBrush>, val failures: List<Pair<String, BrushProblem>>)

class Picture(val width: Int, val height: Int, val argb: IntArray)

class Gray(val width: Int, val height: Int, val v: ByteArray) {
    operator fun get(x: Int, y: Int) = v[y * width + x].toInt() and 255
}

const val BrushImportMaxBytes = 64 shl 20
private const val MaxBrushes = 300
private const val MaxSide = 5000

val BrushFileExtensions = setOf("ambrush", "abr", "brush", "brushset", "kpp", "bundle", "gbr", "gih", "vbr", "myb", "png", "jpg", "jpeg", "webp", "zip")

fun importBrushes(fileName: String, bytes: ByteArray, decode: (ByteArray) -> Picture? = ::decodePicture): BrushImport {
    val failures = ArrayList<Pair<String, BrushProblem>>()
    val brushes = try {
        BrushReader(fileName, decode, failures).read(bytes, fileName.substringAfterLast('/').substringAfterLast('\\'), depth = 0)
    } catch (e: BrushImportError) {
        failures += fileName to e.problem
        emptyList()
    } catch (_: OutOfMemoryError) {
        failures += fileName to BrushProblem.TooLarge
        emptyList()
    } catch (_: StackOverflowError) {
        failures += fileName to BrushProblem.Damaged
        emptyList()
    } catch (_: Exception) {
        failures += fileName to BrushProblem.Damaged
        emptyList()
    }
    if (brushes.isEmpty() && failures.isEmpty()) failures += fileName to BrushProblem.Empty
    return BrushImport(brushes.take(MaxBrushes), failures)
}

private fun stem(name: String) = name.substringAfterLast('/').substringAfterLast('\\').substringBeforeLast('.').replace('_', ' ').trim().take(80).ifEmpty { "Brush" }

private fun ByteArray.startsWith(text: String, at: Int = 0) = size >= at + text.length && text.indices.all { this[at + it] == text[it].code.toByte() }

private class BrushReader(val fileName: String, val decode: (ByteArray) -> Picture?, val failures: MutableList<Pair<String, BrushProblem>>) {
    fun read(bytes: ByteArray, name: String, depth: Int): List<CustomBrush> {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when {
            bytes.startsWith("PK\u0003\u0004") -> zip(bytes, name, depth)
            bytes.startsWith("GIMP-VBR") -> listOf(vbr(String(bytes, Charsets.UTF_8), name))
            ext == "gih" -> listOf(gih(bytes, name))
            ext == "gbr" || bytes.startsWith("GIMP", 20) -> listOf(gbr(bytes, name).first)
            ext == "abr" -> abr(bytes, name)
            ext == "myb" -> listOf(myb(String(bytes, Charsets.UTF_8), name))
            bytes.startsWith("\u0089PNG") && pngText(bytes)["preset"] != null -> listOf(kpp(bytes, name, emptyMap()))
            else -> listOf(imageBrush(bytes, name))
        }
    }

    private fun zip(bytes: ByteArray, name: String, depth: Int): List<CustomBrush> {
        if (depth > 2) throw BrushImportError(BrushProblem.NotBrush)
        val entries = LinkedHashMap<String, ByteArray>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            var total = 0L
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory || entry.name.split('/').any { it == ".." }) continue
                val data = readLimited(zip, BrushImportMaxBytes)
                total += data.size
                if (total > BrushImportMaxBytes * 2L || entries.size > 4000) throw BrushImportError(BrushProblem.TooLarge)
                entries[entry.name.trimStart('/')] = data
            }
        }
        if ("brush.json" in entries) return listOf(CustomBrush.decode(bytes))
        val procreate = entries.keys.filter { it.substringAfterLast('/') == "Brush.archive" }
        if (procreate.isNotEmpty()) return procreate.mapIndexedNotNull { i, archive ->
            val folder = archive.substringBeforeLast("Brush.archive")
            attempt(if (procreate.size == 1) stem(name) else "${stem(name)} ${i + 1}") { procreateBrush(entries, folder, if (procreate.size == 1) stem(name) else "${stem(name)} ${i + 1}") }
        }
        val presets = entries.keys.filter { it.startsWith("paintoppresets/") && it.endsWith(".kpp", ignoreCase = true) }
        if (presets.isNotEmpty() || entries["mimetype"]?.let { String(it).contains("krita") } == true) {
            val tips = entries.filterKeys { it.startsWith("brushes/") }.mapKeys { it.key.substringAfterLast('/') }
            if (presets.isEmpty()) return tips.mapNotNull { (file, data) -> attempt(file) { read(data, file, depth + 1).single() } }
            return presets.mapNotNull { file -> attempt(file.substringAfterLast('/')) { kpp(entries.getValue(file), file.substringAfterLast('/'), tips) } }
        }
        if (depth > 0) throw BrushImportError(BrushProblem.NotBrush)
        val inside = entries.filterKeys { it.substringAfterLast('.', "").lowercase() in BrushFileExtensions - "zip" && !it.substringAfterLast('/').startsWith(".") }
        if (inside.isEmpty()) throw BrushImportError(BrushProblem.Empty)
        return inside.flatMap { (file, data) -> attemptAll(file.substringAfterLast('/')) { read(data, file.substringAfterLast('/'), depth + 1) } }
    }

    private fun attempt(label: String, block: () -> CustomBrush): CustomBrush? = attemptAll(label) { listOf(block()) }.firstOrNull()

    private fun attemptAll(label: String, block: () -> List<CustomBrush>): List<CustomBrush> = try {
        block()
    } catch (e: BrushImportError) {
        failures += label to e.problem
        emptyList()
    } catch (_: Exception) {
        failures += label to BrushProblem.Damaged
        emptyList()
    }

    private fun imageBrush(bytes: ByteArray, name: String): CustomBrush {
        val picture = decode(bytes) ?: throw BrushImportError(BrushProblem.NotBrush)
        return CustomBrush(stem(name), spacing = 0.15f, tip = tipPng(shapeMask(picture)), format = "Picture")
    }

    private fun procreateBrush(entries: Map<String, ByteArray>, folder: String, fallback: String): CustomBrush {
        val settings = entries["${folder}Brush.archive"]?.let { runCatching { keyedArchive(it) }.getOrNull() }.orEmpty()
        fun number(key: String) = (settings[key] as? Number)?.toFloat()?.takeIf { it.isFinite() }
        val shape = entries["${folder}Shape.png"]?.let(decode)
        val grain = entries["${folder}Grain.png"]?.let(decode)?.let { texturePng(textureMask(it)) }
        val tip = shape?.let { tipPng(shapeMask(it)) }
        val pressureSize = number("dynamicsPressureSize")?.coerceIn(0f, 1f)
        return CustomBrush(
            (settings["name"] as? String)?.trim()?.take(80)?.ifEmpty { null } ?: fallback,
            spacing = (number("plotSpacing") ?: 0.1f).coerceIn(0.02f, 1f),
            minSize = pressureSize?.let { 1f - it } ?: 0.3f,
            fade = number("dynamicsPressureOpacity")?.coerceIn(0f, 1f) ?: 0f,
            grain = if (grain != null) 1f else 0f,
            hardness = 1f, tip = tip, texture = grain, format = "Procreate",
        )
    }

    private fun gbr(bytes: ByteArray, name: String): Pair<CustomBrush, Int> {
        val r = Bytes(bytes)
        val header = r.s32()
        val version = r.s32()
        val width = r.s32()
        val height = r.s32()
        val depth = r.s32()
        if (version !in 1..3 || width !in 1..MaxSide || height !in 1..MaxSide || header !in 20..4096 || depth != 1 && depth != 4) throw BrushImportError(if (version in 1..3) BrushProblem.Unsupported else BrushProblem.NotBrush)
        val spacing = if (version >= 2) { r.at = 24; r.s32() } else 25
        val title = String(bytes, if (version >= 2) 28 else 20, header - if (version >= 2) 28 else 20, Charsets.UTF_8).trimEnd('\u0000').trim()
        r.at = header
        val data = r.bytes(width * height * depth)
        val v = ByteArray(width * height) { if (depth == 1) data[it] else data[it * 4 + 3] }
        val brush = CustomBrush(title.take(80).ifEmpty { stem(name) }, spacing = (spacing / 100f).coerceIn(0.02f, 1f), tip = tipPng(Gray(width, height, v)), format = "GIMP")
        return brush to r.at
    }

    private fun gih(bytes: ByteArray, name: String): CustomBrush {
        var at = 0
        repeat(2) { at = bytes.indexOfFrom('\n'.code.toByte(), at) + 1; if (at <= 0) throw BrushImportError(BrushProblem.Damaged) }
        val title = String(bytes, 0, bytes.indexOfFrom('\n'.code.toByte(), 0), Charsets.UTF_8).trim()
        val (brush) = gbr(bytes.copyOfRange(at, bytes.size), name)
        return brush.copy(name = title.take(80).ifEmpty { stem(name) })
    }

    private fun vbr(text: String, name: String): CustomBrush {
        val lines = text.lines().map { it.trim() }
        val title = lines.getOrNull(2)?.ifEmpty { null } ?: stem(name)
        val numbers = lines.drop(3).mapNotNull { it.toFloatOrNull() }
        val spacing = (if (lines.getOrNull(1) == "1.5") numbers.getOrNull(0) else numbers.getOrNull(0)) ?: 20f
        val hardness = (if (lines.getOrNull(1) == "1.5") numbers.getOrNull(3) else numbers.getOrNull(2)) ?: 0.5f
        return CustomBrush(title.take(80), hardness = hardness.coerceIn(0f, 1f), spacing = (spacing / 100f).coerceIn(0.02f, 1f), format = "GIMP")
    }

    private fun abr(bytes: ByteArray, name: String): List<CustomBrush> {
        val r = Bytes(bytes)
        val version = r.u16()
        val second = r.u16()
        val brushes = ArrayList<CustomBrush>()
        fun add(gray: Gray?, spacing: Float, title: String?, hardness: Float = 1f) {
            if (brushes.size >= MaxBrushes) return
            brushes += CustomBrush((title?.trim()?.ifEmpty { null } ?: "${stem(name)} ${brushes.size + 1}").take(80), hardness = hardness,
                spacing = spacing.coerceIn(0.02f, 1f), tip = gray?.let(::tipPng), format = "Photoshop")
        }
        when (version) {
            1, 2 -> repeat(second) {
                val type = r.u16()
                val size = r.s32()
                val next = r.at + size
                if (size < 0 || next > bytes.size) throw BrushImportError(BrushProblem.Damaged)
                when (type) {
                    1 -> {
                        r.skip(4)
                        val spacing = r.u16()
                        r.skip(6)
                        add(null, spacing / 100f, null, r.u16() / 100f)
                    }
                    2 -> {
                        r.skip(4)
                        val spacing = r.u16()
                        val title = if (version == 2) r.utf16(r.s32()) else null
                        r.skip(9)
                        add(abrSample(r), spacing / 100f, title)
                    }
                }
                r.at = next
            }
            6, 7, 10 -> {
                if (second !in 1..2) throw BrushImportError(BrushProblem.Unsupported)
                while (r.at + 12 <= bytes.size) {
                    if (!bytes.startsWith("8BIM", r.at)) break
                    val key = String(bytes, r.at + 4, 4, Charsets.US_ASCII)
                    r.at += 8
                    val length = r.s32()
                    val end = r.at + length
                    if (length < 0 || end > bytes.size) throw BrushImportError(BrushProblem.Damaged)
                    if (key == "samp") {
                        while (r.at + 4 <= end && brushes.size < MaxBrushes) {
                            val size = r.s32()
                            val next = r.at + (size + 3) / 4 * 4
                            if (size <= 0 || next > end + 3) break
                            r.skip(if (second == 1) 47 else 301)
                            add(abrSample(r), 0.25f, null)
                            r.at = minOf(next, end)
                        }
                    }
                    r.at = end
                }
            }
            else -> throw BrushImportError(BrushProblem.NotBrush)
        }
        if (brushes.isEmpty()) throw BrushImportError(BrushProblem.Empty)
        return brushes
    }

    private fun abrSample(r: Bytes): Gray {
        val top = r.s32()
        val left = r.s32()
        val bottom = r.s32()
        val right = r.s32()
        val depth = r.u16()
        val packed = r.u8()
        val width = right - left
        val height = bottom - top
        if (width !in 1..MaxSide || height !in 1..MaxSide || width.toLong() * height > 25_000_000L || depth != 8 && depth != 16) throw BrushImportError(BrushProblem.Unsupported)
        val rowBytes = width * depth / 8
        val raw = ByteArray(rowBytes * height)
        if (packed == 0) r.bytes(raw.size).copyInto(raw) else {
            val counts = IntArray(height) { r.u16() }
            var out = 0
            for (y in 0 until height) {
                val end = r.at + counts[y]
                val rowEnd = (y + 1) * rowBytes
                while (r.at < end && out < rowEnd) {
                    val n = r.u8().toByte().toInt()
                    when {
                        n == -128 -> {}
                        n < 0 -> { val b = r.u8().toByte(); repeat(-n + 1) { if (out < rowEnd) raw[out++] = b } }
                        else -> repeat(n + 1) { val b = r.u8().toByte(); if (out < rowEnd) raw[out++] = b }
                    }
                }
                r.at = end
                out = rowEnd
            }
        }
        return Gray(width, height, if (depth == 8) raw else ByteArray(width * height) { raw[it * 2] })
    }

    private fun myb(text: String, name: String): CustomBrush {
        val base = HashMap<String, Float>()
        val pressure = HashMap<String, List<Pair<Float, Float>>>()
        val trimmed = text.trimStart()
        if (trimmed.startsWith("{")) {
            val settings = JSONObject(trimmed).optJSONObject("settings") ?: throw BrushImportError(BrushProblem.NotBrush)
            for (key in settings.keys()) {
                val setting = settings.optJSONObject(key) ?: continue
                base[key] = setting.optDouble("base_value", 0.0).toFloat()
                (setting.optJSONObject("inputs")?.opt("pressure") as? JSONArray)?.let { points ->
                    pressure[key] = (0 until points.length()).mapNotNull { i -> points.optJSONArray(i)?.let { it.optDouble(0).toFloat() to it.optDouble(1).toFloat() } }
                }
            }
        } else {
            if (!trimmed.startsWith("version")) throw BrushImportError(BrushProblem.NotBrush)
            for (line in trimmed.lines()) {
                val parts = line.split('|')
                val head = parts[0].trim().split(Regex("\\s+"))
                if (head.size < 2) continue
                head[1].toFloatOrNull()?.let { base[head[0]] = it }
                parts.drop(1).map { it.trim() }.firstOrNull { it.startsWith("pressure") }?.let { input ->
                    pressure[head[0]] = Regex("\\(\\s*([-0-9.]+)\\s+([-0-9.]+)\\s*\\)").findAll(input).map { it.groupValues[1].toFloat() to it.groupValues[2].toFloat() }.toList()
                }
            }
        }
        fun at(curve: List<Pair<Float, Float>>?, x: Float): Float {
            if (curve.isNullOrEmpty()) return 0f
            val sorted = curve.sortedBy { it.first }
            if (x <= sorted.first().first) return sorted.first().second
            for (i in 1 until sorted.size) if (x <= sorted[i].first) {
                val (x0, y0) = sorted[i - 1]
                val (x1, y1) = sorted[i]
                return if (x1 > x0) y0 + (y1 - y0) * (x - x0) / (x1 - x0) else y1
            }
            return sorted.last().second
        }
        val dabs = ((base["dabs_per_actual_radius"] ?: 2f) + (base["dabs_per_basic_radius"] ?: 0f)).coerceAtLeast(0.5f)
        val radius = pressure["radius_logarithmic"]
        val minSize = if (radius == null) 1f else exp(at(radius, 0f) - at(radius, 1f)).coerceIn(0f, 1f)
        val opaque = pressure["opaque_multiply"]
        val fade = if (opaque == null) 0f else (1f - at(opaque, 0f) / at(opaque, 1f).takeIf { it > 0f }.let { it ?: 1f }).coerceIn(0f, 1f)
        return CustomBrush(
            stem(name), hardness = (base["hardness"] ?: 0.8f).coerceIn(0f, 1f), minSize = minSize, spacing = (1f / (2f * dabs)).coerceIn(0.02f, 1f),
            flow = (base["opaque"] ?: 1f).coerceIn(0.02f, 1f), fade = fade, format = "MyPaint",
        )
    }

    private fun kpp(bytes: ByteArray, name: String, tips: Map<String, ByteArray>): CustomBrush {
        val xml = pngText(bytes)["preset"] ?: throw BrushImportError(BrushProblem.NotBrush)
        val preset = XmlNode.parse(xml, 20_000)
        if (preset.name != "Preset") throw BrushImportError(BrushProblem.NotBrush)
        if (preset["paintopid"] !in setOf("paintbrush", "colorsmudge")) throw BrushImportError(BrushProblem.Unsupported)
        val params = preset.children.filter { it.name == "param" }.associate { (it["name"] ?: "") to it.text.trim() }
        val definition = params["brush_definition"]?.takeIf { it.isNotEmpty() }?.let { XmlNode.parse(it, 1000) } ?: throw BrushImportError(BrushProblem.NoTip)
        val title = preset["name"]?.trim()?.take(80)?.ifEmpty { null } ?: stem(name)
        val spacing = (definition["spacing"]?.toFloatOrNull() ?: 0.1f).coerceIn(0.02f, 1f)
        val minSize = if (params["PressureSize"] == "true") 0f else 1f
        val fade = if (params["PressureOpacity"] == "true") 1f else 0f
        val flow = (params["FlowValue"]?.toFloatOrNull() ?: 1f).coerceIn(0.02f, 1f)
        fun brush(tip: ByteArray?, hardness: Float = 1f) = CustomBrush(title, hardness = hardness, minSize = minSize, spacing = spacing, flow = flow, fade = fade, tip = tip, format = "Krita")
        return when (definition["type"]) {
            "auto_brush" -> {
                val mask = definition.child("MaskGenerator") ?: throw BrushImportError(BrushProblem.NoTip)
                val fadeH = mask["hfade"]?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 0.5f
                val ratio = mask["ratio"]?.toFloatOrNull()?.coerceIn(0.05f, 1f) ?: 1f
                val square = mask["type"] == "rect"
                if (!square && ratio >= 0.99f) brush(null, 1f - fadeH) else brush(tipPng(generatedTip(square, ratio, fadeH)))
            }
            "gbr_brush", "png_brush", "abr_brush" -> {
                val file = definition["filename"]?.substringAfterLast('/') ?: throw BrushImportError(BrushProblem.NoTip)
                val data = tips[file] ?: embedded(preset, file) ?: throw BrushImportError(BrushProblem.NoTip)
                val inner = read(data, file, 1).firstOrNull() ?: throw BrushImportError(BrushProblem.NoTip)
                brush(inner.tip)
            }
            else -> throw BrushImportError(BrushProblem.Unsupported)
        }
    }

    private fun embedded(node: XmlNode, file: String): ByteArray? {
        if (node["filename"]?.substringAfterLast('/') == file && node.text.isNotBlank()) return runCatching { Base64.getMimeDecoder().decode(node.text.trim()) }.getOrNull()
        return node.children.firstNotNullOfOrNull { embedded(it, file) }
    }
}

private fun ByteArray.indexOfFrom(b: Byte, from: Int): Int {
    for (i in from until size) if (this[i] == b) return i
    return -1
}

private class Bytes(val b: ByteArray, var at: Int = 0) {
    private fun need(n: Int) { if (n < 0 || at + n > b.size) throw BrushImportError(BrushProblem.Damaged) }
    fun u8(): Int { need(1); return b[at++].toInt() and 255 }
    fun u16(): Int { need(2); return (u8() shl 8) or u8() }
    fun s32(): Int { need(4); return (u8() shl 24) or (u8() shl 16) or (u8() shl 8) or u8() }
    fun skip(n: Int) { need(n); at += n }
    fun bytes(n: Int): ByteArray { need(n); return b.copyOfRange(at, at + n).also { at += n } }
    fun utf16(chars: Int): String { if (chars !in 0..1024) throw BrushImportError(BrushProblem.Damaged); return String(bytes(chars * 2), Charsets.UTF_16BE).trimEnd('\u0000') }
}

internal fun pngText(bytes: ByteArray): Map<String, String> {
    val out = HashMap<String, String>()
    var at = 8
    fun int(i: Int) = (bytes[i].toInt() and 255 shl 24) or (bytes[i + 1].toInt() and 255 shl 16) or (bytes[i + 2].toInt() and 255 shl 8) or (bytes[i + 3].toInt() and 255)
    while (at + 12 <= bytes.size) {
        val length = int(at)
        val type = String(bytes, at + 4, 4, Charsets.US_ASCII)
        val start = at + 8
        if (length < 0 || start + length > bytes.size) break
        if (type == "tEXt" || type == "zTXt" || type == "iTXt") {
            val body = bytes.copyOfRange(start, start + length)
            val zero = body.indexOfFrom(0, 0)
            if (zero > 0) {
                val key = String(body, 0, zero, Charsets.ISO_8859_1)
                val text = runCatching {
                    when (type) {
                        "tEXt" -> String(body, zero + 1, body.size - zero - 1, Charsets.ISO_8859_1)
                        "zTXt" -> String(inflate(body.copyOfRange(zero + 2, body.size)), Charsets.ISO_8859_1)
                        else -> {
                            val compressed = body[zero + 1].toInt() != 0
                            val lang = body.indexOfFrom(0, zero + 3)
                            val translated = body.indexOfFrom(0, lang + 1)
                            val raw = body.copyOfRange(translated + 1, body.size)
                            String(if (compressed) inflate(raw) else raw, Charsets.UTF_8)
                        }
                    }
                }.getOrNull()
                if (text != null) out[key] = text
            }
        }
        if (type == "IEND") break
        at = start + length + 4
    }
    return out
}

private fun inflate(data: ByteArray): ByteArray {
    val inflater = Inflater()
    try {
        inflater.setInput(data)
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (!inflater.finished()) {
            val n = inflater.inflate(buffer)
            if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
            out.write(buffer, 0, n)
            if (out.size() > 8 shl 20) throw BrushImportError(BrushProblem.TooLarge)
        }
        return out.toByteArray()
    } finally {
        inflater.end()
    }
}

internal fun keyedArchive(bytes: ByteArray): Map<String, Any?> {
    val objects = BinaryPlist(bytes).root() as? Map<*, *> ?: return emptyMap()
    val list = objects["\$objects"] as? List<*> ?: return emptyMap()
    val top = (objects["\$top"] as? Map<*, *>)?.get("root") as? PlistUid ?: return emptyMap()
    val root = list.getOrNull(top.index) as? Map<*, *> ?: return emptyMap()
    fun resolve(value: Any?): Any? = when (value) {
        is PlistUid -> list.getOrNull(value.index).let { if (it is Map<*, *>) it["NS.string"] ?: it else it }.takeUnless { it == "\$null" }
        else -> value
    }
    return root.entries.associate { (k, v) -> k.toString() to resolve(v) }
}

internal class PlistUid(val index: Int)

private class BinaryPlist(val b: ByteArray) {
    private val offsetSize: Int
    private val refSize: Int
    private val count: Int
    private val top: Int
    private val table: Int
    private var budget = 200_000

    init {
        if (!b.startsWith("bplist00") || b.size < 40) throw BrushImportError(BrushProblem.Damaged)
        val t = b.size - 32
        offsetSize = b[t + 6].toInt() and 255
        refSize = b[t + 7].toInt() and 255
        count = number(t + 8, 8).toInt()
        top = number(t + 16, 8).toInt()
        table = number(t + 24, 8).toInt()
        if (offsetSize !in 1..8 || refSize !in 1..8 || count !in 1..1_000_000 || top !in 0 until count || table < 8 || table.toLong() + count.toLong() * offsetSize > b.size) throw BrushImportError(BrushProblem.Damaged)
    }

    private fun number(at: Int, size: Int): Long {
        if (at < 0 || at + size > b.size) throw BrushImportError(BrushProblem.Damaged)
        var v = 0L
        for (i in 0 until size) v = (v shl 8) or (b[at + i].toLong() and 255)
        return v
    }

    fun root(): Any? = obj(top, 0)

    private fun obj(index: Int, depth: Int): Any? {
        if (index !in 0 until count || depth > 32 || --budget < 0) throw BrushImportError(BrushProblem.Damaged)
        var at = number(table + index * offsetSize, offsetSize).toInt()
        val marker = b.getOrNull(at)?.toInt()?.and(255) ?: throw BrushImportError(BrushProblem.Damaged)
        at++
        val low = marker and 15
        fun length(): Int {
            if (low != 15) return low
            val head = b.getOrNull(at)?.toInt()?.and(255) ?: throw BrushImportError(BrushProblem.Damaged)
            val size = 1 shl (head and 15)
            val n = number(at + 1, size).toInt()
            at += 1 + size
            if (n < 0 || n > b.size) throw BrushImportError(BrushProblem.Damaged)
            return n
        }
        return when (marker shr 4) {
            0 -> when (marker) { 8 -> false; 9 -> true; else -> null }
            1 -> number(at, 1 shl low)
            2 -> if (low == 2) java.lang.Float.intBitsToFloat(number(at, 4).toInt()).toDouble() else java.lang.Double.longBitsToDouble(number(at, 8))
            3 -> java.lang.Double.longBitsToDouble(number(at, 8))
            4 -> { val n = length(); b.copyOfRange(at, (at + n).coerceAtMost(b.size)) }
            5 -> { val n = length(); String(b, at, n.coerceAtMost(b.size - at), Charsets.US_ASCII) }
            6 -> { val n = length(); String(b, at, (n * 2).coerceAtMost(b.size - at), Charsets.UTF_16BE) }
            8 -> PlistUid(number(at, low + 1).toInt())
            10, 12 -> { val n = length(); List(n) { obj(number(at + it * refSize, refSize).toInt(), depth + 1) } }
            13 -> {
                val n = length()
                (0 until n).associate { i -> obj(number(at + i * refSize, refSize).toInt(), depth + 1).toString() to obj(number(at + (n + i) * refSize, refSize).toInt(), depth + 1) }
            }
            else -> null
        }
    }
}

fun decodePicture(bytes: ByteArray): Picture? = runCatching {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / sample > 2048) sample *= 2
    val bitmap = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    Picture(bitmap.width, bitmap.height, pixels)
}.getOrNull()

private fun luminance(argb: Int) = ((argb shr 16 and 255) * 299 + (argb shr 8 and 255) * 587 + (argb and 255) * 114) / 1000

internal fun shapeMask(p: Picture): Gray {
    val alpha = IntArray(p.argb.size) { p.argb[it] ushr 24 }
    if (alpha.any { it < 250 }) return Gray(p.width, p.height, ByteArray(alpha.size) { alpha[it].toByte() })
    var border = 0L
    var n = 0
    for (x in 0 until p.width) { border += luminance(p.argb[x]) + luminance(p.argb[(p.height - 1) * p.width + x]); n += 2 }
    for (y in 0 until p.height) { border += luminance(p.argb[y * p.width]) + luminance(p.argb[y * p.width + p.width - 1]); n += 2 }
    val paperIsDark = border < 128L * n
    return Gray(p.width, p.height, ByteArray(alpha.size) { val l = luminance(p.argb[it]); (if (paperIsDark) l else 255 - l).toByte() })
}

internal fun textureMask(p: Picture): Gray {
    val translucent = p.argb.any { it ushr 24 < 250 }
    return Gray(p.width, p.height, ByteArray(p.argb.size) { (if (translucent) p.argb[it] ushr 24 else luminance(p.argb[it])).toByte() })
}

private fun scaled(g: Gray, x0: Int, y0: Int, w: Int, h: Int, side: Int): Gray {
    val scale = max(w, h).toFloat() / side
    if (scale <= 1f) return Gray(w, h, ByteArray(w * h) { g[x0 + it % w, y0 + it / w].toByte() })
    val ow = max(1, (w / scale).roundToInt())
    val oh = max(1, (h / scale).roundToInt())
    val out = ByteArray(ow * oh)
    for (oy in 0 until oh) for (ox in 0 until ow) {
        val ax = x0 + (ox * w / ow)
        val bx = x0 + max(ax - x0 + 1, (ox + 1) * w / ow)
        val ay = y0 + (oy * h / oh)
        val by = y0 + max(ay - y0 + 1, (oy + 1) * h / oh)
        var sum = 0L
        for (y in ay until by) for (x in ax until bx) sum += g[x, y]
        out[oy * ow + ox] = (sum / ((bx - ax) * (by - ay))).toInt().toByte()
    }
    return Gray(ow, oh, out)
}

internal fun tipPng(g: Gray): ByteArray? {
    var x0 = g.width
    var y0 = g.height
    var x1 = -1
    var y1 = -1
    for (y in 0 until g.height) for (x in 0 until g.width) if (g[x, y] > 2) { x0 = min(x0, x); y0 = min(y0, y); x1 = max(x1, x); y1 = max(y1, y) }
    if (x1 < 0) throw BrushImportError(BrushProblem.NoTip)
    val tip = scaled(g, x0, y0, x1 - x0 + 1, y1 - y0 + 1, TipSide)
    return whitePng(tip)
}

internal fun texturePng(g: Gray): ByteArray? {
    var lo = 255
    var hi = 0
    for (b in g.v) { val v = b.toInt() and 255; lo = min(lo, v); hi = max(hi, v) }
    if (hi - lo < 8) return null
    return whitePng(scaled(g, 0, 0, g.width, g.height, TipSide))
}

private fun whitePng(g: Gray): ByteArray {
    val rgba = ByteArray(g.width * g.height * 4)
    for (i in g.v.indices) {
        rgba[i * 4] = -1
        rgba[i * 4 + 1] = -1
        rgba[i * 4 + 2] = -1
        rgba[i * 4 + 3] = g.v[i]
    }
    return app.absentmotion.compat.png(g.width, g.height, rgba)
}

internal fun generatedTip(square: Boolean, ratio: Float, fade: Float): Gray {
    val side = 128
    val h = max(2, (side * ratio).roundToInt())
    val v = ByteArray(side * h)
    for (y in 0 until h) for (x in 0 until side) {
        val dx = (x + 0.5f) / side * 2 - 1
        val dy = (y + 0.5f) / h * 2 - 1
        val d = if (square) max(kotlin.math.abs(dx), kotlin.math.abs(dy)) else sqrt(dx * dx + dy * dy)
        val solid = 1f - fade
        val a = when { d >= 1f -> 0f; d <= solid -> 1f; else -> 1f - (d - solid) / (1f - solid).coerceAtLeast(1e-3f) }
        v[y * side + x] = (a * 255).roundToInt().toByte()
    }
    return Gray(side, h, v)
}
