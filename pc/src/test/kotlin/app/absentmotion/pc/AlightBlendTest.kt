package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class AlightBlendTest {
    private fun pixel(mode: String, background: String, colour: String, opacity: Float, premul: Boolean, imported: Boolean = false): IntArray {
        val source = if (premul) """ blendSource="premul"""" else ""
        val scene = Scene.parse(
            """<scene width="40" height="40" fps="30" totalTime="1000" bgcolor="#ff$background"${if (imported) """ alightImport="true"""" else ""}>
            <shape id="1" startTime="0" endTime="1000" fillType="color" blending="$mode"$source s=".rect"><transform><location value="20,20,0"/><opacity value="$opacity"/></transform>
            <property name="size" type="vec2" value="20,20"/><fillColor value="#ff$colour"/></shape></scene>"""
        )
        val root = File("..").canonicalFile
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setScene(scene, null)
            val argb = engine.render(0, 40, 40).getRGB(20, 20)
            return intArrayOf(argb shr 16 and 255, argb shr 8 and 255, argb and 255)
        }
    }

    private fun near(expected: IntArray, actual: IntArray, slack: Int) = expected.indices.all { abs(expected[it] - actual[it]) <= slack }

    @Test fun alightHardAndSoftLightBlendThePremultipliedColourWithOpacityTwice() {
        val measured = listOf(
            listOf("hard-light", "c06040", "4080c0", 0.5f, intArrayOf(156, 84, 60)),
            listOf("hard-light", "c06040", "4080c0", 0.25f, intArrayOf(181, 91, 61)),
            listOf("hard-light", "e0e0c0", "e0d020", 0.5f, intArrayOf(217, 214, 150)),
            listOf("soft-light", "e0e0c0", "4080c0", 0.5f, intArrayOf(203, 210, 186)),
            listOf("soft-light", "c06040", "e0d020", 0.5f, intArrayOf(189, 94, 57)),
        )
        for ((mode, background, colour, opacity, alight) in measured) {
            val shown = pixel(mode as String, background as String, colour as String, opacity as Float, true)
            assertTrue("$mode $background $colour $opacity: ${shown.toList()}", near(alight as IntArray, shown, 4))
        }
    }

    @Test fun plainHalfTransparentLayersOfImportsMixLikeInAlightsOwnFilm() {
        val measured = listOf(
            listOf("overlay", "4a1ac8", "bdf428", intArrayOf(71, 27, 143)),
            listOf("soft-overlay", "6f1ac8", "92f428", intArrayOf(105, 27, 171)),
            listOf("color", "5d1a28", "a7f4c8", intArrayOf(59, 44, 37)),
            listOf("hue", "6f1ac8", "92f428", intArrayOf(113, 88, 137)),
            listOf("diff", "421ac8", "c6f4c8", intArrayOf(89, 96, 128)),
            listOf("linear-dodge", "641a28", "9ff4c8", intArrayOf(157, 113, 112)),
            listOf("color-burn", "6f1ac8", "92f428", intArrayOf(71, 16, 128)),
        )
        for ((mode, background, colour, alight) in measured) {
            val shown = pixel(mode as String, background as String, colour as String, 0.6f, false, imported = true)
            assertTrue("$mode $background $colour: ${shown.toList()}", near(alight as IntArray, shown, 5))
        }
    }

    @Test fun projectsWithoutTheImportMarkKeepTheirBlend() {
        val plain = pixel("hard-light", "c06040", "4080c0", 0.5f, false)
        assertTrue(plain.toList().toString(), near(intArrayOf(144, 96, 112), plain, 3))
        val overlay = pixel("overlay", "4a1ac8", "bdf428", 0.6f, false)
        assertTrue(overlay.toList().toString(), near(intArrayOf(95, 40, 177), overlay, 3))
        assertTrue("a full layer is the same in both", near(pixel("overlay", "4a1ac8", "bdf428", 1f, false), pixel("overlay", "4a1ac8", "bdf428", 1f, false, imported = true), 0))
    }

    @Test fun semiTransparentWhiteDodgeModesGlowInsteadOfWashingOut() {
        val normal = pixel("normal", "c04020", "ffffff", 0.5f, false)
        val linear = pixel("linear-dodge", "c04020", "ffffff", 0.5f, false)
        val dodge = pixel("color-dodge", "c04020", "ffffff", 0.5f, false)
        assertTrue("linear-dodge=${linear.toList()} normal=${normal.toList()}", !near(normal, linear, 10))
        assertTrue("linear-dodge=${linear.toList()}", near(intArrayOf(255, 192, 160), linear, 4))
        assertTrue("color-dodge=${dodge.toList()} normal=${normal.toList()}", !near(normal, dodge, 10))
        assertTrue("color-dodge=${dodge.toList()}", dodge[0] > 240 && dodge[1] < 200 && dodge[2] < 100)
    }
}
