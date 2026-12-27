@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package java.nio.file

import java.io.File
import java.io.IOException
import java.nio.file.attribute.FileTime
import java.util.concurrent.TimeUnit
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import platform.posix.S_IFLNK
import platform.posix.S_IFMT
import platform.posix.lstat
import platform.posix.stat

open class FileSystemException(val file: String?, val otherFile: String? = null, val reason: String? = null) : IOException(listOfNotNull(file, otherFile?.let { " -> $it" }, reason?.let { ": $it" }).joinToString(""))
class NoSuchFileException(file: String?, other: String? = null, reason: String? = null) : FileSystemException(file, other, reason)
class AccessDeniedException(file: String?, other: String? = null, reason: String? = null) : FileSystemException(file, other, reason)

data class FileStore internal constructor(private val device: Long)
class FileAlreadyExistsException(file: String?, other: String? = null, reason: String? = null) : FileSystemException(file, other, reason)
class DirectoryNotEmptyException(dir: String?) : FileSystemException(dir)
class AtomicMoveNotSupportedException(source: String?, target: String?, reason: String?) : FileSystemException(source, target, reason)

interface CopyOption
enum class StandardCopyOption : CopyOption { REPLACE_EXISTING, COPY_ATTRIBUTES, ATOMIC_MOVE }
enum class LinkOption : CopyOption { NOFOLLOW_LINKS }

@kotlin.native.ObjCName("JavaPath") class Path internal constructor(internal val text: String) : Comparable<Path> {
    fun toFile(): File = File(text)
    fun resolve(other: String): Path = Path(File(File(text), other).path)
    val fileName: Path? get() = text.substringAfterLast('/').takeIf { it.isNotEmpty() }?.let(::Path)
    val parent: Path? get() = File(text).parent?.let(::Path)
    fun toAbsolutePath(): Path = Path(File(text).absolutePath)
    val nameCount: Int get() = text.split('/').count { it.isNotEmpty() }
    fun getName(index: Int): Path = Path(text.split('/').filter { it.isNotEmpty() }[index])
    fun normalize(): Path {
        val absolute = text.startsWith("/")
        val parts = text.split('/').fold(ArrayList<String>()) { out, part ->
            when (part) {
                "", "." -> if (out.isEmpty() && absolute) out.apply { add("") } else out
                ".." -> out.apply {
                    if (isNotEmpty() && last() != "" && last() != "..") removeAt(lastIndex)
                    else if (!absolute) add("..")
                }
                else -> out.apply { add(part) }
            }
        }
        return Path(parts.joinToString("/").ifEmpty { if (absolute) "/" else "" })
    }
    fun startsWith(other: Path): Boolean = text == other.text || text.startsWith(other.text.trimEnd('/') + "/")
    fun relativize(other: Path): Path = Path(other.text.removePrefix(text.trimEnd('/')).trimStart('/'))
    override fun compareTo(other: Path): Int = text.compareTo(other.text)
    override fun equals(other: Any?): Boolean = other is Path && other.text == text
    override fun hashCode(): Int = text.hashCode()
    override fun toString(): String = text

    companion object {
        fun of(first: String, vararg more: String): Path = Path(more.fold(File(first)) { f, m -> File(f, m) }.path)
    }
}

object Paths {
    fun get(first: String, vararg more: String): Path = Path.of(first, *more)
}

object Files {
    fun isWritable(path: Path): Boolean = platform.posix.access(path.text, platform.posix.W_OK) == 0
    fun getFileStore(path: Path): FileStore = memScoped {
        val st = alloc<stat>()
        if (platform.posix.stat(path.text, st.ptr) != 0) throw NoSuchFileException(path.text)
        FileStore(st.st_dev.toLong())
    }
    private fun modeOf(path: Path, options: Array<out LinkOption>): Int? = memScoped {
        val st = alloc<stat>()
        val rc = if (LinkOption.NOFOLLOW_LINKS in options) lstat(path.text, st.ptr) else platform.posix.stat(path.text, st.ptr)
        if (rc == 0) st.st_mode.toInt() else null
    }
    fun exists(path: Path, vararg options: LinkOption): Boolean = modeOf(path, options) != null
    fun isDirectory(path: Path, vararg options: LinkOption): Boolean = modeOf(path, options)?.let { (it and platform.posix.S_IFMT) == platform.posix.S_IFDIR } == true
    fun isRegularFile(path: Path, vararg options: LinkOption): Boolean = modeOf(path, options)?.let { (it and platform.posix.S_IFMT) == platform.posix.S_IFREG } == true
    fun isSymbolicLink(path: Path): Boolean = memScoped {
        val st = alloc<stat>()
        lstat(path.text, st.ptr) == 0 && (st.st_mode.toInt() and S_IFMT) == S_IFLNK
    }

