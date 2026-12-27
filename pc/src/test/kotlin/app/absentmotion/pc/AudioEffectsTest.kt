package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File

class AudioEffectsTest {
    private val root = File(System.getProperty("am.repo") ?: "..").canonicalFile

    private fun track(level: (Int) -> Int) = ByteArray(200 * 36) { level(it / 36).toByte() }

    private fun scene(effect: String) = Scene.parse("""<scene width="320" height="180" fps="30" totalTime="2000" bgcolor="#ff000000">
<shape id="1" startTime="0" endTime="2000" fillType="color" s=".rect"><transform><location value="160,90,0"/></transform><property name="size" type="vec2" value="80,40"/><fillColor value="#ffffffff"/>$effect</shape></scene>""")

    private fun BufferedImage.copied() = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB).also { it.graphics.drawImage(this, 0, 0, null) }

    private fun BufferedImage.lit() = (0 until height).sumOf { y -> (0 until width).count { x -> getRGB(x, y) and 0xffffff > 0x202020 } }

    @Test fun spectrumBarsGrowWithTheSoundAndMatchHoweverYouGetThere() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            assertEquals(null, engine.loadErrors["audiospectrum"])
            engine.setAudio(0, track { if (it < 100) 0 else 200 })
            val shots = File("build/audio-effects").also { it.mkdirs() }
            for (style in 0..3) {
                engine.setScene(scene("""<effect id="absent.audiospectrum"><property name="style" type="float" value="$style"/></effect>"""), root)
                val quiet = engine.render(500, 320, 180).copied().lit()
                val loud = engine.render(1500, 320, 180).copied()
                javax.imageio.ImageIO.write(loud, "png", shots.resolve("spectrum-$style.png"))
                assertTrue("style $style: ${loud.lit()} lit when loud, $quiet when quiet", loud.lit() > quiet * 1.2 + 50 || style == 2 && loud.lit() > 50)
                assertEquals("style $style paints beside the layer", 0, (0 until 180).sumOf { y -> ((0 until 75) + (245 until 320)).count { x -> loud.getRGB(x, y) and 0xffffff != 0 } })
                engine.render(200, 320, 180)
                engine.render(1466, 320, 180)
                val again = engine.render(1500, 320, 180)
                for (y in 0 until 180 step 7) for (x in 0 until 320 step 7) assertEquals("style $style at $x,$y", loud.getRGB(x, y) and 0xffffff, again.getRGB(x, y) and 0xffffff)
            }
        }
    }

    @Test fun audioReactMakesTheLayerBiggerAndPicksItsBand() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setAudio(0, ByteArray(200 * 36) { if (it % 36 == 1 && it / 36 > 100) 255.toByte() else 0 })
            fun size(band: Int, at: Int): Int {
                engine.setScene(scene("""<effect id="absent.audioreact"><property name="audioSource" type="string" value=""/><property name="band" type="float" value="$band"/><property name="scale" type="float" value="0.5"/></effect>"""), root)
                return engine.render(at, 320, 180).copied().lit()
            }
            val rest = size(1, 500)
            assertEquals("bass doubles the area by half again each way", 2.25, size(1, 1800).toDouble() / rest, 0.1)
            assertEquals("treble hears nothing", rest.toDouble(), size(3, 1800).toDouble(), rest * 0.02)
        }
    }

    @Test fun addedEffectsCanReadTheBass() {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            engine.setAudio(0, track { if (it < 100) 0 else 255 })
            engine.loadEffect("user.bass", "uniform shader image; uniform float audioBass; half4 main(float2 p) { return image.eval(p).a * half4(half(audioBass), 0, 0, 1); }")
            engine.setScene(scene("""<effect id="user.bass"/>"""), root)
            assertTrue((engine.render(500, 320, 180).getRGB(160, 90) shr 16 and 255) < 10)
            assertTrue((engine.render(1800, 320, 180).getRGB(160, 90) shr 16 and 255) > 200)
        }
    }
}
