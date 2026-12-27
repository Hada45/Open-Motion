package app.absentmotion.ui.home

import android.annotation.SuppressLint
import android.app.Activity
import app.absentmotion.globalState
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Parcelable
import android.os.storage.StorageManager
import android.provider.Settings
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationManagerCompat
import androidx.profileinstaller.DeviceProfileWriter
import androidx.profileinstaller.ProfileInstaller
import app.absentmotion.R
import app.absentmotion.export.formatBytes
import app.absentmotion.library.writeAtomically
import app.absentmotion.platform.Context
import app.absentmotion.platform.Log
import app.absentmotion.platform.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal sealed interface UpdateStep {
    data object Idle : UpdateStep
    data class Downloading(val release: Release, val done: Long, val total: Long, val waiting: Boolean = false) : UpdateStep
    data class Checking(val release: Release) : UpdateStep
    data class Permission(val release: Release, val denied: Boolean, val downloaded: Boolean = true) : UpdateStep
    data class Installing(val release: Release) : UpdateStep
    data class NotInstalled(val release: Release, val ready: Boolean = false) : UpdateStep
    data class Failed(val release: Release, val failure: UpdateFailure) : UpdateStep
}

internal sealed interface UpdateEvent {
    data class Start(val release: Release) : UpdateEvent
    data class Ask(val release: Release) : UpdateEvent
    data class Resume(val release: Release) : UpdateEvent
    data class Progress(val done: Long) : UpdateEvent
    data object Waiting : UpdateEvent
    data class Stopped(val release: Release, val failure: UpdateFailure = UpdateFailure.Interrupted) : UpdateEvent
    data object Downloaded : UpdateEvent
    data object NeedsPermission : UpdateEvent
    data class SettingsClosed(val granted: Boolean) : UpdateEvent
    data object Install : UpdateEvent
    data object Hold : UpdateEvent
    data class Answer(val status: Int, val blocked: Boolean = false) : UpdateEvent
    data class Fail(val failure: UpdateFailure) : UpdateEvent
    data object Cancel : UpdateEvent
}

internal val UpdateStep.release: Release?
    get() = when (this) {
        UpdateStep.Idle -> null
        is UpdateStep.Downloading -> release
        is UpdateStep.Checking -> release
        is UpdateStep.Permission -> release
        is UpdateStep.Installing -> release
        is UpdateStep.NotInstalled -> release
        is UpdateStep.Failed -> release
    }

internal fun installerFailure(status: Int, size: Long): UpdateFailure? = when (status) {
    PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_PENDING_USER_ACTION, PackageInstaller.STATUS_FAILURE_ABORTED -> null
    PackageInstaller.STATUS_FAILURE_STORAGE -> UpdateFailure.Storage(size)
    PackageInstaller.STATUS_FAILURE_CONFLICT -> UpdateFailure.Signature
    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE, PackageInstaller.STATUS_FAILURE_INVALID -> UpdateFailure.WrongApp
    else -> UpdateFailure.InstallFailed
}

internal const val AUTO_BLOCKER_TRIES = 2

@SuppressLint("RestrictedApi")
internal fun startProfile(app: Context, apk: File): ByteArray? {
    if (Build.VERSION.SDK_INT < 28) return null
    val made = File(app.cacheDir, "update.prof")
    return try {
        made.delete()
        val info = app.packageManager.getPackageArchiveInfo(apk.path, 0)?.applicationInfo ?: return null
        info.sourceDir = apk.path
        info.publicSourceDir = apk.path
        val quiet = object : ProfileInstaller.DiagnosticsCallback {
            override fun onDiagnosticReceived(code: Int, data: Any?) = Unit
            override fun onResultReceived(code: Int, data: Any?) = Unit
        }
        val writer = DeviceProfileWriter(app.packageManager.getResourcesForApplication(info).assets, Runnable::run, quiet, "base.apk", "dexopt/baseline.prof", "dexopt/baseline.profm", made)
        if (!writer.deviceAllowsProfileInstallerAotWrites() || !writer.read().transcodeIfNeeded().write()) return null
        ByteArrayOutputStream().also { out -> ZipOutputStream(out).use { it.putNextEntry(ZipEntry("primary.prof")); it.write(made.readBytes()) } }.toByteArray()
    } catch (e: Exception) {
        Log.i("AMUpdate", "no start profile: $e")
        null
    } finally {
        made.delete()
    }
}

