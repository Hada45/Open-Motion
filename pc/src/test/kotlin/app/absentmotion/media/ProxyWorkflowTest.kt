package app.absentmotion.media

import android.content.Context
import android.content.Desk
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.toAwtImage
import app.absentmotion.Judge
import app.absentmotion.desk.DeskProbe
import app.absentmotion.engine.EngineThread
import app.absentmotion.engine.PreviewView
import app.absentmotion.export.ExportDebug
import app.absentmotion.library.AppSettings
import app.absentmotion.model.Scene
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class ProxyWorkflowTest {
    private val context = Desk.context
    private val folder = File("build/proxy-check").canonicalFile

    @Before fun fresh() {
        folder.deleteRecursively()
        folder.mkdirs()
        VideoProxies.dir(context).deleteRecursively()
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putBoolean(VideoProxies.SETTING, true).putBoolean(VideoProxies.USE, true).putInt(VideoProxies.SIZE, 360).putBoolean(AppSettings.LIGHTER_PREVIEW, false).apply()
        VideoProxies.paused = false
        VideoProxies.playing = false
        VideoProxies.forgetChecks()
        VideoProxies.settingChanged()
    }

    private fun clip(name: String, colour: String, size: String, seconds: Int, vararg extra: String): File {
        val file = File(folder, name)
        val process = ProcessBuilder(listOf(Judge.ffmpeg, "-y", "-v", "error", "-f", "lavfi", "-i", "testsrc2=s=$size:r=30:d=$seconds", "-vf", "drawbox=c=$colour:t=fill") +
            extra + listOf("-an", "-c:v", "libx264", "-pix_fmt", "yuv420p", file.path)).redirectErrorStream(true).start()
        val said = process.inputStream.bufferedReader().readText()
        assertEquals(said, 0, process.waitFor())
        return file
    }

    private suspend fun settle(uri: String) = withTimeout(60_000) { while (VideoProxies.busy(uri)) delay(20) }

    @Test fun createProxyMakesASmallerCopyWithTheSameFrameTimes() = runBlocking {
        val source = clip("uneven.mp4", "green", "1280x720", 1, "-vf", "settb=1/1000,setpts=N*33+if(gt(N\\,10)\\,17\\,0)", "-fps_mode", "passthrough", "-enc_time_base", "1:1000")
        val uri = source.toURI().toString()
        VideoProxies.create(context, uri)
        settle(uri)
        assertTrue(VideoProxies.has(context, uri))
        val proxy = File(java.net.URI(checkNotNull(VideoProxies.ready(context, uri, mediaVersion(context, uri)))))
        val video = checkNotNull(DeskProbe.of(proxy).video)
        assertEquals(640 to 360, video.width to video.height)
        val stamps = VideoSources.timestamps(context, uri)
        assertTrue(stamps.toList().zipWithNext { a, b -> b - a }.contains(50_000))
        assertTrue(ProxyRules.sameFrames(stamps, VideoSources.timestamps(context, proxy.toURI().toString())))
    }

    @Test fun aNewProxySizeMakesTheCopyAgainAtThatSize() = runBlocking {
        val uri = clip("sized.mp4", "yellow", "1280x720", 1).toURI().toString()
        fun copy() = File(java.net.URI(checkNotNull(VideoProxies.ready(context, uri, mediaVersion(context, uri)))))
        VideoProxies.create(context, uri)
        settle(uri)
        val small = copy()
        assertEquals(640 to 360, checkNotNull(DeskProbe.of(small).video).let { it.width to it.height })
        AppSettings(context).proxySize = 720
        assertFalse(VideoProxies.has(context, uri))
        VideoProxies.request(context, uri)
        settle(uri)
        assertEquals(1280 to 720, checkNotNull(DeskProbe.of(copy()).video).let { it.width to it.height })
        assertFalse(small.exists())
    }

    @Test fun aProxyAskedForByHandIsMadeBeforeWaitingAutomaticOnes() = runBlocking {
        val sparse = arrayOf("-g", "300", "-keyint_min", "300", "-sc_threshold", "0")
        val uris = listOf(clip("auto1.mp4", "blue", "640x360", 4, *sparse), clip("auto2.mp4", "red", "640x360", 4, *sparse), clip("manual.mp4", "green", "640x360", 1)).map { it.toURI().toString() }
        VideoProxies.request(context, uris[0])
        VideoProxies.request(context, uris[1])
        VideoProxies.create(context, uris[2])
        val done = ArrayList<String>()
        withTimeout(90_000) { while (done.size < 3) { uris.filter { it !in done && VideoProxies.has(context, it) }.forEach { done += it }; delay(5) } }
        assertTrue("finished in the order $done", done.indexOf(uris[2]) < done.indexOf(uris[1]))
    }

    @Test fun otherWorkStepsAsideWhenPlaybackFreezes() = runBlocking {
        fun play(vararg onTime: Boolean): List<Boolean> {
            VideoProxies.playing = true
            val behind = onTime.map { VideoProxies.showed(it); Thread.sleep(60); VideoProxies.behind }
            VideoProxies.playing = false
            assertFalse(VideoProxies.behind)
            return behind
        }
        assertEquals(listOf(false, false, false, false), play(true, false, true, false))
        assertEquals(listOf(false, false, true, true), play(false, false, false, true))
        assertEquals(listOf(true, true), play(true, true))
        assertEquals(listOf(false), play(true))
        VideoProxies.showed(false)
        assertTrue("a jump waits for its picture", VideoProxies.behind)
        VideoProxies.showed(true)
        assertTrue("the next jump may follow at once", VideoProxies.behind)
        Thread.sleep(520)
        assertFalse(VideoProxies.behind)
    }

    @Test fun aProxyWaitsWhileThePreviewPlays() = runBlocking {
        val uri = clip("played.mp4", "white", "640x360", 1).toURI().toString()
        VideoProxies.playing = true
        try {
            VideoProxies.create(context, uri)
            delay(1500)
            assertTrue(VideoProxies.busy(uri))
            assertFalse(VideoProxies.has(context, uri))
        } finally { VideoProxies.playing = false }
        settle(uri)
        assertTrue(VideoProxies.has(context, uri))
    }

    @Test fun aProxyIsMadeWhilePlaybackHangs() = runBlocking {
        val uri = clip("hanging.mp4", "gray", "640x360", 1).toURI().toString()
        VideoProxies.playing = true
        try {
            VideoProxies.create(context, uri)
            VideoProxies.showed(false)
            withTimeout(60_000) { while (!VideoProxies.has(context, uri)) { delay(20); VideoProxies.showed(false) } }
        } finally { VideoProxies.playing = false }
        settle(uri)
    }

    @Test fun theOriginalRestsWhileItsPreviewCopyIsShown() {
        val original = clip("rest.mp4", "blue", "320x180", 1)
        val source = app.absentmotion.pc.engine.NativeVideoSource(original)
        try {
            assertEquals(1, source.rest())
            assertEquals(0, source.rest())
        } finally { source.close() }
    }

    @Test fun aFullHdClipGetsAPreviewCopyOnlyWithTheLighterPreview() = runBlocking {
        val source = clip("full.mp4", "red", "1920x1080", 1)
        val uri = source.toURI().toString()
        VideoProxies.request(context, uri)
        settle(uri)
        assertFalse(VideoProxies.has(context, uri))
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean(AppSettings.LIGHTER_PREVIEW, true).apply()
        VideoProxies.settingChanged()
        VideoProxies.request(context, uri)
        settle(uri)
        assertTrue(VideoProxies.has(context, uri))
        val proxy = File(java.net.URI(checkNotNull(VideoProxies.ready(context, uri, mediaVersion(context, uri)))))
        assertEquals(640 to 360, checkNotNull(DeskProbe.of(proxy).video).let { it.width to it.height })
    }

    @Test fun removeProxyDeletesItAndTheAutomaticRuleDoesNotMakeItAgain() = runBlocking {
        val source = clip("sparse.mp4", "blue", "320x180", 3, "-g", "300", "-keyint_min", "300", "-sc_threshold", "0")
        val uri = source.toURI().toString()
        VideoProxies.request(context, uri)
        settle(uri)
        assertTrue(VideoProxies.has(context, uri))
        VideoProxies.remove(context, uri)
        assertFalse(VideoProxies.has(context, uri))
        withTimeout(10_000) { while (VideoProxies.dir(context).listFiles().orEmpty().any { it.extension == "mp4" }) delay(20) }
        VideoProxies.forgetChecks()
        VideoProxies.request(context, uri)
        settle(uri)
        assertFalse(VideoProxies.has(context, uri))
        assertEquals(null, VideoProxies.ready(context, uri, mediaVersion(context, uri)))
    }

    @Test fun previewShowsTheProxyAndExportUsesTheOriginal() = runBlocking {
        val original = clip("blue.mp4", "blue", "320x180", 1)
        val uri = original.toURI().toString()
        val key = checkNotNull(ProxyRules.key(uri, mediaVersion(context, uri), 360))
        clip("red.mp4", "red", "320x180", 1).copyTo(File(VideoProxies.dir(context).apply { mkdirs() }, "$key.mp4"), overwrite = true)
        VideoProxies.settingChanged()
        val scene = Scene.parse(
            """<scene width="320" height="180" fps="30" totalTime="1000" bgcolor="#ff000000">
            <shape id="1" startTime="0" endTime="1000" fillType="media" fillVideo="$uri" outTime="1000" mediaFillMode="stretch" s=".rect"><transform><location value="160,90,0"/></transform><property name="size" type="vec2" value="320,180"/></shape></scene>"""
        )
        val engine = EngineThread(0xff000000.toInt(), context)
        try {
            engine.effects.first { it.definitions.isNotEmpty() }
            engine.attachDesktop(this, IntSize(320, 180))
            engine.setScene(scene)
            engine.awaitMedia()
            engine.setPlaying(true)
            fun shown(): Int {
                val serial = engine.setView(PreviewView(100, 1f, 0f, 0f, handles = 0))
                while (engine.rendered.value.serial != serial) Thread.sleep(1)
                return checkNotNull(engine.pixelAt(0.5f, 0.5f))
            }
            fun red(argb: Int) = (argb shr 16 and 0xff) > 150 && (argb and 0xff) < 100
            var preview = shown()
            withTimeout(10_000) { while (!red(preview)) { delay(20); preview = shown() } }
            val still = checkNotNull(engine.exportSession(scene.toXml()) { still(100, 32, 18) })
            val at = (9 * 32 + 16) * 4
            assertTrue("export ${still.slice(at until at + 4)}", (still[at + 2].toInt() and 0xff) > 150 && (still[at].toInt() and 0xff) < 100)
            assertTrue(red(shown()))
            assertEquals(0, engine.restOriginals())
        } finally {
            engine.close()
        }
    }

    @Test fun thePausedPreviewIsDrawnFromTheOriginalAMomentAfterStopping() = runBlocking {
        val original = clip("sharp.mp4", "blue", "320x180", 1)
        val uri = original.toURI().toString()
        val key = checkNotNull(ProxyRules.key(uri, mediaVersion(context, uri), 360))
        clip("soft.mp4", "red", "320x180", 1).copyTo(File(VideoProxies.dir(context).apply { mkdirs() }, "$key.mp4"), overwrite = true)
        VideoProxies.settingChanged()
        val scene = Scene.parse(
            """<scene width="320" height="180" fps="30" totalTime="1000" bgcolor="#ff000000">
            <shape id="1" startTime="0" endTime="1000" fillType="media" fillVideo="$uri" outTime="1000" mediaFillMode="stretch" s=".rect"><transform><location value="160,90,0"/></transform><property name="size" type="vec2" value="320,180"/></shape></scene>"""
        )
        val engine = EngineThread(0xff000000.toInt(), context)
        try {
            engine.effects.first { it.definitions.isNotEmpty() }
            engine.attachDesktop(this, IntSize(320, 180))
            engine.setScene(scene)
            engine.awaitMedia()
            fun pixel() = engine.pixelAt(0.5f, 0.5f) ?: 0
            fun red(argb: Int) = (argb shr 16 and 0xff) > 150 && (argb and 0xff) < 100
            fun blue(argb: Int) = (argb and 0xff) > 150 && (argb shr 16 and 0xff) < 100
            suspend fun at(timeMs: Int) {
                val serial = engine.setView(PreviewView(timeMs, 1f, 0f, 0f, handles = 0))
                while (engine.rendered.value.serial != serial) delay(1)
            }
            engine.setPlaying(true)
            withTimeout(10_000) { var t = 0; while (!red(pixel())) { at(t); t = (t + 33) % 900; delay(5) } }
            val shots = File("build/ui-shots/sharp").apply { mkdirs() }
            suspend fun save(name: String) {
                delay(50)
                engine.frame?.let { javax.imageio.ImageIO.write(it.toAwtImage(), "png", File(shots, "$name.png")) }
            }
            save("1-playing-proxy")
            engine.setPlaying(false)
            val stopped = System.nanoTime()
            at(500)
            assertTrue("right after stopping the preview copy stays", red(pixel()))
            save("2-just-stopped-proxy")
            withTimeout(5_000) { while (!blue(pixel())) delay(5) }
            val waited = (System.nanoTime() - stopped) / 1_000_000
            save("3-paused-original")
            File(shots, "timing.txt").writeText("the original was drawn $waited ms after playback stopped\n")
            assertTrue("the original is drawn after a moment, not at once: $waited ms", waited >= 300)
            withTimeout(5_000) { var t = 533; while (!red(pixel())) { at(t); t = 33 + (t + 33) % 900; delay(5) } }
            withTimeout(5_000) { while (!blue(pixel())) delay(5) }
            engine.setPlaying(true)
            withTimeout(5_000) { var t = 633; while (!red(pixel())) { at(t); t = 33 + (t + 33) % 900; delay(5) } }
            assertEquals("the original rests again while playing", 0, engine.restOriginals())
            context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean(VideoProxies.USE, false).apply()
            VideoProxies.settingChanged()
            withTimeout(5_000) { while (!blue(pixel())) { at(666); delay(5) } }
        } finally {
            engine.close()
        }
    }

    @Test fun proxiesAnOpenProjectUsesSurviveTheStorageLimit() {
        val folder = VideoProxies.dir(context).apply { mkdirs() }
        val now = System.currentTimeMillis()
        val copies = (1..3).map { n ->
            val source = File(this.folder, "kept$n.mp4").apply { writeBytes(ByteArray(10 + n)) }
            val uri = source.toURI().toString()
            val copy = File(folder, "${ProxyRules.key(uri, mediaVersion(context, uri), 360)}.mp4").apply { writeBytes(ByteArray(1 shl 20)); setLastModified(now - n * 60_000L) }
            uri to copy
        }
        val owner = Any()
        try {
            VideoProxies.inUse(owner, setOf(copies[2].first))
            VideoProxies.trim(context, (3L shl 20) / 2)
            assertTrue("the newest copy fits", copies[0].second.isFile)
            assertFalse("an older unused copy goes", copies[1].second.isFile)
            assertTrue("the oldest copy stays while a project uses it", copies[2].second.isFile)
            VideoProxies.inUse(owner, emptySet())
            VideoProxies.trim(context, (3L shl 20) / 2)
            assertFalse("and goes once the project is closed", copies[2].second.isFile)
            assertTrue(copies[0].second.isFile)
        } finally { VideoProxies.inUse(owner, emptySet()) }
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        prefs.edit().remove(VideoProxies.LIMIT).apply()
        assertEquals("the default limit is the old fixed 2 GB", 2, VideoProxies.limitGb(context))
        prefs.edit().putInt(VideoProxies.LIMIT, 3).apply()
        assertEquals(2, VideoProxies.limitGb(context))
        AppSettings(context).proxyLimitGb = 5
        assertEquals(5, VideoProxies.limitGb(context))
        prefs.edit().remove(VideoProxies.LIMIT).apply()
    }

    @Test fun exportUsesThePreviewCopyWhenTheOriginalCannotBeRead() = runBlocking {
        val original = clip("gone.mp4", "blue", "320x180", 1)
        val uri = original.toURI().toString()
        val key = checkNotNull(ProxyRules.key(uri, mediaVersion(context, uri), 360))
        clip("red.mp4", "red", "320x180", 1).copyTo(File(VideoProxies.dir(context).apply { mkdirs() }, "$key.mp4"), overwrite = true)
        val stamp = original.lastModified()
        original.writeBytes(ByteArray(original.length().toInt()))
        original.setLastModified(stamp)
        VideoProxies.settingChanged()
        val scene = Scene.parse(
            """<scene width="320" height="180" fps="30" totalTime="1000" bgcolor="#ff000000">
            <shape id="1" startTime="0" endTime="1000" fillType="media" fillVideo="$uri" outTime="1000" mediaFillMode="stretch" s=".rect"><transform><location value="160,90,0"/></transform><property name="size" type="vec2" value="320,180"/></shape></scene>"""
        )
        val engine = EngineThread(0xff000000.toInt(), context)
        try {
            engine.effects.first { it.definitions.isNotEmpty() }
            engine.attachDesktop(this, IntSize(320, 180))
            engine.setScene(scene)
            engine.awaitMedia()
            fun red(argb: Int) = (argb shr 16 and 0xff) > 150 && (argb and 0xff) < 100
            withTimeout(10_000) {
                while (!red(engine.pixelAt(0.5f, 0.5f) ?: 0)) {
                    val serial = engine.setView(PreviewView(100, 1f, 0f, 0f, handles = 0))
                    while (engine.rendered.value.serial != serial) delay(1)
                }
            }
            val still = checkNotNull(engine.exportSession(scene.toXml()) { still(100, 32, 18) })
            val at = (9 * 32 + 16) * 4
            assertTrue("export ${still.slice(at until at + 4)}", (still[at].toInt() and 0xff) > 150 && (still[at + 2].toInt() and 0xff) < 100)
            val renewed = engine.exportSession(scene.toXml()) {
                val buffer = ByteArray(32 * 18 * 4)
                frameInto(0, 32, 18, buffer)
                engine.simulateGpuLoss = true
                ExportDebug.lostReads.set(1)
                assertEquals(1, frameInto(33, 32, 18, buffer))
                buffer
            }
            assertEquals(1, engine.generation)
            assertTrue("export after a new engine ${renewed.slice(at until at + 4)}", (renewed[at].toInt() and 0xff) > 150 && (renewed[at + 2].toInt() and 0xff) < 100)
        } finally {
            ExportDebug.lostReads.set(0)
            engine.close()
        }
    }

    @Test fun aBackgroundExportEngineUsesTheReadyPreviewCopyWhenTheOriginalCannotBeRead() = runBlocking {
        val original = clip("unreadable.mp4", "blue", "320x180", 1)
        val uri = original.toURI().toString()
        val key = checkNotNull(ProxyRules.key(uri, mediaVersion(context, uri), 360))
        clip("copy.mp4", "red", "320x180", 1).copyTo(File(VideoProxies.dir(context).apply { mkdirs() }, "$key.mp4"), overwrite = true)
        val stamp = original.lastModified()
        original.writeBytes(ByteArray(original.length().toInt()))
        original.setLastModified(stamp)
        VideoProxies.settingChanged()
        val scene = Scene.parse(
            """<scene width="320" height="180" fps="30" totalTime="1000" bgcolor="#ff000000">
            <shape id="1" startTime="0" endTime="1000" fillType="media" fillVideo="$uri" outTime="1000" mediaFillMode="stretch" s=".rect"><transform><location value="160,90,0"/></transform><property name="size" type="vec2" value="320,180"/></shape></scene>"""
        )
        val engine = EngineThread(0xff000000.toInt(), context)
        try {
            engine.effects.first { it.definitions.isNotEmpty() }
            val still = checkNotNull(engine.exportSession(scene.toXml()) { still(100, 32, 18) })
            val at = (9 * 32 + 16) * 4
            assertTrue("export ${still.slice(at until at + 4)}", (still[at].toInt() and 0xff) > 150 && (still[at + 2].toInt() and 0xff) < 100)
        } finally {
            engine.close()
        }
    }
}
