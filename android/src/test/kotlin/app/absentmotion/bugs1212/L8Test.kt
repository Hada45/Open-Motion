package app.absentmotion.bugs1212

import app.absentmotion.media.sharedPictureLimit
import org.junit.Assert.assertEquals
import org.junit.Test

class L8Test {
    private val mb = 1L shl 20

    @Test fun picturesThatFitKeepTheFullLimit() {
        assertEquals(4096, sharedPictureLimit(4096, 1920, 500 * mb, 512 * mb))
        assertEquals(4096, sharedPictureLimit(4096, 1920, 9000 * mb, 0))
    }

    @Test fun tooManyPicturesAtOnceShareTheBudget() {
        assertEquals(2304, sharedPictureLimit(4096, 1920, 1500 * mb, 512 * mb))
        assertEquals(1920, sharedPictureLimit(4096, 1920, 9000 * mb, 512 * mb))
    }

    @Test fun theLimitNeverDropsBelowTheProjectSize() {
        assertEquals(3840, sharedPictureLimit(7680, 3840, 9000 * mb, 100 * mb))
        assertEquals(2048, sharedPictureLimit(2048, 3840, 9000 * mb, 100 * mb))
        assertEquals(1024, sharedPictureLimit(4096, 0, 9000 * mb, 10 * mb))
    }
}
