package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File

class AlightStarfieldTest {
    private val root = File("..").canonicalFile

    private fun sky(settings: Map<String, String>, box: String = "1080,1080", scale: String = "1,1"): BufferedImage {
        val scene = Scene.parse(
            """<scene width="1080" height="1080" fps="30" totalTime="1000" bgcolor="#ff000000"><shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect">
            <transform><location value="540,540,0"/><scale value="$scale"/></transform><fillColor value="#ff000000"/><effect id="absent.simplestarfield">${
                (mapOf("style" to "2", "starSize" to "0.5", "feather" to "0", "amount" to "25") + settings).entries.joinToString("") { """<property name="${it.key}" value="${it.value}"/>""" }
            }</effect><property name="size" type="vec2" value="${box.split(',').joinToString(",") { "${it.toFloat() / 2}" }}"/></shape></scene>"""
        )
        return DesktopEngine(root.resolve("shared/assets"), root).use { it.setScene(scene, null); it.render(0, 1080, 1080) }
    }

    private fun BufferedImage.light(x: Double, y: Double) = getRGB(x.toInt().coerceIn(0, 1079), y.toInt().coerceIn(0, 1079)) shr 8 and 255

    private fun BufferedImage.hasRoundStar(x: Double, y: Double, radius: Double) {
        assertTrue("no star at $x, $y", light(x, y) > 200)
        for (k in 0 until 8) {
            val c = kotlin.math.cos(k * Math.PI / 4); val s = kotlin.math.sin(k * Math.PI / 4)
            assertTrue("star at $x, $y is not lit $k eighths round", light(x + c * (radius - 1.5), y + s * (radius - 1.5)) > 200)
            assertTrue("star at $x, $y is not round, $k eighths", light(x + c * (radius + 1.5), y + s * (radius + 1.5)) < 60)
        }
    }

    @Test fun importedStarsAreRoundAndStandWhereAlightMotionDrawsThem() {
        sky(emptyMap()).run { hasRoundStar(809.0, 543.2, 7.7); hasRoundStar(539.4, 48.6, 5.2); hasRoundStar(585.1, 675.8, 3.95) }
        sky(mapOf("position" to "50,0")).hasRoundStar(189.0, 563.0, 15.3)
        sky(mapOf("depth" to "50")).hasRoundStar(602.4, 728.2, 5.3)
        sky(emptyMap(), "540,540", "2,2").hasRoundStar(809.0, 543.2, 7.7)
    }

    @Test fun theOlderStylesStillDrawTheirOwnSky() {
        val round = sky(emptyMap())
        for (style in listOf("0", "1")) assertTrue("style $style draws the new sky", sky(mapOf("style" to style)).light(809.0, 543.2) < 60 && round.light(809.0, 543.2) > 200)
    }
}
