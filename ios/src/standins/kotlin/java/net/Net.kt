@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package java.net

import app.absentmotion.ios.copied
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.cinterop.alloc
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.toKString
import kotlinx.cinterop.value
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSError
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSLocale
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSURL
import platform.Foundation.NSURLErrorCannotFindHost
import platform.Foundation.NSURLErrorCannotConnectToHost
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorTimedOut
import platform.Foundation.NSURLErrorNotConnectedToInternet
import platform.Foundation.NSURLErrorServerCertificateUntrusted
import platform.Foundation.NSURLErrorSecureConnectionFailed
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData
import platform.Foundation.NSURLRequest
import platform.Foundation.NSURLResponse
import platform.Foundation.NSURLSession
import platform.Foundation.NSURLSessionConfiguration
import platform.Foundation.NSURLSessionTask
import platform.Foundation.NSURLSessionDataTask
import platform.Foundation.NSURLSessionDataDelegateProtocol
import platform.Foundation.NSURLSessionResponseAllow
import platform.Foundation.NSURLSessionResponseDisposition
import platform.Foundation.NSCondition
import platform.Foundation.NSData
import platform.Foundation.NSUUID
import platform.Foundation.create
import platform.Foundation.setHTTPBodyStream
import platform.Foundation.inputStreamWithFileAtPath
import platform.Foundation.setHTTPMethod
import platform.Foundation.setValue
import platform.Foundation.timeIntervalSince1970
import platform.darwin.NSObject

open class URISyntaxException(val input: String, val reason: String) : Exception("$reason: $input")
open class MalformedURLException(message: String?) : IOException(message)
open class UnknownHostException(message: String? = null) : IOException(message)
open class SocketException(message: String? = null) : IOException(message)
open class BindException(message: String? = null) : SocketException(message)
open class ConnectException(message: String? = null) : SocketException(message)
open class NoRouteToHostException(message: String? = null) : SocketException(message)
open class SocketTimeoutException(message: String? = null) : java.io.InterruptedIOException(message)
open class ProtocolException(message: String? = null) : IOException(message)

private val UriPattern = Regex("^(([^:/?#]+):)?(//([^/?#]*))?([^?#]*)(\\?([^#]*))?(#(.*))?")
private const val Illegal = " \"<>\\^`{|}"

class URI(private val text: String) : Comparable<URI> {
    val scheme: String?
    val rawAuthority: String?
    val rawPath: String?
    val rawQuery: String?
    val rawFragment: String?

    init {
        text.forEachIndexed { i, c -> if (c in Illegal || c.code < 0x20) throw URISyntaxException(text, "Illegal character in URI at index $i") }
        val m = UriPattern.matchEntire(text) ?: throw URISyntaxException(text, "Malformed URI")
        scheme = m.groups[2]?.value
        rawAuthority = m.groups[4]?.value
        rawPath = m.groups[5]?.value ?: ""
        rawQuery = m.groups[7]?.value
        rawFragment = m.groups[9]?.value
        if (scheme != null && !Regex("[A-Za-z][A-Za-z0-9+.-]*").matches(scheme)) throw URISyntaxException(text, "Illegal character in scheme name")
    }

    constructor(scheme: String?, host: String?, path: String?, fragment: String?) : this(build(scheme, host?.let { "//$it" } ?: if (scheme == "file") "//" else null, path, null, fragment))
    constructor(scheme: String?, authority: String?, path: String?, query: String?, fragment: String?) : this(build(scheme, authority?.let { "//$it" }, path, query, fragment))
    constructor(scheme: String?, userInfo: String?, host: String?, port: Int, path: String?, query: String?, fragment: String?) :
        this(build(scheme, host?.let { "//" + (userInfo?.let { u -> "$u@" } ?: "") + it + (if (port >= 0) ":$port" else "") }, path, query, fragment))

