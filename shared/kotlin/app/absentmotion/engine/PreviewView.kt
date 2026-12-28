package app.absentmotion.engine

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.tan

data class RenderedView(val serial: Long, val timeMs: Int)

data class SnapGuide(val vertical: Boolean, val at: Float, val wide: Boolean)

data class SpaceView(
    val yaw: Float = 32f, val pitch: Float = 22f, val distance: Float = 2.1f,
    val panX: Float = 0f, val panY: Float = 0f, val panZ: Float = 0f,
) {
    fun orbit(dx: Float, dy: Float) = copy(yaw = (yaw - dx * 0.35f) % 360f, pitch = (pitch + dy * 0.35f).coerceIn(-85f, 85f))

    fun zoom(factor: Float) = if (factor > 0f) copy(distance = (distance / factor).coerceIn(0.15f, 12f)) else this

    fun pan(dx: Float, dy: Float, scale: Float): SpaceView {
        val step = distance / scale.coerceAtLeast(1e-3f)
        val turn = Math.toRadians(yaw.toDouble())
        val lift = Math.toRadians(pitch.toDouble())
        val across = dx * step
        val up = dy * step
        return copy(
            panX = panX - (across * cos(turn) + up * sin(turn) * sin(lift)).toFloat(),
            panY = panY - (up * cos(lift)).toFloat(),
            panZ = panZ - (across * sin(turn) - up * cos(turn) * sin(lift)).toFloat(),
        )
    }
}

class SpaceEye(view: SpaceView, private val width: Int, private val height: Int) {
    private val turn = Math.toRadians(view.yaw.toDouble())
    private val lift = Math.toRadians(view.pitch.toDouble().coerceIn(-85.0, 85.0))
    private val right = doubleArrayOf(cos(turn), 0.0, sin(turn))
    private val down = doubleArrayOf(sin(turn) * sin(lift), cos(lift), -cos(turn) * sin(lift))
    private val ahead = doubleArrayOf(-sin(turn) * cos(lift), sin(lift), cos(turn) * cos(lift))
    private val focal = max(width, height) / (2 * tan(Math.toRadians(30.0)))
    private val eye = doubleArrayOf(width / 2.0 + view.panX, height / 2.0 + view.panY, view.panZ.toDouble())
        .let { middle -> DoubleArray(3) { middle[it] - view.distance.coerceIn(0.15f, 12f) * focal * ahead[it] } }

    val facing: Int = (0..2).maxBy { abs(ahead[it]) }
    val straight: Boolean = abs(ahead[facing]) > 0.98

    private fun dot(a: DoubleArray, b: DoubleArray) = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

    private fun from(at: FloatArray) = DoubleArray(3) { at[it] - eye[it] }

    fun scaleAt(at: FloatArray): Float = (focal / max(dot(ahead, from(at)), 1.0)).toFloat()

    fun seen(at: FloatArray): FloatArray? {
        val to = from(at)
        val k = focal / dot(ahead, to).also { if (it < 1.0) return null }
        return floatArrayOf((width / 2.0 + dot(right, to) * k).toFloat(), (height / 2.0 + dot(down, to) * k).toFloat())
    }

    fun line(a: FloatArray, b: FloatArray): FloatArray? {
        val near = dot(ahead, from(a))
        val far = dot(ahead, from(b))
        if (near < 1.0 && far < 1.0) return null
        fun cut(p: FloatArray, q: FloatArray, dp: Double, dq: Double) =
            if (dp >= 1.0) p else ((1.01 - dp) / (dq - dp)).toFloat().let { u -> FloatArray(3) { p[it] + (q[it] - p[it]) * u } }
        return (seen(cut(a, b, near, far)) ?: return null) + (seen(cut(b, a, far, near)) ?: return null)
    }

    private fun ray(x: Float, y: Float) = DoubleArray(3) { ahead[it] + (right[it] * (x - width / 2.0) + down[it] * (y - height / 2.0)) / focal }

