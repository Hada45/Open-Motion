package app.absentmotion.tools.custom

import app.absentmotion.R
import app.absentmotion.i18n.UiText
import app.absentmotion.i18n.txt
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.Inflater

internal const val TOOL_API = 2
internal const val MAX_PACKAGE_BYTES = 2 shl 20
internal const val MAX_UNPACKED_BYTES = 4 shl 20
internal const val MAX_SOURCE_BYTES = 256 shl 10
internal const val MAX_WASM_BYTES = 1 shl 20
internal const val MAX_WASM_FILES = 4
internal const val MAX_LOGO_BYTES = 16 shl 10
internal const val MAX_FILES = 16
internal const val MAX_SIGNED_PACKAGE_BYTES = 100L shl 20
internal const val MAX_SIGNED_UNPACKED_BYTES = 160L shl 20
internal const val MAX_SIGNED_FILES = 400
internal const val MAX_SIGNED_WASM_BYTES = 16 shl 20
internal const val MAX_TEXT_FILE_BYTES = 256 shl 10
private const val MAX_RATIO = 100L
internal const val SIGNATURE_FILE = "signature.json"
internal const val LISTING_PREFIX = "AbsentMotion tool v2\n"
private val FixedFiles = setOf("tool.json", "main.js", "logo.svg", "README.md", "LICENSE", "LICENSE.txt", SIGNATURE_FILE)
internal val WasmName = Regex("[A-Za-z0-9_-][A-Za-z0-9._-]{0,58}\\.wasm")
internal val AudioName = Regex("[A-Za-z0-9_-][A-Za-z0-9._ -]{0,58}\\.(mp3|wav|ogg|m4a|flac|opus)", RegexOption.IGNORE_CASE)

internal fun allowedFile(name: String) = name in FixedFiles || WasmName.matches(name) || audioAsset(name)

internal fun audioAsset(name: String) = AudioName.matches(name) && !DeviceName.matches(name)

internal class ToolLimits(val packed: Long, val unpacked: Long, val files: Int, val wasm: Int) {
    companion object {
        val Unsigned = ToolLimits(MAX_PACKAGE_BYTES.toLong(), MAX_UNPACKED_BYTES.toLong(), MAX_FILES, MAX_WASM_BYTES)
        val Signed = ToolLimits(MAX_SIGNED_PACKAGE_BYTES, MAX_SIGNED_UNPACKED_BYTES, MAX_SIGNED_FILES, MAX_SIGNED_WASM_BYTES)
    }
}

class ToolBlob(val size: Long, val sha256: String, val file: java.io.File? = null, val bytes: ByteArray? = null) {
    fun open(): java.io.InputStream = bytes?.inputStream() ?: file!!.inputStream()
}

internal fun audioHeaderOk(name: String, head: ByteArray): Boolean {
    fun at(i: Int, text: String) = head.size >= i + text.length && text.indices.all { head[i + it] == text[it].code.toByte() }
    return when (name.substringAfterLast('.').lowercase()) {
        "mp3" -> at(0, "ID3") || head.size >= 2 && head[0] == 0xFF.toByte() && head[1].toInt() and 0xE0 == 0xE0
        "wav" -> at(0, "RIFF") && at(8, "WAVE")
        "ogg", "opus" -> at(0, "OggS")
        "m4a" -> at(4, "ftyp")
        "flac" -> at(0, "fLaC") || at(0, "ID3")
        else -> false
    }
}

class ToolProblem(val text: UiText) : Exception(text.id.toString() + " " + text.args.joinToString(" "))

internal fun problem(id: Int, vararg args: Any): Nothing = throw ToolProblem(txt(id, *args))

enum class Perm(val id: String, val sensitive: Boolean) {
    Media("media", false), Storage("storage", false), Project("project", true), Theme("theme", false), Haptics("haptics", false),
    Network("network", true), Download("download", true), Clipboard("clipboard", false), Save("save", false), Ai("ai", false)
}

data class ToolInput(
    val id: String, val type: String, val label: String, val options: List<String> = emptyList(),
    val default: Any? = null, val min: Double = 0.0, val max: Double = 100.0, val step: Double = 1.0,
)

data class ToolModelFile(val name: String, val url: String, val bytes: Long, val sha256: String)

