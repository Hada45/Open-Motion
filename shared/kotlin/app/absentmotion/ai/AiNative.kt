package app.absentmotion.ai

import android.content.Context
import android.graphics.Bitmap
import app.absentmotion.R
import app.absentmotion.i18n.AppText
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.Closeable

internal class AiGpu(val api: Int, val type: Int, val fp16: Boolean, val name: String, val pushDescriptor: Boolean = false) {
    val version: String get() = "${api ushr 22}.${(api ushr 12) and 0x3FF}"
    val software: Boolean get() = type == 3
    val known: Boolean get() = !software && api >= VULKAN_1_3 && fp16 && pushDescriptor && KnownGpus.any { it.containsMatchIn(name) }

    companion object {
        private const val VULKAN_1_3 = 0x403000
        private val KnownGpus = listOf(
            Regex("""^Adreno \(TM\) [78]\d\d\b"""),
            Regex("""^Mali-G(6[1-9]\d|[7-9]\d\d)\b"""),
        )

        fun parse(line: String?): AiGpu? {
            val parts = line?.split('\t', limit = 6) ?: return null
            if (parts.size < 6) return null
            return AiGpu(parts[0].toLongOrNull()?.toInt() ?: return null, parts[1].toIntOrNull() ?: return null, parts[2] == "1", parts[5], parts[4] == "1")
        }
    }
}

internal fun aiUsesGpu(gpu: AiGpu?, choice: Boolean?): Boolean = gpu != null && !gpu.software && (choice ?: gpu.known)

internal object AiNative {
    val loaded: Boolean by lazy { runCatching { app.absentmotion.platform.loadAiLibrary() }.isSuccess }
    val gpu: AiGpu? by lazy { if (loaded) runCatching { AiGpu.parse(nativeGpu()) }.getOrNull() else null }

    external fun nativeGpu(): String?
    external fun nativeCpuCores(): Int
    external fun nativeOpen(param: String, bin: String, blendBin: String?, weight: Float, useGpu: Boolean): Long
    external fun nativeOnGpu(handle: Long): Boolean
    external fun nativeCancel(handle: Long)
    external fun nativeClearCancel(handle: Long)
    external fun nativeClose(handle: Long)
    external fun nativeUpscale(handle: Long, input: IntArray, width: Int, height: Int, netScale: Int, outScale: Int, tile: Int, overlap: Int, output: IntArray): Int
    external fun nativeCutout(handle: Long, bitmap: Bitmap, size: Int): Int
    external fun nativeInpaint(handle: Long, pixels: IntArray, mask: ByteArray, width: Int, height: Int, output: IntArray): Int
    external fun nativeInterpolate(handle: Long, first: IntArray, second: IntArray, width: Int, height: Int, t: Float, padding: Int, maxPixels: Int, output: IntArray): Int
    external fun nativeOpenStrict(param: String, bin: String, checked: Boolean = false): Long
    external fun nativeForward(handle: Long, input: FloatArray, shapes: IntArray, output: FloatArray, outShapes: IntArray): Int
}

internal class Tensor(val data: FloatArray, val w: Int, val h: Int = 1, val c: Int = 1)

internal suspend fun <T> runCancellable(clear: () -> Unit, cancel: () -> Unit, work: () -> T): T = coroutineScope {
    clear()
    val stop = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { cancel() } }
    try { work() } finally { withContext(NonCancellable) { stop.cancelAndJoin() } }
}

internal class AiNet private constructor(private val handle: Long, private val gpuApp: Context?) : Closeable {
    val onGpu: Boolean get() = AiNative.nativeOnGpu(handle)
    var netScale = NET_SCALE

    suspend fun upscale(input: IntArray, width: Int, height: Int, outScale: Int, output: IntArray = IntArray(width * outScale * height * outScale)): IntArray {
        val code = blocking { AiNative.nativeUpscale(handle, input, width, height, netScale, outScale, TILE, OVERLAP, output) }
        checkResult(code)
        return output
    }

    suspend fun interpolate(first: IntArray, second: IntArray, width: Int, height: Int, t: Float, padding: Int, maxPixels: Int = Int.MAX_VALUE,
                            output: IntArray = IntArray(width * height)): IntArray {
        checkResult(blocking { AiNative.nativeInterpolate(handle, first, second, width, height, t, padding, maxPixels, output) })
        return output
    }

    suspend fun inpaint(pixels: IntArray, mask: ByteArray, width: Int, height: Int, output: IntArray = IntArray(width * height)): IntArray {
        checkResult(blocking { AiNative.nativeInpaint(handle, pixels, mask, width, height, output) })
        return output
    }

