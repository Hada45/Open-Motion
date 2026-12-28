package app.absentmotion.pc

import app.absentmotion.audio.AudioClip
import app.absentmotion.audio.Beats
import app.absentmotion.audio.FxRack
import app.absentmotion.audio.LayerStream
import app.absentmotion.audio.NativeFx
import app.absentmotion.audio.OfflineMix
import app.absentmotion.audio.PcmChunk
import app.absentmotion.audio.PcmSource
import app.absentmotion.audio.Resampler
import app.absentmotion.audio.mixStreams
import app.absentmotion.model.Scene
import app.absentmotion.pc.engine.DesktopEngine
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

class PitchMethodTest {
    private val rate = 48000
    private val length = 6 * rate

    private fun sine(vararg hz: Double) = FloatArray(length) { i -> hz.sumOf { sin(2 * PI * it * i / rate) }.toFloat() * (0.4f / hz.size) }
    private val clicks = FloatArray(length) { i -> val d = i % (rate / 2) - rate / 4; if (d in 0..47) (0.8 * sin(2 * PI * 3000.0 * d / rate) * (1 - d / 48.0)).toFloat() else 0f }

    private fun vowel(f0: Double): FloatArray {
        var x = FloatArray(length)
        var phase = 0.0
        for (i in x.indices) { phase += f0 / rate; if (phase >= 1) { phase -= 1; x[i] = 1f } }
        for ((hz, width) in listOf(700.0 to 90.0, 1220.0 to 110.0, 2600.0 to 170.0)) {
            val r = Math.exp(-PI * width / rate)
            val a = 2 * r * cos(2 * PI * hz / rate)
            var y1 = 0.0
            var y2 = 0.0
            x = FloatArray(length) { i -> val y = x[i] * (1 - r) + a * y1 - r * r * y2; y2 = y1; y1 = y; y.toFloat() }
        }
        val peak = x.maxOf { abs(it) }
        for (i in x.indices) x[i] *= 0.5f / peak
        return x
    }

    private fun source(data: FloatArray) = object : PcmSource {
        var at = 0
        override val durationUs = data.size * 1_000_000L / rate
        override fun seek(us: Long) { at = (us * rate / 1_000_000L).toInt() }
        override fun next(): PcmChunk? {
            if (at >= data.size) return null
            val n = minOf(1024, data.size - at)
            val chunk = PcmChunk()
            chunk.pcm = ShortArray(2 * n) { (data[at + it / 2] * 32767f).toInt().toShort() }
            chunk.frames = n
            chunk.rate = rate
            chunk.ptsUs = Math.round(at * 1_000_000.0 / rate)
            at += n
            return chunk
        }
        override fun close() {}
    }

    private fun scene(clip: String, inner: String = "") = Scene.parse("""<scene width="320" height="180" totalTime="3999" fps="30"><audio id="1" src="x" startTime="0" endTime="3999" $clip>$inner</audio></scene>""")

    private fun fx(type: String, vararg values: Pair<String, Any>) = """<audioEffects><fx type="$type" ${values.joinToString(" ") { "${it.first}=\"${it.second}\"" }}/></audioEffects>"""

    private fun export(data: FloatArray, scene: Scene, seconds: Double = 4.0): FloatArray =
        OfflineMix({ source(data) }, AudioClip.of(scene), Resampler.ULTRA, rate = rate).use { it.floats(0, (seconds * 1e6).toLong()) }

    private fun play(data: FloatArray, blocks: Int, scene: (Int) -> Scene, at: (Int) -> Double = { it * 1024 * 1000.0 / rate }): FloatArray {
        val out = FloatArray(blocks * 2048)
        val block = FloatArray(2048)
        val streams = HashMap<Long, LayerStream>()
        val rack = FxRack(rate)
        var current: Scene? = null
        var clips = emptyList<AudioClip>()
        for (b in 0 until blocks) {
            val now = scene(b)
            if (now.node !== current?.node) { current = now; clips = AudioClip.of(now) }
            val t = at(b)
            for (clip in clips) {
                val stream = streams.getOrPut(clip.id) { LayerStream(clip.uri, 0.0) { source(data) } }
                stream.back = if (clip.shifts) LayerStream.BACK_MS else 0.0
                var tries = 0
                while (!stream.prepare(clip.cue(t).first, 700.0) && tries++ < 2000) Thread.sleep(1)
            }
            mixStreams(clips, block, 1024, t, rate, Resampler.ULTRA, rack) { streams[it.id] }
            block.copyInto(out, b * 2048)
        }
        streams.values.forEach { it.close() }
        rack.close()
        return out
    }