data class ToolModel(val id: String, val name: String, val licence: String, val host: String, val files: List<ToolModelFile>, val scale: Int = 0) {
    val bytes: Long get() = files.sumOf { it.bytes }
    val param: ToolModelFile get() = files.first { it.name.endsWith(".param") }
    val bin: ToolModelFile get() = files.first { it.name.endsWith(".bin") }
}

data class ToolButton(val id: String, val label: String, val place: String, val kinds: Set<String>)

data class ToolManifest(
    val id: String, val name: String, val version: Long, val versionName: String, val api: Int, val minVersion: Int, val creator: String,
    val description: String, val where: Set<String>, val inputs: List<ToolInput>, val settings: List<ToolInput>, val buttons: List<ToolButton>,
    val badge: Boolean, val ticks: Boolean, val perms: Set<Perm>, val hosts: List<String>, val downloadMb: Int, val panel: Boolean = false,
    val run: String = "", val models: List<ToolModel> = emptyList(),
)

internal val FileTypes = setOf("video", "image", "audio", "media", "videos")
internal val InputTypes = FileTypes + setOf("number", "choice", "switch", "text", "colour")
internal val SettingTypes = setOf("number", "choice", "switch", "text", "colour")
internal val LayerKinds = setOf("text", "shape", "image", "video", "audio", "drawing", "camera", "model", "group", "light", "null")
private val IdPattern = Regex("[a-z0-9][a-z0-9._-]{0,63}")
private val FieldPattern = Regex("[A-Za-z][A-Za-z0-9_]{0,31}")
private val Colour = Regex("#[0-9A-Fa-f]{6}")
internal const val MAX_DOWNLOAD_MB = 200
internal const val MAX_MODELS = 3
internal const val MAX_MODEL_BYTES = 64L shl 20
internal const val MAX_PARAM_BYTES = 2L shl 20
internal const val MODELS_MIN_VERSION = 81
private val ModelId = Regex("[a-z0-9][a-z0-9_-]{0,31}")
private val Sha256 = Regex("[0-9a-f]{64}")
private const val MAX_BUTTONS = 8

private val Breaks = setOf(Character.FORMAT, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR).map { it.toInt() }

private fun plain(s: String, key: String): String = s.also { if (it.any { c -> c.isISOControl() || Character.getType(c) in Breaks }) problem(R.string.ctool_missing_field, key) }

private fun fields(json: JSONObject, key: String, types: Set<String>): List<ToolInput> {
    val list = json.optJSONArray(key) ?: JSONArray()
    if (list.length() > 24) problem(R.string.ctool_missing_field, key)
    val seen = HashSet<String>()
    return List(list.length()) { i ->
        val o = list.optJSONObject(i) ?: problem(R.string.ctool_missing_field, key)
        val id = o.optString("id")
        val type = o.optString("type")
        if (!FieldPattern.matches(id) || !seen.add(id) || type !in types) problem(R.string.ctool_missing_field, "$key.$id")
        val label = plain(o.optString("label", id).trim().take(60), "$key.$id")
        val options = o.optJSONArray("options")?.let { a -> List(a.length()) { plain(a.optString(it).take(60), "$key.$id") } }.orEmpty()
        if (type == "choice" && options.size !in 1..12) problem(R.string.ctool_missing_field, "$key.$id.options")
        val min = o.optDouble("min", 0.0)
        val max = o.optDouble("max", 100.0)
        val step = o.optDouble("step", 1.0)
        if (type == "number" && (!min.isFinite() || !max.isFinite() || min >= max || !(step > 0))) problem(R.string.ctool_missing_field, "$key.$id")
        val default = when (type) {
            "number" -> o.optDouble("default", min).let { if (it.isFinite()) it else min }.coerceIn(min, max)
            "choice" -> o.optInt("default", 0).coerceIn(0, options.size - 1)
            "switch" -> o.optBoolean("default", false)
            "text" -> plain(o.optString("default", "").take(500), "$key.$id")
            "colour" -> o.optString("default", "#FFFFFF").takeIf { Colour.matches(it) }?.uppercase() ?: problem(R.string.ctool_missing_field, "$key.$id")
            else -> null
        }
        ToolInput(id, type, label, options, default, min, max, step)
    }
}

