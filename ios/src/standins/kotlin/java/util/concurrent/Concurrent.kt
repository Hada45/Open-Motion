package java.util.concurrent

import platform.Foundation.NSCondition
import platform.Foundation.NSDate
import platform.Foundation.dateWithTimeIntervalSinceNow

typealias CancellationException = kotlin.coroutines.cancellation.CancellationException

open class ExecutionException(message: String? = null, cause: Throwable? = null) : Exception(message, cause) {
    constructor(cause: Throwable?) : this(cause?.toString(), cause)
}
open class TimeoutException(message: String? = null) : Exception(message)
open class RejectedExecutionException(message: String? = null) : RuntimeException(message)

enum class TimeUnit(private val nanos: Long) {
    NANOSECONDS(1L), MICROSECONDS(1_000L), MILLISECONDS(1_000_000L), SECONDS(1_000_000_000L), MINUTES(60_000_000_000L), HOURS(3_600_000_000_000L), DAYS(86_400_000_000_000L);

    private fun to(d: Long, unit: Long): Long {
        if (nanos < unit) return d / (unit / nanos)
        val up = nanos / unit
        return if (d > Long.MAX_VALUE / up) Long.MAX_VALUE else if (d < Long.MIN_VALUE / up) Long.MIN_VALUE else d * up
    }

    fun toNanos(d: Long): Long = to(d, 1L)
    fun toMicros(d: Long): Long = to(d, 1_000L)
    fun toMillis(d: Long): Long = to(d, 1_000_000L)
    fun toSeconds(d: Long): Long = to(d, 1_000_000_000L)
    fun toMinutes(d: Long): Long = to(d, 60_000_000_000L)
    fun toHours(d: Long): Long = to(d, 3_600_000_000_000L)
    fun toDays(d: Long): Long = to(d, 86_400_000_000_000L)
    fun convert(d: Long, unit: TimeUnit): Long = unit.to(d, nanos)
    fun sleep(d: Long) = Thread.sleep(toMillis(d))
}

fun deadline(nanos: Long): NSDate = NSDate.dateWithTimeIntervalSinceNow(nanos / 1e9)

fun interface Executor {
    fun execute(command: Runnable)
}

fun interface Callable<V> {
    fun call(): V
}

fun interface ThreadFactory {
    fun newThread(r: Runnable): Thread
}

@kotlin.native.ObjCName("JavaFuture") interface Future<V> {
    fun cancel(mayInterruptIfRunning: Boolean): Boolean
    val isCancelled: Boolean
    val isDone: Boolean
    fun get(): V
    fun get(timeout: Long, unit: TimeUnit): V
}

interface ScheduledFuture<V> : Future<V>

open class FutureTask<V>(private val callable: Callable<V>) : Runnable, ScheduledFuture<V> {
    private val state = NSCondition()
    @Volatile private var done = false
    @Volatile private var cancelled = false
    private var value: Any? = null
    private var error: Throwable? = null
    var runner: Thread? = null

    override fun run() {
        state.lock()
        val skip = done
        if (!skip) runner = Thread.currentThread()
        state.unlock()
        if (skip) return
        val result = runCatching { callable.call() }
        finish(result.getOrNull(), result.exceptionOrNull())
    }

    private fun finish(v: Any?, e: Throwable?) {
        state.lock()
        if (!done) {
            value = v
            error = e
            runner = null
            done = true
        }
        state.broadcast()
        state.unlock()
    }

    override fun cancel(mayInterruptIfRunning: Boolean): Boolean {
        state.lock()
        val did = !done
        if (did) {
            cancelled = true
            if (mayInterruptIfRunning) runner?.interrupt()
        }
        state.unlock()
        if (did) finish(null, CancellationException("cancelled"))
        return did
    }

    override val isCancelled: Boolean get() = cancelled
    override val isDone: Boolean get() = done

    @Suppress("UNCHECKED_CAST")
    private fun outcome(): V {
        if (cancelled) throw CancellationException("cancelled")
        error?.let { throw ExecutionException(it) }
        return value as V
    }