    private fun left(x: FloatArray) = FloatArray(x.size / 2) { x[2 * it] }

    private fun spectrum(x: FloatArray, from: Int, n: Int = 32768): DoubleArray {
        val re = DoubleArray(n) { x[from + it] * (0.5 - 0.5 * cos(2 * PI * it / n)) }
        val im = DoubleArray(n)
        Beats.fft(re, im, DoubleArray(n / 2) { cos(2 * PI * it / n) }, DoubleArray(n / 2) { -sin(2 * PI * it / n) })
        return DoubleArray(n / 2) { re[it] * re[it] + im[it] * im[it] }
    }

    private fun tones(x: FloatArray, want: List<Double>): Pair<Double, Double> {
        val s = spectrum(x, rate / 2)
        val n = 2 * s.size
        var cents = 0.0
        val kept = BooleanArray(s.size)
        for (hz in want) {
            val c = Math.round(hz * n / rate).toInt()
            val p = (c - 6..c + 6).maxBy { s[it] }
            val a = 0.5 * log10(s[p - 1] + 1e-30)
            val b = 0.5 * log10(s[p] + 1e-30)
            val d = 0.5 * log10(s[p + 1] + 1e-30)
            val exact = (p + 0.5 * (a - d) / (a - 2 * b + d)) * rate / n
            cents = max(cents, abs(1200 * log2(exact / hz)))
            for (k in c - 8..c + 8) kept[k] = true
        }
        val wanted = s.indices.filter { kept[it] }.sumOf { s[it] }
        val other = s.indices.filter { !kept[it] }.sumOf { s[it] }
        return cents to 10 * log10(other / wanted + 1e-12)
    }

    private fun click(x: FloatArray, speed: Double): Pair<Double, Double> {
        var late = 0.0
        var sharp = 1.0
        var k = 0
        while (true) {
            val at = ((rate / 4 + k * (rate / 2)) / speed).toInt()
            k++
            if (at + rate / 10 >= x.size) break
            if (at < rate / 2) continue
            val peak = (at - rate / 10 until at + rate / 10).maxBy { abs(x[it]) }
            late = max(late, abs(peak - at) * 1000.0 / rate)
            val near = (at - 240 until at + 240).sumOf { x[it].toDouble() * x[it] }
            val wide = (at - rate / 10 until at + rate / 10).sumOf { x[it].toDouble() * x[it] }
            sharp = minOf(sharp, near / (wide + 1e-12))
        }
        return late to sharp
    }

    private fun bands(x: FloatArray): DoubleArray {
        val s = spectrum(x, rate)
        val db = DoubleArray(14) { b ->
            val lo = 250 * 14.0.pow(b / 14.0)
            val hi = 250 * 14.0.pow((b + 1) / 14.0)
            10 * log10(s.indices.filter { it * rate / 32768.0 >= lo && it * rate / 32768.0 < hi }.sumOf { s[it] } + 1e-20)
        }
        return db
    }

    private fun distance(got: DoubleArray, want: DoubleArray): Double {
        val top = want.max()
        val loud = want.indices.filter { want[it] > top - 30 }
        val gain = loud.sumOf { got[it] - want[it] } / loud.size
        return loud.sumOf { abs(got[it] - want[it] - gain) } / loud.size
    }

    private fun step(x: FloatArray, from: Int = 4800, to: Int = x.size) = (from until to).maxOf { abs(x[it] - x[it - 1]) }

    private fun level(x: FloatArray, from: Int, to: Int) = sqrt((from until to).sumOf { x[it].toDouble() * x[it] } / (to - from))

