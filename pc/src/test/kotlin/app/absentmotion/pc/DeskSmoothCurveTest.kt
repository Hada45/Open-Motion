package app.absentmotion.pc

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.filter
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.absentmotion.Judge
import app.absentmotion.R
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.desk.Strings
import app.absentmotion.editor.EditorPanel
import app.absentmotion.ai.AiKind
import app.absentmotion.ai.aiMarks
import app.absentmotion.model.Scene
import app.absentmotion.model.SpeedRamp
import app.absentmotion.model.curve
import app.absentmotion.model.withSpeedCurve
import app.absentmotion.pc.engine.DesktopNative
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

class DeskSmoothCurveTest {
    init { DesktopNative.hashCode() }

    @OptIn(ExperimentalTestApi::class)
    @Test fun theCurveEditorSmoothsAClipAndGivesTheCurveBack() {
        System.setProperty("am.data", File("build/smooth-curve-data").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        val shots = File("build/smooth-curve").absoluteFile.also { it.mkdirs() }
        val clip = shots.resolve("clip.mp4")
        check(ProcessBuilder(Judge.ffmpeg, "-nostdin", "-y", "-v", "error", "-f", "lavfi", "-i", "testsrc2=s=320x180:r=30:d=2", "-c:v", "libx264", "-pix_fmt", "yuv420p", clip.path).start().waitFor() == 0)
        runSkikoComposeUiTest(size = Size(1280f, 800f)) {
            val app = DeskAppState()
            setContent { DeskApp(app) }
            val scene = Scene.parse(
                """<scene width="320" height="180" fps="30" totalTime="8000"><media uri="${clip.toURI()}" width="320" height="180" fps="30.00" duration="2000000" orientation="0"/>""" +
                    """<shape id="7" label="Clip" startTime="0" endTime="2000" fillType="media" fillVideo="${clip.toURI()}" inTime="0" outTime="2000"/></scene>""",
            )
            val id = app.store.create(scene.update(7) { it.withSpeedCurve(SpeedRamp.Montage.curve) })
            runBlocking { app.openNow(id) }
            waitUntil(timeoutMillis = 30_000) { app.engine.frame != null }
            val editor = app.editor!!
            fun settle() { mainClock.advanceTimeBy(700); waitForIdle() }
            fun shot(name: String) = ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", shots.resolve("$name.png"))
            fun layer() = editor.scene.layer(7)!!
            fun smoothed() = layer().aiMarks.any { it.kind == AiKind.Smooth }
            val curve = layer().node.child("speedMap")!!.toXml()
            val length = layer().endTime
            runOnIdle { editor.selectedId = 7; editor.panel = EditorPanel.Speed }
            settle()
            if (onAllNodesWithText(Strings.get(R.string.speed_curve_reset)).fetchSemanticsNodes().isEmpty()) {
                onAllNodesWithText(Strings.get(SpeedRamp.Montage.label)).filter(hasClickAction()).onFirst().performClick()
                settle()
            }
            assertTrue(onAllNodesWithText(Strings.get(R.string.smooth_clip)).fetchSemanticsNodes().isNotEmpty())
            shot("switch")
            onAllNodes(isToggleable()).onLast().performClick()
            settle()
            waitUntil(timeoutMillis = 10_000) { onAllNodes(isDialog()).fetchSemanticsNodes().isNotEmpty() }
            shot("dialog")
            onNode(hasText(Strings.get(R.string.start)) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
            waitUntil(timeoutMillis = 120_000) { smoothed() }
            settle()
            shot("smoothed")
            assertEquals(length, layer().endTime)
            onAllNodes(isToggleable()).onLast().performClick()
            settle()
            assertFalse(smoothed())
            assertEquals(curve, layer().node.child("speedMap")!!.toXml())
            assertEquals(length, layer().endTime)
        }
    }
}
