package app.absentmotion.media

import java.nio.ByteBuffer
import kotlin.math.ceil

internal class Yuv(
    val y: ByteBuffer, val yRow: Int, val yPixel: Int,
    val u: ByteBuffer, val v: ByteBuffer, val uvRow: Int, val uvPixel: Int,
    val left: Int, val top: Int, val width: Int, val height: Int,
    val alpha: ByteBuffer? = null,
)

internal class LumaFrame(
    val width: Int, val height: Int, val pixels: ByteArray,
    val factor: Int = 1, val sourceWidth: Int = width * factor, val sourceHeight: Int = height * factor,
)

internal const val TRACK_SIDE = 960

internal fun trackFactor(width: Int, height: Int): Int = maxOf(1, ceil(maxOf(width, height) / TRACK_SIDE.toDouble()).toInt())

internal class LumaSums(private val yuv: Yuv, private val factor: Int) {
    val width = maxOf(1, yuv.width / factor)
    val height = maxOf(1, yuv.height / factor)
    val row = IntArray(width)
    private val lines = yuv.y.duplicate()
    private val step = yuv.yPixel
    private val line = ByteArray((yuv.width - 1) * step + 1)
    private val last = yuv.width - 1

    fun read(j: Int) {
        row.fill(0)
        for (dy in 0 until factor) {
            lines.position((minOf(yuv.height - 1, j * factor + dy) + yuv.top) * yuv.yRow + yuv.left * step)
            lines.get(line, 0, line.size)
            for (i in 0 until width) {
                var sum = 0
                for (dx in 0 until factor) sum += line[minOf(last, i * factor + dx) * step].toInt() and 0xFF
                row[i] += sum
            }
        }
    }
}

internal fun Yuv.luma(factor: Int): LumaFrame {
    val sums = LumaSums(this, factor)
    val w = sums.width
    val h = sums.height
    val out = ByteArray(w * h)
    val area = factor * factor
    for (j in 0 until h) {
        sums.read(j)
        for (i in 0 until w) out[j * w + i] = ((sums.row[i] + area / 2) / area).toByte()
    }
    return LumaFrame(w, h, out, factor, width, height)
}
