package app.absentmotion.library

import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.duplicateLayerIds
import app.absentmotion.model.mapMediaUris
import app.absentmotion.model.mediaUris
import app.absentmotion.model.withUniqueLayerIds
import app.absentmotion.model.withoutAnyValueLinks
import app.absentmotion.model.withoutStrayBlends
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

internal const val LiveLinkVersion = 1
internal const val LiveLinkDefaultPort = 47821
internal const val LiveLinkPairCodeLifeMs = 5 * 60_000L
internal const val LiveLinkPairCodeRefreshMs = 270_000L
internal const val LiveLinkHeartbeatMs = 3_000L
internal const val LiveLinkReadTimeoutMs = 12_000
internal const val LiveLinkReconnectGraceMs = 25_000L
internal const val LiveLinkSmallSceneBytes = 64 * 1024
internal const val LiveLinkChunkBytes = 64 * 1024
internal const val LiveLinkMaxChunkFrame = 512 * 1024
internal const val LiveLinkMaxSceneBytes = 32 shl 20
internal const val LiveLinkMaxMediaBytes = 2L shl 30
internal const val LiveLinkMaxMediaCount = 2_000
internal const val LiveLinkMaxTotalMediaBytes = 8L shl 30
internal const val LiveLinkMaxLayers = 20_000
internal const val LiveLinkMaxFailedPerIp = 5
internal const val LiveLinkMaxFailedGlobal = 10
internal const val LiveLinkRateWindowMs = 60_000L
internal const val LiveLinkMaxTrackedIps = 64
internal const val LiveLinkMaxPairedDevices = 64
internal const val LiveLinkDebounceMs = 100L
internal const val LiveLinkDefaultDurationMs = 86_400_000L
internal const val LiveLinkMediaScheme = "livelink://"

private const val LiveScheme = "absentmotion-live:"
private val LiveMagic = "AML$LiveLinkVersion".toByteArray(Charsets.UTF_8)
private const val HandshakeModePair = 1
private const val HandshakeModeReconnect = 2
private const val HandshakeStatusOk = 0
private const val HandshakeStatusRefused = 1
private const val HandshakeStatusVersion = 2
private const val HandshakeStatusExpired = 3
private const val HandshakeStatusTooMany = 4
private const val LiveHandshakeMs = 10_000
private const val TypedRounds = 200_000
private const val MediaSpareRoom = 16L shl 20
private const val Base32Alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
private val SafePeerId = Regex("[A-Za-z0-9._-]{1,64}")
private val HexHash = Regex("[0-9a-f]{64}")
private val AttrName = Regex("[A-Za-z_][A-Za-z0-9_.:-]{0,63}")
private val SafeFileChars = Regex("[^A-Za-z0-9._() -]")
private val liveRandom = SecureRandom()

internal enum class LiveDuration(val ms: Long) {
    OneHour(3_600_000L),
    OneDay(86_400_000L),
    SevenDays(7L * 86_400_000L),
    Forever(0L);

    companion object {
        fun normalize(ms: Long): Long = entries.firstOrNull { it.ms == ms }?.ms ?: OneDay.ms
    }
}

internal enum class LiveHolder { Computer, Phone }

internal enum class LiveProblem {
    Unreachable, Refused, Expired, TooManyTries, Version, Cancelled, Lost, Damaged, NoSpace, Failed,
}

internal class LiveFailure(val problem: LiveProblem, val detail: String? = null) :
    IOException(problem.name + (detail?.let { ": $it" } ?: ""))

internal sealed interface LiveEndReason {
    data object PeerLeft : LiveEndReason
    data object LocalLeft : LiveEndReason
    data object Removed : LiveEndReason
    class Lost(val canReconnect: Boolean) : LiveEndReason
    class Failed(val problem: LiveProblem, val detail: String? = null) : LiveEndReason
}

internal data class LiveMediaItem(val hash: String, val name: String, val size: Long, val mime: String) {
    fun json(): JSONObject = JSONObject()
        .put("hash", hash)
        .put("name", name)
        .put("size", size)
        .put("mime", mime)

    companion object {
        fun read(json: JSONObject): LiveMediaItem {
            val hash = json.optString("hash").lowercase()
            if (!HexHash.matches(hash)) throw LiveFailure(LiveProblem.Damaged)
            val size = try { json.getLong("size") } catch (_: Exception) { throw LiveFailure(LiveProblem.Damaged) }
            if (size !in 0..LiveLinkMaxMediaBytes) throw LiveFailure(LiveProblem.Damaged)
            val name = safeLiveFileName(json.optString("name"))
            val mime = json.optString("mime").take(120)
            return LiveMediaItem(hash, name, size, mime)
        }
    }
}

internal data class PairedDevice(
    val id: String,
    val name: String,
    val key: ByteArray,
    val expiresAt: Long,
    val hosts: List<String>,
    val port: Int,
    val computer: Boolean,
    val lastSeen: Long = 0L,
) {
    fun isExpired(now: Long): Boolean = expiresAt > 0L && now >= expiresAt

    fun json(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("key", Base64.getUrlEncoder().withoutPadding().encodeToString(key))
        .put("expiresAt", expiresAt)
        .put("hosts", JSONArray(hosts))
        .put("port", port)
        .put("computer", computer)
        .put("lastSeen", lastSeen)

    override fun equals(other: Any?): Boolean =
        this === other || other is PairedDevice &&
            id == other.id && name == other.name && key.contentEquals(other.key) &&
            expiresAt == other.expiresAt && hosts == other.hosts && port == other.port &&
            computer == other.computer && lastSeen == other.lastSeen

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + name.hashCode()
        result = 31 * result + key.contentHashCode()
        result = 31 * result + expiresAt.hashCode()
        result = 31 * result + hosts.hashCode()
        result = 31 * result + port
        result = 31 * result + computer.hashCode()
        result = 31 * result + lastSeen.hashCode()
        return result
    }

    companion object {
        fun read(json: JSONObject): PairedDevice? = runCatching {
            val id = json.getString("id")
            if (!SafePeerId.matches(id)) return null
            val key = Base64.getUrlDecoder().decode(json.getString("key"))
            if (key.size != 32) return null
            val hostsArray = json.optJSONArray("hosts")
            val hosts = if (hostsArray == null) emptyList() else {
                (0 until minOf(hostsArray.length(), 8))
                    .mapNotNull { i -> hostsArray.optString(i).takeIf { privateHost(it) != null } }
                    .distinct()
            }
            val port = json.optInt("port", LiveLinkDefaultPort)
            if (port !in 1..65535) return null
            PairedDevice(
                id = id,
                name = json.optString("name").trim().take(64).ifBlank { id },
                key = key,
                expiresAt = json.optLong("expiresAt", 0L).coerceAtLeast(0L),
                hosts = hosts,
                port = port,
                computer = json.optBoolean("computer", false),
                lastSeen = json.optLong("lastSeen", 0L).coerceAtLeast(0L),
            )
        }.getOrNull()
    }
}

internal class PairedDevices(private val file: File, private val onChange: () -> Unit = {}) {
    @Synchronized
    private fun loadMap(): LinkedHashMap<String, PairedDevice> {
        val out = LinkedHashMap<String, PairedDevice>()
        val text = runCatching { if (file.isFile && file.length() <= 512 * 1024) file.readText() else null }.getOrNull() ?: return out
        val array = runCatching { JSONArray(text) }.getOrNull() ?: return out
        for (i in 0 until minOf(array.length(), LiveLinkMaxPairedDevices)) {
            val obj = array.optJSONObject(i) ?: continue
            val device = PairedDevice.read(obj) ?: continue
            out[device.id] = device
        }
        return out
    }

    @Synchronized
    private fun saveMap(map: Map<String, PairedDevice>) {
        val array = JSONArray()
        map.values.forEach { array.put(it.json()) }
        runCatching { writeAtomically(file, array.toString()) }
        onChange()
    }

    @Synchronized
    fun list(): List<PairedDevice> = loadMap().values.sortedByDescending { it.lastSeen }

    @Synchronized
    fun get(id: String): PairedDevice? = if (!SafePeerId.matches(id)) null else loadMap()[id]

    @Synchronized
    fun put(device: PairedDevice) {
        val map = loadMap()
        map.remove(device.id)
        map[device.id] = device
        while (map.size > LiveLinkMaxPairedDevices) {
            val oldest = map.values.minByOrNull { it.lastSeen }?.id ?: break
            map.remove(oldest)
        }
        saveMap(map)
    }

    @Synchronized
    fun remove(id: String): Boolean {
        val map = loadMap()
        if (map.remove(id) == null) return false
        saveMap(map)
        return true
    }

    @Synchronized
    fun touch(id: String, now: Long, hosts: List<String>? = null, port: Int? = null): PairedDevice? {
        val map = loadMap()
        val existing = map[id] ?: return null
        val updated = existing.copy(
            lastSeen = now,
            hosts = hosts?.filter { privateHost(it) != null }?.distinct()?.take(8)?.ifEmpty { null } ?: existing.hosts,
            port = port?.takeIf { it in 1..65535 } ?: existing.port,
        )
        map[id] = updated
        saveMap(map)
        return updated
    }

    @Synchronized
    fun pruneExpired(now: Long): Int {
        val map = loadMap()
        val before = map.size
        map.entries.removeAll { it.value.isExpired(now) }
        val removed = before - map.size
        if (removed > 0) saveMap(map)
        return removed
    }
}

internal class LiveTypedCode(val host: String, val port: Int, private val secret: ByteArray) {
    val key: ByteArray by lazy { typedPairKey(secret) }
}

