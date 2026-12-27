package app.absentmotion

import android.graphics.ImageFormat
import android.hardware.HardwareBuffer
import android.media.Image
import android.media.ImageReader
import android.media.ImageWriter
import android.os.Build
import android.os.SystemClock
import android.util.Log
import app.absentmotion.engine.NativeEngine
import app.absentmotion.engine.VideoPicture
import kotlin.math.abs

internal object FrameChecks {
    private const val TAG = "AMFrames"
    private const val SIZE = 64
    private const val URI = "absent-check://yuv"
    private const val SCENE = """<scene title="check" width="$SIZE" height="$SIZE" exportWidth="$SIZE" exportHeight="$SIZE" fps="30" totalTime="1000" bgcolor="#ff000000"><shape id="1" label="p" startTime="0" endTime="1000" fillType="media" mediaFillMode="fill" s=".rect" fillImage="$URI"><transform><location value="32,32,0"/></transform><property name="size" type="vec2" value="32,32"/></shape></scene>"""
    private val QUADS = listOf(intArrayOf(255, 0, 0), intArrayOf(0, 255, 0), intArrayOf(0, 0, 255), intArrayOf(0, 0, 0))
    private val POISONS = listOf(0, 16, 1, 2, 4, 1 or 2, 1 or 4, 8, 15, 0)
    private const val UNDEFINED = 0
    private const val FOREIGN = -3
    private var passed = 0
    private var failed = 0

    fun run() {
        passed = 0
        failed = 0
        if (Build.VERSION.SDK_INT < 29) {
            Log.w(TAG, "done skipped: needs Android 10")
            return
        }
        try {
            ImageReader.newInstance(SIZE, SIZE, ImageFormat.YUV_420_888, 2, HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE).use { reader ->
                ImageWriter.newInstance(reader.surface, 2, ImageFormat.YUV_420_888).use { writer ->
                    openGl(reader, writer)
                    vulkan(reader, writer)
                }
            }
        } catch (e: Exception) {
            failed++
            Log.e(TAG, "FAIL check stopped", e)
        }
        Log.i(TAG, "done passed=$passed failed=$failed")
    }

    @androidx.annotation.RequiresApi(29)
    private fun openGl(reader: ImageReader, writer: ImageWriter) {
        val engine = runCatching { NativeEngine(NativeEngine.Backend.GL) }.getOrElse { Log.w(TAG, "skip gl: ${it.message}"); return }
        engine.use {
            it.setScene(SCENE)
            for (poison in POISONS) {
                val quads = rotated(0)
                frame(reader, writer, quads).use { image ->
                    NativeEngine.frameDebug(poison)
                    val set = it.setPicture(URI, image.hardwareBuffer!!, standard = 1, range = 2)
                    val seen = NativeEngine.frameDebug(0)
                    val problems = listOfNotNull(
                        if (!set) "picture refused" else null,
                        if (poison != 0 && seen[0] == -1) "the YUV conversion did not run" else null,
                        if (poison != 0 && seen[0] > 0) "sampler ${seen[0]} bound during the draw" else null,
                        if (poison != 0 && seen[1] > 0) "attribute divisor ${seen[1]} during the draw" else null,
                        colours(it.previewStill(0.0, SIZE, SIZE, false), quads),
                    )
                    report("gl poison=$poison sampler=${seen[0]} divisor=${seen[1]}", problems.joinToString("; ").ifEmpty { null })
                }
            }
        }
        playing(reader, writer, NativeEngine.Backend.GL)
    }

    @androidx.annotation.RequiresApi(29)
    private fun vulkan(reader: ImageReader, writer: ImageWriter) {
        val engine = runCatching { NativeEngine(NativeEngine.Backend.GRAPHITE) }.getOrElse { Log.w(TAG, "skip vulkan: ${it.message}"); return }
        engine.use {
            it.setScene(SCENE)
            NativeEngine.frameDebug(0)
            for (i in 0 until 12) {
                val quads = rotated(i)
                frame(reader, writer, quads).use { image ->
                    val set = it.setPicture(URI, image.hardwareBuffer!!, standard = 1, range = 2)
                    report("vulkan frame=$i", if (set) colours(it.previewStill(0.0, SIZE, SIZE, false), quads) else "picture refused")
                }
            }
            val seen = NativeEngine.frameDebug(0)
            val problem = when {
                seen[2] == 0 -> "no cached frame was reused"
                seen[3] == UNDEFINED -> "a reused frame was set back to UNDEFINED"
                seen[4] != FOREIGN -> "a reused frame was not handed back to the decoder (queue ${seen[4]})"
                else -> null
            }
            report("vulkan reuse hits=${seen[2]} layout=${seen[3]} queue=${seen[4]}", problem)
        }
        playing(reader, writer, NativeEngine.Backend.GRAPHITE)
    }

