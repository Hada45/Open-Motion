package app.absentmotion.tools.custom

import app.absentmotion.R
import android.content.Context
import app.absentmotion.ai.AiNet
import app.absentmotion.ai.CaptionModel
import app.absentmotion.ai.ModelFile
import app.absentmotion.ai.Tensor
import app.absentmotion.ai.fetch
import app.absentmotion.i18n.AppText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt

internal const val MAX_PARAM_LAYERS = 4000
internal const val MAX_PARAM_VALUE = 1L shl 28
internal const val MAX_AI_FLOATS = 16_000_000
internal const val MAX_AI_PICTURE_PIXELS = 4_000_000
internal const val MAX_AI_NUMBERS = 100_000
internal const val AI_BYTES_PER_PIXEL = 1000L

internal fun aiTooBig(pixels: Long, ram: Long): Boolean = ram > 0 && pixels * AI_BYTES_PER_PIXEL > ram / 2

internal fun modelHost(url: String): String? = runCatching {
    val uri = URI(url)
    val host = uri.host?.lowercase() ?: return null
    if (uri.rawQuery != null || uri.rawFragment != null) return null
    host.takeIf { targetOf(url, listOf(host), false).port == 443 }
}.getOrNull()

internal class ModelGraph(val inputs: List<String>, val outputs: List<String>)

internal fun parseGraph(param: String): ModelGraph? {
    val lines = param.lines()
    if (lines.size < 3 || lines[0].trim() != "7767517") return null
    val head = lines[1].trim().split(Regex("\\s+"))
    val layers = head.getOrNull(0)?.toIntOrNull() ?: return null
    val blobs = head.getOrNull(1)?.toIntOrNull() ?: return null
    if (head.size != 2 || layers !in 1..MAX_PARAM_LAYERS || blobs !in 1..2 * MAX_PARAM_LAYERS || lines.size < 2 + layers) return null
    val names = LinkedHashSet<String>()
    val made = HashSet<String>()
    val used = HashSet<String>()
    val inputs = ArrayList<String>()
    for (i in 0 until layers) {
        val t = lines[2 + i].trim().split(Regex("\\s+"))
        val bottoms = t.getOrNull(2)?.toIntOrNull() ?: return null
        val tops = t.getOrNull(3)?.toIntOrNull() ?: return null
        if (bottoms !in 0..16 || tops !in 0..16 || t.size < 4 + bottoms + tops) return null
        for (b in t.subList(4, 4 + bottoms)) { names += b; used += b }
        val made1 = t.subList(4 + bottoms, 4 + bottoms + tops)
        for (top in made1) { names += top; made += top }
        if (t[0] == "Input") inputs += made1.firstOrNull() ?: return null
        for (p in t.drop(4 + bottoms + tops)) {
            val eq = p.indexOf('=')
            if (eq <= 0) return null
            for (v in p.substring(eq + 1).split(',')) if (v.toLongOrNull()?.let { abs(it) > MAX_PARAM_VALUE && !(t[0] == "Crop" && it == Int.MAX_VALUE.toLong()) } == true) return null
        }
    }
    val outputs = names.filter { it in made && it !in used }
    if (inputs.isEmpty() || outputs.isEmpty() || inputs.size > 8 || outputs.size > 8 || inputs.toSet().size != inputs.size) return null
    return ModelGraph(inputs, outputs)
}

