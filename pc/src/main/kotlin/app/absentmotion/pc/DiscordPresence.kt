package app.absentmotion.pc

import app.absentmotion.R
import app.absentmotion.desk.Strings
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.AsynchronousFileChannel
import java.nio.channels.Channels
import java.nio.channels.SocketChannel
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.UUID

class DiscordLink(val input: InputStream, val output: OutputStream, val close: () -> Unit)

class DiscordClient(
    private val appId: String,
    private val details: String,
    private val connect: () -> DiscordLink?,
    private val retryMillis: Long = 30_000,
    private val pid: Long = ProcessHandle.current().pid(),
    private val startedAt: Long = System.currentTimeMillis() / 1000,
) {
    @Volatile private var running = false
    @Volatile private var link: DiscordLink? = null
    private val runId = java.util.concurrent.atomic.AtomicLong()
    private var thread: Thread? = null

    val active get() = running

    @Synchronized
    fun start() {
        if (running || !validId(appId)) return
        running = true
        val myRun = runId.incrementAndGet()
        thread = Thread({ loop(myRun) }, "discord-presence").apply { isDaemon = true; start() }
    }

    @Synchronized
    fun stop() {
        if (!running) return
        running = false
        runId.incrementAndGet()
        val current = link
        val worker = thread
        thread = null
        Thread({
            runCatching { if (current != null) frame(current.output, 1, activity(null)) }
            runCatching { current?.close?.invoke() }
            worker?.interrupt()
        }, "discord-presence-stop").apply { isDaemon = true; start() }
    }

    private fun isCurrent(myRun: Long) = running && runId.get() == myRun

    private fun loop(myRun: Long) {
        while (isCurrent(myRun)) {
            val opened = runCatching { connect() }.getOrNull()
            if (opened == null) { pause(myRun); continue }
            if (!isCurrent(myRun)) { runCatching { opened.close() }; return }
            link = opened
            runCatching { session(opened, myRun) }
            runCatching { opened.close() }
            if (link === opened) link = null
            if (isCurrent(myRun)) pause(myRun)
        }
    }

    private fun pause(myRun: Long) {
        if (!isCurrent(myRun)) return
        try { Thread.sleep(retryMillis) } catch (_: InterruptedException) {}
    }

    private fun session(opened: DiscordLink, myRun: Long) {
        frame(opened.output, 0, "{\"v\":1,\"client_id\":\"$appId\"}")
        var ready = false
        while (isCurrent(myRun)) {
            val (op, _) = read(opened.input)
            when (op) {
                2 -> return
                3 -> frame(opened.output, 4, "{}")
                1 -> if (!ready) { ready = true; frame(opened.output, 1, activity(true)) }
            }
        }
    }

    private fun activity(show: Boolean?): String {
        val body = if (show == true) "{\"type\":0,\"details\":${org.json.JSONObject.quote(details)},\"timestamps\":{\"start\":$startedAt},\"assets\":{\"large_image\":\"logo\",\"large_text\":\"Open Motion Native\"}}" else "null"
        return "{\"cmd\":\"SET_ACTIVITY\",\"args\":{\"pid\":$pid,\"activity\":$body},\"nonce\":\"${UUID.randomUUID()}\"}"
    }

    companion object {
        fun validId(id: String) = id.length in 17..20 && id.all { it.isDigit() }

        fun frame(out: OutputStream, op: Int, json: String) {
            val data = json.toByteArray(Charsets.UTF_8)
            val buffer = ByteBuffer.allocate(8 + data.size).order(ByteOrder.LITTLE_ENDIAN)
            buffer.putInt(op).putInt(data.size).put(data)
            out.write(buffer.array())
            out.flush()
        }

        fun read(input: InputStream): Pair<Int, String> {
            val head = input.readNBytes(8)
            if (head.size < 8) throw java.io.EOFException()
            val buffer = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
            val op = buffer.getInt()
            val length = buffer.getInt()
            if (length < 0 || length > 1 shl 20) throw java.io.IOException()
            val body = input.readNBytes(length)
            if (body.size < length) throw java.io.EOFException()
            return op to String(body, Charsets.UTF_8)
        }

        fun socketFolders(env: Map<String, String?> = System.getenv()): List<String> {
            val runtime = env["XDG_RUNTIME_DIR"]
            return buildList {
                if (runtime != null) { add(runtime); add("$runtime/app/com.discordapp.Discord"); add("$runtime/snap.discord") }
                listOf("TMPDIR", "TMP", "TEMP").forEach { key -> env[key]?.let { add(it) } }
                add("/tmp")
            }.distinct()
        }

        fun unixLink(folders: List<String>): DiscordLink? {
            for (folder in folders) for (n in 0..9) {
                val file = File(folder, "discord-ipc-$n")
                if (!file.exists()) continue
                val channel = runCatching {
                    SocketChannel.open(StandardProtocolFamily.UNIX).also { c ->
                        runCatching { c.connect(UnixDomainSocketAddress.of(file.toPath())) }.onFailure { c.close(); throw it }
                    }
                }.getOrNull() ?: continue
                return DiscordLink(Channels.newInputStream(channel), Channels.newOutputStream(channel)) { channel.close() }
            }
            return null
        }

        fun pipeLink(prefix: String = "\\\\.\\pipe\\discord-ipc-"): DiscordLink? {
            for (n in 0..9) {
                val pipe = runCatching { AsynchronousFileChannel.open(Path.of(prefix + n), StandardOpenOption.READ, StandardOpenOption.WRITE) }.getOrNull() ?: continue
                val input = object : InputStream() {
                    override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 1) -1 else one[0].toInt() and 0xff }
                    override fun read(b: ByteArray, off: Int, len: Int): Int = if (len == 0) 0 else pipe.read(ByteBuffer.wrap(b, off, len), 0).get()
                }
                val output = object : OutputStream() {
                    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
                    override fun write(b: ByteArray, off: Int, len: Int) { val data = ByteBuffer.wrap(b, off, len); while (data.hasRemaining()) pipe.write(data, 0).get() }
                }
                return DiscordLink(input, output) { pipe.close() }
            }
            return null
        }

        fun systemLink(): DiscordLink? = if (System.getProperty("os.name").lowercase().contains("win")) pipeLink() else unixLink(socketFolders())
    }
}

object DiscordPresence {
    const val APP_ID = "1577617448906133574"

    private var client: DiscordClient? = null

    @Synchronized
    fun enable(on: Boolean) {
        client?.stop()
        client = null
        if (on) client = DiscordClient(APP_ID, Strings.get(R.string.discord_editing_video), DiscordClient::systemLink).also { it.start() }
    }
}
