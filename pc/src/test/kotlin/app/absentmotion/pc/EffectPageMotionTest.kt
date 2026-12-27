package app.absentmotion.pc

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.absentmotion.desk.DeskAppState
import app.absentmotion.model.Scene
import app.absentmotion.ui.editor.effects.EffectBrowser
import app.absentmotion.ui.editor.effects.EffectPage
import app.absentmotion.ui.editor.effects.settingNames
import app.absentmotion.ui.editor.effects.similar
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

@OptIn(ExperimentalTestApi::class)
class EffectPageMotionTest {
    @Test fun goingBackSlidesThePageOut() {
        val desk = DeskAppState()
        val id = desk.store.create(Scene.parse(File("../testdata/scenes/styles.xml").readText()))
        val state = runBlocking { desk.openNow(id)!! }
        state.selectedId = state.scene.layers.first().id
        runSkikoComposeUiTest(size = Size(400f, 860f)) {
            setContent { EffectBrowser(state) }
            waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Recommended").fetchSemanticsNodes().isNotEmpty() }
            onAllNodesWithText("Glow").onFirst().performTouchInput { longClick() }
            waitForIdle()
            onNodeWithContentDescription("Back").assertExists()
            mainClock.autoAdvance = false
            onNodeWithContentDescription("Back").performClick()
            val seen = (0..20).map {
                mainClock.advanceTimeByFrame()
                onAllNodesWithText("Help for this effect").fetchSemanticsNodes().firstOrNull()?.positionInRoot?.x
            }
            assertTrue("$seen", seen.filterNotNull().distinct().size > 5)
        }
    }

    @Test fun thePageMovesAndKeepsItsControls() {
        val desk = DeskAppState()
        val id = desk.store.create(Scene.parse(File("../testdata/scenes/styles.xml").readText()))
        val state = runBlocking { desk.openNow(id)!! }
        state.selectedId = state.scene.layers.first().id
        val catalog = runBlocking { state.engine.effects.first { it.definitions.isNotEmpty() } }
        val effect = catalog.definitions.first { it.key == "metaballs" }
        assertTrue(catalog.bytes(effect.loop) != null)
        assertTrue(effect.settingNames().isNotEmpty())
        assertTrue(catalog.similar(effect).let { near -> near.isNotEmpty() && near.none { it.id == effect.id } && near.all { it.category == effect.category || effect.category in it.alsoIn } })
        val added = mutableListOf<String>()
        runSkikoComposeUiTest(size = Size(400f, 860f)) {
            setContent {
                EffectPage(catalog, effect, true, true, false, { added += "star" }, { false }, {}, { added += "help" }, { added += "add" }) { added += it.key }
            }
            waitForIdle()
            onNodeWithText("Help for this effect").performClick()
            onNodeWithText("+ Standard Settings").performClick()
            onNodeWithContentDescription("Favorite").performClick()
            assertEquals(listOf("help", "add", "star"), added)
            fun picture() = captureToImage().toPixelMap(40, 60, 320, 300).buffer
            val first = picture()
            waitUntil(timeoutMillis = 10_000) { !picture().contentEquals(first) }
            System.getenv("PAGE_SHOT")?.let { File(it).writeBytes(org.jetbrains.skia.Image.makeFromBitmap(captureToImage().asSkiaBitmap()).encodeToData()!!.bytes) }
        }
    }

    @Test fun noElvisWhenInTheInterface() {
        val hits = File("../shared/kotlin/app/absentmotion/ui").walk().filter { it.extension == "kt" }
            .filter { Regex("""\?:\s*when\b""").containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertTrue("write these as one when, Compose rebuilds everything below them otherwise: $hits", hits.isEmpty())
    }
}
