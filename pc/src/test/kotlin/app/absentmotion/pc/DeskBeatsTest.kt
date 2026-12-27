package app.absentmotion.pc

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import app.absentmotion.R
import app.absentmotion.ai.BeatModel
import app.absentmotion.audio.BeatBand
import app.absentmotion.audio.BeatMode
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.desk.Strings
import app.absentmotion.editor.analyzeLayerBeats
import app.absentmotion.model.Scene
import app.absentmotion.platform.Context
import app.absentmotion.ui.onboarding.ONBOARDING_DONE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

@OptIn(ExperimentalTestApi::class)
class DeskBeatsTest {
    @get:Rule val data = TemporaryFolder()
    private val rate = 32000
    private val random = Random(3)
    private val shots = File("build/shots").also { it.mkdirs() }

    private fun FloatArray.play(at: Double, seconds: Double, wave: (Double) -> Double) {
        val from = (at * rate).toInt()
        for (k in 0 until (seconds * rate).toInt()) if (from + k in indices) this[from + k] += wave(k.toDouble() / rate).toFloat()
    }

    private fun wav(name: String, pcm: FloatArray): String {
        val bytes = ByteBuffer.allocate(44 + pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        bytes.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(pcm.size * 2)
        for (v in pcm) bytes.putShort((v.coerceIn(-1f, 1f) * 32000).toInt().toShort())
        return data.newFile(name).also { it.writeBytes(bytes.array()) }.toURI().toString().replaceFirst("file:/", "file:///")
    }

    private fun phonk(seconds: Int, bpm: Double, start: Double, end: Double): Pair<FloatArray, List<Double>> {
        val pcm = FloatArray(seconds * rate)
        val step = 15 / bpm
        val beats = ArrayList<Double>()
        var i = 0
        while (start + i * step < end) {
            val at = start + i * step
            val slot = i % 16
            if (slot % 4 == 0) {
                beats += at
                pcm.play(at, 0.3) { t -> 0.9 * sin(2 * PI * (50 * t + 1.6 * (1 - exp(-t * 40)))) * exp(-t * 9) }
            }
            if (slot in setOf(3, 6, 10, 12)) pcm.play(at, 0.15) { t -> 0.55 * random.nextGaussian() * exp(-t * 28) }
            if (slot in setOf(0, 2, 3, 6, 8, 11, 14)) pcm.play(at, 0.2) { t -> (if (sin(2 * PI * 845 * t) > 0) 0.2 else -0.2) * exp(-t * 16) }
            pcm.play(at, 0.03) { t -> 0.12 * random.nextGaussian() * exp(-t * 120) }
            i++
        }
        for (k in pcm.indices) pcm[k] = tanh(pcm[k] * 2.6).toFloat() * 0.85f
        return pcm to beats
    }

    private fun speech(seconds: Int): FloatArray {
        val pcm = FloatArray(seconds * rate)
        var at = 0.2
        while (at < seconds - 1) {
            val hz = 95 + random.nextDouble() * 70
            val long = 0.09 + random.nextDouble() * 0.16
            val loud = 0.15 + random.nextDouble() * 0.5
            pcm.play(at, long) { t -> loud * sin(PI * t / long) * (sin(2 * PI * hz * t) + 0.5 * sin(4 * PI * hz * t) + 0.3 * sin(2 * PI * 1100 * t) + 0.08 * random.nextGaussian()) }
            at += long + 0.02 + random.nextDouble() * if (random.nextInt(6) == 0) 0.9 else 0.12
        }
        return pcm
    }

    private fun scene(uri: String, ms: Int, from: Int = 0) =
        Scene.parse("""<scene width="1080" height="1920" fps="60" totalTime="${ms + from}"><media uri="$uri" filename="sound.wav" type="audio" duration="${ms * 1000L}"/><audio id="2" startTime="$from" endTime="${ms + from}" src="$uri"/></scene>""")

    private fun <T> withData(work: () -> T): T {
        val before = System.getProperty("am.data")
        System.setProperty("am.data", data.root.absolutePath)
        try { return work() } finally { if (before == null) System.clearProperty("am.data") else System.setProperty("am.data", before) }
    }

    private fun List<Double>.missing(truth: List<Double>, near: Double) = truth.filter { t -> none { abs(it - t) <= near } }

    @Test fun theBuiltInModelMarksDistortedPhonkOnTheKick() = withData {
        val context = Context()
        assertNotNull(BeatModel.open(context)?.also { it.close() })
        context.filesDir.resolve("models/beats-1/main.weights").writeBytes(ByteArray(100))
        assertNull("a damaged copy is not used", BeatModel.open(context)?.also { it.close() })
        assertNotNull("and is replaced", BeatModel.open(context)?.also { it.close() })
        val (pcm, beats) = phonk(24, 130.0, 1.4, 22.6)
        val scene = scene(wav("phonk.wav", pcm), 24000)
        val told = ArrayList<Float>()
        val analysis = runBlocking { analyzeLayerBeats(context, scene, scene.layers.single()) { synchronized(told) { told += it } } }
        assertEquals(130.0, analysis.bpm, 0.1)
        val levels = analysis.levels().map { level -> level.map { it.atMs / 1000 } }
        assertEquals(emptyList<Double>(), levels[2].missing(beats, 0.012))
        assertEquals(beats.size, levels[2].size)
        assertEquals("the first beats of the bars", emptyList<Double>(), levels[0].missing(beats.filterIndexed { i, _ -> i % 4 == 0 }, 0.012))
        assertTrue("no mark before the music: ${levels[4].first()}", levels[4].first() > 1.38)
        assertTrue(levels[4].size > levels[2].size * 1.5)
        assertTrue(told.size > 20 && told == told.sorted() && told.last() in 0.99f..1.001f)
        assertSame("the same sound is not read twice", analysis, runBlocking { analyzeLayerBeats(context, scene, scene.layers.single()) })
        val shorter = scene.layers.single().let { it.copy(node = it.node.with("endTime", "12000")) }
        assertTrue("a trimmed sound is read again", runBlocking { analyzeLayerBeats(context, scene, shorter) }.levels()[2].size < beats.size * 0.6)
        val link = runBlocking { analyzeLayerBeats(context, scene, scene.layers.single(), bands = true) }
        val picked = link.pick(BeatBand.All, BeatMode.Beats, 0.5f).map { it.atMs / 1000 }
        assertEquals(emptyList<Double>(), picked.missing(beats, 0.012))
        assertTrue(link.pick(BeatBand.Bass, BeatMode.Hits, 0.5f).size in beats.size / 2..beats.size * 2)
    }

    @Test fun analysisStopsSoonAfterItIsCancelled() = withData {
        val (pcm, _) = phonk(200, 140.0, 0.5, 199.0)
        val scene = scene(wav("long.wav", pcm), 200_000)
        runBlocking {
            var share = 0f
            val job = launch(Dispatchers.Default) { analyzeLayerBeats(Context(), scene, scene.layers.single()) { share = it } }
            withTimeout(60_000) { while (share < 0.3f) delay(5) }
            withTimeout(20_000) { job.cancelAndJoin() }
            assertTrue(job.isCancelled)
        }
    }

    @Test fun theSheetShowsProgressMarksAndSpeechWithoutBeats() = withData {
        val (pcm, beats) = phonk(20, 112.0, 0.6, 19.0)
        val song = scene(wav("song.wav", pcm), 20_000, 1000)
        val talk = scene(wav("talk.wav", speech(26)), 26_000)
        runSkikoComposeUiTest(size = Size(1280f, 800f)) {
            val app = DeskAppState()
            app.settings.apply { onboarding = ONBOARDING_DONE; tutorialAsk = 0 }
            setContent { DeskApp(app) }
            fun open(scene: Scene) {
                runBlocking { app.closeEditor(); app.openNow(app.store.create(scene)); app.engine.awaitEffects() }
                runOnIdle { app.editor!!.selectedId = 2 }
                val title = Strings.get(R.string.beat_markers_title)
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
                onNodeWithText(title).performClick()
            }
            fun shot(name: String) { ImageIO.write(onAllNodes(isRoot()).onFirst().captureToImage().toAwtImage(), "png", File(shots, "$name.png")) }
            open(song)
            shot("beats-reading")
            waitUntil(timeoutMillis = 60_000) { onAllNodesWithText("112 BPM", substring = true).fetchSemanticsNodes().isNotEmpty() }
            shot("beats-found")
            onAllNodes(hasContentDescription(Strings.get(R.string.menu_mark_beats)) and hasClickAction()).onFirst().performClick()
            waitUntil(timeoutMillis = 10_000) { app.editor!!.scene.bookmarks.size >= beats.size - 1 }
            val marks = app.editor!!.scene.bookmarks.map { it / 1000.0 - 1 }
            assertEquals(emptyList<Double>(), marks.missing(beats, 0.021))
            open(talk)
            waitUntil(timeoutMillis = 60_000) { onAllNodesWithText(Strings.get(R.string.beat_none)).fetchSemanticsNodes().isNotEmpty() }
            shot("beats-none")
        }
    }
}