    val authority: String? get() = rawAuthority?.let(::decode)
    val path: String? get() = rawPath?.let(::decode)
    val query: String? get() = rawQuery?.let(::decode)
    val fragment: String? get() = rawFragment?.let(::decode)
    val userInfo: String? get() = rawAuthority?.substringBefore('@', "")?.ifEmpty { null }
    val rawUserInfo: String? get() = userInfo
    val host: String? get() = rawAuthority?.substringAfter('@')?.let { a -> if (a.startsWith("[")) a.substringBefore(']') + "]" else a.substringBefore(':') }?.ifEmpty { null }
    val port: Int get() = rawAuthority?.substringAfter('@')?.substringAfterLast(']')?.substringAfter(':', "")?.toIntOrNull() ?: -1
    val isAbsolute: Boolean get() = scheme != null
    val isOpaque: Boolean get() = scheme != null && rawAuthority == null && !(rawPath ?: "").startsWith("/")
    val rawSchemeSpecificPart: String get() = text.substringAfter(':').substringBefore('#')
    val schemeSpecificPart: String get() = decode(rawSchemeSpecificPart)

    fun toURL(): URL {
        if (scheme == null) throw IllegalArgumentException("URI is not absolute")
        return URL(text)
    }

    fun normalize(): URI = URI(build(scheme, rawAuthority?.let { "//$it" }, removeDots(rawPath ?: ""), rawQuery, rawFragment, encode = false))
    fun resolve(other: String): URI = resolve(URI(other))
    fun resolve(other: URI): URI {
        if (other.scheme != null) return other
        if (other.rawAuthority != null) return URI(build(scheme, "//" + other.rawAuthority, other.rawPath, other.rawQuery, other.rawFragment, encode = false))
        val p = other.rawPath ?: ""
        if (p.isEmpty()) return URI(build(scheme, rawAuthority?.let { "//$it" }, rawPath, other.rawQuery ?: rawQuery, other.rawFragment, encode = false))
        val merged = if (p.startsWith("/")) p else (rawPath ?: "").substringBeforeLast('/', "") + "/" + p
        return URI(build(scheme, rawAuthority?.let { "//$it" }, removeDots(merged), other.rawQuery, other.rawFragment, encode = false))
    }

    fun relativize(other: URI): URI {
        val base = (rawPath ?: "").let { if (it.endsWith("/")) it else "$it/" }
        val p = other.rawPath ?: ""
        return if (scheme == other.scheme && rawAuthority == other.rawAuthority && p.startsWith(base)) URI(p.removePrefix(base)) else other
    }

    fun toASCIIString(): String = text
    override fun toString(): String = text
    override fun equals(other: Any?): Boolean = other is URI && other.text == text
    override fun hashCode(): Int = text.hashCode()
    override fun compareTo(other: URI): Int = text.compareTo(other.text)

    companion object {
        fun create(text: String): URI = try {
            URI(text)
        } catch (e: URISyntaxException) {
            throw IllegalArgumentException(e.message, e)
        }

        private fun encodePart(s: String, keep: String): String = buildString {
            for (b in s.encodeToByteArray()) {
                val c = (b.toInt() and 0xff)
                val ch = c.toChar()
                if (c < 0x80 && (ch.isLetterOrDigit() || ch in "-._~!$&'()*+,;=:@" || ch in keep)) append(ch) else append("%" + c.toString(16).uppercase().padStart(2, '0'))
            }
        }

        private fun build(scheme: String?, authority: String?, path: String?, query: String?, fragment: String?, encode: Boolean = true): String = buildString {
            if (scheme != null) append(scheme).append(':')
            if (authority != null) append(authority)
            if (path != null) append(if (encode) encodePart(path, "/") else path)
            if (query != null) append('?').append(if (encode) encodePart(query, "/?") else query)
            if (fragment != null) append('#').append(if (encode) encodePart(fragment, "/?") else fragment)
        }

        private fun removeDots(path: String): String {
            val out = ArrayList<String>()
            val parts = path.split('/')
            parts.forEachIndexed { i, seg ->
                when (seg) {
                    "." -> if (i == parts.lastIndex) out += ""
                    ".." -> {
                        if (out.size > 1) out.removeAt(out.lastIndex)
                        if (i == parts.lastIndex) out += ""
                    }
                    else -> out += seg
                }
            }
            return out.joinToString("/")
        }

        fun decode(s: String): String {
            if ('%' !in s) return s
            val out = ByteArrayOutputStream()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '%' && i + 2 < s.length && s.substring(i + 1, i + 3).toIntOrNull(16) != null) {
                    out.write(s.substring(i + 1, i + 3).toInt(16))
                    i += 3
                } else {
                    out.write(c.toString().encodeToByteArray())
                    i++
                }
            }
            return out.toByteArray().decodeToString()
        }
    }
}