    override fun get(): V {
        state.lock()
        while (!done) state.wait()
        state.unlock()
        return outcome()
    }

    override fun get(timeout: Long, unit: TimeUnit): V {
        val until = deadline(unit.toNanos(timeout))
        state.lock()
        while (!done && state.waitUntilDate(until)) Unit
        val finished = done
        state.unlock()
        if (!finished) throw TimeoutException()
        return outcome()
    }
}

interface ExecutorService : Executor, AutoCloseable {
    fun shutdown()
    fun shutdownNow(): List<Runnable>
    val isShutdown: Boolean
    val isTerminated: Boolean
    fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean
    fun <T> submit(task: Callable<T>): Future<T>
    fun submit(task: Runnable): Future<*>
    override fun close() {
        shutdown()
        awaitTermination(1, TimeUnit.DAYS)
    }
}

interface ScheduledExecutorService : ExecutorService {
    fun schedule(command: Runnable, delay: Long, unit: TimeUnit): ScheduledFuture<*>
    fun scheduleWithFixedDelay(command: Runnable, initialDelay: Long, delay: Long, unit: TimeUnit): ScheduledFuture<*>
    fun scheduleAtFixedRate(command: Runnable, initialDelay: Long, period: Long, unit: TimeUnit): ScheduledFuture<*>
}

open class ThreadPool(private val size: Int, private val factory: ThreadFactory?) : ScheduledExecutorService {
    private class Job(val at: Long, val order: Long, val task: FutureTask<*>, val repeat: Long, val fixedRate: Boolean = false)

    private val state = NSCondition()
    private val jobs = ArrayList<Job>()
    private val workers = ArrayList<Thread>()
    @Volatile private var stopped = false
    @Volatile private var running = 0
    private var order = 0L

    private fun worker() {
        while (true) {
            state.lock()
            var job: Job? = null
            while (true) {
                val first = jobs.minWithOrNull(compareBy<Job>({ it.at }, { it.order }))
                if (first == null) {
                    if (stopped) break
                    state.wait()
                    continue
                }
                val wait = first.at - System.nanoTime()
                if (wait <= 0) {
                    jobs.remove(first)
                    job = first
                    break
                }
                if (stopped && first.repeat != 0L) {
                    jobs.remove(first)
                    continue
                }
                state.waitUntilDate(deadline(wait))
            }
            if (job == null) {
                running--
                state.broadcast()
                state.unlock()
                return
            }
            state.unlock()
            kotlinx.cinterop.autoreleasepool { job.task.run() }
            if (job.repeat != 0L && !job.task.isCancelled) {
                state.lock()
                if (!stopped) jobs += Job(if (job.fixedRate) job.at + job.repeat else System.nanoTime() + job.repeat, order++, job.task, job.repeat, job.fixedRate)
                state.signal()
                state.unlock()
            }
        }
    }

    private fun add(job: Job) {
        state.lock()
        try {
            if (stopped) throw RejectedExecutionException("executor stopped")
            jobs += job
            if (workers.size < size) {
                val thread = factory?.newThread { worker() } ?: Thread(Runnable { worker() })
                workers += thread
                running++
                thread.start()
            }
            state.signal()
        } finally {
            state.unlock()
        }
    }

    private fun nextOrder(): Long {
        state.lock()
        val o = order++
        state.unlock()
        return o
    }

    override fun execute(command: Runnable) {
        add(Job(System.nanoTime(), nextOrder(), FutureTask { command.run() }, 0))
    }

    override fun <T> submit(task: Callable<T>): Future<T> = FutureTask(task).also { add(Job(System.nanoTime(), nextOrder(), it, 0)) }
    override fun submit(task: Runnable): Future<*> = FutureTask { task.run() }.also { add(Job(System.nanoTime(), nextOrder(), it, 0)) }

    override fun schedule(command: Runnable, delay: Long, unit: TimeUnit): ScheduledFuture<*> =
        FutureTask { command.run() }.also { add(Job(System.nanoTime() + unit.toNanos(delay), nextOrder(), it, 0)) }

