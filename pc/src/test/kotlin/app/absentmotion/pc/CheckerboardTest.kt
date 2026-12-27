package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import app.absentmotion.pc.engine.DesktopNative
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

class CheckerboardTest {
    @Test fun transparentProjectsShowTheSameSquaresAtEverySizeAndPosition() {
        DesktopEngine(File("../shared/assets").canonicalFile, File("..").canonicalFile).use { engine ->
            engine.setScene(Scene.parse("""<scene width="200" height="150" fps="30" totalTime="1000" bgcolor="#00000000"></scene>"""))
            val handle = DesktopEngine::class.java.getDeclaredField("handle").apply { isAccessible = true }.getLong(engine)
            val w = 640
            val h = 420
            for ((scale, dx, dy) in listOf(Triple(2f, 90f, 40f), Triple(2.31f, 33.4f, 21.7f), Triple(6f, -300.5f, -210.25f))) Bitmap().use { bitmap ->
                bitmap.allocPixels(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.PREMUL))
                val pixels = bitmap.peekPixels()!!
                assertTrue(DesktopNative.renderPreview(handle, 100.0, w, h, pixels.addr, pixels.rowBytes.toLong(), scale, dx, dy, 0xff102030.toInt(), 0L, 0, false, 1, 0f, 0, null, FloatArray(0), w / 360f))
                val cell = 25.0 * (w / 360f)
                val left = dx.toDouble()
                val bottom = dy + 150.0 * scale
                var checked = 0
                for (y in 0 until h) for (x in 0 until w) {
                    val u = (x + 0.5 - left) / cell
                    val v = (bottom - y - 0.5) / cell
                    if (abs(u - u.roundToInt()) < 0.02 || abs(v - v.roundToInt()) < 0.02) continue
                    val inside = x >= dx + 1 && y >= dy + 1 && x < dx + 200 * scale - 1 && y < bottom - 1
                    val outside = x < dx - 1 || y < dy - 1 || x > dx + 200 * scale + 1 || y > bottom + 1
                    val expected = if (inside) (if ((floor(u) + floor(v)).toInt() and 1 == 1) 0xffcccccc else 0xffe5e5e5).toInt() else if (outside) 0xff102030.toInt() else continue
                    assertEquals("$scale at $x,$y", Integer.toHexString(expected), Integer.toHexString(bitmap.getColor(x, y)))
                    checked++
                }
                assertTrue(checked > w * h / 2)
            }
        }
    }
}
