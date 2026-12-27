@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.experimental.ExperimentalNativeApi::class, kotlinx.cinterop.BetaInteropApi::class, kotlin.native.runtime.NativeRuntimeApi::class)

package kotlin

import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.alloc
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.ulp
import kotlin.native.identityHashCode
import platform.Foundation.NSCondition
import platform.Foundation.NSDate
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSLock
import platform.Foundation.NSProcessInfo
import platform.Foundation.NSRecursiveLock
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSThread
import platform.Foundation.timeIntervalSince1970
import platform.posix.CLOCK_UPTIME_RAW
import platform.posix.clock_gettime_nsec_np
import platform.posix.pthread_attr_destroy
import platform.posix.pthread_attr_init
import platform.posix.pthread_attr_setstacksize
import platform.posix.pthread_attr_t
import platform.posix.pthread_create
import platform.posix.pthread_detach
import platform.posix.pthread_tVar

private class JvmMonitor(owner: Any) {
    val owner = kotlin.native.ref.WeakReference(owner)
    val lock = NSRecursiveLock()
}

private val jvmMonitors = HashMap<Int, MutableList<JvmMonitor>>()
private val jvmMonitorsGuard = NSLock()
private var jvmMonitorsSweepAt = 4096

fun jvmMonitor(lock: Any): NSRecursiveLock {
    val hash = lock.identityHashCode()
    jvmMonitorsGuard.lock()
    try {
        jvmMonitors[hash]?.firstOrNull { it.owner.value === lock }?.let { return it.lock }
        if (jvmMonitors.size >= jvmMonitorsSweepAt) {
            jvmMonitors.values.forEach { same -> same.removeAll { it.owner.value == null } }
            jvmMonitors.values.removeAll { it.isEmpty() }
            jvmMonitorsSweepAt = maxOf(4096, jvmMonitors.size * 2)
        }
        val same = jvmMonitors.getOrPut(hash) { ArrayList(1) }
        same.removeAll { it.owner.value == null }
        return JvmMonitor(lock).also { same += it }.lock
    } finally {
        jvmMonitorsGuard.unlock()
    }
}

inline fun <R> synchronized(lock: Any, block: () -> R): R {
    val monitor = jvmMonitor(lock)
    monitor.lock()
    try {
        return block()
    } finally {
        monitor.unlock()
    }
}

fun interface Runnable {
    fun run()
}

open class InterruptedException(message: String? = null) : Exception(message)
open class SecurityException(message: String? = null, cause: Throwable? = null) : RuntimeException(message, cause)
open class LinkageError(message: String? = null) : Error(message)
open class UnsatisfiedLinkError(message: String? = null) : LinkageError(message)
open class CloneNotSupportedException(message: String? = null) : Exception(message)

@kotlin.native.concurrent.ThreadLocal
private var currentJvmThread: Thread? = null

open class ThreadGroup(val name: String)

open class Thread(private val target: Runnable? = null, var name: String = "Thread-" + nextThreadId()) : Runnable {
    constructor(name: String) : this(null, name)
    constructor(block: () -> Unit) : this(Runnable(block))
    constructor(group: ThreadGroup?, target: Runnable?, name: String, stackSize: Long) : this(target, name) {
        this.stackSize = stackSize
    }

    private var stackSize = 0L

    var isDaemon: Boolean = false
    var priority: Int = NORM_PRIORITY
    var uncaughtExceptionHandler: UncaughtExceptionHandler? = null
    private val state = NSCondition()
    private val sleepCond = NSCondition()
    private var waitingOn: NSCondition? = null
    private var started = false
    private var finished = false
    @Volatile private var interruptedFlag = false

    val isInterrupted: Boolean get() = interruptedFlag
    val isAlive: Boolean get() = started && !finished
    val id: Long = 0

    fun interrupt() {
        interruptedFlag = true
        sleepCond.lock()
        sleepCond.broadcast()
        sleepCond.unlock()
        WaitLock.lock()
        val cond = waitingOn
        WaitLock.unlock()
        if (cond != null) {
            cond.lock()
            cond.broadcast()
            cond.unlock()
        }
    }

    override fun run() {
        target?.run()
    }

