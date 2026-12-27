package java.util.concurrent.locks

import java.util.concurrent.TimeUnit
import platform.Foundation.NSDate
import platform.Foundation.NSRecursiveLock
import platform.Foundation.dateWithTimeIntervalSinceNow

interface Lock {
    fun lock()
    fun unlock()
    fun tryLock(): Boolean
    fun tryLock(time: Long, unit: TimeUnit): Boolean
    fun lockInterruptibly() = lock()
}

open class ReentrantLock(fair: Boolean = false) : Lock {
    private val lock = NSRecursiveLock()
    private var holds = 0
    override fun lock() {
        lock.lock()
        holds++
    }
    override fun unlock() {
        holds--
        lock.unlock()
    }
    override fun tryLock(): Boolean = lock.tryLock().also { if (it) holds++ }
    override fun tryLock(time: Long, unit: TimeUnit): Boolean = lock.lockBeforeDate(NSDate.dateWithTimeIntervalSinceNow(unit.toNanos(time) / 1e9)).also { if (it) holds++ }
    val isLocked: Boolean get() = holds > 0
    fun newCondition(): Condition = Condition(this)

    fun releaseAll(): Int {
        val count = holds
        repeat(count) { unlock() }
        return count
    }

    fun relock(count: Int) = repeat(count) { lock() }
}

class Condition internal constructor(private val owner: ReentrantLock) {
    private val condition = platform.Foundation.NSCondition()
    private var generation = 0L

    private fun waitUntil(deadline: NSDate?): Boolean {
        condition.lock()
        val seen = generation
        val count = owner.releaseAll()
        var signalled = true
        try {
            while (generation == seen) {
                if (deadline == null) condition.wait()
                else if (!condition.waitUntilDate(deadline)) { signalled = generation != seen; break }
            }
        } finally {
            condition.unlock()
            owner.relock(count)
        }
        return signalled
    }

    fun await() { waitUntil(null) }
    fun await(time: Long, unit: TimeUnit): Boolean = waitUntil(NSDate.dateWithTimeIntervalSinceNow(unit.toNanos(time) / 1e9))
    fun awaitNanos(nanos: Long): Long {
        val start = kotlin.time.TimeSource.Monotonic.markNow()
        waitUntil(NSDate.dateWithTimeIntervalSinceNow(nanos / 1e9))
        return nanos - start.elapsedNow().inWholeNanoseconds
    }

    fun signal() = signalAll()
    fun signalAll() {
        condition.lock()
        generation++
        condition.broadcast()
        condition.unlock()
    }
}
