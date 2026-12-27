package app.absentmotion.ai

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.unit.IntSize
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.desk.DeskProbe
import app.absentmotion.editor.EditorPanel
import app.absentmotion.media.FrameReader
import app.absentmotion.media.FrameSinkSpec
import app.absentmotion.media.MediaEngine
import app.absentmotion.media.luma
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.trimmedTo
import app.absentmotion.ui.editor.EdgeSwipesOff
import app.absentmotion.ui.editor.FixKeys
import app.absentmotion.ui.editor.FixView
import app.absentmotion.ui.editor.drawFix
import app.absentmotion.ui.editor.fixGestures
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

@OptIn(ExperimentalTestApi::class)
class DeskCutoutFixTest {
    private val context = Context()
    private val dir = File("build/cutout-fix").absoluteFile.also { it.deleteRecursively(); it.mkdirs() }
    private val made = mutableListOf<File>()

    @After fun clean() { made.forEach { it.delete() } }

    private fun address(file: File) = Uri.fromFile(file).toString()

    private fun declared(file: File, w: Int, h: Int, turn: Int = 0, extra: Map<String, String> = emptyMap()) =
        MediaDeclaration(XmlNode("media", linkedMapOf("uri" to address(file), "width" to "$w", "height" to "$h", "orientation" to "$turn") + extra))

