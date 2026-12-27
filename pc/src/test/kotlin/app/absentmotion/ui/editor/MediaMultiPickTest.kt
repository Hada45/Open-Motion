package app.absentmotion.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.desk.DeskBack
import app.absentmotion.desk.DeskLibrary
import app.absentmotion.editor.EditorState
import app.absentmotion.model.Scene
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class MediaMultiPickTest {
    private fun picture(file: File, color: Color, minutesAgo: Int) {
        val image = BufferedImage(480, 360, BufferedImage.TYPE_INT_RGB)
        image.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
            this.color = color
            fillRect(0, 0, 480, 360)
            this.color = Color.WHITE
            font = Font(Font.SANS_SERIF, Font.BOLD, 96)
            drawString(file.nameWithoutExtension, 40, 220)
            dispose()
        }
        ImageIO.write(image, "png", file)
        file.setLastModified(System.currentTimeMillis() - minutesAgo * 60_000L)
    }

    private fun sheet(tablet: Boolean = false, density: Float = 1f, browser: Size? = null, block: ComposeUiTest.(EditorState) -> Unit) {
        System.setProperty("am.data", File("build/multipick-data").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        val home = File("build/multipick-home").absoluteFile.also { it.deleteRecursively() }
        val trip = File(home, "Pictures/Trip").also { it.mkdirs() }
        val park = File(home, "Pictures/Park").also { it.mkdirs() }
        val movies = File(home, "Movies").also { it.mkdirs() }
        picture(File(trip, "Sun.png"), Color(0xE0, 0x8A, 0x1E), 1)
        picture(File(trip, "Moon.png"), Color(0x3A, 0x4A, 0x8C), 2)
        File("../testdata/media/test-video.mp4").copyTo(File(movies, "Waves.mp4")).setLastModified(System.currentTimeMillis() - 3 * 60_000L)
        picture(File(park, "Leaf.png"), Color(0x2E, 0x8B, 0x57), 4)
        picture(File(park, "Rose.png"), Color(0xB0, 0x30, 0x60), 5)
        val app = DeskAppState()
        val id = app.store.create(Scene.parse("""<scene title="Pick" width="1080" height="1920" fps="30" totalTime="5000"></scene>"""))
        val state = runBlocking { app.openNow(id)!! }
        DeskLibrary.link(File(home, "Pictures"))
        DeskLibrary.link(movies)
        state.addOpen = true
        val width = browser?.width ?: if (tablet) 404f else 390f
        val height = browser?.height ?: if (tablet) 700f else 244f
        state.mediaBrowserOpen = browser != null
        try {
            runSkikoComposeUiTest(size = Size(width * density, height * density), density = Density(density)) {
                setContent {
                    CompositionLocalProvider(LocalEditorScope provides rememberCoroutineScope()) {
                        val library = rememberAddLibrary(false)
                        Box(Modifier.fillMaxSize().background(Am.Panel)) {
                            if (state.mediaBrowserOpen) MediaBrowser(state, library)
                            else if (state.addOpen && tablet) AddPopup(state, library = library) { content, rail ->
                                Row(Modifier.fillMaxSize()) {
                                    Box(Modifier.width(340.dp).fillMaxHeight()) { content() }
                                    Box(Modifier.width(SideRailWidth).fillMaxHeight()) { rail() }
                                }
                            }
                            else if (state.addOpen) AddPopup(state, Modifier.fillMaxWidth().height(AddPopupHeight), library)
                        }
                    }
                }
                if (browser != null) {
                    waitUntil(timeoutMillis = 30_000) { onAllNodesWithContentDescription("Rose.png").fetchSemanticsNodes().isNotEmpty() }
                    block(state)
                    return@runSkikoComposeUiTest
                }
                onAllNodesWithText("Media", substring = false).filter(hasClickAction()).onFirst().performClick()
                waitUntil(timeoutMillis = 30_000) { runCatching { grid().performScrollToNode(hasContentDescription("Rose.png")) }.isSuccess }
                grid().performScrollToNode(hasContentDescription("Sun.png"))
                mainClock.advanceTimeBy(1000)
                block(state)
            }
        } finally {
            runBlocking { app.closeEditor() }
            app.engine.close()
        }
    }

    private fun ComposeUiTest.grid() = onNode(hasScrollToIndexAction() and hasAnyDescendant(
        listOf("View All", "Sun.png", "Moon.png", "Waves.mp4", "Leaf.png", "Rose.png").map { hasContentDescription(it) }.reduce { a, b -> a or b }))

    private fun ComposeUiTest.tile(name: String): SemanticsNodeInteraction {
        grid().performScrollToNode(hasContentDescription(name))
        return onNodeWithContentDescription(name)
    }

    private fun ComposeUiTest.album(name: String) {
        grid().performScrollToIndex(0)
        mainClock.advanceTimeBy(300)
        onAllNodes(hasText(name, substring = false) and hasClickAction()).onFirst().performClick()
        mainClock.advanceTimeBy(500)
    }

    private fun ComposeUiTest.choose(name: String) {
        onAllNodes(hasText(name, substring = false) and hasClickAction()).onLast().performClick()
        mainClock.advanceTimeBy(500)
    }

    private fun ComposeUiTest.added(state: EditorState, count: Int) {
        waitUntil(timeoutMillis = 30_000) { state.scene.layers.size == count && !state.addingMedia }
        mainClock.advanceTimeBy(500)
    }

    private fun EditorState.labels() = scene.layers.map { it.label.substringBeforeLast('.') }

    private fun ComposeUiTest.shot(name: String) {
        val dir = File("build/media-multipick-shots").also { it.mkdirs() }
        waitForIdle()
        ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", dir.resolve(name))
    }

    @Test fun aPlainTapStillAddsOneItemAndClosesTheSheet() = sheet { state ->
        tile("Moon.png").performClick()
        added(state, 1)
        assertEquals(listOf("Moon"), state.labels())
        assertFalse(state.addOpen)
    }

    @Test fun longPressPicksInOrderTapsToggleAndAddKeepsThatOrder() = sheet { state ->
        tile("Sun.png").performTouchInput { longClick() }
        mainClock.advanceTimeBy(500)
        tile("Sun.png").assert(hasText("1")).assertIsSelected()
        onNodeWithText("Add (1)").assertExists()
        tile("Moon.png").performClick()
        tile("Waves.mp4").performClick()
        tile("Moon.png").performClick()
        tile("Leaf.png").performClick()
        mainClock.advanceTimeBy(500)
        tile("Moon.png").assert(hasText("1").not() and hasText("2").not() and hasText("3").not())
        tile("Waves.mp4").assert(hasText("2"))
        tile("Leaf.png").assert(hasText("3"))
        assertTrue(state.addOpen)
        assertEquals(0, state.scene.layers.size)
        onAllNodesWithText("Audio", substring = false).filter(hasClickAction()).onFirst().performClick()
        mainClock.advanceTimeBy(800)
        tile("Leaf.png").assert(hasText("3"))
        onNodeWithText("Add (3)").performClick()
        added(state, 3)
        assertEquals(listOf("Sun", "Waves", "Leaf"), state.labels())
        assertFalse(state.addOpen)
    }

    @Test fun selectionSurvivesAlbumsAndBackOrCloseClearsItFirst() = sheet { state ->
        tile("Sun.png").performTouchInput { longClick() }
        album("All")
        choose("Park")
        onNodeWithContentDescription("Sun.png").assertDoesNotExist()
        tile("Rose.png").performClick()
        onNodeWithText("Add (2)").assertExists()
        album("Park")
        choose("All")
        tile("Sun.png").assert(hasText("1"))
        tile("Rose.png").assert(hasText("2"))
        runOnIdle { DeskBack.back() }
        mainClock.advanceTimeBy(800)
        onNodeWithText("Add (2)").assertDoesNotExist()
        tile("Sun.png").assert(hasText("1").not())
        assertTrue(state.addOpen)
        tile("Leaf.png").performTouchInput { longClick() }
        onNodeWithText("Add (1)").assertExists()
        onNodeWithContentDescription("Cancel selection").performClick()
        mainClock.advanceTimeBy(800)
        onNodeWithText("Add (1)").assertDoesNotExist()
        assertTrue(state.addOpen)
        assertEquals(0, state.scene.layers.size)
        tile("Rose.png").performClick()
        added(state, 1)
        assertEquals(listOf("Rose"), state.labels())
    }

    @Test fun phoneShots() = sheet(density = 2.5f) { state ->
        grid().performScrollToIndex(3)
        mainClock.advanceTimeBy(500)
        shot("phone-1-media-tab.png")
        tile("Sun.png").performTouchInput { longClick() }
        mainClock.advanceTimeBy(800)
        if (state.addOpen) {
            grid().performScrollToIndex(3)
            mainClock.advanceTimeBy(500)
            shot("phone-2-long-press.png")
            tile("Waves.mp4").performClick()
            tile("Leaf.png").performClick()
            grid().performScrollToIndex(3)
            mainClock.advanceTimeBy(800)
            shot("phone-3-three-picked.png")
            onNodeWithText("Add (3)").performClick()
            added(state, 3)
        } else added(state, 1)
        println("MULTIPICK layers=" + state.labels())
    }

    @Test fun tabletShots() = sheet(tablet = true, density = 2f) { state ->
        tile("Sun.png").performTouchInput { longClick() }
        mainClock.advanceTimeBy(500)
        if (state.addOpen) {
            tile("Rose.png").performClick()
            tile("Moon.png").performClick()
            grid().performScrollToIndex(0)
            mainClock.advanceTimeBy(800)
        }
        shot("tablet-picked.png")
    }

    private fun ComposeUiTest.names() = onAllNodes(hasContentDescription(".", substring = true) and hasClickAction()).fetchSemanticsNodes()
        .map { it.config[androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].first() }

    private fun ComposeUiTest.press(text: String) {
        onAllNodes(hasText(text, substring = false) and hasClickAction()).onLast().performClick()
        mainClock.advanceTimeBy(600)
        waitForIdle()
    }

    @Test fun theBrowserSortsFiltersPreviewsAndAddsOnlyTheChosenPart() = sheet(browser = Size(400f, 860f)) { state ->
        assertEquals(listOf("Sun.png", "Moon.png", "Waves.mp4", "Leaf.png", "Rose.png"), names())
        press("Newest first")
        press("Name")
        assertEquals(listOf("Leaf.png", "Moon.png", "Rose.png", "Sun.png", "Waves.mp4"), names())
        press("Videos")
        assertEquals(listOf("Waves.mp4"), names())
        tile("Waves.mp4").performClick()
        waitForIdle()
        onNodeWithContentDescription("Part to add").performTouchInput { down(centerLeft.copy(x = 14f)); moveTo(center); up() }
        mainClock.advanceTimeBy(600)
        shot("browser-video.png")
        press("Photos")
        tile("Rose.png").performClick()
        mainClock.advanceTimeBy(800)
        shot("browser-photo.png")
        press("Add (2)")
        added(state, 2)
        assertFalse(state.mediaBrowserOpen)
        val clip = state.scene.layers.first { it.mediaFill?.video == true }
        val from = clip.node["inTime"]!!.toInt()
        val to = clip.node["outTime"]!!.toInt()
        assertTrue("from $from to $to", from in 100 until to)
        assertEquals((to - from).toFloat(), (clip.endTime - clip.startTime).toFloat(), 40f)
        assertEquals(state.scene.frameStart(state.frame), clip.startTime)
        state.store.save(state.projectId, state.scene.toXml())
        assertEquals(setOf("Waves", "Rose"), state.store.usedMedia(android.content.Desk.context).map { it.name.substringBeforeLast('.') }.toSet())
    }

    @Test fun theBrowserOnAWideScreenShowsThePictureBesideTheList() = sheet(browser = Size(1200f, 750f)) { state ->
        tile("Moon.png").performClick()
        mainClock.advanceTimeBy(800)
        waitForIdle()
        shot("browser-wide.png")
        press("Used Before")
        assertEquals(0, state.scene.layers.size)
        shot("browser-used.png")
    }
}
