package app.absentmotion.pc

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.Density
import app.absentmotion.Judge
import app.absentmotion.R
import app.absentmotion.audio.OfflineMix
import app.absentmotion.desk.DeskApp
import app.absentmotion.desk.DeskAppState
import app.absentmotion.desk.DeskScale
import app.absentmotion.desk.Strings
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.askExtractAudio
import app.absentmotion.media.videoDeclaration
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.pc.SoundClips.broken
import app.absentmotion.pc.SoundClips.brokenFirst
import app.absentmotion.pc.SoundClips.heard
import app.absentmotion.pc.SoundClips.late
import app.absentmotion.pc.SoundClips.long
import app.absentmotion.pc.SoundClips.one
import app.absentmotion.pc.SoundClips.three
import app.absentmotion.pc.SoundClips.two
import app.absentmotion.pc.SoundClips.uri
import app.absentmotion.tools.AudioJob
import app.absentmotion.tools.ExtractChoice
import app.absentmotion.tools.canCopySound
import app.absentmotion.tools.extractAudio
import app.absentmotion.tools.planAudio
import app.absentmotion.tools.planTracks
import app.absentmotion.tools.readPicked
import app.absentmotion.tools.saveToGallery
import app.absentmotion.tools.soundTracks
import app.absentmotion.ui.editor.LocalEditorScope
import app.absentmotion.ui.editor.SoundTracksDialog
import app.absentmotion.ui.home.ExtractAudioScreen
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@OptIn(ExperimentalTestApi::class)
class DeskSoundTracksTest {
    private val context = android.content.Desk.context
    private val shots = File("build/ui-shots/sound-tracks").also { it.mkdirs() }

    private fun prepare(name: String) {
        System.setProperty("am.data", File("build/tracks-$name-data").also { it.deleteRecursively(); it.mkdirs() }.absolutePath)
        System.setProperty("am.exports", File("build/tracks-$name-exports").also { it.deleteRecursively() }.absolutePath)
        DeskScale.set(100)
        while (true) Toast.current.value?.cancel() ?: break
    }

    private fun made(): List<File> = (context.getExternalFilesDir(null)!!.resolve("ai").listFiles().orEmpty()).toList()

    private fun near(want: Double, got: Double, what: String, by: Double = 0.04) = assertTrue("$what: $got, wanted $want", got in want - by..want + by)

    @Test fun theListTellsTheTracksApart() = runBlocking {
        prepare("list")
        assertEquals(listOf("Track 1 · Game · Stereo", "Track 2 · Mic · English · Stereo"), soundTracks(context, uri(two())).map { it.details(context) })
        assertEquals(listOf("Track 1 · German · Stereo", "Track 2 · Surround mix · French · 5.1", "Track 3 · Mono"), soundTracks(context, uri(three())).map { it.details(context) })
        assertEquals(listOf(true, false), soundTracks(context, uri(two())).map { it.played })
        assertEquals(1, soundTracks(context, uri(one())).size)
        assertEquals(emptyList<Any>(), soundTracks(context, uri(File("build/tracks-list-data/none.mp4"))))
    }

    @Test fun everyTrackGivesOnlyItsOwnSound() = runBlocking {
        prepare("own")
        val wanted = mapOf(
            two() to listOf(Triple(440, 0.0, 6.0), Triple(1200, 0.0, 6.0)), three() to listOf(Triple(440, 0.0, 6.0), Triple(1200, 0.0, 6.0), Triple(3000, 0.0, 4.0)),
            late("mp4") to listOf(Triple(440, 0.0, 6.0), Triple(1200, 2.0, 5.0)), late("mkv") to listOf(Triple(440, 0.0, 6.0), Triple(1200, 2.0, 5.0)),
        )
        for ((file, sounds) in wanted) {
            val picked = readPicked(context, Uri.fromFile(file))!!
            val tracks = soundTracks(context, uri(file))
            assertEquals(file.name, sounds.size, tracks.size)
            for ((mp3, kbps) in listOf(false to 0, false to 192, true to 128)) for ((track, sound) in tracks.zip(sounds)) {
                val (hz, from, to) = sound
                val what = "${file.name} track ${track.index + 1} mp3=$mp3 kbps=$kbps"
                val job = planTracks(picked.source, ExtractChoice(mp3, kbps), listOf(track)).single()
                assertEquals(what, track.index, job.track)
                val made = extractAudio(context, picked, job) {}
                assertEquals("${file.nameWithoutExtension}-audio-track${track.index + 1}.${if (mp3) "mp3" else "m4a"}", made.file.name)
                val got = heard(made.file)
                println("TRACK $what copy=${job.copy} hz=${got.hz} from=${got.from} to=${got.to} seconds=${got.seconds} bytes=${made.file.length()}")
                assertEquals(what, setOf(hz), got.hz)
                near(from, got.from, "$what start")
                near(to, got.to, "$what end", 0.06)
                near(to, got.seconds, "$what length", 0.08)
            }
        }
    }

