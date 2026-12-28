package app.absentmotion.pc

import app.absentmotion.effects.EffectDefinition
import app.absentmotion.engine.NativeEngine
import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import app.absentmotion.pc.engine.DesktopNative
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TurbulentDisplaceTest {
    private val root = File("..").canonicalFile

    private fun value(name: String, v: String) = """<property name="$name" type="float" value="$v"/>"""

    private fun keys(name: String, vararg at: Pair<Float, Float>) =
        """<property name="$name" type="float">${at.joinToString("") { (t, v) -> """<kf t="$t" v="$v"/>""" }}</property>"""

    private fun effect(strength: String, stretch: String, direction: Int, seed: String = value("seed", "0"), octaves: Int = 1) =
        """<effect id="absent.turbulentdisplace">$strength$seed${value("direction", "$direction")}${value("scale", "2")}${value("octaves", "$octaves")}
        <property name="stretch" type="vec2" value="$stretch"/>${value("style", "1")}</effect>"""

    private fun edgeRows(stretch: String, octaves: Int = 1): List<Float> {
        val scene = Scene.parse(
            """<scene width="540" height="540" fps="30" totalTime="1000" bgcolor="#ff000000">
            <shape id="1" startTime="0" endTime="1000" fillType="media" fillImage="edge" mediaFillMode="stretch" s=".rect">
            <transform><location value="270,270,0"/></transform><property name="size" type="vec2" value="540,540"/>
            ${effect(value("strength", "0.1"), stretch, 2, octaves = octaves)}</shape></scene>"""
        )
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            val handle = DesktopEngine::class.java.getDeclaredField("handle").apply { isAccessible = true }.getLong(engine)
            engine.setScene(scene, null)
            DesktopNative.setPixels(handle, "edge", 540, 540, IntArray(540 * 540) { if (it / 540 < 270) -1 else 0xff000000.toInt() })
            val image = engine.render(0, 540, 540)
            return (0 until 540).map { x ->
                val shade = (0 until 540).map { y -> (image.getRGB(x, y) and 0xff) / 255f }
                val start = shade.indexOfFirst { it > 0.5f }.coerceAtLeast(0)
                start + shade.drop(start).sum()
            }
        }
    }

    @Test fun stretchMakesTheNoiseFinerAlongTheOtherAxisLikeAlightMotion() {
        val columns = listOf(45, 135, 225, 315, 405, 495)
        val measured = mapOf(
            "1,0.5" to listOf(219.04f, 221.77f, 224.94f, 226.93f, 227.92f, 228.65f),
            "2,1" to listOf(235.19f, 234.95f, 235.53f, 237.13f, 239.71f, 242.99f),
            "0.5,1" to listOf(222.19f, 223.61f, 225.35f, 227.68f, 230.68f, 234.15f),
        )
        for ((stretch, alight) in measured) {
            val rows = edgeRows(stretch)
            columns.zip(alight).forEach { (x, want) -> assertEquals("stretch $stretch, column $x", want, rows[x], 1f) }
        }
        val streaks = edgeRows("1.47,0.01", octaves = 6)
        val turns = (1 until 539).count { (streaks[it] - streaks[it - 1]) * (streaks[it + 1] - streaks[it]) < 0 }
        assertTrue("fine vertical streaks for a Y stretch of 0.01, $turns turns", turns > 40)
    }

    @Test fun samplesFromOutsideTheFrameAreTransparentLikeAlightMotion() {
        val scene = Scene.parse(
            """<scene width="540" height="540" fps="30" totalTime="1000" bgcolor="#ff000000">
            <shape id="1" startTime="0" endTime="1000" fillType="media" fillImage="tall" mediaFillMode="fill" s=".rect">
            <transform><location value="270,270,0"/></transform><property name="size" type="vec2" value="540,540"/>
            ${effect(value("strength", "0.1"), "1,1", 2)}</shape></scene>"""
        )
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            val handle = DesktopEngine::class.java.getDeclaredField("handle").apply { isAccessible = true }.getLong(engine)
            engine.setScene(scene, null)
            DesktopNative.setPixels(handle, "tall", 540, 1080, IntArray(540 * 1080) { -1 })
            val image = engine.render(0, 540, 540)
            val empty = (0 until 540).sumOf { y -> (0 until 540).count { x -> image.getRGB(x, y) and 0xff < 128 } }
            assertTrue("rows that read past the frame stay empty, $empty empty pixels", empty > 540 * 10)
        }
    }

    @Test fun noBlackFramesAcrossSeedsStrengthsAndStretches() {
        val black = mutableListOf<String>()
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            for (stretch in listOf("1.47,0.01", "1,0.01", "1,0", "0,0", "1,1")) for (direction in 0..4) {
                val scene = Scene.parse(
                    """<scene width="540" height="540" fps="60" totalTime="2000" bgcolor="#ff000000">
                    <shape id="1" startTime="0" endTime="2000" fillType="color" s=".rect"><transform><location value="135,270,0"/></transform>
                    <property name="size" type="vec2" value="270,540"/><fillColor value="#ffff8000"/></shape>
                    <shape id="2" startTime="0" endTime="2000" fillType="color" s=".rect"><transform><location value="405,270,0"/></transform>
                    <property name="size" type="vec2" value="270,540"/><fillColor value="#ff2080ff"/></shape>
                    <shape id="3" startTime="0" endTime="2000" fillType="color" s=".rect"><transform><location value="270,270,0"/></transform>
                    <property name="size" type="vec2" value="540,540"/><fillColor value="#ffffffff"/>
                    <effect id="absent.backdrop"><property name="mask" type="bool" value="true"/><property name="spill" type="bool" value="true"/></effect>
                    ${effect(keys("strength", 0f to 0f, 0.5f to 0.25f, 1f to 0f), stretch, direction, keys("seed", 0f to 0f, 1f to 5f), 6)}</shape></scene>"""
                )
                engine.setScene(scene, null)
                for (frame in 0..120 step 3) {
                    val image = engine.render(frame * 1000 / 60, 60, 60)
                    val dark = (0 until 60).sumOf { y -> (0 until 60).count { x -> image.getRGB(x, y) and 0xf0f0f0 == 0 } }
                    if (dark > 60 * 60 * 9 / 10) black += "stretch $stretch direction $direction frame $frame"
                }
            }
        }
        assertTrue("black frames: $black", black.isEmpty())
    }

    @Test fun theShortShaderAndTheOneForOldProjectsDrawTheSame() {
        val file = root.resolve("shared/assets/effects/turbulentdisplace.json").readText()
        val both = JSONObject(file)
        val whole = both.getString("sides")
        assertTrue("a long shader is slow on phones, this one has ${both.getString("sksl").length} characters", both.getString("sksl").length < 6000)
        fun frames(sksl: String?): List<ByteArray> {
            val native = NativeEngine()
            try {
                native.loadEffect(EffectDefinition.parse(JSONObject(file).also { if (sksl != null) it.put("sksl", sksl).remove("sides") }, ownImages = true).runtimeXml())
                return listOf("1,1", "1,2").flatMap { stretch ->
                    (0..4).map { direction ->
                        native.setScene(
                            """<scene width="240" height="240" fps="30" totalTime="1000" bgcolor="#ff000000"><shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect">
                            <transform><location value="120,120,0"/></transform><property name="size" type="vec2" value="75,75"/><fillColor value="#ffffffff"/>
                            ${effect(value("strength", "0.25"), stretch, direction, octaves = 6)}</shape></scene>"""
                        )
                        ByteArray(240 * 240 * 4).also { native.exportFrame(0.0, 240, 240, it); native.exportFrame(0.0, 240, 240, it) }
                    }
                }
            } finally {
                native.close()
            }
        }
        frames(null).zip(frames(whole)).forEachIndexed { at, (short, long) ->
            assertTrue("picture $at shows the layer", short.count { it.toInt() and 255 > 128 } > 240 * 240)
            val off = short.indices.count { kotlin.math.abs((short[it].toInt() and 255) - (long[it].toInt() and 255)) > 8 }
            assertTrue("picture $at differs in $off places", off < 40)
        }
    }
}