internal class LivePairCode(
    val hosts: List<String>,
    val port: Int,
    val name: String,
    val serverId: String,
    val key: ByteArray,
    val typedSecret: ByteArray,
    val expires: Long,
    val wifi: String? = null,
    val version: Int = LiveLinkVersion,
) {
    fun qrText(): String = buildString {
        append(LiveScheme).append(version)
        append("?h=").append(hosts.joinToString(","))
        append("&p=").append(port)
        append("&n=").append(URLEncoder.encode(name, "UTF-8"))
        append("&i=").append(URLEncoder.encode(serverId, "UTF-8"))
        append("&k=").append(Base64.getUrlEncoder().withoutPadding().encodeToString(key))
        append("&x=").append(expires / 1000)
        if (wifi != null) append("&w=").append(URLEncoder.encode(wifi, "UTF-8"))
    }

    fun typedText(): String {
        if (typedSecret.size != 6) return ""
        val ipv4 = hosts.firstNotNullOfOrNull(::ipv4Bytes) ?: return ""
        val raw = ByteArray(12)
        ipv4.copyInto(raw, 0)
        raw[4] = ((port ushr 8) and 0xFF).toByte()
        raw[5] = (port and 0xFF).toByte()
        typedSecret.copyInto(raw, 6)
        val encoded = encodeBase32(raw)
        return encoded.chunked(5).joinToString("-")
    }

    companion object {
        fun parseQr(text: String): LivePairCode? {
            if (!text.startsWith(LiveScheme)) return null
            return runCatching {
                val version = text.substring(LiveScheme.length).substringBefore('?').toInt()
                val q = text.substringAfter('?', "").split('&').associate {
                    it.substringBefore('=') to URLDecoder.decode(it.substringAfter('=', ""), "UTF-8")
                }
                val hosts = q.getValue("h").split(',').filter { privateHost(it) != null }.distinct().take(8)
                if (hosts.isEmpty()) return null
                val port = q.getValue("p").toInt().also { require(it in 1..65535) }
                val serverId = q.getValue("i").also { require(SafePeerId.matches(it)) }
                val key = Base64.getUrlDecoder().decode(q.getValue("k")).also { require(it.size == 32) }
                val expires = q.getValue("x").toLong() * 1000L
                LivePairCode(hosts, port, q["n"].orEmpty().trim().take(64), serverId, key, ByteArray(0), expires, q["w"]?.take(64), version)
            }.getOrNull()
        }

        fun parseTyped(text: String): LiveTypedCode? {
            val clean = text.uppercase().filterNot { it == ' ' || it == '-' || it == '_' }
            if (clean.length != 20) return null
            val raw = decodeBase32(clean) ?: return null
            if (raw.size != 12) return null
            val ip = raw.copyOfRange(0, 4)
            val address = runCatching { InetAddress.getByAddress(ip) }.getOrNull()?.takeIf(::isPrivate) ?: return null
            val port = ((raw[4].toInt() and 0xFF) shl 8) or (raw[5].toInt() and 0xFF)
            if (port !in 1..65535) return null
            val secret = raw.copyOfRange(6, 12)
            return LiveTypedCode(address.hostAddress ?: return null, port, secret)
        }
    }
}

private fun ipv4Bytes(host: String): ByteArray? {
    val parts = host.split('.')
    if (parts.size != 4) return null
    val bytes = ByteArray(4)
    for (i in 0 until 4) {
        val n = parts[i].toIntOrNull() ?: return null
        if (n !in 0..255) return null
        bytes[i] = n.toByte()
    }
    return if (runCatching { InetAddress.getByAddress(bytes) }.getOrNull()?.let(::isPrivate) == true) bytes else null
}

private fun encodeBase32(data: ByteArray): String {
    val out = StringBuilder((data.size * 8 + 4) / 5)
    var buffer = 0
    var bits = 0
    for (b in data) {
        buffer = (buffer shl 8) or (b.toInt() and 0xFF)
        bits += 8
        while (bits >= 5) {
            bits -= 5
            out.append(Base32Alphabet[(buffer ushr bits) and 0x1F])
        }
    }
    if (bits > 0) out.append(Base32Alphabet[(buffer shl (5 - bits)) and 0x1F])
    return out.toString()
}

private fun decodeBase32(text: String): ByteArray? {
    val out = ArrayList<Byte>(text.length * 5 / 8)
    var buffer = 0
    var bits = 0
    for (c in text) {
        val v = Base32Alphabet.indexOf(c)
        if (v < 0) return null
        buffer = (buffer shl 5) or v
        bits += 5
        if (bits >= 8) {
            bits -= 8
            out.add(((buffer ushr bits) and 0xFF).toByte())
        }
    }
    if (bits > 0 && (buffer and ((1 shl bits) - 1)) != 0) return null
    return out.toByteArray()
}

private fun liveRandomBytes(size: Int): ByteArray = ByteArray(size).also(liveRandom::nextBytes)

private fun liveHmac(key: ByteArray, vararg parts: ByteArray): ByteArray =
    Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        parts.forEach(::update)
        doFinal()
    }

private fun typedPairKey(secret: ByteArray): ByteArray {
    val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
    var block = mac.doFinal("am-live-typed-v2".toByteArray(Charsets.UTF_8) + byteArrayOf(0, 0, 0, 1))
    val out = block.copyOf()
    repeat(TypedRounds - 1) {
        block = mac.doFinal(block)
        for (i in out.indices) out[i] = (out[i].toInt() xor block[i].toInt()).toByte()
    }
    return out
}

private fun liveSessionKeys(masterKey: ByteArray, clientNonce: ByteArray, serverNonce: ByteArray): Pair<ByteArray, ByteArray> =
    liveHmac(masterKey, "live-c2s".toByteArray(Charsets.UTF_8), clientNonce, serverNonce) to
        liveHmac(masterKey, "live-s2c".toByteArray(Charsets.UTF_8), clientNonce, serverNonce)

internal fun safeLiveFileName(raw: String): String {
    val stripped = raw.substringAfterLast('/').substringAfterLast('\\').replace("\u0000", "").trim()
    val cleaned = SafeFileChars.replace(stripped, "_").trim('.').trim()
    val limited = cleaned.take(120).trim('.').trim()
    return if (limited.isEmpty() || limited == "." || limited == "..") "media" else limited
}

internal fun liveMediaFileName(hash: String, name: String): String = hash.take(32) + "_" + safeLiveFileName(name)

internal fun liveMediaUri(hash: String, name: String): String = LiveLinkMediaScheme + hash + "/" + safeLiveFileName(name)

internal fun parseLiveMediaUri(uri: String): Pair<String, String>? {
    if (!uri.startsWith(LiveLinkMediaScheme)) return null
    val rest = uri.removePrefix(LiveLinkMediaScheme)
    val hash = rest.substringBefore('/').lowercase()
    if (!HexHash.matches(hash)) return null
    val name = safeLiveFileName(rest.substringAfter('/', "media"))
    return hash to name
}

internal fun sha256Stream(input: InputStream, maxBytes: Long = LiveLinkMaxMediaBytes): Pair<String, Long> {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(LiveLinkChunkBytes)
    var total = 0L
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        total += n
        if (total > maxBytes) throw LiveFailure(LiveProblem.Damaged)
        digest.update(buffer, 0, n)
    }
    return digest.digest().toHex() to total
}

internal fun sha256File(file: File, maxBytes: Long = LiveLinkMaxMediaBytes): Pair<String, Long> =
    file.inputStream().use { sha256Stream(it, maxBytes) }

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

internal class LiveAttemptLimiter(
    private val maxPerIp: Int = LiveLinkMaxFailedPerIp,
    private val maxGlobal: Int = LiveLinkMaxFailedGlobal,
    private val windowMs: Long = LiveLinkRateWindowMs,
    private val maxIps: Int = LiveLinkMaxTrackedIps,
) {
    private val byIp = LinkedHashMap<String, ArrayDeque<Long>>()
    private val global = ArrayDeque<Long>()

    private fun prune(queue: ArrayDeque<Long>, cutoff: Long) {
        while (queue.isNotEmpty() && queue.first() <= cutoff) queue.removeFirst()
    }

    @Synchronized
    fun allow(ip: String, now: Long): Boolean {
        val cutoff = now - windowMs
        prune(global, cutoff)
        val queue = byIp[ip]
        if (queue != null) {
            prune(queue, cutoff)
            if (queue.isEmpty()) byIp.remove(ip)
        }
        if (global.size >= maxGlobal) return false
        return (byIp[ip]?.size ?: 0) < maxPerIp
    }

    @Synchronized
    fun recordFailure(ip: String, now: Long) {
        val cutoff = now - windowMs
        prune(global, cutoff)
        global.addLast(now)
        val queue = byIp.remove(ip) ?: ArrayDeque()
        prune(queue, cutoff)
        queue.addLast(now)
        byIp[ip] = queue
        while (byIp.size > maxIps) {
            val firstKey = byIp.keys.firstOrNull() ?: break
            byIp.remove(firstKey)
        }
    }

    @Synchronized
    fun recordSuccess(ip: String) {
        byIp.remove(ip)
    }
}

private class IssuedPair(val key: ByteArray, val typedKey: ByteArray?, val expiresAt: Long, var used: Boolean = false)

internal class LiveAuthResult(
    val channel: LinkChannel,
    val paired: Boolean,
    val device: PairedDevice,
)

