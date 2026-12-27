package app.absentmotion.pc

import app.absentmotion.model.Animations
import app.absentmotion.model.MotionSlot
import app.absentmotion.model.Scene
import app.absentmotion.model.TransitionKind
import app.absentmotion.model.withAnimation
import app.absentmotion.model.withTransition
import app.absentmotion.pc.engine.DesktopEngine
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

class MotionSheetTest {
    private val root = File(System.getProperty("am.repo") ?: "..").canonicalFile

    private fun params(id: String): Set<String> = JSONObject(root.resolve("shared/assets/effects/${id.removePrefix("absent.")}.json").readText()).getJSONArray("params").let { list ->
        (0 until list.length()).mapNotNull { list.getJSONObject(it).optString("id").ifEmpty { null } }.toSet()
    }

    @Test fun everySettingAMotionUsesExists() {
        val used = Animations.InOut.flatMap { it.fx } + Animations.Loops.map { Animations.loop(it.first, 1000, 1080f)!! } +
            TransitionKind.entries.flatMap { kind -> listOf(true, false).flatMap { top -> kind.sides(top, false).let { it.first.fx + it.second.fx } } }
        val wrong = used.flatMap { fx -> (fx.keyed.keys + fx.fixed.keys - params(fx.id)).map { "${fx.id}.$it" } }.toSet()
        assertEquals(emptySet<String>(), wrong)
    }

    private fun shape(id: Int, from: Int, to: Int) = """<shape id="$id" startTime="$from" endTime="$to" fillType="media" fillImage="${root.resolve("shared/assets/presets/placeholders/${if (id == 1) "city" else "ocean"}.webp").toURI()}" mediaFillMode="fill" s=".rect"><transform><location value="160,90,0"/></transform><property name="size" type="vec2" value="160,90"/></shape>"""

    private fun sheet(name: String, rows: List<Pair<String, Scene>>, times: List<Int>, check: (String, List<BufferedImage>) -> Unit) {
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            File("build/motions").mkdirs()
            val out = BufferedImage(times.size * 326, rows.size * 200, BufferedImage.TYPE_INT_RGB)
            val g = out.createGraphics()
            val seen = ArrayList<Pair<String, List<BufferedImage>>>()
            rows.forEachIndexed { y, (id, scene) ->
                engine.setScene(scene, root)
                val shots = times.map { t -> engine.render(t, 320, 180).let { p -> BufferedImage(320, 180, BufferedImage.TYPE_INT_RGB).also { it.graphics.drawImage(p, 0, 0, null) } } }
                seen += id to shots
                shots.forEachIndexed { x, shot -> g.drawImage(shot, x * 326, y * 200 + 18, null) }
                g.drawString(id, 4, y * 200 + 14)
            }
            ImageIO.write(out, "png", File("build/motions/$name.png"))
            seen.forEach { check(it.first, it.second) }
        }
    }

    private fun BufferedImage.empty() = (0 until height step 3).sumOf { y -> (0 until width step 3).count { x -> getRGB(x, y).let { (it shr 16 and 255) > 110 && (it and 255) > 110 && (it shr 8 and 255) < 50 } } }

    private val seamless = setOf("seamless-left", "seamless-right", "seamless-up", "seamless-down", "seamless-zoom-in", "seamless-zoom-out", "seamless-spin", "stretch-whip", "impact-cut", "peak-flash", "pinch-cut")

    @Test fun seamlessTransitionsNeverShowTheBackground() {
        val start = Scene.parse("""<scene width="320" height="180" fps="30" totalTime="2000" bgcolor="#ffff00ff">${shape(1, 0, 999)}${shape(2, 1000, 2000)}</scene>""")
        val kinds = TransitionKind.entries.dropWhile { it != TransitionKind.SeamlessLeft }
        sheet("transitions", kinds.map { it.id to start.withTransition(1, 2, it, 800).scene }, listOf(650, 850, 950, 983, 1016, 1050, 1150, 1390)) { id, shots ->
            if (id in seamless) assertEquals("$id shows the background", 0, shots.maxOf { it.empty() })
        }
    }

    @Test fun newShakesRender() {
        val start = Scene.parse("""<scene width="320" height="180" fps="30" totalTime="2000" bgcolor="#ffff00ff">${shape(1, 0, 2000)}</scene>""")
        val motions = Animations.InOut.dropWhile { it.id != "slam-shake" }
        sheet("shakes", motions.map { it.id to start.withAnimation(1, MotionSlot.In, it.id, 700) } + ("handheld" to start.withAnimation(1, MotionSlot.Loop, "handheld", 1000)),
            listOf(16, 50, 83, 116, 183, 250, 383, 900)) { id, shots ->
            if (id !in setOf("handheld", "slam-shake", "stutter", "pinch-pull")) assertTrue("$id shows the background", shots.maxOf { it.empty() } < 20)
        }
    }
}