internal data class InstallTries(val installed: String, val version: String, val failed: Int = 0, val open: Boolean = false)

internal fun isSamsung(maker: String?) = maker.equals("samsung", ignoreCase = true)

internal fun refused(status: Int, message: String?) =
    status == PackageInstaller.STATUS_FAILURE_BLOCKED || (status == PackageInstaller.STATUS_FAILURE_ABORTED && message.orEmpty().startsWith("INSTALL_FAILED_VERIFICATION_FAILURE"))

private fun unexplained(status: Int, message: String?) = refused(status, message) || installerFailure(status, 0) == UpdateFailure.InstallFailed

internal fun tryStarted(tries: InstallTries?, installed: String, version: String): InstallTries {
    val kept = tries?.takeIf { it.installed == installed && it.version == version } ?: InstallTries(installed, version)
    return kept.copy(failed = kept.failed + if (kept.open) 1 else 0, open = true)
}

internal fun tryEnded(tries: InstallTries, status: Int, message: String?): InstallTries? = when {
    status == PackageInstaller.STATUS_SUCCESS -> null
    refused(status, message) -> tries.copy(failed = maxOf(tries.failed + 1, AUTO_BLOCKER_TRIES), open = false)
    unexplained(status, message) -> tries.copy(failed = tries.failed + 1, open = false)
    else -> tries.copy(open = false)
}

internal fun autoBlocker(maker: String?, tries: InstallTries?, status: Int, message: String?) =
    isSamsung(maker) && (tries?.failed ?: 0) >= AUTO_BLOCKER_TRIES && unexplained(status, message)

internal fun readTries(file: File): InstallTries? =
    runCatching { file.readLines() }.getOrNull()?.takeIf { it.size == 4 }?.let { (installed, version, failed, open) -> InstallTries(installed, version, failed.toIntOrNull() ?: 0, open == "1") }

internal fun writeTries(file: File, tries: InstallTries?) {
    runCatching { if (tries == null) file.delete() else file.writeText(listOf(tries.installed, tries.version, tries.failed, if (tries.open) 1 else 0).joinToString("\n")) }
}

internal fun reduce(step: UpdateStep, event: UpdateEvent): UpdateStep {
    val release = step.release
    return when (event) {
        is UpdateEvent.Start -> when (step) {
            UpdateStep.Idle, is UpdateStep.Failed, is UpdateStep.NotInstalled -> if (event.release.apk != null) UpdateStep.Downloading(event.release, 0, event.release.apk.size) else step
            else -> step
        }
        is UpdateEvent.Ask -> when (step) {
            UpdateStep.Idle, is UpdateStep.Failed, is UpdateStep.NotInstalled -> if (event.release.apk != null) UpdateStep.Permission(event.release, denied = false, downloaded = false) else step
            else -> step
        }
        is UpdateEvent.Resume -> if (step == UpdateStep.Idle) UpdateStep.Checking(event.release) else step
        is UpdateEvent.Progress -> if (step is UpdateStep.Downloading) step.copy(done = event.done.coerceIn(0, step.total), waiting = false) else step
        UpdateEvent.Waiting -> if (step is UpdateStep.Downloading) step.copy(waiting = true) else step
        is UpdateEvent.Stopped -> if (step == UpdateStep.Idle && event.release.apk != null) UpdateStep.Failed(event.release, event.failure) else step
        UpdateEvent.Downloaded -> if (step is UpdateStep.Downloading) UpdateStep.Checking(step.release) else step
        UpdateEvent.NeedsPermission -> when (step) {
            is UpdateStep.Checking, is UpdateStep.NotInstalled -> UpdateStep.Permission(step.release!!, denied = false)
            else -> step
        }
        is UpdateEvent.SettingsClosed -> when {
            step !is UpdateStep.Permission -> step
            !event.granted -> step.copy(denied = true)
            step.downloaded -> UpdateStep.Installing(step.release)
            else -> step.release.apk?.let { UpdateStep.Downloading(step.release, 0, it.size) } ?: step
        }
        UpdateEvent.Install -> when (step) {
            is UpdateStep.Checking, is UpdateStep.NotInstalled -> UpdateStep.Installing(step.release!!)
            is UpdateStep.Permission -> if (step.downloaded) UpdateStep.Installing(step.release) else step
            else -> step
        }
        UpdateEvent.Hold -> if (step is UpdateStep.Checking) UpdateStep.NotInstalled(step.release, ready = true) else step
        is UpdateEvent.Answer -> when {
            step !is UpdateStep.Installing -> step
            event.status == PackageInstaller.STATUS_PENDING_USER_ACTION -> step
            event.status == PackageInstaller.STATUS_SUCCESS -> UpdateStep.Idle
            event.blocked -> UpdateStep.Failed(step.release, UpdateFailure.AutoBlocker)
            event.status == PackageInstaller.STATUS_FAILURE_ABORTED -> UpdateStep.NotInstalled(step.release)
            else -> UpdateStep.Failed(step.release, installerFailure(event.status, step.release.apk?.size?.let(::installSpace) ?: 0) ?: UpdateFailure.InstallFailed)
        }
        is UpdateEvent.Fail -> if (release == null) step else UpdateStep.Failed(release, event.failure)
        UpdateEvent.Cancel -> UpdateStep.Idle
    }
}

