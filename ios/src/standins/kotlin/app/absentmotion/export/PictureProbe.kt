package app.absentmotion.export

import android.graphics.BitmapFactory
import java.io.File

class PictureProbe(val width: Int, val height: Int, val durationsMs: IntArray, val complete: Boolean)

fun probePicture(file: File): PictureProbe? = BitmapFactory.frames(file.readBytes())?.let { PictureProbe(it.width, it.height, it.durationsMs, it.complete) }
