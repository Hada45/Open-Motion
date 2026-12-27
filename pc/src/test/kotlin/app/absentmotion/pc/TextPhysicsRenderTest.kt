package app.absentmotion.pc

import app.absentmotion.editor.PhysicsTextCache
import app.absentmotion.fonts.FontLibrary
import app.absentmotion.fonts.prepareText
import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopNative
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

class TextPhysicsRenderTest {
    private fun saveRgbaPng(rgba: ByteArray, width: Int, height: Int, file: File) {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val i = (y * width + x) * 4
                val r = rgba[i].toInt() and 0xFF
                val g = rgba[i + 1].toInt() and 0xFF
                val b = rgba[i + 2].toInt() and 0xFF
                val a = rgba[i + 3].toInt() and 0xFF
                image.setRGB(x, y, (a shl 24) or (r shl 16) or (g shl 8) or b)
            }
        }
        ImageIO.write(image, "png", file)
    }

    @Test fun rendersDeterministicFallingAndShatteringFrames() {
        val width = 640
        val height = 360
        val scene = Scene.parse(
            """<scene width="$width" height="$height" fps="30" totalTime="2000" bgcolor="#ff101420">
                <shape id="2" startTime="0" endTime="2000" s=".rect" fillType="color">
                    <transform><location value="320,310,0"/></transform>
                    <property name="size" type="vec2" value="280,8"/>
                    <fillColor value="#ff3b82f6"/>
                </shape>
                <text id="1" startTime="0" endTime="2000" fillType="color" wrapWidth="520" align="center" size="26" font="Roboto-Bold">
                    <transform><location value="320,90,0"/></transform>
                    <fillColor value="#ffffffff"/>
                    <content>SMASH!</content>
                    <effect id="absent.textphysics" hidden="false">
                        <property name="startTime" type="float" value="0.2"/>
                        <property name="gravity" type="float" value="18.0"/>
                        <property name="gravityAngle" type="float" value="90.0"/>
                        <property name="colliderMode" type="float" value="0.0"/>
                        <property name="floorY" type="float" value="0.85"/>
                        <property name="solidUntilImpact" type="bool" value="true"/>
                        <property name="shatterForce" type="float" value="3.8"/>
                        <property name="bounce" type="float" value="0.55"/>
                        <property name="spin" type="float" value="2.0"/>
                        <property name="friction" type="float" value="0.45"/>
                        <property name="fadeAfterImpact" type="bool" value="false"/>
                        <property name="seed" type="float" value="7.0"/>
                    </effect>
                </text>
            </scene>""",
        )
        val outDir = File("build/text-physics").apply { mkdirs() }
        val fonts = FontLibrary(android.content.Context())
        val prepared = fonts.prepareText(scene, 0)
        val handle = DesktopNative.create()
        val cache = PhysicsTextCache()
        try {
            val err = DesktopNative.setScene(handle, prepared.toXml(), false)
            assertTrue("setScene error: $err", err == null)
            val boxes = DesktopNative.textGlyphs(handle, 1L, 200.0)
            assertNotNull("expected glyph boxes from native engine", boxes)
            assertTrue("expected 6 non-space glyphs, got ${boxes!!.size / 5}", boxes.size >= 30)

            val times = listOf(0, 150, 350, 500, 620, 750, 950, 1200, 1500)
            val frames = HashMap<Int, ByteArray>()
            for ((index, ms) in times.withIndex()) {
                cache.apply(
                    scene,
                    ms,
                    layerMatrix = { id, t -> DesktopNative.layerMatrix(handle, id, t) },
                    textGlyphs = { id, t -> DesktopNative.textGlyphs(handle, id, t) },
                    setTextGlyphs = { id, v -> DesktopNative.setTextGlyphs(handle, id, v) },
                    layerOutline = { id, t -> DesktopNative.layerOutline(handle, id, t) },
                )
                val rgba = DesktopNative.still(handle, ms.toDouble(), width, height, true)
                assertNotNull("still returned null at $ms ms", rgba)
                frames[ms] = rgba!!
                saveRgbaPng(rgba, width, height, File(outDir, "frame-%02d-%dms.png".format(index, ms)))
            }

            assertArrayEquals(frames.getValue(0), frames.getValue(150))
            assertFalse("text should move after start time", frames.getValue(0).contentEquals(frames.getValue(500)))
            assertFalse("text should shatter and scatter after impact", frames.getValue(500).contentEquals(frames.getValue(950)))

            cache.apply(
                scene,
                950,
                layerMatrix = { id, t -> DesktopNative.layerMatrix(handle, id, t) },
                textGlyphs = { id, t -> DesktopNative.textGlyphs(handle, id, t) },
                setTextGlyphs = { id, v -> DesktopNative.setTextGlyphs(handle, id, v) },
                layerOutline = { id, t -> DesktopNative.layerOutline(handle, id, t) },
            )
            val reRendered = DesktopNative.still(handle, 950.0, width, height, true)!!
            assertArrayEquals(frames.getValue(950), reRendered)
        } finally {
            DesktopNative.destroy(handle)
        }
    }

    @Test fun phonesDrawTheSamePictureAsComputers() {
        val data = File(System.getProperty("am.repo"), "testdata/physics")
        val scene = Scene.parse(File(data, "text.xml").readText())
        val handle = DesktopNative.create()
        try {
            assertTrue(DesktopNative.setScene(handle, FontLibrary(android.content.Context()).prepareText(scene, 0).toXml(), false) == null)
            PhysicsTextCache().apply(
                scene, 1500,
                layerMatrix = { id, t -> DesktopNative.layerMatrix(handle, id, t) },
                textGlyphs = { id, t -> DesktopNative.textGlyphs(handle, id, t) },
                setTextGlyphs = { id, v -> DesktopNative.setTextGlyphs(handle, id, v) },
                layerOutline = { id, t -> DesktopNative.layerOutline(handle, id, t) },
            )
            val picture = DesktopNative.still(handle, 1500.0, 640, 360, true)!!
            saveRgbaPng(picture, 640, 360, File("build/text-physics/phone-1500.png").apply { parentFile.mkdirs() })
            val expected = ImageIO.read(File(data, "text-1500.png"))
            val off = (0 until 640 * 360).count { i ->
                val c = expected.getRGB(i % 640, i / 640)
                (0..2).any { kotlin.math.abs((c shr (16 - it * 8) and 255) - (picture[i * 4 + it].toInt() and 255)) > 48 }
            }
            assertTrue("$off pixels differ", off < 60)
        } finally {
            DesktopNative.destroy(handle)
        }
    }
}
