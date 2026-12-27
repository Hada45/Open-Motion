package android.util

@kotlin.native.ObjCName("DroidLog") object Log {
    private val on = System.getProperty("am.log") != null
    private fun out(level: String, tag: String?, msg: String?, tr: Throwable? = null): Int {
        if (on || level == "E") platform.Foundation.NSLog(("$level/$tag: $msg" + (tr?.let { "\n" + it.stackTraceToString() } ?: "")).replace("%", "%%"))
        return 0
    }
    @JvmStatic fun v(tag: String?, msg: String?) = out("V", tag, msg)
    @JvmStatic fun d(tag: String?, msg: String?) = out("D", tag, msg)
    @JvmStatic fun d(tag: String?, msg: String?, tr: Throwable?) = out("D", tag, msg, tr)
    @JvmStatic fun i(tag: String?, msg: String?) = out("I", tag, msg)
    @JvmStatic fun i(tag: String?, msg: String?, tr: Throwable?) = out("I", tag, msg, tr)
    @JvmStatic fun w(tag: String?, msg: String?) = out("W", tag, msg)
    @JvmStatic fun w(tag: String?, msg: String?, tr: Throwable?) = out("W", tag, msg, tr)
    @JvmStatic fun w(tag: String?, tr: Throwable?) = out("W", tag, null, tr)
    @JvmStatic fun e(tag: String?, msg: String?) = out("E", tag, msg)
    @JvmStatic fun e(tag: String?, msg: String?, tr: Throwable?) = out("E", tag, msg, tr)
    @JvmStatic fun getStackTraceString(tr: Throwable?) = tr?.stackTraceToString().orEmpty()
}

open class LruCache<K : Any, V : Any>(private var max: Int) {
    private val map = LinkedHashMap<K, V>()
    private var used = 0
    protected open fun sizeOf(key: K, value: V): Int = 1
    protected open fun entryRemoved(evicted: Boolean, key: K, oldValue: V, newValue: V?) {}
    fun get(key: K): V? = synchronized(this) { map.remove(key)?.also { map[key] = it } }
    fun put(key: K, value: V): V? = synchronized(this) {
        used += sizeOf(key, value)
        val old = map.remove(key)
        map[key] = value
        if (old != null) { used -= sizeOf(key, old); entryRemoved(false, key, old, value) }
        trimToSize(max)
        old
    }
    fun remove(key: K): V? = synchronized(this) { map.remove(key)?.also { used -= sizeOf(key, it); entryRemoved(false, key, it, null) } }
    fun evictAll() = trimToSize(-1)
    fun size(): Int = synchronized(this) { used }
    fun maxSize(): Int = synchronized(this) { max }
    fun resize(size: Int) = synchronized(this) { max = size; trimToSize(size) }
    fun snapshot(): Map<K, V> = synchronized(this) { LinkedHashMap(map) }
    fun trimToSize(size: Int) = synchronized(this) {
        while (used > size && map.isNotEmpty()) {
            val key = map.keys.first()
            val value = map.remove(key)!!
            used -= sizeOf(key, value)
            entryRemoved(true, key, value, null)
        }
    }
}

@kotlin.native.ObjCName("DroidRange") class Range<T : Comparable<T>>(val lower: T, val upper: T) {
    fun contains(value: T): Boolean = value >= lower && value <= upper
    fun clamp(value: T): T = if (value < lower) lower else if (value > upper) upper else value
}

@kotlin.native.ObjCName("DroidSize") data class Size(val width: Int, val height: Int)
