package app.absentmotion.compat

import app.absentmotion.effects.EffectCatalog
import app.absentmotion.effects.EffectDefinition
import app.absentmotion.effects.EffectParam
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.keyframes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AlightCounterpartsTest {
    private val pack = File("../shared/assets/effects")
    private val catalog = EffectCatalog.parse { File(pack, it).inputStream() }
    private val migration = EffectMigration.parse(File(pack, "foreign.json").readText(), catalog)

    private fun effects(node: XmlNode): List<XmlNode> = (if (node.name == "effect") listOf(node) else emptyList()) + node.children.flatMap(::effects)

    private fun convertWith(migration: EffectMigration, id: String, props: String, half: String = "540.000000,540.000000"): XmlNode {
        val xml = """<scene width="1080" height="1350" fps="30" totalTime="2000">
            <shape id="1" startTime="0" endTime="1999" fillType="color" s=".rect">
              <effect id="$id" locallyApplied="false">$props</effect>
              <property name="size" type="vec2" value="$half" />
            </shape></scene>"""
        return effects(migration.migrate(Scene.parse(xml)).scene.node).single()
    }

    private fun convert(id: String, props: String, half: String = "540.000000,540.000000"): XmlNode = convertWith(migration, id, props, half)

    private fun f(name: String, value: Float) = """<property name="$name" type="float" value="$value" />"""

    private fun XmlNode.value(name: String) = children.single { it.name == "property" && it["name"] == name }["value"]!!

    private fun XmlNode.number(name: String) = value(name).toFloat()

    @Test fun halftoneDotsBecomeTheTwoColorStyleWithOneCellPerAmountAcrossTheScreen() {
        val e = convert("com.alightcreative.effects.halftonedots", f("amount", 60f) + f("angle", 45f) +
            """<property name="color1" type="color" value="#ff103152" /><property name="color2" type="color" value="#fffcecda" />""")
        assertEquals("absent.halftone", e["id"])
        assertEquals(18f, e.number("cell"), 1e-3f)
        assertEquals(45f, e.number("angle"), 1e-3f)
        assertEquals(2f, e.number("style"), 0f)
        assertEquals("#ff103152", e.value("ink"))
        assertEquals("#fffcecda", e.value("paper"))
        assertEquals(54f, convert("com.alightcreative.effects.halftonedots", f("amount", 20f)).number("cell"), 1e-3f)
    }

    @Test fun presetPackEffectsBecomeOurOwnInsteadOfStayingFaded() {
        val glow = convert("com.alightcreative.effects.deepglow2", f("strength", 0.15f) + f("oalpha", 0.75f) + f("lowThreshold", 0.1f) + f("hue", 360f) +
            """<property name="satvib" type="vec2" value="0.000000,1.000000" />""")
        assertEquals("absent.deepglow", glow["id"])
        assertEquals(30f, glow.number("blur"), 1e-2f)
        assertEquals(1f, glow.number("intensity"), 1e-3f)
        assertEquals(0f, glow.number("vibrance"), 1e-3f)
        val moved = convert("com.alightcreative.effects.transform2", f("posz", 2f) + f("posx", 120f) + f("posy", -40f) + f("angle", 30f))
        assertEquals("absent.rastertransform", moved["id"])
        assertEquals(0.5f, moved.number("scale"), 1e-4f)
        assertEquals(30f, moved.number("angle"), 1e-4f)
        assertEquals(listOf(120f, -40f), moved.value("offset").split(',').map { it.trim().toFloat() })
        val shadow = convert("com.alightcreative.effects.dropshadow", f("strength", 0.3f) + f("alpha", 0.75f) +
            """<property name="position" type="vec2" value="10.000000,20.000000" /><property name="colorshadow" type="color" value="#ba000000" />""")
        assertEquals("absent.dropshadow", shadow["id"])
        assertEquals(12f, shadow.number("blur"), 1e-3f)
        assertEquals(10f, shadow.number("x"), 1e-3f)
        assertEquals(20f, shadow.number("y"), 1e-3f)
        val bevel = convert("com.alightcreative.internal.smoothbevelnew", f("radius", 10f) +
            """<property name="intensity" type="vec2" value="0.500000,1.000000" /><property name="elevation" type="vec2" value="0.000000,2.200000" />""")
        assertEquals("absent.smoothbevel", bevel["id"])
        assertEquals(0.5f, bevel.number("intensity_d"), 1e-4f)
        assertEquals(2.2f, bevel.number("elevation_s"), 1e-4f)
        assertEquals("absent.rasterextrude", convert("com.alightcreative.effects.extrudepoint", f("depth", 0.5f) + f("scale", 1f))["id"])
    }

    @Test fun halftoneKeepsItsOldLookUnlessTheStyleIsChosen() {
        val style = catalog.find("absent.halftone")!!.params.single { it.id == "style" }
        assertEquals(0f, style.default.toFloat(), 0f)
        assertEquals(style.default, style.missingDefault)
    }

    @Test fun zoomBlurStrengthIsAlightsOwn() {
        assertEquals(0.15f, convert("com.alightcreative.effects.zoomblur", f("strength", 0.15f)).number("zoom"), 2e-3f)
        assertEquals(0.35f, convert("com.alightcreative.effects.zoomblur", f("strength", 0.35f)).number("zoom"), 2e-3f)
    }

    @Test fun rgbSplitAndSpinBlurKeepTheirFittedValues() {
        val rgb = convert("com.alightcreative.effects.rgbsep", f("strength", 2f) + f("angle", 0f) +
            """<property name="centerChannel" type="int" value="1" /><property name="mode" type="int" value="0" />""")
        assertEquals(2f, rgb.number("strength"), 1e-4f)
        assertEquals(1f, rgb.number("center"), 1e-4f)
        assertEquals(90f, convert("com.alightcreative.effects.spinblur", f("angle", 90f) + f("cx", 0.5f) + f("cy", 0.5f)).number("sweep"), 1e-4f)
    }

    @Test fun transformAndGradientOverlayMoveInFiveHundredthsOfTheLayer() {
        for (id in listOf("com.alightcreative.effects.transform", "com.alightcreative.gradientoverlay2")) {
            val moved = convert(id, """<property name="offset" type="vec2" value="100.0,-50.0" />""", "250.0,500.0").value("offset").split(',').map { it.trim().toFloat() }
            assertEquals(id, listOf(100f, -100f), moved)
        }
    }

    @Test fun hexTileSizeBecomesTheHexagonTilingScale() {
        val e = convert("com.alightcreative.effects.hextile", """<property name="position" type="vec2" value="0.0,0.0" />""" + f("size", 30f) + f("angle", 20f))
        assertEquals("absent.hexagontiling", e["id"])
        assertEquals(0.6f, e.number("scale"), 1e-3f)
        assertEquals(20f, e.number("angle"), 1e-3f)
    }

    @Test fun mirrorBecomesAFlipWithItsAlpha() {
        val e = convert("com.alightcreative.effects.mirror", """<property name="type" type="int" value="0" />""" + f("alpha", 0.75f))
        assertEquals("absent.mirror", e["id"])
        assertEquals(90f, e.number("angle"), 1e-3f)
        assertEquals(0.75f, e.number("alpha"), 1e-3f)
        assertEquals(1f, e.number("style"), 0f)
        assertEquals(0f, convert("com.alightcreative.effects.mirror", """<property name="type" type="int" value="1" />""").number("angle"), 1e-3f)
    }

    @Test fun iridescenceFrequencyBecomesTheInverseScaleAndKeepsTheSoftLook() {
        for (id in listOf("com.alightcreative.effects.irridescence", "com.alightcreative.effects.irridescence2")) {
            val e = convert(id, f("FREQ", 2f) + f("AMP", 0.125f))
            assertEquals("absent.iridescence", e["id"])
            assertEquals(0.5f, e.number("scale"), 1e-3f)
            assertEquals(1f, e.number("alpha"), 1e-3f)
            assertEquals(0.3f, e.number("saturation"), 1e-3f)
        }
    }

    @Test fun matteChokeUsesTheSquareErosionMethod() {
        for (id in listOf("com.alightcreative.effects.mattechoke", "com.alightcreative.mattechoke")) {
            val e = convert(id, f("choke", 53.75f) + f("feather", 0.25f) + """<property name="invert" type="bool" value="true" />""")
            assertEquals("absent.mattechoker", e["id"])
            assertEquals(48.375f, e.number("blur"), 1e-2f)
            assertEquals(1f, e.number("method"), 1e-3f)
            assertEquals(0.045f, e.number("softness"), 1e-3f)
            assertEquals(0.97f, e.number("amount"), 1e-3f)
            assertEquals("true", e.value("invert"))
        }
    }

    @Test fun bumpMapImportsAllTextureAndLightingSettings() {
        val common = """
            <property name="imgNo" type="int" value="6" />
            <property name="texNo" type="int" value="3" />
            <property name="texColor" type="color" value="#ff88aacc" />
            <property name="mirror" type="bool" value="true" />
            <property name="texScale" type="float"><kf t="0" v="0" /><kf t="1" v="2.5" /></property>
            <property name="texAngle" type="float" value="-43" />
            <property name="texCrop" type="float" value="1.45" />
            <property name="shadingType" type="int" value="0" />
            <property name="lightIntensity" type="float" value="1.5" />
            <property name="shine" type="float" value="0.85" />
            <property name="spec" type="float" value="37" />
            <property name="ambient" type="float" value="0.7" />
            <property name="lightColor" type="color" value="#ff3366cc" />
            <property name="shineColor" type="color" value="#ffddeeff" />
            <property name="lightDir" type="vec2" value="-55,145" />
            <property name="lightDepth" type="float" value="232" />
            <property name="height" type="float" value="0.325" />
            <property name="smoothing" type="float" value="1.4" />
        """
        for (id in listOf("com.alightcreative.effects.bumpmap", "com.alightcreative.effects.bumpmap2")) {
            val legacy = id.endsWith(".bumpmap")
            val stretch = if (legacy) f("texStretch", 0.25f) else """<property name="texStretch" type="vec2" value="1.25,0.75" />"""
            val xml = """<scene width="1080" height="1080"><shape id="1" s=".rect"><effect id="$id">$common$stretch</effect></shape></scene>"""
            val result = migration.migrate(Scene.parse(xml))
            assertTrue(result.dropped.toString(), result.dropped.isEmpty())
            val e = effects(result.scene.node).single()
            assertEquals("absent.bumpmap2", e["id"])
            val definition = catalog.find("absent.bumpmap2")!!
            assertEquals(definition.params.map { it.id to it.type }, e.children.map { it["name"] to it["type"] })
            assertEquals(listOf(5f, 2f, -43f, 1.45f, 0f, 1.5f, 0.85f, 37f, 0.7f, 232f, 0.325f, 1.4f),
                listOf("texture", "coloring", "textureAngle", "textureCrop", "shadingType", "lightIntensity", "shine", "spec", "ambient", "lightDepth", "height", "smoothing").map { e.number(it) })
            assertEquals(listOf(1.25f, if (legacy) 1f else 0.75f), e.value("textureStretch").split(',').map(String::toFloat))
            assertEquals(listOf(-55f, 145f), e.value("lightDirection").split(',').map(String::toFloat))
            assertEquals(listOf("#ff88aacc", "true", "#ff3366cc", "#ffddeeff"),
                listOf("textureColor", "mirror", "lightColor", "shineColor").map { e.value(it) })
            assertEquals(listOf(0f to 0f, 1f to 2.5f), e.children.single { it["name"] == "textureScale" }.keyframes.map { it.t to it.v.toFloat() })
        }
    }

    @Test fun bumpMapTextureAndColoringIndicesImportTheirSupportedModes() {
        val id = "com.alightcreative.effects.bumpmap2"
        val inputTextures = listOf(-1, 0, 1, 2, 3, 4, 5, 6, 7, 8, 143)
        assertEquals(listOf(0f, 7f, 0f, 1f, 2f, 3f, 4f, 5f, 6f, 0f, 0f),
            inputTextures.map { convert(id, f("imgNo", it.toFloat())).number("texture") })
        assertEquals(listOf(0f, 1f, 2f, 2f), (0..3).map { convert(id, f("texNo", it.toFloat())).number("coloring") })
        val animated = convert(id, """<property name="imgNo" type="int"><kf t="0" v="7" /><kf t="1" v="99" /></property>""")
        assertEquals(listOf(6f, 0f), animated.children.single { it["name"] == "texture" }.keyframes.map { it.v.toFloat() })
        val saved = convert("absent.bumpmap", f("height", 6f))
        assertEquals("absent.bumpmap", saved["id"])
        assertEquals(6f, saved.number("height"), 0f)
    }

    @Test fun tilesCropInAlightShrinksThePictureInsideEachTile() {
        for ((input, expected) in listOf(0f to 0.005f, 0.25f to 0.25f, 0.5f to 0.5f, 1f to 1f)) {
            val e = convert("com.alightcreative.effects.tile", f("scale", input))
            assertEquals("absent.tiles", e["id"])
            assertEquals(2f, e.number("sizing"), 1e-6f)
            assertEquals(expected, e.number("zoom"), 1e-6f)
        }
    }

    @Test fun contourGradientDefaultsToFullFill() {
        val plain = convert("com.alightcreative.contourgrad", "")
        assertEquals("absent.contourgradient", plain["id"])
        assertEquals(1f, plain.number("fill"), 1e-6f)
        assertEquals(0.25f, convert("com.alightcreative.contourgrad", f("fill", 0.25f)).number("fill"), 1e-6f)
    }

    @Test fun presetPackNoiseFadeVhsDistortAndLensBlurImportToBuiltInsWhenNotInstalled() {
        val fade = convert("com.alightcreative.effects.noisefade", f("PROGRESS", 0.35f) + f("scale", 1.5f) +
            """<property name="stretch" type="vec2" value="2.000000,0.500000" /><property name="position" type="vec2" value="12.000000,-8.000000" />""")
        assertEquals("absent.blockdissolve", fade["id"])
        assertEquals(0.35f, fade.number("strength"), 1e-4f)
        assertEquals(30f, fade.number("blockSize"), 1e-3f)
        assertEquals(0.1f, fade.number("fade"), 1e-4f)
        assertEquals("2.000000,0.500000", fade.value("stretch"))
        assertEquals("12.000000,-8.000000", fade.value("offset"))

        val vhs = convert("com.alightcreative.effects.vhsdistort", f("progressa", 4f) + f("AMOUNT", 25f) + f("alpha", 1f))
        assertEquals("absent.vhs", vhs["id"])
        assertEquals(4f, vhs.number("seed"), 1e-4f)
        assertEquals(10f, vhs.number("chroma"), 1e-3f)

        val blur = convert("com.alightcreative.effects.lensblurobs", f("progressa", 0.5f) + f("ITERATIONS", 100f) + f("RADIUS", 1f))
        assertEquals("absent.gaussianblur", blur["id"])
        assertEquals(0.2f, blur.number("strength"), 1e-4f)
    }

    @Test fun presetPackNoiseFadeVhsDistortAndLensBlurPreferTojiMotionWhenInstalled() {
        fun packEffect(key: String, name: String, version: Long, params: List<EffectParam>) = EffectDefinition(
            id = "user.$key", key = key, name = name, category = "other", description = "", params = params,
            sksl = "uniform shader image; half4 main(float2 coord) { return image.eval(coord); }",
            addedVersion = version, addedPack = "toji-motion",
        )
        val installed = listOf(
            packEffect("toji-motion.fade-noise", "Fade Noise", 2L, listOf(
                EffectParam("PROGRESS", "Steps", "float", "0.500000", 0f, 1f),
                EffectParam("scale", "Scale", "float", "1.000000", 0.1f, 50f),
                EffectParam("angle", "Rotate", "angle", "0.000000", -3600f, 3600f),
                EffectParam("position", "Offset", "point", "0.000000,0.000000"),
                EffectParam("stretch", "Stretch", "point", "1.000000,1.000000", 0.01f, 10f),
                EffectParam("alpha", "Alpha", "float", "1.000000", 0f, 1f),
                EffectParam("hardness", "Hard/Brightness", "float", "1.000000", 1f, 3f),
                EffectParam("blendMode_ix", "Blend Mode", "choice", "1.000000", 0f, 3f, 1f, options = listOf("NORMAL", "LAYER", "MULTIPLY", "SCREEN")),
            )),
            packEffect("toji-motion.glitch-vhs", "Glitch VHS", 2L, listOf(
                EffectParam("progressa", "Evolution", "float", "1.000000", 0f, 100f),
                EffectParam("AMOUNT", "Strength", "float", "10.000000", 5f, 50f),
                EffectParam("alpha", "Alpha", "float", "1.000000", 0f, 1f),
            )),
            packEffect("toji-motion.bcc-lensblur", "BCC Lensblur", 1L, listOf(
                EffectParam("ITERATIONS", "Iterations", "float", "100.000000", 10f, 200f),
                EffectParam("progressa", "Strength", "float", "0.000000", 0f, 5f),
                EffectParam("RADIUS", "Radius", "float", "1.000000", 1f, 30f),
                EffectParam("bright", "Brightness", "float", "1.000000", 1f, 3f),
                EffectParam("alpha", "Alpha", "float", "1.000000", 0f, 1f),
                EffectParam("blendMode", "Blend Mode", "choice", "0.000000", 0f, 2f, 1f, options = listOf("NORMAL", "MULTIPLY", "SCREEN")),
            )),
        )
        val withPack = EffectMigration.parse(File(pack, "foreign.json").readText(), catalog.copy(definitions = catalog.definitions + installed))

        val fade = convertWith(withPack, "com.alightcreative.effects.noisefade", f("PROGRESS", 0.35f) + f("scale", 2.5f) +
            """<property name="blendMode" type="int" value="2" />""")
        assertEquals("user.toji-motion.fade-noise", fade["id"])
        assertEquals("toji-motion", fade["pack"])
        assertEquals("2", fade["version"])
        assertEquals(0.35f, fade.number("PROGRESS"), 1e-4f)
        assertEquals(2.5f, fade.number("scale"), 1e-4f)
        assertEquals(3f, fade.number("blendMode_ix"), 0f)

        val vhs = convertWith(withPack, "com.alightcreative.effects.vhsdistort", f("progressa", 4f) + f("AMOUNT", 25f) + f("alpha", 0.8f))
        assertEquals("user.toji-motion.glitch-vhs", vhs["id"])
        assertEquals("toji-motion", vhs["pack"])
        assertEquals(4f, vhs.number("progressa"), 1e-4f)
        assertEquals(25f, vhs.number("AMOUNT"), 1e-4f)
        assertEquals(0.8f, vhs.number("alpha"), 1e-4f)

        val blur = convertWith(withPack, "com.alightcreative.effects.lensblurobs", f("progressa", 0.5f) + f("ITERATIONS", 150f) + f("RADIUS", 3f) +
            """<property name="blendMode" type="int" value="1" />""")
        assertEquals("user.toji-motion.bcc-lensblur", blur["id"])
        assertEquals("toji-motion", blur["pack"])
        assertEquals(0.5f, blur.number("progressa"), 1e-4f)
        assertEquals(150f, blur.number("ITERATIONS"), 1e-4f)
        assertEquals(3f, blur.number("RADIUS"), 1e-4f)
        assertEquals(1f, blur.number("blendMode"), 0f)
    }
}
