package app.absentmotion

import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import app.absentmotion.model.withEffectAdded
import app.absentmotion.model.withEffectsPasted
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ParticularOcclusionRulesTest {
    @Test
    fun particularPropertiesRoundTripPreservingShowSourceAndAddMode() {
        val xml = """<scene width="400" height="400" fps="30" totalTime="2000">
            <shape id="1" startTime="0" endTime="2000" fillType="color" s=".rect">
                <transform><location value="200,200,0"/></transform>
                <property name="size" type="vec2" value="180,180"/>
                <fillColor value="#ffff0000"/>
                <effect id="absent.particular">
                    <property name="rate" type="float" value="120"/>
                    <property name="showSource" type="float" value="1"/>
                    <property name="addMode" type="float" value="0"/>
                    <property name="posZ" type="float" value="0.25"/>
                </effect>
            </shape>
        </scene>"""
        val scene = Scene.parse(xml)
        val roundTripped = Scene.parse(scene.toXml())
        val layer = roundTripped.layer(1)!!
        val eff = layer.node.children.first { it.name == "effect" && it["id"] == "absent.particular" }
        val props = eff.children.filter { it.name == "property" }.associate { it["name"] to it["value"] }
        assertEquals("120", props["rate"])
        assertEquals("1", props["showSource"])
        assertEquals("0", props["addMode"])
        assertEquals("0.25", props["posZ"])
        assertTrue(layer.mixesPieces)
    }

    @Test
    fun legacyTwoDSceneKeepsDepthOrderFalse() {
        val legacy = Scene.parse("""<scene width="400" height="400" fps="30" totalTime="1000"><shape id="1" /><shape id="2" /></scene>""")
        assertFalse(legacy.depthOrder)
        assertFalse(legacy.pieceOrder)
        assertTrue(legacy.layers.all { it.mixesPieces })
    }

    @Test
    fun particularWithDisabledMixPiecesRoundTrips() {
        val xml = """<scene width="400" height="400" fps="30" totalTime="1000" depthOrder="true">
            <shape id="1" mixPieces="false">
                <effect id="absent.particular">
                    <property name="showSource" type="float" value="1"/>
                </effect>
            </shape>
        </scene>"""
        val parsed = Scene.parse(xml)
        assertEquals("false", parsed.layer(1)!!.node["mixPieces"])
        assertFalse(parsed.layer(1)!!.mixesPieces)
    }

    @Test
    fun addingParticularAutomaticallyEnablesPieceMixing() {
        val base = Scene.parse("""<scene width="400" height="400" fps="30" totalTime="1000"><shape id="1" /></scene>""")
        assertFalse(base.depthOrder)
        assertFalse(base.pieceOrder)

        val withBlur = base.withEffectAdded(1, XmlNode("effect", mapOf("id" to "absent.blur")))
        assertFalse(withBlur.pieceOrder)

        val withParticular = base.withEffectAdded(1, XmlNode("effect", mapOf("id" to "absent.particular")))
        assertTrue(withParticular.depthOrder)
        assertTrue(withParticular.pieceOrder)
        assertTrue(withParticular.mixing(withParticular.layer(1)!!))

        val optedOut = withParticular.withMixing(1, false)
        assertEquals("false", optedOut.layer(1)!!.node["mixPieces"])
        assertFalse(optedOut.mixing(optedOut.layer(1)!!))

        val pasted = base.withEffectsPasted(setOf(1L), listOf(XmlNode("effect", mapOf("id" to "absent.particular"))))
        assertTrue(pasted.depthOrder)
        assertTrue(pasted.pieceOrder)
        assertTrue(pasted.mixing(pasted.layer(1)!!))
    }
}
