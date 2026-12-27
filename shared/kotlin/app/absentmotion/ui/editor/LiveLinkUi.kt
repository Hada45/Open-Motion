package app.absentmotion.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.LiveActive
import app.absentmotion.editor.LiveLock
import app.absentmotion.export.formatBytes
import app.absentmotion.library.AppSettings
import app.absentmotion.library.LiveClientRun
import app.absentmotion.library.LiveDuration
import app.absentmotion.library.LiveEndReason
import app.absentmotion.library.LiveFailure
import app.absentmotion.library.LiveHostLink
import app.absentmotion.library.LiveLinkDevice
import app.absentmotion.library.LivePairCode
import app.absentmotion.library.LiveProblem
import app.absentmotion.library.LinkChannel
import app.absentmotion.library.PairedDevice
import app.absentmotion.library.ProjectStore
import app.absentmotion.library.liveConnectPair
import app.absentmotion.library.liveConnectSaved
import app.absentmotion.model.Scene
import app.absentmotion.platform.Context
import app.absentmotion.platform.LocalContext
import app.absentmotion.platform.PlatformFeatures
import app.absentmotion.ui.AppDialog
import app.absentmotion.ui.home.DeviceSend
import app.absentmotion.ui.home.DialogPill
import app.absentmotion.ui.home.QrCode
import app.absentmotion.ui.home.SendPermitted
import app.absentmotion.ui.home.SendScanner
import app.absentmotion.ui.home.sendDeviceName
import app.absentmotion.ui.home.sendWifiName
import app.absentmotion.ui.theme.Am
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class PhoneView { List, Scan, Type, Connecting, Problem }

internal object LiveLinkPhone {
    var view by mutableStateOf<PhoneView?>(null)
        private set
    var peer by mutableStateOf("")
        private set
    var done by mutableLongStateOf(0L)
        private set
    var total by mutableLongStateOf(0L)
        private set
    var problem by mutableStateOf(R.string.live_err_failed)
        private set
    var pending: LiveClientRun? = null
        private set

    private val scope = CoroutineScope(SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)
    private var job: Job? = null

    fun open() { view = PhoneView.List }

    fun scan() { view = PhoneView.Scan }

    fun type() { view = PhoneView.Type }

    fun close() {
        job?.cancel()
        job = null
        view = null
    }

    fun takePending(projectId: String): LiveClientRun? = pending?.takeIf { it.projectId == projectId }?.also { pending = null }

    fun connectSaved(context: Context, device: PairedDevice) {
        val me = LiveLinkDevice.id(context.applicationContext)
        start(context, device.name) { liveConnectSaved(device, me) to device }
    }

    fun connectScanned(context: Context, text: String): Boolean {
        if (view != PhoneView.Scan) return true
        val code = LivePairCode.parseQr(text) ?: return false
        pair(context, code.name, code.hosts, code.port, code.expires) { code.key }
        return true
    }

    fun connectTyped(context: Context, text: String): Boolean {
        val code = LivePairCode.parseTyped(text) ?: return false
        pair(context, "", listOf(code.host), code.port, Long.MAX_VALUE) { code.key }
        return true
    }

    private fun pair(context: Context, name: String, hosts: List<String>, port: Int, expires: Long, key: () -> ByteArray) {
        val app = context.applicationContext
        val me = LiveLinkDevice.id(app)
        start(context, name) {
            val auth = liveConnectPair(hosts, port, key(), me, sendDeviceName(app), computer = false, expiresAt = expires)
            LiveLinkDevice.peers(app).put(auth.device)
            auth.channel to auth.device
        }
    }

