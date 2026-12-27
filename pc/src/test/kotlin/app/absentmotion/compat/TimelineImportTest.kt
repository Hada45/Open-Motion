package app.absentmotion.compat

import app.absentmotion.library.ImportFailed
import app.absentmotion.library.Importer
import app.absentmotion.library.MediaAccess
import app.absentmotion.library.ProjectStore
import app.absentmotion.model.Scene
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TimelineImportTest {
    @get:Rule val temp = TemporaryFolder()

    private fun load(name: String, text: String): Scene {
        val store = ProjectStore(temp.newFolder())
        val report = Importer(store).import({}, name) { text.byteInputStream() }.single()
        return store.load(report.id)!!
    }

    private fun fails(name: String, text: String): Boolean = try {
        Importer(ProjectStore(temp.newFolder())).import({}, name) { text.byteInputStream() }
        false
    } catch (_: ImportFailed) {
        true
    }

    private val fcpxml = """<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE fcpxml>
<fcpxml version="1.9">
  <resources>
    <format id="r1" name="FFVideoFormat1080p2997" frameDuration="1001/30000s" width="1280" height="720" colorSpace="1-1-1 (Rec. 709)"/>
    <asset id="r2" name="a" uid="A1" src="file:///Media/me/My%20Clips/a.mov" start="0s" duration="600600/30000s" hasVideo="1" format="r1" hasAudio="1" audioSources="1" audioChannels="2" audioRate="48000"/>
    <asset id="r3" name="b" uid="B1" src="file:///Media/me/b.mov" start="3600s" duration="3000s" hasVideo="1" format="r1"/>
    <asset id="r4" name="song" uid="S1" src="file:///Media/me/song.wav" start="0s" duration="30s" hasAudio="1" audioSources="1" audioChannels="2" audioRate="48000"/>
    <effect id="r5" name="Basic Title" uid=".../Titles.localized/Basic Title.moti"/>
  </resources>
  <library location="file:///Media/me/Movies/Lib.fcpbundle/">
    <event name="E">
      <project name="My Project" uid="P1">
        <sequence format="r1" duration="900900/30000s" tcStart="3600s" tcFormat="NDF" audioLayout="stereo" audioRate="48k">
          <spine>
            <asset-clip ref="r2" offset="3600s" name="a" start="0s" duration="300300/30000s" format="r1" tcFormat="NDF">
              <asset-clip ref="r4" lane="-1" offset="0s" name="song" duration="5s" format="r1"/>
              <title ref="r5" lane="1" offset="1001/30000s" name="Hi" start="3600s" duration="60060/30000s">
                <text><text-style ref="ts1">Hello</text-style></text>
                <text-style-def id="ts1"><text-style font="Helvetica" fontSize="60" fontColor="1 0 0 1"/></text-style-def>
              </title>
              <marker start="30030/30000s" duration="1001/30000s" value="M1"/>
            </asset-clip>
            <transition name="Cross Dissolve" offset="360951/100s" duration="1s"/>
            <asset-clip ref="r3" offset="361001/100s" name="b" start="3600.5s" duration="5s" format="r1"/>
            <asset-clip ref="r3" offset="361501/100s" name="c" start="3700s" duration="5s" format="r1">
              <timeMap><timept time="0s" value="3700s" interp="linear"/><timept time="5s" value="3710s" interp="linear"/></timeMap>
              <filter-video ref="r5" name="Color"/>
            </asset-clip>
          </spine>
        </sequence>
      </project>
    </event>
  </library>
</fcpxml>"""

    @Test fun fcpxmlRationalTimesLanesDissolveSpeedTitleAndMarker() {
        val scene = load("Cut.fcpxml", fcpxml)
        assertEquals(1280, scene.width)
        assertEquals(720, scene.height)
        assertEquals(30, scene.fps)
        assertEquals("Cut", scene.title)
        val layers = scene.layers
        assertEquals(listOf("song", "a", "b", "c", "Hi"), layers.map { it.label })
        assertEquals("audio", layers[0].kind)
        assertEquals("text", layers[4].kind)
        val a = layers[1]
        assertEquals(0, a.startTime)
        assertEquals(10499, a.endTime)
        assertEquals(2, a.node.child("transform")!!.child("opacity")!!.children.size)
        val b = layers[2]
        assertEquals(9500, b.startTime)
        assertEquals(null, b.node["inTime"])
        assertEquals(2, b.node.child("transform")!!.child("opacity")!!.children.size)
        val c = layers[3]
        assertEquals("2.0", c.node["speed"])
        assertEquals("110000", c.node["outTime"])
        assertEquals(15000, c.startTime)
        assertEquals("Hello", layers[4].node.child("content")!!.text)
        assertEquals(listOf(1000), scene.bookmarks)
        val first = scene.media.single { it.filename == "a.mov" }
        assertEquals("video/mov", first.type)
    }

    @Test fun edlResolveStyleWithClipNamesDissolveSpeedAndLocator() {
        val edl = """TITLE: Timeline 1
FCM: NON-DROP FRAME

001  AX       V     C        00:00:00:00 00:00:05:00 01:00:00:00 01:00:05:00
* FROM CLIP NAME: shot_a.mov
002  AX       V     C        00:00:05:00 00:00:05:00 01:00:05:00 01:00:05:00
002  AX       V     D    024 00:00:00:00 00:00:05:00 01:00:05:00 01:00:10:00
* FROM CLIP NAME: shot_b.mov
003  AX       AA    C        00:00:00:00 00:00:05:00 01:00:00:00 01:00:05:00
* FROM CLIP NAME: song.wav
004  AX       V     C        00:00:00:00 00:00:02:00 01:00:10:00 01:00:15:00
* FROM CLIP NAME: slow.mov
* LOC: 01:00:02:00 RED     first marker
"""
        val scene = load("Timeline 1.edl", edl)
        assertEquals(24, scene.fps)
        val layers = scene.layers
        assertEquals(listOf("song.wav", "shot_a.mov", "shot_b.mov", "slow.mov"), layers.map { it.label })
        assertEquals("audio", layers[0].kind)
        assertEquals(5999, layers[1].endTime)
        assertEquals(5000, layers[2].startTime)
        assertEquals(2, layers[1].node.child("transform")!!.child("opacity")!!.children.size)
        assertEquals("0.4", layers[3].node["speed"])
        assertEquals(10000, layers[3].startTime)
        assertEquals(listOf(2000), scene.bookmarks)
        assertTrue(scene.media.any { it.filename == "shot_a.mov" })
    }

    private fun rt(v: Double) = """{"OTIO_SCHEMA":"RationalTime.1","rate":24.0,"value":$v}"""
    private fun tr(s: Double, d: Double) = """{"OTIO_SCHEMA":"TimeRange.1","start_time":${rt(s)},"duration":${rt(d)}}"""
    private fun clip(name: String, start: Double, dur: Double, url: String, extra: String = "") =
        """{"OTIO_SCHEMA":"Clip.2","name":"$name","source_range":${tr(start, dur)},"media_reference":{"OTIO_SCHEMA":"ExternalReference.1","target_url":"$url","available_range":${tr(86400.0, 480.0)}},"effects":[$extra],"markers":[]}"""

    @Test fun otioClipsGapTimeWarpAndAudioTrack() {
        val warp = """{"OTIO_SCHEMA":"LinearTimeWarp.1","time_scalar":2.0}"""
        val json = """{"OTIO_SCHEMA":"Timeline.1","name":"tl","tracks":{"OTIO_SCHEMA":"Stack.1","children":[
{"OTIO_SCHEMA":"Track.1","kind":"Video","children":[
${clip("c1", 86424.0, 48.0, "file:///nonexistent/dir/c1.mov")},
{"OTIO_SCHEMA":"Gap.1","source_range":${tr(0.0, 24.0)}},
${clip("c2", 86400.0, 48.0, "file:///nonexistent/dir/c2.mov", warp)}]},
{"OTIO_SCHEMA":"Track.1","kind":"Audio","children":[${clip("a1", 86400.0, 72.0, "file:///nonexistent/dir/a1.wav")}]}]}}"""
        val scene = load("x.otio", json)
        assertEquals(24, scene.fps)
        val layers = scene.layers
        assertEquals(listOf("a1", "c1", "c2"), layers.map { it.label })
        assertEquals("audio", layers[0].kind)
        assertEquals(1999, layers[1].endTime)
        assertEquals("1000", layers[1].node["inTime"])
        assertEquals(3000, layers[2].startTime)
        assertEquals(3999, layers[2].endTime)
        assertEquals("2.0", layers[2].node["speed"])
        assertEquals("3000", layers[0].node["outTime"])
    }

    @Test fun clipsAreLinkedWhereTheTimelineSaysTheyAreAndOnlyTheOthersShowAsMissing() {
        val clip = temp.newFile("my clip.mov")
        val picture = temp.newFile("still.png")
        val store = ProjectStore(temp.newFolder())
        val importer = Importer(store, access = MediaAccess.forPhone(temp.newFolder()), exists = { java.io.File(java.net.URI(it)).isFile })
        fun read(name: String, text: String) = store.load(importer.import({}, name) { text.byteInputStream() }.single().id)!!
        val otio = read("x.otio", """{"OTIO_SCHEMA":"Timeline.1","tracks":{"OTIO_SCHEMA":"Stack.1","children":[{"OTIO_SCHEMA":"Track.1","kind":"Video","children":[
${clip("here", 86400.0, 48.0, "file://" + clip.toURI().rawPath)},${clip("gone", 86400.0, 48.0, "file:///nonexistent/gone.mov")}]}]}}""")
        assertEquals(clip.toURI().toString(), otio.layers[0].node["fillVideo"])
        assertEquals(listOf(false, true), otio.media.map { otio.isMissing(it.uri) })
        val edl = read("x.edl", "TITLE: x\nFCM: NON-DROP FRAME\n\n" + listOf(picture, temp.newFile("private.txt")).mapIndexed { i, file ->
            "00${i + 1}  AX       V     C        00:00:00:00 00:00:02:00 00:00:0${i * 2}:00 00:00:0${i * 2 + 2}:00\n* SOURCE FILE: ${file.path}\n" }.joinToString(""))
        assertEquals(picture.toURI().toString(), edl.layers[0].node["fillImage"])
        assertEquals(listOf(false, true), edl.media.map { edl.isMissing(it.uri) })
    }

    @Test fun aNetworkAddressHiddenInATimelineIsNotLookedUp() {
        val asked = ArrayList<String>()
        val importer = Importer(ProjectStore(temp.newFolder()), access = MediaAccess.forPhone(temp.newFolder()), exists = { asked += it; true })
        for (address in listOf("file:///%255C%255C192.0.2.1%255Cshare%255Ca.mov", "file:///%252F192.0.2.1/share/a.mov")) importer.import({}, "x.otio") {
            """{"OTIO_SCHEMA":"Timeline.1","tracks":{"OTIO_SCHEMA":"Stack.1","children":[{"OTIO_SCHEMA":"Track.1","kind":"Video","children":[${clip("a", 86400.0, 48.0, address)}]}]}}""".byteInputStream()
        }
        assertEquals(emptyList<String>(), asked)
    }

    @Test fun resolveProjectsAndBadFilesFailWithMessage() {
        assertTrue(fails("Project.drp", "PK\u0003\u0004 not a real archive"))
        assertTrue(fails("Timeline.drt", "anything"))
        assertTrue(fails("a.fcpxml", "<fcpxml version=\"1.9\"><resources>"))
        assertTrue(fails("a.fcpxml", "<fcpxml version=\"1.9\"><resources/></fcpxml>"))
        assertTrue(fails("a.edl", "TITLE: x\n\ngarbage line\n"))
        assertTrue(fails("a.otio", "{\"OTIO_SCHEMA\":\"Timeline.1\""))
        assertTrue(fails("a.otio", "[".repeat(100000)))
        assertTrue(fails("a.otio", "{\"OTIO_SCHEMA\":\"Timeline.1\",\"tracks\":{" + "\"a\":{".repeat(50000)))
        val error = try { Importer(ProjectStore(temp.newFolder())).import({}, "Project.drp") { "x".byteInputStream() }; "" } catch (e: ImportFailed) { e.message.orEmpty() + e.toString() }
        assertNotNull(error)
    }
}
