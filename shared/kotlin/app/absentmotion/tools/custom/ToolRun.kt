package app.absentmotion.tools.custom

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.core.content.FileProvider
import app.absentmotion.R
import app.absentmotion.audio.AudioFx
import app.absentmotion.audio.Beats
import app.absentmotion.audio.FxKind
import app.absentmotion.audio.MAX_GAIN
import app.absentmotion.audio.PcmDecoder
import app.absentmotion.audio.audioEffects
import app.absentmotion.audio.fits
import app.absentmotion.audio.soundUri
import app.absentmotion.audio.withAudioEffects
import app.absentmotion.effects.EffectDefinition
import app.absentmotion.effects.EffectParam
import app.absentmotion.i18n.txt
import app.absentmotion.library.openableUri
import app.absentmotion.model.Layer
import app.absentmotion.model.XmlNode
import app.absentmotion.model.addEffect
import app.absentmotion.model.formatFloats
import app.absentmotion.model.takesEffects
import app.absentmotion.platform.scaledFrame
import app.absentmotion.tools.CompressLevel
import app.absentmotion.tools.Compressed
import app.absentmotion.tools.CustomChoice
import app.absentmotion.tools.CustomVideoSides
import app.absentmotion.tools.ExtractChoice
import app.absentmotion.tools.GifChoice
import app.absentmotion.tools.PickedMedia
import app.absentmotion.tools.PictureFormat
import app.absentmotion.tools.TrimRange
import app.absentmotion.tools.compressFolder
import app.absentmotion.tools.compressPicture
import app.absentmotion.tools.compressVideo
import app.absentmotion.tools.convertPicture
import app.absentmotion.tools.extractAudio
import app.absentmotion.tools.keyframeTimes
import app.absentmotion.tools.makeGif
import app.absentmotion.tools.mergeVideos
import app.absentmotion.tools.planGif
import app.absentmotion.tools.planMerge
import app.absentmotion.tools.planPicture
import app.absentmotion.tools.planTracks
import app.absentmotion.tools.planTrim
import app.absentmotion.tools.planVideo
import app.absentmotion.tools.readMergeClip
import app.absentmotion.tools.readPicked
import app.absentmotion.tools.soundTracks
import app.absentmotion.tools.trimVideo
import app.absentmotion.ui.editor.effects.blockedCategory
import app.absentmotion.ui.editor.effects.usable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import kotlin.math.roundToInt
import app.absentmotion.ai.argb

internal val HostCalls: Map<String, Perm?> = buildMap {
    listOf("progress", "status", "log").forEach { put(it, null) }
    listOf("info", "trim", "compress", "extractAudio", "gif", "merge", "convertImage", "stills", "frames", "encode", "keyframes", "beats", "upscale").forEach { put(it, Perm.Media) }
    listOf("assets", "asset").forEach { put(it, null) }
    listOf("ready", "info", "download", "upscale", "run").forEach { put("ai.$it", Perm.Ai) }
    put("fetch", Perm.Network)
    put("download", Perm.Download)
    listOf("get", "set", "remove", "keep", "file").forEach { put("storage.$it", Perm.Storage) }
    listOf("info", "layers", "keyframes", "addEffect", "addSoundEffect", "setVolume", "addMedia", "frame", "media").forEach { put("project.$it", Perm.Project) }
    put("clipboard.copy", Perm.Clipboard)
    put("save", Perm.Save)
    listOf("gradient", "clear").forEach { put("theme.$it", Perm.Theme) }
    put("haptics.play", Perm.Haptics)
    put("ui.badge", null)
    put("ui.toast", null)
}

class KeyChange(val layerId: Long, val property: String, val keys: List<Pair<Int, FloatArray>>)

class LayerChange(val path: List<Long>, val change: (Layer) -> Layer)

interface ToolProject {
    fun info(): Map<String, Any?>
    fun layers(groups: Boolean = false): List<Map<String, Any?>>
    fun effect(id: String): EffectDefinition? = null
    suspend fun commit(adds: List<Pair<File, Long>>, keys: List<KeyChange>, changes: List<LayerChange>)
    suspend fun frame(ms: Int?, out: File): Boolean = false
    fun media(): List<ProjectMedia> = emptyList()
}

class ProjectMedia(val uri: Uri, val name: String, val mime: String, val layers: List<Long>)

private val KeyProperties = mapOf("location" to 2, "rotation" to 1, "scale" to 2, "opacity" to 1)
private const val MAX_KEYS_PER_CALL = 4096
private const val MAX_KEYS_PER_RUN = 20_000
private const val MAX_LAYER_CHANGES = 20_000

private fun EffectParam.fromTool(raw: Any?): String = runCatching {
    fun number(v: Any?) = (v as Number).toDouble().coerceIn(min.toDouble(), max.toDouble())
    when (kind) {
        "float", "angle" -> format(number(raw))
        "choice" -> format(number(raw).roundToInt())
        "point", "wheel" -> format((raw as JSONArray).let { a -> JSONArray(List(if (kind == "point") 2 else 3) { number(a.get(it)) }) })
        "text" -> (raw as String).take(500)
        else -> format(raw)
    }
}.getOrElse { throw ToolStop("bad value for $id") }

class ToolOutput(val file: File, val mime: String, val video: Boolean) {
    fun compressed() = Compressed(file, mime, video)
}

data class ToolResult(val outputs: List<ToolOutput>, val text: String?, val log: List<String>)

internal class ToolFile(val uri: Uri, val file: File?, val name: String, val mime: String)

private const val MAX_HANDLES = 2000
private const val MAX_RESULTS = 200
private const val MAX_FETCHES = 100
private const val MAX_DOWNLOADS = 20

internal object AutoLimits {
    private val limits = mapOf("save" to (10 to "too many saves"), "fetch" to (60 to "too many requests"), "download" to (5 to "too many downloads"))
    private val taken = HashMap<String, ArrayDeque<Long>>()
    @Volatile var clock: () -> Long = System::currentTimeMillis

    @Synchronized
    fun take(tool: String, kind: String) {
        val (limit, message) = limits.getValue(kind)
        val now = clock()
        val list = taken.getOrPut("$tool/$kind") { ArrayDeque() }
        while (list.isNotEmpty() && now - list.first() > 60_000) list.removeFirst()
        if (list.size >= limit) throw ToolStop("$message a minute")
        list.addLast(now)
    }
}
private const val MAX_SAVES = 10
private const val MAX_FETCH_BYTES = 2 shl 20
private const val MAX_ANSWER_BYTES = 4 shl 20
private const val MAX_STORAGE_BYTES = 50L shl 20
private const val MAX_STORED_TEXT = 256 shl 10
private const val MAX_RUN_BYTES = 2L shl 30
private val SafeName = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,63}")
internal val DeviceName = Regex("(?i)(con|prn|aux|nul|com[0-9]|lpt[0-9])(\\..*)?")
private const val MAX_STORED_FILES = 1000
internal const val MAX_FRAMES = 600
private const val MAX_FILE_READ = 32L shl 20
internal const val TOOL_READ_FILE = -1
internal const val TOOL_WRITE_FILE = -2

private fun java.io.InputStream.readAtMost(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 shl 10)
    while (out.size() <= limit) {
        val n = read(buffer)
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}

internal fun turnedPixels(argb: IntArray, w: Int, h: Int, turn: Int): Triple<IntArray, Int, Int> = when (turn) {
    90 -> Triple(IntArray(w * h) { i -> argb[(h - 1 - i % h) * w + i / h] }, h, w)
    180 -> Triple(IntArray(w * h) { i -> argb[w * h - 1 - i] }, w, h)
    270 -> Triple(IntArray(w * h) { i -> argb[(i % h) * w + (w - 1 - i / h)] }, h, w)
    else -> Triple(argb, w, h)
}

