package app.absentmotion.library

import app.absentmotion.R
import app.absentmotion.i18n.txt
import app.absentmotion.ui.home.TrustedHttp
import app.absentmotion.ui.home.UpdateSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

internal class ProjectLinkImportFailure(val detail: String) : IOException(detail)

internal class LinkImportUpdate(
    val fraction: Float? = null,
    val title: String? = null,
    val detail: String? = null,
    val thumbnail: File? = null,
    val template: Boolean? = null,
    val report: ImportReport? = null,
)

internal class LinkProgressReporter(val report: (LinkImportUpdate) -> Unit) :
    kotlin.coroutines.AbstractCoroutineContextElement(Key) {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<LinkProgressReporter>
}

private const val MaxProjectDownload = 256L shl 20
internal const val AlightStorageHost = "firebasestorage.googleapis.com"
internal const val OpenMotionResolverHost = "resolver.openmotionapp.my.id"
internal const val OpenMotionResolverOrigin = "https://openmotionapp.my.id"

internal enum class AlightResolverMode {
    Auto,
    Official,
    Public,
}

internal fun openMotionResolverUrl(url: URI): Boolean =
    standardHttps(url) && url.host.equals(OpenMotionResolverHost, true) &&
        url.rawPath in setOf("/api/am/official/package", "/api/am/public/package")

internal fun openMotionPackageUrl(share: URI, official: Boolean = true): URI {
    val path = if (official) "/api/am/official/package" else "/api/am/public/package"
    val encoded = java.net.URLEncoder.encode(alightHttps(share).toString(), "UTF-8")
    return URI("https://$OpenMotionResolverHost$path?url=$encoded")
}
private const val AlightStorageRoot = "/v0/b/alight-creative.appspot.com/o/"
private const val AlightId = "[A-Za-z0-9_-]{1,128}"
private val AlightSharePath = Regex("/am/(share/u/$AlightId/p/$AlightId)/?")
private val AlightShortPath = Regex("/[A-Za-z0-9_-]{1,256}/?")
private val AlightArchivePath = Regex(Regex.escape(AlightStorageRoot) + "share%2Fu%2F$AlightId%2Fp%2F$AlightId%2Fprojectfiles[.]zip")

internal fun isAlightShare(link: URI): Boolean = when (link.host?.lowercase()) {
    "alight.link", "alight.page.link" -> true
    "alightcreative.com", "www.alightcreative.com" -> link.path?.startsWith("/am/share/") == true
    else -> false
}

internal fun alightLinkIn(text: String): String? =
    Regex("""[^\s"'<>]+""").findAll(text).map { it.value.trimEnd('.', ',', ')', ']', '!', '?', ';') }
        .firstOrNull { projectFileLink(it)?.let(::isAlightShare) == true }

internal fun projectFileLink(text: String): URI? {
    val trimmed = text.trim { it.isWhitespace() || it.category == CharCategory.FORMAT }
    if (trimmed.length > 8192 || trimmed.any { it == '\\' || it.isISOControl() }) return null
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
    if (uri.scheme == null && uri.host == null) {
        return runCatching { URI("https://$trimmed") }.getOrNull()?.takeIf(::alightPage)
    }
    if (uri.host == null || uri.rawUserInfo != null || uri.rawFragment != null || uri.port > 65535) return null
    return uri.takeIf { it.scheme.equals("https", true) || it.scheme.equals("http", true) && isAlightShare(it) }
}

internal fun projectFileHttp(link: URI) = linkHttp { url -> projectFileHop(link, url) }

internal fun projectFileHop(link: URI, url: URI): Boolean =
    if (isAlightShare(link)) alightPage(url) || alightArchive(url) || openMotionResolverUrl(url)
    else projectFileLink(url.toString()) != null && url.scheme.equals("https", true) && (standardHttps(url) ||
        link.host.equals(url.host, true) && (url.port.takeUnless { it == -1 } ?: 443) == (link.port.takeUnless { it == -1 } ?: 443))

