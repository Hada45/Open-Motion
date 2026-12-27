package app.absentmotion.pc

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.MouseButton
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.MultiSelect
import app.absentmotion.editor.split
import app.absentmotion.model.Scene
import app.absentmotion.model.TimelineTracks
import app.absentmotion.model.tracksTimeline
import app.absentmotion.model.withTracksTimeline
import app.absentmotion.ui.editor.DeskTimelineControls
import app.absentmotion.ui.editor.LocalWide
import app.absentmotion.ui.editor.ProjectSettingsPopup
import app.absentmotion.ui.editor.Timeline
import app.absentmotion.ui.home.DeskNewProject
import app.absentmotion.ui.home.NewProjectSheet
import app.absentmotion.ui.theme.Am
import java.io.File
import javax.imageio.ImageIO
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class DeskTracksTest {
    @Before @After fun reset() { DeskTimelineControls.headerDp = 180f; MultiSelect.clear() }

    private fun shape(id: Int, from: Int, to: Int, kind: String = "shape") =
        """<$kind id="$id" label="S$id" startTime="$from" endTime="$to" fillType="color" s=".rect"><fillColor value="#ff1d6bd6" /></$kind>"""

    private val clips = shape(1, 0, 999) + shape(2, 1000, 1999) + shape(3, 500, 1499) + shape(4, 0, 2999, "audio") + shape(5, 3000, 3999)

    private fun scene(body: String) = Scene.parse("""<scene title="Tracks" width="1080" height="1920" totalTime="3999" fps="30" bgcolor="#ff000000" timelineStyle="tracks">$body</scene>""")

    private fun open(name: String, scene: Scene): Pair<DeskAppState, EditorState> {
        System.setProperty("am.data", File("build/tracks-data-$name").absolutePath)
        val app = DeskAppState()
        val id = app.store.create(scene)
        return app to runBlocking { app.openNow(id)!! }
    }

    private fun ComposeUiTest.show(state: EditorState) {
        setContent { CompositionLocalProvider(LocalWide provides true) { Box(Modifier.fillMaxSize().background(Am.TimelineBg)) { Timeline(state, Modifier.fillMaxSize()) } } }
        waitForIdle()
        runOnIdle { state.selectedId = null; state.timelineZoom = 100f }
        waitForIdle()
    }

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", File("build/ui-shots/tracks").also { it.mkdirs() }.resolve("$name.png"))
    }

    private fun ComposeUiTest.count(name: String) = onAllNodesWithContentDescription(name).fetchSemanticsNodes().size

    private fun ComposeUiTest.drag(from: Offset, to: Offset) = onRoot().performMouseInput { moveTo(from); press(); moveTo(Offset((from.x + to.x) / 2, (from.y + to.y) / 2)); moveTo(to); release() }

    private fun order(state: EditorState) = state.scene.layers.map { it.id }

    @Test fun oneLinePerTrackSelectMoveAndUndo() {
        val (app, state) = open("edit", scene(clips))
        runSkikoComposeUiTest(size = Size(1280f, 400f)) {
            show(state)
            assertEquals(listOf(1, 1, 0, 1, 0), listOf("Track 1", "Track 2", "Track 3", "Audio 1", "Audio 2").map { count(it) })
            assertTrue((1..5).all { count("S$it") >= 1 })
            onRoot().performMouseInput { moveTo(Offset(350f, 87f)); press(); release() }
            runOnIdle { assertEquals(2L, state.selectedId) }
            shot("computer")
            drag(Offset(350f, 87f), Offset(400f, 87f))
            runOnIdle {
                assertEquals(1500, state.scene.layer(2)!!.startTime)
                assertEquals(1, TimelineTracks.pack(state.scene).rowOf(2))
                state.undo()
                assertEquals(1000, state.scene.layer(2)!!.startTime)
                state.selectedId = null
            }
            drag(Offset(200f, 87f), Offset(200f, 57f))
            runOnIdle {
                assertEquals(listOf(3L, 1L), order(state).filter { it in setOf(1L, 3L) })
                assertEquals(0, state.scene.layer(1)!!.startTime)
                state.undo()
                assertEquals(listOf(1L, 2L, 3L, 4L, 5L), order(state))
                state.selectedId = null
            }
            waitForIdle()
            drag(Offset(530f, 87f), Offset(380f, 87f))
            runOnIdle {
                val tracks = TimelineTracks.pack(state.scene)
                assertEquals(1500, state.scene.layer(5)!!.startTime)
                assertTrue(tracks.rowOf(5)!! < tracks.rowOf(2)!!)
                state.undo()
                state.selectedId = null
            }
            waitForIdle()
            drag(Offset(277f, 87f), Offset(247f, 87f))
            runOnIdle {
                assertTrue("end ${state.scene.layer(1)!!.endTime}", state.scene.layer(1)!!.endTime in 600..750)
                assertEquals(1000, state.scene.layer(2)!!.startTime)
                state.undo()
                assertEquals(999, state.scene.layer(1)!!.endTime)
            }
        }
        app.engine.close()
    }

    @Test fun droppingTheLastClipOfALineOntoTheOnlyOtherLine() {
        val (app, state) = open("merge", scene(shape(1, 0, 999) + shape(2, 0, 999)))
        runSkikoComposeUiTest(size = Size(1280f, 400f)) {
            show(state)
            assertEquals(2, TimelineTracks.pack(state.scene).rows.size)
            drag(Offset(230f, 57f), Offset(380f, 87f))
            waitForIdle()
            runOnIdle {
                assertEquals(1, TimelineTracks.pack(state.scene).rows.size)
                assertEquals(1500, state.scene.layer(2)!!.startTime)
                state.undo()
                assertEquals(2, TimelineTracks.pack(state.scene).rows.size)
            }
        }
        app.engine.close()
    }

    @Test fun theLineHeaderHidesLocksAndPicksItsClips() {
        val (app, state) = open("header", scene(clips))
        runSkikoComposeUiTest(size = Size(1280f, 400f)) {
            show(state)
            onRoot().performMouseInput { moveTo(Offset(17f, 87f)); press(); release() }
            runOnIdle {
                assertEquals(setOf(1L, 2L, 5L), state.scene.layers.filter { it.hidden }.map { it.id }.toSet())
                state.undo()
                assertTrue(state.scene.layers.none { it.hidden })
            }
            onRoot().performMouseInput { moveTo(Offset(150f, 87f)); press(); release() }
            runOnIdle { assertEquals(setOf(1L, 2L, 5L), MultiSelect.ids) }
            waitForIdle()
            mainClock.advanceTimeBy(500)
            onRoot().performMouseInput { moveTo(Offset(45f, 87f)); press(); release() }
            runOnIdle {
                assertEquals(setOf(1L, 2L, 5L), state.scene.layers.filter { it.locked }.map { it.id }.toSet())
                state.undo()
                MultiSelect.clear()
            }
            drag(Offset(400f, 200f), Offset(250f, 50f))
            runOnIdle { assertEquals(setOf(1L, 2L, 3L, 4L), MultiSelect.ids); MultiSelect.clear() }
            onRoot().performMouseInput { moveTo(Offset(350f, 87f)); press(MouseButton.Secondary); release(MouseButton.Secondary) }
            onNodeWithText("Delete").performClick()
            runOnIdle { assertEquals(null, state.scene.layer(2)); state.undo(); assertTrue(state.scene.layer(2) != null) }
        }
        app.engine.close()
    }

    @Test fun aSplitClipStaysOnItsLine() {
        val (app, state) = open("split", scene(clips))
        state.selectedId = 1
        state.stepTo(20)
        state.split()
        val tracks = TimelineTracks.pack(state.scene)
        assertEquals(6, state.scene.layers.size)
        assertEquals(3, tracks.rows.size)
        assertEquals(4, tracks.rows[tracks.rowOf(1)!!].layers.size)
        state.undo()
        assertEquals(5, state.scene.layers.size)
        app.engine.close()
    }

    @Test fun bigProjectsShowOnlyWhatIsVisible() {
        val body = (0 until 2000).joinToString("") { shape(1000 + it, it * 500, it * 500 + 499) } + (0 until 2000 step 4).joinToString("") { shape(5000 + it, it * 500, it * 500 + 900) }
        val (app, state) = open("big", scene(body))
        runSkikoComposeUiTest(size = Size(420f, 280f)) {
            show(state)
            assertEquals(2, TimelineTracks.pack(state.scene).rows.size)
            assertEquals(1, count("Track 2"))
            val shown = (0 until 2000).count { count("S${1000 + it}") == 1 }
            assertTrue("shown $shown", shown in 4..8)
            shot("narrow")
            runOnIdle { DeskTimelineControls.fit?.invoke() }
            waitForIdle()
            runOnIdle { state.timelineZoom = 100f }
            drag(Offset(200f, 87f), Offset(200f, 57f))
            runOnIdle { assertTrue(state.canUndo) }
        }
        app.engine.close()
    }

    @Test fun theProjectSettingsSwitchTheStyle() {
        val (app, state) = open("menu", scene(clips).withTracksTimeline(false))
        runSkikoComposeUiTest(size = Size(1280f, 800f)) {
            setContent { Box(Modifier.fillMaxSize().background(Am.TimelineBg)) { Timeline(state, Modifier.fillMaxSize()); ProjectSettingsPopup(state) {} } }
            waitForIdle()
            assertEquals(0, count("Track 1"))
            onNodeWithText("Advanced").performClick()
            waitForIdle()
            shot("settings")
            onNodeWithText("Layers").performClick()
            waitForIdle()
            onNodeWithText("Tracks").performClick()
            waitForIdle()
            runOnIdle { assertTrue(state.scene.tracksTimeline) }
            assertEquals(1, count("Track 2"))
            runOnIdle { state.undo(); assertFalse(state.scene.tracksTimeline) }
            waitForIdle()
            assertEquals(0, count("Track 1"))
        }
        app.engine.close()
    }

    @Test fun newProjectsCanStartWithTracks() {
        System.setProperty("am.data", File("build/tracks-data-new").absolutePath)
        val app = DeskAppState()
        for ((desk, w) in listOf(true to 1280, false to 400)) {
            app.settings.newProject = app.settings.newProject.copy(tracks = false)
            var made: String? = null
            runSkikoComposeUiTest(size = Size(w.toFloat(), 860f)) {
                setContent {
                    if (desk) DeskNewProject(app.store, app.settings, emptyList(), false, 0, {}) { made = it }
                    else NewProjectSheet(app.store, app.settings, emptyList(), false, 0, {}) { made = it }
                }
                waitForIdle()
                onNodeWithText("Tracks").performClick()
                mainClock.advanceTimeBy(1000)
                shot("new-project-$w")
                onAllNodesWithText("Create project", ignoreCase = true).onFirst().performClick()
                waitUntil(timeoutMillis = 10_000) { made != null }
            }
            assertTrue(app.settings.newProject.tracks)
            assertTrue(runBlocking { app.openNow(made!!)!! }.scene.tracksTimeline)
        }
        app.engine.close()
    }
}
