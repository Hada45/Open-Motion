package app.absentmotion.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class MidiFileTest {
    private fun be(value: Int, bytes: Int) = ByteArray(bytes) { (value shr (8 * (bytes - 1 - it))).toByte() }

    private fun vlq(value: Int): ByteArray {
        val out = ArrayList<Byte>()
        var v = value
        out.add((v and 0x7f).toByte())
        while (v shr 7 > 0) { v = v shr 7; out.add(0, ((v and 0x7f) or 0x80).toByte()) }
        return out.toByteArray()
    }

    private fun ev(delta: Int, vararg data: Int) = vlq(delta) + ByteArray(data.size) { data[it].toByte() }

    private fun track(vararg events: ByteArray, declared: Int? = null): ByteArray {
        val body = events.fold(ByteArray(0)) { a, b -> a + b }
        return "MTrk".toByteArray() + be(declared ?: body.size, 4) + body
    }

    private fun header(division: Int, tracks: Int = 1, length: Int = 6) = "MThd".toByteArray() + be(length, 4) + be(1, 2) + be(tracks, 2) + be(division, 2)

    private fun tempo(delta: Int, us: Int) = ev(delta, 0xff, 0x51, 3, us shr 16, (us shr 8) and 255, us and 255)

    private fun fails(problem: MidiProblem, data: ByteArray) {
        try { MidiFile.parse(data); fail("expected $problem") } catch (e: MidiException) { assertEquals(problem, e.problem) }
    }

    @Test fun notesUseTheDefaultTempoAndRunningStatus() {
        val song = MidiFile.parse(header(480) + track(ev(0, 0x90, 60, 90), ev(0, 0x80, 60, 0), ev(480, 0x90, 62, 90), ev(0, 62, 0), ev(480, 64, 80), ev(0, 0xff, 0x2f, 0)))
        assertEquals(listOf(0L, 500L, 1000L), song.notes.map { it.ms })
    }

    @Test fun tempoChangesBendTheClock() {
        val song = MidiFile.parse(header(480) + track(tempo(480, 1_000_000), ev(0, 0x90, 60, 90), ev(480, 0x90, 60, 90), ev(480, 0x90, 60, 90)))
        assertEquals(listOf(500L, 1500L, 2500L), song.notes.map { it.ms })
        val fast = MidiFile.parse(header(96) + track(ev(0, 0x90, 60, 90), tempo(96, 250_000), ev(96, 0x90, 60, 90)))
        assertEquals(listOf(0L, 750L), fast.notes.map { it.ms })
    }

    @Test fun smpteDivisionIgnoresTempo() {
        val song = MidiFile.parse(header(0xE728) + track(tempo(0, 1_000_000), ev(1000, 0x90, 60, 90)))
        assertEquals(listOf(1000L), song.notes.map { it.ms })
        fails(MidiProblem.NotMidi, header(0xF028) + track(ev(0, 0x90, 60, 90)))
        fails(MidiProblem.NotMidi, header(0xE700) + track(ev(0, 0x90, 60, 90)))
    }

    @Test fun tracksAreListedAndChosen() {
        val song = MidiFile.parse(header(480, 3) + track(tempo(0, 500_000), ev(0, 0xff, 3, 0)) + track(ev(0, 0xff, 3, 5, 'D'.code, 'r'.code, 'u'.code, 'm'.code, 's'.code), ev(0, 0x99, 36, 100), ev(240, 0x99, 36, 100)) + track(ev(120, 0x90, 60, 90)))
        assertEquals(listOf(1, 2), song.tracks.map { it.index })
        assertEquals("Drums", song.tracks[0].name)
        assertEquals(listOf(0L, 250L), song.starts(1))
        assertEquals(listOf(125L), song.starts(2))
        assertEquals(listOf(0L, 125L, 250L), song.starts(null))
    }

    @Test fun metaSysexAndOtherChunksAreSkipped() {
        val song = MidiFile.parse(header(480) + "JUNK".toByteArray() + be(3, 4) + byteArrayOf(1, 2, 3) + track(ev(0, 0xff, 0x01, 2, 'a'.code, 'b'.code), ev(0, 0xf0, 3, 1, 2, 0xf7), ev(0, 0xb0, 7, 100), ev(0, 0xc0, 5), ev(240, 0x90, 60, 90)))
        assertEquals(listOf(250L), song.notes.map { it.ms })
    }

    @Test fun brokenFilesAreRefusedOrKeepWhatTheyCanRead() {
        fails(MidiProblem.NotMidi, ByteArray(0))
        fails(MidiProblem.NotMidi, "RIFF".toByteArray() + ByteArray(40))
        fails(MidiProblem.NotMidi, header(0) + track(ev(0, 0x90, 60, 90)))
        fails(MidiProblem.NotMidi, header(480, 1, 2) + track(ev(0, 0x90, 60, 90)))
        fails(MidiProblem.NotMidi, header(480))
        fails(MidiProblem.NoNotes, header(480) + track(tempo(0, 500_000), ev(0, 0x90, 60, 0)))
        fails(MidiProblem.TooBig, ByteArray(MidiFile.MAX_BYTES + 1))
        val whole = header(480) + track(ev(0, 0x90, 60, 90), ev(480, 0x90, 62, 90), ev(480, 0x90, 64, 90))
        assertEquals(listOf(0L, 500L), MidiFile.parse(whole.copyOf(whole.size - 3)).notes.map { it.ms })
        assertEquals(2, MidiFile.parse(header(480) + track(ev(0, 0x90, 60, 90), ev(0, 62, 90), declared = 100000)).notes.size)
        assertEquals(1, MidiFile.parse(header(480) + track(ev(0, 0x90, 60, 90), byteArrayOf(0x81.toByte(), 0x81.toByte(), 0x81.toByte(), 0x81.toByte(), 0x01, 0x90.toByte(), 60, 90))).notes.size)
        assertEquals(1, MidiFile.parse(header(480) + track(ev(0, 0x90, 60, 90), ev(0, 0x90, 200, 90), ev(0, 0x90, 61, 90))).notes.size)
        assertEquals(1, MidiFile.parse(header(480) + track(ev(0, 0x90, 60, 90), ev(0, 0xff, 1, 100, 1))).notes.size)
        assertEquals(1, MidiFile.parse(header(480) + track(ev(0, 0x90, 60, 90), ev(0, 0xf0, 50, 1))).notes.size)
        assertEquals(listOf(0L, 500L), MidiFile.parse(header(480) + track(ev(0, 0x90, 60, 90), ev(0, 0xff, 0x51, 3, 0, 0, 0), ev(480, 0x90, 60, 90))).notes.map { it.ms })
    }

    @Test fun tooManyNotesIsRefused() {
        val notes = Array(MidiFile.MAX_NOTES + 1) { ev(0, 0x90, 60, 90) }
        fails(MidiProblem.TooMany, header(480) + track(*notes))
    }
}
