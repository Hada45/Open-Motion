package app.absentmotion.pc

import android.graphics.Bitmap
import app.absentmotion.engine.CheckPicture
import app.absentmotion.engine.NativeEngine
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CheckPictureTest {
    private val side = CheckPicture.SIZE
    private val wide = CheckPicture.WIDE

    @Test fun theEngineDrawsTheGraphicsCheckTheWayTheCheckExpects() = NativeEngine().use { engine ->
        engine.setScene(CheckPicture.SCENE)
        engine.setPicture(CheckPicture.URI, Bitmap.createBitmap(CheckPicture.quad(), side, side, Bitmap.Config.ARGB_8888))
        assertTrue("small picture", CheckPicture.matches(engine.previewStill(0.0, side, side, false)!!))
        engine.setScene(CheckPicture.ROUNDS)
        val rounds = engine.previewStill(0.0, wide, wide, false)!!
        assertTrue("circles", CheckPicture.roundsMatch(rounds))
        assertFalse("circles pass for the small picture", CheckPicture.matches(rounds))
    }
}
