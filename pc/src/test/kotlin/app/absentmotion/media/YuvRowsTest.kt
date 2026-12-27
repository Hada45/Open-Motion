package app.absentmotion.media

import java.nio.ByteBuffer
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class YuvRowsTest {
    @Test
    fun rowsGiveTheSameNumbersAsSinglePixels() {
        val random = Random(7)
        for (step in 1..2) for (factor in 1..5) for ((width, height) in listOf(64 to 37, 33 to 20, 3 to 2)) {
            val left = 4
            val top = 2
            val stride = (width + left) * step + 5
            val y = ByteBuffer.allocateDirect(stride * (height + top)).also { b -> repeat(b.capacity()) { b.put(it, random.nextInt().toByte()) } }
            val u = ByteBuffer.allocateDirect(stride * (height + top)).also { b -> repeat(b.capacity()) { b.put(it, random.nextInt().toByte()) } }
            val yuv = Yuv(y, stride, step, u, u, stride, 1, left, top, width, height)
            val w = maxOf(1, width / factor)
            val h = maxOf(1, height / factor)
            fun sum(i: Int, j: Int): Int {
                var sum = 0
                for (dy in 0 until factor) for (dx in 0 until factor) {
                    sum += y.get((minOf(height - 1, j * factor + dy) + top) * stride + (left + minOf(width - 1, i * factor + dx)) * step).toInt() and 0xFF
                }
                return sum
            }
            val area = factor * factor
            assertArrayEquals(ByteArray(w * h) { ((sum(it % w, it / w) + area / 2) / area).toByte() }, yuv.luma(factor).pixels)
            val rgb = yuv.rgb(factor).pixels
            for (at in 0 until w * h) {
                val cx = (minOf(width - 1, at % w * factor + factor / 2) + left) / 2
                val cy = (minOf(height - 1, at / w * factor + factor / 2) + top) / 2
                val red = (1.164f * (sum(at % w, at / w).toFloat() / area - 16f) + 1.596f * ((u.get(cy * stride + cx).toInt() and 0xFF) - 128f)).toInt().coerceIn(0, 255)
                assertEquals(red, rgb[at * 3].toInt() and 0xFF)
            }
        }
    }
}
