package app.absentmotion.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.ln1p
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class BeatBand { All, Bass, Mid, High }

enum class BeatMode { Beats, Hits }

data class BeatHit(val atMs: Double, val strength: Float)

class BeatAnalysis internal constructor(
    val durationMs: Double,
    val bpm: Double,
    val periodicity: Double,
    val hopMs: Double,
    val windowMs: Double,
    val waveform: FloatArray,
    private val envelopes: Map<BeatBand, FloatArray>,
    private val frameRms: FloatArray,
    private val globalPeakRms: Float,
    private val globalPeriod: Double,
    private val globalConfidence: Double,
    private val kick: FloatArray = FloatArray(0),
    private val snare: FloatArray = FloatArray(0),
    internal val rhythm: Double = 1.0,
    private val found: BeatGrid? = null,
    private val singles: ((Float) -> List<BeatHit>)? = null,
) {
    val rhythmic: Boolean get() = found != null || rhythm >= Beats.RHYTHM_GATE

    internal val even: Boolean get() {
        val gaps = levels()[2].zipWithNext { a, b -> b.atMs - a.atMs }.sorted()
        val usual = gaps.getOrNull(gaps.size / 2) ?: return false
        return bpm > 0 && gaps.map { abs(it - usual * max(1, (it / usual).roundToInt())) }.sorted()[gaps.size / 2] < EVEN_MS
    }

    fun pick(
        band: BeatBand = BeatBand.All,
        mode: BeatMode = BeatMode.Beats,
        sensitivity: Float = 0.5f,
    ): List<BeatHit> {
        val env = envelopes[band] ?: return emptyList()
        if (env.size < 4 || globalPeakRms < 1e-5f) return emptyList()
        val s = sensitivity.coerceIn(0f, 1f)
        return when (mode) {
            BeatMode.Hits -> hits(env, s)
            BeatMode.Beats -> grid(band, s) ?: hits(env, s)
        }
    }

    fun levels(tempo: Int = 0, shift: Boolean = false): List<List<BeatHit>> {
        if (found != null) return found.levels(tempo, shift)
        if (singles != null) return Beats.levels(null, singles, tempo, shift)
        val env = envelopes[BeatBand.All]
        if (env == null || env.size < 4 || globalPeakRms < 1e-5f) return List(Beats.LEVELS) { emptyList() }
        return Beats.levels(grid(BeatBand.All, 0.5f), { hits(env, it) }, tempo, shift)
    }

    private companion object {
        const val EVEN_MS = 10.0
    }

    private fun hits(env: FloatArray, s: Float): List<BeatHit> =
        Beats.pickHits(env, frameRms, globalPeakRms, hopMs, windowMs, durationMs, if (rhythmic) s else min(s, 0.1f), strict = !rhythmic)

    private fun grid(band: BeatBand, s: Float): List<BeatHit>? {
        if (!rhythmic) return null
        val env = envelopes[band] ?: return null
        if (found != null) {
            val marks = if (s <= 0.18f) found.beats(2) else found.levels(if (s >= 0.85f) 1 else 0, false)[2]
            return Beats.alongGrid(marks, env, frameRms, globalPeakRms, hopMs, windowMs, durationMs, s)
        }
        return Beats.trackBeats(
            env = env,
            allEnv = envelopes[BeatBand.All] ?: env,
            kick = kick,
            snare = snare,
            rms = frameRms,
            peakRms = globalPeakRms,
            hopMs = hopMs,
            windowMs = windowMs,
            durationMs = durationMs,
            sensitivity = s,
            fallbackPeriod = globalPeriod,
            fallbackConfidence = globalConfidence,
        )
    }
}

object Beats {
    const val ANALYSIS_RATE = 24000
    private const val HOP_SECONDS = 0.010
    private const val BANDS_PER_OCTAVE = 24
    private const val MIN_HZ = 30.0
    private const val MAX_HZ = 16000.0
    private const val BASS_MAX_HZ = 180.0
    private const val MID_MAX_HZ = 2500.0
    private const val MIN_BPM = 55.0
    private const val MAX_BPM = 215.0
    private const val START_BPM = 120.0
    private const val BPM_STD = 1.0
    private const val TIGHTNESS = 100.0
    private const val WAVEFORM_BARS = 160
    private const val AGC_DECAY = 0.9965
    private const val LOG_FLOOR_RATIO = 0.004
    private const val TEMPOGRAM_WINDOW_MS = 8000.0
    private const val TEMPOGRAM_STEP_MS = 1000.0
    private const val MIN_PERIODICITY = 0.14
    const val LEVELS = 5
    internal const val RHYTHM_GATE = 0.075
    private const val CLEAR_RHYTHM = 0.2
    private const val NOISE_FLATNESS = 0.5
    private const val MERGE_MS = 40.0
    private const val DRUM_MIN_VOTES = 16
    private const val DRUM_FLIP_SHARE = 0.55
    private const val KICK_FLIP_SHARE = 0.6
    private const val AMBIGUOUS_PHASE = 1.15
    private const val EDGE_SUPPORT = 0.15f
    private const val DRUM_FIT_MIN = 0.4
    private const val DRUM_FIT_GAIN = 1.3
    private const val STRICT_DELTA_MEAN = 3.0f
    private const val STRICT_DELTA_MAX = 0.45f
    private const val STRICT_FLOOR_SHARE = 0.30f
    private const val KICK_MIN_HZ = 35.0
    private const val KICK_MAX_HZ = 110.0
    private const val SNARE_MIN_HZ = 1500.0
    private const val SNARE_MAX_HZ = 7000.0

    fun detect(
        pcm: FloatArray,
        rate: Int,
        band: BeatBand = BeatBand.All,
        mode: BeatMode = BeatMode.Beats,
        sensitivity: Float = 0.5f,
    ): List<Double> = analyze(pcm, rate).pick(band, mode, sensitivity).map { it.atMs }

    fun analyze(pcm: FloatArray, rate: Int): BeatAnalysis = Stream(rate).also { it.add(pcm, pcm.size) }.analyze()

    class Stream(rate: Int, private val bands: Boolean = true) {
        private val safeRate = rate.coerceAtLeast(1)
        private val windowSize = when {
            safeRate <= 16000 -> 1024
            safeRate <= 32000 -> 2048
            else -> 4096
        }
        private val halfWindow = windowSize / 2
        private val hop = (safeRate * HOP_SECONDS).roundToInt().coerceAtLeast(1)
        private val diffLag = (windowSize / (4.0 * hop)).roundToInt().coerceIn(1, 3)
        private val ringSize = diffLag + 1
        private val window = DoubleArray(windowSize) { 0.5 - 0.5 * cos(2 * PI * it / windowSize) }
        private val norm = 2.0 / window.sum()
        private val cosines = DoubleArray(windowSize / 2) { cos(2 * PI * it / windowSize) }
        private val sines = DoubleArray(windowSize / 2) { -sin(2 * PI * it / windowSize) }
        private val filter = SuperFluxFilter(windowSize, safeRate, BANDS_PER_OCTAVE, MIN_HZ, min(MAX_HZ, safeRate * 0.48))
        private val bandCount = filter.bandCount
        private val re = DoubleArray(windowSize)
        private val im = DoubleArray(windowSize)
        private val pending = FloatArray(windowSize)
        private var have = halfWindow
        private var skip = 0
        private var totalSamples = 0L
        private val magRing = Array(ringSize) { FloatArray(bandCount) }
        private var ringPos = 0
        private var agc = 0.0
        private var rmsData = FloatArray(256)
        private var peakData = FloatArray(256)
        private var bassRaw = FloatArray(256)
        private var midRaw = FloatArray(256)
        private var highRaw = FloatArray(256)
        private var allRaw = FloatArray(256)
        private var kickRaw = FloatArray(256)
        private var snareRaw = FloatArray(256)
        private var frames = 0
        private var flatSum = 0.0
        private var flatCount = 0

