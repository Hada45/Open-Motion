package app.absentmotion.pc

import android.content.Desk
import app.absentmotion.Judge
import app.absentmotion.engine.EngineThread
import app.absentmotion.export.AudioCodec
import app.absentmotion.export.AudioSettings
import app.absentmotion.export.ExportKind
import app.absentmotion.export.ExportSettings
import app.absentmotion.export.Exporter
import app.absentmotion.export.MediaStoreExport
import app.absentmotion.model.Scene
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class ExportSyncTest {
    private val dir = File("build/export-sync").canonicalFile

    private fun run(vararg args: String): ByteArray {
        val process = ProcessBuilder(*args).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        return process.inputStream.readBytes().also { process.waitFor() }
    }

    private fun clicks(file: File, rate: Int) {
        val pcm = ByteBuffer.allocate(44 + rate * SECONDS * 4).order(ByteOrder.LITTLE_ENDIAN)
        pcm.put("RIFF".toByteArray()).putInt(36 + rate * SECONDS * 4).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2)
            .putInt(rate).putInt(rate * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(rate * SECONDS * 4)
        for (i in 0 until rate * SECONDS) {
            val since = i % rate
            val v = if (i >= rate && since < rate / 50) (sin(2 * PI * 1000 * since / rate) * 24000).toInt() else 0
            repeat(2) { pcm.putShort(v.toShort()) }
        }
        file.writeBytes(pcm.array())
    }

    private fun starts(loud: (Int) -> Boolean, count: Int, gap: Int): List<Int> {
        val out = mutableListOf<Int>()
        var last = -gap
        for (i in 0 until count) if (loud(i)) { if (i - last >= gap) out += i; last = i }
        return out
    }

    @Test fun soundAndPictureStayTogetherInTheExportedFile() = runBlocking {
        dir.deleteRecursively()
        dir.mkdirs()
        System.setProperty("am.exports", dir.resolve("home").path)
        System.setProperty("am.data", dir.resolve("data").path)
        val engine = EngineThread(0xff000000.toInt(), Desk.context)
        val wrong = mutableListOf<String>()
        try {
            for ((kind, rate) in listOf("wav" to 44100, "wav" to 48000, "mp3" to 44100, "m4a" to 48000)) {
                val wav = dir.resolve("clicks$rate.wav").also { clicks(it, rate) }
                val sound = if (kind == "wav") wav else dir.resolve("clicks$rate.$kind").also { run(Judge.ffmpeg, "-v", "error", "-y", "-i", wav.path, "-b:a", "192k", it.path) }
                assertTrue("$kind was not made", sound.length() > 1000)
                for (cut in listOf(0, 700)) for ((fps, codecRate, bits) in listOf(Triple(60, 44100, 192), Triple(30, 48000, 128), Triple(60, 48000, 320))) {
                    val uri = sound.toURI().toString()
                    val flashes = (1 until SECONDS).joinToString("") {
                        """<shape id="${10 + it}" startTime="${it * 1000}" endTime="${it * 1000 + 100}" fillType="color" s=".rect"><transform><location value="160,90,0"/></transform><property name="size" type="vec2" value="160,90"/><fillColor value="#ffffffff"/></shape>"""
                    }
                    val scene = Scene.parse("""<scene title="sync" width="320" height="180" exportWidth="320" exportHeight="180" fps="$fps" totalTime="${SECONDS * 1000 - 1}" bgcolor="#ff000000"><audio id="1" label="clicks" startTime="$cut" endTime="${SECONDS * 1000 - 1}" src="$uri" inTime="$cut" outTime="${SECONDS * 1000}"/>$flashes</scene>""")
                    val name = "$kind-$rate-$cut-$fps-$codecRate-$bits"
                    val file = Exporter(Desk.context, engine, MediaStoreExport(Desk.context))
                        .export(ExportKind.Video, scene, ExportSettings(180, fps, audio = AudioSettings(AudioCodec.Aac, bits, codecRate, 2)), 15, name) {}.uris.first().toFile()!!
                    val pcm = ByteBuffer.wrap(run(Judge.ffmpeg, "-v", "error", "-i", file.path, "-map", "0:a", "-ac", "1", "-ar", "48000", "-f", "s16le", "-")).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    val heard = starts({ abs(pcm[it].toInt()) > 4000 }, pcm.limit(), 4800).map { it / 48.0 }
                    val grey = run(Judge.ffmpeg, "-v", "error", "-i", file.path, "-map", "0:v", "-vf", "scale=2:2,format=gray", "-fps_mode", "passthrough", "-f", "rawvideo", "-")
                    val seen = starts({ grey[it * 4].toInt() and 255 > 128 }, grey.size / 4, 2).map { it * 1000.0 / fps }
                    println("sync $name seen=${seen.map { "%.1f".format(it) }} heard=${heard.map { "%.1f".format(it) }}")
                    if (seen.size != SECONDS - 1 || heard.size != SECONDS - 1) wrong += "$name: ${seen.size} flashes, ${heard.size} clicks"
                    else for (k in seen.indices) if (abs(seen[k] - (k + 1) * 1000.0) > 1 || abs(heard[k] - (k + 1) * 1000.0) > 3) wrong += "$name: flash ${seen[k]} ms, click ${heard[k]} ms"
                }
            }
        } finally {
            engine.close()
        }
        assertEquals(emptyList<String>(), wrong)
    }

    private companion object { const val SECONDS = 5 }
}
