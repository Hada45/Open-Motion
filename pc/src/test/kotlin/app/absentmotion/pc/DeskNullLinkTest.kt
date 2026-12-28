package app.absentmotion.pc

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.EditorPanel
import app.absentmotion.model.Scene
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

@OptIn(ExperimentalTestApi::class)
class DeskNullLinkTest {
    @Test fun typedNullSettingsReachTheLinkedLayer() {
        System.setProperty("am.data", File("build/null-link-data").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        runSkikoComposeUiTest(size = Size(1280f, 800f)) {
            val app = DeskAppState()
            setContent { DeskApp(app) }
            val id = app.store.create(Scene.parse("""<scene width="1000" height="1000" fps="30" totalTime="3000" bgcolor="#ff202020"><shape id="7" parent="5" startTime="0" endTime="3000" fillType="color" s=".rect"><transform><location value="600,500,0"/></transform><property name="size" type="vec2" value="100,100"/><fillColor value="#ffff0000"/></shape><nullobj id="5" startTime="0" endTime="3000"><transform><location value="500,500,0"/></transform></nullobj></scene>"""))
            runBlocking { app.openNow(id) }
            waitUntil(timeoutMillis = 30_000) { app.engine.effects.value.definitions.isNotEmpty() && app.engine.frame != null }
            mainClock.advanceTimeBy(1000)
            val editor = app.editor!!
            fun settle() { mainClock.advanceTimeBy(700); waitForIdle() }
            fun bounds() = runBlocking { app.engine.layerBounds(7, 0)!! }
            fun type(shown: String, typed: String) {
                onAllNodes(hasText(shown) and hasClickAction()).onFirst().performMouseInput { doubleClick() }
                settle()
                onNode(hasSetTextAction() and isFocused()).performTextReplacement(typed)
                onNode(hasSetTextAction() and isFocused()).performKeyInput { pressKey(Key.Enter) }
                settle()
            }
            runOnIdle { editor.selectedId = 5; editor.panel = EditorPanel.MoveTransform }
            settle()
            val before = bounds()[0]
            type("500.00", "300")
            assertEquals(300f, editor.scene.layer(5)!!.location[0], 1e-3f)
            assertEquals(before - 200f, bounds()[0], 2f)
            runBlocking { app.closeEditor() }
        }
    }
}
