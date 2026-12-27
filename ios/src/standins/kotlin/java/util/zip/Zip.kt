@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package java.util.zip

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.charset.Charset
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.free
import kotlinx.cinterop.nativeHeap
import kotlinx.cinterop.plus
import kotlinx.cinterop.ptr
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.posix.memcpy
import platform.zlib.Z_BUF_ERROR
import platform.zlib.Z_DEFAULT_STRATEGY
import platform.zlib.Z_DEFLATED
import platform.zlib.Z_FINISH
import platform.zlib.Z_FULL_FLUSH
import platform.zlib.Z_NEED_DICT
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.Z_SYNC_FLUSH
import platform.zlib.crc32
import platform.zlib.deflate
import platform.zlib.deflateEnd
import platform.zlib.deflateInit2_
import platform.zlib.deflateReset
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.inflateReset
import platform.zlib.zlibVersion
import platform.zlib.z_stream

open class ZipException(message: String? = null) : IOException(message)
open class DataFormatException(message: String? = null) : Exception(message)

class CRC32 {
    private var crc = 0uL
    val value: Long get() = crc.toLong()
    fun update(b: Int) = update(byteArrayOf(b.toByte()), 0, 1)
    fun update(b: ByteArray) = update(b, 0, b.size)
    fun update(b: ByteArray, off: Int, len: Int) {
        checkRange(b.size, off, len)
        if (len > 0) b.usePinned { crc = crc32(crc, it.addressOf(off).reinterpretU(), len.convert()) }
    }
    fun reset() {
        crc = 0uL
    }
}

@Suppress("NOTHING_TO_INLINE")
private inline fun CPointer<kotlinx.cinterop.ByteVar>.reinterpretU(): CPointer<UByteVar> = kotlinx.cinterop.interpretCPointer(this.rawValue)!!

private fun checkRange(size: Int, off: Int, len: Int) {
    if (off < 0 || len < 0 || len > size - off) throw IndexOutOfBoundsException()
}

private class NativeInput {
    var data: CPointer<UByteVar>? = null
    var capacity = 0
    fun load(stream: z_stream, b: ByteArray, off: Int, len: Int) {
        checkRange(b.size, off, len)
        if (len > capacity) {
            data?.let { nativeHeap.free(it) }
            capacity = maxOf(len, 8192)
            data = nativeHeap.allocArray<UByteVar>(capacity)
        }
        if (len > 0) b.usePinned { memcpy(data, it.addressOf(off), len.convert()) }
        stream.next_in = data
        stream.avail_in = len.convert()
    }
    fun free() {
        data?.let { nativeHeap.free(it) }
        data = null
    }
}

open class Inflater(nowrap: Boolean = false) {
    constructor(nowrap: Boolean, gzip: Boolean) : this(nowrap) {
        reinit(if (gzip) 31 else 15)
    }

    private val stream = nativeHeap.alloc<z_stream>()
    private val input = NativeInput()
    private var done = false
    private var dictionary = false
    private var ended = false
    private var started = false

    init {
        reinit(if (nowrap) -15 else 15)
    }

    private fun reinit(bits: Int) {
        if (started) inflateEnd(stream.ptr)
        stream.zalloc = null
        stream.zfree = null
        stream.opaque = null
        stream.avail_in = 0u
        stream.next_in = null
        check(inflateInit2_(stream.ptr, bits, zlibVersion()?.toKString(), sizeOf<z_stream>().toInt()) == Z_OK)
        started = true
    }

    fun setInput(b: ByteArray) = setInput(b, 0, b.size)
    fun setInput(b: ByteArray, off: Int, len: Int) = input.load(stream, b, off, len)
    fun needsInput(): Boolean = stream.avail_in == 0u && !done
    fun needsDictionary(): Boolean = dictionary
    fun finished(): Boolean = done
    val remaining: Int get() = stream.avail_in.toInt()
    fun getRemaining(): Int = remaining
    val bytesRead: Long get() = stream.total_in.toLong()
    val bytesWritten: Long get() = stream.total_out.toLong()
    val totalIn: Int get() = bytesRead.toInt()
    val totalOut: Int get() = bytesWritten.toInt()

