@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package java.net

import kotlinx.cinterop.CPointer
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.MemScope
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.pointed
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.posix.AF_INET
import platform.posix.AF_INET6
import platform.posix.EAGAIN
import platform.posix.ECONNREFUSED
import platform.posix.EHOSTUNREACH
import platform.posix.EINPROGRESS
import platform.posix.EINTR
import platform.posix.ENETUNREACH
import platform.posix.F_GETFL
import platform.posix.F_SETFL
import platform.posix.IPPROTO_TCP
import platform.posix.O_NONBLOCK
import platform.posix.POLLIN
import platform.posix.POLLOUT
import platform.posix.SHUT_RDWR
import platform.posix.SHUT_WR
import platform.posix.SOCK_STREAM
import platform.posix.SOL_SOCKET
import platform.posix.SO_ERROR
import platform.posix.SO_NOSIGPIPE
import platform.posix.SO_REUSEADDR
import platform.posix.TCP_NODELAY
import platform.posix.accept
import platform.posix.bind
import platform.posix.connect
import platform.posix.errno
import platform.posix.fcntl
import platform.posix.getsockname
import platform.posix.getsockopt
import platform.posix.listen
import platform.posix.pipe
import platform.posix.poll
import platform.posix.pollfd
import platform.posix.recv
import platform.posix.send
import platform.posix.setsockopt
import platform.posix.shutdown
import platform.posix.sockaddr
import platform.posix.sockaddr_in
import platform.posix.sockaddr_in6
import platform.posix.sockaddr_storage
import platform.posix.socket
import platform.posix.socklen_tVar
import platform.posix.write as writeTo

private fun swapped(port: Int): UShort = (((port and 0xff) shl 8) or (port shr 8 and 0xff)).toUShort()

private fun MemScope.sockaddrOf(address: InetAddress, port: Int): Pair<CPointer<sockaddr>, Int> {
    val bytes = address.address
    if (bytes.size == 4) {
        val v4 = alloc<sockaddr_in>()
        v4.sin_len = sizeOf<sockaddr_in>().toUByte()
        v4.sin_family = AF_INET.toUByte()
        v4.sin_port = swapped(port)
        val raw = v4.sin_addr.ptr.reinterpret<kotlinx.cinterop.ByteVar>()
        for (i in 0 until 4) raw[i] = bytes[i]
        return v4.ptr.reinterpret<sockaddr>() to sizeOf<sockaddr_in>().toInt()
    }
    val v6 = alloc<sockaddr_in6>()
    v6.sin6_len = sizeOf<sockaddr_in6>().toUByte()
    v6.sin6_family = AF_INET6.toUByte()
    v6.sin6_port = swapped(port)
    val raw = v6.sin6_addr.ptr.reinterpret<kotlinx.cinterop.ByteVar>()
    for (i in 0 until 16) raw[i] = bytes[i]
    return v6.ptr.reinterpret<sockaddr>() to sizeOf<sockaddr_in6>().toInt()
}

private fun addressIn(storage: sockaddr_storage): InetSocketAddress = when (storage.ss_family.toInt()) {
    AF_INET6 -> storage.ptr.reinterpret<sockaddr_in6>().pointed.let { InetSocketAddress(Inet6Address(it.sin6_addr.ptr.reinterpret<kotlinx.cinterop.ByteVar>().readBytes(16), null), swapped(it.sin6_port.toInt()).toInt()) }
    else -> storage.ptr.reinterpret<sockaddr_in>().pointed.let { InetSocketAddress(Inet4Address(it.sin_addr.ptr.reinterpret<kotlinx.cinterop.ByteVar>().readBytes(4), null), swapped(it.sin_port.toInt()).toInt()) }
}

internal class Wire(private val fd: Int) {
    private val lock = Any()
    private var bellIn = -1
    private var bellOut = -1
    private var users = 0
    private var shut = false

    init {
        if (fd < 0) throw SocketException("cannot open a socket ($errno)")
        memScoped {
            val ends = allocArray<IntVar>(2)
            if (pipe(ends) != 0) { platform.posix.close(fd); throw SocketException("cannot open a socket ($errno)") }
            bellIn = ends[0]
            bellOut = ends[1]
        }
        fcntl(fd, F_SETFL, fcntl(fd, F_GETFL) or O_NONBLOCK)
        option(SOL_SOCKET, SO_NOSIGPIPE, 1)
    }

    constructor(address: InetAddress) : this(socket(if (address.address.size == 4) AF_INET else AF_INET6, SOCK_STREAM, 0))

    private inline fun <T> using(block: () -> T): T {
        synchronized(lock) {
            if (shut) throw SocketException("Socket closed")
            users++
        }
        try { return block() } finally {
            synchronized(lock) { if (--users == 0 && shut) release() }
        }
    }

    private fun release() {
        platform.posix.close(fd)
        platform.posix.close(bellIn)
        platform.posix.close(bellOut)
    }

    fun close() = synchronized(lock) {
        if (shut) return@synchronized
        shut = true
        if (users == 0) { release(); return@synchronized }
        shutdown(fd, SHUT_RDWR)
        byteArrayOf(1).usePinned { writeTo(bellOut, it.addressOf(0), 1.convert()) }
    }

    fun option(level: Int, name: Int, value: Int) = memScoped {
        val holder = alloc<IntVar>()
        holder.value = value
        setsockopt(fd, level, name, holder.ptr, sizeOf<IntVar>().convert())
        Unit
    }

