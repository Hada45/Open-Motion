package app.absentmotion.ios

open class AccessMap<K, V>(initialCapacity: Int = 16, loadFactor: Float = 0.75f, private val accessOrder: Boolean = false) : AbstractMutableMap<K, V>() {
    private val map = kotlin.collections.LinkedHashMap<K, V>(initialCapacity, loadFactor)

    protected open fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = false
    protected open fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>): Boolean = false

    override val size: Int get() = map.size
    override fun containsKey(key: K): Boolean = map.containsKey(key)
    override fun get(key: K): V? {
        if (!accessOrder || !map.containsKey(key)) return map[key]
        val value = map.remove(key)
        @Suppress("UNCHECKED_CAST")
        map[key] = value as V
        return value
    }

    override fun put(key: K, value: V): V? {
        val old = if (accessOrder) map.remove(key) else map[key]
        map[key] = value
        val eldest = map.entries.firstOrNull()
        if (eldest != null && (removeEldestEntry(eldest) || removeEldestEntry(eldest as MutableMap.MutableEntry<K, V>?))) map.remove(eldest.key)
        return old
    }

    override fun remove(key: K): V? = map.remove(key)
    override fun clear() = map.clear()
    override val entries: MutableSet<MutableMap.MutableEntry<K, V>> get() = map.entries
}
