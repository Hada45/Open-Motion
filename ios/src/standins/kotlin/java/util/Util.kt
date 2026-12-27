@file:OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class, kotlin.experimental.ExperimentalNativeApi::class)

package java.util

import kotlin.native.identityHashCode
import platform.Foundation.NSLocale
import platform.Foundation.NSLocaleIdentifier
import platform.Foundation.NSLocaleLanguageCode
import platform.Foundation.NSUUID
import platform.Foundation.currentLocale
import platform.Foundation.decimalSeparator
import platform.Foundation.groupingSeparator
import platform.Foundation.localeIdentifier
import platform.Foundation.preferredLanguages

@kotlin.native.ObjCName("JavaLocale") class Locale(language: String, country: String = "", variant: String = "") {
    val language: String = language.lowercase()
    val country: String = country.uppercase()
    val variant: String = variant
    var script: String = ""
        private set

    private val ns: NSLocale by lazy { NSLocale(localeIdentifier = toLanguageTag().replace('-', '_')) }
    val decimalSeparator: Char get() = if (language.isEmpty()) '.' else ns.decimalSeparator.firstOrNull() ?: '.'
    val groupingSeparator: Char get() = if (language.isEmpty()) ',' else ns.groupingSeparator.firstOrNull() ?: ','

    fun toLanguageTag(): String = listOf(language.ifEmpty { "und" }, script, country, variant).filter { it.isNotEmpty() }.joinToString("-")
    val displayName: String get() = getDisplayName(getDefault())
    val displayLanguage: String get() = getDisplayLanguage(getDefault())
    val displayCountry: String get() = getDisplayCountry(getDefault())
    fun getDisplayName(inLocale: Locale): String = inLocale.ns.displayNameForKey(NSLocaleIdentifier, toLanguageTag().replace('-', '_')) ?: toLanguageTag()
    fun getDisplayLanguage(inLocale: Locale): String = inLocale.ns.displayNameForKey(NSLocaleLanguageCode, language) ?: language
    fun getDisplayCountry(inLocale: Locale): String = inLocale.ns.displayNameForKey(platform.Foundation.NSLocaleCountryCode, country) ?: country
    fun getDisplayScript(inLocale: Locale): String = inLocale.ns.displayNameForKey(platform.Foundation.NSLocaleScriptCode, script) ?: script
    fun getISO3Language(): String = language
    override fun toString(): String = listOf(language, country, variant).filter { it.isNotEmpty() }.joinToString("_").let { if (script.isNotEmpty()) "${it}_#$script" else it }
    override fun equals(other: Any?): Boolean = other is Locale && other.toLanguageTag() == toLanguageTag()
    override fun hashCode(): Int = toLanguageTag().hashCode()

    class Builder {
        private var language = ""
        private var region = ""
        private var script = ""
        fun setLanguage(value: String) = apply { language = value }
        fun setRegion(value: String) = apply { region = value }
        fun setScript(value: String) = apply { script = value }
        fun setLanguageTag(tag: String) = apply {
            val l = forLanguageTag(tag)
            language = l.language
            region = l.country
            script = l.script
        }
        fun build(): Locale = Locale(language, region).also { it.script = script }
    }

    companion object {
        val ROOT = Locale("")
        val US = Locale("en", "US")
        val UK = Locale("en", "GB")
        val ENGLISH = Locale("en")
        val GERMAN = Locale("de")
        val FRENCH = Locale("fr")
        val JAPANESE = Locale("ja")
        private var defaultLocale: Locale? = null

        fun getDefault(): Locale = defaultLocale ?: forLanguageTag((NSLocale.preferredLanguages.firstOrNull() as? String) ?: NSLocale.currentLocale.localeIdentifier.replace('_', '-'))
        fun setDefault(locale: Locale) {
            defaultLocale = locale
        }

        fun getAvailableLocales(): Array<Locale> = arrayOf(ROOT, US, UK, ENGLISH)

        fun forLanguageTag(tag: String): Locale {
            val parts = tag.replace('_', '-').split('-').filter { it.isNotEmpty() }
            if (parts.isEmpty() || parts[0] == "und") return ROOT
            var country = ""
            var script = ""
            for (p in parts.drop(1)) {
                when {
                    p.length == 4 && p.all { it.isLetter() } -> script = p.lowercase().replaceFirstChar { it.uppercase() }
                    (p.length == 2 && p.all { it.isLetter() }) || (p.length == 3 && p.all { it.isDigit() }) -> country = p
                }
            }
            return Locale(parts[0], country).also { it.script = script }
        }
    }
}

