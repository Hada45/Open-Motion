package app.absentmotion.library

import app.absentmotion.platform.Context
import java.io.File
import java.net.URI

fun openableUri(uri: String): String {
    if (uri.substringBefore(':', "").lowercase() !in OPENABLE_SCHEMES) throw SecurityException("Not a local media address")
    return uri
}

private val OPENABLE_SCHEMES = setOf("content", "file")

internal fun onNetwork(file: File): Boolean = file.path.startsWith("\\\\")

internal fun onNetwork(uri: String): Boolean = runCatching { URI(uri).path.orEmpty().replace('\\', '/').startsWith("//") }.getOrDefault(true)

internal fun modelFolder(uri: String): File? {
    if (!uri.startsWith("file:", ignoreCase = true)) return null
    return runCatching { File(URI(uri)).canonicalFile.parentFile }.getOrNull()?.takeIf { it.name.startsWith("model-") && it.isDirectory }
}

class MediaAccess private constructor(private val filesDir: File?, private val own: List<File> = emptyList()) {
    fun allows(uri: String): Boolean = allows(uri, app.absentmotion.platform.PlatformFeatures.userFiles)

    private fun allows(uri: String, userFiles: Boolean): Boolean {
        if (filesDir == null) return true
        return when (uri.substringBefore(':', "").lowercase()) {
            "content" -> uri.startsWith("content://", ignoreCase = true) && uri.substring("content://".length).substringBefore('/').isNotEmpty()
            "file" -> {
                if (!userFiles && !onNetwork(filesDir) && runCatching { onNetwork(File(URI(uri))) }.getOrDefault(true)) return false
                val target = resolvedPath(uri) ?: return false
                val base = canonicalPath(filesDir) ?: return false
                inMediaFolder(base, target) || own.any { canonicalPath(it)?.let { dir -> inside(dir, target) } == true } || userFiles && !inside(base, target) && target != base
            }
            else -> false
        }
    }

    fun defused(uri: String, userFiles: Boolean = app.absentmotion.platform.PlatformFeatures.userFiles): String =
        if (filesDir == null || uri.isEmpty() || uri.startsWith(BLOCKED) || allows(uri, userFiles)) uri else BLOCKED + uri

    fun imported(uri: String): String = if (filesDir != null && (uri.startsWith("content:", ignoreCase = true) || uri.startsWith("file:", ignoreCase = true))) BLOCKED + uri else defused(uri)

    fun importedFont(font: String): File? {
        if (filesDir == null || !font.startsWith("imported?")) return null
        val name = File(app.absentmotion.fonts.FontName.parse(font).family).name.takeIf(::safeSegment) ?: return null
        return File(filesDir, "fonts/imported/$name").takeIf { it.isFile }
    }

    companion object {
        internal const val BLOCKED = "blocked-"

        val Unlimited = MediaAccess(null)

        fun forPhone(filesDir: File, vararg own: File?) = MediaAccess(filesDir, own.filterNotNull())

        fun forApp(context: Context): MediaAccess = forPhone(context.filesDir)

        private fun canonicalPath(file: File): java.nio.file.Path? = try {
            file.canonicalFile.toPath()
        } catch (e: Exception) {
            null
        }

        private fun resolvedPath(uri: String): java.nio.file.Path? = try {
            File(URI(uri)).canonicalFile.toPath()
        } catch (e: Exception) {
            null
        }

        private fun inside(base: java.nio.file.Path, path: java.nio.file.Path): Boolean =
            path.startsWith(base) && path != base

        private fun inMediaFolder(base: java.nio.file.Path, path: java.nio.file.Path): Boolean {
            val inside = if (path.startsWith(base) && path != base) base.relativize(path) else null
            return when (inside?.getName(0)?.toString()) {
                "media" -> inside.nameCount > 1
                "templates" -> inside.nameCount > 3 && inside.getName(2).toString() == "media"
                else -> false
            }
        }
    }
}
