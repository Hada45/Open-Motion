package app.absentmotion.pc

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.absentmotion.R
import app.absentmotion.audio.AudioTake
import app.absentmotion.audio.DeskOutput
import app.absentmotion.desk.DeskAppState
import app.absentmotion.editor.EditorState
import app.absentmotion.i18n.AppText
import app.absentmotion.model.Scene
import app.absentmotion.ui.editor.AddLibrary
import app.absentmotion.ui.editor.AudioTab
import app.absentmotion.ui.editor.LocalDeskEditor
import app.absentmotion.ui.editor.LocalEditorScope
import app.absentmotion.ui.editor.LocalWide
import app.absentmotion.ui.editor.ObjectPage
import app.absentmotion.ui.editor.RecordSheet
import app.absentmotion.ui.editor.DeskAudio
import app.absentmotion.ui.editor.DeskObjects
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.net.URI
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@OptIn(ExperimentalTestApi::class)
class DeskRecordTest {
    private var app: DeskAppState? = null

    private fun open(name: String): EditorState {
        System.setProperty("am.data", File("build/$name").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        val desk = DeskAppState().also { app = it }
        val scene = Scene.parse("""<scene title="Record" width="400" height="400" fps="30" totalTime="9999" bgcolor="#ff000000"></scene>""")
        return runBlocking { desk.openNow(desk.store.create(scene))!! }
    }

    @After fun close() {
        app?.let { runBlocking { it.closeEditor() }; it.engine.close() }
    }

    private class FakeTake(override val file: File, private val seconds: Double) : AudioTake {
        override val mime = "audio/wav"
        override val peak = 0.5f
        var closed = false

        override fun stop() {
            val rate = 48_000
            val frames = (rate * seconds).toInt()
            val pcm = ByteArray(frames * 2)
            for (i in 0 until frames) {
                val v = (sin(2 * PI * 440 * i / rate) * 8000).toInt()
                pcm[2 * i] = v.toByte()
                pcm[2 * i + 1] = (v shr 8).toByte()
            }
            AudioSystem.write(AudioInputStream(ByteArrayInputStream(pcm), AudioFormat(rate.toFloat(), 16, 1, true, false), frames.toLong()), AudioFileFormat.Type.WAVE, file)
        }

        override fun close() {
            closed = true
            file.delete()
        }
    }

    private fun ComposeUiTest.until(what: () -> Boolean) = waitUntil(timeoutMillis = 20_000) { mainClock.advanceTimeByFrame(); what() }

    @Test fun aRecordingIsAddedAsAnAudioLayerAtThePlayheadWithItsRealLength() {
        val state = open("record-take")
        state.frame = 45
        val before = state.scene.layers.size
        val take = FakeTake(File("build/record-take-source").also { it.mkdirs() }.resolve("take.wav"), 1.5)
        runSkikoComposeUiTest(size = Size(900f, 700f)) {
            var shown by mutableStateOf(true)
            setContent {
                CompositionLocalProvider(LocalDeskEditor provides true, LocalWide provides true) {
                    if (shown) RecordSheet(state, { shown = false }) { take }
                }
            }
            mainClock.autoAdvance = false
            onNodeWithContentDescription(AppText.get(R.string.camera_start_recording)).performClick()
            until { onAllNodes(hasContentDescription(AppText.get(R.string.stop)) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithContentDescription(AppText.get(R.string.stop)).performClick()
            until { onAllNodes(hasContentDescription(AppText.get(R.string.palette_use)) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            until { onAllNodes(hasContentDescription(AppText.get(R.string.export_play)) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            val redo = onNodeWithContentDescription(AppText.get(R.string.audio_record_retake)).fetchSemanticsNode().boundsInRoot
            val play = onNodeWithContentDescription(AppText.get(R.string.export_play)).fetchSemanticsNode().boundsInRoot
            val use = onNodeWithContentDescription(AppText.get(R.string.palette_use)).fetchSemanticsNode().boundsInRoot
            assertTrue("play between redo and use: $redo $play $use", redo.center.x < play.center.x && play.center.x < use.center.x)
            assertTrue("buttons aligned: $redo $play $use", abs(redo.center.y - play.center.y) < 1f && abs(play.center.y - use.center.y) < 1f)
            onNodeWithContentDescription(AppText.get(R.string.palette_use)).performClick()
            until { !shown && take.closed }
        }
        assertEquals(before + 1, state.scene.layers.size)
        val audio = state.scene.layers.single { it.node.name == "audio" }
        assertEquals(1500, audio.startTime)
        val length = audio.node["outTime"]!!.toInt()
        assertTrue("length $length", abs(length - 1500) <= 10)
        assertTrue("end ${audio.endTime}", abs(audio.endTime - audio.startTime - 1500) <= 40)
        val kept = File(URI(audio.node["src"]!!))
        assertEquals(state.store.mediaDir(state.projectId).canonicalFile, kept.parentFile.canonicalFile)
        assertEquals("${AppText.get(R.string.audio_record)}.wav", kept.name)
        assertTrue(kept.isFile)
        assertFalse(take.file.exists())
        state.undo()
        assertEquals(before, state.scene.layers.size)
    }

    @Test fun theProjectPlaysAlongAndTheTakeStartsWhereItWasSpoken() {
        val state = open("record-along")
        state.frame = 45
        val take = FakeTake(File("build/record-along-source").also { it.mkdirs() }.resolve("take.wav"), 1.5)
        val prefs = android.content.Desk.context.getSharedPreferences("camera", android.content.Context.MODE_PRIVATE)
        prefs.edit().putBoolean("recordPlays", true).apply()
        try {
            runSkikoComposeUiTest(size = Size(900f, 700f)) {
                var shown by mutableStateOf(true)
                setContent {
                    CompositionLocalProvider(LocalDeskEditor provides true, LocalWide provides true) {
                        androidx.compose.runtime.LaunchedEffect(state.playing) {
                            if (state.playing) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Thread.sleep(400) }
                            while (state.playing) { state.frame++; androidx.compose.runtime.withFrameNanos { } }
                        }
                        if (shown) RecordSheet(state, { shown = false }) { take }
                    }
                }
                mainClock.autoAdvance = false
                onNodeWithContentDescription(AppText.get(R.string.camera_start_recording)).performClick()
                until { state.playing && state.frame > 47 }
                onAllNodes(androidx.compose.ui.test.isRoot()).let { r -> r[r.fetchSemanticsNodes().lastIndex] }.captureToImage().let { image ->
                    javax.imageio.ImageIO.write(image.toAwtImage(), "png", File("build/record-along.png"))
                }
                onNodeWithContentDescription(AppText.get(R.string.stop)).performClick()
                until { onAllNodes(hasContentDescription(AppText.get(R.string.palette_use)) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
                assertFalse(state.playing)
                assertEquals(45, state.frame)
                onNodeWithContentDescription(AppText.get(R.string.palette_use)).performClick()
                until { !shown && take.closed }
            }
        } finally {
            prefs.edit().remove("recordPlays").apply()
        }
        val audio = state.scene.layers.single { it.node.name == "audio" }
        assertEquals(1500, audio.startTime)
        val skip = audio.node["inTime"]!!.toInt()
        assertTrue("skipped $skip", skip in 300..1400)
        assertTrue("end ${audio.endTime}", abs(audio.endTime - audio.startTime - (1500 - skip)) <= 40)
    }

    @Test fun reviewPlaybackPlaysPausesAndStopsOnRetake() {
        val state = open("record-playback")
        val take = FakeTake(File("build/record-playback-source").also { it.mkdirs() }.resolve("take.wav"), 1.5)
        DeskOutput.capture = { _, _ -> }
        try {
            runSkikoComposeUiTest(size = Size(900f, 700f)) {
                var shown by mutableStateOf(true)
                setContent {
                    CompositionLocalProvider(LocalDeskEditor provides true, LocalWide provides true) {
                        if (shown) RecordSheet(state, { shown = false }) { take }
                    }
                }
                mainClock.autoAdvance = false
                onNodeWithContentDescription(AppText.get(R.string.camera_start_recording)).performClick()
                until { onAllNodes(hasContentDescription(AppText.get(R.string.stop)) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
                onNodeWithContentDescription(AppText.get(R.string.stop)).performClick()
                until { onAllNodes(hasContentDescription(AppText.get(R.string.export_play)) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
                onNodeWithContentDescription(AppText.get(R.string.export_play)).performClick()
                until { onAllNodes(hasContentDescription(AppText.get(R.string.export_pause)) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
                onNodeWithContentDescription(AppText.get(R.string.export_pause)).performClick()
                until { onAllNodes(hasContentDescription(AppText.get(R.string.export_play)) and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
                onNodeWithContentDescription(AppText.get(R.string.audio_record_retake)).performClick()
                until { onAllNodes(hasContentDescription(AppText.get(R.string.camera_start_recording)) and isEnabled()).fetchSemanticsNodes().isNotEmpty() && take.closed }
            }
        } finally {
            DeskOutput.capture = null
        }
    }

    @Test fun textToSpeechSitsInObjectsAndAssetsNotInAudio() {
        val state = open("record-tabs")
        val speech = AppText.get(R.string.text_to_speech)
        val record = AppText.get(R.string.audio_record)
        runSkikoComposeUiTest(size = Size(1000f, 800f)) {
            var page by mutableIntStateOf(0)
            setContent {
                CompositionLocalProvider(LocalEditorScope provides rememberCoroutineScope()) {
                    val library = remember { AddLibrary() }
                    when (page) {
                        0 -> AudioTab(state, Modifier.fillMaxSize(), library)
                        1 -> ObjectPage(state, Modifier.fillMaxSize())
                        2 -> DeskAudio(state, library)
                        else -> DeskObjects(state)
                    }
                }
            }
            for ((index, objects) in listOf(false, true, false, true).withIndex()) {
                runOnIdle { page = index }
                waitForIdle()
                assertEquals("speech on page $index", objects, onAllNodesWithText(speech).fetchSemanticsNodes().isNotEmpty())
                assertEquals("record on page $index", !objects, onAllNodesWithText(record).fetchSemanticsNodes().isNotEmpty())
            }
        }
    }
}
