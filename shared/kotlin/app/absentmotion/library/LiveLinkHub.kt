package app.absentmotion.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.LiveActive
import app.absentmotion.editor.LiveLock
import app.absentmotion.model.Scene
import app.absentmotion.platform.Context
import app.absentmotion.platform.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

private const val ProgressStepNs = 100_000_000L

internal object LiveLinkDevice {
    private var cached: PairedDevices? = null
    private val running = ArrayList<LiveSession>()

    var revision by mutableIntStateOf(0)
        private set

    fun peers(context: Context): PairedDevices = synchronized(this) {
        cached ?: PairedDevices(File(context.applicationContext.filesDir, "live-link-peers.json")) { revision++ }.also { cached = it }
    }

    fun id(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences("livelink", Context.MODE_PRIVATE)
        return prefs.getString("id", null)?.takeIf { Regex("[A-Za-z0-9._-]{1,64}").matches(it) } ?: UUID.randomUUID().toString().also { prefs.edit().putString("id", it).apply() }
    }

    fun started(session: LiveSession) = synchronized(running) { running += session }

    fun finished(session: LiveSession) = synchronized(running) { running -= session }

    fun remove(context: Context, id: String) {
        peers(context).remove(id)
        synchronized(running) { running.filter { it.peerId == id } }.forEach { it.forceStop(LiveEndReason.Removed) }
    }
}

internal class LiveBridge(
    private val context: Context,
    private val peerIsComputer: Boolean,
    private val ui: CoroutineScope,
) : LiveSessionHost {
    @Volatile var state: EditorState? = null
    @Volatile var session: LiveSession? = null
    @Volatile var latest: Scene? = null
    @Volatile var onScene: ((Scene) -> Unit)? = null
    @Volatile var onProgress: ((LiveSessionState) -> Unit)? = null
    @Volatile var onEnd: (LiveSession, LiveEndReason) -> Unit = { _, _ -> }
    private val access = MediaAccess.forApp(context)
    private val gesture = AtomicLong(1L)
    private var shownAt = 0L
    private var shownHolder: LiveHolder? = null
    private var shownReady = false

    inner class Link : LiveSessionHost by this@LiveBridge {
        lateinit var mine: LiveSession

        override fun onEnded(reason: LiveEndReason) = ended(mine, reason)
    }

    fun link() = Link()

    override fun currentScene(): Scene = state?.project ?: latest ?: throw LiveFailure(LiveProblem.Failed)

    override fun openMedia(uri: String): InputStream? = runCatching {
        when {
            uri.startsWith("content:", ignoreCase = true) -> context.contentResolver.openInputStream(Uri.parse(uri))
            uri.startsWith("file:", ignoreCase = true) && access.allows(uri) -> File(URI(uri)).takeIf { it.isFile }?.inputStream()
            else -> null
        }
    }.getOrNull()

    override fun applyRemoteScene(scene: Scene, gestureKey: Long, commit: Boolean, revision: Long) {
        latest = scene
        val target = state
        ui.launch {
            if (target == null) onScene?.invoke(scene) else target.applyRemoteScene(scene, gestureKey, commit)
        }
    }

    override fun onState(state: LiveSessionState) {
        onProgress?.let { report -> ui.launch { report(state) } }
        val target = this.state ?: return
        val now = System.nanoTime()
        val major = state.holder != shownHolder || state.mediaReady != shownReady || state.reconnecting
        if (!major && now - shownAt < ProgressStepNs) return
        shownAt = now
        shownHolder = state.holder
        shownReady = state.mediaReady
        ui.launch { present(target, state) }
    }

    override fun onEditRefused(revision: Long, holder: LiveHolder, controlSeq: Long) {
        val target = state ?: return
        ui.launch { target.hint(R.string.live_locked_hint) }
    }

    override fun onEnded(reason: LiveEndReason) = Unit

    private fun ended(session: LiveSession, reason: LiveEndReason) {
        LiveLinkDevice.finished(session)
        if (session !== this.session) return
        ui.launch { onEnd(session, reason) }
    }

    private fun present(target: EditorState, s: LiveSessionState) {
        val holds = if (peerIsComputer) s.holder == LiveHolder.Phone else s.holder == LiveHolder.Computer
        if (holds) {
            target.liveLock = null
            target.liveActive = LiveActive(s.peerName, peerIsComputer, s.mediaDoneBytes, s.mediaTotalBytes, ::handOver, ::leave)
        } else {
            target.liveActive = null
            target.liveLock = LiveLock(s.peerName, s.reconnecting, peerIsComputer, s.mediaDoneBytes, s.mediaTotalBytes, ::takeControl, ::leave)
        }
    }

    fun showReconnecting(name: String, onGiveUp: () -> Unit) {
        val target = state ?: return
        target.liveActive = null
        target.liveLock = LiveLock(name, true, peerIsComputer, 0L, 0L, onGiveUp, onGiveUp)
    }

    fun handOver() {
        val s = session ?: return
        ui.launch(Dispatchers.IO) { s.giveControl() }
    }

    fun takeControl() {
        val s = session ?: return
        ui.launch(Dispatchers.IO) { s.takeControl() }
    }

    fun leave() {
        session?.leave()
    }

    fun attach(target: EditorState) {
        state = target
        target.liveOut = { scene, final ->
            session?.let { s ->
                s.offerLocalEdit(scene, gesture.get(), final)
                if (final) gesture.incrementAndGet()
            }
        }
        shownHolder = null
        session?.emitState()
    }

    fun release() {
        state?.let { it.liveLock = null; it.liveActive = null }
    }

    fun detach() {
        release()
        state?.liveOut = null
        state = null
    }
}

