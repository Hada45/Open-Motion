package app.absentmotion.pc

import app.absentmotion.effects.readAddedEffects
import app.absentmotion.model.withKeyframes
import app.absentmotion.pc.engine.DesktopNative
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.Base64
import javax.imageio.ImageIO

class AddedEffectStagesTest {
    private fun json(sksl: String, extra: String = "", params: String = "[]") =
        """{"id":"stages","name":"Stages","author":"Test","category":"color","params":$params,"sksl":${JSONObject.quote(sksl)}$extra}"""

    private fun centre(effect: String, under: String = "", fill: String = "#ff000000") = pixel(render(effect, under, fill), 200, 200)

    private fun pixel(rgba: ByteArray, x: Int, y: Int) = IntArray(4) { rgba[(y * 400 + x) * 4 + it].toInt() and 255 }

    private fun render(effect: String, under: String = "", fill: String = "#ff000000", size: Int = 200, ms: Double = 0.0,
                       edit: (app.absentmotion.model.XmlNode) -> app.absentmotion.model.XmlNode = { it }): ByteArray {
        val work = Files.createTempDirectory("stages").toFile()
        val handle = DesktopNative.create()
        try {
            val definition = readAddedEffects("stages.json", effect.byteInputStream(), work).single().definition
            assertEquals("ok", DesktopNative.loadEffect(handle, definition.runtimeXml()).substringBefore('\n'))
            val layer = """<shape id="2" startTime="0" endTime="999" fillType="color" s=".rect"><transform><location value="200,200,0" /></transform>""" +
                """<fillColor value="$fill" /><property name="size" type="vec2" value="$size,$size" />${edit(definition.instance()).toXml().substringAfter("?>")}</shape>"""
            assertEquals(null, DesktopNative.setScene(handle, """<scene width="400" height="400" totalTime="999" fps="30" bgcolor="#00000000">$under$layer</scene>"""))
            return DesktopNative.still(handle, ms, 400, 400, true)!!
        } finally {
            DesktopNative.destroy(handle)
            work.deleteRecursively()
        }
    }

    private fun near(expected: Int, actual: Int) = assertTrue("expected about $expected, got $actual", kotlin.math.abs(expected - actual) <= 6)

    @Test fun anEffectWrittenWithTheOldSampleCallStillRuns() {
        val sksl = "uniform shader image;\nhalf4 main(float2 p) { half4 c = sample(image, p); return half4(c.a - c.rgb, c.a); }"
        assertEquals(listOf(255, 255, 255), centre(json(sksl)).take(3))
    }

    @Test fun anEndlessNameOrGapInAnOldSampleCallIsRefused() {
        val handle = DesktopNative.create()
        try {
            for (call in listOf("sample(" + "a".repeat(60_000), "sample" + " ".repeat(60_000) + "x")) {
                val answer = DesktopNative.loadEffect(handle, """<effect id="user.endless" sksl="uniform shader image; half4 main(float2 p) { $call }" />""")
                assertTrue(answer.take(200), answer.startsWith("shader error"))
            }
        } finally {
            DesktopNative.destroy(handle)
        }
    }

    @Test fun functionsThatDoubleTheirCallsWithoutEndAreRefused() {
        fun doubling(levels: Int) = "uniform shader image; float f0(float x) { return x; } " + (1 until levels).joinToString("") { "float f$it(float x) { return f${it - 1}(x) + f${it - 1}(x * 2.0); } " } +
            "half4 main(float2 p) { return image.eval(p + f${levels - 1}(p.x) * 0.0); }"
        val handle = DesktopNative.create()
        try {
            fun load(levels: Int) = DesktopNative.loadEffect(handle, """<effect id="user.doubling" sksl="${doubling(levels)}" />""")
            assertEquals("ok", load(14))
            assertTrue(load(40), load(40).startsWith("shader error"))
        } finally {
            DesktopNative.destroy(handle)
        }
    }

