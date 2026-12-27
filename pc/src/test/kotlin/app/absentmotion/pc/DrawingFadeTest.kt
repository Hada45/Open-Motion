package app.absentmotion.pc

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runSkikoComposeUiTest
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.luminance
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.leaveDrawing
import app.absentmotion.editor.startFreehand
import app.absentmotion.model.Scene
import app.absentmotion.ui.theme.FadeOver
import app.absentmotion.ui.theme.OldPicture
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalTestApi::class)
class DrawingFadeTest {
    private val scene = """<scene title="Fade" width="1080" height="1080" exportWidth="1080" exportHeight="1080" precompose="dynamicResolution" bgcolor="#ffffffff" totalTime="4000" fps="30" amver="1"></scene>"""

    @Test fun theOldPictureStaysUntilTheNewPreviewHasOne() = runSkikoComposeUiTest(size = Size(200f, 200f)) {
        var screen by mutableStateOf("a")
        var arrived by mutableStateOf(false)
        val whole = Rect(0f, 0f, 200f, 200f)
        mainClock.autoAdvance = false
        setContent {
            FadeOver(screen, { OldPicture({ whole }, { arrived }) { _, alpha -> drawRect(Color.White, alpha = alpha) } }) {
                Box(Modifier.fillMaxSize().drawBehind { drawRect(if (it == "a" || arrived) Color.White else Color.Black) })
            }
        }
        fun light() = onRoot().captureToImage().toPixelMap()[100, 100].luminance()
        fun film(frames: Int) = (1..frames).map { mainClock.advanceTimeByFrame(); light() }
        film(3)
        screen = "b"
        val waiting = film(60)
        arrived = true
        val after = film(20)
        assertTrue("$waiting $after", (waiting + after).all { it > 0.99f })
    }

    @Test fun thePreviewStaysBrightWhileDrawingOpensAndCloses() {
        val app = DeskAppState()
        app.settings.apply { tutorialAsk = 0; tutorialStep = null; tutorialProject = null }
        val id = app.store.create(Scene.parse(scene))
        try {
            runSkikoComposeUiTest(size = Size(1440f, 900f)) {
                setContent { DeskApp(app) }
                runBlocking { app.openNow(id) }
                val state = app.editor!!
                fun light(): Float {
                    val at = state.previewArea.center
                    return onAllNodes(isRoot()).onLast().captureToImage().toPixelMap()[at.x.toInt(), at.y.toInt()].luminance()
                }
                waitUntil(timeoutMillis = 30_000) { state.previewArea.width > 0f && light() > 0.9f }
                mainClock.autoAdvance = false
                fun film(change: () -> Unit): List<Float> {
                    runOnUiThread(change)
                    return (0..40).map { mainClock.advanceTimeByFrame(); Thread.sleep(12); light() }
                }
                val opened = film { state.startFreehand() }
                val closed = film { state.leaveDrawing() }
                assertTrue("opened $opened", opened.all { it > 0.85f })
                assertTrue("closed $closed", closed.all { it > 0.85f })
            }
        } finally {
            app.store.delete(id)
        }
    }
}