        fun add(pcm: FloatArray, count: Int) {
            var i = 0
            while (i < count) {
                if (skip > 0) {
                    val dropped = min(skip, count - i)
                    skip -= dropped
                    i += dropped
                    totalSamples += dropped
                    continue
                }
                val take = min(windowSize - have, count - i)
                System.arraycopy(pcm, i, pending, have, take)
                have += take
                i += take
                totalSamples += take
                if (have < windowSize) continue
                processFrame(pending)
                if (hop >= windowSize) {
                    skip = hop - windowSize
                    have = 0
                } else {
                    System.arraycopy(pending, hop, pending, 0, windowSize - hop)
                    have = windowSize - hop
                }
            }
        }

        private fun processFrame(buf: FloatArray) {
            var sq = 0.0
            var pk = 0f
            for (i in 0 until windowSize) {
                val sample = buf[i]
                val a = abs(sample)
                if (a > pk) pk = a
                sq += sample * sample
            }
            val rms = sqrt(sq / windowSize).toFloat()
            if (frames == rmsData.size) {
                val grown = rmsData.size * 2
                rmsData = rmsData.copyOf(grown)
                peakData = peakData.copyOf(grown)
                bassRaw = bassRaw.copyOf(grown)
                midRaw = midRaw.copyOf(grown)
                highRaw = highRaw.copyOf(grown)
                allRaw = allRaw.copyOf(grown)
                kickRaw = kickRaw.copyOf(grown)
                snareRaw = snareRaw.copyOf(grown)
            }
            rmsData[frames] = rms
            peakData[frames] = pk
            if (!bands) {
                frames++
                return
            }
            agc = max(rms.toDouble(), agc * AGC_DECAY)
            for (i in 0 until windowSize) {
                re[i] = buf[i] * window[i]
                im[i] = 0.0
            }
            fft(re, im, cosines, sines)
            val cur = magRing[ringPos]
            for (b in 0 until bandCount) {
                var sum = 0.0
                val from = filter.start[b]
                val to = filter.end[b]
                val w = filter.weights[b]
                for (k in from..to) {
                    val mag = sqrt(re[k] * re[k] + im[k] * im[k])
                    sum += w[k - from] * mag
                }
                cur[b] = (sum * norm).toFloat()
            }
            if (frames % 4 == 0 && rms > 1e-4f) {
                var logSum = 0.0
                var linSum = 0.0
                for (b in 0 until bandCount) {
                    val v = cur[b] + 1e-9
                    logSum += ln(v)
                    linSum += v
                }
                flatSum += exp(logSum / bandCount) / (linSum / bandCount)
                flatCount++
            }
            if (frames >= diffLag) {
                val prevSlot = (ringPos - diffLag + ringSize) % ringSize
                val prev = magRing[prevSlot]
                val localFloor = max(1e-9, max(agc, rms.toDouble()) * LOG_FLOOR_RATIO)
                val invFloor = 1.0 / localFloor
                var bSum = 0.0
                var mSum = 0.0
                var hSum = 0.0
                var kSum = 0.0
                var sSum = 0.0
                for (b in 0 until bandCount) {
                    var ref = prev[b]
                    if (b > 0 && prev[b - 1] > ref) ref = prev[b - 1]
                    if (b + 1 < bandCount && prev[b + 1] > ref) ref = prev[b + 1]
                    val cVal = cur[b]
                    if (cVal > ref) {
                        val diff = ln1p(cVal * invFloor) - ln1p(ref * invFloor)
                        if (diff > 0.0) {
                            when {
                                b < filter.bassEnd -> bSum += diff
                                b < filter.midEnd -> mSum += diff
                                else -> hSum += diff
                            }
                            if (b in filter.kickFrom until filter.kickTo) kSum += diff
                            if (b in filter.snareFrom until filter.snareTo) sSum += diff
                        }
                    }
                }
                val bv = (bSum / filter.bassCount).toFloat()
                val mv = (mSum / filter.midCount).toFloat()
                val hv = (hSum / filter.highCount).toFloat()
                bassRaw[frames] = bv
                midRaw[frames] = mv
                highRaw[frames] = hv
                allRaw[frames] = 1.45f * bv + 1.15f * mv + 0.65f * hv + 0.55f * sqrt((bv * (mv + hv)).coerceAtLeast(0f))
                kickRaw[frames] = (kSum / max(1, filter.kickTo - filter.kickFrom)).toFloat()
                snareRaw[frames] = (sSum / max(1, filter.snareTo - filter.snareFrom)).toFloat()
            } else {
                bassRaw[frames] = 0f
                midRaw[frames] = 0f
                highRaw[frames] = 0f
                allRaw[frames] = 0f
                kickRaw[frames] = 0f
                snareRaw[frames] = 0f
            }
            ringPos = (ringPos + 1) % ringSize
            frames++
        }

        internal fun analyze(found: BeatGrid? = null, singles: ((Float) -> List<BeatHit>)? = null): BeatAnalysis {
            val hopMs = hop * 1000.0 / safeRate
            val windowMs = windowSize * 1000.0 / safeRate
            val durationMs = totalSamples * 1000.0 / safeRate
            if (frames < 4) {
                return BeatAnalysis(durationMs, 0.0, 0.0, hopMs, windowMs, FloatArray(0), emptyMap(), FloatArray(0), 0f, 0.0, 0.0)
            }
            val n = frames
            val rms = rmsData.copyOf(n)
            val peaks = peakData.copyOf(n)
            var peakRms = 0f
            var peakAmp = 0f
            for (i in 0 until n) {
                if (rms[i] > peakRms) peakRms = rms[i]
                if (peaks[i] > peakAmp) peakAmp = peaks[i]
            }
            val waveform = buildWaveform(peaks, n, peakAmp, durationMs)
            if (peakRms < 1e-5f) {
                return BeatAnalysis(durationMs, 0.0, 0.0, hopMs, windowMs, waveform, emptyMap(), rms, 0f, 0.0, 0.0)
            }
            if (!bands) {
                return BeatAnalysis(durationMs, found?.bpm ?: 0.0, 0.0, hopMs, windowMs, waveform, emptyMap(), rms, peakRms, 0.0, 0.0, found = found, singles = singles.takeIf { found == null })
            }
            val envAll = polishEnvelope(allRaw, n, hopMs)
            val envBass = polishEnvelope(bassRaw, n, hopMs)
            val envMid = polishEnvelope(midRaw, n, hopMs)
            val envHigh = polishEnvelope(highRaw, n, hopMs)
            val envKick = polishEnvelope(kickRaw, n, hopMs)
            val envSnare = polishEnvelope(snareRaw, n, hopMs)
            val estimate = estimateTempo(envAll, hopMs, strongDrumPeaks(envKick, envSnare))
            val rhythm = rhythmStrength(envAll, hopMs).let { r ->
                if (r < RHYTHM_GATE || r >= CLEAR_RHYTHM || flatSum / max(1, flatCount) < NOISE_FLATNESS) r
                else if (trackBeats(envAll, envAll, envKick, envSnare, rms, peakRms, hopMs, windowMs, durationMs, 0.5f, estimate.period, estimate.confidence, steadyOnly = true) != null) r
                else 0.0
            }
            val bpm = if (found != null) found.bpm else if (rhythm >= RHYTHM_GATE && estimate.confidence >= MIN_PERIODICITY && estimate.period > 0.0) 60_000.0 / (estimate.period * hopMs) else 0.0
            return BeatAnalysis(
                durationMs = durationMs,
                bpm = bpm,
                periodicity = estimate.confidence,
                hopMs = hopMs,
                windowMs = windowMs,
                waveform = waveform,
                envelopes = mapOf(
                    BeatBand.All to envAll,
                    BeatBand.Bass to envBass,
                    BeatBand.Mid to envMid,
                    BeatBand.High to envHigh,
                ),
                frameRms = rms,
                globalPeakRms = peakRms,
                globalPeriod = estimate.period,
                globalConfidence = estimate.confidence,
                kick = envKick,
                snare = envSnare,
                rhythm = rhythm,
                found = found,
            )
        }

        fun beats(
            band: BeatBand = BeatBand.All,
            mode: BeatMode = BeatMode.Beats,
            sensitivity: Float = 0.5f,
        ): List<Double> = analyze().pick(band, mode, sensitivity).map { it.atMs }
    }