@kotlin.native.ObjCName("JavaURL") class URL(private val spec: String) {
    private val uri: URI = try {
        URI(spec)
    } catch (e: URISyntaxException) {
        throw MalformedURLException(e.message)
    }
    val protocol: String get() = uri.scheme ?: throw MalformedURLException("no protocol: $spec")
    val host: String get() = uri.host ?: ""
    val port: Int get() = uri.port
    val path: String get() = uri.rawPath ?: ""
    val query: String? get() = uri.rawQuery
    val file: String get() = path + (query?.let { "?$it" } ?: "")
    fun toURI(): URI = uri
    fun toExternalForm(): String = spec
    override fun toString(): String = spec
    override fun equals(other: Any?): Boolean = other is URL && other.spec == spec
    override fun hashCode(): Int = spec.hashCode()

    fun openConnection(): URLConnection = when (protocol.lowercase()) {
        "https" -> javax.net.ssl.HttpsURLConnection(this)
        "http" -> HttpURLConnection(this)
        else -> throw IOException("unsupported protocol $protocol")
    }

    fun openStream(): InputStream = openConnection().inputStream
    fun readBytes(): ByteArray = openStream().use { it.readBytes() }
    fun readText(): String = readBytes().decodeToString()
}

abstract class URLConnection(url: URL) {
    open var url: URL = url
        protected set
    var connectTimeout: Int = 0
    var readTimeout: Int = 0
    var useCaches: Boolean = true
    var doInput: Boolean = true
    var doOutput: Boolean = false
    abstract fun connect()
    abstract val inputStream: InputStream
    abstract val outputStream: OutputStream
    abstract fun getHeaderField(name: String): String?
    abstract val headerFields: Map<String?, List<String>>
    open val contentLengthLong: Long get() = getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
    open val contentLength: Int get() = contentLengthLong.let { if (it > Int.MAX_VALUE) -1 else it.toInt() }
    open val contentEncoding: String? get() = getHeaderField("Content-Encoding")
    open val contentType: String? get() = getHeaderField("Content-Type")
    open val lastModified: Long get() = getHeaderField("Last-Modified")?.let(::httpDate) ?: 0L
    fun getHeaderFieldLong(name: String, fallback: Long): Long = getHeaderField(name)?.toLongOrNull() ?: fallback
    fun getHeaderFieldInt(name: String, fallback: Int): Int = getHeaderField(name)?.toIntOrNull() ?: fallback
}

private fun httpDate(text: String): Long? = NSDateFormatter().apply {
    locale = NSLocale(localeIdentifier = "en_US_POSIX")
    dateFormat = "EEE, dd MMM yyyy HH:mm:ss zzz"
}.dateFromString(text)?.let { (it.timeIntervalSince1970 * 1000).toLong() }

private fun httpFailure(e: NSError): IOException {
    val text = e.localizedDescription
    return when {
        e.domain != NSURLErrorDomain -> IOException(text)
        e.code == NSURLErrorTimedOut -> SocketTimeoutException(text)
        e.code == NSURLErrorCannotFindHost -> UnknownHostException(text)
        e.code == NSURLErrorCannotConnectToHost || e.code == NSURLErrorNotConnectedToInternet -> ConnectException(text)
        e.code == NSURLErrorServerCertificateUntrusted || e.code == NSURLErrorSecureConnectionFailed -> javax.net.ssl.SSLHandshakeException(text)
        else -> IOException(text)
    }
}

private class HttpBody(private val task: NSURLSessionDataTask) {
    private val state = NSCondition()
    private val chunks = ArrayDeque<ByteArray>()
    private var head = 0
    private var held = 0L
    private var paused = false
    private var response: NSURLResponse? = null
    private var failure: NSError? = null
    private var complete = false
    private var closed = false