    @Test fun aFileWithOneTrackIsPlannedAsBefore() = runBlocking {
        prepare("one")
        val picked = readPicked(context, Uri.fromFile(one()))!!
        for (choice in listOf(ExtractChoice(false, 0), ExtractChoice(false, 128), ExtractChoice(true, 192))) {
            assertEquals(listOf(planAudio(picked.source, choice)), planTracks(picked.source, choice, emptyList()))
            assertEquals(canCopySound(picked.source, choice), canCopySound(picked.source, choice, emptyList()))
        }
        val before = extractAudio(context, picked, AudioJob(false, 128, true)) {}.file
        assertEquals("one-audio.m4a", before.name)
        assertEquals(setOf(440), heard(before).hz)
    }

    @Test fun allTracksMakeOneFileEachAndABrokenOneIsNamed() = runBlocking {
        prepare("all")
        val picked = readPicked(context, Uri.fromFile(broken()))!!
        val tracks = soundTracks(context, uri(broken()))
        assertEquals(3, tracks.size)
        val steps = ArrayList<Float>()
        val made = extractAudio(context, picked, planTracks(picked.source, ExtractChoice(false, 0), tracks)) { steps += it }
        assertEquals(listOf("broken-audio-track1.m4a", "broken-audio-track3.m4a"), made.files.map { it.name })
        assertEquals(listOf(1), made.unread)
        assertEquals(listOf(setOf(440), setOf(3000)), made.files.map { heard(it).hz })
        assertTrue("$steps", steps.isNotEmpty() && steps.last() in 0.9f..1f && steps.zipWithNext().all { (a, b) -> a <= b })
        saveToGallery(context, made)
        assertEquals(listOf("broken-audio-track1.m4a", "broken-audio-track3.m4a"), File("build/tracks-all-exports").walk().filter { it.isFile }.map { it.name }.sorted().toList())
    }

