package app.absentmotion.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

class BeatGridTest {
    private val rate = 22050
    private val random = Random(5)

    private fun FloatArray.kick(at: Double, level: Double = 0.9) = play(at, 0.3) { t -> level * sin(2 * PI * (50 * t + 1.6 * (1 - exp(-t * 40)))) * exp(-t * 9) }
    private fun FloatArray.clap(at: Double, level: Double = 0.6) = play(at, 0.12) { t -> level * random.nextGaussian() * exp(-t * 32) }
    private fun FloatArray.bell(at: Double, hz: Double) = play(at, 0.2) { t -> 0.2 * sin(2 * PI * hz * t) * exp(-t * 14) }

    private fun FloatArray.play(at: Double, seconds: Double, wave: (Double) -> Double) {
        val from = (at * rate).roundToInt()
        for (k in 0 until (seconds * rate).toInt()) if (from + k in indices) this[from + k] += wave(k.toDouble() / rate).toFloat()
    }

    private fun attacks(pcm: FloatArray) = AttackMeter(rate).also { meter ->
        for (from in pcm.indices step 5000) meter.add(pcm.copyOfRange(from, minOf(pcm.size, from + 5000)), minOf(5000, pcm.size - from))
    }.attacks()

    private fun guide(seconds: Double, beats: List<Double>, downs: List<Double>, late: Double = 0.012): BeatGuide {
        fun curve(marks: List<Double>) = FloatArray((seconds * 50).toInt() + 1) { -8f }.also { out ->
            for (t in marks) {
                val c = ((t + late) * 50).roundToInt()
                for ((i, v) in listOf(-1 to 1f, 0 to 6f, 1 to 1f)) if (c + i in out.indices) out[c + i] = v
            }
        }
        return BeatGuide(curve(beats), curve(downs))
    }

    private fun every(from: Double, step: Double, until: Double) = generateSequence(from) { it + step }.takeWhile { it < until }.toList()

    private fun List<BeatHit>.seconds() = map { it.atMs / 1000 }
    private fun List<Double>.missing(truth: List<Double>, near: Double) = truth.filter { t -> none { abs(it - t) <= near } }

    private class Song(val pcm: FloatArray, val beats: List<Double>, val snares: List<Double>, val seconds: Double)

    private fun phonk(bpm: Double = 130.0, start: Double = 1.7, seconds: Double = 60.0, end: Double = 57.0): Song {
        val pcm = FloatArray((seconds * rate).toInt())
        val beat = 60 / bpm
        val beats = every(start, beat, end)
        beats.forEach { pcm.kick(it) }
        val snares = beats.indices.filter { it % 4 == 0 && it + 3 < beats.size }.flatMap { i -> listOf(3, 6, 10).map { beats[i] + it * beat / 4 } }
        snares.forEach { pcm.clap(it) }
        for ((i, t) in every(start, beat / 2, end).withIndex()) pcm.bell(t, if (i % 3 == 0) 845.0 else 640.0)
        for (i in pcm.indices) pcm[i] = tanh(pcm[i] * 3.0).toFloat() * 0.9f
        return Song(pcm, beats, snares, seconds)
    }

    @Test
    fun distortedPhonkGetsMarksRightOnTheKick() {
        val song = phonk()
        val grid = BeatFinder.find(guide(song.seconds, song.beats, song.beats.filterIndexed { i, _ -> i % 4 == 0 }), attacks(song.pcm), song.seconds)!!
        assertEquals(130.0, grid.bpm, 0.02)
        val (light, half, every, more, all) = grid.levels(0, false).map { it.seconds() }
        assertEquals(emptyList<Double>(), every.missing(song.beats, 0.006))
        assertEquals(song.beats.size, every.size)
        assertEquals(emptyList<Double>(), light.missing(song.beats.filterIndexed { i, _ -> i % 4 == 0 }, 0.006))
        assertEquals((song.beats.size + 3) / 4, light.size)
        assertEquals((song.beats.size + 1) / 2, half.size)
        assertTrue("the claps between the beats belong to the strong hits", more.missing(song.snares, 0.012).size <= song.snares.size / 20)
        assertTrue(all.zipWithNext { a, b -> b - a }.min() >= 0.095)
        assertTrue("silence before and after stays empty", all.first() > song.beats.first() - 0.01 && all.last() < song.beats.last() + 0.5)
    }