private fun models(json: JSONObject): List<ToolModel> {
    val raw = json.opt("models") ?: return emptyList()
    val list = raw as? JSONArray ?: problem(R.string.ctool_missing_field, "models")
    if (list.length() > MAX_MODELS) problem(R.string.ctool_missing_field, "models")
    val seen = HashSet<String>()
    return List(list.length()) { i ->
        val o = list.optJSONObject(i) ?: problem(R.string.ctool_missing_field, "models")
        val id = o.optString("id")
        if (!ModelId.matches(id) || DeviceName.matches(id) || !seen.add(id)) problem(R.string.ctool_missing_field, "models.$id")
        val name = plain(o.optString("name").trim(), "models.$id.name")
        val licence = plain(o.optString("licence").trim(), "models.$id.licence")
        if (name.isEmpty() || name.length > 40 || licence.isEmpty() || licence.length > 80) problem(R.string.ctool_missing_field, "models.$id")
        val files = o.optJSONArray("files") ?: problem(R.string.ctool_missing_field, "models.$id.files")
        if (files.length() != 2) problem(R.string.ctool_missing_field, "models.$id.files")
        val parsed = List(2) { k ->
            val f = files.optJSONObject(k) ?: problem(R.string.ctool_missing_field, "models.$id.files")
            val file = f.optString("name")
            if (!safeName(file) || !(file.endsWith(".param") || file.endsWith(".bin"))) problem(R.string.ctool_missing_field, "models.$id.files.name")
            val url = f.optString("url")
            val bytes = f.optLong("bytes", -1)
            val sha = f.optString("sha256")
            if (bytes !in 1..(if (file.endsWith(".param")) MAX_PARAM_BYTES else MAX_MODEL_BYTES) || !Sha256.matches(sha)) problem(R.string.ctool_missing_field, "models.$id.files.$file")
            ToolModelFile(file, url, bytes, sha)
        }
        if (parsed.count { it.name.endsWith(".param") } != 1 || parsed.map { it.name.lowercase() }.distinct().size != 2 || parsed.sumOf { it.bytes } > MAX_MODEL_BYTES) problem(R.string.ctool_missing_field, "models.$id.files")
        val hosts = parsed.map { modelHost(it.url) ?: problem(R.string.ctool_bad_host, it.url.take(100)) }.distinct()
        if (hosts.size != 1) problem(R.string.ctool_missing_field, "models.$id.files.url")
        val scale = o.optInt("scale", 0)
        if (scale !in setOf(0, 2, 4)) problem(R.string.ctool_missing_field, "models.$id.scale")
        ToolModel(id, name, licence, hosts.single(), parsed, scale)
    }
}

