package app.absentmotion.pc

import app.absentmotion.desk.DeskOs
import app.absentmotion.engine.GpuGuard
import app.absentmotion.engine.NativeEngine
import app.absentmotion.library.CrashLogs
import app.absentmotion.pc.engine.DesktopNative
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GpuGuardTest {
    @Test fun graphicsSetupThatFailsTwiceInARowKeepsTheCpuWhileAProbeTimeoutAloneNeverLocksItAndSettingsCanTurnTheGraphicsCardBackOn() {
        val dir = File("build/gpu-guard").also { it.deleteRecursively(); it.mkdirs() }
        val starting = File(dir, "gpu-starting")
        repeat(3) { assertEquals(false to false, GpuGuard.softwareFor(dir, "5.4.4", probe = null)) }
        GpuGuard.record(dir, "5.4.4", true)
        starting.writeText("1")
        assertFalse(GpuGuard.probed(dir, "5.4.4"))
        assertEquals(false to false, GpuGuard.softwareFor(dir, "5.4.4", probe = true))
        assertEquals(true to true, GpuGuard.softwareFor(dir, "5.4.4", probe = true))
        starting.delete()
        assertTrue(GpuGuard.probed(dir, "5.4.4"))
        assertEquals(true to false, GpuGuard.softwareFor(dir, "5.4.4"))
        GpuGuard.allow(true, dir, "5.4.4")
        assertFalse(GpuGuard.probed(dir, "5.4.4"))
        assertEquals(false to false, GpuGuard.softwareFor(dir, "5.4.4"))
        starting.writeText("1")
        assertEquals(true to true, GpuGuard.softwareFor(dir, "5.4.4", probe = null))
        starting.delete()
        assertEquals(false to false, GpuGuard.softwareFor(dir, "5.4.4", probe = null))
        starting.writeText("1")
        assertEquals(true to true, GpuGuard.softwareFor(dir, "5.4.4", probe = null))
        starting.delete()
        assertEquals(true to false, GpuGuard.softwareFor(dir, "5.4.4"))
        GpuGuard.allow(true, dir, "5.4.4")
        assertEquals(false to false, GpuGuard.softwareFor(dir, "5.4.4"))
        GpuGuard.allow(false, dir, "5.4.4")
        assertEquals(true to false, GpuGuard.softwareFor(dir, "5.4.4"))
    }

    private fun crashFile(frame: String, method: String, command: String = "app.absentmotion.pc.MainKt") = """
        #
        # A fatal error has been detected by the Java Runtime Environment:
        #
        #  EXCEPTION_PRIV_INSTRUCTION (0xc0000096) at pc=0x00007fffbfd44637, pid=16428, tid=8772
        #
        # Problematic frame:
        # C  [$frame]
        #

        ---------------  S U M M A R Y ------------

        java_command: $command

        Native frames: (J=compiled Java code, j=interpreted, Vv=VM code, C=native code)
        C  [$frame]

        Java frames: (J=compiled Java code, j=interpreted, Vv=VM code)
        j  $method()V+0

    """.trimIndent()

    @Test fun twoDriverCrashesWhileDrawingKeepTheCpuUntilTheSwitchIsTurnedOnAndOtherCrashesDoNot() {
        val dir = File("build/gpu-drawing").also { it.deleteRecursively(); it.mkdirs() }
        val drawing = File(dir, "gpu-drawing")
        val log = File(dir, "hs_err_pid16428.log")
        val render = "app.absentmotion.pc.engine.DesktopNative.renderPreview"
        fun next(text: String?, version: String = "6.0.0", age: Long = -5_000L): Boolean {
            drawing.writeText("6.0.0")
            drawing.setLastModified(System.currentTimeMillis() - 60_000L)
            log.delete()
            text?.let { log.writeText(it); log.setLastModified(System.currentTimeMillis() + age) }
            return GpuGuard.crashedDrawing(dir, version, listOf(dir))
        }
        assertFalse(next(null))
        assertFalse(next(crashFile("libamdesktop.so+0x10", render)))
        assertFalse(next(crashFile("nvwgf2umx.dll+0x10", "org.jetbrains.skiko.redrawer.Direct3DRedrawer.draw")))
        assertFalse(next(crashFile("nvoglv64.dll+0x10", "org.jetbrains.skiko.redrawer.WindowsOpenGLRedrawer.draw")))
        assertFalse(next(crashFile("nvoglv64.dll+0x10", render, "app.absentmotion.pc.MainKt --gpu-probe")))
        assertFalse(next(crashFile("nvoglv64.dll+0x10", "some.other.App.run", "some.other.App")))
        assertFalse(next(crashFile("nvoglv64.dll+0x1234637", render), age = -120_000L))
        assertFalse(next(crashFile("nvoglv64.dll+0x1234637", render), version = "6.0.1"))
        assertEquals(false to false, GpuGuard.softwareFor(dir, "6.0.0"))
        File(dir, "gpu-starting").writeText("1")
        assertFalse(next(crashFile("nvoglv64.dll+0x1234637", render)))
        File(dir, "gpu-starting").delete()
        for (driver in listOf("nvoglv64.dll", "amdvlk64.dll", "igvk64.dll", "libvulkan_radeon.so", "libnvidia-glcore.so.610.88")) {
            assertTrue(driver, next(crashFile("$driver+0x1234637", render)))
            assertEquals(false to false, GpuGuard.softwareFor(dir, "6.0.0"))
            assertTrue(driver, next(crashFile("$driver+0x1234637", render)))
            assertEquals(true to false, GpuGuard.softwareFor(dir, "6.0.0"))
            GpuGuard.allow(true, dir, "6.0.0")
            assertEquals(false to false, GpuGuard.softwareFor(dir, "6.0.0"))
        }
    }

    @Test fun aDrawingCrashGetsOneMoreTryThenTheProcessorAndTheSwitchBringsTheCardBack() {
        val dir = File("build/gpu-restart").absoluteFile.also { it.deleteRecursively(); it.mkdirs() }
        fun start(): String {
            val binary = File(System.getProperty("java.home"), if (DeskOs.windows) "bin/java.exe" else "bin/java").path
            val options = java.lang.management.ManagementFactory.getRuntimeMXBean().inputArguments.filter { it.startsWith("-D") && !it.startsWith("-Dam.data=") && !it.startsWith("-Djava.io.tmpdir=") }
            val out = File(dir, "out.txt")
            val child = ProcessBuilder(listOf(binary) + options + listOf("-Dam.data=$dir", "-Djava.io.tmpdir=$dir", "-cp", System.getProperty("java.class.path"), "app.absentmotion.pc.GpuRestartChild")).redirectErrorStream(true).redirectOutput(out).start()
            assertTrue(child.waitFor(60, java.util.concurrent.TimeUnit.SECONDS))
            return out.readLines().last { it.startsWith("card ") }
        }
        val first = start()
        org.junit.Assume.assumeTrue(first == "card 1 software false")
        assertTrue(File(dir, "gpu-drawing").isFile)
        assertEquals("card 1 software false", start())
        val log = File(dir, "hs_err_pid16428.log")
        log.writeText(crashFile("nvoglv64.dll+0x1234637", "app.absentmotion.pc.engine.DesktopNative.renderPreview"))
        log.setLastModified(File(dir, "gpu-drawing").lastModified() + 1000)
        assertEquals("card 1 software false", start())
        log.setLastModified(File(dir, "gpu-drawing").lastModified() + 1000)
        repeat(2) { assertEquals("card 0 software true", start().replace("card 2", "card 0")) }
        assertFalse(File(dir, "gpu-drawing").exists())
        GpuGuard.allow(true, dir)
        assertEquals("card 1 software false", start())
    }

    @Test fun theProbeResultIsKeptForOneVersion() {
        val dir = File("build/gpu-record").also { it.deleteRecursively(); it.mkdirs() }
        assertFalse(GpuGuard.probed(dir, "5.3.3"))
        GpuGuard.record(dir, "5.3.3", true)
        assertTrue(GpuGuard.probed(dir, "5.3.3"))
        assertEquals(false to false, GpuGuard.softwareFor(dir, "5.3.3"))
        GpuGuard.record(dir, "5.3.4", false)
        assertTrue(GpuGuard.probed(dir, "5.3.4"))
        assertFalse(GpuGuard.probed(dir, "5.3.3"))
        assertEquals(true to false, GpuGuard.softwareFor(dir, "5.3.4"))
        assertFalse(GpuGuard.probed(dir, "5.3.5"))
        assertEquals(false to false, GpuGuard.softwareFor(dir, "5.3.5"))
    }

    @Test fun probeClearsInheritedJpackageLauncherMarker() {
        val env = linkedMapOf("_JPACKAGE_LAUNCHER" to "12345", "DISPLAY" to ":0")
        GpuGuard.probeEnvironment(env, mapOf("AM_GPU_PROBE_CRASH" to "1"))
        assertFalse("_JPACKAGE_LAUNCHER" in env)
        assertEquals(":0", env["DISPLAY"])
        assertEquals("1", env["AM_GPU_PROBE_CRASH"])
    }

    @Test fun aProbeChildThatCrashesHangsOrCannotStartNeverTakesTheAppDown() {
        val dir = File("build/gpu-probe").also { it.deleteRecursively(); it.mkdirs() }
        assertEquals(null, GpuGuard.probe(listOf(File(dir, "missing").absolutePath, GpuGuard.PROBE), dir, 2000))
        if (!DeskOs.windows) {
            val started = System.nanoTime()
            assertEquals(null, GpuGuard.probe(listOf("sleep", "30"), dir, 300))
            assertTrue(System.nanoTime() - started < 5_000_000_000L)
        }
        val child = GpuGuard.command()!!
        assertEquals(GpuGuard.PROBE, child.last())
        assertEquals(false, GpuGuard.probe(child, dir, 30000, mapOf("AM_GPU_PROBE_CRASH" to "1")))
        assertTrue(dir.listFiles().orEmpty().any { it.name.startsWith("hs_err") })
        assertEquals(true, GpuGuard.probe(child, dir, 30000))
    }

    @Test fun theEngineTellsCrashLogsWhichGpuItPicked() {
        NativeEngine().use {
            val picked = if (DesktopNative.gpuState() == 1) DesktopNative.gpuName() else "none, drawing on the CPU"
            assertTrue(picked.isNotBlank())
            assertEquals(picked, CrashLogs.gpu)
        }
    }
}

object GpuRestartChild {
    @JvmStatic fun main(args: Array<String>) {
        NativeEngine().use { println("card ${DesktopNative.gpuState()} software ${GpuGuard.software}") }
        System.out.flush()
        Runtime.getRuntime().halt(0)
    }
}
