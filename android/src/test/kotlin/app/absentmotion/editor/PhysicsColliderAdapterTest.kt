package app.absentmotion.editor

import app.absentmotion.library.ProjectStore
import app.absentmotion.model.COLLIDER_EFFECT
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.ShapeOutlines
import app.absentmotion.model.XmlNode
import app.absentmotion.model.addEffect
import app.absentmotion.model.parseSvgPath
import app.absentmotion.model.withContent
import app.absentmotion.model.withHoles
import app.absentmotion.physics.PVertex
import app.absentmotion.physics.PhysicsMesh
import app.absentmotion.physics.PhysicsShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.abs

class PhysicsColliderAdapterTest {
    private fun layer(id: Long, shape: String, x: Float, y: Float) =
        Layer(XmlNode("shape", mapOf("id" to "$id", "s" to shape, "startTime" to "0", "endTime" to "999")))
            .withTransform("location", x, y, 3f).withProp("size", "vec2", 20f, 20f)

    private fun scene(vararg layers: Layer) =
        Scene(Scene.create("Physics", 300, 200, 30, 0).node.with("totalTime", "999").copy(children = layers.map { it.node }))

    private fun area(poly: List<PVertex>) =
        abs(poly.indices.sumOf { i -> val a = poly[i]; val b = poly[(i + 1) % poly.size]; a.x * b.y - b.x * a.y }) / 2.0

    private fun PhysicsMesh.contains(x: Double, y: Double) = parts.any { poly ->
        val p = PVertex(x, y)
        poly.indices.all { i ->
            val a = poly[i]
            val b = poly[(i + 1) % poly.size]
            (b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x) >= -1e-9
        }
    }

    @Test fun bodyPlacementIsParentRelativeAndRejectsInvalidParentScale() {
        val p = layer(1, ".rect", 100f, 70f).withTransform("scale", 2f, 2f)
        val c = layer(2, ".circle", 20f, 0f).let { it.copy(node = it.node.with("parent", "1")) }
        val source = scene(p, c)
        assertEquals(140.0, physicsBody(source, c, 0, 29)!!.x, 1e-6)
        assertNull(physicsBody(scene(p.withTransform("scale", 0f, 1f), c), c, 0, 29))
        assertNull(physicsBody(scene(p.withTransform("scale", 2f, 1f), c), c, 0, 29))
    }

    @Test fun textFallsOnALockedLayerToo() {
        fun landed(lock: String?): List<Float> {
            val ground = layer(2, ".rect", 150f, 120f).let { it.copy(node = it.node.with("lock", lock)) }
            fun prop(name: String, type: String, value: String) = XmlNode("property", mapOf("name" to name, "type" to type, "value" to value))
            val effect = XmlNode("effect", mapOf("id" to "absent.textphysics"), listOf(prop("colliderMode", "float", "1"), prop("colliderLayer", "string", "2")))
            val text = Layer(XmlNode("text", mapOf("id" to "1", "startTime" to "0", "endTime" to "999"), listOf(effect))).withTransform("location", 150f, 40f, 0f)
            var out = FloatArray(0)
            PhysicsTextCache().apply(scene(ground, text), 900, { _, _ -> null }, { _, _ -> floatArrayOf(0f, -5f, -5f, 5f, 5f) }, { _, v -> v?.let { out = it }; true })
            return out.toList()
        }
        val open = landed(null)
        assertTrue(open.isNotEmpty())
        assertEquals(open, landed("all"))
    }