    suspend fun forward(inputs: List<Tensor>, outputs: Int, room: Int, maxRoom: Int = room, planes: Boolean = false): List<Tensor> {
        val shapes = inputs.flatMap { listOf(it.w, it.h, if (planes && it.h > 1 && it.c == 1) -1 else it.c) }.toIntArray()
        val flat = if (inputs.size == 1) inputs[0].data else FloatArray(inputs.sumOf { it.data.size }).also { all ->
            var at = 0
            for (t in inputs) { t.data.copyInto(all, at); at += t.data.size }
        }
        var space = room
        var out = FloatArray(0)
        val outShapes = IntArray(outputs * 3)
        while (true) {
            out = FloatArray(space)
            val code = blocking { AiNative.nativeForward(handle, flat, shapes, out, outShapes) }
            if (code == -2 && space < maxRoom) { space = minOf(maxRoom.toLong(), if (outShapes[0] > space) outShapes[0].toLong() else space * 2L).toInt(); continue }
            checkResult(code)
            break
        }
        var at = 0
        return List(outputs) { i ->
            val size = outShapes[i * 3] * outShapes[i * 3 + 1] * outShapes[i * 3 + 2]
            Tensor(out.copyOfRange(at, at + size), outShapes[i * 3], outShapes[i * 3 + 1], outShapes[i * 3 + 2]).also { at += size }
        }
    }

    suspend fun cutout(bitmap: Bitmap, size: Int) = checkResult(blocking {
        if (app.absentmotion.platform.PlatformFeatures.desktopAi) app.absentmotion.platform.desktopCutout(handle, bitmap, size)
        else AiNative.nativeCutout(handle, bitmap, size)
    })

    private fun checkResult(code: Int) {
        check(code != 1) { AppText.get(R.string.ai_cancelled) }
        if (code == -3 && gpuApp != null) AiDevice.gpuFailed(gpuApp)
        check(code == 0) { AppText.get(if (code == -2) R.string.ai_out_of_memory_media else R.string.ai_model_failed) }
    }

    private suspend fun <T> blocking(work: () -> T): T = withContext(Dispatchers.Default) {
        gpuApp?.let(AiDevice::gpuAlive)
        runCancellable({ AiNative.nativeClearCancel(handle) }, { AiNative.nativeCancel(handle) }, work).also { ensureActive() }
    }

    override fun close() {
        AiNative.nativeClose(handle)
        if (gpuApp != null) AiDevice.gpuRunning(gpuApp, false)
    }

    companion object {
        const val NET_SCALE = 4
        const val TILE = 256
        const val OVERLAP = 10

        @Volatile var cpuOnly = false

        fun openStrict(context: Context, model: AiModel, paramName: String, binName: String): AiNet {
            check(AiNative.loaded) { AppText.get(R.string.ai_runtime_unavailable) }
            model.verify(context)
            val handle = AiNative.nativeOpenStrict(model.file(context, paramName).path, model.file(context, binName).path)
            if (handle == 0L) model.verify(context, fresh = true)
            check(handle != 0L) { AppText.get(R.string.ai_model_failed) }
            return AiNet(handle, null)
        }

        fun openFiles(param: java.io.File, bin: java.io.File, netScale: Int = NET_SCALE, checked: Boolean = true): AiNet {
            check(AiNative.loaded) { AppText.get(R.string.ai_runtime_unavailable) }
            val handle = AiNative.nativeOpenStrict(param.path, bin.path, checked)
            check(handle != 0L) { AppText.get(R.string.ai_model_failed) }
            return AiNet(handle, null).also { it.netScale = netScale }
        }

        fun open(context: Context, model: AiModel, blend: AiModel? = null, weight: Float = 1f, gpu: Boolean = AiDevice.gpuProven(context, model),
                 paramName: String? = model.param, binName: String = model.bin): AiNet {
            check(AiNative.loaded) { AppText.get(R.string.ai_runtime_unavailable) }
            model.verify(context)
            blend?.verify(context)
            val param = model.file(context, checkNotNull(paramName)).path
            val useGpu = gpu && !cpuOnly && !app.absentmotion.Tier.weakGraphics
            if (useGpu) AiDevice.gpuRunning(context, true)
            val bin = model.file(context, binName).path
            val other = blend?.let { it.file(context, it.bin).path }
            var handle = try {
                AiNative.nativeOpen(param, bin, other, weight, useGpu)
            } catch (t: Throwable) {
                if (useGpu) AiDevice.gpuRunning(context, false)
                throw t
            }
            val onGpu = handle != 0L && AiNative.nativeOnGpu(handle)
            if (useGpu && !onGpu) {
                if (handle == 0L) {
                    AiDevice.gpuFailed(context)
                    handle = AiNative.nativeOpen(param, bin, other, weight, false)
                }
                AiDevice.gpuRunning(context, false)
            }
            if (handle == 0L) {
                model.verify(context, fresh = true)
                blend?.verify(context, fresh = true)
            }
            check(handle != 0L) { AppText.get(R.string.ai_model_failed) }
            return AiNet(handle, if (onGpu) context.applicationContext else null)
        }
    }
}
