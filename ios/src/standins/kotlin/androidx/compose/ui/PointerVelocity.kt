package androidx.compose.ui.input.pointer.util

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.unit.Velocity

class VelocityTracker {
    private val points = ArrayList<Pair<Long, Offset>>()

    fun addPosition(timeMillis: Long, position: Offset) {
        if (points.isNotEmpty() && timeMillis - points.last().first > 40) points.clear()
        points += timeMillis to position
        if (points.size > 20) points.removeAt(0)
    }

    fun resetTracking() = points.clear()

    fun calculateVelocity(): Velocity {
        val end = points.lastOrNull()?.first ?: return Velocity.Zero
        val near = points.filter { end - it.first <= 100 }
        if (near.size < 3) return Velocity.Zero
        fun slope(value: (Offset) -> Float): Float {
            var s0 = 0.0; var s1 = 0.0; var s2 = 0.0; var s3 = 0.0; var s4 = 0.0
            var y0 = 0.0; var y1 = 0.0; var y2 = 0.0
            for ((at, p) in near) {
                val t = (at - end) / 1000.0
                val y = value(p).toDouble()
                s0 += 1; s1 += t; s2 += t * t; s3 += t * t * t; s4 += t * t * t * t
                y0 += y; y1 += t * y; y2 += t * t * y
            }
            val det = s0 * (s2 * s4 - s3 * s3) - s1 * (s1 * s4 - s3 * s2) + s2 * (s1 * s3 - s2 * s2)
            if (kotlin.math.abs(det) < 1e-18) return 0f
            return ((s0 * (y1 * s4 - s3 * y2) - y0 * (s1 * s4 - s3 * s2) + s2 * (s1 * y2 - y1 * s2)) / det).toFloat()
        }
        return Velocity(slope { it.x }, slope { it.y })
    }
}

fun VelocityTracker.addPointerInputChange(event: PointerInputChange) {
    if (event.pressed && !event.previousPressed) resetTracking()
    if (event.pressed || event.previousPressed && event.position != event.previousPosition) addPosition(event.uptimeMillis, event.position)
}
