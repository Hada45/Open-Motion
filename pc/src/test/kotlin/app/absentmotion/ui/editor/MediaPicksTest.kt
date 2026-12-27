package app.absentmotion.ui.editor

import android.net.Uri
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaPicksTest {
    private val owner = Any()

    @After fun nothingStaysBehind() {
        (MediaPicks::class.java.getDeclaredField("pictures").apply { isAccessible = true }.get(MediaPicks) as MutableList<*>).clear()
        MediaPicks.forgetTarget()
        MediaPicks.release(owner)
    }

    @Test fun filesPickedInASecondProjectAreSeenAfterAPickInTheFirst() = runBlocking {
        var project = "first"
        MediaPicks.install(owner, {}, {}, {}) { project }
        MediaPicks.openFiles()
        project = "second"
        val seen = async(Dispatchers.Default) { withTimeoutOrNull(10_000) { snapshotFlow { MediaPicks.waitingFor("second") }.first { it > 0 } } }
        delay(300)
        MediaPicks.openFiles()
        MediaPicks.addPictures(listOf(Uri.parse("file:///picture.png")))
        Snapshot.sendApplyNotifications()
        assertEquals(1, seen.await())
    }
}
