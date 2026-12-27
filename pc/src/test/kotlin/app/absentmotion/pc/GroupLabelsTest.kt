package app.absentmotion.pc

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.groupAsFrames
import app.absentmotion.editor.withPickedFrame
import app.absentmotion.editor.withPickedLabel
import app.absentmotion.model.FrameRef
import app.absentmotion.model.LabelPlay
import app.absentmotion.model.Scene
import app.absentmotion.model.frameCount
import app.absentmotion.model.frameLabels
import app.absentmotion.model.shownFrame
import app.absentmotion.model.keyframes
import app.absentmotion.pc.engine.DesktopEngine
import app.absentmotion.editor.EditorPanel
import app.absentmotion.desk.DeskApp
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

@OptIn(ExperimentalTestApi::class)
class GroupLabelsTest {
    private val colours = listOf(0xFF0000, 0x00FF00, 0x0000FF, 0xFFFF00, 0xFF00FF, 0x00FFFF, 0xFFFFFF, 0x808080)
    private fun scene(): Scene {
        val frames = colours.mapIndexed { i, c -> """<shape id="${i + 10}" startTime="${i * 100}" endTime="${i * 100 + 99}" s=".rect" fillType="color"><transform><location value="100,100,0"/></transform><fillColor value="#ff%06x"/><property name="size" type="vec2" value="${40 + i * 7},80"/></shape>""".format(c) }.joinToString("")
        return Scene.parse("""<scene title="s" width="200" height="200" fps="20" totalTime="3000" bgcolor="#ff000000"><embedScene id="1" label="Hero" startTime="0" endTime="3000"><transform><location value="100,100,0"/></transform><scene width="200" height="200" fps="10" totalTime="799"><bookmark t="200" name="Walk"/><bookmark t="500"/><bookmark t="600" name="Sit"/>$frames</scene></embedScene></scene>""")
    }
    private fun middle(frame: Int) = (2 * frame + 1) * 500 / 20

    @Test fun aNamedPartLoopsOrPlaysOnceAndTheEngineAgrees() {
        val start = scene()
        assertEquals(listOf("Walk" to 2, "Sit" to 6), start.layers.single().nested!!.frameLabels.map { it.name to it.from })
        val picked = start.update(1, middle(0)) { it.withPickedLabel(2, LabelPlay.Loop) }
            .update(1, middle(20)) { it.copy(node = it.node.withChild("frame", it.node.child("frame")!!.let { f -> f })) }
        val loop = picked.layers.single()
        assertEquals(listOf(2, 2, 3, 3, 4, 4, 2, 2, 3), (0..8).map { loop.shownFrame(middle(it).toDouble(), 20) })
        val once = start.update(1, middle(0)) { it.withPickedLabel(6, LabelPlay.Once) }
        assertEquals(listOf(6, 6, 7, 7, 7, 7), (0..5).map { once.layers.single().shownFrame(middle(it).toDouble(), 20) })
        val keyed = Scene.parse(start.toXml().replace("<embedScene id=\"1\"", "<embedScene id=\"1\"").replace("</embedScene>", """<frame><kf t="0" v="2,1"/><kf t="0.333333" v="6,2" e="step 1 0"/><kf t="0.666667" v="1" e="step 1 0"/></frame></embedScene>"""))
        val layer = keyed.layers.single()
        assertEquals(listOf(2, 4, 2, 6, 7, 7, 1, 1), listOf(0, 4, 6, 20, 22, 39, 40, 59).map { layer.shownFrame(middle(it).toDouble(), 20) })
        val single = keyed.update(1, middle(20)) { it.withPickedFrame(5) }.layers.single()
        assertEquals(listOf(2, 5, 5, 1), listOf(0, 20, 39, 40).map { single.shownFrame(middle(it).toDouble(), 20) })
        val root = File("..").canonicalFile
        DesktopEngine(root.resolve("shared/assets"), root).use { engine ->
            for (s in listOf(picked, once, keyed)) {
                engine.setScene(s, null)
                for (f in 0..59) assertEquals("frame $f", colours[s.layers.single().shownFrame(middle(f).toDouble(), 20)], engine.render(middle(f), 200, 200).getRGB(100, 100) and 0xFFFFFF)
            }
        }
    }

    @Test fun theFramePanelShowsPicturesAndPlaysAPart() {
        System.setProperty("am.data", File("build/group-labels-data").also { it.deleteRecursively() }.absolutePath)
        runSkikoComposeUiTest(size = Size(1280f, 800f)) {
            val app = DeskAppState()
            setContent { DeskApp(app) }
            val id = app.store.create(scene())
            runBlocking { app.openNow(id) }
            waitUntil(timeoutMillis = 30_000) { app.engine.frame != null }
            val editor = app.editor!!
            runOnIdle { editor.selectedId = 1; editor.frame = 0; editor.panel = EditorPanel.Frame }
            mainClock.advanceTimeBy(600)
            onNodeWithText("Walk").performClick()
            mainClock.advanceTimeBy(300)
            assertEquals(listOf("2.000000,1.000000"), listOfNotNull(editor.selected!!.element(FrameRef)?.get("value")) + editor.selected!!.keyframes(FrameRef).map { it.v })
            onNodeWithText("Play once").performClick()
            mainClock.advanceTimeBy(300)
            assertEquals("2.000000,2.000000", editor.selected!!.element(FrameRef)?.get("value") ?: editor.selected!!.keyframes(FrameRef).first().v)
            onNodeWithText("3 / 8").assertExists()
            runBlocking { kotlinx.coroutines.delay(1500) }
            mainClock.advanceTimeBy(600)
            File("build/frame-panel.png").writeBytes(Image.makeFromBitmap(onAllNodes(isRoot()).onFirst().captureToImage().asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    @Test fun chosenLayersBecomeTheFramesOfOneGroup() {
        System.setProperty("am.data", File("build/group-frames-data").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        val app = DeskAppState()
        val shape = { id: Int, x: Int -> """<shape id="$id" startTime="0" endTime="1999" s=".rect"><transform><location value="$x,100,0"/></transform><property name="size" type="vec2" value="40,40"/></shape>""" }
        val id = app.store.create(Scene.parse("""<scene title="s" width="200" height="200" fps="25" totalTime="2000">${shape(1, 50)}${shape(2, 100)}${shape(3, 150)}</scene>"""))
        val state = runBlocking { app.openNow(id)!! }
        try {
            runBlocking { state.groupAsFrames(setOf(1, 2, 3)) }
            val group = state.scene.layers.single()
            assertEquals(3, group.nested!!.frameCount)
            assertEquals(listOf(0 to 39, 40 to 79, 80 to 119), group.nested!!.layers.map { it.startTime to it.endTime })
            assertEquals(0 to 1999, group.startTime to group.endTime)
            assertEquals(0, group.shownFrame(1000.0, 25))
            assertEquals(EditorPanel.Frame, state.panel)
            state.undo()
            assertEquals(3, state.scene.layers.size)
        } finally {
            runBlocking { app.closeEditor() }
            app.engine.close()
        }
    }
}