    @androidx.annotation.RequiresApi(29)
    private fun playing(reader: ImageReader, writer: ImageWriter, backend: NativeEngine.Backend) {
        val engine = NativeEngine(backend)
        val name = backend.name.lowercase()
        engine.setScene(SCENE)
        NativeEngine.frameDebug(0)
        var waits = 0
        var last: (() -> Unit)? = null
        for (i in 0 until 60) {
            val quads = rotated(i)
            val halvings = i / 3 % 3
            NativeEngine.frameDebug(halvings shl 5)
            frame(reader, writer, quads).use { image ->
                val made = engine.setVideoPicture(URI, image.hardwareBuffer!!, 0, 1, 2, android.graphics.Rect(), halvings > 0) { last = it; waits++ }
                val wanted = if (halvings > 0) VideoPicture.Small else VideoPicture.Whole
                if (i == 59) engine.close()
                else if (i % 3 == 0) report("$name playing frame=$i halvings=$halvings", if (made == wanted) colours(engine.previewStill(0.0, SIZE, SIZE, false), quads) else "picture $made")
                last?.invoke()
                last = null
            }
        }
        val seen = NativeEngine.frameDebug(0)
        report("$name playing waits=$waits hits=${seen[2]} layout=${seen[3]} queue=${seen[4]}", when {
            waits != 60 -> "only $waits of 60 pictures were copied while drawing went on"
            backend == NativeEngine.Backend.GL -> null
            seen[2] == 0 -> "no cached frame was reused"
            seen[3] == UNDEFINED || seen[4] != FOREIGN -> "a reused frame was not handed back to the decoder"
            else -> null
        })
    }

    private fun report(name: String, problem: String?) {
        if (problem == null) { passed++; Log.i(TAG, "ok $name") } else { failed++; Log.e(TAG, "FAIL $name: $problem") }
    }

    private fun rotated(step: Int) = List(4) { QUADS[(it + step) % 4] }

    private fun frame(reader: ImageReader, writer: ImageWriter, quads: List<IntArray>): Image {
        val input = writer.dequeueInputImage()
        val (y, u, v) = input.planes
        for (row in 0 until SIZE) for (col in 0 until SIZE) {
            val (luma, cb, cr) = yuv(quads[(if (row < SIZE / 2) 0 else 2) + (if (col < SIZE / 2) 0 else 1)])
            y.buffer.put(row * y.rowStride + col * y.pixelStride, luma.toByte())
            if (row % 2 == 0 && col % 2 == 0) {
                u.buffer.put(row / 2 * u.rowStride + col / 2 * u.pixelStride, cb.toByte())
                v.buffer.put(row / 2 * v.rowStride + col / 2 * v.pixelStride, cr.toByte())
            }
        }
        writer.queueInputImage(input)
        repeat(400) {
            reader.acquireNextImage()?.let { return it }
            SystemClock.sleep(5)
        }
        error("no frame came back from the image queue")
    }

    private fun yuv(rgb: IntArray): IntArray {
        val (r, g, b) = rgb.map { it / 255f }
        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
        return floatArrayOf(16 + 219 * luma, 128 + 112 * (b - luma) / 0.9278f, 128 + 112 * (r - luma) / 0.7874f).map { Math.round(it).coerceIn(0, 255) }.toIntArray()
    }

    private fun colours(px: ByteArray?, quads: List<IntArray>): String? {
        if (px == null || px.size < SIZE * SIZE * 4) return "no picture"
        val points = listOf(16 to 16, 48 to 16, 16 to 48, 48 to 48)
        for ((i, point) in points.withIndex()) {
            val got = IntArray(3) { c -> px[(point.second * SIZE + point.first) * 4 + c].toInt() and 0xff }
            if (got.indices.any { abs(got[it] - quads[i][it]) > 56 }) return "quadrant $i is ${got.joinToString(",")}, wanted ${quads[i].joinToString(",")}"
        }
        return null
    }
}