    fun inflate(b: ByteArray): Int = inflate(b, 0, b.size)
    fun inflate(b: ByteArray, off: Int, len: Int): Int {
        checkRange(b.size, off, len)
        if (len == 0 || done) return 0
        val before = stream.total_out
        val code = b.usePinned {
            stream.next_out = it.addressOf(off).reinterpretU()
            stream.avail_out = len.convert()
            inflate(stream.ptr, Z_NO_FLUSH)
        }
        stream.next_out = null
        when (code) {
            Z_STREAM_END -> done = true
            Z_NEED_DICT -> dictionary = true
            Z_OK, Z_BUF_ERROR -> Unit
            else -> throw DataFormatException(stream.msg?.toKString() ?: "invalid data ($code)")
        }
        return (stream.total_out - before).toInt()
    }

    fun reset() {
        inflateReset(stream.ptr)
        stream.avail_in = 0u
        stream.next_in = null
        done = false
        dictionary = false
    }

    fun end() {
        if (!ended) {
            ended = true
            inflateEnd(stream.ptr)
            input.free()
            nativeHeap.free(stream)
        }
    }
}

open class Deflater(level: Int = DEFAULT_COMPRESSION, nowrap: Boolean = false) {
    private val stream = nativeHeap.alloc<z_stream>()
    private val input = NativeInput()
    private var finishing = false
    private var done = false
    private var ended = false

    init {
        stream.zalloc = null
        stream.zfree = null
        stream.opaque = null
        check(deflateInit2_(stream.ptr, level, Z_DEFLATED, if (nowrap) -15 else 15, 8, Z_DEFAULT_STRATEGY, zlibVersion()?.toKString(), sizeOf<z_stream>().toInt()) == Z_OK)
    }

    fun setInput(b: ByteArray) = setInput(b, 0, b.size)
    fun setInput(b: ByteArray, off: Int, len: Int) = input.load(stream, b, off, len)
    fun setLevel(level: Int) = Unit
    fun needsInput(): Boolean = stream.avail_in == 0u
    fun finish() {
        finishing = true
    }
    fun finished(): Boolean = done
    val bytesRead: Long get() = stream.total_in.toLong()
    val bytesWritten: Long get() = stream.total_out.toLong()

    fun deflate(b: ByteArray): Int = deflate(b, 0, b.size, NO_FLUSH)
    fun deflate(b: ByteArray, off: Int, len: Int): Int = deflate(b, off, len, NO_FLUSH)
    fun deflate(b: ByteArray, off: Int, len: Int, flush: Int): Int {
        checkRange(b.size, off, len)
        if (len == 0 || done) return 0
        val before = stream.total_out
        val code = b.usePinned {
            stream.next_out = it.addressOf(off).reinterpretU()
            stream.avail_out = len.convert()
            val mode = when {
                finishing -> Z_FINISH
                flush == SYNC_FLUSH -> Z_SYNC_FLUSH
                flush == FULL_FLUSH -> Z_FULL_FLUSH
                else -> Z_NO_FLUSH
            }
            deflate(stream.ptr, mode)
        }
        stream.next_out = null
        if (code == Z_STREAM_END) done = true
        return (stream.total_out - before).toInt()
    }

    fun reset() {
        deflateReset(stream.ptr)
        stream.avail_in = 0u
        stream.next_in = null
        finishing = false
        done = false
    }

    fun end() {
        if (!ended) {
            ended = true
            deflateEnd(stream.ptr)
            input.free()
            nativeHeap.free(stream)
        }
    }

    companion object {
        const val DEFAULT_COMPRESSION = -1
        const val NO_COMPRESSION = 0
        const val BEST_SPEED = 1
        const val BEST_COMPRESSION = 9
        const val DEFLATED = 8
        const val NO_FLUSH = 0
        const val SYNC_FLUSH = 2
        const val FULL_FLUSH = 3
    }
}

