package app.absentmotion.library

import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.XmlNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaRelinkTest {
    private fun media(vararg attrs: Pair<String, String>) = MediaDeclaration(XmlNode("media", mapOf("uri" to "content://gone/1", *attrs)))
    private val known = media("filename" to "IMG_0001.jpg", "size" to "2048")

    @Test fun oneMatchingFileIsRelinked() {
        assertEquals(7L, MediaRelink.pick(known, sequenceOf(7L)))
    }

    @Test fun twoMatchingFilesLeaveTheMediaMissing() {
        assertNull(MediaRelink.pick(known, sequenceOf(7L, 8L)))
        assertNull(MediaRelink.pick(known, generateSequence(1L) { it + 1 }))
    }

    @Test fun preferByPathPicksTheRowInsideTheOriginalFolder() {
        val rows = listOf(
            MediaRelink.StoreRow(7, "Pictures/"),
            MediaRelink.StoreRow(8, "Pictures/asset/"),
            MediaRelink.StoreRow(9, "DCIM/Camera/"),
        )
        assertEquals(8L, MediaRelink.preferByPath("/storage/emulated/0/Pictures/asset/img.png", rows))
        assertEquals(9L, MediaRelink.preferByPath("/storage/emulated/0/DCIM/Camera/clip.mp4", rows))
    }

    @Test fun preferByPathPicksTheMostSpecificFolderWhenUnambiguous() {
        val rows = listOf(
            MediaRelink.StoreRow(7, "Pictures/"),
            MediaRelink.StoreRow(8, "Pictures/asset/"),
            MediaRelink.StoreRow(9, "DCIM/Camera/"),
        )
        assertEquals(8L, MediaRelink.preferByPath("/storage/emulated/0/Pictures/asset/img.png", rows))
        assertEquals(7L, MediaRelink.preferByPath("/storage/emulated/0/Pictures/other/img.png", rows))
        assertEquals(9L, MediaRelink.preferByPath("/storage/emulated/0/DCIM/Camera/clip.mp4", rows))
    }

    @Test fun preferByPathPicksParentFolderWhenUnambiguous() {
        val rows = listOf(
            MediaRelink.StoreRow(7, "Pictures/asset/"),
            MediaRelink.StoreRow(9, "DCIM/Camera/"),
        )
        assertEquals(7L, MediaRelink.preferByPath("/storage/emulated/0/Pictures/asset/sub/img.png", rows))
    }

    @Test fun preferByPathIsSafeWhenAmbiguousOrEmpty() {
        val rows = listOf(
            MediaRelink.StoreRow(7, "Pictures/asset/"),
            MediaRelink.StoreRow(8, "Pictures/asset/"),
        )
        assertNull(MediaRelink.preferByPath("/storage/emulated/0/Pictures/asset/img.png", rows))
        assertNull(MediaRelink.preferByPath("img.png", listOf(MediaRelink.StoreRow(7, "Pictures/"))))
        assertNull(MediaRelink.preferByPath("/storage/emulated/0/Pictures/asset/img.png", emptyList()))
        assertNull(MediaRelink.preferByPath("/storage/emulated/0/Download/clip.mp4", listOf(MediaRelink.StoreRow(7, "Pictures/"))))
    }

    @Test fun noMatchOrNoKnownSizeOrNameLeavesTheMediaMissing() {
        assertNull(MediaRelink.pick(known, emptySequence()))
        assertNull(MediaRelink.pick(media("filename" to "IMG_0001.jpg"), sequenceOf(7L)))
        assertNull(MediaRelink.pick(media("size" to "2048"), sequenceOf(7L)))
    }

    @Test fun lookupUsesTitleAndStripsFolderPathsAndInfersTypeFromExtension() {
        val titled = media("title" to "clip.MP4", "size" to "4096")
        assertEquals("clip.MP4", MediaRelink.lookupName(titled))
        assertEquals("video", MediaRelink.lookupKind(titled))
        assertTrue(MediaRelink.canAutoFind(titled))
        assertEquals(9L, MediaRelink.pick(titled, sequenceOf(9L)))

        val pathed = media("filename" to "/storage/emulated/0/Pictures/photo.JPG", "size" to "1024")
        assertEquals("photo.JPG", MediaRelink.lookupName(pathed))
        assertEquals("image", MediaRelink.lookupKind(pathed))
        assertTrue(MediaRelink.canAutoFind(pathed))

        val sound = media("filename" to "song.m4a", "size" to "8192")
        assertEquals("audio", MediaRelink.lookupKind(sound))
        assertTrue(MediaRelink.canAutoFind(sound))

        val idOnly = media()
        assertEquals("", MediaRelink.lookupName(idOnly))
        assertNull(MediaRelink.lookupKind(idOnly))
        assertFalse(MediaRelink.canAutoFind(idOnly))

        val noSize = media("filename" to "photo.jpg")
        assertFalse(MediaRelink.canAutoFind(noSize))
    }

    @Test fun galleryLinksAreReadAndEverythingElseIsRefused() {
        val id = "1000000201"
        assertEquals(GalleryLink("image", "_id", id), MediaRelink.galleryLink("content://media/external/images/media/$id"))
        assertEquals(GalleryLink("image", "_id", id), MediaRelink.galleryLink("blocked-content://media/external/images/media/$id"))
        assertEquals(GalleryLink("video", "_id", id), MediaRelink.galleryLink("content://media/external_primary/video/media/$id"))
        assertEquals(GalleryLink("audio", "_id", id), MediaRelink.galleryLink("content://media/1a2b-3c4d/audio/media/$id"))
        assertEquals(GalleryLink(null, "_id", id), MediaRelink.galleryLink("content://media/external/file/$id"))
        assertEquals(GalleryLink(null, "_id", id), MediaRelink.galleryLink("content://media/picker/0/com.android.providers.media.photopicker/media/$id"))
        assertEquals(GalleryLink("video", "_data", "/storage/emulated/0/DCIM/Camera/a.mp4"), MediaRelink.galleryLink("/storage/emulated/0/DCIM/Camera/a.mp4"))
        assertEquals(GalleryLink("video", "_data", "/storage/emulated/0/DCIM/a.mp4"), MediaRelink.galleryLink("blocked-/sdcard/DCIM/a.mp4"))
        assertEquals(GalleryLink("image", "_data", "/storage/emulated/0/Pictures/a b.jpg"), MediaRelink.galleryLink("file:///storage/emulated/0/Pictures/a%20b.jpg"))
        assertEquals(GalleryLink("image", "_data", "/storage/emulated/0/Pictures/a b.jpg"), MediaRelink.galleryLink("blocked-file:///storage/emulated/0/Pictures/a b.jpg"))
        assertEquals(GalleryLink("audio", "_data", "/storage/1A2B-3C4D/Music/s.mp3"), MediaRelink.galleryLink("/storage/1A2B-3C4D/Music/s.mp3"))
        assertEquals(GalleryLink("image", "_data", "/storage/emulated/0/Android/media/com.chat/Media/p.jpg"), MediaRelink.galleryLink("/storage/emulated/0/Android/media/com.chat/Media/p.jpg"))
        assertEquals(GalleryLink(null, "_data", "/storage/emulated/0/Download/clip"), MediaRelink.galleryLink("/storage/emulated/0/Download/clip"))
        for (refused in listOf(
            "content://media/internal/audio/media/$id", "content://media/external/images/media/abc", "content://media/external/images/media/0",
            "content://media/external/images/media/$id?x=1", "content://media/external/images/media/$id/thumbnail", "content://media/external/downloads/$id",
            "content://media/picker/0/com.cloud.photos/media/$id", "content://com.chat.provider.media/external/images/media/$id",
            "content://app.absentmotion.files/media/$id", "content:///external/images/media/$id",
            "file:///data/data/com.chat/files/a.jpg", "file:///storage/emulated/0/Android/data/com.chat/files/a.jpg", "file:///storage/emulated/0/ANDROID/OBB/x/a.jpg",
            "file://host/storage/emulated/0/DCIM/a.jpg", "/storage/emulated/0/DCIM/../../../data/a.jpg", "/storage/emulated/0", "/storage/emulated/x/DCIM/a.jpg",
            "/data/user/0/com.chat/a.jpg", "/etc/hosts", "https://example.com/a.mp4", "amproj:a.mp4", "picture", "",
        )) assertNull(refused, MediaRelink.galleryLink(refused))
    }

    @Test fun aGalleryIdThatExistsWithTheSameKindIsUsedWithItsRealName() {
        val asked = ArrayList<Pair<String, GalleryLink>>()
        val photo = GalleryRow("content://media/external/images/media/1000000201", "IMG_2024.jpg", 2048, "image/jpeg")
        val found = MediaRelink.fromGallery(media().relinkUri("blocked-content://media/external_primary/images/media/1000000201")) { kind, link ->
            asked += kind to link
            photo.takeIf { kind == "image" && link.value == "1000000201" }
        }
        assertNotNull(found)
        assertEquals(photo.uri, found!!.uri)
        assertEquals("IMG_2024.jpg", found.filename)
        assertEquals(2048L, found.size)
        assertEquals("image/jpeg", found.type)
        assertEquals(listOf("image" to GalleryLink("image", "_id", "1000000201")), asked)
    }

    @Test fun aGalleryLinkThatIsGoneOrOfAnotherKindOrSizeIsNotUsed() {
        val link = "content://media/external/images/media/5"
        assertNull(MediaRelink.fromGallery(media().relinkUri(link)) { _, _ -> null })
        var asked = 0
        assertNull(MediaRelink.fromGallery(media("type" to "video/mp4").relinkUri(link)) { _, _ -> asked++; GalleryRow("content://media/external/images/media/5", "a.jpg", 1, "image/jpeg") })
        assertEquals(0, asked)
        assertNull(MediaRelink.fromGallery(media("size" to "100").relinkUri(link)) { _, _ -> GalleryRow("content://media/external/images/media/5", "a.jpg", 999, "image/jpeg") })
        assertNull(MediaRelink.fromGallery(media("filename" to "a.jpg", "size" to "1").relinkUri("content://gone/5")) { _, _ -> asked++; null })
        assertNull(MediaRelink.fromGallery(media().relinkUri("file:///data/data/com.chat/a.jpg")) { _, _ -> asked++; null })
        assertEquals(0, asked)
    }

    @Test fun aGalleryLinkWithNoKindTriesEachKindAndKeepsTheDeclaredType() {
        val asked = ArrayList<String>()
        val clip = GalleryRow("content://media/external/video/media/9", "clip.mp4", 0, "video/mp4")
        val found = MediaRelink.fromGallery(media().relinkUri("content://media/picker/0/com.android.providers.media.photopicker/media/9")) { kind, _ -> asked += kind; clip.takeIf { kind == "video" } }
        assertEquals(listOf("image", "video"), asked)
        assertEquals(clip.uri, found!!.uri)
        assertEquals(-1L, found.size)
        val typed = MediaRelink.fromGallery(media("type" to "video/quicktime").relinkUri("content://media/external/file/9")) { kind, _ -> clip.takeIf { kind == "video" } }
        assertEquals("video/quicktime", typed!!.type)
    }

    @Test fun permissionsAreAskedForGalleryLinksEvenWithoutAName() {
        assertEquals(listOf("image"), MediaRelink.findKinds(media().relinkUri("blocked-content://media/external/images/media/5")))
        assertEquals(listOf("image", "video", "audio"), MediaRelink.findKinds(media().relinkUri("blocked-content://media/external/file/5")))
        assertEquals(listOf("audio"), MediaRelink.findKinds(media("type" to "audio/mpeg").relinkUri("blocked-content://media/external/file/5")))
        assertEquals(listOf("image"), MediaRelink.findKinds(known))
        assertEquals(emptyList<String>(), MediaRelink.findKinds(media()))
    }

    private fun MediaDeclaration.relinkUri(uri: String) = MediaDeclaration(node.with("uri", uri))
}