    fun start() {
        check(!started) { "Thread already started" }
        started = true
        val ref = StableRef.create(this)
        memScoped {
            val handle = alloc<pthread_tVar>()
            val attr = alloc<pthread_attr_t>()
            pthread_attr_init(attr.ptr)
            if (stackSize > 0) pthread_attr_setstacksize(attr.ptr, ((stackSize + 16383) / 16384 * 16384).convert())
            val code = pthread_create(handle.ptr, attr.ptr, staticCFunction { arg: COpaquePointer? ->
                val stable = arg!!.asStableRef<Thread>()
                val thread = stable.get()
                stable.dispose()
                thread.runHere()
                null
            }, ref.asCPointer())
            pthread_attr_destroy(attr.ptr)
            if (code != 0) {
                ref.dispose()
                throw IllegalStateException("pthread_create failed: $code")
            }
            pthread_detach(handle.value)
        }
    }

    private fun runHere() {
        currentJvmThread = this
        try {
            kotlinx.cinterop.autoreleasepool { run() }
        } catch (e: Throwable) {
            (uncaughtExceptionHandler ?: defaultHandler)?.uncaughtException(this, e) ?: e.printStackTrace()
        } finally {
            state.lock()
            finished = true
            state.broadcast()
            state.unlock()
        }
    }

    fun join() {
        val me = currentThread()
        WaitLock.lock()
        me.waitingOn = state
        WaitLock.unlock()
        try {
            state.lock()
            try {
                while (started && !finished) {
                    if (me.interruptedFlag) { me.interruptedFlag = false; throw InterruptedException() }
                    state.wait()
                }
                if (me.interruptedFlag) { me.interruptedFlag = false; throw InterruptedException() }
            } finally {
                state.unlock()
            }
        } finally {
            WaitLock.lock()
            me.waitingOn = null
            WaitLock.unlock()
        }
    }

    fun join(millis: Long) {
        if (millis <= 0) return join()
        val me = currentThread()
        val until = NSDate(timeIntervalSinceReferenceDate = NSDate().timeIntervalSinceReferenceDate + millis / 1000.0)
        WaitLock.lock()
        me.waitingOn = state
        WaitLock.unlock()
        try {
            state.lock()
            try {
                while (started && !finished) {
                    if (me.interruptedFlag) { me.interruptedFlag = false; throw InterruptedException() }
                    if (!state.waitUntilDate(until)) break
                }
                if (me.interruptedFlag) { me.interruptedFlag = false; throw InterruptedException() }
            } finally {
                state.unlock()
            }
        } finally {
            WaitLock.lock()
            me.waitingOn = null
            WaitLock.unlock()
        }
    }

    fun interface UncaughtExceptionHandler {
        fun uncaughtException(thread: Thread, error: Throwable)
    }

    companion object {
        const val MIN_PRIORITY = 1
        const val NORM_PRIORITY = 5
        const val MAX_PRIORITY = 10
        private val WaitLock = NSCondition()
        private var counter = 0
        private var defaultHandler: UncaughtExceptionHandler? = null
        private fun nextThreadId(): Int = synchronized(this) { counter++ }

        fun currentThread(): Thread = currentJvmThread ?: Thread(null, if (NSThread.isMainThread) "main" else "native").also {
            it.started = true
            currentJvmThread = it
        }

        fun sleep(millis: Long) {
            val me = currentThread()
            if (me.interruptedFlag) { me.interruptedFlag = false; throw InterruptedException() }
            if (millis <= 0) return
            val until = NSDate(timeIntervalSinceReferenceDate = NSDate().timeIntervalSinceReferenceDate + millis / 1000.0)
            me.sleepCond.lock()
            try {
                while (!me.interruptedFlag && me.sleepCond.waitUntilDate(until)) Unit
                if (me.interruptedFlag) { me.interruptedFlag = false; throw InterruptedException() }
            } finally {
                me.sleepCond.unlock()
            }
        }

        fun sleep(millis: Long, nanos: Int) = sleep(millis + if (nanos > 0) 1 else 0)

        fun interrupted(): Boolean {
            val t = currentThread()
            val was = t.interruptedFlag
            t.interruptedFlag = false
            return was
        }

        fun yield() = NSThread.sleepForTimeInterval(0.0)
        fun onSpinWait() = Unit
        fun setDefaultUncaughtExceptionHandler(handler: UncaughtExceptionHandler?) {
            defaultHandler = handler
        }

        fun getDefaultUncaughtExceptionHandler(): UncaughtExceptionHandler? = defaultHandler
    }
}

object System {
    private val properties = mutableMapOf(
        "os.name" to "iOS",
        "os.arch" to "aarch64",
        "os.version" to NSProcessInfo.processInfo.operatingSystemVersionString,
        "user.home" to NSHomeDirectory(),
        "user.dir" to NSHomeDirectory(),
        "java.io.tmpdir" to NSTemporaryDirectory(),
        "line.separator" to "\n",
        "file.separator" to "/",
    )

