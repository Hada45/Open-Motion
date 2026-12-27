package app.absentmotion.ui.editor

import android.Manifest
import app.absentmotion.ui.theme.scrimClose
import app.absentmotion.ui.theme.windowFade
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.absentmotion.R
import app.absentmotion.audio.AudioTake
import app.absentmotion.audio.declaration
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.addRecording
import app.absentmotion.i18n.Ltr
import app.absentmotion.platform.Hint
import app.absentmotion.platform.Log
import app.absentmotion.platform.sheetDialogProperties
import app.absentmotion.platform.startAudioTake
import app.absentmotion.ui.HoldName
import app.absentmotion.ui.adaptive.deskLayout
import app.absentmotion.ui.editor.panels.buttonLabel
import app.absentmotion.ui.theme.Am
import app.absentmotion.ui.theme.Motion
import app.absentmotion.ui.theme.animatedColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

internal enum class TakePhase { Ready, Starting, Recording, Stopping, Review, Saving }

internal enum class TakeCommand { Pause, Resume, Stop }

internal const val PLAY_ALONG = "recordPlays"
private const val PLAY_WAIT_MS = 15_000L

internal suspend fun EditorState.playFrom(from: Int): Boolean {
    playing = false
    frame = from
    playing = true
    return withTimeoutOrNull(PLAY_WAIT_MS) { snapshotFlow { frame }.first { it != from } } != null
}

internal class TakeRequest {
    val commands = Channel<TakeCommand>(Channel.UNLIMITED)
    val use = Channel<Unit>(Channel.CONFLATED)
    var accumulatedNs = 0L
}

internal class CaptureGate {
    var last: CompletableDeferred<Unit>? = null
}

private val RecordRed = Color(0xFFE53935)
private val SideButtonSize = 56.dp
private val ControlSpacing = 28.dp
private val BarHeight = 6.dp
private val BarTouchHeight = 28.dp
private val ThumbRadius = 6.dp

