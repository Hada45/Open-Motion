package app.absentmotion.media

import app.absentmotion.Judge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.lang.management.ManagementFactory

class PreviewCopyLoadTest {
    private val cpu = ManagementFactory.getOperatingSystemMXBean() as com.sun.management.OperatingSystemMXBean

    @Test fun makingAPreviewCopyLeavesTheComputerMostlyFree() {
        val clip = File("build/load-4k.mp4").absoluteFile
        if (!clip.isFile) ProcessBuilder(Judge.ffmpeg, "-v", "error", "-y", "-f", "lavfi", "-i", "testsrc2=s=3840x2160:r=30:d=12", "-vf", "noise=alls=12:allf=t", "-pix_fmt", "yuv420p", "-c:v", "libx264", "-preset", "veryfast", "-b:v", "40M", clip.path)
            .redirectErrorStream(true).start().waitFor()
        assumeTrue(clip.length() > 0)
        val cores = Runtime.getRuntime().availableProcessors()
        val out = File("build/load-copy.mp4").absoluteFile
        val used = cpu.processCpuTime
        val from = System.nanoTime()
        val problem = FfampNative.compress(clip.path, out.path, 0, 0, 960, 540, 0, 4_000_000, 0, 0, true, true) { true }
        val seconds = (System.nanoTime() - from) / 1e9
        val busy = (cpu.processCpuTime - used) / 1e9 / seconds
        println("COPY %.1f s, %.1f of %d cores busy = %.0f%% of the computer".format(seconds, busy, cores, 100 * busy / cores))
        assertEquals(null, problem?.ifBlank { null })
        assertTrue("$busy of $cores cores busy", busy <= maxOf(2.0, cores * 0.35))
    }
}
