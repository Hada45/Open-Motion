package kotlin.collections

fun <T> MutableCollection<T>.removeIf(predicate: (T) -> Boolean): Boolean = removeAll(predicate)
fun <K, V> MutableMap<K, V>.putIfAbsent(key: K, value: V): V? = get(key) ?: run { put(key, value); null }
fun <K, V> MutableMap<K, V>.computeIfAbsent(key: K, mapping: (K) -> V): V = getOrPut(key) { mapping(key) }
fun <K, V> MutableMap<K, V>.computeIfPresent(key: K, remap: (K, V) -> V?): V? = get(key)?.let { old -> remap(key, old).also { if (it == null) remove(key) else put(key, it) } }
fun <K, V> MutableMap<K, V>.compute(key: K, remap: (K, V?) -> V?): V? = remap(key, get(key)).also { if (it == null) remove(key) else put(key, it) }
fun <K, V> MutableMap<K, V>.merge(key: K, value: V, remap: (V, V) -> V?): V? {
    val old = get(key)
    val next = if (old == null) value else remap(old, value)
    if (next == null) remove(key) else put(key, next)
    return next
}
fun <K, V> Map<K, V>.getOrDefault(key: K, fallback: V): V = get(key) ?: fallback
fun <K, V> MutableMap<K, V>.replaceAll(transform: (K, V) -> V) {
    for (e in entries) e.setValue(transform(e.key, e.value))
}
fun <T> MutableList<T>.replaceAll(transform: (T) -> T) {
    for (i in indices) this[i] = transform(this[i])
}

fun <T : Comparable<T>> sortedSetOf(vararg elements: T): MutableSet<T> = elements.toCollection(java.util.Collections.newSetFromMap(java.util.TreeMap<T, Boolean>()))
fun <K : Comparable<K>, V> sortedMapOf(vararg pairs: Pair<K, V>): java.util.TreeMap<K, V> = java.util.TreeMap<K, V>().apply { pairs.forEach { put(it.first, it.second) } }
fun <K : Comparable<K>, V> Map<out K, V>.toSortedMap(): java.util.TreeMap<K, V> = java.util.TreeMap<K, V>().also { m -> forEach { (k, v) -> m[k] = v } }
fun <K, V> Map<out K, V>.toSortedMap(comparator: Comparator<in K>): java.util.TreeMap<K, V> = java.util.TreeMap<K, V>(comparator).also { m -> forEach { (k, v) -> m[k] = v } }

fun <T : Comparable<T>> Iterable<T>.toSortedSet(): MutableSet<T> = toCollection(java.util.Collections.newSetFromMap(java.util.TreeMap<T, Boolean>()))

private inline fun search(size: Int, from: Int, to: Int, compare: (Int) -> Int): Int {
    var low = from
    var high = to - 1
    while (low <= high) {
        val mid = (low + high) ushr 1
        val c = compare(mid)
        if (c < 0) low = mid + 1 else if (c > 0) high = mid - 1 else return mid
    }
    return -(low + 1)
}

fun LongArray.binarySearch(element: Long, fromIndex: Int = 0, toIndex: Int = size): Int = search(size, fromIndex, toIndex) { this[it].compareTo(element) }
fun IntArray.binarySearch(element: Int, fromIndex: Int = 0, toIndex: Int = size): Int = search(size, fromIndex, toIndex) { this[it].compareTo(element) }
fun FloatArray.binarySearch(element: Float, fromIndex: Int = 0, toIndex: Int = size): Int = search(size, fromIndex, toIndex) { this[it].compareTo(element) }
fun DoubleArray.binarySearch(element: Double, fromIndex: Int = 0, toIndex: Int = size): Int = search(size, fromIndex, toIndex) { this[it].compareTo(element) }

fun <T> java.util.Enumeration<T>.asSequence(): Sequence<T> = sequence { while (hasMoreElements()) yield(nextElement()) }