    override fun scheduleWithFixedDelay(command: Runnable, initialDelay: Long, delay: Long, unit: TimeUnit): ScheduledFuture<*> {
        val handle = FutureTask { Unit }
        add(Job(System.nanoTime() + unit.toNanos(initialDelay), nextOrder(), RepeatTask(handle, command), unit.toNanos(delay).coerceAtLeast(1)))
        return handle
    }

    override fun scheduleAtFixedRate(command: Runnable, initialDelay: Long, period: Long, unit: TimeUnit): ScheduledFuture<*> {
        val handle = FutureTask { Unit }
        add(Job(System.nanoTime() + unit.toNanos(initialDelay), nextOrder(), RepeatTask(handle, command), unit.toNanos(period).coerceAtLeast(1), fixedRate = true))
        return handle
    }

    private class RepeatTask(val handle: FutureTask<Unit>, val command: Runnable) : FutureTask<Unit>(Callable { Unit }) {
        override fun run() {
            if (handle.isCancelled) return
            try {
                command.run()
            } catch (t: Throwable) {
                handle.cancel(false)
            }
        }
        override val isCancelled: Boolean get() = handle.isCancelled
    }

    override fun shutdown() {
        state.lock()
        stopped = true
        state.broadcast()
        state.unlock()
    }

    override fun shutdownNow(): List<Runnable> {
        state.lock()
        stopped = true
        val left = jobs.map { it.task as Runnable }
        jobs.clear()
        workers.forEach { it.interrupt() }
        state.broadcast()
        state.unlock()
        return left
    }

    override val isShutdown: Boolean get() = stopped
    override val isTerminated: Boolean get() = stopped && running == 0

    override fun awaitTermination(timeout: Long, unit: TimeUnit): Boolean {
        val until = deadline(unit.toNanos(timeout))
        state.lock()
        while (!(stopped && running == 0) && state.waitUntilDate(until)) Unit
        val done = stopped && running == 0
        state.unlock()
        return done
    }
}

class ThreadPoolExecutor(size: Int, most: Int, keep: Long, unit: TimeUnit, queue: BlockingQueue<Runnable>, factory: ThreadFactory) : ThreadPool(size, factory)

object Executors {
    fun newSingleThreadExecutor(): ExecutorService = ThreadPool(1, null)
    fun newSingleThreadExecutor(factory: ThreadFactory): ExecutorService = ThreadPool(1, factory)
    fun newFixedThreadPool(threads: Int): ExecutorService = ThreadPool(threads, null)
    fun newFixedThreadPool(threads: Int, factory: ThreadFactory): ExecutorService = ThreadPool(threads, factory)
    fun newCachedThreadPool(): ExecutorService = ThreadPool(64, null)
    fun newSingleThreadScheduledExecutor(): ScheduledExecutorService = ThreadPool(1, null)
    fun newSingleThreadScheduledExecutor(factory: ThreadFactory): ScheduledExecutorService = ThreadPool(1, factory)
    fun newScheduledThreadPool(threads: Int): ScheduledExecutorService = ThreadPool(threads, null)
}

class CountDownLatch(count: Int) {
    private val state = NSCondition()
    @Volatile private var left = count.toLong()
    val count: Long get() = left

    fun countDown() {
        state.lock()
        if (left > 0 && --left == 0L) state.broadcast()
        state.unlock()
    }

    fun await() {
        state.lock()
        while (left > 0) state.wait()
        state.unlock()
    }

    fun await(timeout: Long, unit: TimeUnit): Boolean {
        val until = deadline(unit.toNanos(timeout))
        state.lock()
        while (left > 0 && state.waitUntilDate(until)) Unit
        val done = left == 0L
        state.unlock()
        return done
    }
}

class Semaphore(permits: Int, fair: Boolean = false) {
    private val state = NSCondition()
    @Volatile private var free = permits

    fun acquire(permits: Int = 1) {
        state.lock()
        while (free < permits) state.wait()
        free -= permits
        state.unlock()
    }

    fun tryAcquire(): Boolean = tryAcquire(1)

