package app.absentmotion.editor

import app.absentmotion.ui.editor.PlayPace
import org.junit.Assert.assertEquals
import org.junit.Test

class PlayPaceTest {
    private fun PlayPace.play(scene: Any, vararg ms: Double) = apply { start(scene); ms.forEach { drawn(it, 60) } }

    @Test
    fun fastPlaybackStaysSharp() = assertEquals(1, PlayPace().play("a", 8.0, 30.0, 200.0, 12.0, 40.0, 40.0, 40.0, 10.0).divisor)

    @Test
    fun slightlySlowPlaybackWaitsForFourSamples() {
        val pace = PlayPace().play("a", 40.0, 40.0, 40.0)
        assertEquals(1, pace.divisor)
        pace.drawn(40.0, 60)
        assertEquals(2, pace.divisor)
    }

    @Test
    fun freezingPlaybackIsLoweredSoonAndRemembered() {
        val scene = Any()
        val pace = PlayPace().play(scene, 215.0, 215.0, 210.0, 210.0, 18.0)
        assertEquals(4, pace.divisor)
        assertEquals(4, pace.play(scene, 18.0).divisor)
        assertEquals(1, pace.play(Any()).divisor)
    }

    @Test
    fun quickPicturesGetSharpAgainNextTime() {
        val scene = Any()
        val pace = PlayPace().play(scene, 215.0, 215.0, 210.0, 210.0, 2.0)
        assertEquals(2, pace.play(scene, 2.0).divisor)
        assertEquals(1, pace.play(scene).divisor)
    }
}
