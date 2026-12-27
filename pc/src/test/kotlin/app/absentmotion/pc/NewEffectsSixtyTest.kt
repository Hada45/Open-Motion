package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.awt.image.DataBufferInt
import java.io.File
import javax.imageio.ImageIO

class NewEffectsSixtyTest {
    private val root = File(System.getProperty("am.repo") ?: "..").canonicalFile
    private val w = 480
    private val h = 270

    private fun scene(effect: String, image: String, box: Double) = Scene.parse("""<scene title="fx" width="$w" height="$h" fps="30" totalTime="4000" bgcolor="#ff202830">
<shape id="1" startTime="0" endTime="4000" fillType="media" fillImage="${root.resolve("shared/assets/presets/placeholders/$image.webp").toURI()}" mediaFillMode="fill" s=".rect">
<transform><location value="${w / 2},${h / 2},0"/></transform><property name="size" type="vec2" value="${(w * box / 2).toInt()},${(h * box / 2).toInt()}"/>$effect</shape></scene>""")

    private fun fx(id: String, vararg p: Pair<String, Any>) = """<effect id="absent.$id">${p.joinToString("") { """<property name="${it.first}" type="float" value="${it.second}"/>""" }}</effect>"""

    private fun sheet(name: String, shots: List<Pair<String, String>>, at: Int = 700, image: String = "city", box: Double = 1.0, times: List<Int>? = null): List<IntArray> {
        File("build/fx60").mkdirs()
        val cols = 2
        val out = BufferedImage(cols * (w + 6), (shots.size + 1) / 2 * (h + 6), BufferedImage.TYPE_INT_RGB)
        val got = ArrayList<IntArray>()
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            shots.forEachIndexed { i, (_, effect) ->
                engine.setScene(scene(effect, image, box), root)
                val img = engine.render(times?.get(i) ?: at, w, h)
                out.createGraphics().drawImage(img, i % cols * (w + 6), i / cols * (h + 6), null)
                got += (img.raster.dataBuffer as DataBufferInt).data.copyOf()
            }
        }
        ImageIO.write(out, "png", File("build/fx60/$name.png"))
        return got
    }

    private fun differs(a: IntArray, b: IntArray) = a.indices.count { a[it] != b[it] }

    @Test fun flagWave() {
        val r = sheet("flagwave", listOf("plain" to "", "default" to fx("flagwave"), "up" to fx("flagwave", "angle" to 90, "amount" to 12), "free" to fx("flagwave", "pin" to 0, "shading" to 1)))
        sheet("flagwave2", listOf("plain" to "", "amount" to fx("flagwave", "amount" to 16)), box = 0.5)
        assertTrue(differs(r[0], r[1]) > 5000)
        assertTrue(differs(r[1], r[2]) > 5000)
    }

    @Test fun newsprint() {
        val r = sheet("newsprint", listOf("plain" to "", "bw" to fx("newsprint"), "cmyk" to fx("newsprint", "mode" to 1), "big" to fx("newsprint", "cell" to 14, "bleed" to 0.8, "grain" to 0.8)), image = "ocean")
        assertTrue(differs(r[0], r[1]) > 5000)
        assertTrue(differs(r[1], r[2]) > 5000)
    }

    @Test fun metaballs() {
        val r = sheet("metaballs", listOf("default" to fx("metaballs"), "later" to fx("metaballs", "count" to 10), "layer" to fx("metaballs", "useLayer" to 1, "radius" to 0.3), "gooey" to fx("metaballs", "goo" to 1, "radius" to 0.12, "count" to 12)))
        assertTrue(differs(r[0], r[2]) > 5000)
        assertTrue("outside the blobs is transparent", r[0].count { it ushr 24 != 255 || (it and 0xffffff) == 0x202830 } > 1000)
    }

    @Test fun directionalEcho() {
        val r = sheet("directionalecho", listOf("plain" to "", "default" to fx("directionalecho"), "front" to fx("directionalecho", "place" to 1, "scaleStep" to -0.04, "angle" to 45), "wide" to fx("directionalecho", "count" to 20, "spacing" to 5, "fade" to 1)), box = 0.5)
        assertTrue(differs(r[0], r[1]) > 1000)
    }

    @Test fun fisheye() {
        val r = sheet("fisheye", listOf("plain" to "", "bulge" to fx("fisheye"), "pinch" to fx("fisheye", "amount" to -60), "pinchNoFill" to fx("fisheye", "amount" to -60, "zoom" to 0)))
        assertTrue(differs(r[0], r[1]) > 5000)
        assertTrue(differs(r[2], r[3]) > 1000)
        val small = sheet("fisheye2", listOf("pinch" to fx("fisheye", "amount" to -100)), box = 0.5)[0]
        assertEquals("no second picture around a pinched layer", 0x202830, small[h / 2 * w + 40] and 0xffffff)
    }

    @Test fun quickShake() {
        val a = sheet("quickshake", List(6) { "t" to fx("quickshake", "intensity" to 80) }, times = listOf(0, 100, 200, 300, 400, 500))
        val b = sheet("quickshake2", listOf("t0" to fx("quickshake", "intensity" to 80)), 650)
        val still = sheet("quickshake3", listOf("t0" to fx("quickshake", "intensity" to 0), "plain" to ""), 650)
        assertTrue(differs(a[0], a[3]) > 5000)
        assertEquals(0, differs(still[0], still[1]))
        assertTrue("no background shows", b[0].none { (it and 0xffffff) == 0x202830 })
    }

    @Test fun stretchSmoothnessDefaultIsUnchanged() {
        val r = sheet("stretch", listOf("old" to fx("stretch", "cutAngle" to 30, "span" to 20), "zero" to fx("stretch", "cutAngle" to 30, "span" to 20, "soften" to 0), "soft" to fx("stretch", "cutAngle" to 30, "span" to 20, "soften" to 0.8)))
        assertEquals(0, differs(r[0], r[1]))
        assertTrue(differs(r[1], r[2]) > 100)
    }
}
