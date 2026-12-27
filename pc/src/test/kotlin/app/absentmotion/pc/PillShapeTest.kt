package app.absentmotion.pc

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.EditorPanel
import app.absentmotion.editor.addShape
import app.absentmotion.model.Scene
import app.absentmotion.model.ShapeCatalog
import app.absentmotion.model.asPoints
import app.absentmotion.pc.engine.DesktopEngine
import app.absentmotion.ui.editor.roundRectResized
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class PillShapeTest {
    private val root = File("..").canonicalFile
    private val shots = File("build/ui-shots/pill").also { it.mkdirs() }

    private fun alpha(xml: String, x: Int, y: Int): Int = DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
        engine.setScene(Scene.parse(xml), root.resolve("testdata/scenes"))
        engine.render(0, 400, 400).getRGB(x, y) and 0xff
    }

    private fun scene(w: Int, h: Int) = """<scene title="P" width="400" height="400" bgcolor="#ff000000" totalTime="999" fps="30">
        <shape id="1" label="Pill" startTime="0" endTime="999" fillType="color" mediaFillMode="fill" s=".roundrect">
          <transform><location value="200,200,0" /></transform><fillColor value="#ffffffff" />
          <property name="size" type="vec2" value="$w,$h" /><property name="cornerRadius" type="float" value="1000" />
        </shape></scene>"""

    @Test fun theEndsStayHalfCirclesAtAnySize() {
        for ((w, h) in listOf(100 to 40, 150 to 20, 30 to 120)) {
            val xml = scene(w, h)
            val r = minOf(w, h)
            assertEquals("middle of $w x $h", 255, alpha(xml, 200, 200))
            assertEquals("corner of $w x $h is cut away", 0, alpha(xml, 200 - w + r / 8, 200 - h + r / 8))
            assertTrue("the end still reaches the box of $w x $h", alpha(xml, if (w >= h) 200 - w + 1 else 200, if (w >= h) 200 else 200 - h + 1) > 200)
        }
    }

    @Test fun thePillIsAddedResizedAndTurnedIntoPoints() {
        System.setProperty("am.data", File("build/pill-data").also { it.deleteRecursively() }.absolutePath)
        runSkikoComposeUiTest(size = Size(1280f, 800f)) {
            val app = DeskAppState()
            setContent { DeskApp(app) }
            val id = app.store.create(Scene.create("Pill", 1080, 1080, 30, 0))
            runBlocking { app.openNow(id) }
            waitUntil(timeoutMillis = 30_000) { app.engine.frame != null }
            val editor = app.editor!!
            fun shot(name: String) {
                mainClock.advanceTimeBy(1500)
                Thread.sleep(700)
                mainClock.advanceTimeBy(500)
                ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", File(shots, "$name.png"))
            }
            assertEquals("Pill", ShapeCatalog.all.last().name)
            assertEquals("the old id still means the rounded rectangle", "Rounded Rectangle", ShapeCatalog.byId(".roundrect")!!.name)
            runOnIdle { editor.addShape(ShapeCatalog.all.last()); editor.panel = EditorPanel.EditShape }
            shot("edit-shape")
            runOnIdle {
                val layer = editor.selected!!
                assertEquals("Pill 1", layer.label)
                val resized = roundRectResized(layer, floatArrayOf(2f, 0.5f), floatArrayOf(1f, 1f))!!
                assertEquals(listOf(200f, 20f), resized.prop("size")!!.toList())
                assertEquals(1000f, resized.prop("cornerRadius")!![0], 0f)
                assertNotNull(layer.asPoints())
                val back = Scene.parse(editor.scene.toXml()).layers.single()
                assertEquals(".roundrect", back.shape)
                assertEquals(1000f, back.prop("cornerRadius")!![0], 0f)
                editor.panel = EditorPanel.Tools
                editor.selectedId = null
            }
            onAllNodesWithText("Shape").onFirst().performClick()
            mainClock.advanceTimeBy(600)
            onAllNodes(hasScrollToNodeAction()).filterToOne(hasAnyDescendant(hasText("Circle"))).performScrollToIndex(ShapeCatalog.all.lastIndex)
            mainClock.advanceTimeBy(300)
            onAllNodes(hasText("Pill") and hasSetTextAction().not()).onFirst().assertExists()
            shot("add-menu")
            runBlocking { app.closeEditor() }
            app.engine.close()
        }
    }
}
