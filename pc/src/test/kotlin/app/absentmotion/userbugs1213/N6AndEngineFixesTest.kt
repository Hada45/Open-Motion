package app.absentmotion.userbugs1213

import android.content.Desk
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.KeyTarget
import app.absentmotion.editor.openEasing
import app.absentmotion.engine.EngineThread
import app.absentmotion.model.PropRef
import app.absentmotion.model.Scene
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.math.abs

class N6AndEngineFixesTest {
    private val out = File("build/userbugs1213").canonicalFile

    private fun uri(file: File) = file.toURI().toString().replaceFirst("file:/", "file:///")

    private fun <T> withEngine(name: String, block: suspend (EngineThread) -> T): T = runBlocking {
        val dir = File(out, name).apply { deleteRecursively(); mkdirs() }
        System.setProperty("am.data", dir.resolve("data").path)
        val engine = EngineThread(0xff000000.toInt(), Desk.context)
        try {
            engine.awaitEffects()
            block(engine)
        } finally {
            engine.close()
        }
    }

    private fun riggedGltf(): String {
        val rows = 9
        val n = rows * 2
        val bytes = ByteBuffer.allocate(n * 44 + (rows - 1) * 12 + 4 + 128).order(ByteOrder.LITTLE_ENDIAN)
        val y = FloatArray(rows) { 2f * it / (rows - 1) }
        for (r in 0 until rows) for (x in listOf(-0.2f, 0.2f)) { bytes.putFloat(x); bytes.putFloat(y[r]); bytes.putFloat(0f) }
        repeat(n) { bytes.putFloat(0f); bytes.putFloat(0f); bytes.putFloat(1f) }
        repeat(n) { bytes.put(byteArrayOf(0, 1, 0, 0)) }
        val jointsAt = n * 24
        for (r in 0 until rows) repeat(2) { val tip = (y[r] - 0.5f).coerceIn(0f, 1f); bytes.putFloat(1 - tip); bytes.putFloat(tip); bytes.putFloat(0f); bytes.putFloat(0f) }
        val indicesAt = n * 44
        for (r in 0 until rows - 1) intArrayOf(2 * r, 2 * r + 1, 2 * r + 3, 2 * r, 2 * r + 3, 2 * r + 2).forEach { bytes.putShort(it.toShort()) }
        val inverseAt = indicesAt + ((rows - 1) * 12 + 3) / 4 * 4
        bytes.position(inverseAt)
        for (j in 0..1) for (i in 0..15) bytes.putFloat(if (i % 5 == 0) 1f else if (i == 13 && j == 1) -1f else 0f)
        val data = bytes.array().copyOf(inverseAt + 128)
        val b64 = "data:application/octet-stream;base64," + Base64.getEncoder().encodeToString(data)
        return """{"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0,2]}],
            "nodes":[{"name":"Root","children":[1]},{"name":"Tip","translation":[0,1,0]},{"mesh":0,"skin":0}],
            "skins":[{"joints":[0,1],"inverseBindMatrices":5}],
            "materials":[{"name":"Skin","doubleSided":true}],
            "meshes":[{"primitives":[{"attributes":{"POSITION":0,"NORMAL":1,"JOINTS_0":2,"WEIGHTS_0":3},"indices":4,"material":0}]}],
            "buffers":[{"byteLength":${data.size},"uri":"$b64"}],
            "bufferViews":[{"buffer":0,"byteOffset":0,"byteLength":${n * 12}},{"buffer":0,"byteOffset":${n * 12},"byteLength":${n * 12}},
              {"buffer":0,"byteOffset":$jointsAt,"byteLength":${n * 4}},{"buffer":0,"byteOffset":${jointsAt + n * 4},"byteLength":${n * 16}},
              {"buffer":0,"byteOffset":$indicesAt,"byteLength":${(rows - 1) * 12}},{"buffer":0,"byteOffset":$inverseAt,"byteLength":128}],
            "accessors":[{"bufferView":0,"componentType":5126,"count":$n,"type":"VEC3"},{"bufferView":1,"componentType":5126,"count":$n,"type":"VEC3"},
              {"bufferView":2,"componentType":5121,"count":$n,"type":"VEC4"},{"bufferView":3,"componentType":5126,"count":$n,"type":"VEC4"},
              {"bufferView":4,"componentType":5123,"count":${(rows - 1) * 6},"type":"SCALAR"},{"bufferView":5,"componentType":5126,"count":2,"type":"MAT4"}]}"""
    }

    @Test fun openEasingWithUntimedLayerDoesNotJumpBackToEarlierStretch() {
        val dir = File(out, "n6").apply { deleteRecursively(); mkdirs() }
        System.setProperty("am.data", dir.path)
        val desk = DeskAppState()
        try {
            val scene = Scene.parse(
                """<scene title="N6" width="400" height="400" fps="30" totalTime="2000" bgcolor="#ff000000">
                  <shape id="1" label="Box" startTime="0" endTime="2000" fillType="color" s=".rect">
                    <transform><location><kf t="0.1" v="100,200,0" /><kf t="0.5" v="200,200,0" /><kf t="0.9" v="300,200,0" /></location></transform>
                    <property name="size" type="vec2" value="50,50" />
                  </shape>
                </scene>""",
            )
            val state = runBlocking { desk.openNow(desk.store.create(scene))!! }
            val ref = PropRef.Location
            state.selectedId = 1L
            state.keyTarget = KeyTarget(ref, "200,200,0", "vec3")
            val onSecond = scene.frameAt(1000)
            state.frame = onSecond
            state.openEasing(state.scene.layer(1L)!!, ref)
            assertTrue(state.easingOpen)
            assertEquals(onSecond, state.frame)

            state.easingOpen = false
            val afterSecond = scene.frameAt(1400)
            state.frame = afterSecond
            state.openEasing(state.scene.layer(1L)!!, ref)
            assertTrue(state.easingOpen)
            assertEquals(afterSecond, state.frame)
        } finally {
            desk.engine.close()
        }
    }

