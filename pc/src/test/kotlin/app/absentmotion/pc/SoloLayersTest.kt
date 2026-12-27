package app.absentmotion.pc

import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.setRangeIn
import app.absentmotion.editor.soloActive
import app.absentmotion.editor.toggleSolo
import app.absentmotion.export.ExportMarks
import app.absentmotion.model.Scene
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SoloLayersTest {
    @Test fun soloKeepsTheOldEyesEvenWhenItMovesToAnotherLayer() {
        System.setProperty("am.data", File("build/solo-data").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        val app = DeskAppState()
        val shape = { id: Int, hidden: String -> """<shape id="$id" startTime="0" endTime="2000" s=".rect"$hidden><property name="size" type="vec2" value="80,80"/></shape>""" }
        val id = app.store.create(Scene.parse("""<scene title="s" width="640" height="360" fps="30" totalTime="2000">${shape(1, "")}${shape(2, " hidden=\"true\"")}${shape(3, "")}<embedScene id="4" startTime="0" endTime="2000"><scene title="g" width="640" height="360" fps="30" totalTime="2000">${shape(5, "")}${shape(6, " hidden=\"true\"")}</scene></embedScene></scene>"""))
        val state = runBlocking { app.openNow(id)!! }
        try {
            fun eyes() = state.scene.layers.associate { it.id to it.hidden }
            val before = eyes()
            state.toggleSolo(1)
            assertTrue(state.soloActive(1))
            assertEquals(mapOf(1L to false, 2L to true, 3L to true, 4L to true), eyes())
            state.toggleSolo(3)
            assertFalse(state.soloActive(1))
            assertEquals(mapOf(1L to true, 2L to true, 3L to false, 4L to true), eyes())
            state.toggleSolo(3)
            assertEquals(before, eyes())
            state.toggleSolo(4)
            state.enterGroup(4)
            state.toggleSolo(5)
            assertTrue(state.soloActive(5))
            state.toggleSolo(5)
            assertEquals(mapOf(5L to false, 6L to true), eyes())
            state.setRangeIn()
            assertEquals(0, ExportMarks.inMs)
            state.exitGroup()
            assertEquals(null, ExportMarks.inMs)
            assertTrue(state.soloActive(4))
            state.toggleSolo(4)
            assertEquals(before, eyes())
        } finally {
            runBlocking { app.closeEditor() }
            app.engine.close()
        }
    }
}
