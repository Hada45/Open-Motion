package app.absentmotion.pc

import android.content.Desk
import app.absentmotion.engine.EngineThread
import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import javax.imageio.ImageIO

class TimeSliceDeskTest {
    private val root = File(System.getProperty("am.repo") ?: "..").canonicalFile
    private val out = File("build/time-slice").canonicalFile

    private fun effect(direction: Int, slices: Int, frames: Float, offset: Float = 0f) = """<effect id="absent.timeslice"><property name="direction" type="float" value="$direction"/>
<property name="slices" type="float" value="$slices"/><property name="frames" type="float" value="$frames"/><property name="offset" type="float" value="$offset"/></effect>"""

    private fun movingBar(effect: String) = Scene.parse("""<scene title="slice" width="320" height="120" fps="30" totalTime="2000" bgcolor="#ff000000">
<shape id="1" startTime="0" endTime="2000" fillType="color" s=".rect">
<transform><location><kf t="0" v="0,60,0"/><kf t="1" v="320,60,0"/></location></transform>
<property name="size" type="vec2" value="8,200"/><fillColor value="#ffffffff"/>$effect</shape></scene>""")

    private fun centre(pixels: IntArray, width: Int, rows: IntRange, bright: (Int) -> Boolean): Double {
        var sum = 0.0
        var n = 0
        for (y in rows) for (x in 0 until width) if (bright(pixels[y * width + x])) { sum += x; n++ }
        return if (n == 0) -1.0 else sum / n
    }

