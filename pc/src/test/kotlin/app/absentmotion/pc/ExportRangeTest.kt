package app.absentmotion.pc

import android.content.Desk
import app.absentmotion.engine.EngineThread
import app.absentmotion.export.AudioFormat
import app.absentmotion.export.ExportKind
import app.absentmotion.export.ExportName
import app.absentmotion.export.ExportSettings
import app.absentmotion.export.Exporter
import app.absentmotion.export.MediaStoreExport
import app.absentmotion.export.exportMs
import app.absentmotion.export.exportRange
import app.absentmotion.export.frameCount
import app.absentmotion.export.frameTimeMs
import app.absentmotion.model.Scene
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import javax.imageio.ImageIO
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import kotlin.math.abs
import kotlin.math.sin

class ExportRangeTest {
    private fun project(sound: String = "") = Scene.parse("""<scene title="T" width="100" height="100" fps="30" totalTime="4999" bgcolor="#ff000000"><shape id="1" startTime="0" endTime="4999" fillType="color" s=".rect"><fillColor value="#ffffffff"/><transform><location><kf t="0" v="-50,50,0"/><kf t="1" v="150,50,0"/></location></transform><property name="size" type="vec2" value="10,50"/></shape>$sound</scene>""")

    @Test fun onlyTheChosenPartKeepsItsOwnTimes() {
        val scene = project()
        val cut = scene.exportRange(1000, 3000)
        assertEquals(2000, cut.exportMs)
        assertEquals(60, frameCount(cut, 30))
        assertEquals(20, frameCount(cut, 10))
        assertEquals(listOf(1000, 2966), listOf(0, 59).map { frameTimeMs(cut, 30, it) })
        assertEquals(listOf(1000, 2900), listOf(0, 19).map { frameTimeMs(cut, 10, it) })
        assertEquals(scene.layers, cut.layers)
        assertEquals(150, frameCount(scene, 30))
        assertEquals(1, frameCount(scene.exportRange(1000, 1001), 30))
        assertEquals(30, frameCount(scene.exportRange(4000, 5000), 30))
        assertEquals(scene, scene.exportRange(0, 99999))
        assertEquals(scene, scene.exportRange(3000, 3000))
    }

    @Test fun theRangeRowReadsSecondsAndIgnoresNonsense() {
        val name = ExportName("T")
        assertNull(name.range(10000))
        name.rangeOn = true
        name.rangeStart = "1,5"
        name.rangeEnd = "4"
        assertEquals(1500 to 4000, name.range(10000))
        name.rangeEnd = "1"
        assertNull(name.range(10000))
        assertTrue(name.rangeWrong(10000))
        name.rangeEnd = "99"
        assertEquals(1500 to 10000, name.range(10000))
        assertFalse(name.rangeWrong(10000))
        name.rangeOn = false
        assertFalse(name.rangeWrong(10000))
    }

    @Test fun picturesAndSoundComeFromTheRange(): Unit = runBlocking {
        val home = File("build/desk-range").canonicalFile.also { it.deleteRecursively(); it.mkdirs() }
        System.setProperty("am.exports", home.resolve("out").path)
        System.setProperty("am.data", home.resolve("data").path)
        val rate = 48000
        val pcm = ByteArray(rate * 5 * 2)
        for (i in rate * 2 until rate * 3) (sin(i * 0.06) * 20000).toInt().let { pcm[i * 2] = it.toByte(); pcm[i * 2 + 1] = (it shr 8).toByte() }
        val wav = home.resolve("tone.wav")
        AudioSystem.write(AudioInputStream(ByteArrayInputStream(pcm), javax.sound.sampled.AudioFormat(rate.toFloat(), 16, 1, true, false), rate * 5L), AudioFileFormat.Type.WAVE, wav)
        val uri = wav.toURI().toString().replaceFirst("file:/", "file:///")
        val scene = project("""<media uri="$uri" filename="tone.wav" title="tone" type="audio/wav" duration="5000000"/><audio id="2" startTime="0" endTime="4999" src="$uri" inTime="0" outTime="5000"/>""")
        val cut = scene.exportRange(2000, 3000)
        val engine = EngineThread(0xff000000.toInt(), Desk.context)
        try {
            engine.effects.first { it.definitions.isNotEmpty() }
            val exporter = Exporter(Desk.context, engine, MediaStoreExport(Desk.context))
            val pictures = exporter.export(ExportKind.Sequence, cut, ExportSettings(100, 10), 0, "part") {}
            assertEquals(10, pictures.uris.size)
            val centres = listOf(0, 9).map { k ->
                val image = ImageIO.read(File(java.net.URI(pictures.uris[k].toString())))
                (0 until image.width).filter { image.getRGB(it, image.height / 2) and 255 > 128 }.average() * 100 / image.width
            }
            assertEquals(30.0, centres[0], 2.0)
            assertEquals(66.0, centres[1], 2.0)
            val sound = exporter.export(ExportKind.Audio, cut, ExportSettings(100, 30, audioFormat = AudioFormat.Wav16), 0, "part") {}
            assertTrue("${sound.verification?.problems}", sound.verification?.ok != false)
            AudioSystem.getAudioInputStream(File(java.net.URI(sound.uris.single().toString()))).use { stream ->
                val bytes = stream.readBytes()
                val width = stream.format.frameSize
                val frames = bytes.size / width
                assertEquals(1.0, frames / stream.format.frameRate.toDouble(), 0.03)
                fun loud(from: Double, to: Double) = ((from * frames).toInt() until (to * frames).toInt()).maxOf { abs((bytes[it * width].toInt() and 255) or (bytes[it * width + 1].toInt() shl 8)) }
                assertTrue("the first moments are loud", loud(0.01, 0.05) > 12000)
                assertTrue("and the last ones too", loud(0.95, 0.99) > 12000)
            }
        } finally {
            engine.close()
        }
    }
}
