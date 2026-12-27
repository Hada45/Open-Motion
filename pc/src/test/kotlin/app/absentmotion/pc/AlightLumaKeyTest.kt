package app.absentmotion.pc

import app.absentmotion.compat.EffectMigration
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AlightLumaKeyTest {
    @Test fun lumaKeyThreeShowsWhatIsBrighterThanItsLowThreshold() {
        val root = File("..").canonicalFile
        val pack = root.resolve("shared/assets/effects")
        val migration = EffectMigration.parse(pack.resolve("foreign.json").readText(), EffectCatalog.parse { pack.resolve(it).inputStream() })
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            for ((low, grey, shown) in listOf(Triple("0.95", "ff", true), Triple("1", "ff", false), Triple("0.784", "bd", false), Triple("0.784", "d6", true), Triple("0.401", "60", false), Triple("0.401", "70", true), Triple("0", "20", true))) {
                val scene = Scene.parse(
                    """<scene width="100" height="100" fps="30" totalTime="1000" bgcolor="#ff000000" amver="1028425" am="com.alightcreative.motion/5.0.273.1028425">
                    <shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="50,50,0"/></transform><fillColor value="#ff$grey$grey$grey"/>
                    <effect id="com.alightcreative.effects.lumakey3" locallyApplied="true"><property name="lowThreshold" type="float" value="$low"/><property name="highThreshold" type="float" value="1"/><property name="feather" type="float" value="0.05"/>
                    <property name="invert" type="bool" value="false"/><property name="weighted" type="bool" value="true"/></effect><property name="size" type="vec2" value="50,50"/></shape></scene>"""
                )
                engine.setScene(migration.migrate(scene).scene, null)
                val light = engine.render(0, 100, 100).getRGB(50, 50) and 255
                assertTrue("threshold $low, grey $grey: $light", if (shown) light > grey.toInt(16) - 6 else light < 12)
            }
        }
    }
}
