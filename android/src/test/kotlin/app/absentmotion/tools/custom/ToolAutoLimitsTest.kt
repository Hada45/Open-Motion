package app.absentmotion.tools.custom

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ToolAutoLimitsTest {
    private var now = 1_000_000L

    @After fun reset() { AutoLimits.clock = System::currentTimeMillis }

    private fun count(tool: String, kind: String): Int {
        AutoLimits.clock = { now }
        var n = 0
        try { while (n < 1000) { AutoLimits.take(tool, kind); n++ } } catch (_: ToolStop) {}
        return n
    }

    @Test fun automaticRunsGetALimitPerToolAndMinute() {
        assertEquals(10, count("a", "save"))
        assertEquals(60, count("a", "fetch"))
        assertEquals(5, count("a", "download"))
        assertEquals(10, count("b", "save"))
        now += 61_000
        assertEquals(10, count("a", "save"))
    }

    @Test fun theDocsNameTheLimits() {
        val docs = java.io.File("../docs/TOOLS.md").readText()
        assertTrue("${count("d", "save")} saves, ${count("d", "fetch")} requests and ${count("d", "download")} downloads per tool and minute" in docs)
    }

    @Test fun theLimitMessageSaysWhatHappened() {
        AutoLimits.clock = { now }
        repeat(5) { AutoLimits.take("c", "download") }
        try { AutoLimits.take("c", "download"); fail() } catch (e: ToolStop) { assertEquals("too many downloads a minute", e.message) }
    }
}
