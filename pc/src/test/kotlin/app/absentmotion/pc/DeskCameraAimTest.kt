package app.absentmotion.pc

import app.absentmotion.editor.grouped
import app.absentmotion.editor.lookTargets
import app.absentmotion.editor.place
import app.absentmotion.editor.withOrbitFromHere
import app.absentmotion.editor.withOrbitTurning
import app.absentmotion.engine.SpaceView
import app.absentmotion.model.CameraMove
import app.absentmotion.model.CameraOrbit
import app.absentmotion.model.Scene
import app.absentmotion.model.copyLayers
import app.absentmotion.model.lookAt
import app.absentmotion.model.orbitPlace
import app.absentmotion.model.orbits
import app.absentmotion.model.withCameraMove
import app.absentmotion.model.withSpot
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

class DeskCameraAimTest {
    private val root = File("..").canonicalFile
    private val out = File(System.getProperty("java.io.tmpdir"), "camera-aim").apply { mkdirs() }

    private fun rect(id: Int, x: Int, y: Int, z: Int, color: String, size: String, extra: String = "") =
        """<shape id="$id" label="L$id" startTime="0" endTime="2000" fillType="color" s=".rect"><transform><location value="$x,$y,$z"/>$extra</transform><fillColor value="$color"/><property name="size" type="vec2" value="$size"/></shape>"""

    private fun scene(camera: String, attrs: String = "") = Scene.parse(
        """<scene width="640" height="360" fps="30" totalTime="2000" bgcolor="#ff101010">""" +
            """<camera id="9" label="Camera" startTime="0" endTime="2000" type="perspective" $attrs>$camera<fov value="60"/></camera>""" +
            rect(1, 420, 180, 0, "#ffff0000", "40,40") + rect(2, 200, 180, 300, "#ff00ff00", "60,60") + "</scene>",
    )

    private fun shot(engine: DesktopEngine, scene: Scene, ms: Double, name: String): BufferedImage {
        engine.setScene(scene)
        val image = engine.render(ms.toInt(), 640, 360)
        ImageIO.write(image, "png", File(out, "$name.png"))
        return image
    }

    private fun BufferedImage.middle(channel: Int): Pair<Double, Double>? {
        var x = 0.0
        var y = 0.0
        var n = 0
        for (j in 0 until height) for (i in 0 until width) {
            val c = getRGB(i, j)
            val own = c shr (16 - 8 * channel) and 255
            val rest = (0..2).filter { it != channel }.maxOf { c shr (16 - 8 * it) and 255 }
            if (own > 150 && rest < 90) { x += i; y += j; n++ }
        }
        return if (n < 20) null else x / n to y / n
    }

    private fun assertMiddle(image: BufferedImage, what: String) {
        val at = image.middle(0) ?: error("$what: the layer is not in the picture")
        assertTrue("$what: $at", abs(at.first - 320) < 4 && abs(at.second - 180) < 4)
    }