internal class LiveLinkServer(
    val serverId: String,
    val name: String,
    private val pairedDevices: PairedDevices,
    private val lifetimeMs: () -> Long,
    private val wifi: String? = null,
    private val hosts: () -> List<String> = ::lanHosts,
    private val now: () -> Long = System::currentTimeMillis,
    preferredPort: Int = LiveLinkDefaultPort,
    bind: InetAddress? = null,
    private val limiter: LiveAttemptLimiter = LiveAttemptLimiter(),
    private val onPaired: (PairedDevice) -> Unit = {},
) : Closeable {
    private val socket = openServerSocket(preferredPort, bind)
    private val issued = ArrayList<IssuedPair>()

    val port: Int get() = socket.localPort

    fun currentHosts(): List<String> = hosts().filter { privateHost(it) != null }.distinct().take(8)

    fun issuePairCode(): LivePairCode = synchronized(issued) {
        val nowMs = now()
        issued.removeAll { it.used || it.expiresAt <= nowMs }
        while (issued.size >= 4) issued.removeAt(0)
        val currentHosts = currentHosts()
        val key = liveRandomBytes(32)
        val secret = if (currentHosts.any { ipv4Bytes(it) != null }) liveRandomBytes(6) else ByteArray(0)
        val expires = nowMs + LiveLinkPairCodeLifeMs
        issued += IssuedPair(key, if (secret.size == 6) typedPairKey(secret) else null, expires)
        LivePairCode(currentHosts, socket.localPort, name, serverId, key, secret, expires, wifi)
    }

    fun revokeCodes() = synchronized(issued) { issued.clear() }

    fun accept(): LiveAuthResult {
        while (true) {
            val client = socket.accept()
            val addr = client.inetAddress
            if (addr == null || !isPrivate(addr)) {
                runCatching { client.close() }
                continue
            }
            val result = try {
                handshake(client, addr.hostAddress.orEmpty())
            } catch (_: Exception) {
                null
            }
            if (result != null) return result
            letGo(client)
        }
    }

    private fun letGo(client: Socket) {
        runCatching {
            client.shutdownOutput()
            client.soTimeout = 200
            val end = System.nanoTime() + 500_000_000L
            val rest = ByteArray(1024)
            do { val got = client.getInputStream().read(rest) } while (got >= 0 && System.nanoTime() < end)
        }
        runCatching { client.close() }
    }

    private fun handshake(client: Socket, ip: String): LiveAuthResult? {
        client.tcpNoDelay = true
        val input = DataInputStream(Greeting(client, LiveHandshakeMs))
        val output = client.getOutputStream()
        val current = now()
        if (!limiter.allow(ip, current)) {
            runCatching { output.write(HandshakeStatusTooMany); output.flush() }
            return null
        }
        val magic = ByteArray(LiveMagic.size)
        try {
            input.readFully(magic)
        } catch (_: Exception) {
            limiter.recordFailure(ip, now())
            return null
        }
        if (!magic.contentEquals(LiveMagic)) {
            limiter.recordFailure(ip, now())
            if (magic.copyOf(3).contentEquals(LiveMagic.copyOf(3))) runCatching { output.write(HandshakeStatusVersion); output.flush() }
            return null
        }
        val mode = input.readUnsignedByte()
        val idLen = input.readUnsignedByte()
        if ((mode != HandshakeModePair && mode != HandshakeModeReconnect) ||
            (mode == HandshakeModePair && idLen != 0) ||
            (mode == HandshakeModeReconnect && idLen !in 1..64)
        ) {
            limiter.recordFailure(ip, now())
            runCatching { output.write(HandshakeStatusRefused); output.flush() }
            return null
        }
        val idBytes = if (idLen == 0) ByteArray(0) else ByteArray(idLen).also(input::readFully)
        val deviceId = if (idLen == 0) "" else idBytes.toString(Charsets.UTF_8)
        if (mode == HandshakeModeReconnect && !SafePeerId.matches(deviceId)) {
            limiter.recordFailure(ip, now())
            runCatching { output.write(HandshakeStatusRefused); output.flush() }
            return null
        }
        val clientNonce = ByteArray(32).also(input::readFully)
        val clientProof = ByteArray(32).also(input::readFully)
        val modeByte = byteArrayOf(mode.toByte())
        val label = "live-client".toByteArray(Charsets.UTF_8)
        val checkTime = now()
        val masterKey: ByteArray
        var matched: IssuedPair? = null
        var existingDevice: PairedDevice? = null
        if (mode == HandshakeModePair) {
            var usedKey: ByteArray? = null
            synchronized(issued) {
                for (entry in issued) {
                    if (entry.used || checkTime >= entry.expiresAt) continue
                    val qr = MessageDigest.isEqual(clientProof, liveHmac(entry.key, label, modeByte, idBytes, clientNonce))
                    val typed = entry.typedKey != null && MessageDigest.isEqual(clientProof, liveHmac(entry.typedKey, label, modeByte, idBytes, clientNonce))
                    if (qr || typed) {
                        matched = entry
                        usedKey = if (qr) entry.key else entry.typedKey
                        break
                    }
                }
            }
            if (usedKey == null) return refuse(output, ip, checkTime, HandshakeStatusRefused)
            masterKey = usedKey
        } else {
            val saved = pairedDevices.get(deviceId) ?: return refuse(output, ip, checkTime, HandshakeStatusRefused)
            if (!MessageDigest.isEqual(clientProof, liveHmac(saved.key, label, modeByte, idBytes, clientNonce))) return refuse(output, ip, checkTime, HandshakeStatusRefused)
            if (saved.isExpired(checkTime)) return refuse(output, ip, checkTime, HandshakeStatusExpired)
            masterKey = saved.key
            existingDevice = saved
        }
        val serverNonce = liveRandomBytes(32)
        val serverProof = liveHmac(masterKey, "live-server".toByteArray(Charsets.UTF_8), modeByte, idBytes, clientNonce, serverNonce)
        output.write(byteArrayOf(HandshakeStatusOk.toByte()) + serverNonce + serverProof)
        output.flush()
        val confirm = ByteArray(32).also(input::readFully)
        if (!MessageDigest.isEqual(confirm, liveHmac(masterKey, "live-confirm".toByteArray(Charsets.UTF_8), modeByte, idBytes, clientNonce, serverNonce))) {
            limiter.recordFailure(ip, now())
            return null
        }
        val entry = matched
        if (entry != null) {
            val claimed = synchronized(issued) { entry.takeIf { !it.used && issued.remove(it) }?.also { it.used = true } }
            if (claimed == null) {
                limiter.recordFailure(ip, now())
                return null
            }
        }
        limiter.recordSuccess(ip)
        val (fromClient, toClient) = liveSessionKeys(masterKey, clientNonce, serverNonce)
        val channel = LinkChannel(client, toClient, fromClient)
        return if (mode == HandshakeModePair) {
            try {
                completePair(channel, ip)
            } catch (_: Exception) {
                channel.close()
                null
            }
        } else {
            val touched = pairedDevices.touch(existingDevice!!.id, now()) ?: existingDevice
            LiveAuthResult(channel, paired = false, device = touched)
        }
    }

    private fun refuse(output: java.io.OutputStream, ip: String, at: Long, status: Int): LiveAuthResult? {
        limiter.recordFailure(ip, at)
        runCatching { output.write(status); output.flush() }
        return null
    }

    private fun completePair(channel: LinkChannel, ip: String): LiveAuthResult {
        channel.timeoutMs = LiveHandshakeMs
        val frame = channel.receive()
        if (frame.type != LiveFrames.PairInfo) throw LiveFailure(LiveProblem.Damaged)
        val json = parseJson(frame)
        val peerId = json.optString("id")
        if (!SafePeerId.matches(peerId)) throw LiveFailure(LiveProblem.Damaged)
        val peerName = json.optString("name").trim().take(64).ifBlank { peerId }
        val peerComputer = json.optBoolean("computer", false)
        val longKey = liveRandomBytes(32)
        val life = LiveDuration.normalize(lifetimeMs())
        val nowMs = now()
        val expiresAt = if (life == 0L) 0L else nowMs + life
        val peerHosts = if (privateHost(ip) != null) listOf(ip) else emptyList()
        val device = PairedDevice(peerId, peerName, longKey, expiresAt, peerHosts, port, peerComputer, nowMs)
        pairedDevices.put(device)
        val done = JSONObject()
            .put("id", serverId)
            .put("name", name)
            .put("computer", true)
            .put("key", Base64.getUrlEncoder().withoutPadding().encodeToString(longKey))
            .put("expiresAt", expiresAt)
            .put("port", port)
            .put("hosts", JSONArray(currentHosts()))
        channel.send(LiveFrames.PairDone, done)
        onPaired(device)
        return LiveAuthResult(channel, paired = true, device = device)
    }

    override fun close() {
        runCatching { socket.close() }
    }

    private companion object {
        fun openServerSocket(preferredPort: Int, bind: InetAddress?): ServerSocket {
            if (preferredPort > 0) {
                try {
                    return ServerSocket(preferredPort, 8, bind)
                } catch (_: IOException) {
                }
            }
            return ServerSocket(0, 8, bind)
        }
    }
}

private fun liveClientHandshake(socket: Socket, mode: Int, deviceId: String, key: ByteArray): LinkChannel {
    socket.soTimeout = LiveHandshakeMs
    socket.tcpNoDelay = true
    val idBytes = if (mode == HandshakeModePair) ByteArray(0) else deviceId.toByteArray(Charsets.UTF_8)
    val modeByte = byteArrayOf(mode.toByte())
    val clientNonce = liveRandomBytes(32)
    val proof = liveHmac(key, "live-client".toByteArray(Charsets.UTF_8), modeByte, idBytes, clientNonce)
    val output = socket.getOutputStream()
    output.write(LiveMagic + modeByte + byteArrayOf(idBytes.size.toByte()) + idBytes + clientNonce + proof)
    output.flush()
    val input = DataInputStream(socket.getInputStream())
    when (input.read()) {
        HandshakeStatusOk -> Unit
        HandshakeStatusRefused -> throw LiveFailure(LiveProblem.Refused)
        HandshakeStatusVersion -> throw LiveFailure(LiveProblem.Version)
        HandshakeStatusExpired -> throw LiveFailure(LiveProblem.Expired)
        HandshakeStatusTooMany -> throw LiveFailure(LiveProblem.TooManyTries)
        else -> throw LiveFailure(LiveProblem.Refused)
    }
    val serverNonce = ByteArray(32).also(input::readFully)
    val serverProof = ByteArray(32).also(input::readFully)
    val expected = liveHmac(key, "live-server".toByteArray(Charsets.UTF_8), modeByte, idBytes, clientNonce, serverNonce)
    if (!MessageDigest.isEqual(serverProof, expected)) throw LiveFailure(LiveProblem.Damaged)
    output.write(liveHmac(key, "live-confirm".toByteArray(Charsets.UTF_8), modeByte, idBytes, clientNonce, serverNonce))
    output.flush()
    val (toServer, fromServer) = liveSessionKeys(key, clientNonce, serverNonce)
    return LinkChannel(socket, toServer, fromServer)
}

private suspend fun openPrivateSocket(hosts: List<String>, port: Int, connectMs: Int): Socket {
    val addresses = hosts.mapNotNull(::privateHost)
    if (addresses.isEmpty() || port !in 1..65535) throw LiveFailure(LiveProblem.Unreachable)
    val first = CompletableDeferred<Socket?>()
    val left = AtomicInteger(addresses.size)
    for (address in addresses) CoroutineScope(Dispatchers.IO).launch {
        val s = Socket()
        try {
            s.connect(InetSocketAddress(address, port), connectMs)
            if (!first.complete(s)) s.close()
        } catch (_: IOException) {
            s.close()
        }
        if (left.decrementAndGet() == 0) first.complete(null)
    }
    return try {
        first.await()
    } catch (e: Throwable) {
        if (!first.completeExceptionally(e)) runCatching { first.await()?.close() }
        throw e
    } ?: throw LiveFailure(LiveProblem.Unreachable)
}

internal suspend fun liveConnectPair(
    hosts: List<String>,
    port: Int,
    pairKey: ByteArray,
    myId: String,
    myName: String,
    computer: Boolean = false,
    version: Int = LiveLinkVersion,
    expiresAt: Long = Long.MAX_VALUE,
    connectMs: Int = 3_000,
    now: () -> Long = System::currentTimeMillis,
): LiveAuthResult {
    if (version != LiveLinkVersion) throw LiveFailure(LiveProblem.Version)
    if (now() >= expiresAt) throw LiveFailure(LiveProblem.Expired)
    if (!SafePeerId.matches(myId) || pairKey.size != 32) throw LiveFailure(LiveProblem.Refused)
    val socket = openPrivateSocket(hosts, port, connectMs)
    val channel = try {
        runInterruptible(Dispatchers.IO) { liveClientHandshake(socket, HandshakeModePair, "", pairKey) }
    } catch (e: Throwable) {
        runCatching { socket.close() }
        throw if (e is IOException && e !is LiveFailure) LiveFailure(LiveProblem.Unreachable) else e
    }
    return try {
        runInterruptible(Dispatchers.IO) {
            channel.timeoutMs = LiveHandshakeMs
            channel.send(LiveFrames.PairInfo, JSONObject().put("id", myId).put("name", myName.trim().take(64)).put("computer", computer))
            val reply = channel.receive()
            if (reply.type != LiveFrames.PairDone) throw LiveFailure(LiveProblem.Damaged)
            val json = parseJson(reply)
            val serverId = json.optString("id")
            if (!SafePeerId.matches(serverId)) throw LiveFailure(LiveProblem.Damaged)
            val longKey = try { Base64.getUrlDecoder().decode(json.getString("key")) } catch (_: Exception) { throw LiveFailure(LiveProblem.Damaged) }
            if (longKey.size != 32) throw LiveFailure(LiveProblem.Damaged)
            val remoteHosts = json.optJSONArray("hosts")?.let { arr ->
                (0 until minOf(arr.length(), 8)).mapNotNull { arr.optString(it).takeIf { h -> privateHost(h) != null } }
            }.orEmpty().ifEmpty { hosts.filter { privateHost(it) != null }.take(8) }
            val remotePort = json.optInt("port", port).takeIf { it in 1..65535 } ?: port
            val saved = PairedDevice(
                id = serverId,
                name = json.optString("name").trim().take(64).ifBlank { serverId },
                key = longKey,
                expiresAt = json.optLong("expiresAt", 0L).coerceAtLeast(0L),
                hosts = remoteHosts,
                port = remotePort,
                computer = json.optBoolean("computer", true),
                lastSeen = now(),
            )
            LiveAuthResult(channel, paired = true, device = saved)
        }
    } catch (e: Throwable) {
        channel.close()
        throw if (e is IOException && e !is LiveFailure) LiveFailure(LiveProblem.Lost) else e
    }
}