    fun nanoTime(): Long = clock_gettime_nsec_np(CLOCK_UPTIME_RAW.convert()).toLong()
    fun currentTimeMillis(): Long = (NSDate().timeIntervalSince1970 * 1000.0).toLong()
    fun getProperty(key: String): String? = synchronized(properties) { properties[key] }
    fun getProperty(key: String, fallback: String): String = getProperty(key) ?: fallback
    fun setProperty(key: String, value: String): String? = synchronized(properties) { properties.put(key, value) }
    fun clearProperty(key: String): String? = synchronized(properties) { properties.remove(key) }
    fun getenv(name: String): String? = platform.posix.getenv(name)?.toKString()
    fun getenv(): Map<String, String> = NSProcessInfo.processInfo.environment.entries.associate { it.key.toString() to it.value.toString() }
    fun lineSeparator(): String = "\n"
    fun identityHashCode(value: Any?): Int = value.identityHashCode()
    fun loadLibrary(name: String) = Unit
    fun load(path: String) = Unit
    fun gc() = kotlin.native.runtime.GC.schedule()
    fun exit(status: Int): Nothing {
        platform.posix.exit(status)
        throw IllegalStateException()
    }

    fun arraycopy(src: Any, srcPos: Int, dest: Any, destPos: Int, length: Int) {
        when (src) {
            is ByteArray -> src.copyInto(dest as ByteArray, destPos, srcPos, srcPos + length)
            is ShortArray -> src.copyInto(dest as ShortArray, destPos, srcPos, srcPos + length)
            is IntArray -> src.copyInto(dest as IntArray, destPos, srcPos, srcPos + length)
            is LongArray -> src.copyInto(dest as LongArray, destPos, srcPos, srcPos + length)
            is FloatArray -> src.copyInto(dest as FloatArray, destPos, srcPos, srcPos + length)
            is DoubleArray -> src.copyInto(dest as DoubleArray, destPos, srcPos, srcPos + length)
            is CharArray -> src.copyInto(dest as CharArray, destPos, srcPos, srcPos + length)
            is BooleanArray -> src.copyInto(dest as BooleanArray, destPos, srcPos, srcPos + length)
            is Array<*> -> {
                @Suppress("UNCHECKED_CAST")
                (src as Array<Any?>).copyInto(dest as Array<Any?>, destPos, srcPos, srcPos + length)
            }
            else -> throw IllegalArgumentException("arraycopy: ${src::class}")
        }
    }
}

class Runtime private constructor() {
    fun maxMemory(): Long {
        val used = app.absentmotion.ios.engine.am_jni_mem_used().coerceAtLeast(0L)
        val avail = app.absentmotion.ios.engine.am_jni_mem_avail()
        return if (avail > 0L) used + avail else (NSProcessInfo.processInfo.physicalMemory.toLong() / 2).coerceAtLeast(used)
    }
    fun totalMemory(): Long = maxMemory()
    fun freeMemory(): Long {
        val used = app.absentmotion.ios.engine.am_jni_mem_used().coerceAtLeast(0L)
        val avail = app.absentmotion.ios.engine.am_jni_mem_avail()
        return if (avail > 0L) avail else ((NSProcessInfo.processInfo.physicalMemory.toLong() / 2).coerceAtLeast(used) - used).coerceAtLeast(0L)
    }
    fun availableProcessors(): Int = NSProcessInfo.processInfo.activeProcessorCount.toInt()
    fun gc() = System.gc()

    companion object {
        private val instance = Runtime()
        fun getRuntime(): Runtime = instance
    }
}

