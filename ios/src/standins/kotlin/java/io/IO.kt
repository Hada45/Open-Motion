@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package java.io

import java.net.URI
import java.nio.charset.Charset
import java.nio.file.Path
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import platform.Foundation.create
import platform.Foundation.writeToFile
import platform.posix.O_APPEND
import platform.posix.O_CREAT
import platform.posix.O_RDONLY
import platform.posix.O_RDWR
import platform.posix.O_TRUNC
import platform.posix.O_WRONLY
import platform.posix.SEEK_CUR
import platform.posix.SEEK_END
import platform.posix.SEEK_SET
import platform.posix.S_IFDIR
import platform.posix.S_IFMT
import platform.posix.S_IFREG
import platform.posix.S_IRUSR
import platform.posix.S_IWGRP
import platform.posix.S_IWOTH
import platform.posix.S_IWUSR
import platform.posix.S_IXUSR
import platform.posix.chmod
import platform.posix.closedir
import platform.posix.errno
import platform.posix.fsync
import platform.posix.ftruncate
import platform.posix.lseek
import platform.posix.mkdir
import platform.posix.mkstemps
import platform.posix.opendir
import platform.posix.readdir
import platform.posix.realpath
import platform.posix.rename
import platform.posix.rmdir
import platform.posix.stat
import platform.posix.strerror
import platform.posix.timespec
import platform.posix.unlink
import platform.posix.utimensat
import platform.posix.AT_FDCWD
import platform.posix.access
import platform.posix.W_OK
import platform.posix.R_OK

open class IOException(message: String? = null, cause: Throwable? = null) : Exception(message, cause) {
    constructor(cause: Throwable?) : this(cause?.toString(), cause)
}
open class FileNotFoundException(message: String? = null) : IOException(message)
open class EOFException(message: String? = null) : IOException(message)
open class InterruptedIOException(message: String? = null) : IOException(message)
open class UncheckedIOException(message: String?, cause: IOException) : RuntimeException(message, cause) {
    constructor(cause: IOException) : this(cause.message, cause)
}
open class UnsupportedEncodingException(message: String? = null) : IOException(message)

interface Serializable
interface Closeable : AutoCloseable {
    override fun close()
}
interface Flushable {
    fun flush()
}

fun posixError(what: String): String = "$what: " + (strerror(errno)?.toKString() ?: "error $errno")

class FileDescriptor internal constructor(internal var fd: Int) {
    constructor() : this(-1)
    fun valid(): Boolean = fd >= 0
    fun sync() {
        if (fsync(fd) != 0) throw SyncFailedException(posixError("fsync"))
    }
    val rawFd: Int get() = fd
}

class SyncFailedException(message: String?) : IOException(message)

class File(path: String) : Comparable<File> {
    val path: String = normalize(path)

    constructor(parent: String?, child: String) : this(if (parent.isNullOrEmpty()) child else "${parent.trimEnd('/')}/$child")
    constructor(parent: File?, child: String) : this(parent?.path, child)
    constructor(uri: URI) : this(URI.decode(uri.rawPath ?: uri.path ?: ""))

    val name: String get() = path.substringAfterLast('/')
    val parent: String? get() = path.lastIndexOf('/').let { i -> if (i < 0) null else if (i == 0) (if (path.length > 1) "/" else null) else path.substring(0, i) }
    val parentFile: File? get() = parent?.let(::File)
    val absolutePath: String get() = if (isAbsolute) path else "${System.getProperty("user.dir")}/$path"
    val absoluteFile: File get() = File(absolutePath)
    val canonicalPath: String get() = memScoped {
        val buffer = ByteArray(4096)
        buffer.usePinned { pin -> realpath(absolutePath, pin.addressOf(0))?.toKString() }
            ?: absoluteFile.parentFile?.takeIf { name.isNotEmpty() && name != "." && name != ".." }?.let { "${it.canonicalPath.trimEnd('/')}/$name" } ?: absolutePath
    }
    val canonicalFile: File get() = File(canonicalPath)
    val isAbsolute: Boolean get() = path.startsWith("/")
    val isHidden: Boolean get() = name.startsWith(".")
    val extension: String get() = name.substringAfterLast('.', "")
    val nameWithoutExtension: String get() = name.substringBeforeLast('.')
    val invariantSeparatorsPath: String get() = path
    val usableSpace: Long get() = (platform.Foundation.NSURL.fileURLWithPath(path).resourceValuesForKeys(listOf(platform.Foundation.NSURLVolumeAvailableCapacityForImportantUsageKey), null)
        ?.get(platform.Foundation.NSURLVolumeAvailableCapacityForImportantUsageKey) as? platform.Foundation.NSNumber)?.longLongValue?.takeIf { it > 0 } ?: space(platform.Foundation.NSFileSystemFreeSize)
    val freeSpace: Long get() = space(platform.Foundation.NSFileSystemFreeSize)
    val totalSpace: Long get() = space(platform.Foundation.NSFileSystemSize)

    private fun space(key: String?): Long =
        (platform.Foundation.NSFileManager.defaultManager.attributesOfFileSystemForPath(path, null)?.get(key) as? platform.Foundation.NSNumber)?.longLongValue ?: 0L

    private fun mode(): Int = memScoped {
        val st = alloc<stat>()
        if (stat(path, st.ptr) == 0) st.st_mode.toInt() else -1
    }

    fun exists(): Boolean = mode() != -1
    val isFile: Boolean get() = mode().let { it != -1 && (it and S_IFMT) == S_IFREG }
    val isDirectory: Boolean get() = mode().let { it != -1 && (it and S_IFMT) == S_IFDIR }
    fun canRead(): Boolean = access(path, R_OK) == 0
    fun canExecute(): Boolean = access(path, platform.posix.X_OK) == 0
    fun canWrite(): Boolean = access(path, W_OK) == 0
    fun length(): Long = memScoped {
        val st = alloc<stat>()
        if (stat(path, st.ptr) == 0) st.st_size else 0L
    }