    @Test
    fun everyStepKeepsTheMarksOfTheStepBelow() {
        val song = phonk(142.0)
        val grid = BeatFinder.find(guide(song.seconds, song.beats, song.beats.filterIndexed { i, _ -> i % 4 == 0 }), attacks(song.pcm), song.seconds)!!
        for (tempo in -1..1) for (shift in listOf(false, true)) {
            val levels = grid.levels(tempo, shift).map { level -> level.map { it.atMs } }
            for ((low, high) in levels.zipWithNext()) assertTrue("tempo $tempo shift $shift", high.containsAll(low))
            for (level in levels) assertEquals(level.sorted(), level)
        }
        val normal = grid.levels(0, false)[2].size
        assertEquals(normal / 2.0, grid.levels(-1, false)[2].size.toDouble(), 1.0)
        assertEquals(normal * 2.0, grid.levels(1, false)[2].size.toDouble(), 2.0)
        val step = 60 / 142.0
        assertEquals(emptyList<Double>(), song.beats.dropLast(1).map { it + step / 2 }.let { grid.levels(0, true)[2].seconds().missing(it, 0.02) })
    }

    @Test
    fun gapsAndWrongPlacesOfTheModelDoNotMoveTheGrid() {
        val song = phonk(112.0)
        val heard = song.beats.filterIndexed { i, _ -> i !in 30..41 && i % 9 != 0 }.map { it + if (random.nextInt(7) == 0) 0.02 else 0.0 } + listOf(20.31, 33.47)
        val grid = BeatFinder.find(guide(song.seconds, heard.sorted(), song.beats.filterIndexed { i, _ -> i % 4 == 0 }), attacks(song.pcm), song.seconds)!!
        val every = grid.levels(0, false)[2].seconds()
        assertEquals(emptyList<Double>(), every.missing(song.beats, 0.006))
        assertEquals(song.beats.size, every.size)
    }

    @Test
    fun aPartThatWasNotListenedToIsFilledFromTheRest() {
        val song = phonk(128.0, seconds = 100.0, end = 98.0)
        val full = guide(song.seconds, song.beats, song.beats.filterIndexed { i, _ -> i % 4 == 0 })
        for (i in 30 * 50 until 60 * 50) { full.beat[i] = Float.NaN; full.down[i] = Float.NaN }
        val grid = BeatFinder.find(full, attacks(song.pcm), song.seconds)!!
        assertEquals(emptyList<Double>(), grid.levels(0, false)[2].seconds().missing(song.beats, 0.006))
        assertEquals(emptyList<Double>(), grid.levels(0, false)[0].seconds().missing(song.beats.filterIndexed { i, _ -> i % 4 == 0 }, 0.006))
        assertTrue(grid.sure(30.0, 60.0))
    }

    @Test
    fun aPartWithAnotherBeatIsNotTakenAsSure() {
        val song = phonk(128.0, seconds = 100.0, end = 40.0)
        val other = every(41.0, 60 / 91.0, 98.0)
        other.forEach { song.pcm.kick(it); song.pcm.clap(it + 0.33) }
        val beats = song.beats
        val full = guide(song.seconds, beats + every(80.0, 60 / 128.0, 98.0), beats.filterIndexed { i, _ -> i % 4 == 0 })
        for (i in 42 * 50 until 78 * 50) { full.beat[i] = Float.NaN; full.down[i] = Float.NaN }
        val grid = BeatFinder.find(full, attacks(song.pcm), song.seconds)
        assertTrue(grid == null || !grid.sure(42.0, 78.0))
    }

