package app.absentmotion.engine

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.Process
import app.absentmotion.BuildConfig
import java.io.File

internal object VulkanProbe {
    private const val TRYING = "trying"
    private const val OK = "ok"
    private const val MAX_ATTEMPTS = 3

    private fun file(context: Context) = File(context.filesDir, "vulkan_probe_${BuildConfig.VERSION_CODE}.txt")

    private fun read(context: Context): String? = runCatching { file(context).readLines() }.getOrNull()
        ?.takeIf { it.size == 2 && it[0] == Build.FINGERPRINT }?.get(1)

    internal fun attemptsOf(state: String?): Int = when {
        state == null -> 0
        state == TRYING -> 1
        state.startsWith("$TRYING:") -> state.substringAfter(':').toIntOrNull()?.coerceAtLeast(1) ?: MAX_ATTEMPTS
        else -> MAX_ATTEMPTS
    }

    internal fun canRetry(state: String?, crashed: Boolean, canInspectExit: Boolean): Boolean = when {
        state == null -> true
        state != TRYING && !state.startsWith("$TRYING:") -> false
        !canInspectExit || crashed -> false
        else -> attemptsOf(state) < MAX_ATTEMPTS
    }

    private fun probeCrashed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 30) return true
        val am = context.getSystemService(android.app.ActivityManager::class.java) ?: return true
        val last = runCatching {
            am.getHistoricalProcessExitReasons(context.packageName, 0, 10)
                .firstOrNull { it.processName.endsWith(":vulkanprobe") }
        }.getOrNull() ?: return false
        return last.reason == android.app.ApplicationExitInfo.REASON_CRASH ||
            last.reason == android.app.ApplicationExitInfo.REASON_CRASH_NATIVE ||
            last.reason == android.app.ApplicationExitInfo.REASON_ANR
    }

    private fun shouldRun(context: Context): Boolean {
        val state = read(context)
        if (state == null) return true
        if (state != TRYING && !state.startsWith("$TRYING:")) return false
        val canInspect = Build.VERSION.SDK_INT >= 30
        return canRetry(state, if (canInspect) probeCrashed(context) else true, canInspect)
    }

    private fun proven(context: Context): Boolean = read(context) == OK

    fun whenProven(context: Context, onProven: () -> Unit) {
        if (proven(context)) return onProven()
        if (!shouldRun(context)) return
        if (runCatching { context.startService(Intent(context, VulkanProbeService::class.java)) }.isFailure) return
        Thread({
            repeat(60) {
                Thread.sleep(500)
                if (proven(context)) return@Thread onProven()
            }
        }, "vulkan-proof").apply { isDaemon = true }.start()
    }

    internal fun run(context: Context) {
        val out = file(context)
        if (!shouldRun(context)) return
        val nextAttempt = attemptsOf(read(context)) + 1
        out.writeText("${Build.FINGERPRINT}\n$TRYING:$nextAttempt")
        val good = runCatching {
            if (GpuCheck.vulkanRisky(NativeEngine.vulkanDevice())) false
            else NativeEngine(NativeEngine.Backend.GRAPHITE).use { engine -> !engine.openGl && GpuCheck.render(engine) == true }
        }.getOrDefault(false)
        out.writeText("${Build.FINGERPRINT}\n${if (good) OK else "bad"}")
    }
}

class VulkanProbeService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Thread({
            runCatching { VulkanProbe.run(applicationContext) }
            stopSelf(startId)
            Process.killProcess(Process.myPid())
        }, "vulkan-probe").start()
        return START_NOT_STICKY
    }
}
