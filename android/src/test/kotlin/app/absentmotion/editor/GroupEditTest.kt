package app.absentmotion.editor

import app.absentmotion.R
import app.absentmotion.model.Layer
import app.absentmotion.model.NumberRef
import app.absentmotion.model.PropRef
import app.absentmotion.model.Scene
import app.absentmotion.model.ValueLink
import app.absentmotion.model.XmlNode
import app.absentmotion.sceneOf
import app.absentmotion.shapeNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupEditTest {
    private fun at(x: Float, y: Float) = XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to "$x,$y,0"))))

    private fun leaf(id: Long, start: Int, end: Int, x: Float, y: Float, media: String? = null) =
        shapeNode(id = id, start = start, end = end, attrs = buildMap { put("label", "L$id"); media?.let { put("fillImage", it); put("fillType", "media") } }, children = listOf(at(x, y)))

    private fun media(uri: String) = XmlNode("media", mapOf("uri" to uri, "type" to "image/png"))

    private val start = Scene(sceneOf(media("file:///a.png"), leaf(1, 0, 3000, 100f, 100f, "file:///a.png"), leaf(2, 1000, 2500, 200f, 300f), leaf(3, 1500, 4000, 50f, 60f), width = 1080, height = 1920).node.with("totalTime", "4000"))

    @Test fun openingAGroupShowsItsLayersAndProjectMedia() {
        val grouped = start.grouped(setOf(1, 2), null, 100, "G")
        val inside = grouped.focused(listOf(100))
        assertNotNull(inside)
        assertEquals(listOf(1L, 2L), inside!!.layers.map { it.id })
        assertEquals(listOf(0, 1000), inside.layers.map { it.startTime })
        assertTrue(inside.media.any { it.uri == "file:///a.png" })
        assertNull(grouped.focused(listOf(1)))
        assertEquals(emptyList<Long>(), grouped.openablePath(listOf(999)))
    }

    @Test fun editsInsideAGroupGoBackIntoTheGroup() {
        val grouped = start.grouped(setOf(1, 2), null, 100, "G")
        val inside = grouped.focused(listOf(100))!!
        val edited = inside.update(2) { it.withLabel("Renamed") }.withMedia(app.absentmotion.model.MediaDeclaration(media("file:///b.png")))
            .add(Layer(leaf(9, 0, 500, 10f, 10f, "file:///b.png")), emptyList())
        val back = grouped.withFocused(listOf(100), edited)
        assertEquals(grouped.layers.map { it.id }, back.layers.map { it.id })
        val group = back.layer(100)!!.nested!!
        assertEquals("Renamed", group.layer(2)!!.label)
        assertNotNull(group.layer(9))
        assertTrue("new media is declared at the top", back.media.any { it.uri == "file:///b.png" })
        assertTrue("project media is not copied into the group", group.media.none { it.uri == "file:///a.png" })
        assertEquals(1, back.media.count { it.uri == "file:///a.png" })
    }

    @Test fun deletingTheLastUserOfAPictureInsideAGroupDropsThePicture() {
        val grouped = start.grouped(setOf(1, 2), null, 100, "G")
        val inside = grouped.focused(listOf(100))!!
        assertTrue(grouped.withFocused(listOf(100), inside.update(2) { it.withLabel("Kept") }).media.any { it.uri == "file:///a.png" })
        assertTrue(grouped.withFocused(listOf(100), inside.remove(1)).media.none { it.uri == "file:///a.png" })
    }

    @Test fun nestedGroupsOpenAndWriteBack() {
        val inner = start.grouped(setOf(1, 2), null, 100, "G1")
        val outer = inner.grouped(setOf(100, 3), null, 200, "G2")
        val path = listOf(200L, 100L)
        val deep = outer.focused(path)!!
        assertEquals(setOf(1L, 2L), deep.layers.map { it.id }.toSet())
        val back = outer.withFocused(path, deep.update(1) { it.withLabel("Deep") })
        assertEquals("Deep", back.layer(200)!!.nested!!.layer(100)!!.nested!!.layer(1)!!.label)
    }

    @Test fun ungroupLetsGoOfACameraThatLookedAtTheGroup() {
        val grouped = start.grouped(setOf(1, 2), null, 100, "G").update(3) { it.copy(node = it.node.with("lookAt", "100")) }
        assertNull(grouped.ungrouped(100)!!.layer(3)!!.node["lookAt"])
    }

    @Test fun ungroupPutsLayersBackWhereTheyWere() {
        val grouped = start.grouped(setOf(1, 2), null, 100, "G")
        val back = grouped.ungrouped(100)!!
        assertNull(back.layer(100))
        assertEquals(listOf(1L, 2L, 3L), back.layers.map { it.id })
        for (id in listOf(1L, 2L, 3L)) {
            val before = start.layer(id)!!
            val after = back.layer(id)!!
            assertEquals("start of $id", before.startTime, after.startTime)
            assertEquals("end of $id", before.endTime, after.endTime)
            assertEquals("x of $id", before.location[0], after.location[0], 0.01f)
            assertEquals("y of $id", before.location[1], after.location[1], 0.01f)
        }
        assertEquals(1, back.media.count { it.uri == "file:///a.png" })
    }

    @Test fun ungroupOfASplitGroupKeepsTheVisiblePart() {
        val grouped = start.grouped(setOf(1, 2), null, 100, "G")
        val second = grouped.update(100) { Layer(it.node.with("startTime", "1500").with("inTime", "1500")) }
        val back = second.ungrouped(100)!!
        assertEquals(1500 to 3000, back.layer(1)!!.let { it.startTime to it.endTime })
        assertEquals(1500 to 2500, back.layer(2)!!.let { it.startTime to it.endTime })
        val first = grouped.update(100) { Layer(it.node.with("endTime", "800")) }.ungrouped(100)!!
        assertEquals(0 to 800, first.layer(1)!!.let { it.startTime to it.endTime })
        assertNull(first.layer(2))
    }

    @Test fun ungroupKeepsAMovedGroupsPlacement() {
        val grouped = start.grouped(setOf(1, 2), null, 100, "G")
        val group = grouped.layer(100)!!
        val moved = grouped.update(100) { Layer(it.node.withChild("transform", at(540f + 40f, 960f - 20f))) }
        assertTrue(!moved.ungroupLosesStyle(100))
        val back = moved.ungrouped(100)!!
        assertEquals(start.layer(1)!!.location[0] + 40f, back.layer(1)!!.location[0], 0.5f)
        assertEquals(start.layer(1)!!.location[1] - 20f, back.layer(1)!!.location[1], 0.5f)
        assertEquals(group.startTime, back.layers.filter { it.id in setOf(1L, 2L) }.minOf { it.startTime })
    }

    @Test fun ungroupKeepsALayerThatFollowedTheGroupMovingWithItAndDropsLinksToTheGroup() {
        val sliding = XmlNode("transform", children = listOf(XmlNode("location", children = listOf(
            XmlNode("kf", linkedMapOf("t" to "0", "v" to "100,50,0")), XmlNode("kf", linkedMapOf("t" to "1", "v" to "400,50,0"))))))
        val linked = XmlNode("transform", children = listOf(XmlNode("opacity", mapOf("value" to "1"), listOf(
            ValueLink(100, NumberRef(PropRef.Opacity)).node(0)))))
        val grouped = start.grouped(setOf(1, 2), null, 100, "G").update(100) { Layer(it.node.withChild("transform", sliding)) }
        val before = Scene(grouped.node.copy(children = grouped.node.children +
            shapeNode(id = 4, start = 0, end = 3000, parent = 100, children = listOf(at(10f, 10f))) +
            shapeNode(id = 5, start = 0, end = 3000, children = listOf(linked))))
        val back = before.ungrouped(100)!!
        assertNull(back.layer(4)!!.node["parent"])
        for (ms in listOf(0, 750, 1500, 3000)) {
            val was = before.place(before.layer(4)!!, ms)
            val now = back.place(back.layer(4)!!, ms)
            assertEquals("x at $ms", was.x, now.x, 0.5f)
            assertEquals("y at $ms", was.y, now.y, 0.5f)
        }
        assertNull(back.layer(5)!!.node.child("transform")!!.child("opacity")!!.child("valueLink"))
    }

    @Test fun ungroupKeepsLayersFollowingANullInsideTheGroup() {
        val swinging = XmlNode("transform", children = listOf(XmlNode("location", children = listOf(
            XmlNode("kf", linkedMapOf("t" to "0", "v" to "300,400,0")), XmlNode("kf", linkedMapOf("t" to "1", "v" to "500,400,0"))))))
        val before = Scene(sceneOf(shapeNode("nullobj", id = 6, end = 3000, children = listOf(swinging)),
            shapeNode(id = 7, end = 3000, parent = 6, children = listOf(at(10f, 0f))), width = 1080, height = 1920).node.with("totalTime", "3000"))
        val moved = before.grouped(setOf(6, 7), null, 100, "G").update(100) { Layer(it.node.withChild("transform", at(540f + 40f, 960f - 20f))) }
        val back = moved.ungrouped(100)!!
        assertEquals("6", back.layer(7)!!.node["parent"])
        for (ms in listOf(0, 1500, 3000)) {
            val was = before.place(before.layer(7)!!, ms)
            val now = back.place(back.layer(7)!!, ms)
            assertEquals("x at $ms", was.x + 40f, now.x, 0.5f)
            assertEquals("y at $ms", was.y - 20f, now.y, 0.5f)
        }
    }

    @Test fun ungroupOfAScaledGroupKeepsTheSizeOfALayerThatLocksItsParentsScale() {
        val helper = XmlNode("effect", linkedMapOf("id" to "absent.parenthelper"), listOf(XmlNode("property", linkedMapOf("name" to "scaleMode", "type" to "int", "value" to "1"))))
        val before = Scene(sceneOf(shapeNode("nullobj", id = 6, end = 3000, children = listOf(at(300f, 400f))),
            shapeNode(id = 7, end = 3000, parent = 6, children = listOf(at(10f, 0f), helper)), width = 1080, height = 1920).node.with("totalTime", "3000"))
        val big = before.grouped(setOf(6, 7), null, 100, "G").update(100) { g ->
            Layer(g.node.withChild("transform", XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to "540,960,0")), XmlNode("scale", mapOf("value" to "2,2"))))))
        }
        val back = big.ungrouped(100)!!
        assertEquals(2f, back.place(back.layer(7)!!, 0).sx, 0.01f)
        assertEquals(2f, back.place(back.layer(6)!!, 0).sx, 0.01f)
    }

    @Test fun ungroupOfAGroupStretchedOneWayKeepsAChildOfATurnedNullInPlace() {
        val turned = XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to "300,400,0")), XmlNode("rotation", mapOf("value" to "90"))))
        val before = Scene(sceneOf(shapeNode("nullobj", id = 6, end = 3000, children = listOf(turned)),
            shapeNode(id = 7, end = 3000, parent = 6, children = listOf(at(20f, 0f))), width = 1080, height = 1920).node.with("totalTime", "3000"))
        val wide = before.grouped(setOf(6, 7), null, 100, "G").update(100) { g ->
            Layer(g.node.withChild("transform", XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to "540,960,0")), XmlNode("scale", mapOf("value" to "2,1"))))))
        }
        val back = wide.ungrouped(100)!!
        val was = before.place(before.layer(7)!!, 0)
        val now = back.place(back.layer(7)!!, 0)
        assertEquals(540f + 2f * (was.x - 540f), now.x, 0.5f)
        assertEquals(was.y, now.y, 0.5f)
    }

    @Test fun aRenumberedGroupWithItsOwnNoiseSeedIsStillPlain() {
        val grouped = start.grouped(setOf(1, 2), null, 100, "G").update(100) { Layer(it.node.with("noiseId", "5")) }
        assertTrue(!grouped.ungroupLosesStyle(100))
    }

    @Test fun ungroupOfAStyledGroupAsksFirstAndStillWorks() {
        val grouped = start.grouped(setOf(1, 2), null, 100, "G").update(100) { Layer(it.node.with("opacity", "0.5")) }
        assertTrue(grouped.ungroupLosesStyle(100))
        val back = grouped.ungrouped(100)!!
        assertEquals(listOf(1L, 2L, 3L), back.layers.map { it.id })
    }

    @Test fun aGroupWithThreeDLayersIsNotUngroupedAndKeepsItsLook() {
        val tilted = start.update(2) { it.withTilt(10f, 0f) }.grouped(setOf(1, 2), null, 100, "G").update(100) { Layer(it.node.with("opacity", "0.5")) }
        assertTrue(!tilted.layer(100)!!.canUngroup)
        assertNull(tilted.ungrouped(100))
        val camera = start.grouped(setOf(1, 2), null, 100, "G").update(100) { g ->
            Layer(g.node.withChild("scene", g.nested!!.add(Layer(shapeNode("camera", id = 7, end = 1000))).node))
        }
        assertTrue(!camera.layer(100)!!.canUngroup)
        assertNull(camera.ungrouped(100))
        val deep = start.grouped(setOf(1, 2), null, 100, "G").update(100) { Layer(it.node.withChild("transform", XmlNode("transform", children = listOf(XmlNode("location", mapOf("value" to "540,960,-200")))))) }
        assertTrue(!deep.layer(100)!!.canUngroup)
        assertNull(deep.ungrouped(100))
        assertTrue(start.grouped(setOf(1, 2), null, 100, "G").layer(100)!!.canUngroup)
    }

    @Test fun ungroupAsksWhenAMaskClipsTheGroup() {
        val grouped = start.grouped(setOf(1, 2), null, 100, "G")
        assertTrue(!grouped.ungroupLosesStyle(100))
        val masked = grouped.update(3) { Layer(it.node.with("clippingMask", "true")) }
        assertTrue(masked.ungroupLosesStyle(100))
        assertEquals(R.string.ungroup_mask_above, masked.ungroupQuestion(100))
        assertEquals(R.string.ungroup_loses_style, masked.update(100) { it.withTilt(5f, 0f) }.ungroupQuestion(100))
    }

    @Test fun ungroupDoesNotAskForATrimmedSplitOrFastGroup() {
        val grouped = start.grouped(setOf(1, 2), null, 100, "G")
        val split = grouped.update(100) { Layer(it.node.with("startTime", "1500").with("inTime", "1500").with("retimeLength", "3000")) }
        assertTrue(!split.ungroupLosesStyle(100))
        assertTrue(!grouped.update(100) { Layer(it.node.with("speed", "2").with("endTime", "1500")) }.ungroupLosesStyle(100))
        assertTrue(grouped.update(100) { Layer(it.node.with("speed", "2").withChild("speedMap", XmlNode.parse("""<speedMap><kf t="0" v="1"/><kf t="1" v="2"/></speedMap>"""))) }.ungroupLosesStyle(100))
        assertTrue(grouped.update(100) { it.withTilt(5f, 0f) }.ungroupLosesStyle(100))
    }

    @Test fun ungroupOfAFastGroupKeepsEveryLayerAndShortensIt() {
        val fast = start.grouped(setOf(1, 2), null, 100, "G").update(100) { Layer(it.node.with("speed", "2").with("endTime", "1500")) }
        val back = fast.ungrouped(100)!!
        assertEquals(0 to 1500, back.layer(1)!!.let { it.startTime to it.endTime })
        assertEquals(500 to 1250, back.layer(2)!!.let { it.startTime to it.endTime })
        assertEquals(back.layers.maxOf { it.endTime }, back.totalTime)
    }

    @Test fun ungroupOfAFastGroupKeepsKeyframesAtTheSameShareOfTheLayer() {
        val keyed = start.update(1) { l ->
            val spin = app.absentmotion.model.XmlNode.parse("""<rotation value="0"><kf t="0" v="0"/><kf t="1" v="90"/></rotation>""")
            Layer(l.node.withChild("transform", (l.node.child("transform") ?: app.absentmotion.model.XmlNode("transform")).withChild("rotation", spin)))
        }
        val fast = keyed.grouped(setOf(1, 2), null, 100, "G").update(100) { Layer(it.node.with("speed", "2").with("endTime", "1500")) }
        val keys = fast.ungrouped(100)!!.layer(1)!!.node.child("transform")!!.child("rotation")!!.children.filter { it.name == "kf" }.map { it["t"]!!.toFloat() }
        assertEquals(listOf(0f, 1f), keys)
    }
}
