package app.absentmotion.pc

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import app.absentmotion.R
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.EditorPanel
import app.absentmotion.i18n.AppText
import app.absentmotion.model.Scene
import app.absentmotion.model.addEffect
import app.absentmotion.model.bookPages
import app.absentmotion.model.effectProperty
import app.absentmotion.model.isKeyframed
import app.absentmotion.pc.engine.DesktopEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

@OptIn(ExperimentalTestApi::class)
class Scenes3dDeskTest {
    private val root = File(System.getProperty("am.repo") ?: "..").canonicalFile
    private val out = File("build/scenes3d").canonicalFile.also { it.mkdirs() }
    private val w = 640
    private val h = 360
    private val colours = listOf(0xd64541, 0x4183d7, 0x26a65b, 0xf7ca18, 0x9b59b6, 0xe67e22, 0x1abc9c)

    private fun block(id: Int, colour: Int, half: Pair<Int, Int> = 120 to 160, attrs: String = "", end: Int = 4000) =
        """<shape id="$id" startTime="0" endTime="$end" fillType="color" s=".rect" $attrs><transform><location value="${w / 2},${h / 2},0"/></transform><fillColor value="#ff${"%06x".format(colour)}"/><property name="size" type="vec2" value="${half.first},${half.second}"/></shape>"""

    private fun effect(key: String, vararg p: Pair<String, Any>) = """<effect id="absent.$key" hidden="false">${p.joinToString("") { """<property name="${it.first}" type="float" value="${it.second}"/>""" }}</effect>"""

    private fun scene(content: String, background: String = "#ff000000") = Scene.parse("""<scene title="3d" width="$w" height="$h" fps="30" totalTime="4000" bgcolor="$background">$content</scene>""")

    private fun group(content: String, effect: String) =
        """<embedScene id="1" startTime="0" endTime="4000"><transform><location value="${w / 2},${h / 2},0"/></transform><scene width="$w" height="$h" fps="30" totalTime="4000" bgcolor="#00000000">$content</scene>$effect</embedScene>"""

    private fun DesktopEngine.draw(name: String, scene: Scene, time: Int = 0, width: Int = w, height: Int = h): IntArray {
        setScene(scene, root)
        val image = render(time, width, height)
        ImageIO.write(image, "png", File(out, "$name.png"))
        return (image.raster.dataBuffer as DataBufferInt).data.copyOf()
    }

    private fun engine(block: DesktopEngine.() -> Unit) = DesktopEngine(root.resolve("shared/assets"), root).use { it.block() }

    private fun parts(p: Int) = listOf(p ushr 16 and 255, p ushr 8 and 255, p and 255)

    private fun apart(a: Int, b: Int) = parts(a).zip(parts(b)).maxOf { (x, y) -> abs(x - y) }

    private fun nearest(p: Int): Int = colours.indices.minBy { i ->
        val c = parts(p).map { it / parts(p).max().coerceAtLeast(1).toFloat() }
        val o = parts(colours[i]).map { it / parts(colours[i]).max().toFloat() }
        c.zip(o).sumOf { (a, b) -> ((a - b) * (a - b)).toDouble() }
    }

    private fun IntArray.at(x: Double, y: Double, width: Int = w, height: Int = h) = this[(y * height).toInt() * width + (x * width).toInt()] and 0xffffff

    private val flat = arrayOf<Pair<String, Any>>("rotX" to 0, "rotY" to 0, "shadow" to 0)

    private fun book(vararg p: Pair<String, Any>, pages: String = colours.withIndex().joinToString("") { (i, c) -> block(10 + i, c) }) = scene(group(pages, effect("book3d", *flat, *p)))

