package app.absentmotion.pc

import app.absentmotion.compat.EffectMigration
import app.absentmotion.effects.EffectCatalog
import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class AlightTurbulenceTest {
    @Test fun importedTurbulentDisplaceMovesBothWaysLikeInAlightsOwnFilm() {
        val root = File("..").canonicalFile
        val pack = root.resolve("shared/assets/effects")
        val migration = EffectMigration.parse(pack.resolve("foreign.json").readText(), EffectCatalog.parse { pack.resolve(it).inputStream() })
        val measured = mapOf(
            Triple("turbulentdisplace2", "2", "0") to listOf(listOf(372, 504, 46, 122), listOf(706, 636, 189, 191), listOf(643, 388, 166, 43), listOf(376, 382, 67, 59), listOf(811, 652, 229, 188)),
            Triple("turbulentdisplace2", "4", "0") to listOf(listOf(372, 504, 67, 109), listOf(706, 636, 186, 167), listOf(294, 624, 44, 168), listOf(280, 466, 23, 89), listOf(811, 652, 230, 183)),
            Triple("turbulentdisplace3", "2", "1,1") to listOf(listOf(689, 527, 198, 133), listOf(610, 417, 164, 78), listOf(359, 424, 57, 73), listOf(563, 690, 147, 222), listOf(294, 624, 33, 178)),
        )
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            for ((kind, places) in measured) for ((axis, end) in listOf("1,0", "0,1").withIndex()) {
                val (effect, direction, stretch) = kind
                val scene = Scene.parse(
                    """<scene width="1080" height="1080" fps="30" totalTime="1000" bgcolor="#ff000000" amver="1028425" am="com.alightcreative.motion/5.0.273.1028425">
                    <shape id="1" startTime="0" endTime="1000" fillType="gradient" s=".rect"><transform><location value="540,540,0"/><scale value="1.6,1.6"/></transform>
                    <gradient type="linear" startColor="#ff000000" endColor="#ffffffff" start="0,0" end="$end"/>
                    <effect id="com.alightcreative.effects.$effect" locallyApplied="true"><property name="position" type="vec2" value="100,40"/><property name="intensity" type="float" value="0.12"/>
                    <property name="evolution" type="float" value="1"/><property name="direction" type="int" value="$direction"/><property name="scale" type="float" value="3"/>
                    <property name="stretch" type="${if (',' in stretch) "vec2" else "float"}" value="$stretch"/><property name="seed" type="float" value="0"/><property name="singleAxis" type="bool" value="true"/>
                    <property name="screenSpace" type="bool" value="false"/><property name="octaves" type="float" value="1"/><property name="offs" type="float" value="0"/></effect>
                    <property name="size" type="vec2" value="200,150"/></shape></scene>"""
                )
                engine.setScene(migration.migrate(scene).scene, null)
                val image = engine.render(0, 1080, 1080)
                for (place in places) {
                    val shown = image.getRGB(place[0], place[1]) and 255
                    val along = (place[2 + axis] - 1) / 253f
                    val alight = 255 * along * along * (3 - 2 * along)
                    assertTrue("$effect direction $direction at ${place[0]},${place[1]} ${if (axis == 0) "sideways" else "downwards"}: $shown instead of $alight", abs(shown - alight) <= 7)
                }
            }
        }
    }
}
