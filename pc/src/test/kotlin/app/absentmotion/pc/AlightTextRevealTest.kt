package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class AlightTextRevealTest {
    private fun brightness(effect: String, fill: String = "#ffffffff", opacity: Float = 1f, imported: Boolean = true): Float {
        val scene = Scene.parse(
            """<scene width="200" height="200" fps="30" totalTime="1000" bgcolor="#ff000000"${if (imported) " alightImport=\"true\"" else ""}>
            <text id="1" startTime="0" endTime="1000" fillType="color" size="80" wrapWidth="200" align="center"><transform><location value="100,100,0"/><opacity value="$opacity"/></transform>
            <fillColor value="$fill"/>$effect<content>I</content></text></scene>"""
        )
        val root = File("..").canonicalFile
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(scene, null)
            val image = engine.render(0, 200, 200)
            return (0 until 200).maxOf { x -> (0 until 200).maxOf { y -> image.getRGB(x, y) and 0xff } } / 255f
        }
    }

    private fun reveal(easeIn: Float, easeOut: Float, style: Int?) = """<effect id="absent.texttransform">
        <property name="version" type="float" value="1"/><property name="start" type="float" value="0.25"/><property name="overlap" type="float" value="10"/>
        <property name="alpha" type="float" value="-1"/><property name="easeIn" type="float" value="$easeIn"/><property name="easeOut" type="float" value="$easeOut"/>""" +
        (style?.let { """<property name="style" type="float" value="$it"/>""" } ?: "") + "</effect>"

    @Test fun halfRevealedCharactersFollowAlightsEaseCurves() {
        assertEquals(1f, brightness(""), 0.02f)
        assertEquals(0.67f, brightness(reveal(0f, 0f, 1)), 0.04f)
        assertEquals(0.25f, brightness(reveal(-1f, 1f, 1)), 0.04f)
        assertEquals(0.90f, brightness(reveal(1f, -1f, 1)), 0.04f)
    }

    private fun fade(alpha: Float, end: Float, fade: Int?) = """<effect id="absent.texttransform">
        <property name="version" type="float" value="1"/><property name="style" type="float" value="1"/><property name="end" type="float" value="$end"/>
        <property name="alpha" type="float" value="$alpha"/>""" + (fade?.let { """<property name="fade" type="float" value="$it"/>""" } ?: "") + "</effect>"

    @Test fun aPositiveAlphaHidesTheLettersOutsideTheRange() {
        assertEquals("inside", 1f, brightness(fade(1f, 1f, 1), imported = false), 0.02f)
        assertEquals("outside", 0f, brightness(fade(1f, 0f, 1), imported = false), 0.02f)
        assertEquals("half", 0.5f, brightness(fade(0.5f, 0f, 1), imported = false), 0.03f)
        assertEquals("a project saved before keeps its look", 1f, brightness(fade(1f, 0f, null), imported = false), 0.02f)
        assertEquals("imported", 0f, brightness(fade(1f, 0f, null)), 0.02f)
    }

    @Test fun importedTransparentTextIsAsBrightAsInAlightMotion() {
        assertEquals("half transparent fill", 0.5f, brightness(fade(0f, 1f, 1), fill = "#80ffffff"), 0.03f)
        assertEquals("layer at 40 %", 0.4f, brightness(fade(0f, 1f, 1), opacity = 0.4f), 0.03f)
        assertEquals("Alpha is taken off the layer's opacity", 0.15f, brightness(fade(-0.25f, 1f, 1), opacity = 0.4f), 0.03f)
        assertEquals(0f, brightness(fade(-0.5f, 1f, 1), opacity = 0.4f), 0.02f)
        assertEquals("plain text at 40 %", 0.4f, brightness("", opacity = 0.4f), 0.02f)
    }

    @Test fun savedProjectsKeepTheLinearReveal() {
        assertEquals(0.25f, brightness(reveal(0f, 0f, null)), 0.04f)
    }
}