    private fun polishEnvelope(raw: FloatArray, n: Int, hopMs: Double): FloatArray {
        val smoothed = FloatArray(n)
        if (n < 3) {
            System.arraycopy(raw, 0, smoothed, 0, n)
            return smoothed
        }
        smoothed[0] = raw[0]
        for (i in 1 until n - 1) {
            smoothed[i] = 0.15f * raw[i - 1] + 0.70f * raw[i] + 0.15f * raw[i + 1]
        }
        smoothed[n - 1] = raw[n - 1]
        val half = (120.0 / hopMs).roundToInt().coerceIn(4, 24)
        val scratch = FloatArray(2 * half + 1)
        val out = FloatArray(n)
        for (i in 0 until n) {
            val from = max(0, i - half)
            val to = min(n, i + half + 1)
            var c = 0
            for (k in from until to) scratch[c++] = smoothed[k]
            scratch.sort(0, c)
            val baseline = scratch[c / 2]
            out[i] = (smoothed[i] - baseline).coerceAtLeast(0f)
        }
        return out
    }

    private fun buildWaveform(peaks: FloatArray, frames: Int, maxAmp: Float, durationMs: Double): FloatArray {
        val target = (durationMs / 40.0).roundToInt().coerceIn(WAVEFORM_BARS, 2400)
        val bars = min(target, frames)
        if (bars <= 0) return FloatArray(0)
        val out = FloatArray(bars)
        val inv = if (maxAmp > 1e-6f) 1f / maxAmp else 0f
        for (b in 0 until bars) {
            val from = (b.toLong() * frames / bars).toInt()
            val to = max(from + 1, ((b + 1).toLong() * frames / bars).toInt())
            var top = 0f
            for (i in from until min(frames, to)) if (peaks[i] > top) top = peaks[i]
            out[b] = (top * inv).coerceIn(0f, 1f)
        }
        return out
    }

    private data class RawPeak(val frame: Double, val value: Float, val ratio: Float)

    private data class TempoEstimate(val period: Double, val confidence: Double)

    internal fun pickHits(
        env: FloatArray,
        rms: FloatArray,
        peakRms: Float,
        hopMs: Double,
        windowMs: Double,
        durationMs: Double,
        sensitivity: Float,
        strict: Boolean = false,
    ): List<BeatHit> {
        val combineMs = 220.0 - 165.0 * sensitivity
        val deltaMean = if (strict) STRICT_DELTA_MEAN else 1.60f - 1.15f * sensitivity
        val deltaMax = if (strict) STRICT_DELTA_MAX else 0.34f - 0.27f * sensitivity
        val floorShare = if (strict) STRICT_FLOOR_SHARE else 0.16f - 0.135f * sensitivity
        val peaks = detectSuperFluxPeaks(env, rms, peakRms, hopMs, combineMs, deltaMean, deltaMax, floorShare)
        return toHits(peaks, hopMs, windowMs, durationMs)
    }

    internal fun trackBeats(
        env: FloatArray,
        allEnv: FloatArray,
        kick: FloatArray,
        snare: FloatArray,
        rms: FloatArray,
        peakRms: Float,
        hopMs: Double,
        windowMs: Double,
        durationMs: Double,
        sensitivity: Float,
        fallbackPeriod: Double,
        fallbackConfidence: Double,
        steadyOnly: Boolean = false,
    ): List<BeatHit>? {
        val strongOnsets = detectSuperFluxPeaks(
            env = env,
            rms = rms,
            peakRms = peakRms,
            hopMs = hopMs,
            combineMs = 110.0,
            deltaMean = 1.35f - 0.65f * sensitivity,
            deltaMax = 0.22f - 0.11f * sensitivity,
            floorShare = 0.18f - 0.08f * sensitivity,
        )
        if (strongOnsets.size < 4 || durationMs < 1500.0) return null
        val ownEst = if (env === allEnv) TempoEstimate(fallbackPeriod, fallbackConfidence) else estimateTempo(env, hopMs)
        val est = when {
            ownEst.confidence >= MIN_PERIODICITY && ownEst.period > 0.0 -> ownEst
            fallbackConfidence >= MIN_PERIODICITY && fallbackPeriod > 0.0 -> TempoEstimate(fallbackPeriod, fallbackConfidence)
            else -> return null
        }
        var targetPeriod = est.period
        val periodMs = targetPeriod * hopMs
        if (sensitivity <= 0.18f && periodMs < 680.0) {
            targetPeriod *= 2.0
        } else if (sensitivity >= 0.85f && periodMs > 380.0) {
            targetPeriod *= 0.5
        }
        val periods = localPeriods(env, targetPeriod, hopMs)
        val normEnv = normalizeOnsets(env)
        val localScore = beatLocalScore(normEnv, periods)
        val tracked = trackBeatsDp(localScore, periods, TIGHTNESS)
        if (tracked.isEmpty()) return null
        var trimmed = trimBeats(localScore, tracked, env, rms, peakRms, hopMs)
        if (trimmed.isEmpty()) return null

        val envGlobalMax = env.maxOrNull()?.coerceAtLeast(1e-6f) ?: 1f
        val snapFrames = max(1, (22.0 / hopMs).roundToInt())
        val silenceFloor = peakRms * 0.004f
        val beats = ArrayList<RawPeak>(trimmed.size)
        val steady = steadyGrid(trimmed, targetPeriod, env, kick, snare, snapFrames)
        if (steady == null && steadyOnly) return null
        if (steady != null) {
            val period = steady.second
            for (g in steady.first) {
                val c = g.roundToInt()
                if (!isAudibleAround(rms, c, (period * 0.55).roundToInt(), silenceFloor)) continue
                val snapped = alignToLocalPeak(env, c, snapFrames)
                val at = if (snapped == c.toDouble()) g else snapped
                val valAt = localEnvPeak(env, c, snapFrames)
                val ratio = (valAt / envGlobalMax).coerceIn(0.2f, 1f)
                if (beats.isEmpty() || at - beats.last().frame >= max(2.0, period * 0.35)) {
                    beats.add(RawPeak(at, valAt, ratio))
                }
            }
        } else {
            if (trimmed.size >= 3 && trimmed[0] < 3) {
                val p0 = periods[trimmed[1]]
                if (abs((trimmed[1] - trimmed[0]) - p0) > p0 * 0.25) trimmed = trimmed.drop(1)
            }
            for (at in trimmed) {
                if (!isAudibleAround(rms, at, (periods[at] * 0.55).roundToInt(), silenceFloor)) continue
                val aligned = alignToLocalPeak(env, at, snapFrames)
                val valAt = localEnvPeak(env, at, snapFrames)
                val ratio = (valAt / envGlobalMax).coerceIn(0.2f, 1f)
                if (beats.isEmpty() || aligned - beats.last().frame >= max(2.0, periods[at] * 0.35)) {
                    beats.add(RawPeak(aligned, valAt, ratio))
                }
            }
        }
        if (beats.size < 2) return null
        return toHits(adjusted(beats, env, rms, peakRms, hopMs, sensitivity), hopMs, windowMs, durationMs)
    }

    private fun adjusted(beats: List<RawPeak>, env: FloatArray, rms: FloatArray, peakRms: Float, hopMs: Double, sensitivity: Float): List<RawPeak> = when {
        sensitivity in 0.19f..0.38f -> thinWeakBeats(beats, sensitivity)
        sensitivity in 0.62f..0.84f -> augmentSubdivisionBeats(beats, env, rms, peakRms, hopMs, sensitivity)
        else -> beats
    }

    internal fun alongGrid(marks: List<BeatHit>, env: FloatArray, rms: FloatArray, peakRms: Float, hopMs: Double, windowMs: Double, durationMs: Double, sensitivity: Float): List<BeatHit> {
        val reach = max(1, (22.0 / hopMs).roundToInt())
        val beats = marks.map {
            val at = (it.atMs - attackShift(windowMs)) / hopMs
            RawPeak(at, localEnvPeak(env, at.roundToInt(), reach), 1f)
        }
        return toHits(adjusted(beats, env, rms, peakRms, hopMs, sensitivity), hopMs, windowMs, durationMs)
    }

    private fun attackShift(windowMs: Double) = min(22.0, windowMs * 0.235)

