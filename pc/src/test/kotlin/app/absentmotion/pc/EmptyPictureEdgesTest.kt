package app.absentmotion.pc

import app.absentmotion.pc.engine.DesktopNative
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

class EmptyPictureEdgesTest {
    private fun picture(dots: Boolean): File {
        val image = BufferedImage(1500, 1500, BufferedImage.TYPE_INT_ARGB)
        image.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            paint = GradientPaint(500f, 500f, Color(255, 40, 0, 255), 1000f, 1000f, Color(0, 90, 255, 60))
            fillOval(520, 470, 430, 510)
            dispose()
        }
        if (dots) for (at in listOf(0, 1499)) image.setRGB(at, at, 0x01000000)
        return File.createTempFile("edges", ".png").apply { deleteOnExit(); ImageIO.write(image, "png", this) }
    }

    private fun scene(transform: String) =
        """<scene width="400" height="400" totalTime="999" fps="30" bgcolor="#ff204020"><shape id="1" startTime="0" endTime="999" fillType="media" fillImage="pic" mediaFillMode="fill" s=".rect"><transform><location value="200,200,0" />$transform</transform><property name="size" type="vec2" value="1500,1500" /></shape></scene>"""

    private fun <T> engine(file: File, transform: String, block: (Long) -> T): T {
        val handle = DesktopNative.create()
        try {
            assertTrue(DesktopNative.setPicture(handle, "pic", file.absolutePath, false))
            assertEquals(null, DesktopNative.setScene(handle, scene(transform)))
            return block(handle)
        } finally {
            DesktopNative.destroy(handle)
        }
    }

    private fun still(handle: Long, exact: Boolean) = DesktopNative.still(handle, 0.0, 400, 400, exact)!!

    @Test fun emptyEdgesAreSkippedWithoutChangingThePicture() {
        val plain = picture(false)
        val dotted = picture(true)
        for (transform in listOf("""<scale value="0.5,0.5"/><rotation value="7"/>""", """<scale value="0.93,0.71"/>""", """<rotation value="33"/>""")) {
            var whole = 0L
            val expected = engine(dotted, transform) { handle -> still(handle, true).also { still(handle, false); whole = DesktopNative.gpuBytes(handle) } }
            engine(plain, transform) { handle ->
                val moving = still(handle, false)
                if (whole > 0) assertTrue("$whole ${DesktopNative.gpuBytes(handle)}", DesktopNative.gpuBytes(handle) < whole - 5_000_000)
                assertTrue(moving.indices.maxOf { abs((moving[it].toInt() and 255) - (expected[it].toInt() and 255)) } <= 2)
                assertArrayEquals(expected, still(handle, true))
                DesktopNative.trim(handle)
                assertArrayEquals(expected, still(handle, true))
            }
        }
    }
}