    private inline fun <T> locked(block: () -> T): T {
        state.lock()
        try {
            return block()
        } finally {
            state.unlock()
        }
    }

    fun received(reply: NSURLResponse) = locked {
        response = reply
        state.broadcast()
    }

    fun received(data: NSData) {
        val bytes = data.bytes?.copied(data.length.toInt()) ?: return
        locked {
            if (closed) return
            chunks.addLast(bytes)
            held += bytes.size
            if (held > LIMIT && !paused) {
                paused = true
                task.suspend()
            }
            state.broadcast()
        }
    }

    fun finished(error: NSError?) = locked {
        failure = error
        complete = true
        state.broadcast()
    }

    fun awaitResponse(): NSURLResponse = locked {
        while (response == null && !complete && !closed) state.wait()
        if (closed) throw IOException("HTTP connection closed")
        response ?: throw failure?.let(::httpFailure) ?: IOException("Missing HTTP response")
    }

    fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        return locked { readLocked(b, off, len) }
    }

    private fun readLocked(b: ByteArray, off: Int, len: Int): Int {
        while (chunks.isEmpty() && !complete && !closed) state.wait()
        if (closed) throw IOException("Stream closed")
        val first = chunks.firstOrNull() ?: throw failure?.let(::httpFailure) ?: return -1
        val n = minOf(len, first.size - head)
        first.copyInto(b, off, head, head + n)
        head += n
        if (head == first.size) {
            chunks.removeFirst()
            head = 0
        }
        held -= n
        if (paused && held < LIMIT / 2) {
            paused = false
            task.resume()
        }
        return n
    }

    fun available(): Int = locked { if (chunks.isEmpty()) 0 else held.coerceAtMost(Int.MAX_VALUE.toLong()).toInt() }

    fun close() {
        locked {
            if (closed) return
            closed = true
            chunks.clear()
            held = 0
            state.broadcast()
        }
        task.cancel()
    }

    companion object {
        const val LIMIT = 4L shl 20
    }
}

private class HttpRouter(private val follow: Boolean) : NSObject(), NSURLSessionDataDelegateProtocol {
    private val bodies = HashMap<ULong, HttpBody>()

    fun start(task: NSURLSessionDataTask, body: HttpBody) {
        synchronized(bodies) { bodies[task.taskIdentifier] = body }
        task.resume()
    }

    private fun body(task: NSURLSessionTask): HttpBody? = synchronized(bodies) { bodies[task.taskIdentifier] }

    override fun URLSession(session: NSURLSession, dataTask: NSURLSessionDataTask, didReceiveResponse: NSURLResponse, completionHandler: (NSURLSessionResponseDisposition) -> Unit) {
        body(dataTask)?.received(didReceiveResponse)
        completionHandler(NSURLSessionResponseAllow)
    }

    override fun URLSession(session: NSURLSession, dataTask: NSURLSessionDataTask, didReceiveData: NSData) {
        body(dataTask)?.received(didReceiveData)
    }

    override fun URLSession(session: NSURLSession, task: NSURLSessionTask, didCompleteWithError: NSError?) {
        synchronized(bodies) { bodies.remove(task.taskIdentifier) }?.finished(didCompleteWithError)
    }

    override fun URLSession(
        session: NSURLSession,
        task: NSURLSessionTask,
        willPerformHTTPRedirection: NSHTTPURLResponse,
        newRequest: NSURLRequest,
        completionHandler: (NSURLRequest?) -> Unit,
    ) = completionHandler(if (follow) newRequest else null)
}

private val followRouter = HttpRouter(true)
private val manualRouter = HttpRouter(false)
private val followSession by lazy { NSURLSession.sessionWithConfiguration(NSURLSessionConfiguration.defaultSessionConfiguration, followRouter, null) }
private val manualRedirectSession by lazy { NSURLSession.sessionWithConfiguration(NSURLSessionConfiguration.defaultSessionConfiguration, manualRouter, null) }

