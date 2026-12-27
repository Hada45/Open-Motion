package app.absentmotion.ai

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

class MelFramesTest {
    private val pcm = FloatArray(22050) { n ->
        val kick = if (n >= 11025) 0.6 * sin(2 * PI * 60 * (n - 11025) / 22050) else 0.0
        (0.5 * sin(2 * PI * 440 * n / 22050) + 0.25 * sin(2 * PI * 3000 * n / 22050) + kick).toFloat()
    }

    private fun frames(step: Int): List<FloatArray> {
        val out = ArrayList<FloatArray>()
        val mel = MelFrames { out += it }
        for (from in pcm.indices step step) mel.add(pcm.copyOfRange(from, min(pcm.size, from + step)), min(step, pcm.size - from))
        mel.finish()
        return out
    }

    @Test
    fun theFramesAreTheOnesTheModelLearnedWith() {
        val bands = listOf(0, 1, 2, 10, 16, 17, 18, 40, 66, 68, 90, 127)
        val known = mapOf(
            10 to floatArrayOf(0.127f, 0.188f, 0.287f, 2.108f, 7.628f, 5.607f, 3.894f, 0.062f, 0.031f, 0.044f, 0.021f, 0f),
            25 to floatArrayOf(7.902f, 7.641f, 6.877f, 3.932f, 7.628f, 5.612f, 3.979f, 1.664f, 1.201f, 1.168f, 0.848f, 0.719f),
            40 to floatArrayOf(8.44f, 8f, 6.086f, 1.989f, 7.628f, 5.608f, 3.898f, 0.08f, 0.036f, 0.048f, 0.02f, 0f),
        )
        val found = frames(1000)
        assertEquals(51, found.size)
        for ((at, values) in known) assertArrayEquals("frame $at", values, FloatArray(bands.size) { found[at][bands[it]] }, 0.002f)
    }

    @Test
    fun theSizeOfThePiecesDoesNotMatter() {
        val whole = frames(pcm.size)
        for (step in listOf(37, 441, 5000)) for ((a, b) in whole.zip(frames(step))) assertArrayEquals(a, b, 0f)
    }
}
