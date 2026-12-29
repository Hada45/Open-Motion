package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File

class ParticularOcclusionTest {
    private val root = File("..").canonicalFile

    private fun particularEffect(
        posZ: Float = 0f,
        rate: Int = 500,
        size: Int = 42,
        opacity: Float = 1f,
        velocity: Int = 0,
        gravity: Int = 0,
        emitterW: Float = 0.55f,
        emitterH: Float = 0.55f,
        emitterD: Float = 0f,
        addMode: Int = 0,
        showSource: Int = 0,
    ): String = """<effect id="absent.particular">
        <property name="rate" type="float" value="$rate"/>
        <property name="preRoll" type="float" value="2000"/>
        <property name="life" type="float" value="3000"/>
        <property name="lifeRandom" type="float" value="0"/>
        <property name="posZ" type="float" value="$posZ"/>
        <property name="emitterW" type="float" value="$emitterW"/>
        <property name="emitterH" type="float" value="$emitterH"/>
        <property name="emitterD" type="float" value="$emitterD"/>
        <property name="velocity" type="float" value="$velocity"/>
        <property name="velocityRandom" type="float" value="0"/>
        <property name="gravity" type="float" value="$gravity"/>
        <property name="turbulence" type="float" value="0"/>
        <property name="size" type="float" value="$size"/>
        <property name="sizeRandom" type="float" value="0"/>
        <property name="sizeEnd" type="float" value="1"/>
        <property name="opacity" type="float" value="$opacity"/>
        <property name="fadeIn" type="float" value="0"/>
        <property name="fadeOut" type="float" value="0"/>
        <property name="feather" type="float" value="0.05"/>
        <property name="addMode" type="float" value="$addMode"/>
        <property name="showSource" type="float" value="$showSource"/>
        <property name="colorStart" type="color" value="#ff00ff00"/>
        <property name="colorEnd" type="color" value="#ff00ff00"/>
        <property name="seed" type="float" value="7"/>
    </effect>"""

    private fun countGreen(img: BufferedImage, xRange: IntRange = 120..280, yRange: IntRange = 120..280, minG: Int = 180): Int {
        var hits = 0
        for (y in yRange) for (x in xRange) {
            val rgb = img.getRGB(x, y)
            val g = (rgb shr 8) and 0xff
            val r = (rgb shr 16) and 0xff
            if (g >= minG && g > r + 40) hits++
        }
        return hits
    }

    private fun avgGreen(img: BufferedImage, xRange: IntRange = 120..280, yRange: IntRange = 120..280): Double {
        var sum = 0.0
        var n = 0
        for (y in yRange) for (x in xRange) {
            sum += (img.getRGB(x, y) shr 8) and 0xff
            n++
        }
        return if (n == 0) 0.0 else sum / n
    }

    @Test
    fun opaqueTiltedPlaneOccludesBehindAndShowsFrontParticles() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            val behindXml = """<scene width="400" height="400" fps="30" totalTime="2000" bgcolor="#ff000000" depthOrder="true">
                <shape id="1" startTime="0" endTime="2000" fillType="color" s=".rect" threeD="true">
                    <transform><location value="200,200,0"/><tilt value="0,25"/></transform>
                    <property name="size" type="vec2" value="280,280"/>
                    <fillColor value="#ffff0000"/>
                </shape>
                <shape id="2" startTime="0" endTime="2000" fillType="color" s=".rect" threeD="true">
                    <transform><location value="200,200,250"/></transform>
                    <property name="size" type="vec2" value="20,20"/>
                    <fillColor value="#ffffffff"/>
                    ${particularEffect()}
                </shape>
            </scene>"""
            engine.setScene(Scene.parse(behindXml), null)
            val behindImg = engine.render(500, 400, 400)
            assertEquals("particles behind opaque tilted plane must be occluded", 0, countGreen(behindImg))

