package app.absentmotion.pc

import android.net.Uri
import app.absentmotion.audio.audioDeclaration
import app.absentmotion.media.mediaDeclaration
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MoreFormatsTest {
    private val folder = File("src/test/resources/formats").absoluteFile

    @Test fun flashDvdBroadcastAndStreamFilesAreAddedLikeAnyOtherVideo() = runBlocking {
        for (name in listOf("clip.flv", "clip.vob", "clip.mxf", "clip.ts")) {
            val media = mediaDeclaration(android.content.Desk.context, Uri.fromFile(File(folder, name)))
            assertNotNull(name, media)
            assertEquals(name, listOf(128, 96), listOf(media!!.width, media.height))
            assertTrue("$name ${media.duration}", media.duration in 900_000L..1_150_000L)
            assertTrue("$name ${media.type}", media.type.startsWith("video/"))
        }
    }

    @Test fun wavpackIsAddedAsSound() = runBlocking {
        val sound = audioDeclaration(android.content.Desk.context, Uri.fromFile(File(folder, "tone.wv")))
        assertTrue("${sound?.duration}", sound != null && sound.duration in 950_000L..1_050_000L)
    }
}
