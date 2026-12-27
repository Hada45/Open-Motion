package app.absentmotion.tools

import app.absentmotion.media.soundsOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class SoundTracksTest {
    @Test fun aPlainFileWithOneTrackIsNotReadTwice() {
        val one = soundsOf(listOf("a"), false, { false }) { throw AssertionError("the second reader was asked") }
        assertEquals(listOf("a"), one.all)
        assertTrue(one.inSystem && one.playsFirst)
    }

    @Test fun tracksTheSystemHidesAreFoundAndNotMixedUp() {
        val hidden = soundsOf(listOf("aac"), false, { true }) { listOf("dts", "aac", "ac3") }
        assertEquals(listOf("dts", "aac", "ac3"), hidden.all)
        assertFalse(hidden.inSystem)
        assertFalse("the phone plays another track than the first of the file", hidden.playsFirst)
        val own = soundsOf(emptyList(), true, { false }) { listOf("ac3", "ac3") }
        assertEquals(2, own.all.size)
        assertTrue(own.playsFirst && !own.inSystem)
    }

    @Test fun namesComeFromTheSecondReaderWhenBothSeeTheSameTracks() {
        val both = soundsOf(listOf("a", "b"), false, { false }) { listOf("a named", "b named") }
        assertEquals(listOf("a named", "b named"), both.all)
        assertTrue(both.inSystem && both.playsFirst)
        assertEquals(listOf("a", "b"), soundsOf(listOf("a", "b"), false, { false }) { null }.all)
        assertEquals(listOf("a", "b"), soundsOf(listOf("a", "b"), true, { false }) { listOf("a") }.all)
    }

    @Test fun languagesAreNamedFromEveryKindOfCode() {
        for (code in listOf("ger", "deu", "de", "de-AT")) assertEquals(code, "German", languageName(code, Locale.ENGLISH))
        assertEquals("Englisch", languageName("eng", Locale.GERMAN))
        assertEquals("Anglais", languageName("eng", Locale.FRENCH))
        for (code in listOf("", "und", "qaa", "xyz")) assertEquals(code, "", languageName(code, Locale.ENGLISH))
    }

    @Test fun aTrackNameIsShortAndSaysTheLanguageOnce() {
        assertEquals("Mic · English", trackName("Mic", "English"))
        assertEquals("ENGLISH 5.1", trackName("ENGLISH 5.1", "English"))
        assertEquals("English", trackName("", "English"))
        assertEquals("", trackName(" \n", ""))
        assertEquals("Two lines", trackName(" Two\u0000 lines\n", ""))
        assertEquals(40, trackName("x".repeat(500), "").length)
    }

    private val video = CompressSource(true, 10_000_000, 1920, 1080, 30f, 60_000_000, true, true, 160)
    private fun track(index: Int, aac: Boolean, kbps: Int = 0) = SoundTrack(index, "", 2, aac, kbps, true, index == 0)

    @Test fun eachTrackIsCopiedOnlyIfItCanBe() {
        val tracks = listOf(track(0, true, 192), track(1, false))
        val original = ExtractChoice(false, 0)
        assertEquals(listOf(AudioJob(false, 192, true, 0), AudioJob(false, 128, false, 1)), planTracks(video, original, tracks))
        assertTrue(canCopySound(video, original, tracks))
        assertFalse(canCopySound(video, original, tracks.drop(1)))
        assertEquals(listOf(AudioJob(true, 192, false, 1)), planTracks(video, ExtractChoice(true, 192), tracks.drop(1)))
    }

    @Test fun withoutAListTheOldPlanIsUsed() {
        for (choice in listOf(ExtractChoice(false, 0), ExtractChoice(false, 64), ExtractChoice(true, 128))) {
            assertEquals(listOf(planAudio(video, choice)), planTracks(video, choice, emptyList()))
            assertEquals(-1, planTracks(video, choice, emptyList()).single().track)
        }
        assertEquals(emptyList<AudioJob>(), planTracks(CompressSource(true, 1, 2, 2), ExtractChoice(), emptyList()))
    }
}
