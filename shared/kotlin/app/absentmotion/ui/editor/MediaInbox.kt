package app.absentmotion.ui.editor

import android.net.Uri
import android.widget.Toast
import app.absentmotion.R
import app.absentmotion.editor.EditorState
import app.absentmotion.editor.canPaste
import app.absentmotion.editor.pasteLayer
import app.absentmotion.library.linkHttp
import app.absentmotion.platform.Context
import app.absentmotion.ui.home.TrustedHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger

internal class Incoming(val files: List<Uri> = emptyList(), val links: List<String> = emptyList(), val picture: Uri? = null) {
    val empty: Boolean get() = files.isEmpty() && links.isEmpty() && picture == null
}

internal const val MaxLinkedMediaBytes = 512L shl 20

private val MediaSource = Regex("""<(?:img|video|source)\b[^>]*?\bsrc\s*=\s*(?:"([^"]*)"|'([^']*)')""", RegexOption.IGNORE_CASE)

private val MediaTypes = mapOf(
    "image/png" to "png", "image/jpeg" to "jpg", "image/jpg" to "jpg", "image/gif" to "gif", "image/webp" to "webp", "image/bmp" to "bmp",
    "image/heic" to "heic", "image/heif" to "heif", "image/avif" to "avif", "image/svg+xml" to "svg",
    "video/mp4" to "mp4", "video/webm" to "webm", "video/quicktime" to "mov", "video/x-m4v" to "m4v", "video/x-matroska" to "mkv",
)

private val Moving = setOf("gif", "mp4", "webm", "mov", "m4v", "mkv")

internal fun mediaLinks(html: String?, uriList: String?, text: String?): List<String> {
    val found = LinkedHashSet<String>()
    html?.take(4 shl 20)?.let { page -> MediaSource.findAll(page).forEach { found += unescape(it.groupValues[1].ifEmpty { it.groupValues[2] }) } }
    uriList?.lineSequence()?.map { it.trim() }?.filter { it.isNotEmpty() && !it.startsWith("#") }?.forEach { found += it }
    text?.trim()?.takeIf { it.isNotEmpty() && it.none(Char::isWhitespace) }?.let { found += it }
    return found.filter(::usableLink)
}

private fun unescape(text: String) = text.trim().replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")

private fun usableLink(link: String): Boolean {
    if (link.startsWith("data:image/", true) || link.startsWith("data:video/", true)) return link.contains(";base64,", true)
    if (link.length > 8192) return false
    val uri = runCatching { URI(link) }.getOrNull() ?: return false
    return uri.scheme.equals("https", true) && !uri.host.isNullOrEmpty() && uri.rawUserInfo == null
}

internal fun movingLink(link: String): Boolean =
    if (link.startsWith("data:", true)) link.startsWith("data:image/gif", true) || link.startsWith("data:video/", true)
    else runCatching { URI(link).path }.getOrNull().orEmpty().substringAfterLast('.', "").lowercase() in Moving

internal fun mediaHttp(): TrustedHttp = linkHttp(timeout = 15_000) { it.scheme.equals("https", true) && !it.host.isNullOrEmpty() && it.rawUserInfo == null }

private fun freeFile(folder: File, name: String, extension: String): File {
    folder.mkdirs()
    val base = name.filter { it.isLetterOrDigit() || it in " ._-" }.trim(' ', '.').take(60).ifEmpty { java.text.SimpleDateFormat("yyyy-MM-dd HH.mm.ss", java.util.Locale.ROOT).format(java.util.Date()) }
    return generateSequence(1) { it + 1 }.map { File(folder, if (it == 1) "$base.$extension" else "$base $it.$extension") }.first { !it.exists() }
}

internal fun freePicture(folder: File): File = freeFile(folder, "", "png")

