package app.absentmotion.pc

import app.absentmotion.compat.EffectMigration
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class AlightShakeTest {
    private val root = File("..").canonicalFile
    private val pack = root.resolve("shared/assets/effects")
    private val migration = EffectMigration.parse(pack.resolve("foreign.json").readText(), EffectCatalog.parse { pack.resolve(it).inputStream() })

    private fun shake(speed: Int, seed: String, angle: Int, slack: Int, mag: String) =
        """<effect id="com.alightcreative.effects.shake" locallyApplied="true"><property name="mag" type="float"$mag<property name="speed" type="float" value="$speed"/><property name="evolution" type="float" value="0"/>
        <property name="seed" type="float" value="$seed"/><property name="angle" type="float" value="$angle"/><property name="slack" type="float" value="$slack"/></effect>"""

    private fun check(size: Pair<Int, Int>, start: Int, end: Int, effects: String, within: Float, alight: Map<Int, Pair<Int, Int>>, fps: Int = 30) {
        val (width, height) = size
        val scene = Scene.parse(
            """<scene width="$width" height="$height" fps="$fps" totalTime="$end" bgcolor="#ff000000" amver="1028425" am="com.alightcreative.motion/5.0.273.1028425">
            <shape id="1" startTime="$start" endTime="$end" fillType="color" s=".rect"><transform><location value="${width / 2},${height / 2},0"/></transform><fillColor value="#ffffffff"/>$effects
            <property name="size" type="vec2" value="60,60"/></shape></scene>"""
        )
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(migration.migrate(scene).scene, null)
            for ((frame, moved) in alight) {
                val image = engine.render((frame * 1000.0 / fps).toInt(), width, height)
                var x = 0.0
                var y = 0.0
                var sum = 0.0
                for (row in 0 until height) for (column in 0 until width) {
                    val shown = image.getRGB(column, row) and 255
                    x += shown * (column + 0.5)
                    y += shown * (row + 0.5)
                    sum += shown
                }
                val at = x / sum - width / 2 to y / sum - height / 2
                assertTrue("picture $frame: $at instead of $moved", abs(at.first - moved.first) <= within && abs(at.second - moved.second) <= within)
            }
        }
    }

    @Test fun olderShakeIsAtTheSamePlaceAsInAlightsOwnRecording() = check(
        720 to 720, 0, 3999, shake(6, "0", 0, 1, """ value="200"/>"""), 0.75f,
        mapOf(0 to (0 to 121), 3 to (24 to -26), 5 to (-130 to 152), 12 to (13 to 141), 19 to (186 to 110), 35 to (-174 to 2), 59 to (-128 to 184), 79 to (-74 to 182), 85 to (-174 to 138), 108 to (25 to -151)),
    )

    @Test fun twoFastShakesWithASeedFollowTheProjectsTimeAndEachOther() {
        val fading = """><kf t="0.008421" v="100"/><kf t="0.482105" v="0"/></property>"""
        check(1080 to 2340, 1666, 2399, shake(200, "0.08", 0, 0, fading) + shake(200, "0.08", 90, 0, fading), 3.5f,
            mapOf(56 to (10 to -4), 57 to (-14 to 14), 58 to (2 to -22), 59 to (-8 to -2)))
    }

    @Test fun firstOscillateWithAKeyframedFrequencySwingsWithTheFrequencyOfTheMoment() = check(
        1080 to 2340, 0, 1416,
        """<effect id="com.alightcreative.effects.oscillate" locallyApplied="false"><property name="angle" type="float" value="0"/><property name="type" type="int" value="0"/>
        <property name="freq" type="float"><kf t="0" v="15.9"/><kf t="0.475694" v="0.1"/><kf t="1" v="15.9"/></property><property name="mag" type="float"><kf t="0" v="499"/>
        <kf t="0.194444" v="1" e="cubicBezier 0.0 0.92488176 0.58 1.0"/><kf t="0.674107" v="1"/><kf t="1" v="499" e="cubicBezier 0.42 0.0 1.0 0.008495629"/></property></effect>""", 2.5f,
        mapOf(4 to (0 to 20), 8 to (0 to -33), 72 to (0 to -33), 76 to (0 to 19), 80 to (0 to 67)), 60,
    )
}
