package app.absentmotion.engine

import android.content.Context
import android.net.Uri
import app.absentmotion.ai.AiSmooth
import app.absentmotion.export.FrameInterpolation
import app.absentmotion.export.Smoothing
import app.absentmotion.media.VideoSources
import app.absentmotion.media.smoothFrame
import app.absentmotion.media.ptsAt
import app.absentmotion.model.FramePair
import app.absentmotion.model.Scene
import app.absentmotion.model.videoTiming
import app.absentmotion.model.videoTimeUs
import app.absentmotion.model.exportFrameMs
import app.absentmotion.model.moshPlan
import app.absentmotion.model.layerTracks
import app.absentmotion.media.MediaEngine
import app.absentmotion.pc.engine.VideoSource
import java.io.Closeable

internal class DeskInterpolation(private val context: Context, private val smoothing: Smoothing, private val fps: Int, private var net: AiSmooth?) : Closeable {
    private class CachedFrame(val pts: Long, val width: Int, val height: Int, val rgba: ByteArray, var argb: IntArray? = null)
    private val readers = HashMap<String, VideoSource>()
    private val stamps = HashMap<String, LongArray>()
    private val variableRates = HashMap<String, Boolean>()
    private val frameCache = HashMap<String, MutableList<CachedFrame>>()
    private val pairs = HashMap<Pair<String, Long>, FramePair>()

    private fun params(uri: String, layer: Long, a: Long, b: Long): FloatArray {
        val pair = FramePair(a, b, 0f)
        val same = pairs.put(uri to layer, pair) == pair
        return smoothing.flowParams(floatArrayOf(4f, 5f, 6f, 1f, 0.15f, 4f)).copyOf(8).also { it[7] = if (same) 1f else 0f }
    }

    suspend fun apply(scene: Scene, timeMs: Int, engine: NativeEngine) {
        if (fps <= 0) return
        val used = HashSet<String>()
        for (track in scene.layerTracks()) {
            val layer = track.layer
            val childScene = track.scene
            val position = track.timeAt(exportFrameMs(timeMs, fps), true) ?: continue
            val fill = layer.mediaFill?.takeIf { it.video } ?: continue
            if (layer.moshPlan(position.ms, childScene) != null) continue
            val file = Uri.parse(fill.uri).toFile()?.takeIf { it.isFile } ?: continue
            val times = stamps.getOrPut(fill.uri) { VideoSources.timestamps(context, fill.uri) }
            if (times.size < 2) continue
            val timing = layer.videoTiming
            val mapped = position.ms
            val shown = track.timeAt(timeMs.toDouble(), true)?.ms?.toInt()
            val frame = layer.smoothFrame(mapped, childScene, times, fps, position.rate, smoothing) {
                shown?.let { times.ptsAt(layer.videoTimeUs(it, childScene, timing)) }
            } ?: continue
            used += fill.uri
            val reader = readers.getOrPut(fill.uri) { MediaEngine.current.videoSource(file, 8192, 16_000_000) }
            val variable = variableRates.getOrPut(fill.uri) { times.variableRate() }
            fun read(stamp: Long) = if (variable) reader.frameExact(stamp) else reader.frame((stamp + 999) / 1000)
            val cache = frameCache.getOrPut(fill.uri) { ArrayList(2) }
            fun cached(stamp: Long): CachedFrame? {
                cache.firstOrNull { it.pts == stamp }?.let { return it }
                val decoded = read(stamp) ?: (if (variable) reader.frame((stamp + 999) / 1000) else null) ?: return null
                val entry = CachedFrame(stamp, decoded.width, decoded.height, decoded.rgba.copyOf())
                if (cache.size >= 2) cache.removeAt(0)
                cache.add(entry)
                return entry
            }
            fun argbOf(entry: CachedFrame): IntArray = entry.argb ?: IntArray(entry.width * entry.height) { i ->
                val bytes = entry.rgba
                ((bytes[4 * i + 3].toInt() and 255) shl 24) or ((bytes[4 * i].toInt() and 255) shl 16) or
                    ((bytes[4 * i + 1].toInt() and 255) shl 8) or (bytes[4 * i + 2].toInt() and 255)
            }.also { entry.argb = it }
            val a = frame.pair.a
            val b = frame.pair.b
            if (a == b) {
                val one = cached(a) ?: continue
                check(engine.setLayerFrame(fill.uri, layer.id, one.width, one.height, one.rgba))
                continue
            }
            if (b > fill.outTime.toLong() * 1000L - 500 || b < a) continue
            val interpolate = frame.interpolating
            val t = frame.pair.t
            val first = cached(a) ?: continue
            val width = first.width
            val height = first.height
            val before = first.rgba
            val second = cached(b) ?: continue
            if (second.width != width || second.height != height) continue
            val after = second.rgba
            val blur = frame.blur
            if (interpolate && smoothing.method == FrameInterpolation.Ai && net != null && t > 0.001f && t < 0.999f) {
                val result = try { net?.between(argbOf(first), argbOf(second), width, height, t) }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (_: Exception) { net?.close(); net = null; null }
                    catch (_: OutOfMemoryError) { net?.close(); net = null; null }
                if (result != null) {
                    val rgba = ByteArray(width * height * 4)
                    for (i in result.indices) {
                        rgba[4*i] = (result[i] shr 16).toByte(); rgba[4*i+1] = (result[i] shr 8).toByte()
                        rgba[4*i+2] = result[i].toByte(); rgba[4*i+3] = (result[i] ushr 24).toByte()
                    }
                    check(engine.interpolate(fill.uri, layer.id, width, height, before, after, null, null, rgba, t, 3, blur, params(fill.uri, layer.id, a, b)))
                    continue
                }
            }
            fun extra(stamp: Long): ByteArray? = read(stamp)?.takeIf { it.width == width && it.height == height }?.rgba?.copyOf()
            val previous = if (frame.soft) extra(frame.before) else null
            val following = if (frame.soft) extra(frame.after) else null
            val mode = if (!interpolate) 0 else when (smoothing.method) { FrameInterpolation.Blend -> 1; else -> 2 }
            check(engine.interpolate(fill.uri, layer.id, width, height, before, after, previous, following, null, t, mode, blur, params(fill.uri, layer.id, a, b)))
        }
        if (!app.absentmotion.platform.PlatformFeatures.desktop) (readers.keys - used).forEach { uri -> readers.remove(uri)?.close(); frameCache.remove(uri) }
    }

    override fun close() { frameCache.clear(); readers.values.forEach { it.close() }; net?.close() }

    companion object {
        suspend fun open(context: Context, smoothing: Smoothing, fps: Int): DeskInterpolation {
            val net = if (smoothing.method == FrameInterpolation.Ai) try { AiSmooth.open(context, smoothing.level) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { null }
                catch (_: OutOfMemoryError) { null } else null
            return DeskInterpolation(context, smoothing, fps, net)
        }
    }
}
