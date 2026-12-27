package app.absentmotion.library

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

object StallWatch {
    private const val STUCK_MS = 2_500L
    private const val WORKED_TICKS = 50L
    private var started = false

    internal class Pulse(val state: Char, val ticks: Long)

    internal fun pulse(stat: String): Pulse {
        val fields = stat.substringAfterLast(") ").split(' ')
        return Pulse(fields[0].first(), fields[11].toLong() + fields[12].toLong())
    }

    internal fun starved(before: Pulse?, now: Pulse?) = before != null && now != null && now.state in "RD" && now.ticks - before.ticks < WORKED_TICKS

    private fun mainPulse() = runCatching { pulse(File("/proc/self/task/${android.os.Process.myPid()}/stat").readText()) }.getOrNull()

    fun start(context: Context) {
        if (started) return
        started = true
        val out = File(context.applicationContext.filesDir, "crashlogs/stall.txt")
        val main = Handler(Looper.getMainLooper())
        Thread({
            while (true) {
                val answered = AtomicBoolean(false)
                val before = mainPulse()
                main.post { answered.set(true) }
                Thread.sleep(STUCK_MS)
                if (answered.get()) continue
                if (starved(before, mainPulse())) {
                    while (!answered.get()) Thread.sleep(250)
                    continue
                }
                val stack = Looper.getMainLooper().thread.stackTrace.take(48).joinToString("\n") { "  at $it" }
                runCatching {
                    out.parentFile?.mkdirs()
                    out.writeText("${System.currentTimeMillis()}\nThe screen was stuck for over ${STUCK_MS / 1000.0} s here:\n$stack\n")
                }
                while (!answered.get()) Thread.sleep(250)
            }
        }, "am-stall-watch").apply { isDaemon = true; priority = Thread.MIN_PRIORITY; start() }
    }
}
