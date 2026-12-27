package app.absentmotion.library

import android.app.ActivityManager.RunningAppProcessInfo
import android.app.ApplicationExitInfo
import app.absentmotion.TestData
import app.absentmotion.export.StorageFullException
import app.absentmotion.model.Scene
import java.io.File
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashLogsTest {
    @Test fun copiedCrashTextHidesFileNamesAndPathsButKeepsTheCode() {
        val text = """
            java.io.FileNotFoundException: /storage/emulated/0/DCIM/Camera/Family trip.mp4: open failed: ENOENT (No such file or directory)
            Caused by: java.io.IOException: /data/user/0/app.absentmotion/files/media/p1/My Song.mp3 (Permission denied)
            uri content://com.android.externalstorage.documents/document/primary%3ADCIM%2FIMG_2041.jpg and file:/data/user/0/app.absentmotion/files/media/p1/A%20b.png
            	at app.absentmotion.library.MediaKeeper.keep(MediaKeeper.kt:39)
            #00 pc 0000 /data/app/~~x==/app.absentmotion-y==/lib/arm64/libengine.so (render+12)
        """.trimIndent()
        val hidden = redactPaths(text)
        for (secret in listOf("Family", "trip", "My Song", "IMG_2041", "A%20b", "DCIM", "p1/")) assertFalse(secret, hidden.contains(secret))
        assertTrue(hidden, hidden.contains("/storage/….mp4: open failed: ENOENT (No such file or directory)"))
        assertTrue(hidden, hidden.contains("/data/user/0/….mp3 (Permission denied)"))
        assertTrue(hidden, hidden.contains("content://com.android.externalstorage.documents/…"))
        assertTrue(hidden, hidden.contains("file:….png"))
        assertTrue(hidden, hidden.contains("at app.absentmotion.library.MediaKeeper.keep(MediaKeeper.kt:39)"))
        assertTrue(hidden, hidden.contains("/lib/arm64/libengine.so (render+12)"))
    }

    @Test fun theMemoryLineShowsGraphicsMemoryWhenItIsKnown() {
        assertNull(memoryLine(emptyList()))
        assertEquals("Memory, last minute (MB): app 90 85; free 2000 1900", memoryLine(listOf(MemorySample(90, 2000, false), MemorySample(85, 1900, false))))
        assertEquals("Memory, last minute (MB): app 90 85; graphics ? 2400; free 2000 300, low memory",
            memoryLine(listOf(MemorySample(90, 2000, false), MemorySample(85, 300, true, 2400))))
    }

    @Test fun heavyProjectsAndWeakDevicesGetALikelyCause() {
        assertNull(likelyCause(40, 12288, 6000, false))
        val heavy = likelyCause(2012, 6144, 1500, false)!!
        assertTrue(heavy, heavy.contains("2012 layers") && heavy.contains("because of your device") && heavy.contains("6.0 GB RAM"))
        assertTrue(likelyCause(2012, 16384, 9000, false)!!.contains("2012 layers"))
        assertTrue(likelyCause(40, 12288, 500, true)!!.contains("almost out of memory"))
        assertTrue(likelyCause(40, 3072, 1500, false)!!.contains("little memory"))
        assertEquals(3, layerCount(Scene.parse("""<scene width="100" height="100" totalTime="1000" fps="30"><shape id="1"/><embedScene id="2"><scene width="100" height="100" totalTime="1000" fps="30"><shape id="3"/></scene></embedScene></scene>""")))
    }

    @Test fun exceptionsGetAPlainReason() {
        assertEquals(CrashReason.MemoryExport, crashReason(OutOfMemoryError("Failed to allocate"), "exporting gif"))
        assertEquals(CrashReason.Memory, crashReason(OutOfMemoryError(), "editing a project"))
        assertEquals(CrashReason.Memory, crashReason(RuntimeException("wrapped", OutOfMemoryError()), "home"))
        assertEquals(CrashReason.Storage, crashReason(IOException("write failed: ENOSPC (No space left on device)"), "editing a project"))
        assertEquals(CrashReason.Storage, crashReason(IllegalStateException("save", IOException("No space left on device")), "home"))
        assertEquals(CrashReason.Storage, crashReason(StorageFullException(), "exporting video"))
        assertEquals(CrashReason.Error, crashReason(IOException("Broken pipe"), "importing"))
        assertEquals(CrashReason.Error, crashReason(NullPointerException(), "exporting video"))
    }

    @Test fun exitsGetAPlainReasonAndLowMemoryOnlyInTheForeground() {
        val front = RunningAppProcessInfo.IMPORTANCE_FOREGROUND
        val back = RunningAppProcessInfo.IMPORTANCE_CACHED
        assertEquals(CrashReason.Engine, exitReason(ApplicationExitInfo.REASON_CRASH_NATIVE, front, "home"))
        assertEquals(CrashReason.NotResponding, exitReason(ApplicationExitInfo.REASON_ANR, front, "home"))
        assertEquals(CrashReason.StartFailed, exitReason(ApplicationExitInfo.REASON_INITIALIZATION_FAILURE, front, ""))
        assertEquals(CrashReason.Error, exitReason(ApplicationExitInfo.REASON_CRASH, back, "home"))
        assertEquals(CrashReason.LowMemory, exitReason(ApplicationExitInfo.REASON_LOW_MEMORY, front, "editing a project"))
        assertEquals(CrashReason.MemoryExport, exitReason(ApplicationExitInfo.REASON_LOW_MEMORY, front, "exporting video"))
        assertNull(exitReason(ApplicationExitInfo.REASON_LOW_MEMORY, back, "exporting video"))
        assertNull(exitReason(ApplicationExitInfo.REASON_USER_REQUESTED, front, "home"))
        assertNull(exitReason(ApplicationExitInfo.REASON_EXIT_SELF, front, "home"))
        assertNull(exitReason(ApplicationExitInfo.REASON_SIGNALED, front, "home"))
    }

    @Test fun onlyNewExitsAreRecordedAndJavaCrashesOnce() {
        val front = RunningAppProcessInfo.IMPORTANCE_FOREGROUND
        val exits = listOf(
            Exit(5_000, ApplicationExitInfo.REASON_ANR, front, "home"),
            Exit(90_000, ApplicationExitInfo.REASON_CRASH, front, "home"),
            Exit(200_000, ApplicationExitInfo.REASON_CRASH, front, "home"),
            Exit(300_000, ApplicationExitInfo.REASON_CRASH_NATIVE, front, "exporting video"),
            Exit(400_000, ApplicationExitInfo.REASON_USER_REQUESTED, front, "home"),
        )
        val recorded = exitsToRecord(exits, seen = 10_000, logged = listOf(89_400))
        assertEquals(listOf(200_000L to CrashReason.Error, 300_000L to CrashReason.Engine), recorded.map { it.first.time to it.second })
        assertEquals(emptyList<Pair<Exit, CrashReason>>(), exitsToRecord(exits, seen = 400_000, logged = emptyList()))
    }

    @Test fun aNativeCrashListsTheThreadThatCrashedFirst() {
        fun varint(v: Long): ByteArray { var x = v; val out = ArrayList<Byte>(); while (true) { if (x < 128) { out += x.toByte(); return out.toByteArray() }; out += ((x and 127) or 128).toByte(); x = x ushr 7 } }
        fun num(field: Int, v: Long) = varint((field shl 3).toLong()) + varint(v)
        fun bytes(field: Int, b: ByteArray) = varint((field shl 3 or 2).toLong()) + varint(b.size.toLong()) + b
        fun text(field: Int, s: String) = bytes(field, s.toByteArray())
        fun frame(pc: Long, file: String, function: String = "") = bytes(4, num(1, pc) + (if (function.isEmpty()) ByteArray(0) else text(4, function) + num(5, 12)) + text(6, file) + text(8, "abc123"))
        fun thread(id: Int, name: String, vararg frames: ByteArray) = bytes(16, num(1, id.toLong()) + bytes(2, num(1, id.toLong()) + text(2, name) + frames.fold(ByteArray(0)) { a, b -> a + b }))
        val tombstone = num(5, 7154) + num(6, 7200) + bytes(10, num(1, 11) + text(2, "SIGSEGV") + text(4, "SEGV_MAPERR") + num(8, 1) + num(9, 0)) +
            bytes(15, text(1, "null pointer dereference")) +
            thread(7154, "app.absentmotion", frame(0x9f000, "/apex/com.android.runtime/lib64/bionic/libc.so", "__epoll_pwait")) +
            thread(7200, "am-render", frame(0, ""), frame(0x1a2b, "/data/app/~~x/app.absentmotion-y/base.apk!libamengine.so", "Renderer::draw"))
        val shown = tombstoneText(tombstone, 10_000)!!
        assertTrue(shown, shown.startsWith("SIGSEGV (SEGV_MAPERR), fault address 0x0\nCause: null pointer dereference\n\nCrashed thread 7200 am-render:\n"))
        assertTrue(shown, "#01 pc 0x1a2b base.apk!libamengine.so (Renderer::draw+12) (BuildId: abc123)" in shown)
        assertTrue(shown, shown.indexOf("am-render") < shown.indexOf("Thread 7154 app.absentmotion:"))
        assertNull(tombstoneText("not a tombstone".toByteArray(), 100))
    }

    @Test fun nativeTracesAreReducedToReadableText() {
        val bytes = byteArrayOf(10, 2) + "SIGABRT".toByteArray() + byteArrayOf(0, 18, 1) + "ab".toByteArray() + byteArrayOf(-1) +
            "libamengine.so".toByteArray() + byteArrayOf(0)
        assertEquals("SIGABRT\nlibamengine.so\n", readableStrings(bytes, 1000))
        assertEquals("SIGAB", readableStrings(bytes, 5))
    }

    @Test fun onlyTheLastTwentyLogsAreKeptNewestFirst() {
        val folder = Files.createTempDirectory("crashlogs").toFile()
        try {
            for (i in 1..25) writeCrash(folder, 1_000L * i, if (i % 2 == 0) CrashReason.Engine else CrashReason.Error, "head", "detail $i")
            writeCrash(folder, 25_000, CrashReason.Memory, "head", "same millisecond")
            File(folder, "77_SomethingNew.txt").writeText("from a newer version")
            val logs = crashEntries(folder)
            assertEquals(21, logs.size)
            assertEquals(listOf(25_001L, 25_000L, 24_000L), logs.take(3).map { it.time })
            assertEquals(CrashReason.Memory, logs[0].reason)
            assertEquals(CrashReason.Unknown, logs.last().reason)
            assertTrue(logs[0].file.readText().contains("Reason: Memory"))
            writeCrash(folder, 30_000, CrashReason.Storage, "head", "one more")
            assertEquals(20, crashEntries(folder).size)
            assertEquals(30_000L, crashEntries(folder).first().time)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun overlappingTasksNeverLeaveAStaleOneBehind() = kotlinx.coroutines.runBlocking {
        val first = kotlinx.coroutines.CompletableDeferred<Unit>()
        val second = kotlinx.coroutines.CompletableDeferred<Unit>()
        val screen = CrashLogs.doing
        val one = launch { CrashLogs.during("importing") { first.await() } }
        yield()
        assertEquals("importing", CrashLogs.doing)
        val two = launch { CrashLogs.during("exporting video") { second.await() } }
        yield()
        assertEquals("exporting video", CrashLogs.doing)
        first.complete(Unit)
        one.join()
        assertEquals("exporting video", CrashLogs.doing)
        second.complete(Unit)
        two.join()
        assertEquals(screen, CrashLogs.doing)
    }
    @Test fun breadcrumbsKeepTheLastThirtyActionsOldestFirst() {
        val ring = Ring<Int>(3)
        ring.add(1)
        ring.add(2)
        assertEquals(listOf(1, 2), ring.toList())
        (3..7).forEach(ring::add)
        assertEquals(listOf(5, 6, 7), ring.toList())
        (1..35).forEach { CrashLogs.note("step $it") }
        val actions = CrashLogs.snapshot().substringAfter("Last actions:\n").lines()
        assertEquals((6..35).map { "step $it" }, actions.map { it.substringAfter(' ') })
        assertTrue(actions[0], actions[0].matches(Regex("""\d\d:\d\d:\d\d step 6""")))
        val saved = parseSnapshot(snapshotText(4242, "editing a project", "Device: x\nLast actions:\n10:00:00 step"))!!
        assertEquals(4242, saved.pid)
        assertEquals("editing a project", saved.doing)
        assertEquals("Device: x\nLast actions:\n10:00:00 step", saved.context)
    }

    @Test fun theProjectSummaryCountsLayersVideosAndEffects() {
        val scene = Scene.parse("""
            <scene width="1080" height="1920" fps="30" totalTime="42500">
              <media uri="v1" width="1920" height="1080" />
              <media uri="v2" width="3840" height="2160" />
              <shape id="1" fillType="media" fillVideo="v1"><effect id="blur" /></shape>
              <shape id="2" fillType="media" fillVideo="v1" />
              <shape id="3" fillType="media" fillVideo="v2"><effect id="glow" /><effect id="blur" /></shape>
              <text id="4"><effect id="shake" /></text>
              <embedScene id="5"><scene width="100" height="100"><shape id="6" s=".rect"><effect id="blur" /></shape></scene></embedScene>
            </scene>
        """.trimIndent())
        assertEquals(
            "Project: 1080x1920, 30 fps, 0:42, 6 layers (video x3, group, shape, text)\n" +
                "Video files: 2 (1920x1080, 3840x2160)\n" +
                "Effects: blur x3, glow, shake",
            projectSummary(scene),
        )
        assertEquals("1080x1920, 30 fps, 0:42, 6 layers", projectBrief(scene))
    }

    @Test fun aJvmCrashLogNamesTheModuleOrSaysItIsNotInOne() {
        val text = File(TestData.root, "crash/jvm-crash-windows.txt").readText()
        val crash = parseHsErr(text)!!
        assertEquals(27532, crash.pid)
        assertEquals("5.3.2", crash.version)
        assertTrue(crash.ours && !crash.forProbe)
        assertEquals("app.absentmotion.pc.engine.DesktopNative.create", crash.javaFrames.first())
        assertEquals("Crashed at 0x00007ffdee0832fd, not in a listed module, while starting the engine, 3 s after the app started", crash.sentence())
        assertEquals(listOf("Intel", "NVIDIA"), crash.drivers)
        assertTrue(crash.others.toString(), crash.others.containsAll(listOf("Medal", "TikTok LIVE Studio", "Bandicam", "obs-studio-hook")))
        val shown = crash.text()
        assertTrue(shown, shown.contains("Problem: EXCEPTION_ACCESS_VIOLATION (0xc0000005), reading address 0x0000000000000000"))
        assertTrue(shown, shown.contains("Thread: am-engine"))
        assertFalse(shown, shown.contains("Someone"))
        val inDriver = parseHsErr(text.replace("0x00007ffdee0832fd", "0x00007ffddf670120"))!!
        assertEquals("Crashed in igd12umd64.dll (Intel graphics driver) while starting the engine, 3 s after the app started", inDriver.sentence())
        assertEquals("libamdesktop.dylib", parseHsErr(text.replace("# C  0x00007ffdee0832fd", "# C  [libamdesktop.dylib+0x1f2c]  am::Scene::draw()+0x2c"))!!.module)
        assertTrue(parseHsErr(text.replace("app.absentmotion.pc.MainKt", "app.absentmotion.pc.MainKt --gpu-probe"))!!.forProbe)
        assertNull(parseHsErr("plain text"))
    }

    @Test fun whatWasBeingDrawnIsOnlyAddedToItsOwnCrash() {
        val file = java.io.File.createTempFile("drawing", ".txt")
        try {
            file.writeText("pid=42\nWhile drawing: sending the preview to the graphics card, picture 7\nNative calls:\n  nvoglv64.dll+0x9ae6b0\n")
            assertEquals("While drawing: sending the preview to the graphics card, picture 7\nNative calls:\n  nvoglv64.dll+0x9ae6b0", drawingCrash(file, 42))
            assertEquals(null, drawingCrash(file, 43))
            assertEquals(null, drawingCrash(file, null))
        } finally { file.delete() }
        assertEquals(null, drawingCrash(file, 42))
    }

    @Test fun crashTextHidesTheHomeFolderAndTheReportFitsInADiscordMessage() {
        val folder = Files.createTempDirectory("crashlogs").toFile()
        try {
            writeCrash(folder, 1_000, CrashReason.Engine, "head", "C:\\Users\\Someone\\AppData\\Local\\AbsentMotion\\app.jsa\n/" + "Users/someone/Movies/a.mp4")
            val text = CrashLogs.text(crashEntries(folder).single())
            for (secret in listOf("Someone", "someone")) assertFalse(text, text.contains(secret))
            assertTrue(text, text.contains("~\\AppData\\Local\\AbsentMotion"))
            assertTrue(text, text.contains("~/Movies/a.mp4"))
        } finally {
            folder.deleteRecursively()
        }
        val long = (1..400).joinToString("\n") { "line $it of a long stack trace" }
        val fitted = fitReport("Most useful first\n$long")
        assertTrue(fitted.length < 4000)
        assertTrue(fitted.startsWith("Most useful first\nline 1 of"))
        assertTrue(fitted.endsWith("\n…"))
        assertEquals("short", fitReport("short"))
    }
}
