package app.absentmotion.audio

import android.net.Uri
import app.absentmotion.library.MediaAccess
import app.absentmotion.library.sha256String
import app.absentmotion.library.writeFileAtomically
import app.absentmotion.media.mediaVersion
import app.absentmotion.model.Scene
import app.absentmotion.platform.Context
import java.io.DataInputStream
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal object AudioEnvelope {
    const val STRIDE = 36
    const val LIMIT = 16 * 1024 * 1024
    private const val RATE = 24000
    private const val N = 1024
    private const val HOP = RATE / 100
    private val window = DoubleArray(N) { 0.5 - 0.5 * cos(2 * PI * it / N) }
    private val cosines = DoubleArray(N / 2) { cos(2 * PI * it / N) }
    private val sines = DoubleArray(N / 2) { -sin(2 * PI * it / N) }
    private val bands = IntArray(N / 2 + 1) {
        val hz = maxOf(30.0, it.toDouble() * RATE / N)
        4 + (32 * ln(hz / 30) / ln(400.0)).toInt().coerceIn(0, 31)
    }

    fun analyse(clips: List<AudioClip>, frames: Int, open: (String) -> PcmSource, checkActive: () -> Unit = {}): ByteArray {
        require(frames in 1..LIMIT / STRIDE)
        val data = ByteArray(frames * STRIDE)
        val levels = IntArray(256)
        val pcm = FloatArray(N * 2)
        val left = DoubleArray(N)
        val right = DoubleArray(N)
        val energy = DoubleArray(STRIDE)
        val gain = clips.singleOrNull()
        OfflineMix(open, clips, Resampler.ULTRA, rate = RATE, bounded = true).use { mix ->
            var next = 0L
            for (frame in 0 until frames) {
                checkActive()
                val count = if (frame == 0) N / 2 else HOP
                val end = next + count
                val block = mix.floats(next * 1_000_000 / RATE, end * 1_000_000 / RATE)
                next = end
                pcm.copyInto(pcm, 0, count * 2)
                block.copyInto(pcm, (N - count) * 2)
                var power = 0.0
                for (i in 0 until N) {
                    left[i] = pcm[2 * i] * window[i]
                    right[i] = pcm[2 * i + 1] * window[i]
                    power += left[i] * left[i] + right[i] * right[i]
                }
                if (power < 1e-8 || !power.isFinite()) continue
                Beats.fft(left, right, cosines, sines)
                energy.fill(0.0)
                energy[0] = power * N
                for (i in 1..N / 2) {
                    val j = N - i
                    val value = left[i] * left[i] + right[i] * right[i] + left[j] * left[j] + right[j] * right[j]
                    energy[when { i * RATE <= 180 * N -> 1; i * RATE <= 2500 * N -> 2; else -> 3 }] += value
                    energy[bands[i]] += value
                }
                val at = frame * STRIDE
                for (i in energy.indices) {
                    val rms = sqrt(energy[i] / (0.75 * N * N))
                    data[at + i] = (sqrt(rms) * 255).roundToInt().coerceIn(0, 255).toByte()
                }
                val level = data[at].toInt() and 255
                val volume = gain?.gainAt(frame * 10.0) ?: 1f
                if (level > 2 && volume > 0f) levels[(level / sqrt(volume)).roundToInt().coerceIn(1, 255)]++
            }
            check(mix.unreadable.isEmpty()) { "Could not decode project audio" }
        }
        var louder = levels.sum() / 20
        var reference = 255
        while (reference > 12 && louder >= levels[reference]) louder -= levels[reference--]
        val scale = ByteArray(256) { (255.0 * it * it / (reference * reference)).roundToInt().coerceAtMost(255).toByte() }
        for (i in data.indices) data[i] = scale[data[i].toInt() and 255]
        return data
    }

    class Track(val key: String?, val bytes: ByteArray)

    suspend fun tracks(context: Context, scene: Scene, sources: Set<Long>, previous: Map<Long, Track> = emptyMap()): Map<Long, Track> = withContext(Dispatchers.Default) {
        if (sources.isEmpty()) return@withContext emptyMap()
        val access = MediaAccess.forPhone(context.filesDir, TextBlips.dir)
        require(sources.size <= 128)
        val clips = AudioClip.of(scene).filter { clip ->
            val uri = Uri.parse(clip.uri)
            if (uri.scheme == "file" && (!uri.authority.isNullOrEmpty() || uri.path?.replace('\\', '/')?.startsWith("//") == true)) return@filter false
            (0L in sources || clip.layerId in sources) && !scene.isMissing(clip.uri) &&
                access.allows(clip.uri) && OfflineMix.hasSoundTrack(context, clip.uri)
        }
        val keys = clips.associateWith { clip ->
            mediaVersion(context, clip.uri)?.let { sha256String("$it|" + clip.analysisKey()) }
        }
        var budget = LIMIT
        val result = mutableMapOf<Long, Track>()
        for (source in sources) {
            val selected = if (source == 0L) clips else clips.filter { it.layerId == source }
            if (selected.isEmpty()) continue
            val frames = maxOf(scene.totalTime, selected.maxOf { it.endMs }).coerceAtLeast(0) / 10 + 1
            require(frames <= budget / STRIDE)
            budget -= frames * STRIDE
            val parts = selected.map { keys[it] }
            val file = if (null in parts) null else File(File(context.cacheDir, "envelopes"), sha256String("1|$frames|${parts.joinToString()}"))
            val cached = previous[source]
            if (cached != null && file != null && file.name == cached.key) {
                result[source] = cached
                continue
            }
            val data = file?.let { read(it, frames * STRIDE) } ?: analyse(selected, frames, { PcmDecoder(context, it) }) {
                ensureActive()
            }.also { if (file != null) save(file, it) }
            result[source] = Track(file?.name, data)
        }
        if (result == previous) previous else result
    }

    internal fun read(file: File, bytes: Int): ByteArray? = runCatching {
        if (bytes !in STRIDE..LIMIT || bytes % STRIDE != 0 || file.length() != bytes.toLong()) return null
        DataInputStream(file.inputStream().buffered()).use { input -> ByteArray(bytes).also { input.readFully(it) } }
    }.getOrNull()

    private fun save(file: File, data: ByteArray) {
        runCatching {
            writeFileAtomically(file, sync = false) { it.write(data) }
            var remaining = 128L * 1024 * 1024
            file.parentFile?.listFiles()?.filter { it.name.length == 64 }?.sortedByDescending { it.lastModified() }?.forEach {
                remaining -= it.length()
                if (remaining < 0 && it != file) it.delete()
            }
        }
    }
}