    fun size(path: Path): Long = path.toFile().length()
    fun getLastModifiedTime(path: Path, vararg options: LinkOption): FileTime = memScoped {
        val st = alloc<stat>()
        val rc = if (LinkOption.NOFOLLOW_LINKS in options) lstat(path.text, st.ptr) else platform.posix.stat(path.text, st.ptr)
        if (rc != 0) throw NoSuchFileException(path.text)
        FileTime.fromMillis(st.st_mtimespec.tv_sec * 1000L + st.st_mtimespec.tv_nsec / 1_000_000L)
    }

    @Suppress("UNCHECKED_CAST")
    fun <A : java.nio.file.attribute.BasicFileAttributes> readAttributes(path: Path, type: JavaClass<A>, vararg options: LinkOption): A = memScoped {
        val st = alloc<stat>()
        val rc = if (LinkOption.NOFOLLOW_LINKS in options) lstat(path.text, st.ptr) else platform.posix.stat(path.text, st.ptr)
        if (rc != 0) throw NoSuchFileException(path.toString())
        val mode = st.st_mode.toInt() and platform.posix.S_IFMT
        val modified = FileTime.fromMillis(st.st_mtimespec.tv_sec * 1000L + st.st_mtimespec.tv_nsec / 1_000_000L)
        val length = st.st_size
        val key = "${st.st_dev}:${st.st_ino}"
        object : java.nio.file.attribute.BasicFileAttributes {
            override fun lastModifiedTime() = modified
            override fun lastAccessTime() = modified
            override fun creationTime() = modified
            override fun isRegularFile() = mode == platform.posix.S_IFREG
            override fun isDirectory() = mode == platform.posix.S_IFDIR
            override fun size() = length
            override fun fileKey(): Any? = key
        } as A
    }
    fun deleteIfExists(path: Path): Boolean {
        val file = path.toFile()
        val rc = if (isDirectory(path, LinkOption.NOFOLLOW_LINKS)) platform.posix.rmdir(file.path) else platform.posix.unlink(file.path)
        if (rc == 0) return true
        val err = platform.posix.errno
        if (err == platform.posix.ENOENT) return false
        if (err == platform.posix.ENOTEMPTY) throw DirectoryNotEmptyException(path.text)
        throw FileSystemException(path.text, reason = java.io.posixError("deleteIfExists"))
    }
    fun delete(path: Path) {
        if (!path.toFile().delete()) throw NoSuchFileException(path.text)
    }

    fun createDirectories(path: Path): Path = path.also {
        val f = it.toFile()
        if (!f.isDirectory && !f.mkdirs() && !f.isDirectory) throw IOException("cannot create ${it.text}")
    }

    fun createDirectory(path: Path): Path = path.also {
        if (it.toFile().exists()) throw FileAlreadyExistsException(it.text)
        if (!it.toFile().mkdir()) throw IOException("cannot create ${it.text}")
    }

    fun createTempDirectory(dir: Path, prefix: String): Path {
        while (true) {
            val candidate = File(dir.toFile(), prefix + kotlin.random.Random.nextLong().toULong().toString(36))
            if (candidate.mkdir()) return candidate.toPath()
            if (platform.posix.errno != platform.posix.EEXIST) {
                val problem = java.io.posixError("createTempDirectory")
                if (!dir.toFile().isDirectory) throw NoSuchFileException(dir.text)
                throw IOException(problem)
            }
        }
    }

    fun createTempDirectory(prefix: String): Path = createTempDirectory(Path(System.getProperty("java.io.tmpdir")!!), prefix)

    fun move(source: Path, target: Path, vararg options: CopyOption): Path {
        if (!source.toFile().exists()) throw NoSuchFileException(source.text)
        if (StandardCopyOption.REPLACE_EXISTING !in options && target.toFile().exists()) throw FileAlreadyExistsException(target.text)
        if (platform.posix.rename(source.text, target.text) != 0) throw FileSystemException(source.text, target.text, "rename failed")
        return target
    }

    fun copy(source: Path, target: Path, vararg options: CopyOption): Path {
        source.toFile().copyTo(target.toFile(), overwrite = StandardCopyOption.REPLACE_EXISTING in options)
        if (StandardCopyOption.COPY_ATTRIBUTES in options) target.toFile().setLastModified(source.toFile().lastModified())
        return target
    }

    fun readAllBytes(path: Path): ByteArray = path.toFile().readBytes()
    fun write(path: Path, bytes: ByteArray): Path = path.also { it.toFile().writeBytes(bytes) }
    fun newInputStream(path: Path): java.io.InputStream = path.toFile().inputStream()
    fun newOutputStream(path: Path): java.io.OutputStream = path.toFile().outputStream()
}