open class HttpURLConnection(url: URL) : URLConnection(url) {
    var requestMethod: String = "GET"
    var instanceFollowRedirects: Boolean = true
    private val requestHeaders = LinkedHashMap<String, String>()
    private var upload: File? = null
    private var uploadStream: OutputStream? = null
    private var done = false
    private var status = -1
    private var message: String? = null
    private var headers: Map<String, String> = emptyMap()
    private val transfer = Any()
    private var body: HttpBody? = null
    private var disconnected = false

    fun setRequestProperty(key: String, value: String) {
        requestHeaders[key] = value
    }

    fun addRequestProperty(key: String, value: String) {
        requestHeaders[key] = requestHeaders[key]?.let { "$it, $value" } ?: value
    }

    fun getRequestProperty(key: String): String? = requestHeaders.entries.firstOrNull { it.key.equals(key, true) }?.value
    fun setChunkedStreamingMode(size: Int) = Unit
    fun setFixedLengthStreamingMode(size: Long) = Unit
    fun setFixedLengthStreamingMode(size: Int) = Unit

    override fun connect() {
        if (done) return
        val request = NSMutableURLRequest(uRL = NSURL(string = url.toString()))
        request.setHTTPMethod(requestMethod)
        val timeout = (connectTimeout + readTimeout).takeIf { it > 0 }?.let { it / 1000.0 } ?: 60.0
        request.setTimeoutInterval(timeout)
        if (!useCaches) request.setCachePolicy(NSURLRequestReloadIgnoringLocalCacheData)
        requestHeaders.forEach { (k, v) -> request.setValue(v, forHTTPHeaderField = k) }
        uploadStream?.close()
        val sent = upload?.takeIf { doOutput && it.length() > 0 }
        if (sent != null) {
            if (requestHeaders.keys.none { it.equals("Content-Length", true) }) request.setValue(sent.length().toString(), forHTTPHeaderField = "Content-Length")
            request.setHTTPBodyStream(platform.Foundation.NSInputStream.inputStreamWithFileAtPath(sent.path))
        }
        val session = if (instanceFollowRedirects) followSession else manualRedirectSession
        val router = if (instanceFollowRedirects) followRouter else manualRouter
        val task = session.dataTaskWithRequest(request)
        val pipe = HttpBody(task)
        try {
            synchronized(transfer) {
                if (disconnected) throw IOException("HTTP connection closed")
                body = pipe
                router.start(task, pipe)
            }
            val http = pipe.awaitResponse() as? NSHTTPURLResponse ?: throw IOException("Missing HTTP response")
            status = http.statusCode.toInt()
            headers = http.allHeaderFields.entries.associate { it.key.toString() to it.value.toString() }
            if (headers.keys.any { it.equals("Content-Encoding", true) }) {
                headers = headers.filterKeys { !it.equals("Content-Encoding", true) && !it.equals("Content-Length", true) }
            }
            http.URL?.absoluteString?.let { url = URL(it) }
            synchronized(transfer) {
                if (disconnected) throw IOException("HTTP connection closed")
                done = true
            }
        } catch (error: Throwable) {
            pipe.close()
            throw error
        } finally {
            upload?.delete()
            upload = null
        }
    }

    val responseCode: Int get() = connect().let { status }
    val responseMessage: String? get() = connect().let { message }
    override val inputStream: InputStream
        get() {
            connect()
            if (status >= 400) throw if (status == 404) java.io.FileNotFoundException(url.toString()) else IOException("Server returned HTTP response code: $status for URL: $url")
            return bodyStream()
        }
    val errorStream: InputStream? get() = if (done && status >= 400) bodyStream() else null
    override val outputStream: OutputStream
        get() = uploadStream ?: File(System.getProperty("java.io.tmpdir")!!, "http-up-" + NSUUID().UUIDString).let { file ->
            upload = file
            java.io.FileOutputStream(file).also { uploadStream = it }
        }