    private fun steadyGrid(
        beats: List<Int>,
        period: Double,
        env: FloatArray,
        kick: FloatArray,
        snare: FloatArray,
        snapFrames: Int,
    ): Pair<List<Double>, Double>? {
        if (beats.size < 12 || period < 4.0) return null
        val n = env.size
        val iv = DoubleArray(beats.size - 1) { (beats[it + 1] - beats[it]).toDouble() }
        if (iv.count { abs(it - period) <= period * 0.05 } < iv.size * 0.75) return null
        val (p, f0) = fitGrid(env, period)
        var whole = 0
        var half = 0
        for (b in beats) {
            var ph = ((b - f0) / p) % 1.0
            if (ph < 0) ph += 1.0
            if (min(ph, 1.0 - ph) <= 0.15) whole++ else if (abs(ph - 0.5) <= 0.15) half++
        }
        if (whole + half < beats.size * 0.85) return null
        var phase = if (half > whole) f0 + p / 2.0 else f0
        val kickShare = offbeatShare(kick, phase, p)
        val snareShare = offbeatShare(snare, phase, p)
        val shares = listOfNotNull(kickShare, snareShare)
        if (shares.isNotEmpty() && shares.average() > DRUM_FLIP_SHARE &&
            ((kickShare ?: 0.0) > KICK_FLIP_SHARE || phaseScore(env, phase, p) <= phaseScore(env, phase + p / 2.0, p) * AMBIGUOUS_PHASE)
        ) {
            phase += p / 2.0
        }

        val lo = beats.first() - p * 0.5
        val hi = beats.last() + p * 0.5
        val all = ArrayList<Double>()
        var t = phase - floor(phase / p) * p
        while (t <= n - 1) {
            all.add(t)
            t += p
        }
        val core = all.indices.filter { all[it] in lo..hi }
        if (core.size < 2) return null
        val support = core.map { localEnvPeak(env, all[it].roundToInt(), snapFrames) }.sorted()
        val need = support[support.size / 2] * EDGE_SUPPORT
        fun supported(i: Int) = localEnvPeak(env, all[i].roundToInt(), snapFrames) >= need
        var from = core.first()
        var misses = 0
        var i = from - 1
        while (i >= 0 && misses < 2) {
            if (supported(i)) { from = i; misses = 0 } else misses++
            i--
        }
        var to = core.last()
        misses = 0
        i = to + 1
        while (i < all.size && misses < 2) {
            if (supported(i)) { to = i; misses = 0 } else misses++
            i++
        }
        return all.subList(from, to + 1).toList() to p
    }

    private fun fitGrid(env: FloatArray, period: Double): Pair<Double, Double> {
        val n = env.size
        val sigma = max(1.0, period / 32.0)
        val halfW = ceil(sigma * 3.0).toInt()
        val kernel = DoubleArray(2 * halfW + 1) { k -> exp(-0.5 * ((k - halfW) / sigma).pow(2)) }
        val smooth = DoubleArray(n)
        for (i in 0 until n) {
            var acc = 0.0
            for (j in max(0, i - halfW)..min(n - 1, i + halfW)) acc += env[j] * kernel[j - i + halfW]
            smooth[i] = acc
        }
        fun score(p: Double, f: Double): Double {
            var sum = 0.0
            var count = 0
            var t = f
            while (t < n - 1) {
                val i = t.toInt()
                sum += smooth[i] + (smooth[i + 1] - smooth[i]) * (t - i)
                count++
                t += p
            }
            return if (count > 0) sum / count else 0.0
        }
        var bestP = period
        var bestF = 0.0
        var best = Double.NEGATIVE_INFINITY
        var p = period * 0.99
        while (p <= period * 1.01) {
            var f = 0.0
            while (f < p) {
                val v = score(p, f)
                if (v > best) { best = v; bestP = p; bestF = f }
                f += 0.5
            }
            p += period * 0.0005
        }
        val cp = bestP
        val cf = bestF
        p = cp - period * 0.0005
        while (p <= cp + period * 0.0005) {
            var f = cf - 0.5
            while (f <= cf + 0.5) {
                if (f >= 0.0) {
                    val v = score(p, f)
                    if (v > best) { best = v; bestP = p; bestF = f }
                }
                f += 0.05
            }
            p += period * 0.00002
        }
        return bestP to bestF
    }

    private fun offbeatShare(env: FloatArray, phase: Double, period: Double): Double? {
        val n = env.size
        if (n < 3) return null
        val peaks = ArrayList<Int>()
        for (i in 1 until n - 1) if (env[i] > env[i - 1] && env[i] >= env[i + 1] && env[i] > 0f) peaks.add(i)
        if (peaks.size < 8) return null
        val values = peaks.map { env[it] }.sorted()
        val cut = values[((values.size - 1) * 0.9).roundToInt()]
        var on = 0
        var off = 0
        for (i in peaks) {
            if (env[i] < cut) continue
            var ph = ((i - phase) / period) % 1.0
            if (ph < 0) ph += 1.0
            if (ph < 0.125 || ph >= 0.875) on++ else if (ph >= 0.375 && ph < 0.625) off++
        }
        if (on + off < DRUM_MIN_VOTES / 2) return null
        return off.toDouble() / (on + off)
    }

    private fun phaseScore(env: FloatArray, phase: Double, period: Double): Double {
        val n = env.size
        var sum = 0.0
        var count = 0
        var t = phase - floor(phase / period) * period
        while (t < n - 1) {
            val i = t.toInt()
            var top = 0f
            for (k in max(0, i - 2)..min(n - 1, i + 2)) if (env[k] > top) top = env[k]
            sum += top
            count++
            t += period
        }
        return if (count > 0) sum / count else 0.0
    }

    internal fun levels(grid: List<BeatHit>?, hitsAt: (Float) -> List<BeatHit>, tempo: Int, shift: Boolean): List<List<BeatHit>> {
        val hits = hitsAt(0.65f)
        if (grid == null || grid.size < 2) {
            val three = hitsAt(0.5f)
            if (three.isEmpty()) return List(LEVELS) { if (it >= 3) mergeHits(three, if (it == 3) hits else mergeHits(hits, hitsAt(0.8f))) else emptyList() }
            val sorted = three.map { it.strength }.sorted()
            fun above(q: Double) = sorted[((sorted.size - 1) * q).roundToInt()].let { cut -> three.filter { it.strength >= cut } }
            val four = mergeHits(three, hits)
            return listOf(above(0.75), above(0.5), three, four, mergeHits(four, hitsAt(0.8f)))
        }
        val base = when {
            tempo < 0 -> grid.filterIndexed { i, _ -> i % 2 == (if (shift) 1 else 0) }
            tempo > 0 -> doubled(grid, hits).let { if (shift) midpoints(it, hits) else it }
            shift -> midpoints(grid, hits)
            else -> grid
        }
        if (base.size < 2) return List(LEVELS) { base }
        val two = strongerHalf(base)
        val one = strongerHalf(two)
        val four = doubled(base, hits, requireHit = true)
        val five = mergeHits(four, hits)
        return listOf(one, two, base, four, five)
    }

    private fun strongerHalf(beats: List<BeatHit>): List<BeatHit> {
        if (beats.size < 2) return beats
        var even = 0.0
        var odd = 0.0
        beats.forEachIndexed { i, b -> if (i % 2 == 0) even += b.strength else odd += b.strength }
        val keep = if (odd > even * 1.05) 1 else 0
        return beats.filterIndexed { i, _ -> i % 2 == keep }
    }

    private fun midpoints(beats: List<BeatHit>, hits: List<BeatHit>): List<BeatHit> =
        (0 until beats.size - 1).map { i -> between(beats[i], beats[i + 1], hits) ?: BeatHit((beats[i].atMs + beats[i + 1].atMs) / 2.0, min(beats[i].strength, beats[i + 1].strength) * 0.6f) }

    private fun doubled(beats: List<BeatHit>, hits: List<BeatHit>, requireHit: Boolean = false): List<BeatHit> {
        val out = ArrayList<BeatHit>(beats.size * 2)
        for (i in beats.indices) {
            out.add(beats[i])
            if (i + 1 < beats.size) {
                val mid = between(beats[i], beats[i + 1], hits)
                if (mid != null) out.add(mid)
                else if (!requireHit) out.add(BeatHit((beats[i].atMs + beats[i + 1].atMs) / 2.0, min(beats[i].strength, beats[i + 1].strength) * 0.6f))
            }
        }
        return out
    }

