package app.absentmotion.pc

import app.absentmotion.effects.EffectDefinition
import app.absentmotion.engine.NativeEngine
import app.absentmotion.engine.PreviewView
import app.absentmotion.engine.SpaceView
import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.jetbrains.skia.Bitmap
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class DeskTiltedStyleTest {
    private val root = File("..").canonicalFile
    private val shadow = """<shadow direction="outside"><color value="#ff000000"/><opacity value="0.8"/><size value="30"/><hardness value="0"/><offset value="60,40"/></shadow>"""

    private fun scene(body: String, eye: String) = Scene.parse("""<scene width="1920" height="1080" fps="30" totalTime="1000" bgcolor="#ffffffff" depthOrder="true">
<camera id="9" startTime="0" endTime="1000" type="perspective"><transform>$eye</transform><fov value="60"/></camera>$body</scene>""")

    private fun DesktopEngine.count(body: String, seen: (Int, Int, Int) -> Boolean, eye: String = """<location value="960,540,-1500"/>"""): Int {
        setScene(scene(body, eye))
        val image: BufferedImage = render(500, 960, 540)
        return (0 until 540).sumOf { y -> (0 until 960).count { x -> val c = image.getRGB(x, y); seen(c shr 16 and 255, c shr 8 and 255, c and 255) } }
    }

    private val orange = { r: Int, g: Int, b: Int -> r > 180 && g in 120..200 && b < 90 }
    private val red = { r: Int, g: Int, b: Int -> r > 150 && g < 90 && b < 90 }

    @Test fun aLayerWithAShadowStaysInATurnedGroup() = DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
        for (tilt in listOf(-70, -40, 40, 60, 70)) for (z in listOf(300, -700)) {
            fun group(style: String) = """<embedScene id="5" startTime="0" endTime="1000"><transform><location value="960,760,$z"/><scale value="1.6,2.4"/><tilt value="0,$tilt"/></transform>
<scene width="800" height="600" fps="30" totalTime="1000" bgcolor="#00000000"><shape id="6" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="400,120,0"/></transform>
<property name="size" type="vec2" value="150,60"/><fillColor value="#ffe0a030"/>$style</shape></scene></embedScene>"""
            val plain = engine.count(group(""), orange)
            val styled = engine.count(group(shadow), orange)
            assertTrue("tilt $tilt at $z: $plain without and $styled with a shadow", styled > plain * 0.85 - 40)
        }
    }

    @Test fun aGroupWithAShadowABorderOrAStrokeDoesNotFlickerInATurningGroup() = DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
        for ((name, style, depth) in listOf(Triple("a shadow inside", shadow, 0), Triple("a layer in front", "", -30))) for (tilt in listOf(69.25, 73.75, 76.0)) {
            fun group(own: String) = """<embedScene id="5" startTime="0" endTime="1000"><transform><location value="956,668,-55"/><scale value="1.5,1.5"/><rotation value="33"/><tilt value="$tilt,-17"/></transform>
<scene width="800" height="600" fps="30" totalTime="1000" bgcolor="#00000000"><embedScene id="6" startTime="0" endTime="1000"><transform><location value="516,290,0"/><rotation value="9"/></transform>
<scene width="300" height="200" fps="30" totalTime="1000" bgcolor="#00000000"><shape id="7" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="150,100,0"/></transform>
<property name="size" type="vec2" value="140,90"/><fillColor value="#ffe0a030"/></shape><shape id="8" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="200,120,$depth"/></transform>
<property name="size" type="vec2" value="60,50"/><fillColor value="#ff4060e0"/>$style</shape></scene>$own</embedScene></scene></embedScene>"""
            val plain = engine.count(group(""), orange)
            for ((own, look) in listOf("shadow" to shadow, "border" to """<border enabled="true" direction="outside"><color value="#ff102040"/><size value="6"/></border>""", "stroke" to """<path-stroke direction="centered"><color value="#ff102040"/><size value="6"/></path-stroke>""")) {
                val styled = engine.count(group(look), orange)
                assertTrue("$name at $tilt: $plain without and $styled with a $own", plain > 500 && styled > plain * 0.75)
            }
        }
    }

    @Test fun theFarLinesOfATiltedTextStay() = DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
        fun text(style: String, attribute: String = "", at: String = """<location value="960,900,300"/>""") = """<text id="5" startTime="0" endTime="1000" fillType="color" size="90" font="Roboto" align="center" wrapWidth="1400" $attribute>
<transform>$at<tilt value="65,0"/></transform><fillColor value="#ffe02020"/><content>${(0..8).joinToString("&#10;") { "LINE $it" }}</content>$style</text>"""
        val moved = """<location><kf t="0" v="940,900,300"/><kf t="1" v="980,900,300"/></location>"""
        val plain = engine.count(text(""), red)
        assertTrue("$plain", plain > 3000)
        for ((name, body) in listOf("shadow" to text(shadow), "Multiply" to text("", "blending=\"multiply\""), "Glow" to text("""<effect id="absent.glow"><property name="radius" type="float" value="60"/></effect>"""), "Motion Blur" to text("""<effect id="absent.motionblur"><property name="tune" type="float" value="1"/></effect>""", at = moved))) {
            val styled = engine.count(body, red)
            assertTrue("$name: $plain without and $styled with it", styled > plain * 0.88)
        }
    }

    @Test fun aTiltedGroupWithAnEffectKeepsWhatReachesPastItsFrame() = DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
        fun group(effect: String) = """<embedScene id="5" startTime="0" endTime="1000"><transform><location value="960,760,300"/><scale value="1.6,2.4"/><tilt value="-65,20"/></transform>
<scene width="800" height="600" fps="30" totalTime="1000" bgcolor="#00000000"><shape id="6" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="400,-40,0"/></transform>
<property name="size" type="vec2" value="300,80"/><fillColor value="#ffe0a030"/></shape></scene>$effect</embedScene>"""
        val plain = engine.count(group(""), orange)
        val blurred = engine.count(group("""<effect id="absent.blur"><property name="strength" type="float" value="1"/></effect>"""), orange)
        assertTrue("$plain without and $blurred with the effect", plain > 3000 && blurred > plain * 0.9)
    }

    private val pieces = mapOf(
        "scatter3d" to """<effect id="absent.scatter3d"><property name="scatter" type="float" value="300"/><property name="spacing" type="float" value="30"/></effect>""",
        "fracture3d" to """<effect id="absent.fracture3d"><property name="progress" type="float" value="0.4"/></effect>""",
    )

    private fun board(effect: String) = """<shape id="5" startTime="0" endTime="1000" threeD="true" fillType="color" s=".rect"><transform><location value="960,540,300"/></transform>
<property name="size" type="vec2" value="420,330"/><fillColor value="#ffc0d0e0"/>$effect</shape>"""

    private fun cameraScene(camera: String, body: String) = """<scene width="1920" height="1080" fps="30" totalTime="1000" bgcolor="#ff101018" depthOrder="true">
<camera id="9" startTime="0" endTime="1000" type="perspective"><transform>$camera</transform><fov value="60"/></camera>$body</scene>"""

    @Test fun piecesDoNotJumpWhenTheCameraStartsToTurn() = DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
        for ((name, effect) in pieces) {
            val shots = listOf("0,0", "0.03,0.07", "0.06,0.14").map { tilt ->
                engine.setScene(Scene.parse(cameraScene("""<location value="960,540,-1500"/><tilt value="$tilt"/>""", board(effect))))
                engine.render(500, 640, 360).let { image -> IntArray(640 * 360) { image.getRGB(it % 640, it / 640) shr 8 and 255 } }
            }
            fun step(i: Int) = shots[i].indices.sumOf { abs(shots[i + 1][it] - shots[i][it]) }
            assertTrue("$name: ${step(0)} at the start, then ${step(1)}", step(0) < step(1) * 1.45)
        }
    }

    @Test fun theThreeDViewShowsALayerLikeACameraInTheSamePlace() = NativeEngine().use { engine ->
        for (name in pieces.keys + listOf("checker", "blur")) check(engine.loadEffect(EffectDefinition.parse(JSONObject(root.resolve("shared/assets/effects/$name.json").readText()), ownImages = true).runtimeXml()) == "ok")
        fun shot(space: SpaceView?): IntArray {
            engine.setSpaceView(space)
            val bitmap = Bitmap().apply { allocN32Pixels(640, 360) }
            assertTrue(engine.renderPreview(bitmap, 500.0, 1 / 3f, 0f, 0f, 0xff101018.toInt(), 0, 0, PreviewView(500, 1 / 3f, 0f, 0f, handles = 0)))
            return IntArray(640 * 360) { bitmap.getColor(it % 640, it / 640) shr 8 and 255 }
        }
        engine.setCameraView(true)
        val blurred = """<effect id="absent.checker"/><effect id="absent.blur"><property name="strength" type="float" value="6"/></effect>"""
        for ((name, effect, pose) in pieces.map { (name, effect) -> Triple(name, effect, -40f to 14f) } + Triple("blur", blurred, -60f to -25f)) {
            val (yaw, pitch) = pose
            val focal = 960 * sqrt(3.0)
            val turn = Math.toRadians(yaw.toDouble())
            val lift = Math.toRadians(pitch.toDouble())
            val place = "${960 + focal * cos(lift) * sin(turn)},${540 - focal * sin(lift)},${300 - focal * cos(lift) * cos(turn)}"
            engine.setScene(cameraScene("""<location value="$place"/><tilt value="$pitch,$yaw"/>""", board(effect)))
            val camera = shot(null)
            val space = shot(SpaceView(yaw = yaw, pitch = pitch, distance = 1f, panZ = 300f))
            val lit = camera.indices.filter { camera[it] > 90 }
            val other = lit.count { abs(camera[it] - space[it]) > 30 }
            assertTrue("$name: $other of ${lit.size} pixels differ", lit.size > 3000 && other < lit.size * 0.05)
        }
    }

    @Test fun threeDShapesOnAFlatLayerTurnInTheThreeDViewAndWithACameraThatLooksAtThem() = NativeEngine().use { engine ->
        val shapes = "box cross cube cylinder ellipsoid flip heart hexprism hollowbox octahedron pyramid rasterextrude ring spherize starpolyhedron starprism torus".split(" ")
        for (name in shapes) check(engine.loadEffect(EffectDefinition.parse(JSONObject(root.resolve("shared/assets/effects/$name.json").readText()), ownImages = true).runtimeXml()) == "ok")
        engine.setCameraView(true)
        fun flat(name: String, solid: Boolean) = """<shape id="5" startTime="0" endTime="1000" threeD="$solid" fillType="gradient" s=".rect"><transform><location value="960,540,0"/></transform>
<property name="size" type="vec2" value="500,500"/><gradient type="linear"><start x="0" y="0"/><end x="1" y="1"/><startColor value="#ffe02020"/><endColor value="#ff20e0e0"/></gradient><effect id="absent.$name"/></shape>"""
        fun shot(name: String, solid: Boolean, space: SpaceView?, camera: String = """<location value="960,540,-1663"/>""", look: String = ""): IntArray {
            engine.setScene("""<scene width="1920" height="1080" fps="30" totalTime="1000" bgcolor="#ff101018">
<camera id="9" startTime="0" endTime="1000" type="perspective" $look><transform>$camera</transform><fov value="60"/></camera>${flat(name, solid)}</scene>""")
            engine.setSpaceView(space)
            val bitmap = Bitmap().apply { allocN32Pixels(640, 360) }
            assertTrue(engine.renderPreview(bitmap, 500.0, 1 / 3f, 0f, 0f, 0xff101018.toInt(), 0, 0, PreviewView(500, 1 / 3f, 0f, 0f, handles = 0)))
            return IntArray(640 * 360) { bitmap.getColor(it % 640, it / 640) }.also { px ->
                val image = BufferedImage(640, 360, BufferedImage.TYPE_INT_RGB).apply { setRGB(0, 0, 640, 360, px, 0, 640) }
                javax.imageio.ImageIO.write(image, "png", File("build/turned-shapes").apply { mkdirs() }.resolve("$name-${if (space == null) "camera" else "view${space.yaw.toInt()}"}-$solid.png"))
            }
        }
        fun apart(a: IntArray, b: IntArray) = a.indices.count { abs((a[it] shr 16 and 255) - (b[it] shr 16 and 255)) > 24 }
        for (name in shapes) {
            val front = shot(name, false, SpaceView(yaw = 0f, pitch = 0f, distance = 1f))
            val side = SpaceView(yaw = -55f, pitch = 20f, distance = 1f)
            val turned = shot(name, false, side)
            assertTrue("$name looks the same from the side: ${apart(front, turned)}", apart(front, turned) > 1500)
            assertTrue("$name in the 3D view", apart(turned, shot(name, true, side)) < 300)
            val aimed = """<location value="2300,300,-900"/>"""
            val seen = shot(name, false, null, aimed, """lookAt="5"""")
            assertTrue("$name with a camera that looks at it", apart(seen, shot(name, true, null, aimed, """lookAt="5"""")) < 300)
            val specks = (1 until 359).sumOf { y -> (1 until 639).count { x -> val i = y * 640 + x; val c = seen[i] shr 16 and 255; listOf(i - 1, i + 1, i - 640, i + 640).all { abs((seen[it] shr 16 and 255) - c) > 24 } } }
            assertTrue("$name has $specks specks on its sides", name !in setOf("hexprism", "starprism", "heart") || specks < 200)
        }
    }

    @Test fun aFlippedTextCloseToATurnedCameraIsDrawnWhole() = DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
        val text = """<text id="5" startTime="0" endTime="1000" fillType="color" size="120" font="googlefonts?name=Roboto&amp;weight=700" align="center" wrapWidth="1800">
<transform><location value="1380,540,90"/></transform><fillColor value="#ffe02020"/><content>SOLID</content><effect id="absent.flip"/></text>"""
        val filled = engine.count(text, red, """<location value="960,540,-46.5"/><tilt value="0,15"/>""")
        assertTrue("$filled", filled > 960 * 540 * 0.98)
    }

    private fun DesktopEngine.card(effect: String, x: Int, z: Int): Int {
        setScene(Scene.parse(cameraScene("""<location value="960,540,$z"/><tilt value="0,15"/>""", """<shape id="5" startTime="0" endTime="1000" fillType="color" s=".rect"><transform><location value="$x,540,90"/></transform>
<property name="size" type="vec2" value="450,450"/><fillColor value="#ffe02020"/>$effect</shape>""")))
        val image = render(500, 640, 360)
        return (0 until 640 * 360).count { image.getRGB(it % 640, it / 640) shr 16 and 255 > 150 }
    }

    @Test fun aLayerWithFlipIsGoneOnceATurnedCameraHasPassedIt() = DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
        assertEquals("in front of the camera", 640 * 360, engine.card("""<effect id="absent.flip"/>""", 960, 50))
        assertEquals("behind the camera", 0, engine.card("""<effect id="absent.flip"/>""", 960, 100))
    }

    @Test fun aLayerThatIsRepeatedAroundItsMiddleIsGoneOnceATurnedCameraHasPassedTheMiddle() = DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
        assertEquals("a plain layer stays", 640 * 360, engine.card("", 1000, 85))
        for (id in listOf("tiles", "mirror", "kaleidoscope", "offset", "videofeedback", "scatterfield", "repeatalongpath")) {
            assertEquals(id, 0, engine.card("""<effect id="absent.$id"/>""", 1000, 85))
        }
    }

    @Test fun aLayerWithAnEffectStaysWhileAPartIsInFrontOfTheCamera() = DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
        for (id in listOf("rgbsplit", "twirl", "spinblur", "beatzoom", "deepglow")) assertEquals(id, 640 * 360, engine.card("""<effect id="absent.$id"/>""", 1000, 85))
        for (id in listOf("noise", "glitch")) assertEquals(id, 0, engine.card("""<effect id="absent.$id"/>""", 1000, 85))
    }
}