internal fun parseManifest(text: String, appVersion: Int): ToolManifest {
    val json = runCatching { JSONObject(text) }.getOrNull() ?: problem(R.string.ctool_bad_manifest)
    fun str(key: String, max: Int, required: Boolean = true): String {
        val value = json.opt(key)
        if (value == null || value == JSONObject.NULL) return if (required) problem(R.string.ctool_missing_field, key) else ""
        val s = (value as? String)?.trim() ?: problem(R.string.ctool_missing_field, key)
        if (s.length > max || (required && s.isEmpty())) problem(R.string.ctool_missing_field, key)
        return plain(s, key)
    }
    val api = json.optInt("api", 0)
    val minVersion = json.optInt("minVersion", 0)
    if (api > TOOL_API || minVersion > appVersion) problem(R.string.ctool_too_new)
    if (api != TOOL_API) problem(R.string.ctool_missing_field, "api")
    val id = str("id", 64)
    if (!IdPattern.matches(id)) problem(R.string.ctool_missing_field, "id")
    val version = json.optLong("version", -1)
    if (version !in 1..999_999_999) problem(R.string.ctool_missing_field, "version")
    if (json.optString("logo", "") != "logo.svg") problem(R.string.ctool_missing_field, "logo")
    val inputs = fields(json, "inputs", InputTypes)
    val where = json.optJSONArray("where")?.let { a -> List(a.length()) { a.optString(it) }.toSet() } ?: if (inputs.isNotEmpty()) setOf("home") else emptySet()
    if (!where.all { it == "home" || it == "editor" }) problem(R.string.ctool_missing_field, "where")
    val perms = LinkedHashSet<Perm>()
    var hosts = emptyList<String>()
    var downloadMb = 0
    val asked = json.optJSONObject("permissions") ?: JSONObject()
    for (key in asked.keys()) {
        val perm = Perm.entries.firstOrNull { it.id == key } ?: problem(R.string.ctool_unknown_permission, key)
        val value = asked.get(key)
        if (value == false) continue
        perms += perm
        when (perm) {
            Perm.Network -> {
                val o = value as? JSONObject ?: problem(R.string.ctool_missing_field, "permissions.network")
                if (o.length() != 1 || !o.has("hosts")) problem(R.string.ctool_missing_field, "permissions.network")
                val list = o.optJSONArray("hosts") ?: JSONArray()
                hosts = List(list.length()) { list.optString(it).trim().lowercase() }.distinct()
                if (hosts.isEmpty() || hosts.size > 16) problem(R.string.ctool_missing_field, "permissions.network.hosts")
                hosts.forEach { h -> if (':' in h || allowedHost(h, false) == null) problem(R.string.ctool_bad_host, h) }
            }
            Perm.Download -> {
                downloadMb = if (value == true) 20 else (value as? JSONObject)?.optInt("maxMb", 20) ?: problem(R.string.ctool_missing_field, "permissions.download")
                if (downloadMb !in 1..MAX_DOWNLOAD_MB) problem(R.string.ctool_missing_field, "permissions.download.maxMb")
            }
            else -> if (value != true) problem(R.string.ctool_missing_field, "permissions.$key")
        }
    }
    if (Perm.Download in perms && Perm.Network !in perms) problem(R.string.ctool_missing_field, "permissions.network")
    val models = models(json)
    if (models.isNotEmpty() && Perm.Ai !in perms) problem(R.string.ctool_missing_field, "permissions.ai")
    if (models.isEmpty() && Perm.Ai in perms) problem(R.string.ctool_missing_field, "models")
    if (models.isNotEmpty() && minVersion < MODELS_MIN_VERSION) problem(R.string.ctool_missing_field, "minVersion")
    val buttonList = json.optJSONArray("buttons") ?: JSONArray()
    if (buttonList.length() > MAX_BUTTONS) problem(R.string.ctool_missing_field, "buttons")
    val buttonIds = HashSet<String>()
    val buttons = List(buttonList.length()) { i ->
        val o = buttonList.optJSONObject(i) ?: problem(R.string.ctool_missing_field, "buttons")
        val buttonId = o.optString("id")
        if (!FieldPattern.matches(buttonId) || !buttonIds.add(buttonId)) problem(R.string.ctool_missing_field, "buttons.$buttonId")
        val label = plain(o.optString("label", "").trim(), "buttons.$buttonId")
        if (label.isEmpty() || label.length > 24) problem(R.string.ctool_missing_field, "buttons.$buttonId.label")
        val place = o.optString("place", "layer")
        if (place != "layer") problem(R.string.ctool_missing_field, "buttons.$buttonId.place")
        val kinds = o.optJSONArray("kinds")?.let { a -> List(a.length()) { a.optString(it) }.toSet() }.orEmpty()
        if (!LayerKinds.containsAll(kinds)) problem(R.string.ctool_missing_field, "buttons.$buttonId.kinds")
        ToolButton(buttonId, label, place, kinds)
    }
    val badge = json.optBoolean("badge", false)
    val ticks = json.optBoolean("ticks", false)
    if (where.isEmpty() && buttons.isEmpty() && !ticks) problem(R.string.ctool_missing_field, "where")
    if (json.optString("main", "main.js") != "main.js") problem(R.string.ctool_missing_field, "main")
    val window = json.opt("window") ?: "page"
    if (window !in setOf("page", "panel")) problem(R.string.ctool_missing_field, "window")
    return ToolManifest(
        id, str("name", 40), version, str("versionName", 16, required = false).ifEmpty { version.toString() }, api, minVersion, str("creator", 40),
        str("description", 300, required = false), where, inputs, fields(json, "settings", SettingTypes), buttons, badge, ticks, perms, hosts, downloadMb,
        panel = window == "panel", run = str("run", 24, required = false), models = models,
    )
}

internal class ZipEntryInfo(val name: String, val method: Int, val flags: Int, val crc: Long, val packed: Long, val size: Long, val mode: Int, val offset: Long)

internal interface ZipData {
    val size: Long
    fun bytes(at: Long, count: Int): ByteArray
    fun stream(at: Long, count: Long): java.io.InputStream
}