internal fun begin(step: UpdateStep, release: Release, mayInstall: Boolean): UpdateStep =
    reduce(step, if (mayInstall) UpdateEvent.Start(release) else UpdateEvent.Ask(release))

internal fun needsAttention(step: UpdateStep) =
    step is UpdateStep.Permission || step is UpdateStep.NotInstalled || step is UpdateStep.Failed

internal fun flowOver(step: UpdateStep) = step == UpdateStep.Idle || (step is UpdateStep.Failed && !step.failure.retry)

private data class SavedUpdateFailure(override val message: Int, override val retry: Boolean, val argument: String?) : UpdateFailure

private fun UpdateFailure.argument(): String? = when (this) {
    is UpdateFailure.Server -> code.toString()
    is UpdateFailure.Storage -> formatBytes(needed)
    is SavedUpdateFailure -> argument
    else -> null
}

internal fun UpdateFailure.text(context: Context): String = argument()?.let { context.getString(message, it) } ?: context.getString(message)

internal fun CoroutineScope.launchAfter(before: Job?, block: suspend CoroutineScope.() -> Unit): Job =
    launch(start = CoroutineStart.UNDISPATCHED) {
        withContext(NonCancellable) { before?.join() }
        block()
    }

internal object Updater {
    var step by globalState { mutableStateOf<UpdateStep>(UpdateStep.Idle) }
        private set
    var hidden by globalState { mutableStateOf(false) }
        private set
    var fromNotification by globalState { mutableStateOf(false) }
        private set
    var confirm by globalState { mutableStateOf<Intent?>(null) }
        private set
    private val scope = MainScope()
    private var job: Job? = null
    private var tail: Job? = null
    private var restoring: Job? = null
    private var http: TrustedHttp? = null
    @Volatile private var generation = 0
    var calm: () -> Boolean = { false }
    @Volatile private var session = -1
    @Volatile private var profiled = false
    private var plain = false
    private var awaitingSettings = false
    private var flow: File? = null
    private const val ACTION = "app.absentmotion.UPDATE_STATUS"
    private const val TAG = "AMUpdate"

    val busy: Boolean get() = step != UpdateStep.Idle

    private fun on(event: UpdateEvent) {
        val next = reduce(step, event)
        if (next == step) return
        val moved = next::class != step::class
        step = next
        if (next == UpdateStep.Idle) fromNotification = false
        if (needsAttention(next)) hidden = false
        if (flowOver(next)) flow?.let { runCatching { it.delete() } }
        if (moved) Log.i(TAG, "update step ${next::class.simpleName}")
    }

    fun inApp(context: Context, source: UpdateSource): Boolean {
        val (signers, history) = installedSigning(context) ?: return false
        return updatesInApp(installerOf(context), signers, history, source.signers)
    }

    fun files(context: Context) = updateFiles(context.cacheDir, context.noBackupFilesDir)

    private fun tries(context: Context) = File(context.noBackupFilesDir, "update-tries.txt")

    fun reveal(): Boolean {
        if (!busy) return false
        hidden = false
        return true
    }

    fun hide() {
        hidden = true
        fromNotification = false
    }

    fun start(context: Context, release: Release) {
        release.apk ?: return
        if (job?.isActive == true || step is UpdateStep.Downloading || step is UpdateStep.Installing || step is UpdateStep.Checking || step is UpdateStep.Permission) {
            hidden = false
            return
        }
        val mayInstall = context.packageManager.canRequestPackageInstalls()
        on(if (mayInstall) UpdateEvent.Start(release) else UpdateEvent.Ask(release))
        hidden = false
        proceed(context.applicationContext)
    }

