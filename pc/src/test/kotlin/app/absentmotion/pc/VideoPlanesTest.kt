package app.absentmotion.pc

import app.absentmotion.pc.engine.DesktopNative
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoPlanesTest {
    @Test fun graphicsCardAndProcessorTurnVideoIntoTheSamePicture() {
        val handle = DesktopNative.create()
        try {
            for (deep in listOf(false, true)) {
                val most = DesktopNative.planesDifference(handle, deep)
                println("AM planes deep $deep difference $most")
                assertTrue("deep $deep: largest difference $most", most in -1..2)
            }
        } finally { DesktopNative.destroy(handle) }
    }
}