@kotlin.native.ObjCName("JavaUUID") class UUID(val mostSignificantBits: Long, val leastSignificantBits: Long) : Comparable<UUID> {
    override fun toString(): String {
        val hex = mostSignificantBits.toULong().toString(16).padStart(16, '0') + leastSignificantBits.toULong().toString(16).padStart(16, '0')
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20)}"
    }

    override fun equals(other: Any?): Boolean = other is UUID && other.mostSignificantBits == mostSignificantBits && other.leastSignificantBits == leastSignificantBits
    override fun hashCode(): Int = (mostSignificantBits xor leastSignificantBits).let { (it shr 32).toInt() xor it.toInt() }
    override fun compareTo(other: UUID): Int = compareValuesBy(this, other, { it.mostSignificantBits }, { it.leastSignificantBits })

    companion object {
        fun randomUUID(): UUID = fromString(NSUUID().UUIDString)
        fun fromString(text: String): UUID {
            val hex = text.replace("-", "")
            require(hex.length == 32 && hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) { "Invalid UUID string: $text" }
            return UUID(hex.substring(0, 16).toULong(16).toLong(), hex.substring(16).toULong(16).toLong())
        }

        fun nameUUIDFromBytes(name: ByteArray): UUID {
            val md5 = java.security.MessageDigest.getInstance("MD5").digest(name)
            md5[6] = ((md5[6].toInt() and 0x0f) or 0x30).toByte()
            md5[8] = ((md5[8].toInt() and 0x3f) or 0x80).toByte()
            var msb = 0L
            var lsb = 0L
            for (i in 0 until 8) msb = (msb shl 8) or (md5[i].toLong() and 0xff)
            for (i in 8 until 16) lsb = (lsb shl 8) or (md5[i].toLong() and 0xff)
            return UUID(msb, lsb)
        }
    }
}

object Base64 {
    class Encoder internal constructor(private val codec: kotlin.io.encoding.Base64, private val pad: Boolean) {
        fun encode(src: ByteArray): ByteArray = encodeToString(src).encodeToByteArray()
        fun encodeToString(src: ByteArray): String = codec.encode(src).let { if (pad) it else it.trimEnd('=') }
        fun withoutPadding(): Encoder = Encoder(codec, false)
    }

    class Decoder internal constructor(private val codec: kotlin.io.encoding.Base64) {
        fun decode(src: String): ByteArray = codec.withPadding(kotlin.io.encoding.Base64.PaddingOption.PRESENT_OPTIONAL).decode(src)
        fun decode(src: ByteArray): ByteArray = decode(src.decodeToString())
    }

    fun getEncoder(): Encoder = Encoder(kotlin.io.encoding.Base64.Default, true)
    fun getUrlEncoder(): Encoder = Encoder(kotlin.io.encoding.Base64.UrlSafe, true)
    fun getMimeEncoder(): Encoder = Encoder(kotlin.io.encoding.Base64.Mime, true)
    fun getDecoder(): Decoder = Decoder(kotlin.io.encoding.Base64.Default)
    fun getUrlDecoder(): Decoder = Decoder(kotlin.io.encoding.Base64.UrlSafe)
    fun getMimeDecoder(): Decoder = Decoder(kotlin.io.encoding.Base64.Mime)
}

@kotlin.native.ObjCName("JavaDate") open class Date(var time: Long = System.currentTimeMillis()) : Comparable<Date> {
    fun getTime(): Long = time
    fun before(other: Date): Boolean = time < other.time
    fun after(other: Date): Boolean = time > other.time
    override fun compareTo(other: Date): Int = time.compareTo(other.time)
    override fun equals(other: Any?): Boolean = other is Date && other.time == time
    override fun hashCode(): Int = time.hashCode()
}