    private fun proceed(app: Context) {
        when (val now = step) {
            is UpdateStep.Downloading -> {
                clearNotice(app)
                val id = ++generation
                try {
                    UpdateService.start(app, id, now)
                } catch (e: Exception) {
                    Log.i(TAG, "update service could not start: $e")
                    on(UpdateEvent.Fail(UpdateFailure.Interrupted))
                }
            }
            is UpdateStep.Installing -> commit(app, now.release)
            else -> Unit
        }
    }

    fun downloadStep(id: Int): UpdateStep? = step.takeIf { id != 0 && generation == id }

    private fun downloading(id: Int) = downloadStep(id).let { it is UpdateStep.Downloading || it is UpdateStep.Checking }

    fun cancelDownload(app: Context, id: Int) {
        if (downloading(id)) cancel(app)
    }

    fun interruptDownload(id: Int): Boolean {
        if (!downloading(id)) return false
        job?.cancel()
        http?.abort()
        on(UpdateEvent.Fail(UpdateFailure.Interrupted))
        return true
    }

    fun download(app: Context, mine: Int): Job? {
        val release = (downloadStep(mine) as? UpdateStep.Downloading)?.release ?: return null
        val apk = release.apk ?: return null
        if (job?.isActive == true) return null
        val client = TrustedHttp(Updates.source)
        http = client
        val files = files(app)
        flow = files.flow
        runCatching { writeFlow(files, System.currentTimeMillis(), release) }
        job = scope.launchAfter(tail) {
            try {
                val file = withContext(Dispatchers.IO) {
                    if (online(app) == false) throw UpdateProblem(UpdateFailure.Offline)
                    val wait: suspend (Long) -> Unit = { ms ->
                        scope.launch { if (generation == mine) on(UpdateEvent.Waiting) }
                        delay(ms)
                    }
                    patiently(apk.size, { files.part.length() }, wait) {
                        runInterruptible {
                            ensureActive()
                            val sha = checksumFor(client, apk)
                            claimSpace(spaceFor(files, release, sha), { freeBytes(app) }, { usableBytes(app) }) { allocate(app, it) }
                            var shown = -1L
                            val stride = (apk.size / 200).coerceAtLeast(64L * 1024)
                            downloadApk(client, release, sha, files, { ensureActive() }) { done ->
                                if (done == apk.size || done - shown >= stride || shown < 0) {
                                    shown = done
                                    scope.launch { if (generation == mine) on(UpdateEvent.Progress(done)) }
                                }
                            }
                        }
                    }
                }
                if (generation != mine) return@launchAfter
                on(UpdateEvent.Downloaded)
                verifyAndInstall(app, release, file)
            } catch (e: CancellationException) {
                withContext(NonCancellable + Dispatchers.IO) { if (generation != mine || step == UpdateStep.Idle) files.part.delete() }
            } catch (e: Exception) {
                Log.i(TAG, "update download stopped: $e (${e.cause})")
                val failure = failureOf(e, apk.size).let { if (it == UpdateFailure.Connection && online(app) == false) UpdateFailure.Offline else it }
                if (downloading(mine)) on(UpdateEvent.Fail(failure))
            } finally {
                if (generation == mine) http = null
            }
        }
        tail = job
        return job
    }

    private suspend fun verifyAndInstall(app: Context, release: Release, file: File, hold: Boolean = false) {
        val problem = withContext(Dispatchers.IO) {
            val installed = installedApp(app, Updates.installed(app)) ?: return@withContext UpdateFailure.Signature
            judgeApk(apkFacts(app, file), installed, release.version)
        }
        if (problem != null) {
            withContext(Dispatchers.IO) { files(app).clear() }
            on(UpdateEvent.Fail(problem))
            return
        }
        if (hold || !calm() || hidden) {
            on(UpdateEvent.Hold)
            return
        }
        install(app)
    }

    fun install(context: Context) {
        val current = step
        if (current !is UpdateStep.Checking && current !is UpdateStep.NotInstalled && current !is UpdateStep.Permission) return
        if (!context.packageManager.canRequestPackageInstalls()) {
            on(UpdateEvent.NeedsPermission)
            return
        }
        on(UpdateEvent.Install)
        commit(context.applicationContext, current.release!!)
    }

