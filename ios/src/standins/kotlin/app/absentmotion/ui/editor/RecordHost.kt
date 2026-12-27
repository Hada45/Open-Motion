package app.absentmotion.ui.editor

import android.Manifest
import android.content.Context
import android.content.Desk
import android.content.pm.PackageManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.absentmotion.audio.AudioTake
import app.absentmotion.audio.declaration
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.addRecording
import app.absentmotion.ios.Drawn
import app.absentmotion.ios.IosHost
import app.absentmotion.ios.Logic
import app.absentmotion.platform.Log
import app.absentmotion.platform.startAudioTake
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

class RecordHost(private val state: EditorState, private val scope: CoroutineScope, private val close: () -> Unit) {
    private val context = Desk.context
    private val prefs = context.getSharedPreferences("camera", Context.MODE_PRIVATE)
    private val permission = Manifest.permission.RECORD_AUDIO
    private fun granted() = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    var allowed by mutableStateOf(granted())
        private set
    private var refused by mutableStateOf(prefs.getBoolean("micRefused", false))
    val blocked: Boolean get() = !allowed && (refused || IosHost.native?.micAccess() == 1)
    var playAlong by mutableStateOf(prefs.getBoolean(PLAY_ALONG, false))
        private set
    private val origin = if (state.frame >= state.scene.lastFrame) 0 else state.frame
    private val shownFrame = state.frame
    private val capture = CaptureGate()
    private var request by mutableStateOf<TakeRequest?>(null)
    var phase by mutableStateOf(TakePhase.Ready)
        private set
    var paused by mutableStateOf(false)
        private set
    var elapsed by mutableLongStateOf(0L)
        private set
    var live by mutableStateOf<AudioTake?>(null)
        private set
    var failed by mutableStateOf(false)
        private set
    private var reviewFile by mutableStateOf<java.io.File?>(null)
    val reviewPath: String? get() = reviewFile?.path
    var reviewDurationMs by mutableLongStateOf(0L)
        private set

    private val logic = Logic {
        LaunchedEffect(request) {
            val current = request ?: return@LaunchedEffect
            val prior = capture.last
            val done = CompletableDeferred<Unit>()
            capture.last = done
            var take: AudioTake? = null
            try {
                prior?.await()
                val audio = withContext(Dispatchers.IO) { startAudioTake(context.applicationContext).also { take = it } }
                val opened = System.nanoTime()
                live = audio
                paused = false
                phase = TakePhase.Recording
                var skipMs = 0
                if (playAlong && state.playFrom(origin)) {
                    val played = state.scene.frameStart(state.frame) - state.scene.frameStart(origin)
                    skipMs = ((System.nanoTime() - opened) / 1_000_000 - played).toInt().coerceAtLeast(0)
                }
                var stopped = false
                while (!stopped) {
                    when (current.commands.receive()) {
                        TakeCommand.Pause -> {
                            try {
                                if (playAlong) state.playing = false
                                withContext(Dispatchers.IO) { audio.pause() }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.w("AMAudio", "Audio pause failed", e)
                                if (request === current) paused = false
                            }
                        }
                        TakeCommand.Resume -> {
                            try {
                                if (playAlong && state.frame < state.scene.lastFrame) state.playFrom(state.frame)
                                withContext(Dispatchers.IO) { audio.resume() }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                Log.w("AMAudio", "Audio resume failed", e)
                                if (request === current) paused = true
                            }
                        }
                        TakeCommand.Stop -> {
                            stopped = true
                        }
                    }
                }
                live = null
                paused = false
                stopProject()
                withContext(Dispatchers.IO) { audio.stop() }
                val media = checkNotNull(audio.declaration(context))
                val takeDurationMs = (media.duration / 1000).coerceAtLeast(0L)
                elapsed = takeDurationMs
                reviewFile = audio.file
                reviewDurationMs = takeDurationMs
                phase = TakePhase.Review
                while (true) {
                    current.use.receive()
                    state.addingMedia = true
                    val added = try { state.addRecording(context, media, skipMs, if (playAlong) origin else state.frame) } finally { state.addingMedia = false }
                    if (added) {
                        close()
                        break
                    }
                    phase = TakePhase.Review
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AMAudio", "Audio recording failed", e)
                if (request === current) {
                    stopProject()
                    reviewFile = null
                    reviewDurationMs = 0L
                    live = null
                    paused = false
                    elapsed = 0L
                    failed = true
                    phase = TakePhase.Ready
                    request = null
                }
            } finally {
                try {
                    withContext(NonCancellable + Dispatchers.IO) { take?.close() }
                } finally {
                    done.complete(Unit)
                }
            }
        }
        LaunchedEffect(live, paused) {
            val active = request ?: return@LaunchedEffect
            if (live == null || paused) return@LaunchedEffect
            val started = System.nanoTime()
            try {
                while (true) {
                    elapsed = (active.accumulatedNs + (System.nanoTime() - started)) / 1_000_000
                    delay(100)
                }
            } finally {
                if (request === active) {
                    val total = active.accumulatedNs + (System.nanoTime() - started)
                    active.accumulatedNs = total
                    elapsed = total / 1_000_000
                }
            }
        }
        levels(live != null) { left, right, dt ->
            if (paused) return@levels
            val peak = live?.peak ?: 0f
            left.step(peak, dt)
            right.step(peak, dt)
        }
    }

    fun start() {
        logic.start()
        if (!allowed && !refused) ActivityResultContracts.RequestPermission().launch(permission, ::answered)
    }

    fun stop() = logic.stop()

    private fun answered(ok: Boolean) {
        allowed = ok
        refused = !ok
        prefs.edit().putBoolean("micRefused", !ok).apply()
    }

    fun refresh() { allowed = granted() }

    fun ask() {
        if (blocked) IosHost.native?.openSettings() else ActivityResultContracts.RequestPermission().launch(permission, ::answered)
    }

    fun setPlayAlong(on: Boolean) {
        if (phase != TakePhase.Ready) return
        playAlong = on
        prefs.edit().putBoolean(PLAY_ALONG, on).apply()
    }

    private fun stopProject() {
        if (!playAlong) return
        state.playing = false
        state.frame = shownFrame
    }

    fun retake() {
        stopProject()
        request = null
        reviewFile = null
        reviewDurationMs = 0L
        live = null
        paused = false
        elapsed = 0L
        failed = false
        phase = TakePhase.Ready
    }

    fun toggleRecord() {
        if (phase == TakePhase.Starting || phase == TakePhase.Recording) {
            paused = false
            live = null
            phase = TakePhase.Stopping
            request?.commands?.trySend(TakeCommand.Stop)
        } else if (phase == TakePhase.Ready) {
            state.playing = false
            failed = false
            paused = false
            elapsed = 0L
            reviewFile = null
            reviewDurationMs = 0L
            phase = TakePhase.Starting
            request = TakeRequest()
        }
    }

    fun togglePause() {
        val next = !paused
        paused = next
        request?.commands?.trySend(if (next) TakeCommand.Pause else TakeCommand.Resume)
    }

    fun use() {
        phase = TakePhase.Saving
        request?.use?.trySend(Unit)
    }

    fun learnDuration(ms: Long) { if (ms > 0) reviewDurationMs = ms }

    fun dismiss() {
        if (phase == TakePhase.Saving) return
        if (live != null) stopProject()
        close()
    }

    fun drawLevels(width: Double, height: Double) = Drawn.paint(width, height, 1f) { logic.value?.let { drawLevels(it, meterRamp(size.width)) } }
}