    @Test fun theScreenShowsThePictureInItsTrueColours() = engine {
        for (key in listOf("phone3d", "tablet3d", "monitor3d")) for (colour in listOf(0xffffff, 0x000000, 0x808080, 0xd64541, 0x20c0ff)) {
            val shown = draw("$key-true", scene(block(1, colour, 320 to 180).replace("</shape>", effect(key, *flat) + "</shape>")))
            for ((x, y) in listOf(0.5 to 0.5, 0.42 to 0.4, 0.58 to 0.6)) assertTrue("$key ${"%06x".format(colour)} at $x,$y: ${"%06x".format(shown.at(x, y))}", apart(shown.at(x, y), colour) <= 2)
        }
        val turned = draw("phone-turned", scene(block(1, 0x808080, 320 to 180).replace("</shape>", effect("phone3d", "rotX" to -20, "rotY" to 40) + "</shape>")))
        assertTrue("also when it is turned", apart(turned.at(0.5, 0.5), 0x808080) <= 2)
    }

    @Test fun everyLayerOfTheGroupBecomesAPage() = engine {
        val closed = draw("closed", book("page" to 0))
        assertEquals("the lowest layer is the cover", 0, nearest(closed.at(0.5, 0.5)))
        for ((page, left) in listOf(1 to 1, 2 to 3, 3 to 5)) {
            val open = draw("page-$page", book("page" to page))
            assertEquals("left of spread $page", left, nearest(open.at(0.38, 0.5)))
            assertEquals("right of spread $page", left + 1, nearest(open.at(0.62, 0.5)))
            assertTrue("flat pages keep their colour", apart(open.at(0.7, 0.5), colours[left + 1]) <= 2 && apart(open.at(0.3, 0.5), colours[left]) <= 2)
        }
        assertEquals("behind the last page nothing more turns", draw("page-3", book("page" to 3)).toList(), draw("page-9", book("page" to 9)).toList())
    }

    @Test fun aSheetInTheAirBelongsToBothSpreads() = engine {
        val early = draw("page-1.2", book("page" to 1.2))
        assertEquals("still the front of the sheet", 2, nearest(early.at(0.55, 0.5)))
        val late = draw("page-1.85", book("page" to 1.85))
        assertEquals("the back of the sheet", 3, nearest(late.at(0.45, 0.5)))
        assertEquals("the page under it", 4, nearest(late.at(0.65, 0.5)))
        assertFalse(early.contentEquals(late))
    }