    private fun bodyStream(): InputStream {
        val pipe = synchronized(transfer) { body } ?: return java.io.ByteArrayInputStream(ByteArray(0))
        return object : InputStream() {
            override fun read(): Int {
                val one = ByteArray(1)
                return if (read(one, 0, 1) <= 0) -1 else one[0].toInt() and 0xff
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int = pipe.read(b, off, len)
            override fun available(): Int = pipe.available()
            override fun close() = pipe.close()
        }
    }

    override fun getHeaderField(name: String): String? = connect().let { headers.entries.firstOrNull { it.key.equals(name, true) }?.value }
    override val headerFields: Map<String?, List<String>> get() = connect().let { headers.mapKeys { it.key as String? }.mapValues { listOf(it.value) } }
    fun disconnect() {
        val pipe = synchronized(transfer) {
            disconnected = true
            body
        }
        pipe?.close()
    }

    fun usingProxy(): Boolean = false

    companion object {
        const val HTTP_OK = 200
        const val HTTP_CREATED = 201
        const val HTTP_NO_CONTENT = 204
        const val HTTP_PARTIAL = 206
        const val HTTP_MOVED_PERM = 301
        const val HTTP_MOVED_TEMP = 302
        const val HTTP_SEE_OTHER = 303
        const val HTTP_NOT_MODIFIED = 304
        const val HTTP_BAD_REQUEST = 400
        const val HTTP_UNAUTHORIZED = 401
        const val HTTP_FORBIDDEN = 403
        const val HTTP_NOT_FOUND = 404
        const val HTTP_INTERNAL_ERROR = 500
        const val HTTP_UNAVAILABLE = 503
    }
}

object URLEncoder {
    fun encode(s: String, charset: String): String = buildString {
        val cs = java.nio.charset.Charset.forName(charset)
        for (b in cs.encode(s)) {
            val c = b.toInt() and 0xff
            val ch = c.toChar()
            when {
                c < 0x80 && (ch.isLetterOrDigit() || ch in ".-*_") -> append(ch)
                ch == ' ' -> append('+')
                else -> append("%" + c.toString(16).uppercase().padStart(2, '0'))
            }
        }
    }
    fun encode(s: String, charset: java.nio.charset.Charset): String = encode(s, charset.name())
}

object URLDecoder {
    fun decode(s: String, charset: String): String {
        val cs = java.nio.charset.Charset.forName(charset)
        val out = java.io.ByteArrayOutputStream(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '+' -> { out.write(' '.code); i++ }
                c == '%' -> {
                    val hi = if (i + 2 < s.length) s[i + 1].digitToIntOrNull(16) else null
                    val lo = if (i + 2 < s.length) s[i + 2].digitToIntOrNull(16) else null
                    if (hi != null && lo != null) { out.write((hi shl 4) or lo); i += 3 }
                    else { out.write(cs.encode(c.toString())); i++ }
                }
                else -> {
                    val start = i
                    while (i < s.length && s[i] != '+' && s[i] != '%') i++
                    out.write(cs.encode(s.substring(start, i)))
                }
            }
        }
        val bytes = out.toByteArray()
        return cs.decode(bytes, 0, bytes.size)
    }
    fun decode(s: String, charset: java.nio.charset.Charset): String = decode(s, charset.name())
}

open class InetAddress internal constructor(val address: ByteArray, private val name: String?) {
    val hostAddress: String? get() = if (address.size == 4) address.joinToString(".") { (it.toInt() and 0xff).toString() } else
        (0 until 8).joinToString(":") { ((address[2 * it].toInt() and 0xff shl 8) or (address[2 * it + 1].toInt() and 0xff)).toString(16) }
    val hostName: String get() = name ?: hostAddress.orEmpty()
    val isLoopbackAddress: Boolean get() = if (address.size == 4) address[0].toInt() == 127 else address.dropLast(1).all { it.toInt() == 0 } && address.last().toInt() == 1
    val isLinkLocalAddress: Boolean get() = if (address.size == 4) (address[0].toInt() and 0xff) == 169 && (address[1].toInt() and 0xff) == 254 else (address[0].toInt() and 0xff) == 0xfe && (address[1].toInt() and 0xc0) == 0x80
    val isSiteLocalAddress: Boolean get() = if (address.size == 4) {
        val a = address[0].toInt() and 0xff
        val b = address[1].toInt() and 0xff
        a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
    } else (address[0].toInt() and 0xff) == 0xfe && (address[1].toInt() and 0xc0) == 0xc0
    val isAnyLocalAddress: Boolean get() = address.all { it.toInt() == 0 }
    val isMulticastAddress: Boolean get() = if (address.size == 4) (address[0].toInt() and 0xf0) == 0xe0 else (address[0].toInt() and 0xff) == 0xff
    override fun toString(): String = (name ?: "") + "/" + hostAddress
    override fun equals(other: Any?): Boolean = other is InetAddress && other.address.contentEquals(address)
    override fun hashCode(): Int = address.contentHashCode()