    fun lastModified(): Long = memScoped {
        val st = alloc<stat>()
        if (stat(path, st.ptr) == 0) st.st_mtimespec.tv_sec * 1000L + st.st_mtimespec.tv_nsec / 1_000_000L else 0L
    }

    fun setLastModified(time: Long): Boolean = memScoped {
        val times = allocArray<timespec>(2)
        times[0].tv_sec = time / 1000
        times[0].tv_nsec = (time % 1000) * 1_000_000
        times[1].tv_sec = time / 1000
        times[1].tv_nsec = (time % 1000) * 1_000_000
        utimensat(AT_FDCWD, path, times, 0) == 0
    }

    private fun updateMode(transform: (Int) -> Int): Boolean = memScoped {
        val st = alloc<stat>()
        if (stat(path, st.ptr) != 0) return false
        chmod(path, transform(st.st_mode.toInt() and 0x1FF).convert()) == 0
    }

    fun setReadable(readable: Boolean): Boolean = updateMode { if (readable) it or S_IRUSR.toInt() else it and S_IRUSR.toInt().inv() }
    fun setWritable(writable: Boolean): Boolean = updateMode { if (writable) it or S_IWUSR.toInt() else it and S_IWUSR.toInt().inv() }
    fun setExecutable(executable: Boolean): Boolean = updateMode { if (executable) it or S_IXUSR.toInt() else it and S_IXUSR.toInt().inv() }
    fun setReadOnly(): Boolean = updateMode { it and (S_IWUSR or S_IWGRP or S_IWOTH).toInt().inv() }

    fun list(): Array<String>? {
        val dir = opendir(path) ?: return null
        val names = ArrayList<String>()
        try {
            while (true) {
                val entry = readdir(dir) ?: break
                val n = entry.pointed.d_name.toKString()
                if (n != "." && n != "..") names += n
            }
        } finally {
            closedir(dir)
        }
        return names.toTypedArray()
    }

    fun list(filter: FilenameFilter): Array<String>? = list()?.filter { filter.accept(this, it) }?.toTypedArray()
    fun listFiles(): Array<File>? = list()?.map { File(this, it) }?.toTypedArray()
    fun listFiles(filter: FileFilter): Array<File>? = listFiles()?.filter { filter.accept(it) }?.toTypedArray()
    fun listFiles(filter: FilenameFilter): Array<File>? = list()?.filter { filter.accept(this, it) }?.map { File(this, it) }?.toTypedArray()
    fun listFiles(filter: (File) -> Boolean): Array<File>? = listFiles()?.filter(filter)?.toTypedArray()

    fun mkdir(): Boolean = mkdir(path, 0x1ed.convert()) == 0
    fun mkdirs(): Boolean {
        if (exists()) return false
        parentFile?.let { if (!it.exists()) it.mkdirs() }
        return mkdir()
    }

    fun delete(): Boolean = if (isDirectory) rmdir(path) == 0 else unlink(path) == 0
    fun deleteOnExit() = Unit
    fun renameTo(dest: File): Boolean = rename(path, dest.path) == 0
    fun createNewFile(): Boolean {
        if (exists()) return false
        val fd = platform.posix.open(path, O_WRONLY or O_CREAT, 0x1a4)
        if (fd < 0) throw IOException(posixError(path))
        platform.posix.close(fd)
        return true
    }

    fun resolve(relative: String): File = if (relative.startsWith("/")) File(relative) else if (relative.isEmpty()) this else File(this, relative)
    fun resolve(relative: File): File = resolve(relative.path)
    fun resolveSibling(relative: String): File = parentFile?.resolve(relative) ?: File(relative)
    fun relativeTo(base: File): File = File(toRelativeString(base))
    fun relativeToOrNull(base: File): File? = runCatching { relativeTo(base) }.getOrNull()
    fun toRelativeString(base: File): String {
        val b = base.path.trimEnd('/')
        if (path == b) return ""
        require(path.startsWith("$b/")) { "$path is not inside $b" }
        return path.removePrefix("$b/")
    }

    fun startsWith(other: File): Boolean = path == other.path || path.startsWith(other.path.trimEnd('/') + "/")
    fun startsWith(other: String): Boolean = startsWith(File(other))
    fun endsWith(other: String): Boolean = path == other || path.endsWith("/$other")
    fun toURI(): URI = URI("file", null, absolutePath + if (isDirectory) "/" else "", null)
    fun toPath(): Path = Path(path)

    fun inputStream(): FileInputStream = FileInputStream(this)
    fun outputStream(): FileOutputStream = FileOutputStream(this)
    fun readBytes(): ByteArray = inputStream().use { it.readBytes() }
    fun writeBytes(bytes: ByteArray) = outputStream().use { it.write(bytes) }
    fun appendBytes(bytes: ByteArray) = FileOutputStream(this, true).use { it.write(bytes) }
    fun readText(charset: Charset = Charsets.UTF_8): String = String(readBytes(), charset)
    fun writeText(text: String, charset: Charset = Charsets.UTF_8) = writeBytes(text.toByteArray(charset))
    fun appendText(text: String, charset: Charset = Charsets.UTF_8) = appendBytes(text.toByteArray(charset))
    fun readLines(charset: Charset = Charsets.UTF_8): List<String> = readText(charset).lines().let { if (it.lastOrNull() == "") it.dropLast(1) else it }
    fun forEachLine(charset: Charset = Charsets.UTF_8, action: (String) -> Unit) = readLines(charset).forEach(action)
    fun <T> useLines(charset: Charset = Charsets.UTF_8, block: (Sequence<String>) -> T): T = block(readLines(charset).asSequence())
    fun reader(charset: Charset = Charsets.UTF_8): InputStreamReader = InputStreamReader(inputStream(), charset)
    fun bufferedReader(charset: Charset = Charsets.UTF_8): BufferedReader = BufferedReader(reader(charset))
    fun writer(charset: Charset = Charsets.UTF_8): OutputStreamWriter = OutputStreamWriter(outputStream(), charset)
    fun bufferedWriter(charset: Charset = Charsets.UTF_8): BufferedWriter = BufferedWriter(writer(charset))
    fun printWriter(): PrintWriter = PrintWriter(writer())

