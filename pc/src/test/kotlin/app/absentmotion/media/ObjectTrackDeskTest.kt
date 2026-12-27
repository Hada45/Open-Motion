package app.absentmotion.media

import android.content.Context
import android.net.Uri
import app.absentmotion.editor.FacePick
import app.absentmotion.editor.FaceSource
import app.absentmotion.editor.FaceState
import app.absentmotion.editor.faceState
import app.absentmotion.editor.followObject
import app.absentmotion.editor.framePts
import app.absentmotion.editor.withFaceSource
import app.absentmotion.engine.EngineThread
import app.absentmotion.model.Scene
import app.absentmotion.model.effects
import java.awt.Color
import java.awt.Graphics2D
import java.awt.Polygon
import java.awt.RenderingHints
import java.awt.geom.AffineTransform
import java.awt.geom.Ellipse2D
import java.awt.geom.RoundRectangle2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ObjectTrackDeskTest {
    private val out = File("build/object-track").absoluteFile.also { it.mkdirs() }
    private val context = object : Context() {
        override fun getExternalFilesDir(type: String?): File = out
    }
    private val width = 384
    private val height = 216
    private val frames = 30
    private val picked = 15

    private class Spot(val x: Float, val y: Float, val w: Float, val h: Float)

    private fun character(g: Graphics2D, s: Spot, hair: Color, k: Int) {
        val u = s.h / 2f
        val saved = g.transform
        g.translate(s.x.toDouble(), s.y.toDouble())
        if (k >= frames / 2) g.scale(-1.0, 1.0)
        g.color = Color(40, 60, 160)
        g.fill(RoundRectangle2D.Float(-u * 0.55f, u * 0.15f, u * 1.1f, u * 0.85f, u * 0.4f, u * 0.4f))
        g.color = Color(255, 224, 196)
        g.fill(Ellipse2D.Float(-u * 0.5f, -u * 0.75f, u, u * 0.95f))
        g.color = hair
        g.fill(Polygon(intArrayOf(-u.toInt() * 6 / 10, -u.toInt() * 3 / 10, 0, u.toInt() * 3 / 10, u.toInt() * 6 / 10, u.toInt() * 5 / 10, -u.toInt() * 5 / 10),
            intArrayOf(-u.toInt() * 4 / 10, -u.toInt(), -u.toInt() * 7 / 10, -u.toInt(), -u.toInt() * 4 / 10, -u.toInt() * 6 / 10, -u.toInt() * 6 / 10), 7))
        for (side in listOf(-1, 1)) {
            g.color = Color.WHITE
            g.fill(Ellipse2D.Float(side * u * 0.22f - u * 0.12f + u * 0.06f, -u * 0.35f, u * 0.24f, u * 0.3f))
            g.color = Color(30, 110, 200)
            g.fill(Ellipse2D.Float(side * u * 0.22f - u * 0.06f + u * 0.1f, -u * 0.3f, u * 0.14f, u * 0.2f))
        }
        g.transform = saved
    }

    private fun car(g: Graphics2D, s: Spot) {
        val w = s.w
        val h = s.h
        val left = s.x - w / 2
        val top = s.y - h / 2
        g.color = Color(200, 30, 40)
        g.fill(RoundRectangle2D.Float(left, top + h * 0.35f, w, h * 0.45f, h * 0.2f, h * 0.2f))
        g.fill(RoundRectangle2D.Float(left + w * 0.2f, top, w * 0.55f, h * 0.45f, h * 0.25f, h * 0.25f))
        g.color = Color(170, 220, 250)
        g.fill(RoundRectangle2D.Float(left + w * 0.26f, top + h * 0.07f, w * 0.2f, h * 0.28f, 4f, 4f))
        g.fill(RoundRectangle2D.Float(left + w * 0.5f, top + h * 0.07f, w * 0.2f, h * 0.28f, 4f, 4f))
        g.color = Color(25, 25, 25)
        for (x in listOf(0.22f, 0.78f)) g.fill(Ellipse2D.Float(left + w * x - h * 0.2f, top + h * 0.6f, h * 0.4f, h * 0.4f))
        g.color = Color(250, 230, 120)
        g.fill(Ellipse2D.Float(left + w - h * 0.12f, top + h * 0.45f, h * 0.1f, h * 0.1f))
    }

    private val cartoon: (Int) -> Spot = { k ->
        val t = k / (frames - 1f)
        val size = 1f + 0.6f * t
        Spot(70f + 240f * t, 108f + 40f * sin(t * 7f), 40f * size, 56f * size)
    }

    private val traffic: (Int) -> Spot = { k ->
        val t = k / (frames - 1f)
        val size = 1f + 0.5f * t
        Spot(60f + 250f * t, 150f - 10f * t, 70f * size, 34f * size)
    }

    private val fast: (Int) -> Spot = { k ->
        val x = (k * 23) % 520
        val bounce = if (x < 260) x else 520 - x
        Spot(40f + bounce * 1.15f, 108f + 50f * sin(k * 0.5f), 30f, 30f)
    }

    private fun video(name: String, draw: (Graphics2D, Int) -> Unit): File {
        repeat(frames) { k ->
            val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
            val g = image.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            draw(g, k)
            g.dispose()
            ImageIO.write(image, "png", out.resolve("$name-$k.png"))
        }
        val file = out.resolve("$name.mp4")
        val process = ProcessBuilder(app.absentmotion.Judge.ffmpeg, "-nostdin", "-v", "error", "-y", "-framerate", "10", "-i", out.resolve("$name-%d.png").path,
            "-vf", "gblur=sigma=0.8", "-c:v", "libx264", "-crf", "18", "-pix_fmt", "yuv420p", file.path).start()
        assertEquals(0, process.waitFor())
        return file
    }

    private fun anime() = video("anime") { g, k ->
        g.color = Color(150, 200, 250)
        g.fillRect(0, 0, width, height)
        g.color = Color(110, 190, 90)
        g.fillRect(0, 160, width, height - 160)
        g.color = Color.WHITE
        g.fill(Ellipse2D.Float(250f, 25f, 90f, 30f))
        character(g, Spot(330f, 120f, 40f, 56f), Color(250, 140, 40), 0)
        character(g, cartoon(k), Color(240, 80, 150), k)
    }

    private fun road() = video("car") { g, k ->
        g.color = Color(170, 210, 240)
        g.fillRect(0, 0, width, height)
        val pan = k * 9
        for (b in 0 until 12) {
            val x = ((b * 70 - pan) % 840 + 840) % 840 - 120
            g.color = if (b % 2 == 0) Color(120, 120, 140) else Color(160, 140, 110)
            g.fillRect(x, 40 + (b * 37) % 50, 60, 140)
            g.color = Color(240, 240, 200)
            for (w in 0 until 4) g.fillRect(x + 10 + (w % 2) * 25, 60 + (b * 37) % 50 + (w / 2) * 30, 12, 14)
        }
        g.color = Color(70, 70, 75)
        g.fillRect(0, 150, width, height - 150)
        g.color = Color(240, 240, 240)
        for (d in 0 until 8) g.fillRect(((d * 60 - pan * 2) % 480 + 480) % 480 - 40, 190, 30, 5)
        car(g, traffic(k))
    }

    private fun ball() = video("fast") { g, k ->
        g.color = Color(30, 30, 60)
        g.fillRect(0, 0, width, height)
        g.color = Color(60, 60, 100)
        for (s in 0 until 30) g.fillRect((s * 97) % width, (s * 53) % height, 6, 6)
        val s = fast(k)
        g.color = Color(255, 210, 0)
        g.fill(Ellipse2D.Float(s.x - s.w / 2, s.y - s.h / 2, s.w, s.h))
        g.color = Color(40, 20, 0)
        val saved = g.transform
        g.transform(AffineTransform.getRotateInstance(k * 0.7, s.x.toDouble(), s.y.toDouble()))
        g.fill(Ellipse2D.Float(s.x - s.w * 0.25f, s.y - s.h * 0.2f, s.w * 0.12f, s.h * 0.18f))
        g.fill(Ellipse2D.Float(s.x + s.w * 0.12f, s.y - s.h * 0.2f, s.w * 0.12f, s.h * 0.18f))
        g.fillRect((s.x - s.w * 0.2f).toInt(), (s.y + s.h * 0.15f).toInt(), (s.w * 0.4f).toInt(), 3)
        g.transform = saved
    }

    private fun scene(uri: String) = Scene.parse("""<scene title="o" width="$width" height="$height" totalTime="${frames * 100 - 1}" fps="10" bgcolor="#ff000000"><media uri="$uri" type="video/mp4" width="$width" height="$height" duration="${frames * 100_000}" fps="10"/><shape id="1" startTime="0" endTime="${frames * 100 - 1}" fillType="media" fillVideo="$uri" inTime="0" outTime="${frames * 100}" mediaFillMode="fill" s=".rect"><transform><location value="${width / 2},${height / 2},0"/></transform><property name="size" type="vec2" value="${width / 2},${height / 2}"/><effect id="absent.objecttrack" hidden="false"><property name="zoom" type="float" value="1"/><property name="position" type="vec2" value="0.5,0.5"/><property name="smoothing" type="float" value="0"/></effect></shape></scene>""")

    private fun track(file: File, truth: (Int) -> Spot, tolerance: Float): FaceSource {
        val uri = Uri.fromFile(file).toString()
        val tracker = ObjectTracker(File("../shared/assets/${ObjectTracker.BACKBONE}").readBytes(), File("../shared/assets/${ObjectTracker.HEAD}").readBytes())
        return tracker.use {
            FrameReader(context, uri).use { reader ->
                val s = scene(uri)
                val wanted = s.framePts(s.layer(1)!!, (0 until frames).toList(), reader.timestamps)
                val start = truth(picked)
                val pick = FacePick(wanted[picked], FaceSpot(start.x, start.y, sqrt(start.w * start.h)))
                val began = System.nanoTime()
                val follow = runBlocking {
                    followObject(pick, start.w, start.h, wanted, 10, width, height, tracker, { batch, deliver ->
                        reader.read(batch) { p, yuv -> deliver(p, yuv.rgb(objectFactor(yuv.width, yuv.height))) }
                    })
                }
                val found = follow.samples.toMap()
                var worst = 0f
                wanted.forEachIndexed { k, p ->
                    val spot = found[p]
                    val real = truth(k)
                    val size = sqrt(real.w * real.h)
                    assertTrue("${file.name} frame $k was kept", spot != null)
                    val off = hypot(spot!!.x - real.x, spot.y - real.y) / size
                    worst = maxOf(worst, off)
                    assertTrue("${file.name} frame $k: box at ${spot.x},${spot.y}, object at ${real.x},${real.y}", off <= tolerance)
                    assertEquals("${file.name} frame $k size", 1f, spot.size / size, 0.45f)
                }
                assertEquals(Long.MIN_VALUE, follow.from)
                assertEquals(Long.MAX_VALUE, follow.to)
                println("${file.name}: ${wanted.size} frames, worst centre error ${"%.2f".format(worst)} of the object size, ${(System.nanoTime() - began) / 1_000_000 / wanted.size} ms a frame")
                FaceSource(uri, width, height, pick, wanted.first(), wanted.last(), follow.samples)
            }
        }
    }

    @Test fun aCartoonCharacterThatTurnsAndGrowsIsFollowed() = runBlocking {
        val file = anime()
        val source = track(file, cartoon, 0.3f)
        val uri = Uri.fromFile(file).toString()
        val tracked = scene(uri).withFaceSource(1, 0, source)
        assertEquals(FaceState.Ready, tracked.faceState(tracked.layer(1)!!, tracked.layer(1)!!.effects[0]))
        val engine = EngineThread(0xff000000.toInt(), context)
        try {
            fun skin(pixels: ByteArray, x: Int, y: Int): Boolean {
                val at = (y * width + x) * 4
                return abs((pixels[at].toInt() and 255) - 255) < 30 && abs((pixels[at + 1].toInt() and 255) - 224) < 30 && abs((pixels[at + 2].toInt() and 255) - 196) < 40
            }
            fun near(pixels: ByteArray, x: Int, y: Int) = (-6..6).any { skin(pixels, x + it, y) }
            for (frame in listOf(2, 27)) {
                val ms = frame * 100 + 50
                val face = cartoon(frame)
                val plain = engine.exportSession(scene(uri).toXml(), app.absentmotion.export.Smoothing(), 10) { still(ms, width, height) }!!
                val moved = engine.exportSession(tracked.toXml(), app.absentmotion.export.Smoothing(), 10) { still(ms, width, height) }!!
                val y = (height / 2 + (cartoon(picked).h / 2 * -0.3f)).toInt()
                assertTrue("frame $frame: the character is off centre without the effect", !near(plain, width / 2, y))
                assertTrue("frame $frame: the character sits in the centre with the effect (it is at ${face.x},${face.y})", near(moved, width / 2, y))
            }
        } finally { engine.close() }
    }

    @Test fun aCarDrivingPastAPanningStreetIsFollowed() {
        track(road(), traffic, 0.3f)
    }

    @Test fun aFastBallIsFollowed() {
        track(ball(), fast, 0.35f)
    }

    @Test fun anObjectThatLeavesTheClipEndsTheTrackWhereItWasLost() {
        val file = video("gone") { g, k ->
            g.color = Color(150, 200, 250)
            g.fillRect(0, 0, width, height)
            g.color = Color(110, 190, 90)
            g.fillRect(0, 160, width, height - 160)
            if (k <= 20) character(g, Spot(120f + k * 4f, 110f, 40f, 56f), Color(240, 80, 150), 0)
        }
        val uri = Uri.fromFile(file).toString()
        val tracker = ObjectTracker(File("../shared/assets/${ObjectTracker.BACKBONE}").readBytes(), File("../shared/assets/${ObjectTracker.HEAD}").readBytes())
        tracker.use {
            FrameReader(context, uri).use { reader ->
                val s = scene(uri)
                val wanted = s.framePts(s.layer(1)!!, (0 until frames).toList(), reader.timestamps)
                val pick = FacePick(wanted[5], FaceSpot(140f, 110f, sqrt(40f * 56f)))
                val follow = runBlocking {
                    followObject(pick, 40f, 56f, wanted, 4, width, height, tracker, { batch, deliver ->
                        reader.read(batch) { p, yuv -> deliver(p, yuv.rgb(objectFactor(yuv.width, yuv.height))) }
                    })
                }
                assertEquals(Long.MIN_VALUE, follow.from)
                assertTrue("the track ends near frame 20, not at ${follow.to}", follow.to in wanted[19]..wanted[21])
                val tracked = s.withFaceSource(1, 0, FaceSource(uri, width, height, pick, wanted.first(), follow.to, follow.samples))
                assertEquals(FaceState.Partial, tracked.faceState(tracked.layer(1)!!, tracked.layer(1)!!.effects[0]))
            }
        }
    }
}
