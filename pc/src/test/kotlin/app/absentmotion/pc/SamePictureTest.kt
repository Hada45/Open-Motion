package app.absentmotion.pc

import androidx.compose.ui.unit.IntSize
import app.absentmotion.engine.EngineThread
import app.absentmotion.engine.PreviewView
import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import app.absentmotion.pc.engine.DesktopNative
import app.absentmotion.ui.editor.PlayPace
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

class SamePictureTest {
    private val root = File("..").canonicalFile
    private val width = 320
    private val height = 180

    private class Preview(val engine: DesktopEngine, val width: Int, val height: Int) {
        val handle = DesktopEngine::class.java.getDeclaredField("handle").apply { isAccessible = true }.getLong(engine)
        private val bitmap = Bitmap().also { it.allocPixels(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.PREMUL, ColorSpace.sRGB)) }
        var scale = 1f
        var selected = 0L

        init {
            DesktopNative.setPlaying(handle, true)
            DesktopNative.setMoving(handle, true)
            DesktopNative.setAccurateBlur(handle, false)
        }

        fun draw(timeMs: Double): ByteArray {
            val pixels = bitmap.peekPixels()!!
            assertTrue(DesktopNative.renderPreview(handle, timeMs, width, height, pixels.addr, pixels.rowBytes.toLong(), scale, 0f, 0f, 0xff101010.toInt(), selected, 8, false, 1, 0f, 0, null, floatArrayOf(), 1f))
            return bitmap.readPixels()!!
        }