object Arrays {
    fun fill(a: ByteArray, v: Byte) = a.fill(v)
    fun fill(a: ByteArray, from: Int, to: Int, v: Byte) = a.fill(v, from, to)
    fun fill(a: ByteArray, from: Int, to: Int, v: Int) = a.fill(v.toByte(), from, to)
    fun fill(a: ShortArray, v: Short) = a.fill(v)
    fun fill(a: ShortArray, from: Int, to: Int, v: Short) = a.fill(v, from, to)
    fun fill(a: IntArray, v: Int) = a.fill(v)
    fun fill(a: IntArray, from: Int, to: Int, v: Int) = a.fill(v, from, to)
    fun fill(a: LongArray, v: Long) = a.fill(v)
    fun fill(a: LongArray, from: Int, to: Int, v: Long) = a.fill(v, from, to)
    fun fill(a: FloatArray, v: Float) = a.fill(v)
    fun fill(a: FloatArray, from: Int, to: Int, v: Float) = a.fill(v, from, to)
    fun fill(a: DoubleArray, v: Double) = a.fill(v)
    fun fill(a: DoubleArray, from: Int, to: Int, v: Double) = a.fill(v, from, to)
    fun fill(a: CharArray, v: Char) = a.fill(v)
    fun fill(a: BooleanArray, v: Boolean) = a.fill(v)
    fun <T> fill(a: Array<T>, v: T) = a.fill(v)
    fun sort(a: IntArray) = a.sort()
    fun sort(a: IntArray, from: Int, to: Int) = a.sort(from, to)
    fun sort(a: FloatArray) = a.sort()
    fun sort(a: FloatArray, from: Int, to: Int) = a.sort(from, to)
    fun sort(a: DoubleArray) = a.sort()
    fun sort(a: LongArray) = a.sort()
    fun equals(a: ByteArray?, b: ByteArray?): Boolean = a.contentEquals(b)
    fun equals(a: ByteArray, aFrom: Int, aTo: Int, b: ByteArray, bFrom: Int, bTo: Int): Boolean =
        aTo - aFrom == bTo - bFrom && (0 until aTo - aFrom).all { a[aFrom + it] == b[bFrom + it] }
    fun equals(a: IntArray?, b: IntArray?): Boolean = a.contentEquals(b)
    fun equals(a: FloatArray?, b: FloatArray?): Boolean = a.contentEquals(b)
    fun hashCode(a: ByteArray?): Int = a.contentHashCode()
    fun hashCode(a: IntArray?): Int = a.contentHashCode()
    fun toString(a: IntArray?): String = a.contentToString()
    fun toString(a: ByteArray?): String = a.contentToString()
    fun copyOf(a: ByteArray, n: Int): ByteArray = a.copyOf(n)
    fun copyOfRange(a: ByteArray, from: Int, to: Int): ByteArray = a.copyOfRange(from, to)
    fun <T> asList(vararg items: T): List<T> = items.toList()
}

class IdentityKey<K>(val key: K) {
    override fun equals(other: Any?): Boolean = other is IdentityKey<*> && other.key === key
    override fun hashCode(): Int = key.identityHashCode()
}

class IdentityHashMap<K, V>(expected: Int = 16) : AbstractMutableMap<K, V>() {
    private val map = LinkedHashMap<IdentityKey<K>, V>(expected)
    override val size: Int get() = map.size
    override fun get(key: K): V? = map[IdentityKey(key)]
    override fun containsKey(key: K): Boolean = map.containsKey(IdentityKey(key))
    override fun put(key: K, value: V): V? = map.put(IdentityKey(key), value)
    override fun remove(key: K): V? = map.remove(IdentityKey(key))
    override fun clear() = map.clear()
    override val entries: MutableSet<MutableMap.MutableEntry<K, V>>
        get() = object : AbstractMutableSet<MutableMap.MutableEntry<K, V>>() {
            override val size: Int get() = map.size
            override fun add(element: MutableMap.MutableEntry<K, V>): Boolean = put(element.key, element.value) == null
            override fun iterator(): MutableIterator<MutableMap.MutableEntry<K, V>> {
                val inner = map.entries.iterator()
                return object : MutableIterator<MutableMap.MutableEntry<K, V>> {
                    override fun hasNext() = inner.hasNext()
                    override fun next(): MutableMap.MutableEntry<K, V> {
                        val e = inner.next()
                        return object : MutableMap.MutableEntry<K, V> {
                            override val key: K get() = e.key.key
                            override val value: V get() = e.value
                            override fun setValue(newValue: V): V = e.setValue(newValue)
                        }
                    }
                    override fun remove() = inner.remove()
                }
            }
        }
}

