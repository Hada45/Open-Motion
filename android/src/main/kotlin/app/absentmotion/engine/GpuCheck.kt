package app.absentmotion.engine

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.util.Log
import app.absentmotion.BuildConfig

internal class GpuCheck(private val context: Context) {
    private val prefs = context.getSharedPreferences("gpu_check", Context.MODE_PRIVATE)
    private var backend: String? = null
    private var away = false
    private val shown = HashSet<Activity>()
    private val app = context.applicationContext as? Application
    private val watcher = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityStarted(activity: Activity) { shown += activity; seen(away = false) }
        override fun onActivityStopped(activity: Activity) { shown -= activity; if (shown.isEmpty() && !activity.isChangingConfigurations) seen(away = true) }
        override fun onActivityCreated(activity: Activity, state: Bundle?) {}
        override fun onActivityResumed(activity: Activity) {}
        override fun onActivityPaused(activity: Activity) {}
        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}
        override fun onActivityDestroyed(activity: Activity) {}
    }

    init {
        app?.registerActivityLifecycleCallbacks(watcher)
        clearOnCrash(prefs)
    }

    private fun key(gl: Boolean) = "${Build.FINGERPRINT}|${BuildConfig.VERSION_CODE}|${name(gl)}"

    fun state(gl: Boolean): String? = prefs.getString(key(gl), null)

    fun knownBad(gl: Boolean): Boolean = bad(state(gl))

    fun recover(riskyVulkan: () -> Boolean = { false }) {
        val record = prefs.getString(TRYING, null) ?: return
        val pid = record.substringBefore(':').toIntOrNull()
        if (pid == Process.myPid()) return
        val (badGl, strike) = judge(record, pid?.let(::exitReason), prefs.getString(STRIKE, null), riskyVulkan)
        val edit = prefs.edit().remove(TRYING)
        if (strike == null) edit.remove(STRIKE) else edit.putString(STRIKE, strike)
        badGl?.let { gl ->
            edit.putString(key(gl), CRASHED)
            Log.w("AMEngine", "the app closed while ${if (gl) "OpenGL" else "Vulkan"} was starting, so it is skipped from now on")
        }
        edit.commit()
    }

    @Synchronized fun trying(gl: Boolean) {
        backend = name(gl)
        write()
    }

    @Synchronized fun keep(gl: Boolean) {
        if (backend == null) trying(gl)
    }

    @Synchronized fun pause(): Boolean {
        if (backend == null) return false
        backend = null
        prefs.edit().remove(TRYING).apply()
        return true
    }

    @Synchronized fun survived() {
        if (backend == null) return
        backend = null
        prefs.edit().remove(TRYING).remove(STRIKE).apply()
    }

    fun close() {
        app?.unregisterActivityLifecycleCallbacks(watcher)
        survived()
    }

    @Synchronized private fun seen(away: Boolean) {
        if (this.away == away) return
        this.away = away
        if (backend != null) write()
    }

    private fun write() { prefs.edit().putString(TRYING, "${Process.myPid()}:$backend${if (away) AWAY else ""}").commit() }

    private fun exitReason(pid: Int): Int? = if (Build.VERSION.SDK_INT < 30) null else runCatching {
        context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(context.packageName, pid, 1).firstOrNull()?.reason
    }.getOrNull()

    fun drawsRight(engine: NativeEngine): Boolean {
        val gl = engine.openGl
        prefs.getString(key(gl), null)?.let { return it == "ok" }
        val good = EngineDebug.failCheck?.let { it != (if (gl) "gl" else "vk") } ?: render(engine) ?: return true
        prefs.edit().putString(key(gl), if (good) "ok" else "bad").apply()
        if (!good) Log.w("AMEngine", "the ${if (gl) "OpenGL" else "Vulkan"} check picture came out wrong")
        return good
    }

    internal data class Judged(val badGl: Boolean?, val strike: String?)

    companion object {
        private val TRYING = "trying.${BuildConfig.VERSION_CODE}"
        private val STRIKE = "strike.${BuildConfig.VERSION_CODE}"
        internal const val CRASHED = "crashed"
        private const val AWAY = "~"
        private val crashHandler = java.util.concurrent.atomic.AtomicBoolean()

        private fun name(gl: Boolean) = if (gl) "gl" else "vk"

        internal fun render(engine: NativeEngine): Boolean? = try {
            engine.setScene(CheckPicture.SCENE)
            engine.setPicture(CheckPicture.URI, quad())
            engine.previewStill(0.0, CheckPicture.SIZE, CheckPicture.SIZE, false)?.let { small ->
                engine.setScene(CheckPicture.ROUNDS)
                CheckPicture.matches(small) && engine.previewStill(0.0, CheckPicture.WIDE, CheckPicture.WIDE, false)?.let(CheckPicture::roundsMatch) != false
            }
        } catch (e: Exception) {
            Log.w("AMEngine", "GPU check could not run", e)
            null
        } finally {
            runCatching { engine.setPicture(CheckPicture.URI, null) }
            runCatching { engine.setScene(CheckPicture.EMPTY) }
        }

        private fun quad() = CheckPicture.SIZE.let { Bitmap.createBitmap(CheckPicture.quad(), it, it, Bitmap.Config.ARGB_8888) }

        private fun clearOnCrash(prefs: SharedPreferences) {
            if (!crashHandler.compareAndSet(false, true)) return
            val previous = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { thread, error ->
                runCatching { if (prefs.getString(TRYING, null)?.substringBefore(':') == "${Process.myPid()}") prefs.edit().remove(TRYING).commit() }
                previous?.uncaughtException(thread, error)
            }
        }

        private fun bad(state: String?) = state == "bad" || state == CRASHED

        internal const val BOTH_CLOSED = "Vulkan closed the app while starting; OpenGL: closed the app while starting"

        internal fun startOrder(preferGl: Boolean, gl: String?, vk: String?, risky: () -> Boolean): List<Boolean> {
            if (gl == CRASHED && vk == CRASHED) return emptyList()
            val glFirst = gl != CRASHED && (preferGl || vk == CRASHED || if (bad(gl) == bad(vk)) risky() else bad(vk))
            return if ((if (glFirst) vk else gl) == CRASHED) listOf(glFirst) else listOf(glFirst, !glFirst)
        }

        internal fun judge(record: String, reason: Int?, strike: String?, riskyVulkan: () -> Boolean = { false }): Judged {
            val backend = record.substringAfter(':', "")
            if (record.substringBefore(':').toIntOrNull() == null || backend.endsWith(AWAY) || backend.isEmpty()) return Judged(null, null)
            return when (reason) {
                ApplicationExitInfo.REASON_CRASH_NATIVE -> if (backend == "gl" && strike != backend && riskyVulkan()) Judged(null, backend) else Judged(backend == "gl", null)
                null, ApplicationExitInfo.REASON_ANR -> if (strike == backend) Judged(backend == "gl", null) else Judged(null, backend)
                else -> Judged(null, null)
            }
        }

        private const val ARM = 0x13B5
        private const val IMAGINATION = 0x1010
        private const val QUALCOMM = 0x5143
        private val GlitchyAdreno = Regex("""Adreno\s*(?:\(TM\)\s*)?(?:610|735)\b""")
        private val SlowMali = Regex("""^Mali-(G31|G51|G52|T\d+)\b""")
        private val NewPowerVr = Regex("""^PowerVR [D-Z]-Series""")

        internal fun vulkanRisky(device: String?): Boolean {
            val vendor = device?.substringBefore('\t')?.toIntOrNull() ?: return false
            val name = device.substringAfter('\t')
            return when (vendor) {
                ARM -> SlowMali.containsMatchIn(name)
                IMAGINATION -> !NewPowerVr.containsMatchIn(name)
                QUALCOMM -> GlitchyAdreno.containsMatchIn(name)
                else -> false
            }
        }
    }
}
