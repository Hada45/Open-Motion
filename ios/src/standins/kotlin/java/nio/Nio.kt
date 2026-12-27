package java.nio

class ByteOrder private constructor(private val name: String) {
    override fun toString() = name

    companion object {
        @OptIn(kotlin.experimental.ExperimentalObjCRefinement::class) @kotlin.native.HiddenFromObjC val BIG_ENDIAN = ByteOrder("BIG_ENDIAN")
        @OptIn(kotlin.experimental.ExperimentalObjCRefinement::class) @kotlin.native.HiddenFromObjC val LITTLE_ENDIAN = ByteOrder("LITTLE_ENDIAN")
        fun nativeOrder(): ByteOrder = LITTLE_ENDIAN
    }
}

open class BufferUnderflowException : RuntimeException()
open class BufferOverflowException : RuntimeException()
open class ReadOnlyBufferException : UnsupportedOperationException()

@kotlin.native.ObjCName("JavaBuffer") abstract class Buffer(internal var cap: Int) {
    var pos = 0
    var lim = cap
    var markAt = -1

    fun capacity(): Int = cap
    fun position(): Int = pos
    open fun position(newPosition: Int): Buffer = apply {
        require(newPosition in 0..lim) { "position $newPosition" }
        pos = newPosition
    }
    fun limit(): Int = lim
    open fun limit(newLimit: Int): Buffer = apply {
        require(newLimit in 0..cap) { "limit $newLimit" }
        lim = newLimit
        if (pos > lim) pos = lim
    }
    open fun mark(): Buffer = apply { markAt = pos }
    open fun reset(): Buffer = apply { pos = markAt.also { check(it >= 0) { "no mark" } } }
    open fun clear(): Buffer = apply { pos = 0; lim = cap; markAt = -1 }
    open fun flip(): Buffer = apply { lim = pos; pos = 0; markAt = -1 }
    open fun rewind(): Buffer = apply { pos = 0; markAt = -1 }
    fun remaining(): Int = lim - pos
    fun hasRemaining(): Boolean = pos < lim
    open val isDirect: Boolean get() = false
    open val isReadOnly: Boolean get() = false
    open fun hasArray(): Boolean = true

    fun next(n: Int): Int {
        if (lim - pos < n) throw BufferUnderflowException()
        return pos.also { pos += n }
    }
    fun nextPut(n: Int): Int {
        if (isReadOnly) throw ReadOnlyBufferException()
        if (lim - pos < n) throw BufferOverflowException()
        return pos.also { pos += n }
    }
}

open class ByteBuffer internal constructor(internal val hb: ByteArray, internal val offset: Int, capacity: Int, private val direct: Boolean, private val readOnly: Boolean = false) : Buffer(capacity), Comparable<ByteBuffer> {
    private var bigEndian = true

    override val isDirect: Boolean get() = direct
    override val isReadOnly: Boolean get() = readOnly
    override fun position(newPosition: Int): ByteBuffer = apply { super.position(newPosition) }
    override fun limit(newLimit: Int): ByteBuffer = apply { super.limit(newLimit) }
    override fun mark(): ByteBuffer = apply { super.mark() }
    override fun reset(): ByteBuffer = apply { super.reset() }
    override fun clear(): ByteBuffer = apply { super.clear() }
    override fun flip(): ByteBuffer = apply { super.flip() }
    override fun rewind(): ByteBuffer = apply { super.rewind() }

    fun order(): ByteOrder = if (bigEndian) ByteOrder.BIG_ENDIAN else ByteOrder.LITTLE_ENDIAN
    fun order(order: ByteOrder): ByteBuffer = apply { bigEndian = order == ByteOrder.BIG_ENDIAN }
    fun array(): ByteArray = hb
    fun arrayOffset(): Int = offset

    private fun at(index: Int, size: Int = 1): Int {
        if (index < 0 || size < 0 || size > lim - index) throw IndexOutOfBoundsException("index $index")
        return offset + index
    }

    private fun checkWrite() {
        if (readOnly) throw ReadOnlyBufferException()
    }

    fun get(): Byte = hb[offset + next(1)]
    fun get(index: Int): Byte = hb[at(index)]
    fun get(dst: ByteArray): ByteBuffer = get(dst, 0, dst.size)
    fun get(dst: ByteArray, off: Int, len: Int): ByteBuffer = apply {
        val p = next(len)
        hb.copyInto(dst, off, offset + p, offset + p + len)
    }
    fun get(index: Int, dst: ByteArray): ByteBuffer = apply {
        val p = at(index, dst.size)
        hb.copyInto(dst, 0, p, p + dst.size)
    }