@Composable
internal fun RecordSheet(state: EditorState, onClose: () -> Unit, start: (Context) -> AudioTake = ::startAudioTake) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val close by rememberUpdatedState(onClose)
    val permission = Manifest.permission.RECORD_AUDIO
    val prefs = remember { context.getSharedPreferences("camera", Context.MODE_PRIVATE) }
    fun granted() = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    var allowed by remember { mutableStateOf(granted()) }
    var refused by remember { mutableStateOf(prefs.getBoolean("micRefused", false)) }
    val blocked = !allowed && refused && activity?.shouldShowRequestPermissionRationale(permission) != true
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        allowed = ok
        refused = !ok
        prefs.edit().putBoolean("micRefused", !ok).apply()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { allowed = granted() }
    LaunchedEffect(Unit) { if (!allowed && !refused) launcher.launch(permission) }
    fun ask() {
        if (blocked) context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        else launcher.launch(permission)
    }

    var playAlong by remember { mutableStateOf(prefs.getBoolean(PLAY_ALONG, false)) }
    val origin = remember { if (state.frame >= state.scene.lastFrame) 0 else state.frame }
    val shownFrame = remember { state.frame }
    fun stopProject() {
        if (!playAlong) return
        state.playing = false
        state.frame = shownFrame
    }
    val capture = remember { CaptureGate() }
    var request by remember { mutableStateOf<TakeRequest?>(null) }
    var phase by remember { mutableStateOf(TakePhase.Ready) }
    var paused by remember { mutableStateOf(false) }
    var elapsed by remember { mutableLongStateOf(0L) }
    var live by remember { mutableStateOf<AudioTake?>(null) }
    var failed by remember { mutableStateOf(false) }
    var reviewFile by remember { mutableStateOf<File?>(null) }
    var reviewDurationMs by remember { mutableLongStateOf(0L) }
    var reviewPosMs by remember { mutableLongStateOf(0L) }
    var reviewPlaying by remember { mutableStateOf(false) }
    var reviewReady by remember { mutableStateOf(false) }
    var reviewFailed by remember { mutableStateOf(false) }
    var reviewScrubbing by remember { mutableStateOf(false) }
    var resumeAfterScrub by remember { mutableStateOf(false) }
    var playWhenReady by remember { mutableStateOf(false) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }

    fun releasePlayer(target: MediaPlayer) {
        if (player === target) {
            player = null
            reviewReady = false
            reviewPlaying = false
            playWhenReady = false
            reviewScrubbing = false
            resumeAfterScrub = false
            target.setOnPreparedListener(null)
            target.setOnCompletionListener(null)
            target.setOnErrorListener(null)
            runCatching { target.release() }
        }
    }

    fun stopPlayback() {
        player?.let(::releasePlayer)
        reviewReady = false
        reviewPlaying = false
        playWhenReady = false
        reviewScrubbing = false
        resumeAfterScrub = false
        reviewPosMs = 0L
    }

    fun togglePlayback() {
        val mp = player ?: return
        if (reviewPlaying) {
            playWhenReady = false
            if (reviewReady) {
                val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(reviewPosMs)
                runCatching { mp.pause() }
                reviewPosMs = if (reviewDurationMs > 0L) pos.coerceIn(0L, reviewDurationMs) else pos.coerceAtLeast(0L)
            }
            reviewPlaying = false
        } else {
            if (reviewDurationMs > 0L && reviewPosMs >= reviewDurationMs) reviewPosMs = 0L
            if (!reviewReady) {
                playWhenReady = true
                reviewPlaying = true
                return
            }
            runCatching {
                if (reviewPosMs == 0L && mp.currentPosition > 0) mp.seekTo(0L, MediaPlayer.SEEK_CLOSEST)
                mp.start()
            }.onSuccess {
                reviewPlaying = true
            }.onFailure {
                Log.w("AMAudio", "Audio playback failed", it)
                reviewPlaying = false
                reviewFailed = true
            }
        }
    }

    fun seekReview(fraction: Float) {
        if (reviewDurationMs <= 0L) return
        if (!reviewScrubbing) {
            reviewScrubbing = true
            resumeAfterScrub = reviewPlaying
            if (reviewPlaying && reviewReady) runCatching { player?.pause() }
            if (!reviewReady) playWhenReady = false
        }
        reviewPosMs = (fraction * reviewDurationMs).toLong().coerceIn(0L, reviewDurationMs)
    }

    fun finishSeekReview() {
        if (!reviewScrubbing) return
        val shouldResume = resumeAfterScrub
        resumeAfterScrub = false
        reviewScrubbing = false
        val target = reviewPosMs
        val mp = player ?: return
        if (!reviewReady) {
            if (shouldResume) playWhenReady = true
            return
        }
        if (shouldResume && reviewDurationMs > 0L && target >= reviewDurationMs) {
            reviewPlaying = false
            reviewPosMs = 0L
            runCatching { mp.seekTo(0L, MediaPlayer.SEEK_CLOSEST) }
        } else {
            runCatching { mp.seekTo(target, MediaPlayer.SEEK_CLOSEST) }
            if (shouldResume) {
                runCatching { mp.start() }
                    .onSuccess { reviewPlaying = true }
                    .onFailure {
                        Log.w("AMAudio", "Audio playback failed", it)
                        reviewPlaying = false
                        reviewFailed = true
                    }
            }
        }
    }

    fun resetToReady() {
        stopPlayback()
        stopProject()
        request = null
        reviewFile = null
        reviewDurationMs = 0L
        reviewFailed = false
        live = null
        paused = false
        elapsed = 0L
        failed = false
        phase = TakePhase.Ready
    }

    LaunchedEffect(request) {
        val current = request ?: return@LaunchedEffect
        val prior = capture.last
        val done = CompletableDeferred<Unit>()
        capture.last = done
        var take: AudioTake? = null
        try {
            prior?.await()
            val audio = withContext(Dispatchers.IO) { start(context.applicationContext).also { take = it } }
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
            reviewPosMs = 0L
            reviewFailed = false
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
                stopPlayback()
                stopProject()
                reviewFile = null
                reviewDurationMs = 0L
                reviewFailed = false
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
    val view = LocalView.current
    DisposableEffect(live != null) {
        view.keepScreenOn = live != null
        onDispose { view.keepScreenOn = false }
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

    DisposableEffect(reviewFile, phase == TakePhase.Review) {
        val file = reviewFile
        if (file == null || phase != TakePhase.Review) return@DisposableEffect onDispose {}
        val mp = MediaPlayer()
        player = mp
        reviewReady = false
        reviewFailed = false
        reviewPlaying = false
        playWhenReady = false
        reviewScrubbing = false
        resumeAfterScrub = false
        reviewPosMs = 0L
        mp.setOnPreparedListener { ready ->
            if (player !== ready) return@setOnPreparedListener
            if (ready.duration > 0) reviewDurationMs = ready.duration.toLong()
            reviewReady = true
            reviewFailed = false
            if (playWhenReady) {
                playWhenReady = false
                val startAt = if (reviewDurationMs > 0L && reviewPosMs >= reviewDurationMs) 0L else reviewPosMs
                reviewPosMs = startAt
                runCatching {
                    if (startAt > 0L) ready.seekTo(startAt, MediaPlayer.SEEK_CLOSEST)
                    ready.start()
                }.onSuccess {
                    reviewPlaying = true
                }.onFailure {
                    Log.w("AMAudio", "Audio playback failed", it)
                    reviewPlaying = false
                    reviewFailed = true
                }
            }
        }
        mp.setOnCompletionListener { done ->
            if (player !== done) return@setOnCompletionListener
            reviewPlaying = false
            playWhenReady = false
            reviewPosMs = 0L
            resumeAfterScrub = false
            runCatching { done.seekTo(0L, MediaPlayer.SEEK_CLOSEST) }
        }
        mp.setOnErrorListener { failedPlayer, what, extra ->
            if (player !== failedPlayer) return@setOnErrorListener true
            Log.w("AMAudio", "Audio playback failed ($what, $extra)")
            reviewPlaying = false
            playWhenReady = false
            reviewReady = false
            reviewFailed = true
            true
        }
        try {
            mp.setDataSource(context, Uri.fromFile(file))
            mp.prepareAsync()
        } catch (_: Exception) {
            releasePlayer(mp)
            reviewFailed = true
        }
        onDispose { releasePlayer(mp) }
    }
    LaunchedEffect(reviewPlaying, reviewReady, reviewScrubbing) {
        if (!reviewPlaying || !reviewReady || reviewScrubbing) return@LaunchedEffect
        while (true) {
            val mp = player ?: break
            val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(reviewPosMs)
            reviewPosMs = if (reviewDurationMs > 0L) pos.coerceIn(0L, reviewDurationMs) else pos.coerceAtLeast(0L)
            delay(50)
        }
    }

    fun dismiss() {
        if (phase != TakePhase.Saving) {
            stopPlayback()
            if (live != null) stopProject()
            close()
        }
    }
    val fade = app.absentmotion.ui.theme.rememberWindowFade(::dismiss)
    fun fadeClose() {
        if (phase != TakePhase.Saving) {
            stopPlayback()
            if (live != null) stopProject()
            fade.close()
        }
    }
    Dialog(::fadeClose, sheetDialogProperties()) {
        app.absentmotion.platform.ClearSheet(playAlong && live != null)
        PhoneScreen(onDismiss = ::fadeClose, sheet = true, clear = playAlong && live != null) {
            val low by animateFloatAsState(if (!deskLayout || playAlong) 1f else 0f, Motion.fast(), label = "record place")
            Box(Modifier.fillMaxSize().windowFade(fade).scrimClose(::fadeClose).systemBarsPadding(), androidx.compose.ui.BiasAlignment(0f, low)) {
                Column(
                    Modifier.fillMaxWidth().clip(SheetShape).background(Am.Panel).clickable(interactionSource = null, indication = null) {}.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.audio_record), Modifier.weight(1f), color = Am.OnDark, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        BarButton(ChromeIcons.Close, stringResource(R.string.action_close), Modifier.size(40.dp), onClick = ::dismiss)
                    }
                    if (!allowed) {
                        Text(stringResource(R.string.audio_record_permission), color = Am.OnDark, fontSize = 15.sp)
                        Action(stringResource(if (blocked) R.string.camera_open_settings else R.string.sounds_permission_allow), Modifier.fillMaxWidth(), primary = true, onClick = ::ask)
                    } else {
                        val inReview = phase == TakePhase.Stopping || phase == TakePhase.Review || phase == TakePhase.Saving
                        val shownTime = if (phase == TakePhase.Review || phase == TakePhase.Saving) reviewPosMs else elapsed
                        val timerColor = animatedColor(if (paused) Am.OnDarkDim else Am.OnDark)
                        Text(
                            duration(shownTime),
                            color = timerColor,
                            fontSize = 24.sp,
                            style = TextStyle(fontFeatureSettings = "tnum", fontFamily = LocalTextStyle.current.fontFamily),
                        )
                        Box(Modifier.fillMaxWidth().height(BarTouchHeight), Alignment.Center) {
                            if (inReview) {
                                val fraction = if (reviewDurationMs > 0L) (reviewPosMs.toFloat() / reviewDurationMs.toFloat()).coerceIn(0f, 1f) else 0f
                                Ltr {
                                    TakeSeekBar(
                                        fraction = fraction,
                                        enabled = phase == TakePhase.Review && reviewDurationMs > 0L && !reviewFailed,
                                        onSeek = ::seekReview,
                                        onDone = ::finishSeekReview,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                            } else {
                                LevelMeter(live != null, Modifier.fillMaxWidth().height(BarHeight).clip(RoundedCornerShape(3.dp)).background(Am.Deepest)) { left, right, dt ->
                                    if (paused) return@LevelMeter
                                    val peak = live?.peak ?: 0f
                                    left.step(peak, dt)
                                    right.step(peak, dt)
                                }
                            }
                        }
                        Box(Modifier.fillMaxWidth().height(76.dp), Alignment.Center) {
                            if (inReview) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(ControlSpacing, Alignment.CenterHorizontally),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(Modifier.size(SideButtonSize), Alignment.Center) {
                                        RoundIconButton(
                                            PanelIcons.TabRotate,
                                            stringResource(R.string.audio_record_retake),
                                            enabled = phase == TakePhase.Review,
                                            onClick = ::resetToReady,
                                        )
                                    }
                                    Box(Modifier.size(SideButtonSize), Alignment.Center) {
                                        RoundIconButton(
                                            if (reviewPlaying) ChromeIcons.Pause else ChromeIcons.Play,
                                            stringResource(if (reviewPlaying) R.string.export_pause else R.string.export_play),
                                            enabled = phase == TakePhase.Review && reviewFile != null && !reviewFailed,
                                            onClick = ::togglePlayback,
                                        )
                                    }
                                    Box(Modifier.size(SideButtonSize), Alignment.Center) {
                                        RoundIconButton(
                                            PanelIcons.Check,
                                            stringResource(R.string.palette_use),
                                            enabled = phase == TakePhase.Review && !state.addingMedia,
                                            busy = phase == TakePhase.Stopping || phase == TakePhase.Saving,
                                            background = Am.Accent,
                                            tint = Am.OnAccent,
                                        ) {
                                            stopPlayback()
                                            phase = TakePhase.Saving
                                            request?.use?.trySend(Unit)
                                        }
                                    }
                                }
                            } else {
                                val recording = phase == TakePhase.Starting || phase == TakePhase.Recording
                                val innerSize by animateDpAsState(if (recording) 26.dp else 60.dp, Motion.fast(), label = "record size")
                                val innerCorner by animateDpAsState(if (recording) 5.dp else 30.dp, Motion.fast(), label = "record corner")
                                val recordLabel = stringResource(if (recording) R.string.stop else R.string.camera_start_recording)
                                val side by animateFloatAsState(if (recording) 1f else 0f, Motion.fast(), label = "record side")
                                val sideLayer = Modifier.graphicsLayer { alpha = side; scaleX = 0.8f + 0.2f * side; scaleY = 0.8f + 0.2f * side }
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(ControlSpacing, Alignment.CenterHorizontally),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(Modifier.size(SideButtonSize), Alignment.Center) {
                                        if (side > 0.01f) Box(sideLayer) {
                                            RoundIconButton(
                                                PanelIcons.TabRotate,
                                                stringResource(R.string.audio_record_retake),
                                                enabled = recording,
                                                onClick = ::resetToReady,
                                            )
                                        }
                                    }
                                    val recordContent: @Composable () -> Unit = {
                                        Box(Modifier.fillMaxSize(), Alignment.Center) {
                                            Box(Modifier.size(innerSize).background(RecordRed, RoundedCornerShape(innerCorner)))
                                            HoldName(recordLabel)
                                        }
                                    }
                                    Box(
                                        Modifier.size(76.dp).border(4.dp, Am.OnDark, CircleShape).padding(8.dp).clip(CircleShape)
                                            .buttonLabel(recordLabel)
                                            .clickable(enabled = phase == TakePhase.Ready || phase == TakePhase.Recording) {
                                                if (recording) {
                                                    paused = false
                                                    live = null
                                                    phase = TakePhase.Stopping
                                                    request?.commands?.trySend(TakeCommand.Stop)
                                                } else {
                                                    state.playing = false
                                                    failed = false
                                                    paused = false
                                                    elapsed = 0L
                                                    reviewFile = null
                                                    reviewDurationMs = 0L
                                                    reviewPosMs = 0L
                                                    reviewFailed = false
                                                    phase = TakePhase.Starting
                                                    request = TakeRequest()
                                                }
                                            },
                                        Alignment.Center,
                                    ) {
                                        if (deskLayout) Hint(recordLabel) { recordContent() } else recordContent()
                                    }
                                    Box(Modifier.size(SideButtonSize), Alignment.Center) {
                                        if (side > 0.01f) Box(sideLayer) {
                                            RoundIconButton(
                                                if (paused) ChromeIcons.Play else ChromeIcons.Pause,
                                                stringResource(if (paused) R.string.camera_resume_recording else R.string.camera_pause_recording),
                                                enabled = phase == TakePhase.Recording,
                                            ) {
                                                val next = !paused
                                                paused = next
                                                request?.commands?.trySend(if (next) TakeCommand.Pause else TakeCommand.Resume)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        Box(Modifier.fillMaxWidth().alpha(if (phase == TakePhase.Ready) 1f else DimAlpha)) {
                            app.absentmotion.ui.editor.panels.SwitchRow(stringResource(R.string.audio_record_play), playAlong) {
                                if (phase == TakePhase.Ready) {
                                    playAlong = it
                                    prefs.edit().putBoolean(PLAY_ALONG, it).apply()
                                }
                            }
                        }
                        Text(if (failed) stringResource(R.string.audio_record_failed) else "", Modifier.height(20.dp), color = Warning, fontSize = 13.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun RoundIconButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    busy: Boolean = false,
    background: Color = Am.Button,
    tint: Color = Am.OnDark,
    onClick: () -> Unit,
) {
    val content: @Composable () -> Unit = {
        Box(Modifier.fillMaxSize(), Alignment.Center) {
            if (busy) CircularProgressIndicator(Modifier.size(22.dp), color = tint, strokeWidth = 2.5.dp)
            else Icon(icon, null, Modifier.size(24.dp), tint = tint)
            HoldName(label)
        }
    }
    Box(
        modifier.size(SideButtonSize).alpha(if (enabled || busy) 1f else DimAlpha).clip(CircleShape).background(background)
            .buttonLabel(label).clickable(enabled = enabled, onClick = onClick),
        Alignment.Center,
    ) {
        if (deskLayout && label.isNotEmpty()) Hint(label) { content() } else content()
    }
}

@Composable
private fun TakeSeekBar(
    fraction: Float,
    enabled: Boolean,
    onSeek: (Float) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val seek by rememberUpdatedState(onSeek)
    val done by rememberUpdatedState(onDone)
    val trackColor = Am.Deepest
    val fillColor = Am.Accent
    Canvas(
        modifier.pointerInput(enabled) {
            if (!enabled) return@pointerInput
            val pad = ThumbRadius.toPx()
            fun at(x: Float) = takeFraction(x, size.width.toFloat(), pad)
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                try {
                    seek(at(down.position.x))
                    drag(down.id) {
                        seek(at(it.position.x))
                        it.consume()
                    }
                } finally {
                    done()
                }
            }
        },
    ) { drawTakeSeek(fraction, enabled, trackColor, fillColor) }
}

internal fun DrawScope.drawTakeSeek(fraction: Float, enabled: Boolean, trackColor: Color, fillColor: Color) {
    val pad = ThumbRadius.toPx()
    val thick = BarHeight.toPx()
    val top = (size.height - thick) / 2
    val span = (size.width - 2 * pad).coerceAtLeast(0f)
    val clamped = fraction.coerceIn(0f, 1f)
    val x = pad + clamped * span
    drawRoundRect(trackColor, Offset(pad, top), Size(span, thick), CornerRadius(thick / 2))
    if (enabled) {
        if (x > pad) drawRoundRect(fillColor, Offset(pad, top), Size(x - pad, thick), CornerRadius(thick / 2))
        drawCircle(fillColor, ThumbRadius.toPx(), Offset(x, size.height / 2))
    }
}

internal fun takeFraction(x: Float, width: Float, pad: Float): Float = ((x - pad) / (width - 2 * pad).coerceAtLeast(1f)).coerceIn(0f, 1f)