    companion object {
        fun getByName(host: String): InetAddress = literal(host) ?: resolveAll(host).first()

        fun literal(host: String): InetAddress? {
            val v4 = host.split('.').takeIf { it.size == 4 }?.mapNotNull { it.toIntOrNull()?.takeIf { n -> n in 0..255 } }
            if (v4 != null && v4.size == 4) return Inet4Address(ByteArray(4) { v4[it].toByte() }, null)
            if (':' !in host) return null
            val halves = host.removePrefix("[").removeSuffix("]").substringBefore('%').split("::")
            if (halves.size > 2) return null
            fun words(part: String?): List<Int>? {
                val raw = part?.split(':')?.filter { it.isNotEmpty() } ?: return emptyList()
                val last = raw.lastOrNull()
                val tail = if (last != null && '.' in last) (literal(last) as? Inet4Address ?: return null).address.let { v ->
                    listOf((v[0].toInt() and 0xff shl 8) or (v[1].toInt() and 0xff), (v[2].toInt() and 0xff shl 8) or (v[3].toInt() and 0xff))
                } else null
                val hex = (if (tail != null) raw.dropLast(1) else raw).map { w -> w.takeIf { it.length <= 4 }?.toIntOrNull(16) ?: return null }
                return hex + tail.orEmpty()
            }
            val head = words(halves[0]) ?: return null
            val tail = words(halves.getOrNull(1)) ?: return null
            val missing = 8 - head.size - tail.size
            if (missing < 0 || (halves.size == 1 && missing != 0)) return null
            val all = head + List(missing) { 0 } + tail
            return Inet6Address(ByteArray(16) { i -> (all[i / 2] shr (if (i % 2 == 0) 8 else 0)).toByte() }, null)
        }

        fun getAllByName(host: String): Array<InetAddress> = resolveAll(host)

        fun getByAddress(bytes: ByteArray): InetAddress = if (bytes.size == 4) Inet4Address(bytes, null) else Inet6Address(bytes, null)
        fun getLoopbackAddress(): InetAddress = Inet4Address(byteArrayOf(127, 0, 0, 1), "localhost")
        fun getLocalHost(): InetAddress = getLoopbackAddress()
    }
}

class Inet4Address internal constructor(address: ByteArray, name: String?) : InetAddress(address, name)
class Inet6Address internal constructor(address: ByteArray, name: String?) : InetAddress(address, name)

open class SocketAddress
class InetSocketAddress(val address: InetAddress?, val port: Int) : SocketAddress() {
    constructor(port: Int) : this(null, port)
    constructor(host: String, port: Int) : this(InetAddress.getByName(host), port)
    val hostString: String get() = address?.hostAddress.orEmpty()
}

class NetworkInterface private constructor(val name: String, private val flags: Int, private val addresses: List<InetAddress>) {
    val displayName: String? get() = name
    val isUp: Boolean get() = flags and platform.posix.IFF_UP != 0
    val isLoopback: Boolean get() = flags and platform.posix.IFF_LOOPBACK != 0
    val isVirtual: Boolean get() = false
    val isPointToPoint: Boolean get() = flags and platform.posix.IFF_POINTOPOINT != 0
    val inetAddresses: java.util.Enumeration<InetAddress> get() = java.util.Enumeration(addresses)

