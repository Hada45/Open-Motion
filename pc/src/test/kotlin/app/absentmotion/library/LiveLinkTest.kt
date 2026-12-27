package app.absentmotion.library

import app.absentmotion.editor.EditHistory
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.storedMediaUris
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.net.InetAddress
import java.net.Socket
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class LiveLinkTest {
    @get:Rule val tmp = TemporaryFolder()

    private val loopback = { listOf("127.0.0.1") }

    private fun simpleScene(title: String = "Demo", label: String = "Box", x: Int = 100): Scene =
        Scene.parse(
            """<scene title="$title" width="640" height="480" fps="30" totalTime="2000" bgcolor="#ff000000">""" +
                """<shape id="1" label="$label" startTime="0" endTime="2000" s=".rect">""" +
                """<transform><location value="$x.0,200.0,0.0"/></transform></shape></scene>""",
        )

    private fun largeScene(layerCount: Int = 350, modifiedLabel: String = "Layer 1"): Scene {
        val layers = buildString {
            for (i in 1..layerCount) {
                val label = if (i == 1) modifiedLabel else "Layer $i " + "x".repeat(120)
                append("""<shape id="$i" label="$label" startTime="0" endTime="2000" s=".rect">""")
                append("""<transform><location value="${i * 2}.0,200.0,0.0"/><scale value="1.0,1.0"/></transform></shape>""")
            }
        }
        return Scene.parse("""<scene title="Large" width="1080" height="1080" fps="30" totalTime="2000" bgcolor="#ff000000">$layers</scene>""")
    }

    private fun newServer(
        paired: PairedDevices,
        lifetimeMs: () -> Long = { LiveLinkDefaultDurationMs },
        now: () -> Long = System::currentTimeMillis,
        limiter: LiveAttemptLimiter = LiveAttemptLimiter(),
    ) = LiveLinkServer(
        serverId = "pc-1",
        name = "Test Mac",
        pairedDevices = paired,
        lifetimeMs = lifetimeMs,
        wifi = "Studio WiFi",
        hosts = loopback,
        now = now,
        preferredPort = 0,
        bind = InetAddress.getLoopbackAddress(),
        limiter = limiter,
    )

    private fun problemOf(block: suspend () -> Unit): LiveProblem? = try {
        runBlocking { withTimeout(15_000) { block() } }
        null
    } catch (e: LiveFailure) {
        e.problem
    }

    private class FakeHost(
        initial: Scene,
        private val openFn: (String) -> InputStream? = { uri ->
            runCatching { if (uri.startsWith("file:")) File(URI(uri)).inputStream() else null }.getOrNull()
        },
        val onApply: (Scene, Long, Boolean, Long) -> Unit = { _, _, _, _ -> },
        val onStateFn: (LiveSessionState) -> Unit = {},
        val onRefusedFn: (Long, LiveHolder, Long) -> Unit = { _, _, _ -> },
        val onEndFn: (LiveEndReason) -> Unit = {},
    ) : LiveSessionHost {
        val current = AtomicReference(initial)
        val states = CopyOnWriteArrayList<LiveSessionState>()
        val ended = CompletableDeferred<LiveEndReason>()
        val refused = CompletableDeferred<Triple<Long, LiveHolder, Long>>()
        val appliedEvents = CopyOnWriteArrayList<Pair<Scene, Long>>()

        override fun currentScene(): Scene = current.get()
        override fun openMedia(uri: String): InputStream? = openFn(uri)
        override fun applyRemoteScene(scene: Scene, gestureKey: Long, commit: Boolean, revision: Long) {
            current.set(scene)
            appliedEvents += scene to revision
            onApply(scene, gestureKey, commit, revision)
        }
        override fun onState(state: LiveSessionState) {
            states += state
            onStateFn(state)
        }
        override fun onEditRefused(revision: Long, holder: LiveHolder, controlSeq: Long) {
            refused.complete(Triple(revision, holder, controlSeq))
            onRefusedFn(revision, holder, controlSeq)
        }
        override fun onEnded(reason: LiveEndReason) {
            ended.complete(reason)
            onEndFn(reason)
        }
    }

    private fun pairSessions(
        server: LiveLinkServer,
        pcHost: FakeHost,
        phoneHost: FakeHost,
        pcMediaDir: File,
        phoneMediaDir: File,
        useTyped: Boolean = false,
        initialRev: Long = 0L,
        pcMediaIndex: LiveMediaIndex = LiveMediaIndex(),
        phoneMediaIndex: LiveMediaIndex = LiveMediaIndex(),
    ): Pair<LiveSession, LiveSession> = runBlocking {
        val code = server.issuePairCode()
        val accepted = async(Dispatchers.IO) { server.accept() }
        val clientAuth = withTimeout(15_000) {
            if (useTyped) {
                val parsed = LivePairCode.parseTyped(code.typedText())!!
                liveConnectPair(listOf(parsed.host), parsed.port, parsed.key, "phone-1", "Test Phone")
            } else {
                liveConnectPair(code.hosts, code.port, code.key, "phone-1", "Test Phone", version = code.version, expiresAt = code.expires)
            }
        }
        val serverAuth = accepted.await()
        assertTrue(clientAuth.paired && serverAuth.paired)
        assertArrayEquals(clientAuth.device.key, serverAuth.device.key)
        val pcSession = LiveSession(
            channel = serverAuth.channel,
            isComputer = true,
            myId = "pc-1",
            myName = "Test Mac",
            peerId = serverAuth.device.id,
            peerName = serverAuth.device.name,
            initialProjectId = "p1",
            initialTitle = pcHost.currentScene().title,
            mediaDir = pcMediaDir,
            host = pcHost,
            initialRevision = initialRev,
            mediaIndex = pcMediaIndex,
            heartbeatMs = 20_000L,
            readTimeoutMs = 30_000,
        )
        val phoneSession = LiveSession(
            channel = clientAuth.channel,
            isComputer = false,
            myId = "phone-1",
            myName = "Test Phone",
            peerId = clientAuth.device.id,
            peerName = clientAuth.device.name,
            initialProjectId = "",
            initialTitle = "",
            mediaDir = phoneMediaDir,
            host = phoneHost,
            mediaIndex = phoneMediaIndex,
            heartbeatMs = 20_000L,
            readTimeoutMs = 30_000,
        )
        pcSession.start()
        phoneSession.start()
        waitFor { phoneHost.appliedEvents.isNotEmpty() && phoneSession.mediaReady && pcSession.mediaReady }
        pcSession to phoneSession
    }

    private fun waitFor(timeoutMs: Long = 10_000L, check: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (check()) return
            Thread.sleep(15)
        }
        assertTrue("Timed out waiting for condition", check())
    }

    @Test fun qrAndTypedCodesRoundTripAndRejectBadInputs() {
        val key = ByteArray(32) { (it + 3).toByte() }
        val secret = ByteArray(6) { (it * 17).toByte() }
        val code = LivePairCode(listOf("192.168.1.42", "10.0.0.7"), 47821, "Jo's Mac", "pc-abc", key, secret, 1_900_000_000_000L, "HomeWiFi")
        val qr = LivePairCode.parseQr(code.qrText())!!
        assertEquals(listOf("192.168.1.42", "10.0.0.7"), qr.hosts)
        assertEquals(47821, qr.port)
        assertEquals("Jo's Mac", qr.name)
        assertEquals("pc-abc", qr.serverId)
        assertArrayEquals(key, qr.key)
        assertEquals("HomeWiFi", qr.wifi)

        val typedText = code.typedText()
        assertEquals(23, typedText.length)
        val parsed = LivePairCode.parseTyped(typedText.lowercase().replace("-", " "))!!
        assertEquals("192.168.1.42", parsed.host)
        assertEquals(47821, parsed.port)
        assertEquals(32, parsed.key.size)

        assertNull(LivePairCode.parseQr("absentmotion-send:1?h=192.168.1.1&p=1&k=AA"))
        assertNull(LivePairCode.parseQr(code.qrText().replace("192.168.1.42,10.0.0.7", "8.8.8.8")))
        assertNull(LivePairCode.parseQr(code.qrText().replace("pc-abc", "../evil")))
        assertNull(LivePairCode.parseTyped("BAD-CODE"))
        assertNull(LivePairCode.parseTyped("00000-00000-00000-00000"))

        val publicCode = LivePairCode(listOf("8.8.8.8"), 47821, "Bad", "pc-1", key, secret, Long.MAX_VALUE)
        assertEquals("", publicCode.typedText())
        assertEquals(LiveProblem.Unreachable, problemOf { liveConnectPair(listOf("8.8.8.8"), 47821, key, "phone-1", "Phone") })
    }

    @Test fun pairByQrCodeAndReconnectWithStoredKey() {
        val paired = PairedDevices(tmp.newFile("peers.json"))
        newServer(paired).use { server ->
            val code = server.issuePairCode()
            val savedOnPhone = runBlocking {
                val accepted = async(Dispatchers.IO) { server.accept() }
                val clientAuth = withTimeout(15_000) { liveConnectPair(code.hosts, code.port, code.key, "phone-1", "Pixel") }
                val serverAuth = accepted.await()
                assertArrayEquals(clientAuth.device.key, serverAuth.device.key)
                clientAuth.channel.close()
                serverAuth.channel.close()
                clientAuth.device
            }
            assertEquals("Pixel", paired.get("phone-1")!!.name)
            assertEquals(savedOnPhone.port, server.port)

            runBlocking {
                val accepted = async(Dispatchers.IO) { server.accept() }
                val channel = withTimeout(15_000) { liveConnectSaved(savedOnPhone, "phone-1") }
                val serverAuth = accepted.await()
                assertFalse(serverAuth.paired)
                channel.send(LiveFrames.Ping, ByteArray(0))
                assertEquals(LiveFrames.Ping, serverAuth.channel.receive().type)
                channel.close()
                serverAuth.channel.close()
            }
        }
    }

    @Test fun pairByTypedCodeAndOneTimeCodeRefusedSecondTime() {
        val paired = PairedDevices(tmp.newFile("peers.json"))
        newServer(paired).use { server ->
            val code = server.issuePairCode()
            val typed = LivePairCode.parseTyped(code.typedText())!!
            runBlocking {
                val accepted = async(Dispatchers.IO) { server.accept() }
                val clientAuth = withTimeout(15_000) { liveConnectPair(listOf(typed.host), typed.port, typed.key, "phone-2", "Tab") }
                val serverAuth = accepted.await()
                clientAuth.channel.close()
                serverAuth.channel.close()
            }
            thread(isDaemon = true) { runCatching { server.accept() } }
            assertEquals(LiveProblem.Refused, problemOf { liveConnectPair(listOf(typed.host), typed.port, typed.key, "phone-3", "Other") })
            assertEquals(LiveProblem.Refused, problemOf { liveConnectPair(code.hosts, code.port, code.key, "phone-3", "Other") })
        }
    }

    @Test fun wrongKeyAndExpiredKeyAreRefused() {
        var clock = 1_000_000L
        val paired = PairedDevices(tmp.newFile("peers.json"))
        newServer(paired, lifetimeMs = { LiveDuration.OneHour.ms }, now = { clock }).use { server ->
            val code = server.issuePairCode()
            val savedOnPhone = runBlocking {
                val accepted = async(Dispatchers.IO) { server.accept() }
                val auth = withTimeout(15_000) { liveConnectPair(code.hosts, code.port, code.key, "phone-1", "Phone", now = { clock }) }
                val serverAuth = accepted.await()
                auth.channel.close()
                serverAuth.channel.close()
                auth.device
            }
            val wrongKey = savedOnPhone.copy(key = ByteArray(32) { 9 })
            thread(isDaemon = true) { runCatching { server.accept() } }
            assertEquals(LiveProblem.Refused, problemOf { liveConnectSaved(wrongKey, "phone-1", now = { clock }) })

            clock += LiveDuration.OneHour.ms + 1
            assertEquals(LiveProblem.Expired, problemOf { liveConnectSaved(savedOnPhone, "phone-1", now = { clock }) })
            val spoofedNotExpired = savedOnPhone.copy(expiresAt = 0L)
            assertEquals(LiveProblem.Expired, problemOf { liveConnectSaved(spoofedNotExpired, "phone-1", now = { clock }) })
        }
    }

    private fun hm(key: ByteArray, vararg parts: ByteArray): ByteArray =
        javax.crypto.Mac.getInstance("HmacSHA256").run { init(javax.crypto.spec.SecretKeySpec(key, "HmacSHA256")); parts.forEach(::update); doFinal() }

    @Test fun codeSurvivesHelloWithoutProofOfBothNoncesAndIsStillSingleUse() {
        val paired = PairedDevices(tmp.newFile("peers.json"))
        newServer(paired).use { server ->
            val code = server.issuePairCode()
            runBlocking {
                val accepted = async(Dispatchers.IO) { server.accept() }
                for (confirm in listOf(null, ByteArray(32))) {
                    Socket(InetAddress.getLoopbackAddress(), code.port).use { raw ->
                        raw.soTimeout = 5_000
                        val nonce = ByteArray(32) { 7 }
                        val label = "live-client".toByteArray()
                        raw.getOutputStream().apply {
                            write("AML1".toByteArray() + byteArrayOf(1, 0) + nonce + hm(code.key, label, byteArrayOf(1), ByteArray(0), nonce))
                            flush()
                        }
                        val reply = ByteArray(65).also { DataInputStream(raw.getInputStream()).readFully(it) }
                        assertEquals(0, reply[0].toInt())
                        if (confirm != null) raw.getOutputStream().apply { write(confirm); flush() }
                    }
                }
                val good = withTimeout(15_000) { liveConnectPair(code.hosts, code.port, code.key, "phone-1", "Phone") }
                val serverAuth = accepted.await()
                assertTrue(serverAuth.paired)
                good.channel.close()
                serverAuth.channel.close()
            }
        }
    }

    @Test fun typedCodeKeyIsStretched() {
        val secret = ByteArray(6) { 1 }
        val code = LivePairCode(listOf("127.0.0.1"), 4000, "x", "pc-1", ByteArray(32), secret, Long.MAX_VALUE)
        val key = LivePairCode.parseTyped(code.typedText())!!.key
        assertFalse(key.contentEquals(hm("am-live-typed-v1".toByteArray(), secret)))
    }

    @Test fun rateLimiterBlocksAfterRepeatedFailedTries() {
        val paired = PairedDevices(tmp.newFile("peers.json"))
        var clock = 5_000_000L
        val limiter = LiveAttemptLimiter(maxPerIp = 5, maxGlobal = 10, windowMs = 60_000L, maxIps = 4)
        newServer(paired, now = { clock }, limiter = limiter).use { server ->
            val code = server.issuePairCode()
            thread(isDaemon = true) { runCatching { server.accept() } }
            val wrong = ByteArray(32) { 0x55 }
            repeat(5) {
                assertEquals(LiveProblem.Refused, problemOf { liveConnectPair(code.hosts, code.port, wrong, "phone-x", "Bad", now = { clock }) })
            }
            assertEquals(LiveProblem.TooManyTries, problemOf { liveConnectPair(code.hosts, code.port, code.key, "phone-ok", "Good", now = { clock }) })
            clock += 61_000L
            assertTrue(limiter.allow("127.0.0.1", clock))
        }
    }

    @Test fun editArrivesAsOneUndoableEditIncludingDragCoalescing() {
        val paired = PairedDevices(tmp.newFile("peers.json"))
        newServer(paired).use { server ->
            val initial = simpleScene("Start", "Box", 10)
            var current = initial
            val history = EditHistory({ current }) { next, _ -> current = next }
            val gestureKeys = HashMap<Long, Any>()
            val pcHost = FakeHost(
                initial,
                onApply = { scene, gestureId, commit, _ ->
                    val key = if (gestureId == 0L) Any() else gestureKeys.getOrPut(gestureId) { Any() }
                    history.edit(key, scene)
                    if (commit) {
                        gestureKeys.remove(gestureId)
                        history.endGesture()
                    }
                },
            )
            val phoneHost = FakeHost(initial)
            val (pcSession, phoneSession) = pairSessions(server, pcHost, phoneHost, tmp.newFolder("pc-m"), tmp.newFolder("ph-m"))
            try {
                runBlocking {
                    phoneSession.sendEditNow(simpleScene("Start", "Box", 25), gestureId = 42L, finalEdit = false)
                    phoneSession.sendEditNow(simpleScene("Start", "Box", 60), gestureId = 42L, finalEdit = false)
                    phoneSession.sendEditNow(simpleScene("Start", "Box", 140), gestureId = 42L, finalEdit = true)
                    waitFor { current.layer(1L)?.node?.child("transform")?.child("location")?.get("value") == "140.0,200.0,0.0" }
                }
                assertTrue(history.canUndo)
                history.undo()
                assertEquals("10.0,200.0,0.0", current.layer(1L)?.node?.child("transform")?.child("location")?.get("value"))
                assertFalse(history.canUndo)
                history.redo()
                assertEquals("140.0,200.0,0.0", current.layer(1L)?.node?.child("transform")?.child("location")?.get("value"))
            } finally {
                pcSession.close()
                phoneSession.close()
            }
        }
        val outbox = LiveEditOutbox(minIntervalMs = 100L)
        assertNotNull(outbox.offer(simpleScene(x = 1), 7L, false, 1000L))
        assertNull(outbox.offer(simpleScene(x = 2), 7L, false, 1040L))
        assertNull(outbox.offer(simpleScene(x = 3), 7L, false, 1080L))
        val final = outbox.offer(simpleScene(x = 4), 7L, true, 1090L)!!
        assertTrue(final.finalEdit)
        assertEquals("4.0,200.0,0.0", final.scene.layer(1L)?.node?.child("transform")?.child("location")?.get("value"))
        assertFalse(outbox.hasPending())
    }

    @Test fun theLastOfTwoQuickEditsStaysOnTheOtherDevice() {
        val paired = PairedDevices(tmp.newFile("peers.json"))
        newServer(paired).use { server ->
            val pcHost = FakeHost(simpleScene())
            val (pcSession, phoneSession) = pairSessions(server, pcHost, FakeHost(simpleScene()), tmp.newFolder("pc-m"), tmp.newFolder("ph-m"))
            val stop = java.util.concurrent.atomic.AtomicBoolean(false)
            repeat(Runtime.getRuntime().availableProcessors()) { thread(isDaemon = true) { while (!stop.get()) Math.sin(1.0) } }
            try {
                for (i in 1..200) {
                    val before = pcHost.appliedEvents.size
                    phoneSession.offerLocalEdit(simpleScene(x = 2 * i), 0L, true)
                    phoneSession.offerLocalEdit(simpleScene(x = 2 * i + 1), 0L, true)
                    waitFor { pcHost.appliedEvents.size >= before + 2 }
                    assertEquals("round $i", "${2 * i + 1}.0,200.0,0.0", pcHost.current.get().layer(1L)?.node?.child("transform")?.child("location")?.get("value"))
                }
            } finally {
                stop.set(true)
                pcSession.close()
                phoneSession.close()
            }
        }
    }

    private fun someFile(name: String, chunks: Int = 3) = tmp.newFile(name).apply { writeBytes(ByteArray(chunks * LiveLinkChunkBytes) { (it * 7 + name.length).toByte() }) }

    private fun Scene.withFile(id: Int, file: File): Scene {
        val uri = file.toURI().toString()
        return withMedia(MediaDeclaration(XmlNode("media", mapOf("uri" to uri, "type" to "image/png", "filename" to file.name, "size" to "${file.length()}"))))
            .add(app.absentmotion.model.Layer(XmlNode("shape", mapOf("id" to "$id", "label" to file.name, "startTime" to "0", "endTime" to "1000", "fillType" to "media", "fillImage" to uri, "s" to ".rect"))))
    }

    private val Scene.place get() = layer(1L)?.node?.child("transform")?.child("location")?.get("value")?.substringBefore(".")

    @Test fun theLastOfSeveralEditsArrivesWhileAFileIsStillBeingSent() {
        val clip = someFile("clip.png")
        val opened = java.util.concurrent.atomic.AtomicInteger()
        val sending = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        val phoneHost = FakeHost(simpleScene(), openFn = {
            if (opened.incrementAndGet() == 1) clip.inputStream()
            else object : java.io.FilterInputStream(clip.inputStream()) {
                override fun read(b: ByteArray): Int {
                    if (sending.count == 0L) goOn.await()
                    return super.read(b, 0, b.size).also { sending.countDown() }
                }
            }
        })
        newServer(PairedDevices(tmp.newFile("peers.json"))).use { server ->
            val pcHost = FakeHost(simpleScene())
            val (pcSession, phoneSession) = pairSessions(server, pcHost, phoneHost, tmp.newFolder("pc-m"), tmp.newFolder("ph-m"))
            try {
                phoneSession.offerLocalEdit(simpleScene(x = 1), 0L, false)
                phoneSession.offerLocalEdit(simpleScene(x = 2).withFile(2, clip), 0L, false)
                assertTrue(sending.await(10, TimeUnit.SECONDS))
                phoneSession.offerLocalEdit(simpleScene(x = 3).withFile(2, clip), 0L, true)
                goOn.countDown()
                waitFor { pcHost.ended.isCompleted || pcHost.current.get().place == "3" }
                assertFalse("The link ended", pcHost.ended.isCompleted)
                assertArrayEquals(clip.readBytes(), File(URI(pcHost.current.get().layer(2L)!!.node["fillImage"]!!)).readBytes())
            } finally {
                goOn.countDown()
                pcSession.close()
                phoneSession.close()
            }
        }
    }

    @Test fun editsStillBeingSentAreKeptWhenControlChanges() {
        val clip = someFile("clip.png")
        val wrong = ArrayList<String>()
        for (way in listOf("the phone gives control", "the phone takes control", "the computer gives control")) {
            val fromPhone = way == "the phone gives control"
            val reading = CountDownLatch(1)
            val goOn = CountDownLatch(1)
            val sender = FakeHost(simpleScene(), openFn = { reading.countDown(); goOn.await(); clip.inputStream() })
            val other = FakeHost(simpleScene())
            newServer(PairedDevices(tmp.newFile())).use { server ->
                val (pcSession, phoneSession) = pairSessions(server, if (fromPhone) other else sender, if (fromPhone) sender else other, tmp.newFolder(), tmp.newFolder())
                val session = if (fromPhone) phoneSession else pcSession
                try {
                    if (!fromPhone) runBlocking { pcSession.takeControl() }
                    waitFor { session.holdsControl() && pcSession.holder == phoneSession.holder }
                    session.offerLocalEdit(simpleScene(x = 2).withFile(2, clip), 0L, true)
                    assertTrue(reading.await(10, TimeUnit.SECONDS))
                    session.offerLocalEdit(simpleScene(x = 3).withFile(2, clip), 0L, true)
                    thread { runBlocking { if (way == "the phone takes control") phoneSession.takeControl() else session.giveControl() } }
                    Thread.sleep(300)
                    goOn.countDown()
                    waitFor { other.ended.isCompleted || !session.holdsControl() && pcSession.holder == phoneSession.holder }
                    val scene = other.current.get()
                    if (other.ended.isCompleted || scene.layer(2L) == null || scene.place != "3") wrong += "$way: link ended ${other.ended.isCompleted}, clip ${scene.layer(2L) != null}, place ${scene.place}"
                } finally {
                    goOn.countDown()
                    pcSession.close()
                    phoneSession.close()
                }
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun aFileTheComputerRefusesDoesNotEndTheLink() {
        val clip = someFile("clip.png")
        newServer(PairedDevices(tmp.newFile("peers.json"))).use { server ->
            val code = server.issuePairCode()
            val (pc, auth) = runBlocking {
                val accepted = async(Dispatchers.IO) { server.accept() }
                val client = withTimeout(15_000) { liveConnectPair(code.hosts, code.port, code.key, "phone-1", "Test Phone") }
                accepted.await().channel to client
            }
            val places = CopyOnWriteArrayList<String>()
            fun control(holder: LiveHolder, seq: Int) = JSONObject().put("holder", holder.name).put("controlSeq", seq)
            thread(isDaemon = true) {
                runCatching {
                    while (true) {
                        val frame = pc.receive()
                        when (frame.type) {
                            LiveFrames.Hello -> pc.send(LiveFrames.Welcome, control(LiveHolder.Phone, 1).put("projectId", "p1"))
                            LiveFrames.MediaWant -> pc.send(LiveFrames.MediaReady, ByteArray(0))
                            LiveFrames.MediaOffer -> pc.send(LiveFrames.EditRefused, control(LiveHolder.Computer, 2).put("rev", 0))
                            LiveFrames.MediaEnd -> pc.send(LiveFrames.ControlState, control(LiveHolder.Phone, 3))
                            LiveFrames.SceneFull -> Scene.parse(JSONObject(frame.text).getString("xml")).place?.let(places::add)
                        }
                    }
                }
            }
            val phoneHost = FakeHost(simpleScene())
            val phone = LiveSession(auth.channel, false, "phone-1", "Test Phone", auth.device.id, auth.device.name, "", "", tmp.newFolder("ph-m"), phoneHost, heartbeatMs = 20_000L, readTimeoutMs = 30_000)
            try {
                phone.start()
                waitFor { phone.mediaReady }
                phone.offerLocalEdit(simpleScene(x = 2).withFile(2, clip), 0L, true)
                waitFor { phone.controlSeq == 3L && phone.holdsControl() }
                phone.offerLocalEdit(simpleScene(x = 5), 0L, true)
                waitFor { "5" in places }
                assertFalse(phoneHost.ended.isCompleted)
            } finally {
                phone.close()
                pc.close()
            }
        }
    }

    @Test fun afterAShortDropTheOtherDeviceGetsWhatItMissedAndNothingTwice() {
        val wrong = ArrayList<String>()
        for (case in listOf("computer edits", "phone edits", "computer edited, then gave control")) {
            val holder = if (case == "computer edits") LiveHolder.Computer else LiveHolder.Phone
            val byPc = case != "phone edits"
            val own = someFile("own $case.png", 2)
            val clip = someFile("clip $case.png", 5)
            val pcMedia = tmp.newFolder()
            val phoneMedia = tmp.newFolder()
            val paired = PairedDevices(tmp.newFile())
            newServer(paired).use { server ->
                val pcBefore = FakeHost(simpleScene().withFile(2, someFile("picture $case.png")))
                val phoneBefore = FakeHost(simpleScene())
                val (pcSession, phoneSession) = pairSessions(server, pcBefore, phoneBefore, pcMedia, phoneMedia)
                phoneBefore.current.set(phoneBefore.current.get().withFile(4, own))
                phoneSession.offerLocalEdit(phoneBefore.current.get(), 0L, true)
                waitFor { pcBefore.current.get().layer(4L) != null }
                if (holder == LiveHolder.Computer) runBlocking { pcSession.takeControl() }
                waitFor { pcSession.holder == holder && phoneSession.holder == holder }
                val device = paired.get("phone-1")!!
                val phoneDevice = PairedDevice("pc-1", "Test Mac", device.key, device.expiresAt, listOf("127.0.0.1"), server.port, true)
                val (pcAuth, channel) = runBlocking {
                    val accepted = async(Dispatchers.IO) { server.accept() }
                    pcSession.drop()
                    phoneSession.drop()
                    val client = withTimeout(15_000) { liveConnectSaved(phoneDevice, "phone-1") }
                    accepted.await() to client
                }
                val opened = CopyOnWriteArrayList<String>()
                val open = { uri: String -> opened += uri; File(URI(uri)).inputStream() }
                val pcHost = FakeHost(pcBefore.current.get().let { if (byPc) it.withFile(3, clip) else it }, openFn = open)
                val phoneHost = FakeHost(phoneBefore.current.get().let { if (byPc) it else it.withFile(3, clip) }, openFn = open)
                val pcRevision = pcSession.currentRevision + if (byPc && holder == LiveHolder.Phone) 1 else 0
                val pc2 = LiveSession(pcAuth.channel, true, "pc-1", "Test Mac", "phone-1", "Test Phone", "p1", "Resume", pcMedia, pcHost, initialHolder = holder, initialControlSeq = pcSession.controlSeq, initialRevision = pcRevision, resumed = true, heartbeatMs = 20_000L, readTimeoutMs = 30_000)
                val phone2 = LiveSession(channel, false, "phone-1", "Test Phone", "pc-1", "Test Mac", "", "", phoneMedia, phoneHost, initialHolder = holder, initialControlSeq = phoneSession.controlSeq, initialRevision = phoneSession.currentRevision, resumed = true, heartbeatMs = 20_000L, readTimeoutMs = 30_000)
                try {
                    pc2.start()
                    phone2.start()
                    runCatching { waitFor(5_000) { pcHost.current.get().layer(3L) != null && phoneHost.current.get().layer(3L) != null } }.onFailure { wrong += "$case: the clip added before the drop is missing" }
                    if (holder == LiveHolder.Computer) pc2.offerLocalEdit(pcHost.current.get().withTitle("After"), 0L, true)
                    else phone2.offerLocalEdit(phoneHost.current.get().withTitle("After"), 0L, true)
                    val other = if (holder == LiveHolder.Computer) phoneHost else pcHost
                    runCatching { waitFor(5_000) { other.current.get().title == "After" } }.onFailure { wrong += "$case: the next edit is missing" }
                    for (host in listOf(pcHost, phoneHost)) {
                        val got = host.current.get().layer(3L)?.node?.get("fillImage")
                        if (got == null || !File(URI(got)).readBytes().contentEquals(clip.readBytes())) wrong += "$case: the clip did not arrive: $got"
                    }
                    val mine = phoneHost.current.get().layer(4L)?.node?.get("fillImage")
                    if (mine != own.toURI().toString()) wrong += "$case: the phone's own clip is now $mine"
                    val twice = opened.groupingBy { it }.eachCount().filter { it.value > 1 && it.key != clip.toURI().toString() }
                    if (twice.isNotEmpty()) wrong += "$case: sent again although it was there: ${twice.keys.map { it.substringAfterLast('/') }}"
                } finally {
                    pc2.close()
                    phone2.close()
                }
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun afterAReconnectTheComputerBuildsOnWhatThePhoneSentWhileItsWindowIsBusy() {
        newServer(PairedDevices(tmp.newFile("peers.json"))).use { server ->
            val code = server.issuePairCode()
            val (pcAuth, auth) = runBlocking {
                val accepted = async(Dispatchers.IO) { server.accept() }
                val client = withTimeout(15_000) { liveConnectPair(code.hosts, code.port, code.key, "phone-1", "Test Phone") }
                accepted.await() to client
            }
            val old = largeScene()
            val arrived = CountDownLatch(1)
            val asked = AtomicInteger()
            val pcHost = FakeHost(old)
            val busy = object : LiveSessionHost by pcHost {
                override fun currentScene(): Scene {
                    if (asked.getAndIncrement() > 0) arrived.await(2, TimeUnit.SECONDS)
                    return old
                }
                override fun applyRemoteScene(scene: Scene, gestureKey: Long, commit: Boolean, revision: Long) {
                    pcHost.applyRemoteScene(scene, gestureKey, commit, revision)
                    arrived.countDown()
                }
            }
            val pc = LiveSession(pcAuth.channel, true, "pc-1", "Test Mac", "phone-1", "Test Phone", "p1", "Large", tmp.newFolder(), busy, initialRevision = 3L, resumed = true)
            val phone = LiveSession(auth.channel, false, "phone-1", "Test Phone", "pc-1", "Test Mac", "", "", tmp.newFolder(), FakeHost(largeScene(351)), initialRevision = 3L, resumed = true)
            pc.start()
            phone.start()
            waitFor { pcHost.current.get().layers.size == 351 }
            Thread.sleep(300)
            phone.offerLocalEdit(largeScene(351, "After"), 0L, true)
            waitFor { pcHost.ended.isCompleted || pcHost.current.get().layer(1L)?.label == "After" }
            assertFalse("The link ended", pcHost.ended.isCompleted)
            assertEquals(351, pcHost.current.get().layers.size)
            pc.close()
            phone.close()
        }
    }

    private fun sceneWithClip(title: String, picture: String, before: String): Scene = Scene.parse(
        """<scene title="$title" width="640" height="480" fps="30" totalTime="2000" bgcolor="#ff000000"><media uri="$picture" type="image/png" filename="gone.png" size="9"/>""" +
            """<shape id="1" label="Clip" startTime="0" endTime="2000" fillType="media" fillImage="$picture" s=".rect"><ai type="background" original="$before" result="$picture"/></shape></scene>""",
    )

    @Test fun clipsThatCannotBeSentKeepTheirAddressOnTheDeviceTheyAreOn() {
        val gone = File(tmp.root, "gone.png").toURI().toString()
        val before = File(tmp.root, "before.png").toURI().toString()
        val own = "content://media/external/images/media/42"
        newServer(PairedDevices(tmp.newFile("peers.json"))).use { server ->
            val pcHost = FakeHost(sceneWithClip("Computer", gone, before))
            val phoneHost = FakeHost(simpleScene())
            val (pcSession, phoneSession) = pairSessions(server, pcHost, phoneHost, tmp.newFolder("pc-m"), tmp.newFolder("ph-m"))
            try {
                val addresses = pcHost.current.get().node.storedMediaUris() + pcHost.current.get().media.map { it.uri }
                val clip = app.absentmotion.model.Layer(XmlNode("shape", mapOf("id" to "2", "label" to "Own", "startTime" to "0", "endTime" to "1000", "fillType" to "media", "fillImage" to own, "s" to ".rect")))
                phoneSession.offerLocalEdit(phoneHost.current.get().withTitle("Phone").add(clip), 0L, true)
                waitFor { pcHost.current.get().title == "Phone" }
                val after = pcHost.current.get()
                assertEquals(addresses, (after.node.storedMediaUris() + after.media.map { it.uri }).filterNot { own in it }.toSet())
                assertEquals(MediaAccess.BLOCKED + own, after.layer(2L)!!.node["fillImage"])
                runBlocking { pcSession.takeControl() }
                waitFor { !phoneSession.holdsControl() }
                pcSession.offerLocalEdit(after.withTitle("Computer again"), 0L, true)
                waitFor { phoneHost.current.get().title == "Computer again" }
                assertEquals(own, phoneHost.current.get().layer(2L)!!.node["fillImage"])
            } finally {
                pcSession.close()
                phoneSession.close()
            }
        }
    }

    private class Relay(private val to: Int, @Volatile var delayMs: Long = 0) : java.io.Closeable {
        private val door = java.net.ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        private val open = CopyOnWriteArrayList<Socket>()
        val port: Int get() = door.localPort

        init {
            thread(isDaemon = true) {
                runCatching {
                    while (true) {
                        val near = door.accept().apply { tcpNoDelay = true }
                        val far = Socket(InetAddress.getLoopbackAddress(), to).apply { tcpNoDelay = true }
                        open += near
                        open += far
                        pipe(near, far)
                        pipe(far, near)
                    }
                }
            }
        }

        private fun pipe(from: Socket, into: Socket) {
            val queue = java.util.concurrent.LinkedBlockingQueue<Pair<Long, ByteArray>>()
            thread(isDaemon = true) {
                val buffer = ByteArray(65_536)
                while (true) {
                    val n = runCatching { from.getInputStream().read(buffer) }.getOrDefault(-1)
                    queue += System.nanoTime() + delayMs * 1_000_000 to buffer.copyOf(maxOf(n, 0))
                    if (n < 0) break
                }
            }
            thread(isDaemon = true) {
                runCatching {
                    while (true) {
                        val (at, bytes) = queue.take()
                        val wait = at - System.nanoTime()
                        if (wait > 0) TimeUnit.NANOSECONDS.sleep(wait)
                        if (bytes.isEmpty()) break
                        into.getOutputStream().write(bytes)
                    }
                }
                runCatching { into.shutdownOutput() }
            }
        }

        fun cut() = open.forEach { runCatching { it.close() } }

        override fun close() {
            door.close()
            cut()
        }
    }

    private fun lateSessions(server: LiveLinkServer, pcHost: FakeHost, phoneHost: FakeHost, phoneProject: String): Pair<LiveSession, LiveSession> {
        val code = server.issuePairCode()
        val (pcAuth, auth) = runBlocking {
            val accepted = async(Dispatchers.IO) { server.accept() }
            val client = withTimeout(15_000) { liveConnectPair(code.hosts, code.port, code.key, "phone-1", "Test Phone") }
            accepted.await() to client
        }
        val pc = LiveSession(pcAuth.channel, true, "pc-1", "Test Mac", "phone-1", "Test Phone", "p1", "Newer", tmp.newFolder(), pcHost)
        val phone = LiveSession(auth.channel, false, "phone-1", "Test Phone", "pc-1", "Test Mac", phoneProject, "", tmp.newFolder(), phoneHost, initialRevision = 12L, resumed = true)
        pc.start()
        phone.start()
        return pc to phone
    }

    @Test fun aPhoneThatComesBackLateDoesNotOverwriteWhatTheComputerDidMeanwhile() {
        newServer(PairedDevices(tmp.newFile("peers.json"))).use { server ->
            val pcHost = FakeHost(simpleScene("Newer", "Computer", 7))
            val phoneHost = FakeHost(simpleScene("Older", "Phone", 1))
            val (pc, phone) = lateSessions(server, pcHost, phoneHost, "p1")
            try {
                waitFor { phoneHost.current.get().title != "Older" || pcHost.current.get().title != "Newer" }
                Thread.sleep(300)
                assertEquals("Newer", pcHost.current.get().title)
                assertEquals("Newer", phoneHost.current.get().title)
                assertTrue(pc.holdsControl() && !phone.holdsControl())
                assertTrue(pcHost.states.all { it.holder == LiveHolder.Computer })
                runBlocking { phone.takeControl() }
                waitFor { phone.holdsControl() }
                phone.offerLocalEdit(phoneHost.current.get().withTitle("Both"), 0L, true)
                waitFor { pcHost.current.get().title == "Both" }
            } finally {
                pc.close()
                phone.close()
            }
        }
    }

    @Test fun aPhoneThatComesBackToAnotherProjectLeavesBothProjectsAlone() {
        newServer(PairedDevices(tmp.newFile("peers.json"))).use { server ->
            val pcHost = FakeHost(simpleScene("Other project", "Computer", 7))
            val phoneHost = FakeHost(simpleScene("Older", "Phone", 1))
            val (pc, phone) = lateSessions(server, pcHost, phoneHost, "p0")
            try {
                waitFor { phoneHost.ended.isCompleted && pcHost.ended.isCompleted }
                assertEquals(listOf(LiveEndReason.PeerLeft, LiveEndReason.PeerLeft), runBlocking { listOf(phoneHost.ended.await(), pcHost.ended.await()) })
                assertEquals("Other project", pcHost.current.get().title)
                assertEquals("Older", phoneHost.current.get().title)
            } finally {
                pc.close()
                phone.close()
            }
        }
    }

    @Test fun aRefusedEditIsNotWhatTheNextChangeOfTheComputerBuildsOn() {
        newServer(PairedDevices(tmp.newFile("peers.json"))).use { server ->
            Relay(server.port).use { relay ->
                val code = server.issuePairCode()
                val (pcAuth, auth) = runBlocking {
                    val accepted = async(Dispatchers.IO) { server.accept() }
                    val client = withTimeout(15_000) { liveConnectPair(code.hosts, relay.port, code.key, "phone-1", "Test Phone") }
                    accepted.await() to client
                }
                val pcHost = FakeHost(largeScene())
                val phoneHost = FakeHost(simpleScene())
                val pc = LiveSession(pcAuth.channel, true, "pc-1", "Test Mac", "phone-1", "Test Phone", "p1", "Large", tmp.newFolder(), pcHost, heartbeatMs = 20_000L, readTimeoutMs = 30_000)
                val phone = LiveSession(auth.channel, false, "phone-1", "Test Phone", "pc-1", "Test Mac", "", "", tmp.newFolder(), phoneHost, heartbeatMs = 20_000L, readTimeoutMs = 30_000)
                try {
                    pc.start()
                    phone.start()
                    waitFor { phoneHost.current.get().layers.size == 350 && phone.mediaReady && pc.mediaReady }
                    relay.delayMs = 150
                    phone.offerLocalEdit(largeScene(350, "Too late"), 0L, true)
                    runBlocking { pc.takeControl() }
                    for (next in listOf(largeScene(351), largeScene(351, "Moved"))) pc.offerLocalEdit(next.also(pcHost.current::set), 0L, true)
                    waitFor { phoneHost.ended.isCompleted || phoneHost.current.get().layers.size == 351 && phoneHost.current.get().layer(1L)?.label == "Moved" }
                    assertFalse("The link ended", phoneHost.ended.isCompleted)
                    assertEquals("Moved", phoneHost.current.get().layer(1L)?.label)
                } finally {
                    pc.close()
                    phone.close()
                }
            }
        }
    }

    @Test fun aChangeOfTheComputerRightBeforeItHandsOverStays() {
        newServer(PairedDevices(tmp.newFile("peers.json"))).use { server ->
            Relay(server.port).use { relay ->
                val code = server.issuePairCode()
                val (pcAuth, auth) = runBlocking {
                    val accepted = async(Dispatchers.IO) { server.accept() }
                    val client = withTimeout(15_000) { liveConnectPair(code.hosts, relay.port, code.key, "phone-1", "Test Phone") }
                    accepted.await() to client
                }
                val pcHost = FakeHost(largeScene())
                val phoneHost = FakeHost(simpleScene())
                val pc = LiveSession(pcAuth.channel, true, "pc-1", "Test Mac", "phone-1", "Test Phone", "p1", "Large", tmp.newFolder(), pcHost, heartbeatMs = 20_000L, readTimeoutMs = 30_000)
                val phone = LiveSession(auth.channel, false, "phone-1", "Test Phone", "pc-1", "Test Mac", "", "", tmp.newFolder(), phoneHost, heartbeatMs = 20_000L, readTimeoutMs = 30_000)
                try {
                    pc.start()
                    phone.start()
                    waitFor { phoneHost.current.get().layers.size == 350 && phone.mediaReady && pc.mediaReady }
                    relay.delayMs = 100
                    phone.offerLocalEdit(largeScene(350, "Too late"), 0L, true)
                    runBlocking { pc.takeControl() }
                    waitFor { phoneHost.refused.isCompleted }
                    pc.offerLocalEdit(largeScene(350, "From the computer").also(pcHost.current::set), 0L, true)
                    runBlocking { pc.giveControl() }
                    waitFor { phone.holdsControl() }
                    assertEquals("From the computer", phoneHost.current.get().layer(1L)?.label)
                } finally {
                    pc.close()
                    phone.close()
                }
            }
        }
    }

    @Test fun aClipTooLargeToSendIsNotReadToTheEndForEveryEdit() {
        val clip = MediaDeclaration(XmlNode("media", mapOf("uri" to "content://media/external/video/media/7", "type" to "video/mp4", "filename" to "long.mp4", "size" to "${LiveLinkMaxMediaBytes + 1}")))
        var opened = 0
        assertNull(LiveMediaIndex().indexMedia(clip.uri, clip) { opened++; null })
        assertEquals(0, opened)
    }

    @Test fun endingASessionDoesNotWaitForAPhoneThatIsGone() {
        val clip = someFile("clip.png", 400)
        newServer(PairedDevices(tmp.newFile("peers.json"))).use { server ->
            val code = server.issuePairCode()
            val (auth, phone) = runBlocking {
                val accepted = async(Dispatchers.IO) { server.accept() }
                val client = withTimeout(15_000) { liveConnectPair(code.hosts, code.port, code.key, "phone-1", "Test Phone") }
                accepted.await() to client.channel
            }
            val pc = LiveSession(auth.channel, true, "pc-1", "Test Mac", "phone-1", "Test Phone", "p1", "Demo", tmp.newFolder("pc-m"), FakeHost(simpleScene()), initialHolder = LiveHolder.Computer, heartbeatMs = 20_000L, readTimeoutMs = 6_000)
            try {
                pc.start()
                phone.send(LiveFrames.Hello, JSONObject().put("id", "phone-1"))
                pc.offerLocalEdit(simpleScene().withFile(2, clip), 0L, true)
                while (phone.receive().type != LiveFrames.MediaOffer) Unit
                Thread.sleep(1_000)
                val from = System.nanoTime()
                pc.forceStop()
                val took = (System.nanoTime() - from) / 1_000_000
                assertTrue("Ending the session took $took ms", took < 2_000)
            } finally {
                pc.close()
                phone.close()
            }
        }
    }

    @Test fun largeSceneEditUsesCompactLayerPatchAndRejectsSpoofedLayerIds() {
        val base = largeScene(layerCount = 350, modifiedLabel = "Layer 1")
        val next = largeScene(layerCount = 350, modifiedLabel = "Renamed")
        assertTrue(next.toXml().toByteArray(Charsets.UTF_8).size > LiveLinkSmallSceneBytes)
        val patch = computeScenePatch(base, 1L, next, 2L, 9L, true, 1L)
        assertEquals(1, patch.layersPut.size)
        assertTrue(patch.layersPut.containsKey(1L))
        val patchJson = patch.toJson()
        assertTrue(patchJson.toString().length < next.toXml().length / 10)
        val applied = applyScenePatch(base, ScenePatchData.parse(patchJson))
        assertEquals("Renamed", applied.layer(1L)?.label)
        assertEquals(350, applied.layers.size)

        val spoofed = JSONObject(patchJson.toString())
        spoofed.getJSONObject("layersPut").put("1", """<shape id="999" label="Bad" startTime="0" endTime="2000" s=".rect"/>""")
        assertEquals(LiveProblem.Damaged, problemOf { ScenePatchData.parse(spoofed) })

        val paired = PairedDevices(tmp.newFile("peers.json"))
        newServer(paired).use { server ->
            val pcHost = FakeHost(base)
            val phoneHost = FakeHost(base)
            val (pcSession, phoneSession) = pairSessions(server, pcHost, phoneHost, tmp.newFolder("pc-m"), tmp.newFolder("ph-m"))
            try {
                runBlocking { phoneSession.sendEditNow(next, gestureId = 1L, finalEdit = true) }
                waitFor { pcHost.currentScene().layer(1L)?.label == "Renamed" }
                assertEquals(350, pcHost.currentScene().layers.size)
            } finally {
                pcSession.close()
                phoneSession.close()
            }
        }
    }

    @Test fun controlHandoverTakeBackAndRefusedEditWithoutControl() {
        val paired = PairedDevices(tmp.newFile("peers.json"))
        newServer(paired).use { server ->
            val initial = simpleScene("Control", "Start", 0)
            val pcHost = FakeHost(initial)
            val phoneHost = FakeHost(initial)
            val (pcSession, phoneSession) = pairSessions(server, pcHost, phoneHost, tmp.newFolder("pc-m"), tmp.newFolder("ph-m"))
            try {
                assertTrue(phoneSession.holdsControl())
                assertFalse(pcSession.holdsControl())

                runBlocking { pcSession.takeControl() }
                waitFor { pcSession.holdsControl() && !phoneSession.holdsControl() }

                runBlocking {
                    phoneSession.sendEditNow(simpleScene("Control", "Illegal", 99), allowWithoutControl = true)
                    val refused = withTimeout(5_000) { phoneHost.refused.await() }
                    assertEquals(LiveHolder.Computer, refused.second)
                }
                assertEquals("Start", pcHost.currentScene().layer(1L)?.label)

                runBlocking { pcSession.giveControl() }
                waitFor { phoneSession.holdsControl() && !pcSession.holdsControl() }
                runBlocking { phoneSession.sendEditNow(simpleScene("Control", "Allowed", 50)) }
                waitFor { pcHost.currentScene().layer(1L)?.label == "Allowed" }

                runBlocking { phoneSession.giveControl() }
                waitFor { pcSession.holdsControl() && !phoneSession.holdsControl() }
            } finally {
                pcSession.close()
                phoneSession.close()
            }
        }
    }

    @Test fun sessionEndsCleanlyOnLeaveAndKeepsLastState() {
        val paired = PairedDevices(tmp.newFile("peers.json"))
        newServer(paired).use { server ->
            val initial = simpleScene("Keep", "Before", 0)
            val pcHost = FakeHost(initial)
            val phoneHost = FakeHost(initial)
            val (pcSession, phoneSession) = pairSessions(server, pcHost, phoneHost, tmp.newFolder("pc-m"), tmp.newFolder("ph-m"))
            runBlocking {
                phoneSession.sendEditNow(simpleScene("Keep", "After", 88))
                waitFor { pcHost.currentScene().layer(1L)?.label == "After" }
                phoneSession.leave()
                val reason = withTimeout(5_000) { pcHost.ended.await() }
                assertTrue(reason is LiveEndReason.PeerLeft)
            }
            assertEquals("After", pcHost.currentScene().layer(1L)?.label)
            pcSession.close()
        }
    }

    @Test fun shortDropResumesWithStoredKeyAndKeepsControlAndRevision() {
        val paired = PairedDevices(tmp.newFile("peers.json"))
        newServer(paired).use { server ->
            val initial = simpleScene("Resume", "One", 0)
            val pcHost = FakeHost(initial)
            val phoneHost = FakeHost(initial)
            val pcMedia = tmp.newFolder("pc-m")
            val phoneMedia = tmp.newFolder("ph-m")
            val (pcSession, phoneSession) = pairSessions(server, pcHost, phoneHost, pcMedia, phoneMedia)
            runBlocking { phoneSession.sendEditNow(simpleScene("Resume", "Two", 10)) }
            waitFor { pcHost.currentScene().layer(1L)?.label == "Two" }
            val device = paired.get("phone-1")!!
            val phoneDevice = PairedDevice("pc-1", "Test Mac", device.key, device.expiresAt, listOf("127.0.0.1"), server.port, true)
            val pcRev = pcSession.currentRevision
            val phoneEnded = phoneHost.ended
            runBlocking {
                val accepted = async(Dispatchers.IO) { server.accept() }
                pcSession.drop()
                phoneSession.drop()
                withTimeout(5_000) { pcHost.ended.await() }
                val channel = withTimeout(15_000) { liveConnectSaved(phoneDevice, "phone-1") }
                val serverAuth = accepted.await()
                assertFalse(serverAuth.paired)
                val pcHost2 = FakeHost(pcHost.currentScene())
                val phoneHost2 = FakeHost(phoneHost.currentScene())
                val pc2 = LiveSession(serverAuth.channel, true, "pc-1", "Test Mac", "phone-1", "Test Phone", "p1", "Resume", pcMedia, pcHost2, initialHolder = LiveHolder.Phone, initialControlSeq = pcSession.controlSeq, initialRevision = pcRev, resumed = true, heartbeatMs = 20_000L, readTimeoutMs = 30_000)
                val phone2 = LiveSession(channel, false, "phone-1", "Test Phone", "pc-1", "Test Mac", "", "", phoneMedia, phoneHost2, initialHolder = LiveHolder.Phone, initialControlSeq = phoneSession.controlSeq, initialRevision = phoneSession.currentRevision, resumed = true, heartbeatMs = 20_000L, readTimeoutMs = 30_000)
                pc2.start()
                phone2.start()
                waitFor { phone2.mediaReady && pc2.mediaReady }
                assertTrue(phone2.holdsControl())
                phone2.sendEditNow(simpleScene("Resume", "Three", 20))
                waitFor { pcHost2.currentScene().layer(1L)?.label == "Three" }
                assertTrue(pc2.currentRevision > pcRev)
                pc2.close()
                phone2.close()
            }
            assertTrue(phoneEnded.isCompleted)
        }
    }

    @Test fun removedPairingEndsSessionAndRefusesNextConnection() {
        val paired = PairedDevices(tmp.newFile("peers.json"))
        newServer(paired).use { server ->
            val initial = simpleScene("Gone", "One", 0)
            val pcHost = FakeHost(initial)
            val phoneHost = FakeHost(initial)
            val (pcSession, phoneSession) = pairSessions(server, pcHost, phoneHost, tmp.newFolder("pc-m"), tmp.newFolder("ph-m"))
            val device = paired.get("phone-1")!!
            val phoneDevice = PairedDevice("pc-1", "Test Mac", device.key, device.expiresAt, listOf("127.0.0.1"), server.port, true)
            paired.remove("phone-1")
            pcSession.forceStop(LiveEndReason.Removed)
            runBlocking {
                val reason = withTimeout(5_000) { phoneHost.ended.await() }
                assertTrue(reason is LiveEndReason.PeerLeft)
            }
            thread(isDaemon = true) { runCatching { server.accept() } }
            assertEquals(LiveProblem.Refused, problemOf { liveConnectSaved(phoneDevice, "phone-1") })
            phoneSession.close()
        }
    }

    @Test fun mediaTransferredWithHashCheckSkippedWhenPresentAndSentBeforeScene() {
        val pcMediaDir = tmp.newFolder("pc-media")
        val phoneMediaDir = tmp.newFolder("phone-media")
        val initialBytes = ByteArray(140_000) { (it * 31).toByte() }
        val initialFile = File(pcMediaDir, "pic.png").apply { writeBytes(initialBytes) }
        val initialUri = initialFile.toURI().toString()
        val initialScene = Scene.parse(
            """<scene title="Media" width="320" height="320" fps="30" totalTime="1000" bgcolor="#ff000000">""" +
                """<media uri="$initialUri" type="image/png" filename="../../evil.png" size="${initialBytes.size}"/>""" +
                """<shape id="1" label="Pic" startTime="0" endTime="1000" fillType="media" fillImage="$initialUri" s=".rect"/></scene>""",
        )

        val paired = PairedDevices(tmp.newFile("peers.json"))
        newServer(paired).use { server ->
            val pcMediaReadyFile = AtomicReference<Boolean>(false)
            val pcHost = FakeHost(
                initialScene,
                onApply = { scene, _, _, _ ->
                    if (scene.media.size >= 2) {
                        val newUri = scene.media.first { it.filename == "added.png" }.uri
                        val f = File(URI(newUri))
                        pcMediaReadyFile.set(f.isFile && f.canonicalPath.startsWith(pcMediaDir.canonicalPath))
                    }
                },
            )
            val phoneHost = FakeHost(initialScene)
            val (pcSession, phoneSession) = pairSessions(server, pcHost, phoneHost, pcMediaDir, phoneMediaDir)
            try {
                val phoneUri = phoneHost.currentScene().media.single().uri
                val phoneFile = File(URI(phoneUri))
                assertTrue(phoneFile.canonicalPath.startsWith(phoneMediaDir.canonicalPath))
                assertFalse(phoneFile.name.contains(".."))
                assertArrayEquals(initialBytes, phoneFile.readBytes())

                val addedBytes = ByteArray(90_000) { (it * 7 + 5).toByte() }
                val addedFile = File(phoneMediaDir, "added.png").apply { writeBytes(addedBytes) }
                val addedUri = addedFile.toURI().toString()
                val evilUri = "file:///nonexistent-dir/etc/passwd"
                val edited = phoneHost.currentScene()
                    .withMedia(MediaDeclaration(XmlNode("media", mapOf("uri" to addedUri, "type" to "image/png", "filename" to "added.png", "size" to "${addedBytes.size}"))))
                    .add(app.absentmotion.model.Layer(XmlNode("shape", mapOf("id" to "2", "label" to "Added", "startTime" to "0", "endTime" to "1000", "fillType" to "media", "fillImage" to addedUri, "s" to ".rect"))))
                    .add(app.absentmotion.model.Layer(XmlNode("shape", mapOf("id" to "3", "label" to "Evil", "startTime" to "0", "endTime" to "1000", "fillType" to "media", "fillImage" to evilUri, "s" to ".rect"))))
                runBlocking { phoneSession.sendEditNow(edited) }
                waitFor { pcHost.currentScene().layers.size == 3 && pcMediaReadyFile.get() }
                assertTrue(pcMediaReadyFile.get())
                val evilLayer = pcHost.currentScene().layer(3L)!!
                assertTrue(evilLayer.node["fillImage"]!!.startsWith(MediaAccess.BLOCKED))
                val pcAddedUri = pcHost.currentScene().layer(2L)!!.node["fillImage"]!!
                assertArrayEquals(addedBytes, File(URI(pcAddedUri)).readBytes())
            } finally {
                pcSession.close()
                phoneSession.close()
            }

            val pcHost2 = FakeHost(initialScene)
            val phoneHost2 = FakeHost(initialScene)
            val (pcSession2, phoneSession2) = pairSessions(server, pcHost2, phoneHost2, pcMediaDir, phoneMediaDir)
            try {
                assertTrue(phoneHost2.states.any { it.mediaReady && it.mediaTotalBytes == 0L })
            } finally {
                pcSession2.close()
                phoneSession2.close()
            }
        }
    }

    @Test fun corruptedMediaHashIsRejectedAndLeavesNoTempFile() {
        val paired = PairedDevices(tmp.newFile("peers.json"))
        val pcMediaDir = tmp.newFolder("pc-m")
        val phoneMediaDir = tmp.newFolder("ph-m")
        newServer(paired).use { server ->
            val pcHost = FakeHost(simpleScene())
            val phoneHost = FakeHost(simpleScene())
            val code = server.issuePairCode()
            val (serverAuth, clientAuth) = runBlocking {
                val accepted = async(Dispatchers.IO) { server.accept() }
                val client = withTimeout(15_000) { liveConnectPair(code.hosts, code.port, code.key, "phone-1", "Phone") }
                accepted.await() to client
            }
            val pcSession = LiveSession(serverAuth.channel, true, "pc-1", "Mac", "phone-1", "Phone", "p1", "Demo", pcMediaDir, pcHost, heartbeatMs = 20_000L)
            pcSession.start()
            val data = ByteArray(100) { it.toByte() }
            val realHash = sha256Stream(ByteArrayInputStream(data)).first
            val wrongDigest = ByteArray(32) { 1 }
            clientAuth.channel.send(LiveFrames.MediaOffer, LiveMediaItem(realHash, "bad.bin", data.size.toLong(), "application/octet-stream").json())
            clientAuth.channel.send(LiveFrames.MediaChunk, data)
            clientAuth.channel.send(LiveFrames.MediaEnd, wrongDigest)
            runBlocking {
                val reason = withTimeout(5_000) { pcHost.ended.await() }
                assertTrue(reason is LiveEndReason.Failed && reason.problem == LiveProblem.Damaged)
            }
            assertTrue(pcMediaDir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
            assertTrue(pcMediaDir.listFiles().orEmpty().none { it.name.endsWith("bad.bin") })
            clientAuth.channel.close()
            pcSession.close()
        }
    }

    @Test fun garbageFramesAndOversizedFramesRejectedSafely() {
        val paired = PairedDevices(tmp.newFile("peers.json"))
        newServer(paired).use { server ->
            val acceptDone = CountDownLatch(1)
            val validResult = AtomicReference<LiveAuthResult?>()
            thread(isDaemon = true) {
                validResult.set(server.accept())
                acceptDone.countDown()
            }
            Socket("127.0.0.1", server.port).use { raw ->
                raw.getOutputStream().write("NOT-ABSENTMOTION-GARBAGE".toByteArray())
                raw.getOutputStream().flush()
                raw.soTimeout = 2_000
                runCatching { raw.getInputStream().read() }
            }
            val code = server.issuePairCode()
            val clientAuth = runBlocking { withTimeout(15_000) { liveConnectPair(code.hosts, code.port, code.key, "phone-1", "Phone") } }
            assertTrue(acceptDone.await(5, TimeUnit.SECONDS))
            val serverAuth = validResult.get()!!
            val pcHost = FakeHost(simpleScene())
            val pcSession = LiveSession(serverAuth.channel, true, "pc-1", "Mac", "phone-1", "Phone", "p1", "Demo", tmp.newFolder("pc-m"), pcHost, heartbeatMs = 20_000L)
            pcSession.start()

            clientAuth.channel.send(LiveFrames.ScenePatch, "not-json".toByteArray())
            runBlocking {
                val reason = withTimeout(5_000) { pcHost.ended.await() }
                assertTrue(reason is LiveEndReason.Failed && reason.problem == LiveProblem.Damaged)
            }
            clientAuth.channel.close()
            pcSession.close()

            val code2 = server.issuePairCode()
            val proxy = java.net.ServerSocket(0, 8, InetAddress.getLoopbackAddress())
            val injected = CompletableDeferred<Unit>()
            thread(isDaemon = true) {
                runCatching {
                    val inner = proxy.accept()
                    val outer = Socket("127.0.0.1", code2.port)
                    thread(isDaemon = true) { runCatching { outer.getInputStream().copyTo(inner.getOutputStream()) } }
                    val out = DataOutputStream(outer.getOutputStream())
                    val buf = ByteArray(4096)
                    val input = inner.getInputStream()
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (injected.isCompleted) {
                            out.writeInt(5_000_000)
                            out.flush()
                            break
                        }
                        out.write(buf, 0, n)
                        out.flush()
                    }
                }
            }
            val (s2, c2) = runBlocking {
                val accepted = async(Dispatchers.IO) { server.accept() }
                val client = withTimeout(15_000) { liveConnectPair(listOf("127.0.0.1"), proxy.localPort, code2.key, "phone-2", "Phone2") }
                accepted.await() to client
            }
            val pcHost2 = FakeHost(simpleScene())
            val pcSession2 = LiveSession(s2.channel, true, "pc-1", "Mac", "phone-2", "Phone2", "p1", "Demo", tmp.newFolder("pc-m2"), pcHost2, heartbeatMs = 20_000L)
            pcSession2.start()
            injected.complete(Unit)
            c2.channel.send(LiveFrames.Ping, ByteArray(0))
            runBlocking {
                val reason = withTimeout(5_000) { pcHost2.ended.await() }
                assertTrue(reason is LiveEndReason.Failed && reason.problem == LiveProblem.Damaged)
            }
            c2.channel.close()
            pcSession2.close()
            proxy.close()
        }
    }

    @Test fun pairedDevicesPersistRemoveAndPruneExpired() {
        val file = tmp.newFile("paired.json")
        val devices = PairedDevices(file)
        val d1 = PairedDevice("dev-1", "One", ByteArray(32) { 1 }, 1000L, listOf("192.168.1.5"), 47821, false, 10L)
        val d2 = PairedDevice("dev-2", "Two", ByteArray(32) { 2 }, 0L, listOf("192.168.1.6", "8.8.8.8"), 47821, false, 20L)
        devices.put(d1)
        devices.put(d2)

        val reloaded = PairedDevices(file)
        assertEquals(2, reloaded.list().size)
        assertEquals(listOf("192.168.1.6"), reloaded.get("dev-2")!!.hosts)
        assertEquals(1, reloaded.pruneExpired(1001L))
        assertNull(reloaded.get("dev-1"))
        assertTrue(reloaded.remove("dev-2"))
        assertTrue(reloaded.list().isEmpty())
    }
}
