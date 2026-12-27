package app.absentmotion.audio

import kotlin.math.roundToLong

enum class MidiProblem { NotMidi, TooBig, TooMany, NoNotes }

class MidiException(val problem: MidiProblem) : Exception(problem.name)

class MidiTrack(val index: Int, val name: String, val notes: Int)

class MidiNote(val ms: Long, val track: Int)

class MidiSong(val tracks: List<MidiTrack>, val notes: List<MidiNote>) {
    fun starts(track: Int?): List<Long> = notes.filter { track == null || it.track == track }.map { it.ms }.distinct()
}

object MidiFile {
    const val MAX_BYTES = 8 shl 20
    const val MAX_TRACKS = 256
    const val MAX_EVENTS = 2_000_000
    const val MAX_NOTES = 200_000

    private class Reader(val data: ByteArray, var pos: Int, val end: Int) {
        fun left() = end - pos
        fun u8() = data[pos++].toInt() and 255
        fun u16() = (u8() shl 8) or u8()
        fun u32() = (u16().toLong() shl 16) or u16().toLong()

        fun varLength(): Long? {
            var value = 0L
            for (i in 0 until 4) {
                if (left() < 1) return null
                val b = u8()
                value = (value shl 7) or (b and 0x7f).toLong()
                if (b < 0x80) return value
            }
            return null
        }
    }

    private class Raw(val name: String, val ticks: LongArray, var count: Int)

    fun parse(data: ByteArray): MidiSong {
        if (data.size > MAX_BYTES) throw MidiException(MidiProblem.TooBig)
        val head = Reader(data, 0, data.size)
        if (head.left() < 14 || String(data, 0, 4, Charsets.ISO_8859_1) != "MThd") throw MidiException(MidiProblem.NotMidi)
        head.pos = 4
        val headerLength = head.u32()
        if (headerLength < 6 || headerLength > head.left()) throw MidiException(MidiProblem.NotMidi)
        head.u16()
        head.u16()
        val division = head.u16()
        if (division == 0) throw MidiException(MidiProblem.NotMidi)
        val smpteRate = if (division and 0x8000 != 0) when (256 - (division shr 8)) { 24 -> 24.0; 25 -> 25.0; 29 -> 29.97; 30 -> 30.0; else -> throw MidiException(MidiProblem.NotMidi) } else 0.0
        val perFrame = division and 0xff
        if (smpteRate > 0 && perFrame == 0) throw MidiException(MidiProblem.NotMidi)
        var pos = 8 + headerLength.toInt()
        val tempos = ArrayList<LongArray>()
        val raws = ArrayList<Raw>()
        var events = 0
        var total = 0
        while (data.size - pos >= 8 && raws.size < MAX_TRACKS) {
            val id = String(data, pos, 4, Charsets.ISO_8859_1)
            val length = Reader(data, pos + 4, data.size).u32()
            val start = pos + 8
            val end = (start + minOf(length, (data.size - start).toLong())).toInt()
            pos = end
            if (id != "MTrk") continue
            val r = Reader(data, start, end)
            var ticks = LongArray(64)
            var count = 0
            var name = ""
            var tick = 0L
            var running = 0
            loop@ while (r.left() > 0) {
                val delta = r.varLength() ?: break
                tick += delta
                if (++events > MAX_EVENTS) throw MidiException(MidiProblem.TooMany)
                if (r.left() < 1) break
                var status = r.u8()
                if (status < 0x80) {
                    if (running == 0) break
                    r.pos--
                    status = running
                }
                when {
                    status == 0xff -> {
                        running = 0
                        if (r.left() < 1) break@loop
                        val type = r.u8()
                        val n = r.varLength() ?: break@loop
                        if (n > r.left()) break@loop
                        if (type == 0x2f) break@loop
                        if (type == 0x51 && n == 3L) {
                            val us = (r.u8() shl 16) or (r.u8() shl 8) or r.u8()
                            if (us > 0) tempos.add(longArrayOf(tick, us.toLong()))
                        } else {
                            if (type == 0x03 && name.isEmpty()) name = String(data, r.pos, n.toInt(), Charsets.ISO_8859_1).filter { it.code in 32..126 }.take(40)
                            r.pos += n.toInt()
                        }
                    }
                    status == 0xf0 || status == 0xf7 -> {
                        running = 0
                        val n = r.varLength() ?: break@loop
                        if (n > r.left()) break@loop
                        r.pos += n.toInt()
                    }
                    status >= 0xf8 -> {}
                    status >= 0xf1 -> break@loop
                    else -> {
                        running = status
                        val need = if (status shr 4 == 0xc || status shr 4 == 0xd) 1 else 2
                        if (r.left() < need) break@loop
                        val a = r.u8()
                        val b = if (need == 2) r.u8() else 0
                        if (a >= 0x80 || b >= 0x80) break@loop
                        if (status shr 4 == 9 && b > 0) {
                            if (++total > MAX_NOTES) throw MidiException(MidiProblem.TooMany)
                            if (count == ticks.size) ticks = ticks.copyOf(count * 2)
                            ticks[count++] = tick
                        }
                    }
                }
            }
            raws.add(Raw(name, ticks, count))
        }
        if (raws.isEmpty()) throw MidiException(MidiProblem.NotMidi)
        if (total == 0) throw MidiException(MidiProblem.NoNotes)
        tempos.sortBy { it[0] }
        val segTick = ArrayList<Long>().apply { add(0) }
        val segMs = ArrayList<Double>().apply { add(0.0) }
        val segUs = ArrayList<Long>().apply { add(500_000L) }
        val perTick = { us: Long -> us / (division.toDouble() * 1000.0) }
        for (t in tempos) {
            val last = segTick.size - 1
            val ms = segMs[last] + (t[0] - segTick[last]) * perTick(segUs[last])
            if (t[0] == segTick[last]) { segUs[last] = t[1]; continue }
            segTick.add(t[0]); segMs.add(ms); segUs.add(t[1])
        }
        fun toMs(tick: Long): Long {
            if (smpteRate > 0) return (tick * 1000.0 / (smpteRate * perFrame)).roundToLong()
            var lo = 0
            var hi = segTick.size - 1
            while (lo < hi) { val mid = (lo + hi + 1) / 2; if (segTick[mid] <= tick) lo = mid else hi = mid - 1 }
            return (segMs[lo] + (tick - segTick[lo]) * perTick(segUs[lo])).roundToLong()
        }
        val notes = ArrayList<MidiNote>(total)
        val tracks = ArrayList<MidiTrack>()
        raws.forEachIndexed { index, raw ->
            if (raw.count == 0) return@forEachIndexed
            tracks.add(MidiTrack(index, raw.name, raw.count))
            for (i in 0 until raw.count) notes.add(MidiNote(toMs(raw.ticks[i]), index))
        }
        notes.sortBy { it.ms }
        return MidiSong(tracks, notes)
    }
}