internal suspend fun liveConnectSaved(
    device: PairedDevice,
    myId: String,
    connectMs: Int = 3_000,
    now: () -> Long = System::currentTimeMillis,
): LinkChannel {
    if (device.isExpired(now())) throw LiveFailure(LiveProblem.Expired)
    if (!SafePeerId.matches(myId) || device.key.size != 32) throw LiveFailure(LiveProblem.Refused)
    val socket = openPrivateSocket(device.hosts, device.port, connectMs)
    return try {
        runInterruptible(Dispatchers.IO) { liveClientHandshake(socket, HandshakeModeReconnect, myId, device.key) }
    } catch (e: Throwable) {
        runCatching { socket.close() }
        throw if (e is IOException && e !is LiveFailure) LiveFailure(LiveProblem.Unreachable) else e
    }
}

private fun parseJson(frame: Frame): JSONObject = try {
    JSONObject(frame.text)
} catch (_: Exception) {
    throw LiveFailure(LiveProblem.Damaged)
}

internal object LiveFrames {
    const val Cancel = LinkChannel.Cancel
    const val Fail = LinkChannel.Fail
    const val PairInfo = 10
    const val PairDone = 11
    const val Hello = 12
    const val Welcome = 13
    const val MediaWant = 14
    const val MediaOffer = 15
    const val MediaChunk = 16
    const val MediaEnd = 17
    const val MediaSaved = 18
    const val MediaReady = 19
    const val SceneFull = 20
    const val SceneBegin = 21
    const val SceneChunk = 22
    const val SceneEnd = 23
    const val ScenePatch = 24
    const val SceneAck = 25
    const val Resync = 26
    const val ControlGive = 27
    const val ControlTake = 28
    const val ControlState = 29
    const val EditRefused = 30
    const val Ping = 31
    const val Pong = 32
    const val Leave = 33
}

internal data class ScenePatchData(
    val baseRev: Long,
    val rev: Long,
    val gestureId: Long,
    val finalEdit: Boolean,
    val controlSeq: Long,
    val sceneAttrsPut: Map<String, String>,
    val sceneAttrsDel: List<String>,
    val nonLayerChanged: Boolean,
    val nonLayerNodes: List<XmlNode>,
    val layerOrder: List<Long>,
    val layersPut: Map<Long, XmlNode>,
    val layersRemove: List<Long>,
) {
    fun toJson(): JSONObject {
        val putAttrs = JSONObject()
        sceneAttrsPut.forEach { (k, v) -> putAttrs.put(k, v) }
        val putLayers = JSONObject()
        layersPut.forEach { (id, node) -> putLayers.put(id.toString(), node.toXml()) }
        val nonLayer = JSONArray()
        if (nonLayerChanged) nonLayerNodes.forEach { nonLayer.put(it.toXml()) }
        return JSONObject()
            .put("baseRev", baseRev)
            .put("rev", rev)
            .put("gestureId", gestureId)
            .put("final", finalEdit)
            .put("controlSeq", controlSeq)
            .put("attrsPut", putAttrs)
            .put("attrsDel", JSONArray(sceneAttrsDel))
            .put("nonLayerChanged", nonLayerChanged)
            .put("nonLayer", nonLayer)
            .put("order", JSONArray(layerOrder.map { it.toString() }))
            .put("layersPut", putLayers)
            .put("layersRemove", JSONArray(layersRemove.map { it.toString() }))
    }

    companion object {
        fun parse(json: JSONObject): ScenePatchData {
            val baseRev = try { json.getLong("baseRev") } catch (_: Exception) { throw LiveFailure(LiveProblem.Damaged) }
            val rev = try { json.getLong("rev") } catch (_: Exception) { throw LiveFailure(LiveProblem.Damaged) }
            val gestureId = json.optLong("gestureId", 0L)
            val finalEdit = json.optBoolean("final", true)
            val controlSeq = json.optLong("controlSeq", 0L)
            val attrsPut = LinkedHashMap<String, String>()
            json.optJSONObject("attrsPut")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (attrsPut.size >= 256 || !AttrName.matches(k)) throw LiveFailure(LiveProblem.Damaged)
                    attrsPut[k] = obj.optString(k)
                }
            }
            val attrsDel = ArrayList<String>()
            json.optJSONArray("attrsDel")?.let { arr ->
                if (arr.length() > 256) throw LiveFailure(LiveProblem.Damaged)
                for (i in 0 until arr.length()) attrsDel += arr.optString(i).also { if (!AttrName.matches(it)) throw LiveFailure(LiveProblem.Damaged) }
            }
            val nonLayerChanged = json.optBoolean("nonLayerChanged", false)
            val nonLayerNodes = ArrayList<XmlNode>()
            if (nonLayerChanged) {
                val arr = json.optJSONArray("nonLayer") ?: throw LiveFailure(LiveProblem.Damaged)
                if (arr.length() > LiveLinkMaxLayers) throw LiveFailure(LiveProblem.Damaged)
                for (i in 0 until arr.length()) {
                    val node = parseXmlNodeSafe(arr.optString(i))
                    if (node.name in Scene.LAYER_TAGS) throw LiveFailure(LiveProblem.Damaged)
                    nonLayerNodes += node
                }
            }
            val orderArr = json.optJSONArray("order") ?: throw LiveFailure(LiveProblem.Damaged)
            if (orderArr.length() > LiveLinkMaxLayers) throw LiveFailure(LiveProblem.Damaged)
            val order = ArrayList<Long>(orderArr.length())
            for (i in 0 until orderArr.length()) {
                val id = orderArr.optString(i).toLongOrNull() ?: throw LiveFailure(LiveProblem.Damaged)
                order += id
            }
            val layersPut = LinkedHashMap<Long, XmlNode>()
            json.optJSONObject("layersPut")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val id = key.toLongOrNull() ?: throw LiveFailure(LiveProblem.Damaged)
                    val node = parseXmlNodeSafe(obj.optString(key))
                    if (node.name !in Scene.LAYER_TAGS || (node["id"]?.toLongOrNull() ?: 0L) != id) throw LiveFailure(LiveProblem.Damaged)
                    layersPut[id] = node
                }
            }
            val layersRemove = ArrayList<Long>()
            json.optJSONArray("layersRemove")?.let { arr ->
                if (arr.length() > LiveLinkMaxLayers) throw LiveFailure(LiveProblem.Damaged)
                for (i in 0 until arr.length()) {
                    val id = arr.optString(i).toLongOrNull() ?: throw LiveFailure(LiveProblem.Damaged)
                    layersRemove += id
                }
            }
            return ScenePatchData(baseRev, rev, gestureId, finalEdit, controlSeq, attrsPut, attrsDel, nonLayerChanged, nonLayerNodes, order, layersPut, layersRemove)
        }
    }
}

private fun parseXmlNodeSafe(xml: String): XmlNode {
    if (xml.length > LiveLinkMaxSceneBytes) throw LiveFailure(LiveProblem.Damaged)
    return try {
        XmlNode.parse(xml, maxNodes = XmlNode.IMPORT_NODES)
    } catch (_: Exception) {
        throw LiveFailure(LiveProblem.Damaged)
    }
}

internal fun parseValidatedScene(xml: String): Scene {
    if (xml.toByteArray(Charsets.UTF_8).size > LiveLinkMaxSceneBytes) throw LiveFailure(LiveProblem.Damaged)
    val parsed = try {
        XmlNode.parse(xml.reader(), maxNodes = XmlNode.IMPORT_NODES)
    } catch (_: Exception) {
        throw LiveFailure(LiveProblem.Damaged)
    }
    val clean = parsed.withoutAnyValueLinks().withoutStrayBlends().let { if (it.duplicateLayerIds()) it.withUniqueLayerIds() else it }
    val scene = Scene(clean)
    validateScene(scene)
    return scene
}

private fun validateScene(scene: Scene) {
    if (scene.node.name != "scene") throw LiveFailure(LiveProblem.Damaged)
    val width = scene.node["width"]?.toIntOrNull() ?: 0
    val height = scene.node["height"]?.toIntOrNull() ?: 0
    val fps = scene.node["fps"]?.toIntOrNull() ?: 30
    if (width !in 1..16384 || height !in 1..16384 || fps !in 1..240) throw LiveFailure(LiveProblem.Damaged)
    if (scene.layers.size > LiveLinkMaxLayers) throw LiveFailure(LiveProblem.Damaged)
}

internal fun computeScenePatch(
    base: Scene,
    baseRev: Long,
    next: Scene,
    rev: Long,
    gestureId: Long,
    finalEdit: Boolean,
    controlSeq: Long,
): ScenePatchData {
    val attrsPut = LinkedHashMap<String, String>()
    for ((k, v) in next.node.attrs) {
        if (k == "modifiedTime") continue
        if (base.node.attrs[k] != v) attrsPut[k] = v
    }
    val attrsDel = base.node.attrs.keys.filter { it != "modifiedTime" && it !in next.node.attrs }
    val baseNonLayer = base.node.children.filter { it.name !in Scene.LAYER_TAGS }
    val nextNonLayer = next.node.children.filter { it.name !in Scene.LAYER_TAGS }
    val nonLayerChanged = baseNonLayer != nextNonLayer
    val baseLayers = LinkedHashMap<Long, XmlNode>()
    for (child in base.node.children) if (child.name in Scene.LAYER_TAGS) baseLayers[child["id"]?.toLongOrNull() ?: 0L] = child
    val nextOrder = ArrayList<Long>()
    val layersPut = LinkedHashMap<Long, XmlNode>()
    val seenIds = HashSet<Long>()
    for (child in next.node.children) {
        if (child.name !in Scene.LAYER_TAGS) continue
        val id = child["id"]?.toLongOrNull() ?: 0L
        nextOrder += id
        seenIds += id
        val old = baseLayers[id]
        if (old == null || old != child) layersPut[id] = child
    }
    val layersRemove = baseLayers.keys.filter { it !in seenIds }
    return ScenePatchData(
        baseRev = baseRev,
        rev = rev,
        gestureId = gestureId,
        finalEdit = finalEdit,
        controlSeq = controlSeq,
        sceneAttrsPut = attrsPut,
        sceneAttrsDel = attrsDel,
        nonLayerChanged = nonLayerChanged,
        nonLayerNodes = if (nonLayerChanged) nextNonLayer else emptyList(),
        layerOrder = nextOrder,
        layersPut = layersPut,
        layersRemove = layersRemove,
    )
}