    fun walk(): kotlin.io.FileTreeWalk = walkTopDown()
    fun walkTopDown(): kotlin.io.FileTreeWalk = kotlin.io.FileTreeWalk(this, true)
    fun walkBottomUp(): kotlin.io.FileTreeWalk = kotlin.io.FileTreeWalk(this, false)

    fun deleteRecursively(): Boolean = walkBottomUp().fold(true) { ok, f -> (f.delete() || !f.exists()) && ok }

    fun copyTo(target: File, overwrite: Boolean = false, bufferSize: Int = 8192): File {
        if (!exists()) throw NoSuchFileException(this, reason = "The source file doesn't exist.")
        if (target.exists()) {
            if (!overwrite) throw FileAlreadyExistsException(target, reason = "The destination file already exists.")
            if (canonicalPath == target.canonicalPath) return target
            if (!target.delete()) throw FileAlreadyExistsException(target, reason = "Tried to overwrite the destination, but failed to delete it.")
        }
        if (isDirectory) {
            if (!target.mkdirs()) throw FileSystemException(this, target, "Failed to create target directory.")
        } else {
            target.parentFile?.mkdirs()
            inputStream().use { input -> target.outputStream().use { output -> input.copyTo(output, bufferSize) } }
        }
        return target
    }

    fun copyRecursively(target: File, overwrite: Boolean = false): Boolean {
        if (!exists()) throw NoSuchFileException(this, reason = "The source file doesn't exist.")
        walkTopDown().forEach { src ->
            val dst = File(target, src.toRelativeString(this))
            if (src.isDirectory) dst.mkdirs() else {
                if (dst.exists() && !overwrite) throw FileAlreadyExistsException(dst, reason = "The destination file already exists.")
                src.copyTo(dst, overwrite = true)
            }
        }
        return true
    }

    override fun compareTo(other: File): Int = path.compareTo(other.path)
    override fun equals(other: Any?): Boolean = other is File && other.path == path
    override fun hashCode(): Int = path.hashCode() xor 1234321
    override fun toString(): String = path

    companion object {
        const val separator: String = "/"
        const val separatorChar: Char = '/'
        const val pathSeparator: String = ":"
        const val pathSeparatorChar: Char = ':'

        private val container = Regex("^.*?/Containers/Data/Application/([0-9A-Fa-f-]{36})(?=/|$)")
        private val home: String by lazy { platform.Foundation.NSHomeDirectory() }
        private val ownHomes: Set<String> by lazy {
            val list = "$home/Library/Application Support/AbsentMotion/homes"
            val known = platform.Foundation.NSString.create(contentsOfFile = list, encoding = platform.Foundation.NSUTF8StringEncoding, error = null)
                ?.toString()?.split('\n')?.filter { it.isNotBlank() }.orEmpty().toSet()
            val current = home.substringAfterLast('/')
            if (current !in known) {
                platform.Foundation.NSFileManager.defaultManager.createDirectoryAtPath(list.substringBeforeLast('/'), true, null, null)
                @Suppress("CAST_NEVER_SUCCEEDS")
                ((known + current).joinToString("\n") as platform.Foundation.NSString).writeToFile(list, true, platform.Foundation.NSUTF8StringEncoding, null)
            }
            known + current
        }

        private fun normalize(p: String): String {
            if (p.isEmpty()) return p
            val moved = if ("/Containers/Data/Application/" in p) container.find(p)?.takeIf { it.groupValues[1] in ownHomes }?.let { home + p.substring(it.range.last + 1) } ?: p else p
            val collapsed = moved.replace(Regex("/+"), "/")
            return if (collapsed.length > 1) collapsed.trimEnd('/') else collapsed
        }

        fun createTempFile(prefix: String, suffix: String? = null, directory: File? = null): File {
            val dir = directory?.path ?: System.getProperty("java.io.tmpdir")!!.trimEnd('/')
            val sfx = suffix ?: ".tmp"
            val template = "$dir/${prefix}XXXXXX$sfx".encodeToByteArray() + 0
            val fd = template.usePinned { mkstemps(it.addressOf(0), sfx.encodeToByteArray().size) }
            if (fd < 0) throw IOException(posixError("createTempFile"))
            platform.posix.close(fd)
            return File(template.decodeToString(0, template.size - 1))
        }

        fun listRoots(): Array<File> = arrayOf(File("/"))
    }
}

fun interface FileFilter {
    fun accept(file: File): Boolean
}

fun interface FilenameFilter {
    fun accept(dir: File, name: String): Boolean
}

