package app.absentmotion.engine

import app.absentmotion.pc.engine.DesktopNative

object GpuGuard {
    fun switch(on: Boolean) {}

    fun started() {}

    private val lock = platform.Foundation.NSLock()
    @Volatile private var processorOnly = false
    val noGpu: Boolean get() = processorOnly

    fun create(processor: Boolean): Long {
        lock.lock()
        try {
            DesktopNative.useSoftware(processor || processorOnly)
            try { return DesktopNative.create() } finally { if (processor) DesktopNative.useSoftware(processorOnly) }
        } finally {
            lock.unlock()
        }
    }

    fun useProcessor(on: Boolean) {
        lock.lock()
        try {
            processorOnly = on
            DesktopNative.useSoftware(on)
        } finally {
            lock.unlock()
        }
    }
}
