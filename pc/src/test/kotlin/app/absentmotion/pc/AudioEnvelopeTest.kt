package app.absentmotion.pc

import app.absentmotion.audio.AudioClip
import app.absentmotion.audio.AudioEnvelope
import app.absentmotion.audio.PcmChunk
import app.absentmotion.audio.PcmSource
import app.absentmotion.model.Scene
import java.io.File
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Assert.*
import org.junit.Test

class AudioEnvelopeTest {
    private class Tone(val hz: Int, val onset: Int) : PcmSource {
        private var at = 0L
        override val durationUs = 2_000_000L
        override fun seek(us: Long) { at = us * 48 / 1000 }
        override fun next(): PcmChunk? {
            if (at >= 96000) return null
            return PcmChunk().apply {
                rate = 48000
                frames = 480
                ptsUs = at * 1000 / 48
                pcm = ShortArray(frames * 2) {
                    if (at < onset * 48) 0 else (sin((at + it / 2) * 2 * PI * hz / rate) * 20000).toInt().toShort()
                }
                at += frames
            }
        }
        override fun close() {}
    }

    private fun clips(attrs: String = "", start: Int = 0, gain: Float = 1f) = AudioClip.of(Scene.parse(
        """<scene width="100" height="100" fps="30"><audio id="1" src="tone" startTime="$start" endTime="999" $attrs><gain value="$gain"/></audio></scene>"""))

    private fun ByteArray.level(frame: Int, band: Int) = get(frame * AudioEnvelope.STRIDE + band).toInt() and 255

    @Test fun tonesAndSilence() {
        val peaks = mutableSetOf<Int>()
        for ((index, hz) in listOf(60, 1000, 8000).withIndex()) {
            val a = AudioEnvelope.analyse(clips(), 100, { Tone(hz, 0) })
            assertTrue(a.level(50, 0) > 245)
            for (band in 1..3) assertTrue("$hz Hz band $band = ${a.level(50, band)}",
                if (band == index + 1) a.level(50, band) > 245 else a.level(50, band) < 5)
            peaks += (4..35).maxBy { a.level(50, it) }
        }
        assertEquals(3, peaks.size)
        assertTrue(AudioEnvelope.analyse(clips(), 100, { Tone(0, 0) }).all { it == 0.toByte() })
    }

    @Test fun startTrimSpeedAndGain() {
        val moved = clips("""inTime="200" speed="2"""", 300, 0.5f)
        assertNotEquals(clips().single().analysisKey(), moved.single().analysisKey())
        val a = AudioEnvelope.analyse(moved, 100, { Tone(1000, 600) })
        assertEquals(0, a.level(46, 0))
        assertTrue(a.level(54, 2) in 120..135)
        assertTrue(a.level(54, 3) < 5)
    }

    @Test fun cacheRejectsBadLength() {
        val f = File("build/test-envelope.bin")
        f.writeBytes(ByteArray(36))
        assertNotNull(AudioEnvelope.read(f, 36))
        assertNull(AudioEnvelope.read(f, 72))
        assertNull(AudioEnvelope.read(f, Int.MAX_VALUE))
        f.delete()
    }
}