abstract class InputStream : Closeable {
    abstract fun read(): Int
    open fun read(b: ByteArray): Int = read(b, 0, b.size)
    open fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        var c = read()
        if (c == -1) return -1
        b[off] = c.toByte()
        var i = 1
        while (i < len) {
            if (i > 0 && available() <= 0) break
            c = read()
            if (c == -1) break
            b[off + i] = c.toByte()
            i++
        }
        return i
    }

    open fun skip(n: Long): Long {
        var left = n
        val buffer = ByteArray(8192)
        while (left > 0) {
            val r = read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (r < 0) break
            left -= r
        }
        return n - left
    }

    open fun skipNBytes(n: Long) {
        if (skip(n) < n) throw EOFException()
    }

    open fun available(): Int = 0
    override fun close() = Unit
    open fun mark(readlimit: Int) = Unit
    open fun reset(): Unit = throw IOException("mark/reset not supported")
    open fun markSupported(): Boolean = false

    open fun readAllBytes(): ByteArray {
        val out = ByteArrayOutputStream()
        copyTo(out)
        return out.toByteArray()
    }

    open fun readNBytes(len: Int): ByteArray {
        val out = ByteArray(len)
        val n = readNBytes(out, 0, len)
        return if (n == len) out else out.copyOf(n)
    }

    open fun readNBytes(b: ByteArray, off: Int, len: Int): Int {
        var done = 0
        while (done < len) {
            val r = read(b, off + done, len - done)
            if (r < 0) break
            done += r
        }
        return done
    }

    open fun transferTo(out: OutputStream): Long = copyTo(out)

    fun readBytes(): ByteArray = readAllBytes()
    fun copyTo(out: OutputStream, bufferSize: Int = 8192): Long {
        val buffer = ByteArray(bufferSize)
        var total = 0L
        while (true) {
            val r = read(buffer)
            if (r < 0) break
            out.write(buffer, 0, r)
            total += r
        }
        return total
    }

    fun buffered(bufferSize: Int = 8192): BufferedInputStream = this as? BufferedInputStream ?: BufferedInputStream(this, bufferSize)
    fun reader(charset: Charset = Charsets.UTF_8): InputStreamReader = InputStreamReader(this, charset)
    fun bufferedReader(charset: Charset = Charsets.UTF_8): BufferedReader = BufferedReader(reader(charset))
}

abstract class OutputStream : Closeable, Flushable {
    abstract fun write(b: Int)
    open fun write(b: ByteArray) = write(b, 0, b.size)
    open fun write(b: ByteArray, off: Int, len: Int) {
        for (i in off until off + len) write(b[i].toInt())
    }

    override fun flush() = Unit
    override fun close() = Unit
    fun buffered(bufferSize: Int = 8192): BufferedOutputStream = this as? BufferedOutputStream ?: BufferedOutputStream(this, bufferSize)
    fun writer(charset: Charset = Charsets.UTF_8): OutputStreamWriter = OutputStreamWriter(this, charset)
    fun bufferedWriter(charset: Charset = Charsets.UTF_8): BufferedWriter = BufferedWriter(writer(charset))

    companion object {
        fun nullOutputStream(): OutputStream = object : OutputStream() {
            override fun write(b: Int) = Unit
            override fun write(b: ByteArray, off: Int, len: Int) = Unit
        }
    }
}

open class FilterInputStream(protected var `in`: InputStream) : InputStream() {
    override fun read(): Int = `in`.read()
    override fun read(b: ByteArray, off: Int, len: Int): Int = `in`.read(b, off, len)
    override fun skip(n: Long): Long = `in`.skip(n)
    override fun available(): Int = `in`.available()
    override fun close() = `in`.close()
    override fun mark(readlimit: Int) = `in`.mark(readlimit)
    override fun reset() = `in`.reset()
    override fun markSupported(): Boolean = `in`.markSupported()
}

open class FilterOutputStream(protected var out: OutputStream) : OutputStream() {
    override fun write(b: Int) = out.write(b)
    override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
    override fun flush() = out.flush()
    override fun close() {
        try {
            flush()
        } finally {
            out.close()
        }
    }
}

open class ByteArrayInputStream(private val buf: ByteArray, offset: Int = 0, length: Int = buf.size - offset) : InputStream() {
    private var pos = offset
    private val count = minOf(offset + length, buf.size)
    private var markPos = offset
    override fun read(): Int = if (pos < count) buf[pos++].toInt() and 0xff else -1
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (pos >= count) return -1
        val n = minOf(len, count - pos)
        buf.copyInto(b, off, pos, pos + n)
        pos += n
        return n
    }

    override fun skip(n: Long): Long = minOf(n, (count - pos).toLong()).coerceAtLeast(0).also { pos += it.toInt() }
    override fun available(): Int = count - pos
    override fun markSupported(): Boolean = true
    override fun mark(readlimit: Int) {
        markPos = pos
    }

    override fun reset() {
        pos = markPos
    }
}

open class ByteArrayOutputStream(size: Int = 32) : OutputStream() {
    protected var buf = ByteArray(maxOf(size, 1))
    protected var count = 0
    private fun ensure(extra: Int) {
        if (count + extra > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, count + extra))
    }

    override fun write(b: Int) {
        ensure(1)
        buf[count++] = b.toByte()
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        ensure(len)
        b.copyInto(buf, count, off, off + len)
        count += len
    }

    fun writeBytes(b: ByteArray) = write(b, 0, b.size)
    fun writeTo(out: OutputStream) = out.write(buf, 0, count)
    fun reset() {
        count = 0
    }

    fun toByteArray(): ByteArray = buf.copyOf(count)
    fun size(): Int = count
    override fun toString(): String = buf.decodeToString(0, count)
    fun toString(charset: Charset): String = charset.decode(buf, 0, count)
    fun toString(charsetName: String): String = toString(Charset.forName(charsetName))
}

