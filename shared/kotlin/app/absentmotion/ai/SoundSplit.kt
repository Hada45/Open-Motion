package app.absentmotion.ai

import android.content.Context
import app.absentmotion.R
import app.absentmotion.audio.Beats
import app.absentmotion.audio.GainRef
import app.absentmotion.audio.PcmDecoder
import app.absentmotion.editor.extractedAudio
import app.absentmotion.i18n.AppText
import app.absentmotion.model.Layer
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.formatFloats
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal const val STEM_RATE = 44_100
internal const val STEM_BINS = 1024
internal const val STEM_FRAMES = 512
internal const val STEM_HOP = 1024
private const val WINDOW = 4096
private const val LEAD = WINDOW / STEM_HOP - 1
private const val EDGE = 32
private const val STEP = STEM_FRAMES - 2 * EDGE
private const val TOP_BINS = 256
private const val WINDOW_GAIN = 1.5

internal fun voiceShare(voice: FloatArray, rest: FloatArray): FloatArray = FloatArray(voice.size) {
    val v = voice[it].toDouble() * voice[it]
    val r = rest[it].toDouble() * rest[it]
    ((v + 5e-11) / (v + r + 1e-10)).toFloat()
}

internal suspend fun splitSound(read: () -> ShortArray?, share: suspend (FloatArray) -> FloatArray, write: (ShortArray, ShortArray) -> Unit) {
    val cosines = DoubleArray(WINDOW / 2) { cos(2 * PI * it / WINDOW) }
    val sines = DoubleArray(WINDOW / 2) { -sin(2 * PI * it / WINDOW) }
    val hann = DoubleArray(WINDOW) { 0.5 - 0.5 * cos(2 * PI * it / WINDOW) }
    val real = Array(STEM_FRAMES) { FloatArray(WINDOW) }
    val imag = Array(STEM_FRAMES) { FloatArray(WINDOW) }
    val mixes = Array(STEM_FRAMES) { ShortArray(2 * STEM_HOP) }
    val sizes = FloatArray(2 * STEM_FRAMES * STEM_BINS)
    val recent = ShortArray(2 * WINDOW)
    val sum = DoubleArray(2 * WINDOW)
    val re = DoubleArray(WINDOW)
    val im = DoubleArray(WINDOW)
    var hops = Long.MAX_VALUE / 2
    var base = -EDGE.toLong()
    var from = EDGE
    while (base + EDGE < hops + LEAD) {
        for (slot in from until STEM_FRAMES) {
            coroutineContext.ensureActive()
            val fresh = if (base + slot < hops) read() else null
            if (fresh == null) hops = minOf(hops, base + slot)
            recent.copyInto(recent, 0, 2 * STEM_HOP)
            fresh?.copyInto(recent, 2 * (WINDOW - STEM_HOP)) ?: recent.fill(0, 2 * (WINDOW - STEM_HOP))
            recent.copyInto(mixes[slot], 0, 0, 2 * STEM_HOP)
            for (i in 0 until WINDOW) { re[i] = recent[2 * i] / 32768.0 * hann[i]; im[i] = recent[2 * i + 1] / 32768.0 * hann[i] }
            Beats.fft(re, im, cosines, sines)
            for (i in 0 until WINDOW) { real[slot][i] = re[i].toFloat(); imag[slot][i] = im[i].toFloat() }
        }
        for (slot in 0 until STEM_FRAMES) for (bin in 0 until STEM_BINS) {
            val a = real[slot][bin]
            val b = imag[slot][bin]
            val c = real[slot][WINDOW - bin and WINDOW - 1]
            val d = imag[slot][WINDOW - bin and WINDOW - 1]
            sizes[slot * STEM_BINS + bin] = sqrt((a + c) * (a + c) + (b - d) * (b - d)) / 2
            sizes[(STEM_FRAMES + slot) * STEM_BINS + bin] = sqrt((b + d) * (b + d) + (c - a) * (c - a)) / 2
        }
        val voice = share(sizes)
        for (slot in EDGE until STEM_FRAMES - EDGE) {
            val frame = base + slot
            if (frame >= hops + LEAD) break
            val left = slot * STEM_BINS
            val right = (STEM_FRAMES + slot) * STEM_BINS
            var highLeft = 0.0
            var highRight = 0.0
            for (bin in STEM_BINS - TOP_BINS until STEM_BINS) { highLeft += voice[left + bin] / TOP_BINS; highRight += voice[right + bin] / TOP_BINS }
            for (bin in 0..WINDOW / 2) {
                val mirror = WINDOW - bin and WINDOW - 1
                val a = real[slot][bin]
                val b = imag[slot][bin]
                val c = real[slot][mirror]
                val d = imag[slot][mirror]
                val l = (if (bin < STEM_BINS) voice[left + bin].toDouble() else highLeft) / 2
                val r = (if (bin < STEM_BINS) voice[right + bin].toDouble() else highRight) / 2
                re[bin] = l * (a + c) - r * (c - a)
                im[bin] = -(l * (b - d) + r * (b + d))
                re[mirror] = l * (a + c) + r * (c - a)
                im[mirror] = -(r * (b + d) - l * (b - d))
            }
            Beats.fft(re, im, cosines, sines)
            sum.copyInto(sum, 0, 2 * STEM_HOP)
            sum.fill(0.0, 2 * (WINDOW - STEM_HOP))
            for (i in 0 until WINDOW) {
                val gain = hann[i] / (WINDOW * WINDOW_GAIN)
                sum[2 * i] += re[i] * gain
                sum[2 * i + 1] -= im[i] * gain
            }
            if (frame < LEAD) continue
            val sung = ShortArray(2 * STEM_HOP) { (sum[it] * 32768).roundToInt().coerceIn(-32768, 32767).toShort() }
            write(sung, ShortArray(2 * STEM_HOP) { (mixes[slot][it] - sung[it]).coerceIn(-32768, 32767).toShort() })
        }
        for (slot in 0 until 2 * EDGE) {
            real[slot + STEP].copyInto(real[slot])
            imag[slot + STEP].copyInto(imag[slot])
            mixes[slot + STEP].copyInto(mixes[slot])
        }
        from = 2 * EDGE
        base += STEP
    }
}