    private fun wav(file: File, x: FloatArray) {
        val bytes = java.nio.ByteBuffer.allocate(44 + x.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        bytes.put("RIFF".toByteArray()).putInt(36 + x.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2)
            .putInt(rate).putInt(rate * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(x.size * 2)
        for (v in x) bytes.putShort((v * 32767f).toInt().coerceIn(-32768, 32767).toShort())
        file.writeBytes(bytes.array())
    }

    private val names = listOf("classic", "music", "voice")

    @Test fun everyMethodKeepsPitchTimeAttacksAndSounds() {
        val root = File(System.getProperty("am.repo") ?: "..").canonicalFile
        DesktopEngine(root.resolve("shared/assets"), root).close()
        assertTrue(NativeFx.available)
        val report = StringBuilder()
        val wrong = ArrayList<String>()
        fun say(line: String) { println(line); report.appendLine(line) }
        fun expect(ok: Boolean, what: String) { if (!ok) wrong += what }
        fun f(v: Double) = "%.2f".format(Locale.ROOT, v)

        val tone = sine(440.0)
        val chord = sine(261.63, 329.63, 392.0)
        val speech = vowel(120.0)
        val original = bands(left(export(speech, scene(""))))
        for (speed in listOf(0.5, 0.75, 1.25, 1.5, 2.0)) for ((m, name) in names.withIndex()) {
            val s = scene("""speed="$speed" keepPitch="true" pitchMethod="$name" """)
            val seconds = minOf(4.0, 6.0 / speed - 0.2)
            val one = tones(left(export(tone, s, seconds)), listOf(440.0))
            val three = tones(left(export(chord, s, seconds)), listOf(261.63, 329.63, 392.0))
            val hit = click(left(export(clicks, s, seconds)), speed)
            val formants = distance(bands(left(export(speech, s, seconds))), original)
            say("speed $speed $name: sine ${f(one.first)} ct ${f(one.second)} dB, chord ${f(three.first)} ct ${f(three.second)} dB, click late ${f(hit.first)} ms sharp ${f(hit.second)}, vowel bands ${f(formants)} dB")
            if (m > 0) {
                expect(one.first < 3 && (m == 2 || three.first < 5), "speed $speed $name: pitch")
                expect(one.second < -35 && (m == 2 || three.second < -25), "speed $speed $name: wrong tones")
                expect(hit.first < 3 && hit.second > 0.6, "speed $speed $name: attack")
                expect(formants < 3, "speed $speed $name: formants")
            }
        }

        for (semi in listOf(-7, -3, 3, 7)) for ((m, name) in names.withIndex()) {
            val s = scene("", fx(if (semi > 0) "highpitch" else "lowpitch", "amount" to abs(semi), "method" to m))
            val r = 2.0.pow(semi / 12.0)
            val one = tones(left(export(tone, s)), listOf(440.0 * r))
            val three = tones(left(export(chord, s)), listOf(261.63 * r, 329.63 * r, 392.0 * r))
            val hit = click(left(export(clicks, s)), 1.0)
            val sung = bands(left(export(speech, s)))
            val kept = distance(sung, bands(vowel(120.0 * r)))
            val chipmunk = distance(sung, original)
            say("pitch $semi $name: sine ${f(one.first)} ct ${f(one.second)} dB, chord ${f(three.first)} ct ${f(three.second)} dB, click late ${f(hit.first)} ms sharp ${f(hit.second)}, vowel vs same formants ${f(kept)} dB")
            if (m > 0) {
                expect(one.first < 4 && (m == 2 || three.first < 6), "pitch $semi $name: pitch")
                expect(hit.first < 3 && hit.second > 0.5, "pitch $semi $name: attack")
                if (m == 1) expect(one.second < -35 && three.second < -25, "pitch $semi $name: wrong tones")
                if (m == 2) expect(kept < 4, "pitch $semi voice: formants $kept $chipmunk")
            }
        }

        val curve = """<speedMap><kf t="0" v="1.5"/><kf t="3000000000" v="0.5"/></speedMap>"""
        for ((m, name) in names.withIndex().drop(1)) {
            val plain = scene("""keepPitch="true" pitchMethod="$name" """)
            val same = export(tone, plain)
            val dry = export(tone, scene(""))
            expect((4800 until same.size - 4800).maxOf { abs(same[it] - dry[it]) } < 0.002f, "$name at speed 1 changes the sound")

            val ramp = left(export(tone, scene("""keepPitch="true" pitchMethod="$name" """, curve)))
            val natural = 0.4 * 2 * PI * 440 / rate
            say("$name speed curve: biggest step ${f(step(ramp, 4800, ramp.size - 4800) / natural)} of the tone's own")
            expect(step(ramp, 4800, ramp.size - 4800) < natural * 1.15, "$name: click on a speed curve")

            for ((what, s) in listOf("stretch" to scene("""speed="0.75" keepPitch="true" pitchMethod="$name" """), "pitch" to scene("", fx("highpitch", "amount" to 3, "method" to m)))) {
                val heard = play(chord, 140, { s })
                val file = export(chord, s, 140 * 1024.0 / rate)
                val diff = (0 until file.size).maxOf { abs(heard[it] - file[it]) }
                say("$name $what: playing against export, biggest difference $diff")
                expect(diff < 1e-4f, "$name $what: playing differs from export")
            }

            val a = scene("""keepPitch="true" pitchMethod="classic" """, fx("highpitch", "amount" to 3))
            val b = scene("""keepPitch="true" pitchMethod="classic" """, fx("highpitch", "amount" to 3, "method" to m))
            val switched = left(play(tone, 120, { if (it < 40 || it >= 80) a else b }))
            val seek = left(play(tone, 120, { plain }, { (if (it < 60) it else it + 37) * 1024 * 1000.0 / rate }))
            val high = 0.4 * 2 * PI * 440 * 2.0.pow(3 / 12.0) / rate
            say("$name switching method: biggest step ${f(step(switched) / high)}, seeking ${f(step(seek) / natural)}")
            expect(step(seek) < natural * 1.6, "$name: click when seeking")
            expect(step(switched) < high * 2.2, "$name: click when the method changes")
            expect(level(switched, 40 * 1024, 41 * 1024) > 0.1, "$name: gap when the method changes")
        }

        val out = System.getenv("AM_SOUND_OUT")?.let { File(it) }
        if (out != null) {
            val song = FloatArray(length) { i ->
                val beat = i % (rate / 2)
                val note = listOf(261.63, 220.0, 174.61, 196.0)[(i / (rate * 3 / 2)) % 4]
                var v = 0.0
                for (h in 1..4) for (hz in listOf(note, note * 1.26, note * 1.498)) v += sin(2 * PI * hz * h * i / rate) / (h * h)
                val drum = if (beat < 2400) sin(2 * PI * (60 + 90 * (1 - beat / 2400.0)) * beat / rate) * (1 - beat / 2400.0) else 0.0
                (v * 0.07 + drum * 0.4).toFloat()
            }
            for (i in speech.indices) speech[i] *= (0.55 - 0.45 * cos(2 * PI * 3.0 * i / rate)).toFloat()
            val real = System.getenv("AM_SOUND_IN")?.let { path -> File(path).readBytes().let { b -> val s = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer(); FloatArray(minOf(length, s.limit())) { s.get(it) / 32768f } } }
            for ((what, data) in listOfNotNull("song" to song, "vowel" to speech, real?.let { "speech" to it })) for ((m, name) in names.withIndex()) {
                val seconds = data.size.toDouble() / rate
                wav(File(out, "$what-slow075-$name.wav"), export(data, scene("""speed="0.75" keepPitch="true" pitchMethod="$name" """), minOf(4.0, seconds / 0.75)))
                wav(File(out, "$what-up4-$name.wav"), export(data, scene("", fx("highpitch", "amount" to 4, "method" to m)), minOf(4.0, seconds)))
                wav(File(out, "$what-down5-$name.wav"), export(data, scene("", fx("lowpitch", "amount" to 5, "method" to m)), minOf(4.0, seconds)))
            }
            for ((m, name) in names.withIndex()) {
                val s = scene("""speed="0.75" keepPitch="true" pitchMethod="$name" """)
                repeat(3) { export(chord, s) }
                val from = System.nanoTime()
                repeat(5) { export(chord, s) }
                say("cost stretch $name: ${f((System.nanoTime() - from) / 5e6 / 4)} ms per second of sound")
                val p = scene("", fx("highpitch", "amount" to 4, "method" to m))
                repeat(3) { export(chord, p) }
                val start = System.nanoTime()
                repeat(5) { export(chord, p) }
                say("cost pitch $name: ${f((System.nanoTime() - start) / 5e6 / 4)} ms per second of sound")
            }
            File(out, "report.txt").writeText(report.toString())
        }
        assertTrue(wrong.joinToString("; ") + "\n" + report, wrong.isEmpty())
    }
}