    private fun between(a: BeatHit, b: BeatHit, hits: List<BeatHit>): BeatHit? {
        val mid = (a.atMs + b.atMs) / 2.0
        val reach = (b.atMs - a.atMs) * 0.15
        var lo = 0
        var hi = hits.size
        while (lo < hi) {
            val m = (lo + hi) ushr 1
            if (hits[m].atMs < mid - reach) lo = m + 1 else hi = m
        }
        var best: BeatHit? = null
        var i = lo
        while (i < hits.size && hits[i].atMs <= mid + reach) {
            if (best == null || abs(hits[i].atMs - mid) < abs(best.atMs - mid)) best = hits[i]
            i++
        }
        return best
    }

    private fun mergeHits(beats: List<BeatHit>, hits: List<BeatHit>): List<BeatHit> {
        val out = ArrayList<BeatHit>(beats.size + hits.size)
        var j = 0
        for (h in hits) {
            while (j < beats.size && beats[j].atMs < h.atMs - MERGE_MS) { out.add(beats[j]); j++ }
            val near = (j < beats.size && abs(beats[j].atMs - h.atMs) <= MERGE_MS) ||
                (out.isNotEmpty() && abs(out.last().atMs - h.atMs) <= MERGE_MS)
            if (!near) out.add(h)
        }
        while (j < beats.size) { out.add(beats[j]); j++ }
        out.sortBy { it.atMs }
        return out
    }

    private fun thinWeakBeats(beats: List<RawPeak>, sensitivity: Float): List<RawPeak> {
        if (beats.size < 4) return beats
        val frac = ((0.38f - sensitivity) / 0.19f).coerceIn(0f, 1f)
        val sorted = beats.map { it.value }.sorted()
        val cut = sorted[((sorted.size - 1) * (frac * 0.48f)).roundToInt().coerceIn(0, sorted.lastIndex)]
        val kept = beats.filter { it.value >= cut }
        return if (kept.size >= 2) kept else beats
    }

    private fun augmentSubdivisionBeats(
        beats: List<RawPeak>,
        env: FloatArray,
        rms: FloatArray,
        peakRms: Float,
        hopMs: Double,
        sensitivity: Float,
    ): List<RawPeak> {
        val extraPeaks = detectSuperFluxPeaks(
            env = env,
            rms = rms,
            peakRms = peakRms,
            hopMs = hopMs,
            combineMs = 70.0,
            deltaMean = 1.45f - 0.85f * sensitivity,
            deltaMax = 0.28f - 0.18f * sensitivity,
            floorShare = 0.14f - 0.08f * sensitivity,
        )
        if (extraPeaks.isEmpty()) return beats
        val medianStrength = beats.map { it.value }.sorted().let { it[it.size / 2] }
        val minExtra = medianStrength * (0.85f - 0.50f * ((sensitivity - 0.62f) / 0.22f).coerceIn(0f, 1f))
        val merged = ArrayList<RawPeak>(beats.size + extraPeaks.size)
        merged.addAll(beats)
        val minGap = (70.0 / hopMs)
        for (p in extraPeaks) {
            if (p.value < minExtra) continue
            if (beats.none { abs(it.frame - p.frame) < minGap }) {
                merged.add(p)
            }
        }
        merged.sortBy { it.frame }
        return merged
    }

    private fun alignToLocalPeak(env: FloatArray, center: Int, radius: Int): Double {
        val n = env.size
        val from = max(1, center - radius)
        val to = min(n - 2, center + radius)
        var bestIdx = -1
        var bestVal = 0f
        var windowMax = 0f
        for (i in max(0, center - radius * 2)..min(n - 1, center + radius * 2)) {
            if (env[i] > windowMax) windowMax = env[i]
        }
        if (windowMax <= 1e-6f) return center.toDouble()
        for (i in from..to) {
            val v = env[i]
            if (v >= env[i - 1] && v >= env[i + 1] && (v > env[i - 1] || v > env[i + 1]) && v > bestVal) {
                bestVal = v
                bestIdx = i
            }
        }
        if (bestIdx < 0 || bestVal < windowMax * 0.35f) return center.toDouble()
        return parabolicIndex(env, bestIdx)
    }

    private fun parabolicIndex(env: FloatArray, i: Int): Double {
        if (i <= 0 || i + 1 >= env.size) return i.toDouble()
        val a = env[i - 1].toDouble()
        val b = env[i].toDouble()
        val c = env[i + 1].toDouble()
        val denom = a - 2.0 * b + c
        val delta = if (abs(denom) > 1e-9) (0.5 * (a - c) / denom).coerceIn(-0.5, 0.5) else 0.0
        return i + delta
    }

    private fun isAudibleAround(rms: FloatArray, center: Int, halfSpan: Int, floor: Float): Boolean {
        val from = max(0, center - halfSpan)
        val to = min(rms.size - 1, center + halfSpan)
        for (i in from..to) if (rms[i] >= floor) return true
        return false
    }

    private fun localEnvPeak(env: FloatArray, center: Int, radius: Int): Float {
        var top = 0f
        val from = max(0, center - radius)
        val to = min(env.size - 1, center + radius)
        for (i in from..to) if (env[i] > top) top = env[i]
        return top
    }

    private fun toHits(peaks: List<RawPeak>, hopMs: Double, windowMs: Double, durationMs: Double): List<BeatHit> {
        if (peaks.isEmpty()) return emptyList()
        var top = 0f
        for (p in peaks) if (p.value > top) top = p.value
        val scale = if (top > 1e-6f) 1f / top else 1f
        val attackShiftMs = attackShift(windowMs)
        val out = ArrayList<BeatHit>(peaks.size)
        for (p in peaks) {
            val ms = (p.frame * hopMs + attackShiftMs).coerceIn(0.0, durationMs)
            val strength = (0.3f + 0.7f * (p.value * scale).coerceIn(0f, 1f)).coerceIn(0.25f, 1f)
            if (out.isEmpty() || ms - out.last().atMs >= 40.0) {
                out.add(BeatHit(ms, strength))
            }
        }
        return out
    }

    private fun detectSuperFluxPeaks(
        env: FloatArray,
        rms: FloatArray,
        peakRms: Float,
        hopMs: Double,
        combineMs: Double,
        deltaMean: Float,
        deltaMax: Float,
        floorShare: Float,
    ): List<RawPeak> {
        val n = env.size
        if (n < 3) return emptyList()
        val sorted = env.copyOf()
        sorted.sort()
        val p995 = sorted[((n - 1) * 995L / 1000L).toInt()].coerceAtLeast(sorted.last() * 0.6f)
        if (p995 <= 1e-6f) return emptyList()
        val globalFloor = p995 * floorShare
        val rmsFloor = peakRms * 0.008f
        val preMax = (30.0 / hopMs).roundToInt().coerceIn(1, 6)
        val postMax = (30.0 / hopMs).roundToInt().coerceIn(1, 6)
        val avgRadius = (160.0 / hopMs).roundToInt().coerceIn(6, 40)
        val maxRadius = (550.0 / hopMs).roundToInt().coerceIn(10, 90)
        val combine = (combineMs / hopMs).roundToInt().coerceAtLeast(2)
        val prefix = DoubleArray(n + 1)
        for (i in 0 until n) prefix[i + 1] = prefix[i] + env[i]
        val localMax = slidingMax(env, maxRadius)
        val chosen = ArrayList<Int>()
        for (i in 1 until n - 1) {
            val v = env[i]
            if (v < globalFloor) continue
            if (rms[i] < rmsFloor && rms[min(n - 1, i + 1)] < rmsFloor) continue
            var isPeak = true
            val mFrom = max(0, i - preMax)
            val mTo = min(n - 1, i + postMax)
            for (k in mFrom..mTo) {
                if (k != i && env[k] > v) {
                    isPeak = false
                    break
                }
            }
            if (!isPeak) continue
            if (v == env[i - 1] && v == env[i + 1]) continue
            val aFrom = max(0, i - avgRadius)
            val aTo = min(n, i + avgRadius + 1)
            val mean = ((prefix[aTo] - prefix[aFrom]) / (aTo - aFrom)).toFloat()
            val threshold = mean * (1f + deltaMean) + localMax[i] * deltaMax
            if (v < threshold) continue
            val last = chosen.lastOrNull()
            if (last == null || i - last >= combine) {
                chosen.add(i)
            } else if (v > env[last]) {
                chosen[chosen.lastIndex] = i
            }
        }
        return chosen.map { i ->
            val lmax = localMax[i].coerceAtLeast(1e-6f)
            RawPeak(parabolicIndex(env, i), env[i], (env[i] / lmax).coerceIn(0f, 1f))
        }
    }

