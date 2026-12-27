package app.absentmotion.audio

import app.absentmotion.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AudioFixesTest {
    @Test fun underwaterPresetDoesNotUseAResonantLowPassSpike() {
        val underwater = AudioPresets.single { it.name == R.string.audio_preset_underwater }
        val lowPass = underwater.effects.single { it.kind == FxKind.LowPass }
        val resonance = lowPass[FxKind.LowPass.params[1]]
        assertTrue("expected non-resonant lowpass, got $resonance", resonance <= 1.0f)
        val spec = underwater.effects.spec()!!
        assertEquals(0.70710677f, spec.values[3], 1e-4f)
    }

    @Test fun voiceRampsVolumeChangesAcrossBlocksWithoutAStep() {
        val voice = Voice()
        val count = 256
        val dst1 = FloatArray(count * 2)
        val dst2 = FloatArray(count * 2)
        voice.begin(100.0, 1.0, count)
        voice.win.fill(1f)
        voice.render(dst1, 0, count, 100.0, 1.0, 0.2f, 0.2f, Resampler.LOW, 50.0, 1.0, 1000.0)
        voice.begin(100.0 + count, 1.0, count)
        voice.win.fill(1f)
        voice.render(dst2, 0, count, 100.0 + count, 1.0, 1.0f, 1.0f, Resampler.LOW, 50.0 + count, 1.0, 1000.0)
        val endGain = dst1[(count - 1) * 2]
        val startGain = dst2[0]
        val lateGain = dst2[(count - 1) * 2]
        assertEquals(0.2f, endGain, 1e-3f)
        assertTrue("expected smooth ramp at block start, got $startGain after $endGain", abs(startGain - endGain) < 0.05f)
        assertEquals(1.0f, lateGain, 1e-3f)
    }

    @Test fun aKeyedVolumeRampsFromTheLastBlockToo() {
        val voice = Voice()
        val count = 256
        val out = List(3) { FloatArray(count * 2) }
        val points = (count + AudioClip.GAIN_STEP - 1) / AudioClip.GAIN_STEP + 1
        for ((n, gains) in listOf(null, FloatArray(points) { 1f - 0.1f * it / (points - 1) }, null).withIndex()) {
            voice.begin(100.0 + n * count, 1.0, count)
            voice.win.fill(1f)
            voice.render(out[n], 0, count, 100.0 + n * count, 1.0, if (n == 0) 0.2f else 0.9f, 0.9f.takeIf { n > 0 } ?: 0.2f, Resampler.LOW, 50.0 + n * count, 1.0, 5000.0, gains)
        }
        assertTrue(abs(out[1][0] - out[0][(count - 1) * 2]) < 0.05f)
        assertEquals(0.9f, out[1][(count - 1) * 2], 0.01f)
        assertEquals(0.9f, out[2][0], 0.01f)
    }
}
