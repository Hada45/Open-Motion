package app.absentmotion

import android.app.Activity
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import app.absentmotion.editor.EditorState
import app.absentmotion.engine.RenderStats
import app.absentmotion.media.VideoProxies
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

internal suspend fun runBench(activity: Activity, state: EditorState, seconds: Int, proxies: Boolean = false) {
    val thread = HandlerThread("am-bench").apply { start() }
    val kinds = mapOf("ui" to FrameMetrics.TOTAL_DURATION, "uiInput" to FrameMetrics.INPUT_HANDLING_DURATION,
        "uiAnimation" to FrameMetrics.ANIMATION_DURATION, "uiLayout" to FrameMetrics.LAYOUT_MEASURE_DURATION,
        "uiDraw" to FrameMetrics.DRAW_DURATION, "uiSync" to FrameMetrics.SYNC_DURATION) +
        if (android.os.Build.VERSION.SDK_INT >= 31) mapOf("uiGpu" to FrameMetrics.GPU_DURATION) else emptyMap()
    val ui = kinds.keys.associateWith { ArrayList<Double>() }
    val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
        synchronized(ui) { for ((name, kind) in kinds) ui.getValue(name) += metrics.getMetric(kind) / 1e6 }
    }
    activity.window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper))
    suspend fun phase(name: String, run: suspend () -> Int) {
        RenderStats.take()
        synchronized(ui) { ui.values.forEach { it.clear() } }
        RenderStats.recording = true
        val started = System.nanoTime()
        val advanced = run()
        val elapsed = (System.nanoTime() - started) / 1e9
        RenderStats.recording = false
        val gaps = RenderStats.gaps().drop(1)
        val (renders, distinct) = RenderStats.take()
        val result = JSONObject().put("phase", name).put("seconds", elapsed).put("advanced", advanced)
            .put("renders", renders.size).put("distinct", distinct).put("previewFps", distinct / elapsed)
            .put("renderP50", renders.percentile(50)).put("renderP95", renders.percentile(95)).put("renderMax", renders.maxOrNull() ?: 0.0)
            .put("gapP50", gaps.percentile(50)).put("gapP95", gaps.percentile(95)).put("gapWorst", gaps.sortedDescending().take(5).joinToString(" ") { "%.0f".format(java.util.Locale.US, it) })
        synchronized(ui) {
            val frames = ui.getValue("ui")
            result.put("uiFrames", frames.size).put("uiSlow", frames.count { it > 1000.0 / 60 })
            for ((kind, values) in ui) result.put(kind + "P50", values.percentile(50)).put(kind + "P95", values.percentile(95))
        }
        Log.i("AMBench", result.toString())
    }
    try {
        delay(1500)
        if (proxies) {
            val started = System.nanoTime()
            withTimeoutOrNull(600_000) { VideoProxies.progress.first { it.isEmpty() } }
            Log.i("AMBench", "preview copies ready after ${(System.nanoTime() - started) / 1_000_000} ms, ${VideoProxies.bytes(activity)} bytes")
            delay(1500)
        }
        if (activity.intent.getBooleanExtra("benchstills", false)) {
            val scene = state.scene
            val frames = (0..9).map { it * scene.lastFrame / 9 }
            for (accurate in listOf(false, true)) {
                val times = frames.map { frame ->
                    var spent = -1.0
                    for (attempt in 0 until 100) {
                        val started = System.nanoTime()
                        val pixels = state.engine.capturePreviewFrame(state.scene, state.scene.frameStart(frame), scene.width, scene.height, accurate) { true }
                        if (pixels != null) {
                            spent = (System.nanoTime() - started) / 1e6
                            java.io.File(activity.getExternalFilesDir(null), "still-$accurate-$frame.rgba").writeBytes(pixels)
                            break
                        }
                        delay(100)
                    }
                    spent
                }
                Log.i("AMBench", "stills accurate=$accurate total=${"%.0f".format(java.util.Locale.US, times.sum())} " + frames.zip(times).joinToString(" ") { (f, t) -> "$f:${"%.0f".format(java.util.Locale.US, t)}" })
            }
        }
        if (activity.intent.getBooleanExtra("benchselect", false)) state.selectedId = state.scene.layers.lastOrNull { it.kind != "audio" }?.id
        state.engine.awaitMedia()
        val live = activity.intent.getBooleanExtra("benchlive", false)
        val prepared = state.settings.backgroundPreview
        if (live) state.settings.backgroundPreview = false
        for (name in listOf("play", "again")) {
            state.frame = 0
            phase(name) {
                state.playing = true
                delay(seconds * 1000L)
                state.playing = false
                state.frame
            }
            delay(700)
        }
        if (live) return state.settings.run { backgroundPreview = prepared }
        delay(1000)
        phase("scrub") {
            val steps = seconds * 60
            val last = state.scene.lastFrame.coerceAtLeast(1)
            for (i in 1..steps) {
                state.frame = (i * 2) % last
                delay(16)
            }
            steps
        }
        delay(1000)
        phase("drag") {
            val id = state.selectedId ?: state.scene.layers.lastOrNull { it.kind != "audio" }?.id ?: return@phase 0
            state.selectedId = id
            var steps = 0
            var spent = 0L
            val until = System.nanoTime() + seconds * 1_000_000_000L
            while (System.nanoTime() < until) {
                val started = System.nanoTime()
                repeat(2) { k -> state.editSelected("bench-drag") { it.withTransform("location", 100f + steps % 500, 200f + k, 0f) } }
                spent += System.nanoTime() - started
                steps++
                delay(8)
            }
            state.endGesture()
            Log.i("AMBench", "drag steps=$steps editMs=${"%.3f".format(java.util.Locale.US, spent / 1e6 / steps.coerceAtLeast(1))}")
            steps
        }
    } finally {
        RenderStats.recording = false
        activity.window.removeOnFrameMetricsAvailableListener(listener)
        thread.quitSafely()
    }
    Log.i("AMBench", "done")
}

private fun List<Double>.percentile(p: Int): Double = if (isEmpty()) 0.0 else sorted()[((size - 1) * p / 100.0).toInt()]
