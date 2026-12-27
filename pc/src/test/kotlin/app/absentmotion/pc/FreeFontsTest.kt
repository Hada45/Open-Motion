package app.absentmotion.pc

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.*
import app.absentmotion.fonts.DaFontItem
import app.absentmotion.fonts.DaFontPage
import app.absentmotion.fonts.FontLibrary
import app.absentmotion.fonts.GoogleFamily
import app.absentmotion.platform.Context
import app.absentmotion.ui.editor.FontBrowser
import app.absentmotion.ui.editor.LocalWide
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Palette
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class, InternalTestApi::class, androidx.compose.ui.InternalComposeUiApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class FreeFontsTest {
    init { System.setProperty("am.data", File("build/free-font-data").absolutePath) }
    private val shots = File("build/ui-shots/free-fonts").also { it.mkdirs() }
    private val google = listOf(GoogleFamily("Lobster", 3, setOf(400), emptySet()))

    private fun panel(name: String, w: Int, h: Int, wide: Boolean, pages: suspend (String?, Int) -> DaFontPage, check: ComposeUiTest.() -> Unit) =
        runInternalSkikoComposeUiTest(width = w, height = h, coroutineDispatcher = StandardTestDispatcher()) {
            val library = FontLibrary(Context())
            setContent {
                CompositionLocalProvider(LocalWide provides wide) {
                    Box(Modifier.fillMaxSize().background(Am.HomeBg)) { FontBrowser(library, {}, {}, { google }, emptyList(), daFontPages = pages) }
                }
            }
            waitUntil(timeoutMillis = 30_000) {
                if (onAllNodesWithText("Find more fonts on DaFont").fetchSemanticsNodes().isEmpty()) onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Find more fonts on DaFont"))
                onNodeWithText("Find more fonts on DaFont").performClick()
                mainClock.advanceTimeBy(1000)
                waitForIdle()
                onAllNodesWithText("Open on dafont.com").fetchSemanticsNodes().isNotEmpty()
            }
            check()
            mainClock.advanceTimeBy(1000)
            ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", File(shots, "$name.png"))
        }

    private fun ComposeUiTest.seen(text: String) =
        waitUntil(timeoutMillis = 30_000) { mainClock.advanceTimeBy(200); waitForIdle(); onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test fun freeFontsAreListedOnlyWhenDaFontGivesNothing() {
        for ((size, w, h) in listOf(Triple("phone", 360, 740), Triple("desktop", 1280, 800))) for (light in listOf(false, true)) {
            val look = size + if (light) "-light" else "-dark"
            Am.palette = if (light) Palette.Daylight else Palette.AbsentMotion
            try {
                panel("failed-$look", w, h, size == "desktop", { _, _ -> throw IOException() }) {
                    seen("Free fonts from other sources")
                    onNodeWithText("Couldn't load fonts from DaFont.", substring = true).assertExists()
                    seen("Absans")
                }
                panel("works-$look", w, h, size == "desktop", { _, _ -> DaFontPage(listOf(DaFontItem("Some Font", "Somebody", "Free", "some_font", null)), false) }) {
                    seen("Some Font")
                    onAllNodesWithText("Free fonts from other sources").assertCountEquals(0)
                    onAllNodesWithText("Absans").assertCountEquals(0)
                }
            } finally { Am.palette = Palette.AbsentMotion }
        }
        panel("nothing", 360, 740, false, { _, _ -> DaFontPage(emptyList(), false) }) {
            seen("No fonts found")
            seen("Free fonts from other sources")
        }
    }

    @Test fun theLastRowOpensOnlineFonts() = runInternalSkikoComposeUiTest(width = 360, height = 740, coroutineDispatcher = StandardTestDispatcher()) {
        val library = FontLibrary(Context())
        val opened = mutableListOf<String>()
        val links = object : UriHandler { override fun openUri(uri: String) { opened += uri } }
        setContent {
            CompositionLocalProvider(LocalWide provides false, LocalUriHandler provides links) {
                Box(Modifier.fillMaxSize().background(Am.HomeBg)) { FontBrowser(library, {}, {}, { google }, emptyList(), daFontPages = { _, _ -> DaFontPage(emptyList(), false) }) }
            }
        }
        val grid = onNode(hasScrollToNodeAction())
        grid.performScrollToNode(hasText("More fonts on online-fonts.com"))
        val row = onNodeWithText("More fonts on online-fonts.com")
        val top = row.fetchSemanticsNode().boundsInRoot.top
        for (above in listOf("Find more fonts on DaFont", "Open fonts")) onAllNodesWithText(above).fetchSemanticsNodes().forEach { assertTrue(it.boundsInRoot.top < top) }
        grid.performTouchInput { swipeUp() }
        waitForIdle()
        assertEquals(grid.fetchSemanticsNode().boundsInRoot.bottom, row.fetchSemanticsNode().boundsInRoot.bottom, 1f)
        ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", File(shots, "online-fonts.png"))
        row.performClick()
        assertEquals(listOf("https://online-fonts.com/"), opened)
        grid.performScrollToNode(hasText("Find more fonts on DaFont"))
        onNodeWithText("Find more fonts on DaFont").performClick()
        seen("No fonts found")
        onAllNodesWithText("More fonts on online-fonts.com").onLast().performClick()
        assertEquals(List(2) { "https://online-fonts.com/" }, opened)
    }

    @Test fun theOpenFontsStandAfterTheDaFontRowAndAreFoundBySearch() {
        for ((size, w, h) in listOf(Triple("phone", 360, 740), Triple("desktop", 1280, 800))) for (light in listOf(false, true)) {
            Am.palette = if (light) Palette.Daylight else Palette.AbsentMotion
            try {
                runInternalSkikoComposeUiTest(width = w, height = h, coroutineDispatcher = StandardTestDispatcher()) {
                    val library = FontLibrary(Context())
                    setContent {
                        CompositionLocalProvider(LocalWide provides (size == "desktop")) {
                            Box(Modifier.fillMaxSize().background(Am.HomeBg)) { FontBrowser(library, {}, {}, { google }, emptyList()) }
                        }
                    }
                    val grid = onNode(hasScrollToNodeAction())
                    grid.performScrollToNode(hasText("Open fonts"))
                    grid.performScrollToNode(hasText("Absans Regular"))
                    ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", File(shots, "section-$size${if (light) "-light" else "-dark"}.png"))
                    onNodeWithContentDescription("Search").performClick()
                    onNode(hasSetTextAction()).performTextInput("coconat")
                    seen("Coconat Regular")
                    onAllNodesWithText("Absans Regular").assertCountEquals(0)
                    onNodeWithText("Find more fonts on DaFont").assertExists()
                }
            } finally { Am.palette = Palette.AbsentMotion }
        }
    }
}
