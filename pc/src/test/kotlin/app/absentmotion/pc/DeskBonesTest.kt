package app.absentmotion.pc

import android.content.Desk
import app.absentmotion.engine.EngineThread
import app.absentmotion.export.Smoothing
import app.absentmotion.model.Pt
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.boneJoints
import app.absentmotion.model.effects
import app.absentmotion.model.posed
import app.absentmotion.model.pulled
import app.absentmotion.model.restFor
import app.absentmotion.model.restMoved
import app.absentmotion.model.withFirstBones
import app.absentmotion.model.withJoint
import app.absentmotion.model.withoutJoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.BasicStroke
import java.awt.Color
import java.awt.RenderingHints
import java.awt.geom.Ellipse2D
import java.awt.geom.Line2D
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs

class DeskBonesTest {
    private val out = File("build/bones").canonicalFile.also { it.mkdirs() }
    private val side = 600

    private fun character(): String {
        val image = BufferedImage(side, side, BufferedImage.TYPE_INT_ARGB)
        val g = image.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        fun limb(color: Color, vararg points: Int) {
            g.color = color
            g.stroke = BasicStroke(44f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
            for (i in 0 until points.size - 2 step 2) g.draw(Line2D.Float(points[i].toFloat(), points[i + 1].toFloat(), points[i + 2].toFloat(), points[i + 3].toFloat()))
            g.stroke = BasicStroke(3f); g.color = Color(0, 0, 0, 90)
            for (i in 0 until points.size - 2 step 2) g.draw(Line2D.Float(points[i].toFloat(), points[i + 1].toFloat(), points[i + 2].toFloat(), points[i + 3].toFloat()))
        }
        limb(Color(70, 90, 200), 270, 380, 260, 470, 260, 560)
        limb(Color(70, 90, 200), 330, 380, 340, 470, 340, 560)
        limb(Color(240, 190, 150), 250, 250, 150, 250, 60, 250)
        limb(Color(240, 190, 150), 350, 250, 450, 250, 540, 250)
        g.color = Color(200, 60, 80); g.fillRoundRect(240, 210, 120, 190, 40, 40)
        g.color = Color(240, 190, 150); g.fill(Ellipse2D.Float(235f, 60f, 130f, 140f))
        g.color = Color(20, 240, 30); g.fill(Ellipse2D.Float(530f, 240f, 20f, 20f))
        g.color = Color(20, 240, 240); g.fill(Ellipse2D.Float(330f, 550f, 20f, 20f))
        g.color = Color.BLACK; g.fill(Ellipse2D.Float(265f, 110f, 14f, 20f)); g.fill(Ellipse2D.Float(320f, 110f, 14f, 20f))
        g.dispose()
        System.setProperty("am.data", out.resolve("data").path)
        val file = File(out, "character.png")
        ImageIO.write(image, "png", file)
        return file.toURI().toString().replaceFirst("file:/", "file:///")
    }

    private val uri = character()
    private val joints = listOf(1 to (0 to Pt(0f, 90f)), 2 to (1 to Pt(0f, -70f)), 3 to (2 to Pt(0f, -200f)), 4 to (2 to Pt(50f, -50f)), 5 to (4 to Pt(150f, -50f)), 6 to (5 to Pt(240f, -50f)),
        7 to (2 to Pt(-50f, -50f)), 8 to (7 to Pt(-150f, -50f)), 9 to (8 to Pt(-240f, -50f)), 10 to (1 to Pt(-35f, 90f)), 11 to (10 to Pt(-40f, 170f)), 12 to (11 to Pt(-40f, 260f)),
        13 to (1 to Pt(35f, 90f)), 14 to (13 to Pt(40f, 170f)), 15 to (14 to Pt(40f, 260f)))

    private fun rig(extra: String) = """<effect id="absent.bones" hidden="false">${joints.joinToString("") { (n, j) -> """<property name="joint$n" type="vec2" value="${j.second.x},${j.second.y}"/><property name="parent$n" type="float" value="${j.first}"/>""" }}$extra</effect>"""
    private fun turn(n: Int, value: Float) = """<property name="turn$n" type="float" value="$value"/>"""

    private fun scene(effect: String, transform: String = """<location value="400,400,0"/>""", image: String = uri) = Scene.parse("""<scene title="b" width="800" height="800" totalTime="3999" fps="30" bgcolor="#ffffffff"><media uri="$image" filename="c.png" title="c.png" type="image/png" width="$side" height="$side"/><shape id="1" startTime="0" endTime="3999" fillType="media" fillImage="$image" mediaFillMode="fill" s=".rect"><transform>$transform</transform><property name="size" type="vec2" value="300,300"/>$effect</shape></scene>""")

    private suspend fun EngineThread.pixels(s: Scene, ms: Int = 1000) = exportSession(s.toXml(), Smoothing(), 30) { still(ms, 800, 800) }!!

    private fun save(name: String, pixels: ByteArray) {
        val image = BufferedImage(800, 800, BufferedImage.TYPE_INT_RGB)
        for (i in 0 until 800 * 800) image.setRGB(i % 800, i / 800, ((pixels[i * 4].toInt() and 255) shl 16) or ((pixels[i * 4 + 1].toInt() and 255) shl 8) or (pixels[i * 4 + 2].toInt() and 255))
        ImageIO.write(image, "png", out.resolve("$name.png"))
    }

    private fun dot(pixels: ByteArray, blue: Boolean): Pt {
        var x = 0.0; var y = 0.0; var n = 0
        for (i in 0 until 800 * 800) {
            val r = pixels[i * 4].toInt() and 255; val g = pixels[i * 4 + 1].toInt() and 255; val b = pixels[i * 4 + 2].toInt() and 255
            if (r < 70 && g > 200 && (b > 200) == blue && (b < 70 || blue)) { x += i % 800 + 0.5; y += i / 800 + 0.5; n++ }
        }
        assertTrue("the marked spot is in the picture", n > 60)
        return Pt((x / n).toFloat(), (y / n).toFloat())
    }

    private fun withEngine(block: suspend EngineThread.() -> Unit): Unit = runBlocking {
        val engine = EngineThread(0xffffffff.toInt(), Desk.context)
        try { engine.effects.first { it.definitions.isNotEmpty() }; engine.block() } finally { engine.close() }
    }

    @Test fun thePictureFollowsItsBones() = withEngine {
        val plain = pixels(scene(""))
        save("rest", plain)
        assertArrayEquals("a rig at rest changes nothing", plain, pixels(scene(rig(""))))
        val poses = mapOf("elbow" to listOf(5 to 0f, 6 to -80f), "wave" to listOf(4 to -20f, 5 to -40f, 6 to -60f), "knee" to listOf(14 to -50f, 15 to 90f), "around" to listOf(5 to 170f, 6 to 20f),
            "lean" to listOf(1 to 15f, 2 to 10f, 3 to -20f, 8 to 60f, 11 to 20f))
        for ((name, turns) in poses) {
            val s = scene(rig(turns.joinToString("") { turn(it.first, it.second) } + listOf(5, 6).joinToString("") { """<property name="order$it" type="float" value="1"/>""" }))
            val picture = pixels(s)
            save(name, picture)
            val posed = s.layer(1)!!.effects[0].boneJoints(0f).posed()
            for ((joint, blue) in listOf(6 to false, 15 to true)) {
                val want = posed.getValue(joint).at + Pt(400f, 400f)
                val got = dot(picture, blue)
                assertTrue("$name: joint $joint wanted $want got $got", got.distanceTo(want) < 5f)
            }
            if (turns.none { it.first in setOf(1, 2, 10, 11, 12) }) {
                var changed = 0
                for (y in 600 until 780) for (x in 300 until 385) for (c in 0..2) if (abs((plain[(y * 800 + x) * 4 + c].toInt() and 255) - (picture[(y * 800 + x) * 4 + c].toInt() and 255)) > 24) changed++
                assertTrue("$name: the other leg stays still ($changed)", changed < 40)
            }
        }
        val turned = scene(rig(turn(5, 40f)), """<location value="380,420,0"/><scale value="0.6,0.6"/><rotation value="30"/>""")
        save("turnedlayer", pixels(turned))
        save("behind", pixels(scene(rig(turn(8, 150f) + turn(9, 30f) + """<property name="order8" type="float" value="-1"/>"""))))
        save("front", pixels(scene(rig(turn(8, 150f) + turn(9, 30f)))))
        save("stretch", pixels(scene(rig("""<property name="stretch6" type="float" value="1.6"/><property name="stretch5" type="float" value="1.3"/>"""))))
    }

    @Test fun bonesOnOneArmLeaveTheRestOfThePictureAlone() = withEngine {
        val arm = { extra: String -> """<effect id="absent.bones" hidden="false"><property name="joint1" type="vec2" value="50,-50"/><property name="joint2" type="vec2" value="150,-50"/><property name="parent2" type="float" value="1"/><property name="joint3" type="vec2" value="240,-50"/><property name="parent3" type="float" value="2"/>${turn(2, -40f)}$extra</effect>""" }
        val plain = pixels(scene(""))
        val raised = pixels(scene(arm("")))
        save("onearm", raised)
        fun moved(a: ByteArray, b: ByteArray, xs: IntRange, ys: IntRange) = ys.sumOf { y -> xs.count { x -> (0..2).any { c -> abs((a[(y * 800 + x) * 4 + c].toInt() and 255) - (b[(y * 800 + x) * 4 + c].toInt() and 255)) > 24 } } }
        assertTrue("the arm moved", moved(plain, raised, 480 until 700, 300 until 400) > 2000)
        assertTrue("the other arm stays", moved(plain, raised, 100 until 330, 300 until 400) < 60)
        assertTrue("the legs stay", moved(plain, raised, 300 until 500, 540 until 700) < 60)
    }

    @Test fun looseBonesSwingTheSameHoweverTheyAreReached() = withEngine {
        val move = """<location><kf t="0" v="250,400,0"/><kf t="0.25" v="550,400,0"/></location>"""
        val s = scene(rig("""<property name="physics" type="choice" value="1"/><property name="loose6" type="float" value="1"/><property name="loose5" type="float" value="1"/><property name="gravity" type="float" value="60"/>"""), move)
        val stiff = scene(rig("""<property name="physics" type="choice" value="1"/>"""), move)
        val direct = pixels(s, 1000)
        val played = exportSession(s.toXml(), Smoothing(), 30) { for (ms in 0 until 1000 step 100) still(ms, 800, 800); still(3000, 800, 800); still(1000, 800, 800) }!!
        assertArrayEquals("seeking and playing show the same swing", direct, played)
        for (ms in listOf(200, 500, 800, 1000, 1200, 1500, 3500)) save("swing-$ms", pixels(s, ms))
        val moving = dot(pixels(s, 500), false); val held = dot(pixels(stiff, 500), false)
        assertTrue("the loose arm trails behind: $moving $held", moving.x < held.x - 5)
        val rest = dot(pixels(s, 3900), false); val settled = dot(pixels(s, 3700), false)
        assertTrue("it comes to rest: $rest $settled", rest.distanceTo(settled) < 2f)
        assertTrue("and hangs with the gravity", rest.y > dot(pixels(stiff, 3900), false).y + 20)
    }

    @Test fun bonesAreAddedMovedPulledAndDeleted() {
        val effect = XmlNode("effect", mapOf("id" to "absent.bones")).withFirstBones(-100f, -200f, 100f, 200f)
        val first = effect.boneJoints(0f)
        assertEquals(listOf(null, 1, 2), first.map { it.parent })
        for ((want, joint) in listOf(Pt(0f, 120f), Pt(0f, 0f), Pt(0f, -120f)).zip(first)) assertEquals(0f, joint.rest.distanceTo(want), 0.01f)
        val pulled = first.pulled(3, Pt(100f, 40f), 2)
        val posed = first.map { it.copy(turn = pulled[it.number] ?: 0f) }.posed()
        assertEquals(0f, posed.getValue(3).at.distanceTo(Pt(100f, 40f)), 1f)
        assertEquals(120f, posed.getValue(2).at.distanceTo(Pt(0f, 120f)), 0.1f)
        val single = first.pulled(3, Pt(50f, 0f), 1)
        assertEquals(setOf(3), single.keys); assertEquals(90f, single.getValue(3), 0.1f)
        val bent = first.map { if (it.number == 2) it.copy(turn = 90f) else it }
        val added = bent.restFor(3, Pt(240f, 200f))
        val joined = effect.withJoint(added, 3).first.boneJoints(0f).map { if (it.number == 2) it.copy(turn = 90f) else it }
        assertEquals(0f, joined.posed().getValue(4).at.distanceTo(Pt(240f, 200f)), 0.01f)
        val moved = bent.restMoved(3, Pt(300f, 150f))
        assertEquals(0f, bent.map { if (it.number == 3) it.copy(rest = moved) else it }.posed().getValue(3).at.distanceTo(Pt(300f, 150f)), 0.01f)
        val less = effect.withoutJoint(2).boneJoints(0f)
        assertEquals(listOf(1 to null, 3 to 1), less.map { it.number to it.parent })
        assertNull(effect.withoutJoint(1).boneJoints(0f).first { it.number == 2 }.parent)
        val loop = XmlNode("effect", emptyMap(), listOf("joint1" to "0,0", "joint2" to "9,9", "parent1" to "2", "parent2" to "1").map { XmlNode("property", mapOf("name" to it.first, "type" to "vec2", "value" to it.second)) })
        assertTrue(loop.boneJoints(0f).size <= 2)
    }
}