    companion object {
        fun getNetworkInterfaces(): java.util.Enumeration<NetworkInterface> = kotlinx.cinterop.memScoped {
            val first = alloc<kotlinx.cinterop.CPointerVar<platform.darwin.ifaddrs>>()
            if (platform.darwin.getifaddrs(first.ptr) != 0) return java.util.Enumeration(emptyList())
            val found = LinkedHashMap<String, Pair<Int, MutableList<InetAddress>>>()
            try {
                var at = first.value
                while (at != null) {
                    val item = at.pointed
                    val name = item.ifa_name?.toKString()
                    if (name != null) {
                        val entry = found.getOrPut(name) { item.ifa_flags.toInt() to ArrayList() }
                        val addr = item.ifa_addr
                        when (addr?.pointed?.sa_family?.toInt()) {
                            platform.posix.AF_INET -> entry.second += Inet4Address(addr.reinterpret<platform.posix.sockaddr_in>().pointed.sin_addr.ptr.reinterpret<kotlinx.cinterop.ByteVar>().readBytes(4), null)
                            platform.posix.AF_INET6 -> entry.second += Inet6Address(addr.reinterpret<platform.posix.sockaddr_in6>().pointed.sin6_addr.ptr.reinterpret<kotlinx.cinterop.ByteVar>().readBytes(16), null)
                        }
                    }
                    at = item.ifa_next
                }
            } finally {
                platform.darwin.freeifaddrs(first.value)
            }
            java.util.Enumeration(found.map { (name, v) -> NetworkInterface(name, v.first, v.second) })
        }
    }
}

open class Socket internal constructor(private var wire: Wire?, from: InetSocketAddress?) : java.io.Closeable {
    constructor() : this(null, null)

    open var soTimeout: Int = 0
    var tcpNoDelay: Boolean = false
        set(value) { field = value; wire?.noDelay(value) }
    var remote: InetSocketAddress? = from
        private set
    var connectTimeout: Int = 0
        private set
    var onClose: (() -> Unit)? = null
    @kotlin.concurrent.Volatile private var shut = false
    open val isConnected: Boolean get() = remote != null
    open val isClosed: Boolean get() = shut
    val inetAddress: InetAddress get() = remote?.address ?: throw SocketException("not connected")

    open fun connect(address: SocketAddress, timeout: Int = 0) {
        val to = address as? InetSocketAddress ?: throw IllegalArgumentException("Unsupported address type")
        val host = to.address ?: throw UnknownHostException("no address")
        connectTimeout = timeout
        val start = System.nanoTime()
        while (true) {
            if (shut) throw SocketException("Socket is closed")
            val made = Wire(host).also { wire = it }
            if (shut) made.close()
            val problem = try { made.connect(to, timeout) } catch (e: java.io.IOException) { made.close(); throw e }
            if (problem == 0) break
            made.close()
            val early = timeout > 0 && System.nanoTime() - start < timeout * 1_000_000L && LocalNetwork.unsure(problem, host)
            if (!early && !LocalNetwork.unanswered(problem, host, start)) throw LocalNetwork.thrown(problem)
            Thread.sleep(200)
        }
        if (tcpNoDelay) wire?.noDelay(true)
        remote = to
    }

    private fun live(): Wire = wire?.takeIf { !shut && remote != null } ?: throw SocketException(if (shut) "Socket is closed" else "Socket is not connected")

    open val inputStream: InputStream get() = WireInput(live()) { soTimeout }
    open val outputStream: OutputStream get() = WireOutput(live())
    fun getInputStream(): InputStream = inputStream
    fun getOutputStream(): OutputStream = outputStream
    fun shutdownOutput() = live().endOutput()

    internal fun unplug() { wire?.close(); wire = null }

    override fun close() {
        shut = true
        wire?.close()
        onClose?.invoke()
    }
}

open class ServerSocket(port: Int = 0, backlog: Int = 50, bindAddr: InetAddress? = null) : java.io.Closeable {
    private val address = bindAddr ?: Inet4Address(ByteArray(4), null)
    private val wire = Wire(address)
    @kotlin.concurrent.Volatile private var shut = false

    init {
        try { wire.listen(address, port, backlog) } catch (e: java.io.IOException) { wire.close(); throw e }
    }

    val localPort: Int = wire.localPort()
    var soTimeout: Int = 0
    val isClosed: Boolean get() = shut
    fun accept(): Socket = wire.accept(soTimeout).let { (client, from) -> Socket(client, from) }
    override fun close() {
        shut = true
        wire.close()
    }
}