open class InflaterInputStream(input: InputStream, protected val inf: Inflater = Inflater(), size: Int = 512) : FilterInputStream(input) {
    protected val buf = ByteArray(size)
    private var eof = false

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (true) {
            if (inf.finished() || inf.needsDictionary()) return -1
            if (inf.needsInput()) {
                if (eof) throw EOFException("Unexpected end of ZLIB input stream")
                val n = `in`.read(buf, 0, buf.size)
                if (n < 0) {
                    eof = true
                    continue
                }
                inf.setInput(buf, 0, n)
            }
            val got = try {
                inf.inflate(b, off, len)
            } catch (e: DataFormatException) {
                throw ZipException(e.message)
            }
            if (got > 0) return got
        }
    }

    override fun available(): Int = if (inf.finished()) 0 else 1
    override fun close() {
        inf.end()
        super.close()
    }
}

class GZIPInputStream(input: InputStream, size: Int = 512) : InflaterInputStream(input, Inflater(false, true), size)

open class DeflaterOutputStream(out: OutputStream, given: Deflater? = null, size: Int = 512) : FilterOutputStream(out) {
    protected val def: Deflater = given ?: Deflater()
    var owns = given == null
    private var closed = false
    protected val buf = ByteArray(size)

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
    override fun write(b: ByteArray, off: Int, len: Int) {
        if (closed || def.finished()) throw IOException("write beyond end of stream")
        checkRange(b.size, off, len)
        if (len == 0) return
        def.setInput(b, off, len)
        while (!def.needsInput()) drain()
    }

    private fun drain() {
        val n = def.deflate(buf, 0, buf.size)
        if (n > 0) out.write(buf, 0, n)
    }

    open fun finish() {
        if (!def.finished()) {
            def.finish()
            while (!def.finished()) drain()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            finish()
        } finally {
            if (owns) def.end()
            out.close()
        }
    }
}

class GZIPOutputStream(out: OutputStream) : DeflaterOutputStream(out, Deflater(Deflater.DEFAULT_COMPRESSION, true), 512) {
    private val crc = CRC32()
    private var size = 0L

    init {
        owns = true
        out.write(byteArrayOf(0x1f, 0x8b.toByte(), 8, 0, 0, 0, 0, 0, 0, 0xff.toByte()))
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        super.write(b, off, len)
        crc.update(b, off, len)
        size += len
    }

    override fun finish() {
        if (def.finished()) return
        super.finish()
        val c = crc.value
        out.write(ByteArray(8) { i -> if (i < 4) (c shr (8 * i)).toByte() else (size shr (8 * (i - 4))).toByte() })
    }
}

open class ZipEntry(val name: String) {
    var time: Long = -1
    var size: Long = -1
    var compressedSize: Long = -1
    var crc: Long = -1
    var method: Int = -1
    var extra: ByteArray? = null
    var comment: String? = null
    var offset: Long = 0
    var flags: Int = 0
    val isDirectory: Boolean get() = name.endsWith("/")
    override fun toString(): String = name

    companion object {
        const val STORED = 0
        const val DEFLATED = 8
    }
}

private fun dosTime(millis: Long): Int {
    val t = java.time.Instant.ofEpochMilli(if (millis < 0) System.currentTimeMillis() else millis).atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
    val d = t.toLocalDate()
    if (d.year < 1980) return (1 shl 21) or (1 shl 16)
    return ((d.year - 1980) shl 25) or (d.monthValue shl 21) or (d.dayOfMonth shl 16) or (t.hour shl 11) or (t.minute shl 5) or (t.second shr 1)
}

private fun javaTime(dos: Long): Long {
    val d = dos.toInt()
    val month = (d ushr 21) and 0xf
    val day = (d ushr 16) and 0x1f
    if (month !in 1..12 || day == 0) return -1
    val date = runCatching { java.time.LocalDate.of((d ushr 25) + 1980, month, day) }.getOrNull() ?: return -1
    return java.time.LocalDateTime(date, (d ushr 11) and 0x1f, (d ushr 5) and 0x3f, (d and 0x1f) * 2, 0).epochMillis(java.time.ZoneId.systemDefault())
}

private const val ZIP64_MAGIC = 0xFFFFFFFFL

private fun le16(b: ByteArray, at: Int): Int = (b[at].toInt() and 0xff) or ((b[at + 1].toInt() and 0xff) shl 8)
private fun le32(b: ByteArray, at: Int): Long = le16(b, at).toLong() or (le16(b, at + 2).toLong() shl 16)
private fun le64(b: ByteArray, at: Int): Long = le32(b, at) or (le32(b, at + 4) shl 32)

