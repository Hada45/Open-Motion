package app.absentmotion.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioClockTest {
    private val ms = 1_000_000L

    @Test fun aRevisedTimestampNeverMovesThePlayheadBack() {
        val clock = AudioClock(1000.0, 48_000)
        assertNull(clock.positionMs(5 * ms))
        clock.stamp(0, 10 * ms)
        assertEquals(1060.0, clock.positionMs(70 * ms)!!, 1e-6)
        clock.stamp(2400, 75 * ms)
        assertEquals(1065.55, clock.positionMs(76 * ms)!!, 1e-6)
        assertEquals(1080.0 + 13.0, clock.positionMs(105 * ms)!!, 1.0)
        assertEquals(1975.0, clock.positionMs(1000 * ms)!!, 1.0)
    }

    @Test fun aWrongFirstEstimateIsCaughtUpWithoutStandingStillOrJumping() {
        for (wrong in listOf(-120, -60, 60, 120)) {
            val clock = AudioClock(1000.0, 48_000)
            clock.latencyNs = (150 + wrong) * ms
            clock.wallStart = 1000 * ms
            var last = 0.0
            for (now in 1000L..3000L step 16) {
                if (now > 1310) clock.stamp((now - 1150) * 48, now * ms)
                val at = clock.positionMs(now * ms)!!
                if (last > 1000.0) assertEquals("$wrong at $now", 16.0, at - last, 2.5)
                last = at
            }
            assertEquals("$wrong", 1000.0 + 3000 - 1150, last, 1.0)
        }
    }

    @Test fun aFarWrongEstimateIsCorrectedAtOnce() {
        val clock = AudioClock(0.0, 48_000)
        clock.latencyNs = 0
        clock.wallStart = 100 * ms
        assertEquals(600.0, clock.positionMs(700 * ms)!!, 1e-6)
        clock.stamp(48 * 100, 700 * ms)
        assertEquals(600.0, clock.positionMs(716 * ms)!!, 1e-6)
        clock.stamp(48 * 1100, 720 * ms)
        assertEquals(1110.0, clock.positionMs(730 * ms)!!, 1e-6)
    }

    @Test fun aStoppedClockStaysWhereItWasLastShown() {
        val clock = AudioClock(1000.0, 48_000)
        clock.stamp(0, 0)
        assertEquals(1100.0, clock.positionMs(100 * ms)!!, 1e-6)
        clock.stamp(2400, 95 * ms)
        clock.stop(96 * ms)
        assertEquals(1100.0, clock.positionMs(500 * ms)!!, 1e-6)
        assertEquals(1100.0, clock.positionMs(900 * ms)!!, 1e-6)
    }

    @Test fun aKnownOutputLatencyHoldsThePictureUntilTheSoundIsHeard() {
        val clock = AudioClock(2000.0, 48_000)
        clock.latencyNs = 80 * ms
        clock.wallStart = 100 * ms
        assertEquals(2000.0, clock.positionMs(150 * ms)!!, 1e-6)
        assertEquals(2000.0, clock.positionMs(180 * ms)!!, 1e-6)
        assertEquals(2050.0, clock.positionMs(230 * ms)!!, 1e-6)
        clock.stamp(48 * 60, 240 * ms)
        assertEquals(2080.0, clock.positionMs(260 * ms)!!, 1e-6)
    }

    @Test fun withoutAnEstimateThePictureWaitsForTheFirstTimestamp() {
        val clock = AudioClock(0.0, 48_000)
        clock.wallStart = 100 * ms
        assertNull(clock.positionMs(400 * ms))
        clock.stamp(48 * 50, 300 * ms)
        assertEquals(150.0, clock.positionMs(400 * ms)!!, 1e-6)
    }

    @Test fun theFirstPresentedFrameMeasuresTheStartLatency() {
        assertEquals(100 * ms, AudioClock.startLatency(4800, 300 * ms, 100 * ms, 48_000))
        assertEquals(0L, AudioClock.startLatency(48_000, 300 * ms, 100 * ms, 48_000))
        assertEquals(AudioClock.MAX_LATENCY_NS, AudioClock.startLatency(0, 5000 * ms, 100 * ms, 48_000))
        val before = HashMap(AudioClock.learned)
        try {
            AudioClock.learned.clear()
            val clock = AudioClock(0.0, 44_100)
            clock.route = 7
            clock.wallStart = 1000 * ms
            clock.stamp(0, 1010 * ms)
            assertEquals(null, AudioClock.learned[7])
            clock.stamp(4410, 1170 * ms)
            assertEquals(70 * ms, AudioClock.learned[7])
            clock.stamp(8820, 1290 * ms)
            assertEquals(70 * ms, AudioClock.learned[7])
            clock.stamp(44_100, 2090 * ms)
            assertEquals(90 * ms, AudioClock.learned[7])
            clock.stamp(88_200, 3190 * ms)
            assertEquals(90 * ms, AudioClock.learned[7])
            assertEquals(null, AudioClock.learned[8])
        } finally {
            AudioClock.learned.clear()
            AudioClock.learned.putAll(before)
        }
    }

    @Test fun anEarlyEstimateNeverMakesThePictureStepBack() {
        val clock = AudioClock(0.0, 48_000)
        clock.latencyNs = 0
        clock.wallStart = 100 * ms
        assertEquals(100.0, clock.positionMs(200 * ms)!!, 1e-6)
        clock.stamp(48 * 50, 200 * ms)
        assertEquals(108.5, clock.positionMs(210 * ms)!!, 1e-6)
        assertEquals(151.0, clock.positionMs(260 * ms)!!, 1e-6)
    }

    @Test fun switchingFromTheWallClockToTheAudioClockDoesNotStepBack() {
        val clock = AudioClock(0.0, 48_000)
        clock.wallStart = 100 * ms
        clock.failed = true
        assertEquals(1600.0, clock.positionMs(1700 * ms)!!, 1e-6)
        clock.failed = false
        clock.stamp(48_000 * 3 / 2, 1700 * ms)
        assertEquals(1608.5, clock.positionMs(1710 * ms)!!, 1e-6)
    }

    @Test fun aStalledWriterCannotAdvancePastTheSubmittedAudio() {
        val clock = AudioClock(1000.0, 48_000)
        clock.submittedFrames = 4800
        clock.stamp(4320, 90 * ms)
        assertEquals(1100.0, clock.positionMs(3000 * ms)!!, 1e-6)
        clock.submittedFrames = 9600
        clock.stamp(5280, 3010 * ms)
        assertEquals(1120.0, clock.positionMs(3020 * ms)!!, 1e-6)
    }

    @Test fun changingThePlaybackSpeedWhilePlayingKeepsSoundAndPictureContinuous() {
        val pace = PlaySpeed(1000.0, 1.0)
        val starts = (0 until 8).map { block ->
            if (block == 4) pace.wanted = 0.5
            pace.block(block * 480L, 48_000, 480)
        }
        assertEquals(listOf(1000.0, 1010.0, 1020.0, 1030.0, 1040.0, 1045.0, 1050.0, 1055.0), starts)
        assertEquals(1030.0, pace.projectMs(1030.0), 1e-9)
        assertEquals(1040.0, pace.projectMs(1040.0), 1e-9)
        assertEquals(1045.0, pace.projectMs(1050.0), 1e-9)
        assertEquals(1055.0, pace.projectMs(1070.0), 1e-9)
    }
}
