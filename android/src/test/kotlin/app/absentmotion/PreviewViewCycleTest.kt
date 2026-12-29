package app.absentmotion

import androidx.compose.ui.geometry.Offset
import app.absentmotion.editor.nextPreviewViewState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewViewCycleTest {
    @Test
    fun cyclesCanvasCameraSpaceAndRestoresZoomPan() {
        val startZoom = 1.75f
        val startPan = Offset(42f, -18f)

        val toCamera = nextPreviewViewState(
            cameraView = false,
            spaceOpen = false,
            hasCamera = true,
            zoom = startZoom,
            pan = startPan,
            savedCanvasView = null,
        )
        assertTrue(toCamera.cameraView)
        assertFalse(toCamera.spaceOpen)
        assertEquals(1f, toCamera.zoom, 0f)
        assertEquals(Offset.Zero, toCamera.pan)
        assertEquals(startZoom to startPan, toCamera.savedCanvasView)

        val toSpace = nextPreviewViewState(
            cameraView = toCamera.cameraView,
            spaceOpen = toCamera.spaceOpen,
            hasCamera = true,
            zoom = 1.3f,
            pan = Offset(5f, 5f),
            savedCanvasView = toCamera.savedCanvasView,
        )
        assertFalse(toSpace.cameraView)
        assertTrue(toSpace.spaceOpen)
        assertEquals(1f, toSpace.zoom, 0f)
        assertEquals(Offset.Zero, toSpace.pan)
        assertEquals(startZoom to startPan, toSpace.savedCanvasView)

        val backToCanvas = nextPreviewViewState(
            cameraView = toSpace.cameraView,
            spaceOpen = toSpace.spaceOpen,
            hasCamera = true,
            zoom = 2f,
            pan = Offset(-9f, 12f),
            savedCanvasView = toSpace.savedCanvasView,
        )
        assertFalse(backToCanvas.cameraView)
        assertFalse(backToCanvas.spaceOpen)
        assertEquals(startZoom, backToCanvas.zoom, 0f)
        assertEquals(startPan, backToCanvas.pan)
        assertNull(backToCanvas.savedCanvasView)
    }

    @Test
    fun skipsCameraWhenNoCameraLayerExists() {
        val startZoom = 2.25f
        val startPan = Offset(-30f, 14f)

        val toSpace = nextPreviewViewState(
            cameraView = false,
            spaceOpen = false,
            hasCamera = false,
            zoom = startZoom,
            pan = startPan,
            savedCanvasView = null,
        )
        assertFalse(toSpace.cameraView)
        assertTrue(toSpace.spaceOpen)
        assertEquals(1f, toSpace.zoom, 0f)
        assertEquals(Offset.Zero, toSpace.pan)
        assertEquals(startZoom to startPan, toSpace.savedCanvasView)

        val backToCanvas = nextPreviewViewState(
            cameraView = toSpace.cameraView,
            spaceOpen = toSpace.spaceOpen,
            hasCamera = false,
            zoom = 1f,
            pan = Offset.Zero,
            savedCanvasView = toSpace.savedCanvasView,
        )
        assertFalse(backToCanvas.cameraView)
        assertFalse(backToCanvas.spaceOpen)
        assertEquals(startZoom, backToCanvas.zoom, 0f)
        assertEquals(startPan, backToCanvas.pan)
        assertNull(backToCanvas.savedCanvasView)
    }
}