internal class ZipBytes(private val zip: ByteArray) : ZipData {
    override val size: Long get() = zip.size.toLong()
    override fun bytes(at: Long, count: Int): ByteArray = if (at < 0 || count < 0 || at + count > zip.size) problem(R.string.ctool_bad_zip) else zip.copyOfRange(at.toInt(), at.toInt() + count)
    override fun stream(at: Long, count: Long): java.io.InputStream = if (at < 0 || count < 0 || at + count > zip.size) problem(R.string.ctool_bad_zip) else java.io.ByteArrayInputStream(zip, at.toInt(), count.toInt())
}

internal class ZipFile(private val file: java.io.File) : ZipData, java.io.Closeable {
    private val raf = java.io.RandomAccessFile(file, "r")
    override val size: Long = raf.length()
    override fun bytes(at: Long, count: Int): ByteArray {
        if (at < 0 || count < 0 || at + count > size) problem(R.string.ctool_bad_zip)
        return ByteArray(count).also { raf.seek(at); raf.readFully(it) }
    }
    override fun stream(at: Long, count: Long): java.io.InputStream {
        if (at < 0 || count < 0 || at + count > size) problem(R.string.ctool_bad_zip)
        val reader = java.io.RandomAccessFile(file, "r").apply { seek(at) }
        return object : java.io.InputStream() {
            private var left = count
            override fun read(): Int = if (left <= 0) -1 else reader.read().also { if (it >= 0) left-- }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (left <= 0) return -1
                val n = reader.read(b, off, minOf(len.toLong(), left).toInt())
                if (n > 0) left -= n
                return n
            }
            override fun close() = reader.close()
        }
    }
    override fun close() = raf.close()
}

private fun ByteArray.u16(at: Int) = (this[at].toInt() and 0xFF) or ((this[at + 1].toInt() and 0xFF) shl 8)
private fun ByteArray.u32(at: Int) = u16(at).toLong() or (u16(at + 2).toLong() shl 16)

internal fun zipEntries(zip: ByteArray): List<ZipEntryInfo> = zipEntries(ZipBytes(zip), ToolLimits.Unsigned)

internal fun zipEntries(zip: ZipData, limits: ToolLimits): List<ZipEntryInfo> {
    val bad = { problem(R.string.ctool_bad_zip) }
    if (zip.size < 22 || zip.size > limits.packed) bad()
    val tailStart = maxOf(0L, zip.size - 22 - 0xFFFF)
    val tail = zip.bytes(tailStart, (zip.size - tailStart).toInt())
    var end = -1
    for (i in tail.size - 22 downTo 0) {
        if (tail.u32(i) == 0x06054b50L && i + 22 + tail.u16(i + 20) == tail.size) { end = i; break }
    }
    if (end < 0) bad()
    val count = tail.u16(end + 10)
    if (tail.u16(end + 4) != 0 || tail.u16(end + 6) != 0 || tail.u16(end + 8) != count || count == 0 || count > limits.files) bad()
    val cenSize = tail.u32(end + 12)
    val cenAt = tail.u32(end + 16)
    val endAt = tailStart + end
    if (cenAt + cenSize != endAt || cenSize > (4 shl 20)) bad()
    val cen = zip.bytes(cenAt, cenSize.toInt())
    var at = 0
    return List(count) {
        if (at + 46 > cen.size || cen.u32(at) != 0x02014b50L) bad()
        val nameLength = cen.u16(at + 28)
        val extra = cen.u16(at + 30)
        val comment = cen.u16(at + 32)
        if (at + 46 + nameLength + extra + comment > cen.size) bad()
        val raw = cen.copyOfRange(at + 46, at + 46 + nameLength)
        val name = runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(raw)).toString() }.getOrNull() ?: bad()
        val entry = ZipEntryInfo(name, cen.u16(at + 10), cen.u16(at + 8), cen.u32(at + 16), cen.u32(at + 20), cen.u32(at + 24), (cen.u32(at + 38) ushr 16).toInt(), cen.u32(at + 42))
        at += 46 + nameLength + extra + comment
        entry
    }
}

internal class Unpacked(val files: Map<String, ByteArray>, val assets: Map<String, ToolBlob>, val packedBytes: Long)

