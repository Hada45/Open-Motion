package app.absentmotion.pc

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.model.Scene
import app.absentmotion.model.imageUris
import app.absentmotion.model.mapMediaUris
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class DepthLightTest {
    @Test
    fun lightOptionsEditAndUndo() {
        System.setProperty("am.data", File("build/depth-light-test").also { it.mkdirs() }.absolutePath)
        runSkikoComposeUiTest(size = Size(1280f, 800f)) {
            val app = DeskAppState()
            setContent { DeskApp(app) }
            val project = Scene.create("Depth", 400, 400, 30, 0)
            runBlocking { app.openNow(app.store.create(project)) }
            waitUntil(timeoutMillis = 30_000) { app.editor != null }
            val editor = app.editor!!
            mainClock.advanceTimeBy(500)
            onNodeWithText("Objects").performClick()
            mainClock.advanceTimeBy(500)
            onNodeWithText("Light").performClick()
            mainClock.advanceTimeBy(500)
            onNodeWithText("Light options").performClick()
            mainClock.advanceTimeBy(500)
            onNodeWithText("Point").performClick()
            onNodeWithText("Strength").assertDoesNotExist()
            assertEquals(null, editor.selected!!.node["shadows"])
            onNode(isToggleable() and hasAnySibling(hasText("Shadows"))).performClick()
            mainClock.advanceTimeBy(500)
            onNodeWithText("Strength").assertExists()
            onNodeWithText("Softness").assertExists()
            runOnIdle { assertEquals("true", editor.selected!!.node["shadows"]) }
            onNodeWithText("Photo").performClick()
            mainClock.advanceTimeBy(500)
            onNodeWithText("Choose a photo").assertExists()
            onNodeWithText("Rotation").assertExists()
            onNodeWithText("Shadows").assertDoesNotExist()
            onNodeWithText("Color").assertDoesNotExist()
            onNodeWithText("Ambient").performClick()
            mainClock.advanceTimeBy(500)
            onNodeWithText("Choose a photo").assertDoesNotExist()
            onNodeWithText("Shadows").assertDoesNotExist()
            onNodeWithText("Strength").assertDoesNotExist()
            onNodeWithText("Point").performClick()
            mainClock.advanceTimeBy(500)
            onNode(isToggleable() and hasAnySibling(hasText("Shadows"))).performClick()
            mainClock.advanceTimeBy(500)
            onNodeWithText("Strength").assertDoesNotExist()
            runOnIdle {
                assertEquals(null, editor.selected!!.node["shadows"])
                repeat(5) { editor.undo() }
                assertEquals("point", editor.selected!!.node["type"])
                assertTrue(editor.selected!!.propText("intensity") != null)
                assertTrue(editor.selected!!.propText("falloff") != null)
                editor.undo()
                assertEquals("directional", editor.selected!!.node["type"])
                editor.undo()
                assertFalse(editor.scene.layers.any { it.kind == "light" })
            }
        }
    }

    @Test
    fun thePhotoOfALightBelongsToTheProject() {
        val scene = Scene.parse("""<scene title="p" width="100" height="100" fps="30" totalTime="1000"><light id="1" type="photo" startTime="0" endTime="999" fillType="media" fillImage="file:///a/room.jpg"/></scene>""")
        assertEquals(setOf("file:///a/room.jpg"), scene.node.imageUris())
        assertEquals("file:///b/room.jpg", scene.node.mapMediaUris { it.replace("/a/", "/b/") }.children.single { it.name == "light" }["fillImage"])
    }
}