internal class LiveHostLink(
    private val context: Context,
    private val state: EditorState,
    private val settings: AppSettings,
    private val name: String,
    private val wifi: String?,
    private val ui: CoroutineScope,
) {
    private class Kept(val peerId: String, val holder: LiveHolder, val controlSeq: Long, val revision: Long, val project: Scene)

    val bridge = LiveBridge(context, false, ui)
    private val peers = LiveLinkDevice.peers(context)
    private val serverId = LiveLinkDevice.id(context)
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var server: LiveLinkServer? = null
    @Volatile private var stopped = false
    @Volatile private var kept: Kept? = null

    var code by mutableStateOf<LivePairCode?>(null)
        private set
    var pairedName by mutableStateOf<String?>(null)
    var listening by mutableStateOf(false)
        private set

    fun start() {
        bridge.attach(state)
        bridge.onEnd = ::ended
        work.launch {
            val opened = try {
                LiveLinkServer(serverId, name, peers, { settings.liveLinkDuration }, wifi, onPaired = { device -> ui.launch { pairedName = device.name } })
            } catch (_: IOException) {
                return@launch
            }
            server = opened
            if (stopped) return@launch opened.close()
            listening = true
            while (isActive) {
                val auth = try { opened.accept() } catch (_: IOException) { break }
                adopt(auth)
            }
        }
        work.launch {
            while (isActive) {
                delay(30_000)
                watchPairings()
            }
        }
    }

    suspend fun showCodes() {
        var opened = server
        var tries = 0
        while (opened == null && tries++ < 50) { delay(100); opened = server }
        val current = opened ?: return
        try {
            while (true) {
                code = withContext(Dispatchers.IO) { current.issuePairCode() }
                delay(LiveLinkPairCodeRefreshMs)
            }
        } finally {
            code = null
            current.revokeCodes()
        }
    }

    private fun watchPairings() {
        val s = bridge.session?.takeIf { !it.isClosed } ?: return
        val device = peers.get(s.peerId)
        if (device == null || device.isExpired(System.currentTimeMillis())) s.forceStop(LiveEndReason.Removed)
    }

    private fun adopt(auth: LiveAuthResult) {
        val peer = auth.device
        val (old, resume) = synchronized(this) {
            val old = bridge.session
            val resume = if (old?.peerId == peer.id) Kept(old.peerId, old.holder, old.controlSeq, old.currentRevision, state.project)
                else kept?.takeIf { it.peerId == peer.id && it.project.node === state.project.node }
            if (old != null && !old.isClosed && old.peerId != peer.id) {
                auth.channel.fail(LinkProblem.Failed, "busy")
                auth.channel.close()
                return
            }
            bridge.session = null
            kept = null
            old to resume
        }
        val link = bridge.link()
        val session = LiveSession(
            channel = auth.channel,
            isComputer = true,
            myId = serverId,
            myName = name,
            peerId = peer.id,
            peerName = peer.name,
            initialProjectId = state.projectId,
            initialTitle = state.project.title,
            mediaDir = state.store.mediaDir(state.projectId),
            host = link,
            initialHolder = resume?.holder ?: LiveHolder.Phone,
            initialControlSeq = resume?.controlSeq ?: 1L,
            initialRevision = resume?.revision ?: 0L,
            resumed = resume != null,
        )
        link.mine = session
        bridge.session = session
        LiveLinkDevice.started(session)
        session.start()
        old?.drop()
    }

    private fun ended(session: LiveSession, reason: LiveEndReason): Unit = synchronized(this) {
        if (stopped || bridge.session !== session) return
        bridge.session = null
        when (reason) {
            is LiveEndReason.Lost -> {
                if (session.holder == LiveHolder.Computer) return done(R.string.live_lost)
                val keep = Kept(session.peerId, session.holder, session.controlSeq, session.currentRevision, state.project)
                kept = keep
                bridge.showReconnecting(session.peerName) { giveUp(keep); kept = null }
                ui.launch {
                    delay(LiveLinkReconnectGraceMs + 5_000L)
                    giveUp(keep)
                }
            }
            LiveEndReason.PeerLeft -> done(R.string.live_peer_left)
            LiveEndReason.Removed -> done(R.string.live_removed)
            is LiveEndReason.Failed -> done(R.string.live_failed)
            LiveEndReason.LocalLeft -> done(null)
        }
    }

    private fun giveUp(keep: Kept) {
        if (kept === keep) done(R.string.live_lost)
    }

    private fun done(message: Int?) {
        bridge.release()
        if (message != null) state.hint(message)
    }

    fun stop() {
        stopped = true
        server?.close()
        work.cancel()
        bridge.session?.takeIf { !it.isClosed }?.forceStop(LiveEndReason.LocalLeft)
        bridge.detach()
    }
}

