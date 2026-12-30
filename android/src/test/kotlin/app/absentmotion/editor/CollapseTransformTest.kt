package app.absentmotion.editor

import app.absentmotion.desk.Shortcut
import app.absentmotion.model.Scene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CollapseTransformTest {
    private fun sampleScene(): Scene = Scene.parse(
        """<scene title="Test" width="1080" height="1080" fps="30" totalTime="1000" depthOrder="true">
            <embedScene id="1" label="Group 1" startTime="0" endTime="1000">
                <transform><location value="540,540,0"/></transform>
                <scene width="1080" height="1080" fps="30" totalTime="1000" precompose="fixedResolution">
                    <shape id="2" label="Inner" startTime="0" endTime="1000" s=".rect" fillType="color">
                        <transform><location value="540,540,0"/></transform>
                        <property name="size" type="vec2" value="100,100"/>
                    </shape>
                    <embedScene id="4" label="Nested Group" startTime="0" endTime="1000">
                        <transform><location value="540,540,0"/></transform>
                        <scene width="540" height="540" fps="30" totalTime="1000">
                            <shape id="5" label="Deep Inner" startTime="0" endTime="1000" s=".circle" fillType="color"/>
                        </scene>
                    </embedScene>
                </scene>
            </embedScene>
            <shape id="3" label="Outer Shape" startTime="0" endTime="1000" s=".rect" fillType="color">
                <transform><location value="200,200,0"/></transform>
                <property name="size" type="vec2" value="80,80"/>
            </shape>
        </scene>""",
    )

    @Test
    fun collapseTransformRoundTripsXmlAndDefaultsOff() {
        val scene = sampleScene()
        val group = scene.layer(1)!!
        assertFalse(group.collapseTransform)
        assertNull(group.node["collapseTransform"])
        assertTrue(group.isEditableGroup)

        val updatedScene = scene.update(1) { it.withCollapseTransform(true) }
        val turnedOn = updatedScene.layer(1)!!
        assertTrue(turnedOn.collapseTransform)
        assertEquals("true", turnedOn.node["collapseTransform"])

        val reparsed = Scene.parse(updatedScene.toXml())
        val reparsedGroup = reparsed.layer(1)!!
        assertTrue(reparsedGroup.collapseTransform)
        assertEquals("true", reparsedGroup.node["collapseTransform"])

        val nested = reparsedGroup.nested!!.layer(4)!!
        assertFalse(nested.collapseTransform)
        assertTrue(nested.withCollapseTransform(true).collapseTransform)

        val turnedOff = reparsed.update(1) { it.withCollapseTransform(false) }.layer(1)!!
        assertFalse(turnedOff.collapseTransform)
        assertNull(turnedOff.node["collapseTransform"])
    }

    @Test
    fun collapseTransformOnlyTargetsEditableGroupsAndShortcutExists() {
        val scene = sampleScene()
        assertTrue(scene.layer(1)!!.isEditableGroup)
        assertFalse(scene.layer(3)!!.isEditableGroup)
        assertNotNull(Shortcut.entries.firstOrNull { it == Shortcut.ToggleCollapseTransform })
        assertTrue(Shortcut.ToggleCollapseTransform.defaults.isEmpty())
    }
}