internal fun applyScenePatch(base: Scene, patch: ScenePatchData): Scene {
    val attrs = LinkedHashMap(base.node.attrs)
    patch.sceneAttrsDel.forEach { attrs.remove(it) }
    attrs.putAll(patch.sceneAttrsPut)
    val nonLayer = if (patch.nonLayerChanged) patch.nonLayerNodes else base.node.children.filter { it.name !in Scene.LAYER_TAGS }
    val existing = LinkedHashMap<Long, XmlNode>()
    for (child in base.node.children) if (child.name in Scene.LAYER_TAGS) existing[child["id"]?.toLongOrNull() ?: 0L] = child
    patch.layersRemove.forEach { existing.remove(it) }
    existing.putAll(patch.layersPut)
    val ordered = ArrayList<XmlNode>(patch.layerOrder.size)
    val used = HashSet<Long>()
    for (id in patch.layerOrder) {
        if (!used.add(id)) throw LiveFailure(LiveProblem.Damaged)
        val node = existing[id] ?: throw LiveFailure(LiveProblem.Damaged)
        ordered += node
    }
    val result = Scene(XmlNode(base.node.name, attrs, nonLayer + ordered, base.node.text))
    validateScene(result)
    return result
}

internal class LiveMediaIndex {
    private val lock = Any()
    private val localByHash = HashMap<String, String>()
    private val wireByLocal = HashMap<String, String>()
    private val itemByHash = HashMap<String, LiveMediaItem>()
    private val peerHas = HashSet<String>()
    private val localAllowed = HashSet<String>()
    private val hashCache = HashMap<String, Triple<Long, Long, LiveMediaItem>>()

    fun registerLocal(uri: String, item: LiveMediaItem) {
        val wire = liveMediaUri(item.hash, item.name)
        synchronized(lock) {
            localByHash[item.hash] = uri
            wireByLocal[uri] = wire
            itemByHash[item.hash] = item
            localAllowed += uri
        }
    }

    fun allowExisting(scene: Scene) {
        synchronized(lock) { scene.node.mapMediaUris { it.also(localAllowed::add) } }
    }

    fun markPeerHas(hash: String) {
        synchronized(lock) { peerHas += hash.lowercase() }
    }

    fun peerHasHash(hash: String): Boolean = synchronized(lock) { hash.lowercase() in peerHas }

    fun localUri(hash: String): String? = synchronized(lock) { localByHash[hash.lowercase()] }

    fun item(hash: String): LiveMediaItem? = synchronized(lock) { itemByHash[hash.lowercase()] }

    fun toWireScene(scene: Scene): Scene = synchronized(lock) {
        Scene(scene.node.mapMediaUris { uri -> wireByLocal[uri] ?: uri.also(localAllowed::add) })
    }

    fun fromWireScene(scene: Scene): Scene {
        val (byHash, allowed) = synchronized(lock) { HashMap(localByHash) to HashSet(localAllowed) }
        return Scene(scene.node.mapMediaUris { uri ->
            val plain = uri.removePrefix(MediaAccess.BLOCKED)
            val parsed = parseLiveMediaUri(plain)
            when {
                uri.isEmpty() -> uri
                parsed != null -> byHash[parsed.first] ?: (MediaAccess.BLOCKED + plain)
                plain in allowed -> plain
                else -> MediaAccess.BLOCKED + plain
            }
        })
    }

    fun indexMedia(uri: String, decl: MediaDeclaration?, open: (String) -> InputStream?): LiveMediaItem? {
        val existingWire = synchronized(lock) { wireByLocal[uri] }
        if (existingWire != null) {
            val hash = parseLiveMediaUri(existingWire)?.first ?: return null
            return synchronized(lock) { itemByHash[hash] }
        }
        val file = runCatching { if (uri.startsWith("file:", ignoreCase = true)) File(URI(uri)) else null }.getOrNull()
        if ((file?.length() ?: decl?.size ?: 0L) > LiveLinkMaxMediaBytes) return null
        if (file != null && file.isFile) {
            val len = file.length()
            val mod = file.lastModified()
            synchronized(lock) {
                hashCache[uri]?.takeIf { it.first == len && it.second == mod }?.third?.let { cached ->
                    registerLocal(uri, cached)
                    return cached
                }
            }
        }
        val (hash, size) = open(uri)?.use { sha256Stream(it) } ?: return null
        val rawName = decl?.filename?.ifBlank { null }
            ?: runCatching { URI(uri).path }.getOrNull()?.substringAfterLast('/')
            ?: uri.substringAfterLast('/')
        val item = LiveMediaItem(hash, safeLiveFileName(rawName), size, decl?.type.orEmpty().take(120))
        synchronized(lock) {
            if (file != null && file.isFile) hashCache[uri] = Triple(file.length(), file.lastModified(), item)
        }
        registerLocal(uri, item)
        return item
    }

}

internal data class LiveOutgoingEdit(val scene: Scene, val gestureId: Long, val finalEdit: Boolean)

internal class LiveEditOutbox(private val minIntervalMs: Long = LiveLinkDebounceMs) {
    private var lastSentMs = Long.MIN_VALUE / 2
    private var pending: LiveOutgoingEdit? = null

    @Synchronized
    fun offer(scene: Scene, gestureId: Long, finalEdit: Boolean, nowMs: Long): LiveOutgoingEdit? {
        if (finalEdit) {
            pending = null
            lastSentMs = nowMs
            return LiveOutgoingEdit(scene, gestureId, true)
        }
        val due = nowMs - lastSentMs >= minIntervalMs
        if (due) {
            pending = null
            lastSentMs = nowMs
            return LiveOutgoingEdit(scene, gestureId, false)
        }
        pending = LiveOutgoingEdit(scene, gestureId, false)
        return null
    }

    @Synchronized
    fun remainingDelayMs(nowMs: Long): Long {
        if (pending == null) return -1L
        return (minIntervalMs - (nowMs - lastSentMs)).coerceAtLeast(0L)
    }

    @Synchronized
    fun flush(nowMs: Long, forceFinal: Boolean = true): LiveOutgoingEdit? {
        val item = pending ?: return null
        pending = null
        lastSentMs = nowMs
        return if (forceFinal) item.copy(finalEdit = true) else item
    }

    @Synchronized
    fun hasPending(): Boolean = pending != null

    @Synchronized
    fun clear() {
        pending = null
    }
}

internal data class LiveSessionState(
    val peerId: String,
    val peerName: String,
    val projectId: String,
    val title: String,
    val holder: LiveHolder,
    val controlSeq: Long,
    val revision: Long,
    val mediaReady: Boolean,
    val mediaDoneBytes: Long,
    val mediaTotalBytes: Long,
    val mediaCurrentName: String,
    val reconnecting: Boolean = false,
)

internal interface LiveSessionHost {
    fun currentScene(): Scene
    fun openMedia(uri: String): InputStream?
    fun applyRemoteScene(scene: Scene, gestureKey: Long, commit: Boolean, revision: Long)
    fun onState(state: LiveSessionState)
    fun onEditRefused(revision: Long, holder: LiveHolder, controlSeq: Long) {}
    fun onEnded(reason: LiveEndReason)
}