    fun put(b: Byte): ByteBuffer = apply { checkWrite(); hb[offset + nextPut(1)] = b }
    fun put(index: Int, b: Byte): ByteBuffer = apply { checkWrite(); hb[at(index)] = b }
    fun put(src: ByteArray): ByteBuffer = put(src, 0, src.size)
    fun put(src: ByteArray, off: Int, len: Int): ByteBuffer = apply {
        checkWrite()
        val p = nextPut(len)
        src.copyInto(hb, offset + p, off, off + len)
    }
    fun put(src: ByteBuffer): ByteBuffer = apply {
        checkWrite()
        val n = src.remaining()
        val p = nextPut(n)
        src.hb.copyInto(hb, offset + p, src.offset + src.pos, src.offset + src.pos + n)
        src.pos += n
    }

    private fun readLong(at: Int, bytes: Int): Long {
        var v = 0L
        if (bigEndian) for (i in 0 until bytes) v = (v shl 8) or (hb[at + i].toLong() and 0xff)
        else for (i in bytes - 1 downTo 0) v = (v shl 8) or (hb[at + i].toLong() and 0xff)
        return v
    }

    private fun writeLong(at: Int, bytes: Int, value: Long) {
        for (i in 0 until bytes) {
            val shift = if (bigEndian) 8 * (bytes - 1 - i) else 8 * i
            hb[at + i] = (value ushr shift).toByte()
        }
    }

    fun getShort(): Short = readLong(offset + next(2), 2).toShort()
    fun getShort(index: Int): Short = readLong(at(index, 2), 2).toShort()
    fun getChar(): Char = readLong(offset + next(2), 2).toInt().toChar()
    fun getInt(): Int = readLong(offset + next(4), 4).toInt()
    fun getInt(index: Int): Int = readLong(at(index, 4), 4).toInt()
    fun getLong(): Long = readLong(offset + next(8), 8)
    fun getLong(index: Int): Long = readLong(at(index, 8), 8)
    fun getFloat(): Float = Float.fromBits(getInt())
    fun getFloat(index: Int): Float = Float.fromBits(getInt(index))
    fun getDouble(): Double = Double.fromBits(getLong())
    fun getDouble(index: Int): Double = Double.fromBits(getLong(index))
    val short: Short get() = getShort()
    val int: Int get() = getInt()
    val long: Long get() = getLong()
    val float: Float get() = getFloat()
    val double: Double get() = getDouble()

    fun putShort(v: Short): ByteBuffer = apply { checkWrite(); writeLong(offset + nextPut(2), 2, v.toLong()) }
    fun putShort(index: Int, v: Short): ByteBuffer = apply { checkWrite(); writeLong(at(index, 2), 2, v.toLong()) }
    fun putChar(v: Char): ByteBuffer = apply { checkWrite(); writeLong(offset + nextPut(2), 2, v.code.toLong()) }
    fun putInt(v: Int): ByteBuffer = apply { checkWrite(); writeLong(offset + nextPut(4), 4, v.toLong()) }
    fun putInt(index: Int, v: Int): ByteBuffer = apply { checkWrite(); writeLong(at(index, 4), 4, v.toLong()) }
    fun putLong(v: Long): ByteBuffer = apply { checkWrite(); writeLong(offset + nextPut(8), 8, v) }
    fun putLong(index: Int, v: Long): ByteBuffer = apply { checkWrite(); writeLong(at(index, 8), 8, v) }
    fun putFloat(v: Float): ByteBuffer = putInt(v.toRawBits())
    fun putFloat(index: Int, v: Float): ByteBuffer = putInt(index, v.toRawBits())
    fun putDouble(v: Double): ByteBuffer = putLong(v.toRawBits())
    fun putDouble(index: Int, v: Double): ByteBuffer = putLong(index, v.toRawBits())

    fun slice(): ByteBuffer = ByteBuffer(hb, offset + pos, remaining(), direct, readOnly).order(order())
    fun slice(index: Int, length: Int): ByteBuffer = ByteBuffer(hb, offset + index, length, direct, readOnly).order(order())
    fun duplicate(): ByteBuffer = ByteBuffer(hb, offset, cap, direct, readOnly).also {
        it.pos = pos
        it.lim = lim
        it.markAt = markAt
        it.bigEndian = bigEndian
    }
    fun asReadOnlyBuffer(): ByteBuffer = ByteBuffer(hb, offset, cap, direct, readOnly = true).also {
        it.pos = pos
        it.lim = lim
        it.markAt = markAt
        it.bigEndian = bigEndian
    }
    fun compact(): ByteBuffer = apply {
        checkWrite()
        val n = remaining()
        hb.copyInto(hb, offset, offset + pos, offset + lim)
        pos = n
        lim = cap
        markAt = -1
    }

