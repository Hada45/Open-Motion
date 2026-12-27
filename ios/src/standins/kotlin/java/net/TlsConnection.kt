@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package java.net

import app.absentmotion.ios.copied
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.Network.nw_connection_cancel
import platform.Network.nw_content_context_create
import platform.Network.nw_connection_create
import platform.Network.nw_connection_receive
import platform.Network.nw_connection_send
import platform.Network.nw_connection_set_queue
import platform.Network.nw_connection_set_state_changed_handler
import platform.Network.nw_connection_start
import platform.Network.nw_connection_state_cancelled
import platform.Network.nw_connection_state_failed
import platform.Network.nw_connection_state_ready
import platform.Network.nw_connection_state_waiting
import platform.Network.nw_endpoint_create_host
import platform.Network.nw_error_get_error_code
import platform.Network.nw_error_t
import platform.Network.nw_parameters_create_secure_tcp
import platform.Network.nw_tls_copy_sec_protocol_options
import platform.Security.sec_protocol_options_set_tls_server_name
import platform.darwin.DISPATCH_TIME_FOREVER
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.dispatch_data_create
import platform.darwin.dispatch_data_create_map
import platform.darwin.dispatch_queue_create
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_t
import platform.darwin.dispatch_semaphore_wait
import platform.darwin.dispatch_time
import platform.posix.size_tVar

class TlsConnection(address: InetAddress, port: Int, val serverName: String, timeoutMs: Int) {
    private val queue = dispatch_queue_create("app.absentmotion.tls", null)
    private val connection = nw_connection_create(
        nw_endpoint_create_host(address.hostAddress!!, port.toString()),
        nw_parameters_create_secure_tcp({ tls -> sec_protocol_options_set_tls_server_name(nw_tls_copy_sec_protocol_options(tls!!), serverName) }, { _ -> }),
    )
    private val sendContext = nw_content_context_create("send")
    @kotlin.concurrent.Volatile private var failure: String? = null
    @kotlin.concurrent.Volatile private var cancelled = false
    private var ended = false

    init {
        val ready = dispatch_semaphore_create(0)
        nw_connection_set_state_changed_handler(connection) { state, error ->
            when (state) {
                nw_connection_state_ready -> dispatch_semaphore_signal(ready)
                nw_connection_state_waiting, nw_connection_state_failed -> {
                    failure = "connection failed (${errorCode(error)})"
                    dispatch_semaphore_signal(ready)
                }
                nw_connection_state_cancelled -> {
                    cancelled = true
                    dispatch_semaphore_signal(ready)
                }
                else -> Unit
            }
        }
        nw_connection_set_queue(connection, queue)
        nw_connection_start(connection)
        val waited = await(ready, timeoutMs)
        val problem = failure
        when {
            !waited -> { close(); throw SocketTimeoutException("connect timed out") }
            cancelled -> throw SocketException("Socket closed")
            problem != null -> { close(); throw ConnectException(problem) }
        }
    }

    private fun errorCode(error: nw_error_t?): Int = if (error == null) 0 else nw_error_get_error_code(error)

    private fun await(semaphore: dispatch_semaphore_t, timeoutMs: Int): Boolean =
        dispatch_semaphore_wait(semaphore, if (timeoutMs <= 0) DISPATCH_TIME_FOREVER else dispatch_time(DISPATCH_TIME_NOW, timeoutMs * 1_000_000L)) == 0L

    fun read(into: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
        if (length == 0) return 0
        if (ended) return -1
        if (cancelled) throw SocketException("Socket closed")
        val done = dispatch_semaphore_create(0)
        var got: ByteArray? = null
        var problem: String? = null
        var complete = false
        nw_connection_receive(connection, 1u, length.toUInt()) { content, _, isComplete, error ->
            if (content != null) memScoped {
                val buffer = alloc<COpaquePointerVar>()
                val size = alloc<size_tVar>()
                val map = dispatch_data_create_map(content, buffer.ptr, size.ptr)
                got = buffer.value?.copied(size.value.toInt())
                map.hashCode()
            }
            if (error != null) problem = "read failed (${errorCode(error)})"
            complete = isComplete
            dispatch_semaphore_signal(done)
        }
        if (!await(done, timeoutMs)) {
            close()
            throw SocketTimeoutException("Read timed out")
        }
        val bytes = got
        if (bytes != null && bytes.isNotEmpty()) {
            bytes.copyInto(into, offset)
            if (complete) ended = true
            return bytes.size
        }
        if (cancelled) throw SocketException("Socket closed")
        problem?.let { throw SocketException(it) }
        ended = true
        return -1
    }

    fun write(bytes: ByteArray, offset: Int, length: Int) {
        if (offset < 0 || length < 0 || length > bytes.size - offset) throw IndexOutOfBoundsException()
        if (length == 0) return
        if (cancelled) throw SocketException("Socket closed")
        val data = bytes.usePinned { dispatch_data_create(it.addressOf(offset), length.toULong(), queue, null) }
        val done = dispatch_semaphore_create(0)
        var problem: String? = null
        nw_connection_send(connection, data, sendContext, false) { error ->
            if (error != null) problem = "write failed (${errorCode(error)})"
            dispatch_semaphore_signal(done)
        }
        dispatch_semaphore_wait(done, DISPATCH_TIME_FOREVER)
        if (cancelled) throw SocketException("Socket closed")
        problem?.let { throw SocketException(it) }
    }

    fun close() {
        cancelled = true
        nw_connection_cancel(connection)
    }
}

class TlsInput(private val socket: () -> TlsConnection, private val timeout: () -> Int) : InputStream() {
    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int = socket().read(b, off, len, timeout())
}

class TlsOutput(private val socket: () -> TlsConnection) : OutputStream() {
    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
    override fun write(b: ByteArray, off: Int, len: Int) = socket().write(b, off, len)
}

fun resolveAll(host: String): Array<InetAddress> {
    InetAddress.literal(host)?.let { return arrayOf(it) }
    val found = ArrayList<InetAddress>()
    memScoped {
        val hints = alloc<platform.posix.addrinfo>()
        hints.ai_family = platform.posix.AF_UNSPEC
        hints.ai_socktype = platform.posix.SOCK_STREAM
        val result = alloc<kotlinx.cinterop.CPointerVar<platform.posix.addrinfo>>()
        if (platform.posix.getaddrinfo(host, null, hints.ptr, result.ptr) != 0) throw UnknownHostException(host)
        var at = result.value
        while (at != null) {
            val info = at.pointed
            val family = info.ai_family
            val sockaddr = info.ai_addr
            if (sockaddr != null && family == platform.posix.AF_INET) {
                val v4 = sockaddr.reinterpret<platform.posix.sockaddr_in>().pointed
                found += Inet4Address(v4.sin_addr.ptr.reinterpret<kotlinx.cinterop.ByteVar>().readBytes(4), host)
            } else if (sockaddr != null && family == platform.posix.AF_INET6) {
                val v6 = sockaddr.reinterpret<platform.posix.sockaddr_in6>().pointed
                found += Inet6Address(v6.sin6_addr.ptr.reinterpret<kotlinx.cinterop.ByteVar>().readBytes(16), host)
            }
            at = info.ai_next
        }
        platform.posix.freeaddrinfo(result.value)
    }
    if (found.isEmpty()) throw UnknownHostException(host)
    return found.distinct().toTypedArray()
}
