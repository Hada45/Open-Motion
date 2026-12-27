package app.absentmotion.editor

import app.absentmotion.model.*
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.DataBufferInt
import java.io.File

class QuickRemovalTest {
    private val root = File(System.getProperty("am.repo") ?: "..").canonicalFile

    private fun scene(inner: String, opacity: String = """<opacity><kf t="0" v="0"/><kf t="1" v="1"/></opacity>""") = Scene.parse("""<scene title="q" width="200" height="200" fps="30" totalTime="1000" bgcolor="#ffffffff">
<shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="60,60,0"/>$opacity</transform><property name="size" type="vec2" value="40,40"/><fillColor value="#ff00ff00"/>$inner</shape></scene>""")

    @Test fun deletingAllKeyframesKeepsTheValueAtThePlayhead() {
        val opacity = scene("").layers.first().node.children.first { it.name == "transform" }.children.first { it.name == "opacity" }
        assertTrue(opacity.isKeyframed)
        val still = opacity.withoutKeyframes(0.5f)
        assertFalse(still.isKeyframed)
        assertTrue(still.children.none { it.name == "kf" })
        assertEquals(0.5f, still["value"]!!.toFloat(), 0.01f)
        assertEquals("a value without keyframes stays as it is", still, still.withoutKeyframes(0.2f))
    }

    @Test fun removingAllEffectsLeavesTheRest() {
        val layer = scene("""<effect id="absent.gaussianblur"/><effect id="absent.tiles"/>""").layers.first()
        assertEquals(2, layer.effects.size)
        val bare = layer.withoutEffects()
        assertTrue(bare.effects.isEmpty())
        assertEquals(layer.node.children.filterNot { it.name == "effect" }, bare.node.children)
    }

    @Test fun shadowAlphaAboveAHundredPercentIsDenser() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            fun darkness(alpha: Float): Long {
                engine.setScene(scene("""<shadow direction="outside"><color value="#ff000000"/><opacity value="$alpha"/><size value="40"/><hardness value="0"/><offset value="60,60"/></shadow>""", ""), root)
                return (engine.render(500, 200, 200).raster.dataBuffer as DataBufferInt).data.sumOf { 255L - (it and 0xff) }
            }
            val none = darkness(0f)
            val full = darkness(1f) - none
            val dense = darkness(3f) - none
            assertTrue("shadow draws at 100% ($full)", full > 1000)
            assertTrue("300% is denser than 100% ($dense vs $full)", dense > full * 1.3)
        }
    }
}