    fun tryAcquire(permits: Int): Boolean {
        state.lock()
        val ok = free >= permits
        if (ok) free -= permits
        state.unlock()
        return ok
    }

    fun tryAcquire(timeout: Long, unit: TimeUnit): Boolean = tryAcquire(1, timeout, unit)

    fun tryAcquire(permits: Int, timeout: Long, unit: TimeUnit): Boolean {
        val until = deadline(unit.toNanos(timeout))
        state.lock()
        while (free < permits && state.waitUntilDate(until)) Unit
        val ok = free >= permits
        if (ok) free -= permits
        state.unlock()
        return ok
    }

    fun release(permits: Int = 1) {
        state.lock()
        free += permits
        state.broadcast()
        state.unlock()
    }

    fun availablePermits(): Int = free
    fun drainPermits(): Int {
        state.lock()
        val all = free
        free = 0
        state.unlock()
        return all
    }
}

interface BlockingQueue<E> : MutableCollection<E> {
    fun offer(e: E): Boolean
    fun put(e: E)
    fun take(): E
    fun poll(): E?
    fun poll(timeout: Long, unit: TimeUnit): E?
    fun peek(): E?
}

open class LinkedBlockingQueue<E>(private val capacity: Int = Int.MAX_VALUE) : AbstractMutableCollection<E>(), BlockingQueue<E> {
    private val state = NSCondition()
    private val items = ArrayDeque<E>()

    override val size: Int get() = locked { items.size }
    private inline fun <R> locked(block: () -> R): R {
        state.lock()
        try {
            return block()
        } finally {
            state.unlock()
        }
    }

    override fun add(element: E): Boolean = offer(element) || throw IllegalStateException("Queue full")
    override fun offer(e: E): Boolean = locked {
        if (items.size >= capacity) false else {
            items.addLast(e)
            state.broadcast()
            true
        }
    }

    fun offer(e: E, timeout: Long, unit: TimeUnit): Boolean = locked {
        val deadline = platform.Foundation.NSDate.dateWithTimeIntervalSinceNow(unit.toNanos(timeout) / 1e9)
        while (items.size >= capacity) if (!state.waitUntilDate(deadline)) return@locked false
        items.addLast(e)
        state.broadcast()
        true
    }

    override fun put(e: E) = locked {
        while (items.size >= capacity) state.wait()
        items.addLast(e)
        state.broadcast()
    }

    override fun take(): E = locked {
        while (items.isEmpty()) state.wait()
        items.removeFirst().also { state.broadcast() }
    }

    override fun poll(): E? = locked { items.removeFirstOrNull()?.also { state.broadcast() } }
    override fun poll(timeout: Long, unit: TimeUnit): E? {
        val until = deadline(unit.toNanos(timeout))
        return locked {
            while (items.isEmpty() && state.waitUntilDate(until)) Unit
            items.removeFirstOrNull()?.also { state.broadcast() }
        }
    }

    override fun peek(): E? = locked { items.firstOrNull() }
    override fun iterator(): MutableIterator<E> = locked { items.toMutableList() }.iterator().let { snapshot ->
        object : MutableIterator<E> {
            var last: E? = null
            override fun hasNext() = snapshot.hasNext()
            override fun next(): E = snapshot.next().also { last = it }
            override fun remove() {
                locked { if (items.remove(last)) state.broadcast() }
            }
        }
    }

    override fun clear() = locked {
        items.clear()
        state.broadcast()
    }
    fun drainTo(target: MutableCollection<in E>): Int = locked {
        val n = items.size
        target.addAll(items)
        items.clear()
        state.broadcast()
        n
    }
}

open class ConcurrentLinkedQueue<E> : AbstractMutableCollection<E>() {
    private val items = ArrayDeque<E>()
    override val size: Int get() = synchronized(items) { items.size }
    override fun add(element: E): Boolean = synchronized(items) { items.addLast(element); true }
    fun offer(e: E): Boolean = add(e)
    fun poll(): E? = synchronized(items) { items.removeFirstOrNull() }
    fun peek(): E? = synchronized(items) { items.firstOrNull() }
    override fun iterator(): MutableIterator<E> = synchronized(items) { items.toMutableList() }.iterator().let { snapshot ->
        object : MutableIterator<E> {
            var last: E? = null
            override fun hasNext() = snapshot.hasNext()
            override fun next(): E = snapshot.next().also { last = it }
            override fun remove() {
                synchronized(items) { items.remove(last) }
            }
        }
    }
    override fun clear() = synchronized(items) { items.clear() }
}

