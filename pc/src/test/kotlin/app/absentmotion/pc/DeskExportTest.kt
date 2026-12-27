package app.absentmotion.pc

import android.content.Desk
import app.absentmotion.export.AudioCodec
import app.absentmotion.export.AudioFormat
import app.absentmotion.export.AudioMix
import app.absentmotion.export.AudioSettings
import app.absentmotion.export.Codec
import app.absentmotion.export.Container
import app.absentmotion.export.DeskEncoders
import app.absentmotion.export.DeviceReport
import app.absentmotion.export.ExportAudio
import app.absentmotion.export.ExportDebug
import app.absentmotion.export.ExportKind
import app.absentmotion.export.ExportResult
import app.absentmotion.export.ExportSettings
import app.absentmotion.export.Exporter
import app.absentmotion.export.ImageKind
import app.absentmotion.export.MediaStoreExport
import app.absentmotion.export.StorageFullException
import app.absentmotion.export.Support
import app.absentmotion.export.audioFormatChoices
import app.absentmotion.export.exportSize
import app.absentmotion.export.frameCount
import app.absentmotion.export.frameTimeMs
import app.absentmotion.export.sequenceFrameName
import app.absentmotion.export.watched
import app.absentmotion.export.writePcm
import app.absentmotion.engine.EngineThread
import app.absentmotion.model.Scene
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DeskExportTest {
    private val repo = File("..").canonicalFile
    private val out = File("build/desk-export").canonicalFile

    private fun scene(name: String, ms: Int = 1999): Scene {
        val xml = repo.resolve("testdata/scenes/$name").readText()
            .replace(Regex("totalTime=\"\\d+\""), "totalTime=\"$ms\"")
            .replace("\"testdata/", "\"" + repo.resolve("testdata").toURI().toString().replaceFirst("file:/", "file:///") + "/")
        return Scene.parse(xml)
    }

    private fun run(vararg args: String): String {
        val process = ProcessBuilder(*args).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        return process.inputStream.bufferedReader().readText().also { process.waitFor() }
    }

    private fun probe(file: File): JSONObject = JSONObject(run(app.absentmotion.Judge.ffprobe, "-v", "error", "-count_frames", "-show_streams", "-show_format", "-of", "json", file.path))

    private fun streams(file: File) = probe(file).getJSONArray("streams").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    private fun ExportResult.file() = uris.first().toFile()!!

    private fun frames(file: File, name: String, vararg at: Double) = at.forEachIndexed { i, t ->
        run(app.absentmotion.Judge.ffmpeg, "-v", "error", "-ss", "$t", "-i", file.path, "-frames:v", "1", "-y", out.resolve("$name-$i.png").path)
    }

    @Test fun exportsEveryKind() = runBlocking {
        out.deleteRecursively()
        out.mkdirs()
        System.setProperty("am.exports", out.resolve("home").path)
        System.setProperty("am.data", out.resolve("data").path)
        val engine = EngineThread(0xff000000.toInt(), Desk.context)
        val exporter = Exporter(Desk.context, engine, MediaStoreExport(Desk.context))
        val report = StringBuilder()
        suspend fun export(kind: ExportKind, scene: Scene, s: ExportSettings, name: String): ExportResult {
            val started = System.nanoTime()
            val result = exporter.export(kind, scene, s, 15, name) {}
            report.append("$name: ${result.uris.size} file(s) in ${(System.nanoTime() - started) / 1_000_000} ms, problems=${result.verification?.problems?.size ?: "-"}, where=${result.where}\n")
            assertTrue("$name verification ${result.verification?.problems}", result.verification?.ok != false)
            return result
        }
        try {
            val styles = scene("styles.xml")
            val sound = AudioSettings(AudioCodec.Aac, 128, 48000, 2)
            for ((codec, container) in listOf(Codec.H264 to Container.Mp4, Codec.Hevc to Container.Mov, Codec.Av1 to Container.Mkv, Codec.Vp9 to Container.WebM).filter { (c, _) -> c != Codec.Hevc || DeskEncoders.video(c).any { DeskEncoders.works(it, ExportSettings(540, 30, c), 540, 960) } }) {
                val r = export(ExportKind.Video, styles, ExportSettings(if (codec == Codec.H264) 1080 else 540, 30, codec, container = container), "styles-${codec.name}")
                val v = streams(r.file()).first { it.getString("codec_type") == "video" }
                report.append("  ${v.getString("codec_name")} ${v.getInt("width")}x${v.getInt("height")} frames=${v.optString("nb_read_frames")} duration=${probe(r.file()).getJSONObject("format").getString("duration")}\n")
                assertEquals(60, v.getString("nb_read_frames").toInt())
                frames(r.file(), "styles-${codec.name}", 0.0, 1.0, 1.95)
            }
            val media = scene("media.xml")
            val withSound = export(ExportKind.Video, media, ExportSettings(720, 30, audio = sound), "media-H264")
            val ms = streams(withSound.file())
            report.append("  " + ms.joinToString { "${it.getString("codec_type")}:${it.getString("codec_name")} ${it.optString("duration")}s frames=${it.optString("nb_read_frames")}" } + "\n")
            assertTrue(ms.any { it.getString("codec_name") == "aac" })
            frames(withSound.file(), "media-H264", 0.5, 1.5)
            val opus = export(ExportKind.Video, media, ExportSettings(360, 24, Codec.Vp9, container = Container.WebM, audio = sound.copy(codec = AudioCodec.Opus)), "media-VP9")
            assertTrue(streams(opus.file()).any { it.getString("codec_name") == "opus" })
            val gif = export(ExportKind.Gif, scene("text.xml"), ExportSettings(360, 15), "text-gif")
            val g = streams(gif.file()).first()
            report.append("  gif ${g.getInt("width")}x${g.getInt("height")} frames=${g.optString("nb_read_frames")}\n")
            assertEquals(30, g.getString("nb_read_frames").toInt())
            frames(gif.file(), "text-gif", 0.0, 1.0)
            val png = export(ExportKind.Frame, media, ExportSettings(360, 30), "media-frame")
            assertTrue(png.file().name.endsWith(".png"))
            for (kind in listOf(ImageKind.Jpeg, ImageKind.Webp, ImageKind.WebpLossless, ImageKind.Bmp)) {
                val r = export(ExportKind.FrameAs, styles, ExportSettings(360, 30, image = kind), "styles-${kind.name}")
                val p = streams(r.file()).first()
                report.append("  ${kind.name}: ${p.getString("codec_name")} ${p.getInt("width")}x${p.getInt("height")} ${r.file().length()} bytes\n")
            }
            val sequence = export(ExportKind.Sequence, scene("text.xml"), ExportSettings(360, 10), "text-sequence")
            assertEquals(20, sequence.uris.size)
            for (format in AudioFormat.entries) {
                val r = export(ExportKind.Audio, media, ExportSettings(360, 30, audio = sound, audioFormat = format), "media-audio-${format.name}")
                val a = streams(r.file()).first()
                report.append("  ${format.name}: ${a.getString("codec_name")} ${a.optString("sample_rate")} Hz ${a.optInt("channels")} ch ${probe(r.file()).getJSONObject("format").getString("duration")} s\n")
            }
            val cancelled = async(kotlinx.coroutines.Dispatchers.Default) { exporter.export(ExportKind.Video, scene("styles.xml", 9999), ExportSettings(2160, 60), 0, "cancelled") {} }
            kotlinx.coroutines.delay(1500)
            cancelled.cancel()
            val stopped = runCatching { cancelled.await() }.exceptionOrNull()
            report.append("cancel: ${stopped?.javaClass?.simpleName}, left: ${out.resolve("home/${app.absentmotion.desk.DeskOs.videosFolder}/AbsentMotion").list()?.filter { it.startsWith("cancelled") || it.endsWith(".part") }}\n")
            assertTrue("cancel gave $stopped", stopped is kotlinx.coroutines.CancellationException)
            assertTrue(out.resolve("home/${app.absentmotion.desk.DeskOs.videosFolder}/AbsentMotion").list()!!.none { it.startsWith("cancelled") || it.endsWith(".part") })
            val pack = export(ExportKind.Package, media, ExportSettings(360, 30), "media-package")
            java.util.zip.ZipFile(pack.file()).use { zip -> report.append("  package entries: ${zip.entries().toList().map { it.name }}\n"); assertNotNull(zip.getEntry("project.xml")) }
        } finally {
            out.resolve("report.txt").writeText(report.toString())
            engine.close()
        }
    }

    @Test fun anExportedXmlDoesNotTellTheAccountName() = runBlocking {
        val before = System.getProperty("user.home")
        val folder = File("build/xml-export").canonicalFile.also { it.deleteRecursively() }
        System.setProperty("user.home", folder.resolve("Max Muster").path)
        System.setProperty("am.exports", folder.resolve("out").path)
        val engine = EngineThread(0xff000000.toInt(), Desk.context)
        try {
            val clip = android.net.Uri.fromFile(folder.resolve("Max Muster/Videos/my clip.mp4")).toString()
            val scene = Scene.parse("""<scene width="640" height="360" fps="30" totalTime="999"><media uri="$clip" filename="my clip.mp4" type="video/mp4" size="5"/><shape id="1" startTime="0" endTime="999" fillType="media" fillVideo="$clip" s=".rect"/></scene>""")
            val exporter = Exporter(Desk.context, engine, MediaStoreExport(Desk.context))
            val file = exporter.export(ExportKind.Xml, scene, ExportSettings(360, 30), 0, "shared") {}.file()
            val text = file.readText()
            assertTrue(text, "Muster" !in text)
            val uri = Scene.parse(text).layers.single().node["fillVideo"]!!
            assertEquals("file:///~/Videos/my%20clip.mp4", uri)
            assertEquals("my clip.mp4", Scene.parse(text).media(uri)?.filename)
            assertEquals(file.length(), exporter.measureBytes(ExportKind.Xml, scene, ExportSettings(360, 30), 0))
        } finally {
            System.setProperty("user.home", before)
            engine.close()
            folder.deleteRecursively()
        }
    }

    @Test fun movKeepsPcmSoundUncompressed() = runBlocking {
        val dir = File("build/desk-export-pcm").canonicalFile.also { it.deleteRecursively(); it.mkdirs() }
        System.setProperty("am.exports", dir.resolve("home").path)
        System.setProperty("am.data", dir.resolve("data").path)
        val engine = EngineThread(0xff000000.toInt(), Desk.context)
        try {
            val s = ExportSettings(360, 30, container = Container.Mov, audio = AudioSettings(AudioCodec.Pcm, 128, 48000, 2))
            val file = Exporter(Desk.context, engine, MediaStoreExport(Desk.context)).export(ExportKind.Video, scene("media.xml"), s, 15, "pcm") {}.file()
            val sound = streams(file).first { it.getString("codec_type") == "audio" }
            assertEquals("pcm_s16le", sound.getString("codec_name"))
            assertEquals("sowt", sound.getString("codec_tag_string"))
            assertEquals(2.0, sound.getString("duration").toDouble(), 0.001)
        } finally {
            engine.close()
        }
    }

    @Test fun framesDrawnAheadMatchFramesDrawnOneByOne() = runBlocking {
        val scene = scene("media.xml", 999)
        val s = ExportSettings(360, 30)
        val (w, h) = exportSize(scene, s.shortSide, even = true)
        val frames = frameCount(scene, s.fps)
        val engine = EngineThread(0xff000000.toInt(), Desk.context)
        try {
            engine.effects.first { it.definitions.isNotEmpty() }
            val waited = ArrayList<ByteArray>()
            engine.exportSession(scene.toXml(), s.smoothing, s.fps) {
                for (k in 0 until frames) waited += ByteArray(w * h * 4).also { assertTrue(stillInto(frameTimeMs(scene, s.fps, k), w, h, it)) }
            }
            val ahead = ArrayList<ByteArray>()
            engine.exportSession(scene.toXml(), s.smoothing, s.fps) {
                val buffer = ByteArray(w * h * 4)
                for (k in 0 until frames) {
                    assertEquals(if (k == 0) 0 else 1, frameInto(frameTimeMs(scene, s.fps, k), w, h, buffer))
                    if (k > 0) ahead += buffer.copyOf()
                }
                assertEquals(1, lastFrameInto(buffer))
                ahead += buffer.copyOf()
                assertEquals(0, lastFrameInto(buffer))
                assertEquals(0, frameInto(0, w, h, buffer))
                assertEquals(0, lastFrameInto(null))
                assertEquals(0, lastFrameInto(buffer))
            }
            assertEquals(frames, ahead.size)
            for (k in 0 until frames) assertTrue("frame $k is not the same picture", waited[k].contentEquals(ahead[k]))
            assertTrue(!waited.first().contentEquals(waited.last()))
            assertTrue(waited.first().any { it.toInt() != 0 })
        } finally {
            engine.close()
        }
    }

    @Test fun audioPreparationKeepsTheStallWatchFed() = runBlocking {
        val file = File("build/desk-pcm").canonicalFile.also { it.mkdirs() }.resolve("mix.pcm")
        val slow: AudioMix = { from, to -> Thread.sleep(20); ShortArray(((to - from) * 44100 / 1_000_000 * 2).toInt()) }
        val seen = ArrayList<Float>()
        watched(50) { alive -> writePcm(slow, 10_000_000, 44100, file) { seen += it; alive() } }
        assertEquals(10L * 44100 * 4, file.length())
        assertEquals(20, seen.size)
        assertEquals(1f, seen.last())
        file.delete()
        ExportDebug.fakeFreeBytes = 10L * 44100 * 4
        try {
            assertTrue(runCatching { writePcm(slow, 10_000_000, 44100, file) {} }.exceptionOrNull() is StorageFullException)
            assertTrue(!file.exists())
        } finally {
            ExportDebug.fakeFreeBytes = -1
        }
    }

    @Test fun eachSequenceGetsItsOwnFolder() = runBlocking {
        val home = File("build/desk-sequence").canonicalFile.also { it.deleteRecursively() }
        System.setProperty("am.exports", home.path)
        val engine = EngineThread(0xff000000.toInt(), Desk.context)
        try {
            val exporter = Exporter(Desk.context, engine, MediaStoreExport(Desk.context))
            val takes = listOf(scene("text.xml", 299), scene("text.xml", 199)).map { it to exporter.export(ExportKind.Sequence, it, ExportSettings(180, 10), 0, "Repeat") {} }
            val dirs = takes.map { (_, r) -> r.uris.map { it.toFile()!!.parentFile }.distinct().single() }
            assertEquals(listOf("Repeat", "Repeat (2)"), dirs.map { it.name })
            takes.zip(dirs).forEach { (take, dir) ->
                assertEquals(List(frameCount(take.first, 10)) { sequenceFrameName(it, "png") }, dir.list()!!.sorted())
                assertTrue(take.second.where, take.second.where.endsWith(dir.name))
            }
        } finally {
            engine.close()
        }
    }

    @Test fun monoOpusIsNotOfferedAboveWhatTheEncoderTakes() {
        DeskEncoders.seedReport(Desk.context)
        val report = DeviceReport.fromJson(JSONObject(Desk.context.getSharedPreferences("export_device", 0).getString("report", null)!!))
        val mono = AudioSettings(AudioCodec.Opus, 320, 48000, 1)
        val ogg = ExportSettings(360, 30, audio = mono, audioFormat = AudioFormat.Ogg)
        assertNotNull(report.checkAudioOnly(ogg))
        assertNull(report.checkAudioOnly(ogg.copy(audio = mono.copy(channels = 2))))
        assertNull(report.checkAudioOnly(ogg.copy(audio = mono.copy(bitrateKbps = 256))))
        for (format in listOf(AudioFormat.Flac, AudioFormat.Flac24)) {
            assertNull(report.checkAudioOnly(ogg.copy(audioFormat = format, audio = mono.copy(channels = 2))))
            assertTrue(audioFormatChoices { report.encodersFor(it).isNotEmpty() }.first { it.value == format }.enabled)
        }
        val webm = ExportSettings(360, 30, Codec.Vp9, container = Container.WebM, audio = mono)
        val support = report.check(webm, 640, 360) as Support.Unsupported
        assertEquals(mono.copy(bitrateKbps = 256), support.suggestion?.audio)
    }
}