private class WavOut(private val file: File) {
    private val out = file.outputStream().buffered().also { it.write(ByteArray(44)) }
    private var bytes = 0L

    fun write(pcm: ShortArray) {
        val block = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (s in pcm) block.putShort(s)
        out.write(block.array())
        bytes += block.capacity()
        check(bytes <= 0xFFFFFFFFL - 36) { AppText.get(R.string.ai_recording_too_large) }
    }

    fun finish(): Long {
        out.close()
        val head = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        head.put("RIFF".toByteArray()).putInt((36 + bytes).toInt()).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(2)
            .putInt(STEM_RATE).putInt(STEM_RATE * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(bytes.toInt())
        RandomAccessFile(file, "rw").use { it.write(head.array()) }
        return bytes / 4 * 1_000_000 / STEM_RATE
    }

    fun drop() {
        runCatching { out.close() }
        file.delete()
    }
}

internal object SoundSplit {
    suspend fun run(context: Context, uri: String, progress: AiProgress): Pair<AiMedia, AiMedia> {
        val files = List(2) { aiFile(context, "wav") }
        val outs = files.map(::WavOut)
        var success = false
        try {
            PcmDecoder(context, uri).use { decoder ->
                val first = checkNotNull(decoder.next()) { AppText.get(R.string.ai_no_samples_decoded) }
                val seconds = decoder.durationUs.coerceAtLeast(0) / 1e6
                val needed = (seconds * STEM_RATE * 8).toLong() + 50_000_000L
                check(files[0].parentFile!!.usableSpace >= needed) { AppText.get(R.string.ai_not_enough_storage, (needed / 1_000_000).toString()) }
                val feed = PcmFeed(decoder, first, first.rate)
                val sound: (Int) -> ShortArray = if (first.rate == STEM_RATE) feed::read else Downsampled(feed::read, first.rate, STEM_RATE)::read
                progress(0f, AppText.get(R.string.ai_loading_ai_model))
                AiNet.openStrict(context, AiModel.SoundSplit, STEM_VOICE_PARAM, STEM_VOICE_BIN).use { voice ->
                    AiNet.openStrict(context, AiModel.SoundSplit, STEM_REST_PARAM, STEM_REST_BIN).use { rest ->
                        var done = 0L
                        splitSound({ if (feed.finished) null else sound(STEM_HOP) }, { sizes ->
                            val input = listOf(Tensor(sizes, STEM_BINS, STEM_FRAMES, 2))
                            val sung = voice.forward(input, 1, sizes.size)[0].data
                            val shares = voiceShare(sung, rest.forward(input, 1, sizes.size)[0].data)
                            done += STEP
                            val part = if (seconds > 0) (done * STEM_HOP / (seconds * STEM_RATE)).toFloat().coerceAtMost(1f) else 0f
                            progress(part, AppText.get(R.string.split_sound_running, (part * 100).toInt()))
                            shares
                        }) { a, b -> outs[0].write(a); outs[1].write(b) }
                    }
                }
            }
            val made = outs.mapIndexed { i, out -> val length = out.finish(); aiMedia(context, files[i], "audio/wav", mapOf("duration" to "$length")) }
            coroutineContext.ensureActive()
            success = true
            return made[0] to made[1]
        } finally {
            if (!success) outs.forEach { it.drop() }
        }
    }
}

internal fun Scene.withSplitSound(layer: Layer, voice: AiMedia, rest: AiMedia, voiceName: String, restName: String): Scene? {
    val sound = if (layer.kind == "audio") layer else layer.extractedAudio(Layer.newId()) ?: return null
    fun part(media: AiMedia, name: String) =
        Layer(sound.node.with("id", "${Layer.newId()}").with("src", media.declaration.uri).with("label", listOf(layer.label, name).filter { it.isNotBlank() }.joinToString(" - ")).let { node ->
            node.copy(children = node.children.filterNot { it.name == AI_TAG })
        })
    val silent = update(layer.id) { it.copy(node = it.node.withChild(GainRef.name, XmlNode(GainRef.name, mapOf("value" to formatFloats(floatArrayOf(0f)))))) }
    return silent.add(part(rest, restName), listOf(rest.declaration)).add(part(voice, voiceName), listOf(voice.declaration))
}