        fun same(timeMs: Double): Boolean =
            DesktopNative.samePreview(handle, timeMs, 0L, width, height, scale, 0f, 0f, 0xff101010.toInt(), selected, 8, false, 1, 0f, 0, null, floatArrayOf(), 1f)
    }

    private fun <T> preview(block: Preview.() -> T): T = DesktopEngine(root.resolve("shared/assets"), root).use { Preview(it, width, height).block() }

    private val picture: String by lazy {
        val image = BufferedImage(160, 120, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 120) for (x in 0 until 160) image.setRGB(x, y, (x * 255 / 160 shl 16) or (y * 255 / 120 shl 8) or (if ((x / 8 + y / 8) % 2 == 0) 200 else 40))
        File.createTempFile("same-picture", ".png").also { ImageIO.write(image, "png", it); it.deleteOnExit() }.toURI().toString().replaceFirst("file:/", "file:///")
    }

    private fun layer(id: Int, place: String = """<location value="160,90,0"/>""", rest: String = "", start: Int = 0, end: Int = 2000, kind: String = "shape", size: String = "120,80") =
        """<$kind id="$id" startTime="$start" endTime="$end" fillType="media" mediaFillMode="stretch" s=".rect" fillImage="$picture"><transform>$place</transform><property name="size" type="vec2" value="$size"/>$rest</$kind>"""

    private fun scene(content: String) = Scene.parse("""<scene width="$width" height="$height" fps="60" totalTime="2000" bgcolor="#ff000000">$content</scene>""")

    private fun moving(from: Int, to: Int) = """<location><kf t="${from / 2000.0}" v="60,90,0"/><kf t="${to / 2000.0}" v="250,90,0"/></location>"""

    private fun text(rest: String = "") = """<text id="2" startTime="0" endTime="2000" size="30"><transform><location value="160,90,0"/></transform><fillColor value="#ffffffff"/><content>Same picture</content>$rest</text>"""

    private fun group(child: String, place: String = """<location value="160,90,0"/>""", rest: String = "") =
        """<embedScene id="9" startTime="0" endTime="2000"><transform>$place</transform><scene width="$width" height="$height" totalTime="2000" fps="60" retime="off" bgcolor="#00000000">$child</scene>$rest</embedScene>"""

    private fun effect(id: String, vararg values: Pair<String, Any>) = """<effect id="absent.$id" hidden="false">""" +
        values.joinToString("") { (name, v) -> """<property name="$name" type="float" value="$v"/>""" } + "</effect>"

    @Test fun onlyWhatReallyStandsStillIsCalledTheSame() = preview {
        fun check(name: String, content: String, first: Double, next: Double, expected: Boolean) {
            engine.setScene(scene(content))
            val before = draw(first)
            assertEquals(name, expected, same(next))
            if (expected) assertTrue("$name: the picture changed", before.contentEquals(draw(next)))
        }
        check("a still picture", layer(1), 500.0, 516.0, true)
        check("still text", text(), 500.0, 1200.0, true)
        check("a moving picture", layer(1, moving(0, 1000)), 500.0, 516.0, false)
        check("a picture that arrived", layer(1, moving(0, 400)), 500.0, 516.0, true)
        check("a picture that will move", layer(1, moving(1000, 1500)), 500.0, 516.0, true)
        check("going back in time", layer(1), 516.0, 500.0, false)
        check("a layer that begins", layer(1) + layer(2, start = 510), 500.0, 516.0, false)
        check("a layer that ended", layer(1) + layer(2, end = 505), 500.0, 516.0, false)
        check("a child of a moving parent", layer(1, """<location value="0,0,0"/>""", """<parent id="3"/>""").replace("<shape id=\"1\"", "<shape id=\"1\" parent=\"3\"") +
            """<nullobj id="3" startTime="0" endTime="2000"><transform>${moving(0, 1000)}</transform></nullobj>""", 500.0, 516.0, false)
        check("an effect without time", layer(1, rest = effect("blur", "strength" to 0.4)), 500.0, 516.0, true)
        check("an effect with a changing value", layer(1, rest = """<effect id="absent.blur" hidden="false"><property name="strength" type="float"><kf t="0" v="0"/><kf t="1" v="1"/></property></effect>"""), 500.0, 516.0, false)
        check("a shaking layer", layer(1, rest = effect("autoshake")), 500.0, 516.0, false)
        check("motion blur", layer(1, rest = effect("motionblur")), 500.0, 516.0, false)
        check("changing text", text("""<effect id="absent.countupdown" hidden="false"/>"""), 500.0, 516.0, false)
        check("a still group", group(layer(1)), 500.0, 516.0, true)
        check("a group with something moving inside", group(layer(1, moving(0, 1000))), 500.0, 516.0, false)
        check("a moving group", group(layer(1), moving(0, 1000)), 500.0, 516.0, false)
        check("a shaking group", group(layer(1), rest = effect("autoshake")), 500.0, 516.0, false)
        val child = layer(1, """<location value="0,0,0"/>""").replace("<shape id=\"1\"", "<shape id=\"1\" parent=\"3\"")
        fun parent(kind: String, end: Int, passed: String) = """<$kind id="3" startTime="0" endTime="$end"><transform><location value="160,90,0"/></transform>$passed</$kind>"""
        fun passed(id: String, vararg values: Pair<String, Any>) = effect(id, *values).replace("hidden=\"false\"", "hidden=\"false\" applyToChildren=\"true\"")
        check("a null that passes an effect without time to its child", child + parent("nullobj", 2000, passed("invert")), 500.0, 516.0, true)
        check("a null that passes a moving effect to its child", child + parent("nullobj", 2000, passed("wavewarp", "speed" to 2)), 500.0, 516.0, false)
        check("a null that passes a changing value to its child", child + parent("nullobj", 2000, """<effect id="absent.blur" hidden="false" applyToChildren="true"><property name="strength" type="float"><kf t="0" v="0"/><kf t="1" v="1"/></property></effect>"""), 500.0, 516.0, false)
        check("an ended parent that passes a moving effect to its child", child + parent("shape", 400, passed("wavewarp", "speed" to 2)), 500.0, 516.0, false)
        check("a camera", layer(1) + """<camera id="4" startTime="0" endTime="2000"><transform><location value="160,90,-300"/></transform></camera>""", 500.0, 516.0, false)
    }

    @Test fun everyChangeFromOutsideDrawsAgain() = preview {
        val still = scene(layer(1))
        fun ready(at: Double = 500.0) { engine.setScene(still); draw(at); assertTrue("nothing changed", same(at + 16)) }
        ready()
        scale = 1.5f
        assertEquals("zoomed", false, same(516.0))
        scale = 1f
        selected = 1
        assertEquals("selected", false, same(516.0))
        selected = 0
        assertTrue(same(516.0))
        engine.setScene(still)
        assertEquals("the project was set again", false, same(516.0))
        ready()
        DesktopNative.loadEffect(handle, engine.definitions.first { it.key == "blur" || it.id.endsWith(".blur") }.runtimeXml())
        assertEquals("an effect was loaded", false, same(516.0))
        ready()
        engine.setAudio(1, ByteArray(36))
        assertEquals("the sound was set", false, same(516.0))
        ready()
        val file = File(java.net.URI(picture))
        DesktopNative.setPicture(handle, picture, file.absolutePath, false)
        assertEquals("the picture was set", false, same(516.0))
        ready()
        DesktopNative.setPlaying(handle, false)
        assertEquals("playing stopped", false, same(516.0))
        draw(500.0)
        DesktopNative.setPlaying(handle, true)
        assertEquals("a picture drawn while standing still is not reused", false, same(516.0))
    }

    @Test fun ownEffectsThatCountCyclesOrFollowTheBeatAreDrawnAgain() = preview {
        fun load(id: String, sksl: String, rest: String) = assertEquals("ok", DesktopNative.loadEffect(handle, """<effect id="user.$id" sksl="$sksl">$rest</effect>"""))
        load("cycles", "uniform shader image; uniform float cycles; half4 main(float2 p) { return image.eval(p) * half(0.5 + 0.5 * sin(cycles)); }", """<param name="frequency" value="2.000000"/>""")
        load("beatpass", "uniform shader image; uniform shader dimmed; half4 main(float2 p) { return dimmed.eval(p); }",
            """<pass target="dimmed" sksl="uniform shader image; uniform float beatTime; half4 main(float2 p) { return image.eval(p) * half(fract(beatTime)); }"/>""")
        val called = listOf("cycles", "beatpass").filter { id ->
            engine.setScene(scene(layer(1, rest = """<effect id="user.$id" hidden="false"/>""")))
            val before = draw(500.0)
            same(600.0).also { assertTrue("$id does not change", !before.contentEquals(draw(600.0))) }
        }
        assertEquals("called still although they change", emptyList<String>(), called)
    }

    @Test fun aSlowPictureIsNotJudgedAgainAndAgainWhileThePictureStandsStill() {
        val engine = EngineThread(0xff000000.toInt())
        try {
            engine.setScene(scene(layer(1)))
            engine.attachDesktop(this, IntSize(width, height))
            runBlocking { engine.awaitMedia() }
            fun show(timeMs: Int) {
                val serial = engine.setView(PreviewView(timeMs, 1f, 0f, 0f, handles = 0))
                while (engine.rendered.value.serial < serial) Thread.sleep(1)
            }
            engine.setPlaying(true)
            for (k in 0 until 4) show(k * 16)
            engine.lastRenderMs = 120.0
            val pace = PlayPace().apply { start(engine) }
            for (k in 4 until 12) {
                show(k * 16)
                pace.drawn(engine.lastRenderMs, 60)
            }
            assertEquals("the preview gets blurry although nothing is drawn", 1, pace.divisor)
            assertTrue("standing still counts as drawing quickly", engine.lastRenderMs * 4 > 2000.0 / 60)
        } finally {
            engine.close()
        }
    }

    @Test fun everyEffectThatIsCalledStillKeepsItsPixels() = preview {
        val wrong = mutableListOf<String>()
        var still = 0
        var alive = 0
        val times = listOf(500.0 to 516.0, 500.0 to 1000.0, 1000.0 to 1850.0)
        for (definition in engine.definitions) {
            engine.setScene(scene(layer(1, size = "320,180") + layer(2, rest = """<effect id="${definition.id}" hidden="false"/>""")))
            for ((first, next) in times) {
                val before = draw(first)
                val same = same(next)
                val equal = before.contentEquals(draw(next))
                if (same) still++ else alive++
                if (same && !equal) wrong += "${definition.id} $first -> $next"
            }
        }
        println("SAME effects still $still, drawn again $alive")
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
        assertTrue("$still", still > engine.definitions.size)
    }

    @Test fun everySampleSceneThatIsCalledStillKeepsItsPixels() = preview {
        val wrong = mutableListOf<String>()
        val scenes = listOf("scenes", "alight").flatMap { folder -> root.resolve("testdata/$folder").walkTopDown().filter { it.extension == "xml" } }
        assertTrue(scenes.size >= 7)
        for (file in scenes) {
            val scene = runCatching { Scene.parse(file.readText()) }.getOrNull() ?: continue
            scale = width.toFloat() / scene.width
            engine.setScene(scene, file.parentFile)
            val step = 1000.0 / scene.fps
            var same = 0
            var equal = 0
            val frames = (0 until 60).map { Math.round(it * scene.totalTime / 60 / step) * step }
            for (first in frames) {
                val before = draw(first)
                val called = same(first + step)
                val really = before.contentEquals(draw(first + step))
                if (called) same++
                if (really) equal++
                if (called && !really) wrong += "${file.name} at $first"
            }
            println("SAME ${file.name}: called still $same, really still $equal of ${frames.size}")
        }
        assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
    }
}