internal fun linkHttp(quiet: Boolean = false, timeout: Int = 10_000, allows: (URI) -> Boolean) = TrustedHttp(object : UpdateSource {
    override val releases = ""
    override fun asset(tag: String, name: String) = ""
    override fun allows(url: URI, first: Boolean) = allows(url)
}, connectMs = timeout, readMs = timeout, quiet = quiet)

internal fun standardHttps(url: URI) = url.scheme.equals("https", true) &&
    (url.port == -1 || url.port == 443) && url.rawUserInfo == null && url.rawFragment == null

internal fun alightPage(url: URI): Boolean {
    if (!standardHttps(url)) return false
    val path = url.rawPath.orEmpty()
    return when (url.host?.lowercase()) {
        "alight.link", "alight.page.link" -> AlightShortPath.matches(path) || path == "/" && !url.rawQuery.isNullOrEmpty()
        "alightcreative.com", "www.alightcreative.com" -> AlightSharePath.matches(path)
        else -> false
    }
}

private fun alightArchive(url: URI) = standardHttps(url) && url.host.equals(AlightStorageHost, true) &&
    AlightArchivePath.matches(url.rawPath.orEmpty()) && url.rawQuery == "alt=media"

internal fun alightPackageUrl(share: URI): URI? {
    if (!alightPage(share)) return null
    val objectPath = AlightSharePath.matchEntire(share.rawPath)?.groupValues?.get(1) ?: return null
    return URI("https://$AlightStorageHost$AlightStorageRoot${objectPath.replace("/", "%2F")}%2Fprojectfiles.zip?alt=media")
}

internal fun alightHttps(link: URI): URI = if (link.scheme.equals("http", true)) URI("https:" + link.rawSchemeSpecificPart) else link

internal fun externalAlightLink(text: String): URI? {
    if (text.length > 8192) return null
    fun share(value: String) = projectFileLink(value)?.let(::alightHttps)?.takeIf(::alightPage)
    return share(text) ?: text.split(Regex("\\s+")).mapNotNull(::share).distinct().singleOrNull()
}

internal fun resolveAlightPage(link: URI, http: TrustedHttp): URI {
    val page = alightHttps(link)
    if (!alightPage(page)) alightUnavailable()
    if (alightPackageUrl(page) != null) return page
    return http.get(page.toString()) { response ->
        response.url.toURI().takeIf { response.responseCode == HttpURLConnection.HTTP_OK && alightPackageUrl(it) != null }
            ?: alightUnavailable()
    }
}

private fun alightDownload(link: URI, http: TrustedHttp): URI = alightPackageUrl(resolveAlightPage(link, http)) ?: alightUnavailable()

private fun alightUnavailable(): Nothing = throw ImportFailed(txt(R.string.project_link_alight))

private class ResolverRejected(val status: Int, val detail: String?) : IOException(detail ?: "HTTP $status")

private fun parseResolverError(response: HttpURLConnection): String? = runCatching {
    val stream = response.errorStream ?: return@runCatching null
    val text = stream.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0
        while (total < 65536) {
            val n = input.read(buf, 0, minOf(buf.size, 65536 - total))
            if (n <= 0) break
            out.write(buf, 0, n)
            total += n
        }
        out.toString("UTF-8")
    }
    org.json.JSONObject(text).optString("error").trim().takeIf { it.isNotEmpty() }
}.getOrNull()

