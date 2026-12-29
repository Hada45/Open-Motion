package app.absentmotion.editor

import androidx.compose.ui.input.key.Key
import app.absentmotion.desk.MenuKey
import app.absentmotion.desk.Shortcut
import app.absentmotion.model.Scene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AfterEffectsFoundationsTest {
    @Test fun trackMatteRoundTripAndPairing() {
        val scene = Scene.parse(
            """<scene title="T" width="1080" height="1920" fps="60" totalTime="2000">
                <shape id="1" startTime="0" endTime="1000" s=".rect"/>
                <shape id="2" startTime="0" endTime="1000" s=".rect" clippingMask="true"/>
                <shape id="3" startTime="0" endTime="1000" s=".circle"/>
                <audio id="4" startTime="0" endTime="1000"/>
            </scene>""",
        )
        val base = scene.layers[0]
        val matte = scene.trackMatteOf(base)
        assertNotNull(matte)
        assertEquals(3L, matte!!.id)
        assertNull(scene.trackMatteOf(scene.layers[1])) // clipping mask cannot host track matte
        assertNull(scene.trackMatteOf(scene.layers[2])) // audio above cannot serve as track matte
        for (mode in listOf("alpha", "alpha-inv", "luma", "luma-inv")) {
            val updated = base.withTrackMatte(mode)
            assertEquals(mode, updated.trackMatte)
        }
        assertEquals("", base.withTrackMatte("alpha").withTrackMatte("").trackMatte)
    }

    @Test fun adjustmentFlagAndShyFlagRoundTrip() {
        val scene = Scene.parse(
            """<scene title="T" width="1080" height="1920" fps="60" totalTime="2000">
                <shape id="1" startTime="0" endTime="1000" s=".rect" adjustment="true">
                    <effect id="absent.backdrop"/>
                </shape>
                <shape id="2" startTime="0" endTime="1000" s=".rect"/>
            </scene>""",
        )
        assertTrue(scene.layers[0].isAdjustment)
        assertFalse(scene.layers[1].isAdjustment)
        assertFalse(scene.layers[1].shy)
        val shied = scene.layers[1].withShy(true)
        assertTrue(shied.shy)
        assertFalse(shied.withShy(false).shy)
    }

    @Test fun hasAnyKeyframesDetectsOwnAndSplitButIgnoresNestedScene() {
        val scene = Scene.parse(
            """<scene title="T" width="1080" height="1920" fps="60" totalTime="2000">
                <shape id="1" startTime="0" endTime="1000" s=".rect">
                    <transform><location value="100,200,0"/></transform>
                </shape>
                <shape id="2" startTime="0" endTime="1000" s=".rect">
                    <transform><locationX><kf t="0" v="0"/><kf t="1" v="100"/></locationX></transform>
                </shape>
                <embedScene id="3" startTime="0" endTime="1000">
                    <transform><location value="540,960,0"/></transform>
                    <scene width="1080" height="1920" fps="60" totalTime="1000">
                        <shape id="4" startTime="0" endTime="1000" s=".rect">
                            <transform><opacity><kf t="0" v="0"/><kf t="1" v="1"/></opacity></transform>
                        </shape>
                    </scene>
                </embedScene>
                <shape id="5" startTime="0" endTime="1000" s=".rect">
                    <effect id="absent.blur">
                        <property name="strength" type="float"><kf t="0" v="0"/><kf t="1" v="10"/></property>
                    </effect>
                </shape>
            </scene>""",
        )
        assertFalse(scene.layers[0].hasAnyKeyframes())
        assertTrue(scene.layers[1].hasAnyKeyframes())
        assertFalse(scene.layers[2].hasAnyKeyframes())
        assertTrue(scene.layers[3].hasAnyKeyframes())
    }

    @Test fun newShortcutsDoNotCollideWithExistingDefaults() {
        assertEquals(listOf(MenuKey(Key.U, command = false)), Shortcut.ShowKeyframed.defaults)
        assertEquals(listOf(MenuKey(Key.H, command = false, shift = true)), Shortcut.ToggleShy.defaults)
        val seen = HashMap<MenuKey, Shortcut>()
        for (shortcut in Shortcut.entries) {
            for (key in shortcut.defaults) {
                val prev = seen.put(key, shortcut)
                if (shortcut == Shortcut.ShowKeyframed || shortcut == Shortcut.ToggleShy || prev == Shortcut.ShowKeyframed || prev == Shortcut.ToggleShy) {
                    assertNull("Shortcut collision on $key between $prev and $shortcut", prev)
                }
            }
        }
    }
}
