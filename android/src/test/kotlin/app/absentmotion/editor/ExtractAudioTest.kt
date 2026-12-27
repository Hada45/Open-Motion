package app.absentmotion.editor

import app.absentmotion.audio.AudioClip
import app.absentmotion.model.MediaDeclaration
import app.absentmotion.model.Scene
import app.absentmotion.model.XmlNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExtractAudioTest {
    private fun video(gain: String) = Scene.parse("""<scene width="100" height="100" fps="30">
        <shape id="1" startTime="0" endTime="1999" fillType="media" fillVideo="content://v" outTime="2000">$gain</shape></scene>""").layer(1)!!

    private fun audible(gain: String) = AudioClip.of(Scene.parse("""<scene width="100" height="100" fps="30"/>""").add(video(gain).extractedAudio(2)!!))

    @Test fun aMutedVideoGivesAnAudibleAudioLayer() {
        assertNull(video("""<gain value="0.000000"/>""").extractedAudio(2)!!.node.child("gain"))
        assertEquals(listOf(2L), audible("""<gain value="0.000000"/>""").map { it.id })
    }

    @Test fun aFadeAndAVolumeAreKept() {
        val fade = """<gain><kf t="0" v="0"/><kf t="1" v="1"/></gain>"""
        assertEquals(video(fade).node.child("gain"), video(fade).extractedAudio(2)!!.node.child("gain"))
        assertEquals(listOf(2L), audible(fade).map { it.id })
        assertEquals("0.5", video("""<gain value="0.5"/>""").extractedAudio(2)!!.node.child("gain")!!["value"])
    }

    @Test fun aTimeRemappedVideoGivesNoAudioLayer() {
        assertNull(video("""<timeRemap><kf t="0" v="0"/><kf t="1" v="0.5"/></timeRemap>""").extractedAudio(2))
    }

    @Test fun everyTrackGetsItsOwnLayerAndTheVideoIsMuted() {
        val clip = video("""<gain value="0.5"/>""")
        val scene = Scene.parse("""<scene width="100" height="100" fps="30"/>""").add(clip)
        val sound = MediaDeclaration(XmlNode("media", mapOf("uri" to "content://files/ai/two.m4a", "title" to "clip - Track 2", "duration" to "2000000")))
        val next = scene.withExtracted(clip, listOf("clip - Track 1" to null, "clip - Track 2" to sound))
        val (second, first) = next.layers.filter { it.kind == "audio" }
        assertEquals(listOf("clip - Track 1", "clip - Track 2"), listOf(first.label, second.label))
        assertEquals(listOf("content://v", "content://files/ai/two.m4a"), listOf(first.node["src"], second.node["src"]))
        for (layer in listOf(first, second)) assertEquals(listOf("0", "1999", "2000", "0.5"), listOf(layer.node["startTime"], layer.node["endTime"], layer.node["outTime"], layer.node.child("gain")!!["value"]))
        assertEquals(2_000_000L, next.media("content://files/ai/two.m4a")!!.duration)
        assertEquals(listOf(second.id, first.id), AudioClip.of(next).map { it.id })
        val remapped = video("""<timeRemap><kf t="0" v="0"/><kf t="1" v="0.5"/></timeRemap>""")
        assertEquals(scene, scene.withExtracted(remapped, listOf("a" to null)))
    }

    @Test fun onlyVideosGiveAudio() {
        assertNull(Scene.parse("""<scene><shape id="1" fillType="media" fillImage="content://p"/></scene>""").layer(1)!!.extractedAudio(2))
    }
}