internal class LiveSession(
    private val channel: LinkChannel,
    val isComputer: Boolean,
    val myId: String,
    val myName: String,
    val peerId: String,
    val peerName: String,
    initialProjectId: String,
    initialTitle: String,
    private val mediaDir: File,
    private val host: LiveSessionHost,
    private val sessionId: String = UUID.randomUUID().toString(),
    initialHolder: LiveHolder = LiveHolder.Phone,
    initialControlSeq: Long = 1L,
    initialRevision: Long = 0L,
    private val resumed: Boolean = false,
    private val mediaIndex: LiveMediaIndex = LiveMediaIndex(),
    private val now: () -> Long = System::currentTimeMillis,
    private val freeSpace: (File) -> Long = { it.usableSpace },
    private val heartbeatMs: Long = LiveLinkHeartbeatMs,
    private val readTimeoutMs: Int = LiveLinkReadTimeoutMs,
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inOrder = Dispatchers.IO.limitedParallelism(1)
    private val sendMutex = Mutex()
    private val outbox = LiveEditOutbox()
    private val mediaWaiters = HashMap<String, CompletableDeferred<Boolean>>()
    private val ackWaiters = HashMap<Long, CompletableDeferred<Boolean>>()
    private val waiterLock = Any()

    @Volatile private var started = false
    @Volatile private var closed = false
    @Volatile var holder: LiveHolder = initialHolder
        private set
    @Volatile var controlSeq: Long = initialControlSeq
        private set
    @Volatile var projectId: String = initialProjectId
        private set
    @Volatile var title: String = initialTitle
        private set
    @Volatile var mediaReady: Boolean = false
        private set
    @Volatile private var hasInitialScene = isComputer || resumed
    @Volatile private var lastAppliedRev = initialRevision
    @Volatile private var lastAckedRev = initialRevision
    @Volatile private var lastSyncedWireScene: Scene? = null
    @Volatile private var lastSyncedRev = -1L
    @Volatile private var lastHeardMs = now()
    @Volatile private var hashing = false
    @Volatile private var mediaDoneBytes = 0L
    @Volatile private var mediaTotalBytes = 0L
    @Volatile private var mediaCurrentName = ""
    @Volatile private var lastSentMediaCount = 0

    private var receivingMedia: IncomingMedia? = null
    private var discardLeft = -1L
    private var peerMediaBytes = 0L
    private var peerMediaCount = 0
    private var wantAnswered = false
    private var receivingScene: IncomingScene? = null
    private var debounceJob: Job? = null
    private var initialSent = false
    private val nextGesture = AtomicLong(1L)
    private val activeRev = AtomicLong(initialRevision)
    private var serverMediaList: List<LiveMediaItem> = emptyList()

    private class IncomingMedia(
        val item: LiveMediaItem,
        val temp: File,
        val out: java.io.BufferedOutputStream,
        val digest: MessageDigest,
        var received: Long = 0L,
    ) {
        fun abort() {
            runCatching { out.close() }
            runCatching { temp.delete() }
        }
    }

    private class IncomingScene(
        val rev: Long,
        val gestureId: Long,
        val finalEdit: Boolean,
        val controlSeq: Long,
        val expectedSize: Int,
        val out: java.io.ByteArrayOutputStream,
        val digest: MessageDigest,
    )

    val id: String get() = sessionId
    val currentRevision: Long get() = maxOf(lastAppliedRev, activeRev.get())

    fun holdsControl(): Boolean = if (isComputer) holder == LiveHolder.Computer else holder == LiveHolder.Phone

    fun start() {
        if (started) return
        started = true
        mediaDir.mkdirs()
        if (hasInitialScene) mediaIndex.allowExisting(host.currentScene())
        if (!isComputer || resumed) emitState()
        go { runLoop() }
        go { heartbeatLoop() }
        if (!isComputer) {
            go {
                val hello = JSONObject()
                    .put("id", myId)
                    .put("name", myName)
                    .put("computer", false)
                    .put("sessionId", sessionId)
                    .put("resumed", resumed)
                    .put("lastRevision", lastAppliedRev)
                runCatching { channel.send(LiveFrames.Hello, hello) }
                    .onFailure { finish(LiveEndReason.Lost(canReconnect = true)) }
            }
        }
    }

    private fun go(context: CoroutineContext = EmptyCoroutineContext, block: suspend () -> Unit): Job =
        scope.launch(context) {
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: LiveFailure) {
                finish(LiveEndReason.Failed(e.problem, e.detail))
            } catch (_: IOException) {
                finish(LiveEndReason.Lost(canReconnect = !isComputer))
            } catch (_: Exception) {
                finish(LiveEndReason.Failed(LiveProblem.Failed))
            }
        }

    fun emitState() {
        host.onState(
            LiveSessionState(
                peerId = peerId,
                peerName = peerName,
                projectId = projectId,
                title = title,
                holder = holder,
                controlSeq = controlSeq,
                revision = currentRevision,
                mediaReady = mediaReady,
                mediaDoneBytes = mediaDoneBytes,
                mediaTotalBytes = mediaTotalBytes,
                mediaCurrentName = mediaCurrentName,
            ),
        )
    }

    private inline fun <T> whileHashing(work: () -> T): T {
        hashing = true
        try { return work() } finally {
            lastHeardMs = now()
            hashing = false
        }
    }

    private suspend fun heartbeatLoop() {
        while (scope.isActive && !closed) {
            delay(heartbeatMs)
            if (closed) break
            if (!hashing && now() - lastHeardMs > readTimeoutMs.toLong() + heartbeatMs) {
                finish(LiveEndReason.Lost(canReconnect = !isComputer))
                break
            }
            runCatching { channel.send(LiveFrames.Ping, ByteArray(0)) }
                .onFailure {
                    finish(LiveEndReason.Lost(canReconnect = !isComputer))
                    break
                }
        }
    }

    private suspend fun runLoop() {
        try {
            channel.timeoutMs = readTimeoutMs
            while (!closed) {
                val frame = runInterruptible(Dispatchers.IO) { channel.receive() }
                lastHeardMs = now()
                handleFrame(frame)
            }
        } catch (e: LiveFailure) {
            finish(LiveEndReason.Failed(e.problem, e.detail))
        } catch (e: LinkFailure) {
            when (e.problem) {
                LinkProblem.Cancelled -> finish(LiveEndReason.PeerLeft)
                LinkProblem.Damaged -> finish(LiveEndReason.Failed(LiveProblem.Damaged, e.detail))
                else -> finish(LiveEndReason.Lost(canReconnect = !isComputer))
            }
        } catch (_: IOException) {
            if (!closed) finish(LiveEndReason.Lost(canReconnect = !isComputer))
        } catch (_: Exception) {
            if (!closed) finish(LiveEndReason.Failed(LiveProblem.Damaged))
        }
    }

    private fun handleFrame(frame: Frame) {
        when (frame.type) {
            LiveFrames.Ping -> go { runCatching { channel.send(LiveFrames.Pong, ByteArray(0)) } }
            LiveFrames.Pong -> Unit
            LiveFrames.Hello -> handleHello(parseJson(frame))
            LiveFrames.Welcome -> handleWelcome(parseJson(frame))
            LiveFrames.MediaWant -> handleMediaWant(parseJson(frame))
            LiveFrames.MediaOffer -> handleMediaOffer(parseJson(frame))
            LiveFrames.MediaChunk -> handleMediaChunk(frame.body)
            LiveFrames.MediaEnd -> handleMediaEnd(frame.body)
            LiveFrames.MediaSaved -> handleMediaSaved(parseJson(frame))
            LiveFrames.MediaReady -> handleMediaReady()
            LiveFrames.SceneFull -> handleSceneFull(parseJson(frame))
            LiveFrames.SceneBegin -> handleSceneBegin(parseJson(frame))
            LiveFrames.SceneChunk -> handleSceneChunk(frame.body)
            LiveFrames.SceneEnd -> handleSceneEnd(frame.body)
            LiveFrames.ScenePatch -> handleScenePatch(parseJson(frame))
            LiveFrames.SceneAck -> handleSceneAck(parseJson(frame))
            LiveFrames.Resync -> handleResync()
            LiveFrames.ControlGive -> handleControlGive(parseJson(frame))
            LiveFrames.ControlTake -> handleControlTake()
            LiveFrames.ControlState -> handleControlState(parseJson(frame))
            LiveFrames.EditRefused -> handleEditRefused(parseJson(frame))
            LiveFrames.Leave, LiveFrames.Cancel -> finish(LiveEndReason.PeerLeft)
            LiveFrames.Fail -> {
                val json = runCatching { JSONObject(frame.text) }.getOrNull()
                val problem = json?.optString("problem")?.let { p -> runCatching { LiveProblem.valueOf(p) }.getOrNull() } ?: LiveProblem.Failed
                finish(LiveEndReason.Failed(problem, json?.optString("detail")?.ifBlank { null }))
            }
            else -> throw LiveFailure(LiveProblem.Damaged)
        }
    }

    private fun handleHello(json: JSONObject) {
        if (!isComputer) throw LiveFailure(LiveProblem.Damaged)
        val remoteId = json.optString("id")
        if (remoteId != peerId) throw LiveFailure(LiveProblem.Refused)
        val remoteResumed = json.optBoolean("resumed", false)
        val remoteRev = json.optLong("lastRevision", 0L).coerceAtLeast(0L)
        if (remoteResumed && !resumed) {
            holder = LiveHolder.Computer
            controlSeq += 1
        }
        emitState()
        val scene = host.currentScene()
        title = scene.title
        val mediaItems = whileHashing { indexSceneMedia(scene) }
        serverMediaList = mediaItems
        val welcome = JSONObject()
            .put("id", myId)
            .put("name", myName)
            .put("computer", true)
            .put("sessionId", sessionId)
            .put("projectId", projectId)
            .put("title", title)
            .put("revision", lastAppliedRev)
            .put("holder", holder.name)
            .put("controlSeq", controlSeq)
            .put("resumed", remoteResumed)
            .put("media", JSONArray(mediaItems.map { it.json() }))
        channel.send(LiveFrames.Welcome, welcome)
        if (remoteResumed) {
            mediaReady = true
            initialSent = holder == LiveHolder.Phone && remoteRev >= lastAppliedRev
            emitState()
            if (remoteRev != lastAppliedRev && holder != LiveHolder.Phone) {
                go { sendFullSceneNow(host.currentScene(), lastAppliedRev, nextGesture.get(), true, allowWithoutControl = true) }
            }
        }
    }

    private fun handleWelcome(json: JSONObject) {
        if (isComputer) throw LiveFailure(LiveProblem.Damaged)
        val remoteProjectId = json.optString("projectId")
        if (!SafePeerId.matches(remoteProjectId)) throw LiveFailure(LiveProblem.Damaged)
        if (projectId.isNotEmpty() && projectId != remoteProjectId) {
            channel.send(LiveFrames.Leave, ByteArray(0))
            return finish(LiveEndReason.PeerLeft)
        }
        projectId = remoteProjectId
        title = json.optString("title").take(200)
        holder = runCatching { LiveHolder.valueOf(json.optString("holder")) }.getOrDefault(LiveHolder.Phone)
        controlSeq = json.optLong("controlSeq", 1L).coerceAtLeast(1L)
        val serverRev = json.optLong("revision", 0L).coerceAtLeast(0L)
        val remoteResumed = json.optBoolean("resumed", false)
        val arr = json.optJSONArray("media") ?: JSONArray()
        if (arr.length() > LiveLinkMaxMediaCount) throw LiveFailure(LiveProblem.Damaged)
        if (remoteResumed) whileHashing { indexSceneMedia(host.currentScene()) }
        val missing = ArrayList<String>()
        var totalMissing = 0L
        var totalAll = 0L
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: throw LiveFailure(LiveProblem.Damaged)
            val item = LiveMediaItem.read(obj)
            totalAll += item.size
            if (totalAll > LiveLinkMaxTotalMediaBytes) throw LiveFailure(LiveProblem.NoSpace)
            mediaIndex.markPeerHas(item.hash)
            if (mediaIndex.localUri(item.hash) != null) continue
            val localFile = mediaDir.child(liveMediaFileName(item.hash, item.name))
            val have = localFile.isFile && localFile.length() == item.size &&
                runCatching { whileHashing { sha256File(localFile).first == item.hash } }.getOrDefault(false)
            if (have) {
                mediaIndex.registerLocal(localFile.toURI().toString(), item)
            } else if (missing.none { it == item.hash }) {
                missing += item.hash
                totalMissing += item.size
            }
        }
        mediaDoneBytes = 0L
        mediaTotalBytes = totalMissing
        mediaCurrentName = ""
        if (remoteResumed) {
            mediaReady = true
            if (serverRev > lastAppliedRev) hasInitialScene = false else go(inOrder) { sendEditNow(host.currentScene()) }
        } else {
            lastAppliedRev = serverRev
            activeRev.set(serverRev)
        }
        emitState()
        channel.send(LiveFrames.MediaWant, JSONObject().put("hashes", JSONArray(missing)))
    }

    private fun handleMediaWant(json: JSONObject) {
        if (!isComputer || wantAnswered) throw LiveFailure(LiveProblem.Damaged)
        wantAnswered = true
        val arr = json.optJSONArray("hashes") ?: throw LiveFailure(LiveProblem.Damaged)
        if (arr.length() > LiveLinkMaxMediaCount) throw LiveFailure(LiveProblem.Damaged)
        val wanted = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val hash = arr.optString(i).lowercase()
            if (!HexHash.matches(hash)) throw LiveFailure(LiveProblem.Damaged)
            wanted += hash
        }
        val byHash = serverMediaList.associateBy { it.hash }
        val needed = wanted.mapNotNull { byHash[it] }
        serverMediaList.forEach { if (it.hash !in wanted) mediaIndex.markPeerHas(it.hash) }
        go {
            sendMutex.withLock {
                var done = 0L
                val total = needed.sumOf { it.size }
                mediaTotalBytes = total
                for (item in needed) {
                    val uri = mediaIndex.localUri(item.hash) ?: continue
                    mediaCurrentName = item.name
                    emitState()
                    uploadMediaLocked(item, uri) { sent ->
                        mediaDoneBytes = done + sent
                        emitState()
                    }
                    done += item.size
                    mediaDoneBytes = done
                }
                mediaReady = true
                channel.send(LiveFrames.MediaReady, ByteArray(0))
                if (!initialSent) {
                    initialSent = true
                    val scene = host.currentScene()
                    val rev = activeRev.get()
                    sendFullSceneLocked(scene, rev, 0L, true, controlSeq)
                }
                emitState()
            }
        }
    }

    private fun handleMediaOffer(json: JSONObject) {
        val item = LiveMediaItem.read(json)
        if (receivingMedia != null || discardLeft >= 0L) throw LiveFailure(LiveProblem.Damaged)
        if (isComputer && holder != LiveHolder.Phone) {
            discardLeft = item.size
            channel.send(LiveFrames.EditRefused, refusalJson())
            return
        }
        peerMediaBytes += item.size
        if (++peerMediaCount > LiveLinkMaxMediaCount || peerMediaBytes > LiveLinkMaxTotalMediaBytes) throw LiveFailure(LiveProblem.NoSpace)
        val dir = mediaDir.apply { mkdirs() }
        val free = freeSpace(dir)
        val needed = item.size + MediaSpareRoom
        if (free in 1 until needed) {
            channel.send(LiveFrames.Fail, JSONObject().put("problem", LiveProblem.NoSpace.name))
            throw LiveFailure(LiveProblem.NoSpace)
        }
        val target = dir.child(liveMediaFileName(item.hash, item.name))
        if (target.isFile && target.length() == item.size && runCatching { sha256File(target).first == item.hash }.getOrDefault(false)) {
            mediaIndex.registerLocal(target.toURI().toString(), item)
            mediaIndex.markPeerHas(item.hash)
        }
        val temp = dir.child("part-${UUID.randomUUID()}.tmp")
        mediaCurrentName = item.name
        val out = temp.outputStream().buffered(LiveLinkChunkBytes)
        receivingMedia = IncomingMedia(item, temp, out, MessageDigest.getInstance("SHA-256"))
    }

    private fun handleMediaChunk(bytes: ByteArray) {
        if (discardLeft >= 0L) {
            discardLeft -= bytes.size
            if (discardLeft < 0L) throw LiveFailure(LiveProblem.Damaged)
            return
        }
        val inc = receivingMedia ?: throw LiveFailure(LiveProblem.Damaged)
        inc.received += bytes.size
        if (inc.received > inc.item.size) {
            inc.abort()
            receivingMedia = null
            throw LiveFailure(LiveProblem.Damaged)
        }
        inc.digest.update(bytes)
        inc.out.write(bytes)
        mediaDoneBytes += bytes.size
        emitState()
    }

    private fun handleMediaEnd(expectedDigest: ByteArray) {
        if (discardLeft >= 0L) {
            discardLeft = -1L
            return
        }
        val inc = receivingMedia ?: throw LiveFailure(LiveProblem.Damaged)
        receivingMedia = null
        try {
            inc.out.flush()
            inc.out.close()
            if (inc.received != inc.item.size || !MessageDigest.isEqual(inc.digest.digest(), expectedDigest)) {
                inc.temp.delete()
                throw LiveFailure(LiveProblem.Damaged)
            }
            val actualHash = expectedDigest.toHex()
            if (actualHash != inc.item.hash) {
                inc.temp.delete()
                throw LiveFailure(LiveProblem.Damaged)
            }
            val target = mediaDir.child(liveMediaFileName(inc.item.hash, inc.item.name))
            replaceAtomically(inc.temp, target)
            mediaIndex.registerLocal(target.toURI().toString(), inc.item)
            mediaIndex.markPeerHas(inc.item.hash)
            go { channel.send(LiveFrames.MediaSaved, JSONObject().put("hash", inc.item.hash)) }
        } catch (e: LiveFailure) {
            inc.abort()
            throw e
        } catch (e: Exception) {
            inc.abort()
            throw LiveFailure(LiveProblem.Failed, e.message)
        }
    }

    private fun handleMediaSaved(json: JSONObject) {
        val hash = json.optString("hash").lowercase()
        if (!HexHash.matches(hash)) throw LiveFailure(LiveProblem.Damaged)
        mediaIndex.markPeerHas(hash)
        synchronized(waiterLock) { mediaWaiters.remove(hash) }?.complete(true)
    }

    private fun handleMediaReady() {
        mediaReady = true
        emitState()
    }

    private fun handleSceneFull(json: JSONObject) {
        val rev = json.optLong("rev", -1L)
        val gestureId = json.optLong("gestureId", 0L)
        val finalEdit = json.optBoolean("final", true)
        val msgControlSeq = json.optLong("controlSeq", 0L)
        val xml = json.optString("xml")
        if (rev < 0L || xml.isEmpty()) throw LiveFailure(LiveProblem.Damaged)
        applyIncomingSceneXml(rev, gestureId, finalEdit, msgControlSeq, xml)
    }

    private fun handleSceneBegin(json: JSONObject) {
        if (receivingScene != null) throw LiveFailure(LiveProblem.Damaged)
        val size = try { json.getInt("size") } catch (_: Exception) { throw LiveFailure(LiveProblem.Damaged) }
        if (size !in 1..LiveLinkMaxSceneBytes) throw LiveFailure(LiveProblem.Damaged)
        val rev = json.optLong("rev", -1L)
        if (rev < 0L) throw LiveFailure(LiveProblem.Damaged)
        receivingScene = IncomingScene(
            rev = rev,
            gestureId = json.optLong("gestureId", 0L),
            finalEdit = json.optBoolean("final", true),
            controlSeq = json.optLong("controlSeq", 0L),
            expectedSize = size,
            out = java.io.ByteArrayOutputStream(minOf(size, LiveLinkChunkBytes * 2)),
            digest = MessageDigest.getInstance("SHA-256"),
        )
    }

    private fun handleSceneChunk(bytes: ByteArray) {
        val inc = receivingScene ?: throw LiveFailure(LiveProblem.Damaged)
        if (inc.out.size() + bytes.size > inc.expectedSize) {
            receivingScene = null
            throw LiveFailure(LiveProblem.Damaged)
        }
        inc.digest.update(bytes)
        inc.out.write(bytes)
    }

    private fun handleSceneEnd(expectedDigest: ByteArray) {
        val inc = receivingScene ?: throw LiveFailure(LiveProblem.Damaged)
        receivingScene = null
        if (inc.out.size() != inc.expectedSize || !MessageDigest.isEqual(inc.digest.digest(), expectedDigest)) {
            throw LiveFailure(LiveProblem.Damaged)
        }
        val xml = inc.out.toByteArray().toString(Charsets.UTF_8)
        applyIncomingSceneXml(inc.rev, inc.gestureId, inc.finalEdit, inc.controlSeq, xml)
    }

    private fun handleScenePatch(json: JSONObject) {
        val patch = ScenePatchData.parse(json)
        if (!acceptsPeerEdit(patch.controlSeq)) {
            if (isComputer) channel.send(LiveFrames.EditRefused, refusalJson())
            return
        }
        val base = lastSyncedWireScene
        if (base == null || patch.baseRev != lastSyncedRev) {
            channel.send(LiveFrames.Resync, JSONObject().put("revision", lastAppliedRev))
            return
        }
        val patchedWire = applyScenePatch(base, patch)
        acceptVerifiedWireScene(patch.rev, patch.gestureId, patch.finalEdit, patchedWire)
    }

    private fun applyIncomingSceneXml(rev: Long, gestureId: Long, finalEdit: Boolean, msgControlSeq: Long, xml: String) {
        val initialPhoneSync = !isComputer && !hasInitialScene
        if (!initialPhoneSync && !acceptsPeerEdit(msgControlSeq)) {
            if (isComputer) channel.send(LiveFrames.EditRefused, refusalJson())
            return
        }
        val wireScene = parseValidatedScene(xml)
        hasInitialScene = true
        acceptVerifiedWireScene(rev, gestureId, finalEdit, wireScene)
    }

    private fun acceptVerifiedWireScene(rev: Long, gestureId: Long, finalEdit: Boolean, wireScene: Scene) {
        val localScene = mediaIndex.fromWireScene(wireScene)
        lastSyncedWireScene = wireScene
        lastSyncedRev = rev
        lastAppliedRev = rev
        activeRev.set(maxOf(activeRev.get(), rev))
        title = localScene.title
        host.applyRemoteScene(localScene, gestureId, finalEdit, rev)
        channel.send(LiveFrames.SceneAck, JSONObject().put("rev", rev))
        emitState()
    }

    private fun acceptsPeerEdit(msgControlSeq: Long): Boolean {
        return if (isComputer) {
            holder == LiveHolder.Phone && msgControlSeq == controlSeq
        } else {
            holder == LiveHolder.Computer
        }
    }

    private fun handleSceneAck(json: JSONObject) {
        val rev = json.optLong("rev", -1L)
        if (rev < 0L) throw LiveFailure(LiveProblem.Damaged)
        if (rev > lastAckedRev) lastAckedRev = rev
        synchronized(waiterLock) {
            val done = ackWaiters.keys.filter { it <= rev }
            done.forEach { ackWaiters.remove(it)?.complete(true) }
        }
    }

    private fun handleResync() {
        go {
            sendMutex.withLock {
                if (isComputer || holdsControl()) {
                    sendFullSceneLocked(host.currentScene(), activeRev.get(), 0L, true, controlSeq)
                }
            }
        }
    }

    private fun handleControlGive(json: JSONObject) {
        val fromSeq = json.optLong("controlSeq", controlSeq)
        if (!isComputer) return
        if (holder != LiveHolder.Phone || fromSeq != controlSeq) return
        holder = LiveHolder.Computer
        controlSeq += 1
        channel.send(LiveFrames.ControlState, controlJson())
        emitState()
    }

    private fun handleControlTake() {
        if (!isComputer) return
        if (holder == LiveHolder.Phone) {
            channel.send(LiveFrames.ControlState, controlJson())
            return
        }
        go { giveControl() }
    }

    private fun handleControlState(json: JSONObject) {
        if (isComputer) return
        val nextHolder = runCatching { LiveHolder.valueOf(json.optString("holder")) }.getOrNull() ?: throw LiveFailure(LiveProblem.Damaged)
        val nextSeq = json.optLong("controlSeq", 0L)
        if (nextSeq < controlSeq) return
        holder = nextHolder
        controlSeq = nextSeq
        if (!holdsControl()) {
            debounceJob?.cancel()
            outbox.clear()
            forgetUnconfirmed()
        }
        emitState()
    }

    private fun forgetUnconfirmed() {
        if (lastSyncedRev > maxOf(lastAckedRev, lastAppliedRev)) lastSyncedRev = -1L
    }

    private fun handleEditRefused(json: JSONObject) {
        val nextHolder = runCatching { LiveHolder.valueOf(json.optString("holder")) }.getOrNull() ?: holder
        val nextSeq = json.optLong("controlSeq", controlSeq)
        val rev = json.optLong("rev", lastAppliedRev)
        if (nextSeq >= controlSeq) {
            holder = nextHolder
            controlSeq = nextSeq
        }
        if (!holdsControl()) {
            debounceJob?.cancel()
            outbox.clear()
            synchronized(waiterLock) { mediaWaiters.values.forEach { it.complete(false) } }
        }
        forgetUnconfirmed()
        host.onEditRefused(rev, holder, controlSeq)
        emitState()
    }

    private fun controlJson(): JSONObject = JSONObject().put("holder", holder.name).put("controlSeq", controlSeq)

    private fun refusalJson(): JSONObject = JSONObject().put("rev", lastAppliedRev).put("holder", holder.name).put("controlSeq", controlSeq)

    fun offerLocalEdit(scene: Scene, gestureId: Long, finalEdit: Boolean) {
        if (closed || !holdsControl()) return
        val ready = outbox.offer(scene, gestureId, finalEdit, now())
        if (ready != null) {
            debounceJob?.cancel()
            go(inOrder) { sendEditLocked(ready, allowWithoutControl = false) }
        } else {
            scheduleDebounce()
        }
    }

    private fun scheduleDebounce() {
        if (debounceJob?.isActive == true) return
        val waitMs = outbox.remainingDelayMs(now())
        if (waitMs < 0L) return
        debounceJob = go(inOrder) {
            delay(waitMs)
            val item = outbox.flush(now(), forceFinal = false) ?: return@go
            withContext(NonCancellable) { sendEditLocked(item, allowWithoutControl = false) }
        }
    }

    suspend fun flushPending() {
        withContext(inOrder) {
            debounceJob?.cancel()
            outbox.flush(now(), forceFinal = true)?.let { sendEditLocked(it, allowWithoutControl = false) }
        }
    }

    suspend fun sendEditNow(scene: Scene, gestureId: Long = nextGesture.getAndIncrement(), finalEdit: Boolean = true, allowWithoutControl: Boolean = false) {
        if (closed) return
        if (!allowWithoutControl && !holdsControl()) return
        sendEditLocked(LiveOutgoingEdit(scene, gestureId, finalEdit), allowWithoutControl)
    }

    private suspend fun sendEditLocked(edit: LiveOutgoingEdit, allowWithoutControl: Boolean) {
        sendMutex.withLock {
            if (closed) return
            if (!allowWithoutControl && !holdsControl()) return
            val seq = controlSeq
            val mediaItems = indexSceneMedia(edit.scene)
            for (item in mediaItems) {
                if (!mediaIndex.peerHasHash(item.hash)) {
                    val uri = mediaIndex.localUri(item.hash) ?: continue
                    if (!uploadMediaLocked(item, uri) {}) return
                }
            }
            val rev = activeRev.incrementAndGet()
            val wireScene = mediaIndex.toWireScene(edit.scene)
            val wireXml = wireScene.toXml()
            val wireBytes = wireXml.toByteArray(Charsets.UTF_8)
            val prev = lastSyncedWireScene
            val prevRev = lastSyncedRev
            if (prev != null && prevRev >= 0L && wireBytes.size > LiveLinkSmallSceneBytes) {
                val patch = computeScenePatch(prev, prevRev, wireScene, rev, edit.gestureId, edit.finalEdit, seq)
                val patchBytes = patch.toJson().toString().toByteArray(Charsets.UTF_8)
                if (patchBytes.size < wireBytes.size && patchBytes.size <= LiveLinkMaxChunkFrame) {
                    channel.send(LiveFrames.ScenePatch, patchBytes)
                    lastSyncedWireScene = wireScene
                    lastSyncedRev = rev
                    emitState()
                    return
                }
            }
            sendXmlLocked(wireXml, wireBytes, rev, edit.gestureId, edit.finalEdit, seq)
            lastSyncedWireScene = wireScene
            lastSyncedRev = rev
            emitState()
        }
    }

    private suspend fun sendFullSceneNow(scene: Scene, rev: Long, gestureId: Long, finalEdit: Boolean, allowWithoutControl: Boolean) {
        sendMutex.withLock {
            if (closed) return
            if (!allowWithoutControl && !holdsControl()) return
            sendFullSceneLocked(scene, rev, gestureId, finalEdit, controlSeq)
        }
    }

    private fun sendFullSceneLocked(scene: Scene, rev: Long, gestureId: Long, finalEdit: Boolean, seq: Long) {
        val wireScene = mediaIndex.toWireScene(scene)
        val wireXml = wireScene.toXml()
        val wireBytes = wireXml.toByteArray(Charsets.UTF_8)
        sendXmlLocked(wireXml, wireBytes, rev, gestureId, finalEdit, seq)
        lastSyncedWireScene = wireScene
        lastSyncedRev = rev
    }

    private fun sendXmlLocked(wireXml: String, wireBytes: ByteArray, rev: Long, gestureId: Long, finalEdit: Boolean, seq: Long) {
        if (wireBytes.size <= LiveLinkMaxChunkFrame) {
            val payload = JSONObject()
                .put("rev", rev)
                .put("gestureId", gestureId)
                .put("final", finalEdit)
                .put("controlSeq", seq)
                .put("xml", wireXml)
            channel.send(LiveFrames.SceneFull, payload)
            return
        }
        val digest = MessageDigest.getInstance("SHA-256")
        channel.send(
            LiveFrames.SceneBegin,
            JSONObject()
                .put("rev", rev)
                .put("gestureId", gestureId)
                .put("final", finalEdit)
                .put("controlSeq", seq)
                .put("size", wireBytes.size),
        )
        var offset = 0
        while (offset < wireBytes.size) {
            val len = minOf(LiveLinkChunkBytes, wireBytes.size - offset)
            digest.update(wireBytes, offset, len)
            channel.send(LiveFrames.SceneChunk, wireBytes, offset, len)
            offset += len
        }
        channel.send(LiveFrames.SceneEnd, digest.digest())
    }

    private suspend fun uploadMediaLocked(item: LiveMediaItem, uri: String, onProgress: (Long) -> Unit): Boolean {
        val waiter = CompletableDeferred<Boolean>()
        synchronized(waiterLock) { mediaWaiters[item.hash] = waiter }
        try {
            withContext(Dispatchers.IO) {
                channel.send(LiveFrames.MediaOffer, item.json())
                val digest = MessageDigest.getInstance("SHA-256")
                val input = host.openMedia(uri) ?: throw LiveFailure(LiveProblem.Failed, item.name)
                input.use { stream ->
                    val buffer = ByteArray(LiveLinkChunkBytes)
                    var sent = 0L
                    while (true) {
                        ensureActive()
                        val n = stream.read(buffer)
                        if (n < 0) break
                        sent += n
                        if (sent > item.size || sent > LiveLinkMaxMediaBytes) throw LiveFailure(LiveProblem.Damaged)
                        digest.update(buffer, 0, n)
                        channel.send(LiveFrames.MediaChunk, buffer, 0, n)
                        onProgress(sent)
                    }
                    if (sent != item.size) throw LiveFailure(LiveProblem.Damaged)
                }
                channel.send(LiveFrames.MediaEnd, digest.digest())
            }
            return withTimeoutOrNull(30_000L) { waiter.await() } ?: throw LiveFailure(LiveProblem.Lost)
        } finally {
            synchronized(waiterLock) { mediaWaiters.remove(item.hash) }
        }
    }

    private fun indexSceneMedia(scene: Scene): List<LiveMediaItem> {
        val decls = scene.media.associateBy { it.uri }
        val uris = (scene.media.map { it.uri } + scene.node.mediaUris()).distinct()
        val items = ArrayList<LiveMediaItem>()
        for (uri in uris) {
            if (uri.isBlank() || uri.startsWith(MediaAccess.BLOCKED) || uri.startsWith(LiveLinkMediaScheme)) continue
            val item = runCatching { mediaIndex.indexMedia(uri, decls[uri], host::openMedia) }.getOrNull() ?: continue
            items += item
        }
        lastSentMediaCount = items.size
        return items
    }

    suspend fun giveControl() {
        if (closed || !holdsControl()) return
        flushPending()
        if (isComputer) {
            val sent = sendMutex.withLock { lastSyncedRev }
            withTimeoutOrNull(5_000L) { while (!closed && sent > maxOf(lastAckedRev, lastAppliedRev)) delay(20) }
            sendMutex.withLock {
                if (closed || holder != LiveHolder.Computer) return
                holder = LiveHolder.Phone
                controlSeq += 1
                channel.send(LiveFrames.ControlState, controlJson())
                emitState()
            }
        } else {
            runCatching { sendMutex.withLock { channel.send(LiveFrames.ControlGive, controlJson()) } }
        }
    }

    suspend fun takeControl() {
        if (closed || holdsControl()) return
        if (isComputer) {
            sendMutex.withLock {
                if (closed || holder == LiveHolder.Computer) return
                holder = LiveHolder.Computer
                controlSeq += 1
                channel.send(LiveFrames.ControlState, controlJson())
                emitState()
            }
        } else {
            runCatching { channel.send(LiveFrames.ControlTake, ByteArray(0)) }
        }
    }

    fun leave() {
        if (closed) return
        go {
            if (holdsControl()) runCatching { flushPending() }
            runCatching { sendMutex.withLock { if (!closed) channel.send(LiveFrames.Leave, ByteArray(0)) } }
            finish(LiveEndReason.LocalLeft)
        }
    }

    val isClosed: Boolean get() = closed

    fun drop() = finish(LiveEndReason.Lost(canReconnect = false))

    fun forceStop(reason: LiveEndReason = LiveEndReason.Removed) {
        if (closed) return
        thread(isDaemon = true) { runCatching { channel.send(LiveFrames.Leave, ByteArray(0)) } }.join(500)
        finish(reason)
    }

    private fun finish(reason: LiveEndReason) {
        if (closed) return
        closed = true
        debounceJob?.cancel()
        receivingMedia?.abort()
        receivingMedia = null
        receivingScene = null
        synchronized(waiterLock) {
            mediaWaiters.values.forEach { it.complete(false) }
            mediaWaiters.clear()
            ackWaiters.values.forEach { it.complete(false) }
            ackWaiters.clear()
        }
        channel.close()
        scope.cancel()
        host.onEnded(reason)
    }

    override fun close() {
        finish(LiveEndReason.LocalLeft)
    }
}