    @Test fun hiddenAndSoundLayersAreNoPagesAndMasksBelongToTheirPage() = engine {
        val some = block(10, colours[0]) + block(11, colours[1]) + block(12, colours[5], attrs = """hidden="true"""") + block(13, colours[2]) +
            block(14, colours[6], 120 to 40, """blending="mask"""") + """<audio id="17" startTime="0" endTime="4000" src="file:///none.wav"/>""" + block(15, colours[3]) + block(16, colours[4])
        val open = draw("hidden", book("page" to 1, pages = some))
        assertEquals(1, nearest(open.at(0.38, 0.5)))
        assertEquals("the hidden layer is left out", 2, nearest(open.at(0.62, 0.5)))
        assertTrue("the mask cuts its own page", parts(open.at(0.62, 0.25)).min() > 180)
        assertEquals("and is no page itself", 3, nearest(draw("hidden-2", book("page" to 2, pages = some)).at(0.38, 0.5)))
        assertEquals(5, scene(group(some, "")).layers[0].bookPages)
        assertEquals(1, scene(block(1, 0)).layers[0].bookPages)
    }

    @Test fun layersKeepTheirOwnTimes() = engine {
        val pages = block(10, colours[0]) + block(11, colours[1], end = 1000) + block(12, colours[2])
        assertEquals(1, nearest(draw("time-early", book("page" to 1, pages = pages), 500).at(0.38, 0.5)))
        assertTrue("an ended layer leaves blank paper", parts(draw("time-late", book("page" to 1, pages = pages), 2000).at(0.38, 0.5)).min() > 200)
    }

    @Test fun aSingleLayerIsOnEveryPageAndTheTopLayerCanBeTheCover() = engine {
        val single = draw("single", scene(block(1, colours[3], 320 to 180).replace("</shape>", effect("book3d", *flat, "page" to 2.5) + "</shape>")))
        for (x in listOf(0.3, 0.4, 0.62, 0.7)) assertEquals("at $x", 3, nearest(single.at(x, 0.5)))
        val turned = draw("top-first", book("page" to 0, "order" to 1))
        assertEquals(colours.lastIndex, nearest(turned.at(0.5, 0.5)))
    }

    @Test fun picturesOfAnyShapeAreNeverStretchedByThemselves() = engine {
        val mark = block(10, 0xffffff, 320 to 180) + block(11, 0xff0000, 30 to 30)
        fun ratio(name: String, vararg p: Pair<String, Any>): Double {
            val shown = draw(name, scene(group(mark, effect("monitor3d", *flat, *p))))
            fun red(p: Int) = (p ushr 16 and 255) > 200 && (p ushr 8 and 255) < 90
            val across = (0 until w).count { red(shown[(h * 0.42).toInt() * w + it]) }
            val down = (0 until h).count { red(shown[it * w + w / 2]) }
            return across.toDouble() / down
        }
        assertEquals("fill", 1.0, ratio("fill", "ratio" to 1.3), 0.06)
        assertEquals("fit", 1.0, ratio("fit", "ratio" to 1.3, "fit" to 1), 0.06)
        assertEquals("like the picture", 1.0, ratio("like", "shape" to 0), 0.06)
        assertTrue("only when asked", abs(ratio("stretch", "ratio" to 1.3, "fit" to 2) - 1) > 0.15)
    }

    @Test fun phonesStandUprightOrLieSideways() = engine {
        fun size(name: String, half: Pair<Int, Int>, vararg p: Pair<String, Any>): Pair<Int, Int> {
            val shown = draw(name, scene(block(1, 0xffffff, half).replace("</shape>", effect("phone3d", *flat, *p) + "</shape>")))
            val on = shown.indices.filter { shown[it] and 0xffffff != 0 }
            return (on.maxOf { it % w } - on.minOf { it % w }) to (on.maxOf { it / w } - on.minOf { it / w })
        }
        val tall = size("tall", 90 to 160)
        val wide = size("wide", 320 to 180)
        assertTrue("$tall", tall.second > 1.8 * tall.first)
        assertTrue("$wide", wide.first > 1.8 * wide.second)
        val asked = size("asked", 320 to 180, "direction" to 1)
        assertTrue("$asked", asked.second > 1.8 * asked.first)
        val short = size("short", 90 to 160, "ratio" to 1.4)
        assertTrue("$short", short.second < 1.5 * short.first)
    }

    @Test fun aCameraLayerTurnsThePhone() = engine {
        fun sides(name: String, camera: String): Pair<Int, Int> {
            val phone = block(1, 0xffffff, 90 to 160).replace("</shape>", effect("phone3d", *flat, "scale" to 0.6) + "</shape>")
            val shown = draw(name, Scene.parse("""<scene title="3d" width="$w" height="$h" fps="30" totalTime="4000" bgcolor="#ff000000" depthOrder="true">$phone$camera</scene>"""))
            fun tall(x: Int) = (0 until h).count { shown[it * w + x] and 0xff > 200 }
            val lit = (0 until w).filter { tall(it) > 0 }
            val inset = (lit.last() - lit.first()) / 4
            return tall(lit.first() + inset) to tall(lit.last() - inset)
        }
        val straight = sides("camera-none", "")
        assertTrue("$straight", abs(straight.first - straight.second) <= 1)
        val turned = sides("camera-turned", """<camera id="9" startTime="0" endTime="4000" type="perspective"><transform><location value="${w / 2 + 260},${h / 2},-450"/><tilt value="0,30"/></transform><fov value="60"/></camera>""")
        assertTrue("$turned", turned.second > turned.first + 2)
    }

    @Test fun aSmallPreviewLooksLikeTheExport() = engine {
        val views = listOf(book("page" to 1.4, "rotX" to 36, "shadow" to 0.6), scene(block(1, colours[1], 320 to 180).replace("</shape>", effect("phone3d") + "</shape>"), "#ffb0b0b0"))
        for ((n, view) in views.withIndex()) {
            val full = draw("full-$n", view)
            val half = draw("half-$n", view, 0, w / 2, h / 2)
            var sum = 0L
            for (y in 0 until h / 2) for (x in 0 until w / 2) {
                val four = listOf(full[2 * y * w + 2 * x], full[2 * y * w + 2 * x + 1], full[(2 * y + 1) * w + 2 * x], full[(2 * y + 1) * w + 2 * x + 1]).map(::parts)
                sum += (0..2).sumOf { c -> abs(four.sumOf { it[c] } / 4 - parts(half[y * (w / 2) + x])[c]) } / 3
            }
            assertTrue("$n: ${sum.toDouble() / half.size}", sum.toDouble() / half.size < 2.0)
        }
    }

    @Test fun oddSettingsDrawSomethingOrNothingButNeverFail() = engine {
        val wild = listOf("scale" to 1e9, "scale" to -5, "ratio" to 0, "ratio" to 1e6, "perspective" to 1, "perspective" to 0, "thickness" to 0, "thickness" to 0.5, "margin" to 0.4, "border" to 5, "page" to -3, "page" to 1e7,
            "rotX" to 90, "rotX" to 180, "rotY" to 90, "lean" to 90, "lean" to -90, "bend" to 1, "position" to "1e9,-1e9", "softness" to 1, "light" to 1e6)
        for ((name, value) in wild) {
            draw("odd", book(name to value))
            draw("odd", scene(group(block(10, colours[0]), effect("monitor3d", name to value))))
            draw("odd", scene(block(1, colours[1], 1 to 1).replace("</shape>", effect("phone3d", name to value) + "</shape>")))
        }
        draw("empty", book("page" to 1.5, pages = ""))
    }

    @Test fun roundedEdgesCutTheCornersAndCatchTheLight() = engine {
        for (key in listOf("cube", "starprism", "rasterextrude")) {
            val turned = arrayOf<Pair<String, Any>>("rotX" to -20, "rotY" to -35, "scale" to if (key == "cube") 1.6 else 0.5, "smoothing" to 0)
            fun shown(name: String, vararg p: Pair<String, Any>) = draw("$key-$name", scene(block(1, 0x4183d7, 160 to 160).replace("</shape>", effect(key, *turned, *p) + "</shape>")))
            fun IntArray.covered() = count { it and 0xffffff != 0 }
            fun IntArray.brightest() = maxOf { parts(it).sum() }
            val before = shown("sharp")
            assertTrue("$key: 0 changes nothing", before.contentEquals(shown("zero", "rounded" to 0)))
            val round = shown("round", "rounded" to 0.6)
            assertTrue("$key: ${round.covered()} of ${before.covered()}", round.covered() in 1000 until before.covered())
            assertTrue("$key: ${round.brightest()} over ${before.brightest()}", round.brightest() > before.brightest() + 20)
        }
    }

    @Test fun copiesInSpaceLookLikeLayersPlacedByHand() = engine {
        val camera = """<camera id="9" startTime="0" endTime="4000" type="perspective"><transform><location value="700,-60,-450"/><tilt value="20,30"/></transform><fov value="60"/></camera>"""
        fun card(id: Int, x: Int, z: Int = 0, more: String = "", effect: String = "") =
            """<shape id="$id" startTime="0" endTime="4000" fillType="color" s=".triangle"><transform><location value="$x,180,$z"/>$more</transform><fillColor value="#ff4183d7"/><property name="p1" type="vec2" value="-40,40"/><property name="p2" type="vec2" value="-30,-40"/><property name="p3" type="vec2" value="40,20"/>$effect</shape>"""
        fun whole(content: String) = Scene.parse("""<scene title="3d" width="$w" height="$h" fps="30" totalTime="4000" bgcolor="#ff000000" depthOrder="true">$content$camera</scene>""")
        fun copies(x: Int, z: Int, vararg p: Pair<String, Any>) = effect("copies3d", "countX" to x, "countY" to 1, "countZ" to z, *p)
        val mirror = """<property name="mirrorX" type="bool" value="true"/></effect>"""
        val pivot = """<pivot value="-70,0"/>"""
        for ((name, made3d, hand) in listOf(
            Triple("depth", card(1, 150, effect = copies(2, 2, "distanceX" to 160, "distanceZ" to 200)), card(1, 150) + card(2, 310) + card(3, 150, 200) + card(4, 310, 200)),
            Triple("turn", card(1, 150, effect = copies(3, 1, "distanceX" to 120, "turnY" to 25)), card(1, 150) + card(2, 270, more = """<tilt value="0,25"/>""") + card(3, 390, more = """<tilt value="0,50"/>""")),
            Triple("mirror", card(1, 320, more = pivot, effect = copies(1, 1).replace("</effect>", mirror)), card(1, 320, more = pivot) + card(2, 320, more = """$pivot<scale value="-1,1"/>""")),
        )) {
            val made = draw("copies-$name", whole(made3d))
            assertTrue(name, made.count { it and 0xffffff != 0 } > 2000)
            val placed = draw("copies-$name-hand", whole(hand))
            assertEquals(name, 0, made.indices.maxOf { apart(made[it], placed[it]) })
        }
        val plain = draw("copies-one", whole(card(1, 320)))
        assertTrue("one copy is the layer itself", plain.contentEquals(draw("copies-none", whole(card(1, 320, effect = copies(1, 1))))))
        draw("copies-tap", scene(card(1, 150, effect = copies(2, 1, "distanceX" to 160))))
        assertEquals("a tap on a copy finds the layer", listOf(1L, 1L, 0L), listOf(150f, 310f, 230f).map { hitTest(it, 185f, 0) })
        val many = System.nanoTime().let { from -> draw("copies-many", whole(card(1, 150, effect = effect("copies3d", "countX" to 1e9, "countY" to 100, "countZ" to 100, "distanceX" to 5)))); (System.nanoTime() - from) / 1e9 }
        assertTrue("the number of copies is limited: $many s", many < 20)
    }

    @Test fun theEditorExplainsTheBookOnASingleLayerAndTurnsPagesByKeyframes() {
        System.setProperty("am.data", File("build/scenes3d-data").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        val picture = File(out, "picture.png").also { f -> ImageIO.write(BufferedImage(300, 400, BufferedImage.TYPE_INT_RGB).apply { createGraphics().run { color = Color(200, 120, 60); fillRect(0, 0, 300, 400); dispose() } }, "png", f) }
            .toURI().toString().replaceFirst("file:/", "file:///")
        fun layer(id: Int) = """<shape id="$id" startTime="0" endTime="3000" fillType="media" fillImage="$picture" mediaFillMode="fill" s=".rect"><transform><location value="640,360,0"/></transform><property name="size" type="vec2" value="150,200"/></shape>"""
        runSkikoComposeUiTest(size = Size(1280f, 800f)) {
            val app = DeskAppState()
            setContent { DeskApp(app) }
            val id = app.store.create(Scene.parse("""<scene width="1280" height="720" fps="30" totalTime="3000" bgcolor="#ff303030">${layer(5)}<embedScene id="7" label="book" startTime="0" endTime="3000"><transform><location value="640,360,0"/></transform><scene width="1280" height="720" fps="30" totalTime="3000" bgcolor="#00000000">${layer(8)}${layer(9)}</scene></embedScene></scene>"""))
            runBlocking { app.openNow(id) }
            waitUntil(timeoutMillis = 30_000) { app.engine.effects.value.definitions.isNotEmpty() && app.engine.frame != null }
            mainClock.advanceTimeBy(1000)
            val editor = app.editor!!
            fun settle() { repeat(4) { mainClock.advanceTimeBy(500); waitForIdle(); Thread.sleep(150) } }
            fun open(layer: Long) {
                runOnIdle {
                    editor.panel = EditorPanel.Tools
                    editor.selectedId = layer
                    editor.editSelected { it.addEffect(editor.engine.effects.value.find("absent.book3d")!!.instance()) }
                    editor.panel = EditorPanel.Effects
                    editor.effectIndex = 0
                }
                settle()
                ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(out, "editor-$layer.png"))
            }
            val hint = AppText.get(R.string.book3d_hint)
            open(5)
            onNodeWithText(hint).assertExists()
            open(7)
            onNodeWithText(hint).assertDoesNotExist()
            val flip = editor.engine.effects.value.find("absent.book3d")!!.let { it.instance(it.presets.last(), 3000) }
            assertTrue(flip.effectProperty("page")!!.isKeyframed)
            runBlocking { app.closeEditor() }
        }
    }
}