open class FileInputStream private constructor(private val fd: Int, private val label: String) : InputStream() {
    constructor(file: File) : this(open(file.path), file.path)
    constructor(path: String) : this(File(path))
    constructor(descriptor: FileDescriptor) : this(descriptor.fd, "fd")

    private var closed = false
    val channel: java.nio.channels.FileChannel get() = java.nio.channels.FileChannel(fd, this)

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (off < 0 || len < 0 || len > b.size - off) throw IndexOutOfBoundsException()
        if (len == 0) return 0
        while (true) {
            val n = b.usePinned { platform.posix.read(fd, it.addressOf(off), len.convert()) }
            if (n < 0 && errno == platform.posix.EINTR) continue
            if (n < 0) throw IOException(posixError(label))
            return if (n == 0L) -1 else n.toInt()
        }
    }

    override fun skip(n: Long): Long {
        if (n <= 0) return 0
        val here = lseek(fd, 0, SEEK_CUR)
        val end = lseek(fd, 0, SEEK_END)
        val to = minOf(here + n, end)
        lseek(fd, to, SEEK_SET)
        return to - here
    }

    override fun available(): Int {
        val here = lseek(fd, 0, SEEK_CUR)
        val end = lseek(fd, 0, SEEK_END)
        lseek(fd, here, SEEK_SET)
        return (end - here).coerceIn(0, Int.MAX_VALUE.toLong()).toInt()
    }

    fun getFD(): FileDescriptor = FileDescriptor(fd)

    override fun close() {
        if (!closed) {
            closed = true
            platform.posix.close(fd)
        }
    }

    companion object {
        private fun open(path: String): Int {
            val fd = platform.posix.open(path, O_RDONLY)
            if (fd < 0) throw FileNotFoundException(posixError(path))
            return fd
        }
    }
}

open class FileOutputStream private constructor(private val descriptor: Int, private val label: String) : OutputStream() {
    constructor(file: File, append: Boolean = false) : this(open(file.path, append), file.path)
    constructor(path: String, append: Boolean = false) : this(File(path), append)
    constructor(descriptor: FileDescriptor) : this(descriptor.fd, "fd")

    private var closed = false
    val fd: FileDescriptor = FileDescriptor(descriptor)
    val channel: java.nio.channels.FileChannel get() = java.nio.channels.FileChannel(descriptor, this)
    fun getFD(): FileDescriptor = fd

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
    override fun write(b: ByteArray, off: Int, len: Int) {
        if (off < 0 || len < 0 || len > b.size - off) throw IndexOutOfBoundsException()
        var done = 0
        while (done < len) {
            val n = b.usePinned { platform.posix.write(descriptor, it.addressOf(off + done), (len - done).convert()) }
            if (n < 0 && errno == platform.posix.EINTR) continue
            if (n < 0) throw IOException(posixError(label))
            done += n.toInt()
        }
    }

    override fun close() {
        if (!closed) {
            closed = true
            platform.posix.close(descriptor)
        }
    }

    companion object {
        private fun open(path: String, append: Boolean): Int {
            val fd = platform.posix.open(path, O_WRONLY or O_CREAT or (if (append) O_APPEND else O_TRUNC), 0x1a4)
            if (fd < 0) throw FileNotFoundException(posixError(path))
            return fd
        }
    }
}

open class BufferedInputStream(input: InputStream, size: Int = 8192) : FilterInputStream(input) {
    private val buffer = ByteArray(size)
    private var pos = 0
    private var count = 0
    private var markPos = -1
    private var markLimit = 0

    private fun fill(): Boolean {
        if (markPos < 0 || count >= buffer.size) {
            markPos = -1
            pos = 0
            count = 0
        }
        val n = `in`.read(buffer, count, buffer.size - count)
        if (n > 0) count += n
        return n > 0
    }

    override fun read(): Int {
        if (pos >= count && !fill()) return -1
        if (pos >= count) return -1
        return buffer[pos++].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (pos >= count) {
            if (markPos < 0 && len >= buffer.size) return `in`.read(b, off, len)
            if (!fill() || pos >= count) return -1
        }
        val n = minOf(len, count - pos)
        buffer.copyInto(b, off, pos, pos + n)
        pos += n
        return n
    }

    override fun available(): Int = (count - pos) + `in`.available()
    override fun markSupported(): Boolean = true
    override fun mark(readlimit: Int) {
        if (pos > 0) {
            buffer.copyInto(buffer, 0, pos, count)
            count -= pos
            pos = 0
        }
        markPos = 0
        markLimit = readlimit
    }

    override fun reset() {
        if (markPos < 0) throw IOException("Resetting to invalid mark")
        pos = markPos
    }

    override fun skip(n: Long): Long {
        val inBuffer = (count - pos).toLong()
        return if (inBuffer >= n) {
            pos += n.toInt()
            n
        } else {
            pos = count
            inBuffer + `in`.skip(n - inBuffer)
        }
    }
}

open class BufferedOutputStream(out: OutputStream, size: Int = 8192) : FilterOutputStream(out) {
    private val buffer = ByteArray(size)
    private var count = 0
    private fun drain() {
        if (count > 0) {
            out.write(buffer, 0, count)
            count = 0
        }
    }

    override fun write(b: Int) {
        if (count >= buffer.size) drain()
        buffer[count++] = b.toByte()
    }

    override fun write(b: ByteArray, off: Int, len: Int) {
        if (len >= buffer.size) {
            drain()
            out.write(b, off, len)
            return
        }
        if (len > buffer.size - count) drain()
        b.copyInto(buffer, count, off, off + len)
        count += len
    }

    override fun flush() {
        drain()
        out.flush()
    }
}

