package android.os

object Build {
    object VERSION { @JvmField val SDK_INT = 36; @JvmField val RELEASE = System.getProperty("os.version") ?: "iOS"; @JvmField val MEDIA_PERFORMANCE_CLASS = 0 }
    object VERSION_CODES { const val O = 26; const val P = 28; const val Q = 29; const val R = 30; const val S = 31; const val TIRAMISU = 33; const val UPSIDE_DOWN_CAKE = 34; const val VANILLA_ICE_CREAM = 35 }
    @JvmField val MANUFACTURER = "Apple"
    @JvmField val MODEL = System.getProperty("os.name") ?: "Desktop"
    @JvmField val BRAND = "Apple"
    @JvmField val DEVICE = "desktop"
    @JvmField val HARDWARE = System.getProperty("os.arch") ?: ""
    @JvmField val FINGERPRINT = "desktop/" + (System.getProperty("os.name") ?: "") + "/" + (System.getProperty("os.version") ?: "")
    @JvmField val SOC_MODEL = System.getProperty("os.arch") ?: ""
    @JvmField val SUPPORTED_ABIS = arrayOf(System.getProperty("os.arch") ?: "")
    @JvmField val SUPPORTED_64_BIT_ABIS = SUPPORTED_ABIS
}

object SystemClock {
    @JvmStatic fun elapsedRealtime(): Long = System.nanoTime() / 1_000_000
    @JvmStatic fun uptimeMillis(): Long = System.nanoTime() / 1_000_000
    @JvmStatic fun elapsedRealtimeNanos(): Long = System.nanoTime()
    @JvmStatic fun sleep(ms: Long) = Thread.sleep(ms)
}

class Looper private constructor(val main: Boolean, internal val worker: java.util.concurrent.ScheduledExecutorService? = null) {
    companion object {
        private val mainLooper = Looper(true)
        private val other = Looper(false)
        val otherTimer by lazy { java.util.concurrent.Executors.newSingleThreadScheduledExecutor { Thread(it, "handler").apply { isDaemon = true } } }
        @JvmStatic fun getMainLooper() = mainLooper
        @JvmStatic fun myLooper(): Looper? = if (app.absentmotion.ios.Main.isMain) mainLooper else other
        @JvmStatic fun prepare() {}
        @JvmStatic fun loop() {}
        fun worker(name: String) = Looper(false, java.util.concurrent.Executors.newSingleThreadScheduledExecutor { Thread(it, name).apply { isDaemon = true } })
    }
    val thread: Thread? get() = null
    fun quitSafely() { worker?.shutdown() }
    fun quit() { worker?.shutdownNow() }
}

open class Handler(private val looper: Looper = Looper.getMainLooper()) {
    private val timer by lazy { looper.worker ?: if (looper.main) mainTimer else Looper.otherTimer }
    private class Post { var future: java.util.concurrent.Future<*>? = null; var fired = false }
    private val pending = HashMap<Runnable, ArrayList<Post>>()
    private fun run(r: Runnable) { if (looper.main) app.absentmotion.ios.Main.post { r.run() } else r.run() }
    private fun fire(r: Runnable, post: Post) = synchronized(pending) {
        post.fired = true
        pending[r]?.let { if (it.remove(post) && it.isEmpty()) pending.remove(r) }
    }
    fun post(r: Runnable): Boolean = postDelayed(r, 0)
    fun postDelayed(r: Runnable, delay: Long): Boolean {
        val post = Post()
        val f = try { timer.schedule({ fire(r, post); run(r) }, delay.coerceAtLeast(0), java.util.concurrent.TimeUnit.MILLISECONDS) }
            catch (_: java.util.concurrent.RejectedExecutionException) { return false }
        synchronized(pending) { if (!post.fired) pending.getOrPut(r) { ArrayList() }.add(post.also { it.future = f }) }
        return true
    }
    fun removeCallbacks(r: Runnable) { synchronized(pending) { pending.remove(r) }?.forEach { it.future?.cancel(false) } }
    fun removeCallbacksAndMessages(token: Any?) { synchronized(pending) { pending.values.flatten().also { pending.clear() } }.forEach { it.future?.cancel(false) } }
    fun getLooper() = looper

    private companion object {
        val mainTimer: java.util.concurrent.ScheduledExecutorService by lazy { java.util.concurrent.Executors.newSingleThreadScheduledExecutor { Thread(it, "main-handler").apply { isDaemon = true } } }
    }
}

class HandlerThread(name: String) : Thread(name) {
    val looper: Looper = Looper.worker(name)
    fun quitSafely(): Boolean = true.also { looper.quitSafely() }
    fun quit(): Boolean = true.also { looper.quit() }
}

object Binder {
    @JvmStatic fun flushPendingCommands() {}
}

@kotlin.native.ObjCName("DroidProcess") object Process {
    const val THREAD_PRIORITY_DISPLAY = -4
    const val THREAD_PRIORITY_URGENT_AUDIO = -19
    const val THREAD_PRIORITY_BACKGROUND = 10
    const val THREAD_PRIORITY_AUDIO = -16
    @JvmStatic fun setThreadPriority(p: Int) {}
    @JvmStatic fun myPid() = platform.posix.getpid()
    @JvmStatic fun is64Bit() = true
}

class Bundle {
    private val values = HashMap<String, Any?>()
    fun getFloat(key: String, default: Float = 0f): Float = values[key] as? Float ?: default
    fun putFloat(key: String, value: Float) { values[key] = value }
    fun getString(key: String): String? = values[key] as? String
    fun putString(key: String, value: String?) { values[key] = value }
    fun getInt(key: String, default: Int = 0): Int = values[key] as? Int ?: default
    fun putInt(key: String, value: Int) { values[key] = value }
    fun containsKey(key: String) = values.containsKey(key)
}