internal object ToolModels {
    @Volatile var resolve: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() }

    private val failures = HashMap<String, Int>()

    @Synchronized fun refused(tool: InstalledTool, model: ToolModel) = (failures[tool.key + "/" + model.id] ?: 0) >= 2

    @Synchronized fun failed(tool: InstalledTool, model: ToolModel) { failures.merge(tool.key + "/" + model.id, 1, Int::plus) }

    @Synchronized fun opened(tool: InstalledTool) { failures.keys.removeAll { it.startsWith(tool.key + "/") } }

    val running = Mutex()
    private val turns = HashMap<String, Mutex>()

    @Synchronized private fun turn(dir: File) = turns.getOrPut(dir.path) { Mutex() }

    fun root(dataRoot: File, tool: InstalledTool) = File(File(dataRoot.parentFile, "models/tools"), tool.key)

    fun folder(dataRoot: File, tool: InstalledTool, model: ToolModel) = File(root(dataRoot, tool), model.id)

    private fun agreement(dataRoot: File, tool: InstalledTool, model: ToolModel) = File(root(dataRoot, tool), model.id + ".agreed")

    private fun fingerprint(model: ToolModel) = sha256Hex(model.files.joinToString("\n") { "${it.name} ${it.url} ${it.bytes} ${it.sha256}" }.toByteArray())

    fun agreed(dataRoot: File, tool: InstalledTool, model: ToolModel) = agreement(dataRoot, tool, model).let { it.isFile && it.readText() == fingerprint(model) }

    fun agree(dataRoot: File, tool: InstalledTool, model: ToolModel) {
        root(dataRoot, tool).mkdirs()
        agreement(dataRoot, tool, model).writeText(fingerprint(model))
    }

    fun installed(dataRoot: File, tool: InstalledTool, model: ToolModel) =
        model.files.all { f -> File(folder(dataRoot, tool, model), f.name).let { it.isFile && it.length() == f.bytes } }

    fun delete(dataRoot: File, tool: InstalledTool, model: ToolModel) {
        folder(dataRoot, tool, model).deleteRecursively()
        agreement(dataRoot, tool, model).delete()
    }

    fun missing(dataRoot: File, tool: InstalledTool) = tool.manifest.models.filterNot { installed(dataRoot, tool, it) }

    fun prune(dataRoot: File, tool: InstalledTool) {
        val top = root(dataRoot, tool)
        val keep = tool.manifest.models.flatMap { m -> listOf(m.id, m.id + ".agreed") + m.files.flatMap { listOf("${m.id}/${it.name}", "${m.id}/${it.name}.part") } }.toSet()
        top.walkBottomUp().filter { it != top && it.relativeTo(top).invariantSeparatorsPath !in keep }.toList().forEach { it.delete() }
        for (m in tool.manifest.models) runCatching { if (!agreed(dataRoot, tool, m)) verify(dataRoot, tool, m) }
    }

    private fun intact(file: File, f: ToolModelFile) =
        file.isFile && file.length() == f.bytes && runCatching { file.inputStream().use(CaptionModel::sha256) }.getOrNull() == f.sha256

    fun verify(dataRoot: File, tool: InstalledTool, model: ToolModel) {
        val dir = folder(dataRoot, tool, model)
        for (f in model.files) {
            if (!intact(File(dir, f.name), f)) {
                dir.deleteRecursively()
                throw ToolStop(AppText.get(R.string.ai_model_broken))
            }
        }
    }

    fun graph(dataRoot: File, tool: InstalledTool, model: ToolModel): ModelGraph? =
        runCatching { parseGraph(File(folder(dataRoot, tool, model), model.param.name).readText()) }.getOrNull()

    fun open(dataRoot: File, tool: InstalledTool, model: ToolModel, scale: Int = 4): AiNet {
        if (graph(dataRoot, tool, model) == null) throw ToolStop(AppText.get(R.string.ai_model_failed))
        val dir = folder(dataRoot, tool, model)
        return AiNet.openFiles(File(dir, model.param.name), File(dir, model.bin.name), scale)
    }

    suspend fun download(dataRoot: File, tool: InstalledTool, model: ToolModel, progress: (Float) -> Unit) = turn(folder(dataRoot, tool, model)).withLock { withContext(Dispatchers.IO) {
        val lacking = model.files.filterNot { intact(File(folder(dataRoot, tool, model), it.name), it) }
        if (lacking.isEmpty()) return@withContext progress(1f)
        if (!agreed(dataRoot, tool, model)) throw ToolStop("the AI model is not downloaded: open this tool's page in Home > Tools and download it there")
        val dir = folder(dataRoot, tool, model)
        check(dir.isDirectory || dir.mkdirs()) { AppText.get(R.string.ai_cannot_create_model_storage) }
        val addresses = try { resolve(model.host) } catch (_: IOException) { error(AppText.get(R.string.ai_model_download_failed)) }
        if (!addresses.all(::publicAddress)) throw ToolStop("${model.host} points inside your network")
        val total = model.bytes.toFloat()
        var before = 0L
        for (f in model.files) {
            val target = File(dir, f.name)
            if (f in lacking) {
                target.delete()
                try {
                    fetch(ModelFile(f.name, f.url, f.bytes, f.sha256, follow = false), target, { ensureActive() }) { progress((before + it * f.bytes) / total) }
                } catch (_: IOException) {
                    error(AppText.get(R.string.ai_model_download_failed))
                } finally {
                    if (!tool.folder.isDirectory && dir.deleteRecursively()) root(dataRoot, tool).delete()
                }
            }
            before += f.bytes
            progress(before / total)
        }
    } }
}

internal fun aiPadded(t: Tensor, n: Int): Tensor {
    val w = (t.w + n - 1) / n * n
    val h = (t.h + n - 1) / n * n
    if (w == t.w && h == t.h) return t
    val data = FloatArray(w * h * t.c)
    for (k in 0 until t.c) for (y in 0 until h) for (x in 0 until w) data[(k * h + y) * w + x] = t.data[(k * t.h + minOf(y, t.h - 1)) * t.w + minOf(x, t.w - 1)]
    return Tensor(data, w, h, t.c)
}