open class ConcurrentHashMap<K, V>(initialCapacity: Int = 16) : AbstractMutableMap<K, V>() {
    private val map = LinkedHashMap<K, V>(initialCapacity)
    override val size: Int get() = synchronized(map) { map.size }
    override fun isEmpty(): Boolean = synchronized(map) { map.isEmpty() }
    override fun containsKey(key: K): Boolean = synchronized(map) { map.containsKey(key) }
    override fun containsValue(value: V): Boolean = synchronized(map) { map.containsValue(value) }
    override fun get(key: K): V? = synchronized(map) { map[key] }
    override fun put(key: K, value: V): V? = synchronized(map) { map.put(key, value) }
    override fun remove(key: K): V? = synchronized(map) { map.remove(key) }
    override fun putAll(from: Map<out K, V>) = synchronized(map) { map.putAll(from) }
    override fun clear() = synchronized(map) { map.clear() }
    override val entries: MutableSet<MutableMap.MutableEntry<K, V>> get() = object : AbstractMutableSet<MutableMap.MutableEntry<K, V>>() {
        override val size: Int get() = this@ConcurrentHashMap.size
        override fun add(element: MutableMap.MutableEntry<K, V>): Boolean { put(element.key, element.value); return true }
        override fun iterator(): MutableIterator<MutableMap.MutableEntry<K, V>> = synchronized(map) { map.keys.toList() }.iterator().let { keys ->
            object : MutableIterator<MutableMap.MutableEntry<K, V>> {
                var next: MutableMap.MutableEntry<K, V>? = null
                var last: K? = null
                override fun hasNext(): Boolean {
                    while (next == null && keys.hasNext()) {
                        val key = keys.next()
                        next = synchronized(map) { if (map.containsKey(key)) Entry(key, map.getValue(key)) else null }
                    }
                    return next != null
                }
                override fun next(): MutableMap.MutableEntry<K, V> {
                    if (!hasNext()) throw NoSuchElementException()
                    return next!!.also { next = null; last = it.key }
                }
                override fun remove() {
                    synchronized(map) { map.remove(last) }
                }
            }
        }
    }

    private inner class Entry(override val key: K, private var current: V) : MutableMap.MutableEntry<K, V> {
        override val value: V get() = current
        override fun setValue(newValue: V): V = current.also { current = newValue; put(key, newValue) }
    }
    fun putIfAbsent(key: K, value: V): V? = synchronized(map) { map[key] ?: run { map[key] = value; null } }
    fun computeIfAbsent(key: K, mapping: (K) -> V): V = synchronized(map) { map.getOrPut(key) { mapping(key) } }
    fun getOrDefault(key: K, fallback: V): V = synchronized(map) { map[key] ?: fallback }
    fun remove(key: K, value: V): Boolean = synchronized(map) { if (map[key] == value) { map.remove(key); true } else false }
    fun keys(): Iterator<K> = synchronized(map) { map.keys.toList() }.iterator()

    companion object {
        fun <T> newKeySet(): MutableSet<T> = SynchronizedSet(LinkedHashSet())
    }
}

class SynchronizedSet<T>(private val set: MutableSet<T>) : AbstractMutableSet<T>() {
    override val size: Int get() = synchronized(set) { set.size }
    override fun add(element: T): Boolean = synchronized(set) { set.add(element) }
    override fun remove(element: T): Boolean = synchronized(set) { set.remove(element) }
    override fun contains(element: T): Boolean = synchronized(set) { set.contains(element) }
    override fun clear() = synchronized(set) { set.clear() }
    override fun iterator(): MutableIterator<T> = synchronized(set) { set.toMutableList() }.iterator().let { snapshot ->
        object : MutableIterator<T> {
            var last: T? = null
            override fun hasNext() = snapshot.hasNext()
            override fun next(): T = snapshot.next().also { last = it }
            @Suppress("UNCHECKED_CAST")
            override fun remove() {
                synchronized(set) { set.remove(last as T) }
            }
        }
    }
}

