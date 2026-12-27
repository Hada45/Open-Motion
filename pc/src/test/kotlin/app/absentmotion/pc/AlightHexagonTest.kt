package app.absentmotion.pc

import app.absentmotion.compat.EffectMigration
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AlightHexagonTest {
    @Test fun importedHexagonsAreMeasuredOnTheHeightAndTurnTheirPictureClockwise() {
        val root = File("..").canonicalFile
        val pack = root.resolve("shared/assets/effects")
        val migration = EffectMigration.parse(pack.resolve("foreign.json").readText(), EffectCatalog.parse { pack.resolve(it).inputStream() })
        val scene = Scene.parse(
            """<scene width="400" height="800" fps="30" totalTime="1000" bgcolor="#ff000000" amver="1028425" am="com.alightcreative.motion/5.0.273.1028425">
            <shape id="1" startTime="0" endTime="1000" fillType="gradient" s=".rect"><transform><location value="200,400,0"/></transform>
            <gradient type="linear" startColor="#ff404040" endColor="#ffffffff" start="0,0" end="1,0"/>
            <effect id="com.alightcreative.effects.hextile" locallyApplied="true"><property name="size" type="float" value="40"/><property name="stretch" type="float" value="1"/><property name="lineWidth" type="float" value="0.05"/>
            <property name="feather" type="float" value="0.05"/><property name="angle" type="float" value="0"/><property name="texCrop" type="float" value="0.5"/><property name="texTwirl" type="float" value="90"/></effect>
            <property name="size" type="vec2" value="200,400"/></shape></scene>"""
        )
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(migration.migrate(scene).scene, null)
            val image = engine.render(0, 400, 800)
            val light = { x: Int, y: Int -> image.getRGB(x, y) and 255 }
            assertTrue("line at the side of the middle hexagon: ${light(360, 400)} and ${light(40, 400)}", light(360, 400) < 30 && light(40, 400) < 30)
            assertTrue("no line inside it: ${light(280, 400)}", light(280, 400) > 100)
            assertTrue("dark above and bright below: ${light(200, 300)} and ${light(200, 500)}", light(200, 500) > light(200, 300) + 50)
        }
    }
}
