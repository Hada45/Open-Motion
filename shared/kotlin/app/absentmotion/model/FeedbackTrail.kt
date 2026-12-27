package app.absentmotion.model

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign

fun Layer.feedbackTrail(timeMs: Double, scene: Scene, inOrder: Boolean = false): List<Int>? {
    if (mediaFill?.video != true || endTime <= startTime) return null
    val t = ((steppedMs(timeMs) - startTime) / (endTime - startTime)).toFloat()
    val effect = effects.firstOrNull { it["id"] == "absent.videofeedback" && it["hidden"] != "true" }?.takeIf { it.feedbackNumber("trails", t, 0f) >= 0.5f }
        ?: return timeSliceTrail(timeMs, t, scene, inOrder)
    fun value(name: String, fallback: Float) = effect.feedbackNumber(name, t, fallback)
    val copies = value("copies", 24f).roundToInt().coerceIn(1, 64)
    val fade = value("fade", 0.9f).coerceIn(0f, 1f)
    val delay = value("delay", 0f).coerceIn(0f, 1f)
    val frame = scene.frameAt(floor(timeMs).toInt())
    val times = ArrayList<Int>()
    var alpha = 1f
    for (i in 1..copies) {
        alpha *= fade
        if (alpha < 1f / 255) break
        val at = if (delay > 0f) (timeMs - 1000.0 * delay * i).roundToInt() else scene.frameStart(frame - i)
        times += at.coerceAtLeast(startTime)
    }
    return times.takeIf { it.isNotEmpty() }
}

private fun Layer.timeSliceTrail(timeMs: Double, t: Float, scene: Scene, inOrder: Boolean): List<Int>? {
    val effect = effects.firstOrNull { it["id"] == "absent.timeslice" && it["hidden"] != "true" } ?: return null
    val slices = effect.feedbackNumber("slices", t, 12f).roundToInt().coerceIn(1, 64)
    val frames = effect.feedbackNumber("frames", t, -2f).coerceIn(-30f, 30f)
    val offset = effect.feedbackNumber("offset", t, 0f).coerceIn(-300f, 300f)
    if (slices < 2 || frames == 0f && offset == 0f) return null
    fun at(away: Float) = (timeMs + 1000.0 * away / scene.fps).roundToInt().coerceIn(startTime, endTime)
    val every = (abs(frames) * (slices - 1)).roundToInt()
    if (offset != 0f) return (0 until slices).map { at(offset + it * frames) }
    if (inOrder && every in slices..64) return (1..every).map { at(it * sign(frames)) }
    return (1 until slices).map { at(it * frames) }
}

fun Layer.feedbackStep(timeMs: Double, scene: Scene): Float {
    val t = ((steppedMs(timeMs) - startTime) / (endTime - startTime).coerceAtLeast(1)).toFloat()
    val sliced = effects.any { it["id"] == "absent.timeslice" && it["hidden"] != "true" }
    val effect = effects.firstOrNull { it["id"] == "absent.videofeedback" && it["hidden"] != "true" }?.takeIf { !sliced || it.feedbackNumber("trails", t, 0f) >= 0.5f } ?: return 1f
    fun value(name: String, fallback: Float) = effect.feedbackNumber(name, t, fallback)
    val own = if (value("useLayerTransform", 1f) >= 0.5f) at(timeMs.toInt(), scene.fps).scale.maxOf { abs(it) } else 1f
    return value("zoom", 0.85f).coerceIn(0.1f, 1.5f) * own
}

private fun XmlNode.feedbackNumber(name: String, t: Float, fallback: Float): Float =
    when (val v = effectProperty(name)?.valueAt(t)) { "true" -> 1f; "false" -> 0f; else -> v?.finiteFloat() } ?: fallback

fun trailBudgetMb(totalMb: Long, lowRam: Boolean, memoryClassMb: Int, compatible: Boolean): Int =
    if (lowRam || compatible || memoryClassMb < 256 || totalMb < 7000) 24 else if (totalMb < 11000) 48 else 64
