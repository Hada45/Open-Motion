package app.absentmotion.effects

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TextAnimatorAndMotionTileTest {
    private val pack = File("../shared/assets/effects")
    private val catalog = EffectCatalog.parse { File(pack, it).inputStream() }

    @Test fun textTransformIncludesTrackingSkewBlurAndPresets() {
        val fx = catalog.find("absent.texttransform")
        assertNotNull(fx)
        val paramIds = fx!!.params.map { it.id }.toSet()
        assertTrue(paramIds.containsAll(listOf("tracking", "skew", "blur")))

        val presetSlugs = fx.presets.map { it.slug }.toSet()
        assertTrue(
            presetSlugs.containsAll(
                listOf(
                    "wave",
                    "spin-cascade",
                    "blur-fade-in",
                    "cinematic-tracking",
                    "typewriter-pop",
                    "random-scatter",
                    "kinetic-skew-slide",
                ),
            ),
        )
        for (preset in fx.presets) {
            val node = fx.instance(preset, 2000)
            assertEquals("absent.texttransform", node["id"])
        }
    }

    @Test fun motionTileProIncludesOutputBoundsPhaseOriginAndPresets() {
        val fx = catalog.find("absent.tiles")
        assertNotNull(fx)
        val byId = fx!!.params.associateBy { it.id }
        for (id in listOf("outWidth", "outHeight", "phase", "phaseHorizontal", "tileOrigin")) {
            assertTrue("Missing tiles param $id", id in byId)
        }
        assertEquals("1.000000", byId.getValue("outWidth").default)
        assertEquals("1.000000", byId.getValue("outHeight").default)
        assertEquals("0.000000", byId.getValue("phase").default)

        val presetSlugs = fx.presets.map { it.slug }.toSet()
        assertTrue(presetSlugs.containsAll(listOf("motion-tile-300", "brick-shift", "mirror-wide-400")))

        val sksl = File(pack, "tiles.json").readText()
        for (uniform in listOf("uniform float outWidth;", "uniform float outHeight;", "uniform float phase;", "uniform float phaseHorizontal;", "uniform float2 tileOrigin;")) {
            assertTrue("Missing SkSL uniform: $uniform", uniform in sksl)
        }
    }
}
