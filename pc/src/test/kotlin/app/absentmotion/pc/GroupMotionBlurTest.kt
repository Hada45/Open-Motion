package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class GroupMotionBlurTest {
    private val root = File("..").canonicalFile
    private val blur = """<effect id="absent.motionblur" hidden="false"><property name="tune" type="float" value="1"/></effect>"""

    private fun group(child: String, start: Int = 0) = Scene.parse(
        """<scene width="400" height="400" fps="30" totalTime="4000" bgcolor="#ff000000"><embedScene id="10" startTime="$start" endTime="4000">
        <transform><location value="200,200,0"/></transform><scene width="400" height="400" fps="30" totalTime="4000" bgcolor="#00000000">$child</scene>$blur</embedScene></scene>"""
    )

    private fun shape(w: Int, h: Int, fx: String = "") = """<shape id="1" startTime="0" endTime="4000" fillType="color" s=".rect"><transform><location value="200,200,0"/></transform>
        <property name="size" type="vec2" value="$w,$h"/><fillColor value="#ffffffff"/>$fx</shape>"""

    @Test fun aBlurredGroupIsWholeOnItsFirstFrame() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(group(shape(100, 100), start = 1000), null)
            assertEquals(255, engine.render(1000, 400, 400).getRGB(200, 200) shr 8 and 255)
        }
    }

    @Test fun aBlurredGroupSmearsMovingContentWithoutGaps() {
        val oscillate = """<effect id="absent.oscillate" hidden="false"><property name="angle" type="float" value="0"/><property name="frequency" type="float" value="6"/><property name="magnitude" type="float" value="120"/></effect>"""
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(group(shape(16, 60, oscillate)), null)
            val image = engine.render(166, 400, 400)
            val row = IntArray(400) { image.getRGB(it, 200) shr 8 and 255 }
            val lit = row.indices.filter { row[it] > 4 }
            val gaps = (lit.first() + 1 until lit.last()).count { x -> row[x] + 12 < row[x - 1] && (x + 1..minOf(lit.last(), x + 12)).any { row[it] > row[x] + 12 } }
            assertEquals(0, gaps)
        }
    }

    @Test fun aLayerMovingFromItsFirstFrameIsSmearedBothWaysLikeInAlightMotion() {
        val scene = Scene.parse(
            """<scene width="720" height="720" fps="30" totalTime="1000" bgcolor="#ff000000"><shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect">
            <transform><location><kf t="0" v="120,360,0"/><kf t="1" v="600,360,0"/></location></transform>
            <property name="size" type="vec2" value="30,30"/><fillColor value="#ffffffff"/>$blur</shape></scene>"""
        )
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(scene, null)
            val image = engine.render(0, 720, 720)
            val lit = (0 until 720).filter { (image.getRGB(it, 360) shr 8 and 255) > 6 }
            assertEquals("left edge, Alight Motion 83", 83.0, lit.first().toDouble(), 3.0)
            assertEquals("right edge, Alight Motion 157", 157.0, lit.last().toDouble(), 3.0)
        }
    }

    @Test fun anImportedLayerIsSmearedByItsWaySinceTheFrameBefore() {
        fun lit(imported: Boolean, ms: Int): List<Double> {
            val scene = Scene.parse(
                """<scene width="720" height="720" fps="30" totalTime="1000" bgcolor="#ff000000"${if (imported) " alightImport=\"true\"" else ""}><shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect">
                <transform><location><kf t="0" v="120,360,0"/><kf t="0.5" v="600,360,0"/></location></transform>
                <property name="size" type="vec2" value="30,30"/><fillColor value="#ffffffff"/>$blur</shape></scene>"""
            )
            return DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
                engine.setScene(scene, null)
                val image = engine.render(ms, 720, 720)
                (0 until 720).filter { (image.getRGB(it, 360) shr 8 and 255) > 6 }.let { listOf(it.first().toDouble(), it.last().toDouble()) }
            }
        }
        listOf(Triple(true, 500, listOf(554.0, 645.0)), Triple(true, 533, listOf(570.0, 629.0)), Triple(false, 500, listOf(554.0, 629.0))).forEach { (imported, ms, ends) ->
            ends.zip(lit(imported, ms)).forEach { (wanted, found) -> assertEquals("imported $imported at $ms ms", wanted, found, 3.0) }
        }
    }

    @Test fun importedMotionBlursAddUpAndTheFirstFrameOfAFastStartIsSmeared() {
        fun lit(blurs: String, ms: Int, easing: String = ""): List<Double> {
            val scene = Scene.parse(
                """<scene width="720" height="720" fps="30" totalTime="1000" bgcolor="#ff000000" alightImport="true"><shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect">
                <transform><location><kf t="0" v="300,360,0"/><kf t="1" v="780,360,0"$easing/></location></transform>
                <property name="size" type="vec2" value="30,30"/><fillColor value="#ffffffff"/>$blurs</shape></scene>"""
            )
            return DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
                engine.setScene(scene, null)
                val image = engine.render(ms, 720, 720)
                (0 until 720).filter { (image.getRGB(it, 360) shr 8 and 255) > 6 }.let { listOf(it.first().toDouble(), it.last().toDouble()) }
            }
        }
        fun check(name: String, wanted: List<Double>, found: List<Double>) = wanted.zip(found).forEach { (w, f) -> assertEquals(name, w, f, 4.0) }
        check("one blur", listOf(279.0, 352.0), lit(blur, 33))
        check("two blurs", listOf(273.0, 358.0), lit(blur + blur, 33))
        check("fast start", listOf(203.0, 396.0), lit(blur, 0, """ e="cubicBezier 0 0.5 1 1""""))
    }

    @Test fun aLayerStandingStillUntilItsFirstKeyIsNotCarriedBack() {
        val scene = Scene.parse(
            """<scene width="720" height="720" fps="30" totalTime="1000" bgcolor="#ff000000"><shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect">
            <transform><location><kf t="0.5" v="120,360,0"/><kf t="1" v="600,360,0"/></location></transform>
            <property name="size" type="vec2" value="30,30"/><fillColor value="#ffffffff"/>$blur</shape></scene>"""
        )
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(scene, null)
            val image = engine.render(490, 720, 720)
            val lit = (0 until 720).filter { (image.getRGB(it, 360) shr 8 and 255) > 6 }
            assertEquals("left edge stays at the still square's edge", 90.0, lit.first().toDouble(), 2.0)
        }
    }

    @Test fun aGlowingLayerIsMotionBlurredWhenPausedAndDrawnOnceWhilePlaying() {
        val glow = """<effect id="absent.glow" hidden="false"><property name="alpha" type="float" value="0"/></effect>"""
        val scene = Scene.parse(
            """<scene width="720" height="720" fps="30" totalTime="1000" bgcolor="#ff000000"><shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect">
            <transform><location><kf t="0" v="120,360,0"/><kf t="1" v="600,360,0"/></location></transform>
            <property name="size" type="vec2" value="30,30"/><fillColor value="#ffffffff"/>$glow$blur</shape></scene>"""
        )
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            val (paused, playing) = listOf(true, false).map { accurate ->
                engine.setScene(scene, null)
                engine.setAccurateBlur(accurate)
                val image = engine.render(500, 720, 720)
                (0 until 720).count { (image.getRGB(it, 360) shr 8 and 255) > 6 }
            }
            assertTrue("paused $paused playing $playing", paused > playing + 8)
        }
    }

    @Test fun aGlowingLayerIsStillMotionBlurredAndTheBackgroundStaysAsItWas() {
        val glow = """<effect id="absent.glow" hidden="false"><property name="alpha" type="float" value="0"/></effect>"""
        val scene = Scene.parse(
            """<scene width="720" height="720" fps="30" totalTime="1000" bgcolor="#ff203040"><shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect">
            <transform><location><kf t="0" v="120,360,0"/><kf t="1" v="600,360,0"/></location></transform>
            <property name="size" type="vec2" value="30,30"/><fillColor value="#ffffffff"/>$glow$blur</shape></scene>"""
        )
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(scene, null)
            val image = engine.render(500, 720, 720)
            val lit = (0 until 720).filter { (image.getRGB(it, 360) shr 8 and 255) > 0x40 }
            assertEquals("smeared width, 60 px square + 16 px blur", 76.0, (lit.last() - lit.first() + 1).toDouble(), 5.0)
            assertEquals(0xff203040.toInt(), image.getRGB(100, 100))
        }
    }

    @Test fun aFastThinGlowingLayerLeavesAnUnbrokenTrail() {
        val glow = """<effect id="absent.glow" hidden="false"><property name="alpha" type="float" value="0"/></effect>"""
        val marks = listOf("", glow).map { fx ->
            val scene = Scene.parse(
                """<scene width="1920" height="200" fps="30" totalTime="1000" bgcolor="#ff000000"><shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect">
                <transform><location><kf t="0" v="-1140,100,0"/><kf t="1" v="3060,100,0"/></location></transform>
                <property name="size" type="vec2" value="1,1"/><fillColor value="#ffffffff"/>$fx$blur</shape></scene>"""
            )
            DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
                engine.setScene(scene, null)
                val image = engine.render(500, 1920, 200)
                val lit = (0 until 1920).map { (image.getRGB(it, 100) shr 8 and 255) > 0 }
                (1 until 1920).count { lit[it] && !lit[it - 1] }
            }
        }
        assertEquals("trail pieces without and with Glow", listOf(1, 1), marks)
    }

    @Test fun aRotationThatLeavesTheCentreStillIsBlurredWhenPausedAndDrawnOnceWhilePlaying() {
        fun scene(fx: String) = Scene.parse(
            """<scene width="400" height="400" fps="30" totalTime="1000" bgcolor="#ff000000"><shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect">
            <transform><location value="200,200,0"/><rotation><kf t="0" v="0"/><kf t="1" v="180"/></rotation></transform>
            <property name="size" type="vec2" value="300,30"/><fillColor value="#ffffffff"/>$fx</shape></scene>"""
        )
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            fun soft(fx: String, accurate: Boolean): Int {
                engine.setAccurateBlur(accurate)
                engine.setScene(scene(fx), null)
                val image = engine.render(500, 400, 400)
                return (0 until 720).count { a -> val r = Math.toRadians(a / 2.0); (image.getRGB((200 + 120 * Math.cos(r)).toInt(), (200 + 120 * Math.sin(r)).toInt()) shr 8 and 255) in 20..235 }
            }
            assertTrue(soft(blur, true) > soft("", true) + 8)
            assertTrue("a turning layer keeps its blur while playing", soft(blur, false) > soft("", false) + 8)
        }
    }

    @Test fun zoomAndTurnBlurWhilePlayingLooksLikeThePausedBlur() {
        val moves = mapOf(
            "zoom" to """<location value="200,200,0"/><scale><kf t="0" v="0.4,0.4"/><kf t="1" v="1.8,1.8"/></scale>""",
            "turn" to """<location value="200,200,0"/><rotation><kf t="0" v="0"/><kf t="1" v="300"/></rotation>""",
            "both" to """<location><kf t="0" v="60,200,0"/><kf t="1" v="340,240,0"/></location><scale><kf t="0" v="0.4,0.4"/><kf t="1" v="1.6,1.6"/></scale><rotation><kf t="0" v="0"/><kf t="1" v="200"/></rotation>""",
        )
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            for ((name, move) in moves) {
                fun picture(fx: String, accurate: Boolean): java.awt.image.BufferedImage {
                    engine.setAccurateBlur(accurate)
                    engine.setScene(Scene.parse("""<scene title="b" width="400" height="400" fps="30" totalTime="500" bgcolor="#ff101820">
<shape id="1" startTime="0" endTime="500" fillType="color" s=".rect"><transform>$move</transform>
<property name="size" type="vec2" value="160,90"/><fillColor value="#ffffc040"/>$fx</shape></scene>"""), null)
                    return java.awt.image.BufferedImage(400, 400, java.awt.image.BufferedImage.TYPE_INT_RGB).also { it.graphics.drawImage(engine.render(250, 400, 400), 0, 0, null) }
                }
                fun away(a: java.awt.image.BufferedImage, b: java.awt.image.BufferedImage): Double {
                    var sum = 0L
                    for (y in 0 until 400) for (x in 0 until 400) for (shift in intArrayOf(0, 8, 16)) sum += Math.abs((a.getRGB(x, y) shr shift and 255) - (b.getRGB(x, y) shr shift and 255))
                    return sum / 480000.0
                }
                val paused = picture(blur, true)
                val playing = picture(blur, false)
                val sharp = picture("", false)
                java.io.File("build/sweep").mkdirs()
                listOf("paused" to paused, "playing" to playing, "sharp" to sharp).forEach { (kind, image) -> javax.imageio.ImageIO.write(image, "png", java.io.File("build/sweep/$name-$kind.png")) }
                println("sweep $name: playing vs paused ${away(playing, paused)}, sharp vs paused ${away(sharp, paused)}")
                assertTrue("$name: playing ${away(playing, paused)} is closer to the paused blur than no blur ${away(sharp, paused)}", away(playing, paused) < away(sharp, paused) * 0.5)
            }
        }
    }

    @Test fun effectsOfAMovingLayerReachAsFarInItsGroupAsWithoutMotionBlur() {
        val stretched = """<effect id="absent.puppet"><property name="falloff" type="float" value="1"/><property name="rest1" type="vec2" value="0.2,0.5"/><property name="pin1" type="vec2" value="0.2,0.5"/>
            <property name="rest2" type="vec2" value="0.8,0.5"/><property name="pin2" type="vec2" value="7,0.5"/></effect>"""
        val effects = listOf("tile", "tiles", "stretch", "hexagontiling", "linearstreaks").associateWith { """<effect id="absent.$it" hidden="false"/>""" } + ("puppet" to stretched) +
            ("bend and tile" to """<effect id="absent.bend"><property name="amount" type="float" value="1.2"/></effect><effect id="absent.tile"/>""")
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            fun lit(effect: String, time: Int): List<Int> {
                engine.setScene(Scene.parse(
                    """<scene width="400" height="400" fps="30" totalTime="1000" bgcolor="#ff000000"><embedScene id="10" startTime="0" endTime="1000">
                    <transform><location value="200,200,0"/></transform><scene width="160" height="160" fps="30" totalTime="1000" bgcolor="#00000000"><shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect">
                    <transform><location><kf t="0" v="50,80,0"/><kf t="1" v="110,80,0"/></location><rotation><kf t="0" v="0"/><kf t="1" v="60"/></rotation></transform>
                    <property name="size" type="vec2" value="30,30"/><fillColor value="#ffffffff"/>$effect</shape></scene></embedScene></scene>"""
                ), null)
                val image = engine.render(time, 400, 400)
                val on = (0 until 400 * 400).filter { (image.getRGB(it % 400, it / 400) shr 8 and 255) > 6 }
                return listOf(on.minOf { it % 400 }, on.maxOf { it % 400 }, on.first() / 400, on.last() / 400)
            }
            for ((name, effect) in effects) {
                val time = if (name == "bend and tile") 200 else 500
                val still = lit(effect, time)
                val moving = lit(effect + blur, time)
                assertTrue("$name: $still without and $moving with Motion Blur", still.zip(moving).all { (a, b) -> abs(a - b) <= 8 })
            }
        }
    }

    @Test fun aMovingLayerIsAsSharpInAPictureLargerThanTheProject() {
        val scene = Scene.parse(
            """<scene width="200" height="200" fps="30" totalTime="1000" bgcolor="#ff000000"><shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect">
            <transform><location><kf t="0" v="20,100,0"/><kf t="1" v="180,100,0"/></location></transform>
            <property name="size" type="vec2" value="30,30"/><fillColor value="#ffffffff"/><effect id="absent.hueshift" hidden="false"/>$blur</shape></scene>"""
        )
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(scene, null)
            val image = engine.render(500, 800, 800)
            val column = (0 until 400).map { image.getRGB(400, it) shr 8 and 255 }
            assertEquals(255, column.last())
            assertTrue("soft rows at the upper edge: ${column.filter { it in 7..248 }}", column.count { it in 7..248 } <= 1)
        }
    }

    @Test fun aLayerThatStopsWithinAFrameLeavesASmoothTrail() {
        val scene = Scene.parse(
            """<scene width="400" height="100" fps="30" totalTime="1000" bgcolor="#ff000000"><shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect">
            <transform><location><kf t="0.45" v="100,50,0"/><kf t="0.49" v="300,50,0"/></location></transform>
            <property name="size" type="vec2" value="40,40"/><fillColor value="#ffffffff"/><effect id="absent.hueshift" hidden="false"/>$blur</shape></scene>"""
        )
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(scene, null)
            val image = engine.render(500, 400, 100)
            val trail = (224 until 260).map { image.getRGB(it, 50) shr 8 and 255 }
            assertTrue("the trail gets brighter: $trail", trail.first() < 10 && trail.last() in 40..70 && trail == trail.sorted())
            assertTrue("steps in the trail: $trail", trail.windowed(4).none { it.first() == it.last() })
        }
    }

    private fun moving(blur: String, effects: String, opacity: String = "", mask: Boolean = false) = Scene.parse(
        """<scene width="480" height="480" fps="30" totalTime="2000" bgcolor="#ff203040">${if (mask) below else ""}<shape id="1" startTime="0" endTime="2000" fillType="color" s=".rect"${if (mask) " blending=\"mask\"" else ""}>
        <transform><location><kf t="0" v="-400,120,0"/><kf t="1" v="900,360,0"/></location><scale><kf t="0" v="0.5,0.5"/><kf t="1" v="1.6,1.6"/></scale>
        <rotation><kf t="0" v="-90"/><kf t="1" v="90"/></rotation>$opacity</transform>
        <property name="size" type="vec2" value="110,90"/><fillColor value="#ffffffff"/>$effects$blur</shape></scene>"""
    )

    private val below = """<shape id="2" startTime="0" endTime="2000" fillType="color" s=".rect"><transform><location value="240,240,0"/></transform><property name="size" type="vec2" value="240,240"/><fillColor value="#ffffffff"/></shape>"""
    private val many = """<effect id="absent.shutterblur" hidden="false"><property name="shutter" type="float" value="360"/><property name="samples" type="float" value="32"/></effect>"""
    private val colours = """<effect id="absent.fourcolor" hidden="false"/>"""
    private val tiles = """<effect id="absent.tiles" hidden="false"><property name="mirror" type="bool" value="true"/></effect>"""

    @Test fun copiesOfAMovingLayerReachTheEdgeOfALargeExport() {
        fun scene(second: String) = Scene.parse(
            """<scene width="640" height="360" fps="30" totalTime="1000" bgcolor="#ff000000"><shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect">
            <transform><location><kf t="0" v="-4200,180,0"/><kf t="1" v="4800,180,0"/></location></transform><property name="size" type="vec2" value="300,200"/><fillColor value="#ffffffff"/>
            $tiles$second$blur</shape></scene>"""
        )
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            for (second in listOf("""<effect id="absent.directionalblur" hidden="false"><property name="blurLength" type="float" value="4"/></effect>""", """<effect id="absent.offset" hidden="false"/>""")) {
                engine.setScene(scene(second), null)
                val image = engine.render(500, 3840, 2160)
                for (x in listOf(8, 1920, 3831)) assertEquals("$x $second", 255.0, (image.getRGB(x, 1080) shr 8 and 255).toDouble(), 3.0)
            }
        }
    }

    private fun difference(a: java.awt.image.BufferedImage, b: java.awt.image.BufferedImage): Double {
        var sum = 0L
        for (y in 0 until a.height) for (x in 0 until a.width) {
            val p = a.getRGB(x, y)
            val q = b.getRGB(x, y)
            for (shift in intArrayOf(0, 8, 16)) sum += kotlin.math.abs((p shr shift and 255) - (q shr shift and 255))
        }
        return sum / (3.0 * a.width * a.height)
    }

    @Test fun aMovingLayerWithEffectsLooksLikeManyDrawingsOfIt() {
        val fades = """<opacity><kf t="0" v="0"/><kf t="1" v="1"/></opacity>"""
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            for ((effects, opacity) in listOf(colours to "", colours + tiles to "", colours + tiles to fades)) for (time in listOf(400, 1000, 1500)) {
                fun shown(blur: String) = engine.setScene(moving(blur, effects, opacity), null).let { engine.render(time, 480, 480) }
                val off = difference(shown(blur), shown(many))
                assertTrue("$time ms, ${effects.length}: off by $off", off < 3)
            }
            for (time in listOf(400, 1000, 1500)) {
                fun shown(blur: String) = engine.setScene(moving(blur, colours, mask = true), null).let { engine.render(time, 480, 480) }
                val off = difference(shown(blur), shown(many))
                assertTrue("mask at $time ms: off by $off", off < 3)
            }
        }
    }
}
