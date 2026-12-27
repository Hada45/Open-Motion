package app.absentmotion.media

import android.content.Context
import app.absentmotion.model.Pt
import java.io.Closeable

internal class TrackResult(val points: List<Pt>, val lost: Boolean)

internal interface PointTracker : Closeable {
    fun track(luma: LumaFrame): TrackResult
}

internal class MotionTracker(start: List<Pt>, model: ByteArray = ByteArray(0)) : PointTracker {
    private val count = start.size
    private var handle = create(DoubleArray(count * 2) { (if (it % 2 == 0) start[it / 2].x else start[it / 2].y).toDouble() }, model)
    private val out = DoubleArray(count * 3)

    @Synchronized override fun track(luma: LumaFrame): TrackResult {
        check(handle != 0L) { "The tracker is closed" }
        val found = nativeTrack(handle, luma.pixels, luma.width, luma.height, out)
        return TrackResult(List(count) { Pt(out[3 * it].toFloat(), out[3 * it + 1].toFloat()) }, !found)
    }

    @Synchronized override fun close() {
        if (handle != 0L) nativeRelease(handle)
        handle = 0L
    }

    companion object {
        const val PATCH_RADIUS = 16
        const val SEARCH_RADIUS = 64
        const val MODEL = "tracking/point_tracker.net"

        init { runCatching { System.loadLibrary("amengine") } }

        fun model(context: Context): ByteArray = runCatching { context.assets.open(MODEL).use { it.readBytes() } }.getOrDefault(ByteArray(0))

        private fun create(points: DoubleArray, model: ByteArray): Long {
            if (model.isNotEmpty()) runCatching { return nativeCreate(points, PATCH_RADIUS, SEARCH_RADIUS, model) }
            return nativeCreate(points, PATCH_RADIUS, SEARCH_RADIUS, ByteArray(0))
        }

        @JvmStatic private external fun nativeCreate(points: DoubleArray, patchRadius: Int, searchRadius: Int, model: ByteArray): Long
        @JvmStatic private external fun nativeTrack(handle: Long, luma: ByteArray, width: Int, height: Int, out: DoubleArray): Boolean
        @JvmStatic private external fun nativeRelease(handle: Long)
    }
}
