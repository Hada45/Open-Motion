package app.absentmotion.ai

import android.content.Context
import app.absentmotion.audio.PcmDecoder
import app.absentmotion.model.Layer
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.pc.engine.DesktopEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.Random
import kotlin.math.abs
import kotlin.math.log10

class DeskStemsDepthTest {
    private val folder: File? = System.getenv("AM_MODELS_10")?.let(::File)
    private val out = File(System.getProperty("java.io.tmpdir"), "stems-depth").apply { mkdirs() }

    private fun app(vararg models: AiModel): Context {
        val dir = File(out, "app")
        val app = object : Context() {
            override val filesDir: File get() = File(dir, "files")
            override val cacheDir: File get() = File(dir, "cache").apply { mkdirs() }
        }
        for (model in models) {
            model.dir(app).mkdirs()
            model.files.forEach { File(folder, it.name).copyTo(model.file(app, it.name), overwrite = true) }
            assertTrue(model.installed(app))
        }
        return app
    }

    private fun usable(model: AiModel) = folder != null && model.files.all { File(folder, it.name).length() == it.bytes }

    @Test fun bothPartsAddUpToTheSoundAndStayInTime() = runBlocking {
        val random = Random(5)
        for (hops in listOf(1, 3, 447, 448, 476, 480, 481, 900)) for (share in listOf(1f, 0.25f)) {
            val mix = ShortArray(2 * STEM_HOP * hops) { (random.nextGaussian() * 5000).toInt().coerceIn(-20000, 20000).toShort() }
            var at = 0
            val voice = ArrayList<ShortArray>()
            val rest = ArrayList<ShortArray>()
            splitSound({ if (at == hops) null else mix.copyOfRange(2 * STEM_HOP * at, 2 * STEM_HOP * ++at) }, { sizes -> FloatArray(sizes.size) { share } }) { a, b -> voice += a; rest += b }
            assertEquals("hops of $hops", hops, voice.size)
            for (h in 0 until hops) for (i in 0 until 2 * STEM_HOP) {
                val m = mix[2 * STEM_HOP * h + i]
                assertTrue("$hops hops, share $share, hop $h", abs(voice[h][i] - m * share) <= 2)
                assertEquals(m.toInt(), voice[h][i] + rest[h][i])
            }
        }
    }

    @Test fun aVoiceIsTakenOutOfTheMusic() = runBlocking {
        assumeTrue(usable(AiModel.SoundSplit))
        val sounds = File(folder, "../models/out/spleeter_2stems").canonicalFile
        val app = app(AiModel.SoundSplit)
        val started = System.nanoTime()
        val mix = File(sounds, "test_mix.wav")
        val (voice, rest) = SoundSplit.run(app, android.net.Uri.fromFile(mix).toString()) { _, _ -> }
        println("split 20 s in %.1f s".format((System.nanoTime() - started) / 1e9))
        fun load(file: File): FloatArray = PcmDecoder(app, android.net.Uri.fromFile(file).toString()).use { d ->
            val all = ArrayList<Float>()
            while (true) { val c = d.next() ?: break; for (i in 0 until 2 * c.frames) all += c.pcm[i] / 32768f }
            all.toFloatArray()
        }
        fun close(real: FloatArray, got: FloatArray): Double {
            val n = minOf(real.size, got.size)
            var dot = 0.0
            var power = 0.0
            for (i in 0 until n) { dot += real[i].toDouble() * got[i]; power += real[i].toDouble() * real[i] }
            val scale = dot / power
            var signal = 0.0
            var noise = 0.0
            for (i in 0 until n) { val t = real[i] * scale; signal += t * t; noise += (got[i] - t) * (got[i] - t) }
            return 10 * log10(signal / noise)
        }
        val before = close(load(File(sounds, "test_true_voice.wav")), load(mix))
        val sung = close(load(File(sounds, "test_true_voice.wav")), load(voice.file))
        val played = close(load(File(sounds, "test_true_background.wav")), load(rest.file))
        println("voice %.1f dB (mix %.1f dB), rest %.1f dB".format(sung, before, played))
        assertTrue(sung > 13 && played > 13)
        assertTrue(abs(voice.declaration.duration - 20_000_000L) < 40_000)
    }