object Math {
    const val PI: Double = kotlin.math.PI
    const val E: Double = kotlin.math.E
    fun round(value: Double): Long = kotlin.math.floor(value + 0.5).toLong()
    fun round(value: Float): Int = kotlin.math.floor(value + 0.5f).toInt()
    fun toRadians(degrees: Double): Double = degrees / 180.0 * PI
    fun toDegrees(radians: Double): Double = radians * 180.0 / PI
    fun floorMod(x: Int, y: Int): Int = x.mod(y)
    fun floorMod(x: Long, y: Long): Long = x.mod(y)
    fun floorMod(x: Long, y: Int): Int = x.mod(y)
    fun floorDiv(x: Int, y: Int): Int = x.floorDiv(y)
    fun floorDiv(x: Long, y: Long): Long = x.floorDiv(y)
    fun ulp(value: Double): Double = kotlin.math.abs(value).ulp
    fun ulp(value: Float): Float = kotlin.math.abs(value).ulp
    fun cos(value: Double): Double = kotlin.math.cos(value)
    fun sin(value: Double): Double = kotlin.math.sin(value)
    fun tan(value: Double): Double = kotlin.math.tan(value)
    fun atan2(y: Double, x: Double): Double = kotlin.math.atan2(y, x)
    fun sqrt(value: Double): Double = kotlin.math.sqrt(value)
    fun cbrt(value: Double): Double = kotlin.math.cbrt(value)
    fun pow(a: Double, b: Double): Double = a.pow(b)
    fun exp(value: Double): Double = kotlin.math.exp(value)
    fun log(value: Double): Double = kotlin.math.ln(value)
    fun log10(value: Double): Double = kotlin.math.log10(value)
    fun floor(value: Double): Double = kotlin.math.floor(value)
    fun ceil(value: Double): Double = kotlin.math.ceil(value)
    fun rint(value: Double): Double = kotlin.math.round(value)
    fun signum(value: Double): Double = kotlin.math.sign(value)
    fun signum(value: Float): Float = kotlin.math.sign(value)
    fun hypot(x: Double, y: Double): Double = kotlin.math.hypot(x, y)
    fun abs(value: Int): Int = kotlin.math.abs(value)
    fun abs(value: Long): Long = kotlin.math.abs(value)
    fun abs(value: Float): Float = kotlin.math.abs(value)
    fun abs(value: Double): Double = kotlin.math.abs(value)
    fun max(a: Int, b: Int): Int = kotlin.math.max(a, b)
    fun max(a: Long, b: Long): Long = kotlin.math.max(a, b)
    fun max(a: Float, b: Float): Float = kotlin.math.max(a, b)
    fun max(a: Double, b: Double): Double = kotlin.math.max(a, b)
    fun min(a: Int, b: Int): Int = kotlin.math.min(a, b)
    fun min(a: Long, b: Long): Long = kotlin.math.min(a, b)
    fun min(a: Float, b: Float): Float = kotlin.math.min(a, b)
    fun min(a: Double, b: Double): Double = kotlin.math.min(a, b)
    fun clamp(value: Long, min: Int, max: Int): Int = value.coerceIn(min.toLong(), max.toLong()).toInt()
    fun clamp(value: Double, min: Double, max: Double): Double = value.coerceIn(min, max)
    fun clamp(value: Float, min: Float, max: Float): Float = value.coerceIn(min, max)
}

object Integer {
    const val MAX_VALUE: Int = Int.MAX_VALUE
    const val MIN_VALUE: Int = Int.MIN_VALUE
    const val SIZE: Int = 32
    const val BYTES: Int = 4
    fun toHexString(value: Int): String = value.toUInt().toString(16)
    fun toBinaryString(value: Int): String = value.toUInt().toString(2)
    fun toString(value: Int, radix: Int = 10): String = value.toString(radix)
    fun parseInt(text: String, radix: Int = 10): Int = text.toInt(radix)
    fun valueOf(value: Int): Int = value
    fun valueOf(text: String): Int = text.toInt()
    fun numberOfLeadingZeros(value: Int): Int = value.countLeadingZeroBits()
    fun numberOfTrailingZeros(value: Int): Int = value.countTrailingZeroBits()
    fun bitCount(value: Int): Int = value.countOneBits()
    fun highestOneBit(value: Int): Int = value.takeHighestOneBit()
    fun lowestOneBit(value: Int): Int = value.takeLowestOneBit()
    fun reverseBytes(value: Int): Int = ((value and 0xff) shl 24) or ((value and 0xff00) shl 8) or ((value ushr 8) and 0xff00) or (value ushr 24)
    fun signum(value: Int): Int = value.sign
    fun compare(a: Int, b: Int): Int = a.compareTo(b)
    fun min(a: Int, b: Int): Int = kotlin.math.min(a, b)
    fun max(a: Int, b: Int): Int = kotlin.math.max(a, b)
    fun sum(a: Int, b: Int): Int = a + b
}