    @Test
    fun theKicksDecideBetweenTwoSpeeds() {
        val song = phonk(84.0)
        val quick = every(song.beats.first(), 30 / 84.0, song.beats.last())
        val heard = quick.filter { it !in 20.0..38.0 } + song.beats.filter { it in 20.0..38.0 }
        val grid = BeatFinder.find(guide(song.seconds, heard.sorted(), song.beats.filterIndexed { i, _ -> i % 2 == 0 }), attacks(song.pcm), song.seconds)!!
        assertEquals(84.0, grid.bpm, 0.05)
        assertEquals(emptyList<Double>(), grid.levels(0, false)[2].seconds().missing(song.beats, 0.006))
    }

    @Test
    fun aNewSpeedInTheMiddleIsFollowed() {
        val pcm = FloatArray(80 * rate)
        val first = every(0.8, 60 / 100.0, 39.5)
        val second = every(40.0, 60 / 144.0, 78.0)
        (first + second).forEach { pcm.kick(it); pcm.clap(it, 0.25) }
        val grid = BeatFinder.find(guide(80.0, first + second, (first + second).filterIndexed { i, _ -> i % 4 == 0 }), attacks(pcm), 80.0)!!
        val every = grid.levels(0, false)[2].seconds()
        assertEquals(emptyList<Double>(), every.missing(first + second, 0.012))
        assertTrue("${every.size} for ${first.size + second.size}", every.size <= first.size + second.size + 2)
    }

    @Test
    fun aDrummerWithoutAClickIsFollowedHitByHit() {
        val pcm = FloatArray(70 * rate)
        var t = 0.9
        val beats = ArrayList<Double>()
        while (t < 68) { beats += t; t += 60 / (96 + 5 * sin(t / 9)) + random.nextGaussian() * 0.008 }
        beats.forEachIndexed { i, at -> if (i % 2 == 0) pcm.kick(at) else pcm.clap(at) }
        val grid = BeatFinder.find(guide(70.0, beats, beats.filterIndexed { i, _ -> i % 4 == 0 }), attacks(pcm), 70.0)!!
        val every = grid.levels(0, false)[2].seconds()
        assertTrue("${every.missing(beats, 0.012)}", every.missing(beats, 0.012).size <= 2)
        assertTrue(every.size <= beats.size + 2)
    }

    @Test
    fun soundWithoutABeatGetsNoGridAndLongSpeechNoMarks() {
        val pcm = FloatArray(40 * rate)
        var t = 0.3
        while (t < 39) { pcm.clap(t, 0.2 + random.nextDouble() * 0.4); t += 0.12 + random.nextDouble() * 0.5 }
        val attacks = attacks(pcm)
        assertNull(BeatFinder.find(guide(40.0, listOf(4.0, 11.3, 25.2), emptyList()), attacks, 40.0))
        assertEquals(emptyList<BeatHit>(), attacks.singles(0.5f))
        assertNull(BeatFinder.find(guide(5.0, emptyList(), emptyList()), attacks(FloatArray(5 * rate)), 5.0))
    }

    @Test
    fun aClipOfFiveSecondsIsEnough() {
        val song = phonk(98.0, start = 0.3, seconds = 5.0, end = 4.9)
        val grid = BeatFinder.find(guide(song.seconds, song.beats, song.beats.filterIndexed { i, _ -> i % 4 == 0 }), attacks(song.pcm), song.seconds)!!
        assertEquals(98.0, grid.bpm, 0.5)
        assertEquals(emptyList<Double>(), grid.levels(0, false)[2].seconds().missing(song.beats, 0.006))
        assertEquals(song.beats.size, grid.levels(0, false)[2].size)
        assertEquals(emptyList<Double>(), grid.levels(0, false)[0].seconds().missing(song.beats.filterIndexed { i, _ -> i % 4 == 0 }, 0.006))
    }

    @Test
    fun threeDropsInAShortClipAreAllMarked() {
        val pcm = FloatArray(3 * rate)
        val drops = listOf(0.4, 1.25, 2.2)
        drops.forEach { pcm.kick(it) }
        assertEquals(emptyList<Double>(), attacks(pcm).singles(0.5f).seconds().missing(drops, 0.01))
        assertEquals(3, attacks(pcm).singles(0.5f).size)
    }
}