interface DataInput {
    fun readFully(b: ByteArray)
    fun readFully(b: ByteArray, off: Int, len: Int)
    fun readInt(): Int
    fun readLong(): Long
    fun readShort(): Short
    fun readByte(): Byte
    fun readFloat(): Float
    fun readDouble(): Double
    fun readBoolean(): Boolean
    fun readUnsignedByte(): Int
    fun readUnsignedShort(): Int
    fun readUTF(): String
}

interface DataOutput {
    fun write(b: Int)
    fun write(b: ByteArray)
    fun write(b: ByteArray, off: Int, len: Int)
    fun writeInt(v: Int)
    fun writeLong(v: Long)
    fun writeShort(v: Int)
    fun writeByte(v: Int)
    fun writeFloat(v: Float)
    fun writeDouble(v: Double)
    fun writeBoolean(v: Boolean)
    fun writeUTF(s: String)
}

private fun DataInput.readU8(): Int = readUnsignedByte()

open class DataInputStream(input: InputStream) : FilterInputStream(input), DataInput {
    override fun readFully(b: ByteArray) = readFully(b, 0, b.size)
    override fun readFully(b: ByteArray, off: Int, len: Int) {
        if (readNBytes(b, off, len) < len) throw EOFException()
    }

    override fun readUnsignedByte(): Int = read().also { if (it < 0) throw EOFException() }
    override fun readByte(): Byte = readUnsignedByte().toByte()
    override fun readBoolean(): Boolean = readUnsignedByte() != 0
    override fun readUnsignedShort(): Int = (readU8() shl 8) or readU8()
    override fun readShort(): Short = readUnsignedShort().toShort()
    override fun readInt(): Int = (readU8() shl 24) or (readU8() shl 16) or (readU8() shl 8) or readU8()
    override fun readLong(): Long = (readInt().toLong() shl 32) or (readInt().toLong() and 0xffffffffL)
    override fun readFloat(): Float = Float.fromBits(readInt())
    override fun readDouble(): Double = Double.fromBits(readLong())
    override fun readUTF(): String {
        val n = readUnsignedShort()
        val b = ByteArray(n)
        readFully(b)
        return b.decodeToString()
    }
}

open class DataOutputStream(out: OutputStream) : FilterOutputStream(out), DataOutput {
    private var written = 0
    override fun write(b: Int) {
        out.write(b)
        written++
    }

    override fun write(b: ByteArray) = write(b, 0, b.size)
    override fun write(b: ByteArray, off: Int, len: Int) {
        out.write(b, off, len)
        written += len
    }

    override fun writeByte(v: Int) = write(v)
    override fun writeBoolean(v: Boolean) = write(if (v) 1 else 0)
    override fun writeShort(v: Int) = write(byteArrayOf((v shr 8).toByte(), v.toByte()))
    override fun writeInt(v: Int) = write(byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte()))
    fun writeBytes(s: String) = write(ByteArray(s.length) { s[it].code.toByte() })
    fun writeChars(s: String) = s.forEach { writeShort(it.code) }
    override fun writeLong(v: Long) {
        writeInt((v shr 32).toInt())
        writeInt(v.toInt())
    }

    override fun writeFloat(v: Float) = writeInt(v.toRawBits())
    override fun writeDouble(v: Double) = writeLong(v.toRawBits())
    override fun writeUTF(s: String) {
        val b = s.encodeToByteArray()
        if (b.size > 65535) throw IOException("encoded string too long: ${b.size} bytes")
        writeShort(b.size)
        write(b)
    }

    fun size(): Int = written
}

class RandomAccessFile(file: File, mode: String) : Closeable, DataInput, DataOutput {
    constructor(path: String, mode: String) : this(File(path), mode)

    private val descriptor: Int = platform.posix.open(file.path, if (mode == "r") O_RDONLY else (O_RDWR or O_CREAT), 0x1a4).also {
        if (it < 0) throw FileNotFoundException(posixError(file.path))
    }
    private var closed = false
    val fd: FileDescriptor = FileDescriptor(descriptor)
    fun getFD(): FileDescriptor = fd
    val channel: java.nio.channels.FileChannel get() = java.nio.channels.FileChannel(descriptor, this)
    val filePointer: Long get() = lseek(descriptor, 0, SEEK_CUR)
    fun getFilePointer(): Long = filePointer

    fun seek(pos: Long) {
        if (lseek(descriptor, pos, SEEK_SET) < 0) throw IOException(posixError("seek"))
    }

    fun length(): Long {
        val here = lseek(descriptor, 0, SEEK_CUR)
        val end = lseek(descriptor, 0, SEEK_END)
        lseek(descriptor, here, SEEK_SET)
        return end
    }

    fun setLength(newLength: Long) {
        if (ftruncate(descriptor, newLength) != 0) throw IOException(posixError("setLength"))
        if (filePointer > newLength) seek(newLength)
    }

    fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xff
    }

    fun read(b: ByteArray): Int = read(b, 0, b.size)
    fun read(b: ByteArray, off: Int, len: Int): Int {
        if (off < 0 || len < 0 || len > b.size - off) throw IndexOutOfBoundsException()
        if (len == 0) return 0
        val n = b.usePinned { platform.posix.read(descriptor, it.addressOf(off), len.convert()) }
        if (n < 0) throw IOException(posixError("read"))
        return if (n == 0L) -1 else n.toInt()
    }

    override fun readFully(b: ByteArray) = readFully(b, 0, b.size)
    override fun readFully(b: ByteArray, off: Int, len: Int) {
        if (off < 0 || len < 0 || len > b.size - off) throw IndexOutOfBoundsException()
        var done = 0
        while (done < len) {
            val r = read(b, off + done, len - done)
            if (r < 0) throw EOFException()
            done += r
        }
    }

    private fun u8(): Int = read().also { if (it < 0) throw EOFException() }
    override fun readUnsignedByte(): Int = u8()
    override fun readByte(): Byte = u8().toByte()
    override fun readBoolean(): Boolean = u8() != 0
    override fun readUnsignedShort(): Int = (u8() shl 8) or u8()
    override fun readShort(): Short = readUnsignedShort().toShort()
    override fun readInt(): Int = (u8() shl 24) or (u8() shl 16) or (u8() shl 8) or u8()
    override fun readLong(): Long = (readInt().toLong() shl 32) or (readInt().toLong() and 0xffffffffL)
    override fun readFloat(): Float = Float.fromBits(readInt())
    override fun readDouble(): Double = Double.fromBits(readLong())
    override fun readUTF(): String {
        val b = ByteArray(readUnsignedShort())
        readFully(b)
        return b.decodeToString()
    }

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
    override fun write(b: ByteArray) = write(b, 0, b.size)
    override fun write(b: ByteArray, off: Int, len: Int) {
        if (off < 0 || len < 0 || len > b.size - off) throw IndexOutOfBoundsException()
        var done = 0
        while (done < len) {
            val n = b.usePinned { platform.posix.write(descriptor, it.addressOf(off + done), (len - done).convert()) }
            if (n < 0) throw IOException(posixError("write"))
            done += n.toInt()
        }
    }

    override fun writeByte(v: Int) = write(v)
    override fun writeBoolean(v: Boolean) = write(if (v) 1 else 0)
    override fun writeShort(v: Int) = write(byteArrayOf((v shr 8).toByte(), v.toByte()))
    override fun writeInt(v: Int) = write(byteArrayOf((v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte()))
    override fun writeLong(v: Long) {
        writeInt((v shr 32).toInt())
        writeInt(v.toInt())
    }

    override fun writeFloat(v: Float) = writeInt(v.toRawBits())
    override fun writeDouble(v: Double) = writeLong(v.toRawBits())
    override fun writeUTF(s: String) {
        val b = s.encodeToByteArray()
        if (b.size > 65535) throw IOException("encoded string too long: ${b.size} bytes")
        writeShort(b.size)
        write(b)
    }

    override fun close() {
        if (!closed) {
            closed = true
            platform.posix.close(descriptor)
        }
    }
}

@kotlin.native.ObjCName("JavaReader") abstract class Reader : Closeable {
    abstract fun read(cbuf: CharArray, off: Int, len: Int): Int
    open fun read(): Int {
        val one = CharArray(1)
        return if (read(one, 0, 1) <= 0) -1 else one[0].code
    }

    open fun read(cbuf: CharArray): Int = read(cbuf, 0, cbuf.size)
    fun readText(): String {
        val sb = StringBuilder()
        val buffer = CharArray(8192)
        while (true) {
            val n = read(buffer, 0, buffer.size)
            if (n < 0) break
            sb.appendRange(buffer, 0, n)
        }
        return sb.toString()
    }

    fun readLines(): List<String> = BufferedReader(this).lineSequence().toList()
    fun <T> useLines(block: (Sequence<String>) -> T): T = use { block(BufferedReader(this).lineSequence()) }
    fun forEachLine(action: (String) -> Unit) = useLines { it.forEach(action) }
    fun buffered(): BufferedReader = this as? BufferedReader ?: BufferedReader(this)
}

open class InputStreamReader(private val input: InputStream, private val charset: Charset = Charsets.UTF_8) : Reader() {
    constructor(input: InputStream, charsetName: String) : this(input, Charset.forName(charsetName))
    private var pending: CharArray = CharArray(0)
    private var pendingPos = 0
    private var carry = ByteArray(0)
    private var activeCharset: Charset? = if (charset == Charsets.UTF_16) null else charset

    private fun decodeChunk(bytes: ByteArray, end: Boolean): CharArray {
        val resolved = activeCharset ?: run {
            if (bytes.size < 2 && !end) return CharArray(0)
            if (bytes.size >= 2) {
                val b0 = bytes[0].toInt() and 0xff
                val b1 = bytes[1].toInt() and 0xff
                if (b0 == 0xFF && b1 == 0xFE) {
                    activeCharset = Charsets.UTF_16LE
                    return Charsets.UTF_16LE.decode(bytes, 2, bytes.size - 2).toCharArray()
                }
                if (b0 == 0xFE && b1 == 0xFF) {
                    activeCharset = Charsets.UTF_16BE
                    return Charsets.UTF_16BE.decode(bytes, 2, bytes.size - 2).toCharArray()
                }
            }
            activeCharset = Charsets.UTF_16BE
            Charsets.UTF_16BE
        }
        return resolved.decode(bytes, 0, bytes.size).toCharArray()
    }

    override fun read(cbuf: CharArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (pendingPos >= pending.size) {
            val chunk = ByteArray(8192)
            val n = input.read(chunk)
            if (n < 0) {
                if (carry.isEmpty()) return -1
                pending = decodeChunk(carry, true)
                carry = ByteArray(0)
                pendingPos = 0
                break
            }
            val bytes = carry + chunk.copyOf(n)
            val cs = activeCharset ?: charset
            val cut = cs.safeCut(bytes)
            if (activeCharset == null && cut < 2) {
                carry = bytes
                continue
            }
            pending = decodeChunk(bytes.copyOfRange(0, cut), false)
            pendingPos = 0
            carry = bytes.copyOfRange(cut, bytes.size)
        }
        if (pendingPos >= pending.size) return -1
        val count = minOf(len, pending.size - pendingPos)
        pending.copyInto(cbuf, off, pendingPos, pendingPos + count)
        pendingPos += count
        return count
    }

