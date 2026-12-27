package app.absentmotion.editor

import app.absentmotion.model.Scene
import app.absentmotion.model.effects
import app.absentmotion.model.withEffect
import app.absentmotion.model.withEffectProperty
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ColliderFitTest {
    private fun scene(shape: String, size: String) = Scene.parse("""<scene width="400" height="400" fps="30" totalTime="1000"><shape id="1" startTime="0" endTime="1000" fillType="color" s="$shape">
<transform><location value="200,100,0"/><rotation value="90"/><scale value="2,2"/></transform><property name="size" type="vec2" value="$size"/><fillColor value="#ffffffff"/><effect id="absent.collider2d"/></shape></scene>""")

    @Test fun theSolidPartOfAPictureGivesTheOutline() {
        val hull = alphaHull(100, 100) { x, y -> if (x in 25..74 && y in 50..99) 255 else 0 }
        assertEquals(-0.5f, hull.minOf { it.x }, 0.03f)
        assertEquals(0.5f, hull.maxOf { it.x }, 0.03f)
        assertEquals(0f, hull.minOf { it.y }, 0.03f)
        assertEquals(1f, hull.maxOf { it.y }, 0.03f)
        assertTrue(alphaHull(10, 10) { _, _ -> 0 }.size < 3)
        val round = alphaHull(200, 200) { x, y -> if (kotlin.math.hypot(x - 99.5, y - 99.5) < 90) 255 else 0 }
        assertTrue("a circle keeps few points: ${round.size}", round.size in 12..24)
    }

    @Test fun aFittedColliderFollowsTheLayerAndItsSize() {
        val scene = scene(".rect", "60,30")
        val layer = scene.layers.first().at(0, 30)
        val outline = layer.fitOutline(android.content.Desk.context, 0, 30)
        assertNotNull(outline)
        val fitted = layer.withEffect(0) { it.withEffectProperty("fit", "bool", "true", layer.t, layer.snap).withEffectProperty("outline", "text", outline!!, layer.t, layer.snap) }
        val world = scene.colliderOutline(fitted, fitted.effects.first(), 0)
        val xs = world.filterIndexed { i, _ -> i % 2 == 0 }
        val ys = world.filterIndexed { i, _ -> i % 2 == 1 }
        assertEquals("turned a quarter and doubled", 120f, xs.max() - xs.min(), 1f)
        assertEquals(240f, ys.max() - ys.min(), 1f)
        val place = scene.place(fitted, 0)
        val (lx, ly) = place.unplaced(xs[0], ys[0])
        assertEquals(60f, kotlin.math.abs(lx), 0.5f)
        assertEquals(30f, kotlin.math.abs(ly), 0.5f)
    }
}
