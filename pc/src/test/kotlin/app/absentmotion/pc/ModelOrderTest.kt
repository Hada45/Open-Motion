package app.absentmotion.pc

import android.content.Desk
import app.absentmotion.engine.EngineThread
import app.absentmotion.model.Scene
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class ModelOrderTest {
    private val out = File("build/model-order").canonicalFile

    private fun render(file: File, tilt: String, size: Int): (Int, Int) -> Int = runBlocking {
        System.setProperty("am.data", out.resolve("data").path)
        val engine = EngineThread(0xff000000.toInt(), Desk.context)
        try {
            engine.effects.first { it.definitions.isNotEmpty() }
            val scene = Scene.parse("""<scene title="m" width="600" height="600" fps="30" totalTime="999" bgcolor="#ff000000">
<model id="1" startTime="0" endTime="999" src="${file.toURI().toString().replaceFirst("file:/", "file:///")}"><transform><location value="300,300,0"/><tilt value="$tilt"/></transform>
<property name="size" type="float" value="$size"/><property name="ambient" type="float" value="1"/><property name="intensity" type="float" value="0"/></model></scene>""")
            engine.setScene(scene)
            engine.awaitMedia()
            val pixels = checkNotNull(engine.exportSession(scene.toXml()) { still(0, 600, 600) });
            { x, y -> (0..2).fold(0) { all, c -> all shl 8 or (pixels[(y * 600 + x) * 4 + c].toInt() and 255) } }
        } finally {
            engine.close()
        }
    }

    @Test fun aSheetInFrontOfManyLargePartsHidesThemAll() {
        val dir = File(out, "parts").apply { deleteRecursively(); mkdirs() }
        File(dir, "Model.mtl").writeText("newmtl part\nKd 1 0 0\nnewmtl sheet\nKd 0 1 0\n")
        val random = Random(3)
        val text = StringBuilder("mtllib Model.mtl\nusemtl part\n")
        var made = 0
        fun box(x0: Double, y0: Double, z0: Double, x1: Double, y1: Double, z1: Double) {
            for (z in listOf(z0, z1)) for ((x, y) in listOf(x0 to y0, x1 to y0, x1 to y1, x0 to y1)) text.append("v $x $y $z\n")
            for (face in listOf(listOf(1, 4, 3, 2), listOf(5, 6, 7, 8), listOf(1, 2, 6, 5), listOf(2, 3, 7, 6), listOf(3, 4, 8, 7), listOf(4, 1, 5, 8)))
                text.append("f ").append(face.joinToString(" ") { "${it + made}" }).append('\n')
            made += 8
        }
        repeat(80) {
            val x = random.nextDouble(-0.95, 0.5)
            val y = random.nextDouble(-0.95, 0.5)
            box(x, y, -0.1, x + random.nextDouble(0.1, 0.45), y + random.nextDouble(0.1, 0.45), random.nextDouble(0.0, 0.1))
        }
        text.append("usemtl sheet\n")
        box(-1.0, -1.0, 0.11, 1.0, 1.0, 0.12)
        File(dir, "Model.obj").writeText(text.toString())
        for (tilt in listOf("0,0", "20,30", "-35,-15")) {
            val at = render(File(dir, "Model.obj"), tilt, 200)
            val wrong = (240..360).sumOf { y -> (240..360).count { x -> at(x, y) shr 16 > 60 } }
            assertEquals("tilt $tilt", 0, wrong)
        }
    }

    @Test fun aPictureOnATiltedModelKeepsItsStraightLines() {
        val dir = File(out, "picture").apply { deleteRecursively(); mkdirs() }
        File(dir, "Model.mtl").writeText("newmtl part\nKd 1 1 1\nmap_Kd half.png\n")
        val half = BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 64) for (x in 0 until 64) half.setRGB(x, y, if (y < 32) 0xffffff else 0x0000ff)
        ImageIO.write(half, "png", File(dir, "half.png"))
        File(dir, "Model.obj").writeText("mtllib Model.mtl\nusemtl part\nv -1 -1 0\nv 1 -1 0\nv 1 1 0\nv -1 1 0\nvt 0 0\nvt 1 0\nvt 1 1\nvt 0 1\nf 1/1 2/2 3/3\nf 1/1 3/3 4/4\n")
        val at = render(File(dir, "Model.obj"), "0,60", 300)
        val turns = (200..400 step 20).mapNotNull { x ->
            (150 until 450).firstOrNull { y -> at(x, y) shr 16 > 128 && at(x, y + 1) shr 16 <= 128 }
        }
        assertTrue("$turns", turns.size > 6)
        assertTrue("$turns", turns.all { abs(it - 299) <= 2 })
    }

    @Test fun aClosedModelShowsNoDotsOfTheBackground() {
        val dir = File(out, "ball").apply { deleteRecursively(); mkdirs() }
        File(dir, "Model.mtl").writeText("newmtl part\nKd 0.2 0.8 0.3\n")
        val text = StringBuilder("mtllib Model.mtl\nusemtl part\n")
        for (r in 0..12) for (a in 0 until 24) {
            val u = 2 * PI * a / 24
            val v = PI * r / 12
            val q = 0.7 + 0.25 * sin(5 * u) * sin(4 * v)
            text.append("v ${q * sin(v) * cos(u)} ${q * cos(v)} ${q * sin(v) * sin(u)}\n")
        }
        for (r in 0 until 12) for (a in 0 until 24) {
            val p = r * 24 + a + 1
            val q = r * 24 + (a + 1) % 24 + 1
            if (r > 0) text.append("f $p $q ${p + 24}\n")
            if (r < 11) text.append("f $q ${q + 24} ${p + 24}\n")
        }
        File(dir, "Model.obj").writeText(text.toString())
        for (tilt in listOf("0,0", "20,30", "-35,-15", "70,110", "45,45")) {
            val at = render(File(dir, "Model.obj"), tilt, 300)
            assertEquals("tilt $tilt", 0, (200..400).sumOf { y -> (200..400).count { x -> at(x, y) == 0 } })
        }
    }
}