internal class LiveClientRun(
    private val context: Context,
    val projectId: String,
    private val device: PairedDevice,
    private val myId: String,
    private val myName: String,
    private val mediaDir: File,
    private val ui: CoroutineScope,
) {
    val bridge = LiveBridge(context, true, ui)
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var finished = false
    private var reconnecting: Job? = null
    @Volatile var early: ((LiveEndReason) -> Unit)? = null

    init {
        bridge.onEnd = ::ended
    }

    fun begin(channel: LinkChannel, resume: LiveSession? = null): LiveSession {
        val link = bridge.link()
        val session = LiveSession(
            channel = channel,
            isComputer = false,
            myId = myId,
            myName = myName,
            peerId = device.id,
            peerName = device.name,
            initialProjectId = resume?.projectId.orEmpty(),
            initialTitle = resume?.title.orEmpty(),
            mediaDir = mediaDir,
            host = link,
            initialHolder = resume?.holder ?: LiveHolder.Phone,
            initialControlSeq = resume?.controlSeq ?: 1L,
            initialRevision = resume?.currentRevision ?: 0L,
            resumed = resume != null,
        )
        link.mine = session
        bridge.session = session
        LiveLinkDevice.started(session)
        session.start()
        return session
    }

    private fun ended(session: LiveSession, reason: LiveEndReason) {
        if (finished) return
        early?.let { return it(reason) }
        val lost = reason as? LiveEndReason.Lost
        if (lost != null && lost.canReconnect) return reconnect(session)
        finished = true
        bridge.release()
        val message = when (reason) {
            LiveEndReason.PeerLeft -> R.string.live_peer_left
            LiveEndReason.Removed -> R.string.live_removed
            is LiveEndReason.Failed -> R.string.live_failed
            else -> null
        }
        if (message != null) bridge.state?.hint(message)
    }

    private fun reconnect(previous: LiveSession) {
        if (reconnecting?.isActive == true) return
        bridge.showReconnecting(device.name) { giveUp() }
        reconnecting = work.launch {
            val deadline = System.currentTimeMillis() + LiveLinkReconnectGraceMs
            while (isActive && System.currentTimeMillis() < deadline) {
                val channel = try { liveConnectSaved(device, myId) } catch (e: LiveFailure) {
                    if (e.problem == LiveProblem.Refused || e.problem == LiveProblem.Expired || e.problem == LiveProblem.Version) break
                    delay(2_000)
                    continue
                } catch (_: IOException) { delay(2_000); continue }
                withContext(Dispatchers.Main) { begin(channel, previous) }
                return@launch
            }
            withContext(Dispatchers.Main) { giveUp() }
        }
    }

    private fun giveUp() {
        if (finished) return
        finished = true
        reconnecting?.cancel()
        bridge.release()
        bridge.state?.hint(R.string.live_lost)
    }

    fun attach(target: EditorState) = bridge.attach(target)

    fun stop() {
        finished = true
        work.cancel()
        bridge.session?.takeIf { !it.isClosed }?.leave()
        bridge.detach()
    }
}
