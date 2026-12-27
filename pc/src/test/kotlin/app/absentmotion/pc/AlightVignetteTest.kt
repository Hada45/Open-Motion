package app.absentmotion.pc

import app.absentmotion.compat.EffectMigration
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class AlightVignetteTest {
    @Test fun importedVignettesDarkenEveryColourLikeInAlightsOwnFilm() {
        val root = File("..").canonicalFile
        val pack = root.resolve("shared/assets/effects")
        val migration = EffectMigration.parse(pack.resolve("foreign.json").readText(), EffectCatalog.parse { pack.resolve(it).inputStream() })
        val places = listOf(Triple(238, 314, "1f1f28"), Triple(840, 360, "df33c8"), Triple(534, 800, "7eeec8"), Triple(880, 540, "ec80c8"))
        val measured = listOf(
            mapOf("feather" to "1", "roundness" to "1.01", "scale" to "1", "strength" to "1") to listOf(listOf(8, 9, 11), listOf(181, 24, 153), listOf(90, 210, 165), listOf(209, 94, 167)),
            mapOf("feather" to "0.751", "roundness" to "0", "scale" to "0.999", "strength" to "1", "tint" to "1") to listOf(listOf(0, 0, 0), listOf(0, 0, 0), listOf(34, 64, 55), listOf(74, 39, 63)),
            mapOf("strength" to "1") to listOf(listOf(11, 11, 16), listOf(211, 43, 186), listOf(120, 233, 195), listOf(234, 125, 198)),
            mapOf("feather" to "0.691", "scale" to "1.036", "strength" to "0.485") to listOf(listOf(25, 26, 33), listOf(217, 48, 196), listOf(122, 235, 198), listOf(233, 125, 198)),
        )
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            for ((settings, alight) in measured) for ((place, expected) in places.zip(alight)) {
                val (x, y, colour) = place
                val scene = Scene.parse(
                    """<scene width="1080" height="1080" fps="30" totalTime="1000" bgcolor="#ff000000" amver="1028425" am="com.alightcreative.motion/5.0.273.1028425">
                    <shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="540,540,0"/></transform><fillColor value="#ff$colour"/>
                    <effect id="com.alightcreative.effects.vignette" locallyApplied="false">${settings.entries.joinToString("") { (name, value) -> """<property name="$name" type="float" value="$value"/>""" }}</effect>
                    <property name="size" type="vec2" value="400,300"/></shape></scene>"""
                )
                engine.setScene(migration.migrate(scene).scene, null)
                val argb = engine.render(0, 1080, 1080).getRGB(x, y)
                val shown = listOf(argb shr 16 and 255, argb shr 8 and 255, argb and 255)
                assertTrue("$settings, #$colour at $x,$y: $shown instead of $expected", shown.indices.all { abs(shown[it] - expected[it]) <= 4 })
            }
        }
    }
}