private fun readZip64(extra: ByteArray, e: ZipEntry) {
    var p = 0
    while (p + 4 <= extra.size) {
        val id = le16(extra, p)
        val end = p + 4 + le16(extra, p + 2)
        if (end > extra.size) return
        if (id == 1) {
            var q = p + 4
            if (e.size == ZIP64_MAGIC && q + 8 <= end) e.size = le64(extra, q).also { q += 8 }
            if (e.compressedSize == ZIP64_MAGIC && q + 8 <= end) e.compressedSize = le64(extra, q).also { q += 8 }
            if (e.offset == ZIP64_MAGIC && q + 8 <= end) e.offset = le64(extra, q).also { q += 8 }
            return
        }
        p = end
    }
}

open class ZipInputStream(input: InputStream, private val charset: Charset = Charsets.UTF_8) : InputStream() {
    private val src = java.io.PushbackInputStream(input, 65536)
    private var entry: ZipEntry? = null
    private var inflater: Inflater? = null
    private var left = 0L
    private var entryEof = true
    private val buffer = ByteArray(8192)
    private val crc = CRC32()

    val nextEntry: ZipEntry? get() = getNextEntry()

    fun getNextEntry(): ZipEntry? {
        if (entry != null) closeEntry()
        val head = ByteArray(30)
        if (src.readNBytes(head, 0, 4) < 4) return null
        if (le32(head, 0) != 0x04034b50L) return null
        if (src.readNBytes(head, 4, 26) < 26) throw ZipException("truncated header")
        val flags = le16(head, 6)
        val method = le16(head, 8)
        val nameLen = le16(head, 26)
        val extraLen = le16(head, 28)
        val nameBytes = ByteArray(nameLen).also { if (src.readNBytes(it, 0, nameLen) < nameLen) throw ZipException("truncated name") }
        val extra = ByteArray(extraLen).also { if (src.readNBytes(it, 0, extraLen) < extraLen) throw ZipException("truncated extra") }
        val e = ZipEntry(if (flags and 0x800 != 0) nameBytes.decodeToString() else String(nameBytes, charset))
        e.flags = flags
        e.method = method
        e.time = javaTime(le32(head, 10))
        e.crc = le32(head, 14)
        e.compressedSize = le32(head, 18)
        e.size = le32(head, 22)
        e.extra = extra
        readZip64(extra, e)
        entry = e
        entryEof = false
        crc.reset()
        when (method) {
            ZipEntry.STORED -> {
                if (flags and 8 != 0) throw ZipException("STORED entry with data descriptor")
                left = e.size
            }
            ZipEntry.DEFLATED -> inflater = (inflater?.also { it.reset() } ?: Inflater(true))
            else -> throw ZipException("unsupported compression method $method")
        }
        return e
    }

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val e = entry ?: return -1
        if (entryEof || len == 0) return if (len == 0) 0 else -1
        if (e.method == ZipEntry.STORED) {
            if (left <= 0) {
                entryEof = true
                checkCrc(e)
                return -1
            }
            val n = src.read(b, off, minOf(len.toLong(), left).toInt())
            if (n < 0) throw EOFException("Unexpected end of ZIP input stream")
            left -= n
            crc.update(b, off, n)
            return n
        }
        val inf = inflater!!
        while (true) {
            if (inf.finished()) {
                val rest = inf.getRemaining()
                if (rest > 0) src.unread(buffer, lastFill - rest, rest)
                if (e.flags and 8 != 0) readDescriptor(e, inf.bytesRead >= ZIP64_MAGIC || inf.bytesWritten >= ZIP64_MAGIC)
                entryEof = true
                checkCrc(e)
                return -1
            }
            if (inf.needsInput()) {
                val n = src.read(buffer, 0, buffer.size)
                if (n < 0) throw EOFException("Unexpected end of ZIP input stream")
                lastFill = n
                inf.setInput(buffer, 0, n)
            }
            val got = try {
                inf.inflate(b, off, len)
            } catch (x: DataFormatException) {
                throw ZipException(x.message)
            }
            if (got > 0) {
                crc.update(b, off, got)
                return got
            }
        }
    }

    private var lastFill = 0
    private val skipped = ByteArray(8192)

    private fun checkCrc(e: ZipEntry) {
        if (e.crc >= 0 && crc.value != e.crc) throw ZipException("invalid entry CRC (expected 0x${e.crc.toString(16)} but got 0x${crc.value.toString(16)})")
    }

    private fun readDescriptor(e: ZipEntry, wide: Boolean) {
        val d = ByteArray(24)
        if (src.readNBytes(d, 0, 4) < 4) return
        val body = if (wide) 20 else 12
        var at = 0
        if (le32(d, 0) == 0x08074b50L) {
            src.readNBytes(d, 4, body)
            at = 4
        } else src.readNBytes(d, 4, body - 4)
        e.crc = le32(d, at)
        if (wide) {
            e.compressedSize = le64(d, at + 4)
            e.size = le64(d, at + 12)
        } else {
            e.compressedSize = le32(d, at + 4)
            e.size = le32(d, at + 8)
        }
    }

    fun closeEntry() {
        if (entry != null) {
            while (!entryEof) if (read(skipped, 0, skipped.size) < 0) break
        }
        entry = null
    }

    override fun available(): Int = if (entryEof) 0 else 1
    override fun close() {
        inflater?.end()
        src.close()
    }
}