internal fun safeName(name: String) = SafeName.matches(name) && !DeviceName.matches(name)

internal fun jsonOf(value: Any?): String = when (value) {
    null, Unit -> "null"
    is String -> JSONObject.quote(value)
    is Number -> if (value.toDouble().isFinite()) JSONObject.numberToString(value) else "null"
    else -> JSONArray(listOf(value)).toString().let { it.substring(1, it.length - 1) }
}

private fun mimeOf(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
    "mp4", "m4v" -> "video/mp4"
    "mov" -> "video/quicktime"
    "webm" -> "video/webm"
    "gif" -> "image/gif"
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "webp" -> "image/webp"
    "m4a" -> "audio/mp4"
    "mp3" -> "audio/mpeg"
    "wav" -> "audio/wav"
    "ogg", "opus" -> "audio/ogg"
    "flac" -> "audio/flac"
    "rgba" -> "application/x-rgba"
    "json" -> "application/json"
    "txt", "cube", "csv" -> "text/plain"
    else -> "application/octet-stream"
}

internal class ToolSession(
    private val context: Context,
    private val tool: InstalledTool,
    private val dataRoot: File,
    private val project: ToolProject?,
    private val progress: (Float) -> Unit,
    private val status: (String) -> Unit,
    private val automatic: Boolean = false,
    private val owner: Job? = null,
) {
    val allowed: Set<Perm> = tool.manifest.perms.intersect(tool.approvedPerms)
    val calls: List<String> = HostCalls.filter { (name, perm) -> (perm == null || perm in allowed) && (name != "ui.badge" || tool.manifest.badge) }.keys.toList()
    private val lazyHttp = lazy { ToolHttp(tool.manifest.hosts.filter { it in tool.approvedHosts }, false, stopped = { host.stop }) }
    private val http by lazyHttp

    fun abort() { if (lazyHttp.isInitialized()) http.abort() }

    private fun used(): Long = folder.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun budget(): Long = (MAX_RUN_BYTES - used()).also { if (it <= 0) throw ToolStop("the tool made too many files") }
    private val handles = LinkedHashMap<String, ToolFile>()
    private val inputs = HashSet<String>()
    private val picked = HashMap<String, PickedMedia>()
    val log = ArrayList<String>()
    private val adds = ArrayList<Pair<File, Long>>()
    private var fetches = 0
    private var downloads = 0
    private var saves = 0
    private var next = 0
    val folder: File = File(runsRoot(context), "${tool.key}-${System.nanoTime()}").apply { ActiveRuns += name; mkdirs() }
    private val store = File(dataRoot, tool.key)
    private val keyChanges = ArrayList<KeyChange>()
    private var keyCount = 0
    private val layerChanges = ArrayList<LayerChange>()
    @Volatile var current: Job? = null
    val host = ToolJsHost({ name -> if (WasmName.matches(name)) tool.file(name) else null }, { text -> if (log.size < 200) log += text.take(500) }, ::answer)

    private fun handleOf(file: ToolFile, input: Boolean = false): String {
        if (handles.size >= MAX_HANDLES) throw ToolStop("too many files")
        val id = "f" + (++next)
        handles[id] = file
        if (input) inputs += id
        return id
    }

    fun addInput(uri: Uri, name: String, mime: String): String = handleOf(ToolFile(uri, null, name, mime), input = true)

    private fun fileOf(value: Any?): ToolFile = (value as? String)?.let(handles::get) ?: throw ToolStop("not a file: ${value.toString().take(40)}")

    private fun made(result: Compressed): String {
        if (used() + result.file.length() > MAX_RUN_BYTES) { result.file.delete(); throw ToolStop("the tool made too many files") }
        val target = File(folder, "out${next + 1}." + result.file.extension.ifEmpty { "bin" })
        if (!result.file.renameTo(target)) { result.file.copyTo(target, overwrite = true); result.file.delete() }
        return handleOf(ToolFile(uriOf(target), target, target.name, result.mime))
    }

    private fun uriOf(file: File): Uri = runCatching { FileProvider.getUriForFile(context, "${context.packageName}.files", file) }.getOrElse { Uri.fromFile(file) }

    private fun <T> blocking(owner: Job? = null, block: suspend () -> T): T {
        val job = Job(owner)
        current = job
        if (host.stop) job.cancel()
        try {
            return runBlocking(job + Dispatchers.IO) { block() }
        } catch (e: CancellationException) {
            throw ToolStop("stopped")
        } finally {
            current = null
            job.cancel()
        }
    }

    private fun picked(handle: Any?): PickedMedia {
        val id = handle as? String ?: throw ToolStop("not a file")
        picked[id]?.let { return it }
        val file = fileOf(id)
        val media = blocking { readPicked(context, file.uri) } ?: throw ToolStop("could not read ${file.name}")
        picked[id] = media
        return media
    }

    private fun options(a: JSONArray, at: Int): JSONObject = a.opt(at) as? JSONObject ?: JSONObject()

    private fun ms(o: JSONObject, key: String, fallback: Long): Long {
        val v = o.optDouble(key, Double.NaN)
        return if (v.isFinite()) v.toLong() else fallback
    }

    private fun exchange(index: Int, raw: ByteArray): ByteArray = try {
        if (host.stop) throw ToolStop("stopped")
        if (index == TOOL_READ_FILE) {
            val f = fileOf(String(raw, Charsets.UTF_8))
            val bytes = f.file?.let { file -> if (file.length() > MAX_FILE_READ) throw ToolStop("the file is too big to read") else file.readBytes() }
                ?: context.contentResolver.openInputStream(f.uri)?.use { it.readAtMost(MAX_FILE_READ.toInt() + 1) }?.also { if (it.size > MAX_FILE_READ) throw ToolStop("the file is too big to read") }
                ?: throw ToolStop("could not read ${f.name}")
            byteArrayOf('R'.code.toByte()) + bytes
        } else {
            val zero = raw.indexOf(0)
            if (zero <= 0) throw ToolStop("bad file name")
            val name = String(raw, 0, zero, Charsets.UTF_8)
            if (!safeName(name) || name.length > 64) throw ToolStop("bad file name")
            val size = raw.size - zero - 1L
            fun starts(text: String, at: Int = 0) = size >= at + text.length && text.indices.all { raw[zero + 1 + at + it] == text[it].code.toByte() }
            val kind = name.substringAfterLast('.', "").lowercase()
            val fits = when (kind) {
                "rgba" -> true
                "png" -> size >= 8 && raw[zero + 1] == 0x89.toByte() && starts("PNG", 1)
                "wav" -> starts("RIFF") && starts("WAVE", 8)
                else -> false
            }
            if (!fits) throw ToolStop("writeFile makes .rgba frames, .png pictures or .wav sounds")
            if (used() + size > MAX_RUN_BYTES) throw ToolStop("the tool made too many files")
            val out = File(folder, "w${next + 1}-$name")
            out.outputStream().use { it.write(raw, zero + 1, size.toInt()) }
            if (runnable(out)) { out.delete(); throw ToolStop("this kind of file can't be made") }
            ("R" + handleOf(ToolFile(uriOf(out), out, out.name, mimeOf(name)))).toByteArray(Charsets.UTF_8)
        }
    } catch (e: ToolStop) {
        ("E" + e.message).toByteArray(Charsets.UTF_8)
    } catch (e: OutOfMemoryError) {
        "Eout of memory".toByteArray(Charsets.UTF_8)
    } catch (e: Exception) {
        ("E" + (e.message ?: e.javaClass.simpleName).take(300)).toByteArray(Charsets.UTF_8)
    }

    fun answer(index: Int, raw: ByteArray): ByteArray {
        if (index == TOOL_READ_FILE || index == TOOL_WRITE_FILE) return exchange(index, raw)
        val text = try {
            val name = calls.getOrNull(index) ?: throw ToolStop("unknown call")
            val need = HostCalls[name]
            if (need != null && need !in allowed) throw ToolStop("this tool did not ask for ${need.id}")
            if (host.stop) throw ToolStop("stopped")
            val args = JSONArray(String(raw, Charsets.UTF_8))
            "R" + jsonOf(dispatch(name, args))
        } catch (e: ToolStop) {
            "E" + e.message
        } catch (e: OutOfMemoryError) {
            "Eout of memory"
        } catch (e: Exception) {
            "E" + (e.message ?: e.javaClass.simpleName).take(300)
        }
        return text.toByteArray(Charsets.UTF_8).let { if (it.size <= MAX_ANSWER_BYTES) it else "Ethe answer is over 4 MB: ask for less at once, or for f32, rgba or png instead of numbers".toByteArray(Charsets.UTF_8) }
    }

    private fun dispatch(name: String, a: JSONArray): Any? = when (name) {
        "progress" -> { a.optDouble(0, 0.0).takeIf { it.isFinite() }?.let { progress(it.toFloat().coerceIn(0f, 1f)) }; null }
        "status" -> { status(a.optString(0).take(200)); null }
        "log" -> { if (log.size < 200) log += a.optString(0).take(500); null }
        "info" -> {
            val f = fileOf(a.opt(0))
            val p = picked(a.opt(0))
            mapOf("name" to f.name, "video" to p.source.video, "width" to p.source.width, "height" to p.source.height, "durationMs" to p.source.durationUs / 1000,
                "fps" to p.source.fps.toDouble(), "audio" to p.source.audio, "bytes" to p.source.bytes, "audioTracks" to if (p.source.audio) blocking { soundTracks(context, p.uri.toString()) }.size.coerceAtLeast(1) else 0)
        }
        "trim" -> {
            val p = picked(a.opt(0))
            val o = options(a, 1)
            val length = p.source.durationUs
            val from = ms(o, "from", 0).times(1000).coerceIn(0, length)
            val to = ms(o, "to", length / 1000).times(1000).coerceIn(from, length)
            if (to - from < 10_000) throw ToolStop("the part is too short")
            val keys = if (o.optBoolean("exact", true)) LongArray(0) else blocking { keyframeTimes(context, p.uri) }
            made(blocking { trimVideo(context, p, planTrim(TrimRange(from, to), keys, !o.optBoolean("exact", true)), progress) })
        }
        "compress" -> {
            val p = picked(a.opt(0))
            val o = options(a, 1)
            val mb = o.optInt("mb", 0)
            val side = o.optInt("side", 0)
            val choice = CustomChoice(
                size = CustomVideoSides.indexOfFirst { it == side }.coerceAtLeast(0), quality = o.optInt("quality", 1).coerceIn(0, 3), bySize = mb > 0,
                targetMb = mb.coerceIn(1, 4000), fps = o.optInt("fps", 0).coerceIn(0, 240), sound = o.optBoolean("sound", true), soundKbps = 128,
            )
            if (p.source.video) {
                val job = planVideo(p.source, CompressLevel.Custom, choice)
                if (!job.fits) throw ToolStop("the video cannot fit in ${mb} MB")
                made(blocking { compressVideo(context, p, job) { f, _ -> progress(f) } })
            } else made(blocking { compressPicture(context, p, planPicture(CompressLevel.Custom, choice)) })
        }
        "extractAudio" -> {
            val p = picked(a.opt(0))
            val o = options(a, 1)
            val number = o.optInt("track", 1)
            val tracks = if (number == 1) emptyList() else blocking { soundTracks(context, p.uri.toString()) }.filter { it.index == number - 1 }.ifEmpty { throw ToolStop("this video has no sound track $number") }
            made(blocking { extractAudio(context, p, planTracks(p.source, ExtractChoice(o.optBoolean("mp3", false), o.optInt("kbps", 128).coerceIn(64, 320)), tracks), progress) })
        }
        "gif" -> {
            val p = picked(a.opt(0))
            val o = options(a, 1)
            val length = p.source.durationUs
            val from = ms(o, "from", 0).times(1000).coerceIn(0, length)
            val to = ms(o, "to", minOf(length, 10_000_000) / 1000).times(1000).coerceIn(from, length)
            val turn = ((p.rotation % 360) + 360) % 360 / 90 * 90
            val job = planGif(p.source, turn, GifChoice(o.optInt("side", 480).coerceIn(64, 1080), o.optInt("fps", 15).coerceIn(1, 30)), TrimRange(from, to))
            made(blocking { makeGif(context, p, job, progress) })
        }
        "merge" -> {
            val list = a.optJSONArray(0) ?: throw ToolStop("merge needs a list of files")
            if (list.length() !in 2..50) throw ToolStop("merge needs 2 to 50 videos")
            val clips = List(list.length()) { i -> val f = fileOf(list.opt(i)); blocking { readMergeClip(context, f.uri) } ?: throw ToolStop("could not read ${f.name}") }
            if (clips.sumOf { it.picked.source.bytes } > budget()) throw ToolStop("the tool made too many files")
            made(blocking { mergeVideos(context, clips, planMerge(clips.map { it.facts }), progress) })
        }
        "convertImage" -> {
            val p = picked(a.opt(0))
            val to = PictureFormat.entries.firstOrNull { it.ext == a.optString(1).lowercase() } ?: throw ToolStop("unknown picture format")
            made(blocking { convertPicture(context, p, to, progress) })
        }
        "stills" -> {
            val f = fileOf(a.opt(0))
            val times = a.optJSONArray(1) ?: throw ToolStop("stills needs a list of times")
            if (times.length() > MAX_RESULTS) throw ToolStop("at most $MAX_RESULTS stills")
            val side = options(a, 2).optInt("side", 1080).coerceIn(64, 4096)
            budget()
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, Uri.parse(openableUri(f.uri.toString())))
                List(times.length()) { i ->
                    if (host.stop) throw ToolStop("stopped")
                    budget()
                    progress(i / times.length().toFloat())
                    val us = (times.optDouble(i, 0.0).takeIf { it.isFinite() } ?: 0.0).times(1000).toLong().coerceAtLeast(0)
                    val frame: Bitmap = retriever.scaledFrame(us, MediaMetadataRetriever.OPTION_CLOSEST, side, side) ?: throw ToolStop("could not read a picture at ${us / 1000} ms")
                    val out = File(folder, "still${next + 1}.png")
                    try { out.outputStream().use { check(frame.compress(Bitmap.CompressFormat.PNG, 100, it)) } } finally { frame.recycle() }
                    handleOf(ToolFile(uriOf(out), out, out.name, "image/png"))
                }
            } finally {
                retriever.release()
            }
        }
        "upscale" -> {
            if (!app.absentmotion.platform.PlatformFeatures.ai || !app.absentmotion.Tier.has(app.absentmotion.Feature.AiEnhance) || app.absentmotion.Tier.risk(app.absentmotion.Feature.AiEnhance) != null)
                throw ToolStop("AI upscaling isn't available on this device")
            val p = picked(a.opt(0))
            if (p.source.video) throw ToolStop("upscale takes a picture")
            val o = options(a, 1)
            val chosen = app.absentmotion.ai.EnhanceOptions(if (o.optInt("scale", 2) >= 4) app.absentmotion.ai.EnhanceMode.Upscale4 else app.absentmotion.ai.EnhanceMode.Upscale2, cartoon = o.optBoolean("anime", false))
            if (!app.absentmotion.ai.imageFits(p.source.width, p.source.height, chosen)) throw ToolStop("the picture is too big to upscale")
            blocking { for (model in chosen.models) if (!model.installed(context)) model.download(context) { progress(it * 0.1f) } }
            val declaration = app.absentmotion.model.MediaDeclaration(app.absentmotion.model.XmlNode("media", mapOf("uri" to p.uri.toString(), "width" to "${p.source.width}", "height" to "${p.source.height}", "orientation" to "${p.rotation}")))
            val out = blocking { app.absentmotion.ai.AiEnhance.image(context, p.uri.toString(), declaration, chosen, { f, _ -> progress(0.1f + f * 0.9f) }, upright = true) }
            made(Compressed(out.file, "image/png", false))
        }
        "ai.ready" -> ToolModels.installed(dataRoot, tool, aiModel(a.opt(0)))
        "ai.info" -> aiInfo(aiModel(a.opt(0)))
        "ai.download" -> aiDownload(aiModel(a.opt(0)))
        "ai.upscale" -> aiUpscale(aiModel(a.opt(0)), a.opt(1), options(a, 2))
        "ai.run" -> aiRun(aiModel(a.opt(0)), a.opt(1), options(a, 2))
        "keyframes" -> blocking { keyframeTimes(context, fileOf(a.opt(0)).uri) }.map { it / 1000 }
        "beats" -> {
            val f = fileOf(a.opt(0))
            blocking { withContext(Dispatchers.IO) { fileBeats(context, f.uri) } }.map { Math.round(it) }
        }
        "fetch" -> {
            if (++fetches > MAX_FETCHES) throw ToolStop("too many requests")
            if (automatic) AutoLimits.take(tool.key, "fetch")
            val body = http.text(a.optString(0), MAX_FETCH_BYTES)
            if (options(a, 1).optString("as") == "json") JSONTokener(body).nextValue().also { if (it is String) throw ToolStop("not JSON") } else body
        }
        "download" -> {
            if (++downloads > MAX_DOWNLOADS) throw ToolStop("too many downloads")
            if (automatic) AutoLimits.take(tool.key, "download")
            val requested = options(a, 1).optString("name").takeIf { safeName(it) } ?: "download${downloads}"
            val out = File(folder, "d${downloads}-$requested")
            http.file(a.optString(0), minOf(tool.manifest.downloadMb.toLong() shl 20, budget()), out)
            handleOf(ToolFile(uriOf(out), out, requested, mimeOf(requested)))
        }
        "storage.get" -> storedText(a.optString(0)).takeIf { it.isFile }?.readText()
        "storage.set" -> {
            val value = a.optString(1)
            if (value.length > MAX_STORED_TEXT) throw ToolStop("too much to keep")
            val file = storedText(a.optString(0))
            room(value.length.toLong() - (if (file.isFile) file.length() else 0))
            file.writeText(value)
            null
        }
        "storage.remove" -> { storedText(a.optString(0)).delete(); null }
        "storage.keep" -> {
            val f = fileOf(a.opt(0))
            val source = f.file ?: throw ToolStop("only files the tool made or downloaded can be kept")
            val target = storedFile(a.optString(1))
            room(source.length() - (if (target.isFile) target.length() else 0))
            source.copyTo(target, overwrite = true)
            null
        }
        "storage.file" -> {
            val file = storedFile(a.optString(0))
            if (!file.isFile) null else {
                if (file.length() > budget()) throw ToolStop("the tool made too many files")
                val copy = File(folder, "kept${next + 1}-${file.name}")
                file.copyTo(copy, overwrite = true)
                handleOf(ToolFile(uriOf(copy), copy, file.name, mimeOf(file.name)))
            }
        }
        "project.layers" -> (project ?: throw ToolStop("open a project to use this tool")).layers(options(a, 0).optBoolean("groups"))
        "project.info" -> (project ?: throw ToolStop("open a project to use this tool")).info()
        "project.keyframes" -> {
            if (project == null) throw ToolStop("open a project to use this tool")
            val layer = a.optString(0).toLongOrNull() ?: throw ToolStop("not a layer: ${a.optString(0).take(40)}")
            val property = a.optString(1)
            val width = KeyProperties[property] ?: throw ToolStop("unknown property: ${property.take(40)}")
            val list = a.optJSONArray(2) ?: throw ToolStop("keyframes needs a list of [ms, value]")
            if (list.length() > MAX_KEYS_PER_CALL || keyCount + list.length() > MAX_KEYS_PER_RUN) throw ToolStop("too many keyframes")
            val keys = List(list.length()) { i ->
                val pair = list.optJSONArray(i) ?: throw ToolStop("keyframes needs a list of [ms, value]")
                val ms = pair.optDouble(0, Double.NaN).takeIf { it.isFinite() && it >= 0 && it <= Int.MAX_VALUE } ?: throw ToolStop("bad time")
                val raw = pair.opt(1)
                val values = when (raw) {
                    is Number -> doubleArrayOf(raw.toDouble())
                    is JSONArray -> DoubleArray(raw.length()) { raw.optDouble(it, Double.NaN) }
                    else -> throw ToolStop("bad value")
                }
                if (values.size != width || values.any { !it.isFinite() || kotlin.math.abs(it) > 1e7 }) throw ToolStop("bad value for $property")
                ms.toInt() to FloatArray(width) { values[it].toFloat() }
            }
            keyCount += keys.size
            keyChanges += KeyChange(layer, property, keys)
            null
        }
        "project.addEffect" -> {
            val id = a.optString(1)
            val effect = (project ?: throw ToolStop("open a project to use this tool")).effect(id) ?: throw ToolStop("no effect called ${id.take(60)}")
            val asked = options(a, 2)
            val values = asked.keys().asSequence().associateWith { key ->
                (effect.params.firstOrNull { it.id == key } ?: throw ToolStop("$id has no setting called ${key.take(40)}")).fromTool(asked.get(key))
            }
            val node = effect.instance().let { made -> made.copy(children = made.children.map { p -> values[p["name"]]?.let { p.with("value", it) } ?: p }) }
            change(a) { layer -> if (layer.takesEffects && effect.usable(blockedCategory(layer), layer.kind)) layer.addEffect(node) else layer }
        }
        "project.addSoundEffect" -> {
            val id = a.optString(1)
            val kind = FxKind.entries.firstOrNull { it.xml == id } ?: throw ToolStop("no sound effect called ${id.take(60)}")
            val asked = options(a, 2)
            val fx = asked.keys().asSequence().fold(AudioFx.of(kind)) { fx, key ->
                val value = asked.optDouble(key, Double.NaN).takeIf { it.isFinite() }?.toFloat() ?: throw ToolStop("bad value for ${key.take(40)}")
                if (key == "mix") fx.withMix(value) else fx.with(kind.params.firstOrNull { it.key == key } ?: throw ToolStop("$id has no setting called ${key.take(40)}"), value)
            }
            change(a) { layer -> if (layer.soundUri != null && layer.audioEffects.fits(kind)) layer.withAudioEffects(layer.audioEffects + fx) else layer }
        }
        "project.setVolume" -> {
            val volume = a.optDouble(1, Double.NaN).takeIf { it.isFinite() } ?: throw ToolStop("bad volume")
            val gain = XmlNode("gain", mapOf("value" to formatFloats(floatArrayOf(volume.coerceIn(0.0, MAX_GAIN.toDouble()).toFloat()))))
            change(a) { layer -> if (layer.soundUri != null) layer.copy(node = layer.node.withChild("gain", gain)) else layer }
        }
        "theme.gradient" -> {
            val list = a.optJSONArray(0) ?: throw ToolStop("gradient needs 2 to 4 colours")
            val colours = List(list.length()) { list.optString(it) }
            val angle = a.optDouble(1, 90.0)
            if (colours.size !in 2..4 || colours.any { !Regex("#[0-9A-Fa-f]{6}").matches(it) } || !angle.isFinite()) throw ToolStop("gradient needs 2 to 4 colours like #12AB34")
            ToolEffects.setBackdrop(context, Backdrop(tool.key, colours.map { it.uppercase() }, ((angle % 360) + 360) % 360))
            null
        }
        "theme.clear" -> { ToolEffects.clearBackdrop(context, tool.key); null }
        "haptics.play" -> ToolEffects.haptic(a.optString(0))
        "ui.toast" -> { ToolEffects.toast(tool.key, a.optString(0).take(80).filter { !it.isISOControl() }); null }
        "ui.badge" -> { ToolEffects.badge(tool.key, a.optString(0).take(24).filter { !it.isISOControl() }); null }
        "project.addMedia" -> {
            if (project == null) throw ToolStop("open a project to use this tool")
            val f = fileOf(a.opt(0))
            val file = f.file ?: throw ToolStop("only files the tool made, downloaded or carries can be added")
            if (f.mime == "application/x-rgba") throw ToolStop("turn raw frames into a video with am.encode first")
            if (adds.size >= MAX_RESULTS) throw ToolStop("too many files")
            adds += file to ms(options(a, 1), "at", 0).coerceAtLeast(0)
            null
        }
        "project.media" -> (project ?: throw ToolStop("open a project to use this tool")).media().take(MAX_RESULTS).map { m ->
            mapOf("file" to handleOf(ToolFile(m.uri, null, m.name, m.mime), input = true), "name" to m.name, "kind" to m.mime.substringBefore('/'), "layers" to m.layers)
        }
        "assets" -> tool.assets
        "asset" -> {
            val name = a.optString(0)
            val file = tool.asset(name) ?: throw ToolStop("this tool has no sound called ${name.take(60)}")
            handleOf(ToolFile(uriOf(file), file, file.name, mimeOf(file.name)), input = true)
        }
        "frames" -> frames(fileOf(a.opt(0)), options(a, 1))
        "encode" -> encode(a.optJSONArray(0) ?: throw ToolStop("encode needs a list of pictures"), options(a, 1))
        "project.frame" -> {
            val p = project ?: throw ToolStop("open a project to use this tool")
            val o = options(a, 0)
            val out = File(folder, "frame${next + 1}.png")
            val ok = blocking { p.frame(if (o.has("ms")) ms(o, "ms", 0).coerceIn(0, Int.MAX_VALUE.toLong()).toInt() else null, out) }
            if (!ok || !out.isFile) throw ToolStop("could not render the frame")
            if (used() > MAX_RUN_BYTES) { out.delete(); throw ToolStop("the tool made too many files") }
            handleOf(ToolFile(uriOf(out), out, out.name, "image/png"))
        }
        "clipboard.copy" -> {
            val f = fileOf(a.opt(0))
            val file = f.file ?: throw ToolStop("only pictures the tool made can be copied")
            if (!f.mime.startsWith("image/")) throw ToolStop("clipboard.copy takes a picture")
            blocking { app.absentmotion.platform.copyPictureToClipboard(context, file) }
        }
        "save" -> {
            val f = fileOf(a.opt(0))
            val file = f.file ?: throw ToolStop("only files the tool made can be saved")
            if (f.mime == "application/octet-stream" || runnable(file)) throw ToolStop("this kind of file can't be saved")
            if (++saves > MAX_SAVES) throw ToolStop("too many saves")
            if (automatic) AutoLimits.take(tool.key, "save")
            blocking { app.absentmotion.tools.saveToGallery(context, Compressed(file, f.mime, f.mime.startsWith("video/"))) }
        }
        else -> throw ToolStop("unknown call")
    }

    private val verified = HashSet<String>()

    private fun aiModel(id: Any?): ToolModel = tool.manifest.models.firstOrNull { it.id == id } ?: throw ToolStop("this tool has no model called ${id.toString().take(40)}")

    private fun aiSupported(): Boolean = toolAiUnavailable(context) == null

    private fun aiReady(model: ToolModel) {
        if (!aiSupported()) throw ToolStop("AI isn't available on this device")
        if (!ToolModels.installed(dataRoot, tool, model)) throw ToolStop("the model ${model.id} is not downloaded: call am.ai.download first")
        if (verified.add(model.id)) ToolModels.verify(dataRoot, tool, model)
    }

    private fun aiInfo(model: ToolModel): Map<String, Any?> {
        val ready = ToolModels.installed(dataRoot, tool, model)
        val graph = if (ready) ToolModels.graph(dataRoot, tool, model) else null
        return mapOf("name" to model.name, "licence" to model.licence, "host" to model.host, "bytes" to model.bytes, "ready" to ready, "supported" to aiSupported(),
            "inputs" to graph?.inputs, "outputs" to graph?.outputs)
    }

    private fun aiDownload(model: ToolModel): Boolean {
        if (!aiSupported()) throw ToolStop("AI isn't available on this device")
        if (!ToolModels.installed(dataRoot, tool, model)) {
            status(app.absentmotion.i18n.AppText.get(R.string.ctool_ai_downloading, model.name))
            if (ToolModels.refused(tool, model)) throw ToolStop("the AI model could not be downloaded twice: open this tool's page in Home > Tools and try again")
        }
        try {
            blocking(owner) { ToolModels.download(dataRoot, tool, model) { progress(it) } }
            verified.add(model.id)
            ToolModels.verify(dataRoot, tool, model)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!host.stop && owner?.isActive != false) ToolModels.failed(tool, model)
            throw e
        }
        return true
    }

    private fun aiUpscale(model: ToolModel, picture: Any?, o: JSONObject): String {
        val netScale = model.scale.takeIf { it > 0 } ?: throw ToolStop("this model has no scale in tool.json")
        aiReady(model)
        val p = picked(picture)
        if (p.source.video) throw ToolStop("upscale takes a picture")
        val scale = o.optInt("scale", netScale)
        val mode = when (scale) {
            1 -> app.absentmotion.ai.EnhanceMode.Sharpen
            2 -> app.absentmotion.ai.EnhanceMode.Upscale2
            4 -> app.absentmotion.ai.EnhanceMode.Upscale4
            else -> throw ToolStop("scale must be 1, 2 or 4")
        }
        if (netScale % scale != 0) throw ToolStop("this model makes pictures ${netScale}x larger, scale can be ${if (netScale == 4) "1, 2 or 4" else "1 or 2"}")
        val chosen = app.absentmotion.ai.EnhanceOptions(mode)
        if (!app.absentmotion.ai.imageFits(p.source.width, p.source.height, chosen)) throw ToolStop("the picture is too big for this scale")
        if (ToolModels.graph(dataRoot, tool, model) == null) throw ToolStop(app.absentmotion.i18n.AppText.get(R.string.ai_model_failed))
        val declaration = app.absentmotion.model.MediaDeclaration(XmlNode("media", mapOf("uri" to p.uri.toString(), "width" to "${p.source.width}", "height" to "${p.source.height}", "orientation" to "${p.rotation}")))
        val out = blocking(owner) { ToolModels.running.withLock { app.absentmotion.ai.AiEnhance.image(context, p.uri.toString(), declaration, chosen, { f, _ -> progress(f) }, upright = true) { ToolModels.open(dataRoot, tool, model, netScale) } } }
        return made(Compressed(out.file, "image/png", false))
    }

    private fun aiRun(model: ToolModel, given: Any?, o: JSONObject): List<Map<String, Any?>> {
        aiReady(model)
        val graph = ToolModels.graph(dataRoot, tool, model) ?: throw ToolStop(app.absentmotion.i18n.AppText.get(R.string.ai_model_failed))
        val values = when (given) {
            is JSONArray -> {
                if (given.length() != graph.inputs.size) throw ToolStop("this model takes ${graph.inputs.size} inputs: ${graph.inputs.joinToString()}")
                List(given.length()) { given.opt(it) }
            }
            is JSONObject -> {
                val extra = given.keys().asSequence().filter { it !in graph.inputs }.toList()
                if (extra.isNotEmpty() || graph.inputs.any { !given.has(it) }) throw ToolStop("this model takes the inputs ${graph.inputs.joinToString()}")
                graph.inputs.map { given.get(it) }
            }
            else -> throw ToolStop("inputs must be a list or an object with the names ${graph.inputs.joinToString()}")
        }
        val pad = if (o.has("pad")) o.optInt("pad", 0).also { if (it !in 1..128) throw ToolStop("pad must be 1 to 128") } else 0
        var numbers = 0L
        val made = values.mapIndexed { i, v ->
            aiInput(v, graph.inputs[i]).also { numbers += it.data.size; if (numbers > MAX_AI_FLOATS) throw ToolStop("the inputs are too big") }
        }
        val flat = values.map { it is Number || it is JSONArray }
        val first = if (pad > 0) made.filterIndexed { i, _ -> !flat[i] }.firstOrNull() else null
        val tensors = if (pad > 0) made.mapIndexed { i, t -> if (flat[i]) t else aiPadded(t, pad) } else made
        val padded = first?.let { aiPadded(it, pad) }
        if (tensors.sumOf { it.data.size.toLong() } > MAX_AI_FLOATS) throw ToolStop("the inputs are too big")
        if (aiTooBig(tensors.maxOf { if (it.h > 1) it.w.toLong() * it.h else 0L }, app.absentmotion.ai.aiRam(context))) throw ToolStop("the pictures are too big for this device's memory: use smaller frames")
        val room = (tensors.sumOf { it.data.size.toLong() } * 4).coerceIn(1L shl 20, MAX_AI_FLOATS.toLong()).toInt()
        val outs = blocking(owner) { ToolModels.running.withLock { ToolModels.open(dataRoot, tool, model).use { it.forward(tensors, graph.outputs.size, room, MAX_AI_FLOATS, planes = true) } } }
        val specs = o.optJSONArray("outputs")
        return outs.mapIndexed { i, t -> aiOutput(if (first != null && padded != null && t.w == padded.w && t.h == padded.h) aiCropped(t, first.w, first.h) else t, specs?.optJSONObject(i)) }
    }

    private fun aiInput(value: Any?, name: String): app.absentmotion.ai.Tensor = when (value) {
        is Number -> app.absentmotion.ai.Tensor(floatArrayOf(value.toDouble().takeIf { it.isFinite() }?.toFloat() ?: throw ToolStop("bad number for $name")), 1)
        is JSONArray -> {
            if (value.length() !in 1..MAX_AI_NUMBERS) throw ToolStop("$name takes 1 to $MAX_AI_NUMBERS numbers")
            app.absentmotion.ai.Tensor(FloatArray(value.length()) { i -> value.optDouble(i, Double.NaN).takeIf { it.isFinite() }?.toFloat() ?: throw ToolStop("bad number in $name") }, value.length())
        }
        is String -> aiPicture(value, JSONObject(), name)
        is JSONObject -> if (value.has("fill")) {
            val w = value.optInt("width", 0)
            val h = value.optInt("height", 0)
            val c = value.optInt("channels", 1)
            val fill = value.optDouble("fill", Double.NaN).takeIf { it.isFinite() }?.toFloat() ?: throw ToolStop("bad fill for $name")
            if (w !in 1..4096 || h !in 1..4096 || c !in 1..4 || w.toLong() * h * c > MAX_AI_FLOATS) throw ToolStop("$name needs {fill, width, height, channels} with sensible sizes")
            app.absentmotion.ai.Tensor(FloatArray(w * h * c) { fill }, w, h, c)
        } else aiPicture(value.opt("file"), value, name)
        else -> throw ToolStop("bad input $name")
    }

    private fun aiPicture(handle: Any?, o: JSONObject, name: String): app.absentmotion.ai.Tensor {
        val f = fileOf(handle)
        val channels = o.optInt("channels", 3)
        val range = o.optDouble("range", 1.0).toFloat()
        if (channels !in setOf(1, 3, 4) || range != 1f && range != 255f) throw ToolStop("$name: channels must be 1, 3 or 4 and range 1 or 255")
        val w = o.optInt("width", 0)
        val h = o.optInt("height", 0)
        fun sized() { if (w !in 1..4096 || h !in 1..4096) throw ToolStop("$name needs {file, width, height} for ${f.name}") }
        return when {
            f.name.endsWith(".f32") -> {
                sized()
                val file = f.file ?: throw ToolStop("not a float file")
                if (file.length() != w.toLong() * h * channels * 4 || w.toLong() * h * channels > MAX_AI_FLOATS) throw ToolStop("${f.name} is not ${w}x${h}x$channels floats")
                app.absentmotion.ai.Tensor(aiFloats(file.readBytes()), w, h, channels)
            }
            f.mime == "application/x-rgba" -> {
                sized()
                val file = f.file ?: throw ToolStop("not a raw frame")
                if (file.length() != w.toLong() * h * 4 || w.toLong() * h > MAX_AI_PICTURE_PIXELS) throw ToolStop("${f.name} is not ${w}x$h")
                val bytes = file.readBytes()
                aiPixels(IntArray(w * h) { i -> ((bytes[i * 4 + 3].toInt() and 0xFF) shl 24) or ((bytes[i * 4].toInt() and 0xFF) shl 16) or ((bytes[i * 4 + 1].toInt() and 0xFF) shl 8) or (bytes[i * 4 + 2].toInt() and 0xFF) }, w, h, channels, range)
            }
            else -> {
                val p = picked(handle)
                if (p.source.video) throw ToolStop("$name needs a picture")
                if (p.source.width.toLong() * p.source.height > MAX_AI_PICTURE_PIXELS) throw ToolStop("the picture is too big for this model")
                val bitmap = app.absentmotion.media.decodePicture(context.contentResolver, p.uri, maxOf(p.source.width, p.source.height), keepOutOfMemory = true) ?: throw ToolStop("could not read ${f.name}")
                val argb = IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }
                val (pixels, width, height) = turnedPixels(argb, bitmap.width, bitmap.height, ((p.rotation % 360) + 360) % 360 / 90 * 90)
                bitmap.recycle()
                aiPixels(pixels, width, height, channels, range)
            }
        }
    }

    private fun aiOutput(t: app.absentmotion.ai.Tensor, spec: JSONObject?): Map<String, Any?> {
        val kind = spec?.optString("as", "")?.ifEmpty { null } ?: if (t.c in setOf(1, 3, 4) && t.h > 1) "png" else "numbers"
        val range = spec?.optDouble("range", 1.0)?.toFloat() ?: 1f
        if (range != 1f && range != 255f) throw ToolStop("range must be 1 or 255")
        val shape = mapOf("width" to t.w, "height" to t.h, "channels" to t.c)
        if (kind == "numbers") {
            if (t.data.size > MAX_AI_NUMBERS) throw ToolStop("this output has ${t.data.size} numbers, ask for png, rgba or f32")
            return shape + ("values" to t.data.map { v -> v.toDouble().takeIf { it.isFinite() } })
        }
        if (kind !in setOf("png", "rgba", "f32") || (kind != "f32" && t.c !in setOf(1, 3, 4))) throw ToolStop("an output can be png or rgba (1, 3 or 4 channels), f32 or numbers")
        budget()
        val out = File(folder, "ai${next + 1}.$kind")
        if (kind == "f32") out.writeBytes(aiFloatBytes(t.data))
        else {
            val argb = aiArgb(t, range)
            if (kind == "rgba") out.writeBytes(aiRgbaBytes(argb))
            else {
                val bitmap = Bitmap.createBitmap(argb, t.w, t.h, Bitmap.Config.ARGB_8888)
                try { out.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } } finally { bitmap.recycle() }
            }
        }
        if (used() > MAX_RUN_BYTES) { out.delete(); throw ToolStop("the tool made too many files") }
        return shape + ("file" to handleOf(ToolFile(uriOf(out), out, out.name, mimeOf(out.name))))
    }

    private fun change(a: JSONArray, change: (Layer) -> Layer): Any? {
        if (project == null) throw ToolStop("open a project to use this tool")
        val path = a.optString(0).split('/').map { it.toLongOrNull() ?: throw ToolStop("not a layer: ${a.optString(0).take(40)}") }
        if (layerChanges.size >= MAX_LAYER_CHANGES) throw ToolStop("too many changes")
        layerChanges += LayerChange(path, change)
        return null
    }

    private fun frames(f: ToolFile, o: JSONObject): List<Map<String, Any?>> {
        val side = o.optInt("side", 512).coerceIn(16, 4096)
        val raw = o.optString("as", "png") == "rgba"
        val media = blocking { readPicked(context, f.uri) } ?: throw ToolStop("could not read ${f.name}")
        if (!media.source.video) throw ToolStop("frames takes a video")
        val reader = app.absentmotion.media.FrameReader(context, f.uri.toString())
        try {
            val stamps = reader.timestamps
            if (stamps.isEmpty()) throw ToolStop("the video has no frames")
            val wanted: List<Long> = if (o.has("times")) {
                val list = o.optJSONArray("times") ?: throw ToolStop("times must be a list")
                List(list.length()) { (list.optDouble(it, 0.0).takeIf { v -> v.isFinite() } ?: 0.0).times(1000).toLong() }
            } else {
                val from = ms(o, "from", 0).coerceAtLeast(0) * 1000
                val to = if (o.has("to")) ms(o, "to", 0) * 1000 + 999 else stamps.last()
                val step = ms(o, "step", 0) * 1000
                if (step <= 0) stamps.filter { it in from..to }
                else generateSequence(from) { it + step }.takeWhile { it <= to }.take(MAX_FRAMES + 1).toList()
            }
            if (wanted.isEmpty()) throw ToolStop("no frames in that range")
            if (wanted.size > MAX_FRAMES) throw ToolStop("at most $MAX_FRAMES frames a call")
            val picks = wanted.map { us -> stamps[stamps.indices.minBy { kotlin.math.abs(stamps[it] - us) }] }
            val distinct = picks.distinct().sorted()
            val turn = ((media.rotation % 360) + 360) % 360
            val made = HashMap<Long, Map<String, Any?>>()
            var done = 0
            blocking {
                reader.read(distinct) { pts, yuv ->
                    if (host.stop) throw ToolStop("stopped")
                    budget()
                    val scale = minOf(1f, side.toFloat() / maxOf(yuv.width, yuv.height))
                    val w = maxOf(2, (yuv.width * scale).roundToInt())
                    val h = maxOf(2, (yuv.height * scale).roundToInt())
                    val (argb, width, height) = turnedPixels(yuv.argb(w, h, reader.colorStandard, reader.fullRange), w, h, turn)
                    val out = File(folder, "frame${next + 1}." + if (raw) "rgba" else "png")
                    if (raw) out.outputStream().buffered().use { stream ->
                        val row = ByteArray(width * 4)
                        for (y in 0 until height) {
                            for (x in 0 until width) {
                                val c = argb[y * width + x]
                                row[x * 4] = (c shr 16).toByte(); row[x * 4 + 1] = (c shr 8).toByte(); row[x * 4 + 2] = c.toByte(); row[x * 4 + 3] = (c ushr 24).toByte()
                            }
                            stream.write(row)
                        }
                    } else {
                        val bitmap = Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888)
                        try { out.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) } } finally { bitmap.recycle() }
                    }
                    val id = handleOf(ToolFile(uriOf(out), out, out.name, if (raw) "application/x-rgba" else "image/png"))
                    made[pts] = mapOf("file" to id, "ms" to pts / 1000.0, "width" to width, "height" to height)
                    progress(++done / distinct.size.toFloat())
                }
            }
            return picks.map { made[it] ?: throw ToolStop("could not read a frame at ${it / 1000} ms") }
        } finally {
            reader.close()
        }
    }

    private fun encode(list: JSONArray, o: JSONObject): String {
        if (list.length() !in 1..MAX_FRAMES) throw ToolStop("encode takes 1 to $MAX_FRAMES pictures")
        val fps = o.optDouble("fps", 30.0).takeIf { it.isFinite() }?.coerceIn(1.0, 120.0) ?: 30.0
        val files = List(list.length()) { fileOf(list.opt(it)) }
        val rawWidth = o.optInt("width", 0)
        val rawHeight = o.optInt("height", 0)
        val first = files.first()
        val (width, height) = if (first.mime == "application/x-rgba") {
            if (rawWidth !in 2..4096 || rawHeight !in 2..4096) throw ToolStop("raw frames need {width, height}")
            rawWidth to rawHeight
        } else pictureSize(first)
        if (width !in 2..4096 || height !in 2..4096) throw ToolStop("pictures must be 2 to 4096 pixels on each side")
        budget()
        val out = File(folder, "encoded${next + 1}.mp4")
        val ok = blocking {
            withContext(Dispatchers.IO) {
                app.absentmotion.platform.encodeFrames(context, out, width, height, fps.toFloat(), files.size, { host.stop }) { i ->
                    if (host.stop) throw ToolStop("stopped")
                    progress(i / files.size.toFloat())
                    framePixels(files[i], width, height)
                }
            }
        }
        if (!ok || !out.isFile || out.length() == 0L) { out.delete(); throw ToolStop("could not make the video") }
        if (used() > MAX_RUN_BYTES) { out.delete(); throw ToolStop("the tool made too many files") }
        return handleOf(ToolFile(uriOf(out), out, out.name, "video/mp4"))
    }

    private fun pictureSize(f: ToolFile): Pair<Int, Int> {
        val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(f.uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, options) }
        if (options.outWidth <= 0 || options.outHeight <= 0) throw ToolStop("${f.name} is not a picture")
        return options.outWidth to options.outHeight
    }

    private fun framePixels(f: ToolFile, width: Int, height: Int): IntArray {
        if (f.mime == "application/x-rgba") {
            val file = f.file ?: throw ToolStop("not a raw frame")
            if (file.length() != width.toLong() * height * 4) throw ToolStop("${f.name} is not ${width}x$height")
            val bytes = file.readBytes()
            return IntArray(width * height) { i ->
                ((bytes[i * 4 + 3].toInt() and 0xFF) shl 24) or ((bytes[i * 4].toInt() and 0xFF) shl 16) or ((bytes[i * 4 + 1].toInt() and 0xFF) shl 8) or (bytes[i * 4 + 2].toInt() and 0xFF)
            }
        }
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(f.uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw ToolStop("${f.name} is not a picture")
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= width && bounds.outHeight / (sample * 2) >= height) sample *= 2
        val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
        val decoded = context.contentResolver.openInputStream(f.uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, options) } ?: throw ToolStop("${f.name} is not a picture")
        val fitted = if (decoded.width == width && decoded.height == height) decoded else Bitmap.createScaledBitmap(decoded, width, height, true).also { decoded.recycle() }
        return try { IntArray(width * height).also { fitted.getPixels(it, 0, width, 0, 0, width, height) } } finally { fitted.recycle() }
    }

    private fun storedText(key: String): File {
        if (!safeName(key)) throw ToolStop("bad name: ${key.take(40)}")
        return File(File(store, "text").apply { mkdirs() }, key)
    }

    private fun storedFile(key: String): File {
        if (!safeName(key)) throw ToolStop("bad name: ${key.take(40)}")
        return File(File(store, "files").apply { mkdirs() }, key)
    }

    private fun room(extra: Long) {
        val files = store.walkTopDown().filter { it.isFile }.toList()
        if (files.sumOf { it.length() } + extra > MAX_STORAGE_BYTES || files.size >= MAX_STORED_FILES) throw ToolStop("the tool's storage is full")
    }

    fun results(json: String): ToolResult {
        val value = runCatching { JSONTokener(json).nextValue() }.getOrNull()
        val ids = when (value) {
            is JSONArray -> List(value.length()) { value.opt(it) }
            else -> listOf(value)
        }
        val outputs = ArrayList<ToolOutput>()
        var text: String? = null
        for (id in ids) {
            if (id !is String) continue
            val f = handles[id]
            when {
                f != null && id !in inputs && f.file != null -> if (outputs.size < MAX_RESULTS && !runnable(f.file)) outputs += ToolOutput(f.file, f.mime, f.mime.startsWith("video/"))
                f == null && text == null -> text = id.take(2000)
            }
        }
        val kept = File(compressFolder(context), "tool-${tool.key}").apply { deleteRecursively(); mkdirs() }
        val moved = outputs.distinctBy { it.file }.mapIndexed { i, o ->
            val name = tool.manifest.name.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifEmpty { "tool" } + "-" + (i + 1) + o.file.extension.let { if (it.isEmpty()) "" else ".$it" }
            val target = File(kept, name)
            if (!o.file.renameTo(target)) o.file.copyTo(target, overwrite = true)
            ToolOutput(target, o.mime, o.video)
        }
        return ToolResult(moved, text, log.toList())
    }

    fun projectAdds(): List<Pair<File, Long>> = adds.toList()

    suspend fun commit() {
        if (project == null || adds.isEmpty() && keyChanges.isEmpty() && layerChanges.isEmpty()) return
        withContext(Dispatchers.Main) { project.commit(adds, keyChanges, layerChanges) }
    }

    fun close() {
        folder.deleteRecursively()
        ActiveRuns -= folder.name
    }
}

