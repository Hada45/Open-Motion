package app.absentmotion.editor

import app.absentmotion.model.Easing
import app.absentmotion.model.ExprContext
import app.absentmotion.model.Expressions
import app.absentmotion.model.Layer
import app.absentmotion.model.PropRef
import app.absentmotion.model.XmlNode
import app.absentmotion.model.expression
import app.absentmotion.model.keyframes
import app.absentmotion.model.valueAt
import app.absentmotion.model.withExpression
import app.absentmotion.ui.editor.panels.CurveChannels
import app.absentmotion.ui.editor.panels.channelKeys
import app.absentmotion.ui.editor.panels.curveChannelsFor
import app.absentmotion.ui.editor.panels.withCurveKeyframesDeleted
import app.absentmotion.ui.editor.panels.withCurveKeyframesShifted
import app.absentmotion.ui.editor.panels.withCurveSegmentsEasing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ExpressionsAndGraphTest {
    @Test fun arithmeticVariablesAndMathFunctions() {
        val ctx = ExprContext(t = 0.5f, durationSec = 2f, baseValue = 10f, seed = 42L)
        assertEquals(20f, Expressions.eval("value + 10", ctx)!!, 1e-4f)
        assertEquals(1f, Expressions.eval("time", ctx)!!, 1e-4f)
        assertEquals(2f, Expressions.eval("duration", ctx)!!, 1e-4f)
        assertEquals(10f, Expressions.eval("clamp(50, 0, 10)", ctx)!!, 1e-4f)
        assertEquals(50f, Expressions.eval("linear(0.5, 0, 1, 0, 100)", ctx)!!, 1e-4f)
        assertEquals(0.5f, Expressions.eval("smoothstep(0, 1, 0.5)", ctx)!!, 1e-4f)
        assertEquals(0f, Expressions.eval("10 / 0", ctx)!!, 1e-4f)
        assertEquals(42f, Expressions.eval("index", ctx)!!, 1e-4f)
        assertNull(Expressions.validate("wiggle(2, 30)"))
        assertNotNull(Expressions.validate("unknownFn(1)"))
        assertNotNull(Expressions.validate("wiggle(2"))
    }

    @Test fun wiggleIsDeterministicAndBounded() {
        val ctx = ExprContext(t = 0.35f, durationSec = 2f, baseValue = 100f, seed = 7L, component = 0)
        val a = Expressions.eval("wiggle(3, 40)", ctx)!!
        val b = Expressions.eval("wiggle(3, 40)", ctx)!!
        assertEquals(a, b, 0f)
        assertTrue(a in 60f..140f)
        val y = Expressions.eval("wiggle(3, 40)", ctx.copy(component = 1))!!
        assertNotEquals(a, y)
    }

    @Test fun loopOutModesMatchExpectations() {
        val sample: (Float) -> Float = { nt -> (nt.coerceIn(0f, 0.5f) / 0.5f) * 100f }
        val base = ExprContext(t = 0.75f, durationSec = 2f, baseValue = 100f, firstKeyT = 0f, lastKeyT = 0.5f, keyCount = 2, sampleAt = sample)
        assertEquals(50f, Expressions.eval("""loopOut("cycle")""", base)!!, 0.5f)
        assertEquals(50f, Expressions.eval("""loopOut("pingpong")""", base)!!, 0.5f)
        assertEquals(150f, Expressions.eval("""loopOut("offset")""", base)!!, 0.5f)
        assertEquals(150f, Expressions.eval("""loopOut("continue")""", base)!!, 1.0f)
    }

    @Test fun bounceAndDelayEvaluateCleanly() {
        val sample: (Float) -> Float = { nt -> (nt.coerceIn(0f, 0.5f) / 0.5f) * 100f }
        val bounceCtx = ExprContext(t = 0.58f, durationSec = 2f, baseValue = 100f, firstKeyT = 0f, lastKeyT = 0.5f, prevKeyT = 0.5f, keyCount = 2, sampleAt = sample)
        val bounced = Expressions.eval("bounce(0.10, 3, 5)", bounceCtx)!!
        assertTrue(abs(bounced - 100f) > 0.1f)

        val delayCtx = ExprContext(t = 0.5f, durationSec = 2f, baseValue = 100f, sampleAt = sample)
        assertEquals(50f, Expressions.eval("delay(0.5)", delayCtx)!!, 0.5f)
        assertEquals(50f, Expressions.eval("valueAtTime(0.5)", delayCtx)!!, 0.5f)
    }

    @Test fun xmlNodeValueAtEvaluatesExpressionAttribute() {
        val node = XmlNode("opacity", linkedMapOf("value" to "0.5")).withExpression("value + sin(time * 0) + 0.25")
        assertEquals("value + sin(time * 0) + 0.25", node.expression())
        assertEquals(0.75f, node.valueAt(0.5f, 2f, 1L)!!.toFloat(), 1e-4f)
        assertEquals("", node.withExpression("").expression())
    }

    @Test fun graphChannelsGroupShiftBatchEaseAndDelete() {
        val layer = Layer(
            XmlNode(
                "shape",
                linkedMapOf("id" to "10", "startTime" to "0", "endTime" to "2000", "s" to ".rect"),
                listOf(
                    XmlNode(
                        "transform",
                        children = listOf(
                            XmlNode("locationX", children = listOf(
                                XmlNode("kf", linkedMapOf("t" to "0.0", "v" to "0")),
                                XmlNode("kf", linkedMapOf("t" to "0.3", "v" to "100")),
                                XmlNode("kf", linkedMapOf("t" to "0.6", "v" to "200")),
                                XmlNode("kf", linkedMapOf("t" to "0.9", "v" to "300")),
                            )),
                        ),
                    ),
                ),
            ),
        )
        val channels = layer.curveChannelsFor(PropRef.effect(0, "strength"))
        assertEquals(PropRef.Kind.Effect, channels.first().ref.kind)
        assertTrue(channels.any { it.ref == PropRef.LocationX })
        assertTrue(channels.any { it.ref == PropRef.Scale })
        assertTrue(channels.any { it.ref == PropRef.Opacity })

        val chX = channels.first { it.ref == PropRef.LocationX }
        val shifted = layer.withCurveKeyframesShifted(chX, setOf(1, 2), dt = 0.5f, dv = 50f)
        val k = shifted.channelKeys(chX)
        assertEquals(0.0f, k[0].first, 1e-3f)
        assertEquals(0.9f, k[3].first, 1e-3f)
        assertTrue(k[2].first < k[3].first) // clamped safely inside unselected neighbor
        assertEquals(150f, k[1].second, 0.1f)
        assertEquals(250f, k[2].second, 0.1f)

        val eased = shifted.withCurveSegmentsEasing(chX, setOf(1, 2), Easing("cubicBezier", listOf(0.42f, 0f, 0.58f, 1f)))
        assertEquals("cubicBezier 0.42 0.0 0.58 1.0", eased.element(PropRef.LocationX)!!.keyframes[1].e)
        assertEquals("cubicBezier 0.42 0.0 0.58 1.0", eased.element(PropRef.LocationX)!!.keyframes[2].e)

        val deleted = eased.withCurveKeyframesDeleted(chX, setOf(1, 2))
        assertEquals(2, deleted.channelKeys(chX).size)
        assertEquals(2, CurveChannels.count { it.ref == PropRef.Tilt })
    }
}
