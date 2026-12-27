package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ChromaKeyNeutralTest {
    private val root = File("..").canonicalFile

    private fun key(colour: String, style: Int) =
        """<effect id="absent.chromakey" hidden="false"><property name="key" type="color" value="$colour"/><property name="style" type="float" value="$style"/></effect>"""

    private fun scene(style: Int) = Scene.parse(
        """<scene width="400" height="400" fps="30" totalTime="1000" bgcolor="#ff000000"><embedScene id="10" startTime="0" endTime="1000">
        <transform><location value="200,200,0"/></transform><scene width="400" height="400" fps="30" totalTime="1000" bgcolor="#00000000">
        <shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="200,200,0"/></transform><property name="size" type="vec2" value="400,400"/><fillColor value="#ff00ff00"/></shape>
        <shape id="2" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="200,200,0"/></transform><property name="size" type="vec2" value="100,100"/><fillColor value="#ff606060"/></shape>
        </scene>${key("#ff00ff00", style)}${key("#ff000000", style)}</embedScene></scene>"""
    )

    @Test fun anImportedBlackKeyAlsoTakesTheDarkGreysAway() {
        fun left(grey: String): Int {
            val scene = Scene.parse("""<scene width="100" height="100" fps="30" totalTime="1000" bgcolor="#ffff0000"><shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="50,50,0"/></transform>
                <fillColor value="$grey"/><effect id="absent.chromakey"><property name="key" value="#ff000000"/><property name="tolerance" value="0.12"/><property name="softness" value="0.04"/><property name="luma" value="0.25"/><property name="neutralLuma" value="0.25"/><property name="style" value="1"/></effect>
                <property name="size" type="vec2" value="50,50"/></shape></scene>""")
            return DesktopEngine(root.resolve("shared/assets"), root).use { it.setScene(scene, null); it.render(0, 100, 100).getRGB(50, 50) shr 16 and 255 }
        }
        assertEquals("dark grey is gone", 255, left("#ff4d4d4d"))
        assertEquals("half grey is half gone", 180, left("#ff6b6b6b"), 25)
        assertEquals("light grey stays", 0x99, left("#ff999999"))
    }

    private fun assertEquals(message: String, expected: Int, actual: Int, margin: Int) =
        org.junit.Assert.assertTrue("$message: $actual", kotlin.math.abs(expected - actual) <= margin)

    @Test fun aGreyObjectSurvivesGreenThenBlackKeysAtDefaultSettings() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            for (style in 0..1) {
                engine.setScene(scene(style), null)
                val image = engine.render(0, 400, 400)
                assertEquals("grey stays, style $style", 0x60, image.getRGB(200, 200) shr 8 and 255)
                assertEquals("green goes, style $style", 0, image.getRGB(20, 20) shr 8 and 255)
            }
        }
    }

    @Test fun importedDefringeTakesTheKeyOutOfEdgesAndLeavesNoHaze() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            fun shown(colour: String, behind: String): List<Int> {
                engine.setScene(Scene.parse("""<scene width="100" height="100" fps="30" totalTime="1000" bgcolor="$behind"><shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="50,50,0"/></transform>
                    <fillColor value="$colour"/><effect id="absent.chromakey"><property name="key" value="#ff00b140"/><property name="tolerance" value="0.22"/><property name="softness" value="0.04"/><property name="defringe" type="bool" value="true"/>
                    <property name="luma" value="0.25"/><property name="neutralLuma" value="0.25"/><property name="style" value="2"/></effect><property name="size" type="vec2" value="50,50"/></shape></scene>"""), null)
                val pixel = engine.render(0, 100, 100).getRGB(50, 50)
                return listOf(16, 8, 0).map { pixel shr it and 255 }
            }
            assertEquals("the green of a compressed video", listOf(255, 255, 255), shown("#ff23da00", "#ffffffff"))
            val edge = shown("#ff7fd89f", "#ffff00ff")
            listOf(182, 90, 189).forEachIndexed { i, alight -> assertTrue("half covered edge $edge", edge[i] in alight - 9..alight + 9) }
        }
    }
}
