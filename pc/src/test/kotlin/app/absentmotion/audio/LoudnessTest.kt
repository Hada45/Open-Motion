package app.absentmotion.audio

import app.absentmotion.Judge
import app.absentmotion.model.Scene
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoudnessTest {
    private fun sine(rate: Int, seconds: Double, db: Double, hz: Double = 1000.0) = FloatArray((rate * seconds).toInt() * 2) { i ->
        (10.0.pow(db / 20) * sin(2 * PI * hz * (i / 2) / rate)).toFloat()
    }

    @Test fun aReferenceToneReadsItsLevel() {
        for (rate in listOf(44100, 48000)) {
            val meter = Loudness(rate)
            meter.add(sine(rate, 5.0, -23.0))
            assertEquals(-23.0, meter.lufs()!!, 0.1)
            assertEquals(10.0.pow(9.0 / 20), meter.gain().toDouble(), 0.02)
        }
    }

    @Test fun silenceStaysSilentAndPeaksStayBelowTheLimit() {
        val quiet = Loudness(48000)
        quiet.add(FloatArray(48000 * 4))
        assertEquals(1f, quiet.gain(), 0f)
        val click = Loudness(48000)
        click.add(sine(48000, 5.0, -40.0).also { it[1000] = 0.9f })
        assertTrue(click.gain() * 0.9f <= 0.892f)
    }

    @Test fun itAgreesWithTheReferenceMeter() {
        val rate = 48000
        val random = Random(4)
        var low = 0.0
        val pcm = FloatArray(rate * 12 * 2) { i ->
            low += (random.nextDouble(-1.0, 1.0) - low) * 0.2
            val part = i / 2 / (rate * 3)
            (low * listOf(0.5, 0.02, 0.25, 0.0005)[part]).toFloat()
        }
        val meter = Loudness(rate)
        pcm.toList().chunked(rate).forEach { meter.add(it.toFloatArray()) }
        val file = File("build/loudness.f32").apply { parentFile.mkdirs() }
        file.writeBytes(ByteBuffer.allocate(pcm.size * 4).order(ByteOrder.LITTLE_ENDIAN).also { b -> pcm.forEach(b::putFloat) }.array())
        val process = ProcessBuilder(Judge.ffmpeg, "-hide_banner", "-nostats", "-f", "f32le", "-ar", "$rate", "-ac", "2", "-i", file.path, "-af", "ebur128", "-f", "null", "-").redirectErrorStream(true).start()
        val text = process.inputStream.bufferedReader().readText()
        val wanted = Regex("I:\\s+(-?[0-9.]+) LUFS").findAll(text).last().groupValues[1].toDouble()
        assertTrue("$wanted and ${meter.lufs()}", abs(wanted - meter.lufs()!!) < 0.15)
    }

    private class QuietTone : PcmSource {
        private val chunk = PcmChunk()
        private var at = 0L
        override val durationUs = 4_000_000L
        override fun seek(us: Long) { at = us * 48_000 / 1_000_000 }
        override fun next(): PcmChunk? {
            if (at >= 4 * 48_000) return null
            chunk.pcm = ShortArray(2048) { (sin(2 * PI * 997 * (at + it / 2) / 48_000) * 600).toInt().toShort() }
            chunk.frames = 1024
            chunk.rate = 48_000
            chunk.ptsUs = at * 1_000_000 / 48_000
            at += 1024
            return chunk
        }
        override fun close() {}
    }

    @Test fun anExportedMixReachesTheTarget() {
        val scene = Scene.parse("""<scene width="100" height="100" fps="30"><audio id="1" src="tone" startTime="0" endTime="4000"/></scene>""")
        OfflineMix({ QuietTone() }, AudioClip.of(scene), Resampler.ULTRA, { _, _ -> null }, FullScale, 48_000).use { mix ->
            runBlocking { mix.evenLoudness(4_000_000) }
            val meter = Loudness(48_000)
            meter.add(mix.floats(0, 4_000_000))
            assertEquals(Loudness.TARGET, meter.lufs()!!, 0.3)
        }
    }
}