internal fun aiCropped(t: Tensor, w: Int, h: Int): Tensor {
    val data = FloatArray(w * h * t.c)
    for (k in 0 until t.c) for (y in 0 until h) System.arraycopy(t.data, (k * t.h + y) * t.w, data, (k * h + y) * w, w)
    return Tensor(data, w, h, t.c)
}

internal fun aiPixels(argb: IntArray, w: Int, h: Int, channels: Int, range: Float): Tensor {
    val scale = range / 255f
    val data = FloatArray(w * h * channels)
    val plane = w * h
    for (i in 0 until plane) {
        val c = argb[i]
        val r = (c shr 16) and 0xFF
        val g = (c shr 8) and 0xFF
        val b = c and 0xFF
        if (channels == 1) data[i] = (0.299f * r + 0.587f * g + 0.114f * b) * scale
        else {
            data[i] = r * scale
            data[plane + i] = g * scale
            data[2 * plane + i] = b * scale
            if (channels == 4) data[3 * plane + i] = ((c ushr 24) and 0xFF) * scale
        }
    }
    return Tensor(data, w, h, channels)
}

internal fun aiArgb(t: Tensor, range: Float): IntArray {
    val plane = t.w * t.h
    val k = 255f / range
    fun at(channel: Int, i: Int) = (t.data[channel * plane + i] * k).let { if (it.isNaN()) 0 else it.roundToInt().coerceIn(0, 255) }
    return IntArray(plane) { i ->
        when (t.c) {
            1 -> at(0, i).let { v -> (0xFF shl 24) or (v shl 16) or (v shl 8) or v }
            else -> ((if (t.c == 4) at(3, i) else 0xFF) shl 24) or (at(0, i) shl 16) or (at(1, i) shl 8) or at(2, i)
        }
    }
}

internal fun aiRgbaBytes(argb: IntArray): ByteArray {
    val out = ByteArray(argb.size * 4)
    for (i in argb.indices) {
        val c = argb[i]
        out[i * 4] = (c shr 16).toByte(); out[i * 4 + 1] = (c shr 8).toByte(); out[i * 4 + 2] = c.toByte(); out[i * 4 + 3] = (c ushr 24).toByte()
    }
    return out
}

internal fun aiFloatBytes(data: FloatArray): ByteArray = ByteBuffer.allocate(data.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { it.asFloatBuffer().put(data) }.array()

internal fun aiFloats(bytes: ByteArray): FloatArray = FloatArray(bytes.size / 4).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }

fun toolDataRoot(context: Context) = File(context.filesDir, "tool-data")

fun installTool(context: Context, review: Review): InstalledTool = ToolStore(context).install(review).also { ToolModels.prune(toolDataRoot(context), it) }

fun toolAiUnavailable(context: Context): String? = when {
    !(app.absentmotion.platform.PlatformFeatures.ai && app.absentmotion.Tier.has(app.absentmotion.Feature.AiEnhance) &&
        app.absentmotion.Tier.risk(app.absentmotion.Feature.AiEnhance) == null && app.absentmotion.ai.AiNative.loaded) -> AppText.get(R.string.ai_runtime_unavailable)
    app.absentmotion.ai.aiRam(context) in 1 until app.absentmotion.ai.MIN_RAM -> AppText.get(R.string.ai_phone_cannot)
    else -> null
}

fun toolModelReady(context: Context, tool: InstalledTool, model: ToolModel) = ToolModels.installed(toolDataRoot(context), tool, model)

fun toolModelsToAsk(context: Context, tool: InstalledTool): List<ToolModel> {
    ToolModels.opened(tool)
    return if (toolAiUnavailable(context) != null) emptyList() else tool.manifest.models.filter { !ToolModels.installed(toolDataRoot(context), tool, it) && !ToolModels.agreed(toolDataRoot(context), tool, it) }
}

fun toolModelsAgree(context: Context, tool: InstalledTool, models: List<ToolModel>): Boolean = runCatching { models.forEach { ToolModels.agree(toolDataRoot(context), tool, it) } }.isSuccess

fun toolModelDelete(context: Context, tool: InstalledTool, model: ToolModel) = ToolModels.delete(toolDataRoot(context), tool, model)

suspend fun toolModelDownload(context: Context, tool: InstalledTool, model: ToolModel, progress: (Float) -> Unit) = ToolModels.download(toolDataRoot(context), tool, model, progress)