    private fun slidingMax(src: FloatArray, radius: Int): FloatArray {
        val n = src.size
        val out = FloatArray(n)
        val deque = IntArray(n)
        var head = 0
        var tail = 0
        var r = 0
        for (i in 0 until n) {
            val end = min(n - 1, i + radius)
            while (r <= end) {
                while (tail > head && src[deque[tail - 1]] <= src[r]) tail--
                deque[tail++] = r
                r++
            }
            val start = max(0, i - radius)
            while (head < tail && deque[head] < start) head++
            out[i] = src[deque[head]]
        }
        return out
    }

    private fun nextPow2(v: Int): Int {
        var p = 1
        while (p < v) p = p shl 1
        return p
    }

    private fun computeTempogramColumns(
        env: FloatArray,
        winFrames: Int,
        stepFrames: Int,
        maxLag: Int,
        centre: Boolean = false,
    ): Pair<IntArray, Array<DoubleArray>> {
        val n = env.size
        val w = min(n, winFrames).coerceAtLeast(8)
        val fftLen = nextPow2(w * 2)
        val hann = DoubleArray(w) { 0.5 - 0.5 * cos(2 * PI * it / w) }
        val cosTable = DoubleArray(fftLen / 2) { cos(2 * PI * it / fftLen) }
        val sinTable = DoubleArray(fftLen / 2) { -sin(2 * PI * it / fftLen) }
        val re = DoubleArray(fftLen)
        val im = DoubleArray(fftLen)
        val centres = ArrayList<Int>()
        if (n <= w) {
            centres.add(n / 2)
        } else {
            var c = w / 2
            while (c <= n - w / 2) {
                centres.add(c)
                c += stepFrames
            }
            if (centres.isEmpty() || centres.last() < n - w / 2) centres.add(n - w / 2)
        }
        val lagLen = min(w, maxLag + 1)
        val cols = Array(centres.size) { DoubleArray(lagLen) }
        for (idx in centres.indices) {
            val start = (centres[idx] - w / 2).coerceIn(0, max(0, n - w))
            re.fill(0.0)
            im.fill(0.0)
            var mean = 0.0
            if (centre) {
                for (i in 0 until w) mean += env[start + i]
                mean /= w
            }
            var energy = 0.0
            for (i in 0 until w) {
                val v = (env[start + i] - mean) * hann[i]
                re[i] = v
                energy += v * v
            }
            if (energy <= 1e-9) continue
            fft(re, im, cosTable, sinTable)
            for (k in 0 until fftLen) {
                val p = re[k] * re[k] + im[k] * im[k]
                re[k] = p
                im[k] = 0.0
            }
            ifft(re, im, cosTable, sinTable)
            val r0 = re[0]
            if (r0 <= 1e-9) continue
            val col = cols[idx]
            for (lag in 0 until lagLen) {
                col[lag] = (re[lag] / r0).coerceIn(if (centre) -1.0 else 0.0, 1.0)
            }
        }
        return centres.toIntArray() to cols
    }

    private fun rhythmStrength(env: FloatArray, hopMs: Double): Double {
        val n = env.size
        if (n < 16) return 0.0
        val minLag = max(4, (60_000.0 / MAX_BPM / hopMs).roundToInt())
        val maxLag = min(n / 2, (60_000.0 / MIN_BPM / hopMs).roundToInt())
        if (minLag >= maxLag) return 0.0
        val winFrames = (TEMPOGRAM_WINDOW_MS / hopMs).roundToInt().coerceIn(maxLag * 2 + 8, 1024)
        val stepFrames = (TEMPOGRAM_STEP_MS / hopMs).roundToInt().coerceAtLeast(1)
        val (_, cols) = computeTempogramColumns(env, winFrames, stepFrames, maxLag, centre = true)
        val active = cols.filter { it.isNotEmpty() && it[0] > 0.5 }
        if (active.isEmpty()) return 0.0
        var best = 0.0
        for (lag in minLag..min(maxLag, active[0].size - 1)) {
            var sum = 0.0
            for (c in active) sum += c[lag]
            best = max(best, sum / active.size)
        }
        return best
    }

    private fun strongDrumPeaks(kick: FloatArray, snare: FloatArray): DoubleArray {
        val out = ArrayList<Double>()
        for (env in arrayOf(kick, snare)) {
            val n = env.size
            if (n < 3) continue
            val peaks = ArrayList<Int>()
            for (i in 1 until n - 1) if (env[i] > env[i - 1] && env[i] >= env[i + 1] && env[i] > 0f) peaks.add(i)
            if (peaks.size < 8) continue
            val values = peaks.map { env[it] }.sorted()
            val cut = values[((values.size - 1) * 0.9).roundToInt()]
            for (i in peaks) if (env[i] >= cut) out.add(i.toDouble())
        }
        return out.toDoubleArray()
    }

    private fun drumFit(peaks: DoubleArray, period: Double): Double {
        if (peaks.isEmpty() || period <= 0.0) return 0.0
        val hist = IntArray(64)
        var best = 0
        var p = period * 0.99
        while (p <= period * 1.01) {
            hist.fill(0)
            for (t in peaks) {
                val ph = (t / p) % 1.0
                hist[(ph * 64).toInt().coerceIn(0, 63)]++
            }
            var win = 0
            for (i in 0 until 16) win += hist[i]
            for (i in 0 until 64) {
                if (win > best) best = win
                win += hist[(i + 16) % 64] - hist[i]
            }
            p += period * 0.0002
        }
        return best.toDouble() / peaks.size
    }

