package app.absentmotion.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedCurvesTest {
    private val ease = "cubicBezier 0.25 0.1 0.25 1.0"

    @Test fun savesOnceAndNamesThem() {
        val one = SavedCurves.with(emptyList(), ease)
        assertEquals(listOf(SavedCurve("Curve 1", ease)), one)
        assertEquals(one, SavedCurves.with(one, ease))
        assertEquals(listOf("Curve 1", "Curve 2"), SavedCurves.with(one, "cubicBezier 0.0 0.0 1.0 1.0").map { it.name })
    }

    @Test fun renameAndDelete() {
        val list = SavedCurves.with(SavedCurves.with(emptyList(), ease), "cubicBezier 0.0 0.0 1.0 1.0")
        val renamed = SavedCurves.renamed(list, list[0], "  Snappy  ")
        assertEquals("Snappy", renamed[0].name)
        assertEquals(list, SavedCurves.renamed(list, list[0], "   "))
        assertEquals(listOf(list[1]), SavedCurves.without(list, list[0]))
    }

    @Test fun badDataIsIgnored() {
        assertEquals(emptyList<SavedCurve>(), SavedCurves.decode(null))
        assertEquals(emptyList<SavedCurve>(), SavedCurves.decode("not json"))
        assertEquals(emptyList<SavedCurve>(), SavedCurves.decode("{\"a\":1}"))
        val text = """[{"n":"Good","e":"$ease"},{"n":"","e":"$ease"},{"n":"Evil","e":"rm -rf /; drop"},{"n":"Words","e":"banana split"},{"e":"$ease"},5,{"n":"Long","e":"${"1 ".repeat(200)}"}]"""
        assertEquals(listOf(SavedCurve("Good", ease)), SavedCurves.decode(text))
        assertFalse(SavedCurves.valid(""))
        assertTrue(SavedCurves.valid("linear"))
        val many = SavedCurves.decode("[" + List(500) { """{"n":"c$it","e":"$ease"}""" }.joinToString(",") + "]")
        assertEquals(SavedCurves.MAX, many.size)
    }

    @Test fun roundTrips() {
        val list = listOf(SavedCurve("A \"quoted\" name", ease))
        assertEquals(list, SavedCurves.decode(SavedCurves.encode(list)))
    }
}