private val ActiveRuns: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

internal fun runsRoot(context: Context) = File(context.getExternalFilesDir(null) ?: context.cacheDir, "tool-runs")

internal fun clearOldRuns(root: File) {
    root.listFiles()?.forEach { if (it.name !in ActiveRuns) it.deleteRecursively() }
}

fun removeTool(context: Context, store: ToolStore, tool: InstalledTool) {
    store.remove(tool, File(context.filesDir, "tool-data"))
    File(compressFolder(context), "tool-${tool.key}").deleteRecursively()
}

private val RunnableExtensions = setOf(
    "exe", "msi", "msix", "msixbundle", "appx", "appxbundle", "apk", "apks", "apkm", "aab", "xapk", "ipa", "bat", "cmd", "com", "scr", "pif", "cpl",
    "ps1", "psm1", "vbs", "vbe", "js", "jse", "wsf", "wsh", "hta", "jar", "class", "sh", "bash", "zsh", "csh", "command", "tool", "run", "bin", "elf",
    "dmg", "pkg", "mpkg", "app", "deb", "rpm", "appimage", "snap", "flatpak", "dll", "so", "dylib", "sys", "drv", "ocx", "lnk", "url", "desktop",
    "reg", "inf", "py", "pyw", "pl", "rb", "php", "workflow", "scpt", "applescript",
)