            val frontXml = behindXml.replace("200,200,250", "200,200,-250")
            engine.setScene(Scene.parse(frontXml), null)
            val frontImg = engine.render(500, 400, 400)
            assertTrue("particles in front of opaque tilted plane must stay visible", countGreen(frontImg) > 500)
        }
    }

    @Test
    fun semiTransparentTiltedPlaneUsesRayPlaneDepthNotCenterDepth() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            // Plane tilted around Y: left side is nearer to camera, right side is farther from camera.
            // Place a particle slab at z=0: behind the near edge and in front of the far edge.
            val xml = """<scene width="400" height="400" fps="30" totalTime="2000" bgcolor="#ff000000" depthOrder="true">
                <shape id="1" startTime="0" endTime="2000" fillType="color" s=".rect" threeD="true">
                    <transform><location value="200,200,0"/><tilt value="0,45"/><opacity value="0.6"/></transform>
                    <property name="size" type="vec2" value="320,260"/>
                    <fillColor value="#ffff0000"/>
                </shape>
                <shape id="2" startTime="0" endTime="2000" fillType="color" s=".rect" threeD="true">
                    <transform><location value="200,200,0"/></transform>
                    <property name="size" type="vec2" value="20,20"/>
                    <fillColor value="#ffffffff"/>
                    ${particularEffect(rate = 900, size = 46, emitterW = 0.7f, emitterH = 0.45f, emitterD = 0f, addMode = 0)}
                </shape>
            </scene>"""
            engine.setScene(Scene.parse(xml), null)
            val img = engine.render(500, 400, 400)
            val nearEdgeGreen = avgGreen(img, xRange = 100..160, yRange = 150..250)
            val farEdgeGreen = avgGreen(img, xRange = 240..300, yRange = 150..250)
            assertTrue(
                "far side (particles in front of plane: $farEdgeGreen) should be noticeably greener than near side (particles behind plane: $nearEdgeGreen)",
                farEdgeGreen > nearEdgeGreen + 25.0,
            )
        }
    }

    @Test
    fun screenAndMultiplyBlendedPlanesRenderWithParticular() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            for (blend in listOf("screen", "multiply")) {
                val xml = """<scene width="400" height="400" fps="30" totalTime="2000" bgcolor="#ff000000" depthOrder="true">
                    <shape id="1" startTime="0" endTime="2000" fillType="color" s=".rect" blending="$blend" threeD="true">
                        <transform><location value="200,200,0"/><tilt value="0,30"/></transform>
                        <property name="size" type="vec2" value="280,280"/>
                        <fillColor value="#ff0000ff"/>
                    </shape>
                    <shape id="2" startTime="0" endTime="2000" fillType="color" s=".rect" threeD="true">
                        <transform><location value="200,200,250"/></transform>
                        <property name="size" type="vec2" value="20,20"/>
                        <fillColor value="#ffffffff"/>
                        ${particularEffect(rate = 400, size = 40, addMode = 0)}
                    </shape>
                </scene>"""
                engine.setScene(Scene.parse(xml), null)
                val img = engine.render(500, 400, 400)
                if (blend == "multiply") {
                    assertEquals("multiply blue plane should zero out green channel behind it", 0, countGreen(img, minG = 80))
                } else {
                    assertTrue("screen plane should still composite green particles behind it", countGreen(img, minG = 120) > 200)
                }
            }
        }
    }

    @Test
    fun glowEffectAndEmbedScenePreRasterizeAndOccludeParticles() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            val blurXml = """<scene width="400" height="400" fps="30" totalTime="2000" bgcolor="#ff000000" depthOrder="true">
                <shape id="1" startTime="0" endTime="2000" fillType="color" s=".rect" threeD="true">
                    <transform><location value="200,200,0"/></transform>
                    <property name="size" type="vec2" value="260,260"/>
                    <fillColor value="#ffff0000"/>
                    <effect id="absent.blur"><property name="strength" type="float" value="0.05"/></effect>
                </shape>
                <shape id="2" startTime="0" endTime="2000" fillType="color" s=".rect" threeD="true">
                    <transform><location value="200,200,250"/></transform>
                    <property name="size" type="vec2" value="20,20"/>
                    <fillColor value="#ffffffff"/>
                    ${particularEffect()}
                </shape>
            </scene>"""
            engine.setScene(Scene.parse(blurXml), null)
            assertEquals("blurred opaque layer must still occlude particles behind it", 0, countGreen(engine.render(500, 400, 400)))

            val groupXml = """<scene width="400" height="400" fps="30" totalTime="2000" bgcolor="#ff000000" depthOrder="true">
                <embedScene id="1" startTime="0" endTime="2000" threeD="true">
                    <transform><location value="200,200,0"/></transform>
                    <scene width="280" height="280" fps="30" totalTime="2000" bgcolor="#ffff0000">
                        <shape id="11" startTime="0" endTime="2000" fillType="color" s=".rect">
                            <transform><location value="140,140,0"/></transform>
                            <property name="size" type="vec2" value="280,280"/>
                            <fillColor value="#ffff0000"/>
                        </shape>
                    </scene>
                </embedScene>
                <shape id="2" startTime="0" endTime="2000" fillType="color" s=".rect" threeD="true">
                    <transform><location value="200,200,250"/></transform>
                    <property name="size" type="vec2" value="20,20"/>
                    <fillColor value="#ffffffff"/>
                    ${particularEffect()}
                </shape>
            </scene>"""
            engine.setScene(Scene.parse(groupXml), null)
            assertEquals("embedScene precomp must occlude particles behind it", 0, countGreen(engine.render(500, 400, 400)))
        }
    }

    @Test
    fun particularShowSourceOccludesItsOwnBackHemisphere() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            val xml = """<scene width="400" height="400" fps="30" totalTime="2000" bgcolor="#ff000000" depthOrder="true">
                <shape id="1" startTime="0" endTime="2000" fillType="color" s=".rect" threeD="true">
                    <transform><location value="200,200,0"/><tilt value="0,20"/></transform>
                    <property name="size" type="vec2" value="280,280"/>
                    <fillColor value="#ffff0000"/>
                    ${particularEffect(posZ = 0.6f, showSource = 1)}
                </shape>
            </scene>"""
            engine.setScene(Scene.parse(xml), null)
            val behindImg = engine.render(500, 400, 400)
            assertEquals("showSource plane must occlude its own particles behind it", 0, countGreen(behindImg))

            val frontXml = xml.replace("""name="posZ" type="float" value="0.6"""", """name="posZ" type="float" value="-0.6"""")
            engine.setScene(Scene.parse(frontXml), null)
            val frontImg = engine.render(500, 400, 400)
            assertTrue("showSource plane must keep particles in front visible", countGreen(frontImg) > 500)
        }
    }

    @Test
    fun legacyDepthOrderFalseMatchesTrueWhenParticularPresentAndPreserves2D() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            val partXml = """<scene width="400" height="400" fps="30" totalTime="2000" bgcolor="#ff000000" depthOrder="%s">
                <shape id="1" startTime="0" endTime="2000" fillType="color" s=".rect" threeD="true">
                    <transform><location value="200,200,0"/></transform>
                    <property name="size" type="vec2" value="280,280"/>
                    <fillColor value="#ffff0000"/>
                </shape>
                <shape id="2" startTime="0" endTime="2000" fillType="color" s=".rect" threeD="true">
                    <transform><location value="200,200,250"/></transform>
                    <property name="size" type="vec2" value="20,20"/>
                    <fillColor value="#ffffffff"/>
                    ${particularEffect()}
                </shape>
            </scene>"""
            engine.setScene(Scene.parse(partXml.format("false")), null)
            val imgOff = engine.render(500, 400, 400)
            assertEquals("legacy depthOrder=false must still occlude Particular behind plane", 0, countGreen(imgOff))

            val flat2D = """<scene width="400" height="400" fps="30" totalTime="1000" bgcolor="#ff000000">
                <shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect">
                    <transform><location value="200,200,0"/></transform>
                    <property name="size" type="vec2" value="200,200"/>
                    <fillColor value="#ffff0000"/>
                </shape>
                <shape id="2" startTime="0" endTime="1000" fillType="color" s=".rect">
                    <transform><location value="200,200,0"/></transform>
                    <property name="size" type="vec2" value="200,200"/>
                    <fillColor value="#ff0000ff"/>
                </shape>
            </scene>"""
            engine.setScene(Scene.parse(flat2D), null)
            val flatImg = engine.render(0, 400, 400)
            val centerBlue = flatImg.getRGB(200, 200) and 0xff
            assertTrue("legacy 2D scene must keep top layer in front (blue=$centerBlue)", centerBlue > 200)
        }
    }

    @Test
    fun shaderEffectsInParticularSceneAreNotClippedInLeftAndTopQuadrants() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            val xml = """<scene width="400" height="400" fps="30" totalTime="2000" bgcolor="#ff000000" depthOrder="true">
                <shape id="1" startTime="0" endTime="2000" fillType="color" s=".rect" threeD="true">
                    <transform><location value="200,200,0"/></transform>
                    <property name="size" type="vec2" value="200,200"/>
                    <fillColor value="#ffff0000"/>
                    <effect id="absent.tiles">
                        <property name="zoom" type="float" value="0.5"/>
                        <property name="offset" type="float" value="0"/>
                        <property name="mirror" type="bool" value="false"/>
                        <property name="vertical" type="bool" value="false"/>
                        <property name="angle" type="float" value="0"/>
                        <property name="sizing" type="float" value="0"/>
                    </effect>
                </shape>
                <shape id="2" startTime="0" endTime="2000" fillType="color" s=".rect" threeD="true">
                    <transform><location value="200,200,250"/></transform>
                    <property name="size" type="vec2" value="20,20"/>
                    <fillColor value="#ffffffff"/>
                    ${particularEffect(rate = 100)}
                </shape>
            </scene>"""
            engine.setScene(Scene.parse(xml), null)
            val img = engine.render(500, 400, 400)
            val topLeftRed = (img.getRGB(140, 140) shr 16) and 0xff
            val topRightRed = (img.getRGB(260, 140) shr 16) and 0xff
            val bottomLeftRed = (img.getRGB(140, 260) shr 16) and 0xff
            val bottomRightRed = (img.getRGB(260, 260) shr 16) and 0xff
            assertTrue("Tiles top-left quadrant must not be clipped (red=$topLeftRed)", topLeftRed > 180)
            assertTrue("Tiles top-right quadrant must not be clipped (red=$topRightRed)", topRightRed > 180)
            assertTrue("Tiles bottom-left quadrant must not be clipped (red=$bottomLeftRed)", bottomLeftRed > 180)
            assertTrue("Tiles bottom-right quadrant must not be clipped (red=$bottomRightRed)", bottomRightRed > 180)
        }
    }

    @Test
    fun mixPiecesOffKeepsTilesConsistentAndUnclipped() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            val template = """<scene width="400" height="400" fps="30" totalTime="2000" bgcolor="#ff000000" depthOrder="true">
                <camera id="9" startTime="0" endTime="2000" type="perspective">
                    <transform><location value="200,200,-620"/><tilt value="0,28"/></transform>
                    <fov value="60"/>
                </camera>
                <shape id="1" startTime="0" endTime="2000" fillType="color" s=".rect" threeD="true">
                    <transform><location value="200,200,0"/></transform>
                    <property name="size" type="vec2" value="220,220"/>
                    <fillColor value="#ffff0000"/>
                    <effect id="absent.tile">
                        <property name="scale" type="float" value="0.5"/>
                        <property name="offset" type="vec2" value="0,0"/>
                        <property name="mirror" type="bool" value="false"/>
                    </effect>
                </shape>
                <shape id="2" startTime="0" endTime="2000" fillType="color" s=".rect" threeD="true" mixPieces="%s">
                    <transform><location value="200,200,250"/></transform>
                    <property name="size" type="vec2" value="20,20"/>
                    <fillColor value="#ffffffff"/>
                    ${particularEffect(rate = 500, size = 44)}
                </shape>
            </scene>"""
            engine.setScene(Scene.parse(template.format("true")), null)
            val onImg = engine.render(500, 400, 400)
            assertEquals("mixPieces=true must occlude Particular behind tilted tile plane", 0, countGreen(onImg, 80..320, 80..320))

            engine.setScene(Scene.parse(template.format("false")), null)
            val offImg = engine.render(500, 400, 400)
            assertTrue("mixPieces=false must keep Particular un-mixed without ejecting scene", countGreen(offImg, 80..320, 80..320) > 200)

            var onRed = 0
            var offRed = 0
            for (y in 0 until 400) for (x in 0 until 400) {
                val pOn = onImg.getRGB(x, y)
                val pOff = offImg.getRGB(x, y)
                if (((pOn shr 16) and 0xff) > 150) onRed++
                if (((pOff shr 16) and 0xff) > 150) offRed++
            }
            assertTrue("mixPieces=true tile plane must render cleanly (red=$onRed)", onRed > 15000)
            val ratio = offRed.toDouble() / onRed.coerceAtLeast(1).toDouble()
            assertTrue("tile coverage must stay consistent when mixPieces toggles (on=$onRed, off=$offRed)", ratio in 0.7..1.05)
        }
    }

    @Test
    fun singleLayerTiledPlaneUnderCameraUsesUnifiedPipeline() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            val xml = """<scene width="400" height="400" fps="30" totalTime="1000" bgcolor="#ff000000" depthOrder="false">
                <camera id="9" startTime="0" endTime="1000" type="perspective">
                    <transform><location value="200,200,-600"/></transform>
                    <fov value="60"/>
                </camera>
                <shape id="1" startTime="0" endTime="1000" fillType="color" s=".rect" threeD="true">
                    <transform><location value="200,200,0"/><rotation value="45"/></transform>
                    <property name="size" type="vec2" value="220,220"/>
                    <fillColor value="#ffff0000"/>
                    <effect id="absent.tile">
                        <property name="scale" type="float" value="0.5"/>
                        <property name="offset" type="vec2" value="0,0"/>
                        <property name="mirror" type="bool" value="true"/>
                    </effect>
                </shape>
            </scene>"""
            engine.setScene(Scene.parse(xml), null)
            val img = engine.render(0, 400, 400)
            for ((x, y) in listOf(20 to 20, 380 to 20, 20 to 380, 380 to 380, 200 to 200)) {
                val red = (img.getRGB(x, y) shr 16) and 0xff
                assertTrue("single rotated tiled layer under camera must cover ($x,$y) (red=$red)", red > 180)
            }
        }
    }

    @Test
    fun advancedBlendModesStayInGpu3dWithDepthOcclusion() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            val xml = """<scene width="400" height="400" fps="30" totalTime="2000" bgcolor="#ff000000" depthOrder="true">
                <shape id="1" startTime="0" endTime="2000" fillType="color" s=".rect" threeD="true">
                    <transform><location value="200,200,100"/></transform>
                    <property name="size" type="vec2" value="320,320"/>
                    <fillColor value="#ff8080ff"/>
                </shape>
                <shape id="2" startTime="0" endTime="2000" fillType="color" s=".rect" threeD="true" blending="diff">
                    <transform><location value="200,200,0"/></transform>
                    <property name="size" type="vec2" value="260,260"/>
                    <fillColor value="#ffffffff"/>
                </shape>
                <shape id="3" startTime="0" endTime="2000" fillType="color" s=".rect" threeD="true">
                    <transform><location value="200,200,250"/></transform>
                    <property name="size" type="vec2" value="20,20"/>
                    <fillColor value="#ffffffff"/>
                    ${particularEffect(rate = 500, size = 40)}
                </shape>
            </scene>"""
            engine.setScene(Scene.parse(xml), null)
            val img = engine.render(500, 400, 400)
            val center = img.getRGB(200, 200)
            val cr = (center shr 16) and 0xff
            val cg = (center shr 8) and 0xff
            val cb = center and 0xff
            assertTrue("diff blend over #8080ff must produce ~#7f7f00 (got $cr,$cg,$cb)", cr in 95..160 && cg in 95..160 && cb < 40)
            assertEquals("particles behind opaque base plane must remain occluded", 0, countGreen(img, 120..280, 120..280, minG = 200))
        }
    }

    @Test
    fun copyBackgroundBarrierCompositesOverGpu3dSegment() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            val xml = """<scene width="400" height="400" fps="30" totalTime="2000" bgcolor="#ff000000" depthOrder="true">
                <shape id="1" startTime="0" endTime="2000" fillType="color" s=".rect" threeD="true">
                    <transform><location value="200,200,0"/><tilt value="0,20"/></transform>
                    <property name="size" type="vec2" value="280,280"/>
                    <fillColor value="#ffff0000"/>
                </shape>
                <shape id="2" startTime="0" endTime="2000" fillType="color" s=".rect" threeD="true">
                    <transform><location value="200,200,250"/></transform>
                    <property name="size" type="vec2" value="20,20"/>
                    <fillColor value="#ffffffff"/>
                    ${particularEffect(rate = 500, size = 40)}
                </shape>
                <shape id="3" startTime="0" endTime="2000" fillType="color" s=".rect" threeD="false">
                    <transform><location value="200,200,-200"/></transform>
                    <property name="size" type="vec2" value="120,120"/>
                    <fillColor value="#ffffffff"/>
                    <effect id="absent.backdrop"/>
                </shape>
            </scene>"""
            engine.setScene(Scene.parse(xml), null)
            val img = engine.render(500, 400, 400)
            val centerRed = (img.getRGB(200, 200) shr 16) and 0xff
            assertTrue("Copy Background barrier must read red GPU 3D segment (red=$centerRed)", centerRed > 180)
            assertEquals("GPU 3D segment below Copy Background must still occlude rear particles", 0, countGreen(img, 120..280, 120..280))
        }
    }
}