    @Test fun tiltedModelCrossingNearPlaneStillRendersPixels() = withEngine("n3") { engine ->
        val dir = File(out, "n3-mesh").apply { deleteRecursively(); mkdirs() }
        val file = File(dir, "plane.obj").apply {
            writeText("v -1 -1 0\nv 1 -1 0\nv 1 1 0\nv -1 1 0\nf 1 2 3 4\n")
        }
        val src = uri(file)
        val scene = Scene.parse(
            """<scene title="N3" width="400" height="400" fps="30" totalTime="1000" bgcolor="#ff000000">
              <media uri="$src" filename="plane.obj" title="plane.obj" type="model/obj" />
              <model id="1" startTime="0" endTime="1000" src="$src">
                <transform><location value="200,200,0" /><tilt value="80,0" /></transform>
                <property name="size" type="float" value="600" />
                <property name="ambient" type="float" value="1" />
                <property name="intensity" type="float" value="0" />
              </model>
            </scene>""",
        )
        val pixels = checkNotNull(engine.exportSession(scene.toXml()) { still(0, 400, 400) })
        val lit = (0 until 400 * 400).count { i -> (pixels[i * 4].toInt() and 255) > 80 }
        assertTrue("expected near-clipped tilted model to render visible pixels, got $lit", lit > 5000)
    }

    @Test fun liveBoneDynamicsFollowsLayerMotion() = withEngine("n4") { engine ->
        val file = File(out, "n4-rig/rig.gltf").apply { parentFile.deleteRecursively(); parentFile.mkdirs(); writeText(riggedGltf()) }
        val src = uri(file)
        fun layerMoveScene(live: Boolean) = Scene.parse(
            """<scene title="N4" width="400" height="400" fps="30" totalTime="1000" bgcolor="#ff000000">
              <model id="1" startTime="0" endTime="1000" src="$src" pose="skin">
                <transform><location><kf t="0" v="120,200,0" /><kf t="1" v="280,200,0" /></location></transform>
                <property name="size" type="float" value="100" />
                ${if (live) """<property name="model.dynamics" type="float" value="1" /><property name="model.dynamics.delay" type="float" value="100" />""" else ""}
              </model>
            </scene>""",
        )
        engine.setScene(layerMoveScene(false))
        engine.awaitMedia()
        val exact = checkNotNull(engine.modelJoints(1, 500))
        engine.setScene(layerMoveScene(true))
        engine.awaitMedia()
        val lagged = checkNotNull(engine.modelJoints(1, 500))
        assertEquals(exact[0], lagged[0], 1e-2f)
        assertTrue("child tip should lag layer motion: exact=${exact[2]} lagged=${lagged[2]}", abs(exact[2] - lagged[2]) > 1f)
    }

    @Test fun hexgridStackedWithOscillateInScaledPreviewCoversLayer() = withEngine("n1") { engine ->
        val hexScene = Scene.parse(
            """<scene title="N1hex" width="400" height="400" fps="30" totalTime="1000" bgcolor="#ff000000">
              <shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect">
                <transform><location value="200,200,0" /></transform>
                <fillColor value="#ffffffff" />
                <property name="size" type="vec2" value="180,180" />
                <effect id="absent.oscillate"><property name="magnitude" type="float" value="0" /></effect>
                <effect id="absent.hexgrid">
                  <property name="cell" type="float" value="20" />
                  <property name="colors" type="float" value="0" />
                  <property name="color1" type="color" value="#ffff0000" />
                  <property name="color2" type="color" value="#ff00ff00" />
                  <property name="color3" type="color" value="#ff0000ff" />
                  <property name="opacity" type="float" value="1" />
                  <property name="alight" type="float" value="1" />
                </effect>
              </shape>
            </scene>""",
        )
        engine.setScene(hexScene)
        engine.awaitMedia()
        val preview = checkNotNull(engine.capturePreviewFrame(hexScene, 0, 200, 200, false) { true })
        var coloredBottomRight = 0
        for (y in 110 until 170) for (x in 110 until 170) {
            val idx = (y * 200 + x) * 4
            val r = preview[idx].toInt() and 255
            val g = preview[idx + 1].toInt() and 255
            val b = preview[idx + 2].toInt() and 255
            if (r + g + b > 100 && (abs(r - g) > 40 || abs(g - b) > 40)) coloredBottomRight++
        }
        assertTrue("hexgrid should draw colored cells in bottom-right of scaled preview, got $coloredBottomRight", coloredBottomRight > 500)
    }
}