    @Test fun detailedNativePresetsKeepConcaveSilhouettesAndFallbackWhenMissing() {
        val old = ShapeOutlines.native
        try {
            val arrow = layer(7, ".arrow", 120f, 80f).withProp("start", "vec2", 0f, 0f).withProp("end", "vec2", 80f, 0f)
                .withProp("lineWidth", "float", 10f).withProp("headWidth", "float", 40f).withProp("headLength", "float", 30f)
                .withTransform("scale", 1.5f, 1.5f).withTransform("rotation", 35f)
            val arrowScene = Scene.parse(scene(arrow).toXml())
            ShapeOutlines.native = { xml, _, rounded ->
                val nativeInput = Scene.parse(xml).layer(7)!!
                assertEquals(".arrow", nativeInput.shape)
                assertTrue(rounded)
                "M0 5L50 5L50 20L80 0L50 -20L50 -5L0 -5Z"
            }
            val arrowBody = physicsBody(arrowScene, arrowScene.layer(7)!!, 0, 20)!!
            assertFalse(arrowBody.mesh!!.fallback)
            assertTrue(arrowBody.mesh!!.contains(112.5, 0.0))
            assertFalse(arrowBody.mesh!!.contains(30.0, 18.0))
            assertEquals(120.0, arrowBody.width, 0.01)

            val plus = layer(6, ".plus", 90f, 60f).withProp("size", "vec2", 40f, 30f).withProp("stemSize", "float", 12f)
            val plusScene = scene(plus)
            ShapeOutlines.native = { xml, _, rounded ->
                val input = Scene.parse(xml).layer(6)!!
                assertEquals(".plus", input.shape)
                assertTrue(rounded)
                "M-6 -30L6 -30L6 -6L40 -6L40 6L6 6L6 30L-6 30L-6 6L-40 6L-40 -6L-6 -6Z"
            }
            val plusMesh = physicsBody(plusScene, plus, 0, 10)!!.mesh!!
            assertFalse(plusMesh.fallback)
            assertTrue(plusMesh.contains(39.0, 0.0))
            assertTrue(plusMesh.contains(0.0, -29.0))
            for (x in listOf(-20.0, 20.0)) for (y in listOf(-15.0, 15.0)) assertFalse(plusMesh.contains(x, y))
            assertEquals(12.0 * (80 + 60) - 144, plusMesh.parts.sumOf(::area), 0.01)

            val paths = mapOf(
                ".teardrop" to "M20 0C20 -11.0457 8 -24 2 -60L-2 -60C-8 -24 -20 -11.0457 -20 0C-20 11.0457 -11.0457 20 2.38498e-07 20C11.0457 20 20 11.0457 20 -3.49691e-06Z",
                ".multifoil" to "M11.7557 -16.1803C11.7557 -16.1803 12.5664 -40 -1.74846e-06 -40C-12.5664 -40 -11.7557 -16.1803 -11.7557 -16.1803C-11.7557 -16.1803 -34.159 -24.312 -38.0423 -12.3607C-41.9255 -0.409351 -19.0211 6.18034 -19.0211 6.18034C-19.0211 6.18034 -33.6778 24.9744 -23.5114 32.3607C-13.345 39.747 2.38498e-07 20 2.38498e-07 20C2.38498e-07 20 13.345 39.747 23.5114 32.3607C33.6778 24.9743 19.0211 6.18034 19.0211 6.18034C19.0211 6.18034 41.9255 -0.409364 38.0423 -12.3607C34.159 -24.312 11.7557 -16.1803 11.7557 -16.1803Z",
            )
            for ((name, path) in paths) {
                val outline = layer(1, name, 100f, 100f)
                val targetScene = scene(outline)
                ShapeOutlines.native = { _, _, _ -> path }
                val mesh = physicsBody(targetScene, outline, 0, 3)!!.mesh!!
                assertFalse(name, mesh.fallback)
                assertTrue(mesh.contains(0.0, 0.0))
                if (name == ".teardrop") {
                    assertTrue(mesh.contains(0.0, -52.0))
                    assertFalse(mesh.contains(16.0, -52.0))
                } else {
                    assertTrue(mesh.contains(0.0, -37.0))
                    assertFalse(mesh.contains(0.0, 30.0))
                }
                ShapeOutlines.native = { _, _, _ -> null }
                assertTrue(physicsBody(targetScene, outline, 0, 3)!!.mesh!!.fallback)
            }
        } finally {
            ShapeOutlines.native = old
        }
    }

    @Test fun starEllipseGroupAndGlyphContoursHaveUsefulCollisionGeometry() {
        val star = layer(1, ".star", 100f, 100f).withProp("outerRadius", "float", 24f).withProp("innerRadius", "float", 8f)
        val ellipse = layer(2, ".circle", 40f, 40f).withTransform("scale", -2f, 1f)
        val content = scene(star, ellipse)
        val shape = physicsBody(content, star, 0, 29)!!
        assertEquals(PhysicsShape.Mesh, shape.shape)
        assertFalse(shape.mesh!!.fallback)
        assertEquals(80.0, physicsBody(content, ellipse, 0, 29)!!.width, 0.01)

        val group = Layer(XmlNode("embedScene", mapOf("id" to "30", "startTime" to "0", "endTime" to "999"), listOf(content.node)))
        val gs = scene(group)
        assertTrue(physicsBody(gs, group, 0, 29)!!.mesh!!.parts.size > 1)

        val glyph = Layer(XmlNode("text", mapOf("id" to "5", "size" to "18", "wrapWidth" to "50", "startTime" to "0", "endTime" to "999"))).withContent("O")
        val gs2 = scene(glyph)
        val path = parseSvgPath("M -10 -10 L 10 -10 L 10 10 L -10 10 Z M -4 -4 L -4 4 L 4 4 L 4 -4 Z").withHoles()
        val gb = physicsBody(gs2, glyph, 0, 29, outline = path)!!
        assertFalse(gb.mesh!!.contains(0.0, 0.0))
        assertTrue(gb.mesh!!.contains(9.0, 0.0))
        assertTrue(physicsBody(gs2, glyph, 0, 29)!!.mesh!!.fallback)
    }