    private fun save(width: Int, height: Int, pixel: (Int, Int) -> Int, file: File) {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until height) for (x in 0 until width) image.setRGB(x, y, pixel(x, y))
        ImageIO.write(image, "png", file)
    }

    private fun stack(top: IntArray, bottom: IntArray, width: Int, height: Int, file: File) =
        save(width, height * 2 + 4, { x, y -> if (y < height) top[y * width + x] else if (y < height + 4) 0x808080 else bottom[(y - height - 4) * width + x] }, file)

    @Test fun keyframedShapeShowsAnEarlierMomentInEverySlice() {
        out.mkdirs()
        DesktopEngine(root.resolve("shared/assets"), root).use { engine -> keyframedShape(engine) }
    }

    private fun keyframedShape(engine: DesktopEngine) {
        fun render(effect: String): IntArray {
            engine.setScene(movingBar(effect), root)
            return (engine.render(1000, 320, 120).raster.dataBuffer as DataBufferInt).data.copyOf()
        }
        val plain = render("")
        assertArrayEquals("no offset draws the plain layer", plain, render(effect(2, 4, 0f)))
        assertArrayEquals("one slice draws the plain layer", plain, render(effect(2, 1, -6f)))
        val sliced = render(effect(2, 4, -6f))
        stack(plain, sliced, 320, 120, out.resolve("shape-before-after.png"))
        val white = { p: Int -> (p and 0xff) > 128 }
        val now = centre(plain, 320, 0 until 120, white)
        assertEquals(160.0, now, 2.0)
        for (k in 0 until 4) {
            val band = centre(sliced, 320, k * 30 + 2 until k * 30 + 28, white)
            assertEquals("slice $k shows the bar ${200 * k} ms earlier", now - 32.0 * k, band, 2.0)
        }
        val reversed = render(effect(3, 4, -6f))
        for (k in 0 until 4) assertEquals(now - 32.0 * (3 - k), centre(reversed, 320, k * 30 + 2 until k * 30 + 28, white), 2.0)
        val rings = render(effect(4, 4, -6f))
        save(320, 120, { x, y -> rings[y * 320 + x] }, out.resolve("shape-rings.png"))
        assertTrue("rings cut the bar", centre(rings, 320, 0 until 10, white) != centre(rings, 320, 55 until 65, white))
    }

    @Test fun videoSlicesShowEarlierFramesInExportAndAfterAJump() = runBlocking {
        out.mkdirs()
        val clip = out.resolve("bar.mp4")
        runCatching {
            ProcessBuilder(app.absentmotion.Judge.ffmpeg, "-v", "error", "-f", "lavfi", "-i", "color=black:s=320x180:r=30:d=2", "-f", "lavfi", "-i", "color=white:s=16x180:r=30:d=2",
                "-filter_complex", "[0][1]overlay=x='n*8':y=0", "-frames:v", "40", "-c:v", "libx264", "-crf", "8", "-g", "15", "-pix_fmt", "yuv420p", "-y", clip.path)
                .redirectErrorStream(true).start().also { it.inputStream.readBytes() }.waitFor()
        }
        assumeTrue("no encoder to make the test clip", clip.length() > 0)
        val uri = clip.toURI().toString().replaceFirst("file:/", "file:///")
        fun scene(effect: String) = Scene.parse("""<scene title="slice" width="320" height="180" fps="30" totalTime="1333" bgcolor="#ff000000">
<media uri="$uri" filename="bar.mp4" title="bar.mp4" type="video/mp4" size="${clip.length()}" orientation="0" duration="1333333" fps="30.00" infoUpdated="1760000000000" width="320" height="180" />
<shape id="1" startTime="0" endTime="1333" fillType="media" fillVideo="$uri" inTime="0" outTime="1333" mediaFillMode="fill" s=".rect">
<transform><location value="160,90,0"/></transform><property name="size" type="vec2" value="160,90"/>$effect</shape></scene>""")
        System.setProperty("am.data", out.resolve("data").path)
        val engine = EngineThread(0xff000000.toInt(), Desk.context)
        try {
            engine.effects.first { it.definitions.isNotEmpty() }
            val sliced = scene(effect(2, 4, -2f))
            val last = sliced.frameStart(30)
            val inOrder = engine.exportSession(sliced.toXml()) {
                var pixels: ByteArray? = null
                for (frame in 0..30) pixels = checkNotNull(still(sliced.frameStart(frame), 320, 180))
                pixels!!
            }
            val jumped = engine.exportSession(sliced.toXml()) { checkNotNull(still(last, 320, 180)) }
            for ((frames, offset) in listOf(0f to -6f, -2f to -4f, -2f to 6f)) {
                val moved = scene(effect(2, 4, frames, offset))
                val shown = engine.exportSession(moved.toXml()) { for (frame in 26..30) still(moved.frameStart(frame), 320, 180); checkNotNull(still(last, 320, 180)) }
                for (k in 0 until 4) {
                    val band = centre(IntArray(shown.size / 4) { shown[it * 4 + 2].toInt() and 255 }, 320, k * 45 + 3 until k * 45 + 42) { it > 128 }
                    assertEquals("offset $offset, $frames frames: slice $k", 247.5 + 8 * (offset + frames * k), band, 9.0)
                }
            }
            val plain = engine.exportSession(scene("").toXml()) { checkNotNull(still(last, 320, 180)) }
            fun ints(rgba: ByteArray) = IntArray(rgba.size / 4) { (rgba[it * 4].toInt() and 255 shl 16) or (rgba[it * 4 + 1].toInt() and 255 shl 8) or (rgba[it * 4 + 2].toInt() and 255) }
            stack(ints(plain), ints(inOrder), 320, 180, out.resolve("video-before-after.png"))
            val white = { p: Int -> (p and 0xff) > 128 }
            val now = centre(ints(plain), 320, 0 until 180, white)
            assertEquals("the plain frame is about frame 30", 247.5, now, 9.0)
            for ((name, pixels) in listOf("in order" to inOrder, "after a jump" to jumped)) for (k in 0 until 4) {
                val band = centre(ints(pixels), 320, k * 45 + 3 until k * 45 + 42, white)
                assertEquals("$name: slice $k shows frame ${30 - 2 * k}", now - 16.0 * k, band, 2.0)
            }
        } finally {
            engine.close()
        }
    }

    @Test fun fullHdVideoTimings() = runBlocking {
        out.mkdirs()
        val clip = out.resolve("hd.mp4")
        runCatching {
            ProcessBuilder(app.absentmotion.Judge.ffmpeg, "-v", "error", "-f", "lavfi", "-i", "testsrc2=s=1920x1080:r=30:d=2", "-frames:v", "60", "-c:v", "libx264", "-crf", "18",
                "-pix_fmt", "yuv420p", "-y", clip.path).redirectErrorStream(true).start().also { it.inputStream.readBytes() }.waitFor()
        }
        assumeTrue("no encoder to make the test clip", clip.length() > 0)
        val uri = clip.toURI().toString().replaceFirst("file:/", "file:///")
        fun scene(effect: String) = Scene.parse("""<scene title="hd" width="1920" height="1080" fps="30" totalTime="2000" bgcolor="#ff000000">
<media uri="$uri" filename="hd.mp4" title="hd.mp4" type="video/mp4" size="${clip.length()}" orientation="0" duration="2000000" fps="30.00" infoUpdated="1760000000000" width="1920" height="1080" />
<shape id="1" startTime="0" endTime="2000" fillType="media" fillVideo="$uri" inTime="0" outTime="2000" mediaFillMode="fill" s=".rect">
<transform><location value="960,540,0"/></transform><property name="size" type="vec2" value="960,540"/>$effect</shape></scene>""")
        System.setProperty("am.data", out.resolve("data-hd").path)
        val engine = EngineThread(0xff000000.toInt(), Desk.context)
        try {
            engine.effects.first { it.definitions.isNotEmpty() }
            val report = StringBuilder()
            for ((name, effect) in listOf("plain" to "", "time slice 12 x -2 frames" to effect(0, 12, -2f))) {
                val s = scene(effect)
                var exportMs = 0L
                var renderMs = 0L
                var last: ByteArray? = null
                engine.exportSession(s.toXml()) {
                    val started = System.nanoTime()
                    for (frame in 0..45) last = checkNotNull(still(s.frameStart(frame), 1920, 1080))
                    exportMs = (System.nanoTime() - started) / 1_000_000
                    val again = System.nanoTime()
                    repeat(10) { checkNotNull(still(s.frameStart(45), 1920, 1080)) }
                    renderMs = (System.nanoTime() - again) / 1_000_000
                }
                val pixels = last!!
                save(480, 270, { x, y -> val i = (y * 4 * 1920 + x * 4) * 4; (pixels[i].toInt() and 255 shl 16) or (pixels[i + 1].toInt() and 255 shl 8) or (pixels[i + 2].toInt() and 255) },
                    out.resolve("hd-${name.substringBefore(' ')}.png"))
                report.append("$name: export ${exportMs / 46.0} ms a frame (46 frames in order), render ${renderMs / 10.0} ms a frame (same frame again)\n")
            }
            out.resolve("timings.txt").writeText(report.toString())
        } finally {
            engine.close()
        }
    }
}