    override fun close() = input.close()
}

open class StringReader(text: String) : Reader() {
    private val chars = text.toCharArray()
    private var pos = 0
    override fun read(cbuf: CharArray, off: Int, len: Int): Int {
        if (pos >= chars.size) return -1
        val n = minOf(len, chars.size - pos)
        chars.copyInto(cbuf, off, pos, pos + n)
        pos += n
        return n
    }

    override fun close() = Unit
}

open class BufferedReader(private val source: Reader, size: Int = 8192) : Reader() {
    private val buffer = CharArray(size)
    private var pos = 0
    private var count = 0
    private var skipLf = false

    private fun fill(): Boolean {
        pos = 0
        count = source.read(buffer, 0, buffer.size).coerceAtLeast(0)
        return count > 0
    }

    override fun read(cbuf: CharArray, off: Int, len: Int): Int {
        if (pos >= count && !fill()) return -1
        val n = minOf(len, count - pos)
        buffer.copyInto(cbuf, off, pos, pos + n)
        pos += n
        return n
    }

    fun readLine(): String? {
        val sb = StringBuilder()
        while (true) {
            if (pos >= count && !fill()) return if (sb.isEmpty()) null else sb.toString()
            val c = buffer[pos++]
            if (skipLf) {
                skipLf = false
                if (c == '\n') continue
            }
            when (c) {
                '\n' -> return sb.toString()
                '\r' -> {
                    skipLf = true
                    return sb.toString()
                }
                else -> sb.append(c)
            }
        }
    }

    fun lineSequence(): Sequence<String> = generateSequence { readLine() }.constrainOnce()
    fun lines(): Sequence<String> = lineSequence()
    override fun close() = source.close()
}

@kotlin.native.ObjCName("JavaWriter") abstract class Writer : Appendable, Closeable, Flushable {
    abstract fun write(cbuf: CharArray, off: Int, len: Int)
    open fun write(str: String) = write(str.toCharArray(), 0, str.length)
    open fun write(str: String, off: Int, len: Int) = write(str.toCharArray(off, off + len), 0, len)
    open fun write(c: Int) = write(charArrayOf(c.toChar()), 0, 1)
    override fun append(value: CharSequence?): Writer = apply { write(value.toString()) }
    override fun append(value: Char): Writer = apply { write(value.code) }
    override fun append(value: CharSequence?, startIndex: Int, endIndex: Int): Writer = apply { write((value ?: "null").subSequence(startIndex, endIndex).toString()) }
    override fun flush() = Unit
}

open class OutputStreamWriter(private val out: OutputStream, private val charset: Charset = Charsets.UTF_8) : Writer() {
    private var high: Char? = null
    private var bomWritten = false

    private fun writeText(text: String) {
        if (charset == Charsets.UTF_16) {
            if (!bomWritten) {
                out.write(byteArrayOf(0xFE.toByte(), 0xFF.toByte()))
                bomWritten = true
            }
            out.write(Charsets.UTF_16BE.encode(text))
        } else out.write(charset.encode(text))
    }

    override fun write(cbuf: CharArray, off: Int, len: Int) {
        if (len <= 0) return
        var text = cbuf.concatToString(off, off + len)
        high?.let { text = it + text }
        high = text.last().takeIf { it.isHighSurrogate() }
        if (high != null) text = text.dropLast(1)
        if (text.isNotEmpty()) writeText(text)
    }

    override fun flush() = out.flush()
    override fun close() {
        high?.let { writeText(it.toString()) }
        high = null
        flush()
        out.close()
    }
}

open class BufferedWriter(private val target: Writer) : Writer() {
    private val sb = StringBuilder()
    override fun write(cbuf: CharArray, off: Int, len: Int) {
        sb.appendRange(cbuf, off, off + len)
        if (sb.length > 8192) flush()
    }

    fun newLine() = write("\n")
    override fun flush() {
        if (sb.isNotEmpty()) {
            target.write(sb.toString())
            sb.clear()
        }
        target.flush()
    }

    override fun close() {
        flush()
        target.close()
    }
}

open class StringWriter : Writer() {
    private val sb = StringBuilder()
    override fun write(cbuf: CharArray, off: Int, len: Int) {
        sb.appendRange(cbuf, off, off + len)
    }

    override fun close() = Unit
    override fun toString(): String = sb.toString()
    fun getBuffer(): StringBuilder = sb
}

open class PrintWriter(private val target: Writer) : Writer() {
    override fun write(cbuf: CharArray, off: Int, len: Int) = target.write(cbuf, off, len)
    fun print(value: Any?) = write(value.toString())
    fun println(value: Any?) = write(value.toString() + "\n")
    fun println() = write("\n")
    override fun flush() = target.flush()
    override fun close() = target.close()
}

open class PushbackInputStream(input: InputStream, private val size: Int = 1) : FilterInputStream(input) {
    private val back = ByteArray(size)
    private var pos = size

    override fun read(): Int = if (pos < size) back[pos++].toInt() and 0xff else super.read()

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (pos < size) {
            val n = minOf(len, size - pos)
            back.copyInto(b, off, pos, pos + n)
            pos += n
            return n
        }
        return super.read(b, off, len)
    }

    fun unread(b: ByteArray, off: Int, len: Int) {
        if (len > pos) throw IOException("Push back buffer is full")
        pos -= len
        b.copyInto(back, pos, off, off + len)
    }

    fun unread(b: ByteArray) = unread(b, 0, b.size)
    fun unread(b: Int) = unread(byteArrayOf(b.toByte()), 0, 1)
    override fun available(): Int = (size - pos) + super.available()
    override fun markSupported(): Boolean = false
}
