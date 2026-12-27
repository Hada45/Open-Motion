package app.absentmotion.export

import java.io.File
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.makeFromFileName

internal class PictureProbe(val width: Int, val height: Int, val durationsMs: IntArray, val complete: Boolean)

internal fun probePicture(file: File): PictureProbe? = (runCatching { Data.makeFromFileName(file.path) }.getOrNull() ?: Data.makeFromBytes(file.readBytes())).use { data ->
    runCatching { Codec.makeFromData(data) }.getOrNull()?.use { codec ->
        val frames = codec.framesInfo
        PictureProbe(codec.width, codec.height, IntArray(frames.size) { frames[it].duration }, frames.all { it.isFullyReceived })
    }
}