    private fun withEditor(name: String, clip: File, attributes: Map<String, String> = emptyMap(), test: suspend (DeskAppState, EditorState) -> Unit) {
        prepare(name)
        val uri = uri(clip)
        val app = DeskAppState()
        try {
            val video = XmlNode("shape", linkedMapOf("id" to "1", "label" to "clip.mp4", "startTime" to "500", "endTime" to "4499", "fillType" to "media", "fillVideo" to uri,
                "inTime" to "1000", "outTime" to "6000", "mediaFillMode" to "fill", "s" to ".rect") + attributes, listOf(
                XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to "160,120,0")))),
                XmlNode("property", mapOf("name" to "size", "type" to "vec2", "value" to "160,120")), XmlNode("gain", mapOf("value" to "0.5")),
            ))
            val media = runBlocking { videoDeclaration(context, Uri.fromFile(clip))!! }
            val id = app.store.create(Scene.create("tracks", 320, 240, 30, 0xFF000000.toInt()).add(Layer(video), listOf(media)))
            runBlocking {
                app.openNow(id)
                val editor = app.editor!!
                editor.selectedId = 1L
                test(app, editor)
            }
        } finally {
            runBlocking { app.closeEditor() }
            app.engine.close()
        }
    }

    private suspend fun EditorState.finishPick(scope: CoroutineScope) {
        soundTrackPick!!.start(context, scope)
        withTimeout(60_000) { while (soundTrackPick != null) delay(20) }
    }

    @Test fun tickedTracksBecomeLayersAndOneUndoTakesThemBack() = withEditor("layers", three(), mapOf("speed" to "1.5", "keepPitch" to "true")) { _, editor ->
        val before = editor.scene
        editor.askExtractAudio(context)
        val pick = editor.soundTrackPick!!
        assertEquals(setOf(0, 1, 2), pick.ticked)
        pick.tick(1)
        assertEquals(setOf(0, 2), pick.ticked)
        assertEquals(false, pick.all)
        editor.finishPick(CoroutineScope(Dispatchers.Default))
        val video = editor.scene.layer(1)!!
        val added = editor.scene.layers.filter { it.kind == "audio" }.reversed()
        assertEquals("0", video.node.child("gain")!!["value"]!!.toFloat().toInt().toString())
        assertEquals(listOf("clip.mp4 - Track 1 · German", "clip.mp4 - Track 3"), added.map { it.label })
        assertEquals(uri(three()), added[0].node["src"])
        for (layer in added) {
            for (key in listOf("startTime", "endTime", "inTime", "outTime", "speed", "keepPitch")) assertEquals(key, before.layer(1)!!.node[key], layer.node[key])
            assertEquals("0.5", layer.node.child("gain")!!["value"])
        }
        val sound = File(java.net.URI(added[1].node["src"]!!))
        assertEquals(listOf(sound), made())
        assertEquals(setOf(3000), heard(sound).hz)
        val media = editor.scene.media(added[1].node["src"]!!)!!
        assertEquals("clip.mp4 - Track 3", media.title)
        near(4.0, media.duration / 1e6, "length of the sound")
        editor.undo()
        assertEquals(before.layers.map { it.node }, editor.scene.layers.map { it.node })
        assertNull(editor.scene.media(added[1].node["src"]!!))
    }

    @Test fun aTrackThatCannotBeReadIsNamedAndTheOtherBecomesALayer() = withEditor("unread", brokenFirst()) { _, editor ->
        editor.askExtractAudio(context)
        assertEquals(listOf(false, false), editor.soundTrackPick!!.tracks.map { it.played })
        editor.finishPick(CoroutineScope(Dispatchers.Default))
        val audio = editor.scene.layers.single { it.kind == "audio" }
        assertEquals("clip.mp4 - Track 2", audio.label)
        assertEquals(setOf(1200), heard(File(java.net.URI(audio.node["src"]!!))).hz)
        assertEquals(1, made().size)
    }

    @Test fun aLateTrackStaysBesideThePictureInTheProject() = withEditor("late", late("mkv")) { _, editor ->
        editor.askExtractAudio(context)
        editor.finishPick(CoroutineScope(Dispatchers.Default))
        val layers = editor.scene.layers.filter { it.kind == "audio" }.reversed()
        val second = editor.scene.node.let { node -> Scene(node.copy(children = node.children.filter { it["id"] != "${layers[0].id}" })) }
        val mix = OfflineMix.of(context, second, 1)!!
        fun loud(ms: Long) = mix(ms * 1000, ms * 1000 + 20_000).maxOf { kotlin.math.abs(it.toInt()) }
        assertTrue("silent before the track starts: ${loud(1400)}", loud(1400) < 60)
        assertTrue("loud once it runs: ${loud(1600)}", loud(1600) > 400)
        assertTrue("silent after it ended: ${loud(4700)}", loud(4700) < 60)
        (mix as java.io.Closeable).close()
    }

    @Test fun aFileWithOneTrackIsExtractedAtOnceWithoutAWindow() = withEditor("single", one()) { _, editor ->
        editor.askExtractAudio(context)
        assertNull(editor.soundTrackPick)
        val audio = editor.scene.layers.single { it.kind == "audio" }
        assertEquals("clip.mp4", audio.label)
        assertEquals(uri(one()), audio.node["src"])
        assertEquals(emptyList<File>(), made())
        editor.undo()
        assertEquals(1, editor.scene.layers.size)
    }

    @Test fun cancelLeavesNothingBehind() = withEditor("cancel", long()) { _, editor ->
        val before = editor.scene
        editor.askExtractAudio(context)
        val pick = editor.soundTrackPick!!
        pick.start(context, CoroutineScope(Dispatchers.Default))
        withTimeout(30_000) { while ((pick.percent ?: 0) < 2) delay(5) }
        assertNotNull(editor.soundTrackPick)
        assertTrue(made().isNotEmpty())
        pick.cancel()
        withTimeout(30_000) { while (editor.soundTrackPick != null) delay(5) }
        assertEquals(before, editor.scene)
        assertEquals(emptyList<File>(), made())
    }

    @Test fun theWindowAndTheToolPageShowTheTracks() {
        prepare("shots")
        withEditor("window", three()) { app, editor ->
            editor.askExtractAudio(context)
            val pick = editor.soundTrackPick!!
            for ((name, w, h) in listOf(Triple("phone", 360, 740), Triple("phone-large-text", 360, 740), Triple("phone-low", 740, 340), Triple("tablet", 800, 1280))) runSkikoComposeUiTest(size = Size(w.toFloat(), h.toFloat())) {
                setContent {
                    CompositionLocalProvider(LocalEditorScope provides rememberCoroutineScope(), LocalDensity provides Density(1f, if (name == "phone-large-text") 1.8f else 1f)) {
                        Box(Modifier.fillMaxSize().background(Am.TopBar)) { SoundTracksDialog(pick) }
                    }
                }
                shot("window-$name")
                onNodeWithText("All tracks").assertIsOn()
                onNodeWithText("Cancel").assertIsDisplayed()
                onNodeWithText("Track 3 · Mono").performScrollTo().assertIsDisplayed()
                if (name != "phone") return@runSkikoComposeUiTest
                onNodeWithText("Track 2 · Surround mix · French · 5.1").performClick()
                onNodeWithText("All tracks").assertIsOff()
                shot("window-$name-two-of-three")
                onNodeWithText("All tracks").performClick()
                onNodeWithText("All tracks").performClick()
                onAllNodes(hasText("Extract Audio") and hasClickAction()).onLast().assertIsNotEnabled()
                shot("window-$name-none")
                onNodeWithText("All tracks").performClick()
            }
            pick.cancel()
            assertNull(editor.soundTrackPick)
            runSkikoComposeUiTest(size = Size(1280f, 800f)) {
                setContent { DeskApp(app) }
                waitUntil(timeoutMillis = 30_000) { app.engine.frame != null }
                runBlocking { editor.askExtractAudio(context) }
                waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("All tracks").fetchSemanticsNodes().isNotEmpty() }
                shot("window-computer")
                onAllNodes(hasText("Extract Audio") and hasClickAction()).onLast().performClick()
                waitUntil(timeoutMillis = 30_000) { editor.soundTrackPick == null }
                waitForIdle()
                shot("layers-computer")
                assertEquals(3, editor.scene.layers.count { it.kind == "audio" })
            }
        }
        for ((file, several) in listOf(two() to true, one() to false)) for ((name, w, h) in listOf(Triple("phone", 360, 740), Triple("tablet", 800, 1280), Triple("computer", 1280, 800))) {
            runSkikoComposeUiTest(size = Size(w.toFloat(), h.toFloat())) {
                setContent { ExtractAudioScreen(Uri.fromFile(file)) {} }
                waitUntil(timeoutMillis = 30_000) { onAllNodesWithText("Change").fetchSemanticsNodes().isNotEmpty() }
                if (several) waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Sound track").fetchSemanticsNodes().isNotEmpty() }
                waitForIdle()
                assertEquals(if (several) 1 else 0, onAllNodesWithText("Sound track").fetchSemanticsNodes().size)
                shot("page-${file.nameWithoutExtension}-$name")
                if (!several || name == "tablet") return@runSkikoComposeUiTest
                onNodeWithText("All tracks").performClick()
                onNode(hasText("Extract") and hasClickAction()).performClick()
                waitUntil(timeoutMillis = 30_000) { onAllNodesWithText("Done", substring = true).fetchSemanticsNodes().isNotEmpty() }
                waitForIdle()
                assertEquals(1, onAllNodesWithText("two-audio-track2.m4a").fetchSemanticsNodes().size)
                shot("page-two-$name-done")
            }
        }
    }

    @Test fun theWindowShowsTheProgressAndCancelClosesIt() = withEditor("running", long()) { _, editor ->
        editor.askExtractAudio(context)
        val pick = editor.soundTrackPick!!
        runSkikoComposeUiTest(size = Size(360f, 740f)) {
            setContent {
                CompositionLocalProvider(LocalEditorScope provides rememberCoroutineScope()) {
                    Box(Modifier.fillMaxSize().background(Am.TopBar)) { editor.soundTrackPick?.let { SoundTracksDialog(it) } }
                }
            }
            waitForIdle()
            val button = onAllNodes(hasText("Extract Audio") and hasClickAction()).onLast()
            val before = button.fetchSemanticsNode().boundsInRoot
            pick.start(context, CoroutineScope(Dispatchers.Default))
            waitUntil(timeoutMillis = 30_000) { (pick.percent ?: 0) >= 5 }
            waitForIdle()
            onNodeWithText("Extracting", substring = true).assertExists()
            button.assertIsNotEnabled()
            assertEquals("nothing jumps when it starts", before, button.fetchSemanticsNode().boundsInRoot)
            ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", shots.resolve("window-phone-running.png"))
            onNodeWithText("Cancel").performClick()
            waitUntil(timeoutMillis = 30_000) { editor.soundTrackPick == null }
            waitForIdle()
            onAllNodesWithText("All tracks").assertCountEquals(0)
        }
        assertEquals(1, editor.scene.layers.size)
        assertEquals(emptyList<File>(), made())
    }

    @Test fun theToolPageStartsWithATrackThatCanBeRead() {
        prepare("page")
        runSkikoComposeUiTest(size = Size(360f, 740f)) {
            setContent { ExtractAudioScreen(Uri.fromFile(brokenFirst())) {} }
            waitUntil(timeoutMillis = 30_000) { onAllNodesWithText("Sound track").fetchSemanticsNodes().isNotEmpty() }
            onNode(hasText("Extract") and hasClickAction()).performClick()
            waitUntil(timeoutMillis = 30_000) { onAllNodesWithText("Done", substring = true).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("broken-first-audio-track2.m4a").assertExists()
            onNodeWithText("All tracks").performScrollTo().performClick()
            onNode(hasText("Extract") and hasClickAction()).performClick()
            waitUntil(timeoutMillis = 30_000) { onAllNodesWithText("Track 1 could not be read.", substring = true).fetchSemanticsNodes().isNotEmpty() }
            onNodeWithText("broken-first-audio-track2.m4a").assertExists()
            shot("page-unread-phone")
        }
    }

    private fun ComposeUiTest.shot(name: String) {
        waitForIdle()
        mainClock.advanceTimeBy(1000)
        waitForIdle()
        ImageIO.write(onAllNodes(isRoot()).onLast().captureToImage().toAwtImage(), "png", shots.resolve("$name.png"))
    }

    @Test fun theTextsAreInTheApp() {
        assertEquals("Sound track", Strings.get(R.string.tools_sound_track))
        assertEquals("Track 2 · Mic could not be read.", Strings.get(R.string.sound_track_unread, "Track 2 · Mic"))
    }
}