    @Test fun collider2dUsesConfiguredShapeAndIgnoresHiddenEffect() {
        val colliderEffect = XmlNode(
            "effect",
            mapOf("id" to COLLIDER_EFFECT, "hidden" to "false"),
            listOf(
                XmlNode("property", mapOf("name" to "shape", "type" to "float", "value" to "0")),
                XmlNode("property", mapOf("name" to "width", "type" to "float", "value" to "120")),
                XmlNode("property", mapOf("name" to "height", "type" to "float", "value" to "60")),
            ),
        )
        val wallShape = layer(10, ".rect", 150f, 120f)
            .withProp("size", "vec2", 250f, 200f)
            .addEffect(colliderEffect)
        val nullCircle = Layer(XmlNode("nullobj", mapOf("id" to "11", "startTime" to "0", "endTime" to "999")))
            .withTransform("location", 80f, 60f, 0f)
            .addEffect(
                XmlNode(
                    "effect",
                    mapOf("id" to COLLIDER_EFFECT, "hidden" to "false"),
                    listOf(
                        XmlNode("property", mapOf("name" to "shape", "type" to "float", "value" to "2")),
                        XmlNode("property", mapOf("name" to "width", "type" to "float", "value" to "90")),
                        XmlNode("property", mapOf("name" to "height", "type" to "float", "value" to "90")),
                    ),
                ),
            )
        val nullTriangle = Layer(XmlNode("nullobj", mapOf("id" to "12", "startTime" to "0", "endTime" to "999")))
            .withTransform("location", 220f, 90f, 0f)
            .addEffect(
                XmlNode(
                    "effect",
                    mapOf("id" to COLLIDER_EFFECT, "hidden" to "false"),
                    listOf(
                        XmlNode("property", mapOf("name" to "shape", "type" to "float", "value" to "1")),
                        XmlNode("property", mapOf("name" to "width", "type" to "float", "value" to "100")),
                        XmlNode("property", mapOf("name" to "height", "type" to "float", "value" to "80")),
                    ),
                ),
            )
        val disabledCollider = layer(13, ".rect", 50f, 50f)
            .withProp("size", "vec2", 30f, 20f)
            .addEffect(colliderEffect.with("hidden", "true"))

        val s = scene(wallShape, nullCircle, nullTriangle, disabledCollider)

        val boxBody = physicsBody(s, wallShape, 0, 29)!!
        assertEquals(PhysicsShape.Box, boxBody.shape)
        assertEquals(120.0, boxBody.width, 1e-6)
        assertEquals(60.0, boxBody.height, 1e-6)

        val circleBody = physicsBody(s, nullCircle, 0, 29)!!
        assertEquals(PhysicsShape.Circle, circleBody.shape)
        assertEquals(90.0, circleBody.width, 1e-6)
        assertEquals(90.0, circleBody.height, 1e-6)

        val triBody = physicsBody(s, nullTriangle, 0, 29)!!
        assertEquals(PhysicsShape.Mesh, triBody.shape)
        assertEquals(100.0, triBody.width, 1e-6)
        assertEquals(80.0, triBody.height, 1e-6)
        assertEquals(3, triBody.mesh!!.parts.single().size)

        val plainBody = physicsBody(s, disabledCollider, 0, 29)!!
        assertEquals(60.0, plainBody.width, 1e-6)
        assertEquals(40.0, plainBody.height, 1e-6)
    }

    @Test fun leftoverPhysicsToolXmlAndPresetFileAreIgnoredWhenLoadingProject() {
        val dir = Files.createTempDirectory("physics-legacy-load").toFile()
        try {
            File(dir, "physics-presets.xml").writeText("""<physicsPresets version="1"><preset name="Old" kind="world"><world gravity="9.8"/></preset></physicsPresets>""")
            val legacy = Scene.parse(
                """<scene title="Legacy" width="300" height="200" fps="30" totalTime="1000">
                    <amPhysics version="1" first="0" last="29"><world gravity="9.81" direction="90" scale="100" substeps="2" divider="1" response="true" continuous="true" iterations="6" width="300" height="200" walls=""/></amPhysics>
                    <shape id="1" s=".rect" startTime="0" endTime="1000">
                        <transform><location value="150,100,0"/></transform>
                        <property name="size" type="vec2" value="40,20"/>
                        <physicsContacts version="1"><event frame="5" begin="true" wall="Bottom"/></physicsContacts>
                    </shape>
                </scene>""",
            )
            val store = ProjectStore(dir)
            val id = store.create(legacy)
            assertEquals(1, store.list().size)
            val loaded = store.load(id)
            assertNotNull(loaded)
            assertEquals(1, loaded!!.layers.size)
            assertEquals(80.0, physicsBody(loaded, loaded.layer(1)!!, 0, 29)!!.width, 1e-6)
        } finally {
            dir.deleteRecursively()
        }
    }
}
