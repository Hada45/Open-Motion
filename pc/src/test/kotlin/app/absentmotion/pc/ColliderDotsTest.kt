package app.absentmotion.pc

import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.EditorPanel
import app.absentmotion.model.COLLIDER_EFFECT
import app.absentmotion.model.Scene
import app.absentmotion.ui.editor.shownColliders
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class ColliderDotsTest {
    @Test fun theDotsLeaveTheHandlesOfTheLayerAloneUntilTheEffectIsOpen() {
        System.setProperty("am.data", File("build/collider-dots-data").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        val app = DeskAppState()
        val id = app.store.create(Scene.parse("""<scene title="s" width="640" height="360" fps="30" totalTime="2000"><shape id="1" startTime="0" endTime="2000" s=".rect">
            <effect id="$COLLIDER_EFFECT"/><property name="size" type="vec2" value="200,200"/></shape></scene>"""))
        val state = runBlocking { app.openNow(id)!! }
        try {
            state.selectedId = 1L
            state.panel = EditorPanel.Tools
            assertEquals(emptyList<Int>(), shownColliders(state))
            state.panel = EditorPanel.Effects
            assertEquals(listOf(0), shownColliders(state))
        } finally {
            runBlocking { app.closeEditor() }
            app.engine.close()
        }
    }
}
