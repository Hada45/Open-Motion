package app.absentmotion.engine

import app.absentmotion.model.Scene
import app.absentmotion.model.previewImages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield

class PictureLoadsTest {
    @Test fun iconsWaitOnlyForTheirOwnPicturesAndReleaseMissingSources() = runBlocking {
        val loads = PictureLoads()
        val loading = Job()
        withTimeout(3000) {
            loads.awaitIcons(emptySet(), loading)
            val icon = async { loads.awaitIcons(setOf("a", "b"), loading) }
            yield()
            loads.installed("a")
            assertFalse(icon.isCompleted)
            loads.installed("b")
            icon.await()
            assertTrue(loading.isActive)
            val missing = async { loads.awaitIcons(setOf("missing"), loading) }
            yield()
            loading.complete()
            missing.await()
        }
    }

    @Test fun previewOnlyWaitsForVisiblePicturesAtThePlayhead() {
        val scene = Scene.parse("""<scene width="100" height="100" fps="30" totalTime="1999">
            <shape id="1" startTime="1000" endTime="1999" fillImage="later"/>
            <shape id="2" startTime="0" endTime="999" fillImage="first"/>
            <shape id="3" startTime="0" endTime="999" hidden="true" fillImage="hidden"/>
            <embedScene id="4" startTime="1000" endTime="1999">
                <scene width="100" height="100" fps="30" totalTime="999">
                    <shape id="5" startTime="0" endTime="499" fillImage="inside"/>
                </scene>
            </embedScene>
        </scene>""")
        val loads = PictureLoads()
        assertEquals(setOf("first"), scene.previewImages(0))
        assertFalse(loads.ready(scene.previewImages(0)))
        loads.installed("first")
        assertTrue(loads.ready(scene.previewImages(999)))
        assertEquals(setOf("later", "inside"), scene.previewImages(1000))
        loads.installed("later")
        assertFalse(loads.ready(scene.previewImages(1000)))
        assertTrue(loads.ready(scene.previewImages(1800)))
        loads.installed("inside")
        assertTrue(loads.ready(scene.previewImages(1000)))
        loads.removed("first")
        assertFalse(loads.ready(scene.previewImages(0)))
    }

    @Test fun aNewPictureNextToLoadedOnesKeepsThePreRenderedFrames() {
        val loads = PictureLoads()
        assertFalse(loads.installed("a.png"))
        assertFalse(loads.installed("b.png"))
        loads.settled(listOf("a.png", "b.png"))
        assertFalse("adding a third picture layer", loads.installed("c.png"))
        loads.removed("b.png")
        loads.settled(listOf("a.png", "c.png"))
        assertFalse("adding the removed picture back", loads.installed("b.png"))
    }

    @Test fun aChangedOrRecoveredPictureClearsThem() {
        val loads = PictureLoads()
        assertFalse(loads.installed("a.png"))
        loads.settled(listOf("a.png", "missing.png"))
        assertTrue("the same picture read again after its file changed", loads.installed("a.png"))
        assertTrue("a picture that could not be read before", loads.installed("missing.png"))
        loads.settled(listOf("a.png", "missing.png"))
        loads.removed("missing.png")
        assertFalse(loads.installed("missing.png"))
    }
}