    fun asFloatBuffer(): FloatBuffer = FloatBuffer(this, remaining() / 4)
    fun asShortBuffer(): ShortBuffer = ShortBuffer(this, remaining() / 2)
    fun asIntBuffer(): IntBuffer = IntBuffer(this, remaining() / 4)

    override fun compareTo(other: ByteBuffer): Int {
        val n = minOf(remaining(), other.remaining())
        for (i in 0 until n) {
            val c = get(pos + i).compareTo(other.get(other.pos + i))
            if (c != 0) return c
        }
        return remaining() - other.remaining()
    }

    override fun equals(other: Any?): Boolean = other is ByteBuffer && compareTo(other) == 0
    override fun hashCode(): Int {
        var h = 1
        for (i in lim - 1 downTo pos) h = 31 * h + get(i)
        return h
    }

    companion object {
        fun allocate(capacity: Int): ByteBuffer = ByteBuffer(ByteArray(capacity), 0, capacity, false)
        fun allocateDirect(capacity: Int): ByteBuffer = ByteBuffer(ByteArray(capacity), 0, capacity, true)
        fun wrap(array: ByteArray): ByteBuffer = ByteBuffer(array, 0, array.size, false)
        fun wrap(array: ByteArray, offset: Int, length: Int): ByteBuffer = ByteBuffer(array, 0, array.size, false).also {
            it.pos = offset
            it.lim = offset + length
        }
    }
}

class MappedByteBuffer internal constructor(hb: ByteArray, readOnly: Boolean = false, private val flush: (ByteArray) -> Unit) : ByteBuffer(hb, 0, hb.size, true, readOnly) {
    fun force(): MappedByteBuffer = apply { flush(hb) }
    fun load(): MappedByteBuffer = this
    fun isLoaded(): Boolean = true
}

class FloatBuffer internal constructor(private val bytes: ByteBuffer, capacity: Int) : Buffer(capacity) {
    private val base = bytes.position()
    fun get(): Float = bytes.getFloat(base + 4 * next(1))
    fun get(index: Int): Float = bytes.getFloat(base + 4 * index)
    fun get(dst: FloatArray): FloatBuffer = apply { for (i in dst.indices) dst[i] = get() }
    fun get(dst: FloatArray, off: Int, len: Int): FloatBuffer = apply { for (i in off until off + len) dst[i] = get() }
    fun put(v: Float): FloatBuffer = apply { bytes.putFloat(base + 4 * nextPut(1), v) }
    fun put(index: Int, v: Float): FloatBuffer = apply { bytes.putFloat(base + 4 * index, v) }
    fun put(src: FloatArray): FloatBuffer = apply { src.forEach { put(it) } }
    fun put(src: FloatArray, off: Int, len: Int): FloatBuffer = apply { for (i in off until off + len) put(src[i]) }
}

class ShortBuffer internal constructor(private val bytes: ByteBuffer, capacity: Int) : Buffer(capacity) {
    private val base = bytes.position()
    fun get(): Short = bytes.getShort(base + 2 * next(1))
    fun get(index: Int): Short = bytes.getShort(base + 2 * index)
    fun get(dst: ShortArray): ShortBuffer = apply { for (i in dst.indices) dst[i] = get() }
    fun get(dst: ShortArray, off: Int, len: Int): ShortBuffer = apply { for (i in off until off + len) dst[i] = get() }
    fun put(v: Short): ShortBuffer = apply { bytes.putShort(base + 2 * nextPut(1), v) }
    fun put(index: Int, v: Short): ShortBuffer = apply { bytes.putShort(base + 2 * index, v) }
    fun put(src: ShortArray): ShortBuffer = apply { src.forEach { put(it) } }
    fun put(src: ShortArray, off: Int, len: Int): ShortBuffer = apply { for (i in off until off + len) put(src[i]) }
}

class IntBuffer internal constructor(private val bytes: ByteBuffer, capacity: Int) : Buffer(capacity) {
    private val base = bytes.position()
    fun get(): Int = bytes.getInt(base + 4 * next(1))
    fun get(index: Int): Int = bytes.getInt(base + 4 * index)
    fun get(dst: IntArray): IntBuffer = apply { for (i in dst.indices) dst[i] = get() }
    fun put(v: Int): IntBuffer = apply { bytes.putInt(base + 4 * nextPut(1), v) }
    fun put(index: Int, v: Int): IntBuffer = apply { bytes.putInt(base + 4 * index, v) }
    fun put(src: IntArray): IntBuffer = apply { src.forEach { put(it) } }
}