    @Test fun anEffectMayUseTheNamesTheGraphicsLibraryUsesItself() {
        fun effect(name: String, colour: String, extra: String = "") = json("uniform shader image;$extra\nhalf4 main(float2 p) { float3 $name = float3(p / 400.0, 0.5); " +
            "for (int i = 0; i < 2; i++) { float3 $name = float3(p.y / 400.0); if ($name.x > 2.0) return half4(1.0); } half4 $colour = image.eval(p); return half4(half3($name) * $colour.a, 1.0); }")
        val plain = render(effect("place", "tone"))
        assertTrue(plain.contentEquals(render(effect("pos", "inColor"))))
        assertTrue(plain.contentEquals(render(effect("pos", "destColor"))))
        val setting = """[{"id":"pos","label":"Position","type":"float","default":0.4,"min":0,"max":1}]"""
        near(102, centre(json("uniform shader image; uniform float pos; half4 main(float2 p) { return half4(half(pos), 0.0, 0.0, 1.0); }", params = setting))[0])
    }

    @Test fun aPassRendersIntoAHalfSizeBufferThatTheOutputReads() {
        val pass = "uniform shader image; uniform float4 screen; half4 main(float2 p) { return half4(half(screen.z / 1000.0), 0.0, 0.0, 1.0); }"
        val out = "uniform shader image; uniform shader small; half4 main(float2 p) { return small.eval(p); }"
        near(51, centre(json(out, ""","passes":[{"target":"small","downsample":2,"sksl":${JSONObject.quote(pass)}}]"""))[0])
    }