class TreeMap<K, V>(private val comparator: Comparator<in K>? = null) : AbstractMutableMap<K, V>() {
    private val keyList = ArrayList<K>()
    private val valueList = ArrayList<V>()

    @Suppress("UNCHECKED_CAST")
    private fun cmp(a: K, b: K): Int = comparator?.compare(a, b) ?: (a as Comparable<K>).compareTo(b)
    private fun search(key: K): Int = keyList.binarySearch { cmp(it, key) }

    override val size: Int get() = keyList.size
    override fun get(key: K): V? = search(key).let { if (it >= 0) valueList[it] else null }
    override fun containsKey(key: K): Boolean = search(key) >= 0
    override fun put(key: K, value: V): V? {
        val i = search(key)
        if (i < 0) {
            val at = -i - 1
            keyList.add(at, key)
            valueList.add(at, value)
            return null
        }
        return valueList.set(i, value)
    }

    override fun remove(key: K): V? {
        val i = search(key)
        if (i < 0) return null
        keyList.removeAt(i)
        return valueList.removeAt(i)
    }

    override fun clear() {
        keyList.clear()
        valueList.clear()
    }

    fun firstKey(): K = keyList.firstOrNull() ?: throw NoSuchElementException()
    fun lastKey(): K = keyList.lastOrNull() ?: throw NoSuchElementException()
    fun floorKey(key: K): K? = search(key).let { if (it >= 0) keyList[it] else keyList.getOrNull(-it - 2) }
    fun ceilingKey(key: K): K? = search(key).let { if (it >= 0) keyList[it] else keyList.getOrNull(-it - 1) }
    fun lowerKey(key: K): K? = search(key).let { if (it >= 0) keyList.getOrNull(it - 1) else keyList.getOrNull(-it - 2) }
    fun higherKey(key: K): K? = search(key).let { if (it >= 0) keyList.getOrNull(it + 1) else keyList.getOrNull(-it - 1) }
    private fun entryOf(key: K?): MutableMap.MutableEntry<K, V>? = key?.let { k ->
        val i = search(k)
        if (i < 0) null else entryAt(keyList[i])
    }
    private fun entryAt(k: K): MutableMap.MutableEntry<K, V> = object : MutableMap.MutableEntry<K, V> {
        override val key: K get() = k
        @Suppress("UNCHECKED_CAST")
        override val value: V get() = get(k) as V
        override fun setValue(newValue: V): V = put(k, newValue) as V
    }
    fun floorEntry(key: K) = entryOf(floorKey(key))
    fun ceilingEntry(key: K) = entryOf(ceilingKey(key))
    fun firstEntry() = entryOf(keyList.firstOrNull())
    fun lastEntry() = entryOf(keyList.lastOrNull())

    override val entries: MutableSet<MutableMap.MutableEntry<K, V>>
        get() = object : AbstractMutableSet<MutableMap.MutableEntry<K, V>>() {
            override val size: Int get() = keyList.size
            override fun add(element: MutableMap.MutableEntry<K, V>): Boolean = put(element.key, element.value) == null
            override fun iterator(): MutableIterator<MutableMap.MutableEntry<K, V>> {
                val inner = keyList.toList().iterator()
                var last: K? = null
                return object : MutableIterator<MutableMap.MutableEntry<K, V>> {
                    override fun hasNext() = inner.hasNext()
                    override fun next(): MutableMap.MutableEntry<K, V> {
                        val k = inner.next()
                        last = k
                        return entryAt(k)
                    }
                    @Suppress("UNCHECKED_CAST")
                    override fun remove() {
                        this@TreeMap.remove(last as K)
                    }
                }
            }
        }
}