internal fun unzipTool(zip: ByteArray): Map<String, ByteArray> {
    val unpacked = unpackTool(ZipBytes(zip), null, ToolLimits.Unsigned)
    val files = LinkedHashMap(unpacked.files)
    unpacked.assets.forEach { (name, blob) -> files[name] = blob.bytes!! }
    checkFiles(files)
    return files
}

private fun codeLimit(name: String, limits: ToolLimits): Long = when {
    name == "main.js" -> MAX_SOURCE_BYTES.toLong()
    name == "logo.svg" -> MAX_LOGO_BYTES.toLong()
    WasmName.matches(name) -> limits.wasm.toLong()
    else -> MAX_TEXT_FILE_BYTES.toLong()
}

internal fun unpackTool(zip: ZipData, staging: java.io.File?, limits: ToolLimits): Unpacked {
    val entries = zipEntries(zip, limits)
    val held = entries.filter { !audioAsset(it.name) }
    if (held.count { WasmName.matches(it.name) } > MAX_WASM_FILES ||
        held.sumOf { it.size } > MAX_SOURCE_BYTES + MAX_LOGO_BYTES + MAX_WASM_FILES.toLong() * limits.wasm + 4L * MAX_TEXT_FILE_BYTES) problem(R.string.ctool_too_big)
    val files = LinkedHashMap<String, ByteArray>()
    val assets = LinkedHashMap<String, ToolBlob>()
    var total = 0L
    val lower = HashSet<String>()
    try {
        for (e in entries) {
            val type = e.mode and 0xF000
            when {
                e.name.isEmpty() || e.name.length > 64 || e.name.contains('/') || e.name.contains('\\') || e.name.contains(':') || e.name.startsWith(".") || e.name.contains("..") ->
                    problem(R.string.ctool_bad_name, e.name)
                type == 0xA000 -> problem(R.string.ctool_link, e.name)
                type != 0 && type != 0x8000 -> problem(R.string.ctool_bad_name, e.name)
                !allowedFile(e.name) -> problem(R.string.ctool_extra_file, e.name)
                !lower.add(e.name.lowercase()) -> problem(R.string.ctool_duplicate, e.name)
                e.flags and 1 != 0 || e.method !in setOf(0, 8) || e.size > limits.unpacked || e.packed > limits.packed -> problem(R.string.ctool_bad_zip)
                !audioAsset(e.name) && e.size > codeLimit(e.name, limits) -> problem(R.string.ctool_too_big)
                e.method == 8 && e.size > e.packed * MAX_RATIO + 4096 -> problem(R.string.ctool_bad_zip)
            }
            val head = zip.bytes(e.offset, 30)
            if (head.u32(0) != 0x04034b50L) problem(R.string.ctool_bad_zip)
            val nameLength = head.u16(26)
            val start = e.offset + 30 + nameLength + head.u16(28)
            val described = head.u16(6) and 8 != 0
            if (head.u16(6) != e.flags || head.u16(8) != e.method ||
                !described && (head.u32(14) != e.crc || head.u32(18) != e.packed || head.u32(22) != e.size)) problem(R.string.ctool_bad_zip)
            if (!zip.bytes(e.offset + 30, nameLength).contentEquals(e.name.toByteArray(Charsets.UTF_8))) problem(R.string.ctool_bad_zip)
            if (start + e.packed > zip.size) problem(R.string.ctool_bad_zip)
            total += e.size
            if (total > limits.unpacked) problem(R.string.ctool_too_big)
            if (audioAsset(e.name)) assets[e.name] = extractAsset(zip, e, start, staging)
            else {
                val bytes = if (e.method == 0) zip.bytes(start, e.packed.toInt()) else inflate(zip.bytes(start, e.packed.toInt()), 0, e.packed.toInt(), e.size.toInt())
                if (bytes.size.toLong() != e.size || CRC32().apply { update(bytes) }.value != e.crc) problem(R.string.ctool_bad_zip)
                files[e.name] = bytes
            }
        }
    } catch (t: Throwable) {
        assets.values.forEach { it.file?.delete() }
        throw t
    }
    return Unpacked(files, assets, zip.size)
}