    private fun estimateTempo(env: FloatArray, hopMs: Double, drumPeaks: DoubleArray = DoubleArray(0)): TempoEstimate {
        val n = env.size
        if (n < 16) return TempoEstimate(0.0, 0.0)
        val minLag = max(4, (60_000.0 / MAX_BPM / hopMs).roundToInt())
        val maxLag = min(n / 2, (60_000.0 / MIN_BPM / hopMs).roundToInt())
        if (minLag >= maxLag) return TempoEstimate(0.0, 0.0)

        val winFrames = (TEMPOGRAM_WINDOW_MS / hopMs).roundToInt().coerceIn(maxLag * 2 + 8, 1024)
        val stepFrames = (TEMPOGRAM_STEP_MS / hopMs).roundToInt().coerceAtLeast(1)
        val neededLag = min(min(n, winFrames) - 1, maxLag * 4 + 2)
        val (_, cols) = computeTempogramColumns(env, winFrames, stepFrames, neededLag)
        val active = cols.filter { it.isNotEmpty() && it[0] > 0.5 }
        if (active.isEmpty()) return TempoEstimate(0.0, 0.0)

        val lagCount = active[0].size
        val tg = DoubleArray(lagCount)
        val slice = DoubleArray(active.size)
        for (lag in 1 until lagCount) {
            var sum = 0.0
            for (c in active.indices) {
                val v = active[c][lag]
                slice[c] = v
                sum += v
            }
            slice.sort()
            val mean = sum / active.size
            val median = slice[active.size / 2]
            tg[lag] = 0.55 * mean + 0.45 * median
        }

        fun harmonicStrength(lag: Int): Double {
            val h1 = tg[lag]
            val h2 = if (lag * 2 < lagCount) tg[lag * 2] else h1
            val h3 = if (lag * 3 < lagCount) tg[lag * 3] else h2
            val h4 = if (lag * 4 < lagCount) tg[lag * 4] else h2
            return (0.48 * h1 + 0.24 * h2 + 0.08 * h3 + 0.20 * h4).coerceAtLeast(0.0)
        }

        val upperLag = min(maxLag, lagCount - 1)
        var bestScore = Double.NEGATIVE_INFINITY
        var coarse = minLag
        val ln2 = ln(2.0)
        for (lag in minLag..upperLag) {
            val bpm = 60_000.0 / (lag * hopMs)
            val octaves = (ln(bpm / START_BPM) / ln2) / BPM_STD
            val logPrior = -0.5 * octaves * octaves
            val strength = harmonicStrength(lag)
            val score = ln1p(1000.0 * strength) + 0.55 * logPrior
            if (score > bestScore) {
                bestScore = score
                coarse = lag
            }
        }

        if (drumPeaks.size >= DRUM_MIN_VOTES) {
            val faster = coarse * 2.0 / 3.0
            if (faster >= minLag) {
                val there = drumFit(drumPeaks, faster)
                if (there >= DRUM_FIT_MIN && there >= drumFit(drumPeaks, coarse.toDouble()) * DRUM_FIT_GAIN) coarse = faster.roundToInt()
            }
        }
        val half = (coarse / 2.0).roundToInt()
        if (half >= minLag && half < lagCount) {
            val halfBpm = 60_000.0 / (half * hopMs)
            if (halfBpm <= 195.0 && tg[half] >= tg[coarse] * 0.82) {
                coarse = half
            }
        }
        val twoThirds = (coarse * 2.0 / 3.0).roundToInt()
        if (twoThirds >= minLag && twoThirds * 4 < lagCount) {
            val twoThirdsBpm = 60_000.0 / (twoThirds * hopMs)
            if (twoThirdsBpm <= 195.0 && tg[twoThirds] >= tg[coarse] * 0.50 && harmonicStrength(twoThirds) >= harmonicStrength(coarse) * 1.02) {
                coarse = twoThirds
            }
        }
        val confidence = tg[coarse].coerceIn(0.0, 1.0)
        if (confidence < MIN_PERIODICITY) return TempoEstimate(0.0, confidence)

        var refined = coarse.toDouble()
        if (coarse in (minLag + 1) until upperLag) {
            val a = tg[coarse - 1]
            val b = tg[coarse]
            val c = tg[coarse + 1]
            val denom = a - 2.0 * b + c
            if (abs(denom) > 1e-9) {
                refined = coarse + (0.5 * (a - c) / denom).coerceIn(-0.5, 0.5)
            }
        }
        refined = refinePeriodPhase(env, refined, minLag.toDouble(), upperLag.toDouble())
        return TempoEstimate(refined, confidence)
    }

    private fun refinePeriodPhase(env: FloatArray, period: Double, minLag: Double, maxLag: Double): Double {
        val n = env.size
        val sigma = max(1.0, period / 32.0)
        val halfW = ceil(sigma * 3.0).toInt()
        val kernel = DoubleArray(2 * halfW + 1) { k ->
            val d = (k - halfW) / sigma
            exp(-0.5 * d * d)
        }
        val smooth = DoubleArray(n)
        for (i in 0 until n) {
            var acc = 0.0
            val from = max(0, i - halfW)
            val to = min(n - 1, i + halfW)
            for (j in from..to) acc += env[j] * kernel[j - i + halfW]
            smooth[i] = acc
        }
        fun sample(t: Double): Double {
            val i = t.toInt()
            if (i < 0 || i + 1 >= n) return 0.0
            return smooth[i] + (smooth[i + 1] - smooth[i]) * (t - i)
        }
        val pMin = max(minLag, period * 0.975)
        val pMax = min(maxLag, period * 1.025)
        val pStep = max(0.03, period * 0.0015)
        val fStep = max(0.4, period * 0.025)
        var bestP = period
        var bestVal = Double.NEGATIVE_INFINITY
        var p = pMin
        while (p <= pMax) {
            var f = 0.0
            while (f < p) {
                var sum = 0.0
                var count = 0
                var t = f
                while (t < n) {
                    sum += sample(t)
                    count++
                    t += p
                }
                if (count > 0) {
                    val avg = sum / count
                    if (avg > bestVal) {
                        bestVal = avg
                        bestP = p
                    }
                }
                f += fStep
            }
            p += pStep
        }
        return bestP
    }

    private fun localPeriods(env: FloatArray, period: Double, hopMs: Double): DoubleArray {
        val n = env.size
        val shortest = max(4, (period * 0.76).roundToInt())
        val longest = ceil(period * 1.28).toInt()
        val winFrames = (TEMPOGRAM_WINDOW_MS / hopMs).roundToInt().coerceIn(longest * 2 + 8, 1024)
        val stepFrames = (TEMPOGRAM_STEP_MS / hopMs).roundToInt().coerceAtLeast(1)
        val (centres, cols) = computeTempogramColumns(env, winFrames, stepFrames, longest + 1)
        if (centres.isEmpty()) return DoubleArray(n) { period }
        val ln2 = ln(2.0)
        val picks = DoubleArray(centres.size) { idx ->
            val col = cols[idx]
            if (col.isEmpty() || col[0] < 0.5) return@DoubleArray period
            val upper = min(longest, col.size - 1)
            val baseLag = period.roundToInt().coerceIn(shortest, upper)
            val baseVal = col[baseLag]
            var bestScore = Double.NEGATIVE_INFINITY
            var pick = period
            for (lag in shortest..upper) {
                val oct = (ln(lag / period) / ln2) / 0.22
                val score = col[lag] * exp(-0.5 * oct * oct)
                if (score > bestScore) {
                    bestScore = score
                    pick = lag.toDouble()
                }
            }
            if (abs(pick - period) <= max(1.5, period * 0.03) || col[pick.roundToInt()] <= baseVal * 1.08) period else pick
        }
        val smooth = DoubleArray(picks.size) { i ->
            val from = max(0, i - 2)
            val to = min(picks.size, i + 3)
            val s = picks.copyOfRange(from, to)
            s.sort()
            s[s.size / 2]
        }
        return DoubleArray(n) { t ->
            if (centres.size == 1 || t <= centres[0]) smooth[0]
            else if (t >= centres.last()) smooth.last()
            else {
                var lo = 0
                var hi = centres.lastIndex
                while (lo + 1 < hi) {
                    val mid = (lo + hi) ushr 1
                    if (centres[mid] <= t) lo = mid else hi = mid
                }
                val span = (centres[hi] - centres[lo]).coerceAtLeast(1)
                val frac = (t - centres[lo]).toDouble() / span
                smooth[lo] + (smooth[hi] - smooth[lo]) * frac
            }
        }
    }

    private fun normalizeOnsets(env: FloatArray): DoubleArray {
        val n = env.size
        var sum = 0.0
        for (v in env) sum += v
        val mean = sum / n
        var varSum = 0.0
        for (v in env) {
            val d = v - mean
            varSum += d * d
        }
        val std = sqrt(varSum / max(1, n - 1)).coerceAtLeast(1e-8)
        return DoubleArray(n) { env[it] / std }
    }

    private fun beatLocalScore(normEnv: DoubleArray, periods: DoubleArray): DoubleArray {
        val n = normEnv.size
        val out = DoubleArray(n)
        var lastP = -1.0
        var halfW = 0
        var kernel = DoubleArray(0)
        for (i in 0 until n) {
            val p = periods[i].coerceAtLeast(4.0)
            if (abs(p - lastP) > 0.25) {
                lastP = p
                halfW = ceil(p / 5.0).toInt().coerceAtLeast(2)
                val invSigma = 32.0 / p
                kernel = DoubleArray(2 * halfW + 1) { k ->
                    val d = (k - halfW) * invSigma
                    exp(-0.5 * d * d)
                }
            }
            var acc = 0.0
            val from = max(0, i - halfW)
            val to = min(n - 1, i + halfW)
            for (j in from..to) {
                acc += normEnv[j] * kernel[j - i + halfW]
            }
            out[i] = acc
        }
        return out
    }

