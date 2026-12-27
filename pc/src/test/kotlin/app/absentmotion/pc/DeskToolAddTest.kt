package app.absentmotion.pc

import android.net.Uri
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.EditorState
import app.absentmotion.model.Layer
import app.absentmotion.model.PropRef
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.tools.custom.KeyChange
import app.absentmotion.ui.editor.addToolResult
import app.absentmotion.ui.editor.toolProject
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

class DeskToolAddTest {
    private var app: DeskAppState? = null

    private fun open(): EditorState {
        System.setProperty("am.data", File("build/tool-add").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        val desk = DeskAppState().also { app = it }
        val scene = Scene.parse("""<scene title="Tools" width="400" height="400" fps="30" totalTime="9999" bgcolor="#ff000000"></scene>""")
        return runBlocking { desk.openNow(desk.store.create(scene))!! }
    }

    @After fun close() {
        app?.let { runBlocking { it.closeEditor() }; it.engine.close() }
    }

    @Test fun aToolsFilesGoInAsOneUndoStepAtThePlayhead() {
        val state = open()
        val files = (1..3).map { i ->
            File("build/tool-add-in/still$i.png").also { it.parentFile.mkdirs(); ImageIO.write(BufferedImage(64, 48, BufferedImage.TYPE_INT_RGB), "png", it) }
        }
        val context = android.content.Context()
        runBlocking { state.oneStep { files.forEach { state.addToolResult(context, Uri.fromFile(it)) } } }
        assertEquals(3, state.scene.layers.size)
        assertEquals(setOf(state.scene.frameStart(state.frame)), state.scene.layers.map { it.startTime }.toSet())
        state.undo()
        assertEquals(0, state.scene.layers.size)
        assertFalse(state.canUndo)
    }

    @Test fun toolKeyframesGoInAsOneUndoStepAndLayersComeWithBounds() {
        val state = open()
        val text = Layer(XmlNode("text", mapOf("id" to "41", "startTime" to "0", "endTime" to "3000"), listOf(
            XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to "200,100,0")))),
            XmlNode("content", text = "Hi"),
        )))
        state.edit { it.add(text) }
        val before = state.scene.layers.single()
        val context = android.content.Context()
        val project = state.toolProject(context)
        val layer = project.layers().single()
        assertEquals("41", layer["id"])
        assertEquals("text", layer["kind"])
        assertEquals("Hi", layer["text"])
        assertEquals(200f, layer["x"])
        val keys = listOf(
            KeyChange(41, "location", listOf(0 to floatArrayOf(200f, 100f), 1500 to floatArrayOf(200f, 380f), 9000 to floatArrayOf(200f, 390f))),
            KeyChange(41, "rotation", listOf(0 to floatArrayOf(0f), 1500 to floatArrayOf(30f))),
            KeyChange(999, "location", listOf(0 to floatArrayOf(1f, 1f))),
        )
        runBlocking { project.commit(emptyList(), keys, emptyList()) }
        val moved = state.scene.layers.single()
        val location = moved.keyframes(PropRef.Location)
        assertEquals(listOf(0f, 0.5f, 1f), location.map { it.t })
        assertEquals(380f, moved.at(1500, 30).location[1], 0.01f)
        assertEquals(30f, moved.at(1500, 30).rotation, 0.01f)
        state.undo()
        assertEquals(before.node, state.scene.layers.single().node)
    }
}