    @Test fun theRepeatSettingRunsTheEffectAgainOnItsOwnResult() {
        val out = "uniform shader image; half4 main(float2 p) { half4 c = image.eval(p); return half4(c.r + 0.2, c.g, c.b, 1.0); }"
        val times = """[{"id":"times","label":"Times","type":"float","default":3,"min":1,"max":10,"step":1}]"""
        near(153, centre(json(out, ""","repeat":"times"""", times))[0])
    }

    @Test fun aBlurPassAndASettingConditionAreReadFromTheSettings() {
        val out = "uniform shader image; uniform shader soft; half4 main(float2 p) { return half4(1.0, soft.eval(p).a, 0.0, 1.0); }"
        val params = """[{"id":"amount","label":"Amount","type":"float","default":0.1,"min":0,"max":1},{"id":"on","label":"On","type":"switch","default":false}]"""
        val blurred = render(json(out, ""","passes":[{"target":"soft","blur":"amount"}]""", params), size = 100)
        assertEquals(255, pixel(blurred, 200, 200)[0])
        near(255, pixel(blurred, 200, 200)[1])
        assertTrue((0 until 400).count { pixel(blurred, it, 200)[1] in 20..235 } >= 10)
        val skipped = centre(json(out, ""","when":{"param":"on","above":0.5}""" + ""","passes":[{"target":"soft","blur":"amount"}]""", params))
        assertEquals(0, skipped[0])
    }

    @Test fun anImageShippedInsideTheEffectIsSampledInItsOwnZeroToOneSpace() {
        val picture = BufferedImage(2, 1, BufferedImage.TYPE_INT_ARGB).apply { setRGB(0, 0, 0xffff0000.toInt()); setRGB(1, 0, 0xff0000ff.toInt()) }
        val png = Base64.getEncoder().encodeToString(ByteArrayOutputStream().also { ImageIO.write(picture, "png", it) }.toByteArray())
        val out = "uniform shader image; uniform shader spot; half4 main(float2 p) { return spot.eval(float2(0.75, 0.5)); }"
        val rgba = centre(json(out, ""","images":{"spot":"$png"}"""))
        assertEquals(listOf(0, 0, 255, 255), rgba.toList())
    }

    @Test fun anAddedEffectCanReadTheCompositionBelowItsLayer() {
        val green = """<shape id="1" startTime="0" endTime="999" fillType="color" s=".rect"><transform><location value="200,200,0" /></transform>""" +
            """<fillColor value="#ff00ff00" /><property name="size" type="vec2" value="400,400" /></shape>"""
        val out = "uniform shader image; uniform shader backdrop; half4 main(float2 p) { return backdrop.eval(p) * image.eval(p).a; }"
        assertEquals(listOf(0, 255, 0, 255), centre(json(out), green, "#ffff0000").toList())
    }

    @Test fun theConverterRunsAnAlightVertexShaderOnceAsASetupBeforeTheFragmentShader() {
        val python = runCatching { ProcessBuilder("python3", "--version").start().waitFor() == 0 }.getOrDefault(false)
        assumeTrue("python3 is needed to run tools/alight_fx/convert.py", python)
        val work = Files.createTempDirectory("vertex").toFile()
        try {
            val source = work.resolve("source").also { it.mkdirs() }
            source.resolve("setup.xml").writeText("""<?xml version="1.0" encoding="UTF-8"?>
<effect id="com.example.setup" name="Setup" category="color">
<params>
<texture id="inputImg" srcType="content" />
<orient id="orient" default="0, 0, 0, 1" invert="true" />
<xyz id="rotate" label="Rotation" type="rotate" default="0,0,90" />
</params>
<shader type="vertex"><![CDATA[
varying mat4 turn;
mat4 rotationZ(float a) { float s = sin(a); float c = cos(a); return mat4(c, -s, 0., 0., s, c, 0., 0., 0., 0., 1., 0., 0., 0., 0., 1.); }
void main() { vertShaderInit(); vec3 r = rotate * 0.0174533; turn = orient * rotationZ(r.z); }
]]></shader>
<shader type="fragment"><![CDATA[
varying mat4 turn;
void main() { vec4 v = vec4(1., 0., 0., 0.) * turn; vec4 c = texture2DCv(inputImg.texture, acScreenNorm); gl_FragColor = vec4(abs(v.x), abs(v.y), 0., 1.) * c.a; }
]]></shader>
</effect>
""")
            val out = work.resolve("out")
            val run = ProcessBuilder("python3", File("../tools/alight_fx/convert.py").absolutePath, source.path, out.path).redirectErrorStream(true).start()
            val log = run.inputStream.bufferedReader().readText()
            assertEquals(log, 0, run.waitFor())
            val rgba = centre(out.resolve("setup.json").readText(), fill = "#ffffffff")
            assertEquals(listOf(0, 255, 0, 255), rgba.toList())
        } finally {
            work.deleteRecursively()
        }
    }

    @Test fun aColourWheelFromTheConverterReachesTheShaderAsThreeNumbersAndFollowsItsKeyframes() {
        val python = runCatching { ProcessBuilder("python3", "--version").start().waitFor() == 0 }.getOrDefault(false)
        assumeTrue("python3 is needed to run tools/alight_fx/convert.py", python)
        val work = Files.createTempDirectory("wheel").toFile()
        try {
            val source = work.resolve("source").also { it.mkdirs() }
            source.resolve("wheel.xml").writeText("""<?xml version="1.0" encoding="UTF-8"?>
<effect id="com.example.wheel" name="Wheel" category="color">
<params>
<texture id="inputImg" srcType="content" />
<slider id="tone" label="Tone" bias="true" default="180,0.5,-0.5" />
</params>
<shader type="fragment"><![CDATA[
void main() { vec4 c = texture2DCv(inputImg.texture, acScreenNorm); gl_FragColor = vec4(tone.x / 360.0, tone.y, (tone.z + 1.0) * 0.5, 1.0) * c.a; }
]]></shader>
</effect>
""")
            val out = work.resolve("out")
            val run = ProcessBuilder("python3", File("../tools/alight_fx/convert.py").absolutePath, source.path, out.path).redirectErrorStream(true).start()
            val log = run.inputStream.bufferedReader().readText()
            assertEquals(log, 0, run.waitFor())
            val converted = JSONObject(out.resolve("wheel.json").readText())
            assertEquals(67, converted.getInt("minVersion"))
            assertEquals("wheel", converted.getJSONArray("params").getJSONObject(0).getString("type"))
            val effect = converted.toString()
            val plain = centre(effect, fill = "#ffffffff")
            near(128, plain[0]); near(128, plain[1]); near(64, plain[2])
            val keyed = pixel(render(effect, fill = "#ffffffff", ms = 499.5) { node ->
                node.copy(children = node.children.map { p ->
                    if (p["name"] != "tone") p else p.withKeyframes(listOf(app.absentmotion.model.Keyframe(0f, "0,0,-1"), app.absentmotion.model.Keyframe(1f, "360,1,1")))
                })
            }, 200, 200)
            near(128, keyed[0]); near(128, keyed[1]); near(128, keyed[2])
        } finally {
            work.deleteRecursively()
        }
    }
}