    private fun start(context: Context, name: String, connect: suspend () -> Pair<LinkChannel, PairedDevice>) {
        val app = context.applicationContext
        job?.cancel()
        peer = name
        done = 0L
        total = 0L
        view = PhoneView.Connecting
        job = scope.launch {
            val store = ProjectStore(app)
            var run: LiveClientRun? = null
            var id: String? = null
            try {
                val (channel, device) = withContext(Dispatchers.IO) { connect() }
                peer = device.name
                val projectId = store.newId().also { id = it }
                val made = LiveClientRun(app, projectId, device, LiveLinkDevice.id(app), sendDeviceName(app), store.mediaDir(projectId), scope).also { run = it }
                val first = CompletableDeferred<Scene>()
                made.early = { reason -> first.completeExceptionally(failureOf(reason)) }
                made.bridge.onProgress = { s -> done = s.mediaDoneBytes; total = s.mediaTotalBytes }
                made.bridge.onScene = { scene ->
                    if (!first.isCompleted) first.complete(scene)
                    else scope.launch(Dispatchers.IO) { runCatching { store.save(projectId, scene) } }
                }
                made.begin(channel)
                val scene = first.await()
                withContext(Dispatchers.IO) { store.save(projectId, scene) }
                made.early = null
                made.bridge.onProgress = null
                pending = made
                view = null
                DeviceSend.opener?.invoke(projectId)
            } catch (e: Throwable) {
                run?.stop()
                id?.let { withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { store.mediaDir(it).deleteRecursively(); runCatching { store.delete(it) } } }
                if (e is CancellationException) throw e
                problem = messageOf(e)
                view = PhoneView.Problem
            }
        }
    }

    private fun failureOf(reason: LiveEndReason): LiveFailure = when (reason) {
        is LiveEndReason.Failed -> LiveFailure(reason.problem, reason.detail)
        else -> LiveFailure(LiveProblem.Lost)
    }

    private fun messageOf(e: Throwable): Int = when ((e as? LiveFailure)?.problem) {
        LiveProblem.Unreachable -> R.string.live_err_unreachable
        LiveProblem.Refused -> R.string.live_err_refused
        LiveProblem.Expired -> R.string.live_err_expired
        LiveProblem.TooManyTries -> R.string.live_err_many
        LiveProblem.Version -> R.string.live_err_version
        LiveProblem.NoSpace -> R.string.live_err_space
        else -> R.string.live_err_failed
    }
}

internal object LiveLinkHost {
    var link by mutableStateOf<LiveHostLink?>(null)
    var dialog by mutableStateOf(false)

    fun open(settings: AppSettings) {
        settings.liveLinkOn = true
        dialog = true
    }
}

@Composable
internal fun BoxScope.LiveEditorLink(state: EditorState) {
    val context = LocalContext.current
    val settings = state.settings
    val scope = rememberCoroutineScope()
    val hosting = PlatformFeatures.desktop && PlatformFeatures.deviceSend && settings.liveLinkOn
    val host = remember(state, hosting) {
        if (hosting) LiveHostLink(context.applicationContext, state, settings, sendDeviceName(context), sendWifiName(context), scope) else null
    }
    DisposableEffect(host) {
        host?.start()
        LiveLinkHost.link = host
        onDispose {
            host?.stop()
            if (LiveLinkHost.link === host) LiveLinkHost.link = null
        }
    }
    val run = remember(state) { LiveLinkPhone.takePending(state.projectId) }
    DisposableEffect(run) {
        run?.attach(state)
        onDispose { run?.stop() }
    }
    if (host != null && LiveLinkHost.dialog) HostDialog(host, settings) { host.pairedName = null; LiveLinkHost.dialog = false }
    Box(Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.captionBar)).padding(start = if (app.absentmotion.platform.PlatformFeatures.desktop) 0.dp else 60.dp, top = 56.dp, end = if (app.absentmotion.platform.PlatformFeatures.desktop) 0.dp else 8.dp)) {
        state.liveLock?.let { LockBanner(it) } ?: state.liveActive?.let { ActiveChip(it) }
    }
}

@Composable
private fun BannerShell(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.widthIn(max = 520.dp).clip(RoundedCornerShape(20.dp)).background(Am.TopBar).border(1.dp, Am.FieldHi, RoundedCornerShape(20.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

@Composable
private fun BannerButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier.heightIn(min = 32.dp).clip(RoundedCornerShape(16.dp)).background(Am.FieldHi).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).padding(horizontal = 12.dp),
        Alignment.Center,
    ) { Text(text, color = Am.OnDark, fontSize = 13.sp, maxLines = 1) }
}

