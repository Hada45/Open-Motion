package javax.net.ssl

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.Socket
import java.net.SocketException
import java.net.TlsConnection
import java.net.TlsInput
import java.net.TlsOutput
import java.net.URL

open class SSLException(message: String? = null, cause: Throwable? = null) : IOException(message, cause)
open class SSLHandshakeException(message: String? = null) : SSLException(message)
open class SSLPeerUnverifiedException(message: String? = null) : SSLException(message)
open class SSLKeyException(message: String? = null) : SSLException(message)
open class SSLProtocolException(message: String? = null) : SSLException(message)

fun interface HostnameVerifier {
    fun verify(hostname: String, session: SSLSession): Boolean
}

open class HttpsURLConnection(url: URL) : HttpURLConnection(url) {
    companion object {
        fun getDefaultHostnameVerifier(): HostnameVerifier = HostnameVerifier { host, session -> session.peerHost.equals(host, ignoreCase = true) }
    }
}

open class SNIServerName
class SNIHostName(val asciiName: String) : SNIServerName()

class SSLParameters {
    var endpointIdentificationAlgorithm: String? = null
    var serverNames: List<SNIServerName> = emptyList()
}

class SSLSession internal constructor(val peerHost: String, val peerPort: Int)

open class SSLSocketFactory {
    fun createSocket(socket: Socket, host: String, port: Int, autoClose: Boolean): Socket = SSLSocket(socket, host, port)

    companion object {
        fun getDefault(): SSLSocketFactory = SSLSocketFactory()
    }
}

open class SSLSocket internal constructor(private val raw: Socket, private val host: String, private val port: Int) : Socket() {
    var sslParameters = SSLParameters()
    @kotlin.concurrent.Volatile private var tls: TlsConnection? = null
    private var verified: String? = null

    init {
        raw.onClose = { close() }
        soTimeout = raw.soTimeout
    }

    val session: SSLSession get() = SSLSession(verified ?: "", port)
    override val isConnected: Boolean get() = tls != null

    fun startHandshake() {
        if (tls != null) return
        if (isClosed || raw.isClosed) throw SocketException("Socket is closed")
        val address = raw.remote?.address ?: throw SocketException("not connected")
        raw.unplug()
        val name = (sslParameters.serverNames.firstOrNull() as? SNIHostName)?.asciiName ?: host
        tls = try {
            TlsConnection(address, port, name, raw.connectTimeout)
        } catch (e: java.net.ConnectException) {
            throw SSLHandshakeException("${e.message}")
        }
        verified = name
        if (isClosed) tls?.close()
    }

    private fun live(): TlsConnection {
        startHandshake()
        return tls ?: throw SocketException("Socket is closed")
    }

    override val inputStream: InputStream get() = TlsInput(::live) { soTimeout }
    override val outputStream: OutputStream get() = TlsOutput(::live)

    override fun close() {
        super.close()
        tls?.close()
        if (!raw.isClosed) raw.close()
    }
}
