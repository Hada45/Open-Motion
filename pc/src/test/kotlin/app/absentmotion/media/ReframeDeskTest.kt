package app.absentmotion.media

import android.net.Uri
import app.absentmotion.editor.INTEREST_GRID
import app.absentmotion.editor.ReframePace
import app.absentmotion.editor.ReframeSample
import app.absentmotion.editor.interestCentre
import app.absentmotion.editor.reframePlan
import app.absentmotion.editor.reframeSize
import app.absentmotion.editor.reframed
import app.absentmotion.editor.steadied
import app.absentmotion.editor.videoToScene
import app.absentmotion.model.Pt
import app.absentmotion.model.Scene
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReframeDeskTest {
    private val out = File("build/reframe").absoluteFile.also { it.mkdirs() }
    private val context = android.content.Desk.context
    private val width = 640
    private val height = 360
    private val frames = 90
    private fun ball(frame: Int) = if (frame < 45) 120f + frame * 8f else 520f - (frame - 45) * 2f

    private fun video(): File {
        repeat(frames) { k ->
            val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
            val g = image.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.color = if (k < 45) Color(40, 70, 110) else Color(190, 180, 150)
            g.fillRect(0, 0, width, height)
            g.color = if (k < 45) Color(240, 200, 60) else Color(160, 30, 40)
            g.fill(Ellipse2D.Float(ball(k) - 35, 145f, 70f, 70f))
            g.color = Color.WHITE
            for (n in 0..3) g.fill(Ellipse2D.Float(ball(k) - 25 + n * 14, 160f + n % 2 * 20, 8f, 8f))
            g.dispose()
            ImageIO.write(image, "png", out.resolve("shot-$k.png"))
        }
        val file = out.resolve("shots.mp4")
        assertEquals(0, ProcessBuilder(app.absentmotion.Judge.ffmpeg, "-nostdin", "-v", "error", "-y", "-framerate", "30", "-i", out.resolve("shot-%d.png").path, "-c:v", "libx264", "-crf", "14", "-pix_fmt", "yuv420p", file.path).start().waitFor())
        return file
    }

    private fun scene(uri: String, transform: String = """<location value="${width / 2},${height / 2},0"/>""") = Scene.parse("""<scene title="f" width="$width" height="$height" totalTime="2999" fps="30" bgcolor="#ff000000"><media uri="$uri" type="video/mp4" width="$width" height="$height" duration="3000000" fps="30"/><shape id="1" startTime="0" endTime="2999" fillType="media" fillVideo="$uri" inTime="0" outTime="3000" mediaFillMode="fill" s=".rect"><transform>$transform</transform><property name="size" type="vec2" value="${width / 2},${height / 2}"/></shape><shape id="2" startTime="0" endTime="2999" fillType="color" s=".rect"><transform><location value="320,300,0"/></transform><property name="size" type="vec2" value="20,20"/><fillColor value="#ffffffff"/></shape></scene>""")

    private fun covers(s: Scene, frame: Int) {
        val m = assertNotNull(s.videoToScene(s.layer(1)!!, frame, width, height)).let { s.videoToScene(s.layer(1)!!, frame, width, height)!! }
        val a = m.map(Pt(0f, 0f)); val b = m.map(Pt(width.toFloat(), height.toFloat()))
        assertTrue("frame $frame leaves an edge: $a $b", minOf(a.x, b.x) <= 0.6f && minOf(a.y, b.y) <= 0.6f && maxOf(a.x, b.x) >= s.width - 0.6f && maxOf(a.y, b.y) >= s.height - 0.6f)
    }

    @Test fun aMovingSubjectStaysInAPortraitFrameAcrossACut() = runBlocking {
        val uri = Uri.fromFile(video()).toString()
        val s = scene(uri)
        val seen = ArrayList<Float>()
        val plan = reframePlan(context, s, s.layer(1)!!) { seen += it }!!
        assertEquals(listOf(45), plan.samples.filter { it.cut }.map { cut -> plan.pts.indexOfFirst { it == cut.pts } })
        assertTrue(seen.zipWithNext().all { (a, b) -> b >= a - 1e-4f })
        for (pace in ReframePace.entries) {
            val portrait = s.reframed(1, plan.samples, plan.pts, plan.frames, plan.width, plan.height, 9 to 16, 1f, pace)
            assertEquals(360 to 640, portrait.width to portrait.height)
            var inside = 0
            for (f in 0 until frames) {
                covers(portrait, f)
                val x = portrait.videoToScene(portrait.layer(1)!!, f, width, height)!!.map(Pt(ball(f), 180f)).x
                if (x in 0f..360f) inside++
            }
            assertTrue("$pace keeps the subject in $inside of $frames frames", inside >= frames * (if (pace == ReframePace.Steady) 85 else 95) / 100)
            val other = portrait.layer(2)!!.node.child("transform")!!.child("location")!!["value"]!!.split(',').map { it.toFloat() }
            assertEquals(listOf(180f, 440f), other.take(2))
        }
        val same = s.reframed(1, plan.samples, plan.pts, plan.frames, plan.width, plan.height, null, 1.5f, ReframePace.Normal)
        assertEquals(width to height, same.width to same.height)
        for (f in 0 until frames step 7) covers(same, f)
        val moved = scene(uri, """<location value="100,40,0"/><scale value="0.4,0.4"/><rotation value="90"/>""").let { t -> t.reframed(1, plan.samples, plan.pts, plan.frames, plan.width, plan.height, 1 to 1, 1.2f, ReframePace.Normal) }
        for (f in 0 until frames step 7) covers(moved, f)
    }

    @Test fun aClipThatFillsTheFrameExactlyCanBeReframedAtEverySize() {
        val map = FloatArray(INTEREST_GRID * INTEREST_GRID).also { it[5 * INTEREST_GRID + 20] = 9f }
        val samples = listOf(ReframeSample(0, emptyList(), map, false))
        val sizes = listOf(1280 to 720, 1920 to 1080, 3840 to 2160, 720 to 1280, 1080 to 1920, 1080 to 1080, 854 to 480)
        for ((w, h) in sizes) for ((cw, ch) in sizes) for (format in listOf(null, 9 to 16, 16 to 9, 1 to 1, 4 to 5)) for (cover in listOf(true, false)) {
            val fit = if (cover) maxOf(w / cw.toFloat(), h / ch.toFloat()) else minOf(w / cw.toFloat(), h / ch.toFloat())
            val s = Scene.parse("""<scene width="$w" height="$h" fps="30" totalTime="1000"><shape id="1" startTime="0" endTime="1000" fillType="media" fillVideo="file:///a.mp4" s=".rect"><transform><location value="${w / 2f},${h / 2f},0"/><scale value="$fit,$fit"/></transform><property name="size" type="vec2" value="${cw / 2f},${ch / 2f}"/></shape></scene>""")
            assertTrue(s.reframed(1, samples, listOf(0), listOf(0), cw, ch, format, 1f, ReframePace.Normal).layer(1) != null)
        }
    }

    @Test fun smallMovesStandStillAndBigMovesAreSmooth() {
        val size = floatArrayOf(1080f, 1920f)
        val shaky = List(60) { floatArrayOf(if (it % 2 == 0) 5f else -5f, 0f) }
        assertEquals(1, steadied(shaky, ReframePace.Normal, 30, size).map { it.toList() }.distinct().size)
        val pan = List(90) { floatArrayOf(it * 10f, 0f) }
        val smooth = steadied(pan, ReframePace.Normal, 30, size)
        assertTrue(smooth.zipWithNext().all { (a, b) -> b[0] >= a[0] - 0.01f && b[0] - a[0] < 12f })
        assertEquals(1080 to 1920, reframeSize(1920, 1080, 9 to 16))
        assertEquals(1080 to 1350, reframeSize(1080, 1920, 4 to 5))
        assertEquals(1920 to 1080, reframeSize(1080, 1920, 16 to 9))
        assertEquals(700 to 300, reframeSize(700, 300, null))
        val map = FloatArray(INTEREST_GRID * INTEREST_GRID).also { it[5 * INTEREST_GRID + 20] = 9f }
        assertEquals(20.5f / INTEREST_GRID, interestCentre(map, 0.3f, 1f).x, 0.001f)
        assertEquals(0.5f, interestCentre(FloatArray(INTEREST_GRID * INTEREST_GRID), 0.3f, 1f).x, 0.001f)
        val still = Scene.parse("""<scene width="100" height="100" fps="30" totalTime="999"/>""")
        assertEquals(still, still.reframed(1, listOf(ReframeSample(0, emptyList(), map, false)), listOf(0), listOf(0), 10, 10, null, 1f, ReframePace.Normal))
    }
}