    @Test fun theCameraFacesTheChosenLayerFromEveryPlace() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            for ((i, at) in listOf("320,180,-554", "900,180,-300", "100,-300,-400", "420,700,-200").withIndex()) for (roll in listOf(0, 35)) {
                val scene = scene("""<transform><location value="$at"/><rotation value="$roll"/></transform>""", """lookAt="1"""")
                assertMiddle(shot(engine, scene, 0.0, "look-$i-$roll"), "from $at rolled $roll")
            }
            val free = shot(engine, scene("""<transform><location value="320,180,-554"/></transform>"""), 0.0, "free")
            assertTrue("without Look at the camera stays straight", abs(free.middle(0)!!.first - 420) < 4)
            val gone = shot(engine, scene("""<transform><location value="320,180,-554"/></transform>""", """lookAt="77""""), 0.0, "gone")
            assertTrue("a deleted layer changes nothing", abs(gone.middle(0)!!.first - 420) < 4)
        }
    }

    @Test fun orbitingKeepsTheLayerInTheMiddleAndStartsWhereTheCameraWas() {
        val start = scene("""<transform><location value="700,60,-400"/></transform>""", """lookAt="1"""")
        val before = start.place(start.layer(9)!!, 0)
        val orbit = start.withOrbitFromHere(9, 0)
        val after = orbit.place(orbit.layer(9)!!, 0)
        assertTrue(orbit.layer(9)!!.orbits)
        assertEquals(before.x, after.x, 0.05f)
        assertEquals(before.y, after.y, 0.05f)
        assertEquals(before.z, after.z, 0.05f)
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            val same = shot(engine, start, 0.0, "orbit-before") to shot(engine, orbit, 0.0, "orbit-after")
            var worst = 0
            for (y in 0 until 360) for (x in 0 until 640) worst = maxOf(worst, abs((same.first.getRGB(x, y) shr 8 and 255) - (same.second.getRGB(x, y) shr 8 and 255)))
            assertTrue("switching the orbit on moves nothing: $worst", worst < 60)
            for (angle in listOf(0f, 45f, -60f, 135f, 180f)) for (height in listOf(0f, 40f)) {
                val turned = orbit.update(9) { it.withSpot(angle, height, 500f) }
                assertMiddle(shot(engine, turned, 0.0, "orbit-${angle.toInt()}-${height.toInt()}"), "angle $angle height $height")
            }
        }
    }

    @Test fun aFullTurnMovePresetGoesAroundTheLayer() {
        val orbit = scene("""<transform><location value="320,180,-554"/></transform>""", """lookAt="1"""").withOrbitFromHere(9, 0)
        val moved = orbit.withCameraMove(9, CameraMove.Orbit, 0, 2000)
        val camera = moved.layer(9)!!
        assertEquals(2, camera.keyframes(CameraOrbit).size)
        assertEquals(360f, camera.at(1999, 1000).orbitPlace[0] - camera.at(0, 1000).orbitPlace[0], 1f)
        assertTrue("the camera's own position is left alone", camera.node.child("transform")!!.child("location")!!.children.isEmpty())
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            for (ms in listOf(0.0, 500.0, 1000.0, 1500.0)) assertMiddle(shot(engine, moved, ms, "turn-${ms.toInt()}"), "at $ms ms")
        }
    }

    @Test fun turningWithTheLayerStartsWithoutAJump() {
        val base = scene("""<transform><location value="320,180,-554"/></transform>""", """lookAt="1"""")
        val tilted = base.update(1) { it.withTilt(10f, 50f) }.withOrbitFromHere(9, 0)
        val on = tilted.withOrbitTurning(9, true, 0)
        val a = tilted.place(tilted.layer(9)!!, 0)
        val b = on.place(on.layer(9)!!, 0)
        assertEquals(a.x, b.x, 0.05f)
        assertEquals(a.y, b.y, 0.05f)
        assertEquals(a.z, b.z, 0.05f)
        val spun = on.update(1) { it.withTilt(10f, 140f) }
        val c = spun.place(spun.layer(9)!!, 0)
        assertTrue("the camera goes round with the layer", abs(c.x - b.x) > 300f)
        val off = spun.withOrbitTurning(9, false, 0)
        assertEquals(c.x, off.place(off.layer(9)!!, 0).x, 0.05f)
    }

    @Test fun aDeletedTargetLetsTheCameraGoAndAGroupedOneIsFollowedAsTheGroup() {
        val before = scene("""<orbit><place value="20,10,500"/></orbit>""", """lookAt="1"""")
        assertTrue(before.layer(9)!!.orbits)
        val gone = before.remove(1).layer(9)!!
        assertEquals(null, gone.lookAt)
        assertFalse(gone.orbits)
        assertEquals(50L, before.grouped(setOf(1L, 2L), null, 50, "Group").layer(9)!!.lookAt)
        assertEquals(1L, before.grouped(setOf(2L), null, 50, "Group").layer(9)!!.lookAt)
    }

    @Test fun copiesKeepLookingAtTheirOwnLayer() {
        val scene = scene("""<transform><location value="320,180,-554"/></transform>""", """lookAt="1"""")
        var next = 100L
        val copies = copyLayers(scene.layers, newId = { next++ })
        assertEquals(copies.first { it.label == "L1" }.id, copies.first { it.kind == "camera" }.lookAt)
        assertFalse(scene.lookTargets(scene.layer(9)!!).any { it.kind == "camera" })
    }

    @Test fun theSpaceViewTurnsStraightWithoutTouchingTheProject() {
        val turned = SpaceView().orbit(100f, 0f)
        assertEquals(-3f, turned.yaw, 0.01f)
        assertEquals(SpaceView().distance / 2, SpaceView().zoom(2f).distance, 0.001f)
        val front = SpaceView(0f, 0f).pan(10f, 0f, 1f)
        assertEquals(-10 * SpaceView().distance, front.panX, 0.01f)
        assertEquals(0f, front.panZ, 0.01f)
    }

    @Test fun theSpaceViewShowsTheSceneFromTheSideAndLeavesExportsAlone() {
        val scene = scene("""<transform><location value="320,180,-554"/></transform>""", """lookAt="1"""")
        val native = app.absentmotion.engine.NativeEngine()
        try {
            native.setScene(scene.node.toXml())
            fun preview(space: SpaceView?, name: String): ByteArray {
                val bitmap = org.jetbrains.skia.Bitmap().apply { allocPixels(org.jetbrains.skia.ImageInfo(640, 360, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.PREMUL, org.jetbrains.skia.ColorSpace.sRGB)) }
                native.setCameraView(true)
                native.setSpaceView(space)
                assertTrue(native.renderPreview(bitmap, 0.0, 1f, 0f, 0f, 0xff000000.toInt(), 1L, 0, app.absentmotion.engine.PreviewView(0, 1f, 0f, 0f, space = space)))
                File(out, "$name.png").writeBytes(org.jetbrains.skia.Image.makeFromBitmap(bitmap).encodeToData()!!.bytes)
                return bitmap.readPixels()!!
            }
            val plain = preview(null, "space-off")
            val views = listOf(SpaceView(), SpaceView(0f, 0f), SpaceView(0f, 89f), SpaceView(90f, 0f)).mapIndexed { i, v -> preview(v, "space-$i") }
            assertTrue(views.all { !it.contentEquals(plain) })
            assertTrue("leaving the view gives the same picture as before", preview(null, "space-again").contentEquals(plain))
        } finally {
            native.close()
        }
    }
}