internal suspend fun <T> withProjectLinkFile(
    link: URI,
    cache: File,
    http: TrustedHttp,
    onProgress: (bytes: Long, totalBytes: Long) -> Unit = { _, _ -> },
    resolverMode: AlightResolverMode = AlightResolverMode.Auto,
    use: suspend (File) -> T,
): T {
    val alight = isAlightShare(link)
    var temporary: File? = null
    fun downloadUrl(targetUrl: URI, headers: Map<String, String>, fromResolver: Boolean) {
        temporary?.delete()
        temporary = null
        var attempt: File? = null
        try {
            http.get(targetUrl.toString(), headers) { response ->
                if (response.responseCode != HttpURLConnection.HTTP_OK) {
                    if (fromResolver) throw ResolverRejected(response.responseCode, parseResolverError(response))
                    if (alight && response.responseCode in 400..499) alightUnavailable()
                    throw IOException()
                }
                val contentType = response.contentType?.substringBefore(';')?.trim()?.lowercase()
                if (contentType in setOf("text/html", "application/xhtml+xml") || (fromResolver && contentType == "application/json")) {
                    throw ImportFailed(txt(R.string.project_link_web_page))
                }
                val expected = response.contentLengthLong
                if (expected > MaxProjectDownload) throw ImportFailed(txt(R.string.project_link_too_large))
                onProgress(0L, expected)
                val target = File.createTempFile("project-link-", ".tmp", cache).also { attempt = it }
                response.inputStream.use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var bytes = 0L
                        var reported = 0L
                        val step = if (expected > 0) maxOf(16L * 1024L, expected / 200L) else 32L * 1024L
                        while (true) {
                            if (Thread.currentThread().isInterrupted) throw InterruptedException()
                            val count = input.read(buffer)
                            if (count < 0) break
                            bytes += count
                            if (bytes > MaxProjectDownload) throw ImportFailed(txt(R.string.project_link_too_large))
                            output.write(buffer, 0, count)
                            if (bytes - reported >= step || expected > 0 && bytes >= expected) {
                                reported = bytes
                                onProgress(bytes, expected)
                            }
                        }
                        if (bytes == 0L || expected >= 0 && bytes != expected) throw IOException()
                        onProgress(bytes, if (expected > 0) expected else bytes)
                    }
                }
            }
            temporary = attempt
        } catch (e: Exception) {
            attempt?.delete()
            throw e
        }
    }
    try {
        runInterruptible(Dispatchers.IO) {
            onProgress(0L, -1L)
            if (!alight) {
                downloadUrl(link, emptyMap(), fromResolver = false)
                return@runInterruptible
            }
            val resolverHeaders = mapOf("Origin" to OpenMotionResolverOrigin)
            when (resolverMode) {
                AlightResolverMode.Official -> try {
                    downloadUrl(openMotionPackageUrl(link, official = true), resolverHeaders, fromResolver = true)
                } catch (e: ResolverRejected) {
                    throw ProjectLinkImportFailure(e.detail ?: "Resolver Cloudflare menolak permintaan (HTTP ${e.status}).")
                }
                AlightResolverMode.Public -> try {
                    downloadUrl(openMotionPackageUrl(link, official = false), resolverHeaders, fromResolver = true)
                } catch (e: InterruptedException) {
                    throw e
                } catch (e: app.absentmotion.platform.MobileDataRefused) {
                    throw e
                } catch (_: Exception) {
                    downloadUrl(alightDownload(link, http), emptyMap(), fromResolver = false)
                }
                AlightResolverMode.Auto -> {
                    var lastResolverDetail: String? = null
                    val gotOfficial = try {
                        downloadUrl(openMotionPackageUrl(link, official = true), resolverHeaders, fromResolver = true)
                        true
                    } catch (e: InterruptedException) {
                        throw e
                    } catch (e: app.absentmotion.platform.MobileDataRefused) {
                        throw e
                    } catch (e: Exception) {
                        lastResolverDetail = (e as? ResolverRejected)?.detail
                        false
                    }
                    if (!gotOfficial) {
                        val gotPublic = try {
                            downloadUrl(openMotionPackageUrl(link, official = false), resolverHeaders, fromResolver = true)
                            true
                        } catch (e: InterruptedException) {
                            throw e
                        } catch (e: app.absentmotion.platform.MobileDataRefused) {
                            throw e
                        } catch (e: Exception) {
                            lastResolverDetail = (e as? ResolverRejected)?.detail ?: lastResolverDetail
                            false
                        }
                        if (!gotPublic) {
                            try {
                                downloadUrl(alightDownload(link, http), emptyMap(), fromResolver = false)
                            } catch (e: Exception) {
                                if (e is InterruptedException || e is app.absentmotion.platform.MobileDataRefused) throw e
                                if (lastResolverDetail != null) throw ProjectLinkImportFailure(lastResolverDetail)
                                throw e
                            }
                        }
                    }
                }
            }
        }
        return use(requireNotNull(temporary))
    } finally {
        temporary?.delete()
    }
}