open class ZipOutputStream(private val target: OutputStream, private val charset: Charset = Charsets.UTF_8) : OutputStream() {
    private val out = CountingStream(target)
    private val entries = ArrayList<ZipEntry>()
    private var current: ZipEntry? = null
    private var deflater: Deflater? = null
    private val crc = CRC32()
    private var level = Deflater.DEFAULT_COMPRESSION
    private var defaultMethod = ZipEntry.DEFLATED
    private var written = 0L
    private var compressedStart = 0L
    private var finished = false
    private val buf = ByteArray(8192)

    fun setLevel(level: Int) {
        this.level = level
    }

    fun setMethod(method: Int) {
        defaultMethod = method
    }

    fun setComment(comment: String?) = Unit

    private fun le(v: Long, n: Int) = ByteArray(n) { (v shr (8 * it)).toByte() }

    fun putNextEntry(e: ZipEntry) {
        if (finished) throw ZipException("stream finished")
        if (current != null) closeEntry()
        if (e.method == -1) e.method = defaultMethod
        if (e.time == -1L) e.time = System.currentTimeMillis()
        val name = if (charset == Charsets.UTF_8) e.name.encodeToByteArray() else e.name.toByteArray(charset)
        e.flags = (if (charset == Charsets.UTF_8) 0x800 else 0) or if (e.method == ZipEntry.DEFLATED) 8 else 0
        if (e.method == ZipEntry.STORED && (e.size < 0 || e.crc < 0)) throw ZipException("STORED entry missing size or crc: ${e.name}")
        val big = e.method == ZipEntry.STORED && e.size >= ZIP64_MAGIC
        e.offset = out.count
        out.write(le(0x04034b50L, 4) + le(if (big) 45L else 20L, 2) + le(e.flags.toLong(), 2) + le(e.method.toLong(), 2) + le(dosTime(e.time).toLong(), 4))
        val sizes = if (big) ZIP64_MAGIC else e.size
        if (e.method == ZipEntry.STORED) out.write(le(e.crc, 4) + le(sizes, 4) + le(sizes, 4)) else out.write(ByteArray(12))
        out.write(le(name.size.toLong(), 2) + le(if (big) 20L else 0L, 2))
        out.write(name)
        if (big) out.write(le(1, 2) + le(16, 2) + le(e.size, 8) + le(e.size, 8))
        current = e
        crc.reset()
        written = 0
        compressedStart = out.count
        if (e.method == ZipEntry.DEFLATED) deflater = Deflater(level, true)
    }

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
    override fun write(b: ByteArray, off: Int, len: Int) {
        if (finished) throw ZipException("stream finished")
        val e = current ?: throw ZipException("no current ZIP entry")
        if (len == 0) return
        crc.update(b, off, len)
        written += len
        if (e.method == ZipEntry.STORED) out.write(b, off, len) else {
            val d = deflater!!
            d.setInput(b, off, len)
            while (!d.needsInput()) {
                val n = d.deflate(buf, 0, buf.size)
                if (n > 0) out.write(buf, 0, n)
            }
        }
    }