@Composable
private fun LockBanner(lock: LiveLock) {
    BannerShell {
        Column(Modifier.weight(1f, fill = false).widthIn(max = 260.dp)) {
            Text(
                stringResource(if (lock.reconnecting) R.string.live_banner_reconnecting else R.string.live_banner_editing, lock.peerName),
                color = Am.OnDark, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (lock.mediaTotalBytes > 0L && lock.mediaDoneBytes < lock.mediaTotalBytes) {
                Text(stringResource(R.string.update_progress, formatBytes(lock.mediaDoneBytes), formatBytes(lock.mediaTotalBytes)), color = Am.OnDarkDim, fontSize = 12.sp, maxLines = 1)
            }
        }
        BannerButton(stringResource(if (lock.isComputer) R.string.live_take_control else R.string.live_take_back), lock.onTakeControl)
        BannerButton(stringResource(R.string.live_leave), lock.onLeave)
    }
}

@Composable
private fun ActiveChip(active: LiveActive) {
    BannerShell {
        Text(if (app.absentmotion.platform.PlatformFeatures.desktop) stringResource(R.string.live_active, active.peerName) else active.peerName, color = Am.OnDark, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).widthIn(max = 200.dp))
        BannerButton(stringResource(R.string.live_hand_over), active.onHandOver)
        BannerButton(stringResource(R.string.live_leave), active.onLeave)
    }
}