@kotlin.native.ObjCName("JavaCharacter") object Character {
    const val MIN_RADIX: Int = 2
    const val MAX_RADIX: Int = 36
    const val LINE_SEPARATOR: Byte = 13
    const val PARAGRAPH_SEPARATOR: Byte = 14
    const val FORMAT: Byte = 16
    private val types = "Cn Lu Ll Lt Lm Lo Mn Me Mc Nd Nl No Zs Zl Zp Cc Cf -- Co Cs Pd Ps Pe Pc Po Sm Sc Sk So Pi Pf".split(' ')
    fun getType(char: Char): Int = types.indexOf(char.category.code).coerceAtLeast(0)
    fun digit(char: Char, radix: Int): Int = char.digitToIntOrNull(radix) ?: -1
    fun digit(codePoint: Int, radix: Int): Int = if (codePoint in 0..0xFFFF) digit(codePoint.toChar(), radix) else -1
    fun toChars(codePoint: Int): CharArray = if (codePoint < 0x10000) charArrayOf(codePoint.toChar()) else {
        val v = codePoint - 0x10000
        charArrayOf((0xD800 + (v shr 10)).toChar(), (0xDC00 + (v and 0x3FF)).toChar())
    }
    fun charCount(codePoint: Int): Int = if (codePoint >= 0x10000) 2 else 1
    fun toCodePoint(high: Char, low: Char): Int = ((high.code - 0xD800) shl 10) + (low.code - 0xDC00) + 0x10000
    fun isDigit(char: Char): Boolean = char.isDigit()
    fun isLetter(char: Char): Boolean = char.isLetter()
    fun isLetterOrDigit(char: Char): Boolean = char.isLetterOrDigit()
    fun isWhitespace(char: Char): Boolean = char.isWhitespace()
    fun isUpperCase(char: Char): Boolean = char.isUpperCase()
    fun isLowerCase(char: Char): Boolean = char.isLowerCase()
    fun isHighSurrogate(char: Char): Boolean = char.isHighSurrogate()
    fun isLowSurrogate(char: Char): Boolean = char.isLowSurrogate()
    fun isSurrogate(char: Char): Boolean = char.isSurrogate()
    fun toUpperCase(char: Char): Char = char.uppercaseChar()
    fun toLowerCase(char: Char): Char = char.lowercaseChar()

    enum class UnicodeScript {
        COMMON, LATIN, GREEK, CYRILLIC, ARMENIAN, HEBREW, ARABIC, DEVANAGARI, BENGALI, THAI, LAO, TIBETAN, MYANMAR, GEORGIAN, HANGUL,
        KHMER, MONGOLIAN, HIRAGANA, KATAKANA, BOPOMOFO, HAN, YI, INHERITED, UNKNOWN;

        companion object {
            fun of(codePoint: Int): UnicodeScript = when (codePoint) {
                in 0x0041..0x005A, in 0x0061..0x007A, in 0x00C0..0x024F, in 0x1E00..0x1EFF -> LATIN
                in 0x0300..0x036F -> INHERITED
                in 0x0370..0x03FF -> GREEK
                in 0x0400..0x052F -> CYRILLIC
                in 0x0530..0x058F -> ARMENIAN
                in 0x0590..0x05FF -> HEBREW
                in 0x0600..0x06FF, in 0x0750..0x077F -> ARABIC
                in 0x0900..0x097F -> DEVANAGARI
                in 0x0980..0x09FF -> BENGALI
                in 0x0E00..0x0E7F -> THAI
                in 0x0E80..0x0EFF -> LAO
                in 0x0F00..0x0FFF -> TIBETAN
                in 0x1000..0x109F -> MYANMAR
                in 0x10A0..0x10FF -> GEORGIAN
                in 0x1100..0x11FF, in 0x3130..0x318F, in 0xAC00..0xD7AF -> HANGUL
                in 0x1780..0x17FF, in 0x19E0..0x19FF -> KHMER
                in 0x1800..0x18AF -> MONGOLIAN
                in 0x3040..0x309F -> HIRAGANA
                in 0x30A0..0x30FF, in 0x31F0..0x31FF, in 0xFF66..0xFF9F -> KATAKANA
                in 0x3100..0x312F -> BOPOMOFO
                in 0x2E80..0x2FDF, 0x3005, 0x3007, in 0x3021..0x3029, in 0x3400..0x4DBF, in 0x4E00..0x9FFF, in 0xF900..0xFAFF, in 0x20000..0x3134F -> HAN
                in 0xA000..0xA4CF -> YI
                else -> COMMON
            }
        }
    }
}

val Throwable.suppressed: Array<Throwable> get() = suppressedExceptions.toTypedArray()

open class StackOverflowError(message: String? = null) : Error(message)

class StackTraceElement(val className: String, val methodName: String, val fileName: String?, val lineNumber: Int)

val Throwable.jvmStackTrace: Array<StackTraceElement> get() = emptyArray()