    fun closeEntry() {
        val e = current ?: return
        if (e.method == ZipEntry.DEFLATED) {
            val d = deflater!!
            d.finish()
            while (!d.finished()) {
                val n = d.deflate(buf, 0, buf.size)
                if (n > 0) out.write(buf, 0, n)
            }
            d.end()
            deflater = null
            e.crc = crc.value
            e.size = written
            e.compressedSize = out.count - compressedStart
            val wide = if (e.compressedSize >= ZIP64_MAGIC || e.size >= ZIP64_MAGIC) 8 else 4
            out.write(le(0x08074b50L, 4) + le(e.crc, 4) + le(e.compressedSize, wide) + le(e.size, wide))
        } else {
            if (written != e.size || crc.value != e.crc) throw ZipException("invalid entry size or crc: ${e.name}")
            e.compressedSize = e.size
        }
        entries += e
        current = null
    }

    fun finish() {
        if (finished) return
        closeEntry()
        val start = out.count
        for (e in entries) {
            val name = if (charset == Charsets.UTF_8) e.name.encodeToByteArray() else e.name.toByteArray(charset)
            val wide = listOf(e.size, e.compressedSize, e.offset).filter { it >= ZIP64_MAGIC }
            val extra = if (wide.isEmpty()) ByteArray(0) else wide.fold(le(1, 2) + le(wide.size * 8L, 2)) { b, v -> b + le(v, 8) }
            val version = if (wide.isEmpty()) 20L else 45L
            out.write(le(0x02014b50L, 4) + le(version, 2) + le(version, 2) + le(e.flags.toLong(), 2) + le(e.method.toLong(), 2) + le(dosTime(e.time).toLong(), 4))
            out.write(le(e.crc, 4) + le(minOf(e.compressedSize, ZIP64_MAGIC), 4) + le(minOf(e.size, ZIP64_MAGIC), 4) + le(name.size.toLong(), 2) + le(extra.size.toLong(), 2) + le(0, 2) + le(0, 2) + le(0, 2) + le(0, 4) + le(minOf(e.offset, ZIP64_MAGIC), 4))
            out.write(name)
            out.write(extra)
        }
        val size = out.count - start
        if (entries.size >= 0xFFFF || size >= ZIP64_MAGIC || start >= ZIP64_MAGIC) {
            val at = out.count
            out.write(le(0x06064b50L, 4) + le(44, 8) + le(45, 2) + le(45, 2) + le(0, 4) + le(0, 4) + le(entries.size.toLong(), 8) + le(entries.size.toLong(), 8) + le(size, 8) + le(start, 8))
            out.write(le(0x07064b50L, 4) + le(0, 4) + le(at, 8) + le(1, 4))
        }
        val count = minOf(entries.size, 0xFFFF).toLong()
        out.write(le(0x06054b50L, 4) + le(0, 2) + le(0, 2) + le(count, 2) + le(count, 2) + le(minOf(size, ZIP64_MAGIC), 4) + le(minOf(start, ZIP64_MAGIC), 4) + le(0, 2))
        out.flush()
        finished = true
    }

    override fun flush() = out.flush()
    override fun close() {
        try {
            finish()
        } finally {
            deflater?.end()
            deflater = null
            out.close()
        }
    }

    private class CountingStream(private val inner: OutputStream) : OutputStream() {
        var count = 0L
        override fun write(b: Int) {
            inner.write(b)
            count++
        }
        override fun write(b: ByteArray, off: Int, len: Int) {
            inner.write(b, off, len)
            count += len
        }
        override fun flush() = inner.flush()
        override fun close() = inner.close()
    }
}

