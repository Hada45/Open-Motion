package androidx.compose.animation.core

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

fun interface Easing { fun transform(fraction: Float): Float }

val LinearEasing = Easing { it }
val FastOutSlowInEasing: Easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
val LinearOutSlowInEasing: Easing = CubicBezierEasing(0f, 0f, 0.2f, 1f)

class CubicBezierEasing(private val a: Float, private val b: Float, private val c: Float, private val d: Float) : Easing {
    private fun at(p1: Float, p2: Float, t: Float): Float { val s = 1 - t; return 3 * s * s * t * p1 + 3 * s * t * t * p2 + t * t * t }
    override fun transform(fraction: Float): Float {
        if (fraction <= 0f || fraction >= 1f) return fraction.coerceIn(0f, 1f)
        var low = 0f
        var high = 1f
        repeat(24) { val mid = (low + high) / 2; if (at(a, c, mid) < fraction) low = mid else high = mid }
        return at(b, d, (low + high) / 2)
    }
}

class TweenSpec<T>(val durationMillis: Int, val delay: Int, val easing: Easing)
fun <T> tween(durationMillis: Int = 300, delayMillis: Int = 0, easing: Easing = FastOutSlowInEasing) = TweenSpec<T>(durationMillis, delayMillis, easing)

suspend fun animate(initialValue: Float, targetValue: Float, initialVelocity: Float = 0f, animationSpec: TweenSpec<Float> = tween(), block: (value: Float, velocity: Float) -> Unit) {
    val began = withFrameNanos { it }
    while (true) {
        val ms = (withFrameNanos { it } - began) / 1e6f - animationSpec.delay
        val part = if (animationSpec.durationMillis <= 0) 1f else (ms / animationSpec.durationMillis).coerceIn(0f, 1f)
        block(initialValue + (targetValue - initialValue) * animationSpec.easing.transform(part), 0f)
        if (part >= 1f) return
    }
}

class Animatable(initialValue: Float) {
    var value by mutableFloatStateOf(initialValue)
        private set
    fun snapTo(targetValue: Float) { value = targetValue }
    suspend fun animateTo(targetValue: Float, animationSpec: TweenSpec<Float> = tween(), block: (Animatable.() -> Unit)? = null) =
        animate(value, targetValue, animationSpec = animationSpec) { v, _ -> value = v; block?.invoke(this) }
}

class DecayAnimationSpec(density: Float) {
    private val coefficient = 0.015f * 9.80665f * 39.37f * density * 160f * 0.84f
    private val rate = (ln(0.78) / ln(0.9)).toFloat()

    fun durationMs(velocity: Float): Float = if (abs(velocity) < 1f) 0f else 1000f * exp(deceleration(velocity) / (rate - 1.0)).toFloat()
    fun distance(velocity: Float): Float = if (abs(velocity) < 1f) 0f else coefficient * exp(rate / (rate - 1.0) * deceleration(velocity)).toFloat() * if (velocity < 0) -1 else 1
    private fun deceleration(velocity: Float) = ln(0.35 * abs(velocity) / coefficient)

    fun part(time: Float): Float {
        val index = (100 * time).toInt()
        if (index >= 100) return 1f
        val low = index / 100f
        return Spline[index] + (time - low) * 100 * (Spline[index + 1] - Spline[index])
    }

    fun slope(time: Float): Float = (100 * time).toInt().let { if (it >= 100) 0f else (Spline[it + 1] - Spline[it]) * 100 }

    private companion object {
        val Spline = FloatArray(101).also { out ->
            var low = 0f
            for (i in 0 until 100) {
                val alpha = i / 100f
                var high = 1f
                var x: Float
                var coef: Float
                while (true) {
                    x = low + (high - low) / 2f
                    coef = 3f * x * (1f - x)
                    val tx = coef * ((1f - x) * 0.175f + x * 0.35f) + x * x * x
                    if (abs(tx - alpha) < 1e-5f || high - low < 1e-7f) break
                    if (tx > alpha) high = x else low = x
                }
                out[i] = coef * ((1f - x) * 0.5f + x) + x * x * x
            }
            out[100] = 1f
        }
    }
}

class DecayScope(val value: Float, val velocity: Float) {
    var stopped = false
        private set
    fun cancelAnimation() { stopped = true }
}

class AnimationState(val initialValue: Float, val initialVelocity: Float = 0f)

suspend fun AnimationState.animateDecay(animationSpec: DecayAnimationSpec, block: DecayScope.() -> Unit) {
    val ms = animationSpec.durationMs(initialVelocity)
    if (ms <= 0f) return
    val far = animationSpec.distance(initialVelocity)
    val began = withFrameNanos { it }
    while (true) {
        val t = ((withFrameNanos { it } - began) / 1e6f / ms).coerceIn(0f, 1f)
        val step = DecayScope(initialValue + far * animationSpec.part(t), animationSpec.slope(t) * far / ms * 1000f)
        step.block()
        if (t >= 1f || step.stopped) return
    }
}
