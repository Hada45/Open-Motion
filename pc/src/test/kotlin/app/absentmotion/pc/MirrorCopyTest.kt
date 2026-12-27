package app.absentmotion.pc

import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class MirrorCopyTest {
    private val root = File("..").canonicalFile

    @Test fun flipLaysTheCopyOverInsteadOfOrUnderTheLayer() {
        fun mirror(cover: Int) = """<effect id="absent.mirror"><property name="angle" type="angle" value="90" /><property name="center" type="vec2" value="0.5,0.5" />
            <property name="style" type="float" value="1" /><property name="cover" type="float" value="$cover" /></effect>"""
        fun xml(effect: String) = """<scene title="M" width="200" height="200" bgcolor="#ff000000" totalTime="999" fps="30">
            <shape id="1" startTime="0" endTime="999" fillType="color" mediaFillMode="fill" outlineShape="spiral">
              <transform><location value="100,100,0" /></transform><fillColor value="#ffffffff" />
              <property name="size" type="vec2" value="90,90" /><property name="turns" type="float" value="2" />
              <property name="thickness" type="float" value="40" />$effect</shape></scene>"""
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            fun lit(effect: String): BooleanArray {
                engine.setScene(Scene.parse(xml(effect)), root.resolve("testdata/scenes"))
                return engine.render(0, 200, 200).getRGB(0, 0, 200, 200, null, 0, 200).let { p -> BooleanArray(p.size) { p[it] and 0xff > 128 } }
            }
            val plain = lit("")
            val over = lit(mirror(0))
            val replace = lit(mirror(1))
            val under = lit(mirror(2))
            val columns = plain.indices.filter { plain[it] }.map { it % 200 }
            val ends = columns.min() + columns.max()
            val turned = BooleanArray(plain.size) { i -> (ends - i % 200).let { x -> x in 0..199 && plain[i / 200 * 200 + x] } }
            fun differs(a: BooleanArray, b: BooleanArray) = a.indices.count { a[it] != b[it] }
            assertTrue("the spiral is not symmetric", differs(plain, turned) > 4000)
            assertTrue("Replace shows only the copy: ${differs(replace, turned)}", differs(replace, turned) < 900)
            val both = BooleanArray(plain.size) { plain[it] || turned[it] }
            assertTrue("Over shows both: ${differs(over, both)}", differs(over, both) < 900)
            assertTrue("Under shows both: ${differs(under, both)}", differs(under, both) < 900)
            assertTrue(abs(over.count { it } - under.count { it }) < 400)
        }
    }
}