@kotlin.native.ObjCName("JavaZipFile") class ZipFile(file: File, private val charset: Charset = Charsets.UTF_8) : Closeable {
    constructor(path: String) : this(File(path))

    private val raf = RandomAccessFile(file, "r")
    private val all: List<ZipEntry>
    val name: String = file.path

    init {
        try {
            all = readDirectory()
        } catch (t: Throwable) {
            raf.close()
            throw if (t is IOException) t else ZipException(t.message ?: "bad zip file")
        }
    }

    private fun readDirectory(): List<ZipEntry> {
        val length = raf.length()
        val tail = minOf(length, 65_557L).toInt()
        val end = ByteArray(tail)
        raf.seek(length - tail)
        raf.readFully(end)
        var at = tail - 22
        while (at >= 0 && le32(end, at) != 0x06054b50L) at--
        if (at < 0) throw ZipException("zip END header not found")
        var count = le16(end, at + 10).toLong()
        var size = le32(end, at + 12)
        var start = le32(end, at + 16)
        if (count == 0xFFFFL || size == ZIP64_MAGIC || start == ZIP64_MAGIC) {
            if (at < 20 || le32(end, at - 20) != 0x07064b50L) throw ZipException("bad zip64 locator")
            val eocd64At = le64(end, at - 12)
            if (eocd64At < 0 || eocd64At > length - 56) throw ZipException("bad zip64 END header")
            val eocd64 = ByteArray(56)
            raf.seek(eocd64At)
            raf.readFully(eocd64)
            if (le32(eocd64, 0) != 0x06064b50L) throw ZipException("bad zip64 END header")
            count = le64(eocd64, 32)
            size = le64(eocd64, 40)
            start = le64(eocd64, 48)
        }
        if (count < 0 || count > Int.MAX_VALUE || size < 0 || size > Int.MAX_VALUE || start < 0 || start > length - size) throw ZipException("bad central directory")
        val dir = ByteArray(size.toInt())
        raf.seek(start)
        raf.readFully(dir)
        val list = ArrayList<ZipEntry>(minOf(count.toInt(), dir.size / 46))
        var p = 0
        repeat(count.toInt()) {
            if (p + 46 > dir.size || le32(dir, p) != 0x02014b50L) throw ZipException("bad central directory")
            val flags = le16(dir, p + 8)
            val nameLen = le16(dir, p + 28)
            val extraLen = le16(dir, p + 30)
            val commentLen = le16(dir, p + 32)
            if (p + 46 + nameLen + extraLen + commentLen > dir.size) throw ZipException("bad central directory")
            val nameBytes = dir.copyOfRange(p + 46, p + 46 + nameLen)
            val e = ZipEntry(if (flags and 0x800 != 0) nameBytes.decodeToString() else String(nameBytes, charset))
            e.flags = flags
            e.method = le16(dir, p + 10)
            e.crc = le32(dir, p + 16)
            e.compressedSize = le32(dir, p + 20)
            e.size = le32(dir, p + 24)
            e.offset = le32(dir, p + 42)
            if (extraLen > 0) readZip64(dir.copyOfRange(p + 46 + nameLen, p + 46 + nameLen + extraLen), e)
            list += e
            p += 46 + nameLen + extraLen + commentLen
        }
        return list
    }

    fun entries(): java.util.Enumeration<ZipEntry> = java.util.Enumeration(all)
    fun size(): Int = all.size
    fun getEntry(name: String): ZipEntry? = all.firstOrNull { it.name == name }

    fun getInputStream(entry: ZipEntry): InputStream {
        val data = synchronized(raf) {
            val head = ByteArray(30)
            raf.seek(entry.offset)
            raf.readFully(head)
            val dataAt = entry.offset + 30 + le16(head, 26) + le16(head, 28)
            val fileLength = raf.length()
            if (entry.compressedSize < 0 || entry.compressedSize > Int.MAX_VALUE || dataAt < 0 || dataAt > fileLength - entry.compressedSize) throw ZipException("bad entry size: ${entry.name}")
            val bytes = ByteArray(entry.compressedSize.toInt())
            raf.seek(dataAt)
            raf.readFully(bytes)
            bytes
        }
        val raw = java.io.ByteArrayInputStream(data)
        return when (entry.method) {
            ZipEntry.STORED -> raw
            ZipEntry.DEFLATED -> InflaterInputStream(raw, Inflater(true), 8192)
            else -> throw ZipException("unsupported compression method ${entry.method}")
        }
    }

    override fun close() = synchronized(raf) { raf.close() }
}