internal object SoundClips {
    class Heard(val from: Double, val to: Double, val hz: Set<Int>, val seconds: Double)

    fun heard(file: File): Heard {
        val process = ProcessBuilder(Judge.ffmpeg, "-nostdin", "-v", "error", "-i", file.path, "-map", "0:a:0", "-ac", "1", "-ar", "48000", "-f", "s16le", "-").redirectError(ProcessBuilder.Redirect.DISCARD).start()
        val bytes = process.inputStream.readBytes().also { process.waitFor() }
        val pcm = ShortArray(bytes.size / 2).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it) }
        val step = 480
        val found = ArrayList<Pair<Int, Int>>()
        for (window in 0 until pcm.size / step) {
            val best = listOf(440, 1200, 3000).map { hz ->
                var re = 0.0
                var im = 0.0
                for (i in 0 until step) {
                    val v = pcm[window * step + i] / 32768.0
                    re += v * cos(2 * PI * hz * i / 48000)
                    im += v * sin(2 * PI * hz * i / 48000)
                }
                hz to kotlin.math.hypot(re, im) / step
            }.maxBy { it.second }
            if (best.second > 0.004) found += window to best.first
        }
        val steady = found.drop(3).dropLast(3)
        return Heard(found.first().first / 100.0, (found.last().first + 1) / 100.0, steady.map { it.second }.toSet(), pcm.size / 48000.0)
    }

    val media = File("build/tracks-media").absoluteFile

    fun uri(file: File) = Uri.fromFile(file).toString()

    fun clip(name: String, vararg args: String): File = File(media.also { it.mkdirs() }, name).also { out ->
        if (out.length() > 0) return@also
        val picture = listOf("-f", "lavfi", "-i", "color=c=0x305070:s=320x240:r=30:d=${if (name.startsWith("long")) 600 else 6}")
        val log = ProcessBuilder(listOf(Judge.ffmpeg, "-nostdin", "-v", "error", "-y") + picture + args + listOf("-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-g", "30", out.path)).redirectErrorStream(true).start()
        val said = log.inputStream.bufferedReader().readText()
        check(log.waitFor() == 0) { said }
    }

    fun tone(hz: Int, seconds: Int) = arrayOf("-f", "lavfi", "-i", "sine=frequency=$hz:sample_rate=48000:duration=$seconds")

    fun one() = clip("one.mp4", *tone(440, 6), "-map", "0", "-map", "1", "-c:a", "aac", "-b:a", "128k", "-ac", "2")

    fun two() = clip("two.mp4", *tone(440, 6), *tone(1200, 6), "-map", "0", "-map", "1", "-map", "2", "-c:a", "aac", "-b:a", "128k", "-ac", "2",
        "-metadata:s:a:0", "title=Game", "-metadata:s:a:1", "title=Mic", "-metadata:s:a:1", "language=eng")

    fun three() = clip("three.mkv", *tone(440, 6), *tone(1200, 6), *tone(3000, 4), "-map", "0", "-map", "1", "-map", "2", "-map", "3", "-c:a:0", "libopus", "-c:a:1", "ac3", "-c:a:2", "pcm_s16le",
        "-ac:a:0", "2", "-ac:a:1", "6", "-ac:a:2", "1", "-metadata:s:a:0", "language=ger", "-metadata:s:a:1", "language=fre", "-metadata:s:a:1", "title=Surround mix")

    fun late(type: String) = clip("late.$type", *tone(440, 6), "-itsoffset", "2", *tone(1200, 3), "-map", "0", "-map", "1", "-map", "2", "-c:a", "aac", "-b:a", "128k", "-ac", "2")

    fun broken() = clip("broken.mkv", *tone(440, 6), *tone(1200, 6), *tone(3000, 4), "-map", "0", "-map", "1", "-map", "2", "-map", "3", "-c:a:0", "aac", "-c:a:1", "real_144", "-c:a:2", "aac",
        "-ac:a:0", "2", "-ac:a:1", "1", "-ar:a:1", "8000", "-ac:a:2", "2")

    fun brokenFirst() = clip("broken-first.mkv", *tone(440, 6), *tone(1200, 6), "-map", "0", "-map", "1", "-map", "2", "-c:a:0", "real_144", "-c:a:1", "aac", "-ac:a:0", "1", "-ar:a:0", "8000", "-ac:a:1", "2")

    fun long() = clip("long.mkv", *tone(440, 600), *tone(1200, 600), "-map", "0", "-map", "1", "-map", "2", "-c:a", "libopus", "-b:a", "96k", "-ac", "2")
}