@Composable
private fun HostDialog(host: LiveHostLink, settings: AppSettings, onClose: () -> Unit) {
    SendPermitted(onClose) {
        LaunchedEffect(host) { host.showCodes() }
        LaunchedEffect(host.pairedName) {
            if (host.pairedName != null) {
                kotlinx.coroutines.delay(1_500)
                onClose()
            }
        }
        val code = host.code
        AppDialog(
            onDismissRequest = onClose,
            title = { Text(stringResource(R.string.live_edit_from_phone), color = Am.Navy, fontSize = 20.sp, fontWeight = FontWeight.SemiBold) },
            text = {
                Row(Modifier.verticalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (code != null) QrCode(code.qrText(), Modifier.width(150.dp))
                    else Box(Modifier.width(150.dp).height(150.dp), Alignment.Center) { CircularProgressIndicator(Modifier.height(32.dp), color = Am.Accent, trackColor = androidx.compose.ui.graphics.Color.Transparent) }
                    Column(Modifier.widthIn(max = 230.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(stringResource(R.string.live_scan_with), color = Am.Navy, fontSize = 15.sp, lineHeight = 21.sp)
                        code?.typedText()?.takeIf { it.isNotEmpty() }?.let {
                            Text(stringResource(R.string.live_or_type), color = Am.HomeMid, fontSize = 13.sp)
                            Text(it, color = Am.Navy, fontSize = 15.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, softWrap = false)
                        }
                        code?.wifi?.let { Text(stringResource(R.string.send_wifi, it), color = Am.HomeMid, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        host.pairedName?.let { Text(stringResource(R.string.live_paired_with, it), color = Am.Accent, fontSize = 14.sp, fontWeight = FontWeight.Medium) }
                    }
                }
            },
            confirmButton = { DialogPill(stringResource(R.string.ok), onClick = onClose) },
            dismissButton = { DialogPill(stringResource(R.string.live_turn_off), primary = false) { settings.liveLinkOn = false; onClose() } },
            containerColor = Am.Card,
        )
    }
}

@Composable
internal fun LiveLinkPhoneHost() {
    val context = LocalContext.current
    when (LiveLinkPhone.view) {
        PhoneView.List -> PhoneList(context)
        PhoneView.Scan -> PhoneScan(context)
        PhoneView.Type -> PhoneType(context)
        PhoneView.Connecting -> PhoneConnecting()
        PhoneView.Problem -> PhoneProblem()
        null -> Unit
    }
}

@Composable
private fun PhoneList(context: Context) {
    val devices = remember(LiveLinkDevice.revision) {
        val peers = LiveLinkDevice.peers(context)
        peers.pruneExpired(System.currentTimeMillis())
        peers.list().filter { it.computer }
    }
    AppDialog(
        onDismissRequest = LiveLinkPhone::close,
        title = { Text(stringResource(R.string.live_edit_computer), color = Am.Navy, fontSize = 20.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (devices.isEmpty()) Text(stringResource(R.string.live_no_computers), color = Am.HomeMid)
                for (device in devices) Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Am.HomeBg).clickable { LiveLinkPhone.connectSaved(context, device) }.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(device.name, color = Am.Navy, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(timeLeft(device), color = Am.HomeMid, fontSize = 13.sp)
                    }
                    Text(stringResource(R.string.live_connect), color = Am.Accent, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.height(4.dp))
                DialogPill(stringResource(R.string.live_scan_code), primary = false, onClick = LiveLinkPhone::scan)
                DialogPill(stringResource(R.string.live_type_code), primary = false, onClick = LiveLinkPhone::type)
            }
        },
        confirmButton = { DialogPill(stringResource(R.string.cancel), primary = false, onClick = LiveLinkPhone::close) },
        containerColor = Am.Card,
    )
}

@Composable
private fun PhoneScan(context: Context) {
    AppDialog(
        onDismissRequest = LiveLinkPhone::close,
        title = { Text(stringResource(R.string.live_scan_code), color = Am.Navy, fontSize = 20.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Box(Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(12.dp)).background(androidx.compose.ui.graphics.Color.Black)) {
                SendPermitted(LiveLinkPhone::close) {
                    SendScanner(Modifier.fillMaxWidth().height(300.dp), LiveLinkPhone::close) { text -> LiveLinkPhone.connectScanned(context, text) }
                }
            }
        },
        dismissButton = { DialogPill(stringResource(R.string.live_type_code), primary = false, onClick = LiveLinkPhone::type) },
        confirmButton = { DialogPill(stringResource(R.string.cancel), primary = false, onClick = LiveLinkPhone::close) },
        containerColor = Am.Card,
    )
}

@Composable
private fun PhoneType(context: Context) {
    var text by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    AppDialog(
        onDismissRequest = LiveLinkPhone::close,
        title = { Text(stringResource(R.string.live_type_code), color = Am.Navy, fontSize = 20.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.live_type_hint), color = Am.HomeMid, fontSize = 14.sp)
                BasicTextField(
                    text, { text = it.take(40); wrong = false },
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Am.HomeBg).border(1.dp, if (wrong) Am.Accent else Am.HomeLine, RoundedCornerShape(10.dp)).padding(14.dp),
                    textStyle = TextStyle(color = Am.Navy, fontSize = 18.sp, fontFamily = FontFamily.Monospace, textAlign = TextAlign.Center),
                    singleLine = true,
                    cursorBrush = SolidColor(Am.Accent),
                    keyboardOptions = KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Characters),
                )
                if (wrong) Text(stringResource(R.string.live_code_wrong), color = Am.Accent, fontSize = 13.sp)
            }
        },
        dismissButton = { DialogPill(stringResource(R.string.cancel), primary = false, onClick = LiveLinkPhone::close) },
        confirmButton = { DialogPill(stringResource(R.string.live_connect)) { if (!LiveLinkPhone.connectTyped(context, text)) wrong = true } },
        containerColor = Am.Card,
    )
}