    private fun ready(events: Int, timeoutMs: Int): Boolean = memScoped {
        val both = allocArray<pollfd>(2)
        both[0].fd = fd
        both[0].events = events.toShort()
        both[1].fd = bellIn
        both[1].events = POLLIN.toShort()
        val end = System.nanoTime() + timeoutMs * 1_000_000L
        while (true) {
            val left = if (timeoutMs <= 0) -1 else ((end - System.nanoTime() + 999_999L) / 1_000_000L).coerceAtLeast(0L).toInt()
            val n = poll(both, 2.convert(), left)
            if (both[1].revents.toInt() != 0 && n > 0) throw SocketException("Socket closed")
            if (n > 0) return true
            if (n == 0) return false
            if (errno != EINTR) throw SocketException("poll failed ($errno)")
        }
        @Suppress("UNREACHABLE_CODE") false
    }

    fun connect(to: InetSocketAddress, timeoutMs: Int): Int = using {
        memScoped {
            val (address, size) = sockaddrOf(to.address ?: throw UnknownHostException("no address"), to.port)
            if (connect(fd, address, size.convert()) == 0) return@using 0
            if (errno != EINPROGRESS && errno != EINTR) return@using errno
            if (!ready(POLLOUT, timeoutMs)) throw SocketTimeoutException("connect timed out")
            val problem = alloc<IntVar>()
            val length = alloc<socklen_tVar>()
            length.value = sizeOf<IntVar>().convert()
            if (getsockopt(fd, SOL_SOCKET, SO_ERROR, problem.ptr, length.ptr) != 0) errno else problem.value
        }
    }

    fun listen(on: InetAddress, port: Int, backlog: Int) = using {
        option(SOL_SOCKET, SO_REUSEADDR, 1)
        memScoped {
            val (address, size) = sockaddrOf(on, port)
            if (bind(fd, address, size.convert()) != 0 || listen(fd, backlog) != 0) throw BindException("cannot listen on port $port ($errno)")
        }
    }

    fun localPort(): Int = using {
        memScoped {
            val storage = alloc<sockaddr_storage>()
            val length = alloc<socklen_tVar>()
            length.value = sizeOf<sockaddr_storage>().convert()
            if (getsockname(fd, storage.ptr.reinterpret(), length.ptr) != 0) -1 else addressIn(storage).port
        }
    }

    fun accept(timeoutMs: Int): Pair<Wire, InetSocketAddress> = using {
        while (true) {
            if (!ready(POLLIN, timeoutMs)) throw SocketTimeoutException("Accept timed out")
            memScoped {
                val storage = alloc<sockaddr_storage>()
                val length = alloc<socklen_tVar>()
                length.value = sizeOf<sockaddr_storage>().convert()
                val client = accept(fd, storage.ptr.reinterpret(), length.ptr)
                if (client >= 0) return@using Wire(client) to addressIn(storage)
                if (errno != EAGAIN && errno != EINTR && errno != platform.posix.ECONNABORTED) throw SocketException("accept failed ($errno)")
            }
        }
        @Suppress("UNREACHABLE_CODE") throw SocketException("Socket closed")
    }

    fun read(into: ByteArray, offset: Int, length: Int, timeoutMs: Int): Int {
        if (offset < 0 || length < 0 || length > into.size - offset) throw IndexOutOfBoundsException()
        if (length == 0) return 0
        return using {
            into.usePinned { pin ->
                while (true) {
                    val n = recv(fd, pin.addressOf(offset), length.convert(), 0).toInt()
                    if (n > 0) return@using n
                    if (n == 0) return@using -1
                    if (errno == EAGAIN) { if (!ready(POLLIN, timeoutMs)) throw SocketTimeoutException("Read timed out") }
                    else if (errno != EINTR) throw SocketException("read failed ($errno)")
                }
            }
            @Suppress("UNREACHABLE_CODE") -1
        }
    }

    fun write(from: ByteArray, offset: Int, length: Int) {
        if (offset < 0 || length < 0 || length > from.size - offset) throw IndexOutOfBoundsException()
        if (length == 0) return
        using {
            from.usePinned { pin ->
                var at = 0
                while (at < length) {
                    val n = send(fd, pin.addressOf(offset + at), (length - at).convert(), 0).toInt()
                    if (n >= 0) at += n
                    else if (errno == EAGAIN) ready(POLLOUT, 0)
                    else if (errno != EINTR) throw SocketException("write failed ($errno)")
                }
            }
        }
    }

    fun endOutput() = using { shutdown(fd, SHUT_WR); Unit }

    fun noDelay(on: Boolean) = using { option(IPPROTO_TCP, TCP_NODELAY, if (on) 1 else 0) }
}

internal class WireInput(private val wire: Wire, private val timeout: () -> Int) : java.io.InputStream() {
    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int = wire.read(b, off, len, timeout())
}

internal class WireOutput(private val wire: Wire) : java.io.OutputStream() {
    override fun write(b: Int) = wire.write(byteArrayOf(b.toByte()), 0, 1)
    override fun write(b: ByteArray, off: Int, len: Int) = wire.write(b, off, len)
}

object LocalNetwork {
    private const val AskedMs = 60_000L
    @kotlin.concurrent.Volatile var asking = false

    internal fun unsure(problem: Int, address: InetAddress): Boolean =
        (problem == EHOSTUNREACH || problem == ENETUNREACH || problem == platform.posix.EPERM) && (address.isSiteLocalAddress || address.isLinkLocalAddress)

    internal fun unanswered(problem: Int, address: InetAddress, since: Long): Boolean =
        unsure(problem, address) && asking && System.nanoTime() - since < AskedMs * 1_000_000L

    internal fun thrown(problem: Int): SocketException = when (problem) {
        ECONNREFUSED -> ConnectException("Connection refused")
        EHOSTUNREACH, ENETUNREACH -> NoRouteToHostException("No route to host")
        else -> ConnectException("connect failed ($problem)")
    }
}