class PriorityQueue<E>(initialCapacity: Int = 11, private val comparator: Comparator<in E>? = null) : AbstractMutableCollection<E>() {
    constructor(comparator: Comparator<in E>) : this(11, comparator)
    private val heap = ArrayList<E>(initialCapacity)

    @Suppress("UNCHECKED_CAST")
    private fun cmp(a: E, b: E): Int = comparator?.compare(a, b) ?: (a as Comparable<E>).compareTo(b)

    override val size: Int get() = heap.size
    override fun add(element: E): Boolean = offer(element)
    fun offer(e: E): Boolean {
        heap.add(e)
        var i = heap.size - 1
        while (i > 0) {
            val p = (i - 1) / 2
            if (cmp(heap[i], heap[p]) >= 0) break
            heap[i] = heap[p].also { heap[p] = heap[i] }
            i = p
        }
        return true
    }

    fun peek(): E? = heap.firstOrNull()
    fun poll(): E? {
        if (heap.isEmpty()) return null
        val top = heap[0]
        val last = heap.removeAt(heap.size - 1)
        if (heap.isNotEmpty()) {
            heap[0] = last
            var i = 0
            while (true) {
                val l = 2 * i + 1
                val r = l + 1
                var m = i
                if (l < heap.size && cmp(heap[l], heap[m]) < 0) m = l
                if (r < heap.size && cmp(heap[r], heap[m]) < 0) m = r
                if (m == i) break
                heap[i] = heap[m].also { heap[m] = heap[i] }
                i = m
            }
        }
        return top
    }

    fun remove(): E = poll() ?: throw NoSuchElementException()
    override fun clear() = heap.clear()
    override fun iterator(): MutableIterator<E> = heap.toMutableList().iterator()
}

object Collections {
    fun <T> synchronizedSet(set: MutableSet<T>): MutableSet<T> = java.util.concurrent.SynchronizedSet(set)
    fun <T> synchronizedList(list: MutableList<T>): MutableList<T> = object : AbstractMutableList<T>() {
        override val size: Int get() = synchronized(list) { list.size }
        override fun get(index: Int): T = synchronized(list) { list[index] }
        override fun add(index: Int, element: T) = synchronized(list) { list.add(index, element) }
        override fun removeAt(index: Int): T = synchronized(list) { list.removeAt(index) }
        override fun set(index: Int, element: T): T = synchronized(list) { list.set(index, element) }
        override fun clear() = synchronized(list) { list.clear() }
        override fun iterator(): MutableIterator<T> {
            val snapshot = synchronized(list) { list.toMutableList() }.iterator()
            var last: T? = null
            var hasLast = false
            return object : MutableIterator<T> {
                override fun hasNext() = snapshot.hasNext()
                override fun next(): T = snapshot.next().also { last = it; hasLast = true }
                override fun remove() { if (hasLast) synchronized(list) { list.remove(last) } }
            }
        }
    }
    fun <K, V> synchronizedMap(map: MutableMap<K, V>): MutableMap<K, V> = object : AbstractMutableMap<K, V>() {
        override val size: Int get() = synchronized(map) { map.size }
        override fun get(key: K): V? = synchronized(map) { map[key] }
        override fun containsKey(key: K): Boolean = synchronized(map) { map.containsKey(key) }
        override fun put(key: K, value: V): V? = synchronized(map) { map.put(key, value) }
        override fun remove(key: K): V? = synchronized(map) { map.remove(key) }
        override fun clear() = synchronized(map) { map.clear() }
        override val entries: MutableSet<MutableMap.MutableEntry<K, V>>
            get() = object : AbstractMutableSet<MutableMap.MutableEntry<K, V>>() {
                override val size: Int get() = synchronized(map) { map.size }
                override fun add(element: MutableMap.MutableEntry<K, V>): Boolean = synchronized(map) {
                    val had = map.containsKey(element.key)
                    val prev = map.put(element.key, element.value)
                    !had || prev != element.value
                }
                override fun iterator(): MutableIterator<MutableMap.MutableEntry<K, V>> {
                    val snapshot = synchronized(map) { map.entries.map { it.key to it.value } }.iterator()
                    var last: K? = null
                    var hasLast = false
                    return object : MutableIterator<MutableMap.MutableEntry<K, V>> {
                        override fun hasNext() = snapshot.hasNext()
                        override fun next(): MutableMap.MutableEntry<K, V> {
                            val (k, v) = snapshot.next()
                            last = k
                            hasLast = true
                            return object : MutableMap.MutableEntry<K, V> {
                                override val key: K get() = k
                                override val value: V get() = v
                                @Suppress("UNCHECKED_CAST")
                                override fun setValue(newValue: V): V = synchronized(map) { map.put(k, newValue) as V }
                            }
                        }
                        override fun remove() {
                            if (hasLast) synchronized(map) {
                                @Suppress("UNCHECKED_CAST")
                                map.remove(last as K)
                            }
                        }
                    }
                }
            }
    }
    fun <T> newSetFromMap(map: MutableMap<T, Boolean>): MutableSet<T> = object : AbstractMutableSet<T>() {
        override val size: Int get() = map.size
        override fun add(element: T): Boolean = map.put(element, true) == null
        override fun remove(element: T): Boolean = map.remove(element) != null
        override fun contains(element: T): Boolean = map.containsKey(element)
        override fun clear() = map.clear()
        override fun iterator(): MutableIterator<T> = map.keys.iterator()
    }
    fun <T> emptyList(): List<T> = kotlin.collections.emptyList()
    fun <T> unmodifiableList(list: List<T>): List<T> = list
    fun <T> unmodifiableSet(set: Set<T>): Set<T> = set
    fun <K, V> unmodifiableMap(map: Map<K, V>): Map<K, V> = map
}

