package app.absentmotion.pc

import app.absentmotion.compat.EffectMigration
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class AlightRaysTest {
    private val root = File("..").canonicalFile
    private val pack = root.resolve("shared/assets/effects")
    private val migration = EffectMigration.parse(pack.resolve("foreign.json").readText(), EffectCatalog.parse { pack.resolve(it).inputStream() })

    private fun levels(strength: String, size: String, scale: String = "1,1"): List<Int> {
        val scene = Scene.parse(
            """<scene width="1080" height="1080" fps="30" totalTime="1000" bgcolor="#ff000000" amver="1028425" am="com.alightcreative.motion/5.0.273.1028425">
            <shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="540,540,0"/><scale value="$scale"/></transform><fillColor value="#ffffffff"/>
            <effect id="com.alightcreative.effects.rays" locallyApplied="true"><property name="strength" type="float" value="$strength"/></effect>
            <property name="size" type="vec2" value="$size"/></shape></scene>"""
        )
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(migration.migrate(scene).scene, null)
            val image = engine.render(0, 1080, 1080)
            return listOf(96, 180, 300).map { image.getRGB(540 + it, 540) and 255 }
        }
    }

    @Test fun raysOfASmallLayerReachAsFarAsInAlightsOwnFilm() {
        val measured = mapOf("0.15" to listOf(47, 10, 3), "0.5" to listOf(68, 36, 22), "2" to listOf(22, 13, 8))
        for ((strength, alight) in measured) for ((size, scale) in listOf("60,60" to "1,1", "-60,-60" to "1,1", "30,30" to "2,2")) {
            val shown = levels(strength, size, scale)
            assertTrue("strength $strength, size $size x $scale: $shown instead of $alight", shown.indices.all { abs(shown[it] - alight[it]) <= 3 })
        }
    }
}
