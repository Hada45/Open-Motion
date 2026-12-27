package app.absentmotion.pc

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.EditorState
import app.absentmotion.model.Scene
import app.absentmotion.ui.editor.DeskWorkspace
import app.absentmotion.ui.editor.LocalEditorScope
import app.absentmotion.ui.editor.LocalTablet
import app.absentmotion.ui.editor.LocalWide
import app.absentmotion.ui.editor.WideEditorBody
import app.absentmotion.ui.editor.rememberAddLibrary
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class DeskDividerDragTest {
    private fun editor(name: String, width: Int, height: Int, content: @Composable (EditorState) -> Unit, test: ComposeUiTest.() -> Unit) {
        System.setProperty("am.data", File("build/divider-$name").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        android.content.Desk.context.getSharedPreferences("desk-workspace", android.content.Context.MODE_PRIVATE).edit().clear().apply()
        val app = DeskAppState()
        val state = runBlocking { app.openNow(app.store.create(Scene.parse(File("../testdata/scenes/styles.xml").readText())))!! }
        runSkikoComposeUiTest(size = Size(width.toFloat(), height.toFloat())) {
            setContent {
                CompositionLocalProvider(LocalWide provides true, LocalTablet provides true, LocalEditorScope provides rememberCoroutineScope()) { content(state) }
            }
            mainClock.advanceTimeBy(1500)
            test()
        }
        app.engine.close()
    }

    private fun ComposeUiTest.drag(tag: String, across: Boolean, min: Float, max: Float) {
        fun at(): Float {
            waitForIdle()
            val bounds = onNodeWithTag(tag).getUnclippedBoundsInRoot()
            return if (across) bounds.top.value else bounds.left.value
        }
        val bounds = onNodeWithTag(tag).getUnclippedBoundsInRoot()
        val grab = Offset(((bounds.left + bounds.right) / 2).value, ((bounds.top + bounds.bottom) / 2).value)
        val start = at()
        fun move(by: Int) = onRoot().performMouseInput { moveTo(if (across) grab.copy(y = grab.y + by) else grab.copy(x = grab.x + by)) }
        onRoot().performMouseInput { moveTo(grab); press() }
        val path = (0..2000 step 23) + (2000 downTo -2000 step 23) + (-2000..0 step 23) + listOf(0)
        for (by in path) {
            move(by)
            assertEquals("$tag at $by", (start + by).coerceIn(min, max), at(), 1.5f)
        }
        move(2000)
        val held = at()
        onRoot().performMouseInput { release() }
        mainClock.advanceTimeBy(1000)
        assertEquals("$tag after letting go", held, at(), 0f)
    }

    private fun desk(width: Int, height: Int, library: Float, libraryMax: Float, inspectorMax: Float) {
        val timelineMin = height - height * .6f - 7f
        val timelineMax = height - 180f - 7f
        val libraryEdge = 56f + 28f
        fun check(name: String, tag: String, across: Boolean, min: Float, max: Float) =
            editor("$name-$width", width, height, { DeskWorkspace(it, {}, rememberAddLibrary(false)) }) { drag(tag, across, min, max) }
        check("library", "divider-true-1", false, libraryEdge + 212f, libraryEdge + libraryMax)
        check("inspector", "divider-true--1", false, width - 7f - inspectorMax, width - 7f - 384f)
        check("timeline", "divider-false--1", true, timelineMin, timelineMax)
    }

    @Test fun wideWindowDividersStopAtTheirLimits() = desk(1280, 800, 300f, 440f, 560f)

    @Test fun narrowWindowDividersStopAtTheirLimits() = desk(1100, 700, 282f, 282f, 400f)

    private fun rail(width: Int, height: Int, timeline: Float, dock: Float) {
        val line = height - dock - 46f
        editor("rail-$width", width, height, { WideEditorBody(it, {}, rememberAddLibrary(false)) }) {
            val top = onNodeWithTag("divider-rail").getUnclippedBoundsInRoot().top
            assertEquals((line - timeline).dp.value, top.value, 1.5f)
            drag("divider-rail", true, line - (height - dock - 160f), line - 136f)
        }
    }

    @Test fun sidewaysRailTimelineStopsAtItsLimits() = rail(1000, 600, 252f, 0f)

    @Test fun uprightRailTimelineStopsAtItsLimits() = rail(800, 1280, 320f, 357.6f)
}