@kotlin.native.ObjCName("JavaProperties") open class Properties(private val map: LinkedHashMap<Any, Any> = LinkedHashMap()) : MutableMap<Any, Any> by map {
    fun getProperty(key: String): String? = this[key] as? String
    fun getProperty(key: String, fallback: String): String = getProperty(key) ?: fallback
    fun setProperty(key: String, value: String): Any? = put(key, value)
    fun stringPropertyNames(): Set<String> = keys.map { it.toString() }.toSet()
    fun load(input: java.io.InputStream) {
        val lines = input.bufferedReader().readLines()
        if (lines.firstOrNull() != ESCAPED) {
            lines.map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("!") }.forEach {
                val i = it.indexOfFirst { c -> c == '=' || c == ':' }
                if (i > 0) put(it.substring(0, i).trim(), it.substring(i + 1).trim())
            }
            return
        }
        for (line in lines) {
            if (line.isEmpty() || line[0] == '#' || line[0] == '!') continue
            val key = StringBuilder()
            val value = StringBuilder()
            var into = key
            var i = 0
            while (i < line.length) {
                val c = line[i++]
                if (c == '\\' && i < line.length) {
                    into.append(when (val n = line[i++]) { 'n' -> '\n'; 'r' -> '\r'; 't' -> '\t'; else -> n })
                } else if (into === key && (c == '=' || c == ':')) into = value else into.append(c)
            }
            put(key.toString(), value.toString())
        }
    }
    fun store(out: java.io.OutputStream, comments: String?) {
        val text = StringBuilder(ESCAPED).append('\n')
        for ((k, v) in entries) text.append(escape(k.toString(), true)).append('=').append(escape(v.toString(), false)).append('\n')
        out.write(text.toString().encodeToByteArray())
    }

    private fun escape(s: String, key: Boolean) = buildString {
        s.forEachIndexed { i, c ->
            when {
                c == '\\' -> append("\\\\")
                c == '\n' -> append("\\n")
                c == '\r' -> append("\\r")
                c == '\t' -> append("\\t")
                key && (c == '=' || c == ':' || (i == 0 && (c == '#' || c == '!'))) -> append('\\').append(c)
                else -> append(c)
            }
        }
    }

    private companion object {
        const val ESCAPED = "#escaped"
    }
}

class Enumeration<T>(items: List<T>) {
    private val it = items.iterator()
    fun hasMoreElements(): Boolean = it.hasNext()
    fun nextElement(): T = it.next()
    fun toList(): List<T> {
        val out = ArrayList<T>()
        while (it.hasNext()) out += it.next()
        return out
    }
}