    @Test fun theNewSoundLayersPlayWhereTheClipPlaysAndTheClipIsMuted() {
        fun media(name: String) = AiMedia(File(name), MediaDeclaration(XmlNode("media", mapOf("uri" to "file:///$name", "type" to "audio/wav"))))
        val scene = Scene.parse("""<scene width="640" height="360" fps="30" totalTime="9000"><shape id="1" label="Song" startTime="500" endTime="4500" inTime="1200" speed="1.5" fillType="media" fillVideo="file:///clip.mp4" s=".rect"/></scene>""")
        val next = scene.withSplitSound(scene.layers[0], media("v.wav"), media("r.wav"), "Voice", "Music")!!
        assertEquals(listOf("Song", "Song - Music", "Song - Voice"), next.layers.map { it.label })
        for (l in next.layers.drop(1)) assertEquals(listOf("audio", "500", "4500", "1200", "1.5"), listOf(l.kind, l.node["startTime"], l.node["endTime"], l.node["inTime"], l.node["speed"]))
        assertEquals(3, next.layers.map { it.id }.toSet().size)
        assertEquals(0f, next.layers[0].node.child("gain")!!["value"]!!.toFloat())
        assertEquals(null, next.layers[2].node.child("gain"))
    }

    private fun photo(name: String) = File(folder, "../../thumbs60/$name").canonicalFile

    @Test fun aPhotoGetsADepthMapAndMovesInDepth() = runBlocking {
        assumeTrue(usable(AiModel.Depth))
        val app = app(AiModel.Depth)
        for (file in photo("").listFiles()!!.filter { it.name.startsWith("source-") && it.extension == "jpg" }) {
            val image = javax.imageio.ImageIO.read(file)
            val uri = android.net.Uri.fromFile(file).toString()
            val media = MediaDeclaration(XmlNode("media", mapOf("uri" to uri, "type" to "image/jpeg", "width" to "${image.width}", "height" to "${image.height}", "orientation" to "0")))
            val w = 640
            val h = 640 * image.height / image.width
            val scene = Scene.parse("""<scene width="$w" height="$h" fps="30" totalTime="2000"><shape id="1" label="Photo" startTime="0" endTime="2000" fillType="media" fillImage="$uri" s=".rect"><transform><location value="${w / 2},${h / 2}"/></transform><property name="size" type="vec2" value="$w,$h"/></shape></scene>""").withMedia(media)
            for (look in DepthLook.entries) {
                val started = System.nanoTime()
                val depth = DepthMap.run(app, scene.layers[0], media, look == DepthLook.Move) { _, _ -> }
                println("${file.name} ${image.width}x${image.height} $look %.2f s".format((System.nanoTime() - started) / 1e9))
                val (next, shown) = scene.withDepth(scene.layers[0], depth.declaration, look, "Depth", "3D")!!
                assertEquals(next.layers.last().id, shown)
                File(out, "${file.nameWithoutExtension}-$look.xml").writeText(next.toXml())
                depth.file.copyTo(File(out, "${file.nameWithoutExtension}-$look-map.png"), overwrite = true)
                DesktopEngine(File("../shared/assets"), File("..").canonicalFile).use { engine ->
                    engine.setScene(next)
                    for (ms in if (look == DepthLook.Move) listOf(0, 1000, 1990) else listOf(0)) javax.imageio.ImageIO.write(engine.render(ms, w, h), "png", File(out, "${file.nameWithoutExtension}-$look-$ms.png"))
                }
            }
        }
    }

    @Test fun aVideoGetsADepthMapOfEveryFrame() = runBlocking {
        val clip = System.getenv("AM_DEPTH_CLIP")?.let(::File)
        assumeTrue(usable(AiModel.Depth) && clip != null)
        val app = app(AiModel.Depth)
        val uri = android.net.Uri.fromFile(clip!!).toString()
        val media = MediaDeclaration(XmlNode("media", mapOf("uri" to uri, "type" to "video/mp4", "width" to "640", "height" to "360", "orientation" to "0", "fphs" to "3000", "duration" to "10000000")))
        val scene = Scene.parse("""<scene width="640" height="360" fps="30" totalTime="2000"><shape id="1" label="Clip" startTime="0" endTime="2000" inTime="3000" fillType="media" fillVideo="$uri" s=".rect"><transform><location value="320,180"/></transform><property name="size" type="vec2" value="640,360"/></shape></scene>""").withMedia(media)
        for (look in DepthLook.entries) {
            val started = System.nanoTime()
            val depth = DepthMap.run(app, scene.layers[0], media, look == DepthLook.Move) { _, _ -> }
            println("video $look %.1f s".format((System.nanoTime() - started) / 1e9))
            depth.file.copyTo(File(out, "clip-$look-map.mp4"), overwrite = true)
            val next = scene.withDepth(scene.layers[0], depth.declaration, look, "Depth", "3D")!!.first
            DesktopEngine(File("../shared/assets"), File("..").canonicalFile).use { engine ->
                val inside = next.layers.last().node.child("scene")
                engine.setScene(if (inside == null) next else Scene(next.node.copy(children = next.node.children.filter { it.name == "media" } + inside.children)))
                for (ms in listOf(0, 700, 1400, 1950)) javax.imageio.ImageIO.write(engine.render(ms, 640, 360), "png", File(out, "clip-$look-$ms.png"))
            }
        }
    }
}