    private fun photo(w: Int, h: Int): BufferedImage = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB).also { for (y in 0 until h) for (x in 0 until w) it.setRGB(x, y, (x * 255 / w shl 16) or (y * 255 / h shl 8) or 0x40) }

    private fun picture(w: Int, h: Int, turn: Int = 0): Scene {
        val photo = photo(w, h)
        val original = dir.resolve("photo-$w-$turn.png").also { ImageIO.write(photo, "png", it) }
        val cut = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until h) for (x in 0 until w) cut.setRGB(x, y, ((if (x < w / 2) 0 else if (x < w / 2 + 4) 0x60 else 0xFF) shl 24) or (photo.getRGB(x, y) and 0xFFFFFF))
        val result = dir.resolve("cut-$w-$turn.png").also { ImageIO.write(cut, "png", it) }
        val layer = Layer(XmlNode("shape", linkedMapOf("id" to "1", "label" to "Photo", "startTime" to "0", "endTime" to "3000", "fillType" to "media", "fillImage" to address(result), "s" to ".rect"),
            listOf(XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to "300,200,0")))), XmlNode("property", linkedMapOf("name" to "size", "type" to "vec2", "value" to "300,200")))))
            .withAiMark(AiKind.Background, address(original), address(result), null, declared(original, w, h, turn))
        return Scene(Scene.create("Cut", 600, 400, 30, 0xFF204030.toInt()).withMedia(declared(result, w, h, turn)).node.let { it.copy(children = it.children + layer.node) })
    }

    private fun FixSession.line(add: Boolean, x0: Float, y0: Float, x1: Float, y1: Float, r: Float, span: FixSpan = FixSpan.Onward, next: Long = Long.MAX_VALUE, cling: Boolean = false) {
        begin(add, 0f, cling)
        leg(x0, y0, r, x0, y0, r)
        leg(x0, y0, r, x1, y1, r)
        end(span, next)
    }

    @Test fun aCorrectedPictureIsWrittenInFullSizeAndTheRestStaysTheSame() = runBlocking {
        val scene = picture(2600, 1300)
        val target = scene.layer(1)!!.fixTarget!!
        val work = FixWork.open(context, scene, target, 0)
        val s = work.session
        assertTrue("${s.width}", s.width in 1280..2048)
        val k = s.width / 2600f
        s.line(true, 500 * k, 600 * k, 800 * k, 600 * k, 100 * k)
        s.line(false, 2000 * k, 600 * k, 2200 * k, 600 * k, 100 * k)
        val output = work.write { _, _ -> }.also { made += it.file }
        work.close()
        val before = ImageIO.read(dir.resolve("cut-2600-0.png"))
        val after = ImageIO.read(output.file)
        assertEquals(2600 to 1300, after.width to after.height)
        val photo = photo(2600, 1300)
        assertEquals("brought back in the photo's own colours", photo.getRGB(650, 600), after.getRGB(650, 600))
        assertEquals(0, after.getRGB(2100, 600) ushr 24)
        for ((x, y) in listOf(1302 to 600, 1400 to 100, 650 to 200, 2500 to 1200, 100 to 100)) {
            val a = before.getRGB(x, y)
            val b = after.getRGB(x, y)
            assertEquals("$x $y", a ushr 24, b ushr 24)
            if (a ushr 24 != 0) assertTrue("$x $y", listOf(0, 8, 16).all { abs((a shr it and 255) - (b shr it and 255)) <= 2 })
        }
        val edge = (690..710).map { after.getRGB(650, it) ushr 24 }
        assertTrue("$edge", edge.first() > 200 && edge.last() < 60 && edge.zipWithNext().all { (a, b) -> a >= b })
        val fixed = scene.fixing(target, output.declaration) { it.withFix(target.attribute, target.uri, output.declaration.uri, s.width, s.height, s.flat().patches(), scene.media(target.uri)) }
        val again = FixWork.open(context, fixed, fixed.layer(1)!!.fixTarget!!, 0)
        assertEquals(255, again.session.shown((600 * k).toInt() * s.width + (650 * k).toInt()))
        assertEquals(0, again.session.shown((600 * k).toInt() * s.width + (2100 * k).toInt()))
        again.session.line(true, 2000 * k, 600 * k, 2200 * k, 600 * k, 130 * k)
        val second = again.write { _, _ -> }.also { made += it.file }
        again.close()
        assertEquals("the removed spot comes back from the photo", photo.getRGB(2100, 600), ImageIO.read(second.file).getRGB(2100, 600))
    }

    @Test fun aMissingOriginalIsSaidInsteadOfGuessed() = runBlocking {
        val scene = picture(300, 200)
        dir.resolve("photo-300-0.png").delete()
        val failed = runCatching { FixWork.open(context, scene, scene.layer(1)!!.fixTarget!!, 0) }
        assertTrue("${failed.getOrNull()}", failed.isFailure)
        val video = clip(true)
        dir.resolve("clip.mp4").delete()
        assertTrue(runCatching { FixWork.open(context, video, video.layer(3)!!.fixTarget!!, 0) }.isFailure)
    }

    @Test fun turnedPicturesAreCorrectedWhereTheyAreSeen() = runBlocking {
        for (turn in listOf(90, 180, 270)) {
            val scene = picture(400, 200, turn)
            val work = FixWork.open(context, scene, scene.layer(1)!!.fixTarget!!, 0)
            val s = work.session
            assertEquals(if (turn == 180) 400 to 200 else 200 to 400, s.width to s.height)
            val (u, v) = frameToView(80 / 400f, 60 / 200f, turn)
            s.line(true, u * s.width, v * s.height, u * s.width, v * s.height, 14f)
            val after = ImageIO.read(work.write { _, _ -> }.also { made += it.file }.file)
            work.close()
            assertEquals(400 to 200, after.width to after.height)
            assertEquals("$turn", 255, after.getRGB(80, 60) ushr 24)
            assertEquals("$turn", photo(400, 200).getRGB(80, 60), after.getRGB(80, 60))
            assertEquals("$turn", 0, after.getRGB(120, 60) ushr 24)
            assertEquals("$turn", 0, after.getRGB(80, 100) ushr 24)
        }
    }

    private val wide = 480
    private val high = 270

    private fun place(k: Int) = 60 + k * 6 to 80 + k * 2

    private fun video(name: String, frames: Int, start: String? = null, pixel: (Int, Int, Int) -> Int): File {
        val file = dir.resolve(name)
        MediaEngine.current.frameSink(file, FrameSinkSpec(wide, high, "rgb24", "30", start)).use { sink ->
            val bytes = ByteArray(wide * high * 3)
            for (k in 0 until frames) {
                for (i in 0 until wide * high) { val c = pixel(k, i % wide, i / wide); bytes[3 * i] = (c shr 16).toByte(); bytes[3 * i + 1] = (c shr 8).toByte(); bytes[3 * i + 2] = c.toByte() }
                sink.output.write(bytes)
            }
            sink.output.flush()
            check(sink.finish())
        }
        return file
    }

    private val noise = java.util.Random(3).let { r -> val v = FloatArray(200 * 200) { r.nextFloat() * 255 }; boxed(v, 200, 200, 1) }

    private fun clip(coded: Boolean, turn: Int = 0, from: Int = 0): Scene {
        val clip = video("clip.mp4", 40) { k, x, y ->
            val (px, py) = place(k)
            if (x in px until px + 70 && y in py until py + 60) { val v = noise[(y - py + 20) * 200 + x - px + 20].toInt(); (v shl 16) or (v / 2 shl 8) or 0x20 } else { val v = 60 + noise[(y / 2) * 200 + x % 200].toInt() / 3; (0x20 shl 16) or (v shl 8) or v }
        }
        val alpha = ByteArray(wide * high) { if (it % wide in 380 until 460 && it / wide in 40 until 240) -1 else 0 }
        val codes = if (coded) encodeMatte(alpha, wide, high) else alpha
        val matte = video("matte-$coded-$from.mp4", if (from > 0) 41 - from else 40, if (from > 0) String.format(java.util.Locale.US, "%.6f", from / 30.0) else null) { k, x, y ->
            if (from > 0 && k == 0) 0 else (codes[y * wide + x].toInt() and 255).let { (it shl 16) or (it shl 8) or it }
        }
        val time = mapOf("duration" to "${40 * 1_000_000L / 30}", "fps" to "30.00", "type" to "video/mp4")
        val layer = Layer(XmlNode("shape", linkedMapOf("id" to "1", "label" to "Clip", "startTime" to "0", "endTime" to "1333", "fillType" to "media", "fillVideo" to address(clip), "inTime" to "${from * 1000 / 30}", "outTime" to "1333", "mediaFillMode" to "fill", "s" to ".rect"),
            listOf(XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to "240,135,0")))), XmlNode("property", linkedMapOf("name" to "size", "type" to "vec2", "value" to "240,135")))))
        val plain = Scene(Scene.create("Cut", wide, high, 30, 0xFF204030.toInt()).withMedia(declared(clip, wide, high, turn, time)).node.let { it.copy(children = it.children + layer.node) })
        val cut = plain.withVideoMatte(plain.layer(1)!!, declared(matte, wide, high, extra = time), wide, high, 2, 3)!!.update(3) { it.withAiMark(AiKind.Video, null, null) }
        return if (coded) cut else cut.update(3) { g -> g.copy(node = g.node.withChild("scene", g.nested!!.update(2) { it.copy(node = it.node.with("matteEdge", null)) }.node)) }
    }

    private fun lumas(uri: String): List<ByteArray> = runBlocking {
        FrameReader(context, uri).use { reader -> ArrayList<ByteArray>().also { out -> reader.timestamps.toList().chunked(16).forEach { batch -> reader.read(batch) { _, yuv -> out += yuv.luma(1).pixels } } } }
    }

    private fun ByteArray.seen(x: Int, y: Int, coded: Boolean): Int = (((this[y * wide + x].toInt() and 255) - 16) * 255 / 219).coerceIn(0, 255).let { if (coded) plainAlpha(it) else it }

    @Test fun aCorrectionInAVideoFollowsWhatItWasPaintedOn() = runBlocking {
        for ((coded, cling) in listOf(true to false, true to true, false to true)) {
            val scene = clip(coded)
            val target = scene.layer(3)!!.fixTarget!!
            val work = FixWork.open(context, scene, target, 340)
            val s = work.session
            assertEquals(wide to high, s.width to s.height)
            assertEquals(40, work.count)
            assertEquals(10, work.index)
            val (px, py) = place(10)
            s.line(true, px + 20f, py + 30f, px + 50f, py + 30f, 18f, next = work.next(), cling = cling)
            s.line(false, 420f, 100f, 420f, 100f, 16f, FixSpan.Whole, work.next(), cling)
            work.go(25)
            val (qx, qy) = place(25)
            assertEquals("already seen in the view", 255, s.shown((qy + 30) * wide + qx + 35))
            assertEquals(0, s.shown((py + 30) * wide + px + 10))
            val output = work.write { _, _ -> }.also { made += it.file }
            work.close()
            val before = lumas(target.uri)
            val after = lumas(output.declaration.uri)
            assertEquals(before.size, after.size)
            assertEquals(DeskProbe.of(File(Uri.parse(target.uri).path!!)).streams[0].durationUs.toDouble(), DeskProbe.of(output.file).streams[0].durationUs.toDouble(), 40_000.0)
            for (k in after.indices) {
                val (x, y) = place(k)
                assertTrue("$coded $k", if (k < 10) after[k].seen(x + 35, y + 30, coded) < 20 else after[k].seen(x + 35, y + 30, coded) > 235)
                assertTrue("$coded $k beside it", after[k].seen(x + 35, y - 14, coded) < 20)
                assertTrue("$coded $k removed everywhere", after[k].seen(420, 100, coded) < 20)
                assertTrue("$coded $k kept", after[k].seen(420, 180, coded) > 235)
                var off = 0
                for (yy in 0 until high step 3) for (xx in 0 until wide step 3) if (xx > x + 90 && (xx < 395 || yy > 130) && abs((before[k][yy * wide + xx].toInt() and 255) - (after[k][yy * wide + xx].toInt() and 255)) > 14) off++
                assertTrue("$coded $k: $off points changed elsewhere", off < 12)
            }
        }
    }

    @Test fun uprightPhoneVideosAreCorrectedWhereTheyAreSeen() = runBlocking {
        for (turn in listOf(90, 180, 270)) {
            val scene = clip(true, turn)
            val work = FixWork.open(context, scene, scene.layer(3)!!.fixTarget!!, 340)
            val s = work.session
            assertEquals(if (turn == 180) wide to high else high to wide, s.width to s.height)
            fun seen(x: Int, y: Int): Pair<Float, Float> = frameToView(x / wide.toFloat(), y / high.toFloat(), turn).let { (u, v) -> u * s.width to v * s.height }
            val (px, py) = place(10)
            val (x, y) = seen(px + 35, py + 30)
            s.line(true, x, y, x, y, 18f, next = work.next(), cling = true)
            val (kx, ky) = seen(420, 100)
            assertEquals("$turn the mask is turned with the video", 255, s.shown(ky.toInt() * s.width + kx.toInt()))
            work.go(25)
            val (qx, qy) = place(25)
            val (gx, gy) = seen(qx + 35, qy + 30)
            assertEquals("$turn", 255, s.shown(gy.toInt() * s.width + gx.toInt()))
            val output = work.write { _, _ -> }.also { made += it.file }
            work.close()
            val after = lumas(output.declaration.uri)
            assertTrue("$turn", after[25].seen(qx + 35, qy + 30, true) > 235)
            assertTrue("$turn", after[5].seen(place(5).first + 35, place(5).second + 30, true) < 20)
            assertTrue("$turn", after[25].seen(420, 180, true) > 235 && after[25].seen(300, 30, true) < 20)
        }
    }

    @Test fun aClipThatWasTrimmedFirstKeepsItsTimes() = runBlocking {
        val scene = clip(true, from = 15)
        val target = scene.layer(3)!!.fixTarget!!
        val work = FixWork.open(context, scene, target, 200)
        val s = work.session
        val stamps = FrameReader(context, target.uri).use { it.timestamps }
        assertEquals(0L, stamps[0])
        assertEquals("the black frame at the start is no frame of the clip", stamps.size - 1, work.count)
        val k = (work.timeUs * 30 / 1_000_000.0).let { kotlin.math.round(it).toInt() }
        assertTrue("$k", k in 20..22)
        val (px, py) = place(k)
        s.line(true, px + 20f, py + 30f, px + 50f, py + 30f, 16f, FixSpan.Whole, work.next(), true)
        val output = work.write { _, _ -> }.also { made += it.file }
        work.close()
        val after = FrameReader(context, output.declaration.uri).use { it.timestamps }
        assertEquals(stamps.size, after.size)
        for (i in stamps.indices) assertEquals("$i", stamps[i].toDouble(), after[i].toDouble(), 2_000.0)
        val seen = lumas(output.declaration.uri)
        for (i in 1 until seen.size step 6) {
            val (x, y) = place(14 + i)
            assertTrue("$i", seen[i].seen(x + 35, y + 30, true) > 235 && seen[i].seen(420, 180, true) > 235)
            assertTrue("$i beside it", seen[i].seen(x + 35, y - 14, true) < 20)
        }
    }

    @Test fun goingFrameByFrameShowsTheSameAsJumping() = runBlocking {
        val scene = clip(true)
        val target = scene.layer(3)!!.fixTarget!!
        val steps = FixWork.open(context, scene, target, 340)
        val jumps = FixWork.open(context, scene, target, 340)
        val (px, py) = place(10)
        for (work in listOf(steps, jumps)) work.session.line(true, px + 20f, py + 30f, px + 50f, py + 30f, 18f, next = work.next(), cling = true)
        for (k in listOf(11, 12, 13, 14, 13, 9, 8)) {
            steps.go(k)
            assertEquals(k, steps.index)
            val plain = FixWork.open(context, scene, target, 0).also { it.go(k); it.close() }.session.frame
            assertEquals(plain.time, steps.session.frame.time)
            assertArrayEquals("$k", plain.picture, steps.session.frame.picture)
            assertArrayEquals("$k", plain.base, steps.session.frame.base)
        }
        steps.go(14)
        jumps.go(14)
        fun seen(work: FixWork) = ByteArray(wide * high) { work.session.shown(it).toByte() }
        assertArrayEquals(seen(jumps), seen(steps))
        steps.close()
        jumps.close()
    }

    @Test fun cuttingTheClipShowsOnlyItsOwnFrames() = runBlocking {
        val scene = clip(true).update(3) { it.trimmedTo(500, 1000) }
        val work = FixWork.open(context, scene, scene.layer(3)!!.fixTarget!!, 700)
        work.close()
        assertTrue("${work.range}", work.range.first in 14..16 && work.range.last in 28..31)
        assertTrue("${work.index}", work.index in 20..22)
    }

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        val out = File("build/ui-shots/cutout-fix").also { it.mkdirs() }
        ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", out.resolve("$name.png"))
    }

    private fun ComposeUiTest.ready() {
        waitUntil(timeoutMillis = 60_000) { mainClock.advanceTimeBy(50); Thread.sleep(10); FixKeys.owner?.view != null }
        waitForIdle()
    }

    @Test fun theBrushOpensFromTheEffectsRowPaintsUndoesAndIsKeptByDone() {
        for ((w, h) in listOf(1280 to 800, 430 to 900)) runSkikoComposeUiTest(size = Size(w.toFloat(), h.toFloat())) {
            app.absentmotion.ui.home.sessionAllowed = false
            val app = DeskAppState()
            setContent { DeskApp(app) }
            val scene = picture(1200, 800)
            val id = app.store.create(scene)
            try {
                runBlocking { app.openNow(id) }
                waitUntil(timeoutMillis = 30_000) { app.engine.frame != null }
                mainClock.advanceTimeBy(1000)
                val editor = app.editor!!
                runOnIdle { editor.selectedId = 1; editor.panel = EditorPanel.Effects }
                mainClock.advanceTimeBy(600)
                if (w > 1000) onAllNodesWithText("Fix with a brush").onFirst().performClick() else runOnIdle { editor.fixCutout(1) }
                ready()
                shot("$w-open")
                val canvas = onNodeWithTag("cutout-fix")
                val size = canvas.fetchSemanticsNode().size
                val fit = minOf(size.width / 1200f, size.height / 800f)
                fun at(x: Float, y: Float) = Offset(size.width / 2f + (x - 600) * fit, size.height / 2f + (y - 400) * fit)
                canvas.performMouseInput { moveTo(at(200f, 400f)); press(); for (k in 1..10) moveTo(at(200f + k * 20, 400f), 16); release() }
                waitForIdle()
                shot("$w-painted")
                onAllNodesWithText("Remove").onLast().performClick()
                canvas.performMouseInput { moveTo(at(900f, 400f)); press(); moveTo(at(960f, 400f), 16); release() }
                waitForIdle()
                onAllNodesWithContentDescription("Show the result").onLast().performClick()
                mainClock.advanceTimeBy(200)
                shot("$w-result")
                onAllNodesWithContentDescription("Undo").onLast().performClick()
                waitForIdle()
                onAllNodesWithText("Done").onLast().performClick()
                waitUntil(timeoutMillis = 60_000) { mainClock.advanceTimeBy(50); Thread.sleep(10); editor.cutoutFix == null }
                val layer = editor.scene.layer(1)!!
                val fixed = File(Uri.parse(layer.node["fillImage"]!!).path!!).also { made += it }
                val picture = ImageIO.read(fixed)
                assertEquals(255, picture.getRGB(300, 400) ushr 24)
                assertEquals("undone before Done", 255, picture.getRGB(930, 400) ushr 24)
                assertNotNull(layer.fixMark)
                runOnIdle { editor.undo() }
                assertNull("one undo step", editor.scene.layer(1)!!.fixMark)
                runOnIdle { editor.redo(); editor.fixCutout(1) }
                ready()
                onAllNodesWithText("Clear corrections").onLast().performClick()
                waitForIdle()
                onAllNodesWithText("Done").onLast().performClick()
                waitUntil(timeoutMillis = 30_000) { mainClock.advanceTimeBy(50); Thread.sleep(10); editor.cutoutFix == null }
                assertEquals(scene.layer(1)!!.node, editor.scene.layer(1)!!.node)
                runOnIdle { editor.fixCutout(1) }
                ready()
                canvas.performMouseInput { moveTo(at(200f, 400f)); press(); release() }
                waitForIdle()
                onAllNodesWithText("Cancel").onLast().performClick()
                mainClock.advanceTimeBy(500)
                assertNotNull("asks before strokes are lost", editor.cutoutFix)
                shot("$w-discard")
                onAllNodesWithText("Keep editing").onLast().performClick()
                mainClock.advanceTimeBy(500)
                assertEquals(1, FixKeys.owner!!.view!!.session.pieces.size)
                onAllNodesWithText("Cancel").onLast().performClick()
                mainClock.advanceTimeBy(500)
                onAllNodesWithText("Discard").onLast().performClick()
                mainClock.advanceTimeBy(500)
                assertNull(editor.cutoutFix)
                assertEquals("Cancel changes nothing", scene.layer(1)!!.node, editor.scene.layer(1)!!.node)
                runBlocking { app.closeEditor() }
            } finally { runCatching { app.store.delete(id) } }
        }
    }

    @Test fun edgeSwipesComeBackWhenTheViewCloses() {
        var open by mutableStateOf(false)
        val handles = listOf(android.graphics.Rect(0, 10, 48, 74))
        val screen = object : android.view.View() { override val width = 600; override val height = 400 }.also { it.systemGestureExclusionRects = handles }
        runSkikoComposeUiTest(size = Size(600f, 400f)) {
            setContent { CompositionLocalProvider(LocalView provides screen) { if (open) EdgeSwipesOff(IntSize(600, 400), Offset.Zero) } }
            runOnIdle { open = true }
            waitForIdle()
            assertEquals(2, screen.systemGestureExclusionRects.size)
            runOnIdle { open = false }
            waitForIdle()
            assertEquals("the preview's own zones", handles, screen.systemGestureExclusionRects)
        }
    }

    @Test fun twoFingersZoomAndNeverPaint() {
        val session = FixSession(300, 200, true, FixFrame(0, IntArray(60_000) { -0x7F7F80 }, ByteArray(60_000)))
        val view = FixView(session)
        val taps = ArrayList<Int>()
        runSkikoComposeUiTest(size = Size(600f, 400f)) {
            setContent { Canvas(Modifier.fillMaxSize().testTag("cutout-fix").pointerInput(view) { fixGestures(view, {}, { taps += it }) }) { drawFix(view) } }
            onNodeWithTag("cutout-fix").performTouchInput {
                down(0, Offset(250f, 200f)); down(1, Offset(350f, 200f))
                for (k in 1..10) { moveTo(0, Offset(250f - k * 10, 200f)); moveTo(1, Offset(350f + k * 10, 200f)) }
                up(0); up(1)
            }
            waitForIdle()
            assertTrue("${view.zoom}", view.zoom > 2f)
            assertTrue(session.pieces.isEmpty())
            onNodeWithTag("cutout-fix").performTouchInput { down(Offset(300f, 200f)); for (k in 1..6) moveTo(Offset(300f + k * 8, 200f)); up() }
            waitForIdle()
            assertEquals(1, session.pieces.size)
            assertEquals(255, session.shown(100 * 300 + 152))
            onNodeWithTag("cutout-fix").performTouchInput { down(Offset(300f, 100f)); up() }
            waitForIdle()
            assertEquals("a tap paints one spot", 2, session.pieces.size)
            val zoom = view.zoom
            onNodeWithTag("cutout-fix").performTouchInput { down(0, Offset(250f, 200f)); down(1, Offset(350f, 200f)); up(0); up(1) }
            onNodeWithTag("cutout-fix").performTouchInput { down(0, Offset(250f, 200f)); down(1, Offset(350f, 200f)); down(2, Offset(300f, 250f)); up(0); up(1); up(2) }
            waitForIdle()
            assertEquals(listOf(2, 3), taps)
            assertEquals(zoom, view.zoom)
            assertEquals("finger taps never paint", 2, session.pieces.size)
            onNodeWithTag("cutout-fix").performTouchInput { down(0, Offset(200f, 300f)); for (k in 1..20) moveTo(0, Offset(200f + k * 6, 300f)); down(1, Offset(500f, 380f)); for (k in 21..30) moveTo(0, Offset(200f + k * 6, 300f)); up(1); up(0) }
            waitForIdle()
            assertEquals("a late second touch does not cost the stroke", 3, session.pieces.size)
            assertEquals(zoom, view.zoom)
            fun shown() = onNodeWithTag("cutout-fix").captureToImage().toAwtImage().let { it.getRGB(0, 0, it.width, it.height, null, 0, it.width) }
            val quick = shown()
            runOnIdle { view.sizeShare = 0.7f }
            waitForIdle()
            assertTrue("the size is seen while it changes", view.tuning && !shown().contentEquals(quick))
            runOnIdle { view.keep() }
            waitForIdle()
            assertArrayEquals(quick, shown())
            runOnIdle { session.touchAll(); view.tick++ }
            waitForIdle()
            assertArrayEquals("painting refreshes everything it changed", shown(), quick)
        }
    }
}