class CopyOnWriteArrayList<E>(initial: Collection<E> = emptyList()) : AbstractMutableList<E>() {
    @Volatile private var items: List<E> = initial.toList()
    override val size: Int get() = items.size
    override fun get(index: Int): E = items[index]
    override fun add(index: Int, element: E) = synchronized(this) { items = items.toMutableList().apply { add(index, element) } }
    override fun removeAt(index: Int): E = synchronized(this) { val m = items.toMutableList(); val r = m.removeAt(index); items = m; r }
    override fun set(index: Int, element: E): E = synchronized(this) { val m = items.toMutableList(); val r = m.set(index, element); items = m; r }
    override fun add(element: E): Boolean = synchronized(this) { items = items + element; true }
    override fun remove(element: E): Boolean = synchronized(this) { val m = items.toMutableList(); m.remove(element).also { if (it) items = m } }
    override fun clear() = synchronized(this) { items = emptyList() }
    override fun iterator(): MutableIterator<E> = items.iterator().let { snapshot ->
        object : MutableIterator<E> {
            override fun hasNext() = snapshot.hasNext()
            override fun next(): E = snapshot.next()
            override fun remove() = throw UnsupportedOperationException()
        }
    }
}

class CopyOnWriteArraySet<E> : AbstractMutableSet<E>() {
    @Volatile private var items: Set<E> = emptySet()
    override val size: Int get() = items.size
    override fun add(element: E): Boolean = synchronized(this) { if (element in items) false else { items = items + element; true } }
    override fun remove(element: E): Boolean = synchronized(this) { if (element !in items) false else { items = items - element; true } }
    override fun contains(element: E): Boolean = element in items
    override fun clear() = synchronized(this) { items = emptySet() }
    override fun iterator(): MutableIterator<E> {
        val base = items.iterator()
        return object : MutableIterator<E> {
            override fun hasNext() = base.hasNext()
            override fun next() = base.next()
            override fun remove() = throw UnsupportedOperationException()
        }
    }
}

class CompletableFuture<T> : Future<T> {
    private val state = NSCondition()
    @Volatile private var done = false
    private var value: T? = null
    private var error: Throwable? = null

    fun complete(v: T): Boolean = finish(v, null)
    fun completeExceptionally(e: Throwable): Boolean = finish(null, e)

    private fun finish(v: T?, e: Throwable?): Boolean {
        state.lock()
        val first = !done
        if (first) {
            value = v
            error = e
            done = true
        }
        state.broadcast()
        state.unlock()
        return first
    }

    override fun cancel(mayInterruptIfRunning: Boolean): Boolean = finish(null, CancellationException("cancelled"))
    override val isCancelled: Boolean get() = error is CancellationException
    override val isDone: Boolean get() = done

    @Suppress("UNCHECKED_CAST")
    private fun outcome(): T {
        error?.let { if (it is CancellationException) throw it else throw ExecutionException(it) }
        return value as T
    }

    override fun get(): T {
        state.lock()
        while (!done) state.wait()
        state.unlock()
        return outcome()
    }

    override fun get(timeout: Long, unit: TimeUnit): T {
        val until = deadline(unit.toNanos(timeout))
        state.lock()
        while (!done && state.waitUntilDate(until)) Unit
        val finished = done
        state.unlock()
        if (!finished) throw TimeoutException()
        return outcome()
    }

    fun join(): T = get()
    fun getNow(fallback: T): T = if (done) outcome() else fallback

    companion object {
        fun <T> completedFuture(value: T): CompletableFuture<T> = CompletableFuture<T>().also { it.complete(value) }
    }
}

open class ArrayBlockingQueue<E>(capacity: Int, fair: Boolean = false) : LinkedBlockingQueue<E>(capacity)