    private fun trackBeatsDp(localScore: DoubleArray, periods: DoubleArray, tightness: Double): IntArray {
        val n = localScore.size
        if (n == 0) return IntArray(0)
        var maxScore = 0.0
        for (v in localScore) if (v > maxScore) maxScore = v
        val scoreThresh = 0.01 * maxScore
        val cumScore = DoubleArray(n)
        val backlink = IntArray(n) { -1 }
        var firstBeat = true
        cumScore[0] = localScore[0]
        for (i in 0 until n) {
            val fpb = periods[i].coerceAtLeast(4.0)
            val lnFpb = ln(fpb)
            val startLoc = i - (fpb * 0.5).roundToInt()
            val endLoc = max(0, i - (fpb * 2.0).roundToInt())
            var bestScore = Double.NEGATIVE_INFINITY
            var beatLocation = -1
            var loc = startLoc
            while (loc >= endLoc) {
                if (loc >= 0) {
                    val diff = ln((i - loc).toDouble()) - lnFpb
                    val candidate = cumScore[loc] - tightness * diff * diff
                    if (candidate > bestScore) {
                        bestScore = candidate
                        beatLocation = loc
                    }
                }
                loc--
            }
            if (beatLocation >= 0 && bestScore > 0.0) {
                cumScore[i] = localScore[i] + bestScore
                if (firstBeat && localScore[i] < scoreThresh) {
                    backlink[i] = -1
                } else {
                    backlink[i] = beatLocation
                    firstBeat = false
                }
            } else {
                cumScore[i] = localScore[i]
                backlink[i] = -1
                if (localScore[i] >= scoreThresh) firstBeat = false
            }
        }
        val tail = selectLastBeat(cumScore)
        val path = ArrayList<Int>()
        var at = tail
        while (at >= 0) {
            path.add(at)
            at = backlink[at]
        }
        path.reverse()
        return path.toIntArray()
    }

    private fun selectLastBeat(cumScore: DoubleArray): Int {
        val n = cumScore.size
        if (n <= 1) return 0
        var bestVal = Double.NEGATIVE_INFINITY
        var bestIdx = n - 1
        for (i in 0 until n) {
            if (cumScore[i] >= bestVal) {
                bestVal = cumScore[i]
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun trimBeats(
        localScore: DoubleArray,
        beats: IntArray,
        env: FloatArray,
        rms: FloatArray,
        peakRms: Float,
        hopMs: Double,
    ): List<Int> {
        if (beats.isEmpty()) return emptyList()
        val scores = DoubleArray(beats.size) { localScore[beats[it]] }
        val smoothBoe = DoubleArray(scores.size)
        val hann5 = doubleArrayOf(0.0, 0.5, 1.0, 0.5, 0.0)
        for (i in scores.indices) {
            var acc = 0.0
            for (k in -2..2) {
                val j = i + k
                if (j in scores.indices) acc += scores[j] * hann5[k + 2]
            }
            smoothBoe[i] = acc
        }
        var sqSum = 0.0
        for (v in smoothBoe) sqSum += v * v
        val rmsThresh = 0.5 * sqrt(sqSum / scores.size)
        val edgeFloor = min(rmsThresh, (localScore.maxOrNull() ?: 0.0) * 0.15)
        var start = 0
        while (start < beats.size && localScore[beats[start]] <= edgeFloor) start++
        var end = beats.lastIndex
        while (end >= start && localScore[beats[end]] <= edgeFloor) end--
        val out = ArrayList<Int>(max(0, end - start + 1))
        for (i in start..end) out.add(beats[i])
        val n = env.size
        val tailRadius = (70.0 / hopMs).roundToInt().coerceAtLeast(2)
        if (out.isNotEmpty() && beats.last() > out.last()) {
            val lastCandidate = beats.last()
            val tailPeak = localEnvPeak(env, lastCandidate, tailRadius)
            val envPeak = env.maxOrNull() ?: 0f
            if (tailPeak >= envPeak * 0.25f && isAudibleAround(rms, lastCandidate, tailRadius, peakRms * 0.02f)) {
                for (i in (end + 1) until beats.size) {
                    if (isAudibleAround(rms, beats[i], tailRadius, peakRms * 0.02f)) out.add(beats[i])
                }
            }
        }
        if (out.isEmpty() && n > 0) return beats.toList()
        return out
    }

    private class SuperFluxFilter(window: Int, rate: Int, bandsPerOctave: Int, minHz: Double, maxHz: Double) {
        val start: IntArray
        val end: IntArray
        val weights: Array<DoubleArray>
        val bandCount: Int
        val bassEnd: Int
        val midEnd: Int
        val bassCount: Int
        val midCount: Int
        val highCount: Int
        val kickFrom: Int
        val kickTo: Int
        val snareFrom: Int
        val snareTo: Int

        init {
            val bins = window / 2
            val binHz = rate.toDouble() / window
            val factor = 2.0.pow(1.0 / bandsPerOctave)
            val freqs = ArrayList<Double>()
            var f = 440.0
            freqs.add(f)
            while (f <= maxHz) {
                f *= factor
                freqs.add(f)
            }
            f = 440.0
            while (f >= minHz) {
                f /= factor
                freqs.add(f)
            }
            freqs.sort()
            val uniqueBins = freqs.map { (it / binHz).roundToInt() }
                .filter { it in 1 until bins }
                .distinct()
                .sorted()
            val count = max(3, uniqueBins.size - 2)
            bandCount = count
            start = IntArray(count)
            end = IntArray(count)
            weights = Array(count) { DoubleArray(0) }
            var bEnd = 0
            var mEnd = 0
            var kFrom = -1
            var kTo = -1
            var sFrom = -1
            var sTo = -1
            for (b in 0 until count) {
                val s = if (b < uniqueBins.size - 2) uniqueBins[b] else max(1, bins - 3)
                val m = if (b < uniqueBins.size - 2) uniqueBins[b + 1] else max(2, bins - 2)
                val e = if (b < uniqueBins.size - 2) uniqueBins[b + 2] else max(3, bins - 1)
                start[b] = s
                end[b] = e
                val centerHz = m * binHz
                if (centerHz <= BASS_MAX_HZ) bEnd = b + 1
                if (centerHz <= MID_MAX_HZ) mEnd = b + 1
                if (centerHz in KICK_MIN_HZ..KICK_MAX_HZ) {
                    if (kFrom < 0) kFrom = b
                    kTo = b + 1
                }
                if (centerHz in SNARE_MIN_HZ..SNARE_MAX_HZ) {
                    if (sFrom < 0) sFrom = b
                    sTo = b + 1
                }
                val len = (e - s + 1).coerceAtLeast(1)
                val w = DoubleArray(len)
                var wSum = 0.0
                for (k in s..e) {
                    val weight = when {
                        k == m -> 1.0
                        k < m -> (k - s).toDouble() / max(1, m - s)
                        else -> (e - k).toDouble() / max(1, e - m)
                    }
                    w[k - s] = weight
                    wSum += weight
                }
                if (wSum <= 1e-9) {
                    w[0] = 1.0
                    wSum = 1.0
                }
                for (j in w.indices) w[j] /= wSum
                weights[b] = w
            }
            bassEnd = bEnd.coerceIn(1, count - 2)
            midEnd = mEnd.coerceIn(bassEnd + 1, count - 1)
            bassCount = max(1, bassEnd)
            midCount = max(1, midEnd - bassEnd)
            highCount = max(1, count - midEnd)
            kickFrom = max(0, kFrom)
            kickTo = max(kickFrom, kTo)
            snareFrom = max(0, sFrom)
            snareTo = max(snareFrom, sTo)
        }
    }

    internal fun fft(re: DoubleArray, im: DoubleArray, cosines: DoubleArray, sines: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) {
                val r = re[i]; re[i] = re[j]; re[j] = r
                val m = im[i]; im[i] = im[j]; im[j] = m
            }
        }
        var size = 2
        while (size <= n) {
            val step = n / size
            for (start in 0 until n step size) {
                for (k in 0 until size / 2) {
                    val c = cosines[k * step]
                    val s = sines[k * step]
                    val a = start + k
                    val b = a + size / 2
                    val tr = re[b] * c - im[b] * s
                    val ti = re[b] * s + im[b] * c
                    re[b] = re[a] - tr; im[b] = im[a] - ti
                    re[a] += tr; im[a] += ti
                }
            }
            size = size shl 1
        }
    }

    private fun ifft(re: DoubleArray, im: DoubleArray, cosines: DoubleArray, sines: DoubleArray) {
        val n = re.size
        for (i in 0 until n) im[i] = -im[i]
        fft(re, im, cosines, sines)
        val inv = 1.0 / n
        for (i in 0 until n) {
            re[i] *= inv
            im[i] = -im[i] * inv
        }
    }
}