private fun extractAsset(zip: ZipData, e: ZipEntryInfo, start: Long, staging: java.io.File?): ToolBlob {
    val crc = CRC32()
    val digest = MessageDigest.getInstance("SHA-256")
    val head = java.io.ByteArrayOutputStream()
    val target = staging?.let { java.io.File(it, e.name) }
    val memory = if (target == null) java.io.ByteArrayOutputStream() else null
    var written = 0L
    try {
        (target?.outputStream() ?: memory!!).use { out ->
            val raw = zip.stream(start, e.packed)
            val inflater = if (e.method == 8) Inflater(true) else null
            val input = if (inflater != null) java.util.zip.InflaterInputStream(raw, inflater, 64 shl 10) else raw
            try {
                input.use {
                    val buffer = ByteArray(64 shl 10)
                    while (true) {
                        val n = it.read(buffer)
                        if (n < 0) break
                        written += n
                        if (written > e.size) problem(R.string.ctool_bad_zip)
                        if (head.size() < 16) head.write(buffer, 0, minOf(n, 16 - head.size()))
                        crc.update(buffer, 0, n)
                        digest.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                    }
                }
            } finally {
                inflater?.end()
            }
        }
        if (written != e.size || crc.value != e.crc) problem(R.string.ctool_bad_zip)
        if (!audioHeaderOk(e.name, head.toByteArray())) problem(R.string.ctool_bad_audio, e.name)
    } catch (t: Throwable) {
        target?.delete()
        if (t is java.util.zip.ZipException || t is java.io.EOFException) problem(R.string.ctool_bad_zip)
        throw t
    }
    val sha = digest.digest().joinToString("") { "%02x".format(it) }
    return ToolBlob(written, sha, target, memory?.toByteArray())
}

internal fun checkFiles(files: Map<String, ByteArray>, assets: Map<String, ToolBlob> = emptyMap(), limits: ToolLimits = ToolLimits.Unsigned, packed: Long = 0) {
    if ("tool.json" !in files || "main.js" !in files || "logo.svg" !in files) problem(R.string.ctool_missing_file)
    (files.keys + assets.keys).firstOrNull { !allowedFile(it) }?.let { problem(R.string.ctool_extra_file, it) }
    if (assets.keys.any { !audioAsset(it) } || assets.keys.any { it in files }) problem(R.string.ctool_bad_zip)
    if (files.getValue("main.js").size > MAX_SOURCE_BYTES || files.getValue("logo.svg").size > MAX_LOGO_BYTES) problem(R.string.ctool_too_big)
    val wasm = files.filterKeys { WasmName.matches(it) }
    val total = files.values.sumOf { it.size.toLong() } + assets.values.sumOf { it.size }
    if (wasm.size > MAX_WASM_FILES || wasm.values.any { it.size > limits.wasm } || total > limits.unpacked || packed > limits.packed || files.size + assets.size > limits.files) problem(R.string.ctool_too_big)
}

private fun inflate(zip: ByteArray, start: Int, packed: Int, size: Int): ByteArray {
    val inflater = Inflater(true)
    try {
        inflater.setInput(zip, start, packed)
        val out = ByteArray(size)
        var n = 0
        while (n < size) {
            val got = inflater.inflate(out, n, size - n)
            if (got == 0 && (inflater.finished() || inflater.needsInput() || inflater.needsDictionary())) break
            n += got
        }
        if (n != size || !inflater.finished() && inflater.inflate(ByteArray(1)) > 0) problem(R.string.ctool_bad_zip)
        return out
    } finally {
        inflater.end()
    }
}

internal fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

internal fun canonicalListing(files: Map<String, ByteArray>, assets: Map<String, ToolBlob> = emptyMap()): String = buildString {
    append(LISTING_PREFIX)
    val rows = files.filterKeys { it != SIGNATURE_FILE }.mapValues { (_, bytes) -> bytes.size.toLong() to sha256Hex(bytes) } + assets.mapValues { (_, blob) -> blob.size to blob.sha256 }
    rows.keys.sortedWith { a, b -> compareBytes(a.toByteArray(), b.toByteArray()) }.forEach { name ->
        val (size, sha) = rows.getValue(name)
        append(name).append('\t').append(size).append('\t').append(sha).append('\n')
    }
}

private fun compareBytes(a: ByteArray, b: ByteArray): Int {
    for (i in 0 until minOf(a.size, b.size)) {
        val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
        if (d != 0) return d
    }
    return a.size - b.size
}

internal fun packageHash(files: Map<String, ByteArray>, assets: Map<String, ToolBlob> = emptyMap()): String = sha256Hex(canonicalListing(files, assets).toByteArray(Charsets.UTF_8))