@Composable
private fun PhoneConnecting() {
    val total = LiveLinkPhone.total
    val fraction = if (total > 0) (LiveLinkPhone.done.toFloat() / total).coerceIn(0f, 1f) else 0f
    AppDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.live_connecting, LiveLinkPhone.peer.ifBlank { "…" }), color = Am.Navy, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                if (total > 0) {
                    LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), color = Am.Accent, trackColor = Am.HomeLine)
                    Text(stringResource(R.string.update_progress, formatBytes(LiveLinkPhone.done), formatBytes(total)), Modifier.padding(top = 8.dp), color = Am.HomeMid, fontSize = 13.sp)
                } else LinearProgressIndicator(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), color = Am.Accent, trackColor = Am.HomeLine)
            }
        },
        confirmButton = { DialogPill(stringResource(R.string.cancel), primary = false, onClick = LiveLinkPhone::close) },
        containerColor = Am.Card,
    )
}

@Composable
private fun PhoneProblem() {
    AppDialog(
        onDismissRequest = LiveLinkPhone::close,
        text = { Text(stringResource(LiveLinkPhone.problem), color = Am.HomeInk) },
        confirmButton = { DialogPill(stringResource(R.string.ok), onClick = LiveLinkPhone::close) },
        containerColor = Am.Card,
    )
}

@Composable
private fun timeLeft(device: PairedDevice): String {
    if (device.expiresAt == 0L) return stringResource(R.string.live_until_removed)
    val minutes = ((device.expiresAt - System.currentTimeMillis()) / 60_000L).coerceAtLeast(1L)
    return when {
        minutes >= 2 * 24 * 60 -> stringResource(R.string.live_left_days, (minutes / (24 * 60)).toInt())
        minutes >= 120 -> stringResource(R.string.live_left_hours, (minutes / 60).toInt())
        else -> stringResource(R.string.live_left_minutes, minutes.toInt())
    }
}

@Composable
internal fun LiveLinkRow(settings: AppSettings) {
    var open by remember { mutableStateOf(false) }
    app.absentmotion.ui.home.ActionRow(stringResource(R.string.live_settings_row)) { open = true }
    if (open) LiveLinkSettingsDialog(settings) { open = false }
}

@Composable
private fun LiveLinkSettingsDialog(settings: AppSettings, onClose: () -> Unit) {
    val context = LocalContext.current
    val devices = remember(LiveLinkDevice.revision) {
        val peers = LiveLinkDevice.peers(context)
        peers.pruneExpired(System.currentTimeMillis())
        peers.list()
    }
    AppDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.live_settings_title), color = Am.Navy, fontSize = 20.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (PlatformFeatures.desktop) {
                    Text(stringResource(R.string.live_pair_time), color = Am.HomeMid, fontSize = 13.sp)
                    for (choice in LiveDuration.entries) {
                        val chosen = settings.liveLinkDuration == choice.ms
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (chosen) Am.HomeLine else Am.HomeBg).clickable { settings.liveLinkDuration = choice.ms }.padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) { Text(stringResource(durationLabel(choice)), color = Am.Navy, fontSize = 15.sp, fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal) }
                    }
                    Spacer(Modifier.height(6.dp))
                }
                Text(stringResource(R.string.live_paired_devices), color = Am.HomeMid, fontSize = 13.sp)
                if (devices.isEmpty()) Text(stringResource(R.string.live_none_paired), color = Am.HomeInk, fontSize = 15.sp)
                for (device in devices) Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Am.HomeBg).padding(start = 14.dp, top = 8.dp, bottom = 8.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(device.name, color = Am.Navy, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(timeLeft(device), color = Am.HomeMid, fontSize = 12.sp)
                    }
                    Box(Modifier.clip(RoundedCornerShape(16.dp)).clickable { LiveLinkDevice.remove(context, device.id) }.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(stringResource(R.string.live_remove), color = Am.Accent, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        },
        confirmButton = { DialogPill(stringResource(R.string.ok), onClick = onClose) },
        containerColor = Am.Card,
    )
}

private fun durationLabel(choice: LiveDuration): Int = when (choice) {
    LiveDuration.OneHour -> R.string.live_time_hour
    LiveDuration.OneDay -> R.string.live_time_day
    LiveDuration.SevenDays -> R.string.live_time_week
    LiveDuration.Forever -> R.string.live_time_forever
}