internal fun runnable(file: File): Boolean {
    if (file.extension.lowercase() in RunnableExtensions) return true
    val head = ByteArray(4)
    val n = runCatching { file.inputStream().use { input -> var got = 0; while (got < 4) { val r = input.read(head, got, 4 - got); if (r < 0) break; got += r }; got } }.getOrDefault(0)
    val b = head.map { it.toInt() and 0xFF }
    return n >= 2 && (b[0] == 0x4D && b[1] == 0x5A || b[0] == 0x23 && b[1] == 0x21) ||
        n >= 4 && (b == listOf(0x7F, 0x45, 0x4C, 0x46) || b == listOf(0xCA, 0xFE, 0xBA, 0xBE) || b[0] == 0xFE && b[1] == 0xED && b[2] == 0xFA && b[3] in 0xCE..0xCF ||
            b[0] in 0xCE..0xCF && b[1] == 0xFA && b[2] == 0xED && b[3] == 0xFE)
}

internal fun fileBeats(context: Context, uri: Uri): List<Double> = PcmDecoder(context, uri.toString()).use { decoder ->
    var stream: Beats.Stream? = null
    var mono = FloatArray(0)
    while (true) {
        val chunk = decoder.next() ?: break
        val s = stream ?: Beats.Stream(chunk.rate.coerceAtLeast(1)).also { stream = it }
        if (mono.size < chunk.frames) mono = FloatArray(chunk.frames)
        for (i in 0 until chunk.frames) mono[i] = (chunk.pcm[2 * i] + chunk.pcm[2 * i + 1]) / 65536f
        s.add(mono, chunk.frames)
    }
    stream?.beats().orEmpty()
}

