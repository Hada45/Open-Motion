package app.absentmotion.effects

import app.absentmotion.model.XmlNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ParticularTest {
    private val pack = File("../shared/assets/effects")
    private val catalog = EffectCatalog.parse { File(pack, it).inputStream() }

    @Test fun particularPresetsAndShapeVisibilityWork() {
        val particular = catalog.find("absent.particular")
        assertNotNull(particular)
        particular!!
        assertEquals("procedural", particular.category)
        assertTrue(particular.native)
        assertEquals(11, particular.presets.size)

        val base = particular.instance()
        fun visibleIds(instance: XmlNode) = particular.params.filter { particular.shown(it, instance, 0f) }.map { it.id }.toSet()

        val circleVisible = visibleIds(base)
        assertFalse("shapeRoundness hidden for Circle", "shapeRoundness" in circleVisible)
        assertFalse("starPoints hidden for Circle", "starPoints" in circleVisible)
        assertFalse("ringThickness hidden for Circle", "ringThickness" in circleVisible)
        assertFalse("lineThickness hidden for Circle", "lineThickness" in circleVisible)

        val starInstance = base.copy(children = base.children.map { if (it["name"] == "shape") it.with("value", "5") else it })
        val starVisible = visibleIds(starInstance)
        assertTrue("starPoints shown for Star", "starPoints" in starVisible)
        assertTrue("starInner shown for Star", "starInner" in starVisible)
        assertFalse("ringThickness hidden for Star", "ringThickness" in starVisible)

        for (preset in particular.presets) {
            val inst = particular.instance(preset, 4000)
            assertEquals("absent.particular", inst["id"])
            assertTrue("${preset.name} thumbnail exists", File(pack, particular.thumbnail(preset)).isFile)
        }
    }
}