    fun openSettings(activity: Activity) {
        val current = step as? UpdateStep.Permission ?: return
        val files = files(activity)
        val stamp = if (current.downloaded) runCatching { files.stamp.readText() }.getOrNull() else null
        if (current.downloaded && (stamp == null || releaseOfStamp(stamp)?.version != current.release.version)) {
            on(UpdateEvent.Fail(UpdateFailure.Removed))
            return
        }
        val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + activity.packageName))
        try {
            val now = System.currentTimeMillis()
            if (stamp != null) writeResume(files, now, stamp) else writeAsk(files, now, current.release)
            awaitingSettings = true
            activity.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            awaitingSettings = false
            files.resume.delete()
            files.ask.delete()
            on(UpdateEvent.Fail(UpdateFailure.NoSettings))
        } catch (e: IOException) {
            awaitingSettings = false
            on(UpdateEvent.Fail(UpdateFailure.Save))
        }
    }

    fun resumed(context: Context) {
        val asked = awaitingSettings
        awaitingSettings = false
        if (asked) files(context).run { resume.delete(); ask.delete() }
        if (step !is UpdateStep.Permission) return
        val granted = context.packageManager.canRequestPackageInstalls()
        if (!asked && !granted) return
        on(UpdateEvent.SettingsClosed(granted))
        proceed(context.applicationContext)
    }

    fun atLaunch(context: Context, open: Boolean = false) {
        if (open) {
            fromNotification = true
            reveal()
        }
        if (busy || restoring?.isActive == true) return
        val app = context.applicationContext
        val files = files(app)
        flow = files.flow
        restoring = scope.launch {
            val now = System.currentTimeMillis()
            val (resume, asked, stopped) = withContext(Dispatchers.IO) {
                tidy(app, files, now)
                val resume = readResume(files, now)
                val asked = readAsk(files, now)?.takeIf { isNewer(it.version, Updates.installed(app)) == true }
                val stopped = if (resume != null || asked != null) null else readFlow(files, now)?.let { release ->
                    if (isNewer(release.version, Updates.installed(app)) == true) {
                        readNotice(app, release) ?: release.takeIf { keptFor(files, it) }?.let { UpdateStep.Failed(it, UpdateFailure.Interrupted) }
                    } else null
                }
                if (resume == null && asked == null && stopped == null) files.flow.delete()
                Triple(resume, asked, stopped)
            }
            if (busy) return@launch
            if (resume == null) {
                if (asked != null) restoreAsk(app, asked)
                else when (stopped) {
                    is UpdateStep.Failed -> on(UpdateEvent.Stopped(stopped.release, stopped.failure))
                    is UpdateStep.NotInstalled -> restoreReady(app, files, stopped.release)
                    else -> fromNotification = false
                }
                return@launch
            }
            val release = resume.release
            on(UpdateEvent.Resume(release))
            val checking = step
            if (checking !is UpdateStep.Checking) return@launch
            val ready = withContext(Dispatchers.IO) { cachedApkReady(files, resume).also { if (!it) files.apk.delete() } }
            if (step != checking) return@launch
            if (!ready) {
                on(UpdateEvent.Fail(UpdateFailure.Removed))
                return@launch
            }
            if (app.packageManager.canRequestPackageInstalls()) verifyAndInstall(app, release, files.apk)
            else {
                on(UpdateEvent.NeedsPermission)
                on(UpdateEvent.SettingsClosed(false))
            }
        }
    }

    private suspend fun restoreReady(app: Context, files: UpdateFiles, release: Release) {
        on(UpdateEvent.Resume(release))
        val checking = step
        val ready = withContext(Dispatchers.IO) {
            val stamp = runCatching { files.stamp.readText() }.getOrNull() ?: return@withContext false
            val cached = releaseOfStamp(stamp) ?: return@withContext false
            val sha = cached.apk?.sha256 ?: return@withContext false
            if (release.apk?.sha256?.let { it != sha } == true || files.stampOf(release, sha) != stamp) return@withContext false
            cachedApkReady(files, UpdateResume(cached, stamp))
        }
        if (step !== checking) return
        if (ready) verifyAndInstall(app, release, files.apk, hold = true) else on(UpdateEvent.Fail(UpdateFailure.Removed))
    }

    private fun notice(app: Context) = File(app.noBackupFilesDir, "update-notice.txt")

    fun keepNotice(app: Context, step: UpdateStep) {
        val release = step.release ?: return
        val result = when (step) {
            is UpdateStep.NotInstalled -> listOf(release.version)
            is UpdateStep.Failed -> listOf(release.version, step.failure.message.toString(), step.failure.retry.toString(), step.failure.argument().orEmpty())
            else -> return
        }
        runCatching {
            writeAtomically(notice(app), result.joinToString("\n"))
            writeFlow(files(app), System.currentTimeMillis(), release)
        }
    }

    private fun readNotice(app: Context, release: Release): UpdateStep? {
        val lines = runCatching { notice(app).readText().split('\n') }.getOrNull() ?: return null
        if (lines.firstOrNull() != release.version) return null
        if (lines.size == 1) return UpdateStep.NotInstalled(release, ready = true)
        if (lines.size != 4) return null
        val message = lines[1].toIntOrNull()?.takeIf { runCatching { app.resources.getResourceTypeName(it) }.getOrNull() == "string" } ?: return null
        val retry = lines[2].toBooleanStrictOrNull() ?: return null
        return UpdateStep.Failed(release, SavedUpdateFailure(message, retry, lines[3].ifEmpty { null }))
    }

    private fun clearNotice(app: Context) {
        notice(app).delete()
        UpdateService.clearResult(app)
    }

    private fun restoreAsk(app: Context, release: Release) {
        on(UpdateEvent.Ask(release))
        if (step !is UpdateStep.Permission) return
        on(UpdateEvent.SettingsClosed(app.packageManager.canRequestPackageInstalls()))
        proceed(app)
    }

    private fun tidy(app: Context, files: UpdateFiles, now: Long) {
        val installer = app.packageManager.packageInstaller
        if (session < 0) installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val version = files.version()
        val resuming = files.resume.isFile
        if (!resuming && (version == null || isNewer(version, Updates.installed(app)) != true || files.stale(now))) files.dir.listFiles()?.forEach { it.delete() }
    }

    private fun commit(app: Context, release: Release, plainOnly: Boolean = false) {
        val apk = release.apk ?: return
        plain = plainOnly
        clearNotice(app)
        val mine = ++generation
        val silent = Build.VERSION.SDK_INT >= 31 && calm() && NotificationManagerCompat.from(app).areNotificationsEnabled()
        job = scope.launch {
            try {
                val id = withContext(NonCancellable + Dispatchers.IO) {
                    writeSession(app, files(app).apk, apk.size, apk.sha256 ?: stampSha(files(app)), silent) { generation == mine }.also {
                        if (isSamsung(Build.MANUFACTURER)) tries(app).let { file -> writeTries(file, tryStarted(readTries(file), Updates.installed(app), release.version)) }
                    }
                }
                if (generation != mine || step !is UpdateStep.Installing) {
                    abandon(app, id)
                    if (session == id) session = -1
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.i(TAG, "update session failed: $e")
                if (generation == mine) on(UpdateEvent.Fail(if (e is UpdateProblem) e.failure else failureOf(e, installSpace(apk.size)).takeIf { it is UpdateFailure.Storage } ?: UpdateFailure.InstallFailed))
            }
        }
    }

    private fun stampSha(files: UpdateFiles): String? = runCatching { files.stamp.readLines().getOrNull(2) }.getOrNull()?.takeIf(::isSha256)

    private fun writeSession(app: Context, file: File, size: Long, sha256: String?, silent: Boolean, wanted: () -> Boolean): Int {
        if (!file.isFile) throw UpdateProblem(UpdateFailure.Removed)
        if (sha256 == null || file.length() != size) throw UpdateProblem(UpdateFailure.Checksum)
        claimSpace(installSpace(size), { freeBytes(app) }, { usableBytes(app) }) { allocate(app, it) }
        val installer = app.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(app.packageName)
            setSize(size)
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(if (silent) PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED else PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        }
        val id = installer.createSession(params)
        session = id
        try {
            installer.openSession(id).use { session ->
                val digest = MessageDigest.getInstance("SHA-256")
                file.inputStream().use { input ->
                    session.openWrite("base.apk", 0, size).use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                        }
                        session.fsync(output)
                    }
                }
                if (hex(digest.digest()) != sha256) throw UpdateProblem(UpdateFailure.Checksum)
                val profile = if (plain) null else startProfile(app, file)
                profiled = profile != null
                if (profile != null) session.openWrite("base.dm", 0, profile.size.toLong()).use { it.write(profile); session.fsync(it) }
                if (!wanted()) throw CancellationException("update cancelled")
                val intent = Intent(app, UpdateReceiver::class.java).setAction(ACTION).setPackage(app.packageName)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(app, id, intent, flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            if (session == id) session = -1
            throw e
        }
        return id
    }

    private fun abandon(app: Context, id: Int) {
        if (id >= 0) runCatching { app.packageManager.packageInstaller.abandonSession(id) }
    }

    fun answer(context: Context, id: Int, status: Int, message: String?, prompt: Intent?) {
        Log.i(TAG, "installer answered $status ($message) for session $id")
        if (id != session || step !is UpdateStep.Installing) {
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) abandon(context, id)
            return
        }
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            if (prompt == null) {
                abandon(context, id)
                session = -1
                on(UpdateEvent.Fail(UpdateFailure.NoInstaller))
            } else confirm = prompt
            return
        }
        session = -1
        confirm = null
        val file = tries(context)
        val ended = readTries(file)?.let { tryEnded(it, status, message) }
        writeTries(file, ended)
        val release = (step as UpdateStep.Installing).release
        if (status == PackageInstaller.STATUS_FAILURE_INVALID && profiled) return commit(context, release, plainOnly = true)
        on(UpdateEvent.Answer(status, autoBlocker(Build.MANUFACTURER, ended, status, message)))
    }

    fun confirmShown(context: Context, failed: Boolean) {
        confirm = null
        if (!failed) return
        abandon(context, session)
        session = -1
        on(UpdateEvent.Fail(UpdateFailure.NoInstaller))
    }

    fun cancel(context: Context) {
        val wasDownloading = step is UpdateStep.Downloading || step is UpdateStep.Checking
        if (step is UpdateStep.Installing) tries(context).let { file -> readTries(file)?.let { writeTries(file, it.copy(open = false)) } }
        generation++
        job?.cancel()
        http?.abort()
        http = null
        abandon(context, session)
        session = -1
        confirm = null
        awaitingSettings = false
        Updates.answer = null
        clearNotice(context.applicationContext)
        flow = files(context.applicationContext).flow
        on(UpdateEvent.Cancel)
        if (wasDownloading) {
            val files = files(context.applicationContext)
            tail = scope.launchAfter(tail) { withContext(Dispatchers.IO) { files.part.delete() } }
        }
    }

    fun metered(context: Context): Boolean? = runCatching {
        context.applicationContext.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered
    }.getOrNull()

    fun online(app: Context): Boolean? = runCatching {
        val connectivity = app.getSystemService(ConnectivityManager::class.java)
        connectivity.getNetworkCapabilities(connectivity.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }.getOrNull()

    private fun freeBytes(app: Context): Long = runCatching {
        val storage = app.getSystemService(StorageManager::class.java)
        storage.getAllocatableBytes(storage.getUuidForPath(app.cacheDir))
    }.getOrElse { usableBytes(app) }

    private fun usableBytes(app: Context): Long = app.cacheDir.usableSpace.takeIf { it > 0 } ?: -1L

    private fun allocate(app: Context, bytes: Long) {
        val storage = app.getSystemService(StorageManager::class.java) ?: return
        storage.allocateBytes(storage.getUuidForPath(app.cacheDir), bytes)
    }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val prompt = if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) promptOf(intent) else null
        Updater.answer(context.applicationContext, id, status, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE), prompt)
    }

    private fun promptOf(intent: Intent): Intent? =
        if (typedExtras()) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else ofType(Intent::class.java, legacyExtra(intent))

    @Suppress("DEPRECATION")
    private fun legacyExtra(intent: Intent): Parcelable? = intent.getParcelableExtra(Intent.EXTRA_INTENT)

    @ChecksSdkIntAtLeast(api = TYPED_EXTRAS_SDK)
    private fun typedExtras() = typedExtrasWork(Build.VERSION.SDK_INT)
}

internal const val TYPED_EXTRAS_SDK = 34

internal fun typedExtrasWork(sdk: Int) = sdk >= TYPED_EXTRAS_SDK

internal fun <T : Any> ofType(kind: Class<T>, value: Any?): T? = if (kind.isInstance(value)) kind.cast(value) else null
