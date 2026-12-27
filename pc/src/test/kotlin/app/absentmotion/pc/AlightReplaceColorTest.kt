package app.absentmotion.pc

import app.absentmotion.compat.EffectMigration
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class AlightReplaceColorTest {
    private val root = File("..").canonicalFile
    private val pack = root.resolve("shared/assets/effects")
    private val migration = EffectMigration.parse(pack.resolve("foreign.json").readText(), EffectCatalog.parse { pack.resolve(it).inputStream() })

    private fun check(alight: Map<String, List<Int>>, old: String, new: String, threshold: String, feather: String, locked: Boolean) {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            for ((colour, expected) in alight) {
                val scene = Scene.parse(
                    """<scene width="100" height="100" fps="30" totalTime="1000" bgcolor="#ff000000" amver="1028425" am="com.alightcreative.motion/5.0.273.1028425">
                    <shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="50,50,0"/></transform><fillColor value="#ff$colour"/>
                    <effect id="com.alightcreative.replacecolor" locallyApplied="true"><property name="oldcolor" type="color" value="#ff$old"/><property name="newcolor" type="color" value="#ff$new"/>
                    <property name="threshold" type="float" value="$threshold"/><property name="feather" type="float" value="$feather"/><property name="alpha" type="float" value="1"/><property name="lockLuminance" type="bool" value="$locked"/></effect>
                    <property name="size" type="vec2" value="50,50"/></shape></scene>"""
                )
                engine.setScene(migration.migrate(scene).scene, null)
                val argb = engine.render(0, 100, 100).getRGB(50, 50)
                val shown = listOf(argb shr 16 and 255, argb shr 8 and 255, argb and 255)
                assertTrue("#$colour: $shown instead of about $expected", shown.indices.all { abs(shown[it] - expected[it]) <= 6 })
            }
        }
    }

    @Test fun aReplacedColourShiftsItsNeighboursInsteadOfPaintingThemFlat() = check(
        mapOf("1d1d21" to listOf(29, 16, 49), "6a6a6d" to listOf(106, 93, 124), "b4b4b6" to listOf(180, 169, 196), "45592d" to listOf(70, 70, 70), "ffc709" to listOf(255, 199, 9)),
        "45592d", "464646", "0.25", "0.56", false,
    )

    @Test fun lockedLuminanceTakesTheNewColourAtTheOldBrightness() = check(
        mapOf("35313e" to listOf(0, 72, 78), "454350" to listOf(14, 90, 99), "49424a" to listOf(31, 82, 89), "5b595a" to listOf(60, 103, 104), "e0c0a0" to listOf(224, 192, 160)),
        "3e4370", "009090", "0.28", "0.27", true,
    )
}