internal fun fetchMedia(link: String, folder: File, http: TrustedHttp = mediaHttp(), progress: (Int) -> Unit = {}): File {
    if (link.startsWith("data:", true)) {
        val type = link.substring(5).substringBefore(';').lowercase()
        val extension = MediaTypes[type] ?: throw IOException(type)
        val data = link.substringAfter(',')
        if (data.length > MaxLinkedMediaBytes / 3 * 4) throw IOException("too large")
        val bytes = java.util.Base64.getMimeDecoder().decode(data)
        return freeFile(folder, "", extension).also { it.writeBytes(bytes) }
    }
    val address = link.substringBefore('#')
    return http.get(address) { response ->
        if (response.responseCode != HttpURLConnection.HTTP_OK) throw IOException("${response.responseCode}")
        val type = response.contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        val path = response.url.path.orEmpty()
        val named = path.substringAfterLast('/').substringAfterLast('.', "").lowercase().takeIf { it in MediaTypes.values }
        val extension = MediaTypes[type] ?: named?.takeIf { type == "application/octet-stream" || type.isEmpty() } ?: throw IOException(type)
        val expected = response.contentLengthLong
        if (expected > MaxLinkedMediaBytes) throw IOException("too large")
        val name = runCatching { java.net.URLDecoder.decode(path.substringAfterLast('/').substringBeforeLast('.'), "UTF-8") }.getOrDefault("")
        val target = freeFile(folder, name, extension)
        val part = File(folder, target.name + ".part")
        try {
            response.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var bytes = 0L
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        val count = input.read(buffer)
                        if (count < 0) break
                        bytes += count
                        if (bytes > MaxLinkedMediaBytes) throw IOException("too large")
                        output.write(buffer, 0, count)
                        if (expected > 0) progress((bytes * 100 / expected).toInt())
                    }
                    if (bytes == 0L || expected >= 0 && bytes != expected) throw IOException("short")
                }
            }
            if (!part.renameTo(target)) throw IOException()
            target
        } finally { part.delete() }
    }
}

private suspend fun fetchWithProgress(context: Context, link: String, folder: File, http: TrustedHttp): File? = coroutineScope {
    val percent = AtomicInteger(-1)
    val download = async(Dispatchers.IO) { runCatching { runInterruptible { fetchMedia(link, folder, http) { percent.set(it) } } }.getOrNull() }
    var shown: Toast? = null
    val ticker = launch {
        delay(1000)
        var last = -1
        while (true) {
            val now = percent.get()
            if (now >= 0 && now != last) {
                last = now
                shown?.cancel()
                shown = Toast.makeText(context, context.getString(R.string.downloader_downloading, now), Toast.LENGTH_LONG).also { it.show() }
            }
            delay(500)
        }
    }
    try { download.await() } finally { ticker.cancel(); shown?.cancel() }
}

internal suspend fun EditorState.receive(context: Context, incoming: Incoming, frame: Int? = null, layer: Boolean = true, http: TrustedHttp = mediaHttp()) {
    val inbox = app.absentmotion.platform.mediaInbox(context)
    val picked = incoming.files.ifEmpty {
        val still = incoming.picture?.takeIf { incoming.links.none(::movingLink) }
        listOfNotNull(still ?: incoming.links.firstNotNullOfOrNull { link -> fetchWithProgress(context, link, inbox, http)?.let(Uri::fromFile) } ?: incoming.picture)
    }
    if (picked.isEmpty()) {
        Toast.makeText(context, context.getString(if (incoming.links.isEmpty()) R.string.paste_no_media else R.string.downloader_error_unknown), Toast.LENGTH_LONG).show()
        return
    }
    app.absentmotion.platform.addToLibrary(picked)
    if (!layer) return
    frame?.let { this.frame = it.coerceAtLeast(0) }
    val own = inbox.canonicalPath + File.separator
    addEach(picked) { uri -> addPicked(context, uri, alwaysCopy = uri.scheme != "file" || runCatching { File(uri.path.orEmpty()).canonicalPath.startsWith(own) }.getOrDefault(false)) }
}

internal suspend fun EditorState.pasteClipboard(context: Context) {
    if (canPaste && app.absentmotion.platform.layerCopyOnClipboard(context)) return pasteLayer()
    val incoming = app.absentmotion.platform.clipboardMedia(context)
    if (incoming == null || incoming.empty) {
        if (canPaste) pasteLayer()
        else if (incoming != null) Toast.makeText(context, context.getString(R.string.paste_no_media), Toast.LENGTH_SHORT).show()
        return
    }
    receive(context, incoming)
}
