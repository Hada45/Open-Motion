package app.absentmotion.pc

import android.net.Uri
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.absentmotion.R
import app.absentmotion.ai.AiSmooth
import app.absentmotion.ai.SlowmoModel
import app.absentmotion.ai.SlowmoOptions
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.desk.DeskKeys
import app.absentmotion.desk.DeskProbe
import app.absentmotion.desk.DeskShortcuts
import app.absentmotion.desk.Strings
import app.absentmotion.editor.MultiSelect
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.ui.home.SlowmoSource
import app.absentmotion.ui.home.SmoothSlowmoScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO

@OptIn(ExperimentalTestApi::class)
class SmoothSlowmoUiTest {
    @Test fun quickEffectsFindsSmoothSlowmoByTwixtorAliasAndShowsBeforeAfterButtons() {
        val dir = File("build/smooth-slowmo-ui-data").also { it.deleteRecursively(); it.mkdirs() }
        System.setProperty("am.data", dir.absolutePath)
        DeskShortcuts.reload()
        val sample = File("build/smooth-slowmo-ui-clip.mp4").absoluteFile
        val proc = ProcessBuilder(
            app.absentmotion.Judge.ffmpeg, "-nostdin", "-v", "error", "-y",
            "-i", File("../testdata/media/test-video.mp4").path,
            "-t", "0.3", "-vf", "scale=160:90,fps=10", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-an", sample.path,
        ).start()
        check(proc.waitFor() == 0)
        val info = DeskProbe.of(sample).streams.first { it.type == "video" }
        val uri = Uri.fromFile(sample).toString()
        val decl = MediaDeclaration(XmlNode("media", linkedMapOf(
            "uri" to uri, "width" to "${info.width}", "height" to "${info.height}",
            "fps" to "${info.fps}", "duration" to "${info.durationUs}", "orientation" to "0",
        )))
        val app = DeskAppState()
        try {
            val clipNode = XmlNode("shape", linkedMapOf(
                "id" to "1", "startTime" to "0", "endTime" to "300", "fillType" to "media",
                "fillVideo" to uri, "inTime" to "0", "outTime" to "300", "mediaFillMode" to "stretch", "s" to ".rect",
            ), listOf(
                XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to "80,45,0")))),
                XmlNode("property", mapOf("name" to "size", "type" to "vec2", "value" to "80,45")),
            ))
            val scene = Scene.create("slow", 160, 90, 30, 0xFF000000.toInt()).withMedia(decl).add(Layer(clipNode))
            val id = app.store.create(scene)
            runSkikoComposeUiTest(size = Size(1180f, 820f)) {
                setContent { DeskApp(app) }
                runBlocking { app.openNow(id) }
                waitUntil(timeoutMillis = 30_000) { app.engine.frame != null && app.engine.effects.value.definitions.isNotEmpty() }
                val editor = app.editor!!
                runOnIdle {
                    editor.selectedId = 1L
                    editor.quickEffectsOpen = true
                }
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("Quick Effects").fetchSemanticsNodes().isNotEmpty() }
                onNodeWithTag("quick-effects-input").performTextInput("twixtor")
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(Strings.get(R.string.smooth_slowmo)).fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText(Strings.get(R.string.smooth_slowmo)).performClick()
                waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(Strings.get(R.string.smooth_slowmo_get_title)).fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText(Strings.get(R.string.smooth_slowmo_get_standard)).assertExists()
                onNodeWithText(Strings.get(R.string.smooth_slowmo_get_pro)).assertExists()
            }

            val priorFetch = AiSmooth.fetch
            val release = kotlinx.coroutines.CompletableDeferred<Unit>()
            AiSmooth.fetch = { _, _, progress -> progress(0.4f); release.await() }
            var appliedOptions: SlowmoOptions? = null
            try {
                runSkikoComposeUiTest(size = Size(1100f, 820f)) {
                    setContent {
                        SmoothSlowmoScreen(
                            start = SlowmoSource(uri, decl, 0, 300, "clip.mp4", 1L, 30),
                            engine = app.engine,
                            onApply = { media, opts ->
                                appliedOptions = opts
                                assertTrue(media.file.isFile && media.file.length() > 0L)
                                media.file.delete()
                            },
                            onClose = {},
                        )
                    }
                    waitForIdle()
                    val shots = File("build/ui-shots/slowmo").also { it.mkdirs() }
                    fun shot(name: String) = ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", shots.resolve("$name.png"))
                    onNodeWithText(Strings.get(R.string.smooth_slowmo_get_title)).assertExists()
                    shot("slowmo-choose-model")
                    onNodeWithText(Strings.get(R.string.smooth_slowmo_get_standard)).performClick()
                    val downloading = Strings.get(R.string.smooth_slowmo_downloading, Strings.get(R.string.smooth_slowmo_model_low))
                    waitUntil(timeoutMillis = 5_000) { onAllNodesWithText("40%").fetchSemanticsNodes().isNotEmpty() }
                    onNodeWithText(downloading).assertExists()
                    onAllNodesWithText(Strings.get(R.string.smooth_slowmo_get_title)).assertCountEquals(0)
                    shot("slowmo-downloading-model")
                    AiSmooth.fetch = { _, _, _ -> }
                    release.complete(Unit)
                    waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(downloading).fetchSemanticsNodes().isEmpty() }
                    onNodeWithText(Strings.get(R.string.smooth_slowmo_model_low)).assertExists()
                    onAllNodesWithText(Strings.get(R.string.smooth_slowmo_model_high)).assertCountEquals(0)
                    onNodeWithText(Strings.get(R.string.smooth_slowmo_model)).performClick()
                    waitForIdle()
                    onNodeWithText(Strings.get(R.string.smooth_slowmo_model_high)).assertExists()
                    shot("slowmo-model-open")
                    onNodeWithText("0.25x").performClick()
                    onNodeWithText("30fps").performClick()
                    val btnText = if (onAllNodesWithText(Strings.get(R.string.smooth_slowmo_start)).fetchSemanticsNodes().isNotEmpty()) {
                        Strings.get(R.string.smooth_slowmo_start)
                    } else Strings.get(R.string.ai_download_and_start)
                    onNodeWithText(btnText).performClick()
                    waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(Strings.get(R.string.smooth_slowmo_apply)).fetchSemanticsNodes().isNotEmpty() }
                    onNodeWithText(Strings.get(R.string.ai_compare_before)).assertExists()
                    onNodeWithText(Strings.get(R.string.ai_compare_after)).assertExists()
                    System.getenv("AM_SHOT_OUT")?.let { out -> ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", File(out)) }
                    onNodeWithText(Strings.get(R.string.ai_compare_before)).performClick()
                    waitForIdle()
                    onNodeWithText(Strings.get(R.string.ai_compare_after)).performClick()
                    waitForIdle()
                    onNodeWithText(Strings.get(R.string.smooth_slowmo_apply)).performClick()
                    waitUntil(timeoutMillis = 5_000) { appliedOptions != null }
                    assertNotNull(appliedOptions)
                }
            } finally {
                AiSmooth.fetch = priorFetch
            }
        } finally {
            sample.delete()
            MultiSelect.clear()
            DeskKeys.releaseAll()
            DeskShortcuts.resetAll()
            runBlocking { app.closeEditor() }
            app.engine.close()
        }
    }

    @Test fun quickMakesTheClipWithoutAModel() {
        val dir = File("build/smooth-slowmo-quick-data").also { it.deleteRecursively(); it.mkdirs() }
        System.setProperty("am.data", dir.absolutePath)
        val sample = File("build/smooth-slowmo-quick-clip.mp4").absoluteFile
        val proc = ProcessBuilder(
            app.absentmotion.Judge.ffmpeg, "-nostdin", "-v", "error", "-y", "-i", File("../testdata/media/test-video.mp4").path,
            "-t", "0.3", "-vf", "scale=160:90,fps=10", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-an", sample.path,
        ).start()
        check(proc.waitFor() == 0)
        val uri = Uri.fromFile(sample).toString()
        val decl = MediaDeclaration(XmlNode("media", linkedMapOf("uri" to uri, "width" to "160", "height" to "90", "fps" to "10", "duration" to "300000", "orientation" to "0")))
        val app = DeskAppState()
        val priorFetch = AiSmooth.fetch
        AiSmooth.fetch = { _, _, _ -> error("nothing may be downloaded") }
        var applied: SlowmoOptions? = null
        try {
            runSkikoComposeUiTest(size = Size(1100f, 820f)) {
                setContent {
                    SmoothSlowmoScreen(
                        start = SlowmoSource(uri, decl, 0, 300, "clip.mp4", 1L, 30), engine = app.engine,
                        onApply = { media, options -> applied = options; assertTrue(media.file.length() > 0L); media.file.delete() }, onClose = {},
                    )
                }
                waitForIdle()
                val shots = File("build/ui-shots/slowmo").also { it.mkdirs() }
                fun shot(name: String) = ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", shots.resolve("$name.png"))
                onNodeWithText(Strings.get(R.string.smooth_slowmo_get_standard)).assertExists()
                shot("slowmo-choose-quick")
                onNodeWithText(Strings.get(R.string.smooth_slowmo_model_quick)).performClick()
                waitForIdle()
                onAllNodesWithText(Strings.get(R.string.smooth_slowmo_get_title)).assertCountEquals(0)
                onNodeWithText(Strings.get(R.string.smooth_slowmo_model)).performClick()
                waitForIdle()
                onNodeWithText(Strings.get(R.string.smooth_slowmo_model_low)).assertExists()
                onNodeWithText(Strings.get(R.string.smooth_slowmo_model_high)).assertExists()
                shot("slowmo-quick-chosen")
                onNodeWithText(Strings.get(R.string.smooth_slowmo_start)).performClick()
                waitUntil(timeoutMillis = 30_000) { onAllNodesWithText(Strings.get(R.string.smooth_slowmo_apply)).fetchSemanticsNodes().isNotEmpty() }
                shot("slowmo-quick-done")
                onNodeWithText(Strings.get(R.string.smooth_slowmo_apply)).performClick()
                waitUntil(timeoutMillis = 5_000) { applied != null }
            }
            assertEquals(SlowmoModel.Quick, applied!!.model)
        } finally {
            AiSmooth.fetch = priorFetch
            sample.delete()
            app.engine.close()
        }
    }
}