sealed interface ToolEnd {
    data class Done(val result: ToolResult, val adds: List<Pair<File, Long>>) : ToolEnd
    data class Failed(val message: String, val log: List<String>) : ToolEnd
}

internal fun usableTool(store: ToolStore, tool: InstalledTool): InstalledTool {
    val fresh = store.find(tool.key) ?: throw ToolProblem(txt(R.string.ctool_changed))
    if (fresh.revoked) throw ToolProblem(txt(R.string.ctool_revoked))
    if (fresh.changed || !fresh.assetsIntact()) throw ToolProblem(txt(R.string.ctool_changed))
    if (!fresh.signed && !ToolVerification.off) throw ToolProblem(txt(R.string.ctool_not_signed))
    if (!fresh.enabled) throw ToolProblem(txt(R.string.ctool_turned_off))
    return fresh
}

suspend fun runTool(
    context: Context, tool: InstalledTool, store: ToolStore, values: Map<String, Any?>, project: ToolProject?, progress: (Float) -> Unit, status: (String) -> Unit,
): ToolEnd = withContext(Dispatchers.IO) {
    val fresh = usableTool(store, tool)
    val source = fresh.script
    clearOldRuns(runsRoot(context))
    val session = ToolSession(context, fresh, File(context.filesDir, "tool-data"), project, progress, status)
    try {
        val input = JSONObject()
        for (field in fresh.manifest.inputs) {
            val v = values[field.id]
            when (field.type) {
                "video", "image", "audio", "media" -> (v as? Pair<*, *>)?.let { (uri, name) -> input.put(field.id, session.addInput(uri as Uri, name.toString(), "")) }
                "videos" -> input.put(field.id, JSONArray((v as? List<*>).orEmpty().mapNotNull { p -> (p as? Pair<*, *>)?.let { (uri, name) -> session.addInput(uri as Uri, name.toString(), "") } }))
                else -> input.put(field.id, v ?: field.default ?: JSONObject.NULL)
            }
        }
        coroutineScope {
            val watcher = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { session.host.stop = true; session.current?.cancel(); session.abort() } }
            try {
                when (val outcome = ToolJs.run(source, input.toString(), session.calls, session.host, JsLimits().forTool(fresh.signed, app.absentmotion.ai.aiRam(context)))) {
                    is JsOutcome.Done -> {
                        val adds = session.projectAdds()
                        session.commit()
                        ToolEnd.Done(session.results(outcome.json), adds)
                    }
                    is JsOutcome.Failed -> ToolEnd.Failed(outcome.message, session.log.toList())
                    is JsOutcome.Limit -> ToolEnd.Failed(outcome.message, session.log.toList())
                    JsOutcome.Stopped -> throw CancellationException()
                }
            } finally {
                watcher.cancel()
            }
        }
    } finally {
        session.close()
    }
}
