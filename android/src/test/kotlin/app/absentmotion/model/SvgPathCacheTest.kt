package app.absentmotion.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class SvgPathCacheTest {
    @Test fun repeatedPathHitsCacheAndEvictsBeyondLimit() {
        SvgPathCache.clear()
        val d = "M 0 0 L 10 0 L 10 10 Z"
        val first = parseSvgPath(d)
        val second = parseSvgPath(d)
        assertSame(first, second)
        assertEquals(1, SvgPathCache.size())

        for (i in 0 until 200) {
            parseSvgPath("M 0 0 L $i 0 L $i 10 Z")
        }
        assertEquals(128, SvgPathCache.size())
        SvgPathCache.clear()
        assertEquals(0, SvgPathCache.size())
    }
}
