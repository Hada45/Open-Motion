package app.absentmotion.compat

import app.absentmotion.effects.EffectCatalog
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.keyframes
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class ThreeDMigrationTest {
    private val pack = File("../shared/assets/effects")
    private val catalog = EffectCatalog.parse { File(pack, it).inputStream() }
    private val rules = JSONObject(File(pack, "foreign.json").readText())
    private val migration = EffectMigration.parse(rules.toString(), catalog)

    private fun result(effect: String, size: String = "110,82.5"): EffectMigration.Result = migration.migrate(
        Scene.parse("""<scene title="c" width="1080" height="1080" fps="30" totalTime="1000"><shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect">
            $effect<property name="size" type="vec2" value="$size" /></shape></scene>"""),
    )

    private fun migrate(effect: String, size: String = "110,82.5"): XmlNode =
        result(effect, size).scene.node.children.single { it.name == "shape" }.children.single { it.name == "effect" }

    private fun XmlNode.floats(name: String): List<Float> = children.single { it["name"] == name }["value"]!!.split(',').map { it.trim().toFloat() }

    private fun XmlNode.has(name: String) = children.any { it["name"] == name }

    private fun alight(id: String, vararg props: Pair<String, String>) =
        """<effect id="com.alightcreative.effects.$id">${props.joinToString("") { (k, v) -> """<property name="$k" type="float" value="$v" />""" }}</effect>"""

    private val targets = mapOf(
        "box" to "box", "cube" to "box", "cube2" to "cube", "cylinder" to "cylinder", "ellipsoid" to "ellipsoid", "heart" to "heart", "heart2" to "heart",
        "hexprism" to "hexprism", "hollowbox" to "hollowbox", "octahedron" to "octahedron", "pyramid" to "pyramid", "extrude" to "rasterextrude",
        "starpoly" to "starpolyhedron", "starprism" to "starprism", "torus" to "torus", "plus" to "cross", "tunnel" to "tunnel", "flip" to "flip",
        "flip2" to "flip", "flip3" to "flip", "spherize" to "spherize", "spherize2" to "spherize", "360-reorient-sphere" to "reorient360",
        "vrplayer" to "viewer360", "vrcombined" to "viewer360",
    )

    @Test fun everyThreeDIdBecomesItsOwnEffectWithAlightsDefaultLook() {
        for ((id, key) in targets) {
            val own = catalog.definitions.single { it.key == key }
            val e = migrate(alight(id))
            assertEquals(id, own.id, e["id"])
            assertTrue(id, e.children.filter { it["name"] != null }.all { c -> own.params.any { it.id == c["name"] } })
        }
    }

    @Test fun defaultsStandUpFacingTheCameraWithAlightsCameraAndLight() {
        val box = migrate(alight("box"))
        assertEquals(listOf(0f, 0f, 0f), listOf("rotX", "rotY", "rotZ").map { box.floats(it)[0] })
        assertEquals(listOf(0f, 100f), box.floats("position"))
        assertEquals(1f, box.floats("alight")[0], 1e-6f)
        assertEquals(600f, box.floats("alZ")[0], 1e-6f)
        assertEquals(1f, box.floats("shading")[0], 1e-6f)
        assertEquals(45f, box.floats("light")[0], 1e-6f)
        assertEquals(0f, box.floats("smoothing")[0], 1e-6f)
        assertEquals(3f, box.floats("height")[0], 1e-6f)
    }

    @Test fun rotationAndPlacementUseAlightsUnits() {
        val e = migrate(alight("box", "width" to "2", "height" to "1", "depth" to "0.5", "scale" to "1.5"))
        assertEquals(2f, e.floats("width")[0], 1e-5f)
        assertEquals(1f, e.floats("height")[0], 1e-5f)
        assertEquals(0.5f, e.floats("depth")[0], 1e-5f)
        assertEquals(1.5f, e.floats("scale")[0], 1e-6f)
        val turned = migrate("""<effect id="com.alightcreative.effects.torus"><property name="rotate" type="vec3" value="10.000000,20.000000,30.000000" />
            <property name="position" type="vec3" value="40.000000,150.000000,600.000000" /></effect>""")
        listOf("rotX", "rotY", "rotZ").zip(listOf(-10.628f, 19.683f, -26.384f)).forEach { (name, want) -> assertEquals(name, want, turned.floats(name)[0], 0.01f) }
        assertEquals(listOf(40f, 150f), turned.floats("position"))
        assertEquals(600f, turned.floats("alZ")[0], 1e-3f)
        assertEquals(listOf(0f, 100f), migrate("""<effect id="com.alightcreative.effects.torus"><property name="position" type="vec3" value="0.000000,100.000000,550.000000" /></effect>""").floats("position"))
        val tall = migrate("""<effect id="com.alightcreative.effects.torus"><property name="position" type="vec3" value="40.000000,150.000000,600.000000" /></effect>""", "220,330")
        assertEquals(40f, tall.floats("position")[0], 1e-3f)
    }

    @Test fun lightingKeepsIntensityAndShineAndReportsWhatItCannotKeep() {
        val ok = result("""<effect id="com.alightcreative.effects.cylinder"><property name="shadingType" type="int" value="1" /><property name="lightIntensity" type="float" value="0.5" />
            <property name="shine" type="float" value="0.4" /><property name="spec" type="float" value="30.000000" /><property name="ambient" type="float" value="0.100000" />
            <property name="lightColor" type="color" value="#ffffffff" /><property name="lightDir" type="vec2" value="75.000000,-75.000000" /><property name="lightDepth" type="float" value="100.000000" />
            <property name="mirror" type="bool" value="false" /><property name="texRepeatX" type="float" value="1.000000" /><property name="MAX_ITER" type="float" value="60.000000" /></effect>""")
        val cylinder = ok.scene.node.children.single { it.name == "shape" }.children.single { it.name == "effect" }
        assertEquals(0.5f, cylinder.floats("shading")[0], 1e-6f)
        assertEquals(0.4f, cylinder.floats("shine")[0], 1e-6f)
        assertTrue(ok.dropped.toString(), ok.dropped.isEmpty())
        val changed = result("""<effect id="com.alightcreative.effects.cylinder"><property name="lightColor" type="color" value="#FF3366CC" /><property name="texRepeatX" type="float" value="5.75" /></effect>""")
        assertTrue(changed.dropped.toString(), changed.dropped.isEmpty())
        val tinted = changed.scene.node.children.single { it.name == "shape" }.children.single { it.name == "effect" }
        assertEquals("#FF3366CC", tinted.children.single { it["name"] == "lightColor" }["value"])
        assertEquals(5.75f, tinted.floats("texRepeatX")[0], 1e-6f)
    }

    @Test fun hollowBoxesKeepTheirSides() {
        val box = migrate(alight("hollowbox", "frontMode" to "3", "frontAmount" to "0.8", "leftOutset" to "0.7", "outset" to "0.3", "texTwirl" to "90"))
        assertEquals(listOf(3f, 0f, 0f), listOf("frontSide", "topSide", "bottomSide").map { box.floats(it)[0] })
        assertEquals(0.8f, box.floats("frontAmount")[0], 1e-6f)
        assertEquals(1f, box.floats("leftOutset")[0], 1e-5f)
        assertEquals(0.3f, box.floats("outset")[0], 1e-6f)
        assertEquals(90f, box.floats("texTwirl")[0], 1e-6f)
        val block = migrate(alight("extrude", "widthRatio" to "0.5", "fadeBlend" to "1"))
        assertEquals(listOf(0.5f, 0f, 1f), listOf("widthRatio", "interiorMix", "fade").map { block.floats(it)[0] })
    }

    @Test fun aNewHollowBoxLooksLikeAlightsAndOldOnesStay() {
        val own = catalog.definitions.single { it.key == "hollowbox" }
        val import = migrate(alight("hollowbox"))
        val classic = setOf("perspective", "light", "lightHeight")
        for (p in own.params) if (p.id !in classic) import.children.firstOrNull { it["name"] == p.id }?.let {
            if (p.type == "float" || p.type == "vec2") p.default.split(',').zip(it["value"]!!.split(',')).forEach { (a, b) -> assertEquals(p.id, a.trim().toFloat(), b.trim().toFloat(), 0.0051f) }
        }
        val before = own.params.associate { it.id to it.missingDefault.split(',').map { v -> v.trim().toFloatOrNull() } }
        assertEquals(listOf(-28f, -35f, 0.7f, 1f, 0f), listOf("rotX", "rotY", "width", "topSide", "alight").map { before[it]!!.single() })
        val open = own.presets.single()
        for (p in own.params) if (p.missingDefault != p.default) assertEquals(p.id, p.missingDefault, open.values[p.id] ?: p.default.takeIf { p.id != "texFit" } ?: p.missingDefault)
    }

    @Test fun cubesSavedBeforeHeightAndDepthKeepTheirSidesAndNewImportsKeepTheirs() {
        fun Scene.cube() = node.children.single { it.name == "shape" }.children.single { it.name == "effect" }
        val fresh = result(alight("cube2", "width" to "2")).scene
        assertEquals(listOf(2f, 1f, 1f), listOf("edge", "alHeight", "alDepth").map { fresh.cube().floats(it)[0] })
        val reopened = migration.migrate(fresh).scene.cube()
        assertEquals(listOf(2f, 1f, 1f), listOf("edge", "alHeight", "alDepth").map { reopened.floats(it)[0] })
        val saved = """<effect id="absent.cube"><property name="alight" type="float" value="1" /><property name="edge" type="float"><kf t="0" v="2" /><kf t="1" v="3" /></property></effect>"""
        val cube = result(saved).scene.cube()
        assertEquals(listOf("2", "3"), cube.children.single { it["name"] == "alHeight" }.keyframes.map { it.v })
        assertEquals(listOf("2", "3"), cube.children.single { it["name"] == "alDepth" }.keyframes.map { it.v })
        val classic = migrate("""<effect id="absent.cube"><property name="edge" type="float" value="2" /></effect>""")
        assertFalse(classic.has("alHeight"))
    }

    @Test fun boxFamilySizesFollowTheObservedDefaultsAndStaySharpUntilSmoothed() {
        val cylinder = migrate(alight("cylinder", "radius" to "1", "height" to "3", "smooth" to "0.4"))
        assertEquals(1f, cylinder.floats("radius")[0], 1e-5f)
        assertEquals(3f, cylinder.floats("height")[0], 1e-5f)
        assertEquals(0.4f, cylinder.floats("smoothing")[0], 1e-6f)
        assertEquals(1f, migrate(alight("cube2")).floats("edge")[0], 1e-6f)
        assertEquals(2f, migrate(alight("cube2", "width" to "2")).floats("edge")[0], 1e-5f)
        assertEquals(1.5f, migrate(alight("spherize2", "radius" to "1.5")).floats("radius")[0], 1e-5f)
        val torus = migrate(alight("torus", "radius" to "2", "thickness" to "1"))
        assertEquals(2f, torus.floats("radius")[0], 1e-5f)
        assertEquals(1f, torus.floats("thickness")[0], 1e-5f)
        val star = migrate(alight("starprism", "pointCount" to "7"))
        assertEquals(7f, star.floats("points")[0], 1e-6f)
        val ratios = migrate(alight("ellipsoid", "squeeze" to "0.8", "flatten" to "0.5"))
        assertEquals(0.8f, ratios.floats("squeezeRatio")[0], 1e-6f)
        assertEquals(0.5f, ratios.floats("flattenRatio")[0], 1e-6f)
        val cross = migrate(alight("plus", "size" to "2", "ratio" to "0.25"))
        assertEquals(2f, cross.floats("reach")[0], 1e-5f)
        assertEquals(0.25f, cross.floats("thickness")[0], 1e-5f)
    }

    @Test fun firstFlipOnTheFrameIgnoresTheScaleOfTheLayer() {
        fun scale(applied: String, scale: String) = migration.migrate(Scene.parse("""<scene width="1080" height="1080" fps="30" totalTime="1000"><shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect">
            <transform>$scale</transform><effect id="com.alightcreative.effects.flip"$applied><property name="angle" type="float" value="-5" /></effect>
            <property name="size" type="vec2" value="100,200" /></shape></scene>""")).scene.node.children.single { it.name == "shape" }.children.single { it.name == "effect" }.floats("scale")[0]
        val half = """<scale value="0.5,0.5" />"""
        assertEquals(2f, scale(""" locallyApplied="false"""", half), 1e-6f)
        for (other in listOf("", """<scale value="0.5,0.8" />""", """<scale><kf t="0" v="0,0" /><kf t="1" v="1,1" /></scale>""")) assertEquals(1f, scale(""" locallyApplied="false"""", other), 0f)
        for (applied in listOf("", """ locallyApplied="true"""")) assertEquals(1f, scale(applied, half), 0f)
    }

    @Test fun flipTurnsAroundItsAxisTheOtherWayRound() {
        val flip = migrate(alight("flip", "angle" to "40", "axis" to "30"))
        assertEquals(-40f, flip.floats("rotY")[0], 1e-6f)
        assertEquals(30f, flip.floats("axis")[0], 1e-6f)
        assertEquals(0f, flip.floats("back")[0], 1e-6f)
        assertEquals(1f, migrate(alight("flip", "zdist" to "0.5")).floats("alZ")[0], 1e-6f)
        assertEquals(0f, migrate(alight("deepglow", "strength" to "0.2")).floats("style")[0], 1e-6f)
        val solid = migrate("""<effect id="com.alightcreative.effects.flip3"><property name="solid" type="bool" value="true" /><property name="solidColor" type="color" value="#ffdd4455" />
            <property name="enableLight" type="bool" value="false" /></effect>""")
        assertEquals(0f, solid.floats("back")[0], 1e-6f)
        assertEquals(0f, solid.floats("shading")[0], 1e-6f)
        assertTrue(solid.children.none { it["name"] == "backColor" })
    }

    @Test fun panoramaEffectsTurnTheSphereByAlightsRotation() {
        val r = migrate("""<effect id="com.alightcreative.effects.360-reorient-sphere"><property name="rotate" type="vec3" value="10.000000,20.000000,30.000000" /></effect>""")
        assertEquals(listOf(30f, -20f, -10f), listOf("yaw", "pitch", "roll").map { r.floats(it)[0] })
        val v = migrate("""<effect id="com.alightcreative.effects.vrplayer"><property name="rotate" type="vec3" value="-10.000000,0.000000,5.000000" /></effect>""")
        assertEquals(listOf(90f, -10f, -5f), listOf("yaw", "pitch", "roll").map { v.floats(it)[0] })
    }

    @Test fun animatedSphereTurnsTheSameWayAsAlight() {
        val r = migrate("""<effect id="com.alightcreative.effects.360-reorient-sphere"><property name="rotate" type="vec3"><kf t="0" v="0,0,0" /><kf t="1" v="0,40,170" /></property></effect>""")
        fun keys(name: String) = r.children.single { it["name"] == name }.keyframes.map { it.v.toFloat() }
        assertEquals(listOf(0f, 170f), keys("yaw").let { listOf(it.first(), it.last()) })
        assertEquals(listOf(0f, -40f), keys("pitch").let { listOf(it.first(), it.last()) })
    }

    @Test fun aTurningCubeNeverFlipsBetweenKeyframes() {
        val e = migrate("""<effect id="com.alightcreative.effects.cube2"><property name="rotate" type="vec3"><kf t="0" v="0,0,0" /><kf t="1" v="180,270,90" /></property></effect>""")
        val keys = listOf("rotX", "rotY", "rotZ").map { name -> e.children.single { it["name"] == name }.keyframes.map { it.v.toFloat() } }
        for (k in 1 until keys[0].size) assertTrue("key $k: ${keys.map { it[k - 1] to it[k] }}", keys.all { abs(it[k] - it[k - 1]) < 90f })
    }

    @Test fun tunnelKeepsPhaseFogDepthAndTwirl() {
        val r = result("""<effect id="com.alightcreative.effects.tunnel"><property name="phase" type="float" value="2.7" /><property name="twirl" type="float" value="2" />
            <property name="fog" type="float" value="2" /><property name="wrap" type="float" value="4" /><property name="depth" type="float" value="0.5" /></effect>""")
        val t = r.scene.node.children.single { it.name == "shape" }.children.single { it.name == "effect" }
        assertEquals(listOf(2.7f, 2f, 4f, 0f, 1f, 1f, 0.5f), listOf("phase", "fog", "repeat", "speed", "style", "wrapStyle", "depth").map { t.floats(it)[0] })
        assertEquals(0.952f, t.floats("twist")[0], 1e-5f)
        assertTrue(r.dropped.toString(), r.dropped.none { it.endsWith("twirl") || it.endsWith("depth") })
    }

    @Test fun migratedEffectsStayMigrated() {
        val first = result(alight("octahedron", "size" to "3")).scene
        assertFalse(migration.migrate(first).changed)
    }
}