    fun along(at: FloatArray, axis: FloatArray, x: Float, y: Float): Float? {
        val way = DoubleArray(3) { axis[it].toDouble() }
        val ray = ray(x, y)
        val to = from(at)
        val b = dot(way, ray)
        val c = dot(ray, ray)
        val open = c - b * b
        if (open < c * 0.01) return null
        return ((b * dot(ray, to) - c * dot(way, to)) / open).toFloat().takeIf { it.isFinite() }
    }

    fun turned(at: FloatArray, axis: FloatArray, radius: Float, fromX: Float, fromY: Float, toX: Float, toY: Float): Float? {
        val way = DoubleArray(3) { axis[it].toDouble() }
        val to = from(at)
        val side = dot(way, to) / kotlin.math.sqrt(dot(to, to)).coerceAtLeast(1e-6)
        if (abs(side) < 0.2) {
            val near = DoubleArray(3) { -to[it] }
            val go = doubleArrayOf(way[1] * near[2] - way[2] * near[1], way[2] * near[0] - way[0] * near[2], way[0] * near[1] - way[1] * near[0])
            val gx = dot(right, go)
            val gy = dot(down, go)
            val length = kotlin.math.hypot(gx, gy)
            if (length < 1e-6) return null
            return Math.toDegrees(((toX - fromX) * gx + (toY - fromY) * gy) / length / (radius * scaleAt(at)).coerceAtLeast(1f)).toFloat()
        }
        fun hit(x: Float, y: Float): DoubleArray? {
            val ray = ray(x, y)
            val far = dot(way, to) / dot(way, ray)
            return if (far > 0 && far.isFinite()) DoubleArray(3) { ray[it] * far - to[it] } else null
        }
        val a = hit(fromX, fromY) ?: return null
        val b = hit(toX, toY) ?: return null
        val cross = doubleArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])
        return Math.toDegrees(kotlin.math.atan2(dot(cross, way), dot(a, b))).toFloat()
    }

    fun step(at: FloatArray, fromX: Float, fromY: Float, toX: Float, toY: Float): FloatArray? {
        val plane = if (straight) DoubleArray(3) { if (it == facing) (if (ahead[it] < 0) -1.0 else 1.0) else 0.0 } else ahead
        val deep = dot(plane, from(at))
        fun hit(x: Float, y: Float): DoubleArray? {
            val ray = DoubleArray(3) { ahead[it] + (right[it] * (x - width / 2.0) + down[it] * (y - height / 2.0)) / focal }
            val along = deep / dot(plane, ray)
            return if (along > 0) DoubleArray(3) { ray[it] * along } else null
        }
        val a = hit(fromX, fromY) ?: return null
        val b = hit(toX, toY) ?: return null
        return FloatArray(3) { (b[it] - a[it]).toFloat() }
    }
}

data class PreviewView(
    val timeMs: Int, val scale: Float, val dx: Float, val dy: Float, val selectedId: Long = 0, val handles: Int = 8,
    val pixels: Boolean = false, val divisor: Int = 1, val gridSpacing: Float = 0f, val solo: Int = 0,
    val soloIds: List<Long> = emptyList(), val camera: Boolean = true, val guides: List<SnapGuide> = emptyList(),
    val refPx: Float = 0f, val accurateBlur: Boolean = false, val surfaceWidth: Int = 0,
    val space: SpaceView? = null, val moving: Boolean = false,
)

internal fun previewScaleFix(surfaceWidth: Int, divisor: Int, targetWidth: Int): Float {
    if (surfaceWidth <= 0 || targetWidth <= 0) return 1f
    val expected = (surfaceWidth / divisor.coerceAtLeast(1)).coerceAtLeast(1)
    return if (kotlin.math.abs(targetWidth - expected) > 1) targetWidth.toFloat() / expected else 1f
}

